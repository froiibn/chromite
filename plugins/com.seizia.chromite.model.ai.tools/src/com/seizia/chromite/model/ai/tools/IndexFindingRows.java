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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.seizia.chromite.model.admin.indexes.IndexCatalog;
import com.seizia.chromite.model.admin.indexes.IndexComparison;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Difference;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Overlap;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Relation;
import com.seizia.chromite.model.admin.indexes.IndexComparison.Unused;
import com.seizia.chromite.model.admin.indexes.IndexDefinition;
import com.seizia.chromite.model.admin.indexes.IndexDefinition.State;
import com.seizia.chromite.model.admin.indexes.IndexUsage;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The rows of getUnusedIndexes: what {@link IndexComparison} finds among the indexes of a database, as tables of one call.
 *
 * 설계: 비교 규칙은 Activity Monitor와 같은 모델 하나에 있고, 여기는 Agent의 실행기로 카탈로그를 읽어(취소와 기록이 다른 도구와 같다) 결과를
 * 표로 적을 뿐이다. 인덱스 정의는 한 호출에서 한 번만 읽는다. 그 서버가 주지 않는 값의 열은 뺀다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 */
final class IndexFindingRows {

    static final String MODEL = "indexes"; //$NON-NLS-1$
    private static final String UNUSED = "unused"; //$NON-NLS-1$
    private static final String DUPLICATES = "duplicates"; //$NON-NLS-1$
    private static final String OVERLAPS = "overlaps"; //$NON-NLS-1$
    private static final BigDecimal MEGABYTE = BigDecimal.valueOf(1024 * 1024);

    @NotNull
    private final IndexCatalog catalog;
    @NotNull
    private final IndexCatalog.Queries queries;
    @Nullable
    private final String schema;
    @Nullable
    private List<IndexDefinition> definitions;

    IndexFindingRows(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull IndexCatalog catalog,
        @Nullable String schema
    ) {
        this.catalog = catalog;
        this.queries = (sql, reader, parameters) -> read(connection, runner, sql, reader, parameters);
        this.schema = schema == null || schema.isBlank() ? null : schema.trim();
    }

    private static void read(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull String sql,
        @NotNull IndexCatalog.RowReader reader,
        @NotNull Object... parameters
    ) throws SQLException {
        runner.awaitConnection();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                if (parameters[i] == null) {
                    statement.setNull(i + 1, java.sql.Types.VARCHAR);
                } else {
                    statement.setObject(i + 1, parameters[i]);
                }
            }
            runner.track(statement, true);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    reader.read(resultSet);
                }
            } finally {
                runner.track(statement, false);
            }
        }
    }

    /**
     * The table of one statement of the script.
     */
    @NotNull
    JsonObject table(@NotNull String statement, @NotNull AgentLimits limits) throws SQLException {
        if (definitions == null) {
            definitions = catalog.readDefinitions(queries, schema);
        }
        return switch (statement) {
            case UNUSED -> unused(definitions, limits);
            case DUPLICATES -> overlaps(definitions, true, limits);
            case OVERLAPS -> overlaps(definitions, false, limits);
            default -> throw new IllegalArgumentException("Unknown index findings: " + statement);
        };
    }

    @NotNull
    private JsonObject unused(@NotNull List<IndexDefinition> indexes, @NotNull AgentLimits limits) throws SQLException {
        Map<String, IndexUsage> usage = catalog.readUsage(queries, schema);
        Unused unused = IndexComparison.findUnused(indexes, usage);
        List<JsonObject> rows = new ArrayList<>();
        for (IndexDefinition index : unused.indexes()) {
            IndexUsage counted = usage.getOrDefault(index.id(), IndexUsage.UNKNOWN);
            JsonObject row = new JsonObject();
            row.addProperty("table_name", index.fullTableName());
            row.addProperty("index_name", index.name());
            row.addProperty("index_type", index.type());
            row.addProperty("key_columns", index.keyList());
            row.addProperty("included_columns", index.included().isEmpty() ? null : String.join(", ", index.included()));
            row.addProperty("filter", index.filter());
            row.addProperty("state", index.state() == State.NORMAL ? null : index.state().name().toLowerCase(Locale.ROOT));
            row.addProperty("user_updates", counted.writes());
            row.addProperty("index_mb", counted.bytes() == null ? null
                : BigDecimal.valueOf(counted.bytes()).divide(MEGABYTE, 1, RoundingMode.HALF_UP));
            row.add("in_cached_plan", counted.inCachedPlan() == null ? JsonNull.INSTANCE : new JsonPrimitive(counted.inCachedPlan()));
            rows.add(row);
        }
        JsonObject table = table(rows, limits);
        if (!unused.leftOut().isEmpty()) {
            JsonObject leftOut = new JsonObject();
            unused.leftOut().forEach((reason, count) -> leftOut.addProperty(reason.getLabel(), count));
            table.add("notReadButNotListed", leftOut);
        }
        return table;
    }

    @NotNull
    private static JsonObject overlaps(@NotNull List<IndexDefinition> indexes, boolean redundant, @NotNull AgentLimits limits) {
        List<JsonObject> rows = new ArrayList<>();
        for (Overlap overlap : IndexComparison.findOverlaps(indexes)) {
            if (overlap.isRedundant() != redundant) {
                continue;
            }
            JsonObject row = new JsonObject();
            row.addProperty("table_name", overlap.index().fullTableName());
            row.addProperty("index_name", overlap.index().name());
            row.addProperty(redundant ? "duplicate_of" : "other_index", overlap.other().name());
            row.addProperty("relation", overlap.relation() == Relation.SAME_KEYS ? "same keys" : "left prefix of the other");
            row.addProperty("key_columns", overlap.index().keyList());
            row.addProperty("other_key_columns", overlap.other().keyList());
            if (!redundant) {
                row.addProperty("differs_in", overlap.differences().stream().map(Difference::getLabel).collect(Collectors.joining(", ")));
            }
            rows.add(row);
        }
        return table(rows, limits);
    }

    // The columns some row has a value for
    @NotNull
    private static JsonObject table(@NotNull List<JsonObject> rows, @NotNull AgentLimits limits) {
        List<String> columns = new ArrayList<>();
        if (!rows.isEmpty()) {
            for (String column : List.copyOf(rows.get(0).keySet())) {
                if (rows.stream().allMatch(row -> row.get(column).isJsonNull())) {
                    rows.forEach(row -> row.remove(column));
                } else {
                    columns.add(column);
                }
            }
        }
        return AgentJson.toTable(columns, rows, limits);
    }
}
