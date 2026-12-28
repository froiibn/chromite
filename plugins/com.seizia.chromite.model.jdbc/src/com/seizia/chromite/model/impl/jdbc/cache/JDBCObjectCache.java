/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.AbstractObjectCache;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Various objects cache.
 * Simple cache which may read objects from database and keep them.
 *
 * 변경 이력:
 * - 2026-11-12 Chromite: {@link #getObjectReadingNew}(서버가 알려 준 현재 DB·스키마가 캐시에 없으면 목록을 다시 읽음): 다른 세션이 만든
 *   DB로 USE 하면 쿼리 창의 DB 선택이 "&lt; N/A &gt;"가 되던 것(앱 변경 #79, docs/chromite/swing-sql-editor-session-ui.md "캐시에 없는 현재 DB")
 * - 2026-11-12 Chromite: 다시 읽어도 없는 이름은 캐시를 비우거나 다른 이름을 물을 때까지 다시 읽지 않음: 필터로 숨긴 DB 등에서 쿼리 창의 실행마다
 *   목록 전체를 읽었다(#79 검토 후속, 같은 문서 "다시 읽어도 없는 이름")
 * - 2026-11-12 Chromite: {@link #getObjectReadingNew}는 아직 읽지 않은 목록을 처음 읽지 않음. 메타데이터 세션이 서버 버전을 읽기 전에
 *   열리며 SQL Server DB 목록을 읽어 현재 DB의 스키마 ID가 0이 되었고, 새로 고침 전까지 그 스키마의 테이블을 찾지 못했다
 *   (앱 변경 #107, 같은 문서 "서버 버전을 읽기 전의 목록")
 * - 2026-12-28 Chromite: {@link #isCached}: 새로 고칠 개체가 캐시에 있는 그것인지 앎 (작업 982,
 *   docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-28 Chromite: {@link #readMissingObject}: 다른 연결이 목록을 읽은 뒤에 만든 개체를 이름으로 읽어 목록에 넣음. 그 테이블의 쿼리 결과를
 *   편집할 수 없었다 (작업 1011, docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과")
 * - 2026-12-29 Chromite: {@link #isReadAgainForMissingObject}: 이름 하나를 읽을 줄 모르는 짧은 목록(데이터베이스, 스키마)은 그때 목록을 다시
 *   읽음. 새 데이터베이스의 테이블은 여전히 편집할 수 없었다 (작업 1183, 같은 문서)
 */
public abstract class JDBCObjectCache<OWNER extends DBSObject, OBJECT extends DBSObject> extends AbstractObjectCache<OWNER, OBJECT>
{
    private static final int DEFAULT_MAX_CACHE_SIZE = 1000000;

    private static final long READ_AGAIN_AFTER_NANOS = TimeUnit.MINUTES.toNanos(1);

    private static final Log log = Log.getLog(JDBCObjectCache.class);

    // Maximum number of objects in cache
    private int maximumCacheSize = DEFAULT_MAX_CACHE_SIZE;
    // The name getObjectReadingNew read the list for without finding it: not read again for it until the cache is cleared
    // or another name is asked for (the query windows ask after every run)
    @Nullable
    private volatile String missingAfterReading;
    // The names readMissingObject asked for in vain, with the time
    private final Map<String, Long> unreadNames = new ConcurrentHashMap<>();
    private final Object readAgainSync = new Object();

    protected JDBCObjectCache() {
    }

    public void setMaximumCacheSize(int maximumCacheSize) {
        this.maximumCacheSize = maximumCacheSize;
    }

    @NotNull
    abstract protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OWNER owner)
        throws SQLException;

    @Nullable
    abstract protected OBJECT fetchObject(@NotNull JDBCSession session, @NotNull OWNER owner, @NotNull JDBCResultSet resultSet)
        throws SQLException, DBException;

    @NotNull
    @Override
    public List<OBJECT> getAllObjects(@NotNull DBRProgressMonitor monitor, @Nullable OWNER owner)
        throws DBException
    {
        if (!isFullyCached() && !monitor.isForceCacheUsage()) {
            loadObjects(monitor, owner);
        }
        return getCachedObjects();
    }

    @Override
    public OBJECT getObject(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @NotNull String name)
        throws DBException
    {
        if (!isFullyCached() && !monitor.isForceCacheUsage()) {
            this.loadObjects(monitor, owner);
        }
        OBJECT object = getCachedObject(name);
        if (object != null || !isReadAgainForMissingObject() || !monitor.isMissingObjectReadAllowed()) {
            return object;
        }
        // Two windows that ask for one name at the same time read the list once
        synchronized (readAgainSync) {
            object = getCachedObject(name);
            return object != null ? object : readMissingObject(monitor, owner, name, limited -> readFromList(limited, owner, name));
        }
    }

    /**
     * Whether the list is read again for an object that it doesn't have, see {@link #readMissingObject}. For short lists that
     * can't read one object by its name ({@link JDBCObjectLookupCache} can).
     */
    protected boolean isReadAgainForMissingObject() {
        return false;
    }

    @Nullable
    private OBJECT readFromList(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @NotNull String name) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Load object '" + name + "' from " + owner.getName());
             JDBCStatement dbStat = prepareObjectsStatement(session, owner)
        ) {
            JDBCLimitedReadMonitor.limit(monitor, dbStat);
            dbStat.executeStatement();
            try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                while (dbResult != null && dbResult.next()) {
                    OBJECT object = fetchObject(session, owner, dbResult);
                    if (object != null && isValidObject(monitor, owner, object)
                        && (caseSensitive ? object.getName().equals(name) : object.getName().equalsIgnoreCase(name))
                    ) {
                        return object;
                    }
                }
            }
            return null;
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, owner.getDataSource());
        }
    }

    /**
     * The object of a name the server reports (the session's current database or schema). When the list was read before
     * the object was created (by another session or client), it is read again; the objects read before stay the same
     * instances ({@link #mergeCache}), so the navigator and open editors keep theirs.
     * <p>
     * The list is read again at most once for a name it does not hold either (hidden by an Object Explorer filter, a
     * list of one configured database, a temporary schema the list leaves out): the callers ask after every run of a
     * query window, and each would read the whole list again. Clearing the cache (Refresh, reconnect) or asking for
     * another name allows one more reading.
     * <p>
     * A list not read yet is not read here: there is nothing older to read again, and the first reading belongs to the
     * owner. The callers ask while a session opens, and a data source opens its metadata session inside its own
     * {@code initialize}, before it knows the server version: SQL Server read the database list there and built the
     * current database's schemas with ID 0 (version-dependent column), so their tables were not found until a Refresh.
     *
     * @return the object, or null if the server does not list it either or the list was not read yet
     */
    @Nullable
    public OBJECT getObjectReadingNew(@NotNull DBRProgressMonitor monitor, @NotNull OWNER owner, @NotNull String name)
        throws DBException
    {
        if (!isFullyCached()) {
            return getCachedObject(name);
        }
        OBJECT object = getObject(monitor, owner, name);
        if (object != null || !name.equals(missingAfterReading)) {
            missingAfterReading = null;
        }
        if (object == null && missingAfterReading == null && isFullyCached() && !monitor.isForceCacheUsage()) {
            synchronized (this) {
                setFullCache(false);
                loadObjects(monitor, owner);
            }
            object = getCachedObject(name);
            if (object == null) {
                missingAfterReading = name;
            }
        }
        return object;
    }

    /**
     * Reads an object that the list doesn't have although it was read, or that was looked for before in vain: another
     * connection may have created it since. Only for a caller that allows it ({@link DBRProgressMonitor#isMissingObjectReadAllowed}).
     * <p>
     * The object is a convenience for that caller, so an error is logged and counts as "not found". A name read in vain is not
     * read again for a minute: the same query is often run many times, and a table of a transaction that is still open is there
     * later. Nothing is read in the session of the user ("single connection") while a transaction is or may be open there:
     * PostgreSQL aborts it when a statement fails.
     *
     * @param reader reads the object of the name with the given monitor
     */
    @Nullable
    protected OBJECT readMissingObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull OWNER owner,
        @NotNull String name,
        @NotNull ObjectReader<OBJECT> reader
    ) {
        if (!monitor.isMissingObjectReadAllowed() || monitor.isCanceled()) {
            return null;
        }
        Long unread = unreadNames.get(name);
        if (unread != null && System.nanoTime() - unread < READ_AGAIN_AFTER_NANOS) {
            return null;
        }
        try {
            if (!isReadingHarmless(owner)) {
                return null;
            }
            OBJECT object = reader.read(new JDBCLimitedReadMonitor(monitor));
            if (object != null && (caseSensitive ? object.getName().equals(name) : object.getName().equalsIgnoreCase(name))) {
                return insertObject(object);
            }
        } catch (Exception e) {
            log.warn("Can't read '" + name + "', which is not in the list of " + getCacheName(), e);
        }
        if (!monitor.isCanceled()) {
            setObjectMissing(monitor, name);
        }
        return null;
    }

    /**
     * Remembers that the server was asked for a name in vain on another way than {@link #readMissingObject}, for a caller of it.
     */
    protected void setObjectMissing(@NotNull DBRProgressMonitor monitor, @NotNull String name) {
        if (monitor.isMissingObjectReadAllowed()) {
            unreadNames.put(name, System.nanoTime());
        }
    }

    private boolean isReadingHarmless(@NotNull OWNER owner) throws DBException {
        DBCExecutionContext context = DBUtils.getDefaultContext(owner, true);
        if (context == null) {
            return false;
        }
        if (context != DBUtils.getDefaultContext(owner, false)) {
            return true;
        }
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        return txnManager == null || !txnManager.isSupportsTransactions()
            || txnManager.isAutoCommit() && !QMUtils.isAutoCommitTransactionOpen(context);
    }

    @Override
    public void clearCache() {
        super.clearCache();
        missingAfterReading = null;
        unreadNames.clear();
    }

    @Override
    public void setCache(@NotNull List<OBJECT> objects) {
        super.setCache(objects);
        unreadNames.clear();
    }

    protected synchronized void loadObjects(DBRProgressMonitor monitor, OWNER owner)
        throws DBException
    {
        if (isFullyCached() || monitor.isForceCacheUsage() || monitor.isCanceled()) {
            return;
        }
        if (DBWorkbench.getPlatform().isUnitTestMode()) {
            log.debug("[TEST] Skip cache read in test mode");
            return;
        }

        List<OBJECT> tmpObjectList = new ArrayList<>();

        DBPDataSource dataSource = owner.getDataSource();
        if (dataSource == null) {
            throw new DBException(ModelMessages.error_not_connected_to_database);
        }
        if (owner.isPersisted()) {
            // Load cache from database only for persisted objects
            try {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Load objects from " + DBUtils.getObjectTypeName(owner) + " '" + owner.getName() + "'")) {
                    beforeCacheLoading(session, owner);
                    try (JDBCStatement dbStat = prepareObjectsStatement(session, owner)) {
                        monitor.subTask("Load " + getCacheName());
                        dbStat.setFetchSize(DBConstants.METADATA_FETCH_SIZE);
                        dbStat.executeStatement();
                        try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                            if (dbResult != null) {
                                while (dbResult.next()) {
                                    if (monitor.isCanceled()) {
                                        return;
                                    }

                                    OBJECT object = fetchObject(session, owner, dbResult);
                                    if (object == null || !isValidObject(monitor, owner, object)) {
                                        continue;
                                    }
                                    tmpObjectList.add(object);

                                    // Do not log every object load. This overheats UI in case of long lists
                                    //monitor.subTask(object.getName());
                                    if (tmpObjectList.size() == maximumCacheSize) {
                                        log.warn("Maximum cache size exceeded (" + maximumCacheSize + ") in " + this);
                                        break;
                                    }
                                }
                            }
                        }
                    } finally {
                        afterCacheLoading(session, owner);
                    }
                } catch (SQLException ex) {
                    throw new DBDatabaseException(ex, dataSource);
                } catch (DBException ex) {
                    throw ex;
                } catch (Exception ex) {
                    throw new DBException("Internal driver error", ex);
                }
            } catch (Exception e) {
                if (!handleCacheReadError(e)) {
                    throw e;
                }
            }
        }

        addCustomObjects(monitor, owner, tmpObjectList);

        Comparator<OBJECT> comparator = getListOrderComparator();
        if (comparator != null && !CommonUtils.isEmpty(tmpObjectList)) {
            tmpObjectList.sort(comparator);
        }

        detectCaseSensitivity(owner);
        mergeCache(tmpObjectList);
        this.invalidateObjects(monitor, owner, new CacheIterator());
    }

    public void beforeCacheLoading(@NotNull JDBCSession session, OWNER owner) throws DBException {
        // Do nothing
    }

    public void afterCacheLoading(@NotNull JDBCSession session, OWNER owner) throws DBException {
        // Do nothing
    }

    /**
     * Whether the cache holds this very object, not another one of its name.
     */
    protected boolean isCached(@NotNull OBJECT object) {
        for (OBJECT cachedObject : getCachedObjects()) {
            if (cachedObject == object) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    protected String getCacheName() {
        return getClass().getSimpleName();
    }

    /**
     * Reads one object.
     */
    @FunctionalInterface
    protected interface ObjectReader<OBJECT> {
        @Nullable
        OBJECT read(@NotNull DBRProgressMonitor monitor) throws DBException;
    }

    // Can be implemented to provide custom cache error handler
    protected boolean handleCacheReadError(@NotNull Exception error) {
        return false;
    }

}
