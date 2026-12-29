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
package com.seizia.chromite.ui.swing;

import org.fife.ui.rsyntaxtextarea.OccurrenceMarker;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.TokenMaker;
import org.fife.ui.rsyntaxtextarea.TokenMakerFactory;
import org.fife.ui.rsyntaxtextarea.TokenTypes;
import org.fife.ui.rsyntaxtextarea.modes.SQLTokenMaker;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.sql.SQLDialect;

import javax.swing.text.Segment;
import java.util.*;
import java.util.function.Supplier;

/**
 * SQL 편집기 구문 강조의 단어 분류: RSyntaxTextArea SQL 토크나이저의 결과를 연결의 SQL 방언과 SSMS 색 규칙으로 고친다.
 *
 * 설계:
 * <ul>
 *     <li>RSyntaxTextArea {@link SQLTokenMaker}는 고정된 단어 목록을 쓴다. {@code COUNT}, {@code SUM}은 예약어,
 *     {@code COALESCE}, {@code GETDATE}, {@code OVER}는 일반 이름, {@code ,}·{@code ;}는 이름, {@code a.b}의 {@code .}은 실수로 나온다.
 *     문자열·주석·숫자 경계는 맞으므로 토크나이저는 그대로 쓰고, 한 줄의 토큰 목록을 받은 뒤 종류만 바꾼다
 *     (여러 줄 주석·문자열의 상태는 줄 끝 토큰으로 이어지는데, 그 토큰은 바꾸지 않는다).</li>
 *     <li>단어 분류는 SWT 편집기({@code SQLRuleManager}, {@code SQLWordRule})와 같다: 방언의 예약어 중 FUNCTION/OTHER 종류는 함수,
 *     KEYWORD는 키워드, TYPE은 자료형이고, 연결되어 있으면 방언의 자료형·함수 목록을 더한다. 함수 이름은 뒤에 {@code (}가 오거나
 *     키워드가 아니면 함수다({@code LEFT JOIN}의 LEFT는 키워드, {@code LEFT(x)}는 함수). 방언이 모르는 단어는 토크나이저의 분류를 둔다.</li>
 *     <li>SSMS 규칙(design-spec "SQL 구문 색"): T-SQL 논리 연산자({@code ALL AND ANY BETWEEN EXISTS IN LIKE NOT OR SOME})와
 *     {@code IS}, {@code NULL}은 연산자(회색), {@code DATEADD}·{@code DATEDIFF} 같은 날짜 함수의 첫 인수인 날짜 부분({@code SECOND} 등)은 함수 색,
 *     {@code N'...'}의 {@code N}은 문자열, {@code @변수}와 {@code :매개변수}는 변수, {@code @@ROWCOUNT} 같은 시스템 변수는 함수 색이다.
 *     문장 부호({@code , ; .})는 연산자이고, 한정자 뒤({@code a.Count})의 단어는 이름이다.</li>
 *     <li>방언은 편집기의 연결에서 얻는다(연결되어 있으면 데이터 소스의 방언, 아니면 드라이버의 스크립트 방언, 연결이 없으면 표준 SQL).
 *     편집기가 연결을 바꾸면 {@link Words}를 새로 만들어 문서 전체를 다시 칠한다.</li>
 *     <li>한 줄 주석이 어디서 시작하는지도 방언이 정한다({@code SQLDialect.getSingleLineComments}, 문장 나누기의 {@code SQLRuleManager}와
 *     같은 목록). 토크나이저는 {@code --}를 늘 주석으로 읽는데 MySQL·MariaDB는 {@code -- }(공백·탭·줄 끝)만 주석이고 {@code #}도 주석이다.
 *     그래서 토크나이저의 주석이 방언의 주석 기호로 시작하지 않으면 첫 {@code -}를 연산자로 두고 줄의 나머지를 코드로 다시 읽으며
 *     ({@link ClassifyingTokenMaker#addCode}), 코드 토큰이 방언의 주석 기호로 시작하면 거기서 줄 끝까지를 주석으로 둔다. 방언 기호가
 *     공백으로 끝나면 줄 끝도 그 공백이다(줄 바꿈은 공백 문자, 서버도 {@code --} 뒤 줄 바꿈을 주석으로 읽는다). 토크나이저를 방언별로
 *     새로 만들지 않은 것은 문자열·블록 주석·숫자 경계가 이미 맞기 때문이다.</li>
 *     <li>토크나이저가 모르는 방언의 따옴표 이름({@code SQLDialect.getIdentifierQuoteStrings}, MySQL·MariaDB의 백틱)은 닫는 따옴표까지
 *     이름 하나로 두고 그 뒤를 코드로 다시 읽는다({@link Words#quotedNameEnd}). 그래야 {@code `a#b`}·{@code `x -- y`} 안의 기호가 주석을
 *     시작하지 않는다. 토크나이저가 스스로 읽는 {@code "..."}(문자열)와 {@code [...]}(대괄호 이름)는 전과 같다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성: 방언 기반 함수·키워드·자료형 분류와 SSMS 연산자·날짜 부분·변수 규칙 (docs/chromite/design-spec.md "편집기 글꼴과 SQL 색")
 * - 2026-11-17 방언의 문장 접두어({@code SQLDialect.getStatementPrefixLength})의 대괄호를 대괄호 이름 하나로 칠하지 않고 부분으로 나눔
 *   ({@link ClassifyingTokenMaker#addPart}): {@code NODE[data('n1')]}이 이름 + 대괄호 이름(PREPROCESSOR)으로 보였다. 무엇이 접두어인지는
 *   방언만 안다(앱 변경 #139, docs/chromite/swing-sql-exec-safety.md "문장 접두어")
 * - 2026-12-02 편집기의 줄 주석 토글(Ctrl+/)이 넣는 기호를 방언의 한 줄 주석 기호로({@code ClassifyingTokenMaker.getLineCommentStartAndEnd}):
 *   토크나이저의 고정된 {@code --}는 MySQL·MariaDB에서 주석이 아니라 서버 오류가 났다(앱 변경 #209, docs/chromite/shortcuts.md)
 * - 2026-12-02 위 줄 주석 기호를 지움: Ctrl+/는 이제 Chromite의 주석 토글({@code SqlEditCommands.toggleComment})이고 RSyntaxTextArea의
 *   줄 주석 토글(그 기호의 유일한 사용처)은 어떤 키에도 걸려 있지 않다(앱 변경 #220)
 * - 2026-12-03 한 줄 주석의 시작을 방언의 한 줄 주석 기호로({@link Words#startsLineComment}, {@link ClassifyingTokenMaker#addChecked}):
 *   MySQL·MariaDB에서 {@code --SELECT 1}이 주석 색이었으나 서버는 식으로 실행했고({@code SELECT 5--1} = 6), {@code #} 주석은 주석 색이
 *   아니었다(앱 변경 #218, docs/chromite/design-spec.md "단어 분류")
 * - 2026-12-03 방언의 따옴표 이름(백틱)을 이름 하나로({@link Words#quotedNameEnd}): 위 변경으로 {@code `a#b`}·{@code `x -- y`} 안의
 *   기호부터 줄 끝까지가 주석 색이 되었다(앱 변경 #218 검토)
 * - 2026-12-15 같은 낱말 강조가 대소문자를 가리지 않음({@link ClassifyingTokenMaker#getOccurrenceMarker}, {@link SqlOccurrenceMarker}):
 *   SWT처럼 {@code Album}에서 {@code ALBUM}도 강조 (작업 412, SWT 대조 B-S35, docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-12-29 아주 긴 줄과 낱말은 조각으로 보임: 한 줄 30만 자에서 편집기가 멈췄다 ({@link LongLineTokenMaker}, 작업 1232,
 *   docs/chromite/swing-sql-editor-ergonomics.md "아주 긴 줄")
 */
