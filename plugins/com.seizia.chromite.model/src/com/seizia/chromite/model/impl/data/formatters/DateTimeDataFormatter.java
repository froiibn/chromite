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
package com.seizia.chromite.model.impl.data.formatters;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.time.ExtendedDateFormat;

import java.sql.Timestamp;
import java.text.DateFormat;
import java.text.DateFormatSymbols;
import java.text.FieldPosition;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Date and time formatter.
 *
 * 설계: a pattern letter y is the year of the era, so 44 BC and AD 44 have the same text. A date before the year 1 is shown and
 * read with " BC" after the whole text, whatever the pattern: the user's own patterns need no change, and dates of our era
 * keep their text. A pattern that tells the era itself (G) is used as it is. The letter Z writes and reads the seconds of an
 * offset that has them (+08:27:52), and only of such a one.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: the era of dates before the year 1. They were shown and read as dates of our era
 *   (task 912, docs/chromite/bc-dates.md).
 * - 2026-12-27 Chromite: the seconds of an offset. Its text named another instant (task 939, docs/chromite/offset-seconds.md).
 */
public class DateTimeDataFormatter implements DBDDataFormatter {

    public static final String PROP_PATTERN = "pattern";
    public static final String PROP_TIMEZONE = "timezone";

    /**
     * What follows the text of a date before the year 1.
     */
    public static final String BC_SUFFIX = " BC";

    // Some days into the year 1 in every time zone: a quick test before the calendar's
    private static final long YEAR_ONE = -62_135_000_000_000L;

    private String pattern;
    private Locale locale;
    private ZoneId zone;
    private DateFormat dateFormat;
    // The same pattern after an era, null if the pattern has no year of era or has the era itself
    private DateFormat bcDateFormat;
    private StringBuffer buffer;
    private FieldPosition position;
    private DateTimePattern dateTimePattern;
    // What is around the offset of dateFormat
    private List<String> offsetParts;
    private boolean hasZone;

    @Override
    public void init(DBSTypedObject type, @NotNull Locale locale, @NotNull Map<String, Object> properties)
    {
        pattern = CommonUtils.toString(properties.get(PROP_PATTERN));
        this.locale = locale;
        final String timezone = CommonUtils.toString(properties.get(PROP_TIMEZONE));
        zone = CommonUtils.isEmptyTrimmed(timezone) ? null : ZoneId.of(timezone);
        String sdfPattern = pattern.replace("n", "f");
        dateFormat = new ExtendedDateFormat(
            sdfPattern,
            locale);
        // We shouldn't use lenient formatter (#7244)
        dateFormat.setLenient(false);
        buffer = new StringBuffer();
        position = new FieldPosition(0);
        // DateTimeFormatter pattern for nanoseconds is "n" but old "f" (ExtendedDateFormat)
        String java8DatePattern = pattern.replaceAll("f+", "n");
        dateTimePattern = new DateTimePattern(java8DatePattern);
        offsetParts = DateTimePattern.splitAtOffset(sdfPattern);
        hasZone = java8DatePattern.contains("Z");
        if (DateTimePattern.hasLetter(pattern, 'y') && !DateTimePattern.hasLetter(pattern, 'G')) {
            SimpleDateFormat format = new ExtendedDateFormat("G " + sdfPattern, locale);
            DateFormatSymbols symbols = format.getDateFormatSymbols();
            symbols.setEras(new String[] {"BC", "AD"});
            format.setDateFormatSymbols(symbols);
            format.setLenient(false);
            bcDateFormat = format;
        }
    }

    /**
     * Whether a date or date and time is before the year 1.
     */
    public static boolean isBC(@Nullable Object value) {
        if (value instanceof Date date) {
            return date.getTime() < YEAR_ONE && toCalendar(date).get(Calendar.ERA) == GregorianCalendar.BC;
        }
        return value instanceof TemporalAccessor temporal && temporal.isSupported(ChronoField.YEAR) && temporal.get(ChronoField.YEAR) < 1;
    }

