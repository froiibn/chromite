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
package com.seizia.chromite.ext.sqlite.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.model.SQLiteAffinity;
import com.seizia.chromite.ext.sqlite.model.SQLiteTableColumn;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDComplexValue;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandlerConfigurable;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.DefaultDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCAbstractValueHandler;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Types;
import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;


/**
 * SQLiteValueHandler
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 형식 없는 열에 주는 이진 값을 이진 값으로 저장함: 데이터 옮기기가 글로 저장했다 (작업 960,
 *   docs/chromite/sqlite-untyped-columns.md)
 * - 2026-12-28 Chromite: 다른 DB에서 온 날짜와 시각을 글로 저장함({@link #toStoredValue}): 드라이버가 1970년부터의 밀리초를 저장해 날짜로 읽을 수
 *   없었다. 이미 밀리초가 든 열에는 밀리초를 씀 (작업 969, docs/chromite/sqlite-date-text.md)
 * - 2026-12-28 Chromite: 다른 DB의 CLOB과 XML을 글로 저장함. 값 대신 {@code [CLOB]}, {@code [XML]}이 저장되었다 (작업 971,
 *   docs/chromite/sqlite-type-mapping.md)
 * - 2026-12-28 Chromite: 형식 없는 열의 값을 저장된 종류의 리터럴로 씀({@link #getValueLiteral}). 열의 종류로 써서 숫자 7이 글자 {@code '7'}이,
 *   이진 값이 그 리터럴의 글자가 되었다 (작업 992, docs/chromite/sqlite-untyped-columns.md "값의 저장 종류")
 * - 2026-12-28 Chromite: 이진 값을 어느 열에나 이진 값으로 저장함. 글자 열에는 그리드에 보이는 글자가, 긴 값은 앞부분만 저장되었다 (작업 992, 같은 문서)
 * - 2026-12-29 Chromite: 다른 DB의 배열과 복합 값을 그 DB의 글로 저장함 (작업 1199, docs/chromite/swing-data-transfer.md
 *   "글자 열에 넣는 배열과 복합 값")
 * - 2026-12-29 Chromite: 수 열의 칸에 친 글을 사용자의 수 형식으로 읽음({@link #toNumberText}). 독일어 형식의 {@code 1.234,5}가 글로 저장되었다
 *   (작업 918, docs/chromite/swing-grid-editing.md
 *   "글자를 그대로 보내는 열의 수 형식")
 * - 2026-12-30 Chromite: 값이 없는 기하를 NULL로 저장함. Java 객체의 이름이 저장되었다. NaN은 글자 열에 글로 저장하고 수 열에는 거절함
 *   ({@link #checkNaN}). 드라이버가 말없이 NULL을 저장했다 (작업 1354, docs/chromite/sqlite-type-mapping.md "NaN과 값이 없는 기하")
 */
public class SQLiteValueHandler extends JDBCAbstractValueHandler implements DBDValueHandlerConfigurable {

    private static final Log log = Log.getLog(SQLiteValueHandler.class);

    // An infinite number has no name in SQL; a number beyond the range is read as one
    private static final String INFINITY_LITERAL = "9e999";
    private static final Pattern NUMBER_LITERAL = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");

    private final DBDFormatSettings formatSettings;
    private final DBSTypedObject type;
    private DBDDataFormatter numberFormatter;
    private DBDDataFormatter timestampFormatter;
    // Null until a date is written
    @Nullable
    private Boolean dateLeftToDriver;

    public SQLiteValueHandler(DBSTypedObject type, DBDFormatSettings formatSettings)
    {
        this.formatSettings = formatSettings;
        this.type = type;
    }

    @Nullable
    @Override
    protected Object fetchColumnValue(@NotNull DBCSession session, @NotNull JDBCResultSet resultSet, @NotNull DBSTypedObject type, int index) throws DBCException, SQLException {
        Object object = resultSet.getObject(index);
        return getValueFromObject(session, type, object, false, false);
    }

    @Override
    protected void bindParameter(@NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject paramType, int paramIndex, Object value) throws DBCException, SQLException {
        statement.setObject(paramIndex, checkNaN(paramType, toStoredValue(session, paramType, value)));
    }

    /**
     * SQLite has no NaN: the driver stores NULL for it, without an error. A column that holds any text takes its text.
     */
    @Nullable
    static Object checkNaN(@NotNull DBSTypedObject type, @Nullable Object value) throws DBCException {
        if (!CommonUtils.isNaN(value)) {
            return value;
        }
        if (!isNaNStoredAsText(type)) {
            throw DBValueFormatting.getNotBoundError(value, type);
        }
        return value.toString();
    }

