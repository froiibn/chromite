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
package com.seizia.chromite.model.impl.jdbc.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Simple transaction wrapper
 *
 * 변경 이력:
 * - 2026-12-27 롤백이 실패하면 {@link #close}가 자동 커밋으로 바꾸지 않음. 바꾸면 롤백하지 못한 문장이 커밋된다 (작업 803,
 *   docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 */
public class JDBCTransaction implements AutoCloseable {

    private static final Log log = Log.getLog(JDBCTransaction.class);

    private final Connection dbCon;
    private final boolean oldAutoCommit;
    private boolean rollbackFailed;

    public JDBCTransaction(Connection dbCon) throws SQLException {
        this.dbCon = dbCon;
        this.oldAutoCommit = dbCon.getAutoCommit();
        if (oldAutoCommit) {
            dbCon.setAutoCommit(false);
        }
    }

    public void commit() throws SQLException {
        dbCon.commit();
    }

    public void rollback() throws SQLException {
        try {
            dbCon.rollback();
        } catch (SQLException e) {
            if (JDBCUtils.isRollbackWarning(e)) {
                log.debug("Rollback warning: " + e.getMessage());
            } else {
                rollbackFailed = true;
                throw e;
            }
        }
    }

    @Override
    public void close() {
        // Switching to auto-commit would commit what could not be rolled back
        if (oldAutoCommit && !rollbackFailed) {
            try {
                this.dbCon.setAutoCommit(true);
            } catch (SQLException e) {
                log.error("Error recovering auto-commit mode after transaction end", e);
            }
        }
    }
}
