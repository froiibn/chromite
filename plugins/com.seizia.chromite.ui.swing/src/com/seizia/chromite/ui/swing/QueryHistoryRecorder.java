/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.data.messages.DataMessages;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.qm.meta.QMMConnectionInfo;
import com.seizia.chromite.model.qm.meta.QMMStatementExecuteInfo;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.exec.SQLQueryExecuteJob;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.exec.SQLSessionStatementCheck;
import com.seizia.chromite.registry.task.TaskRunJob;
import com.seizia.chromite.runtime.qm.DefaultExecutionHandler;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/**
 * Records the changes made outside query windows in the query history, and for every recorded statement who ran it and how
 * its transaction ended. Only while the setting is on ({@link QueryHistory#isRecordingOutside}).
 *
 * 설계:
 * <ul>
 *     <li>쿼리 관리자의 처리기다. 결과 표 저장, 개체 변경, 작업, 관리 도구가 저마다 다른 코드로 문장을 보내지만 모두 세션을 거치므로, 기능마다 기록하는
 *     코드를 넣지 않고 여기 한 곳에서 받는다. 기록을 끈 세션(데이터 적재, 비밀번호를 바꾸는 창, 미리 보기)과 외부 도구는 오지 않는다.</li>
 *     <li>쿼리 창의 문장은 지금처럼 편집기가 기록한다({@code SqlEditorPanel}): 묶은 값, 행 수, 취소를 편집기만 안다. 편집기가 문장의 앞뒤에서 자기 작업
 *     스레드를 표시하고({@link #startWindowStatement}), 여기서는 그 문장의 트랜잭션만 따라간다. 두 번 기록하지 않는다.</li>
 *     <li>Chromite Agent의 호출은 감사 기록에 이미 있어 여기서 남기지 않는다({@link AIToolExecutor#isRunning}). 목록이 그 기록을 읽는다
 *     ({@link QueryHistoryAgent}).</li>
 *     <li>앱이 스스로 하는 일(메타데이터 읽기, 조회, 세션 설정, 실행 계획 표, 서버 출력 켜기)은 변경이 아니므로 뺀다.</li>
 *     <li>행 수는 문장을 닫을 때 알 수 있어 그때 기록한다. 저장하는 글은 비밀번호를 가리고 {@value #MAX_CHARACTERS}자에서 자른다: 표에 저장한 값이 그대로
 *     들어가므로 큰 값 하나가 파일을 채우지 않게 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 810, docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 */
final class QueryHistoryRecorder extends DefaultExecutionHandler {

    private static final Log log = Log.getLog(QueryHistoryRecorder.class);

