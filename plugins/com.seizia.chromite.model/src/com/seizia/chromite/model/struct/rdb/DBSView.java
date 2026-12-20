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

import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.util.Collection;
import java.util.List;

/**
 * View
 *
 * 설계: 뷰의 인덱스가 정의와 따로 만들고 지우는 개체인 뷰(SQL Server 인덱스된 뷰)는 {@link #getViewIndexes}로 그 인덱스를 알린다.
 * 테이블의 {@link DBSTable#getIndexes}를 쓰지 않는 이유: 그 목록은 탐색기와 결과 편집기의 행 식별(고유 인덱스를 키로 씀)이 읽으므로,
 * 뷰가 그 목록을 내놓으면 두 곳의 동작이 바뀐다. 스키마 비교처럼 뷰의 인덱스를 따로 다루는 곳만 이 메서드를 읽는다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: {@link #getViewIndexes}를 추가. 스키마 비교가 SQL Server 인덱스된 뷰의 인덱스를 비교하지 않아 인덱스만 다른 뷰가
 *   같다고 나왔다. 기본은 빈 목록이라 다른 뷰는 그대로다 (작업 606, docs/chromite/schema-compare.md "뷰의 인덱스")
 */
public interface DBSView extends DBSEntity, DBPQualifiedObject
{

    /**
     * The view's indexes that are made and dropped on their own, apart from its definition, as a table's are (SQL Server
     * indexed views). Empty for a view without such indexes, or whose indexes are part of its definition (PostgreSQL
     * materialized views write them there).
     */
    @NotNull
    default Collection<? extends DBSTableIndex> getViewIndexes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return List.of();
    }

}
