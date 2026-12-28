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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Object lookup cache
 * <p>
 * 설계: {@link #refreshObject} keeps the cached instance (other objects and navigator nodes hold it) and copies the object
 * read again into it. An object the server no longer has is removed from the cache and the refresh gives null, which
 * callers take as "gone" ({@code DBPRefreshableObject.refreshObject}: the navigator removes the object's nodes). An object that
 * was read before the cache was cleared is no longer in it: the list is read then, and the object of that name is given.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: a refresh that finds the object gone gives null; it gave the removed instance back, so the navigator
 *   kept the node of an object dropped by another connection (defect 512, docs/chromite/navigator-refresh-dropped-object.md).
 * - 2026-12-28 Chromite: a refresh reads the object again also when the list was never read as a whole. It read the list, and
 *   the merge kept the cached object as it was, so the first refresh changed nothing (task 982, the same document).
 * - 2026-12-28 Chromite: an object from before the cache was cleared is found by its unique name, which is the key of the cache.
 *   By its name alone a PostgreSQL routine looked like a dropped one (task 986, the same document).
 * - 2026-12-28 Chromite: a name that is not in the list is read if the caller allows it ({@link #readMissingObject}; task 1011,
 *   docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과").
 */
public abstract class JDBCObjectLookupCache<OWNER extends DBSObject, OBJECT extends DBSObject>
    extends JDBCObjectCache<OWNER, OBJECT> implements JDBCObjectLookup<OWNER, OBJECT>
{
    private static final Log log = Log.getLog(JDBCObjectLookupCache.class);

    private final Set<String> missingNames = new HashSet<>();

    protected JDBCObjectLookupCache() {
    }

    @Override
    public OBJECT getObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @NotNull String name)
        throws DBException
    {
        OBJECT cachedObject = getCachedObject(name);
        if (cachedObject != null) {
            return cachedObject;
        }
        if (monitor == null) {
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
        if (newObject != null) {
            deepCopyCachedObject(newObject, object);
        } else {
            removeObject(object, false);
            return null;
        }
        return object;
    }

    protected OBJECT reloadObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @Nullable OBJECT object, @Nullable String objectName)
        throws DBException
    {
        if (DBWorkbench.getPlatform().isUnitTestMode()) {
            log.debug("[TEST] Skip lookup cache read in test mode");
            return object;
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
            try (JDBCStatement dbStat = prepareLookupStatement(session, owner, object, objectName)) {
                dbStat.setFetchSize(1);
                JDBCLimitedReadMonitor.limit(monitor, dbStat);
                dbStat.executeStatement();
                JDBCResultSet dbResult = dbStat.getResultSet();
                if (dbResult != null) {
                    try {
                        if (dbResult.next()) {
                            return fetchObject(session, owner, dbResult);
                        }
                    } finally {
                        dbResult.close();
                    }
                }
                return null;
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, dataSource);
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
