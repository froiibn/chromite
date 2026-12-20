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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerObjectType;
import com.seizia.chromite.ext.mssql.model.ServerType;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCQueryTransformProvider;
import com.seizia.chromite.model.exec.DBCQueryTransformType;
import com.seizia.chromite.model.exec.DBCQueryTransformer;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.sql.QueryTransformerTop;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObjectFilter;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLServerMetaModel
 *
 * 변경 이력:
 * - 2026-12-06 Chromite: 소스 읽기({@code extractSource})에서 {@code SQLServerView}일 때 {@code CREATE VIEW}를
 *   {@code CREATE OR REPLACE VIEW}로 바꾸던 분기를 지움. 이 메타 모델의 개체는 {@code GenericView}·{@code GenericProcedure}·
 *   {@code GenericTableBase}의 하위 클래스라 {@code SQLServerView}(전용 SQL Server 드라이버의 {@code JDBCTable} 하위 클래스)일 수 없어
 *   닿지 않는 코드였다. SQL Server에는 {@code CREATE OR REPLACE VIEW}도 없다 (앱 변경 265, docs/chromite/model-fixes.md)
 * - 2026-12-11 Chromite: 소스 읽기가 NULL 행(암호화된 모듈)을 글 "null"로 잇지 않음({@code SQLServerUtils.readDefinitionRows})
 *   (앱 변경 322, docs/chromite/schema-compare.md "읽을 수 없는 정의")
 * - 2026-12-20 Chromite: SQL Server(2005 이상)의 뷰·루틴·트리거 소스를 {@code sys.sql_modules}에서 스키마·이름으로 읽음. 이 모델의 개체는
 *   {@code SQLServerObject}가 아니라 그 분기(와 {@code getProcedureDDL}의 같은 분기)에 닿지 않았고, 대신 쓰인 {@code syscomments} 질의는 매개 변수를
 *   Sybase에서만 넣어 모든 소스가 "The value is not set for the parameter number 1"로 실패했다. 닿지 않던 두 분기와 쓰지 않게 된 매개 변수를 지움
 *   (결함 539, docs/chromite/model-fixes.md "일반 SQL Server 모델의 소스")
 * - 2026-12-20 Chromite: SQL Server(2005 이상) 테이블 열이 사용자 정의 형식이면 형식의 스키마를 읽음({@link #createTableColumnImpl}). JDBC 열
 *   메타데이터는 형식 이름만 주어 테이블 DDL이 형식을 스키마 없이 썼다(결함 547, docs/chromite/model-fixes.md "일반 SQL Server 모델의 사용자 정의 형식 열")
 * - 2026-12-20 Chromite: 테이블 열 중 정렬 규칙이 데이터베이스 기본값과 다른 열을 읽음({@link #readColumnCollations}). JDBC 열 메타데이터에는
 *   정렬 규칙이 없어 테이블 DDL이 {@code COLLATE}를 빠뜨렸다(결함 551, docs/chromite/model-fixes.md "일반 SQL Server 모델의 열 길이와 정렬 규칙")
 * - 2026-12-20 Chromite: 드라이버 형식 목록을 {@link SQLServerGenericDataType}으로 만듦({@link #createDataTypeCache}). {@code nchar}가 문자열 형식이
 *   되어 테이블 DDL이 길이를 쓴다(결함 556, docs/chromite/model-fixes.md "일반 SQL Server 모델의 nchar 길이")
 * - 2026-12-20 Chromite: SQL Server(2005 이상) 스키마의 루틴을 카탈로그의 종류로 읽음({@link #loadRoutines}). JDBC 루틴 메타데이터가 모든 루틴을
 *   SQL_PT_FUNCTION으로 주어 프로시저까지 테이블 반환 함수였다. 루틴 매개변수의 nchar·nvarchar 길이를 글자 수로, 사용자 정의 형식을
 *   {@code 스키마.형식}으로 고침({@link #completeParameters}) (결함 558, docs/chromite/model-fixes.md "일반 SQL Server 모델의 루틴 종류와 매개변수")
 * - 2026-12-20 Chromite: 루틴의 종류가 카탈로그의 것인지 알림({@link #readsRoutineKinds}). 루틴 삭제가 그때만 함수를 {@code DROP FUNCTION}으로
 *   쓴다 (결함 562, docs/chromite/model-fixes.md "일반 SQL Server 모델의 루틴 삭제")
 * - 2026-12-20 Chromite: 시퀀스를 {@link SQLServerGenericSequence}로 만들고 형식·시작 값·순환·캐시를 함께 읽음. 스키마는 시퀀스의 DB의
 *   {@code sys.schemas}에서 이름으로 찾음({@link #prepareSequencesLoadStatement}). {@code SCHEMA_NAME()}은 세션의 DB에서 찾아, 연결의 기본 DB가
 *   다른 DB면 시퀀스 폴더가 비었다 (결함 569, docs/chromite/model-fixes.md "일반 SQL Server 모델의 시퀀스")
 * - 2026-12-20 Chromite: 시노님의 스키마를 시노님의 DB의 {@code sys.schemas}에서, 트리거 목록(스키마 id가 없는 스키마)과 Sybase·SQL Server 2000의
 *   소스의 소유자를 그 DB의 {@code sysusers}에서 이름으로 찾음. {@code SCHEMA_NAME()}·{@code USER_NAME()}은 세션의 DB에서 찾아, 연결의 기본 DB가
 *   다른 DB면 시노님 폴더가 비었다. 스키마의 "Table triggers" 폴더가 그 스키마의 테이블 트리거만 읽음({@link #prepareTableTriggersLoadStatement}).
 *   전에는 DB의 모든 트리거를 읽어 다른 스키마의 같은 이름 테이블의 트리거가 섞였다 (결함 576, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 다른 DB 개체")
 * - 2026-12-20 Chromite: 카탈로그가 없는 컨테이너(드라이버 매개변수 {@code omit-catalog})의 트리거·시노님 목록과 Sybase 루틴 목록·소스가
 *   세션의 DB의 카탈로그 표를 읽음({@link #getDatabasePrefix}). 전에는 카탈로그 이름을 읽다 NullPointerException으로 실패했고, Sybase 루틴
 *   목록은 연결 이름을 DB 이름으로 썼다 (결함 582, docs/chromite/model-fixes.md "일반 SQL Server 모델의 Modify와 카탈로그 없는 연결")
 */
public class SQLServerMetaModel extends GenericMetaModel implements DBCQueryTransformProvider
{
    private static final Log log = Log.getLog(SQLServerMetaModel.class);

    private final boolean sqlServer;
    private final Map<String, Boolean> sysViewsCache = new HashMap<>();
    private boolean hasMetaDataProcedureView;

    public SQLServerMetaModel() {
        this(true);
    }

    public SQLServerMetaModel(boolean sqlServer) {
        super();
        this.sqlServer = sqlServer;
    }

    public boolean isSqlServer() {
        return sqlServer;
    }

    /**
     * The database part of a catalog table's name ({@code db.}), or none for a container without a catalog (a connection whose
     * driver omits catalogs, {@code omit-catalog}): its tables are then those of the session's database.
     */
    @NotNull
    private static String getDatabasePrefix(@Nullable GenericCatalog catalog) {
        return catalog == null ? "" : DBUtils.getQuotedIdentifier(catalog) + ".";
    }

    private boolean isSapIQ(GenericDataSource dataSource) {
        String productName = dataSource.getInfo().getDatabaseProductName();
        return productName != null && (productName.contains("IQ SAP") || productName.contains("SAP IQ") || productName.contains("Sybase IQ"));
    }

    @NotNull
    @Override
    public SQLServerGenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new SQLServerGenericDataSource(monitor, container, this);
    }

    @Override
    public SQLServerGenericDatabase createCatalogImpl(@NotNull GenericDataSource dataSource, @NotNull String catalogName) {
        return new SQLServerGenericDatabase(dataSource, catalogName);
    }

    @Override
    public SQLServerGenericSchema createSchemaImpl(@NotNull GenericDataSource dataSource, GenericCatalog catalog, @NotNull String schemaName) throws DBException {
        return new SQLServerGenericSchema(dataSource, catalog, schemaName, 0);
    }

    @Override
    public GenericDataTypeCache createDataTypeCache(@NotNull GenericStructContainer container) {
        // The driver's types as SQLServerGenericDataType: nchar is a string type, so table DDL writes its length
        return new GenericDataTypeCache(container) {
            @NotNull
            @Override
            protected GenericDataType makeDataType(@NotNull JDBCResultSet dbResult, String name, int valueType) {
                return new SQLServerGenericDataType(
                    owner,
                    valueType,
                    name,
                    JDBCUtils.safeGetString(dbResult, JDBCConstants.LOCAL_TYPE_NAME),
                    JDBCUtils.safeGetBoolean(dbResult, JDBCConstants.UNSIGNED_ATTRIBUTE),
                    JDBCUtils.safeGetInt(dbResult, JDBCConstants.SEARCHABLE) != 0,
                    JDBCUtils.safeGetInt(dbResult, JDBCConstants.PRECISION),
                    JDBCUtils.safeGetInt(dbResult, JDBCConstants.MINIMUM_SCALE),
                    JDBCUtils.safeGetInt(dbResult, JDBCConstants.MAXIMUM_SCALE));
            }
        };
    }

    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        return extractSource(monitor, sourceObject.getDataSource(), sourceObject.getCatalog(), sourceObject.getSchema().getName(), sourceObject.getName());
    }

    @Override
    public void loadProcedures(@NotNull DBRProgressMonitor monitor, @NotNull GenericObjectContainer container) throws DBException {
        if (!isSqlServer()) {
            GenericDataSource dataSource = container.getDataSource();
            // The routines' database; a connection without catalogs (omit-catalog) reads the session's
            String dbPrefix = getDatabasePrefix(container.getCatalog());
            try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Sybase procedure list")) {
                // P – Transact-SQL or SQLJ procedure
                // SF – scalar or user-defined functions - from SAP Adaptive Server version 16
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "select distinct so.name as proc_name,su.name as schema_name, so.[type] as type_name\n" +
                        "from " + dbPrefix + "dbo.sysobjects so, "+ dbPrefix + "dbo.sysusers su\n" +
                        "where so.type IN ('P', 'SF')\n" +
                        "and su.uid = so.uid\n" +
                        "and su.name=?"))
                {
                    dbStat.setString(1, container.getName());
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        while (dbResult.nextRow()) {
                            String typeName = JDBCUtils.safeGetString(dbResult, "type_name");
                            DBSProcedureType procedureType = DBSProcedureType.PROCEDURE;
                            if ("SF".equals(typeName)) {
                                procedureType = DBSProcedureType.FUNCTION;
                            }
                            final GenericProcedure procedure = createProcedureImpl(
                                container,
                                JDBCUtils.safeGetString(dbResult, "proc_name"),
                                null,
                                null,
                                procedureType,
                                null);
                            procedure.setSource(JDBCUtils.safeGetString(dbResult, "definition"));
                            container.addProcedure(procedure);
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, dataSource);
            }
        } else if (readsRoutineKinds(container)) {
            loadRoutines(monitor, container);
        } else {
            super.loadProcedures(monitor, container);
        }
    }

    /**
     * Whether the routines of the container have the kind the catalog gives them (procedure or function): Sybase and the
     * schemas of SQL Server 2005 and later read them from the catalog ({@link #loadProcedures}). Elsewhere they come from
     * the JDBC routine metadata, where every SQL Server routine is a function.
     */
    public boolean readsRoutineKinds(@NotNull GenericStructContainer container) {
        return !isSqlServer()
            || container.getDataSource().isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR, 0) && container.getSchema() != null;
    }

    /**
     * The routines of a SQL Server schema, of the kind the catalog gives them (sys.all_objects.type). The JDBC routine
     * metadata of SQL Server (sp_stored_procedures, behind getProcedures and getFunctions) reports every routine as
     * SQL_PT_FUNCTION, so the generic reading made every procedure a function returning a table. These are the routines
     * that procedure lists (SQL and CLR procedures, scalar and table-valued SQL functions; the system routines in the sys
     * schema) under the unique names it gives them (name;1 for a SQL procedure, name;0 for the others).
     */
    private void loadRoutines(@NotNull DBRProgressMonitor monitor, @NotNull GenericObjectContainer container) throws DBException {
        GenericDataSource dataSource = container.getDataSource();
        GenericCatalog catalog = container.getCatalog();
        String systemSchema = SQLServerUtils.getSystemSchemaFQN(dataSource, catalog != null ? catalog.getName() : null, getSystemSchema());
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load routines")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT o.name, o.type\n" +
                    "FROM " + systemSchema + ".all_objects o\n" +
                    "JOIN " + systemSchema + ".schemas s ON s.schema_id = o.schema_id\n" +
                    "WHERE s.name=? AND o.type IN ('P', 'PC', 'FN', 'IF', 'TF')\n" +
                    "ORDER BY o.name")) {
                dbStat.setString(1, container.getSchema().getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        String name = JDBCUtils.safeGetString(dbResult, 1);
                        SQLServerObjectType type = SQLServerObjectType.valueOf(CommonUtils.notEmpty(JDBCUtils.safeGetStringTrimmed(dbResult, 2)));
                        if (CommonUtils.isEmpty(name) || container.hasProcedure(name)) {
                            continue;
                        }
                        DBSProcedureType procedureType = type == SQLServerObjectType.P || type == SQLServerObjectType.PC
                            ? DBSProcedureType.PROCEDURE : DBSProcedureType.FUNCTION;
                        GenericFunctionResultType resultType = switch (type) {
                            case FN -> GenericFunctionResultType.NO_TABLE;
                            case IF, TF -> GenericFunctionResultType.TABLE;
                            default -> null;
                        };
                        container.addProcedure(createProcedureImpl(
                            container,
                            name,
                            name + (type == SQLServerObjectType.P ? ";1" : ";0"),
                            null,
                            procedureType,
                            resultType));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    /**
     * Completes the parameters JDBC procedure metadata (sp_sproc_columns) gives for a SQL Server routine: the length of an
     * nchar or nvarchar parameter there is in bytes (nvarchar(12) is 24), and a user-defined type is named without its
     * schema. The length becomes the number of characters, as the dedicated model and the table columns show it; the JDBC
     * type tells the unit, so an alias type of nchar is counted the same way. A (max) parameter, the largest int there,
     * keeps it. A user type is named {@code schema.type}, as the dedicated
     * model names it and as a variable of it is declared (SQL Server looks an unqualified type name up in dbo only);
     * its schema is read from the catalog (SQL Server 2005 and later) only for a routine that has such a parameter.
     */
    void completeParameters(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure,
        @NotNull Collection<GenericProcedureParameter> parameters
    ) throws DBException {
        GenericDataSource dataSource = procedure.getDataSource();
        if (getServerType() != ServerType.SQL_SERVER || parameters.isEmpty()) {
            return;
        }
        for (GenericProcedureParameter parameter : parameters) {
            long length = parameter.getMaxLength();
            int typeID = parameter.getTypeID();
            if ((typeID == Types.NCHAR || typeID == Types.NVARCHAR) && length > 0 && length < Integer.MAX_VALUE) {
                // Two bytes a character (UCS-2), as SQLServerUtils.getDisplayMaxLength counts them
                parameter.setMaxLength(length / 2);
            }
        }
        if (!dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR, 0)
            || !(dataSource instanceof SQLServerGenericDataSource sqlServerDataSource) || procedure.getSchema() == null) {
            return;
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, procedure, "Read parameter types")) {
            boolean userTypes = false;
            for (GenericProcedureParameter parameter : parameters) {
                if (!CommonUtils.isEmpty(parameter.getTypeName()) && !sqlServerDataSource.isSystemTypeName(session, parameter.getTypeName())) {
                    userTypes = true;
                    break;
                }
            }
            if (!userTypes) {
                return;
            }
            GenericCatalog catalog = procedure.getCatalog();
            String systemSchema = SQLServerUtils.getSystemSchemaFQN(dataSource, catalog != null ? catalog.getName() : null, getSystemSchema());
            Map<Integer, String> typeSchemas = new HashMap<>();
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT p.parameter_id, ts.name\n" +
                    "FROM " + systemSchema + ".parameters p\n" +
                    "JOIN " + systemSchema + ".objects o ON o.object_id = p.object_id\n" +
                    "JOIN " + systemSchema + ".schemas s ON s.schema_id = o.schema_id\n" +
                    "JOIN " + systemSchema + ".types t ON t.user_type_id = p.user_type_id\n" +
                    "JOIN " + systemSchema + ".schemas ts ON ts.schema_id = t.schema_id\n" +
                    "WHERE s.name=? AND o.name=? AND t.is_user_defined = 1")) {
                dbStat.setString(1, procedure.getSchema().getName());
                dbStat.setString(2, procedure.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        typeSchemas.put(dbResult.getInt(1), dbResult.getString(2));
                    }
                }
            }
            for (GenericProcedureParameter parameter : parameters) {
                // JDBC ORDINAL_POSITION is sys.parameters.parameter_id (0 for a function's result)
                String typeSchema = typeSchemas.get(parameter.getOrdinalPosition());
                if (typeSchema != null && !CommonUtils.isEmpty(parameter.getTypeName())) {
                    // The type name as read, as in a table column's DDL (SQLServerGenericTableColumn.getUserTypeSqlName)
                    parameter.setTypeName(DBUtils.getQuotedIdentifier(dataSource, typeSchema) + "." + parameter.getTypeName());
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    @NotNull
    @Override
    public SQLServerGenericProcedure createProcedureImpl(
        @NotNull GenericStructContainer container,
        @NotNull String procedureName,
        String specificName,
        String remarks,
        @NotNull
        DBSProcedureType procedureType,
        GenericFunctionResultType functionResultType
    ) {
        return new SQLServerGenericProcedure(container, procedureName, specificName, remarks, procedureType, functionResultType);
    }

    @Override
    public String getProcedureDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure sourceObject) throws DBException {
        String objectName = sourceObject.getName();
        GenericDataSource dataSource = sourceObject.getDataSource();
        if (getServerType() == ServerType.SYBASE) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read routine definition")) {
                if (dataSource instanceof SQLServerGenericDataSource sqlDataSource &&
                    sqlDataSource.hasMetaDataProcedureView()) {
                    try (JDBCPreparedStatement dbStat = session.prepareStatement(
                        "SELECT source, proc_defn " +
                            "FROM SYS.SYSPROCEDURE s\n" +
                            "LEFT JOIN " +
                            getDatabasePrefix(sourceObject.getCatalog()) + "dbo.sysobjects so " +
                            "ON so.id = s.object_id\n" +
                            "LEFT JOIN " +
                            getDatabasePrefix(sourceObject.getCatalog()) + "dbo.sysusers su " +
                            "ON s.creator = su.uid\n" +
                            "WHERE s.proc_name=? AND su.name=?")) {
                        dbStat.setString(1, objectName);
                        dbStat.setString(2, sourceObject.getSchema().getName());
                        try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                            if (dbResult.nextRow()) {
                                String source = dbResult.getString(1);
                                if (!CommonUtils.isEmpty(source)) {
                                    return source;
                                }
                                return dbResult.getString(2);
                            }
                            return "-- Routine '" + objectName + "' definition not found";
                        }
                    }
                }
                return extractSource(monitor,
                    dataSource,
                    sourceObject.getCatalog(),
                    sourceObject.getSchema().getName(),
                    objectName);
            } catch (SQLException e) {
                throw new DBDatabaseException(e, dataSource);
            }
        }
        return extractSource(monitor, dataSource, sourceObject.getCatalog(), sourceObject.getSchema().getName(), objectName);
    }

    @Override
    public boolean supportsTriggers(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableTriggersLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @Nullable GenericTableBase table) throws SQLException {
        GenericCatalog catalog = container.getCatalog();
        String schema = SQLServerUtils.getSystemSchemaFQN(container.getDataSource(), catalog == null ? null : catalog.getName(), getSystemSchema());
        StringBuilder query = new StringBuilder("SELECT triggers.name as TRIGGER_NAME, triggers.*, tables.name as OWNER FROM " + schema + ".sysobjects triggers");
        // The triggers of the table, or of all the tables of the schema (its Table triggers folder): the cache gives each one
        // to the container's table of that name, so triggers of another schema's table of the same name do not belong here
        GenericSchema tableSchema = table == null ? container.getSchema() : table.getSchema();
        long schemaId = tableSchema instanceof SQLServerGenericSchema ? ((SQLServerGenericSchema) tableSchema).getSchemaId() : 0;
        query.append(",").append(schema).append(".sysobjects tables").append("\nWHERE triggers.type = 'TR' AND triggers.deltrig = tables.id\n");
        if (tableSchema != null) {
            if (schemaId == 0) {
                // The owner by name in the trigger's database (USER_NAME() would read the session's)
                query.append("AND tables.uid IN (SELECT u.uid FROM ").append(schema).append(".sysusers u WHERE u.name = ?)");
            } else {
                query.append("AND tables.uid = ?");
            }
        }
        if (table != null) {
            query.append(" AND tables.name = ?");
        }
        JDBCPreparedStatement dbStat = session.prepareStatement(query.toString());
        int index = 1;
        if (tableSchema != null) {
            if (schemaId == 0) {
                dbStat.setString(index++, tableSchema.getName());
            } else {
                dbStat.setLong(index++, schemaId);
            }
        }
        if (table != null) {
            dbStat.setString(index, table.getName());
        }
        return dbStat;
    }

    @NotNull
    @Override
    public GenericTrigger createTableTriggerImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer genericStructContainer, @NotNull GenericTableBase genericTableBase, String name, @NotNull JDBCResultSet resultSet) throws DBException {
        if (CommonUtils.isEmpty(name)) {
            name = JDBCUtils.safeGetString(resultSet, 1);
        }
        if (name == null) {
            return null;
        }
        name = name.trim();
        return  new SQLServerGenericTrigger(genericTableBase, name, null);
    }

    @Override
    public List<GenericTrigger> loadTriggers(@NotNull DBRProgressMonitor monitor, @NotNull GenericStructContainer container, @Nullable GenericTableBase table) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Read triggers")) {

            try (JDBCPreparedStatement dbStat = (JDBCPreparedStatement) prepareTableTriggersLoadStatement(session, container, table)) {
                List<GenericTrigger> result = new ArrayList<>();

                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String name = JDBCUtils.safeGetString(dbResult, 1);
                        if (name == null) {
                            continue;
                        }
                        name = name.trim();
                        SQLServerGenericTrigger trigger = new SQLServerGenericTrigger(table, name, null);
                        result.add(trigger);
                    }
                }
                return result;
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, container.getDataSource());
        }
    }

    @Override
    public String getTriggerDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTrigger trigger) throws DBException {
        GenericTableBase table = ((GenericTableTrigger) trigger).getTable();
        assert table != null;
        return extractSource(monitor, table.getDataSource(), table.getCatalog(), table.getSchema().getName(), trigger.getName());
    }

    @Override
    public boolean isColumnNotNullByDefault() {
        return true;
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return new QueryTransformerTop();
        }
        return null;
    }

    private String extractSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericDataSource dataSource,
        @Nullable GenericCatalog catalog,
        @NotNull String schema,
        @NotNull String name
    ) throws DBException {
        String systemSchema = SQLServerUtils.getSystemSchemaFQN(dataSource, catalog != null ? catalog.getName() : null, getSystemSchema());
        try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Read source code")) {
            String mdQuery;
            if (getServerType() == ServerType.SQL_SERVER
                && dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR, 0)) {
                // The module's text as the dedicated driver reads it (sys.sql_modules), found by schema and name: the objects of
                // this model have no object id. The syscomments query finds the schema as a user (sysusers), and a schema is not one
                mdQuery = "SELECT m.definition\n" +
                    "FROM " + systemSchema + ".sql_modules m\n" +
                    "JOIN " + systemSchema + ".objects o ON o.object_id = m.object_id\n" +
                    "JOIN " + systemSchema + ".schemas s ON s.schema_id = o.schema_id\n" +
                    "WHERE s.name=? AND o.name=?";
            } else {
                if (isSapIQ(dataSource)) {
                    mdQuery = "SELECT s.source\n" +
                        "FROM " + systemSchema + ".sysobjects AS so\n" +
                        "JOIN sys.sysuser AS u ON u.user_id = so.uid\n" +
                        "JOIN sys.syssource AS s ON s.object_id = so.id\n" +
                        "WHERE user_name(so.uid)=? AND so.name=?";
                } else {
                    // The owner by name in the object's database (USER_NAME() would read the session's)
                    mdQuery = "SELECT sc.text\n" +
                        "FROM " + systemSchema + ".sysobjects so, " + systemSchema + ".syscomments sc, " + systemSchema + ".sysusers su\n" +
                        "WHERE su.name=? AND so.name=? AND su.uid = so.uid AND sc.id = so.id\n" +
                        "ORDER BY sc.colid";
                }
            }
            try (JDBCPreparedStatement dbStat = session.prepareStatement(mdQuery)) {
                // Every query takes the schema, then the name
                dbStat.setString(1, schema);
                dbStat.setString(2, name);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    return SQLServerUtils.readDefinitionRows(dbResult);
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    private boolean hasSybaseSystemView(JDBCSession session, String systemSchema, String viewName) throws SQLException {
        Boolean check;
        synchronized (sysViewsCache) {
            check = sysViewsCache.get(viewName);
        }
        if (check == null) {
            check = JDBCUtils.queryString(session, "SELECT name from " + systemSchema + ".sysobjects where name=?", viewName) != null;
            synchronized (sysViewsCache) {
                sysViewsCache.put(viewName, check);
            }
        }
        return check;
    }

    public ServerType getServerType() {
        return sqlServer ? ServerType.SQL_SERVER : ServerType.SYBASE;
    }

    @NotNull
    @Override
    public SQLServerGenericIndex createIndexImpl(@NotNull GenericTableBase table, boolean nonUnique, String qualifier, long cardinality, String indexName, DBSIndexType indexType, boolean persisted) {
        return new SQLServerGenericIndex(table, nonUnique, qualifier, cardinality, indexName, indexType, persisted);
    }

    @Override
    public String getAutoIncrementClause(GenericTableColumn column) {
        return "IDENTITY(1,1)";
    }

    @Override
    public boolean useCatalogInObjectNames() {
        return false;
    }

    @Override
    public boolean isSchemasOptional() {
        return true;
    }

    @Nullable
    @Override
    public List<GenericSchema> loadSchemas(
        @NotNull JDBCSession session,
        @NotNull GenericDataSource dataSource,
        @Nullable GenericCatalog catalog
    ) throws DBException {
        boolean showAllSchemas = SQLServerUtils.isShowAllSchemas(dataSource);
        final DBSObjectFilter schemaFilters = dataSource.getContainer().getObjectFilter(GenericSchema.class, catalog, false);

        String sysSchema = SQLServerUtils.getSystemSchemaFQN(
            dataSource,
            catalog == null ? null : catalog.getName(),
            getSystemSchema());
        String sql;
        if (showAllSchemas) {
            if (getServerType() == ServerType.SQL_SERVER && dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR ,0)) {
                sql = "SELECT * FROM " + sysSchema + ".schemas";
            } else {
                sql = "SELECT * FROM " + sysSchema + ".sysusers";
            }
        } else {
            if (getServerType() == ServerType.SQL_SERVER) {
                sql = "SELECT DISTINCT s.*\n" +
                    "FROM " + sysSchema + ".schemas s, " + sysSchema + ".sysobjects o\n" +
                    "WHERE s.schema_id=o.uid\n" +
                    "ORDER BY 1";
            } else {
                sql = "SELECT DISTINCT u.name,u.uid\n" +
                    "FROM " + sysSchema + ".sysusers u, " + sysSchema + ".sysobjects o\n" +
                    "WHERE u.uid=o.uid\n" +
                    "ORDER BY 1";
            }
        }

        boolean schemaReadFailed = false;
        List<GenericSchema> result = new ArrayList<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {

            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    String name = JDBCUtils.safeGetString(dbResult, "name");
                    if (name == null) {
                        continue;
                    }
                    name = name.trim();
                    if (schemaFilters != null && !schemaFilters.matches(name)) {
                        // Doesn't match filter
                        continue;
                    }

                    long schemaId;
                    if (isSqlServer()) {
                        schemaId = JDBCUtils.safeGetLong(dbResult, "schema_id");
                    } else {
                        schemaId = JDBCUtils.safeGetLong(dbResult, "uid");
                    }
                    SQLServerGenericSchema schema = new SQLServerGenericSchema(
                        dataSource, catalog, name, schemaId);
                    result.add(schema);
                }
            }
        } catch (SQLException e) {
            if (dataSource.discoverErrorType(e) == DBPErrorAssistant.ErrorType.CONNECTION_LOST) {
                throw new DBDatabaseException(e, dataSource);
            } else {
                log.warn("Schema read failed: empty list returned. Try generic method.", e);
                schemaReadFailed = true;
            }
        }
        if (result.isEmpty()) {
            if (!schemaReadFailed && !showAllSchemas) {
                // Perhaps all schemas were filtered out
                result.add(new GenericSchema(dataSource, catalog, SQLServerConstants.DEFAULT_SCHEMA_NAME));
            } else {
                // Maybe something went wrong. LEt's try to use native function
                return super.loadSchemas(session, dataSource, catalog);
            }
        }
        return result;
    }

    @Override
    public boolean supportsSequences(@NotNull GenericDataSource dataSource) {
        return getServerType() == ServerType.SQL_SERVER;
    }

    /**
     * The sequences of the schema with their type (its name, its schema for a user type: the sequence's CREATE SEQUENCE
     * names it, {@link SQLServerGenericSequence}). The schema is matched by name in the sequence's own database:
     * SCHEMA_NAME() reads the session's current database, so a connection whose default database is another one found
     * no sequences (or those of a schema with the same id).
     */
    @Override
    public JDBCStatement prepareSequencesLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container
    ) throws SQLException {
        String systemSchema = SQLServerUtils.getSystemSchemaFQN(
            container.getDataSource(),
            container.getCatalog() == null ? null : container.getCatalog().getName(),
            getSystemSchema());
        JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT q.*, t.name AS type_name, CASE WHEN t.is_user_defined = 1 THEN ts.name END AS type_schema_name\n" +
                "FROM " + systemSchema + ".sequences q\n" +
                "JOIN " + systemSchema + ".schemas s ON s.schema_id = q.schema_id\n" +
                "LEFT JOIN " + systemSchema + ".types t ON t.user_type_id = q.user_type_id\n" +
                "LEFT JOIN " + systemSchema + ".schemas ts ON ts.schema_id = t.schema_id\n" +
                "WHERE s.name=?");
        dbStat.setString(1, container.getSchema().getName());
        return dbStat;
    }

    @Override
    public GenericSequence createSequenceImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @NotNull JDBCResultSet dbResult) {
        String name = JDBCUtils.safeGetString(dbResult, "name");
        if (CommonUtils.isEmpty(name)) {
            return null;
        }
        name = name.trim();
        return new SQLServerGenericSequence(
            container,
            name,
            CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "current_value")),
            CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "minimum_value")),
            CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "maximum_value")),
            CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "increment")),
            CommonUtils.toLong(JDBCUtils.safeGetObject(dbResult, "start_value")),
            JDBCUtils.safeGetBoolean(dbResult, "is_cycling"),
            JDBCUtils.safeGetBoolean(dbResult, "is_cached"),
            JDBCUtils.safeGetInteger(dbResult, "cache_size"),
            JDBCUtils.safeGetString(dbResult, "type_name"),
            JDBCUtils.safeGetString(dbResult, "type_schema_name"),
            JDBCUtils.safeGetInt(dbResult, "precision")
        );
    }

    @Override
    public boolean supportsSynonyms(@NotNull GenericDataSource dataSource) {
        return isSqlServer();
    }

    /**
     * The synonyms of the schema. The schema is matched by name in the synonym's own database: SCHEMA_NAME() reads the
     * session's current database, so a connection whose default database is another one found no synonyms (or those of a
     * schema with the same id), as the sequences did ({@link #prepareSequencesLoadStatement}).
     */
    @Override
    public JDBCStatement prepareSynonymsLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container
    ) throws SQLException {
        GenericCatalog catalog = container.getCatalog();
        String systemSchema = SQLServerUtils.getSystemSchemaFQN(container.getDataSource(), catalog == null ? null : catalog.getName(), getSystemSchema());
        JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT y.* FROM " + systemSchema + ".synonyms y\n" +
                "JOIN " + systemSchema + ".schemas s ON s.schema_id = y.schema_id\n" +
                "WHERE s.name=?");
        dbStat.setString(1, container.getSchema().getName());
        return dbStat;
    }

    @Override
    public GenericSynonym createSynonymImpl(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container,
        @NotNull JDBCResultSet dbResult
    ) {
        String name = JDBCUtils.safeGetString(dbResult, "name");
        if (CommonUtils.isEmpty(name)) {
            return null;
        }
        name = name.trim();
        return new SQLServerGenericSynonym(
            container,
            name,
            null,
            JDBCUtils.safeGetString(dbResult, "base_object_name"));
    }

    @NotNull
    @Override
    public GenericTableBase createTableOrViewImpl(
        @NotNull GenericStructContainer container,
        @Nullable String tableName,
        @Nullable String tableType,
        JDBCResultSet dbResult
    ) {
        if (tableType != null && isView(tableType)) {
            return new SQLServerGenericView(container, tableName, tableType, dbResult);
        } else {
            return new SQLServerGenericTable(container, tableName, tableType, dbResult);
        }
    }

    @Override
    public GenericTableColumn createTableColumnImpl(
        @NotNull DBRProgressMonitor monitor,
        @Nullable JDBCResultSet dbResult,
        @NotNull GenericTableBase table,
        String columnName,
        String typeName,
        int valueType,
        int sourceType,
        int ordinalPos,
        long columnSize,
        long charLength,
        Integer scale,
        Integer precision,
        int radix,
        boolean notNull,
        String remarks,
        String defaultValue,
        boolean autoIncrement,
        boolean autoGenerated
    ) throws DBException {
        SQLServerGenericTableColumn column = new SQLServerGenericTableColumn(table,
            columnName,
            typeName, valueType, sourceType, ordinalPos,
            columnSize,
            charLength, scale, precision, radix, notNull,
            remarks, defaultValue, autoIncrement, autoGenerated
        );
        if (dbResult != null) {
            column.setUserTypeSchema(readUserTypeSchema(dbResult.getSession(), table, columnName, typeName));
        }
        return column;
    }

    /**
     * The schema of a table column's user-defined type, or null for a system type. JDBC column metadata (sp_columns) names a
     * user type without its schema, and SQL Server finds an unqualified type name in the default schema (dbo) only: the
     * table DDL would fail (2715) or use dbo's type of the same name. Only columns whose type is not a system type are
     * looked up, so tables without user types read nothing more.
     */
    @Nullable
    private String readUserTypeSchema(
        @NotNull JDBCSession session,
        @NotNull GenericTableBase table,
        @Nullable String columnName,
        @Nullable String typeName
    ) throws DBException {
        GenericDataSource dataSource = table.getDataSource();
        if (getServerType() != ServerType.SQL_SERVER
            || !dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR, 0)
            || !(dataSource instanceof SQLServerGenericDataSource sqlServerDataSource)
            || table.isView() || table.getSchema() == null || CommonUtils.isEmpty(columnName) || CommonUtils.isEmpty(typeName)) {
            return null;
        }
        try {
            if (sqlServerDataSource.isSystemTypeName(session, typeName)) {
                return null;
            }
            String systemSchema = SQLServerUtils.getSystemSchemaFQN(dataSource, table.getCatalog() != null ? table.getCatalog().getName() : null, getSystemSchema());
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT ts.name\n" +
                    "FROM " + systemSchema + ".columns c\n" +
                    "JOIN " + systemSchema + ".objects o ON o.object_id = c.object_id\n" +
                    "JOIN " + systemSchema + ".schemas s ON s.schema_id = o.schema_id\n" +
                    "JOIN " + systemSchema + ".types t ON t.user_type_id = c.user_type_id\n" +
                    "JOIN " + systemSchema + ".schemas ts ON ts.schema_id = t.schema_id\n" +
                    "WHERE s.name=? AND o.name=? AND c.name=? AND t.is_user_defined = 1")) {
                dbStat.setString(1, table.getSchema().getName());
                dbStat.setString(2, table.getName());
                dbStat.setString(3, columnName);
                try (JDBCResultSet typeResult = dbStat.executeQuery()) {
                    return typeResult.next() ? typeResult.getString(1) : null;
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    /**
     * The collations of a table's columns that differ from its database's default, by column name. JDBC column metadata
     * has no collation. A column written without COLLATE gets the database's default, so only the others are written.
     * Columns of user-defined types are left out: their collation comes from the type, and COLLATE on them fails (452).
     * Read in one query per table (SQL Server 2005 and later), when its DDL is written.
     */
    @NotNull
    Map<String, String> readColumnCollations(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase table) throws DBException {
        GenericDataSource dataSource = table.getDataSource();
        Map<String, String> collations = new HashMap<>();
        if (getServerType() != ServerType.SQL_SERVER
            || !dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR, 0)
            || table.isView() || !table.isPersisted() || table.getSchema() == null) {
            return collations;
        }
        GenericCatalog catalog = table.getCatalog();
        String systemSchema = SQLServerUtils.getSystemSchemaFQN(dataSource, catalog != null ? catalog.getName() : null, getSystemSchema());
        try (JDBCSession session = DBUtils.openMetaSession(monitor, table, "Read column collations")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT c.name, c.collation_name\n" +
                    "FROM " + systemSchema + ".columns c\n" +
                    "JOIN " + systemSchema + ".objects o ON o.object_id = c.object_id\n" +
                    "JOIN " + systemSchema + ".schemas s ON s.schema_id = o.schema_id\n" +
                    "JOIN " + systemSchema + ".types t ON t.user_type_id = c.user_type_id\n" +
                    "WHERE s.name=? AND o.name=? AND t.is_user_defined = 0\n" +
                    // The default as a plain value: compared with the column's own collation, no collation conflict
                    "AND c.collation_name <> CAST(DATABASEPROPERTYEX(" + (catalog != null ? "?" : "DB_NAME()") + ", 'Collation') AS sysname)")) {
                dbStat.setString(1, table.getSchema().getName());
                dbStat.setString(2, table.getName());
                if (catalog != null) {
                    dbStat.setString(3, catalog.getName());
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        collations.put(dbResult.getString(1), dbResult.getString(2));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
        return collations;
    }

    @Override
    public boolean isSystemTable(@NotNull GenericTableBase table) {
        return table.getSchema() != null && getSystemSchema().equals(table.getSchema().getName()) && table.getName().startsWith("sys");
    }

    @NotNull
    private String getSystemSchema() {
        return sqlServer ? SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA : SQLServerConstants.SYBASE_SYSTEM_SCHEMA;
    }
}
