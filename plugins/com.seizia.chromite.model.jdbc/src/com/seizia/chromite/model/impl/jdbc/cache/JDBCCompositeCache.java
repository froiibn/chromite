/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.impl.jdbc.cache;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPObjectWithOrdinalPosition;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTable;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.model.struct.cache.AbstractObjectCache;
import com.seizia.chromite.model.struct.cache.DBSCompositeCache;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.*;

/**
 * Composite objects cache.
 * Each composite object consists from several rows.
 * Each row object refers to some other DB objects.
 * Each composite object belongs to some parent object (table usually) and it's name is unique within it's parent.
 * Each row object name is unique within main object.
 * <p>
 * Examples: table index, constraint.
 *
 * 변경 이력:
 * - 2026-12-12 Chromite: 소유자 전체를 읽은 결과가 비어도 전체 목록으로 기억함({@link #loadObjects}, forParent 없음). 빈 스키마나 인덱스·
 *   제약 조건이 없는 스키마에서 없는 이름을 찾을 때마다 목록 조회가 다시 나갔다. 드라이버가 지원하지 않는다고 거절한 읽기는 기억하지 않음
 *   (앱 변경 323, docs/chromite/model-fixes.md "성공한 빈 읽기")
 * - 2026-12-26 Chromite: 소유자 전체를 읽을 때 이름이 같은 다른 부모에 행을 준 부모는 빈 목록으로 두지 않고 스스로 읽게 함. Oracle의
 *   구체화된 뷰에 제약 조건과 인덱스가 없었다(작업 758, docs/chromite/oracle-materialized-view-names.md)
 * - 2026-12-29 Chromite: 목록보다 새로운 열을 쓰는 키와 인덱스는 그 테이블의 새 열을 한 번 읽은 뒤 다시 읽고, 그래도 열이 없으면 테이블에
 *   적음({@link #readIncomplete}, {@link DBSPartiallyRead}) (작업 1083, docs/chromite/unread-table-parts.md)
 */
