-- The lessons. tutor and student are optional: POST /api/v1/lessons may make a lesson before either is
-- known; a booking always has both. starts_at is when a booked lesson begins.
CREATE TABLE lesson (
  id            uuid PRIMARY KEY,
  business_key  text NOT NULL UNIQUE,
  status        text NOT NULL,
  subject       text NOT NULL,
  -- the tutor's name when the lesson was made; 'UNASSIGNED' when there is no tutor yet
  tutor         text NOT NULL DEFAULT 'UNASSIGNED',
  tutor_id      uuid REFERENCES tutor_copy (id),
  student_id    uuid REFERENCES student_copy (id),
  starts_at     timestamptz,
  created_at    timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT lesson_status_known
    CHECK (status IN ('REQUESTED', 'CONFIRMED', 'COMPLETED', 'CANCELLED'))
);

-- "my lessons" for a tutor or a student, and the clash check when booking
CREATE INDEX lesson_by_tutor ON lesson (tutor_id, starts_at);
CREATE INDEX lesson_by_student ON lesson (student_id, starts_at);
