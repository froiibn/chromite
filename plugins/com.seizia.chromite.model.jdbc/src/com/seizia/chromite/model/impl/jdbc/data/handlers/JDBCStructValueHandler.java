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
package com.seizia.chromite.model.impl.jdbc.data.handlers;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandlerComposite;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.*;
import com.seizia.chromite.model.runtime.MissingObjectReadMonitor;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Struct;
import java.sql.Types;
import java.util.Map;
import java.util.StringJoiner;

/**
 * JDBC Struct value handler.
 * Handle STRUCT types.
 *
 * 변경 이력:
 * - 2026-12-15 NULL 구조체는 형식 이름이 있으면 {@code setNull(i, STRUCT, 형식 이름)}으로 바인딩({@link #bindNull}). Oracle 드라이버는
 *   사용자 정의 형식의 이름 없는 {@code setNull}을 거절한다(ORA-17068): 객체 형식 칸을 NULL로 저장하지 못했다
 *   (앱 변경 414, docs/chromite/swing-value-editors.md)
 * - 2026-12-16 NULL 구조체({@link #getValueFromObject}의 {@code null})는 읽어 온 구조체 없이 형식의 속성만 가진 값: 전에는 빈 자리표시
 *   구조체({@code JDBCStructImpl})를 넣어 {@code isNull}이 거짓이라 그리드에 {@code [null, null]}로 보이고 새 행 저장 때 그 자리표시를
 *   바인딩해 Oracle이 거절했다(ORA-17059). PostgreSQL 처리기의 NULL 표현과 같다 (결함 423, docs/chromite/swing-value-editors.md)
 * - 2026-12-19 표시 글자(UI)는 속성마다 그 처리기의 글자({@link #getAttributesDisplayString}). 전에는 속성 값의 Java 글자라 시각이
 *   {@code 2020-05-17 00:00:00.0}, 쉼표가 든 문자열이 따옴표 없이 보였다. 편집 글자(EDIT)와 SQL 글자(NATIVE)는 그대로 (결함 457,
 *   docs/chromite/swing-value-editors.md)
 * - 2026-12-29 연결한 뒤에 만든 형식도 읽고, 형식의 속성 수가 값과 다르면 값의 속성을 모두 이름 없이 씀({@link #hasAttributesOf}): 값이
 *   {@code []}이 되거나 뒤의 속성이 빠졌다 (작업 1224, docs/chromite/oracle-new-types.md)
 *
 * @author Serge Rider
 */
public class JDBCStructValueHandler extends JDBCComplexValueHandler implements DBDValueHandlerComposite {

    private static final Log log = Log.getLog(JDBCStructValueHandler.class);

    public static final JDBCStructValueHandler INSTANCE = new JDBCStructValueHandler();

    /**
     * NumberFormat is not thread safe thus this method is synchronized.
     */
    @NotNull
    @Override
    public synchronized String getValueDisplayString(
        @NotNull DBSTypedObject column,
        @Nullable Object value,
        @NotNull DBDDisplayFormat format
    ) {
        if (value instanceof JDBCComposite composite) {
            if (DBUtils.isNullValue(value)) {
                return DBValueFormatting.getDefaultValueDisplayString(value, format);
            }
            // The edit text stays the value's own text: text typed in a cell (F2) is read back by the driver
            return format == DBDDisplayFormat.UI ? getAttributesDisplayString(composite, format) : composite.getStringRepresentation();
        } else {
            return DBValueFormatting.getDefaultValueDisplayString(value, format);
        }
    }

