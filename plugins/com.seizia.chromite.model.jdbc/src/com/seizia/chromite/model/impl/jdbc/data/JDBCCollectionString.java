/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.model.impl.jdbc.data;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;

/**
 * Collection made from string.
 * Original string representation provided by driver.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: overrides the text in a display format ({@link JDBCCollection#makeArrayString}), which now
 *   takes one (defect 457, docs/chromite/swing-value-editors.md).
 */
public class JDBCCollectionString extends JDBCCollection {

    private String value;

    JDBCCollectionString(@NotNull DBRProgressMonitor monitor, DBSDataType type, DBDValueHandler valueHandler, String value) {
        super(monitor, type, valueHandler, value == null ? null : new Object[] { value });
        this.value = value;
    }

    JDBCCollectionString(@NotNull DBRProgressMonitor monitor, DBSDataType type, DBDValueHandler valueHandler, String value, Object[] contents) {
        super(monitor, type, valueHandler, contents);
        this.value = value;
    }

    @NotNull
    public String makeArrayString(@NotNull DBDDisplayFormat format, char ... brackets) {
        if (isModified()) {
            return super.makeArrayString(format, brackets);
        }
        return value;
    }

}
