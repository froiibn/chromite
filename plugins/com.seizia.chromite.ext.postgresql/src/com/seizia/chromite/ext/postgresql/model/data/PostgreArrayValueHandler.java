/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.PostgreValueParser;
import com.seizia.chromite.ext.postgresql.model.PostgreCopyLoader;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreDataType;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCArrayValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCNumberValueHandler;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCDataType;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;

import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.HexFormat;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * PostgreArrayValueHandler
 *
 * 설계: the text of an array is PostgreSQL's array text, its elements quoted as the server quotes them. An element's text
 * is the one {@link #getElementText} gives: in the grid the text it is edited with, so a number has no grouping
 * comma that reads as the separator between elements; in the edit text the text the server would write, because the
 * whole text is read back element by element when one element is changed (F2, value panel).
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the grid text of an element was the grid text of a single value ({100,000} for 100000, 1.5 for
 *   1.50) (defect 457, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: the edit text writes dates and times in the server's form; in their display format, changing one
 *   element with F2 or the value panel saved every other time and timestamp element without its fraction digits
 *   (23:59:59.5 as 23:59:59) and a timetz/timestamptz element in the display format's offset. An element holding a tab or
 *   line break is quoted (only a space was), or it lost that character when the text was read back (defect 459,
 *   docs/chromite/swing-value-editors.md).
 * - 2026-12-28 Chromite: an element of bytes, XML or JSON has the text the server reads, in the grid and its edit text too; a
 *   transfer and a save stored the characters of {@code decode('…','hex')} and of "[XML]" in bytea[] and xml[] columns and in
 *   composites. A money element is quoted: {"$1,234.56"} became two elements. Dates and times in the SQL text have no quotes of
 *   their own. An array whose first number is not 1 ({@link PostgreBoundedCollection}) was one element of text[] with the whole
 *   text of the array. {@link #getServerText} for COPY (task 1063, docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글").
 * - 2026-12-29 Chromite: true and false are t and f in the server's text and the SQL text, as the server writes them (task 1199,
 *   the same document, "글자 열에 넣는 배열과 복합 값").
 * - 2026-12-30 Chromite: an empty text is NULL, as for numbers and dates. It became an array of one empty text: the import of an
 *   empty CSV cell stopped, or stored that array in text[] (task 1372, docs/chromite/array-text.md "빈 글").
 * - 2027-01-02 Chromite: an array of another database whose elements are values of Java (H2) is taken element by element
 *   ({@link #convertCollection}). Every one was refused (task 1215, docs/chromite/swing-data-transfer.md "H2와 PostgreSQL 사이의 배열").
 */
public class PostgreArrayValueHandler extends JDBCArrayValueHandler {
    public static final PostgreArrayValueHandler INSTANCE = new PostgreArrayValueHandler();
    private static final Log log = Log.getLog(PostgreArrayValueHandler.class);

    @Override
    protected Object fetchColumnValue(@NotNull DBCSession session, @NotNull JDBCResultSet resultSet, @NotNull DBSTypedObject type, int index) throws DBCException, SQLException {
        return super.fetchColumnValue(session, resultSet, type, index);
    }

    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object instanceof String text && text.isEmpty()) {
            // No array has this text: the server writes {} for an empty one and {""} for one with an empty text
            object = null;
        }
        if (object != null) {
            PostgreDataSource dataSource = (PostgreDataSource) session.getDataSource();
            final PostgreDataType arrayType = PostgreUtils.findDataType(session, dataSource, type);
            if (arrayType == null) {
                throw new DBCException("Can't resolve data type " + type.getFullTypeName());
            }

            PostgreDataType itemType = arrayType.getElementType(session.getProgressMonitor());
            if (itemType == null) {
                throw new DBCException("Array type " + arrayType.getFullTypeName() + " doesn't have a component type");
            }

            String className = object.getClass().getName();
            boolean isPgObject = PostgreUtils.isPgObject(dataSource, object);
            if (object instanceof String ||
                isPgObject ||
                className.equals(PostgreConstants.PG_ARRAY_CLASS)) {
                if (className.equals(PostgreConstants.PG_ARRAY_CLASS)) {
                    // Convert arrays to string representation (#7468)
                    // Otherwise we may have problems with domain types decoding (as they come in form of PgObject)
                    String strValue = object.toString();
                    return convertStringArrayToCollection(session, arrayType, itemType, strValue);
                } else if (isPgObject) {
                    final Object value = PostgreUtils.extractPGObjectValue(object, dataSource);
                    if (value instanceof String stringValue) {
                        return convertStringArrayToCollection(session, arrayType, itemType, stringValue);
                    } else {
                        log.error("Can't parse array");
                        return new JDBCCollection(
                            session.getProgressMonitor(), itemType,
                            DBUtils.findValueHandler(session, itemType),
                            value == null ? null : new Object[] {value}
                        );
                    }
                } else {
                    return convertStringArrayToCollection(session, arrayType, itemType, (String) object);
                }
            } else if (object instanceof Object[] objects) {
                return new JDBCCollection(
                    session.getProgressMonitor(),
                    itemType,
                    DBUtils.findValueHandler(session, itemType),
                    objects
                );
            } else if (object instanceof JDBCCollection collection && !collection.isNull()
                && !(collection.getComponentType() instanceof PostgreDataType)
            ) {
                // A VARRAY of Oracle may have strings and numbers too, so the values don't tell its database. Its types are not of the
                // common class, which the databases with arrays of plain values use
                JDBCCollection converted = collection.getComponentType() instanceof JDBCDataType<?>
                    ? convertCollection(session, itemType, collection) : null;
                if (converted == null) {
                    throw DBValueFormatting.getNotBoundError(collection, type);
                }
                return converted;
            }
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
        if (value instanceof DBDCollection collection && !collection.isNull()) {
            statement.setObject(paramIndex, getServerText(paramType, this, value), Types.OTHER);
        } else {
            super.bindParameter(session, statement, paramType, paramIndex, value);
        }
    }

    /**
     * The same array with the elements that PostgreSQL would give.
     *
     * @return null if an element is not a value of {@code itemType}
     */
    @Nullable
    private static JDBCCollection convertCollection(
        @NotNull DBCSession session,
        @NotNull PostgreDataType itemType,
        @NotNull JDBCCollection source
    ) throws DBCException {
        DBDValueHandler itemHandler = DBUtils.findValueHandler(session, itemType);
        Object[] items = new Object[source.getItemCount()];
        for (int i = 0; i < items.length; i++) {
            Object item = source.getItem(i);
            if (DBUtils.isNullValue(item)) {
                continue;
            }
            // The inner arrays have the type of the outer one
            items[i] = item instanceof JDBCCollection inner
                ? convertCollection(session, itemType, inner) : convertElement(session, itemType, itemHandler, source, item);
            if (items[i] == null) {
                return null;
            }
        }
        return new JDBCCollection(session.getProgressMonitor(), itemType, itemHandler, items);
    }

    @Nullable
    private static Object convertElement(
        @NotNull DBCSession session,
        @NotNull PostgreDataType type,
        @NotNull DBDValueHandler handler,
        @NotNull JDBCCollection source,
        @NotNull Object item
    ) throws DBCException {
        Object value = item;
        if (item instanceof DBDContent content) {
            value = ContentUtils.isTextContent(content)
                ? ContentUtils.getContentStringValue(session.getProgressMonitor(), content)
                : ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content);
        }
        String typeName = PostgreUtils.getValueTypeName(type);
        DBPDataKind sourceKind = source.getComponentType().getDataKind();
        boolean instant = item instanceof Timestamp
            && source.getComponentValueHandler() instanceof DBDInstantValueHandler instantHandler
            && instantHandler.getInstantText(source.getComponentType(), item) != null;
        boolean known = switch (value) {
            // The NaN of a DECFLOAT of H2 is a text
            case String text when sourceKind == DBPDataKind.NUMERIC -> handler instanceof JDBCNumberValueHandler;
            case String text -> type.getDataKind() == DBPDataKind.STRING
                || handler instanceof PostgreJSONValueHandler || handler instanceof PostgreXMLValueHandler;
            case Number number -> handler instanceof JDBCNumberValueHandler && number.getClass().getName().startsWith("java.");
            case Boolean flag -> type.getDataKind() == DBPDataKind.BOOLEAN;
            case UUID uuid -> PostgreConstants.TYPE_UUID.equals(typeName);
            case byte[] bytes -> PostgreConstants.TYPE_BYTEA.equals(typeName);
            case java.sql.Date date -> type.getTypeID() == Types.DATE;
            case LocalDate date -> type.getTypeID() == Types.DATE;
            case Time time -> PostgreConstants.TYPE_TIME.equals(typeName);
            case LocalTime time -> PostgreConstants.TYPE_TIME.equals(typeName);
            case OffsetTime time -> PostgreConstants.TYPE_TIMETZ.equals(typeName);
            case Timestamp timestamp -> (instant ? PostgreConstants.TYPE_TIMESTAMPTZ : PostgreConstants.TYPE_TIMESTAMP).equals(typeName);
            case LocalDateTime dateTime -> PostgreConstants.TYPE_TIMESTAMP.equals(typeName);
            case OffsetDateTime dateTime -> PostgreConstants.TYPE_TIMESTAMPTZ.equals(typeName);
            case null, default -> false;
        };
        if (!known) {
            return null;
        }
        Object element = handler.getValueFromObject(session, type, value instanceof UUID ? value.toString() : value, false, false);
        return DBUtils.isNullValue(element) ? null : element;
    }

    private JDBCCollection convertStringArrayToCollection(@NotNull DBCSession session, @NotNull PostgreDataType arrayType, @NotNull PostgreDataType itemType, @NotNull String strValue) throws DBCException {
        int boundsLength = PostgreBoundedCollection.getBoundsLength(strValue);
        Object parsedArray = PostgreValueParser.convertStringToValue(session, arrayType, strValue.substring(boundsLength));
        if (parsedArray instanceof Object[] items && boundsLength > 0) {
            return new PostgreBoundedCollection(session.getProgressMonitor(), itemType, DBUtils.findValueHandler(session, itemType),
                items, PostgreBoundedCollection.parseLowerBounds(strValue.substring(0, boundsLength)));
        } else if (parsedArray instanceof Object[]) {
            return new JDBCCollection(session.getProgressMonitor(), itemType, DBUtils.findValueHandler(session, itemType), (Object[]) parsedArray);
        } else {
            log.error("Can't parse array");
            return new JDBCCollection(session.getProgressMonitor(), itemType, DBUtils.findValueHandler(session, itemType), new Object[]{parsedArray});
        }
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (!DBUtils.isNullValue(value) && value instanceof DBDCollection collection) {
            return convertArrayToString(column, collection, format, true);
        }

        return super.getValueDisplayString(column, value, format);
    }

    @NotNull
    private String convertArrayToString(
        @NotNull DBSTypedObject column,
        @NotNull DBDCollection collection,
        @NotNull DBDDisplayFormat format,
        boolean quoteMembers
    ) {
        final StringJoiner output = new StringJoiner(
            PostgreUtils.getArrayDelimiter(collection.getComponentType()), "{", "}");

        for (int i = 0; i < collection.getItemCount(); i++) {
            final Object item = collection.getItem(i);
            final String member;

            if (item instanceof DBDCollection nested) {
                member = convertArrayToString(column, nested, format, quoteMembers);
            } else {
                final PostgreDataType componentType = (PostgreDataType) collection.getComponentType();
                final DBDValueHandler componentHandler = collection.getComponentValueHandler();
                member = getArrayMemberDisplayString(componentType, componentHandler, item, format, quoteMembers);
            }

            output.add(member);
        }

        return collection instanceof PostgreBoundedCollection bounded ? bounded.getBounds() + output : output.toString();
    }

    @NotNull
    private static String getArrayMemberDisplayString(
        @NotNull DBSTypedObject type,
        @NotNull DBDValueHandler handler,
        @Nullable Object value,
        @NotNull DBDDisplayFormat format,
        boolean quoteMembers
    ) {
        if (DBUtils.isNullValue(value)) {
            return SQLConstants.NULL_VALUE;
        }

        final String string = getElementText(type, handler, value, format);

        if (quoteMembers && isQuotingRequired(type, string)) {
            return '"' + string.replaceAll("[\\\\\"]", "\\\\$0") + '"';
        }

        return string;
    }

    /**
     * The text of a non-NULL value as the server reads it, not in SQL: a parameter, or a cell of COPY ({@link PostgreCopyLoader}).
     *
     * @throws DBCException the value has no such text; any other text would be stored as the value
     */
    @NotNull
    public static String getServerText(@NotNull DBSTypedObject type, @NotNull DBDValueHandler handler, @NotNull Object value)
        throws DBCException {
        if (value instanceof DBDComposite && !(value instanceof JDBCComposite)
            || value instanceof DBDCollection collection && !(collection.getComponentType() instanceof PostgreDataType)
        ) {
            // Of another database
            throw DBValueFormatting.getNotBoundError(value, type);
        }
        try {
            return getElementText(type, handler, value, DBDDisplayFormat.NATIVE);
        } catch (IllegalStateException e) {
            String column = type instanceof DBSAttributeBase attribute ? "column '" + attribute.getName() + "'" : type.getFullTypeName();
            throw new DBCException("Can't write the value of " + column + ": " + e.getMessage(), e);
        }
    }

    /**
     * The text of a non-NULL element of an array or composite (also {@link PostgreStructValueHandler}) shown in
     * {@code format}, before the container quotes it.
     * <p>
     * The edit text (EDIT: the value panel, F2, a nested value in the array and structure dialog) is read back element by
     * element ({@link PostgreValueParser}) when the text is applied, also the elements nobody changed: a date or time
     * is written in the server's form ({@link PostgreDateTimeValueHandler#getServerText}), which is read back with every
     * fraction digit and offset; its display format shows only part of it ('23:59:59' for 23:59:59.5). Other elements
     * have their edit text, which their handler reads back. The SQL text (NATIVE) is that text in quotes, so its dates and
     * times are in the server's form too. The display text (UI) has the text {@link #getElementFormat} gives. Bytes, XML and
     * JSON are written as the server reads them in every format: their own texts call a function, are the characters of the
     * bytes, or only name the type.
     */
    @NotNull
    static String getElementText(
        @NotNull DBSTypedObject type,
        @NotNull DBDValueHandler handler,
        @NotNull Object value,
        @NotNull DBDDisplayFormat format
    ) {
        if (format != DBDDisplayFormat.UI && handler instanceof PostgreDateTimeValueHandler dateTimeHandler) {
            return dateTimeHandler.getServerText(type, value);
        }
        if (format == DBDDisplayFormat.NATIVE && value instanceof Boolean flag) {
            // The server reads other words too, but a text column gets this text, and the server's own has these
            return flag ? "t" : "f"; //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (value instanceof DBDContent content) {
            try {
                return getContentText(content);
            } catch (DBCException e) {
                if (format != DBDDisplayFormat.UI) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
                log.debug("Error reading the contents of a value", e);
            }
        }
        return handler.getValueDisplayString(type, value, getElementFormat(format, value));
    }

    @NotNull
    private static String getContentText(@NotNull DBDContent content) throws DBCException {
        // The contents of a value of PostgreSQL are in memory or in a local file
        VoidProgressMonitor monitor = new VoidProgressMonitor();
        if (ContentUtils.isTextContent(content)) {
            String text = ContentUtils.getContentStringValue(monitor, content);
            if (text != null) {
                return text;
            }
        } else {
            byte[] bytes = ContentUtils.getContentBinaryValue(monitor, content);
            if (bytes != null) {
                return PostgreConstants.BYTEA_HEX_PREFIX + HexFormat.of().formatHex(bytes);
            }
        }
        throw new DBCException("The contents can't be read");
    }

    /**
     * @see <a href="https://www.postgresql.org/docs/current/arrays.html#ARRAYS-IO">8.15.6. Array Input and Output Syntax</a>
     */
    private static boolean isQuotingRequired(@NotNull DBSTypedObject type, @NotNull String value) {
        if (type.getDataKind() == DBPDataKind.ARRAY) {
            return false;
        }

        if (value.isEmpty() || value.equalsIgnoreCase(SQLConstants.NULL_VALUE)) {
            return true;
        }

        for (int index = 0; index < value.length(); index++) {
            switch (value.charAt(index)) {
                case '{':
                case '}':
                case '"':
                case ',':
                case '\\':
                    return true;
                default:
                    break;
            }
            // Any white space, as the server quotes it: unquoted, a tab or line break is dropped when the text is read
            // (at the ends by the server, everywhere by PostgreValueParser.parseArrayString)
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }

        return value.contains(PostgreUtils.getArrayDelimiter(type));
    }
}
