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
package com.seizia.chromite.model.sql.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.ArrayUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.sql.SQLJoinKind;
import com.seizia.chromite.model.sql.builder.SQLSelectBuilder;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.CodeToken;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The parts of a plain SELECT as they are written, for the query designer: it shows them, writes the statement anew and
 * may put it in the place of the text it was read from.
 *
 * 설계:
 * <ul>
 *     <li>조각은 글에서 그대로 잘라 낸다. 구문 분석기가 다시 쓴 글은 주석, 힌트, 서버만의 문법을 말없이 빠뜨릴 수 있다. 낱말은 방언이 읽는 대로
 *     나눈다({@link SQLReadOnlyCheck#getCodeTokens}).</li>
 *     <li>아는 모양만 읽고 나머지는 거절한다({@link RefusedException}). 식으로 두는 조각은 구문 분석기가 식 하나로 읽는 것이어야 한다. 그래서 WHERE 뒤의
 *     FOR UPDATE나 모르는 절이 조건의 일부로 묻어 가지 않는다.</li>
 *     <li>읽기에 빈틈이 있어도 글이 바뀌지 않도록, 부른 쪽은 조각으로 다시 쓴 문장을 원래 글과 견준다({@link #requireSame}). 낱말 사이의 빈칸과
 *     키워드의 대소문자만 다를 수 있다. INNER, OUTER, AS, ASC는 쓴 대로 둔다: 빼도 뜻이 같은 낱말의 목록을 두면 그 자리에 온 다른 낱말을 놓친다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md "쿼리 창의 문장")
 */
public final class SQLSelectText {

    /**
     * The statement has a part that can't be read or written back.
     */
    public static final class RefusedException extends Exception {
        /**
         * @param part the first such part, as written; the message is one short line of it
         */
        public RefusedException(@NotNull String part) {
            super(shorten(part.trim().replaceAll("\\s+", " "))); //$NON-NLS-1$ //$NON-NLS-2$
        }

        @NotNull
        private static String shorten(@NotNull String line) {
            return line.length() > MAX_PART_LENGTH ? line.substring(0, MAX_PART_LENGTH) + "…" : line; //$NON-NLS-1$
        }
    }

    /**
     * A column's name.
     *
     * @param qualifiers the parts before the name, quotes included
     * @param name       the last part, quotes included
     */
    public record Reference(@NotNull String text, @NotNull List<String> qualifiers, @NotNull String name) {
    }

    /**
     * @param column     the column when the expression is one, or a function of one ({@code function}); a single word may
     *                   be something else, which only the tables tell
     * @param function   the function of the column
     * @param aggregate  one value for several rows
     * @param references every name in the expression that may be a column
     */
    public record Expression(@NotNull String text, @Nullable Reference column, @Nullable SQLSelectBuilder.Group function,
                             boolean aggregate, @NotNull List<Reference> references) {
    }

    /**
     * @param comparison what the condition is when it compares a column, or a function of one, with values
     * @param loose      it must be put in parentheses before AND is added
     */
    public record Condition(@NotNull Expression expression, @Nullable Comparison comparison, boolean loose) {
    }

    /**
     * @param operator in upper case, with one space between words
     * @param values   the numbers as written and the strings without their quotes
     */
    public record Comparison(@NotNull Expression left, @NotNull String operator, @NotNull List<String> values) {
    }

    /**
     * @param label       the output column's name, quotes included, or null
     * @param labelClause the label with the space, and AS if it is written, before it
     */
    public record Item(@NotNull Expression expression, @Nullable String label, @NotNull String labelClause) {
        /**
         * {@code word name} may be a column with its label, or a word of the server's own syntax (STRAIGHT_JOIN) and a column.
         */
        public boolean isColumnRequired() {
            return label != null && !labelClause.stripLeading().regionMatches(true, 0, "AS ", 0, 3) //$NON-NLS-1$
                && expression.column != null && expression.function == null && expression.column.qualifiers.isEmpty();
        }
    }

    /**
     * @param name        the name as written
     * @param nameParts   its parts, quotes included
     * @param alias       quotes included, or null
     * @param aliasClause the alias with the space, and AS if it is written, before it; empty without one
     * @param kind        the join with the tables before, null for the first table
     * @param joinText    the join's words as written
     * @param condition   the equal columns
     */
    public record Table(@NotNull String name, @NotNull List<String> nameParts, @Nullable String alias, @NotNull String aliasClause,
                        @Nullable SQLJoinKind kind, @NotNull String joinText, @NotNull List<Equality> condition) {
    }

    public record Equality(@NotNull String text, @NotNull Reference left, @NotNull Reference right) {
    }

    /**
     * @param direction ASC or DESC as written, or empty
     */
    public record Order(@NotNull Expression expression, @NotNull String direction) {
        public boolean isDescending() {
            return direction.equalsIgnoreCase("DESC"); //$NON-NLS-1$
        }
    }

    /**
     * @param before        the text before the number
     * @param after         the text after it
     * @param beforeColumns whether it is right after SELECT, not at the end
     */
    public record Limit(@NotNull String before, long rows, @NotNull String after, boolean beforeColumns) {
    }

    /**
     * With the message around it one line of a message box.
     */
    private static final int MAX_PART_LENGTH = 36;
    /**
     * Digits every server's limit takes.
     */
    private static final int MAX_LIMIT_DIGITS = 9;

    /**
     * Words that begin something else than an expression or a name. All of them are refused by the reading of what follows
     * as well; here they give the message its text.
     */
    private static final Set<String> OTHER_CLAUSES = Set.of(
        "UNION", "INTERSECT", "EXCEPT", "MINUS", "INTO", "FOR", "WINDOW", "QUALIFY", "OPTION", "OFFSET", "CONNECT", "START", "WITH", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "PIVOT", "UNPIVOT", "LOCK", "PROCEDURE", "TABLESAMPLE", "USING", "NATURAL", "APPLY", "STRAIGHT_JOIN"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$

    /**
     * Words that can't be an alias where one may be.
     */
    private static final Set<String> NO_ALIAS = Set.of(
        "ON", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "OUTER", "WHERE", "GROUP", "HAVING", "ORDER", "LIMIT", "FETCH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$

    private static final Set<String> COMPARISON_WORDS = Set.of("LIKE", "BETWEEN", "IS", "NOT", "NULL"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?"); //$NON-NLS-1$

    private static final Set<String> JOIN_WORDS = Set.of("JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    /**
     * The words the designer writes itself: only their case may differ.
     */
    private static final Set<String> WRITTEN_WORDS = Set.of(
        "SELECT", "DISTINCT", "FROM", "WHERE", "GROUP", "BY", "HAVING", "ORDER", "DESC", "AND", "ON", "AS", "BETWEEN", "LIKE", "IS", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$ //$NON-NLS-15$
        "NOT", "NULL", "COUNT", "SUM", "AVG", "MIN", "MAX"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$

    /**
     * Functions of several rows. One that is missing here is still told by GROUP BY: an output that is not in it.
     */
    private static final Set<String> AGGREGATES = Set.of(
        "COUNT", "COUNT_BIG", "SUM", "AVG", "MIN", "MAX", "TOTAL", "STRING_AGG", "LISTAGG", "GROUP_CONCAT", "ARRAY_AGG", "XMLAGG", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "JSON_AGG", "JSONB_AGG", "JSON_OBJECT_AGG", "JSONB_OBJECT_AGG", "JSON_ARRAYAGG", "JSON_OBJECTAGG", "JSON_GROUP_ARRAY", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
        "JSON_GROUP_OBJECT", "BOOL_AND", "BOOL_OR", "EVERY", "BIT_AND", "BIT_OR", "BIT_XOR", "ANY_VALUE", "MEDIAN", "STD", "STDDEV", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "STDDEV_POP", "STDDEV_SAMP", "STDEV", "STDEVP", "VARIANCE", "VAR_POP", "VAR_SAMP", "VAR", "VARP", "PERCENTILE_CONT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
        "PERCENTILE_DISC", "APPROX_COUNT_DISTINCT"); //$NON-NLS-1$ //$NON-NLS-2$

    private final String text;
    private final List<CodeToken> tokens;
    private boolean distinct;
    private Limit limit;
    private final List<Item> items = new ArrayList<>();
    private final List<Table> tables = new ArrayList<>();
    private final List<Condition> conditions = new ArrayList<>();
    private final List<Expression> groups = new ArrayList<>();
    private final List<Condition> groupConditions = new ArrayList<>();
    private final List<Order> orders = new ArrayList<>();

    private SQLSelectText(@NotNull String text, @NotNull List<CodeToken> tokens) {
        this.text = text;
        this.tokens = tokens;
    }

    /**
     * Reads one statement. It asks the server nothing. Comments before and after the statement are none of it
     * ({@link #getStart}, {@link #getEnd}).
     */
    @NotNull
    public static SQLSelectText read(@NotNull DBPDataSource dataSource, @NotNull String text) throws RefusedException {
        SQLSelectText select = new SQLSelectText(text, getTokens(dataSource, text));
        select.readStatement();
        return select;
    }

    /**
     * Whether two texts are the same code, as {@link #requireSame}.
     */
    public static boolean isSame(@NotNull DBPDataSource dataSource, @NotNull String text, @NotNull String other) {
        try {
            new SQLSelectText(text, getTokens(dataSource, text)).requireSame(dataSource, other);
            return true;
        } catch (RefusedException e) {
            return false;
        }
    }

    /**
     * Checks that another text is this statement: the same words, names, strings and characters in the same order.
     *
     * @throws RefusedException with the first part of this statement that the other text doesn't have
     */
    public void requireSame(@NotNull DBPDataSource dataSource, @NotNull String other) throws RefusedException {
        List<CodeToken> otherTokens = getTokens(dataSource, other);
        for (int i = 0; i < tokens.size(); i++) {
            if (i >= otherTokens.size() || !isSame(tokens.get(i), otherTokens.get(i), other)
                || i > 0 && isTight(tokens.get(i - 1), tokens.get(i))
                    && isApart(tokens.get(i - 1), tokens.get(i)) != isApart(otherTokens.get(i - 1), otherTokens.get(i))) {
                throw refuse(i, tokens.size());
            }
        }
        if (otherTokens.size() > tokens.size()) {
            // A part was added, for example a GROUP BY column: the statement as a whole can't be shown
            throw refuse(0, tokens.size());
        }
    }

    private boolean isSame(@NotNull CodeToken token, @NotNull CodeToken other, @NotNull String otherText) {
        String written = text.substring(token.start(), token.end());
        String otherWritten = otherText.substring(other.start(), other.end());
        return written.equals(otherWritten) || token.name() && !token.quoted() && other.name() && !other.quoted()
            && written.equalsIgnoreCase(otherWritten) && WRITTEN_WORDS.contains(written.toUpperCase(Locale.ENGLISH));
    }

    /**
     * Whether a space between two tokens may matter: {@code <=} and {@code < =}, {@code 10} and {@code 1 0}, {@code N'x'}.
     */
    private boolean isTight(@NotNull CodeToken token, @NotNull CodeToken next) {
        int kind = getCharacterKind(token);
        return kind != 0 && kind == getCharacterKind(next);
    }

    // 1: names, numbers, strings, 2: operators, 0: characters that end a token on every server
    private int getCharacterKind(@NotNull CodeToken token) {
        char c = text.charAt(token.start());
        return token.name() || token.end() - token.start() > 1 || Character.isLetterOrDigit(c) || c == '.' ? 1
            : "(),;[]{}".indexOf(c) >= 0 ? 0 : 2; //$NON-NLS-1$
    }

    private static boolean isApart(@NotNull CodeToken token, @NotNull CodeToken next) {
        return next.start() > token.end();
    }

    /**
     * The end of the statement in the text, without the delimiter and spaces after it.
     */
    public int getEnd() {
        return tokens.getLast().end();
    }

    public int getStart() {
        return tokens.getFirst().start();
    }

    public boolean isDistinct() {
        return distinct;
    }

    @Nullable
    public Limit getLimit() {
        return limit;
    }

    /**
     * The output; none for {@code *} alone.
     */
    @NotNull
    public List<Item> getItems() {
        return items;
    }

    @NotNull
    public List<Table> getTables() {
        return tables;
    }

    /**
     * The conditions of WHERE between which there is AND.
     */
    @NotNull
    public List<Condition> getConditions() {
        return conditions;
    }

    @NotNull
    public List<Expression> getGroups() {
        return groups;
    }

    /**
     * The conditions of HAVING between which there is AND.
     */
    @NotNull
    public List<Condition> getGroupConditions() {
        return groupConditions;
    }

    @NotNull
    public List<Order> getOrders() {
        return orders;
    }

    //////////////////////////////////////////////////////////
    // Reading

    @NotNull
    private static List<CodeToken> getTokens(@NotNull DBPDataSource dataSource, @NotNull String text) throws RefusedException {
        List<CodeToken> tokens = new ArrayList<>(
            SQLReadOnlyCheck.getCodeTokens(dataSource, SQLReadOnlyCheck.createSyntaxManager(dataSource), text));
        for (int length = getDelimiterLength(dataSource, text, tokens); length > 0; length = getDelimiterLength(dataSource, text, tokens)) {
            tokens.subList(tokens.size() - length, tokens.size()).clear();
        }
        if (tokens.isEmpty()) {
            throw new RefusedException(text.trim());
        }
        for (int i = 1; i < tokens.size(); i++) {
            // What is between tokens is a comment or a hint
            String gap = text.substring(tokens.get(i - 1).end(), tokens.get(i).start()).trim();
            if (!gap.isEmpty()) {
                throw new RefusedException(gap);
            }
        }
        return tokens;
    }

    /**
     * How many tokens at the end only end the statement: {@code ;}, a slash (a division has something after it), or a word
     * like GO at the start of a line, which may have a count. As the statement's text it would be a table's alias.
     */
    private static int getDelimiterLength(@NotNull DBPDataSource dataSource, @NotNull String text, @NotNull List<CodeToken> tokens) {
        if (tokens.isEmpty()) {
            return 0;
        }
        if (isCharacter(tokens.getLast(), ';') || isCharacter(tokens.getLast(), '/')) {
            return 1;
        }
        int word = tokens.size() - 1;
        while (word > 0 && text.substring(tokens.get(word).start(), tokens.get(word).end()).chars().allMatch(Character::isDigit)) {
            word--;
        }
        CodeToken token = tokens.get(word);
        return word > 0 && token.name() && !token.quoted()
            && text.substring(tokens.get(word - 1).end(), token.start()).indexOf('\n') >= 0
            && ArrayUtils.containsIgnoreCase(dataSource.getSQLDialect().getScriptDelimiters(), token.text()) ? tokens.size() - word : 0;
    }

    private void readStatement() throws RefusedException {
        int count = tokens.size();
        if (!isWord(0, "SELECT")) { //$NON-NLS-1$
            throw refuse(0, count);
        }
        int depth = 0;
        for (int i = 0; i < count; i++) {
            depth += getDepthChange(i);
            if (depth == 0 && isAnyWord(i, OTHER_CLAUSES)) {
                throw refuse(i, count);
            }
        }
        int from = 1;
        while (from < count && !(isWord(from, "FROM") && !isWord(from - 1, "DISTINCT"))) { //$NON-NLS-1$ //$NON-NLS-2$
            from = skip(from, count);
        }
        if (from >= count) {
            throw refuse(0, count);
        }
        readOutput(from);
        int where = find(from, count, "WHERE", "GROUP", "HAVING", "ORDER", "LIMIT", "FETCH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        readTables(from + 1, where);
        int group = where;
        if (isWord(where, "WHERE")) { //$NON-NLS-1$
            group = find(where, count, "GROUP", "HAVING", "ORDER", "LIMIT", "FETCH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            readConditions(where + 1, group, conditions);
        }
        int having = group;
        if (isWord(group, "GROUP")) { //$NON-NLS-1$
            having = find(group, count, "HAVING", "ORDER", "LIMIT", "FETCH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            for (int[] part : split(skipWord(group + 1, "BY"), having)) { //$NON-NLS-1$
                groups.add(readExpression(part[0], part[1], false));
            }
        }
        int order = having;
        if (isWord(having, "HAVING")) { //$NON-NLS-1$
            order = find(having, count, "ORDER", "LIMIT", "FETCH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            readConditions(having + 1, order, groupConditions);
        }
        int end = order;
        if (isWord(order, "ORDER")) { //$NON-NLS-1$
            end = find(order, count, "LIMIT", "FETCH"); //$NON-NLS-1$ //$NON-NLS-2$
            for (int[] part : split(skipWord(order + 1, "BY"), end)) { //$NON-NLS-1$
                boolean direction = isWord(part[1] - 1, "ASC") || isWord(part[1] - 1, "DESC"); //$NON-NLS-1$ //$NON-NLS-2$
                int expressionEnd = direction ? part[1] - 1 : part[1];
                orders.add(new Order(readExpression(part[0], expressionEnd, false), direction ? tokens.get(expressionEnd).text() : "")); //$NON-NLS-1$
            }
        }
        if (end < count) {
            readLimit(end, count);
        }
    }

    private void readOutput(int end) throws RefusedException {
        int start = 1;
        if (isWord(start, "DISTINCT")) { //$NON-NLS-1$
            distinct = true;
            start++;
            if (isWord(start, "ON")) { //$NON-NLS-1$
                throw refuse(start - 1, end);
            }
        }
        if (isWord(start, "TOP") && start + 1 < end) { //$NON-NLS-1$
            boolean parentheses = isCharacter(tokens.get(start + 1), '(');
            int number = start + (parentheses ? 2 : 1);
            int numberEnd = getNumberEnd(number, end);
            if (numberEnd > number) {
                int limitEnd = parentheses ? numberEnd + 1 : numberEnd;
                if (parentheses && (numberEnd >= end || !isCharacter(tokens.get(numberEnd), ')'))) {
                    throw refuse(start, end);
                }
                limit = createLimit(start, number, numberEnd, limitEnd, true);
                start = limitEnd;
            }
        }
        if (start == end - 1 && isCharacter(tokens.get(start), '*')) {
            return;
        }
        for (int[] part : split(start, end)) {
            items.add(readItem(part[0], part[1]));
        }
    }

    @NotNull
    private Item readItem(int from, int to) throws RefusedException {
        int last = to - 1;
        if (last > from && isWord(last - 1, "AS")) { //$NON-NLS-1$
            return new Item(readExpression(from, last - 1, false), getText(last, to), ' ' + getText(last - 1, to));
        }
        // Without AS a name after an expression is its label
        if (last > from && tokens.get(last).name() && !isExpression(from, to, false) && isExpression(from, last, false)) {
            return new Item(readExpression(from, last, false), getText(last, to), ' ' + getText(last, to));
        }
        if (isCharacter(tokens.get(from), '*') && to == from + 1) {
            return new Item(new Expression("*", null, null, false, List.of()), null, ""); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return new Item(readExpression(from, to, false), null, ""); //$NON-NLS-1$
    }

    private void readTables(int from, int end) throws RefusedException {
        int pos = from;
        SQLJoinKind kind = null;
        String joinText = ""; //$NON-NLS-1$
        while (true) {
            int start = pos;
            List<String> parts = new ArrayList<>();
            while (pos < end && tokens.get(pos).name()) {
                parts.add(getText(pos, pos + 1));
                pos++;
                if (pos + 1 < end && isCharacter(tokens.get(pos), '.')) {
                    pos++;
                } else {
                    break;
                }
            }
            if (parts.isEmpty() || parts.size() != (pos - start + 1) / 2) {
                throw refuse(start, end);
            }
            String name = getText(start, pos);
            String alias = null;
            String aliasClause = ""; //$NON-NLS-1$
            int aliasStart = pos;
            if (isWord(pos, "AS")) { //$NON-NLS-1$
                pos++;
            }
            if (pos < end && tokens.get(pos).name() && !isAnyWord(pos, NO_ALIAS)) {
                alias = getText(pos, pos + 1);
                pos++;
                aliasClause = ' ' + getText(aliasStart, pos);
            } else if (pos > aliasStart) {
                throw refuse(aliasStart, end);
            }
            List<Equality> condition = new ArrayList<>();
            if (kind != null && kind != SQLJoinKind.CROSS) {
                if (!isWord(pos, "ON")) { //$NON-NLS-1$
                    throw refuse(pos < end ? pos : start, end);
                }
                int conditionEnd = pos + 1;
                while (conditionEnd < end && !(isAnyWord(conditionEnd, JOIN_WORDS)
                    && !(conditionEnd + 1 < end && isCharacter(tokens.get(conditionEnd + 1), '(')))) {
                    conditionEnd = skip(conditionEnd, end);
                }
                for (int[] part : splitConditions(pos + 1, conditionEnd)) {
                    condition.add(readEquality(part[0], part[1]));
                }
                pos = conditionEnd;
            }
            tables.add(new Table(name, parts, alias, aliasClause, kind, joinText, condition));
            if (pos == end) {
                return;
            }
            int join = pos;
            kind = isWord(pos, "LEFT") ? SQLJoinKind.LEFT : isWord(pos, "RIGHT") ? SQLJoinKind.RIGHT //$NON-NLS-1$ //$NON-NLS-2$
                : isWord(pos, "FULL") ? SQLJoinKind.FULL : isWord(pos, "CROSS") ? SQLJoinKind.CROSS : SQLJoinKind.INNER; //$NON-NLS-1$ //$NON-NLS-2$
            if (kind != SQLJoinKind.INNER || isWord(pos, "INNER")) { //$NON-NLS-1$
                pos++;
                if (kind != SQLJoinKind.INNER && kind != SQLJoinKind.CROSS && isWord(pos, "OUTER")) { //$NON-NLS-1$
                    pos++;
                }
            }
            if (pos >= end || !isWord(pos, "JOIN")) { //$NON-NLS-1$
                throw refuse(join, end);
            }
            pos++;
            joinText = getText(join, pos);
        }
    }

    @NotNull
    private Equality readEquality(int from, int to) throws RefusedException {
        int operator = from;
        while (operator < to && !isCharacter(tokens.get(operator), '=')) {
            operator++;
        }
        Reference left = readReference(from, operator);
        Reference right = operator < to ? readReference(operator + 1, to) : null;
        if (left == null || right == null || left.qualifiers.isEmpty() || right.qualifiers.isEmpty()) {
            throw refuse(from, to);
        }
        return new Equality(getText(from, to), left, right);
    }

    private void readConditions(int from, int to, @NotNull List<Condition> read) throws RefusedException {
        for (int[] part : splitConditions(from, to)) {
            read.add(new Condition(readExpression(part[0], part[1], true), readComparison(part[0], part[1]), isLoose(part[0], part[1])));
        }
    }

    @Nullable
    private Comparison readComparison(int from, int to) throws RefusedException {
        int operator = from;
        while (operator < to && !isOperator(operator) && !isAnyWord(operator, COMPARISON_WORDS)) {
            operator = skip(operator, to);
        }
        int value = operator;
        StringBuilder text = new StringBuilder();
        while (value < to && (isOperator(value) || isAnyWord(value, COMPARISON_WORDS))) {
            boolean word = tokens.get(value).name();
            text.append(word && !text.isEmpty() ? " " : "").append(tokens.get(value).text().toUpperCase(Locale.ENGLISH)); //$NON-NLS-1$ //$NON-NLS-2$
            value++;
        }
        if (operator == from || value == operator || !isExpression(from, operator, false)) {
            return null;
        }
        Expression left = readExpression(from, operator, false);
        List<String> values = new ArrayList<>();
        while (left.column != null && value < to) {
            int end = value;
            while (end < to && !isWord(end, "AND")) { //$NON-NLS-1$
                end++;
            }
            String literal = readLiteral(value, end);
            if (literal == null) {
                return null;
            }
            values.add(literal);
            value = end + 1;
        }
        return left.column != null ? new Comparison(left, text.toString(), values) : null;
    }

    private boolean isOperator(int index) {
        return !tokens.get(index).name() && "=<>!".contains(getText(index, index + 1)); //$NON-NLS-1$
    }

    /**
     * The value of a string or a number, or null when it is something else.
     */
    @Nullable
    private String readLiteral(int from, int to) {
        if (from >= to) {
            return null;
        }
        String literal = getText(from, to);
        if (to == from + 1 && !tokens.get(from).name() && literal.length() > 1 && literal.startsWith("'") && literal.endsWith("'")) { //$NON-NLS-1$ //$NON-NLS-2$
            return literal.substring(1, literal.length() - 1).replace("''", "'"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return NUMBER.matcher(literal).matches() ? literal : null;
    }

    /**
     * The conditions between which there is AND: one when there is an operator that binds less.
     */
    @NotNull
    private List<int[]> splitConditions(int from, int to) throws RefusedException {
        List<int[]> parts = new ArrayList<>();
        if (isLoose(from, to)) {
            parts.add(new int[]{from, to});
            return parts;
        }
        int start = from;
        boolean between = false;
        for (int i = from; i < to; i = skip(i, to)) {
            if (isWord(i, "BETWEEN")) { //$NON-NLS-1$
                between = true;
            } else if (isWord(i, "AND")) { //$NON-NLS-1$
                if (between) {
                    between = false;
                } else {
                    parts.add(new int[]{start, i});
                    start = i + 1;
                }
            }
        }
        parts.add(new int[]{start, to});
        return requireParts(parts, from, to);
    }

    /**
     * Whether there is OR, XOR or {@code ||}, which is OR for MySQL.
     */
    private boolean isLoose(int from, int to) {
        for (int i = from; i < to; i = skip(i, to)) {
            if (isWord(i, "OR") || isWord(i, "XOR") //$NON-NLS-1$ //$NON-NLS-2$
                || isCharacter(tokens.get(i), '|') && i + 1 < to && isCharacter(tokens.get(i + 1), '|')) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private List<int[]> split(int from, int to) throws RefusedException {
        List<int[]> parts = new ArrayList<>();
        int start = from;
        for (int i = from; i < to; i = skip(i, to)) {
            if (isCharacter(tokens.get(i), ',')) {
                parts.add(new int[]{start, i});
                start = i + 1;
            }
        }
        parts.add(new int[]{start, to});
        return requireParts(parts, from, to);
    }

    @NotNull
    private List<int[]> requireParts(@NotNull List<int[]> parts, int from, int to) throws RefusedException {
        for (int[] part : parts) {
            if (part[0] >= part[1]) {
                throw refuse(Math.max(0, from - 1), to);
            }
        }
        return parts;
    }

    @NotNull
    private Expression readExpression(int from, int to, boolean condition) throws RefusedException {
        if (from >= to || !isExpression(from, to, condition)) {
            throw refuse(Math.min(from, tokens.size() - 1), Math.max(to, Math.min(from, tokens.size() - 1) + 1));
        }
        Reference column = readReference(from, to);
        SQLSelectBuilder.Group function = null;
        if (column == null && to - from >= 4 && isCharacter(tokens.get(from + 1), '(') && isCharacter(tokens.get(to - 1), ')')) {
            boolean distinctValues = isWord(from, "COUNT") && isWord(from + 2, "DISTINCT"); //$NON-NLS-1$ //$NON-NLS-2$
            function = distinctValues ? SQLSelectBuilder.Group.COUNT_DISTINCT : isWord(from, "COUNT") ? SQLSelectBuilder.Group.COUNT //$NON-NLS-1$
                : isWord(from, "SUM") ? SQLSelectBuilder.Group.SUM : isWord(from, "AVG") ? SQLSelectBuilder.Group.AVG //$NON-NLS-1$ //$NON-NLS-2$
                : isWord(from, "MIN") ? SQLSelectBuilder.Group.MIN : isWord(from, "MAX") ? SQLSelectBuilder.Group.MAX : null; //$NON-NLS-1$ //$NON-NLS-2$
            column = function != null ? readReference(from + (distinctValues ? 3 : 2), to - 1) : null;
            function = column != null ? function : null;
        }
        return new Expression(getText(from, to), column, function, isAggregate(from, to), findReferences(from, to));
    }

    /**
     * Whether the tokens are one expression for the parser. Strings and quoted names are replaced: the parser does not know
     * every server's quotes, and what is between them is no syntax.
     */
    private boolean isExpression(int from, int to, boolean condition) {
        StringBuilder plain = new StringBuilder();
        for (int i = from; i < to; i++) {
            CodeToken token = tokens.get(i);
            if (i > from && isApart(tokens.get(i - 1), token)) {
                plain.append(' ');
            }
            plain.append(token.quoted() ? "\"q\"" : token.name() || token.end() - token.start() == 1 //$NON-NLS-1$
                ? getText(i, i + 1) : "'s'"); //$NON-NLS-1$
        }
        try {
            if (condition) {
                SQLSemanticProcessor.parseCondExpression(plain.toString(), false);
            } else {
                SQLSemanticProcessor.parseExpression(plain.toString(), false);
            }
            return true;
        } catch (DBCException e) {
            return false;
        }
    }

    @Nullable
    private Reference readReference(int from, int to) {
        if ((to - from) % 2 == 0) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (int i = from; i < to; i++) {
            if ((i - from) % 2 == 1 ? !isCharacter(tokens.get(i), '.') : !tokens.get(i).name()) {
                return null;
            }
            if ((i - from) % 2 == 0) {
                parts.add(getText(i, i + 1));
            }
        }
        return new Reference(getText(from, to), List.copyOf(parts.subList(0, parts.size() - 1)), parts.getLast());
    }

    /**
     * The names that no parenthesis follows, with the names before them.
     */
    @NotNull
    private List<Reference> findReferences(int from, int to) {
        List<Reference> references = new ArrayList<>();
        for (int i = from; i < to; i++) {
            if (!tokens.get(i).name()) {
                continue;
            }
            int end = i + 1;
            while (end + 1 < to && isCharacter(tokens.get(end), '.') && tokens.get(end + 1).name()) {
                end += 2;
            }
            // t.* has the name of the table only
            boolean all = end + 1 < to && isCharacter(tokens.get(end), '.') && isCharacter(tokens.get(end + 1), '*');
            Reference reference = readReference(i, end);
            if (all) {
                references.add(new Reference(getText(i, end + 2), List.of(getText(i, end)), "*")); //$NON-NLS-1$
            } else if (reference != null && !(end < to && isCharacter(tokens.get(end), '('))) {
                references.add(reference);
            }
            i = end - 1;
        }
        return references;
    }

    private boolean isAggregate(int from, int to) {
        for (int i = from; i + 1 < to; i++) {
            if (isCharacter(tokens.get(i), '(') && isWord(i + 1, "SELECT")) { //$NON-NLS-1$
                // Its functions are of its own rows
                i = skip(i, to) - 1;
            } else if (isAnyWord(i, AGGREGATES) && isCharacter(tokens.get(i + 1), '(')) {
                int end = skip(i + 1, to);
                while (end + 1 < to && (isWord(end, "FILTER") || isWord(end, "WITHIN"))) { //$NON-NLS-1$ //$NON-NLS-2$
                    end = skip(isWord(end + 1, "GROUP") ? end + 2 : end + 1, to); //$NON-NLS-1$
                }
                if (end >= to || !isWord(end, "OVER")) { //$NON-NLS-1$
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * {@code LIMIT n}, {@code LIMIT 0, n} or {@code FETCH FIRST n ROWS ONLY}.
     */
    private void readLimit(int from, int to) throws RefusedException {
        int number = from + 1;
        boolean fetch = isWord(from, "FETCH"); //$NON-NLS-1$
        if (fetch) {
            number = isWord(number, "FIRST") || isWord(number, "NEXT") ? number + 1 : to; //$NON-NLS-1$ //$NON-NLS-2$
        } else if (number + 2 < to && getText(number, number + 1).equals("0") && isCharacter(tokens.get(number + 1), ',')) { //$NON-NLS-1$
            number += 2;
        }
        int end = getNumberEnd(number, to);
        boolean complete = !fetch ? end == to
            : end + 2 == to && (isWord(end, "ROW") || isWord(end, "ROWS")) && isWord(end + 1, "ONLY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (end <= number || !complete || limit != null) {
            throw refuse(from, to);
        }
        limit = createLimit(from, number, end, to, false);
    }

    @NotNull
    private Limit createLimit(int from, int number, int numberEnd, int to, boolean beforeColumns) throws RefusedException {
        String digits = getText(number, numberEnd);
        // No rows at all, and a number the designer would write in another way
        if (digits.length() > MAX_LIMIT_DIGITS || digits.startsWith("0")) { //$NON-NLS-1$
            throw refuse(from, to);
        }
        return new Limit(text.substring(tokens.get(from).start(), tokens.get(number).start()), Long.parseLong(digits),
            text.substring(tokens.get(numberEnd - 1).end(), tokens.get(to - 1).end()), beforeColumns);
    }

    //////////////////////////////////////////////////////////
    // Tokens

    @NotNull
    private RefusedException refuse(int from, int to) {
        return new RefusedException(getText(Math.min(from, tokens.size() - 1), Math.max(to, Math.min(from, tokens.size() - 1) + 1)));
    }

    @NotNull
    private String getText(int from, int to) {
        return text.substring(tokens.get(from).start(), tokens.get(to - 1).end());
    }

    private int getNumberEnd(int from, int to) {
        int end = from;
        while (end < to && Character.isDigit(text.charAt(tokens.get(end).start()))
            && (end == from || !isApart(tokens.get(end - 1), tokens.get(end)))) {
            end++;
        }
        return end;
    }

    private int find(int from, int to, @NotNull String... words) {
        Set<String> set = Set.of(words);
        int i = from + 1;
        while (i < to && !isAnyWord(i, set)) {
            i = skip(i, to);
        }
        return Math.min(i, to);
    }

    private int skipWord(int index, @NotNull String word) throws RefusedException {
        if (!isWord(index, word)) {
            throw refuse(index - 1, Math.min(index + 1, tokens.size()));
        }
        return index + 1;
    }

    /**
     * The token after this one, or after the parenthesis or CASE that it opens.
     */
    private int skip(int from, int to) {
        int depth = 0;
        int i = from;
        do {
            depth += getDepthChange(i);
            i++;
        } while (depth > 0 && i < to);
        return i;
    }

    private int getDepthChange(int index) {
        CodeToken token = tokens.get(index);
        return isCharacter(token, '(') || isCharacter(token, '[') || isWord(index, "CASE") ? 1 //$NON-NLS-1$
            : isCharacter(token, ')') || isCharacter(token, ']') || isWord(index, "END") ? -1 : 0; //$NON-NLS-1$
    }

    private static boolean isCharacter(@NotNull CodeToken token, char character) {
        return !token.name() && token.end() - token.start() == 1 && token.text().charAt(0) == character;
    }

    private boolean isWord(int index, @NotNull String word) {
        return isAnyWord(index, Set.of(word));
    }

    // A quoted name, or a name after a dot, is no key word
    private boolean isAnyWord(int index, @NotNull Set<String> words) {
        return index < tokens.size() && tokens.get(index).name() && !tokens.get(index).quoted()
            && words.contains(tokens.get(index).text().toUpperCase(Locale.ENGLISH))
            && (index == 0 || !isCharacter(tokens.get(index - 1), '.'));
    }
}
