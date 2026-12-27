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
package com.seizia.chromite.model.admin.oracle;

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
import java.util.Locale;
import java.util.Map;

/**
 * Indexes on the tables of an Oracle schema.
 *
 * 설계:
 * <ul>
 *     <li>고유하지 않은 인덱스도 제약 조건을 지킬 수 있으므로(미룰 수 있는 제약 조건) 고유성이 아니라 {@code ALL_CONSTRAINTS}의 인덱스 이름을 본다.</li>
 *     <li>내림차순 열과 식은 {@code ALL_IND_COLUMNS}에 숨은 열 이름으로 나오므로 {@code ALL_IND_EXPRESSIONS}의 글로 바꾼다. 그 글은 LONG이라 SQL로
 *     비교할 수 없고, 다른 열보다 먼저 읽어야 한다.</li>
 *     <li>읽기는 {@code DBA_INDEX_USAGE}(12.2+, 팩 필요 없음)의 것이다. 표본이고 15분쯤마다 적으므로, 공유 풀의 계획이 쓰는지도 함께 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 * - 2026-12-27 소문자가 든 이름의 스키마도 읽음 (작업 898, docs/chromite/performance-report.md)
 */
public final class OracleIndexCatalog extends IndexCatalog {

    private static final String NORMAL = "NORMAL"; //$NON-NLS-1$
    private static final String FUNCTION_BASED = "FUNCTION-BASED "; //$NON-NLS-1$
    private static final String IOT = "IOT - TOP"; //$NON-NLS-1$
    private static final String OF_SCHEMA = " = NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'))"; //$NON-NLS-1$

    // A name typed without quotes means the one in upper case, unless a user has the name as it is
    @Nullable
    private static String findSchema(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        if (schema == null) {
            return null;
        }
        List<String> names = new ArrayList<>();
        queries.query("SELECT username FROM all_users WHERE username = ?", rs -> names.add(rs.getString(1)), schema); //$NON-NLS-1$
        return names.isEmpty() ? schema.toUpperCase(Locale.ENGLISH) : schema;
    }

