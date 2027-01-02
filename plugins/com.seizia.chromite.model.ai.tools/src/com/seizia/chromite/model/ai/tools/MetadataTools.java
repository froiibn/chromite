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
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPOverloadedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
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
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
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
 * (탐색기 캐시는 새로 고침 전까지 모른다), JDBC 메타데이터는 모든 드라이버에 있다. 이름과 스키마의 {@code _}, {@code %}는 이스케이프하고
 * 결과를 정확한 이름으로 다시 거른다. {@code contains}는 네 도구가 모두 {@link NameFilter}로 판정한다.
 * DDL은 DDL 탭이 있는 객체({@link DBPScriptObject}, 표 포함)면 DDL 탭과 같은 생성기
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
 * - 2026-12-27 {@code contains}를 네 도구가 같게 판정함({@link NameFilter}): PostgreSQL, Oracle 등에서 대소문자를 가렸고 listSchemas는
 *   {@code _}, {@code %}를 와일드카드로 썼다. {@code schema} 인수도 글자 그대로 씀. searchObjects가 PostgreSQL의 함수도 찾고({@link #readRoutines}),
 *   맞는 것이 더 있을 때만 hasMore다. listRoutines는 {@code getFunctions}의 오류를 삼키지 않음 (작업 777, docs/chromite/ai-agent.md "이름 거르기")
 * - 2026-12-27 listRoutines가 PostgreSQL과 SQL Server의 프로시저를 FUNCTION으로 적던 것을 고침({@link #readRoutines}). 이름이 같은 함수와
 *   프로시저를 각각 적음 (작업 780, docs/chromite/ai-agent.md "루틴의 종류")
 * - 2026-12-29 지금 DB를 {@link AgentNames#currentDatabase}로 물음. MySQL 드라이버가 기억하던 DB의 목록과 정의를 답했다. 세션에 DB가 없으면 거절함
 *   (작업 1216, docs/chromite/ai-agent.md "호출의 DB와 드라이버")
 * - 2026-12-29 SQLite 기본 키의 열을 드라이버가 아니라 DB에서 읽음({@link AgentValues#readSQLiteKey}). {@code describeTable}이 정렬 규칙을 붙인 이름과 주석에 적힌 열을 키라고 했다
 *   (작업 1081, docs/chromite/ai-agent.md "SQLite의 기본 키")
 * - 2027-01-02 {@code describeTable}이 PostgreSQL의 음수인 소수 자리를 바로 말함 (작업 1422, docs/chromite/postgresql-negative-scale.md)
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
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        family = DbFamily.of(container);
        String database = AgentArgs.getString(args, "database");
        return AgentSql.run(context.getMonitor(), container, database, AgentSql.Mode.METADATA, (connection, runner) -> switch (toolId) {
            case "listDatabases" -> listDatabases(dataSource, connection, family);
            case "listSchemas" -> listSchemas(dataSource, connection, family, args);
            case "listTables" -> listTables(dataSource, connection, family, args);
            case "describeTable" -> describeTable(dataSource, connection, family, AgentArgs.require(args, "table"));
            case "listRoutines" -> listRoutines(dataSource, connection, family, args);
            case "searchObjects" -> searchObjects(dataSource, connection, family, args);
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
     * Some drivers say that with a plain {@code SQLException} and an error code of their own (GBase 8s: -79700, Oracle: 17023).
     * The data source knows those codes ({@link JDBCUtils#isFeatureNotSupportedError}).
     */
    @Nullable
    private static ResultSet openIfSupported(@Nullable DBPDataSource dataSource, @NotNull MetadataCall call) throws SQLException {
        try {
            return call.open();
        } catch (UnsupportedOperationException | AbstractMethodError e) {
            log.debug("The driver does not implement a metadata call: " + e);
            return null;
        } catch (SQLException e) {
            if (!JDBCUtils.isFeatureNotSupportedError(dataSource, e)) {
                throw e;
            }
            log.debug("The driver does not implement a metadata call: " + e);
            return null;
        }
    }

    /**
     * The objects a tool found, each once, up to its limit.
     */
    private static final class Results {
        private final Set<JsonObject> objects = new LinkedHashSet<>();
        private final int limit;
        // There is an object more than the limit takes
        private boolean more;

        Results(int limit) {
            this.limit = limit;
        }

        void add(@NotNull JsonObject object) {
            if (objects.size() < limit) {
                objects.add(object);
            } else if (!objects.contains(object)) {
                more = true;
            }
        }

        @NotNull
        JsonArray toJson() {
            JsonArray list = new JsonArray();
            objects.forEach(list::add);
            return list;
        }
    }

    /**
     * Says what the driver did not tell, so that the model does not take a missing answer for "there are none".
     */
    private static void addNotReported(@NotNull JsonObject json, @NotNull List<String> notReported) {
        if (!notReported.isEmpty()) {
            addNote(json, "The database driver does not report: " + String.join(", ", notReported));
        }
    }

    private static void addNote(@NotNull JsonObject json, @NotNull String note) {
        json.addProperty("note", json.has("note") ? json.get("note").getAsString() + ". " + note : note);
    }

    @NotNull
    private static JsonObject listDatabases(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family
    ) throws SQLException {
        JsonArray list = new JsonArray();
        List<String> notReported = new ArrayList<>();
        try (ResultSet rs = openIfSupported(dataSource, connection.getMetaData()::getCatalogs)) {
            if (rs == null) {
                notReported.add("databases");
            }
            while (rs != null && rs.next()) {
                list.add(rs.getString(1));
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("current", AgentNames.currentDatabase(connection, family));
        json.add("databases", list);
        addNotReported(json, notReported);
        return json;
    }

    @NotNull
    private static JsonObject listSchemas(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Map<String, Object> args
    ) throws SQLException {
        JsonArray list = new JsonArray();
        List<String> notReported = new ArrayList<>();
        DatabaseMetaData meta = connection.getMetaData();
        String catalog = AgentNames.currentDatabase(connection, family);
        NameFilter names = NameFilter.ofAll(AgentArgs.getString(args, PARAM_CONTAINS));
        boolean filtered;
        // "%" and not null for all: with a catalog and null, the SQL Server driver leaves out the built-in schemas (dbo)
        try (ResultSet rs = openIfSupported(dataSource, () -> meta.getSchemas(catalog, "%"))) {
            filtered = rs != null;
            while (rs != null && rs.next()) {
                String schema = rs.getString("TABLE_SCHEM");
                if (names.matches(schema)) {
                    list.add(schema);
                }
            }
        }
        if (!filtered) {
            // The call with a filter came with JDBC 4. Without it the driver may still have schemas (jTDS) or tell with the
            // older call that there are none (SQLite: no rows), so the older one answers and is filtered here
            try (ResultSet rs = openIfSupported(dataSource, meta::getSchemas)) {
                if (rs == null) {
                    notReported.add("schemas");
                }
                while (rs != null && rs.next()) {
                    String schema = rs.getString("TABLE_SCHEM");
                    String schemaCatalog = safeString(rs, "TABLE_CATALOG");
                    if (schema != null && (CommonUtils.isEmpty(catalog) || CommonUtils.isEmpty(schemaCatalog) || catalog.equals(schemaCatalog))
                        && names.matches(schema)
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
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Map<String, Object> args
    ) throws SQLException, AIToolArgumentException {
        DatabaseMetaData meta = connection.getMetaData();
        boolean catalogNames = AgentNames.isMySQL(family);
        String schema = AgentArgs.getString(args, "schema");
        String catalog = catalogNames && schema != null ? schema : AgentNames.requireDatabase(connection, family);
        String schemaName = catalogNames ? null : schema == null ? AgentNames.currentSchema(connection) :
            AgentNames.normalize(meta, schema);
        NameFilter names = NameFilter.of(dataSource, connection, family, NameFilter.Kind.TABLE, AgentArgs.getString(args, PARAM_CONTAINS));
        List<String> types = AgentArgs.getList(args, "types");
        String[] typeArray = types.isEmpty() ? new String[] {"TABLE", "VIEW"} :
            types.stream().map(t -> t.toUpperCase(Locale.ROOT)).toArray(String[]::new);
        Results tables = new Results(AgentLimits.of(args, 1000).maxRows());
        for (String pattern : names.patterns()) {
            if (tables.more) {
                break;
            }
            try (ResultSet rs = meta.getTables(catalog, AgentNames.pattern(meta, schemaName), pattern, typeArray)) {
                while (!tables.more && rs.next()) {
                    String name = rs.getString("TABLE_NAME");
                    if (!names.matches(name)) {
                        continue;
                    }
                    JsonObject table = new JsonObject();
                    table.addProperty("schema", catalogNames ? rs.getString("TABLE_CAT") : rs.getString("TABLE_SCHEM"));
                    table.addProperty("name", name);
                    table.addProperty("type", rs.getString("TABLE_TYPE"));
                    String remarks = rs.getString("REMARKS");
                    if (remarks != null && !remarks.isBlank()) {
                        table.addProperty("comment", AISecretMask.maskComment(remarks));
                    }
                    tables.add(table);
                }
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("database", catalog);
        json.addProperty("schema", catalogNames ? catalog : schemaName);
        json.add("tables", tables.toJson());
        json.addProperty("count", tables.objects.size());
        json.addProperty("hasMore", tables.more);
        return json;
    }

    @NotNull
    private static JsonObject describeTable(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull String table
    ) throws SQLException, AIToolArgumentException {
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
                    column.addProperty("scale", AgentValues.getScale(rs.getString("TYPE_NAME"), digits));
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
        json.add("primaryKey", primaryKey(dataSource, meta, name, notReported));
        json.add("indexes", indexes(dataSource, meta, name, notReported));
        json.add("foreignKeys", foreignKeys(dataSource, () -> meta.getImportedKeys(name.catalog(), name.schema(), name.name()),
            "foreignKeys", notReported));
        json.add("referencedBy", foreignKeys(dataSource, () -> meta.getExportedKeys(name.catalog(), name.schema(), name.name()),
            "referencedBy", notReported));
        addNotReported(json, notReported);
        return json;
    }

    @NotNull
    private static JsonElement primaryKey(
        @NotNull DBPDataSource dataSource,
        @NotNull DatabaseMetaData meta,
        @NotNull AgentNames.QName name,
        @NotNull List<String> notReported
    ) throws SQLException {
        Map<Integer, String> columns = new java.util.TreeMap<>();
        String keyName = null;
        try (ResultSet rs = openIfSupported(dataSource, () -> meta.getPrimaryKeys(name.catalog(), name.schema(), name.name()))) {
            if (rs == null) {
                notReported.add("primaryKey");
            }
            while (rs != null && rs.next()) {
                columns.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
                keyName = rs.getString("PK_NAME");
            }
        }
        if (dataSource instanceof SQLiteDataSource) {
            columns.clear();
            for (String column : AgentValues.readSQLiteKey(meta.getConnection(), name)) {
                columns.put(columns.size(), column);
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
        @NotNull DBPDataSource dataSource,
        @NotNull DatabaseMetaData meta,
        @NotNull AgentNames.QName name,
        @NotNull List<String> notReported
    ) throws SQLException {
        Map<String, JsonObject> indexes = new LinkedHashMap<>();
        Map<String, Map<Integer, String>> columns = new LinkedHashMap<>();
        try (ResultSet rs = openIfSupported(dataSource, () -> meta.getIndexInfo(name.catalog(), name.schema(), name.name(), false, true))) {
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
    private static JsonArray foreignKeys(
        @NotNull DBPDataSource dataSource,
        @NotNull MetadataCall call,
        @NotNull String member,
        @NotNull List<String> notReported
    ) throws SQLException {
        try (ResultSet rs = openIfSupported(dataSource, call)) {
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
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Map<String, Object> args
    ) throws SQLException, AIToolArgumentException {
        DatabaseMetaData meta = connection.getMetaData();
        boolean catalogNames = AgentNames.isMySQL(family);
        String schema = AgentArgs.getString(args, "schema");
        String catalog = catalogNames && schema != null ? schema : AgentNames.requireDatabase(connection, family);
        String schemaName = catalogNames ? null : schema == null ? AgentNames.currentSchema(connection) : AgentNames.normalize(meta, schema);
        NameFilter names = NameFilter.of(dataSource, connection, family, NameFilter.Kind.ROUTINE, AgentArgs.getString(args, PARAM_CONTAINS));
        List<String> notReported = new ArrayList<>();
        JsonArray list = new JsonArray();
        for (Routine routine : readRoutines(dataSource, meta, family, catalog, schemaName, names, notReported)) {
            JsonObject json = new JsonObject();
            json.addProperty("schema", catalogNames ? routine.catalog() : routine.schema());
            json.addProperty("name", routine.name());
            json.addProperty("type", routine.function() ? "FUNCTION" : "PROCEDURE");
            if (routine.comment() != null && !routine.comment().isBlank()) {
                json.addProperty("comment", AISecretMask.maskComment(routine.comment()));
            }
            list.add(json);
        }
        JsonObject json = new JsonObject();
        json.add("routines", list);
        json.addProperty("count", list.size());
        json.addProperty("hint", "getRoutineSource gives the source with line numbers and the parameters");
        addNotReported(json, notReported);
        return json;
    }

    private record Routine(
        @Nullable String catalog,
        @Nullable String schema,
        @NotNull String name,
        boolean function,
        @Nullable String comment
    ) {
    }

    /**
     * The procedures and functions of a schema (null: all) whose name matches, an overloaded one once. Drivers list functions
     * among the procedures, in a list of their own (PostgreSQL) or in both.
     */
    @NotNull
    private static Collection<Routine> readRoutines(
        @NotNull DBPDataSource dataSource,
        @NotNull DatabaseMetaData meta,
        @NotNull DbFamily family,
        @Nullable String catalog,
        @Nullable String schema,
        @NotNull NameFilter names,
        @NotNull List<String> notReported
    ) throws SQLException {
        String schemaPattern = AgentNames.pattern(meta, schema);
        Map<String, Routine> procedures = new LinkedHashMap<>();
        Map<String, Routine> functions = new LinkedHashMap<>();
        // Two drivers call every routine of their list of procedures a function (PROCEDURE_TYPE 2). PostgreSQL's lists only
        // procedures there, on a server that has them; for SQL Server's the catalog tells
        boolean postgreProcedures = family == DbFamily.POSTGRESQL && meta.getDatabaseMajorVersion() >= 11;
        Set<String> sqlServerFunctions = null;
        for (String pattern : names.patterns()) {
            try (ResultSet rs = openIfSupported(dataSource, () -> meta.getProcedures(catalog, schemaPattern, pattern))) {
                if (rs == null) {
                    notReported.add("procedures");
                }
                while (rs != null && rs.next()) {
                    String name = routineName(rs.getString("PROCEDURE_NAME"));
                    if (names.matches(name)) {
                        String routineCatalog = rs.getString("PROCEDURE_CAT");
                        String routineSchema = rs.getString("PROCEDURE_SCHEM");
                        String comment = rs.getString("REMARKS");
                        String id = join(routineSchema, routineCatalog, name);
                        boolean function = !postgreProcedures && rs.getShort("PROCEDURE_TYPE") == DatabaseMetaData.procedureReturnsResult;
                        if (function && family == DbFamily.SQLSERVER) {
                            if (sqlServerFunctions == null) {
                                sqlServerFunctions = readSqlServerFunctions(meta.getConnection());
                            }
                            function = sqlServerFunctions.contains(id);
                        }
                        (function ? functions : procedures).putIfAbsent(id,
                            new Routine(routineCatalog, routineSchema, name, function, comment));
                    }
                }
            }
        }
        // SQL Server's driver gives the list above once more
        for (String pattern : family == DbFamily.SQLSERVER ? Set.<String>of() : names.patterns()) {
            try (ResultSet rs = openIfSupported(dataSource, () -> meta.getFunctions(catalog, schemaPattern, pattern))) {
                if (rs == null) {
                    notReported.add("functions");
                }
                while (rs != null && rs.next()) {
                    String name = routineName(rs.getString("FUNCTION_NAME"));
                    if (names.matches(name)) {
                        String routineCatalog = rs.getString("FUNCTION_CAT");
                        String routineSchema = rs.getString("FUNCTION_SCHEM");
                        String id = join(routineSchema, routineCatalog, name);
                        // A driver Chromite does not know may list a function among the procedures without saying so
                        Routine listed = family == DbFamily.OTHER ? procedures.remove(id) : null;
                        functions.putIfAbsent(id,
                            new Routine(routineCatalog, routineSchema, name, true, listed == null ? null : listed.comment()));
                    }
                }
            }
        }
        List<Routine> routines = new ArrayList<>(procedures.values());
        routines.addAll(functions.values());
        return routines;
    }

    /**
     * The functions of SQL Server's current database, as schema.name. The number the driver appends does not tell them: it is 0
     * for a CLR procedure too.
     */
    @NotNull
    private static Set<String> readSqlServerFunctions(@NotNull Connection connection) throws SQLException {
        Set<String> names = new HashSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT SCHEMA_NAME(schema_id), name FROM sys.all_objects " +
                 "WHERE type IN ('FN', 'IF', 'TF', 'FS', 'FT', 'AF')")) {
            while (rs.next()) {
                names.add(rs.getString(1) + "." + rs.getString(2));
            }
        }
        return names;
    }

    /**
     * SQL Server appends the number of the procedure (";1").
     */
    @NotNull
    private static String routineName(@NotNull String name) {
        int semicolon = name.indexOf(';');
        return semicolon > 0 ? name.substring(0, semicolon) : name;
    }

    @NotNull
    private static JsonObject searchObjects(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Map<String, Object> args
    ) throws SQLException, AIToolArgumentException {
        DatabaseMetaData meta = connection.getMetaData();
        String text = AgentArgs.require(args, PARAM_CONTAINS);
        List<String> types = AgentArgs.getList(args, "types");
        boolean wantTables = types.isEmpty() || types.stream().anyMatch(t -> t.equalsIgnoreCase("table") || t.equalsIgnoreCase("view"));
        boolean wantRoutines = types.isEmpty() || types.stream().anyMatch(t -> t.equalsIgnoreCase("routine") ||
            t.equalsIgnoreCase("procedure") || t.equalsIgnoreCase("function"));
        boolean wantColumns = types.stream().anyMatch(t -> t.equalsIgnoreCase("column"));
        Results results = new Results(AgentLimits.of(args, 200).maxRows());
        List<String> notReported = new ArrayList<>();
        boolean allSpellings = true;
        String catalog = AgentNames.requireDatabase(connection, family);
        if (wantTables) {
            NameFilter names = NameFilter.of(dataSource, connection, family, NameFilter.Kind.TABLE, text);
            for (String pattern : names.patterns()) {
                if (results.more) {
                    break;
                }
                try (ResultSet rs = meta.getTables(catalog, null, pattern, new String[] {"TABLE", "VIEW"})) {
                    while (!results.more && rs.next()) {
                        String name = rs.getString("TABLE_NAME");
                        if (names.matches(name)) {
                            results.add(found(rs.getString("TABLE_SCHEM"), rs.getString("TABLE_CAT"), name, rs.getString("TABLE_TYPE")));
                        }
                    }
                }
            }
        }
        if (wantRoutines && !results.more) {
            NameFilter names = NameFilter.of(dataSource, connection, family, NameFilter.Kind.ROUTINE, text);
            for (Routine routine : readRoutines(dataSource, meta, family, catalog, null, names, notReported)) {
                // The PostgreSQL driver marks system tables, which are not found above, but not the 3000 built-in functions
                if (family != DbFamily.POSTGRESQL || !PostgreConstants.CATALOG_SCHEMA_NAME.equals(routine.schema())
                    && !PostgreConstants.INFO_SCHEMA_NAME.equals(routine.schema())
                ) {
                    results.add(found(routine.schema(), routine.catalog(), routine.name(), "ROUTINE"));
                }
            }
        }
        if (wantColumns && !results.more) {
            NameFilter names = NameFilter.of(dataSource, connection, family, NameFilter.Kind.COLUMN, text);
            allSpellings = names.isComplete();
            for (String pattern : names.patterns()) {
                if (results.more) {
                    break;
                }
                try (ResultSet rs = meta.getColumns(catalog, null, "%", pattern)) {
                    while (!results.more && rs.next()) {
                        String name = rs.getString("COLUMN_NAME");
                        if (names.matches(name)) {
                            JsonObject column = found(rs.getString("TABLE_SCHEM"), rs.getString("TABLE_CAT"), rs.getString("TABLE_NAME"), "COLUMN");
                            column.addProperty("column", name);
                            results.add(column);
                        }
                    }
                }
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("database", catalog);
        json.add("objects", results.toJson());
        json.addProperty("count", results.objects.size());
        json.addProperty("hasMore", results.more);
        addNotReported(json, notReported);
        if (!allSpellings) {
            addNote(json, "Columns were searched for the text as given, in upper and in lower case. " +
                "A name that mixes the case in another way may be missing: search for that spelling too");
        }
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
                    ? new AgentNames.QName(AgentNames.currentDatabase(connection, family), q.schema(), q.name())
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
