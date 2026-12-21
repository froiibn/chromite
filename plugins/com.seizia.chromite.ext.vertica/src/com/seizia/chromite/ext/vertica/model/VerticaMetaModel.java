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
package com.seizia.chromite.ext.vertica.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.vertica.VerticaConstants;
import com.seizia.chromite.ext.vertica.VerticaUtils;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCQueryTransformProvider;
import com.seizia.chromite.model.exec.DBCQueryTransformType;
import com.seizia.chromite.model.exec.DBCQueryTransformer;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * VerticaMetaModel
 *
 * 설계: Vertica는 한 스키마에 같은 이름의 함수를 인수 형식으로 갈라 둘 수 있다({@link #supportsOverloadedProcedureNames}). DROP은 모델이 읽은
 * 매개변수로 루틴 하나를 가리킨다. 루틴 원본({@link #getProcedureDDL})도 같은 매개변수로 고른다. {@code v_catalog.user_functions}의 행에는
 * 특정 이름이 없어, 그 이름의 행이 여럿이면 인수 형식({@code function_argument_type})이 루틴의 것과 같은 행 하나를 읽고, 하나로 정하지
 * 못하면 다른 루틴의 원본 대신 오류를 낸다. 그 이름의 행이 하나면 그 행이다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 루틴 원본을 인수 형식이 같은 행 하나에서 읽음. 이름으로 읽어 겹쳐 쓴 루틴마다 그 이름의 모든 원본을 이어 붙여
 *   보였다 (결함 664, docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 */
public class VerticaMetaModel extends GenericMetaModel implements DBCQueryTransformProvider {

    public VerticaMetaModel() {
        super();
    }

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new VerticaDataSource(monitor, container, this);
    }

    @Override
    public GenericSchema createSchemaImpl(@NotNull GenericDataSource dataSource, GenericCatalog catalog, @NotNull String schemaName) throws DBException {
        return new VerticaSchema(dataSource, catalog, schemaName);
    }

    @Override
    public JDBCStatement prepareTableLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, GenericTableBase table, String tableName) throws SQLException {
        JDBCPreparedStatement dbStat;
        if (owner instanceof VerticaSchema && ((VerticaSchema) owner).isSystem()) {
            String sql = "SELECT st.table_schema as table_schem, st.table_description as remarks, 'SYSTEM TABLE' as table_type, st.*\n" +
                "from v_catalog.system_tables st where st.table_schema =?" + (table != null || CommonUtils.isNotEmpty(tableName) ? " and st.table_name=?" : "");
            dbStat = session.prepareStatement(sql);
            dbStat.setString(1, owner.getName());
            if (table != null || CommonUtils.isNotEmpty(tableName)) {
                dbStat.setString(2, table != null ? table.getName() : tableName);
            }
        } else {
            String sql = "SELECT t.table_schema as table_schem, t.table_name, t.create_time, t.is_temp_table, t.is_system_table, t.has_aggregate_projection, " +
                "t.partition_expression, case when is_flextable = true THEN 'FLEX TABLE' else 'TABLE' end as table_type\n" +
                "FROM v_catalog.tables t\n" +
                (owner instanceof VerticaSchema ? "WHERE t.table_schema=?" + (table != null || CommonUtils.isNotEmpty(tableName) ? " and t.table_name = ?" : "") : "")+
                "\nUNION ALL\n" +
                "SELECT v.table_schema as table_schem, v.table_name, v.create_time, v.is_local_temp_view as is_temp_table, v.is_system_view as is_system_table, false as has_aggregate_projection, " +
                "null as partition_expression, 'VIEW' as table_type\n" +
                "FROM v_catalog.views v\n" +
                (owner instanceof VerticaSchema ? "WHERE v.table_schema=?" + (table != null || CommonUtils.isNotEmpty(tableName) ? " and v.table_name = ?" : "") : "");
            dbStat = session.prepareStatement(sql);
            if (owner instanceof VerticaSchema) {
                dbStat.setString(1, owner.getName());
                if (table != null || CommonUtils.isNotEmpty(tableName)) {
                    dbStat.setString(2, table != null ? table.getName() : tableName);
                    dbStat.setString(3, owner.getName());
                    dbStat.setString(4, table != null ? table.getName() : tableName);
                } else {
                    dbStat.setString(2, owner.getName());
                }
            }
        }

        return dbStat;
    }

    @NotNull
    @Override
    public GenericTableBase createTableOrViewImpl(@NotNull GenericStructContainer container, String tableName, String tableType, JDBCResultSet dbResult) {
        VerticaSchema schema = (VerticaSchema) container;
        if (CommonUtils.isNotEmpty(tableType)) {
            if (isView(tableType)) {
                return new VerticaView(schema, tableName, tableType, dbResult);
            } else if (tableType.equals(VerticaConstants.TYPE_FLEX_TABLE)) {
                return new VerticaFlexTable(schema, tableName, tableType, dbResult);
            } else if (tableType.equals(VerticaConstants.TYPE_SYSTEM_TABLE)) {
                return new VerticaSystemTable(schema, tableName, tableType, dbResult);
            } else {
                return new VerticaTable(schema, tableName, tableType, dbResult);
            }
        } else {
            return new VerticaTable(schema, tableName, tableType, dbResult);
        }
    }

    @Override
    public JDBCStatement prepareTableColumnLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, @Nullable GenericTableBase forTable) throws SQLException {
        StringBuilder ddl = new StringBuilder();
        ddl.append("SELECT col.*, col.sql_type_id AS SOURCE_DATA_TYPE, col.data_type_name AS TYPE_NAME, col.column_default AS COLUMN_DEF " +
            "FROM v_catalog.odbc_columns col\n WHERE col.schema_name=?");
        if (forTable != null) {
            ddl.append("AND col.table_name=? ");
        }
        ddl.append("\nORDER BY ");
        if (forTable != null) {
            ddl.append("table_name,");
        }
        ddl.append("ordinal_position");
        JDBCPreparedStatement dbStat = session.prepareStatement(ddl.toString());
        if (forTable != null) {
            dbStat.setString(1, forTable.getSchema().getName());
            dbStat.setString(2, forTable.getName());
        } else {
            dbStat.setString(1, owner.getSchema().getName());
        }
        return dbStat;
    }

    @Override
    public GenericTableColumn createTableColumnImpl(
        @NotNull DBRProgressMonitor monitor,
        JDBCResultSet dbResult,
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
        // From Vertica documentation: "Column constraints AUTO_INCREMENT and IDENTITY are synonyms that associate a column with a sequence"
        if (dbResult != null) {
            autoIncrement = JDBCUtils.safeGetBoolean(dbResult, "is_identity");
        }
        return new VerticaTableColumn(table,
            columnName,
            typeName, valueType, sourceType, ordinalPos,
            columnSize,
            charLength, scale, precision, radix, notNull,
            defaultValue, autoIncrement
        );
    }

    @Override
    public String getAutoIncrementClause(GenericTableColumn column) {
        return "IDENTITY";
    }

    @Override
    public String getTableDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase sourceObject, @NotNull Map<String, Object> options) throws DBException {
        GenericDataSource dataSource = sourceObject.getDataSource();
        if (sourceObject.isPersisted()) {
            return VerticaUtils.getObjectDDL(monitor, dataSource, sourceObject);
        } else {
            return super.getTableDDL(monitor, sourceObject, options);
        }
    }

    @Override
    public boolean supportsTableDDLSplit(@NotNull GenericTableBase sourceObject) {
        return false;
    }

    @Override
    public boolean isTableCommentEditable() {
        return true;
    }

    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        return getTableDDL(monitor, sourceObject, options);
    }

    /**
     * The definition of the routine's own {@code v_catalog.user_functions} row: the routine name alone has a row for each
     * routine of an overloaded name. The only row of the name is the routine's. Of several, the row whose argument types
     * ({@code function_argument_type}) are the routine's ({@link #getProcedureArgumentTypes}, the parameters DROP names the
     * routine by), compared without case and spaces; no such row, or more than one, cannot tell the routine apart, an error.
     */
    @Override
    public String getProcedureDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure sourceObject) throws DBException {
        GenericDataSource dataSource = sourceObject.getDataSource();
        List<String[]> rows = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read Vertica procedure source")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT function_argument_type, function_definition FROM v_catalog.user_functions WHERE schema_name=? AND function_name=?")) {
                dbStat.setString(1, sourceObject.getSchema().getName());
                dbStat.setString(2, sourceObject.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.nextRow()) {
                        rows.add(new String[]{dbResult.getString(1), dbResult.getString(2)});
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
        if (rows.size() > 1) {
            String types = getProcedureArgumentTypes(monitor, sourceObject.getContainer(), List.of(sourceObject)).get(sourceObject);
            List<String[]> own = new ArrayList<>();
            for (String[] row : rows) {
                if (getTypesKey(row[0]).equals(getTypesKey(types))) {
                    own.add(row);
                }
            }
            if (own.size() != 1) {
                throw new DBException("Cannot tell routine '" + sourceObject.getFullyQualifiedName(DBPEvaluationContext.UI) +
                    "' from the other " + (rows.size() - 1) + " routine(s) of its name by its argument types (" + types + ")");
            }
            rows = own;
        }
        return rows.isEmpty() ? "" : CommonUtils.notEmpty(rows.get(0)[1]);
    }

    /**
     * Argument types as compared: the catalog and the driver may write their spaces and case differently.
     */
    @NotNull
    private static String getTypesKey(@Nullable String types) {
        return CommonUtils.notEmpty(types).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    @Override
    public boolean showProcedureParamNames() {
        return true;
    }

    @Override
    public boolean supportsSequences(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @Override
    public JDBCStatement prepareSequencesLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer container) throws SQLException {
        boolean avoidCommentsReading = ((VerticaDataSource) container.getDataSource()).avoidCommentsReading();
        JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT s.*" + (avoidCommentsReading ? "" : ", c.comment") + " FROM v_catalog.sequences s\n" +
                (avoidCommentsReading ? "" : "LEFT JOIN v_catalog.comments c\n" +
                "ON s.sequence_id = c.object_id\n") +
                "WHERE sequence_schema=? ORDER BY sequence_name");
        dbStat.setString(1, container.getSchema().getName());
        return dbStat;
    }

    @Override
    public GenericSequence createSequenceImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @NotNull JDBCResultSet dbResult) {
        String name = JDBCUtils.safeGetString(dbResult, "sequence_name");
        if (CommonUtils.isEmpty(name)) {
            return null;
        }
        name = name.trim();
        return new VerticaSequence(
            container,
            name,
            JDBCUtils.safeGetString(dbResult, "comment"),
            JDBCUtils.safeGetLong(dbResult, "current_value"),
            JDBCUtils.safeGetLong(dbResult, "minimum"),
            JDBCUtils.safeGetLong(dbResult, "maximum"),
            JDBCUtils.safeGetLong(dbResult, "increment_by"),
            JDBCUtils.safeGetString(dbResult, "identity_table_name"),
            JDBCUtils.safeGetLong(dbResult, "session_cache_count"),
            JDBCUtils.safeGetBoolean(dbResult, "allow_cycle")
        );
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return new QueryTransformerLimitVertica();
        }
        return null;
    }

    @Override
    public JDBCStatement prepareUniqueConstraintsLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, @Nullable GenericTableBase forParent) throws SQLException, DBException {
        JDBCPreparedStatement dbStat;
        dbStat = session.prepareStatement("SELECT col.constraint_name as PK_NAME, col.table_name as TABLE_NAME, col.column_name as COLUMN_NAME, " +
            "c.ordinal_position as KEY_SEQ, col.constraint_type, tc.predicate, col.is_enabled\n" +
            "FROM v_catalog.constraint_columns col\n" +
            "LEFT JOIN v_catalog.columns c ON\n" +
            "c.table_id = col.table_id\n" +
            "JOIN v_catalog.table_constraints tc ON\n" +
            "tc.constraint_id = col.constraint_id \n" +
            "AND col.column_name = c.column_name \n" +
            "WHERE col.constraint_type IN ('u','p','c')\n" +
            "AND col.table_schema = ?" + (forParent != null ? " AND col.table_name = ?" : "") +
            " ORDER BY col.table_id, KEY_SEQ, PK_NAME");
        if (forParent != null) {
            dbStat.setString(1, forParent.getSchema().getName());
            dbStat.setString(2, forParent.getName());
        } else {
            dbStat.setString(1, owner.getName());
        }
        return dbStat;
    }

    @Override
    public DBSEntityConstraintType getUniqueConstraintType(@NotNull JDBCResultSet dbResult) throws DBException, SQLException {
        String type = JDBCUtils.safeGetString(dbResult, "constraint_type");
        if (type != null) {
            if ("u".equals(type)) {
                return DBSEntityConstraintType.UNIQUE_KEY;
            }
            if ("c".equals(type)) {
                return DBSEntityConstraintType.CHECK;
            }
            return DBSEntityConstraintType.PRIMARY_KEY;
        }
        return super.getUniqueConstraintType(dbResult);
    }

    @NotNull
    @Override
    public GenericUniqueKey createConstraintImpl(@NotNull GenericTableBase table, String constraintName, DBSEntityConstraintType constraintType, JDBCResultSet dbResult, boolean persisted) {
        String checkExpression = "";
        boolean isEnabled = false;
        if (dbResult != null) {
            checkExpression = JDBCUtils.safeGetString(dbResult, "predicate");
            isEnabled = JDBCUtils.safeGetBoolean(dbResult, "is_enabled");
        }
        return new VerticaConstraint(table, constraintName, null, constraintType, persisted, CommonUtils.notEmpty(checkExpression).trim(), isEnabled);
    }

    @Override
    public boolean supportsCheckConstraints() {
        return true;
    }

    @Override
    public boolean supportsUniqueKeys() {
        return true;
    }
}
