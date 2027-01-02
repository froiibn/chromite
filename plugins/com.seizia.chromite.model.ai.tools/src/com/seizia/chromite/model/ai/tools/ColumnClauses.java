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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The type and the default value of a column, as the calls of the DDL tools give them.
 *
 * 설계: 형식과 기본값은 이름과 달리 따옴표로 쌀 수 없어서 글 그대로 문장에 들어간다. 그래서 형식은 형식 하나, 기본값은 식 하나일 때만 받는다. 열의 다른 성질은 도구의 다른
 * 인자(nullable, identity, primaryKey)가 정한다.
 * <ul>
 *     <li>형식: 이름 하나 뒤에는 형식의 일부인 낱말만 온다. 형식 이름의 목록은 두지 않는다: DB마다 다르고 사용자가 만든 형식도 있다.</li>
 *     <li>기본값: 식을 끝까지 해석하지 않는다. 괄호 밖에서 값과 연산자가 번갈아 나오는지만 본다. 괄호 안은 서버가 식으로만 읽으므로 짝이 맞으면 된다.</li>
 *     <li>문자열이 끝나는 자리가 세션의 설정이나 DB에 따라 다르면 모든 방법으로 읽어 모두 식 하나여야 한다({@link SqlReadings}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1447, docs/chromite/ai-agent.md "문장에 들어가는 이름과 글"). 형식 검사는 {@link AgentNames}에서 옮김
 */
final class ColumnClauses {

    private static final Pattern TYPE = Pattern.compile(
        "(?i)[a-z][a-z0-9_ ]{0,60}(\\(\\s*(\\d+( (char|byte))?|max)\\s*(,\\s*\\d+\\s*)?\\))?(\\s*\\[\\])?( (unsigned|zerofill|with(out)? time zone|varying|character set \\w+|collate \\w+))*");
    private static final Pattern TYPE_DIGITS = Pattern.compile("\\([^)]*\\)|\\[\\]");
    // The name after them can be any word
    private static final Pattern TYPE_NAMED = Pattern.compile("(?i)\\b(character set|charset|collate) +\\w+");
    private static final Pattern TYPE_NULL = Pattern.compile("(?i) (not +)?null$");

    // What can stand behind the first word of a type
    private static final Set<String> TYPE_WORDS = Set.of(
        "VARYING", "PRECISION", "LARGE", "OBJECT", "UNSIGNED", "SIGNED", "ZEROFILL", "BINARY", "BYTE", "ASCII", "UNICODE", "BIT", "RAW",
        "CHAR", "CHARACTER", "VARCHAR", "NCHAR", "NVARCHAR", "VARBINARY", "TEXT", "BLOB",
        "INT", "INTEGER", "BIG", "SMALL", "TINYINT", "SMALLINT", "BIGINT", "DOUBLE", "FLOAT",
        "WITH", "WITHOUT", "LOCAL", "TIME", "ZONE", "YEAR", "MONTH", "DAY", "HOUR", "MINUTE", "SECOND", "FRACTION", "TO",
        "FOR", "DATA", "SBCS", "MIXED");
    // Words with which a column goes on, or a change of it begins, where its type may be missing
    private static final Set<String> NO_TYPES = Set.of(
        "AS", "FOR", "GENERATED", "CONSTRAINT", "PRIMARY", "UNIQUE", "FOREIGN", "REFERENCES", "CHECK", "KEY", "INDEX", "DEFAULT", "NOT", "NULL",
        "COLLATE", "COMMENT", "IDENTITY", "AUTO_INCREMENT", "AUTOINCREMENT", "USING", "SET", "ADD", "DROP", "FIRST", "AFTER", "ON", "LIKE",
        "VISIBLE", "INVISIBLE", "VIRTUAL", "STORED", "PERSISTED", "ENCRYPT", "DECRYPT", "ENABLE", "DISABLE", "MASKED", "SPARSE", "ROWGUIDCOL");

    private static final Set<String> SIGNS_BEFORE_VALUE = Set.of("+", "-", "~", "@", "$", ".");
    private static final Set<String> OPERATORS = Set.of("+", "-", "*", "/", "%", "|", "&", "^", "<", ">", "=", "!", "~");
    private static final Set<String> CURRENT = Set.of("DATE", "TIME", "TIMESTAMP", "USER", "SCHEMA", "TIMEZONE");
    private static final Set<String> INTERVAL_UNITS = Set.of(
        "YEAR", "MONTH", "WEEK", "DAY", "HOUR", "MINUTE", "SECOND", "MICROSECOND", "QUARTER", "TO");
    private static final Set<String> NOW = Set.of("CURRENT_TIMESTAMP", "NOW", "LOCALTIME", "LOCALTIMESTAMP");

