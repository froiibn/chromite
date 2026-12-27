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

import java.util.List;
import java.util.Set;

/**
 * Undo scripts of SQL Server 2016 and later, Azure SQL Database and Managed Instance.
 *
 * 설계:
 * <ul>
 *     <li>날짜는 DATEFORMAT과 LANGUAGE를 타지 않는 ISO 8601({@code 126}, 날짜만은 {@code 112})로, 이진 값은 {@code 0x…}로 쓴다. 문자는 모두
 *     {@code N'…'}이고 varchar 열에 넣을 때 그 열의 코드 페이지로 바뀐다. 코드 페이지를 오가며 달라지는 값은 읽을 때 확인해 거절한다.</li>
 *     <li>IDENTITY 열은 {@code SET IDENTITY_INSERT}로 감싼다. INSERT가 실패해도 꺼지도록 {@code TRY … CATCH}에 넣고 오류를 다시 던진다. 스크립트는
 *     {@code GO}가 없는 배치 하나이므로 ON과 OFF가 함께 실행된다.</li>
 *     <li>{@code SET TEXTSIZE}는 긴 값을 말없이 자르므로 제한이 있으면 만들지 않는다.</li>
 *     <li>READ UNCOMMITTED 세션에서는 다른 세션이 커밋하지 않은 값을 원래 값으로 저장할 수 있어 만들지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-26 TEXTSIZE가 잘라 낸 값을 원래 값으로 저장하던 것을 고침
 * - 2026-12-27 결과 표의 저장이 쓸 IDENTITY 열을 읽음 (작업 766)
 * - 2026-12-27 테이블을 가리키는 외래 키를 읽음 (작업 768)
 * - 2026-12-27 거절의 이유를 {@link SQLUndoRefusedException.Reason}으로도 알림. 글은 그대로다 (작업 833)
 */
final class SQLUndoTableSQLServer extends SQLUndoTable {

    // SERVERPROPERTY('EngineEdition'): Personal, Standard, Enterprise, Express, SQL Database, Managed Instance, Edge
    private static final Set<String> ENGINE_EDITIONS = Set.of("1", "2", "3", "4", "5", "8", "9");
    // SQL Server 2016: masked and encrypted columns in the catalog
    private static final int MIN_VERSION = 13;
    // What @@TEXTSIZE says without a limit: the driver's setting, and the largest value that can be set
    private static final Set<String> UNLIMITED_TEXT_SIZES = Set.of("-1", "2147483647");

    private boolean identity;

    /**
     * An object id is unique only in its database, and a copy of a database has the same ids. The databases are compared
     * by their ids too: names go by the collation of the server, a comparison in SQL by that of the current database.
     *
     * @return an expression that is 1 when both literals name the same object
     */
    @NotNull
    static String getSameObject(@NotNull String nameLiteral, @NotNull String otherLiteral) {
        return "CASE WHEN OBJECT_ID(" + nameLiteral + ") = OBJECT_ID(" + otherLiteral + ")"
            + " AND DB_ID(" + getDatabase(nameLiteral) + ") = DB_ID(" + getDatabase(otherLiteral) + ") THEN 1 ELSE 0 END";
    }

    @NotNull
    private static String getDatabase(@NotNull String nameLiteral) {
        return "COALESCE(PARSENAME(" + nameLiteral + ", 3), DB_NAME())";
    }

