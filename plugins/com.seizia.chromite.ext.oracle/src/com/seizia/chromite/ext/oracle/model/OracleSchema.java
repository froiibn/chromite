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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.oracle.model.scheduler.OracleSchemaScheduler;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructLookupCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.MissingObjectReadMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.model.struct.DBSVisibilityScopeProvider;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSProcedureContainer;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * OracleSchema
 *
 * 설계(Chromite): 스케줄러 폴더의 일정·작업 실행 기록·실행 중인 작업 항목은 {@link #getScheduler}가 돌려주는
 * {@link OracleSchemaScheduler}에서 읽는다(Chromite, {@code model.scheduler} 패키지).
 *
 * 스키마 DDL({@link #getObjectDefinitionText})은 스키마의 모든 개체를 빈 스키마에서 실행되는 순서로 쓴다: 동의어, 형식 명세, 시퀀스, 테이블,
 * 패키지 명세·독립 루틴·뷰·구체화된 뷰, 형식 본문, 패키지 본문, 스키마 트리거. 순서는 서버가 적어 둔 의존 관계({@code ALL_DEPENDENCIES})로
 * 정하고, 각 개체의 글은 그 개체의 DDL 탭과 같은 글이다. Oracle은 없는 개체를 쓰는 PL/SQL을 컴파일 오류와 함께 만들고 나중에 다시
 * 컴파일하지만, 없는 개체 위의 구체화된 뷰와 테이블 기본값의 시퀀스는 거절하기 때문이다. 한 개체를 읽지 못하면 오류를 주석 한 줄로 쓰고
 * 나머지를 쓴다(docs/chromite/oracle-schema-ddl.md).
 *
 * 변경 이력:
 * - 2026-11-07 스케줄러 폴더 항목 {@link #getScheduler}, 새로 고침 때 일정 목록을 지움 (docs/chromite/swing-job-schedulers.md)
 * - 2026-12-06 열과 시퀀스를 읽을 때 ALL_TAB_IDENTITY_COLS를 붙임: IDENTITY 열의 종류(ALWAYS/BY DEFAULT)와 시스템 시퀀스의 열
 *   (docs/chromite/schema-compare.md "Oracle IDENTITY와 PostgreSQL 소유 시퀀스")
 * - 2026-12-20 패키지 캐시의 새로 고침이 서버에 없는 패키지에 null을 줌, Java·스케줄러 작업 캐시를 한 개체를 읽는 캐시로 바꿈
 *   (결함 515, docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-20 스키마 DDL이 개체 DDL을 이을 때 방언을 넘김({@link OracleUtils#addDDLLine}): 주석으로 끝나는 루틴 뒤의 {@code ;}가 주석 밖에
 *   오게 (결함 519, docs/chromite/table-ddl-read-errors.md "끝의 구분자")
 * - 2026-12-20 스키마 DDL에 형식 본문, 패키지, 동의어, 구체화된 뷰를 넣고 빈 스키마에서 실행되는 순서로 씀. 구체화된 뷰의 테이블과
 *   IDENTITY 열의 시스템 시퀀스는 쓰지 않음. 읽지 못한 개체와 읽지 못한 의존·테이블 순서는 주석 한 줄 (결함 553,
 *   docs/chromite/oracle-schema-ddl.md)
 * - 2026-12-20 스키마 DDL의 동의어 글을 그 동의어의 DDL({@link OracleSynonym#getObjectDefinitionText}, DDL 탭의 글)로 씀. 글은 같다
 *   (결함 572, docs/chromite/oracle-schema-ddl.md)
 * - 2026-12-20 동의어 캐시가 대상의 개체 형식을 개체 뷰와의 조인 대신 동의어마다 스칼라 부질의로 읽음. 메타데이터 세션의 옵티마이저
 *   값에서 조인은 동의어마다 대상 소유자의 개체를 모두 읽어 Public Synonyms가 몇 분 걸렸다. 읽는 행은 같다 (결함 577,
 *   docs/chromite/oracle-schema-ddl.md "동의어 목록 질의")
 * - 2026-12-20 동의어 대상의 형식으로 동의어가 가리킬 수 있는 개체의 형식을 먼저 읽음. 가장 큰 형식은 패키지·형식의 본문(PACKAGE BODY,
 *   TYPE BODY)이나 테이블과 이름이 같은 트리거여서, 형식 열이 본문을 보이고 대상 링크가 테이블 대신 트리거로 갔다.
 *   {@link #getTypeBySynonym}은 TYPE만 받음. 시퀀스 캐시의 Javadoc을 그 클래스 위로 옮김 (결함 583, docs/chromite/oracle-schema-ddl.md
 *   "동의어 목록 질의")
 * - 2026-12-20 동의어 대상 형식 부질의에서 설정 {@code oracle.read.all.synonyms}로 Java 클래스와 패키지 본문을 빼던 조건을 지움. 대상이
 *   Java 클래스인 동의어도 늘 형식과 링크를 가진다 (task 594, docs/chromite/oracle-schema-ddl.md "동의어 목록 질의")
 * - 2026-12-20 테이블 트리거 캐시가 스키마 전체를 읽을 때 뷰의 트리거도 읽음. 테이블 트리거만 읽고 모든 테이블·뷰에 목록을 주어, 그 뒤 뷰의
 *   INSTEAD OF 트리거가 뷰의 트리거 목록과 DDL에서 빠졌다. 스키마의 Table triggers 폴더({@link #getTableTriggers})는 전처럼 테이블의
 *   트리거만 (결함 603, docs/chromite/schema-compare.md "뷰 바꾸기")
 * - 2026-12-26 내림차순 인덱스 열을 숨은 열({@code SYS_NC…$}) 대신 그 열로 읽음({@link IndexCache#getDescendingColumnName}). 비교 스크립트가
 *   숨은 열로 인덱스를 만들었다 (작업 744, docs/chromite/oracle-index-columns.md)
 * - 2026-12-26 테이블 하나의 외래 키를 읽을 때 UNIQUE 키를 가리키는 외래 키의 참조 테이블도 읽음. 기본 키만 찾아서 외래 키가 참조 테이블 없이
 *   읽혔다 (작업 749, docs/chromite/oracle-unique-foreign-keys.md)
 * - 2026-12-26 테이블 캐시가 구체화된 뷰와 이름이 같은 그 테이블을 구별함({@link TableCache}). 이름으로 먼저 찾은 뒤에 목록을 읽으면 구체화된
 *   뷰가 목록에서 빠지고 테이블이 두 번 보였다 (작업 758, docs/chromite/oracle-materialized-view-names.md)
 * - 2026-12-26 테이블 캐시가 구체화된 뷰의 {@code UPDATABLE}도 읽음({@link TableCache#isMaterializedViewsAvailable}): 서버가 데이터 변경을
 *   거절하는 구체화된 뷰의 결과가 편집할 수 있다고 보였다 (작업 760, docs/chromite/oracle-materialized-view-names.md)
 * - 2026-12-26 구체화된 뷰를 지운 뒤 그 테이블을 다시 읽음({@link TableCache#reloadTableOfDropped}): 펼친 Tables 폴더가 없어진 테이블을
 *   보였다 (작업 760, docs/chromite/oracle-materialized-view-names.md)
 * - 2026-12-27 제약 조건 목록이 {@code VALIDATED}와 {@code DEFERRABLE}도 읽음({@link OracleTableConstraint#canMatchSeveralRows}). 문장은 늘지 않는다
 *   (작업 828, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-28 패키지 캐시만의 새로 고침을 지움: 일반 캐시가 목록을 다 읽지 않았을 때에도 한 개체를 다시 읽는다 (작업 982,
 *   docs/chromite/navigator-refresh-dropped-object.md)
 * - 2026-12-28 테이블 캐시가 {@code OBJECT_ID}를 "서버에서도 그 테이블인가" 검사에 줌({@link TableCache#getServerId}) (작업 1111,
 *   docs/chromite/swing-explorer-object-actions.md "바꿀 테이블을 서버에 묻기")
 * - 2026-12-29 외래 키가 가리키는데 목록에 없는 테이블을 서버에서 읽고({@link TableCache#readReferencedTable}), 모델에 없는 열이나 키를 쓰는
 *   키와 인덱스를 테이블에 적음 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 형식 캐시가 목록에 없는 형식 하나를 이름으로 읽을 수 있음({@link DataTypeCache}) (작업 1224, docs/chromite/oracle-new-types.md)
 * - 2026-12-29 Chromite: 제약 조건의 조회가 DEFERRED와 RELY도 읽음({@link OracleTableConstraint#getCheckState}) (작업 1154,
 *   docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 * - 2027-01-02 Chromite: 새로 고치면 사용자가 서버에 있는지 확인함({@link #isDropped}). 서버에서 지운 스키마가 빈 스키마로 남았다 (작업 1084,
 *   docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public class OracleSchema extends OracleGlobalObject implements
    DBSSchema,
    DBPRefreshableObject,
    DBPSystemObject,
    DBSProcedureContainer,
    DBPObjectStatisticsCollector,
    DBPScriptObject,
    DBSVisibilityScopeProvider
{
    private static final Log log = Log.getLog(OracleSchema.class);

    // Synonyms read is very expensive. Exclude them from children by default
    // Children are used in auto-completion which must be fast
    private boolean synonymsAsChildren = false;
    private boolean sequencesAsChildren = false;

    final private TableCache tableCache;
    final private ConstraintCache constraintCache;
    final private ForeignKeyCache foreignKeyCache;
    final public TriggerCache triggerCache;
    final private TableTriggerCache tableTriggerCache;
    final private IndexCache indexCache;
    final private DataTypeCache dataTypeCache;
    final public SequenceCache sequenceCache;
    final public QueueCache queueCache;
    final private PackageCache packageCache;
    final public SynonymCache synonymCache;
    final public DBLinkCache dbLinkCache;
    final private ProceduresCache proceduresCache;
    final public JavaCache javaCache;
    final public JobCache jobCache;
    final private SchedulerJobCache schedulerJobCache;
    final public SchedulerProgramCache schedulerProgramCache;
    final public RecycleBin recycleBin;
    private final OracleSchemaScheduler scheduler = new OracleSchemaScheduler(this);
    private volatile boolean hasStatistics;

    private long id;
    private String name;
    private Date createTime;
    private transient OracleUser user;

    public OracleSchema(OracleDataSource dataSource, long id, String name) {
        this(dataSource, id > 0);
        this.id = id;
        this.name = name;
        this.loadMetadataOptions();
    }


    public OracleSchema(@NotNull OracleDataSource dataSource, @NotNull ResultSet dbResult) {
        this(dataSource, true);
        this.id = JDBCUtils.safeGetLong(dbResult, "USER_ID");
        this.name = JDBCUtils.safeGetString(dbResult, "USERNAME");
        if (CommonUtils.isEmpty(this.name)) {
            log.warn("Empty schema name fetched");
            this.name = "? " + super.hashCode();
        }
        this.createTime = JDBCUtils.safeGetTimestamp(dbResult, "CREATED");
        this.loadMetadataOptions();
    }

    private OracleSchema(@NotNull OracleDataSource dataSource, boolean persisted) {
        super(dataSource, persisted);
        this.tableCache = createTableCache();
        this.constraintCache = createConstraintCache(tableCache);
        this.foreignKeyCache = createForeignKeyCache(tableCache);
        this.triggerCache = new TriggerCache();
        this.tableTriggerCache = createTableTriggerCache(tableCache);
        this.indexCache = createIndexCache(tableCache);
        this.dataTypeCache = createDataTypeCache();
        this.sequenceCache = new SequenceCache();
        this.queueCache = new QueueCache();
        this.packageCache = createPackageCache();
        this.synonymCache = new SynonymCache();
        this.dbLinkCache = new DBLinkCache();
        this.proceduresCache = createProceduresCache();
        this.javaCache = new JavaCache();
        this.jobCache = new JobCache();
        this.schedulerJobCache = createSchedulerJobCache();
        this.schedulerProgramCache = new SchedulerProgramCache();
        this.recycleBin = new RecycleBin();
    }

    private void loadMetadataOptions() {
        DBPConnectionConfiguration cfg = this.getDataSource().getContainer().getConnectionConfiguration();
        synonymsAsChildren = CommonUtils.getBoolean(cfg.getProviderProperty(OracleConstants.PROP_SEARCH_METADATA_IN_SYNONYMS));
        sequencesAsChildren = CommonUtils.getBoolean(cfg.getProviderProperty(OracleConstants.PROP_SEARCH_METADATA_IN_SEQUENCES));
    }

    public boolean isPublic()
    {
        return OracleConstants.USER_PUBLIC.equals(this.name);
    }

    @Property(order = 200)
    public long getId()
    {
        return id;
    }

    @Property(order = 190)
    public Date getCreateTime() {
        return createTime;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, order = 1)
    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return null;
    }

    /**
     * User reference never read directly from database.
     * It is used by managers to create/delete/alter schemas
     * @return user reference or null
     */
    public OracleUser getUser()
    {
        return user;
    }

    public void setUser(OracleUser user)
    {
        this.user = user;
    }

    @Association
    public Collection<OracleTableIndex> getIndexes(DBRProgressMonitor monitor)
        throws DBException
    {
        return getIndexCache().getObjects(monitor, this, null);
    }

    @Association
    public Collection<? extends OracleTable> getTables(DBRProgressMonitor monitor)
        throws DBException
    {
        return getTableCache().getTypedObjects(monitor, this, OracleTable.class);
    }

    public OracleTable getTable(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return getTableCache().getObject(monitor, this, name, OracleTable.class);
    }

    @Association
    public Collection<OracleView> getViews(DBRProgressMonitor monitor)
        throws DBException
    {
        return getTableCache().getTypedObjects(monitor, this, OracleView.class);
    }

    public OracleView getView(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return getTableCache().getObject(monitor, this, name, OracleView.class);
    }

    @Association
    public Collection<OracleMaterializedView> getMaterializedViews(DBRProgressMonitor monitor)
        throws DBException
    {
        return getTableCache().getTypedObjects(monitor, this, OracleMaterializedView.class);
    }

    @Association
    public OracleMaterializedView getMaterializedView(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return getTableCache().getObject(monitor, this, name, OracleMaterializedView.class);
    }

    public TableCache getTableCache() {
        return tableCache;
    }

    public ConstraintCache getConstraintCache() {
        return constraintCache;
    }

    public ForeignKeyCache getForeignKeyCache() {
        return foreignKeyCache;
    }

    public IndexCache getIndexCache() {
        return indexCache;
    }

    public TableTriggerCache getTableTriggerCache() {
        return tableTriggerCache;
    }

    public DataTypeCache getDataTypeCache() {
        return dataTypeCache;
    }

    public PackageCache getPackageCache() {
        return packageCache;
    }

    public ProceduresCache getProceduresCache() {
        return proceduresCache;
    }

    public SchedulerJobCache getSchedulerJobCache() {
        return schedulerJobCache;
    }

    @NotNull
    protected TableCache createTableCache() {
        return new TableCache();
    }

    @NotNull
    protected ConstraintCache createConstraintCache(@NotNull TableCache tableCache) {
        return new ConstraintCache(tableCache);
    }

    @NotNull
    protected ForeignKeyCache createForeignKeyCache(@NotNull TableCache tableCache) {
        return new ForeignKeyCache(tableCache);
    }

    @NotNull
    protected TableTriggerCache createTableTriggerCache(@NotNull TableCache tableCache) {
        return new TableTriggerCache(tableCache);
    }

    @NotNull
    protected IndexCache createIndexCache(@NotNull TableCache tableCache) {
        return new IndexCache(tableCache);
    }

    @NotNull
    protected DataTypeCache createDataTypeCache() {
        return new DataTypeCache();
    }

    @NotNull
    protected PackageCache createPackageCache() {
        return new PackageCache();
    }

    @NotNull
    protected ProceduresCache createProceduresCache() {
        return new ProceduresCache();
    }

    @NotNull
    protected SchedulerJobCache createSchedulerJobCache() {
        return new SchedulerJobCache();
    }

    @Association
    public Collection<OracleDataType> getDataTypes(DBRProgressMonitor monitor)
        throws DBException
    {
        return getDataTypeCache().getAllObjects(monitor, this);
    }

    /**
     * OracleTable or its children classes can be created by this method.
     */
    public OracleTable createTableImpl(@NotNull DBRProgressMonitor monitor, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult) {
        return new OracleTable(monitor, owner, dbResult);
    }

    public OracleDataType getDataType(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        OracleDataType type = isPublic() ? getTypeBySynonym(monitor, name) : getDataTypeCache().getObject(monitor, this, name);
        if (type == null) {
            if (!isPublic()) {
                return getTypeBySynonym(monitor, name);
            }
        }
        return type;
    }

    @Nullable
    private OracleDataType getTypeBySynonym(DBRProgressMonitor monitor, String name) throws DBException {
        final OracleSynonym synonym = synonymCache.getObject(monitor, this, name);
        if (synonym != null && synonym.getObjectType() == OracleObjectType.TYPE) {
            Object object = synonym.getObject(monitor);
            if (object instanceof OracleDataType) {
                return (OracleDataType)object;
            }
        }
        return null;
    }

    @Association
    public Collection<OracleQueue> getQueues(DBRProgressMonitor monitor)
        throws DBException
    {
        return queueCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleSequence> getSequences(DBRProgressMonitor monitor)
        throws DBException
    {
        return sequenceCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<OraclePackage> getPackages(DBRProgressMonitor monitor)
        throws DBException
    {
        return getPackageCache().getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleProcedureStandalone> getProceduresOnly(DBRProgressMonitor monitor) throws DBException {
        return getProcedures(monitor)
            .stream()
            .filter(proc -> proc.getProcedureType() == DBSProcedureType.PROCEDURE)
            .collect(Collectors.toList());
    }

    @Association
    public Collection<OracleProcedureStandalone> getFunctionsOnly(DBRProgressMonitor monitor) throws DBException {
        return getProcedures(monitor)
            .stream()
            .filter(proc -> proc.getProcedureType() == DBSProcedureType.FUNCTION)
            .collect(Collectors.toList());
    }

    @Association
    public Collection<OracleProcedureStandalone> getProcedures(DBRProgressMonitor monitor)
        throws DBException
    {
        return getProceduresCache().getAllObjects(monitor, this);
    }

    @Override
    public OracleProcedureStandalone getProcedure(DBRProgressMonitor monitor, String uniqueName) throws DBException {
        return getProceduresCache().getObject(monitor, this, uniqueName);
    }

    @Association
    public Collection<OracleSynonym> getSynonyms(DBRProgressMonitor monitor)
        throws DBException
    {
        return synonymCache.getAllObjects(monitor, this);
    }

    @Association
    public OracleSynonym getSynonym(DBRProgressMonitor monitor, String name)
        throws DBException
    {
        return synonymCache.getObject(monitor, this, name);
    }

    @Association
    public Collection<OracleSchemaTrigger> getTriggers(DBRProgressMonitor monitor)
        throws DBException
    {
        return triggerCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleTableTrigger> getTableTriggers(DBRProgressMonitor monitor)
            throws DBException
    {
        // The cache also holds the views' triggers, which the Table triggers folder doesn't list
        return getTableTriggerCache().getAllObjects(monitor, this).stream()
            .filter(trigger -> !(trigger.getTable() instanceof OracleView))
            .collect(Collectors.toList());
    }

    @Association
    public Collection<OracleDBLink> getDatabaseLinks(DBRProgressMonitor monitor)
        throws DBException
    {
        return dbLinkCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleJavaClass> getJavaClasses(DBRProgressMonitor monitor)
        throws DBException
    {
        return javaCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleJob> getJobs(@NotNull DBRProgressMonitor monitor) throws DBException {
        return jobCache.getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleSchedulerJob> getSchedulerJobs(DBRProgressMonitor monitor)
            throws DBException
    {
        return getSchedulerJobCache().getAllObjects(monitor, this);
    }

    @Association
    public Collection<OracleSchedulerProgram> getSchedulerPrograms(DBRProgressMonitor monitor)
            throws DBException
    {
        return schedulerProgramCache.getAllObjects(monitor, this);
    }

    /**
     * The Chromite items of the Scheduler folder: schedules, job run details and running jobs.
     */
    @NotNull
    public OracleSchemaScheduler getScheduler() {
        return scheduler;
    }

    @Association
    public Collection<OracleRecycledObject> getRecycledObjects(DBRProgressMonitor monitor)
        throws DBException
    {
        return recycleBin.getAllObjects(monitor, this);
    }

    @Property(order = 90)
    public OracleUser getSchemaUser(DBRProgressMonitor monitor) throws DBException {
        return getDataSource().getUser(monitor, name);
    }

    @Override
    public Collection<DBSObject> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<DBSObject> children = new ArrayList<>(getTableCache().getAllObjects(monitor, this));
        if (synonymsAsChildren) {
            children.addAll(synonymCache.getAllObjects(monitor, this));
        }
        if (sequencesAsChildren) {
            children.addAll(sequenceCache.getAllObjects(monitor, this));
        }
        children.addAll(getPackageCache().getAllObjects(monitor, this));
        return children;
    }

    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName)
        throws DBException
    {
        final OracleTableBase table = getTableCache().getObject(monitor, this, childName);
        if (table != null) {
            return table;
        }
        if (synonymsAsChildren) {
            OracleSynonym synonym = synonymCache.getObject(monitor, this, childName);
            if (synonym != null) {
                return synonym;
            }
        }
        if (sequencesAsChildren) {
            OracleSequence sequence = sequenceCache.getObject(monitor, this, childName);
            if (sequence != null) {
                return sequence;
            }
        }
        return getPackageCache().getObject(monitor, this, childName);
    }

    @NotNull
    @Override
    public Class<? extends DBSEntity> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) {
        return OracleTable.class;
    }

    @NotNull
    @Override
    public List<DBSObjectContainer> getPublicScopes(@NotNull DBRProgressMonitor monitor) {
        return List.of(this.getDataSource().getPublicSchema());
    }

    @Override
    public synchronized void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope)
        throws DBException
    {
        monitor.subTask("Cache tables");
        getTableCache().getAllObjects(monitor, this);
        if ((scope & STRUCT_ATTRIBUTES) != 0) {
            monitor.subTask("Cache table columns");
            getTableCache().loadChildren(monitor, this, null);
        }
        if ((scope & STRUCT_ASSOCIATIONS) != 0) {
            monitor.subTask("Cache table indexes");
            getIndexCache().getObjects(monitor, this, null);
            monitor.subTask("Cache table constraints");
            getConstraintCache().getObjects(monitor, this, null);
            getForeignKeyCache().getObjects(monitor, this, null);
            getTableTriggerCache().getAllObjects(monitor, this);
        }
    }

    @Override
    public synchronized DBSObject refreshObject(@NotNull DBRProgressMonitor monitor)
        throws DBException
    {
        hasStatistics = false;
        getTableCache().clearCache();
        getForeignKeyCache().clearCache();
        getConstraintCache().clearCache();
        getIndexCache().clearCache();
        getPackageCache().clearCache();
        getProceduresCache().clearCache();
        triggerCache.clearCache();
        getTableTriggerCache().clearCache();
        getDataTypeCache().clearCache();
        sequenceCache.clearCache();
        synonymCache.clearCache();
        getSchedulerJobCache().clearCache();
        scheduler.clearCache();
        recycleBin.clearCache();
        jobCache.clearCache();
        if (isDropped(monitor)) {
            getDataSource().schemaCache.removeObject(this, false);
            return null;
        }
        return this;
    }

    /**
     * Whether the server no longer has the schema's user. ALL_USERS has every user for every login. A failed read tells
     * nothing, so the schema stays.
     */
    private boolean isDropped(@NotNull DBRProgressMonitor monitor) {
        if (!isPersisted() || OracleConstants.USER_PUBLIC.equals(getName())) {
            // PUBLIC is no user
            return false;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Check schema");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT 1 FROM " + OracleUtils.getSysSchemaPrefix(getDataSource()) + "ALL_USERS WHERE USERNAME=?")
        ) {
            dbStat.setString(1, getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                return !dbResult.next();
            }
        } catch (DBException | SQLException e) {
            log.debug("Can't check whether schema '" + getName() + "' exists", e);
            return false;
        }
    }

    @Override
    public boolean isSystem()
    {
        return ArrayUtils.contains(OracleConstants.SYSTEM_SCHEMAS, getName());
    }

    @Override
    public String toString()
    {
        return "Schema " + name;
    }

    void resetStatistics() {
        this.hasStatistics = false;
    }

    public static OracleTableColumn getTableColumn(JDBCSession session, OracleTableBase parent, ResultSet dbResult,String columnName) throws DBException
    {

        OracleTableColumn tableColumn = columnName == null ? null : parent.getAttribute(session.getProgressMonitor(), columnName);
        if (tableColumn == null) {
            log.debug("Column '" + columnName + "' not found in table '" + parent.getName() + "'");
        }
        return tableColumn;
    }

    /**
     * The name to note for a column of a key or an index that the model doesn't have, null for an attribute of an object
     * column ({@code "ADDR"."CITY"}), which is no column of the table's list. The hidden column of an expression is one.
     */
    @Nullable
    protected static String toMissingColumn(@NotNull String columnName) {
        return columnName.indexOf('"') >= 0 ? null : columnName;
    }

    ///////////////////////////////////
    // Statistics

    @Override
    public boolean isStatisticsCollected() {
        return hasStatistics;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasStatistics && !forceRefresh) {
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table status")) {
            boolean hasDBA = getDataSource().isViewAvailable(monitor, OracleConstants.SCHEMA_SYS, "DBA_SEGMENTS");
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT SEGMENT_NAME,SUM(bytes) TABLE_SIZE\n" +
                    "FROM " + OracleUtils.getSysSchemaPrefix(getDataSource()) + (hasDBA ? "DBA_SEGMENTS" : "USER_SEGMENTS") + " s\n" +
                    "WHERE S.SEGMENT_TYPE='TABLE'"  + (hasDBA ? " AND s.OWNER = ?" : "") + "\n" +
                    "GROUP BY SEGMENT_NAME"))
            {
                if (hasDBA) {
                    dbStat.setString(1, getName());
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String tableName = dbResult.getString(1);
                        long bytes = dbResult.getLong(2);
                        OracleTable table = getTable(monitor, tableName);
                        if (table != null) {
                            table.fetchTableSize(dbResult);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading table statistics", e);
        } finally {
            for (OracleTableBase table : getTableCache().getCachedObjects()) {
                if (table instanceof OracleTable && !((OracleTable) table).hasStatistics()) {
                    ((OracleTable) table).setTableSize(0L);
                }
            }
            hasStatistics = true;
        }
    }

    /**
     * The DDL of the user and of every object of the schema, in an order that runs in an empty schema:
     * <ol>
     *     <li>private synonyms: Oracle does not check a synonym's target, and views, materialized views and PL/SQL may read
     *     through one;</li>
     *     <li>type specifications, each after the types of this schema it uses;</li>
     *     <li>sequences, as column defaults use them (not the system sequences of identity columns, which come with their
     *     column);</li>
     *     <li>tables in foreign key order, with their indexes and triggers as their own DDL writes them; tables that refer to
     *     each other in a cycle without their foreign keys, then the foreign keys (as {@link DBStructUtils#generateTableListDDL});
     *     not the container tables of materialized views, which come with the materialized view, nor nested tables;</li>
     *     <li>package specifications, standalone procedures and functions, views and materialized views, each after the ones of
     *     this schema it uses as the server records it ({@code ALL_DEPENDENCIES}), otherwise PL/SQL first: Oracle creates
     *     PL/SQL that uses a missing object with compilation errors and compiles it again when it is used, but refuses a
     *     materialized view (and a view without {@code FORCE}) on a missing object;</li>
     *     <li>type bodies and package bodies, which may use everything above;</li>
     *     <li>schema and database triggers, last, so that a trigger on the schema's DDL does not fire while the script runs.</li>
     * </ol>
     * Each object's text is the text of its own DDL (as its DDL tab shows it). An object whose DDL can't be read is written
     * as a comment line with the error, and the rest goes on. So are the dependencies and the table order when they can't be
     * read: the objects are then written in the default order.
     */
    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder sql = new StringBuilder();
        SQLDialect dialect = getDataSource().getSQLDialect();
        sql.append(SQLUtils.toCommentLines(getDataSource(), "DROP USER " + DBUtils.getQuotedIdentifier(this) + ";")).append("\n\n");
        sql.append("CREATE USER ").append(DBUtils.getQuotedIdentifier(this)).append("\n-- IDENTIFIED BY <password>\n").append(";\n");

        // Show DDL for all schema objects
        monitor.beginTask("Cache schema", 1);
        cacheStructure(monitor, DBSObjectContainer.STRUCT_ALL);
        monitor.done();

        Map<String, List<String>> dependencies = readObjectDependencies(monitor, sql, dialect);

        // PUBLIC's synonyms are the public synonyms of every schema, not objects of this one
        if (!monitor.isCanceled() && !isPublic()) {
            Collection<OracleSynonym> synonyms = readSchemaDDLPart(sql, "Synonyms", () -> getSynonyms(monitor));
            if (synonyms != null) {
                monitor.beginTask("Load synonyms", synonyms.size());
                for (OracleSynonym synonym : synonyms) {
                    OracleUtils.addDDLLine(sql, synonym.getObjectDefinitionText(monitor, options), dialect);
                    monitor.worked(1);
                    if (monitor.isCanceled()) {
                        break;
                    }
                }
                monitor.done();
            }
        }

        List<OracleDataType> dataTypes = new ArrayList<>();
        if (!monitor.isCanceled()) {
            List<OracleDataType> typesInOrder = readSchemaDDLPart(sql, "Types", () -> getDataTypesInCreateOrder(monitor, dependencies));
            if (typesInOrder != null) {
                dataTypes = typesInOrder;
            }
            monitor.beginTask("Load data types", dataTypes.size());
            for (OracleDataType dataType : dataTypes) {
                monitor.subTask(dataType.getName());
                addObjectDDL(sql, "Type", dataType, () -> dataType.getObjectDefinitionText(monitor, options), dialect);
                monitor.worked(1);
                if (monitor.isCanceled()) {
                    break;
                }
            }
            monitor.done();
        }

        if (!monitor.isCanceled()) {
            Collection<OracleSequence> sequences = readSchemaDDLPart(sql, "Sequences", () -> getSequences(monitor));
            if (sequences != null) {
                monitor.beginTask("Load sequences", sequences.size());
                for (OracleSequence sequence : sequences) {
                    if (sequence.getIdentityOf() != null) {
                        // Made by its identity column: created here too, the column would make a second one
                        continue;
                    }
                    monitor.subTask(sequence.getName());
                    addObjectDDL(sql, "Sequence", sequence, () -> sequence.getObjectDefinitionText(monitor, options), dialect);
                    monitor.worked(1);
                    if (monitor.isCanceled()) {
                        break;
                    }
                }
                monitor.done();
            }
        }

        // Package specifications, standalone routines, views and materialized views, written together after the tables
        Map<String, DBSObject> sourceObjects = new LinkedHashMap<>();
        if (!monitor.isCanceled()) {
            List<OracleTableBase> tablesOrViews = readSchemaDDLPart(sql, "Tables", () -> getTableCache().getAllObjects(monitor, this));
            if (tablesOrViews != null) {
                Set<String> materializedViewNames = new HashSet<>();
                for (OracleTableBase tableBase : tablesOrViews) {
                    if (tableBase instanceof OracleMaterializedView) {
                        materializedViewNames.add(tableBase.getName());
                    }
                }
                List<OracleTableBase> tables = new ArrayList<>();
                List<OracleTableBase> views = new ArrayList<>();
                for (OracleTableBase tableBase : tablesOrViews) {
                    if (tableBase instanceof OracleView || tableBase instanceof OracleMaterializedView) {
                        views.add(tableBase);
                    } else if (tableBase instanceof OracleTable table && table.isNested()) {
                        // Created by its column of a collection type (and ORA-31603 to DBMS_METADATA)
                    } else if (!materializedViewNames.contains(tableBase.getName())) {
                        // A materialized view's container table has its name and comes with it
                        tables.add(tableBase);
                    }
                }
                addTablesDDL(monitor, sql, tables, options, dialect);
                for (OracleTableBase view : views) {
                    sourceObjects.put(view.getName(), view);
                }
            }
        }
        if (!monitor.isCanceled()) {
            // In the default order (no dependencies read) PL/SQL comes before the views: see the method comment
            Map<String, DBSObject> plsqlObjects = new LinkedHashMap<>();
            Collection<OraclePackage> packages = readSchemaDDLPart(sql, "Packages", () -> getPackages(monitor));
            if (packages != null) {
                for (OraclePackage oraclePackage : packages) {
                    plsqlObjects.put(oraclePackage.getName(), oraclePackage);
                }
            }
            Collection<OracleProcedureStandalone> procedures = readSchemaDDLPart(sql, "Procedures", () -> getProcedures(monitor));
            if (procedures != null) {
                for (OracleProcedureStandalone procedure : procedures) {
                    plsqlObjects.put(procedure.getName(), procedure);
                }
            }
            plsqlObjects.putAll(sourceObjects);
            sourceObjects = plsqlObjects;
        }

        if (!monitor.isCanceled()) {
            List<DBSObject> objectsInOrder = new ArrayList<>();
            Set<String> visited = new HashSet<>();
            for (String name : sourceObjects.keySet()) {
                addInCreateOrder(name, sourceObjects, dependencies, visited, objectsInOrder);
            }
            monitor.beginTask("Load packages, procedures and views", objectsInOrder.size());
            for (DBSObject object : objectsInOrder) {
                monitor.subTask(object.getName());
                addObjectDDL(sql, getSourceObjectKind(object), object, () -> ((DBPScriptObject) object).getObjectDefinitionText(monitor, options), dialect);
                monitor.worked(1);
                if (monitor.isCanceled()) {
                    break;
                }
            }
            monitor.done();
        }

        if (!monitor.isCanceled()) {
            monitor.beginTask("Load type bodies", dataTypes.size());
            for (OracleDataType dataType : dataTypes) {
                monitor.subTask(dataType.getName());
                addObjectDDL(sql, "Type body", dataType, () -> dataType.getExtendedDefinitionText(monitor), dialect);
                monitor.worked(1);
                if (monitor.isCanceled()) {
                    break;
                }
            }
            monitor.done();
        }

        if (!monitor.isCanceled()) {
            List<OraclePackage> packages = new ArrayList<>();
            for (DBSObject object : sourceObjects.values()) {
                if (object instanceof OraclePackage oraclePackage) {
                    packages.add(oraclePackage);
                }
            }
            monitor.beginTask("Load package bodies", packages.size());
            for (OraclePackage oraclePackage : packages) {
                monitor.subTask(oraclePackage.getName());
                addObjectDDL(sql, "Package body", oraclePackage, () -> oraclePackage.getExtendedDefinitionText(monitor), dialect);
                monitor.worked(1);
                if (monitor.isCanceled()) {
                    break;
                }
            }
            monitor.done();
        }

        if (!monitor.isCanceled()) {
            Collection<OracleSchemaTrigger> triggers = readSchemaDDLPart(sql, "Triggers", () -> getTriggers(monitor));
            if (triggers != null) {
                monitor.beginTask("Load triggers", triggers.size());
                for (OracleSchemaTrigger trigger : triggers) {
                    monitor.subTask(trigger.getName());
                    addObjectDDL(sql, "Trigger", trigger, () -> trigger.getObjectDefinitionText(monitor, options), dialect);
                    monitor.worked(1);
                    if (monitor.isCanceled()) {
                        break;
                    }
                }
                monitor.done();
            }
        }

        return sql.toString();
    }

    /**
     * The tables of the schema DDL: the tables in foreign key order, then the tables that refer to each other in a cycle,
     * without their foreign keys and then only their foreign keys (all of each table's DDL if the options keep foreign keys in
     * the CREATE TABLE statement), as {@link DBStructUtils#generateTableListDDL} writes a table list.
     */
    private void addTablesDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull StringBuilder sql,
        @NotNull List<OracleTableBase> tables,
        @NotNull Map<String, Object> options,
        @NotNull SQLDialect dialect
    ) throws DBException {
        List<OracleTableBase> orderedTables = new ArrayList<>();
        List<OracleTableBase> cyclicTables = new ArrayList<>();
        try {
            DBStructUtils.sortTableList(monitor, tables, orderedTables, cyclicTables, new ArrayList<>());
        } catch (DBException e) {
            if (e instanceof DBInterruptedException) {
                throw e;
            }
            // The tables keep the navigator's order; the comment line says why they may not run in that order
            log.debug("Can't sort the tables of schema " + getName(), e);
            OracleUtils.addDDLLine(sql, OracleUtils.makeReadErrorComment(getDataSource(), "Table order (navigator order)", e), dialect);
            orderedTables = tables;
            cyclicTables = new ArrayList<>();
        }
        OracleDDLFormat ddlFormat = OracleDDLFormat.getCurrentFormat(getDataSource());
        Map<String, Object> optionsNoFK = new HashMap<>(options);
        Map<String, Object> optionsOnlyFK = new HashMap<>(options);
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SEPARATE_FOREIGN_KEYS_STATEMENTS, true)) {
            optionsNoFK.put(DBPScriptObject.OPTION_DDL_SKIP_FOREIGN_KEYS, true);
            optionsOnlyFK.put(DBPScriptObject.OPTION_DDL_ONLY_FOREIGN_KEYS, true);
        } else {
            orderedTables.addAll(cyclicTables);
            cyclicTables.clear();
        }
        monitor.beginTask("Read tables DDL", orderedTables.size() + cyclicTables.size() * 2);
        for (OracleTableBase table : orderedTables) {
            monitor.subTask("Load table '" + table.getName() + "' DDL");
            addObjectDDL(sql, "Table", table, () -> table.getDDL(monitor, ddlFormat, options), dialect);
            monitor.worked(1);
            if (monitor.isCanceled()) {
                break;
            }
        }
        for (OracleTableBase table : cyclicTables) {
            if (monitor.isCanceled()) {
                break;
            }
            monitor.subTask("Load table '" + table.getName() + "' DDL");
            addObjectDDL(sql, "Table", table, () -> table.getDDL(monitor, ddlFormat, optionsNoFK), dialect);
            monitor.worked(1);
        }
        for (OracleTableBase table : cyclicTables) {
            if (monitor.isCanceled()) {
                break;
            }
            monitor.subTask("Load table '" + table.getName() + "' foreign keys");
            addObjectDDL(sql, "Foreign keys of table", table, () -> table.getDDL(monitor, ddlFormat, optionsOnlyFK), dialect);
            monitor.worked(1);
        }
        monitor.done();
    }

    /**
     * The schema's own types (not the predefined ones), each after the types of this schema it uses, otherwise in the
     * navigator's order. Types that use each other (through {@code REF}) need an incomplete type first: the cycle is cut.
     */
    @NotNull
    private List<OracleDataType> getDataTypesInCreateOrder(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Map<String, List<String>> dependencies
    ) throws DBException {
        Map<String, OracleDataType> types = new LinkedHashMap<>();
        for (OracleDataType dataType : getDataTypes(monitor)) {
            if (!dataType.isPredefined()) {
                types.put(dataType.getName(), dataType);
            }
        }
        List<OracleDataType> ordered = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        for (String name : types.keySet()) {
            addInCreateOrder(name, types, dependencies, visited, ordered);
        }
        return ordered;
    }

    /**
     * The objects of this schema each object of this schema uses, by name, as the server records them: types, tables, views,
     * sequences, synonyms, procedures, functions and packages share one namespace, and a view on a materialized view records
     * its container table, which has the materialized view's name. The bodies are left out: they come after every
     * specification. Empty if the dependencies can't be read, with a read-error comment line in {@code sql}: the DDL is still
     * complete, in the default order.
     */
    @NotNull
    private Map<String, List<String>> readObjectDependencies(
        @NotNull DBRProgressMonitor monitor,
        @NotNull StringBuilder sql,
        @NotNull SQLDialect dialect
    ) throws DBCException {
        Map<String, List<String>> dependencies = new HashMap<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read schema object dependencies")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT NAME, REFERENCED_NAME FROM " + OracleUtils.getAdminAllViewPrefix(monitor, getDataSource(), "DEPENDENCIES") +
                "\nWHERE OWNER = ? AND REFERENCED_OWNER = ? AND REFERENCED_LINK_NAME IS NULL" +
                "\nAND TYPE NOT IN ('PACKAGE BODY', 'TYPE BODY') AND REFERENCED_TYPE NOT IN ('PACKAGE BODY', 'TYPE BODY')")) {
                dbStat.setString(1, getName());
                dbStat.setString(2, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String name = dbResult.getString(1);
                        String referencedName = dbResult.getString(2);
                        if (name != null && referencedName != null && !name.equals(referencedName)) {
                            dependencies.computeIfAbsent(name, key -> new ArrayList<>()).add(referencedName);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            log.warn("Can't read the dependencies of the objects of schema " + getName(), e);
            OracleUtils.addDDLLine(sql, OracleUtils.makeReadErrorComment(getDataSource(), "Object dependencies (default order)",
                new DBDatabaseException(e, getDataSource())), dialect);
        }
        return dependencies;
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

    /**
     * Reads a part of the schema DDL. A read error other than a cancel is written in its place as a comment line, and
     * {@code null} is returned: the schema DDL goes on with the other parts.
     */
    @Nullable
    private <T> T readSchemaDDLPart(@NotNull StringBuilder sql, @NotNull String part, @NotNull SchemaDDLReader<T> reader) throws DBException {
        try {
            return reader.read();
        } catch (DBException e) {
            if (e instanceof DBInterruptedException) {
                throw e;
            }
            log.debug("Can't read " + part + " of the DDL of schema " + getName(), e);
            OracleUtils.addDDLLine(sql, OracleUtils.makeReadErrorComment(getDataSource(), part, e), getDataSource().getSQLDialect());
            return null;
        }
    }

    private void addObjectDDL(
        @NotNull StringBuilder sql,
        @NotNull String kind,
        @NotNull DBSObject object,
        @NotNull SchemaDDLReader<String> reader,
        @NotNull SQLDialect dialect
    ) throws DBException {
        String part = kind + " " + DBUtils.getObjectFullName(object, DBPEvaluationContext.DDL);
        OracleUtils.addDDLLine(sql, readSchemaDDLPart(sql, part, reader), dialect);
    }

    @NotNull
    private static String getSourceObjectKind(@NotNull DBSObject object) {
        if (object instanceof OraclePackage) {
            return "Package";
        } else if (object instanceof OracleProcedureStandalone procedure) {
            return procedure.getProcedureType() == DBSProcedureType.FUNCTION ? "Function" : "Procedure";
        } else if (object instanceof OracleMaterializedView) {
            return "Materialized view";
        }
        return "View";
    }

    @FunctionalInterface
    private interface SchemaDDLReader<T> {
        T read() throws DBException;
    }



    /**
     * Tables, views and materialized views. A materialized view and the table that holds its rows have the same name, and both are
     * in the list: the name alone does not tell which of them an object is. A lookup by name gives one of the two.
     */
    public class TableCache extends JDBCStructLookupCache<OracleSchema, OracleTableBase, OracleTableColumn> {

        // The names of referenced tables that the server was asked for in vain since the list was read. The user may have no
        // right to see such a table: a foreign key must not cost a query each time it is read
        private final Set<String> unreadReferences = ConcurrentHashMap.newKeySet();

        protected TableCache()
        {
            super(OracleConstants.COLUMN_OBJECT_NAME);
            setListOrderComparator(DBUtils.nameComparator());
        }

        /**
         * Reads a table that a foreign key references and the list doesn't have: another connection may have created it since.
         * It is added to the list, whose objects stay. Without success the name isn't asked for again until the next refresh.
         *
         * @return the table of that name in the list
         */
        @Nullable
        OracleTableBase readReferencedTable(@NotNull DBRProgressMonitor monitor, @NotNull OracleSchema owner, @NotNull String tableName)
            throws DBException {
            if (monitor.isForceCacheUsage() || unreadReferences.contains(tableName)) {
                return null;
            }
            OracleTableBase table = getObject(new MissingObjectReadMonitor(monitor), owner, tableName);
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

        @Override
        protected long getServerId(@NotNull OracleTableBase object) {
            return object.getObjectId();
        }

        @Override
        protected boolean isSameObject(@NotNull OracleTableBase cachedObject, @NotNull OracleTableBase newObject) {
            return cachedObject.getClass() == newObject.getClass() && super.isSameObject(cachedObject, newObject);
        }

        @Nullable
        @Override
        public OracleTableBase refreshObject(@NotNull DBRProgressMonitor monitor, @NotNull OracleSchema owner, @NotNull OracleTableBase oldObject)
            throws DBException
        {
            OracleTableBase object = super.refreshObject(monitor, owner, oldObject);
            if (object == null || object.getClass() == oldObject.getClass()) {
                return object;
            }
            // The list was read again and the name led to the other object
            for (OracleTableBase cachedObject : getCachedObjects()) {
                if (isSameObject(cachedObject, oldObject)) {
                    return cachedObject;
                }
            }
            return null;
        }

        @Override
        public void removeObject(@NotNull OracleTableBase object, boolean resetFullCache) {
            // Only the server knows whether the table of a dropped materialized view is gone too (not one it was created on:
            // ON PREBUILT TABLE), so the list is read again. That would lose objects not saved yet
            super.removeObject(object, resetFullCache ||
                object instanceof OracleMaterializedView && object.isPersisted() &&
                    getCachedObjects().stream().allMatch(OracleTableBase::isPersisted));
        }

        /**
         * Reads the table of a materialized view that the server has just dropped. A table that is gone too leaves the list and
         * the navigator, where the Tables folder shows it; one that stays (ON PREBUILT TABLE) is an ordinary table from now on.
         */
        public void reloadTableOfDropped(@NotNull DBRProgressMonitor monitor, @NotNull OracleMaterializedView view) throws DBException {
            for (OracleTableBase table : List.copyOf(getCachedObjects())) {
                if (table instanceof OracleTable && table.isPersisted() && table.getName().equals(view.getName())) {
                    OracleTableBase reloaded = reloadObject(monitor, OracleSchema.this, table, null);
                    if (reloaded == null) {
                        removeObject(table, false);
                        DBUtils.fireObjectRemove(table);
                    } else {
                        deepCopyCachedObject(reloaded, table);
                    }
                }
            }
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner, @Nullable OracleTableBase object, @Nullable String objectName) throws SQLException {
            String tableOper = "=";

            boolean hasAllAllTables = owner.getDataSource().isViewAvailable(session.getProgressMonitor(), null, "ALL_ALL_TABLES");
            boolean useAlternativeQuery = CommonUtils.toBoolean(getDataSource().getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_METADATA_USE_ALTERNATIVE_TABLE_QUERY));
            String tablesSource = hasAllAllTables ? "ALL_TABLES" : "TABLES";
            String tableTypeColumns = hasAllAllTables ? "t.TABLE_TYPE_OWNER,t.TABLE_TYPE" : "NULL as TABLE_TYPE_OWNER, NULL as TABLE_TYPE";
            boolean readMaterializedViews = isMaterializedViewsAvailable(session.getProgressMonitor());

            JDBCPreparedStatement dbStat;
            if (!useAlternativeQuery) {
                dbStat = session.prepareStatement("SELECT " + OracleUtils.getSysCatalogHint(owner.getDataSource()) +
                        " O.*,\n" +
                        tableTypeColumns + ",t.TABLESPACE_NAME,t.PARTITIONED,t.IOT_TYPE,t.IOT_NAME,t.TEMPORARY,t.SECONDARY,t.NESTED,t.NUM_ROWS" +
                        (readMaterializedViews ? ",mv.UPDATABLE AS " + OracleConstants.COLUMN_MVIEW_UPDATABLE : "") + "\n" +
                        "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "OBJECTS") + " O\n" +
                        ", " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), tablesSource) +
                        " t" +
                        (readMaterializedViews ? ", " +
                            OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), OracleConstants.VIEW_MVIEWS) + " mv" : "") +
                        " WHERE t.OWNER(+) = O.OWNER AND t.TABLE_NAME(+) = o.OBJECT_NAME\n" +
                        (readMaterializedViews ? "AND mv.OWNER(+) = O.OWNER AND mv.CONTAINER_NAME(+) = O.OBJECT_NAME\n" : "") +
                        "AND O.OWNER=? AND O.OBJECT_TYPE IN ('TABLE', 'VIEW', 'MATERIALIZED VIEW')" +
                        (object == null && objectName == null ? "" : " AND O.OBJECT_NAME" + tableOper + "?") +
                        (object instanceof OracleTable ? " AND O.OBJECT_TYPE='TABLE'" : "") +
                        (object instanceof OracleView ? " AND O.OBJECT_TYPE='VIEW'" : "") +
                        (object instanceof OracleMaterializedView ? " AND O.OBJECT_TYPE='MATERIALIZED VIEW'" : ""));
                dbStat.setString(1, owner.getName());
                if (object != null || objectName != null)
                    dbStat.setString(2, object != null ? object.getName() : objectName);
                return dbStat;
            } else {
                return getAlternativeTableStatement(session, owner, object, objectName, tablesSource, tableTypeColumns, readMaterializedViews);
            }
        }

        /**
         * Whether the server lists its materialized views (ALL_MVIEWS): a server that only speaks Oracle's protocol may not,
         * and the table list must not fail there.
         */
        private boolean isMaterializedViewsAvailable(@NotNull DBRProgressMonitor monitor) {
            return getDataSource().isViewAvailable(monitor, OracleConstants.SCHEMA_SYS, "ALL_" + OracleConstants.VIEW_MVIEWS);
        }

        @Override
        protected OracleTableBase fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            final String tableType = JDBCUtils.safeGetString(dbResult, OracleConstants.COLUMN_OBJECT_TYPE);
            if ("TABLE".equals(tableType)) {
                return owner.createTableImpl(session.getProgressMonitor(), owner, dbResult);
            } else if ("MATERIALIZED VIEW".equals(tableType)) {
                return new OracleMaterializedView(owner, dbResult);
            } else {
                return new OracleView(owner, dbResult);
            }
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner, @Nullable OracleTableBase forTable)
            throws SQLException
        {
            boolean readColumnComments = CommonUtils.toBoolean(getDataSource().getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_METADATA_READ_COLUMN_COMMENTS));
            String colsView;
            if (!owner.getDataSource().isViewAvailable(session.getProgressMonitor(), OracleConstants.SCHEMA_SYS, "ALL_TAB_COLS")) {
                colsView = "TAB_COLUMNS";
            } else {
                colsView = "TAB_COLS";
            }
            // ALWAYS / BY DEFAULT of identity columns is only in ALL_TAB_IDENTITY_COLS (12c and later)
            boolean readIdentity = isIdentityViewAvailable(session.getProgressMonitor(), owner.getDataSource());
            StringBuilder sql = new StringBuilder(500);
            sql
                .append("SELECT ").append(OracleUtils.getSysCatalogHint(owner.getDataSource())).append("\nc.*, c.TABLE_NAME as OBJECT_NAME");
            if (readColumnComments) {
                sql.append(", cc.COMMENTS AS COMMENTS, 1 AS COMMENTS_LOADED\n");
            } else {
                sql.append(", NULL AS COMMENTS, 0 AS COMMENTS_LOADED\n");
            }
            if (readIdentity) {
                sql.append(", ic.GENERATION_TYPE AS ").append(OracleConstants.COLUMN_IDENTITY_GENERATION).append("\n");
            }
            sql.append("FROM ").append(OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), colsView)).append(" c\n");
            if (readColumnComments) {
                sql.append("LEFT OUTER JOIN ")
                    .append(OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "COL_COMMENTS"))
                    .append(" cc ON cc.OWNER=c.OWNER AND cc.TABLE_NAME=c.TABLE_NAME AND cc.COLUMN_NAME=c.COLUMN_NAME\n");
            }
            if (readIdentity) {
                sql.append("LEFT OUTER JOIN ")
                    .append(OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), OracleConstants.VIEW_TAB_IDENTITY_COLS))
                    .append(" ic ON ic.OWNER=c.OWNER AND ic.TABLE_NAME=c.TABLE_NAME AND ic.COLUMN_NAME=c.COLUMN_NAME\n");
            }
            sql.append("WHERE c.OWNER=?");
            if (forTable != null) {
                sql.append(" AND c.TABLE_NAME=?");
            }
/*
            sql.append("\nORDER BY ");
            if (forTable != null) {
                sql.append("c.TABLE_NAME,");
            }
            sql.append("c.COLUMN_ID");
*/
            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setString(1, owner.getName());
            if (forTable != null) {
                dbStat.setString(2, forTable.getName());
            }
            return dbStat;
        }

        @Override
        protected OracleTableColumn fetchChild(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull OracleTableBase table, @NotNull JDBCResultSet dbResult)
            throws DBException
        {
            return new OracleTableColumn(session.getProgressMonitor(), table, dbResult);
        }

        @Override
        protected void cacheChildren(OracleTableBase parent, List<OracleTableColumn> oracleTableColumns) {
            oracleTableColumns.sort(DBUtils.orderComparator());
            super.cacheChildren(parent, oracleTableColumns);
        }

        @NotNull
        private JDBCStatement getAlternativeTableStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner, @Nullable OracleTableBase object, @Nullable String objectName, String tablesSource, String tableTypeColumns, boolean readMaterializedViews) throws SQLException {
            boolean hasName = object == null && objectName != null;
            JDBCPreparedStatement dbStat;
            StringBuilder sql = new StringBuilder();
            String updatableColumn = readMaterializedViews ? ", mv.UPDATABLE AS " + OracleConstants.COLUMN_MVIEW_UPDATABLE : "";
            String updatableJoin = readMaterializedViews ? "LEFT OUTER JOIN " +
                OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), OracleConstants.VIEW_MVIEWS) + " mv ON " : "";
            String tableQuery = "SELECT t.OWNER, t.TABLE_NAME AS OBJECT_NAME, 'TABLE' AS OBJECT_TYPE, 'VALID' AS STATUS," + tableTypeColumns + ", t.TABLESPACE_NAME,\n" +
                    "t.PARTITIONED, t.IOT_TYPE, t.IOT_NAME, t.TEMPORARY, t.SECONDARY, t.NESTED, t.NUM_ROWS" + updatableColumn + "\n" +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), tablesSource) + " t\n" +
                    (readMaterializedViews ? updatableJoin + "mv.OWNER = t.OWNER AND mv.CONTAINER_NAME = t.TABLE_NAME\n" : "") +
                    "WHERE t.OWNER =?\n" +
                    "AND NESTED = 'NO'\n";
            String viewQuery = "SELECT o.OWNER, o.OBJECT_NAME, 'VIEW' AS OBJECT_TYPE, o.STATUS, NULL, NULL, NULL, 'NO', NULL, NULL, o.TEMPORARY, o.SECONDARY, 'NO', 0" +
                    (readMaterializedViews ? ", NULL" : "") + "\n" +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "OBJECTS") + " o\n" +
                    "WHERE o.OWNER =?\n" +
                    "AND o.OBJECT_TYPE = 'VIEW'\n";
            String mviewQuery = "SELECT o.OWNER, o.OBJECT_NAME, 'MATERIALIZED VIEW' AS OBJECT_TYPE, o.STATUS, NULL, NULL, NULL, 'NO', NULL, NULL, o.TEMPORARY, o.SECONDARY, 'NO', 0" +
                    updatableColumn + "\n" +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "OBJECTS") + " o\n" +
                    (readMaterializedViews ? updatableJoin + "mv.OWNER = o.OWNER AND mv.CONTAINER_NAME = o.OBJECT_NAME\n" : "") +
                    "WHERE o.OWNER =?\n" +
                    "AND o.OBJECT_TYPE = 'MATERIALIZED VIEW'";
            String unionAll = "UNION ALL ";
            if (hasName) {
                sql.append("SELECT * FROM (");
            }
            if (object == null) {
                sql.append(tableQuery).append(unionAll).append(viewQuery).append(unionAll).append(mviewQuery);
            } else if (object instanceof OracleMaterializedView) {
                sql.append(mviewQuery);
            } else if (object instanceof OracleView) {
                sql.append(viewQuery);
            } else {
                sql.append(tableQuery);
            }
            if (hasName) {
                sql.append(") WHERE OBJECT_NAME").append("=?");
            } else if (object != null) {
                if (object instanceof OracleTable) {
                    sql.append(" AND t.TABLE_NAME=?");
                } else {
                    sql.append(" AND o.OBJECT_NAME=?");
                }
            }
            dbStat = session.prepareStatement(sql.toString());
            String ownerName = owner.getName();
            dbStat.setString(1, ownerName);
            if (object == null) {
                dbStat.setString(2, ownerName);
                dbStat.setString(3, ownerName);
                if (objectName != null) {
                    dbStat.setString(4, objectName);
                }
            } else {
                dbStat.setString(2, object.getName());
            }
            return dbStat;
        }
    }

    /**
     * Constraint cache implementation
     */
    public class ConstraintCache extends JDBCCompositeCache<OracleSchema, OracleTableBase, OracleTableConstraint, OracleTableConstraintColumn> {
        protected ConstraintCache(TableCache tableCache)
        {
            super(tableCache, OracleTableBase.class, OracleConstants.COL_TABLE_NAME, OracleConstants.COL_CONSTRAINT_NAME);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner, @Nullable OracleTableBase forTable)
            throws SQLException
        {
            
            boolean useSimpleConnection = CommonUtils.toBoolean(session.getDataSource().getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_METADATA_USE_SIMPLE_CONSTRAINTS));

            StringBuilder sql = new StringBuilder(500);
            JDBCPreparedStatement dbStat;
            
            if (owner.getDataSource().isAtLeastV11() && forTable != null && !useSimpleConnection) {
                
                sql.append("SELECT\r\n" + 
                        "    c.TABLE_NAME,\r\n" + 
                        "    c.CONSTRAINT_NAME,\r\n" + 
                        "    c.CONSTRAINT_TYPE,\r\n" + 
                        "    c.STATUS,\r\n" + 
                        "    c.VALIDATED,\r\n" + 
                        "    c.DEFERRABLE,\r\n" + 
                        "    c.DEFERRED,\r\n" + 
                        "    c.RELY,\r\n" + 
                        "    c.SEARCH_CONDITION,\r\n" + 
                        "    (\r\n" + 
                        "      SELECT LISTAGG(COLUMN_NAME || ':' || POSITION,',') WITHIN GROUP (ORDER BY \"POSITION\") \r\n" + 
                        "      FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONS_COLUMNS") + " col\r\n" +
                        "      WHERE col.OWNER =? AND col.TABLE_NAME = ? AND col.CONSTRAINT_NAME = c.CONSTRAINT_NAME GROUP BY CONSTRAINT_NAME \r\n"+
                        "    ) COLUMN_NAMES_NUMS\r\n" + 
                        "FROM\r\n" + 
                        "    " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONSTRAINTS") + " c\r\n" + 
                        "WHERE\r\n" + 
                        "    c.CONSTRAINT_TYPE <> 'R'\r\n" + 
                        "    AND c.OWNER = ?\r\n" + 
                        "    AND c.TABLE_NAME = ?");   
                // 1- owner
                // 2-table name
                // 3-owner
                // 4-table name
                
                dbStat = session.prepareStatement(sql.toString());
                dbStat.setString(1, OracleSchema.this.getName());
                dbStat.setString(2, forTable.getName());
                dbStat.setString(3, OracleSchema.this.getName());
                dbStat.setString(4, forTable.getName());
                
            } else if (owner.getDataSource().isAtLeastV10() && forTable != null && !useSimpleConnection) {
                
                 sql.append("SELECT\r\n" + 
                         "    c.TABLE_NAME,\r\n" + 
                         "    c.CONSTRAINT_NAME,\r\n" + 
                         "    c.CONSTRAINT_TYPE,\r\n" + 
                         "    c.STATUS,\r\n" + 
                         "    c.VALIDATED,\r\n" + 
                         "    c.DEFERRABLE,\r\n" + 
                         "    c.DEFERRED,\r\n" + 
                         "    c.RELY,\r\n" + 
                         "    c.SEARCH_CONDITION,\r\n" + 
                         "    (\r\n" + 
                         "        SELECT LTRIM(MAX(SYS_CONNECT_BY_PATH(cname || ':' || NVL(p,1),','))    KEEP (DENSE_RANK LAST ORDER BY curr),',') \r\n" + 
                         "        FROM   (SELECT \r\n" + 
                         "                       col.CONSTRAINT_NAME cn,col.POSITION p,col.COLUMN_NAME cname,\r\n" + 
                         "                       ROW_NUMBER() OVER (PARTITION BY col.CONSTRAINT_NAME ORDER BY col.POSITION) AS curr,\r\n" + 
                         "                       ROW_NUMBER() OVER (PARTITION BY col.CONSTRAINT_NAME ORDER BY col.POSITION) -1 AS prev\r\n" + 
                         "                FROM   "+ OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONS_COLUMNS") +" col \r\n" + 
                         "                WHERE  col.OWNER =? AND col.TABLE_NAME = ? \r\n" + 
                         "                ) WHERE cn = c.CONSTRAINT_NAME  GROUP BY cn CONNECT BY prev = PRIOR curr AND cn = PRIOR cn START WITH curr = 1      \r\n" + 
                         "        ) COLUMN_NAMES_NUMS\r\n" + 
                         "FROM\r\n" + 
                         "    " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONSTRAINTS") + " c\r\n" + 
                         "WHERE\r\n" + 
                         "    c.CONSTRAINT_TYPE <> 'R'\r\n" + 
                         "    AND c.OWNER = ?\r\n" + 
                         "    AND c.TABLE_NAME = ?");   
                 // 1- owner
                 // 2-table name
                 // 3-owner
                 // 4-table name
                 
                 dbStat = session.prepareStatement(sql.toString());
                 dbStat.setString(1, OracleSchema.this.getName());
                 dbStat.setString(2, forTable.getName());
                 dbStat.setString(3, OracleSchema.this.getName());
                 dbStat.setString(4, forTable.getName());
                
            } else {
                sql
                    .append("SELECT ").append(OracleUtils.getSysCatalogHint(owner.getDataSource())).append("\n" +
                        "c.TABLE_NAME, c.CONSTRAINT_NAME,c.CONSTRAINT_TYPE,c.STATUS,c.VALIDATED,c.DEFERRABLE,c.DEFERRED,c.RELY,c.SEARCH_CONDITION," +
                        "col.COLUMN_NAME,col.POSITION\n" +
                        "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONSTRAINTS") +
                        " c, " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONS_COLUMNS") + " col\n" +
                        "WHERE c.CONSTRAINT_TYPE<>'R' AND c.OWNER=? AND c.OWNER=col.OWNER AND c.CONSTRAINT_NAME=col.CONSTRAINT_NAME");
                if (forTable != null) {
                    sql.append(" AND c.TABLE_NAME=?");
                }
                sql.append("\nORDER BY c.CONSTRAINT_NAME,col.POSITION");
    
                dbStat = session.prepareStatement(sql.toString());
                dbStat.setString(1, OracleSchema.this.getName());
                if (forTable != null) {
                    dbStat.setString(2, forTable.getName());
                }
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected OracleTableConstraint fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull OracleTableBase parent, @NotNull
        String indexName, @NotNull
        JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new OracleTableConstraint(parent, dbResult);
        }

        @Nullable
        @Override
        protected OracleTableConstraintColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull OracleTableBase parent,
            @NotNull OracleTableConstraint object,
            @NotNull JDBCResultSet dbResult
        ) throws DBException {
            //resultset has field COLUMN_NAMES_NUMS - special query was used
            if (JDBCUtils.safeGetString(dbResult, "COLUMN_NAMES_NUMS") != null) {
                
                List<SpecialPosition>  positions = parsePositions(JDBCUtils.safeGetString(dbResult, "COLUMN_NAMES_NUMS"));
                
                OracleTableConstraintColumn[] result = new OracleTableConstraintColumn[positions.size()];
                
                for(int idx = 0;idx < positions.size();idx++) {
                    
                    final OracleTableColumn column = getTableColumn(session, parent, dbResult,positions.get(idx).getColumn());
                    
                    if (column == null) {
                        noteMissingConstraintColumn(object, parent, positions.get(idx).getColumn());
                        continue;
                    }
                    
                    result[idx] =  new OracleTableConstraintColumn(
                            object,
                            column,
                            positions.get(idx).getPos());
                }
                
                return result;
                
                
            } else {
                
                final String columnName = JDBCUtils.safeGetStringTrimmed(dbResult, "COLUMN_NAME");
                final OracleTableColumn tableColumn = getTableColumn(session, parent, dbResult, columnName);
                if (tableColumn == null && columnName != null) {
                    noteMissingConstraintColumn(object, parent, columnName);
                }
                return tableColumn == null ? null : new OracleTableConstraintColumn[] { new OracleTableConstraintColumn(
                    object,
                    tableColumn,
                    JDBCUtils.safeGetInt(dbResult, "POSITION")) };
            }
        }

        private void noteMissingConstraintColumn(
            @NotNull OracleTableConstraint constraint,
            @NotNull OracleTableBase table,
            @NotNull String columnName
        ) {
            // The columns of a WITH CHECK OPTION are those of its view's condition, which the view need not have
            if (constraint.getConstraintType() != OracleConstants.CONSTRAINT_WITH_CHECK_OPTION) {
                noteMissingColumn(constraint, table, toMissingColumn(columnName));
            }
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableConstraint constraint, @NotNull List<OracleTableConstraintColumn> rows)
        {
            constraint.setAttributeReferences(rows);
        }
    }

    public static class SpecialPosition {

        private final String column;
        private final int pos;
        
        public SpecialPosition(@NotNull String value) {
            String[] data = value.split(":");
            
            this.column = data[0];
            
            this.pos = data.length == 1 ? 0 : CommonUtils.toInt(data[1]);
        }
        
        public SpecialPosition(String column, int pos) {
            this.column = column;
            this.pos = pos;
        }

        public String getColumn() {
            return column;
        }

        public int getPos() {
            return pos;
        }
         
    }

    public List<SpecialPosition> parsePositions(String value) {

        if (value == null) {
            return Collections.emptyList();
        }
        
        if (value.length()<3) {
            return Collections.emptyList(); 
        }
        
        List<SpecialPosition> result = new ArrayList<>(1);
        
        String data[] = value.split(",");
        
        for(String s : data) {
            
            result.add(new SpecialPosition(s));
            
        }
        
        return result;
        
    }

    public class ForeignKeyCache extends JDBCCompositeCache<OracleSchema, OracleTable, OracleTableForeignKey, OracleTableForeignKeyColumn> {

        protected ForeignKeyCache(TableCache tableCache)
        {
            super(tableCache, OracleTable.class, OracleConstants.COL_TABLE_NAME, OracleConstants.COL_CONSTRAINT_NAME);

        }

        @Override
        protected void loadObjects(@NotNull DBRProgressMonitor monitor, @NotNull OracleSchema schema, @Nullable OracleTable forParent)
            throws DBException
        {
                 
            // Cache schema constraints if not table specified
            if (forParent == null) {
                getConstraintCache().getAllObjects(monitor, schema);
            }
            super.loadObjects(monitor, schema, forParent);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner, @Nullable OracleTable forTable)
            throws SQLException
        {
            boolean useSimpleConnection = CommonUtils.toBoolean(session.getDataSource().getContainer().getConnectionConfiguration().getProviderProperty(OracleConstants.PROP_METADATA_USE_SIMPLE_CONSTRAINTS));

            StringBuilder sql = new StringBuilder(500);
            JDBCPreparedStatement dbStat;
            String constraintsView = OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONSTRAINTS");
            if (owner.getDataSource().isAtLeastV11() && forTable != null && !useSimpleConnection) {
                 // The referenced key is a primary or a UNIQUE key. CONS_COLUMNS finds its table by owner and name; CONSTRAINTS
                 // without a constraint type takes several times longer, once for each table
                 sql.append("SELECT \r\n"
                         + "    c.TABLE_NAME,\r\n"
                         + "    c.CONSTRAINT_NAME,\r\n"
                         + "    c.CONSTRAINT_TYPE,\r\n"
                         + "    c.STATUS,\r\n"
                         + "    c.R_OWNER,\r\n"
                         + "    c.R_CONSTRAINT_NAME,\r\n"
                         + "    (\r\n"
                         + "      SELECT rc.TABLE_NAME FROM "
                         + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONS_COLUMNS") + " rc\r\n"
                         + "      WHERE rc.OWNER = c.R_OWNER AND rc.CONSTRAINT_NAME = c.R_CONSTRAINT_NAME AND rc.POSITION = 1\r\n"
                         + "    ) AS R_TABLE_NAME,\r\n"
                         + "    c.DELETE_RULE,\r\n"
                         + "    (\r\n"
                         + "      SELECT LISTAGG(COLUMN_NAME || ':' || POSITION,',') WITHIN GROUP (ORDER BY \"POSITION\") \r\n"
                         + "      FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONS_COLUMNS") + " col\r\n"
                         + "      WHERE col.OWNER =? AND col.TABLE_NAME = ? AND col.CONSTRAINT_NAME = c.CONSTRAINT_NAME GROUP BY CONSTRAINT_NAME \r\n"
                         + "    ) COLUMN_NAMES_NUMS\r\nFROM " + constraintsView + " c\r\n"
                         + "WHERE c.OWNER = ? AND c.TABLE_NAME = ? AND c.CONSTRAINT_TYPE = 'R'");
                 // 1- owner
                 // 2-table name
                 // 3-owner
                 // 4-table name

                 dbStat = session.prepareStatement(sql.toString());
                 dbStat.setString(1, OracleSchema.this.getName());
                 dbStat.setString(2, forTable.getName());
                 dbStat.setString(3, OracleSchema.this.getName());
                 dbStat.setString(4, forTable.getName());


            }else {
                String consColumnsView = OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), getDataSource(), "CONS_COLUMNS");

                if (owner.getDataSource().isAtLeastV10() && forTable != null && !useSimpleConnection) {
                    sql.append("SELECT c.TABLE_NAME,c.CONSTRAINT_NAME,c.CONSTRAINT_TYPE,\r\n"
                            + "    c.STATUS,c.R_OWNER,c.R_CONSTRAINT_NAME,\r\n"
                            + "    (SELECT rc.TABLE_NAME FROM " + constraintsView
                            + " rc WHERE rc.OWNER = c.r_OWNER AND rc.CONSTRAINT_NAME = c.R_CONSTRAINT_NAME) AS R_TABLE_NAME,\r\n"
                            + "    c.DELETE_RULE,\r\n" + "    (\r\n"
                            + "        SELECT LTRIM(MAX(SYS_CONNECT_BY_PATH(cname || ':' || p,','))    KEEP (DENSE_RANK LAST ORDER BY curr),',') \r\n"
                            + "        FROM   (SELECT \r\n"
                            + "                       col.CONSTRAINT_NAME cn,col.POSITION p,col.COLUMN_NAME cname,\r\n"
                            + "                       ROW_NUMBER() OVER (PARTITION BY col.CONSTRAINT_NAME ORDER BY col.POSITION) AS curr,\r\n"
                            + "                       ROW_NUMBER() OVER (PARTITION BY col.CONSTRAINT_NAME ORDER BY col.POSITION) -1 AS prev\r\n"
                            + "                FROM   " + consColumnsView + " col \r\n"
                            + "                WHERE  col.OWNER =? AND col.TABLE_NAME = ? \r\n"
                            + "                )  WHERE cn = c.CONSTRAINT_NAME GROUP BY cn CONNECT BY prev = PRIOR curr AND cn = PRIOR cn START WITH curr = 1      \r\n"
                            + "        ) COLUMN_NAMES_NUMS\r\n" + "FROM " + constraintsView + " c\r\n"
                            + "WHERE c.OWNER = ? AND c.TABLE_NAME = ? AND c.CONSTRAINT_TYPE = 'R'");
                    // 1- owner
                    // 2-table name
                    // 3-owner
                    // 4-table name

                    dbStat = session.prepareStatement(sql.toString());
                    dbStat.setString(1, OracleSchema.this.getName());
                    dbStat.setString(2, forTable.getName());
                    dbStat.setString(3, OracleSchema.this.getName());
                    dbStat.setString(4, forTable.getName());

                } else {

                    sql.append("SELECT " + OracleUtils.getSysCatalogHint(owner.getDataSource()) + " \r\n" +
                        "c.TABLE_NAME, c.CONSTRAINT_NAME,c.CONSTRAINT_TYPE,c.STATUS,c.R_OWNER,c.R_CONSTRAINT_NAME,rc.TABLE_NAME as R_TABLE_NAME,c.DELETE_RULE, \n" +
                        "col.COLUMN_NAME,col.POSITION\r\n" +
                        "FROM " + constraintsView + " c, " + consColumnsView + " col, " + constraintsView + " rc\n" +
                        "WHERE c.CONSTRAINT_TYPE='R' AND c.OWNER=?\n" +
                        "AND c.OWNER=col.OWNER AND c.CONSTRAINT_NAME=col.CONSTRAINT_NAME\n" +
                        "AND rc.OWNER=c.r_OWNER AND rc.CONSTRAINT_NAME=c.R_CONSTRAINT_NAME");
                    if (forTable != null) {
                        sql.append(" AND c.TABLE_NAME=?");
                    }
                    sql.append("\r\nORDER BY c.CONSTRAINT_NAME,col.POSITION");

                    dbStat = session.prepareStatement(sql.toString());
                    dbStat.setString(1, OracleSchema.this.getName());
                    if (forTable != null) {
                        dbStat.setString(2, forTable.getName());
                    }
                }
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected OracleTableForeignKey fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull OracleTable parent, @NotNull
        String indexName, @NotNull
        JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            OracleTableForeignKey foreignKey = new OracleTableForeignKey(session.getProgressMonitor(), parent, dbResult);
            OracleTableConstraint referencedKey = foreignKey.getReferencedConstraint();
            if (referencedKey != null && referencedKey.getStatus() == OracleObjectStatus.ERROR) {
                // Made in place of one that the referenced table's list doesn't have: it has no columns
                noteUnread(parent, DBSPartiallyRead.Part.FOREIGN_KEY, foreignKey.getName(),
                    "the referenced key " + referencedKey.getName() + " was not found");
            }
            return foreignKey;
        }

        @Nullable
        @Override
        protected OracleTableForeignKeyColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull OracleTable parent, @NotNull OracleTableForeignKey object, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
           
            //resultset has field COLUMN_NAMES_NUMS - special query was used
            if (JDBCUtils.safeGetString(dbResult, "COLUMN_NAMES_NUMS") != null) {
                
                List<SpecialPosition>  positions = parsePositions(JDBCUtils.safeGetString(dbResult, "COLUMN_NAMES_NUMS"));
                
                OracleTableForeignKeyColumn[] result = new OracleTableForeignKeyColumn[positions.size()];
                
                for(int idx = 0;idx < positions.size();idx++) {
                    
                    OracleTableColumn column = getTableColumn(session, parent, dbResult,positions.get(idx).getColumn());
                    
                    if (column == null) {
                        noteMissingColumn(object, parent, toMissingColumn(positions.get(idx).getColumn()));
                        continue;
                    }
                    
                    result[idx] =  new OracleTableForeignKeyColumn(
                            object,
                            column,
                            positions.get(idx).getPos());
                }
                
                return result;
                
                
            } else {
                
                String columnName = JDBCUtils.safeGetStringTrimmed(dbResult, "COLUMN_NAME");
                OracleTableColumn column = getTableColumn(session, parent, dbResult, columnName);
                
                if (column == null) {
                    if (columnName != null) {
                        noteMissingColumn(object, parent, toMissingColumn(columnName));
                    }
                    return null;
                }
                
                return  new OracleTableForeignKeyColumn[] { new OracleTableForeignKeyColumn(
                            object,
                            column,
                            JDBCUtils.safeGetInt(dbResult, "POSITION")) };
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableForeignKey foreignKey, @NotNull List<OracleTableForeignKeyColumn> rows)
        {
            foreignKey.setAttributeReferences((List)rows);
        }
    }


    /**
     * Index cache implementation
     */
    public class IndexCache extends JDBCCompositeCache<OracleSchema, OracleTableBase, OracleTableIndex, OracleTableIndexColumn> {
        protected IndexCache(TableCache tableCache)
        {
            super(tableCache, OracleTableBase.class, "TABLE_NAME", "INDEX_NAME");
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull OracleSchema owner,
            @Nullable OracleTableBase forTable
        ) throws SQLException {
            final OracleDataSource dataSource = owner.getDataSource();
            final DBRProgressMonitor monitor = session.getProgressMonitor();
            final String indexesView = OracleUtils.getAdminAllViewPrefix(monitor, dataSource, "INDEXES");
            final String indColumnsView = OracleUtils.getAdminAllViewPrefix(monitor, dataSource, "IND_COLUMNS");
            final String indExpressionsView = OracleUtils.getAdminAllViewPrefix(monitor, dataSource, "IND_EXPRESSIONS");

            StringBuilder sql = new StringBuilder();
            sql.append("SELECT ").append(OracleUtils.getSysCatalogHint(dataSource)).append("""
                 \
                i.OWNER,i.INDEX_NAME,i.INDEX_TYPE,i.TABLE_OWNER,i.TABLE_NAME,i.UNIQUENESS,
                i.TABLESPACE_NAME,i.STATUS,i.NUM_ROWS,i.SAMPLE_SIZE,
                ic.COLUMN_NAME,ic.COLUMN_POSITION,ic.COLUMN_LENGTH,ic.DESCEND,iex.COLUMN_EXPRESSION
                """);
            // Legacy (+) outer-join syntax is used for all versions because Oracle 8.x
            // does not support ANSI JOIN.
            sql.append("FROM ").append(indexesView).append(" i, ")
                .append(indColumnsView).append(" ic, ")
                .append(indExpressionsView).append(" iex\n")
                .append("WHERE ic.INDEX_OWNER = i.OWNER AND ic.INDEX_NAME = i.INDEX_NAME\n")
                .append("AND iex.INDEX_OWNER(+) = ic.INDEX_OWNER\n")
                .append("AND iex.INDEX_NAME(+) = ic.INDEX_NAME\n")
                .append("AND iex.COLUMN_POSITION(+) = ic.COLUMN_POSITION\n")
                .append("AND ");
            if (forTable == null) {
                sql.append("i.OWNER=?");
            } else {
                sql.append("i.TABLE_OWNER=? AND i.TABLE_NAME=?");
            }
            sql.append("\nORDER BY i.TABLE_NAME,i.INDEX_NAME,ic.COLUMN_POSITION");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (forTable == null) {
                dbStat.setString(1, OracleSchema.this.getName());
            } else {
                dbStat.setString(1, OracleSchema.this.getName());
                dbStat.setString(2, forTable.getName());
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected OracleTableIndex fetchObject(
            @NotNull JDBCSession session,
            @NotNull OracleSchema owner,
            @NotNull OracleTableBase parent,
            @NotNull String indexName,
            @NotNull JDBCResultSet dbResult
        ) throws SQLException, DBException {
            return new OracleTableIndex(owner, parent, indexName, dbResult);
        }

        @Nullable
        @Override
        protected OracleTableIndexColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull OracleTableBase parent,
            @NotNull OracleTableIndex object,
            @NotNull JDBCResultSet dbResult
        ) throws DBException {
            String columnName = JDBCUtils.safeGetStringTrimmed(dbResult, "COLUMN_NAME");
            int ordinalPosition = JDBCUtils.safeGetInt(dbResult, "COLUMN_POSITION");
            boolean isAscending = "ASC".equals(JDBCUtils.safeGetStringTrimmed(dbResult, "DESCEND"));
            String columnExpression = JDBCUtils.safeGetStringTrimmed(dbResult, "COLUMN_EXPRESSION");

            String descendingColumnName = getDescendingColumnName(columnExpression);
            OracleTableColumn tableColumn = descendingColumnName == null ? null
                : parent.getAttribute(session.getProgressMonitor(), descendingColumnName);
            if (tableColumn != null) {
                columnExpression = null;
            } else if (columnName != null) {
                tableColumn = parent.getAttribute(session.getProgressMonitor(), columnName);
            }
            if (tableColumn == null) {
                log.debug("Column '" + columnName + "' not found in table '" + parent.getName() + "' for index '" + object.getName() + "'");
                if (descendingColumnName != null) {
                    noteMissingColumn(object, parent, descendingColumnName);
                } else if (columnName != null && !isNestedTableId(parent, columnName)) {
                    noteMissingColumn(object, parent, toMissingColumn(columnName));
                }
                return null;
            }

            return new OracleTableIndexColumn[] { new OracleTableIndexColumn(
                object,
                tableColumn,
                ordinalPosition,
                isAscending,
                columnExpression) };
        }

        /**
         * Whether the column is the one that ties the rows of a nested table to their parent rows. Oracle makes it and its
         * index, and doesn't list it among the columns of the storage table.
         */
        private static boolean isNestedTableId(@NotNull OracleTableBase table, @NotNull String columnName) {
            return OracleConstants.COLUMN_NESTED_TABLE_ID.equals(columnName) && table instanceof OracleTable storage && storage.isNested();
        }

        /**
         * Oracle keeps a DESC column of an index as an expression, the quoted name of the column, over a hidden column
         * SYS_NC…$ that no statement can name. Null for an ordinary column and for another expression.
         */
        @Nullable
        private static String getDescendingColumnName(@Nullable String expression) {
            // An Oracle name has no quotes in it
            if (expression == null || expression.length() < 3 || expression.indexOf('"', 1) != expression.length() - 1
                || expression.charAt(0) != '"') {
                return null;
            }
            return expression.substring(1, expression.length() - 1);
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableIndex index, @NotNull List<OracleTableIndexColumn> rows)
        {
            index.setColumns(rows);
        }
    }

    /**
     * DataType cache implementation. The first type asked for reads the whole list: a statement for each type of a table's
     * columns would be slower. One type is read only when the list doesn't have it.
     */
    public static class DataTypeCache extends JDBCObjectLookupCache<OracleSchema, OracleDataType> {
        @Override
        public OracleDataType getObject(@NotNull DBRProgressMonitor monitor, @NotNull OracleSchema owner, @NotNull String name) throws DBException {
            if (!monitor.isForceCacheUsage()) {
                getAllObjects(monitor, owner);
            }
            return isFullyCached() ? super.getObject(monitor, owner, name) : getCachedObject(name);
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(
            @NotNull JDBCSession session,
            @NotNull OracleSchema owner,
            @Nullable OracleDataType object,
            @Nullable String objectName
        ) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT " + OracleUtils.getSysCatalogHint(owner.getDataSource()) + " * " +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "TYPES") + " " +
                    "WHERE OWNER=? " + (object == null && objectName == null ? "" : "AND TYPE_NAME=? ") + "ORDER BY TYPE_NAME");
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }

        @Override
        protected OracleDataType fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet resultSet) throws SQLException
        {
            return new OracleDataType(owner, resultSet);
        }
    }

    /**
     * Whether the server has identity columns (ALL_TAB_IDENTITY_COLS, 12c and later).
     */
    private static boolean isIdentityViewAvailable(@NotNull DBRProgressMonitor monitor, @NotNull OracleDataSource dataSource) {
        return dataSource.isViewAvailable(monitor, OracleConstants.SCHEMA_SYS, "ALL_" + OracleConstants.VIEW_TAB_IDENTITY_COLS);
    }

    /**
     * Sequence cache implementation
     */
    static class SequenceCache extends JDBCObjectCache<OracleSchema, OracleSequence> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner) throws SQLException
        {
            // The table and column of a system sequence made for an identity column (see OracleSequence#getIdentityOf)
            boolean readIdentity = isIdentityViewAvailable(session.getProgressMonitor(), owner.getDataSource());
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT " + OracleUtils.getSysCatalogHint(owner.getDataSource()) + " s.*" +
                    // Oracle's || takes NULL as '', a sequence of its own would get "."
                    (readIdentity ? ", CASE WHEN ic.TABLE_NAME IS NOT NULL THEN ic.TABLE_NAME || '.' || ic.COLUMN_NAME END AS " +
                        OracleConstants.COLUMN_IDENTITY_OF : "") +
                    " FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "SEQUENCES") + " s" +
                    (readIdentity ? " LEFT OUTER JOIN " +
                        OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), OracleConstants.VIEW_TAB_IDENTITY_COLS) +
                        " ic ON ic.OWNER=s.SEQUENCE_OWNER AND ic.SEQUENCE_NAME=s.SEQUENCE_NAME" : "") +
                    " WHERE s.SEQUENCE_OWNER=? ORDER BY s.SEQUENCE_NAME");
            dbStat.setString(1, owner.getName());
            return dbStat;
        }

        @Override
        protected OracleSequence fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException
        {
            return new OracleSequence(owner, resultSet);
        }
    }

    /**
     * Queue cache implementation
     */
    static class QueueCache extends JDBCObjectCache<OracleSchema, OracleQueue> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner) throws SQLException
        {
            final JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT " + OracleUtils.getSysCatalogHint(owner.getDataSource()) + " * " +
                    "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "QUEUES") + " WHERE OWNER=? ORDER BY NAME");
            dbStat.setString(1, owner.getName());
            return dbStat;
        }

        @Override
        protected OracleQueue fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException
        {
            return new OracleQueue(owner, resultSet);
        }
    }

    /**
     * Procedures cache implementation
     */
    public static class ProceduresCache extends JDBCObjectLookupCache<OracleSchema, OracleProcedureStandalone> {

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner, @Nullable OracleProcedureStandalone object, @Nullable String objectName) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT " + OracleUtils.getSysCatalogHint(owner.getDataSource()) + " * FROM " +
                    OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "OBJECTS") + " " +
                    "WHERE OBJECT_TYPE IN ('PROCEDURE','FUNCTION') " +
                    "AND OWNER=? " +
                    (object == null && objectName == null ? "" : "AND OBJECT_NAME=? ") +
                    "ORDER BY OBJECT_NAME");
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) dbStat.setString(2, object != null ? object.getName() : objectName);
            return dbStat;
        }

        @Override
        protected OracleProcedureStandalone fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new OracleProcedureStandalone(owner, dbResult);
        }

    }

    public static class PackageCache extends JDBCObjectLookupCache<OracleSchema, OraclePackage> {

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(
            @NotNull JDBCSession session,
            @NotNull OracleSchema owner,
            @Nullable OraclePackage object,
            @Nullable String objectName
        ) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT " + OracleUtils.getSysCatalogHint(owner.getDataSource()) +
                    " P.OBJECT_NAME, P.STATUS, P.CREATED, P.LAST_DDL_TIME, P.TEMPORARY, B.LAST_DDL_TIME AS BODY_LAST_DDL_TIME FROM " +
                OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "OBJECTS") + " P " +
                "LEFT JOIN " +
                OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "OBJECTS") + " B " +
                "ON B.OWNER = P.OWNER AND B.OBJECT_NAME = P.OBJECT_NAME AND B.OBJECT_TYPE = 'PACKAGE BODY' " +
                "WHERE P.OBJECT_TYPE='PACKAGE' AND P.OWNER=? " +
                (object == null && objectName == null ? "" : "AND P.OBJECT_NAME=? ") +
                "ORDER BY P.OBJECT_NAME");
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }

        @Override
        protected OraclePackage fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new OraclePackage(owner, dbResult);
        }

    }

    /**
     * Synonym cache. The type of each synonym's target is read by a scalar subquery on the objects view, not by joining
     * that view: the metadata session's optimizer values ({@link OracleDataSource#initializeContextState}: cost-based
     * transformations off, an old optimizer version) leave the join's name predicate out of the view, so every synonym
     * scanned all objects of its target owner (the PUBLIC schema's synonyms took many minutes). The subquery's predicates
     * reach the view under any optimizer value.
     * <p>
     * Objects of other namespaces may have the target's name: the body of a package or type, a trigger or an index named
     * like its table. The subquery takes the type of an object a synonym can name ({@link #SYNONYM_TARGET_TYPES}) before
     * those, so the target resolves to the package, type or table (the largest type would name the body or the trigger).
     */
    static class SynonymCache extends JDBCObjectLookupCache<OracleSchema, OracleSynonym> {
        /**
         * The object types {@code CREATE SYNONYM} names (Oracle SQL Language Reference). A materialized view's container
         * table has its name and type {@code TABLE}, which is the larger of the two, as before.
         */
        private static final String SYNONYM_TARGET_TYPES = "'TABLE','VIEW','MATERIALIZED VIEW','SEQUENCE','PROCEDURE','FUNCTION','PACKAGE'," +
            "'TYPE','OPERATOR','JAVA CLASS','SYNONYM'";

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner, @Nullable OracleSynonym object, @Nullable String objectName) throws SQLException
        {
            String synonymName = object != null ? object.getName() : objectName;

            StringBuilder sql = new StringBuilder();
            sql.append("SELECT OWNER, SYNONYM_NAME, MAX(TABLE_OWNER) as TABLE_OWNER, MAX(TABLE_NAME) as TABLE_NAME, MAX(DB_LINK) as DB_LINK, MAX(OBJECT_TYPE) as OBJECT_TYPE FROM (\n")
                .append("SELECT S.OWNER, S.SYNONYM_NAME, S.TABLE_OWNER, S.TABLE_NAME, S.DB_LINK,\n")
                // The largest type among the objects a synonym can name, else among the others (KEEP ... LAST: the highest rank)
                .append("(SELECT MAX(O.OBJECT_TYPE) KEEP (DENSE_RANK LAST ORDER BY CASE WHEN O.OBJECT_TYPE IN (")
                .append(SYNONYM_TARGET_TYPES).append(") THEN 1 ELSE 0 END) FROM ")
                .append(OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "OBJECTS"))
                .append(" O WHERE O.OWNER=S.TABLE_OWNER AND O.OBJECT_NAME=S.TABLE_NAME AND O.SUBOBJECT_NAME IS NULL) OBJECT_TYPE\n")
                .append("FROM ").append(OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "SYNONYMS"))
                .append(" S WHERE S.OWNER = ?");
            if (synonymName != null) sql.append(" AND S.SYNONYM_NAME = ?");
            sql.append("\n)\n");
            sql.append("GROUP BY OWNER, SYNONYM_NAME");
            if (synonymName == null) {
                sql.append("\nORDER BY SYNONYM_NAME");
            }

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            int paramNum = 1;
            dbStat.setString(paramNum++, owner.getName());
            if (synonymName != null) dbStat.setString(paramNum++, synonymName);
            return dbStat;
        }

        @Override
        protected OracleSynonym fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet resultSet) throws SQLException, DBException
        {
            return new OracleSynonym(owner, resultSet);
        }

    }

    static class DBLinkCache extends JDBCObjectCache<OracleSchema, OracleDBLink> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner)
            throws SQLException
        {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "DB_LINKS") + " WHERE OWNER=? " +
                " ORDER BY DB_LINK");
            dbStat.setString(1, owner.getName());
            return dbStat;
        }

        @Override
        protected OracleDBLink fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new OracleDBLink(session.getProgressMonitor(), owner, dbResult);
        }

    }

    static class TriggerCache extends JDBCObjectCache<OracleSchema, OracleSchemaTrigger> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema schema) throws SQLException
        {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT *\n" +
                "FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), schema.getDataSource(), "TRIGGERS") + " WHERE OWNER=? AND TRIM(BASE_OBJECT_TYPE) IN ('DATABASE','SCHEMA')\n" +
                "ORDER BY TRIGGER_NAME");
            dbStat.setString(1, schema.getName());
            return dbStat;
        }

        @Override
        protected OracleSchemaTrigger fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema oracleSchema, @NotNull JDBCResultSet resultSet) throws SQLException, DBException
        {
            return new OracleSchemaTrigger(oracleSchema, resultSet);
        }
    }

    public class TableTriggerCache extends JDBCCompositeCache<OracleSchema, OracleTableBase, OracleTableTrigger, OracleTriggerColumn> {
        protected TableTriggerCache(TableCache tableCache) {
            super(tableCache, OracleTableBase.class, "TABLE_NAME", "TRIGGER_NAME");
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull OracleSchema schema,
            @Nullable OracleTableBase table
        ) throws SQLException {
            final JDBCPreparedStatement dbStmt = session.prepareStatement(
                "SELECT" + OracleUtils.getSysCatalogHint(schema.getDataSource()) + " t.*, c.*, c.COLUMN_NAME AS TRIGGER_COLUMN_NAME" +
                "\nFROM " +
                OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), schema.getDataSource(), "TRIGGERS") + " t, " +
                OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), schema.getDataSource(), "TRIGGER_COLS") + " c" +
                "\nWHERE t.TABLE_OWNER=?" + (table == null ? "" : " AND t.TABLE_NAME=?") +
                // The read of the whole schema gives every table and view its list (empty without a row): with table
                // triggers only, a view's INSTEAD OF triggers were gone from its list and DDL after it
                " AND t.BASE_OBJECT_TYPE" + (table == null ? " IN ('TABLE','VIEW')" : table instanceof OracleView ? "='VIEW'" : "='TABLE'") +
                " AND t.TABLE_OWNER=c.TABLE_OWNER(+) AND t.TABLE_NAME=c.TABLE_NAME(+)" +
                " AND t.OWNER=c.TRIGGER_OWNER(+) AND t.TRIGGER_NAME=c.TRIGGER_NAME(+)" +
                "\nORDER BY t.TRIGGER_NAME"
            );
            dbStmt.setString(1, schema.getName());
            if (table != null) {
                dbStmt.setString(2, table.getName());
            }
            return dbStmt;
        }

        @Nullable
        @Override
        protected OracleTableTrigger fetchObject(
            @NotNull JDBCSession session,
            @NotNull OracleSchema schema,
            @NotNull OracleTableBase table,
            @NotNull String childName,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            return new OracleTableTrigger(table, resultSet);
        }

        @Nullable
        @Override
        protected OracleTriggerColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull OracleTableBase table,
            @NotNull OracleTableTrigger trigger,
            @NotNull JDBCResultSet resultSet
        ) throws DBException {
            final OracleTableBase refTable = OracleTableBase.findTable(
                session.getProgressMonitor(),
                table.getDataSource(),
                JDBCUtils.safeGetString(resultSet, "TABLE_OWNER"),
                JDBCUtils.safeGetString(resultSet, "TABLE_NAME")
            );
            if (refTable != null) {
                final String columnName = JDBCUtils.safeGetString(resultSet, "TRIGGER_COLUMN_NAME");
                if (columnName == null) {
                    return null;
                }
                final OracleTableColumn tableColumn = refTable.getAttribute(session.getProgressMonitor(), columnName);
                if (tableColumn == null) {
                    log.debug("Column '" + columnName + "' not found in table '" + refTable.getFullyQualifiedName(DBPEvaluationContext.DDL) + "' for trigger '" + trigger.getName() + "'");
                    return null;
                }
                return new OracleTriggerColumn[]{
                    new OracleTriggerColumn(session.getProgressMonitor(), trigger, tableColumn, resultSet)
                };
            }
            return null;
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableTrigger trigger, @NotNull List<OracleTriggerColumn> columns) {
            trigger.setColumns(columns);
        }

        @Override
        protected boolean isEmptyObjectRowsAllowed() {
            return true;
        }
    }

    /**
     * A lookup cache, so that a class's Refresh reads its own row again (null when it was dropped)
     */
    static class JavaCache extends JDBCObjectLookupCache<OracleSchema, OracleJavaClass> {

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(
            @NotNull JDBCSession session,
            @NotNull OracleSchema owner,
            @Nullable OracleJavaClass object,
            @Nullable String objectName
        ) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT * FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "JAVA_CLASSES") + " WHERE OWNER=? " +
                    (object == null && objectName == null ? "" : "AND NAME=? "));
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }

        @Override
        protected OracleJavaClass fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new OracleJavaClass(owner, dbResult);
        }

    }

    /**
     * A lookup cache, so that a job's Refresh reads its own row again (null when it was dropped)
     */
    public static class SchedulerJobCache extends JDBCObjectLookupCache<OracleSchema, OracleSchedulerJob> {

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(
            @NotNull JDBCSession session,
            @NotNull OracleSchema owner,
            @Nullable OracleSchedulerJob object,
            @Nullable String objectName
        ) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT * FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "SCHEDULER_JOBS") + " WHERE OWNER=? " +
                        (object == null && objectName == null ? "" : "AND JOB_NAME=? ") + "ORDER BY JOB_NAME");
            dbStat.setString(1, owner.getName());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }

        @Override
        protected OracleSchedulerJob fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
                throws SQLException, DBException
        {
            return new OracleSchedulerJob(owner, dbResult);
        }

    }

    static class SchedulerProgramCache extends JDBCObjectCache<OracleSchema, OracleSchedulerProgram> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner)
                throws SQLException
        {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT * FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "SCHEDULER_PROGRAMS") + " WHERE OWNER=? ORDER BY PROGRAM_NAME");
            dbStat.setString(1, owner.getName());
            return dbStat;
        }

        @Override
        protected OracleSchedulerProgram fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
                throws SQLException, DBException
        {
            return new OracleSchedulerProgram(owner, dbResult);
        }

    }

    static class RecycleBin extends JDBCObjectCache<OracleSchema, OracleRecycledObject> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner)
            throws SQLException
        {
            final boolean isPublic = owner.isPublic();
            JDBCPreparedStatement dbStat = session.prepareStatement(
                isPublic ?
                    "SELECT * FROM " + OracleUtils.getSysSchemaPrefix(owner.getDataSource()) + "USER_RECYCLEBIN" :
                    "SELECT * FROM " + OracleUtils.getSysSchemaPrefix(owner.getDataSource())+ "DBA_RECYCLEBIN WHERE OWNER=?");
            if (!isPublic) {
                dbStat.setString(1, owner.getName());
            }
            return dbStat;
        }

        @Override
        protected OracleRecycledObject fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new OracleRecycledObject(owner, dbResult);
        }

    }

    static class JobCache extends JDBCObjectCache<OracleSchema, OracleJob> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull OracleSchema owner) throws SQLException {
            return session.prepareStatement(
                "SELECT * FROM " + OracleUtils.getAdminAllViewPrefix(session.getProgressMonitor(), owner.getDataSource(), "JOBS") + " ORDER BY JOB"
            );
        }

        @Override
        protected OracleJob fetchObject(@NotNull JDBCSession session, @NotNull OracleSchema owner, @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new OracleJob(owner, dbResult);
        }
    }
}
