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
package com.seizia.chromite.model.sql.builder;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.SQLJoinKind;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A SELECT put together from tables, joins and columns, and its SQL text (the query designer).
 *
 * 설계:
 * <ul>
 *     <li>이름은 모두 SQL에 쓸 글(따옴표까지)로 받는다. 메타데이터도 서버도 읽지 않으므로 화면이 바뀔 때마다 EDT에서 다시 쓸 수 있다.</li>
 *     <li>테이블은 넣은 순서로 쓴다. 조인으로 앞의 테이블에 닿는 첫 테이블이 다음이다. 바깥 조인은 순서가 바뀌면 뜻이 바뀌므로, 서버에 없는
 *     종류를 피하려고 순서를 바꾸지 않고 문제로 알린다.</li>
 *     <li>한 테이블이 앞의 테이블 여럿과 이어지면 조건을 AND로 한 ON에 쓴다. 종류가 서로 다르면 한 글로 쓸 수 없어 문제로 알린다.</li>
 *     <li>바깥 조인으로 남긴 행이 뒤의 조인에서 반드시 빠지면 그 조인을 알린다({@link Result#lostRows}). 조건은 모두 열과 열의 =이라, NULL로 채운
 *     테이블의 열이 조건에 있으면 그 행은 맞을 수 없다. 데이터가 아니라 글의 구조만으로 정해진다.</li>
 *     <li>이을 수 없는 테이블은 짐작해서 잇지 않는다. 글에는 "SQL 생성" ▸ INNER JOIN과 같은 주석을 쓰고 문제로 알린다.</li>
 *     <li>함수가 하나라도 있으면 출력하거나 정렬하는 나머지 열은 모두 GROUP BY에 들어간다({@link #getGroup}). 빠뜨리면 서버가 거절하거나(MySQL의 설정에
 *     따라서는) 아무 행의 값이 나온다.</li>
 *     <li>WHERE의 조건도 바깥 조인이 남긴 행을 빼면 알린다({@link Result#lostRowsOfFields}). 조건은 모두 AND로 이어지므로 NULL에서 참이 될 수 없는
 *     조건 하나면 정해진다. HAVING은 정하지 않는다. 한 그룹에 남긴 행과 이어진 행이 같이 있을 수 있다.</li>
 *     <li>쿼리 창에서 읽은 문장은 쓴 대로 다시 나온다. 이름, 별칭 앞의 AS, LEFT OUTER JOIN, ASC는 글로 받고, 열 하나로 나눌 수 없는 식과 조건은
 *     통째로 한 필드다({@link #addExpression}, {@link #addCondition}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md)
 * - 2026-12-29 별칭, 조건, 정렬, 그룹, DISTINCT, 행 수 제한 (docs/chromite/query-designer.md "열 표")
 * - 2026-12-29 읽은 문장의 글을 그대로 씀 (docs/chromite/query-designer.md "쿼리 창의 문장")
 */
public final class SQLSelectBuilder {

    private static final int LINE_LENGTH = 100;
    private static final String COLUMN_INDENT = "       "; //$NON-NLS-1$
    private static final Pattern LINE_BREAK = Pattern.compile("\\R+"); //$NON-NLS-1$

    /**
     * A table of the FROM clause. The same table may be there several times, with different aliases.
     */
    public static final class Source {
        private final String name;
        private final String alias;
        private final String aliasClause;

        private Source(@NotNull String name, @NotNull String alias, @NotNull String aliasClause) {
            this.name = name;
            this.alias = alias;
            this.aliasClause = aliasClause;
        }

        /**
         * What the columns are qualified with: the alias, or the name of a table without one.
         */
        @NotNull
        public String getAlias() {
            return alias;
        }
    }

    /**
     * Two columns that are equal in joined rows.
     *
     * @param text the condition as it is written, or null for one with the aliases of the join's tables
     */
    public record Pair(@NotNull String leftColumn, @NotNull String rightColumn, @Nullable String text) {
        public Pair(@NotNull String leftColumn, @NotNull String rightColumn) {
            this(leftColumn, rightColumn, null);
        }
    }

    public static final class Join {
        private final Source left;
        private final Source right;
        private final List<Pair> pairs;
        private SQLJoinKind kind;
        private SQLJoinKind textKind;
        private String text;

        private Join(@NotNull Source left, @NotNull Source right, @NotNull List<Pair> pairs, @NotNull SQLJoinKind kind) {
            this.left = left;
            this.right = right;
            this.pairs = List.copyOf(pairs);
            this.kind = kind;
        }

        @NotNull
        public SQLJoinKind getKind() {
            return kind;
        }

        /**
         * @param kind the kind with the left table before the right one
         */
        public void setKind(@NotNull SQLJoinKind kind) {
            this.kind = kind;
        }

        /**
         * @param kind the kind as the statement has it
         * @param text how the statement writes it (LEFT OUTER JOIN), as long as it has that kind
         */
        public void setText(@NotNull SQLJoinKind kind, @NotNull String text) {
            this.textKind = kind;
            this.text = text;
        }

        @NotNull
        public Source getLeft() {
            return left;
        }

        @NotNull
        public Source getRight() {
            return right;
        }
    }

    /**
     * What a column is in a grouped statement.
     */
    public enum Group {
        GROUP_BY("GROUP BY"), //$NON-NLS-1$
        COUNT("COUNT"), //$NON-NLS-1$
        COUNT_DISTINCT("COUNT(DISTINCT)"), //$NON-NLS-1$
        SUM("SUM"), //$NON-NLS-1$
        AVG("AVG"), //$NON-NLS-1$
        MIN("MIN"), //$NON-NLS-1$
        MAX("MAX"); //$NON-NLS-1$

        private final String text;

        Group(@NotNull String text) {
            this.text = text;
        }

        @NotNull
        public String getText() {
            return text;
        }
    }

    public enum Sort {
        ASCENDING,
        DESCENDING
    }

    /**
     * What the statement does with a column, or with an expression that is not split. The same column may be there several
     * times (MIN and MAX of it).
     */
    public static final class Field {
        private final Source source;
        private final String column;
        private final boolean aggregate;
        private final boolean groupable;
        private String name;
        private boolean selected;
        private String labelClause = ""; //$NON-NLS-1$
        private Group group;
        private Sort sort;
        private String sortClause = ""; //$NON-NLS-1$
        private String condition;
        private boolean dropsNull;
        private boolean loose;

        private Field(@Nullable Source source, @NotNull String column, boolean aggregate, boolean groupable) {
            this.source = source;
            this.column = column;
            this.aggregate = aggregate;
            this.groupable = groupable;
        }

        /**
         * @param name the column as the statement has it, or null for the column with its table's alias
         */
        public void setName(@Nullable String name) {
            this.name = name;
        }

        public boolean isSelected() {
            return selected;
        }

        public void setSelected(boolean selected) {
            this.selected = selected;
        }

        /**
         * @param label the output column's name in SQL, or null for the column's own
         */
        public void setLabel(@Nullable String label) {
            setLabelClause(label != null ? " AS " + label : ""); //$NON-NLS-1$ //$NON-NLS-2$
        }

        /**
         * @param labelClause the text after the expression: a space, AS if there is one, and the label
         */
        public void setLabelClause(@NotNull String labelClause) {
            this.labelClause = labelClause;
        }

        @Nullable
        public Group getChosenGroup() {
            return group;
        }

        /**
         * @param group null when nothing is chosen ({@link SQLSelectBuilder#getGroup} is what the statement has)
         */
        public void setGroup(@Nullable Group group) {
            this.group = group;
        }

        @Nullable
        public Sort getSort() {
            return sort;
        }

        /**
         * @param sortClause the text after the expression, until the sort is changed: ASC may be written
         */
        public void setSortClause(@NotNull String sortClause) {
            this.sortClause = sortClause;
        }

        @Nullable
        public String getCondition() {
            return condition;
        }

        /**
         * @param condition the whole condition with {@link #getExpression} in it, or null for none
         * @param dropsNull the condition is never true for NULL
         */
        public void setCondition(@Nullable String condition, boolean dropsNull) {
            this.condition = condition;
            this.dropsNull = dropsNull;
        }

        /**
         * The column, the function of it or the expression, as the statement's clauses have it.
         */
        @NotNull
        public String getExpression() {
            String text = source == null ? column : name != null ? name : source.alias + '.' + column;
            return switch (group) {
                case null -> text;
                case GROUP_BY -> text;
                case COUNT_DISTINCT -> "COUNT(DISTINCT " + text + ')'; //$NON-NLS-1$
                default -> group.text + '(' + text + ')';
            };
        }

        /**
         * Whether it is one value for several rows: its condition is one of HAVING.
         */
        public boolean isFunction() {
            return aggregate || group != null && group != Group.GROUP_BY;
        }

        private boolean isSameColumn(@NotNull Field other) {
            return source == other.source && column.equals(other.column)
                && (isFunction() ? group : null) == (other.isFunction() ? other.group : null);
        }
    }

    /**
     * Why the text is not a statement to run.
     */
    public enum Problem {
        NO_TABLE,
        /** No join leads to the table. */
        NOT_JOINED,
        /** The joins of the table to the ones before it are of different kinds. */
        MIXED_KINDS,
        /** The server does not have the kind of the table's join. */
        KIND_NOT_SUPPORTED,
        /** A grouped statement without an output column: all columns ({@code *}) can't be grouped, so the text has none. */
        NO_COLUMN,
        /** DISTINCT and a sort by a column that is not in the output: servers refuse it, or the order is not defined. */
        SORT_NOT_SELECTED
    }

    /**
     * Rows of an outer join that no row of the result has.
     *
     * @param kind    the outer join as written
     * @param sources the tables all rows of which it kept
     */
    public record LostRows(@NotNull SQLJoinKind kind, @NotNull List<Source> sources) {
    }

    /**
     * The rows an outer join adds: the tables that are NULL in all of them.
     */
    private record Kept(@NotNull LostRows rows, @NotNull Set<Source> nulls) {
    }

    /**
     * @param text      the statement; tables that are not joined are named in comments
     * @param problem   the first problem, or null when the statement is complete
     * @param source    the table of the problem
     * @param field     the column of the problem
     * @param exchanged the joins written with their right table before the left one
     * @param lostRows  the joins whose condition drops the rows an outer join before them kept
     * @param lostRowsOfFields the columns whose condition drops the rows an outer join kept
     */
    public record Result(@NotNull String text, @Nullable Problem problem, @Nullable Source source, @Nullable Field field,
                         @NotNull Set<Join> exchanged, @NotNull Map<Join, List<LostRows>> lostRows,
                         @NotNull Map<Field, List<LostRows>> lostRowsOfFields) {
    }

    private final Set<SQLJoinKind> supportedKinds;
    private final List<Source> sources = new ArrayList<>();
    private final List<Join> joins = new ArrayList<>();
    private final List<Field> fields = new ArrayList<>();
    /**
     * The fields with a sort, in the order of the ORDER BY clause.
     */
    private final List<Field> sortFields = new ArrayList<>();
    private List<String> groupOrder = List.of();
    private boolean distinct;
    private String limitBeforeColumns;
    private String limitAtEnd;

    /**
     * @param supportedKinds the joins the server has ({@link com.seizia.chromite.model.sql.SQLDialect#getJoinKinds})
     */
    public SQLSelectBuilder(@NotNull Set<SQLJoinKind> supportedKinds) {
        this.supportedKinds = Set.copyOf(supportedKinds);
    }

    @NotNull
    public Set<SQLJoinKind> getSupportedKinds() {
        return supportedKinds;
    }

    /**
     * @param name  the table's name in SQL
     * @param alias an alias no other table has
     */
    @NotNull
    public Source addSource(@NotNull String name, @NotNull String alias) {
        return addSource(name, alias, ' ' + alias);
    }

    /**
     * @param alias       what the columns are qualified with; no other table has it
     * @param aliasClause the text after the name: a space, AS if there is one, and the alias; empty without an alias
     */
    @NotNull
    public Source addSource(@NotNull String name, @NotNull String alias, @NotNull String aliasClause) {
        Source source = new Source(name, alias, aliasClause);
        sources.add(source);
        return source;
    }

    @NotNull
    public List<Source> getSources() {
        return List.copyOf(sources);
    }

    /**
     * Removes a table with its joins and fields.
     */
    public void removeSource(@NotNull Source source) {
        sources.remove(source);
        joins.removeIf(join -> join.left == source || join.right == source);
        fields.removeIf(field -> field.source == source);
        sortFields.removeIf(field -> field.source == source);
    }

    @NotNull
    public Join addJoin(@NotNull Source left, @NotNull Source right, @NotNull List<Pair> pairs, @NotNull SQLJoinKind kind) {
        Join join = new Join(left, right, pairs, kind);
        joins.add(join);
        return join;
    }

    public void removeJoin(@NotNull Join join) {
        joins.remove(join);
    }

    /**
     * Adds a column that does nothing yet. The output has the order of the fields; without any output column the statement
     * selects all columns ({@code *}).
     *
     * @param after the field it comes after, or null for the last place
     */
    @NotNull
    public Field addField(@NotNull Source source, @NotNull String column, @Nullable Field after) {
        Field field = new Field(source, column, false, true);
        fields.add(after != null ? fields.indexOf(after) + 1 : fields.size(), field);
        return field;
    }

    /**
     * Adds an expression, word for word, that does nothing yet.
     *
     * @param aggregate it has a function of several rows
     * @param groupable it becomes a GROUP BY expression of a grouped statement; not one the statement had without that, a
     *                  label or a position
     */
    @NotNull
    public Field addExpression(@NotNull String text, boolean aggregate, boolean groupable) {
        Field field = new Field(null, text, aggregate, groupable);
        fields.add(field);
        return field;
    }

    /**
     * Adds a condition, word for word.
     *
     * @param ofGroups it is one of HAVING, not of WHERE
     * @param loose    it needs parentheses beside another condition (OR)
     */
    @NotNull
    public Field addCondition(@NotNull String text, boolean ofGroups, boolean loose) {
        Field field = addExpression(text, ofGroups, false);
        field.condition = text;
        field.loose = loose;
        return field;
    }

    public void removeField(@NotNull Field field) {
        fields.remove(field);
        sortFields.remove(field);
    }

    /**
     * @param sort null to sort no longer; a field sorted anew is the last one of the ORDER BY clause
     */
    public void setSort(@NotNull Field field, @Nullable Sort sort) {
        field.sort = sort;
        field.sortClause = sort == Sort.DESCENDING ? " DESC" : ""; //$NON-NLS-1$ //$NON-NLS-2$
        if (sort == null) {
            sortFields.remove(field);
        } else if (!sortFields.contains(field)) {
            sortFields.add(field);
        }
    }

    /**
     * The place in the ORDER BY clause from 0, or -1.
     */
    public int getSortPosition(@NotNull Field field) {
        return sortFields.indexOf(field);
    }

    public int getSortCount() {
        return sortFields.size();
    }

    public void setSortPosition(@NotNull Field field, int position) {
        sortFields.remove(field);
        sortFields.add(position, field);
    }

    /**
     * What a field is in the statement: in a grouped one each column that is in the output or sorted, but no function, is
     * a GROUP BY column.
     */
    @Nullable
    public Group getGroup(@NotNull Field field) {
        return field.group == null && !field.aggregate && field.groupable && (field.selected || field.sort != null) && isGrouped()
            ? Group.GROUP_BY : field.group;
    }

    private boolean isGrouped() {
        return fields.stream().anyMatch(field -> field.group != null || field.aggregate);
    }

    /**
     * @param expressions the first expressions of the GROUP BY clause; the others follow in the order of the output
     */
    public void setGroupOrder(@NotNull List<String> expressions) {
        groupOrder = List.copyOf(expressions);
    }

    public boolean isDistinct() {
        return distinct;
    }

    public void setDistinct(boolean distinct) {
        this.distinct = distinct;
    }

    /**
     * @param beforeColumns the server's row limit after SELECT (TOP), or null
     * @param atEnd         the server's row limit after ORDER BY (LIMIT, FETCH FIRST), or null
     */
    public void setLimit(@Nullable String beforeColumns, @Nullable String atEnd) {
        limitBeforeColumns = beforeColumns;
        limitAtEnd = atEnd;
    }

    @NotNull
    public Result build() {
        if (sources.isEmpty()) {
            return new Result("", Problem.NO_TABLE, null, null, Set.of(), Map.of(), Map.of()); //$NON-NLS-1$
        }
        StringBuilder sql = new StringBuilder("SELECT "); //$NON-NLS-1$
        if (distinct) {
            sql.append("DISTINCT "); //$NON-NLS-1$
        }
        if (limitBeforeColumns != null) {
            sql.append(limitBeforeColumns).append(' ');
        }
        appendColumns(sql);
        Source first = sources.getFirst();
        sql.append("\nFROM ").append(first.name).append(first.aliasClause); //$NON-NLS-1$

        Problem problem = null;
        Source problemSource = null;
        Map<Join, Boolean> exchanged = new IdentityHashMap<>();
        List<Kept> keptRows = new ArrayList<>();
        Map<Join, List<LostRows>> lostRows = new IdentityHashMap<>();
        Set<Source> written = new LinkedHashSet<>(List.of(first));
        for (Source next = findNext(written); next != null; next = findNext(written)) {
            SQLJoinKind kind = null;
            String joinText = null;
            StringBuilder condition = new StringBuilder();
            Map<Join, Source> conditionSources = new LinkedHashMap<>();
            for (Join join : joins) {
                Source other = join.left == next ? join.right : join.right == next ? join.left : null;
                if (other == null || !written.contains(other)) {
                    continue;
                }
                SQLJoinKind writtenKind = join.kind;
                if (join.left == next) {
                    writtenKind = join.kind.getMirrored();
                    exchanged.put(join, true);
                }
                if (problem == null && kind != null && kind != writtenKind) {
                    problem = Problem.MIXED_KINDS;
                    problemSource = next;
                }
                if (kind == null) {
                    kind = writtenKind;
                    joinText = join.textKind == kind ? join.text : kind.getText();
                }
                if (!join.pairs.isEmpty()) {
                    conditionSources.put(join, other);
                }
                for (Pair pair : join.pairs) {
                    condition.append(condition.isEmpty() ? " ON " : " AND ").append(pair.text != null ? pair.text //$NON-NLS-1$ //$NON-NLS-2$
                        : join.left.alias + '.' + pair.leftColumn + " = " + join.right.alias + '.' + pair.rightColumn); //$NON-NLS-1$
                }
            }
            if (problem == null && !supportedKinds.contains(kind)) {
                problem = Problem.KIND_NOT_SUPPORTED;
                problemSource = next;
            }
            sql.append("\n\t").append(joinText).append(' ').append(next.name).append(next.aliasClause).append(condition); //$NON-NLS-1$
            findLostRows(keptRows, lostRows, kind, next, conditionSources, written);
            written.add(next);
        }
        for (Source source : sources) {
            if (!written.contains(source)) {
                // A line break in the name would end the comment
                sql.append("\n-- Can't determine condition to join table ") //$NON-NLS-1$
                    .append(LINE_BREAK.matcher(source.name).replaceAll(" ")).append(source.aliasClause); //$NON-NLS-1$
                if (problem == null) {
                    problem = Problem.NOT_JOINED;
                    problemSource = source;
                }
            }
        }
        appendClauses(sql);

        Map<Field, List<LostRows>> lostRowsOfFields = new IdentityHashMap<>();
        for (Field field : fields) {
            if (field.condition != null && field.dropsNull && !field.isFunction()) {
                List<LostRows> lost = keptRows.stream().filter(kept -> kept.nulls.contains(field.source)).map(Kept::rows).toList();
                if (!lost.isEmpty()) {
                    lostRowsOfFields.put(field, lost);
                }
            }
        }
        if (problem == Problem.MIXED_KINDS) {
            lostRows.clear();
            lostRowsOfFields.clear();
        }
        Field problemField = null;
        if (problem == null) {
            List<Field> output = fields.stream().filter(Field::isSelected).toList();
            if (output.isEmpty()) {
                problem = isGrouped() ? Problem.NO_COLUMN : null;
            } else if (distinct) {
                // An expression may be a label or a position of the output
                problemField = sortFields.stream()
                    .filter(field -> field.source != null && output.stream().noneMatch(field::isSameColumn)).findFirst().orElse(null);
                problem = problemField != null ? Problem.SORT_NOT_SELECTED : null;
            }
        }
        return new Result(sql.toString(), problem, problemSource, problemField, exchanged.keySet(), lostRows, lostRowsOfFields);
    }

    /**
     * The clauses after FROM. They have the expressions of the columns, not the names of the output: not every server
     * knows those in HAVING, and one may be the name of another column.
     */
    private void appendClauses(@NotNull StringBuilder sql) {
        appendConditions(sql, "WHERE ", false); //$NON-NLS-1$
        Set<String> groups = fields.stream().filter(field -> getGroup(field) == Group.GROUP_BY).map(Field::getExpression)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        if (!groups.isEmpty()) {
            Set<String> ordered = new LinkedHashSet<>(groupOrder);
            ordered.retainAll(groups);
            ordered.addAll(groups);
            sql.append("\nGROUP BY ").append(String.join(", ", ordered)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        appendConditions(sql, "HAVING ", true); //$NON-NLS-1$
        // Sorted once more by the same expression changes nothing, and SQL Server refuses it
        Map<String, String> sorts = new LinkedHashMap<>();
        sortFields.forEach(field -> sorts.putIfAbsent(field.getExpression(), field.sortClause));
        if (!sorts.isEmpty()) {
            sql.append("\nORDER BY ").append(sorts.entrySet().stream() //$NON-NLS-1$
                .map(sort -> sort.getKey() + sort.getValue())
                .collect(Collectors.joining(", "))); //$NON-NLS-1$
        }
        if (limitAtEnd != null) {
            sql.append('\n').append(limitAtEnd);
        }
    }

    private void appendConditions(@NotNull StringBuilder sql, @NotNull String clause, boolean ofFunctions) {
        List<Field> conditions = fields.stream().filter(field -> field.condition != null && field.isFunction() == ofFunctions).toList();
        if (!conditions.isEmpty()) {
            sql.append('\n').append(clause).append(conditions.stream()
                .map(field -> field.loose && conditions.size() > 1 ? '(' + field.condition + ')' : field.condition)
                .collect(Collectors.joining("\n\tAND "))); //$NON-NLS-1$
        }
    }

    /**
     * Follows the rows of the outer joins over one more join. A kept row is NULL in the tables the outer join found no row
     * in, so a condition on one of them finds no row either: an outer join makes the new table NULL too, an inner join (and
     * a right join, for the tables before it) drops the row.
     *
     * @param conditionSources the joins of the new table with the table before it in their conditions
     */
    private static void findLostRows(@NotNull List<Kept> keptRows, @NotNull Map<Join, List<LostRows>> lostRows, @NotNull SQLJoinKind kind,
                                     @NotNull Source next, @NotNull Map<Join, Source> conditionSources, @NotNull Set<Source> written) {
        boolean keepsLeft = kind == SQLJoinKind.LEFT || kind == SQLJoinKind.FULL;
        for (Kept kept : List.copyOf(keptRows)) {
            List<Join> onNull = conditionSources.keySet().stream().filter(join -> kept.nulls.contains(conditionSources.get(join))).toList();
            if (onNull.isEmpty()) {
                continue;
            }
            if (keepsLeft) {
                kept.nulls.add(next);
            } else {
                keptRows.remove(kept);
                onNull.forEach(join -> lostRows.computeIfAbsent(join, key -> new ArrayList<>()).add(kept.rows));
            }
        }
        if (keepsLeft) {
            keptRows.add(new Kept(new LostRows(kind, conditionSources.values().stream().distinct().toList()), new HashSet<>(Set.of(next))));
        }
        if (kind == SQLJoinKind.RIGHT || kind == SQLJoinKind.FULL) {
            keptRows.add(new Kept(new LostRows(kind, List.of(next)), new HashSet<>(written)));
        }
    }

    private void appendColumns(@NotNull StringBuilder sql) {
        if (fields.stream().noneMatch(Field::isSelected)) {
            if (!isGrouped()) {
                sql.append('*');
            }
            return;
        }
        int lineStart = 0;
        boolean first = true;
        for (Field field : fields) {
            if (!field.selected) {
                continue;
            }
            String text = field.getExpression() + field.labelClause;
            if (first) {
                first = false;
            } else {
                sql.append(',');
                if (sql.length() - lineStart + text.length() > LINE_LENGTH) {
                    sql.append('\n');
                    lineStart = sql.length();
                    sql.append(COLUMN_INDENT);
                } else {
                    sql.append(' ');
                }
            }
            sql.append(text);
        }
    }

    /**
     * The first table not written yet that a join leads to from the written ones.
     */
    @Nullable
    private Source findNext(@NotNull Set<Source> written) {
        for (Source source : sources) {
            if (!written.contains(source) && joins.stream().anyMatch(join ->
                join.left == source && written.contains(join.right) || join.right == source && written.contains(join.left))) {
                return source;
            }
        }
        return null;
    }
}