    @Override
    void load(@NotNull Reader reader, @NotNull SQLAffectedRowsQuery.Target target) throws DBException {
        checkNames(target.parts(), 3);
        if (target.parts().getLast().text().startsWith("#")) {
            throw refuseTable();
        }
        String nameLiteral = "N" + SQLUndoText.quote(target.name());
        String[] server = readRow(reader, "SELECT CONVERT(varchar(20), SERVERPROPERTY('EngineEdition')),"
            + " CONVERT(varchar(20), SERVERPROPERTY('ProductMajorVersion')), CASE WHEN @@VERSION LIKE '%Babelfish%' THEN 1 ELSE 0 END,"
            + " CONVERT(varchar(20), OBJECT_ID(" + nameLiteral + ")), PARSENAME(" + nameLiteral + ", 4),"
            + " " + getDatabase(nameLiteral) + ","
            + " (SELECT CONVERT(varchar(20), transaction_isolation_level) FROM sys.dm_exec_sessions WHERE session_id = @@SPID),"
            + " CONVERT(varchar(20), @@TEXTSIZE)");
        if (server[0] == null || !ENGINE_EDITIONS.contains(server[0]) || toInt(server[1]) < MIN_VERSION || isTrue(server[2])) {
            throw refuseDatabase();
        }
        if (server[3] == null || server[4] != null || server[5] == null) {
            throw refuseTable();
        }
        if ("1".equals(server[6])) {
            throw refuseSession("READ UNCOMMITTED");
        }
        if (!UNLIMITED_TEXT_SIZES.contains(server[7])) {
            throw refuseSession("TEXTSIZE");
        }
        int version = toInt(server[1]);
        String id = server[3];
        database = server[5];
        checkWrittenName(database);
        String catalog = quoteName(database) + ".sys.";

        String[] table = readRow(reader, "SELECT s.name, t.name, CASE WHEN t.type = 'U' AND t.is_ms_shipped = 0 AND t.is_external = 0"
            + " AND t.is_filetable = 0" + (version >= 14 ? " AND t.is_node = 0 AND t.is_edge = 0" : "") + " THEN 1 ELSE 0 END,"
            + " (SELECT COUNT(*) FROM " + catalog + "triggers g WHERE g.parent_id = t.object_id AND g.is_disabled = 0),"
            + " (SELECT COUNT(*) FROM " + catalog + "triggers g WHERE g.parent_id = t.object_id AND g.is_disabled = 0"
            + " AND g.is_instead_of_trigger = 1),"
            + " HAS_PERMS_BY_NAME(" + "N" + SQLUndoText.quote(quoteName(database)) + ", 'DATABASE', 'UNMASK')"
            + " FROM " + catalog + "tables t JOIN " + catalog + "schemas s ON s.schema_id = t.schema_id WHERE t.object_id = " + id);
        if (!isTrue(table[2])) {
            throw refuseTable();
        }
        if (toInt(table[4]) > 0) {
            throw new SQLUndoRefusedException(SQLUndoRefusedException.Reason.TRIGGER, ModelSQLMessages.model_sql_undo_refused_trigger, null);
        }
        triggers = toInt(table[3]) > 0;
        // An error that a trigger raises does not undo the statement
        failureMayChange = triggers;
        name = table[1];
        checkWrittenName(table[0]);
        checkWrittenName(name);
        parts = List.of(database, table[0], name);
        fullName = getFullName(parts);

        for (String[] row : reader.read("SELECT c.name, b.name, u.name, CASE WHEN u.is_assembly_type = 1 AND u.is_user_defined = 0 THEN 1 ELSE 0 END,"
            + " c.max_length, c.collation_name, c.is_identity,"
            + " CASE WHEN c.is_computed = 1 OR c.generated_always_type <> 0 OR c.is_column_set = 1 OR b.name = 'timestamp' THEN 1 ELSE 0 END,"
            + " CASE WHEN c.encryption_type IS NOT NULL OR c.is_filestream = 1" + (isTrue(table[5]) ? "" : " OR c.is_masked = 1")
            + " THEN 1 ELSE 0 END, c.xml_collection_id"
            + " FROM " + catalog + "columns c JOIN " + catalog + "types u ON u.user_type_id = c.user_type_id"
            + " LEFT JOIN " + catalog + "types b ON b.user_type_id = c.system_type_id"
            + " WHERE c.object_id = " + id + " ORDER BY c.column_id")) {
            checkWrittenName(row[0]);
            String quoted = quoteName(row[0]);
            String type = isTrue(row[3]) ? row[2] : row[1];
            boolean unreadable = isTrue(row[8]) || type == null || !"0".equals(row[9]);
            if (isTrue(row[6])) {
                identity = true;
                generatedColumn = row[0];
            }
            columns.add(new Column(row[0], quoted, !isTrue(row[7]), false,
                unreadable ? null : getCodec(quoted, type, toInt(row[4]), row[5])));
        }
        KeyNames names = new KeyNames();
        for (String[] row : reader.read("SELECT i.index_id, c.name, CASE WHEN c.is_nullable = 0 AND i.has_filter = 0 THEN 1 ELSE 0 END"
            + " FROM " + catalog + "indexes i"
            + " JOIN " + catalog + "index_columns k ON k.object_id = i.object_id AND k.index_id = i.index_id AND k.key_ordinal > 0"
            + " JOIN " + catalog + "columns c ON c.object_id = k.object_id AND c.column_id = k.column_id"
            + " WHERE i.object_id = " + id + " AND i.is_unique = 1 AND i.is_disabled = 0 AND i.is_hypothetical = 0"
            + " ORDER BY i.is_primary_key DESC, i.index_id, k.key_ordinal")) {
            addKeyColumn(row[0], row[1], isTrue(row[2]), names);
        }
        KeyNames references = new KeyNames();
        for (String[] row : reader.read("SELECT f.object_id, c.name, p.name, f.delete_referential_action_desc,"
            + " f.update_referential_action_desc"
            + " FROM " + catalog + "foreign_keys f"
            + " JOIN " + catalog + "foreign_key_columns k ON k.constraint_object_id = f.object_id"
            + " JOIN " + catalog + "columns c ON c.object_id = f.parent_object_id AND c.column_id = k.parent_column_id"
            + " JOIN " + catalog + "columns p ON p.object_id = f.parent_object_id AND p.column_id = k.referenced_column_id"
            + " WHERE f.parent_object_id = " + id + " AND f.referenced_object_id = " + id
            + " ORDER BY f.object_id, k.constraint_column_id")) {
            addSelfReferenceColumn(row[0], row[1], row[2], row[3], row[4], references);
        }
    }

