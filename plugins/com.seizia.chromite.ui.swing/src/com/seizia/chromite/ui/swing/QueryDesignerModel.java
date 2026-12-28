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

import com.seizia.chromite.ui.swing.internal.GridFilterMessages;
import com.seizia.chromite.ui.swing.internal.QueryDesignerMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeConstraint;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLJoinKind;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.builder.SQLSelectBuilder;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.Action;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The tables of a query designer: the boxes and lines of the diagram and the SELECT they make.
 *
 * 설계:
 * <ul>
 *     <li>테이블의 열과 외래 키는 넣을 때 한 번 읽고({@link #read}, 작업 스레드), 그때 SQL에 쓸 이름까지 만들어 둔다. 그 뒤에는 메타데이터를 읽지
 *     않으므로 상자를 옮기거나 열을 골라도 서버에 가는 것이 없고, 연결이 닫혀도 화면이 그대로다.</li>
 *     <li>선은 두 상자 사이에 쓸 수 있는 외래 키다. 두 테이블 사이에 외래 키가 하나뿐이면 처음부터 잇고, 여럿이면 어느 것인지 짐작하지 않고
 *     점선으로 둔다. 같은 테이블을 한 번 더 넣으면 새 상자는 언제나 점선이다.</li>
 *     <li>외래 키가 없으면 사용자가 열에서 열로 선을 긋는다. 이름이 같은 열을 찾아 잇지 않는다. 그은 선은 이은 동안만 있다.</li>
 *     <li>조건은 결과 그리드의 열 필터와 같은 연산자와 값 처리로 쓴다({@link ColumnCondition}). 값을 친 때 한 번 SQL로 바꾸어 둔다.</li>
 *     <li>행 수 제한은 "상위 1000개 행 선택"과 같은 문법이다. 작은 문장에 걸어 보고 글과 자리만 가져온다({@link #readLimitForm}): 변환기가 문장을
 *     다시 쓰면(TOP) 줄 나눔이 없어지고, 값이나 이름에 LIMIT 같은 낱말이 있으면 제한이 빠진다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md)
 * - 2026-12-29 별칭, 조건, 정렬, 그룹, DISTINCT, 행 수 제한 (docs/chromite/query-designer.md "열 표")
 * - 2026-12-29 열린 디자이너에 테이블 넣기({@link #add}), 그은 선({@link #draw}) (docs/chromite/query-designer.md)
 */
final class QueryDesignerModel {

    private static final Log log = Log.getLog(QueryDesignerModel.class);

    /**
     * More boxes can't be overlooked, and a join of many tables keeps the server's planner busy for long.
     */
    static final int MAX_TABLES = 30;

    private static final String LIMIT_PROBE = "SELECT "; //$NON-NLS-1$
    private static final String LIMIT_PROBE_END = " x FROM t ORDER BY x"; //$NON-NLS-1$
    private static final String LIMIT_MARK = "1234567"; //$NON-NLS-1$
    /**
     * A number with a larger exponent would be written as a text of that many digits.
     */
    private static final int MAX_SCALE = 100;
    private static final List<ColumnCondition.Op> NUMBER_OPERATORS = List.of(ColumnCondition.Op.EQUALS, ColumnCondition.Op.NOT_EQUALS,
        ColumnCondition.Op.GREATER, ColumnCondition.Op.GREATER_EQUALS, ColumnCondition.Op.LESS, ColumnCondition.Op.LESS_EQUALS,
        ColumnCondition.Op.BETWEEN, ColumnCondition.Op.IS_NULL, ColumnCondition.Op.IS_NOT_NULL);

    /**
     * What a table is in SQL, read once.
     *
     * @param columns    the names in SQL by the names shown
     * @param attributes the columns by the names shown: their types, for conditions
     */
    record Table(@NotNull ErdDiagramModel.Entity entity, @NotNull String name, @NotNull Map<String, String> columns,
                 @NotNull Map<String, DBSEntityAttribute> attributes) {
    }

    /**
     * Tables read to be added.
     *
     * @param tables in the order of the selection; one that is shown already is the same {@link Table}
     * @param keys   the foreign keys of the tables that are not shown yet, among them and with the shown ones
     */
    record Read(@NotNull List<Table> tables, @NotNull List<ErdDiagramModel.Link> keys) {
    }

    /**
     * How the server limits the rows of a statement: one of the two texts, with {@link #LIMIT_MARK} for the number.
     */
    private record LimitForm(@Nullable String beforeColumns, @Nullable String atEnd) {
    }

    /**
     * A line of the column grid: what the statement does with a column.
     */
    static final class Line {
        private final ErdDiagramModel.Entity entity;
        private final ErdDiagramModel.Column column;
        private final SQLSelectBuilder.Field field;
        private String label = ""; //$NON-NLS-1$
        @Nullable
        private ColumnCondition.Op operator;
        private String value = ""; //$NON-NLS-1$
        private String endValue = ""; //$NON-NLS-1$
        @Nullable
        private String error;

        private Line(@NotNull ErdDiagramModel.Entity entity, @NotNull ErdDiagramModel.Column column, @NotNull SQLSelectBuilder.Field field) {
            this.entity = entity;
            this.column = column;
            this.field = field;
        }

        boolean isOutput() {
            return field.isSelected();
        }

        @NotNull
        String getLabel() {
            return label;
        }

        @Nullable
        SQLSelectBuilder.Sort getSort() {
            return field.getSort();
        }

        @Nullable
        ColumnCondition.Op getOperator() {
            return operator;
        }

        @NotNull
        String getValue() {
            return value;
        }

        @NotNull
        String getEndValue() {
            return endValue;
        }

        /**
         * Why the condition can't be written, or null.
         */
        @Nullable
        String getError() {
            return error;
        }
    }

    private final DBPDataSourceContainer dataSource;
    private final SQLSelectBuilder builder;
    /**
     * The foreign keys between the tables as read (their boxes are not shown).
     */
    private final List<ErdDiagramModel.Link> keys = new ArrayList<>();
    private final Map<ErdDiagramModel.Entity, Table> tables = new IdentityHashMap<>();
    private final Map<ErdDiagramModel.Entity, SQLSelectBuilder.Source> sources = new IdentityHashMap<>();
    /**
     * The joined lines; a line of the diagram that is not here is only offered.
     */
    private final Map<ErdDiagramModel.Link, SQLSelectBuilder.Join> joins = new LinkedHashMap<>();
    /**
     * The lines of the column grid, in the order of the output.
     */
    private final List<Line> lines = new ArrayList<>();
    @Nullable
    private final LimitForm limitForm;
    private ErdDiagramModel diagram;
    private SQLSelectBuilder.Result result;

    /**
     * @param root a table of the connection and database
     */
    QueryDesignerModel(@NotNull DBSObject root, @NotNull Read read) {
        DBPDataSource dataSource = root.getDataSource();
        this.dataSource = dataSource.getContainer();
        this.builder = new SQLSelectBuilder(dataSource.getSQLDialect().getJoinKinds());
        this.limitForm = readLimitForm(dataSource);
        this.diagram = new ErdDiagramModel(root, new ArrayList<>(), List.of(), List.of(), null);
        add(read);
    }

    /**
     * Whether a query can be made of the selected objects: tables or views of one connection, and of one database unless a
     * statement can name another one. PostgreSQL can't: its dialect says it can, but each database has its own sessions, which
     * makes it an instance. EDT: reads no metadata.
     */
    static boolean canDesign(@NotNull List<? extends DBSObject> objects) {
        if (objects.isEmpty() || !objects.stream().allMatch(ObjectScripts::canSelect)) {
            return false;
        }
        DBPDataSource dataSource = objects.getFirst().getDataSource();
        // The objects of an open designer may be older than a reconnect: the connection and the database's name are compared
        if (dataSource == null || objects.stream().anyMatch(object ->
            object.getDataSource() == null || object.getDataSource().getContainer() != dataSource.getContainer())) {
            return false;
        }
        String catalog = getCatalogName(objects.getFirst());
        return objects.stream().allMatch(object -> Objects.equals(getCatalogName(object), catalog))
            || (dataSource.getSQLDialect().getCatalogUsage() & SQLDialect.USAGE_DML) != 0
            && !(DBUtils.getObjectOwnerInstance(objects.getFirst()) instanceof DBSCatalog);
    }

    @Nullable
    static String getCatalogName(@NotNull DBSObject object) {
        DBSCatalog catalog = DBUtils.getParentOfType(DBSCatalog.class, object);
        return catalog != null ? catalog.getName() : null;
    }

    /**
     * Shows a command that opens a query designer where one can be made of the objects, and disables it for too many.
     */
    static void updateAction(@NotNull Action action, @NotNull List<? extends DBSObject> objects) {
        boolean few = objects.size() <= MAX_TABLES;
        ContextMenus.set(action, canDesign(objects), few);
        action.putValue(Action.SHORT_DESCRIPTION, few ? null : NLS.bind(QueryDesignerMessages.qd_too_many_tables, MAX_TABLES));
    }

    /**
     * Reads the columns and foreign keys of tables: call in a job.
     *
     * @param shown the tables of the designer ({@link #getTables}): they are not read again, but keys with them are found
     */
    @NotNull
    static Read read(@NotNull DBRProgressMonitor monitor, @NotNull List<Table> shown, @NotNull List<DBSEntity> selected) throws DBException {
        DBPDataSourceContainer container = selected.getFirst().getDataSource().getContainer();
        checkConnected(container);
        List<DBSEntity> objects = new ArrayList<>();
        for (DBSEntity object : selected) {
            objects.add(findCurrent(monitor, object));
        }
        Map<DBSEntity, Table> tables = new LinkedHashMap<>();
        for (Table table : shown) {
            tables.put(findCurrent(monitor, table.entity.object), table);
        }
        if (tables.keySet().containsAll(objects)) {
            return new Read(objects.stream().map(tables::get).toList(), List.of());
        }
        ErdDiagramModel read = ErdDiagramModel.loadTables(monitor,
            Stream.concat(tables.keySet().stream(), objects.stream()).distinct().toList());
        for (String error : read.errors) {
            log.warn("Query designer: " + error);
        }
        Set<ErdDiagramModel.Entity> added = new HashSet<>();
        for (ErdDiagramModel.Entity entity : read.entities) {
            if (tables.containsKey(entity.object)) {
                continue;
            }
            Map<String, String> columns = new HashMap<>();
            Map<String, DBSEntityAttribute> attributes = new HashMap<>();
            for (DBSEntityAttribute attribute : CommonUtils.safeCollection(entity.object.getAttributes(monitor))) {
                columns.put(attribute.getName(), DBUtils.getQuotedIdentifier(attribute));
                attributes.put(attribute.getName(), attribute);
            }
            tables.put(entity.object, new Table(entity, DBUtils.getObjectFullName(entity.object, DBPEvaluationContext.DML), columns, attributes));
            added.add(entity);
        }
        List<ErdDiagramModel.Link> keys = read.links.stream()
            .filter(link -> added.contains(link.source()) || added.contains(link.target()))
            // A key whose referenced columns could not be read joins nothing
            .filter(link -> !link.sourceColumns().isEmpty() && link.sourceColumns().size() == link.targetColumns().size())
            .map(link -> new ErdDiagramModel.Link(tables.get(link.source().object).entity, tables.get(link.target().object).entity,
                link.name(), link.qualifiedName(), link.typeId(), link.sourceColumns(), link.targetColumns(), link.sourceEnd(), link.targetEnd()))
            .toList();
        checkConnected(container);
        // The FROM clause has the order of the selection, not of the names
        return new Read(objects.stream().map(tables::get).filter(Objects::nonNull).toList(), keys);
    }

    /**
     * Foreign keys that can't be read are left out, but not because the connection was closed meanwhile.
     */
    private static void checkConnected(@NotNull DBPDataSourceContainer container) throws DBException {
        if (!container.isConnected()) {
            throw new DBException("Connection '" + container.getName() + "' is closed");
        }
    }

    /**
     * The model's object of a table now: a refresh or a new connection makes another one, and foreign keys lead to it.
     */
    @NotNull
    private static DBSEntity findCurrent(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity object) throws DBException {
        return find(monitor, object) instanceof DBSEntity current ? current : object;
    }

    @Nullable
    private static DBSObject find(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        if (object instanceof DBPDataSource dataSource) {
            return dataSource.getContainer().getDataSource();
        }
        // The parent of the schemas on some servers
        if (object instanceof DBPDataSourceContainer container) {
            return container.getDataSource();
        }
        DBSObject parent = object.getParentObject() != null ? find(monitor, object.getParentObject()) : null;
        return parent instanceof DBSObjectContainer container ? container.getChild(monitor, object.getName()) : null;
    }

    @NotNull
    DBPDataSourceContainer getDataSource() {
        return dataSource;
    }

    /**
     * The boxes and lines; another one after a box or line was added or removed.
     */
    @NotNull
    ErdDiagramModel getDiagram() {
        return diagram;
    }

    @NotNull
    SQLSelectBuilder.Result getResult() {
        return result;
    }

    @NotNull
    String getAlias(@NotNull ErdDiagramModel.Entity entity) {
        return sources.get(entity).getAlias();
    }

    //////////////////////////////////////////////////////////
    // Tables

    @NotNull
    List<Table> getTables() {
        return tables.values().stream().distinct().toList();
    }

    /**
     * Adds a box for each table. A box is joined by the only foreign key between two tables that have one box each.
     *
     * @return the new boxes
     */
    @NotNull
    List<ErdDiagramModel.Entity> add(@NotNull Read read) {
        keys.addAll(read.keys);
        List<ErdDiagramModel.Entity> added = read.tables.stream().map(this::addBox).toList();
        updateLinks();
        for (ErdDiagramModel.Link link : diagram.links) {
            if ((added.contains(link.source()) || added.contains(link.target()))
                && getBoxes(tables.get(link.source()).entity).size() == 1 && getBoxes(tables.get(link.target()).entity).size() == 1
                && diagram.links.stream().filter(other -> isBetween(other, link.source(), link.target())).count() == 1) {
                join(link);
            }
        }
        update();
        return added;
    }

    /**
     * A second box of the same table, with an alias of its own.
     */
    @NotNull
    ErdDiagramModel.Entity addAgain(@NotNull ErdDiagramModel.Entity entity) {
        ErdDiagramModel.Entity added = addBox(tables.get(entity));
        updateLinks();
        update();
        return added;
    }

    boolean isFull() {
        return diagram.entities.size() >= MAX_TABLES;
    }

    void remove(@NotNull ErdDiagramModel.Entity entity) {
        builder.removeSource(sources.remove(entity));
        tables.remove(entity);
        joins.keySet().removeIf(link -> link.source() == entity || link.target() == entity);
        lines.removeIf(line -> line.entity == entity);
        diagram.entities.remove(entity);
        updateLinks();
        update();
    }

    @NotNull
    private ErdDiagramModel.Entity addBox(@NotNull Table table) {
        ErdDiagramModel.Entity read = table.entity;
        String alias = SQLUtils.generateEntityAlias(read.object,
            name -> builder.getSources().stream().anyMatch(source -> source.getAlias().equalsIgnoreCase(name)));
        ErdDiagramModel.Entity box = new ErdDiagramModel.Entity(read.object, read.title + "  " + alias, read.fullName, read.view, //$NON-NLS-1$
            false, read.columns, read.dataSourceId, read.path, read.qualifiedName);
        diagram.entities.add(box);
        tables.put(box, table);
        sources.put(box, builder.addSource(table.name, alias));
        return box;
    }

    //////////////////////////////////////////////////////////
    // Columns

    boolean isSelected(@NotNull ErdDiagramModel.Entity entity, @NotNull ErdDiagramModel.Column column) {
        return lines.stream().anyMatch(line -> line.entity == entity && line.column == column && line.isOutput());
    }

    /**
     * Puts a column in the output or takes it out. A line that is taken out goes, unless it sorts or has a condition.
     *
     * @param column the column, or null for all columns of the table: all are selected unless they are already
     */
    void toggle(@NotNull ErdDiagramModel.Entity entity, @Nullable ErdDiagramModel.Column column) {
        List<ErdDiagramModel.Column> columns = column != null ? List.of(column) : entity.columns;
        boolean select = !columns.stream().allMatch(item -> isSelected(entity, item));
        for (ErdDiagramModel.Column item : columns) {
            List<Line> own = lines.stream().filter(line -> line.entity == entity && line.column == item).toList();
            if (!select) {
                for (Line line : own) {
                    line.field.setSelected(false);
                    if (line.getSort() == null && line.operator == null) {
                        lines.remove(line);
                        builder.removeField(line.field);
                    }
                }
            } else if (own.isEmpty()) {
                addLine(entity, item, null).field.setSelected(true);
            } else if (!isSelected(entity, item)) {
                own.getFirst().field.setSelected(true);
            }
        }
        update();
    }

    //////////////////////////////////////////////////////////
    // Lines of the column grid

    @NotNull
    List<Line> getLines() {
        return lines;
    }

    @NotNull
    private Line addLine(@NotNull ErdDiagramModel.Entity entity, @NotNull ErdDiagramModel.Column column, @Nullable Line after) {
        Line line = new Line(entity, column,
            builder.addField(sources.get(entity), getColumn(entity, column.name()), after != null ? after.field : null));
        lines.add(after != null ? lines.indexOf(after) + 1 : lines.size(), line);
        return line;
    }

    /**
     * Another line of the same column, for a second function or condition.
     */
    void addAgain(@NotNull Line line) {
        addLine(line.entity, line.column, line).field.setSelected(true);
        update();
    }

    void remove(@NotNull Line line) {
        lines.remove(line);
        builder.removeField(line.field);
        update();
    }

    @NotNull
    String getName(@NotNull Line line) {
        return getAlias(line.entity) + '.' + line.column.name();
    }

    void setOutput(@NotNull Line line, boolean output) {
        line.field.setSelected(output);
        update();
    }

    void setLabel(@NotNull Line line, @NotNull String label) {
        line.label = label.trim();
        line.field.setLabel(line.label.isEmpty() ? null : quoteLabel(line.label));
        update();
    }

    /**
     * A typed name as an identifier. {@link DBUtils#getQuotedIdentifier} takes a text between quotes as it is, so a text such
     * as {@code "a", b "c"} would be more than a name.
     */
    @NotNull
    private String quoteLabel(@NotNull String label) {
        SQLDialect dialect = diagram.root.getDataSource().getSQLDialect();
        String name = CommonUtils.notEmpty(dialect.getUnquotedIdentifier(label));
        if (name.isEmpty()) {
            // Two quotes only
            name = label;
        }
        if (!dialect.isQuotedIdentifier(name) && !dialect.mustBeQuoted(name, true)) {
            return name;
        }
        String[][] quotes = dialect.getIdentifierQuoteStrings();
        String[] quote = ArrayUtils.isEmpty(quotes) ? BasicSQLDialect.DEFAULT_IDENTIFIER_QUOTES[0] : quotes[0];
        return quote[0] + name.replace(quote[1], quote[1] + quote[1]) + quote[1];
    }

    void setSort(@NotNull Line line, @Nullable SQLSelectBuilder.Sort sort) {
        builder.setSort(line.field, sort);
        update();
    }

    /**
     * The place in the ORDER BY clause from 1, or 0.
     */
    int getSortPosition(@NotNull Line line) {
        return builder.getSortPosition(line.field) + 1;
    }

    int getSortCount() {
        return builder.getSortCount();
    }

    void setSortPosition(@NotNull Line line, int position) {
        builder.setSortPosition(line.field, position - 1);
        update();
    }

    /**
     * What the column is in the statement, also when it is grouped only because of another line.
     */
    @Nullable
    SQLSelectBuilder.Group getGroup(@NotNull Line line) {
        return builder.getGroup(line.field);
    }

    /**
     * The groups a line can have; null among them for none.
     */
    @NotNull
    List<SQLSelectBuilder.Group> getGroups(@NotNull Line line) {
        DBSEntityAttribute attribute = getAttribute(line);
        List<SQLSelectBuilder.Group> groups = new ArrayList<>();
        SQLSelectBuilder.Group chosen = line.field.getChosenGroup();
        line.field.setGroup(null);
        if (builder.getGroup(line.field) == null) {
            groups.add(null);
        }
        line.field.setGroup(chosen);
        groups.add(SQLSelectBuilder.Group.GROUP_BY);
        groups.add(SQLSelectBuilder.Group.COUNT);
        if (createCondition(attribute).getOperators().contains(ColumnCondition.Op.EQUALS)) {
            groups.add(SQLSelectBuilder.Group.COUNT_DISTINCT);
        }
        // The model takes bits for numbers, but SQL Server has no function of them
        switch (attribute.getTypeID() == Types.BIT ? DBPDataKind.BOOLEAN : attribute.getDataKind()) {
            case NUMERIC -> groups.addAll(List.of(SQLSelectBuilder.Group.SUM, SQLSelectBuilder.Group.AVG,
                SQLSelectBuilder.Group.MIN, SQLSelectBuilder.Group.MAX));
            case STRING, DATETIME -> groups.addAll(List.of(SQLSelectBuilder.Group.MIN, SQLSelectBuilder.Group.MAX));
            default -> {
                // No order
            }
        }
        return groups;
    }

    void setGroup(@NotNull Line line, @Nullable SQLSelectBuilder.Group group) {
        line.field.setGroup(group);
        if (line.operator != null && !getOperators(line).contains(line.operator)) {
            line.operator = null;
        }
        updateCondition(line);
        update();
    }

    /**
     * The operators of the column filter for the column's type, or for numbers when the line is a function that gives one.
     */
    @NotNull
    List<ColumnCondition.Op> getOperators(@NotNull Line line) {
        return isNumberFunction(line) ? NUMBER_OPERATORS : createCondition(getAttribute(line)).getOperators();
    }

    /**
     * Sets the condition of a line.
     *
     * @param operator null for no condition
     */
    void setCondition(@NotNull Line line, @Nullable ColumnCondition.Op operator, @NotNull String value, @NotNull String endValue) {
        line.operator = operator;
        line.value = value;
        line.endValue = endValue;
        updateCondition(line);
        update();
    }

    /**
     * The rows of outer joins that a line's condition drops.
     */
    @NotNull
    List<SQLSelectBuilder.LostRows> getLostRows(@NotNull Line line) {
        return result.lostRowsOfFields().getOrDefault(line.field, List.of());
    }

    /**
     * The name of the column of the statement's problem.
     */
    @Nullable
    String getProblemColumn() {
        return lines.stream().filter(line -> line.field == result.field()).map(this::getName).findFirst().orElse(null);
    }

    /**
     * The first line whose condition can't be written.
     */
    @Nullable
    Line getInvalidLine() {
        return lines.stream().filter(line -> line.error != null).findFirst().orElse(null);
    }

    private void updateCondition(@NotNull Line line) {
        String condition = null;
        line.error = null;
        if (line.operator != null) {
            try {
                condition = isNumberFunction(line) ? makeNumberCondition(line, line.operator) : makeCondition(line, line.operator);
            } catch (ColumnCondition.InvalidInput e) {
                line.error = e.getMessage();
            }
        }
        line.field.setCondition(condition, line.operator != ColumnCondition.Op.IS_NULL);
    }

    /**
     * The condition as the result grid's column filter writes it.
     */
    @NotNull
    private String makeCondition(@NotNull Line line, @NotNull ColumnCondition.Op operator) throws ColumnCondition.InvalidInput {
        DBSEntityAttribute attribute = getAttribute(line);
        SQLDialect dialect = attribute.getDataSource().getSQLDialect();
        DBDAttributeConstraint constraint = new DBDAttributeConstraint(attribute, 0);
        createCondition(attribute).apply(constraint, operator,
            ColumnCondition.Operand.typed(line.value), ColumnCondition.Operand.typed(line.endValue));
        String name = dialect.getTypeCastClause(attribute, line.field.getExpression(), true, true);
        return name + ' ' + dialect.getQueryGenerator().getConstraintCondition(attribute.getDataSource(), constraint, name, true);
    }

    @NotNull
    private static String makeNumberCondition(@NotNull Line line, @NotNull ColumnCondition.Op operator) throws ColumnCondition.InvalidInput {
        String name = line.field.getExpression();
        if (operator == ColumnCondition.Op.BETWEEN) {
            return name + " BETWEEN " + toNumber(line.value) + " AND " + toNumber(line.endValue); //$NON-NLS-1$ //$NON-NLS-2$
        }
        String text = name + ' ' + operator.operator.getExpression();
        return operator.arguments == 0 ? text : text + ' ' + toNumber(line.value);
    }

    @NotNull
    private static String toNumber(@NotNull String text) throws ColumnCondition.InvalidInput {
        if (text.isBlank()) {
            throw new ColumnCondition.InvalidInput(GridFilterMessages.gridfilter_value_required);
        }
        try {
            BigDecimal number = new BigDecimal(text.trim());
            if (Math.abs(number.scale()) <= MAX_SCALE) {
                return number.toPlainString();
            }
        } catch (NumberFormatException e) {
            // Refused below
        }
        throw new ColumnCondition.InvalidInput(NLS.bind(GridFilterMessages.gridfilter_value_invalid, text.trim()));
    }

    /**
     * Whether a line is a function that gives a number whatever the column's type is.
     */
    private boolean isNumberFunction(@NotNull Line line) {
        return switch (line.field.getChosenGroup()) {
            case COUNT, COUNT_DISTINCT, SUM, AVG -> true;
            case null, default -> false;
        };
    }

    @NotNull
    private DBSEntityAttribute getAttribute(@NotNull Line line) {
        return getAttribute(line.entity, line.column.name());
    }

    @NotNull
    private DBSEntityAttribute getAttribute(@NotNull ErdDiagramModel.Entity entity, @NotNull String column) {
        return tables.get(entity).attributes.get(column);
    }

    @NotNull
    private ColumnCondition createCondition(@NotNull DBSEntityAttribute attribute) {
        return new ColumnCondition(attribute.getDataSource(), DBUtils.getDefaultContext(dataSource.getDataSource(), true), attribute,
            DBUtils.findValueHandler(attribute.getDataSource(), attribute));
    }

    //////////////////////////////////////////////////////////
    // Options

    void setDistinct(boolean distinct) {
        builder.setDistinct(distinct);
        update();
    }

    boolean hasLimit() {
        return limitForm != null;
    }

    /**
     * @param rows the most rows, or 0 for all
     */
    void setLimit(long rows) {
        LimitForm form = rows > 0 ? limitForm : null;
        builder.setLimit(form != null ? setLimit(form.beforeColumns, rows) : null, form != null ? setLimit(form.atEnd, rows) : null);
        update();
    }

    @Nullable
    private static String setLimit(@Nullable String text, long rows) {
        return text != null ? text.replace(LIMIT_MARK, String.valueOf(rows)) : null;
    }

    /**
     * Learns the limit's text and place from a small sorted statement: a limit after the columns' sort is at its end, or
     * right after SELECT. Another form (a condition on the row number, which is applied before the sort) is none.
     */
    @Nullable
    private static LimitForm readLimitForm(@NotNull DBPDataSource dataSource) {
        String limited = SQLUtils.removeQueryDelimiter(dataSource.getSQLDialect(),
            ObjectScripts.applyRowLimit(dataSource, LIMIT_PROBE + LIMIT_PROBE_END, Long.parseLong(LIMIT_MARK)).trim());
        if (!limited.contains(LIMIT_MARK)) {
            return null;
        }
        if (limited.startsWith(LIMIT_PROBE + LIMIT_PROBE_END)) {
            return new LimitForm(null, limited.substring(LIMIT_PROBE.length() + LIMIT_PROBE_END.length()).trim());
        }
        return limited.startsWith(LIMIT_PROBE) && limited.endsWith(LIMIT_PROBE_END)
            ? new LimitForm(limited.substring(LIMIT_PROBE.length(), limited.length() - LIMIT_PROBE_END.length()).trim(), null) : null;
    }

    @NotNull
    private String getColumn(@NotNull ErdDiagramModel.Entity entity, @NotNull String name) {
        return tables.get(entity).columns.getOrDefault(name, name);
    }

    //////////////////////////////////////////////////////////
    // Joins

    /**
     * The kind of a line's join as the statement has it, or null for a key that is only offered.
     */
    @Nullable
    SQLJoinKind getJoinKind(@NotNull ErdDiagramModel.Link link) {
        SQLSelectBuilder.Join join = joins.get(link);
        return join == null ? null : result.exchanged().contains(join) ? join.getKind().getMirrored() : join.getKind();
    }

    void setJoined(@NotNull ErdDiagramModel.Link link, boolean joined) {
        if (joined) {
            ErdDiagramModel.Link same = joins.keySet().stream().filter(other -> isBetween(other, link.source(), link.target()))
                .findFirst().orElse(null);
            SQLJoinKind kind = same != null ? getJoinKind(same) : null;
            if (kind == SQLJoinKind.CROSS) {
                // The key's condition takes the place of every row with every row
                unjoin(same);
            }
            join(link);
            if (kind != null && kind != SQLJoinKind.CROSS) {
                update();
                setJoinKind(link, kind);
            }
        } else {
            unjoin(link);
        }
        update();
    }

    /**
     * Sets the kind of a line's join and of the others between the same two boxes: they are one join in the statement.
     *
     * @param kind the kind as the statement has it ({@link #getJoinKind})
     */
    void setJoinKind(@NotNull ErdDiagramModel.Link link, @NotNull SQLJoinKind kind) {
        joins.forEach((other, join) -> {
            if (isBetween(other, link.source(), link.target())) {
                join.setKind(result.exchanged().contains(join) ? kind.getMirrored() : kind);
            }
        });
        update();
    }

    /**
     * The aliases of the tables all rows of which a join keeps: one for LEFT and RIGHT, both for FULL.
     *
     * @param kind the kind as the statement has it ({@link #getJoinKind})
     */
    @NotNull
    List<String> getKeptTables(@NotNull ErdDiagramModel.Link link, @NotNull SQLJoinKind kind) {
        boolean exchanged = result.exchanged().contains(joins.get(link));
        String before = getAlias(exchanged ? link.target() : link.source());
        String after = getAlias(exchanged ? link.source() : link.target());
        return switch (kind) {
            case LEFT -> List.of(before);
            case RIGHT -> List.of(after);
            case FULL -> List.of(before, after);
            default -> List.of();
        };
    }

    /**
     * The rows of outer joins before it that a line's join drops.
     */
    @NotNull
    List<SQLSelectBuilder.LostRows> getLostRows(@NotNull ErdDiagramModel.Link link) {
        SQLSelectBuilder.Join join = joins.get(link);
        return join != null ? result.lostRows().getOrDefault(join, List.of()) : List.of();
    }

    boolean hasJoinKind(@NotNull SQLJoinKind kind) {
        return builder.getSupportedKinds().contains(kind);
    }

    /**
     * The boxes no joins lead to from a box: only with these a cross join makes sense.
     */
    @NotNull
    List<ErdDiagramModel.Entity> getUnjoined(@NotNull ErdDiagramModel.Entity entity) {
        List<ErdDiagramModel.Entity> joined = new ArrayList<>(List.of(entity));
        for (int i = 0; i < joined.size(); i++) {
            for (ErdDiagramModel.Link link : joins.keySet()) {
                ErdDiagramModel.Entity other = link.source() == joined.get(i) ? link.target() : link.target() == joined.get(i) ? link.source() : null;
                if (other != null && !joined.contains(other)) {
                    joined.add(other);
                }
            }
        }
        return diagram.entities.stream().filter(other -> !joined.contains(other)).toList();
    }

    /**
     * Joins every row of one table with every row of the other.
     */
    void joinCross(@NotNull ErdDiagramModel.Entity left, @NotNull ErdDiagramModel.Entity right) {
        ErdDiagramModel.Link link = new ErdDiagramModel.Link(left, right, SQLJoinKind.CROSS.getText(), null, "", List.of(), List.of(), //$NON-NLS-1$
            ErdDiagramModel.End.ZERO_OR_MANY, ErdDiagramModel.End.ZERO_OR_MANY);
        joins.put(link, builder.addJoin(sources.get(left), sources.get(right), List.of(), SQLJoinKind.CROSS));
        updateLinks();
        update();
    }

    /**
     * Whether a server can compare a column at all, as the column filter knows it.
     */
    boolean canCompare(@NotNull ErdDiagramModel.Entity entity, @NotNull ErdDiagramModel.Column column) {
        return createCondition(getAttribute(entity, column.name())).getOperators().contains(ColumnCondition.Op.EQUALS);
    }

    /**
     * Whether two columns hold values of one kind. Those of different kinds are compared after a conversion on some servers and
     * refused by others.
     */
    boolean isSameKind(@NotNull ErdDiagramModel.Entity one, @NotNull String column, @NotNull ErdDiagramModel.Entity other,
                       @NotNull String otherColumn) {
        DBSEntityAttribute first = getAttribute(one, column);
        DBSEntityAttribute second = getAttribute(other, otherColumn);
        return first.getDataKind() == second.getDataKind() && switch (first.getDataKind()) {
            case BOOLEAN, NUMERIC, STRING, BINARY -> true;
            case DATETIME -> isTime(first) == isTime(second) && isInterval(first) == isInterval(second);
            default -> first.getTypeName().equalsIgnoreCase(second.getTypeName());
        };
    }

    private static boolean isTime(@NotNull DBSEntityAttribute attribute) {
        return attribute.getTypeID() == Types.TIME || attribute.getTypeID() == Types.TIME_WITH_TIMEZONE;
    }

    /**
     * Not a point of time, but the model takes it for one.
     */
    private static boolean isInterval(@NotNull DBSEntityAttribute attribute) {
        return attribute.getTypeName().toLowerCase(Locale.ENGLISH).startsWith("interval"); //$NON-NLS-1$
    }

    /**
     * Whether a joined line that the user drew is between columns of different kinds.
     */
    boolean isOfDifferentKinds(@NotNull ErdDiagramModel.Link link) {
        return !link.isForeignKey() && !link.sourceColumns().isEmpty()
            && !isSameKind(link.source(), link.sourceColumns().getFirst(), link.target(), link.targetColumns().getFirst());
    }

    /**
     * Joins two tables by a line the user drew between two columns. It is a foreign key's line when there is one of just
     * these columns, and nothing changes when the tables are joined by them already.
     */
    void draw(@NotNull ErdDiagramModel.Entity source, @NotNull ErdDiagramModel.Column sourceColumn,
              @NotNull ErdDiagramModel.Entity target, @NotNull ErdDiagramModel.Column targetColumn) {
        List<ErdDiagramModel.Link> same = diagram.links.stream()
            .filter(link -> hasPair(link, source, sourceColumn, target, targetColumn) || hasPair(link, target, targetColumn, source, sourceColumn))
            .toList();
        if (same.stream().anyMatch(joins::containsKey)) {
            return;
        }
        setJoined(same.stream().filter(link -> link.sourceColumns().size() == 1).findFirst().orElseGet(() ->
            new ErdDiagramModel.Link(source, target, "", null, "", List.of(sourceColumn.name()), List.of(targetColumn.name()), //$NON-NLS-1$ //$NON-NLS-2$
                ErdDiagramModel.End.ZERO_OR_MANY, ErdDiagramModel.End.ZERO_OR_MANY)), true);
        updateLinks();
    }

    private static boolean hasPair(@NotNull ErdDiagramModel.Link link, @NotNull ErdDiagramModel.Entity source,
                                   @NotNull ErdDiagramModel.Column sourceColumn, @NotNull ErdDiagramModel.Entity target,
                                   @NotNull ErdDiagramModel.Column targetColumn) {
        return link.source() == source && link.target() == target && IntStream.range(0, link.sourceColumns().size())
            .anyMatch(i -> link.sourceColumns().get(i).equals(sourceColumn.name()) && link.targetColumns().get(i).equals(targetColumn.name()));
    }

    private void unjoin(@NotNull ErdDiagramModel.Link link) {
        builder.removeJoin(joins.remove(link));
        updateLinks();
    }

    private void join(@NotNull ErdDiagramModel.Link link) {
        List<SQLSelectBuilder.Pair> pairs = new ArrayList<>();
        for (int i = 0; i < link.sourceColumns().size(); i++) {
            pairs.add(new SQLSelectBuilder.Pair(
                getColumn(link.source(), link.sourceColumns().get(i)), getColumn(link.target(), link.targetColumns().get(i))));
        }
        joins.put(link, builder.addJoin(sources.get(link.source()), sources.get(link.target()), pairs, SQLJoinKind.INNER));
    }

    private static boolean isBetween(@NotNull ErdDiagramModel.Link link, @NotNull ErdDiagramModel.Entity one, @NotNull ErdDiagramModel.Entity other) {
        return link.source() == one && link.target() == other || link.source() == other && link.target() == one;
    }

    /**
     * The lines between the boxes there are now: each foreign key between each two boxes of its tables, the lines the user drew
     * and the cross joins.
     */
    private void updateLinks() {
        List<ErdDiagramModel.Link> links = new ArrayList<>();
        for (ErdDiagramModel.Link key : keys) {
            List<ErdDiagramModel.Entity> targets = getBoxes(key.target());
            for (ErdDiagramModel.Entity source : getBoxes(key.source())) {
                for (ErdDiagramModel.Entity target : targets) {
                    if (source != target) {
                        links.add(new ErdDiagramModel.Link(source, target, key.name(), key.qualifiedName(), key.typeId(),
                            key.sourceColumns(), key.targetColumns(), key.sourceEnd(), key.targetEnd()));
                    }
                }
            }
        }
        joins.keySet().stream().filter(link -> !link.isForeignKey()).forEach(links::add);
        diagram = new ErdDiagramModel(diagram.root, diagram.entities, links, List.of(), null);
    }

    @NotNull
    private List<ErdDiagramModel.Entity> getBoxes(@NotNull ErdDiagramModel.Entity read) {
        return diagram.entities.stream().filter(box -> tables.get(box).entity == read).toList();
    }

    private void update() {
        // A value typed without a connection becomes a condition once there is one
        lines.stream().filter(line -> line.error != null).forEach(this::updateCondition);
        result = builder.build();
    }
}
