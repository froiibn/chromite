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
package com.seizia.chromite.model.sql.parser;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQueryType;

import java.util.Locale;
import java.util.Set;

/**
 * Proves in one pass, without the parser, that a text is one plain INSERT, UPDATE or DELETE.
 * <p>
 * 설계: 문장이 수만 개인 스크립트는 거의 모두 {@code INSERT … VALUES}와 {@code WHERE}가 있는 UPDATE·DELETE인데, 종류 하나를 알려고 문장마다 파서를
 * 돌리는 시간이 실행 시간의 큰 몫이었다. 그 흔한 모양만 여기서 알아본다.
 * <ul>
 *     <li><b>답은 "INSERT·UPDATE·DELETE 하나다"뿐이다.</b> SELECT, 읽기, "쓰기가 아니다"라고는 절대 말하지 않는다. 그래야 읽기 전용 검사가 이 답
 *     때문에 느슨해질 수 없다. UPDATE와 DELETE는 그 문장의 WHERE가 있을 때만 답한다: 답은 "WHERE 없는 문장이 아니다"도 뜻한다.</li>
 *     <li>모르는 것은 모두 null이고, 부른 쪽은 전처럼 파서에 묻는다. 허용한 토큰과 순서만 읽고, 나머지를 추측하지 않는다.</li>
 *     <li>둘째 문장은 낱말 목록이 아니라 문법으로 걸러진다: 식은 피연산자와 연산자가 번갈아 와야 하므로, 끝난 식 뒤의 낱말은 무엇이든 증명을
 *     깬다. T-SQL의 {@code UPDATE t SET a = 1 DELETE FROM u WHERE x = 1}에서 WHERE는 첫 문장의 것이 아니다.</li>
 *     <li>DB마다 뜻이 다른 것은 읽지 않는다: 주석, 백슬래시(MySQL은 sql_mode에 달림), 숫자·문자열·따옴표 이름에 붙은 글자(SQL Server는
 *     {@code 1eDELETE}를 두 토큰으로 읽음), {@code $ @ # : ? {}, ASCII 밖의 이름과 빈칸.</li>
 *     <li>되돌아가는 정규식이 없고, 글자마다 한 번 본다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1107, docs/chromite/swing-sql-exec-safety.md "파서 없이 종류를 아는 문장")
 */
public final class SQLPlainChangeScan {

    // Deeper brackets are left to the parser
    private static final int MAX_DEPTH = 50;

    private static final Set<String> VALUE_WORDS = Set.of("NULL", "TRUE", "FALSE", "DEFAULT");

    // Not names, even where the grammar below would take them for one
    private static final Set<String> RESERVED_WORDS = Set.of(
        "ALL", "ALTER", "AND", "ANY", "AS", "BEGIN", "BETWEEN", "CALL", "CASE", "COMMIT", "CREATE", "CURRENT", "DECLARE", "DEFAULT", "DELETE",
        "DISTINCT", "DO", "DROP", "ELSE", "END", "EXCEPT", "EXEC", "EXECUTE", "EXISTS", "FALSE", "FOR", "FROM", "GO", "GRANT", "GROUP",
        "HAVING", "IF", "IN", "INSERT", "INTERSECT", "INTERVAL", "INTO", "IS", "JOIN", "LIKE", "LIMIT", "MERGE", "MINUS", "NOT", "NULL", "ON",
        "ONLY", "OR", "ORDER", "OUTPUT", "RETURNING", "REVOKE", "ROLLBACK", "SELECT", "SET", "SOME", "TABLE", "THEN", "TOP", "TRUE", "TRUNCATE",
        "UNION", "UPDATE", "USING", "VALUES", "WHEN", "WHERE", "WHILE", "WITH"
    );

    private enum Token {
        END, WORD, QUOTED_NAME, NUMBER, STRING, SYMBOL, UNKNOWN
    }

    private final String text;
    private final String[][] nameQuotes;
    // The current token: its kind, its end, and the word (upper case) or symbol
    private Token token;
    private int position;
    private String value = "";

    private SQLPlainChangeScan(@NotNull String text, @NotNull String[][] nameQuotes) {
        this.text = text;
        this.nameQuotes = nameQuotes;
    }

