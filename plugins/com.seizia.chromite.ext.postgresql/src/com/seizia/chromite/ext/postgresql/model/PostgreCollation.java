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
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * PostgreCollation
 *
 * 변경 이력:
 * - 2026-12-30 Chromite: {@link #getSchemaPrefixInSQL(DBRProgressMonitor)} (작업 1343, docs/chromite/quoted-names.md)
 */
public class PostgreCollation extends PostgreInformation {

    private PostgreDatabase database;
    private PostgreSchema schema;
    private long schemaId;
    private long oid;
    private String name;
    private long ownerId;
    private String provider;
    private long encodingId;
    private String collate;
    private String ctype;

    public PostgreCollation(DBRProgressMonitor monitor, PostgreDatabase database, ResultSet dbResult)
        throws SQLException, DBException {
        super(database);
        this.database = database;
        this.loadInfo(monitor, dbResult);
    }

    private void loadInfo(DBRProgressMonitor monitor, ResultSet dbResult)
        throws SQLException, DBException {
        this.oid = JDBCUtils.safeGetLong(dbResult, "oid");
        this.name = JDBCUtils.safeGetString(dbResult, "collname");
        this.schemaId = JDBCUtils.safeGetLong(dbResult, "collnamespace");
        this.schema = database.getSchema(monitor, schemaId);
        this.ownerId = JDBCUtils.safeGetLong(dbResult, "collowner");
        if (getDataSource().isServerVersionAtLeast(10, 0)) {
            this.provider = JDBCUtils.safeGetString(dbResult, "collprovider");
        }
        this.encodingId = JDBCUtils.safeGetLong(dbResult, "collencoding");
        this.collate = JDBCUtils.safeGetString(dbResult, "collcollate");
        this.ctype = JDBCUtils.safeGetString(dbResult, "collctype");
    }

    @NotNull
    @Property(viewable = true, order = 1)
    public PostgreSchema getSchema() {
        return schema;
    }

    /**
     * Whether its name alone names it in a statement.
     */
    public boolean isInCatalogSchema() {
        return schema == null || PostgreConstants.CATALOG_SCHEMA_NAME.equals(schema.getName());
    }

    /**
     * The schema and the dot before its name in a statement, empty for pg_catalog.
     */
    @NotNull
    public String getSchemaPrefixInSQL(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getSchemaPrefixInSQL(monitor, schemaId);
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 2)
    public String getName()
    {
        return name;
    }

    @Property(viewable = true, order = 3)
    public PostgreRole getOwnerId(DBRProgressMonitor monitor) throws DBException {
        return database.getRoleById(monitor, ownerId);
    }

    @Property(viewable = true, order = 5)
    public String getProvider() {
        return provider;
    }

    @Property(viewable = true, order = 6)
    public long getEncodingId() {
        return encodingId;
    }

    @Property(viewable = true, order = 7)
    public String getCollate() {
        return collate;
    }

    @Property(viewable = true, order = 8)
    public String getCtype() {
        return ctype;
    }

    @Property(viewable = false, order = 50)
    @Override
    public long getObjectId() {
        return oid;
    }

    @Nullable
    @Override
    public String getDescription()
    {
        return null;
    }

    @Override
    public DBSObject getParentObject()
    {
        return database;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource() {
        return database.getDataSource();
    }

    @Override
    public boolean isPersisted() {
        return true;
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return database;
    }

}