    private static final int MAX_CHARACTERS = 64 * 1024;
    // Queries: the app's own ones are not judged by the functions they call
    private static final Set<String> QUERY_HEADS = Set.of("SELECT", "WITH", "VALUES", "TABLE", "SHOW", "DESCRIBE", "DESC", "EXPLAIN"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
    // What the app runs for itself: server output, the debugger, object definitions, the rows of an execution plan
    private static final Pattern APP_STATEMENT = Pattern.compile(
        "\\bDBMS_(OUTPUT|DEBUG|METADATA|SESSION|APPLICATION_INFO)\\b|^\\s*DELETE\\s+FROM\\s+\\S*PLAN_TABLE\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    // The window statement that runs on the thread
    private static final ThreadLocal<WindowStatement> windowStatement = new ThreadLocal<>();
    @Nullable
    private static QueryHistoryRecorder instance;

    /**
     * A statement of a query window while it runs.
     */
    static final class WindowStatement {
        // Null when it did not reach the server
        @Nullable
        private QueryHistoryTransactions.Item item;

        /**
         * Adds the window's entry, with its transaction.
         */
        void store(@NotNull QueryHistory.Entry entry) {
            if (item != null) {
                item.store(entry);
            } else {
                QueryHistory.add(entry);
            }
        }

        @NotNull
        String getId() {
            return item != null ? item.getId() : QueryHistory.newId();
        }
    }

    /**
     * A statement run outside query windows, until it is closed.
     */
    private static final class OutsideStatement {
        private final QueryHistoryTransactions.Item item;
        private final QueryHistory.Source source;
        private final String text;
        private final long time;
        private final long duration;
        @Nullable
        private final String catalog;
        @Nullable
        private final String schema;
        @Nullable
        private Throwable error;

        OutsideStatement(
            @NotNull QueryHistoryTransactions.Item item,
            @NotNull QueryHistory.Source source,
            @NotNull String text,
            @NotNull QMMStatementExecuteInfo execution,
            @Nullable Throwable error
        ) {
            this.item = item;
            this.source = source;
            this.text = text;
            this.time = execution.getOpenTime();
            this.duration = Math.max(0, execution.getCloseTime() - execution.getOpenTime());
            this.catalog = CommonUtils.nullIfEmpty(execution.getCatalog());
            this.schema = CommonUtils.nullIfEmpty(execution.getSchema());
            this.error = error;
        }
    }

    /**
     * Who works on this computer; read on the first record, as the name of the computer may take a moment.
     */
    private static final class ThisComputer {
        private static final String USER = CommonUtils.nullIfEmpty(System.getProperty("user.name")); //$NON-NLS-1$
        private static final String NAME = RuntimeUtils.getLocalHostOrLoopback().getHostName();
    }

    private final QueryHistoryTransactions transactions = new QueryHistoryTransactions();
    // By statement; weak, so that one that is never closed drops out
    private final Map<DBCStatement, OutsideStatement> outside = Collections.synchronizedMap(new WeakHashMap<>());

    private QueryHistoryRecorder() {
    }

    /**
     * Starts or stops recording as the setting says.
     */
    static synchronized void update() {
        boolean record = QueryHistory.isRecordingOutside();
        if (record == (instance != null)) {
            return;
        }
        if (record) {
            instance = new QueryHistoryRecorder();
            QMUtils.registerHandler(instance);
        } else {
            QMUtils.unregisterHandler(instance);
            instance = null;
        }
    }

    /**
     * A query window sends a statement on this thread now.
     */
    static void startWindowStatement() {
        windowStatement.set(new WindowStatement());
    }

    /**
     * The window's statement on this thread has ended.
     *
     * @return null when only the statement is recorded
     */
    @Nullable
    static WindowStatement endWindowStatement() {
        WindowStatement statement = windowStatement.get();
        windowStatement.remove();
        return isActive() ? statement : null;
    }

    private static synchronized boolean isActive() {
        return instance != null;
    }

    @Nullable
    static String getLogin(@NotNull DBPDataSourceContainer container) {
        return CommonUtils.nullIfEmpty(container.getActualConnectionConfiguration().getUserName());
    }

    @Nullable
    static String getOsUser() {
        return ThisComputer.USER;
    }

    @NotNull
    static String getComputer() {
        return ThisComputer.NAME;
    }

    @NotNull
    @Override
    public String getHandlerName() {
        return "Chromite query history"; //$NON-NLS-1$
    }

    @Override
    public void handleStatementExecuteEnd(@NotNull DBCStatement statement, long rows, @Nullable Throwable error) {
        // A statement that is executed again: the execution before has no more rows to tell
        store(statement, -1);
        DBCSession session = statement.getSession();
        DBCExecutionContext context = session.getExecutionContext();
        DBCExecutionPurpose purpose = session.getPurpose();
        if (purpose == DBCExecutionPurpose.META) {
            transactions.ranInternally(context);
            return;
        }
        QMMConnectionInfo connection = QMUtils.getCurrentConnection(context);
        QMMStatementExecuteInfo execution = connection == null ? null : connection.getExecution(statement);
        // The values of a prepared statement are in the query manager's text
        String text = execution == null ? statement.getQueryString() : execution.getQueryString();
        if (CommonUtils.isEmpty(text)) {
            return;
        }
        QueryHistoryTransactions.Item item = transactions.executed(context, statement, text, error, purpose != DBCExecutionPurpose.UTIL);
        WindowStatement window = windowStatement.get();
        if (window != null) {
            if (purpose.isUser()) {
                window.item = item;
            }
            return;
        }
        if (execution != null && !AIToolExecutor.isRunning() && isChange(context.getDataSource(), purpose, text)) {
            outside.put(statement, new OutsideStatement(item, getSource(session), text, execution, error));
        }
    }

    @Override
    public void handleStatementError(@NotNull DBCStatement statement, @NotNull Throwable error) {
        OutsideStatement executed = outside.get(statement);
        if (executed != null) {
            executed.error = error;
        }
    }

    @Override
    public void handleStatementClose(@NotNull DBCStatement statement, long rows) {
        transactions.closed(statement.getSession().getExecutionContext(), statement);
        store(statement, rows);
    }

    @Override
    public void handleSessionClose(@NotNull DBCSession session) {
        transactions.sessionClosed(session.getExecutionContext());
    }

    @Override
    public void handleTransactionCommit(@NotNull DBCExecutionContext context) {
        transactions.committed(context);
    }

    @Override
    public void handleTransactionRollback(@NotNull DBCExecutionContext context, @Nullable DBCSavepoint savepoint) {
        if (savepoint == null) {
            transactions.rolledBack(context);
        } else {
            transactions.rolledBackTo(context, savepoint);
        }
    }

    @Override
    public void handleTransactionSavepoint(@NotNull DBCSavepoint savepoint) {
        transactions.savepointSet(savepoint);
    }

    @Override
    public void handleTransactionAutocommit(@NotNull DBCExecutionContext context, boolean autoCommit) {
        transactions.modeSet(context, autoCommit);
    }

    @Override
    public void handleContextOpen(@NotNull DBCExecutionContext context, boolean transactional) {
        transactions.contextEnded(context);
    }

    @Override
    public void handleContextClose(@NotNull DBCExecutionContext context) {
        transactions.contextEnded(context);
    }

    private void store(@NotNull DBCStatement statement, long rows) {
        OutsideStatement executed = outside.remove(statement);
        if (executed == null) {
            return;
        }
        DBPDataSource dataSource = statement.getSession().getDataSource();
        DBPDataSourceContainer container = dataSource.getContainer();
        Throwable error = executed.error;
        String text = maskAndCut(executed.text);
        executed.item.store(new QueryHistory.Entry(
            executed.time,
            container.getId(),
            container.getName(),
            executed.catalog != null && executed.schema != null ? executed.catalog + "." + executed.schema //$NON-NLS-1$
                : executed.catalog != null ? executed.catalog : executed.schema,
            text,
            executed.duration,
            rows,
            error == null ? QueryHistory.Status.SUCCESS
                : DBExecUtils.isExecutionCanceled(dataSource, error) ? QueryHistory.Status.CANCELED : QueryHistory.Status.ERROR,
            error == null ? null : AISecretMask.maskError(ErrorText.describe(error), List.of(executed.text)),
            null,
            executed.catalog,
            executed.schema,
            executed.item.getId(),
            executed.source,
            getLogin(container),
            getOsUser(),
            getComputer(),
            null));
    }

    // The longer rest is cut before it is read for passwords, the end that this may have torn after it
    @NotNull
    private static String maskAndCut(@NotNull String text) {
        String masked = AISecretMask.maskStatements(GeneralUtils.truncateText(text, 2 * MAX_CHARACTERS));
        if (masked.length() <= MAX_CHARACTERS) {
            return masked;
        }
        return GeneralUtils.truncateText(masked, MAX_CHARACTERS) + NLS.bind(EditorMessages.editor_history_export_cut, text.length());
    }

    private static boolean isChange(@NotNull DBPDataSource dataSource, @NotNull DBCExecutionPurpose purpose, @NotNull String text) {
        if (QueryHistoryReads.isRead(text)) {
            return false;
        }
        try {
            SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
            SQLQuery query = new SQLQuery(dataSource, text);
            if (SQLSessionStatementCheck.isSessionOnly(dataSource, syntaxManager, query)) {
                return false;
            }
            if (purpose.isUser()) {
                return true;
            }
            return !APP_STATEMENT.matcher(text).find()
                && (!QUERY_HEADS.contains(QueryHistoryReads.getFirstWord(text)) || SQLReadOnlyCheck.isWriting(dataSource, syntaxManager, query));
        } catch (Throwable e) {
            log.debug("Can't tell whether a statement changes something: " + e.getClass().getName()); //$NON-NLS-1$
            return true;
        }
    }

    @NotNull
    private static QueryHistory.Source getSource(@NotNull DBCSession session) {
        Job job = Job.getJobManager().currentJob();
        if (job instanceof TaskRunJob || job instanceof SQLQueryExecuteJob) {
            // The engine without a window: a scheduled query
            return QueryHistory.Source.TASK;
        }
        if (session.getPurpose() == DBCExecutionPurpose.META_DDL) {
            return QueryHistory.Source.OBJECT_CHANGE;
        }
        return DataMessages.controls_resultset_viewer_job_update.equals(session.getTaskTitle())
            ? QueryHistory.Source.RESULTS_GRID : QueryHistory.Source.TOOL;
    }
}
