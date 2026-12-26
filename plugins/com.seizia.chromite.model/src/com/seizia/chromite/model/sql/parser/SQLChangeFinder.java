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
import net.sf.jsqlparser.parser.CCJSqlParserConstants;
import net.sf.jsqlparser.parser.CCJSqlParserTokenManager;
import net.sf.jsqlparser.parser.Token;
import net.sf.jsqlparser.parser.TokenMgrException;
import org.jkiss.code.NotNull;

import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Finds a part that changes data or objects anywhere in a text the server gets in one piece
 * ({@link SQLDialect#isTransactionModifyingQuery}: smart commit, the query manager's record of a transaction).
 *
 * 설계: 스마트 커밋은 바꾸는 글을 보내기 전에만 수동 커밋으로 바꿔야 한다. 그래서 "읽기뿐임을 증명"하는 {@link SQLSelectProof}의 반대로 쓰지
 * 않는다(증명하지 못한 글마다 바꾸면 SET, DECLARE, SHOW에도 바뀐다). 토큰을 읽는 법과 서버와 다르게 읽을 수 있는 토큰의 판단은 그쪽 것을 함께 쓴다.
 * 읽기 전용 연결의 판단({@code SQLReadOnlyCheck})은 model.sql 번들에 있어 방언이 부를 수 없고, EXEC를 바꾸는 문장으로 보지 않는 등 뜻도 다르다.
 * <ul>
 *     <li>문장의 첫 낱말의 뜻은 방언의 규칙({@code changingHead}) 그대로다. 이 클래스는 그 규칙을 글의 첫 낱말뿐 아니라 {@code ;} 뒤의
 *     문장마다 쓰고, 첫 낱말이 말해 주지 않는 것(WITH, EXPLAIN ANALYZE, SELECT … INTO)은 내용으로 정한다.</li>
 *     <li>COMMIT, END, ROLLBACK은 방언의 규칙과 상관없이 바꾸는 문장이 아니다: 트랜잭션을 끝낼 뿐이라, 자동 커밋 세션을 수동 커밋으로
 *     바꾸면 되돌릴 것 없이 커밋 방식만 달라진다. 같은 글의 뒤 문장({@code ROLLBACK; DELETE …})은 따로 판단한다.</li>
 *     <li>T-SQL은 구분자 없이 문장이 이어지고 예약어는 따옴표 없이 이름이 될 수 없으므로 바꾸는 문장의 머리 낱말을 어디서나 찾는다. 첫
 *     낱말이 DECLARE, PRINT, IF 등이면 그 뒤가 정한다.</li>
 *     <li>트랜잭션 안에서 실행할 수 없는 CREATE·ALTER·DROP DATABASE와 FULLTEXT는 T-SQL 배치의 뒤쪽에서는 세지 않는다: 수동 커밋으로 바꾸면
 *     자동 커밋에서 되던 배치가 오류 226으로 실패한다.</li>
 *     <li>서버와 다르게 읽을 수 있는 토큰이 있으면 글에 바꾸는 낱말이 있는지로 정한다(있으면 바꾼다): 필요 없는 전환은 커밋 한 번으로
 *     끝나지만 놓친 전환은 되돌릴 수 없다.</li>
 *     <li>토큰을 만드는 것은 1MB에 수백 ms라, 첫 낱말로 끝나거나 볼 낱말이 글에 없으면 만들지 않는다. 이 판단은 실행한 문장마다 불린다.</li>
 * </ul>
 * 한계: SELECT가 부르는 함수가 바꾸는 것은 보지 않는다. T-SQL 임시 테이블·테이블 변수에 넣는 문장은 첫 낱말일 때처럼 바꾸는 문장이다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 730, docs/chromite/connection-lifecycle.md "바꾸는 글의 판단")
 * - 2026-12-26 COMMIT, END, ROLLBACK을 바꾸는 문장에서 뺌. 자동 커밋에서 친 ROLLBACK이 세션을 수동 커밋으로 바꿨다 (작업 733)
 * - 2026-12-27 토큰과 문장의 머리를 읽는 메서드를 패키지 안에 엶: {@link SQLMissingWhereFinder}가 함께 씀. 판단은 바뀌지 않음 (작업 775)
 */
public final class SQLChangeFinder {

    private static final String KEYWORD_WITH = "WITH";
    /** T-SQL words that start a statement changing data or objects, reserved there: an unquoted name is none of them. */
    private static final Set<String> TRANSACT_SQL_CHANGES = Set.of("ALTER", "CREATE", "DELETE", "DENY", "DROP", "EXEC", "EXECUTE",
        "GRANT", "INSERT", "MERGE", "REVOKE", "TRUNCATE", "UPDATE", "UPDATETEXT", "WRITETEXT");
    /** First words of a T-SQL batch that say nothing about what the batch changes. */
    private static final Set<String> TRANSACT_SQL_NEUTRAL_HEADS = Set.of("DECLARE", "GOTO", "IF", "PRINT", "RAISERROR", "RETURN",
        "WAITFOR", "WHILE", KEYWORD_WITH);
    private static final Set<String> TRANSACTION_WORDS = Set.of("DISTRIBUTED", "TRAN", "TRANSACTION");
    /** Words that start a statement ending the transaction (END is COMMIT in PostgreSQL and SQLite). */
    private static final Set<String> TRANSACTION_ENDS = Set.of(SQLConstants.KEYWORD_COMMIT, SQLConstants.BLOCK_END,
        SQLConstants.KEYWORD_ROLLBACK);
    private static final Set<String> NOT_IN_TRANSACTION = Set.of("DATABASE", "FULLTEXT");
    /** The statements a WITH list can hold or precede, other than queries. */
    private static final Set<String> WITH_CHANGES = Set.of("DELETE", "INSERT", "MERGE", "REPLACE", "UPDATE");
    /** Looked for in a text whose tokens may not be what the server reads. */
    private static final Set<String> COMMON_CHANGES = Set.of("ALTER", "CALL", "CREATE", "DELETE", "DO", "DROP", "EXEC", "EXECUTE",
        "GRANT", "INSERT", "MERGE", "REPLACE", "REVOKE", "TRUNCATE", "UPDATE");

    private enum Part {
        /** Any statement whose first word is no change. */
        READ,
        WITH,
        /** EXPLAIN up to the statement it explains. */
        EXPLAIN,
        /** A statement that is only explained. */
        EXPLAINED
    }

    private final SQLDialect dialect;
    private final Predicate<String> changingHead;
    private final boolean transactSql;
    private final boolean executableComments;

    private SQLChangeFinder(@NotNull SQLDialect dialect, @NotNull Predicate<String> changingHead) {
        this.dialect = dialect;
        this.changingHead = word -> !TRANSACTION_ENDS.contains(word) && changingHead.test(word);
        this.transactSql = dialect.getBatchDelimiters().length > 0;
        this.executableComments = dialect.getExecutableCommentPrefixes().length > 0;
    }

    /**
     * Whether a part of the text changes data or objects.
     *
     * @param text         the text without a statement prefix, its executable comments opened ({@link SQLUtils#getExecutedText})
     * @param firstWord    the text's first word after the comments, in upper case
     * @param changingHead the dialect's rule: whether a statement starting with the word (in upper case) is a change
     */
    public static boolean isChanging(
        @NotNull SQLDialect dialect,
        @NotNull String text,
        @NotNull String firstWord,
        @NotNull Predicate<String> changingHead
    ) {
        SQLChangeFinder finder = new SQLChangeFinder(dialect, changingHead);
        if (finder.changingHead.test(firstWord) && !finder.isNeutralHead(firstWord)) {
            return true;
        }
        if (!finder.needsTokens(text, firstWord)) {
            return false;
        }
        try {
            CCJSqlParserTokenManager tokens = SQLSemanticProcessor.createParser(
                dialect, SQLUtils.maskDialectLineComments(dialect, text)).token_source;
            return finder.transactSql ? finder.findInBatch(tokens, text) : finder.findInStatements(tokens, text);
        } catch (DBCException | TokenMgrException e) {
            return finder.containsChangingWord(text);
        }
    }

    private boolean isNeutralHead(@NotNull String word) {
        return transactSql
            // BEGIN TRAN is told apart by its second word
            ? TRANSACT_SQL_NEUTRAL_HEADS.contains(word) || SQLConstants.BLOCK_BEGIN.equals(word)
            : KEYWORD_WITH.equals(word);
    }

    private boolean needsTokens(@NotNull String text, @NotNull String firstWord) {
        if (transactSql) {
            return SQLConstants.BLOCK_BEGIN.equals(firstWord)
                || containsWord(text, word -> TRANSACT_SQL_CHANGES.contains(word) || "INTO".equals(word));
        }
        int separator = text.indexOf(SQLConstants.DEFAULT_STATEMENT_DELIMITER);
        return separator >= 0 && !text.substring(separator + 1).isBlank()
            || KEYWORD_WITH.equals(firstWord) || SQLConstants.KEYWORD_EXPLAIN.equals(firstWord)
            // DO$$…: more than the word itself
            || !firstWord.chars().allMatch(Character::isLetter)
            || !executableComments && containsWord(text, "INTO"::equals);
    }

    private boolean findInBatch(@NotNull CCJSqlParserTokenManager tokens, @NotNull String text) {
        SQLSelectProof reading = new SQLSelectProof(dialect);
        Token previous = null;
        Token token = nextToken(tokens);
        boolean first = true;
        while (token.kind != CCJSqlParserConstants.EOF) {
            if (!reading.hasServerComments(token) || !reading.readsAsServer(token)) {
                return containsChangingWord(text);
            }
            Token next = nextToken(tokens);
            if (isWord(previous, token)) {
                String word = upper(token);
                String nextWord = upper(next);
                if (first && SQLConstants.BLOCK_BEGIN.equals(word) && TRANSACTION_WORDS.contains(nextWord)) {
                    return changingHead.test(word);
                }
                if (TRANSACT_SQL_CHANGES.contains(word) && isBatchChange(previous, word, nextWord) || createsTable(word, next)) {
                    return true;
                }
                first = false;
            }
            previous = token;
            token = next;
        }
        // Comments at the end of the text
        return !reading.hasServerComments(token) && containsChangingWord(text);
    }

    private static boolean isBatchChange(Token previous, @NotNull String word, @NotNull String nextWord) {
        return switch (word) {
            // Join and union hints
            case "MERGE" -> !"JOIN".equals(nextWord) && !"UNION".equals(nextWord);
            // A cursor's FOR UPDATE
            case "UPDATE" -> previous == null || !"FOR".equals(upper(previous));
            // EXECUTE AS changes the session's user
            case "EXEC", "EXECUTE" -> !"AS".equals(nextWord);
            case "ALTER", "CREATE", "DROP" -> !NOT_IN_TRANSACTION.contains(nextWord);
            default -> true;
        };
    }

    private boolean findInStatements(@NotNull CCJSqlParserTokenManager tokens, @NotNull String text) {
        SQLSelectProof reading = new SQLSelectProof(dialect);
        Token beforePrevious = null;
        Token previous = null;
        Token token = nextToken(tokens);
        Token next = nextToken(tokens);
        boolean start = true;
        Part part = Part.READ;
        boolean analyzed = false;
        int optionsDepth = 0;
        while (token.kind != CCJSqlParserConstants.EOF) {
            if (!reading.hasServerComments(token) || !reading.readsAsServer(token)) {
                return containsChangingWord(text);
            }
            if (token.kind == CCJSqlParserConstants.ST_SEMICOLON) {
                start = true;
            } else if (start) {
                // A query may start with parentheses
                if (isWord(null, token)) {
                    String word = upper(token);
                    start = false;
                    analyzed = false;
                    optionsDepth = 0;
                    if (KEYWORD_WITH.equals(word)) {
                        if ("FUNCTION".equals(upper(next)) || "PROCEDURE".equals(upper(next))) {
                            // Oracle: PL/SQL in front of the query, which is not read here
                            return changingHead.test(word);
                        }
                        part = Part.WITH;
                    } else if (SQLConstants.KEYWORD_EXPLAIN.equals(word)) {
                        part = Part.EXPLAIN;
                    } else if (changingHead.test(word)) {
                        return true;
                    } else {
                        part = Part.READ;
                    }
                }
            } else if (part == Part.EXPLAIN) {
                String word = upper(token);
                if ("(".equals(word)) {
                    optionsDepth++;
                } else if (")".equals(word)) {
                    optionsDepth--;
                } else if ("ANALYZE".equals(word) || "ANALYSE".equals(word)) {
                    // Runs the statement
                    analyzed = true;
                } else if (optionsDepth == 0 && !"VERBOSE".equals(word)) {
                    if (analyzed) {
                        // The explained statement is judged as one of its own: this token again, as its first
                        start = true;
                        continue;
                    }
                    part = Part.EXPLAINED;
                }
            } else if (part != Part.EXPLAINED && isWord(previous, token)) {
                String word = upper(token);
                if (createsTable(word, next) || part == Part.WITH && isWithChange(beforePrevious, previous, word, upper(next))) {
                    return true;
                }
            }
            beforePrevious = previous;
            previous = token;
            token = next;
            next = nextToken(tokens);
        }
        return !reading.hasServerComments(token) && containsChangingWord(text);
    }

    /**
     * Whether the word of a WITH statement starts the changing statement after its list ({@code … ) DELETE FROM t}) or one in
     * it ({@code AS (DELETE FROM t …)}, with a WITH list of its own too). After PostgreSQL's SEARCH and CYCLE clauses, which
     * end with a name, its second word tells it.
     */
    static boolean isWithChange(Token beforePrevious, @NotNull Token previous, @NotNull String word, @NotNull String nextWord) {
        if (!WITH_CHANGES.contains(word) || "REPLACE".equals(word) && "(".equals(nextWord)) {
            return false;
        }
        return switch (upper(previous)) {
            case ")" -> true;
            case "(" -> beforePrevious != null && ("AS".equals(upper(beforePrevious)) || "MATERIALIZED".equals(upper(beforePrevious)));
            // An alias, a list of names, a row lock
            case "AS", ",", "FOR" -> false;
            default -> "FROM".equals(nextWord) || "INTO".equals(nextWord);
        };
    }

    /**
     * SELECT … INTO a table. INTO of a variable and, in the MySQL family, of a file changes nothing in the database; a
     * temporary table is the session's own.
     */
    private boolean createsTable(@NotNull String word, @NotNull Token next) {
        if (!"INTO".equals(word) || executableComments) {
            return false;
        }
        String target = upper(next);
        return !target.startsWith("@") && !target.startsWith("#") && !"TEMP".equals(target) && !"TEMPORARY".equals(target);
    }

    @NotNull
    static Token nextToken(@NotNull CCJSqlParserTokenManager tokens) {
        Token token;
        do {
            token = tokens.getNextToken();
            // The parser ends a statement at two blank lines, the servers do not
        } while (token.kind == CCJSqlParserConstants.ST_SEMICOLON && token.image.isBlank());
        return token;
    }

    static boolean isWord(Token previous, @NotNull Token token) {
        return !token.image.isEmpty() && Character.isLetter(token.image.charAt(0))
            && (previous == null || !".".equals(previous.image) && !"@".equals(previous.image));
    }

    @NotNull
    static String upper(@NotNull Token token) {
        return token.image.toUpperCase(Locale.ENGLISH);
    }

    private boolean containsChangingWord(@NotNull String text) {
        return containsWord(text, transactSql
            ? TRANSACT_SQL_CHANGES::contains
            : word -> COMMON_CHANGES.contains(word) && changingHead.test(word));
    }

    /**
     * Whether an accepted word (given in upper case) stands anywhere in the text, in strings and comments too. A digit does
     * not join the letters after it: SQL Server reads {@code 1DELETE} as two tokens.
     */
    static boolean containsWord(@NotNull String text, @NotNull Predicate<String> accepted) {
        int length = text.length();
        int i = 0;
        while (i < length) {
            if (!Character.isLetter(text.charAt(i)) && text.charAt(i) != '_') {
                i++;
                continue;
            }
            int end = i + 1;
            while (end < length && (Character.isLetterOrDigit(text.charAt(end)) || text.charAt(end) == '_')) {
                end++;
            }
            // No word looked for is longer
            if (end - i <= 10 && accepted.test(text.substring(i, end).toUpperCase(Locale.ENGLISH))) {
                return true;
            }
            i = end;
        }
        return false;
    }
}
