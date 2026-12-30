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
package com.seizia.chromite.model.impl.data.formatters;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.text.ParsePosition;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.chrono.IsoEra;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.format.TextStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.time.temporal.TemporalQuery;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Writes and reads dates in a pattern of java.time, with the seconds of an offset, which the pattern's letters lose.
 *
 * 설계: the letter Z has no seconds, and offsets before the standard times have them (+08:27:52 in Seoul until 1908), so its text
 * named another instant. Such an offset, and only such a one, is written with its seconds. A second pattern reads it: seconds
 * that are optional in one pattern would also change which other offsets are read. The grid's formatter and the CSV import share
 * this class, so the import reads what the export wrote.
 * <p>
 * A text is read only as the date it names: no day is made of 30 February, and nothing may follow the date. What people leave
 * out or write otherwise without another meaning is read by the tolerant readers, after the exact ones: numbers without their
 * zeros, small letters, other digits of the fraction, English month names, no fraction, no seconds, no time, the year first. They
 * read no year below 1000, because 26 is mostly meant as 2026.
 *
 * 변경 이력:
 * - 2026-12-27 처음 작성. 오프셋의 초 (작업 939, docs/chromite/offset-seconds.md)
 * - 2026-12-28 없는 날짜와 날짜 뒤에 다른 글이 붙은 글을 읽지 않음. 2월 30일이 28일로 저장되었다. 시대({@link DateTimeDataFormatter#BC_SUFFIX})를
 *   여기서 읽고, f와 n은 그 수만큼의 소수 자리 (작업 941, docs/chromite/date-input.md)
 * - 2026-12-30 9999년 뒤의 연도를 부호 없이 쓰고, 소수의 자리를 알려 줌 (작업 1336, docs/chromite/bc-dates.md "9999년 뒤의 연도")
 */
public final class DateTimePattern {

    private static final int MAX_FRACTION_DIGITS = 9;
    private static final int MIN_TOLERANT_YEAR = 1000;

    private static final List<ChronoField> INCOMPLETE_TIME_FIELDS = List.of(
        ChronoField.AMPM_OF_DAY,
        ChronoField.HOUR_OF_AMPM,
        ChronoField.MINUTE_OF_HOUR,
        ChronoField.SECOND_OF_MINUTE,
        ChronoField.NANO_OF_SECOND
    );

    private static final String YEAR_LETTERS = "yuY";
    private static final String DAY_AND_MONTH_LETTERS = "dML";
    private static final String HOUR_LETTERS = "HhKk";
    private static final String FRACTION_LETTERS = "[fnS";
    private static final String ZONE_LETTERS = "VvzOXxZ";
    private static final String YEAR_FIRST_PATTERN = "uuuu-MM-dd HH:mm:ss.SSS";
    // What makes the text after the hour more than a time that can be left out
    private static final String NOT_TIME_LETTERS = "GuyYQqMLwWdDFEecaBVzOXxZ";

    // Two numbers that may be a day and a month, and a year. Possessive, so that thousands of blanks are read once
    private static final Pattern DAY_AND_MONTH = Pattern.compile(
        "\\s*+(\\d{1,2}(\\s*+[-/.]\\s*+|\\s++)){2}\\d{1,4}(?!\\d).*+", Pattern.DOTALL);

    private final String pattern;
    private final Locale locale;
    // The pattern has a year of the era but no era
    private final boolean eraMissing;
    private final DateTimeFormatter formatter;
    // The same pattern with the seconds of the offset, null if the pattern has no letter Z
    private final DateTimeFormatter offsetSecondsFormatter;
    private final List<DateTimeFormatter> exactReaders;
    // Of our era, made for the first text that the exact ones don't read
    private volatile List<DateTimeFormatter> tolerantReaders;

    /**
     * @throws IllegalArgumentException java.time does not know the pattern
     */
    public DateTimePattern(@NotNull String pattern) {
        this(pattern, Locale.getDefault(Locale.Category.FORMAT));
    }

    /**
     * @param pattern the letters f and n are digits of the fraction, as S
     * @throws IllegalArgumentException java.time does not know the pattern
     */
    public DateTimePattern(@NotNull String pattern, @NotNull Locale locale) {
        this.pattern = toFractionDigits(pattern);
        this.locale = locale;
        eraMissing = hasLetter(pattern, 'y') && !hasLetter(pattern, 'G');
        formatter = DateTimeFormatter.ofPattern(this.pattern, locale);
        offsetSecondsFormatter = createOffsetSecondsFormatter();
        exactReaders = createExactReaders(false);
    }

    /**
     * Whether a text is a day, a month and a year as numbers, and the pattern has the day or the month first. If it can't be
     * read in the pattern, a server may take the day for the month.
     */
    public static boolean isConfusable(@Nullable String pattern, @NotNull String text) {
        return pattern != null && isDayOrMonthFirst(pattern) && DAY_AND_MONTH.matcher(text).matches();
    }

    private static boolean isDayOrMonthFirst(@NotNull String pattern) {
        int first = findLetter(pattern, YEAR_LETTERS + DAY_AND_MONTH_LETTERS);
        return first >= 0 && DAY_AND_MONTH_LETTERS.indexOf(pattern.charAt(first)) >= 0;
    }

    /**
     * As {@link #isConfusable(String, String)}, for this pattern.
     */
    public boolean isConfusable(@NotNull String text) {
        return isConfusable(pattern, text);
    }

    @Nullable
    private DateTimeFormatter createOffsetSecondsFormatter() {
        return hasLetter(pattern, 'Z') ? append(new DateTimeFormatterBuilder(), pattern, true).toFormatter(locale) : null;
    }

    /**
     * Appends a pattern for reading. The name of a zone is the JVM's own zone if it can be: CST is also the time of Shanghai.
     *
     * @param offsetSeconds Z has seconds
     */
    @NotNull
    private static DateTimeFormatterBuilder append(
        @NotNull DateTimeFormatterBuilder builder,
        @NotNull String pattern,
        boolean offsetSeconds
    ) {
        boolean zoneName = false;
        for (String zonePart : splitAt(pattern, 'z')) {
            if (zoneName) {
                builder.appendZoneText(pattern.contains("zzzz") ? TextStyle.FULL : TextStyle.SHORT, Set.of(ZoneId.systemDefault()));
            }
            zoneName = true;
            boolean offset = false;
            for (String part : offsetSeconds ? splitAt(zonePart, 'Z') : List.of(zonePart)) {
                if (offset) {
                    builder.appendOffset("+HH:MM:SS", "+00:00:00");
                }
                offset = true;
                builder.appendPattern(part);
            }
        }
        return builder;
    }

    @NotNull
    private List<DateTimeFormatter> createExactReaders(boolean bc) {
        List<DateTimeFormatter> readers = new ArrayList<>();
        readers.add(createReader(append(new DateTimeFormatterBuilder(), pattern, false), bc, locale));
        if (offsetSecondsFormatter != null) {
            readers.add(createReader(append(new DateTimeFormatterBuilder(), pattern, true), bc, locale));
        }
        return readers;
    }

    @NotNull
    private List<DateTimeFormatter> createTolerantReaders(boolean bc) {
        List<String> patterns = getPatternAndShorterOnes(pattern);
        if (isDayOrMonthFirst(pattern) && !hasZone(pattern)) {
            // The year first names one date only, but SQL Server reads it as year, day, month if the login's language has the day first
            patterns.addAll(getPatternAndShorterOnes(YEAR_FIRST_PATTERN));
        }
        List<DateTimeFormatter> readers = new ArrayList<>();
        for (String part : patterns) {
            for (Locale language : locale.equals(Locale.ENGLISH) ? List.of(locale) : List.of(locale, Locale.ENGLISH)) {
                DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder().parseCaseInsensitive().parseLenient();
                readers.add(createReader(append(builder, part, false), bc, language));
            }
        }
        return readers;
    }

    @NotNull
    private DateTimeFormatter createReader(@NotNull DateTimeFormatterBuilder builder, boolean bc, @NotNull Locale language) {
        if (eraMissing) {
            // A year of the era names no year without it
            builder.parseDefaulting(ChronoField.ERA, (bc ? IsoEra.BCE : IsoEra.CE).getValue());
        }
        return builder.toFormatter(language).withResolverStyle(ResolverStyle.STRICT);
    }

    /**
     * The pattern, and what is left of it without the fraction, without the seconds and without the time, if only a time
     * follows the date.
     */
    @NotNull
    private static List<String> getPatternAndShorterOnes(@NotNull String pattern) {
        List<String> patterns = new ArrayList<>();
        patterns.add(pattern);
        int hour = findLetter(pattern, HOUR_LETTERS);
        int date = findLetter(pattern, YEAR_LETTERS + DAY_AND_MONTH_LETTERS);
        if (date >= 0 && date < hour && findLetter(pattern.substring(hour), NOT_TIME_LETTERS) < 0) {
            for (String letters : List.of("S", "s", HOUR_LETTERS)) {
                int end = findLetter(pattern, letters);
                if (end >= hour) {
                    patterns.add(cutBefore(pattern, end));
                }
            }
        }
        return patterns;
    }

    /**
     * The pattern up to the last letter before a position: without the separators, which may be quoted.
     */
    @NotNull
    private static String cutBefore(@NotNull String pattern, int position) {
        boolean quoted = false;
        int end = 0;
        for (int i = 0; i < position; i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && isLetter(c)) {
                end = i + 1;
            }
        }
        return pattern.substring(0, end);
    }

    /**
     * What is around the runs of a letter in a pattern. One part if there is none.
     */
    @NotNull
    static List<String> splitAt(@NotNull String pattern, char letter) {
        List<String> parts = new ArrayList<>();
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == letter && !quoted) {
                parts.add(pattern.substring(start, i));
                while (i + 1 < pattern.length() && pattern.charAt(i + 1) == letter) {
                    i++;
                }
                start = i + 1;
            }
        }
        parts.add(pattern.substring(start));
        return parts;
    }

    /**
     * The letter n of java.time is a number of nanoseconds, not digits: .000500 was read as 500 of them. The letter f is
     * unknown to it.
     */
    @NotNull
    private static String toFractionDigits(@NotNull String pattern) {
        StringBuilder result = new StringBuilder(pattern);
        boolean quoted = false;
        int digits = 0;
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            }
            if (quoted || c != 'f' && c != 'n') {
                digits = 0;
            } else if (++digits > MAX_FRACTION_DIGITS) {
                result.deleteCharAt(i--);
            } else {
                result.setCharAt(i, 'S');
            }
        }
        return result.toString();
    }

    /**
     * The position of the fraction of a pattern, with the brackets of an optional one. -1 if there is none.
     */
    static int findFraction(@NotNull String pattern) {
        return findLetter(pattern, FRACTION_LETTERS);
    }

    /**
     * Whether a pattern writes a time zone or an offset.
     */
    public static boolean hasZone(@Nullable String pattern) {
        return pattern != null && findLetter(pattern, ZONE_LETTERS) >= 0;
    }

    private static boolean isLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    /**
     * Whether a pattern has a letter outside its quotes.
     */
    private static boolean hasLetter(@NotNull String pattern, char letter) {
        return findLetter(pattern, String.valueOf(letter)) >= 0;
    }

    /**
     * The position of the first of some letters outside the quotes of a pattern, -1 if there is none.
     */
    private static int findLetter(@NotNull String pattern, @NotNull String letters) {
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && letters.indexOf(c) >= 0) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether the texts of years BC need {@link DateTimeDataFormatter#BC_SUFFIX}.
     */
    boolean isEraMissing() {
        return eraMissing;
    }

    @NotNull
    String format(@NotNull TemporalAccessor value) {
        boolean offsetSeconds = offsetSecondsFormatter != null &&
            value.isSupported(ChronoField.OFFSET_SECONDS) &&
            value.get(ChronoField.OFFSET_SECONDS) % 60 != 0;
        String text = (offsetSeconds ? offsetSecondsFormatter : formatter).format(value);
        if (value.isSupported(ChronoField.YEAR_OF_ERA) && value.get(ChronoField.YEAR_OF_ERA) > DateTimeDataFormatter.LAST_COMMON_YEAR) {
            // java.time writes a sign before a year of more than four digits, which neither java.util.Date nor a server does
            String year = String.valueOf(value.get(ChronoField.YEAR_OF_ERA));
            return text.replace("+" + year, year);
        }
        return text;
    }

    /**
     * @throws DateTimeParseException the text names no date in this pattern
     */
    @NotNull
    public <T> T parse(@NotNull String text, @NotNull TemporalQuery<T> query) {
        String bcText = eraMissing ? removeEra(text) : null;
        boolean bc = bcText != null;
        String date = bc ? bcText : text;
        List<DateTimeFormatter> exact = bc ? createExactReaders(true) : exactReaders;
        for (DateTimeFormatter reader : exact) {
            try {
                if (isInFormat(reader, date)) {
                    return query.queryFrom(checkTime(reader.parse(date)));
                }
            } catch (DateTimeException ignored) {
                // The next one
            }
        }
        String stripped = date.strip();
        for (DateTimeFormatter reader : bc ? createTolerantReaders(true) : getTolerantReaders()) {
            try {
                if (isInFormat(reader, stripped)) {
                    TemporalAccessor value = checkTime(reader.parse(stripped));
                    if (isTolerable(value)) {
                        return query.queryFrom(value);
                    }
                }
            } catch (DateTimeException ignored) {
                // The next one
            }
        }
        // Not read by the pattern itself either: its error is the one to tell
        return exact.getFirst().parse(date, parsed -> query.queryFrom(checkTime(parsed)));
    }

    /**
     * Whether a text has the letters and numbers of a format; they may still name no date. An import asks this of many readers
     * for every row, and the exceptions of {@link DateTimeFormatter#parse} would take most of its time.
     */
    private static boolean isInFormat(@NotNull DateTimeFormatter reader, @NotNull String text) {
        ParsePosition position = new ParsePosition(0);
        return reader.parseUnresolved(text, position) != null && position.getErrorIndex() < 0 && position.getIndex() == text.length();
    }

    @NotNull
    private List<DateTimeFormatter> getTolerantReaders() {
        List<DateTimeFormatter> readers = tolerantReaders;
        if (readers == null) {
            readers = createTolerantReaders(false);
            tolerantReaders = readers;
        }
        return readers;
    }

    /**
     * Refuses a text whose time says too little: hh without a names two hours, and the date alone would be midnight.
     */
    @NotNull
    private static TemporalAccessor checkTime(@NotNull TemporalAccessor parsed) {
        if (parsed.query(TemporalQueries.localTime()) == null) {
            for (ChronoField field : INCOMPLETE_TIME_FIELDS) {
                if (parsed.isSupported(field)) {
                    throw new DateTimeException("The text names no time of the day");
                }
            }
        }
        return parsed;
    }

    /**
     * A wall time that java.util.Date does not have is left to the server, which stores it as it is written.
     */
    private static boolean isTolerable(@NotNull TemporalAccessor value) {
        if (value.isSupported(ChronoField.YEAR_OF_ERA) && value.get(ChronoField.YEAR_OF_ERA) < MIN_TOLERANT_YEAR) {
            return false;
        }
        LocalDate date = value.query(TemporalQueries.localDate());
        LocalTime time = value.query(TemporalQueries.localTime());
        return date == null || value.query(TemporalQueries.zone()) != null
            || DateTimeDataFormatter.isInJavaCalendar(time == null ? date.atStartOfDay() : date.atTime(time));
    }

    /**
     * The text before {@link DateTimeDataFormatter#BC_SUFFIX} (in any case), null if the text does not end so.
     */
    @Nullable
    private static String removeEra(@NotNull String text) {
        String suffix = DateTimeDataFormatter.BC_SUFFIX;
        String date = text.stripTrailing();
        int end = date.length() - suffix.length();
        return date.regionMatches(true, end, suffix, 0, suffix.length()) ? date.substring(0, end).stripTrailing() : null;
    }
}
