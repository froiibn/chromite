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
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * A value handler whose columns may hold instants.
 *
 * 설계: only the value handler knows which columns do: the PostgreSQL driver calls a timestamptz a TIMESTAMP, and a domain has a name
 * of its own. The handler reads typed texts itself, the data transfer asks here for the zone of those in files and text columns.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 만듦. 파일과 글 열의 시간대 없는 글을 서버마다 다른 순간으로 읽었다 (작업 977, docs/chromite/date-input.md
 *   "순간을 담는 열")
 * - 2026-12-29 Chromite: 화면 형식이 기본인지 답함({@link #isDefaultFormat}). 내보내기가 사용자가 정한 자리를 바꾸지 않는다 (작업 1184,
 *   docs/chromite/exact-times.md "CSV와 XML")
 * - 2026-12-30 Chromite: 글자 열에 넣을 순간의 글({@link #getInstantText}). 시간대 없이 이 PC의 시각만 저장되었다 (작업 1327,
 *   docs/chromite/exact-times.md "글자 열로 복사하는 순간")
 * - 2026-12-30 Chromite: 파일에 쓸 순간({@link #getInstant}). Oracle의 WITH LOCAL TIME ZONE과 DbUnit의 timestamptz에 오프셋이 없었다
 *   (작업 1362, docs/chromite/exact-times.md "파일로 내보내는 순간")
 * - 2027-01-02 Chromite: 파일의 글의 시간대는 그 열이 보이는 시간대({@link #getTextZone}) (작업 1373, docs/chromite/date-input.md
 *   "파일과 글 열의 글")
 * - 2027-01-02 Chromite: 표의 글을 파일에 쓸 때 시간대 없는 시각의 글({@link #getWallTimeText}) (작업 1373, docs/chromite/exact-times.md
 *   "표 메뉴의 파일")
 */
public interface DBDInstantValueHandler {

    /**
     * The time zone of a text without an offset in a file or a text column: the one of the file, else the one that the column is
     * shown in, as an exported text has it.
     *
     * @param fileZone the zone that the settings of the import name, null if they name none
     * @return null if the text goes into the column as it is: the column holds no instants, or the server tells the zone
     */
    @Nullable
    ZoneId getTextZone(@NotNull DBSTypedObject type, @Nullable ZoneId fileZone);

    /**
     * The instant that a column of this handler shows as a wall time in a zone, null if the zone skips it.
     */
    @Nullable
    OffsetDateTime toInstant(@NotNull LocalDateTime wallTime, @NotNull ZoneId zone);

    /**
     * The text of a value for a file if the options show its column in another zone and the column has none: with the pattern of the
     * options and the time as it is in the column.
     *
     * @return null if the shown text has the time of the column or tells its zone
     */
    @Nullable
    default String getWallTimeText(@NotNull DBSTypedObject type, @NotNull Object value) {
        return null;
    }

    /**
     * Whether the values of a column are shown in the default pattern, not in one that the user has set in the options or for an export.
     */
    boolean isDefaultFormat(@NotNull DBSTypedObject type);

    /**
     * The text of an instant for a column of texts: the time of the app's zone and its offset. The text of the value itself tells
     * only a wall time.
     *
     * @param value a value of a column of this handler
     * @return null if the column holds no instants or the text of the value has its offset
     */
    @Nullable
    default String getInstantText(@NotNull DBSTypedObject type, @NotNull Object value) {
        return null;
    }

    /**
     * The instant of a value whose own class or text tells only a wall time, with the offset of the zone that the value is shown in.
     *
     * @param value a value of a column of this handler
     * @return null if the column holds no instants or its values have their offsets
     */
    @Nullable
    default OffsetDateTime getInstant(@NotNull DBSTypedObject type, @NotNull Object value) {
        return null;
    }
}
