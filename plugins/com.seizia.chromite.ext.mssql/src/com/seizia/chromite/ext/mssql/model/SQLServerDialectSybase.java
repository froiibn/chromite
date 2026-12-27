/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.struct.DBSAttributeBase;

/**
 * Sybase dialect
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@link #isCommentBeforeCreateStored} stays off. It was turned on for SQL Server only, where the
 *   stored comments were checked; Sybase scripts keep their object name lines as before (task 586,
 *   docs/chromite/swing-explorer-object-actions.md "DDL 글의 객체 이름 줄").
 * - 2026-12-27 Chromite: {@link #getRowKeyOperand} leaves the value as it is: Sybase has no COLLATE clause (task 848,
 *   docs/chromite/swing-grid-editing.md "한 행을 찾는 조건의 문자 값").
 */
public class SQLServerDialectSybase extends SQLServerDialectMssql {
    public SQLServerDialectSybase() {
        super();
    }

    // It is not supported in older version of Sybase
    public boolean supportsAsKeywordBeforeAliasInFromClause() {
        return false;
    }

    @Override
    public boolean isCommentBeforeCreateStored() {
        return false;
    }

    @NotNull
    @Override
    public String getRowKeyOperand(@NotNull DBSAttributeBase attribute, @NotNull String expression, @NotNull Object value) {
        return expression;
    }
}