    /**
     * {@link Timestamp#toLocalDateTime} with the era, which the conversions of java.sql lose.
     *
     * @throws java.time.DateTimeException a leap day that only the Julian calendar has (1500-02-29)
     */
    @NotNull
    public static LocalDateTime toLocalDateTime(@NotNull Date date) {
        Calendar calendar = toCalendar(date);
        return LocalDateTime.of(
            getIsoYear(calendar),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE),
            calendar.get(Calendar.SECOND),
            date instanceof Timestamp timestamp ? timestamp.getNanos() : calendar.get(Calendar.MILLISECOND) * 1_000_000);
    }

    /**
     * The wall time and offset of a timestamp in the JVM's zone as java.util.Date has them: the Julian calendar before
     * 1582, and before 1900 the zone's offset, not its local mean time. Servers have no leap day that only the Julian
     * calendar has (1500-02-29): such a time is told in the nearest offset where it is another day.
     */
    @NotNull
    public static OffsetDateTime toOffsetDateTime(@NotNull Timestamp timestamp) {
        int offset = TimeZone.getDefault().getOffset(timestamp.getTime());
        Calendar wall = new GregorianCalendar(TimeZone.getTimeZone(ZoneOffset.UTC));
        wall.setTimeInMillis(timestamp.getTime() + offset);
        if (!Year.isLeap(getIsoYear(wall)) && wall.get(Calendar.MONTH) == Calendar.FEBRUARY && wall.get(Calendar.DAY_OF_MONTH) == 29) {
            int hour = wall.get(Calendar.HOUR_OF_DAY);
            int dayBefore = offset - (hour + 1) * 3_600_000;
            int dayAfter = offset + (24 - hour) * 3_600_000;
            offset = Math.abs(dayBefore) < Math.abs(dayAfter) ? dayBefore : dayAfter;
            wall.setTimeInMillis(timestamp.getTime() + offset);
        }
        return OffsetDateTime.of(
            getIsoYear(wall),
            wall.get(Calendar.MONTH) + 1,
            wall.get(Calendar.DAY_OF_MONTH),
            wall.get(Calendar.HOUR_OF_DAY),
            wall.get(Calendar.MINUTE),
            wall.get(Calendar.SECOND),
            timestamp.getNanos(),
            ZoneOffset.ofTotalSeconds(offset / 1000));
    }

    private static int getIsoYear(@NotNull Calendar calendar) {
        int year = calendar.get(Calendar.YEAR);
        return calendar.get(Calendar.ERA) == GregorianCalendar.BC ? 1 - year : year;
    }

    /**
     * The reverse of {@link #toOffsetDateTime}. {@link Timestamp#from} would move a date before 1582 by the difference of the
     * calendars: java.util.Date has the Julian calendar there.
     */
    @NotNull
    public static Timestamp toTimestamp(@NotNull OffsetDateTime dateTime) {
        Calendar utc = new GregorianCalendar(TimeZone.getTimeZone(ZoneOffset.UTC));
        utc.clear();
        // Year 0 and below are the years BC
        utc.set(
            dateTime.getYear(), dateTime.getMonthValue() - 1, dateTime.getDayOfMonth(),
            dateTime.getHour(), dateTime.getMinute(), dateTime.getSecond());
        Timestamp timestamp = new Timestamp(utc.getTimeInMillis() - dateTime.getOffset().getTotalSeconds() * 1000L);
        timestamp.setNanos(dateTime.getNano());
        return timestamp;
    }

    /**
     * The same instant in an offset of whole minutes, for a database whose offsets have no seconds.
     */
    @NotNull
    public static OffsetDateTime toWholeMinuteOffset(@NotNull OffsetDateTime dateTime) {
        int seconds = dateTime.getOffset().getTotalSeconds();
        return seconds % 60 == 0 ? dateTime : dateTime.withOffsetSameInstant(ZoneOffset.ofTotalSeconds(seconds / 60 * 60));
    }

    /**
     * The text before {@link #BC_SUFFIX} (in any case), null if the text does not end so.
     */
    @Nullable
    private static String removeEra(@NotNull String text) {
        String date = text.stripTrailing();
        int end = date.length() - BC_SUFFIX.length();
        return date.regionMatches(true, end, BC_SUFFIX, 0, BC_SUFFIX.length()) ? date.substring(0, end).stripTrailing() : null;
    }

    @NotNull
    private static Calendar toCalendar(@NotNull Date date) {
        Calendar calendar = new GregorianCalendar();
        calendar.setTime(date);
        return calendar;
    }

    @Nullable
    public ZoneId getZone() {
        return zone;
    }

    @NotNull
    public DateFormat getDateFormat() {
        return dateFormat;
    }

    @Override
    public String getPattern()
    {
        return pattern;
    }

    @Override
    public String formatValue(Object value)
    {
        if (value instanceof Date && zone != null) {
            return formatTemporal(ZonedDateTime.ofInstant(((Date) value).toInstant(), zone));
        }
        if (value instanceof TemporalAccessor) {
            if (zone != null) {
                if (value instanceof LocalDateTime) {
                    return formatTemporal(((LocalDateTime) value).atZone(zone));
                }
                if (value instanceof ZonedDateTime) {
                    return formatTemporal(((ZonedDateTime) value).withZoneSameInstant(zone));
                }
                if (value instanceof OffsetDateTime) {
                    return formatTemporal(((OffsetDateTime) value).atZoneSameInstant(zone));
                }
            }
            return formatTemporal((TemporalAccessor) value);
        }
        synchronized (dateFormat) {
            buffer.setLength(0);
            if (value == null) {
                return null;
            }
            return withEra(getFormat(value).format(value, buffer, position).toString(), value);
        }
    }

    @NotNull
    private String formatTemporal(@NotNull TemporalAccessor value) {
        return withEra(dateTimePattern.format(value), value);
    }

    @NotNull
    private String withEra(@NotNull String text, @NotNull Object value) {
        return bcDateFormat != null && isBC(value) ? text + BC_SUFFIX : text;
    }

    @NotNull
    private DateFormat getFormat(@NotNull Object value) {
        if (offsetParts.size() > 1 && value instanceof Date date) {
            int offset = dateFormat.getTimeZone().getOffset(date.getTime()) / 1000;
            if (offset % 60 != 0) {
                return new ExtendedDateFormat(String.join(ZoneOffset.ofTotalSeconds(offset).getId(), offsetParts), locale);
            }
        }
        return dateFormat;
    }

    @Override
    public Object parseValue(String value, Class<?> typeHint) throws ParseException
    {
        String bcText = bcDateFormat == null ? null : removeEra(value);
        boolean bc = bcText != null;
        String text = bc ? bcText : value;
        if (typeHint != null) {
            if (LocalDateTime.class.isAssignableFrom(typeHint)) {
                try {
                    return dateTimePattern.parse(text, bc, LocalDateTime::from);
                } catch (DateTimeParseException e) {
                    throw new ParseException(e.getParsedString(), e.getErrorIndex());
                }
            }
            if (OffsetDateTime.class.isAssignableFrom(typeHint)) {
                try {
                    return dateTimePattern.parse(text, bc, OffsetDateTime::from);
                } catch (DateTimeParseException e) {
                    throw new ParseException(e.getParsedString(), e.getErrorIndex());
                }
            }
        }
        try {
            if (hasZone) {
                return dateTimePattern.parse(text, bc, OffsetDateTime::from);
            } else {
                return dateTimePattern.parse(text, bc, LocalDateTime::from);
            }
        } catch (Exception e) {
            return bc ? bcDateFormat.parse("BC " + text) : dateFormat.parse(text);
        }
    }

}
