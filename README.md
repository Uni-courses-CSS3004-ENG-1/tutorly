# Tutoring marketplace

This project is a small tutoring marketplace. Students sign up, find a tutor and book a lesson; the
tutor confirms (the payment is held) and completes it. Other teams reach it through a versioned REST
API under `/api/v1`. It is built as microservices: three Spring Boot services, each with its own
PostgreSQL database, talking through Kafka, behind a Caddy gateway that load-balances them.
The code uses Java 21, Spring Boot 3.5, Hibernate/JPA, Flyway, Spring Kafka, springdoc-openapi,
Spring Boot Actuator, PostgreSQL 16, Apache Kafka 3.9 (KRaft) and Caddy 2.

## Microservices

Tutorly is three Spring Boot services behind one gateway. Each service owns its own data in its own
PostgreSQL database, and the services share data only through Kafka events.

```text
                       browser / Postman
                              |
                  gateway (Caddy, HTTPS, :443)
        routes by path, load-balances, serves the React page
          |                   |                    |
   /api/v1/auth/*      /api/v1/tutors       /api/v1/lessons/*
   /api/me             /api/v1/students
                       /api/v1/account
          |                   |                    |
   auth-service x2     catalog-service x2   booking-service x2 ---> payment provider
          |                   |                    |
       auth-db            catalog-db           booking-db
          \                   |                    /
           \------------  Kafka (KRaft)  ---------/
```

| Service | Owns | Database | Writes to Kafka | Reads from Kafka |
|---|---|---|---|---|
| `auth-service` | accounts, passwords (BCrypt), login, refresh cookie, JWT signing | `auth-db`: `app_user`, `outbox` | `accounts.registered` | none |
| `catalog-service` | tutors, students, the public catalogue, "my profile" | `catalog-db`: `tutor`, `student`, `taught_lesson`, `outbox` | `catalog.profiles` | `accounts.registered`, `lessons.completed` |
| `booking-service` | lessons, booking, confirm/complete/cancel, payment hold | `booking-db`: `lesson`, `tutor_copy`, `student_copy`, `outbox` | `lessons.completed` | `catalog.profiles` |
| `gateway` | routing, load balancing, HTTPS, the page | none | none | none |

### One user story across the services

1. **Sign-up.** `POST /api/v1/auth/register` reaches auth-service. One transaction saves the account
   with a new profile id and writes an `accounts.registered` event into auth-db's `outbox` table.
   The answer is a token whose `pid` claim is that profile id.
2. **Profile.** catalog-service reads the event and creates the tutor or student row with the same id.
   It writes a `catalog.profiles` event in the same transaction.
3. **Copy.** booking-service reads `catalog.profiles` and keeps a small copy of the profile
   (`tutor_copy`: name and price, `student_copy`: name). It can now book that tutor without calling
   catalog-service.
4. **Booking.** A student books, and the tutor confirms (payment hold) and completes. Who the caller is
   comes from the token: `sub`, `roles` and `pid`. Completing writes a `lessons.completed` event.
5. **Catalogue.** catalog-service reads `lessons.completed` and counts the lesson on the tutor's card.

### Why an outbox

A service never sends to Kafka in the middle of its work. It writes the event as a row in its own
`outbox` table, in the same database transaction as the change (`Outbox` in common). Either both are
saved or neither is. `OutboxRelay` then sends unsent rows to Kafka a few times a second and marks
them sent. If Kafka is down, the rows wait and nothing is lost. `FOR UPDATE SKIP LOCKED` lets two copies
of a service relay at the same time without sending a row twice at once.

Delivery is therefore *at least once*, and every listener is safe to run twice:

| Listener | Same event twice |
|---|---|
| catalog: `accounts.registered` | the profile id already exists: nothing is done |
| catalog: `lessons.completed` | `taught_lesson.lesson_id` is the primary key: `ON CONFLICT DO NOTHING` |
| booking: `catalog.profiles` | `merge` overwrites the copy with the same values |

A listener that throws is retried 3 times, one second apart. After that the message goes to
`<topic>.DLT` (dead letters) and the listener moves on (`Topics.kafkaErrors`).

### Topics

| Topic | Key | Partitions | Retention |
|---|---|---|---|
| `accounts.registered` | profile id | 3 | compacted: the newest event per key is kept forever |
| `catalog.profiles` | profile id | 3 | compacted, so a new copy of booking-service can rebuild every profile |
| `lessons.completed` | lesson id | 3 | compacted |
| `*.DLT` | as received | 1 | default |

Each service is one consumer group (`group-id` = service name). The two copies of a service share
the three partitions, so each event is handled by one copy. The broker's auto-create is off: topics
come only from `Topics.java`, with these settings.

### Database per service

Three PostgreSQL servers (`auth-db`, `catalog-db`, `booking-db`), each with its own user and password.
There is no foreign key between services and no service opens another service's database. Each
service runs its own Flyway migrations from its own `src/main/resources/db/migration`.

### Gateway and load balancer

`gateway/Caddyfile`:

| Path | Goes to |
|---|---|
| `/api/v1/auth/*`, `/api/me` | auth-service |
| `/api/v1/tutors[/*]`, `/api/v1/students[/*]`, `/api/v1/account` | catalog-service |
| `/api/v1/lessons[/*]` | booking-service |
| `/health/auth`, `/health/catalog`, `/health/booking` | that service's `/actuator/health` |
| `/docs/auth/swagger-ui.html` (and catalog, booking) | that service's API contract |
| any other `/api/*` | 404 from the gateway |
| everything else | the React page in `gateway/site` |

Every service runs as two copies (`replicas: 2`). Docker's DNS answers a service name with every copy's
address, and Caddy asks again every 5 seconds (`dynamic a`). Requests take turns (`round_robin`).
A copy that cannot be reached is skipped for 30 seconds, and the request goes to another copy, so
stopping one copy loses no request. Every answer carries `X-Instance: <service>/<container>`, which
shows the turns.

### Tokens across services

auth-service is the only one that signs (HS256, `TokenConfig`). All three check every request with the
same key (`JwtConfig` in common, `CSS_JWT_SECRET`), so catalog and booking need no call to auth-service
to know who is calling. The `pid` claim is the caller's student or tutor id. `Caller.from(...)` reads
`sub`, the role and `pid`, never a request body.

### Right after sign-up

The profile is made a moment after the account (Kafka, under a second). If the page asks for
`GET /api/v1/account` before that, catalog-service answers 404 and the page asks again
(`loadAccount` in `frontend/src/lib/api.ts`). Booking needs the student's copy too: a student who books
within that second gets 404 and can retry.

