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

import java.time.chrono.IsoEra;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQuery;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes and reads dates in a pattern of java.time, with the seconds of an offset, which the pattern's letters lose.
 *
 * 설계: the letter Z has no seconds, and offsets before the standard times have them (+08:27:52 in Seoul until 1908), so its text
 * named another instant. Such an offset, and only such a one, is written with its seconds. A second pattern reads it: seconds
 * that are optional in one pattern would also change which other offsets are read. The grid's formatter and the CSV import share
 * this class, so the import reads what the export wrote.
 *
 * 변경 이력:
 * - 2026-12-27 처음 작성. 오프셋의 초 (작업 939, docs/chromite/offset-seconds.md)
 */
public final class DateTimePattern {

    private final DateTimeFormatter formatter;
    // The same pattern with the seconds of the offset, null if the pattern has no letter Z
    private final DateTimeFormatter offsetSecondsFormatter;

    /**
     * @throws IllegalArgumentException java.time does not know the pattern
     */
    public DateTimePattern(@NotNull String pattern) {
        formatter = DateTimeFormatter.ofPattern(pattern);
        offsetSecondsFormatter = createOffsetSecondsFormatter(pattern);
    }

    @Nullable
    private static DateTimeFormatter createOffsetSecondsFormatter(@NotNull String pattern) {
        List<String> parts = splitAtOffset(pattern);
        if (parts.size() == 1) {
            return null;
        }
        DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder().appendPattern(parts.get(0));
        for (String part : parts.subList(1, parts.size())) {
            builder.appendOffset("+HH:MM:SS", "+00:00:00").appendPattern(part);
        }
        return builder.toFormatter();
    }

    /**
     * What is around the letters Z of a pattern. One part if there is none.
     */
    @NotNull
    static List<String> splitAtOffset(@NotNull String pattern) {
        List<String> parts = new ArrayList<>();
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == 'Z' && !quoted) {
                parts.add(pattern.substring(start, i));
                while (i + 1 < pattern.length() && pattern.charAt(i + 1) == 'Z') {
                    i++;
                }
                start = i + 1;
            }
        }
        parts.add(pattern.substring(start));
        return parts;
    }

    /**
     * Whether a pattern has a letter outside its quotes.
     */
    static boolean hasLetter(@NotNull String pattern, char letter) {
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

    @NotNull
    String format(@NotNull TemporalAccessor value) {
        boolean offsetSeconds = offsetSecondsFormatter != null &&
            value.isSupported(ChronoField.OFFSET_SECONDS) &&
            value.get(ChronoField.OFFSET_SECONDS) % 60 != 0;
        return (offsetSeconds ? offsetSecondsFormatter : formatter).format(value);
    }

    /**
     * @param bc whether the years of the era in the text are years BC
     * @throws DateTimeParseException the text is not in this pattern
     */
    @NotNull
    public <T> T parse(@NotNull String text, boolean bc, @NotNull TemporalQuery<T> query) {
        try {
            return parse(formatter, text, bc, query);
        } catch (DateTimeParseException e) {
            if (offsetSecondsFormatter != null) {
                try {
                    return parse(offsetSecondsFormatter, text, bc, query);
                } catch (DateTimeParseException ignored) {
                    // The error of the pattern itself is the one to tell
                }
            }
            throw e;
        }
    }

    @NotNull
    private static <T> T parse(
        @NotNull DateTimeFormatter formatter,
        @NotNull String text,
        boolean bc,
        @NotNull TemporalQuery<T> query
    ) {
        if (!bc) {
            return formatter.parse(text, query);
        }
        return new DateTimeFormatterBuilder()
            .append(formatter)
            .parseDefaulting(ChronoField.ERA, IsoEra.BCE.getValue())
            .toFormatter()
            .parse(text, query);
    }
}
