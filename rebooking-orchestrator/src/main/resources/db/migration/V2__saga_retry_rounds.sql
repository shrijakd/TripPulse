-- Retries. A finished saga is never reopened: a person can start a new saga for the same impact,
-- which records the round and the saga it replaces. "Exactly one saga per impact" becomes "exactly
-- one saga per impact and round": a replayed impact still maps to round 0, and two clicks on
-- "retry" both compute the same next round, so the second insert is refused.
ALTER TABLE saga ADD COLUMN round              INT  NOT NULL DEFAULT 0;
ALTER TABLE saga ADD COLUMN retry_of           UUID REFERENCES saga (saga_id);
ALTER TABLE saga ADD COLUMN retry_requested_by TEXT;
ALTER TABLE saga ADD COLUMN retry_note         TEXT;
ALTER TABLE saga ADD COLUMN retry_requested_at TIMESTAMPTZ;

ALTER TABLE saga DROP CONSTRAINT saga_impact_id_key;
ALTER TABLE saga ADD CONSTRAINT saga_impact_round_key UNIQUE (impact_id, round);
ALTER TABLE saga ADD CONSTRAINT saga_retry_lineage CHECK ((round = 0) = (retry_of IS NULL));
