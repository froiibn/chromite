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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Undo scripts of PostgreSQL 12 and later.
 *
 * 설계:
 * <ul>
 *     <li>모든 값은 형식의 글 표현({@code 열::text})으로 읽고, 다시 그 형식으로 바꾼 것이 원래 값과 바이트까지 같은지 서버가 확인한다
 *     ({@code record_image_eq}). 배열, 열거형, 범위, 도메인도 같은 길이다.</li>
 *     <li>글 표현을 읽는 뜻이 세션 설정에 따라 달라지지 않도록 {@code DateStyle}이 ISO이고 {@code IntervalStyle}이 postgres일 때만 만든다. ISO 날짜와
 *     부호를 모두 쓴 간격은 다른 설정의 세션에서도 같게 읽힌다.</li>
 *     <li>역슬래시가 있는 글은 {@code E'…'}로 쓴다. {@code standard_conforming_strings}를 타지 않는다.</li>
 *     <li>같은 방언을 쓰는 다른 제품(Greenplum, Redshift, YugabyteDB, EDB 등)은 카탈로그와 형식을 확인하지 못해 {@code version()}으로 거른다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-26 파티션에 있는 트리거와 파티션을 거치는 자기 참조를 봄. 자기 참조의 ON UPDATE 동작을 읽음
 * - 2026-12-27 열과 다른 데이터 정렬로 비교하는 인덱스를 키로 쓰지 않음. 비결정적 데이터 정렬의 열에서 스크립트가 다른 행도 고쳤다 (작업 767)
 * - 2026-12-27 테이블을 가리키는 외래 키를 읽음 (작업 768)
 */
final class SQLUndoTablePostgreSQL extends SQLUndoTable {

    private static final Pattern VERSION = Pattern.compile("PostgreSQL \\d+(\\.\\d+)*( \\([^)]*\\))? on .*", Pattern.DOTALL);
    private static final Pattern OTHER_PRODUCT = Pattern.compile(
        "enterprisedb|greenplum|cloudberry|redshift|cockroach|yugabyte|-YB-|opengauss|gaussdb|kingbase|materialize|risingwave",
        Pattern.CASE_INSENSITIVE);
    private static final int MIN_VERSION = 120000;

    private static final Set<String> TYPES = Set.of(
        "bool", "int2", "int4", "int8", "numeric", "float4", "float8", "oid",
        "text", "varchar", "bpchar", "name", "bytea", "uuid", "json", "jsonb", "xml",
        "date", "time", "timetz", "timestamp", "timestamptz", "interval",
        "bit", "varbit", "inet", "cidr", "macaddr", "macaddr8", "pg_lsn", "tsvector", "tsquery",
        "point", "line", "lseg", "box", "path", "polygon", "circle");
    private static final Set<String> NUMBER_TYPES = Set.of("int2", "int4", "int8", "numeric");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");

    /**
     * A row of pg_type.
     */
    private record Type(@NotNull String name, @NotNull String kind, boolean system, @NotNull String category, @NotNull String base,
                        @NotNull String element, @Nullable String subtype) {
    }

    private final Set<String> alwaysIdentity = new HashSet<>();
    // A Unicode escape stands for every character
    private boolean unicode;

