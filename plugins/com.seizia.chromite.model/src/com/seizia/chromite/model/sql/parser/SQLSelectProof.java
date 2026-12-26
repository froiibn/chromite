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

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import net.sf.jsqlparser.parser.CCJSqlParser;
import net.sf.jsqlparser.parser.CCJSqlParserConstants;
import net.sf.jsqlparser.parser.Token;
import net.sf.jsqlparser.statement.select.Select;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.ArrayUtils;

import java.util.Locale;
import java.util.Set;

/**
 * Proves that a text the server gets in one piece holds nothing but queries that change no data
 * ({@link SQLSemanticProcessor#isSelectQuery}).
 *
 * 설계: 운영 연결의 실행 확인은 이 증명이 있을 때만 묻지 않는다. 그래서 "바꾸는 문장을 찾는" 판단이 아니라 "읽기뿐임을 증명하는" 판단이고,
 * 모르는 것은 모두 증명 실패다(묻는다). 파서 하나로는 증명이 되지 않아 두 겹으로 본다.
 * <ul>
 *     <li>토큰: 파서가 문장으로 읽은 것과 서버가 실행하는 것이 다른 자리를 막는다. JSQLParser는 첫 {@code ;}에서 멈추고, T-SQL에서 구분자 없이
 *     이어진 문장의 머리 낱말을 앞 SELECT의 별칭으로 읽으며({@code SELECT 1 DELETE FROM t}), WITH 안의 INSERT·UPDATE·DELETE도 SELECT로
 *     돌려준다. 문자열·주석·따옴표 이름은 토큰이라 그 안의 낱말은 세지 않는다.</li>
 *     <li>파서: {@code ;}로 나뉜 모든 문장이 끝까지 질의({@link Select})로 읽혀야 한다. 목록에 없는 낱말로 시작하는 문장(DECLARE, EXEC, SHOW,
 *     EXPLAIN, 새 문법)은 여기서 증명에 실패한다.</li>
 *     <li>주석과 따옴표가 어디서 끝나는지를 파서와 서버가 다르게 볼 수 있는 토큰은 증명하지 않는다({@link #readsAsServer}): 서버가 실행하는
 *     글을 파서가 문자열이나 주석으로 읽을 수 있다.</li>
 *     <li>토큰은 한 번만 만든다: 검사하며 이은 토큰 목록을 파서가 그대로 쓴다(JavaCC 파서는 {@code Token.next}가 있으면 새로 읽지 않는다).
 *     1MB 배치에서 두 번 읽으면 그만큼 실행이 늦어진다.</li>
 * </ul>
 * 한계: SELECT가 부르는 함수의 부작용(시퀀스, 데이터를 바꾸는 사용자 함수, 다른 서버로 보내는 글)과 FOR UPDATE의 잠금은 보지 않는다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 724, docs/chromite/swing-sql-exec-safety.md "읽기만 하는 글의 증명")
 * - 2026-12-26 토큰을 서버와 같이 읽는지의 판단({@link #hasServerComments}, {@link #readsAsServer})을 패키지 안에 엶: 스마트 커밋의 판단
 *   ({@link SQLChangeFinder})이 함께 씀. 증명은 바뀌지 않음 (작업 730)
 */
final class SQLSelectProof {

    /**
     * Reserved words of the T-SQL family that start a statement other than a query. The family needs no separator between
     * statements, so such a word anywhere in a text can start one. As reserved words they are no names or aliases there
     * unless quoted. BULK INSERT is covered by INSERT; FETCH is left out (it also belongs to OFFSET … FETCH).
     */
    private static final Set<String> TRANSACT_SQL_STATEMENT_WORDS = Set.of(
        "ALTER", "BACKUP", "BEGIN", "BREAK", "CHECKPOINT", "CLOSE", "COMMIT", "CONTINUE", "CREATE", "DBCC", "DEALLOCATE",
        "DECLARE", "DELETE", "DENY", "DROP", "DUMP", "EXEC", "EXECUTE", "GOTO", "GRANT", "IF", "INSERT", "KILL", "LOAD", "MERGE",
        "OPEN", "PRINT", "RAISERROR", "RECONFIGURE", "RESTORE", "RETURN", "REVERT", "REVOKE", "ROLLBACK", "SAVE", "SET", "SETUSER",
        "SHUTDOWN", "TRUNCATE", "UPDATE", "UPDATETEXT", "USE", "WAITFOR", "WHILE", "WRITETEXT"
    );

