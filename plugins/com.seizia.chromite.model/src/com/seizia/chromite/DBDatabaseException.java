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

package com.seizia.chromite;

import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.sql.SQLState;
import com.seizia.chromite.model.sql.SQLUtils;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * DBDatabaseException
 *
 * 설계: a wrapped {@code SQLException} puts its vendor code and SQLSTATE into the message ({@code SQL Error [code] [state]: text}),
 * so that a text made from the message alone (status lines, logs, the error dialog's first line) still names the server's error.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: negative vendor codes (CUBRID, Db2 SQLCODE, Informix) are in the message too; only 0 and -1 mean
 *   "no code" (defect 687, docs/chromite/model-fixes.md "오류 메시지의 음수 오류 코드")
 */
public class DBDatabaseException extends DBException {

    private final DBPDataSource dataSource;
    private final boolean hasMessage;

    public DBDatabaseException(String message) {
        super(message);
        this.dataSource = null;
        this.hasMessage = true;
    }

    public DBDatabaseException(String message, Throwable cause) {
        super(message, cause);
        this.dataSource = null;
        this.hasMessage = message != null;
    }

    public DBDatabaseException(Throwable cause, DBPDataSource dataSource) {
        super(cause instanceof SQLException ? makeMessage((SQLException) cause) : cause.getMessage(), cause);
        this.dataSource = dataSource;
        this.hasMessage = false;
    }


    public DBDatabaseException(String message, Throwable cause, DBPDataSource dataSource) {
        super(message, cause);
        this.dataSource = dataSource;
        this.hasMessage = message != null;
    }

    @Nullable
    public DBPDataSource getDataSource() {
        if (dataSource != null) {
            return dataSource;
        }
        Throwable cause = getCause();
        if (cause instanceof DBDatabaseException dbe) {
            return dbe.getDataSource();
        }
        return null;
    }

    public boolean hasMessage() {
        return hasMessage;
    }

    private static String makeMessage(SQLException ex) {
        StringBuilder msg = new StringBuilder(ModelMessages.common_error_sql);
        int errorCode = ex.getErrorCode();
        boolean hasErrorCode = isVendorCode(errorCode);
        if (hasErrorCode) {
            msg.append(" [").append(errorCode).append("]"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (!CommonUtils.isEmpty(ex.getSQLState())) {
            msg.append(" [").append(ex.getSQLState()).append("]"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        String sqlMessage = ex.getMessage();
        if (!CommonUtils.isEmpty(sqlMessage)) {
            msg.append(": ").append(SQLUtils.stripTransformations(sqlMessage)); //$NON-NLS-1$
        } else if (hasErrorCode) {
            msg.append(": Error ").append(errorCode); //$NON-NLS-1$
        }
        return msg.toString();
    }

    /**
     * 0 is the JDBC default of an exception made without a vendor code (PostgreSQL, most client-side errors), and
     * {@link SQLState#ERROR_CODE_NONE} (-1) is what MariaDB Connector/J gives its client-side errors. Any other value is the
     * server's code, negative ones included (CUBRID, Db2 SQLCODE, Informix).
     */
    private static boolean isVendorCode(int errorCode) {
        return errorCode != 0 && errorCode != SQLState.ERROR_CODE_NONE;
    }

}