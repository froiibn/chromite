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
package com.seizia.chromite.ext.mssql.model;

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCQueryTransformer;
import com.seizia.chromite.model.exec.DBCQueryTransformerExt;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.sql.SQLQuery;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Writes the row limit into the text of a SELECT as {@code TOP (n)}.
 *
 * 설계:
 * <ul>
 *     <li>드라이버의 행 수 제한은 {@code SET ROWCOUNT}가 된다. 이것은 문장이 부르는 함수 안의 문장까지 자르므로 값과 행이 오류 없이 달라진다.
 *     함수는 뷰와 계산된 열 안에도 있어 글만 보고는 알 수 없다. 그래서 늘 글에 제한을 쓴다.</li>
 *     <li>파서 대신 토큰을 본다. 글은 넣는 자리 말고는 그대로라 힌트와 주석이 남고, 파서가 모르는 문장에도 맞는다. 줄을 바꾸지 않으므로 서버가 알리는
 *     오류의 줄도 그대로다.</li>
 *     <li>제한이 행이 아닌 다른 것을 자르는 문장에는 넣지 않는다: 문장이 여럿인 배치, {@code FOR XML}과 {@code FOR JSON}, 변수에 넣는
 *     SELECT, {@code INTO}. 서버가 거절하는 {@code NEXT VALUE FOR}, 첫 SELECT만 자르게 되는 {@code UNION}, 자기 {@code TOP}이나
 *     {@code OFFSET}이 있는 문장도 그렇다. 확실하지 않으면 넣지 않는다. 읽는 쪽이 필요한 만큼만 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1475, docs/chromite/model-fixes.md "함수 안을 자르던 행 수 제한")
 */
final class SQLServerQueryTransformerLimit implements DBCQueryTransformer, DBCQueryTransformerExt {

    /**
     * Reserved words that stand in a SELECT only inside parentheses or not at all: another statement follows, or the rows are not
     * simply those of one SELECT.
     */
    private static final Set<String> OTHER_STATEMENT_WORDS = Set.of(
        "SELECT", "UNION", "EXCEPT", "INTERSECT", "INTO", "COMPUTE",
        "INSERT", "UPDATE", "DELETE", "TRUNCATE", "CREATE", "ALTER", "DROP", "BULK", "WRITETEXT", "UPDATETEXT", "READTEXT",
        "EXEC", "EXECUTE", "DECLARE", "SET", "IF", "ELSE", "WHILE", "BEGIN", "END", "BREAK", "CONTINUE", "GOTO", "RETURN",
        "PRINT", "RAISERROR", "WAITFOR", "USE", "GRANT", "REVOKE", "DENY", "REVERT", "SETUSER", "COMMIT", "ROLLBACK", "SAVE",
        "OPEN", "CLOSE", "DEALLOCATE", "BACKUP", "RESTORE", "DBCC", "KILL", "CHECKPOINT", "RECONFIGURE", "SHUTDOWN");

    private long offset;
    private long length;

    @Override
    public void setParameters(Object... parameters) {
        offset = ((Number) parameters[0]).longValue();
        length = ((Number) parameters[1]).longValue();
    }

