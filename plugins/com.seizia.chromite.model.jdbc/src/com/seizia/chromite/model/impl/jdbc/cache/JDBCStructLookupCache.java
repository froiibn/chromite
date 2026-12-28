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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPObjectWithLongId;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Struct cache with ability to load/search single object by name.
 * <p>
 * 설계: {@link #refreshObject} keeps the cached instance (other objects and navigator nodes hold it), copies the object read
 * again into it and forgets its children. An object the server no longer has is removed from the cache and the refresh gives
 * null, which callers take as "gone" ({@code DBPRefreshableObject.refreshObject}: the navigator removes the object's nodes).
 * An object that was read before the cache was cleared is no longer in it: the list is read then, and the object of that name
 * is given.
 * Reading one object takes the row with the same name; with a case-insensitive name lookup in the dialect, a row whose name
 * differs only in case is taken when there is no exact one. Other rows (a lookup that reads more than the name, a LIKE
 * pattern) are never taken: their object would be copied into the refreshed one.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a refresh that finds the object gone gives null; it gave the removed instance back, so the navigator
 *   kept the node of a table or view dropped by another connection (defect 512, docs/chromite/navigator-refresh-dropped-object.md).
 * - 2026-12-20 Chromite: the case-insensitive fallback takes only a row whose name matches ignoring case; it took any other row
 *   (defect 518, docs/chromite/navigator-refresh-dropped-object.md).
 * - 2026-12-28 Chromite: a refresh keeps the quotes of a name where they belong to it (SQLDialect.isObjectNamePlain); the
 *   table "x" turned into the table x (task 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름").
 * - 2026-12-28 Chromite: a refresh reads the object again also when the list was never read as a whole. It read the list, and
 *   the merge kept the cached object as it was, so the first refresh changed nothing (task 982,
 *   docs/chromite/navigator-refresh-dropped-object.md).
 * - 2026-12-28 Chromite: an object from before the cache was cleared is found by its unique name, which is the key of the cache
 *   (task 986, the same document).
 * - 2026-12-28 Chromite: {@link #isSameOnServer} asks the server for an object without changing the cache: a save has pending
 *   changes on the cached object (task 1087, docs/chromite/swing-table-designer.md "저장할 테이블을 서버에 묻기").
 * - 2026-12-28 Chromite: {@link #isSameOnServer} doesn't take a driver that can't find an object by its name for a missing
 *   object: it looks in the whole list too, and an object of another list can't be asked for. Otherwise every change of such an
 *   object would be refused (task 1093, docs/chromite/swing-explorer-object-actions.md "바꿀 테이블을 서버에 묻기").
 * - 2026-12-28 Chromite: a name that is not in the list is read if the caller allows it ({@link #readMissingObject}; task 1011,
 *   docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과").
 * - 2026-12-28 Chromite: {@link #getServerId}: a driver can give the number of its objects to {@link #isSameOnServer} only
 *   (Oracle, task 1111, the same document).
 */
public abstract class JDBCStructLookupCache<OWNER extends DBSObject, OBJECT extends DBSObject, CHILD extends DBSObject>
    extends JDBCStructCache<OWNER, OBJECT, CHILD>
    implements JDBCObjectLookup<OWNER, OBJECT>
{
    /**
     * From this many objects on, one read of the whole list replaces a read of each object ({@link #findNotSameOnServer}).
     */
    private static final int MIN_OBJECTS_FOR_LIST = 10;

    private final Set<String> missingNames = new HashSet<>();

    public JDBCStructLookupCache(Object objectNameColumn) {
        super(objectNameColumn);
    }

    @Override
    public OBJECT getObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @NotNull String name)
        throws DBException
    {
        OBJECT cachedObject = getCachedObject(name);
        if (cachedObject != null || monitor.isForceCacheUsage()) {
            return cachedObject;
        }
        if (owner.getDataSource() == null || !owner.getDataSource().getContainer().isConnected()) {
            return null;
        }
        if (isFullyCached() || missingNames.contains(name)) {
            return readMissingObject(monitor, owner, name, limited -> reloadObject(limited, owner, null, name));
        }
        // Now cache just one object
        OBJECT object = reloadObject(monitor, owner, null, name);
        if (object != null) {
            cacheObject(object);
        } else {
            // Not found!
            missingNames.add(name);
            setObjectMissing(monitor, name);
        }
        return object;
    }

    /**
     * Reads the object again.
     *
     * @return the cached object with the state read again, or null if the server no longer has it (it is removed from the cache)
     */
    @Nullable
    public OBJECT refreshObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @NotNull OBJECT oldObject)
        throws DBException
    {
        String objectName = oldObject.getName();
        if (oldObject instanceof DBPNamedObject2 no && !oldObject.getDataSource().getSQLDialect().isObjectNamePlain()
            && DBUtils.isQuotedIdentifier(oldObject.getDataSource(), objectName)) {
            // Remove quotes in object name. Quotes are allowed only for a new (not-yet-persisted) objects
            // https://github.com/dbeaver/dbeaver/issues/20383
            objectName = DBUtils.getUnQuotedIdentifier(oldObject.getDataSource(), objectName);
            no.setName(objectName);
        }
        OBJECT object = oldObject;
        if (!isFullyCached() && !isCached(oldObject)) {
            // The cache was cleared since the object was read
            String cacheName = getObjectName(oldObject);
            OBJECT cachedObject = getCachedObject(cacheName);
            this.loadObjects(monitor, owner);
            object = getCachedObject(cacheName);
            if (object == null || object != cachedObject) {
                return object;
            }
        }
        OBJECT newObject = this.reloadObject(monitor, owner, object, null);
        if (isChildrenCached(object)) {
            clearChildrenCache(object);
        }
        if (newObject != null) {
            deepCopyCachedObject(newObject, object);
        } else {
            removeObject(object, false);
            return null;
        }
        return object;
    }


    /**
     * Whether the object the server has now under a name is the one that was read: the same id where the objects have one
     * ({@link #getServerId}: SQL Server, PostgreSQL, Oracle). Elsewhere the server tells nothing that survives an ALTER, so
     * an object that still has all the given children counts as the same, and so does one whose children can't be read. The
     * cache stays as it is.
     *
     * @param object     the object as it was read
     * @param name       its name on the server, which a pending rename has already changed in the object
     * @param childNames names of the children it was read with; none if they were not read
     */
    public boolean isSameOnServer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OWNER owner,
        @NotNull OBJECT object,
        @NotNull String name,
        @NotNull Collection<String> childNames
    ) throws DBException {
        // With the object the lookup can tell its kind: a materialized view of Oracle and its table have the same name
        OBJECT current = name.equals(object.getName())
            ? reloadObject(monitor, owner, object, null)
            : reloadObject(monitor, owner, null, name);
        if (current == null) {
            // The name goes as a pattern to some drivers, which may not take the escaped one
            current = findInList(monitor, owner, Map.of(name, object)).get(name);
        }
        return current == null ? !isCached(object) : isSame(monitor, owner, object, current, childNames);
    }

    /**
     * {@link #isSameOnServer} for objects without a pending rename; the list is read only once for many.
     *
     * @param objects the objects as they were read, with the names of the children they were read with
     * @return the first object that is another one or gone on the server; null if all are the same
     */
    @Nullable
    public OBJECT findNotSameOnServer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OWNER owner,
        @NotNull Map<OBJECT, ? extends Collection<String>> objects
    ) throws DBException {
        Map<String, OBJECT> currentObjects = Map.of();
        if (objects.size() >= MIN_OBJECTS_FOR_LIST) {
            Map<String, OBJECT> objectsByName = new HashMap<>();
            for (OBJECT object : objects.keySet()) {
                objectsByName.put(object.getName(), object);
            }
            currentObjects = findInList(monitor, owner, objectsByName);
        }
        for (Map.Entry<OBJECT, ? extends Collection<String>> entry : objects.entrySet()) {
            OBJECT object = entry.getKey();
            OBJECT current = currentObjects.get(object.getName());
            // The list may leave it out (an object filter)
            if (!(current == null
                ? isSameOnServer(monitor, owner, object, object.getName(), entry.getValue())
                : isSame(monitor, owner, object, current, entry.getValue()))) {
                return object;
            }
        }
        return null;
    }

    private boolean isSame(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OWNER owner,
        @NotNull OBJECT object,
        @NotNull OBJECT current,
        @NotNull Collection<String> childNames
    ) throws DBException {
        if (getServerId(object) != 0 && getServerId(current) != 0) {
            return getServerId(object) == getServerId(current);
        }
        if (childNames.isEmpty()) {
            return true;
        }
        Set<String> currentNames = new HashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Read children of '" + current.getName() + "'");
             JDBCStatement dbStat = prepareChildrenStatement(session, owner, current)) {
            dbStat.executeStatement();
            try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                while (dbResult != null && dbResult.next()) {
                    CHILD child = fetchChild(session, owner, current, dbResult);
                    if (child != null) {
                        currentNames.add(child.getName());
                    }
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException("Error loading object metadata from database", ex, owner.getDataSource());
        }
        return currentNames.isEmpty() || currentNames.containsAll(childNames);
    }

    /**
     * The number the server keeps for the object through an ALTER and a rename; 0 if it has none or it was not read.
     */
    protected long getServerId(@NotNull OBJECT object) {
        return object instanceof DBPObjectWithLongId numbered ? numbered.getObjectId() : 0;
    }

    /**
     * Reads the whole list for the objects with exactly these names; of several (temporary tables of other sessions) the one
     * with the id of the given object.
     */
    @NotNull
    private Map<String, OBJECT> findInList(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OWNER owner,
        @NotNull Map<String, OBJECT> objectsByName
    ) throws DBException {
        Map<String, OBJECT> found = new HashMap<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Look for objects in " + owner.getName());
             JDBCStatement dbStat = prepareLookupStatement(session, owner, null, null)) {
            dbStat.executeStatement();
            try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                while (dbResult != null && dbResult.next()) {
                    OBJECT current = fetchObject(session, owner, dbResult);
                    OBJECT object = current == null ? null : objectsByName.get(current.getName());
                    if (object != null && (!found.containsKey(current.getName())
                        || getServerId(object) != 0 && getServerId(object) == getServerId(current))) {
                        found.put(current.getName(), current);
                    }
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException("Error loading object metadata from database", ex, owner.getDataSource());
        }
        return found;
    }

    protected OBJECT reloadObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @Nullable OBJECT object, @Nullable String objectName)
        throws DBException
    {
        if (monitor.isForceCacheUsage()) {
            return null;
        }
        DBPDataSource dataSource = owner.getDataSource();
        if (dataSource == null) {
            throw new DBException(ModelMessages.error_not_connected_to_database);
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner,
            object == null ?
                "Load object '" + objectName + "' from " + owner.getName() :
                "Reload object '" + object + "' from " + owner.getName()))
        {
            beforeCacheLoading(session, owner);
            try (JDBCStatement dbStat = prepareLookupStatement(session, owner, object, objectName)) {
                dbStat.setFetchSize(1);
                JDBCLimitedReadMonitor.limit(monitor, dbStat);
                dbStat.executeStatement();
                JDBCResultSet dbResult = dbStat.getResultSet();
                if (dbResult != null) {
                    try {
                        // There could be multiple objects with the name (e.g. in different case)
                        String checkName = object != null ? object.getName() : objectName;
                        OBJECT firstFoundObject = null;
                        while (dbResult.next()) {
                            OBJECT remoteObject = fetchObject(session, owner, dbResult);
                            if (remoteObject != null && isValidObject(monitor, owner, remoteObject)) {
                                if (remoteObject.getName().equals(checkName)) {
                                    return remoteObject;
                                } else if (firstFoundObject == null && remoteObject.getName().equalsIgnoreCase(checkName)) {
                                    firstFoundObject = remoteObject;
                                }
                            }
                        }
                        // The server itself found the name in another case where the list ignores the case (SQL Server)
                        return dataSource.getSQLDialect().useCaseInsensitiveNameLookup()
                            || !caseSensitive && monitor instanceof JDBCLimitedReadMonitor ? firstFoundObject : null;
                    } finally {
                        dbResult.close();
                    }
                }
                return null;
            } finally {
                afterCacheLoading(session, owner);
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException("Error loading object metadata from database", ex, dataSource);
        }
    }

    @NotNull
    @Override
    protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OWNER owner)
        throws SQLException
    {
        return prepareLookupStatement(session, owner, null, null);
    }

    @Override
    public void setCache(@NotNull List<OBJECT> objects) {
        super.setCache(objects);
        this.missingNames.clear();
    }

    @Override
    public void clearCache() {
        super.clearCache();
        this.missingNames.clear();
    }

}
