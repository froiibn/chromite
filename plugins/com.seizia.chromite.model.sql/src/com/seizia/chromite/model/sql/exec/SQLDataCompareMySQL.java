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
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 * - 2026-12-27 스크립트({@link SQLDataCompareScript}): 형식마다 받는 값, 쓸 수 있는 열
 */
final class SQLDataCompareMySQL extends SQLDataCompareDialect {

    private static final Pattern DECIMAL = Pattern.compile("\\((\\d+),(\\d+)\\)");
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
            + getCondition())) {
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
        // The collation begins with the name of the character set
        String charset = collation == null ? "" : collation.toLowerCase(Locale.ENGLISH).replaceFirst("_.*", "");
        return new Type(name, kind, type + " " + length, name + " " + collation, 0, false, name.toLowerCase(Locale.ENGLISH) + " " + charset,
            getKeeps(type, name.toLowerCase(Locale.ENGLISH), charset.equals("utf8mb4")));
    }

    // Without a strict sql_mode the server cuts what does not fit
    @NotNull
    private static Predicate<String> getKeeps(@NotNull String type, @NotNull String name, boolean unicode) {
        int bits = switch (type) {
            case "tinyint" -> 8;
            case "smallint" -> 16;
            case "mediumint" -> 24;
            case "int" -> 32;
            case "bigint" -> 64;
            default -> 0;
        };
        boolean unsigned = name.contains("unsigned");
        if (bits > 0) {
            return unsigned ? keepsNumbers(BigDecimal.ZERO, BigDecimal.TWO.pow(bits).subtract(BigDecimal.ONE), 0) : keepsIntegers(bits);
        }
        long length = switch (type) {
            case "char", "varchar", "varbinary" -> getArgument(name, 1);
            case "tinytext", "tinyblob" -> 0xFF;
            case "text", "blob" -> 0xFFFF;
            default -> 0;
        };
        return switch (type) {
            case "decimal" -> {
                Matcher matcher = DECIMAL.matcher(name);
                Predicate<String> keeps = !matcher.find() ? KEEPS_UNKNOWN
                    : keepsDecimals(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
                yield unsigned ? keeps.and(text -> !text.startsWith("-")) : keeps;
            }
            case "float", "double" -> unsigned ? text -> !text.startsWith("-") : KEEPS_ALL;
            // CHAR loses the blanks at the end
            case "char" -> keepsTexts(length, false, unicode).and(text -> !text.endsWith(" "));
            case "varchar" -> keepsTexts(length, false, unicode);
            case "tinytext", "text", "mediumtext", "longtext" -> keepsTexts(length, true, unicode);
            case "varbinary", "tinyblob", "blob", "mediumblob", "longblob" -> text -> length == 0 || text.length() / 2 <= length;
            case "timestamp" -> keepsFractions(getArgument(name, 0));
            default -> KEEPS_UNKNOWN;
        };
    }

    @NotNull
    @Override
    Map<String, Writing> readWritings(@NotNull Reader reader) throws DBException {
        Map<String, Writing> writings = new HashMap<>();
        for (String[] row : reader.read("SELECT COLUMN_NAME, CASE WHEN IS_NULLABLE = 'NO' AND COLUMN_DEFAULT IS NULL"
            + " AND LOWER(EXTRA) NOT LIKE '%auto_increment%' THEN 1 ELSE 0 END, LOWER(EXTRA) FROM information_schema.COLUMNS" + getCondition())) {
            String extra = row[2] == null ? "" : row[2];
            if (!extra.contains("virtual generated") && !extra.contains("stored generated") && !extra.contains("persistent")) {
                writings.put(row[0], new Writing(SQLUndoTable.isTrue(row[1]), true, true));
            }
        }
        return writings;
    }

    @NotNull
    private String getCondition() {
        return " WHERE TABLE_SCHEMA = " + quoteText(table.database) + " AND TABLE_NAME = " + quoteText(table.name)
            + " AND BINARY TABLE_SCHEMA = BINARY " + quoteText(table.database) + " AND BINARY TABLE_NAME = BINARY " + quoteText(table.name);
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
