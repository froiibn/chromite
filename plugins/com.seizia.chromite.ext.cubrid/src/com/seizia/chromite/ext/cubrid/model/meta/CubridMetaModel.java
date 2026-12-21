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
package com.seizia.chromite.ext.cubrid.model.meta;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.ext.cubrid.CubridConstants;
import com.seizia.chromite.ext.cubrid.model.*;
import com.seizia.chromite.ext.cubrid.model.plan.CubridQueryPlanner;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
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
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.format.SQLFormatUtils;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The CUBRID metadata model: reads the schema objects from CUBRID's catalog views.
 *
 * 설계: 11.2부터(다중 스키마, {@link CubridDataSource#getSupportMultiSchema}) 클래스와 트리거 이름은 소유자 안에서만 하나다. 그래서 이름으로
 * 다른 카탈로그 행을 잇는 질의는 그 버전부터 소유자도 함께 비교한다. 11.2 전에는 이름이 데이터베이스 안에서 하나이고 뷰에 소유자 열이 없는
 * 곳이 있어 이름만 쓴다.
 * 스키마는 CUBRID 사용자라서 사용자 목록({@code db_user})을 읽지 못하면 {@link DBDatabaseException}으로 멈추고, 스키마를 선택 사항으로 두지
 * 않아({@link #isSchemasOptional}) 연결이 서버의 오류로 실패한다. 빈 목록을 돌려주면 사용자도 개체도 없는 데이터베이스로 보여서다.
 * 뷰 정의({@link #getViewDDL})도 읽지 못하면 자리 글을 정의로 돌려주지 않고 오류로 멈춘다. 자리 글은 뷰의 정의 필드에 남아 정의처럼 보인다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 테이블 목록의 분할 클래스 제외와 테이블 트리거 질의가 11.2부터 소유자도 비교함. 다른 소유자의 분할 클래스와 이름이
 *   같은 테이블이 목록에서 빠지고, 다른 소유자의 같은 이름 테이블에 걸린 트리거가 이 테이블의 트리거로 보일 수 있었다 (결함 629,
 *   docs/chromite/model-fixes.md "CUBRID 카탈로그 질의의 소유자와 순서")
 * - 2026-12-22 Chromite: 사용자 목록 읽기 실패를 던지고 스키마를 선택 사항에서 뺌. 기록만 남기고 빈 목록을 돌려주어 사용자가 없는 것으로
 *   보이던 것을 고침 (결함 686, docs/chromite/model-fixes.md "CUBRID 스키마 목록 읽기 실패")
 * - 2026-12-22 Chromite: 뷰 정의 읽기 오류를 던지고 행이 없으면 "definition not found" 오류. 오류를 기록만 하고
 *   {@code -- View definition not available}을 정의로 돌려주던 것을 고침 (결함 689, docs/chromite/model-fixes.md "CUBRID 읽기 실패의 나머지 넷")
 */
public class CubridMetaModel extends GenericMetaModel implements DBCQueryTransformProvider {

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBPDataSourceContainer container) throws DBException {
        return new CubridDataSource(monitor, container, this);
    }

    @Nullable
    public String getTableOrViewName(@Nullable GenericTableBase base) {
        if (base != null) {
            if (base.isView()) {
                return ((CubridView) base).getUniqueName();
            } else {
                return ((CubridTable) base).getUniqueName();
            }
        }
        return null;
    }

    @Nullable
    @Override
    public List<GenericSchema> loadSchemas(
        @NotNull JDBCSession session,
        @NotNull GenericDataSource dataSource,
        @Nullable GenericCatalog catalog) throws DBException {
        List<GenericSchema> users = new ArrayList<>();
        String sql = "select * from db_user";
        sql = ((CubridDataSource) dataSource).wrapShardQuery(sql);
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            dbStat.executeStatement();
            try (JDBCResultSet dbResult = dbStat.getResultSet()) {
                while (dbResult.next()) {
                    String name = JDBCUtils.safeGetStringTrimmed(dbResult, CubridConstants.NAME);
                    String description = JDBCUtils.safeGetStringTrimmed(dbResult, CubridConstants.COMMENT);
                    CubridUser user = new CubridUser(dataSource, name, description);
                    users.add(user);
	            }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
        return users;
    }

    /**
     * CUBRID's schemas are its users and hold every object, so a failed read of {@code db_user} must stop the connection
     * with the server's error. Optional schemas would let {@code GenericDataSource.initialize} log the error and go on
     * with no schema list, which shows an empty tree as if the database had no users.
     */
    @Override
    public boolean isSchemasOptional() {
        return false;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase object,
            @Nullable String objectName)
            throws SQLException {
        // From 11.2 a class name is unique only within its owner: a partition of another owner must not hide a table
        boolean multiSchema = ((CubridDataSource) owner.getDataSource()).getSupportMultiSchema();
        String sql = "select a.*,a.class_name as TABLE_NAME, case when class_type = 'CLASS' then 'TABLE'\r\n"
                + " when class_type = 'VCLASS' then 'VIEW' end as TABLE_TYPE,\r\n"
                + " a.comment as REMARKS, b.current_val from db_class a LEFT JOIN\r\n"
                + " (select class_name, current_val from db_serial where owner.name = ?\r\n"
                + " group by class_name) b on a.class_name = b.class_name\r\n"
                + " left join db_partition p on a.class_name = p.partition_class_name\r\n"
                + (multiSchema ? " and a.owner_name = p.owner_name\r\n" : "")
                + " where a.owner_name = ? and p.partition_class_name is null";
        sql = ((CubridDataSource) owner.getDataSource()).wrapShardQuery(sql);
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, owner.getName());
        dbStat.setString(2, owner.getName());
        return dbStat;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableColumnLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase forTable)
            throws SQLException {
        boolean multiSchema = forTable != null && ((CubridDataSource) forTable.getDataSource()).getSupportMultiSchema();
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT a.*, a.def_order + 1 AS ref_order, i.is_foreign_key "
                + "FROM db_attribute a LEFT JOIN (SELECT k.key_attr_name AS attr_name, "
                + "i.class_name, i.is_foreign_key "
                + (multiSchema ? ", i.owner_name " : "")
                + "FROM db_index i JOIN db_index_key k ON i.class_name = k.class_name "
                + "AND i.index_name = k.index_name WHERE i.is_foreign_key = 'YES') i ON "
                + "a.class_name = i.class_name AND a.attr_name = i.attr_name "
                + (multiSchema ? "AND a.owner_name = i.owner_name " : ""));
        if (forTable != null) {
            sql.append("WHERE a.class_name = ? ");
            if (multiSchema) {
                sql.append("AND a.owner_name = ? ");
            }
        }
        sql.append("ORDER BY def_order");
        ((CubridDataSource) owner.getDataSource()).wrapShardQuery(sql);
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
        if (forTable != null) {
            dbStat.setString(1, forTable.getName());
            if (multiSchema) {
                dbStat.setString(2, owner.getName());
            }
        }
        return dbStat;
    }

    @NotNull
    @Override
    public boolean supportsUniqueKeys() {
        return true;
    }

    @NotNull
    @Override
    public JDBCStatement prepareUniqueConstraintsLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase forTable)
            throws SQLException, DBException {
        CubridTable table = (CubridTable) forTable;
        String sql = "select *, t1.index_name as PK_NAME from db_index t1 join db_index_key t2 \n"
                + "on t1.index_name = t2.index_name where is_unique = 'YES' and t1.class_name = ? and t2.class_name = ? \n"
                + (table.getDataSource().getSupportMultiSchema() ? "and t1.owner_name = ? and t2.owner_name = ?" : "");
        sql = ((CubridDataSource) owner.getDataSource()).wrapShardQuery(sql);
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, table.getName());
        dbStat.setString(2, table.getName());
        if (table.getDataSource().getSupportMultiSchema()) {
            dbStat.setString(3, table.getSchema().getName());
            dbStat.setString(4, table.getSchema().getName());
        }
        return dbStat;
    }

    @Nullable
    @Override
    public GenericTableConstraintColumn[] createConstraintColumnsImpl(
        @NotNull JDBCSession session,
        @NotNull GenericTableBase parent,
        @NotNull GenericUniqueKey object,
        @Nullable GenericMetaObject pkObject,
        @NotNull JDBCResultSet dbResult)
            throws DBException {
        String name = JDBCUtils.safeGetStringTrimmed(dbResult, "key_attr_name");
        Integer keyOrder = JDBCUtils.safeGetInteger(dbResult, "key_order") + 1;
        GenericTableColumn tableColumn = parent.getAttribute(session.getProgressMonitor(), name);
        return new GenericTableConstraintColumn[] {
              new GenericTableConstraintColumn(object, tableColumn, keyOrder) };
    }

    @NotNull
    @Override
    public DBSEntityConstraintType getUniqueConstraintType(@NotNull JDBCResultSet dbResult) throws DBException {
        String isPrimary = JDBCUtils.safeGetString(dbResult, "is_primary_key");
        if (isPrimary.equals("YES")) {
            return DBSEntityConstraintType.PRIMARY_KEY;
        } else {
            return DBSEntityConstraintType.UNIQUE_KEY;
        }
    }

    @NotNull
    @Override
    public JDBCStatement prepareForeignKeysLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer owner,
            @Nullable GenericTableBase forTable)
            throws SQLException {
        return session.getMetaData().getImportedKeys(null, null, this.getTableOrViewName(forTable)).getSourceStatement();
    }

    @Nullable
    @Override
    public GenericTableBase createTableImpl(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @NotNull GenericMetaObject tableObject,
        @NotNull JDBCResultSet dbResult) {
        String tableName = JDBCUtils.safeGetString(dbResult, JDBCConstants.TABLE_NAME);
        String tableType = JDBCUtils.safeGetStringTrimmed(dbResult, JDBCConstants.TABLE_TYPE);
        GenericTableBase table = createTableOrViewImpl(owner, tableName, tableType, dbResult);
        return table;
    }

    @NotNull
    @Override
    public GenericTableBase createTableOrViewImpl(
            @NotNull GenericStructContainer container,
            @Nullable String tableName,
            @Nullable String tableType,
            @Nullable JDBCResultSet dbResult) {
        if (tableType != null && isView(tableType)) {
            return new CubridView(container, tableName, tableType, dbResult);
        }
        return new CubridTable(container, tableName, tableType, dbResult);
    }

    @NotNull
    public boolean isTableCommentEditable() {
        return true;
    }

    @NotNull
    public boolean isTableColumnCommentEditable() {
        return true;
    }

    @NotNull
    @Override
    public JDBCStatement prepareSequencesLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer container)
            throws SQLException {
        String sql = "select *, owner.name from db_serial where owner.name = ?";
        sql = ((CubridDataSource) container.getDataSource()).wrapShardQuery(sql);
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, container.getName());
        return dbStat;
    }

    @Nullable
    @Override
    public GenericSequence createSequenceImpl(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer container,
            @NotNull JDBCResultSet dbResult)
            throws DBException {
        String name = JDBCUtils.safeGetStringTrimmed(dbResult, CubridConstants.NAME);
        return new CubridSequence(container, name, dbResult);
    }

    @NotNull
    @Override
    public JDBCStatement prepareSynonymsLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer container)
            throws SQLException {
        String sql = "select * from db_synonym where synonym_owner_name = ?";
        sql = ((CubridDataSource) container.getDataSource()).wrapShardQuery(sql);
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, container.getName());
        return dbStat;
    }

    @Nullable
    @Override
    public GenericSynonym createSynonymImpl(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer container,
            @NotNull JDBCResultSet dbResult)
            throws DBException {
        String name = JDBCUtils.safeGetStringTrimmed(dbResult, "synonym_name");
        String description = JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT);
        return new CubridSynonym(container, name, description, dbResult);
    }

    @NotNull
    @Override
    public boolean supportsDatabaseTriggers(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @NotNull
    @Override
    public boolean supportsTriggers(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableTriggersLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer container,
            @Nullable GenericTableBase table)
            throws SQLException {
        boolean supportMultiSchema = ((CubridDataSource) table.getDataSource()).getSupportMultiSchema();
        // From 11.2 another owner may have a table of the same name: its triggers are not this table's
        String sql = "select t1.*, t2.*, t1.owner.name from db_trigger as t1, db_trig as t2 \n"
                + "where t1.name = t2.trigger_name and t1.owner.name = ? and t2.target_class_name = ? \n"
                + (supportMultiSchema ? "and t1.owner.name = t2.owner_name and t2.target_owner_name = ?" : "");
        sql = ((CubridDataSource) container.getDataSource()).wrapShardQuery(sql);
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, container.getName());
        dbStat.setString(2, table.getName());
        if (supportMultiSchema) {
            dbStat.setString(3, table.getContainer().getName());
        }
        return dbStat;
    }

    @NotNull
    @Override
    public CubridTrigger createTableTriggerImpl(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer container,
        @NotNull GenericTableBase table,
        @Nullable String triggerName,
        @NotNull JDBCResultSet dbResult)
            throws DBException {
        String name = JDBCUtils.safeGetString(dbResult, CubridConstants.NAME);
        String description = JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT);
        return new CubridTrigger(container, (CubridTable) table, name, description, dbResult);
    }

    @NotNull
    @Override
    public JDBCStatement prepareContainerTriggersLoadStatement(
            @NotNull JDBCSession session,
            @NotNull GenericStructContainer container)
            throws SQLException {
        boolean supportMultiSchema = ((CubridDataSource) container.getDataSource()).getSupportMultiSchema();
        String sql = "select t1.*, t2.*, t1.owner.name from db_trigger as t1, db_trig as t2 \n"
                + "where t1.name = t2.trigger_name and t1.owner.name = ?\n"
                + (supportMultiSchema ? "and t1.owner.name = t2.owner_name" : "");
        sql = ((CubridDataSource) container.getDataSource()).wrapShardQuery(sql);
        final JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        dbStat.setString(1, container.getName());
        return dbStat;
    }

    @Nullable
    @Override
    public CubridTrigger createContainerTriggerImpl(
            @NotNull GenericStructContainer container,
            @NotNull JDBCResultSet dbResult)
            throws DBException {
        String name = JDBCUtils.safeGetString(dbResult, CubridConstants.NAME);
        String description = JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT);
        String tableName = JDBCUtils.safeGetString(dbResult, "target_class_name");
        String targerOwner = JDBCUtils.safeGetString(dbResult, "target_owner_name");
        DBRProgressMonitor monitor = dbResult.getSession().getProgressMonitor();
        CubridTable table = null;
        if (tableName != null) {
            table = (CubridTable) container.getDataSource().findTable(monitor, null, targerOwner, tableName);
        }
        return new CubridTrigger(container, table, name, description, dbResult);
    }

    @Override
    public void loadProcedures(
            @NotNull DBRProgressMonitor monitor,
            @NotNull GenericObjectContainer container)
            throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Load procedures")) {
            String sql = "select * from db_stored_procedure where owner = ?";
            sql = ((CubridDataSource) container.getDataSource()).wrapShardQuery(sql);
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
                dbStat.setString(1, container.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String procedureName = JDBCUtils.safeGetString(dbResult, "sp_name");
                        String description = JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT);
                        String type = JDBCUtils.safeGetString(dbResult, "sp_type");
                        String returnType = JDBCUtils.safeGetString(dbResult, "return_type");
                        String code = null;
                        if (((CubridDataSource) container.getDataSource()).isSupportDbmsOutputPlCsql()) {
                            code = JDBCUtils.safeGetString(dbResult, "code");
                        }
                        DBSProcedureType procedureType;
                        if (type.equalsIgnoreCase(CubridConstants.TERM_PROCEDURE)) {
                            procedureType = DBSProcedureType.PROCEDURE;
                        } else if (type.equalsIgnoreCase(CubridConstants.TERM_FUNCTION)) {
                            procedureType = DBSProcedureType.FUNCTION;
                        } else {
                            procedureType = DBSProcedureType.UNKNOWN;
                        }
                        container.addProcedure(new CubridProcedure(container, procedureName, description, procedureType, code, returnType));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBException("Load procedures failed", e);
        }
    }

    @Nullable
    @Override
    public String getViewDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericView object,
        @NotNull Map<String, Object> options) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, object, "Load view ddl")) {
            String sql = String.format("show create view %s", object.getFullyQualifiedName(DBPEvaluationContext.DDL));
            sql = ((CubridDataSource) object.getDataSource()).wrapShardQuery(sql);
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    List<String> ddlFragments = new ArrayList<>();
                    String viewName = null;
                    while (dbResult.next()) {
                        viewName = JDBCUtils.safeGetStringTrimmed(dbResult, "View");
                        String ddlFragment = JDBCUtils.safeGetStringTrimmed(dbResult, "Create View");
                        if (CommonUtils.isNotEmpty(ddlFragment)) {
                            ddlFragments.add(ddlFragment.trim());
                        }
                    }
                    if (CommonUtils.isEmpty(viewName) || CommonUtils.isEmpty(ddlFragments)) {
                        throw new DBException("View " + object.getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
                    }
                    String ddl = "create or replace view " + object.getFullyQualifiedName(DBPEvaluationContext.DDL) + " as " + String.join(" union all ", ddlFragments);
                    return SQLFormatUtils.formatSQL(object.getDataSource(), ddl);
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, object.getDataSource());
        }
    }

    @Nullable
    @Override
    public DBCQueryPlanner getQueryPlanner(@NotNull GenericDataSource dataSource) {
        return new CubridQueryPlanner((CubridDataSource) dataSource);
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return new QueryTransformerLimitCubrid();
        }
        return null;
    }
}
