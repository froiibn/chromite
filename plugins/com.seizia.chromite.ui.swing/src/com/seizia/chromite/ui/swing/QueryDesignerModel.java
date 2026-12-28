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
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLJoinKind;
import com.seizia.chromite.model.sql.SQLSearchUtils;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.builder.SQLSelectBuilder;
import com.seizia.chromite.model.sql.exec.SQLSelectText;
import com.seizia.chromite.model.sql.parser.SQLIdentifierDetector;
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
import java.util.Comparator;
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
 *     <li>쿼리 창의 문장은 조각으로 읽어({@link SQLSelectText}) 상자, 선, 줄로 옮긴 뒤 다시 쓴 글이 원래 글과 같을 때만 연다({@link #open}). 줄 하나에
 *     담을 수 없는 식이나 조건은 통째로 한 줄이다. 합칠 때 절 안의 순서가 바뀌는 줄은 합치지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md)
 * - 2026-12-29 별칭, 조건, 정렬, 그룹, DISTINCT, 행 수 제한 (docs/chromite/query-designer.md "열 표")
 * - 2026-12-29 열린 디자이너에 테이블 넣기({@link #add}), 그은 선({@link #draw}) (docs/chromite/query-designer.md)
 * - 2026-12-29 쿼리 창의 문장 열기({@link #open}) (docs/chromite/query-designer.md "쿼리 창의 문장")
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
     * The operators of a statement's text. Others stay in a line of their own.
     */
    private static final Map<String, ColumnCondition.Op> OPERATORS = Map.ofEntries(
        Map.entry("=", ColumnCondition.Op.EQUALS), //$NON-NLS-1$
        Map.entry("<>", ColumnCondition.Op.NOT_EQUALS), //$NON-NLS-1$
        Map.entry("!=", ColumnCondition.Op.NOT_EQUALS), //$NON-NLS-1$
        Map.entry(">", ColumnCondition.Op.GREATER), //$NON-NLS-1$
        Map.entry(">=", ColumnCondition.Op.GREATER_EQUALS), //$NON-NLS-1$
        Map.entry("<", ColumnCondition.Op.LESS), //$NON-NLS-1$
        Map.entry("<=", ColumnCondition.Op.LESS_EQUALS), //$NON-NLS-1$
        Map.entry("LIKE", ColumnCondition.Op.LIKE), //$NON-NLS-1$
        Map.entry("BETWEEN", ColumnCondition.Op.BETWEEN), //$NON-NLS-1$
        Map.entry("IS NULL", ColumnCondition.Op.IS_NULL), //$NON-NLS-1$
        Map.entry("IS NOT NULL", ColumnCondition.Op.IS_NOT_NULL)); //$NON-NLS-1$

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
     * A line of the column grid: what the statement does with a column, or an expression or a condition of a statement
     * that was opened, word for word.
     */
    static final class Line {
        @Nullable
        private final ErdDiagramModel.Entity entity;
        @Nullable
        private final ErdDiagramModel.Column column;
        private final SQLSelectBuilder.Field field;
        /**
         * The expression's columns without a table, with the box each is of.
         */
        private final Map<String, ErdDiagramModel.Entity> plainColumns = new HashMap<>();
        /**
         * The boxes an expression has columns of.
         */
        private final Set<ErdDiagramModel.Entity> used = new HashSet<>();
        private String label = ""; //$NON-NLS-1$
        @Nullable
        private ColumnCondition.Op operator;
        private String value = ""; //$NON-NLS-1$
        private String endValue = ""; //$NON-NLS-1$
        @Nullable
        private String error;

        private Line(@Nullable ErdDiagramModel.Entity entity, @Nullable ErdDiagramModel.Column column, @NotNull SQLSelectBuilder.Field field) {
            this.entity = entity;
            this.column = column;
            this.field = field;
        }

        boolean isExpression() {
            return entity == null;
        }

        /**
         * Whether the line is a condition word for word: it can only be removed.
         */
        boolean isCondition() {
            return entity == null && field.getCondition() != null;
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
    /**
     * The server's own form, or the one of the opened statement.
     */
    @Nullable
    private LimitForm limitForm;
    private long limit;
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
        if (!read.tables.isEmpty()) {
            add(read);
        }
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

    //////////////////////////////////////////////////////////
    // The statement of a query window

    /**
     * Reads the tables of a statement: call in a job. Nothing is left out: the statement the model makes is the same text,
     * or it is not opened.
     *
     * @param context the session of the window: names without a schema are of its default one
     * @throws SQLSelectText.RefusedException with the first part that can't be shown
     */
    @NotNull
    static QueryDesignerModel open(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull SQLSelectText select)
        throws DBException, SQLSelectText.RefusedException {
        DBPDataSource dataSource = context.getDataSource();
        if (select.getTables().size() > MAX_TABLES) {
            throw new DBException(NLS.bind(QueryDesignerMessages.qd_too_many_tables, MAX_TABLES));
        }
        List<DBSEntity> objects = new ArrayList<>();
        for (SQLSelectText.Table table : select.getTables()) {
            DBSObject object = SQLSearchUtils.findObjectByFQN(monitor, DBUtils.getAdapter(DBSObjectContainer.class, dataSource), context,
                table.nameParts(), false, new SQLIdentifierDetector(dataSource.getSQLDialect()));
            if (object == null || !canDesign(List.of(object))) {
                throw new SQLSelectText.RefusedException(table.name());
            }
            objects.add((DBSEntity) object);
        }
        Read read = read(monitor, List.of(), objects);
        List<Table> tables = new ArrayList<>();
        for (int i = 0; i < objects.size(); i++) {
            DBSEntity object = objects.get(i);
            Table table = read.tables.stream().filter(item -> item.entity.object == object).findFirst().orElse(null);
            if (table == null) {
                throw new SQLSelectText.RefusedException(select.getTables().get(i).name());
            }
            tables.add(table);
        }
        QueryDesignerModel model = new QueryDesignerModel(objects.getFirst(), new Read(List.of(), List.of()));
        model.keys.addAll(read.keys);
        model.show(select, tables);
        select.requireSame(dataSource, model.result.text());
        return model;
    }

    private void show(@NotNull SQLSelectText select, @NotNull List<Table> read) throws SQLSelectText.RefusedException {
        List<ErdDiagramModel.Entity> boxes = new ArrayList<>();
        for (int i = 0; i < read.size(); i++) {
            SQLSelectText.Table table = select.getTables().get(i);
            String alias = table.alias() != null ? table.alias() : table.nameParts().getLast();
            if (builder.getSources().stream().anyMatch(source -> isSameName(source.getAlias(), alias))) {
                throw new SQLSelectText.RefusedException(table.name() + table.aliasClause());
            }
            boxes.add(addBox(read.get(i), builder.addSource(table.name(), alias, table.aliasClause())));
        }
        updateLinks();
        for (int i = 1; i < boxes.size(); i++) {
            showJoin(select.getTables().get(i), boxes.get(i), boxes.subList(0, i));
        }
        updateLinks();

        boolean grouped = !select.getGroups().isEmpty() || !select.getGroupConditions().isEmpty()
            || select.getItems().stream().anyMatch(item -> item.expression().aggregate())
            || select.getOrders().stream().anyMatch(order -> order.expression().aggregate());
        List<String> groups = select.getGroups().stream().map(SQLSelectText.Expression::text).toList();
        Map<String, Line> labels = new LinkedHashMap<>();
        for (SQLSelectText.Item item : select.getItems()) {
            if (item.isColumnRequired() && findColumn(item.expression().column()) == null) {
                throw new SQLSelectText.RefusedException(item.expression().text() + item.labelClause());
            }
            Line line = addLine(item.expression(), !grouped || groups.contains(item.expression().text()));
            line.field.setSelected(true);
            line.field.setLabelClause(item.labelClause());
            if (item.label() != null) {
                line.label = unquote(item.label());
                labels.putIfAbsent(line.label, line);
            }
        }
        for (SQLSelectText.Expression group : select.getGroups()) {
            List<Line> same = lines.stream().filter(line -> line.field.getExpression().equals(group.text())).toList();
            for (Line line : same.isEmpty() ? List.of(addLine(group, true)) : same) {
                line.field.setGroup(SQLSelectBuilder.Group.GROUP_BY);
            }
        }
        builder.setGroupOrder(groups);
        showConditions(select.getConditions(), false);
        showConditions(select.getGroupConditions(), true);
        for (SQLSelectText.Order order : select.getOrders()) {
            String text = order.expression().text();
            Line line = lines.stream()
                .filter(item -> !item.isCondition() && item.getSort() == null && item.field.getExpression().equals(text))
                .findFirst().orElse(null);
            if (line == null) {
                // A label goes before a column of the same name, and goes with the tables of its output column
                Line labeled = labels.entrySet().stream().filter(label -> isSameName(label.getKey(), text))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
                if (labeled != null) {
                    line = addExpression(order.expression(), false);
                    line.used.addAll(labeled.isExpression() ? labeled.used : Set.of(labeled.entity));
                } else {
                    line = addLine(order.expression(), !grouped || groups.contains(text));
                }
            }
            builder.setSort(line.field, order.isDescending() ? SQLSelectBuilder.Sort.DESCENDING : SQLSelectBuilder.Sort.ASCENDING);
            line.field.setSortClause(order.direction().isEmpty() ? "" : ' ' + order.direction()); //$NON-NLS-1$
        }
        builder.setDistinct(select.isDistinct());
        SQLSelectText.Limit rows = select.getLimit();
        if (rows != null) {
            String form = rows.before() + LIMIT_MARK + rows.after();
            limitForm = rows.beforeColumns() ? new LimitForm(form, null) : new LimitForm(null, form);
            setLimit(rows.rows());
        }
        update();
    }

    /**
     * Joins a table with the ones before it. The equal columns of a foreign key are its line, each other pair is a line of
     * its own.
     */
    private void showJoin(@NotNull SQLSelectText.Table table, @NotNull ErdDiagramModel.Entity box, @NotNull List<ErdDiagramModel.Entity> before)
        throws SQLSelectText.RefusedException {
        if (table.kind() == SQLJoinKind.CROSS) {
            joinCross(before.getLast(), box);
            return;
        }
        // The lines from the table's columns to the others
        List<ErdDiagramModel.Link> pairs = new ArrayList<>();
        for (SQLSelectText.Equality equality : table.condition()) {
            ErdDiagramModel.Entity left = findBox(equality.left().qualifiers());
            ErdDiagramModel.Entity right = findBox(equality.right().qualifiers());
            ErdDiagramModel.Column leftColumn = left != null ? findColumn(left, equality.left().name()) : null;
            ErdDiagramModel.Column rightColumn = right != null ? findColumn(right, equality.right().name()) : null;
            if (leftColumn == null || rightColumn == null || !(left == box && before.contains(right) || right == box && before.contains(left))) {
                throw new SQLSelectText.RefusedException(equality.text());
            }
            pairs.add(createLink(left, leftColumn, right, rightColumn));
        }
        for (int i = 0; i < pairs.size(); ) {
            List<ErdDiagramModel.Link> rest = pairs.subList(i, pairs.size());
            ErdDiagramModel.Link link = diagram.links.stream()
                .filter(key -> key.isForeignKey() && !joins.containsKey(key) && key.sourceColumns().size() <= rest.size()
                    && hasPairs(key, rest.subList(0, key.sourceColumns().size())))
                .max(Comparator.comparingInt(key -> key.sourceColumns().size())).orElse(rest.getFirst());
            List<SQLSelectBuilder.Pair> written = new ArrayList<>();
            for (ErdDiagramModel.Link pair : rest.subList(0, link.sourceColumns().size())) {
                boolean same = pair.source() == link.source();
                String source = (same ? pair.sourceColumns() : pair.targetColumns()).getFirst();
                String target = (same ? pair.targetColumns() : pair.sourceColumns()).getFirst();
                written.add(new SQLSelectBuilder.Pair(getColumn(link.source(), source), getColumn(link.target(), target),
                    table.condition().get(i++).text()));
            }
            SQLSelectBuilder.Join join = builder.addJoin(sources.get(link.source()), sources.get(link.target()), written,
                link.source() == box ? table.kind().getMirrored() : table.kind());
            join.setText(table.kind(), table.joinText());
            joins.put(link, join);
        }
    }

    /**
     * Whether pairs of columns are all the pairs of a key, in any order.
     */
    private static boolean hasPairs(@NotNull ErdDiagramModel.Link key, @NotNull List<ErdDiagramModel.Link> pairs) {
        return IntStream.range(0, key.sourceColumns().size()).allMatch(i -> pairs.stream().anyMatch(pair ->
            pair.source() == key.source() && pair.target() == key.target()
                && pair.sourceColumns().getFirst().equals(key.sourceColumns().get(i))
                && pair.targetColumns().getFirst().equals(key.targetColumns().get(i))
            || pair.source() == key.target() && pair.target() == key.source()
                && pair.sourceColumns().getFirst().equals(key.targetColumns().get(i))
                && pair.targetColumns().getFirst().equals(key.sourceColumns().get(i))));
    }

    /**
     * Adds the conditions of a clause, in its order: a line can take one only when no earlier line has a later one.
     */
    private void showConditions(@NotNull List<SQLSelectText.Condition> conditions, boolean ofGroups) {
        int next = 0;
        for (SQLSelectText.Condition condition : conditions) {
            Line line = showComparison(condition, ofGroups, next);
            if (line == null) {
                line = new Line(null, null, builder.addCondition(condition.expression().text(), ofGroups, condition.loose()));
                findUsed(line, condition.expression());
                lines.add(line);
            }
            next = lines.indexOf(line) + 1;
        }
    }

    /**
     * Shows a condition in the operator and value cells, if the statement gets the same text from them.
     *
     * @param from the first line that can take it
     */
    @Nullable
    private Line showComparison(@NotNull SQLSelectText.Condition condition, boolean ofGroups, int from) {
        SQLSelectText.Comparison comparison = condition.comparison();
        ColumnCondition.Op operator = comparison != null ? OPERATORS.get(comparison.operator()) : null;
        if (operator == null || operator.arguments != comparison.values().size() || ofGroups != (comparison.left().function() != null)
            || findColumn(comparison.left().column()) == null) {
            return null;
        }
        Line line = lines.stream().skip(from)
            .filter(item -> !item.isExpression() && item.operator == null && item.field.getExpression().equals(comparison.left().text()))
            .findFirst().orElse(null);
        boolean added = line == null;
        if (added) {
            line = addLine(comparison.left(), true);
        }
        if (getOperators(line).contains(operator)) {
            line.operator = operator;
            line.value = !comparison.values().isEmpty() ? comparison.values().getFirst() : ""; //$NON-NLS-1$
            line.endValue = comparison.values().size() > 1 ? comparison.values().getLast() : ""; //$NON-NLS-1$
            updateCondition(line);
            if (line.error == null && SQLSelectText.isSame(diagram.root.getDataSource(), condition.expression().text(), line.field.getCondition())) {
                return line;
            }
            line.operator = null;
            line.value = ""; //$NON-NLS-1$
            line.endValue = ""; //$NON-NLS-1$
            updateCondition(line);
        }
        if (added) {
            lines.remove(line);
            builder.removeField(line.field);
        }
        return null;
    }

    /**
     * Adds a line for a column or a function of one, or else for the expression word for word.
     *
     * @param groupable whether it is a GROUP BY expression when the statement is grouped
     */
    @NotNull
    private Line addLine(@NotNull SQLSelectText.Expression expression, boolean groupable) {
        Map.Entry<ErdDiagramModel.Entity, ErdDiagramModel.Column> column =
            expression.column() != null && (groupable || expression.function() != null) ? findColumn(expression.column()) : null;
        if (column == null) {
            Line line = addExpression(expression, groupable);
            findUsed(line, expression);
            return line;
        }
        Line line = addLine(column.getKey(), column.getValue(), null);
        line.field.setName(expression.column().text());
        line.field.setGroup(expression.function());
        if (expression.column().qualifiers().isEmpty()) {
            line.plainColumns.put(column.getValue().name(), column.getKey());
        }
        return line;
    }

    @NotNull
    private Line addExpression(@NotNull SQLSelectText.Expression expression, boolean groupable) {
        Line line = new Line(null, null, builder.addExpression(expression.text(), expression.aggregate(), groupable));
        lines.add(line);
        return line;
    }

    private void findUsed(@NotNull Line line, @NotNull SQLSelectText.Expression expression) {
        for (SQLSelectText.Reference reference : expression.references()) {
            Map.Entry<ErdDiagramModel.Entity, ErdDiagramModel.Column> column = findColumn(reference);
            if (column != null && reference.qualifiers().isEmpty()) {
                line.plainColumns.put(column.getValue().name(), column.getKey());
            }
            ErdDiagramModel.Entity box = column != null ? column.getKey() : findBox(reference.qualifiers());
            if (box != null) {
                line.used.add(box);
            }
        }
    }

    /**
     * The column a name is, or null when it is none or several tables have it.
     */
    @Nullable
    private Map.Entry<ErdDiagramModel.Entity, ErdDiagramModel.Column> findColumn(@NotNull SQLSelectText.Reference reference) {
        if (!reference.qualifiers().isEmpty()) {
            ErdDiagramModel.Entity box = findBox(reference.qualifiers());
            ErdDiagramModel.Column column = box != null ? findColumn(box, reference.name()) : null;
            return column != null ? Map.entry(box, column) : null;
        }
        List<ErdDiagramModel.Entity> boxes = diagram.entities.stream().filter(box -> findColumn(box, reference.name()) != null).toList();
        return boxes.size() == 1 ? Map.entry(boxes.getFirst(), findColumn(boxes.getFirst(), reference.name())) : null;
    }

    /**
     * The column as the database spells the name, else the only one that differs in case.
     */
    @Nullable
    private ErdDiagramModel.Column findColumn(@NotNull ErdDiagramModel.Entity box, @NotNull String name) {
        String stored = DBObjectNameCaseTransformer.transformName(diagram.root.getDataSource(), name);
        String unquoted = unquote(name);
        List<ErdDiagramModel.Column> same = box.columns.stream().filter(column -> column.name().equalsIgnoreCase(unquoted)).toList();
        return same.stream().filter(column -> column.name().equals(stored)).findFirst().orElse(same.size() == 1 ? same.getFirst() : null);
    }

    /**
     * The box of a column's qualifiers: an alias, or the last parts of the name of a table without one.
     */
    @Nullable
    private ErdDiagramModel.Entity findBox(@NotNull List<String> qualifiers) {
        if (qualifiers.isEmpty()) {
            return null;
        }
        for (ErdDiagramModel.Entity box : diagram.entities) {
            // No two boxes have the same last part (show): what is before it only the server checks
            if (isSameName(getAlias(box), qualifiers.getLast())) {
                return box;
            }
        }
        return null;
    }

    private boolean isSameName(@NotNull String one, @NotNull String other) {
        return unquote(one).equalsIgnoreCase(unquote(other));
    }

    @NotNull
    private String unquote(@NotNull String name) {
        return DBUtils.getUnQuotedIdentifier(diagram.root.getDataSource(), name);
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
        qualifyColumns();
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
        qualifyColumns();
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
        lines.stream().filter(line -> line.used.contains(entity)).forEach(line -> builder.removeField(line.field));
        lines.removeIf(line -> line.entity == entity || line.used.contains(entity));
        diagram.entities.remove(entity);
        updateLinks();
        update();
    }

    @NotNull
    private ErdDiagramModel.Entity addBox(@NotNull Table table) {
        ErdDiagramModel.Entity read = table.entity;
        String alias = SQLUtils.generateEntityAlias(read.object,
            name -> builder.getSources().stream().anyMatch(source -> source.getAlias().equalsIgnoreCase(name)));
        return addBox(table, builder.addSource(table.name, alias));
    }

    @NotNull
    private ErdDiagramModel.Entity addBox(@NotNull Table table, @NotNull SQLSelectBuilder.Source source) {
        ErdDiagramModel.Entity read = table.entity;
        ErdDiagramModel.Entity box = new ErdDiagramModel.Entity(read.object, read.title + "  " + source.getAlias(), read.fullName, read.view, //$NON-NLS-1$
            false, read.columns, read.dataSourceId, read.path, read.qualifiedName);
        diagram.entities.add(box);
        tables.put(box, table);
        sources.put(box, source);
        return box;
    }

    /**
     * Another table may have a column of the same name: the columns written without a table get its alias. In an expression
     * they stay, and the line has an error if the name is of several tables now ({@link #update}).
     */
    private void qualifyColumns() {
        for (Line line : lines) {
            if (!line.isExpression() && !line.plainColumns.isEmpty()) {
                line.plainColumns.clear();
                line.field.setName(null);
                updateCondition(line);
            }
        }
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
        return line.isExpression() ? line.field.getExpression() : getAlias(line.entity) + '.' + line.column.name();
    }

    /**
     * The clause of a condition line.
     */
    @NotNull
    String getClause(@NotNull Line line) {
        return line.field.isFunction() ? "HAVING" : "WHERE"; //$NON-NLS-1$ //$NON-NLS-2$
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
        if (line.isExpression()) {
            line.error = line.plainColumns.entrySet().stream()
                .filter(column -> diagram.entities.stream().anyMatch(box -> box != column.getValue()
                    && box.columns.stream().anyMatch(other -> other.name().equalsIgnoreCase(column.getKey()))))
                .map(column -> NLS.bind(QueryDesignerMessages.qd_column_of_several_tables, column.getKey())).findFirst().orElse(null);
            return;
        }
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

    boolean isDistinct() {
        return builder.isDistinct();
    }

    void setDistinct(boolean distinct) {
        builder.setDistinct(distinct);
        update();
    }

    boolean hasLimit() {
        return limitForm != null;
    }

    /**
     * The most rows, or 0 for all.
     */
    long getLimit() {
        return limit;
    }

    /**
     * @param rows the most rows, or 0 for all
     */
    void setLimit(long rows) {
        limit = rows;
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
        setJoined(same.stream().filter(link -> link.sourceColumns().size() == 1).findFirst()
            .orElseGet(() -> createLink(source, sourceColumn, target, targetColumn)), true);
        updateLinks();
    }

    /**
     * A line between two columns that is no foreign key's.
     */
    @NotNull
    private static ErdDiagramModel.Link createLink(@NotNull ErdDiagramModel.Entity source, @NotNull ErdDiagramModel.Column sourceColumn,
                                                   @NotNull ErdDiagramModel.Entity target, @NotNull ErdDiagramModel.Column targetColumn) {
        return new ErdDiagramModel.Link(source, target, "", null, "", List.of(sourceColumn.name()), List.of(targetColumn.name()), //$NON-NLS-1$ //$NON-NLS-2$
            ErdDiagramModel.End.ZERO_OR_MANY, ErdDiagramModel.End.ZERO_OR_MANY);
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
        // A value typed without a connection becomes a condition once there is one. An expression's columns depend on the tables
        lines.stream().filter(line -> line.error != null || line.isExpression()).forEach(this::updateCondition);
        result = builder.build();
    }
}
