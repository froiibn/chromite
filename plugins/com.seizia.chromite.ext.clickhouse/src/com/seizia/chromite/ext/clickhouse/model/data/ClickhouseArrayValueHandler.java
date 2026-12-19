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
package com.seizia.chromite.ext.clickhouse.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.clickhouse.ClickhouseTypeParser;
import com.seizia.chromite.ext.clickhouse.model.ClickhouseArrayType;
import com.seizia.chromite.ext.clickhouse.model.ClickhouseDataSource;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.data.DBDComposite;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCArrayValueHandler;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.Array;
import java.sql.SQLException;
import java.util.*;

/**
 * ClickHouse Array value handler.
 *
 * 설계: the text of an array, a map and a tuple ({@link ClickhouseStructValueHandler}) is ClickHouse's own text of the value,
 * that of an array and a tuple also a literal its SQL reads: strings and dates in single quotes, a quote, backslash or
 * control character inside escaped with a backslash as ClickHouse writes them ({@code ['a,b','O\'Brien','tab\there']}), a
 * map {@code {'k':1}}, a tuple {@code (1,'a')}. The SQL text (NATIVE) of a map is the call of the function that makes one,
 * {@code map('k',1)}; that of a date or time element is its handler's literal, already quoted. An element's text is in the
 * format {@link #getElementFormat} gives: in the grid the text it is edited with, so a number has no grouping comma that
 * reads as the separator between elements. Array text typed in a cell (F2) is split into its elements by the same rules
 * ({@link ValueTextReader}); each element stays a string, as the model has made array text until now, because the binding
 * of other values can't be checked without a server. Map text typed in a cell is refused with a message: a map value is
 * bound as its list of entries (JDBCArrayValueHandler binds a collection that is not a JDBC array by its raw value), not
 * as a map, so a map made of text would send the driver a value it can't take as a map, which can't be checked without a
 * server either.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: the error of an array type that can't be resolved keeps its cause (the parser's error was lost)
 *   (defect 451, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: the grid text of an element was the grid text of a single value ([1,234,5] for 1234 and 5, 1.5
 *   for 1.50) (defect 472, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: a quote inside a string element is escaped ('O'Brien' ended the string), a date or time element is
 *   quoted once in the SQL text (''2020-05-17''), array text typed in a cell is split with its quotes and brackets (every
 *   comma split an element, single quotes stayed in the value), a map is written as
 *   ClickHouse's map text and the map() call (it was Java text, [{Key:a,b, Value:1}]) (defect 474,
 *   docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: Map text typed in a cell is refused with a message (the type parser cast the text to a map, a
 *   ClassCastException) (defect 485, docs/chromite/swing-value-editors.md).
 */
public class ClickhouseArrayValueHandler extends JDBCArrayValueHandler {
    private static final Log log = Log.getLog(ClickhouseArrayValueHandler.class);

    public static final ClickhouseArrayValueHandler INSTANCE = new ClickhouseArrayValueHandler();
    public static final String ARRAY_DELIMITER = ",";
    public static final String ARRAY_PREFIX = "[";
    public static final String ARRAY_SUFFIX = "]";
    // Characters that would make an element's text read as more than one value or as another kind of value
    public static final Set<Character> QUOTED_CHARS = Set.of('[', ']', '(', ')', '{', '}', '\'', '"', ' ', '\\');
    private static final String MAP_PREFIX = "{";
    private static final String MAP_SUFFIX = "}";
    private static final String MAP_KEY_DELIMITER = ":";
    private static final String MAP_FUNCTION_PREFIX = "map(";
    private static final String FUNCTION_SUFFIX = ")";

    @Override
    protected boolean convertSingleValueToArray() {
        return false;
    }

    @Override
    protected boolean useGetArray(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return true;
    }