## Core item

The core item is a lesson. A lesson has a business key, subject, tutor, and a lifecycle status.
The database id is a surrogate UUID; the business key is the human-facing identity.

| Status | Meaning |
|---|---|
| `REQUESTED` | The vendor has requested a lesson. |
| `CONFIRMED` | The lesson is confirmed and payment can be released. |
| `COMPLETED` | The lesson has happened. |
| `CANCELLED` | The lesson will not happen. |

The database CHECK constraint and `LessonStatus` use these four uppercase words. Keeping the rule
in the database matters because another client must not be able to write an unknown status.

## Module structure

`pom.xml` is the parent of five Maven modules. `mvn verify` builds and tests all of them.

```text
common/            a library jar, no main class: errors (ApiException, GlobalExceptionHandler),
                   correlation id, the token check (ApiSecurity, JwtConfig, Caller), the outbox
                   (Outbox, OutboxRelay), the Kafka topics and the event records, X-Instance
auth-service/      AuthServiceApplication: AuthController, MeController, AccountService, TokenService
catalog-service/   CatalogServiceApplication: TutorController, StudentController, AccountController,
                   ProfileService, AccountRegisteredListener, LessonCompletedListener
booking-service/   BookingServiceApplication: LessonController, BookingController, LessonWorkflowService,
                   the lesson rules, the payment client, ProfileCreatedListener
gateway/           Caddyfile, Dockerfile, site/ (the built page); its tests read both
frontend/          the React page; `npm run build` writes gateway/site
e2e/smoke.sh       the whole stack through the gateway
```

Inside each service a request still flows controller -> service -> repository -> database, in the
same packages as before (`controller/`, `service/`, `repository/`, `entity/`, `model/`, `dto/`, ...).
`model` and `rule` import no Spring, no `java.sql`, no `jakarta.persistence` and no `jakarta.validation`.
`LessonEntity` never leaves the repository and service layer, so Jackson never sees it.

## Storage

Each service has its own migrations in `<service>/src/main/resources/db/migration/` and runs them on
its own database: auth-db `V1__create_app_user`, `V2__create_outbox`; catalog-db
`V1__create_tutor_and_student`, `V2__create_taught_lesson`, `V3__create_outbox`; booking-db
`V1__create_profile_copies`, `V2__create_lesson`, `V3__create_outbox`. The history below is how the
lesson table grew in the monolith; the microservices start from its final shape.

`V1__create_lesson.sql` creates the original lesson table:

```sql
CREATE TABLE lesson (
  id            uuid PRIMARY KEY,
  business_key  text NOT NULL UNIQUE,
  status        text NOT NULL,
  subject       text NOT NULL,
  created_at    timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT lesson_status_known
    CHECK (status IN ('REQUESTED', 'CONFIRMED', 'COMPLETED', 'CANCELLED'))
);
```

`V2__add_tutor.sql` adds the tutor column with a value for existing rows:

```sql
ALTER TABLE lesson
  ADD COLUMN tutor text NOT NULL DEFAULT 'UNASSIGNED';
```

`V3__create_tutor_and_student.sql` adds two tables and links a lesson to them:

```sql
CREATE TABLE tutor (
  id uuid PRIMARY KEY, name text NOT NULL, email text NOT NULL UNIQUE, subject text NOT NULL,
  hourly_rate numeric(10, 2) NOT NULL CHECK (hourly_rate > 0), created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE student (
  id uuid PRIMARY KEY, name text NOT NULL, email text NOT NULL UNIQUE,
  created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE lesson
  ADD COLUMN tutor_id   uuid REFERENCES tutor (id),
  ADD COLUMN student_id uuid REFERENCES student (id);
```

Both links are optional, so lessons created before V3, or without a tutor yet, stay valid. When a
lesson is created with a `tutorId`, the V2 `tutor` text column gets that tutor's name instead of
`UNASSIGNED`.

On startup, Flyway applies pending migrations first. Hibernate then runs with
`spring.jpa.hibernate.ddl-auto: validate` and compares `LessonEntity` with the table. A mismatch
stops startup. Hibernate never creates or alters a table; `update` and `create` are not used because
schema changes must be explicit, reviewable, and repeatable in deployment.

Flyway records each applied migration in `flyway_schema_history`: its version, description,
checksum, installation order, and success. An applied file is frozen because changing its bytes
changes its checksum. The next change is always a new `V<n>` file. V1 was not edited to add
`tutor`; that change is V2.

Three more files followed for accounts and booking, each a new version and none an edit:

| File | Change |
|---|---|
| `V4__create_app_user.sql` | The `app_user` table: unique username, BCrypt hash, role CHECK, link to a student or tutor row |
| `V5__add_tutor_bio.sql` | `tutor.bio text NOT NULL DEFAULT ''`, so existing tutors stay valid |
| `V6__add_lesson_starts_at.sql` | `lesson.starts_at timestamptz`, optional, so lessons made before booking stay valid |

After all six migrations have run, the history query is:

```text
SELECT installed_rank, version, description, success FROM flyway_schema_history ORDER BY installed_rank;

 installed_rank | version |       description        | success
----------------+---------+--------------------------+---------
              1 | 1       | create lesson            | t
              2 | 2       | add tutor                | t
              3 | 3       | create tutor and student | t
              4 | 4       | create app user          | t
              5 | 5       | add tutor bio            | t
              6 | 6       | add lesson starts at     | t
(6 rows)
```

There is no standalone schema source outside the migrations. One owner of the schema prevents a
test or a manual startup script from drifting away from the versioned database history.

The surrogate `id` is the stable database primary key. `business_key` is a separate `UNIQUE`
constraint because it is the lesson identity used by vendor requests. `status` has the
`lesson_status_known` CHECK constraint shown above.

`LessonEntity` maps those columns. Java sets the UUID, so there is no `@GeneratedValue`.
`created_at` is left to PostgreSQL's `DEFAULT now()` with `insertable = false`; `status` is stored
as the CHECK words, and `tutor` is the non-null column added by V2.

`LessonRepository` receives an `EntityManager`. It uses `persist`, not Spring Data `save()`: the UUID is
already set, and `save()` would check whether that id exists first. Its count and status queries
are JPQL over entity fields such as `l.businessKey`, and `flush()` sends pending SQL to PostgreSQL.
`LessonMapper` is a plain class with static methods. Status mapping lives outside the repository
because repository exception translation would wrap an `IllegalStateException` from an unknown
database value in `InvalidDataAccessApiUsageException`.

