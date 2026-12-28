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

import java.sql.Types;

/**
 * H2 dialect
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 이진 값을 {@code X'…'}로 씀. {@code 0x…}는 H2에서 정수라 짧은 값이 오류 없이 다른 바이트로 저장되었음
 *   (작업 991, docs/chromite/swing-result-generate-sql.md "H2의 이진 값")
 * - 2026-12-28 Chromite: 다른 DB의 긴 글자·이진 열(MySQL MEDIUMTEXT, LONGBLOB 등)을 CLOB·BLOB으로 만듦. {@code VARCHAR(4294967295)}처럼
 *   H2가 받지 않는 길이가 되었다 (작업 1088, docs/chromite/swing-data-transfer.md "최대 형식 길이")
 */
public class H2SQLDialect extends GenericSQLDialect {

    // The longest VARCHAR and VARBINARY of every H2 2.x (https://www.h2database.com/html/datatypes.html); they are kept in memory
    private static final long MAX_VARYING_LENGTH = 1048576;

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
        long maxLength = sourceTypedObject.getMaxLength();
        if (converted != null || sourceDialect instanceof H2SQLDialect || targetTypeProvider == null || maxLength <= MAX_VARYING_LENGTH) {
            return converted;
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
