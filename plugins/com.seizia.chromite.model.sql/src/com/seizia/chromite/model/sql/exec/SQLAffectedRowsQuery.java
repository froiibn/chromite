/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck.CodeToken;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.statement.update.UpdateSet;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The rows an UPDATE or DELETE will hit, as a SELECT over the same table and condition.
 *
 * 설계:
 * <ul>
 *     <li>틀린 행 수는 보이지 않는 것보다 나쁘다. 그래서 막을 형태를 나열하지 않고 셀 수 있는 형태 하나만 받는다: 대상 테이블 하나(별칭 가능, T-SQL은 문법에 없어 제외)와
 *     WHERE뿐인 문장({@code UPDATE 이름 [[AS] 별칭] SET … [WHERE …]}, {@code DELETE [FROM] 이름 [[AS] 별칭] [WHERE …]}). 이 형태가 아니면
 *     조인과 앞에 붙은 WITH를 {@link SQLAffectedRowsJoin}이 읽는다. 그 밖의 형태는 모두 {@link #create}가 null을 돌려준다(셀 수 없음).</li>
 *     <li>조인은 어느 테이블이 바뀌는지를 서버의 카탈로그가 정한다. 그래서 {@link #create}가 준 것은 세션에서 {@link #bind}한 뒤에만 쓴다.</li>
 *     <li>두 가지로 읽어 둘 다 같은 형태라고 할 때만 만든다. 방언의 토큰({@link SQLReadOnlyCheck#getCodeTokens})은 문장의 어느 글이 테이블이고
 *     조건인지 알려 주고, JSQLParser는 토큰 규칙이 모르는 절(조인, LIMIT, RETURNING, OUTPUT, 힌트 등)이 없다고 알려 준다. 파서만 쓰면 파서가
 *     버리거나 잘못 읽은 부분을 놓치고, 토큰만 쓰면 다음 문장이 붙어 있는 글을 놓친다.</li>
 *     <li>SELECT는 파서가 다시 쓴 글이 아니라 사용자의 글을 그대로 잘라 만든다. 다시 쓴 글은 인용 부호, 문자열, 연산자가 달라질 수 있다.</li>
 *     <li>WHERE가 부르는 함수는 읽기만 하는 내장 함수 목록({@link #READING_FUNCTIONS})에 있는 것만 받는다. 사용자 함수는 데이터를 바꿀 수 있고,
 *     난수 함수는 부를 때마다 행이 달라진다. 괄호 없이 부르는 함수(Oracle {@code DBMS_RANDOM.VALUE})는 열과 모양이 같으므로 한정자가 이 문장의
 *     테이블이나 별칭이 아니면 받지 않는다.</li>
 *     <li>서버가 묶음의 어느 행을 고를지 정하는 하위 쿼리는 받지 않는다. 미리 센 행, 실행이 바꾸는 행, 되돌리기 스크립트가 저장한 행이 서로 다를 수
 *     있다. 묶지 않은 열을 받지 않는 서버라고 아는 것({@link #STRICT_GROUPING}) 말고는 모두 글로 확인한다.</li>
 *     <li>앞 문장의 상태를 읽는 문장({@code @@ROWCOUNT}, {@code FOUND_ROWS()} 등)은 받지 않는다. 세는 SELECT가 그 값을 바꾼다.</li>
 *     <li>UI와 실행을 모른다. 실행은 {@link SQLAffectedRowsPreview}가 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성: UPDATE·DELETE를 실행하기 전에 바뀔 행 보기 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-26 되돌리기 스크립트({@link SQLUndoScript})가 쓰는 테이블 이름의 부분, SET의 열, 열 목록을 정한 SELECT 추가
 *   (docs/chromite/undo-script.md)
 * - 2026-12-26 미리 보기의 행에서 큰 값을 빼는 SELECT({@link SQLRowsSelectList})와 열만 읽는 SELECT 추가
 * - 2026-12-27 조인과 WITH가 있는 UPDATE·DELETE({@link SQLAffectedRowsJoin}): 읽는 규칙을 함께 쓰도록 {@link Reader}를 패키지 안에 엶
 * - 2026-12-27 다시 읽으면 다른 행이 나올 수 있는 하위 쿼리({@code DISTINCT ON}, 묶지 않은 열)를 조인이 없는 문장에서도 받지 않음. 조인에만 있던
 *   규칙을 {@link Reader}로 옮기고, 결과가 정해지는 형태(묶은 식, 바깥 쿼리의 열, 시각 함수, MySQL의 HAVING)는 받음 (작업 774)
 */
public final class SQLAffectedRowsQuery {

    private static final Log log = Log.getLog(SQLAffectedRowsQuery.class);

    // Words that are no table name or alias where one is expected: modifiers and the clauses after the table
    private static final Set<String> NO_NAMES = Set.of(
        "ALL", "AS", "DELAYED", "FOR", "FROM", "HISTORY", "IGNORE", "INDEXED", "JOIN", "LATERAL", "LIMIT", "LOW_PRIORITY", "NOT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "ONLY", "OPTION", "OR", "ORDER", "OUTPUT", "PARTITION", "QUICK", "RETURNING", "SELECT", "SET", "STATISTICS", "SUBPARTITION", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "TABLE", "TOP", "USE", "USING", "WHERE", "WITH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    // Words outside parentheses that begin another clause or statement: the statement hits other rows than table and WHERE say
    private static final Set<String> OTHER_CLAUSES = Set.of(
        "ALTER", "BEGIN", "CALL", "CONNECT", "CREATE", "DECLARE", "DELETE", "DROP", "ERRORS", "EXCEPT", "EXEC", "EXECUTE", "FETCH", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "FOR", "FROM", "GO", "GRANT", "GROUP", "HAVING", "INSERT", "INTERSECT", "INTO", "JOIN", "LIMIT", "LOCK", "MERGE", "MINUS", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$
        "OFFSET", "OPTION", "ORDER", "OUTPUT", "PREFERRING", "PRINT", "PROCEDURE", "QUALIFY", "RETURNING", "SELECT", "SET", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "TRUNCATE", "UNION", "UPDATE", "USING", "WINDOW", "WITH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    // Words that a condition may not hold at any depth: they write, lock, advance a sequence or take some of the rows only
    private static final Set<String> NO_CONDITION_WORDS = Set.of(
        "CALL", "CONNECT", "CURRVAL", "DELETE", "EXEC", "EXECUTE", "FETCH", "FOR", "INSERT", "INTO", "LIMIT", "LOCK", "MERGE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "NEXTVAL", "OF", "OFFSET", "ORDER", "PREVVAL", "PRIOR", "ROWNUM", "SAMPLE", "SET", "TABLESAMPLE", "TOP", "UPDATE", "WITH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$

    // Refused after a dot too: a sequence's pseudo columns
    private static final Set<String> SEQUENCE_WORDS = Set.of("CURRVAL", "NEXTVAL", "PREVVAL"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // What the statement before left in the session: the counting SELECT would replace it
    private static final Set<String> STATEMENT_STATE = Set.of(
        "CHANGES", "FOUND_ROWS", "IDENTITY_VAL_LOCAL", "LAST_INSERT_ID", "LAST_INSERT_ROWID", "ROW_COUNT", "ROWCOUNT", "ROWCOUNT_BIG", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "SCOPE_IDENTITY", "TOTAL_CHANGES"); //$NON-NLS-1$ //$NON-NLS-2$

    // Words that stand before a parenthesis without calling anything
    private static final Set<String> KEYWORDS_BEFORE_PARENTHESIS = Set.of(
        "ALL", "AND", "ANY", "BETWEEN", "BY", "CASE", "DISTINCT", "ELSE", "ESCAPE", "EXCEPT", "EXISTS", "FROM", "HAVING", "ILIKE", "IN", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$ //$NON-NLS-15$
        "INTERSECT", "INTERVAL", "IS", "JOIN", "LIKE", "MINUS", "NOT", "ON", "OR", "SELECT", "SOME", "THEN", "UNION", "USING", "VALUES", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$ //$NON-NLS-15$
        "WHEN", "WHERE"); //$NON-NLS-1$ //$NON-NLS-2$

    // Types with a length or precision, in a cast
    private static final Set<String> TYPES = Set.of(
        "BINARY", "BIT", "CHAR", "CHARACTER", "DATETIME", "DATETIME2", "DATETIMEOFFSET", "DEC", "DECIMAL", "FLOAT", "NCHAR", "NUMBER", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "NUMERIC", "NVARCHAR", "NVARCHAR2", "RAW", "TIME", "TIMESTAMP", "VARBINARY", "VARCHAR", "VARCHAR2", "VARYING"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$

    /**
     * Built-in functions that only read their arguments (and the clock): the same rows for the SELECT and for the
     * statement. No random numbers, no identifiers made anew, no session state, nothing that waits, locks or writes.
     */
    private static final Set<String> READING_FUNCTIONS = Set.of(
        // Strings
        "ASCII", "BTRIM", "CHARINDEX", "CHAR_LENGTH", "CHARACTER_LENGTH", "CHR", "CONCAT", "CONCAT_WS", "DATALENGTH", "FIND_IN_SET", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
        "FORMAT", "HEX", "INITCAP", "INSTR", "LCASE", "LEFT", "LEN", "LENGTH", "LENGTHB", "LOCATE", "LOWER", "LPAD", "LTRIM", "MD5", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$ //$NON-NLS-14$
        "NCHR", "OCTET_LENGTH", "PATINDEX", "POSITION", "REGEXP_INSTR", "REGEXP_LIKE", "REGEXP_REPLACE", "REGEXP_SUBSTR", "REPEAT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "REPLACE", "REPLICATE", "REVERSE", "RIGHT", "RPAD", "RTRIM", "SPACE", "SPLIT_PART", "STR", "STRPOS", "STUFF", "SUBSTR", "SUBSTRB", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "SUBSTRING", "SUBSTRING_INDEX", "TRANSLATE", "TRIM", "UCASE", "UNHEX", "UNICODE", "UPPER", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        // Numbers
        "ABS", "CEIL", "CEILING", "EXP", "FLOOR", "LN", "MOD", "POWER", "ROUND", "SIGN", "SQRT", "TRUNC", "TRUNCATE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        // Dates
        "ADD_MONTHS", "CURDATE", "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", "DATE", "DATE_ADD", "DATE_FORMAT", "DATE_PART", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "DATE_SUB", "DATE_TRUNC", "DATEADD", "DATEDIFF", "DATEFROMPARTS", "DATENAME", "DATEPART", "DAY", "EOMONTH", "EXTRACT", "GETDATE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "GETUTCDATE", "HOUR", "JULIANDAY", "LAST_DAY", "LOCALTIMESTAMP", "MINUTE", "MONTH", "MONTHS_BETWEEN", "NOW", "SECOND", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
        "STR_TO_DATE", "STRFTIME", "SYSDATETIME", "SYSUTCDATETIME", "TIMESTAMPDIFF", "UNIX_TIMESTAMP", "UTC_TIMESTAMP", "YEAR", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        // Conversions and conditions
        "CAST", "COALESCE", "CONVERT", "DECODE", "GREATEST", "IF", "IFNULL", "IIF", "ISDATE", "ISNULL", "ISNUMERIC", "LEAST", "NULLIF", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "NVL", "NVL2", "TO_CHAR", "TO_DATE", "TO_NUMBER", "TO_TIMESTAMP", "TRY_CAST", "TRY_CONVERT", "TYPEOF", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        // Aggregates of a subquery
        "AVG", "COUNT", "COUNT_BIG", "MAX", "MIN", "SUM"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    // Those that are built-in in every database, or an error where they are not: a dialect's list of functions may lack them
    private static final Set<String> COMMON_FUNCTIONS = Set.of(
        "ABS", "AVG", "CAST", "COALESCE", "CONCAT", "COUNT", "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
        "EXP", "EXTRACT", "FLOOR", "LENGTH", "LN", "LOWER", "LTRIM", "MAX", "MIN", "MOD", "NULLIF", "POWER", "REPLACE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "ROUND", "RTRIM", "SIGN", "SQRT", "SUBSTR", "SUM", "TRIM", "UPPER"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$

    // Those of MySQL and MariaDB that their dialects' lists lack; a built-in function hides a stored one of its name there
    private static final Set<String> MYSQL_FUNCTIONS = Set.of(
        "CEIL", "CONVERT", "DATE", "GREATEST", "IF", "LAST_DAY", "LEFT", "MD5", "POSITION", "REPEAT", "RIGHT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "SECOND", "STR_TO_DATE", "TIMESTAMPDIFF", "UNHEX", "UTC_TIMESTAMP"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    // The databases that refuse a column of a grouped query that is neither grouped nor in an aggregate
    private static final Set<String> STRICT_GROUPING = Set.of("oracle", "postgresql", "sqlserver"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // Those of the READING_FUNCTIONS that make one row of many
    private static final Set<String> AGGREGATES = Set.of("AVG", "COUNT", "COUNT_BIG", "MAX", "MIN", "SUM"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    private static final Set<String> SET_OPERATIONS = Set.of("EXCEPT", "INTERSECT", "MINUS", "UNION"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    // Words of an expression that name no column
    private static final Set<String> EXPRESSION_WORDS = Set.of(
        "AND", "BETWEEN", "CASE", "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", "DISTINCT", "ELSE", "END", "IN", "IS", "LIKE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "NOT", "NULL", "OR", "THEN", "WHEN"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    private static final String CODE_CHARACTERS = "()[],.;=<>!+-*/%|&^~:0123456789"; //$NON-NLS-1$

    private final Target target;
    @Nullable
    private final String condition;
    private final boolean transactSql;
    private final boolean limitClause;
    // WITH and its list, as written
    @Nullable
    private final String with;
    // Set until bind() has found the table
    @Nullable
    private final SQLAffectedRowsJoin join;
    // Read already to find the rows of a join
    @Nullable
    private final SQLUndoTable table;

    private SQLAffectedRowsQuery(
        @NotNull Target target,
        @Nullable String condition,
        boolean transactSql,
        boolean limitClause,
        @Nullable String with,
        @Nullable SQLAffectedRowsJoin join,
        @Nullable SQLUndoTable table
    ) {
        this.target = target;
        this.condition = condition;
        this.transactSql = transactSql;
        this.limitClause = limitClause;
        this.with = with;
        this.join = join;
        this.table = table;
    }

    /**
     * The same rows with a WITH list before the SELECT.
     */
    @NotNull
    SQLAffectedRowsQuery with(@NotNull String with) {
        return new SQLAffectedRowsQuery(target, condition, transactSql, limitClause, with, join, table);
    }

    /**
     * The same rows once it is known which table they are of.
     */
    @NotNull
    SQLAffectedRowsQuery bound(@NotNull Target target, @NotNull String condition, @NotNull SQLUndoTable table) {
        return new SQLAffectedRowsQuery(target, condition, transactSql, limitClause, with, null, table);
    }

    /**
     * The query to run in the session of the reader: a join finds its table there. A query that is not bound has no texts
     * to run.
     *
     * @throws SQLUndoRefusedException when the rows can't be told with certainty
     */
    @NotNull
    SQLAffectedRowsQuery bind(@NotNull SQLDialect dialect, @NotNull SQLUndoTable.Reader reader) throws DBException {
        return join == null ? this : join.bind(this, dialect, reader);
    }

    /**
     * A name as the statement writes it.
     *
     * @param text without its quotes; quotes inside are as written
     */
    record Name(@NotNull String text, boolean quoted) {
    }

    /**
     * What the statement changes.
     *
     * @param reference  the table with its alias, as written
     * @param name       the table without the alias, as written
     * @param parts      the parts of the name; T-SQL {@code db..t} has two
     * @param update     UPDATE, else DELETE
     * @param setColumns the columns that an UPDATE sets, each to one value of its own; null when SET has another form, and for
     *                   a DELETE
     */
    record Target(
        @NotNull String reference,
        @NotNull String name,
        @NotNull List<Name> parts,
        boolean update,
        @Nullable List<Name> setColumns
    ) {
    }

    @NotNull
    Target getTarget() {
        return target;
    }

    /**
     * The table as {@link #bind} read it, null when nothing had to be read.
     */
    @Nullable
    SQLUndoTable getTable() {
        return table;
    }

    /**
     * Whether the query is an UPDATE or DELETE statement, whether or not its rows can be counted ({@link #create}).
     */
    public static boolean isUpdateOrDelete(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        return isStatement(dataSource, query, SQLQueryType.UPDATE) || isStatement(dataSource, query, SQLQueryType.DELETE);
    }

    /**
     * Whether the query is a DELETE statement.
     */
    public static boolean isDelete(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        return isStatement(dataSource, query, SQLQueryType.DELETE);
    }

    private static boolean isStatement(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query, @NotNull SQLQueryType type) {
        // The parser does not read every form
        return query.getType() == type
            || type.name().equalsIgnoreCase(SQLUtils.getFirstKeyword(dataSource.getSQLDialect(), query.getText()))
            || type.name().equals(SQLReadOnlyCheck.getWordAfterWith(query.getText()));
    }

    /**
     * The SELECT over the rows of the statement, or null when they can't be told with certainty from its text.
     *
     * @param query one statement as it will be sent, its parameters filled in
     */
    @Nullable
    public static SQLAffectedRowsQuery create(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        SQLDialect dialect = dataSource.getSQLDialect();
        String text = query.getText();
        if (dialect.getStatementPrefixLength(text) > 0) {
            return null;
        }
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        // A T-SQL batch of several statements is one query
        if (SQLReadOnlyCheck.getStatements(dataSource, syntaxManager, List.of(query)).size() != 1) {
            return null;
        }
        boolean transactSql = SQLReadOnlyCheck.isTransactSql(dialect);
        // MySQL and MariaDB: the dialects whose servers run the content of some comments
        boolean mysql = dialect.getExecutableCommentPrefixes().length > 0;
        List<CodeToken> tokens = new ArrayList<>(SQLReadOnlyCheck.getCodeTokens(dataSource, syntaxManager, text));
        if (!isPlainText(text, tokens, mysql)) {
            return null;
        }
        while (!tokens.isEmpty() && isCharacter(tokens.getLast(), ";")) { //$NON-NLS-1$
            tokens.removeLast();
        }
        SQLAffectedRowsQuery rowsQuery = new Reader(text, tokens, text, dialect, transactSql, mysql).read();
        return rowsQuery != null ? rowsQuery : SQLAffectedRowsJoin.read(text, tokens, dialect, transactSql, mysql);
    }

    /**
     * The number of the rows, one row and column.
     */
    @NotNull
    public String getCountText() {
        return getWithClause() + (transactSql ? "SELECT COUNT_BIG(*)" : "SELECT COUNT(*)") + getRowsClauses(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The rows. Some databases take the limit in the text ({@link #isLimitInText}); for the others the statement is limited.
     */
    @NotNull
    public String getRowsText(int limit) {
        return getRowsText(limit, "*"); //$NON-NLS-1$
    }

    /**
     * {@link #getRowsText(int)} with the select list given.
     */
    @NotNull
    String getRowsText(int limit, @NotNull String selectList) {
        return getWithClause() + (transactSql ? "SELECT TOP " + limit + " " : "SELECT ") + selectList + getRowsClauses() //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            + (limitClause ? "\nLIMIT " + limit : ""); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The columns of the table without a row.
     */
    @NotNull
    String getColumnsText() {
        return "SELECT *\nFROM " + target.reference() + "\nWHERE 1 = 0"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * All rows with the select list given.
     */
    @NotNull
    String getRowsText(@NotNull String selectList) {
        return getWithClause() + "SELECT " + selectList + getRowsClauses(); //$NON-NLS-1$
    }

    @NotNull
    private String getWithClause() {
        return with == null ? "" : with + "\n"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Whether {@link #getRowsText} holds the limit. The drivers of SQL Server, MySQL and MariaDB limit a statement by a
     * session setting ({@code SET ROWCOUNT}, {@code SQL_SELECT_LIMIT}), which may be the user's own.
     */
    public boolean isLimitInText() {
        return transactSql || limitClause;
    }

    // Each part on its own line: the user's text may end with a line comment
    @NotNull
    private String getRowsClauses() {
        if (join != null) {
            throw new IllegalStateException("The table of the statement is not known yet");
        }
        return "\nFROM " + target.reference() + (condition == null ? "" : "\nWHERE " + condition); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Whether the server reads the text as the tokens do: no comment whose content is run or that ends elsewhere on some
     * servers, no quote whose end depends on a session setting.
     */
    static boolean isPlainText(@NotNull String text, @NotNull List<CodeToken> tokens, boolean mysql) {
        int end = 0;
        for (CodeToken token : tokens) {
            if (!isPlainGap(text.substring(end, token.start()), mysql)) {
                return false;
            }
            end = token.end();
            String code = text.substring(token.start(), token.end());
            // Whether a backslash escapes the quote is a session setting (NO_BACKSLASH_ESCAPES, standard_conforming_strings)
            if (code.contains("\\'") || code.contains("\\\"") || code.contains("\\`")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                return false;
            }
        }
        return isPlainGap(text.substring(end), mysql);
    }

    // Spaces and plain comments
    private static boolean isPlainGap(@NotNull String gap, boolean mysql) {
        int i = 0;
        while (i < gap.length()) {
            if (Character.isWhitespace(gap.charAt(i))) {
                i++;
            } else if (gap.startsWith("/*", i)) { //$NON-NLS-1$
                int end = gap.indexOf("*/", i + 2); //$NON-NLS-1$
                if (end < 0) {
                    return false;
                }
                String comment = gap.substring(i + 2, end);
                // Hints, content the server runs, and a nested comment (it ends at the first or at the last closing)
                if (comment.startsWith("+") || comment.startsWith("!") || comment.startsWith("M!") || comment.contains("/*")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    return false;
                }
                i = end + 2;
            } else if (gap.startsWith("--", i) || mysql && gap.charAt(i) == '#') { //$NON-NLS-1$
                int end = gap.indexOf('\n', i);
                String comment = gap.substring(i, end < 0 ? gap.length() : end);
                if (comment.startsWith("--+") || mysql && comment.length() > 2 && comment.startsWith("--") //$NON-NLS-1$ //$NON-NLS-2$
                    && !Character.isWhitespace(comment.charAt(2))) {
                    return false;
                }
                int carriageReturn = comment.indexOf('\r');
                if (carriageReturn >= 0 && carriageReturn < comment.length() - 1) {
                    // Some servers end the comment there
                    return false;
                }
                i = end < 0 ? gap.length() : end + 1;
            } else {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the word (upper case) stands before a parenthesis as a keyword or a type.
     */
    static boolean isKeywordBeforeParenthesis(@NotNull String word) {
        return KEYWORDS_BEFORE_PARENTHESIS.contains(word) || TYPES.contains(word);
    }

    /**
     * Whether the word (upper case) is known as a built-in function of the database.
     */
    static boolean isBuiltInFunction(@NotNull SQLDialect dialect, @NotNull String word, boolean mysql) {
        return COMMON_FUNCTIONS.contains(word) || mysql && MYSQL_FUNCTIONS.contains(word)
            || dialect.getFunctions().stream().anyMatch(word::equalsIgnoreCase);
    }

    private static boolean isCharacter(@NotNull CodeToken token, @NotNull String character) {
        return !token.name() && token.text().equals(character);
    }

    @NotNull
    static String upper(@NotNull CodeToken token) {
        return token.text().toUpperCase(Locale.ENGLISH);
    }

    /**
     * Reads the tokens of one statement as the form whose rows can be told.
     */
    static class Reader {
        final String text;
        final List<CodeToken> tokens;
        private final String statementText;
        final SQLDialect dialect;
        final boolean transactSql;
        final boolean mysql;
        // The parts of the table name and the alias, upper case: what may qualify a column
        final Set<String> tableNames = new HashSet<>();
        final List<Name> nameParts = new ArrayList<>();
        // The columns of SET, null once one of its assignments is not "column = value"
        @Nullable
        List<Name> setColumns;
        // What stands before the dot of each column of SET, null where there is no dot
        final List<Name> setQualifiers = new ArrayList<>();
        int pos;

        /**
         * @param text          what the tokens are of
         * @param tokens        those of the statement, without a WITH before it
         * @param statementText the statement as the parser reads it
         */
        Reader(
            @NotNull String text,
            @NotNull List<CodeToken> tokens,
            @NotNull String statementText,
            @NotNull SQLDialect dialect,
            boolean transactSql,
            boolean mysql
        ) {
            this.text = text;
            this.tokens = tokens;
            this.statementText = statementText;
            this.dialect = dialect;
            this.transactSql = transactSql;
            this.mysql = mysql;
        }

        @Nullable
        SQLAffectedRowsQuery read() {
            boolean update = isWordAt(0, "UPDATE"); //$NON-NLS-1$
            if (!update && !isWordAt(0, "DELETE")) { //$NON-NLS-1$
                return null;
            }
            pos = 1;
            if (!update && isWordAt(pos, "FROM")) { //$NON-NLS-1$
                pos++;
            }
            int tableStart = pos;
            if (!readTableName()) {
                return null;
            }
            String name = getText(tableStart, pos);
            String alias = null;
            boolean aliasWord = isWordAt(pos, "AS"); //$NON-NLS-1$
            if (transactSql && pos < tokens.size() && !isWordAt(pos, update ? "SET" : "WHERE")) { //$NON-NLS-1$ //$NON-NLS-2$
                // T-SQL names no alias here, the server refuses the statement
                return null;
            }
            if (aliasWord) {
                pos++;
            }
            if (isName(pos)) {
                alias = tokens.get(pos).text();
                tableNames.add(upper(tokens.get(pos)));
                pos++;
            } else if (aliasWord) {
                return null;
            }
            String table = getText(tableStart, pos);
            if (update) {
                if (!isWordAt(pos, "SET") || !skipAssignments(false)) { //$NON-NLS-1$
                    return null;
                }
            }
            String condition = null;
            if (pos < tokens.size()) {
                if (!isWordAt(pos, "WHERE") || pos + 1 >= tokens.size() //$NON-NLS-1$
                    || !isReadingCondition(pos + 1, tokens.size(), getUnqualifiedNames(pos + 1, tokens.size()))) {
                    return null;
                }
                condition = getText(pos + 1, tokens.size());
            }
            if (!isSameStatement(update, alias, condition != null)) {
                return null;
            }
            return create(new Target(table, name, nameParts, update, setColumns), condition, null);
        }

        @NotNull
        final SQLAffectedRowsQuery create(@NotNull Target target, @Nullable String condition, @Nullable SQLAffectedRowsJoin join) {
            return new SQLAffectedRowsQuery(target, condition, transactSql, mysql, null, join, null);
        }

        /**
         * Reads {@code name[.name…]} (T-SQL also {@code db..name}) into {@link #nameParts}.
         *
         * @return false when there is no such name
         */
        final boolean readTableName() {
            while (nameParts.isEmpty() ? isName(pos) : pos < tokens.size() && tokens.get(pos).name() && isPlainCode(pos)) {
                tableNames.add(upper(tokens.get(pos)));
                nameParts.add(getName(pos));
                pos++;
                if (!isCharacterAt(pos, ".")) { //$NON-NLS-1$
                    return true;
                }
                while (isCharacterAt(pos, ".")) { //$NON-NLS-1$
                    pos++;
                }
            }
            return false;
        }

        @NotNull
        final Name getName(int index) {
            return new Name(tokens.get(index).text(), tokens.get(index).quoted());
        }

        /**
         * Moves from SET to the WHERE of the statement or its end.
         *
         * @param join a FROM may end the assignments as well
         * @return false when another clause or statement begins before, or a value reads the state of the statement before
         */
        final boolean skipAssignments(boolean join) {
            int depth = 0;
            setColumns = new ArrayList<>();
            setQualifiers.clear();
            readSetColumn(pos + 1);
            for (pos++; pos < tokens.size(); pos++) {
                CodeToken token = tokens.get(pos);
                if (depth == 0 && isCharacter(token, ",")) { //$NON-NLS-1$
                    readSetColumn(pos + 1);
                }
                depth += getDepthChange(token);
                if (depth < 0 || isStatementState(token)) {
                    return false;
                }
                if (depth == 0 && isKeyword(pos)) {
                    if (isWordAt(pos, "WHERE") || join && isWordAt(pos, "FROM") && !isWordAt(pos - 1, "DISTINCT")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        return true;
                    }
                    if (OTHER_CLAUSES.contains(upper(token))) {
                        return false;
                    }
                }
            }
            return depth == 0;
        }

        /**
         * Reads the {@code [table.]column =} that begins an assignment. Any other form (a variable, a list, an array element,
         * a field, a method, {@code +=}) ends the reading of the columns: {@link #setColumns} is null then.
         */
        private void readSetColumn(int from) {
            if (setColumns == null) {
                return;
            }
            int column = from;
            Name qualifier = null;
            // In PostgreSQL the name before a dot is a column of a composite type
            if (isCharacterAt(from + 1, ".") && !"postgresql".equals(dialect.getDialectId())) { //$NON-NLS-1$ //$NON-NLS-2$
                if (!tokens.get(from).name() || !tableNames.contains(upper(tokens.get(from)))) {
                    setColumns = null;
                    return;
                }
                qualifier = getName(from);
                column += 2;
            }
            if (column >= tokens.size() || !tokens.get(column).name() || !isPlainCode(column) || !isCharacterAt(column + 1, "=")) { //$NON-NLS-1$
                setColumns = null;
                return;
            }
            setColumns.add(getName(column));
            setQualifiers.add(qualifier);
        }

        /**
         * Whether JSQLParser reads the same columns of SET, each with one value.
         */
        final boolean isSameSetColumns(@NotNull Update update) {
            List<UpdateSet> sets = update.getUpdateSets();
            if (setColumns == null || sets == null || sets.size() != setColumns.size()) {
                return false;
            }
            for (int i = 0; i < sets.size(); i++) {
                UpdateSet set = sets.get(i);
                if (set.getColumns() == null || set.getColumns().size() != 1 || set.getValues() == null || set.getValues().size() != 1) {
                    return false;
                }
                String parsed = set.getColumns().getFirst().getColumnName();
                Name column = setColumns.get(i);
                if (parsed == null || !parsed.equals(column.text())
                    && !(column.quoted() && parsed.length() == column.text().length() + 2 && parsed.startsWith(column.text(), 1))) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Whether the tokens are one condition, or a query in parentheses, that only reads and gives the same rows in a SELECT.
         *
         * @param names what may qualify a column besides the {@link #tableNames}
         */
        final boolean isReadingCondition(int from, int to, @NotNull Set<String> names) {
            int depth = 0;
            for (int i = from; i < to; i++) {
                CodeToken token = tokens.get(i);
                depth += getDepthChange(token);
                if (depth < 0 || !isPlainCode(i) || isCharacter(token, ";") || isStatementState(token)) { //$NON-NLS-1$
                    return false;
                }
                if (!token.name()) {
                    continue;
                }
                String word = upper(token);
                if (SEQUENCE_WORDS.contains(word)) {
                    return false;
                }
                boolean call = isCharacterAt(i + 1, "("); //$NON-NLS-1$
                if (!isKeyword(i)) {
                    // A function of a schema or package, or one with a quoted name, is not known to be a built-in one
                    if (call) {
                        return false;
                    }
                } else {
                    if (NO_CONDITION_WORDS.contains(word)) {
                        return false;
                    }
                    if (depth == 0 && OTHER_CLAUSES.contains(word) && !(word.equals("FROM") && isWordAt(i - 1, "DISTINCT"))) { //$NON-NLS-1$ //$NON-NLS-2$
                        return false;
                    }
                    if (call && !KEYWORDS_BEFORE_PARENTHESIS.contains(word) && !TYPES.contains(word) && !isReadingFunction(i)) {
                        return false;
                    }
                }
                if (isCharacterAt(i + 1, ".") && !isCharacterAt(i - 1, ".") && !isWordAt(i - 1, "FROM") && !isWordAt(i - 1, "JOIN") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    && !tableNames.contains(word) && !names.contains(word)) {
                    // No table or alias of the statement: maybe a function of a package without parentheses (DBMS_RANDOM.VALUE)
                    return false;
                }
            }
            return depth == 0 && isDetermined(from, to);
        }

        /**
         * Whether the queries among the tokens give the same rows at every reading as far as their clauses tell. The server is
         * free to choose the row of a group that DISTINCT ON keeps, and the one a column outside GROUP BY is taken from.
         */
        private boolean isDetermined(int from, int to) {
            boolean strict = STRICT_GROUPING.contains(dialect.getDialectId());
            for (int i = from; i < to; i++) {
                if (isWordAt(i, "DISTINCT") && isWordAt(i + 1, "ON") //$NON-NLS-1$ //$NON-NLS-2$
                    || !strict && isWordAt(i, "SELECT") && !isGroupingDetermined(i + 1)) { //$NON-NLS-1$
                    return false;
                }
            }
            return true;
        }

        /**
         * Whether the query uses nothing of a group but what all its rows share, and aggregates.
         *
         * @param from after its SELECT
         */
        private boolean isGroupingDetermined(int from) {
            int depth = 0;
            int listEnd = -1;
            int group = -1;
            int having = -1;
            int end = from;
            boolean grouped = false;
            for (; end < tokens.size(); end++) {
                if (isCharacterAt(end, "(") && isWordAt(end + 1, "SELECT")) { //$NON-NLS-1$ //$NON-NLS-2$
                    // Its own groups are looked at by themselves
                    end = getGroupEnd(end) - 1;
                    continue;
                }
                int change = getDepthChange(tokens.get(end));
                if (depth + change < 0 || depth == 0 && isKeyword(end) && SET_OPERATIONS.contains(upper(tokens.get(end)))) {
                    break;
                }
                depth += change;
                if (depth == 0 && listEnd < 0 && isWordAt(end, "FROM")) { //$NON-NLS-1$
                    listEnd = end;
                } else if (depth == 0 && isWordAt(end, "GROUP")) { //$NON-NLS-1$
                    group = end;
                } else if (depth == 0 && isWordAt(end, "HAVING")) { //$NON-NLS-1$
                    having = end;
                }
                grouped |= isAggregate(end);
            }
            if (!grouped && group < 0 && (having < 0 || mysql)) {
                // HAVING alone is a condition on each row in MySQL
                return true;
            }
            if (listEnd < 0) {
                listEnd = end;
            }
            Grouping grouping = new Grouping(getSingleSource(listEnd + 1, end), getUnqualifiedNames(listEnd, end), new HashSet<>());
            if (group >= 0) {
                readGrouping(group + 2, having < 0 ? end : having, grouping);
            }
            // In MySQL a name in HAVING is one of the select list, of GROUP BY or of the query around, never another column
            return isGroupedList(from, listEnd, grouping) && (having < 0 || mysql || isGroupedList(having + 1, end, grouping));
        }

        /**
         * What a grouped query groups.
         *
         * @param source what may qualify a column of its only table, null when it reads more than one
         * @param names  every name that may be a table or alias of its FROM, upper case
         * @param items  the columns and function calls of GROUP BY ({@link #getItemText})
         */
        private record Grouping(@Nullable String source, @NotNull Set<String> names, @NotNull Set<String> items) {
        }

        // Anything but a column or a call is left out: what the select list takes from it is refused then
        private void readGrouping(int from, int to, @NotNull Grouping grouping) {
            for (int i = from; i < to; i++) {
                int itemEnd = getItemEnd(i);
                if (itemEnd > i && (itemEnd == to || isCharacterAt(itemEnd, ","))) { //$NON-NLS-1$
                    grouping.items().add(getItemText(i, itemEnd, grouping));
                }
                int depth = 0;
                for (; i < to && !(depth == 0 && isCharacterAt(i, ",")); i++) { //$NON-NLS-1$
                    depth += getDepthChange(tokens.get(i));
                }
            }
        }

        // The end of the column or the function call that begins here, the index itself when there is none
        private int getItemEnd(int index) {
            if (!tokens.get(index).name()) {
                return index;
            }
            if (isCharacterAt(index + 1, "(")) { //$NON-NLS-1$
                // NOT (…) and CASE (…) go on after the parenthesis
                return KEYWORDS_BEFORE_PARENTHESIS.contains(upper(tokens.get(index))) ? index : getGroupEnd(index + 1);
            }
            int last = index;
            while (isCharacterAt(last + 1, ".") && last + 2 < tokens.size() && tokens.get(last + 2).name()) { //$NON-NLS-1$
                last += 2;
            }
            return last + 1;
        }

        // After the parenthesis that closes the one at the index
        private int getGroupEnd(int index) {
            int depth = 0;
            int end = index;
            do {
                depth += getDepthChange(tokens.get(end++));
            } while (depth > 0 && end < tokens.size());
            return end;
        }

        /**
         * The text to compare a column or call by. The columns of the only table of a query are the same with and without its name.
         */
        @NotNull
        private String getItemText(int from, int to, @NotNull Grouping grouping) {
            int start = from;
            if (to - from == 3 && isCharacterAt(from + 1, ".") && upper(tokens.get(from)).equals(grouping.source())) { //$NON-NLS-1$
                start += 2;
            }
            StringBuilder result = new StringBuilder();
            for (int i = start; i < to; i++) {
                CodeToken token = tokens.get(i);
                result.append(token.name() ? upper(token) : text.substring(token.start(), token.end())).append(' ');
            }
            return result.toString();
        }

        // The alias or name of the table when it is all of the FROM clause
        @Nullable
        private String getSingleSource(int from, int to) {
            int i = from;
            while (i < to && isName(i) && isCharacterAt(i + 1, ".")) { //$NON-NLS-1$
                i += 2;
            }
            if (i >= to || !isName(i)) {
                return null;
            }
            int name = i++;
            if (isWordAt(i, "AS")) { //$NON-NLS-1$
                i++;
            }
            if (i < to && isName(i) && !isWordAt(i, "GROUP") && !isWordAt(i, "HAVING")) { //$NON-NLS-1$ //$NON-NLS-2$
                name = i++;
            }
            return i >= to || isWordAt(i, "WHERE") || isWordAt(i, "GROUP") || isWordAt(i, "HAVING") ? upper(tokens.get(name)) : null; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }

        private boolean isAggregate(int index) {
            if (!isCharacterAt(index + 1, "(") || !isKeyword(index) || !AGGREGATES.contains(upper(tokens.get(index)))) { //$NON-NLS-1$
                return false;
            }
            if (isWordAt(index, "MAX") || isWordAt(index, "MIN")) { //$NON-NLS-1$ //$NON-NLS-2$
                // With more than one argument SQLite compares the values of one row
                int depth = 0;
                for (int i = index + 1; i < getGroupEnd(index + 1); i++) {
                    depth += getDepthChange(tokens.get(i));
                    if (depth == 1 && isCharacterAt(i, ",")) { //$NON-NLS-1$
                        return false;
                    }
                }
            }
            return true;
        }

        private boolean isGroupedList(int from, int to, @NotNull Grouping grouping) {
            int i = from;
            while (i < to) {
                if (isWordAt(i, "SELECT")) { //$NON-NLS-1$
                    return false;
                }
                if (isAggregate(i)) {
                    i = getGroupEnd(i + 1);
                    continue;
                }
                if (isCharacterAt(i, "*") && (i == from || isCharacterAt(i - 1, ",") || isCharacterAt(i - 1, "."))) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    return false;
                }
                int itemEnd = getItemEnd(i);
                if (itemEnd > i && grouping.items().contains(getItemText(i, itemEnd, grouping))) {
                    i = itemEnd;
                    continue;
                }
                if (mysql && isWordAt(i, "INTERVAL") && isLiteral(i + 1)) { //$NON-NLS-1$
                    // INTERVAL 30 DAY
                    do {
                        i++;
                    } while (isLiteral(i) || isCharacterAt(i, ".")); //$NON-NLS-1$
                    i++;
                    continue;
                }
                if (!tokens.get(i).name()
                    || isKeyword(i) && (isCharacterAt(i + 1, "(") || EXPRESSION_WORDS.contains(upper(tokens.get(i))))) { //$NON-NLS-1$
                    i++;
                    continue;
                }
                if (isWordAt(i, "AS")) { //$NON-NLS-1$
                    // An alias or the type of a cast
                    i += 2;
                    continue;
                }
                if (i > from && (i + 1 == to || isCharacterAt(i + 1, ",")) && isExpressionEnd(i - 1)) { //$NON-NLS-1$
                    // An alias without AS
                    i++;
                    continue;
                }
                if (itemEnd - i < 3 || grouping.names().contains(upper(tokens.get(itemEnd - 3)))) {
                    return false;
                }
                // A column of the query around, one value for all the groups
                i = itemEnd;
            }
            return true;
        }

        private boolean isExpressionEnd(int index) {
            return tokens.get(index).name()
                ? !isKeyword(index) || !EXPRESSION_WORDS.contains(upper(tokens.get(index))) || isWordAt(index, "END") //$NON-NLS-1$
                : isCharacterAt(index, ")") || isLiteral(index); //$NON-NLS-1$
        }

        // A string or a digit of a number
        private boolean isLiteral(int index) {
            return index < tokens.size() && (isString(tokens.get(index))
                || !tokens.get(index).name() && Character.isDigit(tokens.get(index).text().charAt(0)));
        }

        // The names that no dot follows: columns, and the tables and aliases of the subqueries
        @NotNull
        final Set<String> getUnqualifiedNames(int from, int to) {
            Set<String> names = new HashSet<>();
            for (int i = from; i < to; i++) {
                if (tokens.get(i).name() && !isCharacterAt(i + 1, ".")) { //$NON-NLS-1$
                    names.add(upper(tokens.get(i)));
                }
            }
            return names;
        }

        /**
         * Whether the name before a parenthesis is a built-in function that only reads. A name of the list that the database
         * does not have itself may be the user's own function, so the database must be known to have it.
         */
        private boolean isReadingFunction(int index) {
            String word = upper(tokens.get(index));
            if (!READING_FUNCTIONS.contains(word)) {
                return false;
            }
            if (mysql && tokens.get(index).end() != tokens.get(index + 1).start()) {
                // With a space before the parenthesis MySQL looks for a stored function first
                return false;
            }
            // T-SQL calls a user's scalar function only with its schema
            return transactSql || isBuiltInFunction(dialect, word, mysql);
        }

        /**
         * Whether JSQLParser reads the statement as the tokens do, with nothing but the table, the assignments and the condition.
         */
        private boolean isSameStatement(boolean update, @Nullable String alias, boolean hasCondition) {
            Statement statement;
            try {
                statement = SQLSemanticProcessor.parseQuery(dialect, statementText);
            } catch (Throwable e) {
                log.debug("Affected rows are not counted, the statement can't be parsed: " + e.getMessage());
                return false;
            }
            Table target;
            Expression where;
            if (update && statement instanceof Update stat) {
                target = stat.getTable();
                where = stat.getWhere();
                if (!CommonUtils.isEmpty(stat.getWithItemsList()) || stat.getPreferringClause() != null || stat.getFromItem() != null
                    || !CommonUtils.isEmpty(stat.getJoins()) || !CommonUtils.isEmpty(stat.getStartJoins()) || stat.getOracleHint() != null
                    || !CommonUtils.isEmpty(stat.getOrderByElements()) || stat.getLimit() != null || stat.getReturningClause() != null
                    || stat.getModifierPriority() != null || stat.isModifierIgnore() || stat.getOutputClause() != null) {
                    return false;
                }
                if (!isSameSetColumns(stat)) {
                    setColumns = null;
                }
            } else if (!update && statement instanceof Delete stat) {
                target = stat.getTable();
                where = stat.getWhere();
                if (!CommonUtils.isEmpty(stat.getWithItemsList()) || stat.getPreferringClause() != null || stat.getOracleHint() != null
                    || !CommonUtils.isEmpty(stat.getTables()) || !CommonUtils.isEmpty(stat.getUsingList())
                    || !CommonUtils.isEmpty(stat.getJoins()) || !CommonUtils.isEmpty(stat.getOrderByElements()) || stat.getLimit() != null
                    || stat.getReturningClause() != null || stat.getModifierPriority() != null || stat.isModifierIgnore()
                    || stat.isModifierQuick() || stat.getOutputClause() != null) {
                    return false;
                }
            } else {
                return false;
            }
            if (target == null || target.getPivot() != null || target.getUnPivot() != null || target.getIndexHint() != null
                || target.getSqlServerHints() != null || target.getSampleClause() != null || (where != null) != hasCondition) {
                return false;
            }
            long parsedParts = target.getNameParts().stream().filter(part -> !CommonUtils.isEmpty(part)).count();
            String parsedAlias = target.getAlias() == null ? null : target.getAlias().getName();
            return parsedParts == nameParts.size() && (alias == null ? parsedAlias == null : parsedAlias != null && parsedAlias.contains(alias));
        }

        @NotNull
        final String getText(int from, int to) {
            return text.substring(tokens.get(from).start(), tokens.get(to - 1).end());
        }

        final boolean isCharacterAt(int index, @NotNull String character) {
            return index >= 0 && index < tokens.size() && isCharacter(tokens.get(index), character);
        }

        // A key word is never quoted and never follows a dot
        final boolean isKeyword(int index) {
            return index >= 0 && index < tokens.size() && tokens.get(index).name() && !tokens.get(index).quoted()
                && !isCharacterAt(index - 1, "."); //$NON-NLS-1$
        }

        final boolean isWordAt(int index, @NotNull String word) {
            return isKeyword(index) && tokens.get(index).text().equalsIgnoreCase(word);
        }

        // A table name or an alias
        final boolean isName(int index) {
            return index < tokens.size() && tokens.get(index).name() && isPlainCode(index)
                && (tokens.get(index).quoted() || !NO_NAMES.contains(upper(tokens.get(index))));
        }

        /**
         * Whether the token is code the server reads as written, not a marker of a parameter, a variable or a driver escape:
         * those have no value here or another one in the SELECT. The assignments may hold them, no row depends on them.
         */
        final boolean isPlainCode(int index) {
            CodeToken token = tokens.get(index);
            if (token.quoted() || isString(token)) {
                return true;
            }
            if (token.name()) {
                // A variable, a database link, an operator (PostgreSQL @>, #>) or a dollar parameter; T-SQL #t is a table
                String word = token.text();
                return word.indexOf('@') < 0 && !word.startsWith("$") && (transactSql || !word.startsWith("#")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            if (isCharacter(token, ":")) { //$NON-NLS-1$
                // "::" is a cast; one colon starts a parameter
                return isCharacterAt(index + 1, ":") && tokens.get(index + 1).start() == token.end() //$NON-NLS-1$
                    || isCharacterAt(index - 1, ":") && tokens.get(index - 1).end() == token.start(); //$NON-NLS-1$
            }
            return CODE_CHARACTERS.contains(token.text());
        }

        private static boolean isString(@NotNull CodeToken token) {
            return !token.name() && token.text().equals(SQLReadOnlyCheck.STRING_TOKEN_TEXT);
        }

        private static boolean isStatementState(@NotNull CodeToken token) {
            return token.name() && (STATEMENT_STATE.contains(upper(token)) || !token.quoted() && token.text().startsWith("@@")); //$NON-NLS-1$
        }

        static int getDepthChange(@NotNull CodeToken token) {
            if (token.name()) {
                return 0;
            }
            return switch (token.text()) {
                case "(", "[" -> 1; //$NON-NLS-1$ //$NON-NLS-2$
                case ")", "]" -> -1; //$NON-NLS-1$ //$NON-NLS-2$
                default -> 0;
            };
        }
    }
}
