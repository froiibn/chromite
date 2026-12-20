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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.oracle.model.util.ProcedureBodyExtractor;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPUniqueObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.util.Map;

/**
 * GenericProcedure
 *
 * 설계(Chromite): 패키지 안 루틴의 정의({@link #getObjectDefinitionText})는 패키지 본문에서 잘라 낸다. 본문이 없거나 본문에서 루틴을 찾지
 * 못하면 자리 글({@link ProcedureBodyExtractor#NO_DEFINITION_FOUND})을 정의로 돌려주지 않고 "not found" 오류를 올린다. 그 글은 DDL 탭·
 * Generate SQL에 오류 없이 루틴의 정의처럼 보였고, 본문이 없으면 추출기가 null 본문에서 멈췄다(내부 오류).
 * DDL 생성기가 새로 읽기({@link DBPScriptObject#OPTION_REFRESH})를 청하면 잘라 둔 정의와 패키지가 읽어 둔 본문을 버리고 다시 읽는다
 * (패키지와 같음). 그러지 않으면 다른 세션이 패키지 본문을 바꾼 뒤에도 노드를 새로 고칠 때까지 처음 읽은 루틴이 보였다.
 *
 * 변경 이력:
 * - 2026-12-20 본문이 없거나 루틴을 찾지 못하면 오류 (결함 537, docs/chromite/table-ddl-read-errors.md "Oracle 개체의 정의")
 * - 2026-12-20 새로 읽기 옵션이면 패키지 본문을 다시 읽어 정의를 다시 자름 (결함 546, 같은 문서 "새로 읽기")
 */
public class OracleProcedurePackaged extends OracleProcedureBase<OraclePackage> implements DBPUniqueObject, DBPScriptObject, DBSObject
{
    private Integer overload;

    private String procedureDefinition;

    public OracleProcedurePackaged(
        @NotNull OraclePackage ownerPackage,
        @NotNull ResultSet dbResult
    )
    {
        super(ownerPackage,
            JDBCUtils.safeGetString(dbResult, "PROCEDURE_NAME"),
            0l,
            DBSProcedureType.valueOf(JDBCUtils.safeGetString(dbResult, "PROCEDURE_TYPE")));
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getSchema(),
            getParentObject(),
            this);
    }

    @Override
    public OracleSchema getSchema()
    {
        return getParentObject().getSchema();
    }

    @Override
    @Nullable
    public Integer getOverloadNumber()
    {
        return overload;
    }

    public void setOverload(int overload)
    {
        this.overload = overload;
    }

    @NotNull
    @Override
    public String getUniqueName()
    {
        return overload == null || overload <= 1 ? getName() : getName() + "#" + overload;
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        // A refresh (the DDL generator asks for one) cuts the definition out of the server's current package body
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH)) {
            procedureDefinition = null;
            parent.forgetReadSource();
        }
        if (procedureDefinition == null) {
            String packageDefinition = parent.getExtendedDefinitionText(monitor);
            if (CommonUtils.isEmpty(packageDefinition)) {
                throw new DBException("Body of package " + parent.getFullyQualifiedName(DBPEvaluationContext.DDL) + " not found");
            }
            String definition = new ProcedureBodyExtractor(this, packageDefinition).extractProcBody();
            if (ProcedureBodyExtractor.NO_DEFINITION_FOUND.equals(definition)) {
                throw new DBException("Definition of " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " not found in the package body");
            }
            procedureDefinition = definition;
        }
        return procedureDefinition;
    }

}
