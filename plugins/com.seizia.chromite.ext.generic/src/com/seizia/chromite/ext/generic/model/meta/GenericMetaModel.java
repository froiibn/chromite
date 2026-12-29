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
package com.seizia.chromite.ext.generic.model.meta;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.DBCFeatureNotSupportedException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSourceInfo;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCBasicDataTypeCache;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.navigator.DBNBrowseSettings;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyDeferability;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;
import java.util.*;

/**
 * Generic meta model
 *
 * 설계: 루틴 목록은 함수({@code getFunctions})를 먼저, 프로시저({@code getProcedures})를 나중에 읽는다. 두 목록에 같은 루틴을 내는
 * 드라이버는 프로시저 쪽에서 특정 이름({@code SPECIFIC_NAME})으로 알아본다({@code funcMap}, "Broken driver"). 함수 목록 안에서는 드라이버가
 * 준 특정 이름이 이미 목록에 있는 함수만 건너뛴다. 같은 이름의 다른 함수는 겹쳐 쓴 함수다. 특정 이름을 주지 않는 드라이버는 같은 이름의
 * 함수를 가를 수 없어 전처럼 이름으로 건너뛴다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 함수 목록이 같은 이름의 함수를 특정 이름이 달라도 중복으로 건너뛰어, 일반 PostgreSQL 항목에서 겹쳐 쓴 함수가 하나만
 *   보였다 (결함 624, docs/chromite/model-fixes.md "일반 모델의 겹쳐 쓴 함수")
 * - 2026-12-21 Chromite: DROP이 쓰는 루틴 서명을 메타 모델이 정함({@link #getProcedureSignature}). 기본은 전처럼 읽은 매개변수로 쓰고,
 *   PostgreSQL은 서버에서 OID로 읽는다 (결함 628, docs/chromite/model-fixes.md "일반 PostgreSQL 모델의 루틴 지우기")
 * - 2026-12-21 Chromite: 루틴의 입력 인수 형식을 컨테이너 단위로 알려 줌({@link #getProcedureArgumentTypes}). Schema Compare가 같은 이름의
 *   루틴을 이름만으로 짝지어 다른 오버로드와 비교했다 (결함 634, docs/chromite/model-fixes.md "일반 모델 루틴의 Schema Compare 짝짓기")
 * - 2026-12-21 Chromite: 뷰의 정의를 바꿀 때 지우고 다시 만드는지 메타 모델이 알림({@link #isViewRecreatedOnChange}, 기본은 아니다).
 *   일반 PostgreSQL 연결에서 구체화된 뷰의 Modify가 "already exists"로 실패했다 (결함 643, docs/chromite/model-fixes.md
 *   "일반 모델 구체화된 뷰의 Modify")
 * - 2026-12-21 Chromite: DROP이 루틴을 가리키는 글 전체를 메타 모델이 정함({@link #getProcedureDropTarget}). 특정 이름으로 가리키는 서버
 *   ({@link #getSpecificProcedureDropTarget})와 겹쳐 쓰지 않는 종류({@link #getNamedProcedureDropTarget})를 위해서다. 카탈로그가 둔 인수
 *   목록으로 가리키는 서버의 공통 부분({@link #getCatalogProcedureSignature})도 둠. 특정 이름이 루틴 이름과 같은 겹쳐 쓰지 않은 루틴은
 *   이름으로 가리킨다(드라이버가 특정 이름을 주지 않았으면 서버의 특정 이름이 다를 수 있다). Db2·HSQLDB·Teradata·Informix·GBase 8s·Netezza의
 *   DROP이 겹쳐 쓴 루틴을 이름만으로 가리켰다 (결함 657, docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 지우기")
 * - 2026-12-21 Chromite: 루틴을 가르는 특정 이름({@link #getOwnSpecificName})과 카탈로그 행({@link #getCatalogProcedureRow})을 DROP
 *   밖에서도 쓰게 나눔. Db2 for i·HSQLDB·Teradata·Informix·GBase 8s의 루틴 원본이 이름으로 읽혀 겹쳐 쓴 루틴이 같은 정의를 보였다
 *   (결함 661, docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 * - 2026-12-21 Chromite: 카탈로그 행 고르기({@link #getCatalogProcedureRow})의 설명을 Netezza·일반 PostgreSQL 루틴 원본이 쓰는 값(서명,
 *   정의)에 맞춤 (결함 664, docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 * - 2026-12-21 Chromite: DROP이 쓰는 루틴 종류를 한 곳({@link #getProcedureDropKind})에서 정하고, 목록이 종류를 모르는 루틴(UNKNOWN)은
 *   오류로 멈춤. 전에는 {@code DROP UNKNOWN …}을 썼다 (결함 671, docs/chromite/model-fixes.md "일반 모델 루틴 지우기의 종류")
 * - 2026-12-21 Chromite: 루틴 종류 주석과 {@link #getProcedureDropKind} 설명을 고침. 카탈로그로 종류를 정하는 모델을 SQL Server·Netezza로만
 *   들었는데, Informix도 DROP의 종류를 카탈로그에서 정한다. 모델 이름 대신 두 길(자기 목록, DROP)로 씀 (결함 677,
 *   docs/chromite/model-fixes.md "일반 모델 루틴 지우기의 종류")
 * - 2026-12-26 Chromite: {@link #isKeyIndex} 추가: DB가 키로 만든 인덱스를 Schema Compare가 그 키로 읽음 (결함 731,
 *   docs/chromite/schema-compare.md "ALTER TABLE이 없는 대상의 키")
 * - 2026-12-28 Chromite: 키의 열은 드라이버가 준 이름 그대로 먼저 찾음. 언제나 따옴표를 벗겨, 이름이 따옴표째 {@code "v"}인 열 대신 열
 *   {@code v}가 키가 되거나 그 열이 빠졌다 (작업 964, docs/chromite/generic-keys.md)
 * - 2026-12-29 Chromite: {@link #getConstraintIndexNames} 추가: 제약이 만든 인덱스를 Schema Compare가 인덱스로 보지 않게 함 (작업 1097,
 *   docs/chromite/schema-compare.md "H2가 제약 조건으로 만든 인덱스")
 * - 2026-12-29 테이블이 바뀐 것을 알아볼 값({@link #prepareTableSignStatement}) (작업 1112, docs/chromite/swing-explorer-object-actions.md "바꿀 테이블을 서버에 묻기")
 * - 2026-12-29 Chromite: 드라이버가 NULL을 받는지 모른다고 답한 열을 표시함 (작업 1191, docs/chromite/swing-data-transfer.md
 *   "기본값이 있는 열의 NULL")
 */
public class GenericMetaModel {

    private static final Log log = Log.getLog(GenericMetaModel.class);

    // Tables types which are not actually a table
    // This is needed for some strange JDBC drivers which returns not a table objects
    // in DatabaseMetaData.getTables method (PostgreSQL especially)
    private static final Set<String> INVALID_TABLE_TYPES = new HashSet<>();

    static {
        // [JDBC: PostgreSQL]
        INVALID_TABLE_TYPES.add("INDEX");
        INVALID_TABLE_TYPES.add("SEQUENCE");
        INVALID_TABLE_TYPES.add("TYPE");
        INVALID_TABLE_TYPES.add("SYSTEM INDEX");
        INVALID_TABLE_TYPES.add("SYSTEM SEQUENCE");
        // [JDBC: SQLite]
        INVALID_TABLE_TYPES.add("TRIGGER");
    }


