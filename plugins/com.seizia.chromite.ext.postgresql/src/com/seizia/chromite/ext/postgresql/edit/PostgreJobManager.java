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
package com.seizia.chromite.ext.postgresql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.model.*;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.impl.sql.edit.SQLStructEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Creates, changes and deletes pgAgent jobs (rows of {@code pgagent.pga_job}).
 *
 * 설계(Chromite): 새 작업은 기본 데이터베이스에 pgAgent의 작업 표가 있을 때만 만들 수 있다({@link #canCreateObject}). 메뉴는 UI 스레드에서
 * 묻기 때문에 질의하지 않고, 작업 목록을 읽을 때 본 결과({@code PostgreDatabase.JobCache#isJobTableFound})로 답한다. 그래서 작업 폴더를
 * 한 번 펼친(목록을 읽은) 뒤에 "새 작업"이 보인다.
 *
 * 변경 이력:
 * - 2026-12-06 {@link #canCreateObject}: pgAgent가 없는 데이터베이스에도 "새 작업"이 보여 고르면 42P01로 실패하던 것
 *   (앱 변경 264, docs/chromite/swing-job-schedulers.md "pgAgent 작업 이름 조회")
 * - 2026-12-28 {@link #getServerName}: 이름은 문자열로 쓰므로 친 따옴표도 이름임 (작업 869, docs/chromite/model-fixes.md
 *   "따옴표로 싸인 것처럼 보이는 이름")
 */
public class PostgreJobManager extends SQLStructEditor<PostgreJob, PostgreDataSource> implements DBEObjectRenamer<PostgreJob> {
    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        PostgreJobStep.class,
        PostgreJobSchedule.class);

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return container instanceof PostgreDataSource dataSource && dataSource.getDefaultInstance().jobCache.isJobTableFound()
            && super.canCreateObject(container);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    @Nullable
    @Override
    public DBSObjectCache<? extends DBSObject, PostgreJob> getObjectsCache(PostgreJob object) {
        return object.getDatabase().jobCache;
    }

    @Override
    protected PostgreJob createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        final PostgreDatabase database = ((PostgreDataSource) container).getDefaultInstance();
        final String name = DBUtils.makeNewObjectName(monitor, "Job{0}", database, PostgreJob.class, PostgreDatabase::getJob, context);
        return new PostgreJob(monitor, database, name);
    }

    @Override
    protected void addStructObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull StructCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        final PostgreJob job = command.getObject();
        final StringJoiner values = new StringJoiner(", ", "(", ")");

        values.add(String.valueOf(job.getJobClass().getObjectId()));
        values.add(SQLUtils.quoteString(job.getDataSource(), job.getName()));
        values.add(SQLUtils.quoteString(job.getDataSource(), job.getDescription()));
        values.add(SQLUtils.quoteString(job.getDataSource(), job.getHostAgent()));
        values.add(String.valueOf(job.isEnabled()));

        final List<String> queries = new ArrayList<>();
        final StringBuilder buffer = new StringBuilder();

        queries.add("INSERT INTO pgagent.pga_job(jobjclid, jobname, jobdesc, jobhostagent, jobenabled)\nVALUES " + values + "\nRETURNING jobid");

        for (NestedObjectCommand<?, ?> nestedCommand : getNestedOrderedCommands(command)) {
            if (nestedCommand.getObject() == job) {
                continue;
            }

            final String nestedDeclaration = nestedCommand.getNestedDeclaration(monitor, job, options);

            if (!CommonUtils.isEmpty(nestedDeclaration)) {
                queries.add(nestedDeclaration);
            }
        }

        if (queries.size() > 1) {
            buffer.append("WITH\n\n");

            for (int i = 0; i < queries.size(); i++) {
                buffer.append("job");
                if (i > 0) {
                    buffer.append("_").append(i);
                }
                buffer.append(" AS (\n").append(queries.get(i)).append(")");
                if (i < queries.size() - 1) {
                    buffer.append(",");
                }
                buffer.append("\n\n");
            }

            buffer.append("SELECT jobid FROM job");
        } else {
            buffer.append(queries.get(0));
        }

        actions.add(new SQLDatabasePersistAction("Create job", buffer.toString()) {
            @Override
            public void afterExecute(@NotNull DBCSession session, @Nullable DBCStatement stmt, @Nullable Throwable error) throws DBException {
                if (stmt == null || error != null) {
                    return;
                }
                try (DBCResultSet resultSet = stmt.openResultSet()) {
                    if (resultSet != null && resultSet.nextRow()) {
                        command.getObject().setId(CommonUtils.toLong(resultSet.getAttributeValue(0)));
                    }
                }
            }
        });
    }

    @Override
    protected void addObjectModifyActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectChangeCommand command, @NotNull Map<String, Object> options) throws DBException {
        final PostgreJob job = command.getObject();
        final StringJoiner values = new StringJoiner(",\n\t");

        if (command.getProperty("jobClass") != null) {
            values.add("jobjclid=" + job.getJobClass().getObjectId());
        }

        if (command.hasProperty("description")) {
            values.add("jobdesc=" + SQLUtils.quoteString(job.getDataSource(), CommonUtils.notEmpty(job.getDescription())));
        }

        if (command.hasProperty("hostAgent")) {
            values.add("jobhostagent=" + SQLUtils.quoteString(job.getDataSource(), CommonUtils.notEmpty(job.getHostAgent())));
        }

        if (command.getProperty("enabled") != null) {
            values.add("jobenabled=" + job.isEnabled());
        }

        if (values.length() > 0) {
            actions.add(new SQLDatabasePersistAction(
                "Alter job",
                "UPDATE pgagent.pga_job\nSET\n\t" + values + "\nWHERE jobid=" + job.getObjectId()
            ));
        }
    }

    @Override
    protected void addObjectDeleteActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectDeleteCommand command, @NotNull Map<String, Object> options) throws DBException {
        final PostgreJob job = command.getObject();
        actions.add(new SQLDatabasePersistAction(
            "Delete job",
            "DELETE FROM pgagent.pga_job\nWHERE jobid=" + job.getObjectId()
        ));
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        final PostgreJob job = command.getObject();
        actions.add(new SQLDatabasePersistAction(
            "Rename job",
            "UPDATE pgagent.pga_job\nSET\n\tjobname=" + SQLUtils.quoteString(job.getDataSource(), command.getNewName()) + "\nWHERE jobid=" + job.getObjectId()
        ));
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull PostgreJob object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @NotNull
    @Override
    protected String getServerName(@NotNull PostgreJob object, @NotNull String typedName) {
        return typedName;
    }
}
