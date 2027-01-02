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
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectLookupCache;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCStructLookupCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.MissingObjectReadMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSProcedureContainer;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
* SQL Server schema
*
* 설계: 저장 프로시저와 함수는 한 캐시(ProcedureCache)와 한 쿼리로 읽고, 탐색기 폴더용으로만
* getProceduresOnly()/getFunctionsOnly()가 종류별로 걸러 준다(Oracle·generic 드라이버와 같은 방식).
* getProcedures()/getProcedure(name)은 둘 다 돌려줘야 SQL 자동 완성과 이름 조회가 함수를 찾는다.
* 키(UniqueConstraintCache)와 외래 키(ForeignKeyCache)는 서버가 알려 준 것을 빼지 않는다. 키의 인덱스, 외래 키가 참조하는 스키마·테이블·
* 키의 인덱스는 먼저 읽어 둔 다른 캐시에서 찾으므로, 그 뒤에 다른 세션이 만든 것은 없을 수 있다. 그때 키는 인덱스(열) 없이, 외래 키는 참조
* 키 없이 둔다. 목록에 보이고, DDL은 빈 열 목록을 쓰지 않고 오류로 멈춘다(SQLConstraintManager·SQLForeignKeyManager). 새로 고치면 다 읽는다.
*
* 변경 이력:
* - 2026-11-06 탐색기에서 함수를 별도 "Functions" 폴더로 분리하고, CLR 함수(FS, FT)도 읽도록 함
* - 2026-11-07 스키마 새로 고침(refreshObject)에서 트리거 캐시도 비움. 테이블 캐시만 비우면 남은 트리거가 이전 테이블 객체를 가리켜
*   다시 연결할 때까지 테이블의 트리거 폴더가 비어 보였다
* - 2026-12-15 시퀀스의 시작 값·순환·캐시를 읽고, 시퀀스 관리자가 쓰는 getSequenceCache()를 둠 (앱 변경 400 P16)
* - 2026-12-20 인덱스 캐시에 없는 인덱스의 키, 참조하는 스키마·테이블·키의 인덱스를 찾지 못한 외래 키를 말없이 빼던 것을 고침. 테이블 DDL에서
*   그 키·외래 키가 오류 없이 빠졌다 (결함 516, docs/chromite/table-ddl-read-errors.md)
* - 2026-12-20 스키마 DDL이 모든 DB에 있는 스키마(dbo, guest, 고정 역할의 스키마)에는 CREATE SCHEMA를 쓰지 않음({@link #isCreatedWithDatabase}).
*   빈 DB에서 그 문장이 늘 실패했다 (결함 536, docs/chromite/table-list-ddl.md "SQL Server 스키마 DDL")
* - 2026-12-20 스키마 DDL({@link #getObjectDefinitionText})이 스키마의 모든 개체를 씀: 소유자(AUTHORIZATION), 사용자 정의 형식, 시퀀스, 시노님,
*   테이블, 뷰와 루틴(서버가 기록한 의존 순서), 트리거. 개체마다 GO로 배치를 나눔. 전에는 테이블과 뷰만 GO 없이 한 배치로 써서 쿼리 창에서
*   실행하면 CREATE VIEW가 111로 실패했고, 형식·시퀀스를 쓰는 테이블과 함수를 부르는 뷰도 빈 DB에서 실패했다. 시퀀스 목록이 형식 이름을
*   함께 읽음 (결함 552, docs/chromite/mssql-schema-ddl.md)
* - 2026-12-20 뷰·루틴의 의존을 읽지 못하면 로그만 남기지 않고 뷰·루틴 앞에 읽기 오류 한 줄 주석("Dependencies")을 씀. 순서는 전처럼 탐색기 순서
*   (결함 552 리뷰, docs/chromite/mssql-schema-ddl.md)
* - 2026-12-20 스키마 DDL의 시퀀스·시노님 글을 그 개체의 DDL(getObjectDefinitionText, DDL 탭의 글)로 씀. 시퀀스·시노님이 스크립트 개체가 됨, 글은 같다
*   (결함 560, docs/chromite/mssql-schema-ddl.md)
* - 2026-12-20 시퀀스 목록이 설명(확장 속성 MS_Description)을 함께 읽음. 시퀀스의 설명이 늘 비어 있었다 (결함 569, docs/chromite/mssql-schema-ddl.md)
* - 2026-12-20 스키마 DDL이 주석을 쓰라고 하면 스키마의 설명(MS_Description)을 CREATE SCHEMA 뒤의 배치에 씀. 개체의 설명은 각 개체의 DDL이 씀
*   (결함 574, docs/chromite/mssql-schema-ddl.md "설명")
* - 2026-12-20 트리거·인덱스·키·외래 키·시노님·매개변수 목록과 테이블 형식의 열이 설명(MS_Description)을 함께 읽음. 주석을 쓰는 스키마 DDL은
*   루틴의 매개변수를 한 번에 읽는다 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
* - 2026-12-20 뷰 앞의 주석을 고침: 표 목록 길이 뷰 앞에 객체 이름 줄을 쓰지 않는다 (작업 586, docs/chromite/mssql-schema-ddl.md "순서")
* - 2026-12-20 열 목록이 기본값 제약 조건의 설명(제약 조건의 MS_Description)과 시스템 이름 여부를 함께 읽음. 그 설명을 읽지 않아 DDL에도
*   없었다 (결함 589, docs/chromite/mssql-schema-ddl.md "설명")
* - 2026-12-20 글 끝 구분자의 주석을 고침: Generate SQL이 이 방언의 글 뒤에 문장 구분자를 붙이지 않고 개체 사이에 GO를 쓴다
*   (작업 590, docs/chromite/table-list-ddl.md "배치 구분자")
* - 2026-12-20 인덱스 목록이 서버가 파티션된 인덱스에 덧붙인 분할 열(키 순서 0, 포함 열 아님)을 인덱스의 열로 읽지 않음. 그 열이 첫 키 열로
*   보였고, 파티션된 힙은 이름 없는 인덱스로 보였다 (작업 597, docs/chromite/mssql-schema-ddl.md "파티션")
* - 2026-12-20 인덱스 목록이 보조 XML 인덱스의 기본 XML 인덱스 id({@code sys.xml_indexes.using_xml_index_id})를 함께 읽음. 테이블 DDL이 보조
*   XML 인덱스를 기본 XML 인덱스 뒤에 쓴다. 인덱스 종류 번호를 인덱스 정의가 쓰도록 패키지에 보임
*   (결함 611, docs/chromite/mssql-schema-ddl.md "XML·공간·columnstore 인덱스")
* - 2026-12-20 테이블 통계를 스키마 이름으로 읽음(일반 SQL Server 모델과 같은 문장). 문장이 테이블마다 한 행을 돌려주어 파티션된 테이블과
*   필터 인덱스가 있는 테이블이 마지막 행(한 파티션·인덱스)의 값을 받지 않는다 (결함 620, docs/chromite/model-fixes.md "일반 SQL Server 모델의
*   테이블 통계")
* - 2026-12-28 Chromite: Babelfish인지를 드라이버가 아니라 서버의 답으로 (작업 954, docs/chromite/sqlserver-server-kind.md)
* - 2026-12-29 외래 키의 참조 테이블이 읽어 둔 목록에 없으면 그 이름을 서버에서 읽음({@link #findTable}). 다른 스키마의 새 테이블을 가리키는 키가 열 없이 남아
*   Schema Compare가 대상의 키를 지웠다 (작업 1146, docs/chromite/schema-compare.md "다른 스키마의 테이블을 가리키는 외래 키")
* - 2026-12-29 스키마 DDL이 이력 테이블을 먼저 씀({@link #arrangeHistoryTables}) (작업 1212, docs/chromite/mssql-schema-ddl.md "시스템 버전 관리 테이블")
* - 2026-12-29 {@link #isObjectNameUsed} (작업 1122, docs/chromite/swing-table-designer.md "테이블의 새 이름은 저장까지 디자이너에만")
* - 2026-12-29 모델에 없는 열이나 인덱스를 쓰는 키와 인덱스를 테이블에 적음 (작업 1083, docs/chromite/unread-table-parts.md)
* - 2026-12-29 인덱스의 옵션을 여러 테이블이 물으면 한 번에 읽음({@link #readIndexOptions}) (작업 1064, docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-29 Chromite: 메모리 최적화 테이블인지를 테이블 목록과 함께 읽고, 해시 인덱스의 형식을 알려 줌 (작업 1270,
 *   docs/chromite/mssql-schema-ddl.md "메모리 최적화 테이블")
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 * - 2026-12-30 Chromite: 로그인이 볼 수 없는 테이블을 참조하는 외래 키를 목록에서 빼지 않음({@link ForeignKeyCache}): 스키마 비교에 그 키가 없는 것으로
 *   나왔다 (작업 1369, docs/chromite/schema-compare.md "다른 스키마의 테이블을 가리키는 외래 키")
 * - 2027-01-02 Chromite: 새로 고치면 자기 행을 다시 읽음({@link #refreshSchemaId}). 서버에서 지운 스키마는 빈 스키마로 남았고, 지우고 다시 만든
 *   스키마는 새로 고쳐도 비어 있었다 (작업 1084, docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
*/
public class SQLServerSchema implements DBSSchema, DBPSaveableObject, DBPQualifiedObject, DBPRefreshableObject, DBPSystemObject, SQLServerObject, DBSProcedureContainer, DBSObjectWithScript, DBPObjectStatisticsCollector {

    private static final Log log = Log.getLog(SQLServerSchema.class);

    // A user looks at fewer tables; Schema Compare and the schema DDL ask for all of them
    private static final int INDEX_OPTION_READS = 10;

    // The names of the parts of the schema DDL in the comment of a part that can't be read
    private static final String PART_OWNER = "Owner";
    private static final String PART_TYPES = "Types";
    private static final String PART_TYPE = "Type";
    private static final String PART_SEQUENCES = "Sequences";
    private static final String PART_SEQUENCE = "Sequence";
    private static final String PART_SYNONYMS = "Synonyms";
    private static final String PART_SYNONYM = "Synonym";
    private static final String PART_ROUTINES = "Routines";
    private static final String PART_DEPENDENCIES = "Dependencies";
    private static final String PART_FUNCTION = "Function";
    private static final String PART_PROCEDURE = "Procedure";
    private static final String PART_TRIGGERS = "Triggers";
    private static final String PART_TRIGGER = "Trigger";

    private final SQLServerDatabase database;
    private boolean persisted;
    private volatile long schemaId;
    private String name;
    private String description;
    private TableCache tableCache = new TableCache();
    private IndexCache indexCache = new IndexCache(tableCache);
    private UniqueConstraintCache uniqueConstraintCache = new UniqueConstraintCache(tableCache);
    private ForeignKeyCache foreignKeyCache = new ForeignKeyCache();
    private SequenceCache sequenceCache = new SequenceCache();
    private SynonymCache synonymCache = new SynonymCache();
    private ProcedureCache procedureCache = new ProcedureCache();
    private TriggerCache triggerCache = new TriggerCache();
    private volatile boolean hasTableStatistics;
    // Tables whose index options were read one by one since all of them were read (readIndexOptions)
    private final AtomicInteger indexOptionReads = new AtomicInteger();

    SQLServerSchema(SQLServerDatabase database, JDBCResultSet resultSet) {
        this.database = database;
        this.name = JDBCUtils.safeGetString(resultSet, "name");
        if (getDataSource().isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR ,0)) {
            this.schemaId = JDBCUtils.safeGetLong(resultSet, "schema_id");
        } else {
            this.schemaId = JDBCUtils.safeGetLong(resultSet, "uid");
        }
        this.description = JDBCUtils.safeGetString(resultSet, "description");

        this.persisted = true;
    }

    public TableCache getTableCache() {
        return tableCache;
    }

    public IndexCache getIndexCache() {
        return indexCache;
    }

    public UniqueConstraintCache getUniqueConstraintCache() {
        return uniqueConstraintCache;
    }

    /**
     * The options of the table's indexes ({@link SQLServerIndexOptions}). After some tables one by one, those of all tables are
     * read at once and given to the tables: a query per table took Schema Compare up to a quarter longer.
     */
    @NotNull
    Map<Long, SQLServerIndexOptions> readIndexOptions(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableBase table) throws DBException {
        if (indexOptionReads.incrementAndGet() <= INDEX_OPTION_READS) {
            return SQLServerIndexOptions.read(monitor, this, table).getOrDefault(table.getObjectId(), Map.of());
        }
        Map<Long, Map<Long, SQLServerIndexOptions>> all = SQLServerIndexOptions.read(monitor, this, null);
        indexOptionReads.set(0);
        for (SQLServerTableBase other : tableCache.getCachedObjects()) {
            if (other != table) {
                other.cacheIndexOptions(all.getOrDefault(other.getObjectId(), Map.of()));
            }
        }
        return all.getOrDefault(table.getObjectId(), Map.of());
    }

    public ForeignKeyCache getForeignKeyCache() {
        return foreignKeyCache;
    }

    public ProcedureCache getProcedureCache() {
        return procedureCache;
    }

    public SequenceCache getSequenceCache() {
        return sequenceCache;
    }

    public SynonymCache getSynonymCache() {
        return synonymCache;
    }

    public TriggerCache getTriggerCache() {
        return triggerCache;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return database.getDataSource();
    }

    @NotNull
    @Property(viewable = false, editable = true, order = 10)
    public SQLServerDatabase getDatabase() {
        return database;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, order = 1)
    public String getName() {
        return name;
    }

    @Property(viewable = false, editable = false, order = 5)
    public long getObjectId() {
        return schemaId;
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @Override
    public DBSObject getParentObject() {
        return database;
    }

    @Override
    public boolean isPersisted() {
        return this.persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    @Override
    public boolean isSystem() {
        return
            name.equalsIgnoreCase(SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA) ||
            name.equalsIgnoreCase(SQLServerConstants.INFORMATION_SCHEMA_SCHEMA);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        if (!SQLServerUtils.supportsCrossDatabaseQueries(getDataSource())) {
            return DBUtils.getQuotedIdentifier(this);
        }
        return DBUtils.getFullQualifiedName(getDataSource(), getDatabase(), this);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        // Before the caches are cleared: what another thread reads into them has to be of the new id
        boolean exists = refreshSchemaId(monitor);
        clearCaches();
        if (!exists) {
            database.removeSchema(this);
            return null;
        }
        return this;
    }

    private void clearCaches() {
        tableCache.clearCache();
        indexCache.clearCache();
        uniqueConstraintCache.clearCache();
        foreignKeyCache.clearCache();
        sequenceCache.clearCache();
        synonymCache.clearCache();
        procedureCache.clearCache();
        // Triggers hold their table objects: kept after the table cache is cleared, they would point to tables no
        // longer in the model and every table's Triggers folder would stay empty (SQLServerTableBase.getTriggers)
        triggerCache.clearCache();
        database.refreshDataTypes();
        hasTableStatistics = false;
    }

    /**
     * Before one object of the schema is refreshed alone: with the id of a schema that was dropped, it could become the
     * object of that name in another schema. The lists read with that id are cleared.
     *
     * @return false if the server no longer has the schema, and so none of its objects
     */
    boolean refreshForObject(@NotNull DBRProgressMonitor monitor) {
        long oldId = schemaId;
        if (!refreshSchemaId(monitor)) {
            return false;
        }
        if (schemaId != oldId) {
            clearCaches();
        }
        return true;
    }

    /**
     * Reads the schema's own row by its name. A schema that was dropped and created again has another id, and the id of a
     * dropped schema may be another schema's by now: the objects are read by it.
     *
     * @return false if the server no longer has the schema. Every login sees all rows of {@code sys.schemas}. A failed read
     * tells nothing, so the schema stays
     */
    private boolean refreshSchemaId(@NotNull DBRProgressMonitor monitor) {
        SQLServerDataSource dataSource = getDataSource();
        if (!persisted || dataSource.isBabelfish()) {
            // Babelfish lists its schemas from other tables (SQLServerDatabase.SchemaCache)
            return true;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read schema");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT s.schema_id FROM " +
                     SQLServerUtils.getSystemSchemaFQN(dataSource, database.getName(), SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA) +
                     ".schemas s WHERE s.name = N'" + SQLServerUtils.escapeLiteral(name) + "'");
             JDBCResultSet dbResult = dbStat.executeQuery()
        ) {
            if (!dbResult.next()) {
                return false;
            }
            schemaId = dbResult.getLong(1);
        } catch (DBException | SQLException e) {
            log.debug("Can't read the row of schema '" + name + "'", e);
        }
        return true;
    }

    //////////////////////////////////////////////////
    // Data types

    @Association
    public List<SQLServerDataType> getDataTypes(DBRProgressMonitor monitor) throws DBException {
        if (SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA.equals(getName())) {
            return getDataSource().getLocalDataTypes();
        }
        List<SQLServerDataType> result = new ArrayList<>();
        for (SQLServerDataType dt : database.getDataTypes(monitor)) {
            if (dt.getSchemaId() == getObjectId()) {
                result.add(dt);
            }
        }
        return result;
    }

    //////////////////////////////////////////////////
    // Tables

    @Association
    public Collection<SQLServerTable> getTables(DBRProgressMonitor monitor) throws DBException {
        return tableCache.getTypedObjects(monitor, this, SQLServerTable.class);
    }

    @Nullable
    public SQLServerTableBase getTable(DBRProgressMonitor monitor, String name) throws DBException {
        return tableCache.getObject(monitor, this, name);
    }

    @Nullable
    public SQLServerTable getTable(DBRProgressMonitor monitor, long tableId) throws DBException {
        for (SQLServerTableBase table : tableCache.getAllObjects(monitor, this)) {
            if (table.getObjectId() == tableId && table instanceof SQLServerTable) {
                return (SQLServerTable) table;
            }
        }
        log.debug("Table '" + tableId + "' not found in schema " + getName());
        return null;
    }

    /**
     * The table with an id, also one created since the list was read ({@link TableCache#readReferencedTable}).
     *
     * @return null if the list has another table of that name, or the table can't be read
     */
    @Nullable
    SQLServerTable findTable(@NotNull DBRProgressMonitor monitor, long tableId, @Nullable String tableName) throws DBException {
        SQLServerTable table = getTable(monitor, tableId);
        if (table != null || tableName == null) {
            return table;
        }
        return tableCache.readReferencedTable(monitor, this, tableName) instanceof SQLServerTable newTable
            && newTable.getObjectId() == tableId ? newTable : null;
    }

    @Association
    public Collection<SQLServerView> getViews(DBRProgressMonitor monitor) throws DBException {
        return tableCache.getTypedObjects(monitor, this, SQLServerView.class);
    }

    @Association
    public Collection<SQLServerTableType> getTablesTypes(DBRProgressMonitor monitor) throws DBException {
        return tableCache.getTypedObjects(monitor, this, SQLServerTableType.class);
    }

    @Association
    public Collection<SQLServerExternalTable> getExternalTables(DBRProgressMonitor monitor) throws DBException {
        return tableCache.getTypedObjects(monitor, this, SQLServerExternalTable.class);
    }

    @Nullable
    public SQLServerTableType getTableType(@NotNull DBRProgressMonitor monitor, long tableId) throws DBException {
        for (SQLServerTableBase table : tableCache.getAllObjects(monitor, this)) {
            if (table.getObjectId() == tableId && table instanceof SQLServerTableType tt) {
                return tt;
            }
        }
        log.debug("Table type '" + tableId + "' not found in schema " + getName());
        return null;
    }



    @Override
    public List<SQLServerObject> getChildren(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<SQLServerObject> result = new ArrayList<>();
        result.addAll(tableCache.getAllObjects(monitor, this));
        result.addAll(synonymCache.getAllObjects(monitor, this));
        return result;
    }

    @Override
    public SQLServerTableBase getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        SQLServerTableBase object = tableCache.getObject(monitor, this, childName);
        if (object != null) {
            return object;
        }
        // tempdb tables have special naming convention. See SQLServerUtils.stripTempdbTableName
        if (database.isTempDatabase()) {
            for (SQLServerTableTemp table : tableCache.getTypedObjects(monitor, this, SQLServerTableTemp.class)) {
                if (table.getOriginalName().equalsIgnoreCase(childName)) {
                    return table;
                }
            }
        }
        return null;
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) throws DBException {
        return SQLServerTable.class;
    }

    @Override
    public void cacheStructure(@NotNull DBRProgressMonitor monitor, int scope) throws DBException {
        if ((scope & STRUCT_ENTITIES) == STRUCT_ENTITIES) {
            tableCache.getAllObjects(monitor, this);
            synonymCache.getAllObjects(monitor, this);
        }
        if ((scope & STRUCT_ATTRIBUTES) == STRUCT_ATTRIBUTES) {
            tableCache.getChildren(monitor, this, null);
        }
        if ((scope & STRUCT_ASSOCIATIONS) == STRUCT_ASSOCIATIONS) {
            indexCache.getAllObjects(monitor, this);
            uniqueConstraintCache.getAllObjects(monitor, this);
            foreignKeyCache.getAllObjects(monitor, this);
        }
    }

    /**
     * The schema and all its objects, in the order the script runs into an empty database, each object in a batch of its
     * own: the schema with its owner, the user types (alias types, then table types, which may use them), the sequences and
     * the synonyms (column defaults and the tables' DDL may name them; a synonym's target is not checked when it is
     * created), the tables (foreign key order, {@link DBStructUtils#generateTableListDDL}), the views and routines (each
     * after the views and routines of this schema it uses, {@link #getViewsAndRoutinesInCreateOrder}), then the DML
     * triggers of the tables and views. Every object's text is its own DDL (the text of its DDL tab). An object whose DDL
     * can't be read is a one-line comment in its place, and the rest is still written. With comments asked for
     * ({@link DBPScriptObject#OPTION_INCLUDE_COMMENTS}) the schema's description follows it in a batch of its own, and each
     * object's DDL carries its own descriptions.
     */
    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // CREATE SCHEMA, VIEW, PROCEDURE, FUNCTION and TRIGGER must each start a batch, and a routine's or trigger's body runs
        // to the end of its batch, so every object gets a batch of its own (SSMS's Generate Scripts writes GO after each)
        List<String> batches = new ArrayList<>();
        // A schema every database has (dbo, guest, a fixed role's) exists wherever the script runs and can't be dropped
        if (!isCreatedWithDatabase()) {
            StringBuilder schemaDDL = new StringBuilder();
            schemaDDL.append(SQLUtils.toCommentLines(getDataSource(), "DROP SCHEMA " + DBUtils.getQuotedIdentifier(this) + ";")).append("\n\n");
            schemaDDL.append("CREATE SCHEMA ").append(DBUtils.getQuotedIdentifier(this));
            String ownerError = null;
            try {
                String owner = readOwnerName(monitor);
                // dbo owns a schema created without AUTHORIZATION by a member of db_owner
                if (owner != null && !SQLServerConstants.DBO_USER_NAME.equalsIgnoreCase(owner)) {
                    schemaDDL.append(" AUTHORIZATION ").append(getDataSource().getSQLDialect().getQuotedObjectName(owner));
                }
            } catch (DBException e) {
                ownerError = makeReadErrorComment(PART_OWNER, e);
            }
            schemaDDL.append(";");
            if (ownerError != null) {
                schemaDDL.append("\n").append(ownerError);
            }
            batches.add(schemaDDL.toString());
        }
        // CREATE SCHEMA must be the only statement of its batch; a schema every database has may carry a description too
        if (!CommonUtils.isEmpty(getDescription()) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            batches.add(SQLServerUtils.getCommentStatement(getDatabase(), getDescription(), false, getName(), null, null, null) + ";");
        }

        if (!monitor.isCanceled()) {
            addUserTypes(monitor, options, batches);
        }
        if (!monitor.isCanceled()) {
            try {
                for (SQLServerSequence sequence : getSequences(monitor)) {
                    addObjectDDL(batches, PART_SEQUENCE, sequence, () -> sequence.getObjectDefinitionText(monitor, options));
                }
            } catch (DBException e) {
                batches.add(makeReadErrorComment(PART_SEQUENCES, e));
            }
        }
        if (!monitor.isCanceled()) {
            try {
                for (SQLServerSynonym synonym : getSynonyms(monitor)) {
                    addObjectDDL(batches, PART_SYNONYM, synonym, () -> synonym.getObjectDefinitionText(monitor, options));
                }
            } catch (DBException e) {
                batches.add(makeReadErrorComment(PART_SYNONYMS, e));
            }
        }

        List<SQLServerTableBase> tables = new ArrayList<>();
        List<SQLServerTableBase> views = new ArrayList<>();
        if (!monitor.isCanceled()) {
            for (SQLServerTableBase tableOrView : tableCache.getAllObjects(monitor, this)) {
                (tableOrView.isView() ? views : tables).add(tableOrView);
            }
            arrangeHistoryTables(tables);
            StringBuilder tablesDDL = new StringBuilder();
            DBStructUtils.generateTableListDDL(monitor, tablesDDL, tables, options, false);
            batches.add(tablesDDL.toString());
        }
        if (!monitor.isCanceled()) {
            List<SQLServerObject> procedures = new ArrayList<>();
            try {
                procedures.addAll(getProcedures(monitor));
            } catch (DBException e) {
                batches.add(makeReadErrorComment(PART_ROUTINES, e));
            }
            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
                // Each routine's DDL writes its parameters' descriptions: read the parameters of all routines at once. A
                // routine whose parameters this can't read reads its own and its DDL says why it can't
                try {
                    procedureCache.loadChildren(monitor, this, null);
                } catch (DBException e) {
                    log.debug("Can't read the parameters of schema " + getName(), e);
                }
            }
            for (SQLServerObject object : getViewsAndRoutinesInCreateOrder(monitor, views, procedures, batches)) {
                if (monitor.isCanceled()) {
                    break;
                }
                if (object instanceof SQLServerView view) {
                    // The table list path writes the view as the views of the table list: no object name line, which the
                    // server would store in the view (SQLServerDialectMssql.isCommentBeforeCreateStored)
                    StringBuilder viewDDL = new StringBuilder();
                    DBStructUtils.generateTableListDDL(monitor, viewDDL, List.of(view), options, false);
                    batches.add(viewDDL.toString());
                } else if (object instanceof SQLServerProcedure procedure) {
                    addObjectDDL(batches, procedure.getProcedureType() == DBSProcedureType.FUNCTION ? PART_FUNCTION : PART_PROCEDURE,
                        procedure, () -> procedure.getObjectDefinitionText(monitor, options));
                }
            }
        }
        if (!monitor.isCanceled()) {
            try {
                for (SQLServerTableTrigger trigger : getTriggers(monitor)) {
                    addObjectDDL(batches, PART_TRIGGER, trigger, () -> trigger.getObjectDefinitionText(monitor, options));
                }
            } catch (DBException e) {
                batches.add(makeReadErrorComment(PART_TRIGGERS, e));
            }
        }
        monitor.done();

        // No delimiter is added to an object's text: a routine's or trigger's body runs to the end of its batch, so the server
        // would keep the delimiter in the body. The text does not end with the batch delimiter: Generate SQL writes one between
        // the objects it joins (DBStructUtils.addBatchDelimiter), and the query window adds one after the DDL
        String[] batchDelimiters = SQLUtils.getDialectFromObject(this).getBatchDelimiters();
        String batchEnd = ArrayUtils.isEmpty(batchDelimiters) ? "\n\n" : "\n" + batchDelimiters[0] + "\n\n";
        StringBuilder sql = new StringBuilder();
        for (String batch : batches) {
            String ddl = batch.strip();
            if (ddl.isEmpty()) {
                continue;
            }
            if (!sql.isEmpty()) {
                sql.append(batchEnd);
            }
            sql.append(ddl);
        }
        return sql.isEmpty() ? "" : sql.append("\n").toString();
    }

    /**
     * The schema's user types: alias types (and CLR types) first, then table types, whose columns may be of an alias type.
     * Each type's DDL gets its own options: a table type's DDL puts its CREATE TYPE name into them.
     */
    private void addUserTypes(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options, @NotNull List<String> batches) {
        List<SQLServerDataType> types = new ArrayList<>();
        try {
            for (SQLServerDataType dataType : getDataTypes(monitor)) {
                if (dataType.isUserType()) {
                    types.add(dataType);
                }
            }
        } catch (DBException e) {
            batches.add(makeReadErrorComment(PART_TYPES, e));
            return;
        }
        types.sort(Comparator.comparing(SQLServerDataType::isTableType));
        for (SQLServerDataType dataType : types) {
            addObjectDDL(batches, PART_TYPE, dataType, () -> dataType.getObjectDefinitionText(monitor, new HashMap<>(options)));
        }
    }

    /**
     * Adds the object's DDL as a batch, or the one-line comment of the error that stopped it.
     */
    private void addObjectDDL(
        @NotNull List<String> batches,
        @NotNull String part,
        @NotNull DBSObject object,
        @NotNull DefinitionReader reader
    ) {
        try {
            batches.add(CommonUtils.notEmpty(reader.read()));
        } catch (DBException e) {
            batches.add(makeReadErrorComment(part + " " + DBUtils.getObjectFullName(object, DBPEvaluationContext.DDL), e));
        }
    }

    @FunctionalInterface
    private interface DefinitionReader {
        String read() throws DBException;
    }

    /**
     * The one-line comment of a part of the schema DDL that can't be read. A server error is described by its message,
     * number and state; the errors that only name what was being read carry it as their cause.
     */
    @NotNull
    private String makeReadErrorComment(@NotNull String part, @NotNull DBException error) {
        DBException reason = error.getCause() instanceof SQLException sqlError
            ? new DBDatabaseException(sqlError, getDataSource())
            : error;
        return SQLDatabasePersistActionComment.makeReadErrorComment(getDataSource(), part, reason).getScript();
    }

    /**
     * Asks the server whether another object of the schema has the name: tables share theirs with views, routines, sequences,
     * constraints and triggers. The collation of the database decides which names are the same.
     */
    public boolean isObjectNameUsed(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableBase table, @NotNull String name) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Look for object " + name)) {
            return JDBCUtils.queryString(
                session,
                "SELECT name FROM " + SQLServerUtils.getSystemTableName(database, "all_objects") + " WHERE schema_id=? AND name=? AND object_id<>?",
                schemaId,
                name,
                table.getObjectId()) != null;
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    /**
     * The history tables first: their temporal tables take them as they are, with their indexes. One that the server named is left
     * out, the temporal table gets another.
     */
    private void arrangeHistoryTables(@NotNull List<SQLServerTableBase> tables) {
        Set<String> systemNamed = new HashSet<>();
        for (SQLServerTableBase table : tables) {
            try {
                SQLServerTable.SystemVersioning versioning = table instanceof SQLServerTable serverTable ? serverTable.getSystemVersioning() : null;
                if (versioning != null && versioning.systemNamed() && versioning.schema().equals(getName())) {
                    systemNamed.add(versioning.table());
                }
            } catch (DBException e) {
                // The table's own DDL has the error
                log.debug(e);
            }
        }
        tables.removeIf(table -> systemNamed.contains(table.getName()));
        tables.sort(Comparator.comparing(table -> !(table instanceof SQLServerTable serverTable && serverTable.isHistoryTable())));
    }

    /**
     * The name of the database user that owns the schema ({@code sys.schemas.principal_id}), read from the server: the
     * owner can change after the schema list is read ({@code ALTER AUTHORIZATION}).
     */
    @Nullable
    private String readOwnerName(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read the owner of schema " + getName())) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT p.name FROM " + SQLServerUtils.getSystemTableName(database, "schemas") + " s\n" +
                "JOIN " + SQLServerUtils.getSystemTableName(database, "database_principals") + " p ON p.principal_id = s.principal_id\n" +
                "WHERE s.schema_id = ?")) {
                dbStat.setLong(1, schemaId);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    return dbResult.next() ? dbResult.getString(1) : null;
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, getDataSource());
            }
        }
    }

    /**
     * The views and routines of the schema in the order the schema DDL writes them: each after the views and routines of this
     * schema it uses, as the server records it ({@code sys.sql_expression_dependencies}: a view's query, a function's or
     * procedure's body, also a procedure it calls), otherwise the views first, then the routines, each in the navigator's
     * order. A view or an inline function can't be created before what it reads, nor a function before a function it calls.
     * If the dependencies can't be read, that order is kept and the read error's one-line comment is added to
     * {@code batches} (ahead of the views and routines); a cycle (only after an object was altered) is cut where it closes,
     * so each object is written once.
     */
    @NotNull
    private List<SQLServerObject> getViewsAndRoutinesInCreateOrder(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<SQLServerTableBase> views,
        @NotNull List<SQLServerObject> routines,
        @NotNull List<String> batches
    ) {
        Map<Long, SQLServerObject> objects = new LinkedHashMap<>();
        for (SQLServerTableBase view : views) {
            objects.put(view.getObjectId(), view);
        }
        for (SQLServerObject routine : routines) {
            objects.put(routine.getObjectId(), routine);
        }
        Map<Long, List<Long>> dependencies = new HashMap<>();
        if (objects.size() > 1) {
            String sqlDependencies = SQLServerUtils.getSystemTableName(database, "sql_expression_dependencies");
            String sqlObjects = SQLServerUtils.getSystemTableName(database, "objects");
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read the dependencies of the views and routines of " + getName())) {
                // Class 1: an object (or a column of it) uses an object; the rows of other schemas' objects are left out
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT DISTINCT d.referencing_id, d.referenced_id FROM " + sqlDependencies + " d\n" +
                    "JOIN " + sqlObjects + " o ON o.object_id = d.referencing_id\n" +
                    "JOIN " + sqlObjects + " r ON r.object_id = d.referenced_id\n" +
                    "WHERE d.referencing_class = 1 AND d.referenced_class = 1 AND o.schema_id = ? AND r.schema_id = ?" +
                    " AND d.referencing_id <> d.referenced_id")) {
                    dbStat.setLong(1, schemaId);
                    dbStat.setLong(2, schemaId);
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        while (dbResult.next()) {
                            dependencies.computeIfAbsent(dbResult.getLong(1), key -> new ArrayList<>()).add(dbResult.getLong(2));
                        }
                    }
                }
            } catch (SQLException | DBException e) {
                log.warn("Can't read the dependencies of the views and routines of schema " + getName() + ": they are written in the navigator's order", e);
                // The script may fail where a view or routine comes before one it uses: the comment says why
                batches.add(makeReadErrorComment(PART_DEPENDENCIES,
                    e instanceof DBException dbError ? dbError : new DBDatabaseException((SQLException) e, getDataSource())));
                dependencies.clear();
            }
        }
        List<SQLServerObject> ordered = new ArrayList<>(objects.size());
        Set<Long> visited = new HashSet<>();
        for (Long objectId : objects.keySet()) {
            addInCreateOrder(objectId, objects, dependencies, visited, ordered);
        }
        return ordered;
    }

    /**
     * Adds the object after the objects it uses (depth first). Objects not in {@code objects} are ignored.
     */
    private static void addInCreateOrder(
        @NotNull Long objectId,
        @NotNull Map<Long, SQLServerObject> objects,
        @NotNull Map<Long, List<Long>> dependencies,
        @NotNull Set<Long> visited,
        @NotNull List<SQLServerObject> ordered
    ) {
        SQLServerObject object = objects.get(objectId);
        if (object == null || !visited.add(objectId)) {
            return;
        }
        for (Long usedId : dependencies.getOrDefault(objectId, List.of())) {
            addInCreateOrder(usedId, objects, dependencies, visited, ordered);
        }
        ordered.add(object);
    }

    /**
     * Whether SQL Server creates the schema in every database: dbo, guest, INFORMATION_SCHEMA, sys and the schemas of the fixed
     * database roles. Their ids are reserved (sys.schemas). Babelfish gives schemas PostgreSQL object ids, which can fall in
     * the same range, so there no schema counts as one.
     */
    private boolean isCreatedWithDatabase() {
        if (getDataSource().isBabelfish()) {
            return false;
        }
        return (schemaId > 0 && schemaId <= SQLServerConstants.LAST_BUILT_IN_SCHEMA_ID) ||
            (schemaId >= SQLServerConstants.FIRST_FIXED_ROLE_SCHEMA_ID && schemaId <= SQLServerConstants.LAST_FIXED_ROLE_SCHEMA_ID);
    }

    @Override
    public void setObjectDefinitionText(String source) {
        throw new IllegalStateException("Can't change schema definition");
    }

    @Override
    public boolean isStatisticsCollected() {
        return hasTableStatistics;
    }

    void resetTableStatistics() {
        this.hasTableStatistics = false;
    }

    @Override
    public void collectObjectStatistics(@NotNull DBRProgressMonitor monitor, boolean totalSizeOnly, boolean forceRefresh) throws DBException {
        if (hasTableStatistics && !forceRefresh) {
            return;
        }
        if (getDataSource().isBabelfish()) {
            hasTableStatistics = true;
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load table statistics")) {
            try (JDBCPreparedStatement dbStat = SQLServerUtils.prepareTableStatisticLoadStatement(
                session,
                getDataSource(),
                getDatabase(),
                getName(),
                getObjectId(),
                null,
                true
            )) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String tableName = dbResult.getString("name");
                        SQLServerTableBase table = getTable(monitor, tableName);
                        if (table instanceof SQLServerTable) {
                            ((SQLServerTable) table).fetchTableStats(dbResult);
                        }
                    }
                }
                for (SQLServerTableBase table : tableCache.getCachedObjects()) {
                    if (table instanceof SQLServerTable && !((SQLServerTable) table).hasStatistics()) {
                        ((SQLServerTable) table).setDefaultTableStats();
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading table statistics", e);
        } finally {
            hasTableStatistics = true;
        }
    }

    public static class TableCache extends JDBCStructLookupCache<SQLServerSchema, SQLServerTableBase, SQLServerTableColumn> {

        // The names of referenced tables that the server was asked for in vain since the list was read. The user may have no
        // right to see such a table: a foreign key must not cost a query each time it is read
        private final Set<String> unreadReferences = ConcurrentHashMap.newKeySet();

        TableCache()
        {
            super("table_name");
            setListOrderComparator(DBUtils.nameComparator());
        }

        /**
         * Reads a table that a foreign key references and the list doesn't have: another connection may have created it since.
         * It is added to the list, whose objects stay. Without success the name isn't asked for again until the next refresh.
         *
         * @return the table of that name in the list
         */
        @Nullable
        SQLServerTableBase readReferencedTable(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerSchema owner, @NotNull String tableName)
            throws DBException {
            if (monitor.isForceCacheUsage() || unreadReferences.contains(tableName)) {
                return null;
            }
            DBSObjectFilter filter = owner.getDataSource().getContainer().getObjectFilter(SQLServerTableBase.class, owner, false);
            if (filter != null && !filter.isNotApplicable() && !filter.matches(tableName)) {
                // Not in the list since the filter hides it, not since it is new
                return null;
            }
            SQLServerTableBase table = getObject(new MissingObjectReadMonitor(monitor), owner, tableName);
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
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, @Nullable SQLServerTableBase object, @Nullable String objectName) throws SQLException {
            StringBuilder sql = new StringBuilder();
            SQLServerDataSource dataSource = owner.getDataSource();
            sql.append("SELECT o.*,ep.value as description");
            if (owner.getDataSource().supportsExternalTables(session)) {
                sql.append(",t.is_external");
            }
            Set<String> detailColumns = dataSource.getTableDetailColumns(session);
            boolean temporal = detailColumns.contains("temporal_type");
            boolean memory = detailColumns.contains("is_memory_optimized");
            if (temporal) {
                sql.append(",tt.temporal_type,hs.name as history_schema,h.name as history_table");
                if (detailColumns.contains("history_retention_period")) {
                    sql.append(",tt.history_retention_period,tt.history_retention_period_unit_desc");
                }
            }
            if (memory) {
                sql.append(",tt.is_memory_optimized,tt.durability_desc");
            }
            sql.append(" FROM ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "all_objects")).append(" o");
            sql.append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(owner.getDatabase())).append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId()).append(" AND ep.major_id=o.object_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'");
            if (owner.getDataSource().supportsExternalTables(session)) {
                sql.append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "tables")).append(" t ON t.object_id=o.object_id");
            }
            if (temporal || memory) {
                sql.append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "tables")).append(" tt ON tt.object_id=o.object_id");
            }
            if (temporal) {
                sql.append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "objects")).append(" h ON h.object_id=tt.history_table_id")
                    .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "schemas")).append(" hs ON hs.schema_id=h.schema_id");
            }
            sql.append("\nWHERE o.type IN ('U','S','V','TT') AND o.schema_id = ").append(owner.getObjectId());
            if (object != null || objectName != null) {
                sql.append(" AND o.name = ").append(SQLUtils.quoteString(session.getDataSource(), object != null ? object.getName() : objectName));
            } else {
                DBSObjectFilter tableFilters = dataSource.getContainer().getObjectFilter(SQLServerTableBase.class, owner, false);
                if (tableFilters != null && !tableFilters.isEmpty()) {
                    sql.append(" AND (");
                    boolean hasCond = false;
                    for (String incName : CommonUtils.safeCollection(tableFilters.getInclude())) {
                        if (hasCond) sql.append(" OR ");
                        hasCond = true;
                        sql.append(" o.name LIKE ").append(SQLUtils.quoteString(session.getDataSource(), incName));
                    }
                    hasCond = false;
                    for (String incName : CommonUtils.safeCollection(tableFilters.getExclude())) {
                        if (hasCond) sql.append(" OR ");
                        hasCond = true;
                        sql.append(" o.name NOT LIKE ").append(SQLUtils.quoteString(session.getDataSource(), incName));
                    }
                    sql.append(")");
                }
            }

            return session.prepareStatement(sql.toString());
        }

        @Override
        protected SQLServerTableBase fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, @NotNull JDBCResultSet dbResult) {
            String name = JDBCUtils.safeGetString(dbResult, "name");
            if (CommonUtils.isEmpty(name)) {
                log.debug("Empty table name fetched");
                return null;
            }
            if (owner.getDataSource().supportsExternalTables(session) && JDBCUtils.safeGetBoolean(dbResult, "is_external")) {
                return new SQLServerExternalTable(owner, dbResult, name);
            }
            String type = JDBCUtils.safeGetStringTrimmed(dbResult, "type");
            if (SQLServerObjectType.U.name().equals(type) || SQLServerObjectType.S.name().equals(type)) {
                if (owner.getDatabase().isTempDatabase()) {
                    String originalName = SQLServerUtils.stripTempdbTableName(name);
                    if (originalName != null) {
                        return new SQLServerTableTemp(owner, dbResult, name, originalName);
                    }
                }
                return new SQLServerTable(owner, dbResult, name);
            } else if (SQLServerObjectType.TT.name().equals(type)) {
                return new SQLServerTableType(owner, dbResult, name);
            } else {
                return new SQLServerView(owner, dbResult, name);
            }
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, @Nullable SQLServerTableBase forTable)
            throws SQLException
        {
            StringBuilder sql = new StringBuilder();
            sql.append("SELECT c.*,t.name as table_name,t.schema_id,cc.is_persisted,cc.definition as computed_definition");
            if (owner.getDataSource().supportsColumnProperty()) {
                sql.append(", COLUMNPROPERTY(c.object_id, c.name, 'charmaxlen') as char_max_length");
            }
            // A table type's column keeps its description as a type column (the type's id), not as a column of the type's object.
            // sys.table_types is not in Azure Synapse (SQLServerDatabase's type list leaves it out there too)
            boolean readTypeColumns = !owner.getDataSource().isSynapseDatabase();
            // The default constraint's description is its own (the constraint's id), not the column's
            sql.append(", dc.definition as default_definition,dc.name as default_constraint_name,dc.is_system_named as default_constraint_system_named,")
                .append("epd.value as default_constraint_description,")
                .append(readTypeColumns ? "COALESCE(ep.value, ept.value)" : "ep.value").append(" as description\nFROM ")
                .append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "all_columns")).append(" c")
                .append("\nJOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "all_objects")).append(" t ON t.object_id=c.object_id")
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "default_constraints")).append(" dc ON dc.parent_object_id=t.object_id AND dc.parent_column_id=c.column_id")
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(owner.getDatabase())).append(" epd ON epd.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId()).append(" AND epd.major_id=dc.object_id AND epd.minor_id=0 AND epd.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'")
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(owner.getDatabase())).append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId()).append(" AND ep.major_id=t.object_id AND ep.minor_id=c.column_id AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'");
            if (readTypeColumns) {
                sql.append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "table_types")).append(" tt ON t.type='TT' AND tt.type_table_object_id=t.object_id")
                    .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(owner.getDatabase())).append(" ept ON ept.class=").append(SQLServerObjectClass.TYPE_COLUMN.getClassId()).append(" AND ept.major_id=tt.user_type_id AND ept.minor_id=c.column_id AND ept.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'");
            }
            sql
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "computed_columns")).append(" cc ON cc.object_id=t.object_id AND cc.column_id=c.column_id")
                .append("\nWHERE ");
            if (forTable != null) {
                sql.append("t.object_id=?");
            } else {
                sql.append("t.schema_id=?");
            }
            sql.append("\nORDER BY c.object_id,c.column_id");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (forTable != null) {
                dbStat.setLong(1, forTable.getObjectId());
            } else {
                dbStat.setLong(1, owner.getObjectId());
            }
            return dbStat;
        }

        @Override
        protected SQLServerTableColumn fetchChild(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, @NotNull SQLServerTableBase table, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new SQLServerTableColumn(session.getProgressMonitor(), table, dbResult);
        }

    }

    /////////////////////////////////////////////////////////
    // Indexes

    @Association
    public List<SQLServerTableIndex> getIndexes(DBRProgressMonitor monitor) throws DBException {
        List<SQLServerTableIndex> allIndexes = new ArrayList<>();
        for (SQLServerTableBase table : getTables(monitor)) {
            allIndexes.addAll(CommonUtils.safeCollection(table.getIndexes(monitor)));
        }
        return allIndexes;
    }

    /**
     * Index cache implementation
     */
    static class IndexCache extends JDBCCompositeCache<SQLServerSchema, SQLServerTableBase, SQLServerTableIndex, SQLServerTableIndexColumn> {
        private static final int INDEX_TYPE_HEAP = 0;
        static final int INDEX_TYPE_CLUSTERED_ROWSTORE = 1;
        static final int INDEX_TYPE_NONCLUSTERED_ROWSTORE = 2;
        // The kinds whose CREATE statement has its own form (SQLServerTableIndex reads their definitions)
        static final int INDEX_TYPE_XML = 3;
        static final int INDEX_TYPE_SPATIAL = 4;
        static final int INDEX_TYPE_CLUSTERED_COLUMNSTORE = 5;
        static final int INDEX_TYPE_NONCLUSTERED_COLUMNSTORE = 6;
        private static final int INDEX_TYPE_NONCLUSTERED_HASH = 7;

        IndexCache(TableCache tableCache)
        {
            super(tableCache, SQLServerTableBase.class, "table_name", "name");
        }

        @Override
        public void removeObject(@NotNull SQLServerTableIndex object, boolean resetFullCache) {
            super.removeObject(object, resetFullCache);
            object.getTable().resetIndexOptions();
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, SQLServerTableBase forTable)
            throws SQLException
        {
            StringBuilder sql = new StringBuilder();
            // The description of each index (the MS_Description extended property, as tables and routines read theirs)
            sql.append("SELECT i.*,ic.index_column_id,ic.column_id,ic.key_ordinal,ic.is_descending_key,ic.is_included_column,t.name as table_name,ep.value as description");
            // The primary XML index of a secondary XML index, which the table DDL writes before it. Babelfish and Synapse have
            // no XML indexes (and no sys.xml_indexes to read)
            if (owner.getDataSource().isBabelfish() || owner.getDataSource().isSynapseDatabase()) {
                sql.append(",NULL AS using_xml_index_id");
            } else {
                sql.append(",(SELECT xi.using_xml_index_id FROM ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "xml_indexes"))
                    .append(" xi WHERE xi.object_id=i.object_id AND xi.index_id=i.index_id) AS using_xml_index_id");
            }
            sql.append("\nFROM ")
                .append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "indexes")).append(" i")
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(owner.getDatabase()))
                .append(" ep ON ep.class=").append(SQLServerObjectClass.INDEX.getClassId())
                .append(" AND ep.major_id=i.object_id AND ep.minor_id=i.index_id AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("', ")
                .append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "index_columns")).append(" ic, ")
                .append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "all_objects")).append(" t").append("\n");
            sql.append("WHERE t.object_id = i.object_id AND ic.object_id=i.object_id AND ic.index_id=i.index_id");
            // The partitioning column the server adds to a partitioned index (and the only row of a partitioned heap) is
            // listed with key ordinal 0 and is not included: not a column of the index
            sql.append(" AND (ic.key_ordinal > 0 OR ic.partition_ordinal = 0 OR ic.is_included_column = 1)");
            if (forTable != null) {
                sql.append(" AND t.object_id = ?");
            } else {
                sql.append(" AND t.schema_id = ?");
            }
            sql.append("\nORDER BY i.object_id,i.index_id,ic.key_ordinal");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (forTable != null) {
                dbStat.setLong(1, forTable.getObjectId());
            } else {
                dbStat.setLong(1, owner.getObjectId());
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected SQLServerTableIndex fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, @NotNull SQLServerTableBase parent, @NotNull
        String indexName, @NotNull
        JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            int indexTypeNum = JDBCUtils.safeGetInt(dbResult, "type");
            DBSIndexType indexType;
            switch (indexTypeNum) {
                case INDEX_TYPE_HEAP:
                    indexType = SQLServerConstants.INDEX_TYPE_HEAP;
                    break;
                case INDEX_TYPE_CLUSTERED_ROWSTORE:
                case INDEX_TYPE_CLUSTERED_COLUMNSTORE:
                    indexType = DBSIndexType.CLUSTERED;
                    break;
                case INDEX_TYPE_NONCLUSTERED_ROWSTORE:
                case INDEX_TYPE_NONCLUSTERED_COLUMNSTORE:
                    indexType = SQLServerConstants.INDEX_TYPE_NON_CLUSTERED;
                    break;
                case INDEX_TYPE_NONCLUSTERED_HASH:
                    indexType = DBSIndexType.HASHED;
                    break;
                case INDEX_TYPE_XML:
                case INDEX_TYPE_SPATIAL:
                default:
                    indexType = DBSIndexType.OTHER;
                    break;
            }
            boolean isColumnstoreIndex = indexTypeNum == INDEX_TYPE_CLUSTERED_COLUMNSTORE
                || indexTypeNum == INDEX_TYPE_NONCLUSTERED_COLUMNSTORE;
            return new SQLServerTableIndex(
                parent,
                indexName,
                indexType,
                dbResult,
                isColumnstoreIndex);
        }

        @Nullable
        @Override
        protected SQLServerTableIndexColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull SQLServerTableBase parent,
            @NotNull SQLServerTableIndex object,
            @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            long indexColumnId = JDBCUtils.safeGetInt(dbResult, "index_column_id");
            long columnId = JDBCUtils.safeGetInt(dbResult, "column_id");
            SQLServerTableColumn tableColumn = columnId == 0 ? null : parent.getAttribute(session.getProgressMonitor(), columnId);
            if (tableColumn == null && columnId != 0) {
                noteMissingColumn(object, parent, "#" + columnId); //$NON-NLS-1$
                return null;
            }
            int ordinal = JDBCUtils.safeGetInt(dbResult, "key_ordinal");
            boolean ascending = JDBCUtils.safeGetInt(dbResult, "is_descending_key") == 0;
            boolean included = JDBCUtils.safeGetInt(dbResult, "is_included_column") == 1;

            return new SQLServerTableIndexColumn[] {
                new SQLServerTableIndexColumn(object, indexColumnId, tableColumn, ordinal, ascending, included)
            };
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableIndex index, @NotNull List<SQLServerTableIndexColumn> rows)
        {
            SQLServerSchema.sortIndexColumns(rows);
            index.setColumns(rows);
        }
    }

    /**
     * Order key columns before included columns without changing SQL Server ordinal metadata.
     * Public for regression tests running in a separate OSGi test bundle.
     */
    public static void sortIndexColumns(@NotNull List<SQLServerTableIndexColumn> rows) {
        // Included columns have key_ordinal = 0, but follow the index key columns.
        // Keep the SQL Server ordinal metadata intact and use index_column_id to order includes.
        rows.sort(Comparator.comparing(SQLServerTableIndexColumn::isIncluded)
            .thenComparingInt(SQLServerTableIndexColumn::getOrdinalPosition)
            .thenComparingLong(SQLServerTableIndexColumn::getObjectId));
    }

    /**
     * Constraint cache implementation
     */
    static class UniqueConstraintCache extends JDBCCompositeCache<SQLServerSchema, SQLServerTableBase, SQLServerTableUniqueKey, SQLServerTableIndexColumn> {

        UniqueConstraintCache(TableCache tableCache) {
            super(tableCache, SQLServerTableBase.class, "table_name", "name");
        }

        @Override
        public void removeObject(@NotNull SQLServerTableUniqueKey object, boolean resetFullCache) {
            super.removeObject(object, resetFullCache);
            object.getTable().resetIndexOptions();
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @Nullable
        SQLServerTableBase forParent) throws SQLException {

            StringBuilder sql = new StringBuilder(500);
            // The description of each key (the MS_Description extended property, as tables and routines read theirs)
            sql.append(
                "SELECT kc.*,t.name as table_name,ep.value as description FROM \n")
                .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "key_constraints")).append(" kc")
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(schema.getDatabase()))
                .append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId())
                .append(" AND ep.major_id=kc.object_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("',")
                .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "all_objects")).append(" t\n");
            sql.append("WHERE kc.parent_object_id=t.object_id AND kc.schema_id=?");
            if (forParent != null) {
                sql.append(" AND kc.parent_object_id=?");
            }
            sql.append("\nORDER BY kc.name");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setLong(1, schema.getObjectId());
            if (forParent != null) {
                dbStat.setLong(2, forParent.getObjectId());
            }
            return dbStat;
        }

        @Override
        protected SQLServerTableUniqueKey fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @NotNull
        SQLServerTableBase table, @NotNull String childName, @NotNull
        JDBCResultSet resultSet) throws SQLException, DBException {
            String name = JDBCUtils.safeGetString(resultSet, "name");
            String type = JDBCUtils.safeGetString(resultSet, "type");
            long indexId = JDBCUtils.safeGetLong(resultSet, "unique_index_id");
            boolean isSystemNamed = JDBCUtils.safeGetInt(resultSet, "is_system_named") != 0;
            // Null when the table's index list was read before the key was created: kept without its index (no columns)
            SQLServerTableIndex index = table.getIndex(session.getProgressMonitor(), indexId);
            if (index == null) {
                noteUnread(table, DBSPartiallyRead.Part.CONSTRAINT, name, "its index was not found");
            } else if (DBSPartiallyRead.isUnread(table, DBSPartiallyRead.Part.INDEX, index)) {
                noteUnread(table, DBSPartiallyRead.Part.CONSTRAINT, name, "a column of its index was not found");
            }
            DBSEntityConstraintType cType = "PK".equals(type) ? DBSEntityConstraintType.PRIMARY_KEY : DBSEntityConstraintType.UNIQUE_KEY;
            // Not every server has the column: a key is enforced where it can't be declared otherwise
            boolean enforced = JDBCUtils.safeGetBoolean(resultSet, "is_enforced", true);
            return new SQLServerTableUniqueKey(table, name, JDBCUtils.safeGetString(resultSet, "description"), cType, index, enforced, true);
        }

        @Override
        protected SQLServerTableIndexColumn[] fetchObjectRow(@NotNull JDBCSession session, @NotNull SQLServerTableBase table, @NotNull
        SQLServerTableUniqueKey forObject, @NotNull
        JDBCResultSet resultSet) throws SQLException, DBException {
            return new SQLServerTableIndexColumn[0];//forObject.getIndex().getAttributeReferences(session.getProgressMonitor()).toArray(new SQLServerTableIndexColumn[0]);
        }

        @Override
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableUniqueKey object, @NotNull List<SQLServerTableIndexColumn> children) {

        }
    }

    class ForeignKeyCache extends JDBCCompositeCache<SQLServerSchema, SQLServerTableBase, SQLServerTableForeignKey, SQLServerTableForeignKeyColumn> {
        ForeignKeyCache()
        {
            super(tableCache, SQLServerTableBase.class, "table_name", "name");
        }

        @Override
        protected void loadObjects(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerSchema schema, @Nullable SQLServerTableBase forParent)
            throws DBException
        {
            // Cache schema indexes if no table specified
            if (forParent == null) {
                indexCache.getAllObjects(monitor, schema);
            }
            super.loadObjects(monitor, schema, forParent);
        }

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, @Nullable
        SQLServerTableBase forTable)
            throws SQLException
        {
            StringBuilder sql = new StringBuilder(500);
            // The description of each foreign key (the MS_Description extended property, as tables and routines read theirs)
            sql.append("SELECT t.name as table_name,fk.name,fk.key_index_id,fk.is_disabled,fk.delete_referential_action,fk.update_referential_action," +
                "fkc.*,tr.schema_id referenced_schema_id,tr.name referenced_table_name,ep.value as description\nFROM ")
                .append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "tables")).append(" t,")
                .append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "foreign_keys")).append(" fk")
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(owner.getDatabase()))
                .append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId())
                .append(" AND ep.major_id=fk.object_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("',")
                .append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "foreign_key_columns")).append(" fkc")
                // The server leaves out a referenced table that the login may not see, but not the foreign key
                .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getSystemTableName(owner.getDatabase(), "tables"))
                .append(" tr ON tr.object_id=fkc.referenced_object_id")
                .append("\nWHERE t.object_id = fk.parent_object_id AND fk.object_id=fkc.constraint_object_id");
            if (forTable != null) {
                sql.append(" AND t.object_id=?");
            } else {
                sql.append(" AND t.schema_id=?");
            }
            sql.append("\nORDER BY fkc.constraint_object_id, fkc.constraint_column_id");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (forTable != null) {
                dbStat.setLong(1, forTable.getObjectId());
            } else {
                dbStat.setLong(1, owner.getObjectId());
            }
            return dbStat;
        }

        @Nullable
        @Override
        protected SQLServerTableForeignKey fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema owner, @NotNull
        SQLServerTableBase parent, @NotNull String indexName, @NotNull
        JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            // What is not found was created after its list was read and can't be read now, or the login may not see it: the foreign key
            // is kept without its referenced key
            DBSEntityConstraint refConstraint = findReferencedKey(session.getProgressMonitor(), owner, dbResult);

            String fkName = JDBCUtils.safeGetString(dbResult, "name");
            DBSForeignKeyModifyRule deleteRule = SQLServerUtils.getForeignKeyModifyRule(JDBCUtils.safeGetInt(dbResult, "delete_referential_action"));
            DBSForeignKeyModifyRule updateRule = SQLServerUtils.getForeignKeyModifyRule(JDBCUtils.safeGetInt(dbResult, "update_referential_action"));
            return new SQLServerTableForeignKey(parent, fkName, JDBCUtils.safeGetString(dbResult, "description"), refConstraint, deleteRule, updateRule, true);
        }

        @Nullable
        private DBSEntityConstraint findReferencedKey(
            @NotNull DBRProgressMonitor monitor,
            @NotNull SQLServerSchema owner,
            @NotNull JDBCResultSet dbResult
        ) throws DBException {
            long refSchemaId = JDBCUtils.safeGetLong(dbResult, "referenced_schema_id");
            SQLServerSchema refSchema = owner.getDatabase().getSchema(monitor, refSchemaId);
            if (refSchema == null) {
                log.debug("Ref schema " + refSchemaId + " not found");
                return null;
            }
            long refTableId = JDBCUtils.safeGetLong(dbResult, "referenced_object_id");
            SQLServerTable refTable = refSchema.findTable(monitor, refTableId, JDBCUtils.safeGetString(dbResult, "referenced_table_name"));
            if (refTable == null) {
                log.debug("Ref table " + refTableId + " not found in schema " + refSchema.getName());
                return null;
            }
            long refIndexId = JDBCUtils.safeGetLong(dbResult, "key_index_id");
            SQLServerTableIndex index = refTable.getIndex(monitor, refIndexId);
            if (index == null) {
                log.debug("Ref index " + refIndexId + " not found in table " + refTable.getFullyQualifiedName(DBPEvaluationContext.UI));
                return null;
            }
            for (SQLServerTableUniqueKey refPK : CommonUtils.safeCollection(refTable.getConstraints(monitor))) {
                if (refPK.getIndex() == index) {
                    return refPK;
                }
            }
            return index;
        }

        @Nullable
        @Override
        protected SQLServerTableForeignKeyColumn[] fetchObjectRow(
            @NotNull JDBCSession session,
            @NotNull SQLServerTableBase parent,
            @NotNull SQLServerTableForeignKey object,
            @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            DBRProgressMonitor monitor = session.getProgressMonitor();
            int columnId = JDBCUtils.safeGetInt(dbResult, "constraint_column_id");

            SQLServerTableBase fkTable = object.getParentObject();
            SQLServerTableBase refTable = object.getReferencedTable();
            long fkColumnId = JDBCUtils.safeGetLong(dbResult, "parent_column_id");
            SQLServerTableColumn fkColumn = fkTable.getAttribute(monitor, fkColumnId);
            if (fkColumn == null) {
                noteMissingColumn(object, fkTable, "#" + fkColumnId); //$NON-NLS-1$
            }
            // No referenced table when its key was not found (fetchObject): its rows are left out like rows of an unknown column
            // (a column without a referenced column would break the callers that join on it), so the foreign key has no columns
            long refColumnId = JDBCUtils.safeGetLong(dbResult, "referenced_column_id");
            SQLServerTableColumn refColumn = refTable == null ? null : refTable.getAttribute(monitor, refColumnId);
            if (refTable != null && refColumn == null) {
                noteMissingColumn(object, refTable, "#" + refColumnId); //$NON-NLS-1$
            }
            if (fkColumn == null || refColumn == null) {
                return null;
            }
            return new SQLServerTableForeignKeyColumn[] { new SQLServerTableForeignKeyColumn(
                object,
                fkColumn,
                columnId,
                refColumn) };
        }

        @Override
        @SuppressWarnings("unchecked")
        protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableForeignKey foreignKey, @NotNull List<SQLServerTableForeignKeyColumn> rows)
        {
            foreignKey.setAttributeReferences(rows);
        }

    }

    //////////////////////////////////////////////////
    // Sequences

    @Association
    public Collection<SQLServerSequence> getSequences(DBRProgressMonitor monitor) throws DBException {
        return sequenceCache.getAllObjects(monitor, this);
    }

    static class SequenceCache extends JDBCObjectCache<SQLServerSchema, SQLServerSequence> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema schema) throws SQLException {
            StringBuilder sql = new StringBuilder(500);
            // The type's name and, for a user type, its schema: the sequence's DDL names the type (SQLServerSequence.getDataType)
            // and the description (the MS_Description extended property, as tables and routines read theirs)
            sql.append(
                "SELECT s.*, t.name AS type_name, CASE WHEN t.is_user_defined = 1 THEN ts.name END AS type_schema_name, ep.value AS description FROM \n")
                .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "sequences")).append(" s\n")
                .append("LEFT JOIN ").append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "types"))
                .append(" t ON t.user_type_id = s.user_type_id\n")
                .append("LEFT JOIN ").append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "schemas"))
                .append(" ts ON ts.schema_id = t.schema_id\n")
                .append("LEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(schema.getDatabase()))
                .append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId())
                .append(" AND ep.major_id=s.object_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'\n");
            sql.append("WHERE s.schema_id=?");
            sql.append("\nORDER BY s.name");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setLong(1, schema.getObjectId());
            return dbStat;
        }

        @Override
        protected SQLServerSequence fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new SQLServerSequence(schema,
                JDBCUtils.safeGetLong(resultSet, "object_id"),
                JDBCUtils.safeGetString(resultSet, "name"),
                JDBCUtils.safeGetString(resultSet, "description"),
                CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "current_value")),
                CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "minimum_value")),
                CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "maximum_value")),
                CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "increment")),
                CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "start_value")),
                JDBCUtils.safeGetBoolean(resultSet, "is_cycling"),
                JDBCUtils.safeGetBoolean(resultSet, "is_cached"),
                JDBCUtils.safeGetInteger(resultSet, "cache_size"),
                JDBCUtils.safeGetString(resultSet, "type_name"),
                JDBCUtils.safeGetString(resultSet, "type_schema_name"),
                JDBCUtils.safeGetInt(resultSet, "precision"),
                true);
        }

    }

    //////////////////////////////////////////////////
    // Synonyms

    @Association
    public Collection<SQLServerSynonym> getSynonyms(DBRProgressMonitor monitor) throws DBException {
        return synonymCache.getAllObjects(monitor, this);
    }

    public SQLServerSynonym getSynonym(DBRProgressMonitor monitor, String name) throws DBException {
        return synonymCache.getObject(monitor, this, name);
    }

    static class SynonymCache extends JDBCObjectCache<SQLServerSchema, SQLServerSynonym> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema schema) throws SQLException {
            StringBuilder sql = new StringBuilder(500);
            // The description (the MS_Description extended property, as tables and routines read theirs)
            sql.append("SELECT s.*, ep.value AS description FROM \n")
                .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "synonyms")).append(" s\n")
                .append("LEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(schema.getDatabase()))
                .append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId())
                .append(" AND ep.major_id=s.object_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'\n");
            sql.append("WHERE s.schema_id=?");
            sql.append("\nORDER BY s.name");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setLong(1, schema.getObjectId());
            return dbStat;
        }

        @Override
        protected SQLServerSynonym fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new SQLServerSynonym(schema,
                JDBCUtils.safeGetLong(resultSet, "object_id"),
                JDBCUtils.safeGetString(resultSet, "name"),
                JDBCUtils.safeGetString(resultSet, "base_object_name"),
                JDBCUtils.safeGetString(resultSet, "description"),
                true);
        }

    }

    //////////////////////////////////////////////////
    // Procedures

    @Override
    @Association
    public Collection<SQLServerProcedure> getProcedures(DBRProgressMonitor monitor) throws DBException {
        return procedureCache.getAllObjects(monitor, this);
    }

    @Override
    public SQLServerProcedure getProcedure(DBRProgressMonitor monitor, String name) throws DBException {
        return procedureCache.getObject(monitor, this, name);
    }

    /**
     * Stored procedures (P, PC, X) for the navigator "Procedures" folder.
     * getProcedures() keeps returning functions too, because SQL completion, name lookup and
     * DBSProcedureContainer callers must see both kinds.
     */
    @NotNull
    @Association
    public List<SQLServerProcedure> getProceduresOnly(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getProcedures(monitor).stream()
            .filter(proc -> proc.getProcedureType() == DBSProcedureType.PROCEDURE)
            .toList();
    }

    /**
     * Functions (FN, IF, TF, FS, FT) for the navigator "Functions" folder.
     */
    @NotNull
    @Association
    public List<SQLServerProcedure> getFunctionsOnly(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getProcedures(monitor).stream()
            .filter(proc -> proc.getProcedureType() == DBSProcedureType.FUNCTION)
            .toList();
    }

    static class ProcedureCache extends JDBCStructLookupCache<SQLServerSchema, SQLServerProcedure, SQLServerProcedureParameter> {

        public ProcedureCache() {
            super("proc_name");
        }

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @Nullable SQLServerProcedure object, @Nullable String objectName) throws SQLException {
            String sql = "SELECT p.*,ep.value as description" +
                "\nFROM " + SQLServerUtils.getSystemTableName(schema.getDatabase(), "all_objects") + " p" +
                "\nLEFT OUTER JOIN " + SQLServerUtils.getExtendedPropsTableName(schema.getDatabase()) + " ep ON ep.class=" + SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId() + " AND ep.major_id=p.object_id AND ep.minor_id=0 AND ep.name='" + SQLServerConstants.PROP_MS_DESCRIPTION + "'" +
                "\nWHERE p.type IN ('P','PC','X','TF','FN','IF','FS','FT') AND p.schema_id=?" +
                (object != null || objectName != null ? " AND p.name=?" : "") +
                "\nORDER BY p.name";

            JDBCPreparedStatement dbStat = session.prepareStatement(sql);
            dbStat.setLong(1, schema.getObjectId());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }
        @Override
        protected SQLServerProcedure fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            return new SQLServerProcedure(schema, resultSet);
        }

        @Override
        protected JDBCStatement prepareChildrenStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, SQLServerProcedure forObject) throws SQLException {
            StringBuilder sql = new StringBuilder();
            // The description of each parameter (the MS_Description extended property, as tables and routines read theirs)
            sql.append("SELECT p.name as proc_name,pp.*,ep.value as description FROM \n")
                .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "all_objects")).append(" p, ")
                .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "all_parameters")).append(" pp\n")
                .append("LEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(schema.getDatabase()))
                .append(" ep ON ep.class=").append(SQLServerObjectClass.PARAMETER.getClassId())
                .append(" AND ep.major_id=pp.object_id AND ep.minor_id=pp.parameter_id AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'\n")
                .append("\nWHERE p.type IN ('P','PC','X','TF','FN','IF','FS','FT') AND p.object_id = pp.object_id AND ");
            if (forObject == null) {
                sql.append("p.schema_id = ?");
            } else {
                sql.append("p.object_id = ?");
            }
            sql.append("\nORDER BY pp.object_id, pp.parameter_id");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            if (forObject == null) {
                dbStat.setLong(1, schema.getObjectId());
            } else {
                dbStat.setLong(1, forObject.getObjectId());
            }
            return dbStat;
        }

        @Override
        protected SQLServerProcedureParameter fetchChild(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @NotNull SQLServerProcedure parent, @NotNull JDBCResultSet dbResult) throws SQLException, DBException {
            return new SQLServerProcedureParameter(session.getProgressMonitor(), parent, dbResult);
        }
    }

    //////////////////////////////////////////////////
    // Triggers

    @Association
    public Collection<SQLServerTableTrigger> getTriggers(DBRProgressMonitor monitor) throws DBException {
        return triggerCache.getAllObjects(monitor, this);
    }

    class TriggerCache extends JDBCObjectLookupCache<SQLServerSchema, SQLServerTableTrigger> {

        @NotNull
        @Override
        public JDBCStatement prepareLookupStatement(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @Nullable SQLServerTableTrigger object, @Nullable String objectName) throws SQLException {
            final SQLServerDataSource dataSource = schema.getDataSource();
            StringBuilder sql = new StringBuilder(500);
            sql.append("SELECT ");
            if (dataSource.isBabelfish()) {
                sql.append("t.*, ''");
            }
            else if (dataSource.isServerVersionAtLeast(14, 0)) {
                sql.append(" t.*, (SELECT STRING_AGG(te.type_desc, ', ') FROM ")
                    .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "trigger_events")).append(" te ")
                    .append("WHERE t.object_id = te.object_id)");
            } else {
                sql.append("t.*, SUBSTRING((SELECT ', ' + te.type_desc AS [text()] FROM ")
                    .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "trigger_events")).append(" te ")
                    .append("WHERE t.object_id = te.object_id FOR XML PATH ('')), 2, 1000)");
            }
            // The description (the MS_Description extended property, as tables and routines read theirs)
            sql.append(" as trigger_type, ep.value as description FROM ")
                    .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "triggers")).append(" t,")
                    .append(SQLServerUtils.getSystemTableName(schema.getDatabase(), "all_objects")).append(" o")
                    .append("\nLEFT OUTER JOIN ").append(SQLServerUtils.getExtendedPropsTableName(schema.getDatabase()))
                    .append(" ep ON ep.class=").append(SQLServerObjectClass.OBJECT_OR_COLUMN.getClassId())
                    .append(" AND ep.major_id=o.object_id AND ep.minor_id=0 AND ep.name='").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'")
                    .append("\n");
            sql.append("WHERE o.object_id=t.object_id AND o.schema_id=?");
            if (object != null || objectName != null) {
                sql.append(" AND t.name=?");
            }
            sql.append("\nORDER BY t.name");

            JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
            dbStat.setLong(1, schema.getObjectId());
            if (object != null || objectName != null) {
                dbStat.setString(2, object != null ? object.getName() : objectName);
            }
            return dbStat;
        }

        @Override
        protected SQLServerTableTrigger fetchObject(@NotNull JDBCSession session, @NotNull SQLServerSchema schema, @NotNull JDBCResultSet resultSet) throws SQLException, DBException {
            long tableId = JDBCUtils.safeGetLong(resultSet, "parent_id");
            SQLServerTableBase table = getTableWithTriggerSupport(session.getProgressMonitor(), tableId);
            if (table == null) {
                log.debug("Trigger owner " + tableId + " not found");
                return null;
            }
            return new SQLServerTableTrigger(table, resultSet);
        }

        @Nullable
        private SQLServerTableBase getTableWithTriggerSupport(DBRProgressMonitor monitor, long tableId) throws DBException {
            for (SQLServerTableBase table: tableCache.getAllObjects(monitor, SQLServerSchema.this)) {
                if (table.getObjectId() == tableId && table.supportsTriggers()) {
                    return table;
                }
            }
            log.debug("Table '" + tableId + "' not found in schema " + getName());
            return null;
        }
    }

    @Override
    public String toString() {
        return getFullyQualifiedName(DBPEvaluationContext.UI);
    }
}
