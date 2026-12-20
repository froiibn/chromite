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
package com.seizia.chromite.model.struct.rdb;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.DBSObject;

import java.util.List;

/**
 * DBSTableIndex
 *
 * 설계: 같은 테이블의 다른 인덱스 위에 만들어지는 인덱스(SQL Server 보조 XML 인덱스는 기본 XML 인덱스 위)는 {@link #getBaseIndex}로 그 인덱스를
 * 알린다. 스키마 비교가 인덱스를 그 순서로 만들고 지운다(드라이버를 모른다). 기본은 없음이라 다른 DB의 인덱스는 그대로다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@link #getBaseIndex}를 추가. 스키마 비교가 인덱스를 이름 순으로 만들어, 이름이 기본 XML 인덱스보다 앞서는
 *   보조 XML 인덱스가 6333으로 실패했다 (결함 614, docs/chromite/schema-compare.md "인덱스의 순서")
 */
public interface DBSTableIndex extends DBSEntityConstraint, DBSEntityReferrer, DBPQualifiedObject
{
    /**
     * Index container. In complex databases it is schema or catalog where index defined.
     * Also the table can be index container.
     * @return container
     */
    DBSObject getContainer();

    DBSEntity getTable();

    boolean isUnique();

    boolean isPrimary();

    DBSIndexType getIndexType();

    @Nullable
    List<? extends DBSTableIndexColumn> getAttributeReferences(@Nullable DBRProgressMonitor monitor)
        throws DBException;

    /**
     * The index of the same table this index is made on: it must be there before this index is made, and dropping it drops
     * this index too (SQL Server: a secondary XML index's primary XML index). Null for an index made on its table alone.
     */
    @Nullable
    default DBSTableIndex getBaseIndex(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }

}
