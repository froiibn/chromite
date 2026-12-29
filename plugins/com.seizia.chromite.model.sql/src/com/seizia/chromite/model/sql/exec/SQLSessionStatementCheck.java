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

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.CodeToken;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import org.jkiss.code.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Whether a text only ends or steers the transaction or the session. Such a text never makes the user type the connection's
 * name before it is sent ({@link SQLQueryExecuteHandler#isConnectionNameRequired()}).
 *
 * 설계: 무엇이 쓰기인지는 정하지 않는다. 그 판단은 "SQL 실행 확인"과 같은 하나({@link SQLSemanticProcessor#isSelectQuery})이고, 여기서는 그 판단이
 * 묻기로 한 글에서 커밋·롤백·세션 설정만 뺀다. 커밋과 롤백을 어렵게 하면 열린 트랜잭션이 오래 남는다.
 * <ul>
 *     <li>한 실행 요소에 문장이 여럿일 수 있다(고른 글, T-SQL 배치). 모든 문장이 그런 문장이어야 한다. 낱말 순서를 끝까지 맞춰 보고, 남는 낱말이
 *     있거나 모르는 문장이면 아니라고 한다. T-SQL은 문장 사이에 구분자가 없어도 되므로 앞에서부터 한 문장씩 읽는다. 그 밖의 방언에서
 *     따옴표 안에 세미콜론이 있어도 아니라고 한다: 서버가 따옴표의 끝을 다르게 보면 뒤에 다른 문장이 있다.</li>
 *     <li>무엇이 코드인지는 {@link SQLReadOnlyCheck#getCodeTokens}로 정한다(문자열·주석·따옴표 이름은 방언의 읽기). 세션 밖을 바꾸는 {@code SET}은
 *     {@link SQLReadOnlyCheck#isWriting}이 안다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 721, docs/chromite/production-protection.md "무엇이 쓰기인가")
 * - 2026-12-29 {@link #isUseOnly}: 스크립트 작업이 첫 문장으로 DB를 정하는지 봄 (작업 1237, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 */
public final class SQLSessionStatementCheck {

    // All that may follow BEGIN when it starts a transaction (PostgreSQL, SQLite, MySQL): any other word starts a block
    private static final Set<String> BEGIN_WORDS = Set.of(
        "WORK", "TRANSACTION", "DEFERRED", "IMMEDIATE", "EXCLUSIVE", "CONCURRENT", "ISOLATION", "LEVEL", "READ", "WRITE", "ONLY", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "COMMITTED", "UNCOMMITTED", "REPEATABLE", "SERIALIZABLE", "SNAPSHOT", "NOT", "DEFERRABLE", ","); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$

    // END [WORK | TRANSACTION] [AND [NO] CHAIN] (PostgreSQL, SQLite) is COMMIT
    private static final Set<String> END_WORDS = Set.of("WORK", "TRANSACTION", "AND", "NO", "CHAIN"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    private static final Set<String> TSQL_TRANSACTION = Set.of("TRAN", "TRANSACTION"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> TSQL_WORK = Set.of("TRAN", "TRANSACTION", "WORK"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Set<String> TSQL_SWITCH_VALUES = Set.of("ON", "OFF"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> TSQL_ISOLATION_LEVELS = Set.of("SNAPSHOT", "SERIALIZABLE"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> TSQL_TRANSACTION_STATE = Set.of("@@TRANCOUNT", "XACT_STATE"); //$NON-NLS-1$ //$NON-NLS-2$

    private SQLSessionStatementCheck() {
    }

    /**
     * Whether every statement of the text the query sends only ends or steers the transaction or the session.
     *
     * @param syntaxManager of the data source ({@link SQLReadOnlyCheck#createSyntaxManager})
     */
    public static boolean isSessionOnly(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull SQLQuery query
    ) {
        SQLDialect dialect = dataSource.getSQLDialect();
        String text = SQLUtils.getExecutedText(dialect, query.getText());
        text = text.substring(dialect.getStatementPrefixLength(text));
        List<CodeToken> tokens = SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, text);
        Check check = new Check(dataSource, syntaxManager, text, tokens, SQLReadOnlyCheck.isTransactSql(dialect));
        if (!check.transactSql && check.hasHiddenSeparator()) {
            return false;
        }
        int i = 0;
        while (i < tokens.size()) {
            if (check.is(i, ";")) { //$NON-NLS-1$
                i++;
                continue;
            }
            int end = check.transactSql ? check.readTransactSqlStatement(i) : check.readStatement(i);
            if (end < 0) {
                return false;
            }
            i = end;
        }
        return !tokens.isEmpty();
    }

    /**
     * Whether the text the query sends is one {@code USE name} and nothing else but comments: after it the session is in that
     * database, or the statement failed. Not with a comment whose content only some servers run (MySQL {@code /*!}).
     */
    public static boolean isUseOnly(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        SQLDialect dialect = dataSource.getSQLDialect();
        String text = query.getText();
        if (!SQLUtils.getExecutedText(dialect, text).equals(text)) {
            return false;
        }
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        List<CodeToken> tokens = SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, text);
        Check check = new Check(dataSource, syntaxManager, text, tokens, SQLReadOnlyCheck.isTransactSql(dialect));
        int end = check.word(0).equals("USE") && !check.hasHiddenSeparator() ? check.readName(1) : -1; //$NON-NLS-1$
        return end > 0 && (end == tokens.size() || check.is(end, ";") && end + 1 == tokens.size()); //$NON-NLS-1$
    }

    /**
     * Reads the statements of one text. Each {@code read…} method takes the index of a token and gives the index after what
     * it read, or -1 for any other statement.
     */
    private record Check(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String text,
        @NotNull List<CodeToken> tokens,
        boolean transactSql
    ) {
        /** Up to the next semicolon: outside T-SQL two statements are never written without one. */
        private int readStatement(int from) {
            int end = from;
            while (end < tokens.size() && !is(end, ";")) { //$NON-NLS-1$
                end++;
            }
            return isSessionStatement(from, end) ? end : -1;
        }

        private boolean isSessionStatement(int from, int end) {
            return switch (word(from)) {
                // Also the forms for a prepared or in-doubt transaction: ending a transaction is never made harder
                case "COMMIT", "ROLLBACK", "SAVEPOINT", "RELEASE", "ABORT", "XA", "DISCARD" -> true; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
                case "BEGIN" -> areAll(from + 1, end, BEGIN_WORDS); //$NON-NLS-1$
                case "END" -> areAll(from + 1, end, END_WORDS); //$NON-NLS-1$
                case "START", "PREPARE" -> word(from + 1).equals("TRANSACTION"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                case "USE" -> !hasCall(from, end); //$NON-NLS-1$
                case "ALTER" -> word(from + 1).equals("SESSION") && !hasCall(from, end); //$NON-NLS-1$ //$NON-NLS-2$
                // SET GLOBAL, SET PASSWORD and RESET of a server state change more than the session. MariaDB SET STATEMENT
                // runs the statement after FOR, and a value can come from a function that writes
                case "SET" -> !word(from + 1).equals("STATEMENT") && !hasCall(from, end) && !isWriting(from, end); //$NON-NLS-1$ //$NON-NLS-2$
                case "RESET" -> !isWriting(from, end); //$NON-NLS-1$
                default -> false;
            };
        }

        private int readTransactSqlStatement(int from) {
            return switch (word(from)) {
                case "USE" -> readName(from + 1); //$NON-NLS-1$
                case "SET" -> readTransactSqlSet(from + 1); //$NON-NLS-1$
                case "SAVE" -> TSQL_TRANSACTION.contains(word(from + 1)) ? readName(from + 2) : -1; //$NON-NLS-1$
                case "BEGIN" -> { //$NON-NLS-1$
                    int next = word(from + 1).equals("DISTRIBUTED") ? from + 2 : from + 1; //$NON-NLS-1$
                    yield TSQL_TRANSACTION.contains(word(next)) ? readTransactionEnd(next + 1) : -1;
                }
                case "COMMIT", "ROLLBACK" -> readTransactionEnd(TSQL_WORK.contains(word(from + 1)) ? from + 2 : from + 1); //$NON-NLS-1$ //$NON-NLS-2$
                case "IF" -> readTransactionCondition(from + 1); //$NON-NLS-1$
                default -> -1;
            };
        }

        /** The transaction's name and options, both optional: {@code name WITH (DELAYED_DURABILITY = ON)}, {@code WITH MARK 'text'}. */
        private int readTransactionEnd(int from) {
            int i = readName(from);
            if (i < 0) {
                i = from;
            }
            if (word(i).equals("WITH") && is(i + 1, "(") && is(i + 3, "=") && is(i + 5, ")")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                return i + 6;
            }
            if (word(i).equals("WITH") && word(i + 1).equals("MARK")) { //$NON-NLS-1$ //$NON-NLS-2$
                return is(i + 2, SQLReadOnlyCheck.STRING_TOKEN_TEXT) ? i + 3 : i + 2;
            }
            return i;
        }

        /** {@code IF @@TRANCOUNT > 0 COMMIT}, {@code IF XACT_STATE() = -1 ROLLBACK}, also with the condition in parentheses. */
        private int readTransactionCondition(int from) {
            boolean parenthesis = is(from, "("); //$NON-NLS-1$
            int i = parenthesis ? from + 1 : from;
            if (!TSQL_TRANSACTION_STATE.contains(word(i))) {
                return -1;
            }
            i++;
            if (is(i, "(") && is(i + 1, ")")) { //$NON-NLS-1$ //$NON-NLS-2$
                i += 2;
            }
            int operator = i;
            while (is(i, "<") || is(i, ">") || is(i, "=") || is(i, "!")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                i++;
            }
            if (i == operator) {
                return -1;
            }
            i = readNumber(i);
            if (i < 0 || parenthesis && !is(i++, ")")) { //$NON-NLS-1$
                return -1;
            }
            String word = word(i);
            return word.equals("COMMIT") || word.equals("ROLLBACK") ? readTransactSqlStatement(i) : -1; //$NON-NLS-1$ //$NON-NLS-2$
        }

        /**
         * A session option: {@code SET NOCOUNT, XACT_ABORT ON}, {@code SET STATISTICS IO ON}, {@code SET IDENTITY_INSERT dbo.t ON},
         * {@code SET LOCK_TIMEOUT 1000}, {@code SET TRANSACTION ISOLATION LEVEL …}. A variable's {@code SET @v = …} is none.
         */
        private int readTransactSqlSet(int from) {
            if (word(from).equals("TRANSACTION")) { //$NON-NLS-1$
                if (!word(from + 1).equals("ISOLATION") || !word(from + 2).equals("LEVEL")) { //$NON-NLS-1$ //$NON-NLS-2$
                    return -1;
                }
                boolean oneWord = TSQL_ISOLATION_LEVELS.contains(word(from + 3));
                boolean twoWords = word(from + 3).equals("READ") && (word(from + 4).equals("COMMITTED") || word(from + 4).equals("UNCOMMITTED")) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    || word(from + 3).equals("REPEATABLE") && word(from + 4).equals("READ"); //$NON-NLS-1$ //$NON-NLS-2$
                return oneWord ? from + 4 : twoWords ? from + 5 : -1;
            }
            if (word(from).isEmpty() || word(from).startsWith("@")) { //$NON-NLS-1$
                return -1;
            }
            // The options up to ON or OFF; a statement after an option with another value never reads as more of them
            int i = from;
            while (i < tokens.size() && (tokens.get(i).name() || is(i, ",") || is(i, "."))) { //$NON-NLS-1$ //$NON-NLS-2$
                if (i > from && TSQL_SWITCH_VALUES.contains(word(i))) {
                    return i + 1;
                }
                if (i > from && !is(i, ",") && !is(i, ".") && isStatementWord(i)) { //$NON-NLS-1$ //$NON-NLS-2$
                    break;
                }
                i++;
            }
            int value = from + 1;
            int number = readNumber(value);
            if (number >= 0) {
                return number;
            }
            return is(value, SQLReadOnlyCheck.STRING_TOKEN_TEXT) ? value + 1 : readName(value);
        }

        // A number of one token per digit, with a sign or a hexadecimal value's letters
        private int readNumber(int from) {
            int i = is(from, "-") ? from + 1 : from; //$NON-NLS-1$
            int digits = i;
            while (i < tokens.size() && !tokens.get(i).name() && Character.isDigit(tokens.get(i).text().charAt(0))
                && (i == digits || tokens.get(i).start() == tokens.get(i - 1).end())) {
                i++;
            }
            if (i == digits) {
                return -1;
            }
            return i < tokens.size() && tokens.get(i).name() && !tokens.get(i).quoted() && tokens.get(i).start() == tokens.get(i - 1).end() ? i + 1 : i;
        }

        // A name that no reading of the server takes for the next statement: quoted, or no reserved word
        private int readName(int from) {
            return from < tokens.size() && tokens.get(from).name() && (tokens.get(from).quoted() || !isStatementWord(from)) ? from + 1 : -1;
        }

        private boolean isStatementWord(int i) {
            return !tokens.get(i).quoted() && dataSource.getSQLDialect().getKeywordType(tokens.get(i).text()) == DBPKeywordType.KEYWORD;
        }

        private boolean isWriting(int from, int end) {
            return SQLReadOnlyCheck.isWriting(dataSource, syntaxManager, new SQLQuery(dataSource, getText(from, end)));
        }

        @NotNull
        private String getText(int from, int end) {
            return text.substring(tokens.get(from).start(), tokens.get(end - 1).end());
        }

        private boolean hasCall(int from, int end) {
            for (int i = from + 1; i < end; i++) {
                if (is(i, "(") && tokens.get(i - 1).name()) { //$NON-NLS-1$
                    return true;
                }
            }
            return false;
        }

        // A string or a quoted name with a semicolon inside: to the server it may end before it (PostgreSQL E'\''), and a statement follows
        private boolean hasHiddenSeparator() {
            return tokens.stream().anyMatch(token -> (token.quoted() || token.text().equals(SQLReadOnlyCheck.STRING_TOKEN_TEXT))
                && text.substring(token.start(), token.end()).contains(";")); //$NON-NLS-1$
        }

        private boolean areAll(int from, int end, @NotNull Set<String> allowed) {
            for (int i = from; i < end; i++) {
                if (tokens.get(i).quoted() || !allowed.contains(tokens.get(i).text().toUpperCase(Locale.ENGLISH))) {
                    return false;
                }
            }
            return true;
        }

        // The key word at the index in upper case; empty for anything else and past the end
        @NotNull
        private String word(int i) {
            return i >= 0 && i < tokens.size() && tokens.get(i).name() && !tokens.get(i).quoted() ? tokens.get(i).text().toUpperCase(Locale.ENGLISH) : ""; //$NON-NLS-1$
        }

        private boolean is(int i, @NotNull String symbol) {
            return i < tokens.size() && !tokens.get(i).name() && tokens.get(i).text().equals(symbol);
        }
    }
}
