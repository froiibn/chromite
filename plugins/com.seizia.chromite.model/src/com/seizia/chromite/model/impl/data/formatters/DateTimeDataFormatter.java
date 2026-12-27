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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.chrono.IsoEra;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.Map;

/**
 * Date and time formatter.
 *
 * 설계: a pattern letter y is the year of the era, so 44 BC and AD 44 have the same text. A date before the year 1 is shown and
 * read with " BC" after the whole text, whatever the pattern: the user's own patterns need no change, and dates of our era
 * keep their text. A pattern that tells the era itself (G) is used as it is.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: the era of dates before the year 1. They were shown and read as dates of our era
 *   (task 912, docs/chromite/bc-dates.md).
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
    private ZoneId zone;
    private DateFormat dateFormat;
    // The same pattern after an era, null if the pattern has no year of era or has the era itself
    private DateFormat bcDateFormat;
    private StringBuffer buffer;
    private FieldPosition position;
    private DateTimeFormatter dateTimeFormatter;
    // Reads the text without its era as a date BC
    private DateTimeFormatter bcDateTimeFormatter;
    private boolean hasZone;

    @Override
    public void init(DBSTypedObject type, @NotNull Locale locale, @NotNull Map<String, Object> properties)
    {
        pattern = CommonUtils.toString(properties.get(PROP_PATTERN));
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
        dateTimeFormatter = DateTimeFormatter.ofPattern(java8DatePattern);
        hasZone = java8DatePattern.contains("Z");
        if (hasLetter('y') && !hasLetter('G')) {
            SimpleDateFormat format = new ExtendedDateFormat("G " + sdfPattern, locale);
            DateFormatSymbols symbols = format.getDateFormatSymbols();
            symbols.setEras(new String[] {"BC", "AD"});
            format.setDateFormatSymbols(symbols);
            format.setLenient(false);
            bcDateFormat = format;
            bcDateTimeFormatter = new DateTimeFormatterBuilder()
                .append(dateTimeFormatter)
                .parseDefaulting(ChronoField.ERA, IsoEra.BCE.getValue())
                .toFormatter();
        }
    }

    private boolean hasLetter(char letter) {
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == letter && !quoted) {
                return true;
            }
        }
        return false;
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
        int year = calendar.get(Calendar.YEAR);
        return LocalDateTime.of(
            calendar.get(Calendar.ERA) == GregorianCalendar.BC ? 1 - year : year,
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE),
            calendar.get(Calendar.SECOND),
            date instanceof Timestamp timestamp ? timestamp.getNanos() : calendar.get(Calendar.MILLISECOND) * 1_000_000);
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
            return value == null ? null : withEra(dateFormat.format(value, buffer, position).toString(), value);
        }
    }

    @NotNull
    private String formatTemporal(@NotNull TemporalAccessor value) {
        return withEra(dateTimeFormatter.format(value), value);
    }

    @NotNull
    private String withEra(@NotNull String text, @NotNull Object value) {
        return bcDateFormat != null && isBC(value) ? text + BC_SUFFIX : text;
    }

    @Override
    public Object parseValue(String value, Class<?> typeHint) throws ParseException
    {
        if (bcDateFormat != null) {
            String text = value.stripTrailing();
            int end = text.length() - BC_SUFFIX.length();
            if (text.regionMatches(true, end, BC_SUFFIX, 0, BC_SUFFIX.length())) {
                String date = text.substring(0, end).stripTrailing();
                return parse(date, bcDateTimeFormatter, "BC " + date, bcDateFormat, typeHint);
            }
        }
        return parse(value, dateTimeFormatter, value, dateFormat, typeHint);
    }

    @NotNull
    private Object parse(
        @NotNull String value,
        @NotNull DateTimeFormatter formatter,
        @NotNull String legacyValue,
        @NotNull DateFormat legacyFormat,
        @Nullable Class<?> typeHint
    ) throws ParseException {
        if (typeHint != null) {
            if (LocalDateTime.class.isAssignableFrom(typeHint)) {
                try {
                    return LocalDateTime.parse(value, formatter);
                } catch (DateTimeParseException e) {
                    throw new ParseException(e.getParsedString(), e.getErrorIndex());
                }
            }
            if (OffsetDateTime.class.isAssignableFrom(typeHint)) {
                try {
                    return OffsetDateTime.parse(value, formatter);
                } catch (DateTimeParseException e) {
                    throw new ParseException(e.getParsedString(), e.getErrorIndex());
                }
            }
        }
        try {
            if (hasZone) {
                return OffsetDateTime.parse(value, formatter);
            } else {
                return LocalDateTime.parse(value, formatter);
            }
        } catch (Exception e) {
            return legacyFormat.parse(legacyValue);
        }
    }

}
