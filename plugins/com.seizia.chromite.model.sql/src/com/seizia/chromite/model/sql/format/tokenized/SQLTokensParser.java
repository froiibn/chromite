/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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

package com.seizia.chromite.model.sql.format.tokenized;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.sql.format.SQLFormatterConfiguration;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.TPCharacterScanner;
import com.seizia.chromite.model.text.parser.TPRule;
import com.seizia.chromite.model.text.parser.TPRuleProvider;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import com.seizia.chromite.model.text.parser.rules.NumberRule;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQLTokensParser
 * TODO: check comment characters from syntax manager, not constants
 *
 * 설계: 방언에만 있는 문자열(PostgreSQL {@code E'..'}와 달러 따옴표, Oracle {@code q'[..]'})은 스크립트 파서가 쓰는 방언의 규칙({@link TPRuleProvider})으로
 * 읽는다. 같은 문법을 여기 또 쓰면 두 곳의 답이 달라진다. 달러 따옴표로 싼 함수 본문은 서버에게는 문자열이지만 사용자에게는 코드라, SQL 계열
 * 언어면 전처럼 본문을 서식하고 다른 언어(Python의 들여쓰기 등)면 그대로 둔다.
 *
 * 변경 이력:
 * - 2026-12-27 문자열의 이스케이프를 둘씩 읽고({@code 'a\\'}가 거기서 끝남), 방언이 그렇다고 하면 역따옴표 이름의 역슬래시를 보통 글자로 읽음.
 *   전에는 뒤의 이름과 문자열 안을 고쳤다 (작업 872, docs/chromite/model-fixes.md "SQL 포맷터와 역슬래시")
 * - 2026-12-27 방언에만 있는 문자열을 한 토큰으로 읽음 (작업 877, docs/chromite/model-fixes.md "SQL 포맷터와 방언의 문자열")
 */
class SQLTokensParser {

    private static final Pattern LANGUAGE = Pattern.compile("\\bLANGUAGE\\s+['\"]?(\\w+)", Pattern.CASE_INSENSITIVE);

    private static final String[] twoCharacterSymbol = { "<>", "<=", ">=", "||", "()", "!=", ":=", ".*" };

    private final SQLFormatterConfiguration configuration;
    private final String[][] quoteStrings;
    private final char escapeChar;
    private String fBefore;
    private int fPos;
    private char structSeparator;
    private String catalogSeparator;
    private Set<String> commands = new HashSet<>();
    private String[] singleLineComments;
    private char[] singleLineCommentStart;
    private final TPRule[] literalRules;
    // The last tokens that are neither space nor comment, the last one second
    private final String[] previousTokens = {"", ""};
    private int statementStart;
    // Where the closing tag of the dollar-quoted code being read starts, or -1
    private int bodyEnd;

    public SQLTokensParser(SQLFormatterConfiguration configuration) {
        this.configuration = configuration;
        this.escapeChar = configuration.getSyntaxManager().getEscapeChar();
        this.structSeparator = configuration.getSyntaxManager().getStructSeparator();
        this.catalogSeparator = configuration.getSyntaxManager().getCatalogSeparator();
        this.quoteStrings = configuration.getSyntaxManager().getIdentifierQuoteStrings();
        this.singleLineComments = configuration.getSyntaxManager().getDialect().getSingleLineComments();
        this.singleLineCommentStart = new char[this.singleLineComments.length];
        for (int i = 0; i < singleLineComments.length; i++) {
            if (singleLineComments[i].isEmpty()) singleLineCommentStart[i] = 0;
            else singleLineCommentStart[i] = singleLineComments[i].charAt(0);
        }

        String delimiterRedefiner = configuration.getSyntaxManager().getDialect().getScriptDelimiterRedefiner();
        if(ArrayUtils.contains(configuration.getSyntaxManager().getDialect().getScriptDelimiters(), delimiterRedefiner)) {
            delimiterRedefiner = null;
        }
        if (!CommonUtils.isEmpty(delimiterRedefiner)) {
            commands.add(delimiterRedefiner.toUpperCase(Locale.ENGLISH));
        }

        TPRuleProvider ruleProvider = GeneralUtils.adapt(configuration.getSyntaxManager().getDialect(), TPRuleProvider.class);
        DBPDataSource dataSource = configuration.getDataSource();
        // The rules of this position read a dollar-quoted text as one string whatever the connection's settings are
        this.literalRules = ruleProvider == null ? new TPRule[0] :
            ruleProvider.extendRules(dataSource == null ? null : dataSource.getContainer(), TPRuleProvider.RulePosition.PARTITION);
    }

