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
import java.util.HashSet;
import java.util.List;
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
 */
public abstract class JDBCStructLookupCache<OWNER extends DBSObject, OBJECT extends DBSObject, CHILD extends DBSObject>
    extends JDBCStructCache<OWNER, OBJECT, CHILD>
    implements JDBCObjectLookup<OWNER, OBJECT>
{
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
        if (isFullyCached() || owner.getDataSource() == null || !owner.getDataSource().getContainer().isConnected() || missingNames.contains(name)) {
            return null;
        }
        // Now cache just one object
        OBJECT object = reloadObject(monitor, owner, null, name);
        if (object != null) {
            cacheObject(object);
        } else {
            // Not found!
            missingNames.add(name);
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
     * (SQL Server, PostgreSQL). Elsewhere the server tells nothing that survives an ALTER, so an object that still has all
     * the given children counts as the same. The cache stays as it is.
     *
     * @param object     the object as it was read
     * @param name       its name on the server, which a pending rename has already changed in the object
     * @param childNames names of the children it was read with
     */
    public boolean isSameOnServer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OWNER owner,
        @NotNull OBJECT object,
        @NotNull String name,
        @NotNull Collection<String> childNames
    ) throws DBException {
        OBJECT current = reloadObject(monitor, owner, null, name);
        if (current == null) {
            return false;
        }
        if (object instanceof DBPObjectWithLongId oldId && current instanceof DBPObjectWithLongId newId && oldId.getObjectId() != 0) {
            return oldId.getObjectId() == newId.getObjectId();
        }
        Set<String> currentNames = new HashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Read children of '" + name + "'");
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
        return currentNames.containsAll(childNames);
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
                        return dataSource.getSQLDialect().useCaseInsensitiveNameLookup() ? firstFoundObject : null;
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
