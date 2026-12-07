-- The message log: one row per saga outcome, the record of what each customer was told and why.
--
-- outcome_id is UNIQUE: it is the idempotency key. A redelivered outcome finds its row and the
-- stored message is published again, so the LLM is never called twice for one outcome and a
-- customer never receives two different wordings.

CREATE TABLE communication (
    message_id           UUID         PRIMARY KEY,
    outcome_id           TEXT         NOT NULL UNIQUE,
    saga_id              TEXT         NOT NULL,
    booking_id           TEXT         NOT NULL,
    outcome_status       TEXT         NOT NULL,
    generation_mode      TEXT         NOT NULL CHECK (generation_mode IN ('LLM', 'FALLBACK_TEMPLATE')),
    fallback_reason      TEXT,
    model                TEXT,
    guardrail_violations JSONB        NOT NULL DEFAULT '[]'::jsonb,
    llm_latency_ms       BIGINT,
    customer_message     JSONB        NOT NULL,
    agent_summary        JSONB        NOT NULL,
    generated_at         TIMESTAMPTZ  NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK ((generation_mode = 'LLM') = (fallback_reason IS NULL))
);

-- "What did we tell this customer?" (agent view, newest first)
CREATE INDEX communication_booking_idx ON communication (booking_id, generated_at DESC);
-- The recent-messages list and the stats endpoint
CREATE INDEX communication_generated_idx ON communication (generated_at DESC);
