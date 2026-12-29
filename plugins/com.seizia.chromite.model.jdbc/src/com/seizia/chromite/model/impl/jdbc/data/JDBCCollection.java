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
package com.seizia.chromite.model.impl.jdbc.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.AbstractDatabaseList;
import com.seizia.chromite.model.impl.jdbc.JDBCArrayImpl;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCComplexValueHandler;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetImpl;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.MissingObjectReadMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.*;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Array holder
 *
 * 설계: the text of a collection ({@link #makeArrayString}) has no number grouping or locale separator to be confused
 * with the comma between elements. Its SQL text (NATIVE) is made of the elements' native text, which is a SQL literal for
 * some elements already, so it is quoted here only where it is not. The edit text is the same, because text typed in a
 * cell (F2) is read back by the driver. The display text (UI) is made of the text the elements are edited with
 * ({@link JDBCComplexValueHandler#getElementDisplayString}), as the array dialog shows them.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: date/time elements were quoted a second time ({'TIMESTAMP '2020-01-02 ...''}), NULL elements
 *   were empty ('' or nothing) and a quote inside a string ended it; getArrayValue's error said "struct"
 *   (defect 441, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: the display text (UI) writes dates and times in the display format; it was the SQL text in
 *   every format ({TIMESTAMP '2020-05-17 00:00:00.000000'} in the grid for a DATE element) (defect 457,
 *   docs/chromite/swing-value-editors.md).
 * - 2026-12-29 Chromite: bytes that are one element (VARBINARY ARRAY, JSON ARRAY of H2, a VARRAY of RAW) are one binary value,
 *   not an array of numbers ({[1, 2]} in the grid); the inner arrays of VARCHAR(20) ARRAY ARRAY are arrays, not the text of
 *   the driver's object. Bytes are written as a binary literal (작업 1204, docs/chromite/swing-result-generate-sql.md "H2의 배열").
 * - 2026-12-29 Chromite: the type of a value is read when it was made after the types were read: the objects in a VARRAY were
 *   written as {@code [STRUCT]}. {@link #getArrayValue} fails instead of sending a LOB that was read as NULL (작업 1224,
 *   docs/chromite/oracle-new-types.md).
 * - 2026-12-29 Chromite: the type of the elements is known from the name of the array type where the driver gives no more
 *   (작업 1260, docs/chromite/array-text.md).
 * - 2026-12-29 Chromite: a NULL array has the element type that the name of its column's type tells. It had a default type
 *   (INTERVAL YEAR in H2), which is what the value editor made the new elements of (작업 1260, docs/chromite/array-text.md).
 */
public class JDBCCollection extends AbstractDatabaseList implements DBDValueCloneable {

    private static final Log log = Log.getLog(JDBCCollection.class);

    // The type of an inner array, VARCHAR(20) ARRAY: the digits are those of its elements, without them it is the elements' type
    private static final Pattern ARRAY_TYPE_NAME = Pattern.compile(".*\\sARRAY(?:\\s*\\[\\s*\\d+\\s*])?", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    // INTEGER ARRAY, INTEGER ARRAY[10], INTEGER[], INTEGER[3]
    private static final Pattern ARRAY_OF_TYPE_NAME = Pattern.compile(
        "(.+?)(?:\\s+ARRAY(?:\\s*\\[\\s*\\d+\\s*])?|\\s*\\[\\s*\\d*\\s*])", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // array(integer), array<int>, Array[Int8]
    private static final Pattern ARRAY_WITH_TYPE_NAME = Pattern.compile(
        "ARRAY\\s*(?:\\((.+)\\)|<(.+)>|\\[(.+)])", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TYPE_MODIFIERS = Pattern.compile("\\s*\\([^()]*\\)");

    private Object[] contents;
    private DBSDataType type;
    private DBDValueHandler valueHandler;
    private boolean modified;

    public JDBCCollection() {
    }

    public JDBCCollection(@NotNull DBRProgressMonitor monitor, DBSDataType type, DBDValueHandler valueHandler, @Nullable Object[] contents) {
        this.type = type;
        this.valueHandler = valueHandler;
        if (contents != null) {
            this.contents = new Object[contents.length];
            for (int i = 0; i < contents.length; i++) {
                Object value = contents[i];
                if (value instanceof DBDValueCloneable) {
                    try {
                        value = ((DBDValueCloneable) value).cloneValue(monitor);
                    } catch (DBCException ex) {
                        log.warn("Failed to clone value of type " + value.getClass().getName(), ex);
                    }
                }
                this.contents[i] = value;
            }
        } else {
            this.contents = null;
        }
    }

    @NotNull
    @Override
    public DBSDataType getComponentType() {
        return type;
    }

    @NotNull
    @Override
    public DBDValueHandler getComponentValueHandler() {
        return valueHandler;
    }

    @NotNull
    @Override
    public DBDValueCloneable cloneValue(@NotNull DBRProgressMonitor monitor) {
        return new JDBCCollection(monitor, type, valueHandler, contents);
    }

    @Nullable
    @Override
    public Object getRawValue() {
        return contents;
    }

    @Override
    public boolean isNull() {
        return contents == null;
    }

    @Override
    public boolean isModified() {
        return modified;
    }

    @Override
    public void release() {
        contents = null;
    }

    public String toString() {
        if (isNull()) {
            return DBConstants.NULL_VALUE_LABEL;
        } else {
            return makeArrayString(DBDDisplayFormat.NATIVE, '{', '}');
        }
    }

    /**
     * The elements' text between the brackets, separated by commas. A NULL element is NULL. In the display format (UI) an
     * element has the text it is edited with ({@link JDBCComplexValueHandler#getElementDisplayString}).
     * In the SQL format (NATIVE) and the edit format (EDIT), which the driver may read back, it has its native text: that
     * of a date/time is a SQL literal already (the contract SQLUtils.convertValueToSQL relies on too: {@code DATE '...'},
     * {@code TIMESTAMP '...'}, {@code '...'}), and a nested collection or structure is delimited by its own brackets: those
     * are written as they are. Other text is quoted unless it is a number or a boolean, its quotes doubled.
     * Bytes are the dialect's binary literal in every format: their display text is their characters, and those that can't be
     * shown would be lost.
     */
    @NotNull
    public String makeArrayString(@NotNull DBDDisplayFormat format, char ... brackets) {
        if (isNull()) {
            return SQLConstants.NULL_VALUE;
        }
        StringBuilder str = new StringBuilder(contents.length * 32);
        str.append(brackets[0]);
        for (int i = 0; i < contents.length; i++) {
            Object item = contents[i];
            if (i > 0) str.append(','); //$NON-NLS-1$
            if (DBUtils.isNullValue(item)) {
                str.append(SQLConstants.NULL_VALUE);
                continue;
            }
            if (item instanceof JDBCContentBytes) {
                str.append(valueHandler.getValueDisplayString(type, item, DBDDisplayFormat.NATIVE));
                continue;
            }
            if (format == DBDDisplayFormat.UI) {
                str.append(JDBCComplexValueHandler.getElementDisplayString(valueHandler, type, item, format));
                continue;
            }
            String itemString = valueHandler.getValueDisplayString(type, item, DBDDisplayFormat.NATIVE);
            if (type.getDataKind() == DBPDataKind.DATETIME || item instanceof DBDCollection || item instanceof DBDComposite) {
                str.append(itemString);
            } else {
                SQLUtils.appendValue(str, type, itemString.replace("'", "''")); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        str.append(brackets[1]);
        return str.toString();
    }

    @Override
    public int getItemCount() {
        return contents == null ? 0 : contents.length;
    }

    @Nullable
    @Override
    public Object getItem(int index) {
        return contents[index];
    }

    @Override
    public void setItem(int index, @Nullable Object value) {
        contents[index] = value;
        modified = true;
    }

    @Override
    public void setContents(@NotNull Object[] contents) {
        this.contents = contents;
        this.modified = true;
    }

    public Array getArrayValue() throws DBCException {
        if (contents == null) {
            return null;
        }
        Object[] attrs = new Object[contents.length];
        for (int i = 0; i < contents.length; i++) {
            attrs[i] = JDBCComplexValueHandler.getDriverValue(contents[i]);
        }
        final DBSDataType dataType = getComponentType();
        try (DBCSession session = DBUtils.openUtilSession(new VoidProgressMonitor(), dataType, "Create JDBC array")) {
            if (session instanceof Connection connection) {
                return connection.createArrayOf(dataType.getTypeName(), attrs);
            } else {
                return new JDBCArrayImpl(dataType.getTypeName(), dataType.getTypeID(), attrs);
            }
        } catch (Throwable e) {
            throw new DBCException("Error creating array", e);
        }
    }

    /////////////////////////////////////////////////////////////////////////////////////
    // Utilities
    /////////////////////////////////////////////////////////////////////////////////////

    @NotNull
    public static JDBCCollection makeCollectionFromArray(@NotNull JDBCSession session, @NotNull DBSTypedObject column, Array array) throws DBCException {
        // The types of a value are in the database, also when they were made after the types were read
        DBRProgressMonitor monitor = array == null ? session.getProgressMonitor() : new MissingObjectReadMonitor(session.getProgressMonitor());

        DBSDataType arrayType = null, elementType = null;
        JDBCDataSource dataSource = session.getDataSource();
        try {
            if (column instanceof DBSTypedObjectEx) {
                arrayType = ((DBSTypedObjectEx) column).getDataType();
            }
            if (arrayType == null) {
                if (column instanceof DBCAttributeMetaData) {
                    DBCEntityMetaData entityMetaData = ((DBCAttributeMetaData) column).getEntityMetaData();
                    if (entityMetaData != null) {
                        DBSEntity docEntity = DBUtils.getEntityFromMetaData(session.getProgressMonitor(), session.getExecutionContext(), entityMetaData);
                        if (docEntity != null) {
                            DBSEntityAttribute attribute = docEntity.getAttribute(session.getProgressMonitor(), ((DBCAttributeMetaData) column).getName());
                            if (attribute instanceof DBSTypedObjectEx) {
                                arrayType = ((DBSTypedObjectEx) attribute).getDataType();
                            }
                        }
                    }
                }
                if (arrayType == null) {
                    arrayType = dataSource.resolveDataType(monitor, column.getFullTypeName());
                }
            }
            if (arrayType != null) {
                elementType = arrayType.getComponentType(monitor);
            }
            if (elementType == null && array == null) {
                // No array to ask for the type of its elements
                String elementTypeName = getElementTypeName(column.getTypeName());
                elementType = elementTypeName == null ? null : dataSource.getLocalDataType(elementTypeName);
            }
        } catch (DBException e) {
            log.debug("Error getting array component type", e);
        }

        if (elementType == null) {
            try {
                if (array != null) {
                    String baseTypeName = array.getBaseTypeName();
                    if (baseTypeName != null) {
                        if (!ARRAY_TYPE_NAME.matcher(baseTypeName).matches()) {
                            // Strip type name [Presto, #6025]
                            baseTypeName = SQLUtils.stripColumnTypeModifiers(baseTypeName);
                        }
                        elementType = dataSource.resolveDataType(monitor, baseTypeName);
                    }
                }
            } catch (Exception e) {
                throw new DBCException("Error resolving data type", e);
            }
        }

        try {
            if (elementType == null && array == null) {
                // Null array of unknown type. Just make NULL read-only array
                String defDataTypeName = dataSource.getDefaultDataTypeName(DBPDataKind.OBJECT);
                DBSDataType defDataType = dataSource.getLocalDataType(defDataTypeName);
                DBDValueHandler defValueHandler = session.getDefaultValueHandler();
                return new JDBCCollection(monitor, defDataType, defValueHandler, null);
            }

            if (elementType != null) {
                try {
                    return makeCollectionFromArray(session, array, elementType);
                } catch (SQLException e) {
                    if (array == null) {
                        throw new DBCException(e, session.getExecutionContext());
                    }
                }
            }

            try {
                return makeCollectionFromResultSet(session, array, null);
            } catch (SQLException e) {
                try {
                    // Array of unknown type.
                    return makeCollectionFromJavaArray(session, array.getArray());
                } catch (SQLException ex) {
                    throw new DBCException(ex, session.getExecutionContext());
                }
            }
        } catch (DBException e) {
            throw new DBCException("Can't extract array data from JDBC array", e, session.getExecutionContext()); //$NON-NLS-1$
        }
    }

    @NotNull
    public static JDBCCollection makeCollectionFromJavaArray(@NotNull JDBCSession session, Object array) throws DBCException {
        DBSDataType elementType;
        DBPDataKind dataKind;
        DBPDataTypeProvider dataTypeProvider = session.getDataSource();
        if (array instanceof int[] || isBoxedObjectArray(array, Integer.class)) {
            dataKind = DBPDataKind.NUMERIC;
            elementType = dataTypeProvider.getLocalDataType(Types.INTEGER);
        } else if (array instanceof short[] || isBoxedObjectArray(array, Short.class)) {
            dataKind = DBPDataKind.NUMERIC;
            elementType = dataTypeProvider.getLocalDataType(Types.SMALLINT);
        } else if (array instanceof byte[] || isBoxedObjectArray(array, Byte.class)) {
            dataKind = DBPDataKind.NUMERIC;
            elementType = dataTypeProvider.getLocalDataType(Types.BINARY);
        } else if (array instanceof long[] || isBoxedObjectArray(array, Long.class)) {
            dataKind = DBPDataKind.NUMERIC;
            elementType = dataTypeProvider.getLocalDataType(Types.BIGINT);
        } else if (array instanceof float[] || isBoxedObjectArray(array, Float.class)) {
            dataKind = DBPDataKind.NUMERIC;
            elementType = dataTypeProvider.getLocalDataType(Types.FLOAT);
            if (elementType == null) {
                elementType = dataTypeProvider.getLocalDataType(Types.DOUBLE);
            }
        } else if (array instanceof double[] || isBoxedObjectArray(array, Double.class)) {
            dataKind = DBPDataKind.NUMERIC;
            elementType = dataTypeProvider.getLocalDataType(Types.DOUBLE);
            if (elementType == null) {
                elementType = dataTypeProvider.getLocalDataType(Types.FLOAT);
            }
        } else if (array instanceof BigDecimal[]) {
            dataKind = DBPDataKind.NUMERIC;
            elementType = dataTypeProvider.getLocalDataType(Types.DECIMAL);
        } else if (array instanceof boolean[] || isBoxedObjectArray(array, Boolean.class)) {
            dataKind = DBPDataKind.BOOLEAN;
            elementType = dataTypeProvider.getLocalDataType(Types.BOOLEAN);
        } else if (array instanceof String[]) {
            dataKind = DBPDataKind.STRING;
            elementType = dataTypeProvider.getLocalDataType(Types.VARCHAR);
        } else if (array instanceof Date[]) {
            dataKind = DBPDataKind.DATETIME;
            elementType = dataTypeProvider.getLocalDataType(Types.TIMESTAMP);
        } else {
            dataKind = DBPDataKind.OBJECT;
            elementType = dataTypeProvider.getLocalDataType(Types.STRUCT);
        }
        if (elementType == null) {
            try {
                String typeName = dataTypeProvider.getDefaultDataTypeName(dataKind);
                if (typeName != null) {
                    elementType = dataTypeProvider.getLocalDataType(typeName);
                }
            } catch (Exception e) {
                throw new DBCException("Error resolving default data type", e);
            }
        }

        try {
            if (elementType == null) {
                throw new DBCException("Can't resolve array element data type"); //$NON-NLS-1$
            }
            final DBDValueHandler elementValueHandler = DBUtils.findValueHandler(session, elementType);
            if (array == null) {
                return new JDBCCollection(session.getProgressMonitor(), elementType, elementValueHandler, null);
            }
            return makeCollectionFromJavaArray(session, elementType, elementValueHandler, array);
        } catch (DBException e) {
            throw new DBCException("Can't extract array data from Java array", e); //$NON-NLS-1$
        }
    }

    @NotNull
    public static JDBCCollection makeCollectionFromJavaCollection(@NotNull JDBCSession session, @NotNull DBSTypedObject column, Collection<?> coll) throws DBCException {
        DBPDataTypeProvider dataTypeProvider = session.getDataSource();
        DBPDataKind dataKind = DBPDataKind.OBJECT;
        DBSDataType elementType = dataTypeProvider.getLocalDataType(Types.STRUCT);
        if (elementType == null) {
            try {
                String typeName = dataTypeProvider.getDefaultDataTypeName(dataKind);
                if (typeName != null) {
                    elementType = dataTypeProvider.getLocalDataType(typeName);
                }
            } catch (Exception e) {
                throw new DBCException("Error resolving default data type", e);
            }
        }

        try {
            if (elementType == null) {
                throw new DBCException("Can't resolve array element data type"); //$NON-NLS-1$
            }
            final DBDValueHandler elementValueHandler = DBUtils.findValueHandler(session, elementType);
            return makeCollectionFromJavaArray(session, elementType, elementValueHandler, coll.toArray());
        } catch (DBException e) {
            throw new DBCException("Can't extract array data from Java array", e); //$NON-NLS-1$
        }
    }

    @NotNull
    private static JDBCCollection makeCollectionFromResultSet(@NotNull JDBCSession session, @NotNull Array array, @Nullable DBSDataType elementType) throws SQLException, DBException {
        ResultSet dbResult = array.getResultSet();
        if (dbResult == null) {
            throw new DBCException("JDBC array type was not resolved and result set was not provided by driver. Return NULL.");
        }
        DBDValueHandler valueHandler;
        if (elementType == null) {
            JDBCColumnMetaData itemMeta = new JDBCColumnMetaData(session.getDataSource(), dbResult.getMetaData(), 1);
            elementType = DBUtils.resolveDataType(session.getProgressMonitor(), session.getDataSource(), itemMeta.getTypeName());
            if (elementType == null) {
                elementType = new JDBCDataType(session.getDataSource(), itemMeta);
            }
            valueHandler = DBUtils.findValueHandler(session, itemMeta);
        } else {
            valueHandler = DBUtils.findValueHandler(session, elementType);
        }
        try {
            try (DBCResultSet resultSet = JDBCResultSetImpl.makeResultSet(
                session,
                null,
                dbResult,
                true
            )) {
                List<Object> data = new ArrayList<>();
                while (dbResult.next()) {
                    // Fetch second column - it contains value
                    data.add(valueHandler.fetchValueObject(session, resultSet, elementType, 1));
                }
                return new JDBCCollection(session.getProgressMonitor(), elementType, valueHandler, data.toArray());
            }
        } finally {
            try {
                dbResult.close();
            } catch (SQLException e) {
                log.debug("Can't close array result set", e); //$NON-NLS-1$
            }
        }
    }

    @NotNull
    private static JDBCCollection makeCollectionFromArray(@NotNull JDBCSession session, @Nullable Array array, @NotNull DBSDataType elementType) throws SQLException, DBCException {
        final DBDValueHandler elementValueHandler = DBUtils.findValueHandler(session, elementType);
        if (array == null) {
            return new JDBCCollection(session.getProgressMonitor(), elementType, elementValueHandler, null);
        }
        Object arrObject = array.getArray();
        return makeCollectionFromJavaArray(session, elementType, elementValueHandler, arrObject);
    }

    @NotNull
    private static JDBCCollection makeCollectionFromJavaArray(
            @NotNull JDBCSession session,
            @NotNull DBSDataType elementType,
            @NotNull DBDValueHandler elementValueHandler,
            @Nullable Object arrObject)
            throws DBCException
    {
        int arrLength = arrObject == null ? 0 : java.lang.reflect.Array.getLength(arrObject);
        Object[] contents = new Object[arrLength];
        Object itemValue;
        for (int i = 0; i < arrLength; i++) {
            Object item = java.lang.reflect.Array.get(arrObject, i);
            if (item != null && item.getClass().isArray() && elementType.getDataKind() != DBPDataKind.ARRAY && !isBinaryValue(elementType, item)) {
                // This may happen in case of multidimensional array
                itemValue = makeCollectionFromJavaArray(session, elementType, elementValueHandler, item);
            } else {
                itemValue = elementValueHandler.getValueFromObject(session, elementType, item, false, true);
            }
            contents[i] = itemValue;
        }
        return new JDBCCollection(session.getProgressMonitor(), elementType, elementValueHandler, contents);
    }

    /**
     * Whether bytes are the value of one element. Under a numeric element type they are the inner array of a
     * two-dimensional array of one-byte numbers.
     */
    private static boolean isBinaryValue(@NotNull DBSDataType elementType, @NotNull Object item) {
        return item instanceof byte[] && switch (elementType.getDataKind()) {
            case BINARY, CONTENT, OBJECT -> true;
            default -> false;
        };
    }

    private static boolean isBoxedObjectArray(@Nullable Object array, @NotNull Class<?> type) {
        if (array instanceof Object[] objectArray) {
            for (Object element : objectArray) {
                if (element != null) {
                    return type.isInstance(element);
                }
            }
        }
        return false;
    }

    /**
     * The name of the elements' type in the name of an array type, without its length. Most generic drivers list no array
     * types, so that the name of the column's type is all that tells it.
     *
     * @return null when the name doesn't tell it, or when the elements are arrays
     */
    @Nullable
    static String getElementTypeName(@NotNull String arrayTypeName) {
        String name = arrayTypeName.trim();
        Matcher matcher = ARRAY_WITH_TYPE_NAME.matcher(name);
        if (matcher.matches()) {
            name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
        } else {
            matcher = ARRAY_OF_TYPE_NAME.matcher(name);
            if (!matcher.matches()) {
                return null;
            }
            name = matcher.group(1);
        }
        name = name.trim();
        if (ARRAY_WITH_TYPE_NAME.matcher(name).matches() || ARRAY_OF_TYPE_NAME.matcher(name).matches()) {
            return null;
        }
        return TYPE_MODIFIERS.matcher(name).replaceAll("");
    }

    @NotNull
    public static DBDCollection makeCollectionFromString(
        @NotNull JDBCSession session,
        @NotNull DBSTypedObject column,
        String value
    ) throws DBCException {
        String stringType = DBUtils.getDefaultDataTypeName(session.getDataSource(), DBPDataKind.STRING);
        DBSDataType dataType = DBUtils.getLocalDataType(session.getDataSource(), stringType);
        DBDValueHandler valueHandler;
        if (dataType == null) {
            log.debug("String data type '" + stringType + "' not supported by database");
            valueHandler = session.getDataSource().getContainer().getDefaultValueHandler();
        } else {
            valueHandler = DBUtils.findValueHandler(session, dataType);
        }

        // Try to divide on string elements
        if (!CommonUtils.isEmpty(value)) {
            if (value.startsWith("[") && value.endsWith("]")) {
                List<String> items = DBUtils.convertArrayStringToList(value);

                return new JDBCCollectionString(session.getProgressMonitor(), dataType, valueHandler, column, value, items.toArray());
            }
        }
        return new JDBCCollectionString(session.getProgressMonitor(), dataType, valueHandler, column, value);
    }

    //////////////////////////////////////////
    // List implementation

    @Override
    public int size() {
        return getItemCount();
    }

    @Override
    public Object get(int index) {
        return getItem(index);
    }

}
