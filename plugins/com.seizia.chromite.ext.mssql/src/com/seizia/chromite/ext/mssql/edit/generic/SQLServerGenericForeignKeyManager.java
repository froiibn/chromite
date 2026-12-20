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
package com.seizia.chromite.ext.mssql.edit.generic;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.edit.GenericForeignKeyManager;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericForeignKey;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * Foreign key manager of the generic SQL Server model.
 *
 * 설계: 외래 키를 테이블 밖에서 따로 쓰는 DDL({@code ALTER TABLE … ADD CONSTRAINT … FOREIGN KEY}: DDL 탭, 여러 테이블·스키마 DDL)이 주석을 쓰라고
 * 하면 전용 드라이버의 {@code SQLServerForeignKeyManager}처럼 그 문장 바로 뒤에 외래 키의 설명을 쓴다. 외래 키가 있어야 설명을 붙일 수 있어 테이블
 * 문장들 뒤({@link SQLServerGenericTableManager})에는 쓸 수 없는 경우다. 문장은 외래 키의 DB의 프로시저라(카탈로그가 없으면 세션의 DB) 세션의
 * DB와 관계없이 그 DB에 쓴다. 나머지는 상위 관리자 그대로다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 따로 쓴 외래 키의 설명이 DDL에 없었다 (결함 588, docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
 */
public class SQLServerGenericForeignKeyManager extends GenericForeignKeyManager {

    @Override
    protected void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        super.addObjectCreateActions(monitor, executionContext, actions, command, options);
        if (command.getObject() instanceof SQLServerGenericForeignKey foreignKey && foreignKey.isPersisted()
            && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            // Read with the table's other descriptions (none where the lists read no descriptions: Sybase)
            String description = foreignKey.getDescription(monitor);
            GenericTableBase table = foreignKey.getParentObject();
            if (!CommonUtils.isEmpty(description) && table.getSchema() != null) {
                actions.add(new SQLDatabasePersistAction("Set foreign key comment",
                    SQLServerUtils.getLevelCommentStatement(table.getDataSource(), table.getCatalog() == null ? null : table.getCatalog().getName(),
                        description, false, "schema", table.getSchema().getName(), "table", table.getName(), "constraint", foreignKey.getName())));
            }
        }
    }
}
