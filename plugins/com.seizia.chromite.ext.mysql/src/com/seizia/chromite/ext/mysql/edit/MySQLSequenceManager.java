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
import com.seizia.chromite.Log;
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
import com.seizia.chromite.model.exec.DBCSession;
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
 * 시퀀스를 다시 만들었다(바꾼 값이 빠지고 시퀀스가 처음부터 다시 시작). ALTER가 성공하면 같은 세션에서 시퀀스 값을 다시 읽어 화면이 서버 값을 보인다.
 * 실패하면 읽지 않아, 변경이 옛 값으로 되돌려진다.
 * 정의 글의 변경은 그 글 하나만 실행한다. 시퀀스 이름에 DB가 붙어 있어({@link MySQLSequence#qualifySequenceName}, 서버의 SHOW CREATE SEQUENCE
 * 글에는 DB가 없어 모델이 붙임) {@code USE}가 필요 없다. 전에는 실행 문맥의 기본 DB가 다르면 {@code USE <시퀀스 DB>} … {@code USE <기본 DB>}로
 * 감쌌고, 가운데 문장이 실패하면 돌아오는 {@code USE}가 실행되지 않아 세션이 시퀀스의 DB에 남았다(기존 세션의 DB를 옮기지 않는 규칙).
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 속성 변경은 ALTER SEQUENCE (앱 변경 400 P16, docs/chromite/swing-object-properties.md "SQL Server·MariaDB 시퀀스")
 * - 2026-12-15 Chromite: 절을 객체가 아닌 명령의 값으로 만듦. 미리 보기 뒤 실행 때 문장을 다시 만들므로, 그 사이 다시 읽힌 객체 값이 들어갈 수 있었다(앱 변경 400 검토).
 *   성공한 ALTER SEQUENCE 뒤 같은 세션에서 시퀀스 값을 다시 읽음(SQL Server 관리자와 같음)
 * - 2026-12-20 Chromite: 정의 글 변경에서 {@code USE} 쌍을 빼고 시퀀스 이름에 DB를 붙임(결함 554, docs/chromite/table-ddl-read-errors.md
 *   "MySQL·MariaDB 관리자의 USE 쌍")
 */
public class MySQLSequenceManager extends SQLObjectEditor<MySQLSequence, MySQLCatalog> {

    private static final Log log = Log.getLog(MySQLSequenceManager.class);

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
                actionList.add(new AlterSequenceAction(sequence, sql));
            }
            return;
        }
        // The sequence name carries its database (no USE): an edited text without one gets it as the server's text does
        actionList.add(new SQLDatabasePersistAction("Create Sequence",
            sequence.qualifySequenceName(sequence.getObjectDefinitionText(monitor, options)), true)); //$NON-NLS-1$
    }

    /**
     * ALTER SEQUENCE with the clauses of the changed properties, or null when none of them gives a clause (an empty
     * increment, cache or start value). An empty minimum or maximum is NO MINVALUE / NO MAXVALUE (the server's bound).
     * The values are the command's (what the user entered), not the object's: the statement is built again for the
     * execution after the preview, and a read of the object in between ({@code MySQLSequence#setMinValue}) puts the
     * server's old value there.
     */
    @Nullable
    private static String buildAlterStatement(@NotNull MySQLSequence sequence, @NotNull ObjectChangeCommand command) {
        StringBuilder clauses = new StringBuilder();
        if (command.getProperty("incrementBy") instanceof Number incrementBy) {
            clauses.append(" INCREMENT BY ").append(toText(incrementBy));
        }
        if (command.hasProperty("minValue")) {
            clauses.append(command.getProperty("minValue") instanceof Number minValue ? " MINVALUE " + toText(minValue) : " NO MINVALUE");
        }
        if (command.hasProperty("maxValue")) {
            clauses.append(command.getProperty("maxValue") instanceof Number maxValue ? " MAXVALUE " + toText(maxValue) : " NO MAXVALUE");
        }
        if (command.getProperty("startValue") instanceof Number startValue) {
            // Only the value RESTART without a value goes back to; the next value stays
            clauses.append(" START WITH ").append(toText(startValue));
        }
        if (command.getProperty("cache") instanceof Number cacheSize) {
            clauses.append(" CACHE ").append(toText(cacheSize));
        }
        if (command.hasProperty("cycle")) {
            clauses.append(Boolean.TRUE.equals(command.getProperty("cycle")) ? " CYCLE" : " NOCYCLE");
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

    /**
     * ALTER SEQUENCE that reads the sequence's values again after it succeeds, in the same session. A failed statement
     * reads nothing, so the change is undone to the old values.
     */
    private static class AlterSequenceAction extends SQLDatabasePersistAction {
        private final MySQLSequence sequence;

        AlterSequenceAction(@NotNull MySQLSequence sequence, @NotNull String script) {
            super("Alter Sequence", script); //$NON-NLS-1$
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
