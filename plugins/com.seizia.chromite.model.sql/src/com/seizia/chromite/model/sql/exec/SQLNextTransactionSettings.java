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
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.qm.meta.QMMConnectionInfo;
import com.seizia.chromite.model.qm.meta.QMMStatementExecuteInfo;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.CodeToken;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Whether a session may hold settings that only its next transaction takes ({@code SET TRANSACTION …} of MySQL and MariaDB).
 *
 * 설계:
 * <ul>
 *     <li>MySQL·MariaDB의 범위 없는 {@code SET TRANSACTION}은 다음 트랜잭션 하나에만 듣는다. 앱이 그 사이에 테이블을 읽으면 그 읽기가 다음
 *     트랜잭션이 되어 설정을 써 버리고, 사용자의 문장은 설정 없이 실행된다(READ ONLY가 더는 막지 않는다).</li>
 *     <li>서버는 기다리는 설정이 있는지 알려 주지 않는다: {@code @@transaction_isolation}, {@code @@transaction_read_only}는 세션의 값
 *     그대로다. 그래서 앱이 그 세션에서 실행한 문장의 기록({@link QMMConnectionInfo#getExecutionStack})을 거꾸로 보고, 그런 설정을 둘 수 있는
 *     문장이 있으면 있다고 답한다. 기록이 없으면 알 수 없으므로 있다고 답한다.</li>
 *     <li>글에서 보이지 않는 것도 있다고 본다: 프로시저 호출, 동적 SQL, 서버가 실행하는 주석, 테이블을 읽지 않는 문장이 부르는 사용자 함수
 *     (MariaDB는 함수 안의 설정을 받는다).</li>
 *     <li>직접 입력한 COMMIT·ROLLBACK만 설정이 없어졌다는 근거로 본다. 열린 트랜잭션이 없어도 서버가 설정을 지운다. 테이블을 읽거나 바꾼
 *     문장은 근거가 아니고(트랜잭션 없는 엔진의 테이블은 설정을 쓰지 않는다), 드라이버의 커밋·롤백도 아니다(열린 트랜잭션이 없으면 서버에
 *     보내지 않는다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-27 기록에 없는 세션(Chromite Agent)도 문장마다 같은 규칙으로 판단하도록 문장 하나의 판단({@link #afterStatement})을 나눔 (작업 767)
 */
final class SQLNextTransactionSettings {

    private static final Set<String> VARIABLES = Set.of(
        "TRANSACTION_ISOLATION", "TRANSACTION_READ_ONLY", "TX_ISOLATION", "TX_READ_ONLY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    private static final Pattern CANDIDATE = Pattern.compile(
        "\\b(TRANSACTION|" + String.join("|", VARIABLES) + "|CALL|EXECUTE|LOCAL|CONSTRAINTS?)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Set<String> SCOPES = Set.of("SESSION", "GLOBAL", "LOCAL"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // The first words of statements that may read no table
    private static final Set<String> TABLELESS_HEADS = Set.of("SELECT", "SET", "DO", "VALUES"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    // Built-in functions of MySQL and MariaDB that SQLAffectedRowsQuery does not count on, common in such statements
    private static final Set<String> SESSION_FUNCTIONS = Set.of(
        "CONNECTION_ID", "CURRENT_USER", "DATABASE", "FOUND_ROWS", "LAST_INSERT_ID", "RAND", "ROW_COUNT", "SCHEMA", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "SESSION_USER", "SLEEP", "SYSTEM_USER", "USER", "UUID", "VERSION"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    private SQLNextTransactionSettings() {
    }

    /**
     * Reads only the app's record of the session's statements; false only when none of them may have left such a setting.
     */
    static boolean mayBePending(@NotNull DBCExecutionContext context) {
        QMMConnectionInfo connection = QMUtils.getCurrentConnection(context);
        if (connection == null) {
            return true;
        }
        DBPDataSource dataSource = context.getDataSource();
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        for (QMMStatementExecuteInfo exec = connection.getExecutionStack(); exec != null; exec = exec.getPrevious()) {
            String text = exec.getQueryString();
            if (text == null) {
                continue;
            }
            Boolean pending = afterStatement(dataSource, syntaxManager, text, exec.hasError(), exec.getStatement().getPurpose().isUser());
            if (pending != null) {
                return pending;
            }
        }
        return false;
    }

    /**
     * Whether a setting may wait after a statement; null when the statement tells nothing about it, so that what was before
     * it counts.
     */
    @Nullable
    static Boolean afterStatement(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String text,
        boolean failed,
        boolean user
    ) {
        if (!failed && isTransactionEnd(dataSource, syntaxManager, text)) {
            return false;
        }
        // Also after an error: a procedure or a block may have failed after the setting
        return maySet(dataSource, syntaxManager, text, user) ? true : null;
    }

    // COMMIT or ROLLBACK [WORK] alone: not to a savepoint, not AND CHAIN
    private static boolean isTransactionEnd(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String text
    ) {
        if (text.length() > 1000) {
            return false;
        }
        String upperText = text.toUpperCase(Locale.ENGLISH);
        if (!upperText.contains("COMMIT") && !upperText.contains("ROLLBACK")) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        List<String> words = SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, text).stream()
            .map(SQLNextTransactionSettings::word).filter(word -> !";".equals(word)).toList(); //$NON-NLS-1$
        return !words.isEmpty() && words.size() <= 2
            && ("COMMIT".equals(words.getFirst()) || "ROLLBACK".equals(words.getFirst())) //$NON-NLS-1$ //$NON-NLS-2$
            && (words.size() == 1 || "WORK".equals(words.get(1))); //$NON-NLS-1$
    }

    private static boolean maySet(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String text,
        boolean user
    ) {
        // The app's own statements call built-in functions only
        boolean mayCall = user && text.indexOf('(') >= 0;
        if (!mayCall && !CANDIDATE.matcher(text).find()) {
            return false;
        }
        SQLDialect dialect = dataSource.getSQLDialect();
        boolean mysql = dialect.getExecutableCommentPrefixes().length > 0;
        List<CodeToken> tokens = SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, text);
        if (!SQLAffectedRowsQuery.isPlainText(text, tokens, mysql)) {
            // The server may read it otherwise: only the words of the whole text count
            return CANDIDATE.matcher(text).find();
        }
        int start = 0;
        for (int i = 0; i <= tokens.size(); i++) {
            if (i == tokens.size() || isWord(tokens, i, ";")) { //$NON-NLS-1$
                List<CodeToken> statement = tokens.subList(start, i);
                if (setsTransaction(statement, mysql) || mayCall && callsUnknownWithoutTable(statement, dialect, mysql)) {
                    return true;
                }
                start = i + 1;
            }
        }
        return false;
    }

    private static boolean setsTransaction(@NotNull List<CodeToken> tokens, boolean mysql) {
        int set = -1;
        for (int i = 0; i < tokens.size(); i++) {
            String word = word(tokens.get(i));
            // The tokens keep the @@ of a system variable in its name
            if (set >= 0 && VARIABLES.contains(withoutAt(word))
                && !isScope(tokens, i - 1) && !(isWord(tokens, i - 1, ".") && isScope(tokens, i - 2))) { //$NON-NLS-1$
                return true;
            }
            if (!tokens.get(i).name() || tokens.get(i).quoted()) {
                continue;
            }
            switch (word) {
                case "SET" -> set = i; //$NON-NLS-1$
                case "CALL", "EXECUTE" -> { //$NON-NLS-1$ //$NON-NLS-2$
                    return true;
                }
                case "TRANSACTION" -> { //$NON-NLS-1$
                    if (set >= 0 && !(set == i - 2 && isScope(tokens, i - 1))) {
                        return true;
                    }
                }
                case "LOCAL", "CONSTRAINT", "CONSTRAINTS" -> { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    // PostgreSQL and its kin: for the current transaction. MySQL's LOCAL is SESSION
                    if (!mysql && set >= 0 && set == i - 1) {
                        return true;
                    }
                }
                default -> {
                    // No setting
                }
            }
        }
        return false;
    }

    // A function that is not built in, in a statement that reads no table: such a statement is no transaction, and what
    // the function sets stays
    private static boolean callsUnknownWithoutTable(@NotNull List<CodeToken> tokens, @NotNull SQLDialect dialect, boolean mysql) {
        if (tokens.isEmpty() || !TABLELESS_HEADS.contains(word(tokens.getFirst()))) {
            return false;
        }
        boolean call = false;
        int depth = 0;
        for (int i = 0; i < tokens.size(); i++) {
            CodeToken token = tokens.get(i);
            if (!token.name()) {
                depth += "(".equals(token.text()) ? 1 : ")".equals(token.text()) ? -1 : 0; //$NON-NLS-1$ //$NON-NLS-2$
                continue;
            }
            // Not the FROM of EXTRACT or TRIM, nor a subquery's: it may read no table
            if (depth == 0 && !token.quoted() && isWord(tokens, i, "FROM") //$NON-NLS-1$
                && !isWord(tokens, i + 1, "DUAL") && !isWord(tokens, i + 1, "(")) { //$NON-NLS-1$ //$NON-NLS-2$
                return false;
            }
            call |= isWord(tokens, i + 1, "(") //$NON-NLS-1$
                && (token.quoted() || isWord(tokens, i - 1, ".") || !isBuiltIn(token, tokens.get(i + 1), dialect, mysql)); //$NON-NLS-1$
        }
        return call;
    }

    private static boolean isBuiltIn(
        @NotNull CodeToken token,
        @NotNull CodeToken parenthesis,
        @NotNull SQLDialect dialect,
        boolean mysql
    ) {
        String word = word(token);
        // With a space before the parenthesis MySQL looks for a stored function first
        return SQLAffectedRowsQuery.isKeywordBeforeParenthesis(word)
            || token.end() == parenthesis.start()
            && (mysql && SESSION_FUNCTIONS.contains(word) || SQLAffectedRowsQuery.isBuiltInFunction(dialect, word, mysql));
    }

    private static boolean isScope(@NotNull List<CodeToken> tokens, int index) {
        return index >= 0 && SCOPES.contains(withoutAt(word(tokens.get(index))));
    }

    private static boolean isWord(@NotNull List<CodeToken> tokens, int index, @NotNull String word) {
        return index >= 0 && index < tokens.size() && word.equals(word(tokens.get(index)));
    }

    @NotNull
    private static String withoutAt(@NotNull String word) {
        return word.startsWith("@@") ? word.substring(2) : word; //$NON-NLS-1$
    }

    @NotNull
    private static String word(@NotNull CodeToken token) {
        return token.text().toUpperCase(Locale.ENGLISH);
    }
}
