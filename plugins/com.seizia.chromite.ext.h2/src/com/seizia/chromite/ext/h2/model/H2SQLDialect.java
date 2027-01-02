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
package com.seizia.chromite.ext.h2.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.data.gis.handlers.GISGeometryLimits;
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.gis.DBGeometry;
import com.seizia.chromite.model.impl.data.formatters.BinaryFormatterHexString;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLJoinKind;
import com.seizia.chromite.model.sql.SQLScriptVariableScope;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.ByteOrderValues;
import org.locationtech.jts.io.Ordinate;
import org.locationtech.jts.io.WKBWriter;

import java.sql.Types;
import java.util.EnumSet;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;

/**
 * H2 dialect
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 이진 값을 {@code X'…'}로 씀. {@code 0x…}는 H2에서 정수라 짧은 값이 오류 없이 다른 바이트로 저장되었음
 *   (작업 991, docs/chromite/swing-result-generate-sql.md "H2의 이진 값")
 * - 2026-12-28 Chromite: 다른 DB의 긴 글자·이진 열(MySQL MEDIUMTEXT, LONGBLOB 등)을 CLOB·BLOB으로 만듦. {@code VARCHAR(4294967295)}처럼
 *   H2가 받지 않는 길이가 되었다 (작업 1088, docs/chromite/swing-data-transfer.md "최대 형식 길이")
 * - 2026-12-28 Chromite: 다른 DB에만 있는 형식의 값이 말없이 바뀌지 않게 함. Oracle DATE는 시각을, TIME은 소수 초를, timestamptz는 시간대를
 *   잃고, 비트열은 수가 되고, ENUM과 SET에는 빈칸이 붙었다. XML과 JSON은 이진 열이 되었다 (작업 903, docs/chromite/swing-data-transfer.md
 *   "원본에만 있는 형식")
 * - 2026-12-28 Chromite: MySQL YEAR와 SQL Server tinyint(0~255)는 SMALLINT. TIMESTAMP와 TINYINT가 값을 거절했다 (작업 903,
 *   docs/chromite/swing-data-transfer.md "대상이 거절하던 형식")
 * - 2026-12-29 Chromite: DEC에도 자릿수를 쓰고, 정밀도만 있는 DECIMAL(5)의 정밀도를 지킴 (작업 1151, docs/chromite/swing-data-transfer.md "H2의 DECIMAL")
 * - 2026-12-29 Chromite: TIMESTAMP, 시간대가 있는 시각, INTERVAL, 배열의 자릿수를 씀({@link #getTypeNameWithDigits}). 다른 DB의 7~9자리 시각도 그
 *   자릿수로 만듦. TIMESTAMP(9)가 6자리가 되어 값이 오류 없이 반올림되었다 (작업 1161, docs/chromite/swing-data-transfer.md
 *   "H2의 자릿수가 이름 안에 있는 형식")
 * - 2026-12-29 Chromite: 기하 값을 이진 값으로 씀({@link #escapeScriptValue}). 따옴표 없는 글이라 H2가 거절했고, H2GIS의 글에는 SRID가 없었음
 *   (작업 1196, docs/chromite/swing-result-generate-sql.md "H2의 기하 값")
 * - 2026-12-29 Chromite: 다른 DB의 uuid를 UUID로 만듦: INTERVAL YEAR, CHARACTER(16), 거절되는 UUID(36)이 되었다 (작업 903,
 *   docs/chromite/swing-data-transfer.md "도메인과 uuid")
 * - 2026-12-29 Chromite: {@link #getJoinKinds}: RIGHT JOIN이 있고 FULL JOIN이 없음 (docs/chromite/query-designer.md)
 * - 2026-12-29 Chromite: 정밀도 없는 수(PostgreSQL numeric, Oracle NUMBER)를 DECFLOAT으로 만듦. DOUBLE이 17자리부터의 값을 말없이 바꿨다
 *   (작업 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2026-12-29 Chromite: 배열을 {@code ARRAY[…]}로, NaN과 무한대를 CAST로 씀({@link #escapeScriptValue}). {@code {1,2}}와 {@code NaN}은 H2가
 *   거절했음 (작업 1204, docs/chromite/swing-result-generate-sql.md "H2의 배열")
 * - 2026-12-29 Chromite: {@link #getExtendedWKB}를 값 처리기도 씀 (작업 1315, docs/chromite/swing-data-transfer.md "H2의 기하 열")
 * - 2027-01-02 Chromite: MySQL과 MariaDB의 기하 형식을 GEOMETRY로 만듦. POINT 등은 INTERVAL이 되어 모든 값이 거절되었고, GEOMETRY는 글의 바이트가 되어
 *   SRID를 잃었다 (작업 1355, docs/chromite/swing-data-transfer.md "다른 DB의 기하를 옮길 새 열")
 */
