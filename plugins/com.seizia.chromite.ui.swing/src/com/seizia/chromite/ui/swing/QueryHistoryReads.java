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
package com.seizia.chromite.ui.swing;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Whether a recorded statement only reads, for "Changes only" of the Query History window.
 *
 * 설계: 작업 기록에서 변경이 빠지면 안 되므로 읽기라고 확실한 문장만 읽기로 보고, 모르는 것은 모두 목록에 남긴다: 프로시저 호출, 블록, 이름을 모르는
 * 함수를 부르는 조회(PostgreSQL에서는 함수로 데이터를 바꾸는 일이 흔하다). 모델의 {@code SQLReadOnlyCheck}를 쓰지 않는 이유는 둘이다. 그 판정에는
 * 연결된 데이터 소스가 있어야 하는데 기록에는 끊긴 연결과 지운 연결의 문장도 있고, 연결 상태에 따라 같은 기간의 목록이 달라지면 안 된다. 또 함수 호출처럼
 * 알 수 없는 문장에 "쓰기 아님"으로 답한다(서버에 맡긴다).
 * <ul>
 *     <li>글의 첫 문장과 {@code ;} 뒤의 문장이 모두 읽는 낱말({@link #HEADS})로 시작해야 한다.</li>
 *     <li>데이터·개체·설정·세션을 바꾸는 낱말({@link #CHANGE_WORDS})이 어디에도 없어야 한다. T-SQL은 문장 사이에 구분자가 없어도 되기 때문이다.</li>
 *     <li>여는 괄호 앞의 이름은 아는 함수나 예약어({@link #KNOWN_BEFORE_PARENTHESIS})여야 한다.</li>
 *     <li>주석과 문자열은 빼고 본다. 어디까지가 문자열이나 주석인지 DB마다 다른 글자(역슬래시, {@code $$}, {@code q'}, {@code #}, 공백 없는 {@code --})가
 *     있으면 빼지 않고 글자 그대로 본다. 문장이 문자열로 잘못 읽혀 숨는 일을 막는다.</li>
 * </ul>
 * 가려내지 못하는 것: Oracle은 인수 없는 함수를 괄호 없이 부를 수 있어 열 이름과 구별되지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 810, docs/chromite/swing-sql-editor-plus.md "기록 내보내기")
 */
final class QueryHistoryReads {

    private static final Set<String> HEADS = words("SELECT WITH VALUES TABLE SHOW DESCRIBE DESC EXPLAIN"); //$NON-NLS-1$

    private static final Set<String> CHANGE_WORDS = words("""
        INSERT UPDATE DELETE MERGE UPSERT REPLACE TRUNCATE INTO CREATE ALTER DROP RENAME COMMENT GRANT REVOKE DENY
        EXEC EXECUTE CALL DO PERFORM BEGIN DECLARE COMMIT ROLLBACK SAVEPOINT SET RESET LOCK UNLOCK
        COPY LOAD UNLOAD IMPORT EXPORT BULK BACKUP RESTORE ATTACH DETACH INSTALL UNINSTALL HANDLER XA PRAGMA
        ANALYZE VACUUM CLUSTER REINDEX REFRESH OPTIMIZE REPAIR FLUSH PURGE FLASHBACK AUDIT NOAUDIT REASSIGN CHANGE CLONE BINLOG
        KILL SHUTDOWN RESTART STOP START CHECKPOINT RECONFIGURE DBCC WRITETEXT UPDATETEXT ENABLE DISABLE ADD REVERT SETUSER
        SEND RECEIVE MOVE NOTIFY LISTEN DISCARD ADMINISTER ASSOCIATE DISASSOCIATE NEXTVAL SETVAL
        """); //$NON-NLS-1$

    // REPLACE(a, b, c) and TRUNCATE(n, d) are functions; the statements of these names have no parenthesis there
    private static final Set<String> FUNCTIONS_AND_STATEMENTS = words("REPLACE TRUNCATE"); //$NON-NLS-1$

    // Key words, types, and the built-in functions of the bundled databases that only read
    private static final Set<String> KNOWN_BEFORE_PARENTHESIS = words("""
        SELECT FROM WHERE AND OR NOT IN EXISTS ANY SOME ALL ON USING JOIN APPLY LATERAL BY HAVING UNION EXCEPT INTERSECT MINUS
        AS CASE WHEN THEN ELSE BETWEEN LIKE ILIKE RLIKE REGEXP ESCAPE IS OVER FILTER GROUP PARTITION WITHIN SETS ROLLUP CUBE
        GROUPING DISTINCT TOP LIMIT OFFSET WITH VALUES ROW ARRAY MATERIALIZED OPTION INDEX KEY FOR PIVOT UNPIVOT TABLESAMPLE
        DIV MOD REPLACE TRUNCATE EXPLAIN
        CHAR VARCHAR VARCHAR2 NCHAR NVARCHAR NVARCHAR2 CHARACTER VARYING DECIMAL NUMERIC NUMBER DEC FLOAT DOUBLE REAL BIT BINARY
        VARBINARY RAW INT INTEGER BIGINT SMALLINT TINYINT TIME TIMESTAMP DATETIME DATETIME2 DATETIMEOFFSET INTERVAL
        COUNT COUNT_BIG SUM AVG MIN MAX STDDEV STDDEV_POP STDDEV_SAMP STDEV STDEVP VARIANCE VAR VARP VAR_POP VAR_SAMP MEDIAN
        GROUP_CONCAT STRING_AGG LISTAGG ARRAY_AGG JSON_AGG JSONB_AGG JSON_ARRAYAGG JSON_OBJECTAGG BOOL_AND BOOL_OR CHECKSUM_AGG
        ROW_NUMBER RANK DENSE_RANK PERCENT_RANK CUME_DIST NTILE LAG LEAD FIRST_VALUE LAST_VALUE NTH_VALUE
        PERCENTILE_CONT PERCENTILE_DISC
        COALESCE NULLIF ISNULL IFNULL NVL NVL2 IIF IF DECODE CHOOSE GREATEST LEAST CAST TRY_CAST CONVERT TRY_CONVERT PARSE TRY_PARSE
        TO_CHAR TO_DATE TO_NUMBER TO_TIMESTAMP TO_TIMESTAMP_TZ TO_CLOB TO_NCHAR FORMAT STR HEX UNHEX
        UPPER LOWER INITCAP TRIM LTRIM RTRIM BTRIM LPAD RPAD SUBSTR SUBSTRING MID LEFT RIGHT LEN LENGTH LENGTHB CHAR_LENGTH
        CHARACTER_LENGTH OCTET_LENGTH DATALENGTH CONCAT CONCAT_WS INSTR CHARINDEX PATINDEX POSITION LOCATE STRPOS REVERSE REPEAT
        REPLICATE SPACE STUFF TRANSLATE ASCII CHR UNICODE QUOTENAME SPLIT_PART STRING_SPLIT REGEXP_LIKE REGEXP_REPLACE REGEXP_SUBSTR
        REGEXP_INSTR REGEXP_COUNT REGEXP_MATCHES MD5 SHA1 SHA2 HASHBYTES CHECKSUM
        ABS CEIL CEILING FLOOR ROUND TRUNC SIGN SQRT POWER POW EXP LN LOG LOG10 LOG2 PI RAND RANDOM SIN COS TAN ASIN ACOS ATAN ATAN2
        NOW GETDATE GETUTCDATE SYSDATETIME SYSUTCDATETIME SYSDATETIMEOFFSET SYSDATE CURDATE CURTIME CURRENT_DATE CURRENT_TIME
        CURRENT_TIMESTAMP LOCALTIME LOCALTIMESTAMP UTC_TIMESTAMP DATE DATEADD DATEDIFF DATEDIFF_BIG DATEPART DATENAME DATE_ADD DATE_SUB
        DATE_FORMAT DATE_PART DATE_TRUNC DATETRUNC DATEFROMPARTS STR_TO_DATE STRFTIME JULIANDAY EXTRACT YEAR MONTH DAY HOUR MINUTE
        SECOND WEEK QUARTER DAYOFWEEK DAYOFYEAR WEEKDAY LAST_DAY EOMONTH ADD_MONTHS MONTHS_BETWEEN NEXT_DAY AGE TIMESTAMPDIFF
        TIMESTAMPADD UNIX_TIMESTAMP FROM_UNIXTIME MAKE_DATE GENERATE_SERIES UNNEST
        JSON_VALUE JSON_QUERY JSON_EXTRACT JSON_UNQUOTE JSON_OBJECT JSON_ARRAY JSON_LENGTH JSON_TABLE OPENJSON ISJSON TO_JSON TO_JSONB
        JSON_BUILD_OBJECT JSONB_BUILD_OBJECT ROW_TO_JSON
        VERSION USER CURRENT_USER SESSION_USER DATABASE CURRENT_DATABASE CURRENT_SCHEMA SCHEMA CONNECTION_ID DB_NAME DB_ID OBJECT_ID
        OBJECT_NAME SCHEMA_NAME SCHEMA_ID TYPE_NAME COL_NAME SERVERPROPERTY DATABASEPROPERTYEX OBJECTPROPERTY SUSER_SNAME SUSER_NAME
        USER_NAME SYS_CONTEXT USERENV TO_REGCLASS PG_GET_VIEWDEF PG_GET_FUNCTIONDEF PG_GET_CONSTRAINTDEF PG_GET_INDEXDEF
        PG_RELATION_SIZE PG_TOTAL_RELATION_SIZE PG_TABLE_SIZE PG_DATABASE_SIZE PG_SIZE_PRETTY PG_BACKEND_PID SQLITE_VERSION
        """); //$NON-NLS-1$

    private QueryHistoryReads() {
    }

    @NotNull
    private static Set<String> words(@NotNull String text) {
        return Set.copyOf(List.of(text.trim().split("\\s+"))); //$NON-NLS-1$
    }

    /**
     * Whether the text is sure to only read; false for everything else.
     */
    static boolean isRead(@NotNull String text) {
        String code = getCode(text);
        if (code == null) {
            code = text;
        }
        boolean read = false;
        int next = 0;
        while (next < code.length()) {
            int start = skipSpace(code, next);
            if (start < code.length() && code.charAt(start) != ';') {
                if (!isReadHead(code, start)) {
                    return false;
                }
                read = true;
            }
            int end = code.indexOf(';', start);
            next = end < 0 ? code.length() : end + 1;
        }
        return read && !hasChange(code);
    }

    /**
     * The first word in upper case, empty when the text starts with something else.
     */
    @NotNull
    static String getFirstWord(@NotNull String code) {
        int start = skipSpace(code, 0);
        return upper(code, start, wordEnd(code, start));
    }

    private static boolean isReadHead(@NotNull String code, int start) {
        int end = wordEnd(code, start);
        String head = upper(code, start, end);
        if (!HEADS.contains(head)) {
            return false;
        }
        // Oracle EXPLAIN PLAN writes the plan table
        int next = skipSpace(code, end);
        return !head.equals("EXPLAIN") || !upper(code, next, wordEnd(code, next)).equals("PLAN"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A word that changes something, NEXT VALUE FOR, or a parenthesis after a name that is no known function or key word.
     */
    private static boolean hasChange(@NotNull String code) {
        String previous = ""; //$NON-NLS-1$
        // Whether the last word or quoted name is one that a call of an unknown function has before its parenthesis
        boolean unknownName = false;
        int i = 0;
        while (i < code.length()) {
            char c = code.charAt(i);
            if (isWordPart(c)) {
                int end = wordEnd(code, i);
                String word = upper(code, i, end);
                if (CHANGE_WORDS.contains(word) && !(FUNCTIONS_AND_STATEMENTS.contains(word) && isBeforeParenthesis(code, end))
                    || word.equals("VALUE") && previous.equals("NEXT") //$NON-NLS-1$ //$NON-NLS-2$
                ) {
                    return true;
                }
                unknownName = !KNOWN_BEFORE_PARENTHESIS.contains(word) || i > 0 && code.charAt(i - 1) == '.';
                previous = word;
                i = end;
                continue;
            }
            if (c == '(' && unknownName) {
                return true;
            }
            if (!Character.isWhitespace(c)) {
                unknownName = c == '"' || c == ']' || c == '`';
            }
            i++;
        }
        return false;
    }

    private static boolean isBeforeParenthesis(@NotNull String code, int end) {
        int next = end;
        while (next < code.length() && Character.isWhitespace(code.charAt(next))) {
            next++;
        }
        return next < code.length() && code.charAt(next) == '(';
    }

    /**
     * The text without its comments and the content of its strings and quoted names, or null when it depends on the
     * database where one of them ends.
     */
    @Nullable
    static String getCode(@NotNull String text) {
        int length = text.length();
        StringBuilder code = new StringBuilder(length);
        int i = 0;
        while (i < length) {
            char c = text.charAt(i);
            char next = i + 1 < length ? text.charAt(i + 1) : 0;
            if (c == '\\' || c == '#' || c == '$') {
                return null;
            }
            if (c == '-' && next == '-') {
                if (i + 2 < length && !Character.isWhitespace(text.charAt(i + 2))) {
                    // MySQL reads 5--1 as 5 - -1
                    return null;
                }
                while (i < length && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
                    i++;
                }
            } else if (c == '/' && next == '*') {
                int end = text.indexOf("*/", i + 2); //$NON-NLS-1$
                int nested = text.indexOf("/*", i + 2); //$NON-NLS-1$
                // Nested comments end at the first */ in some databases; MySQL and MariaDB execute /*! */ and /*M! */
                if (end < 0 || nested >= 0 && nested < end || text.startsWith("!", i + 2) || text.startsWith("M!", i + 2)) { //$NON-NLS-1$ //$NON-NLS-2$
                    return null;
                }
                code.append(' ');
                i = end + 2;
            } else if (c == '\'' || c == '"' || c == '`') {
                int end = getQuotedEnd(text, i);
                if (end < 0) {
                    return null;
                }
                code.append(c).append(c);
                i = end;
            } else if (c == '[') {
                // [a name] in T-SQL, an index or a list elsewhere
                int end = text.indexOf(']', i);
                if (end < 0 || !text.substring(i + 1, end).chars().allMatch(QueryHistoryReads::isNamePart)) {
                    return null;
                }
                code.append("[]"); //$NON-NLS-1$
                i = end + 1;
            } else {
                code.append(c);
                i++;
            }
        }
        return code.toString();
    }

    /**
     * The end of a string or quoted name (a doubled quote stands for the quote itself), or -1 when it has none or depends
     * on the database.
     */
    private static int getQuotedEnd(@NotNull String text, int start) {
        char quote = text.charAt(start);
        if (quote == '\'' && start > 0 && Character.toLowerCase(text.charAt(start - 1)) == 'q') {
            // Oracle q'[ … ]'
            return -1;
        }
        int i = start + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\\') {
                return -1;
            }
            if (c == quote) {
                if (i + 1 >= text.length() || text.charAt(i + 1) != quote) {
                    return i + 1;
                }
                i++;
            }
            i++;
        }
        return -1;
    }

    private static boolean isNamePart(int c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == ' ' || c == '.' || c == ':' || c == ',';
    }

    /**
     * Skips spaces, and the comments before a statement in a text that is read as it was written.
     */
    private static int skipSpace(@NotNull String code, int from) {
        int i = from;
        while (i < code.length()) {
            char c = code.charAt(i);
            if (code.startsWith("--", i)) { //$NON-NLS-1$
                int end = code.indexOf('\n', i);
                i = end < 0 ? code.length() : end;
            } else if (code.startsWith("/*", i)) { //$NON-NLS-1$
                int end = code.indexOf("*/", i + 2); //$NON-NLS-1$
                i = end < 0 ? code.length() : end + 2;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else {
                break;
            }
        }
        return i;
    }

    private static int wordEnd(@NotNull String code, int from) {
        int end = from;
        while (end < code.length() && isWordPart(code.charAt(end))) {
            end++;
        }
        return end;
    }

    private static boolean isWordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c == '@';
    }

    @NotNull
    private static String upper(@NotNull String code, int from, int to) {
        return code.substring(from, to).toUpperCase(Locale.ROOT);
    }
}
