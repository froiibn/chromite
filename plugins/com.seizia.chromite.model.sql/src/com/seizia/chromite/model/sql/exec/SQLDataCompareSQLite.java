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

import com.seizia.chromite.model.sql.exec.SQLUndoTable.Column;
import com.seizia.chromite.model.sql.exec.SQLUndoTable.Reader;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Comparison of SQLite tables.
 *
 * 설계: 열이 아니라 값마다 형식이 있다. 값의 형식까지 같아야 같은 값이고, 열은 값을 바꾸는 방식(affinity)이 같으면 비교한다. 키는 정수와 글만
 * 받는다(서버의 순서: 정수, 글). 저널 방식이 rollback이면 읽는 동안 다른 연결은 쓰지 못한다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 스크립트({@link SQLDataCompareScript}): 형식마다 받는 값, 쓸 수 있는 열
 */
final class SQLDataCompareSQLite extends SQLDataCompareDialect {

    @Override
    void read(@NotNull Reader reader, @NotNull String label, @NotNull Collection<String> notes) throws DBException {
        types = new HashMap<>();
        for (String[] row : reader.read("SELECT name, type FROM pragma_table_xinfo(" + SQLUndoText.quote(table.name) + ", "
            + SQLUndoText.quote(table.database) + ")")) {
            String type = row[1] == null ? "" : row[1];
            String affinity = getAffinity(type.toUpperCase(Locale.ENGLISH));
            types.put(row[0], new Type(type, Kind.SAME_TYPE, affinity, affinity, 0, false, affinity, KEEPS_UNKNOWN));
        }
    }

    @NotNull
    @Override
    Map<String, Writing> readWritings(@NotNull Reader reader) throws DBException {
        Map<String, Writing> writings = new HashMap<>();
        for (String[] row : reader.read("SELECT name, \"notnull\" = 1 AND dflt_value IS NULL FROM pragma_table_xinfo("
            + SQLUndoText.quote(table.name) + ", " + SQLUndoText.quote(table.database) + ") WHERE hidden = 0")) {
            writings.put(row[0], new Writing(SQLUndoTable.isTrue(row[1]), true, true));
        }
        return writings;
    }

    @NotNull
    @Override
    String[] getCodecTexts(@NotNull Column column, @NotNull String text, @NotNull String type) {
        return new String[]{text, "1", type};
    }

    // The rules of the server, in their order. INTEGER and NUMERIC store the same values alike
    @NotNull
    private static String getAffinity(@NotNull String type) {
        if (type.contains("INT")) {
            return "NUMERIC";
        }
        if (type.contains("CHAR") || type.contains("CLOB") || type.contains("TEXT")) {
            return "TEXT";
        }
        if (type.contains("BLOB") || type.isEmpty()) {
            return "BLOB";
        }
        return type.contains("REAL") || type.contains("FLOA") || type.contains("DOUB") ? "REAL" : "NUMERIC";
    }

    @NotNull
    @Override
    List<String> getExpressions(@NotNull Column column) {
        return join(super.getExpressions(column), List.of(column.codec().expressions().getLast()));
    }

    @NotNull
    @Override
    Value getValue(@NotNull Column column, @NotNull String[] texts) {
        return getValue(texts[0], texts[1], texts[2]);
    }

    @Override
    int getMaxExpressions() {
        return 2000;
    }

    @NotNull
    @Override
    KeyOrder getKeyOrder(@NotNull Column column) {
        return new KeyOrder("integers, texts", "t." + column.quotedName() + " COLLATE BINARY", (value, other) -> {
            boolean number = isInteger(value);
            return number != isInteger(other) ? number ? -1 : 1
                : number ? compareNumbers(value, other) : CODE_POINTS.compare(value.text(), other.text());
        });
    }

    private static boolean isInteger(@NotNull Value value) {
        return switch (value.type()) {
            case "integer" -> true;
            case "text" -> false;
            default -> throw new NumberFormatException("The key is a " + value.type());
        };
    }
}
