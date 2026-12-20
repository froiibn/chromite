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
import com.seizia.chromite.ext.generic.model.GenericProcedureParameter;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;

/**
 * A routine parameter of the generic SQL Server model, with its description.
 *
 * 설계: 설명은 매개변수의 확장 속성 {@code MS_Description}(class 2)이다. JDBC 루틴 매개변수 메타데이터(sp_sproc_columns)의 REMARKS는 늘
 * 비어 있고 일반 모델의 매개변수는 설명을 바꿀 수 없어, 메타 모델이 매개변수를 고칠 때({@link SQLServerMetaModel#completeParameters}) 읽은
 * 설명을 가진 이 매개변수로 바꾼다. 나머지 값은 원래 매개변수의 것을 그대로 옮긴다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성. 매개변수의 설명을 읽어 Properties와 매개변수 탭에 보임. 늘 비어 있었다 (결함 588, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 설명")
 */
public class SQLServerGenericProcedureParameter extends GenericProcedureParameter {

    SQLServerGenericProcedureParameter(@NotNull GenericProcedureParameter source, @Nullable String description) {
        super(
            source.getParentObject(),
            source.getName(),
            source.getTypeName(),
            source.getTypeID(),
            source.getOrdinalPosition(),
            (int) source.getMaxLength(),
            source.getScale(),
            source.getPrecision(),
            source.isRequired(),
            description,
            source.getParameterKind());
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getDescription() {
        return super.getDescription();
    }
}