public class H2SQLDialect extends GenericSQLDialect {

    // The longest VARCHAR and VARBINARY of every H2 2.x (https://www.h2database.com/html/datatypes.html); they are kept in memory
    private static final long MAX_VARYING_LENGTH = 1048576;
    // More characters than a value of any other database here has
    private static final int MAX_TEXT_LENGTH = 1073741823;
    private static final String TYPE_GEOMETRY = "GEOMETRY";
    private static final String TYPE_TIME = "TIME";
    private static final String TYPE_TIMESTAMP = "TIMESTAMP";
    private static final String TYPE_ARRAY = "ARRAY";
    private static final String TYPE_UUID = "UUID";
    private static final int TIMESTAMP_DEFAULT_DIGITS = 6;
    private static final int MAX_FRACTION_DIGITS = 9;
    private static final int INTERVAL_DEFAULT_LEADING_DIGITS = 2;
    private static final int INTERVAL_DEFAULT_FRACTION_DIGITS = 6;
    private static final int ARRAY_DEFAULT_LENGTH = 65536;
    // The name without digits: groups 1 and 2 of a time, 1 and 2 of an interval. The digits themselves are not needed
    private static final Pattern TIMESTAMP_PATTERN = Pattern.compile(
        "(TIMESTAMP|TIME)\\s*(?:\\(\\s*\\d+\\s*\\))?((?:\\s+WITH\\s+TIME\\s+ZONE)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern INTERVAL_PATTERN = Pattern.compile(
        "(INTERVAL\\s+[A-Z]+)\\s*(?:\\([\\d\\s,]+\\))?((?:\\s*TO\\s+[A-Z]+)?)\\s*(?:\\([\\d\\s]+\\))?", Pattern.CASE_INSENSITIVE);
    private static final Pattern ARRAY_PATTERN = Pattern.compile(".*\\sARRAY(?:\\s*\\[\\s*\\d+\\s*])?", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // What the common code reads: VARCHAR(5), NUMERIC(9, 3)
    private static final Pattern DIGITS_AT_END_PATTERN = Pattern.compile("[^()]+\\(\\s*\\d+\\s*(?:,\\s*\\d+\\s*)?\\)");
    private static final String SQLITE_DIALECT_ID = "sqlite"; //$NON-NLS-1$
    private static final String SQLSERVER_DIALECT_ID = "sqlserver"; //$NON-NLS-1$

    @NotNull
    @Override
    public SQLScriptVariableScope getScriptVariableScope() {
        return SQLScriptVariableScope.SESSION;
    }

    public H2SQLDialect() {
        super("H2", "h2");
    }

    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    @NotNull
    @Override
    public Set<SQLJoinKind> getJoinKinds() {
        return EnumSet.complementOf(EnumSet.of(SQLJoinKind.FULL));
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode() {
        return MultiValueInsertMode.GROUP_ROWS;
    }

    @NotNull
    @Override
    public String escapeScriptValue(DBSTypedObject attribute, @NotNull Object value, @NotNull String strValue) {
        if (value instanceof DBDCollection collection) {
            return getArrayLiteral(collection);
        }
        if (value instanceof Double number && !Double.isFinite(number)) {
            return "CAST('" + number + "' AS DOUBLE PRECISION)";
        }
        if (value instanceof Float number && !Float.isFinite(number)) {
            return "CAST('" + number + "' AS REAL)";
        }
        Geometry geometry = value instanceof DBGeometry dbGeometry ? dbGeometry.getGeometry() : value instanceof Geometry g ? g : null;
        if (geometry == null) {
            return super.escapeScriptValue(attribute, value, strValue);
        }
        // Bytes, as in H2's own SCRIPT: JTS writes a text without the SRID and rounds the coordinates
        byte[] bytes = getExtendedWKB(geometry);
        return getNativeBinaryFormatter().toString(bytes, 0, bytes.length);
    }

    /**
     * Each element as a column of its type is written. An empty array and one of NULLs need no type: H2 takes the column's.
     */
    @NotNull
    private static String getArrayLiteral(@NotNull DBDCollection collection) {
        DBSDataType elementType = collection.getComponentType();
        StringJoiner literal = new StringJoiner(", ", "ARRAY[", "]");
        for (int i = 0; i < collection.getItemCount(); i++) {
            Object item = collection.getItem(i);
            String element = SQLUtils.convertValueToSQL(elementType.getDataSource(), elementType, collection.getComponentValueHandler(),
                item, DBDDisplayFormat.NATIVE, false);
            // The NaN of a DECFLOAT, which the driver gives as a text: among numbers H2 reads it as a number of their type
            boolean textOfNumber = item instanceof String && elementType.getDataKind() == DBPDataKind.NUMERIC;
            literal.add(textOfNumber ? "CAST(" + element + " AS " + elementType.getTypeName() + ")" : element);
        }
        return literal.toString();
    }

    /**
     * The form H2 stores: WKB with the SRID and the Z and M that the geometry has.
     */
    @NotNull
    public static byte[] getExtendedWKB(@NotNull Geometry geometry) {
        EnumSet<Ordinate> ordinates = getOrdinates(geometry);
        WKBWriter writer = new WKBWriter(ordinates.size(), ByteOrderValues.BIG_ENDIAN, geometry.getSRID() != 0);
        writer.setOutputOrdinates(ordinates);
        return writer.write(geometry);
    }

    /**
     * X and Y, and the Z and M that the geometry has.
     */
    @NotNull
    public static EnumSet<Ordinate> getOrdinates(@NotNull Geometry geometry) {
        EnumSet<Ordinate> ordinates = Ordinate.createXY();
        for (Coordinate coordinate : geometry.getCoordinates()) {
            if (!Double.isNaN(coordinate.getZ())) {
                ordinates.add(Ordinate.Z);
            }
            if (!Double.isNaN(coordinate.getM())) {
                ordinates.add(Ordinate.M);
            }
        }
        return ordinates;
    }

    @Nullable
    @Override
    public String convertExternalDataType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject sourceTypedObject,
        @Nullable DBPDataTypeProvider targetTypeProvider
    ) {
        String converted = super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
        if (converted == null && targetTypeProvider != null && DBStructUtils.isDecimalWithoutPrecision(sourceTypedObject)) {
            // Keeps every digit. H2 1.x has no such type
            converted = getLocalTypeName(targetTypeProvider, "DECFLOAT");
        }
        if (converted != null || sourceDialect instanceof H2SQLDialect || targetTypeProvider == null) {
            return converted;
        }
        String foreignType = getTypeOfForeignType(sourceDialect, sourceTypedObject, targetTypeProvider);
        long maxLength = sourceTypedObject.getMaxLength();
        if (foreignType != null || maxLength <= MAX_VARYING_LENGTH) {
            return foreignType;
        }
        String typeName = switch (sourceTypedObject.getDataKind()) {
            case STRING -> getLocalTypeName(targetTypeProvider, "CHARACTER LARGE OBJECT", "CLOB");
            case BINARY -> getLocalTypeName(targetTypeProvider, "BINARY LARGE OBJECT", "BLOB");
            case CONTENT -> switch (sourceTypedObject.getTypeID()) {
                case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY ->
                    getLocalTypeName(targetTypeProvider, "BINARY LARGE OBJECT", "BLOB");
                case Types.CLOB, Types.NCLOB, Types.LONGVARCHAR, Types.LONGNVARCHAR ->
                    getLocalTypeName(targetTypeProvider, "CHARACTER LARGE OBJECT", "CLOB");
                default -> null;
            };
            default -> null;
        };
        // With the length the table's own statement writes: Schema Compare would show the new column as different otherwise
        return typeName == null || maxLength >= Integer.MAX_VALUE ? typeName : typeName + "(" + maxLength + ")";
    }

    /**
     * The type for a type whose values the type of the same name or kind would change without a message.
     */
    @Nullable
    private static String getTypeOfForeignType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject source,
        @NotNull DBPDataTypeProvider targetTypeProvider
    ) {
        String moneyModifiers = DBStructUtils.getMoneyModifiers(source);
        if (moneyModifiers != null) {
            return addModifiers(getLocalTypeName(targetTypeProvider, "NUMERIC", "DECIMAL"), moneyModifiers);
        }
        Integer textLength = DBStructUtils.getForeignTextLength(source, targetTypeProvider);
        if (textLength != null) {
            return textLength > 0 && textLength <= MAX_VARYING_LENGTH
                ? addModifiers(getLocalTypeName(targetTypeProvider, "CHARACTER VARYING", "VARCHAR"), "(" + textLength + ")")
                : getLongTextType(source, targetTypeProvider);
        }
        if (!SQLITE_DIALECT_ID.equals(sourceDialect.getDialectId()) && GISGeometryLimits.isGeometryColumn(source)) {
            // Such a column of SQLite can hold any text, which H2 would refuse without telling the row. It stays a text column
            return getLocalTypeName(targetTypeProvider, TYPE_GEOMETRY);
        }
        if (DBStructUtils.isEnumOrSet(source) && source.getMaxLength() > 0) {
            return addModifiers(getLocalTypeName(targetTypeProvider, "CHARACTER VARYING", "VARCHAR"), "(" + source.getMaxLength() + ")");
        }
        String typeName = CommonUtils.notEmpty(source.getTypeName()).toLowerCase(Locale.ENGLISH);
        if (source.getDataKind() == DBPDataKind.CONTENT && source.getMaxLength() <= MAX_VARYING_LENGTH && (
            source.getTypeID() == Types.CLOB || source.getTypeID() == Types.NCLOB || source.getTypeID() == Types.SQLXML ||
            typeName.equals("json") || typeName.equals("jsonb"))
        ) {
            return getLongTextType(source, targetTypeProvider);
        }
        if (typeName.equals("year") || typeName.equals("tinyint") && SQLSERVER_DIALECT_ID.equals(sourceDialect.getDialectId())) {
            // MySQL reads YEAR as a number. SQL Server's tinyint goes up to 255
            return getLocalTypeName(targetTypeProvider, "SMALLINT");
        }
        if (typeName.equals("uuid") || typeName.equals("uniqueidentifier")) {
            return getLocalTypeName(targetTypeProvider, TYPE_UUID);
        }
        // Of the databases here Oracle has up to 9 digits and SQL Server 7, the others 6
        int digits = CommonUtils.toInt(source.getScale());
        boolean moreDigits = digits > TIMESTAMP_DEFAULT_DIGITS && digits <= MAX_FRACTION_DIGITS;
        if (source.getTypeID() == Types.TIME) {
            // TIME without a precision rounds to seconds
            return addModifiers(getLocalTypeName(targetTypeProvider, TYPE_TIME), moreDigits ? "(" + digits + ")" : "(6)");
        }
        if (typeName.equals("date") && source.getTypeID() == Types.TIMESTAMP) {
            // Oracle DATE has a time
            return getLocalTypeName(targetTypeProvider, "TIMESTAMP");
        }
        if (DBStructUtils.isTimestampWithTimeZone(source)) {
            String zonedType = getLocalTypeName(targetTypeProvider, "TIMESTAMP WITH TIME ZONE");
            String zonedTypeWithDigits = zonedType == null || !moreDigits ? null : getNameWithDigits(zonedType, 0, digits);
            return zonedTypeWithDigits == null ? zonedType : zonedTypeWithDigits;
        }
        return moreDigits && source.getTypeID() == Types.TIMESTAMP
            ? addModifiers(getLocalTypeName(targetTypeProvider, TYPE_TIMESTAMP), "(" + digits + ")") : null;
    }