    @Override
    protected boolean useSetArray(@NotNull DBCSession session, @NotNull DBSTypedObject type) {
        return true;
    }

    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException {
        final String typeName = type.getTypeName();
        if (typeName.startsWith("Map")) {
            return ClickhouseStructValueHandler.INSTANCE.getValueFromObject(session, type, resultSet.getObject(index), false, false);
        }

        // Remove after https://github.com/ClickHouse/clickhouse-java/issues/2711 is fixed
        try {
            return super.fetchColumnValue(session, resultSet, type, index);
        } catch (SQLException exception) {
            String lowerCaseTypename = type.getTypeName().toLowerCase();
            if (lowerCaseTypename.contains("ipv4")
                || lowerCaseTypename.contains("ipv6")
                || lowerCaseTypename.contains("uuid")
                || lowerCaseTypename.contains("map")
            ) {
                log.warn("Falling back to getString() for type " + type.getTypeName(), exception);
                return getValueFromObject(session, type, resultSet.getString(index), false, false);
            } else {
                throw exception;
            }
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
        final String typeName = type.getTypeName();
        if (typeName.startsWith("Map")) {
            if (object instanceof String) {
                // Text typed in a cell: a map made of it would be bound as its list of entries (JDBCArrayValueHandler),
                // which the driver can't take as a map, and that binding can't be checked without a server
                throw new DBCException("ClickHouse Map values can't be changed as text; change them with an SQL statement");
            }
            return ClickhouseStructValueHandler.INSTANCE.getValueFromObject(session, type, object, copy, validateValue);
        }
        if (object == null) {
            return super.getValueFromObject(session, type, object, copy, validateValue);
        }

        ClickhouseArrayType arrayType = getArrayType(session, type);
        DBSDataType itemType = arrayType.getComponentType(session.getProgressMonitor());
        if (itemType == null) {
            throw new DBCException("Array type " + arrayType.getFullTypeName() + " doesn't have a component type");
        }

        if (object instanceof List<?> list) {
            return makeCollectionFromNestedJavaCollection((JDBCSession) session, itemType, list);
        } else if (object instanceof Array array && itemType.getName().startsWith("Tuple")) {
            // Tuples are represented as Object[] and need to be handled separately to avoid confusion with nested arrays
            return makeCollectionFromTupleArray(session, itemType, array);
        } else if (object instanceof String string && string.startsWith(ARRAY_PREFIX) && string.endsWith(ARRAY_SUFFIX)) {
            return makeCollectionFromText((JDBCSession) session, string);
        }

        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    @NotNull
    private Object makeCollectionFromNestedJavaCollection(
        @NotNull JDBCSession session,
        @NotNull DBSDataType itemType,
        Collection<?> collection
    ) throws DBCException {
        try {
            if (itemType instanceof ClickhouseArrayType arrayItemType) {
                List<Object> convertedItems = new ArrayList<>(collection.size());
                for (Object item : collection) {
                    if (item instanceof Collection<?> collectionItem) {
                        convertedItems.add(makeCollectionFromNestedJavaCollection(session, arrayItemType, collectionItem));
                    } else {
                        DBDValueHandler valueHandler = DBUtils.findValueHandler(session, arrayItemType);
                        convertedItems.add(
                            valueHandler.getValueFromObject(session, arrayItemType, item, false, true)
                        );
                    }
                }

                DBDValueHandler valueHandler = DBUtils.findValueHandler(session, arrayItemType);
                return new JDBCCollection(
                    session.getProgressMonitor(),
                    arrayItemType.getComponentType(session.getProgressMonitor()),
                    valueHandler,
                    convertedItems.toArray()
                );
            } else {
                DBDValueHandler valueHandler = DBUtils.findValueHandler(session, itemType);
                return new JDBCCollection(
                    session.getProgressMonitor(),
                    itemType,
                    valueHandler,
                    collection.toArray()
                );
            }
        } catch (DBException e) {
            throw new DBCException("Can't extract array data from Java array", e);
        }
    }

    /**
     * An array of the text typed in a cell (F2): its elements split by ClickHouse's quoting ({@link ValueTextReader}), each a
     * string, in a collection of the database's string type, as the model makes one of array text
     * ({@code JDBCCollection.makeCollectionFromString}). The values and the type stay those the driver was given until now:
     * without a server the binding of typed values can't be checked.
     */
    @NotNull
    private static Object makeCollectionFromText(@NotNull JDBCSession session, @NotNull String text) throws DBCException {
        final DBPDataSource dataSource = session.getDataSource();
        final DBSDataType stringType = DBUtils.getLocalDataType(
            dataSource,
            DBUtils.getDefaultDataTypeName(dataSource, DBPDataKind.STRING)
        );
        final DBDValueHandler stringHandler = stringType == null
            ? dataSource.getContainer().getDefaultValueHandler()
            : DBUtils.findValueHandler(session, stringType);
        final Object[] elements = new ValueTextReader(text).readArray().toArray();
        return new JDBCCollection(session.getProgressMonitor(), stringType, stringHandler, elements);
    }

    @NotNull
    @Override
    public String getValueDisplayString(
        @NotNull DBSTypedObject column,
        Object value,
        @NotNull DBDDisplayFormat format
    ) {
        if (!DBUtils.isNullValue(value) && value instanceof JDBCCollection collection) {
            final StringJoiner output = new StringJoiner(ARRAY_DELIMITER, ARRAY_PREFIX, ARRAY_SUFFIX);

            for (int i = 0; i < collection.getItemCount(); i++) {
                final Object item = collection.getItem(i);
                final String member;

                if (item instanceof DBDCollection) {
                    member = getArrayMemberDisplayString(column, this, item, format);
                } else {
                    final DBSDataType componentType = collection.getComponentType();
                    final DBDValueHandler componentHandler = collection.getComponentValueHandler();
                    member = getArrayMemberDisplayString(componentType, componentHandler, item, getElementFormat(format, item));
                }

                output.add(member);
            }

            return output.toString();
        }
        if (value instanceof ClickhouseMapValue map && !map.isNull()) {
            try {
                return getMapDisplayString(map, format);
            } catch (DBCException e) {
                log.debug("Can't read map entry", e);
            }
        }

        return super.getValueDisplayString(column, value, format);
    }

    /**
     * A map as ClickHouse writes it ({@code {'k':1,'l':NULL}}), in SQL text the {@code map('k',1,'l',NULL)} call.
     */
    @NotNull
    private static String getMapDisplayString(@NotNull ClickhouseMapValue map, @NotNull DBDDisplayFormat format) throws DBCException {
        final boolean sqlText = format == DBDDisplayFormat.NATIVE;
        final StringJoiner output = new StringJoiner(
            ARRAY_DELIMITER,
            sqlText ? MAP_FUNCTION_PREFIX : MAP_PREFIX,
            sqlText ? FUNCTION_SUFFIX : MAP_SUFFIX
        );
        for (int i = 0; i < map.getItemCount(); i++) {
            final DBDComposite entry = (DBDComposite) map.getItem(i);
            final DBSAttributeBase[] attributes = entry.getAttributes();
            output.add(getCompositeMemberDisplayString(entry, attributes[0], format)
                + (sqlText ? ARRAY_DELIMITER : MAP_KEY_DELIMITER)
                + getCompositeMemberDisplayString(entry, attributes[1], format));
        }
        return output.toString();
    }

    /**
     * The text of an attribute of a tuple or of a map entry, as an array element is written.
     */
    @NotNull
    static String getCompositeMemberDisplayString(
        @NotNull DBDComposite composite,
        @NotNull DBSAttributeBase attribute,
        @NotNull DBDDisplayFormat format
    ) throws DBCException {
        final Object value = composite.getAttributeValue(attribute);
        final DBDValueHandler handler = DBUtils.findValueHandler(composite.getDataType().getDataSource(), attribute);
        return getArrayMemberDisplayString(attribute, handler, value, getElementFormat(format, value));
    }

    @NotNull
    private static String getArrayMemberDisplayString(
        @NotNull DBSTypedObject type,
        @NotNull DBDValueHandler handler,
        @Nullable Object value,
        @NotNull DBDDisplayFormat format
    ) {
        if (DBUtils.isNullValue(value)) {
            return SQLConstants.NULL_VALUE;
        }

        final String string = handler.getValueDisplayString(type, value, format);

        if (value instanceof DBDComplexValue) {
            // A nested array, map or tuple is delimited by its own brackets
            return string;
        }
        if (format == DBDDisplayFormat.NATIVE && type.getDataKind() == DBPDataKind.DATETIME
            && string.length() >= 2 && string.startsWith("'") && string.endsWith("'")) {
            // The SQL text of a date or time is a literal already
            return string;
        }
        if (isQuotingRequired(type, string)) {
            return quoteString(string);
        }

        return string;
    }

    /**
     * A string literal as ClickHouse writes one: a quote, a backslash and a control character escaped with a backslash, so
     * the text stays on one line.
     */
    @NotNull
    private static String quoteString(@NotNull String value) {
        final StringBuilder literal = new StringBuilder(value.length() + 2).append('\'');
        for (int index = 0; index < value.length(); index++) {
            final char c = value.charAt(index);
            switch (c) {
                case '\'' -> literal.append("\\'");
                case '\\' -> literal.append("\\\\");
                case '\b' -> literal.append("\\b");
                case '\f' -> literal.append("\\f");
                case '\n' -> literal.append("\\n");
                case '\r' -> literal.append("\\r");
                case '\t' -> literal.append("\\t");
                case '\0' -> literal.append("\\0");
                default -> literal.append(c);
            }
        }
        return literal.append('\'').toString();
    }

    private static boolean isQuotingRequired(@NotNull DBSTypedObject type, @NotNull String value) {
        switch (type.getDataKind()) {
            case ARRAY:
            case NUMERIC:
                return false;
            case STRING:
            case DATETIME:
            case UNKNOWN:
                return true;
            default:
                break;
        }

        if (value.isEmpty() || value.equalsIgnoreCase(SQLConstants.NULL_VALUE)) {
            return true;
        }

        for (int index = 0; index < value.length(); index++) {
            if (QUOTED_CHARS.contains(value.charAt(index))) {
                return true;
            }
        }

        return value.contains(ARRAY_DELIMITER);
    }

    @NotNull
    private Object makeCollectionFromTupleArray(
        @NotNull DBCSession session,
        @NotNull DBSDataType itemType,
        @NotNull Array array
    ) {
        DBDValueHandler valueHandler = DBUtils.findValueHandler(session, itemType);
        try {
            ArrayList<Object> tuples = new ArrayList<>();
            for (Object tuple : (Object[]) array.getArray()) {
                Object value = valueHandler.getValueFromObject(session, itemType, tuple, false, false);
                tuples.add(value);
            }
            return new JDBCCollection(
                session.getProgressMonitor(),
                itemType,
                valueHandler,
                tuples.toArray()
            );
        } catch (DBCException | SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @NotNull
    private ClickhouseArrayType getArrayType(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type
    ) throws DBCException {
        ClickhouseArrayType arrayType;
        try {
            arrayType = (ClickhouseArrayType) ClickhouseTypeParser.getType(
                session.getProgressMonitor(),
                (ClickhouseDataSource) session.getDataSource(),
                type.getFullTypeName()
            );
        } catch (DBException e) {
            throw new DBCException("Can't resolve array data type " + type.getFullTypeName(), e);
        }
        if (arrayType == null) {
            throw new DBCException("Can't resolve array data type " + type.getFullTypeName());
        }
        return arrayType;
    }

    /**
     * Splits the text of a ClickHouse array as ClickHouse writes it and as {@link #getValueDisplayString} writes it into the
     * texts of its elements: a string in single or double quotes is its text (backslash escapes and a doubled quote as
     * ClickHouse reads them), {@code NULL} is null, a nested array {@code [..]}, tuple {@code (..)} or map {@code {..}} is its
     * text as written (its quotes and brackets checked), other text (a number, a boolean, a bare string of a driver's text)
     * the text up to the next delimiter, without surrounding spaces.
     */
    static final class ValueTextReader {
        private final String text;
        private int position;

        ValueTextReader(@NotNull String text) {
            this.text = text;
        }

        @NotNull
        List<String> readArray() throws DBCException {
            skipSpaces();
            if (position >= text.length() || text.charAt(position) != '[') {
                throw error("'[' expected");
            }
            position++;
            final List<String> elements = new ArrayList<>();
            skipSpaces();
            if (position < text.length() && text.charAt(position) == ']') {
                position++;
            } else {
                while (true) {
                    elements.add(readElement(",]"));
                    final char next = nextDelimiter();
                    if (next == ']') {
                        break;
                    } else if (next != ',') {
                        throw error("',' or ']' expected");
                    }
                }
            }
            skipSpaces();
            if (position < text.length()) {
                throw error("unexpected text after the array");
            }
            return elements;
        }

        @Nullable
        private String readElement(@NotNull String delimiters) throws DBCException {
            skipSpaces();
            if (position >= text.length()) {
                throw error("value expected");
            }
            final char c = text.charAt(position);
            if (c == '[' || c == '(' || c == '{') {
                final int start = position;
                skipNested();
                return text.substring(start, position);
            } else if (c == '\'' || c == '"') {
                return readQuoted(c);
            } else {
                return readBare(delimiters);
            }
        }

        /**
         * Moves over a nested array, tuple or map, checking its quotes and brackets. Its elements are separated by commas, a
         * map's key and value by a colon.
         */
        private void skipNested() throws DBCException {
            final char open = text.charAt(position++);
            final char close = open == '[' ? ']' : open == '(' ? ')' : '}';
            final String delimiters = open == '{' ? ",:}" : "," + close;
            skipSpaces();
            if (position < text.length() && text.charAt(position) == close) {
                position++;
                return;
            }
            while (true) {
                readElement(delimiters);
                final char next = nextDelimiter();
                if (next == close) {
                    return;
                } else if (next != ',' && !(open == '{' && next == ':')) {
                    throw error("',' or '" + close + "' expected");
                }
            }
        }

        @NotNull
        private String readQuoted(char quote) throws DBCException {
            position++;
            final StringBuilder value = new StringBuilder();
            while (position < text.length()) {
                final char c = text.charAt(position++);
                if (c == '\\') {
                    if (position >= text.length()) {
                        break;
                    }
                    appendEscaped(value, text.charAt(position++));
                } else if (c != quote) {
                    value.append(c);
                } else if (position < text.length() && text.charAt(position) == quote) {
                    // A doubled quote is the quote
                    value.append(quote);
                    position++;
                } else {
                    return value.toString();
                }
            }
            throw error("closing quote expected");
        }

        private void appendEscaped(@NotNull StringBuilder value, char c) throws DBCException {
            switch (c) {
                case 'b' -> value.append('\b');
                case 'f' -> value.append('\f');
                case 'n' -> value.append('\n');
                case 'r' -> value.append('\r');
                case 't' -> value.append('\t');
                case '0' -> value.append('\0');
                case 'a' -> value.append('\u0007');
                case 'v' -> value.append('\u000B');
                case 'x' -> {
                    if (position + 2 > text.length()) {
                        throw error("two hexadecimal digits expected");
                    }
                    try {
                        value.append((char) Integer.parseInt(text.substring(position, position + 2), 16));
                    } catch (NumberFormatException e) {
                        throw error("two hexadecimal digits expected");
                    }
                    position += 2;
                }
                // Any other character after a backslash is that character (\', \\, \")
                default -> value.append(c);
            }
        }

        @Nullable
        private String readBare(@NotNull String delimiters) {
            final int start = position;
            while (position < text.length() && delimiters.indexOf(text.charAt(position)) < 0) {
                position++;
            }
            final String value = text.substring(start, position).trim();
            return value.equalsIgnoreCase(SQLConstants.NULL_VALUE) ? null : value;
        }

        private char nextDelimiter() throws DBCException {
            skipSpaces();
            if (position >= text.length()) {
                throw error("unexpected end");
            }
            return text.charAt(position++);
        }

        private void skipSpaces() {
            while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
                position++;
            }
        }

        @NotNull
        private DBCException error(@NotNull String message) {
            return new DBCException("Can't read ClickHouse value text at position " + (position + 1) + ": " + message);
        }
    }
}
