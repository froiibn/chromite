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

import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Reader;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Comparison of SQL Server tables.
 *
 * 설계:
 * <ul>
 *     <li>글로 된 키는 nvarchar로 바꾼 바이트로 늘어놓는다. varchar와 nvarchar, 정렬 규칙이 다른 두 열도 같은 순서가 된다.</li>
 *     <li>데이터베이스가 허락하면 SNAPSHOT으로 읽는다. 아니면 READ COMMITTED이고, 읽는 동안 키가 바뀐 행을 빠뜨리거나 옛 키와 새 키로 두 번 읽을
 *     수 있어 사용자에게 알린다. 두 키가 다르므로 순서 확인에는 걸리지 않는다. 열에 큰 형식(max, text, xml 등)이 있으면 서버가 읽은 페이지의 잠금을
 *     끝까지 쥔다. 그 사이 교착이 나면 비교가 물러난다.</li>
 *     <li>보안 정책의 필터는 sysadmin에게서도 행을 말없이 숨긴다. 켜진 필터가 있으면 거절하고, 정책을 볼 수 없는 로그인에는 그렇다고 알린다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 스크립트({@link SQLDataCompareScript}): 형식마다 받는 값, 쓸 수 있는 열
 * - 2026-12-27 테이블마다 정의를 읽기 전에 격리 수준을 되돌림: 여러 테이블이 한 세션을 쓰고, 앞 테이블의 행은 SNAPSHOT으로 읽었을 수 있다 (작업 833)
 */
final class SQLDataCompareSQLServer extends SQLDataCompareDialect {

