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
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.messages.DataMessages;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.regex.Pattern;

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
 * - 2027-01-02 배열의 요소도 봄({@link #isWholeNumberArray}, {@link #findFraction}): {@code numeric(10,0)[]}의 칸에 넣은 1.5가 알림 없이 2로 저장되었다. 데이터 전송에서 옮겨
 *   Agent의 도구도 같이 씀 (작업 1418)
 */
public final class WholeNumberColumns {

    // The model has the type of the elements only as a part of the name: INTEGER ARRAY, NUMERIC(10, 0) ARRAY[5], _int4, numeric(10)[].
    // Brackets and ARRAY are separate rounds, so that a text can be read in one way only. With ++ a long one takes no stack
    private static final Pattern WHOLE_NUMBER_ARRAY = Pattern.compile(
        "_int[248]|(?:(?:TINY|SMALL|BIG)INT|INTEGER|INT[248]?|(?:NUMERIC|DECIMAL)\\s*\\(\\s*\\d+\\s*(?:,\\s*(?:0|-\\d+)\\s*)?\\))" +
            "(?:\\s*\\[\\s*(?:\\d+\\s*)?]|\\s+ARRAY)++",
        Pattern.CASE_INSENSITIVE);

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
            || !(binding.getEntityAttribute() instanceof DBSAttributeBase column)
            || !(getCheckedNumber(value.getValue(), column) instanceof Number number)
            || !(value.getValue() instanceof DBDCollection) && !isCut(entity.getDataSource(), column, number) && !isRounded(entity.getDataSource(), column, binding, number)
        ) {
            return;
        }
        // The type in the result is the one the server has: another one means that the column was changed after it was read
        boolean changed = value.getValue() instanceof Number && !isWholeNumberType(binding.getMetaAttribute()) && !DBStructUtils.isWholeNumberType(binding.getMetaAttribute());
        throw new DBCException(NLS.bind(
            changed ? DataMessages.controls_resultset_value_column_changed : DataMessages.controls_resultset_value_no_integer,
            new Object[]{entity.getName(), column.getName(), column.getFullTypeName(), number}));
    }

    /**
     * @return of an array only a number that the server or its driver would round
     */
    @Nullable
    private static Object getCheckedNumber(@Nullable Object value, @NotNull DBSTypedObject column) {
        return value instanceof DBDCollection collection
            ? isWholeNumberArray(column.getFullTypeName()) ? findFraction(collection) : null
            : value;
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
     * Whether a type is one of arrays of whole numbers. An array of a domain isn't known as one.
     */
    public static boolean isWholeNumberArray(@NotNull String fullTypeName) {
        return WHOLE_NUMBER_ARRAY.matcher(fullTypeName).matches();
    }

    /**
     * @return the first number with a fraction, in arrays of arrays too. NaN is none
     */
    @Nullable
    public static Number findFraction(@NotNull DBDCollection collection) {
        for (int i = 0; i < collection.getItemCount(); i++) {
            Object item = collection.getItem(i);
            Number fraction = item instanceof DBDCollection inner ? findFraction(inner)
                : item instanceof Number number && Double.isFinite(number.doubleValue()) && hasFraction(number) ? number : null;
            if (fraction != null) {
                return fraction;
            }
        }
        return null;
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
