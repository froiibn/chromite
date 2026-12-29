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
package com.seizia.chromite.ext.h2.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.ext.h2.plan.H2QueryPlanner;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * H2MetaModel
 *
 * 설계: 사용자 스키마의 뷰 정의는 {@code INFORMATION_SCHEMA.VIEWS}에서 읽는다. 행이 없으면(목록을 읽은 뒤 다른 연결이 지운 뷰) 자리 글을
 * 정의로 돌려주지 않고 오류를 올린다. 자리 글은 DDL 탭·Generate SQL ▸ DDL에 뷰의 정의처럼 오류 없이 보였다. 시스템 스키마의 뷰는 이 보기에
 * 정의가 없어 전처럼 Generic의 글을 돌려준다.
 * H2 1.x는 뷰의 {@code CREATE} 문 전체를 정의로 두지만 2.x는 질의만 둔다. 2.x에서는 H2 자신이 {@code SCRIPT}로 쓰는 꼴의
 * {@code CREATE FORCE VIEW}를 만든다. 질의에는 뷰의 열 이름이 없어(열 이름을 준 뷰) 열 목록을 함께 읽는다.
 * 루틴 목록과 루틴 하나의 정의 다시 읽기({@link H2RoutineAlias})는 같은 행을 읽는다({@link #prepareRoutinesStatement}).
 * 뷰는 {@link H2View}로 만든다: 정의가 {@code CREATE} 문이라 Modify 글을 H2 관리자가 {@code CREATE OR REPLACE}로 만든다.
 * 인덱스 목록(JDBC {@code getIndexInfo})에는 제약이 만든 인덱스(기본 키·고유·외래 키의 인덱스)도 있다. 테이블 DDL은 그 인덱스를 빼야
 * 하므로({@link #isConstraintIndex}) 인덱스가 제약의 것인지를 H2의 {@code INFORMATION_SCHEMA.INDEXES.IS_GENERATED}로 읽는다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 뷰 정의 행이 없으면 {@code -- H2 view definition not found} 대신 오류
 *   (결함 540, docs/chromite/table-ddl-read-errors.md "H2 뷰").
 * - 2026-12-20 Chromite: H2 2.x 뷰의 정의가 질의만이 아니라 실행할 수 있는 {@code CREATE FORCE VIEW}, 루틴 하나의 행을 읽는 문을 목록과 함께 씀
 *   (결함 541, docs/chromite/table-ddl-read-errors.md "H2 뷰").
 * - 2026-12-20 Chromite: 뷰를 {@link H2View}로 만듦, 인덱스가 제약이 만든 것인지 읽음({@link #isConstraintIndex})
 *   (결함 542, docs/chromite/table-ddl-read-errors.md "H2 뷰", "H2 표의 제약 인덱스").
 * - 2026-12-28 Chromite: H2 1.x에서 키의 열을 다 찾지 못하면 찾은 열만으로 키를 만들지 않음({@code ConstraintKeysCache}, 작업 964,
 *   docs/chromite/generic-keys.md)
 * - 2026-12-29 Chromite: 제약이 만든 인덱스의 이름을 테이블마다 한 번에 읽음({@link #getConstraintIndexNames}): Schema Compare가 그 인덱스를
 *   "대상에만 있음"으로 보였다 (작업 1097, docs/chromite/schema-compare.md "H2가 제약 조건으로 만든 인덱스")
 * - 2026-12-29 Chromite: 키의 열을 키에 적힌 순서로 읽음({@code KEY_COLUMN_USAGE.ORDINAL_POSITION}, 1.x는
 *   {@code COLUMN_LIST}). 순서 없는 보기나 테이블의 열 번호를 써서 {@code PRIMARY KEY (C, A)}가 {@code (A, C)}로 나왔다 (작업 1153,
 *   docs/chromite/generic-keys.md "키 열의 순서")
 * - 2026-12-29 Chromite: 열을 {@link H2TableColumn}으로 만듦 (작업 1161, docs/chromite/swing-data-transfer.md "H2의 자릿수가 이름 안에 있는 형식")
 */
public class H2MetaModel extends GenericMetaModel {
    public H2MetaModel() {
        super();
    }

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new H2DataSource(monitor, container);
    }

    @Override
    public GenericSchema createSchemaImpl(
        @NotNull GenericDataSource dataSource,
        @Nullable GenericCatalog catalog,
        @NotNull String schemaName
    ) {
        return new H2Schema(dataSource, catalog, schemaName);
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
    ) {
        return new H2TableColumn(table, columnName, typeName, valueType, sourceType, ordinalPos, columnSize, charLength, scale, precision,
            radix, notNull, remarks, defaultValue, autoIncrement, autoGenerated);
    }

    @Override
    public boolean isSystemSchema(GenericSchema schema) {
        return schema.getName().equals("INFORMATION_SCHEMA");
    }

    @NotNull
    @Override
    public GenericTableBase createTableOrViewImpl(
        @NotNull GenericStructContainer container,
        @Nullable String tableName,
        @Nullable String tableType,
        @Nullable JDBCResultSet dbResult
    ) {
        if (tableType != null && isView(tableType)) {
            return new H2View(container, tableName, tableType, dbResult);
        }
        return new H2Table(container, tableName, tableType, dbResult);
    }

    @Override
    public String getTableDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase sourceObject, @NotNull Map<String, Object> options) throws DBException {
        // We tried here using SELECT SQL FROM INFORMATION_SCHEMA.TABLES, but it is not good
        // And this SQL result does not have info about keys or indexes
        return super.getTableDDL(monitor, sourceObject, options);
    }

    @Override
    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        // Since version 2 H2 keeps part of data in the system views.
        // But VIEW_DEFINITION field is empty for system views in the INFORMATION_SCHEMA.VIEWS
        // Maybe someday something will change, but until we will show anything for system views
        if (sourceObject.getSchema() != null && !sourceObject.getSchema().isSystem()) {
            GenericDataSource dataSource = sourceObject.getDataSource();
            // H2 1.x keeps the whole CREATE statement as the definition, H2 2.x only the query
            boolean queryOnly = dataSource.isServerVersionAtLeast(2, 0);
            try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read H2 view source")) {
                String definition;
                String remarks;
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT VIEW_DEFINITION" + (queryOnly ? ", REMARKS" : "") + " FROM INFORMATION_SCHEMA.VIEWS " +
                        "WHERE TABLE_SCHEMA=? AND TABLE_NAME=?")) {
                    dbStat.setString(1, sourceObject.getContainer().getName());
                    dbStat.setString(2, sourceObject.getName());
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (!dbResult.nextRow() || (queryOnly && dbResult.getString(1) == null)) {
                            throw new DBException("View " + sourceObject.getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
                        }
                        definition = dbResult.getString(1);
                        remarks = queryOnly ? dbResult.getString(2) : null;
                    }
                }
                if (!queryOnly) {
                    return definition;
                }
                return makeViewDDL(session, sourceObject, definition, remarks);
            } catch (SQLException e) {
                throw new DBDatabaseException(e, dataSource);
            }
        }
        return super.getViewDDL(monitor, sourceObject, options);
    }

    /**
     * The CREATE statement of an H2 2.x view, in the shape H2 itself scripts it ({@code SCRIPT}): {@code FORCE} (it runs
     * before the tables it reads exist), the comment, and the view's column names, which the stored query does not keep
     * ({@code CREATE VIEW V(X) AS SELECT ID ...} stores {@code SELECT ID ...}). A view H2 could not compile has no columns
     * and gets no column list, as in {@code SCRIPT}.
     */
    @NotNull
    private static String makeViewDDL(
        @NotNull JDBCSession session,
        @NotNull GenericView view,
        @NotNull String query,
        @Nullable String remarks
    ) throws SQLException {
        GenericDataSource dataSource = view.getDataSource();
        List<String> columns = new ArrayList<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=? AND TABLE_NAME=? ORDER BY ORDINAL_POSITION")) {
            dbStat.setString(1, view.getContainer().getName());
            dbStat.setString(2, view.getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    columns.add(DBUtils.getQuotedIdentifier(dataSource, dbResult.getString(1)));
                }
            }
        }
        StringBuilder ddl = new StringBuilder("CREATE FORCE VIEW ").append(view.getFullyQualifiedName(DBPEvaluationContext.DDL));
        if (CommonUtils.isNotEmpty(remarks)) {
            ddl.append(" COMMENT ").append(SQLUtils.quoteString(view, remarks));
        }
        if (!columns.isEmpty()) {
            ddl.append('(').append(String.join(", ", columns)).append(')');
        }
        return ddl.append(" AS\n").append(query).toString();
    }

    /**
     * True if H2 made the index for a constraint (primary key, unique key, foreign key; {@code IS_GENERATED}, 1.x and 2.x).
     * The constraint makes it again when it is created, so a {@code CREATE INDEX} of it fails with "Index ... already
     * exists", or makes a second index when H2 names the constraint's own index differently. H2's {@code SCRIPT} leaves
     * these indexes out. An index without a row (dropped since the list was read) is not one.
     */
    public static boolean isConstraintIndex(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableIndex index) throws DBException {
        return readConstraintIndexNames(monitor, index.getTable()).contains(index.getName());
    }

    @NotNull
    @Override
    public Set<String> getConstraintIndexNames(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase table) throws DBException {
        return readConstraintIndexNames(monitor, table);
    }

    @NotNull
    private static Set<String> readConstraintIndexNames(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase table) throws DBException {
        Set<String> names = new HashSet<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, table, "Read H2 index origin")) {
            // H2 1.x has a row per index column, all with the same IS_GENERATED
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT INDEX_NAME, IS_GENERATED FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_SCHEMA=? AND TABLE_NAME=?")) {
                dbStat.setString(1, table.getContainer().getName());
                dbStat.setString(2, table.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        if (dbResult.getBoolean(2)) {
                            names.add(dbResult.getString(1));
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, table.getDataSource());
        }
        return names;
    }

    @Override
    public JDBCStatement prepareUniqueConstraintsLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, @Nullable GenericTableBase forParent) throws SQLException, DBException {
        if (!owner.getDataSource().isServerVersionAtLeast(2, 0)) {
            JDBCPreparedStatement dbStat;
            dbStat = session.prepareStatement("SELECT c.*, c.CONSTRAINT_NAME AS PK_NAME FROM INFORMATION_SCHEMA.\"CONSTRAINTS\" c \n" +
                "WHERE c.CONSTRAINT_TYPE <> 'REFERENTIAL' AND c.CONSTRAINT_SCHEMA = ? "
                + (forParent != null ? "AND c.TABLE_NAME = ?" : ""));
            dbStat.setString(1, owner.getName());
            if (forParent != null) {
                dbStat.setString(2, forParent.getName());
            }
            return dbStat;
        } else {
            JDBCPreparedStatement dbStat;
            String tableCondition = forParent != null ? " AND tc.TABLE_NAME = ?" : "";
            // CONSTRAINT_COLUMN_USAGE has the columns of a CHECK, but no order. The order of a key's columns is in KEY_COLUMN_USAGE.
            // Apart, as each join of these views reads all constraints again for every row
            dbStat = session.prepareStatement(
                "SELECT tc.*, tc.CONSTRAINT_NAME AS PK_NAME, kcu.COLUMN_NAME, kcu.ORDINAL_POSITION AS KEY_SEQ, NULL AS CHECK_EXPRESSION\n" +
                "FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc LEFT JOIN\n" +
                "INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu ON tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME\n" +
                "WHERE tc.CONSTRAINT_TYPE IN ('PRIMARY KEY', 'UNIQUE') AND tc.CONSTRAINT_SCHEMA = ?" + tableCondition + "\n" +
                "UNION ALL\n" +
                "SELECT tc.*, tc.CONSTRAINT_NAME, ccu.COLUMN_NAME, 0, cc.CHECK_CLAUSE\n" +
                "FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc LEFT JOIN\n" +
                "INFORMATION_SCHEMA.CONSTRAINT_COLUMN_USAGE ccu ON tc.CONSTRAINT_SCHEMA = ccu.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME = ccu.CONSTRAINT_NAME\n" +
                "LEFT JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc ON tc.CONSTRAINT_SCHEMA = cc.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME = cc.CONSTRAINT_NAME\n" +
                "WHERE tc.CONSTRAINT_TYPE NOT IN ('REFERENTIAL', 'FOREIGN KEY', 'PRIMARY KEY', 'UNIQUE') AND tc.CONSTRAINT_SCHEMA = ?" + tableCondition);
            int index = 1;
            for (int part = 0; part < 2; part++) {
                dbStat.setString(index++, owner.getName());
                if (forParent != null) {
                    dbStat.setString(index++, forParent.getName());
                }
            }
            return dbStat;
        }
    }

    @Override
    public DBSEntityConstraintType getUniqueConstraintType(@NotNull JDBCResultSet dbResult) throws DBException, SQLException {
        String type = JDBCUtils.safeGetString(dbResult, "CONSTRAINT_TYPE");
        if (CommonUtils.isNotEmpty(type)) {
            if ("UNIQUE".equals(type)) {
                return DBSEntityConstraintType.UNIQUE_KEY;
            }
            if ("CHECK".equals(type)) {
                return DBSEntityConstraintType.CHECK;
            }
            return DBSEntityConstraintType.PRIMARY_KEY;
        }
        return super.getUniqueConstraintType(dbResult);
    }

    @NotNull
    @Override
    public GenericUniqueKey createConstraintImpl(@NotNull GenericTableBase table, String constraintName, DBSEntityConstraintType constraintType, JDBCResultSet dbResult, boolean persisted) {
        if (dbResult != null) {
            String description = JDBCUtils.safeGetString(dbResult, "REMARKS");
            String checkExpression = JDBCUtils.safeGetString(dbResult, "CHECK_EXPRESSION");
            return new H2Constraint(table, constraintName, description, constraintType, persisted, checkExpression);
        }
        return new H2Constraint(table, constraintName, null, constraintType, persisted, null);
    }

    @Nullable
    @Override
    public GenericTableConstraintColumn[] createConstraintColumnsImpl(@NotNull JDBCSession session, @NotNull GenericTableBase parent, @NotNull
    GenericUniqueKey object, GenericMetaObject pkObject, JDBCResultSet dbResult) throws DBException {
        GenericDataSource dataSource = parent.getDataSource();
        if (!dataSource.isServerVersionAtLeast(2, 0) && dbResult != null) { // H2 Version 2 has COLUMN_NAME and works fine
            List<GenericTableConstraintColumn> constraintColumns = new ArrayList<>();
            String columnList = JDBCUtils.safeGetString(dbResult, "COLUMN_LIST");
            List<? extends GenericTableColumn> attributes = parent.getAttributes(dbResult.getSession().getProgressMonitor());
            if (CommonUtils.isNotEmpty(columnList) && !CommonUtils.isEmpty(attributes)) {
                if (columnList.contains(",")) {
                    // We have a few columns in the key. Let's find them all.
                    String[] strings = columnList.split(",");
                    for (String columnName : strings) {
                        findConstraintColumns(object, dataSource, constraintColumns, columnName, attributes);
                    }
                    if (constraintColumns.size() != strings.length && object.getConstraintType().isUnique()) {
                        // Not all found (a name can have a comma)
                        return null;
                    }
                } else {
                    // It can be only one key column
                    findConstraintColumns(object, dataSource, constraintColumns, columnList, attributes);
                }
            }
            return ArrayUtils.toArray(GenericTableConstraintColumn.class, constraintColumns);
        }
        return super.createConstraintColumnsImpl(session, parent, object, pkObject, dbResult);
    }

    private void findConstraintColumns(GenericUniqueKey object, GenericDataSource dataSource, List<GenericTableConstraintColumn> constraintColumns, String columnList, List<? extends GenericTableColumn> attributes) {
        Optional<? extends GenericTableColumn> match = attributes.stream().filter(item -> DBUtils.getUnQuotedIdentifier(dataSource, item.getName()).equals(columnList)).findFirst();
        if (match.isPresent()) {
            GenericTableColumn tableColumn = match.get();
            constraintColumns.add(new GenericTableConstraintColumn(object, tableColumn, constraintColumns.size()));
        }
    }

    @Override
    public boolean supportsCheckConstraints() {
        return true;
    }

    @Override
    public boolean supportsUniqueKeys() {
        return true;
    }

    @Override
    public boolean supportsSequences(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @Override
    public JDBCStatement prepareSequencesLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer container)
        throws SQLException {
        JDBCPreparedStatement statement = session.prepareStatement(
            "SELECT * FROM INFORMATION_SCHEMA.SEQUENCES WHERE SEQUENCE_SCHEMA=?");
        statement.setString(1, container.getSchema().getName());
        return statement;
    }

    @Override
    public GenericSequence createSequenceImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @NotNull JDBCResultSet dbResult) {
        String name = JDBCUtils.safeGetString(dbResult, "SEQUENCE_NAME");
        if (CommonUtils.isEmpty(name)) {
            return null;
        }
        String description = JDBCUtils.safeGetString(dbResult, "REMARKS");
        boolean isVersion2 = container.getDataSource().isServerVersionAtLeast(2, 0);

        // Some columns are changed in H2 version 2 and some new columns added
        return new H2Sequence(
            container,
            name,
            description,
            isVersion2 ? JDBCUtils.safeGetLong(dbResult, "BASE_VALUE") : JDBCUtils.safeGetLong(dbResult, "CURRENT_VALUE"),
            isVersion2 ? JDBCUtils.safeGetLong(dbResult, "MINIMUM_VALUE") : JDBCUtils.safeGetLong(dbResult, "MIN_VALUE"),
            isVersion2 ? JDBCUtils.safeGetLong(dbResult, "MAXIMUM_VALUE") : JDBCUtils.safeGetLong(dbResult, "MAX_VALUE"),
            JDBCUtils.safeGetLong(dbResult, "INCREMENT"),
            dbResult
        );
    }

    @Override
    public String getAutoIncrementClause(GenericTableColumn column) {
        return "AUTO_INCREMENT";
/*
        if (!column.isPersisted()) {
            return "AUTO_INCREMENT";
        } else {
            // For existing columns auto-increment will in DEFAULT clause
            return null;
        }
*/
    }

    @Override
    public boolean isTableCommentEditable() {
        return true;
    }

    @Override
    public boolean isTableColumnCommentEditable() {
        return true;
    }

    @Override
    public void loadProcedures(@NotNull DBRProgressMonitor monitor, @NotNull GenericObjectContainer container) throws DBException {
        boolean new2H2 = container.getDataSource().isServerVersionAtLeast(2, 0);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load functions aliases")) {
            try (JDBCPreparedStatement dbStat = prepareRoutinesStatement(session, container, null)) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.nextRow()) {
                        String aliasName = JDBCUtils.safeGetString(dbResult, new2H2 ? "ROUTINE_NAME" : "ALIAS_NAME");
                        if (CommonUtils.isEmpty(aliasName)) {
                            continue;
                        }
                        String description = JDBCUtils.safeGetString(dbResult, "REMARKS");
                        DBSProcedureType type = DBSProcedureType.PROCEDURE;
                        GenericFunctionResultType resultType = null;
                        if (new2H2) {
                            String routineType = JDBCUtils.safeGetString(dbResult, "ROUTINE_TYPE");
                            if ("FUNCTION".equals(routineType)) {
                                type = DBSProcedureType.FUNCTION;
                                resultType = GenericFunctionResultType.UNKNOWN;
                            }
                        } else {
                            int procType = JDBCUtils.safeGetInt(dbResult, "RETURNS_RESULT");
                            if (procType == 2) {
                                type = DBSProcedureType.FUNCTION;
                                resultType = GenericFunctionResultType.UNKNOWN;
                            }
                        }
                        H2RoutineAlias routineAlias = new H2RoutineAlias(container, aliasName, description, type, resultType, dbResult);
                        container.addProcedure(routineAlias);
                    }
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, container.getDataSource());
            }
        }
    }

    /**
     * The routine rows of the schema ({@code INFORMATION_SCHEMA.ROUTINES} in H2 2.x, {@code FUNCTION_ALIASES} in 1.x), or of one
     * routine: the list and a routine's re-read of its definition ({@link H2RoutineAlias}) read the same row.
     */
    @NotNull
    static JDBCPreparedStatement prepareRoutinesStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container,
        @Nullable String routineName
    ) throws SQLException {
        String sql;
        if (container.getDataSource().isServerVersionAtLeast(2, 0)) {
            sql = "SELECT * FROM INFORMATION_SCHEMA.ROUTINES WHERE ROUTINE_SCHEMA = ?" + (routineName != null ? " AND ROUTINE_NAME = ?" : "");
        } else {
            sql = "SELECT * FROM INFORMATION_SCHEMA.FUNCTION_ALIASES WHERE ALIAS_SCHEMA = ?" + (routineName != null ? " AND ALIAS_NAME = ?" : "");
        }
        JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, container.getName());
        if (routineName != null) {
            dbStat.setString(2, routineName);
        }
        return dbStat;
    }

    @Nullable
    @Override
    public DBCQueryPlanner getQueryPlanner(@NotNull GenericDataSource dataSource) {
        return new H2QueryPlanner((H2DataSource) dataSource);
    }

}
