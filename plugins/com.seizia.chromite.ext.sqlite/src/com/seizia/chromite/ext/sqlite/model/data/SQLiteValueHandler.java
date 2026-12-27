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
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandlerConfigurable;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.DefaultDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCAbstractValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;

import java.sql.SQLException;
import java.sql.Types;
import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.Locale;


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
 */
public class SQLiteValueHandler extends JDBCAbstractValueHandler implements DBDValueHandlerConfigurable {

    private static final Log log = Log.getLog(SQLiteValueHandler.class);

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
        statement.setObject(paramIndex, toStoredValue(session, paramType, value));
    }

    @NotNull
    @Override
    public Class<?> getValueObjectType(@NotNull DBSTypedObject attribute) {
        return Object.class;
    }

    @Nullable
    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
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

        if (object instanceof DBDContent content) {
            if (ContentUtils.isTextContent(content)) {
                // The driver would write the text the grid shows for it, [CLOB] or [XML]
                return ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
            }
            if (SQLiteAffinity.ANY.name().equalsIgnoreCase(type.getTypeName())) {
                return content.isNull() ? null : ContentUtils.getContentBinaryValue(session.getProgressMonitor(), content);
            }
        }

        return toStoredValue(session, type, object);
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
    public synchronized String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format)
    {
        if (value instanceof Number) {
            if (format == DBDDisplayFormat.NATIVE || format == DBDDisplayFormat.EDIT) {
                return DBValueFormatting.convertNumberToNativeString(
                    (Number) value,
                    formatSettings.isUseScientificNumericFormat());
            } else {
                if (numberFormatter == null) {
                    try {
                        numberFormatter = formatSettings.getDataFormatterProfile().createFormatter(DBDDataFormatter.TYPE_NAME_NUMBER, column);
                    } catch (Exception e) {
                        log.error("Can't create numberFormatter for number value handler", e); //$NON-NLS-1$
                        numberFormatter = DefaultDataFormatter.INSTANCE;
                    }
                }
                return numberFormatter.formatValue(value);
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

    @Override
    public void refreshValueHandlerConfiguration(@NotNull DBSTypedObject type) {
        this.numberFormatter = null;
        this.timestampFormatter = null;
    }
}