    @Nullable
    private static Codec getCodec(@NotNull String column, @NotNull String type, int length, @Nullable String collation) {
        switch (type) {
            case "tinyint", "smallint", "int", "bigint", "bit":
                return Codec.of("CONVERT(varchar(20), " + column + ")", (values, key) -> values[0]);
            case "decimal", "numeric":
                return Codec.of("CONVERT(varchar(50), " + column + ")", (values, key) -> values[0]);
            case "money", "smallmoney":
                // Style 2: four decimals, no commas
                return Codec.of("CONVERT(varchar(50), " + column + ", 2)", (values, key) -> values[0]);
            case "float", "real": {
                // Style 3: 17 digits, enough for every double
                String text = "CONVERT(varchar(50), " + column + ", 3)";
                return Codec.checked(text, "CONVERT(varbinary(8), CONVERT(" + type + ", " + text + ")) = CONVERT(varbinary(8), " + column + ")",
                    (values, key) -> values[0]).notComparable();
            }
            case "char", "varchar", "text": {
                String value = "CONVERT(varchar(max), " + column + ")";
                String text = "CONVERT(nvarchar(max), " + value + ")";
                Codec codec = Codec.checked(text,
                    "CONVERT(varbinary(max), CONVERT(varchar(max), " + text + ")) = CONVERT(varbinary(max), " + value + ")",
                    (values, key) -> key ? writeKey(values[0], length, collation) : writeText(values[0])).sized("DATALENGTH(" + column + ")");
                return type.equals("text") || length < 0 ? codec.notComparable() : codec;
            }
            case "nchar", "nvarchar", "ntext": {
                Codec codec = Codec.of("CONVERT(nvarchar(max), " + column + ")", (values, key) -> writeText(values[0]))
                    .sized("DATALENGTH(" + column + ") / 2");
                return type.equals("ntext") || length < 0 ? codec.notComparable() : codec;
            }
            case "binary", "varbinary", "image": {
                Codec codec = Codec.of("CONVERT(varchar(max), CONVERT(varbinary(max), " + column + "), 1)", (values, key) -> writeBinary(values[0]))
                    .sized("2 * DATALENGTH(" + column + ")");
                return type.equals("image") || length < 0 ? codec.notComparable() : codec;
            }
            case "uniqueidentifier":
                return Codec.of("CONVERT(char(36), " + column + ")", (values, key) -> SQLUndoText.quote(values[0]));
            case "date":
                return Codec.of("CONVERT(char(8), " + column + ", 112)", (values, key) -> SQLUndoText.quote(values[0]));
            case "time", "datetime", "smalldatetime", "datetime2", "datetimeoffset":
                return Codec.of("CONVERT(varchar(50), " + column + ", 126)", (values, key) -> SQLUndoText.quote(values[0]));
            case "xml": {
                // Style 1 keeps the white space
                String text = "CONVERT(nvarchar(max), " + column + ")";
                String back = "CONVERT(xml, " + text + ", 1)";
                return Codec.checked(text, "CONVERT(varbinary(max), " + back + ") = CONVERT(varbinary(max), " + column + ")",
                    (values, key) -> "CONVERT(xml, " + writeText(values[0]) + ", 1)").sized("DATALENGTH(" + column + ") / 2").notComparable();
            }
            case "geometry", "geography", "hierarchyid": {
                Codec codec = Codec.of("CONVERT(varchar(max), CONVERT(varbinary(max), " + column + "), 1)",
                    (values, key) -> "CONVERT(" + type + ", " + writeBinary(values[0]) + ")").sized("2 * DATALENGTH(" + column + ")");
                return type.equals("hierarchyid") ? codec : codec.notComparable();
            }
            default:
                return null;
        }
    }

