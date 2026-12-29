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
package com.seizia.chromite.model.ai.tools;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.tools.AgentSqlClassifier.ImplicitCommit;
import com.seizia.chromite.model.ai.tools.AgentSqlClassifier.Word;
import com.seizia.chromite.model.exec.DBCDDLTransactionBehavior;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLImplicitCommit;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a text of the agent must not do in the session that it shares with the user's query windows
 * ({@link AgentSql#isSharedSession}): end the transaction that is open there, or change how the session commits.
 *
 * 설계: 공유 세션의 트랜잭션은 사용자의 것이다. 에이전트의 글이 COMMIT·ROLLBACK을 담거나 서버가 스스로 커밋하는 문장이면 사용자의 커밋하지 않은
 * 변경이 묻지 않고 확정되거나 사라지므로 실행 전에 거절한다. 허용 규칙(AUTO)에서는 질문이 없어 확인에 기댈 수 없다. 커밋 방식을 바꾸는 SET은
 * 트랜잭션이 없어도 거절한다: 사용자의 세션은 사용자만 바꾼다. 글은 스크립트 분할기와 쿼리 창의 토큰으로 읽어 문자열·주석·따옴표 이름 속의 낱말은 세지
 * 않는다. T-SQL은 문장 사이에 ';'이 없어도 되므로 배치의 어느 자리에서나 보고, 프로시저 등의 정의는 실행이 아니므로 보지 않는다. 한 글이 스스로 둔
 * 저장점까지의 롤백은 막지 않는다. 짝이 맞는 BEGIN TRAN … COMMIT도 막는다: 짝이 실행 때 맞는지는 글로 알 수 없다. 프로시저가 안에서 하는 커밋과
 * 동적 SQL은 글에 없어 알지 못한다. 트랜잭션이 열렸는지는 DB에 묻고, 알 수 없으면 열린 것으로 본다.
 *
 * 실패한 문장({@link #isTransactionAtRisk}, {@link #isGuardable}): PostgreSQL은 오류 하나로 트랜잭션을 중단시키고 SQL Server는 XACT_ABORT가 꺼져
 * 있어도 형 변환 오류에서 트랜잭션을 통째로 롤백한다. PostgreSQL은 앱의 저장점으로 지킬 수 있지만({@link AgentSql.Runner#execute}), 저장점이나
 * 트랜잭션의 성질을 스스로 다루는 글은 그 안에서 달라지거나 실패하므로 지키지 않는다. 지킬 수 없는 호출은 허용 규칙이어도 묻는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1010, docs/chromite/ai-agent.md "공유 세션의 트랜잭션을 끝내는 글")
 * - 2026-12-28 {@link #isTransactionAtRisk}, {@link #isGuardable} (작업 1010, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-28 서버가 달리 읽을 수 있는 글에 숨은 문장도 봄 (작업 1129, docs/chromite/ai-agent.md "숨은 문장")
 * - 2026-12-29 MariaDB 블록의 처리기({@code DECLARE … HANDLER FOR})가 실행하는 DDL과 SET도 봄 (작업 978, docs/chromite/ai-agent.md
 *   "공유 세션의 트랜잭션을 끝내는 글")
 * - 2026-12-29 방언이 커밋한다고 답한 문장도 거절함({@link #findInText}). 낱말 목록과 방언의 답 가운데 하나라도 커밋이라고 하면 된다
 *   (작업 1175, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 */
final class SharedSessionRules {

    enum Kind {
        /** Changes the session's commit mode or error handling, with or without an open transaction */
        MODE,
        /** A statement that ends the transaction */
        END,
        /** A rollback to a savepoint that the call did not set */
        UNDO,
        /** A statement at which the server commits the transaction */
        IMPLICIT_COMMIT
    }

    /**
     * @param statement the words to name it by, for example {@code COMMIT}
     */
    record Finding(@NotNull Kind kind, @NotNull String statement) {
    }

    private static final Set<String> TSQL_MODE_OPTIONS = Set.of("IMPLICIT_TRANSACTIONS", "ANSI_DEFAULTS", "XACT_ABORT");
    /**
     * The first word of a block or compound statement, or of a piece of one that the script parser split at its ';'.
     */
    private static final Set<String> BLOCK_WORDS = Set.of(
        "BEGIN", "DECLARE", "IF", "WHILE", "LOOP", "REPEAT", "FOR", "CASE", "ELSE", "ELSEIF", "ELSIF", "WHEN", "UNTIL", "END", "EXCEPTION");
    /**
     * The words after which a statement starts inside a compound statement of MySQL and MariaDB.
     */
    private static final Set<String> BLOCK_OPENERS = Set.of("BEGIN", "ATOMIC", "THEN", "ELSE", "DO", "LOOP", "REPEAT");
    private static final Set<String> DDL_WORDS = Set.of("CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME", "COMMENT", "GRANT", "REVOKE");

    private SharedSessionRules() {
    }

    /**
     * Refuses a call before the user is asked about it; {@link AgentSql.Runner#refuseInSharedSession} looks again when it runs.
     * Does nothing on a connection that is not connected or gives the agent its own session.
     *
     * @param database the call's database argument
     * @param texts    what the call sends, as {@link #find} takes it
     */
    static void refuse(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull List<String> texts
    ) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null || !AgentSql.isSharedSession(container)) {
            return;
        }
        DBCExecutionContext context = AgentSql.findSharedContext(monitor, container, dataSource, database);
        if (context != null) {
            refuse(context, find(context, DbFamily.of(container), texts));
        }
    }

    /**
     * Whether an error of the call can undo the user's transaction, which is open in the shared session or may be: SQL Server
     * rolls the whole transaction back at some errors, a conversion error for one, and no savepoint prevents it.
     *
     * @param database the call's database argument
     * @param texts    as in {@link #refuse}
     */
    static boolean isTransactionAtRisk(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull List<String> texts
    ) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        DbFamily family = DbFamily.of(container);
        if (dataSource == null || !AgentSql.isSharedSession(container)
            || family != DbFamily.SQLSERVER && family != DbFamily.POSTGRESQL
        ) {
            return false;
        }
        DBCExecutionContext context = AgentSql.findSharedContext(monitor, container, dataSource, database);
        // Another server of the PostgreSQL family: SessionStatementGuard sets no savepoint there
        return context != null
            && (family == DbFamily.SQLSERVER || !dataSource.getSQLDialect().isTransactionAbortedByError(context)
                || !isGuardable(context, family, texts))
            && QMUtils.refreshTransactionState(context).isOpen();
    }

    /**
     * Whether the texts can run inside a savepoint of the application (PostgreSQL). Not when they end the transaction, set or
     * release savepoints, which a release of the application's would remove with it, or set the transaction's
     * characteristics, which the server refuses in a savepoint.
     */
    static boolean isGuardable(@NotNull DBCExecutionContext context, @NotNull DbFamily family, @NotNull List<String> texts) {
        if (family != DbFamily.POSTGRESQL) {
            return true;
        }
        DBPDataSource dataSource = context.getDataSource();
        for (String text : texts) {
            for (String part : AgentSqlClassifier.readings(dataSource, text).stream().flatMap(List::stream).toList()) {
                List<Word> words = AgentSqlClassifier.scanExecuted(dataSource, part);
                boolean guardable = switch (word(words, 0)) {
                    case "COMMIT", "ROLLBACK", "END", "ABORT", "SAVEPOINT", "RELEASE" -> false;
                    case "PREPARE" -> !word(words, 1).equals("TRANSACTION");
                    // With options they set the characteristics
                    case "BEGIN", "START" -> words.size() == 1 || words.size() == 2
                        && (word(words, 1).equals("WORK") || word(words, 1).equals("TRANSACTION"));
                    case "SET", "RESET" -> words.stream().noneMatch(w -> w.text().startsWith("TRANSACTION"));
                    default -> true;
                };
                if (!guardable) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * @param context the shared session, whose transaction is asked from the database when the finding depends on it
     */
    static void refuse(@NotNull DBCExecutionContext context, @Nullable Finding finding) throws AIToolArgumentException {
        if (finding == null) {
            return;
        }
        if (finding.kind() == Kind.MODE) {
            throw AgentSql.sharedSessionRefusal(finding.statement() + " would change how the user's session commits", //$NON-NLS-1$
                "does not change that for the agent", //$NON-NLS-1$
                "Leave it out. The user can switch the commit mode in the app (status bar or Query menu) or run the statement in " + //$NON-NLS-1$
                    "a query window."); //$NON-NLS-1$
        }
        QMTransactionState state = QMUtils.refreshTransactionState(context);
        if (!state.isOpen()) {
            return;
        }
        String transaction = state.isUnknown()
            ? "the transaction that may be open in the user's session" //$NON-NLS-1$
            : "the transaction that is open in the user's session"; //$NON-NLS-1$
        throw AgentSql.sharedSessionRefusal(
            switch (finding.kind()) {
                case UNDO -> finding.statement() + " would undo changes in " + transaction; //$NON-NLS-1$
                case IMPLICIT_COMMIT -> "the database would commit " + transaction + " at " + finding.statement(); //$NON-NLS-1$ //$NON-NLS-2$
                default -> finding.statement() + " would end " + transaction; //$NON-NLS-1$
            },
            "does not do that for the agent: it may hold the user's uncommitted changes", //$NON-NLS-1$
            "Ask the user to end it in the query window (Commit or Roll Back, in the status bar or the Query menu), then call " + //$NON-NLS-1$
                "this again."); //$NON-NLS-1$
    }

    /**
     * What in the texts of one call the shared session does not take, or null. A mode change goes before an end. Every way in
     * which the server may read a text counts ({@link AgentSqlClassifier#otherReadings}).
     *
     * @param texts what the call sends, text by text (for SQL Server whole batches: a procedure's body belongs to its CREATE)
     */
    @Nullable
    static Finding find(@NotNull DBCExecutionContext context, @NotNull DbFamily family, @NotNull List<String> texts) {
        DBPDataSource dataSource = context.getDataSource();
        // Set by the call itself: a rollback to one of them undoes only the call's own work
        Set<String> savepoints = new HashSet<>();
        Finding end = null;
        for (String text : texts) {
            Set<String> before = Set.copyOf(savepoints);
            List<String> parts = statements(dataSource, family, text);
            for (String part : parts) {
                Set<String> beforePart = Set.copyOf(savepoints);
                end = stronger(end, findInText(context, family, List.of(part), savepoints));
                end = stronger(end, findInOtherReadings(context, family, part, beforePart, savepoints));
            }
            if (parts.size() > 1) {
                end = stronger(end, findInOtherReadings(context, family, text, before, savepoints));
            }
        }
        return end;
    }

    @NotNull
    private static List<String> statements(@NotNull DBPDataSource dataSource, @NotNull DbFamily family, @NotNull String text) {
        return family == DbFamily.SQLSERVER ? List.of(text) : QueryTools.splitScript(dataSource, text);
    }

    @Nullable
    private static Finding stronger(@Nullable Finding first, @Nullable Finding second) {
        return first == null || second != null && second.kind() == Kind.MODE && first.kind() != Kind.MODE ? second : first;
    }

    /**
     * @param before     the savepoints before the text
     * @param savepoints those after it; only the ones that every reading sets stay
     */
    @Nullable
    private static Finding findInOtherReadings(
        @NotNull DBCExecutionContext context,
        @NotNull DbFamily family,
        @NotNull String text,
        @NotNull Set<String> before,
        @NotNull Set<String> savepoints
    ) {
        DBPDataSource dataSource = context.getDataSource();
        Finding result = null;
        for (String reading : AgentSqlClassifier.otherReadings(dataSource, text)) {
            Set<String> own = new HashSet<>(before);
            result = stronger(result, findInText(context, family, statements(dataSource, family, reading), own));
            savepoints.retainAll(own);
        }
        return result;
    }

    @Nullable
    private static Finding findInText(
        @NotNull DBCExecutionContext context,
        @NotNull DbFamily family,
        @NotNull List<String> parts,
        @NotNull Set<String> savepoints
    ) {
        Finding result = null;
        for (String part : parts) {
            DBPDataSource dataSource = context.getDataSource();
            if (family == DbFamily.SQLSERVER) {
                result = stronger(result, findInBatch(AgentSqlClassifier.scanExecuted(dataSource, part), savepoints));
                continue;
            }
            // In a block the words alone don't tell where the statement of a DECLARE … HANDLER FOR condition starts
            for (String statement : AgentSqlClassifier.withInnerStatements(dataSource, part)) {
                List<Word> words = AgentSqlClassifier.scanExecuted(dataSource, statement);
                Finding found = findInStatement(context, family, words, savepoints);
                if (found == null && dataSource.getSQLDialect().getImplicitCommit(dataSource, statement) != SQLImplicitCommit.NONE) {
                    found = new Finding(Kind.IMPLICIT_COMMIT, word(words, 0));
                }
                result = stronger(result, found);
            }
        }
        return result;
    }

    // T-SQL needs no ';' between statements, and its COMMIT, ROLLBACK, SAVE and SET are reserved words: a bare one is a statement
    @Nullable
    private static Finding findInBatch(@NotNull List<Word> words, @NotNull Set<String> savepoints) {
        if (AgentSqlClassifier.isRoutineDefinition(words)) {
            return null;
        }
        Finding end = null;
        for (int i = 0; i < words.size(); i++) {
            switch (word(words, i)) {
                case "SET" -> {
                    int last = i + 1;
                    while (last + 1 < words.size() && words.get(last + 1).separator() == ',') {
                        last++;
                    }
                    // SET option [, option] ON|OFF, not the SET of an UPDATE
                    if (word(words, last + 1).equals("ON") || word(words, last + 1).equals("OFF")) {
                        for (int option = i + 1; option <= last; option++) {
                            if (TSQL_MODE_OPTIONS.contains(word(words, option))) {
                                return new Finding(Kind.MODE, "SET " + word(words, option));
                            }
                        }
                    }
                }
                case "SAVE" -> {
                    if (isTransactionWord(word(words, i + 1))) {
                        addSavepoint(words, i + 2, savepoints);
                    }
                }
                // Not ALTER DATABASE ... WITH ROLLBACK IMMEDIATE
                case "COMMIT", "ROLLBACK" -> {
                    boolean own = word(words, i).equals("ROLLBACK") && isTransactionWord(word(words, i + 1))
                        && savepoints.contains(name(words, i + 2));
                    if (end == null && !own && !word(words, i - 1).equals("WITH")) {
                        end = new Finding(Kind.END, word(words, i));
                    }
                }
                default -> {
                }
            }
        }
        return end;
    }

    @Nullable
    private static Finding findInStatement(
        @NotNull DBCExecutionContext context,
        @NotNull DbFamily family,
        @NotNull List<Word> words,
        @NotNull Set<String> savepoints
    ) {
        if (words.isEmpty()) {
            return null;
        }
        boolean mysql = family == DbFamily.MYSQL || family == DbFamily.MARIADB;
        // The word after a label too: <<label>> BEGIN, label: LOOP
        boolean block = BLOCK_WORDS.contains(word(words, 0)) || BLOCK_WORDS.contains(word(words, 1)) && isBlockHead(word(words, 1));
        Finding end = null;
        for (int i = 0; i < words.size(); i++) {
            String word = word(words, i);
            boolean start = i == 0 || block && (words.get(i).separator() == ';' || mysql && BLOCK_OPENERS.contains(word(words, i - 1)));
            if (start && (word.equals("SET") || word.equals("ALTER") && word(words, i + 1).equals("SESSION"))
                && setsAutoCommit(words, word.equals("SET") ? i + 1 : i + 3)
            ) {
                return new Finding(Kind.MODE, "SET AUTOCOMMIT");
            }
            if (word.equals("SAVEPOINT") && !word(words, i - 1).equals("TO") && !word(words, i - 1).equals("RELEASE")) {
                addSavepoint(words, i + 1, savepoints);
            }
            if (end != null) {
                continue;
            }
            String savepoint = word.equals("ROLLBACK") ? findSavepoint(words, i) : null;
            if ((start || block) && savepoint != null) {
                end = savepoints.contains(savepoint) ? null : new Finding(Kind.UNDO, "ROLLBACK TO a savepoint");
            } else if ((start || block) && (word.equals("COMMIT") || word.equals("ROLLBACK"))) {
                end = new Finding(Kind.END, word);
            } else if (i == 0 && isEnd(family, words)) {
                end = new Finding(Kind.END, word.equals("PREPARE") ? "PREPARE TRANSACTION" : word);
            } else if (start && commitsImplicitly(context, family, words, i)) {
                end = new Finding(Kind.IMPLICIT_COMMIT, word);
            }
        }
        return end;
    }

    // Not END and the like, which a column or an alias could be called after any first word
    private static boolean isBlockHead(@NotNull String word) {
        return word.equals("BEGIN") || word.equals("DECLARE") || word.equals("LOOP") || word.equals("WHILE") || word.equals("REPEAT");
    }

    // PostgreSQL and SQLite END [TRANSACTION], PostgreSQL ABORT and PREPARE TRANSACTION
    private static boolean isEnd(@NotNull DbFamily family, @NotNull List<Word> words) {
        if (family != DbFamily.POSTGRESQL && family != DbFamily.OTHER) {
            return false;
        }
        String next = word(words, 1);
        return switch (word(words, 0)) {
            case "END", "ABORT" -> next.isEmpty() || next.equals("WORK") || isTransactionWord(next) || next.equals("AND");
            case "PREPARE" -> next.equals("TRANSACTION");
            default -> false;
        };
    }

    // A quoted name is no word: the next one belongs to another statement then, and the savepoint stays unknown
    private static void addSavepoint(@NotNull List<Word> words, int i, @NotNull Set<String> savepoints) {
        String name = name(words, i);
        if (!name.isEmpty() && words.get(i).separator() == 0 && !AgentSqlClassifier.STATEMENT_WORDS.contains(name)) {
            savepoints.add(name);
        }
    }

    // The name in ROLLBACK [WORK | TRANSACTION] TO [SAVEPOINT] name, empty when it is quoted; null for another ROLLBACK
    @Nullable
    private static String findSavepoint(@NotNull List<Word> words, int rollback) {
        int i = rollback + 1;
        if (word(words, i).equals("WORK") || isTransactionWord(word(words, i))) {
            i++;
        }
        if (!word(words, i).equals("TO")) {
            return null;
        }
        i++;
        return name(words, word(words, i).equals("SAVEPOINT") ? i + 1 : i);
    }

    // name = value [, name = value]: the name of one of them is the session's autocommit, not the server's (GLOBAL) and not a
    // variable (@autocommit)
    private static boolean setsAutoCommit(@NotNull List<Word> words, int from) {
        for (int i = from; i < words.size() && words.get(i).separator() != ';'; i++) {
            if (i == from || words.get(i).separator() == ',') {
                String name = name(words, i);
                if (name.startsWith("@@")) {
                    name = name.substring(2);
                }
                if (name.equals("SESSION") || name.equals("LOCAL")) {
                    // SESSION autocommit, @@session.autocommit
                    int scope = i;
                    while (word(words, scope).equals("@")) {
                        scope++;
                    }
                    name = name(words, scope + 1);
                }
                if (name.equals("AUTOCOMMIT")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean commitsImplicitly(
        @NotNull DBCExecutionContext context,
        @NotNull DbFamily family,
        @NotNull List<Word> words,
        int from
    ) {
        return switch (family) {
            case MYSQL, MARIADB, ORACLE -> AgentSqlClassifier.implicitCommit(
                family, words.subList(from, words.size()).stream().map(Word::text).toList()) != ImplicitCommit.NONE;
            case OTHER -> {
                DBCTransactionManager manager = DDL_WORDS.contains(word(words, from)) ? DBUtils.getTransactionManager(context) : null;
                yield manager != null && manager.getDDLTransactionBehavior() == DBCDDLTransactionBehavior.IMMEDIATE;
            }
            default -> false;
        };
    }

    private static boolean isTransactionWord(@NotNull String word) {
        return word.equals("TRANSACTION") || word.equals("TRAN");
    }

    // The tokenizer gives the @ of a variable's name apart in some dialects
    @NotNull
    private static String name(@NotNull List<Word> words, int from) {
        int i = from;
        while (word(words, i).equals("@")) {
            i++;
        }
        return "@".repeat(i - from) + word(words, i);
    }

    @NotNull
    private static String word(@NotNull List<Word> words, int i) {
        return i >= 0 && i < words.size() ? words.get(i).text() : "";
    }
}
