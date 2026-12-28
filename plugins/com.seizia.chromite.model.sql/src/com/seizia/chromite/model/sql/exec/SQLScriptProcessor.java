/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.seizia.chromite.model.sql.exec;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBFetchProgress;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.*;
import com.seizia.chromite.model.sql.data.SQLQueryDataContainer;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.utils.DurationFormat;
import com.seizia.chromite.utils.DurationFormatter;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Consumer;

/**
 * SQLScriptProcessor
 *
 * 설계 (Chromite): 읽기 전용 연결에서는 데이터나 개체를 바꾸는 문장과 세션을 읽기·쓰기로 바꾸는 문장({@link SQLReadOnlyCheck#getRefusal})을 보내지 않고 그 문장만 거절한다.
 * 거절은 그 문장의 오류로 다루어 오류 처리 설정을 따른다(멈춤이면 거기서 멈추고, 무시면 다음 문장을 계속함). 읽는 문장은 실행된다.
 * 무시로 끝까지 돌았어도 거절한 문장이 있으면 실행을 실패로 끝낸다: 사용자가 바란 변경이 일어나지 않았기 때문이다. 쿼리 창은 실행 전체를
 * 거절하지만 작업은 사용자 결정(2026-12-05)에 따라 문장마다 판단한다. 커밋·롤백은 하지 않는다(거절한 문장은 서버에 가지 않음).
 *
 * 설계 (Chromite): 오류 무시({@link SQLScriptErrorHandling#IGNORE})로 건너뛴 오류는 문장마다 한 번 로그에 남기고(문장 첫 줄과 서버 오류)
 * 스크립트 끝에 실패한 문장 수를 쓴다. 실행은 사용자가 고른 대로 계속하고 성공으로 끝나므로, 로그와 실패 수({@link #getFailedStatementCount})가
 * 아니면 문장이 실패한 것을 알 수 없다. 한 번만 쓰는 것은 마지막으로 쓴 오류({@code reportedError})와 비교해서다: 포함한 스크립트의 문장은
 * 안쪽 실행이 쓰고, 성공한 제어 명령은 앞 문장의 {@code lastError}를 그대로 두기 때문이다.
 *
 * 변경 이력:
 * - 2026-11-08 {@code @include}가 돌려준 {@link SQLIncludedScript}의 문장을 그 파일의 스크립트 문맥으로 실행한다. 바깥 문맥으로 실행하면
 *   안에서 다시 포함하는 상대 경로의 기준과 포함 고리 검사가 틀린다 (docs/chromite/swing-query-commands.md "@include")
 * - 2026-11-08 배치 오류: 여러 문장 배치의 뒤 문장 오류({@code getMoreResults} 예외)를 로그에만 쓰고 넘어가서 작업이 성공으로 끝나던 것을
 *   고쳤다. 오류는 그 쿼리의 실패가 되고(오류 처리 설정대로 멈춤), 오류 뒤 결과와 첫 문장 오류 뒤에 실행된 문장의 결과도 읽는다
 *   ({@link SQLBatchErrors}, docs/chromite/sql-batch-errors.md)
 * - 2026-11-12 연결이 끊긴 뒤 모든 문장을 다시 실행하던 복구를 SQL 편집기와 같은 허용 목록으로({@link SQLQueryRecovery}, 앱 변경 #86):
 *   읽기만 하는 SELECT 하나만 다시 실행한다 (docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-12-05 읽기 전용 연결에서 데이터나 개체를 바꾸는 문장을 보내기 전에 거절({@link SQLReadOnlyCheck}, 쿼리 창과 같은 판단과 글).
 *   SQL 스크립트 작업이 읽기 전용 연결에서 쓰기와 DDL을 실행했다(SQL Server·Oracle). 앱 변경 234,
 *   docs/chromite/swing-sql-exec-safety.md "SQL 스크립트 작업의 읽기 전용 연결"
 * - 2026-12-06 오류 무시로 건너뛴 문장의 오류를 작업 로그에 쓰고 끝에 실패한 문장 수를 씀. 전에는 오류가 로그에 없고 작업이 성공으로 끝나
 *   문장이 실패한 것을 알 수 없었다(무시일 때 실행을 계속한다고 돌려주어 오류를 쓰는 분기에 닿지 않았음). 앱 변경 267,
 *   docs/chromite/swing-database-tasks.md "SQL 스크립트 작업"
 * - 2026-12-12 세션을 읽기·쓰기로 바꾸는 문장도 읽기 전용 연결에서 보내지 않고 그 거절 글로 거절({@link SQLReadOnlyCheck#getRefusal}).
 *   작업이 그 문장을 보내 작업의 세션이 읽기·쓰기가 되고 같은 스크립트의 프로시저 호출이 썼다. 끝의 실패 글은 거절한 종류의 글을 모두 적는다
 *   (앱 변경 326, docs/chromite/swing-sql-exec-safety.md "읽기·쓰기 전환을 모든 경로에서 거절")
 * - 2026-12-26 {@link #setWriteHoursRefusal}: 연결 유형의 쓰기 허용 시간 밖에 시작한 작업의 쓰는 문장을 거절. 시간 안에 시작한 작업은 도중에
 *   자르지 않으므로, 문장마다 시간을 보지 않고 작업이 시작할 때의 답을 받는다 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-27 스크립트를 위해 바꾼 커밋 방식을 세션이 없어진 뒤에도 되돌림({@link DBCTransactionManager#restoreAutoCommit})
 *   (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-27 취소로 멈춘 스크립트는 {@link DBInterruptedException}으로 끝남. 전에는 오류 없이 돌아가 다 실행한 것과 구별되지 않았다. 취소된
 *   문장은 무시한 오류로 세지 않음 (작업 852, docs/chromite/swing-database-tasks.md "실행을 취소했을 때의 결과")
 * - 2026-12-27 취소된 문장이 이미 적용되었을 수 있으면 로그에 씀({@link SQLUncommittedChanges#mayHaveBeenDone})
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-27 값이 없는 매개변수가 있는 문장은 보내지 않고 작업을 실패로 끝냄. 전에는 NULL로 바꿔 실행했다
 *   (작업 895, docs/chromite/swing-database-tasks.md "값이 없는 매개변수")
 * - 2026-12-27 포함한 파일에서 난 오류와 거절에 그 파일과 줄을 붙임({@link SQLIncludedScriptException}). 전에는 작업의 스크립트만 알 수 있었다
 *   (작업 928, docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-28 포함한 파일도 작업의 스크립트처럼 나눔({@link SQLScriptBatches#extractTaskQueries}). 전에는 {@code GO} 배치를 통째로 보내, 배치 안의
 *   문장이 실패해도 그 뒤 문장이 실행됐다. {@code GO n}이 되풀이하는 문장은 매개변수 값을 넣기 전에 원래 글로 되돌림
 *   (작업 963, docs/chromite/swing-database-tasks.md "SQL Server 스크립트의 배치")
 * - 2026-12-28 글이 있는데 문장을 찾지 못한 포함한 파일은 실패 (작업 978, 같은 문서 "문장을 찾지 못한 스크립트")
 * - 2026-12-28 통째로 보낸 배치({@link SQLScriptBatches.WholeBatch})는 로그에 그렇다고 쓰고, 문장마다의 행 수와 오류를 순서대로 씀. 오류 뒤의
 *   문장이 실행되었을 수 있어서다. 가져온 행 수는 결과 집합 여럿의 합이다. 전에는 마지막 것만 셌다 (작업 970, 같은 문서 "변수를 선언한 배치")
 */
