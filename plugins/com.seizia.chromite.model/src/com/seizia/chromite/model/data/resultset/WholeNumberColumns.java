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
package com.seizia.chromite.model.data.resultset;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.messages.DataMessages;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;

import java.math.BigDecimal;
import java.sql.Types;

/**
 * Columns that take whole numbers only: their value handler sends 2.7 as 2, or the server rounds it to 3.
 *
 * 설계: 값 처리기는 키와 검색 조건의 값도 보내고, 거기서는 소수가 맞는 값이다. 그래서 처리기를 바꾸지 않고, 사용자가 넣은 값을 저장하는 쪽이 보내기 전에
 * 묻는다. 데이터 전송은 {@code DatabaseTransferConsumer.refuseFraction}이 묻는다. 자르는지는 데이터베이스의 목록이 아니라 열의 형식과 그 열의 처리기로 안다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성: 정수 열에 넣은 2.7이 알림 없이 2로 저장되었다. 키의 확인(작업 966)을 {@link StoredRowKey}에서 옮겨 같이 씀 (작업 981,
 *   docs/chromite/swing-grid-editing.md "정수 열에 넣은 소수")
 * - 2026-12-29 소수인지 보는 {@link #hasFraction}을 데이터 전송도 씀 (작업 1251, docs/chromite/swing-data-transfer.md "정수 열로 옮기는 소수")
 * - 2026-12-29 서버가 반올림하는 열({@code NUMBER(10,0)}, {@code numeric(10,0)})도 거절함({@link #isRounded}). 키의 확인은 전과 같음 (작업 1299)
 */
public final class WholeNumberColumns {

    private WholeNumberColumns() {
    }

    /**
     * Whether the value handler of the column would send another number. Not every handler does: a column of SQLite holds 0.5
     * whatever its type is, and its handler takes and sends any object.
     */
    static boolean isCut(@NotNull DBPDataSource dataSource, @NotNull DBSAttributeBase column, @NotNull Number number) {
        if (!hasFraction(number) || !isWholeNumberType(column)) {
            return false;
        }
        Class<?> valueType = DBUtils.findValueHandler(dataSource, column).getValueObjectType(column);
        return valueType == Boolean.class || Number.class.isAssignableFrom(valueType);
    }

    /**
     * @param value a new value of a row that is to be saved
     * @throws DBCException when the column would get another number
     */
    static void checkWrittenValue(@NotNull DBSEntity entity, @NotNull DBDAttributeValue value) throws DBCException {
        if (!(value.getAttribute() instanceof DBDAttributeBinding binding)
            || !(value.getValue() instanceof Number number)
            || !(binding.getEntityAttribute() instanceof DBSAttributeBase column)
            || !isCut(entity.getDataSource(), column, number) && !isRounded(entity.getDataSource(), column, binding, number)
        ) {
            return;
        }
        // The type in the result is the one the server has: another one means that the column was changed after it was read
        boolean changed = !isWholeNumberType(binding.getMetaAttribute()) && !DBStructUtils.isWholeNumberType(binding.getMetaAttribute());
        throw new DBCException(NLS.bind(
            changed ? DataMessages.controls_resultset_value_column_changed : DataMessages.controls_resultset_value_no_integer,
            new Object[]{entity.getName(), column.getName(), column.getFullTypeName(), number}));
    }

    /**
     * Whether the server would round the number, as it does for NUMBER(10,0). The handler sends it as it is, so a column that got
     * decimals after it was read takes it: the type in the result tells.
     */
    private static boolean isRounded(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSAttributeBase column,
        @NotNull DBDAttributeBinding binding,
        @NotNull Number number
    ) {
        // NaN is a value of a numeric(10,0) of PostgreSQL
        return hasFraction(number) && !Double.isNaN(number.doubleValue())
            && DBStructUtils.isWholeNumberType(column)
            && binding.getMetaAttribute() != null && DBStructUtils.isWholeNumberType(binding.getMetaAttribute())
            && Number.class.isAssignableFrom(DBUtils.findValueHandler(dataSource, column).getValueObjectType(column));
    }

    private static boolean isWholeNumberType(@NotNull DBSTypedObject type) {
        return switch (type.getTypeID()) {
            case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT, Types.BIT, Types.BOOLEAN -> true;
            default -> false;
        };
    }

    /**
     * @return also true for NaN
     */
    public static boolean hasFraction(@NotNull Number number) {
        if (number instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros().scale() > 0;
        }
        return (number instanceof Double || number instanceof Float) && number.doubleValue() != Math.rint(number.doubleValue());
    }
}
