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
package com.seizia.chromite.model.sql;

import org.eclipse.core.runtime.Platform;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.runtime.DBRFinder;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKeyColumn;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.MimeTypes;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.util.*;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL Utils
 *
 * 설계: 데이터로 만든 문장(SQL 생성, SQL 내보내기, 저장할 변경의 스크립트)의 값은 {@link #convertValueToSQL} 하나로 만든다. 값 처리기의
 * NATIVE 글자가 리터럴이고, 사용자 정의 객체·컬렉션은 방언이 생성자를 알리면({@link SQLDialect#supportsTypeConstructor}) 구성원마다 같은
 * 변환을 다시 해 형식 생성자 호출로 쓴다. 구성원의 리터럴 규칙(문자열 따옴표, 방언의 날짜 리터럴, NULL)을 그대로 쓰기 위해서다.
 * 처리기가 리터럴로 만들지 않은 값은 변환이 리터럴로 만든다: 드라이버가 준 글자(숫자 열의 숫자 글자는 그대로)는 문자열 리터럴, 바이트 배열은
 * 방언의 이진 리터럴, 빈 글자 내용은 {@code ''}. 그대로 쓰면 리터럴이 아니거나(돈 {@code $12.34}, {@code 2001:db8::1}) 값 자리가 비었다.
 *
 * 변경 이력:
 * - 2026-12-16 Chromite: 생성자가 있는 방언(Oracle)에서 객체·컬렉션 값을 {@code SCHEMA.TYPE(…)}로({@link #convertTypeConstructorToSQL}).
 *   전에는 그리드 글자({@code [Seoul, 04524]})가 값 자리에 들어가 문장이 실행되지 않았다. 카탈로그 형식이 없는 값은 표시 글자를 담은
 *   주석으로 써서 실패하는 자리를 드러낸다 (결함 425, docs/chromite/swing-result-generate-sql.md "구조체 값")
 * - 2026-12-17 Chromite: 처리기가 리터럴로 만들지 않은 값({@link #convertValueToSQLFormat}): 숫자·비트·기타 열의 드라이버 글자(PostgreSQL money·
 *   varbit, MariaDB inet6, SQL Server sql_variant)를 문자열 리터럴로, 바이트 배열(SQL Server geometry)을 이진 리터럴로, 빈 CLOB·XML을
 *   {@code ''}로. 전에는 글자 그대로 들어가 문장이 실행되지 않았다 (결함 431, docs/chromite/swing-result-generate-sql.md "결과 칸의 SQL 값")
 * - 2026-12-20 Chromite: 문장 끝 구분자는 {@link #getStatementEnd} 한 규칙으로({@link #generateScript}와 DDL을 잇는 곳들). 글이 주석으로
 *   끝나면 구분자가 주석 안에 들어가 문장이 끝나지 않았다(결함 517, docs/chromite/table-ddl-read-errors.md "끝의 구분자")
 * - 2026-12-21 Chromite: {@code getScriptDescription}의 설명(500자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 658, docs/chromite/model-fixes.md "다른 번들의 글 자르기와 두 반쪽 문자")
 * - 2026-12-21 Chromite: 부르는 곳이 없던 {@code getScriptDescription}을 지움 (작업 667, docs/chromite/model-fixes.md
 *   "작업 중 찾은 죽은 코드와 틀린 주석")
 * - 2026-12-26 Chromite: {@link #getExecutedText}(서버가 실행하는 주석의 표시를 지운 글)를 {@code SQLReadOnlyCheck}에서 옮김. 실행 확인의
 *   판단({@code SQLSemanticProcessor.isSelectQuery})도 같은 글을 봄 (작업 724, docs/chromite/swing-sql-exec-safety.md "읽기만 하는 글의 증명")
 * - 2026-12-26 Chromite: {@link #splitFullIdentifier}가 따옴표 안에 두 번 쓴 닫는 따옴표를 이름의 글자로 봄. 전에는 거기서 이름을 잘라
 *   {@code "a""b".t}가 세 부분이 되었다 (작업 744, docs/chromite/model-fixes.md "따옴표가 든 이름 싸기와 나누기")
 * - 2026-12-27 Chromite: {@link #fixLineFeeds}가 홀로 있는 CR을 CRLF가 아니라 LF로 바꿔 글의 길이를 지킴. 길이가 늘어 그 뒤의 매개변수 값과
 *   오류 자리가 밀렸다 (작업 861, docs/chromite/model-fixes.md "CR로 끝낸 주석 뒤의 매개변수 자리")
 * - 2026-12-27 Chromite: {@link #maskDialectLineComments}가 역따옴표 이름의 역슬래시를 이스케이프로 보지 않음. {@code `e\`} 뒤의 {@code #} 주석을
 *   못 지워 WHERE 없는 DELETE를 묻지 않았다 (작업 866, docs/chromite/model-fixes.md "MySQL·MariaDB의 역슬래시로 끝나는 이름 읽기")
 * - 2026-12-27 Chromite: 그것을 방언에 물음({@link SQLDialect#isBackslashPlainInBackticks}) (작업 872, docs/chromite/model-fixes.md
 *   "SQL 포맷터와 역슬래시")
 * - 2026-12-28 Chromite: 부르는 곳이 없던 {@code getConstraintCondition}을 지움. 조건은 앞에 쓴 열 이름을 알아야 한다 (작업 967,
 *   docs/chromite/swing-grid-column-filters.md "별칭이 있는 열")
 * - 2026-12-28 Chromite: 처리기가 주는 리터럴({@link DBDValueHandler#getValueLiteral})을 그대로 씀 (작업 980,
 *   docs/chromite/swing-data-transfer.md "기하 값")
 * - 2026-12-29 Chromite: 외래 키 없이 이름으로 짝지은 복합 키의 조인 조건({@link #generateTableJoin})을 AND로 이음. 전에는 붙여 써서 문장이
 *   실행되지 않았다. 양쪽이 모두 테이블의 키 전체인 열 하나는 이름으로 짝짓지 않음. 저마다 {@code id}를 가진 두 테이블이 {@code id = id}로 이어져
 *   실행은 되지만 틀린 행을 보였다 (작업 1171, docs/chromite/swing-explorer-object-actions.md "조인 생성")
 * - 2026-12-29 Chromite: {@link #convertStreamToSQL}이 읽지 못한 큰 값을 NULL로 쓰지 않고 오류를 냄 (작업 1020,
 *   docs/chromite/swing-data-transfer.md "읽지 못한 큰 값")
 * - 2026-12-30 Chromite: {@link #toCommentLines}: 이름처럼 서버가 준 글을 주석으로 쓸 때 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public final class SQLUtils {

    private static final Log log = Log.getLog(SQLUtils.class);

    public static final Pattern PATTERN_SIMPLE_NAME = Pattern.compile("[a-z][a-z0-9_]*", Pattern.CASE_INSENSITIVE);

    private static final String CHROMITE_DDL_COMMENT = "-- DDL generated by ";
    private static final String CHROMITE_DDL_WARNING = "-- WARNING: It may differ from actual native database DDL";
    private static final String CHROMITE_SCRIPT_DELIMITER = "$$";
    // What ends a line comment on the servers. A CRLF is one line break
    private static final Pattern LINE_BREAK = Pattern.compile("\\r\\n|\\r|\\n"); //$NON-NLS-1$
    // In place of a value statements cannot write: its type name and display text ({@link #convertTypeConstructorToSQL})
    private static final String NO_SQL_VALUE_COMMENT = "/* %s value without SQL form: %s */";
    private static final Pattern NUMBER_LITERAL = Pattern.compile("[-+]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][-+]?\\d+)?");

    @Nullable
    public static String stripTransformations(@Nullable String query) {
        return query;
        //        if (!query.contains(TOKEN_TRANSFORM_START)) {
        //            return query;
        //        } else {
        //            return PATTERN_XFORM.matcher(query).replaceAll("");
        //        }
    }

    public static boolean isCommentLine(@NotNull SQLDialect dialect, @NotNull String line) {
        for (String slc : dialect.getSingleLineComments()) {
            if (line.startsWith(slc)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Comment text fragment location information
     *
     * @param start             comment position in the original SQL text
     * @param length            if the comment fragment
     * @param accumulatedOffset total amount of comment characters dropped after this comment,
     *                          e.g. difference between the non-commented text positions in original vs clean SQL text
     * @param cleanPosition     position of the corresponding location in the clean SQL text,
     *                          e.g. start-prevComment.accumulatedOffset
     *
     */
    public record CommentEntry(
        int start,
        int length,
        int accumulatedOffset,
        int cleanPosition
    ) {
    }

    /**
     * SQL comments collection result
     *
     * @param originalSqlText containing comments
     * @param cleanSqlText    the same as original but with comments extracted
     * @param comments        extracted comment entries from the original text augmented with position's mapping information
     */
    public record CommentsCollectionResult(
        @NotNull
        String originalSqlText,
        @NotNull
        String cleanSqlText,
        @NotNull
        CommentEntry[] comments
    ) {
    }

    @NotNull
    public static CommentsCollectionResult collectComments(
        @NotNull String sqlText,
        @Nullable Pair<String, String> mlComments,
        @Nullable String[] slComments
    ) {
        // prepare regex pattern to match all the comments according to dialect
        List<String> subpatterns = new ArrayList<>();
        if (mlComments != null) {
            String prefix = Pattern.quote(mlComments.getFirst());
            String suffix = Pattern.quote(mlComments.getSecond());
            subpatterns.add(prefix + "(((?!" + suffix + ")(.|[\\r\\n]))*)" + suffix);
        }
        if (slComments != null) {
            for (String prefix : slComments) {
                subpatterns.add(Pattern.quote(prefix) + "[^\\n\\r]*");
            }
        }
        String anyCommentPattern = "((" + String.join(")|(", subpatterns) + "))";
        Pattern p = Pattern.compile(anyCommentPattern + "([\\r\\n\\s]" + anyCommentPattern + ")*+");

        // extract all the comments and collect their location info in one go
        Matcher m = p.matcher(sqlText);
        List<CommentEntry> comments = new LinkedList<>();
        String cleanSqlText = m.replaceAll(
            new Function<>() {
                private int accumulatedOffset = 0;

                @NotNull
                @Override
                public String apply(@NotNull MatchResult mr) {
                    int length = mr.end() - mr.start();
                    int cleanPosition = mr.start() - this.accumulatedOffset;
                    this.accumulatedOffset += length;
                    comments.add(new CommentEntry(mr.start(), length, this.accumulatedOffset, cleanPosition));
                    return "";
                }
            }
        );

        return new CommentsCollectionResult(sqlText, cleanSqlText, comments.toArray(CommentEntry[]::new));
    }

    @NotNull
    public static String stripComments(@NotNull SQLDialect dialect, @NotNull String query) {
        Pair<String, String> multiLineComments = dialect.getMultiLineComments();
        return stripComments(
            query,
            multiLineComments == null ? null : multiLineComments.getFirst(),
            multiLineComments == null ? null : multiLineComments.getSecond(),
            dialect.getSingleLineComments()
        );
    }

    /**
     * Blanks out dialect-specific single-line comments (e.g. MySQL #) that JSQLParser doesn't recognize.
     * Comment prefixes found inside string or identifier literals are left untouched.
     */
    @NotNull
    public static String maskDialectLineComments(@NotNull SQLDialect dialect, @NotNull String sql) {
        List<String> extraCommentPrefixes = ArrayUtils.safeArray(dialect.getSingleLineComments()).stream()
            .filter(prefix -> !CommonUtils.isEmpty(prefix) && !prefix.startsWith(SQLConstants.SL_COMMENT))
            .toList();
        if (extraCommentPrefixes.isEmpty()) {
            return sql;
        }
        String[][] identifierQuotes = dialect.getIdentifierQuoteStrings();
        String[][] quotes = identifierQuotes == null
            ? dialect.getStringQuoteStrings()
            : ArrayUtils.concatArrays(dialect.getStringQuoteStrings(), identifierQuotes);
        char escapeChar = dialect.getStringEscapeCharacter();
        StringBuilder result = new StringBuilder(sql);
        int pos = 0;
        while (pos < sql.length()) {
            String[] quote = quoteStartingAt(sql, pos, quotes);
            if (escapeChar != 0 && sql.charAt(pos) == escapeChar) {
                pos += 2; // skip an escaped char, so a stray "\'" can't open a phantom string
            } else if (quote != null) {
                pos = skipQuoted(sql, pos, quote, "`".equals(quote[0]) && dialect.isBackslashPlainInBackticks() ? 0 : escapeChar);
            } else if (sql.startsWith(SQLConstants.SL_COMMENT, pos)) {
                pos = getLineEnd(sql, pos);
            } else if (sql.startsWith(SQLConstants.ML_COMMENT_START, pos)) {
                int end = sql.indexOf(SQLConstants.ML_COMMENT_END, pos + 2);
                pos = end < 0 ? sql.length() : end + 2;
            } else if (startsWithAny(sql, pos, extraCommentPrefixes)) {
                int lineEnd = getLineEnd(sql, pos);
                result.replace(pos, lineEnd, " ".repeat(lineEnd - pos));
                pos = lineEnd;
            } else {
                pos++;
            }
        }
        return result.toString();
    }

    /**
     * The text with the marks of the comments whose content the server runs ({@link SQLDialect#getExecutableCommentPrefixes}:
     * the opening, the version number after it and the closing) replaced by spaces, so that the content reads as statement
     * text at the same offsets. A version number counts whatever it is: whether the server runs the content depends on the
     * server's version and kind (MySQL keeps {@code /*M!} a comment, MariaDB skips {@code /*!} numbers of MySQL 5.7 and
     * later), which is not known without asking the server. A check then judges such a comment although the server skips
     * it: a refusal or question for a statement that would not run, never a miss. Strings (with the dialect's escape character),
     * quoted names, the dialect's line comments and other block comments are skipped; a block comment ends at its first
     * closing, as the server and the script parser end it. Returns the text itself when nothing is replaced.
     */
    @NotNull
    public static String getExecutedText(@NotNull SQLDialect dialect, @NotNull String text) {
        String[] prefixes = dialect.getExecutableCommentPrefixes();
        if (prefixes.length == 0 || !text.contains("/*")) { //$NON-NLS-1$
            return text;
        }
        List<String> lineComments = ArrayUtils.safeArray(dialect.getSingleLineComments()).stream()
            .filter(prefix -> !CommonUtils.isEmpty(prefix))
            .toList();
        char escape = dialect.getStringEscapeCharacter();
        StringBuilder executed = null;
        // The closing of the executable comment whose content is being read; -1 outside one
        int contentEnd = -1;
        int i = 0;
        int length = text.length();
        while (i < length) {
            if (contentEnd >= 0 && i > contentEnd) {
                // A string or a comment inside the content ran past its closing
                contentEnd = -1;
            }
            char c = text.charAt(i);
            if (i == contentEnd) {
                contentEnd = -1;
                i += 2;
            } else if (c == '\'' || c == '"' || c == '`') {
                String quote = String.valueOf(c);
                i = skipQuoted(text, i, new String[] {quote, quote}, c == '`' ? 0 : escape);
            } else if (startsWithAny(text, i, lineComments)) {
                int lineEnd = text.indexOf('\n', i);
                i = lineEnd < 0 ? length : lineEnd + 1;
            } else if (c == '/' && i + 1 < length && text.charAt(i + 1) == '*') {
                int commentEnd = text.indexOf("*/", i + 2); //$NON-NLS-1$
                if (commentEnd < 0) {
                    break;
                }
                int content = contentEnd < 0 ? executableContentStart(text, i, commentEnd, prefixes) : -1;
                if (content < 0) {
                    i = commentEnd + 2;
                } else {
                    if (executed == null) {
                        executed = new StringBuilder(text);
                    }
                    for (int k = i; k < content; k++) {
                        executed.setCharAt(k, ' ');
                    }
                    executed.setCharAt(commentEnd, ' ');
                    executed.setCharAt(commentEnd + 1, ' ');
                    contentEnd = commentEnd;
                    i = content;
                }
            } else {
                i++;
            }
        }
        return executed == null ? text : executed.toString();
    }

    /**
     * Where the content of an executable comment opening at {@code from} starts (after the opening and its version number),
     * or -1 when the block comment there is an ordinary one.
     */
    private static int executableContentStart(@NotNull String text, int from, int commentEnd, @NotNull String[] prefixes) {
        for (String prefix : prefixes) {
            if (text.startsWith(prefix, from)) {
                int content = from + prefix.length();
                while (content < commentEnd && text.charAt(content) >= '0' && text.charAt(content) <= '9') {
                    content++;
                }
                return content;
            }
        }
        return -1;
    }

    /**
     * Finds the position of the first single-line comment marker.
     * Markers inside a string literal or a quoted identifier are ignored.
     *
     * @param dialect the dialect providing the comment marker and the quoting rules
     * @param sql     the SQL to scan
     * @param start   the index to start scanning from
     * @return the position of the comment marker, or -1 if there is none
     */
    public static int findLineCommentPos(@NotNull SQLDialect dialect, @NotNull CharSequence sql, int start) {
        String[] slComments = dialect.getSingleLineComments();
        if (ArrayUtils.isEmpty(slComments) || CommonUtils.isEmpty(slComments[0])) {
            return -1;
        }
        String slComment = slComments[0];
        String[][] stringQuotes = dialect.getStringQuoteStrings();
        String[][] identifierQuotes = dialect.getIdentifierQuoteStrings();
        char escapeChar = dialect.getStringEscapeCharacter();
        int pos = start;
        while (pos < sql.length()) {
            String[] stringQuote = quoteStartingAt(sql, pos, stringQuotes);
            if (stringQuote != null) {
                pos = skipQuoted(sql, pos, stringQuote, escapeChar);
                continue;
            }
            String[] identifierQuote = identifierQuotes == null
                ? null
                : quoteStartingAt(sql, pos, identifierQuotes);
            if (identifierQuote != null) {
                // Identifiers escape a quote by doubling it, so escapeChar must not consume the closing quote
                pos = skipQuoted(sql, pos, identifierQuote, (char) 0);
                continue;
            }
            if (startsWith(sql, slComment, pos)) {
                return pos;
            }
            pos++;
        }
        return -1;
    }

    /**
     * What to write after a statement's text so that it ends with the delimiter. Comments at the end of the text do not end
     * the statement, and a delimiter written right after a line comment would be part of the comment: a definition the
     * server keeps with its comments (SQL Server modules), a DDL whose last part is the comment of a part that could not be
     * read ({@code SQLDatabasePersistActionComment.makeReadErrorComment}).
     *
     * @param delimiter     the delimiter to write (compared without surrounding white space)
     * @param lineSeparator written before the delimiter when the text ends inside a line comment
     * @return empty when the text before its trailing comments ends with the delimiter or holds no statement (only comments);
     * the delimiter on a line of its own when the text ends inside a line comment; the delimiter otherwise
     */
    @NotNull
    public static String getStatementEnd(
        @NotNull SQLDialect dialect,
        @NotNull String text,
        @NotNull String delimiter,
        @NotNull String lineSeparator
    ) {
        List<String> lineComments = ArrayUtils.safeArray(dialect.getSingleLineComments()).stream()
            .filter(marker -> !CommonUtils.isEmpty(marker))
            .toList();
        Pair<String, String> blockComment = dialect.getMultiLineComments();
        String[][] stringQuotes = dialect.getStringQuoteStrings();
        String[][] identifierQuotes = dialect.getIdentifierQuoteStrings();
        char escapeChar = dialect.getStringEscapeCharacter();
        // The text is read from its start: a comment marker inside a string or a quoted identifier is not a comment
        int codeEnd = 0;
        boolean endsInLineComment = false;
        int pos = 0;
        while (pos < text.length()) {
            endsInLineComment = false;
            String[] stringQuote = stringQuotes == null ? null : quoteStartingAt(text, pos, stringQuotes);
            String[] identifierQuote = stringQuote != null || identifierQuotes == null ? null : quoteStartingAt(text, pos, identifierQuotes);
            if (stringQuote != null) {
                pos = skipQuoted(text, pos, stringQuote, escapeChar);
                codeEnd = pos;
            } else if (identifierQuote != null) {
                // Identifiers escape a quote by doubling it, so escapeChar must not consume the closing quote
                pos = skipQuoted(text, pos, identifierQuote, (char) 0);
                codeEnd = pos;
            } else if (blockComment != null && startsWith(text, blockComment.getFirst(), pos)) {
                int end = text.indexOf(blockComment.getSecond(), pos + blockComment.getFirst().length());
                pos = end < 0 ? text.length() : end + blockComment.getSecond().length();
            } else if (startsWithAny(text, pos, lineComments)) {
                pos = getLineEnd(text, pos);
                endsInLineComment = pos == text.length();
            } else {
                if (!Character.isWhitespace(text.charAt(pos))) {
                    codeEnd = pos + 1;
                }
                pos++;
            }
        }
        String statement = text.substring(0, codeEnd);
        if (statement.isBlank() || statement.endsWith(delimiter.strip())) {
            return "";
        }
        return endsInLineComment ? lineSeparator + delimiter : delimiter;
    }

    @Nullable
    private static String[] quoteStartingAt(@NotNull CharSequence sql, int pos, @NotNull String[][] quotes) {
        for (String[] quote : quotes) {
            if (startsWith(sql, quote[0], pos)) {
                return quote;
            }
        }
        return null;
    }

    private static int skipQuoted(@NotNull CharSequence sql, int openPos, @NotNull String[] quote, char escapeChar) {
        String close = quote[1];
        int pos = openPos + quote[0].length();
        while (pos < sql.length()) {
            if (escapeChar != 0 && sql.charAt(pos) == escapeChar) {
                pos += 2;
            } else if (startsWith(sql, close, pos)) {
                return pos + close.length();
            } else {
                pos++;
            }
        }
        return sql.length();
    }

    private static boolean startsWithAny(@NotNull String sql, int pos, @NotNull List<String> prefixes) {
        for (String prefix : prefixes) {
            if (sql.startsWith(prefix, pos)) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWith(@NotNull CharSequence sql, @NotNull String prefix, int offset) {
        if (offset < 0 || offset > sql.length() - prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (sql.charAt(offset + i) != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int getLineEnd(@NotNull String sql, int pos) {
        while (pos < sql.length() && sql.charAt(pos) != '\n' && sql.charAt(pos) != '\r') {
            pos++;
        }
        return pos;
    }

    @NotNull
    public static String[] extractComments(@NotNull SQLDialect dialect, @NotNull String query) {
        if (query.isEmpty()) {
            return new String[0];
        }

        SQLCommentScanner scanner = new SQLCommentScanner(
            dialect.getMultiLineComments(),
            dialect.getSingleLineComments(),
            query
        );

        List<String> comments = new ArrayList<>();
        while (scanner.hasNext()) {
            comments.add(scanner.next());
        }
        return comments.toArray(new String[0]);
    }


    /**
     * Removes both multi-line and single-line comments from an SQL query
     */
    @NotNull
    public static String stripComments(
        @NotNull String query,
        @Nullable String mlCommentStart,
        @Nullable String mlCommentEnd,
        @NotNull String[] slComments
    ) {
        int startPos;
        int endPos;
        for (startPos = 0; startPos < query.length(); startPos++) {
            if (!Character.isWhitespace(query.charAt(startPos))) {
                break;
            }
        }
        for (endPos = query.length() - 1; endPos > startPos; endPos--) {
            if (!Character.isWhitespace(query.charAt(endPos))) {
                break;
            }
        }

        String leading = "";
        String trailing = "";
        if (startPos > 0) {
            leading = query.substring(0, startPos);
        }
        if (endPos < query.length() - 1) {
            trailing = query.substring(endPos + 1);
        }
        query = query.trim();
        query = removeMlComments(query, mlCommentStart, mlCommentEnd);
        query = removeSlComments(query, slComments);
        if ((mlCommentStart != null && query.startsWith(mlCommentStart))) { //for remove if there's comments after comments
            query = stripComments(query, mlCommentStart, mlCommentEnd, slComments);
        }
        return leading + query + trailing;
    }

    @NotNull
    private static String removeMlComments(
        @NotNull String query,
        @Nullable String mlCommentStart,
        @Nullable String mlCommentEnd
    ) {
        if (mlCommentStart != null && mlCommentEnd != null) {
            int startPos = query.indexOf(mlCommentStart);
            while (startPos != -1) {
                int endPos = query.indexOf(mlCommentEnd, startPos + mlCommentStart.length());
                if (endPos != -1) { //remove multiline comment
                    query = query.substring(0, startPos) + query.substring(endPos + mlCommentEnd.length());
                } else { //non closed comment
                    query = query.substring(0, startPos); // to prevent infinity recursion
                    break;
                }
                startPos = query.indexOf(mlCommentStart);
            }
        }
        return query;
    }

    @NotNull
    private static String removeSlComments(@NotNull String query, @NotNull String[] slComments) {
        for (String slComment : slComments) {
            while (query.startsWith(slComment)) {
                int crPos = query.indexOf('\n');
                if (crPos == -1) {
                    // Query is comment line - return empty
                    query = "";
                    break;
                } else {
                    query = query.substring(crPos).trim();
                }
            }
        }
        return query;
    }

    @NotNull
    public static List<String> splitFilter(@Nullable String filter) {
        if (CommonUtils.isEmpty(filter)) {
            return Collections.emptyList();
        }
        return CommonUtils.splitString(filter, ',');
    }

    public static boolean matchesAnyLike(@NotNull String string, @NotNull Collection<String> likes) {
        for (String like : likes) {
            if (matchesLike(string, like)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isLikePattern(@NotNull String like) {
        return like.indexOf('%') != -1 || like.indexOf('*') != -1 || like.indexOf('_') != -1
            || like.indexOf('?') != -1; // || like.indexOf('_') != -1;
    }

    @NotNull
    public static String makeLikePattern(@NotNull String like) {
        StringBuilder result = new StringBuilder();

        for (int i = 0; i < like.length(); i++) {
            char c = like.charAt(i);
            if (c == '*') {
                result.append(".*");
            } else if (c == '?' || c == '_') {
                result.append(".");
            } else if (c == '%') {
                result.append(".*");
            } else if (Character.isLetterOrDigit(c)) {
                result.append(c);
            } else if (c == '(' || c == ')' || c == '[' || c == ']') {
                result.append('\\').append(c);
            } else if (c == '+' || c == '^' || c == '$' || c == '.' || c == '|' || c == '{' || c == '}') {
                result.append('\\').append(c);
            } else if (c == '\\') {
                if (i < like.length() - 1) {
                    char nc = like.charAt(i + 1);
                    if (nc == '_' || nc == '*' || nc == '?' || nc == '.' || nc == '%') {
                        result.append("\\").append(nc);
                        i++;
                    } else {
                        result.append("\\");
                    }
                }
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    @NotNull
    public static String makeRegexFromLike(@NotNull String clause) {
        final StringBuilder sb = new StringBuilder();
        for (int index = 0, length = clause.length(); index < length; index++) {
            final char ch = clause.charAt(index);
            if (ch == '%') {
                if (index > 0 && index < length - 1) {
                    sb.append(".*");
                }
            } else {
                if (index == 0) {
                    sb.append('^');
                }
                sb.append(ch == '_' ? '.' : ch);
                if (index == length - 1) {
                    sb.append('$');
                }
            }
        }
        return sb.toString();
    }

    @NotNull
    public static String makeSQLLike(@NotNull String like) {
        return like.replace("*", "%").replace("?", "_");
    }

    @NotNull
    public static String makeGlobFromSqlLikePattern(@NotNull String sqlLikePattern) {

        StringBuilder result = new StringBuilder();
        for (int i = 0; i < sqlLikePattern.length(); i++) {
            char charAtI = sqlLikePattern.charAt(i);
            switch (charAtI) {
                //fixme currently we allow users to use "*" in a wildcards.
                case '_' -> result.append('?');
                case '%' -> result.append('*');
                case '?' -> result.append("\\?");
                default -> result.append(charAtI);
            }
        }
        return result.toString();
    }

    public static boolean matchesLike(@NotNull String string, @NotNull String like) {
        Pattern pattern = Pattern.compile(makeLikePattern(like), Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
        return pattern.matcher(string).matches();
    }

    public static void appendValue(@NotNull StringBuilder buffer, @NotNull DBSTypedObject type, @NotNull Object value) {
        if (type.getDataKind() == DBPDataKind.NUMERIC || type.getDataKind() == DBPDataKind.BOOLEAN) {
            buffer.append(value);
        } else {
            buffer.append('\'').append(value).append('\'');
        }
    }

    public static boolean isStringQuoted(@NotNull DBSObject object, @NotNull String string) {
        return object.getDataSource().getSQLDialect().isQuotedString(string);
    }

    @NotNull
    public static String quoteString(@NotNull DBPObject object, @NotNull String string) {
        return getDialectFromObject(object).getQuotedString(string);
    }

    @NotNull
    public static String quoteString(@NotNull DBSObject object, @NotNull String string) {
        return quoteString(object.getDataSource(), string);
    }

    @NotNull
    public static String quoteString(@NotNull DBPDataSource dataSource, @NotNull String string) {
        return dataSource.getSQLDialect().getQuotedString(string);
    }

    @NotNull
    public static String escapeString(@NotNull DBPDataSource dataSource, @NotNull String string) {
        return dataSource.getSQLDialect().escapeString(string);
    }

    @NotNull
    public static String unQuoteString(@NotNull DBPDataSource dataSource, @NotNull String string) {
        if (string.length() > 1 && string.charAt(0) == '\'' && string.charAt(string.length() - 1) == '\'') {
            return dataSource.getSQLDialect().unEscapeString(string.substring(1, string.length() - 1));
        }
        return string;
    }

    @NotNull
    public static String getFirstKeyword(@NotNull SQLDialect dialect, @NotNull String query) {
        query = stripComments(dialect, query);
        int startPos = 0;
        int endPos = -1;
        for (int i = 0; i < query.length(); i++) {
            if (Character.isLetterOrDigit(query.charAt(i))) {
                startPos = i;
                break;
            }
        }
        for (int i = startPos; i < query.length(); i++) {
            if (Character.isWhitespace(query.charAt(i))) {
                endPos = i;
                break;
            }
        }
        if (endPos == -1) {
            return query;
        }
        return query.substring(startPos, endPos);
    }

    /**
     * Removes \\r characters from query.
     * Actually this is done specially for Oracle due to some bug in it's driver
     * @return normalized query.
     */
    @NotNull
    public static String makeUnifiedLineFeeds(@Nullable DBPDataSource dataSource, @NotNull String query) {
        SQLDialect dialect = SQLUtils.getDialectFromDataSource(dataSource);
        if (!dialect.isCRLFBroken()) {
            return query;
        }
        if (query.indexOf('\r') == -1) {
            return query;
        }
        StringBuilder result = new StringBuilder(query.length());
        for (int i = 0; i < query.length(); i++) {
            char c = query.charAt(i);
            if (c == '\r') {
                continue;
            }
            result.append(c);
        }
        return result.toString();
    }

    public static void appendLikeCondition(@NotNull StringBuilder sql, @NotNull String value, boolean not, @Nullable SQLDialect dialect) {
        value = makeSQLLike(value);
        if (value.contains("%") || value.contains("_")) {
            if (not) {
                sql.append(" NOT");
            }
            sql.append(" LIKE ?");
            if (dialect instanceof SQLDialectRelational dialectRelational &&
                dialectRelational.getLikeEscapeClause(SQLConstants.DEFAULT_LIKE_ESCAPE) != null) {
                sql.append(dialectRelational.getLikeEscapeClause(SQLConstants.DEFAULT_LIKE_ESCAPE));
            }
        } else {
            sql.append(not ? "<>?" : "=?");
        }
    }

    public static boolean appendFirstClause(@NotNull StringBuilder sql, boolean firstClause) {
        if (firstClause) {
            sql.append(" WHERE ");
        } else {
            sql.append(" AND ");
        }
        return false;
    }

    @NotNull
    public static String trimQueryStatement(@NotNull SQLSyntaxManager syntaxManager, @NotNull String sql, boolean trimDelimiter) {
        // This is called only when use selects query (i.e. no automatic query detection)
        if (sql.isEmpty() || !trimDelimiter) {
            // Do not trim delimiter
            return sql;
        }

        // Here we cur trailing query delimiter. most of DBs don't expect it in the end of query
        // However Oracle REQUIRES that block queries (e.g. DDL like CREATE PROCEDURE) must have trailing delimiter
        // So we check whether this query is a block query (by checking for all SQL dialect block delimiters)
        String trailingSpaces = "";
        {
            int trailingSpacesCount = 0;
            for (int i = sql.length() - 1; i >= 0; i--) {
                if (!Character.isWhitespace(sql.charAt(i))) {
                    break;
                }
                trailingSpacesCount++;
            }
            if (trailingSpacesCount > 0) {
                trailingSpaces = sql.substring(sql.length() - trailingSpacesCount);
                sql = sql.substring(0, sql.length() - trailingSpacesCount);
            }
        }
        for (String statementDelimiter : syntaxManager.getStatementDelimiters()) {
            if (!sql.endsWith(statementDelimiter) && sql.length() > statementDelimiter.length()) {
                continue;
            }
            if (Character.isAlphabetic(statementDelimiter.charAt(0))) {
                // Delimiter is alphabetic (e.g. "GO") so it must be prefixed with whitespace
                char lastChar = sql.charAt(sql.length() - statementDelimiter.length() - 1);
                if (Character.isUnicodeIdentifierPart(lastChar)) {
                    break;
                }
            }
            // Remove trailing delimiter only if it is not block end
            boolean isBlockQuery = false;
            String trimmed = sql.substring(0, sql.length() - statementDelimiter.length());
            {
                String test = trimmed.toUpperCase().trim();
                String[][] blockBoundStrings = syntaxManager.getDialect().getBlockBoundStrings();
                if (blockBoundStrings != null) {
                    for (String[] blocks : blockBoundStrings) {
                        int endIndex = test.lastIndexOf(blocks[1]);
                        if (endIndex > 0) {
                            // This is a block query if it ends with 'END' or with 'END id'
                            if (test.endsWith(blocks[1])) {
                                isBlockQuery = true;
                                break;
                            } else {
                                String afterEnd = test.substring(endIndex + blocks[1].length()).trim();
                                if (afterEnd.chars().noneMatch(Character::isWhitespace)) {
                                    isBlockQuery = true;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
            if (!isBlockQuery) {
                sql = trimmed;
            }
            break;
        }
        return sql + trailingSpaces;
    }

    public static boolean isBlockStartKeyword(@NotNull SQLDialect dialect, @NotNull String keyword) {
        String[][] blockBoundStrings = dialect.getBlockBoundStrings();
        if (blockBoundStrings != null) {
            for (String[] block : blockBoundStrings) {
                if (block.length > 0 && keyword.equalsIgnoreCase(block[0])) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isBlockEndKeyword(@NotNull SQLDialect dialect, @NotNull String keyword) {
        String[][] blockBoundStrings = dialect.getBlockBoundStrings();
        if (blockBoundStrings != null) {
            for (String[] block : blockBoundStrings) {
                if (block.length > 1 && keyword.equalsIgnoreCase(block[1])) {
                    return true;
                }
            }
        }
        return false;
    }

    @NotNull
    public static SQLDialect getDialectFromObject(@Nullable DBPObject object) {
        if (object instanceof DBSObject dbsObject) {
            DBPDataSource dataSource = dbsObject.getDataSource();
            return getDialectFromDataSource(dataSource);
        }
        return BasicSQLDialect.INSTANCE;
    }

    @NotNull
    public static SQLDialect getDialectFromDataSource(@Nullable DBPDataSource dataSource) {
        return dataSource == null ? BasicSQLDialect.INSTANCE : dataSource.getSQLDialect();
    }

    public static void appendConditionString(
        @NotNull DBDDataFilter filter,
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        @NotNull StringBuilder query,
        boolean inlineCriteria
    ) throws DBException {
        appendConditionString(filter, dataSource, conditionTable, query, inlineCriteria, false);
    }

    public static void appendConditionString(
        @NotNull DBDDataFilter filter,
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        @NotNull StringBuilder query,
        boolean inlineCriteria,
        boolean subQuery
    ) throws DBException {
        dataSource.getSQLDialect().getQueryGenerator().appendConditionString(
            filter,
            dataSource,
            conditionTable,
            query,
            inlineCriteria,
            subQuery
        );
    }

    public static void appendConditionString(
        @NotNull DBDDataFilter filter,
        @NotNull List<DBDAttributeConstraint> constraints,
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        @NotNull StringBuilder query,
        boolean inlineCriteria,
        boolean subQuery
    ) throws DBException {
        dataSource.getSQLDialect().getQueryGenerator().appendConditionString(
            filter,
            constraints,
            dataSource,
            conditionTable,
            query,
            inlineCriteria,
            subQuery
        );
    }

    public static void appendOrderString(
        @NotNull DBDDataFilter filter,
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        boolean subQuery,
        @NotNull StringBuilder query
    ) {
        dataSource.getSQLDialect()
            .getQueryGenerator()
            .appendOrderString(filter, dataSource, conditionTable, subQuery, query);
    }

    @NotNull
    private static String getStringValue(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDAttributeConstraint constraint,
        boolean inlineCriteria,
        @Nullable Object value
    ) {
        String strValue;
        if (constraint.getAttribute() == null) {
            // We have only attribute name
            if (value instanceof CharSequence) {
                strValue = dataSource.getSQLDialect().getQuotedString(value.toString());
            } else {
                strValue = CommonUtils.toString(value);
            }
        } else if (inlineCriteria) {
            strValue = convertValueToSQL(dataSource, constraint.getAttribute(), value);
        } else {
            strValue = dataSource.getSQLDialect().getTypeCastClause(constraint.getAttribute(), "?", true);
        }
        return strValue;
    }

    public static int getConstraintOrderIndex(@NotNull DBDDataFilter dataFilter, @NotNull DBDAttributeConstraint constraint) {
        int index = ArrayUtils.indexOf(dataFilter.getConstraints(), constraint);
        return index == -1 ? index : index + 1;
    }

    @NotNull
    public static String convertValueToSQL(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject attribute, @Nullable Object value) {
        DBDValueHandler valueHandler = DBUtils.findValueHandler(dataSource, attribute);

        return convertValueToSQL(dataSource, attribute, valueHandler, value, DBDDisplayFormat.NATIVE, false);
    }

    @NotNull
    public static String convertValueToSQL(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject attribute,
        @NotNull DBDValueHandler valueHandler,
        @Nullable Object value,
        @NotNull DBDDisplayFormat displayFormat,
        boolean isInCondition
    ) {
        if (DBUtils.isNullValue(value)) {
            return SQLConstants.NULL_VALUE;
        }

        return dataSource.getSQLDialect().getTypeCastClause(
            attribute,
            convertValueToSQLFormat(dataSource, attribute, valueHandler, value, displayFormat), isInCondition
        );
    }

    @NotNull
    private static String convertValueToSQLFormat(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject attribute,
        @NotNull DBDValueHandler valueHandler,
        @Nullable Object value,
        @NotNull DBDDisplayFormat displayFormat
    ) {
        if (DBUtils.isNullValue(value)) {
            return SQLConstants.NULL_VALUE;
        }

        if ((value instanceof DBDComposite || value instanceof DBDCollection) && dataSource.getSQLDialect().supportsTypeConstructor()) {
            return convertTypeConstructorToSQL(dataSource, attribute, valueHandler, value, displayFormat);
        }

        SQLDialect sqlDialect = dataSource.getSQLDialect();
        if (value instanceof byte[] bytes) {
            // Bytes a handler gave as the value (a SQL Server geometry): the dialect's binary literal, as content bytes.
            // Their display text is hex digits without the literal's prefix, which is no literal
            return sqlDialect.getNativeBinaryFormatter().toString(bytes, 0, bytes.length);
        }
        String literal = valueHandler.getValueLiteral(dataSource, attribute, value);
        if (literal != null) {
            return literal;
        }

        String strValue;

        if (value instanceof DBDContent dbdContent) {
            strValue = convertStreamToSQL(dbdContent, dataSource);
        } else {
            strValue = valueHandler.getValueDisplayString(attribute, value, displayFormat);
        }

        DBPDataKind dataKind = attribute.getDataKind();
        switch (dataKind) {
            case CONTENT -> {
                if (value instanceof DBDContent contentValue) {
                    String contentType = contentValue.getContentType();
                    if (!contentType.startsWith(MimeTypes.TEXT) && CommonUtils.isNotEmpty(strValue)) {
                        // Non-text context. Use as-is
                        return strValue;
                    } else if (contentType.startsWith(MimeTypes.TEXT) && strValue != null) {
                        // Quote text/json, text/xml, etc... An empty text too: as it is, it would leave no value at all
                        return sqlDialect.getQuotedString(strValue);
                    }
                }
            }
            case STRING -> {
                if (strValue != null) {
                    return sqlDialect.getQuotedString(strValue);
                }
            }
            case ROWID -> {
                if (strValue != null && !sqlDialect.isQuotedString(strValue)) {
                    // Quote ROWIDs by default
                    return sqlDialect.getQuotedString(strValue);
                }
            }
        }
        if (value instanceof String text && text.equals(strValue) && !(dataKind == DBPDataKind.NUMERIC && isNumberLiteral(text))) {
            // Text the driver gave for a value of another kind (PostgreSQL money and bit varying, MariaDB inet6), whose
            // handler did not make it a literal of its type (as the MySQL bit handler does, b'…'): a string literal, which the database converts to the column's type, as the text it gave.
            // Written as it is, "$12.34", "101" or "2001:db8::1" is no literal or a different value, and "" leaves no value
            return sqlDialect.getQuotedString(text);
        }
        if (strValue != null) {
            return sqlDialect.escapeScriptValue(attribute, value, strValue);
        }
        return SQLConstants.NULL_VALUE;
    }

    /**
     * Whether a text is a number as SQL writes it ({@code 12}, {@code -0.50}, {@code 1.5E300}).
     */
    private static boolean isNumberLiteral(@NotNull String text) {
        return NUMBER_LITERAL.matcher(text).matches();
    }

    /**
     * A non-NULL object or collection value as its type's constructor call, {@code SCHEMA.TYPE(member, …)}, each member
     * (attribute or element) converted again by {@link #convertValueToSQL} with its own type and handler, so strings are
     * quoted, dates are the dialect's date literals, NULL members are NULL and nested objects and collections are
     * constructors too. A NULL value never gets here, so {@code TYPE(NULL, NULL)} (a value whose members are NULL) stays
     * distinct from NULL.
     * <p>
     * Native display text is not used for this: a collection's display text is made of its elements' native text
     * ({@code JDBCCollection.makeArrayString}), so constructor text there would change what the grid shows.
     * <p>
     * A value whose type the catalog does not name (a structure read without a resolved type, a collection whose column
     * type name the catalog does not find) has no constructor. Like DDL that is not available ({@code -- … not available}), it becomes a
     * comment holding its display text, so the statement fails where the value is instead of writing text that looks like
     * a value but is not one.
     */
    @NotNull
    private static String convertTypeConstructorToSQL(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject attribute,
        @NotNull DBDValueHandler valueHandler,
        @NotNull Object value,
        @NotNull DBDDisplayFormat displayFormat
    ) {
        List<String> members = new ArrayList<>();
        String typeName;
        try {
            if (value instanceof DBDComposite composite) {
                typeName = getConstructorTypeName(composite.getDataType());
                for (DBSAttributeBase member : composite.getAttributes()) {
                    members.add(convertValueToSQL(
                        dataSource, member, DBUtils.findValueHandler(dataSource, member), composite.getAttributeValue(member),
                        displayFormat, false));
                }
            } else {
                DBDCollection collection = (DBDCollection) value;
                // A collection knows only its element type: the collection type is the column's
                DBSDataType collectionType = attribute instanceof DBSTypedObjectEx typedObject ? typedObject.getDataType() : null;
                if (collectionType == null) {
                    // A column without its table's attribute (SQL export, an expression): the type its type name names,
                    // which reading the value resolved already (JDBCCollection.makeCollectionFromArray), so it is cached
                    collectionType = DBUtils.resolveDataType(new VoidProgressMonitor(), dataSource, attribute.getFullTypeName());
                }
                typeName = getConstructorTypeName(collectionType);
                for (int i = 0; i < collection.getItemCount(); i++) {
                    members.add(convertValueToSQL(
                        dataSource, collection.getComponentType(), collection.getComponentValueHandler(), collection.getItem(i),
                        displayFormat, false));
                }
            }
        } catch (DBException e) {
            log.debug("Can't read the members of a " + attribute.getFullTypeName() + " value", e);
            typeName = null;
        }
        if (typeName == null) {
            return String.format(
                NO_SQL_VALUE_COMMENT,
                withoutBlockCommentSigns(attribute.getFullTypeName()),
                withoutBlockCommentSigns(valueHandler.getValueDisplayString(attribute, value, DBDDisplayFormat.UI)));
        }
        return typeName + "(" + String.join(", ", members) + ")";
    }

    @NotNull
    private static String withoutBlockCommentSigns(@NotNull String text) {
        return text.replace("/*", "/ *").replace("*/", "* /");
    }

    /**
     * The name statements use for a user-defined type: the qualified name of the catalog type, null for a type the catalog
     * does not name (the structure type of a value read without its type).
     */
    @Nullable
    private static String getConstructorTypeName(@Nullable DBSDataType dataType) {
        return dataType instanceof DBPQualifiedObject qualified ? qualified.getFullyQualifiedName(DBPEvaluationContext.DML) : null;
    }

    @Nullable
    public static String convertStreamToSQL(
        @NotNull DBDContent content,
        @NotNull DBPDataSource dataSource
    ) {
        try {
            DBRProgressMonitor monitor = new VoidProgressMonitor();
            if (!content.isNull() && ContentUtils.isTextContent(content)) {
                return ContentUtils.getContentStringValue(monitor, content);
            } else {
                byte[] binValue = ContentUtils.getContentBinaryValue(monitor, content);
                if (binValue == null) {
                    return SQLConstants.NULL_VALUE;
                }
                return dataSource.getSQLDialect().getNativeBinaryFormatter().toString(binValue, 0, binValue.length);
            }
        } catch (DBCException | RuntimeException | OutOfMemoryError e) {
            throw new DBRuntimeException("Can't read the contents of a large value", e);
        }
    }

    @Nullable
    public static String getColumnTypeModifiers(
        @Nullable DBPDataSource dataSource,
        @Nullable DBSTypedObject column,
        @NotNull String typeName,
        @NotNull DBPDataKind dataKind
    ) {
        if (column == null) {
            return null;
        }
        if (dataSource == null) {
            return null;
        }
        return dataSource.getSQLDialect().getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    @NotNull
    public static String generateEntityAlias(@NotNull DBSEntity entity, @NotNull DBRFinder<Boolean, String> aliasFinder) {
        String name = entity.getName();
        if (CommonUtils.isEmpty(name)) {
            return name;
        }

        SQLDialect dialect = entity.getDataSource().getSQLDialect();
        StringBuilder buf = new StringBuilder();
        boolean prevNonLetter = true;
        char prevChar = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean isValidChar = (buf.isEmpty() && dialect.validIdentifierStart(c)) || (!buf.isEmpty() && dialect.validIdentifierPart(
                c,
                false
            ));
            if (!Character.isLetter(c)) {
                prevNonLetter = true;
            } else {
                if (isValidChar && (prevNonLetter || (prevChar != 0 && Character.isLowerCase(prevChar) && Character.isUpperCase(c)))) {
                    buf.append(c);
                }
                prevNonLetter = false;
            }
            prevChar = c;
        }
        String alias = "t";
        if (!CommonUtils.isEmpty(buf)) {
            String generatedAlias = buf.toString();
            if (dialect.getReservedWords().stream().noneMatch(kw -> kw.equalsIgnoreCase(generatedAlias))) {
                alias = generatedAlias.toLowerCase(Locale.ENGLISH);
            }
        }

        String result = alias;
        for (int i = 2; i < 500; i++) {
            if (aliasFinder.findObject(result)) {
                result = alias + i;
            } else {
                return result;
            }
        }

        return alias;
    }

    /**
     * The text as a line comment, with the comment sign before each of its lines. The line breaks stay as they are: they can be
     * in a name or a literal of a statement that is commented out. For every comment that holds a name or other text of the
     * server: what follows a line break in it would be a statement of the script.
     *
     * @param dataSource the data source whose comment sign is used, null for the one of standard SQL
     * @return the comment, without a line break after it
     */
    @NotNull
    public static String toCommentLines(@Nullable DBPDataSource dataSource, @NotNull String text) {
        String sign = getLineCommentSign(dataSource) + " ";
        return sign + LINE_BREAK.matcher(text).replaceAll("$0" + Matcher.quoteReplacement(sign));
    }

    @NotNull
    private static String getLineCommentSign(@Nullable DBPDataSource dataSource) {
        if (dataSource != null) {
            String[] slComments = dataSource.getSQLDialect().getSingleLineComments();
            if (!ArrayUtils.isEmpty(slComments)) {
                return slComments[0];
            }
        }
        return SQLConstants.SL_COMMENT;
    }

    @NotNull
    public static String generateCommentLine(@Nullable DBPDataSource dataSource, @NotNull String comment) {
        final String separator = GeneralUtils.getDefaultLineSeparator();
        final String slComment = getLineCommentSign(dataSource);
        final StringBuilder sb = new StringBuilder();
        for (String line : LINE_BREAK.split(comment)) {
            sb.append(slComment).append(" ").append(line).append(separator);
        }
        return sb.toString();
    }

    @NotNull
    public static String generateParamList(int paramCount) {
        if (paramCount == 0) {
            return "";
        } else if (paramCount == 1) {
            return "?";
        }
        return "?" + ",?".repeat(Math.max(0, paramCount - 1));
    }

    /**
     * Makes \n of every \r that is alone (no \n before or after it, not the last character): in MySQL, MariaDB, Oracle and
     * SQLite only \n ends a line comment, so the text after {@code -- comment\r} would be part of the comment. The text keeps
     * its length, so that a place in it (a parameter, the server's error position) is the same place in the script.
     * It does so wherever the \r is, in a string too: for a statement use the script parser, which keeps the strings.
     */
    @NotNull
    public static String fixLineFeeds(@NotNull String sql) {
        if (sql.indexOf('\r') == -1) {
            return sql;
        }
        boolean hasFixes = false;
        char[] initial = sql.toCharArray();
        StringBuilder fixed = new StringBuilder(initial.length);
        for (int i = 0; i < initial.length; i++) {
            // Not of \n\r and \r\n
            boolean single = initial[i] == '\r' && (i == 0 || initial[i - 1] != '\n')
                && i < initial.length - 1 && initial[i + 1] != '\n';
            fixed.append(single ? '\n' : initial[i]);
            hasFixes |= single;
        }
        return hasFixes ? fixed.toString() : sql;
    }

    /**
     * Compares two string ignoring extra whitespaces.
     * We can remove double whitespaces and any whitespaces between special chars (*-+,: etc).
     */
    public static boolean compareAliases(@Nullable String str1, @Nullable String str2) {
        if (str1 == null && str2 == null) {
            return true;
        }
        if (str1 == null || str2 == null) {
            return false;
        }
        return removeExtraSpaces(str1).equals(removeExtraSpaces(str2));
    }

    @NotNull
    public static String removeExtraSpaces(@NotNull String str) {
        if (str.indexOf(' ') == -1) {
            return str;
        }
        StringBuilder result = new StringBuilder(str.length());
        int length = str.length();
        for (int i = 0; i < length; i++) {
            char c = str.charAt(i);
            if (Character.isWhitespace(c)) {
                boolean needsSpace = i > 0 && Character.isLetterOrDigit(str.charAt(i - 1));
                for (i = i + 1; i < length; i++) {
                    c = str.charAt(i);
                    if (Character.isWhitespace(c)) {
                        continue;
                    }
                    if (needsSpace && Character.isLetterOrDigit(c)) {
                        // We need exactly one space before letter/digit
                        result.append(' ');
                    } else {
                        // We don't need spaces before control symbols
                    }
                    result.append(c);
                    break;
                }
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    @NotNull
    public static String generateScript(
        @Nullable DBPDataSource dataSource,
        @Nullable DBEPersistAction[] persistActions,
        boolean addComments
    ) {
        final SQLDialect sqlDialect = SQLUtils.getDialectFromDataSource(dataSource);
        final String lineSeparator = GeneralUtils.getDefaultLineSeparator();

        StringBuilder script = new StringBuilder(64);
        if (addComments) {
            script.append(CHROMITE_DDL_COMMENT).append(Platform.getProduct().getName()).append(lineSeparator)
                .append(CHROMITE_DDL_WARNING).append(lineSeparator);
        }
        if (persistActions != null) {
            for (DBEPersistAction action : persistActions) {
                String scriptLine = action.getScript();
                if (CommonUtils.isEmpty(scriptLine)) {
                    continue;
                }

                String redefiner = sqlDialect.getScriptDelimiterRedefiner();
                String delimiter = getScriptLineDelimiter(sqlDialect);
                if (action.isComplex() && redefiner != null && !redefiner.equals(delimiter)) {
                    script.append(lineSeparator).append(redefiner).append(" ").append(CHROMITE_SCRIPT_DELIMITER).append(lineSeparator);
                    delimiter = CHROMITE_SCRIPT_DELIMITER;
                    script.append(delimiter).append(lineSeparator);
                } else if (action.getType() == DBEPersistAction.ActionType.COMMENT) {
                    if (script.length() > 2) {
                        int lfCount = 0;
                        for (int i = script.length() - 1; i >= 0; i--) {
                            if (!Character.isWhitespace(script.charAt(i))) {
                                break;
                            }
                            if (script.charAt(i) == '\n') {
                                lfCount++;
                            }
                        }
                        if (lfCount < 2) {
                            // Add line feed if we do not have empty line before
                            script.append(lineSeparator);
                        }
                    }
                }
                script.append(scriptLine);
                if (action.getType() != DBEPersistAction.ActionType.COMMENT) {
                    script.append(getStatementEnd(sqlDialect, scriptLine, delimiter, lineSeparator));
                } else {
                    script.append(lineSeparator);
                }
                script.append(lineSeparator);

                if (action.isComplex() && redefiner != null && !redefiner.equals(delimiter)) {
                    script.append(redefiner).append(" ").append(getScriptLineDelimiter(sqlDialect)).append(lineSeparator);
                }
            }
        }
        return script.toString();
    }

    @NotNull
    public static String generateComments(
        @Nullable DBPDataSource dataSource,
        @Nullable DBEPersistAction[] persistActions,
        boolean addComments
    ) {
        final String lineSeparator = GeneralUtils.getDefaultLineSeparator();

        StringBuilder script = new StringBuilder(64);
        if (addComments) {
            script.append(CHROMITE_DDL_COMMENT).append(Platform.getProduct().getName()).append(lineSeparator)
                .append(CHROMITE_DDL_WARNING).append(lineSeparator);
        }
        if (persistActions != null) {
            for (DBEPersistAction action : persistActions) {
                if (action.getType() != DBEPersistAction.ActionType.COMMENT) {
                    String scriptLine = action.getTitle();
                    if (CommonUtils.isEmpty(scriptLine)) {
                        continue;
                    }
                    script.append(toCommentLines(dataSource, scriptLine));
                } else {
                    String scriptLine = action.getScript();
                    if (CommonUtils.isEmpty(scriptLine)) {
                        continue;
                    }
                    script.append(scriptLine);
                }
                script.append(lineSeparator);
            }
        }
        return script.toString();
    }

    @NotNull
    public static String getScriptLineDelimiter(@NotNull SQLDialect sqlDialect) {
        String delimiter = SQLUtils.getDefaultScriptDelimiter(sqlDialect);
        if (!delimiter.isEmpty() && Character.isLetterOrDigit(delimiter.charAt(0))) {
            delimiter = ' ' + delimiter;
        }
        return delimiter;
    }

    @NotNull
    public static String[] splitFullIdentifier(@NotNull String fullName, char nameSeparator, @Nullable String[][] quoteStrings) {
        return splitFullIdentifier(fullName, String.valueOf(nameSeparator), quoteStrings, false);
    }

    @NotNull
    public static String[] splitFullIdentifier(
        @NotNull String fullName,
        @NotNull String nameSeparator,
        @Nullable String[][] quoteStrings,
        boolean keepQuotes
    ) {
        String name = fullName.trim();
        if (ArrayUtils.isEmpty(quoteStrings)) {
            return name.split(Pattern.quote(nameSeparator));
        }
        if (!name.contains(nameSeparator)) {
            name = keepQuotes ? name : DBUtils.getUnQuotedIdentifier(name, quoteStrings);
            return new String[] {name};
        }
        List<String> nameList = new ArrayList<>();
        while (!name.isEmpty()) {
            boolean hadQuotedPart = false;
            for (String[] quotePair : quoteStrings) {
                String startQuote = quotePair[0];
                String endQuote = quotePair[1];
                if (!CommonUtils.isEmpty(startQuote) && !CommonUtils.isEmpty(endQuote) && name.startsWith(startQuote)) {
                    int endPos = name.indexOf(endQuote, startQuote.length());
                    while (endPos != -1 && name.startsWith(endQuote, endPos + endQuote.length())) {
                        // A doubled closing quote is a character of the name
                        endPos = name.indexOf(endQuote, endPos + endQuote.length() * 2);
                    }
                    if (endPos != -1) {
                        // Quoted part
                        String partName = keepQuotes ?
                            name.substring(0, endPos + endQuote.length()) :
                            name.substring(startQuote.length(), endPos).replace(endQuote + endQuote, endQuote);
                        while (partName.endsWith(nameSeparator)) {
                            partName = partName.substring(0, partName.length() - 1);
                        }
                        if (!partName.isEmpty()) {
                            nameList.add(partName);
                        }
                        name = name.substring(endPos + endQuote.length()).trim();
                        hadQuotedPart = true;
                        break;
                    }
                }
            }
            if (!hadQuotedPart) {
                int endPos = name.indexOf(nameSeparator);
                if (endPos != -1) {
                    nameList.add(name.substring(0, endPos));
                    name = name.substring(endPos);
                } else {
                    nameList.add(name);
                    break;
                }
            }
            if (!name.isEmpty() && name.startsWith(nameSeparator)) {
                name = name.substring(nameSeparator.length()).trim();
            }
        }
        return nameList.toArray(new String[0]);
    }

    @Nullable
    public static String generateTableJoin(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity leftTable,
        @NotNull String leftAlias,
        @NotNull DBSEntity rightTable,
        @NotNull String rightAlias
    ) throws DBException {
        // Try to find FK in left table referencing to right table
        String sql = generateTableJoinByAssociation(monitor, leftTable, leftAlias, rightTable, rightAlias);
        if (sql != null) {
            return sql;
        }

        // Now try right to left
        sql = generateTableJoinByAssociation(monitor, rightTable, rightAlias, leftTable, leftAlias);
        if (sql != null) {
            return sql;
        }

        // Try to find columns in left table which match unique key in right table
        sql = generateTableJoinByColumns(monitor, leftTable, leftAlias, rightTable, rightAlias);
        if (sql != null) {
            return sql;
        }

        // In reverse order
        sql = generateTableJoinByColumns(monitor, rightTable, rightAlias, leftTable, leftAlias);
        return sql;
    }

    @Nullable
    private static String generateTableJoinByColumns(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity leftTable,
        @NotNull String leftAlias,
        @NotNull DBSEntity rightTable,
        @NotNull String rightAlias
    ) throws DBException {
        List<DBSEntityAttribute> leftIdentifier = new ArrayList<>(DBUtils.getBestTableIdentifier(monitor, leftTable));
        if (!leftIdentifier.isEmpty()) {
            List<DBSEntityAttribute> rightAttributes = new ArrayList<>();
            for (DBSEntityAttribute attr : leftIdentifier) {
                DBSEntityAttribute rightAttr = rightTable.getAttribute(monitor, attr.getName());
                if (rightAttr == null) {
                    break;
                }
                rightAttributes.add(rightAttr);
            }
            if (leftIdentifier.size() != rightAttributes.size()) {
                return null;
            }
            // Two tables numbered on their own ("id" in both): equal keys say nothing about their rows
            if (rightAttributes.size() == 1 && isTableKey(monitor, rightTable, rightAttributes.getFirst())) {
                return null;
            }
            StringBuilder joinSQL = new StringBuilder();
            for (int i = 0; i < leftIdentifier.size(); i++) {
                if (i > 0) {
                    joinSQL.append(" AND ");
                }
                joinSQL
                    .append(leftAlias).append(".").append(DBUtils.getQuotedIdentifier(leftIdentifier.get(i))).append(" = ")
                    .append(rightAlias).append(".").append(DBUtils.getQuotedIdentifier(rightAttributes.get(i)));
            }
            return joinSQL.toString();
        }
        return null;
    }

    /**
     * Whether a column alone is the primary key of a table, or the key the table is identified by.
     */
    private static boolean isTableKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        @NotNull DBSEntityAttribute column
    ) throws DBException {
        // The best identifier may be another unique index although the table has a primary key
        for (DBSEntityConstraint constraint : CommonUtils.safeCollection(table.getConstraints(monitor))) {
            if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY && constraint instanceof DBSEntityReferrer key
                && DBUtils.getEntityAttributes(monitor, key).equals(List.of(column))) {
                return true;
            }
        }
        return DBUtils.getBestTableIdentifier(monitor, table).equals(List.of(column));
    }

    @Nullable
    private static String generateTableJoinByAssociation(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity leftTable,
        @NotNull String leftAlias,
        @NotNull DBSEntity rightTable,
        @NotNull String rightAlias
    ) throws DBException {
        Collection<? extends DBSEntityAssociation> associations = leftTable.getAssociations(monitor);
        if (!CommonUtils.isEmpty(associations)) {
            for (DBSEntityAssociation assoc : associations) {
                if (assoc instanceof DBSTableForeignKey fk && assoc.getAssociatedEntity() == rightTable) {
                    return generateTablesJoin(monitor, fk, leftAlias, rightAlias);
                }
            }
        }
        return null;
    }

    @NotNull
    private static String generateTablesJoin(
        @Nullable DBRProgressMonitor monitor,
        @NotNull DBSTableForeignKey fk,
        @NotNull String leftAlias,
        @NotNull String rightAlias
    ) throws DBException {
        boolean hasCriteria = false;
        StringBuilder joinSQL = new StringBuilder();
        var references = fk.getAttributeReferences(monitor);
        if (references != null) {
            for (DBSEntityAttributeRef ar : references) {
                if (ar instanceof DBSTableForeignKeyColumn fkc) {
                    if (hasCriteria) {
                        joinSQL.append(" AND ");
                    }
                    joinSQL
                        .append(leftAlias).append(".").append(DBUtils.getQuotedIdentifier(fkc)).append(" = ")
                        .append(rightAlias).append(".").append(DBUtils.getQuotedIdentifier(fkc.getReferencedColumn()));
                    hasCriteria = true;
                }
            }
        }
        return joinSQL.toString();
    }

    public static void appendQueryConditions(
        @NotNull DBPDataSource dataSource,
        @NotNull StringBuilder query,
        @Nullable String tableAlias,
        @Nullable DBDDataFilter dataFilter
    ) throws DBException {
        dataSource.getSQLDialect().getQueryGenerator().appendQueryConditions(dataSource, query, tableAlias, dataFilter);
    }

    public static void appendQueryOrder(
        @NotNull DBPDataSource dataSource,
        @NotNull StringBuilder query,
        @Nullable String tableAlias,
        @Nullable DBDDataFilter dataFilter
    ) {
        dataSource.getSQLDialect().getQueryGenerator().appendQueryOrder(dataSource, query, tableAlias, dataFilter);
    }

    public static boolean isExecQuery(@NotNull SQLDialect dialect, @NotNull String query) {
        // Check for EXEC query
        final String[] executeKeywords = dialect.getExecuteKeywords();
        if (executeKeywords.length > 0) {
            final String queryStart = getFirstKeyword(dialect, query);
            return isExecKeyword(dialect, queryStart);
        }
        return false;
    }

    public static boolean isExecKeyword(@NotNull SQLDialect dialect, @Nullable String word) {
        return ArrayUtils.containsIgnoreCase(dialect.getExecuteKeywords(), word);
    }

    @NotNull
    public static String stripColumnTypeModifiers(@NotNull String type) {
        int startPos = type.indexOf("(");
        if (startPos != -1) {
            int endPos = type.lastIndexOf(")");
            if (endPos != -1) {
                return type.substring(0, startPos);
            }
        }
        return type;
    }

    public static void fillQueryParameters(@NotNull SQLQuery sqlStatement, @NotNull List<SQLQueryParameter> parameters) {
        // Set values for all parameters
        // Replace parameter tokens with parameter values
        String query = sqlStatement.getText();
        for (int i = parameters.size(); i > 0; i--) {
            SQLQueryParameter parameter = parameters.get(i - 1);
            String paramValue = parameter.getValue();
            if (paramValue == null || paramValue.isEmpty()) {
                paramValue = SQLConstants.NULL_VALUE;
            }
            query = query.substring(0, parameter.getTokenOffset()) + paramValue + query.substring(
                parameter.getTokenOffset() + parameter.getTokenLength());
        }
        sqlStatement.setText(query);
        //sqlStatement.setOriginalText(query);
    }

    public static boolean needQueryDelimiter(@NotNull SQLDialect sqlDialect, @NotNull String query) {
        String[] scriptDelimiters = sqlDialect.getScriptDelimiters();
        for (String delimiter : scriptDelimiters) {
            if (!delimiter.isEmpty()) {
                if (Character.isLetterOrDigit(delimiter.charAt(0))) {
                    if (query.toUpperCase().endsWith(delimiter.toUpperCase())) {
                        if (!Character.isLetterOrDigit(query.charAt(query.length() - delimiter.length() - 1))) {
                            return true;
                        }
                    }
                } else {
                    return !query.endsWith(delimiter);
                }
            }
        }
        return false;
    }

    @NotNull
    public static String removeQueryDelimiter(@NotNull SQLDialect sqlDialect, @NotNull String query) {
        String[] scriptDelimiters = sqlDialect.getScriptDelimiters();
        for (String delimiter : scriptDelimiters) {
            if (!delimiter.isEmpty() && query.contains(delimiter)) {
                String queryWithoutDelimiter = query.substring(0, query.lastIndexOf(delimiter));
                if (Character.isLetterOrDigit(delimiter.charAt(0))) {
                    if (query.toUpperCase().endsWith(delimiter.toUpperCase())) {
                        if (!Character.isLetterOrDigit(query.charAt(query.length() - delimiter.length() - 1))) {
                            return queryWithoutDelimiter;
                        }
                    }
                } else if (query.endsWith(delimiter)) {
                    return queryWithoutDelimiter;
                }
            }
        }
        return query;
    }

    @NotNull
    public static String getDefaultScriptDelimiter(@NotNull SQLDialect sqlDialect) {
        String[] scriptDelimiters = sqlDialect.getScriptDelimiters();
        if (!ArrayUtils.isEmpty(scriptDelimiters)) {
            return scriptDelimiters[0];
        }
        return SQLConstants.DEFAULT_STATEMENT_DELIMITER;
    }

    /**
     * Determines if a unicode code point represents a letter from LATIN-1.
     *
     * @param codePoint unicode code point
     * @return {@code true} if the code point represents a letter from LATIN-1
     */
    public static boolean isLatinLetter(int codePoint) {
        return Character.isLetter(codePoint) && Character.UnicodeBlock.of(codePoint) == Character.UnicodeBlock.BASIC_LATIN;
    }

    /**
     * Returns identifier in canonical form depends on dialect parameters. It's useful when we need to compare two identifiers.
     */
    @NotNull
    public static String identifierToCanonicalForm(
        @NotNull SQLDialect dialect,
        @NotNull String rawIdentifierString,
        boolean forceUnquotted,
        boolean prepared
    ) {
        String actualIdentifierString;
        String unquottedIdentifier;
        if (prepared) {
            unquottedIdentifier = rawIdentifierString;
        } else {
            boolean isQuoted = dialect.isQuotedIdentifier(rawIdentifierString);
            DBPIdentifierCase identifierCase = isQuoted ? dialect.storesQuotedCase() : dialect.storesUnquotedCase();
            unquottedIdentifier = identifierCase.transform(dialect.getUnquotedIdentifier(rawIdentifierString));
        }
        actualIdentifierString = forceUnquotted ? unquottedIdentifier : dialect.getQuotedIdentifier(unquottedIdentifier, true, false);
        return actualIdentifierString;
    }

    /**
     * <p>Removes parameter names and preserves type details and nesting.</p>
     *
     * <pre>{@code
     * Input : "(x ARRAY, y OBJECT)"
     * Output: "(ARRAY, OBJECT)"
     * }</pre>
     */
    @NotNull
    public static String extractProcedureParameterTypes(@Nullable String sig) {
        if (CommonUtils.isEmpty(sig)) {
            return "()";
        }
        String s = sig.trim();
        if (s.startsWith("(") && s.endsWith(")")) {
            s = s.substring(1, s.length() - 1).trim();
        }
        if (s.isEmpty()) {
            return "()";
        }
        List<String> parts = extractParts(s);
        List<String> types = new ArrayList<>(parts.size());
        for (String p : parts) {
            int spaceIndex = p.lastIndexOf(' ');
            String type = spaceIndex >= 0 ? p.substring(spaceIndex + 1) : p;
            types.add(type.toUpperCase());
        }
        return "(" + String.join(", ", types) + ")";
    }

    @NotNull
    private static List<String> extractParts(@NotNull String s) {
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
            }
            if (c == ')') {
                depth = Math.max(0, depth - 1);
            }
            if (c == ',' && depth == 0) {
                parts.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (!cur.isEmpty()) {
            parts.add(cur.toString().trim());
        }
        return parts;
    }

    public static void addMultiStatementDDL(
        @NotNull SQLDialect sqlDialect,
        @NotNull StringBuilder sql,
        @Nullable String ddl
    ) {
        if (CommonUtils.isEmpty(ddl)) {
            return;
        }

        String[] lines = ddl.trim().split("\\r?\\n");
        boolean hasStatements = false;

        for (String line : lines) {
            String trimmed = line.trim();
            if (CommonUtils.isEmpty(trimmed)) {
                continue;
            }

            hasStatements = true;
            boolean hasDelimiter = false;
            for (String scriptDelimiter : sqlDialect.getScriptDelimiters()) {
                if (trimmed.endsWith(scriptDelimiter)) {
                    hasDelimiter = true;
                    break;
                }
            }
            sql.append(trimmed);
            if (!hasDelimiter) {
                sql.append(getDefaultScriptDelimiter(sqlDialect));
            }

            sql.append("\n");
        }

        if (hasStatements) {
            sql.append("\n");
        }
    }
}