    /**
     * The display text (UI) of a structure: its attributes as the elements of a generic array are written
     * ({@link #getElementDisplayString}), a NULL attribute as null. The text of the value itself
     * ({@link JDBCComposite#getStringRepresentation}) writes each attribute's Java text: a timestamp as
     * {@code 2020-05-17 00:00:00.0}, a decimal in exponent form, a string with a comma unquoted. A structure without its
     * attributes (an unknown structure) keeps that text.
     */
    @NotNull
    private static String getAttributesDisplayString(@NotNull JDBCComposite composite, @NotNull DBDDisplayFormat format) {
        DBSAttributeBase[] attributes = composite.getAttributes();
        Object[] values = composite.getValues();
        DBSDataType dataType = composite.getDataType();
        DBPDataSource dataSource = dataType == null ? null : dataType.getDataSource();
        if (attributes == null || values == null || attributes.length != values.length || dataSource == null) {
            return composite.getStringRepresentation();
        }
        StringJoiner text = new StringJoiner(", ", "[", "]"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        for (DBSAttributeBase attribute : attributes) {
            Object item = composite.getAttributeValue(attribute);
            text.add(DBUtils.isNullValue(item) ? "null" : getElementDisplayString( //$NON-NLS-1$
                DBUtils.findValueHandler(dataSource, attribute), attribute, item, format));
        }
        return text.toString();
    }

    @NotNull
    @Override
    public Class<?> getValueObjectType(@NotNull DBSTypedObject attribute)
    {
        return JDBCComposite.class;
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        if (value == null) {
            bindNull(statement, paramType, paramIndex);
        } else if (value instanceof DBDComposite struct) {
            if (struct.isNull()) {
                bindNull(statement, paramType, paramIndex);
            } else if (struct instanceof JDBCComposite composite) {
                statement.setObject(paramIndex, composite.getStructValue(), Types.STRUCT);
            } else {
                statement.setObject(paramIndex, struct.getRawValue());
            }
        } else {
            throw new DBCException("Struct parameter type '" + value.getClass().getName() + "' not supported");
        }
    }

    /**
     * A NULL structure. Drivers of user-defined types need the type's name (Oracle: ORA-17068 without it); a type without a
     * name keeps the two-argument form.
     */
    private static void bindNull(
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex
    ) throws SQLException {
        String typeName = paramType.getTypeName();
        if (CommonUtils.isEmpty(typeName)) {
            statement.setNull(paramIndex, Types.STRUCT);
        } else {
            statement.setNull(paramIndex, Types.STRUCT, typeName);
        }
    }

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object instanceof JDBCComposite composite) {
            return copy ? composite.cloneValue(session.getProgressMonitor()) : object;
        }

        String typeName = null;
        try {
            if (object instanceof Struct struct) {
                typeName = struct.getSQLTypeName();
            } else {
                typeName = type.getTypeName();
            }
        } catch (Exception e) {
            log.debug("Error reading SQL type name: " + GeneralUtils.makeStandardErrorMessage(e));
        }
        DBSDataType dataType = null;
        if (typeName != null) {
            try {
                // The type of a value is in the database, also when it was made after the types were read
                dataType = DBUtils.resolveDataType(
                    object == null ? session.getProgressMonitor() : new MissingObjectReadMonitor(session.getProgressMonitor()),
                    session.getDataSource(),
                    typeName);
            } catch (DBException e) {
                log.debug("Error resolving data type '" + typeName + "'", e);
            }
        }
        if (dataType == null) {
            if (object instanceof Struct struct) {
                return new JDBCCompositeDynamic(session, struct, null);
            } else {
                return new JDBCCompositeUnknown(session, object);
            }
        }
        return switch (object) {
            // NULL: the type's attributes (an editor can fill them) without a fetched structure, so isNull() is true and
            // the value is shown and bound as NULL. A fetched structure whose attributes are all NULL stays a value.
            case null -> new JDBCCompositeStatic(session, dataType, null);
            case Struct struct -> hasAttributesOf(session, dataType, struct)
                ? new JDBCCompositeStatic(session, dataType, struct)
                : new JDBCCompositeDynamic(session, struct, null);
            case Map<?, ?> map -> new JDBCCompositeMap(session, dataType, map);
            default -> new JDBCCompositeUnknown(session, object);
        };
    }

    /**
     * Whether the type has the attributes of the value. It doesn't when they could not be read, or when the type was changed
     * after they were read: the value would be written without them.
     */
    private static boolean hasAttributesOf(@NotNull DBCSession session, @NotNull DBSDataType type, @NotNull Struct struct) throws DBCException {
        try {
            return type instanceof DBSEntity entity
                && CommonUtils.safeCollection(entity.getAttributes(session.getProgressMonitor())).size() == struct.getAttributes().length;
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        } catch (DBException e) {
            log.debug("Error reading the attributes of '" + type.getTypeName() + "'", e);
            return false;
        }
    }

}