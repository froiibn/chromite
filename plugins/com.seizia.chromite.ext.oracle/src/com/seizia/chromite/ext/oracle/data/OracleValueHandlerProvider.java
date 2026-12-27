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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.ext.oracle.model.OracleDataSource;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.DBDValueHandlerProvider;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.Types;

/**
 * Oracle data types provider
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: BINARY_FLOAT/BINARY_DOUBLE get {@link OracleBinaryFloatValueHandler} (values beyond the
 *   NUMBER range overflowed).
 * - 2026-12-17 ARRAY (VARRAY, nested table) gets {@link OracleCollectionValueHandler}, and STRUCT is registered in plugin.xml
 *   so object types get {@link OracleObjectValueHandler}: the generic handlers could not bind Oracle collections (defect 432).
 * - 2026-12-27 FLOAT gets {@link OracleFloatValueHandler}: a typed value was cut to 7 digits (task 917). So do REAL and
 *   DOUBLE PRECISION, which attributes of object types keep as their names (task 922).
 * - 2026-12-28 LONG gets {@link OracleLongValueHandler}: its text can't be compared (task 976, docs/chromite/oracle-long.md).
 */
public class OracleValueHandlerProvider implements DBDValueHandlerProvider {

    @Override
    public DBDValueHandler getValueHandler(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDFormatSettings preferences,
        @NotNull DBSTypedObject typedObject
    ) {
        switch (typedObject.getTypeID()) {
            case Types.BLOB:
                return OracleBLOBValueHandler.INSTANCE;
            case Types.CLOB:
            case Types.NCLOB:
                return OracleCLOBValueHandler.INSTANCE;
            case Types.TIME_WITH_TIMEZONE:
            case Types.TIMESTAMP_WITH_TIMEZONE:
            case OracleConstants.DATA_TYPE_TIMESTAMP_WITH_TIMEZONE:
                if (((OracleDataSource)dataSource).isDriverVersionAtLeast(12, 2)) {
                    return new OracleTemporalAccessorValueHandler(preferences);
                } else {
                    return new OracleTimestampValueHandler(preferences, dataSource);
                }
            case Types.STRUCT:
                return OracleObjectValueHandler.INSTANCE;
            case Types.ARRAY:
                return OracleCollectionValueHandler.INSTANCE;
            case OracleConstants.DATA_TYPE_REFCURSOR:
                return OracleRefCursorValueHandler.INSTANCE;
        }

        final String typeName = typedObject.getTypeName();
        switch (typeName) {
            case OracleConstants.TYPE_NAME_XML:
            case OracleConstants.TYPE_FQ_XML:
                return OracleXMLValueHandler.INSTANCE;
            case OracleConstants.TYPE_NAME_BFILE:
                return OracleBFILEValueHandler.INSTANCE;
            case OracleConstants.TYPE_NAME_REFCURSOR:
                return OracleRefCursorValueHandler.INSTANCE;
            case OracleConstants.TYPE_LONG:
                return OracleLongValueHandler.INSTANCE;
            case OracleConstants.TYPE_NAME_JSON:
                return JDBCContentValueHandler.INSTANCE;
            case OracleBinaryFloatValueHandler.TYPE_NAME_BINARY_FLOAT:
            case OracleBinaryFloatValueHandler.TYPE_NAME_BINARY_DOUBLE:
                return new OracleBinaryFloatValueHandler(typedObject, preferences);
            case OracleFloatValueHandler.TYPE_NAME_FLOAT:
            case OracleFloatValueHandler.TYPE_NAME_REAL:
            case OracleFloatValueHandler.TYPE_NAME_DOUBLE_PRECISION:
                return new OracleFloatValueHandler(typedObject, preferences);
        }

        if (typeName.contains(OracleConstants.TYPE_NAME_TIMESTAMP) || typedObject.getDataKind() == DBPDataKind.DATETIME) {
            return new OracleTimestampValueHandler(preferences, dataSource);
        } else {
            return null;
        }
    }

}