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
import com.seizia.chromite.ext.generic.edit.GenericIndexManager;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerMetaModel;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;

import java.util.List;
import java.util.Map;

/**
 * Index manager of the generic SQL Server model (the generic provider's SQL Server and Sybase entries).
 *
 * 설계: 상위 관리자의 지우기 문장 {@code DROP INDEX 스키마.테이블.인덱스}(인덱스의 DDL 이름, {@code SQLServerGenericIndex})는 SQL Server와
 * Sybase가 함께 받는 옛 형식이고 DB 이름을 받지 않아 세션의 DB에서 돈다. 문장은 그대로 두고 다른 관리자처럼 인덱스의 테이블 DB로 갔다가 세션의
 * DB로 돌아오는 {@code USE} 쌍 안에서 지운다({@link SQLServerGenericDatabaseSwitch}: 세션의 DB를 모르면 지우지 않고 오류). SQL Server만 받는
 * {@code DROP INDEX 인덱스 ON db.스키마.테이블}(전용 드라이버의 글)로 바꾸지 않은 것은 Sybase 항목도 이 관리자를 쓰기 때문이다.
 * SQL Server의 {@code CREATE INDEX}는 말하지 않으면 비클러스터형이라, 클러스터형 인덱스(JDBC {@code getIndexInfo}의 {@code TYPE}이
 * {@code tableIndexClustered}, 서버의 {@code sp_statistics})에만 {@code CLUSTERED}를 붙인다({@link #appendIndexModifiers}). 비클러스터형
 * 인덱스의 글은 전과 같고, Sybase 항목의 글은 바뀌지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 일반 모델의 인덱스 지우기가 세션의 DB에서 돌아 다른 DB의 인덱스는 3701로 실패했고, 세션의 DB에 같은 스키마·테이블·이름의
 *   인덱스가 있으면 그것을 지웠다 (결함 576, docs/chromite/model-fixes.md "일반 SQL Server 모델의 다른 DB 개체")
 * - 2026-12-20 SQL Server의 클러스터형 인덱스를 {@code CREATE [UNIQUE] CLUSTERED INDEX}로 씀. 비클러스터형으로 다시 만들어졌다
 *   (결함 612, docs/chromite/model-fixes.md "일반 SQL Server 모델의 클러스터형 인덱스")
 */
public class SQLServerGenericIndexManager extends GenericIndexManager {

    @Override
    protected void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) {
        GenericTableIndex index = command.getObject();
        SQLServerGenericDatabaseSwitch.addActionsInDatabaseUnchecked(executionContext, actions, index, index.getTable().getCatalog(), "DROP INDEX",
            options, () -> super.addObjectDeleteActions(monitor, executionContext, actions, command, options));
    }

    /**
     * {@code UNIQUE} as before, then {@code CLUSTERED} for a clustered index of SQL Server: without it the index is made
     * nonclustered. A nonclustered index needs no keyword (the server's default), and Sybase's text is left as it was.
     */
    @Override
    protected void appendIndexModifiers(GenericTableIndex index, StringBuilder decl) {
        super.appendIndexModifiers(index, decl);
        if (DBSIndexType.CLUSTERED.equals(index.getIndexType())
            && index.getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel && metaModel.isSqlServer()) {
            decl.append(" CLUSTERED"); //$NON-NLS-1$
        }
    }
}
