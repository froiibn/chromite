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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.edit.GenericTableColumnManager;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericTableColumn;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;

import java.util.Map;

/**
 * SQLServerGenericTableColumnManager
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 사용자 정의 형식 열의 형식을 {@code 스키마.형식}으로 씀({@link SQLServerGenericTableColumn#getUserTypeSqlName}).
 *   그 밖의 열은 전과 같다(결함 547, docs/chromite/model-fixes.md "일반 SQL Server 모델의 사용자 정의 형식 열")
 * - 2026-12-20 Chromite: 정렬 규칙이 데이터베이스 기본값과 다른 열에 {@code COLLATE}를 씀({@link SQLServerGenericTableColumn#getNonDefaultCollation}).
 *   빠지면 실행한 열이 기본 정렬 규칙이 되었다(결함 551, docs/chromite/model-fixes.md "일반 SQL Server 모델의 열 길이와 정렬 규칙")
 */
public class SQLServerGenericTableColumnManager extends GenericTableColumnManager
{
    // What can't be read, in the error that stops the declaration (SQLObjectEditor.ColumnsReadException)
    private static final String COLLATION = "collation"; //$NON-NLS-1$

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

    /**
     * The column's collation when it is not the database's default. A collation that can't be read stops the declaration
     * (as a key's columns): without it the column would look complete and get the database's default when run.
     */
    private final ColumnModifier<GenericTableColumn> CollateModifier = (monitor, column, sql, command) -> {
        if (column instanceof SQLServerGenericTableColumn sqlServerColumn) {
            try {
                String collation = sqlServerColumn.getNonDefaultCollation(monitor);
                if (collation != null) {
                    sql.append(" COLLATE ").append(collation); //$NON-NLS-1$
                }
            } catch (DBException e) {
                throw SQLObjectEditor.ColumnsReadException.carry(COLLATION, column, e);
            }
        }
    };

    @NotNull
    @Override
    protected ColumnModifier[] getSupportedModifiers(GenericTableColumn column, Map<String, Object> options) {
        return new ColumnModifier[]{TypeModifier, CollateModifier, DefaultModifier, NullNotNullModifier};
    }

}
