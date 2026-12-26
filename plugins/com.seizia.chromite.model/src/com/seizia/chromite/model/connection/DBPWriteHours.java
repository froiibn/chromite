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
package com.seizia.chromite.model.connection;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.messages.ModelMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * The hours of a day in which connections of a connection type may write ({@link DBPConnectionType#getWriteHours()}), in the
 * local time of this computer.
 *
 * 설계: 시간은 쓰기를 보내는 순간에만 본다. 연결의 읽기 전용이나 편집 권한에 넣으면 연결할 때 드라이버에 걸린 상태와 열린 창이 시간이 바뀐 뒤에도
 * 앞의 상태로 남는다. 그래서 상태를 두지 않고, 보내는 곳마다 {@link #getRefusal(DBPDataSourceContainer)}을 부른다. 시작한 일을 도중에 자르지
 * 않는 작업은 시작할 때 한 번만 부른다. 분 단위인 것은 화면이 분까지만 받기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 722, docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 회사 정책의 시간과 유형의 시간을 함께 봄 (작업 738, docs/chromite/company-policy.md)
 *
 * @param start the first minute that allows writes
 * @param end   the first minute that does not, before {@code start} for hours that cross midnight; never equal to it
 */
public record DBPWriteHours(@NotNull LocalTime start, @NotNull LocalTime end) {

    private static final Log log = Log.getLog(DBPWriteHours.class);

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm"); //$NON-NLS-1$
    private static final String SEPARATOR = "-"; //$NON-NLS-1$

    public DBPWriteHours {
        if (start.equals(end)) {
            throw new IllegalArgumentException("Write hours must start and end at different times");
        }
    }

    /**
     * Reads the stored form ({@link #toString()}).
     *
     * @return null when there is none or it can't be read
     */
    @Nullable
    public static DBPWriteHours parse(@Nullable String text) {
        if (CommonUtils.isEmptyTrimmed(text)) {
            return null;
        }
        try {
            String[] times = text.trim().split(SEPARATOR, 2);
            if (times.length == 2) {
                return new DBPWriteHours(LocalTime.parse(times[0], TIME_FORMAT), LocalTime.parse(times[1], TIME_FORMAT));
            }
        } catch (DateTimeException | IllegalArgumentException e) {
            log.debug("Can't read write hours", e);
        }
        log.warn("Write hours ignored: '" + text + "'");
        return null;
    }

    /**
     * Whether writes are allowed at the time.
     */
    public boolean contains(@NotNull LocalTime time) {
        boolean afterStart = !time.isBefore(start);
        boolean beforeEnd = time.isBefore(end);
        return start.isBefore(end) ? afterStart && beforeEnd : afterStart || beforeEnd;
    }

    /**
     * Whether every minute of these hours is also one of the other.
     */
    boolean isInside(@NotNull DBPWriteHours other) {
        int day = 24 * 60;
        int fromOtherStart = Math.floorMod((int) ChronoUnit.MINUTES.between(other.start, start), day);
        int length = Math.floorMod((int) ChronoUnit.MINUTES.between(start, end), day);
        return fromOtherStart + length <= Math.floorMod((int) ChronoUnit.MINUTES.between(other.start, other.end), day);
    }

    /**
     * What tells the user that the connection does not take a write now, or null when it does: its type has no write hours
     * or they are now. Asked right before the write is sent.
     */
    @Nullable
    public static String getRefusal(@NotNull DBPDataSourceContainer connection) {
        DBPWriteHours hours = getClosed(connection);
        return hours == null ? null : NLS.bind(ModelMessages.model_connection_write_hours_refused,
            new Object[]{connection.getName(), TIME_FORMAT.format(hours.start), TIME_FORMAT.format(hours.end)});
    }

    /**
     * The write hours of the connection's type when they are not now, otherwise null.
     */
    @Nullable
    public static DBPWriteHours getClosed(@NotNull DBPDataSourceContainer connection) {
        return connection.getConnectionConfiguration().getConnectionType().getClosedWriteHours(LocalTime.now());
    }

    /**
     * The stored form: {@code 22:00-06:00}.
     */
    @NotNull
    @Override
    public String toString() {
        return TIME_FORMAT.format(start) + SEPARATOR + TIME_FORMAT.format(end);
    }
}
