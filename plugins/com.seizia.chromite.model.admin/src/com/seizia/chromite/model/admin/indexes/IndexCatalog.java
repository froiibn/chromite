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
package com.seizia.chromite.model.admin.indexes;

import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.mysql.model.MySQLDataSource;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.admin.indexes.IndexDefinition.Key;
import com.seizia.chromite.model.admin.mssql.SQLServerIndexCatalog;
import com.seizia.chromite.model.admin.mysql.MySQLIndexCatalog;
import com.seizia.chromite.model.admin.oracle.OracleIndexCatalog;
import com.seizia.chromite.model.admin.postgresql.PostgreIndexCatalog;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the indexes of a database and their counters.
 *
 * 설계:
 * <ul>
 *     <li>카탈로그를 이어 붙이기만 하는 짧은 질의 몇 개로 읽고 비교는 {@link IndexComparison}이 한다. 인덱스 4,500개에서 SQL로 비교하면 수 초에서
 *     수십 초가 걸리고, 그대로 읽으면 1초가 안 된다.</li>
 *     <li>다른 세션의 DDL 잠금에 걸리는 함수({@code OBJECT_NAME}, {@code pg_get_indexdef})를 쓰지 않는다. 식을 읽는 데 필요하면 잠기지 않은
 *     테이블에만 부른다.</li>
 *     <li>질의를 돌리는 것은 부르는 쪽이다({@link Queries}): Agent는 자기 실행기(취소, 기록)로, 화면은 자기 세션으로 돌린다.</li>
 *     <li>카운터는 정의와 따로 읽는다. 카운터를 읽을 권한이 없거나 꺼져 있어도 겹치는 인덱스는 찾을 수 있다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 */
public abstract class IndexCatalog {

    /**
     * Runs the queries of a catalog.
     */
    @FunctionalInterface
    public interface Queries {
        /**
         * Runs a query and gives every row to the reader.
         */
        void query(@NotNull String sql, @NotNull RowReader reader, @NotNull Object... parameters) throws SQLException;
    }

    @FunctionalInterface
    public interface RowReader {
        void read(@NotNull ResultSet resultSet) throws SQLException;
    }

    /**
     * The catalog of a connected data source.
     *
     * @return null if the database is not supported
     */
    @Nullable
    public static IndexCatalog forDataSource(@NotNull DBPDataSource dataSource) {
        if (dataSource instanceof SQLServerDataSource sqlServer) {
            return new SQLServerIndexCatalog(sqlServer);
        }
        if (dataSource instanceof PostgreDataSource postgre) {
            return new PostgreIndexCatalog(postgre);
        }
        if (dataSource instanceof MySQLDataSource mysql) {
            return new MySQLIndexCatalog(mysql);
        }
        if (dataSource instanceof OracleDataSource) {
            return new OracleIndexCatalog();
        }
        return null;
    }

    /**
     * Reads the indexes of the user tables.
     *
     * @param schema one schema (MySQL: database), or null: all of the database (MySQL, Oracle: the current one)
     */
    @NotNull
    public abstract List<IndexDefinition> readDefinitions(@NotNull Queries queries, @Nullable String schema) throws SQLException;

    /**
     * Reads the counters of the same indexes, by {@link IndexDefinition#id()}. An index without an entry has no counter.
     */
    @NotNull
    public abstract Map<String, IndexUsage> readUsage(@NotNull Queries queries, @Nullable String schema) throws SQLException;

    /**
     * Columns of the foreign keys by table: an index that starts with all columns of one, in any order, supports it.
     */
    protected static final class ForeignKeys {
        private final Map<String, Map<String, Set<String>>> columns = new HashMap<>();

        public ForeignKeys() {
        }

        public void add(@NotNull String table, @NotNull String foreignKey, @NotNull String column) {
            columns.computeIfAbsent(table, name -> new HashMap<>()).computeIfAbsent(foreignKey, name -> new HashSet<>()).add(column);
        }

        public boolean isSupportedBy(@NotNull String table, @NotNull List<Key> keys) {
            Collection<Set<String>> tableKeys = columns.getOrDefault(table, Map.of()).values();
            for (Set<String> foreignKey : tableKeys) {
                if (keys.size() >= foreignKey.size()) {
                    Set<String> start = new HashSet<>();
                    for (Key key : keys.subList(0, foreignKey.size())) {
                        start.add(key.text());
                    }
                    if (start.equals(foreignKey)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    @Nullable
    protected static Long getLong(@NotNull ResultSet resultSet, int column) throws SQLException {
        long value = resultSet.getLong(column);
        return resultSet.wasNull() ? null : value;
    }
}