    public static boolean isSpace(final char argChar) {
        return Character.isWhitespace(argChar);
    }

    public static boolean isLetter(final char argChar) {
        return !isSpace(argChar) && !isDigit(argChar) && !isSymbol(argChar);
    }

    public static boolean isDigit(final char argChar) {
        return Character.isDigit(argChar);
    }

    public static boolean isSymbol(final char argChar) {
        switch (argChar) {
        case '"': // double quote
        case '?': // question mark
        case '%': // percent
        case '&': // ampersand
        case '\'': // quote
        case '(': // left paren
        case ')': // right paren
        case '|': // vertical bar
        case '*': // asterisk
        case '+': // plus sign
        case ',': // comma
        case '-': // minus sign
        case '.': // period
        case '/': // solidus
        case ':': // colon
        case ';': // semicolon
        case '<': // less than operator
        case '=': // equals operator
        case '>': // greater than operator
        case '!': // greater than operator
        case '~': // greater than operator
        case '`': // apos
        case '[': // bracket open
        case ']': // bracket close
        case '#': //
            return true;
        default:
            return false;
        }
    }

    FormatterToken nextToken() {
        int start_pos = fPos;
        if (fPos >= fBefore.length()) {
            fPos++;
            return new FormatterToken(TokenType.END, "", start_pos);
        }

        char fChar = fBefore.charAt(fPos);

        if (isSpace(fChar)) {
            StringBuilder workString = new StringBuilder();
            for (; fPos < fBefore.length(); fPos++) {
                fChar = fBefore.charAt(fPos);
                if (!isSpace(fChar)) {
                    break;
                }
                workString.append(fChar);
            }
            return new FormatterToken(TokenType.SPACE, workString.toString(), start_pos);
        } else if (fChar == ';') {
            fPos++;
            if (bodyEnd < 0) {
                statementStart = fPos;
            }
            return new FormatterToken(TokenType.SYMBOL, ";", start_pos);
        }

        int literalEnd = findLiteralEnd();
        if (literalEnd >= 0) {
            fPos = literalEnd;
            return new FormatterToken(TokenType.VALUE, fBefore.substring(start_pos, literalEnd), start_pos);
        }

        if (isDigit(fChar)) {
            int startPosition = fPos;
            StringBuilder s = new StringBuilder();
            int radix = NumberRule.RADIX_DECIMAL;
            while (CommonUtils.isDigit(fChar, radix) || (radix == NumberRule.RADIX_DECIMAL && (fChar == '.' || fChar == 'e' || fChar == 'E'))) {
                s.append(fChar);
                fPos++;

                if (fPos >= fBefore.length()) {
                    break;
                }

                if (fChar == '0' && fPos + 1 < fBefore.length()) {
                    fChar = fBefore.charAt(fPos);
                    if (fChar == 'x' || fChar == 'X') {
                        radix = NumberRule.RADIX_HEXADECIMAL;
                        s.append(fChar);
                        fPos++;
                    }
                }

                fChar = fBefore.charAt(fPos);
            }
            if (isLetter(fChar) 
                && configuration.getSyntaxManager().getDialect().validIdentifierStart(fBefore.charAt(startPosition))
            ) {
                return parseNameStartWithDigit(startPosition);
            }
            return new FormatterToken(TokenType.VALUE, s.toString(), start_pos);
        }
        // single line comment
        else if (ArrayUtils.contains(singleLineCommentStart, fChar)) {
            fPos++;
            String commentString = null;
            for (String slc : singleLineComments) {
                if (fBefore.length() >= start_pos + slc.length() && slc.equals(fBefore.substring(start_pos, start_pos + slc.length()))) {
                    commentString = slc;
                    break;
                }
            }
            if (commentString == null) {
                return new FormatterToken(TokenType.SYMBOL, String.valueOf(fChar), start_pos);
            }
            fPos += commentString.length() - 1;
            // The comment ends before the first LF or CRLF, whatever line separator the platform uses
            while (fPos < fBefore.length()) {
                char ch = fBefore.charAt(fPos);
                if (ch == '\n' || (ch == '\r' && fPos + 1 < fBefore.length() && fBefore.charAt(fPos + 1) == '\n')) {
                    break;
                }
                fPos++;
            }
            commentString = fBefore.substring(start_pos, fPos);
            return new FormatterToken(TokenType.COMMENT, commentString, start_pos);
        }
        else if (fChar == '@' && fPos + 1 < fBefore.length() && fBefore.charAt(fPos + 1) == '?') {
            fPos += 2;
            return new FormatterToken(TokenType.SYMBOL, "@?", start_pos); //$NON-NLS-1$
        }
        else if (isLetter(fChar)) {
            StringBuilder s = new StringBuilder();
            fPos = readWord(s, fPos);
            String word = s.toString();
            if (commands.contains(word.toUpperCase(Locale.ENGLISH))) {
                s.setLength(0);
                for (; fPos < fBefore.length(); fPos++) {
                    fChar = fBefore.charAt(fPos);
                    if (fChar == '\n' || fChar == '\r') {
                        break;
                    } else {
                        s.append(fChar);
                    }
                }
                return new FormatterToken(TokenType.COMMAND, word + s.toString(), start_pos);
            }
            if (configuration.getSyntaxManager().getDialect().getKeywordType(word) == DBPKeywordType.KEYWORD) {
                return new FormatterToken(TokenType.KEYWORD, word, start_pos);
            }
            return new FormatterToken(TokenType.NAME, word, start_pos);
        }
        else if (fChar == '/') {
            fPos++;
            char ch2 = fBefore.charAt(fPos);
            if (ch2 != '*') {
                return new FormatterToken(TokenType.SYMBOL, "/", start_pos);
            }

            StringBuilder s = new StringBuilder("/*");
            fPos++;
            for (;;) {
                int ch0 = fChar;
                fChar = fBefore.charAt(fPos);
                s.append(fChar);
                fPos++;
                if (ch0 == '*' && fChar == '/') {
                    return new FormatterToken(TokenType.COMMENT, s.toString(), start_pos);
                }
            }
        } else {
            if (fChar == '\'' || isQuoteChar(fChar)) {
                fPos++;
                char endQuoteChar = fChar;
                // Close quote char may differ
                if (quoteStrings != null) {
                    for (String[] quoteString : quoteStrings) {
                        if (quoteString[0].charAt(0) == endQuoteChar) {
                            endQuoteChar = quoteString[1].charAt(0);
                            break;
                        }
                    }
                }

                boolean plainBackslash = endQuoteChar == '`' && configuration.getSyntaxManager().getDialect().isBackslashPlainInBackticks();
                char escape = plainBackslash ? 0 : escapeChar;
                StringBuilder s = new StringBuilder();
                s.append(fChar);
                int posMark = fPos;
                while (fPos < fBefore.length()) {
                    fChar = fBefore.charAt(fPos);
                    s.append(fChar);
                    fPos++;
                    char fNextChar = fPos >= fBefore.length() - 1 ? 0 : fBefore.charAt(fPos);
                    boolean isDoubledQuote = fChar == endQuoteChar && fNextChar == endQuoteChar;
                    if (fChar == endQuoteChar && !isDoubledQuote) {
                        return new FormatterToken(TokenType.VALUE, s.toString(), start_pos);
                    }
                    // The escaped character can be the escape character itself
                    boolean isEscape = escape != 0 && fChar == escape && fNextChar != 0;
                    if (isDoubledQuote || isEscape) {
                        s.append(fNextChar);
                        fPos++;
                    }
                }
                // Bad quoting (no close quote)
                fPos = posMark;
                return new FormatterToken(TokenType.SYMBOL, String.valueOf(s.charAt(0)), start_pos);
            }

            else if (isSymbol(fChar)) {
                String s = String.valueOf(fChar);
                fPos++;
                if (fPos >= fBefore.length()) {
                    return new FormatterToken(TokenType.SYMBOL, s, start_pos);
                }
                char ch2 = fBefore.charAt(fPos);
                for (int i = 0; i < twoCharacterSymbol.length; i++) {
                    if (twoCharacterSymbol[i].charAt(0) == fChar && twoCharacterSymbol[i].charAt(1) == ch2) {
                        fPos++;
                        s += ch2;
                        break;
                    }
                }
                return new FormatterToken(TokenType.SYMBOL, s, start_pos);
            } else {
                fPos++;
                return new FormatterToken(TokenType.UNKNOWN, String.valueOf(fChar), start_pos);
            }
        }
    }
    
