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
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/**
 * The time zone of a session, for columns that hold instants while the server and its driver exchange them as wall times of that zone.
 *
 * 설계: a value of such a column doesn't tell its instant, and the grid shows it as it is. Only a copy to or from other instants has to
 * know the zone. The value handler can't ask for it: a driver that is sending the rows of a result takes no other statement, so the
 * reader of the rows asks before.
 *
 * 변경 이력:
 * - 2026-12-30 만듦. 데이터 전송이 MySQL·MariaDB TIMESTAMP에 앱의 시간대의 시각을 넣어 다른 순간이 되었다 (작업 1359,
 *   docs/chromite/swing-data-transfer.md "MySQL과 MariaDB의 TIMESTAMP")
 */
public interface DBDSessionZone {

    /**
     * The wall time of the session that a cell holds. The value itself may be another time: some drivers convert it if the
     * properties of the connection say so, and not always from the zone of the session.
     *
     * @param value the value that was read from the cell
     * @return null if the cell holds no time, such as a zero date
     */
    @Nullable
    LocalDateTime readTime(@NotNull DBCResultSet resultSet, int index, @NotNull Object value);

    /**
     * The instant of a wall time. If the zone has it twice, the first one, as the server reads such a time.
     */
    @NotNull
    OffsetDateTime toInstant(@NotNull LocalDateTime sessionTime);

    /**
     * The wall time of an instant.
     */
    @NotNull
    LocalDateTime toSessionTime(@NotNull Instant instant);

    /**
     * What the session takes for an instant, to be bound as it is.
     *
     * @return null if no value makes the server store this instant: the zone has its wall time twice
     */
    @Nullable
    String toServerText(@NotNull OffsetDateTime instant);

    /**
     * An adapter of the data sources that have such columns.
     */
    interface Reader {

        /**
         * Whether a column holds instants that are exchanged as wall times of the session.
         */
        boolean isSessionTime(@NotNull DBSTypedObject type);

        /**
         * Asks the server for the present zone of a session.
         */
        @NotNull
        DBDSessionZone readZone(@NotNull DBCSession session) throws DBCException;
    }
}