public class SQLScriptProcessor {
    private static final String STAT_LOG_PREFIX = "-----------------> ";

    private final DBCExecutionContext executionContext;
    private final List<SQLScriptElement> queries;
    // The context of the running statement: an included file's context while its statements run
    private SQLScriptContext scriptContext;
    // Where the running statement is, while an included file runs; null in the script itself
    @Nullable
    private IncludedSource includedSource;
    private final DBDDataReceiver dataReceiver;
    private final Log log;

    private Throwable lastError = null;
    // The last error written to the log as ignored, so that each one is written and counted once
    private Throwable reportedError;
    // The last error whose place was looked for, and its place in an included file (null: it is in the script itself)
    private Throwable placedError;
    @Nullable
    private String errorPlace;
    // Statements whose error was ignored (IGNORE), refused ones included
    private int failedStatements;
    // The user's cancel left a part of the script undone
    private boolean stopped;
    // What refuses the writing statements: the script's task began outside the write hours of the connection's type
    @Nullable
    private String writeHoursRefusal;
    // Why statements were not sent (getRefusal, fillParameters), each text once, with the place of the first such statement
    // when it is in an included file (else null)
    private final Map<String, String> refusals = new LinkedHashMap<>();
    // Created when the first statement is checked
    private SQLSyntaxManager readOnlySyntaxManager;
    // Statement errors of the running query's batch that the driver reported while the results were read (SQLBatchErrors)
    private final List<Throwable> statementErrors = new ArrayList<>();

