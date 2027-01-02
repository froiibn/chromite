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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.model.SQLServerDataSource;
import com.seizia.chromite.ext.mssql.model.data.SQLServerDateTimeOffsetHandler;
import com.seizia.chromite.ext.mssql.model.data.SQLServerDateTimeValueHandler;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.ext.sqlite.model.data.SQLiteGeometryValueHandler;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.ai.AITextUtils;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDUncertainTime;
import com.seizia.chromite.model.data.resultset.WholeNumberColumns;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.data.InstantReader;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSAttributeValueGuard;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Binds JSON values from the model to the column types of a table (row editing, CSV import, table copy).
 *
 * 설계: 모델이 보내는 값은 JSON의 문자열·수·참거짓뿐이다. 그대로 {@code setObject}하면 PostgreSQL은 문자열을 정수 열에 넣지 않는다.
 * 그래서 대상 열의 JDBC 형식({@code SELECT * ... WHERE 1=0}의 메타데이터)을 먼저 읽고, 수·날짜·참거짓은 그 형식의 Java 값으로 바꿔 묶는다.
 * 드라이버 전용 형식(uuid, json 등: {@link Types#OTHER})은 문자열을 형식 지정과 함께 넘겨 드라이버가 바꾸게 한다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-12-21 열 형식에 맞지 않는 값을 오류 글에 넣을 때 앞 100자를 두 반쪽 문자를 가르지 않고 자름({@link AITextUtils#characterEnd})
 *   (결함 653, docs/chromite/ai-agent.md "두 반쪽 문자를 가르지 않는 자르기")
 * - 2026-12-21 날짜 값을 앞 10자로 읽을 때도 두 반쪽 문자를 가르지 않음. 그 부분이 해석 오류 글에 들어가 모델에 간다 (결함 654, 같은 절)
 * - 2026-12-27 까닭이 없는 숫자 해석 오류({@code ""}, {@code 1e})에 "null"을 붙이지 않음 (작업 777)
 * - 2026-12-27 여러 비트의 열({@code BIT(8)})에 참거짓이 아니라 비트를 넣음({@link #bindBits}). 전에는 어떤 값을 줘도 0이 저장되었다
 *   (작업 932, docs/chromite/ai-agent.md "비트 열의 값")
 * - 2026-12-27 2^63 이상의 정수를 BIGINT 열에 보내 서버에 맡김: BIGINT UNSIGNED에 들어가는 수도 거절했다. strict 모드가 아닌
 *   MySQL·MariaDB의 정수와 비트 열은 범위를 확인하고, 참거짓 열에 주는 1이 아닌 수를 거짓으로 바꾸지 않음 (작업 937,
 *   docs/chromite/swing-data-transfer.md "정수 열에 들어가지 않는 수")
 * - 2026-12-28 참거짓 열에 주는 글자를 앱의 다른 곳처럼 읽고({@link DBValueFormatting#parseBoolean}) 다른 글자는 거절함: 거짓으로 넣었다.
 *   MySQL·MariaDB의 BIT(1)에 0과 1이 아닌 수도 거절함 (작업 946, docs/chromite/swing-data-transfer.md "참거짓 열에 넣는 글자")
 * - 2026-12-28 {@code 0044-03-15 BC}를 기원전 날짜로 읽고 다른 모양의 기원전 연도는 거절함({@link DateTimeDataFormatter#toIsoText}): 날짜 열에서는
 *   BC를 버려 서기 행을 고치고 지웠다. Oracle의 날짜 키가 행을 찾음({@link #bindTimestamp}): 언제나 0행이었다 (작업 936,
 *   docs/chromite/bc-dates.md "Agent 도구")
 * - 2026-12-28 PostgreSQL {@code timestamptz}에 글이 말하는 순간을 넣음({@link #toOffsetDateTime}). 드라이버가 시간대 없는 형식이라고
 *   하여 {@code 10:20:30Z}가 세션 시간대의 10:20:30이 되었다 (작업 936, docs/chromite/ai-agent.md "시간대가 있는 시각")
 * - 2026-12-28 MySQL·MariaDB {@code TIMESTAMP}에도 글이 말하는 순간을 넣고({@link #toSessionTime}), Oracle의 시간대가 있는 시각이 읽은 글을
 *   받고({@link #bindOracleInstant}), PostgreSQL이 {@code infinity}를 받음. {@code DATE}는 날짜 뒤의 글과 0시가 아닌 시각을 거절함: 앞 10자만
 *   읽었다. MySQL·MariaDB·SQL Server는 기원전 날짜를 거절함: 드라이버가 서기 날짜로 넣었다 (작업 957, 같은 절)
 * - 2026-12-28 SQLite의 날짜와 시각을 앱의 다른 곳과 같은 글로 쓰고, 읽은 값을 그대로 키로 받음({@link #bindSQLite}): 날짜에 {@code T}를 넣어
 *   앱이 쓴 행을 찾지 못했고, TIME 열과 형식 없는 열은 글을 모두 거절했다 (작업 969, docs/chromite/sqlite-date-text.md)
 * - 2026-12-28 {@code copyTable}의 이진 값, 참거짓을 그 형식으로 넣음: 이진 열에 {@code 0x00ff}라는 글이 저장되었다. PostgreSQL의 money, timetz,
 *   xml, bit, 배열과 MySQL의 {@code YEAR}, 하루를 넘는 {@code TIME}에 글을 넣을 수 있게 하고, SQLite의 정수 열은 2^63 이상을 거절함 (작업 972,
 *   docs/chromite/ai-agent.md "복사하고 내보내는 값")
 * - 2026-12-28 이진 열에 주는 글을 바이트로 읽고({@link #parseBytes}) 다른 글은 거절함: MySQL·MariaDB·SQLite가 {@code 0x00ff}를 글자로
 *   저장해, CSV로 내보낸 테이블을 다시 넣으면 이진 값이 바뀌었다 (작업 989, docs/chromite/ai-agent.md "이진 열에 주는 글")
 * - 2026-12-28 MariaDB의 {@code uuid} 열에 글을 넣음({@link #getMySQLType}): 드라이버가 모든 글을 거절했다 (작업 996,
 *   docs/chromite/ai-agent.md "MariaDB의 uuid 열")
 * - 2026-12-28 STRICT 테이블의 ANY 열도 형식 없는 열로 봄({@link #readSQLiteTypes}): 값을 바꾸지 않는다 (작업 971,
 *   docs/chromite/sqlite-type-mapping.md)
 * - 2026-12-28 앱의 시간대에 없는 시각을 오프셋 없이 순간을 담는 열에 주면 거절하고({@link #toOffsetDateTime}), 1582년 10월 5일부터 14일까지를
 *   SQL Server에는 그대로 넣고 Oracle에서는 거절함: 다른 시각이 저장되었고 모델은 그것을 볼 수 없었다 (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 SQLite의 어느 열에서나 {@code 0x00ff}로 보인 키를 바이트와 글로 함께 찾음({@link #getShownBytes}): 이진 열이 아니면 바이트를 찾지
 *   못했다 (작업 1006, docs/chromite/ai-agent.md "SQLite의 섞인 열")
 * - 2026-12-28 {@code copyTable}의 빈 글을 이진 열과 {@code sql_variant}에도 넣음({@link #takesEmptyText}): NULL이 되었다 (작업 1003,
 *   docs/chromite/ai-agent.md "복사하고 내보내는 값")
 * - 2026-12-28 열이 정해지지 않은 날짜 매개변수를 묶음({@link #bindDate}): Oracle에 {@code LocalDate}는 정오로, {@code LocalDateTime}은
 *   같은 시각과 다른 값으로 가서 {@code runLibraryQuery}가 행을 찾지 못했다 (작업 1008, docs/chromite/missing-times.md)
 * - 2026-12-28 {@link #bindDate}가 SQLite에 {@code T} 대신 빈칸이 든 글을 보냄: 앱과 SQLite가 쓴 시각을 찾지 못했다 (작업 1017,
 *   docs/chromite/sqlite-date-text.md "쿼리의 날짜 매개변수")
 * - 2026-12-28 Oracle에만 있는 윤일(1500-02-29)을 사이에 둔 시각을 거절함({@link #checkOracleLeapDay}): {@code 1500-03-01 05:00 +09:00}을 키로 주면
 *   2월 29일의 행이 지워졌다 (작업 1034, docs/chromite/bc-dates.md "드라이버가 읽지 못하는 날짜")
 * - 2026-12-28 SQL Server {@code datetimeoffset}의 1582년 10월도 다른 행의 값일 수 있는 키로 봄({@link #mayBeMoved}) (작업 1028,
 *   docs/chromite/offset-seconds.md)
 * - 2026-12-28 {@link #bindDate}가 기원전 날짜를 PostgreSQL, Oracle, SQLite에만 보냄: 다른 드라이버는 시대를 버린다. 기원전 연도를 읽는 곳을
 *   {@link DateTimeDataFormatter#toIsoText}로 옮기고 0년도 거절함 (작업 1035, docs/chromite/bc-dates.md "쿼리 매개변수")
 * - 2026-12-28 9999년 뒤의 연도를 읽는 곳을 {@link DateTimeDataFormatter#toIsoText}로 옮기고, 그런 해가 없는 DB에 보내지 않음({@link #bindDate}
 *   와 MySQL·MariaDB·SQL Server·Oracle의 날짜 열): {@code runLibraryQuery}의 비교가 NULL이 되었다 (작업 1042, docs/chromite/bc-dates.md
 *   "9999년 뒤의 연도")
 * - 2026-12-28 {@code copyTable}이 다른 DB의 글을 이진 열에 그 글의 바이트로 넣음({@link #getTextBytes}): Oracle에서 '12'가 0x12가 되고
 *   PostgreSQL과 SQL Server는 거절했다. 수도 그 숫자 글의 바이트로 넣음 (작업 1012, docs/chromite/ai-agent.md "복사하고 내보내는 값")
 * - 2026-12-28 열보다 긴 글을 보내기 전에 거절함({@link #checkText}): 서버는 끝의 빈칸을 말없이 자른다. PostgreSQL의 {@code name}과
 *   {@code "char"}는 어떤 글이든 자른다 (작업 1067, docs/chromite/ai-agent.md "서버가 바꿔 저장한 값")
 * - 2026-12-28 SQL Server의 {@code geometry}와 {@code geography} 열에 NULL과 바이트를 넣음. MySQL과 MariaDB의 기하도 받음(지금은
 *   {@link CopiedObjects}). {@code hierarchyid} 열의 빈 글은 루트({@code /})로 저장되지 않고 서버가 거절함 (작업 1108, docs/chromite/ai-agent.md
 *   "SQL Server의 기하 열")
 * - 2026-12-28 MySQL·MariaDB의 0이 든 날짜와 그 달에 없는 날을 글 그대로 보냄: 읽은 값을 키로 돌려줄 수 있어야 한다. 서버가 다른 날짜로 저장하면
 *   {@link MySQLWriteCheck}가 거절한다 (작업 1113, docs/chromite/mysql-zero-dates.md)
 * - 2026-12-28 SQL Server {@code datetimeoffset}에 주는 오프셋 없는 글도 앱의 시간대로 읽음: 서버가 +00:00으로 읽었다. 두 번 있는 시각은
 *   앞의 순간 (작업 977, docs/chromite/date-input.md "순간을 담는 열")
 * - 2026-12-28 {@code copyTable}이 숫자 열에 넣을 비트의 수({@link #getNumberOfBits}). Oracle의 {@code BINARY_FLOAT},
 *   {@code BINARY_DOUBLE}도 숫자 열로 봄 (작업 1115, docs/chromite/ai-agent.md "복사하고 내보내는 값")
 * - 2026-12-29 SQL이 다른 열로 읽을 이름의 열은 값과 키로 받지 않음({@link TableColumns#column}) (작업 979, docs/chromite/ai-agent.md
 *   "이름이 따옴표째인 열")
 * - 2026-12-29 SQL Server의 varchar, char, text 열이 담지 못하는 글자를 쓰기 전에 거절함({@link #checkText}). {@code 가}가 {@code ?}로 저장되고 성공이라고 했다
 *   (작업 1059, docs/chromite/ai-agent.md "SQL Server의 varchar 열")
 * - 2026-12-29 PostgreSQL enum 열에 값을 넣음. 드라이버가 VARCHAR라고 하여 서버가 거절했다 (작업 1061, docs/chromite/ai-agent.md "PostgreSQL의 enum 열")
 * - 2026-12-29 JSON의 참과 거짓을 수의 열에 1과 0으로 넣음. MySQL {@code BOOLEAN}이 거절되었다 (작업 1062, docs/chromite/ai-agent.md "수로 담는 참과 거짓")
 * - 2026-12-29 SQLite 기본 키의 열을 드라이버가 아니라 DB에서 읽음({@link #readSQLiteKey}). {@code describeTable}이 정렬 규칙을 붙인 이름과 주석에 적힌 열을 키라고 했다
 *   (작업 1081, docs/chromite/ai-agent.md "SQLite의 기본 키")
 * - 2026-12-29 서버가 반올림하는 DECIMAL(10,0) 열에 넣는 소수를 INT 열처럼 거절함({@link #checkWholeNumber}). 키는 전과 같음 (작업 1299,
 *   docs/chromite/swing-grid-editing.md "정수 열에 넣은 소수")
 * - 2026-12-29 PostgreSQL과 H2의 배열 열에 JSON 배열을 받음({@link #getArray}): 읽는 도구가 보이는 대로 넣으면 PostgreSQL은 거절했고, H2는 그 글 하나를
 *   원소로 저장했다 (작업 1294, 1306, docs/chromite/ai-agent.md "배열 열에 넣는 값")
 * - 2026-12-29 GeoPackage의 기하 열에 WKT를 GeoPackage 값으로 넣고, 읽는 도구가 보인 16진수를 SQLite의 기하 열에 바이트로 넣음({@link #getGeometry}).
 *   둘 다 글로 저장되었다 (작업 1295, docs/chromite/ai-agent.md "SQLite의 기하 열에 넣는 값")
 * - 2026-12-29 두 이름이 한 열을 뜻하면 거절함({@link TableColumns#columns}): SQLite는 값 하나를 말없이 버렸다 (작업 1282)
 * - 2026-12-30 SQLite가 다른 수로 저장할 수를 거절하고({@link #checkSQLiteNumber}), 복사하는 순간을 시간대 없는 열에 앱의 시간대로 넣음
 *   ({@link #toAppTime}) (작업 1353, docs/chromite/ai-agent.md "copyTable이 말없이 바꾸던 값")
 * - 2027-01-02 MariaDB에서도 세션에 두 번 있는 시각의 둘째 순간을 {@code TIMESTAMP}에 넣는 것을 거절함({@link #toSessionTime}): 말없이 1시간
 *   이른 순간을 저장했다 (작업 1375, docs/chromite/ai-agent.md "MySQL과 MariaDB의 TIMESTAMP를 복사할 때")
 * - 2027-01-02 PostgreSQL 배열의 요소가 글인지 {@link ArrayForm}에 담음: 날짜와 시각의 배열을 글로 받는 배열은 이것뿐임 (작업 1410)
 * - 2027-01-02 정수의 배열에 넣는 소수도 거절함({@link #checkWholeNumber}). 서버가 {@code numeric(10,0)[]}의 1.5를 알림 없이 2로 저장했다 (작업 1418,
 *   docs/chromite/ai-agent.md "배열 열에 주는 값")
 * - 2027-01-02 {@code NaN}과 무한대를 PostgreSQL {@code numeric}과 H2 {@code DECFLOAT}에 글로 보냄({@link #isNoNumber}). 그 열이 담는 값인데 거절했다 (작업 1420,
 *   docs/chromite/ai-agent.md "NaN과 무한대")
 * - 2027-01-02 PostgreSQL의 음수인 소수 자리를 바로 읽음({@link #getScale}). {@code numeric(10,-1)}에 소수가 말없이 0으로 들어갔다 (작업 1422,
 *   docs/chromite/postgresql-negative-scale.md)
 */
final class AgentValues {

    private static final Log log = Log.getLog(AgentValues.class);

    static final String INFINITY = "infinity";
    static final String NEGATIVE_INFINITY = "-infinity";
    private static final String MYSQL_TIMESTAMP = "TIMESTAMP";
    private static final int MYSQL_FRACTION_DIGITS = 6;
    private static final Pattern MYSQL_DATE = Pattern.compile("\\d{4}-\\d\\d-\\d\\d");
    private static final Pattern MYSQL_DATETIME = Pattern.compile(MYSQL_DATE + "([ T]\\d\\d:\\d\\d:\\d\\d(\\.\\d{1,6})?)?");
    // The times of MySQL that are no time of a day: negative ones and those from 24 hours up to the limit of the type
    private static final Pattern MYSQL_LONG_TIME = Pattern.compile("(-\\d{1,2}|-?([1-7]\\d\\d|8[0-2]\\d|83[0-8])|2[4-9]|[3-9]\\d):[0-5]\\d:[0-5]\\d(\\.\\d{1,6})?");
    private static final String POSTGRESQL_DAY_END = "24:00:00";
    // microsoft.sql.Types.SQL_VARIANT (the driver is not a dependency of this bundle)
    static final int SQLSERVER_SQL_VARIANT = -156;
    private static final String SQLITE_TIME = "TIME";
    private static final String SQLITE_ANY = "ANY";
    private static final Pattern SQLITE_BINARY = Pattern.compile("(?i)BLOB|BINARY");
    private static final Pattern BINARY_NAME = Pattern.compile("(?i)BLOB|BINARY|RAW|BYTE|IMAGE|BIT DATA|ROWVERSION|TIMESTAMP");
    private static final String HEX_PREFIX = "0x";
    // Not the types of a fixed length, which keep no spaces at the end
    private static final Pattern VARYING_TEXT = Pattern.compile("(?i)n?varchar2?|character varying");
    private static final String POSTGRESQL_NAME = "name";
    private static final int POSTGRESQL_NAME_BYTES = 63;
    private static final String POSTGRESQL_CHAR = "char";
    private static final String POSTGRESQL_UTF8 = "UTF8";
    private static final Pattern SQLSERVER_CODE_PAGE_TYPE = Pattern.compile("(var)?char\\b|text\\b");
    private static final Set<String> POSTGRESQL_TEXTS = Set.of("varchar", "text", POSTGRESQL_NAME);
    // A byte of the type "char" as the server writes it
    private static final Pattern POSTGRESQL_CHAR_OCTAL = Pattern.compile("\\\\[0-7]{3}");
    private static final String DECFLOAT = "DECFLOAT";
    private static final String POSTGRESQL_BYTEA_ARRAY = "_bytea";
    private static final String POSTGRESQL_NUMERIC = "numeric";
    private static final String POSTGRESQL_NUMERIC_ARRAY = "_numeric";
    private static final Set<String> POSTGRESQL_TEXT_ARRAYS = Set.of("_text", "_varchar", "_bpchar");
    private static final Pattern POSTGRESQL_ARRAY_PUNCTUATION = Pattern.compile("[{},\"\\s]+");
    // INTEGER ARRAY, INTEGER ARRAY[10]
    private static final Pattern SQL_ARRAY = Pattern.compile("(?i) ARRAY(\\[\\d+])?$");
    private static final String SQLITE_MAIN = "main";
    private static final Pattern SQLITE_NUMERIC = Pattern.compile("(?i)^(num|dec)");

    /**
     * @param precision  number of bits of a BIT column
     * @param mysqlType  name of the type on MySQL and MariaDB, which may store another number than the given one; null elsewhere
     * @param sqliteType name of the type on SQLite, empty for a column without one; null elsewhere. Its driver says NUMERIC for
     *                   every name it does not know
     * @param driverDate whether the driver writes the dates of this SQLite column ({@link SQLiteUtils#isDateLeftToDriver})
     * @param shown      whether the values are those a result showed, to be taken as they are (SQLite, where a column keeps
     *                   several forms of the same date)
     * @param oracle     a column of Oracle, whose driver sends a LocalDateTime that equals no stored value
     * @param postgresql a column of PostgreSQL, whose dates can be infinite
     * @param sqlServer  a column of SQL Server, whose driver rounds a time
     * @param ownText    whether the name of the type is no binary one. If the driver calls it binary, the server may read texts of
     *                   its own for it, such as /1/ for a hierarchyid of SQL Server
     * @param wholeNumber whether the server rounds a fraction for this DECIMAL column (10,0)
     * @param geometry   how a geometry column of SQLite holds its values, null for every other column
     * @param array      how an array column of PostgreSQL or H2 takes its values, null for every other column
     * @param limit      the longest text of the column, null for a column whose texts the server refuses itself or has no limit for
     * @param characters refuses a text whose characters SQL Server would store as other ones, null for a column that holds all
     */
    record ColumnType(
        int jdbcType,
        int precision,
        @Nullable String mysqlType,
        @Nullable String sqliteType,
        boolean driverDate,
        boolean shown,
        boolean oracle,
        boolean postgresql,
        boolean sqlServer,
        boolean ownText,
        boolean wholeNumber,
        @Nullable GeometryForm geometry,
        @Nullable ArrayForm array,
        @Nullable TextLimit limit,
        @Nullable DBSAttributeValueGuard characters
    ) {
        /**
         * Whether the database has only the years 1 to 9999. The drivers of those drop the era of a date BC, and MySQL without the
         * strict sql_mode stores a zero date for a later year.
         */
        boolean commonYears() {
            return mysqlType != null || sqlServer;
        }

        @NotNull
        ColumnType withShown(boolean shown) {
            return sqliteType == null ? this : new ColumnType(jdbcType, precision, mysqlType, sqliteType, driverDate, shown, oracle, postgresql, sqlServer, ownText, wholeNumber, geometry, array, limit, characters);
        }
    }

    /**
     * @param geoPackageSRID the SRID of the GeoPackage values, null for a column of texts (WKT) or without values
     */
    record GeometryForm(@Nullable Integer geoPackageSRID) {
    }

    /**
     * @param literal whether the server reads the text {1,NULL,3} of PostgreSQL. H2 makes an array of one element of any text
     * @param bytes   whether the elements are bytes
     * @param texts   whether the elements of a PostgreSQL array are texts
     * @param wholeNumbers whether the elements are numbers without a fraction
     */
    record ArrayForm(boolean literal, boolean bytes, boolean texts, boolean wholeNumbers) {
    }

    /**
     * @param bytes whether the length is one of bytes in UTF-8, otherwise of characters
     */
    record TextLimit(int length, boolean bytes) {
    }

    /**
     * @param zone an offset or a region (Asia/Seoul), null if the text has none
     */
    private record ZonedTime(@NotNull LocalDateTime local, @Nullable ZoneId zone) {
    }

    /**
     * Column name (as the database spells it) → type, in table order.
     *
     * @param misread the columns whose name SQL takes for another column ({@code DBStructUtils.getWriteRefusal}) → that column
     */
    record TableColumns(@NotNull Map<String, ColumnType> types, @NotNull Map<String, String> misread) {
        /**
         * The database spelling of a column name given by the model (case-insensitive).
         *
         * @throws AIToolArgumentException there is no such column, or a statement can't name it
         */
        @NotNull
        String column(@NotNull String name) throws AIToolArgumentException {
            if (types.containsKey(name)) {
                String refusal = getRefusal(name);
                if (refusal != null) {
                    throw new AIToolArgumentException(refusal);
                }
                return name;
            }
            for (String column : types.keySet()) {
                if (column.equalsIgnoreCase(name)) {
                    return column;
                }
            }
            throw new AIToolArgumentException("Column '" + name + "' not found; columns: " + String.join(", ", types.keySet()));
        }

        /**
         * The columns of the names, in their order.
         *
         * @throws AIToolArgumentException two of the names are one column: SQLite would keep one value and say nothing of the other
         */
        @NotNull
        List<String> columns(@NotNull Collection<String> names) throws AIToolArgumentException {
            Map<String, String> nameByColumn = new LinkedHashMap<>();
            for (String name : names) {
                String column = column(name);
                String other = nameByColumn.put(column, name);
                if (other != null) {
                    throw new AIToolArgumentException("'" + other + "' and '" + name + "' are both column '" + column + "' of the table, so one " +
                        "value would be lost. This call changed nothing: leave one out, or ask the user for a column for each");
                }
            }
            return new ArrayList<>(nameByColumn.keySet());
        }

        @Nullable
        String getRefusal(@NotNull String column) {
            String other = misread.get(column);
            return other == null ? null : "Column '" + column + "' can't be named in a statement of this connection: SQL would take its name"
                + " for column '" + other + "'";
        }

        @NotNull
        ColumnType type(@NotNull String column) {
            return types.getOrDefault(column, new ColumnType(Types.VARCHAR, 0, null, null, false, false, false, false, false, false, false, null, null, null, null));
        }
    }

    /**
     * The columns for values read from another SQLite table, which are copied as they are.
     */
    @NotNull
    static TableColumns asShown(@NotNull TableColumns columns) {
        Map<String, ColumnType> types = new LinkedHashMap<>(columns.types());
        types.replaceAll((name, type) -> type.withShown(true));
        return new TableColumns(types, columns.misread());
    }

    private AgentValues() {
    }

    @NotNull
    static TableColumns columns(
        @NotNull Connection connection,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table
    ) throws SQLException, AIToolArgumentException {
        Map<String, ColumnType> types = new LinkedHashMap<>();
        String quotedTable = table.quoted(dataSource);
        boolean sqlite = dataSource instanceof SQLiteDataSource;
        Map<String, String> declared = sqlite ? readSQLiteTypes(connection, table) : Map.of();
        String product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
        boolean mysql = isMySQL(connection);
        boolean oracle = product.contains("oracle");
        boolean postgresql = isPostgreSQL(connection);
        boolean sqlServer = product.contains("microsoft sql server");
        Map<String, DBSAttributeValueGuard> characters = sqlServer && dataSource instanceof SQLServerDataSource sqlServerDataSource
            ? getCharacterGuards(connection, sqlServerDataSource, quotedTable) : Map.of();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + quotedTable + " WHERE 1 = 0")) { //$NON-NLS-1$ //$NON-NLS-2$
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String sqliteType = !sqlite ? null
                    : "".equals(declared.get(meta.getColumnName(i))) ? "" : CommonUtils.notEmpty(meta.getColumnTypeName(i));
                types.put(meta.getColumnName(i), new ColumnType(
                    // The driver takes neither a NULL nor bytes for the numbers it has for these types
                    sqlServer && isSpatial(meta.getColumnTypeName(i)) ? Types.VARBINARY :
                        postgresql ? getPostgreType(meta, i) : mysql ? getMySQLType(meta, i) : meta.getColumnType(i),
                    meta.getPrecision(i),
                    mysql ? meta.getColumnTypeName(i) : null,
                    sqliteType,
                    sqliteType != null && isSQLiteDate(meta.getColumnType(i), sqliteType) && SQLiteUtils.isDateLeftToDriver(
                        dataSource, connection, quotedTable, AgentNames.quoteColumn(dataSource, meta.getColumnName(i))),
                    false,
                    oracle,
                    postgresql,
                    sqlServer,
                    !BINARY_NAME.matcher(CommonUtils.notEmpty(meta.getColumnTypeName(i))).find(),
                    !sqlite && isRoundedDecimal(meta, i),
                    sqlite ? getGeometryForm(connection, dataSource, table, quotedTable, meta.getColumnName(i), sqliteType) : null,
                    getArrayForm(meta, i, postgresql),
                    sqlite ? null : getTextLimit(connection, meta, i, postgresql),
                    characters.get(meta.getColumnName(i))
                ));
            }
        }
        SQLDialect dialect = dataSource.getSQLDialect();
        Map<String, String> misread = new HashMap<>();
        for (String name : types.keySet()) {
            if (!dialect.isObjectNamePlain() && dialect.isQuotedIdentifier(name) && types.containsKey(dialect.getUnquotedIdentifier(name))) {
                misread.put(name, dialect.getUnquotedIdentifier(name));
            }
        }
        return new TableColumns(types, misread);
    }

    /**
     * The checks of the columns that keep their texts in a code page. The server describes the query, so that views, synonyms and
     * tables of other databases are covered.
     */
    @NotNull
    private static Map<String, DBSAttributeValueGuard> getCharacterGuards(
        @NotNull Connection connection,
        @NotNull SQLServerDataSource dataSource,
        @NotNull String quotedTable
    ) {
        Map<String, DBSAttributeValueGuard> guards = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT name, system_type_name, collation_name FROM sys.dm_exec_describe_first_result_set(?, NULL, 0) WHERE collation_name IS NOT NULL")) {
            statement.setString(1, "SELECT * FROM " + quotedTable);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String column = rs.getString(1);
                    String type = rs.getString(2);
                    String collation = rs.getString(3);
                    if (SQLSERVER_CODE_PAGE_TYPE.matcher(type).lookingAt()) {
                        guards.put(column, value -> dataSource.checkCodePage(new VoidProgressMonitor(), column, type, collation, value));
                    }
                }
            }
        } catch (SQLException e) {
            // SQL Server before 2012
            log.debug("Can't read the collations of " + quotedTable, e);
        }
        return guards;
    }

    @Nullable
    private static GeometryForm getGeometryForm(
        @NotNull Connection connection,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table,
        @NotNull String quotedTable,
        @NotNull String column,
        @NotNull String type
    ) throws SQLException, AIToolArgumentException {
        if (!List.of(SQLiteGeometryValueHandler.GEOMETRY_TYPES).contains(type.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            return new GeometryForm(SQLiteGeometryValueHandler.getGeoPackageSRID(
                connection, table.name(), column, quotedTable, AgentNames.quoteColumn(dataSource, column)));
        } catch (DBCException e) {
            throw new SQLException(e.getMessage(), e);
        }
    }

    @Nullable
    private static ArrayForm getArrayForm(@NotNull ResultSetMetaData meta, int column, boolean postgresql) throws SQLException {
        if (meta.getColumnType(column) != Types.ARRAY) {
            return null;
        }
        String type = CommonUtils.notEmpty(meta.getColumnTypeName(column));
        if (postgresql) {
            // The driver gives the digits of the elements
            boolean wholeNumbers = WholeNumberColumns.isWholeNumberArray(type.equals(POSTGRESQL_NUMERIC_ARRAY) && meta.getPrecision(column) > 0
                ? "numeric(" + meta.getPrecision(column) + "," + getScale(meta, column) + ")[]" : type); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return new ArrayForm(true, type.equals(POSTGRESQL_BYTEA_ARRAY), POSTGRESQL_TEXT_ARRAYS.contains(type), wholeNumbers);
        }
        return SQL_ARRAY.matcher(type).find()
            ? new ArrayForm(false, SQLITE_BINARY.matcher(type).find(), false, WholeNumberColumns.isWholeNumberArray(type)) : null;
    }

    private static boolean isRoundedDecimal(@NotNull ResultSetMetaData meta, int column) throws SQLException {
        int type = meta.getColumnType(column);
        // A decimal type without a precision keeps decimals, and so do FLOAT of Oracle and DECFLOAT, whose precision says nothing
        // of the scale
        return (type == Types.NUMERIC || type == Types.DECIMAL) && meta.getPrecision(column) > 0
            && getScale(meta, column) <= 0 && meta.getScale(column) != CopyTypes.ORACLE_NO_SCALE
            && !CommonUtils.notEmpty(meta.getColumnTypeName(column)).toUpperCase(Locale.ROOT).startsWith(DECFLOAT);
    }

    /**
     * @return the scale of the column. The driver of PostgreSQL tells 2047 for the -1 of numeric(10,-1)
     */
    static int getScale(@NotNull ResultSetMetaData meta, int column) throws SQLException {
        return getScale(meta.getColumnTypeName(column), meta.getScale(column));
    }

    static int getScale(@Nullable String typeName, int scale) {
        return POSTGRESQL_NUMERIC.equals(typeName) || POSTGRESQL_NUMERIC_ARRAY.equals(typeName)
            ? PostgreUtils.getNumericScale(scale) : scale;
    }

    private static boolean isSpatial(@Nullable String typeName) {
        return SQLServerConstants.TYPE_GEOMETRY.equals(typeName) || SQLServerConstants.TYPE_GEOGRAPHY.equals(typeName);
    }

    /**
     * The lengths that a server applies by cutting without an error: of spaces at the end by the SQL standard, of every text for two
     * types of PostgreSQL. A length that the server counts in bytes is read as one of characters: no character takes less than a byte.
     */
    @Nullable
    private static TextLimit getTextLimit(@NotNull Connection connection, @NotNull ResultSetMetaData meta, int column, boolean postgresql)
        throws SQLException {
        String type = CommonUtils.notEmpty(meta.getColumnTypeName(column));
        if (postgresql && (type.equals(POSTGRESQL_NAME) || type.equals(POSTGRESQL_CHAR))) {
            boolean utf8;
            try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery("SHOW server_encoding")) {
                utf8 = rs.next() && POSTGRESQL_UTF8.equalsIgnoreCase(rs.getString(1));
            }
            return new TextLimit(type.equals(POSTGRESQL_NAME) ? POSTGRESQL_NAME_BYTES : 1, utf8);
        }
        int length = meta.getPrecision(column);
        return length > 0 && VARYING_TEXT.matcher(type).matches() ? new TextLimit(length, false) : null;
    }

    /**
     * Refuses a text that the server would cut or change without an error, before the call writes anything.
     *
     * @param padded the value is of a column of a fixed length, whose spaces at the end are no part of the text
     */
    static void checkText(@Nullable Object value, @NotNull String column, @NotNull ColumnType type, int row, boolean padded)
        throws AIToolArgumentException {
        TextLimit limit = type.limit();
        String text = value instanceof String s ? s : value instanceof JsonElement json && !json.isJsonNull() ? getText(json) : null;
        if (text != null && type.characters() != null) {
            try {
                type.characters().checkWrittenValue(text);
            } catch (DBCException e) {
                throw new AIToolArgumentException("Row " + row + ": " + e.getMessage() + " No row was written.");
            }
        }
        if (limit == null || text == null || getLength(text, limit) <= limit.length()) {
            return;
        }
        String stripped = text;
        while (stripped.endsWith(" ")) {
            stripped = stripped.substring(0, stripped.length() - 1);
        }
        if (padded && getLength(stripped, limit) <= limit.length() ||
            type.postgresql() && limit.length() == 1 && POSTGRESQL_CHAR_OCTAL.matcher(text).matches()
        ) {
            return;
        }
        String unit = limit.bytes() ? "bytes" : "characters";
        throw new AIToolArgumentException("Row " + row + ", column " + column + ": the text '" + shorten(text) + "' has " +
            getLength(text, limit) + " " + unit + (stripped.length() < text.length() ? " with the spaces at its end" : "") +
            ", the column holds " + limit.length() + ". No row was written.");
    }

    private static int getLength(@NotNull String text, @NotNull TextLimit limit) {
        return limit.bytes() ? text.getBytes(StandardCharsets.UTF_8).length : text.codePointCount(0, text.length());
    }

    static boolean isPostgreSQL(@NotNull Connection connection) throws SQLException {
        return connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("postgresql");
    }

    static boolean isMySQL(@NotNull Connection connection) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
        return product.contains("mysql") || product.contains("mariadb");
    }

    /**
     * The driver tells timestamptz, timetz and money from other types by the name only, and names bool a BIT as it does bit.
     * BIT here: bit strings. OTHER: the server reads the text, which it does not for a parameter of a text type.
     */
    private static int getPostgreType(@NotNull ResultSetMetaData meta, int column) throws SQLException {
        int type = meta.getColumnType(column);
        return switch (meta.getColumnTypeName(column)) {
            case PostgreConstants.TYPE_TIMESTAMPTZ -> Types.TIMESTAMP_WITH_TIMEZONE;
            case PostgreConstants.TYPE_TIMETZ, PostgreConstants.TYPE_MONEY -> Types.OTHER;
            case PostgreConstants.TYPE_BIT, PostgreConstants.TYPE_VARBIT -> Types.BIT;
            case PostgreConstants.TYPE_BOOL -> Types.BOOLEAN;
            // An enum too is VARCHAR to the driver
            default -> type == Types.SQLXML || type == Types.ARRAY ||
                type == Types.VARCHAR && !POSTGRESQL_TEXTS.contains(meta.getColumnTypeName(column)) ? Types.OTHER : type;
        };
    }

    private static int getMySQLType(@NotNull ResultSetMetaData meta, int column) throws SQLException {
        if (MySQLConstants.TYPE_YEAR.equalsIgnoreCase(meta.getColumnTypeName(column))) {
            return Types.INTEGER;
        }
        int type = meta.getColumnType(column);
        // The uuid of MariaDB: its driver binds nothing as OTHER, and the server reads a text
        return type == Types.OTHER ? Types.CHAR : type;
    }

    /**
     * The types of the columns of a SQLite table as declared. In a result the driver names a column without a type by the value
     * of the first row.
     *
     * @return empty for a column that keeps its values as they are: one without a type, and one of type ANY in a STRICT table.
     *     In every other table ANY turns texts into numbers
     */
    @NotNull
    static Map<String, String> readSQLiteTypes(@NotNull Connection connection, @NotNull AgentNames.QName table) throws SQLException {
        Map<String, String> types = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT name, type FROM pragma_table_xinfo(?" + (table.schema() == null ? ")" : ", ?)"))) {
            statement.setString(1, table.name());
            if (table.schema() != null) {
                statement.setString(2, table.schema());
            }
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    types.put(rs.getString(1), CommonUtils.notEmpty(rs.getString(2)));
                }
            }
        }
        if (types.values().stream().anyMatch(SQLITE_ANY::equalsIgnoreCase)) {
            try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM pragma_table_list(?) WHERE strict AND schema = ?")) {
                statement.setString(1, table.name());
                statement.setString(2, table.schema() == null ? SQLITE_MAIN : table.schema());
                try (ResultSet rs = statement.executeQuery()) {
                    if (rs.next()) {
                        types.replaceAll((column, type) -> SQLITE_ANY.equalsIgnoreCase(type) ? "" : type);
                    }
                }
            }
        }
        return types;
    }

    /**
     * The primary key's columns in the key's order. The driver cuts them out of the text of the CREATE TABLE, with their
     * collations and from comments.
     */
    @NotNull
    static List<String> readSQLiteKey(@NotNull Connection connection, @NotNull AgentNames.QName table) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT name FROM pragma_table_xinfo(?" + (table.schema() == null ? ")" : ", ?)") + " WHERE pk > 0 ORDER BY pk")) {
            statement.setString(1, table.name());
            if (table.schema() != null) {
                statement.setString(2, table.schema());
            }
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString(1));
                }
            }
        }
        return columns;
    }

    /**
     * @param value JSON of the model, or a value read from another table: a text, a number, a truth value or bytes
     */
    static void bind(@NotNull PreparedStatement statement, int index, @Nullable Object value, @NotNull ColumnType type) throws SQLException {
        int sqlType = type.jdbcType();
        if (type.array() != null && value != null && !(value instanceof JsonNull)) {
            JsonArray array = getArray(value);
            if (type.array().literal()) {
                value = array == null ? value : getArrayLiteral(getArrayElements(array, type.array()));
            } else if (array == null) {
                throw new SQLException("Value '" + shorten(value instanceof JsonElement json ? getText(json) : value.toString()) +
                    "' does not fit an array column: Give a JSON array such as [1, null]");
            } else {
                statement.setArray(index, statement.getConnection().createArrayOf("VARCHAR", getArrayElements(array, type.array())));
                return;
            }
        }
        if (type.geometry() != null && !type.shown() && (value instanceof String || value instanceof JsonPrimitive primitive && primitive.isString()
            || value instanceof JsonElement json && !json.isJsonNull() && type.geometry().geoPackageSRID() != null)) {
            value = getGeometry(value instanceof JsonElement json ? getText(json) : value.toString(), type.geometry());
        }
        if (value instanceof JsonElement json && !json.isJsonNull() && holdsBytes(type)) {
            // A key of SQLite can be a number
            if (!type.shown() || !(json instanceof JsonPrimitive primitive && primitive.isNumber())) {
                value = parseBytes(getText(json), type);
            }
        }
        if (value instanceof String text && text.isEmpty() && type.sqliteType() == null && holdsBytes(type) && !type.ownText()) {
            // An empty text of another table. PostgreSQL and SQL Server refuse any text for a binary column, but a type with
            // texts of its own reads it itself: no bytes are the root (/) of a hierarchyid
            value = new byte[0];
        }
        if (value instanceof byte[] bytes) {
            if (takesBytes(type)) {
                statement.setBytes(index, bytes);
                return;
            }
            value = AgentJson.hexText(bytes);
        } else if (sqlType == SQLSERVER_SQL_VARIANT && value instanceof Number) {
            statement.setObject(index, value);
            return;
        } else if (isNumber(sqlType) && (value instanceof Boolean || value instanceof JsonPrimitive json && json.isBoolean())) {
            // MySQL and Oracle keep truth values in columns of numbers
            value = value.equals(true) || value instanceof JsonPrimitive json && json.getAsBoolean() ? 1 : 0;
        }
        boolean number = value instanceof Number || value instanceof JsonPrimitive primitive && primitive.isNumber();
        boolean truth = value instanceof JsonPrimitive primitive && primitive.isBoolean();
        boolean bits = type.postgresql() && sqlType == Types.BIT;
        if (bits && (truth || value instanceof Boolean)) {
            value = Boolean.parseBoolean(value instanceof JsonPrimitive primitive ? primitive.getAsString() : value.toString()) ? "1" : "0";
        }
        if (value instanceof JsonElement json) {
            value = json.isJsonNull() ? null : getText(json);
        }
        if (value == null) {
            statement.setNull(index, bits ? Types.OTHER : sqlType);
            return;
        }
        String text = value.toString();
        try {
            if (type.sqliteType() != null && !truth && bindSQLite(statement, index, text, number, type)) {
                return;
            }
            if (bits) {
                if (number && !text.equals("0") && !text.equals("1")) {
                    // 10 could be the number or two bits
                    throw new NumberFormatException("Bits are given as a text of 0 and 1");
                }
                statement.setObject(index, text, Types.OTHER);
                return;
            }
            if (sqlType == Types.BIT && type.precision() > 1) {
                bindBits(statement, index, text.trim(), number, type);
                return;
            }
            if (type.postgresql() && isInfinity(text.trim()) &&
                (sqlType == Types.DATE || sqlType == Types.TIMESTAMP || sqlType == Types.TIMESTAMP_WITH_TIMEZONE)) {
                statement.setObject(index, text.trim(), Types.OTHER);
                return;
            }
            if (type.mysqlType() != null && isNoCalendarDate(text.trim(), sqlType)) {
                // The server knows whether it takes it. Where it would store another date, MySQLWriteCheck refuses the row
                statement.setString(index, text.trim());
                return;
            }
            switch (sqlType) {
                case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> {
                    BigDecimal decimal = new BigDecimal(text.trim());
                    checkRange(decimal, type);
                    if (sqlType == Types.BIGINT && decimal.scale() == 0 && decimal.toBigInteger().bitLength() == Long.SIZE &&
                        type.sqliteType() == null) {
                        // BIGINT UNSIGNED holds it, another column refuses it. SQLite would round it
                        statement.setBigDecimal(index, decimal);
                    } else {
                        statement.setLong(index, decimal.longValueExact());
                    }
                }
                case Types.DECIMAL, Types.NUMERIC -> {
                    if (isNoNumber(text.trim()) && type.postgresql()) {
                        statement.setObject(index, text.trim(), Types.OTHER);
                    } else if (isNoNumber(text.trim()) && AgentJson.isH2(statement.getConnection())) {
                        statement.setString(index, text.trim());
                    } else {
                        statement.setBigDecimal(index, new BigDecimal(text.trim()));
                    }
                }
                case Types.REAL, Types.FLOAT, Types.DOUBLE -> statement.setDouble(index, Double.parseDouble(text.trim()));
                case Types.BIT, Types.BOOLEAN -> {
                    if (number) {
                        BigDecimal decimal = new BigDecimal(text);
                        checkRange(decimal, type);
                        statement.setBoolean(index, decimal.signum() != 0);
                    } else {
                        Boolean bool = DBValueFormatting.parseBoolean(text);
                        if (bool == null) {
                            throw new NumberFormatException("Neither true nor false");
                        }
                        statement.setBoolean(index, bool);
                    }
                }
                case Types.DATE -> {
                    LocalDateTime time = parseTime(text, type).local();
                    if (!time.toLocalTime().equals(LocalTime.MIDNIGHT)) {
                        throw new DateTimeException("The column holds a date without a time");
                    }
                    if (type.sqlServer()) {
                        SQLServerDateTimeValueHandler.bindWallTime(statement, index, time.toLocalDate());
                    } else {
                        statement.setObject(index, time.toLocalDate());
                    }
                }
                case Types.TIME -> {
                    String time = text.trim();
                    if (type.postgresql() && time.equals(POSTGRESQL_DAY_END)) {
                        statement.setObject(index, time, Types.OTHER);
                    } else if (type.mysqlType() != null && MYSQL_LONG_TIME.matcher(time).matches()) {
                        statement.setString(index, time);
                    } else {
                        LocalTime parsed = LocalTime.parse(time);
                        if (type.sqlServer()) {
                            // The driver sends a time as a datetime, in steps of 1/300 second
                            statement.setString(index, parsed.toString());
                        } else {
                            statement.setObject(index, parsed);
                        }
                    }
                }
                case Types.TIMESTAMP -> {
                    ZonedTime time = parseTime(text, type);
                    boolean instant = time.zone() != null && MYSQL_TIMESTAMP.equalsIgnoreCase(type.mysqlType());
                    bindTimestamp(statement, index, instant ? toSessionTime(statement.getConnection(), toOffsetDateTime(time)) : time.local(), type);
                }
                case Types.TIMESTAMP_WITH_TIMEZONE -> statement.setObject(index, toOffsetDateTime(parseTime(text, type)));
                case AgentJson.SQL_SERVER_DATETIMEOFFSET -> {
                    LocalDateTime time = InstantReader.readWallTime(text);
                    statement.setString(index,
                        time == null ? text : SQLServerDateTimeOffsetHandler.toServerText(toOffsetDateTime(new ZonedTime(time, null))));
                }
                case AgentJson.ORACLE_TIMESTAMPTZ, AgentJson.ORACLE_TIMESTAMPLTZ -> bindOracleInstant(statement, index, parseTime(text, type), sqlType);
                case Types.OTHER -> statement.setObject(index, text, Types.OTHER);
                default -> statement.setString(index, text);
            }
        } catch (NumberFormatException | ArithmeticException | DateTimeException e) {
            throw new SQLException(getMisfit(text, sqlType, e.getMessage()), e);
        }
    }

    /**
     * Refuses a new value with a fraction that the server would round without an error, as {@link #bind} refuses it for INT. That
     * one sends keys too, and there a fraction only finds no row.
     */
    static void checkWholeNumber(@Nullable Object value, @NotNull ColumnType type) throws AIToolArgumentException {
        if (value == null || value instanceof byte[]) {
            return;
        }
        if (type.array() != null && type.array().wholeNumbers()) {
            checkWholeNumbers(value, type);
        } else if (type.wholeNumber()) {
            checkWholeNumber(value instanceof JsonElement json ? getText(json) : value.toString(), type);
        }
    }

    /**
     * @param value an array in one of the forms that the column takes, or one that its handler binds
     */
    private static void checkWholeNumbers(@NotNull Object value, @NotNull ColumnType type) throws AIToolArgumentException {
        if (value instanceof CopiedObjects.TargetValue target) {
            if (target.value() instanceof DBDCollection collection) {
                checkWholeNumbers(collection, type);
            }
            return;
        }
        if (value instanceof DBDCollection collection) {
            for (int i = 0; i < collection.getItemCount(); i++) {
                Object item = collection.getItem(i);
                if (item instanceof DBDCollection inner) {
                    checkWholeNumbers(inner, type);
                } else if (item != null) {
                    checkWholeNumber(item.toString(), type);
                }
            }
            return;
        }
        JsonArray array = getArray(value);
        if (array != null) {
            for (JsonElement item : array) {
                if (item instanceof JsonArray inner) {
                    checkWholeNumbers(inner, type);
                } else if (!item.isJsonNull()) {
                    checkWholeNumber(getText(item), type);
                }
            }
            return;
        }
        // {1,NULL,3} or [0:1]={1,2}
        String text = value instanceof JsonElement json ? getText(json) : value.toString();
        for (String item : POSTGRESQL_ARRAY_PUNCTUATION.split(text.substring(text.indexOf('=') + 1))) {
            checkWholeNumber(item, type);
        }
    }

    private static void checkWholeNumber(@NotNull String text, @NotNull ColumnType type) throws AIToolArgumentException {
        try {
            if (new BigDecimal(text.trim()).stripTrailingZeros().scale() > 0) {
                throw new AIToolArgumentException(getMisfit(text, type.jdbcType(),
                    type.array() == null ? "Rounding necessary" : "Rounding necessary, the elements of this array are whole numbers"));
            }
        } catch (NumberFormatException e) {
            // Not a number: bind and the server tell what it is
        }
    }

    @NotNull
    private static String getMisfit(@NotNull String text, int sqlType, @Nullable String reason) {
        return "Value '" + shorten(text) + "' does not fit column type " + sqlType + (reason == null ? "" : ": " + reason);
    }

    /**
     * Refuses a new number that SQLite would store as another one without an error: a NUMERIC column and one without a type have
     * integers of 64 bits and doubles. Digits that a double doesn't keep of a fraction are left out, as a data transfer does.
     */
    static void checkSQLiteNumber(
        @NotNull DBPDataSource dataSource,
        @Nullable Object value,
        @NotNull String column,
        @NotNull ColumnType type,
        int row
    ) throws AIToolArgumentException {
        if (type.sqliteType() == null || type.jdbcType() != Types.NUMERIC && type.jdbcType() != Types.DECIMAL) {
            return;
        }
        String text = value instanceof Number ? value.toString()
            : value instanceof JsonPrimitive json && (json.isNumber() || json.isString() && !keepsAnyValue(type)) ? json.getAsString()
            : value instanceof String string && !keepsAnyValue(type) ? string.trim() : null;
        if (text == null) {
            return;
        }
        BigDecimal number;
        try {
            number = new BigDecimal(text);
        } catch (NumberFormatException e) {
            // Not a number: bind tells what it is
            return;
        }
        if (!CopyTypes.isHeldBySQLite(dataSource, number)) {
            throw new AIToolArgumentException("Row " + row + ", column " + column + ": SQLite has no exact number for " + shorten(text) +
                " and would store another one. A text column holds it. No row was written.");
        }
    }

    /**
     * Whether the column has dates or times without a zone. A TIMESTAMP of MySQL is an instant, and SQLite keeps the offset.
     */
    static boolean isWallTime(@NotNull ColumnType type) {
        return type.sqliteType() == null && (type.jdbcType() == Types.DATE ||
            type.jdbcType() == Types.TIMESTAMP && !MYSQL_TIMESTAMP.equalsIgnoreCase(type.mysqlType()));
    }

    /**
     * Whether the column holds instants, so a time without an offset would be taken for one in some zone.
     */
    static boolean holdsInstants(@NotNull ColumnType type) {
        return switch (type.jdbcType()) {
            case Types.TIMESTAMP_WITH_TIMEZONE, AgentJson.SQL_SERVER_DATETIMEOFFSET, AgentJson.ORACLE_TIMESTAMPTZ,
                AgentJson.ORACLE_TIMESTAMPLTZ -> true;
            default -> MYSQL_TIMESTAMP.equalsIgnoreCase(type.mysqlType());
        };
    }

    /**
     * The text of a time with a zone as a time in the zone of the app. All rows of a copy are then in one zone, the one in which the
     * read tools show a PostgreSQL timestamptz and a data transfer writes every instant.
     */
    @NotNull
    static String toAppTime(@NotNull String text) {
        ZonedTime time = parseTime(text);
        ZoneId appZone = ZoneId.systemDefault();
        return DateTimeDataFormatter.toText(time.zone() == null || time.zone().equals(appZone)
            ? time.local() : toOffsetDateTime(time).atZoneSameInstant(appZone).toLocalDateTime());
    }

    /**
     * The copied text of a date or time as one of java.time, for a column that stores the type with the value.
     *
     * @param sourceType the type of the column that it was read from
     * @return the value itself if it is no such text
     */
    @Nullable
    static Object getTypedTime(@Nullable Object value, int sourceType) {
        if (!(value instanceof String text)) {
            return value;
        }
        try {
            return switch (sourceType) {
                case Types.DATE -> parseTime(text).local().toLocalDate();
                case Types.TIME -> LocalTime.parse(text);
                case Types.TIMESTAMP -> parseTime(text).local();
                case Types.TIMESTAMP_WITH_TIMEZONE, AgentJson.SQL_SERVER_DATETIMEOFFSET, AgentJson.ORACLE_TIMESTAMPTZ,
                    AgentJson.ORACLE_TIMESTAMPLTZ -> toOffsetDateTime(parseTime(text));
                default -> value;
            };
        } catch (DateTimeException e) {
            // Such as infinity or 0000-00-00
            return value;
        }
    }

    /**
     * The array that the model gives as the read tools show it, {@code [1, null, "a"]}, also as a text: a CSV file and the copy of a
     * table have no other form.
     *
     * @return null if the value is no JSON array
     */
    @Nullable
    private static JsonArray getArray(@NotNull Object value) {
        if (value instanceof JsonArray array) {
            return array;
        }
        String text = value instanceof JsonElement json ? getText(json) : value.toString();
        if (!text.trim().startsWith("[")) {
            return null;
        }
        // Not JsonParser: it takes [a, b] too
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            JsonElement json = AgentJson.GSON.getAdapter(JsonElement.class).read(reader);
            return reader.peek() == JsonToken.END_DOCUMENT && json instanceof JsonArray array ? array : null;
        } catch (IOException | JsonParseException | IllegalStateException e) {
            return null;
        }
    }

    /**
     * The elements as texts, which the server reads for the type of the column: it refuses 2.7 for an integer, but H2 rounds it
     * when it is a number.
     *
     * @return texts, bytes, nulls and arrays of these
     */
    @NotNull
    private static Object[] getArrayElements(@NotNull JsonArray array, @NotNull ArrayForm form) throws SQLException {
        Object[] elements = new Object[array.size()];
        for (int i = 0; i < elements.length; i++) {
            JsonElement item = array.get(i);
            if (item instanceof JsonArray inner) {
                elements[i] = getArrayElements(inner, form);
            } else if (!item.isJsonNull()) {
                elements[i] = form.bytes() ? getHexBytes(getText(item)) : getText(item);
            }
        }
        return elements;
    }

    /**
     * The text that PostgreSQL reads for an array. Texts are always quoted: one can be NULL or empty, or have commas and braces.
     */
    @NotNull
    private static String getArrayLiteral(@NotNull Object[] elements) {
        StringJoiner text = new StringJoiner(",", "{", "}");
        for (Object element : elements) {
            text.add(switch (element) {
                case null -> "NULL";
                case Object[] inner -> getArrayLiteral(inner);
                case byte[] bytes -> "\"\\\\x" + HexFormat.of().formatHex(bytes) + '"';
                default -> '"' + element.toString().replace("\\", "\\\\").replace("\"", "\\\"") + '"';
            });
        }
        return text.toString();
    }

    /**
     * What a text means for a geometry column of SQLite: bytes as the read tools show them, or WKT, which a column of a GeoPackage
     * holds in the GeoPackage form. SQLite would store any text.
     *
     * @return bytes or the text
     */
    @NotNull
    private static Object getGeometry(@NotNull String text, @NotNull GeometryForm form) throws SQLException {
        if (text.trim().regionMatches(true, 0, HEX_PREFIX, 0, HEX_PREFIX.length())) {
            return getHexBytes(text);
        }
        if (form.geoPackageSRID() == null) {
            return text;
        }
        try {
            return SQLiteGeometryValueHandler.toGeoPackage(text.trim(), form.geoPackageSRID());
        } catch (DBCException e) {
            throw new SQLException("Value '" + shorten(text) + "' does not fit a geometry column of a GeoPackage: Give WKT such as " +
                "POINT (1 2), or bytes as 0x and two hexadecimal digits for each", e);
        }
    }

    @NotNull
    private static byte[] getHexBytes(@NotNull String text) throws SQLException {
        String hex = text.trim();
        if (hex.endsWith(AgentJson.CUT)) {
            throw notBytes(text, "This is only the start of the value, as a read tool showed it. Give all bytes");
        }
        try {
            if (hex.regionMatches(true, 0, HEX_PREFIX, 0, HEX_PREFIX.length())) {
                return HexFormat.of().parseHex(hex, HEX_PREFIX.length(), hex.length());
            }
        } catch (IllegalArgumentException e) {
            // Not bytes either
        }
        throw notBytes(text, "Give bytes");
    }

    // SQLite: by the name, as its driver tells no type for LONGBLOB. A column without a type keeps any text
    static boolean holdsBytes(@NotNull ColumnType type) {
        if (type.sqliteType() != null) {
            return SQLITE_BINARY.matcher(type.sqliteType()).find();
        }
        return isBinary(type.jdbcType());
    }

    static boolean isBinary(int sqlType) {
        return switch (sqlType) {
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> true;
            default -> false;
        };
    }

    /**
     * What a text of the model or of a CSV file means for the column. For a binary one it is the bytes as the read tools show
     * them (0x00FF): MySQL, MariaDB and SQLite would store the characters of any text.
     *
     * @return the bytes, or the text for a column that is not binary, for a type that has texts of its own and for a key of
     *     SQLite, whose binary columns can hold texts
     */
    @NotNull
    static Object parseBytes(@NotNull String text, @NotNull ColumnType type) throws SQLException {
        if (!holdsBytes(type)) {
            return text;
        }
        String hex = text.trim();
        if (hex.regionMatches(true, 0, HEX_PREFIX, 0, HEX_PREFIX.length())) {
            if (hex.endsWith(AgentJson.CUT)) {
                throw notBytes(text, "This is only the start of the value, as a read tool showed it. Give all bytes");
            }
            try {
                return HexFormat.of().parseHex(hex, HEX_PREFIX.length(), hex.length());
            } catch (IllegalArgumentException e) {
                throw notBytes(text, "Give bytes");
            }
        }
        if (type.oracle() && hex.chars().allMatch(HexFormat::isHexDigit)) {
            // Oracle reads any text for a RAW or BLOB as these digits, but compares a key as text
            return HexFormat.of().parseHex(hex.length() % 2 == 0 ? hex : "0" + hex);
        }
        if (type.shown() || type.ownText()) {
            return text;
        }
        throw notBytes(text, "Give bytes");
    }

    /**
     * What a text or a number of another table means for the column. For a binary one it is the bytes of the text or of the
     * number's digits: Oracle would read hexadecimal digits, PostgreSQL and SQL Server would refuse it.
     *
     * @return the bytes, or the value for a column that is not binary, for a type that has texts of its own, between SQLite
     *     databases, whose binary columns can hold texts, and a number for any SQLite column, which can hold it as such
     */
    @Nullable
    static Object getTextBytes(@Nullable Object value, @NotNull ColumnType type) {
        if (!holdsBytes(type) || type.shown() || type.ownText()) {
            return value;
        }
        if (value instanceof String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
        if (value instanceof Number number && type.sqliteType() == null) {
            String digits = number instanceof BigDecimal decimal ? decimal.toPlainString() : number.toString();
            return digits.getBytes(StandardCharsets.UTF_8);
        }
        return value;
    }

    /**
     * Changes a key that matched no row as a result shows it. It may be written as the model gave it to insertRows, which
     * stores a date in its own form.
     */
    static void toGivenKey(@NotNull List<Object> values, @NotNull List<ColumnType> types) {
        for (int i = 0; i < types.size(); i++) {
            // Bytes and their text (getShownBytes) have no other form
            if (!holdsBytes(types.get(i)) && types.get(i).geometry() == null && values.get(i) instanceof JsonElement) {
                types.set(i, types.get(i).withShown(false));
            }
        }
    }

    /**
     * The bytes that a text of a key may stand for besides the text itself: any column of SQLite can hold both, and a result
     * shows both as 0x00FF.
     *
     * @return null if the key's value is no such text
     */
    @Nullable
    static byte[] getShownBytes(@Nullable Object value, @NotNull ColumnType type) {
        if (type.sqliteType() == null || !(value instanceof JsonPrimitive primitive) || !primitive.isString()) {
            return null;
        }
        String hex = primitive.getAsString();
        if (!hex.regionMatches(true, 0, HEX_PREFIX, 0, HEX_PREFIX.length())) {
            return null;
        }
        try {
            return HexFormat.of().parseHex(hex, HEX_PREFIX.length(), hex.length());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @NotNull
    private static String getText(@NotNull JsonElement json) {
        return json.isJsonPrimitive() ? json.getAsString() : json.toString();
    }

    @NotNull
    private static SQLException notBytes(@NotNull String text, @NotNull String advice) {
        return new SQLException("Value '" + shorten(text) + "' does not fit a binary column: " + advice +
            " as 0x and two hexadecimal digits for each, such as 0x00FF");
    }

    @NotNull
    private static String shorten(@NotNull String text) {
        return text.length() > 100 ? text.substring(0, AITextUtils.characterEnd(text, 100)) : text;
    }

    /**
     * Whether the column holds bytes as such. A column of texts gets them as the read tools show them (0x00FF).
     */
    static boolean takesBytes(@NotNull ColumnType type) {
        return switch (type.jdbcType()) {
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB, SQLSERVER_SQL_VARIANT -> true;
            default -> keepsAnyValue(type) || type.geometry() != null;
        };
    }

    static boolean isNumber(int sqlType) {
        return switch (sqlType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL, Types.NUMERIC, Types.REAL, Types.FLOAT,
                Types.DOUBLE, AgentJson.ORACLE_BINARY_FLOAT, AgentJson.ORACLE_BINARY_DOUBLE -> true;
            default -> false;
        };
    }

    /**
     * Whether a column of a result holds several bits, or one of PostgreSQL. The server names a domain by its base type here.
     */
    static boolean isBitString(@NotNull ResultSetMetaData meta, int column, @NotNull DbFamily family) throws SQLException {
        return family == DbFamily.POSTGRESQL
            ? getPostgreType(meta, column) == Types.BIT
            : meta.getColumnType(column) == Types.BIT && meta.getPrecision(column) > 1;
    }

    /**
     * The unsigned number that the bits of a column are, for a column of numbers. As a text, 1010 would be a decimal number.
     *
     * @param bits as {@link AgentJson#readObject} gives them: a text of 0 and 1, or bytes
     */
    @Nullable
    static Object getNumberOfBits(@Nullable Object bits) {
        if (bits instanceof byte[] bytes) {
            return new BigDecimal(new BigInteger(1, bytes));
        }
        return bits instanceof String text && !text.isEmpty() ? new BigDecimal(new BigInteger(text, 2)) : bits;
    }

    /**
     * Whether an empty text is a value of the column. In a binary one it is no bytes ({@link #bind}).
     */
    static boolean takesEmptyText(@NotNull ColumnType type) {
        return keepsAnyValue(type) || !isNumber(type.jdbcType()) && switch (type.jdbcType()) {
            // A bit varying of PostgreSQL can have no bits
            case Types.BIT -> type.postgresql();
            // No bytes are no value of a type such as geometry, and another one for a hierarchyid (/)
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> !type.ownText();
            case Types.BOOLEAN, Types.DATE, Types.TIME, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE,
                AgentJson.ORACLE_TIMESTAMPTZ, AgentJson.ORACLE_TIMESTAMPLTZ -> false;
            default -> true;
        };
    }

    // Any column of SQLite for a value read from SQLite, else one whose type its driver does not know (none, LONGBLOB, JSON)
    private static boolean keepsAnyValue(@NotNull ColumnType type) {
        return type.sqliteType() != null && (type.shown() || type.jdbcType() == Types.NUMERIC &&
            !isSQLiteDate(type.jdbcType(), type.sqliteType()) && !SQLITE_NUMERIC.matcher(type.sqliteType()).find());
    }

    /**
     * SQLite keeps what it is given and compares dates as texts. So a new date or time gets the form the app and SQLite itself
     * write, and a value that a result showed is taken as it is, whatever its form. The value of a column whose type SQLite
     * does not know is left to its rules too.
     *
     * @return false for a type whose values are bound as in every database
     */
    private static boolean bindSQLite(
        @NotNull PreparedStatement statement,
        int index,
        @NotNull String text,
        boolean number,
        @NotNull ColumnType type
    ) throws SQLException {
        boolean date = isSQLiteDate(type.jdbcType(), type.sqliteType());
        // A column of milliseconds also takes the number that a result shows
        if (!type.shown() && !(date && number && type.driverDate())) {
            if (date) {
                statement.setObject(index, SQLiteUtils.getStoredDate(toSQLiteDate(text, type), type.driverDate()));
                return true;
            }
            if (!keepsAnyValue(type)) {
                return false;
            }
        }
        if (!number) {
            statement.setString(index, text);
            return true;
        }
        BigDecimal decimal = new BigDecimal(text);
        if (decimal.scale() == 0 && decimal.toBigInteger().bitLength() < Long.SIZE) {
            statement.setLong(index, decimal.longValue());
        } else {
            statement.setDouble(index, decimal.doubleValue());
        }
        return true;
    }

    private static boolean isSQLiteDate(int jdbcType, @NotNull String typeName) {
        return jdbcType == Types.DATE || jdbcType == Types.TIMESTAMP || SQLITE_TIME.equalsIgnoreCase(typeName);
    }

    /**
     * The offset of the text is kept: SQLite's date functions know it, but no region.
     */
    @NotNull
    private static TemporalAccessor toSQLiteDate(@NotNull String text, @NotNull ColumnType type) {
        if (SQLITE_TIME.equalsIgnoreCase(type.sqliteType())) {
            return LocalTime.parse(text.trim());
        }
        ZonedTime time = parseTime(text, type);
        if (time.zone() != null) {
            return time.zone() instanceof ZoneOffset offset ? time.local().atOffset(offset) : toRegionOffset(time);
        }
        boolean dateOnly = type.jdbcType() == Types.DATE && time.local().toLocalTime().equals(LocalTime.MIDNIGHT);
        return dateOnly ? time.local().toLocalDate() : time.local();
    }

    /**
     * A number is the value of the bits, a text the bits themselves (also hexadecimal, as the read tools show them).
     */
    private static void bindBits(
        @NotNull PreparedStatement statement,
        int index,
        @NotNull String text,
        boolean number,
        @NotNull ColumnType type
    ) throws SQLException {
        BigInteger bits;
        if (number) {
            bits = new BigDecimal(text).toBigIntegerExact();
        } else if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            bits = text.equalsIgnoreCase("true") ? BigInteger.ONE : BigInteger.ZERO;
        } else if (text.regionMatches(true, 0, "0x", 0, 2)) {
            bits = new BigInteger(text.substring(2), 16);
        } else {
            try {
                bits = new BigInteger(Long.toUnsignedString(DBValueFormatting.parseBitString(text, type.precision())));
            } catch (DBException e) {
                throw new SQLException(e.getMessage(), e);
            }
        }
        BigDecimal value = new BigDecimal(bits);
        checkRange(value, type);
        statement.setBigDecimal(index, value);
    }

    /**
     * Without the strict sql_mode the server stores the nearest number of the column and only warns.
     */
    private static void checkRange(@NotNull BigDecimal number, @NotNull ColumnType type) {
        if (type.mysqlType() != null && MySQLUtils.isOutOfRange(
            number,
            type.mysqlType().split(" ")[0],
            type.mysqlType().toLowerCase(Locale.ROOT).contains("unsigned"),
            type.precision())
        ) {
            throw new ArithmeticException("Out of range of " + type.mysqlType());
        }
    }

    /**
     * The Oracle driver sends a LocalDateTime with a fraction of zero, which the server keeps apart from the same time without
     * one: a key found no row. The calendar in UTC keeps the times that the summer time of the JVM's zone skips.
     */
    private static void bindTimestamp(
        @NotNull PreparedStatement statement,
        int index,
        @NotNull LocalDateTime time,
        @NotNull ColumnType type
    ) throws SQLException {
        if (type.oracle()) {
            bindOracleTime(statement, index, time);
        } else if (type.sqlServer()) {
            SQLServerDateTimeValueHandler.bindWallTime(statement, index, time);
        } else {
            statement.setObject(index, time);
        }
    }

    /**
     * Binds a date of a statement that names no column for it. A date BC is refused where it is not known to stay one: many
     * drivers drop the era. So is one after the year 9999, the last one of most servers: MySQL makes NULL of it.
     *
     * @param value a LocalDate or a LocalDateTime
     */
    static void bindDate(
        @NotNull PreparedStatement statement,
        int index,
        @NotNull Temporal value,
        @NotNull DBPDataSourceContainer container
    ) throws SQLException {
        DbFamily family = DbFamily.of(container);
        if (container.getDataSource() instanceof SQLiteDataSource sqlite) {
            statement.setObject(index, SQLiteUtils.getParameterValue(sqlite, value));
        } else if (family == DbFamily.ORACLE) {
            if (value instanceof LocalDate date) {
                // The driver sends a LocalDate as noon of its day
                checkOracleDate(date.atStartOfDay());
                statement.setDate(index, java.sql.Date.valueOf(date));
            } else {
                bindOracleTime(statement, index, (LocalDateTime) value);
            }
        } else if (DateTimeDataFormatter.isBC(value) && family != DbFamily.POSTGRESQL) {
            throw new DateTimeException("Dates BC can't be used on this database");
        } else if (DateTimeDataFormatter.isAfterYear9999(value) && family != DbFamily.POSTGRESQL) {
            throw new DateTimeException("Years after 9999 can't be used on this database");
        } else if (family == DbFamily.SQLSERVER) {
            SQLServerDateTimeValueHandler.bindWallTime(statement, index, value);
        } else {
            statement.setObject(index, value);
        }
    }

    private static void bindOracleTime(@NotNull PreparedStatement statement, int index, @NotNull LocalDateTime time) throws SQLException {
        checkOracleDate(time);
        statement.setTimestamp(
            index,
            DateTimeDataFormatter.toTimestamp(time.atOffset(ZoneOffset.UTC)),
            Calendar.getInstance(TimeZone.getTimeZone(ZoneOffset.UTC)));
    }

    /**
     * The driver makes the UTC time in the calendar of java.time, which has no February 29 between the two days: it would send
     * the time of another row.
     */
    private static void checkOracleLeapDay(@NotNull LocalDate day, @NotNull LocalDate utcDay) {
        LocalDate first = day.isBefore(utcDay) ? day : utcDay;
        if (!day.equals(utcDay) && first.getMonth() == Month.FEBRUARY && first.getDayOfMonth() == 28 && !first.isLeapYear()
            && first.getYear() < 1582 && first.get(ChronoField.YEAR_OF_ERA) % 4 == 0
        ) {
            throw new DateTimeException("Oracle has a February 29 in the year " + first.getYear() + ", and its driver would send " +
                "this time as another day; write it in SQL and use runSql");
        }
    }

    // Oracle counts other years BC as leap years (4 BC, not 5 BC), and its driver would store a day that is no date
    private static void checkOracleDate(@NotNull LocalDateTime time) {
        if (DateTimeDataFormatter.isBC(time) && time.getMonth() == Month.FEBRUARY && time.getDayOfMonth() == 29) {
            throw new DateTimeException("Oracle has no February 29 in the year " + (1 - time.getYear()) + " BC");
        }
        if (DateTimeDataFormatter.isAfterYear9999(time)) {
            throw new DateTimeException("Oracle has no years after 9999");
        }
        if (time.getYear() == 1582 && !DateTimeDataFormatter.isInJavaCalendar(time.toLocalDate())) {
            throw new DateTimeException("Oracle has no October 5 to 14 in the year 1582");
        }
    }

    /**
     * TIMESTAMP WITH TIME ZONE keeps the region of the text, WITH LOCAL TIME ZONE only the instant. The driver takes the types
     * of java.time only without their JDBC type: with it, it drops the zone for the second one.
     */
    private static void bindOracleInstant(
        @NotNull PreparedStatement statement,
        int index,
        @NotNull ZonedTime time,
        int sqlType
    ) throws SQLException {
        checkOracleDate(time.local());
        OffsetDateTime dateTime = toOffsetDateTime(time);
        // The driver sends the UTC time too, and the server makes the wall time of it
        LocalDateTime utcTime = dateTime.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        checkOracleDate(utcTime);
        checkOracleLeapDay(dateTime.toLocalDate(), utcTime.toLocalDate());
        if (sqlType == AgentJson.ORACLE_TIMESTAMPTZ && time.zone() != null && !(time.zone() instanceof ZoneOffset)) {
            statement.setObject(index, ZonedDateTime.ofInstant(toRegionOffset(time).toInstant(), time.zone()));
        } else {
            statement.setObject(index, DateTimeDataFormatter.toWholeMinuteOffset(dateTime));
        }
    }

    /**
     * The wall time of an instant in the session's time zone, in which MySQL reads the values of a TIMESTAMP. Only the server
     * knows that zone: it can be SYSTEM, and the driver can have set it.
     */
    @NotNull
    private static LocalDateTime toSessionTime(@NotNull Connection connection, @NotNull OffsetDateTime time) throws SQLException {
        BigDecimal seconds = BigDecimal.valueOf(time.toEpochSecond())
            .add(BigDecimal.valueOf(time.getNano(), 9))
            .setScale(MYSQL_FRACTION_DIGITS, RoundingMode.HALF_UP);
        String local = "FROM_UNIXTIME(" + seconds.toPlainString() + ")";
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT CAST(" + local + " AS CHAR), UNIX_TIMESTAMP(CAST(" + local + " AS CHAR))")) {
            String text = rs.next() ? rs.getString(1) : null;
            if (text == null) {
                throw new DateTimeException("Out of the range of " + MYSQL_TIMESTAMP);
            }
            // The text, as it is sent: MariaDB keeps the instant of FROM_UNIXTIME and would give it back
            if (rs.getBigDecimal(2).compareTo(seconds) != 0) {
                throw new DateTimeException("The session's time zone has the local time " + text + " twice, and the server takes the other one");
            }
            return parseTime(text).local();
        }
    }

    /**
     * Whether a key has a time that a driver may also give for one that the JVM's zone skips. So the model may have read it from
     * the row of the other time.
     */
    static boolean mayBeMoved(@Nullable Object value, @NotNull ColumnType type) {
        boolean offset = type.jdbcType() == AgentJson.SQL_SERVER_DATETIMEOFFSET;
        if (type.sqliteType() != null || type.jdbcType() != Types.DATE && type.jdbcType() != Types.TIMESTAMP && !offset
            || !(value instanceof JsonElement json) || json.isJsonNull()
        ) {
            return false;
        }
        try {
            ZonedTime zoned = parseTime(getText(json));
            LocalDateTime time = zoned.local();
            if (offset) {
                return DBDUncertainTime.isUncertain(
                    DBDUncertainTime.DATETIMEOFFSET, time.atZone(zoned.zone() == null ? ZoneId.systemDefault() : zoned.zone()).toOffsetDateTime());
            }
            return DateTimeDataFormatter.isInJavaCalendar(time) && DateTimeDataFormatter.isMovedTime(Timestamp.valueOf(time));
        } catch (DateTimeException e) {
            // Such as infinity
            return false;
        }
    }

    private static boolean isNoCalendarDate(@NotNull String text, int sqlType) {
        return switch (sqlType) {
            case Types.DATE -> MYSQL_DATE.matcher(text).matches();
            case Types.TIMESTAMP -> MYSQL_DATETIME.matcher(text).matches();
            default -> false;
        } && MySQLUtils.isNoCalendarDate(text);
    }

    /**
     * Whether the text is NaN or an infinity, as the read tools show them. The server knows which of them the digits of a column take.
     */
    private static boolean isNoNumber(@NotNull String text) {
        return text.equals("NaN") || text.equals("Infinity") || text.equals("-Infinity"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private static boolean isInfinity(@NotNull String text) {
        return text.equalsIgnoreCase(INFINITY) || text.equalsIgnoreCase(NEGATIVE_INFINITY);
    }

    @NotNull
    private static ZonedTime parseTime(@NotNull String value, @NotNull ColumnType type) {
        ZonedTime time = parseTime(value);
        if (type.commonYears() && DateTimeDataFormatter.isBC(time.local())) {
            throw new DateTimeException("This database has no years BC");
        }
        if (type.commonYears() && DateTimeDataFormatter.isAfterYear9999(time.local())) {
            throw new DateTimeException("This database has no years after 9999");
        }
        return time;
    }

    /**
     * Reads a date, or a date and time with or without a zone, in ISO 8601 or as the read tools show it: 2026-12-28 10:20:30.0,
     * 2026-12-28 10:20:30.0 +9:00, 2026-12-28 10:20:30.0 Asia/Seoul, 0044-03-15 BC.
     */
    @NotNull
    private static ZonedTime parseTime(@NotNull String value) {
        String text = DateTimeDataFormatter.toIsoText(value.trim());
        int dateEnd = 0;
        while (dateEnd < text.length() && text.charAt(dateEnd) != ' ' && text.charAt(dateEnd) != 'T') {
            dateEnd++;
        }
        LocalDate date = LocalDate.parse(text.substring(0, dateEnd));
        if (dateEnd == text.length()) {
            return new ZonedTime(date.atStartOfDay(), null);
        }
        int timeEnd = dateEnd + 1;
        while (timeEnd < text.length() && (Character.isDigit(text.charAt(timeEnd)) || text.charAt(timeEnd) == ':' || text.charAt(timeEnd) == '.')) {
            timeEnd++;
        }
        LocalDateTime local = date.atTime(LocalTime.parse(text.substring(dateEnd + 1, timeEnd)));
        String zone = text.substring(timeEnd).strip();
        if (zone.isEmpty()) {
            return new ZonedTime(local, null);
        }
        // Oracle's driver writes +9:00
        boolean shortHour = zone.length() > 2 && zone.charAt(2) == ':';
        return new ZonedTime(local, ZoneId.of(shortHour ? zone.charAt(0) + "0" + zone.substring(1) : zone));
    }

    /**
     * A time without a zone is one of the JVM's zone, in which the read tools show the values of columns with a time zone. One
     * that this zone skips is refused: the model would not see that another time was stored. One that it has twice is the earlier
     * instant, as in the grid.
     */
    @NotNull
    private static OffsetDateTime toOffsetDateTime(@NotNull ZonedTime time) {
        if (time.zone() instanceof ZoneOffset offset) {
            return time.local().atOffset(offset);
        }
        if (time.zone() != null) {
            OffsetDateTime dateTime = toRegionOffset(time);
            if (!time.zone().equals(ZoneId.systemDefault()) || !DateTimeDataFormatter.isInJavaCalendar(time.local())) {
                return dateTime;
            }
        }
        OffsetDateTime instant = InstantReader.toInstant(time.local(), ZoneId.systemDefault());
        if (instant == null) {
            throw new DateTimeException(ZoneId.systemDefault() + ", the time zone of the app, has no such local time; " +
                "give it with an offset, as in 2026-03-08 02:30:00+00:00");
        }
        return instant;
    }

    /**
     * Oracle's offsets have no seconds: the local mean time of Seoul is +08:27 there, not +08:27:52.
     */
    @NotNull
    private static OffsetDateTime toRegionOffset(@NotNull ZonedTime time) {
        List<ZoneOffset> offsets = time.zone().getRules().getValidOffsets(time.local());
        if (offsets.size() != 1) {
            throw new DateTimeException(time.zone() + " has this local time " + (offsets.isEmpty() ? "not at all" : "twice") + "; give an offset instead");
        }
        return time.local().atOffset(ZoneOffset.ofTotalSeconds(offsets.getFirst().getTotalSeconds() / 60 * 60));
    }

    /**
     * The text of an instant of Oracle with the offset in place of the region when the region has the local time twice.
     */
    @NotNull
    static String withOffsetIfTwice(@NotNull String text, @NotNull Timestamp instant) {
        int zoneStart = text.lastIndexOf(' ');
        try {
            ZonedTime time = parseTime(text);
            if (time.zone() != null && time.zone().getRules().getValidOffsets(time.local()).size() > 1) {
                return text.substring(0, zoneStart + 1) + time.zone().getRules().getOffset(instant.toInstant());
            }
        } catch (DateTimeException e) {
            log.debug("Time zone of '" + text + "' is unknown", e);
        }
        return text;
    }

    /**
     * Column sets of the primary key and the unique indexes of a table.
     */
    @NotNull
    static List<Set<String>> uniqueKeys(
        @NotNull Connection connection,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table
    ) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        List<Set<String>> keys = new ArrayList<>();
        // The primary key also comes back as a unique index: keep each column set once
        Set<String> pk = primaryKey(connection, dataSource, table);
        if (!pk.isEmpty()) {
            keys.add(pk);
        }
        Map<String, Set<String>> unique = new LinkedHashMap<>();
        try (ResultSet rs = meta.getIndexInfo(table.catalog(), table.schema(), table.name(), true, true)) {
            while (rs.next()) {
                String index = rs.getString("INDEX_NAME");
                String column = rs.getString("COLUMN_NAME");
                if (index != null && column != null && !rs.getBoolean("NON_UNIQUE")) {
                    unique.computeIfAbsent(index, k -> new HashSet<>()).add(column.toLowerCase(Locale.ROOT));
                }
            }
        }
        for (Set<String> index : unique.values()) {
            if (!keys.contains(index)) {
                keys.add(index);
            }
        }
        return keys;
    }

    /**
     * The primary key's columns in lower case, empty when the driver tells none.
     */
    @NotNull
    static Set<String> primaryKey(
        @NotNull Connection connection,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table
    ) throws SQLException {
        Set<String> columns = new HashSet<>();
        if (dataSource instanceof SQLiteDataSource) {
            for (String column : readSQLiteKey(connection, table)) {
                columns.add(column.toLowerCase(Locale.ROOT));
            }
            return columns;
        }
        try (ResultSet rs = connection.getMetaData().getPrimaryKeys(table.catalog(), table.schema(), table.name())) {
            while (rs.next()) {
                columns.add(rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
            }
        }
        return columns;
    }

    /**
     * The key object as an ordered map of database column names.
     */
    @NotNull
    static Map<String, JsonElement> keyColumns(@NotNull JsonObject key, @NotNull TableColumns columns) throws AIToolArgumentException {
        columns.columns(key.keySet());
        Map<String, JsonElement> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : key.entrySet()) {
            result.put(columns.column(e.getKey()), e.getValue());
        }
        if (result.isEmpty()) {
            throw new AIToolArgumentException("The key must name at least one column");
        }
        return result;
    }
}
