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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDCursor;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;

import java.sql.SQLException;

/**
 * Cursor references (named)
 *
 * 변경 이력:
 * - 2026-12-16 {@link #openResultSet(DBCSession, long)}: 처음 몇 행만 여는 길({@code FETCH FORWARD n}). {@code FETCH ALL}은 유틸리티 문장이라
 *   서버가 커서를 끝까지 실행해 모은 뒤 첫 행을 돌려준다. 처음 행만 쓰는 쪽(결과 표의 커서 칸, 앱 변경 414)이 쓰지 않을 행까지 서버에서 실행시키지 않게.
 *   {@link #openResultSet(DBCSession)}는 그대로 모든 행이다 (docs/chromite/swing-value-editors.md "커서 보기")
 * - 2026-12-26 {@link #release}가 이 클래스로 읽은 커서만 닫음. 없는 커서의 이름(테이블에 저장한 값)이면 실패한 {@code CLOSE}가 사용자의 트랜잭션을
 *   중단시켰고, 자동 커밋에서는 읽지도 않은 사용자의 커서를 닫아 이어지는 {@code FETCH}가 실패했다
 *   (작업 759, docs/chromite/transactions.md "앱이 보낸 문장의 실패")
 */
public class PostgreRefCursor implements DBDCursor {

    private static final Log log = Log.getLog(PostgreRefCursor.class);

    private final JDBCSession session;
    private String cursorName;
    // Its rows were read here: the cursor exists
    private boolean isOpen;
    private JDBCStatement cursorStatement;

    public PostgreRefCursor(JDBCSession session, @NotNull String cursorName) throws SQLException {
        this.session = session;
        this.cursorName = cursorName;
    }

    @Nullable
    @Override
    public Object getRawValue() {
        return cursorName;
    }

    @Override
    public boolean isNull() {
        return false;
    }

    @Override
    public boolean isModified() {
        return false;
    }

    @Override
    public void release() {
        if (this.isOpen) {
            try {
                JDBCUtils.executeStatement(session, "CLOSE \"" + cursorName + "\"");
            } catch (Exception e) {
                log.error(e);
            }
        }
        if (cursorStatement != null) {
            cursorStatement.close();
            cursorStatement = null;
        }
    }

    @NotNull
    @Override
    public DBCResultSet openResultSet(@NotNull DBCSession session) throws DBCException {
        try {
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
            if (txnManager != null && txnManager.isAutoCommit()) {
                throw new DBCException("Ref cursors are not available in auto-commit mode");
            }
            if (cursorStatement != null) {
                cursorStatement.close();
            }
            JDBCUtils.executeStatement(this.session, "MOVE ABSOLUTE 0 IN \"" + cursorName + "\"");
            isOpen = true;
            cursorStatement = this.session.createStatement();
            return cursorStatement.executeQuery("FETCH ALL IN \"" + cursorName + "\"");
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    /**
     * The first rows of the cursor, at most {@code maxRows}: the server runs the cursor's query only as far as those rows
     * ({@code FETCH ALL} runs it to the end before the first row comes back).
     */
    @NotNull
    public DBCResultSet openResultSet(@NotNull DBCSession session, long maxRows) throws DBCException {
        try {
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
            if (txnManager != null && txnManager.isAutoCommit()) {
                throw new DBCException("Ref cursors are not available in auto-commit mode");
            }
            if (cursorStatement != null) {
                cursorStatement.close();
            }
            JDBCUtils.executeStatement(this.session, "MOVE ABSOLUTE 0 IN \"" + cursorName + "\"");
            isOpen = true;
            cursorStatement = this.session.createStatement();
            return cursorStatement.executeQuery("FETCH FORWARD " + Math.max(maxRows, 1) + " IN \"" + cursorName + "\"");
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    @NotNull
    @Override
    public String getCursorName() {
        return cursorName;
    }

    @Override
    public String toString() {
        return cursorName;
    }

}