    @Override
    void load(@NotNull Reader reader, @NotNull SQLAffectedRowsQuery.Target target) throws DBException {
        checkNames(target.parts(), 3);
        String[] server = readRow(reader, "SELECT version(), current_setting('server_version_num'), current_database()::text,"
            + " to_regclass(" + SQLUndoText.quote(target.name()) + ")::oid::text, current_setting('DateStyle'),"
            + " current_setting('IntervalStyle'), current_setting('server_encoding')");
        if (server[0] == null || !VERSION.matcher(server[0]).matches() || OTHER_PRODUCT.matcher(server[0]).find()
            || toInt(server[1]) < MIN_VERSION) {
            throw refuseDatabase();
        }
        if (server[3] == null) {
            throw refuseTable();
        }
        if (!server[4].startsWith("ISO")) {
            throw refuseSession("DateStyle");
        }
        if (!server[5].equals("postgres")) {
            throw refuseSession("IntervalStyle");
        }
        unicode = "UTF8".equals(server[6]);
        database = server[2];
        String id = server[3];
        String[] table = readRow(reader, "SELECT n.nspname::text, c.relname::text, c.relkind::text, c.relpersistence::text,"
            + " c.relhasrules::text, (c.relrowsecurity AND row_security_active(c.oid))::text,"
            + " CASE WHEN c.relkind = 'r' THEN (SELECT count(*) FROM pg_catalog.pg_inherits i WHERE i.inhparent = c.oid) ELSE 0 END::text,"
            + " CASE WHEN c.relkind = 'p' THEN (SELECT count(*) FROM pg_catalog.pg_partition_tree(c.oid) p"
            + " JOIN pg_catalog.pg_class f ON f.oid = p.relid WHERE f.relkind = 'f') ELSE 0 END::text,"
            // A trigger of the parent is internal on its partitions in some versions; the server's own ones belong to a constraint
            + " (SELECT count(*) FROM pg_catalog.pg_trigger t WHERE (t.tgrelid = c.oid"
            + " OR t.tgrelid IN (SELECT p.relid FROM pg_catalog.pg_partition_tree(c.oid) p))"
            + " AND (NOT t.tgisinternal OR t.tgconstraint = 0) AND t.tgenabled <> 'D')::text, c.relispartition::text,"
            + " pg_catalog.pg_partition_root(c.oid)::oid::text"
            + " FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace WHERE c.oid = " + id);
        if (!table[2].equals("r") && !table[2].equals("p") || !table[3].equals("p") && !table[3].equals("u") || isTrue(table[4])
            || !"0".equals(table[6]) || !"0".equals(table[7]) || table[0].equals("pg_catalog")) {
            throw refuseTable();
        }
        if (isTrue(table[5])) {
            throw new SQLUndoRefusedException(ModelSQLMessages.model_sql_undo_refused_row_security);
        }
        triggers = !"0".equals(table[8]);
        partition = isTrue(table[9]);
        partitionRoot = table[10];
        name = table[1];
        checkWrittenName(table[0]);
        checkWrittenName(name);
        parts = List.of(table[0], name);
        fullName = getFullName(parts);

        Map<String, Type> types = readTypes(reader, id);
        for (String[] row : reader.read("SELECT a.attname::text, a.atttypid::text, pg_catalog.format_type(a.atttypid, a.atttypmod),"
            + " a.attgenerated::text, a.attidentity::text FROM pg_catalog.pg_attribute a"
            + " WHERE a.attrelid = " + id + " AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum")) {
            checkWrittenName(row[0]);
            String quoted = quoteName(row[0]);
            if ("a".equals(row[4])) {
                alwaysIdentity.add(row[0]);
            }
            columns.add(new Column(row[0], quoted, row[3] == null || row[3].isEmpty(), false,
                isExact(types, row[1]) ? getCodec(quoted, row[2], getBaseType(types, row[1])) : null));
        }
        KeyNames names = new KeyNames();
        for (String[] row : reader.read("SELECT i.indexrelid::text, a.attname::text, (i.indisvalid AND i.indimmediate AND i.indpred IS NULL"
            + " AND i.indexprs IS NULL AND a.attnotnull"
            // Values that differ for an index of another collation can be equal in WHERE
            + " AND (i.indcollation[k.n] = a.attcollation OR NOT EXISTS (SELECT 1 FROM pg_catalog.pg_collation l"
            + " WHERE l.oid = a.attcollation AND NOT l.collisdeterministic)))::text"
            + " FROM pg_catalog.pg_index i CROSS JOIN LATERAL generate_series(0, i.indnkeyatts - 1) k(n)"
            + " JOIN pg_catalog.pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[k.n]"
            + " WHERE i.indrelid = " + id + " AND i.indisunique ORDER BY i.indisprimary DESC, i.indexrelid, k.n")) {
            addKeyColumn(row[0], row[1], isTrue(row[2]), names);
        }
        KeyNames references = new KeyNames();
        // A partition refers to its own rows also through a key of the table it belongs to
        String family = "(SELECT " + id + "::oid UNION SELECT t.relid::oid FROM pg_catalog.pg_partition_tree(pg_catalog.pg_partition_root("
            + id + "::oid::regclass)) t)";
        for (String[] row : reader.read("SELECT f.oid::text, a.attname::text, p.attname::text,"
            + " CASE f.confdeltype WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' ELSE '' END,"
            + " CASE f.confupdtype WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' ELSE '' END"
            + " FROM pg_catalog.pg_constraint f CROSS JOIN LATERAL unnest(f.conkey, f.confkey) WITH ORDINALITY k(child, parent, n)"
            + " JOIN pg_catalog.pg_attribute a ON a.attrelid = f.conrelid AND a.attnum = k.child"
            + " JOIN pg_catalog.pg_attribute p ON p.attrelid = f.confrelid AND p.attnum = k.parent"
            + " WHERE f.contype = 'f' AND f.conparentid = 0 AND f.conrelid IN " + family + " AND f.confrelid IN " + family
            + " ORDER BY f.oid, k.n")) {
            addSelfReferenceColumn(row[0], row[1], row[2], row[3], row[4], references);
        }
        if (target.update() && target.setColumns() != null) {
            for (SQLAffectedRowsQuery.Name set : target.setColumns()) {
                Column column = findColumn(set);
                if (column != null && alwaysIdentity.contains(column.name())) {
                    // UPDATE takes nothing but DEFAULT for it
                    throw refuseColumns(List.of(column));
                }
            }
        }
    }

