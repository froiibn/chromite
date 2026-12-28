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
package com.seizia.chromite.tools.compare.schema;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPObjectWithLongId;
import com.seizia.chromite.model.DBPOverloadedObject;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.navigator.meta.DBXTreeFolder;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One side of a schema comparison: the container as its connection has it now, its objects, and what the settings of the
 * connection hide of it.
 * <p>
 * 설계: 원본에서 읽지 못한 객체는 "대상에만 있음"이 되고 스크립트가 대상의 것을 지운다. 그래서 읽지 못한 것과 없는 것을 가른다.
 * <ul>
 *     <li>고른 컨테이너는 모델 객체라서 연결을 새로 고치거나 다시 연결하면 낡는다. 비교를 시작할 때 이름으로 다시 찾고({@link #open}), 없으면 오류다.</li>
 *     <li>드라이버의 새로 고침은 스키마가 서버에서 지워졌는지 알려 주지 않을 수 있다. SQL Server는 스키마의 번호를 서버에 묻고
 *     ({@link #isReplaced}), 다른 DB는 원본에서 아무것도 읽히지 않을 때 서버의 목록에서 확인한다({@link #checkExists}).</li>
 *     <li>고른 컨테이너만 새로 고친다. 데이터베이스까지 새로 고치면 다른 스키마의 테이블 객체도 바뀌어, 저장하지 않은 변경이 있는 테이블 디자이너가
 *     테이블을 다시 열라고 한다. 목록에서 찾지 못할 때만 위의 목록을 다시 읽는다({@link #find}).</li>
 *     <li>탐색기 필터가 한쪽에서 가린 이름은 양쪽에서 비교하지 않는다({@link #hides}). 가려진 객체도 읽을 수 있으면 읽어 짝을 짓는다: 외래 키가 그
 *     테이블을 가리킬 수 있다.</li>
 * </ul>
 * 변경 이력:
 * - 2026-12-28 새로 만듦 (작업 1073, docs/chromite/schema-compare.md "읽지 못한 것과 없는 것")
 */
final class SchemaCompareSide {

    private static final Log log = Log.getLog(SchemaCompareSide.class);

    private final DBSObjectContainer container;
    private final DBNDatabaseNode node;
    // Not in the tree
    private final boolean detached;
    private final Map<SchemaCompareItem.Kind, List<DBSObject>> objects = new EnumMap<>(SchemaCompareItem.Kind.class);
    private final Set<DBSObject> hiddenObjects = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<SchemaCompareItem.Kind, List<DBSObjectFilter>> filters = new EnumMap<>(SchemaCompareItem.Kind.class);

    private SchemaCompareSide(@NotNull DBSObjectContainer container, @NotNull DBNDatabaseNode node, boolean detached) {
        this.container = container;
        this.node = node;
        this.detached = detached;
        for (SchemaCompareItem.Kind kind : SchemaCompareItem.Kind.values()) {
            objects.put(kind, new ArrayList<>());
            filters.put(kind, new ArrayList<>());
        }
    }

    /**
     * Finds both containers by their names in their connections, which are opened if needed, after reading them again from
     * the server. Refreshing one side can replace the other's objects, so both are found after the last refresh.
     * <p>
     * Only the container itself is refreshed, not its database: that would replace the tables of the other schemas too, and
     * a table designer with unsaved changes asks to open a replaced table again.
     */
    @NotNull
    static List<SchemaCompareSide> open(@NotNull DBRProgressMonitor monitor, @NotNull List<DBSObjectContainer> containers) throws DBException {
        Set<DBSObjectContainer> refreshed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (DBSObjectContainer container : containers) {
            DBPDataSourceContainer connection = getConnection(container);
            if (!connection.isConnected() && !DBUtils.initDataSource(monitor, connection, null)) {
                throw new DBException(NLS.bind(SchemaCompareMessages.error_not_connected, connection.getName()));
            }
        }
        for (DBSObjectContainer container : containers) {
            DBSObjectContainer found = find(monitor, container);
            if (refreshed.add(found)) {
                DBNDatabaseNode node = getNode(monitor, found);
                if (node == null && !getConnection(found).getNavigatorSettings().isMergeEntities()) {
                    // The tree is older than the model's list: it gets the container with the node above
                    node = getNode(monitor, found.getParentObject());
                }
                if (node != null) {
                    refresh(monitor, node);
                } else if (found instanceof DBPRefreshableObject refreshable) {
                    refreshable.refreshObject(monitor);
                }
            }
        }
        List<SchemaCompareSide> sides = new ArrayList<>();
        try {
            for (DBSObjectContainer container : containers) {
                sides.add(createSide(monitor, find(monitor, container)));
            }
        } catch (DBException e) {
            sides.forEach(SchemaCompareSide::close);
            throw e;
        }
        return sides;
    }

    private static void refresh(@NotNull DBRProgressMonitor monitor, @NotNull DBNDatabaseNode node) throws DBException {
        if (node.isLocked()) {
            throw new DBException(NLS.bind(SchemaCompareMessages.error_being_refreshed, node.getNodeDisplayName()));
        }
        node.refreshNode(monitor, SchemaComparer.class);
    }

    /**
     * The tree's node of a database, a schema or, for a data source, its connection.
     */
    @Nullable
    private static DBNDatabaseNode getNode(@NotNull DBRProgressMonitor monitor, @Nullable DBSObject object) {
        return DBWorkbench.getPlatform().getNavigatorModel()
            .getNodeByObject(monitor, object instanceof DBPDataSource dataSource ? dataSource.getContainer() : object, true);
    }

    /**
     * Gives back what the tree doesn't show. The objects stay.
     */
    void close() {
        if (detached) {
            DBNUtils.disposeNode(node, false);
        }
    }

    @NotNull
    private static DBPDataSourceContainer getConnection(@NotNull DBSObjectContainer container) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            throw new DBException(NLS.bind(SchemaCompareMessages.error_not_connected, container.getName()));
        }
        return dataSource.getContainer();
    }

    /**
     * The databases and schemas from below the connection down to the container, none for a connection without them.
     */
    @NotNull
    private static List<DBSObject> getPath(@NotNull DBSObjectContainer container) {
        List<DBSObject> path = new ArrayList<>();
        DBSObject object = container;
        // The parent of a database is the data source with some drivers and its connection with others
        while (object != null && !(object instanceof DBPDataSource) && !(object instanceof DBPDataSourceContainer)) {
            path.addFirst(object);
            object = object.getParentObject();
        }
        return path;
    }

    /**
     * A name that the model's list lacks, or has for a schema that was dropped and made again, is looked for once more after
     * reading the list again: it may be older than the schema, or read when a filter hid it.
     */
    @NotNull
    private static DBSObjectContainer find(@NotNull DBRProgressMonitor monitor, @NotNull DBSObjectContainer container) throws DBException {
        DBPDataSourceContainer connection = getConnection(container);
        DBSObject found = connection.getDataSource();
        for (DBSObject item : getPath(container)) {
            DBSObject child = findChild(monitor, found, item.getName());
            if (child == null || isReplaced(monitor, child)) {
                checkCanceled(monitor);
                DBSObjectFilter filter = connection.getObjectFilter(item.getClass(), found instanceof DBPDataSource ? null : found, false);
                if (filter != null && !filter.isNotApplicable() && !filter.matches(item.getName())) {
                    throw new DBException(NLS.bind(SchemaCompareMessages.error_container_filtered, item.getName(), connection.getName()));
                }
                DBNDatabaseNode parentNode = isListed(monitor, found, item) ? getNode(monitor, found) : null;
                if (parentNode != null) {
                    refresh(monitor, parentNode);
                    found = found instanceof DBPDataSource ? connection.getDataSource() : parentNode.getObject();
                    child = findChild(monitor, found, item.getName());
                }
                if (parentNode == null || child == null) {
                    checkCanceled(monitor);
                    throw createMissing(item.getName(), connection);
                }
            }
            found = child;
        }
        if (!(found instanceof DBSObjectContainer result)) {
            throw createMissing(container.getName(), connection);
        }
        return result;
    }

    @Nullable
    private static DBSObject findChild(@NotNull DBRProgressMonitor monitor, @Nullable DBSObject parent, @NotNull String name) throws DBException {
        if (parent instanceof DBSObjectContainer container) {
            for (DBSObject child : CommonUtils.safeCollection(container.getChildren(monitor))) {
                if (child.getName().equals(name)) {
                    return child;
                }
            }
        }
        return null;
    }

    /**
     * Whether the server has another schema under the name by now, or none. SQL Server's objects are read by the number of their
     * schema, and the refresh of a schema doesn't look whether it is still there: a dropped one looks empty, or shows the
     * objects of a later one that got its number. The other databases read by name, or find it out when refreshing.
     */
    private static boolean isReplaced(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject schema) throws DBException {
        DBPDataSource dataSource = schema.getDataSource();
        if (!(schema instanceof DBSSchema) || !(schema instanceof DBPObjectWithLongId numbered) || schema.getParentObject() == null
            || dataSource == null || !SchemaScriptGenerator.DIALECT_SQLSERVER.equals(dataSource.getSQLDialect().getDialectId())) {
            return false;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Check the schema");
             JDBCPreparedStatement statement = session.prepareStatement("SELECT schema_id FROM "
                 + DBUtils.getQuotedIdentifier(schema.getParentObject()) + ".sys.schemas WHERE name = ?")) {
            statement.setString(1, schema.getName());
            try (JDBCResultSet result = statement.executeQuery()) {
                return !result.next() || result.getLong(1) != numbered.getObjectId();
            }
        } catch (SQLException e) {
            throw new DBException(NLS.bind(SchemaCompareMessages.error_container_not_read, schema.getName()), e);
        }
    }

    /**
     * A canceled compare gives no result and no other error: what wasn't read yet would look missing.
     */
    static void checkCanceled(@NotNull DBRProgressMonitor monitor) throws DBInterruptedException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Schema compare canceled");
        }
    }

    @NotNull
    private static DBException createMissing(@NotNull String name, @NotNull DBPDataSourceContainer connection) {
        return new DBException(NLS.bind(SchemaCompareMessages.error_container_missing, name, connection.getName()));
    }

    /**
     * The side with the container's node. A connection that shows the tables of all schemas together has no node for a schema:
     * it gets one apart from the tree, which reads the same objects as the tree would.
     */
    @NotNull
    private static SchemaCompareSide createSide(@NotNull DBRProgressMonitor monitor, @NotNull DBSObjectContainer container) throws DBException {
        DBNDatabaseNode node = getNode(monitor, container);
        if (node != null) {
            return new SchemaCompareSide(container, node, false);
        }
        DBNDatabaseNode parentNode = getConnection(container).getNavigatorSettings().isMergeEntities()
            ? getNode(monitor, container.getParentObject()) : null;
        if (parentNode != null) {
            List<DBXTreeItem> items = new ArrayList<>();
            collectItems(parentNode, parentNode.getMeta(), items);
            for (DBXTreeItem item : items) {
                Class<?> type = parentNode.getChildrenClass(item);
                if (type != null && type.isInstance(container)) {
                    return new SchemaCompareSide(container, parentNode.createDetachedNode(item, container), true);
                }
            }
        }
        checkCanceled(monitor);
        throw new DBException(NLS.bind(SchemaCompareMessages.error_container_not_read, container.getName()));
    }

    @NotNull
    DBSObjectContainer getContainer() {
        return container;
    }

    @NotNull
    DBNDatabaseNode getNode() {
        return node;
    }

    /**
     * The objects by kind, the ones a filter hides ({@link #isHidden}) included as far as they can be read.
     */
    @NotNull
    Map<SchemaCompareItem.Kind, List<DBSObject>> getObjects() {
        return objects;
    }

    boolean isHidden(@Nullable DBSObject object) {
        return hiddenObjects.contains(object);
    }

    void addHidden(@NotNull DBSObject object) {
        hiddenObjects.add(object);
    }

    /**
     * Whether the connection lists only tables and views, so that nothing is known of the routines and sequences.
     */
    boolean isOnlyTables() throws DBException {
        return getConnection(container).getNavigatorSettings().isShowOnlyEntities();
    }

    /**
     * The items below the container whose objects a filter hides, with their folders' items: the filter belongs to the class
     * of the listed objects.
     */
    @NotNull
    List<DBXTreeItem> readFilters() {
        List<DBXTreeItem> items = new ArrayList<>();
        collectItems(node, node.getMeta(), items);
        // A server without a list of views of its own lists them with the tables
        boolean viewsWithTables = isFilteredByServer() || items.stream().map(node::getChildrenOrFolderClass)
            .noneMatch(type -> type != null && DBSView.class.isAssignableFrom(type));
        List<DBXTreeItem> filtered = new ArrayList<>();
        for (DBXTreeItem item : items) {
            Class<?> type = node.getChildrenOrFolderClass(item);
            DBSObjectFilter filter = type == null ? null : node.getNodeFilter(item, false);
            if (filter == null || filter.isNotApplicable()) {
                continue;
            }
            filtered.add(item);
            if (DBSSequence.class.isAssignableFrom(type)) {
                filters.get(SchemaCompareItem.Kind.SEQUENCE).add(filter);
            } else if (DBSView.class.isAssignableFrom(type)) {
                filters.get(SchemaCompareItem.Kind.VIEW).add(filter);
            } else if (DBSTable.class.isAssignableFrom(type)) {
                filters.get(SchemaCompareItem.Kind.TABLE).add(filter);
                if (viewsWithTables) {
                    filters.get(SchemaCompareItem.Kind.VIEW).add(filter);
                }
            } else if (DBSProcedure.class.isAssignableFrom(type)) {
                filters.get(SchemaCompareItem.Kind.ROUTINE).add(filter);
            }
        }
        return filtered;
    }

    private static void collectItems(@NotNull DBNDatabaseNode node, @NotNull DBXTreeNode meta, @NotNull List<DBXTreeItem> items) {
        for (DBXTreeNode child : meta.getChildren(node)) {
            if (child instanceof DBXTreeItem item) {
                items.add(item);
                if (item.isOptional() && item.getRecursiveLink() == null) {
                    // A server without databases or schemas lists what is below them in their place
                    collectItems(node, item, items);
                }
            } else if (child instanceof DBXTreeFolder) {
                collectItems(node, child, items);
            }
        }
    }

    /**
     * Whether the driver puts the filter of the tables into the statement that lists the tables and the views: what it hides
     * is not in the model at all.
     */
    private boolean isFilteredByServer() {
        DBPDataSource dataSource = container.getDataSource();
        return dataSource instanceof GenericDataSource
            || dataSource != null && SchemaScriptGenerator.DIALECT_MYSQL.equals(dataSource.getSQLDialect().getDialectId());
    }

    boolean isFiltered(@NotNull SchemaCompareItem.Kind kind) {
        return !filters.get(kind).isEmpty();
    }

    /**
     * Whether a filter of this side hides the name of an object that only the other side has. The names of two databases are
     * paired without regard to case, so the filter is asked in the same way.
     */
    boolean hides(@NotNull SchemaCompareItem.Kind kind, @NotNull DBSObject object) {
        String[] names = object instanceof DBPOverloadedObject overloaded
            ? new String[]{object.getName(), overloaded.getOverloadedName()} : new String[]{object.getName()};
        for (DBSObjectFilter filter : filters.get(kind)) {
            DBSObjectFilter anyCase = new DBSObjectFilter(filter);
            anyCase.setCaseSensitive(false);
            // A name that the server left out for its case can't be paired, so it counts as hidden too
            if (!anyCase.matchesAny(names) || isFilteredByServer() && !filter.matchesAny(names)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Refuses a source without any object when the server doesn't have the container: some drivers read a dropped schema as an
     * empty one, and the script would drop everything in the target. An empty target isn't asked about: it is the usual start
     * for a new schema, a driver's list may name it differently than the model, and a server refuses to create objects in a
     * schema that is gone.
     */
    void checkExists(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<DBSObject> path = getPath(container);
        if (path.isEmpty() || objects.values().stream().anyMatch(list -> !list.isEmpty())) {
            return;
        }
        if (!isListed(monitor, path.size() == 1 ? container.getDataSource() : path.get(path.size() - 2), container)) {
            throw createMissing(container.getName(), getConnection(container));
        }
    }

    /**
     * Whether the server's own list has a database or schema: true also when the driver gives no list or doesn't support it.
     */
    private static boolean isListed(@NotNull DBRProgressMonitor monitor, @Nullable DBSObject parent, @NotNull DBSObject item) throws DBException {
        if (parent == null) {
            return false;
        }
        boolean listed = false;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, parent, "Check the schema")) {
            JDBCDatabaseMetaData metaData = session.getMetaData();
            try (JDBCResultSet names = item instanceof DBSCatalog ? metaData.getCatalogs()
                : parent instanceof DBSCatalog ? metaData.getSchemas(parent.getName(), null) : metaData.getSchemas()) {
                while (names.next()) {
                    listed = true;
                    if (item.getName().equals(names.getString(1))) {
                        return true;
                    }
                }
            }
        } catch (SQLFeatureNotSupportedException e) {
            listed = false;
        } catch (SQLException e) {
            throw new DBException(NLS.bind(SchemaCompareMessages.error_container_not_read, item.getName()), e);
        }
        if (!listed) {
            log.debug("The driver lists no databases or schemas: '" + item.getName() + "' is taken as there");
        }
        return !listed;
    }
}
