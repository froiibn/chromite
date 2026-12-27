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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;
import java.util.stream.Collectors;

/**
 * What an index of a table is, as far as it decides whether another index can stand in for it.
 *
 * 설계: 네 서버의 카탈로그를 한 모양으로 읽어 비교를 SQL이 아니라 Java 한 곳({@link IndexComparison})에서 한다. SQL로 비교하던 때는 서버마다 규칙이
 * 달랐고(포함 열·조건·고유성을 안 봄), 열 이름을 이어 붙인 글을 {@code LIKE}로 비교해 {@code _}가 든 이름을 잘못 맞췄으며, 인덱스가 수천 개면 느렸다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 *
 * @param id          identity of the index in its catalog, the key of {@link IndexUsage}
 * @param type        kind of the index in the words of the server (NONCLUSTERED, btree, BTREE, BITMAP)
 * @param ordered     its keys are sorted from left to right, so it also serves a search on its first keys alone
 * @param table       it is the table itself (a clustered index, an index-organized table): it can't be dropped as an index
 * @param uniqueness  null = not unique; otherwise the rule in the words of the server
 * @param constraint  the constraint it enforces (PRIMARY KEY, UNIQUE, EXCLUDE), or null
 * @param foreignKey  a foreign key refers to it, or it starts with the columns of one
 * @param usageCounted the server counts the reads of an index of this kind
 * @param filter      condition of a partial index, or null
 * @param storage     how it is partitioned, or null
 */
public record IndexDefinition(
    @NotNull String id,
    @NotNull String schema,
    @NotNull String tableName,
    @NotNull String name,
    @NotNull String type,
    boolean ordered,
    boolean table,
    @Nullable String uniqueness,
    @Nullable String constraint,
    boolean foreignKey,
    @NotNull State state,
    boolean usageCounted,
    @NotNull List<Key> keys,
    @NotNull List<String> included,
    @Nullable String filter,
    @Nullable String storage
) {

    public enum State {
        NORMAL,
        /**
         * The server keeps it up to date but plans no query with it.
         */
        INVISIBLE,
        /**
         * Its creation failed (PostgreSQL CREATE INDEX CONCURRENTLY): kept up to date, never read.
         */
        INVALID,
        /**
         * Not kept up to date: it costs no writes.
         */
        DISABLED
    }

    /**
     * One key of an index.
     *
     * @param text          column name or expression; null = the expression could not be read (the table is locked)
     * @param order         DESC, or a NULLS order that is not the usual one; null = the usual order
     * @param collation     null = that of the column
     * @param operatorClass PostgreSQL operator class, or null
     * @param prefix        length of a column prefix (MySQL), or null
     */
    public record Key(
        @Nullable String text,
        @Nullable String order,
        @Nullable String collation,
        @Nullable String operatorClass,
        @Nullable Integer prefix
    ) {
        @NotNull
        @Override
        public String toString() {
            return (text == null ? "?" : text) + (prefix == null ? "" : "(" + prefix + ")") + (order == null ? "" : " " + order);
        }
    }

    public IndexDefinition {
        keys = List.copyOf(keys);
        included = List.copyOf(included);
    }

    @NotNull
    public String fullTableName() {
        return schema + "." + tableName;
    }

    @NotNull
    public String keyList() {
        return keys.stream().map(Key::toString).collect(Collectors.joining(", "));
    }
}
