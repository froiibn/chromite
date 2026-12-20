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
import com.seizia.chromite.model.struct.DBSObjectWithScript;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A CUBRID stored procedure or function (a Java stored routine).
 *
 * 설계: 매개변수는 탐색기 트리가 쓰는 자기 목록({@link #getParams})에 둔다. 읽기는 컨테이너 잠금 안에서 한 번만 하고, 다 읽은 뒤에야
 * 읽었다고 표시한다({@code paramsRead}). 잠금은 {@link GenericProcedure}가 매개변수를 읽을 때와 같은 컨테이너 잠금이라 상위 클래스의
 * {@code getParameters}가 {@link #loadProcedureColumns}를 부를 때와 잠금 순서가 하나다. 표시는 읽기 안에서 보므로 그 경로로 불려도 목록에
 * 행을 또 붙이지 않는다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 매개변수를 컨테이너 잠금 안에서 한 번만 읽음. 여러 작업이 처음 함께 읽으면 행이 겹치거나 채우는 중인 목록이 보였고,
 *   상위 클래스의 {@code getParameters}가 불리면 트리의 목록에 행이 한 번 더 붙었다 (결함 625, docs/chromite/model-fixes.md
 *   "Altibase 계열과 CUBRID의 루틴 매개변수 동시 읽기")
 */
public class CubridProcedure extends GenericProcedure implements DBSObjectWithScript, DBPRefreshableObject {
    private List<CubridProcedureParameter> proColumns;
    // The parameters have been read into proColumns; read without the lock
    private volatile boolean paramsRead;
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
        if (!paramsRead) {
            loadProcedureColumns(monitor);
        }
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
     * Reads the parameters once, under the container's lock: a thread that waited for the lock gets the whole list, and a read
     * that failed half way leaves nothing behind.
     */
    @Override
    public void loadProcedureColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        synchronized (getContainer()) {
            if (!paramsRead) {
                proColumns = null;
                readParams(monitor);
                if (proColumns == null) {
                    proColumns = new ArrayList<>();
                }
                paramsRead = true;
            }
        }
    }

    private void readParams(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, getDataSource(), "Read procedure parameter")) {
            String stmt = "select * from db_stored_procedure_args where sp_name = ?";
            stmt = ((CubridDataSource) getDataSource()).wrapShardQuery(stmt);
            try (JDBCPreparedStatement dbStat = session.prepareStatement(stmt)) {
                dbStat.setString(1, getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String argName = JDBCUtils.safeGetString(dbResult, "arg_name");
                        String dataType = JDBCUtils.safeGetString(dbResult, "data_type");
                        String mode = JDBCUtils.safeGetString(dbResult, "mode");
                        String comment = JDBCUtils.safeGetString(dbResult, CubridConstants.COMMENT);
                        addColumn(new CubridProcedureParameter(this, argName, dataType, mode, comment));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }
}
