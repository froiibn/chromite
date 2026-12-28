/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.edit.DBEObjectMaker;
import com.seizia.chromite.runtime.DBWorkbench;

/**
 * 변경 이력:
 * - 2026-12-28 Chromite: 열을 캐시에 넣음. 저장된 객체의 열 목록은 읽기 전에 비어 있고 바꿀 수 없다(작업 744)
 *   (작업 953, docs/chromite/regression-tests.md)
 */
class OracleTestUtils {

    static OracleTableColumn addColumn(OracleTableBase table, String columnName, String columnType, int ordinalPosition) throws DBException {
        OracleTableColumn column = new OracleTableColumn(table);
        column.setName(columnName);
        column.setTypeName(columnType);
        column.setOrdinalPosition(ordinalPosition);
        table.getContainer().getTableCache().getChildrenCache(table).cacheObject(column);
        return column;
    }

    static DBEObjectMaker getManagerForClass(Class<?> objectClass) {
        return DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(objectClass, DBEObjectMaker.class);
    }
}
