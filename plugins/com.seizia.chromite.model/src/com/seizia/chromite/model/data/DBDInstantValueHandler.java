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
 */
public interface DBDInstantValueHandler {

    /**
     * The time zone of a text without an offset in a file or a text column: the one of the file, else the one that the options show
     * timestamps in, as an exported text has it, else the app's.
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
     * Whether the values of a column are shown in the default pattern, not in one that the user has set in the options or for an export.
     */
    boolean isDefaultFormat(@NotNull DBSTypedObject type);
}
