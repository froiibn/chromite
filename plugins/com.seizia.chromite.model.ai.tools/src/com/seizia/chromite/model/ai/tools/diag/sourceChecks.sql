-- Checks of the sources the diagnostic scripts read: is the source on, and does the login see all of it?
-- A view that is off, or that hides rows from the login, answers with fewer or no rows and no error, which reads as "nothing found".
-- A check returns no row when its source is in order, otherwise one row per problem: result and reason. notChecked: the statement that
-- needs the source is not run. incomplete: it runs, and the answer says what is missing from it. The scripts name the checks of a
-- statement with "@source". The arguments are the ones of the tool; an argument a tool does not have is NULL.
-- MySQL and MariaDB: a row with unless_granted is a problem only when this login, or an active role of it, does not have that privilege
-- on every database (or on the database granted_on). SHOW GRANTS tells it: information_schema.USER_PRIVILEGES has rows of other accounts
-- too, and none for what a role grants.

-- @family: sqlserver
-- @statement: definition
SELECT 'incomplete' AS result, 'Only objects this login has a permission on are listed: it has no VIEW DEFINITION on database ' + DB_NAME() AS reason
WHERE ISNULL(HAS_PERMS_BY_NAME(QUOTENAME(DB_NAME()), 'DATABASE', 'VIEW DEFINITION'), 0) = 0
-- @statement: server_principals
SELECT 'incomplete' AS result, 'Other logins are not listed: this login has no VIEW ANY DEFINITION' AS reason
WHERE ISNULL(HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW ANY DEFINITION'), 0) = 0
  AND ISNULL(HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW ANY SECURITY DEFINITION'), 0) = 0
-- @statement: file_sizes
SELECT 'incomplete' AS result, CAST(COUNT(*) AS varchar(10)) + ' databases have no size here: this login may not see their files (VIEW ANY DEFINITION)' AS reason
FROM sys.databases d
WHERE NOT EXISTS (SELECT 1 FROM sys.master_files mf WHERE mf.database_id = d.database_id)
HAVING COUNT(*) > 0
-- @statement: database_state
SELECT 'notChecked' AS result, 'This login has no VIEW DATABASE STATE (VIEW DATABASE PERFORMANCE STATE on SQL Server 2022) on database ' + DB_NAME() AS reason
WHERE ISNULL(HAS_PERMS_BY_NAME(QUOTENAME(DB_NAME()), 'DATABASE', 'VIEW DATABASE STATE'), 0) = 0
  AND ISNULL(HAS_PERMS_BY_NAME(QUOTENAME(DB_NAME()), 'DATABASE', 'VIEW DATABASE PERFORMANCE STATE'), 0) = 0
-- @statement: query_store_waits
SELECT 'notChecked' AS result, 'The Query Store of database ' + DB_NAME() + ' records no waits (WAIT_STATS_CAPTURE_MODE = OFF)' AS reason
FROM sys.database_query_store_options
WHERE wait_stats_capture_mode_desc = 'OFF'
-- @statement: system_health
SELECT 'incomplete' AS result, 'The system_health session does not run: deadlocks since it stopped were not recorded' AS reason
WHERE NOT EXISTS (SELECT 1 FROM sys.dm_xe_sessions WHERE name = 'system_health')
-- @statement: place
SELECT 'notChecked' AS result, 'No schema ' + ${schema} + ' that this login can see in database ' + DB_NAME() AS reason
WHERE ${schema} IS NOT NULL AND SCHEMA_ID(${schema}) IS NULL
UNION ALL
SELECT 'notChecked', 'No table ' + ${table} + ' that this login can see in database ' + DB_NAME()
WHERE ${table} IS NOT NULL AND OBJECT_ID(${table}) IS NULL
-- @statement: object
SELECT 'notChecked' AS result, 'No object ' + ${object} + ' that this login can see in database ' + DB_NAME() AS reason
WHERE ${object} IS NOT NULL AND OBJECT_ID(${object}) IS NULL
-- @statement: source_text
SELECT 'incomplete' AS result, 'The source of ' + ${object} + ' is hidden: this login has no VIEW DEFINITION on it, or it was created WITH ENCRYPTION' AS reason
FROM sys.objects
WHERE object_id = OBJECT_ID(${object}) AND type IN ('P', 'FN', 'IF', 'TF', 'TR', 'V', 'RF') AND OBJECT_DEFINITION(object_id) IS NULL
-- @statement: grant_target
SELECT 'notChecked' AS result, 'No object or schema ' + ${object} + ' that this login can see in database ' + DB_NAME() AS reason
WHERE ${object} IS NOT NULL AND OBJECT_ID(${object}) IS NULL AND SCHEMA_ID(${object}) IS NULL
UNION ALL
SELECT 'notChecked', 'No user or role ' + ${principal} + ' that this login can see in database ' + DB_NAME()
WHERE ${principal} IS NOT NULL AND DATABASE_PRINCIPAL_ID(${principal}) IS NULL

-- @family: postgresql
-- @statement: sessions
SELECT 'incomplete' AS result, count(*) || ' sessions of other users are missing or shown without state, waits and statement: this login ' ||
       'has neither pg_read_all_stats nor pg_monitor' AS reason
FROM pg_stat_activity
WHERE query = '<insufficient privilege>' AND datid IS NOT NULL
HAVING count(*) > 0
UNION ALL
SELECT 'incomplete', count(*) || ' sessions do not report what they do (track_activities is off)'
FROM pg_stat_activity
WHERE state = 'disabled'
HAVING count(*) > 0
-- @statement: counters
SELECT 'notChecked' AS result, 'track_counts is off: the server counts no reads, scans or row changes' AS reason
WHERE current_setting('track_counts') = 'off'
-- @statement: table_counters
SELECT 'incomplete' AS result, 'track_counts is off: the row, scan and change counters are not kept; planner_rows is the last ANALYZE' AS reason
WHERE current_setting('track_counts') = 'off'
-- @statement: statements
SELECT 'notChecked' AS result, CASE
           WHEN NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_stat_statements')
               THEN 'pg_stat_statements is not installed in database ' || current_database() || ', and PostgreSQL keeps no other statement ' ||
                    'statistics (shared_preload_libraries and a restart, then CREATE EXTENSION pg_stat_statements)'
           WHEN to_regclass('pg_stat_statements') IS NULL
               THEN 'pg_stat_statements is installed in schema ' || (SELECT n.nspname FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace
                    WHERE e.extname = 'pg_stat_statements') || ', which is not in the search_path of this session'
           ELSE 'pg_stat_statements.track is none: no statement is recorded' END AS reason
WHERE to_regclass('pg_stat_statements') IS NULL OR current_setting('pg_stat_statements.track', true) = 'none'
-- @statement: nested_statements
SELECT 'notChecked' AS result, 'pg_stat_statements.track is not all: statements inside functions are not recorded' AS reason
WHERE to_regclass('pg_stat_statements') IS NOT NULL AND current_setting('pg_stat_statements.track', true) = 'top'
-- @statement: functions
SELECT 'notChecked' AS result, 'track_functions is none: the server keeps no function statistics' AS reason
WHERE current_setting('track_functions') = 'none'
-- @statement: log_file
SELECT 'notChecked' AS result, 'logging_collector is off: the server writes its log to its standard error output (for example the container log), ' ||
       'where SQL can''t read it' AS reason
WHERE current_setting('logging_collector') = 'off'
-- @statement: pgstattuple
SELECT 'notChecked' AS result, 'The extension pgstattuple is not installed in database ' || current_database() ||
       ' or not in the search_path: index bloat is not measured' AS reason
WHERE NOT EXISTS (SELECT 1 FROM pg_proc WHERE proname = 'pgstatindex' AND pg_function_is_visible(oid))
-- @statement: databases
SELECT 'incomplete' AS result, count(*) || ' databases this login may not connect to are left out' AS reason
FROM pg_database
WHERE NOT datistemplate AND NOT has_database_privilege(datname, 'CONNECT')
HAVING count(*) > 0
-- @statement: settings
SELECT 'incomplete' AS result, 'Settings only administrators may read (shared_preload_libraries among them) are left out: this login has no ' ||
       'pg_read_all_settings' AS reason
WHERE NOT EXISTS (SELECT 1 FROM pg_settings WHERE name = 'shared_preload_libraries')
-- @statement: grants
SELECT 'incomplete' AS result, 'Only grants to or by ' || current_user || ' and its roles are listed: this login is not a superuser' AS reason
WHERE NOT (SELECT rolsuper FROM pg_roles WHERE rolname = current_user)
-- @statement: pg_cron
SELECT 'notChecked' AS result, 'pg_cron is not installed in database ' || current_database() ||
       ' (it lives in one database of the server, cron.database_name)' AS reason
WHERE to_regclass('cron.job_run_details') IS NULL
UNION ALL
SELECT 'incomplete', 'Only the job runs of ' || current_user || ' are listed (row security)'
WHERE row_security_active(to_regclass('cron.job_run_details'))
-- @statement: column_statistics
SELECT 'notChecked' AS result, 'This login may not read table ' || ${table}::text || ', so the server hides its column statistics' AS reason
WHERE ${table}::text IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                  WHERE c.relkind IN ('r', 'p', 'm', 'f') AND (c.relname = ${table} OR n.nspname || '.' || c.relname = ${table})
                    AND has_any_column_privilege(c.oid, 'SELECT'))
UNION ALL
SELECT 'notChecked', 'Table ' || ${table}::text || ' was never analyzed: it has no column statistics'
WHERE ${table}::text IS NOT NULL
  AND EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
              WHERE c.relkind IN ('r', 'p', 'm') AND c.reltuples = -1 AND (c.relname = ${table} OR n.nspname || '.' || c.relname = ${table}))
