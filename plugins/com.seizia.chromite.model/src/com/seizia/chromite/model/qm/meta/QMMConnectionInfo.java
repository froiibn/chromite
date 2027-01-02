/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.ConnectionUrlMask;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.AbstractJob;
import org.jkiss.utils.CommonUtils;

/**
 * Data source information
 *
 * 변경 이력:
 * - 2026-11-25 취소된 실행의 기록: 결과가 더는 필요 없어 앱이 취소한 작업({@link AbstractJob#cancelUnneeded})의 실행은 사용자의 취소 오류
 *   ("Query execution was cancelled by user", 오류 코드 0) 대신 앱의 취소로 기록한다({@link QMMStatementExecuteInfo#isCanceledByApplication}).
 *   모델은 취소된 모니터만 보고 누가 취소했는지 모르므로, 문장을 실행하는 스레드의 작업에서 읽는다. 다른 취소(사용자의 중지·진행 창의 취소,
 *   작업 밖의 취소)는 전과 같다 (docs/chromite/swing-query-manager.md "앱이 취소한 읽기")
 * - 2026-12-06 이미 취소된 모니터로 시작한 문장: 모니터의 취소는 그 실행 중에 왔을 때만 취소로 본다({@link #isExecutionCanceled}). 전에는
 *   중지 뒤 같은 모니터로 보낸 문장이 서버에서 성공해도 사용자의 취소 오류(오류 코드 0)로 기록됐다. 작업은 취소 순간에 실행 중인 문장만 취소하므로
 *   그 뒤에 시작한 문장은 서버가 돌려준 대로 남기고, 늦게 닿은 취소는 드라이버의 취소 오류로 판단한다
 *   (앱 변경 269, docs/chromite/swing-query-manager.md "이미 취소된 모니터의 문장")
 * - 2026-12-06 {@link #lateError}: 실행 호출이 끝난 뒤 드라이버가 알린 오류를 그 실행의 오류로 기록한다(앱 변경 286,
 *   docs/chromite/swing-query-manager.md "결과를 읽다가 난 오류")
 * - 2026-12-27 {@link #commitUnanswered}: 답이 오지 않은 커밋을 롤백으로 기록하지 않음 (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-29 {@link #endExecution}: 오류 없이 끝난 문장이 앞의 트랜잭션을 커밋했는지 방언에 물어 그 실행에 둠 (작업 1165,
 *   docs/chromite/idle-transactions.md "커밋하는 다른 문장")
 * - 2026-12-29 닫히지 않은 문장의 경고에서 URL의 비밀번호를 가림 (작업 1200, docs/chromite/connection-lifecycle.md "URL의 비밀번호 가리기")
 * - 2026-12-29 {@link #beginExecution}: 글이나 기본 DB를 읽다 실패해도 문장을 기록함. 기록이 없으면 그 문장이 연 트랜잭션이 보이지 않았다
 *   (작업 1296, docs/chromite/idle-transactions.md "앱의 기록이 없을 때")
 * - 2027-01-02 앱이 글에 넣은 행 수 제한은 기록하지 않음 (작업 1475, docs/chromite/model-fixes.md "함수 안을 자르던 행 수 제한")
 */
public class QMMConnectionInfo extends QMMObject implements QMMDataSourceInfo {

    @Include
    private final QMMProjectInfo projectInfo;
    @Include
    private final String containerId;

    private final boolean isLoggingEnabled;

    private String containerName;
    private final String driverId;
    private String connectionUserName;
    private String connectionUrl;
    @Include
    private String instanceId;
    @Include
    private String contextName;
    private boolean transactional;

    private transient volatile QMMStatementInfo statementStack;
    private transient volatile QMMStatementExecuteInfo executionStack;
    private transient volatile QMMTransactionInfo transaction;
    //private Throwable stack;

