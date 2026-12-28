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

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;

/**
 * A date or time as the driver gave it, of which nobody can tell whether the row has it. The driver makes the same value of a
 * time that java.util.Date does not have (02:30 in the hour that daylight saving time skips) and of the real one an hour
 * later, and it gives neither a LocalDateTime nor a text of its own.
 *
 * 설계: 값은 드라이버가 준 그대로라 보이고 복사하고 내보내는 데는 아무 차이가 없다: 대부분 진짜 03:30이고, 예약한 내보내기가 이것 때문에 실패하면
 * 안 된다. 그러나 이 값으로 행을 찾으면 다른 행을 고치거나 지울 수 있으므로 행을 찾는 곳은 {@link #checkKeyValue}로 거절한다. java.sql의 형식을
 * 상속하는 까닭은 값을 다루는 다른 코드가 이것을 몰라도 되게 하기 위해서다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 SQL Server {@code datetimeoffset}의 1582년 10월도 키로 받지 않음({@link #isUncertain}): {@link OffsetDateTime}은 상속할 수 없어 값과
 *   열의 형식으로 앎 (작업 1028, docs/chromite/offset-seconds.md)
 */
public interface DBDUncertainTime {

    /** The only type whose driver gives a date of 5 to 14 October 1582 in UTC as the one ten days later, with an offset */
    String DATETIMEOFFSET = "datetimeoffset";
    Instant MOVED_DAYS_START = Instant.parse("1582-10-15T00:00:00Z");
    Instant MOVED_DAYS_END = Instant.parse("1582-10-25T00:00:00Z");

    /**
     * A value of a column with a time.
     */
    final class UncertainTimestamp extends Timestamp implements DBDUncertainTime {
        public UncertainTimestamp(@NotNull Timestamp value) {
            super(value.getTime());
            setNanos(value.getNanos());
        }
    }

    /**
     * A value of a column with dates only.
     */
    final class UncertainDate extends Date implements DBDUncertainTime {
        public UncertainDate(@NotNull Date value) {
            super(value.getTime());
        }
    }

    /**
     * Whether nobody can tell if the row has this value of a datetimeoffset.
     */
    static boolean isUncertain(@Nullable String typeName, @NotNull OffsetDateTime value) {
        Instant instant = value.toInstant();
        return DATETIMEOFFSET.equalsIgnoreCase(typeName) && !instant.isBefore(MOVED_DAYS_START) && instant.isBefore(MOVED_DAYS_END);
    }

    /**
     * @throws DBCException the value may be the one of another row
     */
    static void checkKeyValue(@NotNull DBSAttributeBase column, @Nullable Object value) throws DBCException {
        if (value instanceof DBDUncertainTime) {
            throw new DBCException("The row can't be found by column '" + column.getName() + "': the driver gives " + value +
                " also for a time that the time zone of this computer skips, so it may be another row");
        }
        if (value instanceof OffsetDateTime dateTime && isUncertain(column.getTypeName(), dateTime)) {
            throw new DBCException("The row can't be found by column '" + column.getName() + "': the driver gives " + value +
                " also for the date ten days earlier, so it may be another row");
        }
    }
}
