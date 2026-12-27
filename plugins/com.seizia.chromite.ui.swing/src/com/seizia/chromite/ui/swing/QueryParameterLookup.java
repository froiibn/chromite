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
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.ui.swing.internal.ErrorMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Reads the list of a lookup parameter in the background (connects if needed).
 *
 * 설계:
 * <ul>
 *     <li>조회 쿼리는 사용자가 쓴 아무 문장이나 될 수 있어 쿼리 창이 쓰는 세션에서 돌리지 않는다. 예약 실행처럼 자기 세션을 열고 닫는다. 그래서
 *     실패해도 사용자의 트랜잭션을 못 쓰게 만들지 않고, 오래 걸려도 쿼리 창을 기다리게 하지 않으며, 실행할 DB/스키마로 옮겨도({@link QueryDefaults})
 *     다른 창이 옮겨지지 않는다. 연결이 수동 커밋이면 닫을 때 롤백되므로 목록 읽기가 바꾼 것은 남지 않는다.</li>
 *     <li>세션이 하나인 연결("단일 연결")과 내장 DB(메모리 DB는 두 번째 세션이 다른 DB다)는 주 세션에서 읽는다. 자동 커밋이고 열린 트랜잭션이
 *     없을 때만 읽고, 그 세션을 다른 DB로 옮기지 않는다. 아니면 읽지 않고 까닭을 돌려준다(값은 입력할 수 있다).</li>
 *     <li>행 수 제한은 문장에 건다. 읽는 쪽에서만 멈추면 드라이버가 결과 전체를 메모리에 받을 수 있다(PostgreSQL 600만 행에 580 MB).</li>
 *     <li>폼이 닫히면 취소된다({@link #cancel}). 연결 실패는 대화상자로 보이지 않고 다른 실패처럼 돌려준다. 폼을 닫은 뒤에 대화상자가 뜨지 않게
 *     하기 위해서다. 실행은 그 연결로 다시 연결하며 평소의 대화상자를 보인다.</li>
 *     <li>읽기 전용 연결이면 쿼리 창과 같은 판단({@link SqlExecutionSafety#checkReadOnly})을 먼저 거친다. 쓰기 전에 연결 이름을 입력하게 하는 연결
 *     유형이면 쓰는 조회 쿼리도 보내기 전에 묻는다(docs/chromite/production-protection.md).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: {@link QueryParameterForm}에서 떼어 내고 주 세션 대신 자기 세션에서 읽음, 행 수 제한, 취소, 실행할 DB/스키마
 *   (앱 변경 728, docs/chromite/swing-query-library.md "조회 목록 읽기")
 * - 2026-12-26 연결 유형의 쓰기 허용 시간 밖이면 쓰는 조회 쿼리를 보내지 않음. 질문이 열려 있는 동안 시간이 끝날 수 있어 답을 받은 뒤에 다시 봄
 *   (작업 722, docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 세션이 하나인 연결에서 사용자가 자동 커밋에서 BEGIN으로 연 트랜잭션도 열린 트랜잭션으로 봄: 실패한 조회 쿼리가 그것을 중단시켰다
 *   (작업 759, docs/chromite/transactions.md "앱이 보낸 문장의 실패")
 * - 2026-12-27 조회 쿼리에서 CR로 끝낸 줄 주석이 뒤의 글을 삼키지 않게 함 (작업 860,
 *   docs/chromite/model-fixes.md "원문을 보내는 길의 홀로 있는 CR")
 */
final class QueryParameterLookup extends AbstractJob {

    private static final Log log = Log.getLog(QueryParameterLookup.class);
    private static final int MAX_VALUES = 1000;

    /**
     * A row of a lookup list. Not a record: two equal rows are two list items, else the arrow keys would stop at the first.
     */
    static final class Value {
        private final String value;
        @Nullable
        private final String name;

        private Value(@NotNull String value, @Nullable String name) {
            this.value = value;
            this.name = name;
        }

        @NotNull
        String getValue() {
            return value;
        }

        @Nullable
        String getName() {
            return name;
        }

        /**
         * The text that the combo box writes into its field.
         */
        @Override
        public String toString() {
            return value;
        }
    }

    private final Component parent;
    private final DBPDataSourceContainer container;
    @Nullable
    private final SqlEditorPanel.DefaultObjectNames defaults;
    private String sql;
    private final BiConsumer<List<Value>, String> reader;

    /**
     * @param parent   the form that shows the list, for the question before a write
     * @param defaults the database/schema to read in, or null for the connection's
     * @param reader   called in the EDT with the values and the error (null if they were read), unless canceled
     */
    QueryParameterLookup(
        @NotNull Component parent,
        @NotNull DBPDataSourceContainer container,
        @Nullable SqlEditorPanel.DefaultObjectNames defaults,
        @NotNull String sql,
        @NotNull BiConsumer<List<Value>, String> reader
    ) {
        super("Read parameter values");
        this.parent = parent;
        this.container = container;
        this.defaults = defaults;
        this.sql = sql;
        this.reader = reader;
    }

    @NotNull
    @Override
    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
        List<Value> values = new ArrayList<>();
        String error = null;
        try {
            DBPDataSource dataSource = connect(monitor);
            sql = SQLScriptParser.fixLineFeeds(dataSource, sql);
            checkReadOnly(dataSource);
            if (!monitor.isCanceled() && !confirmWrite(dataSource)) {
                throw new DBException(ErrorMessages.error_canceled);
            }
            // The write hours may have ended while the question was open
            checkReadOnly(dataSource);
            if (container.isForceUseSingleConnection() || container.getDriver().isEmbedded()) {
                read(monitor, getSharedContext(dataSource), values);
            } else if (!monitor.isCanceled()) {
                DBCExecutionContext context = dataSource.getDefaultInstance().openIsolatedContext(monitor, "Chromite parameter values", null);
                try {
                    if (defaults != null) {
                        QueryDefaults.apply(monitor, context, defaults.catalog(), defaults.schema());
                    }
                    read(monitor, context, values);
                } finally {
                    context.close();
                }
            }
        } catch (Throwable e) {
            log.debug("Lookup query failed", e);
            error = ErrorText.describeLine(e);
        }
        if (monitor.isCanceled()) {
            return Status.CANCEL_STATUS;
        }
        String finalError = error;
        SwingUtilities.invokeLater(() -> reader.accept(values, finalError));
        return Status.OK_STATUS;
    }

    @NotNull
    private DBPDataSource connect(@NotNull DBRProgressMonitor monitor) throws DBException {
        IStatus[] status = {null};
        if (!container.isConnected()) {
            // The listener gets the error instead of the connect error dialog
            DBUtils.initDataSource(monitor, container, result -> status[0] = result);
        }
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null || !container.isConnected()) {
            throw new DBException(status[0] != null && status[0].getSeverity() == IStatus.ERROR
                ? ErrorText.describe(status[0]) : ToolsMessages.library_not_connected);
        }
        return dataSource;
    }

    private void checkReadOnly(@NotNull DBPDataSource dataSource) throws DBException {
        String refusal = SqlExecutionSafety.checkReadOnly(dataSource, SQLScriptParser.parseScript(dataSource, sql));
        if (refusal != null) {
            throw new DBException(refusal);
        }
    }

    /**
     * A lookup query not proven to only read is asked about as in the query window when the connection type wants the
     * connection's name typed before writes.
     */
    private boolean confirmWrite(@NotNull DBPDataSource dataSource) {
        return !ConnectionNameRow.isRequired(container)
            || SQLSemanticProcessor.isSelectQuery(dataSource.getSQLDialect(), sql)
            || SqlExecutionSafety.confirmStatement(parent, new SQLQuery(dataSource, sql), false, container) == SqlConfirmDialog.Choice.EXECUTE;
    }

    /**
     * The main session of a connection that has no other one.
     *
     * @throws DBException it can't be used without touching the user's work
     */
    @NotNull
    private DBCExecutionContext getSharedContext(@NotNull DBPDataSource dataSource) throws DBException {
        DBCExecutionContext context = DBUtils.getDefaultContext(dataSource.getDefaultInstance(), false);
        if (context == null) {
            throw new DBException(ToolsMessages.library_not_connected);
        }
        DBCTransactionManager transactions = DBUtils.getTransactionManager(context);
        if (transactions != null && !transactions.isAutoCommit() || QMUtils.isTransactionActive(context)
            || QMUtils.isAutoCommitTransactionOpen(context)) {
            throw new DBException(ToolsMessages.param_dialog_error_shared_transaction);
        }
        DBCExecutionContextDefaults<?, ?> current = context.getContextDefaults();
        if (defaults != null && current != null
            && !(isIn(defaults.catalog(), current.getDefaultCatalog()) && isIn(defaults.schema(), current.getDefaultSchema()))) {
            throw new DBException(NLS.bind(ToolsMessages.param_dialog_error_shared_database, defaults.label()));
        }
        return context;
    }

    private static boolean isIn(@Nullable String name, @Nullable DBSObject current) {
        return name == null || current != null && name.equalsIgnoreCase(current.getName());
    }

    private void read(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, @NotNull List<Value> values) throws DBException {
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Read parameter values");
             DBCStatement statement = session.prepareStatement(DBCStatementType.QUERY, sql, false, false, false)) {
            statement.setLimit(0, MAX_VALUES);
            if (!statement.executeStatement()) {
                return;
            }
            try (DBCResultSet resultSet = statement.openResultSet()) {
                boolean named = resultSet != null && resultSet.getMeta().getAttributes().size() > 1;
                while (resultSet != null && values.size() < MAX_VALUES && resultSet.nextRow()) {
                    String value = CommonUtils.toString(resultSet.getAttributeValue(0));
                    // One line in the list and beside the field
                    String name = named ? CommonUtils.toString(resultSet.getAttributeValue(1)).replaceAll("\\s+", " ").trim() : null; //$NON-NLS-1$ //$NON-NLS-2$
                    values.add(new Value(value, CommonUtils.nullIfEmpty(name)));
                }
            }
        }
    }
}
