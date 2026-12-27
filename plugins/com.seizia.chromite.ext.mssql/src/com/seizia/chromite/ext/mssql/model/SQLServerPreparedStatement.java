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
package com.seizia.chromite.ext.mssql.model;

import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCObjectSupplier;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCPreparedStatementImpl;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * A prepared statement of the Microsoft driver that finds its own count and the generated key behind the answers of triggers.
 *
 * 설계: 서버는 트리거가 낸 행 수와 결과, 문장 자신의 행 수, 새 키의 차례로 답한다. 드라이버의 {@code getGeneratedKeys}는 바로 다음 결과를 키로 본다.
 * 그래서 트리거가 행을 고치면 키를 읽지 못하고, 트리거가 {@code SELECT}하면 그 결과를 키로 알려 다른 행의 키가 새 행에 들어갔다. 여기서는 드라이버가 키에
 * 붙이는 이름으로 키를 찾고, 지나온 행 수의 마지막 것을 문장의 행 수로 알린다. 답을 끝까지 넘기는 것은 이 드라이버만이다. 다른 드라이버에는 끝을 알리지 않고
 * 같은 답을 되풀이하는 것이 있고, 트리거의 행 수를 먼저 보내지도 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 930, docs/chromite/swing-grid-editing.md "행을 바꾸지 못한 저장")
 */
class SQLServerPreparedStatement extends JDBCPreparedStatementImpl<PreparedStatement> {

    private static final String KEYS_COLUMN = "GENERATED_KEYS"; //$NON-NLS-1$
    // Far above what triggers send; only so that the reading ends whatever the driver answers
    private static final int MAX_ANSWERS = 1_000_000;

    // Passed on the way to the keys: the last count (below zero when there was none) and the error that ended the way
    private long passedCount = -1;
    @Nullable
    private DBCException passedError;

    SQLServerPreparedStatement(
        @NotNull JDBCSession session,
        @NotNull JDBCObjectSupplier<PreparedStatement> original,
        @Nullable String query,
        boolean disableLogging
    ) throws SQLException {
        super(session, original, query, disableLogging);
    }

    @Nullable
    @Override
    public JDBCResultSet openGeneratedKeysResultSet() throws DBCException {
        passedCount = -1;
        passedError = null;
        for (int i = 0; i < MAX_ANSWERS; i++) {
            try {
                ResultSet result = getOriginal().getResultSet();
                if (result == null) {
                    long count = getUpdateRowCount();
                    if (count < 0) {
                        break;
                    }
                    passedCount = count;
                } else if (KEYS_COLUMN.equals(result.getMetaData().getColumnLabel(1))) {
                    return makeResultSet(result);
                }
            } catch (SQLException e) {
                throw new DBCException(e, getSession().getExecutionContext());
            }
            try {
                if (i > 0) {
                    checkCanceled();
                }
                nextResults();
            } catch (DBCException e) {
                // The statement's error, not one of reading its keys
                passedError = e;
                break;
            }
        }
        return null;
    }

    @Override
    public long readOwnUpdateCount(long firstCount) throws DBCException {
        long count = passedCount >= 0 ? passedCount : firstCount;
        DBCException error = passedError;
        passedCount = -1;
        passedError = null;
        if (error != null) {
            throw error;
        }
        for (int i = 0; i < MAX_ANSWERS; i++) {
            boolean resultSet = nextResults();
            long next = resultSet ? -1 : getUpdateRowCount();
            if (next >= 0) {
                count = next;
            } else if (!resultSet) {
                return count;
            }
            checkCanceled();
        }
        return -1;
    }

    private void checkCanceled() throws DBCException {
        if (getSession().getProgressMonitor().isCanceled()) {
            throw new DBCException("Canceled while the results of the statement's triggers were read");
        }
    }
}
