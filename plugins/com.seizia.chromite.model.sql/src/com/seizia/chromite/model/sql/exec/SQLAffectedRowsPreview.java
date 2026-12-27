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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBCTransactionProbe;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.BlockCanceler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Counts and reads the rows an UPDATE or DELETE will hit ({@link SQLAffectedRowsQuery}), in the session that will run it.
 *
 * 설계:
 * <ul>
 *     <li>같은 세션에서만 센다. 다른 연결은 커밋하지 않은 변경, 임시 테이블, 세션 설정을 보지 못해 다른 수를 준다.</li>
 *     <li>사용자의 트랜잭션은 끝내지 않는다. 세기 전에 서버에 물어({@link DBCTransactionProbe}) 열린 트랜잭션이 없으면 세고, 수동 커밋이면
 *     세느라 열린 트랜잭션을 바로 롤백한다. 사용자가 답을 고르는 동안 잠금이나 스냅숏을 쥐지 않기 위해서다.</li>
 *     <li>여러 창이 함께 쓰는 세션(인스턴스의 기본 세션: "단일 연결", 내장 데이터베이스)이 수동 커밋이거나 트랜잭션이 열려 있으면 세지 않는다. 묻고 나서
 *     롤백할 때까지 다른 창의 문장이 그 트랜잭션에 들어올 수 있고, 그 사이 세션을 혼자 쥐게 하는 잠금이 없다. 롤백이 그 문장까지 되돌린다.</li>
 *     <li>드라이버는 자동 커밋인데 서버에서 꺼져 있으면({@code SET IMPLICIT_TRANSACTIONS ON}, {@code SET autocommit = 0}) 세지 않는다. 읽기만 해도
 *     트랜잭션이 열리고, 앱은 그것을 모른다. Oracle의 SERIALIZABLE 세션은 자동 커밋에서도 읽기가 트랜잭션을 여므로 읽은 뒤 바로 끝낸다.</li>
 *     <li>열린 트랜잭션에서는 저장점을 두고 세며, 실패하거나 취소되면 그 저장점까지만 롤백한다(PostgreSQL은 실패한 문장이 트랜잭션을 중단시킨다).
 *     저장점을 둘 수 없으면 세지 않는다. 다음 데이터베이스는 저장점이 있어도 열린 트랜잭션에서 세지 않는다.
 *     <ul>
 *         <li>SQL Server: 변환 오류(245)가 {@code XACT_ABORT OFF}에서도 트랜잭션 전체를 롤백하고, {@code ON}이면 취소도 그렇다. 쥔 것이 없는
 *         트랜잭션({@link QMUtils#isNothingToLose})만 앱의 것으로 보고 센다.</li>
 *         <li>MySQL·MariaDB: REPEATABLE READ(기본값)의 SELECT는 트랜잭션이 시작한 때의 행을 읽고 UPDATE는 지금의 행을 바꿔 수가 다르다.
 *         지금 트랜잭션의 격리 수준은 권한 없이 확실히 읽을 수 없다.</li>
 *         <li>서버에 물을 수 없는 데이터베이스: 실패한 문장이 트랜잭션에 무엇을 하는지 모른다. 앱의 기록에 열린 것이 없을 때만 센다.</li>
 *     </ul></li>
 *     <li>보여 줄 행에서 큰 값은 서버가 뺀다({@link SQLRowsSelectList}). MySQL의 {@code character_set_results}가 모든 문자를 담지 못하면 틀린
 *     글자 대신 이유를 보인다({@link Receiver#rowsNotShown}). 수는 그대로다.</li>
 *     <li>T-SQL의 {@code SET ROWCOUNT n}은 UPDATE를 n행에서 멈추지만 {@code COUNT_BIG}은 그대로다. 세기 전에 읽어({@code DBCC USEROPTIONS})
 *     켜져 있거나 읽지 못하면 세지 않는다.</li>
 *     <li>사용자가 실행한 문장이 아니므로 세션의 기록을 끈다({@link DBCSession#enableLogging}): 실행 기록과 트랜잭션 로그에 남지 않고, 스마트
 *     커밋도 움직이지 않는다. 앱의 롤백은 트랜잭션 표시에 그대로 반영된다({@link QMUtils#handleUnloggedTransactionEnd}).</li>
 *     <li>{@link #run}은 부른 스레드에서 세고, 세션이 다시 빈 뒤에만 돌아온다. {@link #cancel}은 다른 스레드에서 부르고 기다리지 않는다.
 *     드라이버는 문장이 서버에 간 뒤의 취소만 받으므로 {@link #run}이 끝날 때까지 되풀이해 보낸다. 사용자의 작업을 멈추지 않도록 진행
 *     모니터는 취소하지 않는다.</li>
 *     <li>취소는 문장이 아니라 세션이 그때 실행하는 것을 멈춘다(MySQL·MariaDB {@code KILL QUERY}는 두 번째 연결로 간다). 그래서 문장이 끝나면
 *     ({@link #endCancel}) 새 취소를 보내지 않고, 보내는 중인 취소가 돌아올 때까지 문장을 닫지도, 롤백하지도, 돌아오지도 않는다. 늦은 취소가
 *     사용자의 문장을 멈추지 못한다. 보낸 지 {@value #CANCEL_TIMEOUT_MS}ms가 지나도 돌아오지 않으면(끊긴 네트워크) 뒷정리만 해 보고
 *     {@link Status#SESSION_NOT_FREE}로 끝나며, 부른 쪽은 사용자의 문장을 보내지 않는다.</li>
 *     <li>조인한 문장은 세기 전에 같은 세션에서 바뀔 테이블을 찾는다({@link SQLAffectedRowsQuery#bind}). 확실하지 않으면 세지 않는다.</li>
 *     <li>MySQL·MariaDB의 {@code SET TRANSACTION}은 다음 트랜잭션에만 듣고, 세는 SELECT가 그 트랜잭션이 된다. 그런 설정이 기다릴 수 있으면
 *     ({@link SQLNextTransactionSettings}) 세지 않는다. Oracle과 수동 커밋 PostgreSQL에서는 설정이 트랜잭션을 열므로 저장점으로 지켜진다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성: UPDATE·DELETE를 실행하기 전에 바뀔 행 보기 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-26 되돌리기 스크립트의 판단과 저장({@link #save})을 추가: 세기와 똑같은 트랜잭션, 저장점, 취소 규칙 안에서 읽는다
 *   (docs/chromite/undo-script.md)
 * - 2026-12-26 함께 쓰는 세션의 트랜잭션과 서버에서 자동 커밋을 끈 세션에서는 세지 않음: 다른 창의 변경을 롤백하거나 빈 트랜잭션을 남겼다.
 *   행의 큰 값은 읽지 않고, 결과 문자 집합이 글자를 잃으면 행을 보이지 않음 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-27 조인한 UPDATE·DELETE의 대상 테이블을 세기 전에 찾음 (작업 765, docs/chromite/undo-script.md "조인")
 * - 2026-12-27 읽는 동안 사용자가 같은 세션에서 문장을 실행했으면 읽기 트랜잭션을 롤백하지 않음 (작업 782,
 *   docs/chromite/transactions.md "묻고 롤백하기를 한 동작으로")
 * - 2026-12-27 결과 표의 저장도 같은 규칙으로 읽음({@link #read}) (작업 766, docs/chromite/undo-script.md "결과 표의 저장")
 * - 2026-12-27 저장점을 둔 동안 연결을 쥠. 실패하거나 취소된 세기를 되돌리면 그 사이 같은 세션에서 실행된 사용자의 문장도 말없이
 *   되돌아갔다 (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 * - 2026-12-27 앱의 기록에 문장이 없는 세션(Chromite Agent)에서도 셈: 기록 대신 부른 쪽이 아는 트랜잭션과 설정을 받는다. 세션을 묻는 동안 쥐지
 *   않는 쪽도 쓰도록 읽을 때마다 세션을 받는 {@link Source} (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 외래 키로 함께 지워지거나 바뀌는 행도 읽음. 저장하지 못하는 테이블을 사용자에게 알리지 않았으면 저장하지 않는다
 *   ({@link Status#TABLES_NOT_SAVED}) (작업 768, docs/chromite/undo-script.md "함께 지워지는 행")
 */
public final class SQLAffectedRowsPreview {

    private static final Log log = Log.getLog(SQLAffectedRowsPreview.class);

    /**
     * Rows read at most.
     */
    public static final int MAX_ROWS = 10;

    // Rows that a driver fetches at a time for a script
    private static final int SAVE_FETCH_SIZE = 200;

    private static final int CANCEL_INTERVAL_MS = 200;
    // From the start of a cancel. Longer than the PostgreSQL driver's own limit for sending one (10 s)
    private static final int CANCEL_TIMEOUT_MS = 25_000;

    /**
     * How the preview ended.
     */
    public enum Status {
        /** Counted; the rows were read when there are some. */
        DONE,
        /** The rows can't be told with certainty from the statement, from the table it changes, or because of a session setting. */
        NOT_COUNTABLE,
        /** Not counted in this open transaction. */
        OPEN_TRANSACTION,
        /** Not counted: the count could use up settings that the user made for the next transaction. */
        NEXT_TRANSACTION,
        /** Not counted: other windows use the session, and their statements could be in the transaction that the count ends. */
        SHARED_TRANSACTION,
        /** Not counted: auto-commit is off on the server only, so the count would leave a transaction open. */
        SERVER_AUTO_COMMIT_OFF,
        /**
         * {@link #save} found tables whose rows the script does not bring back and which the user was not told of
         * ({@link SaveResult#unsavedTables}). Nothing was written.
         */
        TABLES_NOT_SAVED,
        /** The server or the driver failed ({@link Result#error}). */
        FAILED,
        /** {@link #cancel} or the monitor ended it. */
        CANCELED,
        /**
         * A cancel did not return ({@link Result#error}) and may still reach the session: the user's statement must not be
         * sent now.
         */
        SESSION_NOT_FREE
    }

    public record Result(@NotNull Status status, @Nullable Throwable error) {
    }

    /**
     * Takes what was read, in the thread of {@link #run}.
     */
    public interface Receiver {
        void rowsCounted(long count);

        /**
         * Reads the open result set ({@link #MAX_ROWS} rows at most) and leaves closing it to the caller.
         *
         * @param sizedColumns the columns whose large values the server left out, see {@link SQLRowsSelectList#sizedColumns}
         */
        void readRows(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull List<Integer> sizedColumns) throws DBException;

        /**
         * Called instead of {@link #readRows} when the values would not be shown as they are.
         */
        default void rowsNotShown(@NotNull String reason) {
        }

        /**
         * The rows of a DELETE do not go alone; called before {@link #undoChecked}.
         */
        default void childRowsFound(@NotNull SQLUndoScript.ChildRows childRows) {
        }

        /**
         * Whether an undo script can be made for the rows; called after the rows, and only when it was asked for.
         *
         * @param refusal the reason why not, null when it can
         */
        default void undoChecked(@Nullable String refusal) {
        }
    }

    /**
     * Gives the session that will run the statement, each time it is read.
     */
    public interface Source {
        /**
         * Takes the session until {@link #release}; called again only after that. When it fails nothing is taken.
         *
         * @param monitor canceled when the user has answered
         */
        @NotNull
        SQLAffectedRowsPreview open(@NotNull DBRProgressMonitor monitor) throws DBException;

        /**
         * The statement does not follow at once. Also called when nothing is taken.
         */
        default void release() {
        }
    }

    private interface Action {
        @NotNull
        Status run(@NotNull DBCSession session, @NotNull SQLAffectedRowsQuery rowsQuery) throws DBException;
    }

    private interface StartAction {
        @NotNull
        Result run() throws DBException;
    }

    private interface SessionAction {
        @NotNull
        Result run(@NotNull DBCSession session) throws DBException;
    }

    /**
     * Reads for changes that are no statement of the user ({@link #read}).
     */
    interface ReadAction {
        void run(@NotNull DBCSession session, @NotNull SQLUndoTable.Reader reader) throws DBException;
    }

    private final DBCExecutionContext context;
    // Null for read()
    @Nullable
    private final SQLQuery query;
    // What the app's record of the session's statements does not tell
    private final boolean unrecordedTransaction;
    private final boolean unrecordedSettings;
    // Guards the fields below
    private final Object lock = new Object();
    @Nullable
    private DBCStatement statement;
    @Nullable
    private DBRProgressMonitor monitor;
    private boolean canceled;
    private boolean canceling;
    private boolean finished;
    // The driver's cancel is being sent
    private boolean cancelInFlight;
    // When it was started, System.nanoTime()
    private long cancelStart;
    private boolean cancelLost;
    // Session settings that change what a SELECT gives, read before the rows by the thread that reads them
    private long maxTextSize = Long.MAX_VALUE;
    @Nullable
    private String resultCharset;

    /**
     * @param context the session that will run the statement
     * @param query   one statement as it will be sent, its parameters filled in
     */
    public SQLAffectedRowsPreview(@NotNull DBCExecutionContext context, @NotNull SQLQuery query) {
        this(context, query, false, false);
    }

    /**
     * For a session that also runs statements the app's record does not have.
     *
     * @param unrecordedTransaction such statements are in a transaction that is open
     * @param unrecordedSettings    such statements may have left settings for the next transaction
     *                              ({@link #isSettingsPending})
     */
    public SQLAffectedRowsPreview(
        @NotNull DBCExecutionContext context,
        @NotNull SQLQuery query,
        boolean unrecordedTransaction,
        boolean unrecordedSettings
    ) {
        this.context = context;
        this.query = query;
        this.unrecordedTransaction = unrecordedTransaction;
        this.unrecordedSettings = unrecordedSettings;
    }

    private SQLAffectedRowsPreview(@NotNull DBCExecutionContext context) {
        this.context = context;
        this.query = null;
        this.unrecordedTransaction = false;
        this.unrecordedSettings = false;
    }

    /**
     * Whether settings for the next transaction may wait in a session after a statement of the user, by the rule for the
     * statements that the app records.
     *
     * @param pending whether they might before the statement
     */
    public static boolean isSettingsPending(@NotNull DBPDataSource dataSource, @NotNull String text, boolean failed, boolean pending) {
        Boolean after = SQLNextTransactionSettings.afterStatement(
            dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource), text, failed, true);
        return after == null ? pending : after;
    }

    /**
     * Reads in the session by the rules of {@link #run}, for changes that the app sends itself (a save of the result grid).
     *
     * @return {@link Status#FAILED} with the error of the action when it threw one
     */
    @NotNull
    static Result read(@NotNull DBCExecutionContext context, @NotNull DBRProgressMonitor monitor, @NotNull ReadAction action) {
        SQLAffectedRowsPreview preview = new SQLAffectedRowsPreview(context);
        return preview.start(monitor, () -> preview.runInSession(monitor, session -> {
            action.run(session, preview.getReader(session));
            return new Result(Status.DONE, null);
        }));
    }

    /**
     * Counts and reads the rows. Returns when the session is free again and its transaction is as it was before. One call of
     * this or {@link #save} for one object, never in the UI thread.
     *
     * @param checkUndo also find out whether an undo script can be made ({@link Receiver#undoChecked}); the reason why not may
     *                  also be why the rows of a join can't be counted
     */
    @NotNull
    public Result run(@NotNull DBRProgressMonitor monitor, @NotNull Receiver receiver, boolean checkUndo) {
        boolean[] undoFailed = {false};
        Result result = run(monitor, (session, rowsQuery) -> {
            long count = readCount(session, rowsQuery);
            if (count < 0) {
                return Status.NOT_COUNTABLE;
            }
            receiver.rowsCounted(count);
            if (count > 0) {
                readRows(session, rowsQuery, receiver);
            }
            if (checkUndo) {
                try {
                    receiver.undoChecked(getUndoRefusal(session, rowsQuery, count, receiver));
                } catch (DBException e) {
                    if (!isCanceled(monitor)) {
                        undoFailed[0] = true;
                        receiver.undoChecked(e.getMessage());
                    }
                    // The savepoint is rolled back like after any other failure
                    throw e;
                }
            }
            return Status.DONE;
        });
        if (result.status() == Status.NOT_COUNTABLE && result.error() instanceof SQLUndoRefusedException refusal) {
            if (checkUndo) {
                receiver.undoChecked(refusal.getMessage());
            }
            return new Result(Status.NOT_COUNTABLE, null);
        }
        return undoFailed[0] && result.status() == Status.FAILED ? new Result(Status.DONE, null) : result;
    }

    /**
     * Writes the undo script ({@link SQLUndoScript}) for all rows, by the same rules as {@link #run}. The user's statement
     * may be sent only after {@link Status#DONE}.
     *
     * @param knownUnsaved the tables that the user was told the script does not bring back
     *                     ({@link SQLUndoScript.ChildRows#unsaved})
     * @return the error is a {@link SQLUndoRefusedException} when the app refused a script
     */
    @NotNull
    public SaveResult save(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLUndoScript.Output output,
        @NotNull Collection<String> knownUnsaved
    ) {
        long[] rows = {0};
        long[] cascadedRows = {0};
        boolean[] failureMayChange = {false};
        List<String> unsavedTables = new ArrayList<>();
        Result result = run(monitor, (session, rowsQuery) -> {
            long count = readCount(session, rowsQuery);
            if (count < 0) {
                return Status.NOT_COUNTABLE;
            }
            if (count > 0) {
                SQLUndoScript.checkCount(count);
                SQLUndoTable.Reader reader = getReader(session);
                SQLUndoScript script = SQLUndoScript.create(context.getDataSource(), reader, rowsQuery, query.getText());
                double size = script.checkSize(reader);
                if (script.hasChildRows()) {
                    script.readAll(reader, (text, rowReader) -> execute(session, text, 0, SAVE_FETCH_SIZE, rowReader), count, size);
                    checkCanceled(monitor);
                    unsavedTables.addAll(script.getChildRows().unsaved());
                    if (!knownUnsaved.containsAll(unsavedTables)) {
                        return Status.TABLES_NOT_SAVED;
                    }
                }
                script.checkReferrers(reader);
                if (script.hasChildRows()) {
                    script.writeAll(output);
                    cascadedRows[0] = script.countCascadedRows();
                } else {
                    execute(session, script.getRowsText(), 0, SAVE_FETCH_SIZE, resultSet -> script.write(resultSet, count, output));
                }
                script.checkValues(reader);
                failureMayChange[0] = script.isFailureMayChange();
            }
            rows[0] = count;
            return Status.DONE;
        });
        return new SaveResult(result.status(), result.error(), rows[0], cascadedRows[0], unsavedTables, failureMayChange[0]);
    }

    /**
     * How {@link #save} ended.
     *
     * @param rows             the rows of the statement that were saved; no file was opened when there are none
     * @param cascadedRows     those of them that the database may leave out of its number, because other ones delete them too
     * @param unsavedTables    tables whose rows the script does not bring back
     * @param failureMayChange the statement may have changed rows also when it ends with an error
     */
    public record SaveResult(
        @NotNull Status status,
        @Nullable Throwable error,
        long rows,
        long cascadedRows,
        @NotNull List<String> unsavedTables,
        boolean failureMayChange
    ) {
        /**
         * Nothing was read.
         */
        public SaveResult(@NotNull Status status, @Nullable Throwable error) {
            this(status, error, 0, 0, List.of(), false);
        }
    }

    // The rows of a child table that can't be read are left out, which must not hide a cancel
    private void checkCanceled(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (isCanceled(monitor)) {
            throw new DBCException("Canceled");
        }
    }

    @Nullable
    private String getUndoRefusal(
        @NotNull DBCSession session,
        @NotNull SQLAffectedRowsQuery rowsQuery,
        long count,
        @NotNull Receiver receiver
    ) throws DBException {
        try {
            SQLUndoScript.checkCount(count);
            SQLUndoTable.Reader reader = getReader(session);
            SQLUndoScript script = SQLUndoScript.create(context.getDataSource(), reader, rowsQuery, query.getText());
            if (count > 0 && script.hasChildRows()) {
                script.findChildRows(reader, (text, rowReader) -> execute(session, text, 0, SAVE_FETCH_SIZE, rowReader), count);
                checkCanceled(session.getProgressMonitor());
                receiver.childRowsFound(script.getChildRows());
            }
            return null;
        } catch (SQLUndoRefusedException e) {
            return e.getMessage();
        }
    }

    // The rows of a query as texts
    @NotNull
    private SQLUndoTable.Reader getReader(@NotNull DBCSession session) {
        return (text, parameters) -> {
            List<String[]> rows = new ArrayList<>();
            execute(session, text, parameters, 0, SAVE_FETCH_SIZE, resultSet -> {
                int columns = resultSet.getMeta().getAttributes().size();
                while (resultSet.nextRow()) {
                    String[] row = new String[columns];
                    for (int i = 0; i < columns; i++) {
                        Object value = resultSet.getAttributeValue(i);
                        row[i] = value == null ? null : value.toString();
                    }
                    rows.add(row);
                }
            });
            return rows;
        };
    }

    @NotNull
    private Result run(@NotNull DBRProgressMonitor monitor, @NotNull Action action) {
        return start(monitor, () -> {
            SQLAffectedRowsQuery rowsQuery = SQLAffectedRowsQuery.create(context.getDataSource(), query);
            if (rowsQuery == null) {
                return new Result(Status.NOT_COUNTABLE, null);
            }
            return runInSession(monitor, session -> {
                SQLAffectedRowsQuery boundQuery;
                try {
                    boundQuery = rowsQuery.bind(context.getDataSource().getSQLDialect(), getReader(session));
                } catch (SQLUndoRefusedException e) {
                    return new Result(Status.NOT_COUNTABLE, e);
                }
                return new Result(boundQuery == null ? Status.NOT_COUNTABLE : action.run(session, boundQuery), null);
            });
        });
    }

    @NotNull
    private Result start(@NotNull DBRProgressMonitor monitor, @NotNull StartAction action) {
        synchronized (lock) {
            this.monitor = monitor;
        }
        try {
            Result result = action.run();
            return isCancelLost() ? new Result(Status.SESSION_NOT_FREE, null) : result;
        } catch (Throwable e) {
            if (isCancelLost()) {
                log.warn("The rows a statement will change: the cancel did not return in " + CANCEL_TIMEOUT_MS + " ms");
                return new Result(Status.SESSION_NOT_FREE, e);
            }
            if (isCanceled(monitor)) {
                return new Result(Status.CANCELED, null);
            }
            // Without its message, which may hold a value
            log.debug("Can't read the rows a statement will change: " + e.getClass().getName());
            return new Result(Status.FAILED, e);
        } finally {
            synchronized (lock) {
                finished = true;
                lock.notifyAll();
            }
        }
    }

    @NotNull
    private Result runInSession(@NotNull DBRProgressMonitor monitor, @NotNull SessionAction action) throws DBException {
        SQLDialect dialect = context.getDataSource().getSQLDialect();
        boolean transactSql = SQLReadOnlyCheck.isTransactSql(dialect);
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        boolean manualCommit = txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit();
        boolean mysql = dialect.getExecutableCommentPrefixes().length > 0;
        // Before the questions: a statement the user starts while they are asked must count as run meanwhile
        long otherWork = manualCommit ? txnManager.getOtherWork(null) : 0;
        // Null when the database can't be asked: the app's record of the statements run decides
        DBCServerTransaction transaction = context instanceof DBCTransactionProbe probe ? probe.probeTransaction() : null;
        boolean noTransaction = transaction == null
            ? !unrecordedTransaction && QMUtils.getTransactionState(context).getStatus() == QMTransactionState.Status.NONE
            : transaction.kind() == DBCServerTransaction.Kind.NONE
                || transactSql && manualCommit && !unrecordedTransaction && QMUtils.isNothingToLose(context);
        if ((manualCommit || !noTransaction) && isSharedSession(monitor)) {
            return new Result(Status.SHARED_TRANSACTION, null);
        }
        if (!noTransaction && (transactSql || mysql || transaction == null
            || transaction.kind() == DBCServerTransaction.Kind.FAILED || transaction.holds().contains(DBCServerTransaction.Hold.ABORTED))) {
            return new Result(Status.OPEN_TRANSACTION, null);
        }
        // MySQL and MariaDB, and the databases that can't be asked whether a setting has begun a transaction. For the others
        // it is a session setting (T-SQL) or has begun the transaction that the savepoint below keeps (Oracle, PostgreSQL)
        if (!transactSql && (mysql || transaction == null)
            && (unrecordedSettings || SQLNextTransactionSettings.mayBePending(context))) {
            return new Result(Status.NEXT_TRANSACTION, null);
        }
        // In the user's transaction the savepoint's rollback would undo a statement that another session ran since: it waits
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Read the rows a statement will change");
             DBCTransactionManager.ConnectionHold hold = noTransaction || txnManager == null ? null : txnManager.holdConnection(session)) {
            session.enableLogging(false);
            DBCSavepoint savepoint = null;
            if (!noTransaction) {
                savepoint = setSavepoint(monitor, txnManager);
                if (savepoint == null) {
                    return new Result(Status.OPEN_TRANSACTION, null);
                }
            }
            boolean failed = true;
            try {
                Status status = transactSql ? checkTransactSqlSession(session, manualCommit)
                    : mysql ? checkMySQLSession(session, manualCommit) : Status.DONE;
                Result result = status == Status.DONE ? action.run(session)
                    : new Result(isCanceled(monitor) ? Status.CANCELED : status, null);
                failed = false;
                return result;
            } finally {
                if (savepoint != null) {
                    endSavepoint(session, txnManager, savepoint, failed);
                } else if (manualCommit) {
                    // The transaction that the reads began holds nothing of the user's, unless they ran a statement meanwhile
                    try {
                        txnManager.rollbackOwn(session, otherWork);
                    } catch (Throwable e) {
                        log.debug("Can't end the transaction of the preview", e);
                    }
                } else if (!transactSql && !mysql && context instanceof DBCTransactionProbe probe) {
                    // Oracle: in a SERIALIZABLE session the reads began a transaction also in auto-commit, and later reads
                    // would see the rows of now. The driver commits after the call that asks, which ends it
                    probe.probeTransaction();
                }
            }
        }
    }

    /**
     * Whether other windows may run statements in the session: a window's own session is never the default one of the instance.
     */
    private boolean isSharedSession(@NotNull DBRProgressMonitor monitor) {
        return context.getOwnerInstance().getDefaultContext(monitor, false) == context;
    }

    private void readRows(@NotNull DBCSession session, @NotNull SQLAffectedRowsQuery rowsQuery, @NotNull Receiver receiver)
        throws DBException {
        if (resultCharset != null && !resultCharset.equalsIgnoreCase(SQLUndoTableMySQL.RESULT_CHARSET)) {
            receiver.rowsNotShown(NLS.bind(ModelSQLMessages.model_sql_affected_rows_session,
                SQLUndoTableMySQL.RESULT_CHARSET_VARIABLE + " = " + resultCharset)); //$NON-NLS-1$
            return;
        }
        SQLDialect dialect = context.getDataSource().getSQLDialect();
        SQLRowsSelectList[] list = {SQLRowsSelectList.ALL};
        if (SQLRowsSelectList.isSupported(dialect)) {
            execute(session, rowsQuery.getColumnsText(), 0, MAX_ROWS,
                resultSet -> list[0] = SQLRowsSelectList.create(dialect, resultSet.getMeta().getAttributes(), maxTextSize));
        }
        execute(session, rowsQuery.getRowsText(MAX_ROWS, list[0].text()), rowsQuery.isLimitInText() ? 0 : MAX_ROWS, MAX_ROWS,
            resultSet -> receiver.readRows(session, resultSet, list[0].sizedColumns()));
    }

    // -1 when the server gives no number
    private long readCount(@NotNull DBCSession session, @NotNull SQLAffectedRowsQuery rowsQuery) throws DBException {
        long[] count = {-1};
        execute(session, rowsQuery.getCountText(), 0, MAX_ROWS, resultSet -> {
            if (resultSet.nextRow() && resultSet.getAttributeValue(0) instanceof Number number) {
                count[0] = number.longValue();
            }
        });
        return count[0];
    }

    /**
     * T-SQL: {@code SET ROWCOUNT} stops an UPDATE or DELETE after that many rows and does not change a count. In manual commit
     * the driver itself turns {@code IMPLICIT_TRANSACTIONS} on. DBCC begins no transaction.
     *
     * @return {@link Status#DONE} when the rows can be counted
     */
    @NotNull
    private Status checkTransactSqlSession(@NotNull DBCSession session, boolean manualCommit) {
        Map<String, String> options = new HashMap<>();
        try {
            execute(session, "DBCC USEROPTIONS WITH NO_INFOMSGS", 0, MAX_ROWS, resultSet -> { //$NON-NLS-1$
                while (resultSet.nextRow()) {
                    options.put(String.valueOf(resultSet.getAttributeValue(0)).toLowerCase(Locale.ENGLISH),
                        String.valueOf(resultSet.getAttributeValue(1)).trim());
                }
            });
        } catch (DBException e) {
            log.debug("Can't read the session's SET options: " + e.getMessage());
            return Status.NOT_COUNTABLE;
        }
        if (options.isEmpty() || !"0".equals(options.getOrDefault("rowcount", "0"))) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return Status.NOT_COUNTABLE;
        }
        if (!manualCommit && options.containsKey("implicit_transactions")) { //$NON-NLS-1$
            return Status.SERVER_AUTO_COMMIT_OFF;
        }
        long textSize = CommonUtils.toLong(options.get("textsize")); //$NON-NLS-1$
        maxTextSize = textSize > 0 ? textSize : Long.MAX_VALUE;
        return Status.DONE;
    }

    /**
     * MySQL and MariaDB: a SELECT of variables begins no transaction.
     *
     * @return {@link Status#DONE} when the rows can be counted
     */
    @NotNull
    private Status checkMySQLSession(@NotNull DBCSession session, boolean manualCommit) {
        boolean[] autoCommit = {false};
        try {
            execute(session, "SELECT IF(@@autocommit, 'ON', 'OFF'), @@" + SQLUndoTableMySQL.RESULT_CHARSET_VARIABLE, 0, MAX_ROWS, resultSet -> { //$NON-NLS-1$
                if (resultSet.nextRow()) {
                    autoCommit[0] = "ON".equals(String.valueOf(resultSet.getAttributeValue(0))); //$NON-NLS-1$
                    Object charset = resultSet.getAttributeValue(1);
                    // NULL: every value in the character set of its column
                    resultCharset = charset == null || charset.toString().isEmpty() ? null : charset.toString();
                }
            });
        } catch (DBException e) {
            log.debug("Can't read the session's variables: " + e.getMessage());
            return Status.NOT_COUNTABLE;
        }
        return manualCommit || autoCommit[0] ? Status.DONE : Status.SERVER_AUTO_COMMIT_OFF;
    }

    interface ResultReader {
        void read(@NotNull DBCResultSet resultSet) throws DBException;
    }

    /**
     * Runs one SELECT as {@link #cancel} can stop it.
     *
     * @param limit     rows to read at most, 0 when the text limits them
     * @param fetchSize rows that the driver fetches at a time
     */
    private void execute(
        @NotNull DBCSession session,
        @NotNull String text,
        int limit,
        int fetchSize,
        @NotNull ResultReader reader
    ) throws DBException {
        execute(session, text, List.of(), limit, fetchSize, reader);
    }

    private void execute(
        @NotNull DBCSession session,
        @NotNull String text,
        @NotNull List<String> parameters,
        int limit,
        int fetchSize,
        @NotNull ResultReader reader
    ) throws DBException {
        // As plain text: the server reads the statement as it reads the user's one
        DBCStatementType type = parameters.isEmpty() ? DBCStatementType.SCRIPT : DBCStatementType.QUERY;
        try (DBCStatement selectStatement = session.prepareStatement(type, text, false, false, false)) {
            for (int i = 0; i < parameters.size(); i++) {
                SQLUndoTable.bind(selectStatement, i, parameters.get(i));
            }
            if (limit > 0) {
                selectStatement.setLimit(0, limit);
            }
            selectStatement.setResultsFetchSize(fetchSize);
            synchronized (lock) {
                if (canceled || session.getProgressMonitor().isCanceled()) {
                    throw new DBCException("Canceled");
                }
                statement = selectStatement;
            }
            try {
                if (selectStatement.executeStatement()) {
                    try (DBCResultSet resultSet = selectStatement.openResultSet()) {
                        if (resultSet != null) {
                            reader.read(resultSet);
                        }
                    }
                }
            } finally {
                endCancel();
            }
            if (isCanceled(session.getProgressMonitor())) {
                throw new DBCException("Canceled");
            }
        }
    }

    /**
     * The statement has ended: no cancel starts any more, and one being sent is waited for before anything else runs in the
     * session. Drivers send it over a second connection or beside the statement, and it stops what the session runs when it
     * arrives.
     */
    private void endCancel() throws DBCException {
        boolean interrupted = false;
        try {
            synchronized (lock) {
                statement = null;
                while (cancelInFlight) {
                    // From the start of the cancel: reading the result has waited at the context's cancel gate already
                    long left = CANCEL_TIMEOUT_MS - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - cancelStart);
                    if (left <= 0) {
                        cancelLost = true;
                        throw new DBCException("The database did not answer the cancel of the row count");
                    }
                    try {
                        lock.wait(left);
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private boolean isCancelLost() {
        synchronized (lock) {
            return cancelLost;
        }
    }

    @Nullable
    private static DBCSavepoint setSavepoint(@NotNull DBRProgressMonitor monitor, @Nullable DBCTransactionManager txnManager) {
        if (txnManager == null) {
            return null;
        }
        try {
            // Tried, not asked: supportsSavepoints() of JDBC data sources is always false
            return txnManager.setSavepoint(monitor, null);
        } catch (Throwable e) {
            log.debug("Can't set a savepoint before the preview: " + e.getMessage());
            return null;
        }
    }

    private static void endSavepoint(
        @NotNull DBCSession session,
        @NotNull DBCTransactionManager txnManager,
        @NotNull DBCSavepoint savepoint,
        boolean failed
    ) {
        if (failed) {
            try {
                txnManager.rollback(session, savepoint);
            } catch (Throwable e) {
                log.warn("Can't roll back the preview to its savepoint", e);
            }
        }
        try {
            txnManager.releaseSavepoint(session.getProgressMonitor(), savepoint);
        } catch (Throwable e) {
            // Oracle has no release: the savepoint stays until the transaction ends
            log.debug("Can't release the savepoint of the preview: " + e.getMessage());
        }
    }

    private boolean isCanceled(@NotNull DBRProgressMonitor monitor) {
        synchronized (lock) {
            return canceled || monitor.isCanceled();
        }
    }

    /**
     * Stops the preview; {@link #run} returns when it has stopped. Can be called from any thread, returns at once.
     */
    public void cancel() {
        synchronized (lock) {
            canceled = true;
            if (finished || canceling) {
                return;
            }
            canceling = true;
        }
        AbstractJob job = new AbstractJob("Cancel reading the rows a statement will change") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor cancelMonitor) {
                cancelUntilFinished();
                return org.eclipse.core.runtime.Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setUser(false);
        job.schedule();
    }

    private void cancelUntilFinished() {
        while (true) {
            DBCStatement running;
            DBRProgressMonitor runMonitor;
            synchronized (lock) {
                if (finished) {
                    return;
                }
                running = statement;
                runMonitor = monitor;
                cancelInFlight = running != null && runMonitor != null;
                cancelStart = System.nanoTime();
            }
            if (running != null && runMonitor != null) {
                try {
                    BlockCanceler.cancelBlock(runMonitor, running);
                } catch (Throwable e) {
                    log.debug("Can't cancel the preview: " + e.getMessage());
                }
            }
            synchronized (lock) {
                cancelInFlight = false;
                lock.notifyAll();
                if (finished) {
                    return;
                }
                try {
                    lock.wait(CANCEL_INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
