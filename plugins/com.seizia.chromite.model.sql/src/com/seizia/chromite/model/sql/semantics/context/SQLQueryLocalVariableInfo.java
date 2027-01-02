/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.sql.semantics.context;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolClass;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolDefinition;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolEntry;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;

/**
 * Describes a locally declared variable or any variable-like entity represented by
 * {@link SQLDialectFeatures.LocalVariableKind}, including row values, row sources, and cursors.
 * Constructed by its semantic model and indexed in local scopes.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 커서도 그 질의의 행을 가질 수 있음. {@code FOR r IN c}와 {@code r c%ROWTYPE}의 열이 거기서 온다 (작업 1387,
 *   docs/chromite/swing-sql-completion.md "선언한 레코드와 반복문의 행")
 *
 * @param rows the columns of a row or a row source, which always has them; for a cursor those of its query, if it is known
 */
public record SQLQueryLocalVariableInfo(
    @NotNull SQLQuerySymbolEntry declaration,
    @NotNull SQLDialectFeatures.LocalVariableKind kind,
    @NotNull SQLQueryExprType type,
    @Nullable SQLQueryRowsSourceModel rows,
    boolean parameter
) implements SQLQuerySymbolDefinition {
    public SQLQueryLocalVariableInfo {
        if (kind.canBeRowsSource || kind.canAccessFields) {
            if (rows == null) {
                throw new IllegalArgumentException("A row-valued binding requires a row source");
            }
        } else if (rows != null && !kind.canBeCursor) {
            throw new IllegalArgumentException("Only row-valued bindings and cursors may carry a row source");
        }
    }

    @NotNull
    @Override
    public SQLQuerySymbolClass getSymbolClass() {
        return switch (this.kind) {
            case ROWSET -> SQLQuerySymbolClass.TABLE;
            case ROW_REFERENCE -> SQLQuerySymbolClass.TABLE_ALIAS;
            case VALUE, ROW_VALUE, CURSOR, CURSOR_VALUE -> SQLQuerySymbolClass.SQL_BATCH_VARIABLE;
        };
    }
}