    GenericMetaModelDescriptor descriptor;

    public GenericMetaModel()
    {
    }

    public GenericMetaObject getMetaObject(String id) {
        return descriptor == null ? null : descriptor.getObject(id);
    }

    //////////////////////////////////////////////////////
    // Datasource

    @NotNull
    public GenericDataSource createDataSourceImpl(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container
    ) throws DBException {
        return new GenericDataSource(monitor, container, this, new GenericSQLDialect());
    }

    //////////////////////////////////////////////////////
    // Misc

    public JDBCBasicDataTypeCache<GenericStructContainer, ? extends JDBCDataType> createDataTypeCache(
        @NotNull GenericStructContainer container
    ) {
        return new GenericDataTypeCache(container);
    }

    @Nullable
    public DBCQueryPlanner getQueryPlanner(@NotNull GenericDataSource dataSource) {
        return null;
    }

    @Nullable
    public DBPErrorAssistant.ErrorPosition getErrorPosition(@NotNull Throwable error) {
        return null;
    }

    public boolean supportsUpsertStatement() {
        return false;
    }

    /**
     * Returns SQL clause for table column auto-increment.
     * Null if auto-increment is not supported.
     */
    public String getAutoIncrementClause(GenericTableColumn column) {
        return null;
    }

    public boolean useCatalogInObjectNames() {
        return true;
    }

    //////////////////////////////////////////////////////
    // Schema load

    // True if schemas can be omitted.
    // App will suppress any error during schema read then
    public boolean isSchemasOptional() {
        return true;
    }

    public boolean isSystemSchema(GenericSchema schema) {
        return false;
    }

    @Nullable
    public List<GenericSchema> loadSchemas(
        @NotNull JDBCSession session,
        @NotNull GenericDataSource dataSource,
        @Nullable GenericCatalog catalog
    ) throws DBException {
        if (dataSource.isOmitSchema()) {
            return null;
        }

        try {
            final GenericMetaObject schemaObject = getMetaObject(GenericConstants.OBJECT_SCHEMA);
            final DBSObjectFilter schemaFilters = dataSource.getContainer().getObjectFilter(GenericSchema.class, catalog, false);

            final List<GenericSchema> tmpSchemas = new ArrayList<>();
            JDBCResultSet dbResult = null;
            boolean catalogSchemas = false, schemasFiltered = false;
            if (catalog != null) {
                try {
                    dbResult = session.getMetaData().getSchemas(
                        catalog.getName(),
                        schemaFilters != null && schemaFilters.hasSingleMask() ?
                            schemaFilters.getSingleMask() :
                            dataSource.getAllObjectsPattern());
                    catalogSchemas = true;
                } catch (Throwable e) {
                    if (isSchemasOptional()) {
                        // This method not supported (may be old driver version)
                        // Use general schema reading method
                        log.debug("Error reading schemas in catalog '" + catalog.getName() + "' - " + e.getClass().getSimpleName() + " - " + e.getMessage());
                    } else {
                        throw e;
                    }
                }
            } else if (dataSource.isSchemaFiltersEnabled()) {
                // In some drivers (e.g. jt400) reading schemas with empty catalog leads to
                // incorrect results.
                try {
                    dbResult = session.getMetaData().getSchemas(
                        null,
                        schemaFilters != null && schemaFilters.hasSingleMask() ?
                            schemaFilters.getSingleMask() :
                            dataSource.getAllObjectsPattern());
                } catch (Throwable e) {
                    if (isSchemasOptional()) {
                        log.debug("Error reading global schemas " + " - " + e.getMessage());
                    } else {
                        throw e;
                    }
                }
            }
            if (dbResult == null) {

                String oldCatalog = null;
                if (supportsCatalogChange() && catalog != null) {
                    // Try to set catalog explicitly. May be needed for old drivers (Netezza)
                    try {
                        oldCatalog = session.getCatalog();
                    } catch (Throwable ignored) {
                    }
                    if (oldCatalog != null && !CommonUtils.equalObjects(oldCatalog, catalog.getName())) {
                        try {
                            session.setCatalog(catalog.getName());
                        } catch (Throwable e) {
                            oldCatalog = null;
                        }
                    } else {
                        oldCatalog = null;
                    }
                }

                try {
                    dbResult = session.getMetaData().getSchemas();
                } finally {
                    if (oldCatalog != null) {
                        try {
                            session.setCatalog(oldCatalog);
                        } catch (Throwable e) {
                            log.debug("Error while setting active catalog name back to '" + oldCatalog + "'", e);
                        }
                    }
                }
            }

            try {
                while (dbResult.next()) {
                    if (session.getProgressMonitor().isCanceled()) {
                        break;
                    }
                    String schemaName = GenericUtils.safeGetString(schemaObject, dbResult, JDBCConstants.TABLE_SCHEM);
                    if (CommonUtils.isEmpty(schemaName)) {
                        // some drivers uses TABLE_OWNER column instead of TABLE_SCHEM
                        schemaName = GenericUtils.safeGetString(schemaObject, dbResult, JDBCConstants.TABLE_OWNER);
                    }
                    boolean nullSchema = false;
                    if (CommonUtils.isEmpty(schemaName)) {
                        if (supportsNullSchemas()) {
                            schemaName = GenericConstants.DEFAULT_NULL_SCHEMA_NAME;
                            nullSchema = true;
                        } else {
                            continue;
                        }
                    }
                    if (schemaFilters != null && !schemaFilters.matches(schemaName)) {
                        // Doesn't match filter
                        schemasFiltered = true;
                        continue;
                    }
                    String catalogName = GenericUtils.safeGetString(schemaObject, dbResult, JDBCConstants.TABLE_CATALOG);

                    if (!CommonUtils.isEmpty(catalogName)) {
                        if (catalog == null) {
                            if (!dataSource.isOmitCatalog()) {
                                // Invalid schema's catalog or schema without catalog (then do not use schemas as structure)
                                log.debug("Catalog name (" + catalogName + ") found for schema '" + schemaName + "' while schema doesn't have parent catalog");
                            }
                        } else if (!catalog.getName().equals(catalogName)) {
                            if (!catalogSchemas) {
                                // Just skip it - we have list of all existing schemas and this one belongs to another catalog
                                continue;
                            }
                            log.debug("Catalog name '" + catalogName + "' differs from schema's catalog '" + catalog.getName() + "'");
                        }
                    }

                    //session.getProgressMonitor().subTask("Schema " + schemaName);

                    GenericSchema schema = createSchemaImpl(dataSource, catalog, schemaName);
                    if (nullSchema) {
                        schema.setVirtual(true);
                    }
                    tmpSchemas.add(schema);
                }
            } finally {
                dbResult.close();
            }
            if (tmpSchemas.isEmpty() && catalogSchemas && !schemasFiltered && dataSource.getCatalogs().size() == 1) {
                // There is just one catalog and empty schema list. Try to read global schemas
                return loadSchemas(session, dataSource, null);
            }
            if (dataSource.isOmitSingleSchema() && catalog == null && tmpSchemas.size() == 1 && (schemaFilters == null || schemaFilters.isNotApplicable())) {
                // Only one schema and no catalogs
                // Most likely it is a fake one, let's skip it
                // Anyway using "%" instead is ok
                tmpSchemas.clear();
            }
            return tmpSchemas;
        } catch (UnsupportedOperationException | SQLFeatureNotSupportedException e) {
            // Schemas are not supported
            log.debug("Can't read schema list: " + e.getMessage());
            return null;
        } catch (Throwable ex) {
            if (isSchemasOptional()) {
                // Schemas are not supported - just ignore this error
                log.warn("Can't read schema list", ex);
                return null;
            } else {
                log.error("Can't read schema list", ex);
                throw new DBDatabaseException(ex, dataSource);
            }
        }
    }