    /**
     * @return INSERT, UPDATE or DELETE when the text is proven to be that one statement, UPDATE and DELETE with their own
     * WHERE; null when that is not known
     */
    @Nullable
    public static SQLQueryType find(@Nullable SQLDialect dialect, @NotNull String text) {
        if (dialect != null && dialect.getStatementPrefixLength(text) > 0) {
            return null;
        }
        String[][] quotes = dialect == null ? null : dialect.getIdentifierQuoteStrings();
        return new SQLPlainChangeScan(text, quotes == null ? new String[0][] : quotes).find();
    }

    @Nullable
    private SQLQueryType find() {
        next();
        SQLQueryType type;
        if (isWord("INSERT")) {
            next();
            type = readInsert() ? SQLQueryType.INSERT : null;
        } else if (isWord("UPDATE")) {
            next();
            type = readName() && readAssignments() && readWhere() ? SQLQueryType.UPDATE : null;
        } else if (isWord("DELETE")) {
            next();
            takeWord("FROM");
            type = readName() && readWhere() ? SQLQueryType.DELETE : null;
        } else {
            return null;
        }
        if (type == null) {
            return null;
        }
        takeSymbol(";");
        return token == Token.END ? type : null;
    }

    // [INTO] name [(name, …)] VALUES (expression, …) [, (expression, …)]…
    private boolean readInsert() {
        takeWord("INTO");
        if (!readName()) {
            return false;
        }
        if (takeSymbol("(")) {
            do {
                if (!readName()) {
                    return false;
                }
            } while (takeSymbol(","));
            if (!takeSymbol(")")) {
                return false;
            }
        }
        if (!takeWord("VALUES")) {
            return false;
        }
        do {
            if (!takeSymbol("(") || !readList(0)) {
                return false;
            }
        } while (takeSymbol(","));
        return true;
    }

    // SET name = expression [, name = expression]…
    private boolean readAssignments() {
        if (!takeWord("SET")) {
            return false;
        }
        do {
            if (!readName() || !takeSymbol("=") || !readExpression(0)) {
                return false;
            }
        } while (takeSymbol(","));
        return true;
    }

    private boolean readWhere() {
        return takeWord("WHERE") && readExpression(0);
    }

    private boolean readExpression(int depth) {
        if (depth > MAX_DEPTH) {
            return false;
        }
        do {
            if (!readOperand(depth)) {
                return false;
            }
            while (takeWord("IS")) {
                takeWord("NOT");
                if (!takeWord("NULL")) {
                    return false;
                }
            }
        } while (takeOperator());
        return token != Token.UNKNOWN;
    }

    private boolean takeOperator() {
        if (token == Token.SYMBOL) {
            return switch (value) {
                case "+", "-", "*", "/", "%", "=", "<", ">", "<=", ">=", "<>", "!=", "||" -> {
                    next();
                    yield true;
                }
                default -> false;
            };
        }
        if (takeWord("NOT")) {
            if (!isWord("IN") && !isWord("LIKE") && !isWord("BETWEEN")) {
                token = Token.UNKNOWN;
                return false;
            }
        }
        return takeWord("AND") || takeWord("OR") || takeWord("IN") || takeWord("LIKE") || takeWord("BETWEEN");
    }

    private boolean readOperand(int depth) {
        takeWord("NOT");
        if (readLiteral()) {
            return true;
        }
        if (takeSymbol("(")) {
            return readList(depth);
        }
        if (!readName()) {
            return false;
        }
        // A function call
        return !takeSymbol("(") || takeSymbol(")") || readList(depth);
    }

    // expression [, expression]… )
    private boolean readList(int depth) {
        do {
            if (!readExpression(depth + 1)) {
                return false;
            }
        } while (takeSymbol(","));
        return takeSymbol(")");
    }

    // Takes a sign only together with its number
    private boolean readLiteral() {
        if (token == Token.STRING || token == Token.NUMBER || token == Token.WORD && VALUE_WORDS.contains(value)) {
            next();
            return true;
        }
        if (token == Token.SYMBOL && (value.equals("-") || value.equals("+"))) {
            next();
            if (token == Token.NUMBER) {
                next();
                return true;
            }
            token = Token.UNKNOWN;
        }
        return false;
    }

    // name[.name]…
    private boolean readName() {
        do {
            if (token != Token.QUOTED_NAME && (token != Token.WORD || RESERVED_WORDS.contains(value))) {
                return false;
            }
            next();
        } while (takeSymbol("."));
        return true;
    }

    private boolean isWord(@NotNull String word) {
        return token == Token.WORD && value.equals(word);
    }

    private boolean takeWord(@NotNull String word) {
        if (!isWord(word)) {
            return false;
        }
        next();
        return true;
    }

