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
package com.seizia.chromite.ext.postgresql.model.data.type;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreDataType;
import com.seizia.chromite.ext.postgresql.model.PostgreOid;
import org.jkiss.utils.CommonUtils;

/**
 * 설계: 수 형식의 자릿수를 형식 수정자에서 읽고 쓴다. {@code numeric}의 소수 자리는 수정자의 아래쪽 11비트에 부호와 함께 있다.
 * JDBC 드라이버는 그 비트를 부호 없이 읽으므로 결과 집합과 Agent의 도구도 {@link PostgreUtils#getNumericScale}로 바로잡는다.
 *
 * 변경 이력:
 * - 2027-01-02 음수인 소수 자리({@code numeric(10,-1)})를 2047이 아니라 -1로 읽고, 음수이거나 전체 자리보다 큰 소수 자리를 쓸 수 있게 함
 *   (작업 1422, docs/chromite/postgresql-negative-scale.md)
 */
public class PostgreNumericTypeHandler extends PostgreTypeHandler {

    public static final PostgreNumericTypeHandler INSTANCE = new PostgreNumericTypeHandler();

    private static final int NUMERIC_MASK_PRECISION  = 0xffff_0000;
    private static final int NUMERIC_MASK_SCALE      = 0x0000_ffff;
    private static final int NUMERIC_STORED_SCALE    = 0x0000_07ff;

    private PostgreNumericTypeHandler() {
        // disallow constructing singleton class
    }

    @Override
    public int getTypeModifiers(@NotNull PostgreDataType type, @NotNull String typeName, @NotNull String[] typmod) throws DBException {
        if (typmod.length == 0) {
            return EMPTY_MODIFIERS;
        }
        if (typmod.length == 1 && type.getObjectId() == PostgreOid.NUMERIC) {
            return getNumberModifiers(CommonUtils.toInt(typmod[0]), 0);
        }
        if (typmod.length == 2 && type.getObjectId() == PostgreOid.NUMERIC) {
            return getNumberModifiers(CommonUtils.toInt(typmod[0]), CommonUtils.toInt(typmod[1]));
        }
        return super.getTypeModifiers(type, typeName, typmod);
    }

    @NotNull
    @Override
    public String getTypeModifiersString(@NotNull PostgreDataType type, int typmod) {
        final StringBuilder sb = new StringBuilder();
        if (type.getObjectId() == PostgreOid.NUMERIC && typmod > 0) {
            final Integer precision = getTypePrecision(type, typmod);
            final Integer scale = getTypeScale(type, typmod);
            if (precision != null && precision > 0) {
                sb.append('(').append(precision);
                if (scale != null && scale != 0) {
                    sb.append(", ").append(scale);
                }
                sb.append(')');
            }
        }
        return sb.toString();
    }

    @Nullable
    @Override
    public Integer getTypePrecision(@NotNull PostgreDataType type, int typmod) {
        if (type.getObjectId() == PostgreOid.FLOAT4) {
            return 6;
        }
        if (type.getObjectId() == PostgreOid.FLOAT8) {
            return 15;
        }
        if (type.getObjectId() == PostgreOid.NUMERIC && typmod >= 0) {
            return (typmod & NUMERIC_MASK_PRECISION) >> 16;
        }
        return null;
    }

    @Nullable
    @Override
    public Integer getTypeScale(@NotNull PostgreDataType type, int typmod) {
        if (type.getObjectId() == PostgreOid.FLOAT4) {
            return 9;
        }
        if (type.getObjectId() == PostgreOid.FLOAT8) {
            return 17;
        }
        if (typmod < 0) {
            return null;
        }
        final int scale = (typmod & NUMERIC_MASK_SCALE) - 4;
        return type.getObjectId() == PostgreOid.NUMERIC ? PostgreUtils.getNumericScale(scale) : scale;
    }

    private static int getNumberModifiers(int precision, int scale) throws DBException {
        if (precision < 1 || precision > 1000) {
            throw new DBException("Numeric precision " + +precision + " must be between 1 and 1000");
        }
        // A server before version 15 refuses one below 0 or above the precision itself
        if (scale < -PostgreUtils.NUMERIC_MAX_SCALE || scale > PostgreUtils.NUMERIC_MAX_SCALE) {
            throw new DBException("Numeric scale " + scale + " must be between " + -PostgreUtils.NUMERIC_MAX_SCALE + " and " + PostgreUtils.NUMERIC_MAX_SCALE);
        }
        return ((precision << 16) | (scale & NUMERIC_STORED_SCALE)) + 4;
    }
}
