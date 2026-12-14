# Changelog

## Simpler Kafka
- One `KafkaProducer` class sends events straight to Kafka, like a plain Spring Kafka project
- Removed the transactional outbox, its relay and the dead-letter (`.DLT`) topics; new migrations drop the outbox table
- `compose.yaml` written out plainly: no YAML anchors, each service's settings in one place

## Microservices
- Split into auth-service, catalog-service and booking-service, plus a common library
- Database per service: auth-db, catalog-db, booking-db (three PostgreSQL servers)
- Kafka (KRaft): accounts.registered, catalog.profiles, lessons.completed; transactional outbox,
  idempotent listeners, retries and dead-letter topics
- Caddy gateway: path routing, round-robin load balancing over two copies of each service, the page
- The JWT carries the profile id (pid); every service checks the token itself
- CI: mvn verify against three databases, and an end-to-end job that runs the whole stack in Docker
- CD: four images, the whole stack on the VPS, health of every service through the gateway

## CD
- Deploy job: a green push to main builds the image, pushes it to ghcr.io and starts it on the VPS
- VPS stack: PostgreSQL, the app and Caddy (HTTPS via Let's Encrypt, payment stub) in deploy/compose.yaml
- Health check over HTTPS decides whether the deploy is green

## Rating 2
- REST: POST, GET, 201, 400, 404, 409 on lessons, tutors and students; booking and "my lessons"
- Security: login, two roles (STUDENT, TUTOR), 401, 403; confirm is TUTOR only
- Config: dev and prod, health and info; env, heapdump and metrics are 404
- Integration: payment hold before CONFIRMED, 2s timeout, 503 DOWNSTREAM / 422 DOWNSTREAM_REJECTED, correlation id, one log line
- Delivery: Dockerfile, Actions verify, local health 200
- Frozen: bug fixes only until the defense
