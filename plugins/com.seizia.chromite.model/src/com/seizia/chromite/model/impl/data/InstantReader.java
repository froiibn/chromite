/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.data.formatters.DateTimePattern;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.Timestamp;
import java.text.ParseException;
import java.text.ParsePosition;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * Makes instants of texts without an offset, for the columns that hold instants.
 *
 * 설계: the app makes the instant and sends it with its offset. A server would read the text in a zone of its own: SQL Server in UTC,
 * PostgreSQL in the session's zone, Oracle not at all. A time that the zone skips is refused, one that it has twice is the earlier
 * instant.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 만듦 (작업 977, docs/chromite/date-input.md "순간을 담는 열")
 */
public final class InstantReader {

    private static final Log log = Log.getLog(InstantReader.class);

    // Not a DateTimePattern: that one leaves a time that java.util.Date does not have to the server
    private static final DateTimeFormatter SERVER_FORMAT = new DateTimeFormatterBuilder()
        .appendValue(ChronoField.YEAR, 4)
        .appendLiteral('-').appendValue(ChronoField.MONTH_OF_YEAR, 1, 2, SignStyle.NOT_NEGATIVE)
        .appendLiteral('-').appendValue(ChronoField.DAY_OF_MONTH, 1, 2, SignStyle.NOT_NEGATIVE)
        .optionalStart()
        .appendLiteral(' ').appendValue(ChronoField.HOUR_OF_DAY, 1, 2, SignStyle.NOT_NEGATIVE)
        .appendLiteral(':').appendValue(ChronoField.MINUTE_OF_HOUR, 2)
        .optionalStart()
        .appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2)
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .toFormatter(Locale.ENGLISH)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern ISO_SEPARATOR = Pattern.compile("(?<=\\d)[Tt](?=\\d)");

    private InstantReader() {
    }

    /**
     * The time zone in which a column of instants is shown.
     */
    @NotNull
    static ZoneId getShownZone(@NotNull DBDDataFormatter formatter) {
        return formatter instanceof DateTimeDataFormatter dateTimeFormatter && dateTimeFormatter.getZone() != null ?
            dateTimeFormatter.getZone() : ZoneId.systemDefault();
    }

    /**
     * The time zone in which the options show timestamps, null if they are shown in the app's zone.
     */
    @Nullable
    public static ZoneId getOptionsZone(@NotNull DBDFormatSettings settings) {
        try {
            return settings.getDataFormatterProfile().createFormatter(DBDDataFormatter.TYPE_NAME_TIMESTAMP, null)
                instanceof DateTimeDataFormatter formatter ? formatter.getZone() : null;
        } catch (Exception e) {
            log.error("Can't read the time zone of timestamps", e);
            return null;
        }
    }

    /**
     * Reads a date, or a date and time with a space or a T between them. A date alone is its start.
     *
     * @return null if the text is anything else, such as a time with an offset or infinity
     */
    @Nullable
    public static LocalDateTime readWallTime(@NotNull String text) {
        String serverText = ISO_SEPARATOR.matcher(text.strip()).replaceFirst(" ");
        ParsePosition position = new ParsePosition(0);
        // Asked for every value of a file, and most exceptions of parse would tell of another form
        if (SERVER_FORMAT.parseUnresolved(serverText, position) == null || position.getIndex() < serverText.length()) {
            return null;
        }
        try {
            return SERVER_FORMAT.parse(serverText, InstantReader::toWallTime);
        } catch (DateTimeException e) {
            // No date, such as 2026-02-30
            return null;
        }
    }

    @NotNull
    private static LocalDateTime toWallTime(@NotNull TemporalAccessor parsed) {
        LocalTime time = parsed.query(TemporalQueries.localTime());
        return LocalDate.from(parsed).atTime(time == null ? LocalTime.MIDNIGHT : time);
    }

    /**
     * The instant of a wall time.
     *
     * @return null if the zone skips this time, or if java.util.Date does not have the day
     */
    @Nullable
    public static OffsetDateTime toInstant(@NotNull LocalDateTime wallTime, @NotNull ZoneId zone) {
        if (!DateTimeDataFormatter.isInJavaCalendar(wallTime.toLocalDate()) || zone.getRules().getValidOffsets(wallTime).isEmpty()) {
            return null;
        }
        OffsetDateTime earlier = wallTime.atZone(zone).toOffsetDateTime();
        if (!zone.equals(ZoneId.systemDefault())) {
            return earlier;
        }
        if (!DateTimeDataFormatter.isInJavaCalendar(wallTime)) {
            return null;
        }
        if (zone.getRules().getValidOffsets(wallTime).size() > 1) {
            return earlier;
        }
        // As the times of this zone are shown: java.util.Date has other offsets before 1900
        return DateTimeDataFormatter.toOffsetDateTime(Timestamp.valueOf(wallTime));
    }

    /**
     * The instant of a typed text, in the form of the display format or of a server.
     *
     * @param zone the zone of a text without an offset, null if the column takes such a text as it is
     * @param toInstant {@link #toInstant}, or the column's own
     * @return null if the text names its own offset or is no date, or if there is no zone
     * @throws DBCException the zone skips the time
     */
    @Nullable
    static OffsetDateTime readTyped(
        @NotNull String text,
        @NotNull DBSTypedObject type,
        @NotNull DBDDataFormatter formatter,
        @Nullable ZoneId zone,
        @NotNull BiFunction<LocalDateTime, ZoneId, OffsetDateTime> toInstant
    ) throws DBCException {
        if (zone == null) {
            return null;
        }
        LocalDateTime wallTime = null;
        if (!DateTimePattern.hasZone(formatter.getPattern())) {
            try {
                wallTime = formatter.parseValue(text, null) instanceof LocalDateTime dateTime ? dateTime : null;
            } catch (ParseException e) {
                // Maybe in the form of a server
            }
        }
        if (wallTime == null) {
            wallTime = readWallTime(text);
        }
        if (wallTime == null) {
            return null;
        }
        OffsetDateTime instant = toInstant.apply(wallTime, zone);
        if (instant == null) {
            throw getMissingTimeError(text, type, zone);
        }
        return instant;
    }

    /**
     * The refusal of a time for which {@link #toInstant} has no instant.
     */
    @NotNull
    public static DBCException getMissingTimeError(@NotNull String text, @NotNull DBSTypedObject type, @NotNull ZoneId zone) {
        return new DBCException(DBValueFormatting.getNotBoundError(text, type).getMessage() + ": " + zone + " has no such time");
    }
}