-- @statement: place
SELECT 'notChecked' AS result, 'No schema ' || ${schema}::text || ' in database ' || current_database() AS reason
WHERE ${schema}::text IS NOT NULL AND NOT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = ${schema})
UNION ALL
SELECT 'notChecked', 'No table ' || ${table}::text || ' in database ' || current_database()
WHERE ${table}::text IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                  WHERE c.relkind IN ('r', 'p', 'v', 'm', 'f') AND (c.relname = ${table} OR n.nspname || '.' || c.relname = ${table}))
-- @statement: object
SELECT 'notChecked' AS result, 'No object ' || ${object}::text || ' in database ' || current_database() ||
       ' (without a schema: in the schemas of the search_path)' AS reason
WHERE to_regclass(${object}) IS NULL
  AND NOT EXISTS (SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                  WHERE n.nspname || '.' || p.proname = ${object} OR (p.proname = ${object} AND n.nspname = ANY (current_schemas(false))))
  AND NOT EXISTS (SELECT 1 FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid JOIN pg_namespace n ON n.oid = c.relnamespace
                  WHERE t.tgname = ${object} OR n.nspname || '.' || t.tgname = ${object})

-- @statement: grant_target
SELECT 'notChecked' AS result, 'No table, view or routine ' || ${object}::text || ' in database ' || current_database() AS reason
WHERE ${object}::text IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                  WHERE c.relkind IN ('r', 'p', 'v', 'm', 'f') AND (c.relname = ${object} OR n.nspname || '.' || c.relname = ${object}))
  AND NOT EXISTS (SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                  WHERE p.proname = ${object} OR n.nspname || '.' || p.proname = ${object})
