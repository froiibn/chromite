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
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.edit.GenericPrimaryKeyManager;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.ext.generic.model.GenericUniqueKey;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerMetaModel;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;

/**
 * Key manager of the generic SQL Server model (the generic provider's SQL Server and Sybase entries).
 *
 * 설계: SQL Server의 기본 키는 말하지 않으면 클러스터형이라, 인덱스가 비클러스터형인 저장된 기본 키는 {@code PRIMARY KEY NONCLUSTERED}로
 * 쓴다({@link #getAddConstraintTypeClause}). 그러지 않으면 테이블 DDL이 그 키를 클러스터형으로 만들어, 뒤따르는 클러스터형 인덱스
 * ({@code CREATE CLUSTERED INDEX})가 1902로 실패하고 힙은 클러스터형 테이블이 된다. 이 모델은 키의 인덱스를 따로 들지 않는다: 키는 JDBC
 * {@code getPrimaryKeys}로 읽고, 그 인덱스는 같은 이름으로 {@code getIndexInfo}에 있다(서버의 {@code sp_statistics}, {@code TYPE}이
 * 클러스터형인지 말함). 그래서 테이블의 인덱스 목록에서 키 이름의 인덱스를 찾는다. 테이블 DDL은 키를 쓰기 전에 인덱스를 읽어 두므로 캐시에서
 * 찾는 것이고, 키만 쓰는 글(키의 {@code ALTER TABLE … ADD})에서는 테이블의 인덱스를 한 번 읽는다. 인덱스를 읽지 못하면 아무것도 붙이지 않는다
 * (테이블 DDL에는 그 자리에 인덱스의 읽기 오류 주석이 있다).
 * 고유 키는 이 모델이 읽지 않아(고유 제약 조건은 고유 인덱스로 읽혀 {@code CREATE UNIQUE [CLUSTERED] INDEX}로 쓰인다) 다루지 않는다.
 * 새 키(디자이너)는 인덱스가 없어 서버의 기본을 따르고, 기본과 같은 클러스터형 기본 키와 Sybase 항목의 글은 전과 같다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 비클러스터형 기본 키가 테이블 DDL에서 클러스터형으로 만들어졌다 (결함 612, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 클러스터형 인덱스")
 */
public class SQLServerGenericUniqueKeyManager extends GenericPrimaryKeyManager {

    private static final Log log = Log.getLog(SQLServerGenericUniqueKeyManager.class);

    @NotNull
    @Override
    protected String getAddConstraintTypeClause(GenericUniqueKey constraint) {
        String clause = super.getAddConstraintTypeClause(constraint);
        if (constraint.getConstraintType() != DBSEntityConstraintType.PRIMARY_KEY || !constraint.isPersisted()
            || !(constraint.getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel) || !metaModel.isSqlServer()) {
            return clause;
        }
        GenericTableIndex index;
        try {
            // The key's index has the key's name; the void monitor as for the key's columns (SQLConstraintManager)
            index = DBUtils.findObject(constraint.getTable().getIndexes(new VoidProgressMonitor()), constraint.getName());
        } catch (DBException e) {
            // The table DDL has a read error comment for the indexes then
            log.debug("Can't read the index of key " + constraint.getName(), e);
            return clause;
        }
        return index != null && !DBSIndexType.CLUSTERED.equals(index.getIndexType()) ? clause + " NONCLUSTERED" : clause; //$NON-NLS-1$
    }
}
