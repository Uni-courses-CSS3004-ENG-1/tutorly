-- One row per completed lesson, from the lessons.completed events of booking-service.
-- The lessons themselves live in booking-db; this only counts them for the tutor cards.
-- lesson_id is the key, so the same event arriving twice is still one lesson.
CREATE TABLE taught_lesson (
  lesson_id  uuid PRIMARY KEY,
  tutor_id   uuid NOT NULL REFERENCES tutor (id)
);

CREATE INDEX taught_lesson_by_tutor ON taught_lesson (tutor_id);
