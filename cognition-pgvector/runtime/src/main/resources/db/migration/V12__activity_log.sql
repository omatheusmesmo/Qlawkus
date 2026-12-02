CREATE TABLE activity_log (
  id              BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  occurred_at     TIMESTAMPTZ  NOT NULL,
  kind            VARCHAR(32)  NOT NULL,
  name            VARCHAR(255) NOT NULL,
  outcome         VARCHAR(64)  NOT NULL,
  duration_ms     BIGINT       NOT NULL,
  destination     VARCHAR(255),
  conversation_id VARCHAR(255)
);

CREATE INDEX activity_log_occurred_at_idx ON activity_log (occurred_at DESC, id DESC);
CREATE INDEX activity_log_kind_occurred_at_idx ON activity_log (kind, occurred_at DESC, id DESC);
