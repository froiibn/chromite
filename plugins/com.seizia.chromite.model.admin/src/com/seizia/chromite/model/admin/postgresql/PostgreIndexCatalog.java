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
package com.seizia.chromite.model.admin.postgresql;

import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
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
import java.util.List;
import java.util.Map;

/**
 * Indexes of the current PostgreSQL database.
 *
 * 설계:
 * <ul>
 *     <li>{@code pg_get_indexdef}와 {@code pg_get_expr}는 {@code ACCESS EXCLUSIVE} 잠금이 끝날 때까지 기다리므로, 식이나 조건이 있는 인덱스에만,
 *     그 테이블이 그렇게 잠기지 않았을 때만({@link PostgreLockedRelations}) 부른다. 못 읽은 식은 어떤 식과도 같지 않다.
 *     {@code pg_relation_size}도 잠긴 인덱스에서 기다리므로 그런 인덱스의 크기는 비운다.</li>
 *     <li>파티션 테이블의 인덱스는 부모만 비교한다. 파티션의 인덱스는 따로 지울 수 없고, 읽기는 파티션에서 세어 부모의 카운터는 늘 0이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 * - 2026-12-27 잠긴 인덱스의 크기를 읽지 않음 (작업 900, docs/chromite/swing-admin-tools.md "DDL 잠금 뒤의 읽기")
 */
public final class PostgreIndexCatalog extends IndexCatalog {

    private static final String BTREE = "btree"; //$NON-NLS-1$
    // What can't be read while another session holds the table: made different from every other text
    private static final String LOCKED = "? "; //$NON-NLS-1$
    // pg_index.indoption
    private static final int OPTION_DESC = 1;
    private static final int OPTION_NULLS_FIRST = 2;

    private static final String INDEXES = " FROM pg_catalog.pg_index x" + //$NON-NLS-1$
        " JOIN pg_catalog.pg_class i ON i.oid = x.indexrelid" + //$NON-NLS-1$
        " JOIN pg_catalog.pg_class t ON t.oid = x.indrelid" + //$NON-NLS-1$
        " JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace"; //$NON-NLS-1$
    private static final String USER_TABLES = " WHERE n.nspname <> 'information_schema' AND n.nspname !~ '^pg_'"; //$NON-NLS-1$
    private static final String OF_SCHEMA = " AND n.nspname = ?"; //$NON-NLS-1$
    private static final String IS_LOCKED = "x.indrelid IN (SELECT k.relation FROM locked_relations k)"; //$NON-NLS-1$

    @NotNull
    private final PostgreDataSource dataSource;

