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
package com.seizia.chromite.model.impl.jdbc.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCCallableStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCObjectSupplier;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureContainer;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.net.URL;
import java.sql.Date;
import java.sql.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manageable base statement.
 * Stores information about execution in query manager and operated progress monitor.
 *
 * Design: OUT parameters are found through the driver's {@link ParameterMetaData}, registered, and read back after the
 * execution under the same index. JDBC says that metadata describes the {@code ?} markers in order, but for a call
 * MariaDB Connector/J 3.5 (and mssql-jdbc 13.4) describes every declared parameter of the procedure in declaration order
 * ({@code { CALL p(5, ?) }}: two parameters, the 2nd one OUT). Registering marker 2, which does not exist, left marker 1
 * unset, and the call failed (MariaDB: 07004 "Parameter at position 1 is not set"; SQL Server: index 2 out of range).
 * So when the metadata's count differs from
 * the statement's marker count and equals the call's argument count, metadata parameter n is taken to describe the
 * n-th argument, and is registered and read under that argument's marker when the argument is a single {@code ?}
 * ({@link #parameterMarkers}). This is not keyed on a driver id: it holds for any driver whose metadata has that shape.
 * With equal counts, or an argument list that cannot be matched, the metadata index is the marker index as before.
 * A call is read in two forms: {@code name(args)} (JDBC escape, CALL) and, only when the text has no parenthesized
 * argument list, a dialect's own form with the arguments right after the routine name (T-SQL {@code EXEC p 5, ?},
 * {@link #BARE_CALL_PATTERN}). Both the argument list and the procedure lookup (the fallback when the driver cannot
 * describe the parameters, as mssql-jdbc cannot for a procedure of another database) read the second form too; reading
 * only the first one registered an EXEC's OUT markers under the wrong index, or none at all.
 *
 * Change history:
 * - 2026-12-03 OUT markers follow the argument positions when the driver's metadata describes the declared parameters
 *   (MariaDB, SQL Server; app change 236, docs/chromite/callable-out-parameters.md)
 * - 2026-12-03 A call without parentheses (T-SQL EXEC/EXECUTE) is read too: its arguments for the marker mapping and
 *   its routine name for the procedure lookup (app change 238, docs/chromite/callable-out-parameters.md)
 */
public class JDBCCallableStatementImpl extends JDBCPreparedStatementImpl<CallableStatement> implements JDBCCallableStatement {

    private static final Log log = Log.getLog(JDBCCallableStatementImpl.class);
    private static final Pattern EXEC_PATTERN = Pattern.compile("[\\w_\\.]+\\s+([^(]+)\\s*\\(");
    /**
     * A call keyword and a routine name that no parenthesized argument list follows (T-SQL {@code EXEC db.dbo.p 5, ?}).
     * The name is possessive so that it never gives back characters to dodge a following '('.
     */
    private static final Pattern BARE_CALL_PATTERN = Pattern.compile("^\\s*\\w+\\s+([^\\s(),;]++)(?!\\s*\\()");

    private DBSProcedure procedure;
    private final JDBCResultSetCallable procResults;
    /**
     * The 1-based {@code ?} marker of each parameter the driver's ParameterMetaData describes (0: that argument is not
     * a single marker), or null when the metadata describes the markers themselves.
     */
    @Nullable
    private int[] parameterMarkers;

    public JDBCCallableStatementImpl(
        @NotNull JDBCSession connection,
        @NotNull JDBCObjectSupplier<CallableStatement> stmtSupplier,
        @Nullable String query,
        boolean disableLogging
    ) throws SQLException {
        super(connection, stmtSupplier, query, disableLogging);

        procResults = new JDBCResultSetCallable(getConnection(), this);

        // Find procedure definition
        try {
            procedure = findProcedure(connection, query);
        } catch (Throwable e) {
            log.debug(e);
        }

        // Bind procedure parameters
        try {
            ParameterMetaData paramsMeta = getOriginal().getParameterMetaData();
            if (paramsMeta != null) {
                parameterMarkers = mapParametersToMarkers(connection.getDataSource().getSQLDialect(), query, paramsMeta.getParameterCount());
                int paramsCount = bindProcedureFromJDBC(paramsMeta);
                if (procedure != null && paramsCount == 0 && hasOutputParameters()) {
                    try {
                        bindProcedureFromMeta();
                    } catch (Throwable e) {
                        log.debug("Error binding procedure output parameters", e);
                    }
                }
            }
        } catch (Throwable e) {
            log.debug(e.getMessage());
            // Try to bind parameters from procedure meta info
            try {
                if (procedure != null) {
                    bindProcedureFromMeta();
                }
            } catch (Throwable e1) {
                log.debug("Error binding procedure output parameters", e1);
            }
        }

        ParameterMetaData paramsMeta = null;

        try {
            paramsMeta = getOriginal().getParameterMetaData();
        } catch (Throwable e) {
            log.debug("Error extracting parameters meta data", e);
        }

        final List<DBSProcedureParameter> metaOutputParameters = getOutputParametersFromMeta();
        final List<Integer> jdbcOutputParameters = getOutputParametersFromJDBC(paramsMeta);

        if (metaOutputParameters == null && jdbcOutputParameters == null) {
            log.debug("Can't obtain procedure metadata nor jdbc metadata");
            return;
        }

        final JDBCDataSource dataSource = connection.getDataSource();

        if (metaOutputParameters != null && jdbcOutputParameters != null && metaOutputParameters.size() == jdbcOutputParameters.size()) {
            for (int index = 0, localIndex = 0; index < metaOutputParameters.size(); index++) {
                final DBSProcedureParameter param = metaOutputParameters.get(index);
                final int marker = markerOf(jdbcOutputParameters.get(index));
                if (marker == 0 || isParameterCursor(dataSource, paramsMeta, jdbcOutputParameters.get(index))) {
                    continue;
                }
                procResults.addColumn(param.getName(), param.getParameterType(), localIndex++, marker);
            }
        } else if (metaOutputParameters != null) {
            for (int index = 0; index < metaOutputParameters.size(); index++) {
                final DBSProcedureParameter param = metaOutputParameters.get(index);
                procResults.addColumn(param.getName(), param.getParameterType(), index, index + 1);
            }
        } else {
            // Try to make columns from parameters meta
            try {
                int localIndex = 0;
                for (int index : jdbcOutputParameters) {
                    final int marker = markerOf(index);
                    if (marker == 0 || isParameterCursor(dataSource, paramsMeta, index)) {
                        continue;
                    }
                    final DBSDataType dataType = dataSource.getLocalDataType(paramsMeta.getParameterTypeName(index));
                    if (dataType == null) {
                        final DBPDataKind dataKind = JDBCUtils.resolveDataKind(dataSource, paramsMeta.getParameterTypeName(index), paramsMeta.getParameterType(index));
                        procResults.addColumn(String.valueOf(marker), dataKind, localIndex++, marker);
                    } else {
                        procResults.addColumn(String.valueOf(marker), dataType, localIndex++, marker);
                    }
                }
            } catch (Throwable e) {
                log.debug("Error extracting parameters meta data", e);
            }
        }
        procResults.addRow();
    }

    private static DBSProcedure findProcedure(DBCSession session, String queryString) throws DBException {
        DBPDataSource dataSource = session.getDataSource();
        if (!CommonUtils.isEmpty(queryString)) {
            Matcher matcher = EXEC_PATTERN.matcher(queryString);
            String procName = null;
            if (matcher.find()) {
                procName = matcher.group(1);
            } else {
                Matcher bare = BARE_CALL_PATTERN.matcher(queryString);
                if (bare.find()) {
                    procName = bare.group(1);
                }
            }
            if (procName != null) {
                char divChar = dataSource.getSQLDialect().getStructSeparator();
                if (procName.indexOf(divChar) != -1) {
                    return findProcedureByNames(session, procName.split("\\" + divChar));
                } else {
                    return findProcedureByNames(session, procName);
                }
            }
        }

        return null;
    }

    private static DBSProcedure findProcedureByNames(@NotNull DBCSession session, @NotNull String... names) throws DBException {
        if (!(session.getDataSource() instanceof DBSObjectContainer)) {
            return null;
        }
        DBSObjectContainer container = (DBSObjectContainer) session.getDataSource();
        if (names.length == 1) {
            DBSObject[] selectedObjects = DBUtils.getSelectedObjects(session.getExecutionContext());
            if (selectedObjects.length > 0 && selectedObjects[selectedObjects.length - 1] instanceof DBSObjectContainer) {
                container = (DBSObjectContainer) selectedObjects[selectedObjects.length - 1];
            }
        } else {
            container = (DBSObjectContainer) session.getDataSource();
            for (int i = 0; i < names.length - 1; i++) {
                String childName = CommonUtils.trim(names[i]);
                if (CommonUtils.isEmpty(childName)) {
                    return null;
                }
                DBSObject child = container.getChild(
                    session.getProgressMonitor(),
                    DBObjectNameCaseTransformer.transformName(session.getDataSource(), childName));
                if (child instanceof DBSObjectContainer) {
                    container = (DBSObjectContainer) child;
                } else {
                    return null;
                }
            }
        }
        if (container instanceof DBSProcedureContainer) {
            return ((DBSProcedureContainer) container).getProcedure(session.getProgressMonitor(), DBObjectNameCaseTransformer.transformName(session.getDataSource(), names[names.length - 1]));
        }
        return null;
    }

    ////////////////////////////////////////////////////////////////////
    // Procedure bindings
    ////////////////////////////////////////////////////////////////////

    private int bindProcedureFromJDBC(@NotNull ParameterMetaData paramsMeta) throws DBException {
        try {
            int parameterCount = paramsMeta.getParameterCount();
            if (parameterCount > 0) {
                int outParameters = 0;
                for (int index = 0; index < parameterCount; index++) {
                    int parameterMode = paramsMeta.getParameterMode(index + 1);
                    if (parameterMode == ParameterMetaData.parameterModeOut || parameterMode == ParameterMetaData.parameterModeInOut) {
                        // An OUT argument that is not a marker (a literal or a variable) has nothing to register,
                        // but it still counts: the metadata did describe the outputs, so no guess from procedure meta
                        int marker = markerOf(index + 1);
                        if (marker > 0) {
                            registerOutParameter(marker, paramsMeta.getParameterType(index + 1));
                        }
                        outParameters++;
                    }
                }
                return outParameters;
            }
            return parameterCount;
        } catch (SQLException e) {
            throw new DBException("Error binding callable statement parameters from metadata: " + e.getMessage(), e);
        }
    }

    /**
     * The {@code ?} marker the parameter of the driver's ParameterMetaData with this 1-based index stands for, 0 if none.
     */
    private int markerOf(int metaIndex) {
        if (parameterMarkers == null) {
            return metaIndex;
        }
        return metaIndex <= parameterMarkers.length ? parameterMarkers[metaIndex - 1] : 0;
    }

    /**
     * When the driver's ParameterMetaData describes the routine's declared parameters (one per argument of the call)
     * instead of the {@code ?} markers, maps each of them to the marker of its argument (0 when the argument is not a
     * single marker). Returns null when the metadata describes the markers (same count) or the call's argument list
     * cannot be matched with it; the metadata index is then the marker index.
     * The argument list is the first top-level parenthesis; only when there is none, the text after the routine name
     * of {@link #BARE_CALL_PATTERN}, so that a call with parentheses is read as before.
     */
    @Nullable
    static int[] mapParametersToMarkers(@NotNull SQLDialect dialect, @Nullable String query, int metaCount) {
        if (CommonUtils.isEmpty(query)) {
            return null;
        }
        ArgumentScan scan = scanArguments(dialect, query, -1);
        if (scan.argMarkers == null) {
            Matcher bare = BARE_CALL_PATTERN.matcher(query);
            if (bare.find()) {
                scan = scanArguments(dialect, query, bare.end(1));
            }
        }
        if (scan.markers == metaCount || scan.argMarkers == null || scan.argMarkers.size() != metaCount) {
            return null;
        }
        int[] result = new int[metaCount];
        for (int i = 0; i < metaCount; i++) {
            result[i] = scan.argMarkers.get(i);
        }
        return result;
    }

    /**
     * The statement's {@code ?} marker count and, per argument of the call, the marker the argument consists of (0 if
     * it is not a single marker); argMarkers is null when no argument list was found.
     */
    private record ArgumentScan(int markers, @Nullable List<Integer> argMarkers) {
    }

    /**
     * Counts the markers and splits the call's argument list at its top-level commas, skipping the dialect's quotes and
     * comments. bareStart &lt; 0: the list is the first top-level parenthesis; otherwise it starts at that offset (right
     * after the routine name) at the top level and ends at the end of the text or at a top-level ';'.
     */
    @NotNull
    private static ArgumentScan scanArguments(@NotNull SQLDialect dialect, @NotNull String query, int bareStart) {
        List<String[][]> quotes = new ArrayList<>();
        quotes.add(dialect.getStringQuoteStrings());
        quotes.add(dialect.getIdentifierQuoteStrings());
        Pair<String, String> mlComment = dialect.getMultiLineComments();
        String[] slComments = dialect.getSingleLineComments();
        char escape = dialect.getStringEscapeCharacter();

        int markers = 0;
        int depth = 0;
        boolean bare = bareStart >= 0;
        // the nesting depth of the list's own commas and markers: inside its parenthesis, or at the top level
        int argDepth = bare ? 0 : 1;
        boolean inArgs = false;
        boolean argsDone = false;
        List<Integer> argMarkers = new ArrayList<>();
        StringBuilder arg = new StringBuilder();
        int argMarker = 0;
        int length = query.length();
        int pos = 0;
        scan:
        while (pos < length) {
            if (bare && !inArgs && !argsDone && pos >= bareStart) {
                inArgs = true;
            }
            if (mlComment != null && query.startsWith(mlComment.getFirst(), pos)) {
                int end = query.indexOf(mlComment.getSecond(), pos + mlComment.getFirst().length());
                pos = end < 0 ? length : end + mlComment.getSecond().length();
                continue;
            }
            if (slComments != null) {
                for (String sl : slComments) {
                    if (!CommonUtils.isEmpty(sl) && query.startsWith(sl, pos)) {
                        int end = query.indexOf('\n', pos);
                        pos = end < 0 ? length : end + 1;
                        continue scan;
                    }
                }
            }
            for (String[][] pairs : quotes) {
                if (pairs == null) {
                    continue;
                }
                for (String[] pair : pairs) {
                    if (pair.length < 2 || CommonUtils.isEmpty(pair[0]) || !query.startsWith(pair[0], pos)) {
                        continue;
                    }
                    // a quoted string or name: its text is part of the argument, never a marker
                    int end = pos + pair[0].length();
                    while (end < length && !query.startsWith(pair[1], end)) {
                        end += escape != 0 && query.charAt(end) == escape ? 2 : 1;
                    }
                    end = Math.min(length, end + pair[1].length());
                    if (inArgs) {
                        arg.append(query, pos, end);
                    }
                    pos = end;
                    continue scan;
                }
            }
            char c = query.charAt(pos++);
            if (c == '?') {
                markers++;
                if (inArgs && depth == argDepth) {
                    argMarker = markers;
                }
            } else if (c == '(') {
                depth++;
                if (!bare && depth == 1 && !argsDone && !inArgs) {
                    inArgs = true;
                    continue;
                }
            } else if (c == ')') {
                depth--;
                if (!bare && depth == 0 && inArgs) {
                    addLastArgument(argMarkers, arg, argMarker);
                    inArgs = false;
                    argsDone = true;
                    continue;
                }
            } else if (c == ';' && bare && inArgs && depth == 0) {
                addLastArgument(argMarkers, arg, argMarker);
                inArgs = false;
                argsDone = true;
                continue;
            } else if (c == ',' && inArgs && depth == argDepth) {
                argMarkers.add(isSingleMarker(arg) ? argMarker : 0);
                arg.setLength(0);
                argMarker = 0;
                continue;
            }
            if (inArgs) {
                arg.append(c);
            }
        }
        if (bare && inArgs) {
            // the list runs to the end of the text
            addLastArgument(argMarkers, arg, argMarker);
            argsDone = true;
        }
        return new ArgumentScan(markers, argsDone ? argMarkers : null);
    }

    /** Adds the list's last argument; an empty list ({@code p()}) has none. */
    private static void addLastArgument(@NotNull List<Integer> argMarkers, @NotNull CharSequence arg, int argMarker) {
        if (!arg.toString().isBlank() || !argMarkers.isEmpty()) {
            argMarkers.add(isSingleMarker(arg) ? argMarker : 0);
        }
    }

    private static boolean isSingleMarker(@NotNull CharSequence arg) {
        return arg.toString().strip().equals("?");
    }

    private boolean hasOutputParameters() throws DBException {
        if (procedure == null) {
            return false;
        }
        Collection<? extends DBSProcedureParameter> params = procedure.getParameters(getConnection().getProgressMonitor());
        if (!CommonUtils.isEmpty(params)) {
            for (DBSProcedureParameter param : params) {
                if (param.getParameterKind().isOutput()) {
                    return true;
                }
            }
        }
        return false;
    }

    private void bindProcedureFromMeta() throws DBException {
        if (procedure == null) {
            return;
        }
        try {
            Collection<? extends DBSProcedureParameter> params = procedure.getParameters(getConnection().getProgressMonitor());
            if (!CommonUtils.isEmpty(params)) {
                int index = 0;
                for (DBSProcedureParameter param : params) {
                    if (param.getParameterKind().isOutput()) {
                        index++;
                        registerOutParameter(index, param.getParameterType().getTypeID());
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBException("Error binding callable statement parameters", e);
        }
    }

    @Nullable
    private List<DBSProcedureParameter> getOutputParametersFromMeta() {
        if (procedure == null) {
            return null;
        }
        try {
            final Collection<? extends DBSProcedureParameter> params = procedure.getParameters(getConnection().getProgressMonitor());
            if (CommonUtils.isEmpty(params)) {
                return Collections.emptyList();
            }
            final List<DBSProcedureParameter> outputParams = new ArrayList<>();
            for (DBSProcedureParameter param : params) {
                if (param.getParameterKind().isOutput()) {
                    outputParams.add(param);
                }
            }
            return outputParams;
        } catch (DBException e) {
            log.debug("Error obtaining output parameters from procedure: " + e.getMessage());
            return null;
        }
    }

    @Nullable
    private List<Integer> getOutputParametersFromJDBC(@Nullable ParameterMetaData paramsMeta) {
        if (paramsMeta == null) {
            return null;
        }
        try {
            final int count = paramsMeta.getParameterCount();
            if (count == 0) {
                return Collections.emptyList();
            }
            final List<Integer> outputParams = new ArrayList<>();
            for (int index = 1; index <= count; index++) {
                final int mode = paramsMeta.getParameterMode(index);
                if (mode == ParameterMetaData.parameterModeOut || mode == ParameterMetaData.parameterModeInOut) {
                    outputParams.add(index);
                }
            }
            return outputParams;
        } catch (SQLException e) {
            log.debug("Error obtaining output parameters from metadata: " + e.getMessage());
            return null;
        }
    }

    private static boolean isParameterCursor(@NotNull DBPDataSource dataSource, @Nullable ParameterMetaData parameterMetaData, int parameterIndex) {
        try {
            // If database supports multiple results and parameter is cursor, then it will be in a separate result set
            return dataSource.getInfo().supportsMultipleResults() && parameterMetaData != null && parameterMetaData.getParameterType(parameterIndex) == Types.REF_CURSOR;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public boolean executeStatement() throws DBCException {
        return super.executeStatement() || procResults.getColumnCount() > 0;
    }

    @Override
    public boolean nextResults() throws DBCException {
        return super.nextResults() || procResults.getColumnCount() > 0;
    }

    @Nullable
    @Override
    public JDBCResultSet getResultSet() throws SQLException {
        final JDBCResultSet resultSet = makeResultSet(getOriginal().getResultSet());
        return resultSet != null ? resultSet : procResults;
    }


    ////////////////////////////////////////////////////////////////////
    // JDBC Callable Statement overrides
    ////////////////////////////////////////////////////////////////////

    @Override
    public void registerOutParameter(int parameterIndex, int sqlType)
        throws SQLException
    {
        getOriginal().registerOutParameter(parameterIndex, sqlType);
    }

    @Override
    public void registerOutParameter(int parameterIndex, int sqlType, int scale)
        throws SQLException
    {
        getOriginal().registerOutParameter(parameterIndex, sqlType, scale);
    }

    @Override
    public boolean wasNull()
        throws SQLException
    {
        return getOriginal().wasNull();
    }

    @Override
    public String getString(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getString(parameterIndex);
    }

    @Override
    public boolean getBoolean(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getBoolean(parameterIndex);
    }

    @Override
    public byte getByte(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getByte(parameterIndex);
    }

    @Override
    public short getShort(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getShort(parameterIndex);
    }

    @Override
    public int getInt(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getInt(parameterIndex);
    }

    @Override
    public long getLong(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getLong(parameterIndex);
    }

    @Override
    public float getFloat(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getFloat(parameterIndex);
    }

    @Override
    public double getDouble(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getDouble(parameterIndex);
    }

    @Override
    @Deprecated
    public BigDecimal getBigDecimal(int parameterIndex, int scale)
        throws SQLException
    {
        return getOriginal().getBigDecimal(parameterIndex, scale);
    }

    @Override
    public byte[] getBytes(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getBytes(parameterIndex);
    }

    @Override
    public Date getDate(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getDate(parameterIndex);
    }

    @Override
    public Time getTime(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getTime(parameterIndex);
    }

    @Override
    public Timestamp getTimestamp(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getTimestamp(parameterIndex);
    }

    @Override
    public Object getObject(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getObject(parameterIndex);
    }

    @Override
    public BigDecimal getBigDecimal(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getBigDecimal(parameterIndex);
    }

    @Override
    public Object getObject(int parameterIndex, Map<String, Class<?>> map)
        throws SQLException
    {
        return getOriginal().getObject(parameterIndex, map);
    }

    @Override
    public Ref getRef(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getRef(parameterIndex);
    }

    @Override
    public Blob getBlob(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getBlob(parameterIndex);
    }

    @Override
    public Clob getClob(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getClob(parameterIndex);
    }

    @Override
    public Array getArray(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getArray(parameterIndex);
    }

    @Override
    public Date getDate(int parameterIndex, Calendar cal)
        throws SQLException
    {
        return getOriginal().getDate(parameterIndex, cal);
    }

    @Override
    public Time getTime(int parameterIndex, Calendar cal)
        throws SQLException
    {
        return getOriginal().getTime(parameterIndex, cal);
    }

    @Override
    public Timestamp getTimestamp(int parameterIndex, Calendar cal)
        throws SQLException
    {
        return getOriginal().getTimestamp(parameterIndex, cal);
    }

    ////////////////////////////////////////////////////////
    // Output parameters mapping

    @Override
    public void registerOutParameter(int parameterIndex, int sqlType, String typeName)
        throws SQLException
    {
        getOriginal().registerOutParameter(parameterIndex, sqlType, typeName);
    }

    @Override
    public void registerOutParameter(String parameterName, int sqlType)
        throws SQLException
    {
        getOriginal().registerOutParameter(parameterName, sqlType);
    }

    @Override
    public void registerOutParameter(String parameterName, int sqlType, int scale)
        throws SQLException
    {
        getOriginal().registerOutParameter(parameterName, sqlType, scale);
    }

    @Override
    public void registerOutParameter(String parameterName, int sqlType, String typeName)
        throws SQLException
    {
        getOriginal().registerOutParameter(parameterName, sqlType, typeName);
    }

    ////////////////////////////////////////////////////////
    // Output parameters mapping

    public URL getURL(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getURL(parameterIndex);
    }

    @Override
    public void setURL(String parameterName, URL val)
        throws SQLException
    {
        getOriginal().setURL(parameterName, val);
        handleStatementBind(parameterName, val);
    }

    @Override
    public void setNull(String parameterName, int sqlType)
        throws SQLException
    {
        getOriginal().setNull(parameterName, sqlType);
        handleStatementBind(parameterName, null);
    }

    @Override
    public void setBoolean(String parameterName, boolean x)
        throws SQLException
    {
        getOriginal().setBoolean(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setByte(String parameterName, byte x)
        throws SQLException
    {
        getOriginal().setByte(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setShort(String parameterName, short x)
        throws SQLException
    {
        getOriginal().setShort(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setInt(String parameterName, int x)
        throws SQLException
    {
        getOriginal().setInt(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setLong(String parameterName, long x)
        throws SQLException
    {
        getOriginal().setLong(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setFloat(String parameterName, float x)
        throws SQLException
    {
        getOriginal().setFloat(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setDouble(String parameterName, double x)
        throws SQLException
    {
        getOriginal().setDouble(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setBigDecimal(String parameterName, BigDecimal x)
        throws SQLException
    {
        getOriginal().setBigDecimal(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setString(String parameterName, String x)
        throws SQLException
    {
        getOriginal().setString(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setBytes(String parameterName, byte[] x)
        throws SQLException
    {
        getOriginal().setBytes(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setDate(String parameterName, Date x)
        throws SQLException
    {
        getOriginal().setDate(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setTime(String parameterName, Time x)
        throws SQLException
    {
        getOriginal().setTime(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setTimestamp(String parameterName, Timestamp x)
        throws SQLException
    {
        getOriginal().setTimestamp(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setAsciiStream(String parameterName, InputStream x, int length)
        throws SQLException
    {
        getOriginal().setAsciiStream(parameterName, x, length);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setBinaryStream(String parameterName, InputStream x, int length)
        throws SQLException
    {
        getOriginal().setBinaryStream(parameterName, x, length);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setObject(String parameterName, Object x, int targetSqlType, int scale)
        throws SQLException
    {
        getOriginal().setObject(parameterName, x, targetSqlType, scale);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setObject(String parameterName, Object x, int targetSqlType)
        throws SQLException
    {
        getOriginal().setObject(parameterName, x, targetSqlType);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setObject(String parameterName, Object x)
        throws SQLException
    {
        getOriginal().setObject(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setCharacterStream(String parameterName, Reader reader, int length)
        throws SQLException
    {
        getOriginal().setCharacterStream(parameterName, reader, length);
        handleStatementBind(parameterName, reader);
    }

    @Override
    public void setDate(String parameterName, Date x, Calendar cal)
        throws SQLException
    {
        getOriginal().setDate(parameterName, x, cal);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setTime(String parameterName, Time x, Calendar cal)
        throws SQLException
    {
        getOriginal().setTime(parameterName, x, cal);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setTimestamp(String parameterName, Timestamp x, Calendar cal)
        throws SQLException
    {
        getOriginal().setTimestamp(parameterName, x, cal);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setNull(String parameterName, int sqlType, String typeName)
        throws SQLException
    {
        getOriginal().setNull(parameterName, sqlType, typeName);
        handleStatementBind(parameterName, null);
    }

    @Override
    public String getString(String parameterName)
        throws SQLException
    {
        return getOriginal().getString(parameterName);
    }

    @Override
    public boolean getBoolean(String parameterName)
        throws SQLException
    {
        return getOriginal().getBoolean(parameterName);
    }

    @Override
    public byte getByte(String parameterName)
        throws SQLException
    {
        return getOriginal().getByte(parameterName);
    }

    @Override
    public short getShort(String parameterName)
        throws SQLException
    {
        return getOriginal().getShort(parameterName);
    }

    @Override
    public int getInt(String parameterName)
        throws SQLException
    {
        return getOriginal().getInt(parameterName);
    }

    @Override
    public long getLong(String parameterName)
        throws SQLException
    {
        return getOriginal().getLong(parameterName);
    }

    @Override
    public float getFloat(String parameterName)
        throws SQLException
    {
        return getOriginal().getFloat(parameterName);
    }

    @Override
    public double getDouble(String parameterName)
        throws SQLException
    {
        return getOriginal().getDouble(parameterName);
    }

    @Override
    public byte[] getBytes(String parameterName)
        throws SQLException
    {
        return getOriginal().getBytes(parameterName);
    }

    @Override
    public Date getDate(String parameterName)
        throws SQLException
    {
        return getOriginal().getDate(parameterName);
    }

    @Override
    public Time getTime(String parameterName)
        throws SQLException
    {
        return getOriginal().getTime(parameterName);
    }

    @Override
    public Timestamp getTimestamp(String parameterName)
        throws SQLException
    {
        return getOriginal().getTimestamp(parameterName);
    }

    @Override
    public Object getObject(String parameterName)
        throws SQLException
    {
        return getOriginal().getObject(parameterName);
    }

    @Override
    public BigDecimal getBigDecimal(String parameterName)
        throws SQLException
    {
        return getOriginal().getBigDecimal(parameterName);
    }

    @Override
    public Object getObject(String parameterName, Map<String, Class<?>> map)
        throws SQLException
    {
        return getOriginal().getObject(parameterName, map);
    }

    @Override
    public Ref getRef(String parameterName)
        throws SQLException
    {
        return getOriginal().getRef(parameterName);
    }

    @Override
    public Blob getBlob(String parameterName)
        throws SQLException
    {
        return getOriginal().getBlob(parameterName);
    }

    @Override
    public Clob getClob(String parameterName)
        throws SQLException
    {
        return getOriginal().getClob(parameterName);
    }

    @Override
    public Array getArray(String parameterName)
        throws SQLException
    {
        return getOriginal().getArray(parameterName);
    }

    @Override
    public Date getDate(String parameterName, Calendar cal)
        throws SQLException
    {
        return getOriginal().getDate(parameterName, cal);
    }

    @Override
    public Time getTime(String parameterName, Calendar cal)
        throws SQLException
    {
        return getOriginal().getTime(parameterName, cal);
    }

    @Override
    public Timestamp getTimestamp(String parameterName, Calendar cal)
        throws SQLException
    {
        return getOriginal().getTimestamp(parameterName, cal);
    }

    @Override
    public URL getURL(String parameterName)
        throws SQLException
    {
        return getOriginal().getURL(parameterName);
    }

    @Override
    public RowId getRowId(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getRowId(parameterIndex);
    }

    @Override
    public RowId getRowId(String parameterName)
        throws SQLException
    {
        return getOriginal().getRowId(parameterName);
    }

    @Override
    public void setRowId(String parameterName, RowId x)
        throws SQLException
    {
        getOriginal().setRowId(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setNString(String parameterName, String value)
        throws SQLException
    {
        getOriginal().setNString(parameterName, value);
        handleStatementBind(parameterName, value);
    }

    @Override
    public void setNCharacterStream(String parameterName, Reader value, long length)
        throws SQLException
    {
        getOriginal().setNCharacterStream(parameterName, value, length);
        handleStatementBind(parameterName, value);
    }

    @Override
    public void setNClob(String parameterName, NClob value)
        throws SQLException
    {
        getOriginal().setNClob(parameterName, value);
        handleStatementBind(parameterName, value);
    }

    @Override
    public void setClob(String parameterName, Reader reader, long length)
        throws SQLException
    {
        getOriginal().setClob(parameterName, reader, length);
        handleStatementBind(parameterName, reader);
    }

    @Override
    public void setBlob(String parameterName, InputStream inputStream, long length)
        throws SQLException
    {
        getOriginal().setBlob(parameterName, inputStream, length);
        handleStatementBind(parameterName, inputStream);
    }

    @Override
    public void setNClob(String parameterName, Reader reader, long length)
        throws SQLException
    {
        getOriginal().setNClob(parameterName, reader, length);
        handleStatementBind(parameterName, reader);
    }

    @Override
    public NClob getNClob(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getNClob(parameterIndex);
    }

    @Override
    public NClob getNClob(String parameterName)
        throws SQLException
    {
        return getOriginal().getNClob(parameterName);
    }

    @Override
    public void setSQLXML(String parameterName, SQLXML xmlObject)
        throws SQLException
    {
        getOriginal().setSQLXML(parameterName, xmlObject);
        handleStatementBind(parameterName, xmlObject);
    }

    @Override
    public SQLXML getSQLXML(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getSQLXML(parameterIndex);
    }

    @Override
    public SQLXML getSQLXML(String parameterName)
        throws SQLException
    {
        return getOriginal().getSQLXML(parameterName);
    }

    @Override
    public String getNString(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getNString(parameterIndex);
    }

    @Override
    public String getNString(String parameterName)
        throws SQLException
    {
        return getOriginal().getNString(parameterName);
    }

    @Override
    public Reader getNCharacterStream(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getNCharacterStream(parameterIndex);
    }

    @Override
    public Reader getNCharacterStream(String parameterName)
        throws SQLException
    {
        return getOriginal().getNCharacterStream(parameterName);
    }

    @Override
    public Reader getCharacterStream(int parameterIndex)
        throws SQLException
    {
        return getOriginal().getCharacterStream(parameterIndex);
    }

    @Override
    public Reader getCharacterStream(String parameterName)
        throws SQLException
    {
        return getOriginal().getCharacterStream(parameterName);
    }

    @Override
    public void setBlob(String parameterName, Blob x)
        throws SQLException
    {
        getOriginal().setBlob(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setClob(String parameterName, Clob x)
        throws SQLException
    {
        getOriginal().setClob(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setAsciiStream(String parameterName, InputStream x, long length)
        throws SQLException
    {
        getOriginal().setAsciiStream(parameterName, x, length);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setBinaryStream(String parameterName, InputStream x, long length)
        throws SQLException
    {
        getOriginal().setBinaryStream(parameterName, x, length);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setCharacterStream(String parameterName, Reader reader, long length)
        throws SQLException
    {
        getOriginal().setCharacterStream(parameterName, reader, length);
        handleStatementBind(parameterName, reader);
    }

    @Override
    public void setAsciiStream(String parameterName, InputStream x)
        throws SQLException
    {
        getOriginal().setAsciiStream(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setBinaryStream(String parameterName, InputStream x)
        throws SQLException
    {
        getOriginal().setBinaryStream(parameterName, x);
        handleStatementBind(parameterName, x);
    }

    @Override
    public void setCharacterStream(String parameterName, Reader reader)
        throws SQLException
    {
        getOriginal().setCharacterStream(parameterName, reader);
        handleStatementBind(parameterName, reader);
    }

    @Override
    public void setNCharacterStream(String parameterName, Reader value)
        throws SQLException
    {
        getOriginal().setNCharacterStream(parameterName, value);
        handleStatementBind(parameterName, value);
    }

    @Override
    public void setClob(String parameterName, Reader reader)
        throws SQLException
    {
        getOriginal().setClob(parameterName, reader);
        handleStatementBind(parameterName, reader);
    }

    @Override
    public void setBlob(String parameterName, InputStream inputStream)
        throws SQLException
    {
        getOriginal().setBlob(parameterName, inputStream);
        handleStatementBind(parameterName, inputStream);
    }

    @Override
    public void setNClob(String parameterName, Reader reader)
        throws SQLException
    {
        getOriginal().setNClob(parameterName, reader);
        handleStatementBind(parameterName, reader);
    }

    @Override
    public <T> T getObject(int parameterIndex, Class<T> type) throws SQLException {
        return getOriginal().getObject(parameterIndex, type);
    }

    @Override
    public <T> T getObject(String parameterName, Class<T> type) throws SQLException {
        return getOriginal().getObject(parameterName, type);
    }

}