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
import com.seizia.chromite.ext.generic.model.GenericSequence;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.SQLServerSequence;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.util.Map;

/**
 * A sequence of the generic SQL Server model (the generic provider's SQL Server entries).
 *
 * 설계: 시퀀스 문장(CREATE·ALTER·DROP SEQUENCE)은 DB 이름을 앞에 받지 않으므로(Msg 166) DDL 문맥의 이름({@link #getFullyQualifiedName})은
 * 전용 드라이버의 {@link SQLServerSequence}처럼 스키마까지이고, 문장은 시퀀스의 DB에서 실행한다(관리자
 * {@code SQLServerGenericSequenceManager}의 {@code USE} 쌍, Schema Compare 스크립트 창). 다른 문맥(UI, {@code NEXT VALUE FOR})은 다른 DB의
 * 시퀀스를 가리킬 수 있도록 전처럼 DB까지다. 스크립트 개체라 DDL 탭, Generate SQL ▸ DDL, Schema Compare의 DDL 창과 스크립트가 그
 * {@code CREATE SEQUENCE} 글({@link #getObjectDefinitionText})을 쓴다. 글은 전용 드라이버와 같은 메서드가 쓴다
 * ({@link SQLServerSequence#getCreateStatement}): 형식, 시작 값, 증가, 최솟값·최댓값, 순환, 캐시. 그 값은 목록을 읽을 때 함께 읽고
 * ({@code SQLServerMetaModel.createSequenceImpl}) 서버에서 다시 읽지 않는다(스키마를 새로 고치면 다시 읽는다). 이 모델의 시퀀스에는 바꿀 수 있는
 * 속성이 없어(ALTER를 쓰는 관리자가 없음) 새 값은 Properties에 보이지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 일반 모델의 시퀀스({@code GenericSequence})는 DDL 이름에 DB를 붙여 지우기({@code DROP SEQUENCE db.s.n})와 Schema
 *   Compare의 표준 {@code ALTER SEQUENCE}가 Msg 166으로 실패했고, 스크립트 개체가 아니어서 DDL 탭이 없고 Schema Compare 스크립트가 새 시퀀스를
 *   만들지 못했다 (결함 569, docs/chromite/model-fixes.md "일반 SQL Server 모델의 시퀀스")
 * - 2026-12-20 Chromite: 목록과 함께 읽은 설명을 가짐. DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 전용 드라이버처럼
 *   {@code CREATE SEQUENCE} 뒤에 씀. 늘 비어 있었다 (결함 588, docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
 */
public class SQLServerGenericSequence extends GenericSequence implements DBPScriptObject {

    @Nullable
    private final Number startValue;
    private final boolean cycle;
    // 0 stands for NO CACHE, no value for the server's default cache size (as SQLServerSequence)
    @Nullable
    private final Number cacheSize;
    // The sequence's type (sys.sequences.user_type_id): its name, its schema when it is a user (alias) type, its precision
    @Nullable
    private final String typeName;
    @Nullable
    private final String typeSchemaName;
    private final int precision;

    public SQLServerGenericSequence(
        @NotNull GenericStructContainer container,
        @NotNull String name,
        @Nullable String description,
        @Nullable Number lastValue,
        @Nullable Number minValue,
        @Nullable Number maxValue,
        @Nullable Number incrementBy,
        @Nullable Number startValue,
        boolean cycle,
        boolean cached,
        @Nullable Integer cacheSize,
        @Nullable String typeName,
        @Nullable String typeSchemaName,
        int precision
    ) {
        super(container, name, description, lastValue, minValue, maxValue, incrementBy);
        this.startValue = startValue;
        this.cycle = cycle;
        this.cacheSize = cached ? cacheSize : Integer.valueOf(0);
        this.typeName = typeName;
        this.typeSchemaName = typeSchemaName;
        this.precision = precision;
    }

    /**
     * The name with its database, except in DDL: no sequence statement takes a database prefix (Msg 166), so DDL names
     * it with its schema and runs in the sequence's database, as the dedicated driver's {@link SQLServerSequence} does.
     */
    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        if (context == DBPEvaluationContext.DDL && getParentObject() instanceof GenericStructContainer container) {
            return DBUtils.getFullQualifiedName(getDataSource(), container.getSchema(), this);
        }
        return super.getFullyQualifiedName(context);
    }

    /**
     * The {@code CREATE SEQUENCE} statement of the sequence as it is, as the dedicated driver writes it
     * ({@link SQLServerSequence#getCreateStatement}). With comments asked for ({@link DBPScriptObject#OPTION_INCLUDE_COMMENTS})
     * the description (the one read with the sequence) follows in the same batch, as the dedicated driver writes it; it is
     * set in the sequence's database (with no catalog, the session's).
     */
    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        String ddl = SQLServerSequence.getCreateStatement(
            getFullyQualifiedName(DBPEvaluationContext.DDL),
            SQLServerSequence.getDataTypeText(getDataSource(), typeName, typeSchemaName, precision),
            startValue,
            getIncrementBy(),
            getMinValue(),
            getMaxValue(),
            cycle,
            cacheSize);
        String description = getDescription();
        if (!CommonUtils.isEmpty(description) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)
            && getParentObject() instanceof GenericStructContainer container && container.getSchema() != null) {
            ddl += "\n" + SQLServerUtils.getLevelCommentStatement(
                getDataSource(),
                container.getCatalog() == null ? null : container.getCatalog().getName(),
                description,
                false,
                "schema", container.getSchema().getName(), "sequence", getName()) + ";";
        }
        return ddl;
    }
}
