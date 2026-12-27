-- getJobHistory: job runs (failures by default) of the last days. SQL Server Agent jobs are getAgentJobHistory's (this
-- resource's SQL Server block went in 26.2.0)
-- @family: postgresql
-- @source: pg_cron
-- @requires: pg_cron extension (cron.job_run_details)
SELECT jobid, runid, database, username, status AS outcome, start_time AS run_time, end_time,
       (extract(epoch FROM end_time - start_time))::bigint AS duration_sec, left(command, 1000) AS command, left(return_message, 2000) AS message
FROM cron.job_run_details
WHERE start_time >= now() - make_interval(days => ${days}::int)
  AND (${failedOnly} = 0 OR status = 'failed')
ORDER BY start_time DESC
LIMIT ${limit}

-- @family: mysql
-- @source: events
-- @note: MySQL/MariaDB events keep no run history; this lists the events and their last execution.
SELECT EVENT_SCHEMA, EVENT_NAME AS job_name, STATUS AS enabled, EVENT_TYPE, INTERVAL_VALUE, INTERVAL_FIELD, LAST_EXECUTED AS last_run_time,
       ON_COMPLETION, DEFINER
FROM information_schema.EVENTS
ORDER BY LAST_EXECUTED DESC

-- @family: oracle
-- @source: jobs
SELECT owner, job_name, status AS outcome, actual_start_date AS run_time, run_duration, error#, SUBSTR(additional_info, 1, 2000) AS message
FROM all_scheduler_job_run_details
WHERE actual_start_date >= SYSTIMESTAMP - NUMTODSINTERVAL(${days}, 'DAY')
  AND (${failedOnly} = 0 OR status <> 'SUCCEEDED')
ORDER BY actual_start_date DESC
FETCH FIRST ${limit} ROWS ONLY