## Transactions and isolation

`@Transactional` sits on `LessonRegistrationService`, the service boundary. One public registration
method is one transaction. `status` is a read-only transaction, `open-in-view` is false, and the
service never returns `LessonEntity`.

`persist` only makes Hibernate remember the row. `flush()` is inside the `try`, so the INSERT is
sent while the `DataIntegrityViolationException` catch is active. A PostgreSQL SQLState `23505`
becomes `DuplicateLessonException`; CHECK and NOT NULL violations are rethrown. Without the flush, the
constraint error would appear at commit, outside the catch.

`DuplicateLessonException` is unchecked, so Spring rolls the transaction back. A catch that returned
normally could commit a half-write: the kind of bug that fails at 02:00 when nobody is watching.
`insertTwice` is one transaction, so its first insert is rolled back too and the count is 0. Two
`register` calls are two transactions, so the first committed request stays and the count is 1.

PostgreSQL's default isolation is `READ COMMITTED`. There are no dirty reads: another transaction
does not see uncommitted rows, and each statement sees rows committed before that statement began.
This is why the integration tests are not `@Transactional`: each count is its own query and sees
only committed rows. `REPEATABLE READ` keeps one transaction's snapshot stable; `SERIALIZABLE`
also detects conflicts so the result is equivalent to a serial order. This project does not need
either stricter level.

## REST API

The lesson rules stay plain Java; HTTP is an adapter. Another team gets a URL, a JSON body and a status code.

| Call | Meaning |
|---|---|
| `POST /api/v1/lessons` | Create one lesson |
| `GET /api/v1/lessons/{id}` | Read that lesson by its UUID |
| `POST /api/v1/tutors` | Create a tutor: name, email (unique), subject, hourly rate |
| `GET /api/v1/tutors/{id}` | Read that tutor by its UUID |
| `POST /api/v1/students` | Create a student: name, email (unique) |
| `GET /api/v1/students/{id}` | Read that student by its UUID |
| `POST /api/v1/auth/register` | Sign up as a student or tutor; answers **201** with a token, like login |
| `GET /api/v1/account` | My profile: name, email, role, and a tutor's subject, price and bio |
| `GET /api/v1/tutors` | The public tutor catalogue, no token needed and no emails |
| `POST /api/v1/lessons/book` | A student books a tutor for one hour (`tutorId`, `subject`, `startsAt`) |
| `GET /api/v1/lessons/mine` | My lessons: a tutor's teaching or a student's bookings, with names and price |
| `POST /api/v1/lessons/{id}/confirm` | Tutor: `REQUESTED` → `CONFIRMED`, payment hold placed (the locked action) |
| `POST /api/v1/lessons/{id}/complete` | Tutor: `CONFIRMED` → `COMPLETED`, hold released |
| `POST /api/v1/lessons/{id}/cancel` | The lesson's tutor or student: → `CANCELLED`, a held payment is refunded |

A lesson may name an existing tutor and student with the optional `tutorId` and `studentId`
fields. Old clients that send only `businessKey` and `subject` keep working on v1. An unknown
`tutorId` or `studentId` is **404** and writes nothing; a second tutor or student with the same
email is **409** `DUPLICATE`.

```json
{ "businessKey": "LES-2026-0500", "subject": "Algebra",
  "tutorId": "<tutor uuid>", "studentId": "<student uuid>" }
```

The version sits in the path. The path id is the row's UUID from Lab 3; the business key stays in
the body. There is no `PUT`, `PATCH` or `DELETE`; statuses move only through the three verbs above,
and a `GET` never registers, moves or flushes anything. The assignment's `title` is this product's `subject`.

Create request (both fields required, `subject` at most 120 characters):

```json
{ "businessKey": "LES-2026-0042", "subject": "Algebra" }
```

A good create answers **201** with a `Location` header that is the `GET` for the new UUID:

```text
HTTP/1.1 201
Location: http://localhost:8080/api/v1/lessons/ae61b8be-ee78-4768-8b15-cfea4c906bd3

{"id":"ae61b8be-ee78-4768-8b15-cfea4c906bd3","businessKey":"LES-2026-0042","status":"REQUESTED","subject":"Algebra"}
```

`CreateLessonRequest` carries `@NotBlank` and `@Size(max = 120)` in the `dto` package, and
`@Valid` runs before the service: a bad body never reaches `LessonRegistrationService`. `LessonResponse`
is built from the model `Lesson`, never from `LessonEntity`, so `tutor` and `created_at` stay off
the wire. A new lesson starts as `REQUESTED` with the tutor `UNASSIGNED`; `status` is the same
token the CHECK constraint stores.

### Outcomes

The status is the outcome. A 200 whose body hides an error would be a bug.

| Situation | Status | `code` | `message` |
|---|---|---|---|
| Row inserted | 201 | — | body is the lesson |
| Lesson found by UUID | 200 | — | body is the lesson |
| `subject` or `businessKey` blank | 400 | `VALIDATION` | `subject must not be blank` |
| `subject` longer than 120 | 400 | `VALIDATION` | `subject size must be between 0 and 120` |
| Path id is not a UUID | 400 | `VALIDATION` | `id must be a UUID` |
| Body is not JSON | 400 | `VALIDATION` | `body must be JSON` |
| UUID parses and is not in the table | 404 | `NOT_FOUND` | `lesson not found: <uuid>` |
| Business key already stored | 409 | `DUPLICATE` | `duplicate lesson: <business key>` |
| Wrong `Content-Type` | 415 | `UNSUPPORTED` | `content type must be application/json` |
| Unknown path / wrong method | 404 / 405 | `NOT_FOUND` / `METHOD_NOT_ALLOWED` | `no such path` / `method not allowed` |
| A bug nobody mapped | 500 | `INTERNAL` | `unexpected error` |

When several fields fail, the message names the first one by field name, so the answer is stable.

409 is the Lab 3 `DuplicateLessonException`, now visible to the caller. The first committed row stays:

| After this call | Rows for that business key |
|---|---|
| 201 with a real subject | 1 |
| 400 subject blank | unchanged (0 on a first attempt) |
| 200 GET by UUID | unchanged |
| 409 same key again | 1 |
| 201 on a different key | 1 for each key |

### Error body and correlation id

Every failure body has exactly three fields:

```json
{ "code": "DUPLICATE", "message": "duplicate lesson: LES-2026-0042", "correlationId": "demo-1" }
```