final class SqlTokenClassifier {

    private static final Log log = Log.getLog(SqlTokenClassifier.class);

    /**
     * T-SQL logical operators (Microsoft Learn "Logical operators (Transact-SQL)") and IS, NULL: SSMS "SQL Operator" color.
     */
    private static final Set<String> OPERATOR_WORDS = Set.of(
        "all", "and", "any", "between", "exists", "in", "like", "not", "or", "some", "is", "null");
    /**
     * Functions whose first argument is a date part (Microsoft Learn DATEADD, DATEDIFF, DATEDIFF_BIG, DATENAME, DATEPART,
     * DATETRUNC, DATE_BUCKET).
     */
    private static final Set<String> DATE_PART_FUNCTIONS = Set.of(
        "dateadd", "datediff", "datediff_big", "datename", "datepart", "datetrunc", "date_bucket");
    /**
     * Date part names and abbreviations of those functions.
     */
    private static final Set<String> DATE_PARTS = Set.of(
        "year", "yy", "yyyy", "quarter", "qq", "q", "month", "mm", "m", "dayofyear", "dy", "y", "day", "dd", "d",
        "week", "wk", "ww", "weekday", "dw", "w", "hour", "hh", "minute", "mi", "n", "second", "ss", "s",
        "millisecond", "ms", "microsecond", "mcs", "nanosecond", "ns", "tzoffset", "tz", "iso_week", "isowk", "isoww");

