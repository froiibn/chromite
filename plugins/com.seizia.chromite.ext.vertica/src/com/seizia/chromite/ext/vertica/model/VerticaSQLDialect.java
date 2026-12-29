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
package com.seizia.chromite.ext.vertica.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.ext.vertica.VerticaConstants;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLExpressionFormatter;
import com.seizia.chromite.model.sql.parser.rules.SQLDollarQuoteRule;
import com.seizia.chromite.model.text.TextUtils;
import com.seizia.chromite.model.text.parser.TPRule;
import com.seizia.chromite.model.text.parser.TPRuleProvider;
import org.jkiss.utils.CommonUtils;

import java.util.Arrays;

/**
 * Vertica SQL dialect
 * <p>
 * 변경 이력:
 * - 2026-12-29 {@link #isSameColumnName}: 따옴표 안의 이름도 대소문자를 가리지 않음 (작업 1320,
 *   docs/chromite/swing-data-transfer.md "대상이 같은 이름으로 보는 두 열")
 */
public class VerticaSQLDialect extends GenericSQLDialect implements TPRuleProvider {

    private static final String[][] VERTICA_BEGIN_END_BLOCK = new String[][]{
            {SQLConstants.BLOCK_BEGIN, SQLConstants.BLOCK_END},
            {SQLConstants.KEYWORD_CASE, SQLConstants.BLOCK_END},
            {"LOOP", SQLConstants.BLOCK_END + " LOOP"}
    };

    private static String[] EXEC_KEYWORDS = {"CALL"};

    private static final String[] VERTICA_BLOCK_HEADERS = new String[]{
        "DECLARE"
    };
    private static String[] VERTICA_KEYWORDS = new String[]{
        // SELECT * FROM keywords WHERE reserved = 'R'
        "BIT",
        "CACHE",
        "COMMENT",
        "CORRELATION",
        "ENCODED",
        "FLEX",
        "ILIKE",
        "ILIKEB",
        "INTERVALYM",
        "ISNULL",
        "KSAFE",
        "LIKEB",
        "MINUS",
        "MONEY",
        "NCHAR",
        "NOTNULL",
        "NULLSEQUAL",
        "OFFSET",
        "PINNED",
        "PROJECTION",
        "SMALLDATETIME",
        "TEXT",
        "TIMESERIES",
        "TIMEZONE",
        "TINYINT",
        "UUID",
        "VARCHAR2",
        "EXPLAIN",
        "VERBOSE",
        "JSON"
    };

    private static String[] VERTICA_FUNCTIONS = new String[]{
            "CURRENT_DATABASE",
            "CURRENT_SCHEMA",
            "DATEDIFF",
            "DATETIME",
            "DECODE"
    };

    public VerticaSQLDialect() {
        super("Vertica", "vertica");
    }

    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
        addSQLKeywords(Arrays.asList(VERTICA_KEYWORDS));
        addFunctions(Arrays.asList(VERTICA_FUNCTIONS));
    }

    @NotNull
    @Override
    public String[] getExecuteKeywords() {
        return EXEC_KEYWORDS;
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    public String[][] getIdentifierQuoteStrings() {
        return BasicSQLDialect.DEFAULT_IDENTIFIER_QUOTES;
    }

    @Nullable
    @Override
    public SQLExpressionFormatter getCaseInsensitiveExpressionFormatter(@NotNull DBCLogicalOperator operator) {
        if (operator == DBCLogicalOperator.LIKE) {
            return (left, right) -> left + " ILIKE " + right;
        }
        return super.getCaseInsensitiveExpressionFormatter(operator);
    }

    @Override
    public String[][] getBlockBoundStrings() {
        return VERTICA_BEGIN_END_BLOCK;
    }

    @Override
    public String[] getBlockHeaderStrings() {
        return VERTICA_BLOCK_HEADERS;
    }

    @NotNull
    @Override
    public TPRule[] extendRules(@Nullable DBPDataSourceContainer dataSource, @NotNull RulePosition position) {
        if (position == RulePosition.INITIAL || position == RulePosition.PARTITION) {
            return new TPRule[] {
                new SQLDollarQuoteRule(
                    position == RulePosition.PARTITION,
                    true,
                    false, // actually Vertica supports named dollar-strings, why are we ignoring it?
                    dataSource == null || CommonUtils.toBoolean(
                        dataSource.getConnectionConfiguration().getProviderProperty(VerticaConstants.PROP_DOLLAR_QUOTES_AS_STRING)
                    )
                )
            };
        }
        return new TPRule[0];
    }

    @Override
    public boolean supportsInsertAllDefaultValuesStatement() {
        return true;
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode() {
        return MultiValueInsertMode.GROUP_ROWS;
    }

    /**
     * Vertica ignores the case of quoted names too.
     */
    @Override
    public boolean isSameColumnName(@NotNull String first, @NotNull String second) {
        return first.equalsIgnoreCase(second);
    }
}
