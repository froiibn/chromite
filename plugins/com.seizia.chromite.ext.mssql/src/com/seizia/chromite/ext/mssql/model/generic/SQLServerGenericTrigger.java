/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableTrigger;
import com.seizia.chromite.ext.generic.model.GenericView;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
* SQL server trigger
*
* 설계: 설명은 목록을 읽을 때 함께 읽는다({@code SQLServerMetaModel.prepareTableTriggersLoadStatement}). DDL이 주석을 쓰라고 하면 전용 드라이버의
* 트리거처럼 정의 뒤 별도 배치로 설명을 쓴다. 설명은 반환하는 글에만 붙어, Modify가 고치는 원본({@code GenericTrigger}이 읽어 둔 글)에는 없다.
*
* 변경 이력:
* - 2026-12-20 Chromite: DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 설명을 씀({@link #getObjectDefinitionText}). 설명이 늘
*   비어 있었다 (결함 588, docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
*/
public class SQLServerGenericTrigger extends GenericTableTrigger implements DBPQualifiedObject {

    public SQLServerGenericTrigger(GenericTableBase container, String name, String description) {
        super(container, name, description);
    }

    @Override
    public SQLServerGenericTable getTable() {
        return (SQLServerGenericTable) super.getTable();
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getSchema(),
            this);
    }

    /**
     * The definition, followed with comments asked for ({@link DBPScriptObject#OPTION_INCLUDE_COMMENTS}) by the statement
     * that sets the description, in a batch of its own, in the trigger's database (with no catalog, the session's).
     */
    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        String source = super.getObjectDefinitionText(monitor, options);
        GenericTableBase table = getParentObject();
        String description = getDescription();
        if (!isPersisted() || CommonUtils.isEmpty(description) || !CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)
            || table.getSchema() == null || !(getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel)
            || !metaModel.readsDescriptions(getDataSource())) {
            return source;
        }
        String statement = SQLServerUtils.getLevelCommentStatement(
            getDataSource(),
            table.getCatalog() == null ? null : table.getCatalog().getName(),
            description,
            false,
            "schema", table.getSchema().getName(), table instanceof GenericView ? "view" : "table", table.getName(), "trigger", getName());
        return SQLServerUtils.appendCommentBatch(getDataSource().getSQLDialect(), source, List.of(statement));
    }
}
