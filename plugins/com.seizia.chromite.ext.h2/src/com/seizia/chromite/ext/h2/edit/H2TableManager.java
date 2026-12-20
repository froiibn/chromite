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
package com.seizia.chromite.ext.h2.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.edit.GenericTableManager;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.h2.model.H2Constraint;
import com.seizia.chromite.ext.h2.model.H2MetaModel;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * H2 table manager.
 *
 * 설계: 테이블 DDL은 키·외래 키 제약을 쓰고, 그 제약이 만든 인덱스(기본 키의 {@code PRIMARY_KEY_n}, 고유 제약·외래 키의
 * {@code …_INDEX_n})는 쓰지 않는다. 제약을 만들면 H2가 그 인덱스를 다시 만들기 때문이다. 전에는 인덱스 목록(JDBC {@code getIndexInfo})의
 * 모든 인덱스를 {@code CREATE INDEX}로 써서 빈 DB에서 그 문이 "Index … already exists"(42111)로 실패하거나, H2가 제약의 인덱스에
 * 다른 이름을 준 경우(이름 없는 고유 제약) 같은 열에 인덱스가 하나 더 생겼다. H2의 {@code SCRIPT}도 이 인덱스를 쓰지 않는다.
 * 제약의 인덱스인지는 H2가 인덱스마다 두는 표시로 가린다({@link H2MetaModel#isConstraintIndex}): 이름(Generic 관리자는 제약과 이름이
 * 같은 인덱스만 뺌)이나 열로는 사용자가 만든 같은 열의 인덱스와 가를 수 없다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 제약이 만든 인덱스를 테이블 DDL에서 뺌 (결함 542, docs/chromite/table-ddl-read-errors.md "H2 표의 제약 인덱스")
 */
public class H2TableManager extends GenericTableManager implements DBEObjectRenamer<GenericTableBase> {

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        GenericTableColumn.class,
        H2Constraint.class,
        GenericTableForeignKey.class,
        GenericTableIndex.class
    );

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    @Nullable
    @Override
    public Collection<? extends DBSObject> getChildObjects(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTableBase object,
        @NotNull Class<? extends DBSObject> childType
    ) throws DBException {
        if (childType == H2Constraint.class) {
            return object.getConstraints(monitor);
        }
        return super.getChildObjects(monitor, object, childType);
    }

    @Override
    protected boolean isIncludeIndexInDDL(@NotNull DBRProgressMonitor monitor, @NotNull DBSTableIndex index) throws DBException {
        return super.isIncludeIndexInDDL(monitor, index)
            && !(index instanceof GenericTableIndex genericIndex && H2MetaModel.isConstraintIndex(monitor, genericIndex));
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull GenericTableBase object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @Override
    protected void addObjectRenameActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull List<DBEPersistAction> actions, @NotNull ObjectRenameCommand command, @NotNull Map<String, Object> options) {
        GenericTableBase tableBase = command.getObject();
        GenericDataSource dataSource = tableBase.getDataSource();
        GenericStructContainer container = tableBase.getParentObject();
        if (container != null) {
            actions.add(
                new SQLDatabasePersistAction(
                    "Rename table",
                    "ALTER TABLE " + DBUtils.getFullyQualifiedName(dataSource, container.getName(), command.getOldName()) + //$NON-NLS-1$
                        " RENAME TO " + DBUtils.getQuotedIdentifier(dataSource, command.getNewName())) //$NON-NLS-1$
            );
        }
    }
}
