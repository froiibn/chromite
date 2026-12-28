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
package com.seizia.chromite.ext.h2.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.data.formatters.BinaryFormatterHexString;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLScriptVariableScope;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.Types;
import java.util.Locale;

/**
 * H2 dialect
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 이진 값을 {@code X'…'}로 씀. {@code 0x…}는 H2에서 정수라 짧은 값이 오류 없이 다른 바이트로 저장되었음
 *   (작업 991, docs/chromite/swing-result-generate-sql.md "H2의 이진 값")
 * - 2026-12-28 Chromite: 다른 DB의 긴 글자·이진 열(MySQL MEDIUMTEXT, LONGBLOB 등)을 CLOB·BLOB으로 만듦. {@code VARCHAR(4294967295)}처럼
 *   H2가 받지 않는 길이가 되었다 (작업 1088, docs/chromite/swing-data-transfer.md "최대 형식 길이")
 * - 2026-12-28 Chromite: 다른 DB에만 있는 형식의 값이 말없이 바뀌지 않게 함. Oracle DATE는 시각을, TIME은 소수 초를, timestamptz는 시간대를
 *   잃고, 비트열은 수가 되고, ENUM과 SET에는 빈칸이 붙었다. XML과 JSON은 이진 열이 되었다 (작업 903, docs/chromite/swing-data-transfer.md
 *   "원본에만 있는 형식")
 * - 2026-12-28 Chromite: MySQL YEAR와 SQL Server tinyint(0~255)는 SMALLINT. TIMESTAMP와 TINYINT가 값을 거절했다 (작업 903,
 *   docs/chromite/swing-data-transfer.md "대상이 거절하던 형식")
 * - 2026-12-29 Chromite: DEC에도 자릿수를 쓰고, 정밀도만 있는 DECIMAL(5)의 정밀도를 지킴 (작업 1151, docs/chromite/swing-data-transfer.md "H2의 DECIMAL")
 */
public class H2SQLDialect extends GenericSQLDialect {

    // The longest VARCHAR and VARBINARY of every H2 2.x (https://www.h2database.com/html/datatypes.html); they are kept in memory
    private static final long MAX_VARYING_LENGTH = 1048576;
    // More characters than a value of any other database here has
    private static final int MAX_TEXT_LENGTH = 1073741823;
    private static final String TYPE_TIME = "TIME";
    private static final String SQLSERVER_DIALECT_ID = "sqlserver"; //$NON-NLS-1$

    @NotNull
    @Override
    public SQLScriptVariableScope getScriptVariableScope() {
        return SQLScriptVariableScope.SESSION;
    }

    public H2SQLDialect() {
        super("H2", "h2");
    }

    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode() {
        return MultiValueInsertMode.GROUP_ROWS;
    }

