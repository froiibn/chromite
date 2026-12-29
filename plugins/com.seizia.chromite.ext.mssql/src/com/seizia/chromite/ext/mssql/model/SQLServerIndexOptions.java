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
package com.seizia.chromite.ext.mssql.model;

import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The options of an index, or of a table's heap (index id 0), that differ from the server's defaults, as {@code WITH ( … )}
 * writes them.
 *
 * 설계: 기본값과 다른 옵션만 가진다. 키와 테이블의 글은 그런 옵션이 있을 때만 {@code WITH}를 쓰므로 대부분의 DDL이 그대로이고, 스키마 비교는 이 목록을 그대로
 * 견준다. 채움 비율 0과 100은 서버에서 같은 뜻이라 둘 다 없는 것으로 본다. 테이블의 모든 인덱스를 한 번에 읽어 테이블이 새로 고칠 때까지 든다
 * ({@link SQLServerTableBase#getIndexOptions}): 인덱스마다 읽으면 테이블 DDL과 비교의 질의가 인덱스 수만큼 는다. 여러 테이블의 것을 물으면 스키마의 것을
 * 한 번에 읽는다({@link SQLServerSchema#readIndexOptions}). 카탈로그의 모든 열을 읽는 것은 옛 서버에 없는
 * 열이 있기 때문이다. 옵션마다 처음 생긴 서버 버전을 알아, 다른 서버에서 실행할 글({@link DBPScriptObject#OPTION_DDL_TARGET})에서는 그 서버가 모르는 것을 뺀다.
 *
 * 변경 이력:
 * - 2026-12-29 새로 만듦 (작업 1064, docs/chromite/mssql-schema-ddl.md "인덱스와 키의 옵션")
 * - 2026-12-29 메모리 최적화 테이블의 인덱스가 갖는 옵션({@link #ofMemoryIndex}) (작업 1270, docs/chromite/mssql-schema-ddl.md "메모리 최적화 테이블")
 */
public final class SQLServerIndexOptions {

    private static final String DATA_COMPRESSION = "DATA_COMPRESSION";
    private static final String XML_COMPRESSION = "XML_COMPRESSION";
    private static final String IGNORE_DUP_KEY = "IGNORE_DUP_KEY";
    private static final String SUPPRESS_MESSAGES = "SUPPRESS_MESSAGES";
    private static final String STATISTICS_NORECOMPUTE = "STATISTICS_NORECOMPUTE";
    private static final String STATISTICS_INCREMENTAL = "STATISTICS_INCREMENTAL";
    private static final String OPTIMIZE_FOR_SEQUENTIAL_KEY = "OPTIMIZE_FOR_SEQUENTIAL_KEY";
    private static final String ALLOW_ROW_LOCKS = "ALLOW_ROW_LOCKS";
    private static final String ALLOW_PAGE_LOCKS = "ALLOW_PAGE_LOCKS";
    private static final String BUCKET_COUNT = "BUCKET_COUNT";
    private static final String BUCKET_COUNT_COLUMN = "bucket_count";
    private static final String COMPRESSION_DELAY = "COMPRESSION_DELAY";
    private static final String ON = " = ON";
    private static final String OFF = " = OFF";
    // Added to the options of a disabled index: no option of WITH, a statement of its own
    private static final String DISABLE = "DISABLE";

    /**
     * An option with its value and the first major server version that takes it (0: every one).
     */
    private record Option(@NotNull String name, @NotNull String text, int version) {
    }

    private final List<Option> options = new ArrayList<>();
    // What ALTER INDEX … SET takes for this index, with the value it has
    private final List<String> settable = new ArrayList<>();
    private final boolean ignoresDuplicates;
    private final boolean disabled;

    private SQLServerIndexOptions(
        @NotNull JDBCResultSet row,
        @NotNull Map<Integer, String> compression,
        @NotNull Map<Integer, String> xmlCompression
    ) {
        int type = JDBCUtils.safeGetInt(row, "type");
        boolean rowStore = type == SQLServerSchema.IndexCache.INDEX_TYPE_CLUSTERED_ROWSTORE
            || type == SQLServerSchema.IndexCache.INDEX_TYPE_NONCLUSTERED_ROWSTORE;
        disabled = JDBCUtils.safeGetBoolean(row, "is_disabled");
        ignoresDuplicates = JDBCUtils.safeGetBoolean(row, "ignore_dup_key");
        if (JDBCUtils.safeGetBoolean(row, "is_padded")) {
            add("PAD_INDEX", ON, 0);
        }
        int fillFactor = JDBCUtils.safeGetInt(row, "fill_factor");
        if (fillFactor != 0 && fillFactor != 100) {
            add("FILLFACTOR", " = " + fillFactor, 0);
        }
        if (ignoresDuplicates) {
            add(IGNORE_DUP_KEY, ON, 0);
            if (JDBCUtils.safeGetBoolean(row, "suppress_dup_key_messages")) {
                add(SUPPRESS_MESSAGES, ON, SQLServerConstants.SQL_SERVER_2017_VERSION_MAJOR);
            }
        }
        boolean noRecompute = JDBCUtils.safeGetBoolean(row, "no_recompute");
        if (noRecompute) {
            add(STATISTICS_NORECOMPUTE, ON, 0);
        }
        if (JDBCUtils.safeGetBoolean(row, "is_incremental")) {
            add(STATISTICS_INCREMENTAL, ON, SQLServerConstants.SQL_SERVER_2014_VERSION_MAJOR);
        }
        boolean sequential = JDBCUtils.safeGetBoolean(row, "optimize_for_sequential_key");
        if (sequential) {
            add(OPTIMIZE_FOR_SEQUENTIAL_KEY, ON, SQLServerConstants.SQL_SERVER_2019_VERSION_MAJOR);
        }
        if (rowStore) {
            // Always 0 for a heap and a clustered columnstore index
            boolean rowLocks = JDBCUtils.safeGetBoolean(row, "allow_row_locks");
            boolean pageLocks = JDBCUtils.safeGetBoolean(row, "allow_page_locks");
            if (!rowLocks) {
                add(ALLOW_ROW_LOCKS, OFF, 0);
            }
            if (!pageLocks) {
                add(ALLOW_PAGE_LOCKS, OFF, 0);
            }
            if (!disabled) {
                settable.add(ALLOW_ROW_LOCKS + (rowLocks ? ON : OFF));
                settable.add(ALLOW_PAGE_LOCKS + (pageLocks ? ON : OFF));
                settable.add(STATISTICS_NORECOMPUTE + (noRecompute ? ON : OFF));
                // A filtered index and a view's don't take it
                boolean view = "V".equals(JDBCUtils.safeGetStringTrimmed(row, "object_type"));
                if (!view && JDBCUtils.safeGetBoolean(row, "is_unique") && !JDBCUtils.safeGetBoolean(row, "has_filter")) {
                    settable.add(IGNORE_DUP_KEY + (ignoresDuplicates ? ON : OFF));
                }
                if (JDBCUtils.safeGetObject(row, "optimize_for_sequential_key") != null) {
                    settable.add(OPTIMIZE_FOR_SEQUENTIAL_KEY + (sequential ? ON : OFF));
                }
            }
        }
        addByPartition(DATA_COMPRESSION, compression, SQLServerConstants.SQL_SERVER_2008_VERSION_MAJOR);
        addByPartition(XML_COMPRESSION, xmlCompression, SQLServerConstants.SQL_SERVER_2022_VERSION_MAJOR);
    }

    private SQLServerIndexOptions() {
        ignoresDuplicates = false;
        disabled = false;
    }

    /**
     * The options that an index of a memory-optimized table can have. Null for its heap, which has none.
     */
    @Nullable
    private static SQLServerIndexOptions ofMemoryIndex(@NotNull JDBCResultSet row) {
        if (JDBCUtils.safeGetInt(row, "index_id") == 0) {
            return null;
        }
        SQLServerIndexOptions options = new SQLServerIndexOptions();
        // The server rounds the number up to a power of two: it is the one that the index has
        long buckets = JDBCUtils.safeGetLong(row, BUCKET_COUNT_COLUMN);
        if (buckets > 0) {
            options.add(BUCKET_COUNT, " = " + buckets, SQLServerConstants.SQL_SERVER_2014_VERSION_MAJOR);
        }
        int delay = JDBCUtils.safeGetInt(row, "compression_delay");
        if (delay > 0) {
            options.add(COMPRESSION_DELAY, " = " + delay, SQLServerConstants.SQL_SERVER_2016_VERSION_MAJOR);
        }
        return options;
    }

    /**
     * Whether the number of buckets of a hash index is known.
     */
    boolean hasBucketCount() {
        return options.stream().anyMatch(option -> option.name().equals(BUCKET_COUNT));
    }

    private void add(@NotNull String name, @NotNull String value, int version) {
        options.add(new Option(name, name + value, version));
    }

    /**
     * {@code NAME = value}, with {@code ON PARTITIONS ( 1, 3 TO 5 )} for each value when the partitions differ; without it on an
     * index that has one partition, where the server refuses the clause.
     */
    private void addByPartition(@NotNull String name, @NotNull Map<Integer, String> values, int version) {
        Map<String, List<Integer>> partitions = new TreeMap<>();
        values.forEach((partition, value) -> partitions.computeIfAbsent(value, v -> new ArrayList<>()).add(partition));
        boolean differ = partitions.size() > 1;
        partitions.forEach((value, numbers) -> {
            if (!value.isEmpty()) {
                add(name, " = " + value + (differ ? " ON PARTITIONS ( " + getRanges(numbers) + " )" : ""), version);
            }
        });
    }

    /**
     * Ascending numbers as {@code 1, 3 TO 5}: a table can have 15,000 partitions.
     */
    @NotNull
    private static String getRanges(@NotNull List<Integer> numbers) {
        List<String> ranges = new ArrayList<>();
        for (int first = 0; first < numbers.size(); ) {
            int last = first;
            while (last + 1 < numbers.size() && numbers.get(last + 1) == numbers.get(last) + 1) {
                last++;
            }
            ranges.add(first == last ? String.valueOf(numbers.get(first)) : numbers.get(first) + " TO " + numbers.get(last));
            first = last + 1;
        }
        return String.join(", ", ranges);
    }

    /**
     * The options of the indexes and the heap of a table or view, or of all of the schema, by object id and index id. None on
     * Babelfish and Synapse. An index of a memory-optimized table has the options of its own only
     * ({@link #ofMemoryIndex}): the catalog shows its locks as off, and the server takes none of the others there.
     */
    @NotNull
    static Map<Long, Map<Long, SQLServerIndexOptions>> read(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerSchema schema,
        @Nullable SQLServerTableBase table
    ) throws DBException {
        if (schema.getDataSource().isBabelfish() || schema.getDataSource().isSynapseDatabase()) {
            return Map.of();
        }
        SQLServerDatabase database = schema.getDatabase();
        boolean hashIndexes;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Read SQL Server index options")) {
            hashIndexes = schema.getDataSource().getTableDetailColumns(session).contains(BUCKET_COUNT_COLUMN);
        } catch (SQLException e) {
            throw new DBCException("Error reading index options", e);
        }
        // All columns: the options of later server versions are not there in an earlier one. The columns that the views share
        // (object_id, index_id, type_desc, name) are read from sys.indexes, which comes first
        String sql = "SELECT i.*, p.*, st.*, o.type AS object_type, t.*" + (hashIndexes ? ", h." + BUCKET_COUNT_COLUMN : "") + "\n" +
            "FROM " + SQLServerUtils.getSystemTableName(database, "indexes") + " i\n" +
            "JOIN " + SQLServerUtils.getSystemTableName(database, "all_objects") + " o ON o.object_id = i.object_id\n" +
            "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(database, "tables") + " t ON t.object_id = i.object_id\n" +
            "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(database, "partitions") +
            " p ON p.object_id = i.object_id AND p.index_id = i.index_id\n" +
            "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(database, "stats") +
            " st ON st.object_id = i.object_id AND st.stats_id = i.index_id AND i.index_id > 0\n" +
            (!hashIndexes ? "" : "LEFT OUTER JOIN " + SQLServerUtils.getSystemTableName(database, "hash_indexes") +
                " h ON h.object_id = i.object_id AND h.index_id = i.index_id\n") +
            "WHERE " + (table == null ? "o.schema_id" : "i.object_id") + " = ?\n" +
            "ORDER BY i.object_id, i.index_id, p.partition_number DESC";
        Map<Long, Map<Long, SQLServerIndexOptions>> result = new HashMap<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, schema, "Read SQL Server index options");
             JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
            dbStat.setLong(1, table == null ? schema.getObjectId() : table.getObjectId());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                Map<Integer, String> compression = new TreeMap<>();
                Map<Integer, String> xmlCompression = new TreeMap<>();
                while (dbResult.next()) {
                    int partition = JDBCUtils.safeGetInt(dbResult, "partition_number");
                    String value = JDBCUtils.safeGetString(dbResult, "data_compression_desc");
                    // The value of an index that has none: a columnstore index's is COLUMNSTORE
                    compression.put(partition, value == null || "NONE".equals(value) || "COLUMNSTORE".equals(value) ? "" : value);
                    xmlCompression.put(partition, JDBCUtils.safeGetBoolean(dbResult, "xml_compression") ? "ON" : "");
                    // The index's last row: its partitions come from the highest number down
                    if (partition <= 1) {
                        result.computeIfAbsent(JDBCUtils.safeGetLong(dbResult, "object_id"), id -> new HashMap<>()).put(
                            JDBCUtils.safeGetLong(dbResult, "index_id"),
                            JDBCUtils.safeGetBoolean(dbResult, "is_memory_optimized")
                                ? ofMemoryIndex(dbResult)
                                : new SQLServerIndexOptions(dbResult, compression, xmlCompression));
                        compression.clear();
                        xmlCompression.clear();
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Error reading index options", e);
        }
        return result;
    }

    /**
     * All options and {@code DISABLE}, as Schema Compare lists them.
     */
    @NotNull
    List<String> getAll() {
        List<String> all = new ArrayList<>(options.stream().map(Option::text).toList());
        if (disabled) {
            all.add(DISABLE);
        }
        return all;
    }

    /**
     * The options that {@code ALTER INDEX … SET} changes without building the index again, with the value of each. None for a
     * disabled index, which the server doesn't alter.
     */
    @NotNull
    List<String> getSettable() {
        return List.copyOf(settable);
    }

    boolean isDisabled() {
        return disabled;
    }

    /**
     * What {@code WITH ( … )} of a key's declaration, or of a heap's {@code CREATE TABLE}, has.
     */
    @NotNull
    public List<String> getDeclarationOptions(@NotNull Map<String, Object> ddlOptions) {
        return getTexts(ddlOptions, false);
    }

    /**
     * The options that the definition of an index has besides those of every index ({@code FILLFACTOR}, the locks).
     */
    @NotNull
    List<String> getDefinitionOptions(@NotNull Map<String, Object> ddlOptions) {
        return getTexts(ddlOptions, true);
    }

    /**
     * {@code IGNORE_DUP_KEY = ON}, with {@code SUPPRESS_MESSAGES} where it is set and known, or {@code IGNORE_DUP_KEY = OFF}.
     */
    @NotNull
    String getIgnoreDuplicates(@NotNull Map<String, Object> ddlOptions) {
        if (!ignoresDuplicates) {
            return IGNORE_DUP_KEY + OFF;
        }
        for (Option option : options) {
            if (option.name().equals(SUPPRESS_MESSAGES) && isKnown(option, ddlOptions)) {
                return IGNORE_DUP_KEY + ON + " ( " + option.text() + " )";
            }
        }
        return IGNORE_DUP_KEY + ON;
    }

    @NotNull
    private List<String> getTexts(@NotNull Map<String, Object> ddlOptions, boolean definition) {
        List<String> texts = new ArrayList<>();
        for (Option option : options) {
            boolean own = switch (option.name()) {
                case SUPPRESS_MESSAGES -> false;
                case STATISTICS_INCREMENTAL, OPTIMIZE_FOR_SEQUENTIAL_KEY, DATA_COMPRESSION, XML_COMPRESSION -> true;
                default -> !definition;
            };
            if (own && isKnown(option, ddlOptions)) {
                texts.add(option.name().equals(IGNORE_DUP_KEY) ? getIgnoreDuplicates(ddlOptions) : option.text());
            }
        }
        return texts;
    }

    /**
     * Whether the server the text is for takes the option; one that it doesn't is added to those left out.
     */
    private static boolean isKnown(@NotNull Option option, @NotNull Map<String, Object> ddlOptions) {
        if (!(ddlOptions.get(DBPScriptObject.OPTION_DDL_TARGET) instanceof DBPScriptObject.DDLTarget target)
            || !(target.dataSource() instanceof SQLServerDataSource server)
            || server.isAzureDatabase() || server.isServerVersionAtLeast(option.version(), 0)) {
            return true;
        }
        if (!target.leftOut().contains(option.text())) {
            target.leftOut().add(option.text());
        }
        return false;
    }
}
