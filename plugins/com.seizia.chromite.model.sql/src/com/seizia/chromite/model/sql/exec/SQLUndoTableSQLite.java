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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Locale;

/**
 * Undo scripts of SQLite 3.37 and later.
 *
 * 설계:
 * <ul>
 *     <li>SQLite의 값은 열이 아니라 값마다 형식이 있다. 형식({@code typeof})을 함께 읽어 같은 형식의 리터럴로 쓴다.</li>
 *     <li>이름은 임시, main, 붙인 데이터베이스 순서로 풀린다. 임시 테이블은 스크립트를 실행할 때 없으므로 거절한다.</li>
 *     <li>카탈로그는 PRAGMA의 테이블 값 함수로 읽는다. 3.37보다 이전 버전에는 {@code pragma_table_list}가 없어 오류로 끝난다(스크립트 없음).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (docs/chromite/undo-script.md)
 * - 2026-12-26 자기 참조의 ON UPDATE 동작을 읽음
 * - 2026-12-27 결과 표의 저장이 쓸 자동 번호 열과 ON CONFLICT가 있는지를 읽음 (작업 766)
 * - 2026-12-27 ON CONFLICT를 {@code case_sensitive_like}와 상관없이 찾고, 문장의 스크립트도 거절하므로 {@link #failureMayChange}에서 뺌 (작업 767)
 * - 2026-12-27 열과 다른 데이터 정렬로 비교하는 인덱스를 키로 쓰지 않음. {@code NOCASE} 열의 {@code BINARY} 유니크 인덱스에서 스크립트가 다른
 *   행도 고쳤다 (작업 767)
 * - 2026-12-27 테이블을 가리키는 외래 키를 읽음 (작업 768)
 * - 2026-12-27 {@code foreign_keys}가 꺼진 세션인지를 외래 키를 읽는 것과 나눔 (작업 833)
 */
final class SQLUndoTableSQLite extends SQLUndoTable {