    public static boolean isNaNStoredAsText(@NotNull DBSTypedObject type) {
        return type.getDataKind() != DBPDataKind.NUMERIC && type.getDataKind() != DBPDataKind.BOOLEAN;
    }

    @NotNull
    @Override
    public Class<?> getValueObjectType(@NotNull DBSTypedObject attribute) {
        return Object.class;
    }

    @Nullable
    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        if (DBUtils.isNullValue(object)) {
            // Also a geometry without a value, whose text is the name of its Java class
            return null;
        }
        if (object instanceof String && (type.getTypeID() == Types.REAL || type.getTypeID() == Types.DOUBLE)) {
            switch (((String) object).toLowerCase(Locale.ROOT)) {
                case "inf":
                case "infinity":
                case "+inf":
                case "+infinity":
                    return Double.POSITIVE_INFINITY;
                case "-inf":
                case "-infinity":
                    return Double.NEGATIVE_INFINITY;
                case "nan":
                    return Double.NaN;
                default:
                    break;
            }
        }

        if (validateValue && object instanceof String text && type.getDataKind() == DBPDataKind.NUMERIC && isAnyStorage(type)) {
            // Typed for a filter on an expression, whose texts are written as texts. It is a number only if the number gives this text
            // back. A cell is of a table's column: an untyped one is of the kind ANY and keeps the text as typed
            Number number = getWrittenNumber(text);
            if (number != null) {
                return number;
            }
        } else if (validateValue && object instanceof String text && type.getDataKind() == DBPDataKind.NUMERIC) {
            // Only what the user typed: a text that is stored in the column stays as it is when it is read, copied or looked for
            return toNumberText(type, text);
        }