`GlobalExceptionHandler` is the only class that knows 400, 404, 409, 415 and 500. `LessonNotFoundException` and
`DuplicateLessonException` are plain unchecked exceptions without a Spring import. The advice reads
`X-Correlation-Id`: if the caller sent one, the body repeats it; if it is missing or blank, a new
UUID is minted. A 500 logs the exception with the correlation id, but the exception text and class
name never go into the body.

Boot's own error payload is switched off too, for anything that bypasses the advice:
`server.error.include-stacktrace`, `include-message` and `include-binding-errors` are `never`, and
`include-exception` is `false`.

### Contract and versioning

springdoc publishes the contract at `/v3/api-docs` and the UI at `/swagger-ui.html`; both open
without a token, and the UI's Authorize button sends `Bearer <token>`. Login lists 200, 400 and
401; confirm lists 200, 400, 401, 403, 404 and 409; `/api/me` lists 200 and 401. Create lists
201, 400 and 409; get lists 200 and 404. `businessKey` and `subject` are required, and the response
schema is `LessonResponse`, not the entity.

| Still `/api/v1` | Needs `/api/v2`, v1 left alone |
|---|---|
| A new optional field old clients can ignore | Renaming `subject` |
| Clearer message text | 201 becoming 200 without `Location` |
| | A status token becoming a number |

## Security

Two questions stand in front of every controller. **Who are you?** fails as **401**. **May you do
this?** fails as **403**. A caller logs in once at `POST /api/v1/auth/login`, receives a signed JWT,
and sends it as `Authorization: Bearer <token>` on every other call.

### Roles

| Role | Who | May |
|---|---|---|
| `STUDENT` (junior) | A student who books lessons | Create and read lessons, tutors and students |
| `TUTOR` (senior) | A tutor who teaches them | Everything a student may, and confirm a requested lesson |

The locked action is `POST /api/v1/lessons/{id}/confirm`: it moves a lesson from `REQUESTED` to
`CONFIRMED` and places the payment hold, so only a tutor may do it. It is a status change, not a
delete; the row stays.

### Rules

The filter chain follows this table from top to bottom. The first matching row wins. The numbers are
the numbered comments in `SecurityConfig`.

| # | Action | `STUDENT` | `TUTOR` | No token |
|---|---|---|---|---|
| 1 | `POST /api/v1/auth/login`, `POST /api/v1/auth/register` | anyone | anyone | allowed |
| 2 | The page: `GET /`, `/index.html`, `/app.css`, `/app.js` | anyone | anyone | allowed |
| 3 | `GET /actuator/**`: only `health` and `info` are exposed, every other path is **404** | anyone | anyone | allowed |
| 4 | springdoc: `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**` | anyone | anyone | allowed |
| 5 | The public catalogue: `GET /api/v1/tutors` (this exact path only) | anyone | anyone | allowed |
| 6 | Confirm or complete a lesson: `POST /api/v1/lessons/{id}/confirm`, `/complete` | **403** | yes | 401 |
| 7 | Book a tutor: `POST /api/v1/lessons/book` | yes | **403** | 401 |
| 8 | `GET /api/me` | yes | yes | 401 |
| 9 | Everything else in `/api/v1/**`: create and read lessons, tutors and students, `mine`, `cancel`, `account` | yes | yes | 401 |
| 10 | Anything else | 403 | 403 | 401 |

`SecurityConfig` is this table in code. Rows 6 and 7 sit above row 9: with the wide rule first, a
student would match it and confirm. Row 5 names one exact path, so `/api/v1/tutors/{id}` still needs a
token, and the list it opens carries no email. `anyRequest().denyAll()` closes every path a teammate
adds later and forgets to list. CSRF is off and sessions are `STATELESS` because the credential is a
header, never a cookie; there is no form login, no HTTP Basic and no server-side logout.

**Whose lesson is it?** The role is checked first, by the URL rule and again by `@PreAuthorize`.
`LessonWorkflowService` then checks ownership: a lesson booked with a tutor may only be confirmed,
completed or cancelled by **that** tutor, and cancelled by its own student. Another tutor gets
**403** `FORBIDDEN`, `not your lesson`, and the row does not change. A lesson with no tutor yet (made by
`POST /api/v1/lessons`, as in Lab 5) is decided by the role alone.

### Login and the token

`POST /api/v1/auth/login` is the only call that sees a password.

```json
{ "username": "aliya", "password": "student-dev" }
```

| Login | Status | Body |
|---|---|---|
| Known user, right password | 200 | `{"accessToken":"eyJ...","tokenType":"Bearer","expiresIn":900}` |
| Unknown user | 401 | `UNAUTHENTICATED`, `bad username or password` |
| Known user, wrong password | 401 | the same message |
| Blank username or password | 400 | `VALIDATION`, `username must not be blank` |

The two 401 rows are one message, so the answer does not tell an attacker which names exist.
`AuthenticationManager` compares the typed password with the BCrypt hash; `TokenService` signs an
HS256 token that lives 15 minutes (`expiresIn` is seconds). The decoded payload of Aliya's token:

```json
{ "iss": "tutoring", "sub": "aliya", "roles": ["STUDENT"], "iat": 1795246800, "exp": 1795247700 }
```

`roles` carries the name without `ROLE_`; the decoder's converter adds the prefix back, so
`hasRole("TUTOR")` finds `ROLE_TUTOR`. Anyone can read the payload, so it holds no email, phone or
password. Changing `STUDENT` to `TUTOR` breaks the signature and the call is 401.

### Accounts and sign-up

Accounts live in the `app_user` table (`V4__create_app_user.sql`): username (unique), a BCrypt
`password_hash`, the role (`STUDENT` or `TUTOR`, a CHECK constraint), and a link to the person's
`student` or `tutor` row. A second CHECK makes a student account point at a student row and a tutor
account at a tutor row.

Login asks `AccountUsers` (a `UserDetailsService`) for the row by name; Spring compares the typed
password with the hash. An unknown name and a wrong password are the same 401.

`POST /api/v1/auth/register` is one transaction in `AccountService.register`: it writes the student or
tutor row, then the account row with `passwordEncoder.encode(password)`. A taken username or email is
**409** `DUPLICATE` and neither row stays. A tutor without a subject or price is **400**. The role in
the sign-up body picks the kind of account once; every later call takes the role from the signed
token, never from JSON. After sign-up the controller logs in with the same name and password, so a
new account gets exactly the token a returning one gets.

```json
{ "username": "madina", "password": "correct-horse", "role": "TUTOR", "name": "Madina Sultan",
  "email": "madina@example.com", "subject": "Biology", "hourlyRate": 20.00, "bio": "Cells and genes." }
```

