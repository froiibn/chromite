/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.impl.data.ExecuteBatchWithInsertRequests;
import com.seizia.chromite.model.impl.data.ExecuteBatchWithMultipleInsert;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTable;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableColumn;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSManipulationType;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.IntPredicate;

/**
 * MySQLTable base
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: {@link #getDependencies}: "종속성" 폴더의 두 묶음 (앱 변경 400 P16, {@link SQLServerDependency})
 * - 2026-12-22 Chromite: 확장 속성 문장의 수준 1 종류를 개체가 알림({@link #getExtendedPropertyLevelType}). 전에는 뷰와 뷰의 열도
 *   {@code 'Table'}이라 뷰의 확장 속성 추가·변경·삭제가 15135 오류였다 (결함 685, docs/chromite/model-fixes.md "SQL Server 뷰의 확장 속성")
 * - 2026-12-26 Chromite: {@link #readAttributeKeys}: 열 목록을 보일 때 기본 키의 열 번호를 읽음. 열 아이콘이 쓴다
 *   (작업 757, docs/chromite/column-key-icons.md)
 * - 2026-12-28 Chromite: {@link #insertData}: 트리거가 있는 테이블과 뷰에는 답을 모두 읽는 요청으로 넣음. 드라이버의 일괄 처리는 트리거의 결과 뒤에 온 오류를
 *   알리지 않아, 거절된 행이 없는데도 성공으로 끝났다 (작업 959, docs/chromite/swing-data-transfer.md "트리거가 결과를 내는 테이블")
 * - 2026-12-29 Chromite: 옮기는 행의 identity가 NULL이면 그 행을 넣는 동안 IDENTITY_INSERT를 끔({@link #switchIdentityInsert}). 서버가 거절해 작업 전체가
 *   실패했다 (작업 1228, docs/chromite/swing-data-transfer.md "여러 행 INSERT와 NULL")
 * - 2026-12-29 Chromite: 인덱스와 힙의 옵션({@link #getIndexOptions}) (작업 1064, docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션")
 * - 2027-01-02 Chromite: {@link #isIdentity}: 계산 열과 rowversion 열은 identity가 아님. identity 없는 테이블에도 IDENTITY_INSERT를 켜 모든 행이 8106으로
 *   실패했다 (작업 1355, docs/chromite/swing-data-transfer.md "rowversion의 복사")
 * - 2027-01-02 Chromite: 혼자 새로 고치기 전에 스키마의 id를 다시 읽음({@link SQLServerSchema#refreshForObject}). 지우고 다시 만든 스키마의 옛 id가
 *   다른 스키마의 것이면 그 스키마의 테이블이 되었다 (작업 1084, docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public abstract class SQLServerTableBase extends JDBCTable<SQLServerDataSource, SQLServerSchema>
    implements SQLServerObject, SQLServerExtendedPropertyOwner, DBPNamedObject2, DBPRefreshableObject, DBSObjectWithScript, DBPScriptObjectExt2, DBPSystemObject, DBSDataManipulatorExt, DBSDescriptionEditable,
    DBSAttributeKeyReader
{
    private static final Log log = Log.getLog(SQLServerTableBase.class);
    // The server takes 2100, and the call that runs a prepared statement needs some of them itself
    private static final int MAX_REQUEST_PARAMETERS = 2000;

    private long objectId;
    private String type;
    private String typeDescription;
    private Date createDate;
    private Date lastUpdate;
    private String description;
    protected Long rowCount;
    // Column ids of the primary key, null until read
    @Nullable
    private volatile Set<Long> primaryKeyColumns;

    private final SQLServerExtendedPropertyCache extendedPropertyCache = new SQLServerExtendedPropertyCache();
    // Of the indexes and the heap (0), by index id; read for the first DDL or compare and kept until a refresh
    private transient volatile Map<Long, SQLServerIndexOptions> indexOptions;

    protected SQLServerTableBase(SQLServerSchema schema)
    {
        super(schema, false);
    }

    // Copy constructor
    protected SQLServerTableBase(DBRProgressMonitor monitor, SQLServerSchema catalog, SQLServerTableBase source) throws DBException {
        super(catalog, source, false);
    }

    protected SQLServerTableBase(
        @NotNull SQLServerSchema catalog,
        @NotNull ResultSet dbResult,
        @NotNull String name)
    {
        super(catalog, name, true);

        this.objectId = JDBCUtils.safeGetLong(dbResult, "object_id");
        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.type = JDBCUtils.safeGetStringTrimmed(dbResult, "type");
        this.typeDescription = JDBCUtils.safeGetString(dbResult, "type_desc");
        this.createDate = JDBCUtils.safeGetTimestamp(dbResult, "create_date");
        this.lastUpdate = JDBCUtils.safeGetTimestamp(dbResult, "modify_date");
    }

    @Override
    @NotNull
    public SQLServerDatabase getDatabase() {
        return getSchema().getDatabase();
    }

    public SQLServerSchema getSchema() {
        return getContainer();
    }

    @Override
    public JDBCStructCache<SQLServerSchema, ? extends JDBCTable, ? extends JDBCTableColumn> getCache()
    {
        return getContainer().getTableCache();
    }

    @Override
    @Property(viewable = false, editable = false, order = 5)
    public long getObjectId() {
        return objectId;
    }

    public String getType() {
        return type;
    }

    @Property(viewable = true, order = 6)
    public String getTypeDescription() {
        return typeDescription;
    }

    @Property(viewable = true, order = 7)
    public Date getCreateDate() {
        return createDate;
    }

    @Property(viewable = true, order = 8)
    public Date getLastUpdate() {
        return lastUpdate;
    }

    @Override
    public boolean isSystem() {
        return SQLServerObjectType.S.name().equals(type);
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return description;
    }

    @Override
    public void setDescription(@Nullable String description) {
        this.description = description;
    }

    @Override
    public List<SQLServerTableColumn> getAttributes(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        List<SQLServerTableColumn> childColumns = getContainer().getTableCache().getChildren(monitor, getContainer(), this);
        if (childColumns == null) {
            return Collections.emptyList();
        }
        List<SQLServerTableColumn> columns = new ArrayList<>(childColumns);
        columns.sort(DBUtils.orderComparator());
        return columns;
    }

    @Override
    public SQLServerTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull String attributeName)
        throws DBException
    {
        return getContainer().getTableCache().getChild(monitor, getContainer(), this, attributeName);
    }

    public SQLServerTableColumn getAttribute(@NotNull DBRProgressMonitor monitor, @NotNull long columnId)
        throws DBException
    {
        for (SQLServerTableColumn col : getAttributes(monitor)) {
            if (col.getObjectId() == columnId) {
                return col;
            }
        }
        log.error("Column '" + columnId + "' not found in table '" + getFullyQualifiedName(DBPEvaluationContext.DML) + "'");
        return null;
    }

    @Override
    @Association
    public Collection<SQLServerTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        return this.getContainer().getIndexCache().getObjects(monitor, getSchema(), this);
    }

    /**
     * The options of an index of the table or view, or of its heap (index id 0). Null when it has no such index, for the
     * heap of a memory-optimized table, and on Babelfish and Synapse. An index made since the options were read is looked for once more.
     */
    @Nullable
    public SQLServerIndexOptions getIndexOptions(@NotNull DBRProgressMonitor monitor, long indexId) throws DBException {
        Map<Long, SQLServerIndexOptions> options = indexOptions;
        if (options == null || indexId != 0 && !options.containsKey(indexId)) {
            options = getContainer().readIndexOptions(monitor, this);
            indexOptions = options;
        }
        return options.get(indexId);
    }

    /**
     * Options that were read with those of the schema's other tables; an earlier reading stays.
     */
    void cacheIndexOptions(@NotNull Map<Long, SQLServerIndexOptions> options) {
        if (indexOptions == null) {
            indexOptions = options;
        }
    }

    /**
     * Forgets the options after an index or key was dropped: the table can be a heap now, and the server uses the id again.
     */
    void resetIndexOptions() {
        indexOptions = null;
    }

    /**
     * The two groups of the Dependencies folder (what the table or view uses, what uses it).
     */
    @Association
    public List<SQLServerDependencyGroup> getDependencies(DBRProgressMonitor monitor) {
        return SQLServerDependencyGroup.of(this);
    }

    public SQLServerTableIndex getIndex(DBRProgressMonitor monitor, long indexId) throws DBException {
        for (SQLServerTableIndex index : getIndexes(monitor)) {
            if (index.getObjectId() == indexId) {
                return index;
            }
        }
        log.error("Index '" + indexId + "' not found in table '" + getFullyQualifiedName(DBPEvaluationContext.DML) + "'");
        return null;
    }

    public SQLServerTableIndex getIndex(DBRProgressMonitor monitor, String name) throws DBException {
        for (SQLServerTableIndex index : getIndexes(monitor)) {
            if (CommonUtils.equalObjects(name, index.getName())) {
                return index;
            }
        }
        log.error("Index '" + name + "' not found in table '" + getFullyQualifiedName(DBPEvaluationContext.DML) + "'");
        return null;
    }

    @Property(category = DBConstants.CAT_STATISTICS, viewable = false, expensive = true, order = 23)
    public Long getRowCount(DBRProgressMonitor monitor) throws DBCException
    {
        if (rowCount != null || !isPersisted()) {
            return rowCount;
        }
        // Query row count
        try (DBCSession session = DBUtils.openMetaSession(monitor, this, "Read row count")) {
            rowCount = countData(new AbstractExecutionSource(this, session.getExecutionContext(), this), session, null, DBSDataContainer.FLAG_NONE);
        } catch (DBException e) {
            log.debug("Can't fetch row count", e);
        }
        if (rowCount == null) {
            rowCount = -1L;
        }
        return rowCount;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        if (!SQLServerUtils.supportsCrossDatabaseQueries(getDataSource())) {
            // Older Azure doesn't support database name in queries
            return DBUtils.getFullQualifiedName(getDataSource(),
                getSchema(),
                this);
        }
        if (isView() && context == DBPEvaluationContext.DDL) {
            return DBUtils.getFullQualifiedName(getDataSource(),
                getSchema(),
                this);
        } else {
            return DBUtils.getFullQualifiedName(getDataSource(),
                getDatabase(),
                getSchema(),
                this);
        }
    }

    ////////////////////////////////////////////////////////
    // Data manipulation handler

    @NotNull
    @Override
    public ExecuteBatch insertData(
        @NotNull DBCSession session,
        @NotNull DBSAttributeBase[] attributes,
        @Nullable DBDDataReceiver keysReceiver,
        @NotNull DBCExecutionSource source,
        @NotNull Map<String, Object> options
    ) throws DBCException {
        ExecuteBatch batch = super.insertData(session, attributes, keysReceiver, source, options);
        if (batch instanceof ExecuteBatchWithMultipleInsert) {
            return new ExecuteBatchWithMultipleInsert(attributes, keysReceiver, true, session, source, this) {
                @Override
                protected void beforeInsert(@NotNull DBCSession session, @NotNull Object[] firstRow) throws DBCException {
                    switchIdentityInsert(session, attributes, i -> isLeftOut(i, firstRow[i]));
                }
            };
        }
        if (keysReceiver != null
            || !SQLServerUtils.isDriverSqlServer(getDataSource().getContainer().getDriver())
        ) {
            return batch;
        }
        return new ExecuteBatchWithInsertRequests(attributes, session, source, this, MAX_REQUEST_PARAMETERS) {
            private Boolean triggered;

            @Override
            protected boolean isBatchUnsafe(@NotNull DBCSession session) {
                if (triggered == null) {
                    triggered = mayRunTriggers((JDBCSession) session);
                }
                return triggered;
            }

            @Override
            protected void beforeInsert(@NotNull DBCSession session, @NotNull Object[] firstRow) throws DBCException {
                switchIdentityInsert(session, attributes, i -> isLeftOut(i, firstRow[i]));
            }
        };
    }

    /**
     * Asks the server: the triggers read before may be out of date. A login that may insert sees them.
     *
     * @return true also when the server does not tell
     */
    private boolean mayRunTriggers(@NotNull JDBCSession session) {
        if (isView()) {
            // Triggers of the tables under it run too, and nothing of the view tells that
            return true;
        }
        try {
            Number triggers = JDBCUtils.queryObject(
                session,
                "SELECT (SELECT COUNT(*) FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "triggers") +
                    " t WHERE t.parent_id=o.object_id AND t.is_disabled=0) FROM " +
                    SQLServerUtils.getSystemTableName(getDatabase(), "all_objects") + " o WHERE o.object_id=?",
                getObjectId());
            return triggers == null || triggers.intValue() > 0;
        } catch (SQLException e) {
            log.debug("Can't read the triggers of " + getName(), e);
            return true;
        }
    }

    @Override
    public void beforeDataChange(@NotNull DBCSession session, @NotNull DBSManipulationType type, @NotNull DBSAttributeBase[] attributes, @NotNull DBCExecutionSource source) throws DBCException {
        if (hasIdentityInsert(type, attributes)) {
            enableIdentityInsert(session, true);
            if (session.getExecutionContext() instanceof SQLServerExecutionContext context) {
                context.setIdentityInsert(new SQLServerExecutionContext.IdentityInsert(this, true));
            }
        }
    }

    @Override
    public void afterDataChange(@NotNull DBCSession session, @NotNull DBSManipulationType type, @NotNull DBSAttributeBase[] attributes, @NotNull DBCExecutionSource source) throws DBCException {
        if (hasIdentityInsert(type, attributes)) {
            if (session.getExecutionContext() instanceof SQLServerExecutionContext context) {
                context.setIdentityInsert(null);
            }
            enableIdentityInsert(session, false);
        }
    }

    /**
     * While rows are loaded with their identity values, turns IDENTITY_INSERT off for the rows without one: with it the
     * server refuses an INSERT that leaves the identity to it.
     *
     * @param leftOut whether the next INSERT is without the attribute of this index
     */
    private void switchIdentityInsert(@NotNull DBCSession session, @NotNull DBSAttributeBase[] attributes, @NotNull IntPredicate leftOut)
        throws DBCException {
        if (!(session.getExecutionContext() instanceof SQLServerExecutionContext context)
            || !(context.getIdentityInsert() instanceof SQLServerExecutionContext.IdentityInsert(var table, var on)) || table != this
        ) {
            return;
        }
        for (int i = 0; i < attributes.length; i++) {
            if (isIdentity(attributes[i])) {
                if (on == leftOut.test(i)) {
                    enableIdentityInsert(session, !on);
                    context.setIdentityInsert(new SQLServerExecutionContext.IdentityInsert(this, !on));
                }
                return;
            }
        }
    }

    private void enableIdentityInsert(DBCSession session, boolean enable) throws DBCException {
        try {
            JDBCUtils.executeStatement(
                (JDBCSession)session,
                "SET IDENTITY_INSERT " + getFullyQualifiedName(DBPEvaluationContext.DML) + " " + (enable ? " ON" : "OFF"));
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    private boolean hasIdentityInsert(@NotNull DBSManipulationType type, @NotNull DBSAttributeBase[] attributes) {
        if (type == DBSManipulationType.INSERT) {
            for (DBSAttributeBase attr : attributes) {
                if (isIdentity(attr)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isIdentity(@NotNull DBSAttributeBase attribute) {
        // isAutoGenerated() of a table column is also true for computed and rowversion columns
        return attribute instanceof SQLServerTableColumn column ? column.isIdentity() : attribute.isAutoGenerated();
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        rowCount = null;
        primaryKeyColumns = null;
        if (supportsTriggers()) {
            getContainer().getTriggerCache().clearChildrenOf(this);
        }
        extendedPropertyCache.clearCache();
        indexOptions = null;
        if (!getContainer().refreshForObject(monitor)) {
            return null;
        }
        return getContainer().getTableCache().refreshObject(monitor, getContainer(), this);
    }

    @Override
    public void readAttributeKeys(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (isView() || !isPersisted() || primaryKeyColumns != null) {
            return;
        }
        // Not through the key cache: it reads the table's indexes with the keys
        Set<Long> columns = new HashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read primary key columns")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT ic.column_id FROM " + SQLServerUtils.getSystemTableName(getDatabase(), "indexes") + " i" +
                    "\nJOIN " + SQLServerUtils.getSystemTableName(getDatabase(), "index_columns") + " ic" +
                    " ON ic.object_id=i.object_id AND ic.index_id=i.index_id" +
                    "\nWHERE i.object_id=? AND i.is_primary_key=1")
            ) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        columns.add(dbResult.getLong(1));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
        primaryKeyColumns = columns;
    }

    /**
     * Column ids of the primary key, or null if {@link #readAttributeKeys} has not read them.
     */
    @Nullable
    Set<Long> getPrimaryKeyColumns() {
        return primaryKeyColumns;
    }

    abstract boolean supportsTriggers();

    /**
     * Returns true only in case the table is a table and has clustered columnstore index
     */
    boolean isClustered(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (isView()) {
            return false;
        }
        Collection<SQLServerTableIndex> indexes = getIndexes(monitor);
        if (!CommonUtils.isEmpty(indexes)) {
            for (SQLServerTableIndex index : indexes) {
                if (index.getIndexType() == DBSIndexType.CLUSTERED && index.isColumnStore()) {
                    return true;
                }
            }
        }
        return false;
    }

    @NotNull
    @Association
    public List<SQLServerTableTrigger> getTriggers(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!supportsTriggers()) {
            return Collections.emptyList();
        }
        SQLServerSchema schema = getSchema();
        List<SQLServerTableTrigger> triggers = new ArrayList<>();
        for (SQLServerTableTrigger trigger: schema.getTriggerCache().getAllObjects(monitor, schema)) {
            if (this == trigger.getTable()) {
                triggers.add(trigger);
            }
        }
        return triggers;
    }

    //////////////////////////////////////////////////
    // Extended Properties

    @Association
    @NotNull
    public Collection<SQLServerExtendedProperty> getExtendedProperties(@NotNull DBRProgressMonitor monitor) throws DBException {
        return extendedPropertyCache.getAllObjects(monitor, this);
    }

    @Override
    public long getMajorObjectId() {
        return getObjectId();
    }

    @Override
    public long getMinorObjectId() {
        return 0;
    }

    @Override
    public Pair<String, SQLServerObject> getExtendedPropertyObject(@NotNull DBRProgressMonitor monitor, int level) {
        switch (level) {
            case 0:
                return new Pair<>("Schema", getSchema());
            case 1:
                return new Pair<>(getExtendedPropertyLevelType(), this);
            default:
                return null;
        }
    }

    /**
     * The object's type at level 1 of {@code sp_addextendedproperty}, {@code sp_updateextendedproperty} and
     * {@code sp_dropextendedproperty}, for itself and for its columns at level 2: the server refuses an object named with
     * another kind's type (Msg 15135), so each kind answers its own.
     */
    @NotNull
    String getExtendedPropertyLevelType() {
        return "Table";
    }

    @NotNull
    @Override
    public SQLServerObjectClass getExtendedPropertyObjectClass() {
        return SQLServerObjectClass.OBJECT_OR_COLUMN;
    }

    @NotNull
    @Override
    public SQLServerExtendedPropertyCache getExtendedPropertyCache() {
        return extendedPropertyCache;
    }
}
