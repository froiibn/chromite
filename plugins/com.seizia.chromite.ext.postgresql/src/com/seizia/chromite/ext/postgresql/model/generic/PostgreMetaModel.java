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
package com.seizia.chromite.ext.postgresql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreGenericDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreGenericTrigger;
import com.seizia.chromite.ext.postgresql.model.PostgreGenericTypeCache;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCQueryTransformProvider;
import com.seizia.chromite.model.exec.DBCQueryTransformType;
import com.seizia.chromite.model.exec.DBCQueryTransformer;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCBasicDataTypeCache;
import com.seizia.chromite.model.impl.sql.QueryTransformerLimit;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import org.jkiss.utils.CommonUtils;
import org.osgi.framework.Version;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PostgreMetaModel
 *
 * 설계: a routine's definition is read by its OID, which the PostgreSQL JDBC driver puts in the routine's specific name
 * ({@link #getRoutineOid}): the schema and the name alone find any one of the routines of an overloaded name. A driver that
 * writes another specific name is read by name, which tells the routine apart only where the name has one routine: an
 * overloaded name is then an error, never another routine's definition.
 * The server tells routines of one name apart by their input argument types, so this model reports overloaded names
 * ({@link #supportsOverloadedProcedureNames}): the generic routine manager then writes a routine's input argument types
 * where it names one routine (DROP). They are read by the OID too ({@link #getProcedureSignature}): the parameters the
 * model read are those of whatever routine has the name and arguments now. Schema Compare pairs routines by their names and
 * input argument types, which are read for a whole schema in one query by the OIDs ({@link #getProcedureArgumentTypes}): the
 * parameters are read with one driver call per routine name.
 * A view's DDL is its CREATE statement ({@link #getViewDDL}), as the dedicated PostgreSQL model writes it: the server keeps
 * only the query, and every caller shows or runs the text as a statement (the DDL tab, Generate SQL, Modify, Schema
 * Compare's script). A materialized view's DDL makes its indexes too, so that Modify replaces the view by dropping it and
 * running the DDL ({@link #isViewRecreatedOnChange}), as the dedicated model does.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: a routine's definition is read by its OID; it was read by its schema and name, so a routine whose
 *   name is overloaded could show the definition of another routine of that name (defect 523,
 *   docs/chromite/postgresql-schema-ddl.md).
 * - 2026-12-21 Chromite: reports overloaded routine names and reads a routine's arguments by its OID; DROP of one routine
 *   wrote its bare name, which the server refused while the name was overloaded and which dropped another routine of the
 *   name when only that one was left (defect 628,
 *   docs/chromite/model-fixes.md "일반 PostgreSQL 모델의 루틴 지우기").
 * - 2026-12-21 Chromite: reads the input argument types of a schema's routines in one query; Schema Compare paired the
 *   routines of an overloaded name by the name alone (defect 634,
 *   docs/chromite/model-fixes.md "일반 모델 루틴의 Schema Compare 짝짓기").
 * - 2026-12-21 Chromite: a view's DDL is its CREATE statement, and a materialized view has one; the DDL was the bare query,
 *   so Schema Compare's script dropped a changed view and ran a SELECT in place of making it (defect 641,
 *   docs/chromite/model-fixes.md "일반 PostgreSQL 모델의 뷰 DDL").
 * - 2026-12-21 Chromite: a materialized view's DDL makes its indexes, and a change of one drops it and runs the DDL; Modify's
 *   {@code CREATE MATERIALIZED VIEW} failed with "already exists" (defect 643,
 *   docs/chromite/model-fixes.md "일반 모델 구체화된 뷰의 Modify").
 * - 2026-12-21 Chromite: a routine whose specific name holds no OID is read by name only where the name has one routine;
 *   one routine's definition was shown for every routine of an overloaded name (defect 664,
 *   docs/chromite/model-fixes.md "다른 서버의 일반 모델 루틴 읽기").
 * - 2026-12-30 Chromite: the query of a sequence before PostgreSQL 10 quotes the schema and the name where they need it (task 1334,
 *   docs/chromite/quoted-names.md)
 */
public class PostgreMetaModel extends GenericMetaModel implements DBCQueryTransformProvider
{
    private Pattern ERROR_POSITION_PATTERN = Pattern.compile("\\n\\s*Position: ([0-9]+)");

    public PostgreMetaModel() {
        super();
    }

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new PostgreGenericDataSource(monitor, container, this);
    }

    @Override
    public JDBCBasicDataTypeCache createDataTypeCache(@NotNull GenericStructContainer container) {
        return new PostgreGenericTypeCache(container);
    }

    /**
     * The view's CREATE statement, in the shape of the dedicated PostgreSQL model ({@code PostgreUtils.getViewDDL}): a view is
     * {@code CREATE OR REPLACE VIEW}, a materialized view {@code CREATE MATERIALIZED VIEW … WITH [NO] DATA} (the server has
     * no OR REPLACE for a materialized view; the last clause keeps whether it holds rows), then the server's statements of its
     * indexes ({@code pg_indexes}) after a {@code -- View indexes:} line, as the dedicated model writes them (dropping the view
     * drops them). The server keeps only the query ({@code pg_views}, {@code pg_matviews}), and a materialized view is in
     * {@code pg_matviews} only. A definition that is already a CREATE statement (Redshift views without schema binding) is kept
     * as it is. A view no longer in the catalog has no definition (null).
     */
    @Override
    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        boolean materialized = GenericConstants.TABLE_TYPE_MATERIALIZED_VIEW.equalsIgnoreCase(sourceObject.getTableType());
        String definition;
        boolean populated = true;
        List<String> indexes = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read view definition")) {
            if (materialized) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT definition, ispopulated FROM pg_catalog.pg_matviews WHERE schemaname=? AND matviewname=?")) {
                    dbStat.setString(1, sourceObject.getContainer().getName());
                    dbStat.setString(2, sourceObject.getName());
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        if (!dbResult.next()) {
                            return null;
                        }
                        definition = dbResult.getString(1);
                        populated = dbResult.getBoolean(2);
                    }
                }
                try (JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT indexdef FROM pg_catalog.pg_indexes WHERE schemaname=? AND tablename=? ORDER BY indexname")) {
                    dbStat.setString(1, sourceObject.getContainer().getName());
                    dbStat.setString(2, sourceObject.getName());
                    try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                        while (dbResult.next()) {
                            indexes.add(dbResult.getString(1));
                        }
                    }
                }
            } else {
                definition = JDBCUtils.queryString(session, "SELECT definition FROM PG_CATALOG.PG_VIEWS WHERE SchemaName=? and ViewName=?", sourceObject.getContainer().getName(), sourceObject.getName());
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, sourceObject.getDataSource());
        }
        if (definition == null
            || SQLUtils.stripComments(sourceObject.getDataSource().getSQLDialect(), definition).strip().toLowerCase(Locale.ENGLISH).startsWith("create ")) {
            return definition;
        }
        String query = definition.strip();
        while (query.endsWith(";")) {
            query = query.substring(0, query.length() - 1).stripTrailing();
        }
        StringBuilder ddl = new StringBuilder(materialized ? "CREATE MATERIALIZED VIEW " : "CREATE OR REPLACE VIEW ")
            .append(DBUtils.getEntityScriptName(sourceObject, options))
            .append("\nAS ").append(query);
        if (materialized) {
            ddl.append(populated ? "\nWITH DATA" : "\nWITH NO DATA");
        }
        ddl.append(';');
        if (!indexes.isEmpty()) {
            ddl.append("\n\n-- View indexes:\n");
            for (String index : indexes) {
                ddl.append(index).append(";\n");
            }
        }
        return ddl.toString();
    }

    /**
     * A materialized view: the server has no {@code CREATE OR REPLACE} for one, and its DDL ({@link #getViewDDL}) makes its
     * indexes again, as the dedicated PostgreSQL model's does.
     */
    @Override
    public boolean isViewRecreatedOnChange(@NotNull GenericView view) {
        return GenericConstants.TABLE_TYPE_MATERIALIZED_VIEW.equalsIgnoreCase(view.getTableType());
    }

    @Override
    public String getProcedureDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure sourceObject) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Read procedure definition")) {
            String definition = sourceObject.getDataSource().isServerVersionAtLeast(8, 4) ? "pg_get_functiondef(p.oid)" : "prosrc";
            long oid = getRoutineOid(sourceObject);
            if (oid != 0) {
                return JDBCUtils.queryString(session, "SELECT " + definition + " FROM pg_catalog.pg_proc p WHERE p.oid=?", oid);
            }
            // A driver that gives another specific name: by name, which tells the routine apart only where the name has one
            // routine (an overloaded name is an error, never another routine's definition)
            List<String[]> rows = new ArrayList<>();
            try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT " + definition +
                " FROM pg_catalog.pg_proc P, pg_catalog.pg_namespace NS\n" +
                "WHERE ns.oid=p.pronamespace AND ns.nspname=? AND p.proname=?")) {
                dbStat.setString(1, sourceObject.getContainer().getName());
                dbStat.setString(2, sourceObject.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        rows.add(new String[]{null, dbResult.getString(1)});
                    }
                }
            }
            return rows.isEmpty() ? null : getCatalogProcedureRow(monitor, sourceObject, rows)[1];
        } catch (SQLException e) {
            throw new DBDatabaseException(e, sourceObject.getDataSource());
        }
    }

    /**
     * The routine's OID from its specific name, {@code proname_oid} as the PostgreSQL JDBC driver writes it
     * ({@code getFunctions}, {@code getProcedures}); 0 for any other form.
     */
    private static long getRoutineOid(@NotNull GenericProcedure procedure) {
        String prefix = procedure.getName() + "_";
        String specificName = procedure.getUniqueName();
        if (specificName.length() > prefix.length() && specificName.startsWith(prefix)) {
            String oid = specificName.substring(prefix.length());
            if (oid.length() <= 10 && oid.chars().allMatch(c -> c >= '0' && c <= '9')) {
                return Long.parseLong(oid);
            }
        }
        return 0;
    }

    /**
     * Routines of one name are told apart by their input argument types (overloads), so a statement that names one routine
     * writes them: a bare name is refused while the name is overloaded and drops whatever routine has the name otherwise.
     * Redshift, which shares this model, requires the argument types in DROP FUNCTION and DROP PROCEDURE always.
     */
    @Override
    public boolean supportsOverloadedProcedureNames() {
        return true;
    }

    /**
     * The routine's input arguments as the server identifies it ({@code pg_get_function_identity_arguments} by its OID). The
     * parameters the model read follow the routine's name: after another session replaced the routine by one with other
     * arguments they are the new routine's, and the statement would name a routine the user did not pick. A routine that no
     * longer exists is an error. A driver that writes another specific name, and servers before 8.4, use the parameters.
     */
    @NotNull
    @Override
    public String getProcedureSignature(@NotNull DBRProgressMonitor monitor, @NotNull GenericProcedure procedure) throws DBException {
        long oid = getRoutineOid(procedure);
        if (oid == 0 || !procedure.getDataSource().isServerVersionAtLeast(8, 4)) {
            return super.getProcedureSignature(monitor, procedure);
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, procedure, "Read routine arguments")) {
            String arguments = JDBCUtils.queryString(session,
                "SELECT pg_catalog.pg_get_function_identity_arguments(p.oid) FROM pg_catalog.pg_proc p WHERE p.oid=?", oid);
            if (arguments == null) {
                throw new DBException("Routine '" + procedure.getFullyQualifiedName(DBPEvaluationContext.UI) + "' no longer exists");
            }
            return procedure.getFullyQualifiedName(DBPEvaluationContext.DML) + "(" + arguments + ")";
        } catch (SQLException e) {
            throw new DBDatabaseException(e, procedure.getDataSource());
        }
    }

    /**
     * The input argument types of the schema's routines as the server identifies them ({@code oidvectortypes} of
     * {@code proargtypes}, which holds the input arguments of functions and procedures alike), in one query by their OIDs. A
     * routine without an OID in its specific name or no longer in the schema uses the parameters.
     */
    @NotNull
    @Override
    public Map<GenericProcedure, String> getProcedureArgumentTypes(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericStructContainer container,
        @NotNull Collection<? extends GenericProcedure> procedures
    ) throws DBException {
        Map<Long, GenericProcedure> byOid = new HashMap<>();
        List<GenericProcedure> others = new ArrayList<>();
        for (GenericProcedure procedure : procedures) {
            long oid = getRoutineOid(procedure);
            if (oid == 0) {
                others.add(procedure);
            } else {
                byOid.put(oid, procedure);
            }
        }
        Map<GenericProcedure, String> result = new IdentityHashMap<>();
        if (!byOid.isEmpty()) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Read routine argument types");
                 JDBCPreparedStatement dbStat = session.prepareStatement(
                     "SELECT p.oid, pg_catalog.oidvectortypes(p.proargtypes) FROM pg_catalog.pg_proc p, pg_catalog.pg_namespace ns\n" +
                     "WHERE ns.oid=p.pronamespace AND ns.nspname=?")) {
                dbStat.setString(1, container.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        GenericProcedure procedure = byOid.remove(dbResult.getLong(1));
                        if (procedure != null) {
                            result.put(procedure, CommonUtils.notEmpty(dbResult.getString(2)));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new DBDatabaseException(e, container.getDataSource());
            }
        }
        others.addAll(byOid.values());
        if (!others.isEmpty()) {
            result.putAll(super.getProcedureArgumentTypes(monitor, container, others));
        }
        return result;
    }

    @Override
    public boolean supportsSequences(@NotNull GenericDataSource dataSource) {
        Version databaseVersion = dataSource.getInfo().getDatabaseVersion();
        return databaseVersion.getMajor() >= 9 || databaseVersion.getMajor() == 8 && databaseVersion.getMinor() >= 4;
    }

    @Override
    public JDBCStatement prepareSequencesLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer container) throws SQLException {
        JDBCPreparedStatement dbStat = session.prepareStatement("SELECT sequence_name FROM information_schema.sequences WHERE sequence_schema=?");
        dbStat.setString(1, container.getName());
        return dbStat;
    }

    @Override
    public GenericSequence createSequenceImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @NotNull JDBCResultSet dbResult) throws DBException {
        Version databaseVersion = container.getDataSource().getInfo().getDatabaseVersion();
        String name = JDBCUtils.safeGetString(dbResult, 1);
        if (CommonUtils.isEmpty(name)) {
            return null;
        }
        String sequenceSql = "SELECT last_value,min_value,max_value,increment_by from " +
            DBUtils.getQuotedIdentifier(container) + "." + container.getDataSource().getSQLDialect().getQuotedObjectName(name);
        if (databaseVersion.getMajor() >= 10) {
            sequenceSql = "SELECT last_value, min_value, max_value, increment_by from pg_catalog.pg_sequences where schemaname=? and sequencename=?";
        }
        try (JDBCPreparedStatement dbSeqStat = session.prepareStatement(sequenceSql)) {
            if (databaseVersion.getMajor() >= 10) {
                dbSeqStat.setString(1, container.getName());
                dbSeqStat.setString(2, dbResult.getString(1));
            }
            try (JDBCResultSet seqResults = dbSeqStat.executeQuery()) {
                seqResults.next();
                return new GenericSequence(
                    container,
                    name,
                    PostgreUtils.getObjectComment(session.getProgressMonitor(), container, container.getName(), name),
                    JDBCUtils.safeGetLong(seqResults, 1),
                    JDBCUtils.safeGetLong(seqResults, 2),
                    JDBCUtils.safeGetLong(seqResults, 3),
                    JDBCUtils.safeGetLong(seqResults, 4));
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, container.getDataSource());
        }
    }

    @Override
    public boolean supportsTriggers(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableTriggersLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer genericStructContainer, @Nullable GenericTableBase table) throws SQLException {
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT trigger_name, event_object_table as OWNER, event_manipulation,action_order,action_condition,action_statement,action_orientation");
        if (genericStructContainer.getDataSource().isServerVersionAtLeast(9, 1)) {
            sql.append(",action_timing\n");
        } else {
            sql.append("\n");
        }
        sql.append("FROM INFORMATION_SCHEMA.TRIGGERS\n" +
            "WHERE ");
        if (table == null) {
            sql.append("trigger_schema=?");
        } else {
            sql.append("event_object_schema=? AND event_object_table=?");
        }
        JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString());
        if (table == null) {
            dbStat.setString(1, genericStructContainer.getName());
        } else {
            dbStat.setString(1, table.getSchema().getName());
            dbStat.setString(2, table.getName());
        }
        return dbStat;
    }

    @NotNull
    @Override
    public GenericTrigger createTableTriggerImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer genericStructContainer, @NotNull GenericTableBase genericTableBase, String name, @NotNull JDBCResultSet dbResult) throws DBException {
        if (CommonUtils.isEmpty(name)) {
            name = JDBCUtils.safeGetString(dbResult, "trigger_name");
        }
        if (CommonUtils.isEmpty(name)) {
            return null;
        }
        String manipulation = JDBCUtils.safeGetString(dbResult, "event_manipulation");
        String description = "";
        return new PostgreGenericTrigger(
            genericTableBase,
            name,
            description,
            manipulation,
            JDBCUtils.safeGetString(dbResult, "action_orientation"),
            genericStructContainer.getDataSource().isServerVersionAtLeast(9, 1) ? JDBCUtils.safeGetString(dbResult, "action_timing") : null,
            JDBCUtils.safeGetString(dbResult, "action_statement"));
    }

    @Override
    public List<PostgreGenericTrigger> loadTriggers(@NotNull DBRProgressMonitor monitor, @NotNull GenericStructContainer container, @Nullable GenericTableBase table) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Read triggers")) {
            StringBuilder sql = new StringBuilder();
            sql.append("SELECT trigger_name,event_manipulation,action_order,action_condition,action_statement,action_orientation");
            if (container.getDataSource().isServerVersionAtLeast(9, 1)) {
                sql.append(",action_timing\n");
            } else {
                sql.append("\n");
            }
            sql.append("FROM INFORMATION_SCHEMA.TRIGGERS\n" +
                "WHERE ");
            if (table == null) {
                sql.append("trigger_schema=? AND event_object_table IS NULL");
            } else {
                sql.append("event_object_schema=? AND event_object_table=?");
            }
            try (JDBCPreparedStatement dbStat = session.prepareStatement(sql.toString())) {
                if (table == null) {
                    dbStat.setString(1, container.getSchema().getName());
                } else {
                    dbStat.setString(1, table.getSchema().getName());
                    dbStat.setString(2, table.getName());
                }
                Map<String, PostgreGenericTrigger> result = new LinkedHashMap<>();

                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String name = JDBCUtils.safeGetString(dbResult, "trigger_name");
                        if (name == null) {
                            continue;
                        }
                        String manipulation = JDBCUtils.safeGetString(dbResult, "event_manipulation");
                        PostgreGenericTrigger trigger = result.get(name);
                        if (trigger != null) {
                            trigger.addManipulation(manipulation);
                            continue;
                        }
                        String description = "";
                        trigger = new PostgreGenericTrigger(
                            table,
                            name,
                            description,
                            manipulation,
                            JDBCUtils.safeGetString(dbResult, "action_orientation"),
                            JDBCUtils.safeGetString(dbResult, "action_timing"),
                            JDBCUtils.safeGetString(dbResult, "action_statement"));
                        result.put(name, trigger);
                    }
                }
                return new ArrayList<>(result.values());

            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, container.getDataSource());
        }
    }

    @Override
    public String getTriggerDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTrigger trigger) throws DBException {
        // Never be here
        return null;
    }

    @Nullable
    @Override
    public DBCQueryPlanner getQueryPlanner(@NotNull GenericDataSource dataSource) {
        return new PostgreGenericQueryPlaner(dataSource);
    }

    @Nullable
    @Override
    public DBPErrorAssistant.ErrorPosition getErrorPosition(@NotNull Throwable error) {
        String message = error.getMessage();
        if (!CommonUtils.isEmpty(message)) {
            Matcher matcher = ERROR_POSITION_PATTERN.matcher(message);
            if (matcher.find()) {
                DBPErrorAssistant.ErrorPosition pos = new DBPErrorAssistant.ErrorPosition();
                pos.position = Integer.parseInt(matcher.group(1)) - 1;
                return pos;
            }
        }
        return null;
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return new QueryTransformerLimit(false, true);
        }
        return null;
    }

}
