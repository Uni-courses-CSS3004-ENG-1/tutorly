-- Events waiting for Kafka. A row is written in the same transaction as the change it announces;
-- OutboxRelay (common) sends it and sets sent_at.
CREATE TABLE outbox (
  id          bigserial PRIMARY KEY,
  topic       text NOT NULL,
  event_key   text NOT NULL,
  payload     text NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  sent_at     timestamptz
);

-- the relay only ever reads unsent rows, oldest first
CREATE INDEX outbox_unsent ON outbox (id) WHERE sent_at IS NULL;
