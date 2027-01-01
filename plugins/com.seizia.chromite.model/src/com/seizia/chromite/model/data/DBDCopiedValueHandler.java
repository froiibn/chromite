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

import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * A value handler whose columns store more of a copied value than the value itself tells.
 *
 * 설계: a Timestamp is the instant of a timestamptz or the wall time of a DATETIME, and a Byte is a bit or a number. Only the column that
 * it was read from tells which, and only the handler of the target knows whether its type keeps the difference. So the data transfer
 * asks the target with both, and knows the types of no server.
 *
 * 변경 이력:
 * - 2027-01-02 만듦. Oracle의 WITH LOCAL TIME ZONE에 넣는 1908년 전의 순간이 밀리고, sql_variant에 넣는 순간과 비트가 다른 형식이 되었다
 *   (작업 1356·1380, docs/chromite/swing-data-transfer.md "원본 열의 형식을 아는 값")
 */
public interface DBDCopiedValueHandler {

    /**
     * The value to store for one of another column.
     *
     * @param type       a column of this handler
     * @param sourceType the column that the value was read from
     * @param value      the value as this handler takes it from others
     * @return the value itself if the source column tells nothing more
     */
    @NotNull
    Object getCopiedValue(
        @NotNull DBSTypedObject type,
        @NotNull DBSTypedObject sourceType,
        @Nullable DBDValueHandler sourceHandler,
        @NotNull Object value
    );
}
