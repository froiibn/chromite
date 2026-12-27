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
package com.seizia.chromite.model.admin.mssql;

import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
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
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Indexes of the current SQL Server database.
 *
 * 설계: 카탈로그 뷰를 {@code NOLOCK}으로 읽는다. 커밋하지 않은 DDL이 있는 테이블에서 메타데이터 잠금을 기다리지 않게 하기 위해서다. 조건
 * ({@code filter_definition})과 카운터 뷰는 그래도 기다리므로 3초 뒤 그만둔다({@link #LOCK_TIMEOUT}). 조건은 따로 읽어, 못 읽으면 모르는 것(다른 어떤
 * 조건과도 다름)으로 두고 비교를 이어 간다. 카운터는 그런 대신이 없어 오류로 남긴다.
 * {@code sys.dm_db_index_usage_stats}는 메모리 최적화 테이블과 공간 인덱스를 세지 않으므로 그런 인덱스는 "읽기 0"이 아니라 "카운터 없음"이다.
 * 외래 키는 가리키는 쪽의 열로 시작하는 인덱스(부모 행을 지울 때 읽음)와 가리켜지는 고유 인덱스(지울 수 없음)를 모두 받치는 것으로 본다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 * - 2026-12-27 다른 세션의 DDL 잠금을 끝없이 기다리지 않음 (작업 900, docs/chromite/swing-admin-tools.md "DDL 잠금 뒤의 읽기")
 * - 2026-12-27 권한이 없어 못 읽은 조건을 "조건 없음"으로 보지 않음 (작업 898)
 */
public final class SQLServerIndexCatalog extends IndexCatalog {

    // sys.indexes.type
    private static final int CLUSTERED = 1;
    private static final int NONCLUSTERED = 2;
    private static final int CLUSTERED_COLUMNSTORE = 5;
    private static final int NONCLUSTERED_COLUMNSTORE = 6;

    private static final String TABLES = " JOIN sys.objects o WITH (NOLOCK) ON o.object_id = i.object_id AND o.type = 'U' AND o.is_ms_shipped = 0" + //$NON-NLS-1$
        " JOIN sys.schemas s WITH (NOLOCK) ON s.schema_id = o.schema_id"; //$NON-NLS-1$
    private static final String OF_SCHEMA = " AND s.name = ?"; //$NON-NLS-1$

    // SET in a dynamic batch lasts for that batch only
    private static final String LOCK_TIMEOUT = "EXEC sys.sp_executesql N'SET LOCK_TIMEOUT 3000; "; //$NON-NLS-1$
    private static final int LOCK_TIMEOUT_ERROR = 1222;
    // A condition that could not be read: made different from every other text
    private static final String LOCKED = "? "; //$NON-NLS-1$

    @NotNull
    private final SQLServerDataSource dataSource;

    public SQLServerIndexCatalog(@NotNull SQLServerDataSource dataSource) {
        this.dataSource = dataSource;
    }

    private static final class Columns {
        private final List<Key> keys = new ArrayList<>();
        private final List<String> included = new ArrayList<>();
    }

    @NotNull
    @Override
    public List<IndexDefinition> readDefinitions(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        String condition = schema == null ? "" : OF_SCHEMA;
        Object[] parameters = schema == null ? new Object[0] : new Object[] {schema};

        Map<String, Columns> columns = new HashMap<>();
        queries.query("SELECT i.object_id, i.index_id, c.name, ic.is_descending_key, ic.is_included_column, ic.key_ordinal" + //$NON-NLS-1$
            " FROM sys.indexes i WITH (NOLOCK)" + TABLES + //$NON-NLS-1$
            " JOIN sys.index_columns ic WITH (NOLOCK) ON ic.object_id = i.object_id AND ic.index_id = i.index_id" + //$NON-NLS-1$
            " JOIN sys.columns c WITH (NOLOCK) ON c.object_id = ic.object_id AND c.column_id = ic.column_id" + //$NON-NLS-1$
            " WHERE i.index_id > 0" + condition + //$NON-NLS-1$
            " ORDER BY i.object_id, i.index_id, ic.key_ordinal, ic.index_column_id", rs -> { //$NON-NLS-1$
                Columns index = columns.computeIfAbsent(id(rs.getLong(1), rs.getInt(2)), id -> new Columns());
                String name = rs.getString(3);
                if (rs.getInt(6) > 0) {
                    index.keys.add(new Key(name, rs.getBoolean(4) ? "DESC" : null, null, null, null)); //$NON-NLS-1$
                } else if (rs.getBoolean(5)) {
                    // Neither a key nor included: a partitioning column the server added
                    index.included.add(name);
                }
            }, parameters);

        ForeignKeys foreignKeys = new ForeignKeys();
        Set<String> referenced = new HashSet<>();
        queries.query("SELECT fk.parent_object_id, fk.object_id, c.name, fk.referenced_object_id, fk.key_index_id" + //$NON-NLS-1$
            " FROM sys.foreign_keys fk WITH (NOLOCK)" + //$NON-NLS-1$
            " JOIN sys.foreign_key_columns fc WITH (NOLOCK) ON fc.constraint_object_id = fk.object_id" + //$NON-NLS-1$
            " JOIN sys.columns c WITH (NOLOCK) ON c.object_id = fc.parent_object_id AND c.column_id = fc.parent_column_id", rs -> { //$NON-NLS-1$
                foreignKeys.add(rs.getString(1), rs.getString(2), rs.getString(3));
                referenced.add(id(rs.getLong(4), rs.getInt(5)));
            });

        Map<String, String> filters = readFilters(queries);
        List<IndexDefinition> indexes = new ArrayList<>();
        queries.query("SELECT i.object_id, i.index_id, s.name, o.name, i.name, i.type, i.type_desc, i.is_unique, i.ignore_dup_key," + //$NON-NLS-1$
            " i.is_primary_key, i.is_unique_constraint, i.is_disabled, i.has_filter, ds.name, ds.type," + //$NON-NLS-1$
            // SQL Server 2014+
            (dataSource.isServerVersionAtLeast(12, 0) ? " t.is_memory_optimized" : " CAST(0 AS bit)") + //$NON-NLS-1$ //$NON-NLS-2$
            " FROM sys.indexes i WITH (NOLOCK)" + TABLES + //$NON-NLS-1$
            " JOIN sys.tables t WITH (NOLOCK) ON t.object_id = i.object_id" + //$NON-NLS-1$
            " LEFT JOIN sys.data_spaces ds WITH (NOLOCK) ON ds.data_space_id = i.data_space_id" + //$NON-NLS-1$
            " WHERE i.index_id > 0 AND i.is_hypothetical = 0 AND i.name IS NOT NULL" + condition + //$NON-NLS-1$
            " ORDER BY s.name, o.name, i.index_id", rs -> { //$NON-NLS-1$
                String tableId = rs.getString(1);
                String id = id(rs.getLong(1), rs.getInt(2));
                int type = rs.getInt(6);
                Columns index = columns.getOrDefault(id, new Columns());
                indexes.add(new IndexDefinition(
                    id,
                    rs.getString(3),
                    rs.getString(4),
                    rs.getString(5),
                    rs.getString(7),
                    type == CLUSTERED || type == NONCLUSTERED,
                    type == CLUSTERED || type == CLUSTERED_COLUMNSTORE,
                    rs.getBoolean(8) ? rs.getBoolean(9) ? "UNIQUE, IGNORE_DUP_KEY" : "UNIQUE" : null, //$NON-NLS-1$ //$NON-NLS-2$
                    rs.getBoolean(10) ? "PRIMARY KEY" //$NON-NLS-1$
                        : rs.getBoolean(11) ? "UNIQUE" //$NON-NLS-1$
                        : referenced.contains(id) ? "FOREIGN KEY" : null, //$NON-NLS-1$
                    referenced.contains(id) || foreignKeys.isSupportedBy(tableId, index.keys),
                    rs.getBoolean(12) ? State.DISABLED : State.NORMAL,
                    (type == NONCLUSTERED || type == NONCLUSTERED_COLUMNSTORE) && !rs.getBoolean(16),
                    index.keys,
                    index.included,
                    rs.getBoolean(13) ? filters.getOrDefault(id, LOCKED + id) : null,
                    "PS".equals(rs.getString(15)) ? rs.getString(14) : null)); //$NON-NLS-1$
            }, parameters);
        return indexes;
    }

    /**
     * The conditions of the filtered indexes, or none of them while another session changes the table of one.
     */
    @NotNull
    private static Map<String, String> readFilters(@NotNull Queries queries) throws SQLException {
        Map<String, String> filters = new HashMap<>();
        try {
            queries.query(LOCK_TIMEOUT + "SELECT object_id, index_id, filter_definition FROM sys.indexes WITH (NOLOCK) WHERE has_filter = 1'", //$NON-NLS-1$
                rs -> {
                    String filter = rs.getString(3);
                    // Null: this login may not read it (VIEW DEFINITION)
                    if (filter != null) {
                        filters.put(id(rs.getLong(1), rs.getInt(2)), filter);
                    }
                });
        } catch (SQLException e) {
            if (e.getErrorCode() != LOCK_TIMEOUT_ERROR) {
                throw e;
            }
        }
        return filters;
    }

    @NotNull
    @Override
    public Map<String, IndexUsage> readUsage(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        // The first query needs the right to the counters: without it nothing may look like an index nobody read
        Map<String, long[]> counters = new HashMap<>();
        queries.query(LOCK_TIMEOUT + "SELECT object_id, index_id, user_seeks + user_scans + user_lookups, user_updates" + //$NON-NLS-1$
            " FROM sys.dm_db_index_usage_stats WHERE database_id = DB_ID()'", //$NON-NLS-1$
            rs -> counters.put(id(rs.getLong(1), rs.getInt(2)), new long[] {rs.getLong(3), rs.getLong(4)}));
        // An index without a row in the view was not used since the counters started: zero, not unknown
        Map<String, IndexUsage> usage = new HashMap<>();
        queries.query(LOCK_TIMEOUT + "SELECT object_id, index_id, SUM(used_page_count) * 8192" + //$NON-NLS-1$
            " FROM sys.dm_db_partition_stats GROUP BY object_id, index_id'", rs -> { //$NON-NLS-1$
                String id = id(rs.getLong(1), rs.getInt(2));
                long[] counted = counters.getOrDefault(id, new long[2]);
                usage.put(id, new IndexUsage(counted[0], counted[1], rs.getLong(3), null, null));
            });
        return usage;
    }

    @NotNull
    private static String id(long objectId, int indexId) {
        return objectId + "." + indexId; //$NON-NLS-1$
    }
}