    @Nullable
    private final SQLDialect dialect;
    private final boolean transactSql;
    // The server runs the content of some comments: the MySQL family
    private final boolean executableComments;
    // Inside "(UPDATE name …" whose SET has not come yet
    private boolean updateOpened;

    SQLSelectProof(@Nullable SQLDialect dialect) {
        this.dialect = dialect;
        this.transactSql = dialect != null && dialect.getBatchDelimiters().length > 0;
        this.executableComments = dialect != null && dialect.getExecutableCommentPrefixes().length > 0;
    }

    /**
     * Whether every statement of the text is proven to be a query that changes no data. A text without a statement is not.
     *
     * @throws DBCException a statement can't be parsed (nothing is proven then)
     */
    static boolean isProven(@Nullable SQLDialect dialect, @NotNull String query) throws DBCException {
        String text = query;
        if (dialect != null) {
            // A statement prefix (SQLDialect.getStatementPrefixLength) does not make a SELECT another statement
            text = SQLUtils.getExecutedText(dialect, query.substring(dialect.getStatementPrefixLength(query)));
            // Not stripComments: it removes "comments" inside strings too, and the statements between them
            text = SQLUtils.maskDialectLineComments(dialect, text);
        }
        CCJSqlParser parser = SQLSemanticProcessor.createParser(dialect, text);
        if (!new SQLSelectProof(dialect).readTokens(parser)) {
            return false;
        }
        boolean found = false;
        while (true) {
            while (parser.getToken(1).kind == CCJSqlParserConstants.ST_SEMICOLON) {
                parser.getNextToken();
            }
            if (parser.getToken(1).kind == CCJSqlParserConstants.EOF) {
                return found;
            }
            if (!(SQLSemanticProcessor.callWithTimeout(parser, parser::Statement) instanceof Select)) {
                return false;
            }
            found = true;
        }
    }

    /**
     * Reads all tokens of the text and links them for the parser; false as soon as one of them rules the proof out.
     */
    private boolean readTokens(@NotNull CCJSqlParser parser) {
        Token previous = null;
        Token token = parser.token;
        while (true) {
            Token next = parser.token_source.getNextToken();
            if (!hasServerComments(next)) {
                return false;
            }
            if (next.kind == CCJSqlParserConstants.ST_SEMICOLON && next.image.isBlank()) {
                // The parser ends a statement at two blank lines, the servers do not
                continue;
            }
            token.next = next;
            if (previous != null && (!readsAsServer(token) || changesData(previous, token, next))) {
                return false;
            }
            if (next.kind == CCJSqlParserConstants.EOF) {
                return true;
            }
            previous = token;
            token = next;
        }
    }

