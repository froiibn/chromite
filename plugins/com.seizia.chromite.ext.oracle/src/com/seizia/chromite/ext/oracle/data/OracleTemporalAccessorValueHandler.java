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
package com.seizia.chromite.ext.oracle.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.model.data.DBDDataFormatter;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCTemporalAccessorValueHandler;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
import java.sql.Types;
import java.time.format.DateTimeFormatter;

/**
 * Object type support
 *
 * 변경 이력:
 * - 2026-12-27 기원전 날짜의 리터럴과 드라이버의 글에 시대를 씀. 같은 해의 서기 날짜로 읽혔다 (작업 912, docs/chromite/bc-dates.md)
 * - 2026-12-28 드라이버가 만들지 못하거나 다른 날로 주는 1582년 전의 시각을 읽음 ({@link OracleTimestampConverter#readZonedTime}, 작업 1034)
 * - 2026-12-29 시간대가 있는 두 형식의 NULL을 TIMESTAMP로 보냄({@link OracleTimestampConverter#bindNull}, 작업 1202, docs/chromite/model-fixes.md
 *   "Oracle이 받지 않던 NULL")
 */
public class OracleTemporalAccessorValueHandler extends JDBCTemporalAccessorValueHandler {

    private static final DateTimeFormatter DEFAULT_DATETIME_FORMAT = DateTimeFormatter.ofPattern("'TIMESTAMP '''yyyy-MM-dd HH:mm:ss.SSSSSSSSS''");
    // Oracle expects the offset as TZH:TZM, e.g. +03:00
    private static final DateTimeFormatter DEFAULT_DATETIME_TZ_FORMAT = DateTimeFormatter.ofPattern("'TIMESTAMP '''yyyy-MM-dd HH:mm:ss.SSSSSSSSS xxx''");
    private static final DateTimeFormatter DEFAULT_DATE_FORMAT = DateTimeFormatter.ofPattern("'DATE '''yyyy-MM-dd''");
    private static final DateTimeFormatter DEFAULT_TIME_FORMAT = DateTimeFormatter.ofPattern("'TIME '''HH:mm:ss.SSS''");

    public OracleTemporalAccessorValueHandler(DBDFormatSettings formatSettings)
    {
        super(formatSettings);
    }

    @Override
    public Object fetchValueObject(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException {
        if (isZonedType(type) && !session.isUseNativeDateTimeFormat() && resultSet instanceof JDBCResultSet dbResults) {
            try {
                return OracleTimestampConverter.readZonedTime(dbResults, index + 1);
            } catch (SQLException e) {
                throw new DBCException(e, session.getExecutionContext());
            } catch (DBException e) {
                throw new DBCException("Error extracting Oracle TIMESTAMP value", e);
            }
        }
        Object value = super.fetchValueObject(session, resultSet, type, index);
        if (value instanceof String text && resultSet instanceof JDBCResultSet dbResults) {
            try {
                return OracleTimestampConverter.toServerText(text, dbResults, index + 1);
            } catch (SQLException e) {
                log.debug("Can't read the era of a date", e);
            }
        }
        return value;
    }

    @Override
    public void bindValueObject(
        @NotNull DBCSession session,
        @NotNull DBCStatement statement,
        @NotNull DBSTypedObject type,
        int index,
        @Nullable Object value
    ) throws DBCException {
        if (value == null) {
            try {
                OracleTimestampConverter.bindNull((JDBCPreparedStatement) statement, index + 1, type);
            } catch (SQLException e) {
                throw new DBCException(ModelMessages.model_jdbc_exception_could_not_bind_statement_parameter, e);
            }
        } else {
            OracleTimestampConverter.checkSentValue(value, type);
            super.bindValueObject(session, statement, type, index, value);
        }
    }

    @Override
    public Object getValueFromObject(@NotNull DBCSession session, @NotNull DBSTypedObject type, @Nullable Object object, boolean copy, boolean validateValue) throws DBCException {
        if (object != null && object.getClass().getName().startsWith(OracleConstants.TIMESTAMP_CLASS_NAME)) {
            try {
                return OracleTimestampConverter.toValue(object, ((JDBCSession) session).getOriginal());
            } catch (Exception e) {
                throw new DBCException("Error extracting Oracle TIMESTAMP value", e);
            }
        }
        return super.getValueFromObject(session, type, object, copy, validateValue);
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, Object value, @NotNull DBDDisplayFormat format) {
        if (format == DBDDisplayFormat.NATIVE && value instanceof String) {
            if (!((String) value).startsWith("TIMESTAMP")) {
                return "TIMESTAMP'" + value + "'";
            } else {
                return (String) value;
            }
        }
        if (format == DBDDisplayFormat.NATIVE && value != null) {
            value = OracleTimestampConverter.toLiteralValue(value);
            return OracleTimestampConverter.toLiteral(super.getValueDisplayString(column, value, format), value);
        }
        return super.getValueDisplayString(column, value, format);
    }

    @Nullable
    @Override
    public DateTimeFormatter getNativeValueFormat(DBSTypedObject type) {
        switch (type.getTypeID()) {
            case Types.TIMESTAMP:
                return DEFAULT_DATETIME_FORMAT;
            case Types.TIMESTAMP_WITH_TIMEZONE:
            case OracleConstants.DATA_TYPE_TIMESTAMP_WITH_TIMEZONE:
            case OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE:
                return DEFAULT_DATETIME_TZ_FORMAT;
            case Types.TIME:
                return DEFAULT_TIME_FORMAT;
            case Types.TIME_WITH_TIMEZONE:
                return DEFAULT_TIME_TZ_FORMAT;
            case Types.DATE:
                return DEFAULT_DATE_FORMAT;
        }
        return super.getNativeValueFormat(type);
    }

    @NotNull
    @Override
    protected String getFormatterId(DBSTypedObject column) {
        switch (column.getTypeID()) {
            case OracleConstants.DATA_TYPE_TIMESTAMP_WITH_TIMEZONE:
            case OracleConstants.DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE:
                return DBDDataFormatter.TYPE_NAME_TIMESTAMP_TZ;
            default:
                return super.getFormatterId(column);
        }
    }

    @Override
    protected boolean isZonedType(DBSTypedObject type) {
        if (type.getTypeID() == OracleConstants.DATA_TYPE_TIMESTAMP_WITH_TIMEZONE) {
            return true;
        }
        return super.isZonedType(type);
    }

}
