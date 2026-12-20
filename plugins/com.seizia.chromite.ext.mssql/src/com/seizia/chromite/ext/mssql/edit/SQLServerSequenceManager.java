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
package com.seizia.chromite.ext.mssql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.model.SQLServerSchema;
import com.seizia.chromite.ext.mssql.model.SQLServerSequence;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCFeatureNotSupportedException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * SQL Server sequence manager: ALTER SEQUENCE for the changed properties, DROP SEQUENCE.
 *
 * 설계: 모델에 시퀀스 관리자가 없어 속성 편집(Properties 창, Object Details 속성 탭)과 탐색기의 삭제가 SQL Server 시퀀스에서 꺼져 있었다.
 * ALTER는 Oracle 관리자처럼 바뀐 속성의 절만 적는다: 바꾸지 않은 절을 다시 적으면 지금 값과 맞지 않아 실패할 수 있다(Msg 11704).
 * ALTER SEQUENCE와 DROP SEQUENCE는 DB 이름을 앞에 받지 않으므로(Msg 166) 시퀀스의 DDL 이름(스키마까지)을 쓰고, 다른 관리자처럼 시퀀스의 DB로
 * 갔다가 돌아오는 {@code USE} 쌍을 둔다. 새 시퀀스는 폴더의 New Sequence…가 쿼리 창에 여는
 * CREATE 틀이 맡으므로 여기서는 만들지 않는다(동의어 관리자와 같음).
 * 절은 객체가 아니라 명령에 담긴 사용자가 넣은 값으로 만든다: 문장은 미리 보기 때와 실행 때 두 번 만들어지고, 그 사이에 객체 값이 다시 읽힐 수 있다.
 * ALTER가 성공하면 같은 세션에서 시퀀스의 행을 다시 읽어 서버가 정한 값을 보인다({@code SQLServerSequence#readValues}).
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 400 P16, docs/chromite/swing-object-properties.md "SQL Server·MariaDB 시퀀스")
 * - 2026-12-15 절을 명령의 값으로 만듦, 성공한 ALTER 뒤 시퀀스 값을 다시 읽음(앱 변경 400 검토)
 * - 2026-12-20 이름을 시퀀스의 DDL 이름({@code getFullyQualifiedName}의 DDL 문맥, 이제 스키마까지)으로 씀. 같은 이름을 돌려주던 따로 둔 메서드를 지움
 *   (결함 565, docs/chromite/mssql-schema-ddl.md)
 */
public class SQLServerSequenceManager extends SQLServerObjectManager<SQLServerSequence, SQLServerSchema> {

    private static final Log log = Log.getLog(SQLServerSequenceManager.class);

    @Nullable
    @Override
    public DBSObjectCache<SQLServerSchema, SQLServerSequence> getObjectsCache(SQLServerSequence object) {
        return object.getSchema().getSequenceCache();
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return 0;
    }

    @Override
    protected SQLServerSequence createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBCFeatureNotSupportedException {
        throw new DBCFeatureNotSupportedException();
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
    }

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) {
        // The values the user entered (the command's), not the object's: the statement is built again for the execution
        // after the preview, and the object may have been read again in between
        SQLServerSequence sequence = command.getObject();
        StringBuilder clauses = new StringBuilder();
        if (command.getProperty("startValue") instanceof Number startValue) {
            // The only clause that sets the start value; it restarts the sequence there
            clauses.append(" RESTART WITH ").append(toText(startValue));
        }
        if (command.getProperty("incrementBy") instanceof Number incrementBy) {
            clauses.append(" INCREMENT BY ").append(toText(incrementBy));
        }
        if (command.hasProperty("minValue")) {
            clauses.append(command.getProperty("minValue") instanceof Number minValue ? " MINVALUE " + toText(minValue) : " NO MINVALUE");
        }
        if (command.hasProperty("maxValue")) {
            clauses.append(command.getProperty("maxValue") instanceof Number maxValue ? " MAXVALUE " + toText(maxValue) : " NO MAXVALUE");
        }
        if (command.hasProperty("cycle")) {
            clauses.append(Boolean.TRUE.equals(command.getProperty("cycle")) ? " CYCLE" : " NO CYCLE");
        }
        if (command.hasProperty("cacheSize")) {
            if (!(command.getProperty("cacheSize") instanceof Number cacheSize)) {
                clauses.append(" CACHE");
            } else if (cacheSize.longValue() == 0) {
                clauses.append(" NO CACHE");
            } else {
                clauses.append(" CACHE ").append(toText(cacheSize));
            }
        }
        if (clauses.isEmpty()) {
            return;
        }
        addDatabaseSwitchAction1(executionContext, actions, sequence.getSchema().getDatabase());
        actions.add(new AlterSequenceAction(sequence, "ALTER SEQUENCE " + sequence.getFullyQualifiedName(DBPEvaluationContext.DDL) + clauses)); //$NON-NLS-1$
        addDatabaseSwitchAction2(executionContext, actions, sequence.getSchema().getDatabase(), options);
    }

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        SQLServerSequence sequence = command.getObject();
        addDatabaseSwitchAction1(executionContext, actions, sequence.getSchema().getDatabase());
        actions.add(new SQLDatabasePersistAction("Drop sequence", "DROP SEQUENCE " + sequence.getFullyQualifiedName(DBPEvaluationContext.DDL))); //$NON-NLS-2$
        addDatabaseSwitchAction2(executionContext, actions, sequence.getSchema().getDatabase(), options);
    }

    /**
     * ALTER SEQUENCE that reads the sequence's row again when it succeeded, in the same session: the grid shows the
     * values the server set (the type's bound for an emptied minimum or maximum, the current value after RESTART). A
     * failed statement reads nothing, so the change is undone to the old values.
     */
    private static class AlterSequenceAction extends SQLDatabasePersistAction {
        private final SQLServerSequence sequence;

        AlterSequenceAction(@NotNull SQLServerSequence sequence, @NotNull String script) {
            super("Alter sequence", script); //$NON-NLS-1$
            this.sequence = sequence;
        }

        @Override
        public void afterExecute(@NotNull DBCSession session, @Nullable Throwable error) {
            if (error != null) {
                return;
            }
            try {
                sequence.readValues(session);
            } catch (DBException e) {
                // The change is done; only the shown values may be the entered ones until a refresh
                log.debug("Error reading sequence values after ALTER SEQUENCE", e);
            }
        }
    }

    /**
     * A number as the statement takes it: no exponent (the grid's editor gives a BigDecimal).
     */
    @NotNull
    private static String toText(@NotNull Number value) {
        return value instanceof BigDecimal decimal ? decimal.toPlainString() : value.toString();
    }
}
