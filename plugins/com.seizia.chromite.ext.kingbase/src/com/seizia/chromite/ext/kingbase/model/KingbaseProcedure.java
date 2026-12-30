/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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

package com.seizia.chromite.ext.kingbase.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.kingbase.KingbaseUtils;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * KingbaseES routine.
 *
 * 설계: the argument defaults ({@code sys_get_expr(proargdefaults, 0)}, one text for the whole list) are split as the
 * PostgreSQL routine splits them ({@link PostgreUtils#splitExpressionList}), so both read the same server text alike.
 * The signature in SQL writes argument types as the PostgreSQL routine does ({@link PostgreProcedure#makeOverloadedName}).
 * The declaration the app writes ({@link #generateFunctionDeclaration}) quotes parameter names as the PostgreSQL
 * routine does, so that names such as "select" or "Weird Arg" stay names, and writes the RETURNS type and the TABLE column
 * types as the PostgreSQL routine does ({@link PostgreProcedure#getReturnTypeNameInSQL}), and its SET clauses
 * ({@link PostgreProcedure#appendConfigurationInSQL}) and its AS clause ({@link PostgreProcedure#appendBodyInSQL}: probin of a C
 * function, then prosrc as it is in a dollar quote it does not contain), so that both servers keep one rule. The KingbaseES
 * dialect is the PostgreSQL dialect ({@code KingbaseDialect}), whose dollar quotes take a tag.
 * The routine is refreshed through the schema's KingbaseES cache it was listed from ({@link #refreshObject}), not the
 * PostgreSQL routine cache, which is never read for KingbaseES and keys routines by signature. That cache finds the routine
 * by OID, so a routine dropped and created again elsewhere has a new OID and its node is removed on Refresh.
 * An aggregate's definition ({@code sys_aggregate}) is read by the routine's OID, as the PostgreSQL routine reads it: the name
 * alone is ambiguous when aggregates of one name take different argument types. A definition the OID no longer finds is
 * {@link PostgreUtils#makeDefinitionNotFoundError}; INITCOND is written as the PostgreSQL routine writes it
 * ({@link PostgreProcedure#getInitialConditionInSQL}). An aggregate that could not be read is the PostgreSQL routine's one-line
 * read error comment ({@link PostgreProcedure#makeAggregateReadErrorComment}), and the delimiter after the definition is the
 * PostgreSQL routine's ({@link PostgreProcedure#getDefinitionEnd}), which writes none after that comment.
 * The definition read from the server ({@code sys_get_functiondef}, or the aggregate's text), or written by the user for a new
 * routine, is the PostgreSQL routine's {@code body} ({@link PostgreProcedure#setObjectDefinitionText},
 * {@link PostgreProcedure#getBody}): one field for the DDL tab, the source the user edits and the CREATE statement of the routine
 * manager. It is dropped when the routine is renamed ({@link PostgreProcedure#setName}) and read again when the DDL generator asks
 * for a refresh ({@link DBPScriptObject#OPTION_REFRESH}); a function definition the OID no longer finds is
 * {@link PostgreUtils#makeDefinitionNotFoundError}, as for PostgreSQL.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the defaults are split by SQL quoting and brackets instead of as a CSV line, which gave defaults
 *   with a comma or line break to the wrong parameters (defect 467, docs/chromite/postgresql-routine-defaults.md).
 * - 2026-12-19 Chromite: the signature in SQL writes argument types quoted and schema-qualified as in DDL, not the bare
 *   names of public and catalog types (defect 468, docs/chromite/postgresql-routine-signature.md).
 * - 2026-12-19 Chromite: parameter names in the declaration (arguments and TABLE columns) are quoted where needed; they
 *   were written bare (defect 470, docs/chromite/postgresql-type-names-in-sql.md).
 * - 2026-12-19 Chromite: the declaration writes the RETURNS and TABLE column types as in DDL, not their bare names (defect 471,
 *   docs/chromite/postgresql-routine-signature.md).
 * - 2026-12-20 Chromite: refreshed through the schema's KingbaseES procedure cache; the PostgreSQL routine cache gave null and
 *   removed the node of a routine that exists (defect 518, docs/chromite/navigator-refresh-dropped-object.md).
 * - 2026-12-20 Chromite: an aggregate's definition is read by its OID, and a definition the OID no longer finds is an error; it
 *   was looked up by name ({@code ?::regproc}), which fails when the name is overloaded, and a missing row became the text
 *   "null". A text INITCOND is a string literal of the dialect and INITCOND '' is written; a quote ended the literal and ''
 *   was left out (defect 524, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the SET clauses of the declaration are the PostgreSQL routine's
 *   ({@link PostgreProcedure#appendConfigurationInSQL}); the copy here put the value between quotes as it was, so a quote or a
 *   backslash broke the DDL, a value with a unit was written bare and a search_path list became one name (defect 525,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the object type in SQL is {@link PostgreProcedureKind#getKeyword}, as for PostgreSQL; a window
 *   function's DROP, COMMENT ON, ALTER ... OWNER TO and declaration said WINDOW. A routine of kind 'w' is a window function
 *   (the Window property and the declaration's WINDOW) whether or not the server gives proiswindow, as for PostgreSQL
 *   (defect 527, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the AS clause of the declaration is the PostgreSQL routine's ({@link PostgreProcedure#appendBodyInSQL})
 *   and probin is read; the body was written between $$ with a line break and a tab around it and probin was left out, so an
 *   internal or C function was rejected, a body with $$ in it broke the declaration, and the other bodies changed (defect 530,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the definition is the PostgreSQL routine's body, dropped on rename and read again on refresh; a field of
 *   this class hid it, so after a rename the DDL tab and Modify kept the old name and a refresh kept the old definition. A function
 *   definition the OID no longer finds is an error; it was the text "null" (defect 532, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: an aggregate that could not be read is the PostgreSQL routine's one-line read error comment with no
 *   delimiter after it; it was two comment lines with the raw message, whose own line breaks left its other lines as SQL, and
 *   a ";" at the end of the last line (defect 534, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 * - 2026-12-30 Chromite: 선언의 언어 이름을 필요하면 따옴표로 쌈 (작업 1344, docs/chromite/quoted-names.md)
 */
public class KingbaseProcedure extends PostgreProcedure{
    private static final Log log = Log.getLog(KingbaseProcedure.class);

    public long propackageid;
    public String prokind;
    public String procSrc;
    public PostgreProcedureKind kind;
    
    enum TransitionModifies {
        r("READ_ONLY"),
        s("SHAREABLE"),
        w("READ_WRITE");

        private final String keyword;

        TransitionModifies(String keyword) {
            this.keyword = keyword;
        }
    }

    public long getPropackageid() {
        return propackageid;
    }

    public KingbaseProcedure(PostgreSchema schema) {
        super(schema);
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (getContainer() instanceof KingbaseSchema schema) {
            return schema.getKingbaseProceduresCache().refreshObject(monitor, schema, this);
        }
        return super.refreshObject(monitor);
    }

    public KingbaseProcedure(DBRProgressMonitor monitor, PostgreSchema schema, ResultSet dbResult) {
        super(schema);
        this.persisted = true;
        this.propackageid = JDBCUtils.safeGetLong(dbResult, "propackageid");
        this.procSrc = JDBCUtils.safeGetString(dbResult, "prosrc");
        loadInfo(monitor, dbResult);
    }
    
    private void loadInfo(DBRProgressMonitor monitor, ResultSet dbResult) {
        this.oid = JDBCUtils.safeGetLong(dbResult, "poid");
        setName(JDBCUtils.safeGetString(dbResult, "proname"));
        this.ownerId = JDBCUtils.safeGetLong(dbResult, "proowner");
        this.languageId = JDBCUtils.safeGetLong(dbResult, "prolang");
        this.execCost = JDBCUtils.safeGetFloat(dbResult, "procost");
        this.estRows = JDBCUtils.safeGetFloat(dbResult, "prorows");
        Number[] allArgTypes = PostgreUtils.safeGetNumberArray(dbResult, "proallargtypes");
        String[] argNames = PostgreUtils.safeGetStringArray(dbResult, "proargnames");
        argTypesJudge(allArgTypes, dbResult, monitor, argNames);
        try {
            String argDefaultsString = JDBCUtils.safeGetString(dbResult, "arg_defaults");
            String[] argDefaults = null;
            argDefaults = argDefaultsJudge(argDefaultsString, argDefaults);
            paramsSetDefaultValue(argDefaults);
        } catch (Exception e) {
            log.error("Error parsing parameters defaults", e);
        }

        this.overloadedName = makeOverloadedName(getSchema(), getName(), params, false, false, false);
        final long varTypeId = JDBCUtils.safeGetLong(dbResult, "provariadic");
        varArrayType(varTypeId, monitor);
        this.procTransform = JDBCUtils.safeGetString(dbResult, "protransform");
        this.isAggregate = JDBCUtils.safeGetBoolean(dbResult, "proisagg");
        this.isWindow = JDBCUtils.safeGetBoolean(dbResult, "proiswindow");
        this.isSecurityDefiner = JDBCUtils.safeGetBoolean(dbResult, "prosecdef");
        this.leakproof = JDBCUtils.safeGetBoolean(dbResult, "proleakproof");
        this.isStrict = JDBCUtils.safeGetBoolean(dbResult, "proisstrict");
        this.returnsSet = JDBCUtils.safeGetBoolean(dbResult, "proretset");
        try {
            String provolatile = JDBCUtils.safeGetString(dbResult, "provolatile");
            this.procVolatile = provolatile == null ? null : ProcedureVolatile.valueOf(provolatile);
        } catch (IllegalArgumentException e) {
            log.debug(e);
        }
        
        final long retTypeId = JDBCUtils.safeGetLong(dbResult, "prorettype");
        returnTypeJudge(retTypeId, monitor);
        this.procSrc = JDBCUtils.safeGetString(dbResult, "prosrc");
        this.procBin = JDBCUtils.safeGetString(dbResult, "probin");
        this.description = JDBCUtils.safeGetString(dbResult, "description");
        this.acl = JDBCUtils.safeGetObject(dbResult, "proacl");
        this.config = PostgreUtils.safeGetStringArray(dbResult, "proconfig");
        PostgreDataSource dataSource = getDataSource();
        procedureJudge(dataSource, dbResult);
    
    }
    
    private void argTypesJudge(Number[] allArgTypes, ResultSet dbResult, DBRProgressMonitor monitor, String[] argNames) {
        if (!ArrayUtils.isEmpty(allArgTypes)) {
            String[] argModes = PostgreUtils.safeGetStringArray(dbResult, "proargmodes");
            allArgTypesJudge(allArgTypes, monitor, argNames, argModes);

        } else {
            long[] inArgTypes = KingbaseUtils.getIdVector(JDBCUtils.safeGetObject(dbResult, "proargtypes"));
            inArgTypesJudge(inArgTypes, monitor, argNames);
        }
    }
    
    private void allArgTypesJudge(Number[] allArgTypes, DBRProgressMonitor monitor, String[] argNames, String[] argModes) {
        for (int i = 0; i < allArgTypes.length; i++) {
            final long paramType = allArgTypes[i].longValue();
            final PostgreDataType dataType = container.getDatabase().getDataType(monitor, paramType);
            if (dataType == null) {
                log.warn("Parameter data type [" + paramType + "] not found");
                continue;
            }
            String paramName = argNames == null || argNames.length < allArgTypes.length ? "$" + (i + 1) : argNames[i];
            ArgumentMode mode = ArgumentMode.i;
            if (argModes != null && argModes.length == allArgTypes.length) {
                try {
                    mode = ArgumentMode.valueOf(argModes[i]);
                } catch (IllegalArgumentException e) {
                    log.debug(e);
                }
            }
            params.add(new PostgreProcedureParameter(
                this,
                paramName,
                dataType,
                mode,
                i + 1
            ));
        }
    }
    
    private String[] argDefaultsJudge(String argDefaultsString, String[] argDefaults) {
        String[] newArgDefaults = argDefaults;
        if (!CommonUtils.isEmpty(argDefaultsString)) {
            try {
                newArgDefaults = PostgreUtils.splitExpressionList(argDefaultsString);
            } catch (DBCException e) {
                log.debug("Error parsing function parameters defaults", e);
            }
        }
        return newArgDefaults;
    }
    
    private void paramsSetDefaultValue(String[] argDefaults) {
        if (argDefaults != null && argDefaults.length > 0) {
            // Assign defaults to last X arguments
            int paramsAssigned = 0;
            for (int i = params.size() - 1; i >= 0; i--) {
                DBSProcedureParameterKind parameterKind = params.get(i).getParameterKind();
                if (parameterKind == DBSProcedureParameterKind.OUT 
                        || parameterKind == DBSProcedureParameterKind.TABLE 
                        || parameterKind == DBSProcedureParameterKind.RETURN) {
                    continue;
                }
                params.get(i).setDefaultValue(argDefaults[argDefaults.length - 1 - paramsAssigned]);
                paramsAssigned++;
                if (paramsAssigned >= argDefaults.length) {
                    break;
                }
            }
        }
    }
    
    private void inArgTypesJudge(long[] inArgTypes, DBRProgressMonitor monitor, String[] argNames) {
        if (!ArrayUtils.isEmpty(inArgTypes)) {
            for (int i = 0; i < inArgTypes.length; i++) {
                long paramType = inArgTypes[i];
                final PostgreDataType dataType = container.getDatabase().getDataType(monitor, paramType);
                if (dataType == null) {
                    log.warn("Parameter data type [" + paramType + "] not found");
                    continue;
                }
                String paramName = argNames == null || argNames.length < inArgTypes.length ? "$" + (i + 1) : argNames[i];
                PostgreProcedureParameter param = new PostgreProcedureParameter(
                    this, paramName, dataType, ArgumentMode.i, i + 1);
                params.add(param);
            }
        }
    }
    
    private void procedureJudge(PostgreDataSource dataSource, ResultSet dbResult) {
        if (dataSource.getServerType().supportsStoredProcedures()) {
            String proKind = JDBCUtils.safeGetString(dbResult, "prokind");
            kind = CommonUtils.valueOf(PostgreProcedureKind.class, proKind, PostgreProcedureKind.f);
            kindAJudge();
        } else {
            kindJudge(dbResult);
        }
    }
    
    private void varArrayType(long varTypeId, DBRProgressMonitor monitor) {
        if (varTypeId != 0) {
            varArrayType = container.getDatabase().getDataType(monitor, varTypeId);
        }
    }
    
    private void returnTypeJudge(long retTypeId, DBRProgressMonitor monitor) {
        if (retTypeId != 0) {
            returnType = container.getDatabase().getDataType(monitor, retTypeId);
        }
    }
    
    private void kindAJudge() {
        if (kind == PostgreProcedureKind.a) {
            isAggregate = true;
        } else if (kind == PostgreProcedureKind.w) {
            isWindow = true;
        }
    }
    
    private void kindJudge(ResultSet dbResult) {
        if (isAggregate) {
            kind = PostgreProcedureKind.a;
        } else if (isWindow) {
            kind = PostgreProcedureKind.w;
        } else {
            boolean isProcedure = false;
            try {
                isProcedure = dbResult.getBoolean("prosp");
            } catch (SQLException e) {
                log.debug("Error get procedure.", e);
            }
            if (isProcedure) {
                kind = PostgreProcedureKind.p;
            } else {
                kind = PostgreProcedureKind.f;
            }
        }
    }

    @Property(viewable = false, order = 3)
    public PostgreProcedureKind getKind() {
        return kind;
    }

    public void setKind(PostgreProcedureKind kind) {
        this.kind = kind;
    }

    @Override
    public DBSProcedureType getProcedureType() {
        switch (kind) {
            case f:
            case a:
            case w:
                return DBSProcedureType.FUNCTION;
            default:
                return DBSProcedureType.PROCEDURE;
        }
    }

    @Override
    public void setName(@NotNull String name) {
        super.setName(name);
        this.overloadedName = makeOverloadedName(getSchema(), getName(), params, false, false, false);
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        boolean omitHeader = CommonUtils.getOption(options, OPTION_DEBUGGER_SOURCE);
        String procDDL = omitHeader || CommonUtils.getOption(options, OPTION_SKIP_DROPS) ?
            "" :
            SQLUtils.toCommentLines(getDataSource(), "DROP " + getProcedureTypeName() + " " + getFullQualifiedSignature() + ";") + "\n\n";
        if (isPersisted() && (!getDataSource().getServerType().supportsFunctionDefRead() || omitHeader) && !isAggregate) {
            procSrcJudge(monitor);
            procDDL += omitHeader ? procSrc : generateFunctionDeclaration(getLanguage(monitor), getReturnTypeNameInSQL(), procSrc);
        } else {
            bodyJudge(monitor, options);
            procDDL += body;
        }
        procDDL = omitHeaderJudge(omitHeader, procDDL, options, monitor);
        return procDDL;
    }
    
    private String bodyJudge(DBRProgressMonitor monitor, Map<String, Object> options) throws DBException {
        // A refresh (the DDL generator asks for one) reads the server's current definition, as for PostgreSQL
        if (body == null || isPersisted() && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            if (!isPersisted()) {
                body = generateFunctionDeclaration(getLanguage(monitor), getReturnTypeNameInSQL(), "\n\t-- Enter function body here\n");
            } else if (oid == 0) {
                // No OID so let's use old (bad) way
                body = this.procSrc;
            } else {
                if (isAggregate) {
                    configureAggregateQuery(monitor);
                } else {
                    try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read procedure body")) {
                        body = JDBCUtils.queryString(session, "SELECT sys_get_functiondef(" + getObjectId() + ")");
                    } catch (SQLException e) {
                        throw new DBException("Error reading procedure body", e);
                    }
                    // NULL: the routine was dropped, or dropped and created again under a new OID, since it was read
                    if (body == null) {
                        throw PostgreUtils.makeDefinitionNotFoundError(this);
                    }
                }
            }
        }
        return body;
    }
    
    private String procSrcJudge(DBRProgressMonitor monitor) throws DBException {
        if (procSrc == null) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read procedure body")) {
                procSrc = JDBCUtils.queryString(session, "SELECT prosrc FROM sys_proc where oid = ?", getObjectId());
            } catch (SQLException e) {
                throw new DBException("Error reading procedure body", e);
            }
        }
        return procSrc;
    }
    
    private String omitHeaderJudge(boolean omitHeader, String procDDL, Map<String, Object> options, 
            DBRProgressMonitor monitor) throws DBException {
        String newProcDDL = procDDL;
        if (this.isPersisted() && !omitHeader) {
            newProcDDL += getDefinitionEnd() + "\n";

            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS) && !CommonUtils.isEmpty(getDescription())) {
                newProcDDL += "\nCOMMENT ON " + getProcedureTypeName() + " " 
                    + getFullQualifiedSignature() + " IS " + SQLUtils.quoteString(this, getDescription()) + ";\n";
            }

            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PERMISSIONS)) {
                List<DBEPersistAction> actions = new ArrayList<>();
                PostgreUtils.getObjectGrantPermissionActions(monitor, this, actions, options);
                newProcDDL += "\n" + SQLUtils.generateScript(getDataSource(), actions.toArray(new DBEPersistAction[0]), false);
            }
        }
        return newProcDDL;
    }

    private void configureAggregateQuery(DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read aggregate function body")) {
            String query = "SELECT (sys_identify_object('sys_proc'::regclass, aggfnoid, 0)).identity,\n" +
                "aggtransfn::regproc,\n" +
                "format_type(aggtranstype, NULL) as aggtranstype,\n" +
                "CASE aggfinalfn WHEN '-'::regproc THEN NULL ELSE aggfinalfn::text END,\n" +
                "CASE aggsortop WHEN 0 THEN NULL ELSE oprname END,\n" +
                "agginitval, " +
                "aggmtransfn, aggminvtransfn,\n" +
                "aggfinalextra, aggmfinalextra, aggserialfn, aggdeserialfn, aggmfinalfn,\n" +
                "format_type(aggmtranstype, NULL) as aggmtranstype\n" +
                ",aggfinalmodify, aggmfinalmodify " +
                "FROM sys_aggregate\n" +
                "LEFT JOIN sys_operator ON sys_operator.oid = aggsortop\n" +
                "WHERE aggfnoid = ?";
            try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
                // By OID: the name alone is ambiguous when aggregates of one name take different argument types
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        String fullName = JDBCUtils.safeGetString(dbResult, "identity");
                        String aggtransfn = JDBCUtils.safeGetString(dbResult, "aggtransfn"); // Transition function

                        // Data type of the aggregate function's internal transition (state) data
                        String aggtranstype = JDBCUtils.safeGetString(dbResult, "aggtranstype");
                        TransitionModifies finalmodify;
                        TransitionModifies mfinalmodify;
                        finalmodify = TransitionModifies.valueOf(
                                JDBCUtils.safeGetString(dbResult, "aggfinalmodify"));
                        mfinalmodify = TransitionModifies.valueOf(
                                JDBCUtils.safeGetString(dbResult, "aggmfinalmodify")); // For the aggmfinalfn
                        boolean finalextra = JDBCUtils.safeGetBoolean(dbResult, "aggfinalextra"); // arguments to aggfinalfn
                        

                        StringBuilder aggregateBody = new StringBuilder("CREATE OR REPLACE AGGREGATE ");
                        final String delim = ",\n\t";
                        final String notResult = "-";
                        aggregateBody.append(fullName).append(" (\n")
                            .append("\tSFUNC = ").append(aggtransfn).append(delim)
                            .append("STYPE = ").append(aggtranstype);
                        String aggfinalfn = JDBCUtils.safeGetString(dbResult, "aggfinalfn"); // Final function
                        aggfinalfnJudge(aggfinalfn, aggregateBody, finalextra, delim, finalmodify);
                        String serialfn = JDBCUtils.safeGetString(dbResult, "aggserialfn");
                        serialfnJudge(serialfn, aggregateBody, notResult, delim);
                        String deserialfn = JDBCUtils.safeGetString(dbResult, "aggdeserialfn");
                        deserialfnJudge(deserialfn, aggregateBody, notResult, delim);
                        // The initial value of the transition state
                        String initval = JDBCUtils.safeGetString(dbResult, "agginitval");
                        initvalJudge(initval, aggregateBody, delim);
                        // Forward transition function for moving-aggregate mode
                        String mtransfn = JDBCUtils.safeGetString(dbResult, "aggmtransfn");
                        String mtranstype = JDBCUtils.safeGetString(dbResult, "aggmtranstype");
                        mtransfnJudge(mtransfn, mtranstype, notResult, aggregateBody, delim);
                        // Inverse transition function for moving-aggregate mode
                        String minvtransfn = JDBCUtils.safeGetString(dbResult, "aggminvtransfn");
                        minvtransfnJudge(minvtransfn, notResult, aggregateBody, delim);
                        String mfinalfn = JDBCUtils.safeGetString(dbResult, "aggmfinalfn");
                        boolean mfinalextra = JDBCUtils.safeGetBoolean(dbResult, "aggmfinalextra"); // arguments to aggmfinalfn
                        mfinalfnJudge(mfinalfn, notResult, mfinalextra, mfinalmodify, aggregateBody, delim);
                        String oprname = JDBCUtils.safeGetString(dbResult, "oprname"); // Associated sort operator
                        oprNameJudge(oprname, aggregateBody, delim);
                        aggregateBody.append("\n)");
                        body = aggregateBody.toString();
                    } else {
                        // No row: the aggregate was dropped, or dropped and created again under a new OID, since it was read
                        throw PostgreUtils.makeDefinitionNotFoundError(this);
                    }
                }
            }
        } catch (SQLException e) {
            log.debug("Error reading aggregate function body", e);
            body = makeAggregateReadErrorComment(e);
        }
    }
    
    private StringBuilder mfinalfnJudge(String mfinalfn, String notResult, boolean mfinalextra, 
            TransitionModifies mfinalmodify, StringBuilder aggregateBody, String delim) {
        if (CommonUtils.isNotEmpty(mfinalfn) && !notResult.equals(mfinalfn)) {
            aggregateBody.append(delim).append("MFINALFUNC = ").append(mfinalfn);
            mfinalextraJudge(mfinalextra, aggregateBody, delim);
            mfinalmodifyJudge(mfinalmodify, aggregateBody, delim);
        }
        return aggregateBody;
    }
    
    private StringBuilder mfinalextraJudge(boolean mfinalextra, StringBuilder aggregateBody, String delim) {
        if (mfinalextra) {
            aggregateBody.append(delim).append("MFINALFUNC_EXTRA");
        }
        return aggregateBody;
    }
    
    private StringBuilder mfinalmodifyJudge(TransitionModifies mfinalmodify, StringBuilder aggregateBody, String delim) {
        if (mfinalmodify != null) {
            aggregateBody.append(delim).append("MFINALFUNC_MODIFY = ").append(mfinalmodify.keyword);
        }
        return aggregateBody;
    }
    
    private StringBuilder oprNameJudge(String oprname, StringBuilder aggregateBody, String delim) {
        if (CommonUtils.isNotEmpty(oprname)) {
            aggregateBody.append(delim).append("SORTOP = ").append(oprname);
        }
        return aggregateBody;
    }
    
    private StringBuilder minvtransfnJudge(String minvtransfn, String notResult, StringBuilder aggregateBody, String delim) {
        if (CommonUtils.isNotEmpty(minvtransfn) && !notResult.equals(minvtransfn)) {
            aggregateBody.append(delim).append("MINVFUNC = ").append(minvtransfn);
        }
        return aggregateBody;
    }
    
    private StringBuilder mtransfnJudge(String mtransfn, String mtranstype, String notResult, StringBuilder aggregateBody, String delim) {
        if (CommonUtils.isNotEmpty(mtransfn) && !notResult.equals(mtransfn)) {
            aggregateBody.append(delim).append("MSFUNC = ").append(mtransfn);
            mtranstypeJudge(mtranstype, notResult, aggregateBody, delim);
        }
        return aggregateBody;
    }
    
    private StringBuilder mtranstypeJudge(String mtranstype, String notResult, StringBuilder aggregateBody, String delim) {
        if (CommonUtils.isNotEmpty(mtranstype) && !notResult.equals(mtranstype)) {
            aggregateBody.append(delim).append("MSTYPE = ").append(mtranstype);
        }
        return aggregateBody;
    }
    
    private StringBuilder initvalJudge(String initval, StringBuilder aggregateBody, String delim) {
        if (initval != null) {
            aggregateBody.append(delim).append("INITCOND = ").append(getInitialConditionInSQL(initval));
        }
        return aggregateBody;
    }
    
    private StringBuilder aggfinalfnJudge(String aggfinalfn, StringBuilder aggregateBody, 
            boolean finalextra, String delim, TransitionModifies finalmodify) {
        if (CommonUtils.isNotEmpty(aggfinalfn)) {
            aggregateBody.append(delim).append("FINALFUNC = ").append(aggfinalfn);
            finalextraJudge(aggregateBody, finalextra, delim);
            finalmodifyJudge(aggregateBody, finalmodify, delim);
        }
        return aggregateBody;
    }
    
    private StringBuilder finalextraJudge(StringBuilder aggregateBody, boolean finalextra, String delim) {
        if (finalextra) {
            aggregateBody.append(delim).append("FINALFUNC_EXTRA");
        }
        return aggregateBody;
    }
    
    private StringBuilder finalmodifyJudge(StringBuilder aggregateBody, TransitionModifies finalmodify, 
            String delim) {
        if (finalmodify != null) {
            aggregateBody.append(delim).append("FINALFUNC_MODIFY = ").append(finalmodify.keyword);
        }
        return aggregateBody;
    }
    
    private StringBuilder serialfnJudge(String serialfn, StringBuilder aggregateBody, String notResult, String delim) {
        if (CommonUtils.isNotEmpty(serialfn) && !notResult.equals(serialfn)) {
            aggregateBody.append(delim).append("SERIALFUNC = ").append(serialfn);
        }
        return aggregateBody;
    }
    
    private StringBuilder deserialfnJudge(String deserialfn, StringBuilder aggregateBody, String notResult, String delim) {
        if (CommonUtils.isNotEmpty(deserialfn) && !notResult.equals(deserialfn)) {
            aggregateBody.append(delim).append("DESERIALFUNC = ").append(deserialfn);
        }
        return aggregateBody;
    }

    protected String generateFunctionDeclaration(PostgreLanguage language, String returnTypeName, String functionBody) {
        String lineSeparator = GeneralUtils.getDefaultLineSeparator();

        StringBuilder decl = new StringBuilder();

        String functionSignature = makeOverloadedName(getSchema(), getName(), params, true, true, true);
        decl.append("CREATE OR REPLACE ").append(getProcedureTypeName()).append(" ")
            .append(DBUtils.getQuotedIdentifier(getContainer())).append(".")
            .append(functionSignature).append(lineSeparator);
        returnJudge(returnTypeName, decl, lineSeparator);
        languageJudge(language, decl, lineSeparator);
        securityJudge(decl, lineSeparator);
        windowJudge(decl, lineSeparator);
        procedureTypeJudge(decl, lineSeparator);
        strictJudge(decl, lineSeparator);
        execCostJudge(decl, lineSeparator);
        estRowsJudge(decl, lineSeparator);
        appendConfigurationInSQL(decl, lineSeparator);
        appendBodyInSQL(decl, functionBody, lineSeparator);
        return decl.toString();
    }
    
    private StringBuilder returnJudge(String returnTypeName, StringBuilder decl, String lineSeparator) {
        if (getProcedureType().hasReturnValue() && !CommonUtils.isEmpty(returnTypeName)) {
            decl.append("\tRETURNS ");
            if (isReturnsSet()) {
                // Check for TABLE parameters and construct
                List<PostgreProcedureParameter> tableParams = getParameters(DBSProcedureParameterKind.TABLE);
                tableParamsJudge(tableParams, decl, returnTypeName);
            } else {
                decl.append(returnTypeName);
            }
            decl.append(lineSeparator);
        }
        return decl;
    }
    
    private StringBuilder tableParamsJudge(List<PostgreProcedureParameter> tableParams, StringBuilder decl, String returnTypeName) {
        if (!tableParams.isEmpty()) {
            decl.append("TABLE (");
            tableParamsSizeJudge(tableParams, decl);
            decl.append(")");
        } else {
            decl.append("SETOF ").append(returnTypeName);
        }
        return decl;
    }
    
    private StringBuilder tableParamsSizeJudge(List<PostgreProcedureParameter> tableParams, StringBuilder decl) {
        for (int i = 0; i < tableParams.size(); i++) {
            PostgreProcedureParameter tp = tableParams.get(i);
            if (i > 0) {
                decl.append(", ");
            }
            decl.append(DBUtils.getQuotedIdentifier(getDataSource(), tp.getName())).append(" ")
                .append(tp.getParameterType().getFullyQualifiedName(DBPEvaluationContext.DDL));
        }
        return decl;
    }
    
    private StringBuilder languageJudge(PostgreLanguage language, StringBuilder decl, String lineSeparator) {
        if (language != null) {
            decl.append("\tLANGUAGE ").append(getLanguageNameInSQL(language)).append(lineSeparator);
        }
        return decl;
    }
    
    private StringBuilder securityJudge(StringBuilder decl, String lineSeparator) {
        if (isSecurityDefiner()) {
            decl.append("\tSECURITY DEFINER").append(lineSeparator);
        }
        return decl;
    }
    
    private StringBuilder windowJudge(StringBuilder decl, String lineSeparator) {
        if (isWindow()) {
            decl.append("\tWINDOW").append(lineSeparator);
        }
        return decl;
    }
    
    private StringBuilder strictJudge(StringBuilder decl, String lineSeparator) {
        if (isStrict) {
            decl.append("\tSTRICT").append(lineSeparator);
        }
        return decl;
    }
    
    private StringBuilder procedureTypeJudge(StringBuilder decl, String lineSeparator) {
        if (getProcedureType() == DBSProcedureType.FUNCTION && procVolatile != null) {
            decl.append("\t").append(procVolatile.getCreateClause()).append(lineSeparator);
        }
        return decl;
    }
    
    private StringBuilder execCostJudge(StringBuilder decl, String lineSeparator) {
        if (execCost > 0 && execCost != DEFAULT_COST) {
            decl.append("\tCOST ").append(CommonUtils.niceFormatFloat(execCost)).append(lineSeparator);
        }
        return decl;
    }
    
    private StringBuilder estRowsJudge(StringBuilder decl, String lineSeparator) {
        if (estRows > 0 && estRows != DEFAULT_EST_ROWS) {
            decl.append("\tROWS ").append(CommonUtils.niceFormatFloat(estRows)).append(lineSeparator);
        }
        return decl;
    }
    
    @Property(category = CAT_PROPS, viewable = true, order = 11)
    public PostgreLanguage getLanguage(DBRProgressMonitor monitor) throws DBException {
        return PostgreUtils.getObjectById(monitor, new KingbaseDatabase.LanguageCache(), container.getDatabase(), languageId);
    }

    public static String makeOverloadedName(
        @NotNull PostgreSchema schema,
        @NotNull String name,
        @NotNull List<PostgreProcedureParameter> params,
        boolean quote,
        boolean showParamNames,
        boolean forDDL
    ) {
        final String selfName = (quote ? DBUtils.getQuotedIdentifier(schema.getDataSource(), name) : name);
        final StringJoiner signature = new StringJoiner(", ", "(", ")");

        // Function signature may only contain a limited set of arguments inside parenthesis.
        // Examples of such arguments are: 'in', 'out', 'inout' and 'variadic'.
        // In our case, they all have associated keywords, so we could abuse it.
        final List<PostgreProcedureParameter> keywordParams = params.stream()
            .filter(x -> x.getArgumentMode().getKeyword() != null)
            .toList();

        // In general, 'in' arguments may contain only the type without the keyword because it's implied.
        // It's a shorthand for procedures that accept a set of arguments and return nothing, making its
        // signature slightly shorter. On the other hand, if procedure has mixed set of argument types,
        // we want to always include the keyword to avoid ambiguity.
        final boolean allIn = keywordParams.stream()
            .allMatch(x -> x.getArgumentMode() == ArgumentMode.i);

        for (PostgreProcedureParameter param : keywordParams) {
            final StringJoiner parameter = new StringJoiner(" ");
            if (!allIn) {
                parameter.add(param.getArgumentMode().getKeyword());
            }
            if (showParamNames) {
                String paramName = param.getName();
                if (forDDL && paramName.startsWith("$")) {
                    // Old PG versions. Skip this specific case, because it is not name, but param order number
                } else {
                    parameter.add(quote ? DBUtils.getQuotedIdentifier(schema.getDataSource(), paramName) : paramName);
                }
            }
            final PostgreDataType dataType = param.getParameterType();
            final PostgreSchema typeContainer = dataType.getParentObject();
            if (quote) {
                // SQL text: the type as the data type model writes it in DDL, as PostgreProcedure#makeOverloadedName
                parameter.add(dataType.getFullyQualifiedName(DBPEvaluationContext.DDL));
            } else if (typeContainer.isPublicSchema() || typeContainer.isCatalogSchema()) {
                parameter.add(dataType.getName());
            } else {
                parameter.add(dataType.getFullyQualifiedName(DBPEvaluationContext.DDL));
            }
            String paramDefaultValue = param.getDefaultValue();
            if (forDDL && CommonUtils.isNotEmpty(paramDefaultValue)) {
                parameter.add("DEFAULT").add(paramDefaultValue);
            }
            signature.add(parameter.toString());
        }

        return selfName + signature;
    }

    @Nullable
    @Override
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 200)
    public String getDescription() {
        return super.getDescription();
    }

    public String getFullQualifiedSignature() {
        return DBUtils.getQuotedIdentifier(getContainer()) + "." +
            makeOverloadedName(getSchema(), getName(), params, true, false, false);
    }

    /**
     * The object type that SQL statements name this routine with ({@link PostgreProcedureKind#getKeyword}), from this class's
     * own kind.
     */
    @Override
    public String getProcedureTypeName() {
        return kind.getKeyword();
    }

    @Override
    public String generateChangeOwnerQuery(@NotNull String owner, @NotNull Map<String, Object> options) {
        return "ALTER " + this.getProcedureTypeName() + " " + this.getFullQualifiedSignature() + " OWNER TO " + owner;
    }


}
