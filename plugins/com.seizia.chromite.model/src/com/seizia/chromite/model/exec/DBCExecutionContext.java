/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPCloseableObject;
import com.seizia.chromite.model.DBPContextWithAttributes;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSInstance;

/**
 * Execution context.
 * Provides access to execution sessions.
 * Usually contains some kind of physical database connection inside
 *
 * 설계: {@link #getServerSessionId()}는 쿼리 창 탭이 SSMS처럼 서버 세션 번호를 보이려고 EDT에서 묻는다. 그래서 서버를 부르지 않고 세션을
 * 열 때 읽어 둔 값만 돌려준다. 읽기는 구현(JDBC 문맥과 방언)이 맡고 UI는 드라이버를 모른다.
 *
 * 변경 이력:
 * - 2026-11-28 {@link #getServerSessionId()} (앱 변경 #193, docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호")
 * - 2026-12-26 {@link #isCancelHeld()}: 쿼리 창이 중지가 늦는 까닭을 보인다 (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 * - 2027-01-02 {@link #checkContextAlive}가 답이 없는 것을 따로 알림, {@link #isMetadataReadsOnly} (작업 1453, docs/chromite/transactions.md
 *   "답이 없는 연결 확인")
 */
public interface DBCExecutionContext extends DBPObject, DBPCloseableObject, DBPContextWithAttributes {

    /**
     * Unique context ID. Generated in the moment of context creation and never changes during context lifetime.
     */
    long getContextId();

    /**
     * Context name. Like MAin, Metadata, Script X, etc.
     */
    @NotNull
    String getContextName();

    /**
     * Owner datasource
     */
    @NotNull
    DBPDataSource getDataSource();

    @NotNull
    DBSInstance getOwnerInstance();

    /**
     * Checks this context is really connected to remote database.
     * Usually DBPDataSourceContainer.getDataSource() returns datasource only if datasource is connected.
     * But in some cases (e.g. connection invalidation) datasource remains disconnected for some period of time.
     */
    boolean isConnected();

    /**
     * Opens new session
     * @param monitor progress monitor
     * @param purpose context purpose
     * @param task task description
     * @return execution context
     */
    @NotNull
    DBCSession openSession(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionPurpose purpose, @NotNull String task);

    /**
     * Checks whether this context is alive and underlying network connection isn't broken.
     * Implementation should perform server round-trip.
     * This function is also used for keep-alive function.
     * @param monitor    monitor
     * @throws DBCUnansweredCheckException the server did not answer in time; the session may still be there
     * @throws DBException on any network errors
     */
    void checkContextAlive(DBRProgressMonitor monitor)
        throws DBException;

    /**
     * Whether nothing but the app's own metadata reads has run in the session since it was opened, so that a new session in
     * its place takes nothing from the user or the Agent. False when that is not known.
     */
    default boolean isMetadataReadsOnly() {
        return false;
    }

    /**
     * Invalidates the context in a span of several phases.
     * <p>
     * Each phase represents a different stage of the invalidation process:
     * <ul>
     *     <li>{@code BEFORE_INVALIDATE} is called before network handlers are invalidated.
     *     In most cases, it will <b>terminate</b> the underlying connection</li>
     *     <li>{@code INVALIDATE} is called after network handlers are invalidated.
     *     In most cases, it will <b>establish</b> the underlying connection</li>
     *     <li>{@code AFTER_INVALIDATE} is called after the context is invalidated.</li>
     * </ul>
     * <p>
     * The implementation may choose to ignore some of the phases if they are not applicable.
     *
     * @param monitor progress monitor
     * @param phase   invalidation phase
     * @throws DBException on any error to signal the invalidation was not successful
     */
    void invalidateContext(@NotNull DBRProgressMonitor monitor, @NotNull DBCInvalidatePhase phase) throws DBException;

    /**
     * Invalidates the context by processing all phases. This method will invalidate just the context. For a "complete"
     * invalidation involving network handlers invalidation, see {@link com.seizia.chromite.runtime.jobs.InvalidateJob}.
     *
     * @see #invalidateContext(DBRProgressMonitor, DBCInvalidatePhase)
     */
    default void invalidateContext(@NotNull DBRProgressMonitor monitor) throws DBException {
        invalidateContext(monitor, DBCInvalidatePhase.BEFORE_INVALIDATE);
        invalidateContext(monitor, DBCInvalidatePhase.INVALIDATE);
        invalidateContext(monitor, DBCInvalidatePhase.AFTER_INVALIDATE);
    }

    /**
     * Defaults reader/writer.
     * @return null if defaults are not supported
     */
    @Nullable
    DBCExecutionContextDefaults getContextDefaults();

    default boolean isQMLoggingEnabled() {
        return true;
    }

    /**
     * The server's number of this context's session (SQL Server SPID, PostgreSQL backend PID, MySQL connection ID, Oracle
     * SID), read when the session was opened. Never calls the server, any thread.
     *
     * @return the number, or null while disconnected or when the database has no way to read it
     */
    @Nullable
    default String getServerSessionId() {
        return null;
    }

    /**
     * Whether a cancel asked for on this context is held because another session reads a result on the same connection, which
     * the cancel would stop too. Never waits nor calls the server, any thread.
     */
    default boolean isCancelHeld() {
        return false;
    }
}
