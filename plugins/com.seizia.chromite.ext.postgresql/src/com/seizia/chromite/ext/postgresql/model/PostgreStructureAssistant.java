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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.struct.AbstractObjectReference;
import com.seizia.chromite.model.impl.struct.RelationalObjectType;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.*;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * PostgreStructureAssistant
 *
 * 설계: 찾은 항목은 모델의 캐시에서 열린다(resolveObject). 그래서 각 찾기의 질의는 그 캐시가 담는 행만 찾는다. 캐시에 없는 행을
 * 찾으면 열리지 않고, 데이터 형식처럼 캐시에 끼워 넣으면 Object Explorer에 없던 항목이 생긴다.
 * <ul>
 *     <li>제약 조건: 테이블의 제약 조건 캐시가 담는 행. 제약 트리거의 행(contype 't')과 도메인 제약(conrelid 0)은 담지 않는다.</li>
 *     <li>열: 테이블 찾기와 같은 relkind의 사용자 열. 시스템 열(attnum 0 이하, 숨은 열이라 노드가 없다)과 지운 열, 인덱스·복합 형식·
 *     시퀀스의 열은 뺀다.</li>
 *     <li>데이터 형식: 스키마의 데이터 형식 캐시와 같은 조건. "모든 데이터 형식 읽기"가 꺼져 있으면 테이블·뷰의 행 형식은 뺀다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 제약 조건 찾기에서 제약 트리거의 행(contype 't')을 뺌. 제약 조건 캐시가 그 행을 담지 않아 찾은 항목이
 *   열리지 않는다 (결함 479, docs/chromite/postgresql-table-ddl-constraints.md)
 * - 2026-12-19 Chromite: 도메인 제약, 인덱스·복합 형식·시퀀스의 열, 시스템 열, 지운 열, 테이블·뷰의 행 형식을 찾지 않음. 앞의 것은
 *   열리지 않고, 행 형식은 찾을 때 스키마의 데이터 형식 캐시에 들어가 Data types 폴더에 나타났다 (결함 491,
 *   docs/chromite/postgresql-object-search.md)
 */
public class PostgreStructureAssistant implements DBSStructureAssistant<PostgreExecutionContext> {
    private static final Log log = Log.getLog(PostgreStructureAssistant.class);

    private final PostgreDataSource dataSource;

    public PostgreStructureAssistant(@NotNull PostgreDataSource dataSource)
    {
        this.dataSource = dataSource;
    }

    @NotNull
    protected JDBCDataSource getDataSource()
    {
        return dataSource;
    }

    @NotNull
    @Override
    public DBSObjectType[] getSupportedObjectTypes() {
        return new DBSObjectType[] {
            RelationalObjectType.TYPE_TABLE,
            RelationalObjectType.TYPE_CONSTRAINT,
            RelationalObjectType.TYPE_PROCEDURE,
            RelationalObjectType.TYPE_TABLE_COLUMN,
            RelationalObjectType.TYPE_DATA_TYPE,
            };
    }

    @NotNull
    @Override
    public DBSObjectType[] getHyperlinkObjectTypes() {
        return new DBSObjectType[] {
            RelationalObjectType.TYPE_TABLE,
            RelationalObjectType.TYPE_PROCEDURE
        };
    }

    @NotNull
    @Override
    public DBSObjectType[] getAutoCompleteObjectTypes() {
        return new DBSObjectType[] {
            RelationalObjectType.TYPE_TABLE,
            RelationalObjectType.TYPE_PROCEDURE,
        };
    }

    @NotNull
    @Override
    public DBSObjectType[] getSearchObjectTypes() {
        return new DBSObjectType[]{
            RelationalObjectType.TYPE_SCHEMA,
            RelationalObjectType.TYPE_TABLE,
            RelationalObjectType.TYPE_CONSTRAINT,
            RelationalObjectType.TYPE_PROCEDURE,
            RelationalObjectType.TYPE_TABLE_COLUMN,
            RelationalObjectType.TYPE_DATA_TYPE,
        };
    }