    private DBCStatistics statistics;
    private final DBCStatistics totalStatistics = new DBCStatistics();

    private int fetchSize;
    private long offset;
    private long maxRows;
    private long fetchFlags;
    private SQLScriptCommitType commitType = SQLScriptCommitType.AUTOCOMMIT;
    private SQLScriptErrorHandling errorHandling = SQLScriptErrorHandling.STOP_ROLLBACK;

    public SQLScriptProcessor(
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<SQLScriptElement> queries,
        @NotNull SQLScriptContext scriptContext,
        @NotNull DBDDataReceiver dataReceiver,
        @NotNull Log log) {
        this.executionContext = executionContext;
        this.queries = queries;
        this.scriptContext = scriptContext;
        this.dataReceiver = dataReceiver;
        this.log = log;
    }

    public void setFetchSize(int fetchSize) {
        this.fetchSize = fetchSize;
    }

    public void setOffset(long offset) {
        this.offset = offset;
    }

    public void setMaxRows(long maxRows) {
        this.maxRows = maxRows;
    }

    public void setFetchFlags(long fetchFlags) {
        this.fetchFlags = fetchFlags;
    }

    public SQLScriptCommitType getCommitType() {
        return commitType;
    }

    public void setCommitType(SQLScriptCommitType commitType) {
        this.commitType = commitType;
    }

    public SQLScriptErrorHandling getErrorHandling() {
        return errorHandling;
    }

    public void setErrorHandling(SQLScriptErrorHandling errorHandling) {
        this.errorHandling = errorHandling;
    }

    /**
     * @param refusal {@link com.seizia.chromite.model.connection.DBPWriteHours#getRefusal} of the connection when the task
     *                began; statements that write are refused with it. Null (the default) refuses none for the hours
     */
    public void setWriteHoursRefusal(@Nullable String refusal) {
        this.writeHoursRefusal = refusal;
    }

    public void runScript(DBRProgressMonitor monitor) throws DBException {
        RuntimeUtils.setThreadName("SQL script execution");
        statistics = new DBCStatistics();
        try {
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(executionContext);
            try (DBCSession session = executionContext.openSession(monitor, DBCExecutionPurpose.USER_SCRIPT, "SQL Query")) {
                // Set transaction settings (only if autocommit is off)
                if (session.isLoggingEnabled()) {
                    QMUtils.getDefaultHandler().handleScriptBegin(session);
                }

                boolean oldAutoCommit = txnManager == null || txnManager.isAutoCommit();
                boolean newAutoCommit = (commitType == SQLScriptCommitType.AUTOCOMMIT);
                if (txnManager != null && txnManager.isSupportsTransactions() && oldAutoCommit != newAutoCommit) {
                    txnManager.setAutoCommit(monitor, newAutoCommit);
                }

                monitor.beginTask("Execute queries (" + queries.size() + ")", queries.size());
                executeScript(session, queries, true);
                monitor.done();
                if (failedStatements > 0) {
                    log.warn("Script executed with errors: " + failedStatements + " statement(s) failed, errors ignored");
                }

                // Commit data
                if (txnManager != null && txnManager.isSupportsTransactions() && !oldAutoCommit && commitType != SQLScriptCommitType.AUTOCOMMIT) {
                    monitor.beginTask("Finish transaction", 1);
                    if (lastError == null || errorHandling == SQLScriptErrorHandling.STOP_COMMIT) {
                        if (commitType != SQLScriptCommitType.NO_COMMIT) {
                            monitor.subTask("Commit");
                            txnManager.commit(session);
                        }
                    } else if (errorHandling == SQLScriptErrorHandling.STOP_ROLLBACK) {
                        monitor.subTask("Rollback");
                        txnManager.rollback(session, null);
                    } else {
                        // Just ignore error
                        monitor.subTask("Script executed with errors. Changes were not committed.");
                    }
                    monitor.done();
                }

                // Restore transactions settings
                if (txnManager != null && txnManager.isSupportsTransactions() && oldAutoCommit != newAutoCommit) {
                    txnManager.restoreAutoCommit(monitor, oldAutoCommit);
                }
                if (session.isLoggingEnabled()) {
                    QMUtils.getDefaultHandler().handleScriptEnd(session);
                }
            }
        } catch (Throwable ex) {
            throw new DBCException("Error during SQL script execution", ex);
        }

        if (lastError != null && errorHandling != SQLScriptErrorHandling.IGNORE) {
            if (errorPlace != null) {
                throw new SQLIncludedScriptException("Script execute failed", lastError, errorPlace);
            }
            throw new DBCException("Script execute failed", lastError);
        }
        if (stopped) {
            throw new DBInterruptedException("Script execution was canceled");
        }
        if (!refusals.isEmpty()) {
            // The errors were ignored and the rest of the script ran, but what it asked for was not done
            StringJoiner text = new StringJoiner("\n");
            refusals.forEach((refusal, place) -> text.add(place == null ? refusal : refusal + " (" + place + ")"));
            throw new DBCException(text.toString());
        }
    }

