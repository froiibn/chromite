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
package com.seizia.chromite.ext.db2.zos.model;

import org.jkiss.code.NotNull;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericView;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

import java.sql.Clob;
import java.sql.SQLException;
import java.util.Map;

/**
 * DB2ZOSMetaModel
 *
 * 설계: Db2 for z/OS는 한 스키마에 같은 이름의 함수를 인수 형식으로 갈라 둘 수 있고, 함수마다 특정 이름이 있다(주지 않으면 서버가 정한다).
 * 프로시저 이름은 스키마에 하나뿐이고 DROP PROCEDURE는 이름만 받는다. 그래서 겹쳐 쓴 이름을 알리고({@link #supportsOverloadedProcedureNames})
 * DROP은 함수를 특정 이름으로({@code DROP SPECIFIC FUNCTION s.specific}), 프로시저를 이름으로 가리킨다({@link #getProcedureDropTarget}).
 * 다만 특정 이름이 루틴 이름과 같고 그 이름의 다른 루틴이 목록에 없으면 이름으로 가리킨다. 드라이버가 특정 이름을 주지 않았으면 목록이
 * 그 자리에 루틴 이름을 두고, 서버가 정한 특정 이름은 다를 수 있다({@code getSpecificProcedureDropTarget}).
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 함수를 특정 이름으로 지움. 겹쳐 쓴 함수 하나를 지우는 글이 이름뿐이라 서버가 거절했다 (결함 657,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 지우기")
 */
public class DB2ZOSMetaModel extends GenericMetaModel
{
    private static final Log log = Log.getLog(DB2ZOSMetaModel.class);

    public DB2ZOSMetaModel() {
        super();
    }

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new DB2ZOSDataSource(monitor, container, this);
    }

    @Override
    public String getTableDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase sourceObject, @NotNull Map<String, Object> options) throws DBException {
        if (sourceObject instanceof GenericView view) {
            return getViewDDL(monitor, view, options);
        } else {
            return super.getTableDDL(monitor, sourceObject, options);
        }
    }

    @Override
    public boolean supportsTableDDLSplit(@NotNull GenericTableBase sourceObject) {
        return false;
    }

    @Override
    public boolean isTrimObjectNames() {
        return true;
    }

    /**
     * Functions of one name differ by their argument types: a bare name is refused while the name is overloaded.
     */
    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    /**
     * Functions by their specific names ({@code DROP SPECIFIC FUNCTION}); procedures by their names, which are unique in a
     * schema (DROP PROCEDURE takes no specific name).
     */
    @NotNull
    @Override
    public String getProcedureDropTarget(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        if (procedure.getProcedureType() == DBSProcedureType.FUNCTION) {
            return getSpecificProcedureDropTarget(monitor, procedure);
        }
        return getNamedProcedureDropTarget(procedure);
    }

    @Override
    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        GenericDataSource dataSource = sourceObject.getDataSource();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read DB2 z/OS view source")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT STATEMENT FROM SYSIBM.SYSVIEWS\n" +
                "WHERE CREATOR = ? AND NAME = ?\n" +
                "WITH UR"))
            {
                dbStat.setString(1, sourceObject.getSchema().getName());
                dbStat.setString(2, sourceObject.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        Clob ddlStmt = dbResult.getClob(1);
                        try {
                            return ddlStmt.getSubString(1, (int) ddlStmt.length());
                        } finally {
                            try {
                                ddlStmt.free();
                            } catch (Throwable e) {
                                log.debug("Error freeing CLOB: " + e.getMessage());
                            }
                        }
                    } else {
                        return "-- View definition not found in system catalog";
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
    }

}