    /**
     * A CLOB for every value of the source. The statement for a new table adds the length of the source's column to a type
     * without one, and that isn't the length of the text: 8200 for an Oracle JSON, 1 for an object type.
     */
    @Nullable
    private static String getLongTextType(@NotNull DBSTypedObject source, @NotNull DBPDataTypeProvider targetTypeProvider) {
        String typeName = getLocalTypeName(targetTypeProvider, "CHARACTER LARGE OBJECT", "CLOB");
        return source.getMaxLength() > 0 ? addModifiers(typeName, "(" + MAX_TEXT_LENGTH + ")") : typeName;
    }

    /**
     * The driver tells the digits of these types apart from the name: those of a time as the scale, the length of an array and the
     * first digits of an interval as the precision of a result's column or the size of a table's column.
     */
    @Nullable
    @Override
    public String getTypeNameWithDigits(@NotNull DBSTypedObject typedObject, boolean newColumn) {
        String typeName = typedObject.getTypeName();
        if (typedObject instanceof H2TableColumn column) {
            // A new column has its digits in the name
            return column.isPersisted() ? getNameWithDigits(typeName, column.getMaxLength(), column.getScale()) : null;
        }
        return typedObject instanceof DBCAttributeMetaData
            ? getNameWithDigits(typeName, CommonUtils.toInt(typedObject.getPrecision()), typedObject.getScale()) : null;
    }