    @Nullable
    @Override
    public String convertExternalDataType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject sourceTypedObject,
        @Nullable DBPDataTypeProvider targetTypeProvider
    ) {
        String converted = super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
        if (converted != null || sourceDialect instanceof H2SQLDialect || targetTypeProvider == null) {
            return converted;
        }
        String foreignType = getTypeOfForeignType(sourceDialect, sourceTypedObject, targetTypeProvider);
        long maxLength = sourceTypedObject.getMaxLength();
        if (foreignType != null || maxLength <= MAX_VARYING_LENGTH) {
            return foreignType;
        }
        String typeName = switch (sourceTypedObject.getDataKind()) {
            case STRING -> getLocalTypeName(targetTypeProvider, "CHARACTER LARGE OBJECT", "CLOB");
            case BINARY -> getLocalTypeName(targetTypeProvider, "BINARY LARGE OBJECT", "BLOB");
            case CONTENT -> switch (sourceTypedObject.getTypeID()) {
                case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY ->
                    getLocalTypeName(targetTypeProvider, "BINARY LARGE OBJECT", "BLOB");
                case Types.CLOB, Types.NCLOB, Types.LONGVARCHAR, Types.LONGNVARCHAR ->
                    getLocalTypeName(targetTypeProvider, "CHARACTER LARGE OBJECT", "CLOB");
                default -> null;
            };
            default -> null;
        };
        // With the length the table's own statement writes: Schema Compare would show the new column as different otherwise
        return typeName == null || maxLength >= Integer.MAX_VALUE ? typeName : typeName + "(" + maxLength + ")";
    }

    /**
     * The type for a type whose values the type of the same name or kind would change without a message.
     */
    @Nullable
    private static String getTypeOfForeignType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject source,
        @NotNull DBPDataTypeProvider targetTypeProvider
    ) {
        String moneyModifiers = DBStructUtils.getMoneyModifiers(source);
        if (moneyModifiers != null) {
            return addModifiers(getLocalTypeName(targetTypeProvider, "NUMERIC", "DECIMAL"), moneyModifiers);
        }
        Integer textLength = DBStructUtils.getForeignTextLength(source, targetTypeProvider);
        if (textLength != null) {
            return textLength > 0 && textLength <= MAX_VARYING_LENGTH
                ? addModifiers(getLocalTypeName(targetTypeProvider, "CHARACTER VARYING", "VARCHAR"), "(" + textLength + ")")
                : getLongTextType(source, targetTypeProvider);
        }
        if (DBStructUtils.isEnumOrSet(source) && source.getMaxLength() > 0) {
            return addModifiers(getLocalTypeName(targetTypeProvider, "CHARACTER VARYING", "VARCHAR"), "(" + source.getMaxLength() + ")");
        }
        String typeName = CommonUtils.notEmpty(source.getTypeName()).toLowerCase(Locale.ENGLISH);
        if (source.getDataKind() == DBPDataKind.CONTENT && source.getMaxLength() <= MAX_VARYING_LENGTH && (
            source.getTypeID() == Types.CLOB || source.getTypeID() == Types.NCLOB || source.getTypeID() == Types.SQLXML ||
            typeName.equals("json") || typeName.equals("jsonb"))
        ) {
            return getLongTextType(source, targetTypeProvider);
        }
        if (typeName.equals("year") || typeName.equals("tinyint") && SQLSERVER_DIALECT_ID.equals(sourceDialect.getDialectId())) {
            // MySQL reads YEAR as a number. SQL Server's tinyint goes up to 255
            return getLocalTypeName(targetTypeProvider, "SMALLINT");
        }
        if (source.getTypeID() == Types.TIME) {
            // TIME without a precision rounds to seconds
            return addModifiers(getLocalTypeName(targetTypeProvider, TYPE_TIME), "(6)");
        }
        if (typeName.equals("date") && source.getTypeID() == Types.TIMESTAMP) {
            // Oracle DATE has a time
            return getLocalTypeName(targetTypeProvider, "TIMESTAMP");
        }
        return DBStructUtils.isTimestampWithTimeZone(source) ? getLocalTypeName(targetTypeProvider, "TIMESTAMP WITH TIME ZONE") : null;
    }

    /**
     * A CLOB for every value of the source. The statement for a new table adds the length of the source's column to a type
     * without one, and that isn't the length of the text: 8200 for an Oracle JSON, 1 for an object type.
     */
    @Nullable
    private static String getLongTextType(@NotNull DBSTypedObject source, @NotNull DBPDataTypeProvider targetTypeProvider) {
        String typeName = getLocalTypeName(targetTypeProvider, "CHARACTER LARGE OBJECT", "CLOB");
        return source.getMaxLength() > 0 ? addModifiers(typeName, "(" + MAX_TEXT_LENGTH + ")") : typeName;
    }

    @Override
    public String getColumnTypeModifiers(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject column,
        @NotNull String typeName,
        @NotNull DBPDataKind dataKind
    ) {
        if (typeName.equalsIgnoreCase(TYPE_TIME)) {
            // H2 gives the digits of a column's seconds as its scale, a type text TIME(6) sets the precision only
            int digits = CommonUtils.toInt(column.getScale() == null ? column.getPrecision() : column.getScale());
            return digits > 0 ? "(" + digits + ")" : null;
        }
        if (isDecimalName(typeName)) {
            String modifiers = super.getColumnTypeModifiers(dataSource, column, "DECIMAL", dataKind); //$NON-NLS-1$
            int precision = CommonUtils.toInt(column.getPrecision());
            // DECIMAL(5) as the user wrote it: the generic code writes a precision with a scale only
            return modifiers == null && precision > 0 && column.getScale() == null ? "(" + precision + ")" : modifiers;
        }
        return super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    /**
     * The names of NUMERIC that the type list of H2 2.x does not have.
     */
    static boolean isDecimalName(@NotNull String typeName) {
        return switch (typeName.toUpperCase(Locale.ENGLISH)) {
            case "DECIMAL", "DEC", "NUMBER" -> true; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            default -> false;
        };
    }

    @Nullable
    private static String addModifiers(@Nullable String typeName, @NotNull String modifiers) {
        return typeName == null ? null : typeName + modifiers;
    }

    /**
     * The first name is that of H2 2.x, the second that of 1.x.
     */
    @Nullable
    private static String getLocalTypeName(@NotNull DBPDataTypeProvider typeProvider, @NotNull String... names) {
        for (String name : names) {
            DBSDataType type = typeProvider.getLocalDataType(name);
            if (type != null) {
                return type.getTypeName();
            }
        }
        return null;
    }

    // 0x0102 is the integer 258 in H2 and would be stored as four bytes
    @NotNull
    @Override
    public DBDBinaryFormatter getNativeBinaryFormatter() {
        return BinaryFormatterHexString.INSTANCE;
    }
}
