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
package com.seizia.chromite.ext.netezza.model;

import org.jkiss.code.NotNull;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * NetezzaMetaModel
 *
 * 설계: Netezza는 한 스키마에 같은 이름의 루틴을 인수 형식으로 갈라 둘 수 있고, DROP FUNCTION·DROP PROCEDURE는 늘 인수 목록을 받는다.
 * 그래서 겹쳐 쓴 이름을 알리고({@link #supportsOverloadedProcedureNames}) DROP은 서버가 그 루틴에 둔 서명의 인수 목록을 쓴다
 * ({@code _V_PROCEDURE.PROCEDURESIGNATURE}·{@code _V_FUNCTION.FUNCTIONSIGNATURE}, {@link #getProcedureSignature}). 루틴에 특정 이름이
 * 없어 같은 이름의 루틴이 여럿이면 어느 것인지 알 수 없어 오류다.
 * 루틴 원본({@link #getProcedureDDL})도 DROP과 같은 규칙으로 고른 {@code _V_PROCEDURE} 행 하나를 그 서명으로 읽는다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 루틴을 서버의 서명으로 지움. 지우는 글이 이름뿐이라 서버가 거절했다 (결함 657,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 지우기")
 * - 2026-12-21 Chromite: 루틴 원본을 DROP과 같이 고른 행의 서명으로 읽음. 이름으로 읽어 첫 행을 써서 겹쳐 쓴 루틴이 모두 첫 루틴의
 *   원본을 보였다 (결함 664, docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기")
 */
public class NetezzaMetaModel extends GenericMetaModel
{
    private static final Log log = Log.getLog(NetezzaMetaModel.class);

    public NetezzaMetaModel() {
        super();
    }

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new NetezzaDataSource(monitor, container, this);
    }

    @Override
    protected boolean supportsCatalogChange() {
        return true;
    }

    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        GenericDataSource dataSource = sourceObject.getDataSource();
        GenericSchema schema = sourceObject.getSchema();
        GenericCatalog catalog = sourceObject.getCatalog();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read Netezza view source")) {
            // Set session catalog. View definition can't be accessed in cross-database mode
            String curSessionCatalog = session.getCatalog();
            if (catalog.getName() != null && !CommonUtils.equalObjects(curSessionCatalog, catalog.getName())) {
                session.setCatalog(catalog.getName());
            } else {
                curSessionCatalog = null;
            }
            String sql = "SELECT v.definition " +
                    "FROM " + DBUtils.getQuotedIdentifier(catalog) + ".DEFINITION_SCHEMA._V_VIEW v " +
                    "WHERE v.VIEWNAME=?" + (schema != null ? " AND v.SCHEMA=?" : "");
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql))
            {
                dbStat.setString(1, sourceObject.getName());
                if (schema != null) {
                    dbStat.setString(2, schema.getName());
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.nextRow()) {
                        return
                            "CREATE OR REPLACE VIEW " + sourceObject.getName() + " AS\n" +
                            dbResult.getString(1);
                    }
                    return "-- Netezza view definition not found";
                }
            } finally {
                if (curSessionCatalog != null) {
                    try {
                        session.setCatalog(curSessionCatalog);
                    } catch (Exception e) {
                        log.debug("Can't set default catalog.", e);
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    /**
     * The source of the routine's own {@code _V_PROCEDURE} row, by its signature: the routine name alone has a row for each
     * routine of an overloaded name. The row is chosen as DROP chooses it ({@link #getCatalogProcedureRow}): the catalog has
     * no specific names, so an overloaded name is an error. Without a row of the name the text is a "not found" comment.
     */
    @Override
    public String getProcedureDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure sourceObject) throws DBException {
        GenericDataSource dataSource = sourceObject.getDataSource();
        GenericSchema schema = sourceObject.getSchema();
        String from = "FROM " + DBUtils.getQuotedIdentifier(sourceObject.getCatalog()) + ".DEFINITION_SCHEMA._V_PROCEDURE p " +
            "WHERE p.procedure=?" + (schema != null ? " AND p.SCHEMA=?" : "");
        List<String[]> rows = readCatalogProcedureRows(monitor, sourceObject, "SELECT '', p.proceduresignature " + from);
        if (rows.isEmpty()) {
            return "-- Netezza procedure source not found";
        }
        String signature = getCatalogProcedureRow(monitor, sourceObject, rows)[1];
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read Netezza procedure source")) {
            String sql = "SELECT p.proceduresignature,p.returns,p.proceduresource " + from + " AND p.proceduresignature=?";
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql))
            {
                dbStat.setString(1, sourceObject.getName());
                if (schema != null) {
                    dbStat.setString(2, schema.getName());
                }
                dbStat.setString(schema != null ? 3 : 2, signature);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.nextRow()) {
                        return
                            "CREATE OR REPLACE PROCEDURE " + dbResult.getString(1) + " RETURNS " + dbResult.getString(2) +
                            " LANGUAGE NZPLSQL AS BEGIN_PROC\n" + dbResult.getString(3).trim() + "\nEND_PROC;";
                    }
                    return "-- Netezza procedure source not found";
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

    /**
     * Routines of one name differ by their argument types, and DROP FUNCTION and DROP PROCEDURE take the argument list always.
     */
    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    /**
     * The routine with the argument list of the signature the server keeps for it ({@code NAME(INTEGER, CHARACTER
     * VARYING(ANY))} in {@code _V_PROCEDURE} or {@code _V_FUNCTION}), the row chosen by {@link #getCatalogProcedureSignature}.
     */
    @NotNull
    @Override
    public String getProcedureSignature(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        String kind = procedure.getProcedureType() == DBSProcedureType.FUNCTION ? "FUNCTION" : "PROCEDURE";
        List<String[]> rows = readCatalogProcedureRows(monitor, procedure,
            "SELECT '', r." + kind + "SIGNATURE FROM " + DBUtils.getQuotedIdentifier(procedure.getCatalog()) +
                ".DEFINITION_SCHEMA._V_" + kind + " r WHERE r." + kind + "=?" + (procedure.getSchema() != null ? " AND r.SCHEMA=?" : ""));
        for (String[] row : rows) {
            String signature = CommonUtils.notEmpty(row[1]);
            String name = procedure.getName();
            int start = signature.regionMatches(true, 0, name, 0, name.length()) ? signature.indexOf('(', name.length()) : -1;
            if (start < 0 || !signature.endsWith(")")) {
                throw new DBException("Cannot read the arguments of routine '" + procedure.getName() + "' from its signature '" + signature + "'");
            }
            row[1] = signature.substring(start + 1, signature.length() - 1);
        }
        return getCatalogProcedureSignature(monitor, procedure, rows);
    }

}
