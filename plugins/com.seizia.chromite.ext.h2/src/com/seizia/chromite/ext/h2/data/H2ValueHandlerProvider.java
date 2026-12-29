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
package com.seizia.chromite.ext.h2.data;

import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.DBDValueHandlerProvider;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * Value handlers of H2.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1214, docs/chromite/bc-dates.md "H2")
 * - 2026-12-29 JSON과 ROW (작업 909, docs/chromite/swing-data-transfer.md "H2의 JSON과 ROW")
 * - 2026-12-29 GEOMETRY: 기하 값을 매개 변수로 보낼 수 없었다 (작업 1315, 같은 문서 "H2의 기하 열")
 */
public class H2ValueHandlerProvider implements DBDValueHandlerProvider {

    static final String TYPE_JSON = "JSON"; //$NON-NLS-1$
    private static final String TYPE_GEOMETRY = "GEOMETRY"; //$NON-NLS-1$
    private static final String TYPE_ROW = "ROW"; //$NON-NLS-1$

    @Nullable
    @Override
    public DBDValueHandler getValueHandler(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDFormatSettings preferences,
        @NotNull DBSTypedObject typedObject
    ) {
        return switch (typedObject.getDataKind()) {
            case DATETIME -> new H2DateTimeValueHandler((GenericDataSource) dataSource, preferences);
            case ARRAY -> H2ArrayValueHandler.INSTANCE;
            case OBJECT -> getObjectHandler(typedObject.getTypeName());
            default -> null;
        };
    }

    @Nullable
    private static DBDValueHandler getObjectHandler(@NotNull String typeName) {
        if (TYPE_JSON.equalsIgnoreCase(typeName)) {
            return H2JSONValueHandler.INSTANCE;
        }
        if (typeName.startsWith(TYPE_GEOMETRY)) {
            // GEOMETRY(POINT Z, 4326) too
            return H2GeometryValueHandler.INSTANCE;
        }
        return isRow(typeName) ? H2RowValueHandler.INSTANCE : null;
    }

    static boolean isRow(@NotNull String typeName) {
        // ROW("A" INTEGER, "B" CHARACTER VARYING(20))
        return typeName.equals(TYPE_ROW) || typeName.startsWith(TYPE_ROW + "(");
    }
}