UNION ALL
SELECT 'notChecked', 'No role ' || ${principal}::text
WHERE ${principal}::text IS NOT NULL AND ${principal}::text <> 'PUBLIC' AND NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = ${principal})

-- @family: mysql
-- @statement: performance_schema
SELECT 'notChecked' AS result, 'performance_schema is OFF (the default of MariaDB): the server collects nothing here. Turning it on takes a setting and a restart' AS reason
FROM DUAL
WHERE @@performance_schema = 0
-- @statement: digests
SELECT 'notChecked' AS result, 'The performance_schema consumer statements_digest is off: no statement is recorded' AS reason
FROM performance_schema.setup_consumers
WHERE NAME = 'statements_digest' AND ENABLED = 'NO'
UNION ALL
SELECT 'notChecked', 'The performance_schema consumer global_instrumentation is off: nothing is recorded'
FROM performance_schema.setup_consumers
WHERE NAME = 'global_instrumentation' AND ENABLED = 'NO'
UNION ALL
SELECT 'incomplete', CONCAT(COUNT_STAR, ' executions belong to statements that no longer fitted the table (performance_schema_digests_size) and are not told apart')
FROM performance_schema.events_statements_summary_by_digest
WHERE DIGEST IS NULL AND COUNT_STAR > 0
UNION ALL
SELECT 'incomplete', CONCAT(COUNT(*), ' statement instruments are off or not timed, so their statements are missing or have times of 0: ',
       LEFT(GROUP_CONCAT(NAME ORDER BY NAME SEPARATOR ', '), 300))
