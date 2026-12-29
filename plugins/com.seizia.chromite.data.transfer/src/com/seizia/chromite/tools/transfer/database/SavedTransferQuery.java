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
package com.seizia.chromite.tools.transfer.database;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPContextProvider;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLScriptContext;
import com.seizia.chromite.model.sql.data.SQLQueryDataContainer;
import com.seizia.chromite.tools.sql.SessionPlace;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

/**
 * The query of a saved transfer task, with the database and schema it reads in.
 *
 * 설계: 저장된 작업의 쿼리에는 자기 창이 없어 연결의 주 세션을 쓴다. 주 세션은 "기본값으로 설정"과, 단일 연결이면 창의 {@code USE}가 옮긴다. 그래서 쿼리가
 * 저장된 DB·스키마를 갖고, 새 세션은 그곳에서 시작하고({@link #openSession}) 주 세션은 그곳에 있을 때만 읽는다({@link #checkMainSession}). 사용자의 세션이라
 * 옮기지 않는다. 저장된 것이 없으면 주 세션이 지금 있는 곳이 아니라 연결의 기본값이다. 규칙은 SQL 스크립트 작업과 같은 {@link SessionPlace}다.
 * 쿼리 창의 결과는 여기 들지 않는다: 창의 세션에서 읽고 {@link SQLQueryDataContainer#checkResultPlace}가 본다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1241, docs/chromite/swing-data-transfer.md "저장된 쿼리가 읽는 DB")
 */
public final class SavedTransferQuery extends SQLQueryDataContainer {

    private static final Log log = Log.getLog(SavedTransferQuery.class);

    private final SessionPlace place;

    SavedTransferQuery(
        @NotNull DBPContextProvider contextProvider,
        @NotNull SQLQuery query,
        @NotNull SQLScriptContext scriptContext,
        @NotNull SessionPlace place
    ) {
        super(contextProvider, query, scriptContext, log);
        this.place = place;
    }

    /**
     * Opens a session of its own where the query reads. The caller closes it.
     */
    @NotNull
    public DBCExecutionContext openSession(@NotNull DBRProgressMonitor monitor, @NotNull String purpose) throws DBException {
        DBPDataSource dataSource = getMainSession().getDataSource();
        DBCExecutionContext context = dataSource.getDefaultInstance().openIsolatedContext(monitor, purpose, null);
        try {
            place.withStart(dataSource.getContainer()).apply(monitor, context);
        } catch (Throwable e) {
            context.close();
            throw e;
        }
        return context;
    }

    public boolean isMainSessionInPlace(@NotNull DBRProgressMonitor monitor) throws DBException {
        return place.findMismatch(monitor, getMainSession()) == null;
    }

    @NotNull
    private DBCExecutionContext getMainSession() throws DBException {
        DBCExecutionContext context = getExecutionContext();
        if (context == null) {
            throw new DBException("The connection of the query is closed");
        }
        return context;
    }

    /**
     * @throws DBException the main session is in another database or schema: the query would read the tables of the same name there
     */
    void checkMainSession(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBCExecutionContext context = getMainSession();
        SessionPlace.Mismatch mismatch = place.findMismatch(monitor, context);
        if (mismatch == null) {
            return;
        }
        String connection = context.getDataSource().getContainer().getName();
        String actual = mismatch.actual().getDisplayName();
        if (mismatch.start() == null) {
            throw new DBException(NLS.bind(mismatch.actual().schema() == null ? DTMessages.database_transfer_producer_choose_database
                : DTMessages.database_transfer_producer_choose_schema, connection, actual));
        }
        throw new DBException(NLS.bind(DTMessages.database_transfer_producer_other_place,
            new Object[]{connection, actual.isEmpty() ? DTMessages.sql_script_task_no_database : actual, mismatch.start().getDisplayName()}));
    }
}
