/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.hive.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.CommonUtils;

import java.util.Arrays;

/**
 * 변경 이력:
 * - 2026-12-30 Chromite: 문자열의 작은따옴표와 역슬래시를 역슬래시로 이스케이프하고, DECIMAL에는 언제나 자릿수를 씀
 *   (작업 1358, docs/chromite/model-fixes.md "Hive 열 지우기")
 */
public class HiveSQLDialect extends GenericSQLDialect {

    private static final String[][] DEFAULT_QUOTE_STRINGS = {{"`", "`"}};

    public HiveSQLDialect() {
        super("HiveQL", "hive");
    }

    private static final String[] RESERVED_KEYWORDS = {
            "CONF",
            "EXCHANGE",
            "EXTENDED",
            "DATABASE",
            "IMPORT",
            "MACRO",
            "LESS",
            "PERCENT",
            "REDUCE",
            "TRUNCATE",
            "SHOW",
            "SYNC",
            "VIEWS"
    };

    private static final String[] NON_RESERVED_KEYWORDS = {
            "DEFAULT",
            "AFTER",
            "CASCADE",
            "DATA",
            "DEFINED",
            "INDEX",
            "ISOLATION",
            "KEY",
            "LEVEL",
            "LIMIT",
            "OPTION",
            "RENAME",
            "RESTRICT",
            "SCHEMA",
            "TRANSACTION",
            "VIEW"
    };

    private static final String[] HIVE_EXTRA_FUNCTIONS = {
            "ARRAY_CONTAINS",
            "COALESCE",
            "CURRENT_DATABASE",
            "DATE_ADD",
            "DATE_FORMAT",
            "DATEDIFF",
            "DAY",
            "DAYOFWEEK",
            "HOUR",
            "MINUTE",
            "MONTH",
            "RLIKE",
            "SECOND",
            "SIZE",
            "SUBSTRING_INDEX",
            "TO_DATE",
            "TRUNC",
            "VERSION",
            "YEAR",
            "WEEKOFYEAR"
    };

    private static final String[] HIVE_STRING_FUNCTIONS = {
            "ASCII",
            "CONCAT",
            "GET_JSON_OBJECT",
            "ENCODE",
            "LENGTH",
            "LPAD",
            "LTRIM",
            "REGEXP",
            "REGEXP_EXTRACT",
            "REGEXP_REPLACE",
            "REPLACE",
            "SUBSTR",
            "SUBSTRING",
            "QUOTE"
    };

    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
        for (String keyword : NON_RESERVED_KEYWORDS) {
            removeSQLKeyword(keyword);
        }
        addSQLKeywords(Arrays.asList(RESERVED_KEYWORDS));
        addFunctions(Arrays.asList(HIVE_EXTRA_FUNCTIONS));
        addFunctions(Arrays.asList(HIVE_STRING_FUNCTIONS));
    }

    @Override
    public String[][] getIdentifierQuoteStrings() {
        return DEFAULT_QUOTE_STRINGS;
    }

    @Override
    public char getStringEscapeCharacter() {
        return '\\';
    }

    // Hive reads 'it''s' as two literals side by side, which is its
    @NotNull
    @Override
    public String escapeString(@NotNull String string) {
        return string.replace("\\", "\\\\").replace("'", "\\'");
    }

    @NotNull
    @Override
    public String unEscapeString(@Nullable String string) {
        return CommonUtils.notEmpty(string).replaceAll("\\\\([\\\\'])", "$1");
    }

    @Nullable
    @Override
    public String getColumnTypeModifiers(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject column,
        @NotNull String typeName,
        @NotNull DBPDataKind dataKind
    ) {
        int precision = CommonUtils.toInt(column.getPrecision());
        if (precision > 0 && "DECIMAL".equalsIgnoreCase(typeName)) {
            // The driver gives the type the largest precision (38), so DECIMAL(38,0) would be written as DECIMAL, which is DECIMAL(10,0)
            return "(" + precision + "," + CommonUtils.toInt(column.getScale()) + ")";
        }
        return super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    @Override
    public boolean supportsAlterTableStatement() {
        return false;
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }
}
