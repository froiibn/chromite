/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.cache.DBSStructCache;
import com.seizia.chromite.model.struct.cache.SimpleObjectCache;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.*;

/**
 * JDBC structured objects cache.
 * Stores objects themselves and their child objects.
 *
 * 변경 이력:
 * - 2026-12-12 Chromite: 모든 객체의 자식을 한 번에 읽은 결과가 비어도 "읽었다"를 기억함({@link #loadChildren}, forObject 없음).
 *   빈 스키마에서 없는 이름을 찾을 때마다 열 목록 조회가 다시 나갔다. 결과가 빈데 객체가 있으면(한 번에 읽지 못하는 드라이버) 객체마다
 *   빈 자식 목록을 두지 않아 객체별 읽기는 그대로다(앱 변경 323, docs/chromite/model-fixes.md "성공한 빈 읽기")
 * - 2026-12-26 Chromite: 아직 읽지 않은 저장된 객체의 자식 캐시를 달라고만 해도({@link #getChildrenCache}) "읽었고 비었다"로 남던 것을 고침.
 *   새로 고침 뒤 열 지우기를 되돌리면 테이블에 그 열 하나만 보였다(작업 744, docs/chromite/schema-compare.md)
 * - 2026-12-26 Chromite: 모든 객체의 자식을 한 번에 읽을 때 이름이 같은 다른 객체에 행을 준 객체는 빈 목록으로 두지 않고 스스로 읽게 함.
 *   Oracle의 구체화된 뷰에 열이 없었다(작업 758, docs/chromite/oracle-materialized-view-names.md)
 * - 2026-12-29 Chromite: 목록을 읽은 뒤 생긴 자식을 더함({@link #readNewChildren}). 읽지 못한 자식은 테이블에 적음
 *   ({@link #noteUnreadChild}) (작업 1083, docs/chromite/unread-table-parts.md)
 */
