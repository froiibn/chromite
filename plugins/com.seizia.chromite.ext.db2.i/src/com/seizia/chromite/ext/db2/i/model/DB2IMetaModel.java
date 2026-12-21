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
package com.seizia.chromite.ext.db2.i.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.format.SQLFormatUtils;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.Map;

/**
 * DB2IMetaModel
 *
 * 설계: Db2 for i는 한 스키마에 같은 이름의 함수(인수 형식이 다른)와 프로시저(인수 수가 다른)를 둘 수 있고, 루틴마다 특정 이름이 있다(주지
 * 않으면 서버가 정한다). 그래서 겹쳐 쓴 이름을 알리고({@link #supportsOverloadedProcedureNames}) DROP은 특정 이름으로 루틴 하나를
 * 가리킨다({@code DROP SPECIFIC FUNCTION s.specific}, {@link #getProcedureDropTarget}). 인수 형식 글은 길이·정밀도를 서버와 똑같이 써야
 * 해서 쓰지 않는다.
 * 다만 특정 이름이 루틴 이름과 같고 그 이름의 다른 루틴이 목록에 없으면 이름으로 가리킨다. 드라이버가 특정 이름을 주지 않았으면 목록이
 * 그 자리에 루틴 이름을 두고, 서버가 정한 특정 이름은 다를 수 있다({@code getSpecificProcedureDropTarget}).
 * 루틴 원본({@link #getProcedureDDL})도 같은 특정 이름으로 {@code QSYS2.SYSROUTINES}의 행 하나를 읽는다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 루틴을 특정 이름으로 지움. 겹쳐 쓴 루틴 하나를 지우는 글이 이름뿐이라 서버가 거절했다 (결함 657,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 지우기")
 * - 2026-12-21 Chromite: 루틴 원본을 특정 이름으로 읽음. 이름으로 읽어 겹쳐 쓴 루틴이 모두 첫 행의 정의를 보였다 (결함 661,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 */
public class DB2IMetaModel extends GenericMetaModel
{
    private static final Log log = Log.getLog(DB2IMetaModel.class);

