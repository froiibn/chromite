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

import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.*;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads from the text of a query which column of which table in its FROM each result column is, as far as the text
 * proves it.
 *
 * 설계: 결과 그리드의 편집은 여기서 증명한 열에만 쓴다. 드라이버가 알려 주는 테이블 이름은 증명이 되지 못한다: SQLite, MySQL, PostgreSQL은 하위
 * 쿼리·CTE를 지난 열에도 실제 테이블의 이름을 주면서 열 이름은 별칭을 주므로, 이름만 맞으면 다른 열이나 다른 행에 쓴다. 그래서 아는 형태만
 * 증명하고 나머지는 모두 증명 실패다(읽기 전용).
 * <ul>
 *     <li>선택 목록의 항목은 테이블의 열이거나 {@code *}여야 한다. 앞에 붙은 이름이 FROM의 테이블(또는 그 별칭)이면 그 테이블의 열이다.
 *     하위 쿼리, WITH의 이름, 테이블 함수, PIVOT, 열 이름을 새로 붙인 별칭({@code t AS x(a, b)})의 열은 증명하지 않는다.</li>
 *     <li>{@code SELECT * FROM (쿼리) x}만은 안쪽 쿼리로 본다: 결과 열이 안쪽 쿼리의 열 그대로다. 필터와 정렬이 이 모양으로 감싼다.</li>
 *     <li>조인에서 테이블 이름 없이 쓴 열은 그 이름을 가진 것이 FROM에 하나뿐이어야 한다. 그래서 하위 쿼리와 CTE가 주는 열의 이름도
 *     읽는다({@link Source#columnNames}). 같은 이름이 둘이면 잰 서버 여섯은 모두 거절하지만, 재지 않은 서버가 말없이 한쪽을 고를 수 있어 거절에 기대지 않는다.</li>
 *     <li>{@code ROLLUP}, {@code CUBE}, {@code GROUPING SETS}로 묶은 쿼리의 열은 하나도 증명하지 않는다. 묶음에서 빠진 열은 실제 값 대신
 *     빈 값으로 보인다. 그런 칸을 고치면 보이지 않는 값을 덮어쓴다.</li>
 *     <li>{@code *}가 몇 열이 되는지는 글로 알 수 없으므로 그 뒤의 항목은 끝에서부터 센다. 센 자리가 맞는지는 결과 열의 이름으로 다시 확인한다.</li>
 * </ul>
 * 이름은 쓴 그대로 두고, 서버처럼 읽은 이름({@link #getServerName})으로 견준다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1021, docs/chromite/swing-grid-editing.md "결과 열이 어느 테이블의 열인지")
 * - 2026-12-29 식의 별칭도 봄. 별칭을 열보다 먼저 읽는 서버의 이름과, 따옴표를 글로 읽을 수 있는 서버의 이름은 열의 증명이 아님: MySQL에서
 *   {@code SELECT "code" AS code}의 글을 키로 써서 다른 행을 고쳤다 (작업 1047, 같은 문서)
 * - 2027-01-02 {@link #isReadOnce}: 열을 알려 주는 서버(PostgreSQL)에서 행을 증명하는 데 씀. 데이터를 바꾸는 CTE를 읽다가 생기던 내부 오류를 고침
 *   (작업 1027, 같은 문서 "PostgreSQL이 알려 주는 열")
 * - 2027-01-02 {@code ROLLUP}, {@code CUBE}, {@code GROUPING SETS}로 묶은 쿼리의 열은 증명하지 않음 (작업 1425, 같은 문서 "여러 묶음의 쿼리")
 */
public final class SQLResultColumnOrigins {

    /** The source is not known from the text: a column without a table name, or {@code *}, of a join */
    public static final int UNKNOWN_SOURCE = -1;

    /** Catalog, schema and table */
    private static final int MAX_TABLE_NAME_PARTS = 3;

    /** Words that the parser reads as functions in a GROUP BY. Their groups leave columns out */
    private static final Set<String> GROUPING_FUNCTIONS = Set.of("ROLLUP", "CUBE");

    /** Queries of the WITH that use each other twice double the sources with each of them */
    private static final int MAX_ROW_SOURCES = 1000;

    /** Clauses after a table name that the parser reads as an alias with column names: {@code t PARTITION (p0)} */
    private static final Set<String> CLAUSES_READ_AS_ALIAS = Set.of("PARTITION", "SUBPARTITION", "OPTION");

    /** Hints without WITH that the parser reads as the column names of an alias: {@code t AS x (NOLOCK)} (SQL Server) */
    private static final Set<String> HINTS_READ_AS_COLUMNS = Set.of(
        "NOLOCK", "READUNCOMMITTED", "READCOMMITTED", "REPEATABLEREAD", "SERIALIZABLE", "HOLDLOCK", "READPAST", "NOWAIT",
        "ROWLOCK", "PAGLOCK", "TABLOCK", "TABLOCKX", "UPDLOCK", "XLOCK");

    /**
     * Words that the server reads as a value when they have no quotes, also in a table with a column of that name
     * ({@code SELECT user FROM t}).
     */
    private static final Set<String> VALUE_WORDS = Set.of(
        "USER", "CURRENT_USER", "SESSION_USER", "SYSTEM_USER", "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", "SYSDATE", "SYSTIMESTAMP");

    /**
     * One source of the FROM.
     *
     * @param tableName   the name as written, the table first, then its schema and its catalog, or null when the source is no table
     * @param alias       the alias as written
     * @param columnNames names without quotes that a subquery or a query of the WITH gives, or null when they are not known
     */
    public record Source(@Nullable List<String> tableName, @Nullable String alias, @Nullable List<String> columnNames) {

        /**
         * @param part 0 for the table, 1 for the schema, 2 for the catalog
         */
        @Nullable
        public String getNamePart(int part) {
            return tableName == null || part >= tableName.size() || CommonUtils.isEmpty(tableName.get(part)) ? null : tableName.get(part);
        }
    }

    /**
     * The table column that a result column is.
     *
     * @param source      position in {@link #getSources}, or {@link #UNKNOWN_SOURCE}
     * @param column      the name of the column as the server reads it, or null for a column of {@code *}: its name is that
     *                    of the result column
     * @param isValueWord whether the server may have read the name as a value
     * @param isHidden    whether the name can mean something else than a column of one source of the join: an alias of
     *                    the select list, or the common column of a NATURAL JOIN or USING
     */
    public record Origin(int source, @Nullable String column, boolean isValueWord, boolean isHidden) {
    }

    /**
     * An item of the select list.
     *
     * @param qualifier the names before the column or {@code *}, the table first
     * @param column    the column as written, or null for {@code *}
     * @param alias     the alias as written
     */
    private record Item(@NotNull List<String> qualifier, @Nullable String column, @Nullable String alias) {
    }

    private final DBPDataSource dataSource;
    private final Select query;
    private final List<Source> sources;
    // null for an expression
    private final List<Item> items;
    // The alias of each item as written, null without one
    private final List<String> aliases;
    private final boolean grouped;
    private final boolean hasCommonColumns;
    // Names without quotes, null before they are read. Empty when a part of the query is not understood
    private List<String> rowTables;
    private int rowSourceCount;

    private SQLResultColumnOrigins(
        @NotNull DBPDataSource dataSource,
        @NotNull Select query,
        @NotNull List<Source> sources,
        @NotNull List<Item> items,
        @NotNull List<String> aliases,
        boolean grouped,
        boolean hasCommonColumns
    ) {
        this.dataSource = dataSource;
        this.query = query;
        this.sources = sources;
        this.items = items;
        this.aliases = aliases;
        this.grouped = grouped;
        this.hasCommonColumns = hasCommonColumns;
    }

    /**
     * The origins that the text of the query proves, or null when it proves none.
     */
    @Nullable
    public static SQLResultColumnOrigins read(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        List<WithItem<?>> withItems = new ArrayList<>();
        boolean grouped = false;
        Select statement = query.getStatement() instanceof Select ? (Select) query.getStatement() : null;
        Select select = statement;
        while (select != null) {
            withItems.addAll(CommonUtils.safeList(select.getWithItemsList()));
            if (select instanceof ParenthesedSelect parentheses) {
                select = parentheses.getSelect();
                continue;
            }
            if (!(select instanceof PlainSelect plain) || plain.getFromItem() == null || !isTableRowQuery(plain)) {
                return null;
            }
            grouped |= plain.getGroupBy() != null;
            if (isWrapper(plain)) {
                select = (Select) plain.getFromItem();
                continue;
            }
            List<Source> sources = new ArrayList<>();
            sources.add(readSource(dataSource, plain.getFromItem(), withItems));
            boolean hasCommonColumns = false;
            for (Join join : CommonUtils.safeList(plain.getJoins())) {
                sources.add(readSource(dataSource, join.getRightItem(), withItems));
                hasCommonColumns |= join.isNatural() || !CommonUtils.isEmpty(join.getUsingColumns());
            }
            return new SQLResultColumnOrigins(
                dataSource, statement, sources, readItems(plain), readAliases(plain), grouped, hasCommonColumns);
        }
        return null;
    }

    /**
     * Whether the table columns in a row of the query have the values of their rows in the FROM.
     */
    private static boolean isTableRowQuery(@NotNull PlainSelect select) {
        // SELECT INTO gives no rows: they are from a later statement of the batch
        return CommonUtils.isEmpty(select.getLateralViews()) && CommonUtils.isEmpty(select.getIntoTables())
            && (select.getGroupBy() == null || !isGroupingSeveralWays(select.getGroupBy()));
    }

    /**
     * Whether some of the groups leave out columns that others have: these columns are empty in the rows of such a group.
     */
    private static boolean isGroupingSeveralWays(@NotNull GroupByElement groupBy) {
        return groupBy.isMysqlWithRollup() || !CommonUtils.isEmpty(groupBy.getGroupingSets())
            || hasGroupingFunction(groupBy.getGroupByExpressionList());
    }

    private static boolean hasGroupingFunction(@Nullable List<?> expressions) {
        return CommonUtils.safeList(expressions).stream().anyMatch(
            expression -> expression instanceof Function function && GROUPING_FUNCTIONS.contains(function.getName().toUpperCase(Locale.ENGLISH))
                || expression instanceof List<?> list && hasGroupingFunction(list));
    }

    /**
     * Whether the query only gives all columns of the query in its FROM, in their order.
     */
    private static boolean isWrapper(@NotNull PlainSelect select) {
        if (!(select.getFromItem() instanceof ParenthesedSelect inner) || !CommonUtils.isEmpty(select.getJoins())
            || inner.getPivot() != null || inner.getUnPivot() != null || hasColumnNames(inner.getAlias())) {
            return false;
        }
        List<SelectItem<?>> items = select.getSelectItems();
        return items.size() == 1 && items.getFirst().getExpression() instanceof AllColumns all
            && CommonUtils.isEmpty(all.getReplaceExpressions()) && CommonUtils.isEmpty(all.getExceptColumns());
    }

    private static boolean hasColumnNames(@Nullable Alias alias) {
        return alias != null && !CommonUtils.isEmpty(alias.getAliasColumns());
    }

    @NotNull
    private static Source readSource(@NotNull DBPDataSource dataSource, @NotNull FromItem item, @NotNull List<WithItem<?>> withItems) {
        String alias = item.getAlias() == null ? null : item.getAlias().getName();
        if (!(item instanceof Table table)) {
            return new Source(null, alias, item instanceof ParenthesedSelect select && select.getPivot() == null && select.getUnPivot() == null
                && !hasColumnNames(select.getAlias()) ? readColumnNames(dataSource, select) : null);
        }
        boolean hasColumnNames = hasColumnNames(item.getAlias());
        if (hasColumnNames && !item.getAlias().isUseAs() && CLAUSES_READ_AS_ALIAS.contains(CommonUtils.notEmpty(alias).toUpperCase(Locale.ENGLISH))) {
            alias = null;
            hasColumnNames = false;
        }
        if (hasColumnNames && item.getAlias().getAliasColumns().stream()
            .allMatch(column -> HINTS_READ_AS_COLUMNS.contains(column.name.toUpperCase(Locale.ENGLISH)))) {
            // Should they be names after all, the columns they rename keep no name of the table and are not bound
            hasColumnNames = false;
        }
        List<String> name = table.getNameParts();
        // The name of a query of the WITH hides a table of the same name
        List<WithItem<?>> named = name.size() > 1 ? List.of()
            : withItems.stream().filter(withItem -> table.getUnquotedName().equalsIgnoreCase(withItem.getUnquotedAliasName())).toList();
        boolean isChanged = hasColumnNames || table.getPivot() != null || table.getUnPivot() != null;
        if (!named.isEmpty() || isChanged || name.size() > MAX_TABLE_NAME_PARTS) {
            WithItem<?> query = named.size() == 1 && !isChanged && CommonUtils.isEmpty(named.getFirst().getWithItemList()) ? named.getFirst() : null;
            // Not getSelect(): it fails for a query of the WITH that changes data
            return new Source(
                null,
                alias != null ? alias : table.getName(),
                query != null && query.getParenthesedStatement() instanceof Select select ? readColumnNames(dataSource, select) : null);
        }
        return new Source(name, alias, null);
    }

    /**
     * The names of the columns that an inner query gives, or null when one of them can't be read from its select list.
     */
    @Nullable
    private static List<String> readColumnNames(@NotNull DBPDataSource dataSource, @Nullable Select select) {
        while (select instanceof ParenthesedSelect parentheses) {
            select = parentheses.getSelect();
        }
        if (!(select instanceof PlainSelect plain)) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (SelectItem<?> item : plain.getSelectItems()) {
            if (item.getAlias() != null) {
                names.add(getPlainName(dataSource, item.getAlias().getName()));
            } else if (item.getExpression() instanceof Column column && column.getArrayConstructor() == null) {
                names.add(getPlainName(dataSource, column.getColumnName()));
            } else {
                return null;
            }
        }
        return names;
    }

    @NotNull
    private static List<Item> readItems(@NotNull PlainSelect select) {
        List<Item> items = new ArrayList<>();
        for (SelectItem<?> selectItem : select.getSelectItems()) {
            Expression expression = selectItem.getExpression();
            if (expression instanceof AllColumns all && CommonUtils.isEmpty(all.getReplaceExpressions())) {
                items.add(new Item(getNameParts(all instanceof AllTableColumns ofTable ? ofTable.getTable() : null), null, null));
            } else if (expression instanceof Column column && column.getArrayConstructor() == null) {
                items.add(new Item(
                    getNameParts(column.getTable()),
                    column.getColumnName(),
                    selectItem.getAlias() == null ? null : selectItem.getAlias().getName()));
            } else {
                items.add(null);
            }
        }
        return items;
    }

    @NotNull
    private static List<String> readAliases(@NotNull PlainSelect select) {
        List<String> aliases = new ArrayList<>();
        for (SelectItem<?> item : select.getSelectItems()) {
            aliases.add(item.getAlias() == null ? null : item.getAlias().getName());
        }
        return aliases;
    }

    @NotNull
    private static List<String> getNameParts(@Nullable Table table) {
        return table == null ? List.of() : table.getNameParts();
    }

    @NotNull
    public List<Source> getSources() {
        return sources;
    }

    /**
     * Whether the query groups its rows.
     */
    public boolean isGrouped() {
        return grouped;
    }

    /**
     * Whether the rows of the query are made from the table at one place of the text only: then all columns of the table in
     * a row of the result are from one row of the table. Also looks into subqueries; a query of the WITH counts at each
     * use. Tables of the same name in two schemas count as one table.
     *
     * @param tableName name of the table as the server has it
     */
    public boolean isReadOnce(@NotNull String tableName) {
        if (rowTables == null) {
            rowTables = new ArrayList<>();
            if (!readRowTables(query, List.of())) {
                rowTables.clear();
            }
        }
        return rowTables.stream().filter(tableName::equalsIgnoreCase).count() == 1;
    }

    /**
     * Collects the tables that the rows of the query are made from, each as often as it is read. Tables in conditions and
     * in the select list only give values.
     *
     * @param outerItems queries of the WITH that the query sees
     * @return false for a query that is not understood
     */
    private boolean readRowTables(@Nullable Select select, @NotNull List<WithItem<?>> outerItems) {
        if (select instanceof Values) {
            return true;
        } else if (select == null) {
            return false;
        }
        List<WithItem<?>> withItems = new ArrayList<>(outerItems);
        for (WithItem<?> withItem : CommonUtils.safeList(select.getWithItemsList())) {
            // A query that changes data gives its rows as they are after or before the change
            if (withItem.isRecursive() || !(withItem.getParenthesedStatement() instanceof Select)) {
                return false;
            }
            withItems.add(withItem);
        }
        if (select instanceof ParenthesedSelect parentheses) {
            return readRowTables(parentheses.getSelect(), withItems);
        }
        return select instanceof PlainSelect plain && isTableRowQuery(plain)
            && (plain.getFromItem() == null || readRowTables(plain.getFromItem(), plain.getJoins(), withItems));
    }

    private boolean readRowTables(@NotNull FromItem first, @Nullable List<Join> joins, @NotNull List<WithItem<?>> withItems) {
        List<FromItem> fromItems = new ArrayList<>(List.of(first));
        CommonUtils.safeList(joins).forEach(join -> fromItems.add(join.getRightItem()));
        for (FromItem item : fromItems) {
            if (++rowSourceCount > MAX_ROW_SOURCES || item.getPivot() != null || item.getUnPivot() != null) {
                return false;
            }
            boolean isRead = switch (item) {
                case Table table -> readRowTables(table, withItems);
                case Select select -> readRowTables(select, withItems);
                case ParenthesedFromItem parentheses -> readRowTables(parentheses.getFromItem(), parentheses.getJoins(), withItems);
                // The columns of a function are columns of no table
                case TableFunction ignored -> true;
                default -> false;
            };
            if (!isRead) {
                return false;
            }
        }
        return true;
    }

    private boolean readRowTables(@NotNull Table table, @NotNull List<WithItem<?>> withItems) {
        if (table.getNameParts().size() == 1) {
            for (int i = withItems.size() - 1; i >= 0; i--) {
                if (isSameName(withItems.get(i).getAliasName(), table.getName(), false)) {
                    // It sees only the queries before it: a table of its own name in it is the table
                    return readRowTables((Select) withItems.get(i).getParenthesedStatement(), withItems.subList(0, i));
                }
            }
        }
        rowTables.add(getPlainName(table.getName()));
        return true;
    }

    /**
     * The table column that the result column at the position is, or null when the text doesn't prove it.
     *
     * @param position    zero based
     * @param columnCount number of columns of the result
     * @param name        name of the result column
     * @param label       label of the result column
     */
    @Nullable
    public Origin getOrigin(int position, int columnCount, @NotNull String name, @NotNull String label) {
        Item item = getItem(position, columnCount);
        if (item == null) {
            return null;
        }
        int source = findSource(item.qualifier);
        if (source == UNKNOWN_SOURCE && !item.qualifier.isEmpty()) {
            // A field of a structured column, or a name that the text doesn't explain
            return null;
        }
        SQLDialect dialect = dataSource.getSQLDialect();
        if (item.column == null) {
            // Whether the names that * stands for are read as aliases too is not known
            return dialect.isAliasBeforeColumn() && isOtherAlias(item, name) ? null : new Origin(source, null, false, hasCommonColumns);
        }
        String shown = getPlainName(item.alias != null ? item.alias : item.column);
        if (!shown.equalsIgnoreCase(label) && !shown.equalsIgnoreCase(name)) {
            // The result has other columns than the select list
            return null;
        }
        boolean isAlias = isOtherAlias(item, item.column);
        if (isAlias && item.qualifier.isEmpty() && dialect.isAliasBeforeColumn()) {
            return null;
        }
        // Without an alias the server gives the column's own name, in the case it has
        String column = item.alias == null && item.column.equalsIgnoreCase(name) ? name : getServerName(item.column);
        boolean isValueWord = item.qualifier.isEmpty()
            && (VALUE_WORDS.contains(item.column.toUpperCase(Locale.ENGLISH)) || dialect.isQuotedNameText(item.column));
        return new Origin(source, column, isValueWord, hasCommonColumns || isAlias);
    }

    /**
     * Whether an item of the select list other than the given one has the name as its alias.
     */
    private boolean isOtherAlias(@NotNull Item item, @NotNull String name) {
        for (int i = 0; i < aliases.size(); i++) {
            if (aliases.get(i) != null && items.get(i) != item && isSameName(aliases.get(i), name, true)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private Item getItem(int position, int columnCount) {
        int first = -1;
        int last = -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) != null && items.get(i).column == null) {
                first = first < 0 ? i : first;
                last = i;
            }
        }
        if (first < 0) {
            return items.size() == columnCount ? items.get(position) : null;
        }
        int fromEnd = columnCount - position;
        if (columnCount < items.size()) {
            return null;
        } else if (position < first) {
            return items.get(position);
        } else if (fromEnd < items.size() - last) {
            return items.get(items.size() - fromEnd);
        } else if (first == last) {
            return items.get(first);
        }
        // Between two *: which of them the column is from is not known
        for (int i = first; i <= last; i++) {
            if (items.get(i) == null || items.get(i).column != null) {
                return null;
            }
        }
        return new Item(List.of(), null, null);
    }

    /**
     * The source that the names before a column mean, {@link #UNKNOWN_SOURCE} when that is not exactly one.
     */
    private int findSource(@NotNull List<String> qualifier) {
        if (qualifier.isEmpty()) {
            return sources.size() == 1 ? 0 : UNKNOWN_SOURCE;
        }
        int found = findSource(qualifier, false);
        return found == UNKNOWN_SOURCE ? findSource(qualifier, true) : found;
    }

    private int findSource(@NotNull List<String> qualifier, boolean ignoreCase) {
        int found = UNKNOWN_SOURCE;
        for (int i = 0; i < sources.size(); i++) {
            if (isNamed(sources.get(i), qualifier, ignoreCase)) {
                if (found != UNKNOWN_SOURCE) {
                    return UNKNOWN_SOURCE;
                }
                found = i;
            }
        }
        return found;
    }

    private boolean isNamed(@NotNull Source source, @NotNull List<String> qualifier, boolean ignoreCase) {
        if (source.alias != null) {
            return qualifier.size() == 1 && isSameName(source.alias, qualifier.getFirst(), ignoreCase);
        }
        for (int i = 0; i < qualifier.size(); i++) {
            String part = source.getNamePart(i);
            if (part == null ? i == 0 : !isSameName(part, qualifier.get(i), ignoreCase)) {
                return false;
            }
        }
        return true;
    }

    private boolean isSameName(@NotNull String name1, @NotNull String name2, boolean ignoreCase) {
        return ignoreCase ? getPlainName(name1).equalsIgnoreCase(getPlainName(name2)) : getServerName(name1).equals(getServerName(name2));
    }

    /**
     * The name as the server reads it: without quotes, or in the case it gives to names without quotes.
     */
    @NotNull
    public String getServerName(@NotNull String written) {
        String plain = getPlainName(written);
        return plain.equals(written) ? CommonUtils.notEmpty(DBObjectNameCaseTransformer.transformName(dataSource, written)) : plain;
    }

    /**
     * The name without its quotes.
     */
    @NotNull
    public String getPlainName(@NotNull String written) {
        return getPlainName(dataSource, written);
    }

    @NotNull
    private static String getPlainName(@NotNull DBPDataSource dataSource, @NotNull String written) {
        SQLDialect dialect = dataSource.getSQLDialect();
        if (written.length() > 1 && written.charAt(0) == '\'' && written.endsWith("'")) {
            // SELECT i 'my column'
            return written.substring(1, written.length() - 1).replace("''", "'");
        }
        return dialect.isQuotedIdentifier(written) ? dialect.getUnquotedIdentifier(written) : written;
    }
}
