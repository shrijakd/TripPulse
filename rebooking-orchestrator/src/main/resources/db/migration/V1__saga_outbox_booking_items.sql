-- Rebooking orchestrator schema. Owned by this service only (database per service).

-- One row per rebooking saga. The plan and the triggering impact are JSONB: they are read and
-- written as a whole with the saga, never queried field by field, and their shape evolves with the
-- code. Columns the engine filters on (status, booking, due time) are real columns with indexes.
CREATE TABLE saga (
    saga_id           UUID        PRIMARY KEY,
    seq               BIGSERIAL   NOT NULL UNIQUE,         -- arrival order: sagas of a booking run FIFO
    impact_id         TEXT        NOT NULL UNIQUE,         -- exactly one saga per impact
    booking_id        TEXT        NOT NULL,
    booking_version   BIGINT      NOT NULL,
    status            TEXT        NOT NULL,
    step              TEXT        NOT NULL,
    attempt           INT         NOT NULL DEFAULT 0,
    request           JSONB       NOT NULL,
    plan              JSONB       NOT NULL DEFAULT '[]',
    failed_step       TEXT,
    failure_reason    TEXT,
    outcome           TEXT,
    decision          JSONB,
    progress_sequence BIGINT      NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    completed_at      TIMESTAMPTZ,
    version           BIGINT      NOT NULL DEFAULT 0        -- optimistic locking
);

-- The executor's hot paths only ever look at unfinished sagas, so the index covers only those.
CREATE INDEX saga_open_by_booking ON saga (booking_id, seq)
    WHERE status NOT IN ('COMPLETED', 'COMPENSATED', 'FAILED', 'REJECTED');
CREATE INDEX saga_by_booking ON saga (booking_id, seq DESC);
CREATE INDEX saga_by_status ON saga (status, seq DESC);

-- Transactional outbox. Rows are written in the same transaction as the saga change that caused
-- them and published to Kafka by the relay. payload is the Avro single-object encoding of the event.
CREATE TABLE outbox_event (
    seq          BIGSERIAL   PRIMARY KEY,
    event_id     UUID        NOT NULL UNIQUE,
    saga_id      UUID        NOT NULL,
    booking_id   TEXT        NOT NULL,                      -- Kafka key: per-booking ordering
    topic        TEXT        NOT NULL,
    event_type   TEXT        NOT NULL,
    payload      BYTEA       NOT NULL,
    headers      JSONB       NOT NULL DEFAULT '{}',
    created_at   TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ
);

CREATE INDEX outbox_unpublished ON outbox_event (seq) WHERE published_at IS NULL;
CREATE INDEX outbox_published ON outbox_event (published_at) WHERE published_at IS NOT NULL;

-- Current state of items TripPulse has changed. The impact engine assesses bookings as published,
-- which does not include our rebookings, so a second impact on a trip starts from here.
CREATE TABLE booking_item (
    booking_id         TEXT        NOT NULL,
    item_id            TEXT        NOT NULL,
    item_type          TEXT        NOT NULL,
    supplier_id        TEXT        NOT NULL,
    name               TEXT        NOT NULL,
    location_code      TEXT        NOT NULL,
    window_start       TIMESTAMPTZ NOT NULL,
    window_end         TIMESTAMPTZ NOT NULL,
    supplier_reference TEXT        NOT NULL,
    cancelled          BOOLEAN     NOT NULL DEFAULT FALSE,
    last_saga_id       UUID        NOT NULL,
    updated_at         TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (booking_id, item_id)
);
