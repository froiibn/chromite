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
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDataFormatterProfile;
import com.seizia.chromite.model.data.DBDExactTime;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.time.ExtendedDateFormat;

import java.sql.Time;
import java.sql.Timestamp;
import java.text.DateFormat;
import java.text.FieldPosition;
import java.text.ParseException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Date and time formatter.
 *
 * 설계: a pattern letter y is the year of the era, so 44 BC and AD 44 have the same text. A date before the year 1 is shown and
 * read with " BC" after the whole text, whatever the pattern: the user's own patterns need no change, and dates of our era
 * keep their text. A pattern that tells the era itself (G) is used as it is. The letter Z writes and reads the seconds of an
 * offset that has them (+08:27:52), and only of such a one. All texts are read by {@link DateTimePattern}, which refuses what
 * names no date; SimpleDateFormat, which writes the java.util dates, ignores what follows the date.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: the era of dates before the year 1. They were shown and read as dates of our era
 *   (task 912, docs/chromite/bc-dates.md).
 * - 2026-12-27 Chromite: the seconds of an offset. Its text named another instant (task 939, docs/chromite/offset-seconds.md).
 * - 2026-12-28 Chromite: a text that names no date is not read. 30 February became the 28th, and a text after the date was
 *   ignored. A text shown in the zone of the options is read in it ({@link #toInstantInZone}), a day before 1582 is shown in it
 *   (task 941, docs/chromite/date-input.md).
 * - 2026-12-28 Chromite: what the columns of a database need to refuse a day that its calendar does not have
 *   (task 968, docs/chromite/bc-dates.md "다른 달력의 날짜").
 * - 2026-12-28 Chromite: tells the java.util dates that may stand for a time they can't have ({@link #isMovedTime})
 *   (task 983, docs/chromite/missing-times.md).
 * - 2026-12-28 Chromite: {@link #toLocalDateTime} keeps all digits of a time of day (task 1001, docs/chromite/exact-times.md).
 * - 2026-12-28 Chromite: {@link #toTimestamp} takes a day that java.util.Date does not have in UTC. It became another instant
 *   (task 1028, docs/chromite/offset-seconds.md).
 * - 2026-12-28 Chromite: reads a typed year BC for all that use java.time ({@link #toIsoText}, from the Agent tools); a year 0 is
 *   refused as one with a sign (task 1035, docs/chromite/bc-dates.md).
 * - 2026-12-28 Chromite: {@link #toIsoText} reads years after 9999 as PostgreSQL writes them (12026-01-01), and
 *   {@link #isAfterYear9999} tells them for the servers that have none (task 1042, docs/chromite/bc-dates.md).
 * - 2026-12-29 Chromite: tells whether the user has set the pattern ({@link #isDefaultPattern}) (task 1184,
 *   docs/chromite/exact-times.md "CSV와 XML").
 * - 2026-12-30 Chromite: {@link #toText} writes all digits of a time of day. A copy into a column of texts cut them (task 1326,
 *   docs/chromite/exact-times.md "글자 열로 복사").
 * - 2026-12-30 Chromite: {@link #toText} writes the era of a date BC and all digits of a year after 9999. 44 BC became AD 44 and
 *   the day 12026-06-01 became 2026-06-01 (task 1331, docs/chromite/bc-dates.md "글자 열로 복사").
 * - 2026-12-30 Chromite: the fraction is in its place after a year of five digits, and in patterns whose parts have no fixed
 *   length (d.M.yyyy). An edited value lost its fraction or got other seconds (task 1336, docs/chromite/bc-dates.md
 *   "9999년 뒤의 연도").
 * - 2026-12-30 Chromite: {@link #toInstantText}, the text of an instant for a column of texts (task 1327,
 *   docs/chromite/exact-times.md "글자 열로 복사하는 순간").
 * - 2026-12-30 Chromite: {@link #toZonedText}, the text of an instant for a file (task 1362, docs/chromite/exact-times.md
 *   "파일로 내보내는 순간").
 */
public class DateTimeDataFormatter implements DBDDataFormatter {

    public static final String PROP_PATTERN = "pattern";
    public static final String PROP_TIMEZONE = "timezone";

    /**
     * What follows the text of a date before the year 1.
     */
    public static final String BC_SUFFIX = " BC";

    private static final Pattern ERA_YEAR = Pattern.compile("(?!0000)\\d{4}-");
    private static final String YEAR_ZERO = "0000-";
    private static final Pattern LONG_YEAR = Pattern.compile("[1-9]\\d{4,}-");
    static final int LAST_COMMON_YEAR = 9999;
    // BC in another place or form (B.C., BCE), which the parts read after a date would lose
    private static final Pattern OTHER_ERA = Pattern.compile("(?i)(?<![a-z])B\\.?C");
    // Some days into the year 1 in every time zone: a quick test before the calendar's
    private static final long YEAR_ONE = -62_135_000_000_000L;
    // Later than 15 October 1582 in every time zone: java.util.Date has the Gregorian calendar from there on
    private static final long GREGORIAN = -12_219_000_000_000L;
    // October 1582 in every time zone, from before the 15th to after the 24th, and the days that the calendar skipped
    private static final long MOVED_DAYS_START = -12_219_400_000_000L;
    private static final long MOVED_DAYS_END = -12_218_300_000_000L;
    private static final int SKIPPED_DAYS = 10;
    private static final LocalDate FIRST_SKIPPED_DAY = LocalDate.of(1582, 10, 5);
    private static final long DAY = 86_400_000L;
    // Some days within the years that have four digits, in every time zone and calendar
    private static final long FOUR_DIGITS_START = LocalDate.of(-9990, 1, 1).toEpochDay() * DAY;
    private static final long FOUR_DIGITS_END = LocalDate.of(9999, 12, 1).toEpochDay() * DAY;
    // Parts whose texts are as long as their letters, for years of four digits
    private static final Pattern FIXED_LENGTH = Pattern.compile(
        "(?:[^a-zA-Z']|'[^']*'(?!')|yy|MM(?!M)|dd|HH|hh|kk|KK|mm|ss)*+");
    // The era follows the offset (toInstantText)
    private static final DateTimeFormatter INSTANT_FORMAT = new DateTimeFormatterBuilder()
        .appendValue(ChronoField.YEAR_OF_ERA, 4, 19, SignStyle.NOT_NEGATIVE)
        .appendPattern("-MM-dd HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .appendOffset("+HH:MM:ss", "+00:00")
        .toFormatter(Locale.ROOT);

    private String pattern;
    private Locale locale;
    private ZoneId zone;
    private DateFormat dateFormat;
    private StringBuffer buffer;
    private FieldPosition position;
    private DateTimePattern dateTimePattern;
    // What is around the offset of dateFormat
    private List<String> offsetParts;
    // For the texts in which dateFormat would write the fraction in the wrong place
    private FractionFormat fractionFormat;
    private boolean fractionMoves;

    /**
     * ExtendedDateFormat writes the fraction where its letters are in the pattern, which is another place in the text if the parts
     * before it are longer or shorter than their letters. It is right in a pattern that starts with the fraction.
     */
    private record FractionFormat(@NotNull DateFormat before, @NotNull DateFormat fromFraction) {
        @NotNull
        static FractionFormat of(@NotNull String pattern, @NotNull Locale locale) {
            int fraction = Math.max(0, DateTimePattern.findFraction(pattern));
            return new FractionFormat(
                new ExtendedDateFormat(pattern.substring(0, fraction), locale),
                new ExtendedDateFormat(pattern.substring(fraction), locale));
        }

        @NotNull
        String format(@NotNull Date date) {
            return before.format(date) + fromFraction.format(date);
        }
    }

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
        dateTimePattern = new DateTimePattern(pattern, locale);
        offsetParts = DateTimePattern.splitAt(sdfPattern, 'Z');
        fractionFormat = FractionFormat.of(sdfPattern, locale);
        int fraction = DateTimePattern.findFraction(sdfPattern);
        fractionMoves = fraction > 0 && !FIXED_LENGTH.matcher(sdfPattern.substring(0, fraction)).matches();
    }

    /**
     * Whether the settings have the default pattern for a type of formatter.
     */
    public static boolean isDefaultPattern(@NotNull DBDFormatSettings settings, @NotNull String formatterId) {
        DBDDataFormatterProfile profile = settings.getDataFormatterProfile();
        return !profile.getFormatterProperties(profile.getPreferenceStore(), formatterId).containsKey(PROP_PATTERN);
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
     * Whether a date or date and time is after the year 9999, the last one of most servers.
     */
    public static boolean isAfterYear9999(@Nullable Object value) {
        if (value instanceof Date date) {
            return date.getTime() > 0 && toCalendar(date).get(Calendar.YEAR) > LAST_COMMON_YEAR;
        }
        return value instanceof TemporalAccessor temporal && temporal.isSupported(ChronoField.YEAR)
            && temporal.get(ChronoField.YEAR) > LAST_COMMON_YEAR;
    }

    /**
     * Whether a date is 29 February. java.util.Date has more of them than java.time: it has the Julian calendar before 1582.
     */
    public static boolean isLeapDay(@Nullable Object value) {
        if (value instanceof Date date) {
            Calendar calendar = toCalendar(date);
            return calendar.get(Calendar.MONTH) == Calendar.FEBRUARY && calendar.get(Calendar.DAY_OF_MONTH) == 29;
        }
        return value instanceof TemporalAccessor temporal && temporal.isSupported(ChronoField.EPOCH_DAY)
            && temporal.get(ChronoField.MONTH_OF_YEAR) == 2 && temporal.get(ChronoField.DAY_OF_MONTH) == 29;
    }

    /**
     * Whether a server that counts all days from the year 1 on in the Gregorian calendar has the day of a value, in a column
     * without an offset. True for what is no date.
     */
    public static boolean isGregorianDay(@Nullable Object value) {
        Object local = toLocalValue(value);
        if (local instanceof Date date && date.getTime() > GREGORIAN) {
            return true;
        }
        return !isBC(local) && !(local instanceof Date date && isLeapDay(date) && !Year.isLeap(toCalendar(date).get(Calendar.YEAR)));
    }

    /**
     * The value that a column without an offset gets: the wall time in the JVM's zone for a value with an offset.
     */
    @Nullable
    public static Object toLocalValue(@Nullable Object value) {
        if (value instanceof ZonedDateTime zoned) {
            return toTimestamp(zoned.toOffsetDateTime());
        }
        return value instanceof OffsetDateTime dateTime ? toTimestamp(dateTime) : value;
    }

    /**
     * The text of a typed date as ISO 8601 has it, for java.time: 0044-03-15 BC becomes -0043-03-15. Other forms of such a year are
     * refused: a year with a sign is 44 BC in an Oracle literal (-0044) and 45 BC in ISO 8601, and only ISO 8601 has a year 0.
     * A year of more than four digits gets the plus that java.time wants and no server writes.
     */
    @NotNull
    public static String toIsoText(@NotNull String text) {
        int end = text.length() - BC_SUFFIX.length();
        boolean bc = text.regionMatches(true, end, BC_SUFFIX, 0, BC_SUFFIX.length());
        String date = bc ? text.substring(0, end).stripTrailing() : text;
        boolean signed = date.length() > 1 && date.charAt(0) == '-' && Character.isDigit(date.charAt(1));
        if (signed || date.startsWith(YEAR_ZERO) || OTHER_ERA.matcher(date).find() || bc && !ERA_YEAR.matcher(date).lookingAt()) {
            throw new DateTimeParseException("A year BC is written as 0044-03-15 BC", text, 0);
        }
        if (!bc) {
            return LONG_YEAR.matcher(text).lookingAt() ? "+" + text : text;
        }
        int year = 1 - Integer.parseInt(date.substring(0, 4));
        return (year == 0 ? "0000" : String.format("%05d", year)) + date.substring(4);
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
            switch (date) {
                case Timestamp timestamp -> timestamp.getNanos();
                case DBDExactTime time -> time.toLocalTime().getNano();
                default -> calendar.get(Calendar.MILLISECOND) * 1_000_000;
            });
    }

    /**
     * Whether java.util.Date has this wall time in the JVM's zone. It has neither the hour that daylight saving time skips nor
     * the days that the Gregorian calendar skipped in October 1582, and makes another time of them.
     */
    public static boolean isInJavaCalendar(@NotNull LocalDateTime dateTime) {
        try {
            return toLocalDateTime(Timestamp.valueOf(dateTime)).equals(dateTime);
        } catch (DateTimeException e) {
            return false;
        }
    }

    /**
     * Whether java.sql.Date has this day. A day whose first hour is skipped is one: its text is the day all the same.
     */
    public static boolean isInJavaCalendar(@NotNull LocalDate date) {
        try {
            return toLocalDateTime(java.sql.Date.valueOf(date)).toLocalDate().equals(date);
        } catch (DateTimeException e) {
            return false;
        }
    }

    /**
     * The text of a value for a column of texts. A java.sql.Time has no fraction in its own text. A wall time that java.util.Date
     * does not have gets the form of a Timestamp, as the other times of its column have it.
     * <p>
     * A date BC has the text of the default formats: java.sql leaves the era out, java.time writes another year, and the app reads
     * no other form of it for the columns of every database. A java.sql.Date writes only the last four digits of its year.
     */
    @NotNull
    public static String toText(@NotNull Object value) {
        boolean longYear = isAfterYear9999(value);
        if (isBC(value) || longYear && value instanceof java.sql.Date) {
            return toDefaultText(value);
        }
        if (longYear && value instanceof TemporalAccessor) {
            // Servers don't read the sign of java.time
            String text = value.toString();
            return text.startsWith("+") ? text.substring(1) : text;
        }
        if (value instanceof Time time) {
            return DateTimeFormatter.ISO_LOCAL_TIME.format(DBDExactTime.toLocalTime(time));
        }
        if (!(value instanceof LocalDateTime dateTime) || isInJavaCalendar(dateTime)) {
            return value.toString();
        }
        Timestamp sameFraction = Timestamp.valueOf(dateTime);
        String text = sameFraction.toString();
        return dateTime.toLocalDate() + " " + dateTime.toLocalTime().truncatedTo(ChronoUnit.SECONDS)
            .format(DateTimeFormatter.ISO_LOCAL_TIME) + text.substring(text.lastIndexOf('.'));
    }

    /**
     * The text of an instant with its offset, in the form that PostgreSQL writes and most servers read. The era stands after the
     * offset, as PostgreSQL has it.
     */
    @NotNull
    public static String toInstantText(@NotNull OffsetDateTime instant) {
        String text = INSTANT_FORMAT.format(instant);
        return isBC(instant) ? text + BC_SUFFIX : text;
    }

    /**
     * The text of an instant for a file: all digits of the fraction and the offset, in the default format of a type with a time zone.
     */
    @NotNull
    public static String toZonedText(@NotNull OffsetDateTime instant) {
        return DBValueFormatting.addFraction(ZonedFormat.DEFAULT.formatValue(instant), instant);
    }

    // Made once, since an export writes many
    private static final class ZonedFormat {
        private static final DateTimeDataFormatter DEFAULT = createFormatter(DBConstants.DEFAULT_TIMESTAMP_TZ_FORMAT);
    }

    @NotNull
    private static DateTimeDataFormatter createFormatter(@NotNull String pattern) {
        DateTimeDataFormatter formatter = new DateTimeDataFormatter();
        formatter.init(null, Locale.ENGLISH, Map.of(PROP_PATTERN, pattern));
        return formatter;
    }

    @NotNull
    private static String toDefaultText(@NotNull Object value) {
        String pattern = switch (value) {
            case java.sql.Date date -> DBConstants.DEFAULT_DATE_FORMAT;
            case LocalDate date -> DBConstants.DEFAULT_DATE_FORMAT;
            case OffsetDateTime dateTime -> DBConstants.DEFAULT_TIMESTAMP_TZ_FORMAT;
            case ZonedDateTime dateTime -> DBConstants.DEFAULT_TIMESTAMP_TZ_FORMAT;
            default -> DBConstants.DEFAULT_TIMESTAMP_FORMAT;
        };
        return DBValueFormatting.addFraction(createFormatter(pattern).formatValue(value), value);
    }

    /**
     * Whether a driver may have made this value of a wall time that java.util.Date does not have ({@link #isInJavaCalendar}):
     * 03:30 of 02:30 in the hour that daylight saving time skips. Quick for all other values, since every value read is asked.
     */
    public static boolean isMovedTime(@NotNull Date date) {
        long time = date.getTime();
        LocalDateTime missing;
        if (time > MOVED_DAYS_START && time < MOVED_DAYS_END) {
            missing = toLocalDateTime(date).minusDays(SKIPPED_DAYS);
        } else {
            TimeZone zone = TimeZone.getDefault();
            // Whole days are skipped too (Samoa, 30 December 2011)
            int skipped = zone.getOffset(time) - zone.getOffset(time - DAY);
            if (skipped <= 0) {
                return false;
            }
            missing = toLocalDateTime(date).minus(skipped, ChronoUnit.MILLIS);
        }
        return !isInJavaCalendar(missing) && Timestamp.valueOf(missing).getTime() == time;
    }

    /**
     * The wall time and offset of a timestamp in the JVM's zone as java.util.Date has them: the Julian calendar before
     * 1582, and before 1900 the zone's offset, not its local mean time.
     */
    @NotNull
    public static OffsetDateTime toOffsetDateTime(@NotNull Timestamp timestamp) {
        return toOffsetDateTime(timestamp, TimeZone.getDefault().getOffset(timestamp.getTime()));
    }

    /**
     * The wall time of a timestamp at an offset, in the calendar of java.util.Date. Servers have no leap day that only the
     * Julian calendar has (1500-02-29): such a time is told in the nearest offset where it is another day.
     *
     * @param offset in milliseconds
     */
    @NotNull
    public static OffsetDateTime toOffsetDateTime(@NotNull Timestamp timestamp, int offset) {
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
        LocalDate day = dateTime.toLocalDate();
        if (!day.isBefore(FIRST_SKIPPED_DAY) && day.isBefore(FIRST_SKIPPED_DAY.plusDays(SKIPPED_DAYS))) {
            // 1582-10-14 12:00 -14:00 is 10-15 in UTC, which the calendar has
            dateTime = dateTime.withOffsetSameInstant(ZoneOffset.UTC);
        }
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

    /**
     * The instant of a typed wall time in the zone that the texts are shown in. The value itself if there is no such zone, or if
     * the text named an offset or no date.
     */
    @NotNull
    public Object toInstantInZone(@NotNull Object value) {
        return zone != null && value instanceof LocalDateTime dateTime ? dateTime.atZone(zone).toOffsetDateTime() : value;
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
        if (value instanceof Timestamp timestamp && zone != null) {
            return formatTemporal(toOffsetDateTime(timestamp).atZoneSameInstant(zone));
        }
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
            return withEra(formatDate(value), value);
        }
    }

    @NotNull
    private String formatTemporal(@NotNull TemporalAccessor value) {
        return withEra(dateTimePattern.format(value), value);
    }

    @NotNull
    private String withEra(@NotNull String text, @NotNull Object value) {
        return dateTimePattern.isEraMissing() && isBC(value) ? text + BC_SUFFIX : text;
    }

    @NotNull
    private String formatDate(@NotNull Object value) {
        if (value instanceof Date date) {
            if (offsetParts.size() > 1) {
                int offset = dateFormat.getTimeZone().getOffset(date.getTime()) / 1000;
                if (offset % 60 != 0) {
                    return FractionFormat.of(String.join(ZoneOffset.ofTotalSeconds(offset).getId(), offsetParts), locale).format(date);
                }
            }
            if (fractionMoves || date.getTime() < FOUR_DIGITS_START || date.getTime() > FOUR_DIGITS_END) {
                return fractionFormat.format(date);
            }
        }
        return dateFormat.format(value, buffer, position).toString();
    }

    @Override
    public Object parseValue(String value, Class<?> typeHint) throws ParseException
    {
        try {
            if (typeHint != null && LocalDateTime.class.isAssignableFrom(typeHint)) {
                return dateTimePattern.parse(value, LocalDateTime::from);
            }
            if (typeHint != null && OffsetDateTime.class.isAssignableFrom(typeHint)) {
                return dateTimePattern.parse(value, OffsetDateTime::from);
            }
            Object result = dateTimePattern.parse(value, DateTimeDataFormatter::toValue);
            return result instanceof OffsetDateTime dateTime ? withWholeOffset(dateTime, value) : result;
        } catch (DateTimeParseException e) {
            throw new ParseException(e.getMessage(), e.getErrorIndex());
        }
    }

    /**
     * The letter X writes +05 for the offset +05:30, and XXX leaves out its seconds. If the text is the one of the same wall time
     * in the JVM's zone, that time is meant.
     */
    @NotNull
    private OffsetDateTime withWholeOffset(@NotNull OffsetDateTime parsed, @NotNull String text) {
        Timestamp wallTime = Timestamp.valueOf(parsed.toLocalDateTime());
        OffsetDateTime local = toOffsetDateTime(wallTime);
        return !local.getOffset().equals(parsed.getOffset()) && text.equals(formatValue(wallTime)) ? local : parsed;
    }

    /**
     * An OffsetDateTime if the text has an offset or a zone, otherwise a LocalDateTime: of a date its start. A time without a
     * date is a Timestamp on 1970-01-01, as the java.sql.Time that is made of it.
     */
    @NotNull
    private static Object toValue(@NotNull TemporalAccessor parsed) {
        ZoneId zone = parsed.query(TemporalQueries.zone());
        if (ZoneId.systemDefault().equals(zone)) {
            // A wall time, as the texts without a zone: java.util.Date has other offsets for it before 1900
            zone = null;
        }
        LocalDate date = parsed.query(TemporalQueries.localDate());
        LocalTime time = parsed.query(TemporalQueries.localTime());
        if (date == null) {
            LocalDateTime dateTime = LocalTime.from(parsed).atDate(LocalDate.EPOCH);
            return zone == null ? Timestamp.valueOf(dateTime) : Timestamp.from(dateTime.atZone(zone).toInstant());
        }
        if (time == null) {
            LocalDateTime dateTime = date.atStartOfDay();
            if (!isInJavaCalendar(dateTime)) {
                // The server stores the day as it is written
                throw new DateTimeException("Not in the calendar of java.util.Date: " + date);
            }
            return dateTime;
        }
        return zone == null ? date.atTime(time) : ZonedDateTime.from(parsed).toOffsetDateTime();
    }

}
