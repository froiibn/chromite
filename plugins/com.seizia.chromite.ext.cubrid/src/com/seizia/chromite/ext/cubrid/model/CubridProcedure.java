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
package com.seizia.chromite.ext.cubrid.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.cubrid.CubridConstants;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObjectWithScript;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A CUBRID stored procedure or function (a Java stored routine).
 *
 * 설계: 매개변수는 두 목록에 둔다. 탐색기 트리의 매개변수 노드는 자기 목록({@link #getParams}, {@link CubridProcedureParameter})이고,
 * 루틴 공통 목록({@link #getParameters}, {@link GenericProcedureParameter})은 Execute Procedure, SQL 생성 ▸ CALL, 개체 정보, 완성처럼
 * 형식이 있는 매개변수를 쓰는 곳이 읽는다. 트리의 행이 공통 목록의 행을 함께 만들어 들고 있어(그 행의 형식) 한 번의 읽기
 * ({@link #loadProcedureColumns})가 두 목록을 채운다. 트리의 행을 공통 목록의 형식으로 바꾸지 않은 것은 그 상위 클래스(JDBC 특성)의 길이,
 * 정밀도, NOT NULL 같은 속성이 트리의 매개변수 속성에 더해지기 때문이다. 읽기는 상위 클래스의 {@code getParameters}가 컨테이너 잠금 안에서
 * 한 번만 하고 다 읽은 뒤에 표시한다. {@link #getParams}도 그 메서드를 거치므로 두 목록의 잠금과 표시가 하나다.
 * 매개변수 질의는 인수 차례({@code index_of})로 정렬하고, 11.4부터는 루틴 목록처럼 소유자로도 고른다. 11.4 전에는 루틴 이름이
 * 데이터베이스 안에서 하나뿐이고(이름에 고유 인덱스) 뷰에 소유자 열이 없으며, 11.4부터는 스키마마다 같은 이름의 루틴이 있을 수 있다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 매개변수를 컨테이너 잠금 안에서 한 번만 읽음. 여러 작업이 처음 함께 읽으면 행이 겹치거나 채우는 중인 목록이 보였고,
 *   상위 클래스의 {@code getParameters}가 불리면 트리의 목록에 행이 한 번 더 붙었다 (결함 625, docs/chromite/model-fixes.md
 *   "Altibase 계열과 CUBRID의 루틴 매개변수 동시 읽기")
 * - 2026-12-21 Chromite: 한 번의 읽기가 트리의 목록과 루틴 공통 목록을 함께 채움. 공통 목록이 늘 비어 개체 정보, Execute Procedure,
 *   SQL 생성, 완성에 매개변수가 없었다. 자기 표시({@code paramsRead}) 대신 상위 클래스의 잠금과 표시를 씀 (결함 627,
 *   docs/chromite/model-fixes.md "CUBRID 루틴의 공통 매개변수 목록")
 * - 2026-12-21 Chromite: 매개변수 질의를 인수 차례로 정렬하고 11.4부터 소유자로도 고름. 이름으로만 골라 다른 스키마의 같은 이름 루틴의
 *   매개변수가 섞일 수 있었고, 행 차례가 인수 차례와 다를 수 있었다 (결함 629, docs/chromite/model-fixes.md
 *   "CUBRID 카탈로그 질의의 소유자와 순서")
 */
public class CubridProcedure extends GenericProcedure implements DBSObjectWithScript, DBPRefreshableObject {
    private List<CubridProcedureParameter> proColumns;
    private DBSProcedureType procedureType;
    private String returnType;
    private String source;

    public CubridProcedure(
            @NotNull GenericStructContainer container,
            @NotNull String procedureName,
            @Nullable String description,
            @NotNull DBSProcedureType procedureType,
            @Nullable String source,
            @NotNull String returnType) {
        super(container, procedureName, description, procedureType, source, true);
        this.procedureType = procedureType;
        this.returnType = returnType;
        this.source = source;
    }

    public CubridProcedure(@NotNull GenericStructContainer container, DBSProcedureType procedureType) {
        super(container, null, null, procedureType, null, false);
        this.procedureType = procedureType;
    }

    @NotNull
    @Property(viewable = true, order = 2, labelProvider = GenericSchema.SchemaNameTermProvider.class)
    public GenericSchema getSchema() {
        return super.getSchema();
    }

    @Nullable
    @Override
    public GenericCatalog getCatalog() {
        return null;
    }

    @Override
    @Property(order = 2)
    public DBSProcedureType getProcedureType() {
        return procedureType;
    }

    public void setProcedureType(DBSProcedureType procedureType) {
        this.procedureType = procedureType;
    }

    @Nullable
    @Override
    public GenericFunctionResultType getFunctionResultType() {
        return null;
    }

    @Nullable
    @Override
    public GenericPackage getPackage() {
        return null;
    }

    @NotNull
    @Property(viewable = true, order = 20)
    public String getReturnType() {
        return returnType;
    }

    @Nullable
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return super.getDescription();
    }

    public void addColumn(@NotNull CubridProcedureParameter column) {
        if (this.proColumns == null) {
            this.proColumns = new ArrayList<>();
        }
        this.proColumns.add(column);
    }

    @Nullable
    public List<CubridProcedureParameter> getParams(@NotNull DBRProgressMonitor monitor) throws DBException {
        // The read, its lock and its (volatile) marker are those of getParameters: one read fills both lists
        getParameters(monitor);
        return proColumns;
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (source == null) {
            if (!persisted) {
                this.source = "CREATE OR REPLACE " + getProcedureType().name() + " ";
                this.source += getFullyQualifiedName(DBPEvaluationContext.DDL) + "()";
                this.source += (getProcedureType() == DBSProcedureType.FUNCTION) ? " RETURN int" : "";
                this.source += "\nAS LANGUAGE JAVA NAME";
            } else {
                this.source = "-- Java procedure definition not available";
            }
        }
        return source;
    }

    @Override
    public String getSource() {
        return source;
    }

    @Override
    public void setSource(String source) {
        this.source = source;
    }

    @Override
    public void setObjectDefinitionText(String source) {
        setSource(source);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(), this);
    }

    /**
     * Reads the parameters into both lists: the tree's ({@link #getParams}) and the routine's ({@link #getParameters}).
     * {@link GenericProcedure#getParameters} calls this under the container's lock while the parameters are unread, after
     * emptying its own list, and marks them read when this returns.
     */
    @Override
    public void loadProcedureColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        synchronized (getContainer()) {
            // Nothing of a read that failed half way stays in the tree's list
            proColumns = null;
            readParams(monitor);
            if (proColumns == null) {
                proColumns = new ArrayList<>();
            }
        }
    }

    private void readParams(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, getDataSource(), "Read procedure parameter")) {
            // The view has owner_name from 11.4, where each schema has its own routines; before that a routine name is unique
            boolean byOwner = getDataSource().isServerVersionAtLeast(11, 4);
            String stmt = "select * from db_stored_procedure_args where sp_name = ?"
                + (byOwner ? " and owner_name = ?" : "")
                + " order by index_of";
            stmt = ((CubridDataSource) getDataSource()).wrapShardQuery(stmt);
            try (JDBCPreparedStatement dbStat = session.prepareStatement(stmt)) {
                dbStat.setString(1, getName());
                if (byOwner) {
                    dbStat.setString(2, getContainer().getName());
                }
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    int position = 0;
                    while (dbResult.next()) {
                        String argName = JDBCUtils.safeGetString(dbResult, "arg_name");
                        String dataType = JDBCUtils.safeGetString(dbResult, "data_type");
                        String mode = JDBCUtils.safeGetString(dbResult, "mode");
                        String comment = JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT);
                        DBSDataType type = getDataSource().getLocalDataType(dataType);
                        CubridProcedureParameter parameter = new CubridProcedureParameter(
                            this, argName, dataType, mode, comment, ++position, type == null ? Types.OTHER : type.getTypeID());
                        addColumn(parameter);
                        // The routine's list: the same row as a typed parameter
                        addColumn(parameter.getRoutineParameter());
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }
}