    private void executeScript(
        @NotNull DBCSession session,
        @NotNull List<SQLScriptElement> script,
        boolean trackMonitor
    ) {
        for (SQLScriptElement query : script) {
            if (session.getProgressMonitor().isCanceled()) {
                stopped = true;
                break;
            }
            // Execute query
            boolean runNext = executeSingleQuery(session, query);
            if (lastError != null && lastError != placedError) {
                placedError = lastError;
                errorPlace = describePlace(session, query, lastError);
            }
            boolean canceled = lastError != null && lastError != reportedError
                && DBExecUtils.isCanceledByUser(session.getProgressMonitor(), session.getDataSource(), lastError);
            if (canceled && query instanceof SQLQuery sqlQuery && SQLUncommittedChanges.mayHaveBeenDone(executionContext, sqlQuery, lastError)) {
                log.warn(STAT_LOG_PREFIX + "The statement may have been done: check the data");
            }
            if (canceled && errorHandling == SQLScriptErrorHandling.IGNORE) {
                // Not an error to ignore
                stopped = true;
                break;
            }
            if (errorHandling == SQLScriptErrorHandling.IGNORE && lastError != null && lastError != reportedError) {
                reportIgnoredError(query, lastError);
            }
            if (!runNext) {
                if (lastError == null) {
                    // Execution cancel
                    break;
                }
                if (errorHandling != SQLScriptErrorHandling.IGNORE) {
                    if (!statementErrors.contains(lastError)) {
                        // A collected statement error is already in the log
                        log.error(lastError);
                    }
                    break;
                }
            }
            if (trackMonitor) {
                session.getProgressMonitor().worked(1);
            }
        }
    }

    /**
     * The statement (its first line) and the server's error, for an error the script goes on after.
     */
    private void reportIgnoredError(@NotNull SQLScriptElement element, @NotNull Throwable error) {
        reportedError = error;
        failedStatements++;
        String text = element.getText().strip();
        int lineEnd = text.indexOf('\n');
        log.warn(STAT_LOG_PREFIX + "Query failed, error ignored" + (errorPlace == null ? "" : " (" + errorPlace + ")") + "\n"
            + (lineEnd > 0 ? text.substring(0, lineEnd).strip() + " ..." : text) + "\n" + error.getMessage());
    }