    private ColumnClauses() {
    }

    /**
     * A type name with its length or precision and the words that belong to a type, also NULL or NOT NULL behind it.
     */
    @NotNull
    static String checkType(@NotNull String type) throws AIToolArgumentException {
        String text = type.strip();
        if (!TYPE.matcher(text).matches() || !isOneType(text)) {
            throw new AIToolArgumentException("Unsupported column type '" + type + "'. Give the type only, such as varchar(40): " +
                "nullable, default, identity and primaryKey have arguments of their own, and runSql does the rest");
        }
        return text;
    }

    private static boolean isOneType(@NotNull String text) {
        String words = TYPE_DIGITS.matcher(TYPE_NULL.matcher(text).replaceFirst("")).replaceAll(" ");
        String[] names = TYPE_NAMED.matcher(words).replaceAll(" ").strip().toUpperCase(Locale.ROOT).split(" +");
        return !NO_TYPES.contains(names[0]) && Arrays.stream(names).skip(1).allMatch(TYPE_WORDS::contains);
    }

    /**
     * One value or expression.
     */
    @NotNull
    static String checkDefault(@NotNull DBPDataSource dataSource, @NotNull String expression) throws AIToolArgumentException {
        String text = expression.strip();
        if (text.contains(";") || text.contains("--") || text.contains("/*")) {
            throw new AIToolArgumentException("Default expression must not contain ';' or comments");
        }
        // Only a statement has readings. The last word stands for the rest of the real one: no quote or comment may take it in
        String rest = "x";
        while (text.contains(rest)) {
            rest += "x";
        }
        String lastWord = rest;
        SqlReadings readings = SqlReadings.of(SqlReadings.Server.of(dataSource), "SELECT " + text + " " + lastWord);
        if (readings.refusal() != null) {
            throw new AIToolArgumentException("The default can't be read: " + readings.refusal());
        }
        if (readings.open() || readings.tokens().stream().anyMatch(tokens -> !tokens.getLast().text().equals(lastWord))) {
            throw new AIToolArgumentException("Where the default '" + text + "' ends depends on the database or its settings. Inside a " +
                "text, write a quote twice, and no backslash before a quote; outside it, no mark that starts a comment");
        }
        DbFamily family = DbFamily.of(dataSource.getContainer());
        for (List<SqlReadings.Token> tokens : readings.tokens()) {
            if (!new Default(tokens.subList(1, tokens.size() - 1), family).isOneValue()) {
                throw new AIToolArgumentException("The default '" + text + "' is not one value. Give a literal, a function call or an " +
                    "expression in parentheses; the other properties of a column have arguments of their own");
            }
        }
        return text;
    }

    /**
     * One reading of a default.
     */
    private record Default(@NotNull List<SqlReadings.Token> tokens, @NotNull DbFamily family) {

        private boolean isOneValue() {
            if (tokens.stream().anyMatch(token -> token.is(";"))) {
                return false;
            }
            int i = family == DbFamily.ORACLE ? skipOnNull() : 0;
            while (true) {
                while (i < tokens.size() && isIn(i, SIGNS_BEFORE_VALUE)) {
                    i++;
                }
                i = skipCasts(skipValue(i));
                if (i < 0) {
                    return false;
                }
                if (i == tokens.size() || i + 2 == tokens.size() && (are(i, "AT", "LOCAL") || family == DbFamily.SQLSERVER && are(i, "WITH", "VALUES"))) {
                    return true;
                }
                if (are(i, "AT", "TIME", "ZONE")) {
                    i += 3;
                    continue;
                }
                if (AgentNames.isMySQL(family) && are(i, "ON", "UPDATE") && isIn(i + 2, NOW)) {
                    // A part of the default there
                    return skipParentheses(i + 3) == tokens.size();
                }
                int operator = i;
                while (i < tokens.size() && isIn(i, OPERATORS)) {
                    i++;
                }
                if (i == operator) {
                    return false;
                }
            }
        }

        // DEFAULT ON NULL [FOR INSERT ONLY | FOR INSERT AND UPDATE] value
        private int skipOnNull() {
            if (!are(0, "ON", "NULL")) {
                return 0;
            }
            return are(2, "FOR", "INSERT", "ONLY") ? 5 : are(2, "FOR", "INSERT", "AND", "UPDATE") ? 6 : 2;
        }

