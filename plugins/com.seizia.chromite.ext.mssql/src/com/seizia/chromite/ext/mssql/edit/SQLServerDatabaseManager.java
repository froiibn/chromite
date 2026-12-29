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
package com.seizia.chromite.ext.mssql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.mssql.model.SQLServerDatabase;
import com.seizia.chromite.ext.mssql.model.SQLServerObjectClass;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.*;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * SQL Server 데이터베이스의 만들기, 이름 바꾸기, 설명, 삭제.
 *
 * 설계: "기존 연결 닫기"를 켠 삭제는 {@code SET SINGLE_USER}를 준비 문장으로, 전의 접근 모드로 되돌리는 문장을 마무리 문장으로 둔다.
 * 마무리 문장은 삭제가 실패하거나 취소돼도 실행되므로, 남은 데이터베이스가 다른 사용자에게 막히지 않는다. 이 문장들은 트랜잭션 안에서
 * 거절되므로(226) 삭제는 자동 커밋으로 저장한다. 수동 커밋으로는 접근 모드를 읽는 SELECT가 암시적 트랜잭션을 연다.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 실패하거나 취소된 삭제 뒤 접근 모드를 되돌림. 전에는 SINGLE_USER로 남았다
 *   (작업 851, docs/chromite/swing-backup-restore.md "끝내지 못한 복원")
 * - 2026-12-27 Chromite: 이름을 바꾼 뒤 세션의 현재 데이터베이스를 다시 읽음 (작업 855, docs/chromite/model-fixes.md
 *   "이름을 바꾼 현재 데이터베이스")
 * - 2026-12-27 Chromite: 복원 중(RESTORING)인 데이터베이스는 접근 모드를 바꾸지 않고 삭제함. 그 상태에서는 ALTER가 거절되어(5052)
 *   "기존 연결 닫기"를 켜면 삭제할 수 없었다 (작업 851, docs/chromite/swing-backup-restore.md "끝내지 못한 복원")
 * - 2026-12-29 Chromite: 이름을 바꿀 때 옛 이름을 서버의 이름으로 쌈. 따옴표로 싸인 것처럼 보이는 이름은 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class SQLServerDatabaseManager extends SQLObjectEditor<SQLServerDatabase, SQLServerDataSource> implements DBEObjectRenamer<SQLServerDatabase> {

    private static final Log log = Log.getLog(SQLServerDatabaseManager.class);

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return true;
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull SQLServerDatabase object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected SQLServerDatabase createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        return new SQLServerDatabase((SQLServerDataSource) container);
    }

    @Override
    protected void addObjectCreateActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectCreateCommand command, @NotNull Map<String, Object> options) throws DBException {
        actions.add(new SQLDatabasePersistAction(
                "Create database",
                "CREATE DATABASE " + DBUtils.getQuotedIdentifier(command.getObject()) + ";"
        ));
    }

    @Override
    public void deleteObject(
        @NotNull DBECommandContext commandContext,
        @NotNull SQLServerDatabase object,
        @NotNull Map<String, Object> options
    ) {
        commandContext.addCommand(new ObjectDeleteCommand(object, ModelMessages.model_jdbc_delete_object) {
            @Override
            public void validateCommand(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> commandOptions) {
                // The server refuses ALTER DATABASE and DROP DATABASE in a transaction (error 226)
                commandOptions.put(DBECommandContext.OPTION_AVOID_TRANSACTIONS, true);
            }
        }, new DeleteObjectReflector<>(this), true);
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) {
        final SQLServerDatabase database = command.getObject();
        final String name = DBUtils.getQuotedIdentifier(database);
        final String userAccess = CommonUtils.getOption(options, DBEObjectManager.OPTION_CLOSE_EXISTING_CONNECTIONS)
            ? readUserAccess(monitor, executionContext, database) : null;
        if (userAccess != null) {
            actions.add(new SQLDatabasePersistAction(
                "Drop database connections",
                "ALTER DATABASE " + name + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE;",
                DBEPersistAction.ActionType.INITIALIZER
            ));
        }
        actions.add(new SQLDatabasePersistAction(
                "Drop database",
                "DROP DATABASE " + name + ";"
        ));
        if (userAccess != null) {
            // A drop that failed or was canceled must not leave the database closed to everybody else
            actions.add(new SQLDatabasePersistAction(
                "Restore database access",
                "IF DB_ID(" + SQLUtils.quoteString(database, database.getName()) + ") IS NOT NULL ALTER DATABASE " + name +
                    " SET " + userAccess + ";",
                DBEPersistAction.ActionType.FINALIZER
            ));
        }
    }

    /**
     * The access of the database now: MULTI_USER, RESTRICTED_USER or SINGLE_USER. Null for a database being restored:
     * the server refuses to change its access (error 5052), and nobody can be connected to it.
     */
    @Nullable
    private static String readUserAccess(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull SQLServerDatabase database
    ) {
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.META, "Read database access")) {
            final String access = JDBCUtils.queryString(
                session,
                "SELECT CASE state_desc WHEN 'RESTORING' THEN state_desc ELSE user_access_desc END FROM sys.databases WHERE name = ?",
                database.getName());
            if (!CommonUtils.isEmpty(access)) {
                return "RESTORING".equals(access) ? null : access;
            }
        } catch (SQLException e) {
            log.debug("Can't read the access of the database", e);
        }
        return "MULTI_USER";
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        final SQLServerDataSource source = command.getObject().getDataSource();
        final String oldName = source.getSQLDialect().getQuotedObjectName(command.getOldName());
        final String newName = DBUtils.getQuotedIdentifier(source, command.getNewName());

        actions.add(new SQLDatabasePersistAction(
                "Rename database",
                "ALTER DATABASE " + oldName + " MODIFY NAME = " + newName + ";"
        ) {
            @Override
            public void afterExecute(@NotNull DBCSession session, @Nullable Throwable error) throws DBCException {
                super.afterExecute(session, error);
                final DBCExecutionContextDefaults<?, ?> defaults = session.getExecutionContext().getContextDefaults();
                if (error == null && defaults != null) {
                    // The session may be in the renamed database, and its context knows the database by name. No other
                    // session can be in it: the server renames only a database that nobody else uses
                    DBUtils.refreshContextDefaultsAndReflect(session.getProgressMonitor(), defaults, session.getExecutionContext());
                }
            }
        });
    }

    @Override
    protected void addObjectExtraActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull NestedObjectCommand<SQLServerDatabase, PropertyHandler> command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        // The property is present with a null value when the description is cleared, so the key
        // has to be tested rather than the value - otherwise clearing a description does nothing
        if (!command.hasProperty(DBConstants.PROP_ID_DESCRIPTION)) {
            return;
        }
        final SQLServerDatabase database = command.getObject();
        if (!database.isExtendedPropertyAddressable(executionContext)) {
            throw new DBException("Database description can only be changed from a connection that uses this database");
        }
        final String description = CommonUtils.toString(command.getProperty(DBConstants.PROP_ID_DESCRIPTION), null);
        final boolean commentSet = SQLServerUtils.isCommentSet(
            monitor,
            executionContext,
            database,
            SQLServerObjectClass.DATABASE,
            0,
            0);
        if (CommonUtils.isEmpty(description) && !commentSet) {
            return;
        }
        final StringBuilder sql = new StringBuilder("EXEC ")
            .append(SQLServerUtils.getSystemTableName(
                database,
                CommonUtils.isEmpty(description)
                    ? "sp_dropextendedproperty"
                    : commentSet ? "sp_updateextendedproperty" : "sp_addextendedproperty"))
            .append(" '").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'");
        if (!CommonUtils.isEmpty(description)) {
            sql.append(", ").append(SQLUtils.quoteString(database, description));
        }
        actions.add(new SQLDatabasePersistAction("Set database comment", sql.toString()));
    }

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return DBEObjectMaker.FEATURE_SAVE_IMMEDIATELY | DBEObjectMaker.FEATURE_CLOSE_EXISTING_CONNECTIONS;
    }

    @Override
    public DBSObjectCache<? extends DBSObject, SQLServerDatabase> getObjectsCache(SQLServerDatabase object) {
        return object.getDataSource().getDatabaseCache();
    }
}
