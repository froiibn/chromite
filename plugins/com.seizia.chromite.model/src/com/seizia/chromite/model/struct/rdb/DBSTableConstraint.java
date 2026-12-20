/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityReferrer;

/**
 * DBSTableConstraint
 *
 * 설계: 키가 서버에서 같은 이름의 인덱스이고 그 인덱스가 키 선언의 일부(클러스터형인지, 열 방향, 놓인 곳)를 정하는 DB(SQL Server)는
 * {@link #getKeyIndex}로 그 인덱스를 알린다. 스키마 비교가 키의 클러스터형을 비교하고, 그런 키를 드라이버의 키 선언으로 쓴다.
 * 기본은 없음이라 다른 DB의 키는 그대로다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@link #getKeyIndex}를 추가. 스키마 비교가 SQL Server 키를 표준 SQL로 써서 {@code CLUSTERED}·{@code NONCLUSTERED}와
 *   열의 {@code DESC}를 잃고, 클러스터형만 다른 키를 같다고 보았다 (결함 613, docs/chromite/schema-compare.md "키의 클러스터형")
 */
public interface DBSTableConstraint extends DBSEntityReferrer, DBPQualifiedObject
{
    @NotNull
    DBSEntity getParentObject();

    /**
     * The index the database keeps for this key under the key's name, whose options the key's declaration writes (SQL Server:
     * {@code CLUSTERED} or {@code NONCLUSTERED}, the column directions, where it is stored). Null when the database keeps
     * none apart from the key, or the model doesn't read it.
     */
    @Nullable
    default DBSTableIndex getKeyIndex() {
        return null;
    }

}
