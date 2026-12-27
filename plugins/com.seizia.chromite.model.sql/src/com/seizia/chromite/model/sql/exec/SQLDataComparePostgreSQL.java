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

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Comparison of PostgreSQL tables.
 *
 * 설계:
 * <ul>
 *     <li>값의 글은 세션 설정(시간대, 날짜·간격·이진 표기, 실수 자릿수)에 따라 달라진다. 두 세션 모두 같은 값으로 정한다.</li>
 *     <li>드라이버는 트랜잭션 안에서만 커서로 나누어 받는다. 제 세션의 트랜잭션에서 읽고, 되돌려 끝낸다.</li>
 *     <li>커서가 한 번에 받는 행 수는 행의 실제 크기로 정한다. 길이 제한이 없는 형식은 선언만으로 크기를 모르고, 드라이버는 받은 행을 모두
 *     메모리에 둔다.</li>
 *     <li>글로 된 키는 데이터베이스의 인코딩이 UTF-8일 때만 받는다. 다른 인코딩의 바이트 순서는 자바에서 만들지 못한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (docs/chromite/data-compare.md)
 * - 2026-12-27 스크립트({@link SQLDataCompareScript}): 형식마다 받는 값, 쓸 수 있는 열
 */
final class SQLDataComparePostgreSQL extends SQLDataCompareDialect {

    // Types whose texts are short
    private static final Set<String> SHORT_TYPES = Set.of("bool", "int2", "int4", "int8", "float4", "float8", "oid", "uuid", "date", "time",
        "timetz", "timestamp", "timestamptz", "interval", "name", "inet", "cidr", "macaddr", "macaddr8", "pg_lsn");
    private static final int SHORT_WIDTH = 64;
    private static final Pattern NUMERIC = Pattern.compile("numeric\\((\\d+),(-?\\d+)\\)");

    private boolean unicode;

    @NotNull
    @Override
    List<String> getSessionSettings() {
        return List.of("SET TimeZone = 'UTC'", "SET DateStyle = 'ISO, YMD'", "SET IntervalStyle = 'postgres'", "SET bytea_output = 'hex'",
            "SET extra_float_digits = 3",
            // The other table may keep this session waiting
            "SET idle_in_transaction_session_timeout = 0");
    }

    @Override
    void read(@NotNull Reader reader, @NotNull String label, @NotNull Collection<String> notes) throws DBException {
        unicode = "UTF8".equals(SQLUndoTable.readRow(reader, "SELECT current_setting('server_encoding')")[0]);
        types = new HashMap<>();
        for (String[] row : reader.read("SELECT a.attname::text, pg_catalog.format_type(a.atttypid, a.atttypmod),"
            + " CASE WHEN COALESCE(b.typnamespace, t.typnamespace) = 'pg_catalog'::regnamespace THEN COALESCE(b.typname, t.typname) END::text,"
            + " (COALESCE(b.typtype, t.typtype) = 'e')::text, a.atttypmod::text,"
            // A domain has the limits of its own type, and one of the same name may have others in another database
            + " CASE WHEN t.typtype = 'd' THEN pg_catalog.format_type(t.typbasetype, t.typtypmod)"
            + " ELSE pg_catalog.format_type(a.atttypid, a.atttypmod) END, (b.typtype IS NOT DISTINCT FROM 'd')::text"
            + " FROM pg_catalog.pg_attribute a JOIN pg_catalog.pg_type t ON t.oid = a.atttypid"
            + " LEFT JOIN pg_catalog.pg_type b ON b.oid = t.typbasetype"
            + " WHERE a.attrelid = to_regclass(" + SQLUndoText.quote(table.fullName) + ") AND a.attnum > 0 AND NOT a.attisdropped")) {
            types.put(row[0], getType(row[1], row[2] == null ? "" : row[2], SQLUndoTable.isTrue(row[3]), SQLUndoTable.toInt(row[4]) - 4,
                // A domain over a domain: not followed
                SQLUndoTable.isTrue(row[6]) ? table.database + " " + row[0] : row[5]));
        }
    }

