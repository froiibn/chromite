/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.rdb.DBSTable;

/**
 * How an INSERT treats a row whose key exists: the words before the table and after the values.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: {@link #isLeavingRowsOut} (작업 919, docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 */
public interface DBDInsertReplaceMethod {

    @Nullable
    String getOpeningClause(@NotNull DBRProgressMonitor monitor, @NotNull DBSTable table);

    @Nullable
    String getTrailingClause(@NotNull DBRProgressMonitor monitor, @NotNull DBSTable table, @NotNull DBSAttributeBase[] attributes);

    /**
     * Whether the statement leaves rows out without an error (INSERT IGNORE, ON CONFLICT DO NOTHING). The affected rows of such a
     * statement are the inserted ones; a method that updates or replaces rows counts them in ways of its own.
     */
    default boolean isLeavingRowsOut() {
        return false;
    }

}