    @NotNull
    private FormatterToken parseNameStartWithDigit(int startPosition) {
        StringBuilder s = new StringBuilder();
        fPos = readWord(s, startPosition);
        String word = s.toString();
        return new FormatterToken(TokenType.NAME, word, startPosition);
    }

    private int readWord(@NotNull StringBuilder s, int startPosition) {
        char firstChar = fBefore.charAt(startPosition);
        int position = startPosition;
        while (isLetter(firstChar) || isDigit(firstChar)
            || (firstChar == '*' && position > 0 && fBefore.charAt(position - 1) == structSeparator)
            || structSeparator == firstChar || catalogSeparator.indexOf(firstChar) != -1
        ) {
            if (firstChar == '@'
                && position + 1 < fBefore.length()
                && fBefore.charAt(position + 1) == '?') {
                break;
            }
            s.append(firstChar);
            position++;
            if (position >= fBefore.length()) {
                break;
            }
            firstChar = fBefore.charAt(position);
        }
        return position;
    }

    private boolean isQuoteChar(char fChar) {
        if (quoteStrings != null) {
            for (int i = 0; i < quoteStrings.length; i++) {
                if (quoteStrings[i][0].charAt(0) == fChar) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The end of the literal only this dialect has that starts at the current position. -1 if there is none, or if it is code
     * to be formatted.
     */
    private int findLiteralEnd() {
        boolean isClosingTag = fPos == bodyEnd;
        if (bodyEnd >= 0 && fPos >= bodyEnd) {
            bodyEnd = -1;
        }
        if (isClosingTag) {
            return -1;
        }
        for (TPRule rule : literalRules) {
            LiteralScanner scanner = new LiteralScanner(fBefore, fPos);
            if (!(rule.evaluate(scanner) instanceof TPTokenDefault token) || token.getData() != SQLTokenType.T_STRING) {
                continue;
            }
            int end = Math.min(scanner.getOffset(), fBefore.length());
            if (bodyEnd >= 0) {
                return end <= bodyEnd ? end : -1;
            }
            if (fBefore.charAt(fPos) == '$' && isCodeBody(end)) {
                bodyEnd = end - (fBefore.indexOf('$', fPos + 1) - fPos + 1);
                return -1;
            }
            return end;
        }
        return -1;
    }

    /**
     * Whether the dollar-quoted text from the current position to {@code end} is the body of a routine or a DO block in a
     * language of the SQL kind. The language can stand before or after it; without one, DO takes PL/pgSQL.
     */
    private boolean isCodeBody(int end) {
        String previous = previousTokens[1];
        if (!"AS".equalsIgnoreCase(previous) && !"DO".equalsIgnoreCase(previous) && !"LANGUAGE".equalsIgnoreCase(previousTokens[0])) {
            return false;
        }
        int statementEnd = fBefore.indexOf(';', end);
        String language = findLanguage(end, statementEnd < 0 ? fBefore.length() : statementEnd);
        if (language == null) {
            language = findLanguage(statementStart, fPos);
        }
        return language == null || language.toLowerCase(Locale.ENGLISH).contains("sql");
    }

    @Nullable
    private String findLanguage(int start, int end) {
        Matcher matcher = LANGUAGE.matcher(fBefore).region(start, end);
        return matcher.find() ? matcher.group(1) : null;
    }

    public List<FormatterToken> parse(final String argSql) {
        fPos = 0;
        fBefore = argSql;
        statementStart = 0;
        bodyEnd = -1;

        final List<FormatterToken> list = new ArrayList<>();
        for (;;) {
            final FormatterToken token = nextToken();
            if (token.getType() == TokenType.END) {
                break;
            }

            list.add(token);
            if (token.getType() != TokenType.SPACE && token.getType() != TokenType.COMMENT) {
                previousTokens[0] = previousTokens[1];
                previousTokens[1] = token.getString();
            }
        }
        return list;
    }

    /**
     * The text from a position on, for the rules of the dialect. A line feed follows it: the rule of E'..' wants to see the
     * character after the closing quote.
     */
    private static final class LiteralScanner implements TPCharacterScanner {
        private static final char[][] LINE_DELIMITERS = {{'\r', '\n'}, {'\r'}, {'\n'}};

        private final String text;
        private int position;

        LiteralScanner(@NotNull String text, int position) {
            this.text = text;
            this.position = position;
        }

        @Override
        public char[][] getLegalLineDelimiters() {
            return LINE_DELIMITERS;
        }

        @Override
        public int getColumn() {
            // The text counts as one line: the rules only want to know whether a character precedes, and looking for the line
            // start at every token would take minutes on a long line
            return position;
        }

        @Override
        public int getOffset() {
            return position;
        }

        @Override
        public int read() {
            // Also moves at the end: the rules take back every read, that of EOF too
            int current = position++;
            return current < text.length() ? text.charAt(current) : current == text.length() ? '\n' : EOF;
        }

        @Override
        public void unread() {
            position--;
        }
    }
}