    public QMMConnectionInfo(DBCExecutionContext context, boolean transactional) {
        super(QMMetaObjectType.CONNECTION_INFO);
        this.containerId = context.getDataSource().getContainer().getId();
        this.driverId = context.getDataSource().getContainer().getDriver().getFullId();

        this.projectInfo = new QMMProjectInfo(context.getDataSource().getContainer().getProject());
        initFromContext(context, transactional);

        this.isLoggingEnabled = context.isQMLoggingEnabled();
    }

    private QMMConnectionInfo(Builder builder) {
        super(QMMetaObjectType.CONNECTION_INFO, builder.openTime, builder.closeTime);
        projectInfo = builder.projectInfo;
        containerId = builder.containerId;
        driverId = builder.driverId;
        containerName = builder.containerName;
        connectionUserName = builder.connectionUserName;
        connectionUrl = builder.connectionUrl;
        instanceId = builder.instanceId;
        contextName = builder.contextName;
        transactional = builder.transactional;
        statementStack = builder.statementStack;
        executionStack = builder.executionStack;
        transaction = builder.transaction;
        this.isLoggingEnabled = true;
    }

    private void initFromContext(DBCExecutionContext context, boolean transactional) {
        this.containerName = context.getDataSource().getContainer().getName();
        var connectionConfiguration = context.getDataSource().getContainer().getConnectionConfiguration();
        this.connectionUserName = connectionConfiguration.getUserName();
        this.connectionUrl = connectionConfiguration.getUrl();
        this.instanceId = context.getOwnerInstance().getName();
        this.contextName = context.getContextName();
        this.transactional = transactional;
        if (transactional) {
            this.transaction = new QMMTransactionInfo(this, null);
        }
    }

    public QMMConnectionInfo(
        long openTime,
        long closeTime,
        QMMProjectInfo projectInfo,
        String containerId,
        String containerName,
        String driverId,
        DBPConnectionConfiguration connectionConfiguration,
        String instanceID,
        String contextName,
        boolean transactional)
    {
        super(QMMetaObjectType.CONNECTION_INFO, openTime, closeTime);
        this.projectInfo = projectInfo;
        this.containerId = containerId;
        this.containerName = containerName;
        this.driverId = driverId;
        this.connectionUserName = connectionConfiguration.getUserName();
        this.connectionUrl = connectionConfiguration.getUrl();
        this.instanceId = instanceID;
        this.contextName = contextName;
        this.transactional = transactional;
        this.isLoggingEnabled = true;
    }

    @Override
    public void close()
    {
        if (transaction != null) {
            transaction.rollback(null);
            transaction = null;
        }
        for (QMMStatementInfo stat = statementStack; stat != null; stat = stat.getPrevious()) {
            if (!stat.isClosed()) {
                log.warn("Statement " + stat.getObjectId() + " (" + stat + ") is not closed (" +
                    ConnectionUrlMask.mask(CommonUtils.notEmpty(stat.getConnection().connectionUrl)) + ")");
                stat.close();
            }
        }
        statementStack = null;
        super.close();
    }

    public void reopen(DBCExecutionContext context) {
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        boolean autoCommit = true;
        if (txnManager != null) {
            try {
                autoCommit = txnManager.isAutoCommit();
            } catch (DBCException e) {
                log.warn(e);
            }
        }
        initFromContext(context, !autoCommit);
        super.reopen();
    }

    @Override
    public String getText() {
        return this.containerName + " - " + contextName;
    }

    @Override
    public QMMConnectionInfo getConnection() {
        return this;
    }

    public QMMTransactionInfo changeTransactional(boolean transactional) {
        if (this.transactional == transactional) {
            return null;
        }
        this.transactional = transactional;
        if (this.transaction != null) {
            // Commit current transaction
            this.transaction.commit();
        }
        // start new transaction
        this.transaction = new QMMTransactionInfo(this, this.transaction);
        return this.transaction.getPrevious();
    }

    public QMMTransactionInfo commit()
    {
        if (this.transactional) {
            if (this.transaction != null) {
                this.transaction.commit();
            }
            this.transaction = new QMMTransactionInfo(this, this.transaction);
            return this.transaction.getPrevious();
        }
        return null;
    }

