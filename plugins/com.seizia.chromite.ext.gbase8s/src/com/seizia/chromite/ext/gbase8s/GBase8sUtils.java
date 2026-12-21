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

package com.seizia.chromite.ext.gbase8s;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTrigger;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * @author Chao Tian
 *
 * 설계: 루틴 원본은 루틴 하나의 {@code procid}로 읽는다. 어느 행이 그 루틴의 것인지는 메타 모델이 정한다
 * ({@code GBase8sMetaModel.getProcedureDDL}).
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 루틴 원본을 이름 대신 {@code procid}로 읽음. 겹쳐 쓴 루틴의 원본이 이어 붙어 보였다 (결함 661,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 */
public class GBase8sUtils {

    static final Log log = Log.getLog(GBase8sUtils.class);

    public static List<String> getSource(DBRProgressMonitor monitor, String sqlStatement, String dbObjectName,
            GenericDataSource datasource) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, datasource, "Load source code")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sqlStatement)) {
                List<String> result = new ArrayList<>();
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    boolean firstPart = true;
                    while (dbResult.nextRow()) {
                        String procBodyPart = dbResult.getString(1);
                        if (procBodyPart.startsWith("create") && !firstPart) {
                            procBodyPart = "\n" + procBodyPart;
                        }
                        firstPart = false;
                        result.add(procBodyPart);
                    }
                }
                return result;
            }
        } catch (Exception e) {
            throw new DBException("Can't read source code of '" + dbObjectName + "'", e);
        }
    }

    public static boolean isOracleSqlMode(@NotNull DBPDataSourceContainer container) {
        return isSqlMode(container, GBase8sConstants.JDBC_SQL_MODE_ORACLE);
    }

    public static boolean isMySQLSqlMode(@NotNull DBPDataSourceContainer container) {
        return isSqlMode(container, GBase8sConstants.JDBC_SQL_MODE_MYSQL);
    }

    private static boolean isSqlMode(@NotNull DBPDataSourceContainer container, @NotNull String expectedSqlMode) {
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        String sqlMode = getSqlModeValue(configuration.getProperties());
        if (sqlMode != null) {
            return expectedSqlMode.equalsIgnoreCase(sqlMode);
        }
        return expectedSqlMode.equalsIgnoreCase(getSqlModeValue(container.getDriver().getConnectionProperties()));
    }

    @Nullable
    private static String getSqlModeValue(@Nullable Map<String, ?> properties) {
        if (properties == null || properties.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, ?> entry : properties.entrySet()) {
            if (GBase8sConstants.JDBC_SQL_MODE.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue() != null ? entry.getValue().toString().trim() : null;
            }
        }
        return null;
    }

    public static String listToString(List<String> value, String delimiter) {
        StringBuilder sbResult = new StringBuilder();
        for (String o : value) {
            // NOT APPLY .TRIM IN 'O' VARIABLE, PROBLEM TO RENDERIZE PROCEDURE BECAUSE LINE
            // DELIMITED CRLF and LF generate 'Syntax error'
            sbResult.append(o);
            if (delimiter != null && !delimiter.isEmpty())
                sbResult.append(delimiter);
        }
        return sbResult.toString();
    }

    /**
     * The text of one routine, by its {@code procid}: the routine name alone has the bodies of every routine of an
     * overloaded name.
     */
    public static String getProcedureSource(DBRProgressMonitor monitor, GenericProcedure procedure, long procId) throws DBException {
        String sqlProcedure = String.format(
                "select data " + "from sysprocbody "
                        + "where datakey='T' and procid = %d " + "order by seqno",
                procId);
        return listToString(getSource(monitor, sqlProcedure, procedure.getName(), procedure.getDataSource()), null);
    }

    public static String getViewDDL(DBRProgressMonitor monitor, GenericTableBase view) throws DBException {
        String sqlView = String.format("select v.viewtext " + "from sysviews v "
                + "join systables s on s.tabid = v.tabid " + "where s.tabname = '%s'", view.getName());
        return listToString(getSource(monitor, sqlView, view.getName(), view.getDataSource()), null);
    }

    // Triggers
    public static String getTriggerDDL(DBRProgressMonitor monitor, GenericTableBase table) throws DBException {
        String sqlTrigger = String.format("select tb.data " + "from systables ta "
                + "join systriggers tr on tr.tabid = ta.tabid " + "join systrigbody tb on tb.trigid = tr.trigid "
                + "where ta.tabname = '%s' and ta.tabtype='T' " + "and tb.datakey IN ('A', 'D') "
                + "order by tr.trigname, datakey desc, seqno ", table.getName());
        return listToString(getSource(monitor, sqlTrigger, table.getName(), table.getDataSource()), "\n");
        // systriggers.event:
        // D = Delete trigger, I = Insert, U = Update trigger,S = Select,
        // d = INSTEAD OF Delete, i = INSTEAD OF Insert,u = INSTEAD OF Update
    }

    public static String getTriggerDDL(DBRProgressMonitor monitor, GenericTrigger trigger) throws DBException {
        assert trigger.getTable() != null;
        String sqlTrigger = String.format(
                "select tb.data from systables ta " + "join systriggers tr on tr.tabid = ta.tabid "
                        + "join systrigbody tb on tb.trigid = tr.trigid "
                        + "where ta.tabname = '%s' and ta.tabtype='T' " + "and tb.datakey IN ('A', 'D') "
                        + "and tr.trigname = '%s'" + "order by tr.trigname, datakey desc, seqno ",
                trigger.getTable().getName(), trigger.getName());
        return listToString(getSource(monitor, sqlTrigger, trigger.getName(), trigger.getDataSource()), "\n");
    }

}
