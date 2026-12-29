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

package com.seizia.chromite.ext.gaussdb.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreProcedure;
import com.seizia.chromite.ext.postgresql.model.PostgreSchema;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * GaussDB routine.
 *
 * 설계: the declaration the app writes itself (a new routine, and servers that give no function definition) writes the RETURNS
 * type as the PostgreSQL routine does ({@link PostgreProcedure#getReturnTypeNameInSQL}): qualified and quoted as in DDL, so that
 * a type such as "a,b", "Other D", "char" or one outside the search path is the routine's own return type.
 *
 * The routine is refreshed through the GaussDB cache it was listed from ({@link #refreshObject}): its package's cache for a
 * package routine, the schema's procedure cache otherwise. The PostgreSQL routine cache is never read for GaussDB and keys
 * routines by signature. The GaussDB caches find the routine by OID, so a routine dropped and created again elsewhere has a
 * new OID and its node is removed on Refresh.
 *
 * The definition read from the server, or written by the user for a new routine, is the PostgreSQL routine's {@code body}
 * ({@link PostgreProcedure#setObjectDefinitionText}, {@link PostgreProcedure#getBody}): one field for the DDL tab, the source the
 * user edits and the CREATE statement of the routine manager. It is dropped when the routine is renamed
 * ({@link PostgreProcedure#setName}) and read again when the DDL generator asks for a refresh
 * ({@link DBPScriptObject#OPTION_REFRESH}), as for PostgreSQL, so that the DDL tab and Modify name the routine as the server does.
 * The server's {@code pg_get_functiondef} gives NULL when the OID finds no routine (dropped, or dropped and created again under a
 * new OID, since it was read); that is {@link PostgreUtils#makeDefinitionNotFoundError} until the routine is refreshed, as for
 * PostgreSQL and KingbaseES. The routine's source ({@code prosrc}) alone is not its definition.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the RETURNS type is written as in DDL; its bare name made RETURNS Other D or SETOF a,d syntax errors and
 *   RETURNS char a bpchar routine (defect 475, docs/chromite/postgresql-routine-signature.md).
 * - 2026-12-20 Chromite: refreshed through the GaussDB cache it was listed from; the PostgreSQL routine cache gave null and
 *   removed the node of a routine that exists (defect 518, docs/chromite/navigator-refresh-dropped-object.md).
 * - 2026-12-20 Chromite: the definition is the PostgreSQL routine's body, dropped on rename and read again on refresh; a field of
 *   this class hid it, so after a rename the DDL tab and Modify kept the old name, a refresh kept the old definition, and the
 *   text set by the editor went to the PostgreSQL field, which the DDL tab did not read (defect 532,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: a definition the OID no longer finds is an error; the source (prosrc) read with the routine took its
 *   place, so the DDL tab of a routine dropped elsewhere showed its body alone with a ";" after it (defect 534,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public class GaussDBProcedure extends PostgreProcedure {
    public long propackageid;
    public String prokind;
    public String procSrc;

    public long getPropackageid() {
        return propackageid;
    }

    public GaussDBProcedure(PostgreSchema schema) {
        super(schema);
    }

    public GaussDBProcedure(DBRProgressMonitor monitor, PostgreSchema schema, ResultSet dbResult) {
        super(monitor, schema, dbResult);
        this.propackageid = JDBCUtils.safeGetLong(dbResult, "propackageid");
        this.procSrc = JDBCUtils.safeGetString(dbResult, "prosrc");
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!(getContainer() instanceof GaussDBSchema schema)) {
            return super.refreshObject(monitor);
        }
        if (propackageid != 0) {
            for (GaussDBPackage gaussDBPackage : schema.packageCache.getCachedObjects()) {
                if (gaussDBPackage.getObjectId() == propackageid) {
                    return gaussDBPackage.getGaussDBProceduresCache().refreshObject(monitor, schema, this);
                }
            }
        }
        return schema.getGaussDBProceduresCache().refreshObject(monitor, schema, this);
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        boolean omitHeader = CommonUtils.getOption(options, OPTION_DEBUGGER_SOURCE);
        String procDDL = omitHeader || CommonUtils.getOption(options, OPTION_SKIP_DROPS) ?
            "" :
            SQLUtils.toCommentLines(getDataSource(), "DROP " + getProcedureTypeName() + " " + getFullQualifiedSignature() + ";") + "\n\n";
        if (isPersisted() && (!getDataSource().getServerType().supportsFunctionDefRead() || omitHeader) && !isAggregate()) {
            procDDL = getObjectDefinitionTextWhenPersisted(monitor, omitHeader, procDDL);
        } else {
            procDDL = getObjectDefinitionTextWhenBodyNull(monitor, options, procDDL);
        }
        if (this.isPersisted() && !omitHeader) {
            procDDL += ";\n";

            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS) && !CommonUtils.isEmpty(getDescription())) {
                procDDL += "\nCOMMENT ON " + getProcedureTypeName() + " " + getFullQualifiedSignature() + " IS "
                    + SQLUtils.quoteString(this, getDescription()) + ";\n";
            }

            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PERMISSIONS)) {
                List<DBEPersistAction> actions = new ArrayList<>();
                PostgreUtils.getObjectGrantPermissionActions(monitor, this, actions, options);
                procDDL += "\n" + SQLUtils.generateScript(getDataSource(), actions.toArray(new DBEPersistAction[0]), false);
            }
        }

        return procDDL;
    }

    private String getObjectDefinitionTextWhenPersisted(DBRProgressMonitor monitor, boolean omitHeader,
        String procDDL) throws DBCException, DBException {
        if (procSrc == null) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read procedure body")) {
                procSrc = JDBCUtils.queryString(session, "SELECT prosrc FROM pg_proc where oid = ?", getObjectId());
            } catch (SQLException e) {
                throw new DBException("Error reading procedure body", e);
            }
        }
        return (procDDL + (omitHeader ? procSrc : generateFunctionDeclaration(getLanguage(monitor), getReturnTypeNameInSQL(), procSrc)));
    }

    private String getObjectDefinitionTextWhenBodyNull(DBRProgressMonitor monitor, Map<String, Object> options, String procDDL)
        throws DBException, DBCException {
        // A refresh (the DDL generator asks for one) reads the server's current definition, as for PostgreSQL
        if (body == null || isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            if (!isPersisted()) {
                body = generateFunctionDeclaration(getLanguage(monitor), getReturnTypeNameInSQL(), "\n\t-- Enter function body here\n");
            } else if (getObjectId() == 0) {
                // No OID so let's use old (bad) way
                body = this.procSrc;
            } else {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read procedure body")) {
                    String res = JDBCUtils.queryString(session, "SELECT pg_get_functiondef(" + getObjectId() + ")");
                    body = res == null ? null : res.substring(4, res.length() - 2);
                } catch (SQLException e) {
                    throw new DBException("Error reading procedure body", e);
                }
                // NULL: the routine was dropped, or dropped and created again under a new OID, since it was read
                if (body == null) {
                    throw PostgreUtils.makeDefinitionNotFoundError(this);
                }
            }
        }

        return (procDDL + body);
    }

}
