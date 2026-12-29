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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLJoinKind;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.builder.SQLSelectBuilder;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The tables of a query designer: the boxes and lines of the diagram and the SELECT they make.
 *
 * 설계:
 * <ul>
 *     <li>테이블의 열과 외래 키는 열 때 한 번 읽고({@link #load}, 작업 스레드), 그때 SQL에 쓸 이름까지 만들어 둔다. 그 뒤에는 메타데이터를 읽지
 *     않으므로 상자를 옮기거나 열을 골라도 서버에 가는 것이 없고, 연결이 닫혀도 화면이 그대로다.</li>
 *     <li>선은 두 상자 사이에 쓸 수 있는 외래 키다. 두 테이블 사이에 외래 키가 하나뿐이면 처음부터 잇고, 여럿이면 어느 것인지 짐작하지 않고
 *     점선으로 둔다. 같은 테이블을 한 번 더 넣으면 새 상자는 언제나 점선이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md)
 */
final class QueryDesignerModel {

    private static final Log log = Log.getLog(QueryDesignerModel.class);

    /**
     * More boxes can't be overlooked, and a join of many tables keeps the server's planner busy for long.
     */
    static final int MAX_TABLES = 30;

    /**
     * What a table is in SQL, read once.
     *
     * @param columns the names in SQL by the names shown
     */
    private record Table(@NotNull ErdDiagramModel.Entity entity, @NotNull String name, @NotNull Map<String, String> columns) {
    }

    private final DBPDataSourceContainer dataSource;
    private final SQLSelectBuilder builder;
    /**
     * The foreign keys between the tables as read (their boxes are not shown).
     */
    private final List<ErdDiagramModel.Link> keys;
    private final Map<ErdDiagramModel.Entity, Table> tables = new IdentityHashMap<>();
    private final Map<ErdDiagramModel.Entity, SQLSelectBuilder.Source> sources = new IdentityHashMap<>();
    /**
     * The joined lines; a line of the diagram that is not here is only offered.
     */
    private final Map<ErdDiagramModel.Link, SQLSelectBuilder.Join> joins = new HashMap<>();
    private ErdDiagramModel diagram;
    private SQLSelectBuilder.Result result;

    private QueryDesignerModel(@NotNull DBPDataSource dataSource, @NotNull DBSObject root, @NotNull List<Table> tables,
                               @NotNull List<ErdDiagramModel.Link> keys) {
        this.dataSource = dataSource.getContainer();
        this.builder = new SQLSelectBuilder(dataSource.getSQLDialect().getJoinKinds());
        this.keys = keys;
        this.diagram = new ErdDiagramModel(root, new ArrayList<>(), List.of(), List.of(), null);
        for (Table table : tables) {
            addBox(table);
        }
        updateLinks();
        for (ErdDiagramModel.Link link : diagram.links) {
            if (diagram.links.stream().filter(other -> isBetween(other, link.source(), link.target())).count() == 1) {
                join(link);
            }
        }
        update();
    }

    /**
     * Whether a query can be made of the selected objects: tables or views of one connection, and of one database unless a
     * statement can name another one (PostgreSQL can't). EDT: reads no metadata.
     */
    static boolean canDesign(@NotNull List<DBSObject> objects) {
        if (objects.isEmpty() || !objects.stream().allMatch(ObjectScripts::canSelect)) {
            return false;
        }
        DBPDataSource dataSource = objects.getFirst().getDataSource();
        if (dataSource == null || objects.stream().anyMatch(object -> object.getDataSource() != dataSource)) {
            return false;
        }
        DBSCatalog catalog = DBUtils.getParentOfType(DBSCatalog.class, objects.getFirst());
        return (dataSource.getSQLDialect().getCatalogUsage() & SQLDialect.USAGE_DML) != 0
            || objects.stream().allMatch(object -> DBUtils.getParentOfType(DBSCatalog.class, object) == catalog);
    }

    /**
     * Reads the tables' columns and foreign keys: call in a job.
     */
    @NotNull
    static QueryDesignerModel load(@NotNull DBRProgressMonitor monitor, @NotNull List<DBSEntity> objects) throws DBException {
        ErdDiagramModel read = ErdDiagramModel.loadTables(monitor, objects);
        for (String error : read.errors) {
            log.warn("Query designer: " + error);
        }
        List<Table> tables = new ArrayList<>();
        for (ErdDiagramModel.Entity entity : read.entities) {
            Map<String, String> columns = new HashMap<>();
            for (DBSEntityAttribute attribute : CommonUtils.safeCollection(entity.object.getAttributes(monitor))) {
                columns.put(attribute.getName(), DBUtils.getQuotedIdentifier(attribute));
            }
            tables.add(new Table(entity, DBUtils.getObjectFullName(entity.object, DBPEvaluationContext.DML), columns));
        }
        // The FROM clause has the order of the selection, not of the names
        tables.sort(Comparator.comparingInt(table -> objects.indexOf(table.entity.object)));
        List<ErdDiagramModel.Link> keys = read.links.stream()
            // A key whose referenced columns could not be read joins nothing
            .filter(link -> !link.sourceColumns().isEmpty() && link.sourceColumns().size() == link.targetColumns().size())
            .toList();
        return new QueryDesignerModel(objects.getFirst().getDataSource(), objects.getFirst(), tables, keys);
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
        return builder.hasColumn(sources.get(entity), getColumn(entity, column.name()));
    }

    /**
     * @param column the column, or null for all columns of the table: all are selected unless they are already
     */
    void toggle(@NotNull ErdDiagramModel.Entity entity, @Nullable ErdDiagramModel.Column column) {
        List<ErdDiagramModel.Column> columns = column != null ? List.of(column) : entity.columns;
        boolean select = !columns.stream().allMatch(item -> isSelected(entity, item));
        for (ErdDiagramModel.Column item : columns) {
            if (!select || !isSelected(entity, item)) {
                builder.setColumn(sources.get(entity), getColumn(entity, item.name()), select);
            }
        }
        update();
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
     * The lines between the boxes there are now: each foreign key between each two boxes of its tables, and the cross joins.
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
        joins.keySet().stream().filter(link -> link.sourceColumns().isEmpty()).forEach(links::add);
        diagram = new ErdDiagramModel(diagram.root, diagram.entities, links, List.of(), null);
    }

    @NotNull
    private List<ErdDiagramModel.Entity> getBoxes(@NotNull ErdDiagramModel.Entity read) {
        return diagram.entities.stream().filter(box -> tables.get(box).entity == read).toList();
    }

    private void update() {
        result = builder.build();
    }
}
