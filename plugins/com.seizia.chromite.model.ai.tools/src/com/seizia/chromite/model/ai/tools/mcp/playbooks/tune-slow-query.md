Tune this slow query on connection "{connection}":

```sql
{sql}
```

Work as a DBA. Steps:
1. getServerInfo and checkDiagnosticAccess. Skip checks the login cannot run and say which permission is missing.
2. explainQuery: find the expensive operators, scans vs seeks, key lookups, warnings (implicit conversions, missing statistics), missing-index hints. On MariaDB and MySQL the plan of a data change (INSERT, REPLACE, UPDATE, DELETE) asks the user first: it is planned, not executed, in a transaction that is rolled back, and functions it reaches can run.
3. If validateSql says the query is read-only, getActualPlan for actual rows, time and I/O. If it is not read-only, STOP and ask the user: measuring it runs the statement in a transaction that is rolled back, and what a rollback can't undo, e.g. a sequence advance, stays.
4. For every table in the plan: describeTable, getTableStatistics (row counts, statistics age, modifications since update), getIndexUsage, getMissingIndexes, getIndexFragmentation.
5. Propose a rewritten query and/or index changes. Use comparePlans to compare the original and the rewrite (estimated costs). On PostgreSQL, whatIfIndex compares the plan with a hypothetical index first (it needs the hypopg extension and says when it is missing).
6. STOP and show the user the DDL (previewDdl) and the expected effect. Only if the user agrees: changeSchema with operation createIndex (asks for confirmation), then getActualPlan / comparePlans to measure the effect.

Answer with: the cause(s), the evidence (operators, numbers), the proposed change, and before/after costs.
