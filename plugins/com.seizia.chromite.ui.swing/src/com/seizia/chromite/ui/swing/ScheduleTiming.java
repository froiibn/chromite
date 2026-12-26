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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * When a scheduled run happens: every N minutes/hours, daily at hh:mm, weekdays (Monday-Friday) at hh:mm; and whether the
 * schedule is on. Shared by the scheduled library queries ({@link QueryLibrarySchedule}) and the scheduled saved tasks
 * ({@link TaskScheduler}), which both run on the one {@link RunScheduler}.
 *
 * 설계:
 * <ul>
 *     <li>시각 형태는 세 가지만 둔다. cron 문법 없이 간단한 화면({@link ScheduleWhenPanel})으로 정하기 위해서다.</li>
 *     <li>시각은 이 PC의 지역 시각({@link LocalDateTime})이다. 서머타임이 바뀌는 날: 앞으로 당기면 없는 시각(예: 02:30)은 지나간 것으로
 *     보아 시계가 넘어간 뒤 첫 확인에서 한 번 돈다. 뒤로 물리면 같은 시각이 두 번 오지만 한 번 돈 뒤 다음 시각은 다음 날이라 한 번만 돈다.
 *     간격 예약은 벽시계로 더하므로 당기는 날 한 번 일찍 돈다. 시계를 뒤로 돌린 때의 다음 시각은 {@link RunScheduler}가 다시 구한다.</li>
 *     <li>다음 실행 시각({@link #nextRun})은 지금 이후의 첫 시각이다. 꺼져 있던 동안 놓친 실행은 몰아서 하지 않는다.
 *     {@link #previousRun}은 그렇게 놓친 마지막 시각을 화면에 보이기 위한 것이다.</li>
 *     <li>저장 형식은 {@code every: 30m|2h}, {@code daily: hh:mm}, {@code weekdays: hh:mm}, {@code enabled: true|false} 키다
 *     (쿼리 파일의 {@code -- @schedule} 블록과 저장된 작업의 {@code schedule} 객체가 같은 키). 시는 한 자리도 읽는다.</li>
 *     <li>읽을 수 없는 값은 예외도 다른 일정도 되지 않고 그 일정의 문제({@link #getProblem})로 남는다. 문제가 있는 일정은 돌지 않고, 저장하면
 *     그 값이 그대로 다시 쓰인다({@link #getUnreadable}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-12 최초 작성: {@link QueryLibrarySchedule}의 시각 부분을 떼어 작업 예약과 함께 씀(앱 변경 #104,
 *   docs/chromite/task-scheduling.md "하나의 스케줄러")
 * - 2026-12-26 읽을 수 없는 값을 문제로 둠({@link #getProblem}): 너무 큰 간격 하나가 라이브러리 읽기 전체를 멈추고, {@code daily: 8:00}이 말없이
 *   매시간이 되었다. 한 자리 시를 읽음(결함 725, docs/chromite/task-scheduling.md "읽을 수 없는 일정")
 */
class ScheduleTiming {

    /**
     * When the run happens.
     */
    enum Kind {
        INTERVAL, DAILY, WEEKDAYS
    }

    static final String KEY_EVERY = "every"; //$NON-NLS-1$
    static final String KEY_DAILY = "daily"; //$NON-NLS-1$
    static final String KEY_WEEKDAYS = "weekdays"; //$NON-NLS-1$
    static final String KEY_ENABLED = "enabled"; //$NON-NLS-1$

    private static final Pattern INTERVAL_PATTERN = Pattern.compile("^(\\d+)\\s*([mh])$", Pattern.CASE_INSENSITIVE);
    // A time typed by hand in a query file often has a one-digit hour
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("H:mm[:ss]", Locale.ROOT); //$NON-NLS-1$

    private Kind kind = Kind.INTERVAL;
    // INTERVAL
    private int intervalMinutes = 60;
    // DAILY, WEEKDAYS
    private LocalTime time = LocalTime.of(8, 0);
    private boolean enabled = true;
    // False for a saved definition until a time in it was read
    private boolean timeKnown = true;
    // Saved values that can't be read, by key
    private final Map<String, String> unreadable = new LinkedHashMap<>();

    /**
     * Copies the timing into another schedule (a copy of a subclass keeps its own parts).
     */
    void copyTimingTo(@NotNull ScheduleTiming target) {
        target.kind = kind;
        target.intervalMinutes = intervalMinutes;
        target.time = time;
        target.enabled = enabled;
        target.timeKnown = timeKnown;
        target.unreadable.putAll(unreadable);
    }

    /**
     * Called before the keys of a saved definition are read: without a time in it the schedule has a problem, not the default.
     */
    void startReading() {
        timeKnown = false;
    }

    /**
     * Why the saved schedule can't be used (a value that can't be read, no time), or null. Such a schedule does not run.
     */
    @Nullable
    String getProblem() {
        if (!unreadable.isEmpty()) {
            return NLS.bind(ToolsMessages.schedule_unreadable, unreadable.entrySet().stream()
                .map(value -> value.getKey() + ": " + value.getValue()).collect(Collectors.joining(", "))); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return timeKnown ? null : ToolsMessages.schedule_no_time;
    }

    /**
     * The saved values that can't be read, by key: written back as they are when the definition is saved.
     */
    @NotNull
    Map<String, String> getUnreadable() {
        return unreadable;
    }

    /**
     * Whether it has a time to save, not only the default of a definition whose time could not be read.
     */
    boolean hasTime() {
        return timeKnown;
    }

    @NotNull
    Kind getKind() {
        return kind;
    }

    void setKind(@NotNull Kind kind) {
        this.kind = kind;
    }

    int getIntervalMinutes() {
        return intervalMinutes;
    }

    void setIntervalMinutes(int intervalMinutes) {
        this.intervalMinutes = Math.max(1, intervalMinutes);
    }

    @NotNull
    LocalTime getTime() {
        return time;
    }

    void setTime(@NotNull LocalTime time) {
        this.time = time.withSecond(0).withNano(0);
    }

    boolean isEnabled() {
        return enabled;
    }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Whether another schedule runs at the same times (the scheduler keeps the next run time of an entry whose times did not change).
     */
    boolean isSameTiming(@Nullable ScheduleTiming other) {
        return other != null && other.kind == kind && other.formatWhen().equals(formatWhen())
            && Objects.equals(other.getProblem(), getProblem());
    }

    /**
     * The first run time after {@code after}. Interval runs follow the last run ({@code lastRun + n * interval}) so
     * that a restart keeps the rhythm; without a last run the first run is one interval from now.
     */
    @NotNull
    LocalDateTime nextRun(@NotNull LocalDateTime after, @Nullable LocalDateTime lastRun) {
        switch (kind) {
            case INTERVAL -> {
                if (lastRun != null && !lastRun.isAfter(after)) {
                    long minutes = Duration.between(lastRun, after).toMinutes();
                    long steps = minutes / intervalMinutes + 1;
                    return lastRun.plusMinutes(steps * intervalMinutes);
                }
                return after.plusMinutes(intervalMinutes).withSecond(0).withNano(0);
            }
            case DAILY -> {
                LocalDateTime next = after.toLocalDate().atTime(time);
                return next.isAfter(after) ? next : next.plusDays(1);
            }
            default -> {
                LocalDateTime next = after.toLocalDate().atTime(time);
                if (!next.isAfter(after)) {
                    next = next.plusDays(1);
                }
                while (isWeekend(next)) {
                    next = next.plusDays(1);
                }
                return next;
            }
        }
    }

    /**
     * The last run time at or before {@code before} (the slot a closed Chromite missed), or null for an interval schedule
     * without a last run (its rhythm starts when it is turned on).
     */
    @Nullable
    LocalDateTime previousRun(@NotNull LocalDateTime before, @Nullable LocalDateTime lastRun) {
        switch (kind) {
            case INTERVAL -> {
                if (lastRun == null || lastRun.isAfter(before)) {
                    return null;
                }
                long steps = Duration.between(lastRun, before).toMinutes() / intervalMinutes;
                return lastRun.plusMinutes(steps * intervalMinutes);
            }
            case DAILY -> {
                LocalDateTime previous = before.toLocalDate().atTime(time);
                return previous.isAfter(before) ? previous.minusDays(1) : previous;
            }
            default -> {
                LocalDateTime previous = before.toLocalDate().atTime(time);
                if (previous.isAfter(before)) {
                    previous = previous.minusDays(1);
                }
                while (isWeekend(previous)) {
                    previous = previous.minusDays(1);
                }
                return previous;
            }
        }
    }

    private static boolean isWeekend(@NotNull LocalDateTime time) {
        return time.getDayOfWeek() == DayOfWeek.SATURDAY || time.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    /**
     * Text for people: "every 5 minutes", "daily at 08:30", "weekdays at 08:30", or the problem.
     */
    @NotNull
    String describe() {
        String problem = getProblem();
        if (problem != null) {
            return problem;
        }
        return switch (kind) {
            case INTERVAL -> intervalMinutes % 60 == 0
                ? (intervalMinutes == 60 ? ToolsMessages.schedule_every_hour : NLS.bind(ToolsMessages.schedule_every_hours, intervalMinutes / 60))
                : (intervalMinutes == 1 ? ToolsMessages.schedule_every_minute : NLS.bind(ToolsMessages.schedule_every_minutes, intervalMinutes));
            case DAILY -> NLS.bind(ToolsMessages.schedule_daily_at, time);
            case WEEKDAYS -> NLS.bind(ToolsMessages.schedule_weekdays_at, time);
        };
    }

    /**
     * The key of the time ({@code every}, {@code daily}, {@code weekdays}).
     */
    @NotNull
    String getWhenKey() {
        return switch (kind) {
            case INTERVAL -> KEY_EVERY;
            case DAILY -> KEY_DAILY;
            case WEEKDAYS -> KEY_WEEKDAYS;
        };
    }

    /**
     * Value of the {@code every:}/{@code daily:}/{@code weekdays:} key.
     */
    @NotNull
    String formatWhen() {
        return switch (kind) {
            case INTERVAL -> intervalMinutes % 60 == 0 ? intervalMinutes / 60 + "h" : intervalMinutes + "m"; //$NON-NLS-1$ //$NON-NLS-2$
            default -> time.toString();
        };
    }

    /**
     * Reads {@code hh:mm}, also with a one-digit hour.
     */
    @NotNull
    static LocalTime parseTime(@NotNull String text) throws DateTimeParseException {
        return LocalTime.parse(text.trim(), TIME_FORMAT);
    }

    /**
     * Minutes of {@code 30m} or {@code 2h}, or null when it is no interval or too long to count.
     */
    @Nullable
    private static Integer parseInterval(@NotNull String text) {
        Matcher matcher = INTERVAL_PATTERN.matcher(text.trim());
        if (!matcher.matches()) {
            return null;
        }
        try {
            int amount = Integer.parseInt(matcher.group(1));
            int minutes = matcher.group(2).equalsIgnoreCase("h") ? Math.multiplyExact(amount, 60) : amount; //$NON-NLS-1$
            return minutes < 1 ? null : minutes;
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    /**
     * Reads one {@code key: value} of the schedule: the time and whether it is on. A time that can't be read is kept as a
     * problem of the schedule ({@link #getProblem}).
     *
     * @return false for a key that is not about the timing
     */
    boolean readKey(@NotNull String key, @NotNull String value) {
        switch (key) {
            case KEY_EVERY -> {
                Integer minutes = parseInterval(value);
                if (minutes == null) {
                    unreadable.put(key, value);
                } else {
                    kind = Kind.INTERVAL;
                    setIntervalMinutes(minutes);
                    timeKnown = true;
                }
            }
            case KEY_DAILY, KEY_WEEKDAYS -> {
                try {
                    setTime(parseTime(value));
                    kind = key.equals(KEY_DAILY) ? Kind.DAILY : Kind.WEEKDAYS;
                    timeKnown = true;
                } catch (DateTimeParseException e) {
                    unreadable.put(key, value);
                }
            }
            case KEY_ENABLED -> enabled = CommonUtils.toBoolean(value);
            default -> {
                return false;
            }
        }
        return true;
    }
}
