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
package com.seizia.chromite.ext.postgresql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.model.PostgreDataType;
import com.seizia.chromite.ext.postgresql.model.PostgreDataTypeAttribute;
import com.seizia.chromite.ext.postgresql.model.PostgreTypeType;
import com.seizia.chromite.ext.postgresql.model.data.PostgreBitStringValueHandler;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCStructImpl;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCompositeStatic;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBSTypedObjectEx;
import org.jkiss.utils.CommonUtils;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Struct;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * Reads the text form of PostgreSQL arrays and composites into values.
 *
 * 설계: each element and attribute is read with its own declared type, as the driver reads a column of that type, so
 * that a value shown, written into SQL and saved again is the value the database holds. Composite text is written by
 * {@code PostgreStructValueHandler} with the value handler of each attribute, not here.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: numeric (and decimal) text is read exactly ({@link #parseNumeric}); it was read as a double,
 *   so a numeric attribute 127 showed and was written as 127.0, 1.50 as 1.5, and long values were cut. The composite
 *   writer of this class (CSV text of {@code toString} values) is removed: it wrote arrays unquoted (defect 434,
 *   docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: composite text is split into its fields by the server's record rules ({@link #parseRecordFields});
 *   it was read as a CSV line, which turned a CR LF or a lone CR inside a member into LF, so saving a composite after
 *   changing another member changed that member too (defect 465, docs/chromite/swing-value-editors.md).
 * - 2026-12-19 Chromite: the CSV line reader of function argument defaults ({@code parseSingleObject}) is removed; they are
 *   split by SQL quoting in {@code PostgreUtils.splitExpressionList} (defect 467, docs/chromite/postgresql-routine-defaults.md).
 * - 2026-12-28 Chromite: a boolean is read as the server reads it, and a text that is none stays a text for the server to
 *   refuse, as with the numbers. Every text without a "t" at its start was false, so the item "yes" of an array was stored as
 *   false (task 946, docs/chromite/swing-data-transfer.md "참거짓 열에 넣는 글자").
 * - 2026-12-28 Chromite: a bit string stays a text. Its type counts as numeric, so 000 in an array or composite became 0, which
 *   the server refuses for bit(3) and takes as another value for varbit. The text of bytes is read as the server reads it
 *   ({@link #parseBytes}): \x00ff became the characters of that text (task 1063, docs/chromite/swing-data-transfer.md
 *   "PostgreSQL 값의 글").
 */
public class PostgreValueParser {

    private static final Log log = Log.getLog(PostgreValueParser.class);

    public static Object convertStringToValue(DBCSession session, DBSTypedObject arrayType, String string) throws DBCException {
        if (arrayType.getDataKind() == DBPDataKind.ARRAY) {
            if (string != null && string.startsWith("{") && string.endsWith("}")) {
                try {
                    return prepareToParseArray(session, arrayType, string);
                } catch (Exception e) {
                    log.error("Array parsing failed " + e.getMessage());
                    return string;
                }
            } else {
                //log.error("Unsupported array string: '" + string + "'");
                // It can be already a string object as an element of parsed array
                return string;
            }
        }
        if (CommonUtils.isEmpty(string) || DBUtils.findValueHandler(session, arrayType) instanceof PostgreBitStringValueHandler) {
            return convertStringToSimpleValue(session, arrayType, string);
        }
        try {
            switch (arrayType.getTypeID()) {
                case Types.BOOLEAN:
                    Boolean bool = DBValueFormatting.parseBoolean(string);
                    return bool == null ? string : bool;
                case Types.TINYINT:
                    return Byte.parseByte(string);
                case Types.SMALLINT:
                    return Short.parseShort(string);
                case Types.INTEGER:
                    return Integer.parseInt(string);
                case Types.BIGINT:
                    return Long.parseLong(string);
                case Types.FLOAT:
                    return Float.parseFloat(string);
                case Types.REAL:
                case Types.DOUBLE:
                    return Double.parseDouble(string);
                case Types.NUMERIC:
                case Types.DECIMAL:
                    return parseNumeric(string);
                case Types.BINARY:
                    byte[] bytes = parseBytes(string);
                    return bytes == null ? string : convertStringToSimpleValue(session, arrayType, bytes);
                default: {
                    return convertStringToSimpleValue(session, arrayType, string);
                }
            }
        } catch (NumberFormatException e) {
            return string;
        }
    }

    /**
     * A numeric as the driver reads a numeric column: exact, with its digits and scale (a double made 127 into 127.0,
     * 1.50 into 1.5 and cut long values). NaN and Infinity, which BigDecimal has no form for, become a double as there.
     */
    @NotNull
    private static Number parseNumeric(@NotNull String string) {
        try {
            return new BigDecimal(string);
        } catch (NumberFormatException e) {
            // Other text fails here too and is kept as text by the caller
            return Double.parseDouble(string);
        }
    }

    /**
     * The bytes of a bytea text: {@code \x} and hexadecimal digits, or the escape format, in which a backslash is doubled and
     * any other byte can be its three octal digits. The format does not depend on how the grid shows binary values.
     *
     * @return null for a text that the server refuses
     * @see <a href="https://www.postgresql.org/docs/current/datatype-binary.html">8.4. Binary Data Types</a>
     */
    @Nullable
    private static byte[] parseBytes(@NotNull String string) {
        if (string.startsWith(PostgreConstants.BYTEA_HEX_PREFIX)) {
            try {
                return HexFormat.of().parseHex(string, PostgreConstants.BYTEA_HEX_PREFIX.length(), string.length());
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(string.length());
        int start = 0;
        for (int i = string.indexOf('\\'); i >= 0; i = string.indexOf('\\', start)) {
            bytes.writeBytes(string.substring(start, i).getBytes(StandardCharsets.UTF_8));
            if (string.startsWith("\\", i + 1)) {
                bytes.write('\\');
                start = i + 2;
            } else if (string.length() >= i + 4 && string.substring(i + 1, i + 4).matches("[0-3][0-7][0-7]")) {
                bytes.write(Integer.parseInt(string.substring(i + 1, i + 4), 8));
                start = i + 4;
            } else {
                return null;
            }
        }
        bytes.writeBytes(string.substring(start).getBytes(StandardCharsets.UTF_8));
        return bytes.toByteArray();
    }

    private static Object prepareToParseArray(DBCSession session, DBSTypedObject arrayType, String string) throws DBCException {
        DBSDataType arrayDataType = arrayType instanceof DBSDataType ? (DBSDataType) arrayType : ((DBSTypedObjectEx) arrayType).getDataType();
        try {
            if (arrayDataType == null) {
                log.error("Can't get array type '" + arrayType.getFullTypeName() + "'");
                return string;
            }
            DBSDataType componentType = arrayDataType.getComponentType(session.getProgressMonitor());
            if (componentType == null && arrayType instanceof PostgreDataType && ((PostgreDataType) arrayType).getTypeType() == PostgreTypeType.d) {
                // Domains store component type information in another field
                componentType = ((PostgreDataType) arrayType).getBaseType(session.getProgressMonitor());
            }
            if (componentType == null) {
                log.error("Can't get component type from array '" + arrayType.getFullTypeName() + "'");
                return string;
            } else {
                if (componentType instanceof PostgreDataType) {
                    List<Object> itemStrings = parseArrayString(string, PostgreUtils.getArrayDelimiter(arrayDataType));
                    return startTransformListOfValuesIntoArray(session, (PostgreDataType) componentType, itemStrings);
                } else {
                    log.error("Incorrect type '" + arrayType.getFullTypeName() + "'");
                    return string;
                }
            }
        } catch (Exception e) {
            if (e instanceof DBCException) {
                throw (DBCException) e;
            }
            throw new DBCException("Error parsing array '" + arrayType.getFullTypeName() + "' items", e);
        }
    }

    private static Object startTransformListOfValuesIntoArray(
        DBCSession session,
        PostgreDataType itemType,
        List<?> list) throws DBException
    {
        //If array is one dimensional, we will return array of that type. If array is multidimensional we will return array of JDBCCollections.
        return transformListOfValuesIntoArray(session, itemType, list, true);
    }

    private static Object transformListOfValuesIntoArray(
        DBCSession session,
        PostgreDataType itemType,
        List<?> list,
        boolean firstAttempt)
        throws DBException
    { //transform into array
        Object[] values = new Object[list.size()];
        for (int index = 0; index < list.size(); index++) {
            Object item = list.get(index);
            if (item instanceof List) {
                Object parsedValue;
                if (itemType.getDataKind() == DBPDataKind.STRUCT) {
                    parsedValue = transformListOfValuesIntoStruct(session, itemType, (List<?>) item);
                } else {
                    parsedValue = transformListOfValuesIntoArray(session, itemType, (List<?>) item, false);
                }
                values[index] = parsedValue;
            } else {
                Object[] itemValues = new Object[list.size()];
                for (int i = 0; i < list.size(); i++) {
                    itemValues[i] = convertStringToValue(session, itemType, (String) list.get(i));
                }
                if (firstAttempt){
                    return itemValues;
                } else {
                    return new JDBCCollection(
                        session.getProgressMonitor(),
                        itemType,
                        DBUtils.findValueHandler(session, itemType),
                        itemValues);
                }
            }
        }
        if (firstAttempt) {
            return values;
        } else {
            return new JDBCCollection(session.getProgressMonitor(), itemType, DBUtils.findValueHandler(session, itemType), values);
        }
    }

    private static Object transformListOfValuesIntoStruct(
        DBCSession session,
        PostgreDataType itemType,
        List<?> list)
        throws DBException
    { //transform into struct
        List<PostgreDataTypeAttribute> attributes = CommonUtils.safeList(itemType.getAttributes(session.getProgressMonitor()));
        Object[] itemValues = new Object[attributes.size()];

        if (list.size() == 1 && list.get(0) instanceof List) {
            // Structs are represented as an array with one element
            list = (List<?>) list.get(0);
        }
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            if (item instanceof String) {
                itemValues[i] = convertStringToValue(session, itemType, (String) item);
            } else if (item instanceof List) {
                // Structs are represented as an array with one element
                if (((List<?>) item).size() == 1) {
                    Object subItem = ((List<?>) item).get(0);
                    if (subItem instanceof String) {
                        itemValues[i] = convertStringToValue(session, itemType, (String) subItem);
                    } else {
                        log.debug("Invalid sub item type: " + subItem.getClass().getName());
                    }
                } else {
                    log.debug("Invalid struct list size: " + ((List<?>) item).size());
                }
            } else {
                log.debug("Invalid struct item type: " + item);
            }
        }
        Struct contents = new JDBCStructImpl(itemType.getTypeName(), itemValues, list.toString());
        return new JDBCCompositeStatic(session, itemType, contents);
    }

    private static Object convertStringToSimpleValue(DBCSession session, DBSTypedObject itemType, Object value) throws DBCException {
        DBDValueHandler valueHandler = DBUtils.findValueHandler(session, itemType);
        if (valueHandler != null) {
            return valueHandler.getValueFromObject(session, itemType, value, false, false);
        } else {
            return value;
        }
    }

    /**
     * Splits the text between the parentheses of a composite into its fields as the server's record input reads it, so a
     * field read here and written again is the server's value: an empty field is NULL, {@code ""} is an empty string,
     * double quotes group separators and a doubled quote inside them is one quote, a backslash takes the next character
     * as it is. Every other character, line breaks and whitespace included, is kept.
     *
     * @see <a href="https://www.postgresql.org/docs/current/rowtypes.html#ROWTYPES-IO-SYNTAX">8.16.6. Composite Type Input and Output Syntax</a>
     */
    @NotNull
    public static String[] parseRecordFields(@NotNull String string) throws DBCException {
        if (string.isEmpty()) {
            return new String[0];
        }
        final List<String> fields = new ArrayList<>();
        final StringBuilder field = new StringBuilder();
        boolean empty = true;
        boolean inQuotes = false;
        for (int i = 0; i < string.length(); i++) {
            final char ch = string.charAt(i);
            if (ch == '\\') {
                if (++i == string.length()) {
                    throw new DBCException("Composite text ends with a backslash");
                }
                field.append(string.charAt(i));
            } else if (ch == '"') {
                if (inQuotes && i + 1 < string.length() && string.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                fields.add(empty ? null : field.toString());
                field.setLength(0);
                empty = true;
                continue;
            } else {
                field.append(ch);
            }
            empty = false;
        }
        if (inQuotes) {
            throw new DBCException("Unterminated quoted field in composite text");
        }
        fields.add(empty ? null : field.toString());
        return fields.toArray(new String[0]);
    }

    // Copied from pgjdbc array parser class
    // https://github.com/pgjdbc/pgjdbc/blob/master/pgjdbc/src/main/java/org/postgresql/jdbc/PgArray.java
    public static List<Object> parseArrayString(String fieldString, String delimiter) throws DBCException {
        List<Object> arrayList = new ArrayList<>();
        if (CommonUtils.isEmpty(fieldString)) {
            return arrayList;
        }

        int dimensionsCount = 1;
        char delim = delimiter.charAt(0);//connection.getTypeInfo().getArrayDelimiter(oid);

        if (fieldString != null) {
            int bracePairsCount = 0;
            char[] chars = fieldString.toCharArray();
            StringBuilder buffer = null;
            boolean insideString = false;
            boolean wasInsideString = false; // needed for checking if NULL
            // value occurred
            List<List<Object>> dims = new ArrayList<>(); // array dimension arrays
            List<Object> curArray = arrayList; // currently processed array

            // Starting with 8.0 non-standard (beginning index
            // isn't 1) bounds the dimensions are returned in the
            // data formatted like so "[0:3]={0,1,2,3,4}".
            // Older versions simply do not return the bounds.
            //
            // Right now we ignore these bounds, but we could
            // consider allowing these index values to be used
            // even though the JDBC spec says 1 is the first
            // index. I'm not sure what a client would like
            // to see, so we just retain the old behavior.
            int startOffset = 0;
            {
                if (chars[0] == '[') {
                    while (chars[startOffset] != '=') {
                        startOffset++;
                    }
                    startOffset++; // skip =
                }
            }

            for (int i = startOffset; i < chars.length; i++) {

                // escape character that we need to skip
                if (chars[i] == '\\') {
                    i++;
                } else if (!insideString && chars[i] == '{') {
                    // subarray start
                    if (dims.isEmpty()) {
                        dims.add(arrayList);
                    } else {
                        List<Object> a = new ArrayList<>();
                        List<Object> p = dims.get(dims.size() - 1);
                        p.add(a);
                        dims.add(a);
                    }
                    bracePairsCount++;
                    curArray = dims.get(dims.size() - 1);

                    // number of dimensions
                    {
                        for (int t = i + 1; t < chars.length; t++) {
                            if (Character.isWhitespace(chars[t])) {
                                continue;
                            } else if (chars[t] == '{') {
                                dimensionsCount++;
                            } else {
                                break;
                            }
                        }
                    }

                    buffer = new StringBuilder();
                    continue;
                } else if (chars[i] == '"') {
                    // quoted element
                    insideString = !insideString;
                    wasInsideString = true;
                    continue;
                } else if (!insideString && Character.isWhitespace(chars[i])) {
                    // white space
                    continue;
                } else if ((!insideString && (chars[i] == delim || chars[i] == '}'))
                    || i == chars.length - 1) {
                    // array end or element end
                    // when character that is a part of array element
                    if (chars[i] != '"' && chars[i] != '}' && chars[i] != delim && buffer != null) {
                        buffer.append(chars[i]);
                    }

                    String b = buffer == null ? null : buffer.toString();

                    // add element to current array
                    if (b != null && (!b.isEmpty() || wasInsideString)) {
                        curArray.add(!wasInsideString && b.equals("NULL") ? null : b);
                    }

                    wasInsideString = false;
                    buffer = new StringBuilder();

                    // when end of an array
                    if (chars[i] == '}') {
                        if (dims.isEmpty()) {
                            throw new DBCException("Redundant trailing bracket in " + fieldString);
                        }
                        dims.remove(dims.size() - 1);
                        bracePairsCount--;

                        // when multi-dimension
                        if (!dims.isEmpty()) {
                            curArray = dims.get(dims.size() - 1);
                        }

                        buffer = null;
                    }

                    continue;
                }

                if (buffer != null) {
                    buffer.append(chars[i]);
                }
            }
            if (bracePairsCount != 0) {
                throw new DBCException("Amount of array's braces is not equal");
            }
        }
        return arrayList;
    }

    @NotNull
    public static <T> T[] parsePrimitiveArray(
        @NotNull String value,
        @NotNull Function<String, T> converter,
        @NotNull IntFunction<T[]> generator
    ) {
        return parsePrimitiveArray(value, converter, generator, ',');
    }

    /**
     * A simple implementation of a parser for primitive arrays.
     *
     * @param value     an input array, e.g. <code>{abc,def,NULL}</code>
     * @param converter a function that takes string representation of an element and returns {@code T}
     * @param generator a function that takes a length and creates array of {@code T}
     * @param delimiter a delimiter that separates elements
     * @return array elements
     * @throws IllegalArgumentException if the {@code value} can't be parsed
     */
    @NotNull
    public static <T> T[] parsePrimitiveArray(
        @NotNull String value,
        @NotNull Function<String, T> converter,
        @NotNull IntFunction<T[]> generator,
        char delimiter
    ) {
        final int length = value.length();

        if (value.equals("{}")) {
            // Fast path for empty arrays
            return generator.apply(0);
        }

        final List<T> result = new ArrayList<>();
        final StringBuilder buffer = new StringBuilder();
        int offset = 0;
        State state = State.EXPECT_START;
        boolean wasQuoted = false;

        while (offset < length) {
            final char ch = value.charAt(offset++);

            if (state == State.EXPECT_START) {
                if (ch != '{') {
                    throw new IllegalArgumentException("Array value must start with \"{\"");
                } else {
                    state = State.MAYBE_VALUE;
                }
            } else if (state == State.MAYBE_VALUE || state == State.EXPECT_VALUE) {
                if (ch == '"') {
                    state = State.INSIDE_QUOTES;
                    wasQuoted = true;
                } else if (ch == '\\') {
                    buffer.append(value.charAt(offset++));
                } else if (ch == '}') {
                    if (state == State.EXPECT_VALUE) {
                        throw new IllegalArgumentException("Unexpected \"}\" character");
                    }
                    final String element = buffer.toString();
                    if (!element.isEmpty()) {
                        if (!wasQuoted && element.equalsIgnoreCase(SQLConstants.NULL_VALUE)) {
                            result.add(null);
                        } else {
                            result.add(converter.apply(element));
                        }
                    }
                    buffer.setLength(0);
                    state = State.AFTER_END;
                    break;
                } else if (ch == delimiter) {
                    final String element = buffer.toString();
                    if (!element.isEmpty()) {
                        if (!wasQuoted && element.equalsIgnoreCase(SQLConstants.NULL_VALUE)) {
                            result.add(null);
                        } else {
                            result.add(converter.apply(element));
                        }
                    } else {
                        throw new IllegalArgumentException("Unexpected \",\" character");
                    }
                    buffer.setLength(0);
                    state = State.EXPECT_VALUE;
                    wasQuoted = false;
                } else {
                    if (!Character.isWhitespace(ch)) {
                        buffer.append(ch);
                    }
                    state = State.MAYBE_VALUE;
                }
            } else {
                if (ch == '\\') {
                    buffer.append(value.charAt(offset++));
                } else if (ch == '"') {
                    state = State.MAYBE_VALUE;
                } else {
                    buffer.append(ch);
                }
            }
        }

        if (state != State.AFTER_END) {
            throw new IllegalArgumentException("Unexpected end of input");
        }

        if (offset < length) {
            throw new IllegalArgumentException("Junk after closing right brace");
        }

        return result.toArray(generator);
    }

    private enum State {
        EXPECT_START,
        EXPECT_VALUE,
        MAYBE_VALUE,
        INSIDE_QUOTES,
        AFTER_END
    }
}
