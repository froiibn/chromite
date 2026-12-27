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
package com.seizia.chromite.ext.sqlite.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.DBDValueHandlerProvider;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.ArrayUtils;

/**
 * SQLiteValueHandlerProvider
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 기하 처리기를 열마다 만듦. 열이 기하를 담는 형식을 기억한다 (작업 980, docs/chromite/swing-data-transfer.md "기하 값")
 * - 2026-12-28 Chromite: BLOB 열에 SQLite의 처리기를 씀. 숫자가 글자의 바이트로 바뀌었다 (작업 992, docs/chromite/sqlite-untyped-columns.md)
 */
public class SQLiteValueHandlerProvider implements DBDValueHandlerProvider {

    @Nullable
    @Override
    public DBDValueHandler getValueHandler(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDFormatSettings preferences,
        @NotNull DBSTypedObject typedObject
    ) {
        final DBPDataKind dataKind = typedObject.getDataKind();
        if (dataKind == DBPDataKind.BINARY) {
            return SQLiteBinaryValueHandler.INSTANCE;
        }
        if (ArrayUtils.contains(SQLiteGeometryValueHandler.GEOMETRY_TYPES, typedObject.getTypeName())) {
            return new SQLiteGeometryValueHandler();
        }
        // All types must be handled by unified SQLite handler
        return new SQLiteValueHandler(typedObject, preferences);
    }

}