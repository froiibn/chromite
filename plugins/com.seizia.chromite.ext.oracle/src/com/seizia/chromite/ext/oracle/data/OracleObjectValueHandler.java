/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCompositeUnknown;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStructValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.locationtech.jts.geom.Geometry;

import java.sql.SQLException;
import java.sql.Struct;
import java.sql.Types;

/**
 * Object type support
 *
 * 설계: 일반 JDBC 구조체 처리기는 속성 값 객체를 그대로 {@code createStruct}에 넘겨, 컬렉션 속성(값 객체의 요소 배열)과 그 안의 객체를
 * Oracle 드라이버가 바꾸지 못했다(ORA-17059). 컬렉션이나 객체를 가진 값은 {@link OracleCollectionValueHandler#makeStruct}가 만든다.
 * 그 밖의 값과 NULL은 일반 처리기와 같다.
 *
 * 변경 이력:
 * - 2026-12-17 Oracle 처리기 공급자가 STRUCT를 등록해 객체 형식 열이 이 처리기를 쓴다. 컬렉션 속성을 가진 객체를 저장하지 못했다
 *   (결함 432, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 주석으로 막아 둔 옛 값 변환 코드를 지움 (결함 441)
 * - 2026-12-30 다른 DB의 기하와 WKT를 {@code SDO_GEOMETRY}로 바꿔 저장함({@link OracleGeometryConverter}) (작업 1263,
 *   docs/chromite/swing-data-transfer.md "Oracle의 SDO_GEOMETRY 열"). 큰 값은 받을 때 읽음({@link #getValueFromObject}): 전송이 바로
 *   놓아 주어 객체 열에 말없이 NULL이 저장되었다
 * - 2027-01-02 {@code SDO_GEOMETRY}가 담지 못하는 기하를 넣기 전에 답함({@link #getRefusedPart}) (작업 1355, 같은 문서
 *   "다른 DB의 기하를 옮길 새 열")
 */
public class OracleObjectValueHandler extends JDBCStructValueHandler implements GISGeometryLimits {

    public static final OracleObjectValueHandler INSTANCE = new OracleObjectValueHandler();

    /**
     * Reads a large value at once: a transfer releases it as soon as this handler took it, and the value that wraps a
     * released one would be stored as NULL.
     */
    @Nullable
    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        Object value = object;
        if (object instanceof DBDContent content && !content.isNull()) {
            value = ContentUtils.isTextContent(content)
                ? ContentUtils.getContentStringValue(session.getProgressMonitor(), content)
                : ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content);
        }
        return super.getValueFromObject(session, type, value, copy, validateValue);
    }

    @Nullable
    @Override
    public String getRefusedPart(@NotNull Geometry geometry, int srid) {
        return OracleGeometryConverter.getRefusedPart(geometry);
    }

    @Override
    public boolean isWrittenInStatement() {
        return false;
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        if (value instanceof JDBCCompositeUnknown unknown && !unknown.isNull() && OracleGeometryConverter.isGeometryType(paramType)) {
            // Not a value of Oracle: a geometry of another database or a text
            Struct geometry = OracleGeometryConverter.makeStruct(session, unknown.getValues()[0]);
            if (geometry == null) {
                super.bindParameter(session, statement, paramType, paramIndex, null);
            } else {
                statement.setObject(paramIndex, geometry, Types.STRUCT);
            }
        } else if (value instanceof JDBCComposite composite && !composite.isNull()) {
            statement.setObject(paramIndex, OracleCollectionValueHandler.makeStruct(session, composite), Types.STRUCT);
        } else {
            super.bindParameter(session, statement, paramType, paramIndex, value);
        }
    }

}
