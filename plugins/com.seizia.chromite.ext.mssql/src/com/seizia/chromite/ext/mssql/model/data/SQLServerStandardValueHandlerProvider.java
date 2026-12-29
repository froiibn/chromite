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
package com.seizia.chromite.ext.mssql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStandardValueHandlerProvider;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStringValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.Types;

/**
 * SQL Server data types provider
 *
 * 변경 이력:
 * - 2026-12-27 {@code float}에 {@link SQLServerFloatValueHandler}를 줌 (작업 922)
 * - 2026-12-28 날짜와 시각에 {@link SQLServerDateTimeValueHandler}를 줌 (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 {@code time}에 {@link SQLServerTimeValueHandler}를 줌 (작업 1001, docs/chromite/exact-times.md)
 * - 2026-12-28 {@code geometry}와 {@code geography}에 {@link SQLServerSpatialValueHandler}를 줌 (작업 1056,
 *   docs/chromite/swing-data-transfer.md "SQL Server의 기하 열")
 * - 2026-12-29 {@code decimal}과 {@code numeric}에 {@link SQLServerDecimalValueHandler}를 줌 (작업 1255, 같은 문서 "SQL Server에서 반올림되던 소수")
 * - 2026-12-29 {@code sql_variant}의 처리기를 Microsoft 드라이버에서만 줌 (작업 1259, 같은 문서 "sql_variant의 값")
 * - 2026-12-29 {@code money}의 처리기를 열마다 만듦. 사용자의 수 형식을 기억한다 (작업 918, docs/chromite/swing-grid-editing.md
 *   "글자를 그대로 보내는 열의 수 형식")
 */
public class SQLServerStandardValueHandlerProvider extends JDBCStandardValueHandlerProvider {

    @Nullable
    @Override
    public DBDValueHandler getValueHandler(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDFormatSettings preferences,
        @NotNull DBSTypedObject typedObject
    ) {
        String typeName = typedObject.getTypeName();
        if (typeName.equals(SQLServerConstants.TYPE_MONEY) || typeName.equals(SQLServerConstants.TYPE_SMALLMONEY)) {
            return new SQLServerMoneyValueHandler(preferences);
        } else if (typeName.equals(SQLServerConstants.TYPE_SQL_VARIANT)) {
            // Not known how other drivers send the types of the values
            return SQLServerUtils.isDriverMicrosoft(dataSource.getContainer().getDriver())
                ? SQLServerSQLVariantValueHandler.INSTANCE
                : JDBCStringValueHandler.INSTANCE;
        } else if (typeName.equals(SQLServerConstants.TYPE_GEOMETRY) || typeName.equals(SQLServerConstants.TYPE_GEOGRAPHY)) {
            return SQLServerSpatialValueHandler.INSTANCE;
        } else if (typeName.equals(SQLServerConstants.TYPE_DATETIMEOFFSET)) {
            return new SQLServerDateTimeOffsetHandler(preferences);
        } else if (typedObject.getTypeID() == Types.TIMESTAMP || typedObject.getTypeID() == Types.DATE) {
            return new SQLServerDateTimeValueHandler(preferences);
        } else if (typedObject.getTypeID() == Types.TIME) {
            return new SQLServerTimeValueHandler(preferences);
        } else if (typedObject.getTypeID() == Types.FLOAT) {
            return new SQLServerFloatValueHandler(typedObject, preferences);
        } else if (typedObject.getTypeID() == Types.DECIMAL || typedObject.getTypeID() == Types.NUMERIC) {
            // Sybase doesn't convert a text to a decimal by itself, so it may refuse the NULL of the other handler
            return SQLServerUtils.isDriverMicrosoft(dataSource.getContainer().getDriver())
                ? new SQLServerDecimalValueHandler(typedObject, preferences)
                : super.getValueHandler(dataSource, preferences, typedObject);
        } else {
            return null;
        }
    }
}
