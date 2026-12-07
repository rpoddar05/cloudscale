ALTER TABLE events
    ADD COLUMN idempotency_key VARCHAR(255);

ALTER TABLE events
    ADD CONSTRAINT uk_events_idempotency_key
        UNIQUE (idempotency_key);