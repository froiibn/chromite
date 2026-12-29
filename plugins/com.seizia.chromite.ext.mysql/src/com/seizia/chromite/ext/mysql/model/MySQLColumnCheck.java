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
package com.seizia.chromite.ext.mysql.model;

import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The CHECK in the definition of a MariaDB column. MODIFY COLUMN and CHANGE drop it without a word if they don't repeat it.
 *
 * 설계: {@code information_schema.CHECK_CONSTRAINTS}가 아니라 {@code SHOW CREATE TABLE}에서 읽는다. 그 뷰는 {@code RENAME COLUMN} 뒤에도 옛 열 이름으로
 * CHECK를 알려 주므로 어느 열의 것인지 알 수 없다. 서버가 쓰는 글은 세션의 설정에 따라 다르므로(ANSI_QUOTES, sql_quote_show_create) 읽는 문장에서만
 * 설정을 정한다. 그러면 이름은 늘 역따옴표, 글자는 늘 작은따옴표 안에 있다. MySQL에는 열의 CHECK가 없다: 테이블의 CHECK가 되고 MODIFY 뒤에도 남는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1149, docs/chromite/mariadb-column-check.md)
 */
public final class MySQLColumnCheck {

    private static final int ERROR_NO_SUCH_TABLE = 1146;

    // A name, a text, a comment, a word or one character. Possessive: a greedy group recurses once for every escape
    private static final Pattern TOKEN = Pattern.compile(
        "`[^`]*+(?:``[^`]*+)*+`|'[^'\\\\]*+(?:(?:\\\\.|'')[^'\\\\]*+)*+'|/\\*.*?\\*/|\\w++|\\S", Pattern.DOTALL); //$NON-NLS-1$

    private final String expression;

    private MySQLColumnCheck(@NotNull String expression) {
        this.expression = expression;
    }

    /**
     * Reads the definition of a column.
     *
     * @return null if the server has no such column
     */
    @Nullable
    public static MySQLColumnCheck read(
        @NotNull JDBCSession session,
        @NotNull String schemaName,
        @NotNull String tableName,
        @NotNull String columnName
    ) throws SQLException {
        try (JDBCPreparedStatement statement = session.prepareStatement(
            "SET STATEMENT sql_mode='', sql_quote_show_create=1 FOR SHOW CREATE TABLE " + //$NON-NLS-1$
                MySQLUtils.quoteName(schemaName) + "." + MySQLUtils.quoteName(tableName))) { //$NON-NLS-1$
            // Not executeQuery: a driver may refuse it for a statement that starts with SET
            if (statement.execute()) {
                try (JDBCResultSet result = statement.getResultSet()) {
                    String text = result.next() ? result.getString(2) : null;
                    return text == null ? null : find(text, columnName);
                }
            }
            return null;
        } catch (SQLException e) {
            if (e.getErrorCode() == ERROR_NO_SUCH_TABLE) {
                return null;
            }
            throw e;
        }
    }

    /**
     * Finds the column among the definitions in the outer parentheses. It starts with its name; those of keys and constraints
     * start with a word.
     */
    @Nullable
    private static MySQLColumnCheck find(@NotNull String text, @NotNull String columnName) {
        int depth = 0;
        int start = -1;
        boolean first = false;
        boolean found = false;
        boolean check = false;
        for (Matcher token = TOKEN.matcher(text); token.find(); ) {
            switch (token.group()) {
                case "(" -> { //$NON-NLS-1$
                    depth++;
                    first = depth == 1;
                    if (check) {
                        start = token.end();
                        check = false;
                    }
                }
                case ")" -> { //$NON-NLS-1$
                    depth--;
                    if (start >= 0 && depth == 1) {
                        return new MySQLColumnCheck(text.substring(start, token.start()));
                    }
                    if (depth == 0) {
                        return found ? new MySQLColumnCheck("") : null; //$NON-NLS-1$
                    }
                }
                case "," -> { //$NON-NLS-1$
                    if (depth == 1) {
                        if (found) {
                            return new MySQLColumnCheck(""); //$NON-NLS-1$
                        }
                        first = true;
                    }
                }
                default -> {
                    if (first) {
                        found = isName(token.group(), columnName);
                        first = false;
                    } else {
                        check = found && depth == 1 && token.group().equalsIgnoreCase("CHECK"); //$NON-NLS-1$
                    }
                }
            }
        }
        // The text ends inside a definition
        return null;
    }

    private static boolean isName(@NotNull String token, @NotNull String name) {
        return token.equalsIgnoreCase(MySQLUtils.quoteName(name));
    }

    /**
     * The condition as the server writes it, empty for a column without a CHECK.
     */
    @NotNull
    public String getExpression() {
        return expression;
    }

    /**
     * What a statement has to repeat after the rest of the column's definition, empty for a column without a CHECK.
     */
    @NotNull
    public String getClause() {
        return getClause(expression);
    }

    @NotNull
    public static String getClause(@NotNull String expression) {
        return expression.isEmpty() ? "" : " CHECK (" + expression + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Whether the CHECK reads another column too.
     */
    public boolean isOtherColumnUsed(@NotNull String columnName) {
        return TOKEN.matcher(expression).results().anyMatch(token -> token.group().startsWith("`") && !isName(token.group(), columnName)); //$NON-NLS-1$
    }

    /**
     * The CHECK of the column under its new name. The server refuses the old one in the statement that renames it.
     */
    @NotNull
    public MySQLColumnCheck rename(@NotNull String columnName, @NotNull String newName) {
        return new MySQLColumnCheck(TOKEN.matcher(expression).replaceAll(token ->
            Matcher.quoteReplacement(isName(token.group(), columnName) ? MySQLUtils.quoteName(newName) : token.group())));
    }
}
