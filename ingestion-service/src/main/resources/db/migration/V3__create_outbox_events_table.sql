CREATE TABLE outbox_events (
                id UUID PRIMARY KEY,
                event_id UUID NOT NULL,
                event_type VARCHAR(100) NOT NULL,
                payload JSONB NOT NULL,
                status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
                created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                published_at TIMESTAMPTZ,
                retry_count INTEGER NOT NULL DEFAULT 0,

                CONSTRAINT fk_outbox_event
                    FOREIGN KEY (event_id) REFERENCES events(id),

                CONSTRAINT uk_outbox_event_id
                    UNIQUE (event_id),

                CONSTRAINT chk_outbox_status
                    CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),

                CONSTRAINT chk_outbox_retry_count
                    CHECK (retry_count >= 0)
);

CREATE INDEX idx_outbox_pending
    ON outbox_events (created_at, id)
    WHERE status = 'PENDING';