        if (object instanceof DBDContent content) {
            if (ContentUtils.isTextContent(content)) {
                // The driver would write the text the grid shows for it, [CLOB] or [XML]
                return ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
            }
            // Any column takes a blob as it is. The driver would write the text the grid shows for it, cut after some bytes
            return ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content);
        }
        if (object instanceof DBDComplexValue complex) {
            return getTextForm(complex, type);
        }

        return toStoredValue(session, type, object);
    }

    /**
     * A text that the user's number format reads as SQL writes the number, any other text as typed. SQLite itself makes a
     * number of a text that is written like one in SQL.
     */
    @NotNull
    private synchronized String toNumberText(@NotNull DBSTypedObject column, @NotNull String text) throws DBCException {
        return !text.isEmpty() && !NUMBER_LITERAL.matcher(text.trim()).matches()
            && DBValueFormatting.convertStringToNumber(text, BigDecimal.class, getNumberFormatter(column), column, false) instanceof BigDecimal number
            ? number.toPlainString() : text;
    }

    /**
     * The number whose text this is, or null: 007, 1.50, 1e3 and numbers with more digits than SQLite keeps are other texts.
     */
    @Nullable
    public static Number getWrittenNumber(@NotNull String text) {
        if (!NUMBER_LITERAL.matcher(text).matches()) {
            return null;
        }
        try {
            Long number = Long.valueOf(text);
            return number.toString().equals(text) ? number : null;
        } catch (NumberFormatException e) {
            double number = Double.parseDouble(text);
            String written = Double.toString(number);
            return !Double.isInfinite(number) && (text.equals(written) || text.equals(new BigDecimal(written).toPlainString())) ? number : null;
        }
    }

    /**
     * A date as the column stores its dates. The table is asked once per handler: a transfer has one for each column.
     */
    @Nullable
    private Object toStoredValue(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object value) throws DBCException {
        if (!(value instanceof Date || value instanceof TemporalAccessor) || type.getDataKind() == DBPDataKind.NUMERIC) {
            return value;
        }
        if (dateLeftToDriver == null) {
            try {
                dateLeftToDriver = type instanceof SQLiteTableColumn column && column.isPersisted() && session instanceof JDBCSession jdbcSession
                    && SQLiteUtils.isDateLeftToDriver(
                        session.getDataSource(),
                        jdbcSession,
                        DBUtils.getObjectFullName(column.getTable(), DBPEvaluationContext.DML),
                        DBUtils.getQuotedIdentifier(column));
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            }
        }
        return SQLiteUtils.getStoredDate(value, dateLeftToDriver);
    }

    @NotNull
    private DBDDataFormatter getNumberFormatter(@NotNull DBSTypedObject column) {
        if (numberFormatter == null) {
            try {
                numberFormatter = formatSettings.getDataFormatterProfile().createFormatter(DBDDataFormatter.TYPE_NAME_NUMBER, column);
            } catch (Exception e) {
                log.error("Can't create numberFormatter for number value handler", e); //$NON-NLS-1$
                numberFormatter = DefaultDataFormatter.INSTANCE;
            }
        }
        return numberFormatter;
    }

    @NotNull
    public synchronized String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format)
    {
        if (value instanceof Number) {
            if (format == DBDDisplayFormat.NATIVE || format == DBDDisplayFormat.EDIT) {
                return DBValueFormatting.convertNumberToNativeString(
                    (Number) value,
                    formatSettings.isUseScientificNumericFormat());
            } else {
                return getNumberFormatter(column).formatValue(value);
            }
        } else if (value instanceof Date) {

            if (timestampFormatter == null) {
                try {
                    timestampFormatter = formatSettings.getDataFormatterProfile().createFormatter(DBDDataFormatter.TYPE_NAME_TIMESTAMP, type);
                } catch (Exception e) {
                    log.error("Can't create timestampFormatter for timestamp value handler", e); //$NON-NLS-1$
                    timestampFormatter = DefaultDataFormatter.INSTANCE;
                }
            }

            return timestampFormatter.formatValue(value);
        } else if (value instanceof String string && column.getDataKind() == DBPDataKind.DATETIME) {
            if (format == DBDDisplayFormat.NATIVE && !string.startsWith("'") && !string.endsWith("'")) {
                return "'" + value + "'";
            }
        } else if (value instanceof byte[] && column.getDataKind() == DBPDataKind.STRING) {
            return new String((byte[]) value);
        }
        return super.getValueDisplayString(column, value, format);
    }

    /**
     * A column whose type doesn't tell what its values are is written by the value. In the others the type converts the number or
     * text written as before.
     */
    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        if (isAnyStorage(type)
            || value instanceof DBDContent
            || value instanceof String text && text.indexOf('\0') >= 0
            || value instanceof Double number && number.isInfinite() && type.getDataKind() == DBPDataKind.NUMERIC
        ) {
            return getStoredLiteral(dataSource, value);
        }
        return null;
    }

    /**
     * Whether any value is kept as it is: a column without a type, and a result column that is not known to be a column of a table.
     * The driver names the latter after the value of the first row.
     */
    private static boolean isAnyStorage(@NotNull DBSTypedObject type) {
        if (type instanceof DBDAttributeBinding binding && binding.getEntityAttribute() == null || type instanceof DBCAttributeMetaData) {
            return true;
        }
        return SQLiteAffinity.ANY.name().equalsIgnoreCase(type.getTypeName());
    }

    /**
     * The literal of a value as SQLite stores it, by its storage class; null for a value that the driver doesn't give.
     */
    @Nullable
    static String getStoredLiteral(@NotNull DBPDataSource dataSource, @NotNull Object value) {
        if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            if (Double.isInfinite(number)) {
                return number > 0 ? INFINITY_LITERAL : "-" + INFINITY_LITERAL;
            }
            // 1.0 stays a REAL with its fraction. SQLite has no NaN, so it has no literal here
            return Double.isNaN(number) ? null : Double.toString(number);
        } else if (SQLiteBinaryValueHandler.isStoredNumber(value)) {
            return value.toString();
        } else if (value instanceof DBDContent content) {
            String text = SQLUtils.convertStreamToSQL(content, dataSource);
            return text != null && ContentUtils.isTextContent(content) ? getTextLiteral(dataSource, text) : text;
        } else if (value instanceof String text) {
            return getTextLiteral(dataSource, text);
        }
        return null;
    }

    @NotNull
    static String getTextLiteral(@NotNull DBPDataSource dataSource, @NotNull String text) {
        String literal = dataSource.getSQLDialect().getQuotedString(text);
        // SQLite reads the text of a statement up to the first NUL
        return text.indexOf('\0') < 0 ? literal : "(" + literal.replace("\0", "'||char(0)||'") + ")";
    }

    @Override
    public void refreshValueHandlerConfiguration(@NotNull DBSTypedObject type) {
        this.numberFormatter = null;
        this.timestampFormatter = null;
    }
}