    // The types of the columns and all types these are made of
    @NotNull
    private static Map<String, Type> readTypes(@NotNull Reader reader, @NotNull String tableId) throws DBException {
        Map<String, Type> types = new HashMap<>();
        for (String[] row : reader.read("WITH RECURSIVE r(id) AS ("
            + "SELECT a.atttypid FROM pg_catalog.pg_attribute a WHERE a.attrelid = " + tableId + " AND a.attnum > 0 AND NOT a.attisdropped"
            + " UNION SELECT x.id FROM r JOIN pg_catalog.pg_type t ON t.oid = r.id"
            + " LEFT JOIN pg_catalog.pg_range g ON g.rngtypid = t.oid"
            + " CROSS JOIN LATERAL (VALUES (t.typbasetype), (CASE WHEN t.typcategory = 'A' THEN t.typelem END), (g.rngsubtype)) x(id)"
            + " WHERE x.id <> 0)"
            + " SELECT t.oid::text, t.typname::text, t.typtype::text, (t.typnamespace = 'pg_catalog'::regnamespace)::text,"
            + " t.typcategory::text, t.typbasetype::text, t.typelem::text, g.rngsubtype::text"
            + " FROM r JOIN pg_catalog.pg_type t ON t.oid = r.id LEFT JOIN pg_catalog.pg_range g ON g.rngtypid = t.oid")) {
            types.put(row[0], new Type(row[1], row[2], isTrue(row[3]), row[4], row[5], row[6], row[7]));
        }
        return types;
    }

    private static boolean isExact(@NotNull Map<String, Type> types, @Nullable String id) {
        Type type = id == null ? null : types.get(id);
        if (type == null) {
            return false;
        }
        return switch (type.kind()) {
            case "e" -> true;
            case "d" -> isExact(types, type.base());
            case "r" -> isExact(types, type.subtype());
            case "b" -> type.category().equals("A") ? isExact(types, type.element()) : type.system() && TYPES.contains(type.name());
            default -> false;
        };
    }

    // The type under the domains; an array type for an array
    @NotNull
    private static Type getBaseType(@NotNull Map<String, Type> types, @NotNull String id) {
        Type type = types.get(id);
        return type.kind().equals("d") ? getBaseType(types, type.base()) : type;
    }

    @NotNull
    private Codec getCodec(@NotNull String column, @NotNull String typeName, @NotNull Type type) {
        String text = column + "::text";
        Codec codec = Codec.checked(text, "record_image_eq(ROW(" + column + "), ROW(" + text + "::" + typeName + "))",
            (values, key) -> writeText(values[0], type)).sized("octet_length(" + text + ")");
        return type.name().equals("float4") || type.name().equals("float8") || type.name().equals("json") || type.name().equals("xml")
            || type.category().equals("G") ? codec.notComparable() : codec;
    }