    /**
     * The included file and the line in it where an element failed; null for an element of the script itself.
     *
     * @param error the error of the element, or null when only the element's own line is wanted
     */
    @Nullable
    private String describePlace(@NotNull DBCSession session, @NotNull SQLScriptElement element, @Nullable Throwable error) {
        if (includedSource == null) {
            return null;
        }
        SQLIncludedScript script = includedSource.script();
        SQLScriptElement source = includedSource.command() != null ? includedSource.command() : element;
        int line = source instanceof SQLQuery query && error != null
            ? SQLErrorPosition.find(session, script.getText(), query, error).line()
            : SQLErrorPosition.getLine(script.getText(), source.getOffset());
        // The whole path: files of one name in different folders are usual, and a record of a run has no link to the file
        return NLS.bind(ModelSQLMessages.model_sql_exec_included_place, script.getFile(), line);
    }

    private void addRefusal(@NotNull DBCSession session, @NotNull SQLScriptElement element, @NotNull String refusal) {
        if (!refusals.containsKey(refusal)) {
            refusals.put(refusal, describePlace(session, element, null));
        }
    }

    private boolean executeSingleQuery(@NotNull DBCSession session, @NotNull SQLScriptElement scriptElement) {
        SQLScriptElement element = scriptElement;
        if (element instanceof SQLControlCommand controlCommand) {
            log.debug(STAT_LOG_PREFIX + "Execute command\n" + element.getText());
            try {
                SQLControlResult controlResult = scriptContext.executeControlCommand(session.getProgressMonitor(), controlCommand);
                if (controlResult.getTransformed() != null) {
                    element = controlResult.getTransformed();
                } else {
                    return true;
                }
            } catch (Throwable e) {
                if (!(e instanceof DBException)) {
                    log.error("Unexpected error while processing SQL command", e);
                }
                lastError = e;
                return false;
            }
        }
        // The refusal of the statement (getRefusal), set when the element is a statement
        String refusal;
        if (element instanceof SQLIncludedScript includedScript) {
            SQLScriptContext outerContext = scriptContext;
            IncludedSource outerSource = includedSource;
            scriptContext = includedScript.getScriptContext();
            includedSource = new IncludedSource(includedScript, null);
            try {
                // The command splits its file for the query window: whole batches, also those that need not be
                List<SQLScriptElement> elements = SQLReadOnlyCheck.isTransactSql(session.getDataSource().getSQLDialect())
                    ? SQLScriptBatches.extractTaskQueries(session.getDataSource(), includedScript.getText())
                    : includedScript.getScriptElements();
                SQLScriptBatches.checkStatementsFound(session.getDataSource(), includedScript.getText(), elements);
                this.executeScript(session, elements, false);
            } catch (DBException e) {
                lastError = e;
                return false;
            } finally {
                scriptContext = outerContext;
                includedSource = outerSource;
            }
        } else if (element instanceof SQLScript script) {
            IncludedSource outerSource = includedSource;
            if (outerSource != null) {
                includedSource = new IncludedSource(outerSource.script(), scriptElement);
            }
            try {
                this.executeScript(session, script.getScriptElements(), false);
            } finally {
                includedSource = outerSource;
            }
        } else if (!(element instanceof SQLQuery sqlQuery)) {
            log.error("Unsupported SQL element type: " + element);
            return false;
        } else if ((refusal = getRefusal(sqlQuery)) != null) {
            // Not sent: the same rule and text as the query window's refusal
            log.debug(STAT_LOG_PREFIX + "Not executed (" + refusal + ")\n" + sqlQuery.getText());
            addRefusal(session, scriptElement, refusal);
            lastError = new DBCException(refusal);
        } else if (fillParameters(session, sqlQuery)) {
            lastError = null;
            statementErrors.clear();

            try {
                statistics.reset();
                statistics.setQueryText(sqlQuery.getText());

                // After a lost connection only a read is run again (the same rule as the SQL editor)
                SQLQueryRecovery.execute(session, sqlQuery, param -> {
                    long execStartTime = System.currentTimeMillis();
                    executeStatement(session, sqlQuery, execStartTime);
                }, () -> log.debug(STAT_LOG_PREFIX + "Connection lost: reconnected and run again (it only reads)\n" + sqlQuery.getText()), true);
                if (!statementErrors.isEmpty()) {
                    // The batch failed although the statement did not throw
                    lastError = statementErrors.getFirst();
                }
            } catch (Throwable ex) {
                if (!(ex instanceof DBException)) {
                    log.error("Unexpected error while processing SQL", ex);
                }
                lastError = ex;
            } finally {
                // Only now that the results are read: logging walks the driver's error chain (SQLBatchErrors.canReadPast)
                for (Throwable error : statementErrors) {
                    log.error(error);
                }
                scriptContext.clearStatementContext();
            }
            if (lastError != null && sqlQuery instanceof SQLScriptBatches.WholeBatch && !session.getProgressMonitor().isCanceled()) {
                log.warn(STAT_LOG_PREFIX + "The batch was sent as one: its statements after an error may have run");
            }
        }

        return lastError == null || errorHandling == SQLScriptErrorHandling.IGNORE;
    }

