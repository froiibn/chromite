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
package com.seizia.chromite.ext.generic.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;
import org.jkiss.utils.CommonUtils;

import java.util.Map;

/**
 * GenericTrigger
 *
 * 설계: 정의는 메타 모델({@code getTriggerDDL})이 서버에서 읽은 글을 {@code source}에 둔다. DDL 생성기와 Modify가 새로 읽기
 * ({@link DBPScriptObject#OPTION_REFRESH})를 청하면 그 글을 버리고 다시 읽는다. 그러지 않으면 다른 연결이 트리거를 바꾸거나 지운 뒤에도
 * 노드를 새로 고칠 때까지 처음 읽은 글(메타 모델이 돌려준 자리 글 포함)이 보였다. 드라이버가 넣은 글과 편집기가 넣은 글({@link #setSource})은
 * 버리지 않는다({@link GenericProcedure}와 같음).
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 메타 모델이 읽은 정의는 새로 읽기 옵션이면 서버에서 다시 읽음
 *   (결함 540, docs/chromite/table-ddl-read-errors.md "Generic 모델의 정의").
 */
public abstract class GenericTrigger<OWNER extends DBSObject> implements
    DBSTrigger,
    GenericScriptObject,
    DBPNamedObject2,
    DBPQualifiedObject
{
    @NotNull
    private final OWNER container;
    private String name;
    private String description;
    protected String source;
    // The source was read through the meta model (getTriggerDDL): a refresh reads it again
    private boolean sourceRead;

    public GenericTrigger(@NotNull OWNER container, String name, String description) {
        this.container = container;
        this.name = name;
        this.description = description;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, order = 1)
    public String getName() {
        return name;
    }

    @Override
    public void setName(@NotNull String name) {
        this.name = name;
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription()
    {
        return description;
    }

    protected void setDescription(String description)
    {
        this.description = description;
    }

    @Override
    public boolean isPersisted()
    {
        return true;
    }

    @NotNull
    public OWNER getContainer() {
        return container;
    }

    @Override
    public OWNER getParentObject()
    {
        return container;
    }

    @NotNull
    @Override
    public GenericDataSource getDataSource()
    {
        return (GenericDataSource) container.getDataSource();
    }

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // A refresh (the DDL generator and Modify ask for one) reads the server's current definition: another session may
        // have changed or dropped the trigger since it was read
        if (sourceRead && CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            source = null;
        }
        if (source == null) {
            source = getDataSource().getMetaModel().getTriggerDDL(monitor, this);
            sourceRead = true;
        }
        return source;
    }

    public void setSource(String sourceText) {
        source = sourceText;
        sourceRead = false;
    }

}
