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
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDInstantValueHandler;
import com.seizia.chromite.model.data.DBDValueHandlerConfigurable;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.data.formatters.DateTimePattern;
import com.seizia.chromite.model.impl.data.formatters.DefaultDataFormatter;
import com.seizia.chromite.model.impl.data.formatters.WallTimeFormatterProfile;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Timestamp;
import java.sql.Types;
import java.text.ParseException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Customizable date/time value handler
 *
 * 설계: a text that the display pattern does not read goes to the server as it is. The server reads more formats (now, infinity,
 * ISO dates), and refuses what is no date. Two kinds of text don't go there, because servers read another date into them: a
 * day and a month as numbers if the pattern has the day or the month first, and a time of day without a date, which SQL Server
 * puts on 1900-01-01 and MySQL reads as year, month and day. A typed text without an offset does not go there for a column of
 * instants either: every server has another zone for it ({@link InstantReader}).
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 앱이 형식 밖의 글을 스스로 읽지 않음({@code new Date(String)}). 27/12/2026이 2028년 3월 12일로 저장되었다
 *   (작업 941, docs/chromite/date-input.md)
 * - 2026-12-28 Chromite: 순간을 담는 열에 입력한 시간대 없는 글을 앱이 정한 시간대로 읽음. 서버마다 다른 순간이 되었다 (작업 977, 같은 문서
 *   "순간을 담는 열")
 * - 2026-12-29 Chromite: 화면 형식이 기본인지 답함 (작업 1184, docs/chromite/exact-times.md "CSV와 XML")
 * - 2026-12-30 Chromite: 글자 열에 넣을 순간의 글에 오프셋을 씀 (작업 1327, docs/chromite/exact-times.md "글자 열로 복사하는 순간")
 * - 2026-12-30 Chromite: 파일에 쓸 순간({@link #getInstant}) (작업 1362, 같은 문서 "파일로 내보내는 순간")
 * - 2027-01-02 Chromite: 파일과 글 열의 시간대 없는 글을 그 열을 내보낼 때의 시간대로 읽음. 오프셋 없는 형식으로 내보낸 timestamptz가 다른
 *   순간이 되었다 (작업 1373, docs/chromite/date-input.md "파일과 글 열의 글")
 * - 2027-01-02 Chromite: 표의 글을 파일에 쓸 때 옵션의 시간대를 빼고 만듦({@link #getWallTimeText}) (작업 1373,
 *   docs/chromite/exact-times.md "표 메뉴의 파일")
 */
public abstract class DateTimeCustomValueHandler extends DateTimeValueHandler implements DBDValueHandlerConfigurable, DBDInstantValueHandler {

    // Hours and minutes, maybe seconds, a fraction, AM or PM and an offset. Possessive, so that thousands of blanks are read once
    private static final Pattern TIME_OF_DAY = Pattern.compile(
        "\\s*+-?\\d{1,3}:\\d{1,2}(:\\d{1,2}([.,]\\d*+)?)?\\s*+([AaPp][Mm]\\s*+)?([+-]\\d.*+|Z\\s*+)?", Pattern.DOTALL);

    /**
     * A text that is no value of a date column. Binding it is refused with the value and the column, so an import can ask
     * whether to skip the row: an error while the row is read would end the import.
     */
    public record RefusedText(@NotNull String text) {
        @NotNull
        @Override
        public String toString() {
            return text;
        }
    }

    protected static final Log log = Log.getLog(DateTimeCustomValueHandler.class);

    protected final DBDFormatSettings formatSettings;
    protected DBDDataFormatter formatter;
    // The formatter for getWallTimeText, which is asked for each value
    private DBDDataFormatter wallTimeFormatter;

    public DateTimeCustomValueHandler(DBDFormatSettings formatSettings)
    {
        this.formatSettings = formatSettings;
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException
    {
        if (object == null) {
            return null;
        } else if (object instanceof Date) {
            return copy ? ((Date)object).clone() : object;
        } else if (object instanceof String) {
            String strValue = (String)object;
            if (strValue.isEmpty()) {
                // NULL date
                return null;
            }
            if (session != null && session.isUseNativeDateTimeFormat()) {
                // Do not use formatter for native format
                return object;
            }
            OffsetDateTime instant = validateValue ? readTypedInstant(type, strValue) : null;
            if (instant != null) {
                return instant;
            }

            try {
                DBDDataFormatter dateFormatter = getFormatter(type);
                Object value = dateFormatter.parseValue(strValue, null);
                // Only what the user types is a text of the shown zone, not the text of a file or of a driver
                return validateValue && dateFormatter instanceof DateTimeDataFormatter zoned ? zoned.toInstantInZone(value) : value;
            } catch (ParseException e) {
                return getUnreadText(type, strValue, validateValue);
            }
        } else {
            //log.warn("Unrecognized type '" + object.getClass().getName() + "' - can't convert to date/time value");
            return super.getValueFromObject(session, type, object, copy, validateValue);
        }
    }

    /**
     * The instant of a typed text without an offset, null if the text or the column has none.
     */
    @Nullable
    protected OffsetDateTime readTypedInstant(@NotNull DBSTypedObject type, @NotNull String text) throws DBCException {
        return InstantReader.readTyped(text, type, getFormatter(type), getTypedZone(type), this::toInstant);
    }

    /**
     * The instant that the column shows as this wall time in the zone, null if the zone skips it. With the offset of java.time, as in
     * the OffsetDateTime of a driver: java.util.Date has others before 1900.
     */
    @Nullable
    @Override
    public OffsetDateTime toInstant(@NotNull LocalDateTime wallTime, @NotNull ZoneId zone) {
        return InstantReader.toInstant(wallTime, zone) == null ? null : wallTime.atZone(zone).toOffsetDateTime();
    }

    /**
     * The time zone of a typed text without an offset: the one that the column is shown in, so that a time means what the cell
     * shows. A type that keeps an offset is shown with it, there it is the app's zone.
     *
     * @return null if the text goes into the column as it is: the column holds no instants, or the server tells the zone
     */
    @Nullable
    protected ZoneId getTypedZone(@NotNull DBSTypedObject type) {
        return isInstant(type) ? InstantReader.getShownZone(getFormatter(type)) : null;
    }

    @Nullable
    @Override
    public ZoneId getTextZone(@NotNull DBSTypedObject type, @Nullable ZoneId fileZone) {
        if (!isInstant(type)) {
            return null;
        }
        return fileZone == null ? InstantReader.getShownZone(getFormatter(type)) : fileZone;
    }

    @Override
    public boolean isDefaultFormat(@NotNull DBSTypedObject type) {
        return DateTimeDataFormatter.isDefaultPattern(formatSettings, getFormatterId(type));
    }

    @Nullable
    @Override
    public String getWallTimeText(@NotNull DBSTypedObject type, @NotNull Object value) {
        if (value instanceof String || value instanceof Number
            || !(getFormatter(type) instanceof DateTimeDataFormatter shown) || shown.getZone() == null) {
            return null;
        }
        try {
            if (wallTimeFormatter == null) {
                wallTimeFormatter = new WallTimeFormatterProfile(formatSettings.getDataFormatterProfile())
                    .createFormatter(getFormatterId(type), type);
            }
            return wallTimeFormatter instanceof DateTimeDataFormatter wallTime && wallTime.getZone() == null ? wallTime.formatValue(value) : null;
        } catch (Exception e) {
            log.debug("Can't write a time without the zone of the options", e);
            return null;
        }
    }

    @Nullable
    @Override
    public String getInstantText(@NotNull DBSTypedObject type, @NotNull Object value) {
        return value instanceof Timestamp timestamp && isInstant(type)
            ? DateTimeDataFormatter.toInstantText(DateTimeDataFormatter.toOffsetDateTime(timestamp)) : null;
    }

    @Nullable
    @Override
    public OffsetDateTime getInstant(@NotNull DBSTypedObject type, @NotNull Object value) {
        return value instanceof Timestamp timestamp && isInstant(type)
            ? toShownZone(type, DateTimeDataFormatter.toOffsetDateTime(timestamp)) : null;
    }

    /**
     * The same instant in the zone that the settings show the column in, if they name one.
     */
    @NotNull
    protected OffsetDateTime toShownZone(@NotNull DBSTypedObject type, @NotNull OffsetDateTime instant) {
        return getFormatter(type) instanceof DateTimeDataFormatter dateFormatter && dateFormatter.getZone() != null
            ? instant.atZoneSameInstant(dateFormatter.getZone()).toOffsetDateTime() : instant;
    }

    /**
     * Whether a column holds instants that are shown with the offset of each value or in the app's zone. Some types are shown in the
     * zone of the session (TIMESTAMP WITH LOCAL TIME ZONE of Exasol) or of the column (DateTime('UTC') of ClickHouse): there the
     * server reads a text without an offset as the time that the cell shows.
     */
    protected boolean isInstant(@NotNull DBSTypedObject type) {
        String name = CommonUtils.notEmpty(type.getTypeName()).toLowerCase(Locale.ENGLISH);
        return DBStructUtils.isTimestampWithTimeZone(type)
            && (name.startsWith("timestamp") || name.equals("datetimeoffset"))
            && !name.contains("local time zone");
    }

    /**
     * The text itself, for the server to read.
     *
     * @throws DBCException a typed date whose day and month the server may confuse
     */
    @NotNull
    protected String getUnreadText(@NotNull DBSTypedObject type, @NotNull String text, boolean validateValue) throws DBCException {
        if (validateValue && (DateTimePattern.isConfusable(getFormatter(type).getPattern(), text) || isDateMissing(type, text))) {
            throw DBValueFormatting.getNotBoundError(text, type);
        }
        return text;
    }

    /**
     * Whether a text is a time of day and the column needs a date.
     */
    public boolean isDateMissing(@NotNull DBSTypedObject type, @NotNull String text) {
        return hasDate(type) && TIME_OF_DAY.matcher(text).matches();
    }

    protected boolean hasDate(@NotNull DBSTypedObject type) {
        return switch (type.getTypeID()) {
            case Types.DATE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> true;
            default -> false;
        };
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format)
    {
        if (value == null || value instanceof String || value instanceof Number) {
            return super.getValueDisplayString(column, value, format);
        }
        try {
            return getFormatter(column).formatValue(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private DBDDataFormatter getFormatter(DBSTypedObject typedObject, String typeId)
    {
        try {
            return formatSettings.getDataFormatterProfile().createFormatter(typeId, typedObject);
        } catch (Exception e) {
            log.error("Can't create formatter for datetime value handler", e); //$NON-NLS-1$
            return DefaultDataFormatter.INSTANCE;
        }
    }

    @NotNull
    protected DBDDataFormatter getFormatter(DBSTypedObject column)
    {
        if (formatter == null) {
            formatter = getFormatter(column, getFormatterId(column));
        }
        return formatter;
    }

    @Override
    public void refreshValueHandlerConfiguration(@NotNull DBSTypedObject type) {
        this.formatter = null;
        this.wallTimeFormatter = null;
    }

    @NotNull
    protected abstract String getFormatterId(DBSTypedObject column);

}