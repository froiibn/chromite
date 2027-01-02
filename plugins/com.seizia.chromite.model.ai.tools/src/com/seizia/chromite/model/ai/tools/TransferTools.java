/*
 * Chromite - Database Workbench
 * Copyright (C) 2026-2027 Chromite contributors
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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonWriter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.ext.mysql.MySQLConstants;
import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.ext.oracle.model.OracleTableColumn;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AITextUtils;
import com.seizia.chromite.model.ai.agent.AIPendingTransaction;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.ai.agent.AIToolAccessClassifier;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolConfirmationAnswer;
import com.seizia.chromite.model.ai.agent.AIToolConnections;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.ai.agent.AIToolOtherConnections;
import com.seizia.chromite.model.ai.agent.AIToolPreviewProvider;
import com.seizia.chromite.model.ai.agent.AIToolTransactionGuard;
import com.seizia.chromite.model.ai.agent.AIToolWrites;
import com.seizia.chromite.model.ai.agent.AIToolWritesClassifier;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.SimpleTypedObject;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.sql.SQLDataTypeConverter;
import com.seizia.chromite.model.sql.exec.SQLRowSecurity;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.tools.transfer.stream.ExportFile;
import org.jkiss.utils.CommonUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Transfer tools: export a query or table to CSV/JSON/XLSX, import a CSV into a table, copy a table between connections.
 *
 * 설계(docs/chromite/ai-agent.md "설계 결정과 이유" — 데이터 전송은 간단한 자체 구현):
 * <ul>
 *     <li>Swing 마법사의 데이터 전송 모델은 화면 설정이 많아 도구 인수로 옮기기 어렵다. 도구는 JDBC로 읽어 스트림으로 쓴다(XLSX는 Apache POI의
 *     스트리밍 통합 문서). 기본 최대 100,000행이고, 그보다 크면 마법사를 쓰라고 안내한다.</li>
 *     <li>{@code importCsv}·{@code copyTable}의 {@code connection} 인수는 쓰는 쪽(대상) 연결이다. 정책·읽기 전용 검사가 실제로 바뀌는 연결에 걸리게
 *     하기 위해서다. 읽는 쪽은 {@code sourceConnection}.</li>
 *     <li>파일은 절대 경로만 받고, 있는 파일은 {@code overwrite=true}일 때만 덮어쓴다. 마법사와 같은 {@link ExportFile}로 다 쓴 뒤에 바꿔치기한다:
 *     실패하거나 취소된 내보내기가 있던 파일을 없애거나 다 된 파일처럼 보이지 않게 한다. 결과가 파일이 없다고 말한다
 *     ({@link #describeUnwrittenFile}).</li>
 *     <li>대상에 넣기는 {@link AgentSql.Mode#ATOMIC}: 자동 커밋 연결이면 한 호출이 한 트랜잭션이라 중간 실패 시 반만 들어가지 않는다.</li>
 *     <li>읽는 쪽은 읽기 전용 보호 안에서 읽는다({@link AgentSql.Mode#READ_ONLY}). "단일 연결" 연결에는 그 보호가 없어 {@code exportData}와 그
 *     연결에서 읽는 {@code copyTable}을 거절한다({@link AgentSql#sharedSessionReadRefusal}). 두 도구는 늘 확인을 받으므로, 사용자가 허용한 뒤
 *     거절되지 않게 호출별 분류({@link #classify})에서 묻기 전에 거절한다. 분류는 도구의 분류를 바꾸지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-15 도구 정리(docs/chromite/ai-agent.md "별칭"): exportData의 format → fileFormat, 행 수 인수 maxRows → limit
 * - 2026-12-21 XLSX 칸 한도(32,767자)에서 두 반쪽 문자를 가르지 않음({@link AITextUtils#characterEnd}). 전에는 남은 반쪽이 파일에 {@code ?}로
 *   쓰였다 (결함 654, docs/chromite/ai-agent.md "두 반쪽 문자를 가르지 않는 자르기")
 * - 2026-12-21 결과에 자른 XLSX 칸 수({@code cutCells})를 늘 쓰고, 자른 칸이 있으면 첫 칸({@code firstCutRow}, {@code firstCutColumn})과
 *   모델이 사용자에게 전할 {@code note}를 더함. 전에는 잘린 것을 결과가 말하지 않았다 (결함 659, docs/chromite/ai-agent.md
 *   "모델에 가지 않는 글의 자르기")
 * - 2026-12-21 XLSX 머리글 칸(열 이름)도 같은 한도로 자르고, 자른 머리글 칸 수({@code cutHeaderCells})를 결과와 {@code note}에 더함. 전에는 긴 열
 *   이름이 내보내기를 실패시켰다. {@code firstCutColumn}의 열 이름은 100자로 줄여 긴 이름이 결과를 키우지 않게 함 (결함 663, docs/chromite/ai-agent.md
 *   "모델에 가지 않는 글의 자르기")
 * - 2026-12-22 "단일 연결" 연결에서 읽는 {@code exportData}·{@code copyTable}을 확인 요청 전에 거절함({@link #classify}, 작업 692, 사용자 결정).
 *   내보내는 쿼리의 쓰는 함수가 사용자 세션에서 썼다 (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-26 copyTable의 원본 연결에도 회사 정책의 상한을 적용 (작업 739, docs/chromite/company-policy.md "도구 권한의 상한")
 * - 2026-12-26 PostgreSQL {@code refcursor}를 커서의 이름으로 씀({@link AgentJson#readObject}). 전에는 드라이버가 커서를 읽고 닫았다
 *   (작업 763, docs/chromite/swing-value-editors.md "PostgreSQL 커서")
 * - 2026-12-27 글이 없는 오류를 결과에 말로 적음({@link AIToolExecutor#getMessage}): "null"이라고 적었다 (작업 777)
 * - 2026-12-27 {@code copyTable}의 {@code createTarget}이 MySQL/MariaDB·Oracle에서 열린 에이전트 트랜잭션을 커밋하기 전에 물음
 *   ({@link #findPendingTransactions}) (작업 817, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-27 만든 대상 테이블이 실패한 {@code copyTable} 뒤에 남으면 결과가 말함({@link #describeCreatedTable}): DDL을 바로 커밋하는 DB에서는
 *   롤백이 {@code CREATE TABLE}을 되돌리지 않는데, 자동 커밋에서는 오류만 답했고 수동 커밋에서는 커밋되지 않았다고 했다 (작업 829,
 *   docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-12-27 서버가 멈춘 CREATE TABLE(시간 한도, KILL QUERY)은 만들어졌을 수 있다고 하지 않음 (작업 879,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 {@code exportData}가 실패하거나 취소되면 있던 파일을 그대로 두고, 파일을 쓰지 않았다고 결과가 말함. 전에는 쓰다 만 파일이
 *   남았고, 행을 읽다가 취소되면 성공이라고 답했다 (작업 905, docs/chromite/ai-agent.md "전송 (`agent.transfer`)")
 * - 2026-12-27 {@code copyTable}이 여러 비트의 열을 같은 길이로(다른 DB에서는 글자 열로) 만들고 수를 수로 넘김: MySQL {@code BIT(8)}이
 *   한 비트의 열이 되고 값이 0이 되었다 (작업 932, docs/chromite/ai-agent.md "비트 열의 값")
 * - 2026-12-28 기원전 날짜를 {@code BC}와 함께 내보내고 복사함({@link AgentJson#dateText}): 서기 날짜가 되었다 (작업 936,
 *   docs/chromite/bc-dates.md "Agent 도구")
 * - 2026-12-28 SQL Server에서 트리거가 결과를 내는 테이블에는 행을 하나씩 넣음({@link #insertBatch}). 배치는 그런 트리거에서 실패하거나 행 수를
 *   트리거의 것으로 답했다 (작업 942, docs/chromite/ai-agent.md "트리거가 있는 테이블의 행 도구")
 * - 2026-12-28 {@code copyTable}이 SQLite 사이에서 값을 읽은 그대로 넣음 (작업 969, docs/chromite/sqlite-date-text.md)
 * - 2026-12-28 {@code copyTable}이 SQLite 사이에서 선언된 형식을 씀: 형식 없는 열이 첫 행의 값의 형식이 되었다. Oracle의 BINARY_FLOAT과
 *   BINARY_DOUBLE이 글 열이 되지 않게 함 (작업 971, docs/chromite/sqlite-type-mapping.md)
 * - 2026-12-28 {@code importCsv}가 이진 열의 {@code 0x00ff}를 바이트로 읽음: 글자로 저장되었다 (작업 989, docs/chromite/ai-agent.md
 *   "이진 열에 주는 글")
 * - 2026-12-28 {@code copyTable}이 이진 값과 참거짓을 그 형식으로, 빈 글을 빈 글로 넘기고, 만드는 열이 소수 초와 길이를 지킴({@link #targetType}).
 *   이진 값은 글 {@code 0x00ff}가 되고 빈 글은 NULL이 되었다 (작업 972, docs/chromite/ai-agent.md "복사하고 내보내는 값")
 * - 2026-12-28 {@code copyTable}이 앱의 시간대에 없는 시각을 옮기지 않음({@link AgentJson#readObject})
 *   (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 "단일 연결" 연결에서 {@code copyTable}의 {@code createTarget}이 사용자의 열린 트랜잭션을 끝낼 호출을 묻기 전에 거절함({@link SharedSessionRules}) (작업 1010,
 *   docs/chromite/ai-agent.md "공유 세션의 트랜잭션을 끝내는 글")
 * - 2026-12-28 {@code copyTable}이 다른 테이블의 글을 이진 열에 그 글의 바이트로 넣음 (작업 1012, docs/chromite/ai-agent.md
 *   "복사하고 내보내는 값")
 * - 2026-12-28 {@code importCsv}와 {@code copyTable}이 서버가 말없이 바꿔 저장한 값을 거절함({@link #insertChecked},
 *   {@link AgentValues#checkText}): strict가 아닌 MySQL·MariaDB에서 잘린 글과 999.99가 된 수를 성공이라고 답했다 (작업 1067,
 *   docs/chromite/ai-agent.md "서버가 바꿔 저장한 값")
 * - 2026-12-28 {@code copyTable}이 MySQL과 MariaDB의 기하를 SQL Server의 {@code geometry}·{@code geography} 열로 옮김 (작업 1108, docs/chromite/ai-agent.md
 *   "SQL Server의 기하 열")
 * - 2026-12-28 {@code exportData}와 {@code importCsv}가 틀린 인자를 묻기 전에 거절함({@link #checkExport}) (작업 1110, docs/chromite/ai-agent.md
 *   "묻기 전에 거절하는 인자")
 * - 2026-12-28 {@code exportData}가 다섯 서버의 조회가 부르는 함수도 봄. 목록에 없는 함수를 부르면 규칙이 있어도 까닭을 말하고 물음
 *   ({@link #checkExport}) (작업 1121, docs/chromite/ai-agent.md "다섯 서버의 함수")
 * - 2026-12-29 확인 요청의 이름과 경로에 줄 바꿈이 있으면 거절하고, {@code exportData}의 파일을 SQL 위에 적음 (작업 1124, docs/chromite/ai-agent.md
 *   "확인 요청의 줄")
 * - 2026-12-28 {@code copyTable}이 여러 비트의 열을 숫자 열에 그 비트의 수로 넣음: 1010이 십진수 1010이 되었다 (작업 1115,
 *   docs/chromite/ai-agent.md "복사하고 내보내는 값")
 * - 2026-12-29 {@code exportData}, {@code importCsv}, {@code copyTable}의 확인 요청이 테이블을 문장이 쓸 이름으로, DB와 함께 보임({@link AgentNames#describeTable})
 *   (작업 1216, docs/chromite/ai-agent.md "호출의 DB와 드라이버")
 * - 2026-12-29 암묵적 커밋 앞의 질문이 호출이 쓰는 세션의 트랜잭션만 끝냄 (작업 1175, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-29 {@code copyTable}의 원본 연결에도 그 연결의 규칙을 적용 (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 * - 2026-12-29 열 이름을 서버의 이름으로 씀. 이름이 따옴표째 {@code "v"}인 열의 값이 열 {@code v}로 갔다 (작업 979, docs/chromite/ai-agent.md
 *   "이름이 따옴표째인 열")
 * - 2026-12-29 {@code copyTable}이 만드는 수의 열을 데이터 전송의 대응으로 고르고({@link CopyTypes}), 담지 못하는 수를 테이블을 만들기 전에 거절함. 1234.56이
 *   MySQL, MariaDB, SQL Server에서 1235가 되었다. 잘리는 시각은 결과가 말한다 (작업 904, docs/chromite/ai-agent.md "copyTable이 만드는 수와 시각의 열")
 * - 2026-12-29 {@code exportData}가 파일의 확장자로 형식을 고르고, 준 형식과 다르면 거절함({@link #exportFormat}) (작업 1060, docs/chromite/ai-agent.md
 *   "내보내는 파일의 형식")
 * - 2026-12-29 copyTable·importCsv가 DECIMAL(10,0) 열에 넣는 소수를 거절함({@link AgentValues#checkWholeNumber}) (작업 1299)
 * - 2026-12-29 H2의 배열을 드라이버 객체의 글({@code ar3: ARRAY [1, 2]}) 대신 JSON 배열로 옮기고 내보냄 (작업 1306)
 * - 2026-12-29 importCsv와 copyTable의 답이 넣은 번호보다 뒤처진 카운터를 알림({@link WrittenNumbers}) (작업 1298)
 * - 2026-12-29 importCsv와 copyTable이 한 열로 가는 두 열을 거절함: SQLite는 값 하나를 말없이 버렸다 (작업 1282)
 * - 2026-12-30 copyTable이 기하와 드라이버의 객체를 원본 열과 대상 열의 값 처리기로 옮김({@link CopiedObjects}). Oracle의 기하가 글자 열에
 *   {@code oracle.sql.STRUCT@…}로 저장되고 SDO_GEOMETRY 열에는 들어가지 않았다 (작업 1329, docs/chromite/ai-agent.md "copyTable의 기하와 객체")
 * - 2026-12-30 copyTable이 {@code sql_variant} 열에 넣는 값의 형식을 지키고, 시간대가 있는 시각을 시간대 없는 열에 앱의 시간대로 넣음. SQLite가 다른 수로 저장할
 *   수는 importCsv도 거절함 (작업 1353, docs/chromite/ai-agent.md "copyTable이 말없이 바꾸던 값")
 * - 2026-12-30 copyTable이 PostgreSQL {@code timestamptz}와 Oracle {@code TIMESTAMP WITH LOCAL TIME ZONE}을 글자 열에 오프셋과 함께 씀 (작업 1327,
 *   docs/chromite/exact-times.md "글자 열로 복사하는 순간")
 * - 2027-01-02 copyTable이 SQL Server {@code rowversion}의 값을 {@code binary(8)} 열에 옮김: 서버가 같은 형식의 열에는 받지 않는다 (작업 1355,
 *   docs/chromite/swing-data-transfer.md "rowversion의 복사")
 * - 2027-01-02 copyTable의 답이 원본의 행 보안을 말함({@link #describeRowSecurity}) (작업 1399, docs/chromite/ai-agent.md "copyTable과 행 보안")
 * - 2027-01-02 copyTable이 다른 DB의 기하를 옮길 새 열을 데이터 전송과 같은 형식으로 만들고 답에 적음({@link CopyTypes#getGeometryType}) (작업 1355,
 *   docs/chromite/ai-agent.md "copyTable이 만드는 기하 열")
 * - 2027-01-02 {@code copyTable}이 대상을 {@link CopiedObjects}에 알림: 배열을 읽는 방법이 대상에 따라 다름 (작업 1410)
 * - 2027-01-02 {@code copyTable}이 새 열의 형식을 행을 읽은 뒤에 정함({@link SourceColumn}): SQLite는 행마다 값의 형식이 다르다 (작업 1406)
 * - 2027-01-02 {@code exportData}가 H2의 {@code JSON}과 {@code ROW}를 글로 씀({@link AgentJson#readShownObject}) (작업 1414, docs/chromite/ai-agent.md
 *   "H2의 JSON과 ROW")
 * - 2027-01-02 {@code copyTable}이 PostgreSQL의 음수인 소수 자리를 바로 읽음({@link AgentValues#getScale}) (작업 1422, docs/chromite/postgresql-negative-scale.md)
 * - 2027-01-02 {@code copyTable}이 만든 PostgreSQL 테이블의 serial 열이 1부터 센다는 것을 알림 (작업 1434, docs/chromite/ai-agent.md "넣은 번호와 카운터")
 */