public abstract class JDBCCompositeCache<
    OWNER extends DBSObject,
    PARENT extends DBSObject,
    OBJECT extends DBSObject,
    ROW_REF extends DBSObject>
    extends AbstractObjectCache<OWNER, OBJECT>
    implements DBSCompositeCache<PARENT, OBJECT>
{
    protected static final Log log = Log.getLog(JDBCCompositeCache.class);
    private static final String DEFAULT_OBJECT_NAME = "#DBOBJ";

    private final JDBCStructCache<OWNER,?,?> parentCache;
    private final Class<PARENT> parentType;
    private final Object parentColumnName;
    private final Object objectColumnName;

    private final Map<PARENT, List<OBJECT>> objectCache = new LinkedHashMap<>();
    // The tables and the columns of them that the row being read refers to in vain. Each object is new, so of one thread only
    private final Map<OBJECT, Map<JDBCTable<?, ?>, String>> missingColumns = Collections.synchronizedMap(new IdentityHashMap<>());

    protected JDBCCompositeCache(
        JDBCStructCache<OWNER,?,?> parentCache,
        Class<PARENT> parentType,
        Object parentColumnName,
        Object objectColumnName)
    {
        this.parentCache = parentCache;
        this.parentType = parentType;
        this.parentColumnName = parentColumnName;
        this.objectColumnName = objectColumnName;
    }

    @NotNull
    abstract protected JDBCStatement prepareObjectsStatement(
        @NotNull JDBCSession session,
        @NotNull OWNER owner,
        @Nullable PARENT forParent
    ) throws SQLException;

    @Nullable
    abstract protected OBJECT fetchObject(
        @NotNull JDBCSession session,
        @NotNull OWNER owner,
        @NotNull PARENT parent,
        @NotNull String childName,
        @NotNull JDBCResultSet resultSet
    ) throws SQLException, DBException;

    @Nullable
    abstract protected ROW_REF[] fetchObjectRow(
        @NotNull JDBCSession session,
        @NotNull PARENT parent,
        @NotNull OBJECT forObject,
        @NotNull JDBCResultSet resultSet
    ) throws SQLException, DBException;

    protected PARENT getParent(@NotNull OBJECT object)
    {
        return (PARENT) object.getParentObject();
    }

    abstract protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull OBJECT object, @NotNull List<ROW_REF> children);

    // Second cache function. Needed for complex entities which refers to each other (foreign keys)
    // First cache must cache all unique constraint, second must cache foreign keys references which refers unique keys
    protected void cacheChildren2(@NotNull DBRProgressMonitor monitor, @NotNull OBJECT object, @NotNull List<ROW_REF> children) {

    }

    // Checks whether object may not have any children or this situation should be treated as an error.
    protected boolean isEmptyObjectRowsAllowed() {
        return false;
    }

    @NotNull
    @Override
    public List<OBJECT> getAllObjects(@NotNull DBRProgressMonitor monitor, @Nullable OWNER owner)
        throws DBException
    {
        return getObjects(monitor, owner, null);
    }

    public List<OBJECT> getObjects(@NotNull DBRProgressMonitor monitor, OWNER owner, PARENT forParent)
        throws DBException
    {
        if (!monitor.isCanceled() && !monitor.isForceCacheUsage()) {
            loadObjects(monitor, owner, forParent);
        }
        return getCachedObjects(forParent);
    }

    public <TYPE extends OBJECT> List<TYPE > getTypedObjects(@NotNull DBRProgressMonitor monitor, OWNER owner, PARENT forParent, Class<TYPE> type)
        throws DBException
    {
        List<TYPE> result = new ArrayList<>();
        List<OBJECT> objects = getObjects(monitor, owner, forParent);
        if (objects != null) {
            for (OBJECT object : objects) {
                if (type.isInstance(object)) {
                    result.add(type.cast(object));
                }
            }
        }
        return result;
    }

    @Override
    public List<OBJECT> getCachedObjects(@Nullable PARENT forParent)
    {
        if (forParent == null) {
            synchronized (objectCache) {
                if (!objectCache.isEmpty()) {
                    // Collect objects from object cache
                    List<OBJECT> allChildren = new ArrayList<>();
                    for (List<OBJECT> children : objectCache.values()) {
                        allChildren.addAll(children);
                    }
                    return allChildren;
                }
            }
            return getCachedObjects();
        } else {
            synchronized (objectCache) {
                return objectCache.get(forParent);
            }
        }
    }

    @Override
    public OBJECT getObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @NotNull String objectName)
        throws DBException
    {
        loadObjects(monitor, owner, null);

        return getCachedObject(objectName);
    }

    public OBJECT getObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @Nullable PARENT forParent, @NotNull String objectName)
        throws DBException
    {
        loadObjects(monitor, owner, forParent);
        if (forParent == null) {
            return getCachedObject(objectName);
        } else {
            synchronized (objectCache) {
                return DBUtils.findObject(objectCache.get(forParent), objectName);
            }
        }
    }

    @Override
    public void cacheObject(@NotNull OBJECT object)
    {
        super.cacheObject(object);
        synchronized (objectCache) {
            PARENT parent = getParent(object);
            List<OBJECT> objects = objectCache.computeIfAbsent(parent, k -> new ArrayList<>());
            objects.add(object);
        }
    }

    @Override
    public void removeObject(@NotNull OBJECT object, boolean resetFullCache)
    {
        super.removeObject(object, resetFullCache);
        synchronized (objectCache) {
            PARENT parent = getParent(object);
            if (resetFullCache) {
                objectCache.remove(parent);
            } else {
                List<OBJECT> subCache = objectCache.get(parent);
                if (subCache != null) {
                    subCache.remove(object);
                }
            }
        }
    }

    @Override
    public void clearObjectCache(@NotNull PARENT forParent) {
        List<OBJECT> removedObjects = objectCache.remove(forParent);
        if (removedObjects != null) {
            for (OBJECT obj : removedObjects) {
                super.removeObject(obj, false);
            }
        }
    }

    @Override
    public void clearCache() {
        synchronized (objectCache) {
            this.objectCache.clear();
        }
        super.clearCache();
    }

    @Override
    public void setCache(@NotNull List<OBJECT> objects) {
        super.setCache(objects);
        synchronized (objectCache) {
            objectCache.clear();
            for (OBJECT object : objects) {
                PARENT parent = getParent(object);
                List<OBJECT> parentObjects = objectCache.computeIfAbsent(parent, k -> new ArrayList<>());
                parentObjects.add(object);
            }
        }
    }

    private class ObjectInfo {
        final OBJECT object;
        final List<ROW_REF> rows = new ArrayList<>();
        public boolean broken;
        public boolean needsCaching;

        public ObjectInfo(OBJECT object)
        {
            this.object = object;
        }
    }

    protected void loadObjects(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @Nullable PARENT forParent)
        throws DBException
    {
        if (DBWorkbench.getPlatform().isUnitTestMode()) {
            log.debug("[TEST] Skip composite cache read in test mode");
            return;
        }
        synchronized (objectCache) {
            if (monitor.isForceCacheUsage() ||
                (forParent == null && isFullyCached()) ||
                (forParent != null && (!forParent.isPersisted() || objectCache.containsKey(forParent))))
            {
                return;
            }
        }

        // Load tables and columns first
        if (forParent == null) {
            parentCache.loadObjects(monitor, owner);
            parentCache.loadChildren(monitor, owner, null);
        }

        Map<PARENT, Map<String, ObjectInfo>> parentObjectMap = new LinkedHashMap<>();
        Map<PARENT, Map<OBJECT, Map<JDBCTable<?, ?>, String>>> incomplete = new LinkedHashMap<>();
        boolean readNotSupported = false;
        for (DBSObject parent : forParent != null ? List.of(forParent) : parentCache.getCachedObjects()) {
            synchronized (objectCache) {
                if (parent instanceof JDBCTable<?, ?> table && !objectCache.containsKey(parent)) {
                    table.clearUnreadParts(this);
                }
            }
        }

        // Load index columns
        DBPDataSource dataSource = owner.getDataSource();
        assert (dataSource != null);
        monitor.beginTask("Load composite cache", 1);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Load composite objects")) {

            try (JDBCStatement dbStat = prepareObjectsStatement(session, owner, forParent)) {
                dbStat.setFetchSize(DBConstants.METADATA_FETCH_SIZE);
                dbStat.executeStatement();
                JDBCResultSet dbResult = dbStat.getResultSet();
                if (dbResult != null)
                    try {
                        if (!readRows(monitor, session, owner, forParent, dbResult, parentObjectMap, incomplete)) {
                            return;
                        }
                    } finally {
                        dbResult.close();
                    }
            }
            readIncomplete(monitor, session, owner, parentObjectMap, incomplete);
        } catch (SQLException ex) {
            if (JDBCUtils.isFeatureNotSupportedError(dataSource, ex)) {
                log.debug("Error reading cache " + getClass().getSimpleName() + ", feature not supported: " + ex.getMessage());
                readNotSupported = true;
            } else {
                throw new DBDatabaseException(ex, dataSource);
            }
        } finally {
            monitor.done();
        }

        if (monitor.isCanceled()) {
            return;
        }

        // Fill global cache
        synchronized (this) {
            synchronized (objectCache) {
                // A read of the whole owner that ended without error is the global list, also when it found nothing
                // (an empty schema, a schema without indexes): otherwise every lookup by name runs it again. A read the
                // driver refused as not supported is not remembered
                if (forParent != null || !readNotSupported) {
                    if (forParent == null) {
                        // Cache global object list
                        List<OBJECT> globalCache = new ArrayList<>();
                        for (Map<String, ObjectInfo> objMap : parentObjectMap.values()) {
                            if (objMap != null) {
                                for (ObjectInfo info : objMap.values()) {
                                    if (!info.broken) {
                                        globalCache.add(info.object);
                                    }
                                }
                            }
                        }
                        // Save precached objects in global cache
                        for (List<OBJECT> objects : objectCache.values()) {
                            globalCache.addAll(objects);
                        }
                        // Add precached objects to global cache too
                        super.setCache(globalCache);
                        this.invalidateObjects(monitor, owner, new CacheIterator());
                    }
                }

                // All objects are read. Now assign them to parents
                for (Map.Entry<PARENT, Map<String, ObjectInfo>> colEntry : parentObjectMap.entrySet()) {
                    if (colEntry.getValue() == null || objectCache.containsKey(colEntry.getKey())) {
                        // Do not overwrite this object's cache
                        continue;
                    }
                    Collection<ObjectInfo> objectInfos = colEntry.getValue().values();
                    List<OBJECT> objects = new ArrayList<>(objectInfos.size());
                    for (ObjectInfo objectInfo : objectInfos) {
                        objectInfo.needsCaching = true;
                        objects.add(objectInfo.object);
                    }
                    objectCache.put(colEntry.getKey(), objects);
                }
                // Now set empty object list for other parents
                if (forParent == null) {
                    for (PARENT tmpParent : parentCache.getTypedObjects(monitor, owner, parentType)) {
                        DBSObject namedParent = parentCache.getCachedObject(tmpParent.getName());
                        if (namedParent != null && namedParent != tmpParent) {
                            // Its rows went to another parent of the same name: it reads its own
                            continue;
                        }
                        if (!parentObjectMap.containsKey(tmpParent) && !objectCache.containsKey(tmpParent)) {
                            objectCache.put(tmpParent, new ArrayList<>());
                        }
                    }
                } else if (!parentObjectMap.containsKey(forParent) && !objectCache.containsKey(forParent)) {
                    objectCache.put(forParent, new ArrayList<>());
                }
            }
            // Cache children lists (we do it in the end because children caching may operate with other model objects)
            for (Map.Entry<PARENT, Map<String, ObjectInfo>> colEntry : parentObjectMap.entrySet()) {
                for (ObjectInfo objectInfo : colEntry.getValue().values()) {
                    // Sort rows using order comparator
                    if (objectInfo.rows.size() > 1 && objectInfo.rows.getFirst() instanceof DBPObjectWithOrdinalPosition) {
                        objectInfo.rows.sort((Comparator<? super ROW_REF>) DBUtils.orderComparator());
                    }

                    if (objectInfo.needsCaching) {
                        cacheChildren(monitor, objectInfo.object, objectInfo.rows);
                    }
                }
            }
            for (Map.Entry<PARENT, Map<String, ObjectInfo>> colEntry : parentObjectMap.entrySet()) {
                for (ObjectInfo objectInfo : colEntry.getValue().values()) {
                    if (objectInfo.needsCaching) {
                        cacheChildren2(monitor, objectInfo.object, objectInfo.rows);
                    }
                }
            }
        }

    }

    /**
     * @param incomplete gets the objects with a column that the model doesn't have, and the tables with the names of these columns
     * @return false when canceled
     */
    private boolean readRows(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull OWNER owner,
        @Nullable PARENT forParent,
        @NotNull JDBCResultSet dbResult,
        @NotNull Map<PARENT, Map<String, ObjectInfo>> parentObjectMap,
        @NotNull Map<PARENT, Map<OBJECT, Map<JDBCTable<?, ?>, String>>> incomplete
    ) throws SQLException, DBException {
        while (dbResult.next()) {
            if (monitor.isCanceled()) {
                return false;
            }
            String parentName = forParent != null ?
                forParent.getName() :
                (parentColumnName instanceof Number ?
                    JDBCUtils.safeGetString(dbResult, ((Number) parentColumnName).intValue()) :
                    JDBCUtils.safeGetStringTrimmed(dbResult, parentColumnName.toString()));
            String objectName = objectColumnName instanceof Number ?
                JDBCUtils.safeGetString(dbResult, ((Number) objectColumnName).intValue()) :
                JDBCUtils.safeGetStringTrimmed(dbResult, objectColumnName.toString());

            if (CommonUtils.isEmpty(objectName)) {
                // Use default name
                objectName = getDefaultObjectName(dbResult, parentName);
            }

            if (forParent == null && CommonUtils.isEmpty(parentName)) {
                // No parent - can't evaluate it
                log.debug("Empty parent name in " + this);
                continue;
            }

            PARENT parent = forParent;
            if (parent == null) {
                parent = parentCache.getObject(monitor, owner, parentName, parentType);
                if (parent == null) {
                    log.debug("Object '" + objectName + "' owner '" + parentName + "' not found");
                    continue;
                }
            }
            synchronized (objectCache) {
                if (objectCache.containsKey(parent)) {
                    // Already cached
                    continue;
                }
            }
            // Add to map
            Map<String, ObjectInfo> objectMap = parentObjectMap.computeIfAbsent(parent, k -> new TreeMap<>());

            ObjectInfo objectInfo = objectMap.get(objectName);
            if (objectInfo == null) {
                OBJECT object = fetchObject(session, owner, parent, objectName, dbResult);
                if (object == null || !isValidObject(monitor, owner, object)) {
                    // Can't fetch object
                    continue;
                }
                objectName = object.getName();
                objectInfo = new ObjectInfo(object);
                objectMap.put(objectName, objectInfo);
            }
            ROW_REF[] rowRef = fetchObjectRow(session, parent, objectInfo.object, dbResult);
            Map<JDBCTable<?, ?>, String> tables = missingColumns.remove(objectInfo.object);
            if (tables != null) {
                incomplete.computeIfAbsent(parent, k -> new IdentityHashMap<>())
                    .computeIfAbsent(objectInfo.object, k -> new IdentityHashMap<>()).putAll(tables);
            }
            if (rowRef == null || rowRef.length == 0) {
                if (!isEmptyObjectRowsAllowed()) {
                    // At least one of rows is broken.
                    // So entire object is broken, let's just skip it.
                    objectInfo.broken = true;
                    //log.debug("Object '" + objectName + "' metadata corrupted - NULL child returned");
                }
                continue;
            }
            for (ROW_REF row : rowRef) {
                if (row != null) {
                    objectInfo.rows.add(row);
                }
            }
        }
        return true;
    }

    /**
     * The columns were read before the keys and indexes, so another connection may have added both in between: reads the new
     * columns and then the objects of the table again. What still has no column is noted as unread ({@link DBSPartiallyRead}).
     */
    private void readIncomplete(
        @NotNull DBRProgressMonitor monitor,
        @NotNull JDBCSession session,
        @NotNull OWNER owner,
        @NotNull Map<PARENT, Map<String, ObjectInfo>> parentObjectMap,
        @NotNull Map<PARENT, Map<OBJECT, Map<JDBCTable<?, ?>, String>>> incomplete
    ) {
        for (Map.Entry<PARENT, Map<OBJECT, Map<JDBCTable<?, ?>, String>>> entry : incomplete.entrySet()) {
            PARENT parent = entry.getKey();
            Map<OBJECT, Map<JDBCTable<?, ?>, String>> objects = entry.getValue();
            Map<JDBCTable<?, ?>, String> tables = new IdentityHashMap<>();
            objects.values().forEach(tables::putAll);
            boolean columnsAdded = false;
            for (JDBCTable<?, ?> table : tables.keySet()) {
                columnsAdded |= table.readNewColumns(session);
            }
            if (columnsAdded && !monitor.isCanceled()) {
                Map<PARENT, Map<String, ObjectInfo>> newObjectMap = new HashMap<>();
                Map<PARENT, Map<OBJECT, Map<JDBCTable<?, ?>, String>>> stillIncomplete = new HashMap<>();
                try (JDBCStatement dbStat = prepareObjectsStatement(session, owner, parent)) {
                    dbStat.executeStatement();
                    try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                        if (dbResult != null && readRows(monitor, session, owner, parent, dbResult, newObjectMap, stillIncomplete)) {
                            parentObjectMap.put(parent, newObjectMap.getOrDefault(parent, new TreeMap<>()));
                            objects = stillIncomplete.getOrDefault(parent, Map.of());
                        }
                    }
                } catch (SQLException | DBException e) {
                    log.debug("Can't read the objects of " + parent.getName() + " with its new columns", e);
                }
            }
            for (Map<JDBCTable<?, ?>, String> columns : objects.values()) {
                columns.forEach((table, column) -> {
                    if (column != null) {
                        table.addMissingColumn(column);
                    }
                });
            }
            for (OBJECT object : objects.keySet()) {
                noteUnread(
                    parent,
                    object instanceof DBSTableIndex ? DBSPartiallyRead.Part.INDEX
                        : object instanceof DBSEntityAssociation ? DBSPartiallyRead.Part.FOREIGN_KEY
                        : DBSPartiallyRead.Part.CONSTRAINT,
                    object.getName(),
                    "a column it uses was not found");
            }
        }
    }

    /**
     * For {@link #fetchObjectRow}: the object uses a column of the table that the model doesn't have.
     *
     * @param column what the server says of the column, its name or its number. Null when it may be an expression that the driver
     *     gives in place of a column: only the object is unread then, not the list of columns
     */
    protected final void noteMissingColumn(@NotNull OBJECT object, @NotNull JDBCTable<?, ?> table, @Nullable String column) {
        missingColumns.computeIfAbsent(object, k -> new IdentityHashMap<>()).put(table, column);
    }

    /**
     * Notes an object that {@link #fetchObject} leaves out because it can't be read. The others are still listed.
     */
    protected final void noteUnread(
        @NotNull PARENT parent,
        @NotNull DBSPartiallyRead.Part part,
        @NotNull String name,
        @NotNull String reason
    ) {
        if (parent instanceof JDBCTable<?, ?> table) {
            table.addUnreadPart(this, new DBSPartiallyRead.UnreadPart(part, name, reason));
        }
    }

    protected String getDefaultObjectName(JDBCResultSet dbResult, String parentName) {
        return parentName == null ? DEFAULT_OBJECT_NAME : parentName.toUpperCase() + "_" + DEFAULT_OBJECT_NAME;
    }

}
