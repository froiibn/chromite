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
package com.seizia.chromite.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Time;
import java.time.LocalTime;
import java.util.Date;

/**
 * A time of day with all digits of its fraction. A java.sql.Time has milliseconds, and its toLocalTime() not even those.
 *
 * 설계: {@code java.sql.Time}을 상속하므로 시각 고르기, 엑셀의 시각 칸, CSV의 따옴표처럼 {@code Time}이나 {@code Date}를 알아보는 코드가 이것을 몰라도
 * 되고, 보이는 글도 같다. {@code LocalTime}이면 그 코드가 모두 시각이 아닌 값으로 본다. 밀리초까지만 같은 두 시각은 다르다: 순서는
 * {@code compareTo}가, 같은지는 {@code equals}가 가른다. {@code Time.equals}는 고칠 수 없어서 {@code Time}이 왼쪽이면 밀리초까지만 본다. 그래서 한
 * 열의 값은 모두 이 형식으로 읽고, 두 형식이 섞이는 비교는 {@code DBUtils.compareDataValues}가 {@link #toLocalTime(Time)}으로 한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1001, docs/chromite/exact-times.md)
 */
public final class DBDExactTime extends Time {

    private static final int NANOS_IN_MILLI = 1_000_000;

    private final LocalTime time;

    public DBDExactTime(@NotNull LocalTime time) {
        // The milliseconds are cut, never rounded: 23:59:59.9999999 stays in its second
        super(Time.valueOf(time).getTime() + time.getNano() / NANOS_IN_MILLI);
        this.time = time;
    }

    /**
     * The time of day of any java.sql.Time with the digits that it has.
     */
    @NotNull
    public static LocalTime toLocalTime(@NotNull Time value) {
        return value instanceof DBDExactTime exact ? exact.time
            : value.toLocalTime().withNano((int) Math.floorMod(value.getTime(), 1000L) * NANOS_IN_MILLI);
    }

    @Override
    @NotNull
    public LocalTime toLocalTime() {
        return time;
    }

    @Override
    public int compareTo(@NotNull Date other) {
        int result = super.compareTo(other);
        return result != 0 || !(other instanceof Time otherTime) ? result : time.compareTo(toLocalTime(otherTime));
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return super.equals(other) && (!(other instanceof Time otherTime) || time.equals(toLocalTime(otherTime)));
    }

    @Override
    public int hashCode() {
        // The one of a java.sql.Time, which may be equal
        return super.hashCode();
    }
}
