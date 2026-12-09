CREATE TABLE session (
  id               VARCHAR(160) PRIMARY KEY CHECK (id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,159}$'),
  kind             VARCHAR(16)  NOT NULL CHECK (kind IN ('MAIN', 'TASK', 'CREW', 'SYSTEM')),
  status           VARCHAR(16)  NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
  lifetime         VARCHAR(16)  NOT NULL CHECK (lifetime IN ('EPHEMERAL', 'PERSISTENT')),
  ttl              VARCHAR(40),
  title            TEXT,
  summary          TEXT,
  summary_at       TIMESTAMPTZ,
  created_at       TIMESTAMPTZ  NOT NULL,
  last_activity_at TIMESTAMPTZ  NOT NULL,
  updated_at       TIMESTAMPTZ  NOT NULL,
  closed_at        TIMESTAMPTZ,
  close_reason     TEXT
);

CREATE TABLE session_binding (
  id          BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  session_id  VARCHAR(160) NOT NULL REFERENCES session (id) ON DELETE CASCADE,
  ordinal     INT          NOT NULL,
  provider_id VARCHAR(255) NOT NULL CHECK (length(btrim(provider_id)) > 0),
  chat_id     VARCHAR(255) NOT NULL CHECK (length(btrim(chat_id)) > 0),
  thread_id   VARCHAR(255)
);

CREATE INDEX session_binding_target_idx ON session_binding (provider_id, chat_id, thread_id);
CREATE INDEX session_binding_session_idx ON session_binding (session_id);
