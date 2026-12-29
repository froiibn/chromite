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

import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.List;

/**
 * An object, usually a database, whose settings say which column names are one name.
 * <p>
 * 설계: 대부분의 서버는 규칙이 하나라 방언이 답한다({@link com.seizia.chromite.model.sql.SQLDialect#isSameColumnName}). SQL Server는 데이터베이스의
 * collation으로 비교하므로(ß와 ss, 전각과 반각도 같을 수 있다) 데이터베이스가 서버에 물어 답한다. 서버에 한 번만 묻도록 이름을 모두 받는다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 처음 만듦 (작업 1282, docs/chromite/swing-data-transfer.md "대상이 같은 이름으로 보는 두 열")
 */
public interface DBSColumnNameComparator {

    /**
     * @return the positions of two names that one table can't have both, or null when it can have them all
     */
    @Nullable
    int[] findSameColumnNames(@NotNull DBRProgressMonitor monitor, @NotNull List<String> names) throws DBException;
}