    /**
     * @param size the length of an array, the first digits of an interval
     * @return null for a type that has no digits of this kind, and for the digits a type has when they are not written
     */
    @Nullable
    private static String getNameWithDigits(@NotNull String typeName, long size, @Nullable Integer scale) {
        String name = typeName.toUpperCase(Locale.ENGLISH);
        if (name.endsWith(" " + TYPE_ARRAY)) {
            return size > 0 && size < ARRAY_DEFAULT_LENGTH ? typeName + "[" + size + "]" : null;
        }
        if (!hasTimeDigits(typeName)) {
            return null;
        }
        int digits = scale == null || scale > MAX_FRACTION_DIGITS ? -1 : scale;
        if (!name.startsWith("INTERVAL ")) {
            boolean timestamp = name.startsWith(TYPE_TIMESTAMP);
            if (digits < 0 || digits == (timestamp ? TIMESTAMP_DEFAULT_DIGITS : 0)) {
                return null;
            }
            int length = timestamp ? TYPE_TIMESTAMP.length() : TYPE_TIME.length();
            return typeName.substring(0, length) + "(" + digits + ")" + typeName.substring(length);
        }
        String leading = size <= 0 || size == INTERVAL_DEFAULT_LEADING_DIGITS ? "" : String.valueOf(size);
        String fraction = !name.endsWith("SECOND") || digits < 0 || digits == INTERVAL_DEFAULT_FRACTION_DIGITS ? "" : String.valueOf(digits);
        if (leading.isEmpty() && fraction.isEmpty()) {
            return null;
        }
        int to = name.indexOf(" TO ");
        if (to < 0) {
            // INTERVAL SECOND(5, 9): both in one pair of brackets
            return typeName + "(" + (leading.isEmpty() ? INTERVAL_DEFAULT_LEADING_DIGITS : leading) + (fraction.isEmpty() ? "" : ", " + fraction) + ")";
        }
        return typeName.substring(0, to) + (leading.isEmpty() ? "" : "(" + leading + ")") + typeName.substring(to) +
            (fraction.isEmpty() ? "" : "(" + fraction + ")");
    }