    /**
     * @return false when a parameter has no value: the statement is not sent, and the script fails also when it ignores errors
     */
    private boolean fillParameters(@NotNull DBCSession session, @NotNull SQLQuery query) {
        if (!CommonUtils.isEmpty(query.getParameters())) {
            // GO n repeats the same element: the values of its last run are in the text
            query.reset();
        }
        try {
            scriptContext.fillQueryParameters(query, () -> dataReceiver, true);
            return true;
        } catch (DBException e) {
            addRefusal(session, query, e.getMessage());
            lastError = e;
            return false;
        }
    }

    /**
     * On a connection set to read-only, the refusal of a statement that changes data or database objects or switches the
     * session to read-write ({@link SQLReadOnlyCheck#getRefusal}); for a task that began outside the write hours, the refusal
     * of a statement that writes ({@link #setWriteHoursRefusal}); otherwise null. The read-only setting reaches the server
     * only as the driver's {@code setReadOnly}, which SQL Server ignores and Oracle does not enforce for writes and DDL, and
     * which a switch lifts for the rest of the session on PostgreSQL, MySQL and MariaDB.
     */
    @Nullable
    private String getRefusal(@NotNull SQLQuery query) {
        DBPDataSource dataSource = executionContext.getDataSource();
        boolean readOnly = dataSource.getContainer().isConnectionReadOnly();
        if (!readOnly && writeHoursRefusal == null) {
            return null;
        }
        if (readOnlySyntaxManager == null) {
            readOnlySyntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        }
        if (!readOnly) {
            return SQLReadOnlyCheck.isRefusedOutsideWriteHours(dataSource, readOnlySyntaxManager, List.of(query)) ? writeHoursRefusal : null;
        }
        return SQLReadOnlyCheck.getRefusal(dataSource, readOnlySyntaxManager, List.of(query));
    }

