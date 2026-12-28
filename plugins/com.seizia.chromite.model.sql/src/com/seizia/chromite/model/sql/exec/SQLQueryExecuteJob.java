/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.impl.AbstractStatement;
import com.seizia.chromite.model.impl.local.LocalStatement;
import com.seizia.chromite.model.impl.local.StatResultSet;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableParametrized;
import com.seizia.chromite.model.sql.*;
import com.seizia.chromite.model.sql.data.SQLQueryDataContainer;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import com.seizia.chromite.model.sql.registry.SQLCommandHandlerDescriptor;
import com.seizia.chromite.model.sql.registry.SQLCommandsRegistry;
import com.seizia.chromite.model.sql.registry.SQLPragmaHandlerDescriptor;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.runtime.jobs.DataSourceJob;
import com.seizia.chromite.runtime.ui.DBPPlatformUI;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Executes SQL script elements in one session: control commands, pragmas, parameter binding, statement execution,
 * multiple results fetching, transaction handling, error handling and statistics.
 * Results are passed to {@link DBDDataReceiver}s and query events to {@link SQLQueryListener}.
 *
 * 설계: SQL 편집기의 실행 로직은 SWT 플러그인의 SQLQueryJob(ui.editors.sql)에 있었다.
 * Swing 편집기가 같은 로직을 쓰도록 UI와 무관한 부분을 그대로 이 클래스로 옮기고,
 * UI가 개입하던 지점(결과 수신기, 대화상자, 편집기 설정값)은 {@link SQLQueryExecuteHandler}로 넘겼다.
 * SQLQueryJob은 이 클래스를 상속해 SWT 구현을 넘기므로 공개 API와 동작이 그대로다.
 * 이미 있는 SQLScriptProcessor(model.sql)는 결과 수신기 하나, 쿼리 이벤트 없음, 행 수 제한 없음이라
 * 편집기 결과 창(결과 집합별 수신기, 쿼리별 결과·경고)에 쓸 수 없어 이 클래스를 따로 두었다.
 * Job이므로 schedule()로 백그라운드 실행하거나, 이미 작업 스레드에 있으면 runDirectly(monitor)로 동기 실행한다.
 * 로거는 실제 클래스 이름을 쓴다(SQLQueryJob 로그 이름 유지).
 *
 * 변경 이력:
 * - 2026-11-06 SQLQueryJob(ui.editors.sql)에서 실행 로직을 옮겨 만듦(docs/chromite/swing-frontend.md "쿼리 실행 계층").
 * - 2026-11-06 Query Library: 핸들러가 값을 바인딩하는 쿼리({@link SQLQueryExecuteHandler#hasBoundParameters})는
 *   스크립트 문장 대신 prepared statement로 만들고 값을 바인딩한다 (docs/chromite/swing-query-library.md "매개변수 바인딩").
 * - 2026-11-06 매개변수 대화상자·실행 확인에서 사용자가 멈춘 실행을 {@link #isCanceledByUser}로 알린다. 그런 실행은 오류 없이
 *   OK 상태로 끝나서 Swing 편집기가 "성공"으로 보였다. Job 상태는 SWT 동작 그대로 둔다 (docs/chromite/swing-sql-editor-plus.md "매개변수").
 * - 2026-11-08 {@code @include}: 명령이 돌려준 {@link SQLIncludedScript}의 문장을 남은 문장 앞에 끼워 같은 루프로 실행한다(오류 처리·취소·
 *   진행·통계가 스크립트 자신의 문장과 같다). 끼운 문장은 그 파일의 스크립트 문맥으로 실행한다(매개변수, 명령, 중첩 포함의 기준 폴더).
 *   다시 실행하면 처음 받은 문장부터 다시 읽는다 (docs/chromite/swing-query-commands.md "@include").
 * - 2026-11-08 배치 오류: 여러 문장 배치(SQL Server GO 배치)의 뒤 문장 오류를 경고로 바꾸던 처리({@code getMoreResults} 예외, 행을 일부 읽은 뒤
 *   읽기 오류)를 없앴다. 오류는 쿼리 오류로 모으고({@link SQLQueryResult#addError}) 그 뒤 결과도 계속 읽으며, 쿼리는 실패로 끝난다.
 *   첫 문장이 실패해도 뒤 문장이 실행된 배치는 그 결과를 읽는다({@link SQLBatchErrors}, docs/chromite/sql-batch-errors.md).
 * - 2026-11-08 문장이 오류 없이 끝나고 결과를 다 읽은 뒤, 닫기 전에 {@link SQLQueryExecuteHandler#afterStatementExecuted}를 부른다
 *   (Altibase 실제 계획, docs/chromite/swing-sql-editor-plus.md "실제 계획 토글을 Altibase·Oracle로").
 * - 2026-11-12 연결이 끊긴 뒤의 자동 재실행을 허용 목록으로({@link SQLQueryRecovery}, 앱 변경 #86). 전의 {@code shouldRecoverQuery}는
 *   하나로 파싱된 INSERT·UPDATE·DELETE·SELECT INTO만 뺐기 때문에 SQL Server 배치(INSERT + WAITFOR)가 다시 연결한 세션에서 통째로
 *   다시 실행되어 INSERT가 두 번 커밋되었다. 읽기를 다시 실행했으면 Messages에 그렇게 적는다 (docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-11-22 실행·읽기 오류를 취소로 보는 것은 모니터가 취소됐을 때(사용자의 중지)와 프로세스 안의 중단뿐이다. 전에는 연결의 오류 도우미가
 *   취소로 보는 드라이버 오류도 취소로 보아, 문장 시간 초과와 다른 세션이 보낸 취소가 오류 없이 "쿼리를 실행했습니다."로 끝났다 (앱 변경 #169,
 *   docs/chromite/swing-frontend.md "DB별 취소 오류의 분류")
 * - 2026-12-06 수동 커밋의 COMMIT/ROLLBACK 문장 뒤 트랜잭션 관리자의 커밋·롤백({@link #handleTransactionStatements})은 문장이 성공한 뒤 한 번만
 *   한다. 스크립트 루프도 같은 호출을 해서 쿼리 관리자에 트랜잭션 끝이 두 번 남았고, 루프의 호출은 문장이 실패·중지되었거나 실행 확인에서
 *   거절되어 보내지 않았어도 커밋·롤백했다(거절한 COMMIT이 앞의 변경을 커밋함) (앱 변경 270, docs/chromite/transactions.md "COMMIT/ROLLBACK 문장")
 * - 2026-12-10 그 끝내기를 커밋·롤백 요청이 아니라 문장이 끝냈다는 알림({@link DBCTransactionManager#transactionEndedByStatement})으로 한다.
 *   SQLite 드라이버가 뒤따르는 커밋·롤백을 거절해 성공한 문장이 "Query completed with errors"가 되고 기록이 열린 채 남았다 (앱 변경 313,
 *   docs/chromite/transactions.md "COMMIT/ROLLBACK 문장")
 * - 2026-12-14 읽기 전용 연결에서 명령이 실행 중에 만든 문장(Oracle {@code EXEC 문장}이 바뀐 {@code BEGIN 문장; END;}, {@code @ai}가 만든 문장,
 *   {@code @include}·{@code source}로 읽은 파일의 문장)을 보내기 전에 쿼리 창과 같은 판단({@link SQLReadOnlyCheck#getRefusal})으로 거절한다
 *   ({@link #getReadOnlyRefusal}). 프런트엔드는 실행 전에 요소를 판단하는데 그때 명령은 문장이 아니어서, 읽기 전용 Oracle 연결에서 {@code EXEC INSERT …}가
 *   쿼리 창과 Query Library 예약 실행으로 보내져 썼고, 예약 실행은 포함한 파일의 쓰는 문장도 보냈다. 거절은 명령의 오류로 실행을 멈추고(앞 문장은
 *   보낸 뒤) 거절한 문장은 보내지 않는다 (앱 변경 346, docs/chromite/swing-sql-exec-safety.md "명령이 만든 문장")
 * - 2026-12-21 Chromite: 진행 글의 쿼리(512자)를 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 658, docs/chromite/model-fixes.md "다른 번들의 글 자르기와 두 반쪽 문자")
 * - 2026-12-25 Chromite: 매개변수를 실행 확인 질문보다 먼저 채움. 질문이 보낼 문장 그대로를 보여 주고 그 문장이 바꿀 행을 셀 수 있게. 질문에
 *   세션을 넘김 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-26 Chromite: 쓰기 전에 연결 이름을 입력하게 하는 연결 유형이면 실행 하나에서 처음 묻는 문장의 질문이 이름을 받게 함
 *   ({@link SQLSessionStatementCheck}인 문장은 빼고). "SQL 실행 확인"이 꺼져 있거나 모두 실행을 누른 뒤에도 물음 (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 Chromite: 스마트 커밋이 수동 커밋으로 바꾼 글이 실패하거나 취소되면, 남긴 변경이 없을 때만 자동 커밋으로 되돌림
 *   ({@code DBExecUtils.returnToAutoCommit}). 전에는 늘 되돌려 취소한 배치의 앞 문장이 커밋되었다 (작업 730, docs/chromite/connection-lifecycle.md)
 * - 2026-12-26 Chromite: 연결 유형의 쓰기 허용 시간 밖이면 쓰는 문장을 보내기 직전에 거절({@link #isRefusedByWriteHours}). 스크립트가 도는 동안이나
 *   질문이 열려 있는 동안 시간이 끝나는 것은 실행 전의 판단이 모른다. 실행은 거기서 멈추고 열린 트랜잭션은 그대로 둔다 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 Chromite: {@link #handleTransactionStatements}는 COMMIT·ROLLBACK 하나뿐인 글 뒤에만 끝을 알림. 첫 문장의 종류만 보아 SQL Server에서
 *   {@code COMMIT; UPDATE …} 배치의 UPDATE를 묻지 않고 커밋하고 {@code ROLLBACK; UPDATE …}의 UPDATE를 버렸다 (작업 733,
 *   docs/chromite/transactions.md "여러 문장인 글의 COMMIT과 ROLLBACK")
 * - 2026-12-26 Chromite: 프런트엔드가 거절한 {@code @include} 파일은 실행의 오류({@link SQLQueryExecuteHandler#confirmIncludedScript}의 예외). 전에는
 *   사용자의 취소로 끝났다 (작업 737, docs/chromite/swing-query-commands.md "@include")
 * - 2026-12-27 Chromite: 보내지 못한 취소 뒤의 오류는 문장의 오류로 보고함({@link #isUserCancel}). 취소로 보면 서버의 오류가 사라졌다 (작업 787,
 *   docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-27 Chromite: 스크립트를 위해 바꾼 커밋 방식을 세션이 없어진 뒤에도 되돌림({@link DBCTransactionManager#restoreAutoCommit})
 *   (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-27 Chromite: 물을 수 없는 실행에서 값이 없는 매개변수는 문장의 오류 (작업 895, docs/chromite/swing-database-tasks.md
 *   "값이 없는 매개변수")
 * - 2026-12-27 Chromite: 사용자가 멈춘 문장의 드라이버 오류를 {@link SQLQueryResult#getCancelError}로 알림
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-28 Chromite: 매개변수를 채우기 전에 문장을 원문으로 되돌림. {@code GO n}은 같은 문장 객체를 되풀이해, 두 번째부터 이미 채운 글에 값을 다시
 *   넣어 오류가 나거나 틀린 값을 보냈다 (작업 985, docs/chromite/swing-frontend.md "GO 배치")
 * - 2026-12-28 Chromite: 자동 커밋으로 바뀐 뒤에도 열려 있던 트랜잭션을 끝낸 COMMIT·ROLLBACK 문장도 트랜잭션 관리자에 알림
 *   ({@link DBCTransactionManager#isStatementEndReported}, 작업 998, docs/chromite/transactions.md "입력한 IMPLICIT_TRANSACTIONS")
 */
public class SQLQueryExecuteJob extends DataSourceJob {
    private static final String PLUGIN_ID = "com.seizia.chromite.model.sql";

    private final Log log = Log.getLog(getClass());

    public static final Object STATS_RESULTS = new Object();
    private static final int MAX_UPDATE_COUNT_READS = 1000;

    private final DBSDataContainer dataContainer;
    // The elements the job was created with; queries also has the statements of included files after their @include
    private final List<SQLScriptElement> scriptQueries;
    private final List<SQLScriptElement> queries;
    private final SQLScriptContext scriptContext;
    // The script context of each statement of an included file (the others run in scriptContext)
    private final Map<SQLScriptElement, SQLScriptContext> includedContexts = new IdentityHashMap<>();
    // The script context of the element that runs now (job thread)
    private SQLScriptContext currentScriptContext;
    private final SQLQueryListener listener;
    private final SQLQueryExecuteHandler handler;
    // Created when the first statement produced by a command is judged on a read-only connection
    private SQLSyntaxManager readOnlySyntaxManager;

    private DBDDataFilter dataFilter;
    private boolean connectionInvalidated = false;

    private SQLScriptCommitType commitType = SQLScriptCommitType.NO_COMMIT;
    private SQLScriptErrorHandling errorHandling = SQLScriptErrorHandling.STOP_ROLLBACK;
    private boolean fetchResultSets = true;
    private long rsOffset;
    private long rsMaxRows;

    private DBCStatement curStatement;
    private final List<DBCResultSet> curResultSets = new ArrayList<>();
    private Throwable lastError = null;

    private DBCStatistics statistics;
    private int fetchResultSetNumber;
    private int resultSetNumber;
    private SQLScriptElement lastGoodQuery;
    private int queryNum = 0;

    private boolean skipConfirmation;
    // The user typed the connection's name in this run (SQLQueryExecuteHandler.isConnectionNameRequired)
    private boolean connectionNameTyped;
    private boolean stoppedByWriteHoursEnd;
    // DBPWriteHours.getRefusal when the run began, for a run that the end of the hours does not stop
    private String writeHoursRefusalAtStart;
    /**
     * The user stopped the script in a dialog of the run (parameter values, execution confirmation). The job still
     * ends with an OK status, as it always did for the SWT editor, so front ends that report the outcome read this.
     */
    private volatile boolean canceledByUser;
    private int fetchSize;
    private long fetchFlags;
    private SQLQueryResult curResult;

    private transient int rowsFetched;

    /**
     * Commit type and error handling default to the SQL editor preference defaults
     * ({@link SQLScriptCommitType#NO_COMMIT}, {@link SQLScriptErrorHandling#STOP_ROLLBACK}),
     * all result sets are fetched, and the row limit is {@link ModelPreferences#RESULT_SET_MAX_ROWS}
     * of the connection.
     *
     * @param dataContainer data container of the execution source, may be null
     * @param queries       script elements to execute in order
     * @param listener      query and script events, may be null
     * @param handler       result receivers, user interaction and editor settings
     */
    public SQLQueryExecuteJob(
        @NotNull String name,
        @NotNull DBCExecutionContext executionContext,
        @Nullable DBSDataContainer dataContainer,
        @NotNull List<SQLScriptElement> queries,
        @NotNull SQLScriptContext scriptContext,
        @Nullable SQLQueryListener listener,
        @NotNull SQLQueryExecuteHandler handler
    ) {
        super(name, executionContext);
        this.dataContainer = dataContainer;
        this.scriptQueries = List.copyOf(queries);
        this.queries = new ArrayList<>(queries);
        this.scriptContext = scriptContext;
        this.currentScriptContext = scriptContext;
        this.listener = listener;
        this.handler = handler;
        this.rsMaxRows = getDataSourceContainer().getPreferenceStore().getInt(ModelPreferences.RESULT_SET_MAX_ROWS);
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + " (" + queries + ")";
    }

    public void setCommitType(@NotNull SQLScriptCommitType commitType) {
        this.commitType = commitType;
    }

    public void setErrorHandling(@NotNull SQLScriptErrorHandling errorHandling) {
        this.errorHandling = errorHandling;
    }

    /**
     * @param stopped the writing statements of a run that began inside the write hours are refused once these end (a run the
     *                user watches). False (the default) lets such a run finish: an unattended one is refused only as a whole
     */
    public void setStoppedByWriteHoursEnd(boolean stopped) {
        this.stoppedByWriteHoursEnd = stopped;
    }

    public void setFetchResultSets(boolean fetchResultSets)
    {
        this.fetchResultSets = fetchResultSets;
    }

    public SQLScriptElement getLastQuery()
    {
        return queries.isEmpty() ? null : queries.getFirst();
    }

    public SQLScriptElement getLastGoodQuery() {
        return lastGoodQuery;
    }

    public DBCStatement getCurrentStatement() {
        return curStatement;
    }

    public SQLQueryResult getCurrentQueryResult() {
        return curResult;
    }

    /**
     * The script context of the element that runs now: the job's context, or the context of an included file
     * ({@link SQLIncludedScript#getScriptContext()}) while its statements run. For query events, in the job thread.
     */
    @NotNull
    public SQLScriptContext getCurrentScriptContext() {
        return currentScriptContext;
    }

    /**
     * Whether the last run was stopped by the user in a dialog (parameter values or execution confirmation canceled).
     * Such a run ends without an error and with an OK job status; a canceled progress monitor is reported by the
     * job status instead.
     */
    public boolean isCanceledByUser() {
        return canceledByUser;
    }

    private boolean hasLimits()
    {
        return rsOffset >= 0 && rsMaxRows > 0;
    }

    public void setResultSetLimit(long offset, long maxRows) {
        this.rsOffset = offset;
        this.rsMaxRows = maxRows;
    }

    public void setFetchSize(int fetchSize) {
        this.fetchSize = fetchSize;
    }


    public void setFetchFlags(long fetchFlags) {
        this.fetchFlags = fetchFlags;
    }

    /**
     * Plugin ID of the status returned by {@link #run(DBRProgressMonitor)}.
     */
    @NotNull
    protected String getStatusPluginId() {
        return PLUGIN_ID;
    }

    @NotNull
    @Override
    protected IStatus run(@NotNull DBRProgressMonitor monitor)
    {
        RuntimeUtils.setThreadName("SQL script execution");
        statistics = new DBCStatistics();
        skipConfirmation = false;
        connectionNameTyped = false;
        writeHoursRefusalAtStart = DBPWriteHours.getRefusal(getDataSourceContainer());
        canceledByUser = false;
        if (queryNum == queries.size()) {
            queryNum = 0;
            // A new run of the whole script: its @include commands read their files again
            queries.clear();
            queries.addAll(scriptQueries);
            includedContexts.clear();
        }
        monitor.beginTask("Execute SQL script", queries.size());
        try {
            DBCExecutionContext context = getExecutionContext();
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
            DBCExecutionPurpose purpose = queries.size() > 1 ? DBCExecutionPurpose.USER_SCRIPT : DBCExecutionPurpose.USER;
            try (DBCSession session = context.openSession(monitor, purpose, "SQL Query")) {
                // Set transaction settings (only if autocommit is off)
                if (session.isLoggingEnabled()) {
                    QMUtils.getDefaultHandler().handleScriptBegin(session);
                }

                boolean oldAutoCommit = txnManager == null || txnManager.isAutoCommit();
                boolean newAutoCommit = (commitType == SQLScriptCommitType.AUTOCOMMIT);
                if (txnManager != null && !oldAutoCommit && newAutoCommit) {
                    txnManager.setAutoCommit(monitor, true);
                }

                monitor.beginTask(this.getName(), queries.size());

                // Notify job start
                if (listener != null) {
                    try {
                        listener.onStartScript();
                    } catch (Exception e) {
                        log.error(e);
                    }
                }

                resultSetNumber = 0;
                while (queryNum < queries.size()) {
                    // Execute query
                    SQLScriptElement query = queries.get(queryNum);

                    fetchResultSetNumber = resultSetNumber;
                    boolean runNext = executeSingleQuery(session, query, true);

                    if (!runNext) {
                        if (lastError == null) {
                            // Execution cancel
                            break;
                        }
                        // Ask to continue
                        log.error(lastError);
                        boolean isQueue = isQueue();
                        DBPPlatformUI.UserResponse response = handler.handleExecutionError(
                            (isQueue ? "SQL script execution" : "SQL query execution") +
                                "\n" +  GeneralUtils.getFirstMessage(lastError),
                            lastError,
                            isQueue);

                        boolean stopScript = false;
                        boolean tryAgain = false;
                        switch (response) {
                            case STOP:
                                // just stop execution
                                stopScript = true;
                                break;
                            case RETRY:
                                // just make it again
                                tryAgain = true;
                                break;
                            case IGNORE:
                                // ignore error
                                lastError = null;
                                break;
                            case IGNORE_ALL:
                                lastError = null;
                                errorHandling = SQLScriptErrorHandling.IGNORE;
                                break;
                        }

                        if (stopScript) {
                            break;
                        } else if (tryAgain) {
                            RuntimeUtils.pause(100);
                            continue;
                        }
                    }

                    // Check monitor
                    if (monitor.isCanceled()) {
                        break;
                    }
                    monitor.worked(1);
                    queryNum++;
                }
                if (statistics.getStatementsCount() > 0) {
                    showExecutionResult(session);
                }
                monitor.done();

                // Commit data
                if (txnManager != null && txnManager.isSupportsTransactions() && !oldAutoCommit && commitType != SQLScriptCommitType.AUTOCOMMIT) {
                    if (lastError == null || errorHandling == SQLScriptErrorHandling.STOP_COMMIT) {
                        if (commitType != SQLScriptCommitType.NO_COMMIT) {
                            monitor.beginTask("Commit data", 1);
                            txnManager.commit(session);
                            monitor.done();
                        }
                    } else if (errorHandling == SQLScriptErrorHandling.STOP_ROLLBACK) {
                        monitor.beginTask("Rollback data", 1);
                        txnManager.rollback(session, null);
                        monitor.done();
                    } else {
                        // Just ignore error
                        log.info("Script executed with errors. Changes were not committed.");
                    }
                }

                // Restore transactions settings
                if (txnManager != null && !oldAutoCommit && newAutoCommit) {
                    txnManager.restoreAutoCommit(monitor, false);
                }
                if (session.isLoggingEnabled()) {
                    QMUtils.getDefaultHandler().handleScriptEnd(session);
                }

                if (listener != null) {
                    listener.onEndSqlJob(session, getSqlJobResult());
                }

                // Return success
                return new Status(
                    Status.OK,
                    getStatusPluginId(),
                    "SQL job completed");
            }
        }
        catch (Throwable ex) {
            return new Status(
                Status.ERROR,
                getStatusPluginId(),
                "Error during SQL job execution: " + ex.getMessage());
        }
        finally {
            monitor.done();

            // Notify job end
            if (listener != null) {
                try {
                    listener.onEndScript(statistics, lastError != null);
                } catch (Exception e) {
                    log.error(e);
                }
            }
        }
    }

    private boolean isQueue() {
        return handler.isIncludedScript() || queryNum < queries.size() - 1;
    }

    @NotNull
    private SqlJobResult getSqlJobResult() {
        if (queries.get(queries.size() - 1) == lastGoodQuery && lastError == null) {
            return SqlJobResult.SUCCESS;
        } else if (lastGoodQuery != null) {
            return SqlJobResult.PARTIAL_SUCCESS;
        } else {
            return SqlJobResult.FAILURE;
        }
    }

    /**
     * Ends the transaction in the transaction manager after a COMMIT or ROLLBACK statement ran without an error in manual
     * commit mode, so that the Query Manager, the transaction listeners and the transaction tracker see it ended. Called
     * once per statement, only after it succeeded: a statement that failed, was stopped, was refused in the execution
     * confirmation or did not run must not commit or roll back. The statement ended the transaction, so the manager is told
     * so ({@link DBCTransactionManager#transactionEndedByStatement}) instead of being asked to commit or roll back: a driver
     * that refuses its own commit or rollback after it (SQLite's) must not turn the statement into an error.
     * <p>
     * Only for a text that is this one statement. A text of several ({@code COMMIT; DELETE …}, a T-SQL batch or a selection)
     * is classified by its first statement, but the manager's commit or rollback would also end the transaction that its
     * later statements began: it would commit or discard their changes without asking.
     */
    protected void handleTransactionStatements(
        @NotNull DBCTransactionManager txnManager,
        @NotNull DBCSession session,
        @NotNull SQLQuery query
    ) throws DBCException {
        Boolean commit = SQLTransactionEnds.read(session.getDataSource(), query.getText()).certainCommit();
        if (commit != null) {
            txnManager.transactionEndedByStatement(session, commit);
        }
    }

    private boolean executeSingleQuery(
        @NotNull DBCSession session,
        @NotNull SQLScriptElement element,
        final boolean fireEvents
    ) {
        final SQLScriptContext elementContext = includedContexts.getOrDefault(element, scriptContext);
        currentScriptContext = elementContext;
        if (!elementContext.getPragmas().isEmpty() && element instanceof SQLQuery query) {
            final SQLQueryDataContainer container = new SQLQueryDataContainer(this::getExecutionContext, query, elementContext, log);

            for (var it = elementContext.getPragmas().entrySet().iterator(); it.hasNext(); ) {
                final Map.Entry<String, Map<String, Object>> entry = it.next();
                final String id = entry.getKey();
                final SQLPragmaHandlerDescriptor descriptor = SQLCommandsRegistry.getInstance().getPragmaHandler(id);

                if (descriptor != null) {
                    final int result;

                    try {
                        result = descriptor.createHandler().processPragma(session.getProgressMonitor(), container, entry.getValue());
                    } catch (DBException e) {
                        lastError = e;
                        return false;
                    }

                    if (CommonUtils.isBitSet(result, SQLPragmaHandler.RESULT_CONSUME_PRAGMA)) {
                        it.remove();
                    }

                    if (CommonUtils.isBitSet(result, SQLPragmaHandler.RESULT_CONSUME_QUERY)) {
                        return false;
                    }
                }
            }
        }
        if (element instanceof SQLControlCommand controlCommand) {
            try {
                SQLCommandHandlerDescriptor descriptor = SQLCommandsRegistry.getInstance().getCommandHandler(controlCommand.getCommandId());
                if (descriptor != null && descriptor.isInteractive()) {
                    controlCommand.setData(listener);
                }
                SQLControlResult controlResult = elementContext.executeControlCommand(session.getProgressMonitor(), controlCommand);
                if (controlResult.getTransformed() instanceof SQLIncludedScript includedScript) {
                    boolean included = includeScript(includedScript);
                    if (included) {
                        lastGoodQuery = element;
                    }
                    return included;
                } else if (controlResult.getTransformed() != null) {
                    SQLScriptElement transformed = controlResult.getTransformed();
                    // The command's statement exists only now: the front end judged the command, not this text
                    String refusal = getReadOnlyRefusal(transformed instanceof SQLQuery query ? query.getScriptElements() : List.of(transformed));
                    if (refusal != null) {
                        lastError = new DBCException(refusal);
                        return false;
                    }
                    element = transformed;
                } else {
                    if (controlResult.isSuccess()) {
                        lastGoodQuery = element;
                    }
                    return controlResult.isSuccess();
                }
            } catch (Throwable e) {
                if (!(e instanceof DBException)) {
                    log.error("Unexpected error while processing SQL command", e);
                }
                lastGoodQuery = element;
                lastError = e;
                return false;
            } finally {
                if (element instanceof SQLControlCommand finalCommand) {
                    statistics.addStatementsCount();
                    statistics.addMessage("Command " + finalCommand.getCommand() + " processed");
                }
            }
        }
        if (!(element instanceof SQLQuery sqlQuery)) {
            log.error("Unsupported SQL element type: " + element);
            return false;
        }

        // Query may be a nested script
        List<SQLScriptElement> nestedElements = sqlQuery.getScriptElements();

        for (SQLScriptElement nestedElement : nestedElements) {
            if (!(nestedElement instanceof SQLQuery nestedQuery)) {
                log.error("Unsupported SQL element type: " + element);
                return false;
            }

            if (!executeSingleElement(session, fireEvents, nestedQuery, elementContext)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Puts the statements of an included file before the rest of the script, to run in the included file's context.
     * On a read-only connection the file's statements are judged first ({@link #getReadOnlyRefusal}), whatever the front
     * end checked: a refusal is the script's error and nothing of the file is sent.
     *
     * @return false if the user stopped the script or the file's statements were refused
     * @throws DBException the front end refused the file's statements
     */
    private boolean includeScript(@NotNull SQLIncludedScript script) throws DBException {
        if (!handler.confirmIncludedScript(script)) {
            canceledByUser = true;
            return false;
        }
        String refusal = getReadOnlyRefusal(script.getScriptElements());
        if (refusal != null) {
            lastError = new DBCException(refusal);
            return false;
        }
        List<SQLScriptElement> elements = script.getScriptElements();
        for (SQLScriptElement element : elements) {
            includedContexts.put(element, script.getScriptContext());
        }
        queries.addAll(queryNum + 1, elements);
        return true;
    }

    /**
     * On a connection set to read-only, the refusal of statements that a command produced while the script runs (an
     * included file, a command rewritten to SQL such as Oracle's {@code EXEC}, a generated script), when one of them
     * changes data or database objects or switches the session to read-write ({@link SQLReadOnlyCheck#getRefusal});
     * otherwise null. Front ends judge the elements before the run, where a command is no statement yet.
     */
    @Nullable
    private String getReadOnlyRefusal(@NotNull List<SQLScriptElement> elements) {
        DBPDataSource dataSource = getExecutionContext().getDataSource();
        if (!dataSource.getContainer().isConnectionReadOnly()) {
            return null;
        }
        return SQLReadOnlyCheck.getRefusal(dataSource, getReadOnlySyntaxManager(), elements);
    }

    /**
     * Whether the statement writes outside the write hours of the connection's type; the refusal is then the script's error.
     * Every statement passes here right before it is sent, also those of commands and included files. The script stops
     * whatever the error handling is, and the statement is not reported as run.
     */
    private boolean isRefusedByWriteHours(@NotNull SQLQuery query) {
        DBPDataSource dataSource = getExecutionContext().getDataSource();
        String refusal = stoppedByWriteHoursEnd ? DBPWriteHours.getRefusal(dataSource.getContainer()) : writeHoursRefusalAtStart;
        if (refusal == null
            || !SQLReadOnlyCheck.isRefusedOutsideWriteHours(dataSource, getReadOnlySyntaxManager(), List.of(query))
        ) {
            return false;
        }
        lastError = new DBCException(refusal);
        return true;
    }

    private boolean isSessionOnly(@NotNull SQLQuery query) {
        return SQLSessionStatementCheck.isSessionOnly(getExecutionContext().getDataSource(), getReadOnlySyntaxManager(), query);
    }

    @NotNull
    private SQLSyntaxManager getReadOnlySyntaxManager() {
        if (readOnlySyntaxManager == null) {
            readOnlySyntaxManager = SQLReadOnlyCheck.createSyntaxManager(getExecutionContext().getDataSource());
        }
        return readOnlySyntaxManager;
    }

    private boolean executeSingleElement(
        @NotNull DBCSession session,
        boolean fireEvents,
        SQLQuery sqlQuery,
        @NotNull SQLScriptContext elementContext
    ) {
        lastError = null;

        final SQLQuery originalQuery = sqlQuery;

        DBRProgressMonitor monitor = session.getProgressMonitor();
        monitor.beginTask("Get data receiver", 1);
        monitor.subTask("Create results view");
        if (!CommonUtils.isEmpty(originalQuery.getParameters())) {
            // The same element runs again for GO n and for a retry: the values of its last run are in the text
            originalQuery.reset();
        }
        try {
            if (!elementContext.fillQueryParameters(
                originalQuery,
                () -> handler.getDataReceiver(originalQuery, resultSetNumber),
                CommonUtils.isBitSet(fetchFlags, DBSDataContainer.FLAG_REFRESH)
            )) {
                // User canceled
                canceledByUser = true;
                return false;
            }
        } catch (DBException e) {
            lastError = e;
            return false;
        }
        monitor.done();

        // Refused, not asked about
        if (isRefusedByWriteHours(originalQuery)) {
            return false;
        }

        // Asked after the parameters are filled in: the question shows the statement that will be sent and the rows it hits
        boolean confirmExecute = !skipConfirmation && getDataSourceContainer().getConnectionConfiguration().getConnectionType().isConfirmExecute();
        // Not skipped by "execute all": that answer may have been given for a COMMIT, without the name
        boolean typeName = !connectionNameTyped && handler.isConnectionNameRequired();
        // Validate all transactional queries
        boolean asked = (confirmExecute || typeName)
            && !SQLSemanticProcessor.isSelectQuery(session.getDataSource().getSQLDialect(), sqlQuery.getText());
        typeName = asked && typeName && !isSessionOnly(sqlQuery);
        if (asked && (confirmExecute || typeName)) {

            SQLQueryExecuteHandler.QueryConfirmation confirmResult = handler.confirmQueryExecution(
                session, sqlQuery, confirmExecute && queries.size() > 1, typeName);
            switch (confirmResult) {
                case NO:
                    return true;
                case YES:
                    break;
                case YES_TO_ALL:
                    skipConfirmation = true;
                    break;
                default:
                    canceledByUser = true;
                    return false;
            }
            connectionNameTyped |= typeName;
            // The hours may have ended while the question was open
            if (isRefusedByWriteHours(originalQuery)) {
                return false;
            }
        }

        final DBCExecutionContext executionContext = getExecutionContext();
        final DBPDataSource dataSource = executionContext.getDataSource();

        long startTime = System.currentTimeMillis();
        boolean startQueryAlerted = false;
        boolean executionCanceled = false;

        // Modify query (filters + parameters)
        String queryText = originalQuery.getText();//.trim();
        if (dataFilter != null && dataFilter.hasFilters()) {
            String filteredQueryText;
            try {
                filteredQueryText = dataSource.getSQLDialect().addFiltersToQuery(
                    session.getProgressMonitor(),
                    dataSource,
                    queryText,
                    dataFilter
                );
            } catch (DBException e) {
                log.error("Unable to add filters to query", e);
                lastError = e;
                return false;
            }
            sqlQuery = new SQLQuery(executionContext.getDataSource(), filteredQueryText, sqlQuery);
        } else {
            sqlQuery = new SQLQuery(executionContext.getDataSource(), queryText, sqlQuery);
        }

        curResult = new SQLQueryResult(sqlQuery);
        if (rsOffset > 0) {
            curResult.setRowOffset(rsOffset);
        }

        monitor.beginTask("Process query", 1);
        monitor.subTask("Initialize context");
        try {
            // Prepare statement
            closeStatement();

            // Check and invalidate connection
            if (!connectionInvalidated && handler.isInvalidateBeforeExecute()) {
                executionContext.invalidateContext(monitor);
                connectionInvalidated = true;
            }

            statistics.setQueryText(sqlQuery.getText());

            // Notify query start
            if (fireEvents && listener != null) {
                // Notify query start
                try {
                    listener.onStartQuery(session, sqlQuery);
                } catch (Exception e) {
                    log.error(e);
                }
                startQueryAlerted = true;
            }

            monitor.subTask("Execute query");
            startTime = System.currentTimeMillis();

            SQLQuery execStatement = sqlQuery;
            DBRRunnableParametrized<DBCSession> executor = param -> {
                boolean changedToManualCommit = false;
                try {
                    // We can't reset statistics here (we can be in script mode)
                    //statistics.setStatementsCount(0);
                    //statistics.setExecuteTime(0);
                    //statistics.setFetchTime(0);
                    //statistics.setRowsUpdated(0);

                    // Toggle smart commit mode
                    if (handler.isSmartAutoCommit()) {
                        changedToManualCommit = DBExecUtils.checkSmartAutoCommit(session, execStatement.getText());
                    }
                    long execStartTime = System.currentTimeMillis();
                    executeStatement(session, execStatement, execStartTime, curResult, elementContext);
                } catch (Throwable e) {
                    // We just switched to manual mode: back to auto commit, unless the text changed something before it failed
                    if (changedToManualCommit) {
                        try {
                            DBExecUtils.returnToAutoCommit(session);
                        } catch (DBCException ex) {
                            log.warn("Error returning to auto commit");
                        }
                    }
                    throw new InvocationTargetException(e);
                }
            };

            // After a lost connection only a read is run again, and the Messages tab says so
            SQLQueryResult queryResult = curResult;
            SQLQueryRecovery.execute(session, execStatement, executor, () -> {
                queryResult.startAgain();
                queryResult.addWarnings(new Throwable[]{new DBCException(ModelSQLMessages.model_sql_exec_lost_ran_again)});
            }, false);
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
            if (txnManager != null && txnManager.isSupportsTransactions()
                && txnManager.isStatementEndReported() && commitType != SQLScriptCommitType.AUTOCOMMIT
            ) {
                handleTransactionStatements(txnManager, session, sqlQuery);
            }
        }
        catch (Throwable ex) {
            // The user's Stop cancels the monitor before the statement. A driver's cancel report without it is a statement
            // timeout or another session's cancel: an error of the query (DBExecUtils.isExecutionCanceled)
            if (isUserCancel(monitor, ex)) {
                executionCanceled = true;
                curResult.setCancelError(ex);
            } else if (!(ex instanceof DBException)) {
                log.error("Unexpected error while processing SQL", ex);
                // After the errors of earlier statements of the batch, if any
                curResult.addError(ex);
                lastError = ex;
            } else {
                curResult.addError(ex);
                lastError = ex;
            }
        }
        finally {
            curResult.setQueryTime(System.currentTimeMillis() - startTime);

            if (fireEvents && listener != null && startQueryAlerted) {
                notifyQueryExecutionEnd(session, curResult);
            }

            monitor.done();
        }

        if (executionCanceled) {
            return false;
        }
        if (lastError == null && curResult.getError() != null) {
            // Statement errors of a batch, collected while its later results were read (SQLBatchErrors): the query
            // failed although the statement did not throw
            lastError = curResult.getError();
        }

        lastGoodQuery = originalQuery;

        if (curResult.getError() != null && errorHandling != SQLScriptErrorHandling.IGNORE) {
            return false;
        }
        // Success
        return true;
    }

    // A cancel that could not be sent stopped nothing: an error after it is the statement's own
    private boolean isUserCancel(@NotNull DBRProgressMonitor monitor, @NotNull Throwable error) {
        return monitor.isCanceled() && !isCancelFailed() || DBExecUtils.isInterruption(error);
    }

    public void notifyQueryExecutionEnd(DBCSession session, SQLQueryResult curResult) {
        // Notify query end
        try {
            listener.onEndQuery(session, curResult, statistics);
        } catch (Exception e) {
            log.error(e);
        }
    }

    private void executeStatement(
        @NotNull DBCSession session,
        SQLQuery sqlQuery,
        long startTime,
        SQLQueryResult curResult,
        @NotNull SQLScriptContext elementContext
    ) throws DBException {
        AbstractExecutionSource source = new AbstractExecutionSource(dataContainer, session.getExecutionContext(), handler.getExecutionController(), sqlQuery);
        source.setScriptContext(elementContext);
        // Natively bound parameters need a prepared statement; everything else is sent as a script (SQLQueryJob)
        final boolean boundParameters = handler.hasBoundParameters(sqlQuery);
        final DBCStatement dbcStatement = DBUtils.makeStatement(
            source,
            session,
            boundParameters ? DBCStatementType.QUERY : DBCStatementType.SCRIPT,
            sqlQuery,
            rsOffset,
            rsMaxRows);
        if (boundParameters) {
            try {
                handler.bindParameters(dbcStatement, sqlQuery);
            } catch (DBCException e) {
                dbcStatement.close();
                throw e;
            }
        }
        DBExecUtils.setStatementFetchSize(dbcStatement, rsOffset, rsMaxRows, fetchSize);
        curStatement = dbcStatement;

        int statementTimeout = handler.getStatementTimeout();
        if (statementTimeout > 0) {
            try {
                dbcStatement.setStatementTimeout(statementTimeout);
            } catch (Throwable e) {
                log.debug("Can't set statement timeout:" + e.getMessage());
            }
        }

        // Execute statement
        try {
            DBRProgressMonitor monitor = session.getProgressMonitor();
            monitor.subTask("Execute query");

            boolean hasResultSet;
            try {
                hasResultSet = dbcStatement.executeStatement();
            } catch (DBCException e) {
                // The first statement of a batch failed and the later ones may still have run (SQL Server)
                hasResultSet = SQLBatchErrors.resumeAfterExecuteError(session, dbcStatement, e, curResult::addError);
            }

            statistics.addExecuteTime(System.currentTimeMillis() - startTime);
            statistics.addStatementsCount();

            curResult.setHasResultSet(hasResultSet);

            long updateCount = -1;
            // Some databases (especially NoSQL) may produce a lot of
            // result sets, we should warn user because it may lead to UI freeze
            int resultSetCounter = 0;
            int updateCountReads = 0;
            boolean confirmed = false;
            while (true) {
                // Fetch data only if we have to fetch all results or if it is rs requested
                if (fetchResultSetNumber < 0 || fetchResultSetNumber == resultSetNumber) {
                    if (hasResultSet && !confirmed && resultSetCounter >= handler.getMaxResultSetsPerQuery()) {
                        hasResultSet = handler.confirmFetchManyResultSets(handler.getMaxResultSetsPerQuery());
                        confirmed = hasResultSet;
                    }
                    if (hasResultSet && fetchResultSets) {
                        DBCResultSet resultSet;
                        try {
                            resultSet = dbcStatement.openResultSet();
                            resultSetCounter++;
                        } catch (DBCException e) {
                            DBPErrorAssistant.ErrorType errorType = DBExecUtils.discoverErrorType(session.getDataSource(), e);
                            if (errorType == DBPErrorAssistant.ErrorType.RESULT_SET_MISSING) {
                                // We need to ignore this error and try to get next results
                                if (dbcStatement.nextResults()) {
                                    continue;
                                }
                            }
                            throw e;
                        }
                        if (resultSet == null) {
                            // Kind of bug in the driver. It says it has resultset but returns null
                            break;
                        } else {
                            DBDDataReceiver dataReceiver = handler.getDataReceiver(sqlQuery, resultSetNumber);
                            if (dataReceiver != null) {
                                try {
                                    hasResultSet = fetchQueryData(session, resultSet, curResult, curResult.addExecuteResult(true), dataReceiver, true);
                                } catch (DBCException e) {
                                    // Checked first: it does not read the driver's error chain, which would drop the
                                    // later results of a SQL Server batch (SQLBatchErrors.canReadPast)
                                    boolean readPast = SQLBatchErrors.canReadPast(session, e);
                                    if (!readPast && isUserCancel(monitor, e)) {
                                        throw e;
                                    }
                                    if (rowsFetched == 0 && !readPast) {
                                        throw e;
                                    }
                                    // The rows fetched so far stay, and the results of the later statements of the batch
                                    // are still read. The error is the query's error, not a warning: the run must fail.
                                    // Not logged here (the log reads the error chain too); the run logs its error when it stops
                                    statistics.setRowsFetched(rowsFetched);
                                    curResult.addError(e);
                                }
                            } else {
                                // The result is skipped without reading any rows, so the max rows check must not use a count left from the previous fetch
                                rowsFetched = 0;
                            }
                        }
                    }
                }
                if (!hasResultSet) {
                    try {
                        updateCount = dbcStatement.getUpdateRowCount();
                        SQLQueryResult.ExecuteResult executeResult = curResult.addExecuteResult(false);
                        if (updateCount >= 0) {
                            executeResult.setUpdateCount(updateCount);
                            statistics.addRowsUpdated(updateCount);
                            updateCountReads++;
                        }
                    } catch (DBCException e) {
                        // In some cases we can't read update count
                        // This is bad, but we can live with it
                        // Just print a warning
                        log.warn("Can't obtain update count", e);
                    }
                }
                if (hasResultSet && fetchResultSets) {
                    resultSetNumber++;
                    fetchResultSetNumber = resultSetNumber;
                }
                if (!hasResultSet) {
                    if (updateCount <= 0 && updateCountReads >= MAX_UPDATE_COUNT_READS) {
                        // Exhausted all read attempts with no success
                        break;
                    }
                    if (updateCount < 0) {
                        // Nothing else to fetch
                        break;
                    }
                }

                DBPDataSourceInfo dataSourceInfo = session.getDataSource().getInfo();
                if (dataSourceInfo.supportsMultipleResults()) {
                    if (hasLimits() && rowsFetched >= rsMaxRows && dataSourceInfo.isMultipleResultsFailsOnMaxRows()) {
                        log.trace("Max rows exceeded. Additional resultsets extraction is disabled");
                        hasResultSet = false;
                    } else {
                        // An error of a later statement of the batch is the query's error; the results after it are still read
                        hasResultSet = SQLBatchErrors.nextResults(session, dbcStatement, curResult::addError);
                    }
                    updateCount = hasResultSet ? -1 : 0;
                } else {
                    break;
                }
            };
            // Still open: some drivers give the statement's actual plan only now (Altibase EXPLAIN PLAN = ON)
            handler.afterStatementExecuted(session, dbcStatement, sqlQuery);
        }
        finally {
            try {
                curResult.addWarnings(dbcStatement.getStatementWarnings());
            } catch (Throwable e) {
                log.warn("Can't read execution warnings", e);
            }
            //monitor.subTask("Close query");
            if (!keepStatementOpen()) {
                closeStatement();
            } else {
                if (dbcStatement instanceof AbstractStatement<?> as) {
                    as.runCloseDependants();
                }
            }
        }
    }

    private void showExecutionResult(DBCSession session) {
        if (handler.isShowExecutionResult(resultSetNumber, statistics)) { // Single statement with some stats
            SQLQuery query = new SQLQuery(session.getDataSource(), "", -1, -1);
            if (queries.size() == 1) {
                SQLScriptElement source = queries.getFirst();
                query.setText(source.getText(), source instanceof SQLQuery sqlQuery && sqlQuery.representsOneStatement());
            }
            query.setData(STATS_RESULTS); // It will set tab name to "Stats"
            DBDDataReceiver dataReceiver = handler.getStatisticsDataReceiver(query, resultSetNumber);
            if (dataReceiver != null) {
                try {
                    fetchExecutionResult(session, dataReceiver, query);
                } catch (DBException e) {
                    log.error("Error generating execution result stats", e);
                }
            }
        }
    }

    private void fetchExecutionResult(@NotNull DBCSession session, @NotNull DBDDataReceiver dataReceiver, @NotNull SQLQuery query) throws DBException {
        // Fetch fake result set
        try (LocalStatement statStatement = new LocalStatement(session, "statistics")) {
            try (StatResultSet fakeResultSet = new StatResultSet(session, statStatement)) {
                SQLQueryResult resultInfo = new SQLQueryResult(query);
                SQLQueryResult.ExecuteResult executeResult = resultInfo.addExecuteResult(true);

                if (statistics.getStatementsCount() > 1) {
                    // Multiple statements - show script statistics
                    fakeResultSet.addColumn("Queries", DBPDataKind.NUMERIC);
                    fakeResultSet.addColumn("Updated Rows", DBPDataKind.NUMERIC);
                    fakeResultSet.addColumn("Execute time", DBPDataKind.NUMERIC);
                    fakeResultSet.addColumn("Fetch time", DBPDataKind.NUMERIC);
                    fakeResultSet.addColumn("Total time", DBPDataKind.NUMERIC);
                    fakeResultSet.addColumn("Start time", DBPDataKind.DATETIME);
                    fakeResultSet.addColumn("Finish time", DBPDataKind.DATETIME);
                    fakeResultSet.addRow(
                        statistics.getStatementsCount(),
                        statistics.getRowsUpdated() < 0 ? 0 : statistics.getRowsUpdated(),
                        RuntimeUtils.formatExecutionTime(statistics.getExecuteTime()),
                        RuntimeUtils.formatExecutionTime(statistics.getFetchTime()),
                        RuntimeUtils.formatExecutionTime(statistics.getTotalTime()),
                        new SimpleDateFormat(DBConstants.DEFAULT_TIMESTAMP_FORMAT).format(new Date(statistics.getStartTime())),
                        new SimpleDateFormat(DBConstants.DEFAULT_TIMESTAMP_FORMAT).format(new Date())
                    );
                    executeResult.setResultSetName(handler.getStatisticsResultSetName());
                } else {
                    // Single statement - reorder fields to prioritize the important ones
                    // Important fields like "Updated Rows" and "Execute time" are now displayed before the query text for easier access.
                    long updateCount = statistics.getRowsUpdated();
                    fakeResultSet.addColumn("Updated Rows", DBPDataKind.NUMERIC);
                    fakeResultSet.addColumn("Execute time", DBPDataKind.NUMERIC);
                    fakeResultSet.addColumn("Start time", DBPDataKind.DATETIME);
                    fakeResultSet.addColumn("Finish time", DBPDataKind.DATETIME);
                    fakeResultSet.addColumn("Query", DBPDataKind.STRING);
                    fakeResultSet.addRow(
                        updateCount,
                        RuntimeUtils.formatExecutionTime(statistics.getExecuteTime()),
                        new Date(statistics.getStartTime()),
                        new Date(),
                        query.getText()
                    );
                    executeResult.setResultSetName(handler.getDefaultResultSetName());
                }
                fetchQueryData(session, fakeResultSet, resultInfo, executeResult, dataReceiver, false);
            }
        }
    }

    private boolean fetchQueryData(
        @NotNull DBCSession session,
        @Nullable DBCResultSet resultSet,
        @Nullable SQLQueryResult result,
        @NotNull SQLQueryResult.ExecuteResult executeResult,
        @NotNull DBDDataReceiver dataReceiver,
        boolean updateStatistics
    ) throws DBException {
        if (resultSet == null) {
            return false;
        }
        boolean keepCursor = keepStatementOpen();

        if (keepCursor) {
            curResultSets.add(resultSet);
        }
        DBRProgressMonitor monitor = session.getProgressMonitor();
        monitor.subTask("Fetch result set");
        DBFetchProgress fetchProgress = new DBFetchProgress(session.getProgressMonitor());

        DBDDataReceiver.startFetchWorkflow(dataReceiver, session, resultSet, rsOffset, rsMaxRows);

        try {
            String sourceName = null;//resultSet.getResultSetName();
            if (result != null) {
                final String queryTitle = result.getStatement().getQueryTitle();
                if (!CommonUtils.isEmpty(queryTitle)) {
                    sourceName = queryTitle;
                } else {
                    // Retrieve source entity
                    DBCResultSetMetaData rsMeta = resultSet.getMeta();
                    for (DBCAttributeMetaData attr : rsMeta.getAttributes()) {
                        String entityName = attr.getEntityName();
                        if (!CommonUtils.isEmpty(entityName)) {
                            if (sourceName == null) {
                                sourceName = entityName;
                            } else if (!sourceName.equals(entityName)) {
                                // Multiple source entities
                                sourceName += "(+)";
                                break;
                            }
                        }
                    }
                    // Fallback: extract table name from parsed SQL query AST.
                    // Some drivers (e.g. Oracle JDBC thin) do not return table names
                    // from ResultSetMetaData.getTableName(), so we use JSQLParser results instead.
                    if (CommonUtils.isEmpty(sourceName)) {
                        SQLQuery sqlQuery = result.getStatement();
                        DBCEntityMetaData entityMeta = sqlQuery.getEntityMetadata(false);
                        if (entityMeta != null) {
                            sourceName = entityMeta.getEntityName();
                        } else if (!sqlQuery.getAllSelectEntitiesNames().isEmpty()) {
                            // Query has JOINs - use first table name with (+) marker
                            sourceName = sqlQuery.getAllSelectEntitiesNames().getFirst();
                            if (sqlQuery.getAllSelectEntitiesNames().size() > 1) {
                                sourceName += "(+)";
                            }
                        }
                    }
                    if (CommonUtils.isEmpty(sourceName)) {
                        try {
                            sourceName = resultSet.getResultSetName();
                        } catch (Exception e) {
                            // This will happen quite often, do not log it
                        }
                    }
                }
                if (CommonUtils.isEmpty(sourceName)) {
                    sourceName = handler.getDefaultResultSetName();
                }
                executeResult.setResultSetName(sourceName);
            }
            long fetchStartTime = System.currentTimeMillis();

            // Fetch all rows
            rowsFetched = 0;
            while ((!hasLimits() || !fetchProgress.isMaxRowsFetched(rsMaxRows)) && !fetchProgress.isCanceled() && resultSet.nextRow()) {
                dataReceiver.fetchRow(session, resultSet);
                rowsFetched++;
                fetchProgress.monitorRowFetch();
            }
            if (updateStatistics) {
                statistics.addFetchTime(System.currentTimeMillis() - fetchStartTime);
            }
        }
        finally {
            if (!keepCursor) {
                try {
                    resultSet.close();
                } catch (Throwable e) {
                    log.error("Error while closing resultset", e);
                }
            }
        }

        if (result != null) {
            executeResult.setRowCount(fetchProgress.getRowCount());
        }
        if (updateStatistics) {
            statistics.setRowsFetched(fetchProgress.getRowCount());
        }
        monitor.subTask(fetchProgress.getRowCount() + " rows fetched");

        return true;
    }

    private boolean keepStatementOpen() {
        if (!getExecutionContext().getDataSource().getContainer().getDriver().isThreadSafeDriver()) {
            return false;
        }
        // Only in single query mode and if pref option set to true
        return queries.size() == 1 &&
            handler.isKeepStatementOpen();
    }

    private void closeStatement() {
        if (curStatement != null) {
            try {
                for (DBCResultSet resultSet : curResultSets) {
                    DBUtils.closeSafely(resultSet);
                }
            } finally {
                curResultSets.clear();

                DBUtils.closeSafely(curStatement);
                curStatement = null;
            }
        }
    }

    public void extractData(
        @NotNull DBCSession session,
        @NotNull SQLScriptElement query,
        int resultNumber,
        boolean fireEvents,
        boolean allowStatistics
    ) throws DBCException {
        // Reset query to original. Otherwise multiple filters will corrupt it
        query.reset();

        statistics = new DBCStatistics();
        resultSetNumber = resultNumber;
        //session.getProgressMonitor().beginTask(CommonUtils.truncateString(query.getText(), 512), 1);
        session.getProgressMonitor().subTask(GeneralUtils.truncateText(query.getText(), 512));

        boolean result = executeSingleQuery(session, query, fireEvents);

        if (listener != null) {
            listener.onEndSqlJob(session, getSqlJobResult());
        }

        if (!result && lastError != null) {
            if (lastError instanceof DBCException dbce) {
                throw dbce;
            } else {
                throw new DBCException(lastError, getExecutionContext());
            }
        } else if (allowStatistics && result && statistics.getStatementsCount() > 0) {
            showExecutionResult(session);
        }
    }

    public void setDataFilter(DBDDataFilter dataFilter)
    {
        this.dataFilter = dataFilter;
    }

    public DBCStatistics getStatistics()
    {
        return statistics;
    }

    public void setFetchResultSetNumber(int fetchResultSetNumber)
    {
        this.fetchResultSetNumber = fetchResultSetNumber;
    }

    public boolean isJobOpen() {
        return curStatement != null;
    }

    public void closeJob() {
        closeStatement();
    }

}
