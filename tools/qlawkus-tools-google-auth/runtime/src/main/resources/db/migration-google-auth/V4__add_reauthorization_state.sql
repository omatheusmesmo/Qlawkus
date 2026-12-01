ALTER TABLE google_credential ADD COLUMN reauthorization_required BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE google_credential ADD COLUMN invalid_grant_notified_at TIMESTAMP;
ALTER TABLE googleoauth_state ADD COLUMN requested_scopes TEXT;
