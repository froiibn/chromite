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
package com.seizia.chromite.ext.altibase.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.altibase.model.AltibaseSchema;
import com.seizia.chromite.ext.altibase.model.AltibaseSequence;
import com.seizia.chromite.ext.generic.edit.GenericSequenceManager;
import com.seizia.chromite.ext.generic.model.GenericSequence;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * Creates, alters and drops the sequences of Altibase-family servers.
 *
 * 설계: 만들기 문장은 이 관리자와 {@link AltibaseSequence#buildStatement}가 가지고 있다. 부모 {@link GenericSequenceManager}는 문법을 모르는
 * 범용 드라이버를 위해 만들기를 거절하므로, 이 계열의 스키마에서는 만들 수 있다고 다시 답한다. 화면은 이 답을 보고 만들기 명령을 준다
 * (Object Explorer의 New Sequence…). 이 답이 없던 때는 SWT의 시퀀스 구성기({@code AltibaseSequenceConfigurator})도 메뉴에 나오지 않았다.
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: {@link #canCreateObject}: 이 계열의 스키마에서 만들 수 있음 (앱 변경 357, docs/chromite/swing-create-objects.md)
 */
public class AltibaseSequenceManager extends GenericSequenceManager {

    @Override
    public long getMakerOptions(@NotNull DBPDataSource dataSource) {
        return FEATURE_EDITOR_ON_CREATE;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return container instanceof AltibaseSchema;
    }

    @Override
    public boolean canEditObject(@NotNull GenericSequence object) {
        return true;
    }

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) {
        actions.add(new SQLDatabasePersistAction("Create sequence", 
                        ((AltibaseSequence) (command.getObject())).buildStatement(false)));
    }

    @Override
    protected AltibaseSequence createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object from,
        @NotNull Map<String, Object> options
    ) {
        return new AltibaseSequence((GenericStructContainer) container, getBaseObjectName());
    }
    
    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) {
        actionList.add(new SQLDatabasePersistAction("Alter sequence", 
                        ((AltibaseSequence) (command.getObject())).buildStatement(true)));
    }
    
    @Override
    protected void validateObjectProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (CommonUtils.isEmpty(command.getObject().getName())) {
            throw new DBException("Sequence name cannot be empty");
        }
    }
}
