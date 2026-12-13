CREATE TABLE session_task_state (
  session_id VARCHAR(160) PRIMARY KEY CHECK (session_id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,159}$'),
  body       TEXT         NOT NULL,
  updated_at TIMESTAMPTZ  NOT NULL
);
