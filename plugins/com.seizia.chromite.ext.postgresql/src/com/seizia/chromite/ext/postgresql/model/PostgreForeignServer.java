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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Map;

/**
 * PostgreForeignServer
 *
 * Change history:
 * - 2026-12-25 Chromite: the DDL quotes the names, has TYPE and VERSION and leaves out an empty OPTIONS; the user mappings are
 *   read from pg_user_mappings alone, which every user can read, unlike pg_authid (defect 713,
 *   docs/chromite/postgresql-foreign-options.md).
 */
public class PostgreForeignServer extends PostgreInformation implements PostgreScriptObject {

    private long oid;
    private String name;
    private String type;
    private String version;
    private String[] options;
    private long ownerId;
    private long dataWrapperId;
    private UserMappingCache userMappingCache = new UserMappingCache();

    public PostgreForeignServer(PostgreDatabase database) {
        super(database);
    }

    public PostgreForeignServer(PostgreDatabase database, ResultSet dbResult)
        throws SQLException
    {
        super(database);
        this.loadInfo(dbResult);
    }

    private void loadInfo(ResultSet dbResult)
        throws SQLException
    {
        this.oid = JDBCUtils.safeGetLong(dbResult, "oid");
        this.name = JDBCUtils.safeGetString(dbResult, "srvname");
        this.ownerId = JDBCUtils.safeGetLong(dbResult, "srvowner");
        this.dataWrapperId = JDBCUtils.safeGetLong(dbResult, "srvfdw");
        this.type = JDBCUtils.safeGetString(dbResult, "srvtype");
        this.version = JDBCUtils.safeGetString(dbResult, "srvversion");
        this.options = PostgreUtils.safeGetStringArray(dbResult, "srvoptions");
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 2)
    public String getName()
    {
        return name;
    }

    @Property(viewable = true, order = 3)
    public String getType() {
        return type;
    }

    @Property(viewable = true, order = 4)
    public String getVersion() {
        return version;
    }

    @Property(viewable = true, order = 5)
    public String[] getOptions() {
        return options;
    }

    @Override
    public long getObjectId() {
        return oid;
    }

    @Association
    public Collection<PostgreUserMapping> getUserMappings(DBRProgressMonitor monitor) throws DBException {
        return userMappingCache.getAllObjects(monitor, this);
    }

    public PostgreUserMapping getUserMapping(DBRProgressMonitor monitor, long oid) throws DBException {
        return PostgreUtils.getObjectById(monitor, userMappingCache, this, oid);
    }


    static class UserMappingCache extends JDBCObjectCache<PostgreForeignServer, PostgreUserMapping> {

        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull PostgreForeignServer owner)
            throws SQLException
        {
            return session.prepareStatement(
                "SELECT um.umid AS oid,um.umuser,um.usename,fs.srvoptions,um.umoptions" +
                "\nFROM pg_catalog.pg_user_mappings um" +
                "\nJOIN pg_catalog.pg_foreign_server fs ON um.srvid=fs.oid" +
                "\nWHERE fs.oid=" + owner.getObjectId() +
                "\nORDER BY um.usename"
            );
        }

        @Override
        protected PostgreUserMapping fetchObject(@NotNull JDBCSession session, @NotNull PostgreForeignServer owner, @NotNull JDBCResultSet dbResult)
            throws SQLException, DBException
        {
            return new PostgreUserMapping(owner, dbResult);
        }
    }

    @Property(viewable = false, order = 8)
    public PostgreRole getOwner(DBRProgressMonitor monitor) throws DBException {
        return getDatabase().getRoleById(monitor, ownerId);
    }

    @Property(viewable = true, order = 10)
    public PostgreForeignDataWrapper getForeignDataWrapper(DBRProgressMonitor monitor) throws DBException {
        return PostgreUtils.getObjectById(monitor, getDatabase().foreignDataWrapperCache, getDatabase(), dataWrapperId);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        String quotedName = DBUtils.getQuotedIdentifier(this);
        return
            "-- Foreign server: " + CommonUtils.getSingleLineString(getName()) + "\n\n" +
                "-- DROP SERVER " + CommonUtils.getSingleLineString(quotedName) + ";\n\n" +
                "CREATE SERVER " + quotedName +
                (type == null ? "" : "\n\tTYPE " + SQLUtils.quoteString(this, type)) +
                (version == null ? "" : "\n\tVERSION " + SQLUtils.quoteString(this, version)) +
                "\n\tFOREIGN DATA WRAPPER " + DBUtils.getQuotedIdentifier(getForeignDataWrapper(monitor)) +
                (ArrayUtils.isEmpty(this.options) ? "" : "\n\tOPTIONS " + PostgreUtils.getOptionsString(getDataSource(), this.options));
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {

    }

}