    /**
     * Whether the comments before the token are comments of the server too, with the same end.
     */
    boolean hasServerComments(@NotNull Token token) {
        for (Token comment = token.specialToken; comment != null; comment = comment.specialToken) {
            if (comment.image.startsWith(SQLConstants.ML_COMMENT_START)) {
                if (comment.image.indexOf(SQLConstants.ML_COMMENT_START, 2) >= 0) {
                    // SQL Server and PostgreSQL nest block comments: theirs ends later than the parser's
                    return false;
                }
            } else if (!isLineComment(comment.image)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The parser reads {@code --} and {@code //} as comments. To MySQL {@code --} is one only before white space
     * ({@code 5--1} is an expression), and {@code //} is an operator or an error to most servers.
     */
    private boolean isLineComment(@NotNull String comment) {
        if (dialect == null) {
            return comment.startsWith(SQLConstants.SL_COMMENT);
        }
        for (String prefix : ArrayUtils.safeArray(dialect.getSingleLineComments())) {
            if (!prefix.isEmpty() && (comment.startsWith(prefix) || comment.equals(prefix.strip()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the server reads the characters of the token as the parser does. A literal that ends elsewhere to the server
     * would hide statement text from the proof.
     */
    boolean readsAsServer(@NotNull Token token) {
        String image = token.image;
        char first = image.charAt(0);
        if (token.kind == CCJSqlParserConstants.S_CHAR_LITERAL) {
            if (first == 'E' || first == 'e') {
                // PostgreSQL E'…\'…' goes on after the escaped quote
                return !image.contains("\\'");
            }
            // Only Oracle has q'[…'…]': to SQL Server it is a name and a literal that ends at the inner quote
            return !(transactSql && (first == 'Q' || first == 'q') && image.indexOf('\'', 2) < image.length() - 1);
        }
        if (first == '"') {
            return dialect == null || dialect.getStringEscapeCharacter() != '\\' || endsAtLastQuote(image);
        }
        if (first == '$') {
            if (token.kind == CCJSqlParserConstants.S_QUOTED_IDENTIFIER) {
                // $$…$$ is a string to PostgreSQL and the databases like it only
                return !transactSql && !executableComments;
            }
            int tagEnd = image.indexOf('$', 1);
            if (tagEnd > 0) {
                // PostgreSQL $tag$…$tag$: the parser reads a name, which must hold the whole string
                return image.length() >= 2 * (tagEnd + 1) && image.endsWith(image.substring(0, tagEnd + 1));
            }
        }
        if (transactSql && isNumberStart(image)) {
            // SQL Server ends a number at the first letter that is no part of it: 1DELETE is 1 and DELETE. The parser also
            // reads on over spaces in a hexadecimal number: 0x1F DELETE is 0x1F DE and LETE to it
            return token.kind != CCJSqlParserConstants.S_IDENTIFIER && image.strip().indexOf(' ') < 0;
        }
        return true;
    }

    /**
     * Whether a double-quoted string with backslash escapes (MySQL) ends where the token ends: the parser knows no escapes in it.
     */
    private static boolean endsAtLastQuote(@NotNull String image) {
        int i = 1;
        while (i < image.length()) {
            char c = image.charAt(i);
            if (c == '\\' || c == '"' && i + 1 < image.length() && image.charAt(i + 1) == '"') {
                // An escaped character or a doubled quote stays inside
                i += 2;
            } else if (c == '"') {
                return i == image.length() - 1;
            } else {
                i++;
            }
        }
        return false;
    }

    private static boolean isNumberStart(@NotNull String image) {
        // $1 is a money literal
        int digit = image.charAt(0) == '$' ? 1 : 0;
        return digit < image.length() && Character.isDigit(image.charAt(digit));
    }

    /**
     * Whether the token shows a part that changes data (or, in the T-SQL family, starts a statement that is no query):
     * {@code INTO} (a table, a file or a variable as the target), and a data-changing statement in parentheses, which is
     * how one gets into a query at any depth (WITH, {@code FROM (DELETE … OUTPUT …)}). One with a WITH list of its own in
     * front ({@code WITH x AS (WITH y AS (…) DELETE …)}, PostgreSQL) is not seen here: the parser can't read such a text.
     */
    private boolean changesData(@NotNull Token previous, @NotNull Token token, @NotNull Token next) {
        String word = token.image;
        if ("(".equals(word) || ")".equals(word) || ",".equals(word)) {
            updateOpened = false;
            return false;
        }
        if (!Character.isLetter(word.charAt(0)) || ".".equals(previous.image)) {
            return false;
        }
        word = word.toUpperCase(Locale.ENGLISH);
        if (transactSql && TRANSACT_SQL_STATEMENT_WORDS.contains(word)) {
            boolean joinHint = "MERGE".equals(word) && ("JOIN".equalsIgnoreCase(next.image) || "UNION".equalsIgnoreCase(next.image));
            boolean forUpdate = "UPDATE".equals(word) && "FOR".equalsIgnoreCase(previous.image);
            return !joinHint && !forUpdate;
        }
        // Databases that need a separator between statements also allow some of these words as names: SELECT (update) FROM t
        switch (word) {
            case "INTO":
                // Also of INSERT INTO and MERGE INTO in parentheses
                return true;
            case "DELETE":
                return "(".equals(previous.image) && "FROM".equalsIgnoreCase(next.image);
            case "UPDATE":
                updateOpened = "(".equals(previous.image);
                return false;
            case "SET":
                return updateOpened;
            default:
                return false;
        }
    }
}
