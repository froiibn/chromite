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
package com.seizia.chromite.ext.mssql.model.generic;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKey;
import com.seizia.chromite.model.DBPObjectWithLazyDescription;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyDeferability;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;

/**
 * A foreign key of the generic SQL Server model.
 *
 * 설계: 설명은 외래 키 제약 조건의 확장 속성 {@code MS_Description}이다. 이 모델은 외래 키 목록을 JDBC 메타데이터(sp_fkeys)로 읽고 거기에는
 * 설명이 없어, 테이블이 그 인덱스·키·외래 키의 설명을 처음 물을 때 한 번 읽어 둔다({@link SQLServerGenericTable#getChildDescription}). 새 외래
 * 키(테이블 디자이너)는 받은 설명 그대로다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 외래 키의 설명을 읽어 Properties에 보임. 늘 비어 있었다 (결함 588, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 설명")
 */
public class SQLServerGenericForeignKey extends GenericTableForeignKey implements DBPObjectWithLazyDescription {

    public SQLServerGenericForeignKey(
        GenericTableBase table,
        String name,
        @Nullable String remarks,
        DBSEntityReferrer referencedKey,
        DBSForeignKeyModifyRule deleteRule,
        DBSForeignKeyModifyRule updateRule,
        DBSForeignKeyDeferability deferability,
        boolean persisted
    ) {
        super(table, name, remarks, referencedKey, deleteRule, updateRule, deferability, persisted);
    }

    /**
     * The description when the table has read it (a new foreign key: the one it was given), otherwise null.
     */
    @Nullable
    @Override
    public String getDescription() {
        return isPersisted() && getTable() instanceof SQLServerGenericTable table
            ? table.getChildDescription(SQLServerMetaModel.CONSTRAINT_DESCRIPTION, getName()) : super.getDescription();
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription(@NotNull DBRProgressMonitor monitor) throws DBException {
        return isPersisted() && getTable() instanceof SQLServerGenericTable table
            ? table.getChildDescription(monitor, SQLServerMetaModel.CONSTRAINT_DESCRIPTION, getName()) : super.getDescription();
    }
}