    @Override
    void load(@NotNull Reader reader, @NotNull SQLAffectedRowsQuery.Target target) throws DBException {
        checkNames(target.parts(), 2);
        List<String[]> dirty = reader.read("PRAGMA read_uncommitted");
        if (dirty.size() == 1 && isTrue(dirty.getFirst()[0])) {
            throw refuseSession("read_uncommitted");
        }
        List<String[]> tables = reader.read("SELECT l.schema, l.name, l.type, l.wr FROM pragma_table_list l"
            + " LEFT JOIN pragma_database_list d ON d.name = l.schema"
            + " WHERE l.name = " + SQLUndoText.quote(target.parts().getLast().text()) + " COLLATE NOCASE"
            + (target.parts().size() == 2 ? " AND l.schema = " + SQLUndoText.quote(target.parts().getFirst().text()) + " COLLATE NOCASE" : "")
            + " ORDER BY CASE l.schema WHEN 'temp' THEN 0 WHEN 'main' THEN 1 ELSE 2 END, d.seq");
        if (tables.isEmpty()) {
            throw refuseTable();
        }
        String[] table = tables.getFirst();
        if (!"table".equals(table[2]) || "temp".equalsIgnoreCase(table[0]) || table[1].toLowerCase().startsWith("sqlite_")) {
            throw refuseTable();
        }
        database = table[0];
        name = table[1];
        checkWrittenName(database);
        checkWrittenName(name);
        parts = List.of(database, name);
        cascadedRowsCounted = false;
        fullName = getFullName(parts);
        String arguments = "(" + SQLUndoText.quote(name) + ", " + SQLUndoText.quote(database) + ")";

        List<String[]> infos = reader.read("SELECT name, type, \"notnull\", pk, hidden FROM pragma_table_xinfo" + arguments + " ORDER BY cid");
        for (String[] row : infos) {
            checkWrittenName(row[0]);
            String quoted = quoteName(row[0]);
            columns.add(new Column(row[0], quoted, "0".equals(row[4]), false, getCodec(quoted)));
        }
        List<String[]> indexes = reader.read("SELECT name, origin, partial FROM pragma_index_list" + arguments
            + " WHERE \"unique\" = 1 ORDER BY CASE origin WHEN 'pk' THEN 0 ELSE 1 END, seq");
        List<String[]> primaryKey = infos.stream().filter(row -> !"0".equals(row[3])).toList();
        if (!primaryKey.isEmpty() && indexes.stream().noneMatch(row -> "pk".equals(row[1]))) {
            // INTEGER PRIMARY KEY is the row's own number, never NULL
            KeyNames names = new KeyNames();
            for (String[] row : primaryKey) {
                addKeyColumn("", row[0], primaryKey.size() == 1 && "INTEGER".equalsIgnoreCase(row[1]), names);
            }
            if (keys.getFirst().identifying()) {
                generatedColumn = primaryKey.getFirst()[0];
            }
        }
        for (String[] index : indexes) {
            KeyNames names = new KeyNames();
            // A table WITHOUT ROWID takes no NULL in its primary key
            boolean strictKey = "pk".equals(index[1]) && "1".equals(table[3]);
            for (String[] row : reader.read("SELECT x.name, c.\"notnull\", x.coll FROM pragma_index_xinfo(" + SQLUndoText.quote(index[0]) + ", "
                + SQLUndoText.quote(database) + ") x LEFT JOIN pragma_table_xinfo" + arguments + " c ON c.cid = x.cid"
                + " WHERE x.key = 1 ORDER BY x.seqno")) {
                addKeyColumn(index[0], row[0] == null ? "" : row[0],
                    row[0] != null && "0".equals(index[2]) && (strictKey || "1".equals(row[1])) && isUniqueInWhere(reader, row[0], row[2]),
                    names);
            }
        }
        triggers = !reader.read("SELECT name FROM " + quoteName(database) + ".sqlite_master WHERE type = 'trigger' AND tbl_name = "
            + SQLUndoText.quote(name) + " COLLATE NOCASE UNION ALL SELECT name FROM temp.sqlite_master WHERE type = 'trigger' AND tbl_name = "
            + SQLUndoText.quote(name) + " COLLATE NOCASE").isEmpty();
        // Not LIKE: the session's case_sensitive_like changes it
        conflictActions = !reader.read("SELECT name FROM " + quoteName(database) + ".sqlite_master WHERE type = 'table' AND tbl_name = "
            + SQLUndoText.quote(name) + " COLLATE NOCASE AND instr(upper(sql), 'CONFLICT') > 0").isEmpty();
        // RAISE(FAIL) keeps the rows changed before the error
        failureMayChange = triggers;
        KeyNames references = new KeyNames();
        for (String[] row : reader.read("SELECT id, \"from\", \"to\", on_delete, on_update FROM pragma_foreign_key_list" + arguments
            + " WHERE \"table\" = " + SQLUndoText.quote(name) + " COLLATE NOCASE ORDER BY id, seq")) {
            // Without a column it refers to the primary key
            Column column = row[1] == null ? null : findColumnIgnoreCase(row[1]);
            Column parent = findColumnIgnoreCase(row[2] != null ? row[2] : primaryKey.size() == 1 ? primaryKey.getFirst()[0] : "");
            if (column == null || parent == null) {
                throw refuseTable();
            }
            addSelfReferenceColumn(row[0], column.name(), parent.name(), row[3], row[4], references);
        }
    }