FROM performance_schema.setup_instruments
WHERE NAME LIKE 'statement/%' AND (NAME NOT LIKE 'statement/sp/%' OR NAME = 'statement/sp/stmt') AND (ENABLED = 'NO' OR TIMED = 'NO')
HAVING COUNT(*) > 0
-- @statement: routines
SELECT 'notChecked' AS result, 'The performance_schema consumer global_instrumentation is off: nothing is recorded' AS reason
FROM performance_schema.setup_consumers
WHERE NAME = 'global_instrumentation' AND ENABLED = 'NO'
UNION ALL
SELECT 'notChecked', CONCAT('performance_schema.setup_objects leaves out this ', LOWER(p.OBJECT_TYPE), ': its runs are not counted')
FROM performance_schema.events_statements_summary_by_program p
WHERE p.OBJECT_NAME = SUBSTRING_INDEX(${object}, '.', -1)
  AND p.OBJECT_SCHEMA = IF(LOCATE('.', ${object}) > 0, SUBSTRING_INDEX(${object}, '.', 1), DATABASE())
  AND COALESCE((SELECT o.ENABLED FROM performance_schema.setup_objects o
                WHERE o.OBJECT_TYPE = p.OBJECT_TYPE
                  AND ((o.OBJECT_SCHEMA = p.OBJECT_SCHEMA AND o.OBJECT_NAME IN (p.OBJECT_NAME, '%')) OR (o.OBJECT_SCHEMA = '%' AND o.OBJECT_NAME = '%'))
                ORDER BY o.OBJECT_SCHEMA = '%', o.OBJECT_NAME = '%' LIMIT 1), 'NO') = 'NO'
-- @statement: routine_statements
-- The server adds a statement to its routine only while it keeps the current statement of the thread; otherwise the sums stay 0
SELECT 'notChecked' AS result, 'The performance_schema consumer events_statements_current is off (the default of MariaDB): the server does not add up what the statements of a routine do' AS reason
FROM performance_schema.setup_consumers
WHERE NAME = 'events_statements_current' AND ENABLED = 'NO'
UNION ALL
SELECT 'notChecked', 'The performance_schema consumer thread_instrumentation is off: the server does not add up what the statements of a routine do'
FROM performance_schema.setup_consumers
WHERE NAME = 'thread_instrumentation' AND ENABLED = 'NO'
UNION ALL
SELECT IF(ENABLED = 'NO', 'notChecked', 'incomplete'),
       CONCAT('The performance_schema instrument statement/sp/stmt is ', IF(ENABLED = 'NO', 'off: the statements of a routine are not counted', 'not timed: statements_duration_ms is too low'))
FROM performance_schema.setup_instruments
WHERE NAME = 'statement/sp/stmt' AND (ENABLED = 'NO' OR TIMED = 'NO')
-- @statement: waits
SELECT 'incomplete' AS result, CONCAT(COUNT(*), ' wait instruments are off, so their waits are not counted: ',
       GROUP_CONCAT(DISTINCT SUBSTRING_INDEX(NAME, '/', 3) ORDER BY NAME SEPARATOR ', ')) AS reason
FROM performance_schema.setup_instruments
WHERE NAME LIKE 'wait/%' AND (ENABLED = 'NO' OR TIMED = 'NO')
HAVING COUNT(*) > 0
UNION ALL
SELECT 'notChecked', 'The performance_schema consumer global_instrumentation is off: nothing is recorded'
FROM performance_schema.setup_consumers
WHERE NAME = 'global_instrumentation' AND ENABLED = 'NO'
-- @statement: index_reads
SELECT 'notChecked' AS result, 'The performance_schema instrument wait/io/table/sql/handler is off: index use is not counted' AS reason
FROM performance_schema.setup_instruments
WHERE NAME = 'wait/io/table/sql/handler' AND ENABLED = 'NO'
UNION ALL
SELECT 'notChecked', 'The performance_schema consumer global_instrumentation is off: nothing is recorded'
FROM performance_schema.setup_consumers
WHERE NAME = 'global_instrumentation' AND ENABLED = 'NO'
UNION ALL
SELECT 'notChecked', CONCAT('performance_schema.setup_objects leaves out ', COALESCE(${table}, ${schema}, DATABASE()), ': index use is not counted')
FROM DUAL
WHERE COALESCE((SELECT o.ENABLED FROM performance_schema.setup_objects o
                WHERE o.OBJECT_TYPE = 'TABLE'
                  AND ((o.OBJECT_SCHEMA = COALESCE(${schema}, IF(LOCATE('.', COALESCE(${table}, '')) > 0, SUBSTRING_INDEX(${table}, '.', 1), DATABASE()))
                        AND o.OBJECT_NAME IN (SUBSTRING_INDEX(COALESCE(${table}, '%'), '.', -1), '%'))
                       OR (o.OBJECT_SCHEMA = '%' AND o.OBJECT_NAME = '%'))
                ORDER BY o.OBJECT_SCHEMA = '%', o.OBJECT_NAME = '%' LIMIT 1), 'NO') = 'NO'