| Sign-up | Status | Body |
|---|---|---|
| New name and email | 201 | the token, `Location: /api/v1/account` |
| Username taken (also `aliya` and `dana`) | 409 | `DUPLICATE`, `username already taken: madina` |
| Email taken | 409 | `DUPLICATE`, `email already exists: madina@example.com` |
| Password under 8 or over 72 characters | 400 | `VALIDATION`, `password size must be between 8 and 72` |
| Role not `STUDENT` or `TUTOR` | 400 | `VALIDATION`, `role must be STUDENT or TUTOR` |
| Tutor without a subject | 400 | `VALIDATION`, `subject is required for a tutor` |

### Dev users

`DevUsersConfig` is `@Profile("dev")`. At start-up it registers each missing classroom account
through `AccountService`, the same path as the sign-up form, so the passwords are BCrypt hashes in
the table and never text. Prod registers nobody.

| Username | Password | Role |
|---|---|---|
| `aliya` | `student-dev` | `STUDENT` |
| `dana` | `tutor-dev` | `TUTOR` (Algebra, $25) |
| `timur`, `mira`, `arman`, `sofia`, `erik`, `aigerim` | `tutor-dev` | `TUTOR`, so the catalogue is not empty |

### The secret

| File | `app.jwt.secret` |
|---|---|
| `application.yaml` | none (only `app.jwt.issuer: tutoring`) |
| `application-dev.yaml` | a classroom value of 32+ characters |
| `application-prod.yaml` | `${CSS_JWT_SECRET}`, no default |

`JwtProperties` is validated: a secret shorter than 32 characters stops the boot, and so does a
missing `CSS_JWT_SECRET` in prod. `src/main/java` holds no secret literal; `ProfileFilesTest` fails
if the dev secret or a plain-text password prefix appears there.

### 401 and 403 bodies

401 and 403 are decided in the filters, before any controller, so `@RestControllerAdvice` never
sees them. `SecurityErrors` is the entry point and the access-denied handler and writes the Lab 4
error record, with the id `CorrelationFilter` chose (see *Correlation id* below).

| Check, in order | Fails as |
|---|---|
| No `Authorization: Bearer` (Basic does not count) | 401 `UNAUTHENTICATED`, `valid token required` |
| Not three base64url pieces | 401 |
| Signature is not our secret | 401 |
| Expired, or `iss` is not `tutoring` | 401 |
| Role is not allowed | 403 `FORBIDDEN`, `not allowed for your role` |

```json
{ "code": "FORBIDDEN", "message": "not allowed for your role", "correlationId": "demo-7" }
```

### The locked action

`POST /api/v1/lessons/{id}/confirm` takes the row's UUID and no body. The controller passes
`Authentication.getName()` to `LessonWorkflowService.confirm`, so a JSON `actor` or `role` field is
ignored. The method carries `@PreAuthorize("hasRole('TUTOR')")` (enabled by `@EnableMethodSecurity`):
the same role as the URL rule, a second lock on the same door. The rules in `rule/` stay plain Java.

| Call | Result |
|---|---|
| No token | 401; the service method is not called |
| `STUDENT` | 403; the service method is not called and the row stays `REQUESTED` |
| `TUTOR`, lesson `REQUESTED` | 200 with `"status":"CONFIRMED"`; the payment hold is placed; the log says `lesson LES-2026-0042 confirmed by dana` |
| `TUTOR`, the rules refuse (already `CONFIRMED`, `COMPLETED` or `CANCELLED`) | 409 `INVALID_TRANSITION`; the row does not change |
| `TUTOR`, unknown UUID | 404 `NOT_FOUND` |

### Who am I

`GET /api/me` returns what the filter put into the `SecurityContext` for this request:

```json
{ "username": "aliya", "authorities": ["ROLE_STUDENT"] }
```

### The page

`http://localhost:8080/` is our own page, served by the same Spring Boot process from
`gateway/site/`: `index.html`, `app.css` and `app.js`, served by Caddy.
Same origin, so there is no CORS bean. `formLogin` stays off, so Spring's "Please sign in" page never
appears.

The page is a React 19 + TypeScript app in `frontend/`, built with Vite. `npm run build` writes exactly
those three files (no hashed chunks); the built files are committed, so `mvn spring-boot:run` needs no
Node. Motion does the animations and lucide-react the icons.

```text
cd frontend
npm install
npm run dev      # http://localhost:5173, API calls forwarded to :8080 (one origin, no CORS)
npm run build    # writes ../gateway/site/{index.html,app.js,app.css}
```

| Signed out | Student | Tutor |
|---|---|---|
| Landing page, live tutor catalogue with search, subject chips and sort, the two roles, dev users | Book a tutor: pick a day and an hour, see the price | Teaching desk: requests to confirm or decline, confirmed schedule to complete or cancel |
| Log in or sign up as a student or tutor | My lessons: upcoming and history, cancel, and a Confirm button that shows the server's 403 | Earnings and money on hold |

- The token is kept in one variable inside `frontend/src/lib/api.ts`: not in `localStorage`,
  `sessionStorage`, a cookie, the URL or the page text. React components only ever see the username,
  the role from `GET /api/me` and the expiry time.
- `dropToken` is the one place the token is forgotten: log out, the 15-minute expiry, or a 401 on a
  signed-in call. The session ring in the top bar counts the 15 minutes down.
- Every call sends `X-Correlation-Id`. Each answer shows as a receipt: a sentence, then the HTTP
  status, and on an error `code`, `message` and `correlationId`. No stack trace.
- The request log (bottom left) lists what the page sent: method, path, status, code and correlation
  id. Never a body, never the token.

| Step in the browser | Result on the page |
|---|---|
| Open `/` | The tutoring marketplace page, not a Spring login |
| Sign in as `aliya` with a wrong password | 401 `UNAUTHENTICATED`, `bad username or password`; the form stays |
| Sign in as `aliya` / `student-dev` | `aliya`, role `STUDENT`, 15:00; no token on the page |
| Book Dana for an hour | 201, status `REQUESTED` |
| Confirm lesson | 403 `FORBIDDEN`; "the row did not change: status is still REQUESTED" |
| Log out, sign in as `dana` / `tutor-dev`, confirm | 200, status `CONFIRMED` |
| Log out, read lesson | 401 `UNAUTHENTICATED`, `valid token required` |

## Configuration and profiles

Nothing that varies between a laptop and a server is a Java string. `src/main/java` contains no
`jdbc:postgresql` and no `http://` literal; `ProfileFilesTest` fails if one appears.

