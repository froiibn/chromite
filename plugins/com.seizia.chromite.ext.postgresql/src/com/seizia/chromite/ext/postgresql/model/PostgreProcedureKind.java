/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.DBPNamedObject;

/**
 * PostgreProcedureKind
 *
 * 설계: the kind's name is what the UI shows (Object Details, the Type of a dependency); the object type that SQL statements
 * name the routine with (DROP, COMMENT ON, ALTER ... OWNER TO / RENAME TO, the declaration's CREATE OR REPLACE) is
 * {@link #getKeyword}. They differ for a window function: the server has no WINDOW object type, a window function is a
 * FUNCTION to every statement. An aggregate is an AGGREGATE to all of those statements.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@link #getKeyword}, the object type in SQL; the routine wrote its kind's name, so a window function's
 *   DROP, COMMENT ON and ALTER ... OWNER TO said WINDOW and failed (defect 526, docs/chromite/postgresql-schema-ddl.md).
 */
public enum PostgreProcedureKind implements DBPNamedObject {
    f("Function", "FUNCTION"),
    p("Procedure", "PROCEDURE"),
    a("Aggregate", "AGGREGATE"),
    w("Window", "FUNCTION");

    private final String title;
    private final String keyword;

    PostgreProcedureKind(String title, String keyword) {
        this.title = title;
        this.keyword = keyword;
    }

    @NotNull
    @Override
    public String getName() {
        return title;
    }

    /**
     * The object type that SQL statements name a routine of this kind with.
     */
    @NotNull
    public String getKeyword() {
        return keyword;
    }
}