    private SqlTokenClassifier() {
    }

    /**
     * Keyword, type and function names of one SQL dialect, in lower case.
     */
    static final class Words {

        static final Words STANDARD = of(BasicSQLDialect.INSTANCE, null);

        private final Map<String, DBPKeywordType> words = new HashMap<>();
        private final Set<String> functions = new HashSet<>();
        // The dialect's statement prefix recognizer (SQLDialect.getStatementPrefixLength)
        @NotNull
        private final SQLDialect dialect;
        // The dialect's single-line comment starts (MySQL "-- ", "--\t", "#")
        @NotNull
        private final String[] lineComments;
        // The dialect's identifier quotes the lexer does not read itself (MySQL backtick)
        private final List<String[]> nameQuotes = new ArrayList<>();

        private Words(@NotNull SQLDialect dialect) {
            this.dialect = dialect;
            String[] comments = dialect.getSingleLineComments();
            this.lineComments = comments == null ? new String[0] : comments;
            String[][] quotes = dialect.getIdentifierQuoteStrings();
            if (quotes != null) {
                for (String[] quote : quotes) {
                    // The lexer reads "..." as a string and [...] as a bracketed name
                    if (quote != null && quote.length >= 2 && !CommonUtils.isEmpty(quote[0]) && !CommonUtils.isEmpty(quote[1])
                        && !quote[0].equals("\"") && !quote[0].equals("'") && !quote[0].equals("[")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        nameQuotes.add(quote);
                    }
                }
            }
        }

        /**
         * The last index of a quoted name of the dialect that starts at {@code index} (a doubled closing quote is part of the
         * name), {@code lineEnd - 1} when it is not closed on this line, or -1 when no such name starts there.
         */
        int quotedNameEnd(char[] array, int index, int lineEnd) {
            for (String[] quote : nameQuotes) {
                if (!startsWith(array, index, lineEnd, quote[0])) {
                    continue;
                }
                int i = index + quote[0].length();
                while (i < lineEnd) {
                    if (startsWith(array, i, lineEnd, quote[1])) {
                        if (!startsWith(array, i + quote[1].length(), lineEnd, quote[1])) {
                            return i + quote[1].length() - 1;
                        }
                        i += 2 * quote[1].length();
                    } else {
                        i++;
                    }
                }
                return lineEnd - 1;
            }
            return -1;
        }