    public PostgreIndexCatalog(@NotNull PostgreDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @NotNull
    @Override
    public List<IndexDefinition> readDefinitions(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        String condition = USER_TABLES + (schema == null ? "" : OF_SCHEMA);
        Object[] parameters = schema == null ? new Object[0] : new Object[] {schema};
        boolean partitioned = dataSource.isServerVersionAtLeast(10, 0);
        boolean covering = dataSource.isServerVersionAtLeast(11, 0);
        boolean nullsNotDistinct = dataSource.isServerVersionAtLeast(15, 0);

        // Names, collations and operator classes differ from the usual ones on few columns: only those are named
        Map<String, List<String[]>> columns = new HashMap<>();
        queries.query("WITH " + PostgreLockedRelations.CTE + "SELECT x.indexrelid, a.attnum," + //$NON-NLS-1$ //$NON-NLS-2$
            " CASE WHEN x.indkey[a.attnum - 1] <> 0 THEN ta.attname::text" + //$NON-NLS-1$
            " WHEN " + IS_LOCKED + " THEN NULL ELSE pg_catalog.pg_get_indexdef(x.indexrelid, a.attnum::int, true) END," + //$NON-NLS-1$ //$NON-NLS-2$
            " CASE WHEN co.oid IS NOT NULL AND co.oid <> COALESCE(ta.attcollation, 0) THEN co.collname::text END," + //$NON-NLS-1$
            " CASE WHEN NOT oc.opcdefault THEN oc.opcname::text END, x.indoption[a.attnum - 1]" + INDEXES + //$NON-NLS-1$
            " JOIN pg_catalog.pg_attribute a ON a.attrelid = x.indexrelid" + //$NON-NLS-1$
            " LEFT JOIN pg_catalog.pg_attribute ta ON ta.attrelid = x.indrelid AND ta.attnum = x.indkey[a.attnum - 1]" + //$NON-NLS-1$
            " LEFT JOIN pg_catalog.pg_collation co ON co.oid = x.indcollation[a.attnum - 1]" + //$NON-NLS-1$
            " LEFT JOIN pg_catalog.pg_opclass oc ON oc.oid = x.indclass[a.attnum - 1]" + //$NON-NLS-1$
            condition + " ORDER BY x.indexrelid, a.attnum", //$NON-NLS-1$
            rs -> columns.computeIfAbsent(rs.getString(1), id -> new ArrayList<>())
                .add(new String[] {rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6)}), parameters);

        ForeignKeys foreignKeys = new ForeignKeys();
        queries.query("SELECT c.conrelid, c.oid, a.attname::text FROM pg_catalog.pg_constraint c" + //$NON-NLS-1$
            " JOIN pg_catalog.pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey) WHERE c.contype = 'f'", //$NON-NLS-1$
            rs -> foreignKeys.add(rs.getString(1), rs.getString(2), rs.getString(3)));

        List<IndexDefinition> indexes = new ArrayList<>();
        queries.query("WITH " + PostgreLockedRelations.CTE + "SELECT x.indexrelid, x.indrelid, n.nspname, t.relname, i.relname, am.amname, x.indisunique," + //$NON-NLS-1$ //$NON-NLS-2$
            " CASE c.kind WHEN 1 THEN 'PRIMARY KEY' WHEN 2 THEN 'UNIQUE' WHEN 3 THEN 'EXCLUDE' WHEN 4 THEN 'FOREIGN KEY' END," + //$NON-NLS-1$
            " x.indisvalid, i.relkind = 'I', x.indpred IS NOT NULL," + //$NON-NLS-1$
            " CASE WHEN x.indpred IS NOT NULL AND NOT " + IS_LOCKED + " THEN pg_catalog.pg_get_expr(x.indpred, x.indrelid, true) END," + //$NON-NLS-1$ //$NON-NLS-2$
            (covering ? " x.indnkeyatts," : " x.indnatts,") + //$NON-NLS-1$ //$NON-NLS-2$
            (nullsNotDistinct ? " x.indnullsnotdistinct," : " false,") + //$NON-NLS-1$ //$NON-NLS-2$
            " x.indisreplident" + INDEXES + //$NON-NLS-1$
            " JOIN pg_catalog.pg_am am ON am.oid = i.relam" + //$NON-NLS-1$
            // Grouped once: pg_constraint has no index on conindid
            " LEFT JOIN (SELECT conindid, MIN(CASE contype WHEN 'p' THEN 1 WHEN 'u' THEN 2 WHEN 'x' THEN 3 WHEN 'f' THEN 4 END) AS kind" + //$NON-NLS-1$
            " FROM pg_catalog.pg_constraint WHERE conindid <> 0 GROUP BY conindid) c ON c.conindid = x.indexrelid" + condition + //$NON-NLS-1$
            (partitioned ? " AND NOT i.relispartition" : "") + //$NON-NLS-1$ //$NON-NLS-2$
            " ORDER BY n.nspname, t.relname, i.relname", rs -> { //$NON-NLS-1$
                String id = rs.getString(1);
                String tableId = rs.getString(2);
                boolean ordered = BTREE.equals(rs.getString(6));
                int keyCount = rs.getInt(13);
                List<Key> keys = new ArrayList<>();
                List<String> included = new ArrayList<>();
                for (String[] column : columns.getOrDefault(id, List.of())) {
                    if (keys.size() < keyCount) {
                        keys.add(new Key(column[0], ordered ? order(column[3]) : null, column[1], column[2], null));
                    } else {
                        included.add(column[0]);
                    }
                }
                String filter = rs.getString(12);
                indexes.add(new IndexDefinition(
                    id,
                    rs.getString(3),
                    rs.getString(4),
                    rs.getString(5),
                    rs.getString(6),
                    ordered,
                    false,
                    rs.getBoolean(7) ? rs.getBoolean(14) ? "UNIQUE NULLS NOT DISTINCT" : "UNIQUE" : null, //$NON-NLS-1$ //$NON-NLS-2$
                    rs.getString(8) != null ? rs.getString(8) : rs.getBoolean(15) ? "REPLICA IDENTITY" : null, //$NON-NLS-1$
                    foreignKeys.isSupportedBy(tableId, keys),
                    rs.getBoolean(9) ? State.NORMAL : State.INVALID,
                    !rs.getBoolean(10),
                    keys,
                    included,
                    rs.getBoolean(11) && filter == null ? LOCKED + id : filter,
                    null));
            }, parameters);
        return indexes;
    }

    @Nullable
    private static String order(@Nullable String option) {
        int bits = option == null ? 0 : Integer.parseInt(option);
        boolean desc = (bits & OPTION_DESC) != 0;
        boolean nullsFirst = (bits & OPTION_NULLS_FIRST) != 0;
        // The usual place of nulls: last, and first in a descending key
        if (desc) {
            return nullsFirst ? "DESC" : "DESC NULLS LAST"; //$NON-NLS-1$ //$NON-NLS-2$
        }
        return nullsFirst ? "NULLS FIRST" : null; //$NON-NLS-1$
    }

    @NotNull
    @Override
    public Map<String, IndexUsage> readUsage(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        boolean lastScan = dataSource.isServerVersionAtLeast(16, 0);
        Map<String, IndexUsage> usage = new HashMap<>();
        queries.query("WITH " + PostgreLockedRelations.CTE + "SELECT s.indexrelid, s.idx_scan," + //$NON-NLS-1$ //$NON-NLS-2$
            " CASE WHEN s.indexrelid NOT IN (SELECT k.relation FROM locked_relations k) THEN pg_catalog.pg_relation_size(s.indexrelid) END," + //$NON-NLS-1$
            (lastScan ? " s.last_idx_scan::text" : " NULL::text") + //$NON-NLS-1$ //$NON-NLS-2$
            " FROM pg_catalog.pg_stat_user_indexes s" + (schema == null ? "" : " WHERE s.schemaname = ?"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            rs -> usage.put(rs.getString(1), new IndexUsage(getLong(rs, 2), null, getLong(rs, 3), rs.getString(4), null)),
            schema == null ? new Object[0] : new Object[] {schema});
        return usage;
    }
}