    /**
     * A commit of the current transaction was sent and not answered ({@link QMMTransactionInfo#isCommitUnanswered}).
     */
    public void commitUnanswered() {
        if (this.transactional && this.transaction != null) {
            this.transaction.commitUnanswered();
        }
    }

    public QMMObject rollback(DBCSavepoint savepoint)
    {
        if (this.transactional) {
            if (this.transaction != null) {
                this.transaction.rollback(savepoint);
            }
            if (savepoint == null) {
                this.transaction = new QMMTransactionInfo(this, this.transaction);
                return this.transaction.getPrevious();
            } else {
                if (this.transaction != null) {
                    return this.transaction.getSavepoint(savepoint);
                }
            }
        }
        return null;
    }

    public QMMStatementInfo openStatement(DBCStatement statement)
    {
        return this.statementStack = new QMMStatementInfo(this, statement, this.statementStack);
    }

    public QMMStatementInfo closeStatement(DBCStatement statement, long rows) {
        QMMStatementExecuteInfo execution = getExecution(statement);
        if (execution != null && execution.getUpdateRowCount() < 0) {
            execution.close(rows, null);
        }
        for (QMMStatementInfo stat = this.statementStack; stat != null; stat = stat.getPrevious()) {
            if (stat.getReference() == statement) {
                stat.close();
                return stat;
            }
        }
        if (statementStack != null) {
            log.warn("Closed statement " + statement + " meta info not found");
        }
        return null;
    }

    public QMMStatementInfo getStatement(DBCStatement statement)
    {
        for (QMMStatementInfo stat = this.statementStack; stat != null; stat = stat.getPrevious()) {
            if (stat.getReference() == statement) {
                return stat;
            }
        }
        log.warn("Statement " + statement + " meta info not found");
        return null;
    }

    @Nullable
    public QMMStatementExecuteInfo getExecution(DBCStatement statement) {
        for (QMMStatementExecuteInfo exec = this.executionStack; exec != null; exec = exec.getPrevious()) {
            if (exec.getStatement().getReference() == statement) {
                return exec;
            }
        }
        return null;
    }

    public QMMStatementExecuteInfo beginExecution(DBCStatement statement)
    {
        QMMStatementInfo stat = getStatement(statement);
        if (stat != null) {
            String queryString = getQueryText(statement);
            final QMMTransactionSavepointInfo savepoint =
                isTransactional() && getTransaction() != null ?
                    getTransaction().getCurrentSavepoint() : null;
            var sqlDialect = statement.getSession().getDataSource().getSQLDialect();
            String schema = null;
            String catalog = null;
            try {
                DBCExecutionContextDefaults contextDefaults = statement.getSession().getExecutionContext().getContextDefaults();
                if (contextDefaults != null) {
                    DBCCachedContextDefaults cachedDefault = contextDefaults.getCachedDefault();
                    schema = cachedDefault.schemaName();
                    catalog = cachedDefault.catalogName();
                }
            } catch (RuntimeException e) {
                // Only shown in the Query Manager; the statement must be recorded, or its transaction would not show
                log.warn("Can't read the default database and schema of a statement", e);
            }
            QMMStatementExecuteInfo exec = new QMMStatementExecuteInfo(
                stat,
                savepoint,
                queryString,
                this.executionStack,
                sqlDialect,
                schema,
                catalog
            );
            exec.setStartedOnCanceledMonitor(statement.getSession().getProgressMonitor().isCanceled());
            return this.executionStack = exec;
        } else {
            return null;
        }
    }

    @Nullable
    private static String getQueryText(@NotNull DBCStatement statement) {
        if (statement instanceof DBCParameterizedStatement parameterized) {
            try {
                return parameterized.getFormattedQuery();
            } catch (RuntimeException e) {
                log.warn("Can't put the parameter values into the text of a statement", e);
            }
        }
        return statement.getRecordedQueryString();
    }