    private void executeStatement(@NotNull DBCSession session, SQLQuery sqlQuery, long startTime) throws DBException {
        SQLQueryDataContainer dataContainer = new SQLQueryDataContainer(() -> executionContext, sqlQuery, scriptContext, log);
        DBCExecutionSource source = new AbstractExecutionSource(dataContainer, session.getExecutionContext(), this, sqlQuery);
        final DBCStatement statement = DBUtils.makeStatement(
            source,
            session,
            DBCStatementType.SCRIPT,
            sqlQuery,
            offset,
            maxRows
        );
        DBExecUtils.setStatementFetchSize(statement, 0, maxRows, fetchSize);
        boolean wholeBatch = sqlQuery instanceof SQLScriptBatches.WholeBatch;
        Consumer<Throwable> addError = error -> {
            statementErrors.add(error);
            if (wholeBatch) {
                // Its place among the row counts. Only the message: the error itself is logged when the results are read
                log.debug(STAT_LOG_PREFIX + "Failed: " + error.getMessage());
            }
        };

        // Execute statement
        try {
            log.debug(STAT_LOG_PREFIX + (wholeBatch ? "Execute batch as one, because it declares a variable\n" : "Execute query\n")
                + sqlQuery.getText());
            boolean hasResultSet;
            try {
                hasResultSet = statement.executeStatement();
            } catch (DBCException e) {
                // The first statement of a batch failed and the later ones may still have run (SQL Server)
                hasResultSet = SQLBatchErrors.resumeAfterExecuteError(session, statement, e, addError);
            }

            statistics.addExecuteTime(System.currentTimeMillis() - startTime);
            statistics.addStatementsCount();

            long updateCount = -1;
            while (true) {
                // Fetch data only if we have to fetch all results or if it is rs requested
                {
                    if (hasResultSet) {
                        DBCResultSet resultSet = statement.openResultSet();
                        if (resultSet == null) {
                            // Kind of bug in the driver. It says it has resultset but returns null
                            break;
                        } else {
                            try {
                                hasResultSet = fetchQueryData(session, resultSet, dataReceiver);
                            } catch (DBCException e) {
                                // A statement of the batch failed while its rows were read: the later results are still read
                                if (!SQLBatchErrors.canReadPast(session, e)) {
                                    throw e;
                                }
                                addError.accept(e);
                            }
                        }
                    }
                }
                if (!hasResultSet) {
                    try {
                        updateCount = statement.getUpdateRowCount();
                        if (updateCount >= 0) {
                            statistics.addRowsUpdated(updateCount);
                            if (wholeBatch) {
                                log.debug(STAT_LOG_PREFIX + "Updated " + updateCount + " row(s)");
                            }
                        }
                    } catch (DBCException e) {
                        // In some cases we can't read update count
                        // This is bad but we can live with it
                        // Just print a warning
                        log.warn("Can't obtain update count", e);
                    }
                }
                if (!hasResultSet && updateCount < 0) {
                    // Nothing else to fetch
                    break;
                }

                if (session.getDataSource().getInfo().supportsMultipleResults()) {
                    // An error of a later statement of the batch fails the query; the results after it are still read
                    hasResultSet = SQLBatchErrors.nextResults(session, statement, addError);
                    updateCount = hasResultSet ? -1 : 0;
                } else {
                    break;
                }
            }
        } finally {
            try {
                Throwable[] warnings = statement.getStatementWarnings();
                if (warnings != null) {
                    for (Throwable warning : warnings) {
                        scriptContext.getOutputWriter().println(null, warning.getMessage());
                    }
                }
            } catch (Throwable e) {
                log.warn("Can't read execution warnings", e);
            }
            try {
                statement.close();
            } catch (Throwable e) {
                log.error("Error closing statement", e);
            }
            String duration = DurationFormatter.format(Duration.ofMillis(statistics.getExecuteTime()), DurationFormat.MEDIUM);
            log.debug(STAT_LOG_PREFIX + "Time: " + duration +
                (statistics.getRowsFetched() >= 0 ? ", fetched " + statistics.getRowsFetched() + " row(s)" : "") +
                (statistics.getRowsUpdated() >= 0 ? ", updated " + statistics.getRowsUpdated() + " row(s)" : ""));

            totalStatistics.accumulate(statistics);
        }
    }

    private boolean fetchQueryData(DBCSession session, DBCResultSet resultSet, DBDDataReceiver dataReceiver) throws DBException {
        if (dataReceiver == null) {
            // No data pump - skip fetching stage
            return false;
        }
        if (resultSet == null) {
            return false;
        }
        DBRProgressMonitor monitor = session.getProgressMonitor();
        monitor.subTask("Fetch result set");
        DBFetchProgress fetchProgress = new DBFetchProgress(session.getProgressMonitor());

        DBDDataReceiver.startFetchWorkflow(dataReceiver, session, resultSet, 0, 0);

        try (resultSet) {
            long fetchStartTime = System.currentTimeMillis();

            // Fetch all rows
            while (resultSet.nextRow()) {
                if (fetchProgress.isCanceled()) {
                    stopped = true;
                    break;
                }
                dataReceiver.fetchRow(session, resultSet);
                fetchProgress.monitorRowFetch();
            }
            statistics.addFetchTime(System.currentTimeMillis() - fetchStartTime);
        }

        // A batch may have several result sets
        statistics.setRowsFetched(Math.max(0, statistics.getRowsFetched()) + fetchProgress.getRowCount());
        monitor.subTask(fetchProgress.getRowCount() + " rows fetched");

        return true;
    }

    public DBCStatistics getTotalStatistics() {
        return totalStatistics;
    }

    /**
     * Statements that failed while errors were ignored ({@link SQLScriptErrorHandling#IGNORE}); each is in the log.
     */
    public int getFailedStatementCount() {
        return failedStatements;
    }

    /**
     * @param command the command of the file whose generated statements run (their offsets are not in the file), or null
     */
    private record IncludedSource(@NotNull SQLIncludedScript script, @Nullable SQLScriptElement command) {
    }
}
