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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.io.IOException;
import java.io.Writer;

/**
 * BLOB handler
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: SQL 내보내기가 {@code HEXTORAW(''0A0B'')}로 따옴표를 두 겹 쓰지 않음(ORA-00907). 빈 값은 {@code EMPTY_BLOB()}
 *   (작업 1181, docs/chromite/swing-data-transfer.md "Oracle SQL 내보내기의 BLOB과 INTERVAL")
 */
public class OracleBLOBValueHandler extends JDBCContentValueHandler {

    public static final OracleBLOBValueHandler INSTANCE = new OracleBLOBValueHandler();

    @Override
    public void writeStreamValue(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull DBDContent object, @NotNull Writer writer) throws DBCException, IOException {
        DBDContentStorage contents = object.getContents(monitor);
        if (DBUtils.isNullValue(contents)) {
            writer.write("NULL");
            return;
        }
        if (contents.getContentLength() == 0) {
            // Oracle reads '' as NULL
            writer.write("EMPTY_BLOB()");
            return;
        }
        // The native binary formatter of Oracle writes the quotes
        writer.write("HEXTORAW(");
        super.writeStreamValue(monitor, dataSource, type, object, writer);
        writer.write(")");
    }
}