        /**
         * @return the place behind a literal, a name, a call or parentheses, or -1
         */
        private int skipValue(int i) {
            if (i >= tokens.size()) {
                return -1;
            }
            if (isIn(i, Set.of("("))) {
                int end = skipParentheses(i);
                return end == i ? -1 : end;
            }
            if (is(i, SqlReadings.Kind.STRING)) {
                int end = i;
                while (is(end, SqlReadings.Kind.STRING)) {
                    end++;
                }
                return end;
            }
            if (!tokens.get(i).isName()) {
                return -1;
            }
            if (Character.isDigit(tokens.get(i).text().isEmpty() ? ' ' : tokens.get(i).text().charAt(0)) && is(i, SqlReadings.Kind.WORD)) {
                return i + 1;
            }
            if (are(i, "INTERVAL")) {
                int end = skipInterval(i + 1);
                if (end > 0) {
                    return end;
                }
            }
            if (are(i, "CURRENT") && isIn(i + 1, CURRENT)) {
                return skipParentheses(i + 2);
            }
            int end = skipName(are(i, "NEXT", "VALUE", "FOR") || are(i, "PREVIOUS", "VALUE", "FOR") ? i + 3 : i);
            if (end < 0) {
                return -1;
            }
            // DATE '…', N'…'
            return is(end, SqlReadings.Kind.STRING) ? end + 1 : skipBrackets(skipParentheses(end));
        }

        // '1' DAY, '1-2' YEAR TO MONTH, 1 DAY
        private int skipInterval(int i) {
            int end = is(i, SqlReadings.Kind.STRING) ? i + 1 : skipParentheses(i);
            if (end == i && is(i, SqlReadings.Kind.WORD) && Character.isDigit(tokens.get(i).text().charAt(0))) {
                end++;
            }
            if (end == i) {
                return -1;
            }
            while (isIn(end, INTERVAL_UNITS)) {
                end = skipParentheses(end + 1);
            }
            return end;
        }

        private int skipName(int i) {
            int end = i;
            while (true) {
                if (end >= tokens.size() || !tokens.get(end).isName()) {
                    return -1;
                }
                end++;
                if (!isIn(end, Set.of("."))) {
                    return end;
                }
                end++;
            }
        }

        // value::type::type
        private int skipCasts(int i) {
            int end = i;
            while (end > 0 && are(end, ":", ":")) {
                end = skipName(end + 2);
                if (end < 0) {
                    return -1;
                }
                while (are(end, "VARYING") || are(end, "PRECISION")) {
                    end++;
                }
                end = skipParentheses(end);
                if (are(end, "WITH", "TIME", "ZONE") || are(end, "WITHOUT", "TIME", "ZONE")) {
                    end += 3;
                }
                end = skipBrackets(end);
            }
            return end;
        }

        private int skipBrackets(int i) {
            int end = i;
            while (end > 0 && isIn(end, Set.of("["))) {
                int next = skip(end, "[", "]");
                if (next < 0) {
                    return -1;
                }
                end = next;
            }
            return end;
        }

        /**
         * @return the same place without parentheses there, -1 if they have no end
         */
        private int skipParentheses(int i) {
            return isIn(i, Set.of("(")) ? skip(i, "(", ")") : i;
        }

        private int skip(int i, @NotNull String open, @NotNull String close) {
            int depth = 0;
            for (int k = i; k < tokens.size(); k++) {
                if (tokens.get(k).is(open)) {
                    depth++;
                } else if (tokens.get(k).is(close) && --depth == 0) {
                    return k + 1;
                }
            }
            return -1;
        }

        private boolean is(int i, @NotNull SqlReadings.Kind kind) {
            return i >= 0 && i < tokens.size() && tokens.get(i).kind() == kind;
        }

        private boolean isIn(int i, @NotNull Set<String> words) {
            return (is(i, SqlReadings.Kind.WORD) || is(i, SqlReadings.Kind.SIGN))
                && words.contains(tokens.get(i).text().toUpperCase(Locale.ROOT));
        }

        private boolean are(int i, @NotNull String... words) {
            for (int k = 0; k < words.length; k++) {
                if (!isIn(i + k, Set.of(words[k]))) {
                    return false;
                }
            }
            return true;
        }
    }
}
