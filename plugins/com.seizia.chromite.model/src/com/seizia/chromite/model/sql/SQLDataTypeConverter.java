/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.struct.DBSTypedObject;

/**
 * SQL data type converter.
 * May be implemented by SQL dialect
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: {@link #getUnlimitedDecimalType} (작업 914, docs/chromite/swing-data-transfer.md "정밀도 없는 수")
 * - 2027-01-02 Chromite: {@link #getCopiedType} (작업 1355, docs/chromite/swing-data-transfer.md "rowversion의 복사")
 * - 2027-01-02 Chromite: {@link #takesAnyScale} (작업 1422, docs/chromite/postgresql-negative-scale.md)
 * - 2027-01-02 Chromite: {@link #getDecimalLimits} (작업 1407, docs/chromite/swing-data-transfer.md "대상보다 긴 십진수")
 */
public interface SQLDataTypeConverter {

    /**
     * How many digits a decimal type keeps. The drivers tell it wrongly: 308 for the scale of MySQL.
     *
     * @param scale       the most digits after the decimal point
     * @param commonScale the scale that a source with too many digits gets at least. The digits left are for those before the point
     */
    record DecimalLimits(int precision, int scale, int commonScale) {
    }

    String convertExternalDataType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject sourceTypedObject,
        @Nullable DBPDataTypeProvider targetTypeProvider);

    /**
     * The type for the numbers of a source that fixes no number of decimals (Oracle NUMBER, PostgreSQL numeric), with its digits.
     *
     * @return null if the type is found by the name of the source's type, or there is nothing better than double precision
     */
    @Nullable
    default String getUnlimitedDecimalType() {
        return null;
    }

    /**
     * The type of a new column for copies of the values of this database's own type that only the server writes: a column of the
     * type itself would refuse them or write others.
     *
     * @return null if a column of the type takes the values
     */
    @Nullable
    default String getCopiedType(@NotNull DBSTypedObject type) {
        return null;
    }

    /**
     * @return null if the dialect doesn't know, or nothing needs to be cut
     */
    @Nullable
    default DecimalLimits getDecimalLimits() {
        return null;
    }

    /**
     * Whether a decimal takes a scale below 0 and one above its precision, as NUMBER(10,-1) and NUMBER(3,5) of Oracle. The types that the
     * drivers list don't tell: that of MySQL gives -308 for DECIMAL. If not, a new column gets digits that hold the same numbers.
     */
    default boolean takesAnyScale() {
        return false;
    }

}
