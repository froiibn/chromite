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
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPObjectWithLazyDescription;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;

/**
* SEL Server index
*
* 설계: 설명은 인덱스의 확장 속성 {@code MS_Description}이다. 이 모델은 인덱스 목록을 JDBC 메타데이터(sp_statistics)로 읽고 거기에는 설명이
* 없어, 테이블이 그 인덱스·키·외래 키의 설명을 처음 물을 때 한 번 읽어 둔다({@link SQLServerGenericTable#getChildDescription}).
*
* 변경 이력:
* - 2026-12-20 Chromite: 설명을 읽어 Properties에 보임({@link #getDescription(DBRProgressMonitor)}). 늘 비어 있었다 (결함 588,
*   docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
*/
public class SQLServerGenericIndex extends GenericTableIndex implements DBPObjectWithLazyDescription {

    public SQLServerGenericIndex(GenericTableBase table, boolean nonUnique, String qualifier, long cardinality, String indexName, DBSIndexType indexType, boolean persisted) {
        super(table, nonUnique, qualifier, cardinality, indexName, indexType, persisted);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getSchema(),
            getTable(),
            this);
    }

    /**
     * The description when the table has read it, otherwise null.
     */
    @Nullable
    @Override
    public String getDescription() {
        return isPersisted() && getTable() instanceof SQLServerGenericTable table
            ? table.getChildDescription(SQLServerMetaModel.INDEX_DESCRIPTION, getName()) : null;
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription(@NotNull DBRProgressMonitor monitor) throws DBException {
        // An index of a view (an indexed view) is not read
        return isPersisted() && getTable() instanceof SQLServerGenericTable table
            ? table.getChildDescription(monitor, SQLServerMetaModel.INDEX_DESCRIPTION, getName()) : null;
    }
}