        private static boolean startsWith(char[] array, int index, int lineEnd, @NotNull String text) {
            if (index + text.length() > lineEnd) {
                return false;
            }
            for (int k = 0; k < text.length(); k++) {
                if (array[index + k] != text.charAt(k)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Whether a single-line comment of the dialect starts at {@code index} of a line that ends at {@code lineEnd}.
         * A comment start that ends in white space also matches at the end of the line: the line break is that white space.
         */
        boolean startsLineComment(char[] array, int index, int lineEnd) {
            for (String comment : lineComments) {
                if (CommonUtils.isEmpty(comment)) {
                    continue;
                }
                int k = 0;
                while (k < comment.length() && index + k < lineEnd && array[index + k] == comment.charAt(k)) {
                    k++;
                }
                if (k == comment.length() || index + k == lineEnd && comment.substring(k).isBlank()) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The words of the connection's dialect.
         */
        @NotNull
        static Words of(@Nullable DBPDataSourceContainer container) {
            if (container == null) {
                return STANDARD;
            }
            DBPDataSource dataSource = container.isConnected() ? container.getDataSource() : null;
            if (dataSource != null) {
                return of(dataSource.getSQLDialect(), dataSource);
            }
            try {
                return of(container.getScriptDialect().createInstance(), null);
            } catch (Exception e) {
                log.debug("Can't create the SQL dialect of " + container.getName(), e);
                return STANDARD;
            }
        }

        @NotNull
        private static Words of(@NotNull SQLDialect dialect, @Nullable DBPDataSource dataSource) {
            Words result = new Words(dialect);
            for (String word : dialect.getReservedWords()) {
                DBPKeywordType type = dialect.getKeywordType(word);
                String key = word.toLowerCase(Locale.ROOT);
                // Functions without parentheses have the type OTHER (as in SQLRuleManager)
                if (type == DBPKeywordType.FUNCTION || type == DBPKeywordType.OTHER) {
                    result.functions.add(key);
                } else {
                    result.words.put(key, type == DBPKeywordType.TYPE ? DBPKeywordType.TYPE : DBPKeywordType.KEYWORD);
                }
            }
            // Data types and functions of the server are known when connected (as in SQLRuleManager)
            if (dataSource != null) {
                for (String type : dialect.getDataTypes(dataSource)) {
                    result.words.put(type.toLowerCase(Locale.ROOT), DBPKeywordType.TYPE);
                }
                for (String function : dialect.getFunctions()) {
                    result.functions.add(function.toLowerCase(Locale.ROOT));
                }
            }
            return result;
        }
    }

    /**
     * Token maker factory of one text area: its SQL token maker reads the text area's current {@link Words}.
     */
    static final class Factory extends TokenMakerFactory {
        private final Supplier<Words> words;

        Factory(@NotNull Supplier<Words> words) {
            this.words = words;
        }

        @Override
        protected TokenMaker getTokenMakerImpl(String key) {
            return new LongLineTokenMaker(new ClassifyingTokenMaker(words));
        }

        @Override
        public Set<String> keySet() {
            return Set.of(SyntaxConstants.SYNTAX_STYLE_SQL);
        }
    }

    /**
     * RSyntaxTextArea's SQL tokenizer with the token types corrected per line.
     */
    static final class ClassifyingTokenMaker extends SQLTokenMaker {
        private final Supplier<Words> words;
        private final List<Token> lineTokens = new ArrayList<>();
        // Per line: the document offsets of the parts of a statement prefix's brackets and their types (see addPart)
        private final Map<Integer, Integer> prefixParts = new HashMap<>();
        private int lineStart;
        private int lineEnd;
        @Nullable
        private Words lineWords;
        // Per line: the tokens up to the line end are added (addChecked), the lexer's further tokens are dropped
        private boolean restAdded;
        // Per line: a single-line comment runs to the line end, its further parts (hyperlinks) stay comment
        private boolean inLineComment;
        // Per line: the code read again (addCode) ends in an open string or block comment that goes on in the next line
        private boolean openEnd;
        // Reads a line's rest again as code; a plain lexer, so it never calls back into this one
        @Nullable
        private SQLTokenMaker codeLexer;
        @Nullable
        private OccurrenceMarker occurrenceMarker;

        ClassifyingTokenMaker(@NotNull Supplier<Words> words) {
            this.words = words;
        }

        /**
         * Other occurrences of the name at the caret in any letter case: SQL names and keywords are not case-sensitive
         * (SWT marked occurrences ignoring case).
         */
        @Override
        public OccurrenceMarker getOccurrenceMarker() {
            if (occurrenceMarker == null) {
                occurrenceMarker = new SqlOccurrenceMarker(super.getOccurrenceMarker());
            }
            return occurrenceMarker;
        }

        @Override
        public Token getTokenList(Segment text, int initialTokenType, int startOffset) {
            lineWords = words.get();
            lineStart = text.offset;
            lineEnd = text.offset + text.count;
            restAdded = false;
            inLineComment = false;
            openEnd = false;
            prefixParts.clear();
            Token first = super.getTokenList(text, initialTokenType, startOffset);
            if (restAdded && !openEnd && currentToken != null && currentToken.getType() != TokenTypes.NULL) {
                // The lexer ended the line in a string or block comment that starts inside the dialect's line comment
                super.addNullToken();
            }
            lineTokens.clear();
            for (Token t = first; t != null && t.isPaintable(); t = t.getNextToken()) {
                lineTokens.add(t);
            }
            classify(lineTokens, lineWords);
            // The prefix's own words (meta, data, all) keep the keyword color: the SSMS rules above would make ALL an operator
            for (Token t : lineTokens) {
                Integer type = prefixParts.get(t.getOffset());
                if (type != null) {
                    t.setType(type);
                }
            }
            return first;
        }

        @Override
        public void addToken(char[] array, int start, int end, int tokenType, int startOffset) {
            if (!restAdded) {
                restAdded = addChecked(array, start, end, tokenType, startOffset);
            }
        }

        @Override
        public void addToken(char[] array, int start, int end, int tokenType, int startOffset, boolean hyperlink) {
            // The lexer's hyperlinks inside a comment after the line's rest was added are dropped with it
            if (!restAdded) {
                super.addToken(array, start, end, tokenType, startOffset, hyperlink);
            }
        }

        @Override
        public void addNullToken() {
            // An open string or block comment of the code read again goes on in the next line
            if (!openEnd) {
                super.addNullToken();
            }
        }

        /**
         * Adds one token, with the dialect's single-line comments instead of the lexer's {@code --} and the dialect's quoted
         * names the lexer does not know.
         *
         * @return whether the tokens up to the line end were added, so the lexer's further tokens of the line are dropped
         */
        private boolean addChecked(char[] array, int start, int end, int tokenType, int startOffset) {
            Words current = lineWords;
            if (current != null && !inLineComment) {
                if (tokenType == TokenTypes.COMMENT_EOL && !current.startsLineComment(array, start, lineEnd)) {
                    // No comment in this dialect (MySQL "--x"): the lexer's comment always starts with "--", its first '-' is
                    // an operator and the rest is code
                    addPart(array, start, start, TokenTypes.OPERATOR, startOffset);
                    addCode(array, start + 1, startOffset + 1);
                    return true;
                }
                int nameEnd = isCode(tokenType) ? current.quotedNameEnd(array, start, lineEnd) : -1;
                if (nameEnd >= 0) {
                    // A quoted name the lexer does not know (MySQL `a#b`): one name, so nothing in it starts a comment; the rest
                    // after it is code
                    addPart(array, start, nameEnd, TokenTypes.IDENTIFIER, startOffset);
                    addCode(array, nameEnd + 1, startOffset + nameEnd + 1 - start);
                    return true;
                }
                if (isCode(tokenType) && current.startsLineComment(array, start, lineEnd)) {
                    // A comment the lexer does not know (MySQL "#")
                    inLineComment = true;
                    addPart(array, start, lineEnd - 1, TokenTypes.COMMENT_EOL, startOffset);
                    return true;
                }
            }
            if (tokenType == TokenTypes.COMMENT_EOL) {
                inLineComment = true;
            }
            addPart(array, start, end, tokenType, startOffset);
            return false;
        }

        /**
         * Adds the rest of the line from {@code from} as code: lexed again from the normal state, each token checked again
         * ({@link #addChecked}), so a later {@code -- } or {@code #} of the dialect is still a comment and a later quoted name
         * still one name.
         */
        private void addCode(char[] array, int from, int startOffset) {
            if (from >= lineEnd) {
                return;
            }
            if (codeLexer == null) {
                codeLexer = new SQLTokenMaker();
            }
            // Copied first: a token checked below may lex its own rest with the same lexer
            List<int[]> parts = new ArrayList<>();
            int lastType = TokenTypes.NULL;
            for (Token t = codeLexer.getTokenList(new Segment(array, from, lineEnd - from), TokenTypes.NULL, startOffset);
                 t != null; t = t.getNextToken()) {
                lastType = t.getType();
                if (t.isPaintable()) {
                    parts.add(new int[]{t.getTextOffset(), t.getTextOffset() + t.length() - 1, t.getType(), t.getOffset(), t.isHyperlink() ? 1 : 0});
                }
            }
            for (int[] part : parts) {
                if (part[4] == 1) {
                    super.addToken(array, part[0], part[1], part[2], part[3], true);
                } else if (addChecked(array, part[0], part[1], part[2], part[3])) {
                    return;
                }
            }
            openEnd = lastType != TokenTypes.NULL;
        }

        /**
         * Whether a token of this type is code that can start a comment or a quoted name: not a string, comment, bracketed
         * name or white space, whose text may continue from the line before.
         */
        private static boolean isCode(int tokenType) {
            return switch (tokenType) {
                case TokenTypes.NULL, TokenTypes.WHITESPACE, TokenTypes.COMMENT_EOL, TokenTypes.COMMENT_MULTILINE,
                     TokenTypes.COMMENT_DOCUMENTATION, TokenTypes.COMMENT_KEYWORD, TokenTypes.COMMENT_MARKUP,
                     TokenTypes.LITERAL_CHAR, TokenTypes.LITERAL_STRING_DOUBLE_QUOTE, TokenTypes.LITERAL_BACKQUOTE,
                     TokenTypes.ERROR_CHAR, TokenTypes.ERROR_STRING_DOUBLE, TokenTypes.PREPROCESSOR -> false;
                default -> true;
            };
        }

        /**
         * The lexer reads {@code [ ... ]} as one bracketed name (SQL Server), so a statement prefix of the connection's
         * dialect such as {@code NODE[data('n1')]} became a name and a bracketed name. When the word before the brackets and
         * the brackets are a whole prefix for the dialect ({@code SQLDialect.getStatementPrefixLength}), the brackets are
         * added as their parts: punctuation, the word after the opening bracket and the dialect's keywords as keywords, quoted
         * names as strings, bare names as names.
         */
        private void addPart(char[] array, int start, int end, int tokenType, int startOffset) {
            Words current = lineWords;
            if (tokenType != TokenTypes.PREPROCESSOR || current == null || array[start] != '[' || !isPrefixBrackets(current, array, start, end)) {
                super.addToken(array, start, end, tokenType, startOffset);
                return;
            }
            int i = start;
            while (i <= end) {
                char c = array[i];
                int partEnd;
                int type;
                if (Character.isWhitespace(c)) {
                    partEnd = i;
                    while (partEnd + 1 <= end && Character.isWhitespace(array[partEnd + 1])) {
                        partEnd++;
                    }
                    type = TokenTypes.WHITESPACE;
                } else if (c == '\'' || c == '"') {
                    partEnd = i + 1;
                    while (partEnd < end && array[partEnd] != c) {
                        partEnd++;
                    }
                    type = c == '\'' ? TokenTypes.LITERAL_CHAR : TokenTypes.LITERAL_STRING_DOUBLE_QUOTE;
                } else if (isNameChar(c)) {
                    partEnd = i;
                    while (partEnd + 1 <= end && isNameChar(array[partEnd + 1])) {
                        partEnd++;
                    }
                    String word = new String(array, i, partEnd - i + 1).toLowerCase(Locale.ROOT);
                    type = current.words.containsKey(word) || previousIs(array, start, i, '[')
                        ? TokenTypes.RESERVED_WORD : TokenTypes.IDENTIFIER;
                } else {
                    partEnd = i;
                    type = TokenTypes.OPERATOR;
                }
                int offset = startOffset + (i - start);
                if (type == TokenTypes.RESERVED_WORD || type == TokenTypes.OPERATOR) {
                    prefixParts.put(offset, type);
                }
                super.addToken(array, i, partEnd, type, offset);
                i = partEnd + 1;
            }
        }

        private boolean isPrefixBrackets(@NotNull Words current, char[] array, int start, int end) {
            // The word just before the brackets, on this line
            int wordEnd = start - 1;
            while (wordEnd >= lineStart && Character.isWhitespace(array[wordEnd])) {
                wordEnd--;
            }
            int wordStart = wordEnd;
            while (wordStart - 1 >= lineStart && isNameChar(array[wordStart - 1])) {
                wordStart--;
            }
            if (wordEnd < lineStart || wordStart > wordEnd) {
                return false;
            }
            String candidate = new String(array, wordStart, end - wordStart + 1);
            return current.dialect.getStatementPrefixLength(candidate) == candidate.length();
        }

        /**
         * Whether the first significant character before {@code index} inside the brackets is {@code c}.
         */
        private static boolean previousIs(char[] array, int start, int index, char c) {
            for (int k = index - 1; k >= start; k--) {
                if (!Character.isWhitespace(array[k])) {
                    return array[k] == c;
                }
            }
            return false;
        }
    }

    /**
     * Corrects the token types of one line.
     */
    static void classify(@NotNull List<Token> tokens, @NotNull Words words) {
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            int type = token.getType();
            String lexeme = token.getLexeme();
            if (type == TokenTypes.LITERAL_NUMBER_FLOAT && lexeme.chars().noneMatch(Character::isDigit)) {
                // A lone '.' (qualified names) is lexed as a number
                token.setType(TokenTypes.OPERATOR);
            } else if (type == TokenTypes.IDENTIFIER && (lexeme.equals("@") || lexeme.equals("?"))) { //$NON-NLS-1$ //$NON-NLS-2$
                classifyVariable(tokens, i);
            } else if (type == TokenTypes.IDENTIFIER && lexeme.length() > 1 && lexeme.charAt(0) == ':' && isWord(lexeme.substring(1))) {
                classifyNamedParameter(tokens, i);
            } else if (isWordToken(type) && isWord(lexeme)) {
                classifyWord(tokens, i, words);
            } else if (type == TokenTypes.IDENTIFIER && lexeme.chars().noneMatch(SqlTokenClassifier::isNameChar)) {
                // Punctuation (',' ';') is lexed as an identifier; SSMS shows it in the operator color
                token.setType(TokenTypes.OPERATOR);
            }
        }
    }

    private static void classifyWord(@NotNull List<Token> tokens, int index, @NotNull Words words) {
        Token token = tokens.get(index);
        if (token.getType() == TokenTypes.VARIABLE || token.getType() == TokenTypes.FUNCTION && isAdjacentTo(tokens, index, "@")) { //$NON-NLS-1$
            return; // classified with its '@'
        }
        String word = token.getLexeme().toLowerCase(Locale.ROOT);
        Token next = index + 1 < tokens.size() ? tokens.get(index + 1) : null;
        if (word.equals("n") && next != null && next.getType() == TokenTypes.LITERAL_CHAR //$NON-NLS-1$
            && next.getOffset() == token.getEndOffset()) {
            token.setType(TokenTypes.LITERAL_CHAR); // N'...' Unicode string
            return;
        }
        Token previous = previousSignificant(tokens, index);
        if (previous != null && previous.isSingleChar('.')) {
            token.setType(TokenTypes.IDENTIFIER); // qualified name part
            return;
        }
        if (OPERATOR_WORDS.contains(word)) {
            token.setType(TokenTypes.OPERATOR);
            return;
        }
        if (DATE_PARTS.contains(word) && previous != null && previous.isSingleChar('(')) {
            Token function = previousSignificant(tokens, tokens.indexOf(previous));
            if (function != null && DATE_PART_FUNCTIONS.contains(function.getLexeme().toLowerCase(Locale.ROOT))) {
                token.setType(TokenTypes.FUNCTION);
                return;
            }
        }
        DBPKeywordType keywordType = words.words.get(word);
        Token following = nextSignificant(tokens, index);
        boolean call = following != null && following.isSingleChar('(');
        if (call && DATE_PART_FUNCTIONS.contains(word)) {
            // Not in every dialect's function list, but their date part arguments are colored as functions
            token.setType(TokenTypes.FUNCTION);
            return;
        }
        if (words.functions.contains(word)) {
            if (keywordType == null || call) {
                token.setType(TokenTypes.FUNCTION);
                return;
            }
        }
        if (keywordType == DBPKeywordType.KEYWORD) {
            token.setType(TokenTypes.RESERVED_WORD);
        } else if (keywordType == DBPKeywordType.TYPE) {
            token.setType(TokenTypes.DATA_TYPE);
        }
    }

    /**
     * {@code :name} parameters, lexed as one identifier; {@code ::name} is a cast (PostgreSQL), not a parameter.
     */
    private static void classifyNamedParameter(@NotNull List<Token> tokens, int index) {
        Token token = tokens.get(index);
        Token previous = index > 0 ? tokens.get(index - 1) : null;
        if (previous != null && previous.isSingleChar(':') && previous.getEndOffset() == token.getOffset()) {
            previous.setType(TokenTypes.OPERATOR);
            token.setType(TokenTypes.IDENTIFIER);
        } else {
            token.setType(TokenTypes.VARIABLE);
        }
    }

    /**
     * {@code @name} variables, {@code @@name} system variables and {@code ?} parameters. The lexer splits {@code @name}
     * into '@' and the name (a keyword when the name is one), so both tokens get the variable color.
     */
    private static void classifyVariable(@NotNull List<Token> tokens, int index) {
        Token token = tokens.get(index);
        if (token.isSingleChar('?')) {
            token.setType(TokenTypes.VARIABLE);
            return;
        }
        Token previous = index > 0 ? tokens.get(index - 1) : null;
        if (previous != null && previous.isSingleChar('@') && previous.getEndOffset() == token.getOffset()) {
            return; // second '@' of '@@', classified with the first
        }
        int nameIndex = index + 1;
        boolean system = false;
        if (token.isSingleChar('@') && nameIndex < tokens.size() && tokens.get(nameIndex).isSingleChar('@')
            && tokens.get(nameIndex).getOffset() == token.getEndOffset()) {
            system = true;
            nameIndex++;
        }
        if (nameIndex >= tokens.size()) {
            return;
        }
        Token name = tokens.get(nameIndex);
        if (name.getOffset() != tokens.get(nameIndex - 1).getEndOffset() || !isWord(name.getLexeme())) {
            return;
        }
        int type = system ? TokenTypes.FUNCTION : TokenTypes.VARIABLE;
        for (int i = index; i <= nameIndex; i++) {
            tokens.get(i).setType(type);
        }
    }

    private static boolean isAdjacentTo(@NotNull List<Token> tokens, int index, @NotNull String lexeme) {
        return index > 0 && tokens.get(index - 1).getLexeme().equals(lexeme)
            && tokens.get(index - 1).getEndOffset() == tokens.get(index).getOffset();
    }

    @Nullable
    private static Token previousSignificant(@NotNull List<Token> tokens, int index) {
        for (int i = index - 1; i >= 0; i--) {
            if (!tokens.get(i).isCommentOrWhitespace()) {
                return tokens.get(i);
            }
        }
        return null;
    }

    @Nullable
    private static Token nextSignificant(@NotNull List<Token> tokens, int index) {
        for (int i = index + 1; i < tokens.size(); i++) {
            if (!tokens.get(i).isCommentOrWhitespace()) {
                return tokens.get(i);
            }
        }
        return null;
    }

    private static boolean isWordToken(int type) {
        return switch (type) {
            case TokenTypes.IDENTIFIER, TokenTypes.RESERVED_WORD, TokenTypes.RESERVED_WORD_2, TokenTypes.FUNCTION,
                 TokenTypes.DATA_TYPE, TokenTypes.LITERAL_BOOLEAN -> true;
            default -> false;
        };
    }

    private static boolean isWord(@NotNull String lexeme) {
        return !lexeme.isEmpty() && (Character.isLetter(lexeme.charAt(0)) || lexeme.charAt(0) == '_')
            && lexeme.chars().allMatch(SqlTokenClassifier::isNameChar);
    }

    private static boolean isNameChar(int c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c == '@';
    }
}
