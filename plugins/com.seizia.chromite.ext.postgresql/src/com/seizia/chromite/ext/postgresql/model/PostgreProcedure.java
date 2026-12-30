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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.struct.AbstractProcedure;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * PostgreProcedure
 *
 * 설계: the defaults of the arguments come as one text for the whole list ({@code arg_defaults}, the server's
 * {@code pg_get_expr(proargdefaults, 0)}) and belong to the last input arguments (OUT and TABLE arguments have none).
 * The text is split by SQL quoting ({@link PostgreUtils#splitExpressionList}), as it is a list of expressions, not of values.
 * The signature in SQL ({@link #makeOverloadedName} with {@code quote}: DROP, COMMENT ON, ALTER ... OWNER TO / RENAME TO,
 * GRANT) writes each argument type as the data type model writes it in DDL ({@link PostgreDataType#getFullyQualifiedName}),
 * so it names the routine whatever the type names and the search path are; the navigator name keeps the short form.
 * The declaration the app writes itself ({@link #generateFunctionDeclaration}: a new routine, and servers that give no
 * function definition) writes the RETURNS type ({@link #getReturnTypeNameInSQL}) and the TABLE column types the same way, and
 * the SET values as pg_get_functiondef writes them ({@link #appendConfigurationInSQL}), and the body as pg_get_functiondef writes
 * it ({@link #appendBodyInSQL}): the server's prosrc as it is, in a dollar quote it does not contain, after the object file
 * (probin) of a C function. prosrc is the routine's source, the symbol name of an internal or C function: a character added
 * around it changes the routine. The KingbaseES declaration writes its SET clauses and body with the same methods.
 * The definition read from the server ({@code body}) is kept for the next reads, but it names the routine and its schema: it
 * is dropped when the routine is renamed and read again when the DDL generator asks for a refresh
 * ({@link DBPScriptObject#OPTION_REFRESH}, as views do), so the DDL tab and Modify write the server's current names. It is read
 * by the routine's OID, an aggregate's ({@code pg_aggregate}) too: its name alone is ambiguous when the name is overloaded. When
 * the server no longer has it (dropped, or created again under a new OID by another connection) the read fails with
 * {@link PostgreUtils#makeDefinitionNotFoundError} until the routine is refreshed. The refresh reads the
 * routine again by its name and argument types ({@link #hasSameSignature}), which stay when it is created again, and takes the
 * parameters read with it ({@link #setParametersFrom}).
 * An aggregate's initial conditions (INITCOND, MINITCOND) are written as the server keeps them ({@link #getInitialConditionInSQL}):
 * text, in which '' is a value of its own and not NULL.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the defaults are split by SQL quoting and brackets; they were read as a CSV line, so a comma inside a
 *   literal, call or array, or a line break inside a literal, shifted defaults onto the wrong parameters in Object Details
 *   and in the declaration written where the server gives no definition (defect 467, docs/chromite/postgresql-routine-defaults.md).
 * - 2026-12-19 Chromite: the signature in SQL writes argument types quoted and schema-qualified as in DDL; it wrote the bare
 *   names of public and catalog types, so a type such as "a,b", "My Type" or "select" made the DDL tab's DROP line, COMMENT
 *   ON, owner change, GRANT, rename and drop fail (defect 468, docs/chromite/postgresql-routine-signature.md).
 * - 2026-12-19 Chromite: the declaration the app writes itself writes the RETURNS and TABLE column types as in DDL; their bare
 *   names made RETURNS Other D or SETOF a,d syntax errors and RETURNS char a bpchar routine (defect 471,
 *   docs/chromite/postgresql-routine-signature.md).
 * - 2026-12-19 Chromite: the definition read from the server ({@code pg_get_functiondef}) is dropped when the routine is
 *   renamed and read again when the DDL generator asks for a refresh; it was kept from the first read, so after a rename of
 *   the routine or its schema the DDL tab and Modify showed (and would have recreated) the old name (defect 473,
 *   docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: a definition the OID no longer finds ({@code pg_get_functiondef} gives NULL) is an error; it became
 *   the text "null" in the DDL tab, and Modify opened an empty script (defect 503, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-19 Chromite: a refresh finds the routine by its name and argument types and takes the parameters read again; it
 *   looked for the old OID, so a routine another connection created again was dropped from the cache and its node kept the
 *   old OID, whose DDL tab could only ask for a refresh (defect 509, docs/chromite/postgresql-ddl-after-rename.md).
 * - 2026-12-20 Chromite: an aggregate that can't be read is the one-line read error comment, with no delimiter after it
 *   ({@link SQLUtils#getStatementEnd}); it was a comment whose message kept its own line breaks (the lines after the first were
 *   SQL) and ended with a ";" inside the comment (defect 521, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: an aggregate's definition is read by its OID, and a definition the OID no longer finds is the error of
 *   the other routines; it was looked up by name ({@code ?::regproc}), so each of two aggregates of one name with different
 *   argument types was a read error ("more than one function named"), and a refresh after the aggregate was dropped kept the
 *   old definition (defect 523, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: an aggregate's text INITCOND is a string literal of the dialect, INITCOND '' is written, and MINITCOND
 *   is written; a quote in the value ended the literal (the DDL did not run), '' was left out (the aggregate started from NULL)
 *   and MINITCOND was never written (defect 524, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the SET values of the declaration the app writes are string literals of the dialect, a list value
 *   (search_path) one literal per name; the value was put between quotes as it was, so a quote or a backslash broke the DDL, a
 *   value with a unit (1d) was written bare, and a list became one name (defect 525, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the object type in SQL is {@link PostgreProcedureKind#getKeyword}; a window function's DROP, COMMENT
 *   ON, ALTER ... OWNER TO / RENAME TO and declaration said WINDOW and failed (defect 526, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: a window function is a window function from prokind = 'w' too; the flag was read from proiswindow only,
 *   which servers from PostgreSQL 11 no longer have, so the Window property was false and the declaration the app writes left out
 *   WINDOW (defect 527, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the declaration the app writes puts the body as it is in a dollar quote the body does not contain, after
 *   the object file of a C function; it put a line break and a tab around it between $$, so an internal or C function was
 *   rejected ("there is no built-in function named"), a body with $$ in it broke the declaration, and the other bodies changed.
 *   A server type that reports procedures before PostgreSQL 11 (GaussDB, Redshift) keeps aggregates and window functions as
 *   such; its prokind made them functions (defect 528, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the AS clause of the declaration is its own method ({@link #appendBodyInSQL}) so that the KingbaseES
 *   declaration writes its body by the same rule, and the dollar quote takes the kind from {@link #getKind}, which the KingbaseES
 *   routine keeps in its own field; the PostgreSQL text is the same (defect 530, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-20 Chromite: the delimiter after the definition and the comment of an aggregate that could not be read are methods of
 *   their own ({@link #getDefinitionEnd}, {@link #makeAggregateReadErrorComment}) so that the KingbaseES routine writes a failed
 *   aggregate read by the same rule; the PostgreSQL text is the same (defect 534, docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-29 Chromite: a parameter whose type can't be read stays, without its type ({@link #readParameterType}); it was left
 *   out, so the signature was that of another routine, which Schema Compare dropped (task 1187,
 *   docs/chromite/postgresql-unlisted-types.md).
 * - 2026-12-29 Chromite: tells which parameters' types are unread ({@link #getUnreadParts}), so that Schema Compare drops no
 *   routine by an unsure signature (task 1187, same document).
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-30 Chromite: the commented DROP has the comment sign before each line of the name (task 1324,
 *   docs/chromite/script-comments.md)
 * - 2026-12-30 Chromite: the language and the configuration parameters of the declaration are quoted where they need it (task 1334,
 *   docs/chromite/quoted-names.md)
 */
public class PostgreProcedure extends AbstractProcedure<PostgreDataSource, PostgreSchema>
    implements PostgreObject, PostgreScriptObject, PostgrePrivilegeOwner, DBPUniqueObject,
        DBPOverloadedObject, DBPNamedObject2, DBPRefreshableObject, DBPScriptObjectExt2, DBSPartiallyRead {
    private static final Log log = Log.getLog(PostgreProcedure.class);
    private static final String MISSING_AGGREGATE_FUNCTION = "-";
    private static final String PARALLEL_SAFE_CODE = "s";
    private static final String PARALLEL_RESTRICTED_CODE = "r";

    /**
     * Configuration parameters whose value the server keeps as a list of names (GUC_LIST_QUOTE), the list pg_dump uses
     * ({@code variable_is_guc_list_quote}).
     */
    private static final Set<String> LIST_CONFIGURATION_PARAMETERS = Set.of(
        "local_preload_libraries", "search_path", "session_preload_libraries", "shared_preload_libraries", "temp_tablespaces",
        "unix_socket_directories");
    private static final String LANGUAGE_SQL = "sql";
    private static final Pattern CONFIGURATION_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_$]*(\\.[A-Za-z_][A-Za-z0-9_$]*)*");
    private static final Pattern CONFIGURATION_NUMBER = Pattern.compile("-?[0-9]+(\\.[0-9]+)?");

    protected static final String CAT_FLAGS = "Flags";
    protected static final String CAT_PROPS = "Properties";

    public static final float DEFAULT_EST_ROWS = 1000.0f;
    public static final float DEFAULT_COST = 100.0f;

    public enum ProcedureVolatile {
        i("IMMUTABLE"),
        s("STABLE"),
        v("VOLATILE");

        private final String createClause;

        ProcedureVolatile(String createClause) {
            this.createClause = createClause;
        }

        public String getCreateClause() {
            return createClause;
        }
    }

    public enum ArgumentMode {
        i(DBSProcedureParameterKind.IN, "in"),
        o(DBSProcedureParameterKind.OUT, "out"),
        b(DBSProcedureParameterKind.INOUT, "inout"),
        v(DBSProcedureParameterKind.RESULTSET, "variadic"),
        t(DBSProcedureParameterKind.TABLE, null),
        u(DBSProcedureParameterKind.UNKNOWN, null);

        private final DBSProcedureParameterKind parameterKind;
        private final String keyword;

        ArgumentMode(@NotNull DBSProcedureParameterKind parameterKind, @Nullable String keyword) {
            this.parameterKind = parameterKind;
            this.keyword = keyword;
        }

        @NotNull
        public DBSProcedureParameterKind getParameterKind() {
            return parameterKind;
        }

        @Nullable
        public String getKeyword() {
            return keyword;
        }
    }

    enum TransitionModifies {
        r("READ_ONLY"),
        s("SHAREABLE"),
        w("READ_WRITE");

        private final String keyword;

        TransitionModifies(String keyword) {
            this.keyword = keyword;
        }
    }

    protected long oid;
    protected PostgreProcedureKind kind;
    protected String procSrc;
    protected String procBin;
    protected String body;
    protected long ownerId;
    protected long languageId;
    protected float execCost;
    protected float estRows;
    protected PostgreDataType varArrayType;
    protected String procTransform;
    protected boolean isAggregate;
    protected boolean isWindow;
    protected boolean isSecurityDefiner;
    protected boolean leakproof;
    protected boolean isStrict;
    protected boolean returnsSet;
    protected ProcedureVolatile procVolatile;
    protected PostgreDataType returnType;
    protected int[] transformTypes;
    protected String[] config;
    protected Object acl;
    protected String overloadedName;
    protected List<PostgreProcedureParameter> params = new ArrayList<>();
    private List<UnreadPart> unreadParts = List.of();

    public PostgreProcedure(PostgreSchema schema) {
        super(schema, false);
    }

    public PostgreProcedure(
        DBRProgressMonitor monitor,
        PostgreSchema schema,
        ResultSet dbResult)
    {
        super(schema, true);
        loadInfo(monitor, dbResult);
    }

    private void loadInfo(DBRProgressMonitor monitor, ResultSet dbResult) {
        PostgreDataSource dataSource = getDataSource();

        this.oid = JDBCUtils.safeGetLong(dbResult, "poid");
        setName(JDBCUtils.safeGetString(dbResult, "proname"));
        this.ownerId = JDBCUtils.safeGetLong(dbResult, "proowner");
        this.languageId = JDBCUtils.safeGetLong(dbResult, "prolang");
        if (dataSource.isServerVersionAtLeast(8, 3)) {
            this.execCost = JDBCUtils.safeGetFloat(dbResult, "procost");
            this.estRows = JDBCUtils.safeGetFloat(dbResult, "prorows");
        }

        Number[] allArgTypes = PostgreUtils.safeGetNumberArray(dbResult, "proallargtypes");
        String[] argNames = PostgreUtils.safeGetStringArray(dbResult, "proargnames");
        if (!ArrayUtils.isEmpty(allArgTypes)) {
            String[] argModes = PostgreUtils.safeGetStringArray(dbResult, "proargmodes");

            for (int i = 0; i < allArgTypes.length; i++) {
                final PostgreDataType dataType = readParameterType(monitor, i + 1, allArgTypes[i].longValue());
                //String paramName = argNames == null || argNames.length < inArg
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

        } else {
            long[] inArgTypes = PostgreUtils.getIdVector(JDBCUtils.safeGetObject(dbResult, "proargtypes"), dataSource);

            if (!ArrayUtils.isEmpty(inArgTypes)) {
                for (int i = 0; i < inArgTypes.length; i++) {
                    final PostgreDataType dataType = readParameterType(monitor, i + 1, inArgTypes[i]);
                    //String paramName = argNames == null || argNames.length < inArg
                    //String paramName = "$" + (i + 1);
                    String paramName = argNames == null || argNames.length < inArgTypes.length ? "$" + (i + 1) : argNames[i];
                    PostgreProcedureParameter param = new PostgreProcedureParameter(
                        this, paramName, dataType, ArgumentMode.i, i + 1);
                    params.add(param);
                }
            }
        }

        try {
            String argDefaultsString = JDBCUtils.safeGetString(dbResult, "arg_defaults");
            String[] argDefaults = null;
            if (!CommonUtils.isEmpty(argDefaultsString)) {
                try {
                    argDefaults = PostgreUtils.splitExpressionList(argDefaultsString);
                } catch (DBCException e) {
                    log.debug("Error parsing function parameters defaults", e);
                }
            }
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
        } catch (Exception e) {
            log.error("Error parsing parameters defaults", e);
        }

        this.overloadedName = makeOverloadedName(getSchema(), getName(), params, false, false, false);

        if (dataSource.isServerVersionAtLeast(8, 4)) {
            final long varTypeId = JDBCUtils.safeGetLong(dbResult, "provariadic");
            if (varTypeId != 0) {
                varArrayType = container.getDatabase().getDataType(monitor, varTypeId);
            }
        }
        if (dataSource.isServerVersionAtLeast(9, 2) && !dataSource.isServerVersionAtLeast(12, 0)) {
            this.procTransform = JDBCUtils.safeGetString(dbResult, "protransform");
        }
        if (!dataSource.isServerVersionAtLeast(11, 0)) {
            this.isAggregate = JDBCUtils.safeGetBoolean(dbResult, "proisagg");
        }
        if (dataSource.isServerVersionAtLeast(8, 4) && !dataSource.isServerVersionAtLeast(11, 0)) {
            this.isWindow = JDBCUtils.safeGetBoolean(dbResult, "proiswindow");
        }
        this.isSecurityDefiner = JDBCUtils.safeGetBoolean(dbResult, "prosecdef");
        if (dataSource.isServerVersionAtLeast(9, 2)) {
            this.leakproof = JDBCUtils.safeGetBoolean(dbResult, "proleakproof");
        }
        this.isStrict = JDBCUtils.safeGetBoolean(dbResult, "proisstrict");
        this.returnsSet = JDBCUtils.safeGetBoolean(dbResult, "proretset");
        try {
            String provolatile = JDBCUtils.safeGetString(dbResult, "provolatile");
            this.procVolatile = provolatile == null ? null : ProcedureVolatile.valueOf(provolatile);
        } catch (IllegalArgumentException e) {
            log.debug(e);
        }
        {
            final long retTypeId = JDBCUtils.safeGetLong(dbResult, "prorettype");
            if (retTypeId != 0) {
                returnType = container.getDatabase().getDataType(monitor, retTypeId);
            }
        }
        this.procSrc = JDBCUtils.safeGetString(dbResult, "prosrc");
        this.procBin = JDBCUtils.safeGetString(dbResult, "probin");
        this.description = JDBCUtils.safeGetString(dbResult, "description");

        this.acl = JDBCUtils.safeGetObject(dbResult, "proacl");

        if (dataSource.isServerVersionAtLeast(8, 3)) {
            this.config = PostgreUtils.safeGetStringArray(dbResult, "proconfig");
        }

        if (dataSource.getServerType().supportsStoredProcedures()) {
            String proKind = JDBCUtils.safeGetString(dbResult, "prokind");
            kind = CommonUtils.valueOf(PostgreProcedureKind.class, proKind, PostgreProcedureKind.f);
            // From PostgreSQL 11 prokind replaces proisagg and proiswindow
            if (kind == PostgreProcedureKind.a) {
                isAggregate = true;
            } else if (kind == PostgreProcedureKind.w) {
                isWindow = true;
            } else if (isAggregate) {
                // A server type with procedures before PostgreSQL 11 (GaussDB, Redshift): its prokind tells only functions from
                // procedures, or is missing; proisagg and proiswindow, read above, tell the aggregates and window functions
                kind = PostgreProcedureKind.a;
            } else if (isWindow) {
                kind = PostgreProcedureKind.w;
            }
        } else {
            if (isAggregate) {
                kind = PostgreProcedureKind.a;
            } else if (isWindow) {
                kind = PostgreProcedureKind.w;
            } else {
                boolean isProcedure = false;
                try {
                    isProcedure = dbResult.getBoolean("prosp");
                } catch (SQLException e) {
                    // Slip then. This column only persist in special cases
                }
                if (isProcedure) {
                    kind = PostgreProcedureKind.p;
                } else {
                    kind = PostgreProcedureKind.f;
                }
            }
        }
    }

    /**
     * A type that can't be read stands as {@link PostgreDataType#UNKNOWN_TYPE_NAME}: without the parameter the signature would be
     * that of another routine of the name.
     */
    @NotNull
    private PostgreDataType readParameterType(@NotNull DBRProgressMonitor monitor, int position, long typeId) {
        try {
            PostgreDataType dataType = container.getDatabase().readDataType(monitor, typeId, -1);
            if (dataType.getObjectId() == 0) {
                // Only its name is known, and not as the other types' names are written: the signatures can't be compared
                noteUnreadParameter(position, "Data type " + dataType.getName() + " can't be read");
            }
            return dataType;
        } catch (DBException e) {
            log.warn("Can't read parameter type " + typeId + " of " + getName(), e);
            noteUnreadParameter(position, CommonUtils.notEmpty(e.getMessage()));
            return new PostgreDataType(
                Objects.requireNonNullElse(getDatabase().getCatalogSchema(), container), Types.OTHER, PostgreDataType.UNKNOWN_TYPE_NAME);
        }
    }

    private void noteUnreadParameter(int position, @NotNull String reason) {
        unreadParts = new ArrayList<>(unreadParts);
        unreadParts.add(new UnreadPart(Part.PARAMETER, "$" + position, reason));
    }

    @NotNull
    @Override
    public List<UnreadPart> getUnreadParts() {
        return unreadParts;
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return container.getDatabase();
    }

    @Property(viewable = false, order = 3)
    public PostgreProcedureKind getKind() {
        return kind;
    }

    public void setKind(PostgreProcedureKind kind) {
        this.kind = kind;
    }

    @Override
    @Property(order = 5)
    public long getObjectId() {
        return oid;
    }

    @Override
    public DBSProcedureType getProcedureType()
    {
        switch (kind) {
            case f:
            case a:
            case w:
                return DBSProcedureType.FUNCTION;
            default:
                return DBSProcedureType.PROCEDURE;
        }
    }

    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getBody()
    {
        return body;
    }

    @Nullable
    @Override
    public List<PostgreProcedureParameter> getParameters(@NotNull DBRProgressMonitor monitor) {
        return params;
    }

    /**
     * Whether the routine has the same argument types as {@code other}: those of the IN, INOUT and VARIADIC arguments in order
     * (the server's {@code proargtypes}), which tell the overloads of a name apart.
     */
    boolean hasSameSignature(@NotNull PostgreProcedure other) {
        return Arrays.equals(getSignatureTypeIds(), other.getSignatureTypeIds());
    }

    @NotNull
    private long[] getSignatureTypeIds() {
        return params.stream()
            .filter(param -> param.getArgumentMode() == ArgumentMode.i
                || param.getArgumentMode() == ArgumentMode.b
                || param.getArgumentMode() == ArgumentMode.v)
            .mapToLong(param -> param.getParameterType().getObjectId())
            .toArray();
    }

    /**
     * Takes the parameters of the routine as read again from the server (refresh of its node, {@link PostgreSchema.ProceduresCache}).
     */
    void setParametersFrom(@NotNull PostgreProcedure source) {
        List<PostgreProcedureParameter> copies = new ArrayList<>(source.params.size());
        for (PostgreProcedureParameter param : source.params) {
            PostgreProcedureParameter copy = new PostgreProcedureParameter(
                this, param.getName(), param.getParameterType(), param.getArgumentMode(), param.getOrdinalPosition());
            copy.setDefaultValue(param.getDefaultValue());
            copies.add(copy);
        }
        params = copies;
    }

    public List<PostgreProcedureParameter> getInputParameters() {
        List<PostgreProcedureParameter> result = new ArrayList<>();
        for (PostgreProcedureParameter param : params) {
            if (param.getParameterKind().isInput()) {
                result.add(param);
            }
        }
        return result;
    }

    public List<PostgreProcedureParameter> getParameters(DBSProcedureParameterKind kind) {
        List<PostgreProcedureParameter> result = new ArrayList<>();
        for (PostgreProcedureParameter param : params) {
            if (param.getParameterKind() == kind) {
                result.add(param);
            }
        }
        return result;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getContainer(),
            this);
    }

    @NotNull
    @Override
    public String getOverloadedName() {
        return overloadedName;
    }

    @NotNull
    @Override
    public String getUniqueName() {
        return overloadedName;
    }

    public String getSpecificName() {
        return name + "_" + getObjectId();
    }

    @Override
    public void setName(@NotNull String name) {
        super.setName(name);
        this.overloadedName = makeOverloadedName(getSchema(), getName(), params, false, false, false);
        if (isPersisted()) {
            // The definition read from the server names the routine: after a rename it is read again under the new name
            body = null;
        }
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
            if (procSrc == null) {
                try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read procedure body")) {
                    procSrc = JDBCUtils.queryString(session, "SELECT prosrc FROM pg_proc where oid = ?", getObjectId());
                } catch (SQLException e) {
                    throw new DBException("Error reading procedure body", e);
                }
            }
            procDDL += omitHeader ? procSrc : generateFunctionDeclaration(getLanguage(monitor), getReturnTypeNameInSQL(), procSrc);
        } else {
            // A refresh (the DDL generator asks for one) reads the server's current definition: a rename of the schema or
            // an ALTER since the last read changed the names in it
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
                            body = JDBCUtils.queryString(session, "SELECT pg_get_functiondef(" + getObjectId() + ")");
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
            procDDL += body;
        }
        if (this.isPersisted() && !omitHeader) {
            procDDL += getDefinitionEnd() + "\n";

            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS) && !CommonUtils.isEmpty(getDescription())) {
                procDDL += "\nCOMMENT ON " + getProcedureTypeName() + " " + getFullQualifiedSignature() + " IS " +
                           SQLUtils.quoteString(this, getDescription()) + ";\n";

            }

            if (CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_PERMISSIONS)) {
                List<DBEPersistAction> actions = new ArrayList<>();
                PostgreUtils.getObjectGrantPermissionActions(monitor, this, actions, options);
                procDDL += "\n" + SQLUtils.generateScript(getDataSource(), actions.toArray(new DBEPersistAction[0]), false);
            }
        }

        return procDDL;
    }

    /**
     * The delimiter after the definition in the DDL. An aggregate that could not be read has only the comment with the reason in
     * its place ({@link #makeAggregateReadErrorComment}), where a delimiter would be part of the comment. Only the aggregate's own
     * text is checked this way: the rule reads a function's $$ body as code, so a body that ends "$$ SELECT 1; -- note $$" would
     * look ended. The KingbaseES routine ends its DDL with it too.
     */
    @NotNull
    protected String getDefinitionEnd() {
        return isAggregate && body != null ? SQLUtils.getStatementEnd(SQLUtils.getDialectFromObject(this), body, ";", "\n") : ";";
    }

    /**
     * The definition of an aggregate that could not be read: the read error comment of the other DDL parts, one line, as a
     * multi-line message would leave its other lines as SQL. The KingbaseES routine writes its failed aggregate reads with it too.
     */
    @NotNull
    protected String makeAggregateReadErrorComment(@NotNull SQLException error) {
        return SQLDatabasePersistActionComment.makeReadErrorComment(
            getDataSource(), "Aggregate function " + getFullQualifiedSignature(), new DBDatabaseException(error, getDataSource())).getScript();
    }

    private void configureAggregateQuery(DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read aggregate function body")) {
            String query = "SELECT (pg_identify_object('pg_proc'::regclass, aggfnoid, 0)).identity,\n" +
                "aggtransfn::regproc,\n" +
                "format_type(aggtranstype, NULL) as aggtranstype,\n" +
                "CASE aggfinalfn WHEN '-'::regproc THEN NULL ELSE aggfinalfn::text END,\n" +
                "CASE aggsortop WHEN 0 THEN NULL ELSE oprname END,\n" +
                "agginitval, " +
                (getDataSource().isServerVersionAtLeast(9, 4) ? "aggmtransfn, aggminvtransfn, aggminitval,\n" +
                "aggfinalextra, aggmfinalextra, aggserialfn, aggdeserialfn, aggmfinalfn,\n" +
                "format_type(aggmtranstype, NULL) as aggmtranstype\n" : "") +
                (getDataSource().isServerVersionAtLeast(9, 6) ? ",aggcombinefn, pg_proc.proparallel\n" : "") +
                (getDataSource().isServerVersionAtLeast(11, 0) ? ",aggfinalmodify, aggmfinalmodify " : "") +
                "FROM pg_aggregate\n" +
                "LEFT JOIN pg_proc ON pg_proc.oid = pg_aggregate.aggfnoid\n" +
                "LEFT JOIN pg_operator ON pg_operator.oid = aggsortop\n" +
                "WHERE aggfnoid = ?";
            try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        String fullName = JDBCUtils.safeGetString(dbResult, "identity");
                        String aggtransfn = JDBCUtils.safeGetString(dbResult, "aggtransfn"); // Transition function

                        // Data type of the aggregate function's internal transition (state) data
                        String aggtranstype = JDBCUtils.safeGetString(dbResult, "aggtranstype");
                        String aggfinalfn = JDBCUtils.safeGetString(dbResult, "aggfinalfn"); // Final function
                        String oprname = JDBCUtils.safeGetString(dbResult, "oprname"); // Associated sort operator

                        // The initial value of the transition state
                        String initval = JDBCUtils.safeGetString(dbResult, "agginitval");

                        // Forward transition function for moving-aggregate mode
                        String mtransfn = JDBCUtils.safeGetString(dbResult, "aggmtransfn");
                        String mtranstype = JDBCUtils.safeGetString(dbResult, "aggmtranstype");

                        // Inverse transition function for moving-aggregate mode
                        String minvtransfn = JDBCUtils.safeGetString(dbResult, "aggminvtransfn");
                        // The initial value of the moving-aggregate state
                        String minitval = JDBCUtils.safeGetString(dbResult, "aggminitval");

                        final String serialfn = JDBCUtils.safeGetString(dbResult, "aggserialfn");
                        final String deserialfn = JDBCUtils.safeGetString(dbResult, "aggdeserialfn");
                        final String mfinalfn = JDBCUtils.safeGetString(dbResult, "aggmfinalfn");
                        final String combinefn = getDataSource().isServerVersionAtLeast(9, 6)
                            ? JDBCUtils.safeGetString(dbResult, "aggcombinefn") : null;
                        final String parallel = getDataSource().isServerVersionAtLeast(9, 6)
                            ? JDBCUtils.safeGetString(dbResult, "proparallel") : null;

                        TransitionModifies finalmodify = null;
                        TransitionModifies mfinalmodify = null;
                        if (getDataSource().isServerVersionAtLeast(11, 0)) {
                            // Whether aggfinalfn modifies the transition state value:
                            // r if it is read-only, s if the aggtransfn cannot be applied after the aggfinalfn,
                            // or w if it writes on the value
                            finalmodify = TransitionModifies.valueOf(
                                JDBCUtils.safeGetString(dbResult, "aggfinalmodify"));
                            mfinalmodify = TransitionModifies.valueOf(
                                JDBCUtils.safeGetString(dbResult, "aggmfinalmodify")); // For the aggmfinalfn
                        }

                        boolean finalextra = JDBCUtils.safeGetBoolean(dbResult, "aggfinalextra"); // arguments to aggfinalfn
                        boolean mfinalextra = JDBCUtils.safeGetBoolean(dbResult, "aggmfinalextra"); // arguments to aggmfinalfn

                        StringBuilder aggregateBody = new StringBuilder("CREATE OR REPLACE AGGREGATE ");
                        final String delim = ",\n\t";
                        aggregateBody.append(fullName).append(" (\n")
                            .append("\tSFUNC = ").append(aggtransfn).append(delim)
                            .append("STYPE = ").append(aggtranstype);
                        if (CommonUtils.isNotEmpty(aggfinalfn)) {
                            aggregateBody.append(delim).append("FINALFUNC = ").append(aggfinalfn);
                            if (finalextra) {
                                aggregateBody.append(delim).append("FINALFUNC_EXTRA");
                            }
                            if (finalmodify != null) {
                                aggregateBody.append(delim).append("FINALFUNC_MODIFY = ").append(finalmodify.keyword);
                            }
                        }
                        appendAggregateExecutionOptions(aggregateBody, combinefn, parallel);
                        if (CommonUtils.isNotEmpty(serialfn) && !MISSING_AGGREGATE_FUNCTION.equals(serialfn)) {
                            aggregateBody.append(delim).append("SERIALFUNC = ").append(serialfn);
                        }
                        if (CommonUtils.isNotEmpty(deserialfn) && !MISSING_AGGREGATE_FUNCTION.equals(deserialfn)) {
                            aggregateBody.append(delim).append("DESERIALFUNC = ").append(deserialfn);
                        }
                        if (initval != null) {
                            aggregateBody.append(delim).append("INITCOND = ").append(getInitialConditionInSQL(initval));
                        }
                        if (CommonUtils.isNotEmpty(mtransfn) && !MISSING_AGGREGATE_FUNCTION.equals(mtransfn)) {
                            aggregateBody.append(delim).append("MSFUNC = ").append(mtransfn);
                            if (CommonUtils.isNotEmpty(mtranstype) && !MISSING_AGGREGATE_FUNCTION.equals(mtranstype)) {
                                aggregateBody.append(delim).append("MSTYPE = ").append(mtranstype);
                            }
                            if (minitval != null) {
                                aggregateBody.append(delim).append("MINITCOND = ").append(getInitialConditionInSQL(minitval));
                            }
                        }
                        if (CommonUtils.isNotEmpty(minvtransfn) && !MISSING_AGGREGATE_FUNCTION.equals(minvtransfn)) {
                            aggregateBody.append(delim).append("MINVFUNC = ").append(minvtransfn);
                        }
                        if (CommonUtils.isNotEmpty(mfinalfn) && !MISSING_AGGREGATE_FUNCTION.equals(mfinalfn)) {
                            aggregateBody.append(delim).append("MFINALFUNC = ").append(mfinalfn);
                            if (mfinalextra) {
                                aggregateBody.append(delim).append("MFINALFUNC_EXTRA");
                            }
                            if (mfinalmodify != null) {
                                aggregateBody.append(delim).append("MFINALFUNC_MODIFY = ").append(mfinalmodify.keyword);
                            }
                        }
                        if (CommonUtils.isNotEmpty(oprname)) {
                            aggregateBody.append(delim).append("SORTOP = ").append(oprname);
                        }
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

    static void appendAggregateExecutionOptions(@NotNull StringBuilder ddl, @Nullable String combineFunction, @Nullable String parallel) {
        if (CommonUtils.isNotEmpty(combineFunction) && !MISSING_AGGREGATE_FUNCTION.equals(combineFunction)) {
            ddl.append(",\n\tCOMBINEFUNC = ").append(combineFunction);
        }
        // UNSAFE is PostgreSQL's default; emit only the non-default parallel modes.
        if (PARALLEL_SAFE_CODE.equals(parallel)) {
            ddl.append(",\n\tPARALLEL = SAFE");
        } else if (PARALLEL_RESTRICTED_CODE.equals(parallel)) {
            ddl.append(",\n\tPARALLEL = RESTRICTED");
        }
    }

    /**
     * An aggregate's initial condition (INITCOND, MINITCOND) as SQL. The server keeps it as text, in which an empty text is a
     * value of its own, not NULL. A whole number stays bare; any other text is a string literal of the dialect, so that a
     * quote or a backslash in it stays part of the value.
     */
    @NotNull
    protected String getInitialConditionInSQL(@NotNull String value) {
        return Pattern.matches("[0-9]+", value) ? value : SQLUtils.quoteString(this, value);
    }

    /**
     * The return type as {@link #generateFunctionDeclaration} writes it after RETURNS (or RETURNS SETOF): as the data type model
     * writes it in DDL, like the argument types of the signature, so that a type such as "a,b", "Other D", "char" or one outside
     * the search path is the routine's own return type. No type modifier: the server keeps none for a return type.
     */
    @Nullable
    protected String getReturnTypeNameInSQL() {
        PostgreDataType returnType = getReturnType();
        return returnType == null ? null : returnType.getFullyQualifiedName(DBPEvaluationContext.DDL);
    }

    @NotNull
    protected String generateFunctionDeclaration(
        @Nullable PostgreLanguage language,
        @Nullable String returnTypeName,
        @Nullable String functionBody
    ) {
        String lineSeparator = GeneralUtils.getDefaultLineSeparator();

        StringBuilder decl = new StringBuilder();

        String functionSignature = makeOverloadedName(getSchema(), getNameOnServer(), params, true, true, true);
        decl.append("CREATE OR REPLACE ").append(getProcedureTypeName()).append(" ")
            .append(DBUtils.getQuotedIdentifier(getContainer())).append(".")
            .append(functionSignature).append(lineSeparator);
        if ((getProcedureType().hasReturnValue() || getDataSource().getServerType().supportsProcedureReturnValue())
            && !CommonUtils.isEmpty(returnTypeName)) {
            decl.append("\tRETURNS ");
            if (isReturnsSet()) {
                // Check for TABLE parameters and construct
                List<PostgreProcedureParameter> tableParams = getParameters(DBSProcedureParameterKind.TABLE);
                if (!tableParams.isEmpty()) {
                    decl.append("TABLE (");
                    for (int i = 0; i < tableParams.size(); i++) {
                        PostgreProcedureParameter tp = tableParams.get(i);
                        if (i > 0) decl.append(", ");
                        decl.append(DBUtils.getQuotedIdentifier(tp)).append(" ")
                            .append(tp.getParameterType().getFullyQualifiedName(DBPEvaluationContext.DDL));
                    }
                    decl.append(")");
                } else {
                    decl.append("SETOF ").append(returnTypeName);
                }
            } else {
                decl.append(returnTypeName);
            }
            decl.append(lineSeparator);
        }
        if (language != null) {
            decl.append("\tLANGUAGE ").append(getLanguageNameInSQL(language)).append(lineSeparator);
        }
        if (isSecurityDefiner()) {
            decl.append("\tSECURITY DEFINER").append(lineSeparator);
        }
        if (isWindow()) {
            decl.append("\tWINDOW").append(lineSeparator);
        }
        if (getProcedureType() == DBSProcedureType.FUNCTION && procVolatile != null) {
            decl.append("\t").append(procVolatile.getCreateClause()).append(lineSeparator);
        }
        if (isStrict) {
            decl.append("\tSTRICT").append(lineSeparator);
        }
        if (execCost > 0 && execCost != DEFAULT_COST) {
            decl.append("\tCOST ").append(CommonUtils.niceFormatFloat(execCost)).append(lineSeparator);
        }
        if (estRows > 0 && estRows != DEFAULT_EST_ROWS) {
            decl.append("\tROWS ").append(CommonUtils.niceFormatFloat(estRows)).append(lineSeparator);
        }
        appendConfigurationInSQL(decl, lineSeparator);
        appendBodyInSQL(decl, functionBody, lineSeparator);

        return decl.toString();
    }

    /**
     * The AS clause of the declaration, as pg_get_functiondef writes it: the object file of a C function ({@code probin}) as a
     * string literal, then the body as it is in a dollar quote it does not contain ({@link #getBodyQuote}). The KingbaseES
     * declaration writes its body with this method too, so that both keep one rule.
     */
    protected void appendBodyInSQL(@NotNull StringBuilder decl, @Nullable String functionBody, @NotNull String lineSeparator) {
        decl.append("AS ");
        // The object file of a C function. Servers before PostgreSQL 8.4 keep "-" for the other routines (as pg_dump reads it)
        if (!CommonUtils.isEmpty(procBin) && !"-".equals(procBin)) {
            decl.append(SQLUtils.quoteString(this, procBin)).append(", ");
        }
        String source = CommonUtils.notEmpty(functionBody);
        String quote = getBodyQuote(source);
        decl.append(quote).append(source).append(quote).append(lineSeparator);
    }

    /**
     * The dollar quote of the body in the declaration, as pg_get_functiondef chooses it: {@code $function$} ({@code $procedure$}
     * for a procedure), with "x" added while the body contains the tag. The tag is looked for without its closing "$", so that a
     * body ending with it ("... $function") does not end the quote early. The kind is {@link #getKind}: the KingbaseES routine
     * keeps its own.
     */
    @NotNull
    private String getBodyQuote(@NotNull String body) {
        StringBuilder tag = new StringBuilder("$").append(getKind() == PostgreProcedureKind.p ? "procedure" : "function");
        while (body.contains(tag)) {
            tag.append('x');
        }
        return tag.append('$').toString();
    }

    /**
     * The SET clauses of the declaration, one per configuration parameter of the routine ({@code proconfig}, kept as
     * {@code name=value}), with the value as pg_get_functiondef and pg_dump write it: a string literal of the dialect, so that
     * a quote or a backslash stays part of the value and a value with a unit (1d, 64MB) is not read as a number. A list value
     * ({@link #LIST_CONFIGURATION_PARAMETERS}: search_path and the like) is kept by the server as a list of names, each
     * double-quoted where needed; it is written as one literal per name, as one literal for the whole list would be one name.
     * A plain number stays bare.
     */
    protected void appendConfigurationInSQL(@NotNull StringBuilder decl, @NotNull String lineSeparator) {
        if (ArrayUtils.isEmpty(config)) {
            return;
        }
        for (String configLine : config) {
            int divPos = configLine.indexOf('=');
            if (divPos == -1) {
                log.debug("Wrong function configuration parameter [" + configLine + "]");
                continue;
            }
            String paramName = configLine.substring(0, divPos);
            String paramValue = configLine.substring(divPos + 1);
            String valueInSQL = null;
            if (LIST_CONFIGURATION_PARAMETERS.contains(paramName.toLowerCase(Locale.ENGLISH))) {
                List<String> items = splitConfigurationList(paramValue);
                if (items != null) {
                    valueInSQL = items.stream().map(item -> SQLUtils.quoteString(this, item)).collect(Collectors.joining(", "));
                } else {
                    log.debug("Wrong list in function configuration parameter [" + configLine + "]");
                }
            } else if (CONFIGURATION_NUMBER.matcher(paramValue).matches()) {
                valueInSQL = paramValue;
            }
            if (valueInSQL == null) {
                valueInSQL = SQLUtils.quoteString(this, paramValue);
            }
            decl.append("\tSET ").append(getConfigurationNameInSQL(paramName)).append(" = ").append(valueInSQL).append(lineSeparator);
        }
    }

    /**
     * The name of a language as SQL. The dialect lists "sql" as a keyword and would quote it; the server takes it as a name.
     */
    @NotNull
    protected String getLanguageNameInSQL(@NotNull PostgreLanguage language) {
        return LANGUAGE_SQL.equals(language.getName())
            ? LANGUAGE_SQL
            : getDataSource().getSQLDialect().getQuotedObjectName(language.getName());
    }

    /**
     * The name of a configuration parameter as SQL. The dot of an extension's parameter is part of the name, not a schema's
     * separator, so a name that needs quotes is one identifier. Servers before PostgreSQL 14 take any text with a dot.
     */
    @NotNull
    private String getConfigurationNameInSQL(@NotNull String name) {
        return CONFIGURATION_NAME.matcher(name).matches() ? name : PostgreUtils.getAlwaysQuotedName(name);
    }

    /**
     * The names of a list value as the server keeps it (its {@code SplitGUCList}): separated by commas, each bare or
     * double-quoted with {@code ""} for a quote inside. Null if the text is not such a list.
     */
    @Nullable
    private static List<String> splitConfigurationList(@NotNull String value) {
        List<String> items = new ArrayList<>();
        int pos = skipWhitespace(value, 0);
        if (pos == value.length()) {
            return null;
        }
        while (true) {
            StringBuilder item = new StringBuilder();
            if (value.charAt(pos) == '"') {
                pos++;
                while (true) {
                    int end = value.indexOf('"', pos);
                    if (end < 0) {
                        return null;
                    }
                    item.append(value, pos, end);
                    pos = end + 1;
                    if (pos < value.length() && value.charAt(pos) == '"') {
                        item.append('"');
                        pos++;
                    } else {
                        break;
                    }
                }
            } else {
                int start = pos;
                while (pos < value.length() && value.charAt(pos) != ',' && !Character.isWhitespace(value.charAt(pos))) {
                    pos++;
                }
                if (pos == start) {
                    return null;
                }
                item.append(value, start, pos);
            }
            items.add(item.toString());
            pos = skipWhitespace(value, pos);
            if (pos == value.length()) {
                return items;
            }
            if (value.charAt(pos) != ',') {
                return null;
            }
            pos = skipWhitespace(value, pos + 1);
            if (pos == value.length()) {
                return null;
            }
        }
    }

    private static int skipWhitespace(@NotNull String value, int pos) {
        while (pos < value.length() && Character.isWhitespace(value.charAt(pos))) {
            pos++;
        }
        return pos;
    }

    @Override
    public void setObjectDefinitionText(String sourceText)
    {
        body = sourceText;
    }

    public long getOwnerId() {
        return ownerId;
    }

    @Property(category = CAT_PROPS, order = 10)
    public PostgreRole getOwner(DBRProgressMonitor monitor) throws DBException {
        if (!getDataSource().getServerType().supportsRoles()) {
            return null;
        }
        return container.getDatabase().getRoleById(monitor, ownerId);
    }

    @Property(category = CAT_PROPS, viewable = true, order = 11)
    public PostgreLanguage getLanguage(DBRProgressMonitor monitor) throws DBException {
        return PostgreUtils.getObjectById(monitor, container.getDatabase().languageCache, container.getDatabase(), languageId);
    }

    public void setLanguage(PostgreLanguage language) {
        this.languageId = language.getObjectId();
    }

    @Nullable
    @Override
    public DBSTypedObject getReturnType(@NotNull DBRProgressMonitor monitor) throws DBException {
        return this.returnType;
    }

    @Property(category = CAT_PROPS, viewable = true, order = 12)
    public PostgreDataType getReturnType() {
        return returnType;
    }

    public void setReturnType(PostgreDataType returnType) {
        this.returnType = returnType;
    }

    @Property(category = CAT_PROPS, viewable = false, order = 13)
    public PostgreDataType getVarArrayType() {
        return varArrayType;
    }

    @Property(category = CAT_PROPS, viewable = false, order = 14)
    public String getProcTransform() {
        return procTransform;
    }

    @Property(category = DBConstants.CAT_STATISTICS, viewable = false, order = 30)
    public float getExecCost() {
        return execCost;
    }

    @Property(category = DBConstants.CAT_STATISTICS, viewable = false, order = 31)
    public float getEstRows() {
        return estRows;
    }

    @Property(category = CAT_FLAGS, viewable = true, order = 100)
    public boolean isAggregate() {
        return isAggregate;
    }

    @Property(category = CAT_FLAGS, viewable = true, order = 101)
    public boolean isWindow() {
        return isWindow;
    }

    @Property(category = CAT_FLAGS, viewable = true, order = 102)
    public boolean isSecurityDefiner() {
        return isSecurityDefiner;
    }

    @Property(category = CAT_FLAGS, viewable = true, order = 103)
    public boolean isLeakproof() {
        return leakproof;
    }

    @Property(category = CAT_FLAGS, viewable = true, order = 104)
    public boolean isStrict() {
        return isStrict;
    }

    @Property(category = CAT_FLAGS, viewable = true, order = 105)
    public boolean isReturnsSet() {
        return returnsSet;
    }

    @Property(category = CAT_FLAGS, viewable = true, order = 106)
    public ProcedureVolatile getProcVolatile() {
        return procVolatile;
    }

    /**
     * The name of a new procedure is what the user typed, maybe in quotes.
     */
    @NotNull
    private String getNameOnServer() {
        SQLDialect dialect = getDataSource().getSQLDialect();
        return isPersisted() || !dialect.isObjectNamePlain() ? getName() : dialect.getUnquotedIdentifier(getName());
    }

    /**
     * @param name the name on the server, without quotes of SQL
     */
    public static String makeOverloadedName(
        @NotNull PostgreSchema schema,
        @NotNull String name,
        @NotNull List<PostgreProcedureParameter> params,
        boolean quote,
        boolean showParamNames,
        boolean forDDL
    ) {
        final String selfName = (quote ? schema.getDataSource().getSQLDialect().getQuotedObjectName(name) : name);
        final StringJoiner signature = new StringJoiner(", ", "(", ")");

        // Function signature may only contain a limited set of arguments inside parenthesis.
        // Examples of such arguments are: 'in', 'out', 'inout' and 'variadic'.
        // In our case, they all have associated keywords, so we could abuse it.
        final List<PostgreProcedureParameter> keywordParams = params.stream()
            .filter(x -> x.getArgumentMode().getKeyword() != null)
            .collect(Collectors.toList());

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
                    parameter.add(quote ? DBUtils.getQuotedIdentifier(param) : paramName);
                }
            }
            final PostgreDataType dataType = param.getParameterType();
            final PostgreSchema typeContainer = dataType.getParentObject();
            if (quote) {
                // SQL text: the type as the data type model writes it in DDL (catalog types by their name, other types
                // schema-qualified and quoted where needed), so that a name such as "My Type", "a,b" or "select" and a
                // type that is not on the session's search path still resolve to the argument's own type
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
    public String getDescription()
    {
        return super.getDescription();
    }

    public String getFullQualifiedSignature() {
        return DBUtils.getQuotedIdentifier(getContainer()) + "." +
            makeOverloadedName(getSchema(), getNameOnServer(), params, true, false, false);
    }

    /**
     * The object type that SQL statements name this routine with ({@link PostgreProcedureKind#getKeyword}).
     */
    public String getProcedureTypeName() {
        return kind.getKeyword();
    }

    @Override
    public PostgreSchema getSchema() {
        return container;
    }

    @Override
    public Collection<PostgrePrivilege> getPrivileges(
        @NotNull DBRProgressMonitor monitor, boolean includeNestedObjects
    ) throws DBException {
        return PostgreUtils.extractPermissionsFromACL(monitor, this, acl, false);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        return getContainer().getProceduresCache().refreshObject(monitor, getContainer(), this);
    }

    @Override
    public String generateChangeOwnerQuery(@NotNull String owner, @NotNull Map<String, Object> options) {
        return "ALTER " + this.getProcedureTypeName() + " " + this.getFullQualifiedSignature() + " OWNER TO " + owner;
    }

    @Association
    public List<PostgreDependency> getDependencies(DBRProgressMonitor monitor) throws DBCException {
        return PostgreDependency.readDependencies(monitor, this, true);
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_INCLUDE_COMMENTS.equals(option) 
            || DBPScriptObject.OPTION_INCLUDE_PERMISSIONS.equals(option) 
            || DBPScriptObject.OPTION_CAST_PARAMS.equals(option);
    }

    @Override
    public String toString() {
        return overloadedName == null ? name : overloadedName;
    }
}
