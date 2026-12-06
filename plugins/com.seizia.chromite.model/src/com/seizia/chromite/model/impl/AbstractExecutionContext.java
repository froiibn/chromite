/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.impl;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Abstract execution context.
 * All regular DBCExecutionContext implementations should extend this class.
 * It provides bootstrap init functions and QM notifications.
 *
 * 변경 이력:
 * - 2026-12-06 {@link #filterBootstrapQueries}: 시작 쿼리를 보내기 전에 구현이 거절할 문장을 빼거나 거절을 던지는 자리. 이 번들은
 *   {@code model.sql}의 판단기를 볼 수 없어 JDBC 문맥이 재정의한다. 읽기 전용 연결의 쓰는 시작 쿼리가 문맥마다 실행·커밋됐다
 *   (앱 변경 284, docs/chromite/swing-sql-exec-safety.md "시작 쿼리의 읽기 전용 거절")
 */
public abstract class AbstractExecutionContext<DATASOURCE extends DBPDataSource, INSTANCE extends DBSInstance>
    implements DBCExecutionContext {
    private static final Log log = Log.getLog(AbstractExecutionContext.class);

    private static long idSequence = 0;

    @NotNull
    protected INSTANCE instance;
    @NotNull
    protected final DATASOURCE dataSource;
    protected final String purpose;
    protected final long id;
    private final Map<String, Object> contextAttributes = new LinkedHashMap<>();

    public AbstractExecutionContext(@NotNull INSTANCE instance, String purpose) {
        this.instance = instance;
        this.dataSource = (DATASOURCE) instance.getDataSource();
        this.purpose = purpose;
        this.id = generateContextId();

        log.debug("Execution context opened (" + dataSource.getName() + "; " + purpose + "; " + this.id +  ")");

        QMUtils.getDefaultHandler().handleContextOpen(this, false);
    }

    public static synchronized long generateContextId() {
        return idSequence++;
    }

    @NotNull
    @Override
    public INSTANCE getOwnerInstance() {
        return instance;
    }

    protected void setOwnerInstance(@NotNull INSTANCE instance) {
        this.instance = instance;
    }

    @Override
    public long getContextId() {
        return this.id;
    }

    @NotNull
    @Override
    public String getContextName() {
        return purpose;
    }

    @NotNull
    @Override
    public DATASOURCE getDataSource() {
        return dataSource;
    }

    @Nullable
    @Override
    public DBCExecutionContextDefaults getContextDefaults() {
        return null;
    }

    @NotNull
    protected DBPConnectionBootstrap getBootstrapSettings() {
        return getDataSource().getContainer().getActualConnectionConfiguration().getBootstrap();
    }

    protected void validateBootstrapQueries(@NotNull List<String> queries) throws DBException {
    }

    /**
     * The bootstrap queries to send, decided before any of them is sent. An implementation that refuses some of them
     * leaves them out and reports them when bootstrap errors are ignored, and throws the refusal otherwise: a refusal
     * thrown here means nothing of the bootstrap ran on the new session.
     */
    @NotNull
    protected List<String> filterBootstrapQueries(@NotNull List<String> queries, boolean ignoreErrors) throws DBException {
        return queries;
    }

    /**
     * Context boot procedure.
     * Executes bootstrap queries and other init functions.
     * This function must be called by all implementations.
     */
    protected boolean initContextBootstrap(@NotNull DBRProgressMonitor monitor, boolean autoCommit) throws DBException {
        // Notify QM
        QMUtils.getDefaultHandler().handleContextUpdate(this, !autoCommit);

        // Execute bootstrap queries
        DBPConnectionBootstrap bootstrap = getBootstrapSettings();
        // validate the exact statements that will execute, even when bootstrap errors are ignored
        List<String> initQueries = filterBootstrapQueries(List.copyOf(bootstrap.getInitQueries()).stream()
            .map(query -> GeneralUtils.replaceVariables(query, getDataSource().getContainer().getVariablesResolver(true)))
            .toList(), bootstrap.isIgnoreErrors());
        validateBootstrapQueries(initQueries);
        if (!CommonUtils.isEmpty(initQueries)) {
            monitor.subTask("Run bootstrap queries");
            try (DBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Run bootstrap queries")) {
                for (String query : initQueries) {
                    try {
                        try (DBCStatement dbStat = session.prepareStatement(DBCStatementType.SCRIPT, query, false, false, false)) {
                            dbStat.executeStatement();
                        }
                    } catch (Exception e) {
                        String message = "Error executing bootstrap query: " + query;
                        if (bootstrap.isIgnoreErrors()) {
                            log.warn(message);
                        } else {
                            throw new DBCException(message, e, this);
                        }
                    }
                }
            }
            return true;
        }
        return false;
    }

    protected void closeContext()
    {
        QMUtils.getDefaultHandler().handleContextClose(this);

        log.debug("Execution context closed (" + dataSource.getName() + ", " + this.id +  ")");
    }

    @NotNull
    @Override
    public Map<String, ?> getContextAttributes() {
        return new LinkedHashMap<>(contextAttributes);
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> T getContextAttribute(@NotNull String attributeName) {
        return (T) contextAttributes.get(attributeName);
    }

    @Override
    public <T> void setContextAttribute(@NotNull String attributeName, @Nullable T attributeValue) {
        contextAttributes.put(attributeName, attributeValue);
    }

    @Override
    public void removeContextAttribute(@NotNull String attributeName) {
        contextAttributes.remove(attributeName);
    }

    @Override
    public String toString() {
        return dataSource.getName() + " - " + purpose;
    }

}