    public QMMStatementExecuteInfo endExecution(DBCStatement statement, long rowCount, Throwable error)
    {
        QMMStatementExecuteInfo exec = getExecution(statement);
        if (exec != null) {
            exec.close(rowCount, error);
            if (isExecutionCanceled(statement, exec, error)) {
                markExecutionCanceled(statement, exec, error);
            }
            if (!exec.hasError() && !exec.isCanceledByApplication() && exec.getQueryString() != null) {
                DBPDataSource dataSource = statement.getSession().getDataSource();
                exec.setImplicitCommit(dataSource.getSQLDialect().getImplicitCommit(dataSource, exec.getQueryString()));
            }
        }
        return exec;
    }

    public QMMStatementExecuteInfo beginFetch(DBCResultSet resultSet)
    {
        QMMStatementExecuteInfo exec = getExecution(resultSet.getSourceStatement());
        if (exec == null) {
            exec = beginExecution(resultSet.getSourceStatement());
        }
        if (exec != null) {
            exec.beginFetch();
        }
        return exec;
    }

    public QMMStatementExecuteInfo endFetch(DBCResultSet resultSet, long rowCount)
    {
        QMMStatementExecuteInfo exec = getExecution(resultSet.getSourceStatement());
        if (exec != null) {
            exec.endFetch(rowCount);
            if (exec.getErrorMessage() == null && isExecutionCanceled(resultSet.getSourceStatement(), exec, null)) {
                markExecutionCanceled(resultSet.getSourceStatement(), exec, null);
            }
        }
        return exec;
    }

    /**
     * The driver reported an error of the statement after its execute call returned (its rows or its next result were
     * being read), so the execution closed without it: it becomes the execution's error
     * ({@link QMMStatementExecuteInfo#setLateError}). A cancel is recorded by {@link #execution} instead.
     */
    @Nullable
    public QMMStatementExecuteInfo lateError(@NotNull DBCStatement statement, @NotNull Throwable error) {
        QMMStatementExecuteInfo execution = getExecution(statement);
        if (execution != null) {
            execution.setLateError(error);
        }
        return execution;
    }

    @Nullable
    public QMMStatementExecuteInfo execution(@NotNull DBCStatement statement, @Nullable Throwable error) {
        QMMStatementExecuteInfo execution = getExecution(statement);
        if (execution != null) {
            markExecutionCanceled(statement, execution, error);
        }
        return execution;
    }

    /**
     * Whether the execution was canceled: its monitor was canceled while it ran (some drivers end a canceled statement
     * without an error, e.g. MySQL's SLEEP), or the error reports a cancel. A monitor that was already canceled when the
     * execution began (a caller that goes on with a stopped job's monitor) says nothing about this statement: the job
     * cancels only the statement that runs at the cancel ({@link AbstractJob}), so such a statement ran as the server
     * returned it, and a cancel that still reached it comes with the driver's cancel error.
     */
    private boolean isExecutionCanceled(@NotNull DBCStatement statement, @NotNull QMMStatementExecuteInfo exec, @Nullable Throwable error) {
        return statement.getSession().getProgressMonitor().isCanceled() && !exec.isStartedOnCanceledMonitor() ||
            error != null && DBExecUtils.isExecutionCanceled(statement.getSession().getDataSource(), error);
    }

    private void markExecutionCanceled(@NotNull DBCStatement statement, @NotNull QMMStatementExecuteInfo exec, @Nullable Throwable error) {
        if (isCanceledAsUnneeded(statement, error)) {
            exec.setCanceledByApplication();
        } else {
            exec.setError(exec.getErrorCode(), getCancelMessage(error));
        }
    }

    /**
     * Whether the application, not the user, canceled the execution: the job running it on this thread was canceled as
     * unneeded, the statement's monitor is canceled, and the error, if any, only reports the cancel (a real error that
     * came first stays an error).
     */
    private static boolean isCanceledAsUnneeded(@NotNull DBCStatement statement, @Nullable Throwable error) {
        return AbstractJob.isCurrentJobCanceledAsUnneeded()
            && statement.getSession().getProgressMonitor().isCanceled()
            && (error == null || DBExecUtils.isExecutionCanceled(statement.getSession().getDataSource(), error));
    }

