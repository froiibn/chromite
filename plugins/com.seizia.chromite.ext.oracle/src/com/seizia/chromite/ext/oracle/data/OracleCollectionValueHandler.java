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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCompositeDynamic;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCArrayValueHandler;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Struct;
import java.sql.Types;

/**
 * Oracle collection types (VARRAY, nested table).
 *
 * 설계: 일반 처리기는 {@code Connection.createArrayOf(요소 형식, 요소)}로 배열을 만드는데 Oracle 드라이버는 이것을 구현하지 않는다
 * (ORA-17023). Oracle은 컬렉션 형식 자체의 이름으로 만든다: {@code OracleConnection.createOracleArray(형식 이름, 요소)}.
 * 드라이버는 이 번들의 의존성이 아니라서 리플렉션으로 부른다({@code OracleActualPlanProvider}와 같은 방식). 형식 이름은 열·속성의
 * 형식 이름(스키마를 붙인 {@code OracleDataType} 이름)이다. 요소는 드라이버가 받는 값으로 바꾼다: 컬렉션은 다시 Oracle 배열(이름은 요소
 * 형식), 객체는 {@link #makeStruct}, 나머지 값 객체는 원래 값. NULL은 형식 이름과 함께 바인딩한다(ORA-17068).
 * 글자로는 컬렉션을 만들지 않는다: 일반 변환은 글자 전체를 문자열 요소 하나로 만들어 잘못된 값이 조용히 저장될 수 있다.
 *
 * 변경 이력:
 * - 2026-12-17 최초 작성: Oracle 컬렉션 값을 저장하지 못했다(ORA-17023, ORA-17068, 새 행 추가 실패) (결함 432,
 *   docs/chromite/swing-value-editors.md)
 * - 2026-12-29 안에 객체와 이미 읽은 CLOB가 있는 객체는 읽은 구조체 그대로 보냄: 속성 값으로 다시 만들어 CLOB가 NULL이 되었다. 형식을 읽지 못한
 *   객체도 같음. 고친 객체의 LOB는 임시 LOB로 보냄({@link #toLob}) (작업 1224, docs/chromite/oracle-new-types.md "객체 안의 LOB")
 * - 2026-12-29 새 행의 NULL 컬렉션을 만드는 메서드를 지움: 일반 처리기가 같은 값을 만든다 (작업 1225, docs/chromite/array-text.md)
 * - 2026-12-30 드라이버로 배열을 만드는 부분을 {@link #createArray}로 나눔: {@link OracleGeometryConverter}도 씀 (작업 1263,
 *   docs/chromite/swing-data-transfer.md "Oracle의 SDO_GEOMETRY 열")
 * - 2026-12-30 빈 글은 거절하지 않고 NULL로 읽음: 내보내기가 NULL인 컬렉션을 빈 칸으로 쓴다 (작업 1378, docs/chromite/array-text.md "빈 글")
 */
public class OracleCollectionValueHandler extends JDBCArrayValueHandler {

    public static final OracleCollectionValueHandler INSTANCE = new OracleCollectionValueHandler();