    @NotNull
    @Override
    public List<IndexDefinition> readDefinitions(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        schema = findSchema(queries, schema);
        Map<String, String> expressions = new HashMap<>();
        queries.query("SELECT column_expression, index_owner, index_name, column_position FROM all_ind_expressions" + //$NON-NLS-1$
            " WHERE table_owner" + OF_SCHEMA, rs -> { //$NON-NLS-1$
                String expression = rs.getString(1);
                expressions.put(id(rs.getString(2), rs.getString(3)) + '\0' + rs.getInt(4), expression);
            }, schema);

        Map<String, List<Key>> keys = new HashMap<>();
        queries.query("SELECT index_owner, index_name, column_name, column_position, descend FROM all_ind_columns" + //$NON-NLS-1$
            " WHERE table_owner" + OF_SCHEMA + " ORDER BY index_owner, index_name, column_position", rs -> { //$NON-NLS-1$ //$NON-NLS-2$
                String id = id(rs.getString(1), rs.getString(2));
                String expression = expressions.get(id + '\0' + rs.getInt(4));
                keys.computeIfAbsent(id, index -> new ArrayList<>()).add(new Key(
                    expression == null ? rs.getString(3) : unquote(expression),
                    "DESC".equals(rs.getString(5)) ? "DESC" : null, null, null, null)); //$NON-NLS-1$ //$NON-NLS-2$
            }, schema);

        Map<String, String> constraints = new HashMap<>();
        queries.query("SELECT NVL(index_owner, owner), index_name, constraint_type FROM all_constraints" + //$NON-NLS-1$
            " WHERE owner" + OF_SCHEMA + " AND constraint_type IN ('P', 'U') AND index_name IS NOT NULL", //$NON-NLS-1$ //$NON-NLS-2$
            rs -> constraints.merge(id(rs.getString(1), rs.getString(2)), "P".equals(rs.getString(3)) ? "PRIMARY KEY" : "UNIQUE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                (one, other) -> one.length() > other.length() ? one : other), schema);

        ForeignKeys foreignKeys = new ForeignKeys();
        queries.query("SELECT cc.table_name, cc.constraint_name, cc.column_name FROM all_constraints c" + //$NON-NLS-1$
            " JOIN all_cons_columns cc ON cc.owner = c.owner AND cc.constraint_name = c.constraint_name" + //$NON-NLS-1$
            " WHERE c.constraint_type = 'R' AND c.owner" + OF_SCHEMA, //$NON-NLS-1$
            rs -> foreignKeys.add(rs.getString(1), rs.getString(2), rs.getString(3)), schema);

        List<IndexDefinition> indexes = new ArrayList<>();
        queries.query("SELECT owner, index_name, table_owner, table_name, index_type, uniqueness, visibility, status, partitioned" + //$NON-NLS-1$
            " FROM all_indexes WHERE table_owner" + OF_SCHEMA + //$NON-NLS-1$
            " AND index_type <> 'LOB' AND dropped = 'NO' ORDER BY table_name, index_name", rs -> { //$NON-NLS-1$
                String id = id(rs.getString(1), rs.getString(2));
                String type = rs.getString(5);
                // A B-tree with an expression among its keys is the same kind of index
                String kind = type.startsWith(FUNCTION_BASED) ? type.substring(FUNCTION_BASED.length()) : type;
                List<Key> indexKeys = keys.getOrDefault(id, List.of());
                indexes.add(new IndexDefinition(
                    id,
                    rs.getString(3),
                    rs.getString(4),
                    rs.getString(1).equals(rs.getString(3)) ? rs.getString(2) : rs.getString(1) + "." + rs.getString(2), //$NON-NLS-1$
                    kind,
                    NORMAL.equals(kind),
                    IOT.equals(kind),
                    "UNIQUE".equals(rs.getString(6)) ? "UNIQUE" : null, //$NON-NLS-1$ //$NON-NLS-2$
                    constraints.get(id),
                    foreignKeys.isSupportedBy(rs.getString(4), indexKeys),
                    "UNUSABLE".equals(rs.getString(8)) ? State.DISABLED //$NON-NLS-1$
                        : "INVISIBLE".equals(rs.getString(7)) ? State.INVISIBLE : State.NORMAL, //$NON-NLS-1$
                    kind.startsWith(NORMAL) || kind.startsWith("BITMAP"), //$NON-NLS-1$
                    indexKeys,
                    List.of(),
                    null,
                    "YES".equals(rs.getString(9)) ? "PARTITIONED" : null)); //$NON-NLS-1$ //$NON-NLS-2$
            }, schema);
        return indexes;
    }

    // "NAME" of a descending column, as ALL_IND_COLUMNS writes the names of the others
    @NotNull
    private static String unquote(@NotNull String expression) {
        String name = expression.length() > 2 && expression.startsWith("\"") && expression.endsWith("\"") //$NON-NLS-1$ //$NON-NLS-2$
            ? expression.substring(1, expression.length() - 1) : expression;
        return name.indexOf('"') < 0 ? name : expression;
    }

    @NotNull
    @Override
    public Map<String, IndexUsage> readUsage(@NotNull Queries queries, @Nullable String schema) throws SQLException {
        schema = findSchema(queries, schema);
        Map<String, Long> sizes = new HashMap<>();
        queries.query("SELECT owner, segment_name, SUM(bytes) FROM dba_segments" + //$NON-NLS-1$
            " WHERE segment_type LIKE 'INDEX%' GROUP BY owner, segment_name", //$NON-NLS-1$
            rs -> sizes.put(id(rs.getString(1), rs.getString(2)), rs.getLong(3)));
        Map<String, IndexUsage> usage = new HashMap<>();
        queries.query("SELECT i.owner, i.index_name, NVL(u.total_access_count, 0), TO_CHAR(u.last_used, 'YYYY-MM-DD HH24:MI:SS')," + //$NON-NLS-1$
            " CASE WHEN p.object_name IS NULL THEN 0 ELSE 1 END" + //$NON-NLS-1$
            " FROM all_indexes i LEFT JOIN dba_index_usage u ON u.owner = i.owner AND u.name = i.index_name" + //$NON-NLS-1$
            " LEFT JOIN (SELECT DISTINCT object_owner, object_name FROM v$sql_plan WHERE object_type LIKE 'INDEX%') p" + //$NON-NLS-1$
            " ON p.object_owner = i.owner AND p.object_name = i.index_name" + //$NON-NLS-1$
            " WHERE i.table_owner" + OF_SCHEMA, rs -> { //$NON-NLS-1$
                String id = id(rs.getString(1), rs.getString(2));
                usage.put(id, new IndexUsage(rs.getLong(3), null, sizes.get(id), rs.getString(4), rs.getInt(5) != 0));
            }, schema);
        return usage;
    }

    @NotNull
    private static String id(@NotNull String owner, @NotNull String index) {
        return owner + '\0' + index;
    }
}
