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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCDateTimeValueHandler;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.util.Date;

/**
 * PostgreDateTimeValueHandler.
 *
 * 설계: the driver reports timetz as Types.TIME, so a time column's text tells a timetz value by its offset and is read
 * as an OffsetTime (the offset kept), a plain time as a LocalTime.
 *
 * 변경 이력:
 * - 2026-12-17 Chromite: an offset west of UTC ('-05:30') is an offset too; such a value was read without it and
 *   shown and written in the JVM's offset (defect 431, docs/chromite/swing-result-generate-sql.md).
 */
public class PostgreDateTimeValueHandler extends JDBCDateTimeValueHandler {
    private static final String POSITIVE_INFINITY_STRING_REPRESENTATION = "infinity";
    private static final String NEGATIVE_INFINITY_STRING_REPRESENTATION = "-infinity";

    private static final String TIME_END_OF_DAY_STRING = "24:00:00";

    // https://jdbc.postgresql.org/documentation/publicapi/constant-values.html
    private static final long NEGATIVE_INFINITY = -9223372036832400000L;
    private static final long NEGATIVE_SMALLER_INFINITY = -185543533774800000L;
    private static final long POSITIVE_INFINITY = 9223372036825200000L;
    private static final long POSITIVE_SMALLER_INFINITY = 185543533774800000L;

    public PostgreDateTimeValueHandler(DBDFormatSettings formatSettings) {
        super(formatSettings);
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        if (!(object instanceof Date date)) {
            return super.getValueFromObject(session, type, object, copy, validateValue);
        }
        final long time = date.getTime();
        if (time == NEGATIVE_INFINITY || time == NEGATIVE_SMALLER_INFINITY) {
            return NEGATIVE_INFINITY_STRING_REPRESENTATION;
        }
        if (time == POSITIVE_INFINITY || time == POSITIVE_SMALLER_INFINITY) {
            return POSITIVE_INFINITY_STRING_REPRESENTATION;
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    @Override
    protected boolean isReadDateAsObject() {
        return true;
    }

    @Override
    public Object fetchValueObject(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException {
        if (resultSet instanceof JDBCResultSet jdbc) {
            if (type.getTypeID() == Types.TIME && !formatSettings.isUseNativeDateTimeFormat()) {
                try {
                    //
                    // psql driver carries all the values in a byte arrays inside the PgResultSet::thisRow::data field,
                    // which is being parsed by get-methods without reloading, so it is ok to access one multiple times
                    // (previous approach WAS doing that always anyway)
                    String rawString = jdbc.getString(index + 1);
                    if (rawString == null) {
                        return null;
                    } else {
                        // org.postgresql.jdbc.TypeInfoCache has hardcoded Types.TIME for both TIMETZ and TIME, so it itself recognizes them
                        // but DOES NOT EXPOSE this information for us. While should have been returning Types.TIME_WITH_TIMEZONE for TIMETZ
                        // jdbc.getObject<OffsetTime> on a LocalTime value throws conversion exception and vice versa, we don't want that!
                        // A time of day has no sign: a '+' or '-' starts the offset of a timetz value (west of UTC too:
                        // '23:59:59-05:30' was read as a time without offset and shown in the JVM's offset)
                        if (rawString.indexOf('+') > 0 || rawString.indexOf('-') > 0) {
                            // psql driver does the same startsWith(..) then custom string parsing manually, see
                            // org.postgresql.jdbc.TimestampUtils::toOffsetTime called from PgResultSet::getOffsetTime
                            // let's do the same
                            if (rawString.startsWith(TIME_END_OF_DAY_STRING)) {
                                // but instead of OffsetTime.MAX which is '23:59:59.999999999-18:00', we want zone-specific END_OF_DAY
                                return DBDOffsetEndOfDayValue.withOffset(
                                    ZoneOffset.of(rawString.substring(TIME_END_OF_DAY_STRING.length()))
                                );
                            } else {
                                return jdbc.getObject(index + 1, OffsetTime.class);
                            }
                        } else {
                            // psql driver does literally the same, see
                            // org.postgresql.jdbc.TimestampUtils::toLocalTime called from PgResultSet::getLocalTime
                            // let's do the same as postgresql jdbc driver
                            if (TIME_END_OF_DAY_STRING.equals(rawString)) {
                                // but instead of LocalTime.MAX which is '23:59:59.999999999' in-the-day, we want zone-less END_OF_DAY
                                return DBDEndOfDayValue.withoutOffset();
                            } else {
                                return jdbc.getObject(index + 1, LocalTime.class);
                            }
                        }
                    }
                } catch (SQLException e) {
                    log.debug("Exception caught when fetching time value", e);
                }
            }
        }
        return super.fetchValueObject(session, resultSet, type, index);
    }

    @Override
    public void bindValueObject(@NotNull DBCSession session, @NotNull DBCStatement statement, @NotNull DBSTypedObject type, int index, Object value) throws DBCException {
        if (value instanceof String) {
            try {
                ((JDBCPreparedStatement)statement).setObject(index + 1, value.toString(),
                    ((PostgreDataSource)session.getDataSource()).getServerType().getParameterBindType(type, value));
            }
            catch (SQLException e) {
                throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
            }
            return;
        }
        super.bindValueObject(session, statement, type, index, value);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (format == DBDDisplayFormat.NATIVE) {
            if (value instanceof DBDOffsetEndOfDayValue endOfDay) {
                return "'" + TIME_END_OF_DAY_STRING + endOfDay.getOffset() + "'";
            } else if (value instanceof DBDEndOfDayValue) {
                return "'" + TIME_END_OF_DAY_STRING + "'";
            }
        }
        return super.getValueDisplayString(column, value, format);
    }

    @NotNull
    @Override
    protected String getFormatterId(DBSTypedObject column) {
        switch (column.getTypeName()) {
            case PostgreConstants.TYPE_TIMETZ:
                return DBDDataFormatter.TYPE_NAME_TIME_TZ;
            case PostgreConstants.TYPE_TIMESTAMPTZ:
                return DBDDataFormatter.TYPE_NAME_TIMESTAMP_TZ;
        }
        return super.getFormatterId(column);
    }

}