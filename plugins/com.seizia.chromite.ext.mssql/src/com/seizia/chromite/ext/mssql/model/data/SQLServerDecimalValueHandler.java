/*
 * Chromite - Database Workbench
 * Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.ext.mssql.model.data;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCNumberValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.sql.Types;

/**
 * SQL Server {@code decimal}과 {@code numeric} 값
 *
 * 설계: 드라이버는 값마다 {@code decimal(38, 값의 소수 자리 수)}로 알리고 NULL은 소수 자리 없이 알린다. 여러 행 INSERT에서는 서버가 같은 열의 값들을
 * 한 형식으로 맞추는데, 정수 자리를 지키려고 소수 자리를 가장 적은 쪽으로 줄인다. 그래서 4.125가 NULL이나 3과 같은 문장에 있으면 4로 저장되었다.
 * 값은 적어도 열의 소수 자리 수로 보내고, NULL은 소수 자리 수가 없는 글 형식으로 보낸다. 정수({@code bigint})와 소수점 없는 리터럴({@code int})도
 * 정수 자리를 그 형식만큼 차지하므로 같게 한다. 리터럴은 소수 자리가 많은 열에서만 달라진다. Microsoft 드라이버에서만 쓴다. Sybase는 글을 십진수로
 * 저절로 바꾸지 않으므로 글로 보낸 NULL을 거절할 수 있다.
 *
 * 변경 이력:
 * - 2026-12-29 새로 만듦 (작업 1255, docs/chromite/swing-data-transfer.md "SQL Server에서 반올림되던 소수")
 * - 2027-01-02 실수도 십진수로 보냄: 서버는 0.1을 decimal(38,18)에 0.100000000000000006으로 저장했다. 드라이버는 소수 자리를 38자리까지만 받으므로
 *   열의 자리에서 반올림한다. 서버가 하는 반올림과 같다 (작업 1413, 같은 문서 "십진수 열로 옮기는 실수")
 */
public class SQLServerDecimalValueHandler extends JDBCNumberValueHandler {

    // Of decimal(38, s), as which the driver declares every value
    private static final int MAX_DIGITS = 38;
    // The server reads a literal without a point as int, which counts as decimal(10, 0)
    private static final int INT_DIGITS = 10;

    public SQLServerDecimalValueHandler(@NotNull DBSTypedObject type, @NotNull DBDFormatSettings formatSettings) {
        super(type, formatSettings);
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws SQLException, DBCException {
        Object number = value instanceof String text ? getValueFromObject(session, paramType, text, false, true) : value;
        BigDecimal decimal = toColumnDecimal(number, paramType.getScale());
        if (number == null) {
            statement.setNull(paramIndex, Types.VARCHAR);
        } else if (decimal != null) {
            statement.setBigDecimal(paramIndex, decimal);
        } else {
            super.bindParameter(session, statement, paramType, paramIndex, number);
        }
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        BigDecimal decimal = toExactDecimal(value);
        if (decimal == null || decimal.scale() > 0 || CommonUtils.toInt(type.getScale()) <= MAX_DIGITS - INT_DIGITS) {
            return null;
        }
        return raiseScale(decimal, type.getScale()).toPlainString();
    }

    /**
     * @return null for what is no number, NaN and Infinity
     */
    @Nullable
    private static BigDecimal toColumnDecimal(@Nullable Object value, @Nullable Integer scale) {
        BigDecimal exact = toExactDecimal(value);
        if (exact != null) {
            return raiseScale(exact, scale);
        }
        if (value instanceof Number binary && toShortestDecimal(binary) instanceof BigDecimal decimal) {
            int maxScale = scale == null ? MAX_DIGITS : scale;
            return decimal.scale() > maxScale ? decimal.setScale(maxScale, RoundingMode.HALF_UP) : raiseScale(decimal, scale);
        }
        return null;
    }

    /**
     * Not of binary fractions: they have no scale of their own.
     */
    @Nullable
    private static BigDecimal toExactDecimal(@Nullable Object value) {
        return switch (value) {
            case BigDecimal decimal -> decimal;
            case BigInteger integer -> new BigDecimal(integer);
            case Long number -> BigDecimal.valueOf(number);
            case Integer number -> BigDecimal.valueOf(number);
            case Short number -> BigDecimal.valueOf(number);
            case Byte number -> BigDecimal.valueOf(number);
            case null, default -> null;
        };
    }

    @NotNull
    private static BigDecimal raiseScale(@NotNull BigDecimal value, @Nullable Integer scale) {
        if (scale == null || value.scale() >= scale) {
            return value;
        }
        // The server refuses a value with more digits, so its scale doesn't matter. Zero has no digits to count
        boolean fits = value.signum() == 0 || value.precision() - (long) value.scale() + scale <= MAX_DIGITS;
        return fits ? value.setScale(scale) : value;
    }
}