    public DB2IMetaModel() {
        super();
    }

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new DB2IDataSource(monitor, container, this);
    }

    @Override
    public boolean isSystemSchema(GenericSchema schema) {
        String schemaName = schema.getName();
        return "QSYS".equals(schemaName) || "QSYS2".equals(schemaName) || "SYSIBM".equals(schemaName) || "SYSPROC".equals(schemaName) || "SYSTOOLS".equals(schemaName);
    }

    @NotNull
    @Override
    public GenericTableBase createTableOrViewImpl(@NotNull GenericStructContainer container, @Nullable String tableName, @Nullable String tableType, @Nullable JDBCResultSet dbResult) {
        if (tableType != null && isView(tableType)) {
            return new GenericView(container, tableName, tableType, dbResult);
        }
        return new DB2ITable(container, tableName, tableType, dbResult);
    }

    @Override
    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        GenericDataSource dataSource = sourceObject.getDataSource();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read DB2I view source")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT VIEW_DEFINITION FROM QSYS2.SYSVIEWS " +
                    "WHERE TABLE_SCHEMA=? AND TABLE_NAME=?")) {
                dbStat.setString(1, sourceObject.getContainer().getName());
                dbStat.setString(2, sourceObject.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.nextRow()) {
                        String definition = dbResult.getString(1);
                        if (CommonUtils.isNotEmpty(definition)) {
                            definition = "CREATE VIEW " + sourceObject.getFullyQualifiedName(DBPEvaluationContext.DDL) + " AS " +  SQLFormatUtils.formatSQL(dataSource, definition);
                        } else {
                            // SYS views as example can have empty definition
                            definition = "-- View definition not available";
                        }
                        return definition;
                    }
                    return "-- DB2 i view definition not found";
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    @Override
    public JDBCStatement prepareUniqueConstraintsLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, @Nullable GenericTableBase forParent) throws SQLException {
        JDBCPreparedStatement dbStat;
        dbStat = session.prepareStatement("SELECT K.CONSTRAINT_NAME AS PK_NAME, K.TABLE_NAME, K.COLUMN_POSITION AS KEY_SEQ, K.COLUMN_NAME, tc.CONSTRAINT_TYPE, '' AS CHECK_CLAUSE FROM QSYS2.SYSKEYCST K\n" +
            "LEFT OUTER JOIN \"SYSIBM\".TABLE_CONSTRAINTS tc ON tc.CONSTRAINT_SCHEMA = K.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME = K.CONSTRAINT_NAME\n" +
            "WHERE tc.CONSTRAINT_TYPE <> 'FOREIGN KEY' AND K.CONSTRAINT_SCHEMA = ?" +
            (forParent != null ? " AND K.TABLE_NAME = ?" : "") +
            "\nUNION ALL" +
            "\nSELECT cc.CONSTRAINT_NAME AS PK_NAME, tc.TABLE_NAME, 0 as KEY_SEQ, '' as COLUMN_NAME, 'CHECK' AS CONSTRAINT_TYPE, cc.CHECK_CLAUSE FROM QSYS2.CHECK_CONSTRAINTS cc\n" +
            "LEFT OUTER JOIN \"SYSIBM\".TABLE_CONSTRAINTS tc ON tc.CONSTRAINT_SCHEMA = cc.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME = cc.CONSTRAINT_NAME\n" +
            "WHERE tc.CONSTRAINT_TYPE = 'CHECK' AND cc.CONSTRAINT_SCHEMA = ?" +
            (forParent != null ? " AND tc.TABLE_NAME = ?" : ""));
        if (forParent != null) {
            String schemaName = forParent.getSchema().getName();
            String tableName = forParent.getName();
            dbStat.setString(1, schemaName);
            dbStat.setString(2, tableName);
            dbStat.setString(3, schemaName);
            dbStat.setString(4, tableName);
        } else {
            String ownerName = owner.getName();
            dbStat.setString(1, ownerName);
            dbStat.setString(2, ownerName);
        }
        return dbStat;
    }

    @Override
    public DBSEntityConstraintType getUniqueConstraintType(@NotNull JDBCResultSet dbResult) {
        String constraintType = JDBCUtils.safeGetString(dbResult, "CONSTRAINT_TYPE");
        if ("UNIQUE".equals(constraintType)) {
            return DBSEntityConstraintType.UNIQUE_KEY;
        } else if ("CHECK".equals(constraintType)) {
            return DBSEntityConstraintType.CHECK;
        }
        return DBSEntityConstraintType.PRIMARY_KEY;
    }

    @NotNull
    @Override
    public GenericUniqueKey createConstraintImpl(@NotNull GenericTableBase table, String constraintName, DBSEntityConstraintType constraintType, JDBCResultSet dbResult, boolean persisted) {
        String checkClause = null;
        if (dbResult != null) {
            checkClause = JDBCUtils.safeGetString(dbResult, "CHECK_CLAUSE");
        }
        return new DB2IConstraint(table, constraintName, null, constraintType, persisted, checkClause);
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
    public String getProcedureDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure sourceObject) throws DBException {
        GenericDataSource dataSource = sourceObject.getDataSource();
        // The routine's own row: an overloaded name has a row for each of its routines
        String specificName = getOwnSpecificName(monitor, sourceObject);
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read DB2 for i procedure source")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT ROUTINE_DEFINITION FROM QSYS2.SYSROUTINES " +
                    "WHERE ROUTINE_SCHEMA=? AND " + (specificName == null ? "ROUTINE_NAME" : "SPECIFIC_NAME") + "=?"))
            {
                dbStat.setString(1, sourceObject.getContainer().getName());
                dbStat.setString(2, specificName == null ? sourceObject.getName() : specificName);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.nextRow()) {
                        String definition = dbResult.getString(1);
                        if (specificName == null && dbResult.nextRow()) {
                            throw new DBException("Cannot tell routine '" + sourceObject.getFullyQualifiedName(DBPEvaluationContext.UI) +
                                "' from another routine of its name that the routine list does not show");
                        }
                        if (definition != null) {
                            definition = SQLFormatUtils.formatSQL(dataSource, definition);
                        }
                        return definition;
                    }
                    return "-- DB2 i procedure definition not found";
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    /**
     * Functions of one name differ by their argument types and procedures by their number of arguments: a bare name is
     * refused while the name is overloaded.
     */
    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    /**
     * Functions and procedures by their specific names ({@code DROP SPECIFIC PROCEDURE}): every routine has one.
     */
    @NotNull
    @Override
    public String getProcedureDropTarget(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        return getSpecificProcedureDropTarget(monitor, procedure);
    }

    @Override
    public boolean supportsSequences(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @Override
    public JDBCStatement prepareSequencesLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer container) throws SQLException {
        JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT * FROM \"SYSIBM\".SEQUENCES\n" +
                "WHERE SEQUENCE_SCHEMA=? ORDER BY SEQUENCE_NAME");
        dbStat.setString(1, container.getSchema().getName());
        return dbStat;
    }

    @Override
    public GenericSequence createSequenceImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @NotNull JDBCResultSet dbResult) {
        String sequenceName = JDBCUtils.safeGetString(dbResult, "SEQUENCE_NAME");
        if (CommonUtils.isEmpty(sequenceName)) {
            return null;
        }
        return new GenericSequence(
            container,
            sequenceName,
            "",
            null,
            JDBCUtils.safeGetLong(dbResult, "MINIMUM_VALUE"),
            JDBCUtils.safeGetLong(dbResult, "MAXIMUM_VALUE"),
            JDBCUtils.safeGetLong(dbResult, "INCREMENT"));
    }

    @Override
    public boolean isTableCommentEditable() {
        return true;
    }

    @Override
    public boolean isTableColumnCommentEditable() {
        return true;
    }
}
