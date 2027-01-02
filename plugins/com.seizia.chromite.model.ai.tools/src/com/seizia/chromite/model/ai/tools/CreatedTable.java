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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonObject;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The table that a failed {@code copyTable} created, and what the answer says of it.
 * <p>
 * 설계: {@code CREATE TABLE} 뒤에 실패하면 테이블이 어떻게 되는지는 서버와 트랜잭션에 달려 있다. DDL을 바로 커밋하는 서버에서는 늘 남는다. 다른 서버에서는 도구가
 * 스스로 연 트랜잭션이면 도구가 되돌려 남지 않고, 에이전트의 열린 트랜잭션이면 그 안에 남아 나중의 커밋이 확정한다. 모델이 그것을 모르고 커밋하면 사용자가 원하지 않은
 * 테이블이 남는다. 그래서 오류 직후 같은 세션에서 테이블을 읽는다({@link #readState}): 테이블이 아직 있는지와 행 수를 추측하지 않고 답한다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 {@link TransferTools}에서 나눔. 열린 트랜잭션에 남은 테이블과 행 수도 말함 (작업 1438, docs/chromite/ai-agent.md "배치의 부분 실패")
 */
final class CreatedTable {

    private static final Log log = Log.getLog(CreatedTable.class);

    private static final int READ_TIMEOUT_SECONDS = 10;

    private static final String ADVICE = " Check it before copying again, and ask the user before dropping it.";

    private final String name;
    private final boolean committedAtOnce;
    private final boolean undoneByError;
    private final boolean unanswered;
    // PostgreSQL: only a rollback ends the transaction any more
    private boolean aborted;
    // Null if the table could not be read after the error
    @Nullable
    private Long rows;

    /**
     * @param committedAtOnce the server commits a CREATE TABLE at once
     * @param undoneByError   the application undoes the whole call at an error
     * @param unanswered      the server did not answer the CREATE TABLE
     */
    CreatedTable(@NotNull String name, boolean committedAtOnce, boolean undoneByError, boolean unanswered) {
        this.name = name;
        this.committedAtOnce = committedAtOnce;
        this.undoneByError = undoneByError;
        this.unanswered = unanswered;
    }

    /**
     * Reads after the call's error, in the same session, whether the table is there and how many rows it holds.
     */
    void readState(@NotNull DBPDataSource dataSource, @NotNull Connection connection, @NotNull Exception error) {
        aborted = JDBCTransactionProbe.isAborted(dataSource, connection);
        if (aborted || undoneByError || DBExecUtils.isConnectionLost(dataSource, error)) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(READ_TIMEOUT_SECONDS);
            try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + name)) { //$NON-NLS-1$
                if (rs.next()) {
                    rows = rs.getLong(1);
                }
            }
        } catch (SQLException e) {
            // SQL Server with XACT_ABORT, for one: the error rolled the CREATE TABLE back too
            log.debug("Can't read the table of a failed copy", e);
        }
    }

    /**
     * Adds to the result of the failed call what became of the table. Says nothing when the rollback of the call took it back.
     *
     * @param result           with the state of the transaction if the call had none of its own
     * @param noOwnTransaction the call ran in an open transaction, or in the shared session
     * @param commitUnanswered the server did not answer the call's own commit
     * @return false if there is nothing to say
     */
    boolean describe(@NotNull JsonObject result, boolean noOwnTransaction, boolean commitUnanswered, @NotNull DbFamily family) {
        String note;
        if (!committedAtOnce && (!noOwnTransaction || undoneByError)) {
            return false;
        }
        if (unanswered) {
            note = "The server did not answer the CREATE TABLE of " + name + ": it is not known whether the table exists. No rows were sent." + ADVICE;
        } else if (committedAtOnce) {
            result.addProperty("createdTable", name);
            note = "Table " + name + " was created and stays: this database commits a CREATE TABLE at once, and no rollback removes it. ";
            if (noOwnTransaction) {
                note += "transactionNote is about the rows, not about the table." + (rows == null ? "" : " It holds " + describeRows(rows) + " now.");
            } else if (commitUnanswered) {
                note += "It is not known whether its rows were saved.";
            } else if (family == DbFamily.MYSQL || family == DbFamily.MARIADB) {
                note += "The rows this call inserted were rolled back, unless the table's engine has no transactions (such as MyISAM).";
            } else {
                note += "The rows this call inserted were rolled back.";
            }
            note += ADVICE;
        } else if (result.has("transactionOpen") && result.get("transactionOpen").getAsBoolean()) {
            result.addProperty("createdTable", name);
            note = "Table " + name + " was created by this call in the open transaction";
            if (aborted) {
                note += ", which can only be rolled back: that removes the table.";
            } else if (rows == null) {
                note += ". It could not be read after the error, so it is not known whether it is still there." + ADVICE;
            } else {
                note += " and is still there, with " + describeRows(rows) + ": a commit keeps it, a rollback removes it." + ADVICE;
            }
        } else if (rows == null) {
            result.addProperty("createdTable", name);
            note = "Table " + name + " was created by this call in the transaction that has ended. It is gone unless that transaction was committed.";
        } else {
            // The shared session in auto-commit: transactionNote says that what ran is committed
            return false;
        }
        result.addProperty("createdTableNote", note);
        return true;
    }

    @NotNull
    private static String describeRows(long rows) {
        return rows == 0 ? "no rows" : rows == 1 ? "1 row" : rows + " rows";
    }
}
