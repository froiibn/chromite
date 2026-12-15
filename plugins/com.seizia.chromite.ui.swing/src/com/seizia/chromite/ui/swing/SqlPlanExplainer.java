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

import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.plan.PostgreQueryPlaner;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.plan.DBCPlan;
import com.seizia.chromite.model.exec.plan.DBCQueryPlanner;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerConfiguration;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.utils.PrefUtils;

import javax.swing.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Makes the estimated plans of statements with the connection's {@link DBCQueryPlanner}, in a job.
 *
 * 설계: SWT의 {@code ExplainPlanViewer.ExplainPlanService.evaluate}와 같은 순서다. 문장마다 실행 문맥에서 UTIL 세션을 열고
 * {@link DBExecUtils#tryExecuteRecover}(끊긴 연결 다시 잇기) 안에서 {@code planQueryExecution}을 부른다. 계획기 설정 대화상자
 * ({@code DBEObjectConfigurator}, SWT UI 플러그인에만 있음)는 쓰지 않는다. PostgreSQL은 SWT 설정 대화상자
 * ({@code PostgreExplainPlanConfigurator})의 옵션 가운데 문장을 실행하지 않는 것({@link PlanOption})만 계획 탭의 Options 메뉴로 고르고,
 * 그 값을 계획기 설정에 넣는다. 문장을 실행하는 ANALYZE와 ANALYZE가 있어야 하는 WAL·TIMING은 두지 않는다(2026-11-08 사용자 결정:
 * 예상 계획은 문장을 실행하지 않는다). 옵션은 서버가 ANALYZE 없이 받는 버전에서만 보인다({@link #getOptions}).
 * 실제 계획은 계획기로 구하지 않는다: 실행하면서 받는다({@code SQLActualPlanProvider}, {@link SqlEditorPanel}).
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-08 계획기의 ANALYZE로 문장을 다시 실행하는 실제 계획(PostgreSQL)을 지움: 사용자 결정으로 실제 계획은 문장을 한 번만 실행하는
 *   연결에서만 보인다 (docs/chromite/swing-sql-editor-plus.md "실제 계획 토글을 Altibase·Oracle로")
 * - 2026-12-15 PostgreSQL 예상 계획의 EXPLAIN 옵션 VERBOSE·COSTS·SETTINGS·SUMMARY·BUFFERS({@link PlanOption}, 앱 변경 380,
 *   docs/chromite/swing-sql-editor-plus.md "PostgreSQL 예상 계획 옵션")
 */
final class SqlPlanExplainer {

    private static final Log log = Log.getLog(SqlPlanExplainer.class);

    /**
     * The PostgreSQL EXPLAIN options of an estimated plan: none of them executes the statement. Each is offered from the
     * server version that accepts it without ANALYZE (PostgreSQL documentation of EXPLAIN; BUFFERS needed ANALYZE before 13).
     * The choice is a user preference ({@link #getPreferenceKey}); the defaults are the server's, so they add nothing to
     * the EXPLAIN.
     */
    enum PlanOption {
        VERBOSE(PostgreQueryPlaner.PARAM_VERBOSE, 9, false),
        COSTS(PostgreQueryPlaner.PARAM_COSTS, 9, true),
        SETTINGS(PostgreQueryPlaner.PARAM_SETTINGS, 12, false),
        SUMMARY(PostgreQueryPlaner.PARAM_SUMMARY, 10, false),
        BUFFERS(PostgreQueryPlaner.PARAM_BUFFERS, 13, false);

        @NotNull
        private final String parameter;
        private final int sinceVersion;
        private final boolean defaultValue;

        PlanOption(@NotNull String parameter, int sinceVersion, boolean defaultValue) {
            this.parameter = parameter;
            this.sinceVersion = sinceVersion;
            this.defaultValue = defaultValue;
        }

        /**
         * The option's keyword in the EXPLAIN (shown as is: it is SQL).
         */
        @NotNull
        String getKeyword() {
            return parameter;
        }

        @NotNull
        private String getPreferenceKey() {
            return "plan.postgresql." + name().toLowerCase(Locale.ENGLISH); //$NON-NLS-1$
        }

        boolean isSelected() {
            return getPreferences().getBoolean(getPreferenceKey());
        }

        void setSelected(boolean selected) {
            DBPPreferenceStore preferences = getPreferences();
            preferences.setValue(getPreferenceKey(), selected);
            PrefUtils.savePreferenceStore(preferences);
        }

        /**
         * The store with the option's default: a value equal to the default is not kept, so without it a COSTS turned
         * off read as unset.
         */
        @NotNull
        private DBPPreferenceStore getPreferences() {
            DBPPreferenceStore preferences = ChromiteSwingActivator.getInstance().getPreferences();
            preferences.setDefault(getPreferenceKey(), defaultValue);
            return preferences;
        }
    }

    private SqlPlanExplainer() {
    }

    /**
     * The EXPLAIN options the connection's server accepts in an estimated plan; empty for other databases, for PostgreSQL
     * servers that take only the old EXPLAIN syntax (no options list) and for forks without XML plans.
     */
    @NotNull
    static List<PlanOption> getOptions(@Nullable DBPDataSource dataSource) {
        if (!(dataSource instanceof PostgreDataSource postgre) || !postgre.getServerType().supportsExplainPlanXML()) {
            return List.of();
        }
        List<PlanOption> options = new ArrayList<>();
        for (PlanOption option : PlanOption.values()) {
            if (postgre.isServerVersionAtLeast(option.sinceVersion, 0)) {
                options.add(option);
            }
        }
        return options;
    }

    /**
     * Explains the queries one by one; each plan (or error) is passed to {@code consumer} in the EDT, then {@code done}.
     */
    static void explain(
        @NotNull DBCExecutionContext context,
        @NotNull DBCQueryPlanner planner,
        @NotNull List<SQLQuery> queries,
        @NotNull Consumer<ExecutionPlanView.Entry> consumer,
        @NotNull Runnable done
    ) {
        new AbstractJob("Estimated execution plan") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    for (SQLQuery query : queries) {
                        if (monitor.isCanceled()) {
                            break;
                        }
                        ExecutionPlanView.Entry entry = explain(monitor, context, planner, query.getText());
                        SwingUtilities.invokeLater(() -> consumer.accept(entry));
                    }
                } finally {
                    SwingUtilities.invokeLater(done);
                }
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    @NotNull
    private static ExecutionPlanView.Entry explain(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull DBCQueryPlanner planner,
        @NotNull String query
    ) {
        DBCQueryPlannerConfiguration configuration = new DBCQueryPlannerConfiguration();
        for (PlanOption option : getOptions(planner.getDataSource())) {
            configuration.getParameters().put(option.parameter, option.isSelected());
        }
        DBCPlan[] plan = new DBCPlan[1];
        try {
            DBPDataSource dataSource = context.getDataSource();
            DBExecUtils.tryExecuteRecover(monitor, dataSource, param -> {
                try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Explain query")) {
                    plan[0] = planner.planQueryExecution(session, query, configuration);
                }
            });
        } catch (Throwable e) {
            log.debug("Can't explain query", e);
            return new ExecutionPlanView.Entry(query, null, ErrorText.describe(e), false);
        }
        if (plan[0] == null) {
            // tryExecuteRecover returns without an error when it was interrupted
            return new ExecutionPlanView.Entry(query, null, EditorMessages.editor_plan_canceled, false);
        }
        return new ExecutionPlanView.Entry(query, plan[0], null, false);
    }

    /**
     * The planner of a connected data source, or null when it has none.
     */
    @Nullable
    static DBCQueryPlanner getPlanner(@Nullable DBPDataSource dataSource) {
        return dataSource == null ? null : DBUtils.getAdapter(DBCQueryPlanner.class, dataSource);
    }
}