    // As varbinary: the lower byte of each UTF-16 unit first
    private static final Comparator<String> UNICODE_BYTES = (text, other) -> {
        int length = Math.min(text.length(), other.length());
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            char d = other.charAt(i);
            if (c != d) {
                return Character.compare(Character.reverseBytes(c), Character.reverseBytes(d));
            }
        }
        return Integer.compare(text.length(), other.length());
    };

    private boolean snapshot;

    @NotNull
    @Override
    List<String> getSessionSettings() {
        // The statement of another session goes on when the two wait for each other
        return List.of("SET DEADLOCK_PRIORITY LOW");
    }

    @Override
    void beginCatalog(@NotNull Reader reader) throws DBException {
        reader.read("SET TRANSACTION ISOLATION LEVEL READ COMMITTED");
    }

    @Override
    void read(@NotNull Reader reader, @NotNull String label, @NotNull Collection<String> notes) throws DBException {
        String database = "N" + SQLUndoText.quote(table.database);
        String catalog = table.quote(table.database) + ".sys.";
        String id = "OBJECT_ID(N" + SQLUndoText.quote(table.fullName) + ")";
        String[] server = SQLUndoTable.readRow(reader, "SELECT d.snapshot_isolation_state, d.is_read_committed_snapshot_on,"
            + " HAS_PERMS_BY_NAME(N" + SQLUndoText.quote(table.quote(table.database)) + ", 'DATABASE', 'VIEW DEFINITION'),"
            + " HAS_PERMS_BY_NAME(N" + SQLUndoText.quote(table.quote(table.database)) + ", 'DATABASE', 'ALTER ANY SECURITY POLICY'),"
            + " (SELECT COUNT(*) FROM " + catalog + "security_predicates p JOIN " + catalog + "security_policies y"
            + " ON y.object_id = p.object_id WHERE p.target_object_id = " + id + " AND p.predicate_type = 0 AND y.is_enabled = 1)"
            + " FROM sys.databases d WHERE d.name = " + database);
        if (SQLUndoTable.toInt(server[4]) > 0) {
            throw refuse(ModelSQLMessages.model_sql_data_compare_refused_row_security, label);
        }
        if (!SQLUndoTable.isTrue(server[2]) && !SQLUndoTable.isTrue(server[3])) {
            notes.add(NLS.bind(ModelSQLMessages.model_sql_data_compare_note_policy, label));
        }
        snapshot = "1".equals(server[0]);
        if (!snapshot && !SQLUndoTable.isTrue(server[1])) {
            notes.add(ModelSQLMessages.model_sql_data_compare_note_locking);
        }
        boolean unmasked = SQLUndoTable.isTrue(SQLUndoTable.readRow(reader, "SELECT HAS_PERMS_BY_NAME(N"
            + SQLUndoText.quote(table.quote(table.database)) + ", 'DATABASE', 'UNMASK')")[0]);
        types = new HashMap<>();
        for (String[] row : reader.read("SELECT c.name, CASE WHEN u.is_assembly_type = 1 THEN u.name ELSE b.name END,"
            + " c.max_length, c.precision, c.scale, c.collation_name, c.is_masked"
            + " FROM " + catalog + "columns c JOIN " + catalog + "types u ON u.user_type_id = c.user_type_id"
            + " LEFT JOIN " + catalog + "types b ON b.user_type_id = c.system_type_id WHERE c.object_id = " + id)) {
            types.put(row[0], getType(row[1] == null ? "?" : row[1], SQLUndoTable.toInt(row[2]), row[3], row[4], row[5],
                SQLUndoTable.isTrue(row[6]) && !unmasked));
        }
    }

    @NotNull
    private static Type getType(
        @NotNull String type,
        int length,
        @NotNull String precision,
        @NotNull String scale,
        @Nullable String collation,
        boolean masked
    ) {
        String name = switch (type) {
            case "varchar", "char", "varbinary", "binary" -> getLength(type, length < 0 ? "max" : length);
            case "nvarchar", "nchar" -> getLength(type, length < 0 ? "max" : length / 2);
            case "decimal", "numeric" -> getLength(type, precision + "," + scale);
            case "time", "datetime2", "datetimeoffset" -> getLength(type, scale);
            default -> type;
        };
        Kind kind = switch (type) {
            case "tinyint", "smallint", "int", "bigint", "decimal", "numeric", "money", "smallmoney" -> Kind.NUMBER;
            case "float" -> Kind.DOUBLE;
            case "real" -> Kind.FLOAT;
            case "varchar", "nvarchar", "text", "ntext" -> Kind.TEXT;
            case "varbinary", "image" -> Kind.BINARY;
            default -> Kind.SAME_TYPE;
        };
        // The same xml can be stored in more than one way
        return new Type(name, kind, name, type.equals("xml") ? null : name + " " + collation, 0, masked, name + " " + collation,
            getKeeps(type, length, SQLUndoTable.toInt(precision), SQLUndoTable.toInt(scale), collation));
    }

    @NotNull
    private static Predicate<String> getKeeps(@NotNull String type, int length, int precision, int scale, @Nullable String collation) {
        boolean utf8 = collation != null && collation.toUpperCase(Locale.ENGLISH).endsWith("_UTF8");
        return switch (type) {
            case "tinyint" -> keepsNumbers(BigDecimal.ZERO, BigDecimal.valueOf(255), 0);
            case "smallint" -> keepsIntegers(16);
            case "int" -> keepsIntegers(32);
            case "bigint" -> keepsIntegers(64);
            case "decimal", "numeric" -> keepsDecimals(precision, scale);
            case "money" -> keepsNumbers(BigDecimal.valueOf(Long.MIN_VALUE, 4), BigDecimal.valueOf(Long.MAX_VALUE, 4), 4);
            case "smallmoney" -> keepsNumbers(BigDecimal.valueOf(Integer.MIN_VALUE, 4), BigDecimal.valueOf(Integer.MAX_VALUE, 4), 4);
            case "float", "real" -> KEEPS_ALL;
            case "char", "varchar", "text" -> keepsTexts(type.equals("text") ? 0 : length, true, utf8);
            case "nchar", "nvarchar", "ntext" -> keepsTexts(type.equals("ntext") ? 0 : length / 2, false, true);
            // The text begins with 0x
            case "varbinary", "image" -> text -> type.equals("image") || length < 0 || text.length() / 2 - 1 <= length;
            default -> KEEPS_UNKNOWN;
        };
    }

    @NotNull
    @Override
    Map<String, Writing> readWritings(@NotNull Reader reader) throws DBException {
        Map<String, Writing> writings = new HashMap<>();
        for (String[] row : reader.read("SELECT c.name, CASE WHEN c.is_nullable = 0 AND c.default_object_id = 0 AND c.is_identity = 0"
            + " THEN 1 ELSE 0 END, CASE WHEN c.is_identity = 0 THEN 1 ELSE 0 END"
            + " FROM " + table.quote(table.database) + ".sys.columns c WHERE c.object_id = OBJECT_ID(N" + SQLUndoText.quote(table.fullName) + ")"
            + " AND c.is_computed = 0 AND c.generated_always_type = 0 AND c.system_type_id <> 189")) {
            // The script turns IDENTITY_INSERT on
            writings.put(row[0], new Writing(SQLUndoTable.isTrue(row[1]), true, SQLUndoTable.isTrue(row[2])));
        }
        return writings;
    }

    // SNAPSHOT can't read the catalog of a database that does not allow it, so it is set when all else is known
    @Override
    void begin(@NotNull DBCSession session, @NotNull Reader reader) throws DBException {
        if (snapshot) {
            reader.read("SET TRANSACTION ISOLATION LEVEL SNAPSHOT");
        }
    }

    @Nullable
    @Override
    KeyOrder getKeyOrder(@NotNull Column column) {
        Type type = getType(column);
        if (type.kind() == Kind.NUMBER) {
            return orderNumber(column);
        }
        String base = type.name().replaceFirst("\\(.*", "");
        return switch (base) {
            case "char", "varchar", "nchar", "nvarchar" -> orderText("unicode bytes",
                "CONVERT(varbinary(8000), CONVERT(nvarchar(4000), %s))", column, UNICODE_BYTES);
            case "uniqueidentifier" -> orderText("text", "CONVERT(char(36), %s) COLLATE Latin1_General_100_BIN2", column, Comparator.naturalOrder());
            case "date", "datetime", "smalldatetime", "datetime2" -> orderText("date", "%s", column, Comparator.naturalOrder());
            default -> null;
        };
    }
}
