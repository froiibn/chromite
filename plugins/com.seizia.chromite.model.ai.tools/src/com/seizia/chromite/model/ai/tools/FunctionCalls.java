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

import com.seizia.chromite.model.ai.tools.SqlReadings.Kind;
import com.seizia.chromite.model.ai.tools.SqlReadings.Server;
import com.seizia.chromite.model.ai.tools.SqlReadings.Token;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Finds what a query calls or reads that is not known to only read the database: a function that is not listed
 * ({@link ReadFunctions}, {@link ServerReadFunctions}), or a file, a location or another server in FROM.
 *
 * 설계(docs/chromite/ai-agent.md "읽기에서 부를 수 있는 함수"):
 * <ul>
 *     <li>JSQLParser의 나무가 아니라 토큰을 본다. 이름 뒤에 여는 괄호가 오면 호출이고, 아닌 것(키워드, 형식, 별칭의 열 목록)만 골라 뺀다.
 *     나무에서는 새 문법의 마디를 빠뜨리면 호출이 보이지 않지만, 여기서는 모르는 모양이 호출로 남아 묻게 된다.</li>
 *     <li>서버가 글을 읽는 방법은 여럿이라 모두 해 본다({@link SqlReadings}). 다섯 서버는 규칙을 아니 그 서버의 읽기만 본다.</li>
 *     <li>어느 방법으로든 문장이 하나 더 보이면 읽기가 아니다. H2는 {@code //} 주석 뒤의 문장을 실행하는데 방언의 토큰화는 그것을 문자열로 본다.</li>
 *     <li>키워드는 어느 DB에서는 이름이다({@code FROM t start, 'x.csv'}). 그래서 낱말은 되도록 묻는 쪽으로만 쓴다: 절을 끝내는 낱말을 믿지
 *     않고, FROM 뒤에 쉼표가 오면 SELECT가 새로 시작할 때까지 테이블 자리로 본다. 호출이 아니라고 보는 낱말도 앞에 오는 것까지 맞아야 한다.</li>
 *     <li>스키마를 붙였거나 따옴표로 감싼 이름은 목록에 있어도 묻는다: 사용자가 만든 함수일 수 있다. 다섯 서버의 시스템 스키마는 예외다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1121)
 * - 2026-12-28 다섯 서버의 읽기 판정도 {@link #hidesStatement}를 씀 (작업 1129, docs/chromite/ai-agent.md "숨은 문장")
 * - 2026-12-28 다섯 서버의 함수도 봄 (작업 1121, docs/chromite/ai-agent.md "다섯 서버의 함수")
 */
final class FunctionCalls {

    static final String EXECUTED_COMMENT_REASON = "it has a comment that the server may run as part of it (/*! ... */)";

    static final String HIDDEN_STATEMENT_REASON =
        "databases read its comments or quotes differently, and one of them may find another statement in it";

    static final String OTHER_SERVER_REASON = "it reads from another server";

    // A comment whose content some servers run
    private static final Pattern EXECUTED_COMMENT = Pattern.compile("/\\*M?!", Pattern.CASE_INSENSITIVE);

    private static final Pattern FILE_NAME = Pattern.compile(
        "(?is).*\\.(csv|tsv|json|jsonl|ndjson|geojson|parquet|avro|orc|arrow|feather|vortex|lance|sas7bdat|xpt|ya?ml|xlsx?|shp|gpkg|fgb|kml)" +
            "(\\.(gz|zst|bz2|xz|snappy))?");
    // Spark reads parquet.`/path` as a file wherever a table stands
    private static final Set<String> PATH_FORMATS = Set.of(
        "PARQUET", "CSV", "JSON", "ORC", "TEXT", "AVRO", "DELTA", "ICEBERG", "BINARYFILE");

    // The words before '(' that are not a function: databases reserve them, so that no function can have such a name
    private static final Set<String> RESERVED = Set.of((
        "SELECT DISTINCT ALL ANY SOME FROM JOIN WHERE HAVING ON USING BY WITH AS IN EXISTS NOT AND OR BETWEEN LIKE IS CASE WHEN THEN ELSE " +
            "UNION EXCEPT INTERSECT VALUES LATERAL TABLE ROW ARRAY INTERVAL GROUP").split(" "));
    // The words that are an operator or a clause after a value or a name, and may be a function's name elsewhere
    private static final Set<String> AFTER_OPERAND = Set.of((
        "XOR ILIKE RLIKE REGEXP ESCAPE DIV MINUS LIMIT OFFSET FETCH QUALIFY PIVOT UNPIVOT TABLESAMPLE FOR OVER FILTER PARTITION COLUMNS")
        .split(" "));
    // Other words that a value follows, so that what comes next is no operator
    private static final Set<String> BEFORE_VALUE = Set.of(
        "GLOB", "MATCH", "SIMILAR", "TO", "OVERLAPS", "COLLATE", "MOD", "PRIOR", "CONNECT_BY_ROOT", "SEPARATOR", "DEFAULT", "RECURSIVE", "RETURNING",
        "APPLY", "DISTINCTROW", "UNIQUE", "OPERATOR", "SOUNDS", "OF", "UNTIL");
    // The functions with a type among their arguments: CONVERT(x, VARCHAR(20))
    private static final Set<String> TYPE_ARGUMENTS = Set.of("CONVERT", "TRY_CONVERT");
    private static final Set<String> TYPES_WITH_LENGTH = Set.of(
        "CHAR", "CHARACTER", "VARCHAR", "NCHAR", "NVARCHAR", "BINARY", "VARBINARY", "DECIMAL", "NUMERIC", "NUMBER", "FLOAT", "TIME", "TIMESTAMP",
        "DATETIME2", "DATETIMEOFFSET");
    // The functions with a FROM among their arguments: EXTRACT(DAY FROM x)
    private static final Set<String> FROM_ARGUMENTS = Set.of("EXTRACT", "TRIM", "SUBSTRING", "OVERLAY");
    // The commands that name a table as FROM does
    private static final Set<String> TABLE_COMMANDS = Set.of("SHOW", "DESCRIBE", "DESC", "SUMMARIZE", "PIVOT", "UNPIVOT");
    // The words between FROM, JOIN or a comma and the table
    private static final Set<String> BEFORE_TABLE = Set.of(
        "LATERAL", "ONLY", "VIEW", "OUTER", "TABLE", "FROM", "JOIN", "APPLY", "SHOW", "DESCRIBE", "DESC", "SUMMARIZE", "PIVOT", "UNPIVOT");

    /**
     * One level of parentheses and what may come next in it.
     */
    private static final class Level {
        private boolean select;
        // After WITH and before its query: names with columns stand here
        private boolean commonTables;
        // A comma may be followed by a table
        private boolean from;
        // After BY: a comma may also be followed by a value
        private boolean by;
        private boolean tableNext;
        // A table has just been read
        private boolean aliasNext;
        // The table just read ended with a parenthesis: an alias with its columns can't be a call
        private boolean columnsNext;
        private boolean rows;
        private int tokens;
        // The upper-case name before the parentheses when they hold its arguments or columns, else null
        private final String call;
        // These parentheses stand for a table of the level above
        private final boolean table;

        private Level(@Nullable String call, boolean table, boolean tableNext) {
            this.call = call;
            this.table = table;
            this.from = tableNext;
            this.tableNext = tableNext;
        }

        private void setTableNext() {
            from = true;
            tableNext = true;
            aliasNext = false;
            columnsNext = false;
        }

        private void setOther() {
            tableNext = false;
            aliasNext = false;
            columnsNext = false;
        }
    }

    private FunctionCalls() {
    }

    /**
     * Whether the text has a comment whose content MySQL, MariaDB and databases like them run as part of the statement. Its
     * parts can stand in several comments, so no reading of the text around them proves anything.
     */
    static boolean hasExecutedComment(@NotNull String sql) {
        return EXECUTED_COMMENT.matcher(sql).find();
    }

    /**
     * The reason why the query is not known to only read the database, as the end of a sentence about it, or null.
     *
     * @param readings of a server that is not known, without a refusal
     */
    @Nullable
    static String findUnlisted(@NotNull ReadFunctions.Lists lists, @NotNull SqlReadings readings) {
        return findUnlisted(Server.ANY, lists, readings);
    }

    /**
     * As {@link #findUnlisted(ReadFunctions.Lists, SqlReadings)} for a server whose rules and functions are known
     * ({@link ServerReadFunctions}). None of them reads a file for the name of a table.
     *
     * @param readings the server's own, without a refusal
     */
    @Nullable
    static String findUnlisted(@NotNull Server server, @NotNull SqlReadings readings) {
        return findUnlisted(server, null, readings);
    }

    @Nullable
    private static String findUnlisted(@NotNull Server server, @Nullable ReadFunctions.Lists lists, @NotNull SqlReadings readings) {
        for (List<Token> tokens : readings.tokens()) {
            String reason = findUnlisted(server, lists, tokens);
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    /**
     * Whether one of the readings has another statement.
     */
    static boolean hidesStatement(@NotNull SqlReadings readings) {
        return readings.tokens().stream().anyMatch(tokens -> hidesStatement(tokens, readings.tokens().getFirst()));
    }

    /**
     * Whether this reading has another statement than the one the classifier proved with the dialect's own reading: after a
     * delimiter, as the first word, or without a delimiter (a word that starts a statement).
     */
    private static boolean hidesStatement(@NotNull List<Token> tokens, @NotNull List<Token> other) {
        if (!tokens.getFirst().text().equalsIgnoreCase(other.getFirst().text())) {
            return true;
        }
        List<String> words = new ArrayList<>();
        for (int k = 0; k < tokens.size(); k++) {
            if (isSign(tokens, k, ";") && k + 1 < tokens.size()) {
                return true;
            }
            if (tokens.get(k).kind() == Kind.WORD) {
                words.add(tokens.get(k).text().toUpperCase(Locale.ROOT));
            }
        }
        return AgentSqlClassifier.statementWordAfterFirst(words) != null;
    }

    @Nullable
    private static String findUnlisted(@NotNull Server server, @Nullable ReadFunctions.Lists lists, @NotNull List<Token> tokens) {
        Deque<Level> levels = new ArrayDeque<>();
        levels.push(new Level(null, false, false));
        String call = null;
        for (int k = 0; k < tokens.size(); k++) {
            Token token = tokens.get(k);
            Level level = levels.peek();
            boolean firstInLevel = level.tokens++ == 0;
            boolean opens = isSign(tokens, k + 1, "(") && (server != Server.ORACLE || !isOuterJoin(tokens, k + 1));
            if (level.rows && !token.is("(") && !token.is(")") && !token.is(",")) {
                level.rows = false;
            }
            if (token.is("(")) {
                boolean table = level.tableNext && !level.rows;
                // The arguments of a call are values; TABLE(…) holds a table function
                levels.push(new Level(call, table, call == null && (table || isWord(tokens, k - 1, "TABLE"))));
                level.setOther();
                call = null;
                continue;
            }
            if (token.is(")")) {
                if (levels.size() > 1) {
                    levels.pop();
                    Level outer = levels.peek();
                    outer.aliasNext = level.table || outer.rows && outer.from;
                    outer.columnsNext = outer.aliasNext;
                }
                continue;
            }
            if (token.kind() == Kind.STRING) {
                // Also after a name in FROM: the name may be a word of the server before the file (PIVOT 'x.csv')
                if (lists != null && (level.tableNext || level.aliasNext)) {
                    return "it reads a file or location instead of a table (a string in FROM)";
                }
                if (lists != null && isWord(tokens, k - 1, "USING")) {
                    return "it may run a program (USING '...')";
                }
                if (opens) {
                    return unlisted(token.text());
                }
                continue;
            }
            if (token.kind() == Kind.SIGN) {
                if (token.is(",")) {
                    level.setOther();
                    level.tableNext = level.from;
                } else if (token.is("@") && server == Server.ORACLE) {
                    // A database link
                    return OTHER_SERVER_REASON;
                } else if (token.is("@") && lists != null && level.tableNext) {
                    return "it reads a file or location instead of a table (@ in FROM)";
                } else if (token.is(":") && level.aliasNext && !isSign(tokens, k + 1, ":")) {
                    // DuckDB: FROM alias: table
                    level.setTableNext();
                } else if (!token.is(".")) {
                    level.aliasNext = false;
                    level.columnsNext = false;
                }
                continue;
            }
            boolean qualified = isSign(tokens, k - 1, ".");
            // Not SELECT AS STRUCT: an alias or a type follows what it names
            boolean afterAs = isWord(tokens, k - 1, "AS") && !isWord(tokens, k - 2, "SELECT") && !isSign(tokens, k - 2, ",");
            String word = token.kind() == Kind.WORD && !qualified ? token.text().toUpperCase(Locale.ROOT) : "";
            if (word.equals("FROM")) {
                boolean distinctFrom = isWord(tokens, k - 1, "DISTINCT") && (isWord(tokens, k - 2, "IS") || isWord(tokens, k - 2, "NOT"));
                if (!distinctFrom && (level.select || level.call == null || !FROM_ARGUMENTS.contains(level.call))) {
                    level.setTableNext();
                    level.by = false;
                    level.commonTables = false;
                }
                continue;
            }
            if (word.equals("JOIN") || word.equals("APPLY") || word.equals("TABLE") && !opens || word.equals("LATERAL") && level.from
                || TABLE_COMMANDS.contains(word) && (firstInLevel && level.call == null || level.commonTables)) {
                level.setTableNext();
                level.commonTables = false;
                continue;
            }
            if (word.equals("SELECT") && !afterAs && !isNameEnd(tokens, k + 1)) {
                level.setOther();
                level.select = true;
                level.from = false;
                level.by = false;
                level.commonTables = false;
                continue;
            }
            if (word.equals("BY") && !afterAs) {
                level.by = true;
            } else if (word.equals("WITH") && !level.select && !level.from && k + 1 < tokens.size() && tokens.get(k + 1).isName()) {
                level.commonTables = true;
            }
            if (server == Server.SQLSERVER && level.tableNext && isOnOtherServer(tokens, k)) {
                return OTHER_SERVER_REASON;
            }
            if (opens) {
                if (isNoFunction(tokens, k, word, level)) {
                    level.rows = word.equals("VALUES");
                    boolean table = level.tableNext && BEFORE_TABLE.contains(word);
                    level.setOther();
                    level.tableNext = table;
                    level.commonTables &= !level.rows;
                    continue;
                }
                // The columns of an alias or of a common table expression, the length of a type, or a sampling method
                boolean noCall = level.columnsNext || afterAs || isTypeWithLength(tokens, k, word, level) || isCommonTable(tokens, k, level)
                    || isWord(tokens, k - 1, "TABLESAMPLE") || isWord(tokens, k - 1, "SAMPLE")
                    || server == Server.SQLSERVER && (level.tableNext || level.aliasNext) && ServerReadFunctions.isTableHints(tokens, k + 1);
                if (!noCall && !isListed(server, lists, tokens, k, word, level)) {
                    return unlisted(tableName(tokens, k));
                }
                if (noCall) {
                    level.setOther();
                }
                call = word;
                continue;
            }
            if (lists != null && token.kind() == Kind.QUOTED && isPath(token.text()) && qualified && k >= 2
                && PATH_FORMATS.contains(tokens.get(k - 2).text().toUpperCase(Locale.ROOT))) {
                return fileInFrom(tokens, k);
            }
            if (level.tableNext) {
                if (BEFORE_TABLE.contains(word) || isSign(tokens, k + 1, ".")) {
                    continue;
                }
                if (lists != null && isFile(tokens, k)) {
                    return fileInFrom(tokens, k);
                }
                level.setOther();
                level.aliasNext = true;
            } else if (!word.equals("AS")) {
                level.setOther();
            }
        }
        return null;
    }

    private static boolean isListed(
        @NotNull Server server,
        @Nullable ReadFunctions.Lists lists,
        @NotNull List<Token> tokens,
        int k,
        @NotNull String word,
        @NotNull Level level
    ) {
        if (lists == null) {
            return ServerReadFunctions.isListedCall(server, tokens, k);
        }
        return !word.isEmpty() && (lists.isListed(word, level.tableNext) || level.by && lists.isListed(word, false));
    }

    /**
     * Whether the parenthesis is the first of Oracle's {@code (+)} after a column.
     */
    static boolean isOuterJoin(@NotNull List<Token> tokens, int open) {
        return isSign(tokens, open + 1, "+") && isSign(tokens, open + 2, ")");
    }

    // server.database.schema.table, also with empty parts
    private static boolean isOnOtherServer(@NotNull List<Token> tokens, int last) {
        int dots = 0;
        for (int k = last; isSign(tokens, k - 1, "."); dots++) {
            k = k >= 2 && tokens.get(k - 2).isName() ? k - 2 : k - 1;
        }
        return dots >= 3;
    }

    @NotNull
    static String unlisted(@NotNull String function) {
        return "it calls " + display(function) + ", which is not on the list of functions that only read the database";
    }

    @NotNull
    private static String fileInFrom(@NotNull List<Token> tokens, int k) {
        return "it reads a file instead of a table (" + display(tableName(tokens, k)) + " in FROM)";
    }

    /**
     * Whether the word before '(' is one of the grammar, seen from what stands before it. Only a reserved word is one everywhere.
     */
    private static boolean isNoFunction(@NotNull List<Token> tokens, int k, @NotNull String word, @NotNull Level level) {
        return switch (word) {
            case "SETS" -> isWord(tokens, k - 1, "GROUPING");
            case "ROLLUP", "CUBE" -> level.by;
            case "MATERIALIZED" -> isWord(tokens, k - 1, "NOT");
            case "VARYING" -> isWord(tokens, k - 1, "CHARACTER") || isWord(tokens, k - 1, "CHAR") || isWord(tokens, k - 1, "NCHAR");
            case "INDEX", "KEY" -> isWord(tokens, k - 1, "USE") || isWord(tokens, k - 1, "FORCE") || isWord(tokens, k - 1, "IGNORE");
            case "EXPLAIN" -> k == 0;
            // Which of them only read is the classifier's to tell
            case "SHOW_STATISTICS", "SQLPERF", "INPUTBUFFER", "TRACESTATUS" -> k == 1 && isWord(tokens, 0, "DBCC");
            case "EXCLUDE" -> isSign(tokens, k - 1, "*");
            case "ONLY" -> level.tableNext;
            default -> RESERVED.contains(word) || AFTER_OPERAND.contains(word) && isOperand(tokens, k - 1);
        };
    }

    // The end of a value or a name: an operator or a clause follows it, never a call
    private static boolean isOperand(@NotNull List<Token> tokens, int k) {
        if (k < 0) {
            return false;
        }
        Token token = tokens.get(k);
        if (token.kind() == Kind.SIGN) {
            return token.is(")") || token.is("]");
        }
        if (token.kind() != Kind.WORD || isSign(tokens, k - 1, ".")) {
            return true;
        }
        String word = token.text().toUpperCase(Locale.ROOT);
        return !RESERVED.contains(word) && !AFTER_OPERAND.contains(word) && !BEFORE_VALUE.contains(word);
    }

    // After a word that a query starts with: the word is a name there
    private static boolean isNameEnd(@NotNull List<Token> tokens, int k) {
        return k == tokens.size() || isSign(tokens, k, ".") || isSign(tokens, k, ",") || isSign(tokens, k, ")");
    }

    // Only known types: SQL Server calls a method of a type as type::name(…)
    private static boolean isTypeWithLength(@NotNull List<Token> tokens, int k, @NotNull String word, @NotNull Level level) {
        return TYPES_WITH_LENGTH.contains(word) && (isSign(tokens, k - 1, ":") && isSign(tokens, k - 2, ":")
            || level.call != null && TYPE_ARGUMENTS.contains(level.call));
    }

    /**
     * Whether the name before '(' is a common table expression with its columns: {@code WITH name (columns) AS (}. A call
     * with a column definition list has the same shape in FROM ({@code FROM f(x) AS (a int)}), so only the WITH list counts.
     */
    private static boolean isCommonTable(@NotNull List<Token> tokens, int k, @NotNull Level level) {
        if (!level.commonTables || !isWord(tokens, k - 1, "WITH") && !isWord(tokens, k - 1, "RECURSIVE") && !isSign(tokens, k - 1, ",")) {
            return false;
        }
        int i = k + 2;
        while (i + 1 < tokens.size() && tokens.get(i).isName() && isSign(tokens, i + 1, ",")) {
            i += 2;
        }
        return i < tokens.size() && tokens.get(i).isName() && isSign(tokens, i + 1, ")") && isWord(tokens, i + 2, "AS")
            && (isSign(tokens, i + 3, "(") || isWord(tokens, i + 3, "MATERIALIZED") || isWord(tokens, i + 3, "NOT"));
    }

    /**
     * Whether the table name that ends at the token is read as a file by some databases (DuckDB, Spark, Drill).
     */
    private static boolean isFile(@NotNull List<Token> tokens, int last) {
        String name = tableName(tokens, last);
        // DuckDB tries a quoted name that is no table as a file, also with a pattern or parameters after its ending
        return isPath(name) || FILE_NAME.matcher(name).matches()
            || tokens.get(last).kind() == Kind.DOUBLE_QUOTED && tokens.get(last).text().matches("(?s).*[.:*?].*");
    }

    private static boolean isPath(@NotNull String name) {
        return name.indexOf('/') >= 0 || name.indexOf('\\') >= 0;
    }

    // The name that ends at the token, with its schema
    @NotNull
    private static String tableName(@NotNull List<Token> tokens, int last) {
        StringBuilder name = new StringBuilder(tokens.get(last).text());
        for (int k = last; isSign(tokens, k - 1, ".") && k >= 2 && tokens.get(k - 2).isName(); k -= 2) {
            name.insert(0, tokens.get(k - 2).text() + ".");
        }
        return name.toString();
    }

    // The name goes into the question to the user: only plain words, so that it can't add lines or other text to it. Not every
    // letter: some are invisible or turn the direction of the text
    @NotNull
    static String display(@NotNull String name) {
        return name.matches("[A-Za-z0-9_$#. :/가-힣一-鿿ぁ-ヶー-]{1,120}") ? name : "a special name";
    }

    private static boolean isWord(@NotNull List<Token> tokens, int k, @NotNull String upper) {
        return k >= 0 && k < tokens.size() && tokens.get(k).kind() == Kind.WORD && tokens.get(k).is(upper);
    }

    private static boolean isSign(@NotNull List<Token> tokens, int k, @NotNull String sign) {
        return k >= 0 && k < tokens.size() && tokens.get(k).kind() == Kind.SIGN && tokens.get(k).text().equals(sign);
    }
}