    @NotNull
    @Override
    public List<DBSObjectReference> findObjectsByMask(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreExecutionContext executionContext,
        @NotNull ObjectsSearchParams params
    ) throws DBException {
        DBSObject parentObject = params.getParentObject();
        PostgreSchema ownerSchema = parentObject instanceof PostgreSchema ? (PostgreSchema) parentObject : null;
        PostgreDataSource dataSource = executionContext.getDataSource();

        PostgreDatabase database = parentObject instanceof PostgreObject ?
            ((PostgreObject) parentObject).getDatabase() : executionContext.getDefaultCatalog();
        if (database == null) {
            database = dataSource.getDefaultInstance();
        }
        List<PostgreSchema> nsList = new ArrayList<>();
        if (ownerSchema != null) {
            nsList.add(0, ownerSchema);
        } else if (!params.isGlobalSearch()) {
            // Limit object search with search path
            for (String sn : executionContext.computeSearchPath()) {
                PostgreSchema schema = database.getSchema(monitor, PostgreUtils.getRealSchemaName(executionContext, sn));
                if (schema != null) {
                    nsList.add(schema);
                }
            }
            PostgreSchema pgCatalog = database.getCatalogSchema(monitor);
            if (pgCatalog != null) {
                nsList.add(pgCatalog);
            }
        } else {
            // Limit object search with available schemas (use filters - #648)
            DBSObjectFilter schemaFilter = dataSource.getContainer().getObjectFilter(PostgreSchema.class, database, true);
            if (schemaFilter != null && schemaFilter.isEnabled()) {
                for (PostgreSchema schema : database.getSchemas(monitor)) {
                    if (schemaFilter.matches(schema.getName())) {
                        nsList.add(schema);
                    }
                }
            }
        }

        if (executionContext.getDefaultCatalog() != database) {
            executionContext = database.getMetaContext();
        }

        List<DBSObjectReference> references = new ArrayList<>();
        try (JDBCSession session = executionContext.openSession(monitor, DBCExecutionPurpose.META, ModelMessages.model_jdbc_find_objects_by_name)) {
            for (DBSObjectType type : params.getObjectTypes()) {
                if (type == RelationalObjectType.TYPE_TABLE) {
                    findTablesByMask(session, database, nsList, params, references);
                } else if (type == RelationalObjectType.TYPE_CONSTRAINT) {
                    findConstraintsByMask(session, database, nsList, params, references);
                } else if (type == RelationalObjectType.TYPE_PROCEDURE) {
                    findProceduresByMask(session, database, nsList, params, references);
                } else if (type == RelationalObjectType.TYPE_TABLE_COLUMN) {
                    findTableColumnsByMask(session, database, nsList, params, references);
                } else if (type == RelationalObjectType.TYPE_SCHEMA) {
                    findSchemaByMask(session, database, params, references);
                } else if (type == RelationalObjectType.TYPE_DATA_TYPE) {
                    findDataTypesByMask(session, database, nsList, params, references);
                }
                if (references.size() >= params.getMaxResults()) {
                    break;
                }
            }
        } catch (SQLException ex) {
            throw new DBDatabaseException(ex, getDataSource());
        }
        return references;
    }

    private static void findDataTypesByMask(
        @NotNull JDBCSession session,
        @NotNull PostgreDatabase database,
        @NotNull List<PostgreSchema> schemas,
        @NotNull ObjectsSearchParams params,
        @NotNull Collection<? super DBSObjectReference> objects
    ) throws SQLException, DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();

