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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.tools.sql.SessionPlace;
import com.seizia.chromite.ui.swing.internal.SettingsMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

/**
 * 쿼리에 적힌 DB·스키마(Query Library 머리말)로 세션을 옮기고, 실제로 그곳인지 확인한다. 아니면 아무 문장도 보내지 않게 오류를 낸다.
 *
 * 설계: 옮기기와 확인은 SQL 스크립트 작업과 함께 쓰는 {@link SessionPlace}가 하고, 여기서는 쿼리의 거절 문구를 만든다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: {@code QueryParameterBinder.applyDefaults}에서 옮겨 와 확인을 더함. 전에는 찾지 못한 DB를 조용히 넘겨 쿼리가 세션이
 *   있던 DB에서 실행됐다 (앱 변경 727, docs/chromite/swing-query-library.md "머리말 DB를 쓸 수 없을 때")
 * - 2026-12-26 옮기기와 확인을 {@link SessionPlace}로 옮김 (작업 742)
 */
final class QueryDefaults {

    private static final Log log = Log.getLog(QueryDefaults.class);

    private QueryDefaults() {
    }

    /**
     * Makes the query's database/schema the default of the execution context, as the database combo of a query window does.
     * A window that shares a main context is in that database's main context already on PostgreSQL, and elsewhere in a
     * session of its own ({@code SqlEditorPanel.getRunContext}): the shared session is not moved. Job thread.
     *
     * @throws DBException the session is not in that database/schema: nothing may be sent. It is where it was before.
     */
    static void apply(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @Nullable String database,
        @Nullable String schema
    ) throws DBException {
        try {
            new SessionPlace(database, schema).apply(monitor, context);
        } catch (DBException e) {
            throw refusal(context.getDataSource(), database, e);
        }
    }

    /**
     * The error of a run that is not sent because its database or schema can't be used.
     *
     * @param database the database asked for, or null if only a schema was
     */
    @NotNull
    static DBException refusal(@NotNull DBPDataSource dataSource, @Nullable String database, @NotNull DBException reason) {
        log.debug("Query not run: its database or schema can't be used", reason); //$NON-NLS-1$
        String message = NLS.bind(ToolsMessages.library_run_refused, ErrorText.describe(reason));
        if (database != null && dataSource instanceof PostgreDataSource postgres
            && postgres.getAvailableInstances().stream().noneMatch(instance -> instance.getName().equals(database))
            && !CommonUtils.getBoolean(postgres.getContainer().getConnectionConfiguration()
                .getProviderProperty(PostgreConstants.PROP_SHOW_NON_DEFAULT_DB), false)) {
            // The connection lists its own database only: another one may well exist on the server
            message += "\n" + NLS.bind(ToolsMessages.library_run_refused_hidden, SettingsMessages.postgresql_show_non_default); //$NON-NLS-1$
        }
        return new DBException(message);
    }
}