    /**
     * @return the name to find the type by, null if the text is one the common code reads: digits at its end or none
     */
    @Nullable
    static String getNameWithoutInnerDigits(@NotNull String fullTypeName) {
        Matcher time = TIMESTAMP_PATTERN.matcher(fullTypeName);
        Matcher interval = INTERVAL_PATTERN.matcher(fullTypeName);
        Matcher matcher = time.matches() ? time : interval.matches() ? interval : null;
        if (matcher != null) {
            // TIME(9) has its digits at the end
            return matcher.group(1).equalsIgnoreCase(TYPE_TIME) && matcher.group(2).isEmpty() ? null : matcher.group(1) + matcher.group(2);
        }
        if (ARRAY_PATTERN.matcher(fullTypeName).matches()) {
            return TYPE_ARRAY;
        }
        int bracket = fullTypeName.indexOf('(');
        return bracket <= 0 || DIGITS_AT_END_PATTERN.matcher(fullTypeName).matches() ? null : fullTypeName.substring(0, bracket).trim();
    }

    /**
     * Whether a type, given by its name without digits, is a time or an interval with digits that may stand inside the name.
     */
    static boolean hasTimeDigits(@NotNull String plainName) {
        return !plainName.equalsIgnoreCase(TYPE_TIME) &&
            (TIMESTAMP_PATTERN.matcher(plainName).matches() || INTERVAL_PATTERN.matcher(plainName).matches());
    }

