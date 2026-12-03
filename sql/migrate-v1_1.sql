ALTER TABLE agentflow.af_member
  ADD COLUMN password_hash VARCHAR(128) NOT NULL DEFAULT '567027c185d9b53cb66a10026434ffd46f6e4b3644bd6313479e164c226d175b' AFTER username;

ALTER TABLE agentflow.af_schedule_task
  ADD COLUMN schedule_type VARCHAR(16) NOT NULL DEFAULT 'ONCE' AFTER prompt,
  ADD COLUMN cron_expr VARCHAR(64) DEFAULT NULL AFTER schedule_type;

ALTER TABLE agentflow.af_run
  ADD COLUMN max_attempts INT UNSIGNED NOT NULL DEFAULT 3 AFTER attempt_no,
  ADD COLUMN next_retry_at DATETIME DEFAULT NULL AFTER max_attempts,
  ADD KEY idx_run_status_retry (status, next_retry_at);

UPDATE disjob.sched_job SET trigger_value = '10' WHERE job_id = 2001000000000000001;
UPDATE disjob.sched_job SET trigger_value = '30', job_param = '{"batchSize":50}' WHERE job_id = 2001000000000000002;
