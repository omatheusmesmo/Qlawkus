ALTER TABLE scheduled_task ALTER COLUMN task DROP NOT NULL;
ALTER TABLE scheduled_task ADD COLUMN crew_template VARCHAR(64);
ALTER TABLE scheduled_task ADD COLUMN crew_values TEXT;
