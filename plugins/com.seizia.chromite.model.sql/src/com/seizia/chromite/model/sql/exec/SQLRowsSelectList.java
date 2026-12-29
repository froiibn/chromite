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

import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.sql.SQLDialect;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The select list of the rows that {@link SQLAffectedRowsPreview} shows: the columns of the table, with the server leaving out
 * the values that are too large.
 *
 * 설계:
 * <ul>
 *     <li>드라이버는 행을 읽을 때 큰 글을 통째로 메모리에 올린다. 60MB 글이 든 열 행이면 힙이 모자란다. 그래서 서버가 값의 크기를 보고 큰 값
 *     대신 NULL과 크기를 보낸다({@link #sizedColumns}). 크기를 먼저 묻고 행을 따로 읽으면 그사이 다른 행이 올 수 있어 한 SELECT에 넣는다.</li>
 *     <li>크기가 정해진 형식은 그대로 읽고, 그런 열뿐인 테이블은 {@code *}로 읽는다. 값의 모양이 전과 같다.</li>
 *     <li>SQL Server의 {@code SET TEXTSIZE}는 긴 값을 말없이 자른다. 그보다 긴 값도 큰 값으로 본다.</li>
 *     <li>Oracle의 LOB은 드라이버가 위치만 읽으므로 두고, {@code LONG}은 크기를 물을 식이 없어 늘 뺀다.</li>
 *     <li>크기를 묻는 식을 확인한 방언만 안다. 나머지는 {@code *}로 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: 큰 값이 든 행의 미리 보기가 힙을 다 썼다 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-29 따옴표로 시작하고 끝나는 열 이름도 다시 쌈. 다른 열을 읽었다 (작업 869 PR 2)
 *
 * @param text         the select list
 * @param sizedColumns the columns (from 0) whose large values are left out. After the columns of the table the SELECT has one
 *                     more column for each of them, in this order: the size in bytes of a value left out, {@link #NO_SIZE} when
 *                     it is not known, NULL for a value that was read
 */
record SQLRowsSelectList(@NotNull String text, @NotNull List<Integer> sizedColumns) {

    /**
     * All columns as they are.
     */
    static final SQLRowsSelectList ALL = new SQLRowsSelectList("*", List.of());

    static final long NO_SIZE = 0;

    // Bytes of one value, and of all values of the rows shown
    private static final long MAX_VALUE_SIZE = 1024 * 1024;
    private static final long MAX_SIZE = 20 * MAX_VALUE_SIZE;

    // Characters or bytes of the longest value of a type that has a length. MySQL: TEXT and BLOB
    private static final int MAX_LENGTH = 8000;
    private static final int MAX_LENGTH_MYSQL = 65535;

    private static final Set<String> TEXT_TYPES_POSTGRESQL = Set.of("text", "varchar", "bpchar", "bytea");

    static boolean isSupported(@NotNull SQLDialect dialect) {
        return switch (dialect.getDialectId()) {
            case "sqlserver", "postgresql", "oracle", "mysql", "sqlite" -> true;
            default -> false;
        };
    }

    /**
     * @param attributes  the columns of {@code SELECT *}
     * @param maxTextSize bytes that the session sends of a value at most
     */
    @NotNull
    static SQLRowsSelectList create(
        @NotNull SQLDialect dialect,
        @NotNull List<? extends DBCAttributeMetaData> attributes,
        long maxTextSize
    ) {
        List<String> names = new ArrayList<>();
        List<String> sizes = new ArrayList<>();
        List<Integer> sizedColumns = new ArrayList<>();
        for (DBCAttributeMetaData attribute : attributes) {
            // In quotes always. Those that the server gives are part of the name
            String name = dialect.isQuotedIdentifier(attribute.getName())
                ? dialect.getQuotedObjectName(attribute.getName())
                : dialect.getQuotedIdentifier(attribute.getName(), true, true);
            String size = getSize(dialect.getDialectId(), attribute, name);
            if (size != null) {
                sizedColumns.add(names.size());
            }
            names.add(name);
            sizes.add(size);
        }
        if (sizedColumns.isEmpty()) {
            return ALL;
        }
        long limit = Math.min(maxTextSize,
            Math.min(MAX_VALUE_SIZE, MAX_SIZE / SQLAffectedRowsPreview.MAX_ROWS / sizedColumns.size()));
        List<String> expressions = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            String size = sizes.get(i);
            expressions.add(size == null ? names.get(i)
                : (size.isEmpty() ? "NULL" : "CASE WHEN " + size + " <= " + limit + " THEN " + names.get(i) + " END")
                    + " AS " + names.get(i));
        }
        for (int column : sizedColumns) {
            String size = sizes.get(column);
            expressions.add("CASE WHEN " + (size.isEmpty()
                ? names.get(column) + " IS NOT NULL THEN " + NO_SIZE
                : size + " > " + limit + " THEN " + size) + " END");
        }
        return new SQLRowsSelectList(String.join(", ", expressions), sizedColumns);
    }

    // The size of a value in bytes, empty when the server can't tell it, null when the type has a small limit
    @Nullable
    private static String getSize(@NotNull String dialectId, @NotNull DBCAttributeMetaData attribute, @NotNull String name) {
        String type = attribute.getTypeName().toLowerCase(Locale.ENGLISH);
        if (dialectId.equals("oracle")) {
            return switch (type) {
                case "long", "long raw" -> "";
                case "xmltype", "sys.xmltype" -> "DBMS_LOB.GETLENGTH(XMLSERIALIZE(CONTENT " + name + " AS CLOB))";
                case "json" -> "DBMS_LOB.GETLENGTH(JSON_SERIALIZE(" + name + " RETURNING CLOB))";
                default -> null;
            };
        }
        boolean sqlite = dialectId.equals("sqlite");
        switch (attribute.getDataKind()) {
            case BOOLEAN, DATETIME, ROWID:
                return null;
            case NUMERIC:
                if (!sqlite) {
                    return null;
                }
                break;
            default:
                break;
        }
        if (sqlite) {
            // Neither the declared type nor its length binds a value
            return "LENGTH(CAST(" + name + " AS BLOB))";
        }
        long length = attribute.getMaxLength();
        if (length > 0 && length <= (dialectId.equals("mysql") ? MAX_LENGTH_MYSQL : MAX_LENGTH)) {
            return null;
        }
        return switch (dialectId) {
            case "sqlserver" -> "DATALENGTH(" + name + ")";
            case "mysql" -> "LENGTH(" + name + ")";
            // The stored size first: a value too large to become a text at all would be an error
            default -> TEXT_TYPES_POSTGRESQL.contains(type)
                ? "octet_length(" + name + ")"
                : "CASE WHEN pg_column_size(" + name + ") > " + MAX_VALUE_SIZE + " THEN pg_column_size(" + name
                    + ") ELSE octet_length(" + name + "::text) END";
        };
    }
}
