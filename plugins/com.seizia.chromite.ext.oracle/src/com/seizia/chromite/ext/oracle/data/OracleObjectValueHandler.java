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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStructValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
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
 */
public class OracleObjectValueHandler extends JDBCStructValueHandler {

    public static final OracleObjectValueHandler INSTANCE = new OracleObjectValueHandler();

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        if (value instanceof JDBCComposite composite && !composite.isNull()) {
            statement.setObject(paramIndex, OracleCollectionValueHandler.makeStruct(session, composite), Types.STRUCT);
        } else {
            super.bindParameter(session, statement, paramType, paramIndex, value);
        }
    }

/*
    @NotNull
    @Override
    public Class<Object> getValueObjectType(@NotNull DBSTypedObject attribute)
    {
        return java.lang.Object.class;
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, Object object, boolean copy) throws DBCException
    {
        if (object == null) {
            return new OracleObjectValue(null);
        } else if (object instanceof Struct) {
            return super.getValueFromObject(session, type, object, copy);
        } else if (object instanceof OracleObjectValue) {
            return copy ? new OracleObjectValue(((OracleObjectValue) object).getValue()) : (OracleObjectValue)object;
        } else {
            return new OracleObjectValue(object);
        }
    }
*/

}
