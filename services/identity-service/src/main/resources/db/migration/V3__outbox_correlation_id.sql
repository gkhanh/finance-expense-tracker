-- The request that caused the event. The relay publishes later on another thread, so the id has
-- to be stored with the row. NULL: caused by a job.
ALTER TABLE outbox ADD COLUMN correlation_id VARCHAR(64);
