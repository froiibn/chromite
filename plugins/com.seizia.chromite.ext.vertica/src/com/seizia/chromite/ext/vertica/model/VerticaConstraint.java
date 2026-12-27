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
package com.seizia.chromite.ext.vertica.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericUniqueKey;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSTableCheckConstraint;

/**
 * 설계: Vertica는 제약마다 지킬지를 따로 정하고 기본은 지키지 않는다. 그래서 드라이버의 매개변수가 아니라 제약이 답한다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 꺼진 키는 여러 행에 맞을 수 있다고 알림({@link #canMatchSeveralRows})
 *   (작업 849, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 */
public class VerticaConstraint extends GenericUniqueKey implements DBSTableCheckConstraint {

    private String checkConstraintDefinition;
    private boolean isEnabled;

    public VerticaConstraint(GenericTableBase table, String name, @Nullable String remarks, DBSEntityConstraintType constraintType, boolean persisted, @Nullable String checkExpression, boolean isEnabled) {
        super(table, name, remarks, constraintType, persisted);
        this.checkConstraintDefinition = checkExpression;
        this.isEnabled = isEnabled;
    }

    @Nullable
    @Override
    @Property(viewable = true, order = 4)
    public String getCheckConstraintDefinition() {
        return checkConstraintDefinition;
    }

    @Override
    public void setCheckConstraintDefinition(String expression) {
        this.checkConstraintDefinition = expression;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 6)
    public boolean isEnabled() {
        return isEnabled;
    }

    public void setEnabled(boolean enabled) {
        isEnabled = enabled;
    }

    /**
     * A disabled key is not kept: rows with the same key can be added.
     */
    @Override
    public boolean canMatchSeveralRows(@NotNull DBRProgressMonitor monitor) {
        return !isEnabled;
    }
}
