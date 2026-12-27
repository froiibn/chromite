-- getTopQueries (source=cache): top statements by cpu | io | duration | executions
-- @family: sqlserver
-- @limit: 20
-- @requires: VIEW SERVER STATE
-- @note: From the plan cache (sys.dm_exec_query_stats): statements whose plans were evicted or recompiled are missing. total_wait_ms is the duration less the CPU time: waits of every kind (locks, I/O, memory, a free CPU), which the cache does not tell apart. source=queryStore lists the lock waits.
SELECT TOP (${limit})
    qs.execution_count,
    qs.total_worker_time / 1000 AS total_cpu_ms,
    qs.total_worker_time / 1000 / qs.execution_count AS avg_cpu_ms,
    qs.total_elapsed_time / 1000 AS total_duration_ms,
    qs.total_elapsed_time / 1000 / qs.execution_count AS avg_duration_ms,
    CASE WHEN qs.total_elapsed_time > qs.total_worker_time THEN (qs.total_elapsed_time - qs.total_worker_time) / 1000 ELSE 0 END AS total_wait_ms,
    qs.total_logical_reads,
    qs.total_logical_reads / qs.execution_count AS avg_logical_reads,
    qs.total_physical_reads,
    qs.total_rows,
    qs.creation_time,
    qs.last_execution_time,
    DB_NAME(st.dbid) AS database_name,
    OBJECT_SCHEMA_NAME(st.objectid, st.dbid) + '.' + OBJECT_NAME(st.objectid, st.dbid) AS sql_object,
    CONVERT(varchar(20), qs.query_hash, 1) AS query_hash,
    SUBSTRING(st.text, qs.statement_start_offset / 2 + 1,
        (CASE WHEN qs.statement_end_offset = -1 THEN DATALENGTH(st.text) ELSE qs.statement_end_offset END - qs.statement_start_offset) / 2 + 1) AS sql_text
FROM sys.dm_exec_query_stats qs
CROSS APPLY sys.dm_exec_sql_text(qs.sql_handle) st
ORDER BY CASE ${sortBy}
    WHEN 'io' THEN qs.total_logical_reads
    WHEN 'duration' THEN qs.total_elapsed_time
    WHEN 'executions' THEN qs.execution_count
    ELSE qs.total_worker_time END DESC

-- @family: postgresql
-- @source: statements
-- @limit: 20
-- @requires: pg_stat_statements extension in this database (CREATE EXTENSION pg_stat_statements; shared_preload_libraries)
-- @note: Durations include lock waits, which PostgreSQL does not count apart; it keeps no CPU time either, so sortBy=cpu sorts by duration.
SELECT queryid::text AS query_hash, calls AS execution_count,
       round(total_exec_time::numeric, 1) AS total_duration_ms, round(mean_exec_time::numeric, 2) AS avg_duration_ms,
       rows AS total_rows, shared_blks_hit, shared_blks_read, temp_blks_written,
       round((100.0 * shared_blks_hit / nullif(shared_blks_hit + shared_blks_read, 0))::numeric, 1) AS cache_hit_percent,
       left(query, 4000) AS sql_text
FROM pg_stat_statements
WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())
ORDER BY CASE ${sortBy}::text
    WHEN 'io' THEN (shared_blks_read + shared_blks_hit)::double precision
    WHEN 'executions' THEN calls::double precision
    WHEN 'duration' THEN total_exec_time
    ELSE total_exec_time END DESC
LIMIT ${limit}

-- @family: mysql
-- @source: performance_schema digests
-- @limit: 20
-- @requires: SELECT on performance_schema, which must be enabled
-- @note: total_lock_wait_ms is the time the statements waited for row locks, total_run_ms the duration without it. Waits for metadata locks (behind ALTER TABLE or LOCK TABLES), and in a CALL those of the statements inside, are only in the duration. No such columns: the server (MariaDB, MySQL before 8.0.28) does not count row lock waits apart, they are inside the duration, and a blocked statement looks like a slow one. The server keeps no CPU time here: sortBy=cpu sorts by total_run_ms (without it by the duration), sortBy=duration by the duration with the lock waits.
-- MariaDB and MySQL before 8.0.28 skip the comments with that version
SELECT DIGEST AS query_hash, SCHEMA_NAME AS database_name, COUNT_STAR AS execution_count,
       ROUND(SUM_TIMER_WAIT / 1000000000, 1) AS total_duration_ms, ROUND(AVG_TIMER_WAIT / 1000000000, 2) AS avg_duration_ms,
       /*!80028 ROUND(SUM_LOCK_TIME / 1000000000, 1) AS total_lock_wait_ms,
       ROUND((SUM_TIMER_WAIT - LEAST(SUM_LOCK_TIME, SUM_TIMER_WAIT)) / 1000000000, 1) AS total_run_ms, */
       SUM_ROWS_EXAMINED AS rows_examined, SUM_ROWS_SENT AS rows_sent, SUM_NO_INDEX_USED AS no_index_used,
       SUM_CREATED_TMP_DISK_TABLES AS tmp_disk_tables, LAST_SEEN, LEFT(DIGEST_TEXT, 4000) AS sql_text
FROM performance_schema.events_statements_summary_by_digest
ORDER BY CASE ${sortBy}
    WHEN 'io' THEN SUM_ROWS_EXAMINED
    WHEN 'executions' THEN COUNT_STAR
    WHEN 'duration' THEN SUM_TIMER_WAIT
    ELSE SUM_TIMER_WAIT /*!80028 - LEAST(SUM_LOCK_TIME, SUM_TIMER_WAIT) */ END DESC
LIMIT ${limit}

-- @family: oracle
-- @source: timing
-- @limit: 20
-- @requires: SELECT on V$SQL
-- @note: From the shared pool: statements whose cursors were aged out are missing. Statements parsed as SYS or SYSTEM are left out. total_lock_wait_ms (waits of the class Application, mostly row and table locks) is part of the duration.
SELECT sql_id AS query_hash, executions AS execution_count, ROUND(cpu_time / 1000) AS total_cpu_ms,
       ROUND(elapsed_time / 1000) AS total_duration_ms, ROUND(application_wait_time / 1000) AS total_lock_wait_ms, buffer_gets AS total_logical_reads, disk_reads AS total_physical_reads,
       rows_processed AS total_rows, parsing_schema_name AS database_name, last_active_time,
       SUBSTR(sql_text, 1, 1000) AS sql_text
FROM v$sql
WHERE parsing_schema_name NOT IN ('SYS', 'SYSTEM')
ORDER BY CASE ${sortBy} WHEN 'io' THEN buffer_gets WHEN 'duration' THEN elapsed_time WHEN 'executions' THEN executions ELSE cpu_time END DESC
FETCH FIRST ${limit} ROWS ONLY