    /**
     * An index may compare by another collation than its column: values that differ for it can then be equal in WHERE. No
     * PRAGMA gives the collation of a column, but the first SELECT of a UNION ALL passes it on to the values of the others.
     */
    private boolean isUniqueInWhere(@NotNull Reader reader, @NotNull String column, @Nullable String indexCollation) throws DBException {
        String[] equal = readRow(reader, "SELECT MAX(n = 1 AND x = 'A'), MAX(n = 2 AND x = 'b') FROM (SELECT " + quoteName(column)
            + " AS x, 1 AS n FROM " + fullName + " WHERE 0 UNION ALL SELECT 'a', 1 UNION ALL SELECT 'b ', 2)");
        boolean ignoresCase = isTrue(equal[0]);
        boolean ignoresSpaces = isTrue(equal[1]);
        return switch (CommonUtils.notEmpty(indexCollation).toUpperCase(Locale.ENGLISH)) {
            case "BINARY" -> !ignoresCase && !ignoresSpaces;
            case "NOCASE" -> !ignoresSpaces;
            case "RTRIM" -> !ignoresCase;
            default -> false;
        };
    }

    @NotNull
    private static Codec getCodec(@NotNull String column) {
        String real = "typeof(" + column + ") = 'real'";
        String value = "CASE typeof(" + column + ") WHEN 'blob' THEN hex(" + column + ") WHEN 'real' THEN quote(" + column + ")"
            + " ELSE CAST(" + column + " AS TEXT) END";
        // Some versions wrote 15 digits; a text with a NUL ends there
        String check = "CASE WHEN " + real + " THEN CAST(quote(" + column + ") AS REAL) = " + column
            + " WHEN typeof(" + column + ") = 'text' THEN instr(" + column + ", char(0)) = 0 ELSE 1 END";
        return new Codec(List.of(value, check, "typeof(" + column + ")"), "length(CAST(" + column + " AS BLOB))", true, (values, key) -> {
            if (!"1".equals(values[1])) {
                return null;
            }
            return switch (values[2]) {
                case "integer" -> values[0];
                case "real" -> key ? null : values[0];
                case "blob" -> "X'" + values[0] + "'";
                case "text" -> SQLUndoText.concatenate(values[0], "", " || ", false, "char(%d)"::formatted);
                default -> null;
            };
        });
    }

    @NotNull
    @Override
    String quote(@NotNull String name) {
        return quoteName(name);
    }

    // Off unless the session turns it on
    @Override
    boolean isForeignKeyChecked(@NotNull Reader reader) throws DBException {
        return isTrue(readRow(reader, "PRAGMA foreign_keys")[0]);
    }

    /**
     * The server compares by the type and the collation of the column referred to: the collation is that of the left side of
     * a comparison, and columns of another type are left out.
     */
    @NotNull
    @Override
    List<String[]> readReferrerRows(@NotNull Reader reader, @NotNull List<String> parts) throws DBException {
        String schema = SQLUndoText.quote(parts.getFirst());
        String table = SQLUndoText.quote(parts.getLast());
        return reader.read("SELECT m.name || ':' || f.id, " + schema + ", m.name, c.name, p.name, f.on_delete, f.on_update,"
            + " CASE WHEN upper(c.type) = upper(p.type) THEN 1 ELSE 0 END"
            + " FROM " + quoteName(parts.getFirst()) + ".sqlite_master m"
            + " JOIN pragma_foreign_key_list(m.name, " + schema + ") f"
            + " LEFT JOIN pragma_table_xinfo(m.name, " + schema + ") c ON c.name = f.\"from\" COLLATE NOCASE"
            // Without a column it refers to the primary key
            + " LEFT JOIN pragma_table_xinfo(" + table + ", " + schema + ") p"
            + " ON CASE WHEN f.\"to\" IS NULL THEN p.pk = f.seq + 1 ELSE p.name = f.\"to\" COLLATE NOCASE END"
            + " WHERE m.type = 'table' AND f.\"table\" = " + table + " COLLATE NOCASE"
            + " ORDER BY m.name, f.id, f.seq");
    }

    @NotNull
    private static String quoteName(@NotNull String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    @Nullable
    @Override
    Column findColumn(@NotNull SQLAffectedRowsQuery.Name name) {
        return findColumnIgnoreCase(name.text());
    }
}
