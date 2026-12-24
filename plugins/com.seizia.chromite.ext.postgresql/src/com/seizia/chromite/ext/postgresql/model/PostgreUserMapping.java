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
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

/**
 * PostgreUserMapping
 *
 * Change history:
 * - 2026-12-25 Chromite: the DDL quotes the names, writes PUBLIC for the mapping of all users and leaves out an empty OPTIONS
 *   (defect 713, docs/chromite/postgresql-foreign-options.md).
 */
public class PostgreUserMapping extends PostgreInformation implements PostgreScriptObject {

    private long oid;
    private PostgreForeignServer foreignServer;
    private long userId;
    private String name;
    private String[] serverOptions;
    private String[] userMappingOptions;

    public PostgreUserMapping(PostgreForeignServer foreignServer, ResultSet dbResult)
        throws SQLException
        {
            super(foreignServer.getDatabase());
            this.foreignServer = foreignServer;
            this.loadInfo(dbResult);
        }


    private void loadInfo(ResultSet dbResult)
        throws SQLException
    {
        this.oid = JDBCUtils.safeGetLong(dbResult, "oid");
        this.userId = JDBCUtils.safeGetLong(dbResult, "umuser");
        this.name = JDBCUtils.safeGetString(dbResult, "usename");
        this.serverOptions = PostgreUtils.safeGetStringArray(dbResult, "srvoptions");
        this.userMappingOptions = PostgreUtils.safeGetStringArray(dbResult, "umoptions");
    }

    @Override
    public long getObjectId() {
        return oid;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 3)
    public String getName()
    {
        return name;
    }

    @Property(viewable = true, order = 4)
    public String[] getServerOptions() {
        return serverOptions;
    }

    @Property(viewable = true, order = 5)
    public String[] getUserMappingOptions() {
        return userMappingOptions;
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // The catalog has no role (0) for the mapping of all users
        String userName = userId == 0 ? "PUBLIC" : DBUtils.getQuotedIdentifier(this);
        String serverName = DBUtils.getQuotedIdentifier(foreignServer);
        return
            "-- User Mapping: " + CommonUtils.getSingleLineString(getName()) + "\n\n" +
                "-- DROP USER MAPPING FOR " + CommonUtils.getSingleLineString(userName + " SERVER " + serverName) + ";\n\n" +
                "CREATE USER MAPPING" +
                "\n\tFOR " + userName +
                "\n\tSERVER " + serverName +
                (ArrayUtils.isEmpty(this.userMappingOptions) ? "" :
                    "\n\tOPTIONS " + PostgreUtils.getOptionsString(getDataSource(), this.userMappingOptions));
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {

    }
}
