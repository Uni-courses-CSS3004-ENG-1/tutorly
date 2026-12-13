-- The profiles. A tutor or student made by sign-up has the id auth-service chose (the token's "pid");
-- one made with POST /api/v1/tutors or /students gets a new id here.
CREATE TABLE tutor (
  id           uuid PRIMARY KEY,
  name         text NOT NULL,
  email        text NOT NULL UNIQUE,
  subject      text NOT NULL,
  hourly_rate  numeric(10, 2) NOT NULL CHECK (hourly_rate > 0),
  -- a short line the tutor writes about themselves, shown on the tutor card
  bio          text NOT NULL DEFAULT '',
  created_at   timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE student (
  id          uuid PRIMARY KEY,
  name        text NOT NULL,
  email       text NOT NULL UNIQUE,
  created_at  timestamptz NOT NULL DEFAULT now()
);