    protected boolean supportsCatalogChange() {
        return false;
    }

    // Schema with NULL name is a valid schema [Phoenix]
    public boolean supportsNullSchemas() {
        return false;
    }

    public GenericSchema createSchemaImpl(@NotNull GenericDataSource dataSource, @Nullable GenericCatalog catalog, @NotNull String schemaName) throws DBException {
        return new GenericSchema(dataSource, catalog, schemaName);
    }

    //////////////////////////////////////////////////////
    // Procedure load

    public void loadProcedures(@NotNull DBRProgressMonitor monitor, @NotNull GenericObjectContainer container)
        throws DBException
    {
        Map<String, GenericPackage> packageMap = null;

        Map<String, GenericProcedure> funcMap = new LinkedHashMap<>();

        GenericDataSource dataSource = container.getDataSource();
        GenericMetaObject procObject = dataSource.getMetaObject(GenericConstants.OBJECT_PROCEDURE);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load procedures")) {
            boolean supportsFunctions = false;
            if (hasFunctionSupport()) {
                try {
                    // Try to read functions (note: this function appeared only in Java 1.6 so it maybe not implemented by many drivers)
                    // Read procedures
                    try (JDBCResultSet dbResult = session.getMetaData().getFunctions(
                        container.getCatalog() == null ? null : container.getCatalog().getName(),
                        container.getSchema() == null || DBUtils.isVirtualObject(container.getSchema()) ? null : JDBCUtils.escapeWildCards(session, container.getSchema().getName()),
                        dataSource.getAllObjectsPattern())
                    ) {
                        supportsFunctions = true;
                        while (dbResult.next()) {
                            if (monitor.isCanceled()) {
                                break;
                            }
                            String functionName = GenericUtils.safeGetStringTrimmed(procObject, dbResult, JDBCConstants.FUNCTION_NAME);
                            if (functionName == null) {
                                //functionName = GenericUtils.safeGetStringTrimmed(procObject, dbResult, JDBCConstants.PROCEDURE_NAME);
                                // Apparently some drivers return the same results for getProcedures and getFunctions -
                                // so let's skip yet another procedure list
                                continue;
                            }
                            String specificName = GenericUtils.safeGetStringTrimmed(procObject, dbResult, JDBCConstants.SPECIFIC_NAME);
                            boolean driverSpecificName = specificName != null;
                            if (specificName == null && functionName.indexOf(';') != -1) {
                                // [JDBC: SQL Server native driver]
                                specificName = functionName;
                                functionName = functionName.substring(0, functionName.lastIndexOf(';'));
                            }
                            if (isFunctionListed(container, functionName, driverSpecificName ? specificName : null)) {
                                // Seems to be a duplicate
                                continue;
                            }
                            int funcTypeNum = GenericUtils.safeGetInt(procObject, dbResult, JDBCConstants.FUNCTION_TYPE);
                            String remarks = GenericUtils.safeGetString(procObject, dbResult, JDBCConstants.REMARKS);
                            GenericFunctionResultType functionResultType = switch (funcTypeNum) {
                                //case DatabaseMetaData.functionResultUnknown: functionResultType = GenericFunctionResultType.UNKNOWN; break;
                                case DatabaseMetaData.functionNoTable -> GenericFunctionResultType.NO_TABLE;
                                case DatabaseMetaData.functionReturnsTable -> GenericFunctionResultType.TABLE;
                                default -> GenericFunctionResultType.UNKNOWN;
                            };

                            final GenericProcedure procedure = createProcedureImpl(
                                container,
                                functionName,
                                specificName,
                                remarks,
                                DBSProcedureType.FUNCTION,
                                functionResultType);
                            container.addProcedure(procedure);

                            funcMap.put(specificName == null ? functionName : specificName, procedure);
                        }
                    }
                } catch (Throwable e) {
                    log.warn("Can't read generic functions", e);
                }
            }

            if (hasProcedureSupport()) {
                {
                    // Read procedures
                    try (JDBCResultSet dbResult = session.getMetaData().getProcedures(
                        container.getCatalog() == null ? null : container.getCatalog().getName(),
                        container.getSchema() == null || DBUtils.isVirtualObject(container.getSchema()) ? null : JDBCUtils.escapeWildCards(session, container.getSchema().getName()),
                        dataSource.getAllObjectsPattern())) {
                        while (dbResult.next()) {
                            if (monitor.isCanceled()) {
                                break;
                            }
                            String procedureCatalog = GenericUtils.safeGetStringTrimmed(procObject, dbResult, JDBCConstants.PROCEDURE_CAT);
                            String procedureName = GenericUtils.safeGetStringTrimmed(procObject, dbResult, JDBCConstants.PROCEDURE_NAME);
                            if (procedureName == null) {
                                // It may be a function?
                                continue;
                            }
                            String specificName = GenericUtils.safeGetStringTrimmed(procObject, dbResult, JDBCConstants.SPECIFIC_NAME);
                            int procTypeNum = GenericUtils.safeGetInt(procObject, dbResult, JDBCConstants.PROCEDURE_TYPE);
                            String remarks = GenericUtils.safeGetString(procObject, dbResult, JDBCConstants.REMARKS);
                            // Without a function list getProcedures lists the functions too, and a routine that returns a value
                            // is a function in SQL terms (ODBC SQL_PT_FUNCTION): a procedure that returns a value lands here as a
                            // function. Only the server's catalog tells them apart, so a model whose catalog keeps the kind reads it
                            // there: in its own routine list (loadProcedures) or for DROP only (getProcedureDropTarget). A type
                            // outside the JDBC values gives no kind (UNKNOWN), which the default DROP refuses (getProcedureDropKind).
                            DBSProcedureType procedureType = switch (procTypeNum) {
                                case DatabaseMetaData.procedureNoResult -> DBSProcedureType.PROCEDURE;
                                case DatabaseMetaData.procedureReturnsResult ->
                                    supportsFunctions ? DBSProcedureType.PROCEDURE : DBSProcedureType.FUNCTION;
                                case DatabaseMetaData.procedureResultUnknown -> DBSProcedureType.PROCEDURE;
                                default -> DBSProcedureType.UNKNOWN;
                            };
                            if (CommonUtils.isEmpty(specificName)) {
                                specificName = procedureName;
                            }
                            GenericProcedure function = funcMap.get(specificName);
                            if (function != null && !supportsEqualFunctionsAndProceduresNames()) {
                                // Broken driver
                                log.debug("Broken driver [" + session.getDataSource().getContainer().getDriver().getName() + "] - returns the same list for getProcedures and getFunctons");
                                break;
                            }
                            procedureName = GenericUtils.normalizeProcedureName(procedureName);

                            GenericPackage procedurePackage = null;
                            // FIXME: remove as a silly workaround
                            String packageName = getPackageName(dataSource, procedureCatalog, procedureName, specificName);
                            if (packageName != null) {
                                if (!CommonUtils.isEmpty(packageName)) {
                                    if (packageMap == null) {
                                        packageMap = new TreeMap<>();
                                    }
                                    procedurePackage = packageMap.get(packageName);
                                    if (procedurePackage == null) {
                                        procedurePackage = new GenericPackage(container, packageName, true);
                                        packageMap.put(packageName, procedurePackage);
                                        container.addPackage(procedurePackage);
                                    }
                                }
                            }

                            final GenericProcedure procedure = createProcedureImpl(
                                procedurePackage != null ? procedurePackage : container,
                                procedureName,
                                specificName,
                                remarks,
                                procedureType,
                                null);
                            if (procedurePackage != null) {
                                procedurePackage.addProcedure(procedure);
                            } else {
                                container.addProcedure(procedure);
                            }
                        }
                    }
                }
            }

        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    /**
     * Whether a function row of {@code getFunctions} is listed already. A function the driver gave a specific name is a
     * duplicate only if a routine of that specific name is listed: another one of the same name is an overload (PostgreSQL
     * names them {@code f_<oid>}). Without a specific name from the driver, functions of one name cannot be told apart (nor
     * their parameter rows, nor their navigator nodes), so the name decides.
     */
    private static boolean isFunctionListed(
        @NotNull GenericObjectContainer container,
        @NotNull String functionName,
        @Nullable String specificName
    ) {
        if (specificName == null) {
            return container.hasProcedure(functionName);
        }
        for (GenericProcedure procedure : CommonUtils.safeCollection(container.getProcedureCache())) {
            if (specificName.equals(procedure.getUniqueName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Many databases can not have procedures and functions with equal specific names - this is database restriction.
     * They can have procedures/functions with equal names and different parameters (overloaded).
     *
     * @return true if the database can have in one container procedure and function with equal names (considering parameters)
     */
    public boolean supportsEqualFunctionsAndProceduresNames() {
        return false;
    }

    @NotNull
    public GenericProcedure createProcedureImpl(
        @NotNull GenericStructContainer container,
        @NotNull String procedureName,
        String specificName,
        String remarks,
        @NotNull DBSProcedureType procedureType,
        GenericFunctionResultType functionResultType)
    {
        return new GenericProcedure(
            container,
            procedureName,
            specificName,
            remarks,
            procedureType,
            functionResultType);
    }

    public String getProcedureDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure sourceObject
    ) throws DBException {
        return "-- Source code not available";
    }

    public String getPackageName(
        @NotNull GenericDataSource dataSource,
        String catalogName,
        String procedureName,
        String specificName
    ) {

        // Caused problems in #6241. Probably we should remove it (for now getPackageName always returns null so it is disabled anyway)
        if (!CommonUtils.isEmpty(catalogName) && CommonUtils.isEmpty(dataSource.getCatalogs())) {
            // Check for packages. Oracle (and may be some other databases) uses catalog name as a storage for package name
            // In fact it is a legacy code from ancient times (before Oracle extension was added).

            // Catalog name specified while there are no catalogs in data source
            //return catalogName;
        }

        return null;
    }



    public boolean supportsOverloadedProcedureNames() {
        return false;
    }

    public boolean showProcedureParamNames() {
        return false;
    }

    /**
     * The routine with its input argument types, as a statement that names one routine of an overloaded name writes it (DROP
     * where {@link #supportsOverloadedProcedureNames}). By default from the parameters the model read.
     */
    @NotNull
    public String getProcedureSignature(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        return procedure.getProcedureSignature(monitor, showProcedureParamNames());
    }

    /**
     * The routine as DROP names it, after the DROP keyword. Where {@link #supportsOverloadedProcedureNames} the routine kind and
     * its signature ({@link #getProcedureSignature}): a bare name is refused while the name is overloaded and drops whichever
     * routine has the name when only one is left, so a signature that cannot be read is an error, never the bare name. A
     * server that names one routine by its specific name writes {@link #getSpecificProcedureDropTarget}; a kind of routine
     * the server does not overload keeps {@link #getNamedProcedureDropTarget}. The kind is {@link #getProcedureDropKind}.
     */
    @NotNull
    public String getProcedureDropTarget(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        if (!supportsOverloadedProcedureNames()) {
            return getNamedProcedureDropTarget(procedure);
        }
        return getProcedureDropKind(procedure) + " " + getProcedureSignature(monitor, procedure);
    }

    /**
     * The routine kind as DROP writes it ({@code PROCEDURE}, {@code FUNCTION}), from the routine list. A model whose list cannot
     * tell a procedure that returns a value from a function takes the kind from its catalog in its own
     * {@link #getProcedureDropTarget} and does not call this. A routine the routine list has no kind for
     * ({@link DBSProcedureType#UNKNOWN}: a getProcedures {@code PROCEDURE_TYPE} outside the JDBC values, a catalog kind a
     * model does not know) is an error: {@code DROP UNKNOWN} is no statement, and either keyword would be a guess that, on a
     * server where a procedure and a function may have one name, drops the other routine.
     */
    @NotNull
    protected static String getProcedureDropKind(@NotNull GenericProcedure procedure) throws DBException {
        DBSProcedureType procedureType = procedure.getProcedureType();
        if (procedureType == DBSProcedureType.UNKNOWN) {
            throw new DBException("Cannot tell whether routine '" + procedure.getFullyQualifiedName(DBPEvaluationContext.UI) +
                "' is a procedure or a function: the routine list gives it no kind");
        }
        return procedureType.name();
    }

    /**
     * The routine kind ({@link #getProcedureDropKind}) and its name ({@code FUNCTION s.f}): exact where the server has one
     * routine of a name of that kind.
     */
    @NotNull
    protected static String getNamedProcedureDropTarget(@NotNull GenericProcedure procedure) throws DBException {
        return getProcedureDropKind(procedure) + " " + procedure.getFullyQualifiedName(DBPEvaluationContext.DDL);
    }

    /**
     * The routine by its specific name ({@code SPECIFIC FUNCTION s.specific}), for a server whose catalog gives every routine a
     * specific name of its own and whose DROP takes it: the server's own identity of the routine, so no argument types are
     * read or written. A routine without a specific name that tells it apart ({@link #getOwnSpecificName}) is named by its
     * name ({@link #getNamedProcedureDropTarget}), which the server refuses if a routine the list does not show has the name
     * too.
     */
    @NotNull
    protected static String getSpecificProcedureDropTarget(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure
    ) throws DBException {
        String kind = getProcedureDropKind(procedure);
        String specificName = getOwnSpecificName(monitor, procedure);
        if (specificName == null) {
            return getNamedProcedureDropTarget(procedure);
        }
        DBPNamedObject specificObject = () -> specificName;
        return "SPECIFIC " + kind + " " +
            DBUtils.getFullQualifiedName(procedure.getDataSource(), procedure.getCatalog(), procedure.getSchema(), specificObject);
    }

    /**
     * The routine's specific name where it tells the routine from the other routines of its name, for a server whose catalog
     * gives every routine a specific name of its own: what DROP ({@link #getSpecificProcedureDropTarget}) and the routine
     * source readers look the routine up by. Null where no other listed routine has the routine's name and the specific name
     * is the routine name: that may be the routine name the generic routine list puts there when the driver gives no specific
     * name, and the server's own may differ (a generated one), so the caller names the routine by its name. A specific name
     * that another listed routine of the name has does not tell this routine apart and is an error
     * ({@link #isSpecificNameShared}).
     */
    @Nullable
    protected static String getOwnSpecificName(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure
    ) throws DBException {
        if (procedure.getUniqueName().equals(procedure.getName()) && !isNameShared(monitor, procedure)) {
            return null;
        }
        if (isSpecificNameShared(monitor, procedure)) {
            throw new DBException("Cannot tell routine '" + procedure.getFullyQualifiedName(DBPEvaluationContext.UI) +
                "' from another routine of its name: the driver gives them no specific names of their own");
        }
        return procedure.getUniqueName();
    }

    /**
     * The routine with the input argument list its catalog keeps for it ({@code s.f(integer, char(10))}), for a server whose
     * DROP takes that list: the row of the routine ({@link #getCatalogProcedureRow}) gives the list.
     *
     * @param rows {specific name, argument list} of the catalog's routines of the schema and name
     */
    @NotNull
    protected static String getCatalogProcedureSignature(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure,
        @NotNull List<String[]> rows
    ) throws DBException {
        String[] row = getCatalogProcedureRow(monitor, procedure, rows);
        return procedure.getFullyQualifiedName(DBPEvaluationContext.DML) + "(" + CommonUtils.notEmpty(row[1]) + ")";
    }

    /**
     * The routine's own row among the catalog's routines of its schema and name, for a server whose catalog keeps a specific
     * name only where the routine was given one: its argument list for DROP ({@link #getCatalogProcedureSignature}), the
     * value a source reader needs. Each row is a specific name (null where the catalog has none) and a value. The row of the
     * routine's own specific name is the routine's. A routine without one has the only row (the routine of the name the
     * server has now); several rows cannot tell it apart, an error. No row, or rows that all have other specific names, mean
     * the routine no longer exists, an error too. A specific name equal to the routine name is not taken as the routine's
     * own: the generic routine list puts the routine name there when the driver gives no specific name.
     *
     * @param rows {specific name, value} of the catalog's routines of the schema and name
     */
    @NotNull
    protected static String[] getCatalogProcedureRow(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure,
        @NotNull List<String[]> rows
    ) throws DBException {
        String specificName = procedure.getUniqueName();
        boolean ownSpecificName = !specificName.equals(procedure.getName()) && !isSpecificNameShared(monitor, procedure);
        // Rows of other routines that the catalog names: with its own specific name, the routine is none of them
        int otherNamed = 0;
        for (String[] row : rows) {
            if (ownSpecificName && specificName.equals(row[0])) {
                return row;
            }
            if (row[0] != null) {
                otherNamed++;
            }
        }
        if (rows.isEmpty() || (ownSpecificName && otherNamed == rows.size())) {
            throw new DBException("Routine '" + procedure.getFullyQualifiedName(DBPEvaluationContext.UI) + "' no longer exists");
        }
        if (rows.size() > 1) {
            throw new DBException("Cannot tell routine '" + procedure.getFullyQualifiedName(DBPEvaluationContext.UI) +
                "' from the other " + (rows.size() - 1) + " routine(s) of its name: the catalog has no specific name of it");
        }
        return rows.get(0);
    }

    /**
     * The catalog's routines of the routine's schema and name for {@link #getCatalogProcedureRow}: {specific name (null where
     * empty), value}.
     *
     * @param query its first parameter is the routine name and its second, where the routine has a schema, the schema name;
     *              its columns are the specific name and the value (an argument list, a routine id, a signature)
     */
    @NotNull
    protected static List<String[]> readCatalogProcedureRows(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure,
        @NotNull String query
    ) throws DBException {
        GenericSchema schema = procedure.getSchema();
        List<String[]> rows = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, procedure, "Read routine arguments");
             JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
            dbStat.setString(1, procedure.getName());
            if (schema != null) {
                dbStat.setString(2, schema.getName());
            }
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    // Not the safe getters: an argument list that fails to read must not name the routine without arguments
                    rows.add(new String[]{CommonUtils.nullIfEmpty(CommonUtils.trim(dbResult.getString(1))), dbResult.getString(2)});
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, procedure.getDataSource());
        }
        return rows;
    }

    /**
     * Whether another listed routine has the routine's name.
     */
    private static boolean isNameShared(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        for (GenericProcedure listed : CommonUtils.safeCollection(procedure.getContainer().getProcedures(monitor, procedure.getName()))) {
            if (listed != procedure) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether another listed routine of the name has the routine's specific name. A driver that gives no specific name leaves
     * the routine name in its place (the generic routine list does), which the routines of an overloaded name share.
     */
    private static boolean isSpecificNameShared(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        String specificName = procedure.getUniqueName();
        for (GenericProcedure listed : CommonUtils.safeCollection(procedure.getContainer().getProcedures(monitor, procedure.getName()))) {
            if (listed != procedure && specificName.equals(listed.getUniqueName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The input argument types of routines of one container ({@code type, type}): where {@link #supportsOverloadedProcedureNames},
     * the part of a routine's identity that tells it from the other routines of its name. Schema Compare pairs routines by
     * their names and these types. By default the type names of the IN and INOUT parameters the model reads, one read per
     * routine name; a model that can read them for the whole container at once does so.
     *
     * @param procedures routines of the container
     */
    @NotNull
    public Map<GenericProcedure, String> getProcedureArgumentTypes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericStructContainer container,
        @NotNull Collection<? extends GenericProcedure> procedures
    ) throws DBException {
        Map<GenericProcedure, String> result = new IdentityHashMap<>();
        for (GenericProcedure procedure : procedures) {
            StringJoiner types = new StringJoiner(", ");
            for (GenericProcedureParameter parameter : CommonUtils.safeCollection(procedure.getParameters(monitor))) {
                DBSProcedureParameterKind kind = parameter.getParameterKind();
                if (kind == DBSProcedureParameterKind.IN || kind == DBSProcedureParameterKind.INOUT) {
                    types.add(parameter.getTypeName());
                }
            }
            result.put(procedure, types.toString());
        }
        return result;
    }

    //////////////////////////////////////////////////////
    // Catalog load

    // True if catalogs can be omitted.
    // App will suppress any error during catalog read then
    public boolean isCatalogsOptional() {
        return true;
    }

    public GenericCatalog createCatalogImpl(@NotNull GenericDataSource dataSource, @NotNull String catalogName) {
        return new GenericCatalog(dataSource, catalogName);
    }

    //////////////////////////////////////////////////////
    // Tables

    /**
     * Whether {@link #prepareTableSignStatement} gives the tables a sign: for a database without numbers of its objects.
     */
    public boolean isTableSignRead() {
        return false;
    }

    /**
     * The names of the tables and a text of each that differs once another table has the name
     * ({@code JDBCStructLookupCache.isSignRead}).
     *
     * @param tableName null for all tables
     */
    @NotNull
    public JDBCStatement prepareTableSignStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable String tableName
    ) throws SQLException {
        throw new SQLException("Signs of the tables are not supported");
    }

    /**
     * Prepares statement which returns results with following columns (the same as in JDBC spec).
     * May also contain any other db-specific columns
     *  <OL>
     *  <LI><B>TABLE_CAT</B> String {@code =>} table catalog (may be <code>null</code>)
     *  <LI><B>TABLE_SCHEM</B> String {@code =>} table schema (may be <code>null</code>)
     *  <LI><B>TABLE_NAME</B> String {@code =>} table name
     *  <LI><B>TABLE_TYPE</B> String {@code =>} table type.  Typical types are "TABLE",
     *                  "VIEW", "SYSTEM TABLE", "GLOBAL TEMPORARY",
     *                  "LOCAL TEMPORARY", "ALIAS", "SYNONYM".
     *  <LI><B>REMARKS</B> String {@code =>} explanatory comment on the table
     *  <LI><B>TYPE_CAT</B> String {@code =>} the types catalog (may be <code>null</code>)
     *  <LI><B>TYPE_SCHEM</B> String {@code =>} the types schema (may be <code>null</code>)
     *  <LI><B>TYPE_NAME</B> String {@code =>} type name (may be <code>null</code>)
     *  <LI><B>SELF_REFERENCING_COL_NAME</B> String {@code =>} name of the designated
     *                  "identifier" column of a typed table (may be <code>null</code>)
     *  <LI><B>REF_GENERATION</B> String {@code =>} specifies how values in
     *                  SELF_REFERENCING_COL_NAME are created. Values are
     *                  "SYSTEM", "USER", "DERIVED". (may be <code>null</code>)
     *  </OL>
     */
    public JDBCStatement prepareTableLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, @Nullable GenericTableBase object, @Nullable String objectName)
        throws SQLException
    {
        String tableNamePattern;
        if (object == null && objectName == null) {
            final DBSObjectFilter tableFilters = session.getDataSource().getContainer().getObjectFilter(GenericTable.class, owner, false);

            if (tableFilters != null && tableFilters.hasSingleMask()) {
                tableNamePattern = tableFilters.getSingleMask();
                if (!CommonUtils.isEmpty(tableNamePattern)) {
                    tableNamePattern = SQLUtils.makeSQLLike(tableNamePattern);
                }
            } else {
                tableNamePattern = owner.getDataSource().getAllObjectsPattern();
            }
        } else {
            tableNamePattern = JDBCUtils.escapeWildCards(session, (object != null ? object.getName() : objectName));
        }

        return session.getMetaData().getTables(
            owner.getCatalog() == null ? null : owner.getCatalog().getName(),
            owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null : JDBCUtils.escapeWildCards(session, owner.getSchema().getName()),
            tableNamePattern,
            null).getSourceStatement();
    }

    /**
     * Some drivers return columns, tables or other objects names with extra spaces around (like FireBird)
     * For this reason we usually trim it from our side
     * But other databases can have tables, columns, etc. with spaces around their names
     *
     * @return true if we trim objects names, false - if not
     */
    public boolean isTrimObjectNames() {
        return false;
    }

    public GenericTableBase createTableImpl(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @NotNull GenericMetaObject tableObject,
        @NotNull JDBCResultSet dbResult
    ) {
        String tableName = isTrimObjectNames()?
            GenericUtils.safeGetStringTrimmed(tableObject, dbResult, JDBCConstants.TABLE_NAME)
            : GenericUtils.safeGetString(tableObject, dbResult, JDBCConstants.TABLE_NAME);
        String tableType = GenericUtils.safeGetStringTrimmed(tableObject, dbResult, JDBCConstants.TABLE_TYPE);

        String tableSchema = GenericUtils.safeGetStringTrimmed(tableObject, dbResult, JDBCConstants.TABLE_SCHEM);
        GenericDataSource dataSource = owner.getDataSource();
        if (!CommonUtils.isEmpty(tableSchema) && dataSource.isOmitSchema()) {
            // Ignore tables with schema [Google Spanner]
            log.debug("Ignore table " + tableSchema + "." + tableName + " (schemas are omitted)");
            return null;
        }

        if (CommonUtils.isEmpty(tableName)) {
            log.debug("Empty table name " + (owner == null ? "" : " in container " + owner.getName()));
            return null;
        }

        if (tableType != null && INVALID_TABLE_TYPES.contains(tableType)) {
            // Bad table type. Just skip it
            return null;
        }
        if (DBUtils.isVirtualObject(owner) && !CommonUtils.isEmpty(tableSchema)) {
            // Wrong schema - this may happen with virtual schemas
            return null;
        }
        GenericTableBase table = this.createTableOrViewImpl(
            owner,
            tableName,
            tableType,
            dbResult);
        if (table == null) {
            return null;
        }

        DBNBrowseSettings navigatorSettings = dataSource.getContainer().getNavigatorSettings();
        boolean isSystemTable = table.isSystem();
        if (isSystemTable && !navigatorSettings.isShowSystemObjects()) {
            return null;
        }
        boolean isUtilityTable = table.isUtility();
        if (isUtilityTable && !navigatorSettings.isShowUtilityObjects()) {
            return null;
        }
        return table;
    }

    @NotNull
    public GenericTableBase createTableOrViewImpl(
        @NotNull GenericStructContainer container,
        @Nullable String tableName,
        @Nullable String tableType,
        @Nullable JDBCResultSet dbResult)
    {
        if (tableType != null && isView(tableType)) {
            return new GenericView(
                container,
                tableName,
                tableType,
                dbResult);
        }

        return new GenericTable(
            container,
            tableName,
            tableType,
            dbResult);
    }

    /**
     * We can only read the view DDL from the database directly.
     *
     * @param monitor to create session or to read metadata
     * @param sourceObject source object with required name and parents info
     * @param options for generated DDL
     * @return view DDL
     * @throws DBException in case of session or metadata reading fall
     */
    public String getViewDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericView sourceObject,
        @NotNull Map<String, Object> options
    ) throws DBException {
        return "-- View definition not available";
    }

    /**
     * Whether a change of the view's definition is made by dropping the view and running its DDL ({@link #getViewDDL}) again,
     * as for a materialized view, which the servers have no {@code CREATE OR REPLACE} for. A model answers true only when that
     * DDL also makes again what dropping the view drops with it (its indexes). False (the default): the DDL is run alone.
     */
    public boolean isViewRecreatedOnChange(@NotNull GenericView view) {
        return false;
    }

    /**
     * We can generate a table DDL because we have attributes and constraints info.
     * But it is better to read this DDL from a database directly. It can contain database-specific parameters.
     *
     * @param monitor to create session or to read metadata
     * @param sourceObject source object with required name and parents info
     * @param options for generated DDL
     * @return table DDL
     * @throws DBException in case of session or metadata reading fall
     */
    public String getTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTableBase sourceObject,
        @NotNull Map<String, Object> options
    ) throws DBException {
        boolean showComments = CommonUtils.getOption(options, DBPScriptObject.OPTION_DDL_SOURCE);
        return DBStructUtils.generateTableDDL(
            monitor, sourceObject, options, false);
    }

    public boolean supportsTableDDLSplit(@NotNull GenericTableBase sourceObject) {
        return true;
    }

    // Some database (like Informix) do not support foreign key declaration as nested.
    // DDL for these tables must contain definition of FK outside main brackets (ALTER TABLE ... ADD CONSTRAINT FOREIGN KEY)
    public boolean supportNestedForeignKeys() {
        return true;
    }

    public boolean isSystemTable(@NotNull GenericTableBase table) {
        final String tableType = table.getTableType().toUpperCase(Locale.ENGLISH);
        return tableType.contains("SYSTEM");
    }

    public boolean isUtilityTable(@NotNull GenericTableBase table) {
        return false;
    }

    /**
     * Whether the database made the index for a primary or unique key of its table, so that it is made and dropped with the
     * key only. For databases whose key index can't be told by the key's name.
     */
    public boolean isKeyIndex(@NotNull GenericTableIndex index) {
        return false;
    }

    /**
     * The names of the indexes that the database made for constraints of the table, those of foreign keys too. For databases
     * that list the constraints apart from these indexes and give the two different names: such an index can't be dropped, and
     * making the constraint makes it again.
     */
    @NotNull
    public Set<String> getConstraintIndexNames(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase table) throws DBException {
        return Set.of();
    }

    public boolean isView(@NotNull String tableType) {
        return tableType.toUpperCase(Locale.ENGLISH).contains(GenericConstants.TABLE_TYPE_VIEW);
    }

    //////////////////////////////////////////////////////
    // Table columns

    public JDBCStatement prepareTableColumnLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forTable
    ) throws SQLException {
        return session.getMetaData().getColumns(
            owner.getCatalog() == null ? null : owner.getCatalog().getName(),
            owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null : JDBCUtils.escapeWildCards(session, owner.getSchema().getName()),
            forTable == null ?
                owner.getDataSource().getAllObjectsPattern() :
                JDBCUtils.escapeWildCards(session, forTable.getName()),
            owner.getDataSource().getAllObjectsPattern())
            .getSourceStatement();
    }

    public GenericTableColumn fetchTableColumn(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @NotNull GenericTableBase table,
        @NotNull JDBCResultSet dbResult
    ) throws DBException {
        GenericMetaObject columnObject = owner.getDataSource().getMetaObject(GenericConstants.OBJECT_TABLE_COLUMN);

        boolean trimName = isTrimObjectNames();
        String columnName = trimName ?
            GenericUtils.safeGetStringTrimmed(columnObject, dbResult, JDBCConstants.COLUMN_NAME)
            : GenericUtils.safeGetString(columnObject, dbResult, JDBCConstants.COLUMN_NAME);
        int valueType = GenericUtils.safeGetInt(columnObject, dbResult, JDBCConstants.DATA_TYPE);
        int sourceType = GenericUtils.safeGetInt(columnObject, dbResult, JDBCConstants.SOURCE_DATA_TYPE);
        String typeName = GenericUtils.safeGetStringTrimmed(columnObject, dbResult, JDBCConstants.TYPE_NAME);
        long columnSize = GenericUtils.safeGetLong(columnObject, dbResult, JDBCConstants.COLUMN_SIZE);
        int nullable = GenericUtils.safeGetInt(columnObject, dbResult, JDBCConstants.NULLABLE);
        Integer scale = null;
        try {
            scale = GenericUtils.safeGetInteger(columnObject, dbResult, JDBCConstants.DECIMAL_DIGITS);
        } catch (Throwable e) {
            log.warn("Error getting column scale", e);
        }
        Integer precision = extractPrecisionOfNumericColumn(valueType, columnSize);
        int radix = 10;
        try {
            radix = GenericUtils.safeGetInt(columnObject, dbResult, JDBCConstants.NUM_PREC_RADIX);
        } catch (Exception e) {
            log.warn("Error getting column radix", e);
        }
        String defaultValue = GenericUtils.safeGetString(columnObject, dbResult, JDBCConstants.COLUMN_DEF);
        String remarks = GenericUtils.safeGetString(columnObject, dbResult, JDBCConstants.REMARKS);
        long charLength = GenericUtils.safeGetLong(columnObject, dbResult, JDBCConstants.CHAR_OCTET_LENGTH);
        int ordinalPos = GenericUtils.safeGetInt(columnObject, dbResult, JDBCConstants.ORDINAL_POSITION);
        boolean autoIncrement = "YES".equals(GenericUtils.safeGetStringTrimmed(columnObject, dbResult, JDBCConstants.IS_AUTOINCREMENT));
        boolean autoGenerated = "YES".equals(GenericUtils.safeGetStringTrimmed(columnObject, dbResult, JDBCConstants.IS_GENERATEDCOLUMN));
        if (!CommonUtils.isEmpty(typeName)) {
            // Check for identity modifier [DBSPEC: MS SQL]
            if (typeName.toUpperCase(Locale.ENGLISH).endsWith(GenericConstants.TYPE_MODIFIER_IDENTITY)) {
                autoIncrement = true;
                typeName = typeName.substring(0, typeName.length() - GenericConstants.TYPE_MODIFIER_IDENTITY.length());
            }
            // Check for empty modifiers [MS SQL]
            if (typeName.endsWith("()")) {
                typeName = typeName.substring(0, typeName.length() - 2);
            }
        } else {
            typeName = getDefaultTypeName();
        }

        {
            // Fix value type
            DBSDataType dataType = session.getDataSource().getLocalDataType(typeName);
            if (dataType != null) {
                valueType = dataType.getTypeID();
            }
        }

        GenericTableColumn column = createTableColumnImpl(
            session.getProgressMonitor(),
            dbResult,
            table,
            columnName,
            typeName, valueType, sourceType, ordinalPos,
            columnSize,
            charLength, scale, precision, radix, nullable == DatabaseMetaData.columnNoNulls,
            remarks, defaultValue, autoIncrement, autoGenerated
        );
        column.setNullabilityKnown(nullable != DatabaseMetaData.columnNullableUnknown);
        return column;
    }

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
        return new GenericTableColumn(table,
            columnName,
            typeName, valueType, sourceType, ordinalPos,
            columnSize,
            charLength, scale, precision, radix, notNull,
            remarks, defaultValue, autoIncrement, autoGenerated
        );
    }

    /**
     * Will set precision for type from length if type can have precision
     *
     * @param valueType type id
     * @param columnSize length of the column
     * @return precision of the numeric column or null
     */
    @Nullable
    public Integer extractPrecisionOfNumericColumn(int valueType, long columnSize) {
        if (valueType == Types.NUMERIC || valueType == Types.DECIMAL) {
            return Math.toIntExact(columnSize);
        }
        return null;
    }

    //////////////////////////////////////////////////////
    // Constraints

    public JDBCStatement prepareUniqueConstraintsLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forParent
    ) throws SQLException, DBException {
        return session.getMetaData().getPrimaryKeys(
            owner.getCatalog() == null ? null : owner.getCatalog().getName(),
            owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null : owner.getSchema().getName(),
            forParent == null ? owner.getDataSource().getAllObjectsPattern() : forParent.getName())
            .getSourceStatement();
    }

