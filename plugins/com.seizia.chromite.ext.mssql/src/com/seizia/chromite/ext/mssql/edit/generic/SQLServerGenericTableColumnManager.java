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
package com.seizia.chromite.ext.mssql.edit.generic;

import org.jkiss.code.NotNull;
import com.seizia.chromite.ext.generic.edit.GenericTableColumnManager;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericTableColumn;

import java.util.Map;

/**
 * SQLServerGenericTableColumnManager
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 사용자 정의 형식 열의 형식을 {@code 스키마.형식}으로 씀({@link SQLServerGenericTableColumn#getUserTypeSqlName}).
 *   그 밖의 열은 전과 같다(결함 547, docs/chromite/model-fixes.md "일반 SQL Server 모델의 사용자 정의 형식 열")
 */
public class SQLServerGenericTableColumnManager extends GenericTableColumnManager
{
    /**
     * The column type, a user-defined type with its schema. An alias type has its length and precision in its own
     * definition, so it takes no modifiers.
     */
    private final ColumnModifier<GenericTableColumn> TypeModifier = (monitor, column, sql, command) -> {
        String userType = column instanceof SQLServerGenericTableColumn sqlServerColumn ? sqlServerColumn.getUserTypeSqlName() : null;
        if (userType == null) {
            DataTypeModifier.appendModifier(monitor, column, sql, command);
        } else {
            sql.append(' ').append(userType);
        }
    };

    @NotNull
    @Override
    protected ColumnModifier[] getSupportedModifiers(GenericTableColumn column, Map<String, Object> options) {
        return new ColumnModifier[]{TypeModifier, DefaultModifier, NullNotNullModifier};
    }

}