| File | Holds |
|---|---|
| `application.yaml` | What every run shares: `ddl-auto: validate`, `open-in-view: false`, Flyway, the error leak settings, actuator exposure, and `spring.profiles.default: dev`. No URL and no password. |
| `application-dev.yaml` | The laptop, per service: PostgreSQL `localhost:5433/auth`, `5434/catalog` or `5435/booking` (user and password = the name), Kafka `localhost:9094`, port 8081/8082/8083; booking also the payment provider at `http://localhost:9090` with a `2s` timeout. |
| `application-prod.yaml` | Reads `CSS_DB_URL`, `CSS_DB_USER`, `CSS_DB_PASSWORD`, `CSS_PAYMENT_URL` and `CSS_JWT_SECRET` from the environment. No default secret. |

A boot with no flag uses `dev`. Production sets `SPRING_PROFILES_ACTIVE=prod` and the variables;
the committed files never set an active profile.

`DownstreamProperties` binds `app.downstream.base-url` and `app.downstream.timeout` with
`@ConfigurationProperties`. The timeout is a `Duration` (`2s`), not an int multiplied in Java. Both
values are validated, so a profile without them fails at start-up rather than at the first payment.
`ClientConfig.downstream` builds the `RestClient` from it: base URL, connect timeout and read timeout
are that one `Duration`. The `200ms` value exists only in `HttpPaymentClientTest`.

## Actuator

Only `health` and `info` are exposed, and health hides its details, so its payload never lists the
datasource URL.

| Call | Result |
|---|---|
| `GET /actuator/health` | **200** `{"status":"UP"}` |
| `GET /actuator/info` | **200** with the product name |
| `GET /actuator/env`, `/heapdump`, `/metrics`, `/beans`, `/shutdown` | **404**, with or without a token: not exposed, so they do not exist |

## Tests

| Test class | Kind | What it proves |
|---|---|---|
| `TutoringApplicationTest` | `@SpringBootTest` integration | The application context and JPA entity model start. |
| `DuplicateLessonExceptionTest` | Unit | Duplicate lesson error text and unchecked exception behavior. |
| `LessonIdTest` | Unit | Lesson id value behavior. Its malformed-format test is disabled because format validation is not implemented yet. |
| `LessonPolicyTest` | Unit | Status transition policy using `@CsvSource` and `assertAll`. |
| `TransitionRuleTest` | Unit | Transition rules, grouped with `@Nested`, `@CsvSource`, and `assertAll`. |
| `UnpaidCannotCompleteTest` | Unit | An unpaid lesson cannot be completed. |
| `VendorLessonPayloadTest` | Unit | Vendor payload value behavior. |
| `LessonServicePaymentTest` | Mockito | A mocked `PaymentPort` receives the payment calls. |
| `LessonServiceTest` | `@SpringBootTest` integration | Lesson service wiring and rule behavior. |
| `LessonRegistrationServiceTest` | `@SpringBootTest` integration | Registration, tutor persistence, duplicate translation, and the committed counts 0 and 1. It is not `@Transactional`. |
| `FlywayMigrationTest` | Migration integration | V1 to V6 are the six successful migrations in order and the old standalone resource is absent. |
| `LessonRepositoryTest` | PostgreSQL `@DataJpaTest` slice | EntityManager `persist`, JPQL count/status access, status CHECK values, parameter binding, and flush-time integrity errors. |
| `LessonMapperTest` | Unit | Every status maps to and from its database word; unknown and null values fail. |
| `SchemaTest` | `@SpringBootTest` integration | Database constraints and the V2 tutor default. |
| `TransactionIsolationTest` | `@SpringBootTest` integration | PostgreSQL's default isolation, invisible uncommitted rows, and rollback visibility. It is not `@Transactional`. |
| `LessonTest`, `LessonNotFoundExceptionTest` | Unit | The model view of a stored lesson and the unchecked not-found exception. |
| `LessonControllerTest` | `@WebMvcTest` web slice | Service mocked, no PostgreSQL: 201 with `Location` and the first status, 200 by UUID, every 400 text, 404, 409, 415, a 500 that leaks nothing, the three-field error body, and the echoed or minted correlation id. |
| `LessonApiTest` | `@SpringBootTest` + MockMvc on PostgreSQL | A second POST of the same business key is 409, the row count stays 1, and `Location` returns the first row. |
| `OpenApiContractTest` | `@SpringBootTest` + MockMvc | `/v3/api-docs` lists 201, 400, 409 on create and 200, 404 on get, the required fields, and no entity schema. |
| `DownstreamPropertiesTest` | `ApplicationContextRunner` | `app.downstream` binds a URI and a `Duration`; a missing value stops the start-up. |
| `ProfileFilesTest` | Unit, reads the yaml text | The shared file holds no URL or password and defaults to `dev`; dev is localhost; prod is only env placeholders, and `deploy/compose.yaml` sets every one without a default; the error leak and actuator exposure settings; no URL literal in `src/main/java`. |
| `DevProfileTest` | `@SpringBootTest` on `dev` | The bound values after a real boot: `http://localhost:9090`, 2 seconds, the localhost `css` database, and the port is the `HttpPaymentClient`. No socket is opened. |
| `HttpPaymentClientTest` | Unit, real socket, no Spring | JDK `HttpServer` on `127.0.0.1`: a 1-second sleep against a 200ms client is `DownstreamUnavailable`; a fast 503 is unavailable after exactly 1 call; 400 is rejected after 1 call; connection refused is unavailable; the outbound POST carries `X-Correlation-Id`; 429/5xx vs other 4xx mapping. |
| `CorrelationFilterTest` | `@WebMvcTest` + `SecurityConfig` + `CorrelationFilter` | A clean header is echoed; no header, 65 characters or a space become one UUID that is the same in the header and the body; 401 and 403 bodies carry the filter's id; the `/error` dispatch keeps it. |
| `PaymentDownstreamTest` | `@SpringBootTest` + MockMvc on PostgreSQL + stub provider | The Downstream column: 503/429 -> 503 `DOWNSTREAM`, 400 -> 422 `DOWNSTREAM_REJECTED`, row stays `REQUESTED`, 1 POST each; 201 -> `CONFIRMED`, a repeat confirm makes no second call; the log line has `correlationId=` and no subject or token. |
| `ActuatorTest` | `@SpringBootTest` + MockMvc | Health is 200 UP without details, info names the product, and `env`, `heapdump`, `beans`, `shutdown` are 404. |
| `SecurityRulesTest` | `@WebMvcTest` + `SecurityConfig`, services mocked, `jwt()` | The README rules table: no token 401 `UNAUTHENTICATED`, a student's confirm 403 `FORBIDDEN`, a tutor's confirm 200 with the token's subject as actor, a refused move 409, `/api/me`, health open; refused calls never reach the mocks. |
| `AuthControllerTest` | `@WebMvcTest` + `SecurityConfig` | Login 200 with `Bearer` and 900, both bad logins the same 401, blank fields 400 without a password check. A refused login logs `login refused for <name> [<correlationId>]`: never the password, one line even if the name holds a line break, and the same id as the error body. |
| `TokenServiceTest` | Unit, no web layer | A token issued with a test secret decodes with the same secret: subject, `roles` without `ROLE_`, `iss`, 15 minutes; another issuer or secret rejects it. |
| `DevUsersTest` | `@SpringBootTest` on PostgreSQL | The dev accounts in `app_user`: BCrypt hashes, two hashes of one password differ, `ROLE_` prefixes, each account linked to its profile row, one exception for wrong password and unknown user. |
| `SignUpApiTest` | `@SpringBootTest` + MockMvc on PostgreSQL | Sign-up answers 201 with a token that works on `/api/me`; the hash is BCrypt; a new tutor shows in the public catalogue without an email; a taken username or email is 409 and writes no half; a tutor without a subject and bad fields are 400. |
| `BookingFlowTest` | `@SpringBootTest` + MockMvc on PostgreSQL | aliya books dana with real tokens; each side sees its own lessons; a tutor cannot book; a clashing hour is 409 `SLOT_TAKEN`, a past one 400; dana confirms and completes; another tutor gets 403 `not your lesson`; a student may cancel but not complete. |
| `TokenCheckTest` | `@SpringBootTest` + MockMvc, real decoder | Each row of the token check: no header, `Bearer hello`, another secret, expired, `iss` helpdesk, Basic, an unknown role, a path outside the table. |
| `LoginApiTest` | `@SpringBootTest` + MockMvc | The real dev users and signer: dana's token decodes to `TUTOR`; the two bad logins are byte-for-byte the same body. |
| `LessonWorkflowServiceTest` | `@SpringBootTest` on PostgreSQL | `@PreAuthorize` without HTTP: a student and an anonymous caller are denied and the row stays; a tutor confirms; a second confirm or a cancelled lesson is refused. |
| `AuthFlowTest` | `@SpringBootTest` + MockMvc on PostgreSQL | The marker's path with real tokens: 403 and the row unchanged, 200 `CONFIRMED`, 409, 401 after logout; the log names dana and holds no token or password. |
| `AuthPageTest` | `@SpringBootTest` + MockMvc | `/` is our page shell and `app.js` carries the product, roles, dev users and the password field, with no Spring login form; the page files need no token, the bundle stores nothing; `/api` stays 401. |
| `AuthPageScriptTest` | Unit, reads `frontend/src` | One `dropToken` clears the token; logout, expiry and a rejected token all go through it; no file in `frontend/src` touches storage, cookies or the URL. |
| `TutorStudentApiTest` | `@SpringBootTest` + MockMvc on PostgreSQL | Tutors and students: create with `Location`, read by UUID, 409 on a taken email (one row stays), 400 on a bad email or rate, 404 on an unknown UUID. Lessons keep `tutorId`/`studentId` and the tutor's name; an unknown tutor or student is 404 and writes no lesson. |

