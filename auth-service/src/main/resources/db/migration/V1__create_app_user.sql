-- Accounts that can log in. The password is a BCrypt hash ({bcrypt}$2a$10$...), never the text.
-- Each account is a student or a tutor. student_id or tutor_id is its profile in catalog-service:
-- the same UUID there, but no foreign key, because that table lives in another service's database.
CREATE TABLE app_user (
  id             uuid PRIMARY KEY,
  username       text NOT NULL UNIQUE,
  email          text NOT NULL,
  password_hash  text NOT NULL,
  role           text NOT NULL,
  student_id     uuid UNIQUE,
  tutor_id       uuid UNIQUE,
  created_at     timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT app_user_role_known CHECK (role IN ('STUDENT', 'TUTOR')),
  -- a student account has a student id, a tutor account has a tutor id
  CONSTRAINT app_user_profile_matches_role CHECK (
    (role = 'STUDENT' AND student_id IS NOT NULL AND tutor_id IS NULL) OR
    (role = 'TUTOR'   AND tutor_id IS NOT NULL AND student_id IS NULL))
);

-- people log in with their email: one account per email, whatever the letter case
CREATE UNIQUE INDEX app_user_email_unique ON app_user (lower(email));
