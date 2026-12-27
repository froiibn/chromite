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
package com.seizia.chromite.model.admin.mysql;

import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.model.admin.indexes.IndexCatalog;
import com.seizia.chromite.model.admin.indexes.IndexDefinition;
import com.seizia.chromite.model.admin.indexes.IndexDefinition.Key;
import com.seizia.chromite.model.admin.indexes.IndexDefinition.State;
import com.seizia.chromite.model.admin.indexes.IndexUsage;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Indexes of a MySQL or MariaDB database.
 *
 * 설계:
 * <ul>
 *     <li>InnoDB는 외래 키의 두 쪽 모두에 그 열로 시작하는 인덱스를 요구하므로(없으면 지울 때 오류 1553) 가리키는 열과 가리켜지는 열을 모두 본다.</li>
 *     <li>{@code performance_schema}에 행이 없는 인덱스는 "읽기 0"이 아니라 "카운터 없음"이다. 서버는 연 적이 있는 테이블의 인덱스만 센다.
 *     {@code MATCH … AGAINST}가 읽은 전문 검색 인덱스도 세지 않는다(MySQL 8.4에서 확인).</li>
 *     <li>{@code information_schema.STATISTICS}의 열은 버전이 아니라 서버에 묻는다. {@code EXPRESSION}은 MySQL 8.0.13부터, {@code IGNORED}는
 *     MariaDB 10.6부터 있고, TiDB는 8.0.11이라고 답하면서 {@code EXPRESSION}이 있다.</li>
 *     <li>쓰기 카운터는 쓰지 않는다. 서버는 보조 인덱스를 고친 일을 그 인덱스에 세지 않는다(INSERT는 인덱스 이름이 없는 행에 센다).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 */
public final class MySQLIndexCatalog extends IndexCatalog {

    private static final String PRIMARY = "PRIMARY"; //$NON-NLS-1$
    private static final String BTREE = "BTREE"; //$NON-NLS-1$
    private static final String FULLTEXT = "FULLTEXT"; //$NON-NLS-1$

    @NotNull
    private final MySQLDataSource dataSource;

    public MySQLIndexCatalog(@NotNull MySQLDataSource dataSource) {
        this.dataSource = dataSource;
    }

    private record Row(@NotNull String schema, @NotNull String table, @NotNull String index, boolean unique, @NotNull String type, boolean visible) {
    }

    @NotNull
    @Override
    public List<IndexDefinition> readDefinitions(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        Set<String> columns = new HashSet<>();
        queries.query("SELECT COLUMN_NAME FROM information_schema.COLUMNS" + //$NON-NLS-1$
            " WHERE TABLE_SCHEMA IN ('information_schema', 'INFORMATION_SCHEMA') AND TABLE_NAME = 'STATISTICS'", //$NON-NLS-1$
            rs -> columns.add(rs.getString(1).toUpperCase(Locale.ENGLISH)));
        boolean expressions = columns.contains("EXPRESSION"); //$NON-NLS-1$
        String visible = columns.contains("IS_VISIBLE") ? "IS_VISIBLE = 'YES'" //$NON-NLS-1$ //$NON-NLS-2$
            : columns.contains("IGNORED") ? "IGNORED = 'NO'" : "1"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

        ForeignKeys foreignKeys = new ForeignKeys();
        queries.query("SELECT CONSTRAINT_SCHEMA, CONSTRAINT_NAME, TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME," + //$NON-NLS-1$
            " REFERENCED_TABLE_SCHEMA, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE" + //$NON-NLS-1$
            " WHERE REFERENCED_TABLE_NAME IS NOT NULL" + //$NON-NLS-1$
            " AND (TABLE_SCHEMA = COALESCE(?, DATABASE()) OR REFERENCED_TABLE_SCHEMA = COALESCE(?, DATABASE()))", rs -> { //$NON-NLS-1$
                // A constraint name is unique in its schema (MySQL) or its table (MariaDB)
                String name = rs.getString(1) + "." + rs.getString(4) + "." + rs.getString(2); //$NON-NLS-1$ //$NON-NLS-2$
                foreignKeys.add(tableId(rs.getString(3), rs.getString(4)), name, rs.getString(5));
                foreignKeys.add(tableId(rs.getString(6), rs.getString(7)), name + " (referenced)", rs.getString(8)); //$NON-NLS-1$
            }, schema, schema);

        Map<Row, List<Key>> rows = new LinkedHashMap<>();
        queries.query("SELECT TABLE_SCHEMA, TABLE_NAME, INDEX_NAME, NON_UNIQUE, INDEX_TYPE, " + visible + "," + //$NON-NLS-1$ //$NON-NLS-2$
            (expressions ? " COALESCE(COLUMN_NAME, EXPRESSION)," : " COLUMN_NAME,") + " COLLATION, SUB_PART" + //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            " FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = COALESCE(?, DATABASE())" + //$NON-NLS-1$
            " ORDER BY TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX", rs -> { //$NON-NLS-1$
                Row row = new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) == 0, rs.getString(5), rs.getInt(6) != 0);
                Long prefix = getLong(rs, 9);
                rows.computeIfAbsent(row, index -> new ArrayList<>()).add(new Key(rs.getString(7),
                    "D".equals(rs.getString(8)) ? "DESC" : null, null, null, prefix == null ? null : prefix.intValue())); //$NON-NLS-1$ //$NON-NLS-2$
            }, schema);

        List<IndexDefinition> indexes = new ArrayList<>();
        rows.forEach((row, keys) -> indexes.add(new IndexDefinition(
            id(row.schema, row.table, row.index),
            row.schema,
            row.table,
            row.index,
            row.type,
            BTREE.equals(row.type),
            false,
            row.unique ? "UNIQUE" : null, //$NON-NLS-1$
            PRIMARY.equals(row.index) ? "PRIMARY KEY" : null, //$NON-NLS-1$
            foreignKeys.isSupportedBy(tableId(row.schema, row.table), keys),
            row.visible ? State.NORMAL : State.INVISIBLE,
            !FULLTEXT.equals(row.type),
            keys,
            List.of(),
            null,
            null)));
        return indexes;
    }

    @NotNull
    @Override
    public Map<String, IndexUsage> readUsage(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        Map<String, IndexUsage> usage = new HashMap<>();
        queries.query("SELECT OBJECT_SCHEMA, OBJECT_NAME, INDEX_NAME, COUNT_READ" + //$NON-NLS-1$
            " FROM performance_schema.table_io_waits_summary_by_index_usage" + //$NON-NLS-1$
            " WHERE INDEX_NAME IS NOT NULL AND OBJECT_SCHEMA = COALESCE(?, DATABASE())", //$NON-NLS-1$
            rs -> usage.put(id(rs.getString(1), rs.getString(2), rs.getString(3)), new IndexUsage(rs.getLong(4), null, null, null, null)),
            schema);
        return usage;
    }

    @NotNull
    private static String tableId(@NotNull String schema, @NotNull String table) {
        return schema + '\0' + table;
    }

    @NotNull
    private static String id(@NotNull String schema, @NotNull String table, @NotNull String index) {
        return tableId(schema, table) + '\0' + index;
    }
}
