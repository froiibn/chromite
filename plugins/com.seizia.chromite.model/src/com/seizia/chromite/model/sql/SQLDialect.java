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
package com.seizia.chromite.model.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.DBPKeywordType;
import com.seizia.chromite.model.data.DBDBinaryFormatter;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.parser.SQLTokenPredicateSet;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedure;
import com.seizia.chromite.model.struct.rdb.DBSProcedureParameter;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.Pair;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * SQL dialect
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: {@link #isCallStatementTarget}를 추가. SQL 자동완성이 CALL/EXEC 뒤에 부를 수 있는 루틴만 제안하도록
 *   데이터베이스마다 다른 규칙(SQL Server는 스칼라 함수도 EXEC 가능)을 방언에 둔다 (docs/chromite/swing-sql-completion.md)
 * - 2026-11-08 Chromite: {@link #supportsMergeStatement}를 추가. 결과 행에서 MERGE를 만들 때 MERGE가 있는 데이터베이스에서만
 *   제안하도록 방언이 알린다(키워드 목록은 모든 방언에 MERGE를 넣으므로 근거가 되지 못함) (docs/chromite/swing-result-generate-sql.md)
 * - 2026-11-17 Chromite: {@link #getStatementPrefixLength}를 추가. 문장 앞에 문장이 아닌 접두어(실행 위치 지시)를 받는 서버가 있어, 문장의
 *   종류를 정하는 곳이 접두어를 뺀 본문을 보도록 방언이 길이만 알린다. 기본은 접두어 없음(다른 데이터베이스는 그대로)
 *   (앱 변경 #139, docs/chromite/swing-sql-exec-safety.md "문장 접두어")
 * - 2026-11-17 Chromite: {@link #getPrefixedStatementSubquery}, {@link #getStatementPrefixProposals}를 추가. 접두어가 있는 SELECT를 하위
 *   질의로 감싸는 형태(서버마다 다름, 괄호 안 접두어는 거절됨)와 입력 중인 접두어의 자동 완성을 방언이 알린다. 기본은 "없음"이라 다른
 *   데이터베이스는 그대로다(앱 변경 #139 작업 6b, docs/chromite/shardsphere.md "접두어 문장 다시 읽기")
 * - 2026-12-12 Chromite: {@link #getExecutableCommentPrefixes}를 추가. 서버가 내용을 문장으로 실행하는 주석(MySQL·MariaDB 실행 주석)을 방언이
 *   알려, 읽기 전용 판단이 그 내용을 주석으로 건너뛰지 않게 한다. 기본은 없음(다른 데이터베이스는 그대로)
 *   (앱 변경 327, docs/chromite/swing-sql-exec-safety.md "MariaDB·MySQL 실행 주석과 SET STATEMENT")
 * - 2026-12-16 Chromite: {@link #supportsTypeConstructor}를 추가. 데이터로 만든 문장이 사용자 정의 객체·컬렉션 값을 형식 생성자
 *   {@code TYPE(…)}로 쓰는 데이터베이스(Oracle)를 방언이 알린다. 기본은 끔이라 다른 데이터베이스는 그대로다
 *   (결함 425, docs/chromite/swing-result-generate-sql.md "구조체 값")
 * - 2026-12-20 Chromite: {@link #isCommentBeforeCreateStored}를 추가. {@code CREATE} 앞의 주석까지 개체 원본으로 두는 서버(SQL Server,
 *   Altibase 계열)를 방언이 알려, 여러 개체 DDL이 뷰 앞에 객체 이름 줄을 쓰지 않게 한다. 기본은 끔이라 다른 데이터베이스는 그대로다
 *   (작업 586, docs/chromite/swing-explorer-object-actions.md "DDL 글의 객체 이름 줄")
 * - 2026-12-20 Chromite: {@link #isViewReplaceKeepingColumns}를 추가. 뷰를 그 자리에서 바꾸는 문장이 열을 그대로 두어야 하는 서버
 *   (PostgreSQL)를 방언이 알려, 스키마 비교가 열이 맞을 때만 그 문장을 쓴다. 기본은 끔이라 다른 데이터베이스는 그대로다
 *   (결함 601, docs/chromite/schema-compare.md "뷰 바꾸기")
 * - 2026-12-20 Chromite: {@link #isTableChangeUnderViewAllowed}를 추가. 뷰가 읽는 테이블을 바꿔도 뷰가 남고 그 뒤 그 자리에서 바꿀 수 있는
 *   서버(Oracle: 뷰는 INVALID가 되고 {@code CREATE OR REPLACE VIEW}가 다시 VALID로 만든다)를 방언이 알려, 스키마 비교가 그런 뷰를 지우지 않게
 *   한다. 기본은 끔이라 다른 데이터베이스는 그대로다 (결함 604, docs/chromite/schema-compare.md "뷰 바꾸기")
 * - 2026-12-26 Chromite: {@link #getUnquotedIdentifier}가 언제나 두 번 쓴 따옴표를 되돌리고, 이것을 고르던 두 번째 형태를 지움. 고르지 않은
 *   곳이 모두 틀린 이름을 얻었다 (결함 732, docs/chromite/model-fixes.md "따옴표가 든 이름 벗기기")
 * - 2026-12-27 Chromite: {@link #getRowKeyOperand}를 추가. 한 행을 찾는 조건의 값을 열의 규칙으로 비교하게 만드는 자리. SQL Server만 쓰고
 *   기본은 식 그대로라 다른 데이터베이스는 그대로다 (작업 848, docs/chromite/swing-grid-editing.md "한 행을 찾는 조건의 문자 값")
 * - 2026-12-26 Chromite: 저장점 문장({@link #getSavepointQuery}, {@link #getRollbackToSavepointQuery}, {@link #getReleaseSavepointQuery})을 추가.
 *   자동 커밋 세션에서 드라이버는 저장점을 만들지 않으므로, 사용자가 BEGIN으로 연 트랜잭션 안에서는 문장으로 만든다. 기본은 SQL 표준이고
 *   T-SQL만 다르다 (작업 751, docs/chromite/transactions.md "자동 커밋에서 BEGIN으로 연 트랜잭션과 기능")
 * - 2026-12-26 Chromite: {@link #isTransactionAbortedByError}를 추가. 앱이 사용자의 세션에서 보내는 문장 앞에 저장점이 필요한 서버를 방언이
 *   알린다. 기본은 끔이라 다른 데이터베이스는 저장점의 왕복이 없다 (작업 759, docs/chromite/transactions.md "앱이 보낸 문장의 실패")
 * - 2026-12-27 Chromite: {@link #getSavepointQuery}가 저장점이 없는 서버에서 null로 답함. 앱의 저장점 문장이 그런 서버(Redshift 등)에서 사용자의
 *   트랜잭션을 중단시켰다 (작업 764, docs/chromite/transactions.md "저장점이 없는 서버")
 * - 2026-12-27 Chromite: {@link #isStatementKeptAtBlankLines}를 추가. 커서의 문장이 본문 안 빈 줄에서 나뉘지 않게 할 서버(SQLite)를 방언이
 *   알린다. 기본은 끔이라 다른 데이터베이스는 그대로다 (작업 862, docs/chromite/swing-query-commands.md "SQLite 스크립트 나누기")
 * - 2026-12-27 Chromite: {@link #isBackslashPlainInBackticks}를 추가. 문자열에는 이스케이프가 있지만 역따옴표 이름에는 없는 서버(MySQL, MariaDB)를
 *   방언이 알린다. 기본은 끔이라 다른 데이터베이스는 그대로다 (작업 872, docs/chromite/model-fixes.md "SQL 포맷터와 역슬래시")
 * - 2026-12-28 Chromite: {@link #isObjectNamePlain}과 {@link #getQuotedObjectName}을 추가. 서버의 이름이 따옴표로 시작하고 끝나도 그 따옴표가
 *   이름의 글자인 서버를 방언이 알린다. 기본은 끔이라 다른 데이터베이스는 그대로다 (작업 869, docs/chromite/model-fixes.md "따옴표로 싸인
 *   것처럼 보이는 이름")
 * - 2026-12-29 Chromite: {@link #getTypeNameWithDigits}를 추가. 자릿수가 이름 안에 있는 형식의 이름을 방언이 만든다. 기본은 null이라 다른
 *   데이터베이스는 그대로다 (작업 1150, docs/chromite/swing-data-transfer.md "Oracle 쿼리 결과의 형식")
 * - 2026-12-29 Chromite: {@link #isAliasBeforeColumn}과 {@link #isQuotedNameText}를 추가. 선택 목록에 쓴 이름을 테이블의 열이 아닌 것으로 읽는
 *   서버를 방언이 알린다. 기본은 끔이라 다른 데이터베이스는 그대로다 (작업 1047, docs/chromite/swing-grid-editing.md "결과 열이 어느 테이블의 열인지")
 * - 2026-12-29 Chromite: {@link #getImplicitCommit}을 추가. COMMIT이 아닌데 열려 있던 트랜잭션을 커밋하는 문장(MySQL·MariaDB의 START TRANSACTION,
 *   LOCK TABLES, DDL, Oracle의 DDL)을 방언이 알려, 이미 커밋된 문장을 열린 트랜잭션의 변경으로 보이지 않게 한다. 기본은 "알 수 없음"이라 다른
 *   데이터베이스는 그대로다 (작업 1165, docs/chromite/idle-transactions.md "커밋하는 다른 문장")
 * - 2026-12-29 Chromite: {@link #getJoinKinds}를 추가. 쿼리 디자이너가 서버에 있는 조인만 제안하도록 방언이 알린다
 *   (docs/chromite/query-designer.md)
 * - 2026-12-29 Chromite: {@link MultiValueInsertMode#SINGLE_ROW}. 여러 행 INSERT를 받지 않는 DB와 답한 적이 없는 DB를 구별할 수 없어, 받지 않는 DB의
 *   SQL 내보내기가 실행되지 않았다 (작업 1075, docs/chromite/swing-data-transfer.md "SQL 내보내기의 문장당 행 수")
 * - 2026-12-29 {@link #isSameColumnName}: 한 테이블이 함께 가질 수 없는 열 이름 (작업 1282)
 */
public interface SQLDialect {

    int USAGE_NONE = 0;
    int USAGE_DML = 1;
    int USAGE_DDL = 2;
    int USAGE_PROC = 4;
    int USAGE_INDEX = 8;
    int USAGE_PRIV = 8;
    int USAGE_ALL = Integer.MAX_VALUE;

    /**
     * How the database takes several rows in one INSERT.
     */
    enum MultiValueInsertMode {
        /**
         * The dialect doesn't say: the database may take them.
         */
        NOT_SUPPORTED,
        GROUP_ROWS,
        PLAIN,
        INSERT_ALL,
        /**
         * It doesn't: one row per INSERT.
         */
        SINGLE_ROW
    }

    @NotNull
    SQLQueryGenerator getQueryGenerator();

    @NotNull
    String getDialectId();

    /**
     * Dialect name
     * @return SQL dialect name
     */
    @NotNull
    String getDialectName();

    /**
     * Retrieves strings used to quote SQL identifiers.
     * This method returns null or empty array if identifier quoting is not supported.
     *
     * @return the array of string pairs
     */
    @Nullable
    String[][] getIdentifierQuoteStrings();

    /**
     * Retrieves strings used to quote SQL strings.
     *
     * @return the array of string pairs
     */
    @NotNull
    String[][] getStringQuoteStrings();

    /**
     * Data query keywords. By default it is SELECT
     */
    @NotNull
    String[] getQueryKeywords();

    /**
     * Retrieves a list of execute keywords. If database doesn't support implicit execute returns empty list or null.
     */
    @NotNull
    String[] getExecuteKeywords();

    /**
     * Retrieves a list of execute keywords. If database doesn't support implicit execute returns empty list or null.
     */
    @NotNull
    String[] getDDLKeywords();

    @NotNull
    String[] getDMLKeywords();

    /**
     * Keywords that can start a statement in the SQL editor completion.
     * Unlike execute keywords, these do not affect statement parsing or parameter binding.
     */
    @NotNull
    default Collection<String> getCompletionStatementKeywords() {
        List<String> keywords = new ArrayList<>();
        Collections.addAll(keywords, getQueryKeywords());
        Collections.addAll(keywords, getDMLKeywords());
        Collections.addAll(keywords, getDDLKeywords());
        Collections.addAll(keywords, getExecuteKeywords());
        return keywords;
    }

    /**
     * Retrieves a list of all of this database's SQL keywords
     * that are NOT also SQL92 keywords.
     *
     * @return the list of this database's keywords that are not also
     *         SQL92 keywords
     */
    @NotNull
    Collection<String> getReservedWords();

    @NotNull
    Collection<String> getFunctions();
    @NotNull
    Collection<String> getDataTypes(@Nullable DBPDataSource dataSource);
    @Nullable
    DBPKeywordType getKeywordType(@NotNull String word);
    @NotNull
    List<String> getMatchedKeywords(@NotNull String word);

    boolean isKeywordStart(@NotNull String word);

    boolean isEntityQueryWord(@NotNull String word);

    boolean isAttributeQueryWord(@NotNull String word);

    int getKeywordNextLineIndent(@NotNull String word);

    /**
     * Retrieves the string that can be used to escape wildcard characters.
     * This is the string that can be used to escape '_' or '%' in
     * the catalog search parameters that are a pattern (and therefore use one
     * of the wildcard characters).
     * <p/>
     * <P>The '_' character represents any single character;
     * the '%' character represents any sequence of zero or
     * more characters.
     *
     * @return the string used to escape wildcard characters
     */
    @NotNull
    String getSearchStringEscape();

    /**
     * Strings (in single or double quotes) escape character. Zero (i.e. no scape character) by default.
     * Back slash in many dialects
     */
    char getStringEscapeCharacter();

    /**
     * Whether a backslash in a name in backticks is an ordinary character though strings have it as the escape character. By
     * default it is not: ClickHouse and BigQuery names take the escapes of strings.
     */
    default boolean isBackslashPlainInBackticks() {
        return false;
    }

    /**
     * Catalog name usage in queries
     * @return catalog usage
     */
    int getCatalogUsage();

    /**
     * Schema name usage in queries
     * @return schema usage
     */
    int getSchemaUsage();

    /**
     * Retrieves the <code>String</code> that this database uses as the
     * separator between a catalog and table name.
     *
     * @return the separator string
     */
    @NotNull
    String getCatalogSeparator();

    /**
     * Retrieves the <code>String</code> that this database uses as the
     * separator between a structured objects (e.g. schema and table).
     *
     * @return the separator string
     */
    char getStructSeparator();

    @NotNull
    String[] getParametersPrefixes();

    /**
     * Script delimiter characters
     * @return array of possible script delimiters with first element as default delimiter
     */
    @NotNull
    String[] getScriptDelimiters();

    /**
     * Script delimiters that separate batches rather than individual statements.
     */
    @NotNull
    default String[] getBatchDelimiters() {
        return new String[0];
    }

    /**
     * Returns the lifetime of variables introduced by standalone SQL statements, or {@code null} when unsupported.
     */
    @Nullable
    default SQLScriptVariableScope getScriptVariableScope() {
        return null;
    }

    @Nullable
    String getScriptDelimiterRedefiner();

    /**
     * SQL block statements (BEGIN/END).
     * Null if not supported
     */
    @Nullable
    String[][] getBlockBoundStrings();

    /**
     * Script block header string.
     * Begins SQL block header (most typical: DECLARE).
     * @return block header string or null (not supported)
     */
    @Nullable
    String[] getBlockHeaderStrings();

    /**
     * Inner block prefixes strings.
     * Determines if the block is a child of the header block.
     * @return inner block prefixes or null (if not supported)
     */
    @Nullable
    String[] getInnerBlockPrefixes();

    /**
     * Retrieves whether a catalog appears at the start of a fully qualified
     * table name.  If not, the catalog appears at the end.
     *
     * @return <code>true</code> if the catalog name appears at the beginning
     *         of a fully qualified table name; <code>false</code> otherwise
     */
    boolean isCatalogAtStart();

    /**
     * SQL state type
     * @return sql state type
     */
    @NotNull
    SQLStateType getSQLStateType();

    boolean isWordStart(int ch);

    boolean isWordPart(int ch);

    boolean validIdentifierStart(char c);
    /**
     * Checks that specified character is a valid identifier part. Non-valid characters should be quoted in queries.
     * @param c character
     * @param quoted is identifier quoted
     * @return true or false
     */
    boolean validIdentifierPart(char c, boolean quoted);

    boolean useCaseInsensitiveNameLookup();

    boolean hasCaseSensitiveFiltration();

    boolean supportsUnquotedMixedCase();

    boolean supportsQuotedMixedCase();

    boolean supportsSubqueries();

    /**
     * Returns true when database dialect allows <b>table</b> alias in FROM clause
     */
    boolean supportsAliasInSelect();

    boolean supportsAliasInUpdate();

    boolean supportsAsKeywordBeforeAliasInFromClause();
    /**
     * Column name to list all table columns. Usually asterisk (*).
     */
    @Nullable
    String getAllAttributesAlias();

    /**
     * Column name to use in grouping queries like COUNT. Usually asterisk (*).
     */
    @Nullable
    String getDefaultGroupAttribute();

    boolean supportsAliasInConditions();

    /**
     * Returns offset and limit query parts. Limit syntax is different for databases.
     */
    String getOffsetLimitQueryPart(int offset, int limit);

    /**
     * Returns clob comparing part for where clause.
     */
    String getClobComparingPart(@NotNull String columnName);

    /**
     * Checks whether dialect supports alias for queries with HAVING syntax.
     */
    boolean supportsAliasInHaving();

    boolean supportsTableDropCascade();

    boolean supportsOrderByIndex();

    boolean supportsNestedComments();

    /**
     * Check whether dialect support plain comment queries (queries which contains only comments)
     */
    boolean supportsCommentQuery();

    boolean supportsNullability();

    boolean supportsColumnAutoIncrement();

    @Nullable
    SQLExpressionFormatter getCaseInsensitiveExpressionFormatter(@NotNull DBCLogicalOperator operator);

    @NotNull
    DBPIdentifierCase storesUnquotedCase();

    @NotNull
    DBPIdentifierCase storesQuotedCase();

    /**
     * Whether a table can't have two columns with these names, as the database stores them. The names of some databases are
     * compared by a setting of the database: {@link com.seizia.chromite.model.struct.DBStructUtils#findSameColumnNames} asks it.
     */
    boolean isSameColumnName(@NotNull String first, @NotNull String second);

    /**
     * Enables to call particular cast operator or function for special attribute name.
     * Formats attribute name.
     * @param attribute   attribute data to help decide whether cast and how to cast
     * @return            casted attribute name
     */
    String getCastedAttributeName(@NotNull DBSAttributeBase attribute, String attributeName);

    /**
     * Enables to call particular cast operator or function for special data types.
     * Wraps expression with cast if needed.
     * @param attribute   value attribute to help decide whether cast and how to cast
     * @param expression      string representation for cast, considered as NOT a reference to the given attribute
     * @param isInCondition helps to understand the application place of the method
     * @return            casted string
     */
    @NotNull
    default String getTypeCastClause(@NotNull DBSTypedObject attribute, @NotNull String expression, boolean isInCondition) {
        return this.getTypeCastClause(attribute, expression, isInCondition, false);
    }

    /**
     * Enables to call particular cast operator or function for special data types.
     * Wraps expression with cast if needed.
     * @param attribute   value attribute to help decide whether cast and how to cast
     * @param expression      string representation for cast, considered as NOT a reference to the given attribute
     * @param isInCondition helps to understand the application place of the method
     * @param exprIsAttrRef true when expression represents a reference to the given attribute
     * @return            casted string
     */
    @NotNull
    String getTypeCastClause(@NotNull DBSTypedObject attribute, @NotNull String expression, boolean isInCondition, boolean exprIsAttrRef);

    /**
     * What a key column is compared with ({@code =}) to find one row again: the rows to change, their count, the row read
     * back after a save, the statements made of rows. Two values that the key of the table holds apart must not be equal in
     * that comparison.
     *
     * @param attribute  the key column
     * @param expression the value in SQL: a parameter or a literal
     * @param value      the value, not NULL
     */
    @NotNull
    default String getRowKeyOperand(@NotNull DBSAttributeBase attribute, @NotNull String expression, @NotNull Object value) {
        return expression;
    }

    /**
     * Quoting functions
     */

    boolean isQuotedIdentifier(String identifier);

    String getQuotedIdentifier(String identifier, boolean forceCaseSensitive, boolean forceQuotes);

    /**
     * Whether the names of the objects read from the server never carry quotes of their own: a name such as {@code "x"} is
     * three characters long there, and {@code x} is another object. Off by default: some drivers may report quoted names.
     */
    default boolean isObjectNamePlain() {
        return false;
    }

    /**
     * The name of an object that exists on the server, in quotes if they are needed. {@link #getQuotedIdentifier} is for names
     * the user typed, maybe in quotes already.
     */
    @NotNull
    default String getQuotedObjectName(@NotNull String name) {
        return getQuotedIdentifier(name, true, false);
    }

    /**
     * @param str - string that must be unquoted for this check - otherwise method will return true
     * @param forceCaseSensitive the level of case sensitivity
     * @return true if incoming string must be quoted
     */
    boolean mustBeQuoted(@NotNull String str, boolean forceCaseSensitive);

    /**
     * The name an identifier stands for: without its quotes, and with each doubled closing quote inside as one, so it undoes
     * {@link #getQuotedIdentifier}. An identifier that isn't quoted is returned as it is.
     */
    String getUnquotedIdentifier(String identifier);

    boolean isQuotedString(@NotNull String string);

    @NotNull
    String getQuotedString(@NotNull String string);

    @NotNull
    String getUnquotedString(@NotNull String string);

    /**
     * Escapes string to make usable inside of SQL queries.
     * Basically it has to escape only ' character which delimits strings.
     * @param string string to escape
     * @return escaped string
     */
    @NotNull
    String escapeString(@NotNull String string);

    @NotNull
    String unEscapeString(@Nullable String string);

    /**
     * Encode value to string format (to use it in scripts, e.g. in INSERT/UPDATE statements)
     * @param attribute   value attribute to help decide whether value should be escaped or not
     * @param value       original value
     * @param strValue    string representation (default result)
     */
    @NotNull
    String escapeScriptValue(DBSTypedObject attribute, @NotNull Object value, @NotNull String strValue);

    /**
     * Default multi-value insertion mode
     * Used e.g. to SQL export
     * @return MultiValueInsertMode enum value
     */
    @NotNull
    MultiValueInsertMode getDefaultMultiValueInsertMode();

    @NotNull
    String addFiltersToQuery(
        @Nullable DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull String query,
        @NotNull DBDDataFilter filter
    ) throws DBException;

    /**
     * Two-item array containing begin and end of multi-line comments.
     * @return string array or null if multi-line comments are not supported
     */
    @Nullable
    Pair<String, String> getMultiLineComments();

    /**
     * List of possible single-line comment prefixes
     * @return comment prefixes or null if single line comments are nto supported
     */
    String[] getSingleLineComments();

    /**
     * The openings of block comments whose content the server runs as statement text (MySQL and MariaDB {@code /*!},
     * MariaDB {@code /*M!}). A version number (digits) may follow the opening; the content ends where the block comment
     * ends. Checks that judge what a statement does read such content as part of the statement, not as a comment.
     *
     * @return an empty array when the server runs no comment content (every dialect unless it declares some)
     */
    @NotNull
    default String[] getExecutableCommentPrefixes() {
        return new String[0];
    }

    /**
     * True if anonymous SQL blocks must be finished with delimiter
     */
    boolean isDelimiterAfterQuery();

    /**
     * True if anonymous SQL blocks must be finished with delimiter
     */
    boolean isDelimiterAfterBlock();

    /**
     * True if dialect requires delimiter for a query which starts with @firstKeyword and ends with @lastKeyword
     */
    boolean needsDelimiterFor(String firstKeyword, String lastKeyword);

    /**
     * Reports about broken CRLF. Queries mustn't contain CRLF line feeds, only LF.
     * This actually seems to be Oracle 9 and earlier JDBC driver issue.
     */
    boolean isCRLFBroken();

    @NotNull
    DBDBinaryFormatter getNativeBinaryFormatter();

    @Nullable
    String getTestSQL();

    @NotNull
    Pair<String, String> getInClauseParentheses();

    /**
     * Dual table name.
     * Used to evaluate expressions, call procedures, etc.
     * @return fully qualified table name or null if table name is not needed.
     */
    @Nullable
    String getDualTableName();

    /**
     * Returns true if the comments need to be removed from the statement if
     * they are right before the block declaration
     */
    boolean isStripCommentsBeforeBlocks();

    /**
     * Whether the statement at the caret keeps the blank lines inside its body, where a blank line ends a statement
     * otherwise. By default it does not: a part of a routine between blank lines can be run by itself.
     */
    default boolean isStatementKeptAtBlankLines() {
        return false;
    }

    /**
     * Returns true if need to escape backslash character
     */
    boolean isEscapeBackslash();

    /**
     * Returns true if a part of the text (any statement of a batch, a data-changing part of WITH) changes data or objects.
     * Otherwise returns false, however it still may be transactional: a query may call a function that changes data.
     * You need to check query results to ensure that it is not transactional.
     */
    boolean isTransactionModifyingQuery(String queryString);

    /**
     * The length of a statement prefix at the start of the text: words before the statement proper that the server reads
     * as an instruction about the statement (where to run it), not as part of it. The kind of the statement (query,
     * change, DDL, the confirmations, the transaction state) is decided from {@code text.substring(length)}; the text sent
     * to the server keeps the prefix. The length includes the whitespace and comments before the prefix.
     *
     * @return 0 when the text has no prefix (every dialect unless the connected server has one)
     */
    default int getStatementPrefixLength(@NotNull String text) {
        return 0;
    }

    /**
     * The derived table (a FROM item without its alias) that reads the rows of a statement with a statement prefix
     * ({@link #getStatementPrefixLength}), for the rewrites that put a query in a subquery (row count, filters, order,
     * value lists): there a prefixed statement in parentheses is not the same query (or is rejected), so the dialect
     * says how the server keeps the prefix around a subquery.
     *
     * @param text a statement whose prefix length is above 0
     * @return the derived table, or null when the statement can't be read as a subquery (it is then not rewritten)
     */
    @Nullable
    default String getPrefixedStatementSubquery(@NotNull String text) {
        return null;
    }

    /**
     * What may complete a statement prefix being typed ({@link #getStatementPrefixLength}).
     *
     * @param text a statement from its start to the caret
     * @return the proposals, or null when the caret is not inside a prefix (every dialect without prefixes)
     */
    @Nullable
    default StatementPrefixProposals getStatementPrefixProposals(@NotNull String text) {
        return null;
    }

    /**
     * Proposals for a statement prefix being typed.
     *
     * @param start the offset in the text where the replaced word starts (the text from there to the caret filters them)
     * @param words the texts to insert
     */
    record StatementPrefixProposals(int start, @NotNull List<String> words) {
    }

    @Nullable
    String[] getTransactionCommitKeywords();

    @Nullable
    String[] getTransactionRollbackKeywords();

    /**
     * The statement that sets a savepoint in the open transaction, for where the driver sets none (an auto-commit session
     * whose transaction the user began with a statement), or null when the server has no savepoints. Null also keeps the driver
     * from being asked for one: some drivers send the statement to a server that does not know it, and where a failed statement
     * aborts the transaction, that alone loses the user's work.
     *
     * @param name a plain identifier
     */
    @Nullable
    default String getSavepointQuery(@NotNull String name) {
        return "SAVEPOINT " + name; //$NON-NLS-1$
    }

    /**
     * The statement that rolls back to a savepoint of {@link #getSavepointQuery} and keeps the transaction open.
     */
    @NotNull
    default String getRollbackToSavepointQuery(@NotNull String name) {
        return "ROLLBACK TO SAVEPOINT " + name; //$NON-NLS-1$
    }

    /**
     * The statement that releases a savepoint of {@link #getSavepointQuery}, or null when the database has none (the
     * savepoint then stays until the transaction ends).
     */
    @Nullable
    default String getReleaseSavepointQuery(@NotNull String name) {
        return "RELEASE SAVEPOINT " + name; //$NON-NLS-1$
    }

    /**
     * Whether a statement that fails now in the session makes the user's whole transaction unusable until a rollback, and the
     * server has savepoints that undo only that statement: in manual commit, and in auto-commit while a transaction begun with
     * a statement is open. Elsewhere a failed statement leaves the transaction as it was. Asks without a round trip.
     */
    default boolean isTransactionAbortedByError(@NotNull DBCExecutionContext context) {
        return false;
    }

    /**
     * Whether the statement, which ran without an error, certainly committed the transaction that was open before it. Asks
     * only what is known of the connected server, without a round trip.
     *
     * @param statement one statement as it was sent
     * @return {@link SQLImplicitCommit#NONE} also for COMMIT itself and whenever it is not certain
     */
    @NotNull
    default SQLImplicitCommit getImplicitCommit(@NotNull DBPDataSource dataSource, @NotNull String statement) {
        return SQLImplicitCommit.NONE;
    }

    /**
     * Generates full type name for drivers which don't implement {@link DBSTypedObject#getFullTypeName()}
     */
    @Nullable
    String getColumnTypeModifiers(DBPDataSource dataSource, @NotNull DBSTypedObject column, @NotNull String typeName, @NotNull DBPDataKind dataKind);

    /**
     * The whole name of a type that has its digits inside the name, as {@code TIMESTAMP(9) WITH TIME ZONE}.
     * {@link #getColumnTypeModifiers} can only add to the end.
     *
     * @param newColumn true for the type of a new column that takes the values of a query result's column. What the driver doesn't
     *                  tell about the source is then chosen to hold every value, which is not said of the source itself
     * @return null for a type whose name is made with {@link #getColumnTypeModifiers}
     */
    @Nullable
    default String getTypeNameWithDigits(@NotNull DBSTypedObject typedObject, boolean newColumn) {
        return null;
    }

    /**
     * Formats stored procedure call. By default returns @sqlText.
     */
    String formatStoredProcedureCall(DBPDataSource dataSource, String sqlText);

    /**
     * Generates stored procedure call. Parameters (optionally) can be surrounded by cast(:param as paramType).
     */
    void generateStoredProcedureCall(
        StringBuilder sql,
        DBSProcedure proc,
        Collection<? extends DBSProcedureParameter> parameters,
        boolean castParams
    );

    /**
     * Whether the routine can be named by a call statement ({@code CALL}, {@code EXEC}).
     * SQL completion proposes only these routines after the call keyword.
     * By default functions are excluded: most databases call them only inside expressions
     * (PostgreSQL and MySQL {@code CALL} reject functions, Oracle {@code EXEC} needs an assignment).
     */
    default boolean isCallStatementTarget(@NotNull DBSProcedure procedure) {
        return procedure.getProcedureType() != DBSProcedureType.FUNCTION;
    }

    boolean isDisableScriptEscapeProcessing();

    boolean supportsAlterTableStatement();

    boolean supportsIndexCreateAndDrop();

    boolean supportsInsertAllDefaultValuesStatement();

    /**
     * Whether the database has the SQL:2003 {@code MERGE INTO … USING … ON … WHEN MATCHED … WHEN NOT MATCHED …}
     * statement. Off by default: MySQL, MariaDB and SQLite have none, and PostgreSQL only since version 15 (its
     * upsert is {@code INSERT … ON CONFLICT}, an insert replace method of the dialect).
     */
    default boolean supportsMergeStatement() {
        return false;
    }

    /**
     * The joins the database has. By default only those that every database with the JOIN syntax has: a server that lacks
     * FULL JOIN often lacks RIGHT JOIN too (SQLite before 3.39).
     */
    @NotNull
    default Set<SQLJoinKind> getJoinKinds() {
        return EnumSet.of(SQLJoinKind.INNER, SQLJoinKind.LEFT, SQLJoinKind.CROSS);
    }

    /**
     * Whether a value of a user-defined object or collection type is written as its type's constructor call,
     * {@code TYPE(member, …)} with the members' SQL literals, in statements made from data (Generate SQL, SQL export,
     * script of pending changes; {@link SQLUtils#convertValueToSQL}). Off by default: the value handler's native text is
     * written then.
     */
    default boolean supportsTypeConstructor() {
        return false;
    }

    /**
     * Whether the server keeps the comments sent before a {@code CREATE} as part of the stored source of the object it
     * creates (SQL Server views and modules, the Altibase family). A script run there stores every comment line before the
     * statement, so generated scripts write no comment line of their own before such an object. Off by default: the server
     * drops those comments or the dialect does not know.
     */
    default boolean isCommentBeforeCreateStored() {
        return false;
    }

    /**
     * Whether a statement that replaces a view in place ({@code CREATE OR REPLACE VIEW}) must keep the view's columns: the new
     * query gives the same column names with the same types in the same order and may only add columns after them
     * (PostgreSQL: "cannot drop columns from view", "cannot change name/data type of view column"). Off by default: the
     * dialect's in-place statement takes other columns (SQL Server {@code ALTER VIEW}) or the dialect does not know.
     */
    default boolean isViewReplaceKeepingColumns() {
        return false;
    }

    /**
     * Whether a table can be dropped, or have a column or its primary key dropped or changed, while a view reads it, so that
     * the view can stay and be replaced in place after the change: the server lets the change through and marks the view
     * invalid, and replacing the view ({@code CREATE OR REPLACE VIEW}) makes it valid again (Oracle). Off by default: a view
     * blocks the change (PostgreSQL "cannot alter type of a column used by a view or rule", SQL Server {@code SCHEMABINDING}
     * 5074) or the dialect does not know.
     */
    default boolean isTableChangeUnderViewAllowed() {
        return false;
    }

    /**
     * Whether a name in the select list is an alias of the list before it is a column of the table: the second column of
     * {@code SELECT u AS id, id AS k FROM t} is {@code u}.
     */
    default boolean isAliasBeforeColumn() {
        return false;
    }

    /**
     * Whether the server can read a name in these quotes as text instead ({@code SELECT "id" FROM t}).
     *
     * @param quotedName the name with its quotes
     */
    default boolean isQuotedNameText(@NotNull String quotedName) {
        return false;
    }

    boolean supportsUuid();

    /**
     * Generates a set of connection-specific dialect features which require special handling during SQL parsing
     * (empty by default)
     * @return a set of token predicates
     */
    @NotNull
    SQLTokenPredicateSet getSkipTokenPredicates();

    /**
     * Returns the dialect features object containing semantic-analyzer-only configuration.
     * <p>
     * Dialects that need custom behaviour create a nested subclass of
     * {@link SQLDialectFeatures} and return it from here.
     */
    @NotNull
    SQLDialectFeatures getDialectFeatures();

    default void afterDataSourceInitialization(@NotNull DBPDataSource dataSource) {
    }

    default boolean useEmptyStringForNulls() {
        return false;
    }

    default boolean supportsQualifiedColumnNames() {
        return true;
    }

    @NotNull
    default String toSortableTextColumn(@NotNull String columnName) {
        return columnName;
    }

    /**
     * Indicates whether the database dialect supports ordering
     * by column position/index (e.g. {@code ORDER BY 1}).
     */
    default boolean supportsColumnIndexOrdering() {
        return true;
    }

    /**
     * Quotes ALL database identifiers by default.
     */
    default boolean isQuoteIdentifiersAlways() {
        return false;
    }

}
