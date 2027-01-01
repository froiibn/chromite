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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataType;
import com.seizia.chromite.ext.postgresql.model.impls.redshift.PostgreServerRedshift;
import com.seizia.chromite.ext.postgresql.model.impls.redshift.RedshiftGeometryValueHandler;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCNumberValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStandardValueHandlerProvider;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.sql.Types;

/**
 * PostgreValueHandlerProvider
 *
 * 설계: 도메인의 값은 바탕 형식의 값이다. 드라이버도 결과 집합의 도메인 열을 바탕 형식의 이름으로 알린다. 그래서 처리기를 바탕 형식으로 고른다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 도메인의 처리기를 바탕 형식으로 고름. bytea 도메인에 넣는 바이트가 글로 바뀌어 다른 값이 저장되고, bit 도메인은
 *   거절되었다 (작업 1063, docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글")
 * - 2026-12-30 Chromite: xml의 글을 행과 함께 가짐({@link PostgreXMLValueHandler}) (작업 1193, docs/chromite/swing-data-transfer.md
 *   "읽지 않은 값")
 */
public class PostgreValueHandlerProvider extends JDBCStandardValueHandlerProvider {
    @Nullable
    @Override
    public DBDValueHandler getValueHandler(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDFormatSettings preferences,
        @NotNull DBSTypedObject typedObject
    ) {
//        // FIXME: This doesn't work as data type information is not available during RS metadata reading
//        DBSDataType dataType = DBUtils.getDataType(typedObject);
//        if (dataType instanceof PostgreDataType && ((PostgreDataType) dataType).getTypeCategory() == PostgreTypeCategory.E) {
//            return PostgreEnumValueHandler.INSTANCE;
//        }
        PostgreDataType baseType = PostgreUtils.getDomainBaseType(typedObject);
        if (baseType != null) {
            return getValueHandler(dataSource, preferences, baseType);
        }
        int typeID = typedObject.getTypeID();
        String typeName = typedObject.getTypeName();
        if (typeName == null) {
            // Some databases that claim to be PostgreSQL-compliant, in fact, aren't compliant with its protocol.
            // This results in scenarios where some JDBC APIs return nulls in unexpected places. For example, here.
            return PostgreUnknownValueHandler.INSTANCE;
        }
        if (PostgreConstants.TYPE_RECORD.equals(typeName)) {
            return PostgreStructValueHandler.INSTANCE;
        }
        switch (typeID) {
            case Types.ARRAY:
                return PostgreArrayValueHandler.INSTANCE;
            case Types.STRUCT:
                if (CommonUtils.isNotEmpty(typeName)
                    && (PostgreConstants.TYPE_JSONB.equals(typeName) || PostgreConstants.TYPE_JSON.equals(typeName))
                ) {
                    // The special case for the OpenGauss database, which returns json types as a struct type.
                    return PostgreJSONValueHandler.INSTANCE;
                }
                return PostgreStructValueHandler.INSTANCE;
            case Types.DATE:
            case Types.TIME_WITH_TIMEZONE:
            case Types.TIME:
                return new PostgreDateTimeValueHandler(preferences);
            case Types.TIMESTAMP:
            case Types.TIMESTAMP_WITH_TIMEZONE:
                if (((PostgreDataSource) dataSource).getServerType().supportsTemporalAccessor()) {
                    return new PostgreTemporalAccessorValueHandler(preferences);
                } else {
                    return new PostgreDateTimeValueHandler(preferences);
                }
            default:
                switch (typeName) {
                    case PostgreConstants.TYPE_VARBYTE:
                        return JDBCContentValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_JSONB:
                    case PostgreConstants.TYPE_JSON:
                        return PostgreJSONValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_XML:
                        return PostgreXMLValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_HSTORE:
                        return PostgreHStoreValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_BIT:
                    case PostgreConstants.TYPE_VARBIT:
                        return PostgreBitStringValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_REFCURSOR:
                        return PostgreRefCursorValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_MONEY:
                        return PostgreMoneyValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_GEOMETRY:
                    case PostgreConstants.TYPE_GEOGRAPHY:
                        if (((PostgreDataSource) dataSource).getServerType() instanceof PostgreServerRedshift) {
                            return RedshiftGeometryValueHandler.INSTANCE;
                        }
                        return PostgreGeometryValueHandler.INSTANCE;
                    case PostgreConstants.TYPE_INTERVAL:
                        return PostgreIntervalValueHandler.INSTANCE;
                    default:
                        if (PostgreConstants.SERIAL_TYPES.containsKey(typeName)) {
                            return new JDBCNumberValueHandler(typedObject, preferences);
                        }
                        if (typeID == Types.OTHER || typedObject.getDataKind() == DBPDataKind.STRING) {
                            return PostgreStringValueHandler.INSTANCE;
                        }
                }
        }
        return super.getValueHandler(dataSource, preferences, typedObject);
    }
}
