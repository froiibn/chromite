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
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLUtils;
import net.sf.jsqlparser.parser.CCJSqlParserConstants;
import net.sf.jsqlparser.parser.CCJSqlParserTokenManager;
import net.sf.jsqlparser.parser.Token;
import net.sf.jsqlparser.parser.TokenMgrException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Finds a DELETE or UPDATE without WHERE in a statement that JSQLParser can't read
 * ({@link com.seizia.chromite.model.sql.SQLQuery#getDeleteUpdateWithoutWhere}).
 *
 * 설계: 파서는 서버가 실행하는 DELETE·UPDATE를 모두 읽지는 못한다(T-SQL {@code DELETE FROM a FROM …}, {@code UPDATE TOP (n)},
 * PostgreSQL {@code DELETE FROM ONLY}, MySQL {@code DELETE FROM a USING …}, Oracle {@code DELETE (SELECT …)}). 읽지 못하는 문법을 나열하지 않고,
 * 파서가 실패한 글은 모두 토큰으로 본다.
 * <ul>
 *     <li>보는 것은 하나다: 문장의 머리와 같은 괄호 깊이에 WHERE가 있는가. 하위 쿼리, 문자열, 주석의 WHERE는 세지 않는다.</li>
 *     <li>조인의 ON과 USING은 WHERE가 아니다. 파서가 읽는 조인한 문장의 판단과 같다.</li>
 *     <li>대상이 괄호로 싼 쿼리면(Oracle) 바뀌는 것은 그 쿼리의 행이므로 그 쿼리의 WHERE도 센다. UPDATE는 괄호 뒤에 별칭 하나까지만 두고
 *     SET이 올 때만 그렇다. MySQL의 {@code UPDATE (SELECT … WHERE …) s JOIN t …}에서 바뀌는 것은 다른 테이블의 행이다.</li>
 *     <li>WITH 목록 안의 문장도 본다. 문장의 머리인지는 {@link SQLWithListReader}가 정한다.</li>
 *     <li>T-SQL은 구분자 없이 다음 문장이 이어지므로 다음 문장의 머리 낱말에서 멈춘다. 그 뒤의 WHERE는 이 문장의 것이 아니다.</li>
 *     <li>서버와 다르게 읽을 수 있는 토큰이 있으면 글에 WHERE라는 낱말이 아예 없을 때만 없다고 한다. 질문의 문구가 틀리면 안 된다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 775, docs/chromite/swing-sql-exec-safety.md "파서가 읽지 못하는 DELETE·UPDATE")
 * - 2026-12-27 WITH의 문장의 머리를 {@link SQLWithListReader}로 찾음: SEARCH·CYCLE 절 바로 뒤의 {@code UPDATE t SET …}도 물음 (작업 784)
 */
public final class SQLMissingWhereFinder {

    private static final String KEYWORD_DELETE = "DELETE";
    private static final String KEYWORD_UPDATE = "UPDATE";
    private static final String KEYWORD_WHERE = "WHERE";

    // A DELETE or UPDATE whose end has not come yet
    private static final class Change {
        private final SQLQueryType type;
        private final int depth;
        // Inside the query in parentheses that the statement starts with, -1 elsewhere
        private int targetDepth = -1;
        private boolean targetWhere;
        private int tokensAfterTarget;
        private boolean set;
        private boolean where;

        private Change(@NotNull SQLQueryType type, int depth) {
            this.type = type;
            this.depth = depth;
        }
    }

    private final boolean transactSql;
    private final SQLSelectProof reading;
    private final Deque<Change> open = new ArrayDeque<>();
    // DELETE, UPDATE or WITH; null before it was read
    private String first;
    // Found without WHERE: the main statement, and the first one of its WITH list
    private SQLQueryType main;
    private SQLQueryType listed;

    private SQLMissingWhereFinder(@Nullable SQLDialect dialect) {
        this.transactSql = dialect != null && dialect.getBatchDelimiters().length > 0;
        this.reading = new SQLSelectProof(dialect);
    }

    /**
     * The kind of the statement without WHERE: the main statement's before one of its WITH list; null when there is none or
     * it can't be told.
     *
     * @param text one statement without a statement prefix
     */
    @Nullable
    public static SQLQueryType find(@Nullable SQLDialect dialect, @NotNull String text) {
        SQLMissingWhereFinder finder = new SQLMissingWhereFinder(dialect);
        try {
            CCJSqlParserTokenManager tokens = SQLSemanticProcessor.createParser(
                dialect, dialect == null ? text : SQLUtils.maskDialectLineComments(dialect, text)).token_source;
            return finder.find(tokens, text);
        } catch (DBCException | TokenMgrException e) {
            return finder.first == null ? null : finder.findByWords(text);
        }
    }

    @Nullable
    private SQLQueryType find(@NotNull CCJSqlParserTokenManager tokens, @NotNull String text) {
        Token beforePrevious = null;
        Token previous = null;
        Token token;
        do {
            // Usual before a T-SQL WITH
            token = SQLChangeFinder.nextToken(tokens);
        } while (token.kind == CCJSqlParserConstants.ST_SEMICOLON);
        Token next = SQLChangeFinder.nextToken(tokens);
        SQLWithListReader withList = null;
        int depth = 0;
        while (token.kind != CCJSqlParserConstants.EOF && token.kind != CCJSqlParserConstants.ST_SEMICOLON) {
            if (previous == null) {
                String word = SQLChangeFinder.upper(token);
                withList = "WITH".equals(word) ? new SQLWithListReader() : null;
                if (withList == null && !isChange(word) || transactSql && "STATISTICS".equals(SQLChangeFinder.upper(next))) {
                    return null;
                }
                first = word;
            }
            if (!reading.hasServerComments(token) || !reading.readsAsServer(token)) {
                return findByWords(text);
            }
            boolean startsInWith = previous != null && withList != null && withList.startsStatement(token.image);
            if ("(".equals(token.image)) {
                depth++;
                if (isTarget(beforePrevious, previous)) {
                    open.element().targetDepth = depth;
                }
            } else if (!open.isEmpty() && open.element().targetWhere && open.element().targetDepth < 0) {
                open.element().tokensAfterTarget++;
            }
            if (")".equals(token.image)) {
                depth--;
                close(depth);
            } else if (SQLChangeFinder.isWord(previous, token)) {
                String word = SQLChangeFinder.upper(token);
                Change change = open.peek();
                if (isChange(word) && (previous == null || startsInWith)) {
                    open.push(new Change(KEYWORD_DELETE.equals(word) ? SQLQueryType.DELETE : SQLQueryType.UPDATE, depth));
                } else if (change != null && KEYWORD_WHERE.equals(word)) {
                    change.where |= depth == change.depth;
                    change.targetWhere |= depth == change.targetDepth;
                } else if (change != null && depth == change.depth) {
                    if ("SET".equals(word) && change.type == SQLQueryType.UPDATE && !change.set) {
                        change.set = true;
                        // The token that is SET is counted too
                        change.where |= change.targetWhere && change.tokensAfterTarget <= 2;
                    } else if (transactSql && isNextStatement(word, SQLChangeFinder.upper(next))) {
                        break;
                    }
                }
            }
            beforePrevious = previous;
            previous = token;
            token = next;
            next = SQLChangeFinder.nextToken(tokens);
        }
        if (!reading.hasServerComments(token)) {
            return findByWords(text);
        }
        close(-1);
        return main != null ? main : listed;
    }

    private static boolean isChange(@NotNull String word) {
        return KEYWORD_DELETE.equals(word) || KEYWORD_UPDATE.equals(word);
    }

    // DELETE (, DELETE FROM (, UPDATE (
    private boolean isTarget(@Nullable Token beforePrevious, @Nullable Token previous) {
        return !open.isEmpty() && previous != null && (isChange(SQLChangeFinder.upper(previous))
            || beforePrevious != null && "FROM".equals(SQLChangeFinder.upper(previous))
            && KEYWORD_DELETE.equals(SQLChangeFinder.upper(beforePrevious)));
    }

    private static boolean isNextStatement(@NotNull String word, @NotNull String nextWord) {
        if ("MERGE".equals(word)) {
            // Join and union hints
            return !"JOIN".equals(nextWord) && !"UNION".equals(nextWord);
        }
        return "SELECT".equals(word) || SQLSelectProof.TRANSACT_SQL_STATEMENT_WORDS.contains(word);
    }

    /**
     * Ends the statements of the parentheses deeper than {@code depth}.
     */
    private void close(int depth) {
        while (!open.isEmpty() && open.element().depth > depth) {
            Change change = open.pop();
            // Without SET it is another command (UPDATE STATISTICS)
            boolean missing = change.type == SQLQueryType.DELETE ? !change.where && !change.targetWhere : change.set && !change.where;
            if (missing) {
                if (change.depth == 0) {
                    main = change.type;
                } else if (listed == null) {
                    listed = change.type;
                }
            }
        }
        if (!open.isEmpty() && open.element().targetDepth > depth) {
            open.element().targetDepth = -1;
        }
    }

    @Nullable
    private SQLQueryType findByWords(@NotNull String text) {
        if (SQLChangeFinder.containsWord(text, KEYWORD_WHERE::equals)) {
            return null;
        }
        // Behind a WITH the statement itself is not known
        if (SQLChangeFinder.containsWord(isChange(first) ? first : text, KEYWORD_DELETE::equals)) {
            return SQLQueryType.DELETE;
        }
        return SQLChangeFinder.containsWord(text, KEYWORD_UPDATE::equals)
            && SQLChangeFinder.containsWord(text, "SET"::equals) ? SQLQueryType.UPDATE : null;
    }
}
