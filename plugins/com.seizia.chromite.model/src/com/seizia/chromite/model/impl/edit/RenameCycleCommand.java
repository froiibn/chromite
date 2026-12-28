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
package com.seizia.chromite.model.impl.edit;

import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandRename;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Renames of objects that take each other's names (a to b, b to a). None of them can be the first, so one object has a temporary
 * name in between.
 *
 * 설계: 한 명령이라, DDL을 되돌리는 서버(PostgreSQL, SQL Server, SQLite)에서는 모두 되거나 하나도 되지 않는다. 문장마다 커밋되는 서버(MySQL, MariaDB,
 * Oracle)에서 중간에 멈추면 실행한 만큼 모델의 이름을 바꾼다({@link #applyToModel}). 그러면 남은 이름 바꾸기가 서버의 지금 이름(임시 이름도)에서
 * 이어진다. 임시 이름은 한 번 고르면 바꾸지 않는다: 미리 보기에서 본 문장이 실행한 문장이다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1127·1080, docs/chromite/swing-table-designer.md "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 */
final class RenameCycleCommand extends DBECommandAbstract<DBPObject> {

    private static final String TEMPORARY_NAME = "chromite_tmp_"; //$NON-NLS-1$

    private record Step(@NotNull DBECommandRename rename, @NotNull String newName, @NotNull List<DBEPersistAction> actions) {
    }

    // Each takes the name of the next one, the last one that of the first
    private final List<DBECommandRename> renames;
    private final Predicate<String> reservedNames;
    @Nullable
    private String temporaryName;
    private final List<Step> steps = new ArrayList<>();

    /**
     * @param reservedNames whether an object gets this name in the same save
     */
    RenameCycleCommand(@NotNull List<DBECommandRename> renames, @NotNull Predicate<String> reservedNames) {
        super(((DBECommand<?>) renames.getFirst()).getObject(), ((DBECommand<?>) renames.getFirst()).getTitle());
        this.renames = renames;
        this.reservedNames = reservedNames;
    }

    @NotNull
    List<DBECommandRename> getRenames() {
        return renames;
    }

    @NotNull
    private String getTemporaryName() {
        if (temporaryName == null) {
            int number = 1;
            String name;
            do {
                name = SQLUtils.getDialectFromObject(getObject()).storesUnquotedCase().transform(TEMPORARY_NAME + number++);
            } while (isUsed(name) || reservedNames.test(name));
            temporaryName = name;
        }
        return temporaryName;
    }

    private boolean isUsed(@NotNull String name) {
        return renames.getFirst().getSiblingNames().stream().anyMatch(name::equalsIgnoreCase);
    }

    @Override
    public void validateCommand(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (isUsed(getTemporaryName())) {
            throw new DBException(NLS.bind(ModelMessages.error_save_temporary_name, getTemporaryName()));
        }
    }

    @NotNull
    @Override
    public DBEPersistAction[] getPersistActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull Map<String, Object> options
    ) throws DBException {
        steps.clear();
        DBECommandRename first = renames.getFirst();
        addStep(monitor, executionContext, options, first, getName(first), getTemporaryName());
        for (int i = renames.size() - 1; i > 0; i--) {
            DBECommandRename rename = renames.get(i);
            addStep(monitor, executionContext, options, rename, getName(rename), rename.getNewName());
        }
        addStep(monitor, executionContext, options, first, getTemporaryName(), first.getNewName());
        return steps.stream().flatMap(step -> step.actions().stream()).toArray(DBEPersistAction[]::new);
    }

    private void addStep(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull Map<String, Object> options,
        @NotNull DBECommandRename rename,
        @NotNull String oldName,
        @NotNull String newName
    ) throws DBException {
        steps.add(new Step(rename, newName, List.of(rename.getRenameActions(monitor, executionContext, options, oldName, newName))));
    }

    @NotNull
    private static String getName(@NotNull DBECommandRename rename) {
        return ((DBSObject) ((DBECommand<?>) rename).getObject()).getName();
    }

    /**
     * Gives the objects the names that the applied statements gave them.
     */
    void applyToModel(@NotNull Collection<DBEPersistAction> applied) {
        for (Step step : steps) {
            if (!applied.containsAll(step.actions().stream()
                .filter(action -> action.getType() == DBEPersistAction.ActionType.NORMAL).toList())) {
                return;
            }
            step.rename().setNameInModel(step.newName());
        }
    }

    @Override
    public void updateModel() {
        for (Step step : steps) {
            step.rename().setNameInModel(step.newName());
        }
    }

    @Override
    public String toString() {
        return "CMD:RenameCycle:" + renames;
    }
}
