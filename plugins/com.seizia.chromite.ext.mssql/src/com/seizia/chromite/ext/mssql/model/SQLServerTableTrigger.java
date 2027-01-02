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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.ResultSet;

/**
 * SQLServerTableTrigger
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 설명 문장({@link #getDescriptionStatement}): 테이블·뷰 아래 수준 2의 트리거 (결함 580,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2027-01-02 Chromite: 혼자 새로 고치기 전에 스키마의 id를 다시 읽음({@link SQLServerSchema#refreshForObject}). 지우고 다시 만든 스키마의 옛 id가
 *   다른 스키마의 것이면 그 스키마의 트리거가 되었다 (작업 1084, docs/chromite/navigator-refresh-dropped-object.md "스키마와 데이터베이스")
 */
public class SQLServerTableTrigger extends SQLServerTriggerBase<SQLServerTableBase> {

    private SQLServerTableBase table;

    public SQLServerTableTrigger(@NotNull SQLServerTableBase table, ResultSet dbResult) {
        super(table, dbResult);
        this.table = table;
    }

    public SQLServerTableTrigger(@NotNull SQLServerTableBase table, String name) {
        super(table, name);
        this.table = table;
    }

    @Override
    @Property(viewable = true, order = 4)
    public SQLServerTableBase getTable() {
        return table;
    }

    public SQLServerSchema getSchema() {
        return table.getSchema();
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getSchema(),
            this);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!getSchema().refreshForObject(monitor)) {
            return null;
        }
        return getTable().getSchema().getTriggerCache().refreshObject(monitor, getSchema(), this);
    }

    public boolean canDisable() {
        return !isDisabled() && !(getParentObject() instanceof SQLServerView);
    }

    public boolean canEnable() {
        return isDisabled() && !(getParentObject() instanceof SQLServerView);
    }

    @NotNull
    @Override
    public SQLServerDatabase getDatabase() {
        return table.getDatabase();
    }

    @NotNull
    @Override
    protected String getDescriptionStatement() {
        return SQLServerUtils.getLevelCommentStatement(getDatabase(), getDescription(), false,
            "schema", table.getSchema().getName(), table.isView() ? "view" : "table", table.getName(), "trigger", getName());
    }
}
