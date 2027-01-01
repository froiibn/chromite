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
package com.seizia.chromite.model.impl.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueHandlerConfigurable;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.data.formatters.DefaultDataFormatter;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;

import java.sql.Timestamp;
import java.text.ParseException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.Date;

/**
 * Date/time value handler
 *
 * 설계: values are java.time objects. A java.util.Date (java.sql.Timestamp read from a column of another database
 * during data transfer) becomes the LocalDateTime or, for zoned types, the ZonedDateTime of the same instant in the
 * JVM time zone, as the JDBC drivers read it.
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: accept java.util.Date values (Copy Tables PostgreSQL timestamptz to Oracle
 *   TIMESTAMP WITH TIME ZONE failed with "Bad temporal accessor value").
 * - 2026-12-27 Chromite: a java.util.Date before the year 1 keeps its era (task 912, docs/chromite/bc-dates.md).
 * - 2026-12-28 Chromite: a java.util.Date before 1582 keeps its date in a zoned type; the other calendar moved it by days
 *   (task 939, docs/chromite/offset-seconds.md).
 * - 2026-12-28 Chromite: the refusal of another kind of value names the column (task 949,
 *   docs/chromite/swing-data-transfer.md "값이 될 수 없는 것").
 * - 2026-12-28 Chromite: a typed text without an offset is one of the zone that the options show timestamps in (task 941,
 *   docs/chromite/date-input.md).
 * - 2026-12-28 Chromite: also one in the form of a server (2026-06-01T10:20:30), and without such a zone in the options it is one of
 *   the app's zone. It was refused (task 977, docs/chromite/date-input.md "순간을 담는 열").
 * - 2026-12-28 Chromite: a wrapped NULL is NULL, it was refused (task 980, docs/chromite/swing-data-transfer.md "기하 값").
 * - 2026-12-28 Chromite: a text as servers write it, 2026-06-01 10:20:30.1234567 +03:00, is read; it was refused (task 974,
 *   docs/chromite/date-input.md).
 * - 2026-12-29 Chromite: tells whether the display format is the default one (task 1184, docs/chromite/exact-times.md "CSV와 XML").
 * - 2027-01-02 Chromite: reads a text without an offset of a file or a text column in the zone that an export writes the column in
 *   (task 1373, docs/chromite/date-input.md "파일과 글 열의 글").
 */
public abstract class TemporalAccessorValueHandler extends BaseValueHandler implements DBDValueHandlerConfigurable, DBDInstantValueHandler {

    protected static final Log log = Log.getLog(TemporalAccessorValueHandler.class);

    private final DBDFormatSettings formatSettings;
    protected DBDDataFormatter formatter;

    public TemporalAccessorValueHandler(DBDFormatSettings formatSettings) {
        this.formatSettings = formatSettings;
    }

    @Override
    public void refreshValueHandlerConfiguration(@NotNull DBSTypedObject type) {
        this.formatter = null;
    }

    @NotNull
    @Override
    public Class<Date> getValueObjectType(@NotNull DBSTypedObject attribute)
    {
        return Date.class;
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException
    {
        if (DBUtils.isNullValue(object)) {
            return null;
        } else if (object instanceof TemporalAccessor) {
            return object;
        } else if (object instanceof String) {
            String strValue = (String)object;
            OffsetDateTime instant = validateValue ? InstantReader.readTyped(strValue, type, getFormatter(type), getTypedZone(type), this::toInstant) : null;
            if (instant != null) {
                return instant;
            }
            try {
                return getFormatter(type).parseValue(strValue, isZonedType(type) ? ZonedDateTime.class : LocalDateTime.class);
            } catch (ParseException e) {
                // Try to parse with standard date/time formats
                try {
                    // Servers write 2026-06-01 10:20:30.1234567 +03:00
                    return ZonedDateTime.parse(
                        isZonedType(type) ? strValue.trim().replaceFirst(" ", "T").replaceFirst(" (?=[+-])", "") : strValue);
                } catch (Exception e1) {
                    log.debug("Can't parse string value [" + strValue + "] to date/time value", e);
                    return object;
                }
            }
        } else if (object instanceof Date date) {
            Timestamp timestamp = date instanceof Timestamp ts ? ts : new Timestamp(date.getTime());
            return isZonedType(type) ?
                DateTimeDataFormatter.toOffsetDateTime(timestamp).atZoneSameInstant(ZoneId.systemDefault()) :
                DateTimeDataFormatter.toLocalDateTime(timestamp);
        } else {
            throw DBValueFormatting.getNotBoundError(object, type);
        }
    }

    /**
     * The time zone of a typed text without an offset: the one that the column is shown in, so that a time means what the cell
     * shows. A type that keeps an offset is shown with it, there it is the app's zone.
     *
     * @return null if the text goes into the column as it is: the column holds no instants, or the server tells the zone
     */
    @Nullable
    protected ZoneId getTypedZone(@NotNull DBSTypedObject type) {
        return isZonedType(type) && DBStructUtils.isTimestampWithTimeZone(type) ?
            InstantReader.getShownZone(getFormatter(type)) : null;
    }

    @Nullable
    @Override
    public OffsetDateTime toInstant(@NotNull LocalDateTime wallTime, @NotNull ZoneId zone) {
        return InstantReader.toInstant(wallTime, zone);
    }

    @Nullable
    @Override
    public ZoneId getTextZone(@NotNull DBSTypedObject type, @Nullable ZoneId fileZone) {
        if (!isZonedType(type) || !DBStructUtils.isTimestampWithTimeZone(type)) {
            return null;
        }
        return fileZone == null ? InstantReader.getShownZone(getFormatter(type)) : fileZone;
    }

    @Override
    public boolean isDefaultFormat(@NotNull DBSTypedObject type) {
        return DateTimeDataFormatter.isDefaultPattern(formatSettings, getFormatterId(type));
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (value == null || value instanceof String) {
            return super.getValueDisplayString(column, value, format);
        }
        try {
            return getFormatter(column).formatValue(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    @NotNull
    protected DBDDataFormatter getFormatter(DBSTypedObject column)
    {
        if (formatter == null) {
            try {
                formatter = formatSettings.getDataFormatterProfile().createFormatter(getFormatterId(column), column);
            } catch (Exception e) {
                log.error("Can't create formatter for zoned datetime value handler", e); //$NON-NLS-1$
                formatter = DefaultDataFormatter.INSTANCE;
            }
        }
        return formatter;
    }

    protected abstract boolean isZonedType(DBSTypedObject type);

    @NotNull
    protected abstract String getFormatterId(DBSTypedObject column);

}