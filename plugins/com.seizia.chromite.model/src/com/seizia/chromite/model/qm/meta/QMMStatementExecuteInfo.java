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

package com.seizia.chromite.model.qm.meta;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.qm.QMStatementClassifier;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLImplicitCommit;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
* Statement execute info
*
* 변경 이력:
* - 2026-11-25 {@link #isCanceledByApplication}: 결과가 더는 필요 없어 앱이 취소한 실행(Properties 창이 다른 노드로 바뀐 읽기)은 오류가 아니라
*   취소로 둔다. 전에는 사용자의 취소처럼 오류 코드 0, "Query execution was cancelled by user"로 남아 Query Manager에 오류로 보였다.
*   사용자의 취소는 전과 같이 오류로 기록한다 (docs/chromite/swing-query-manager.md "앱이 취소한 읽기")
* - 2026-12-06 {@link #isStartedOnCanceledMonitor}: 실행이 시작될 때 문장의 모니터가 이미 취소되어 있었는지. 취소가 실행 중에 온 것인지를
*   가리는 데만 쓴다(앱 변경 269, docs/chromite/swing-query-manager.md "이미 취소된 모니터의 문장")
* - 2026-12-06 {@link #setLateError}: 실행 호출이 끝난 뒤 드라이버가 알린 오류(행을 읽다가, 다음 결과로 넘어가다가)를 실행 오류처럼 기록한다.
*   전에는 실행이 끝날 때 OK로 닫힌 뒤 그 오류가 기록되지 않아 SQL Server {@code SELECT 1/0}이 OK로 남았다
*   (앱 변경 286, docs/chromite/swing-query-manager.md "결과를 읽다가 난 오류")
* - 2026-12-28 {@link #getTextTraits}: 글의 분류를 한 번만 함. 트랜잭션 상태를 읽을 때마다 열린 트랜잭션의 모든 문장을 다시 분류해 수동 커밋의
*   긴 스크립트가 느렸다 (작업 1099, docs/chromite/idle-transactions.md "문장 분류")
* - 2026-12-29 {@link #getImplicitCommit}: 앞의 트랜잭션을 커밋한 문장(MySQL의 START TRANSACTION 등)
*   (작업 1165, docs/chromite/idle-transactions.md "커밋하는 다른 문장")
* - 2026-12-29 {@link #getTransactionControl}: 트랜잭션을 시작했거나 끝낸 문장인지 결과까지 보고 답함. 데이터베이스가 거절한 BEGIN이 열린
*   트랜잭션으로 보였다 (작업 1296, docs/chromite/idle-transactions.md "문장이 1,000개를 넘을 때")
* - 2026-12-29 글을 읽다 실패한 문장도 변경으로 기록함 (작업 1296, docs/chromite/idle-transactions.md "앱의 기록이 없을 때")
*/
public class QMMStatementExecuteInfo extends QMMObject {

    private final QMMStatementInfo statement;
    private QMMTransactionSavepointInfo savepoint;
    private final String queryString;
    // Null until asked for the first time. No lock: threads that ask together get the same immutable object
    @Nullable
    private transient QMStatementClassifier.Traits textTraits;
    private transient volatile SQLImplicitCommit implicitCommit = SQLImplicitCommit.NONE;

    private long fetchRowCount;
    private long updateRowCount = -1;

    private int errorCode;
    private String errorMessage;
    private boolean canceledByApplication;
    // The statement's progress monitor was canceled before this execution began (set by QMMConnectionInfo.beginExecution)
    private transient boolean startedOnCanceledMonitor;

    private long fetchBeginTime;
    private long fetchEndTime;

    private boolean transactional;
    @Nullable
    private final String schema;
    @Nullable
    private final String catalog;

    // Statement id in database
    @Nullable
    private Long statementId;

    private transient QMMStatementExecuteInfo previous;

    QMMStatementExecuteInfo(
        QMMStatementInfo statement,
        QMMTransactionSavepointInfo savepoint,
        String queryString,
        QMMStatementExecuteInfo previous,
        SQLDialect sqlDialect,
        @Nullable String schema,
        @Nullable String catalog)
    {
        super(QMMetaObjectType.STATEMENT_EXECUTE_INFO);
        this.statement = statement;
        this.previous = previous;
        this.savepoint = savepoint;
        this.queryString = queryString;
        this.schema = schema;
        this.catalog = catalog;
        if (savepoint != null) {
            savepoint.setLastExecute(this);
        }
        this.transactional = sqlDialect != null && queryString != null && statement.getPurpose() != DBCExecutionPurpose.META
            && isTransactionModifying(sqlDialect, queryString);
    }

    // A text that can't be read counts as a change: without a record of the statement its transaction would not show
    private static boolean isTransactionModifying(@NotNull SQLDialect dialect, @NotNull String queryString) {
        try {
            return dialect.isTransactionModifyingQuery(queryString);
        } catch (Throwable e) {
            log.warn("Can't tell whether a statement changes data", e);
            return true;
        }
    }

    public QMMStatementExecuteInfo(
        long openTime,
        long closeTime,
        QMMStatementInfo stmt,
        String queryString,
        long rowCount,
        int errorCode,
        String errorMessage,
        long fetchBeginTime,
        long fetchEndTime,
        boolean transactional,
        @Nullable String schema,
        @Nullable String catalog
    ) {
        super(QMMetaObjectType.STATEMENT_EXECUTE_INFO, openTime, closeTime);
        this.statement = stmt;
        this.queryString = queryString;
        this.fetchRowCount = rowCount;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.fetchBeginTime = fetchBeginTime;
        this.fetchEndTime = fetchEndTime;
        this.transactional = transactional;
        this.schema = schema;
        this.catalog = catalog;
    }

    void close(long rowCount, Throwable error)
    {
        if (error != null) {
            if (error instanceof SQLException) {
                this.errorCode = ((SQLException)error).getErrorCode();
            }
            this.errorMessage = error.getMessage();
            // SQL error makes ANY statement transactional (PG specific?)
            this.transactional = true;
        }
        this.updateRowCount = rowCount;
        if (!transactional) {
            this.transactional = this.updateRowCount >= 0;
        }
        super.close();
    }

    void beginFetch()
    {
        this.fetchBeginTime = getTimeStamp();
    }

    void endFetch(long rowCount)
    {
        this.fetchEndTime = getTimeStamp();
        this.fetchRowCount = rowCount;
    }

    void setError(int errorCode, @Nullable String errorMessage)
    {
        this.errorCode = errorCode;
        this.errorMessage = CommonUtils.nullIfEmpty(errorMessage);
        this.update();
    }

    /**
     * An error that the driver reported for this execution after its execute call returned: while its rows were read or
     * while it moved to its next result (SQL Server sends a statement's error in place in the result stream). It is the
     * execution's error as an error at execute would be ({@link #close}): a later error does not replace the first one, and
     * like any failed statement the execution counts as transactional.
     */
    void setLateError(@NotNull Throwable error)
    {
        if (hasError()) {
            return;
        }
        if (error instanceof SQLException sqlException) {
            this.errorCode = sqlException.getErrorCode();
        }
        // Never null: an error without a message must still show as one (hasError)
        this.errorMessage = CommonUtils.notEmpty(error.getMessage());
        this.canceledByApplication = false;
        this.transactional = true;
        this.update();
    }

    /**
     * The application canceled the execution because it no longer needed the result: not an error, so the driver's
     * report of the cancel is not kept as one.
     */
    void setCanceledByApplication()
    {
        this.errorCode = 0;
        this.errorMessage = null;
        this.canceledByApplication = true;
        this.update();
    }

    public QMMStatementInfo getStatement()
    {
        return statement;
    }

    public QMMTransactionSavepointInfo getSavepoint()
    {
        return savepoint;
    }

    public String getQueryString()
    {
        return queryString;
    }

    /**
     * What the statement's text says ({@link QMStatementClassifier#classify}), judged once: the text never changes, and
     * the transaction state asks about every statement of the transaction each time it is read.
     */
    @NotNull
    public QMStatementClassifier.Traits getTextTraits()
    {
        QMStatementClassifier.Traits traits = textTraits;
        if (traits == null) {
            traits = QMStatementClassifier.classify(queryString);
            textTraits = traits;
        }
        return traits;
    }

    /**
     * Whether the statement began a transaction explicitly (true) or ended it (false), as far as its text and its result
     * tell; null for others.
     */
    @Nullable
    public Boolean getTransactionControl() {
        Boolean control = getTextTraits().transactionControl();
        if (control == null || !hasError()) {
            return control;
        }
        if (!control) {
            // A COMMIT that failed may have left the transaction open (SQLite at a deferred constraint)
            return null;
        }
        // Refused by the database. Not a canceled one, which may have run, nor a text with more statements after the BEGIN
        return errorCode != 0 && QMStatementClassifier.isBeginOnly(queryString) ? null : Boolean.TRUE;
    }

    /**
     * What the statement did to the transaction that was open before it. {@link SQLImplicitCommit#NONE} while it runs and when
     * it failed: the server may have refused it before it committed.
     */
    @NotNull
    public SQLImplicitCommit getImplicitCommit() {
        return implicitCommit;
    }

    void setImplicitCommit(@NotNull SQLImplicitCommit implicitCommit) {
        this.implicitCommit = implicitCommit;
    }

    public long getFetchRowCount() {
        return fetchRowCount;
    }

    public long getUpdateRowCount()
    {
        return updateRowCount;
    }

    public int getErrorCode()
    {
        return errorCode;
    }

    public String getErrorMessage()
    {
        return errorMessage;
    }

    public boolean hasError()
    {
        return errorCode != 0 || errorMessage != null;
    }

    /**
     * Whether the application canceled the execution because it no longer needed the result (it then has no error). A
     * cancel the user asked for is recorded as an error with the cancel message instead.
     */
    public boolean isCanceledByApplication()
    {
        return canceledByApplication;
    }

    void setStartedOnCanceledMonitor(boolean startedOnCanceledMonitor)
    {
        this.startedOnCanceledMonitor = startedOnCanceledMonitor;
    }

    /**
     * Whether the statement's progress monitor was already canceled when the execution began: a canceled monitor then
     * does not tell that this execution was canceled (see {@code QMMConnectionInfo.isExecutionCanceled}).
     */
    public boolean isStartedOnCanceledMonitor()
    {
        return startedOnCanceledMonitor;
    }

    public long getFetchBeginTime()
    {
        return fetchBeginTime;
    }

    public long getFetchEndTime()
    {
        return fetchEndTime;
    }

    @Nullable
    public String getSchema() {
        return schema;
    }

    @Nullable
    public String getCatalog() {
        return catalog;
    }

    public boolean isFetching()
    {
        return fetchBeginTime > 0 && fetchEndTime == 0;
    }

    public boolean isTransactional() {
        return transactional || updateRowCount > 0;
    }

    public QMMStatementExecuteInfo getPrevious()
    {
        return previous;
    }

    @Nullable
    public Long getStatementId() {
        return statementId;
    }

    public void setStatementId(long statementId) {
        this.statementId = statementId;
    }

    @Override
    public String toString() {
        return '"' + queryString + '"';
    }

    @Override
    public String getText() {
        return queryString;
    }

    @Override
    public long getDuration() {
        if (!isClosed()) {
            return -1;
        }
        long execTime = getCloseTime() - getOpenTime();
        long fetchTime = isFetching() ? 0 : getFetchEndTime() - getFetchBeginTime();
        return execTime + fetchTime;
    }

    @Override
    public QMMConnectionInfo getConnection() {
        return statement.getConnection();
    }

}
