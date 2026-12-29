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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.data.DBDNumberTextHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStringValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.SQLException;
import java.sql.Types;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * JDBC strict string value handler.
 *
 * 설계: 서버는 money를 {@code lc_monetary}의 형식으로만 준다({@code $1,234.50}, {@code 1.234,50 €}). 글에는 금액의 숫자가 모두 있으므로 구분
 * 기호를 해석하지 않는다. 소수 자릿수와 음수 표시만 서버가 1과 -1을 쓴 글에서 안다.
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: 금액을 수로 읽음({@link #getNumberReader}). 다른 DB의 수 열이 글을 거절했다 (작업 909,
 *   docs/chromite/swing-data-transfer.md "PostgreSQL의 money")
 */
public class PostgreMoneyValueHandler extends JDBCStringValueHandler implements DBDNumberTextHandler {

    public static final PostgreMoneyValueHandler INSTANCE = new PostgreMoneyValueHandler();

    private static final String SAMPLES_QUERY = "SELECT 1::pg_catalog.money::text, (-1)::pg_catalog.money::text";
    private static final Pattern NOT_DIGITS_PATTERN = Pattern.compile("[^0-9]+");
    // From the first digit to the last one, with the separators of the locale
    private static final Pattern NUMBER_PATTERN = Pattern.compile("[0-9](?:.*[0-9])?", Pattern.DOTALL);

    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index)
        throws SQLException
    {
        return resultSet.getString(index);
    }

    @Override
    public void bindParameter(@NotNull JDBCSession session, @NotNull JDBCPreparedStatement statement, @NotNull DBSTypedObject paramType, int paramIndex, Object value) throws SQLException {
        if (value == null) {
            statement.setNull(paramIndex, paramType.getTypeID());
        } else {
            statement.setObject(paramIndex, value.toString(), Types.OTHER);
        }
    }

    @Nullable
    @Override
    public Function<String, BigDecimal> getNumberReader(@NotNull DBCSession session) throws DBCException {
        try (JDBCPreparedStatement statement = ((JDBCSession) session).prepareStatement(SAMPLES_QUERY);
             JDBCResultSet resultSet = statement.executeQuery()
        ) {
            return resultSet.next() ? getNumberReader(resultSet.getString(1), resultSet.getString(2)) : null;
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    /**
     * @param one         1 as the server writes it: $1.00
     * @param negativeOne -1 as the server writes it: -$1.00
     */
    @Nullable
    private static Function<String, BigDecimal> getNumberReader(@NotNull String one, @NotNull String negativeOne) {
        String digits = getDigits(one);
        String form = getForm(one);
        String negativeForm = getForm(negativeOne);
        if (!digits.matches("10*") || !digits.equals(getDigits(negativeOne)) || form.equals(negativeForm)) {
            return null;
        }
        int scale = digits.length() - 1;
        return text -> {
            String valueForm = getForm(text);
            String valueDigits = getDigits(text);
            boolean negative = valueForm.equals(negativeForm);
            if (valueDigits.length() <= scale || !negative && !valueForm.equals(form)) {
                return null;
            }
            BigDecimal number = new BigDecimal(new BigInteger(valueDigits), scale);
            return negative ? number.negate() : number;
        };
    }

    @NotNull
    private static String getDigits(@NotNull String text) {
        return NOT_DIGITS_PATTERN.matcher(text).replaceAll("");
    }

    /**
     * The text around the number: the currency and the sign.
     */
    @NotNull
    private static String getForm(@NotNull String text) {
        return NUMBER_PATTERN.matcher(text).replaceFirst("0");
    }

}