-- @statement: metadata_locks
SELECT 'notChecked' AS result, 'The performance_schema instrument wait/lock/metadata/sql/mdl is off: metadata locks are not recorded' AS reason
FROM performance_schema.setup_instruments
WHERE NAME = 'wait/lock/metadata/sql/mdl' AND ENABLED = 'NO'
UNION ALL
SELECT 'notChecked', 'The performance_schema consumer global_instrumentation is off: nothing is recorded'
FROM performance_schema.setup_consumers
WHERE NAME = 'global_instrumentation' AND ENABLED = 'NO'
-- @statement: process
-- The server refuses this table without PROCESS, whether the login has it itself or through a role: the refusal is the answer
SELECT 'incomplete' AS result, 'PROCESS' AS reason
FROM information_schema.INNODB_TRX
HAVING COUNT(*) < 0
-- @statement: tables
SELECT 'incomplete' AS result, 'Only databases and tables this login has a privilege on are listed: it has no global SELECT' AS reason,
       'SELECT' AS unless_granted
FROM DUAL
-- @statement: triggers
SELECT 'incomplete' AS result, 'Only triggers of tables this login has the TRIGGER privilege on are listed: it has no global TRIGGER' AS reason,
       'TRIGGER' AS unless_granted
FROM DUAL
-- @statement: events
SELECT 'incomplete' AS result, 'The event scheduler is off (event_scheduler): no event runs' AS reason, NULL AS unless_granted
FROM DUAL
WHERE @@event_scheduler <> 'ON'
UNION ALL
SELECT 'incomplete', 'Only events of databases this login has the EVENT privilege on are listed: it has no global EVENT', 'EVENT'
FROM DUAL
-- @statement: grants
SELECT 'incomplete' AS result, 'Only grants of this account are listed: it has no SELECT on the database mysql' AS reason,
       'SELECT' AS unless_granted, 'mysql' AS granted_on
FROM DUAL
-- @statement: place
SELECT 'notChecked' AS result, 'No database is selected: pass the database' AS reason
FROM DUAL
WHERE DATABASE() IS NULL AND ${schema} IS NULL AND LOCATE('.', COALESCE(${table}, '')) = 0
UNION ALL
SELECT 'notChecked', CONCAT('No database ', ${schema}, ' that this login can see')
FROM DUAL
WHERE ${schema} IS NOT NULL AND NOT EXISTS (SELECT 1 FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = ${schema})
UNION ALL
SELECT 'notChecked', CONCAT('No table ', ${table}, ' that this login can see')
FROM DUAL
WHERE ${table} IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM information_schema.TABLES
                  WHERE TABLE_NAME = SUBSTRING_INDEX(${table}, '.', -1)
                    AND TABLE_SCHEMA = COALESCE(${schema}, IF(LOCATE('.', ${table}) > 0, SUBSTRING_INDEX(${table}, '.', 1), DATABASE())))
-- @statement: object
SELECT 'notChecked' AS result, CONCAT('No object ', ${object}, ' that this login can see',
       IF(DATABASE() IS NULL AND LOCATE('.', ${object}) = 0, ' (no database is selected: pass database.name)', '')) AS reason
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM information_schema.TABLES
                  WHERE TABLE_NAME = SUBSTRING_INDEX(${object}, '.', -1)
                    AND TABLE_SCHEMA = IF(LOCATE('.', ${object}) > 0, SUBSTRING_INDEX(${object}, '.', 1), DATABASE()))
  AND NOT EXISTS (SELECT 1 FROM information_schema.ROUTINES
                  WHERE ROUTINE_NAME = SUBSTRING_INDEX(${object}, '.', -1)
                    AND ROUTINE_SCHEMA = IF(LOCATE('.', ${object}) > 0, SUBSTRING_INDEX(${object}, '.', 1), DATABASE()))
  AND NOT EXISTS (SELECT 1 FROM information_schema.TRIGGERS
                  WHERE TRIGGER_NAME = SUBSTRING_INDEX(${object}, '.', -1)
                    AND TRIGGER_SCHEMA = IF(LOCATE('.', ${object}) > 0, SUBSTRING_INDEX(${object}, '.', 1), DATABASE()))
