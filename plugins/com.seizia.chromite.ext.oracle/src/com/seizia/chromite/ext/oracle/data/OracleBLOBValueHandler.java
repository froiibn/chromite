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
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.registry.driver.DriverUtils;
import org.jkiss.utils.BeanUtils;

import java.io.IOException;
import java.io.Writer;
import java.sql.Blob;
import java.sql.SQLException;

/**
 * BLOB handler
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: SQL 내보내기가 {@code HEXTORAW(''0A0B'')}로 따옴표를 두 겹 쓰지 않음(ORA-00907). 빈 값은 {@code EMPTY_BLOB()}
 *   (작업 1181, docs/chromite/swing-data-transfer.md "Oracle SQL 내보내기의 BLOB과 INTERVAL")
 * - 2026-12-29 Chromite: 길이가 0인 값을 NULL이 아니라 빈 BLOB으로 저장함 (작업 909, docs/chromite/swing-data-transfer.md "Oracle의 빈 BLOB")
 */
public class OracleBLOBValueHandler extends JDBCContentValueHandler {

    private static final Log log = Log.getLog(OracleBLOBValueHandler.class);

    public static final OracleBLOBValueHandler INSTANCE = new OracleBLOBValueHandler();

    private static final String BLOB_CLASS_NAME = "oracle.sql.BLOB"; //$NON-NLS-1$
    // Oracle reads '' as NULL
    private static final String EMPTY_BLOB = "EMPTY_BLOB()"; //$NON-NLS-1$

    /**
     * No bytes, however they are bound, are a NULL to the server. A BLOB column can hold them: as an empty LOB.
     */
    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        if (!isEmptyContent(value)) {
            super.bindParameter(session, statement, paramType, paramIndex, value);
            return;
        }
        Blob emptyBlob;
        try {
            emptyBlob = (Blob) BeanUtils.invokeStaticMethod(
                DriverUtils.getDriverClass(session.getDataSource(), BLOB_CLASS_NAME),
                "getEmptyBLOB", //$NON-NLS-1$
                null,
                null);
        } catch (Throwable e) {
            throw new DBCException("Can't make an empty BLOB", e, session.getExecutionContext());
        }
        statement.setBlob(paramIndex, emptyBlob);
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        try {
            return isEmptyContent(value) ? EMPTY_BLOB : null;
        } catch (DBCException e) {
            log.debug("Can't read the length of a BLOB", e); //$NON-NLS-1$
            return null;
        }
    }

    private static boolean isEmptyContent(@Nullable Object value) throws DBCException {
        return value instanceof DBDContent content && !content.isNull() && content.getContentLength() == 0;
    }

    @Override
    public void writeStreamValue(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull DBDContent object, @NotNull Writer writer) throws DBCException, IOException {
        DBDContentStorage contents = object.getContents(monitor);
        if (DBUtils.isNullValue(contents)) {
            writer.write("NULL");
            return;
        }
        if (contents.getContentLength() == 0) {
            writer.write(EMPTY_BLOB);
            return;
        }
        // The native binary formatter of Oracle writes the quotes
        writer.write("HEXTORAW(");
        super.writeStreamValue(monitor, dataSource, type, object, writer);
        writer.write(")");
    }
}