    @Override
    public String getColumnTypeModifiers(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject column,
        @NotNull String typeName,
        @NotNull DBPDataKind dataKind
    ) {
        if (typeName.indexOf('(') > 0 || ARRAY_PATTERN.matcher(typeName).matches()) {
            // The digits are in the name
            return null;
        }
        if (typeName.equalsIgnoreCase(TYPE_UUID)) {
            // A new column has the length of its source, 36 from MariaDB
            return null;
        }
        if (typeName.equalsIgnoreCase(TYPE_TIME)) {
            // H2 gives the digits of a column's seconds as its scale, a type text TIME(6) sets the precision only
            int digits = CommonUtils.toInt(column.getScale() == null ? column.getPrecision() : column.getScale());
            return digits > 0 ? "(" + digits + ")" : null;
        }
        if (isDecimalName(typeName)) {
            String modifiers = super.getColumnTypeModifiers(dataSource, column, "DECIMAL", dataKind); //$NON-NLS-1$
            int precision = CommonUtils.toInt(column.getPrecision());
            // DECIMAL(5) as the user wrote it: the generic code writes a precision with a scale only
            return modifiers == null && precision > 0 && column.getScale() == null ? "(" + precision + ")" : modifiers;
        }
        return super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    /**
     * The names of NUMERIC that the type list of H2 2.x does not have.
     */
    static boolean isDecimalName(@NotNull String typeName) {
        return switch (typeName.toUpperCase(Locale.ENGLISH)) {
            case "DECIMAL", "DEC", "NUMBER" -> true; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            default -> false;
        };
    }

    @Nullable
    private static String addModifiers(@Nullable String typeName, @NotNull String modifiers) {
        return typeName == null ? null : typeName + modifiers;
    }

    /**
     * The first name is that of H2 2.x, the second that of 1.x.
     */
    @Nullable
    private static String getLocalTypeName(@NotNull DBPDataTypeProvider typeProvider, @NotNull String... names) {
        for (String name : names) {
            DBSDataType type = typeProvider.getLocalDataType(name);
            if (type != null) {
                return type.getTypeName();
            }
        }
        return null;
    }

    // 0x0102 is the integer 258 in H2 and would be stored as four bytes
    @NotNull
    @Override
    public DBDBinaryFormatter getNativeBinaryFormatter() {
        return BinaryFormatterHexString.INSTANCE;
    }
}