public class TransferTools extends AgentTool
    implements AIToolAccessClassifier, AIToolOtherConnections, AIToolPreviewProvider, AIToolTransactionGuard,
    AIToolWritesClassifier {

    private static final int DEFAULT_MAX_ROWS = 100_000;
    private static final int MAX_ROWS = 1_000_000;
    // A number of 65 digits, a date or the quotes of a text, with the parameter's place in the statement
    private static final int VALUE_SIZE = 80;
    // Excel cells hold at most 32767 characters (UTF-16 units: POI refuses a longer text)
    private static final int XLSX_MAX_CELL_CHARACTERS = 32767;
    // firstCutColumn and the note: a label can be as long as a cell text (a SQLite expression column is named by its text)
    private static final int RESULT_MAX_COLUMN_NAME = 100;
    private static final String ZERO_FRACTION = ".0";
    private static final List<String> EXPORT_FORMATS = List.of("csv", "json", "xlsx");
    private static final String MYSQL_BIGINT_UNSIGNED = "BIGINT UNSIGNED";
    // The driver's names in the metadata of a query
    private static final String ORACLE_INTERVAL_DAY_SECOND = "INTERVALDS";
    private static final String ORACLE_INTERVAL_YEAR_MONTH = "INTERVALYM";

    @NotNull
    @Override
    protected JsonElement call(
        @NotNull AIToolCallContext context,
        @NotNull String toolId,
        @NotNull Map<String, Object> args
    ) throws DBException {
        return switch (toolId) {
            case "exportData" -> export(context, args);
            case "importCsv" -> importCsv(context, args);
            case "copyTable" -> copyTable(context, args);
            default -> throw unknownTool(toolId);
        };
    }

    // ------------------------------------------------------------------ export

    @NotNull
    private static JsonElement export(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        DbFamily family = DbFamily.of(container);
        AgentSqlClassifier.Verdict verdict = checkExport(dataSource, args, getCatalog(context, container, args));
        if (verdict != null && !verdict.equals(context.getJudgedSource())) {
            // Not what the user was asked about: a function was created since
            QueryTools.requireReadOnly(verdict, "exportData");
        }
        String format = exportFormat(args);
        Path file = outputFile(args);
        int maxRows = maxRows(args);
        String delimiter = AgentArgs.getString(args, "delimiter") == null ? "," : AgentArgs.getString(args, "delimiter");
        String sqlArg = AgentArgs.getString(args, "sql");
        String table = AgentArgs.getString(args, "table");
        long[] written = new long[1];
        CellCuts cuts = new CellCuts();
        FileTime oldTime = lastModified(file);
        try (ExportFile export = ExportFile.open(file, false)) {
            AgentSql.run(context.getMonitor(), container, AgentArgs.getString(args, "database"), AgentSql.Mode.READ_ONLY, (connection, runner) -> {
                String sql = sqlArg != null ? AgentSqlClassifier.stripTrailingDelimiter(dataSource, sqlArg)
                    : "SELECT * FROM " + AgentNames.resolve(connection, family, table).quoted(dataSource);
                try (Statement statement = connection.createStatement()) {
                    statement.setMaxRows(maxRows + 1);
                    statement.setFetchSize(1000);
                    runner.track(statement, true);
                    try (ResultSet rs = statement.executeQuery(sql)) {
                        written[0] = switch (format) {
                            case "json" -> writeJson(rs, export, maxRows, runner);
                            case "xlsx" -> writeXlsx(rs, export, maxRows, runner, cuts);
                            default -> writeCsv(rs, export, maxRows, delimiter, runner);
                        };
                    } finally {
                        runner.track(statement, false);
                    }
                } catch (IOException e) {
                    throw ExportFile.createError(file, e);
                }
                return null;
            });
            if (context.getMonitor().isCanceled()) {
                throw new DBException("Canceled");
            }
            export.commit();
        } catch (AIToolArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw describeUnwrittenFile(ExportFile.createError(file, e), file, oldTime);
        } catch (DBException e) {
            throw describeUnwrittenFile(e, file, oldTime);
        }
        JsonObject json = new JsonObject();
        json.addProperty("file", file.toString());
        json.addProperty("format", format);
        json.addProperty("rows", Math.min(written[0], maxRows));
        json.addProperty("truncated", written[0] > maxRows);
        json.addProperty("cutCells", cuts.count);
        if (cuts.count > 0) {
            json.addProperty("firstCutRow", cuts.firstRow);
            json.addProperty("firstCutColumn", cuts.firstColumn);
        }
        if (cuts.headerCount > 0) {
            json.addProperty("cutHeaderCells", cuts.headerCount);
        }
        if (cuts.count > 0 || cuts.headerCount > 0) {
            List<String> kinds = new ArrayList<>(2);
            if (cuts.count > 0) {
                kinds.add(cuts.count + " data cell(s) (first: row " + cuts.firstRow + ", column " + cuts.firstColumn + ")");
            }
            if (cuts.headerCount > 0) {
                kinds.add(cuts.headerCount + " header cell(s)");
            }
            json.addProperty("note", "An Excel cell holds at most 32,767 characters, so cells with longer texts were cut to that length: " +
                String.join(", ", kinds) + ". Tell the user; CSV or JSON keeps the whole text.");
        }
        try {
            json.addProperty("bytes", Files.size(file));
        } catch (IOException e) {
            // size is informational
        }
        return json;
    }

    /**
     * The format of the argument, without one that of the file's extension.
     */
    @NotNull
    private static String exportFormat(@NotNull Map<String, Object> args) {
        String format = AgentArgs.getString(args, "fileFormat");
        return format == null ? CommonUtils.notNull(fileNameFormat(args), "csv") : format.toLowerCase(Locale.ROOT);
    }

    @Nullable
    private static String fileNameFormat(@NotNull Map<String, Object> args) {
        String file = CommonUtils.notEmpty(AgentArgs.getString(args, "file")).toLowerCase(Locale.ROOT);
        return EXPORT_FORMATS.stream().filter(format -> file.endsWith("." + format)).findFirst().orElse(null);
    }

    @NotNull
    private static BareCalls.Catalog getCatalog(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @NotNull Map<String, Object> args
    ) {
        return AgentSql.catalog(context.getMonitor(), container, AgentArgs.getString(args, "database"));
    }

    /**
     * What an export refuses for the text of its arguments alone, before the user is asked and again when it runs. Not
     * whether the file or its folder exists ({@link #outputFile}): the model wrote the path, and Windows signs in to the
     * host of a network path to look, which must not happen before the user agreed. The refusal would also tell the model
     * which files exist.
     *
     * @param dataSource null while the connection is not connected: the dialect is needed to read the statement
     * @return the verdict about the statement, null for a table and without a data source. When it is no read, that is for a
     * function the statement calls: the user is asked for it, whatever a rule allows ({@link #classify})
     */
    @Nullable
    private static AgentSqlClassifier.Verdict checkExport(
        @Nullable DBPDataSource dataSource,
        @NotNull Map<String, Object> args,
        @Nullable BareCalls.Catalog catalog
    ) throws DBException {
        String format = exportFormat(args);
        if (!EXPORT_FORMATS.contains(format)) {
            throw new AIToolArgumentException("Argument 'fileFormat' must be csv, json or xlsx");
        }
        String nameFormat = fileNameFormat(args);
        if (nameFormat != null && !nameFormat.equals(format)) {
            throw new AIToolArgumentException("The file name ends in ." + nameFormat + " but fileFormat is " + format +
                ". No file was written. Change one of them");
        }
        absoluteFile(args);
        String sql = AgentArgs.getString(args, "sql");
        if ((sql == null) == (AgentArgs.getString(args, "table") == null)) {
            throw new AIToolArgumentException("Pass either 'sql' or 'table'");
        }
        if (sql == null || dataSource == null) {
            return null;
        }
        AgentSqlClassifier.Verdict verdict = AgentSqlClassifier.classify(dataSource,
            AgentSqlClassifier.stripTrailingDelimiter(dataSource, sql), catalog);
        // A hidden statement may end the read-only transaction that the query runs in
        if (!verdict.unlisted() || verdict.hidden()) {
            QueryTools.requireReadOnly(verdict, "exportData");
        }
        return verdict;
    }

    @Nullable
    private static FileTime lastModified(@NotNull Path file) {
        try {
            return Files.getLastModifiedTime(file);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Says in the result of a failed or canceled export that there is no new file, and what became of the old one.
     *
     * @param oldTime when the old file was changed before the export, null when there was none
     */
    @NotNull
    private static DBException describeUnwrittenFile(@NotNull DBException error, @NotNull Path file, @Nullable FileTime oldTime) {
        String note = "No file was written.";
        if (oldTime != null) {
            FileTime time = lastModified(file);
            // A file that can't be renamed over is overwritten in place, which can fail halfway (ExportFile)
            note = oldTime.equals(time) ? "No file was written. The old file is unchanged."
                : time == null ? "No file was written, and the old file is gone: replacing it failed halfway."
                : "No whole file was written, and the old file changed during the export: it may be incomplete.";
        }
        JsonObject result = new JsonObject();
        result.addProperty("fileWritten", false);
        result.addProperty("note", note);
        return withResult(error, result);
    }

    /**
     * A canceled export fails: what was read so far must not look like the whole result.
     */
    private static boolean nextRow(@NotNull ResultSet rs, @NotNull AgentSql.Runner runner) throws SQLException {
        if (runner.getMonitor().isCanceled()) {
            throw new SQLException("Canceled");
        }
        return rs.next();
    }

    private static long writeCsv(
        @NotNull ResultSet rs,
        @NotNull ExportFile file,
        int maxRows,
        @NotNull String delimiter,
        @NotNull AgentSql.Runner runner
    ) throws SQLException, IOException {
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        long rows = 0;
        try (Writer out = openWriter(file)) {
            for (int i = 1; i <= count; i++) {
                out.write((i > 1 ? delimiter : "") + csv(meta.getColumnLabel(i), delimiter));
            }
            out.write("\r\n");
            while (nextRow(rs, runner)) {
                if (++rows > maxRows) {
                    break;
                }
                for (int i = 1; i <= count; i++) {
                    Object value = AgentJson.readShownObject(rs, i, meta.getColumnType(i));
                    out.write((i > 1 ? delimiter : "") + (value == null ? "" : csv(text(value), delimiter)));
                }
                out.write("\r\n");
            }
        }
        return rows;
    }

    // As Files.newBufferedWriter: a text that UTF-8 can't hold is an error, not a '?'
    @NotNull
    private static Writer openWriter(@NotNull ExportFile file) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(file.openStream(false), StandardCharsets.UTF_8.newEncoder()));
    }

    @NotNull
    private static String csv(@NotNull String value, @NotNull String delimiter) {
        if (value.contains(delimiter) || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static long writeJson(@NotNull ResultSet rs, @NotNull ExportFile file, int maxRows, @NotNull AgentSql.Runner runner)
        throws SQLException, IOException {
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        long rows = 0;
        try (JsonWriter writer = new JsonWriter(openWriter(file))) {
            writer.setIndent("  ");
            writer.beginArray();
            while (nextRow(rs, runner)) {
                if (++rows > maxRows) {
                    break;
                }
                writer.beginObject();
                for (int i = 1; i <= count; i++) {
                    writer.name(meta.getColumnLabel(i));
                    AgentJson.GSON.toJson(AgentJson.readValue(rs, i, meta.getColumnType(i), AgentJson.WHOLE_VALUE).json(), writer);
                }
                writer.endObject();
            }
            writer.endArray();
        }
        return rows;
    }

    private static long writeXlsx(
        @NotNull ResultSet rs,
        @NotNull ExportFile file,
        int maxRows,
        @NotNull AgentSql.Runner runner,
        @NotNull CellCuts cuts
    ) throws SQLException, IOException {
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        long rows = 0;
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(500)) {
            Sheet sheet = workbook.createSheet("Data");
            Row header = sheet.createRow(0);
            for (int i = 1; i <= count; i++) {
                String label = meta.getColumnLabel(i);
                if (label != null && label.length() > XLSX_MAX_CELL_CHARACTERS) {
                    label = cutCellText(label);
                    cuts.headerCount++;
                }
                header.createCell(i - 1).setCellValue(label);
            }
            while (nextRow(rs, runner)) {
                if (++rows > maxRows) {
                    break;
                }
                Row row = sheet.createRow((int) rows);
                for (int i = 1; i <= count; i++) {
                    Object value = AgentJson.readShownObject(rs, i, meta.getColumnType(i));
                    if (value == null) {
                        continue;
                    }
                    Cell cell = row.createCell(i - 1);
                    if (value instanceof Number number) {
                        cell.setCellValue(number.doubleValue());
                    } else if (value instanceof Boolean b) {
                        cell.setCellValue(b);
                    } else {
                        String text = text(value);
                        if (text.length() > XLSX_MAX_CELL_CHARACTERS) {
                            text = cutCellText(text);
                            if (cuts.count++ == 0) {
                                cuts.firstRow = rows;
                                String label = meta.getColumnLabel(i);
                                cuts.firstColumn = label != null && label.length() > RESULT_MAX_COLUMN_NAME ?
                                    label.substring(0, AITextUtils.characterEnd(label, RESULT_MAX_COLUMN_NAME)) + "…" : label;
                            }
                        }
                        cell.setCellValue(text);
                    }
                }
            }
            try (OutputStream out = file.openStream(false)) {
                workbook.write(out);
            }
            workbook.dispose();
        }
        return rows;
    }

    /**
     * The text cut to {@link #XLSX_MAX_CELL_CHARACTERS}. A cut between the two halves of a character would leave a lone half,
     * which the file's UTF-8 writes as '?'.
     */
    @NotNull
    private static String cutCellText(@NotNull String text) {
        return text.substring(0, AITextUtils.characterEnd(text, XLSX_MAX_CELL_CHARACTERS));
    }

    /**
     * The XLSX cells cut to {@link #XLSX_MAX_CELL_CHARACTERS}: how many data cells, and the first one (data row number, column
     * label); how many header cells.
     */
    private static final class CellCuts {
        private int count;
        private long firstRow;
        private String firstColumn;
        private int headerCount;
    }

    @NotNull
    private static String text(@NotNull Object value) throws SQLException {
        if (value instanceof java.sql.Clob clob) {
            return clob.getSubString(1, (int) Math.min(clob.length(), Integer.MAX_VALUE / 4));
        }
        if (value instanceof byte[] bytes) {
            return AgentJson.hexText(bytes);
        }
        if (value instanceof Date || value instanceof TemporalAccessor) {
            return AgentJson.dateText(value);
        }
        if (AgentJson.isH2Array(value)) {
            // The driver's text begins with the name of the object: ar3: ARRAY [1, 2]
            return AgentJson.toJson(value, AgentJson.WHOLE_VALUE).json().toString();
        }
        return value.toString();
    }

    // ------------------------------------------------------------------ import

    @NotNull
    private static Path importFile(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        Path file = absoluteFile(args);
        if (!Files.isRegularFile(file)) {
            throw new AIToolArgumentException("Argument 'file' must be the absolute path of an existing CSV file");
        }
        return file;
    }

    @NotNull
    private static Charset importEncoding(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        String encoding = AgentArgs.getString(args, "encoding");
        try {
            return encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
        } catch (IllegalArgumentException e) {
            throw new AIToolArgumentException("Argument 'encoding' names no character set known here: " + encoding +
                " (known are UTF-8, UTF-16LE, windows-1252, EUC-KR and others)");
        }
    }

    @NotNull
    private static String importDelimiter(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        String delimiter = AgentArgs.getString(args, "delimiter") == null ? "," : AgentArgs.getString(args, "delimiter");
        if (delimiter.length() != 1) {
            throw new AIToolArgumentException("Argument 'delimiter' must be one character");
        }
        return delimiter;
    }

    @NotNull
    private static JsonElement importCsv(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer container = requireConnection(context);
        DBPDataSource dataSource = AgentSql.connect(context.getMonitor(), container);
        DbFamily family = DbFamily.of(container);
        Path file = importFile(args);
        String delimiter = importDelimiter(args);
        Charset charset = importEncoding(args);
        int maxRows = maxRows(args);
        List<List<String>> records;
        try (BufferedReader reader = Files.newBufferedReader(file, charset)) {
            records = CsvReader.read(reader, delimiter.charAt(0), maxRows + 1);
        } catch (IOException e) {
            throw new DBException("Can't read " + file + ": " + AIToolExecutor.getMessage(e), e);
        }
        if (records.isEmpty()) {
            throw new AIToolArgumentException("The CSV file is empty");
        }
        List<String> header = records.getFirst();
        if (!header.isEmpty() && header.getFirst().startsWith("﻿")) {
            header.set(0, header.getFirst().substring(1));
        }
        List<List<String>> data = records.subList(1, Math.min(records.size(), maxRows + 1));
        String table = AgentArgs.require(args, "table");
        WrittenNumbers numbers = new WrittenNumbers(family);
        AgentNames.QName[] target = new AgentNames.QName[1];
        int inserted = AgentSql.run(context.getMonitor(), container, AgentArgs.getString(args, "database"), AgentSql.Mode.ATOMIC,
            (connection, runner) -> {
                AgentNames.QName name = AgentNames.resolve(connection, family, table);
                target[0] = name;
                AgentValues.TableColumns columns = AgentValues.columns(connection, dataSource, name);
                List<String> targetColumns = columns.columns(header.stream().map(String::trim).toList());
                return insertBatch(connection, runner, dataSource, name, columns, targetColumns, data, Set.of(), true, numbers);
            });
        JsonObject json = new JsonObject();
        json.addProperty("inserted", inserted);
        json.addProperty("truncated", records.size() - 1 > maxRows);
        numbers.addNote(context.getMonitor(), container, AgentArgs.getString(args, "database"), target[0], json);
        QueryTools.addTransactionState(context.getMonitor(), container, AgentArgs.getString(args, "database"), json);
        return json;
    }

    private static int insertBatch(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull AgentNames.QName table,
        @NotNull AgentValues.TableColumns columns,
        @NotNull List<String> targetColumns,
        @NotNull List<? extends List<?>> rows,
        @NotNull Set<Integer> paddedColumns,
        boolean csv,
        @NotNull WrittenNumbers numbers
    ) throws SQLException, DBException {
        for (int r = 0; r < rows.size(); r++) {
            List<?> row = rows.get(r);
            for (int i = 0; i < Math.min(targetColumns.size(), row.size()); i++) {
                String column = targetColumns.get(i);
                AgentValues.checkText(row.get(i), column, columns.type(column), r + 1, paddedColumns.contains(i));
                AgentValues.checkWholeNumber(row.get(i), columns.type(column));
                AgentValues.checkSQLiteNumber(dataSource, row.get(i), column, columns.type(column), r + 1);
                numbers.add(column, columns.type(column), row.get(i));
            }
        }
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(table.quoted(dataSource)).append(" (");
        for (int i = 0; i < targetColumns.size(); i++) {
            sql.append(i > 0 ? ", " : "").append(dataSource.getSQLDialect().getQuotedObjectName(targetColumns.get(i)));
        }
        sql.append(") VALUES ");
        // The server rounds a decimal, and cuts the padding of a source column, with a note
        int noteColumns = paddedColumns.size() + (int) targetColumns.stream()
            .filter(column -> columns.type(column).jdbcType() == Types.DECIMAL).count();
        try (MySQLWriteCheck check = MySQLWriteCheck.begin(connection, runner, dataSource, table, columns, noteColumns)) {
            if (check != null) {
                return insertChecked(connection, runner, check, sql.toString(), columns, targetColumns, rows, csv);
            }
        }
        int inserted = 0;
        int first = 0;
        while (first < rows.size()) {
            // The value handlers of some geometry columns put a value into an expression
            String rowValues = getRowValues(rows.get(first), targetColumns.size());
            int end = first + 1;
            while (end < rows.size() && getRowValues(rows.get(end), targetColumns.size()).equals(rowValues)) {
                end++;
            }
            inserted += insertRows(connection, runner, dataSource, sql + rowValues, columns, targetColumns, rows.subList(first, end), csv);
            first = end;
        }
        return inserted;
    }

    @NotNull
    private static String getRowValues(@NotNull List<?> row, int columnCount) throws DBCException {
        StringJoiner values = new StringJoiner(", ", "(", ")");
        for (int i = 0; i < columnCount; i++) {
            values.add(i < row.size() && row.get(i) instanceof CopiedObjects.TargetValue value ? value.getParameterText() : "?");
        }
        return values.toString();
    }

    private static int insertRows(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull DBPDataSource dataSource,
        @NotNull String sql,
        @NotNull AgentValues.TableColumns columns,
        @NotNull List<String> targetColumns,
        @NotNull List<? extends List<?>> rows,
        boolean csv
    ) throws SQLException, DBException {
        int inserted = 0;
        // The driver can't read a batch whose trigger returns result sets, and one statement for each row takes far longer than a
        // batch. So the first row goes alone and shows whether a trigger returns one
        boolean single = SQLServerUtils.isDriverSqlServer(dataSource.getContainer().getDriver());
        try (PreparedStatement statement = connection.prepareStatement(sql);
             JDBCPreparedStatement handled = getHandledStatement(runner, statement, sql, rows)
        ) {
            runner.track(statement, true);
            try {
                int pending = 0;
                for (List<?> row : rows) {
                    if (runner.getMonitor().isCanceled()) {
                        throw new SQLException("Canceled");
                    }
                    bindRow(runner, statement, handled, 0, row, columns, targetColumns, csv);
                    if (single) {
                        DataTools.RowChange change = DataTools.executeRowChange(dataSource, statement);
                        inserted += change.count();
                        single = change.resultSet();
                        continue;
                    }
                    statement.addBatch();
                    if (++pending == 500) {
                        inserted += sum(statement.executeBatch());
                        pending = 0;
                    }
                }
                if (pending > 0) {
                    inserted += sum(statement.executeBatch());
                }
            } finally {
                runner.track(statement, false);
            }
        }
        return inserted;
    }

    /**
     * The statement as the value handlers know one. They only bind to it.
     *
     * @return null if no value has a handler
     */
    @Nullable
    private static JDBCPreparedStatement getHandledStatement(
        @NotNull AgentSql.Runner runner,
        @NotNull PreparedStatement statement,
        @NotNull String sql,
        @NotNull List<? extends List<?>> rows
    ) throws SQLException {
        if (rows.stream().noneMatch(row -> row.stream().anyMatch(CopiedObjects.TargetValue.class::isInstance))) {
            return null;
        }
        JDBCSession session = runner.getSession();
        return session.getDataSource().getJdbcFactory().createPreparedStatement(session, () -> statement, sql, true);
    }

    /**
     * Several rows in each INSERT, so that all their warnings can be read ({@link MySQLWriteCheck}).
     */
    private static int insertChecked(
        @NotNull Connection connection,
        @NotNull AgentSql.Runner runner,
        @NotNull MySQLWriteCheck check,
        @NotNull String insert,
        @NotNull AgentValues.TableColumns columns,
        @NotNull List<String> targetColumns,
        @NotNull List<? extends List<?>> rows,
        boolean csv
    ) throws SQLException, DBException {
        String rowValues = "(" + "?, ".repeat(targetColumns.size() - 1) + "?)";
        int inserted = 0;
        int rowsPerStatement = check.getRowsPerStatement(targetColumns.size());
        int first = 0;
        while (first < rows.size()) {
            if (runner.getMonitor().isCanceled()) {
                throw new SQLException("Canceled");
            }
            int end = first + 1;
            long size = getSize(rows.get(first));
            while (end < rows.size() && end - first < rowsPerStatement &&
                (size += getSize(rows.get(end))) <= check.getMaxStatementSize()
            ) {
                end++;
            }
            String sql = insert + rowValues + (", " + rowValues).repeat(end - first - 1);
            try (PreparedStatement statement = connection.prepareStatement(sql);
                 JDBCPreparedStatement handled = getHandledStatement(runner, statement, sql, rows.subList(first, end))
            ) {
                for (int r = first; r < end; r++) {
                    bindRow(runner, statement, handled, (r - first) * targetColumns.size(), rows.get(r), columns, targetColumns, csv);
                }
                runner.track(statement, true);
                try {
                    inserted += statement.executeUpdate();
                    check.check(first + 1, end);
                } finally {
                    runner.track(statement, false);
                }
            }
            first = end;
        }
        return inserted;
    }

    /**
     * The most bytes the values can take in a statement: four for each character, two for each byte written as hexadecimal digits.
     */
    private static long getSize(@NotNull List<?> row) {
        long size = 0;
        for (Object value : row) {
            size += VALUE_SIZE + switch (value) {
                case byte[] bytes -> 2L * bytes.length;
                case String text -> 4L * text.length();
                case CopiedObjects.TargetValue object -> object.getSize();
                case null, default -> 0;
            };
        }
        return size;
    }

    private static void bindRow(
        @NotNull AgentSql.Runner runner,
        @NotNull PreparedStatement statement,
        @Nullable JDBCPreparedStatement handled,
        int offset,
        @NotNull List<?> row,
        @NotNull AgentValues.TableColumns columns,
        @NotNull List<String> targetColumns,
        boolean csv
    ) throws SQLException, DBException {
        for (int i = 0; i < targetColumns.size(); i++) {
            Object value = i < row.size() ? row.get(i) : null;
            if (handled != null && value instanceof CopiedObjects.TargetValue object) {
                object.bind(runner.getSession(), handled, offset + i);
                continue;
            }
            AgentValues.ColumnType type = columns.type(targetColumns.get(i));
            if (value instanceof String s && s.isEmpty() && (csv || !AgentValues.takesEmptyText(type))) {
                value = null;
            } else if (csv && value instanceof String s) {
                // Another table gives its bytes as such, a CSV file as text
                value = AgentValues.parseBytes(s, type);
            } else if (!csv) {
                value = AgentValues.getTextBytes(value, type);
            }
            AgentValues.bind(statement, offset + i + 1, value, type);
        }
    }

    private static int sum(@NotNull int[] counts) {
        int total = 0;
        for (int c : counts) {
            // SUCCESS_NO_INFO (-2): the row was inserted but the driver does not count
            total += c == Statement.SUCCESS_NO_INFO ? 1 : Math.max(c, 0);
        }
        return total;
    }

    // ------------------------------------------------------------------ copy

    @NotNull
    private static JsonElement copyTable(@NotNull AIToolCallContext context, @NotNull Map<String, Object> args) throws DBException {
        DBPDataSourceContainer target = requireConnection(context);
        String sourceName = AgentArgs.getString(args, "sourceConnection");
        DBPDataSourceContainer source = sourceName == null ? target : AIToolConnections.find(sourceName);
        DBPDataSource sourceDs = AgentSql.connect(context.getMonitor(), source);
        DBPDataSource targetDs = AgentSql.connect(context.getMonitor(), target);
        DbFamily sourceFamily = DbFamily.of(source);
        DbFamily targetFamily = DbFamily.of(target);
        String sourceTable = AgentArgs.require(args, "table");
        String targetTable = AgentArgs.getString(args, "targetTable") == null ? sourceTable : AgentArgs.getString(args, "targetTable");
        boolean createTarget = AgentArgs.getBoolean(args, "createTarget", false);
        int maxRows = maxRows(args);
        List<String> columnNames = new ArrayList<>();
        List<SourceColumn> sourceColumns = new ArrayList<>();
        List<String> createColumns = new ArrayList<>();
        // The columns of a new table that number its rows from 1
        List<String> countedColumns = new ArrayList<>();
        // The types of the new columns that another product has to hold: of decimals, of times and of geometries
        Map<Integer, String> decimalTypes = new LinkedHashMap<>();
        Map<Integer, String> timeTypes = new LinkedHashMap<>();
        Map<Integer, String> geometryTypes = new LinkedHashMap<>();
        boolean sameProduct = sourceFamily == targetFamily && (sourceFamily != DbFamily.OTHER || sourceDs.getClass() == targetDs.getClass());
        List<List<Object>> rows = new ArrayList<>();
        // The columns whose texts the source fills up with spaces
        Set<Integer> paddedColumns = new HashSet<>();
        CopiedObjects objects = new CopiedObjects(targetDs);
        // The columns whose texts are bits: only the source tells them from digits
        Set<Integer> bitColumns = new HashSet<>();
        boolean[] truncated = new boolean[1];
        SQLRowSecurity[] rowSecurity = new SQLRowSecurity[1];
        Map<String, String> declaredTypes = new HashMap<>();
        AgentSql.run(context.getMonitor(), source, AgentArgs.getString(args, "sourceDatabase"), AgentSql.Mode.READ_ONLY, (connection, runner) -> {
            AgentNames.QName sourceQName = AgentNames.resolve(connection, sourceFamily, sourceTable);
            // Between SQLite databases the declared types: the driver's name of a type depends on the first row
            if (sourceDs instanceof SQLiteDataSource && targetDs instanceof SQLiteDataSource) {
                declaredTypes.putAll(AgentValues.readSQLiteTypes(connection, sourceQName));
            }
            rowSecurity[0] = SQLRowSecurity.read(
                connection, sourceDs.getSQLDialect().getDialectId(), sourceQName.catalog(), sourceQName.schema(), sourceQName.name());
            String sql = "SELECT * FROM " + sourceQName.quoted(sourceDs);
            try (Statement statement = connection.createStatement()) {
                statement.setMaxRows(maxRows + 1);
                statement.setFetchSize(1000);
                runner.track(statement, true);
                try (ResultSet rs = statement.executeQuery(sql)) {
                    ResultSetMetaData meta = rs.getMetaData();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        columnNames.add(meta.getColumnName(i));
                        sourceColumns.add(SourceColumn.of(meta, i));
                        int type = meta.getColumnType(i);
                        if ((type == Types.CHAR || type == Types.NCHAR) && !(sourceDs instanceof SQLiteDataSource)) {
                            paddedColumns.add(i - 1);
                        }
                        objects.addSourceColumn(sourceDs, meta, i - 1);
                        if (AgentValues.isBitString(meta, i, sourceFamily)) {
                            bitColumns.add(i - 1);
                        }
                        String geometryType = sameProduct ? null
                            : CopyTypes.getGeometryType(sourceDs, targetDs, new JDBCColumnMetaData(sourceDs, meta, i - 1));
                        if (geometryType != null) {
                            geometryTypes.put(i - 1, geometryType);
                        }
                    }
                    objects.readSourceZone(runner.getSession());
                    while (rs.next()) {
                        if (rows.size() >= maxRows) {
                            truncated[0] = true;
                            break;
                        }
                        List<Object> row = new ArrayList<>(columnNames.size());
                        for (int i = 1; i <= columnNames.size(); i++) {
                            Object value = AgentJson.readObject(rs, i, meta.getColumnType(i));
                            Object object = objects.getSourceValue(runner.getSession(), rs, i - 1, value);
                            if (object != null) {
                                row.add(object);
                                continue;
                            }
                            objects.addInstant(runner.getSession(), rs, i - 1, rows.size(), value);
                            boolean plain = value == null || value instanceof Number || value instanceof Boolean || value instanceof byte[];
                            // SQLite keeps the text of a time as it was written
                            boolean time = value instanceof Timestamp ||
                                !(sourceDs instanceof SQLiteDataSource) && isTimestamp(meta.getColumnType(i));
                            row.add(plain ? value : time ? trimZeroFraction(text(value)) : text(value));
                        }
                        rows.add(row);
                    }
                } finally {
                    runner.track(statement, false);
                }
            }
            return null;
        });
        List<String> changes = new ArrayList<>();
        if (createTarget) {
            for (int i = 0; i < sourceColumns.size(); i++) {
                SourceColumn column = sourceColumns.get(i);
                if (!sameProduct && sourceDs instanceof SQLiteDataSource sqlite) {
                    column = column.withType(CopyTypes.getSQLiteNumberType(sqlite, rows, i, column.name(), column.type(), column.typeName()));
                }
                String geometryType = geometryTypes.get(i);
                String declaredType = declaredTypes.get(column.name());
                String createType = geometryType != null ? geometryType : declaredType != null ? declaredType
                    : targetType(column, sourceDs, sourceFamily, targetDs, targetFamily, sameProduct);
                if (geometryType == null && !sameProduct) {
                    if (column.type() == Types.DECIMAL || column.type() == Types.NUMERIC) {
                        decimalTypes.put(i, createType);
                    } else if (!(targetDs instanceof SQLiteDataSource)) {
                        timeTypes.put(i, createType);
                    }
                }
                if (targetDs instanceof PostgreDataSource postgre && postgre.getServerType().supportsSerialSequenceCatalog()
                    && PostgreConstants.SERIAL_TYPES.containsKey(createType)) {
                    countedColumns.add(column.name());
                }
                createColumns.add(targetDs.getSQLDialect().getQuotedObjectName(column.name()) + " " + createType +
                    (column.required() ? " NOT NULL" : ""));
            }
            for (Map.Entry<Integer, String> e : geometryTypes.entrySet()) {
                objects.checkGeometries(context.getMonitor(), targetDs, e.getKey(), columnNames.get(e.getKey()), e.getValue(), rows);
            }
            for (Map.Entry<Integer, String> e : decimalTypes.entrySet()) {
                String change = CopyTypes.fitNumbers(
                    rows, e.getKey(), columnNames.get(e.getKey()), e.getValue(), targetDs, targetFamily == DbFamily.ORACLE);
                if (change != null) {
                    changes.add(change);
                }
            }
            for (Map.Entry<Integer, String> e : timeTypes.entrySet()) {
                String change = CopyTypes.findCutTimes(
                    rows, e.getKey(), columnNames.get(e.getKey()), e.getValue(), targetFamily == DbFamily.SQLSERVER);
                if (change != null) {
                    changes.add(change);
                }
            }
        }
        // Only where the server commits the CREATE TABLE at once: the table it created, or may have created without answering
        String[] createdTable = new String[1];
        boolean[] createUnanswered = new boolean[1];
        WrittenNumbers numbers = new WrittenNumbers(targetFamily);
        AgentNames.QName[] targetName = new AgentNames.QName[1];
        int inserted;
        try {
            inserted = AgentSql.run(context.getMonitor(), target, AgentArgs.getString(args, "database"), AgentSql.Mode.ATOMIC, (connection, runner) -> {
                AgentNames.QName name = AgentNames.resolve(connection, targetFamily, targetTable);
                targetName[0] = name;
                String quoted = name.quoted(targetDs);
                if (createTarget) {
                    runner.refuseInSharedSession(List.of("CREATE"));
                    boolean committedAtOnce = connection.getMetaData().dataDefinitionCausesTransactionCommit();
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("CREATE TABLE " + quoted + " (\n    " + String.join(",\n    ", createColumns) + "\n)");
                    } catch (SQLException e) {
                        if (committedAtOnce && DBExecUtils.isStatementAnswerLost(targetDs, e)) {
                            createdTable[0] = quoted;
                            createUnanswered[0] = true;
                        }
                        throw e;
                    }
                    if (committedAtOnce) {
                        createdTable[0] = quoted;
                    }
                }
                AgentValues.TableColumns columns = AgentValues.columns(connection, targetDs, name);
                if (sourceDs instanceof SQLiteDataSource) {
                    columns = AgentValues.asShown(columns);
                }
                List<String> targetColumns = columns.columns(columnNames);
                objects.convert(connection, runner, targetDs, name, !createTarget, columns, targetColumns, rows);
                for (int column : bitColumns) {
                    if (AgentValues.isNumber(columns.type(targetColumns.get(column)).jdbcType())) {
                        rows.forEach(row -> row.set(column, AgentValues.getNumberOfBits(row.get(column))));
                    }
                }
                return rows.isEmpty() ? 0 : insertBatch(connection, runner, targetDs, name, columns, targetColumns, rows, paddedColumns, false, numbers);
            });
        } catch (DBException e) {
            throw createdTable[0] == null ? e : describeCreatedTable(e, createdTable[0], createUnanswered[0], targetFamily);
        }
        JsonObject json = new JsonObject();
        json.addProperty("source", source.getName() + ": " + sourceTable);
        json.addProperty("target", target.getName() + ": " + targetTable);
        json.addProperty("created", createTarget);
        if (createTarget && !geometryTypes.isEmpty()) {
            JsonObject types = new JsonObject();
            geometryTypes.forEach((column, type) -> types.addProperty(columnNames.get(column), type));
            json.add("geometryColumns", types);
        }
        json.addProperty("copied", inserted);
        json.addProperty("truncated", truncated[0]);
        if (!changes.isEmpty()) {
            json.addProperty("note", "The new table does not hold every value as it was: " + String.join("; ", changes) + ". Tell the user.");
        }
        String rowSecurityNote = describeRowSecurity(rowSecurity[0], createTarget);
        if (rowSecurityNote != null) {
            json.addProperty("rowSecurityNote", rowSecurityNote);
        }
        if (createTarget) {
            numbers.addNewTableNote(targetDs, targetName[0], countedColumns, json);
        } else {
            numbers.addNote(context.getMonitor(), target, AgentArgs.getString(args, "database"), targetName[0], json);
        }
        QueryTools.addTransactionState(context.getMonitor(), target, AgentArgs.getString(args, "database"), json);
        return json;
    }

    /**
     * @return null when there is nothing to say
     */
    @Nullable
    private static String describeRowSecurity(@NotNull SQLRowSecurity security, boolean createTarget) {
        StringJoiner notes = new StringJoiner(" ", "", " Tell the user.");
        notes.setEmptyValue("");
        if (createTarget && security.enabled()) {
            notes.add("The new table has no row security; the source table has.");
        }
        if (security.hiding() == SQLRowSecurity.Hiding.POSSIBLE) {
            notes.add("Row security may hide rows of the source table from this login, so rows can be missing in the copy.");
        }
        return notes.length() == 0 ? null : notes.toString();
    }

    /**
     * Says in the result of a failed copy that its target table was created and stays: no rollback, neither the call's own
     * nor a later one of the agent's transaction, takes back a CREATE TABLE that the server committed at once. The table is
     * not dropped here: that is the user's decision.
     *
     * @param unanswered the connection was lost before the server answered the CREATE TABLE
     * @return the error with the result; the given one when it carries one already (the call ran in an open transaction)
     */
    @NotNull
    private static DBException describeCreatedTable(
        @NotNull DBException error,
        @NotNull String table,
        boolean unanswered,
        @NotNull DbFamily family
    ) {
        JsonObject partial = AgentSql.getPartialResult(error);
        JsonObject result = partial == null ? new JsonObject() : partial;
        String note;
        if (unanswered) {
            note = "The server did not answer the CREATE TABLE of " + table + ": it is not known whether the table exists. No rows were sent.";
        } else {
            result.addProperty("createdTable", table);
            note = "Table " + table + " was created and stays: this database commits a CREATE TABLE at once, and no rollback removes it. ";
            if (partial != null) {
                note += "transactionNote is about the rows, not about the table.";
            } else if (error instanceof AgentSql.CommitUnansweredException) {
                note += "It is not known whether its rows were saved.";
            } else if (family == DbFamily.MYSQL || family == DbFamily.MARIADB) {
                note += "The rows this call inserted were rolled back, unless the table's engine has no transactions (such as MyISAM).";
            } else {
                note += "The rows this call inserted were rolled back.";
            }
        }
        result.addProperty("createdTableNote", note + " Check it before copying again, and ask the user before dropping it.");
        return partial != null ? error : withResult(error, result);
    }

    /**
     * An error whose result still goes to the model, also when the call was canceled.
     */
    @NotNull
    private static DBException withResult(@NotNull DBException error, @NotNull JsonObject result) {
        String message = AIToolExecutor.getMessage(error);
        SQLException cause = error.getCause() instanceof SQLException e ? e : new SQLException(message, error);
        return new DBException(message, new AgentSql.PartialResultException(message, cause, result, false));
    }

    private static boolean isTimestamp(int sqlType) {
        return sqlType == Types.TIMESTAMP || sqlType == AgentJson.ORACLE_TIMESTAMPTZ || sqlType == AgentJson.ORACLE_TIMESTAMPLTZ;
    }

    // The drivers write 00:00:00.0, which only a column of texts would keep
    @NotNull
    private static String trimZeroFraction(@NotNull String time) {
        int end = time.indexOf(ZERO_FRACTION);
        boolean zero = end > 0 && (end + ZERO_FRACTION.length() == time.length() || time.charAt(end + ZERO_FRACTION.length()) == ' ');
        return zero ? time.substring(0, end) + time.substring(end + ZERO_FRACTION.length()) : time;
    }

    /**
     * The source type name with its length for the same product, or the type that takes its values if only the server writes the
     * source type. Otherwise a portable type for the JDBC type.
     */
    @NotNull
    private static String targetType(
        @NotNull SourceColumn column,
        @NotNull DBPDataSource sourceDs,
        @NotNull DbFamily source,
        @NotNull DBPDataSource targetDs,
        @NotNull DbFamily target,
        boolean sameProduct
    ) {
        int type = column.type();
        int precision = column.precision();
        int scale = column.scale();
        String name = column.typeName();
        boolean mysql = target == DbFamily.MYSQL || target == DbFamily.MARIADB;
        if (sameProduct) {
            // The driver tells a length for others too: uniqueidentifier, rowversion, money
            String upperName = name.toUpperCase(Locale.ENGLISH);
            String copiedType = targetDs.getSQLDialect() instanceof SQLDataTypeConverter converter
                ? converter.getCopiedType(new SimpleTypedObject(name)) : null;
            if (copiedType != null) {
                return copiedType;
            }
            boolean string = type != Types.ARRAY && (upperName.contains("CHAR") || upperName.contains("BINARY"));
            boolean bits = type == Types.BIT || source == DbFamily.POSTGRESQL && name.equals(PostgreConstants.TYPE_VARBIT);
            if ((string || bits) && precision > (type == Types.BIT ? 1 : 0) && precision < 100_000) {
                return name + "(" + precision + ")";
            }
            if (string && precision > 0 && source == DbFamily.SQLSERVER) {
                return name + "(MAX)";
            }
            if (upperName.equals("RAW")) {
                return name + "(" + column.displaySize() + ")";
            }
            if (mysql && (type == Types.TIME || type == Types.TIMESTAMP) && scale > 0) {
                return name + "(" + scale + ")";
            }
            if (source == DbFamily.ORACLE && type == Types.NUMERIC && precision > 0 && scale == CopyTypes.ORACLE_NO_SCALE) {
                return "FLOAT(" + precision + ")";
            }
            if (source == DbFamily.ORACLE) {
                String typeName = switch (upperName) {
                    case ORACLE_INTERVAL_DAY_SECOND -> OracleConstants.TYPE_INTERVAL_DAY_SECOND;
                    case ORACLE_INTERVAL_YEAR_MONTH -> OracleConstants.TYPE_INTERVAL_YEAR_MONTH;
                    default -> upperName;
                };
                String withDigits = OracleTableColumn.getTypeWithDigits(typeName, precision, scale);
                if (withDigits != null) {
                    return withDigits;
                }
            }
            if ((type == Types.DECIMAL || type == Types.NUMERIC) && precision > 0 && !upperName.contains("MONEY") &&
                !DBStructUtils.isDecimalFloat(new SimpleTypedObject(name))) {
                return name + "(" + precision + "," + scale + ")";
            }
            return name.replace(" identity", "");
        }
        boolean oracle = target == DbFamily.ORACLE;
        boolean sqlServer = target == DbFamily.SQLSERVER;
        String anyText = sqlServer ? "NVARCHAR(MAX)" : oracle ? "CLOB" : "TEXT";
        if (type == Types.BIT && precision > 1) {
            // Several bits are no truth value: elsewhere they are kept as text
            return precision <= Long.SIZE && mysql ? "BIT(" + precision + ")" : anyText;
        }
        if (source == DbFamily.POSTGRESQL && (name.equals(PostgreConstants.TYPE_MONEY) || name.equals(PostgreConstants.TYPE_TIMETZ))) {
            // The amount as the server writes it with its currency, and a time with its offset
            return anyText;
        }
        if (type == Types.DATE && name.equalsIgnoreCase(MySQLConstants.TYPE_YEAR)) {
            type = Types.SMALLINT;
        }
        // Not in SQLite, whose decimals are rounded: a number too large for its integers is refused
        if (type == Types.BIGINT && name.equalsIgnoreCase(MYSQL_BIGINT_UNSIGNED) && target != DbFamily.OTHER) {
            return mysql ? name : oracle ? "NUMBER(20)" : "DECIMAL(20)";
        }
        if (type == Types.DECIMAL || type == Types.NUMERIC) {
            return CopyTypes.getDecimalType(sourceDs, targetDs, oracle, name, precision, scale);
        }
        if ((type == Types.TIME || type == Types.TIMESTAMP) && target == DbFamily.OTHER && !(targetDs instanceof SQLiteDataSource)) {
            return CopyTypes.getTimeType(sourceDs, targetDs, name, type, scale);
        }
        return switch (type) {
            case Types.TINYINT, Types.SMALLINT -> oracle ? "NUMBER(5)" : "SMALLINT";
            case Types.INTEGER -> oracle ? "NUMBER(10)" : "INTEGER";
            case Types.BIGINT -> oracle ? "NUMBER(19)" : "BIGINT";
            case Types.REAL, Types.FLOAT, AgentJson.ORACLE_BINARY_FLOAT -> oracle ? "BINARY_FLOAT" : "REAL";
            case Types.DOUBLE, AgentJson.ORACLE_BINARY_DOUBLE -> oracle ? "BINARY_DOUBLE" : sqlServer ? "FLOAT" : "DOUBLE PRECISION";
            case Types.BIT, Types.BOOLEAN -> sqlServer ? "BIT" : oracle ? "NUMBER(1)" : "BOOLEAN";
            case Types.DATE -> "DATE";
            case Types.TIME -> oracle ? "VARCHAR2(20)" : mysql ? "TIME(6)" : "TIME";
            case Types.TIMESTAMP -> sqlServer ? "DATETIME2" : oracle && scale > 6 ? "TIMESTAMP(9)" : oracle || target == DbFamily.POSTGRESQL ? "TIMESTAMP" : mysql ? "DATETIME(6)" : "DATETIME";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB ->
                sqlServer ? "VARBINARY(MAX)" : oracle ? "BLOB" : target == DbFamily.POSTGRESQL ? "BYTEA" : "LONGBLOB";
            case Types.CHAR, Types.NCHAR, Types.VARCHAR, Types.NVARCHAR -> precision > 0 && precision <= 4000
                ? (sqlServer ? "NVARCHAR(" : oracle ? "VARCHAR2(" : "VARCHAR(") + precision + ")"
                : anyText;
            default -> anyText;
        };
    }

    /**
     * What the driver tells of a column of copyTable's source. The types of the new table are chosen when its result is closed.
     */
    private record SourceColumn(
        @NotNull String name,
        @NotNull String typeName,
        int type,
        int precision,
        int scale,
        int displaySize,
        boolean required
    ) {
        @NotNull
        static SourceColumn of(@NotNull ResultSetMetaData meta, int column) throws SQLException {
            return new SourceColumn(
                meta.getColumnName(column),
                CommonUtils.notEmpty(meta.getColumnTypeName(column)),
                meta.getColumnType(column),
                meta.getPrecision(column),
                AgentValues.getScale(meta, column),
                meta.getColumnDisplaySize(column),
                meta.isNullable(column) == ResultSetMetaData.columnNoNulls);
        }

        @NotNull
        SourceColumn withType(int type) {
            return new SourceColumn(name, typeName, type, precision, scale, displaySize, required);
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The path of the call, judged by its text: this does not touch the file system.
     */
    @NotNull
    private static Path absoluteFile(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        Path file;
        try {
            file = Path.of(AgentArgs.require(args, "file"));
        } catch (InvalidPathException e) {
            throw new AIToolArgumentException("Argument 'file' is not a valid path: " + e.getMessage());
        }
        if (!file.isAbsolute()) {
            throw new AIToolArgumentException("Argument 'file' must be an absolute path");
        }
        return file;
    }

    @NotNull
    private static Path outputFile(@NotNull Map<String, Object> args) throws AIToolArgumentException {
        Path file = absoluteFile(args);
        if (Files.exists(file) && !AgentArgs.getBoolean(args, "overwrite", false)) {
            throw new AIToolArgumentException("File " + file + " exists; pass overwrite=true to replace it");
        }
        if (file.getParent() == null || !Files.isDirectory(file.getParent())) {
            throw new AIToolArgumentException("Folder " + file.getParent() + " does not exist");
        }
        return file;
    }

    private static int maxRows(@NotNull Map<String, Object> args) {
        return Math.max(1, Math.min(MAX_ROWS, AgentArgs.getInt(args, AgentLimits.PARAM_LIMIT, DEFAULT_MAX_ROWS)));
    }

    // The class is the tool's, but for the export of a query that calls a function which is not known to only read. Else the
    // classifier only refuses, before the question, what a shared session does not take and what the arguments alone show to
    // be wrong (classify)
    @NotNull
    @Override
    public AIToolAccess getHighestAccess(@NotNull AIFunctionDescriptor tool) {
        return tool.getId().equals("exportData") ? AIToolAccess.DANGEROUS : tool.getAccess();
    }

    /**
     * Such an export may change the database, not only the file: the connection's own limits on changes hold for it, as they do
     * for the same query in runSql.
     */
    @NotNull
    @Override
    public AIToolWrites classifyWrites(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) {
        return callsUnlisted(context) ? AIToolWrites.DATABASE : context.getTool().getWrites();
    }

    private static boolean callsUnlisted(@NotNull AIToolCallContext context) {
        return context.getJudgedSource() instanceof AgentSqlClassifier.Verdict verdict && verdict.unlisted();
    }

    @NotNull
    @Override
    public AIToolAccess classify(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        String toolId = context.getTool().getId();
        DBPDataSourceContainer source = null;
        if (toolId.equals("importCsv")) {
            // Not whether the file exists: see checkExport
            absoluteFile(arguments);
            importDelimiter(arguments);
            importEncoding(arguments);
        } else if (toolId.equals("exportData")) {
            source = context.getConnection();
            // The question, the limits and the run go by this verdict
            context.setJudgedSource(
                checkExport(context.getDataSource(), arguments, source == null ? null : getCatalog(context, source, arguments)));
        } else if (toolId.equals("copyTable")) {
            String sourceName = AgentArgs.getString(arguments, "sourceConnection");
            source = sourceName == null ? context.getConnection() : AIToolConnections.find(sourceName);
        }
        if (source != null) {
            // The user would allow a call that AgentSql.run then refuses: the read side is refused before the question
            AgentSql.refuseSharedSessionRead(context, source);
        }
        DBPDataSourceContainer target = context.getConnection();
        if (target != null && isTargetCreated(context, arguments)) {
            SharedSessionRules.refuse(context.getMonitor(), target, AgentArgs.getString(arguments, "database"), List.of("CREATE"));
        }
        // No rule runs a dangerous call of this tool without asking
        return callsUnlisted(context) ? AIToolAccess.DANGEROUS : context.getTool().getAccess();
    }

    @NotNull
    @Override
    public List<DBPDataSourceContainer> getOtherConnections(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments)
        throws DBException {
        String sourceName = context.getTool().getId().equals("copyTable") ? AgentArgs.getString(arguments, "sourceConnection") : null;
        return sourceName == null ? List.of() : List.of(AIToolConnections.find(sourceName));
    }

    @Nullable
    @Override
    public String getPreview(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) throws DBException {
        return switch (context.getTool().getId()) {
            case "exportData" -> {
                String file = AgentArgs.requireLine(arguments, "file");
                String sql = AgentArgs.getString(arguments, "sql");
                if (sql == null) {
                    yield "Export " + AgentNames.describeTable(context.getMonitor(), requireConnection(context),
                        AgentArgs.getString(arguments, "database"), AgentArgs.requireLine(arguments, "table")) + " to " + file;
                }
                // Above the SQL: what stands after it could be the SQL's own text
                yield (context.getJudgedSource() instanceof AgentSqlClassifier.Verdict verdict ? verdict.askedBecause() : "") +
                    "-- Export to " + file + "\n" + sql;
            }
            case "importCsv" -> {
                String file = AgentArgs.requireLine(arguments, "file");
                yield "Import " + file + " into " + AgentNames.describeTarget(context,
                    AgentArgs.getString(arguments, "database"), AgentArgs.requireLine(arguments, "table"));
            }
            case "copyTable" -> {
                String table = AgentArgs.requireLine(arguments, "table");
                String source = AgentArgs.getLine(arguments, "sourceConnection");
                String target = AgentArgs.getLine(arguments, "targetTable");
                String from = AgentNames.describeTable(context.getMonitor(),
                    source == null ? requireConnection(context) : AIToolConnections.find(source),
                    AgentArgs.getString(arguments, "sourceDatabase"), table);
                String into = AgentNames.describeTarget(context, AgentArgs.getString(arguments, "database"),
                    target == null ? table : target);
                yield "Copy " + from + " from " + (source == null ? "the same connection" : source) + " into " + into +
                    (AgentArgs.getBoolean(arguments, "createTarget", false) ? " (creates the table)" : "");
            }
            default -> null;
        };
    }

    @NotNull
    @Override
    public List<AIPendingTransaction> findPendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments
    ) throws DBException {
        return isTargetCreated(context, arguments)
            ? QueryTools.implicitCommitRisk(context, List.of("CREATE"), AgentArgs.getString(arguments, "database"), null) : List.of();
    }

    // The CREATE TABLE of copyTable goes to 'connection' and 'database', the target; the source is only read
    private static boolean isTargetCreated(@NotNull AIToolCallContext context, @NotNull Map<String, Object> arguments) {
        return context.getTool().getId().equals("copyTable") && AgentArgs.getBoolean(arguments, "createTarget", false);
    }

    @Override
    public void resolvePendingTransactions(
        @NotNull AIToolCallContext context,
        @NotNull Map<String, Object> arguments,
        @NotNull AIToolConfirmationAnswer answer
    ) throws DBException {
        AgentSql.endCallTransaction(context.getMonitor(), requireConnection(context),
            AgentArgs.getString(arguments, "database"), null, answer == AIToolConfirmationAnswer.COMMIT);
    }

    /**
     * Minimal RFC 4180 reader: quoted fields with doubled quotes and line breaks.
     */
    static final class CsvReader {
        private CsvReader() {
        }

        @NotNull
        static List<List<String>> read(@NotNull BufferedReader reader, char delimiter, int maxRecords) throws IOException {
            List<List<String>> records = new ArrayList<>();
            List<String> record = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quoted = false;
            boolean fieldStarted = false;
            int c;
            while ((c = reader.read()) != -1) {
                char ch = (char) c;
                if (quoted) {
                    if (ch == '"') {
                        reader.mark(1);
                        int next = reader.read();
                        if (next == '"') {
                            field.append('"');
                        } else {
                            quoted = false;
                            if (next != -1) {
                                reader.reset();
                            }
                        }
                    } else {
                        field.append(ch);
                    }
                } else if (ch == '"' && field.isEmpty()) {
                    quoted = true;
                    fieldStarted = true;
                } else if (ch == delimiter) {
                    record.add(field.toString());
                    field.setLength(0);
                    fieldStarted = true;
                } else if (ch == '\n' || ch == '\r') {
                    if (ch == '\r') {
                        reader.mark(1);
                        if (reader.read() != '\n') {
                            reader.reset();
                        }
                    }
                    if (fieldStarted || !field.isEmpty() || !record.isEmpty()) {
                        record.add(field.toString());
                        records.add(record);
                        if (records.size() >= maxRecords) {
                            return records;
                        }
                    }
                    record = new ArrayList<>();
                    field.setLength(0);
                    fieldStarted = false;
                } else {
                    field.append(ch);
                    fieldStarted = true;
                }
            }
            if (fieldStarted || !field.isEmpty() || !record.isEmpty()) {
                record.add(field.toString());
                records.add(record);
            }
            return records;
        }
    }
}