Database tests run `DELETE FROM lesson` in `@BeforeEach` so each method starts with no lesson rows.
They never DROP the table: doing so would leave Flyway history saying the migration ran while the
table was gone. The JPA slice uses the real PostgreSQL database, keeps the existing application
context and exception translation configuration, and lets Flyway migrate before Hibernate
validates.

## Downstream

One call to another system: the **payment hold**, `POST {app.downstream.base-url}/payments/holds`
with body `{"lesson":"<business key>"}` and header `X-Correlation-Id`. It is a **required call before
the status change**: `POST /api/v1/lessons/{id}/confirm` moves `REQUESTED -> CONFIRMED` only after the
provider has held the student's money. **A timeout fails the confirm**: the portal sees **503**
`DOWNSTREAM` and the lesson stays `REQUESTED`.

| | Required call: payment hold before `CONFIRMED` |
|---|---|
| When | Before the status change; `row.setStatus` runs only after the hold returned 2xx |
| Timeout (2s), connection refused, 429 or 5xx | `DownstreamUnavailable` -> **503** `DOWNSTREAM`, `downstream unavailable`. Row unchanged: `REQUESTED` |
| Other 4xx (400, 401, 404, 409) | `DownstreamRejected` -> **422** `DOWNSTREAM_REJECTED`, `downstream rejected the request`. Row unchanged: `REQUESTED` |
| What we log | One INFO line: `correlationId=<id> ... payment hold for LES-... failed: downstream 503`. No subject, name, password or token |
| Second time | The POST is attempted **once**, no retry loop. If the lesson is already `CONFIRMED`, confirm returns it (200) and does **not** call the provider again |

- `DownstreamUnavailable` and `DownstreamRejected` extend `RuntimeException`, live in `model` (our
  domain package, no Spring import) and are the only exceptions `HttpPaymentClient` lets out.
- springdoc lists **422** and **503** on the confirm operation.
- Release (on complete) and refund (on cancel) stay log lines: this lab allows one outbound call.
- No read to retry: the product has no GET on the payment provider.

### Correlation id

`CorrelationFilter` runs at `HIGHEST_PRECEDENCE`, before Spring Security. It keeps a caller's
`X-Correlation-Id` when it is 1-64 characters with no whitespace, otherwise it mints one UUID. That one
value is in the response header, MDC, every error body (400, 401, 403, 404, 409, 422, 503: the advice and
`SecurityErrors` read it with `CorrelationId.current()`, nothing else mints), the outbound POST header,
and every log line via `logging.pattern.level: "%5p correlationId=%X{correlationId:-}"`.

We ship two signals: **logs** (with `correlationId=`) and **metrics**. The metrics are in-process:
the `RestClient` is built from Boot's `RestClient.Builder`, so Micrometer times every call.
`GET /actuator/metrics` stays **404**; `exposure.include` is `health,info,prometheus`.

### Monitoring: Prometheus, Loki and Grafana

