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

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.qm.meta.QMMConnectionInfo;
import com.seizia.chromite.model.qm.meta.QMMTransactionInfo;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.exec.SQLTransactionEnds;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How the transaction of each recorded statement of one session ended, for the query history.
 *
 * 설계: 작업 기록은 다른 사람에게 건네는 것이라 틀린 답보다 "Not known"이 낫다. 커밋이나 롤백이 성공한 것을 Chromite가 본 문장만 Committed·Rolled back이고,
 * 그 사이에 다른 것이 트랜잭션을 끝냈을 수 있으면 Not known이다. DB에 묻지 않는다: 쿼리 관리자가 이미 받은 답({@link QMUtils#getTransactionState})만 읽는다.
 * <ul>
 *     <li>수동 커밋의 문장은 쿼리 관리자의 트랜잭션({@link QMMTransactionInfo})에 묶는다. 기록을 끈 세션이 끝낸 트랜잭션도 거기에 남으므로, 다음 알림
 *     때 그 답을 읽는다. 답을 받지 못한 커밋은 {@link QMMTransactionInfo#isCommitUnanswered}로 안다.</li>
 *     <li>끊긴 세션도 롤백으로 알려진다({@code TransactionRecoveryGuard.discardLostTransaction}). 문장이 돈 드라이버 연결이 그대로인지로 구별한다.</li>
 *     <li>스스로 커밋하는 DDL, 프로시저 호출, 블록, COMMIT·ROLLBACK이 섞인 글은 그 앞의 문장까지 끝냈을 수 있다. 앞의 문장마다 커밋됐을 수 있음과
 *     롤백됐을 수 있음을 따로 표시하고, 나중에 본 결과가 그 표시와 어긋나면 Not known으로 둔다. DDL이 트랜잭션에 남는 DB는 이름으로 안다
 *     ({@link #TRANSACTIONAL_DDL}): {@code supportsTransactionsForDDL()}은 Oracle과 MySQL에서도 참이라 쓸 수 없다.</li>
 *     <li>저장점까지 롤백한 문장은 그때 Rolled back이 된다. 앱이 정한 저장점은 알림으로, 문장으로 정한 저장점은 이름으로 짝을 찾고, 짝을 모르면 그 앞의
 *     문장도 롤백됐을 수 있음으로 표시한다.</li>
 *     <li>자동 커밋에서도 문장이 트랜잭션을 열 수 있다. BEGIN 뒤의 문장은 그 트랜잭션의 끝을 기다린다. 호출이나 블록은 열었는지 글자로 알 수 없어, 실행이
 *     끝날 때 쿼리 관리자가 받은 답을 보고 정한다.</li>
 *     <li>SQL Server와 SQLSTATE 40의 오류는 트랜잭션 전체를 롤백했을 수 있다. 바로 뒤의 답이 "열려 있음"이면 살아 있는 것이고, 아니면 Not known이다.</li>
 * </ul>
 * 메서드는 어느 스레드에서 불러도 된다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 810, docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 * - 2026-12-27 자동 커밋에서 서버가 멈춘 문장(시간 한도, KILL QUERY)을 "알 수 없음"으로 적지 않음 (작업 879,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 */
final class QueryHistoryTransactions {

    private static final Set<String> TRANSACTIONAL_DDL = Set.of("postgresql", "greenplum", "sqlserver", "sqlite"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    private static final Set<String> TRANSACT_SQL = Set.of("sqlserver", "sybase"); //$NON-NLS-1$ //$NON-NLS-2$

    // Statements that end no transaction and begin none that outlives them
    private static final Set<String> DATA_HEADS = Set.of("SELECT", "WITH", "VALUES", "TABLE", "INSERT", "UPDATE", "DELETE", "MERGE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "REPLACE", "UPSERT", "SHOW", "DESCRIBE", "DESC", "EXPLAIN", "USE", "SET", "SAVEPOINT", "RELEASE", "SAVE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
    private static final Set<String> DDL_HEADS = Set.of("CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME", "COMMENT", "GRANT", "REVOKE", "DENY", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "ANALYZE", "VACUUM", "REINDEX", "CLUSTER", "REFRESH", "OPTIMIZE", "REPAIR", "CHECK", "LOCK", "UNLOCK", "FLUSH", "PURGE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
    // The code of a procedure, function, trigger or package is stored, not run
    private static final Pattern STORES_CODE = Pattern.compile(
        "^(CREATE|ALTER)\\b[^(;]{0,200}?\\b(PROC|PROCEDURE|FUNCTION|TRIGGER|PACKAGE|EVENT|TYPE)\\b"); //$NON-NLS-1$
    private static final Pattern CALL = Pattern.compile("\\b(EXEC|EXECUTE|CALL)\\b"); //$NON-NLS-1$
    private static final Pattern CONTROL = Pattern.compile(
        "\\b(COMMIT|ROLLBACK|ABORT|XA|START\\s+TRANSACTION|(BEGIN|END)\\s+(TRAN|TRANSACTION|WORK))\\b|(^|;)\\s*(BEGIN|END)\\s*(;|$)"); //$NON-NLS-1$
    private static final Pattern ROLLBACK_TO = Pattern.compile("^ROLLBACK\\s+((WORK|TRANSACTION)\\s+)?TO\\b[^;]*;?\\s*$"); //$NON-NLS-1$
    // T-SQL: ROLLBACK TRAN name may go back to a savepoint only
    private static final Pattern NAMED_ROLLBACK = Pattern.compile("^ROLLBACK\\s+(TRAN|TRANSACTION)\\s+[^\\s;]"); //$NON-NLS-1$
    private static final Pattern SAVEPOINT = Pattern.compile(
        "\\s*((?<set>SAVEPOINT|SAVE\\s+TRAN(SACTION)?)|(?<release>RELEASE(\\s+SAVEPOINT)?)|ROLLBACK(\\s+(WORK|TRANSACTION))?\\s+TO(\\s+SAVEPOINT)?" //$NON-NLS-1$
            + "|ROLLBACK\\s+TRAN(SACTION)?)\\s+(?!TO\\b|SAVEPOINT\\b)(?<name>\\w+)\\s*;?\\s*", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern SAVEPOINT_WORD = Pattern.compile("\\bSAVE(POINT|\\s+TRAN)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    // Settings that change when statements commit
    private static final Pattern COMMIT_SETTING = Pattern.compile(
        "\\bSET\\b[^;]*\\b(AUTOCOMMIT|IMPLICIT_TRANSACTIONS|ANSI_DEFAULTS|CHAINED)\\b"); //$NON-NLS-1$
    // BEGIN, BEGIN TRAN[SACTION] name, START TRANSACTION, with their options
    private static final Pattern ONLY_BEGIN = Pattern.compile(
        "(BEGIN\\s+(DISTRIBUTED\\s+)?(TRAN|TRANSACTION|WORK)|START\\s+TRANSACTION|BEGIN)" //$NON-NLS-1$
            + "(\\s+(\\[\\]|@?\\w+))?" //$NON-NLS-1$
            + "([\\s,]+(ISOLATION|LEVEL|READ|WRITE|ONLY|COMMITTED|UNCOMMITTED|REPEATABLE|SERIALIZABLE|NOT|DEFERRABLE|WITH|CONSISTENT|SNAPSHOT" //$NON-NLS-1$
            + "|DEFERRED|IMMEDIATE|EXCLUSIVE|TRANSACTION|MARK))*"); //$NON-NLS-1$
    private static final Pattern SPACE = Pattern.compile("^\\s+"); //$NON-NLS-1$

    private enum Kind {
        /** Leaves the transaction as it is. */
        DATA,
        /** Commits by itself on some databases. */
        DDL,
        BEGIN,
        COMMIT,
        ROLLBACK,
        ROLLBACK_TO_SAVEPOINT,
        /** May end or begin a transaction: calls, blocks and texts of several statements with a COMMIT or ROLLBACK. */
        ANY,
        COMMIT_SETTING
    }

    /**
     * One statement, stored or about to be stored in the history.
     */
    static final class Item {
        private final String id;
        private final long number;
        // Manual commit: the transaction it ran in
        @Nullable
        private QMMTransactionInfo transaction;
        private boolean maybeCommitted;
        private boolean maybeRolledBack;
        // Guarded by this item
        @Nullable
        private QueryHistory.Transaction outcome;
        private boolean stored;

        private Item(@NotNull String id, long number) {
            this.id = id;
            this.number = number;
        }

        @NotNull
        String getId() {
            return id;
        }

        /**
         * Adds the statement's history entry with what is known about its transaction by now; what comes later is added to it.
         */
        synchronized void store(@NotNull QueryHistory.Entry entry) {
            stored = true;
            QueryHistory.add(entry.with(outcome));
        }

        /**
         * @return true when the history has the entry already, without this outcome
         */
        private synchronized boolean end(@NotNull QueryHistory.Transaction outcome) {
            this.outcome = outcome;
            return stored;
        }
    }

    /**
     * One session. Its fields are guarded by itself.
     */
    private static final class State {
        private WeakReference<Object> connection = new WeakReference<>(null);
        // Statements whose transaction is still open
        private final List<Item> open = new ArrayList<>();
        // Auto-commit statements that may have begun a transaction, until the database's answer after the run is there
        private final List<Item> asked = new ArrayList<>();
        // The number of the last statement before each savepoint
        private final Map<DBCSavepoint, Long> savepoints = new IdentityHashMap<>();
        // The same for the savepoints set by a statement
        private final Map<String, Long> namedSavepoints = new HashMap<>();
        private long lastNumber;
        // Auto-commit: a statement began a transaction that is still open
        private boolean begun;
        // Auto-commit: whether a transaction is open is not known until the database's answer
        private boolean mayBeOpen;
        // A setting changed when statements commit: nothing is known until the session's mode is set by Chromite again
        private boolean modeUnknown;
        // The last statement that may have ended the transaction with its error, and whether another one ran after it
        private long suspectNumber;
        private boolean ranAfterSuspect;
        // The COMMIT or ROLLBACK statement that has not been closed yet: what the server says about it comes before that
        @Nullable
        private Object endStatement;
        private boolean endCommits;
    }

    private final Map<DBCExecutionContext, State> states = new IdentityHashMap<>();

    /**
     * A statement ran in the session (its own thread, before it is closed).
     *
     * @param user a statement of the user's work: the query manager asks the database after it
     */
    @NotNull
    Item executed(
        @NotNull DBCExecutionContext context,
        @NotNull Object statement,
        @NotNull String text,
        @Nullable Throwable error,
        boolean user
    ) {
        State state = getState(context);
        Ends ends = new Ends();
        Item item;
        synchronized (state) {
            checkConnection(state, context, ends);
            settle(state, null, ends);
            item = new Item(QueryHistory.newId(), ++state.lastNumber);
            QMMConnectionInfo session = QMUtils.getCurrentConnection(context);
            boolean manual = session != null && session.isTransactional();
            Kind kind = getKind(context.getDataSource(), text);
            boolean failed = error != null;
            boolean unanswered = failed && (kind == Kind.COMMIT
                ? DBExecUtils.isAnswerLost(context.getDataSource(), error)
                : DBExecUtils.isStatementAnswerLost(context.getDataSource(), error));
            if (kind == Kind.COMMIT && unanswered) {
                kind = Kind.ANY;
            } else if (failed
                && (kind == Kind.BEGIN || kind == Kind.COMMIT || kind == Kind.ROLLBACK || kind == Kind.ROLLBACK_TO_SAVEPOINT)
            ) {
                kind = Kind.DATA;
            }
            if (kind == Kind.COMMIT_SETTING) {
                state.modeUnknown = true;
            }
            if (manual || state.begun) {
                item.transaction = manual ? session.getTransaction() : null;
                item.maybeCommitted = state.modeUnknown;
                item.maybeRolledBack = state.modeUnknown;
                state.open.add(item);
                if (failed || !useSavepoint(state, item, context.getDataSource(), text, ends)) {
                    runInTransaction(state, context, statement, kind);
                }
            } else if (state.modeUnknown || unanswered) {
                ends.add(item, QueryHistory.Transaction.NOT_KNOWN);
            } else if (kind == Kind.BEGIN) {
                state.begun = true;
                state.open.add(item);
            } else if (state.mayBeOpen && !user) {
                // Not asked about: the query manager asks only after the user's work
                ends.add(item, QueryHistory.Transaction.NOT_KNOWN);
            } else if (state.mayBeOpen || kind == Kind.ANY && user) {
                boolean mayEnd = kind != Kind.DATA || failed && mayEndWithError(context.getDataSource(), error);
                if (mayEnd && !state.asked.isEmpty()) {
                    // The one answer after both cannot tell whether this one ended what the other had begun
                    state.asked.forEach(other -> ends.add(other, QueryHistory.Transaction.NOT_KNOWN));
                    state.asked.clear();
                    ends.add(item, QueryHistory.Transaction.NOT_KNOWN);
                } else {
                    state.asked.add(item);
                }
                state.mayBeOpen = true;
            } else {
                ends.add(item, QueryHistory.Transaction.AUTO_COMMIT);
            }
            if (failed) {
                if ((manual || state.begun) && mayEndWithError(context.getDataSource(), error)) {
                    state.suspectNumber = item.number;
                    state.ranAfterSuspect = false;
                }
            } else if (manual || user) {
                state.ranAfterSuspect = true;
            }
        }
        ends.store();
        return item;
    }

    private static void runInTransaction(
        @NotNull State state,
        @NotNull DBCExecutionContext context,
        @NotNull Object statement,
        @NotNull Kind kind
    ) {
        switch (kind) {
            case DDL -> {
                if (!TRANSACTIONAL_DDL.contains(getDialectId(context.getDataSource()))) {
                    state.open.forEach(item -> item.maybeCommitted = true);
                }
            }
            // The first COMMIT ends only the inner one of two T-SQL transactions; MySQL commits the first with the second BEGIN
            case BEGIN, ANY, COMMIT_SETTING -> {
                state.namedSavepoints.clear();
                state.open.forEach(item -> {
                    item.maybeCommitted = true;
                    item.maybeRolledBack = true;
                });
                state.mayBeOpen = true;
            }
            case ROLLBACK_TO_SAVEPOINT -> state.open.forEach(item -> item.maybeRolledBack = true);
            case COMMIT, ROLLBACK -> {
                state.endStatement = statement;
                state.endCommits = kind == Kind.COMMIT;
            }
            case DATA -> {
            }
        }
    }

    /**
     * A statement that sets, releases or goes back to a savepoint, when it does only that and the savepoint is known.
     *
     * @return false for any other statement
     */
    private static boolean useSavepoint(
        @NotNull State state,
        @NotNull Item item,
        @NotNull DBPDataSource dataSource,
        @NotNull String text,
        @NotNull Ends ends
    ) {
        String code = QueryHistoryReads.getCode(text);
        Matcher matcher = SAVEPOINT.matcher(code == null ? text : code);
        if (!matcher.matches()) {
            if (SAVEPOINT_WORD.matcher(text).find()) {
                // Set among other statements, or with a name that is not read here
                state.namedSavepoints.clear();
            }
            return false;
        }
        // Only T-SQL tells names in upper and lower case apart
        String name = isTransactSql(dataSource) ? matcher.group("name") : matcher.group("name").toUpperCase(Locale.ROOT); //$NON-NLS-1$ //$NON-NLS-2$
        Long number = state.namedSavepoints.get(name);
        if (matcher.group("set") != null) { //$NON-NLS-1$
            state.namedSavepoints.put(name, item.number);
            return true;
        }
        if (number == null) {
            state.namedSavepoints.clear();
            return false;
        }
        // Later savepoints are gone with it; an earlier one of the same name counts again and is not known here
        boolean release = matcher.group("release") != null; //$NON-NLS-1$
        state.namedSavepoints.values().removeIf(other -> release ? other >= number : other > number);
        if (!release) {
            rollBackAfter(state, number, item.number, ends);
        }
        return true;
    }

    private static void rollBackAfter(@NotNull State state, long after, long before, @NotNull Ends ends) {
        state.open.removeIf(item -> {
            if (item.number <= after || item.number >= before) {
                return false;
            }
            ends.add(item, getOutcome(state, item, false));
            return true;
        });
    }

    /**
     * The app read metadata in the session: it may have begun the next transaction after one that an error ended.
     */
    void ranInternally(@NotNull DBCExecutionContext context) {
        State state = findState(context);
        QMMConnectionInfo session = QMUtils.getCurrentConnection(context);
        // In auto-commit mode a read begins none
        if (state != null && session != null && session.isTransactional()) {
            synchronized (state) {
                state.ranAfterSuspect = true;
            }
        }
    }

    /**
     * The statement was closed: a COMMIT or ROLLBACK that the server did not turn into something else has ended the transaction.
     */
    void closed(@NotNull DBCExecutionContext context, @NotNull Object statement) {
        State state = findState(context);
        if (state == null) {
            return;
        }
        Ends ends = new Ends();
        synchronized (state) {
            if (state.endStatement != statement) {
                return;
            }
            state.endStatement = null;
            end(state, state.endCommits, ends);
        }
        ends.store();
    }

    /**
     * Chromite committed the transaction, or the server said so.
     */
    void committed(@NotNull DBCExecutionContext context) {
        ended(context, true);
    }

    /**
     * Chromite rolled the transaction back, or recorded that it is gone.
     */
    void rolledBack(@NotNull DBCExecutionContext context) {
        ended(context, false);
    }

    private void ended(@NotNull DBCExecutionContext context, boolean commit) {
        State state = findState(context);
        if (state == null) {
            return;
        }
        Ends ends = new Ends();
        synchronized (state) {
            checkConnection(state, context, ends);
            settle(state, commit, ends);
            if (!state.open.isEmpty()) {
                end(state, commit, ends);
            }
            state.begun = false;
            state.endStatement = null;
        }
        ends.store();
    }

    /**
     * The commit mode was set. Switching to auto-commit commits.
     */
    void modeSet(@NotNull DBCExecutionContext context, boolean autoCommit) {
        State state = findState(context);
        if (state == null) {
            return;
        }
        Ends ends = new Ends();
        synchronized (state) {
            checkConnection(state, context, ends);
            settle(state, null, ends);
            state.modeUnknown = false;
            if (autoCommit) {
                // Left are the statements after a BEGIN in auto-commit mode, which no switch ended
                state.begun |= !state.open.isEmpty();
            }
        }
        ends.store();
    }

    void savepointSet(@NotNull DBCSavepoint savepoint) {
        State state = findState(savepoint.getContext());
        if (state != null) {
            synchronized (state) {
                state.savepoints.put(savepoint, state.lastNumber);
            }
        }
    }

    void rolledBackTo(@NotNull DBCExecutionContext context, @NotNull DBCSavepoint savepoint) {
        State state = findState(context);
        if (state == null) {
            return;
        }
        Ends ends = new Ends();
        synchronized (state) {
            Long number = state.savepoints.get(savepoint);
            if (number == null) {
                state.open.forEach(item -> item.maybeRolledBack = true);
            } else {
                rollBackAfter(state, number, Long.MAX_VALUE, ends);
            }
        }
        ends.store();
    }

    /**
     * A session of the context was closed. After the user's work the query manager has just asked the database.
     */
    void sessionClosed(@NotNull DBCExecutionContext context) {
        State state = findState(context);
        if (state == null) {
            return;
        }
        Ends ends = new Ends();
        synchronized (state) {
            if (state.asked.isEmpty() && !state.mayBeOpen && !state.begun && state.suspectNumber == 0) {
                return;
            }
            QMTransactionState transaction = QMUtils.getTransactionState(context);
            if (transaction.isExecuting() || QMUtils.isTransactionAnswerPending(context)) {
                // An app session inside the user's work: the answer is from before the statement
                return;
            }
            boolean none = transaction.getStatus() == QMTransactionState.Status.NONE;
            if (state.suspectNumber > 0 && !state.ranAfterSuspect && transaction.isServerChecked()) {
                if (none) {
                    endAll(state, ends);
                }
                state.suspectNumber = 0;
            }
            if (!transaction.isTransactionMode()) {
                for (Item item : state.asked) {
                    // Without the database's own answer nothing tells what a procedure or block left open
                    ends.add(item, none && transaction.isServerChecked() ? QueryHistory.Transaction.AUTO_COMMIT : QueryHistory.Transaction.NOT_KNOWN);
                }
                state.asked.clear();
                if (none) {
                    if (transaction.isServerChecked()) {
                        endAll(state, ends);
                    }
                } else if (state.mayBeOpen) {
                    state.begun = true;
                }
            }
            state.mayBeOpen = false;
        }
        ends.store();
    }

    /**
     * The session was closed or opened again: how its transaction ended is not known.
     */
    void contextEnded(@NotNull DBCExecutionContext context) {
        synchronized (states) {
            // Entries without an outcome read as not known
            states.remove(context);
        }
    }

    // The statements whose transaction ended while no one told: a session with logging off, or the event that is handled now
    private static void settle(@NotNull State state, @Nullable Boolean commit, @NotNull Ends ends) {
        boolean any = state.open.removeIf(item -> {
            if (item.transaction == null ? commit == null : !item.transaction.isClosed()) {
                return false;
            }
            boolean committed = item.transaction == null ? commit : item.transaction.isCommitted();
            ends.add(item, !committed && item.transaction != null && item.transaction.isCommitUnanswered()
                ? QueryHistory.Transaction.NOT_KNOWN : getOutcome(state, item, committed));
            return true;
        });
        if (any && state.open.isEmpty()) {
            transactionEnded(state);
        }
    }

    private static void end(@NotNull State state, boolean commit, @NotNull Ends ends) {
        state.open.forEach(item -> ends.add(item, getOutcome(state, item, commit)));
        state.open.clear();
        transactionEnded(state);
    }

    private static void endAll(@NotNull State state, @NotNull Ends ends) {
        state.open.forEach(item -> ends.add(item, QueryHistory.Transaction.NOT_KNOWN));
        state.open.clear();
        transactionEnded(state);
    }

    private static void transactionEnded(@NotNull State state) {
        state.begun = false;
        state.savepoints.clear();
        state.namedSavepoints.clear();
        state.suspectNumber = 0;
    }

    @NotNull
    private static QueryHistory.Transaction getOutcome(@NotNull State state, @NotNull Item item, boolean commit) {
        if (commit) {
            return item.maybeRolledBack || item.number <= state.suspectNumber
                ? QueryHistory.Transaction.NOT_KNOWN : QueryHistory.Transaction.COMMITTED;
        }
        return item.maybeCommitted ? QueryHistory.Transaction.NOT_KNOWN : QueryHistory.Transaction.ROLLED_BACK;
    }

    // A lost session is recorded as rolled back, and the context may have a new one by then
    private static void checkConnection(@NotNull State state, @NotNull DBCExecutionContext context, @NotNull Ends ends) {
        Object connection = context;
        if (context instanceof JDBCExecutionContext jdbcContext) {
            connection = jdbcContext.isSessionGone() ? null : jdbcContext.getConnectionOrNull();
        }
        if (connection != null && state.connection.get() == connection) {
            return;
        }
        endAll(state, ends);
        state.asked.clear();
        state.mayBeOpen = false;
        state.modeUnknown = false;
        state.endStatement = null;
        state.connection = new WeakReference<>(connection);
    }

    private static boolean mayEndWithError(@NotNull DBPDataSource dataSource, @NotNull Throwable error) {
        return isTransactSql(dataSource) || CommonUtils.notEmpty(SQLState.getStateFromException(error)).startsWith("40"); //$NON-NLS-1$
    }

    @NotNull
    private static Kind getKind(@NotNull DBPDataSource dataSource, @NotNull String text) {
        SQLTransactionEnds.Reading reading = SQLTransactionEnds.read(dataSource, text);
        String code = QueryHistoryReads.getCode(text);
        code = SPACE.matcher(code == null ? text : code).replaceFirst("").toUpperCase(Locale.ROOT); //$NON-NLS-1$
        if (reading.certainCommit() != null) {
            if (!reading.certainCommit() && isTransactSql(dataSource) && NAMED_ROLLBACK.matcher(code).find()) {
                return Kind.ANY;
            }
            return reading.certainCommit() ? Kind.COMMIT : Kind.ROLLBACK;
        }
        if (ROLLBACK_TO.matcher(code).find()) {
            return Kind.ROLLBACK_TO_SAVEPOINT;
        }
        if (COMMIT_SETTING.matcher(code).find()) {
            return Kind.COMMIT_SETTING;
        }
        String head = QueryHistoryReads.getFirstWord(code);
        if (STORES_CODE.matcher(code).find()) {
            return Kind.DDL;
        }
        if (Boolean.TRUE.equals(QMUtils.getTransactionControl(text)) && isOnlyBegin(code)) {
            return Kind.BEGIN;
        }
        if (reading.mayEnd() || CONTROL.matcher(code).find() || CALL.matcher(code).find() && !head.equals("GRANT") && !head.equals("REVOKE")) { //$NON-NLS-1$ //$NON-NLS-2$
            return Kind.ANY;
        }
        if (DATA_HEADS.contains(head)) {
            return hasDdlStatement(code) ? Kind.DDL : Kind.DATA;
        }
        return DDL_HEADS.contains(head) ? Kind.DDL : Kind.ANY;
    }

    // No other statement after the BEGIN
    private static boolean isOnlyBegin(@NotNull String code) {
        String statement = code.strip();
        int end = statement.indexOf(';');
        return (end < 0 || end == statement.length() - 1) && ONLY_BEGIN.matcher(end < 0 ? statement : statement.substring(0, end)).matches();
    }

    // A text of several statements, the first of which only changes data
    private static boolean hasDdlStatement(@NotNull String code) {
        for (int end = code.indexOf(';'); end >= 0; end = code.indexOf(';', end + 1)) {
            if (DDL_HEADS.contains(QueryHistoryReads.getFirstWord(code.substring(end + 1, Math.min(code.length(), end + 200))))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTransactSql(@NotNull DBPDataSource dataSource) {
        return TRANSACT_SQL.contains(getDialectId(dataSource));
    }

    @NotNull
    private static String getDialectId(@NotNull DBPDataSource dataSource) {
        return CommonUtils.notEmpty(dataSource.getSQLDialect().getDialectId());
    }

    @NotNull
    private State getState(@NotNull DBCExecutionContext context) {
        synchronized (states) {
            return states.computeIfAbsent(context, c -> new State());
        }
    }

    @Nullable
    private State findState(@NotNull DBCExecutionContext context) {
        synchronized (states) {
            return states.get(context);
        }
    }

    /**
     * Outcomes found under a session's lock, given to the history after it.
     */
    private static final class Ends {
        private final Map<QueryHistory.Transaction, List<String>> stored = new EnumMap<>(QueryHistory.Transaction.class);

        void add(@NotNull Item item, @NotNull QueryHistory.Transaction outcome) {
            // An entry without an outcome reads as not known already
            if (item.end(outcome) && outcome != QueryHistory.Transaction.NOT_KNOWN) {
                stored.computeIfAbsent(outcome, o -> new ArrayList<>()).add(item.id);
            }
        }

        void store() {
            stored.forEach((outcome, ids) -> QueryHistory.setTransaction(ids, outcome));
        }
    }
}
