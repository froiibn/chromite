/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPOverloadedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.generator.SQLGeneratorDDL;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSPackage;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Metadata tools on JDBC {@link DatabaseMetaData}: databases, schemas, tables, columns, keys, indexes, routines, search; DDL from the model.
 *
 * 설계: 목록·구조는 DBeaver 탐색기 캐시가 아니라 드라이버 메타데이터를 매번 읽는다. 에이전트가 방금 만든 테이블도 바로 보여야 하고
 * (탐색기 캐시는 새로 고침 전까지 모른다), JDBC 메타데이터는 모든 드라이버에 있다. 이름 패턴의 {@code _}, {@code %}는 이스케이프하고
 * 결과를 정확한 이름으로 다시 거른다. DDL은 DDL 탭이 있는 객체({@link DBPScriptObject}, 표 포함)면 DDL 탭과 같은 생성기
 * ({@link SQLGeneratorDDL}, 기본 옵션)로 만들어 DDL 탭과 같은 글을 준다. 에이전트가 사용자가 보는 글, 붙여 실행하는 글을 보게 하기 위해서다.
 * 표만 표 DDL 생성기({@link DBStructUtils#generateTableDDL})로 따로 만들면 머리 주석, PostgreSQL의 붙은 트리거, MySQL/MariaDB의
 * {@code SHOW CREATE TABLE}(엔진, 문자 집합)이 빠진 다른 글이 되었다. DDL 탭이 없는 객체만 객체 관리자의 CREATE다.
 * 객체는 SQL 이름 풀이처럼 컨테이너의 {@code getChild}(표·뷰)로 먼저 찾고, 없으면 Object Explorer가 컨테이너 아래 폴더에 보이는
 * 객체(시퀀스, 동의어, 루틴, 트리거, 형식, 패키지)에서, 그래도 없으면 컨테이너 표들의 트리거에서 찾는다. {@code getChild}는 SQL 이름
 * 풀이와 자동 완성이 표를 기대하고 쓰므로 바꾸지 않는다. 찾지 못하면 모델에 있는 가장 가까운 컨테이너(그 스키마, 없으면 데이터베이스,
 * 그것도 없으면 연결)를 Object Explorer의 새로 고침처럼(모델 캐시와 폴더) 새로 고친 뒤 한 번 더 찾는다({@link AgentModelLookup}).
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-15 listIndexes·listForeignKeys를 describeTable에 합침(옛 ID는 별칭. describeTable이 둘을 이미 담는다), 이름 거르기 인수
 *   pattern → contains
 *   (도구 정리, docs/chromite/ai-agent.md "별칭")
 * - 2026-12-20 getObjectDdl: 표가 아닌 객체는 DDL 탭의 글, 표·뷰 밖의 객체도 이름으로 찾음(Object Explorer 폴더, 표의 트리거).
 *   PostgreSQL 시퀀스가 "table editor not found"였고 루틴·트리거·SQL Server 시퀀스·동의어는 찾지 못했다. 다시 찾기 전의 새로 고침은 컨테이너의
 *   탐색기 노드로 한다(PostgreSQL에서는 새로 고칠 컨테이너를 찾지 못했다) (결함 564, docs/chromite/ai-agent.md "getObjectDdl")
 * - 2026-12-20 getObjectDdl: 표도 DDL 탭의 글. 표 DDL 생성기의 글은 DDL 탭과 달랐다(머리 주석, PostgreSQL의 붙은 트리거, MariaDB의 엔진·문자 집합이
 *   없음) (결함 571, docs/chromite/ai-agent.md "getObjectDdl")
 * - 2026-12-20 getObjectDdl: 다시 찾기 전의 새로 고침은 모델에 있는 가장 가까운 컨테이너({@link AgentModelLookup}). 연결한 뒤 만든 스키마·
 *   데이터베이스의 개체를 찾지 못했다: 새로 고칠 스키마가 모델에 없어 아무것도 새로 고치지 않았다 (결함 575, docs/chromite/ai-agent.md
 *   "모델에서 이름 찾기")
 * - 2026-12-22 메타데이터 도구와 getObjectDdl의 이름 찾기가 {@link AgentSql.Mode#METADATA}로 실행됨(작업 692). 드라이버 메타데이터만
 *   읽으므로 "단일 연결" 연결에서도 그대로 동작한다 (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-24 getObjectDdl의 정의와 표·열·루틴의 주석에서 다른 서버의 비밀번호를 가림({@link AISecretMask}): 외부 서버·외부 표의 OPTIONS, MariaDB
 *   Spider의 표 주석이 비밀번호를 담은 채 AI 제공자로 갔다. DDL 탭의 글은 그대로다
 *   (작업 703, docs/chromite/ai-agent.md "저장된 비밀번호 가리기")
 * - 2026-12-27 드라이버가 구현하지 않은 메타데이터 호출을 오류와 구별함({@link #openIfSupported}): SQLite에서 listSchemas가 글 없는 오류로
 *   실패했다. 거르는 인수가 있는 {@code getSchemas}가 없으면 인수 없는 것을 읽고, 드라이버가 알려 주지 않는 것은 {@code note}로 알린다.
 *   SQL Server의 listSchemas에 dbo 같은 기본 스키마가 빠지던 것도 고침
 *   (작업 773, docs/chromite/ai-agent.md "드라이버가 구현하지 않은 메타데이터")
 */
public class MetadataTools extends AgentTool {

    private static final Log log = Log.getLog(MetadataTools.class);

    // The text a name contains (listSchemas, listTables, listRoutines, searchObjects; "pattern" before 26.1.0)
    private static final String PARAM_CONTAINS = "contains"; //$NON-NLS-1$

    @NotNull
    @Override
    protected JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        if (toolId.equals("getObjectDdl")) {
            return objectDdl(context, container, args);
        }
        DbFamily family;
        AgentSql.connect(context.getMonitor(), container);
        family = DbFamily.of(container);
        String database = AgentArgs.getString(args, "database");
        return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.METADATA, (connection, runner) -> switch (toolId) {
            case "listDatabases" -> listDatabases(connection);
            case "listSchemas" -> listSchemas(connection, args);
            case "listTables" -> listTables(connection, family, args);
            case "describeTable" -> describeTable(connection, family, AgentArgs.require(args, "table"));
            case "listRoutines" -> listRoutines(connection, family, args);
            case "searchObjects" -> searchObjects(connection, args);
            default -> throw unknownTool(toolId);
        });
    }

    /**
     * One call of the driver's metadata.
     */
    @FunctionalInterface
    private interface MetadataCall {
        @NotNull
        ResultSet open() throws SQLException;
    }

    /**
     * The rows of a metadata call that a driver may leave out because its database has no such objects (SQLite: schemas), or
     * null when the driver does not implement it. An error of the call is thrown as always: only "not implemented" is no error.
     */
    @Nullable
    private static ResultSet openIfSupported(@NotNull MetadataCall call) throws SQLException {
        try {
            return call.open();
        } catch (SQLFeatureNotSupportedException | UnsupportedOperationException | AbstractMethodError e) {
            log.debug("The driver does not implement a metadata call: " + e);
            return null;
        }
    }

    /**
     * Says what the driver did not tell, so that the model does not take a missing answer for "there are none".
     */
    private static void addNotReported(@NotNull JsonObject json, @NotNull List<String> notReported) {
        if (!notReported.isEmpty()) {
            json.addProperty("note", "The database driver does not report: " + String.join(", ", notReported));
        }
    }

    @NotNull
    private static JsonObject listDatabases(@NotNull Connection connection) throws SQLException {
        JsonArray list = new JsonArray();
        List<String> notReported = new ArrayList<>();
        try (ResultSet rs = openIfSupported(connection.getMetaData()::getCatalogs)) {
            if (rs == null) {
                notReported.add("databases");
            }
            while (rs != null && rs.next()) {
                list.add(rs.getString(1));
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("current", connection.getCatalog());
        json.add("databases", list);
        addNotReported(json, notReported);
        return json;
    }

    @NotNull
    private static JsonObject listSchemas(@NotNull Connection connection, @NotNull Map<String, Object> args) throws SQLException {
        JsonArray list = new JsonArray();
        List<String> notReported = new ArrayList<>();
        DatabaseMetaData meta = connection.getMetaData();
        String catalog = connection.getCatalog();
        String pattern = AgentArgs.getString(args, PARAM_CONTAINS);
        boolean filtered;
        // "%" and not null for all: with a catalog and null, the SQL Server driver leaves out the built-in schemas (dbo)
        try (ResultSet rs = openIfSupported(() -> meta.getSchemas(catalog, pattern == null ? "%" : "%" + pattern + "%"))) {
            filtered = rs != null;
            while (rs != null && rs.next()) {
                list.add(rs.getString("TABLE_SCHEM"));
            }
        }
        if (!filtered) {
            // The call with a filter came with JDBC 4. Without it the driver may still have schemas (jTDS) or tell with the
            // older call that there are none (SQLite: no rows), so the older one answers and is filtered here
            try (ResultSet rs = openIfSupported(meta::getSchemas)) {
                if (rs == null) {
                    notReported.add("schemas");
                }
                while (rs != null && rs.next()) {
                    String schema = rs.getString("TABLE_SCHEM");
                    String schemaCatalog = safeString(rs, "TABLE_CATALOG");
                    if (schema != null && (CommonUtils.isEmpty(catalog) || CommonUtils.isEmpty(schemaCatalog) || catalog.equals(schemaCatalog))
                        && (pattern == null || schema.toLowerCase(Locale.ROOT).contains(pattern.toLowerCase(Locale.ROOT)))
                    ) {
                        list.add(schema);
                    }
                }
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("database", catalog);
        json.addProperty("current", AgentNames.currentSchema(connection));
        json.add("schemas", list);
        addNotReported(json, notReported);
        return json;
    }

    @NotNull
    private static JsonObject listTables(
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Map<String, Object> args
    ) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        boolean catalogNames = family == DbFamily.MYSQL || family == DbFamily.MARIADB;
        String schema = AgentArgs.getString(args, "schema");
        String catalog = catalogNames ? (schema != null ? schema : connection.getCatalog()) : connection.getCatalog();
        String schemaPattern = catalogNames ? null : schema == null ? AgentNames.currentSchema(connection) :
            AgentNames.normalize(meta, schema);
        String pattern = AgentArgs.getString(args, PARAM_CONTAINS);
        List<String> types = AgentArgs.getList(args, "types");
        String[] typeArray = types.isEmpty() ? new String[] {"TABLE", "VIEW"} :
            types.stream().map(t -> t.toUpperCase(Locale.ROOT)).toArray(String[]::new);
        AgentLimits limits = AgentLimits.of(args, 1000);
        JsonArray list = new JsonArray();
        boolean more = false;
        try (ResultSet rs = meta.getTables(catalog, schemaPattern,
            pattern == null ? "%" : "%" + AgentNames.pattern(meta, pattern) + "%", typeArray)) {
            while (rs.next()) {
                if (list.size() >= limits.maxRows()) {
                    more = true;
                    break;
                }
                JsonObject table = new JsonObject();
                table.addProperty("schema", catalogNames ? rs.getString("TABLE_CAT") : rs.getString("TABLE_SCHEM"));
                table.addProperty("name", rs.getString("TABLE_NAME"));
                table.addProperty("type", rs.getString("TABLE_TYPE"));
                String remarks = rs.getString("REMARKS");
                if (remarks != null && !remarks.isBlank()) {
                    table.addProperty("comment", AISecretMask.maskComment(remarks));
                }
                list.add(table);
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("database", connection.getCatalog());
        json.addProperty("schema", catalogNames ? catalog : schemaPattern);
        json.add("tables", list);
        json.addProperty("count", list.size());
        json.addProperty("hasMore", more);
        return json;
    }

    @NotNull
    private static JsonObject describeTable(@NotNull Connection connection, @NotNull DbFamily family, @NotNull String table)
        throws SQLException, AIToolArgumentException {
        AgentNames.QName name = AgentNames.resolve(connection, family, table);
        DatabaseMetaData meta = connection.getMetaData();
        JsonArray columns = new JsonArray();
        String tableType = null;
        try (ResultSet rs = meta.getTables(name.catalog(), AgentNames.pattern(meta, name.schema()), AgentNames.pattern(meta, name.name()), null)) {
            while (rs.next()) {
                if (name.name().equals(rs.getString("TABLE_NAME"))) {
                    tableType = rs.getString("TABLE_TYPE");
                    break;
                }
            }
        }
        if (tableType == null) {
            throw new AIToolArgumentException("Table '" + name.display() + "' not found. Call listTables or searchObjects.");
        }
        try (ResultSet rs = meta.getColumns(name.catalog(), AgentNames.pattern(meta, name.schema()), AgentNames.pattern(meta, name.name()), null)) {
            while (rs.next()) {
                if (!name.name().equals(rs.getString("TABLE_NAME"))) {
                    continue;
                }
                JsonObject column = new JsonObject();
                column.addProperty("name", rs.getString("COLUMN_NAME"));
                column.addProperty("type", rs.getString("TYPE_NAME"));
                int size = rs.getInt("COLUMN_SIZE");
                if (!rs.wasNull()) {
                    column.addProperty("size", size);
                }
                int digits = rs.getInt("DECIMAL_DIGITS");
                if (!rs.wasNull() && digits != 0) {
                    column.addProperty("scale", digits);
                }
                column.addProperty("nullable", rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls);
                String def = rs.getString("COLUMN_DEF");
                if (def != null) {
                    column.addProperty("default", def);
                }
                String auto = safeString(rs, "IS_AUTOINCREMENT");
                if ("YES".equals(auto)) {
                    column.addProperty("autoIncrement", true);
                }
                String remarks = rs.getString("REMARKS");
                if (remarks != null && !remarks.isBlank()) {
                    column.addProperty("comment", AISecretMask.maskComment(remarks));
                }
                columns.add(column);
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("table", name.display());
        json.addProperty("type", tableType);
        json.add("columns", columns);
        List<String> notReported = new ArrayList<>();
        json.add("primaryKey", primaryKey(meta, name, notReported));
        json.add("indexes", indexes(meta, name, notReported));
        json.add("foreignKeys", foreignKeys(() -> meta.getImportedKeys(name.catalog(), name.schema(), name.name()), "foreignKeys", notReported));
        json.add("referencedBy", foreignKeys(() -> meta.getExportedKeys(name.catalog(), name.schema(), name.name()), "referencedBy", notReported));
        addNotReported(json, notReported);
        return json;
    }

    @NotNull
    private static JsonElement primaryKey(
        @NotNull DatabaseMetaData meta,
        @NotNull AgentNames.QName name,
        @NotNull List<String> notReported
    ) throws SQLException {
        Map<Integer, String> columns = new java.util.TreeMap<>();
        String keyName = null;
        try (ResultSet rs = openIfSupported(() -> meta.getPrimaryKeys(name.catalog(), name.schema(), name.name()))) {
            if (rs == null) {
                notReported.add("primaryKey");
            }
            while (rs != null && rs.next()) {
                columns.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
                keyName = rs.getString("PK_NAME");
            }
        }
        if (columns.isEmpty()) {
            return com.google.gson.JsonNull.INSTANCE;
        }
        JsonObject pk = new JsonObject();
        pk.addProperty("name", keyName);
        pk.addProperty("columns", String.join(", ", columns.values()));
        return pk;
    }

    /**
     * Indexes of a table: name, unique, columns in order.
     */
    @NotNull
    private static JsonArray indexes(
        @NotNull DatabaseMetaData meta,
        @NotNull AgentNames.QName name,
        @NotNull List<String> notReported
    ) throws SQLException {
        Map<String, JsonObject> indexes = new LinkedHashMap<>();
        Map<String, Map<Integer, String>> columns = new LinkedHashMap<>();
        try (ResultSet rs = openIfSupported(() -> meta.getIndexInfo(name.catalog(), name.schema(), name.name(), false, true))) {
            if (rs == null) {
                notReported.add("indexes");
            }
            while (rs != null && rs.next()) {
                String index = rs.getString("INDEX_NAME");
                if (index == null || rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
                    continue;
                }
                JsonObject json = indexes.computeIfAbsent(index, k -> new JsonObject());
                json.addProperty("name", index);
                json.addProperty("unique", !rs.getBoolean("NON_UNIQUE"));
                String column = rs.getString("COLUMN_NAME");
                String order = rs.getString("ASC_OR_DESC");
                columns.computeIfAbsent(index, k -> new java.util.TreeMap<>())
                    .put((int) rs.getShort("ORDINAL_POSITION"), "D".equals(order) ? column + " DESC" : column);
                String filter = rs.getString("FILTER_CONDITION");
                if (filter != null && !filter.isBlank()) {
                    json.addProperty("filter", filter);
                }
            }
        }
        JsonArray list = new JsonArray();
        for (Map.Entry<String, JsonObject> e : indexes.entrySet()) {
            e.getValue().addProperty("columns", String.join(", ", columns.get(e.getKey()).values()));
            list.add(e.getValue());
        }
        return list;
    }

    /**
     * Foreign keys of a table, or the foreign keys of other tables that point to it: the call decides which.
     */
    @NotNull
    private static JsonArray foreignKeys(@NotNull MetadataCall call, @NotNull String member, @NotNull List<String> notReported)
        throws SQLException {
        try (ResultSet rs = openIfSupported(call)) {
            if (rs == null) {
                notReported.add(member);
                return new JsonArray();
            }
            return readKeys(rs);
        }
    }

    @NotNull
    private static JsonArray readKeys(@NotNull ResultSet rs) throws SQLException {
        Map<String, JsonObject> keys = new LinkedHashMap<>();
        Map<String, List<String>> from = new LinkedHashMap<>();
        Map<String, List<String>> to = new LinkedHashMap<>();
        while (rs.next()) {
            String fkTable = join(rs.getString("FKTABLE_SCHEM"), rs.getString("FKTABLE_CAT"), rs.getString("FKTABLE_NAME"));
            String pkTable = join(rs.getString("PKTABLE_SCHEM"), rs.getString("PKTABLE_CAT"), rs.getString("PKTABLE_NAME"));
            String keyName = rs.getString("FK_NAME");
            String id = fkTable + "/" + (keyName == null ? pkTable : keyName);
            JsonObject key = keys.computeIfAbsent(id, k -> new JsonObject());
            key.addProperty("name", keyName);
            key.addProperty("table", fkTable);
            key.addProperty("referencedTable", pkTable);
            key.addProperty("onDelete", rule(rs.getShort("DELETE_RULE")));
            key.addProperty("onUpdate", rule(rs.getShort("UPDATE_RULE")));
            from.computeIfAbsent(id, k -> new ArrayList<>()).add(rs.getString("FKCOLUMN_NAME"));
            to.computeIfAbsent(id, k -> new ArrayList<>()).add(rs.getString("PKCOLUMN_NAME"));
        }
        JsonArray list = new JsonArray();
        for (Map.Entry<String, JsonObject> e : keys.entrySet()) {
            e.getValue().addProperty("columns", String.join(", ", from.get(e.getKey())));
            e.getValue().addProperty("referencedColumns", String.join(", ", to.get(e.getKey())));
            list.add(e.getValue());
        }
        return list;
    }

    @NotNull
    private static String rule(short rule) {
        return switch (rule) {
            case DatabaseMetaData.importedKeyCascade -> "CASCADE";
            case DatabaseMetaData.importedKeySetNull -> "SET NULL";
            case DatabaseMetaData.importedKeySetDefault -> "SET DEFAULT";
            case DatabaseMetaData.importedKeyRestrict -> "RESTRICT";
            default -> "NO ACTION";
        };
    }

    @NotNull
    private static String join(@Nullable String schema, @Nullable String catalog, @NotNull String name) {
        String owner = schema != null ? schema : catalog;
        return owner == null ? name : owner + "." + name;
    }

    @NotNull
    private static JsonObject listRoutines(
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Map<String, Object> args
    ) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        boolean catalogNames = family == DbFamily.MYSQL || family == DbFamily.MARIADB;
        String schema = AgentArgs.getString(args, "schema");
        String catalog = catalogNames ? (schema != null ? schema : connection.getCatalog()) : connection.getCatalog();
        String schemaPattern = catalogNames ? null : schema == null ? AgentNames.currentSchema(connection) : AgentNames.normalize(meta, schema);
        String pattern = AgentArgs.getString(args, PARAM_CONTAINS);
        String namePattern = pattern == null ? "%" : "%" + AgentNames.pattern(meta, pattern) + "%";
        Map<String, JsonObject> routines = new LinkedHashMap<>();
        List<String> notReported = new ArrayList<>();
        try (ResultSet rs = openIfSupported(() -> meta.getProcedures(catalog, schemaPattern, namePattern))) {
            if (rs == null) {
                notReported.add("procedures");
            }
            while (rs != null && rs.next()) {
                String name = rs.getString("PROCEDURE_NAME");
                // SQL Server appends ";1" (procedure number)
                int semicolon = name.indexOf(';');
                name = semicolon > 0 ? name.substring(0, semicolon) : name;
                String owner = catalogNames ? rs.getString("PROCEDURE_CAT") : rs.getString("PROCEDURE_SCHEM");
                JsonObject routine = new JsonObject();
                routine.addProperty("schema", owner);
                routine.addProperty("name", name);
                routine.addProperty("type", rs.getShort("PROCEDURE_TYPE") == DatabaseMetaData.procedureReturnsResult ? "FUNCTION" : "PROCEDURE");
                String remarks = rs.getString("REMARKS");
                if (remarks != null && !remarks.isBlank()) {
                    routine.addProperty("comment", AISecretMask.maskComment(remarks));
                }
                routines.putIfAbsent(owner + "." + name, routine);
            }
        }
        try (ResultSet rs = meta.getFunctions(catalog, schemaPattern, namePattern)) {
            while (rs.next()) {
                String name = rs.getString("FUNCTION_NAME");
                int semicolon = name.indexOf(';');
                name = semicolon > 0 ? name.substring(0, semicolon) : name;
                String owner = catalogNames ? rs.getString("FUNCTION_CAT") : rs.getString("FUNCTION_SCHEM");
                JsonObject routine = routines.get(owner + "." + name);
                if (routine == null) {
                    routine = new JsonObject();
                    routine.addProperty("schema", owner);
                    routine.addProperty("name", name);
                    routines.put(owner + "." + name, routine);
                }
                routine.addProperty("type", "FUNCTION");
            }
        } catch (SQLException | AbstractMethodError e) {
            // old drivers without getFunctions: procedures only
        }
        JsonArray list = new JsonArray();
        routines.values().forEach(list::add);
        JsonObject json = new JsonObject();
        json.add("routines", list);
        json.addProperty("count", list.size());
        json.addProperty("hint", "getRoutineSource gives the source with line numbers and the parameters");
        addNotReported(json, notReported);
        return json;
    }

    @NotNull
    private static JsonObject searchObjects(@NotNull Connection connection, @NotNull Map<String, Object> args)
        throws SQLException, AIToolArgumentException {
        DatabaseMetaData meta = connection.getMetaData();
        String text = AgentArgs.require(args, PARAM_CONTAINS);
        String pattern = "%" + AgentNames.pattern(meta, text) + "%";
        List<String> types = AgentArgs.getList(args, "types");
        boolean wantTables = types.isEmpty() || types.stream().anyMatch(t -> t.equalsIgnoreCase("table") || t.equalsIgnoreCase("view"));
        boolean wantRoutines = types.isEmpty() || types.stream().anyMatch(t -> t.equalsIgnoreCase("routine") ||
            t.equalsIgnoreCase("procedure") || t.equalsIgnoreCase("function"));
        boolean wantColumns = types.stream().anyMatch(t -> t.equalsIgnoreCase("column"));
        AgentLimits limits = AgentLimits.of(args, 200);
        JsonArray list = new JsonArray();
        List<String> notReported = new ArrayList<>();
        String catalog = connection.getCatalog();
        if (wantTables) {
            try (ResultSet rs = meta.getTables(catalog, null, pattern, new String[] {"TABLE", "VIEW"})) {
                while (rs.next() && list.size() < limits.maxRows()) {
                    list.add(found(rs.getString("TABLE_SCHEM"), rs.getString("TABLE_CAT"), rs.getString("TABLE_NAME"), rs.getString("TABLE_TYPE")));
                }
            }
        }
        if (wantRoutines) {
            try (ResultSet rs = openIfSupported(() -> meta.getProcedures(catalog, null, pattern))) {
                if (rs == null) {
                    notReported.add("procedures");
                }
                while (rs != null && rs.next() && list.size() < limits.maxRows()) {
                    String name = rs.getString("PROCEDURE_NAME");
                    int semicolon = name.indexOf(';');
                    list.add(found(rs.getString("PROCEDURE_SCHEM"), rs.getString("PROCEDURE_CAT"),
                        semicolon > 0 ? name.substring(0, semicolon) : name, "ROUTINE"));
                }
            }
        }
        if (wantColumns) {
            try (ResultSet rs = meta.getColumns(catalog, null, "%", pattern)) {
                while (rs.next() && list.size() < limits.maxRows()) {
                    JsonObject column = found(rs.getString("TABLE_SCHEM"), rs.getString("TABLE_CAT"), rs.getString("TABLE_NAME"), "COLUMN");
                    column.addProperty("column", rs.getString("COLUMN_NAME"));
                    list.add(column);
                }
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("database", catalog);
        json.add("objects", list);
        json.addProperty("count", list.size());
        json.addProperty("hasMore", list.size() >= limits.maxRows());
        addNotReported(json, notReported);
        return json;
    }

    @NotNull
    private static JsonObject found(@Nullable String schema, @Nullable String catalog, @NotNull String name, @NotNull String type) {
        JsonObject json = new JsonObject();
        json.addProperty("name", join(schema, catalog, name));
        json.addProperty("type", type);
        return json;
    }

    @Nullable
    private static String safeString(@NotNull ResultSet rs, @NotNull String column) {
        try {
            return rs.getString(column);
        } catch (SQLException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ DDL from the model

    @NotNull
    private static JsonElement objectDdl(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull Map<String, Object> args
    ) throws DBException {
        String objectName = AgentArgs.require(args, "object");
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        DbFamily family = DbFamily.of(container);
        AgentNames.QName name = AgentSql.run(context.getMonitor(), container, AgentArgs.getString(args, "database"),
            AgentSql.Mode.METADATA, (connection, runner) -> {
                AgentNames.QName q = AgentNames.resolve(connection, family, objectName);
                // DBeaver's model names databases as catalogs; fill the current one so that the path is complete
                return q.catalog() == null && family != DbFamily.ORACLE && family != DbFamily.POSTGRESQL
                    ? new AgentNames.QName(connection.getCatalog(), q.schema(), q.name())
                    : q;
            });
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        DBCExecutionContext executionContext = DBUtils.getDefaultContext(dataSource.getDefaultInstance(), true);
        if (root == null || executionContext == null) {
            throw new DBException("The connection has no object model");
        }
        // The model's and the navigator's caches may predate the object, its schema or its database (created by the agent or
        // another client): the nearest of them the model has is read again once, as Object Explorer's Refresh does
        DBSObject object = AgentModelLookup.find(context.getMonitor(), dataSource, name.catalog(), name.schema(),
            () -> findObject(context.getMonitor(), executionContext, root, name));
        if (object == null) {
            throw new AIToolArgumentException("Object '" + name.display() + "' not found");
        }
        String ddl;
        if (object instanceof DBPScriptObject script) {
            // Everything the app shows a DDL tab for, tables included, gets that tab's text: what the user sees and runs
            ddl = generateDdlTabText(context.getMonitor(), script, name);
        } else {
            Map<String, Object> options = new LinkedHashMap<>();
            options.put(DBPScriptObject.OPTION_INCLUDE_NESTED_OBJECTS, true);
            options.put(DBPScriptObject.OPTION_INCLUDE_COMMENTS, true);
            ddl = DBStructUtils.generateObjectDDL(context.getMonitor(), object, options, false);
        }
        JsonObject json = new JsonObject();
        json.addProperty("object", DBUtils.getObjectFullName(object, com.seizia.chromite.model.DBPEvaluationContext.DDL));
        json.addProperty("type", object.getClass().getSimpleName());
        json.addProperty("ddl", isUserSql(object) ? ddl : AISecretMask.maskDefinition(ddl));
        return json;
    }

    /**
     * Whether the object's definition is SQL the user wrote (a body). It goes out as it is: masking it would give the agent a
     * body that no longer works when it runs it again.
     */
    private static boolean isUserSql(@NotNull DBSObject object) {
        return object instanceof DBSView || object instanceof DBSProcedure || object instanceof DBSTrigger || object instanceof DBSPackage;
    }

    /**
     * The object of a name: the container's child as SQL name resolution finds it ({@link DBSObjectContainer#getChild}: tables
     * and views, and what else the driver's container returns by name), else an object of the container's folders as Object
     * Explorer lists them (sequences, synonyms, routines, triggers, types, packages), else a trigger of one of the container's
     * tables (drivers that list triggers under their table). The container's {@code getChild} stays as it is: SQL name
     * resolution and completion use it and expect tables there.
     */
    @Nullable
    private static DBSObject findObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer root,
        @NotNull AgentNames.QName name
    ) throws DBException {
        DBSObject object = DBUtils.getObjectByPath(monitor, executionContext, root, name.catalog(), name.schema(), name.name());
        if (object != null) {
            return object;
        }
        DBSObject container = DBUtils.getObjectByPath(monitor, executionContext, root, name.catalog(), name.schema(), null);
        if (!(container instanceof DBSObjectContainer objectContainer) || container == root) {
            return null;
        }
        List<DBSObject> candidates = new ArrayList<>();
        DBNDatabaseNode node = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(monitor, container, true);
        if (node != null) {
            collectFolderObjects(monitor, node, candidates);
        }
        object = pickObject(name, candidates);
        if (object != null) {
            return object;
        }
        candidates.clear();
        for (DBSObject child : CommonUtils.safeCollection(objectContainer.getChildren(monitor))) {
            if (child instanceof DBSTable table) {
                candidates.addAll(CommonUtils.safeCollection(table.getTriggers(monitor)));
            }
        }
        return pickObject(name, candidates);
    }

    /**
     * Adds the objects of the node's folders, and of the folders in them, without going into the objects (a table's columns).
     */
    private static void collectFolderObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBNDatabaseNode node,
        @NotNull List<DBSObject> objects
    ) throws DBException {
        DBNDatabaseNode[] children = node.getChildren(monitor);
        if (children == null) {
            return;
        }
        for (DBNDatabaseNode child : children) {
            if (monitor.isCanceled()) {
                return;
            }
            if (child instanceof DBNDatabaseFolder) {
                collectFolderObjects(monitor, child, objects);
            } else if (child.getObject() != null) {
                objects.add(child.getObject());
            }
        }
    }

    /**
     * The candidate of the name: its name or, for an overloaded routine, its name with the argument types
     * ({@link DBPOverloadedObject#getOverloadedName}, as the driver writes it: PostgreSQL {@code f(int4)}), in the stored case
     * first, then in any case. Several objects of one name (overloads, a procedure and a function of one name) are an argument
     * error that lists them by those names.
     */
    @Nullable
    private static DBSObject pickObject(@NotNull AgentNames.QName name, @NotNull List<DBSObject> candidates) throws AIToolArgumentException {
        Set<DBSObject> matches = new LinkedHashSet<>();
        for (DBSObject candidate : candidates) {
            if (name.name().equals(candidate.getName())
                || candidate instanceof DBPOverloadedObject overloaded && name.name().equals(overloaded.getOverloadedName())) {
                matches.add(candidate);
            }
        }
        if (matches.isEmpty()) {
            for (DBSObject candidate : candidates) {
                if (name.name().equalsIgnoreCase(candidate.getName())
                    || candidate instanceof DBPOverloadedObject overloaded && name.name().equalsIgnoreCase(overloaded.getOverloadedName())) {
                    matches.add(candidate);
                }
            }
        }
        if (matches.size() > 1) {
            List<String> names = new ArrayList<>();
            for (DBSObject match : matches) {
                names.add((match instanceof DBPOverloadedObject overloaded ? overloaded.getOverloadedName() : match.getName())
                    + " (" + match.getClass().getSimpleName() + ")");
            }
            throw new AIToolArgumentException("Object '" + name.display() + "' names " + matches.size() + " objects: "
                + String.join(", ", names) + "; give one of these names");
        }
        return matches.isEmpty() ? null : matches.iterator().next();
    }

    /**
     * The text of the object's DDL tab (View DDL, Script as CREATE): the same generator with its default options. For a
     * table that is the table's own definition text after a comment line naming it (MySQL/MariaDB {@code SHOW CREATE TABLE},
     * PostgreSQL with its triggers, rules and policies); without the nested objects only the full DDL writes (SQL Server
     * extended properties other than descriptions). Without the DDL tab's SQL Server {@code USE} batch, which only makes the
     * pasted text run in the object's database.
     */
    @NotNull
    private static String generateDdlTabText(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPScriptObject object,
        @NotNull AgentNames.QName name
    ) throws DBException {
        SQLGeneratorDDL generator = new SQLGeneratorDDL();
        generator.initGenerator(List.of(object));
        try {
            generator.run(monitor);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException();
            throw cause instanceof DBException dbException ? dbException : new DBException("Can't generate the DDL of '" + name.display() + "'", cause);
        } catch (InterruptedException e) {
            throw new DBInterruptedException("DDL generation canceled");
        }
        // The generator stops at a canceled monitor and returns what it has
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("DDL generation canceled");
        }
        String result = generator.getResult();
        if (result == null) {
            throw new DBException("No DDL was generated for '" + name.display() + "'");
        }
        return result;
    }
}