Open **/grafana** (laptop: http://localhost:8080/grafana, `admin` / `admin`; server:
https://83-141-102-109.sslip.io/grafana, `admin` / `GRAFANA_PASSWORD` from `/opt/tutorly/.env`). The
"Tutorly" dashboard opens first. The configs are in `monitoring/`, and both compose files start everything.

| Container | Job |
|---|---|
| `prometheus` | every 15 s reads the numbers below and keeps them 7 days (`monitoring/prometheus.yml`) |
| the services | `/actuator/prometheus` on every copy (found via Docker DNS, like the gateway): requests, 5xx, response time, JVM heap, DB pool |
| `node-exporter` | the server: CPU, RAM, swap, disk, network, uptime |
| `cadvisor` | each container's CPU and memory (empty on Docker Desktop for Mac: it cannot read its image store) |
| `alloy` | reads every container's log from Docker and sends it to Loki, labelled `service` and `container` |
| `loki` | keeps the log lines 7 days (`monitoring/loki.yaml`) |
| `grafana` | the dashboard; data sources and dashboard are provisioned from `monitoring/grafana` |

None of them publishes a port: only Grafana is reachable, through the gateway, with a login.
`/actuator/prometheus` is read inside Docker only; the gateway answers 404 for `/docs/<service>/actuator`.
To see the server password: `ssh root@83.141.102.109 grep GRAFANA /opt/tutorly/.env`.

## Docker, CI and CD

One `Dockerfile` builds any Java service: `--build-arg SERVICE=booking-service`. The image is a JRE and
one jar, runs as user `app` (uid 10001), holds no password, and has a `HEALTHCHECK` on
`/actuator/health`. `gateway/Dockerfile` is Caddy with the Caddyfile and the built page.

`.github/workflows/ci.yml`, on every push and pull request:

| Job | What |
|---|---|
| `verify` | `mvn verify` with three PostgreSQL services (5433 auth, 5434 catalog, 5435 booking), dev profile |
| `e2e` | `docker compose up --build` (Kafka, three databases, two copies of each service, the gateway), then `e2e/smoke.sh` |
| `deploy` | only a push to `main`, only after both are green: four images to ghcr.io, then the VPS |

### CD: every green push to main goes live

Live: **https://83-141-102-109.sslip.io** (health: `/health/auth`, `/health/catalog`, `/health/booking`).

The `deploy` job:

1. builds and pushes `ghcr.io/uni-courses-css3004-eng-1/tutorly:{auth,catalog,booking,gateway}-<commit sha>`
   (and `<service>-latest`), four images as tags of the one package the workflow token may push to;
2. copies `deploy/compose.yaml` to `/opt/tutorly` on the VPS over SSH;
3. runs `docker compose pull` and `docker compose up -d --remove-orphans` with `TAG=<commit sha>`;
4. turns green only when all three services answer `UP` through the gateway over HTTPS within 10 minutes.

The server is a 1 vCPU / 1 GB Ubuntu 24.04 VPS (Hoster.kz, Astana) with 2 GB of swap. Each Java copy
uses about 230 MB (`-Xmx128m`, serial GC, C1 only), Kafka native about 240 MB, each PostgreSQL about
60 MB. Six copies use the swap, which is fine with no real traffic. `AUTH_REPLICAS`,
`CATALOG_REPLICAS` and `BOOKING_REPLICAS` in `.env` change the number of copies.

HTTPS is required, not decoration: the refresh cookie is `Secure`, so a browser only sends it back
over HTTPS. sslip.io resolves `83-141-102-109.sslip.io` to `83.141.102.109`, which gives the server
a certificate without buying a domain.

| Secret | Where | What |
|---|---|---|
| `AUTH_DB_PASSWORD`, `CATALOG_DB_PASSWORD`, `BOOKING_DB_PASSWORD`, `JWT_SECRET` | `/opt/tutorly/.env` on the server only, mode 600 | Random, made by `setup-server.sh`; never in git or GitHub |
| `DEPLOY_SSH_KEY` | GitHub secret | Private key of the `deploy` user (docker group, no password, no sudo) |
| `DEPLOY_KNOWN_HOSTS` | GitHub secret | The server's host key, so the job refuses an impostor server |
| `GITHUB_TOKEN` | Given to every run by GitHub | Pushes the images; the server logs in with it only for the pull, then logs out |

Roll back to an earlier commit on the server:

```text
ssh deploy@83.141.102.109
cd /opt/tutorly && TAG=<earlier commit sha> docker compose up -d
```

## Run it

The whole stack on a laptop (Docker, about 2 GB of memory):

```text
docker compose up --build -d      # Kafka, three databases, 2 x 3 services, the gateway
open http://localhost:8080        # the page; the API is under the same address
e2e/smoke.sh                      # sign-up -> Kafka -> booking -> confirm -> complete -> load balancer
docker compose down               # add -v to delete the data
```

One service from an IDE, against the containers (dev profile; auth 8081, catalog 8082, booking 8083):

```text
docker compose up -d auth-db catalog-db booking-db kafka
mvn -q verify
mvn -pl booking-service spring-boot:run
```

Tests use the same three databases on 5433, 5434 and 5435, in their own `test` schema, with no Kafka:
the relay is off, a test reads the outbox table to see what would be sent, and calls a listener's
method with the JSON Kafka would deliver.

Try the API through the gateway. Every API call except sign-up, login and the catalogue needs a token:

```text
TOKEN=$(curl -s -X POST localhost:8080/api/v1/auth/register -H 'Content-Type: application/json' \
  -d '{"password":"correct-horse","role":"STUDENT","name":"Aliya","email":"aliya@example.com"}' | jq -r .accessToken)
curl -i localhost:8080/api/me -H "Authorization: Bearer $TOKEN"          # auth-service
curl -i localhost:8080/api/v1/account -H "Authorization: Bearer $TOKEN"  # catalog-service
curl -i localhost:8080/api/v1/lessons/mine -H "Authorization: Bearer $TOKEN"  # booking-service
curl -sI localhost:8080/api/v1/tutors | grep -i x-instance               # run it twice: two copies
```

The contracts: `http://localhost:8080/docs/auth/swagger-ui.html`, `/docs/catalog/...`, `/docs/booking/...`.

### Database already has the old table?

If a database contains the lesson table but has no Flyway history, startup fails with:

```text
Found non-empty schema(s) "public" but no schema history table
```

Reset a local database by removing its volume, for example booking-db:

```text
docker compose rm -sf booking-db && docker volume rm tutorly-local_booking_data && docker compose up -d booking-db
```

Then run `mvn spring-boot:run` again. `baseline-on-migrate: false` is intentional and is not the
fix: setting it to true would mark V1 as done without running V1, leaving an empty database without
the lesson table.