-- @statement: grant_target
SELECT 'notChecked' AS result, CONCAT('No table, view or database ', ${object}, ' that this login can see') AS reason
FROM DUAL
WHERE ${object} IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM information_schema.TABLES WHERE TABLE_NAME = SUBSTRING_INDEX(${object}, '.', -1))
  AND NOT EXISTS (SELECT 1 FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = ${object})
UNION ALL
SELECT 'notChecked', CONCAT('No account ', ${principal}, ' that this login can see')
FROM DUAL
WHERE ${principal} IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM information_schema.USER_PRIVILEGES WHERE GRANTEE LIKE CONCAT('%''', ${principal}, '''%'))

-- @family: oracle
-- @statement: index_usage
SELECT 'notChecked' AS result, 'Index usage tracking is off on this server (V$INDEX_USAGE_INFO)' AS reason
FROM v$index_usage_info
WHERE index_stats_enabled = 0
-- @statement: timing
SELECT 'incomplete' AS result, 'TIMED_STATISTICS is FALSE: the server measures no times, so they are 0 here' AS reason
FROM v$parameter
WHERE name = 'timed_statistics' AND value = 'FALSE'
-- @statement: place
SELECT 'notChecked' AS result, 'No schema ' || UPPER(${schema}) AS reason
FROM dual
WHERE ${schema} IS NOT NULL AND NOT EXISTS (SELECT 1 FROM all_users WHERE username = UPPER(${schema}))
UNION ALL
SELECT 'notChecked', 'No table ' || UPPER(${table}) || ' that this user can see'
FROM dual
WHERE ${table} IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM all_tables
                  WHERE table_name = UPPER(SUBSTR(${table}, INSTR(${table}, '.') + 1))
                    AND owner = COALESCE(UPPER(${schema}), CASE WHEN INSTR(${table}, '.') > 0 THEN UPPER(SUBSTR(${table}, 1, INSTR(${table}, '.') - 1)) END,
                                         SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')))
UNION ALL
SELECT 'incomplete', 'Only objects this user may access are listed: it has no SELECT ANY DICTIONARY'
FROM dual
WHERE COALESCE(UPPER(${schema}), CASE WHEN INSTR(${table}, '.') > 0 THEN UPPER(SUBSTR(${table}, 1, INSTR(${table}, '.') - 1)) END,
               SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) <> SYS_CONTEXT('USERENV', 'SESSION_USER')
  AND NOT EXISTS (SELECT 1 FROM session_privs WHERE privilege = 'SELECT ANY DICTIONARY')
-- @statement: object
SELECT 'notChecked' AS result, 'No object ' || UPPER(${object}) || ' that this user can see' AS reason
FROM dual
WHERE NOT EXISTS (SELECT 1 FROM all_objects
                  WHERE object_name = UPPER(SUBSTR(${object}, INSTR(${object}, '.') + 1))
                    AND owner = CASE WHEN INSTR(${object}, '.') > 0 THEN UPPER(SUBSTR(${object}, 1, INSTR(${object}, '.') - 1))
                                     ELSE SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') END)
-- @statement: jobs
SELECT 'incomplete' AS result, 'Only jobs this user may access are listed: it has no MANAGE SCHEDULER or CREATE ANY JOB' AS reason
FROM dual
WHERE NOT EXISTS (SELECT 1 FROM session_privs WHERE privilege IN ('MANAGE SCHEDULER', 'CREATE ANY JOB'))
-- @statement: grant_target
SELECT 'notChecked' AS result, 'No object ' || UPPER(${object}) || ' that this user can see' AS reason
FROM dual
WHERE ${object} IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM all_objects WHERE object_name = UPPER(SUBSTR(${object}, INSTR(${object}, '.') + 1)))
UNION ALL
SELECT 'incomplete', UPPER(${principal}) || ' is no user of this database; the grants of a role are listed only when it is enabled for this user'
FROM dual
WHERE ${principal} IS NOT NULL AND NOT EXISTS (SELECT 1 FROM all_users WHERE username = UPPER(${principal}))
