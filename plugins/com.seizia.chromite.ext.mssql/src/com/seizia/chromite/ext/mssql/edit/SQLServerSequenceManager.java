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
import com.seizia.chromite.ext.mssql.model.SQLServerSchema;
import com.seizia.chromite.ext.mssql.model.SQLServerSequence;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCFeatureNotSupportedException;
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
 * ALTER SEQUENCE와 DROP SEQUENCE는 DB 이름을 앞에 받지 않으므로(Msg 166) 스키마 이름까지만 쓰고, 다른 관리자처럼 시퀀스의 DB로
 * 갔다가 돌아오는 {@code USE} 쌍을 둔다. 새 시퀀스는 폴더의 New Sequence…가 쿼리 창에 여는
 * CREATE 틀이 맡으므로 여기서는 만들지 않는다(동의어 관리자와 같음).
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 400 P16, docs/chromite/swing-object-properties.md "SQL Server·MariaDB 시퀀스")
 */
public class SQLServerSequenceManager extends SQLServerObjectManager<SQLServerSequence, SQLServerSchema> {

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
        SQLServerSequence sequence = command.getObject();
        StringBuilder clauses = new StringBuilder();
        if (command.hasProperty("startValue") && sequence.getStartValue() != null) {
            // The only clause that sets the start value; it restarts the sequence there
            clauses.append(" RESTART WITH ").append(toText(sequence.getStartValue()));
        }
        if (command.hasProperty("incrementBy") && sequence.getIncrementBy() != null) {
            clauses.append(" INCREMENT BY ").append(toText(sequence.getIncrementBy()));
        }
        if (command.hasProperty("minValue")) {
            clauses.append(sequence.getMinValue() == null ? " NO MINVALUE" : " MINVALUE " + toText(sequence.getMinValue()));
        }
        if (command.hasProperty("maxValue")) {
            clauses.append(sequence.getMaxValue() == null ? " NO MAXVALUE" : " MAXVALUE " + toText(sequence.getMaxValue()));
        }
        if (command.hasProperty("cycle")) {
            clauses.append(sequence.isCycle() ? " CYCLE" : " NO CYCLE");
        }
        if (command.hasProperty("cacheSize")) {
            Number cacheSize = sequence.getCacheSize();
            if (cacheSize == null) {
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
        actions.add(new SQLDatabasePersistAction("Alter sequence", "ALTER SEQUENCE " + sequence.getSchemaQualifiedName() + clauses)); //$NON-NLS-2$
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
        actions.add(new SQLDatabasePersistAction("Drop sequence", "DROP SEQUENCE " + sequence.getSchemaQualifiedName())); //$NON-NLS-2$
        addDatabaseSwitchAction2(executionContext, actions, sequence.getSchema().getDatabase(), options);
    }

    /**
     * A number as the statement takes it: no exponent (the grid's editor gives a BigDecimal).
     */
    @NotNull
    private static String toText(@NotNull Number value) {
        return value instanceof BigDecimal decimal ? decimal.toPlainString() : value.toString();
    }
}
