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
package com.seizia.chromite.model.struct;

import org.jkiss.code.Nullable;

/**
 * DBSEntityAttribute
 *
 * Change history:
 * - 2026-12-29 Chromite: {@link #getDomainBaseColumn} (task 903, docs/chromite/swing-data-transfer.md "도메인과 uuid")
 * - 2026-12-29 Chromite: {@link #getImpliedPrecision} (task 1206, docs/chromite/swing-data-transfer.md "Oracle의 INTEGER")
 * - 2026-12-29 Chromite: {@link #isNullabilityKnown} (작업 1191, docs/chromite/swing-data-transfer.md "기본값이 있는 열의 NULL")
 */
public interface DBSEntityAttribute extends DBSEntityElement, DBSAttributeBase {

    @Nullable
    String getDefaultValue();

    /**
     * This column with the type its domain is made of, whose values it has. Another database knows no type of the domain's name.
     *
     * @return null if the type is no domain
     */
    @Nullable
    default DBSEntityAttribute getDomainBaseColumn() {
        return null;
    }

    /**
     * The digits of a decimal column that is declared with its scale only: Oracle INTEGER, which is NUMBER(*,0). A scale of 0 next to
     * a missing precision doesn't say so by itself, since drivers give it for numbers with any decimals too.
     *
     * @return null if the column has a precision, or if its decimals are not fixed
     */
    @Nullable
    default Integer getImpliedPrecision() {
        return null;
    }

    /**
     * @return false when the server didn't tell whether the column accepts NULL: {@link #isRequired} is false then too
     */
    default boolean isNullabilityKnown() {
        return true;
    }

}
