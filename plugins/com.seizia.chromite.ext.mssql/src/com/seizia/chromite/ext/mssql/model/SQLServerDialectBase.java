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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.model.GenericFunctionResultType;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mssql.model.generic.SQLServerGenericProcedure;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCSQLDialect;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialectDDLExtension;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.SQLDialectSchemaController;
import com.seizia.chromite.model.sql.SQLScriptVariableScope;
import com.seizia.chromite.model.sql.parser.rules.SQLMultiWordRule;
import com.seizia.chromite.model.sql.parser.rules.SQLVariableRule;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameterKind;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import com.seizia.chromite.model.text.parser.TPRule;
import com.seizia.chromite.model.text.parser.TPRuleProvider;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * T-SQL dialect base of SQL Server and Sybase
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: {@link #isCallStatementTarget}에서 스칼라 함수(FN, FS)도 EXEC 대상으로 둠. 자동완성이 EXEC 뒤에
 *   프로시저와 함께 제안한다 (docs/chromite/swing-sql-completion.md)
 * - 2026-12-02 Chromite: {@link #generateStoredProcedureCall}(SQL 생성 ▸ CALL)이 SSMS "Execute Stored Procedure"처럼 프로시저마다
 *   {@code USE} 배치와 호출 배치를 {@code GO}로 끝낸다. 프로시저 여럿의 글이 한 배치에 {@code @return_value}를 두 번 선언해 134 오류였다.
 *   OUTPUT 매개 변수는 변수로 넘기고(빠지면 201 오류), 함수는 EXEC 대신 SELECT로 부른다
 *   (앱 변경 #215, docs/chromite/swing-explorer-object-actions.md "SQL 생성 ▸ CALL의 SQL Server 글")
 * - 2026-12-06 Chromite: {@link #generateStoredProcedureCall}의 DB·스키마·루틴 이름을 {@link #quoteIdentifier}로 씀. 손으로 {@code [}·{@code ]}를
 *   둘러 이름의 {@code ]}가 겹쳐지지 않아 {@code USE}가 911, 호출이 102로 실패했다 (앱 변경 265, docs/chromite/model-fixes.md)
 * - 2026-12-20 Chromite: {@link #getColumnTypeModifiers}가 8000보다 긴 길이만 {@code (MAX)}로 쓰고, 일반 공급자의 SQL Server(2005 이상)도
 *   {@code (MAX)}를 씀. 일반 모델은 {@code nvarchar(max)}를 {@code nvarchar(8000)}으로 써 DDL이 2717로 실패했고, 두 모델 모두
 *   {@code varchar(8000)}·{@code varbinary(8000)}을 {@code (MAX)}로 썼다 (결함 551, docs/chromite/model-fixes.md "일반 SQL Server 모델의 열 길이와 정렬 규칙")
 * - 2026-12-20 Chromite: {@link #generateStoredProcedureCall}이 일반 모델의 스칼라 함수를 {@code SELECT f(…)}로 부름(카탈로그의 종류). 일반 모델이
 *   모든 루틴을 테이블 반환 함수로 읽어 {@code SELECT * FROM f(…)}(208 오류)였다 (결함 558, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 루틴 종류와 매개변수")
 * - 2026-12-26 Chromite: {@code ]]}를 되돌리던 {@code getUnquotedIdentifier}를 지움. 공통 방언이 모든 따옴표에서 되돌리고, 이 메서드는 대괄호가
 *   없는 이름의 {@code ]]}까지 줄였다 (결함 732, docs/chromite/model-fixes.md "따옴표가 든 이름 벗기기")
 * - 2026-12-26 Chromite: T-SQL의 저장점 문장(작업 751, docs/chromite/transactions.md "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능")
 * - 2026-12-27 Chromite: {@link #escapeString}이 줄바꿈 앞 역슬래시를 지킴. 서버가 둘을 줄 이음으로 지워, 만든 SQL의 값이 말없이 달랐다
 *   (작업 857, docs/chromite/model-fixes.md "SQL Server 문자열의 줄 이음")
 * - 2026-12-28 Chromite: {@link #isObjectNamePlain}: SQL Server의 이름은 대괄호나 큰따옴표로 시작하고 끝나도 그것이 이름의 글자다. Sybase,
 *   Babelfish와 예전 일반 드라이버의 연결은 확인하지 못해 그대로다 (작업 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-28 Chromite: Babelfish인지를 드라이버가 아니라 서버의 답으로 (작업 954, docs/chromite/sqlserver-server-kind.md)
 * - 2026-12-28 Chromite: {@link #getColumnTypeModifiers}가 {@code xml}에 길이를 쓰지 않음. Oracle XMLTYPE 열을 옮길 때 원본의 길이가 붙은
 *   {@code xml(2000)}을 서버가 거절했다 (작업 903, docs/chromite/swing-data-transfer.md "원본에만 있는 형식")
 * - 2026-12-29 Chromite: {@link #getDefaultMultiValueInsertMode}: Sybase와 2008 전의 SQL Server는 INSERT 하나가 한 행만 받는다고 답함. SQL 내보내기의
 *   파일이 실행되지 않는다 (작업 1075, docs/chromite/swing-data-transfer.md "SQL 내보내기의 문장당 행 수")
 * - 2026-12-30 Chromite: EXEC 스크립트의 매개변수 주석은 형식 이름에 줄바꿈이 있어도 한 줄 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public abstract class SQLServerDialectBase extends JDBCSQLDialect implements TPRuleProvider, SQLDialectDDLExtension, SQLDialectSchemaController {

    private static final String[][] TSQL_BEGIN_END_BLOCK = new String[][]{
        {SQLConstants.BLOCK_BEGIN, SQLConstants.BLOCK_END}
    };
    public static final String AUTO_INCREMENT_KEYWORD = "IDENTITY";

    private static final String[] SQLSERVER_EXTRA_KEYWORDS = new String[]{
        "LOGIN",
        "TOP",
        "SYNONYM",
        "PERSISTED",
        "NOLOCK"
    };

    private static final String[][] SQLSERVER_QUOTE_STRINGS = {
        {"[", "]"},
        {"\"", "\""},
    };
    private static final String[][] SYBASE_LEGACY_QUOTE_STRINGS = {
        {"\"", "\""},
    };

    private static final String[] EXEC_KEYWORDS = {"CALL", "EXEC", "EXECUTE"};

    private static final String[] PLAIN_TYPE_NAMES = {
        SQLServerConstants.TYPE_GEOGRAPHY,
        SQLServerConstants.TYPE_GEOMETRY,
        SQLServerConstants.TYPE_TIMESTAMP,
        SQLServerConstants.TYPE_IMAGE,
        SQLServerConstants.TYPE_XML,
    };

    private static final String[] SQLSERVER_FUNCTIONS_DATETIME = new String[] {
        "CURRENT_TIMEZONE",
        "DATEPART",
        "DATEADD",
        "DATEDIFF",
        "DATEDIFF_BIG",
        "DATEFROMPARTS",
        "DATENAME",
        "DATETIMEFROMPARTS",
        "EOMONTH",
        "GETDATE",
        "GETUTCDATE",
        "ISDATE",
        "SYSDATETIMEOFFSET",
        "SYSUTCDATETIME",
        "SMALLDATETIMEFROMPARTS",
        "SWITCHOFFSET",
        "TIMEFROMPARTS",
        "TODATETIMEOFFSET"
    };

    private JDBCDataSource dataSource;
    private boolean isSqlServer;
    private boolean lineContinuation;

    protected SQLServerDialectBase(String name, String id) {
        super(name, id);
    }

    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
        super.addSQLKeywords(Arrays.asList(SQLSERVER_EXTRA_KEYWORDS));
        this.dataSource = dataSource;
        this.isSqlServer = SQLServerUtils.isDriverSqlServer(dataSource.getContainer().getDriver());
        // Babelfish keeps the backslash and the break as characters of the literal
        this.lineContinuation = isSqlServer && !SQLServerUtils.isBabelfish(dataSource);
        setObjectNamePlain(dataSource instanceof SQLServerDataSource
            && !SQLServerUtils.isBabelfish(dataSource));

        addFunctions(Arrays.asList(SQLSERVER_FUNCTIONS_DATETIME));
        addFunctions(Collections.singleton("SQL_VARIANT"));
    }

    @NotNull
    @Override
    public String[] getScriptDelimiters() {
        return new String[]{";", "GO"};
    }

    @NotNull
    @Override
    public String[] getBatchDelimiters() {
        return new String[] {"GO"};
    }

    @NotNull
    @Override
    public String getSavepointQuery(@NotNull String name) {
        return "SAVE TRANSACTION " + name; //$NON-NLS-1$
    }

    @NotNull
    @Override
    public String getRollbackToSavepointQuery(@NotNull String name) {
        return "ROLLBACK TRANSACTION " + name; //$NON-NLS-1$
    }

    @Nullable
    @Override
    public String getReleaseSavepointQuery(@NotNull String name) {
        return null;
    }

    @NotNull
    @Override
    public SQLScriptVariableScope getScriptVariableScope() {
        return SQLScriptVariableScope.BATCH;
    }

    @Override
    public boolean validIdentifierPart(char c, boolean quoted) {
        // SQL Server: All extra characters can be used in unquoted form
        return Character.isLetter(c) || Character.isDigit(c) || c == '_' || validCharacters.indexOf(c) != -1;

    }

    @NotNull
    @Override
    public String[] getExecuteKeywords() {
        return EXEC_KEYWORDS;
    }

    @NotNull
    @Override
    public String[] getParametersPrefixes() {
        return super.getParametersPrefixes();
        // Do not use @ as prefix - it can be used as a regular SQL construct (#5674)
        //return new String[] { "@" };
    }

    @Override
    public boolean isDelimiterAfterQuery() {
        return isSqlServer;
    }

    @Override
    public boolean needsDelimiterFor(String firstKeyword, String lastKeyword) {
        return SQLConstants.KEYWORD_MERGE.equalsIgnoreCase(firstKeyword) && lastKeyword != null;
    }

    @Override
    public boolean supportsSubqueries() {
        return true;
    }

    @Override
    public boolean supportsAliasInSelect() {
        return true;
    }

    @Override
    public boolean supportsNestedComments() {
        return true;
    }

    public String[][] getIdentifierQuoteStrings() {
        if (dataSource != null && !isSqlServer && !dataSource.isServerVersionAtLeast(12, 6)) {
            // Old Sybase doesn't support square brackets - #7755
            return SYBASE_LEGACY_QUOTE_STRINGS;
        }
        // allow wider syntax by default
        return SQLSERVER_QUOTE_STRINGS;
    }

    @Override
    public String[][] getBlockBoundStrings() {
        return TSQL_BEGIN_END_BLOCK;
    }

    @NotNull
    @Override
    public MultiValueInsertMode getDefaultMultiValueInsertMode() {
        if (dataSource == null) {
            return super.getDefaultMultiValueInsertMode();
        }
        if (!isSqlServer) {
            return MultiValueInsertMode.SINGLE_ROW;
        }
        if (dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2008_VERSION_MAJOR, 0)) {
            return MultiValueInsertMode.GROUP_ROWS;
        }
        // A version that could not be read is 0
        return dataSource.isServerVersionAtLeast(1, 0) ? MultiValueInsertMode.SINGLE_ROW : super.getDefaultMultiValueInsertMode();
    }

    @Override
    public String getColumnTypeModifiers(
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject column,
        @NotNull String typeName,
        @NotNull DBPDataKind dataKind
    ) {
        String lowerTypeName = typeName.toLowerCase(Locale.ENGLISH); // Workaround for generic data types
        if (dataKind == DBPDataKind.DATETIME || lowerTypeName.equals(SQLServerConstants.TYPE_DATETIMEOFFSET)) {
            // The datetimeoffset is the DATE type with the String data kind. Uses scale for the length property as other DATE types.
            switch (lowerTypeName) {
                case SQLServerConstants.TYPE_DATETIME2:
                case SQLServerConstants.TYPE_TIME:
                case SQLServerConstants.TYPE_DATETIMEOFFSET: {
                    Integer scale = column.getScale();
                    if (scale != null && scale >= 0 && scale < 7) {
                        return "(" + scale + ')';
                    }
                }
            }
        } else if (dataKind == DBPDataKind.STRING || dataKind == DBPDataKind.BINARY) {
            switch (lowerTypeName) {
                case SQLServerConstants.TYPE_BINARY:
                case SQLServerConstants.TYPE_CHAR:
                case SQLServerConstants.TYPE_NCHAR:
                case SQLServerConstants.TYPE_VARCHAR:
                case SQLServerConstants.TYPE_NVARCHAR:
                case SQLServerConstants.TYPE_SQL_VARIANT:
                case SQLServerConstants.TYPE_VARBINARY: {
                    long maxLength = column.getMaxLength();
                    int maxStringLength = CommonUtils.toInt(dataSource.getDataSourceFeature(DBPDataSource.FEATURE_MAX_STRING_LENGTH));
                    if (maxLength == 0) {
                        return null;
                    } else if (maxLength == -1 || maxLength > maxStringLength) {
                        // Longer than the largest declared length (8000): a MAX column, -1 in the catalog, the largest int
                        // in JDBC column metadata
                        if (supportsMaxLength(dataSource)) {
                            return "(MAX)";
                        } else {
                            return "(" + maxStringLength + ")";
                        }
                    } else {
                        return "(" + maxLength + ")";
                    }
                }
                case SQLServerConstants.TYPE_TEXT:
                case SQLServerConstants.TYPE_NTEXT:
                    // text and ntext don't have max length
                default:
                    return null;
            }
        } else if (ArrayUtils.contains(PLAIN_TYPE_NAMES, typeName)) {
            return null;
        } else if (dataKind == DBPDataKind.NUMERIC &&
            (SQLServerConstants.TYPE_NUMERIC.equals(lowerTypeName) || SQLServerConstants.TYPE_DECIMAL.equals(lowerTypeName))) {
            // numeric and decimal - are synonyms in sql server
            // The numeric precision has a range from 1 to 38. The default precision is 38.
            // The scale has a range from 0 to p (precision). The scale can be specified only if the precision is specified. By default, the scale is zero
            Integer precision = column.getPrecision();
            if (precision == null) {
                precision = 18; // Standard precision value for numeric/decimal types
            }
            if (precision < 1 || precision > SQLServerConstants.MAX_NUMERIC_PRECISION) {
                precision = SQLServerConstants.MAX_NUMERIC_PRECISION;
            }
            Integer scale = column.getScale();
            if (scale == null) {
                scale = 0; // Standard scale value for numeric/decimal types
            }
            if (scale > precision) {
                scale = precision;
            }
            return "(" + precision + "," + scale + ")";
        }

        return super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }

    /**
     * {@code (MAX)} lengths came with SQL Server 2005. Sybase has none: a longer column is written with its largest length.
     */
    private static boolean supportsMaxLength(@NotNull DBPDataSource dataSource) {
        return dataSource instanceof SQLServerDataSource
            || (dataSource instanceof JDBCDataSource jdbcDataSource
                && SQLServerUtils.isDriverSqlServer(jdbcDataSource.getContainer().getDriver())
                && jdbcDataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR, 0));
    }

    /**
     * The script of SSMS "Execute Stored Procedure" for one routine, ending its last batch with {@code GO}, so that the
     * scripts of several routines (Generate SQL ▸ CALL) follow one another in one text: the {@code USE} batch of the
     * routine's database, then {@code @return_value} and a variable per OUTPUT parameter, the {@code EXEC} with
     * {@code :name} placeholders for the IN values, and the SELECT of the variables. A function is called with SELECT.
     */
    @Override
    public void generateStoredProcedureCall(
        StringBuilder sql,
        DBSProcedure proc,
        Collection<? extends DBSProcedureParameter> parameters,
        boolean castParams
    ) {
        List<DBSProcedureParameter> inParameters = new ArrayList<>();
        int maxParamLength = getMaxParameterLength(parameters, inParameters);
        // IN parameters take a value, OUTPUT parameters a variable of their own (SSMS "Execute Stored Procedure")
        List<DBSProcedureParameter> callParameters = new ArrayList<>();
        List<DBSProcedureParameter> outParameters = new ArrayList<>();
        for (DBSProcedureParameter parameter : parameters) {
            if (inParameters.contains(parameter)) {
                callParameters.add(parameter);
            } else if (isOutputVariable(parameter)) {
                callParameters.add(parameter);
                outParameters.add(parameter);
            }
        }
        // Bracketed as SSMS writes them, with a ']' in the name doubled ([a]]b]), so that any database, schema or routine name runs
        String[][] quoteStrings = getIdentifierQuoteStrings();
        sql.append("USE ").append(quoteIdentifier(proc.getContainer().getParentObject().getName(), quoteStrings)).append('\n');
        sql.append("GO\n\n");
        String procName = quoteIdentifier(proc.getContainer().getName(), quoteStrings) + "." + quoteIdentifier(proc.getName(), quoteStrings);
        if (proc.getProcedureType() == DBSProcedureType.FUNCTION) {
            // EXEC runs scalar functions only, and its int @return_value can't hold other result types: SELECT, as SSMS
            // "Script Function as SELECT To"
            StringBuilder arguments = new StringBuilder();
            for (DBSProcedureParameter parameter : inParameters) {
                if (!arguments.isEmpty()) {
                    arguments.append(", ");
                }
                arguments.append(':').append(CommonUtils.escapeIdentifier(parameter.getName()));
            }
            if (isScalarFunction(proc)) {
                sql.append("SELECT\t").append(procName).append("(").append(arguments).append(") AS 'Return Value'\n");
            } else {
                sql.append("SELECT\t* FROM ").append(procName).append("(").append(arguments).append(")\n");
            }
            sql.append("GO\n\n");
            return;
        }
        sql.append("DECLARE @return_value int\n");
        for (DBSProcedureParameter parameter : outParameters) {
            sql.append("DECLARE ").append(parameter.getName()).append(' ').append(getDeclaredTypeName(parameter)).append('\n');
        }
        sql.append("\nEXEC\t@return_value = ").append(procName).append("\n");
        for (int i = 0; i < callParameters.size(); i++) {
            DBSProcedureParameter parameter = callParameters.get(i);
            String name = parameter.getName();
            if (outParameters.contains(parameter)) {
                sql.append("\t\t").append(name).append(" = ").append(name).append(" OUTPUT");
                sql.append(i < (callParameters.size() - 1) ? ",\n" : "\n");
                continue;
            }
            sql.append("\t\t").append(name).append(" = :").append(CommonUtils.escapeIdentifier(name));
            if (i < (callParameters.size() - 1)) {
                sql.append(", ");
            } else {
                sql.append(" ");
            }
            int width = maxParamLength + 70 - name.length() / 2;
            // A line break in a user-defined type's name would end the comment
            String typeName = CommonUtils.getSingleLineString(parameter.getParameterType().getFullTypeName());
            sql.append(CommonUtils.fixedLengthString("-- put the " + name + " parameter value instead of '?' (" + typeName + ")\n", width));
        }
        if (!outParameters.isEmpty()) {
            StringBuilder values = new StringBuilder();
            for (DBSProcedureParameter parameter : outParameters) {
                if (!values.isEmpty()) {
                    values.append(", ");
                }
                values.append(parameter.getName()).append(" AS N'").append(parameter.getName()).append("'");
            }
            sql.append("\nSELECT\t").append(values).append("\n");
        }
        sql.append("\nSELECT\t'Return Value' = @return_value\n");
        // Each procedure's call is a batch of its own: the CALL of several procedures declares @return_value once per
        // procedure (error 134 when two declarations share a batch), and its USE starts the next batch as in SSMS
        sql.append("GO\n\n");
    }

    /**
     * A scalar function is called in a SELECT list, a table-valued one in FROM. The generic model's function knows its kind
     * from the catalog's object type ({@code SQLServerMetaModel}). Not {@link #isCallStatementTarget}: the generic
     * model keeps scalar functions out of the call statements, which its Execute Procedure would write as {@code CALL}.
     */
    private static boolean isScalarFunction(@NotNull DBSProcedure procedure) {
        if (procedure instanceof SQLServerProcedure serverProcedure) {
            SQLServerObjectType type = serverProcedure.getObjectType();
            return type == SQLServerObjectType.FN || type == SQLServerObjectType.FS;
        }
        return procedure instanceof SQLServerGenericProcedure genericProcedure
            && genericProcedure.getFunctionResultType() == GenericFunctionResultType.NO_TABLE;
    }

    private static boolean isOutputVariable(@NotNull DBSProcedureParameter parameter) {
        DBSProcedureParameterKind kind = parameter.getParameterKind();
        return kind == DBSProcedureParameterKind.OUT || kind == DBSProcedureParameterKind.INOUT;
    }

    /**
     * The parameter's type with its length or precision ({@code nvarchar(20)}), as its variable is declared.
     */
    @NotNull
    private static String getDeclaredTypeName(@NotNull DBSProcedureParameter parameter) {
        return parameter instanceof DBSTypedObject typed ? typed.getFullTypeName() : parameter.getParameterType().getFullTypeName();
    }

    /**
     * T-SQL {@code EXECUTE} also runs scalar user-defined functions ({@code EXEC @r = dbo.fn @p = 1}),
     * but not table-valued ones, which are used only in FROM.
     */
    @Override
    public boolean isCallStatementTarget(@NotNull DBSProcedure procedure) {
        if (procedure instanceof SQLServerProcedure serverProcedure) {
            SQLServerObjectType type = serverProcedure.getObjectType();
            return serverProcedure.getProcedureType() == DBSProcedureType.PROCEDURE
                || type == SQLServerObjectType.FN || type == SQLServerObjectType.FS;
        }
        return super.isCallStatementTarget(procedure);
    }

    @Override
    public boolean isQuotedString(@NotNull String string) {
        if (string.length() >= 3 && string.charAt(0) == 'N') {
            // https://docs.microsoft.com/en-us/sql/t-sql/data-types/nchar-and-nvarchar-transact-sql
            return super.isQuotedString(string.substring(1));
        }
        return super.isQuotedString(string);
    }

    @NotNull
    @Override
    public String getQuotedString(@NotNull String string) {
        return 'N' + super.getQuotedString(string);
    }

    @NotNull
    @Override
    public String escapeString(@NotNull String string) {
        return lineContinuation ? SQLServerUtils.escapeLiteral(string) : super.escapeString(string);
    }

    @NotNull
    @Override
    public String getUnquotedString(@NotNull String string) {
        if (string.length() >= 3 && string.charAt(0) == 'N') {
            // https://docs.microsoft.com/en-us/sql/t-sql/data-types/nchar-and-nvarchar-transact-sql
            return super.getUnquotedString(string.substring(1));
        }
        return super.getUnquotedString(string);
    }

    @NotNull
    @Override
    protected String quoteIdentifier(@NotNull String str, @NotNull String[][] quoteStrings) {
        return '[' + str.replace("]", "]]") + ']';
    }

    @Override
    public boolean isWordStart(int ch) {
        return super.isWordStart(ch) || ch == '#';
    }

    @Override
    public boolean isWordPart(int ch) {
        return super.isWordPart(ch) || ch == '#';
    }

    @Override
    public String[] getSingleLineComments() {
        if (!isSqlServer) {
            // Sybase supports double dash and double slash as single line comment indicators (and "%" - but not recommend to use it in documentation)
            return new String[] {SQLConstants.SL_COMMENT, "//"};
        } else {
            return super.getSingleLineComments();
        }
    }

    @NotNull
    @Override
    public TPRule[] extendRules(@Nullable DBPDataSourceContainer dataSource, @NotNull RulePosition position) {
        if (position == RulePosition.INITIAL) {
            return new TPRule[] {new TransactSQLBatchDelimiterRule()};
        }
        if (position == RulePosition.FINAL) {
            return new TPRule[] { new SQLVariableRule(this) };
        }
        if (position == RulePosition.KEYWORDS) {
            final TPTokenDefault keywordToken = new TPTokenDefault(SQLTokenType.T_KEYWORD);
            // https://docs.microsoft.com/en-us/sql/t-sql/language-elements/transactions-transact-sql
            return new TPRule[]{
                new SQLMultiWordRule(new String[]{"BEGIN", "DISTRIBUTED", "TRANSACTION"}, keywordToken),
                new SQLMultiWordRule(new String[]{"BEGIN", "DISTRIBUTED", "TRAN"}, keywordToken),
                new SQLMultiWordRule(new String[]{"BEGIN", "TRANSACTION"}, keywordToken),
                new SQLMultiWordRule(new String[]{"BEGIN", "TRAN"}, keywordToken)
            };
        }
        return new TPRule[0];
    }

    @Override
    public boolean supportsInsertAllDefaultValuesStatement() {
        return isSqlServer; // Sybase throws a syntax error on "DEFAULT" keyword
    }

    @Override
    public boolean supportsAliasInConditions() {
        return false;
    }

    @Override
    public String getOffsetLimitQueryPart(int offset, int limit) {
        return String.format("OFFSET %d ROWS FETCH NEXT %d ROWS ONLY", offset, limit);
    }

    @Nullable
    @Override
    public String getAutoIncrementKeyword() {
        return AUTO_INCREMENT_KEYWORD;
    }

    @Override
    public boolean supportsCreateIfExists() {
        return false;
    }

    @NotNull
    @Override
    public String getTimestampDataType() {
        return SQLServerConstants.TYPE_DATETIME;
    }

    @NotNull
    @Override
    public String getBigIntegerType() {
        return SQLServerConstants.TYPE_BIGINT;
    }

    @NotNull
    @Override
    public String getClobDataType() {
        return SQLServerConstants.TYPE_VARCHAR + "(max)";
    }

    @Override
    public String getNClobDataType() {
        return SQLServerConstants.TYPE_NVARCHAR + "(max)";
    }

    @NotNull
    @Override
    public String getBlobDataType() {
        return SQLServerConstants.TYPE_IMAGE;
    }

    @NotNull
    @Override
    public String getUuidDataType() {
        return SQLServerConstants.TYPE_UNIQUEIDENTIFIER;
    }

    @NotNull
    @Override
    public String getBooleanDataType() {
        return SQLServerConstants.TYPE_BIT;
    }

    @NotNull
    @Override
    public String getAlterColumnOperation() {
        return SQLServerConstants.OPERATION_ALTER;
    }

    @Override
    public boolean supportsAlterColumnSet() {
        return false;
    }

    @Override
    public boolean supportsAlterHasColumn() {
        return true;
    }

    @Override
    public String getNVarCharDataType() {
        return SQLServerConstants.TYPE_NVARCHAR;
    }

    @Override
    public String getTextDataType() {
        return getClobDataType();
    }

    @Override
    public boolean supportsNoActionIndex() {
        return true;
    }

    @Override
    public boolean needsDefaultDataTypes() {
        return false;
    }

    @NotNull
    @Override
    public String getSchemaExistQuery(@NotNull String schemaName) {
        // version is at least 2005
        return "SELECT 1 FROM sys.schemas WHERE name = " + getQuotedString(schemaName);
    }

    @NotNull
    @Override
    public String getCreateSchemaQuery(@NotNull String schemaName) {
        return "CREATE SCHEMA " + schemaName;
    }

    @NotNull
    @Override
    public SQLDialectFeatures getDialectFeatures() {
        return DialectFeatures.INSTANCE;
    }

    protected static class DialectFeatures extends SQLDialectFeatures {
        private static final DialectFeatures INSTANCE = new DialectFeatures();

        @NotNull
        @Override
        public EnumSet<ProjectionAliasVisibilityScope> getProjectionAliasVisibilityScope() {
            return EnumSet.of(
                ProjectionAliasVisibilityScope.ORDER_BY
            );
        }
    }
}
