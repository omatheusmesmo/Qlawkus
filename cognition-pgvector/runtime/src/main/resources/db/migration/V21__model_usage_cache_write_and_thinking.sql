ALTER TABLE model_usage
  ADD COLUMN cache_write_input_tokens BIGINT NOT NULL DEFAULT 0,
  ADD COLUMN thinking_tokens          BIGINT NOT NULL DEFAULT 0;
