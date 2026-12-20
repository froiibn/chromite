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
package com.seizia.chromite.ext.h2.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.Map;

/**
 * H2 routine alias ({@code CREATE ALIAS}).
 * <p>
 * 설계: 정의(원본 글, Java 클래스·메서드)는 서버의 루틴 목록 행에서 읽는다. DDL 생성기와 Modify가 새로 읽기
 * ({@link DBPScriptObject#OPTION_REFRESH})를 청하면 이 루틴의 행을 다시 읽는다. 그러지 않으면 다른 연결이 별칭을 바꾸거나 지운 뒤에도
 * 목록을 새로 고칠 때까지 처음 읽은 글이 보였다(Generic 모델의 루틴·트리거와 같은 규칙). 행이 없으면 "definition not found" 오류다.
 * <p>
 * 변경 이력:
 * - 2026-12-20 Chromite: 새로 읽기 옵션이면 정의를 서버에서 다시 읽고 행이 없으면 오류
 *   (결함 541, docs/chromite/table-ddl-read-errors.md "H2 루틴").
 */
public class H2RoutineAlias extends GenericProcedure {

    private String javaClass;
    private String javaMethod;
    private String javaClassAndMethod;
    private String source;

    public H2RoutineAlias(@NotNull GenericStructContainer container, @NotNull String procedureName, String description, DBSProcedureType procedureType,
                          @Nullable GenericFunctionResultType functionResultType, @NotNull JDBCResultSet dbResult) {
        super(container, procedureName, procedureName, description, procedureType, functionResultType);
        readDefinition(dbResult);
    }

    private void readDefinition(@NotNull JDBCResultSet dbResult) {
        if (!getDataSource().isServerVersionAtLeast(2, 0)) {
            this.javaClass = JDBCUtils.safeGetString(dbResult, "JAVA_CLASS");
            this.javaMethod = JDBCUtils.safeGetString(dbResult, "JAVA_METHOD");
            this.source = JDBCUtils.safeGetString(dbResult, "SOURCE");
        } else {
            // H2 Version 2 has another columns for routines
            this.javaClassAndMethod = JDBCUtils.safeGetString(dbResult, "EXTERNAL_NAME");
            this.source = JDBCUtils.safeGetString(dbResult, "ROUTINE_DEFINITION");
        }
    }

    @Property(viewable = true, order = 7)
    public String getJavaClass() {
        return javaClass;
    }

    @Property(viewable = true, order = 8)
    public String getJavaMethod() {
        return javaMethod;
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return super.getDescription();
    }

    // Not supported
    @Override
    public GenericPackage getPackage() {
        return super.getPackage();
    }

    // Not supported
    @Override
    public GenericCatalog getCatalog() {
        return super.getCatalog();
    }

    // Not supported
    @Override
    public GenericFunctionResultType getFunctionResultType() {
        return super.getFunctionResultType();
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // A refresh (the DDL generator and Modify ask for one) reads the server's current definition: another session may
        // have changed or dropped the alias since the list was read
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            refreshDefinition(monitor);
        }
        StringBuilder sourceDDL = new StringBuilder(128);
        sourceDDL.append("CREATE ALIAS ").append(getFullyQualifiedName(DBPEvaluationContext.DDL));
        if (CommonUtils.isNotEmpty(source)) {
            sourceDDL.append(" AS $$\n").append(source).append("$$");
        } else if (CommonUtils.isNotEmpty(javaClass) && CommonUtils.isNotEmpty(javaMethod)) {
            sourceDDL.append(" FOR \"").append(javaClass).append(".").append(javaMethod).append("\";");
        } else if (CommonUtils.isNotEmpty(javaClassAndMethod) && !"null.null".equals(javaClassAndMethod)) { // Some bug in the H2 database version 2. EXTERNAL_NAME returns "null.null" instead of NULL
            sourceDDL.append(" FOR \"").append(javaClassAndMethod).append("\";");
        }
        return sourceDDL.toString();
    }

    private void refreshDefinition(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read H2 routine alias definition")) {
            try (JDBCPreparedStatement dbStat = H2MetaModel.prepareRoutinesStatement(session, getContainer(), getName())) {
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    // An alias of Java methods with different parameter counts has a row per method, each with the alias's definition
                    if (!dbResult.nextRow()) {
                        throw new DBException("Alias " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " definition not found");
                    }
                    readDefinition(dbResult);
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }
}
