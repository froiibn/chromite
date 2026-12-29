/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.model.DBPSystemInfoObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

/**
 * PostgreSQL informational object
 *
 * 변경 이력:
 * - 2026-12-30 Chromite: {@link #getSchemaPrefixInSQL} (작업 1343, docs/chromite/quoted-names.md)
 */
public abstract class PostgreInformation implements DBSObject, DBPSystemInfoObject, PostgreObject {

    private PostgreDatabase database;

    protected PostgreInformation(PostgreDatabase database)
    {
        this.database = database;
    }

    @Override
    public DBSObject getParentObject()
    {
        return database;
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return database;
    }


    @NotNull
    @Override
    public PostgreDataSource getDataSource()
    {
        return database.getDataSource();
    }

    /**
     * What a statement needs before the name of an object of this schema: the schema and a dot, or nothing for pg_catalog, which
     * the server always searches. The list of schemas need not have the schema.
     */
    @NotNull
    protected final String getSchemaPrefixInSQL(@NotNull DBRProgressMonitor monitor, long schemaId) throws DBException {
        PostgreSchema schema = database.getTypeSchema(monitor, schemaId);
        return schema == null || PostgreConstants.CATALOG_SCHEMA_NAME.equals(schema.getName()) ? "" : DBUtils.getQuotedIdentifier(schema) + ".";
    }

    @Nullable
    @Override
    public String getDescription() {
        return null;
    }

    @Override
    public boolean isPersisted()
    {
        return true;
    }

    @Override
    public String toString()
    {
        return getName();
    }
}