    private boolean takeSymbol(@NotNull String symbol) {
        if (token != Token.SYMBOL || !value.equals(symbol)) {
            return false;
        }
        next();
        return true;
    }

    private void next() {
        while (position < text.length() && isBlank(text.charAt(position))) {
            position++;
        }
        value = "";
        if (position >= text.length()) {
            token = Token.END;
            return;
        }
        char c = text.charAt(position);
        if (isLetter(c)) {
            readWordToken();
        } else if (isDigit(c)) {
            readNumberToken();
        } else if (c == '\'') {
            readStringToken();
        } else {
            readSymbolToken(c);
        }
    }

    private void readWordToken() {
        int start = position;
        while (position < text.length() && (isLetter(text.charAt(position)) || isDigit(text.charAt(position)))) {
            position++;
        }
        value = text.substring(start, position).toUpperCase(Locale.ROOT);
        if (position < text.length() && text.charAt(position) == '\'') {
            // A national string is read alike everywhere; Oracle q'[…]', E'…', X'…' and others are not
            if (value.equals("N")) {
                readStringToken();
            } else {
                token = Token.UNKNOWN;
            }
            return;
        }
        token = isEndOfToken() ? Token.WORD : Token.UNKNOWN;
    }

    // digits[.digits][e[sign]digits]
    private void readNumberToken() {
        boolean valid = skipDigits();
        if (position < text.length() && text.charAt(position) == '.') {
            position++;
            valid &= skipDigits();
        }
        if (position < text.length() && (text.charAt(position) == 'e' || text.charAt(position) == 'E')) {
            position++;
            if (position < text.length() && (text.charAt(position) == '+' || text.charAt(position) == '-')) {
                position++;
            }
            valid &= skipDigits();
        }
        token = valid && isEndOfToken() && (position >= text.length() || text.charAt(position) != '.') ? Token.NUMBER : Token.UNKNOWN;
    }

    private boolean skipDigits() {
        int start = position;
        while (position < text.length() && isDigit(text.charAt(position))) {
            position++;
        }
        return position > start;
    }

    private void readStringToken() {
        token = Token.UNKNOWN;
        for (position++; position < text.length(); position++) {
            char c = text.charAt(position);
            if (c == '\\' || c == 0 || c == '$' && position + 1 < text.length() && text.charAt(position + 1) == '{') {
                return;
            }
            if (c == '\'') {
                if (position + 1 < text.length() && text.charAt(position + 1) == '\'') {
                    position++;
                    continue;
                }
                position++;
                if (isEndOfToken()) {
                    token = Token.STRING;
                }
                return;
            }
        }
    }

    private void readSymbolToken(char c) {
        for (String[] quote : nameQuotes) {
            if (quote.length == 2 && quote[0].length() == 1 && quote[1].length() == 1 && quote[0].charAt(0) == c) {
                readQuotedNameToken(quote[1].charAt(0));
                return;
            }
        }
        char following = position + 1 < text.length() ? text.charAt(position + 1) : 0;
        if (c == '-' && following == '-' || c == '/' && following == '*') {
            token = Token.UNKNOWN;
            return;
        }
        if (c == '<' && (following == '=' || following == '>') || c == '>' && following == '=' || c == '!' && following == '='
            || c == '|' && following == '|') {
            value = text.substring(position, position + 2);
        } else if ("+-*/%=<>(),.;".indexOf(c) >= 0) {
            value = String.valueOf(c);
        } else {
            token = Token.UNKNOWN;
            return;
        }
        token = Token.SYMBOL;
        position += value.length();
    }

    private void readQuotedNameToken(char end) {
        token = Token.UNKNOWN;
        int start = ++position;
        while (position < text.length()) {
            char c = text.charAt(position);
            if (c == '\\' || c < ' ' || c > '~' || c == '\'') {
                return;
            }
            position++;
            if (c == end) {
                // Not empty, and no doubled quote
                if (position - start > 1 && isEndOfToken() && (position >= text.length() || text.charAt(position) != end)) {
                    token = Token.QUOTED_NAME;
                }
                return;
            }
        }
    }

    // Whether no letter, digit or quote follows directly: databases split such texts differently
    private boolean isEndOfToken() {
        if (position >= text.length()) {
            return true;
        }
        char c = text.charAt(position);
        return isBlank(c) || "+-*/%=<>!|(),.;".indexOf(c) >= 0;
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private static boolean isLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