public abstract class JDBCStructCache<OWNER extends DBSObject, OBJECT extends DBSObject, CHILD extends DBSObject>
    extends JDBCObjectCache<OWNER, OBJECT>
    implements DBSStructCache<OWNER, OBJECT, CHILD> {
    private static final Log log = Log.getLog(JDBCStructCache.class);

    private final Object objectNameColumn;
    private volatile boolean childrenCached = false;
    private final Map<OBJECT, SimpleObjectCache<OBJECT, CHILD>> childrenCache = new IdentityHashMap<>();
    // The objects whose children were read once more since their list was read (readNewChildren), and whether there were new ones
    private final Map<OBJECT, Boolean> readAgain = new IdentityHashMap<>();

    abstract protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull OWNER owner, @Nullable OBJECT forObject)
        throws SQLException;

    abstract protected CHILD fetchChild(@NotNull JDBCSession session, @NotNull OWNER owner, @NotNull OBJECT parent, @NotNull JDBCResultSet dbResult)
        throws SQLException, DBException;

    protected JDBCStructCache(Object objectNameColumn) {
        this.objectNameColumn = objectNameColumn;
    }

    /**
     * Reads children objects from database
     *
     * @param monitor
     *            monitor
     * @param forObject
     *            object for which to read children. If null then reads children for all objects in this container.
     * @throws org.jkiss.dbeaver.DBException
     *             on error
     */
    public synchronized void loadChildren(DBRProgressMonitor monitor, OWNER owner, @Nullable final OBJECT forObject) throws DBException {
        if (monitor.isForceCacheUsage() || monitor.isCanceled() ||
            (forObject == null && this.childrenCached) ||
            (forObject != null && (!forObject.isPersisted() || isChildrenCached(forObject)))) {
            return;
        }
        if (forObject == null) {
            // If we have some child objects read before that - do not clear them.
            // We have to reuse them because there could be some references in cached model
            //clearChildrenCache(null);
            super.loadObjects(monitor, owner);
        }
        for (OBJECT object : forObject != null ? List.of(forObject) : getCachedObjects()) {
            if (object instanceof JDBCTable<?, ?> table && !isChildrenCached(object)) {
                table.clearUnreadParts(this);
            }
        }

        DBPDataSource dataSource = owner.getDataSource();
        if (dataSource == null) {
            throw new DBException(ModelMessages.error_not_connected_to_database);
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Load child objects")) {
            Map<OBJECT, List<CHILD>> objectMap = new HashMap<>();

            // Load columns
            try (JDBCStatement dbStat = prepareChildrenStatement(session, owner, forObject)) {
                dbStat.setFetchSize(DBConstants.METADATA_FETCH_SIZE);
                dbStat.executeStatement();
                JDBCResultSet dbResult = dbStat.getResultSet();
                if (dbResult != null) {
                    try {
                        while (dbResult.next()) {
                            if (monitor.isCanceled()) {
                                return;
                            }
                            OBJECT object = forObject;
                            if (object == null) {
                                String objectName;
                                if (objectNameColumn instanceof Number) {
                                    objectName = JDBCUtils.safeGetString(dbResult, ((Number) objectNameColumn).intValue());
                                } else {
                                    objectName = JDBCUtils.safeGetStringTrimmed(dbResult, objectNameColumn.toString());
                                }
                                if (objectName == null) {
                                    log.debug("NULL object name in " + this);
                                    continue;
                                }

                                object = super.getCachedObject(objectName);
                                if (object == null) {
                                    log.debug("Object '" + objectName + "' not found in struct cache (" + getClass().getSimpleName() + ")");
                                    continue;
                                }
                            }
                            if (isChildrenCached(object)) {
                                // Already read
                                continue;
                            }
                            CHILD child = fetchChild(session, owner, object, dbResult);
                            if (child == null) {
                                continue;
                            }

                            // Add to map
                            List<CHILD> children = objectMap.computeIfAbsent(object, k -> new ArrayList<>());
                            children.add(child);
                        }

                        if (monitor.isCanceled()) {
                            return;
                        }

                        // All children are read. Now assign them to parents
                        for (Map.Entry<OBJECT, List<CHILD>> colEntry : objectMap.entrySet()) {
                            if (!isChildrenCached(colEntry.getKey())) {
                                // isChildrenCached may return true if the same cache was read in other thread
                                // just skip
                                cacheChildren(colEntry.getKey(), colEntry.getValue());
                            }
                        }
                        if (forObject == null) {
                            // Nothing read may also mean that the driver cannot read the children of all objects at
                            // once [JDBC: SQLite]: then the objects get no empty children list here and each object
                            // still reads its own (forObject). The read itself is remembered either way, also in an
                            // empty container, so that every lookup does not run it again
                            if (!objectMap.isEmpty()) {
                                // Now set empty column list for other tables
                                for (OBJECT tmpObject : getAllObjects(monitor, owner)) {
                                    OBJECT namedObject = getCachedObject(tmpObject.getName());
                                    if (namedObject != null && namedObject != tmpObject) {
                                        // Its rows went to another object of the same name: it reads its own
                                        continue;
                                    }
                                    if (!isChildrenCached(tmpObject) && !objectMap.containsKey(tmpObject)) {
                                        cacheChildren(tmpObject, new ArrayList<>());
                                    }
                                }
                            }
                            this.childrenCached = true;
                        } else if (!objectMap.containsKey(forObject)) {
                            cacheChildren(forObject, new ArrayList<>());
                        }
                    } finally {
                        dbResult.close();
                    }
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, dataSource);
        }
    }

    /**
     * Reads the children of an object once more and adds those that are new, when a key or an index refers to one that the list
     * doesn't have: another connection may have added it since. The children of the list stay as they are, since an open editor
     * may hold them with unsaved changes. A child in the place of another one of the list is no new one. At most once until
     * the list is cleared, so that a child that stays unknown isn't asked for each time. An error leaves the list as it is.
     *
     * @return whether children were added, by this call or by an earlier one that the caller may not know of
     */
    public synchronized boolean readNewChildren(@NotNull JDBCSession session, @NotNull OWNER owner, @NotNull OBJECT object) {
        synchronized (childrenCache) {
            if (!isChildrenCached(object)) {
                return false;
            }
            Boolean added = readAgain.putIfAbsent(object, false);
            if (added != null) {
                return added;
            }
        }
        List<CHILD> children = new ArrayList<>(getChildrenCache(object).getCachedObjects());
        int oldCount = children.size();
        try (JDBCStatement dbStat = prepareChildrenStatement(session, owner, object)) {
            dbStat.executeStatement();
            try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                while (dbResult != null && dbResult.next()) {
                    CHILD child = fetchChild(session, owner, object, dbResult);
                    if (child != null && children.stream().noneMatch(old -> isSameChild(old, child))) {
                        children.add(child);
                    }
                }
            }
        } catch (SQLException | DBException e) {
            log.debug("Can't read the new children of " + object.getName(), e);
            return false;
        }
        if (children.size() == oldCount) {
            return false;
        }
        cacheChildren(object, children);
        synchronized (childrenCache) {
            readAgain.put(object, true);
        }
        return true;
    }

    private boolean isSameChild(@NotNull CHILD child, @NotNull CHILD other) {
        return (caseSensitive ? child.getName().equals(other.getName()) : child.getName().equalsIgnoreCase(other.getName()))
            || child instanceof DBPObjectWithOrdinalPosition position && other instanceof DBPObjectWithOrdinalPosition otherPosition
            // Hidden columns have none (Oracle)
            && position.getOrdinalPosition() > 0 && position.getOrdinalPosition() == otherPosition.getOrdinalPosition();
    }

    /**
     * Notes a child that {@link #fetchChild} leaves out because it can't be read. The others are still listed.
     */
    protected final void noteUnreadChild(@NotNull OBJECT object, @Nullable String childName, @NotNull DBException error) {
        if (object instanceof JDBCTable<?, ?> table) {
            table.addUnreadPart(this, new DBSPartiallyRead.UnreadPart(
                DBSPartiallyRead.Part.COLUMN,
                CommonUtils.notEmpty(childName),
                CommonUtils.notEmpty(error.getMessage())));
        }
    }

    @Override
    public void removeObject(@NotNull OBJECT object, boolean resetFullCache) {
        super.removeObject(object, resetFullCache);
        clearChildrenCache(object);
    }

    @Override
    public void clearCache() {
        this.clearChildrenCache(null);
        super.clearCache();
    }

    /**
     * Returns cache for child objects. Creates cache i it doesn't exists
     *
     * @param forObject parent object
     * @return cache
     */
    public DBSObjectCache<OBJECT, CHILD> getChildrenCache(@NotNull final OBJECT forObject) {
        synchronized (childrenCache) {
            SimpleObjectCache<OBJECT, CHILD> nestedCache = childrenCache.get(forObject);
            if (nestedCache == null) {
                // Create new empty children cache
                // For a newly created object (e.g. when we create new column in a new created table) there is nothing to read
                nestedCache = this.createNestedCache();
                if (!forObject.isPersisted()) {
                    nestedCache.setCache(new ArrayList<>());
                }
                childrenCache.put(forObject, nestedCache);
            }
            return nestedCache;
        }
    }

    @Nullable
    public List<CHILD> getChildren(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, final OBJECT forObject) throws DBException {
        if (!monitor.isForceCacheUsage()) {
            loadChildren(monitor, owner, forObject);
        }
        synchronized (childrenCache) {
            SimpleObjectCache<OBJECT, CHILD> nestedCache = childrenCache.get(forObject);
            return nestedCache == null ? null : nestedCache.getAllObjects(monitor, null);
        }
    }

    @Nullable
    public CHILD getChild(@Nullable DBRProgressMonitor monitor, @NotNull OWNER owner, final OBJECT forObject, @NotNull String objectName) throws DBException {
        if (monitor != null) {
            loadChildren(monitor, owner, forObject);
        }
        synchronized (childrenCache) {
            SimpleObjectCache<OBJECT, CHILD> nestedCache = childrenCache.get(forObject);
            return nestedCache == null ? null : nestedCache.getObject(monitor, forObject, objectName);
        }
    }

    public void clearChildrenCache(OBJECT forParent) {
        synchronized (childrenCache) {
            if (forParent != null) {
                this.childrenCache.remove(forParent);
                this.readAgain.remove(forParent);
            } else {
                this.childrenCache.clear();
                this.readAgain.clear();
            }
            childrenCached = false;
        }
    }

    protected boolean isChildrenCached(OBJECT parent) {
        synchronized (childrenCache) {
            // An empty cache that getChildrenCache made for a saved object is not a read list
            SimpleObjectCache<OBJECT, CHILD> nestedCache = childrenCache.get(parent);
            return nestedCache != null && (nestedCache.isFullyCached() || !nestedCache.isEmpty());
        }
    }

    protected void cacheChildren(OBJECT parent, List<CHILD> children) {
        synchronized (childrenCache) {
            SimpleObjectCache<OBJECT, CHILD> nestedCache = childrenCache.get(parent);
            if (nestedCache == null) {
                nestedCache = this.createNestedCache();
                childrenCache.put(parent, nestedCache);
            }
            nestedCache.setCache(children);
        }
    }

    @NotNull
    protected SimpleObjectCache<OBJECT, CHILD> createNestedCache() {
        SimpleObjectCache<OBJECT, CHILD> nestedCache = new SimpleObjectCache<>();
        nestedCache.setCaseSensitive(caseSensitive);
        return nestedCache;
    }

}