    public DBSEntityConstraintType getUniqueConstraintType(@NotNull JDBCResultSet dbResult) throws DBException, SQLException {
        return DBSEntityConstraintType.PRIMARY_KEY;
    }

    public boolean supportsUniqueKeys() {
        return false;
    }

    public boolean supportsCheckConstraints() {
        return false;
    }

    @NotNull
    public GenericTableForeignKey createTableForeignKeyImpl(
        @NotNull GenericTableBase table,
        String name,
        @Nullable String remarks,
        DBSEntityReferrer referencedKey,
        DBSForeignKeyModifyRule deleteRule,
        DBSForeignKeyModifyRule updateRule,
        DBSForeignKeyDeferability deferability,
        boolean persisted
    ) {
        return new GenericTableForeignKey(table, name, remarks, referencedKey, deleteRule, updateRule, deferability, persisted);
    }

    @NotNull
    public JDBCStatement prepareForeignKeysLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forParent
    ) throws SQLException {
        return session.getMetaData().getImportedKeys(
            owner.getCatalog() == null ? null : owner.getCatalog().getName(),
            owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null : owner.getSchema().getName(),
            forParent == null ?
                owner.getDataSource().getAllObjectsPattern() :
                forParent.getName())
            .getSourceStatement();
    }

    public boolean isFKConstraintWordDuplicated() {
        return false;
    }

    public String generateOnDeleteFK(@NotNull DBSForeignKeyModifyRule deleteRule) {
        String deleteClause = deleteRule.getClause();
        if (!CommonUtils.isEmpty(deleteClause)) {
            return "ON DELETE " + deleteClause;
        }
        return null;
    }

    public String generateOnUpdateFK(@NotNull DBSForeignKeyModifyRule updateRule) {
        String updateClause = updateRule.getClause();
        if (!CommonUtils.isEmpty(updateClause)) {
            return "ON UPDATE " + updateClause;
        }
        return null;
    }

    //////////////////////////////////////////////////////
    // Indexes

    @NotNull
    public JDBCStatement prepareIndexesLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forParent
    ) throws SQLException {
        return session.getMetaData().getIndexInfo(
            owner.getCatalog() == null ? null : owner.getCatalog().getName(),
            owner.getSchema() == null || DBUtils.isVirtualObject(owner.getSchema()) ? null : owner.getSchema().getName(),
            forParent == null ? owner.getDataSource().getAllObjectsPattern() : forParent.getName(),
            false,
            true).getSourceStatement();
    }

    @NotNull
    public GenericTableIndex createIndexImpl(
        @NotNull GenericTableBase table,
        boolean nonUnique,
        String qualifier,
        long cardinality,
        String indexName,
        DBSIndexType indexType,
        boolean persisted)
    {
        return new GenericTableIndex(
            table,
            nonUnique,
            qualifier,
            cardinality,
            indexName,
            indexType,
            persisted);
    }

    @NotNull
    public GenericUniqueKey createConstraintImpl(
        @NotNull GenericTableBase table,
        String constraintName,
        DBSEntityConstraintType constraintType,
        JDBCResultSet dbResult,
        boolean persisted
    ) {
        return new GenericUniqueKey(table, constraintName, null, constraintType, persisted);
    }

    @Nullable
    public GenericTableConstraintColumn[] createConstraintColumnsImpl(
        @NotNull JDBCSession session,
        @NotNull GenericTableBase parent,
        @NotNull GenericUniqueKey object,
        GenericMetaObject pkObject,
        JDBCResultSet dbResult
    ) throws DBException {
        String columnName = isTrimObjectNames() ?
            GenericUtils.safeGetStringTrimmed(pkObject, dbResult, JDBCConstants.COLUMN_NAME)
            : GenericUtils.safeGetString(pkObject, dbResult, JDBCConstants.COLUMN_NAME);
        if (CommonUtils.isEmpty(columnName)) {
            log.debug("Null primary key column for '" + object.getName() + "'");
            return null;
        }
        int keySeq = GenericUtils.safeGetInt(pkObject, dbResult, JDBCConstants.KEY_SEQ);

        GenericTableColumn tableColumn = parent.getAttribute(session.getProgressMonitor(), columnName);
        if (tableColumn == null && columnName.length() > 2 &&
            ((columnName.startsWith("[") && columnName.endsWith("]")) ||
                (columnName.startsWith(SQLConstants.DEFAULT_IDENTIFIER_QUOTE) && columnName.endsWith(SQLConstants.DEFAULT_IDENTIFIER_QUOTE)))) {
            // Some drivers quote the name. Tried only now: the quotes can belong to the name, and another column can have it without them
            columnName = columnName.substring(1, columnName.length() - 1);
            tableColumn = parent.getAttribute(session.getProgressMonitor(), columnName);
        }
        if (tableColumn == null) {
            log.warn("Column '" + columnName + "' not found in table '" + parent.getFullyQualifiedName(DBPEvaluationContext.DDL) + "' for PK '" + object.getFullyQualifiedName(DBPEvaluationContext.DDL) + "'");
            return null;
        }

        return new GenericTableConstraintColumn[] {
                new GenericTableConstraintColumn(object, tableColumn, keySeq) };
    }

    //////////////////////////////////////////////////////
    // Sequences

    public boolean supportsSequences(@NotNull GenericDataSource dataSource) {
        return false;
    }

    public JDBCStatement prepareSequencesLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container
    ) throws SQLException {
        throw new SQLFeatureNotSupportedException();
    }

    public GenericSequence createSequenceImpl(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container,
        @NotNull JDBCResultSet dbResult
    ) throws DBException {
        throw new DBCFeatureNotSupportedException();
    }

    public boolean handleSequenceCacheReadingError(Exception error) {
        return false;
    }

    //////////////////////////////////////////////////////
    // Synonyms

    public boolean supportsSynonyms(@NotNull GenericDataSource dataSource) {
        return false;
    }

    public JDBCStatement prepareSynonymsLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container
    ) throws SQLException {
        throw new SQLFeatureNotSupportedException();
    }

    public GenericSynonym createSynonymImpl(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container,
        @NotNull JDBCResultSet dbResult
    ) throws DBException {
        throw new DBCFeatureNotSupportedException();
    }

    //////////////////////////////////////////////////////
    // Triggers

    public boolean supportsTriggers(@NotNull GenericDataSource dataSource) {
        return false;
    }

    @NotNull
    public JDBCStatement prepareTableTriggersLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer genericStructContainer,
        @Nullable GenericTableBase forParent
    ) throws SQLException {
        throw new SQLFeatureNotSupportedException();
    }

    @NotNull
    public GenericTrigger<?> createTableTriggerImpl(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer genericStructContainer,
        @NotNull GenericTableBase genericTableBase,
        String triggerName,
        @NotNull JDBCResultSet resultSet
    ) throws DBException {
        throw new DBCFeatureNotSupportedException();
    }

    // Container triggers (not supported by default)

    public boolean supportsDatabaseTriggers(@NotNull GenericDataSource dataSource) {
        return false;
    }

    public JDBCStatement prepareContainerTriggersLoadStatement(
        @NotNull JDBCSession session,
        @Nullable GenericStructContainer forParent
    ) throws SQLException {
        throw new SQLFeatureNotSupportedException();
    }

    public GenericTrigger createContainerTriggerImpl(
        @NotNull GenericStructContainer container,
        @NotNull JDBCResultSet resultSet
    ) throws DBException {
        throw new DBCFeatureNotSupportedException();
    }

    public List<? extends GenericTrigger> loadTriggers(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericStructContainer container,
        @Nullable GenericTableBase table
    ) throws DBException {
        return new ArrayList<>();
    }

    public String getTriggerDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTrigger trigger
    ) throws DBException {
        return "-- Source code not available";
    }

    // Comments

    public boolean isTableCommentEditable() {
        return false;
    }

    public boolean isTableColumnCommentEditable() {
        return false;
    }

    public boolean supportsNotNullColumnModifiers(DBSObject object) {
        return true;
    }

    public boolean isColumnNotNullByDefault() {
        return false;
    }

    public boolean hasProcedureSupport() {
        return true;
    }

    public boolean hasFunctionSupport() {
        return true;
    }

    public boolean supportsViews(@NotNull GenericDataSource dataSource) {
        DBPDataSourceInfo dataSourceInfo = dataSource.getInfo();
        return !(dataSourceInfo instanceof JDBCDataSourceInfo) ||
            ((JDBCDataSourceInfo) dataSourceInfo).supportsViews();
    }

    @NotNull
    protected String getDefaultTypeName() {
        return "N/A";  //$NON-NLS-1$
    }
}
