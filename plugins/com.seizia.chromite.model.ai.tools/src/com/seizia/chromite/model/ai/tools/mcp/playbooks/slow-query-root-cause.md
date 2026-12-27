Find out why this query is slow on connection "{connection}". Do not change anything.

```sql
{sql}
```

Steps:
1. getServerInfo and checkDiagnosticAccess.
2. explainQuery; getActualPlan only if validateSql says the query is read-only. On MariaDB and MySQL, explainQuery of a data change (INSERT, REPLACE, UPDATE, DELETE) asks the user first, because functions it reaches can run while it is planned: say so and let the user decide.
3. Look at the plan findings: scans vs seeks, key lookups, spills (sort/hash to disk), implicit conversions, row estimates off by 10x or more, missing statistics, parallelism, memory grants.
4. Parameter sniffing: compare compiled and runtime parameter values (plan "parameters" of getActualPlan). getCachedPlans shows the plan the server keeps, with its values replaced. SQL Server: getQueryStoreRegressions shows whether the query got slower with a new plan.
5. Data: getTableStatistics (stale statistics?), describeTable (indexes), getIndexUsage, getMissingIndexes.
6. If the query is running now: getLongRunningQueries, getBlockingChain, listLocks — is it waiting on locks? If it is over: getTopQueries keeps the time a statement waited (lock wait or wait columns) apart from the time it ran where the server counts it (its notes say when the duration includes the waits); a statement that mostly waited needs another fix than a slow plan.

Answer with a ranked list of causes. For each: the cause, the evidence (operator, numbers), confidence, and how to fix it (text only; do not run anything).