    @NotNull
    private String getCancelMessage(@Nullable Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (CommonUtils.isNotEmpty(current.getMessage()) &&
                !CommonUtils.equalObjects(current.getMessage(), ModelMessages.model_jdbc_exception_internal_jdbc_driver_error)) {
                return current.getMessage();
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                break;
            }
            current = cause;
        }
        return "Query execution was cancelled by user";
    }

    public QMMProjectInfo getProjectInfo() {
        return projectInfo;
    }

    @NotNull
    @Override
    public String getProjectId() {
        return projectInfo.getId();
    }

    @NotNull
    @Override
    public String getContainerId() {
        return containerId;
    }

    @Nullable
    @Override
    public String getContainerName() {
        return containerName;
    }

    @NotNull
    @Override
    public String getDriverId() {
        return driverId;
    }

    public String getInstanceId() {
        return instanceId;
    }

    public String getContextName() {
        return contextName;
    }

    public QMMStatementInfo getStatementStack() {
        return statementStack;
    }

    public QMMStatementExecuteInfo getExecutionStack() {
        return executionStack;
    }

    public QMMTransactionInfo getTransaction() {
        return transaction;
    }

    public boolean isTransactional() {
        return transactional;
    }

    public void setTransactional(boolean transactional) {
        changeTransactional(transactional);
    }

    public String getConnectionUserName() {
        return connectionUserName;
    }

    @Override
    public String getConnectionUrl() {
        return connectionUrl;
    }

    public boolean isLoggingEnabled() {
        return this.isLoggingEnabled;
    }

    @Override
    public String toString()
    {
        return "SESSION " + containerName + " [" + contextName + "]";
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof QMMConnectionInfo)) {
            return false;
        }
        QMMConnectionInfo si = (QMMConnectionInfo) obj;
        return
            CommonUtils.equalObjects(containerId, si.containerId) &&
            CommonUtils.equalObjects(contextName, si.contextName);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private QMMProjectInfo projectInfo;
        private String containerId;
        private String driverId;
        private String containerName;
        private String connectionUserName;
        private String connectionUrl;
        private String instanceId;
        private long openTime;
        private long closeTime;
        private String contextName;
        private boolean transactional;
        private QMMStatementInfo statementStack;
        private QMMStatementExecuteInfo executionStack;
        private QMMTransactionInfo transaction;

        public Builder() {
        }

        public Builder setProjectInfo(QMMProjectInfo projectInfo) {
            this.projectInfo = projectInfo;
            return this;
        }

        public Builder setContainerId(String containerId) {
            this.containerId = containerId;
            return this;
        }

        public Builder setDriverId(String driverId) {
            this.driverId = driverId;
            return this;
        }

        public Builder setContainerName(String containerName) {
            this.containerName = containerName;
            return this;
        }

        public Builder setConnectionUserName(String connectionUserName) {
            this.connectionUserName = connectionUserName;
            return this;
        }

        public Builder setConnectionUrl(String url) {
            this.connectionUrl = url;
            return this;
        }

        public Builder setInstanceId(String instanceId) {
            this.instanceId = instanceId;
            return this;
        }

        public Builder setOpenTime(long openTime) {
            this.openTime = openTime;
            return this;
        }

        public Builder setCloseTime(long closeTime) {
            this.closeTime = closeTime;
            return this;
        }

        public Builder setContextName(String contextName) {
            this.contextName = contextName;
            return this;
        }

        public Builder setTransactional(boolean transactional) {
            this.transactional = transactional;
            return this;
        }

        public Builder setStatementStack(QMMStatementInfo statementStack) {
            this.statementStack = statementStack;
            return this;
        }

        public Builder setExecutionStack(QMMStatementExecuteInfo executionStack) {
            this.executionStack = executionStack;
            return this;
        }

        public Builder setTransaction(QMMTransactionInfo transaction) {
            this.transaction = transaction;
            return this;
        }

        public QMMConnectionInfo build() {
            return new QMMConnectionInfo(this);
        }
    }
}
