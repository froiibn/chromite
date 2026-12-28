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
package com.seizia.chromite.tools.compare.schema;

import org.jkiss.code.NotNull;

import java.util.Set;

/**
 * The type changes that Oracle, MySQL and MariaDB always refuse, for the types or for an index of the column.
 * <p>
 * 설계: 서버에서 잰 규칙만 모은 순수한 계산이다({@link SQLServerColumnChange}와 같다). 여기 없는 변경은 문장을 쓴다: 저장된 값에 달린 거절(짧은 길이, 형식에
 * 맞지 않는 글)과 MySQL의 가장 긴 키(3072바이트)는 여기서 알 수 없다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 새로 만듦 (작업 1057, docs/chromite/schema-compare.md "언제나 거부되는 형식 변경")
 */
final class RefusedTypeChange {

    /**
     * What an index of the column is, as far as it matters.
     */
    enum Use {
        /**
         * The primary key with the whole column.
         */
        PRIMARY,
        /**
         * A unique key or index with the whole column.
         */
        UNIQUE,
        /**
         * An ordinary index of the whole column alone.
         */
        SINGLE,
        /**
         * An ordinary index of the whole column and others.
         */
        COMPOSITE,
        /**
         * An index of the column's first characters.
         */
        PREFIX,
        FULLTEXT,
        SPATIAL
    }

    // Oracle makes them only when the column is made (ORA-22858), and nothing else of them (ORA-22859)
    private static final Set<String> ORACLE_LARGE = Set.of("clob", "nclob", "blob", "bfile", "json", "xmltype", "sdo_geometry"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
    private static final String JSON = "json"; //$NON-NLS-1$
    private static final Set<String> SMALL_LARGE = Set.of("tinytext", "tinyblob"); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Set<String> LARGE = Set.of("text", "mediumtext", "longtext", "blob", "mediumblob", "longblob"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    private static final Set<String> TEXTS = Set.of("char", "varchar", "tinytext", "text", "mediumtext", "longtext"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    private static final Set<String> SPATIALS = Set.of("geometry", "point", "linestring", "polygon", "multipoint", "multilinestring", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        "multipolygon", "geometrycollection", "geomcollection"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    private RefusedTypeChange() {
    }

    /**
     * Whether Oracle refuses to change a column of a type to another one, indexed or not. Names without schema and modifiers, in
     * lower case, here and in {@link #isRefusedByMySQL}.
     */
    static boolean isRefusedByOracle(@NotNull String typeBefore, @NotNull String typeAfter) {
        if (typeBefore.equals(typeAfter) || !ORACLE_LARGE.contains(typeBefore) && !ORACLE_LARGE.contains(typeAfter)) {
            return false;
        }
        return switch (typeBefore) {
            case "long" -> !typeAfter.equals("clob") && !typeAfter.equals("nclob"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "long raw" -> !typeAfter.equals("blob"); //$NON-NLS-1$ //$NON-NLS-2$
            default -> true;
        };
    }

    static boolean isSpatial(@NotNull String type) {
        return SPATIALS.contains(type);
    }

    /**
     * Whether MySQL or MariaDB refuses a type for a column that an index uses. MariaDB makes a hash of a unique key's long columns
     * and an index of the first characters of a single one.
     */
    static boolean isRefusedByMySQL(@NotNull Use use, @NotNull String typeAfter, boolean mariaDB) {
        boolean large = LARGE.contains(typeAfter) || SMALL_LARGE.contains(typeAfter);
        boolean spatial = isSpatial(typeAfter);
        boolean json = JSON.equals(typeAfter);
        return switch (use) {
            case FULLTEXT -> !TEXTS.contains(typeAfter) && !(mariaDB && json);
            case SPATIAL -> !spatial;
            case PREFIX -> !mariaDB && (json || spatial);
            case PRIMARY -> large || json || spatial;
            case COMPOSITE -> mariaDB ? LARGE.contains(typeAfter) || json || spatial : large || json || spatial;
            case UNIQUE, SINGLE -> !mariaDB && (large || json || spatial);
        };
    }
}
