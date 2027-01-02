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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.edit.PostgreTableManagerBase;
import com.seizia.chromite.ext.postgresql.internal.PostgreSQLMessages;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructLookupCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTable;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.MissingObjectReadMonitor;
import com.seizia.chromite.model.runtime.SubTaskProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSProcedureContainer;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * PostgreSchema
 *
 * 설계: 제약 조건 캐시({@link ConstraintCache})는 테이블 제약(기본 키, 고유, 외래 키, 검사, 배제, NOT NULL)만 담는다. 제약 트리거의
 * {@code pg_constraint} 행(contype 't')은 트리거의 것이라 담지 않는다. 그 트리거는 테이블의 트리거 캐시가 읽고 트리거의 DDL
 * ({@code CREATE CONSTRAINT TRIGGER})이 쓴다(pgAdmin과 같다).
 * 루틴 캐시({@link ProceduresCache})는 노드를 새로 고칠 때 루틴을 OID가 아니라 이름과 인자 형식으로 다시 읽는다. 다른 연결이 지우고 다시
 * 만든 루틴은 OID가 바뀌기 때문이다. 그런 루틴이 서버에 없으면 일반 캐시({@code JDBCObjectLookupCache.refreshObject})가 null을 주어
 * 노드가 빠진다.
 * 안의 개체를 포함한 스키마 DDL은 빈 데이터베이스에서 그대로 실행되는 순서로 쓴다: 형식(서로 쓰는 순서대로), 시퀀스, 트리거·규칙·정책을 뺀
 * 테이블, 뷰와 루틴(서버가 기록한 의존 관계 순서), 테이블의 트리거, 테이블과 뷰의 규칙, 테이블의 정책. 트리거는 함수를, 뷰와 SQL 표준 본문의
 * 루틴은 서로를, 규칙의 동작과 정책의 식은 다른 테이블·뷰·함수를 쓰기 때문이다. 서버가 다른 개체와
 * 함께 만드는 개체(배열 형식, 관계의 행 형식, 다중 범위 형식, 범위 생성자 함수, identity·serial 열의 시퀀스)는 쓰지 않는다. 따로 만들면 그
 * 개체와 부딪친다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 제약 트리거의 행을 제약 조건 캐시에서 뺌. 테이블 DDL의 CREATE TABLE 안에 실행되지 않는
 *   {@code CONSTRAINT 이름 TRIGGER ...}가 들어가고, Constraints 폴더에 지울 수 없는 항목이 보였다
 *   (결함 479, docs/chromite/postgresql-table-ddl-constraints.md)
 * - 2026-12-19 Chromite: 루틴 노드의 새로 고침이 이름과 인자 형식으로 다시 읽고 매개변수도 받으며, 없는 루틴은 노드를 뺀다. 옛 OID로 읽어
 *   다른 연결이 다시 만든 루틴을 캐시에서 빼, 노드가 옛 OID로 남아 DDL 탭이 새로 고치라는 오류만 보였다(결함 509,
 *   docs/chromite/postgresql-ddl-after-rename.md)
 * - 2026-12-19 Chromite: 루틴 캐시의 {@code refreshObject}를 지움. 일반 캐시가 서버에 없는 객체에 null을 주게 되어 필요 없다(결함 512,
 *   docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-20 Chromite: 스키마 DDL이 빈 데이터베이스에서 실행되게 함. 독립 복합 형식을 쓰고, 형식을 서로 쓰는 순서로, 트리거를 루틴 뒤에,
 *   뷰와 루틴을 의존 관계 순서로 쓰며, 서버가 함께 만드는 형식·범위 생성자·열의 시퀀스를 뺀다. 첫 테이블의 이름 주석 앞에 줄을 바꾼다(결함 521,
 *   docs/chromite/postgresql-schema-ddl.md)
 * - 2026-12-20 Chromite: 테이블과 뷰의 규칙을 트리거 뒤에 씀. 테이블 DDL 안에서 뒤에 오는 테이블이나 함수를 부르는 규칙이 실패했다. 뷰의 순서는
 *   {@code _RETURN} 규칙(뷰의 질의)만 보고 정한다(결함 525, docs/chromite/postgresql-schema-ddl.md)
 * - 2026-12-20 Chromite: 테이블의 정책을 규칙 뒤에 씀. 테이블 DDL 안에서 뒤에 오는 테이블, 뷰나 함수를 쓰는 정책이 실패했다(결함 526,
 *   docs/chromite/postgresql-schema-ddl.md)
 * - 2026-12-20 Chromite: 열 질의가 열이 serial로 다시 만들 시퀀스({@code serial_seq}: 소유, 기본값 그대로, 이름, serial의 옵션)를 읽음.
 *   열을 serial로 읽는 판단({@link PostgreAttribute#getSerialSequenceId})이 기본값의 이름 모양만 보았다. 카탈로그가 같다고 알려진 서버
 *   형식({@code supportsSerialSequenceCatalog})에서만 읽고, 다른 서버 형식의 열 질의는 그대로다(결함 567,
 *   docs/chromite/postgresql-schema-ddl.md)
 * - 2026-12-28 Chromite: 인덱스의 포함 열을 구별해 읽음({@link PostgreIndexColumn#isIncluded}). 포함 열이 있으면 키 열의 DESC를 잃었다 (작업 1053,
 *   docs/chromite/schema-compare.md "인덱스의 포함 열")
 * - 2026-12-29 Chromite: 이름으로 테이블을 찾되 번호가 같을 때만 줌({@link #findTable}). 목록을 읽은 뒤에 만든 테이블을 가리키는 외래 키를 위해 (작업 1146,
 *   docs/chromite/schema-compare.md "다른 스키마의 테이블을 가리키는 외래 키")
 * - 2026-12-29 Chromite: {@link #isRelationNameUsed} (작업 1122, docs/chromite/swing-table-designer.md
 *   "테이블의 새 이름은 저장까지 디자이너에만")
 * - 2026-12-29 Chromite: 읽지 못한 열과 제약, 모델에 없는 열을 쓰는 키와 인덱스를 테이블에 적음 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 * - 2027-01-02 Chromite: {@link #getRoleNames}. 스키마 비교가 정책의 역할이 대상에 있는지 본다 (작업 1399,
 *   docs/chromite/schema-compare.md "PostgreSQL의 행 보안")
 * - 2027-01-02 Chromite: {@link #getPrivileges}: 읽지 못한 권한을 빈 권한과 구별함 (작업 1460, docs/chromite/postgresql-ddl-permissions.md)
 */
public class PostgreSchema implements
    DBSSchema,
    PostgreTableContainer,
    DBPNamedObject2,
    DBPSaveableObject,
    DBPRefreshableObject,
    DBPSystemObject,
    DBSProcedureContainer,
    DBPObjectStatisticsCollector,
    PostgreObject,
    PostgreScriptObject,
    PostgrePrivilegeOwner,
    DBPScriptObjectExt2,
    DBSNamespaceContainer,
    DBSVisibilityScopeProvider
{

    private static final Log log = Log.getLog(PostgreSchema.class);

    private final PostgreDatabase database;
    protected long oid;
    protected String name;
    protected String description;
    protected long ownerId;
    private Object schemaAcl;
    protected boolean persisted;

    private final ExtensionCache extensionCache;
    private final AggregateCache aggregateCache;
    private final TableCache tableCache;
    private final ConstraintCache constraintCache;
    private final ProceduresCache proceduresCache;
    private final IndexCache indexCache;
    private final PostgreDataTypeCache dataTypeCache;
    private ArrayList<PostgrePrivilege> defaultPrivileges;
    protected volatile boolean hasStatistics;

    PostgreSchema(PostgreDatabase database, String name) {
        this.database = database;
        this.name = name;

        extensionCache = new ExtensionCache();
        aggregateCache = new AggregateCache();
        tableCache = createTableCache();
        constraintCache = createConstraintCache();
        indexCache = database.getDataSource().getServerType().supportsIndexes() ? new IndexCache() : null;
        proceduresCache = createProceduresCache();
        dataTypeCache = new PostgreDataTypeCache();
    }

    @NotNull
    @Override
    public List<DBSObjectContainer> getPublicScopes(@NotNull DBRProgressMonitor monitor) throws DBException {
        PostgreSchema pgCatalogSchema = this.database.getSchema(monitor, PostgreConstants.CATALOG_SCHEMA_NAME);
        PostgreSchema publicSchema = this.database.getSchema(monitor, PostgreConstants.PUBLIC_SCHEMA_NAME);
        List<DBSObjectContainer> result = new ArrayList<>();
        if (publicSchema != null) {
            result.add(publicSchema);
        }
        if (pgCatalogSchema != null) {
            result.add(pgCatalogSchema);
        }
        return result;
    }

    @NotNull
    protected TableCache createTableCache() {
        return new TableCache();
    }

    @NotNull
    protected ConstraintCache createConstraintCache() {
        return new ConstraintCache();
    }

    @NotNull
    protected ProceduresCache createProceduresCache() {
        return new ProceduresCache();
    }

    public PostgreSchema(PostgreDatabase database, String name, ResultSet dbResult)
        throws SQLException {
        this(database, name);

        this.loadInfo(dbResult);
    }

    public PostgreSchema(PostgreDatabase database, String name, PostgreRole owner) {
        this(database, name);
        this.ownerId = owner == null ? 0 : owner.getObjectId();
    }

    protected void loadInfo(ResultSet dbResult)
        throws SQLException
    {
        this.oid = JDBCUtils.safeGetLong(dbResult, "oid");
        this.ownerId = JDBCUtils.safeGetLong(dbResult, "nspowner");
        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.schemaAcl = JDBCUtils.safeGetObject(dbResult, "nspacl");
        this.persisted = true;
    }

    @NotNull
    //@Property(viewable = false, order = 2)
    public PostgreDatabase getDatabase() {
        return database;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @Override
    public void setName(@NotNull String newName) {
        this.name = newName;
    }

    @Property(viewable = false, order = 2)
    @Override
    public long getObjectId() {
        return this.oid;
    }

    @Property(order = 4)
    public PostgreRole getOwner(DBRProgressMonitor monitor) throws DBException {
        return database.getDataSource().getServerType().supportsRoles() ? database.getRoleById(monitor, ownerId) : null;
    }

    void addDefaultPrivileges(List<PostgrePrivilege> resultPrivileges) {
        if (defaultPrivileges == null) {
            defaultPrivileges = new ArrayList<>();
        }
        defaultPrivileges.addAll(resultPrivileges);
    }

    @Override
    public Collection<PostgrePrivilege> getPrivileges(@NotNull DBRProgressMonitor monitor, boolean includeNestedObjects) throws DBException {
        List<PostgrePrivilege> schemaPrivileges = PostgreUtils.extractPermissionsFromACL(monitor, this, schemaAcl, false);
        if (schemaPrivileges == PostgreUtils.UNREAD_PERMISSIONS) {
            return schemaPrivileges;
        }
        List<PostgrePrivilege> postgrePrivileges = new ArrayList<>(schemaPrivileges);
        if (defaultPrivileges == null) {
            defaultPrivileges = new ArrayList<>();
            if (getDataSource().getServerType().supportsDefaultPrivileges()) {
                readDefaultPrivileges(monitor);
            }
        }
        postgrePrivileges.addAll(defaultPrivileges);
        return postgrePrivileges;
    }

    @Override
    public String generateChangeOwnerQuery(@NotNull String owner, @NotNull Map<String, Object> options) {
        return null;
    }

    public void setOwner(PostgreRole role) {
        this.ownerId = role == null ? 0 : role.getObjectId();
    }

    /**
     * The names of the roles that the server has now, not when its list of roles was read. Null when it has no policies that could
     * name one.
     */
    @Nullable
    @Property(hidden = true)
    public List<String> getRoleNames(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!getDataSource().getServerType().supportsRowLevelSecurity()) {
            return null;
        }
        List<String> names = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read role names");
             JDBCPreparedStatement dbStat = session.prepareStatement("SELECT rolname FROM pg_catalog.pg_roles");
             JDBCResultSet dbResult = dbStat.executeQuery()
        ) {
            while (dbResult.next()) {
                names.add(JDBCUtils.safeGetString(dbResult, 1));
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
        return names;
    }

    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    @Nullable
    @Override
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @Override
    public PostgreDatabase getParentObject() {
        return database;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource() {
        return database.getDataSource();
    }

    @Override
    public PostgreSchema getSchema() {
        return this;
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }


    @Association
    public List<PostgreExtension> getExtensions(DBRProgressMonitor monitor)
        throws DBException {
        return extensionCache.getAllObjects(monitor, this);
    }

    @Association
    public List<PostgreAggregate> getAggregateFunctions(DBRProgressMonitor monitor)
        throws DBException {
        return aggregateCache.getAllObjects(monitor, this);
    }

    @Association
    public List<PostgreIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getIndexes(monitor, null);
    }

    public List<PostgreIndex> getIndexes(@NotNull DBRProgressMonitor monitor, @Nullable PostgreTableBase parent) throws DBException {
        if (indexCache == null) {
            return List.of();
        }
        return indexCache.getObjects(monitor, this, parent);
    }

    @Nullable
    public PostgreIndex getIndex(@NotNull DBRProgressMonitor monitor, long indexId) throws DBException {
        if (indexCache == null) {
            return null;
        }
        for (PostgreIndex index : indexCache.getAllObjects(monitor, this)) {
            if (index.getObjectId() == indexId) {
                return index;
            }
        }
        return null;
    }

    public PostgreTableBase getTable(DBRProgressMonitor monitor, long tableId) throws DBException {
        for (PostgreClass table : getTableCache().getAllObjects(monitor, this)) {
            if (table.getObjectId() == tableId) {
                return (PostgreTableBase) table;
            }
        }

        return null;
    }

    /**
     * Asks the server whether a relation of the schema has the name: a table, view, sequence or index share their names.
     */
    public boolean isRelationNameUsed(@NotNull DBRProgressMonitor monitor, @NotNull String name) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Look for relation " + name)) {
            return JDBCUtils.queryString(
                session,
                "SELECT relname FROM pg_catalog.pg_class WHERE relnamespace=? AND relname=?",
                getObjectId(),
                name) != null;
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    /**
     * The table with an id, also one created since the list was read ({@link TableCache#readReferencedTable}).
     *
     * @return null if the list has another table of that name, or the table can't be read
     */
    @Nullable
    PostgreTableBase findTable(@NotNull DBRProgressMonitor monitor, long tableId, @Nullable String tableName) throws DBException {
        PostgreTableBase table = getTable(monitor, tableId);
        if (table == null && tableName != null) {
            table = getTableCache().readReferencedTable(monitor, this, tableName);
        }
        return table != null && table.getObjectId() == tableId ? table : null;
    }

    public PostgreTableBase getTable(DBRProgressMonitor monitor, String tableName) throws DBException {
        return (PostgreTableBase) getChild(monitor, tableName);
    }

    public TableCache getTableCache() {
        return this.tableCache;
    }

    public ConstraintCache getConstraintCache() {
        return this.constraintCache;
    }

    public ProceduresCache getProceduresCache() {
        return this.proceduresCache;
    }

    @Nullable
    public IndexCache getIndexCache() {
        return indexCache;
    }

    public PostgreDataTypeCache getDataTypeCache() {
        return dataTypeCache;
    }

    @Association
    public List<? extends PostgreTable> getTables(DBRProgressMonitor monitor)
        throws DBException {
        final ArrayList<? extends PostgreTable> tables = getTableCache().getTypedObjects(monitor, this, PostgreTable.class)
            .stream()
            .filter(table -> !table.isPartition() && !(table instanceof PostgreTableForeign))
            .collect(Collectors.toCollection(ArrayList::new));
        if (getDataSource().supportsReadingKeysWithColumns()) {
            // Read constraints with columns
            constraintCache.getAllObjects(monitor, this);
        }
        return tables;
    }

    @Association
    public List<? extends PostgreTable> getForeignTables(DBRProgressMonitor monitor) throws DBException {
        final ArrayList<? extends PostgreTable> tables = getTableCache().getTypedObjects(monitor, this, PostgreTableForeign.class)
            .stream()
            .filter(table -> !table.isPartition())
            .collect(Collectors.toCollection(ArrayList::new));
        if (getDataSource().supportsReadingKeysWithColumns()) {
            // Read constraints with columns
            constraintCache.getAllObjects(monitor, this);
        }
        return tables;
    }

    @Association
    public List<PostgreView> getViews(DBRProgressMonitor monitor) throws DBException {
        return getTableCache().getTypedObjects(monitor, this, PostgreView.class);
    }

    @Association
    public List<PostgreMaterializedView> getMaterializedViews(DBRProgressMonitor monitor) throws DBException {
        return getTableCache().getTypedObjects(monitor, this, PostgreMaterializedView.class);
    }

    @Association
    public PostgreMaterializedView getMaterializedView(DBRProgressMonitor monitor, String name) throws DBException {
        return getTableCache().getObject(monitor, this, name, PostgreMaterializedView.class);
    }

    @Association
    public List<PostgreSequence> getSequences(DBRProgressMonitor monitor) throws DBException {
        return getTableCache().getTypedObjects(monitor, this, PostgreSequence.class);
    }

    @Association
    public PostgreSequence getSequence(DBRProgressMonitor monitor, String name) throws DBException {
        return getTableCache().getObject(monitor, this, name, PostgreSequence.class);
    }

    @Association
    public List<PostgreProcedure> getProcedures(DBRProgressMonitor monitor) throws DBException {
        return getProceduresCache().getAllObjects(monitor, this);
    }

    public PostgreProcedure getProcedure(DBRProgressMonitor monitor, String procName) throws DBException {
        return getProceduresCache().getObject(monitor, this, procName);
    }

    public PostgreProcedure getProcedure(DBRProgressMonitor monitor, long oid) throws DBException {
        for (PostgreProcedure proc : getProceduresCache().getAllObjects(monitor, this)) {
            if (proc.getObjectId() == oid) {
                return proc;
            }
        }
        return null;
    }

    @Override
    public List<? extends JDBCTable> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        return tableCache.getTypedObjects(monitor, this, PostgreTableReal.class);
    }

    @Override
    public JDBCTable getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        return getTableCache().getObject(monitor, this, childName);
    }

    @NotNull
    @Override
    public Class<? extends DBSEntity> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) throws DBException {
        return PostgreTableRegular.class;
    }

    @Override
    public synchronized void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope)
        throws DBException {
        monitor.subTask("Cache tables");
        getTableCache().getAllObjects(monitor, this);
        if ((scope & STRUCT_ATTRIBUTES) != 0) {
            monitor.subTask("Cache table columns");
            getTableCache().loadChildren(monitor, this, null);
        }
        if ((scope & STRUCT_ASSOCIATIONS) != 0) {
            monitor.subTask("Cache constraints");
            constraintCache.getAllObjects(monitor, this);
            monitor.subTask("Cache indexes");
            if (indexCache != null) {
                indexCache.getAllObjects(monitor, this);
            }
            if (getDataSource().getServerType().supportsInheritance()) {
                monitor.subTask("Cache inheritance");
                try {
                    cacheTableInheritance(monitor);
                } catch (DBException e) {
                    log.error(e);
                }
            }

        }
    }

    private void cacheTableInheritance(DBRProgressMonitor monitor) throws DBException {
        for (PostgreTable table : this.getTables(monitor)) {
            table.resetSuperInheritance();
        }
        resetPartitionsInheritance(monitor);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table inheritance info")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                """
                    SELECT i.inhrelid relid, pc.relnamespace parent_ns, pc.oid parent_oid, pc.relname parent_name, i.inhseqno
                    FROM pg_catalog.pg_inherits i, pg_class rc, pg_class pc
                    WHERE rc.oid=i.inhrelid AND rc.relnamespace=? AND pc.oid=i.inhparent""")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        final long tableId = JDBCUtils.safeGetLong(dbResult, "relid");
                        final long parentSchemaId = JDBCUtils.safeGetLong(dbResult, "parent_ns");
                        final long parentTableId = JDBCUtils.safeGetLong(dbResult, "parent_oid");
                        PostgreTableBase parentTable = getDatabase().findSuperTable(
                            monitor, parentSchemaId, parentTableId, JDBCUtils.safeGetString(dbResult, "parent_name"));
                        PostgreTableBase curTable = getTable(monitor, tableId);
                        if (parentTable == null) {
                            log.warn("Can't find parent table '" + parentTableId + "' in schema '" + parentSchemaId + "'");
                            if (curTable instanceof PostgreTable pgTable) {
                                pgTable.setSuperTableMissing();
                            }
                            continue;
                        }
                        if (curTable instanceof PostgreTable) {
                            int seqNum = JDBCUtils.safeGetInt(dbResult, "inhseqno");
                            ((PostgreTable) curTable).addSuperTableInheritance(parentTable, seqNum);
                        }
                    }
                }
                // No nullify all other tables inheritance
                for (PostgreTableBase table : getTables(monitor)) {
                    if (table instanceof PostgreTable pgTable) {
                        pgTable.nullifyEmptySuperTableInheritance();
                    }
                }
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
    }

    private void resetPartitionsInheritance(DBRProgressMonitor monitor) throws DBException {
        for (PostgreTable table : getTableCache().getTypedObjects(monitor, this, PostgreTable.class)) {
            if (table.isPartition()) {
                table.resetSuperInheritance();
            }
        }
    }

    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        extensionCache.clearCache();
        tableCache.clearCache();
        constraintCache.clearCache();
        proceduresCache.clearCache();
        if (indexCache != null) {
            indexCache.clearCache();
        }
        defaultPrivileges = null;
        hasStatistics = false;

        PostgreSchema schema = database.schemaCache.refreshObject(monitor, database, this);
        database.cacheDataTypes(monitor, true);
        return schema;
    }

    @Override
    public boolean isSystem() {
        return
            isCatalogSchema() ||
                PostgreConstants.INFO_SCHEMA_NAME.equalsIgnoreCase(name) ||
                name.startsWith(PostgreConstants.SYSTEM_SCHEMA_PREFIX);
    }

    public boolean isUtility() {
        return isUtilitySchema(name);
    }

    public boolean isExternal() {
        return false;
    }

    public static boolean isUtilitySchema(String schema) {
        return schema.startsWith(PostgreConstants.TOAST_SCHEMA_PREFIX) ||
            schema.startsWith(PostgreConstants.TEMP_SCHEMA_PREFIX);
    }

    //@Property
    @Association
    public List<PostgreDataType> getDataTypes(DBRProgressMonitor monitor) throws DBException {
        return dataTypeCache.getAllObjects(monitor, this).stream()
            .sorted(Comparator
                .comparing((DBSTypedObject type) -> type.getTypeName().startsWith("_")) // Sort the array data types at the end of the list
                .thenComparing(DBSTypedObject::getTypeName))
            .collect(Collectors.toList());
    }

    @Override
    public String toString() {
        return name;
    }

    public boolean isPublicSchema() {
        return PostgreConstants.PUBLIC_SCHEMA_NAME.equals(name);
    }

    public boolean isCatalogSchema() {
        return PostgreConstants.CATALOG_SCHEMA_NAME.equals(name);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder sql = new StringBuilder();
        sql.append(SQLUtils.toCommentLines(getDataSource(), "DROP SCHEMA " + DBUtils.getQuotedIdentifier(this) + ";")).append("\n\n");
        sql.append("CREATE SCHEMA ").append(DBUtils.getQuotedIdentifier(this));
        PostgreRole owner = getOwner(monitor);
        if (owner != null) {
            sql.append(" AUTHORIZATION ").append(DBUtils.getQuotedIdentifier(owner));
        }
        sql.append(";\n");
        if (!CommonUtils.isEmpty(getDescription()) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            sql.append("\nCOMMENT ON SCHEMA ").append(DBUtils.getQuotedIdentifier(this))
                .append(" IS ").append(SQLUtils.quoteString(this, getDescription()));
            sql.append(";\n");
        }

        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_NESTED_OBJECTS)) {
            // Show DDL for all schema objects (do not include CREATE EXTENSION)
            monitor.beginTask("Cache schema", 1);
            cacheStructure(monitor, DBSObjectContainer.STRUCT_ALL);
            monitor.done();
/*
            Collection<PostgreExtension> extensions = getExtensions(monitor);
            for (PostgreExtension ext : extensions) {
                addDDLLine(sql, ext.getObjectDefinitionText(monitor, options));
            }
*/
            // The order the script can run in (see the class comment): types, sequences, tables without their triggers, rules
            // and policies, views without their rules and routines, triggers, rules, policies
            List<PostgreDataType> dataTypes = getDataTypesInCreateOrder(monitor);
            monitor.beginTask("Load data types", dataTypes.size());
            for (PostgreDataType dataType : dataTypes) {
                addDDLLine(sql, dataType.getObjectDefinitionText(monitor, options));
                if (monitor.isCanceled()) {
                    break;
                }
                monitor.worked(1);
            }
            monitor.done();

            List<PostgreTableBase> allTables = new ArrayList<>();
            List<PostgreTableBase> views = new ArrayList<>();
            if (!monitor.isCanceled()) {
                Collection<PostgreTableBase> tablesOrViews = getTableCache().getAllObjects(monitor, this);

                for (PostgreTableBase tableOrView : tablesOrViews) {
                    monitor.subTask(tableOrView.getName());
                    if (tableOrView instanceof PostgreSequence sequence) {
                        // The sequence of an identity or serial column comes with the column: created here as well, the
                        // column would make a second one (<name>1)
                        if (sequence.getIdentityOf(monitor) == null) {
                            addDDLLine(sql, sequence.getObjectDefinitionText(monitor, options));
                        }
                    } else if (tableOrView.isView()) {
                        views.add(tableOrView);
                    } else {
                        allTables.add(tableOrView);
                    }
                }
                Map<String, Object> tableOptions = new HashMap<>(options);
                tableOptions.put(PostgreTableManagerBase.OPTION_DDL_SKIP_TRIGGERS, true);
                tableOptions.put(PostgreTableManagerBase.OPTION_DDL_SKIP_RULES, true);
                tableOptions.put(PostgreTableManagerBase.OPTION_DDL_SKIP_POLICIES, true);
                StringBuilder tablesDDL = new StringBuilder();
                DBStructUtils.generateTableListDDL(new SubTaskProgressMonitor(monitor), tablesDDL, allTables, tableOptions, false);
                addDDLLine(sql, tablesDDL.toString());
                monitor.done();
            }
            if (!monitor.isCanceled()) {
                List<DBSObject> viewsAndRoutines = getViewsAndRoutinesInCreateOrder(monitor, views);
                monitor.beginTask("Load views and procedures", viewsAndRoutines.size());
                Map<String, Object> viewOptions = new HashMap<>(options);
                viewOptions.put(PostgreTableManagerBase.OPTION_DDL_SKIP_RULES, true);
                for (DBSObject object : viewsAndRoutines) {
                    monitor.subTask(object.getName());
                    if (object instanceof PostgreTableBase view) {
                        StringBuilder viewDDL = new StringBuilder();
                        DBStructUtils.generateTableListDDL(new SubTaskProgressMonitor(monitor), viewDDL, List.of(view), new HashMap<>(viewOptions), false);
                        addDDLLine(sql, viewDDL.toString());
                    } else if (object instanceof PostgreProcedure procedure) {
                        addDDLLine(sql, procedure.getObjectDefinitionText(monitor, options));
                    }
                    monitor.worked(1);
                    if (monitor.isCanceled()) {
                        break;
                    }
                }
                monitor.done();
            }
            // Only where the tables' DDL would have them: the table DDL writes its triggers, rules and policies for a DDL source only
            if (!monitor.isCanceled() && CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE)) {
                for (PostgreTableBase table : allTables) {
                    List<DBEPersistAction> triggerActions = new ArrayList<>();
                    PostgreTableManagerBase.addTriggerActions(monitor, table, triggerActions, options, false);
                    if (!triggerActions.isEmpty()) {
                        addDDLLine(sql,
                            DBStructUtils.getObjectNameComment(table, PostgreSQLMessages.schema_ddl_object_triggers) +
                            SQLUtils.generateScript(getDataSource(), triggerActions.toArray(new DBEPersistAction[0]), false));
                    }
                }
                // The rules of the tables and views, once every table, view and routine their actions may name exists
                List<PostgreTableBase> tablesAndViews = new ArrayList<>(allTables);
                tablesAndViews.addAll(views);
                for (PostgreTableBase table : tablesAndViews) {
                    List<DBEPersistAction> ruleActions = new ArrayList<>();
                    PostgreTableManagerBase.addRuleActions(monitor, table, ruleActions, options, false);
                    if (!ruleActions.isEmpty()) {
                        addDDLLine(sql,
                            DBStructUtils.getObjectNameComment(table, PostgreSQLMessages.schema_ddl_object_rules) +
                            SQLUtils.generateScript(getDataSource(), ruleActions.toArray(new DBEPersistAction[0]), false));
                    }
                }
                // The policies of the tables, once every table, view and routine their expressions may name exists
                for (PostgreTableBase table : allTables) {
                    List<DBEPersistAction> policyActions = new ArrayList<>();
                    PostgreTableManagerBase.addPolicyActions(monitor, table, policyActions, options, false);
                    if (!policyActions.isEmpty()) {
                        addDDLLine(sql,
                            DBStructUtils.getObjectNameComment(table, PostgreSQLMessages.schema_ddl_object_policies) +
                            SQLUtils.generateScript(getDataSource(), policyActions.toArray(new DBEPersistAction[0]), false));
                    }
                }
            }
        }

        List<DBEPersistAction> actions = new ArrayList<>();
        PostgreUtils.getObjectGrantPermissionActions(monitor, this, actions, options);
        if (!actions.isEmpty()) {
            sql.append("\n\n");
            sql.append(SQLUtils.generateScript(getDataSource(), actions.toArray(new DBEPersistAction[0]), false));
        }


        return sql.toString();
    }

    private void addDDLLine(StringBuilder sql, String ddl) {
        if (!CommonUtils.isEmpty(ddl)) {
            sql.append("\n").append(ddl);
        }
    }

    /**
     * The schema's types the schema DDL writes, each after the types of this schema it is made of
     * ({@link PostgreDataType#getTypesUsed}), otherwise in the navigator's order. The types the server makes with another
     * object ({@link PostgreDataType#isMadeWithAnotherObject}: arrays, row types of relations, multiranges) are left out.
     */
    @NotNull
    private List<PostgreDataType> getDataTypesInCreateOrder(@NotNull DBRProgressMonitor monitor) throws DBException {
        Map<Long, PostgreDataType> types = new LinkedHashMap<>();
        for (PostgreDataType dataType : getDataTypes(monitor)) {
            if (!dataType.isMadeWithAnotherObject()) {
                types.put(dataType.getObjectId(), dataType);
            }
        }
        Map<Long, List<Long>> dependencies = new HashMap<>();
        for (PostgreDataType dataType : types.values()) {
            List<Long> used = new ArrayList<>();
            try {
                for (PostgreDataType usedType : dataType.getTypesUsed(monitor)) {
                    used.add(usedType.getObjectId());
                }
            } catch (DBException e) {
                // The type's own DDL reads the same and shows the error; it keeps its place in the order
                log.debug("Can't read the types used by " + dataType.getFullTypeName(), e);
            }
            dependencies.put(dataType.getObjectId(), used);
        }
        List<PostgreDataType> ordered = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        for (Long typeId : types.keySet()) {
            addInCreateOrder(typeId, types, dependencies, visited, ordered);
        }
        return ordered;
    }

    /**
     * The views (and materialized views) and routines of the schema in the order the schema DDL writes them: each after the
     * views and routines of this schema it uses as the server records it (pg_depend: a view's query (its {@code _RETURN} rule;
     * its other rules are written after the routines and do not count) and its triggers' functions,
     * a routine's SQL-standard body and its row type arguments and result, an aggregate's functions), otherwise the views first,
     * then the routines, each in the navigator's order. The routines the server makes with another object (the constructors of
     * a range and multirange type) are left out. A routine with a {@code $$} body records nothing it uses inside the body; it
     * comes after the views unless one of them uses it.
     */
    @NotNull
    private List<DBSObject> getViewsAndRoutinesInCreateOrder(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<PostgreTableBase> views
    ) throws DBException {
        // Keys: "r" and the OID of a relation, "p" and the OID of a routine (OIDs are unique per catalog only)
        Map<String, DBSObject> objects = new LinkedHashMap<>();
        for (PostgreTableBase view : views) {
            objects.put("r" + view.getObjectId(), view);
        }
        Map<String, List<String>> dependencies = new HashMap<>();
        Set<Long> routinesMadeWithOtherObjects = new HashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read schema object dependencies")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT d.objid FROM pg_catalog.pg_depend d" +
                "\nJOIN pg_catalog.pg_proc p ON p.oid = d.objid" +
                "\nWHERE d.classid = 'pg_catalog.pg_proc'::regclass AND d.deptype = 'i' AND p.pronamespace = ?")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        routinesMadeWithOtherObjects.add(dbResult.getLong(1));
                    }
                }
            }
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT DISTINCT" +
                "\nCASE WHEN d.classid = 'pg_catalog.pg_proc'::regclass THEN 'p' ELSE 'r' END AS obj_kind," +
                "\nCASE WHEN d.classid = 'pg_catalog.pg_rewrite'::regclass THEN rw.ev_class" +
                "\n WHEN d.classid = 'pg_catalog.pg_trigger'::regclass THEN tg.tgrelid ELSE d.objid END AS obj_id," +
                "\nCASE WHEN d.refclassid = 'pg_catalog.pg_proc'::regclass THEN 'p' ELSE 'r' END AS ref_kind," +
                "\nCASE WHEN d.refclassid = 'pg_catalog.pg_type'::regclass THEN rt.typrelid ELSE d.refobjid END AS ref_id" +
                "\nFROM pg_catalog.pg_depend d" +
                "\nLEFT OUTER JOIN pg_catalog.pg_proc pr ON d.classid = 'pg_catalog.pg_proc'::regclass AND pr.oid = d.objid" +
                "\nLEFT OUTER JOIN pg_catalog.pg_rewrite rw ON d.classid = 'pg_catalog.pg_rewrite'::regclass AND rw.oid = d.objid" +
                " AND rw.rulename = '_RETURN'" +
                "\nLEFT OUTER JOIN pg_catalog.pg_trigger tg ON d.classid = 'pg_catalog.pg_trigger'::regclass AND tg.oid = d.objid" +
                "\nLEFT OUTER JOIN pg_catalog.pg_type rt ON d.refclassid = 'pg_catalog.pg_type'::regclass AND rt.oid = d.refobjid" +
                "\nWHERE d.deptype = 'n'" +
                "\nAND d.refclassid IN ('pg_catalog.pg_class'::regclass, 'pg_catalog.pg_proc'::regclass, 'pg_catalog.pg_type'::regclass)" +
                "\nAND (pr.pronamespace = ?" +
                "\n OR rw.ev_class IN (SELECT c.oid FROM pg_catalog.pg_class c WHERE c.relnamespace = ?)" +
                "\n OR tg.tgrelid IN (SELECT c.oid FROM pg_catalog.pg_class c WHERE c.relnamespace = ?))")) {
                dbStat.setLong(1, getObjectId());
                dbStat.setLong(2, getObjectId());
                dbStat.setLong(3, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String object = JDBCUtils.safeGetString(dbResult, "obj_kind") + JDBCUtils.safeGetLong(dbResult, "obj_id");
                        String reference = JDBCUtils.safeGetString(dbResult, "ref_kind") + JDBCUtils.safeGetLong(dbResult, "ref_id");
                        if (!object.equals(reference)) {
                            dependencies.computeIfAbsent(object, key -> new ArrayList<>()).add(reference);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            // Servers built on PostgreSQL may lack a catalog read here: the DDL is still complete, in the navigator's order
            log.warn("Can't read the dependencies of the objects of schema " + getName(), e);
        }
        for (PostgreProcedure procedure : getProcedures(monitor)) {
            if (!routinesMadeWithOtherObjects.contains(procedure.getObjectId())) {
                objects.put("p" + procedure.getObjectId(), procedure);
            }
        }
        List<DBSObject> ordered = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (String key : objects.keySet()) {
            addInCreateOrder(key, objects, dependencies, visited, ordered);
        }
        return ordered;
    }

    /**
     * Adds the object after the objects it depends on (depth first). Dependencies outside {@code objects} are ignored; a cycle
     * is cut where it closes, so each object is added once.
     */
    private static <K, T> void addInCreateOrder(
        @NotNull K key,
        @NotNull Map<K, ? extends T> objects,
        @NotNull Map<K, List<K>> dependencies,
        @NotNull Set<K> visited,
        @NotNull List<T> ordered
    ) {
        T object = objects.get(key);
        if (object == null || !visited.add(key)) {
            return;
        }
        for (K dependency : dependencies.getOrDefault(key, Collections.emptyList())) {
            addInCreateOrder(dependency, objects, dependencies, visited, ordered);
        }
        ordered.add(object);
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {
        throw new DBException("Schema DDL is read-only");
    }

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics || !getDataSource().getServerType().supportsTableStatistics();
    }

    void resetStatistics() {
        this.hasStatistics = false;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (!getDataSource().getServerType().supportsTableStatistics() || hasStatistics && !forceRefresh) {
            return;
        }
        try (DBCSession session = DBUtils.openMetaSession(monitor, this, "Read relation statistics")) {
            try (JDBCPreparedStatement dbStat = ((JDBCSession)session).prepareStatement(
                """
                    select c.oid,pg_catalog.pg_total_relation_size(c.oid) as total_rel_size,pg_catalog.pg_relation_size(c.oid) as rel_size
                    FROM pg_class c
                    WHERE c.relnamespace=?"""))
            {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        long tableId = dbResult.getLong(1);
                        PostgreTableBase table = getTable(monitor, tableId);
                        if (table instanceof PostgreTableReal) {
                            ((PostgreTableReal) table).fetchStatistics(dbResult);
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBCException("Error reading schema relation statistics", e);
            }
        } finally {
            hasStatistics = true;
        }
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_INCLUDE_PERMISSIONS.equals(option) || DBPScriptObject.OPTION_INCLUDE_COMMENTS.equals(option)
               || DBPScriptObject.OPTION_INCLUDE_NESTED_OBJECTS.equals(option);
    }

    public void readSchemaInfo(DBRProgressMonitor monitor) {
        try (JDBCSession session = DBUtils.openUtilSession(monitor, this, "Read schema id")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                """
                    SELECT s.oid as schema_id
                    from pg_catalog.pg_namespace s
                    WHERE s.nspname =?"""))
            {
                dbStat.setString(1, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        oid = dbResult.getLong(1);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Error reading schema information ", e);
        }
    }

    @Nullable
    @Override
    public DBSNamespace getNamespaceForObjectType(@NotNull DBSObjectType objectType) {
        if (PostgreNamespace.supportsObjectType(objectType)) {
            return new PostgreNamespace(this);
        } else {
            return null;
        }
    }

    @NotNull
    @Override
    public DBSNamespace[] getAllNamespaces() {
        return new DBSNamespace[] { new PostgreNamespace(this) };
    }

    private void readDefaultPrivileges(DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read default schema privileges")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM pg_default_acl WHERE defaclnamespace = ?")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.nextRow()) {
                        Object acl = JDBCUtils.safeGetObject(dbResult, "defaclacl");
                        if (acl == null) {
                            log.debug("Can't read schema default permissions for " + getName());
                            continue;
                        }
                        String objectType = JDBCUtils.safeGetString(dbResult, "defaclobjtype");
                        if (CommonUtils.isEmpty(objectType)) {
                            log.debug("Can't read default permissions object type for " + getName());
                            continue;
                        }
                        List<PostgrePrivilege> privileges =
                            PostgreUtils.extractPermissionsFromACL(session.getProgressMonitor(), this, acl, true);
                        for (PostgrePrivilege privilege : privileges) {
                            if (privilege instanceof PostgreDefaultPrivilege defaultPrivilege) {
                                defaultPrivilege.setUnderKind(objectType);
                                defaultPrivileges.add(defaultPrivilege);
                            }
                        }
                    }
                }
            } catch (SQLException e) {
                log.error("Can't read default privileges for schema " + getName());
            }
        }
    }

    class ExtensionCache extends JDBCObjectCache<PostgreSchema, PostgreExtension> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull PostgreSchema owner)
            throws SQLException {
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT \n" +
                    " e.oid,\n" +
                    " cfg.tbls,\n" +
                    " e.* \n" +
                    "FROM \n" +
                    " pg_catalog.pg_extension e \n" +
                    " join pg_namespace n on n.oid =e.extnamespace\n" +
                    " left join  (\n" +
                    "         select\n" +
                    "            ARRAY_AGG(ns.nspname || '.' ||  cls.relname) tbls, oid_ext\n" +
                    "          from\n" +
                    "            (\n" +
                    "            select\n" +
                    "                unnest(e1.extconfig) oid , e1.oid oid_ext\n" +
                    "            from\n" +
                    "                pg_catalog.pg_extension e1 ) c \n" +
                    "                join    pg_class cls on cls.oid = c.oid \n" +
                    "                join pg_namespace ns on ns.oid = cls.relnamespace\n" +
                    "            group by oid_ext        \n" +
                    "         ) cfg on cfg.oid_ext = e.oid\n" +
                    "\nWHERE e.extnamespace=?\n" +
                    "ORDER BY e.oid"
            );
            dbStat.setLong(1, PostgreSchema.this.getObjectId());
            return dbStat;
        }

        @Override
        protected PostgreExtension fetchObject(@NotNull JDBCSession session, @NotNull PostgreSchema owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException {
            //return new PostgreExtension(owner, dbResult);
            return null;
        }
    }

    class AggregateCache extends JDBCObjectCache<PostgreSchema, PostgreAggregate> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull PostgreSchema owner) throws SQLException {
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                """
                    SELECT p.oid AS proc_oid,p.proname AS proc_name,a.*
                    FROM pg_catalog.pg_aggregate a,pg_catalog.pg_proc p
                    WHERE p.oid=a.aggfnoid AND p.pronamespace=?
                    ORDER BY p.proname"""
            );
            dbStat.setLong(1, PostgreSchema.this.getObjectId());
            return dbStat;
        }

        @Override
        protected PostgreAggregate fetchObject(
            @NotNull JDBCSession session,
            @NotNull PostgreSchema owner,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException, DBException {
            return new PostgreAggregate(session.getProgressMonitor(), owner, dbResult);
        }
    }

    public class TableCache extends JDBCStructLookupCache<PostgreTableContainer, PostgreTableBase, PostgreTableColumn> {

        // The names of referenced tables that the server was asked for in vain since the list was read. The user may have no
        // right to see such a table: a foreign key must not cost a query each time it is read
        private final Set<String> unreadReferences = ConcurrentHashMap.newKeySet();

        protected TableCache() {
            super("relname");
            setListOrderComparator(DBUtils.nameComparator());
        }

        /**
         * Reads a table that a foreign key references and the list doesn't have: another connection may have created it since.
         * It is added to the list, whose objects stay. Without success the name isn't asked for again until the next refresh.
         *
         * @return the table of that name in the list
         */
        @Nullable
        PostgreTableBase readReferencedTable(@NotNull DBRProgressMonitor monitor, @NotNull PostgreTableContainer owner, @NotNull String tableName)
            throws DBException {
            if (monitor.isForceCacheUsage() || unreadReferences.contains(tableName)) {
                return null;
            }
            PostgreTableBase table = getObject(new MissingObjectReadMonitor(monitor), owner, tableName);
            if (table == null && !monitor.isCanceled()) {
                unreadReferences.add(tableName);
            }
            return table;
        }

        @Override
        public void clearCache() {
            super.clearCache();
            unreadReferences.clear();
        }

        @NotNull
        public List<PostgreTableColumn> readTemporaryTableColumns(@NotNull JDBCSession session, @NotNull String tableName)
                throws SQLException, DBException {
            // A temporary relation may be absent from the navigator cache. Load it through the query
            // session rather than opening a separate metadata connection in getChildren().
            try (JDBCStatement lookup = prepareLookupStatement(session, PostgreSchema.this, null, tableName)) {
                lookup.executeStatement();
                try (JDBCResultSet tables = lookup.getResultSet()) {
                    if (tables == null || !tables.next()) {
                        return List.of();
                    }
                    PostgreTableBase table = fetchObject(session, PostgreSchema.this, tables);
                    if (table == null) {
                        return List.of();
                    }
                    try (JDBCStatement columnsStatement = prepareChildrenStatement(session, PostgreSchema.this, table)) {
                        columnsStatement.executeStatement();
                        try (JDBCResultSet columns = columnsStatement.getResultSet()) {
                            List<PostgreTableColumn> attributes = new ArrayList<>();
                            while (columns != null && columns.next()) {
                                PostgreTableColumn attribute = fetchChild(session, PostgreSchema.this, table, columns);
                                if (attribute != null && attribute.getOrdinalPosition() > 0) {
                                    attributes.add(attribute);
                                }
                            }
                            return attributes;
                        }
                    }
                }
            }
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @Nullable PostgreTableBase object,
            @Nullable String objectName
        ) throws SQLException {
            StringBuilder sql = new StringBuilder();
            PostgreDataSource dataSource = getDataSource();
            sql.append("SELECT c.oid,c.*,d.description");
            if (dataSource.isServerVersionAtLeast(10, 0)) {
                sql.append(",pg_catalog.pg_get_expr(c.relpartbound, c.oid) as partition_expr,  pg_catalog.pg_get_partkeydef(c.oid) as partition_key ");
            }
            sql.append("\nFROM pg_catalog.pg_class c\n")
                .append("LEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=c.oid AND d.objsubid=0 AND d.classoid='pg_class'::regclass\n");
            sql.append("WHERE c.relnamespace=? AND c.relkind not in ('i','I','c')")
                .append(object == null && objectName == null ? "" : " AND relname=?");
            final JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setLong(1, getObjectId());
            if (object != null || objectName != null)
                dbStat.setString(2, object != null ? object.getName() : objectName);
            return dbStat;
        }

        @Override
        protected PostgreTableBase fetchObject(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException, DBException {
            final String kindString = getDataSource().getServerType().supportsPartitions()
                                      && CommonUtils.equalObjects(JDBCUtils.safeGetString(dbResult, "relkind"), PostgreClass.RelKind.r.getCode())
                                      && isPartitionTableRow(dbResult)
                                      ? PostgreClass.RelKind.R.getCode() : JDBCUtils.safeGetString(dbResult, "relkind");
            
            PostgreClass.RelKind kind = PostgreClass.RelKind.valueOf(kindString);
            return container.getDataSource().getServerType().createRelationOfClass(PostgreSchema.this, kind, dbResult);
        }

        protected boolean isPartitionTableRow(@NotNull JDBCResultSet dbResult) {
            return JDBCUtils.safeGetBoolean(dbResult, "relispartition");
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @Nullable PostgreTableBase forTable
        ) throws SQLException {
            boolean supportsSequences = container.getDataSource().getServerType().supportsSequences();
            // Only where the catalog is known to answer it: a failing column query would leave the server without columns
            boolean readsSerialSequence = supportsSequences && container.getDataSource().getServerType().supportsSerialSequenceCatalog();

            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT c.relname,a.*,pg_catalog.pg_get_expr(ad.adbin, ad.adrelid, true) as def_value,dsc.description" +
                    getTableColumnsQueryExtraParameters(container.getSchema(), forTable) +
                    (supportsSequences ? ",dep.objid" : "") +
                    (readsSerialSequence ? "," + getSerialSequenceQuery(container.getDataSource()) + " AS serial_seq" : "") +
                    "\nFROM pg_catalog.pg_attribute a" +
                    "\nINNER JOIN pg_catalog.pg_class c ON (a.attrelid=c.oid)" +
                    "\nLEFT OUTER JOIN pg_catalog.pg_attrdef ad ON (a.attrelid=ad.adrelid AND a.attnum = ad.adnum)" +
                    "\nLEFT OUTER JOIN pg_catalog.pg_description dsc ON (c.oid=dsc.objoid AND a.attnum = dsc.objsubid)" +
                    (supportsSequences ? "\nLEFT OUTER JOIN pg_depend dep on dep.refobjid = a.attrelid AND dep.deptype = 'i' " +
                        "and dep.refobjsubid = a.attnum and dep.classid = dep.refclassid" : "") +
                    "\nWHERE NOT a.attisdropped AND c.relkind not in ('i','I','c')" +
                    (forTable != null ? " AND c.oid=?" : " AND c.relnamespace=?") +
                    "\nORDER BY a.attnum");
            if (forTable != null) {
                dbStat.setLong(1, forTable.getObjectId());
            } else {
                dbStat.setLong(1, PostgreSchema.this.getObjectId());
            }
            return dbStat;
        }

        /**
         * The OID of the sequence the column would make again as a serial column, or NULL (columns {@code a}, {@code c} and
         * {@code ad} of the column query). That is the sequence the column owns (pg_depend 'a') and named as serial names it,
         * when the column's default is exactly {@code nextval} of it and, where pg_sequence exists (PostgreSQL 10+), the
         * sequence has the options serial gives it: the column's type, START, INCREMENT, MINVALUE and CACHE 1, the type's
         * maximum, NO CYCLE. The default is compared with the text the server gives for such a default, both read with the
         * same search_path. Read only for server types that {@code supportsSerialSequenceCatalog}.
         */
        @NotNull
        private String getSerialSequenceQuery(@NotNull PostgreDataSource dataSource) {
            boolean readsOptions = dataSource.isServerVersionAtLeast(10, 0);
            return "(SELECT sc.oid FROM pg_catalog.pg_depend sd" +
                "\nJOIN pg_catalog.pg_class sc ON sc.oid = sd.objid AND sc.relkind = 'S'" +
                (readsOptions ? "\nJOIN pg_catalog.pg_sequence sq ON sq.seqrelid = sc.oid" : "") +
                "\nWHERE sd.classid = 'pg_catalog.pg_class'::regclass AND sd.refclassid = 'pg_catalog.pg_class'::regclass" +
                "\nAND sd.refobjid = a.attrelid AND sd.refobjsubid = a.attnum AND sd.deptype = 'a'" +
                "\nAND sc.relname = c.relname || '_' || a.attname || '_seq'" +
                "\nAND pg_catalog.pg_get_expr(ad.adbin, ad.adrelid) = " +
                "'nextval(' || pg_catalog.quote_literal(sc.oid::pg_catalog.regclass::text) || '::regclass)'" +
                (readsOptions ?
                    "\nAND sq.seqtypid = a.atttypid AND sq.seqstart = 1 AND sq.seqincrement = 1 AND sq.seqmin = 1" +
                    " AND sq.seqcache = 1 AND NOT sq.seqcycle" +
                    "\nAND sq.seqmax = CASE a.atttypid WHEN " + PostgreOid.INT2 + " THEN " + Short.MAX_VALUE +
                    " WHEN " + PostgreOid.INT4 + " THEN " + Integer.MAX_VALUE + " ELSE " + Long.MAX_VALUE + " END" : "") +
                ")";
        }

        @Override
        protected PostgreTableColumn fetchChild(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @NotNull PostgreTableBase table,
            @NotNull JDBCResultSet dbResult
        ) {
            try {
                return table.createTableColumn(session.getProgressMonitor(), PostgreSchema.this, dbResult);
            } catch (DBException e) {
                log.warn("Error reading attribute info", e);
                noteUnreadChild(table, JDBCUtils.safeGetString(dbResult, "attname"), e);
                return null;
            }
        }

    }

    protected String getTableColumnsQueryExtraParameters(PostgreTableContainer owner, PostgreTableBase forTable) {
        return "";
    }

    /**
     * Constraint cache implementation
     */
    public class ConstraintCache extends JDBCCompositeCache<PostgreTableContainer, PostgreTableBase, PostgreTableConstraintBase<?>, PostgreTableConstraintColumn> {
        protected ConstraintCache() {
            super(getTableCache(), PostgreTableBase.class, "tabrelname", "conname");
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @Nullable PostgreTableBase forParent
        ) throws SQLException {
            StringBuilder sql = new StringBuilder(
                "SELECT c.oid,c.*,t.relname as tabrelname,rt.relnamespace as refnamespace,rt.relname as reftabrelname,d.description" +
                    (!getDataSource().getServerType().supportsPGConstraintExpressionColumn() ? ", null as consrc_copy" :
                        ", case when c.contype='c' then \"substring\"(pg_get_constraintdef(c.oid), 7) else null end consrc_copy") +
                    "\nFROM pg_catalog.pg_constraint c" +
                    "\nINNER JOIN pg_catalog.pg_class t ON t.oid=c.conrelid" +
                    "\nLEFT OUTER JOIN pg_catalog.pg_class rt ON rt.oid=c.confrelid" +
                    "\nLEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=c.oid AND d.objsubid=0 AND d.classoid='pg_constraint'::regclass" +
                    "\nWHERE ");
            if (forParent == null) {
                sql.append("t.relnamespace=?");
            } else {
                sql.append("c.conrelid=?");
            }
            sql.append("\nORDER BY c.oid");
            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (forParent == null) {
                dbStat.setLong(1, container.getSchema().getObjectId());
            } else {
                dbStat.setLong(1, forParent.getObjectId());
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected PostgreTableConstraintBase<?> fetchObject(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @NotNull PostgreTableBase table,
            @NotNull String childName,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            String name = JDBCUtils.safeGetString(resultSet, "conname");
            String type = JDBCUtils.safeGetString(resultSet, "contype");
            if (type == null) {
                log.warn("Null constraint type");
                noteUnread(table, DBSPartiallyRead.Part.CONSTRAINT, childName, "the server gives no constraint type");
                return null;
            }
            DBSEntityConstraintType constraintType;
            switch (type) {
                case "c":
                    constraintType = DBSEntityConstraintType.CHECK;
                    break;
                case "f":
                    constraintType = DBSEntityConstraintType.FOREIGN_KEY;
                    break;
                case "n":
                    constraintType = DBSEntityConstraintType.NOT_NULL;
                    break;
                case "p":
                    constraintType = DBSEntityConstraintType.PRIMARY_KEY;
                    break;
                case "u":
                    constraintType = DBSEntityConstraintType.UNIQUE_KEY;
                    break;
                case "t":
                    // The row of a constraint trigger (CREATE CONSTRAINT TRIGGER) belongs to that trigger: the table's
                    // trigger cache reads it and the trigger's DDL writes it. It is no table constraint, there is no
                    // ALTER TABLE ... ADD CONSTRAINT for it and the server refuses to drop it on its own.
                    return null;
                case "x":
                    constraintType = PostgreConstants.CONSTRAINT_EXCLUSIVE;
                    break;
                default:
                    log.warn("Unsupported PG constraint type: " + type);
                    noteUnread(table, DBSPartiallyRead.Part.CONSTRAINT, childName, "unknown constraint type '" + type + "'");
                    return null;
            }
            try {
                if (constraintType == DBSEntityConstraintType.FOREIGN_KEY) {
                    return new PostgreTableForeignKey(table, name, resultSet);
                } else {
                    return new PostgreTableConstraint(table, name, constraintType, resultSet);
                }
            } catch (DBException e) {
                log.error(e);
                noteUnread(
                    table,
                    constraintType == DBSEntityConstraintType.FOREIGN_KEY ? DBSPartiallyRead.Part.FOREIGN_KEY : DBSPartiallyRead.Part.CONSTRAINT,
                    childName,
                    CommonUtils.notEmpty(e.getMessage()));
                return null;
            }
        }

        @Nullable
        @Override
        protected PostgreTableConstraintColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull PostgreTableBase table,
            @NotNull PostgreTableConstraintBase<?> constraint,
            @NotNull JDBCResultSet resultSet
        ) throws DBException {
            Number[] keyNumbers = PostgreUtils.safeGetNumberArray(resultSet, "conkey");
            if (keyNumbers == null) {
                return null;
            }
            final DBRProgressMonitor monitor = resultSet.getSession().getProgressMonitor();
            if (constraint instanceof PostgreTableForeignKey foreignKey) {
                final PostgreTableBase refTable = foreignKey.getAssociatedEntity();
                if (refTable == null) {
                    // Its columns can't refer to anything: the foreign key has none, which the DDL and Schema Compare tell
                    log.warn("Unresolved reference table of '" + foreignKey.getName() + "'");
                    return null;
                }
                Number[] keyRefNumbers = PostgreUtils.safeGetNumberArray(resultSet, "confkey");
                Collection<? extends PostgreTableColumn> attributes = table.getAttributes(monitor);
                Collection<? extends PostgreTableColumn> refAttributes = refTable.getAttributes(monitor);
                assert keyRefNumbers != null && attributes != null && refAttributes != null;
                int colCount = keyNumbers.length;
                int refColCount = keyRefNumbers.length;
                PostgreTableForeignKeyColumn[] fkCols = new PostgreTableForeignKeyColumn[colCount];
                for (int i = 0; i < colCount; i++) {
                    short colNumber = keyNumbers[i].shortValue(); // Column number - 1-based
                    if (i >= refColCount) {
                        log.debug("Number of foreign columns is less than constraint columns (" + refColCount + " < " + colCount + ") in " + constraint.getFullyQualifiedName(DBPEvaluationContext.DDL));
                        break;
                    }
                    final PostgreTableColumn attr = PostgreUtils.getAttributeByNum(attributes, colNumber);
                    final PostgreTableColumn refAttr = PostgreUtils.getAttributeByNum(refAttributes, keyRefNumbers[i].intValue());
                    if (attr == null) {
                        log.warn("Bad foreign key attribute index: " + colNumber);
                        noteMissingColumn(constraint, table, "#" + colNumber);
                    }
                    if (refAttr == null) {
                        log.warn("Bad reference table '" + refTable + "' attribute index: " + colNumber);
                        noteMissingColumn(constraint, refTable, "#" + keyRefNumbers[i]);
                    }
                    if (attr == null || refAttr == null) {
                        continue;
                    }
                    PostgreTableForeignKeyColumn cCol = new PostgreTableForeignKeyColumn(foreignKey, attr, i, refAttr);
                    fkCols[i] = cCol;
                }
                return fkCols;

            } else {
                Collection<? extends PostgreTableColumn> attributes = table.getAttributes(monitor);
                assert attributes != null;
                int colCount = Array.getLength(keyNumbers);
                PostgreTableConstraintColumn[] cols = new PostgreTableConstraintColumn[colCount];
                for (int i = 0; i < colCount; i++) {
                    Number colNumber = (Number) Array.get(keyNumbers, i); // Column number - 1-based
                    PostgreAttribute<?> attr = PostgreUtils.getAttributeByNum(attributes, colNumber.intValue());
                    if (attr == null) {
                        log.warn("Bad constraint attribute index: " + colNumber);
                        noteMissingColumn(constraint, table, "#" + colNumber);
                        continue;
                    }
                    PostgreTableConstraintColumn cCol = new PostgreTableConstraintColumn(constraint, attr, i);
                    cols[i] = cCol;
                }
                return cols;
            }
        }

        @Override
        protected void cacheChildren(
            @NotNull DBRProgressMonitor monitor,
            @NotNull PostgreTableConstraintBase<?> object,
            @NotNull List<PostgreTableConstraintColumn> children
        ) {
            object.cacheAttributes(monitor, children, false);
        }

        @Override
        protected void cacheChildren2(@NotNull DBRProgressMonitor monitor, @NotNull PostgreTableConstraintBase<?> object, @NotNull List<PostgreTableConstraintColumn> children) {
            object.cacheAttributes(monitor, children, true);
        }
    }

    /**
     * Index cache implementation
     */
    class IndexCache extends JDBCCompositeCache<PostgreTableContainer, PostgreTableBase, PostgreIndex, PostgreIndexColumn> {
        protected IndexCache() {
            super(getTableCache(), PostgreTableBase.class, "tabrelname", "relname");
        }

        @Override
        protected void loadObjects(
            @NotNull DBRProgressMonitor monitor,
            @NotNull PostgreTableContainer container,
            @Nullable PostgreTableBase forParent
        ) throws DBException {
            if (forParent == null && !isFullyCached() && !monitor.isForceCacheUsage()) {
                // Each unique index looks up its owner constraint (see PostgreIndex). Read the constraints of the
                // whole schema at once, otherwise every table with a unique index runs its own constraint query.
                constraintCache.getAllObjects(monitor, container);
            }
            super.loadObjects(monitor, container, forParent);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @Nullable PostgreTableBase forTable
        ) throws SQLException {
            boolean supportsExprIndex = getDataSource().isServerVersionAtLeast(7, 4);
            StringBuilder sql = new StringBuilder();
            sql.append(
                "SELECT i.*,i.indkey as keys,c.relname,c.relnamespace,c.relam,c.reltablespace,tc.relname as tabrelname,dsc.description");
            if (supportsExprIndex) {
                sql.append(",pg_catalog.pg_get_expr(i.indpred, i.indrelid) as pred_expr");
                sql.append(",pg_catalog.pg_get_expr(i.indexprs, i.indrelid, true) as expr");
            }
            if (getDataSource().getServerType().supportsRelationSizeCalc()) {
                sql.append(",pg_catalog.pg_relation_size(i.indexrelid) as index_rel_size");
                sql.append(",pg_catalog.pg_stat_get_numscans(i.indexrelid) as index_num_scans");
            }
            sql.append(
                """
                    \sFROM pg_catalog.pg_index i
                    INNER JOIN pg_catalog.pg_class c ON c.oid=i.indexrelid
                    INNER JOIN pg_catalog.pg_class tc ON tc.oid=i.indrelid
                    LEFT OUTER JOIN pg_catalog.pg_description dsc ON i.indexrelid=dsc.objoid
                    WHERE\s""");
            if (forTable != null) {
                sql.append(" i.indrelid=?");
            } else {
                sql.append(" c.relnamespace=?");
            }
            //sql.append(" AND NOT i.indisprimary");
            sql.append(" ORDER BY tabrelname, c.relname");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (forTable != null) {
                dbStat.setLong(1, forTable.getObjectId());
            } else {
                dbStat.setLong(1, PostgreSchema.this.getObjectId());
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected PostgreIndex fetchObject(
            @NotNull JDBCSession session,
            @NotNull PostgreTableContainer container,
            @NotNull PostgreTableBase parent,
            @NotNull String indexName,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException, DBException {
            return new PostgreIndex(
                session.getProgressMonitor(),
                parent,
                indexName,
                dbResult);
        }

        @Nullable
        @Override
        protected PostgreIndexColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull PostgreTableBase parent,
            @NotNull PostgreIndex object,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException, DBException {
            long[] keyNumbers = PostgreUtils.getIdVector(JDBCUtils.safeGetObject(dbResult, "keys"), getDataSource());
            if (keyNumbers == null) {
                return null;
            }
            long[] indColClasses = PostgreUtils.getIdVector(JDBCUtils.safeGetObject(dbResult, "indclass"), getDataSource());
            int[] keyOptions = PostgreUtils.getIntVector(JDBCUtils.safeGetObject(dbResult, "indoption"), getDataSource());
            String expr = JDBCUtils.safeGetString(dbResult, "expr");
            Collection<? extends PostgreTableColumn> attributes = parent.getAttributes(dbResult.getSession().getProgressMonitor());
            assert attributes != null;
            PostgreAccessMethod accessMethod = object.getAccessMethod(session.getProgressMonitor());

            // The included columns come after the keys
            int keyCount = getDataSource().isServerVersionAtLeast(11, 0) ? JDBCUtils.safeGetInt(dbResult, "indnkeyatts") : keyNumbers.length;

            PostgreIndexColumn[] result = new PostgreIndexColumn[keyNumbers.length];
            for (int i = 0; i < keyNumbers.length; i++) {
                long colNumber = keyNumbers[i];
                String attrExpression = null;
                final PostgreAttribute attr = PostgreUtils.getAttributeByNum(attributes, (int) colNumber);
                if (attr == null) {
                    if (colNumber == 0 && expr != null) {
                        // It's ok, function index or something
                        attrExpression = JDBCUtils.queryString(session, "select pg_catalog.pg_get_indexdef(?, ?, true)", object.getObjectId(), i + 1);
                    } else {
                        log.warn("Bad index attribute index: " + colNumber);
                        noteMissingColumn(object, parent, "#" + colNumber);
                    }
                }
                // The included columns have neither options nor an operator class
                int options = keyOptions == null || i >= keyOptions.length ? 0 : keyOptions[i];
                long colOpClass = indColClasses == null || i >= indColClasses.length ? 0 : indColClasses[i];

                // https://stackoverflow.com/questions/18121103/how-to-get-the-index-column-orderasc-desc-nulls-first-from-postgresql
                // We can't rely on pg_am flags anymore because they awere removed in 9.6+
                boolean isAscending =  (options & 1) == 0;

                PostgreIndexColumn col = new PostgreIndexColumn(
                    object,
                    attr,
                    attrExpression,
                    i,
                    isAscending,
                    colOpClass,
                    false,
                    i >= keyCount);
                result[i] = col;
            }
            return result;
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull PostgreIndex index, @NotNull List<PostgreIndexColumn> rows) {
            index.setColumns(rows);
        }
    }

    /**
     * Procedures cache implementation
     */
    public static class ProceduresCache extends JDBCObjectLookupCache<PostgreSchema, PostgreProcedure> {

        public ProceduresCache() {
            super();
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(
            @NotNull JDBCSession session,
            @NotNull PostgreSchema owner,
            @Nullable PostgreProcedure object,
            @Nullable String objectName
        ) throws SQLException {
            PostgreServerExtension serverType = owner.getDataSource().getServerType();
            String oidColumn = serverType.getProceduresOidColumn(); // Hack for Redshift SP support
            String nameColumn = "proname";
            boolean versionAtLeast7 = session.getDataSource().isServerVersionAtLeast(7, 2);
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT p." + oidColumn + " as poid,p.*," +
                    (session.getDataSource().isServerVersionAtLeast(8, 4) ? "pg_catalog.pg_get_expr(p.proargdefaults, 0)" : "NULL") + " as arg_defaults,d.description\n" +
                    "FROM pg_catalog." + serverType.getProceduresSystemTable() + " p\n" +
                    "LEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=p." + oidColumn +
                    (versionAtLeast7 ? " and d.classoid='pg_proc'::regclass " : "") + // to avoid objects duplication
                    (versionAtLeast7 ? " AND d.objsubid = 0" : "") + // no links to columns
                    "\nWHERE p.pronamespace=?" +
                    // A routine read again is looked up by its name, not its OID: see reloadObject
                    (object == null && objectName == null ? "" : " AND p." + nameColumn + "=?") +
                    "\nORDER BY p.proname"
            );
            dbStat.setLong(1, owner.getObjectId());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }

        @Override
        protected PostgreProcedure fetchObject(
            @NotNull JDBCSession session,
            @NotNull PostgreSchema owner,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException, DBException {
            return new PostgreProcedure(session.getProgressMonitor(), owner, dbResult);
        }

        /**
         * Reads a routine again (refresh of its node) by its name in the schema and its argument types: they stay when another
         * connection drops the routine and creates it again, its OID does not. Of the overloads of the name only the one with the
         * same argument types ({@link PostgreProcedure#hasSameSignature}) is taken; none means the routine is gone.
         */
        @Nullable
        @Override
        protected PostgreProcedure reloadObject(
            @NotNull DBRProgressMonitor monitor,
            @NotNull PostgreSchema owner,
            @Nullable PostgreProcedure object,
            @Nullable String objectName
        ) throws DBException {
            if (object == null || DBWorkbench.getPlatform().isUnitTestMode()) {
                return super.reloadObject(monitor, owner, object, objectName);
            }
            try (JDBCSession session = DBUtils.openMetaSession(monitor, owner, "Reload routine '" + object + "' from " + owner.getName());
                 JDBCStatement dbStat = prepareLookupStatement(session, owner, object, null)) {
                dbStat.executeStatement();
                try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                    while (dbResult != null && dbResult.next()) {
                        PostgreProcedure routine = fetchObject(session, owner, dbResult);
                        if (routine.hasSameSignature(object)) {
                            return routine;
                        }
                    }
                }
                return null;
            } catch (SQLException e) {
                throw new DBDatabaseException(e, owner.getDataSource());
            }
        }

        @Override
        protected void deepCopyCachedObject(@NotNull Object srcObject, @NotNull Object dstObject) {
            super.deepCopyCachedObject(srcObject, dstObject);
            // The copy leaves lists out: the parameters (names, defaults, OUT arguments) would stay those of the first read
            if (srcObject instanceof PostgreProcedure source && dstObject instanceof PostgreProcedure target) {
                target.setParametersFrom(source);
            }
        }

    }

}
