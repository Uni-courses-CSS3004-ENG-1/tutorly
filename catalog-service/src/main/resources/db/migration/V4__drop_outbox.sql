-- Events now go straight to Kafka (KafkaProducer in common), so the outbox table is no longer used.
DROP TABLE IF EXISTS outbox;
