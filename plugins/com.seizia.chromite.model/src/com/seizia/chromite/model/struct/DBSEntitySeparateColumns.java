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

package com.seizia.chromite.model.struct;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.List;

/**
 * A table whose {@code SELECT *} leaves out some of its columns, or gives them combined in one other column.
 *
 * 설계: SQL Server의 열 집합(COLUMN_SET)이 있는 테이블은 {@code SELECT *}에 희소 열 대신 XML 하나를 주고, MySQL, MariaDB, Oracle은
 * INVISIBLE 열을 {@code SELECT *}에 주지 않는다. 표와 파일은 서버가 준 대로
 * 보이면 되지만, 열끼리 이어서 다른 테이블로 옮기는 전송은 열마다 값이 있어야 한다. 전송만 이 목록으로 읽는다
 * ({@link DBSDataContainer#FLAG_SEPARATE_COLUMNS}).
 *
 * 변경 이력:
 * - 2026-12-29 만듦 (작업 1229, docs/chromite/swing-data-transfer.md "결과에 없는 원본 열")
 * - 2026-12-29 INVISIBLE 열이 있는 테이블도 알림 (작업 1246, 같은 문서 "INVISIBLE 열")
 */
public interface DBSEntitySeparateColumns {

    /**
     * The columns to read by name, in order. Null when {@code SELECT *} gives them, or when they can't be read by name.
     */
    @Nullable
    List<? extends DBSEntityAttribute> getSeparateColumns(@NotNull DBRProgressMonitor monitor) throws DBException;

}
