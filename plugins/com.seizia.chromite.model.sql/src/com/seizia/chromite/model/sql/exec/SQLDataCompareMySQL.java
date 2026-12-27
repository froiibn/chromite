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
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Comparison of MySQL and MariaDB tables, also with each other.
 *
 * 설계:
 * <ul>
 *     <li>글로 된 키는 utf8mb4로 바꾼 바이트로 늘어놓는다. {@code utf8mb4_bin}은 뒤의 빈칸을 무시한다.</li>
 *     <li>서버는 정렬할 때 값의 앞 {@code max_sort_length}바이트만 본다. 가장 긴 키(3072바이트)보다 크게 둔다.</li>
 *     <li>결과를 흘려 받는 동안 다른 쪽을 기다리면 서버가 {@code net_write_timeout}(60초) 뒤 연결을 끊는다. 길게 둔다.</li>
 *     <li>TIMESTAMP는 되돌리기 스크립트처럼 1970년부터의 초로 읽어 세션의 시간대를 타지 않고, 보일 때는 UTC로 쓴다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 */
final class SQLDataCompareMySQL extends SQLDataCompareDialect {

    private static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    @NotNull
    @Override
    List<String> getSessionSettings() {
        return List.of("SET SESSION net_write_timeout = 86400", "SET SESSION max_sort_length = 65536",
            "SET SESSION TRANSACTION ISOLATION LEVEL REPEATABLE READ");
    }

    @Override
    void read(@NotNull Reader reader, @NotNull String label, @NotNull Collection<String> notes) throws DBException {
        types = new HashMap<>();
        for (String[] row : reader.read("SELECT COLUMN_NAME, LOWER(DATA_TYPE), COLUMN_TYPE, COLLATION_NAME FROM information_schema.COLUMNS"
            + " WHERE TABLE_SCHEMA = " + quoteText(table.database) + " AND TABLE_NAME = " + quoteText(table.name)
            + " AND BINARY TABLE_SCHEMA = BINARY " + quoteText(table.database) + " AND BINARY TABLE_NAME = BINARY " + quoteText(table.name))) {
            types.put(row[0], getType(row[1], row[2], row[3]));
        }
    }

    // As the names of the undo script's reader: neither sql_mode nor the character set of the session changes it
    @NotNull
    private static String quoteText(@NotNull String text) {
        return SQLUndoTableMySQL.writeText(text);
    }

    @NotNull
    private static Type getType(@NotNull String type, @NotNull String name, @Nullable String collation) {
        Kind kind = switch (type) {
            case "tinyint", "smallint", "mediumint", "int", "bigint", "decimal" -> Kind.NUMBER;
            case "double" -> Kind.DOUBLE;
            case "float" -> Kind.FLOAT;
            // CHAR comes without its padding
            case "char", "varchar", "tinytext", "text", "mediumtext", "longtext", "enum", "set" -> Kind.TEXT;
            case "varbinary", "tinyblob", "blob", "mediumblob", "longblob" -> Kind.BINARY;
            default -> Kind.SAME_TYPE;
        };
        // A display width stands after year in MariaDB only
        String length = type.equals("timestamp") || type.equals("year") ? "" : name.toLowerCase(Locale.ENGLISH);
        return new Type(name, kind, type + " " + length, name + " " + collation, 0, false);
    }

    @Override
    int getFetchRows(@NotNull DBCSession session, @NotNull Reader reader, @NotNull List<Column> columns) {
        // Connector/J gives rows one by one for this value only and reads the whole result for any other, the MariaDB driver
        // for any number of rows
        String driver = session.getDataSource().getContainer().getDriver().getDriverClassName();
        return driver != null && driver.toLowerCase(Locale.ENGLISH).contains("mariadb") ? getFetchRows(MAX_VALUE / 10) : Integer.MIN_VALUE;
    }

    @NotNull
    @Override
    Value getValue(@NotNull Column column, @NotNull String[] texts) {
        Value value = super.getValue(column, texts);
        if (value.text() == null || !getType(column).group().startsWith("timestamp ")) {
            return value;
        }
        BigDecimal seconds = new BigDecimal(value.text());
        String text = seconds.signum() == 0 ? "0000-00-00 00:00:00" : SECONDS.format(Instant.ofEpochSecond(seconds.longValue()));
        String fraction = seconds.remainder(BigDecimal.ONE).stripTrailingZeros().toPlainString();
        return new Value(value.state(), text + (fraction.length() > 1 ? fraction.substring(1) : "") + " UTC", "", value.size());
    }

    @Nullable
    @Override
    KeyOrder getKeyOrder(@NotNull Column column) {
        Type type = getType(column);
        if (type.kind() == Kind.NUMBER) {
            return orderNumber(column);
        }
        return switch (type.group().substring(0, type.group().indexOf(' '))) {
            case "char", "varchar" -> orderText("code points", "CAST(CONVERT(%s USING utf8mb4) AS BINARY)", column, CODE_POINTS);
            case "uuid" -> orderText("text", "CAST(%s AS CHAR)", column, Comparator.naturalOrder());
            case "date", "datetime" -> orderText("date", "%s", column, Comparator.naturalOrder());
            default -> null;
        };
    }
}