    @Override
    public String transformQueryString(SQLQuery query) {
        String text = query.getText();
        int place = findPlace(text);
        if (place < 0) {
            return text;
        }
        // From the first row: the rows read before are passed over (transformStatement)
        String limit = " TOP (" + (offset + length) + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        boolean spaced = isSpace(text.charAt(place));
        return text.substring(0, place) + limit + (spaced ? "" : " ") + text.substring(place); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Override
    public void transformStatement(DBCStatement statement, int parameterIndex) throws DBCException {
        if (offset > 0) {
            statement.setLimit(offset, 0);
        }
    }

    @Override
    public boolean isApplicableTo(SQLQuery query) {
        return findPlace(query.getText()) >= 0;
    }

    /**
     * Where the limit goes; -1 when the text can't take one.
     */
    private static int findPlace(@NotNull String text) {
        Scanner scanner = new Scanner(text);
        List<Token> tokens = scanner.readTokens();
        if (tokens == null) {
            return -1;
        }
        int select = 0;
        while (select < tokens.size() && tokens.get(select).is(";")) { //$NON-NLS-1$
            select++;
        }
        if (select < tokens.size() && tokens.get(select).is("WITH")) { //$NON-NLS-1$
            // The queries of the WITH are in parentheses, so the first statement word here begins the statement
            while (select < tokens.size() && !tokens.get(select).is("MERGE") //$NON-NLS-1$
                && !OTHER_STATEMENT_WORDS.contains(tokens.get(select).text())) {
                select++;
            }
        }
        if (select >= tokens.size() || !tokens.get(select).is("SELECT")) { //$NON-NLS-1$
            return -1;
        }
        int first = select + 1;
        if (first < tokens.size() && (tokens.get(first).is("ALL") || tokens.get(first).is("DISTINCT"))) { //$NON-NLS-1$ //$NON-NLS-2$
            first++;
        }
        return canTakeTop(tokens, first) ? tokens.get(first - 1).end() : -1;
    }

    /**
     * @param first the token after SELECT, ALL or DISTINCT
     */
    private static boolean canTakeTop(@NotNull List<Token> tokens, int first) {
        if (first < tokens.size() && tokens.get(first).is("TOP")) { //$NON-NLS-1$
            return false;
        }
        boolean from = false;
        boolean ordered = false;
        for (int i = first; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            Token previous = tokens.get(i - 1);
            Token next = i + 1 < tokens.size() ? tokens.get(i + 1) : Token.NONE;
            if (OTHER_STATEMENT_WORDS.contains(token.text())) {
                return false;
            }
            switch (token.text()) {
                case ";" -> { //$NON-NLS-1$
                    if (tokens.subList(i, tokens.size()).stream().anyMatch(rest -> !rest.is(";"))) { //$NON-NLS-1$
                        return false;
                    }
                }
                case "MERGE" -> { //$NON-NLS-1$
                    // The join hint
                    if (!next.is("JOIN")) { //$NON-NLS-1$
                        return false;
                    }
                }
                case "FOR" -> { //$NON-NLS-1$
                    if (!next.is("SYSTEM_TIME")) { //$NON-NLS-1$
                        return false;
                    }
                }
                case "FROM" -> from = true; //$NON-NLS-1$
                case "ORDER" -> ordered = true; //$NON-NLS-1$
                case "OFFSET" -> { //$NON-NLS-1$
                    // Not a reserved word: it can be a column of the ORDER BY
                    if (ordered && previous.endsExpression()) {
                        return false;
                    }
                }
                default -> {
                    if (!from && token.text().startsWith("@") //$NON-NLS-1$
                        && (i == first || previous.is(",")) && isAssignment(tokens, i + 1)) { //$NON-NLS-1$
                        return false;
                    }
                }
            }
        }
        // Without FROM there is one row
        return from;
    }

    private static boolean isAssignment(@NotNull List<Token> tokens, int index) {
        // Also with an operator: @a += 1
        return index < tokens.size() && (tokens.get(index).is("=") //$NON-NLS-1$
            || tokens.get(index).text().matches("[-+*/%&|^]") //$NON-NLS-1$
                && index + 1 < tokens.size() && tokens.get(index + 1).is("=")); //$NON-NLS-1$
    }

    /**
     * @param text a word in upper case, a number, or one character; empty for a quoted name and a string
     */
    private record Token(@NotNull String text, int end) {
        static final Token NONE = new Token("", 0); //$NON-NLS-1$

        boolean is(@NotNull String other) {
            return text.equals(other);
        }

        boolean endsExpression() {
            return text.isEmpty() || is(")") || !is("BY") && isWordPart(text.charAt(0)); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * What SQL Server takes as white space. {@link Character#isWhitespace} leaves out the no-break spaces, which text pasted from
     * a web page has, and most control characters.
     */
    private static boolean isSpace(char c) {
        return c > 0 && c <= ' ' || c == '\u0085' || c == '\u00A0' || c == '\u1680' || c >= '\u2000' && c <= '\u200B'
            || c == '\u2028' || c == '\u2029' || c == '\u202F' || c == '\u205F' || c == '\u3000';
    }

    private static boolean isWordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '@' || c == '#' || c == '$'
            || Character.getType(c) == Character.NON_SPACING_MARK || Character.isSurrogate(c);
    }

    /**
     * Reads the tokens outside parentheses and CASE expressions.
     */
    private static final class Scanner {
        private final String text;
        private final List<Token> tokens = new ArrayList<>();
        // The last two words, at any depth
        private String previousWord = ""; //$NON-NLS-1$
        private String wordBefore = ""; //$NON-NLS-1$

        Scanner(@NotNull String text) {
            this.text = text;
        }

        /**
         * @return null for a text that can't take a limit whatever its other tokens are
         */
        @Nullable
        List<Token> readTokens() {
            int depth = 0;
            int cases = 0;
            int position = 0;
            while (position < text.length()) {
                int start = position;
                char c = text.charAt(start);
                if (isSpace(c)) {
                    position++;
                    continue;
                }
                if (text.startsWith("--", start)) { //$NON-NLS-1$
                    position = skipLine(start);
                    continue;
                }
                if (text.startsWith("/*", start)) { //$NON-NLS-1$
                    position = skipComment(start);
                    continue;
                }
                String token;
                if (c == '\'' || c == '"' || c == '[') {
                    position = skipQuoted(start, c == '[' ? ']' : c);
                    token = ""; //$NON-NLS-1$
                } else if (isWordPart(c)) {
                    while (position < text.length() && isWordPart(text.charAt(position))) {
                        position++;
                    }
                    token = text.substring(start, position).toUpperCase(Locale.ENGLISH);
                } else if (c > '~') {
                    // No sign of T-SQL: the server may read the text in another way
                    return null;
                } else {
                    position++;
                    token = String.valueOf(c);
                }
                if (isRefusedWith(token)) {
                    return null;
                }
                if (token.equals(")")) { //$NON-NLS-1$
                    depth--;
                }
                if (token.equals("CASE")) { //$NON-NLS-1$
                    cases++;
                } else if (token.equals("END") && cases > 0) { //$NON-NLS-1$
                    cases--;
                    // For what follows the CASE is an expression
                    token = ""; //$NON-NLS-1$
                }
                if (depth == 0 && cases == 0) {
                    tokens.add(new Token(token, position));
                }
                if (token.equals("(")) { //$NON-NLS-1$
                    depth++;
                }
            }
            return tokens;
        }

        /**
         * NEXT VALUE FOR can't stand with a limit, and the plan of the hint USE PLAN doesn't fit the text with one.
         */
        private boolean isRefusedWith(@NotNull String token) {
            boolean refused = token.equals("FOR") && previousWord.equals("VALUE") && wordBefore.equals("NEXT") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                || token.equals("PLAN") && previousWord.equals("USE"); //$NON-NLS-1$ //$NON-NLS-2$
            wordBefore = previousWord;
            previousWord = token;
            return refused;
        }

        private int skipLine(int start) {
            int end = start;
            while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
                end++;
            }
            return end;
        }

        private int skipComment(int start) {
            // Comments nest in T-SQL
            int depth = 0;
            int position = start;
            while (position < text.length()) {
                if (text.startsWith("/*", position)) { //$NON-NLS-1$
                    depth++;
                    position += 2;
                } else if (text.startsWith("*/", position)) { //$NON-NLS-1$
                    position += 2;
                    if (--depth == 0) {
                        return position;
                    }
                } else {
                    position++;
                }
            }
            return position;
        }

        private int skipQuoted(int start, char end) {
            int position = start + 1;
            while (position < text.length()) {
                if (text.charAt(position) == end) {
                    // Doubled, it is a part of the name or the string
                    if (position + 1 < text.length() && text.charAt(position + 1) == end) {
                        position++;
                    } else {
                        return position + 1;
                    }
                }
                position++;
            }
            return position;
        }
    }
}
