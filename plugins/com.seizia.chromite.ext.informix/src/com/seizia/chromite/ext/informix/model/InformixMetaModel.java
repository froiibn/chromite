/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.informix.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.informix.InformixUtils;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * InformixDataSource
 *
 * 설계: Informix는 한 데이터베이스에 같은 이름의 루틴을 인수 형식으로 갈라 둘 수 있다. 특정 이름은 루틴을 만들 때 준 것만 있다. 그래서
 * 겹쳐 쓴 이름을 알리고({@link #supportsOverloadedProcedureNames}) DROP은 서버가 그 루틴에 둔 인수 형식으로 루틴 하나를 가리킨다
 * ({@code sysprocedures.paramtypes}, {@link #getProcedureSignature}). 같은 이름의 행 가운데 그 루틴의 것은 특정 이름으로 고르고, 특정
 * 이름이 없으면 행이 하나일 때만 쓴다. 드라이버가 알려 주는 매개변수는 특정 이름이 없으면 같은 이름의 다른 루틴 것과 가를 수 없어 쓰지
 * 않는다. 루틴 원본({@link #getProcedureDDL})도 같은 방법으로 고른 행의 {@code procid}로 {@code sysprocbody}를 읽는다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 루틴을 서버의 인수 형식으로 지움. 겹쳐 쓴 루틴 하나를 지우는 글이 이름뿐이라 서버가 거절했다 (결함 657,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 지우기")
 * - 2026-12-21 Chromite: 루틴 원본을 그 루틴의 {@code procid}로 읽음. 이름으로 읽어 겹쳐 쓴 루틴(다른 소유자의 같은 이름 루틴도)의 원본이
 *   모두 이어 붙어 보였다 (결함 661, docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 */
public class InformixMetaModel extends GenericMetaModel
{
    private static final Log log = Log.getLog(InformixMetaModel.class);

    public InformixMetaModel() {
        super();
    }

    public String getViewDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericView sourceObject,
        @NotNull Map<String, Object> options) throws DBException {
        return InformixUtils.getViewSource(monitor, sourceObject);
    }

    /**
     * The body of the routine's own {@code sysprocedures} row, the row chosen by the routine's specific name
     * ({@link #getCatalogProcedureRow}): the routine name alone has a row for each routine of an overloaded name.
     */
    @Override
    public String getProcedureDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure sourceObject) throws DBException {
        String[] row = getCatalogProcedureRow(monitor, sourceObject, readSysProcedureRows(monitor, sourceObject, "procid"));
        return InformixUtils.getProcedureSource(monitor, sourceObject, Long.parseLong(row[1].trim()));
    }

    /**
     * Routines of one name differ by their argument types: a bare name is refused while the name is overloaded.
     */
    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    /**
     * The routine with the argument types the server keeps for it ({@code paramtypes} of its {@code sysprocedures} row), the
     * row chosen by the routine's specific name ({@link #getCatalogProcedureSignature}).
     */
    @NotNull
    @Override
    public String getProcedureSignature(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        return getCatalogProcedureSignature(monitor, procedure, readSysProcedureRows(monitor, procedure, "paramtypes::LVARCHAR"));
    }

    /**
     * The {@code sysprocedures} rows of the routine's owner and name ({@link #readCatalogProcedureRows}): {specific name, the
     * column}.
     */
    @NotNull
    private static List<String[]> readSysProcedureRows(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericProcedure procedure,
        @NotNull String column
    ) throws DBException {
        return readCatalogProcedureRows(monitor, procedure,
            "SELECT specificname, " + column + " FROM sysprocedures WHERE procname=?" +
                (procedure.getSchema() == null ? "" : " AND owner=?"));
    }
    
    @Override
    public String getTableDDL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTableBase sourceObject,
        @NotNull Map<String, Object> options) throws DBException {
    	String tableDDL = super.getTableDDL(monitor, sourceObject, options);
    	// Triggers, Serials
    	// 
    	return tableDDL + InformixUtils.getTriggerDDL(monitor, sourceObject);
    }

    @Override
    public boolean supportsTriggers(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableTriggersLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @Nullable GenericTableBase table) throws SQLException {
        String query = "SELECT T1.trigname as TRIGGER_NAME, T1.*, T2.tabname AS OWNER FROM informix.systriggers AS T1, informix.systables AS T2 \n" +
                        "WHERE T2.tabid = T1.tabid " + (table != null ? "AND T2.tabname = ?" : "");

        JDBCPreparedStatement dbStat = session.prepareStatement(query);
        if (table != null) {
            dbStat.setString(1, table.getName());
        }

        return dbStat;
    }

    @NotNull
    @Override
    public GenericTableTrigger createTableTriggerImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @NotNull GenericTableBase genericTableBase, String triggerName, @NotNull JDBCResultSet resultSet) {
        if (CommonUtils.isEmpty(triggerName)) {
            triggerName = JDBCUtils.safeGetString(resultSet, "TRIGGER_NAME");
        }
        if (triggerName == null) {
            return null;
        }
        triggerName = triggerName.trim();
        return new InformixTrigger(genericTableBase, triggerName, resultSet);
    }

    @Override
    public List<InformixTrigger> loadTriggers(@NotNull DBRProgressMonitor monitor, @NotNull GenericStructContainer container, @Nullable GenericTableBase table) throws DBException {
        assert table != null;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Read triggers")) {
            String query =
                "SELECT T1.trigname \n" +
                "FROM informix.systriggers AS T1, informix.systables AS T2 \n" +
                "WHERE T2.tabid = T1.tabid AND T2.tabname = ?";

            try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
                dbStat.setString(1, table.getName());
                List<InformixTrigger> result = new ArrayList<>();

                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String name = JDBCUtils.safeGetString(dbResult, 1);
                        if (name == null) {
                            continue;
                        }
                        name = name.trim();
                        InformixTrigger trigger = new InformixTrigger(table, name, dbResult);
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
    public boolean supportsTableDDLSplit(@NotNull GenericTableBase sourceObject) {
        return false;
    }

    @Override
    public boolean supportNestedForeignKeys() {
        return false;
    }

    @Override
    public boolean isFKConstraintWordDuplicated() {
        return true;
    }

    @Override
    public String generateOnDeleteFK(@NotNull DBSForeignKeyModifyRule deleteRule) {
        if (deleteRule != null && deleteRule.getId().equals("CASCADE")) {
            return "ON DELETE CASCADE";
        }
        return null;
    }

    @Override
    public String generateOnUpdateFK(@NotNull DBSForeignKeyModifyRule updateRule) {
        return null;
    }

    @Override
    public String getTriggerDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTrigger trigger) throws DBException {
        return InformixUtils.getTriggerDDL(monitor, trigger);
    }

    @Override
    public boolean hasFunctionSupport() {
        return false;
    }

    @Override
    public boolean isTrimObjectNames() {
        // Some old drivers can return object names with spaces around. And we can't create names with spaces. So let's trim them.
        return true;
    }
}