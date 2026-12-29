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
import com.seizia.chromite.model.sql.SQLDialect;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

/**
 * PostgreForeignDataWrapper
 *
 * Design: the names of the handler and the validator are read together with the wrapper. The DDL names them with their
 * schemas, and the schema of either may be hidden by the connection's filter, where the model has no such function.
 *
 * Change history:
 * - 2026-12-25 Chromite: the DDL quotes the names, names the functions with their schemas and leaves out an empty OPTIONS;
 *   the validator is looked up in its own schema, not the handler's (defect 713, docs/chromite/postgresql-foreign-options.md).
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class PostgreForeignDataWrapper extends PostgreInformation implements PostgreScriptObject {

    private long oid;
    private String name;
    private String[] options;
    private long ownerId;
    private long handlerProcId;
    private long validatorProcId;
    private long handlerSchemaId;
    private String handlerSchemaName;
    private String handlerName;
    private long validatorSchemaId;
    private String validatorSchemaName;
    private String validatorName;

    public PostgreForeignDataWrapper(PostgreDatabase database, ResultSet dbResult)
        throws SQLException
    {
        super(database);
        this.loadInfo(dbResult);
    }

    private void loadInfo(ResultSet dbResult)
        throws SQLException
    {
        this.oid = JDBCUtils.safeGetLong(dbResult, "oid");
        this.name = JDBCUtils.safeGetString(dbResult, "fdwname");
        this.ownerId = JDBCUtils.safeGetLong(dbResult, "fdwowner");
        this.handlerProcId = JDBCUtils.safeGetLong(dbResult, "fdwhandler");
        this.validatorProcId = JDBCUtils.safeGetLong(dbResult, "fdwvalidator");
        this.handlerSchemaId = JDBCUtils.safeGetLong(dbResult, "handler_schema_id");
        this.handlerSchemaName = JDBCUtils.safeGetString(dbResult, "handler_schema_name");
        this.handlerName = JDBCUtils.safeGetString(dbResult, "handler_name");
        this.validatorSchemaId = JDBCUtils.safeGetLong(dbResult, "validator_schema_id");
        this.validatorSchemaName = JDBCUtils.safeGetString(dbResult, "validator_schema_name");
        this.validatorName = JDBCUtils.safeGetString(dbResult, "validator_name");
        this.options = PostgreUtils.safeGetStringArray(dbResult, "fdwoptions");
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 2)
    public String getName()
    {
        return name;
    }

    @Property(viewable = true, order = 5)
    public String[] getOptions() {
        return options;
    }

    @Override
    public long getObjectId() {
        return oid;
    }

    @Property(viewable = false, order = 8)
    public PostgreRole getOwner(DBRProgressMonitor monitor) throws DBException {
        return getDatabase().getRoleById(monitor, ownerId);
    }

    @Property(viewable = false, order = 10)
    public PostgreProcedure getHandler(DBRProgressMonitor monitor) throws DBException {
        return getDatabase().getProcedure(monitor, handlerSchemaId, handlerProcId);
    }

    @Property(viewable = false, order = 10)
    public PostgreProcedure getValidator(DBRProgressMonitor monitor) throws DBException {
        return getDatabase().getProcedure(monitor, validatorSchemaId, validatorProcId);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        String quotedName = DBUtils.getQuotedIdentifier(this);
        return
            "-- Foreign data wrapper: " + CommonUtils.getSingleLineString(getName()) + "\n\n" +
                "-- DROP FOREIGN DATA WRAPPER " + CommonUtils.getSingleLineString(quotedName) + ";\n\n" +
                "CREATE FOREIGN DATA WRAPPER " + quotedName +
                (handlerName == null ? "" : "\n\tHANDLER " + getFunctionNameInSQL(handlerSchemaName, handlerName)) +
                (validatorName == null ? "" : "\n\tVALIDATOR " + getFunctionNameInSQL(validatorSchemaName, validatorName)) +
                (ArrayUtils.isEmpty(this.options) ? "" : "\n\tOPTIONS " + PostgreUtils.getOptionsString(getDataSource(), this.options));
    }

    @NotNull
    private String getFunctionNameInSQL(@NotNull String schemaName, @NotNull String functionName) {
        SQLDialect dialect = getDataSource().getSQLDialect();
        return dialect.getQuotedObjectName(schemaName) + "." + dialect.getQuotedObjectName(functionName);
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {

    }


}
