CREATE TABLE reply_feedback (
  turn_id         VARCHAR(36)  PRIMARY KEY,
  conversation_id VARCHAR(255) NOT NULL,
  rating          VARCHAR(16)  NOT NULL CHECK (rating IN ('HELPFUL', 'NOT_HELPFUL')),
  body            TEXT         NOT NULL,
  updated_at      TIMESTAMPTZ  NOT NULL
);

CREATE INDEX reply_feedback_conversation_idx ON reply_feedback (conversation_id);
CREATE INDEX reply_feedback_updated_idx ON reply_feedback (updated_at DESC);