    // Style 1 gives an empty text, not 0x, for an empty value (also the root of hierarchyid)
    @NotNull
    private static String writeBinary(@NotNull String text) {
        return text.isEmpty() ? "0x" : text;
    }

    @NotNull
    private static String writeText(@NotNull String text) {
        String value = SQLUndoText.concatenate(text, "N", " + ", false, SQLUndoTableSQLServer::writeCharacter);
        // Parts of up to 4000 characters are joined as nvarchar(4000), which cuts the result
        return value.contains("' + ") || value.contains(") + ") ? "CONVERT(nvarchar(max), N'') + " + value : value;
    }

    // Compared as the type of the column: another type would be compared by other rules and without the index
    @NotNull
    private static String writeKey(@NotNull String text, int length, @Nullable String collation) {
        return SQLUndoText.isPlain(text) && SQLUndoText.isAscii(text)
            ? SQLUndoText.quote(text)
            : "CONVERT(varchar(" + length + "), (" + writeText(text) + ") COLLATE " + collation + ")";
    }

    @NotNull
    private static String writeCharacter(int codePoint) {
        StringBuilder result = new StringBuilder();
        for (char c : Character.toChars(codePoint)) {
            // A code unit as its two bytes: NCHAR(n) gives NULL for half of a surrogate pair in some collations
            result.append(result.isEmpty() ? "" : " + ").append(c < 0x100 ? "NCHAR(" + (int) c + ")"
                : "CONVERT(nchar(1), 0x%02X%02X)".formatted(c & 0xFF, c >> 8));
        }
        return result.toString();
    }

    @NotNull
    @Override
    String quote(@NotNull String name) {
        return quoteName(name);
    }

    // An untrusted key acts as well
    @NotNull
    @Override
    List<String[]> readReferrerRows(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        String catalog = quoteName(parts.getFirst()) + ".sys.";
        return reader.read("SELECT CONVERT(varchar(20), f.object_id), s.name, t.name, c.name, p.name, f.delete_referential_action_desc,"
            + " f.update_referential_action_desc,"
            // A filter hides rows from a SELECT
            + " CASE WHEN EXISTS (SELECT 1 FROM " + catalog + "security_predicates x JOIN " + catalog + "security_policies y"
            + " ON y.object_id = x.object_id WHERE x.target_object_id = f.parent_object_id AND x.predicate_type = 0 AND y.is_enabled = 1)"
            + " THEN 0 ELSE 1 END"
            + " FROM " + catalog + "foreign_keys f"
            + " JOIN " + catalog + "foreign_key_columns k ON k.constraint_object_id = f.object_id"
            + " JOIN " + catalog + "columns c ON c.object_id = f.parent_object_id AND c.column_id = k.parent_column_id"
            + " JOIN " + catalog + "columns p ON p.object_id = f.referenced_object_id AND p.column_id = k.referenced_column_id"
            + " JOIN " + catalog + "tables t ON t.object_id = f.parent_object_id"
            + " JOIN " + catalog + "schemas s ON s.schema_id = t.schema_id"
            + " WHERE f.referenced_object_id = OBJECT_ID(N" + SQLUndoText.quote(getFullName(parts)) + ") AND f.is_disabled = 0"
            + " ORDER BY f.object_id, k.constraint_column_id");
    }

    @Override
    boolean isReferrerHidden(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        return !isTrue(readRow(reader, "SELECT HAS_PERMS_BY_NAME(N" + SQLUndoText.quote(quoteName(parts.getFirst()))
            + ", 'DATABASE', 'VIEW DEFINITION')")[0]);
    }

    @NotNull
    private static String quoteName(@NotNull String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    @Nullable
    @Override
    Column findColumn(@NotNull SQLAffectedRowsQuery.Name name) {
        return findColumnIgnoreCase(name.text());
    }

    @Nullable
    @Override
    String getInsertPrologue() {
        return identity ? "SET IDENTITY_INSERT " + fullName + " ON;\nBEGIN TRY" : null;
    }

    @Nullable
    @Override
    String getInsertEpilogue() {
        return identity
            ? "END TRY\nBEGIN CATCH\nSET IDENTITY_INSERT " + fullName + " OFF;\nTHROW;\nEND CATCH;\nSET IDENTITY_INSERT " + fullName + " OFF;"
            : null;
    }
}
