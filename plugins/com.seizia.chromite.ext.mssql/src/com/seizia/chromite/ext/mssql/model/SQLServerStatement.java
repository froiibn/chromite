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
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCStatementImpl;
import org.jkiss.code.NotNull;

import java.sql.SQLException;
import java.sql.Statement;

/**
 * A statement of the Microsoft driver that finds its own count behind the answers of triggers.
 *
 * 설계: 값을 글자로 쓰는 INSERT는 매개 변수가 없어 이 문장으로 실행한다. 답의 차례와 읽는 방법은 {@link SQLServerPreparedStatement}와 같아서 읽는 부분
 * ({@link #readAnswers})을 함께 쓴다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성: 트리거의 첫 행 수 뒤에 온 오류를 아무도 읽지 않아, 서버가 롤백한 행을 넣은 것으로 알렸다 (작업 959,
 *   docs/chromite/swing-data-transfer.md "트리거가 결과를 내는 테이블")
 */
class SQLServerStatement extends JDBCStatementImpl<Statement> {

    // Far above what triggers send; only so that the reading ends whatever the driver answers
    static final int MAX_ANSWERS = 1_000_000;

    SQLServerStatement(
        @NotNull JDBCSession session,
        @NotNull JDBCObjectSupplier<Statement> original,
        boolean disableLogging
    ) throws SQLException {
        super(session, original, null, disableLogging);
    }

    @Override
    public long readOwnUpdateCount(long firstCount) throws DBCException {
        return readAnswers(this, firstCount);
    }

    @Override
    public boolean isEveryAnswerRead() {
        return true;
    }

    /**
     * Reads the answers behind the current one to the end.
     *
     * @param count the last count read so far
     * @return the last count, below zero when there are more answers than are read
     * @throws DBCException an error among the answers
     */
    static long readAnswers(@NotNull JDBCStatement statement, long count) throws DBCException {
        for (int i = 0; i < MAX_ANSWERS; i++) {
            boolean resultSet = statement.nextResults();
            long next = resultSet ? -1 : statement.getUpdateRowCount();
            if (next >= 0) {
                count = next;
            } else if (!resultSet) {
                return count;
            }
            checkCanceled(statement);
        }
        return -1;
    }

    static void checkCanceled(@NotNull JDBCStatement statement) throws DBCException {
        if (statement.getSession().getProgressMonitor().isCanceled()) {
            throw new DBCException("Canceled while the results of the statement's triggers were read");
        }
    }
}
