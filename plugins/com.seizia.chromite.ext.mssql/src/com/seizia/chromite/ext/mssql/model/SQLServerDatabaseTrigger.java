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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.ResultSet;

/**
 * SQLServerDatabaseTrigger
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 설명 문장({@link #getDescriptionStatement}): 수준 0의 트리거, 스키마 없음 (결함 580,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 클래스 Javadoc이 이 클래스를 SQLServerTableTrigger라고 부르던 것을 고침 (결함 589)
 */
public class SQLServerDatabaseTrigger extends SQLServerTriggerBase<SQLServerDatabase> {

    private SQLServerDatabase database;

    SQLServerDatabaseTrigger(
        SQLServerDatabase database,
        ResultSet dbResult)
    {
        super(database, dbResult);
        this.database = database;
    }

    public SQLServerDatabaseTrigger(
        SQLServerDatabase database,
        String name)
    {
        super(database, name);
        this.database = database;
    }

    public SQLServerDatabaseTrigger(SQLServerDatabase database, SQLServerDatabaseTrigger source) {
        super(database, source);
        this.database = database;
    }

    @Override
    public SQLServerTable getTable()
    {
        return null;
    }

    @NotNull
    public SQLServerDatabase getDatabase() {
        return database;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getDatabase(),
            this);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getDatabase().getTriggerCache().refreshObject(monitor, getDatabase(), this);
    }

    @NotNull
    @Override
    protected String getDescriptionStatement() {
        return SQLServerUtils.getLevelCommentStatement(database, getDescription(), false, "trigger", getName());
    }

}
