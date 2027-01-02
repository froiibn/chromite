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
package com.seizia.chromite.model.impl.struct;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypeNumbers;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBSTypedObjectEx;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.Objects;

/**
 * Tells whether a type takes a length, a precision or a scale.
 *
 * 설계: 제품의 방언에 숫자 하나만 다른 같은 형식을 두 번 쓰게 한다. 글이 같으면 그 형식은 그 숫자를 받지 않는다. 형식 이름의 목록을 두지 않으므로
 * 새 드라이버도 자기 방언대로 된다. 모르는 형식과 오류는 받는다고 본다: 쓸 수 있는 칸을 잘못 막지 않는다.
 *
 * 변경 이력:
 * - 2027-01-02 처음 씀 (작업 1474, docs/chromite/swing-table-designer.md "형식이 받지 않는 숫자")
 */
public final class TypeNumberProbe {

    private static final Log log = Log.getLog(TypeNumberProbe.class);

    // Valid for every type that takes a number, and the default of none: a default may be left out of the text
    public static final int FIRST = 3;
    public static final int SECOND = 4;
    // A scale is cut to the precision
    private static final int WIDE_PRECISION = 10;

    private TypeNumberProbe() {
    }

    public static boolean isLengthTaken(@NotNull DBSTypeNumbers column) {
        return isTaken(column, new Numbers(column, FIRST, column.getPrecision(), column.getScale()),
            new Numbers(column, SECOND, column.getPrecision(), column.getScale()));
    }

    public static boolean isPrecisionTaken(@NotNull DBSTypeNumbers column) {
        return isTaken(column, new Numbers(column, column.getMaxLength(), FIRST, column.getScale()),
            new Numbers(column, column.getMaxLength(), SECOND, column.getScale()));
    }

    public static boolean isScaleTaken(@NotNull DBSTypeNumbers column) {
        Integer precision = column.getPrecision();
        if (CommonUtils.toInt(precision) > 0) {
            precision = Math.max(precision, WIDE_PRECISION);
        }
        return isTaken(column, new Numbers(column, column.getMaxLength(), precision, FIRST),
            new Numbers(column, column.getMaxLength(), precision, SECOND));
    }

    private static boolean isTaken(@NotNull DBSTypeNumbers column, @NotNull Numbers first, @NotNull Numbers second) {
        try {
            DBSDataType type = column instanceof DBSTypedObjectEx typed ?
                typed.getDataType() : DBUtils.getLocalDataType(column.getDataSource(), column.getTypeName());
            return type == null || !Objects.equals(write(column, type, first), write(column, type, second));
        } catch (RuntimeException e) {
            log.debug("Can't tell the numbers of type " + column.getTypeName(), e);
            return true;
        }
    }

    @Nullable
    private static String write(@NotNull DBSTypeNumbers column, @NotNull DBSDataType type, @NotNull Numbers numbers) {
        return SQLUtils.getColumnTypeModifiers(column.getDataSource(), numbers, column.getTypeName(), type.getDataKind());
    }

    /**
     * The type of a column with other numbers.
     */
    private record Numbers(@NotNull DBSTypedObject type, long maxLength, @Nullable Integer precision, @Nullable Integer scale)
        implements DBSTypedObject {

        @NotNull
        @Override
        public String getTypeName() {
            return type.getTypeName();
        }

        @NotNull
        @Override
        public String getFullTypeName() {
            return type.getTypeName();
        }

        @Override
        public int getTypeID() {
            return type.getTypeID();
        }

        @NotNull
        @Override
        public DBPDataKind getDataKind() {
            return type.getDataKind();
        }

        @Nullable
        @Override
        public Integer getScale() {
            return scale;
        }

        @Nullable
        @Override
        public Integer getPrecision() {
            return precision;
        }

        @Override
        public long getMaxLength() {
            return maxLength;
        }

        @Override
        public long getTypeModifiers() {
            return type.getTypeModifiers();
        }
    }
}
