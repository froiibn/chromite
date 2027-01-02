/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.struct.AbstractProcedure;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectWithScript;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * SQLServerProcedure
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: {@link #getDependencies}: "종속성" 폴더의 두 묶음 (앱 변경 400 P16, {@link SQLServerDependency})
 * - 2026-12-20 Chromite: DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 루틴의 설명(MS_Description)을 정의 뒤의 배치에 씀.
 *   전에는 쓰지 않았다. 수정이 고치는 글({@link #getBody})에는 넣지 않는다 (결함 574, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 그 배치에 매개변수의 설명도 씀 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-25 Chromite: 새로 읽기 옵션({@code OPTION_REFRESH}, DDL 생성기와 수정이 줌)이면 서버에서 읽은 정의를 다시 읽음(뷰와 같음, 편집기가 넣은
 *   글은 그대로). 한 번 읽은 루틴은 다른 세션이 지우거나 바꾼 뒤에도 옛 글이 DDL로 보였다 (결함 707, docs/chromite/schema-compare.md
 *   "읽을 수 없는 정의")
 * - 2027-01-02 Chromite: 혼자 새로 고치기 전에 스키마의 id를 다시 읽음({@link SQLServerSchema#refreshForObject}). 지우고 다시 만든 스키마의 옛 id가
 *   다른 스키마의 것이면 그 스키마의 루틴이 되었다 (작업 1084, docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public class SQLServerProcedure extends AbstractProcedure<SQLServerDataSource, SQLServerSchema> implements DBPRefreshableObject, DBSObjectWithScript, SQLServerObject {
    private static final Log log = Log.getLog(SQLServerProcedure.class);

    private DBSProcedureType procedureType;
    private String body;
    // The body is the server's text, not one the editor put
    private boolean bodyRead;
    private long objectId;
    private SQLServerObjectType objectType;

    public SQLServerProcedure(SQLServerSchema schema) {
        super(schema, false);
        this.procedureType = DBSProcedureType.PROCEDURE;
    }

    public SQLServerProcedure(
        SQLServerSchema catalog,
        ResultSet dbResult) {
        super(catalog, true);
        loadInfo(dbResult);
    }

    private void loadInfo(ResultSet dbResult) {
        this.objectId = JDBCUtils.safeGetLong(dbResult, "object_id");
        this.name = JDBCUtils.safeGetString(dbResult, "name");
        this.objectType = SQLServerObjectType.P;
        try {
            objectType = SQLServerObjectType.valueOf(JDBCUtils.safeGetStringTrimmed(dbResult, "type"));
        } catch (IllegalArgumentException e) {
            log.debug("Bad procedure type", e);
        }
        switch (objectType) {
            case P:
            case PC:
            case X:
                this.procedureType = DBSProcedureType.PROCEDURE;
                break;
            default:
                this.procedureType = DBSProcedureType.FUNCTION;
                break;
        }
        this.description = JDBCUtils.safeGetString(dbResult, "description");
    }

    @Override
    @Property(viewable = false, order = 2)
    public long getObjectId() {
        return objectId;
    }

    //@Property(viewable = false, order = 3)
    public SQLServerObjectType getObjectType() {
        return objectType;
    }

    public String getBody() {
        return body;
    }

    @Override
    @Property(order = 5)
    public DBSProcedureType getProcedureType() {
        return procedureType;
    }

    public void setProcedureType(DBSProcedureType procedureType) {
        this.procedureType = procedureType;
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return super.getDescription();
    }

    @Nullable
    @Override
    public Collection<SQLServerProcedureParameter> getParameters(@NotNull DBRProgressMonitor monitor)
        throws DBException {
        return getContainer().getProcedureCache().getChildren(monitor, getContainer(), this);
    }

    /**
     * The two groups of the Dependencies folder (what the routine uses, what uses it).
     */
    @Association
    public List<SQLServerDependencyGroup> getDependencies(DBRProgressMonitor monitor) {
        return SQLServerDependencyGroup.of(this);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getContainer(),
            this);
    }


    @NotNull
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (bodyRead && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            this.body = null;
            this.bodyRead = false;
        }
        if (body == null) {
            if (!persisted) {
                this.body =
                    "CREATE " + getProcedureType().name() + " " + getFullyQualifiedName(DBPEvaluationContext.DDL) + GeneralUtils.getDefaultLineSeparator() +
                        (procedureType == DBSProcedureType.FUNCTION ? "RETURNS INT" + GeneralUtils.getDefaultLineSeparator() : "") +
                        "AS " + GeneralUtils.getDefaultLineSeparator() +
                        "SELECT 1";
            } else {
                this.body = SQLServerUtils.extractSource(monitor, this);
                this.bodyRead = true;
            }
        }
        if (persisted && getDatabase() != null && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            // The descriptions follow the DDL only in the returned text: the kept text is the source that Modify edits
            String objectType = getProcedureType() == DBSProcedureType.FUNCTION ? "function" : "procedure";
            List<String> statements = new ArrayList<>();
            if (!CommonUtils.isEmpty(getDescription())) {
                statements.add(SQLServerUtils.getCommentStatement(getDatabase(), getDescription(), false, getContainer().getName(),
                    objectType, getName(), null));
            }
            for (SQLServerProcedureParameter parameter : CommonUtils.safeCollection(getParameters(monitor))) {
                // A function's return value (parameter 0) has no name and no description
                if (!CommonUtils.isEmpty(parameter.getDescription()) && !CommonUtils.isEmpty(parameter.getName())) {
                    statements.add(SQLServerUtils.getLevelCommentStatement(getDatabase(), parameter.getDescription(), false,
                        "schema", getContainer().getName(), objectType, getName(), "parameter", parameter.getName()));
                }
            }
            return SQLServerUtils.appendCommentBatch(getDataSource().getSQLDialect(), body, statements);
        }
        return body;
    }

    @Override
    public void setObjectDefinitionText(String sourceText) {
        this.body = sourceText;
        this.bodyRead = false;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!getContainer().refreshForObject(monitor)) {
            return null;
        }
        return getContainer().getProcedureCache().refreshObject(monitor, getContainer(), this);
    }

    @Override
    public String toString() {
        return procedureType.name() + " " + getName();
    }

    @Nullable
    @Override
    public SQLServerDatabase getDatabase() {
        return getContainer().getDatabase();
    }
}
