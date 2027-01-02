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

import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.impls.PostgreServerPostgreSQL;
import com.seizia.chromite.model.DBPDataSource;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tokens of a text in every way a database may read it, or the reason why that can't be told.
 *
 * 설계(docs/chromite/ai-agent.md "읽기에서 부를 수 있는 함수"): 연결의 방언이 읽은 토큰에 기대지 않는다. 100종이 넘는 DB의 방언 정의가 서버와
 * 다르면(예: H2의 {@code //} 주석) 서버가 실행하는 호출이 우리에게는 문자열이나 주석으로 보일 수 있다. DB마다 다르게 읽는 표시({@link Reading})가
 * 글에 있으면 그 표시를 읽는 방법을 모두 준다. 따옴표가 닫히지 않거나 문장이 기호로 시작하는 방법은
 * 서버에서도 문법 오류라 뺀다. 방법으로 나눌 수 없는 글(주석이 끝나는
 * 자리가 DB마다 다른 줄 바꿈, 수에 붙은 이름 등)은 거절한다: 보통 쓰는 글에는 거의 없고, 틀리게 읽으면 호출이 숨는다.
 * 서버를 알면({@link Server}) 그 서버의 규칙만 쓰고, 세션의 설정이 정하는 것(PostgreSQL standard_conforming_strings, MySQL·MariaDB sql_mode)만
 * 두 가지로 읽는다. 글에서 뜻을 모르는 것이 하나라도 나오면 거절한다: SQL Server는 {@code 1eDELETE}를 수와 문장으로 읽는데, 붙여 쓴 모양의
 * 목록으로는 다 막지 못한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1121)
 * - 2026-12-28 서버의 규칙으로 읽는 {@link Server}와 {@link #plain} (작업 1129, docs/chromite/ai-agent.md "숨은 문장")
 * - 2027-01-02 뺀 방법이 있는지 {@link #open}이 답함: 문장의 일부인 글에서는 뒤에 오는 글이 따옴표를 닫을 수 있다 (작업 1447)
 *
 * @param tokens  the readings; not empty without a refusal
 * @param plain   the readings as texts without comments and the content of strings, so that every reader finds the same words in
 *                them; equal ones once. A number ends before a letter that follows it
 * @param refusal why the text can't be read, as the end of a sentence about it, or null
 * @param open    whether a reading was left out because it ends inside a quote or a comment. That is a syntax error only if nothing
 *                follows the text
 */
record SqlReadings(
    @NotNull List<List<SqlReadings.Token>> tokens,
    @NotNull List<String> plain,
    @Nullable String refusal,
    boolean open
) {

    /**
     * The marks that databases read differently, with the text that shows that one may be there.
     */
    private enum Reading {
        SLASH_COMMENT("//"),
        HASH_COMMENT("#"),
        // SQL Anywhere
        PERCENT_COMMENT("%"),
        // Informix
        BRACE_COMMENT("\\{"),
        // "--" starts a comment only before a blank
        DASH_NEEDS_BLANK("--(?=\\S)"),
        NESTED_COMMENT("/\\*(?s:.*)/\\*"),
        // Each quote by itself: Snowflake and MySQL have the escape in '…' and not in every other quote
        ESCAPE_IN_STRING("(?s)\\A(?=.*\\\\)(?=.*')"),
        ESCAPE_IN_DOUBLE_QUOTES("(?s)\\A(?=.*\\\\)(?=.*\")"),
        ESCAPE_IN_BACKQUOTES("(?s)\\A(?=.*\\\\)(?=.*`)"),
        BRACKET_NAME("\\["),
        TRIPLE_QUOTE("\'\'\'|\"\"\""),
        DOLLAR_QUOTE(DOLLAR_TAG);

        private final Pattern sign;

        Reading(@NotNull String sign) {
            this.sign = Pattern.compile(sign);
        }
    }

    /**
     * The servers whose rules are known, with the marks they always read so and the ones that a setting of the session decides.
     */
    enum Server {
        /** Any other database, and one that only speaks the protocol of these: every mark is doubtful */
        ANY(Set.of(), EnumSet.allOf(Reading.class)),
        SQLSERVER(Set.of(Reading.NESTED_COMMENT, Reading.BRACKET_NAME), Set.of()),
        // $tag$…$tag$ too (ServerReader); standard_conforming_strings
        POSTGRESQL(Set.of(Reading.NESTED_COMMENT), Set.of(Reading.ESCAPE_IN_STRING)),
        // sql_mode NO_BACKSLASH_ESCAPES, and ANSI_QUOTES for "…"
        MYSQL(Set.of(Reading.HASH_COMMENT, Reading.DASH_NEEDS_BLANK), Set.of(Reading.ESCAPE_IN_STRING, Reading.ESCAPE_IN_DOUBLE_QUOTES)),
        // MariaDB read 5--3 as 5 and a comment with sql_mode ORACLE
        MARIADB(Set.of(Reading.HASH_COMMENT), Set.of(Reading.DASH_NEEDS_BLANK, Reading.ESCAPE_IN_STRING, Reading.ESCAPE_IN_DOUBLE_QUOTES)),
        ORACLE(Set.of(), Set.of());

        private final Set<Reading> always;
        private final Set<Reading> doubtful;

        Server(@NotNull Set<Reading> always, @NotNull Set<Reading> doubtful) {
            this.always = always;
            this.doubtful = doubtful;
        }

        /**
         * The server of a connected database, by what it and the driver say. A product that only speaks the protocol of one
         * of these and says so is ANY; one that does not (Babelfish) can't be told.
         */
        @NotNull
        static Server of(@NotNull DBPDataSource dataSource) {
            String product = lower(dataSource.getInfo().getDatabaseProductName());
            String version = lower(dataSource.getInfo().getDatabaseProductVersion());
            return switch (DbFamily.of(dataSource.getContainer())) {
                case SQLSERVER -> product.contains("microsoft sql server") ? SQLSERVER : ANY;
                case POSTGRESQL -> dataSource instanceof PostgreDataSource postgres
                    && postgres.getServerType() instanceof PostgreServerPostgreSQL
                    && POSTGRESQL_VERSION.matcher(lower(postgres.getServerVersion())).matches() ? POSTGRESQL : ANY;
                case MYSQL -> dataSource instanceof MySQLDataSource && !OTHER_MYSQL.matcher(product + " " + version).find() ? MYSQL : ANY;
                case MARIADB -> dataSource instanceof MySQLDataSource && !OTHER_MYSQL.matcher(product + " " + version).find() ? MARIADB : ANY;
                case ORACLE -> product.equals("oracle") ? ORACLE : ANY;
                case OTHER -> ANY;
            };
        }

        @NotNull
        private static String lower(@Nullable String text) {
            return text == null ? "" : text.toLowerCase(Locale.ROOT);
        }
    }

    // version() of PostgreSQL itself: Redshift, CockroachDB, Greenplum, YugabyteDB and others name themselves in it
    private static final Pattern POSTGRESQL_VERSION = Pattern.compile(
        "(?s)postgresql \\d(?!.*(redshift|cockroach|greenplum|yugabyte|-yb-|materialize|risingwave|crate|opengauss|gaussdb|vertica)).*");
    private static final Pattern OTHER_MYSQL = Pattern.compile(
        "tidb|oceanbase|starrocks|doris|singlestore|memsql|vitess|clickhouse|polardb|sphinx|manticore");

    // SQL Server: the pseudo columns that start with $; any other $ there is a number (money), and a word right after it another word
    private static final Pattern DOLLAR_COLUMN = Pattern.compile("(?i)\\$(IDENTITY|ROWGUID|ACTION|PARTITION|NODE_ID|EDGE_ID|FROM_ID|TO_ID)");
    private static final Pattern PLAIN_NUMBER = Pattern.compile("0[xX][0-9a-fA-F]+|\\d+(\\.\\d*)?([eE][+-]?\\d+)?");
    // As far as SQL Server reads one: 1e, 0x and $ are numbers there
    private static final Pattern LONGEST_NUMBER = Pattern.compile("0[xX][0-9a-fA-F]*|\\d+(\\.\\d*)?([eE]([+-]?\\d+)?)?");
    private static final String KNOWN_SIGNS = "()[]{},;.:?+-*/%=<>!&|^~@#$";
    private static final String NOT_UNDERSTOOD =
        "it has a character, or a word directly after a number, string or name, that may start another statement";

    // Every mark doubles the readings
    private static final int MAX_DOUBTFUL = 8;

    private static final String DOLLAR_TAG = "\\$[^\\s$\'\"`]*\\$";
    private static final Pattern DOLLAR_TAG_START = Pattern.compile(DOLLAR_TAG);
    // PostgreSQL's own: $1+$2 has none
    private static final Pattern POSTGRESQL_DOLLAR_TAG = Pattern.compile("\\$([\\p{L}_][\\p{L}\\p{N}_]*)?\\$");
    private static final Pattern OTHER_QUOTE = Pattern.compile("(?i)n?q");
    private static final Pattern EXECUTED_COMMENT = Pattern.compile("(?i)/\\*M?!");
    private static final Pattern UNICODE_PREFIX = Pattern.compile("(?i)(?<!\\w)U&\\z");
    // E'…' in PostgreSQL
    private static final Set<Reading> ESCAPES = Set.of(Reading.ESCAPE_IN_STRING);
    private static final Pattern OTHER_DELIMITER = Pattern.compile("(?i)(?<!\\w)n?q\'");
    // A string with a prefix that changes what a backslash means in it
    private static final Pattern PREFIXED_STRING = Pattern.compile("(?i)(?<!\\w)(?:e|r|b|x|br|rb|u&)[\'\"]");

    private static final Pattern NUMBER = Pattern.compile(
        "0[xX][0-9a-fA-F_]+|0[bBoO][0-7_]+|\\d[\\d_]*(?:\\.[\\d_]*)?(?:[eE][+-]?\\d+)?(?:(?:BD|[LDFSY])(?!\\w))?", Pattern.CASE_INSENSITIVE);
    // $1, #1 directly before a word: some databases end the parameter there
    private static final Pattern PARAMETER_AND_WORD = Pattern.compile("[$#]\\d+[A-Za-z_].*");
    // Some databases end a word at # or $, and such a word would change how the rest is read
    private static final Pattern HIDDEN_KEYWORD = Pattern.compile("(?i)(?:.*[$#])?(?:FROM|JOIN|SELECT|APPLY|WITH|TABLE)(?:[$#].*)?");

    enum Kind {
        // A word of ASCII letters: only these can be a keyword or a listed function
        WORD,
        // A word with other letters
        OTHER_WORD,
        DOUBLE_QUOTED,
        // In `…` or […]
        QUOTED,
        STRING,
        SIGN
    }

    record Token(@NotNull Kind kind, @NotNull String text) {
        boolean is(@NotNull String upper) {
            return (kind == Kind.WORD || kind == Kind.SIGN) && text.equalsIgnoreCase(upper);
        }

        boolean isName() {
            return kind != Kind.STRING && kind != Kind.SIGN;
        }
    }

    /**
     * A text that has no reading that all databases would share, whatever the marks mean.
     */
    private static final class UnreadableException extends Exception {
        private UnreadableException(@NotNull String message) {
            super(message);
        }
    }

    /**
     * The readings of a server. With a refusal they still tell what the text may hold, unless a quote is not closed.
     */
    @NotNull
    static SqlReadings of(@NotNull Server server, @NotNull String sql) {
        if (server == Server.ANY) {
            return of(sql);
        }
        List<Reading> doubtful = new ArrayList<>();
        for (Reading reading : server.doubtful) {
            if (reading.sign.matcher(sql).find()) {
                doubtful.add(reading);
            }
        }
        List<List<Token>> all = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        String refusal = null;
        boolean closed = false;
        boolean open = false;
        for (int choice = 0; choice < 1 << doubtful.size(); choice++) {
            Set<Reading> readings = EnumSet.noneOf(Reading.class);
            readings.addAll(server.always);
            for (int i = 0; i < doubtful.size(); i++) {
                if ((choice & 1 << i) != 0) {
                    readings.add(doubtful.get(i));
                }
            }
            ServerReader reader = new ServerReader(server, readings, sql);
            reader.read();
            open |= !reader.closed;
            // A quote that is not closed is a syntax error, but the PostgreSQL driver sends what stands before a ';' by itself
            boolean sent = reader.closed || server == Server.POSTGRESQL && reader.tokens.stream().anyMatch(token -> token.is(";"));
            if (!sent || reader.tokens.isEmpty()) {
                continue;
            }
            closed |= reader.closed;
            all.add(reader.tokens);
            // Mostly the same: a backslash inside a string changes nothing outside it
            String text = reader.plain.toString();
            if (!plain.contains(text)) {
                plain.add(text);
            }
            if (reader.refusal != null) {
                refusal = reader.refusal;
            }
        }
        return new SqlReadings(all, plain, !closed ? "its quotes or comments are not closed" : refusal, open);
    }

    @NotNull
    static SqlReadings of(@NotNull String sql) {
        if (hasDoubtfulCharacter(sql)) {
            return refuse("it has a line break or character that databases read differently");
        }
        if (OTHER_DELIMITER.matcher(sql).find() || sql.indexOf('\\') >= 0 && PREFIXED_STRING.matcher(sql).find()) {
            return refuse("it has a string that databases read differently (q'...', or a backslash and a string with a prefix, such as E'...')");
        }
        List<Reading> doubtful = new ArrayList<>();
        for (Reading reading : Reading.values()) {
            if (reading.sign.matcher(sql).find()) {
                doubtful.add(reading);
            }
        }
        if (doubtful.size() > MAX_DOUBTFUL) {
            return refuse("it has too many marks that databases read differently (comments, quotes, backslashes, brackets)");
        }
        List<List<Token>> all = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        boolean open = false;
        for (int choice = 0; choice < 1 << doubtful.size(); choice++) {
            Set<Reading> readings = EnumSet.noneOf(Reading.class);
            for (int i = 0; i < doubtful.size(); i++) {
                if ((choice & 1 << i) != 0) {
                    readings.add(doubtful.get(i));
                }
            }
            try {
                List<Token> tokens = new ArrayList<>();
                if (!read(sql, readings, tokens)) {
                    open = true;
                    // Mostly a syntax error, but a driver may send what stands before a ';' by itself
                    if (startsStatement(tokens) && tokens.stream().anyMatch(token -> token.is(";"))) {
                        return refuse("its quotes may end elsewhere, and what follows may be another statement");
                    }
                } else if (startsStatement(tokens)) {
                    all.add(tokens);
                    plain.add(plainText(tokens));
                }
            } catch (UnreadableException e) {
                return refuse(e.getMessage());
            }
        }
        return all.isEmpty() ? refuse("its quotes or comments are not closed") : new SqlReadings(all, plain, null, open);
    }

    // A text that starts with a comment has a reading that starts with its mark: a syntax error in every database
    private static boolean startsStatement(@NotNull List<Token> tokens) {
        if (tokens.isEmpty()) {
            return false;
        }
        Token first = tokens.getFirst();
        return first.kind() == Kind.WORD && Character.isLetter(first.text().charAt(0)) || first.is("(") || first.is(";");
    }

    @NotNull
    private static SqlReadings refuse(@NotNull String reason) {
        return new SqlReadings(List.of(), List.of(), reason, true);
    }

    @NotNull
    private static String plainText(@NotNull List<Token> tokens) {
        StringBuilder text = new StringBuilder();
        for (int k = 0; k < tokens.size(); k++) {
            // Signs stay together (<=, ::)
            if (k > 0 && (tokens.get(k).kind() != Kind.SIGN || tokens.get(k - 1).kind() != Kind.SIGN)) {
                text.append(' ');
            }
            text.append(plainToken(tokens.get(k)));
        }
        return text.toString();
    }

    @NotNull
    private static String plainToken(@NotNull Token token) {
        return switch (token.kind()) {
            case STRING -> "'x'";
            case DOUBLE_QUOTED, QUOTED -> "\"x\"";
            default -> token.text();
        };
    }

    /**
     * Reads a text by the rules of a known server and notes the first thing in it that those rules don't explain.
     */
    private static final class ServerReader {
        private final Server server;
        private final Set<Reading> readings;
        private final String sql;
        private final List<Token> tokens = new ArrayList<>();
        private final StringBuilder plain = new StringBuilder();
        private String refusal;
        private boolean closed = true;
        // The last string was an E'…' or went on from one
        private boolean escapeString;

        private ServerReader(@NotNull Server server, @NotNull Set<Reading> readings, @NotNull String sql) {
            this.server = server;
            this.readings = readings;
            this.sql = sql;
        }

        /**
         * Reads up to the end or to a quote that is not closed ({@link #closed})
         */
        private void read() {
            int length = sql.length();
            for (int k = 0; k < length; k++) {
                char c = sql.charAt(k);
                // The ends of a line that are none everywhere, or that a driver changes, also in a comment or a string
                if (c == '\r' && (k + 1 == length || sql.charAt(k + 1) != '\n') || c == '\u2028' || c == '\u2029'
                    || Character.isISOControl(c) && c != '\r' && c != '\n' && c != '\t') {
                    refusal = "it has a line break or control character that databases read differently";
                }
            }
            int i = 0;
            while (i < length) {
                char c = sql.charAt(i);
                if (isBlank(c)) {
                    plain.append(c);
                    i++;
                } else if (runsComments() && EXECUTED_COMMENT.matcher(sql).region(i, length).lookingAt()) {
                    // The server runs what is in it, or not, by its version
                    refuse();
                    i = sql.indexOf('!', i) + 1;
                    while (i < length && sql.charAt(i) >= '0' && sql.charAt(i) <= '9') {
                        i++;
                    }
                    plain.append(' ');
                } else if (runsComments() && sql.startsWith("*/", i)) {
                    i += 2;
                    plain.append(' ');
                } else if (isLineComment(sql, i, readings)) {
                    int end = sql.indexOf('\n', i);
                    i = end < 0 ? length : end;
                } else if (sql.startsWith("/*", i)) {
                    i = commentEnd(sql, i, readings.contains(Reading.NESTED_COMMENT));
                    plain.append(' ');
                } else if (c == '\'' || c == '"' || isNameQuote(c)) {
                    // PostgreSQL: a string that goes on in the next line keeps the rule of its first part, E'a' and then '\''
                    escapeString = isEscapeString(i)
                        || escapeString && c == '\'' && !tokens.isEmpty() && tokens.getLast().kind() == Kind.STRING;
                    int end = quoteEnd(sql, i, escapeString ? ESCAPES : readings);
                    if (end < 0) {
                        closed = false;
                        return;
                    }
                    if (c == '"' && server == Server.POSTGRESQL && UNICODE_PREFIX.matcher(sql.substring(Math.max(0, i - 3), i)).find()) {
                        // U&"…" may spell any name
                        refuse();
                    }
                    add(c == '\'' ? Kind.STRING : c == '"' ? Kind.DOUBLE_QUOTED : Kind.QUOTED, sql.substring(i + 1, end - 1), end);
                    i = end;
                } else if (c == '$' && server == Server.POSTGRESQL && dollarTag(POSTGRESQL_DOLLAR_TAG, sql, i) != null) {
                    String tag = dollarTag(POSTGRESQL_DOLLAR_TAG, sql, i);
                    int end = sql.indexOf(tag, i + tag.length());
                    if (end < 0) {
                        closed = false;
                        return;
                    }
                    add(Kind.STRING, sql.substring(i + tag.length(), end), end + tag.length());
                    i = end + tag.length();
                } else if (c >= '0' && c <= '9') {
                    i = readNumber(i);
                } else if (isWordStart(i)) {
                    int end = i + 1;
                    while (end < length && isWordPart(sql.charAt(end))) {
                        end++;
                    }
                    String word = sql.substring(i, end);
                    if (server == Server.ORACLE && end < length && sql.charAt(end) == '\'' && OTHER_QUOTE.matcher(word).matches()) {
                        end = readOtherQuote(end);
                        if (end < 0) {
                            closed = false;
                            return;
                        }
                    } else {
                        addWord(word);
                    }
                    i = end;
                } else {
                    if (KNOWN_SIGNS.indexOf(c) < 0 || c == '$' && !isParameter(i)) {
                        refuse();
                    }
                    // SQL Server's money sign is a number by itself
                    plain.append(c);
                    if (c == '$' || KNOWN_SIGNS.indexOf(c) < 0) {
                        plain.append(' ');
                    }
                    tokens.add(new Token(Kind.SIGN, String.valueOf(c)));
                    i++;
                }
            }
        }

        private boolean runsComments() {
            return server == Server.MYSQL || server == Server.MARIADB;
        }

        private void refuse() {
            if (refusal == null) {
                refusal = NOT_UNDERSTOOD;
            }
        }

        // No server needs a blank after a string or a quoted name, so a word there may be another statement's first
        private void add(@NotNull Kind kind, @NotNull String text, int end) {
            Token token = new Token(kind, text);
            tokens.add(token);
            plain.append(' ').append(plainToken(token)).append(' ');
            if (end < sql.length() && isWordPart(sql.charAt(end))) {
                refuse();
            }
        }

        private void addWord(@NotNull String word) {
            boolean ascii = word.chars().allMatch(c -> c < 0x80);
            // Wide letters and the like, which a server may take for the plain ones
            if (!ascii && (!Normalizer.isNormalized(word, Normalizer.Form.NFKC)
                || word.chars().anyMatch(c -> c >= 0x80 && (Character.toUpperCase(c) < 0x80 || Character.toLowerCase(c) < 0x80)))) {
                refuse();
            }
            tokens.add(new Token(ascii ? Kind.WORD : Kind.OTHER_WORD, word));
            plain.append(word);
        }

        private int readNumber(int start) {
            Matcher number = PLAIN_NUMBER.matcher(sql).region(start, sql.length());
            int end = number.lookingAt() ? number.end() : start + 1;
            if (end < sql.length() && isWordPart(sql.charAt(end))) {
                refuse();
                Matcher longest = LONGEST_NUMBER.matcher(sql).region(start, sql.length());
                end = longest.lookingAt() ? longest.end() : end;
            }
            tokens.add(new Token(Kind.WORD, sql.substring(start, end)));
            plain.append(sql, start, end);
            if (end < sql.length() && isWordPart(sql.charAt(end))) {
                plain.append(' ');
            }
            return end;
        }

        // q'[…]' from the quote on
        private int readOtherQuote(int quote) {
            if (quote + 1 == sql.length()) {
                return -1;
            }
            char open = sql.charAt(quote + 1);
            int pair = "[{(<".indexOf(open);
            int end = sql.indexOf((pair < 0 ? open : "]})>".charAt(pair)) + "'", quote + 2);
            if (end < 0) {
                return -1;
            }
            add(Kind.STRING, sql.substring(quote + 2, end), end + 2);
            return end + 2;
        }

        // PostgreSQL E'…' has the escapes with every setting
        private boolean isEscapeString(int quote) {
            return server == Server.POSTGRESQL && sql.charAt(quote) == '\'' && quote > 0 && (sql.charAt(quote - 1) | 0x20) == 'e'
                && (quote == 1 || !isWordPart(sql.charAt(quote - 2)));
        }

        private boolean isNameQuote(char c) {
            return c == '[' && readings.contains(Reading.BRACKET_NAME) || c == '`' && runsComments();
        }

        private boolean isWordStart(int i) {
            char c = sql.charAt(i);
            return switch (c) {
                case '$' -> server == Server.SQLSERVER && DOLLAR_COLUMN.matcher(sql).region(i, sql.length()).lookingAt();
                case '#' -> server == Server.SQLSERVER;
                default -> Character.isLetter(c) || c == '_' || Character.isSurrogate(c);
            };
        }

        private boolean isWordPart(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '$' || Character.isSurrogate(c)
                || c == '#' && (server == Server.SQLSERVER || server == Server.ORACLE)
                || c == '@' && server == Server.SQLSERVER;
        }

        // $1, and in SQL Server an amount of money
        private boolean isParameter(int i) {
            return i + 1 < sql.length() && sql.charAt(i + 1) >= '0' && sql.charAt(i + 1) <= '9';
        }
    }

    /**
     * Characters that end a line or are skipped in some databases only, and quotation marks that only some take for quotes. A
     * line comment ends at a CR without LF in some, so what follows is code there and comment elsewhere.
     */
    private static boolean hasDoubtfulCharacter(@NotNull String sql) {
        for (int i = 0; i < sql.length(); i++) {
            int c = sql.codePointAt(i);
            if (c == '\r') {
                if (i + 1 == sql.length() || sql.charAt(i + 1) != '\n') {
                    return true;
                }
            } else if (c != ' ' && c != '\t' && c != '\n'
                && (Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                    || c >= 0x2018 && c <= 0x201F)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Reads the tokens of the text without its comments.
     *
     * @return false when a quote is not closed; the tokens are those before it
     */
    private static boolean read(@NotNull String sql, @NotNull Set<Reading> readings, @NotNull List<Token> tokens)
        throws UnreadableException {
        int length = sql.length();
        int i = 0;
        while (i < length) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isLineComment(sql, i, readings)) {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? length : end;
            } else if (sql.startsWith("/*", i)) {
                i = commentEnd(sql, i, readings.contains(Reading.NESTED_COMMENT));
            } else if (c == '{' && readings.contains(Reading.BRACE_COMMENT)) {
                int end = sql.indexOf('}', i);
                if (end < 0) {
                    return false;
                }
                i = end + 1;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[' && readings.contains(Reading.BRACKET_NAME)) {
                if (sql.indexOf('\\') >= 0 && !tokens.isEmpty() && tokens.getLast().is("@")) {
                    throw new UnreadableException("it has a backslash and a quoted variable name, which databases read differently");
                }
                int end = quoteEnd(sql, i, readings);
                if (end < 0) {
                    return false;
                }
                tokens.add(new Token(c == '\'' ? Kind.STRING : c == '"' ? Kind.DOUBLE_QUOTED : Kind.QUOTED, sql.substring(i + 1, end - 1)));
                i = end;
            } else if (c == '$' && readings.contains(Reading.DOLLAR_QUOTE) && dollarTag(DOLLAR_TAG_START, sql, i) != null) {
                String tag = dollarTag(DOLLAR_TAG_START, sql, i);
                int end = sql.indexOf(tag, i + tag.length());
                if (end < 0) {
                    return false;
                }
                tokens.add(new Token(Kind.STRING, sql.substring(i + tag.length(), end)));
                i = end + tag.length();
            } else if (c >= '0' && c <= '9') {
                // A $ after a number starts a quote (1$$…$$)
                Matcher number = NUMBER.matcher(sql).region(i, length);
                int end = number.lookingAt() ? number.end() : i + 1;
                if (end < length && isWordChar(sql.charAt(end)) && sql.charAt(end) != '$' && sql.charAt(end) != '#') {
                    throw new UnreadableException("it has a number directly before a word, which databases read differently");
                }
                tokens.add(new Token(Kind.WORD, sql.substring(i, end)));
                i = end;
            } else if (isWordChar(c)) {
                int start = i;
                while (i < length && isWordChar(sql.charAt(i)) && !(readings.contains(Reading.HASH_COMMENT) && sql.charAt(i) == '#')) {
                    i++;
                }
                tokens.add(word(sql.substring(start, i)));
            } else {
                tokens.add(new Token(Kind.SIGN, String.valueOf(asciiSign(c))));
                i++;
            }
        }
        return true;
    }

    @NotNull
    private static Token word(@NotNull String text) throws UnreadableException {
        if (text.chars().anyMatch(c -> c >= 0x80)) {
            return new Token(Kind.OTHER_WORD, text);
        }
        if ((text.indexOf('$') >= 0 || text.indexOf('#') >= 0)
            && (PARAMETER_AND_WORD.matcher(text).matches() || HIDDEN_KEYWORD.matcher(text).matches())) {
            throw new UnreadableException("it has a word with $ or # that databases read differently");
        }
        return new Token(Kind.WORD, text);
    }

    // Some databases read the wide forms of East Asian keyboards as the ASCII signs
    private static char asciiSign(char c) {
        return switch (c) {
            case '\uFF08' -> '(';
            case '\uFF09' -> ')';
            case '\uFF0C' -> ',';
            default -> c;
        };
    }

    private static boolean isLineComment(@NotNull String sql, int i, @NotNull Set<Reading> readings) {
        return switch (sql.charAt(i)) {
            case '-' -> sql.startsWith("--", i)
                && (!readings.contains(Reading.DASH_NEEDS_BLANK) || i + 2 == sql.length() || isBlank(sql.charAt(i + 2)));
            case '/' -> readings.contains(Reading.SLASH_COMMENT) && sql.startsWith("//", i);
            case '#' -> readings.contains(Reading.HASH_COMMENT);
            case '%' -> readings.contains(Reading.PERCENT_COMMENT);
            default -> false;
        };
    }

    // The blanks of every database
    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    // A comment that is not closed goes to the end, as SQLite reads it
    private static int commentEnd(@NotNull String sql, int start, boolean nested) {
        int depth = 1;
        for (int i = start + 2; i < sql.length(); i++) {
            if (sql.startsWith("*/", i)) {
                if (--depth == 0) {
                    return i + 2;
                }
                i++;
            } else if (nested && sql.startsWith("/*", i)) {
                depth++;
                i++;
            }
        }
        return sql.length();
    }

    private static int quoteEnd(@NotNull String sql, int start, @NotNull Set<Reading> readings) {
        char quote = sql.charAt(start) == '[' ? ']' : sql.charAt(start);
        boolean escapes = readings.contains(switch (quote) {
            case '\'' -> Reading.ESCAPE_IN_STRING;
            case '"' -> Reading.ESCAPE_IN_DOUBLE_QUOTES;
            default -> Reading.ESCAPE_IN_BACKQUOTES;
        }) && quote != ']';
        String triple = String.valueOf(quote).repeat(3);
        boolean tripled = readings.contains(Reading.TRIPLE_QUOTE) && sql.startsWith(triple, start);
        int i = start + (tripled ? 3 : 1);
        while (i < sql.length()) {
            if (escapes && sql.charAt(i) == '\\') {
                i += 2;
            } else if (tripled) {
                if (sql.startsWith(triple, i)) {
                    return i + 3;
                }
                i++;
            } else if (sql.charAt(i) != quote) {
                i++;
            } else if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                i += 2;
            } else {
                return i + 1;
            }
        }
        return -1;
    }

    @Nullable
    private static String dollarTag(@NotNull Pattern tag, @NotNull String sql, int start) {
        Matcher matcher = tag.matcher(sql).region(start, sql.length());
        return matcher.lookingAt() ? matcher.group() : null;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c >= 0x80 && asciiSign(c) == c;
    }
}
