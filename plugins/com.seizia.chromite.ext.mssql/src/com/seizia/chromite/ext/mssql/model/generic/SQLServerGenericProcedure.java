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
import com.seizia.chromite.ext.generic.model.GenericFunctionResultType;
import com.seizia.chromite.ext.generic.model.GenericPackage;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.ext.generic.model.GenericProcedureParameter;
import com.seizia.chromite.ext.generic.model.GenericStructContainer;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * SQL Server procedure of the generic model.
 *
 * 설계: JDBC 루틴 매개변수 메타데이터(sp_sproc_columns)는 nchar·nvarchar 길이를 바이트로, 사용자 정의 형식을 스키마 없이 준다. 매개변수를 처음
 * 돌려줄 때 메타 모델이 한 번 고쳐 둔다({@link SQLServerMetaModel#completeParameters}): 길이는 전용 드라이버처럼 글자 수, 사용자 정의 형식은
 * {@code 스키마.형식}이다. 고친 길이를 다시 고치지 않도록 한 번만 한다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 매개변수의 nchar·nvarchar 길이를 글자 수로, 사용자 정의 형식을 {@code 스키마.형식}으로 고침. 매개변수 탭과 탐색기가
 *   {@code nvarchar(12)}를 {@code nvarchar(24)}로, {@code sales.phone}을 {@code phone}으로 보였고, SQL 생성 ▸ CALL의 OUTPUT 변수 선언도 그 형식이었다
 *   (결함 558, docs/chromite/model-fixes.md "일반 SQL Server 모델의 루틴 종류와 매개변수")
 * - 2026-12-20 Chromite: 매개변수를 고칠 때 설명도 읽음. DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 전용 드라이버처럼 루틴과
 *   매개변수의 설명을 정의 뒤 별도 배치에 씀({@link #getObjectDefinitionText}). Modify가 고치는 원본에는 넣지 않는다 (결함 588,
 *   docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
 */
public class SQLServerGenericProcedure extends GenericProcedure {

    // The parameters read through JDBC were completed with the catalog (completeParameters changes them in place)
    private boolean parametersCompleted;

    public SQLServerGenericProcedure(GenericStructContainer container, String procedureName, String specificName, String description, DBSProcedureType procedureType, GenericFunctionResultType functionResultType) {
        super(container, procedureName, specificName, description, procedureType, functionResultType);
    }

    // Create new object
    public SQLServerGenericProcedure(
        GenericStructContainer container,
        String name
    ) {
        super(container, name, null, DBSProcedureType.PROCEDURE, "", false);
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        return super.getFullyQualifiedName(context);
    }

    @Override
    @Property(hidden = true)
    public GenericPackage getPackage() {
        return super.getPackage();
    }

    @Override
    @Property(hidden = true)
    public GenericFunctionResultType getFunctionResultType() {
        return super.getFunctionResultType();
    }

    @Nullable
    @Override
    public synchronized Collection<GenericProcedureParameter> getParameters(@NotNull DBRProgressMonitor monitor) throws DBException {
        Collection<GenericProcedureParameter> parameters = super.getParameters(monitor);
        if (!parametersCompleted && parameters != null && getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel) {
            // Once, also when the catalog read fails: a length already made a character count is not halved again
            parametersCompleted = true;
            metaModel.completeParameters(monitor, this, parameters);
        }
        return parameters;
    }

    /**
     * The definition, followed with comments asked for ({@link DBPScriptObject#OPTION_INCLUDE_COMMENTS}) by the statements
     * that set the routine's and its parameters' descriptions, in a batch of their own, in the routine's database (with no
     * catalog, the session's), as the dedicated driver writes them.
     */
    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        String source = super.getObjectDefinitionText(monitor, options);
        if (!isPersisted() || getSchema() == null || !CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)
            || !(getDataSource().getMetaModel() instanceof SQLServerMetaModel metaModel) || !metaModel.readsDescriptions(getDataSource())) {
            return source;
        }
        String databaseName = getCatalog() == null ? null : getCatalog().getName();
        String objectType = getProcedureType() == DBSProcedureType.FUNCTION ? "function" : "procedure";
        List<String> statements = new ArrayList<>();
        if (!CommonUtils.isEmpty(getDescription())) {
            statements.add(SQLServerUtils.getLevelCommentStatement(getDataSource(), databaseName, getDescription(), false,
                "schema", getSchema().getName(), objectType, getName()));
        }
        for (GenericProcedureParameter parameter : CommonUtils.safeCollection(getParameters(monitor))) {
            // The return value (@RETURN_VALUE, parameter 0) is no parameter of the routine
            if (parameter.getParameterKind() != DBSProcedureParameterKind.RETURN && !CommonUtils.isEmpty(parameter.getDescription())
                && !CommonUtils.isEmpty(parameter.getName())) {
                statements.add(SQLServerUtils.getLevelCommentStatement(getDataSource(), databaseName, parameter.getDescription(), false,
                    "schema", getSchema().getName(), objectType, getName(), "parameter", parameter.getName()));
            }
        }
        return SQLServerUtils.appendCommentBatch(getDataSource().getSQLDialect(), source, statements);
    }
}
