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

import org.eclipse.jface.text.BadLocationException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.parser.SQLParserContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 커서 앞에서 열리고 닫히지 않은 괄호: 자동완성이 그 괄호를 닫은 글로 문장을 한 번 더 읽게 한다.
 *
 * 설계:
 * <ul>
 *     <li>문법은 닫히지 않은 괄호부터 뒤를 읽지 못한다({@code SELECT max(t.| FROM t}). 문법에 "닫히지 않은 괄호"를 넣으면 모든 문장의 구문
 *     트리와 그것을 읽는 다른 기능이 달라진다. 그래서 입력 중인 문장의 글에만, 완성 요청에서만 {@code )}를 넣는다. 커서 앞의 글은
 *     그대로라서 바꿀 범위와 제안의 위치는 문서와 같다.</li>
 *     <li>커서 뒤의 짝 없는 {@code )}는 거기까지 갈 수 있는 가장 안쪽 괄호의 것이다. 보통의 괄호는 {@code FROM} 같은 절을 넘지 못한다:
 *     {@code IN (SELECT max(u.|) FROM u}에서는 max의 것이고 {@code IN (SELECT max(u.| FROM u)}에서는 하위 쿼리의 것이다.</li>
 *     <li>보통의 괄호는 커서의 낱말 바로 뒤에서 닫는다. 하위 쿼리는 거기서 닫으면 {@code FROM}이 밖으로 나가므로 절의 차례
 *     (SELECT, FROM, WHERE …)가 거꾸로 가는 낱말 앞에서 닫는다: {@code SELECT t.id, (SELECT u.| FROM u FROM t}의 두 번째
 *     {@code FROM}은 바깥 문장의 것이다.</li>
 *     <li>닫은 글이 언제나 낫지는 않다: {@code IN (|}의 {@code ()}는 문법에 없다. 어느 쪽을 쓸지는 두 목록을 보고
 *     {@link SqlCompletionAnalysis}가 정한다.</li>
 *     <li>문법은 겹친 괄호마다 시간과 메모리가 크게 든다(200겹에 8초, 3,000겹에는 메모리가 모자랐다). 전에는 닫히지 않은 괄호에서 멈춰
 *     그럴 일이 없었으므로 {@link #MAX_OPEN}겹까지만 닫는다.</li>
 *     <li>{@code AS} 뒤에는 새 이름이나 형식이 오고 {@code AS (} 뒤에는 문장이 온다. 닫은 글은 거기에 없는 열과 표를 제안하므로 닫지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1250, docs/chromite/swing-sql-completion.md "닫히지 않은 괄호")
 */
final class SqlOpenBrackets {

    private static final Log log = Log.getLog(SqlOpenBrackets.class);

    // More than anyone types, and few enough for the grammar
    private static final int MAX_OPEN = 30;
    private static final String OPEN = "(";
    private static final String CLOSE = ")";
    private static final String WORD_DISTINCT = "DISTINCT";
    private static final String WORD_FOR = "FOR";
    private static final String WORD_ORDER = "ORDER";
    /** The clauses of a query in the order they are written in. */
    private static final Map<String, Integer> CLAUSES = Map.ofEntries(
        Map.entry(SQLConstants.KEYWORD_SELECT, 1), Map.entry(SQLConstants.KEYWORD_FROM, 2), Map.entry(SQLConstants.KEYWORD_WHERE, 3),
        Map.entry("CONNECT", 4), Map.entry("GROUP", 5), Map.entry("HAVING", 6), Map.entry("WINDOW", 7), Map.entry(WORD_ORDER, 8),
        Map.entry("LIMIT", 9), Map.entry("OFFSET", 9), Map.entry("FETCH", 10));
    /** After these the clauses start again. */
    private static final Set<String> SET_OPERATORS = Set.of("UNION", "EXCEPT", "INTERSECT", "MINUS");
    /** None of these stands in brackets, unless a CASE in them is open. */
    private static final Set<String> NOT_IN_BRACKETS = Set.of(
        SQLConstants.BLOCK_BEGIN, SQLConstants.BLOCK_END, "THEN", "ELSE", "WHEN", "LOOP", "DO", "INSERT", "UPDATE", "DELETE");

    /** An open bracket before the caret. */
    private static final class Bracket {
        private boolean empty = true;
        private boolean query;
        private int clause;
        private int cases;

        /**
         * @param previous the word before it in the same brackets
         * @return false if the word belongs to the text around the brackets, which are then closed before it
         */
        private boolean read(@NotNull String word, @NotNull String previous, boolean behindCaret) {
            if (empty) {
                empty = false;
                query = !behindCaret && (word.equals(SQLConstants.KEYWORD_SELECT) || word.equals("WITH"));
            }
            if (previous.equals(".")) {
                return true;
            }
            if (cases > 0) {
                cases += word.equals(SQLConstants.KEYWORD_CASE) ? 1 : word.equals(SQLConstants.BLOCK_END) ? -1 : 0;
                return true;
            }
            if (word.equals(SQLConstants.KEYWORD_CASE)) {
                cases++;
            } else if (NOT_IN_BRACKETS.contains(word) && !previous.equals(WORD_FOR)) {
                return false;
            } else if (!query) {
                // OVER (PARTITION BY … ORDER BY …)
                return !CLAUSES.containsKey(word) && !SET_OPERATORS.contains(word) || word.equals(WORD_ORDER);
            } else if (SET_OPERATORS.contains(word)) {
                clause = 0;
            } else if (CLAUSES.containsKey(word) && !previous.equals(WORD_DISTINCT)) {
                // Not IS DISTINCT FROM
                int next = CLAUSES.get(word);
                if (behindCaret && next <= clause) {
                    return false;
                }
                clause = Math.max(clause, next);
            }
            return true;
        }
    }

    // Where a bracket is to be closed, in the order of the text
    private final List<Integer> ends;
    // Where the statement ends: an open bracket hides the separator from the script parser
    private final int statementEnd;
    private final boolean afterDot;

    private SqlOpenBrackets(@NotNull List<Integer> ends, int statementEnd, boolean afterDot) {
        this.ends = ends;
        this.statementEnd = statementEnd;
        this.afterDot = afterDot;
    }

    /**
     * The open brackets of the statement or block at the caret, null when there are none or nothing is gained by closing them.
     */
    @Nullable
    static SqlOpenBrackets find(@NotNull SQLParserContext context, @NotNull SQLQuery statement, int caret) {
        int start = statement.getOffset();
        int end = Math.min(context.getDocument().getLength(), start + statement.getLength());
        if (caret <= start || caret > end) {
            return null;
        }
        SqlProceduralBlockText.Tokens tokens = new SqlProceduralBlockText.Tokens(context.getDocument(), start, end);
        List<Bracket> open = new ArrayList<>();
        String previous = "";
        String beforeBracket = "";
        int wordEnd = caret;
        try {
            boolean more;
            while ((more = tokens.next()) && tokens.start < caret) {
                String word = tokens.word;
                if (tokens.end >= caret && Character.isJavaIdentifierPart(word.charAt(0))) {
                    // The word being typed
                    wordEnd = tokens.end;
                    more = tokens.next();
                    break;
                }
                if (word.equals(SQLConstants.DEFAULT_STATEMENT_DELIMITER)) {
                    open.clear();
                } else if (word.equals(CLOSE)) {
                    if (!open.isEmpty()) {
                        open.removeLast();
                    }
                } else {
                    if (!open.isEmpty()) {
                        open.getLast().read(word, previous, false);
                    }
                    if (word.equals(OPEN)) {
                        open.add(new Bracket());
                        beforeBracket = previous;
                    }
                }
                previous = word;
            }
            if (open.isEmpty() || open.size() > MAX_OPEN || (previous.equals(OPEN) ? beforeBracket : previous).equals(SQLConstants.KEYWORD_AS)) {
                return null;
            }
            List<Token> rest = new ArrayList<>();
            int closed = 0;
            int depth = 0;
            while (more && !tokens.word.equals(SQLConstants.DEFAULT_STATEMENT_DELIMITER)) {
                rest.add(new Token(tokens.word, tokens.start, tokens.end));
                if (tokens.word.equals(OPEN)) {
                    depth++;
                } else if (tokens.word.equals(CLOSE)) {
                    if (depth > 0) {
                        depth--;
                    } else {
                        closed++;
                    }
                }
                more = tokens.next();
            }
            if (closed >= open.size()) {
                return null;
            }
            List<Integer> ends = findEnds(open, open.size() - closed, rest, wordEnd);
            return new SqlOpenBrackets(ends, more ? tokens.start : end, previous.equals("."));
        } catch (BadLocationException e) {
            log.debug(e);
            return null;
        }
    }

    /**
     * @param missing how many of the brackets have no closing one behind the caret
     */
    @NotNull
    private static List<Integer> findEnds(
        @NotNull List<Bracket> brackets,
        int missing,
        @NotNull List<Token> rest,
        int wordEnd
    ) {
        List<Integer> ends = new ArrayList<>();
        // Where the brackets inside end
        int end = wordEnd;
        int next = 0;
        String before = "";
        for (Bracket bracket : brackets.reversed()) {
            if (ends.size() == missing) {
                break;
            }
            int depth = 0;
            int i = next;
            int queryEnd = end;
            String previous = before;
            boolean closed = false;
            // The caret is in a CASE that ends behind it
            boolean inCase = bracket.cases > 0;
            while (i < rest.size() && !closed) {
                Token token = rest.get(i);
                if (depth == 0 && !token.word().equals(CLOSE) && !bracket.read(token.word(), previous, true)) {
                    break;
                }
                if (token.word().equals(OPEN)) {
                    depth++;
                } else if (token.word().equals(CLOSE)) {
                    closed = depth-- == 0;
                }
                previous = token.word();
                queryEnd = token.end();
                i++;
                if (inCase && bracket.cases == 0) {
                    inCase = false;
                    end = queryEnd;
                    next = i;
                }
            }
            if (closed || bracket.query) {
                end = queryEnd;
                next = i;
                before = previous;
            }
            if (!closed) {
                ends.add(end);
            }
        }
        return ends;
    }

    private record Token(@NotNull String word, int start, int end) {
    }

    /**
     * Whether the word at the caret follows a dot: only names can stand there.
     */
    boolean isAfterDot() {
        return afterDot;
    }

    /**
     * The statement with the brackets closed.
     *
     * @param statement the statement the brackets were found in, or a text for the analysis that has the same characters at the
     *                  same offsets from the caret on
     * @param block     whether the statement goes on after a separator
     */
    @NotNull
    SQLQuery close(@NotNull SQLParserContext context, @NotNull SQLQuery statement, boolean block) {
        int start = statement.getOffset();
        String text = statement.getText();
        StringBuilder closed = new StringBuilder(text.length() + ends.size());
        int from = 0;
        for (int end : ends) {
            int to = Math.min(end - start, text.length());
            closed.append(text, from, to).append(CLOSE);
            from = to;
        }
        closed.append(text, from, block ? text.length() : Math.max(from, Math.min(statementEnd - start, text.length())));
        SQLQuery query = new SQLQuery(context.getDataSource(), closed.toString(), start, closed.length());
        query.setEndsWithDelimiter(statement.isEndsWithDelimiter());
        return query;
    }
}
