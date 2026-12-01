ALTER TABLE googleoauth_state ADD COLUMN code_verifier VARCHAR(128);
ALTER TABLE google_credential ADD COLUMN granted_scopes TEXT;
