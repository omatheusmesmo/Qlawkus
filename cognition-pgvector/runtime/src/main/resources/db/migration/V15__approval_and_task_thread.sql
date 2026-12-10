ALTER TABLE approval_request ADD COLUMN thread_id VARCHAR(255);
ALTER TABLE scheduled_task ADD COLUMN thread_id VARCHAR(255);
