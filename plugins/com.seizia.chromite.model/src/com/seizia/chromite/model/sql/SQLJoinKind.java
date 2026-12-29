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
package com.seizia.chromite.model.sql;

import org.jkiss.code.NotNull;

/**
 * The kinds of joins of a SELECT.
 *
 * 설계: 서버마다 받는 종류가 다르다(MySQL, MariaDB, H2에는 FULL JOIN이 없다). 어떤 종류가 있는지는 방언이 알리고
 * ({@link SQLDialect#getJoinKinds}), 이 형식은 이름과 양쪽을 바꿔 쓴 종류만 안다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (docs/chromite/query-designer.md)
 */
public enum SQLJoinKind {
    INNER("INNER JOIN"), //$NON-NLS-1$
    LEFT("LEFT JOIN"), //$NON-NLS-1$
    RIGHT("RIGHT JOIN"), //$NON-NLS-1$
    FULL("FULL JOIN"), //$NON-NLS-1$
    CROSS("CROSS JOIN"); //$NON-NLS-1$

    private final String text;

    SQLJoinKind(@NotNull String text) {
        this.text = text;
    }

    /**
     * The join as it is written in SQL.
     */
    @NotNull
    public String getText() {
        return text;
    }

    /**
     * The kind of the same join written with its two tables exchanged.
     */
    @NotNull
    public SQLJoinKind getMirrored() {
        return switch (this) {
            case LEFT -> RIGHT;
            case RIGHT -> LEFT;
            default -> this;
        };
    }
}
