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
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.struct.AbstractTableConstraint;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDescriptionStatement;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSTableCheckConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraintColumn;

import java.util.List;
import java.util.Map;

/**
 * SQLServerTableCheckConstraint
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 설명(확장 속성 MS_Description)을 검사 제약 조건 목록과 함께 읽어 Properties에 보임. 테이블 DDL이 주석을 쓰라고 하면
 *   {@code SQLServerCheckConstraintManager}가 그 설명을 쓴다 (결함 580, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-29 Chromite: 꺼짐, NOT FOR REPLICATION, 검사하지 않은 행({@link #getCheckState})과 서버가 지은 이름을 숨은 속성으로 내놓음: 스키마
 *   비교가 CHECK를 원본과 같게 만든다 (작업 1154, docs/chromite/schema-compare.md "SQL Server의 CHECK")
 * - 2027-01-02 Chromite: 다시 만든 것에 설명을 쓰는 문장을 내놓음({@link #getDescriptionStatement}). 스키마 비교가 씀 (작업 1484,
 *   docs/chromite/schema-compare.md "다시 만드는 개체의 설명")
 */
public class SQLServerTableCheckConstraint extends AbstractTableConstraint<SQLServerTable, DBSTableConstraintColumn>
    implements SQLServerObject, DBPScriptObject, DBSTableCheckConstraint, DBSDescriptionStatement
{
    private boolean disabled;
    private boolean notTrusted;
    private boolean notForReplication;
    private boolean systemNamed;
    private String definition;
    private long objectId;

    public SQLServerTableCheckConstraint(SQLServerTable table, JDBCResultSet dbResult) {
        super(table, JDBCUtils.safeGetString(dbResult, "name"), JDBCUtils.safeGetString(dbResult, "description"), DBSEntityConstraintType.CHECK);
        this.objectId = JDBCUtils.safeGetLong(dbResult, "object_id");
        this.disabled = JDBCUtils.safeGetInt(dbResult, "is_disabled") != 0;
        this.notTrusted = JDBCUtils.safeGetInt(dbResult, "is_not_trusted") != 0;
        this.notForReplication = JDBCUtils.safeGetInt(dbResult, "is_not_for_replication") != 0;
        this.systemNamed = JDBCUtils.safeGetInt(dbResult, "is_system_named") != 0;
        this.definition = JDBCUtils.safeGetString(dbResult, "definition");
    }

    public SQLServerTableCheckConstraint(SQLServerTable table) {
        super(table, null, null, DBSEntityConstraintType.CHECK);
        this.objectId = -1;
        this.disabled = false;
        this.definition = null;
    }

    @Property(viewable = false, editable = true, order = 10)
    public boolean isDisabled() {
        return disabled;
    }

    /**
     * What the declaration has besides the condition, empty for nothing: {@code NOT FOR REPLICATION}, then {@code NOCHECK CONSTRAINT}
     * for one that is off, or {@code WITH NOCHECK} for one whose table can have rows that it never checked.
     */
    @NotNull
    @Property(hidden = true)
    public String getCheckState() {
        String check = disabled ? "NOCHECK CONSTRAINT" : notTrusted ? "WITH NOCHECK" : "";
        return notForReplication ? ("NOT FOR REPLICATION " + check).strip() : check;
    }

    /**
     * Whether the server made up the name.
     */
    @Property(hidden = true)
    public boolean isSystemNamed() {
        return systemNamed;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return getTable().getDataSource();
    }

    @Property(viewable = false, editable = true, order = 80)
    @Override
    public long getObjectId() {
        return objectId;
    }

    @Override
    @Property(viewable = true, editable = true, length = PropertyLength.MULTILINE, order = 20)
    public String getCheckConstraintDefinition() {
        return definition;
    }

    @Override
    public void setCheckConstraintDefinition(String expression) {
        this.definition = expression;
    }

    /**
     * The description (the MS_Description extended property), read with the list of check constraints.
     */
    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return super.getDescription();
    }

    @NotNull
    @Override
    public String getDescriptionStatement(@NotNull String name, @NotNull String description) {
        SQLServerTable table = getParentObject();
        return SQLServerUtils.getLevelCommentStatement(table.getDatabase(), description, false,
            "schema", table.getSchema().getName(), "table", table.getName(), "constraint", name);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return getCheckConstraintDefinition();
    }

    @Nullable
    @Override
    public List<DBSTableConstraintColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor) throws DBException {
        return null;
    }

    @Override
    public void setAttributeReferences(List<DBSTableConstraintColumn> dbsTableConstraintColumns) throws DBException {

    }

    @Nullable
    @Override
    public SQLServerDatabase getDatabase() {
        return getTable().getDatabase();
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(), getTable(), this);
    }
}
