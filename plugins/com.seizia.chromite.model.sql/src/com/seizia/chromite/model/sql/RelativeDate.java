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
package com.seizia.chromite.model.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A date said relative to the day of the run: {@code yesterday}, {@code 7 days ago}, {@code first day of last month}.
 *
 * 설계: 저장한 쿼리와 예약은 돌 때마다 다른 기간을 읽어야 하는데 매개변수의 값은 글자로 저장된다. 그 글자로 날짜 대신 쓰는 말이고, 돌 때 앱의
 * 시간대의 오늘을 기준으로 날짜가 된다. 쿼리 파일은 여러 사람이 함께 쓰므로 말은 화면 언어와 상관없이 영어다. 화면의 말은 {@code ui.swing}이 보인다.
 * 서버의 {@code now()}로 바꾸지 않는 것은 DB마다 식이 다르고 서버의 시간대가 사용자의 오늘과 다를 수 있어서다.
 * 저장한 작업의 변수는 형식이 없는 SQL 글자라서 날짜 자리에 중괄호로 쓴다({@link #resolveMarks}): {@code DATE '{yesterday}'}.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (로드맵 8, docs/chromite/swing-query-library.md "상대 날짜")
 */
public final class RelativeDate {

    private static final String DAY = "(?:(today)|(yesterday)|(\\d{1,5})\\s+days?\\s+ago|(first|last)\\s+day\\s+of\\s+(this|last)\\s+(month|year))"; //$NON-NLS-1$
    // A time may follow
    private static final Pattern VALUE = Pattern.compile(DAY + "(?=$|\\s+\\d)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern MARK = Pattern.compile("\\{" + DAY + "\\}", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$ //$NON-NLS-2$

    /**
     * The days to offer in a list.
     */
    public static final List<String> COMMON_DAYS = List.of(
        "today", //$NON-NLS-1$
        "yesterday", //$NON-NLS-1$
        "7 days ago", //$NON-NLS-1$
        "30 days ago", //$NON-NLS-1$
        "first day of this month", //$NON-NLS-1$
        "first day of last month", //$NON-NLS-1$
        "last day of last month", //$NON-NLS-1$
        "first day of this year" //$NON-NLS-1$
    );

    private RelativeDate() {
    }

    /**
     * Whether the text begins with such a day. Its time, if any, is not checked.
     */
    public static boolean isRelative(@Nullable String text) {
        return text != null && VALUE.matcher(text.trim()).lookingAt();
    }

    /**
     * The text with the date ({@code yyyy-MM-dd}) in place of the day it begins with, any other text as it is.
     */
    @NotNull
    public static String resolve(@NotNull String text) {
        String trimmed = text.trim();
        Matcher matcher = VALUE.matcher(trimmed);
        return matcher.lookingAt() ? getDate(matcher, LocalDate.now()) + trimmed.substring(matcher.end()) : text;
    }

    /**
     * The day that a relative value begins with, without the time.
     */
    @NotNull
    public static String getDay(@NotNull String value) {
        Matcher matcher = VALUE.matcher(value.trim());
        if (!matcher.lookingAt()) {
            throw new IllegalArgumentException("Not a relative date: " + value); //$NON-NLS-1$
        }
        return matcher.group();
    }

    /**
     * The day that a relative value begins with, as {@link #resolveMarks} finds it in SQL text.
     */
    @NotNull
    public static String getMark(@NotNull String value) {
        return "{" + getDay(value) + "}"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The SQL text with the dates in place of the days in braces.
     */
    @NotNull
    public static String resolveMarks(@NotNull String sql) {
        LocalDate today = LocalDate.now();
        return MARK.matcher(sql).replaceAll(mark -> getDate(mark, today).toString());
    }

    @NotNull
    private static LocalDate getDate(@NotNull MatchResult day, @NotNull LocalDate today) {
        if (day.group(1) != null) {
            return today;
        }
        if (day.group(2) != null) {
            return today.minusDays(1);
        }
        if (day.group(3) != null) {
            return today.minusDays(Integer.parseInt(day.group(3)));
        }
        boolean month = day.group(6).equalsIgnoreCase("month"); //$NON-NLS-1$
        LocalDate first = month ? today.withDayOfMonth(1) : today.withDayOfYear(1);
        ChronoUnit unit = month ? ChronoUnit.MONTHS : ChronoUnit.YEARS;
        if (day.group(5).equalsIgnoreCase("last")) { //$NON-NLS-1$
            first = first.minus(1, unit);
        }
        return day.group(4).equalsIgnoreCase("first") ? first : first.plus(1, unit).minusDays(1); //$NON-NLS-1$
    }
}