    @Nullable
    private String writeText(@NotNull String text, @NotNull Type type) {
        if (type.system()) {
            if (type.name().equals("bool")) {
                return isTrue(text) ? "true" : "false";
            }
            if (NUMBER_TYPES.contains(type.name()) && NUMBER.matcher(text).matches()) {
                return text;
            }
        }
        if (SQLUndoText.isPlain(text)) {
            return SQLUndoText.quote(text);
        }
        StringBuilder result = new StringBuilder("E'");
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            int next = i + Character.charCount(c);
            if (c == '\'') {
                result.append("''");
            } else if (c == '\\') {
                result.append("\\\\");
            } else if (c == '\n') {
                result.append("\\n");
            } else if (c == '\r') {
                result.append("\\r");
            } else if (c == '\t') {
                result.append("\\t");
            } else if (c == '$' && next < text.length() && text.charAt(next) == '{') {
                result.append("$\\173");
                next++;
            } else if (SQLUndoText.isVisible(c)) {
                result.appendCodePoint(c);
            } else if (c >= 0x80 && !unicode) {
                return null;
            } else {
                result.append(c < 0x10000 ? "\\u%04X".formatted(c) : "\\U%08X".formatted(c));
            }
            i = next;
        }
        return result.append('\'').toString();
    }

    @NotNull
    @Override
    String quote(@NotNull String name) {
        return quoteName(name);
    }

    /**
     * The server keeps a copy of a key for each partition on both sides: only the topmost ones pointing at the table or its
     * partitions are taken. What a key does is done by its triggers, which can be disabled, also for the whole session
     * ({@code session_replication_role}); with some of the partitions disabled it is not known for which rows it acts.
     */
    @NotNull
    @Override
    List<String[]> readReferrerRows(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        String table = "to_regclass(" + SQLUndoText.quote(getFullName(parts)) + ")";
        String family = "(SELECT " + table + "::oid UNION SELECT t.relid::oid FROM pg_catalog.pg_partition_tree(" + table + ") t)";
        return reader.read("SELECT f.oid::text, n.nspname::text, c.relname::text, a.attname::text, p.attname::text,"
            + " CASE f.confdeltype WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' ELSE '' END,"
            + " CASE f.confupdtype WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' ELSE '' END,"
            + " (g.enabled = g.total AND a.attcollation = p.attcollation AND has_table_privilege(f.conrelid, 'SELECT')"
            + " AND NOT (c.relrowsecurity AND row_security_active(c.oid)))::text,"
            + " rn.nspname::text, r.relname::text"
            + " FROM pg_catalog.pg_constraint f"
            + " JOIN pg_catalog.pg_class c ON c.oid = f.conrelid JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
            + " JOIN pg_catalog.pg_class r ON r.oid = f.confrelid JOIN pg_catalog.pg_namespace rn ON rn.oid = r.relnamespace"
            + " CROSS JOIN LATERAL (WITH RECURSIVE d(id) AS (SELECT f.oid"
            + " UNION SELECT x.oid FROM pg_catalog.pg_constraint x JOIN d ON x.conparentid = d.id)"
            + " SELECT COUNT(*) AS total, COUNT(*) FILTER (WHERE t.tgenabled = 'A' OR t.tgenabled ="
            + " CASE WHEN current_setting('session_replication_role') = 'replica' THEN 'R' ELSE 'O' END) AS enabled"
            // 8: fires on DELETE
            + " FROM d JOIN pg_catalog.pg_trigger t ON t.tgconstraint = d.id WHERE t.tgrelid IN " + family + " AND t.tgtype & 8 <> 0) g"
            + " CROSS JOIN LATERAL unnest(f.conkey, f.confkey) WITH ORDINALITY k(child, parent, n)"
            + " JOIN pg_catalog.pg_attribute a ON a.attrelid = f.conrelid AND a.attnum = k.child"
            + " JOIN pg_catalog.pg_attribute p ON p.attrelid = f.confrelid AND p.attnum = k.parent"
            + " WHERE f.contype = 'f' AND f.confrelid IN " + family + " AND g.enabled > 0"
            + " AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_constraint u WHERE u.oid = f.conparentid AND u.confrelid IN " + family + ")"
            + " ORDER BY f.oid, k.n");
    }

    @NotNull
    private static String quoteName(@NotNull String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    // The server folds the ASCII letters of a name without quotes
    @Nullable
    @Override
    Column findColumn(@NotNull SQLAffectedRowsQuery.Name name) {
        if (name.quoted()) {
            return findColumn(name.text());
        }
        StringBuilder folded = new StringBuilder(name.text());
        for (int i = 0; i < folded.length(); i++) {
            if (folded.charAt(i) >= 'A' && folded.charAt(i) <= 'Z') {
                folded.setCharAt(i, (char) (folded.charAt(i) + 32));
            }
        }
        return findColumn(folded.toString());
    }

    @NotNull
    @Override
    String getInsert(@NotNull List<Column> columns, @NotNull List<String> values) {
        String text = super.getInsert(columns, values);
        if (alwaysIdentity.isEmpty()) {
            return text;
        }
        int end = fullName.length() + "INSERT INTO ".length() + 2 + String.join(", ", columns.stream().map(Column::quotedName).toList()).length() + 1;
        return text.substring(0, end) + " OVERRIDING SYSTEM VALUE" + text.substring(end);
    }
}
