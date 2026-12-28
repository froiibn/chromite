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

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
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
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1121)
 *
 * @param tokens  the readings, not empty without a refusal
 * @param refusal why the text can't be read, as the end of a sentence about it, or null
 */
record SqlReadings(@NotNull List<List<SqlReadings.Token>> tokens, @Nullable String refusal) {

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

    // Every mark doubles the readings
    private static final int MAX_DOUBTFUL = 8;

    private static final String DOLLAR_TAG = "\\$[^\\s$\'\"`]*\\$";
    private static final Pattern DOLLAR_TAG_START = Pattern.compile(DOLLAR_TAG);
    private static final Pattern OTHER_DELIMITER = Pattern.compile("(?i)(?<!\\w)n?q\'");
    // A string with a prefix that changes what a backslash means in it
    private static final Pattern PREFIXED_STRING = Pattern.compile("(?i)(?<!\\w)(?:e|r|br|rb)[\'\"]");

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

    @NotNull
    static SqlReadings of(@NotNull String sql) {
        if (hasDoubtfulCharacter(sql)) {
            return refuse("it has a line break or character that databases read differently");
        }
        if (OTHER_DELIMITER.matcher(sql).find() || sql.indexOf('\\') >= 0 && PREFIXED_STRING.matcher(sql).find()) {
            return refuse("it has a string that databases read differently (q'...', or a backslash next to an E'...' or R'...' string)");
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
        for (int choice = 0; choice < 1 << doubtful.size(); choice++) {
            Set<Reading> readings = EnumSet.noneOf(Reading.class);
            for (int i = 0; i < doubtful.size(); i++) {
                if ((choice & 1 << i) != 0) {
                    readings.add(doubtful.get(i));
                }
            }
            try {
                List<Token> tokens = read(sql, readings);
                if (tokens != null && startsStatement(tokens)) {
                    all.add(tokens);
                }
            } catch (UnreadableException e) {
                return refuse(e.getMessage());
            }
        }
        return all.isEmpty() ? refuse("its quotes or comments are not closed") : new SqlReadings(all, null);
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
        return new SqlReadings(List.of(), reason);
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
     * The tokens of the text without its comments, or null when a quote is not closed.
     */
    @Nullable
    private static List<Token> read(@NotNull String sql, @NotNull Set<Reading> readings) throws UnreadableException {
        List<Token> tokens = new ArrayList<>();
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
                    return null;
                }
                i = end + 1;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[' && readings.contains(Reading.BRACKET_NAME)) {
                int end = quoteEnd(sql, i, readings);
                if (end < 0) {
                    return null;
                }
                tokens.add(new Token(c == '\'' ? Kind.STRING : c == '"' ? Kind.DOUBLE_QUOTED : Kind.QUOTED, sql.substring(i + 1, end - 1)));
                i = end;
            } else if (c == '$' && readings.contains(Reading.DOLLAR_QUOTE) && dollarTag(sql, i) != null) {
                String tag = dollarTag(sql, i);
                int end = sql.indexOf(tag, i + tag.length());
                if (end < 0) {
                    return null;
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
        return tokens;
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
                && (!readings.contains(Reading.DASH_NEEDS_BLANK) || i + 2 == sql.length() || Character.isWhitespace(sql.charAt(i + 2)));
            case '/' -> readings.contains(Reading.SLASH_COMMENT) && sql.startsWith("//", i);
            case '#' -> readings.contains(Reading.HASH_COMMENT);
            case '%' -> readings.contains(Reading.PERCENT_COMMENT);
            default -> false;
        };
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
    private static String dollarTag(@NotNull String sql, int start) {
        Matcher matcher = DOLLAR_TAG_START.matcher(sql).region(start, sql.length());
        return matcher.lookingAt() ? matcher.group() : null;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c >= 0x80 && asciiSign(c) == c;
    }
}
