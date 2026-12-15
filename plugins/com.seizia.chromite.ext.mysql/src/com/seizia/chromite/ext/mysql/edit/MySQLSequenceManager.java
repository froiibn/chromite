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
package com.seizia.chromite.ext.mysql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mysql.model.MySQLCatalog;
import com.seizia.chromite.ext.mysql.model.MySQLExecutionContext;
import com.seizia.chromite.ext.mysql.model.MySQLSequence;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * MariaDB sequence manager
 *
 * 설계: 속성 값의 변경(Properties 창, Object Details 속성 탭)은 바뀐 속성의 절만 적은 ALTER SEQUENCE다(Oracle·SQL Server 관리자와 같음).
 * 정의 글({@code objectDefinitionText})의 변경은 전처럼 CREATE OR REPLACE SEQUENCE다. 전에는 속성 변경도 이 길을 타서, 읽어 둔 정의로
 * 시퀀스를 다시 만들었다(바꾼 값이 빠지고 시퀀스가 처음부터 다시 시작).
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 속성 변경은 ALTER SEQUENCE (앱 변경 400 P16, docs/chromite/swing-object-properties.md "SQL Server·MariaDB 시퀀스")
 */
public class MySQLSequenceManager extends SQLObjectEditor<MySQLSequence, MySQLCatalog> {
    @Override
    protected MySQLSequence createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        return new MySQLSequence((MySQLCatalog) container, "new_sequence", false);
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) throws DBException {
        actions.add(new SQLDatabasePersistAction("Create Sequence", "CREATE SEQUENCE " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL)));
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actionList, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        MySQLSequence sequence = command.getObject();
        if (!command.hasProperty(DBConstants.PARAM_OBJECT_DEFINITION_TEXT)) {
            // Property values (Properties window): ALTER SEQUENCE with the changed clauses only. CREATE OR REPLACE from the
            // definition would restart the sequence and write the definition read before the change.
            String sql = buildAlterStatement(sequence, command);
            if (sql != null) {
                actionList.add(new SQLDatabasePersistAction("Alter Sequence", sql));
            }
            return;
        }
        MySQLCatalog curCatalog = ((MySQLExecutionContext)executionContext).getDefaultCatalog();
        if (curCatalog != sequence.getCatalog()) {
            actionList.add(new SQLDatabasePersistAction("Set current schema ", "USE " + DBUtils.getQuotedIdentifier(sequence.getCatalog()), false)); //$NON-NLS-2$
        }

        actionList.add(new SQLDatabasePersistAction("Create Sequence", sequence.getObjectDefinitionText(monitor, options), true)); //$NON-NLS-2$

        if (curCatalog != null && curCatalog != sequence.getCatalog()) {
            actionList.add(new SQLDatabasePersistAction("Set current schema ", "USE " + DBUtils.getQuotedIdentifier(curCatalog), false)); //$NON-NLS-2$
        }
    }

    /**
     * ALTER SEQUENCE with the clauses of the changed properties, or null when none of them gives a clause (an empty
     * increment, cache or start value). An empty minimum or maximum is NO MINVALUE / NO MAXVALUE (the server's bound).
     */
    @Nullable
    private static String buildAlterStatement(@NotNull MySQLSequence sequence, @NotNull ObjectChangeCommand command) {
        StringBuilder clauses = new StringBuilder();
        if (command.hasProperty("incrementBy") && sequence.getIncrementBy() != null) {
            clauses.append(" INCREMENT BY ").append(toText(sequence.getIncrementBy()));
        }
        if (command.hasProperty("minValue")) {
            clauses.append(sequence.getMinValue() == null ? " NO MINVALUE" : " MINVALUE " + toText(sequence.getMinValue()));
        }
        if (command.hasProperty("maxValue")) {
            clauses.append(sequence.getMaxValue() == null ? " NO MAXVALUE" : " MAXVALUE " + toText(sequence.getMaxValue()));
        }
        if (command.hasProperty("startValue") && sequence.getStartValue() != null) {
            // Only the value RESTART without a value goes back to; the next value stays
            clauses.append(" START WITH ").append(toText(sequence.getStartValue()));
        }
        if (command.hasProperty("cache") && sequence.getCacheSize() != null) {
            clauses.append(" CACHE ").append(toText(sequence.getCacheSize()));
        }
        if (command.hasProperty("cycle")) {
            clauses.append(sequence.isCycle() ? " CYCLE" : " NOCYCLE");
        }
        if (clauses.isEmpty()) {
            return null;
        }
        return "ALTER SEQUENCE " + sequence.getFullyQualifiedName(DBPEvaluationContext.DDL) + clauses;
    }

    /**
     * A number as the statement takes it: no exponent (the grid's editor gives a BigDecimal).
     */
    @NotNull
    private static String toText(@NotNull Number value) {
        return value instanceof BigDecimal decimal ? decimal.toPlainString() : value.toString();
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) throws DBException {
        String sql = "DROP SEQUENCE " + command.getObject().getFullyQualifiedName(DBPEvaluationContext.DDL);
        DBEPersistAction action = new SQLDatabasePersistAction("Drop Sequence", sql);
        actions.add(action);
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, MySQLSequence> getObjectsCache(MySQLSequence object) {
        return object.getCatalog().getSequenceCache();
    }
}