        PostgreQueryBuilder queryParams = new PostgreQueryBuilder(
            "t.oid, t.typname, t.typnamespace",
            "pg_catalog.pg_type t LEFT OUTER JOIN pg_catalog.pg_class c ON c.oid=t.typrelid",
            "t.typname",
            schemas,
            "t.typnamespace",
            "t.typname"
        );
        // Exclude implicit array types (named _typename) and pseudo-types
        String whereClause = "t.typname NOT LIKE '\\_%' AND t.typtype <> 'p'";
        if (!database.getDataSource().supportReadingAllDataTypes()) {
            // The row types of tables and views, as the schema's data type cache leaves them out (PostgreDataTypeCache):
            // resolving such a hit would put it into that cache, and so into the schema's Data types folder
            whereClause += " AND (c.relkind IS NULL OR c.relkind = 'c')";
        }
        queryParams.setWhereClause(whereClause);
        queryParams.setCaseSensitive(params.isCaseSensitive());
        if (params.isSearchInComments()) {
            queryParams.setDescriptionClause("obj_description(t.oid, 'pg_type')");
        }
        queryParams.setMaxResults(params.getMaxResults() - objects.size());
        String sql = queryParams.build();

        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            fillParams(dbStat, params, schemas, false);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (!monitor.isCanceled() && dbResult.next()) {
                    final long schemaId = JDBCUtils.safeGetLong(dbResult, "typnamespace");
                    final long typeOid = JDBCUtils.safeGetLong(dbResult, "oid");
                    final String typeName = JDBCUtils.safeGetString(dbResult, "typname");
                    final PostgreSchema typeSchema = database.getSchema(session.getProgressMonitor(), schemaId);
                    if (typeSchema == null) {
                        log.debug("Data type's schema '" + schemaId + "' not found");
                        continue;
                    }
                    objects.add(new AbstractObjectReference<>(typeName, typeSchema, null, PostgreDataType.class, RelationalObjectType.TYPE_DATA_TYPE) {
                        @NotNull
                        @Override
                        public DBSObject resolveObject(@NotNull DBRProgressMonitor monitor) throws DBException {
                            PostgreDataType dataType = database.getDataType(monitor, typeOid);
                            if (dataType == null) {
                                throw new DBException("Data type '" + typeName + "' not found in schema '" + typeSchema.getName() + "'");
                            }
                            return dataType;
                        }
                    });
                }
            }
        }
    }

    private void findSchemaByMask(
        @NotNull JDBCSession session,
        @NotNull PostgreDatabase database,
        @NotNull ObjectsSearchParams params,
        @NotNull List<DBSObjectReference> references
    ) throws SQLException, DBException {

        DBRProgressMonitor monitor = session.getProgressMonitor();
        PostgreQueryBuilder queryParams = buildQueryParamsForSchemaSearch(params, references);
        String sql = queryParams.build();

        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            dbStat.setString(1, params.getMask());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (!monitor.isCanceled() && dbResult.next()) {
                    final long schemaId = JDBCUtils.safeGetLong(dbResult, "oid");
                    final String schemaName = JDBCUtils.safeGetString(dbResult, "schema_name");
                    final PostgreSchema schema = database.getSchema(session.getProgressMonitor(), schemaId);
                    if (schema == null) {
                        log.debug("Can't resolve schema '" + schemaName + " not found");
                        continue;
                    }
                    references.add(new AbstractObjectReference<>(schemaName, database, null,
                        PostgreSchema.class,
                        RelationalObjectType.TYPE_SCHEMA) {
                        @NotNull
                        @Override
                        public DBSObject resolveObject(@NotNull DBRProgressMonitor monitor) throws DBException {
                            return schema;
                        }
                    });
                }
            }
        }

    }

    @NotNull
    private PostgreQueryBuilder buildQueryParamsForSchemaSearch(
        @NotNull ObjectsSearchParams params,
        @NotNull List<DBSObjectReference> references
    ) {
        PostgreQueryBuilder queryParams = new PostgreQueryBuilder(
            "n.oid AS oid, n.nspname AS schema_name",
            "pg_namespace n",
            "n.nspname",
            Collections.emptyList(),
            "",
            "n.nspname"
        );
        queryParams.setWhereClause("has_schema_privilege(n.nspname, 'USAGE')");
        queryParams.setCaseSensitive(params.isCaseSensitive());
        queryParams.setMaxResults(params.getMaxResults() - references.size());
        return queryParams;
    }

    private static void findTablesByMask(
        @NotNull JDBCSession session,
        @NotNull PostgreDatabase database,
        @NotNull List<PostgreSchema> schemas,
        @NotNull ObjectsSearchParams params,
        @NotNull Collection<? super DBSObjectReference> objects
    ) throws SQLException, DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();

        PostgreQueryBuilder queryParams = new PostgreQueryBuilder(
            "pc.oid,pc.relname,pc.relnamespace,pc.relkind",
            "pg_catalog.pg_class pc",
            "pc.relname",
            schemas,
            "pc.relnamespace",
            "pc.relname"
        );
        queryParams.setWhereClause("pc.relkind in('r','v','m','f','p')"); // r = ordinary table, v = view, m = materialized view, f = foreign table, p = partitioned table
        queryParams.setCaseSensitive(params.isCaseSensitive());
        if (params.isSearchInComments()) {
            queryParams.setDescriptionClause("obj_description(pc.oid, 'pg_class')");
        }
        if (params.isSearchInDefinitions()) {
            queryParams.setDefinitionClause("pc.relkind = 'v' AND pg_get_viewdef(pc.\"oid\")");
        }
        queryParams.setMaxResults(params.getMaxResults() - objects.size());
        String sql = queryParams.build();

        // Load tables
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            fillParams(dbStat, params, schemas, params.isSearchInDefinitions());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (!monitor.isCanceled() && dbResult.next()) {
                    final long schemaId = JDBCUtils.safeGetLong(dbResult, "relnamespace");
                    final long tableId = JDBCUtils.safeGetLong(dbResult, "oid");
                    final String tableName = JDBCUtils.safeGetString(dbResult, "relname");
                    final PostgreClass.RelKind tableType = PostgreClass.RelKind.valueOf(JDBCUtils.safeGetString(dbResult, "relkind"));
                    final PostgreSchema tableSchema = database.getSchema(session.getProgressMonitor(), schemaId);
                    if (tableSchema == null) {
                        log.debug("Can't resolve table '" + tableName + "' - owner schema " + schemaId + " not found");
                        continue;
                    }
                    objects.add(new AbstractObjectReference<>(tableName, tableSchema, null,
                        tableType == PostgreClass.RelKind.r ? PostgreTable.class :
                            (tableType == PostgreClass.RelKind.v ? PostgreView.class : PostgreMaterializedView.class),
                        RelationalObjectType.TYPE_TABLE) {
                        @NotNull
                        @Override
                        public DBSObject resolveObject(@NotNull DBRProgressMonitor monitor) throws DBException {
                            PostgreTableBase table = tableSchema.getTable(monitor, tableId);
                            if (table == null) {
                                throw new DBException("Table '" + tableName + "' not found in schema '" + tableSchema.getName() + "'");
                            }
                            return table;
                        }
                    });
                }
            }
        }
    }

    private static void findProceduresByMask(
        @NotNull JDBCSession session,
        @NotNull PostgreDatabase database,
        @NotNull List<PostgreSchema> schemas,
        @NotNull ObjectsSearchParams params,
        @NotNull Collection<? super DBSObjectReference> objects
    ) throws SQLException, DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();

        PostgreServerExtension serverType = database.getDataSource().getServerType();
        String proceduresOidColumn = serverType.getProceduresOidColumn();
        PostgreQueryBuilder queryParams = new PostgreQueryBuilder(
            "pp." + proceduresOidColumn + " as poid, pp.*",
            "pg_catalog." + serverType.getProceduresSystemTable() + " pp",
            "pp.proname",
            schemas,
            "pp.pronamespace",
            "pp.proname"
        );
        //queryParams.setWhereClause("pp.proname NOT LIKE '\\_%'");
        queryParams.setCaseSensitive(params.isCaseSensitive());
        if (params.isSearchInComments()) {
            queryParams.setDescriptionClause("obj_description(pp.oid, 'pg_proc')");
        }
        if (params.isSearchInDefinitions()) {
            queryParams.setDefinitionClause("pp.prokind <> 'm' AND pp.prokind <> 'a' AND pg_get_functiondef(pp.\"" + proceduresOidColumn + "\")");
        }
        queryParams.setMaxResults(params.getMaxResults() - objects.size());
        String sql = queryParams.build();

        // Load procedures
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            fillParams(dbStat, params, schemas, params.isSearchInDefinitions());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (!monitor.isCanceled() && dbResult.next()) {
                    final long schemaId = JDBCUtils.safeGetLong(dbResult, "pronamespace");
                    final String procName = JDBCUtils.safeGetString(dbResult, "proname");
                    final long procId = JDBCUtils.safeGetLong(dbResult, "poid");
                    final PostgreSchema procSchema = database.getSchema(session.getProgressMonitor(), schemaId);
                    if (procSchema == null) {
                        log.debug("Procedure's schema '" + schemaId + "' not found");
                        continue;
                    }
                    PostgreProcedure proc = new PostgreProcedure(monitor, procSchema, dbResult);

                    objects.add(new AbstractObjectReference<>(procName, procSchema, null, PostgreProcedure.class, RelationalObjectType.TYPE_PROCEDURE,
                        DBUtils.getQuotedIdentifier(procSchema) + "." + proc.getOverloadedName()) {
                        @NotNull
                        @Override
                        public DBSObject resolveObject(@NotNull DBRProgressMonitor monitor) throws DBException {
                            PostgreProcedure procedure = procSchema.getProcedure(monitor, procId);
                            if (procedure == null) {
                                throw new DBException("Procedure '" + procName + "' not found in schema '" + procSchema.getName() + "'");
                            }
                            return procedure;
                        }
                    });
                }
            }
        }
    }

    private static void findConstraintsByMask(
        @NotNull JDBCSession session,
        @NotNull PostgreDatabase database,
        @NotNull List<PostgreSchema> schemas,
        @NotNull ObjectsSearchParams params,
        @NotNull Collection<? super DBSObjectReference> objects
    ) throws SQLException, DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();

        PostgreQueryBuilder queryParams = new PostgreQueryBuilder(
            "pc.oid, pc.conname, pc.connamespace",
            "pg_catalog.pg_constraint pc",
            "pc.conname",
            schemas,
            "pc.connamespace",
            "pc.conname"
        );
        // Only the rows the table constraint cache holds, a hit would not open otherwise: a constraint trigger's row is no
        // table constraint, and a domain's constraint (conrelid 0) belongs to no table
        queryParams.setWhereClause("pc.contype <> 't' AND pc.conrelid <> 0");
        queryParams.setCaseSensitive(params.isCaseSensitive());
        if (params.isSearchInComments()) {
            queryParams.setDescriptionClause("obj_description(pc.oid, 'pg_constraint')");
        }
        if (params.isSearchInDefinitions()) {
            queryParams.setDefinitionClause("pg_get_constraintdef(pc.\"oid\")");
        }
        queryParams.setMaxResults(params.getMaxResults() - objects.size());
        String sql = queryParams.build();

        // Load constraints
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            fillParams(dbStat, params, schemas, params.isSearchInDefinitions());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (!monitor.isCanceled() && dbResult.next()) {
                    long schemaId = JDBCUtils.safeGetLong(dbResult, "connamespace");
                    long constrId = JDBCUtils.safeGetLong(dbResult, "oid");
                    String constrName = JDBCUtils.safeGetString(dbResult, "conname");
                    PostgreSchema constrSchema = database.getSchema(session.getProgressMonitor(), schemaId);
                    if (constrSchema == null) {
                        log.debug("Constraint's schema '" + schemaId + "' not found");
                        continue;
                    }
                    objects.add(new AbstractObjectReference<>(constrName, constrSchema, null, PostgreTableConstraintBase.class, RelationalObjectType.TYPE_CONSTRAINT) {
                        @NotNull
                        @Override
                        public DBSObject resolveObject(@NotNull DBRProgressMonitor monitor) throws DBException {
                            PostgreTableConstraintBase constraint = PostgreUtils.getObjectById(monitor, constrSchema.getConstraintCache(), constrSchema, constrId);
                            if (constraint == null) {
                                throw new DBException("Constraint '" + constrName + "' not found in schema '" + constrSchema.getName() + "'");
                            }
                            return constraint;
                        }
                    });
                }
            }
        }
    }

    private static void findTableColumnsByMask(
        @NotNull JDBCSession session,
        @NotNull PostgreDatabase database,
        @NotNull List<PostgreSchema> schemas,
        @NotNull ObjectsSearchParams objectsSearchParams,
        @NotNull Collection<? super DBSObjectReference> objects
    ) throws SQLException, DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();

        PostgreQueryBuilder queryParams = new PostgreQueryBuilder(
            "x.attname,x.attrelid,x.atttypid,c.relnamespace",
            "pg_catalog.pg_attribute x, pg_catalog.pg_class c",
            "x.attname",
            schemas,
            "c.relnamespace",
            "x.attname"
        );
        // User columns of the relations the table search finds: system columns are hidden attributes with no node, and the
        // table cache does not hold indexes and composite types (a sequence's columns have no node either)
        queryParams.setWhereClause("c.oid=x.attrelid AND x.attnum > 0 AND NOT x.attisdropped AND c.relkind in('r','v','m','f','p')");
        if (objectsSearchParams.isSearchInComments()) {
            queryParams.setDescriptionClause("col_description(c.oid, x.attnum)");
        }
        queryParams.setMaxResults(objectsSearchParams.getMaxResults() - objects.size());
        queryParams.setCaseSensitive(objectsSearchParams.isCaseSensitive());

        String sql = queryParams.build();

        // Load constraints
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            fillParams(dbStat, objectsSearchParams, schemas, false);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (!monitor.isCanceled() && dbResult.next()) {
                    long schemaId = JDBCUtils.safeGetLong(dbResult, "relnamespace");
                    long tableId = JDBCUtils.safeGetLong(dbResult, "attrelid");
                    String attributeName = JDBCUtils.safeGetString(dbResult, "attname");
                    PostgreSchema constrSchema = database.getSchema(session.getProgressMonitor(), schemaId);
                    if (constrSchema == null) {
                        log.debug("Attribute's schema '" + schemaId + "' not found");
                        continue;
                    }
                    objects.add(new AbstractObjectReference<>(
                        attributeName,
                        constrSchema,
                        null,
                        PostgreTableBase.class,
                        RelationalObjectType.TYPE_TABLE_COLUMN
                    ) {
                        @NotNull
                        @Override
                        public DBSObject resolveObject(@NotNull DBRProgressMonitor monitor) throws DBException {
                            final PostgreTableBase table = PostgreUtils.getObjectById(monitor, constrSchema.getTableCache(), constrSchema, tableId);
                            if (table == null) {
                                throw new DBException("Table '" + tableId + "' not found in schema '" + constrSchema.getName() + "'");
                            }
                            return table.getAttribute(monitor, attributeName);
                        }
                    });
                }
            }
        }
    }

    private static void fillParams(
        @NotNull JDBCPreparedStatement statement,
        @NotNull ObjectsSearchParams params,
        @Nullable List<? extends PostgreSchema> schema,
        boolean fillSearchInDefinitions
    ) throws SQLException {
        statement.setString(1, params.getMask());
        int idx = 2;
        if (params.isSearchInComments()) {
            statement.setString(idx, params.getMask());
            idx++;
        }
        if (fillSearchInDefinitions) {
            statement.setString(idx, params.getMask());
            idx++;
        }
        if (!CommonUtils.isEmpty(schema)) {
            PostgreUtils.setArrayParameter(statement, idx, schema);
        }
    }
    
    @Override
    public boolean supportsSearchInCommentsFor(@NotNull DBSObjectType objectType) {
        return objectType == RelationalObjectType.TYPE_TABLE
            || objectType == RelationalObjectType.TYPE_CONSTRAINT
            || objectType == RelationalObjectType.TYPE_PROCEDURE
            || objectType == RelationalObjectType.TYPE_TABLE_COLUMN;
    }

    @Override
    public boolean supportsSearchInDefinitionsFor(@NotNull DBSObjectType objectType) {
        return objectType == RelationalObjectType.TYPE_CONSTRAINT ||
            objectType == RelationalObjectType.TYPE_PROCEDURE;
    }
}