    @NotNull
    private Type getType(@NotNull String name, @NotNull String base, boolean enumeration, int length, @NotNull String rule) {
        Kind kind = enumeration ? Kind.TEXT : switch (base) {
            case "int2", "int4", "int8", "numeric" -> Kind.NUMBER;
            case "float8" -> Kind.DOUBLE;
            case "float4" -> Kind.FLOAT;
            case "text", "varchar" -> Kind.TEXT;
            default -> Kind.SAME_TYPE;
        };
        int width = enumeration || SHORT_TYPES.contains(base) ? SHORT_WIDTH
            : isAny(base, "varchar", "bpchar") && length > 0 && length <= 1000 ? 4 * length : 0;
        // The text of a time has no trailing zeros
        String group = base.startsWith("time") || base.equals("interval") ? name.replaceFirst("\\(\\d+\\)", "") : name;
        return new Type(name, kind, group, name, width, false, rule, enumeration ? KEEPS_UNKNOWN : getKeeps(base, rule));
    }

    @NotNull
    private Predicate<String> getKeeps(@NotNull String base, @NotNull String rule) {
        return switch (base) {
            case "int2" -> keepsIntegers(16);
            case "int4" -> keepsIntegers(32);
            case "int8" -> keepsIntegers(64);
            case "numeric" -> {
                Matcher matcher = NUMERIC.matcher(rule);
                yield rule.equals("numeric") ? KEEPS_ALL
                    : matcher.matches() ? keepsDecimals(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))) : KEEPS_UNKNOWN;
            }
            case "float4", "float8" -> KEEPS_ALL;
            case "text", "varchar" -> rule.equals("text") || rule.startsWith("character varying")
                ? keepsTexts(getArgument(rule, 0), false, unicode) : KEEPS_UNKNOWN;
            case "time", "timetz", "timestamp", "timestamptz" -> rule.startsWith("time") ? keepsFractions(getArgument(rule, 6)) : KEEPS_UNKNOWN;
            default -> KEEPS_UNKNOWN;
        };
    }

    @NotNull
    @Override
    Map<String, Writing> readWritings(@NotNull Reader reader) throws DBException {
        Map<String, Writing> writings = new HashMap<>();
        for (String[] row : reader.read("SELECT a.attname::text, ((a.attnotnull OR t.typnotnull) AND NOT a.atthasdef AND a.attidentity = ''"
            + " AND t.typdefault IS NULL)::text, (a.attidentity <> 'a')::text"
            + " FROM pg_catalog.pg_attribute a JOIN pg_catalog.pg_type t ON t.oid = a.atttypid"
            + " WHERE a.attrelid = to_regclass(" + SQLUndoText.quote(table.fullName) + ") AND a.attnum > 0 AND NOT a.attisdropped"
            + " AND a.attgenerated = ''")) {
            // INSERT says OVERRIDING SYSTEM VALUE
            writings.put(row[0], new Writing(SQLUndoTable.isTrue(row[1]), true, SQLUndoTable.isTrue(row[2])));
        }
        return writings;
    }

    @Override
    void begin(@NotNull DBCSession session, @NotNull Reader reader) throws DBException {
        setAutoCommit(session, false);
    }

    @Override
    int getFetchRows(@NotNull DBCSession session, @NotNull Reader reader, @NotNull List<Column> columns) throws DBException {
        long width = 0;
        StringBuilder sizes = new StringBuilder();
        for (Column column : columns) {
            width += SHORT_WIDTH + getType(column).width();
            if (getType(column).width() == 0) {
                // LEAST skips NULL and would give the greatest size for it
                sizes.append(sizes.isEmpty() ? "" : " + ").append("LEAST(COALESCE(").append(column.codec().size()).append(", 0), ")
                    .append(MAX_VALUE).append(")::bigint");
            }
        }
        if (!sizes.isEmpty()) {
            String size = SQLUndoTable.readRow(reader, "SELECT COALESCE(MAX(" + sizes + "), 0)::text FROM " + table.fullName + " t")[0];
            width += Long.parseLong(size);
        }
        return getFetchRows(width);
    }

    @Override
    int getMaxExpressions() {
        return 1600;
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
            case "text", "character varying", "character" -> unicode
                ? orderText("code points", "%s::text COLLATE \"C\"", column, CODE_POINTS) : null;
            case "uuid" -> orderText("text", "%s", column, Comparator.naturalOrder());
            case "date" -> orderText("date", "%s", column, Comparator.naturalOrder());
            // The precision stands inside the name
            case "timestamp without time zone", "timestamp" -> type.name().endsWith("without time zone")
                ? orderText("date", "%s", column, Comparator.naturalOrder()) : null;
            default -> null;
        };
    }
}
