/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.mssql.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandlerConfigurable;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.DefaultDataFormatter;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCStringValueHandler;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.math.BigDecimal;
import java.sql.SQLException;

/**
 * money and smallmoney
 *
 * 설계: 값은 서버가 준 글로 둔다. 서버는 통화 기호가 든 글({@code $12.34})도 읽으므로 앱이 읽지 못한 글은 친 그대로 보낸다. 앱의 수 형식이 읽는 글은
 * 그 수로 바꾼다: 서버는 쉼표를 자리 구분으로만 보아 독일어 형식의 {@code 1,5}를 15로 저장한다.
 *
 * 변경 이력:
 * - 2026-12-29 친 글을 사용자의 수 형식으로 읽음(작업 918, docs/chromite/swing-grid-editing.md
 *   "글자를 그대로 보내는 열의 수 형식")
 * - 2027-01-02 수를 지수 없는 글로 보냄: 1천만 이상의 실수를 서버가 거절했다 (작업 1419, docs/chromite/swing-data-transfer.md
 *   "십진수 열로 옮기는 실수")
 */
public class SQLServerMoneyValueHandler extends JDBCStringValueHandler implements DBDValueHandlerConfigurable {

    private static final Log log = Log.getLog(SQLServerMoneyValueHandler.class);

    private static final int MONEY_SCALE = 4;

    private final DBDFormatSettings formatSettings;
    private DBDDataFormatter formatter;

    public SQLServerMoneyValueHandler(@NotNull DBDFormatSettings formatSettings) {
        this.formatSettings = formatSettings;
    }

    @Override
    public void refreshValueHandlerConfiguration(@NotNull DBSTypedObject type) {
        this.formatter = null;
    }

    /**
     * A text is read as the text for a decimal column: the way numbers are written in SQL first, then the user's format. A number
     * becomes a text here already, before {@link #bindParameter} could see that it is one.
     */
    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object instanceof String text && !text.isEmpty()
            && DBValueFormatting.convertStringToNumber(text, BigDecimal.class, getFormatter(type), type, false) instanceof BigDecimal number
        ) {
            return number.toPlainString();
        }
        BigDecimal decimal = SQLServerDecimalValueHandler.toColumnDecimal(object, MONEY_SCALE);
        if (decimal != null) {
            return decimal.toPlainString();
        }
        if (object instanceof Double || object instanceof Float) {
            // The server's message for NaN and infinity doesn't tell the value
            throw new DBCException("Value [" + object + "] is no number that " + type.getTypeName() + " can hold");
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    @NotNull
    private DBDDataFormatter getFormatter(@NotNull DBSTypedObject type) {
        if (formatter == null) {
            try {
                formatter = formatSettings.getDataFormatterProfile().createFormatter(DBDDataFormatter.TYPE_NAME_NUMBER, type);
            } catch (Exception e) {
                log.error("Can't create formatter for money value handler", e); //$NON-NLS-1$
                formatter = DefaultDataFormatter.INSTANCE;
            }
        }
        return formatter;
    }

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
            // The server reads no exponent in a text for money, and the text of a double from 10000000 on has one
            BigDecimal decimal = SQLServerDecimalValueHandler.toColumnDecimal(value, MONEY_SCALE);
            statement.setObject(paramIndex, decimal == null ? value.toString() : decimal.toPlainString());
        }
    }

}