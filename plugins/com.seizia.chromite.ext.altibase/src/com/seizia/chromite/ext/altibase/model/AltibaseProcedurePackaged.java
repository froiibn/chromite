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
package com.seizia.chromite.ext.altibase.model;

import org.jkiss.code.NotNull;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericFunctionResultType;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

import java.sql.SQLException;
import java.util.Map;

/**
 * A procedure or function of a package.
 *
 * 설계: 패키지 안의 서브프로그램은 자기 상태 행이 없다(SYS_PROCEDURES_에 없고, SYS_PACKAGES_는 패키지 단위). 목록이 늘 유효로 만들므로
 * 상태 다시 읽기도 카탈로그를 읽지 않는다.
 * 같은 이름의 서브프로그램(겹쳐 쓴 것)은 이름과 패키지가 같고 SUB_ID(패키지 안에서 적힌 차례대로 1부터)만 다르므로, 매개변수도 유일한
 * 이름도 그 번호로 가른다. 겹쳐 쓴 것마다 따로 읽으므로 일반 모델처럼 한 읽기가 같은 이름 모두에 행을 나누어 주지 않는다.
 *
 * 변경 이력:
 * - 2026-11-17 {@link #refreshState}: 상위 클래스가 독립 프로시저의 SYS_PROCEDURES_를 서브프로그램 이름으로 읽어, 같은 스키마에 같은 이름의
 *   무효한 독립 프로시저가 있으면 새로 고침 뒤 서브프로그램이 무효로 보였다(앱 변경 #139, docs/chromite/altibase.md "상태 다시 읽기")
 * - 2026-12-21 {@link #loadProcedureColumns}: 상위 클래스의 {@code getParameters}(컨테이너 잠금, 읽음 표시) 안에서만 불린다. 전에는 잠금도
 *   표시도 없어 여러 작업이 처음 함께 읽으면 행이 겹쳤다 (결함 625, docs/chromite/model-fixes.md "Altibase 계열과 CUBRID의 루틴 매개변수 동시 읽기")
 * - 2026-12-21 서브프로그램을 SUB_ID로 알아봄: 매개변수는 자기 SUB_ID의 행만 읽고({@link #loadProcedureColumns}), 같은 이름의 두 번째부터는
 *   유일한 이름에 번호가 붙는다({@link #getUniqueName}). 전에는 같은 이름의 서브프로그램마다 그 이름 모두의 매개변수가 붙었고(매개변수 없는
 *   것이 먼저 읽히면 모두 빈 목록), 트리는 그 둘을 한 노드로 알았다. 매개변수 질의의 문장을 닫음(전에는 결과 집합만 닫음)
 *   (결함 626, docs/chromite/model-fixes.md "Altibase 패키지의 같은 이름 서브프로그램과 닫지 않은 문장")
 */
public class AltibaseProcedurePackaged extends AltibaseProcedureBase {

    private String pkgSchema;
    private String pkgName;
    // The subprogram in its package (SYS_PACKAGE_PARAS_.SUB_ID): the overloads of a name differ only in it
    private final int subId;
    // The overload's number among the subprograms of its name, in the order written; 0 if the name has no overloads
    private int overload;
    
    public AltibaseProcedurePackaged(
            GenericStructContainer container,
            String pkgSchema,
            String pkgName,
            String procedureName, 
            int subId,
            boolean valid,
            DBSProcedureType procedureType, 
            GenericFunctionResultType functionResultType) {
        super(container, procedureName, true, procedureType, functionResultType);
        this.pkgSchema = pkgSchema;
        this.pkgName = pkgName;
        this.subId = subId;
    }

    public int getSubId() {
        return subId;
    }

    public void setOverload(int overload) {
        this.overload = overload;
    }

    /**
     * The name, with the overload's number after the first overload of a name (as Oracle's packaged routines): the tree knows
     * a node by this, so overloads with one name would be taken for one another.
     */
    @NotNull
    @Override
    public String getUniqueName() {
        return overload <= 1 ? getName() : getName() + "#" + overload;
    }

    /**
     * Keeps the state the list gave (valid): the catalog has no status of a package's subprogram, and SYS_PROCEDURES_ holds
     * only standalone procedures, functions and typesets.
     */
    @Override
    protected void refreshState(JDBCSession session) {
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return "-- Unable to get package dependent object source";
    }

    /**
     * Reads the parameters of this subprogram (its SUB_ID, not every subprogram of the name) into the list. Called by
     * {@link #getParameters} only, under the container's lock, once, on an empty list; it marks the parameters read when this ends.
     */
    public void loadProcedureColumns(DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load procedure columns");
             JDBCPreparedStatement dbStat = ((AltibaseMetaModel) getDataSource().getMetaModel())
                    .prepareProcedurePackagedColumnLoadStatement(session, pkgSchema, pkgName, this.getName(), subId)) {
            dbStat.setFetchSize(DBConstants.METADATA_FETCH_SIZE);
            dbStat.executeStatement();
            JDBCResultSet dbResult = dbStat.getResultSet();
            try {
                while (dbResult.next()) {
                    final boolean isFunction  = (JDBCUtils.safeGetInt(dbResult, "SUB_TYPE") == 1);
                    final String columnName   = JDBCUtils.safeGetString(dbResult, "PARA_NAME");
                    int position              = JDBCUtils.safeGetInt(dbResult, "PARA_ORDER");
                    final int precision       = JDBCUtils.safeGetInt(dbResult, "PRECISION");
                    final int columnSize      = precision;
                    final int scale           = JDBCUtils.safeGetInt(dbResult, "SCALE");
                    final int columnTypeNum   = JDBCUtils.safeGetInt(dbResult, "INOUT_TYPE"); // 0: IN, 1: OUT, 2: IN OUT
                    final int valueType       = JDBCUtils.safeGetInt(dbResult, "DATA_TYPE");;
                    final String typeName     = JDBCUtils.safeGetString(dbResult, "TYPE_NAME");
                    final String defaultValue = JDBCUtils.safeGetString(dbResult, "DEFAULT_VAL");
                    final boolean notNull     = (defaultValue == null);
                    final String remarks      = "";

                    DBSProcedureParameterKind parameterType;

                    switch (columnTypeNum) {
                        case AltibaseProcedureParameter.PARAM_IN:
                            parameterType = DBSProcedureParameterKind.IN;
                            break;
                        case AltibaseProcedureParameter.PARAM_INOUT:
                            parameterType = DBSProcedureParameterKind.INOUT;
                            break;
                        case AltibaseProcedureParameter.PARAM_OUT:
                            parameterType = DBSProcedureParameterKind.OUT;
                            break;
                        default:
                            parameterType = DBSProcedureParameterKind.UNKNOWN;
                            break;
                    }

                    // procedure with no argument case
                    if (!isFunction && columnName == null && position == 0) {
                        return; 
                    }

                    // function return type
                    if (isFunction && columnName == null && position == 1) {
                        continue; 
                    }

                    if (isFunction) {
                        --position;
                    }

                    AltibaseProcedureParameter column = new AltibaseProcedureParameter(
                            this,
                            columnName,
                            typeName,
                            valueType,
                            position,
                            columnSize,
                            scale, precision, notNull,
                            remarks,
                            parameterType);

                    this.addColumn(column);
                }
            } finally {
                dbResult.close();
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }
}
