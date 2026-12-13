-- booking-service's own copy of the few profile fields a lesson needs. The profiles themselves live in
-- catalog-db; these rows are filled from its catalog.profiles events, so booking never has to call
-- catalog-service to book a tutor or to print a name on a lesson card.
CREATE TABLE tutor_copy (
  id           uuid PRIMARY KEY,
  name         text NOT NULL,
  hourly_rate  numeric(10, 2) NOT NULL
);

CREATE TABLE student_copy (
  id    uuid PRIMARY KEY,
  name  text NOT NULL
);
