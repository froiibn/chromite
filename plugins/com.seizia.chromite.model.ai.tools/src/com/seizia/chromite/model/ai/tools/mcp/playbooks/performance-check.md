Find out what makes the server behind connection "{connection}" slow and what to do about it. Change nothing.

Steps:
1. getServerInfo, then getPerformanceReport: the checks of Activity Monitor > Performance. Each says its source and since when it is counted.
2. If blockedSessions found any: getBlockingChain. getLongRunningQueries for what runs now, getWaitStats for what the server waits for.
3. The three slowest statements: is it many cheap runs, few expensive ones, or waiting for locks? Values in the statements are replaced ('?' and ?).
   Get the plan of a statement worth tuning. SQL Server: getCachedPlans with contains = a stretch of the statement without a replaced value. Elsewhere: explainQuery of a read with values you choose; say that you chose them and that others may give another plan.
4. suggestedIndexes: compare each with the similar indexes named beside it. One more column in an existing index is often enough. Suggestions overlap: do not add them up. fullScans: which condition would an index serve? describeTable for the tables you talk about.
5. duplicateIndexes and unusedIndexes: name the biggest. "Differs" means both may be needed. An index nothing read since the counters started may still serve a month-end job or a replica: tell the user what to check, do not advise a drop.

Answer with a ranked list. For each: the finding, the evidence (numbers, source, counted since), what to do, what it costs (writes, space, risk). Then what was NOT CHECKED, each with its reason: that is not "nothing found".
For an index the user wants, offer openInEditor with the CREATE INDEX: it opens in a query window and is not run.