    private static final String ORACLE_CONNECTION_CLASS = "oracle.jdbc.OracleConnection"; //$NON-NLS-1$
    private static final String CREATE_ORACLE_ARRAY = "createOracleArray"; //$NON-NLS-1$

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object instanceof String text && !text.isEmpty()) {
            throw new DBCException("Oracle collection values can't be made from text: edit them in the value editor");
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        String typeName = paramType.getTypeName();
        if (CommonUtils.isEmpty(typeName)) {
            super.bindParameter(session, statement, paramType, paramIndex, value);
        } else if (DBUtils.isNullValue(value)) {
            statement.setNull(paramIndex, Types.ARRAY, typeName);
        } else if (value instanceof JDBCCollection collection) {
            statement.setArray(paramIndex, makeArray(session, typeName, collection));
        } else {
            super.bindParameter(session, statement, paramType, paramIndex, value);
        }
    }

    /**
     * An Oracle array of the named collection type with the collection's elements.
     */
    @NotNull
    static Array makeArray(@NotNull JDBCSession session, @NotNull String typeName, @NotNull JDBCCollection collection)
        throws DBCException, SQLException {
        Object[] items = new Object[collection.getItemCount()];
        for (int i = 0; i < items.length; i++) {
            items[i] = toBindValue(session, collection.getComponentType(), collection.getItem(i));
        }
        return createArray(session, typeName, items);
    }

    /**
     * @param items elements that the driver takes
     */
    @NotNull
    static Array createArray(@NotNull JDBCSession session, @NotNull String typeName, @NotNull Object[] items)
        throws DBCException, SQLException {
        Connection connection = session.getOriginal();
        try {
            Class<?> api = Class.forName(ORACLE_CONNECTION_CLASS, false, connection.getClass().getClassLoader());
            Object oracleConnection = api.isInstance(connection) ? connection : connection.unwrap(api);
            return (Array) api.getMethod(CREATE_ORACLE_ARRAY, String.class, Object.class).invoke(oracleConnection, typeName, items);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof SQLException sqlError) {
                throw sqlError;
            }
            throw new DBCException("Error creating Oracle array " + typeName, e.getCause());
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new DBCException("The driver can't create Oracle arrays", e);
        }
    }

    /**
     * An Oracle object value as the driver binds it: the fetched structure, or one created of the attribute values, each
     * converted by {@link #toBindValue} (the driver can't convert the value objects). A fetched one with collections or
     * objects inside is created again too, except when that is not possible: its type is not known, or a LOB in it was read.
     */
    @NotNull
    static Struct makeStruct(@NotNull JDBCSession session, @NotNull JDBCComposite composite) throws DBCException, SQLException {
        Struct fetched = composite.getFetchedStruct();
        Object[] values = composite.getValues();
        boolean nested = false;
        boolean readLob = false;
        for (Object value : values) {
            nested |= value instanceof DBDComplexValue && !DBUtils.isNullValue(value);
            readLob |= value instanceof DBDContent content && !content.isNull() && content.getRawValue() == null;
        }
        if (fetched != null && (!nested || readLob || composite instanceof JDBCCompositeDynamic)) {
            return fetched;
        }
        Object[] attributes = new Object[values.length];
        for (DBSAttributeBase attribute : composite.getAttributes()) {
            int position = attribute.getOrdinalPosition();
            if (position >= 0 && position < values.length) {
                attributes[position] = switch (attribute.getTypeID()) {
                    case Types.CLOB, Types.NCLOB, Types.BLOB -> toLob(session, attribute, values[position]);
                    default -> toBindValue(session, attribute, values[position]);
                };
            }
        }
        return session.getOriginal().createStruct(composite.getDataType().getTypeName(), attributes);
    }

    /**
     * A new LOB with the contents of an attribute: the driver takes no text or bytes for it, and the LOB it gave was given back
     * when it was read. It is in the temporary space of the session until the session ends, so only the objects that were
     * edited have one.
     */
    @Nullable
    private static Object toLob(@NotNull JDBCSession session, @NotNull DBSTypedObject type, @Nullable Object value)
        throws DBCException, SQLException {
        if (DBUtils.isNullValue(value)) {
            return null;
        }
        if (value instanceof DBDContent content) {
            if (content.getRawValue() instanceof Clob || content.getRawValue() instanceof Blob) {
                return content.getRawValue();
            }
            value = type.getTypeID() == Types.BLOB
                ? ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content)
                : ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
        }
        Connection connection = session.getOriginal();
        if (type.getTypeID() == Types.BLOB) {
            if (!(value instanceof byte[] bytes)) {
                throw new DBCException("The value of a BLOB has no bytes");
            }
            Blob blob = connection.createBlob();
            blob.setBytes(1, bytes);
            return blob;
        }
        Clob clob = type.getTypeID() == Types.NCLOB ? connection.createNClob() : connection.createClob();
        clob.setString(1, String.valueOf(value));
        return clob;
    }

    @Nullable
    private static Object toBindValue(@NotNull JDBCSession session, @NotNull DBSTypedObject type, @Nullable Object value)
        throws DBCException, SQLException {
        if (DBUtils.isNullValue(value)) {
            return null;
        } else if (value instanceof JDBCCollection collection) {
            return makeArray(session, type.getTypeName(), collection);
        } else if (value instanceof JDBCComposite composite) {
            return makeStruct(session, composite);
        }
        return getDriverValue(value);
    }
}
