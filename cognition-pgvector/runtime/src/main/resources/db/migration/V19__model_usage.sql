CREATE TABLE model_usage (
  day                 DATE           NOT NULL,
  tier                VARCHAR(32)    NOT NULL,
  origin              VARCHAR(32)    NOT NULL,
  calls               BIGINT         NOT NULL,
  calls_without_usage BIGINT         NOT NULL,
  input_tokens        BIGINT         NOT NULL,
  cached_input_tokens BIGINT         NOT NULL,
  output_tokens       BIGINT         NOT NULL,
  priced_calls        BIGINT         NOT NULL,
  estimated_cost      NUMERIC        NOT NULL,
  PRIMARY KEY (day, tier, origin)
);
