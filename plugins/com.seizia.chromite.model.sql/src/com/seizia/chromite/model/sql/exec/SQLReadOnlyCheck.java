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

import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.impl.preferences.SimplePreferenceStore;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLPartitionScanner;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryType;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.messages.ModelSQLMessages;
import com.seizia.chromite.model.sql.parser.SQLParserPartitions;
import com.seizia.chromite.model.sql.parser.SQLRuleManager;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.sql.parser.SQLWithListReader;
import com.seizia.chromite.model.sql.semantics.SQLObjectOperationRecognizer;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.rules.IToken;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 읽기 전용 연결에서 사용자가 쓴 SQL을 거절할지의 판단({@link #getRefusal}: 데이터나 개체를 바꾸는 문장, 세션을 읽기·쓰기로 바꾸는 문장).
 * 사용자가 쓴 SQL을 보내는 길이 모두 이 판단을 쓴다: 쿼리 창(F5, {@code @include})·Query Library 예약 실행·매개 변수의 조회 쿼리
 * (ui.swing {@code SqlExecutionSafety.checkReadOnly}), SQL 스크립트 작업({@link SQLScriptProcessor}), 쿼리를 다시 읽는 데이터 컨테이너
 * ({@code SQLQueryDataContainer.readData}: 원본이 쿼리인 내보내기와 그 저장된 작업, 쿼리 결과의 필터), 테이블 데이터의 필터 조건
 * (model.jdbc {@code JDBCTable}), 대시보드 사용자 정의 차트(model.admin {@code DashboardSampler}). 시작 쿼리(model.jdbc
 * {@code JDBCExecutionContext.filterBootstrapQueries})는 두 종류를 함께 알리려고 두 판단을 따로 묻는다.
 *
 * 설계:
 * <ul>
 *     <li>판단은 앱 변경 213에서 쿼리 창에 둔 것 그대로다: {@link SQLQuery#isMutatingStatement()}, {@link SQLQuery#isTruncate()}, DROP
 *     ({@link #isDrop}), LSM 파서가 객체 작업으로 읽는 문장({@link SQLObjectOperationRecognizer#recognizeAll}), GRANT·REVOKE·DENY. 그 밖의 문장
 *     (프로시저 호출, 동적 SQL, PostgreSQL {@code DO} 블록 등)은 서버로 보낸다: 불린 프로시저가 하는 일은
 *     읽기 전용 설정이 막을 수 없다(사용자 결정 2026-12-02). T-SQL 블록과 조건 안의 문장은 아래 T-SQL 판단으로, PL/SQL 익명 블록 안의 문장은
 *     아래 PL/SQL 판단으로, 루틴 밖의 복합문(MariaDB {@code BEGIN NOT ATOMIC})은 그 안의 문장마다({@link #addCompoundStatements}) 본다.</li>
 *     <li>ui.swing에 있던 판단을 모델로 옮겼다(앱 변경 234). SQL 스크립트 작업(data.transfer {@code scriptExecute})은 모델의
 *     {@link SQLScriptProcessor}로 문장을 보내므로 ui.swing의 검사를 부를 수 없었고, 그래서 읽기 전용 연결에서도 문장을 그대로 보냈다.
 *     한 곳에 두어 쿼리 창과 작업의 판단이 갈라지지 않게 한다. 거절 글({@link #getRefusedMessage})도 하나다.</li>
 *     <li>SQL Server처럼 배치 구분자({@code GO})가 있는 방언은 쿼리 창의 실행 요소가 배치 단위로 합쳐져 있어({@link SQLScriptBatches})
 *     파서가 한 문장만 읽는다. 그래서 그런 방언은 요소를 다시 문장으로 나눠 판단한다({@link #getStatements}).</li>
 *     <li>JSQLParser가 형식을 주지 못한 문장({@link SQLQueryType#UNKNOWN}: 문장도 오류도 없이 돌아오거나 {@link SQLQuery}가 형식을 두지 않는
 *     종류)은 위 판단 어디에도 걸리지 않았다. 그런 문장만 머리 말(첫 낱말, CTE 목록 뒤의 문장과 CTE 본문의 첫 낱말)로 판단한다({@link #isWritingHead}).
 *     파서가 형식을 준 SELECT·읽는 CTE는 낱말로 판단하지 않으므로 바뀌지 않는다(아래 T-SQL의 다음 문장만 예외). 분류하지 못하는 호출·블록은
 *     여전히 서버로 보낸다.</li>
 *     <li>T-SQL(배치 구분자가 있는 방언: SQL Server, Azure SQL, Sybase)은 문장 사이에 구분자가 없어도 되어, 파서의 한 문장이 여러 문장일 수 있다
 *     ({@code SELECT 1 INSERT INTO t …}). JSQLParser는 그런 글에 형식을 주지 않거나 다음 문장을 별칭으로 읽어 SELECT로 준다({@code SELECT 1 DELETE FROM t}).
 *     그래서 이 방언만, 형식과 관계없이 첫 문장 뒤의 문장 머리도 판단한다({@link #hasWritingNextStatement}). 머리로 보는 낱말은 T-SQL이 예약해
 *     따옴표 없는 이름이 될 수 없는 쓰는 문장의 첫 낱말뿐이고, 함수 호출·{@code FOR UPDATE}·{@code MERGE JOIN} 힌트·한정 이름의 일부는 빼므로 읽는 글은
 *     그대로다. 블록과 조건({@code BEGIN … END}, {@code BEGIN TRY … END CATCH}, IF … ELSE, WHILE, 레이블)의 낱말은 머리가 아니고 훑기를 멈추지도
 *     않아, 그 안과 그 뒤의 문장도 블록 밖에서 첫 문장 뒤에 쓴 문장과 같은 머리로 판단한다(사용자 결정 2026-12-12). 판단이 따로 있지 않고
 *     같은 훑기 하나다. 그 머리 판단에는 첫 문장이 아닌 자리의 {@code SELECT … INTO}({@link #selectIntoTarget}), 모든 INTO의 대상
 *     ({@code OUTPUT … INTO}), 괄호 안의 쓰는 문장({@code INSERT … SELECT … FROM (DELETE … OUTPUT …) d}), Service Broker 문장
 *     ({@link #isServiceBrokerStatement})도 든다. 문자열은 보지 않으므로 {@code EXEC('…')}, {@code sp_executesql}, 프로시저 호출은 블록 안에서도
 *     보낸다(결정 2026-12-02). 다른 방언은 구분자가 있어야 해 이 훑기를 쓰지 않는다. PL/SQL 블록은 아래 판단으로 보고,
 *     {@code DO}는 그대로 보낸다.</li>
 *     <li>PL/SQL 계열(Oracle, Altibase와 그 위의 방언: 하위 프로그램의 선언을 AS·IS로 여는 방언, {@link SQLDialect#getInnerBlockPrefixes})의
 *     익명 블록({@code BEGIN …}, {@code DECLARE …}, 레이블 {@code <<l>>}로 시작) 안의 문장은 블록 밖의 같은 문장과 같이 판단한다
 *     ({@link #getBlockStatements}, 사용자 결정 2026-12-14). 블록은 스크립트 파서의 한 문장이고 JSQLParser가 형식을 주지 않아 그 안은 판단되지
 *     않았다. 블록 안의 문장을 잘라 같은 {@link #isWriting}과 읽기·쓰기 전환 판단에 넘기므로 쓰는 낱말 목록이 따로 없다. 구조는 PL/SQL이 주는
 *     낱말로만 따라간다(BEGIN·DECLARE·EXCEPTION·ELSE·LOOP·END, 조건과 반복의 THEN·LOOP까지, 선언 부분, 지역 하위 프로그램). 이름 뒤에
 *     {@code :=}, 점, 세미콜론, 쿼리가 아닌 괄호가 오는 문장은 대입·호출·컬렉션 메서드라 판단하지 않고({@code t.DELETE(1)}, {@code p(delete => 1)}),
 *     쿼리의 INTO 절(낱말과 변수 목록)은 변수를 채우므로 FROM이 뒤따르든 없든 빼고 판단한다({@code SELECT … INTO v}는 읽기). 프로시저 호출과 동적 SQL은 그대로 보낸다(결정 2026-12-02).</li>
 *     <li>T-SQL에서 세션에만 있는 개체만 쓰는 문장은 바꾸는 문장이 아니다({@link #writesOnlySessionLocal}, 사용자 결정 2026-12-13): 로컬 임시 표
 *     ({@code #t}, 대괄호·따옴표 이름, 서버가 무시하는 데이터베이스·스키마가 붙은 {@code tempdb..#t}·{@code dbo.#t})와 표 변수({@code @t})에 쓰는
 *     CREATE·ALTER·TRUNCATE·DROP TABLE, INSERT, UPDATE, DELETE, MERGE, {@code SELECT … INTO}. 읽는 스크립트가 중간 결과를 담는 곳이고 다른 세션은
 *     보지 못한다. 규칙은 쓰는 개체에 대한 하나이고, 판단이 문장을 보는 두 자리(첫 문장, 첫 문장 뒤와 블록·조건 안의 머리)가 같은 규칙을 부른다.
 *     전역 임시 표({@code ##t})와 그 밖의 표, 글 안에서 별칭이나 CTE 이름으로도 정의된 {@code #} 이름({@link #getRedefinedNames}: T-SQL은 별칭과
 *     CTE 이름도 {@code #}로 시작할 수 있고 {@code UPDATE #x … FROM 표 #x}는 그 표를 바꾼다), 별칭으로 쓴 대상({@code UPDATE a … FROM #t a})은
 *     그대로 판단한다. {@code #} 이름은 글이 표를 가리킨다고 보여 주는 자리(예약어 FROM·JOIN·INTO 등, CROSS·OUTER 뒤의 APPLY, MERGE 문장
 *     대상 뒤의 USING(힌트 {@code MERGE JOIN}은 아님, {@link #isMergeStatement}), 쉼표, 여는 괄호, {@code TOP (n) [PERCENT]} 뒤)에서만 표를 가리키고, 그 밖의 자리에서는 별칭·CTE를 정의한다고 본다: 예약어가 아닌
 *     APPLY·USING은 표 이름이 될 수 있고({@code … FROM apply #x}) 문자열 뒤에도 별칭이 온다. 애매하면 거절한다.
 *     다른 방언은 이름으로 임시 표를 알 수 없어 바뀌지 않는다.</li>
 *     <li>시퀀스를 진행하거나 값을 정하는 코드가 든 문장은 바꾸는 문장이다({@link #advancesSequence}, 사용자 결정 2026-12-11: 개체를 바꾸고,
 *     다른 세션이 보며, 롤백으로 되돌아가지 않는다). 규칙은 문장 전체를 한 번 읽는 하나라서 형식이 설 수 있는 모든 자리(선택 목록, WHERE,
 *     하위 쿼리, CTE, VALUES, 창 함수의 ORDER BY, 첫 문장 뒤와 T-SQL 블록·조건 안, 세션에만 있는 개체만 쓰는 문장)를 덮는다. 형식은 서버가
 *     그렇게 읽는 곳에서만 판단한다: {@code NEXT VALUE FOR 이름}(어느 방언에서도 다른 뜻이 없다), 함수 {@code nextval(…)}·{@code setval(…)}
 *     (함수 목록에 그 이름이 있는 방언과, MariaDB도 쓰는 MySQL 계열 방언: 실행 주석으로 안다), 의사 열 {@code 이름.NEXTVAL}(그 이름이 문장의
 *     표 자리, 곧 쿼리가 서는 자리(문장 단계나 SELECT·WITH로 시작하는 괄호)의 FROM 목록에서 표 이름이나 별칭에 설 때만 표나 별칭이고 NEXTVAL은
 *     열이다. 함수 안의 FROM({@code EXTRACT(YEAR FROM x)})과 {@code IS DISTINCT FROM} 뒤는 식이다. 열·열 별칭·스키마·함수·변수 이름으로만 쓰이면
 *     표를 보여 주지 않으므로 시퀀스로 본다). 무엇이 코드인지는 방언 자신의 읽기({@link SQLPartitionScanner}, 편집기와 스크립트 파서가 쓰는
 *     나눔)로 정한다: 방언의 문자열·따옴표 이름 문자와 이스케이프 문자, 주석, 방언 규칙(Oracle {@code q'[…]'}, PostgreSQL {@code E'…'}·
 *     {@code $$…$$}). 방언이 따옴표로 쓰지 않는 문자(PostgreSQL의 {@code [})는 코드다. ANALYZE 없는 EXPLAIN·DESCRIBE·DESC는 실행하지
 *     않는다. 글에 보이지 않는 것(프로시저·사용자 함수 호출, {@code EXEC('…')}, {@code sp_sequence_get_range}, {@code DO $$ … $$})은
 *     보낸다(결정 2026-12-02).</li>
 *     <li>다른 세션을 끝내거나 그 문장을 취소하는 내장 함수, 거절하는 서버 명령과 같은 일을 하는 내장 함수를 부르는 코드가 든 문장은 바꾸는
 *     문장이다({@link #callsServerFunction}, 사용자 결정 2026-12-14). 서버는 이 함수들을 읽기 전용 트랜잭션에서도 실행한다. 이름은 서버 계열마다
 *     데이터로 둔다({@link #POSTGRESQL_SERVER_FUNCTIONS}: {@code pg_terminate_backend}·{@code pg_cancel_backend}(KILL), 설정 다시 읽기·로그
 *     바꾸기, WAL·백업 제어, 승격·복제 슬롯·원점, {@code pg_notify}(NOTIFY), BRIN·GIN 인덱스 정리(VACUUM), {@code pg_import_system_collations}
 *     (CREATE COLLATION); {@link #MYSQL_SERVER_FUNCTIONS}: 복제 원본 목록(CHANGE REPLICATION SOURCE), redo 로그 보관(BACKUP),
 *     {@code innodb_set_open_files_limit}(SET GLOBAL)). 시퀀스 규칙과 같은 한 번의 코드 읽기라 모든 자리를 덮고, ANALYZE 없는 EXPLAIN은
 *     실행하지 않아 보낸다. 이름은 서버가 그 내장 함수로 읽는 곳에서만 판단한다: PostgreSQL 계열(함수 목록에 그 이름이 있는 방언)은 한정하지
 *     않거나 {@code pg_catalog}로 한정한 호출, MySQL 계열(실행 주석이 있는 방언)은 한정하지 않은 호출(따옴표를 붙여도 같은 함수다). 다른 스키마로
 *     한정하면 사용자 함수라 보낸다. 잠그기만 하는 함수(advisory lock, {@code GET_LOCK}), 통계만 쓰는 함수({@code pg_stat_reset}), 자기 세션만
 *     바꾸는 함수({@code set_config}, {@code LAST_INSERT_ID(식)})와 글에 보이지 않는 호출은 보낸다.</li>
 *     <li>머리 말의 선(사용자 결정 2026-12-11): 데이터·개체·데이터베이스나 서버 설정을 바꾸는 문장은 거절하고, 잠그기만 하거나 통계·실행
 *     계획만 쓰는 문장(LOCK, ANALYZE, HANDLER, EXPLAIN PLAN, T-SQL {@code UPDATE STATISTICS})은 보낸다. 세션 설정(SET, USE, ALTER SESSION)도
 *     보낸다. 다른 세션이 보는 서버의 것을 바꾸는 명령(KILL, CHECKPOINT, FLUSH, 복제, 백업·복원, 플러그인, 다른 세션의 준비된 트랜잭션)은
 *     거절한다. 다른 방언에서 읽거나 세션만 바꾸는 문장도 시작하는 낱말(SET, RESET, START, COMMIT, BACKUP, RESTORE, CHECK, EXPLAIN 등)은
 *     둘째 낱말이나 옵션까지 본다. 방언마다 뜻이 다른 낱말은 T-SQL인지(배치 구분자)만 본다.</li>
 *     <li>SQL Server {@code DBCC}는 읽거나 검사만 하는 하위 명령의 허용 목록({@link #READING_DBCC})만 보내고, 그 밖의 것(캐시 비우기,
 *     추적 플래그, 축소, 문서에 없거나 모르는 것)과 고치는 인자(REPAIR_*, Sybase FIX), {@code SQLPERF … CLEAR}, NORESEED 없는 CHECKIDENT는
 *     거절한다({@link #isWritingDbcc}, 사용자 결정 2026-12-12). 모르는 것을 보내지 않는 쪽이다.</li>
 *     <li>세션을 읽기·쓰기로 바꾸는 문장({@link #hasReadWriteSwitch})은 바꾸는 문장이 아니라 따로 판단하고, 사용자가 쓴 SQL을 보내는 모든 길에서
 *     거절한다(결정 2026-12-12). 그 하나가 세션의 읽기 전용을 풀어 뒤의 프로시저 호출이 쓰는데 화면은 여전히 읽기 전용으로 보인다.
 *     거절하는 길은 {@link #getRefusal} 하나를 부르고 그 글을 보인다. {@link #isWriting}에 넣지 않은 것은 전환이 그 자체로 바꾸는 것이 없어
 *     거절 글이 달라야 하기 때문이다.</li>
 *     <li>판단은 서버가 실행하는 글을 본다. 서버가 내용을 실행하는 주석(방언이 알리는 {@link SQLDialect#getExecutableCommentPrefixes}: MySQL·MariaDB
 *     {@code /*!}, MariaDB {@code /*M!})은 주석 표시만 지운 글로 다시 판단한다({@link #getExecutedQuery}). 두 파서가 그 내용을 주석으로 읽기
 *     때문이다. 버전 번호는 보지 않는다(서버 버전을 묻지 않음): 서버가 건너뛸 주석도 판단해, 놓치지 않고 많이 거절하는 쪽이다. MariaDB
 *     {@code SET STATEMENT … FOR} 뒤의 문장도 따로 판단한다({@link #hasWritingSetStatementTarget}). 드라이버 이름은 쓰지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-05 최초 작성: ui.swing {@code SqlExecutionSafety}의 읽기 전용 판단(쓰는 문장, DROP, GRANT·REVOKE·DENY, 배치 다시 나누기)을
 *   옮김. SQL 스크립트 작업도 같은 판단으로 문장마다 거절한다(앱 변경 234, docs/chromite/swing-sql-exec-safety.md "SQL 스크립트 작업의 읽기 전용 연결")
 * - 2026-12-06 원본이 쿼리인 내보내기({@code SQLQueryDataContainer.readData})도 같은 판단과 글로 거절한다(앱 변경 266,
 *   docs/chromite/swing-sql-exec-safety.md "쿼리 원본 내보내기의 읽기 전용 연결"). 판단은 바뀌지 않았다
 * - 2026-12-06 파서가 형식을 주지 못한 문장을 머리 말로 판단({@link #isUntypedWriting}). SQL Server {@code INSERT/DELETE/MERGE … OUTPUT},
 *   CTE 뒤 {@code DELETE … OUTPUT}·{@code MERGE}, {@code BULK INSERT}, Oracle {@code INSERT ALL/FIRST}·{@code COMMENT ON}, MySQL·MariaDB
 *   {@code REPLACE}·{@code LOAD DATA}, PostgreSQL {@code COPY … FROM}·{@code COMMENT ON}이 쓰는 문장으로 판단되지 않아 읽기 전용 연결에서
 *   실행됐다(앱 변경 276, docs/chromite/swing-sql-exec-safety.md "형식을 받지 못한 쓰는 문장")
 * - 2026-12-11 머리 말에 ALTER({@code ALTER SESSION} 제외), VACUUM, CLUSTER, REINDEX, OPTIMIZE, FLASHBACK, PURGE, AUDIT, NOAUDIT과
 *   두 낱말 REFRESH MATERIALIZED, SET IDENTITY_INSERT, SECURITY LABEL, DISABLE/ENABLE TRIGGER를 더함. {@code ALTER USER}, {@code ALTER ROLE},
 *   {@code ALTER DEFAULT PRIVILEGES}, Oracle {@code ALTER TRIGGER}·{@code FLASHBACK TABLE}·{@code PURGE}, SQL Server {@code DISABLE TRIGGER},
 *   PostgreSQL {@code VACUUM}·{@code CLUSTER}·{@code REINDEX}가 읽기 전용 연결에서 실행됐다(앱 변경 279,
 *   docs/chromite/swing-sql-exec-safety.md "형식을 받지 못한 쓰는 문장")
 * - 2026-12-12 T-SQL에서 구분자 없이 이어 쓴 문장의 머리도 판단({@link #hasWritingNextStatement}). {@code SELECT 1 INSERT …},
 *   {@code DECLARE … SET … INSERT …}, {@code USE db INSERT …}, {@code SET NOCOUNT ON TRUNCATE …}, {@code PRINT … DROP …}, 형식 SELECT로 읽힌
 *   {@code SELECT 1 DELETE FROM t}와 이런 필터 조건이 읽기 전용 SQL Server 연결에서 실행됐다(앱 변경 320,
 *   docs/chromite/swing-sql-exec-safety.md "구분자 없이 이어 쓴 T-SQL 문장")
 * - 2026-12-12 {@link #hasReadWriteSwitch}, {@link #getReadWriteSwitchRefusedMessage}: 세션이나 트랜잭션을 읽기·쓰기로 바꾸는 문장(READ WRITE,
 *   읽기 전용 설정에 끄는 값, RESET·DISCARD ALL, {@code set_config}). 시작 쿼리의 이런 문장이 드라이버의 읽기 전용을 풀어, 뒤따르는
 *   프로시저 호출이 PostgreSQL·MariaDB·MySQL에서 썼다(앱 변경 317, docs/chromite/swing-sql-exec-safety.md "읽기·쓰기로 바꾸는 시작 쿼리")
 * - 2026-12-12 {@link #getExecutedQuery}, {@link #hasWritingSetStatementTarget}: 실행 주석 안의 쓰는 문장·DROP·읽기·쓰기 전환과
 *   {@code SET STATEMENT … FOR} 뒤의 쓰는 문장. 판단기가 실행 주석을 주석으로 건너뛰어, 읽기 전용 MariaDB에서
 *   {@code SET STATEMENT transaction_read_only=0 FOR INSERT …}가 쿼리 창에서 썼고, 시작 쿼리의 {@code /*!50605 SET SESSION TRANSACTION READ WRITE}가
 *   연결을 풀어 프로시저 호출이 MariaDB·MySQL에서 썼다(앱 변경 327, docs/chromite/swing-sql-exec-safety.md "MariaDB·MySQL 실행 주석과 SET STATEMENT")
 * - 2026-12-12 {@link #getRefusal}: 쓰는 문장과 읽기·쓰기 전환을 함께 판단해 거절 글을 돌려줌. 시작 쿼리 밖의 길(쿼리 창, 예약 실행,
 *   SQL 스크립트 작업, 쿼리 원본 내보내기, 조회 쿼리, 대시보드 차트, 테이블 필터)이 전환을 보내 그 세션이 읽기·쓰기가 되고 뒤의 프로시저
 *   호출이 PostgreSQL·MariaDB·MySQL에서 썼다. 클래스 설명의 부르는 곳 목록을 채움(앱 변경 326, docs/chromite/swing-sql-exec-safety.md
 *   "읽기·쓰기 전환을 모든 경로에서 거절")
 * - 2026-12-12 {@link #isWritingDbcc}와 머리 말 추가: SQL Server {@code DBCC}는 허용 목록만, 서버 명령(KILL, SHUTDOWN, RECONFIGURE,
 *   CHECKPOINT, FLUSH, RESET MASTER, 복제 START/STOP·CHANGE, INSTALL, CLONE, BINLOG), BACKUP·RESTORE, REPAIR, {@code CHECK … FOR UPGRADE},
 *   {@code SET GLOBAL}·{@code SET PERSIST}·{@code SET PASSWORD}, 준비된 트랜잭션 끝내기(COMMIT/ROLLBACK PREPARED·FORCE, XA), 실행하는
 *   {@code EXPLAIN ANALYZE}·MariaDB {@code ANALYZE} 등을 거절하고, T-SQL {@code UPDATE STATISTICS}는 통계만 써서 보낸다. 이것들이
 *   읽기 전용 연결에서 실행되거나(DBCC CHECKIDENT RESEED, REPAIR TABLE, EXPLAIN ANALYZE DELETE 등) 통계만 쓰는데 거절됐다(앱 변경 320 둘째,
 *   docs/chromite/swing-sql-exec-safety.md "DBCC와 서버 명령")
 * - 2026-12-12 함께 배포하는 다른 방언의 문장 목록으로 새 머리 말을 다시 봄: ADD는 SIGNATURE·COUNTER, INSTALL·UNINSTALL은 PLUGIN·COMPONENT·SONAME,
 *   ASSOCIATE는 STATISTICS가 뒤따를 때만(Hive·Spark {@code ADD JAR}, DuckDB {@code INSTALL}, DB2 {@code ASSOCIATE LOCATORS}는 세션만 바꿈),
 *   FLUSH는 STATISTICS가 아닐 때만(Exasol {@code FLUSH STATISTICS}는 통계만),
 *   CHECK는 {@code FOR UPGRADE} 짝일 때만({@code CHECK TABLE upgrade}), DBCC 인자는 둘째부터 봄({@code DBCC CHECKTABLE(clear)})
 * - 2026-12-12 {@link #hasWritingNextHead}가 T-SQL 블록과 조건(BEGIN, IF, WHILE)에서 훑기를 멈추지 않고, 첫 문장이 아닌 자리의
 *   {@code SELECT … INTO 표}(전역 {@code ##t} 포함, {@link #selectIntoTarget})와 Service Broker 꼴({@code SEND ON CONVERSATION},
 *   {@code MOVE}·{@code END CONVERSATION}, {@code RECEIVE * FROM}·{@code TOP (n)}·{@code @v =}, {@link #isServiceBrokerStatement})도 머리로 판단.
 *   {@code IF 1 = 1 INSERT …}, {@code BEGIN … END}, {@code BEGIN TRY … END CATCH}, WHILE 안의 쓰기와 그런 블록 뒤의 문장이 읽기 전용 SQL Server
 *   연결에서 실행·커밋됐고 {@code IF 1 = 1 SELECT … INTO t}가 표를 만들었다(앱 변경 320 셋째, 사용자 결정 2026-12-12,
 *   docs/chromite/swing-sql-exec-safety.md "T-SQL 블록과 조건 안의 문장")
 * - 2026-12-13 {@link #writesOnlySessionLocal}: T-SQL에서 로컬 임시 표와 표 변수만 쓰는 문장을 모든 자리에서 보냄(사용자 결정 2026-12-13).
 *   첫 문장이 아닌 자리에만 있던 {@code SELECT … INTO #t} 예외는 이 규칙의 한 경우가 되어 지움. 첫 문장 뒤 판단은
 *   모든 INTO의 대상과 괄호 안의 쓰는 문장도 보고, MERGE의 {@code THEN} 뒤 동작(표 이름 없는 {@link #isMergeAction})과
 *   {@code MERGE UNION} 힌트는 머리로 보지 않음. {@code #} 이름은 표를 가리킨다고 보이는 자리에서만 표로 봄({@link #getRedefinedNames}). 읽기 전용
 *   SQL Server 연결에서 {@code #t}·{@code @t}에 중간 결과를 담는 스크립트가 거절됐다(앱 변경 334, docs/chromite/swing-sql-exec-safety.md
 *   "세션에만 있는 개체")
 * - 2026-12-13 {@link #advancesSequence}: 시퀀스를 진행하거나 값을 정하는 문장({@code NEXT VALUE FOR}, {@code nextval}·{@code setval},
 *   {@code 이름.NEXTVAL})을 모든 자리에서 거절. 판단에 시퀀스 규칙이 없어 {@code SELECT}는 무엇을 부르든 읽는 문장이었고, 읽기 전용
 *   SQL Server·Oracle 연결에서 시퀀스가 진행됐다({@code INSERT INTO #t SELECT NEXT VALUE FOR s} 포함). 코드는 방언의 나눔
 *   ({@link SQLPartitionScanner})으로 읽고, 의사 열의 예외는 표 자리({@link #getTablePositionNames})에서만. {@link #getExplainedStatementStart}를
 *   {@link #isWritingExplained}에서 떼어 냄(앱 변경 335, docs/chromite/swing-sql-exec-safety.md "시퀀스")
 * - 2026-12-14 {@link #callsServerFunction}: 다른 세션을 끝내거나 취소하는 내장 함수와 거절하는 서버 명령과 같은 일을 하는 내장 함수를
 *   부르는 문장을 모든 자리에서 거절. 판단에 함수 규칙이 없어 {@code SELECT pg_terminate_backend(pid)}가 읽기 전용 PostgreSQL 연결에서
 *   보내져 다른 세션이 끝났다. ANALYZE 없는 EXPLAIN의 판단을 {@link #explainsWithoutRunning}으로 떼어 시퀀스 규칙과 함께 씀(앱 변경 338,
 *   docs/chromite/swing-sql-exec-safety.md "내장 함수")
 * - 2026-12-14 {@link #getBlockStatements}: PL/SQL 익명 블록 안의 문장을 블록 밖과 같은 판단으로 거절. 블록의 머리(BEGIN, DECLARE, 레이블)가
 *   쓰는 머리가 아니고 T-SQL만 첫 문장 뒤를 보아, {@code BEGIN INSERT …; END;}와 DECLARE·중첩 블록·조건·반복·예외 처리·지역 하위 프로그램·FORALL
 *   안의 쓰기가 읽기 전용 Oracle 연결에서 실행·커밋됐다. {@code CodeToken}에 글 안의 자리를 더해 블록의 문장을 쓴 그대로 자름(앱 변경 341,
 *   docs/chromite/swing-sql-exec-safety.md "PL/SQL 블록 안의 문장")
 * - 2026-12-25 토큰 읽기({@code getCodeTokens})와 {@code isTransactSql}을 패키지 안에 엶: 바뀔 행 미리 보기({@link SQLAffectedRowsQuery})가
 *   같은 토큰으로 문장을 읽음. 판단은 같다 (docs/chromite/swing-sql-exec-safety.md "바뀔 행 미리 보기")
 * - 2026-12-26 서버가 실행하는 주석의 표시를 지우는 함수를 {@link SQLUtils#getExecutedText}로 옮김: 실행 확인의 판단
 *   ({@code SQLSemanticProcessor.isSelectQuery})도 같은 글을 봄. 판단은 바뀌지 않음 (작업 724)
 * - 2026-12-26 {@link #getStatements}가 배치 구분자가 없는 방언의 글도 안에 {@code ;}가 있으면 문장으로 나눔. 고른 글을 한 문장으로 실행하면
 *   첫 문장만 판단해, 읽기 전용 PostgreSQL 연결에서 {@code SELECT 1; SET SESSION CHARACTERISTICS … READ WRITE; COMMIT; DELETE …}가
 *   실행되었다 (작업 730, docs/chromite/swing-sql-exec-safety.md "고른 글의 문장")
 * - 2026-12-26 연결 유형의 쓰기 허용 시간 밖도 이 판단이 거절({@link #isRefusing}, {@link #getRefusal}): 같은 길을 같은 판단으로 막고, 읽는 문장과
 *   트랜잭션을 끝내는 문장({@link SQLSessionStatementCheck})은 보낸다. 읽기·쓰기 전환은 시간과 상관없다. 거절할 때만 텍스트를 나누려고
 *   부르는 곳마다 먼저 묻는 "거절하는 연결인가"는 그대로 두고, 그 답을 이제 여기서 준다 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 회사 정책으로 읽기 전용인 연결은 정책을 말하는 글로 거절 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-27 WITH 뒤의 문장이 무엇인지 알려 주는 {@code getWordAfterWith}: 실행 확인이 {@code WITH … UPDATE}의 바뀔 행을 보임. 판단은 같다
 * - 2026-12-27 WITH의 목록을 {@link SQLWithListReader}로 읽음. PostgreSQL의 SEARCH·CYCLE 절을 목록 뒤의 문장으로 보아, 그 뒤의 문장과 목록의 나머지가
 *   바꾸는 글도 보냈다: 읽기 전용 연결에서는 서버가 거절했지만 쓰기 허용 시간 밖에서는 실행되었다 (작업 784,
 *   docs/chromite/swing-sql-exec-safety.md "WITH 목록의 SEARCH·CYCLE 절")
 * - 2026-12-28 블록이나 괄호가 닫히지 않은 문장은 그 안의 문장도 판단({@link #getStatements}). 그런 글이 한 문장으로 서버에 가는데 첫 낱말만 보아
 *   그 안의 쓰기와 WHERE 없는 DELETE를 몰랐다 (작업 978, docs/chromite/swing-query-commands.md "닫히지 않은 블록과 트랜잭션의 BEGIN")
 * - 2026-12-28 블록의 문장에 글 안의 자리를 더하고({@link BlockStatement}) 글을 읽는 도우미를 패키지 안에 엶: 실행 전 질문
 *   ({@link SQLQuestionedStatements})이 같은 눈으로 블록 안과 이어 쓴 문장을 찾는다. 이 판단은 같다 (작업 987)
 * - 2026-12-28 T-SQL의 수 바로 뒤에 붙여 쓴 문장도 찾음({@link #numberEnd}): {@code SELECT 1eDELETE FROM t}를 한 낱말로 보아 읽기 전용 SQL Server
 *   연결과 쓰기 허용 시간 밖에서 실행했다 (작업 1129, docs/chromite/swing-sql-exec-safety.md "수에 붙여 쓴 문장")
 * - 2026-12-28 루틴 밖의 복합문(MariaDB)은 그 안의 문장도 판단({@link #addCompoundStatements}): 파서가 이제 한 문장으로 보낸다
 *   (작업 978, docs/chromite/swing-query-commands.md "본문 안의 END IF와 MariaDB의 단독 복합문")
 */
public final class SQLReadOnlyCheck {

    // SQLite's trigger body is not quoted and the script parser splits it: a definition is one statement
    private static final Pattern TRIGGER_DEFINITION = Pattern.compile(
        "\\s*CREATE\\s+(TEMP\\s+|TEMPORARY\\s+)?TRIGGER\\s", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    // The first words of a statement that grants or takes away permissions: no parser of the product reads REVOKE or DENY
    private static final String[] PERMISSION_WORDS = {"GRANT", "REVOKE", "DENY"}; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // First words that only start statements changing data, objects or settings of the database or server, for statements the
    // parser gave no type (isWritingHead). The judgement runs for every dialect the product ships, not only the five tested
    // ones: a word is here only when no shipped dialect starts a reading or session statement with it (checked against the
    // vendors' statement lists). A word that starts a session statement elsewhere is a two-word rule in isWritingHead
    // (ADD: Hive and Spark ADD JAR; INSTALL: DuckDB extensions; ASSOCIATE: DB2 ASSOCIATE LOCATORS)
    private static final Set<String> WRITING_WORDS = Set.of(
        "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "REPLACE", "TRUNCATE", "RENAME", "CREATE", "DROP", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$
        "VACUUM", "CLUSTER", "REINDEX", "OPTIMIZE", "FLASHBACK", "PURGE", "AUDIT", "NOAUDIT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "CHECKPOINT", "KILL", "SHUTDOWN", "RESTART", "RECONFIGURE", "BINLOG", "CHANGE", "CLONE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "IMPORT", "REPAIR", "REASSIGN", "NOTIFY", "WRITETEXT", "UPDATETEXT", "SEND", "RECEIVE", "ADMINISTER", "DISASSOCIATE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$

    // The words after INSTALL or UNINSTALL of MySQL and MariaDB (a server plugin or component); DuckDB INSTALL name only
    // downloads an extension into the user's extension folder
    private static final Set<String> SERVER_EXTENSION_WORDS = Set.of("PLUGIN", "COMPONENT", "SONAME"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // The words after ADD of SQL Server ADD [COUNTER] SIGNATURE; Hive and Spark ADD JAR, FILE, ARCHIVE add a session resource
    private static final Set<String> SIGNATURE_WORDS = Set.of("SIGNATURE", "COUNTER"); //$NON-NLS-1$ //$NON-NLS-2$

    // T-SQL words that start a statement changing data, objects, settings or permissions (isWritingHead, startsWithPermissionWord)
    // and that T-SQL reserves, so no unquoted name or alias can be one of them: at the top level after the first word, also
    // inside blocks and conditions, they start a statement (hasWritingNextStatement). DISABLE and ENABLE are not reserved, but
    // they count only before the reserved TRIGGER; SEND, RECEIVE, MOVE and END only in the Service Broker forms that no
    // alias can be followed by (isServiceBrokerStatement). SELECT counts only with an INTO clause (selectIntoTarget).
    // UPDATE STATISTICS, RESTORE HEADERONLY and reading DBCC sub-commands start there too but are not changes
    private static final Set<String> TSQL_WRITING_HEADS = Set.of(
        "INSERT", "UPDATE", "DELETE", "MERGE", "TRUNCATE", "CREATE", "DROP", "ALTER", "BULK", "SET", "DISABLE", "ENABLE", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "GRANT", "REVOKE", "DENY", "BACKUP", "RESTORE", "RECONFIGURE", "SHUTDOWN", "KILL", "CHECKPOINT", "DBCC", "WRITETEXT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "UPDATETEXT", "ADD", "SELECT", "SEND", "RECEIVE", "MOVE", "END"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$

    // T-SQL statements that write rows; one of them right after an opening parenthesis is a statement too (SQL Server reads
    // INSERT … SELECT … FROM (DELETE … OUTPUT …) AS d, hasWritingNextHead)
    private static final Set<String> TSQL_ROW_WRITING_HEADS = Set.of("INSERT", "UPDATE", "DELETE", "MERGE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    // Reserved T-SQL words after which a name refers to a table instead of defining an alias or a CTE
    // (isTableReferencePosition; SQL Server 2022 refuses each of them as a table name)
    private static final Set<String> TSQL_TABLE_REFERENCE_WORDS = Set.of(
        "FROM", "JOIN", "UPDATE", "DELETE", "INSERT", "INTO", "MERGE", "TABLE", "EXISTS", "ON", "STATISTICS", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "IDENTITY_INSERT"); //$NON-NLS-1$

    // SQL Server reads a local temporary table also with a database and a schema before it (it ignores them) and refuses
    // more parts (sessionLocalNameEnd)
    private static final int MAX_SESSION_LOCAL_NAME_PARTS = 3;

    // T-SQL words that end the select list of a SELECT, where its INTO clause stands (selectIntoTarget); the next SELECT is
    // another statement or a branch of a UNION and is judged by itself
    private static final Set<String> TSQL_SELECT_LIST_END_WORDS = Set.of(
        "FROM", "WHERE", "GROUP", "HAVING", "ORDER", "UNION", "EXCEPT", "INTERSECT", "OPTION", "FOR", "SELECT"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$

    // SQL Server DBCC sub-commands that only read or check (DBCC HELP('?') of SQL Server 2022 lists the documented ones):
    // the only ones sent on a read-only connection (isWritingDbcc). Unknown and undocumented sub-commands are refused
    private static final Set<String> READING_DBCC = Set.of(
        "CHECKALLOC", "CHECKCATALOG", "CHECKCONSTRAINTS", "CHECKDB", "CHECKFILEGROUP", "CHECKIDENT", "CHECKTABLE", "HELP", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "INPUTBUFFER", "OPENTRAN", "OUTPUTBUFFER", "PROCCACHE", "SHOW_STATISTICS", "SHOWCONTIG", "SQLPERF", "TRACESTATUS", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        "USEROPTIONS"); //$NON-NLS-1$

    // DBCC arguments that make a check repair (SQL Server REPAIR_*, Sybase FIX) or a statistics read clear (SQLPERF … CLEAR)
    private static final Set<String> CHANGING_DBCC_ARGUMENTS = Set.of(
        "REPAIR_ALLOW_DATA_LOSS", "REPAIR_FAST", "REPAIR_REBUILD", "FIX", "FIX_SPACEBITS", "CLEAR"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    // The words after RESET that make it a server statement of MySQL and MariaDB (RESET MASTER, RESET REPLICA, RESET QUERY CACHE,
    // RESET BINARY LOGS AND GTIDS, RESET PERSIST); PostgreSQL RESET of a session setting is followed by the setting's name
    private static final Set<String> SERVER_RESET_WORDS = Set.of(
        "MASTER", "SLAVE", "REPLICA", "QUERY", "BINARY", "PERSIST"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    // The words after START or STOP that make it a replication statement (MySQL, MariaDB), not START TRANSACTION
    private static final Set<String> REPLICATION_WORDS = Set.of("SLAVE", "REPLICA", "GROUP_REPLICATION", "ALL"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    // The words after BACKUP that make it a lock of MariaDB (BACKUP STAGE, BACKUP LOCK, BACKUP UNLOCK); any other BACKUP writes a backup
    private static final Set<String> BACKUP_LOCK_WORDS = Set.of("STAGE", "LOCK", "UNLOCK"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // SQL Server RESTORE forms that only read a backup's description (with LOADHISTORY, VERIFYONLY writes the backup history)
    private static final Set<String> READING_RESTORE_WORDS = Set.of("HEADERONLY", "FILELISTONLY", "LABELONLY", "VERIFYONLY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    // The words after COMMIT or ROLLBACK that end a prepared or in-doubt transaction of any session (PostgreSQL PREPARED,
    // Oracle FORCE), not the session's own
    private static final Set<String> FOREIGN_TRANSACTION_END_WORDS = Set.of("PREPARED", "FORCE"); //$NON-NLS-1$ //$NON-NLS-2$

    // MySQL and MariaDB XA statements that prepare, commit or roll back a transaction branch, which may be another session's
    private static final Set<String> XA_ENDING_WORDS = Set.of("PREPARE", "COMMIT", "ROLLBACK"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // MySQL and MariaDB scopes of SET that change the server's settings instead of the session's (also as @@global.name)
    private static final Set<String> SERVER_SET_SCOPES = Set.of("GLOBAL", "PERSIST", "PERSIST_ONLY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // Options between EXPLAIN (MySQL DESCRIBE, DESC) or ANALYZE and the statement they apply to
    private static final Set<String> EXPLAIN_OPTION_WORDS = Set.of(
        "ANALYZE", "ANALYSE", "VERBOSE", "EXTENDED", "PARTITIONS", "FORMAT", "SKIP_LOCKED", "NO_WRITE_TO_BINLOG", "LOCAL"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$

    // The statements MariaDB ANALYZE runs (it reports their execution); after PostgreSQL, MySQL and Oracle ANALYZE comes a table
    private static final Set<String> ANALYZED_STATEMENT_WORDS = Set.of("INSERT", "UPDATE", "DELETE", "REPLACE", "WITH"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    // The values of an EXPLAIN option that turn it off (PostgreSQL EXPLAIN (ANALYZE false))
    private static final Set<String> OFF_VALUES = Set.of("FALSE", "OFF", "0"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$


    // The option of SQL Server RESTORE VERIFYONLY that writes the backup history
    private static final Set<String> LOAD_HISTORY = Set.of("LOADHISTORY"); //$NON-NLS-1$

    // The words that give the direction of a PostgreSQL COPY
    private static final Set<String> COPY_DIRECTIONS = Set.of("FROM", "TO"); //$NON-NLS-1$ //$NON-NLS-2$

    // The word of MariaDB SET STATEMENT … FOR that ends the settings and starts the statement they apply to; in MySQL
    // SET RESOURCE GROUP … FOR it names the other threads the group is given to, in CHECK TABLE … FOR UPGRADE it starts the option
    private static final Set<String> SET_STATEMENT_TARGET = Set.of("FOR"); //$NON-NLS-1$

    // WITH inside a CTE body inside a WITH ...: deeper texts are not judged (each level is one more pass over the text)
    private static final int MAX_WITH_NESTING = 8;

    // The session settings that keep transactions read-only: PostgreSQL default_transaction_read_only and
    // transaction_read_only, MySQL and MariaDB transaction_read_only and its old name tx_read_only (isReadWriteSwitch)
    private static final Set<String> READ_ONLY_SETTINGS = Set.of(
        "DEFAULT_TRANSACTION_READ_ONLY", "TRANSACTION_READ_ONLY", "TX_READ_ONLY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // Values of those settings that keep read-only; any other value (OFF, 0, FALSE, DEFAULT, a variable) may lift it
    private static final Set<String> READ_ONLY_VALUES = Set.of("ON", "TRUE", "YES", "1"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    // The built-in functions that advance or set a sequence (PostgreSQL, MariaDB; advancesSequence); currval and lastval read
    private static final Set<String> SEQUENCE_CHANGING_FUNCTIONS = Set.of("NEXTVAL", "SETVAL"); //$NON-NLS-1$ //$NON-NLS-2$

    // The pseudo-columns of a sequence (Oracle, MariaDB in Oracle mode): name.NEXTVAL advances it, name.CURRVAL reads it
    private static final String NEXT_VALUE_PSEUDO_COLUMN = "NEXTVAL"; //$NON-NLS-1$
    private static final String CURRENT_VALUE_PSEUDO_COLUMN = "CURRVAL"; //$NON-NLS-1$

    // The schema of PostgreSQL's built-in functions; a nextval or setval qualified by any other schema is a user function
    private static final String BUILT_IN_FUNCTION_SCHEMA = "PG_CATALOG"; //$NON-NLS-1$

    // PostgreSQL built-in functions that end or cancel another session or do what a refused command does (callsServerFunction,
    // user decision 2026-12-14). The PostgreSQL family is the dialects that list one of them among their functions
    private static final Set<String> POSTGRESQL_SERVER_FUNCTIONS = Set.of(
        // KILL: end another session, or cancel its statement
        "PG_TERMINATE_BACKEND", "PG_CANCEL_BACKEND", //$NON-NLS-1$ //$NON-NLS-2$
        // the server's settings and log files (RECONFIGURE, SET GLOBAL, FLUSH LOGS)
        "PG_RELOAD_CONF", "PG_ROTATE_LOGFILE", //$NON-NLS-1$ //$NON-NLS-2$
        // WAL and backup control (FLUSH, BACKUP)
        "PG_SWITCH_WAL", "PG_CREATE_RESTORE_POINT", "PG_BACKUP_START", "PG_BACKUP_STOP", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        // promotion, recovery and replication slots and origins (the replication commands)
        "PG_PROMOTE", "PG_WAL_REPLAY_PAUSE", "PG_WAL_REPLAY_RESUME", "PG_CREATE_PHYSICAL_REPLICATION_SLOT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        "PG_CREATE_LOGICAL_REPLICATION_SLOT", "PG_DROP_REPLICATION_SLOT", "PG_COPY_PHYSICAL_REPLICATION_SLOT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        "PG_COPY_LOGICAL_REPLICATION_SLOT", "PG_LOGICAL_SLOT_GET_CHANGES", "PG_LOGICAL_SLOT_GET_BINARY_CHANGES", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        "PG_REPLICATION_SLOT_ADVANCE", "PG_SYNC_REPLICATION_SLOTS", "PG_REPLICATION_ORIGIN_CREATE", "PG_REPLICATION_ORIGIN_DROP", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        "PG_REPLICATION_ORIGIN_ADVANCE", //$NON-NLS-1$
        // NOTIFY
        "PG_NOTIFY", //$NON-NLS-1$
        // the index maintenance of VACUUM (VACUUM, REINDEX)
        "BRIN_SUMMARIZE_NEW_VALUES", "BRIN_SUMMARIZE_RANGE", "BRIN_DESUMMARIZE_RANGE", "GIN_CLEAN_PENDING_LIST", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        // CREATE COLLATION
        "PG_IMPORT_SYSTEM_COLLATIONS"); //$NON-NLS-1$

    // MySQL functions of the server itself (loadable functions it registers, performance_schema.user_defined_functions) that
    // do what a refused command does (callsServerFunction); the MySQL family is the dialects with executable comments
    private static final Set<String> MYSQL_SERVER_FUNCTIONS = Set.of(
        // CHANGE REPLICATION SOURCE: the sources of a replication channel
        "ASYNCHRONOUS_CONNECTION_FAILOVER_ADD_SOURCE", "ASYNCHRONOUS_CONNECTION_FAILOVER_DELETE_SOURCE", //$NON-NLS-1$ //$NON-NLS-2$
        "ASYNCHRONOUS_CONNECTION_FAILOVER_ADD_MANAGED", "ASYNCHRONOUS_CONNECTION_FAILOVER_DELETE_MANAGED", //$NON-NLS-1$ //$NON-NLS-2$
        "ASYNCHRONOUS_CONNECTION_FAILOVER_RESET", //$NON-NLS-1$
        // BACKUP: redo log archiving for a backup
        "INNODB_REDO_LOG_ARCHIVE_START", "INNODB_REDO_LOG_ARCHIVE_STOP", //$NON-NLS-1$ //$NON-NLS-2$
        // SET GLOBAL innodb_open_files, which SET refuses
        "INNODB_SET_OPEN_FILES_LIMIT"); //$NON-NLS-1$

    // The heads that show a plan and run the statement after them only with ANALYZE (getExplainedStatementStart). ANALYZE
    // itself is not one: MariaDB ANALYZE runs any statement after it, and after the other servers' ANALYZE comes a table
    private static final Set<String> EXPLAIN_WORDS = Set.of("EXPLAIN", "DESCRIBE", "DESC"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    // The text of the token of a string (getCodeTokens): it separates the words around it and is no name
    static final String STRING_TOKEN_TEXT = "'"; //$NON-NLS-1$

    // The words after which a FROM list's tables and aliases stand, and the words that end the list (getTablePositionNames).
    // OF (Oracle AS OF, T-SQL FOR SYSTEM_TIME AS OF) and VERSIONS start an expression of the table, not another table
    private static final Set<String> TABLE_LIST_START_WORDS = Set.of("FROM", "JOIN", "APPLY"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final Set<String> TABLE_LIST_END_WORDS = Set.of(
        "WHERE", "GROUP", "ORDER", "HAVING", "UNION", "INTERSECT", "EXCEPT", "MINUS", "CONNECT", "START", "WINDOW", "LIMIT", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "OFFSET", "FETCH", "FOR", "ON", "SELECT", "SET", "VALUES", "RETURNING", "QUALIFY", "MODEL", "OPTION", "INTO", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$
        "OF", "VERSIONS"); //$NON-NLS-1$ //$NON-NLS-2$
    // The words that stand between the tables of a FROM list (joins, table options): never a table or an alias there. Not
    // counting one only refuses more: a table of such a name would make its NEXTVAL column refused
    private static final Set<String> TABLE_LIST_KEYWORDS = Set.of(
        "AS", "LEFT", "RIGHT", "FULL", "INNER", "OUTER", "CROSS", "NATURAL", "LATERAL", "ONLY", "SAMPLE", "BLOCK", "SEED", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$ //$NON-NLS-12$ //$NON-NLS-13$
        "TABLESAMPLE", "REPEATABLE", "PARTITION", "USE", "FORCE", "IGNORE", "INDEX", "KEY", "STRAIGHT_JOIN", "TABLE", "WITH", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
        "ORDINALITY", "PIVOT", "UNPIVOT"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // The words that start a query: a parenthesis level that starts with one of them (or with another parenthesis of such a
    // level) holds a query, where FROM opens a table list
    private static final Set<String> QUERY_START_WORDS = Set.of("SELECT", "WITH"); //$NON-NLS-1$ //$NON-NLS-2$

    // In a text whose block has no end (addOpenBlockStatements): the words a statement may follow without a separator, and the
    // heads that go on to the next such word. In any other statement such a word belongs to it (CASE … THEN, MERGE … THEN)
    private static final Set<String> BEFORE_BLOCK_STATEMENT = Set.of(
        "BEGIN", "DECLARE", "ATOMIC", "TRY", "CATCH", "EXCEPTION", "THEN", "ELSE", "LOOP", "DO", "REPEAT"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$ //$NON-NLS-10$ //$NON-NLS-11$
    private static final Set<String> BLOCK_CONDITION_HEADS = Set.of(
        "IF", "ELSIF", "ELSEIF", "WHILE", "FOR", "WHEN", "CASE"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$

    /**
     * A statement and its offset in the text the elements were split from.
     *
     * @param inner whether it stands in a block of the statement before it ({@link SQLQuery#isCompound}), which may not run it
     */
    public record Statement(@NotNull SQLQuery query, int offset, boolean inner) {
        Statement(@NotNull SQLQuery query, int offset) {
            this(query, offset, false);
        }
    }

    /**
     * One token of code ({@link #getCodeTokens}), the reading {@link #advancesSequence}, {@link #callsServerFunction} and
     * {@link #getBlockStatements} share: a name (a word, or the content of a quoted name with {@code quoted}), or one other
     * character. A string is one token with the text {@link #STRING_TOKEN_TEXT} that is no name; comments and spaces are no
     * tokens. {@code start} and {@code end} are its place in the text, quotes included, so a block's statements are cut from
     * the text as written.
     */
    record CodeToken(@NotNull String text, boolean name, boolean quoted, int start, int end) {
    }

    /**
     * A statement of a block ({@link #getBlockStatements}) and its place in the text of the block. The text of a query is
     * without its INTO clause.
     */
    record BlockStatement(@NotNull String text, int start, int end) {
    }

    private SQLReadOnlyCheck() {
    }

    /**
     * The text that refuses statements changing data or objects on a read-only connection, the same on every path
     * ({@link #getRefusal}, bootstrap queries; the messages package of this bundle is not exported). Says so when the
     * connection is read-only because the company policy can't be read.
     */
    @NotNull
    public static String getRefusedMessage() {
        String unusablePolicy = DBPCompanyPolicy.getCurrent().getUnusableText();
        return unusablePolicy != null ? unusablePolicy : ModelSQLMessages.model_sql_exec_read_only_refused;
    }

    /**
     * The text that refuses statements switching the session to read-write ({@link #hasReadWriteSwitch}) on a read-only
     * connection, on every path ({@link #getRefusal}, bootstrap queries): they change no data, so the text of
     * {@link #getRefusedMessage} does not fit them.
     */
    @NotNull
    public static String getReadWriteSwitchRefusedMessage() {
        return ModelSQLMessages.model_sql_exec_read_only_switch_refused;
    }

    /**
     * The syntax manager the checks need, initialized with the connection's dialect and settings.
     */
    @NotNull
    public static SQLSyntaxManager createSyntaxManager(@NotNull DBPDataSource dataSource) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dataSource.getSQLDialect(), dataSource.getContainer().getPreferenceStore());
        return syntaxManager;
    }

    /**
     * Whether one of the statements of the elements changes data or database objects ({@link #isWriting}). Batches are
     * split into their statements first ({@link #getStatements}).
     */
    public static boolean hasWritingStatement(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        for (Statement statement : getStatements(dataSource, syntaxManager, elements)) {
            if (isWriting(dataSource, syntaxManager, statement.query())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether one of the statements of the elements switches the session or its transactions to read-write
     * ({@link #isReadWriteSwitch}), also inside a comment the server runs ({@link SQLUtils#getExecutedText}) and inside a PL/SQL
     * anonymous block ({@link #getBlockStatements}). Batches are split into their statements first ({@link #getStatements}).
     */
    public static boolean hasReadWriteSwitch(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        for (Statement statement : getStatements(dataSource, syntaxManager, elements)) {
            String text = SQLUtils.getExecutedText(dataSource.getSQLDialect(), statement.query().getText());
            if (isReadWriteSwitch(text, dataSource.getSQLDialect().getStatementPrefixLength(text))) {
                return true;
            }
            for (BlockStatement blockStatement : getBlockStatements(dataSource, syntaxManager, text)) {
                if (isReadWriteSwitch(blockStatement.text(), 0)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the connection refuses statements that write now: it is read-only, or it is outside the write hours of its type.
     * Only then the callers ask for the refusal, which parses the text.
     */
    public static boolean isRefusing(@NotNull DBPDataSourceContainer connection) {
        return connection.isConnectionReadOnly() || DBPWriteHours.getClosed(connection) != null;
    }

    /**
     * Whether one of the statements of the elements is refused outside the write hours: it writes ({@link #isWriting}) and
     * does more than end or steer the transaction or the session ({@link SQLSessionStatementCheck}), so that no transaction
     * stays open because the hours ended.
     */
    public static boolean isRefusedOutsideWriteHours(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        for (Statement statement : getStatements(dataSource, syntaxManager, elements)) {
            if (isWriting(dataSource, syntaxManager, statement.query())
                && !SQLSessionStatementCheck.isSessionOnly(dataSource, syntaxManager, statement.query())
            ) {
                return true;
            }
        }
        return false;
    }

    /**
     * The refusal of the elements on a connection that refuses writes ({@link #isRefusing}), the one judgement of every path
     * that sends SQL the user wrote. On a read-only connection the text of {@link #getRefusedMessage} when one of their
     * statements changes data or database objects ({@link #hasWritingStatement}), else the text of
     * {@link #getReadWriteSwitchRefusedMessage} when one switches the session or its transactions to read-write
     * ({@link #hasReadWriteSwitch}), else null. The switch is not part of {@link #isWriting}: it changes nothing by itself,
     * and its refusal says what it is. On another connection outside its write hours, the text of
     * {@link DBPWriteHours#getRefusal} when one of the statements is refused then ({@link #isRefusedOutsideWriteHours}),
     * else null. Where the company policy makes the connection read-only, its text
     * ({@link DBPCompanyPolicy#getReadOnlyRefusal}) stands for both read-only texts.
     */
    @Nullable
    public static String getRefusal(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        if (!dataSource.getContainer().isConnectionReadOnly()) {
            String hoursRefusal = DBPWriteHours.getRefusal(dataSource.getContainer());
            return hoursRefusal != null && isRefusedOutsideWriteHours(dataSource, syntaxManager, elements) ? hoursRefusal : null;
        }
        boolean writing = hasWritingStatement(dataSource, syntaxManager, elements);
        if (!writing && !hasReadWriteSwitch(dataSource, syntaxManager, elements)) {
            return null;
        }
        String policyRefusal = DBPCompanyPolicy.getReadOnlyRefusal(dataSource.getContainer());
        return policyRefusal != null ? policyRefusal : writing ? getRefusedMessage() : getReadWriteSwitchRefusedMessage();
    }

    /**
     * Whether the statement starting at {@code from} lifts the read-only state the driver's {@code setReadOnly} gave the
     * session (PostgreSQL {@code default_transaction_read_only}, MySQL and MariaDB {@code transaction_read_only}) or starts
     * a read-write transaction. These are session settings, not changes, so {@link #isWriting} lets them through; after them
     * the server no longer refuses what the check cannot judge (procedure calls, blocks):
     * <ul>
     *     <li>SET, START or BEGIN with the words READ WRITE: PostgreSQL {@code SET SESSION CHARACTERISTICS AS TRANSACTION
     *     READ WRITE}, {@code BEGIN/START TRANSACTION … READ WRITE}, MySQL and MariaDB {@code SET [SESSION] TRANSACTION …
     *     READ WRITE} (without SESSION it is the next transaction, which then writes), {@code START TRANSACTION READ WRITE},
     *     Oracle {@code SET TRANSACTION READ WRITE};</li>
     *     <li>SET giving a read-only setting ({@link #READ_ONLY_SETTINGS}, also as {@code @@session.…}, in a list or in
     *     MariaDB {@code SET STATEMENT … FOR}) a value that does not keep it ({@link #READ_ONLY_VALUES}); DEFAULT is the
     *     server's default, read-write. The statement after {@code SET STATEMENT … FOR} needs no scan of its own: its words
     *     follow the head SET, so a switch there ({@code … FOR SET SESSION TRANSACTION READ WRITE}) is found by this one;</li>
     *     <li>PostgreSQL RESET of a read-only setting, RESET ALL and DISCARD ALL, which return the session to the server's
     *     default;</li>
     *     <li>PostgreSQL {@code set_config} of a read-only setting with such a value, anywhere in the statement (it is a
     *     function, called from SELECT).</li>
     * </ul>
     * A value that is not a literal (a variable, an expression) counts as lifting: it cannot be judged here.
     */
    private static boolean isReadWriteSwitch(@NotNull String text, int from) {
        int start = skipSpaceAndComments(text, from);
        int end = wordEnd(text, start);
        String head = text.substring(start, end).toUpperCase(Locale.ENGLISH);
        if (head.equals("RESET")) { //$NON-NLS-1$
            String next = nextWord(text, end);
            return next.equals("ALL") || READ_ONLY_SETTINGS.contains(next); //$NON-NLS-1$
        }
        if (head.equals("DISCARD")) { //$NON-NLS-1$
            return nextWord(text, end).equals("ALL"); //$NON-NLS-1$
        }
        boolean set = head.equals("SET"); //$NON-NLS-1$
        boolean transactionHead = set || head.equals("START") || head.equals("BEGIN"); //$NON-NLS-1$ //$NON-NLS-2$
        String previous = ""; //$NON-NLS-1$
        int i = end;
        int length = text.length();
        while (i < length) {
            i = skipSpaceAndComments(text, i);
            if (i >= length) {
                break;
            }
            char c = text.charAt(i);
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(text, i);
                previous = ""; //$NON-NLS-1$
            } else if (isWordStart(c)) {
                int after = wordEnd(text, i);
                String word = text.substring(i, after).toUpperCase(Locale.ENGLISH);
                // MySQL and MariaDB name a system variable also as @@name (a single @ is a user variable)
                String setting = word.startsWith("@@") ? word.substring(2) : word; //$NON-NLS-1$
                if (transactionHead && previous.equals("READ") && word.equals("WRITE") //$NON-NLS-1$ //$NON-NLS-2$
                    || set && READ_ONLY_SETTINGS.contains(setting) && liftsReadOnly(assignedValue(text, after))
                    || word.equals("SET_CONFIG") && liftsReadOnly(setConfigValue(text, after))) { //$NON-NLS-1$
                    return true;
                }
                previous = word;
                i = after;
            } else {
                previous = ""; //$NON-NLS-1$
                i++;
            }
        }
        return false;
    }

    // null: no value is given there (the name is not assigned)
    private static boolean liftsReadOnly(@Nullable String value) {
        return value != null && !READ_ONLY_VALUES.contains(value);
    }

    /**
     * The value assigned after a setting name ending at {@code from}: {@code = value}, {@code := value} or {@code TO value}
     * (upper case, {@link #valueAt}); null when no assignment follows.
     */
    @Nullable
    private static String assignedValue(@NotNull String text, int from) {
        int i = skipSpaceAndComments(text, from);
        if (text.startsWith("=", i)) { //$NON-NLS-1$
            return valueAt(text, i + 1);
        }
        if (text.startsWith(":=", i)) { //$NON-NLS-1$
            return valueAt(text, i + 2);
        }
        if (nextWord(text, i).equals("TO")) { //$NON-NLS-1$
            return valueAt(text, wordEnd(text, i));
        }
        return null;
    }

    /**
     * The value of {@code set_config('name', value, …)} after the function name ending at {@code from} when the name is a
     * read-only setting ({@link #READ_ONLY_SETTINGS}); null otherwise.
     */
    @Nullable
    private static String setConfigValue(@NotNull String text, int from) {
        int i = skipSpaceAndComments(text, from);
        if (!text.startsWith("(", i)) { //$NON-NLS-1$
            return null;
        }
        i = skipSpaceAndComments(text, i + 1);
        if (!text.startsWith("'", i)) { //$NON-NLS-1$
            return null;
        }
        int nameEnd = quotedEnd(text, i);
        if (!READ_ONLY_SETTINGS.contains(text.substring(i + 1, Math.max(i + 1, nameEnd - 1)).trim().toUpperCase(Locale.ENGLISH))) {
            return null;
        }
        i = skipSpaceAndComments(text, nameEnd);
        return text.startsWith(",", i) ? valueAt(text, i + 1) : null; //$NON-NLS-1$
    }

    /**
     * The value starting at {@code from} (after spaces and comments), upper case: the content of a quoted string, or a run of
     * letters, digits and {@code _ $ # @} (a word, a number, a variable). Empty when neither starts there.
     */
    @NotNull
    private static String valueAt(@NotNull String text, int from) {
        int start = skipSpaceAndComments(text, from);
        if (start < text.length() && (text.charAt(start) == '\'' || text.charAt(start) == '"')) {
            int end = quotedEnd(text, start);
            return text.substring(start + 1, Math.max(start + 1, end - 1)).trim().toUpperCase(Locale.ENGLISH);
        }
        int end = start;
        while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end)) || "_$#@".indexOf(text.charAt(end)) >= 0)) { //$NON-NLS-1$
            end++;
        }
        return text.substring(start, end).toUpperCase(Locale.ENGLISH);
    }

    /**
     * A statement that changes data or database objects, as the SWT editor refused it on a read-only connection
     * ({@code SQLEditor.processQueries}): {@link SQLQuery#isMutatingStatement()} (INSERT, UPDATE, DELETE, MERGE, CREATE,
     * ALTER, DROP, SELECT … INTO, a data-changing WITH) or an object operation the LSM parser recognizes
     * ({@link SQLObjectOperationRecognizer#recognizeAll}: DDL JSQLParser cannot read, such as {@code ALTER PROCEDURE}),
     * TRUNCATE, DROP ({@link #isDrop}), GRANT, REVOKE and DENY ({@link #isPermissionStatement}), and statements the parser
     * gave no type whose head changes data, objects or settings of the database ({@link #isUntypedWriting}), in the
     * T-SQL family a statement written after the first one without a separator that does ({@link #hasWritingNextStatement}),
     * and the statement after MariaDB {@code SET STATEMENT … FOR} when it does ({@link #hasWritingSetStatementTarget}),
     * and a statement whose code advances or sets a sequence anywhere in it ({@link #advancesSequence}) or calls a built-in
     * function that ends or cancels another session or does what a refused command does ({@link #callsServerFunction}).
     * All of them judge the statement as the server runs it ({@link #getExecutedQuery}): the content of a comment the server
     * runs is statement text. In the T-SQL family the statements inside blocks and conditions count too, and a statement
     * that writes only objects of the session ({@link #writesOnlySessionLocal}) is not a change, wherever it stands, unless
     * it advances a sequence or calls such a function. In the PL/SQL family a statement inside an anonymous block counts as
     * it does outside ({@link #getBlockStatements}). Statements none of these classify (procedure calls, dynamic SQL, the
     * blocks of PostgreSQL {@code DO}, statements of other kinds) go to the server,
     * which then decides by the driver's read-only setting: what a called procedure does cannot be seen here.
     */
    public static boolean isWriting(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        SQLQuery executed = getExecutedQuery(dataSource, query);
        return isWritingFirstStatement(dataSource, syntaxManager, executed) || hasWritingNextStatement(dataSource, executed)
            || hasWritingSetStatementTarget(dataSource, syntaxManager, executed)
            || advancesSequence(dataSource, syntaxManager, executed.getText())
            || callsServerFunction(dataSource, syntaxManager, executed.getText())
            || hasWritingBlockStatement(dataSource, syntaxManager, executed.getText());
    }

    /**
     * Whether a statement inside the PL/SQL anonymous block of the text changes data or objects, judged by
     * {@link #isWriting} as the same statement outside a block (user decision 2026-12-14).
     */
    private static boolean hasWritingBlockStatement(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String text
    ) {
        for (BlockStatement statement : getBlockStatements(dataSource, syntaxManager, text)) {
            if (isWriting(dataSource, syntaxManager, new SQLQuery(dataSource, statement.text()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The SQL statements inside the text when it is an anonymous block of a PL/SQL-style dialect (Oracle, Altibase and the
     * dialects built on them), each cut from the text as written; empty otherwise. The script parser gives such a block as
     * one statement and JSQLParser gives it no type (or {@code Block}), so without this the statements in it were never
     * judged, and the server runs them all. The dialect is known by its inner block prefixes
     * ({@link SQLDialect#getInnerBlockPrefixes}): only these dialects open a subprogram's declarations with AS or IS, and in
     * them BEGIN and DECLARE always start a block, while in PostgreSQL, MySQL, MariaDB and SQLite BEGIN starts a transaction
     * and the statements after it are elements of their own. The text is a block when its first word is BEGIN or DECLARE, or
     * a label {@code <<name>>} stands before it.
     * <p>
     * The block is read as code ({@link #getCodeTokens}): strings, {@code q'[…]'}, comments and quoted names are no words.
     * Its structure is followed by the words PL/SQL gives it, never by a word that may also be a name:
     * <ul>
     *     <li>BEGIN, DECLARE, EXCEPTION, ELSE, LOOP and labels, after which a statement starts; END with IF, LOOP or CASE
     *     ends a statement of the block, END without them the block;</li>
     *     <li>IF, ELSIF, WHEN (CASE and exception handlers) up to their THEN, CASE up to its first WHEN, WHILE and FOR up
     *     to their LOOP: conditions and loop bounds, which hold expressions (a {@code SELECT} in a cursor loop's parenthesis
     *     only reads);</li>
     *     <li>in the declarations, the items up to their semicolon, and a local procedure or function, whose own
     *     declarations and block follow its AS or IS (a call specification, {@code AS LANGUAGE} or {@code AS EXTERNAL},
     *     has none);</li>
     *     <li>after FORALL, each word of the statement up to its semicolon may be where the bounds end and its INSERT,
     *     UPDATE, DELETE or MERGE starts.</li>
     * </ul>
     * Every other statement runs to its semicolon and is one SQL statement or PL/SQL statement. One whose first word is a
     * name followed by {@code :=}, a dot, a semicolon or a parenthesis that does not hold a query ({@link #opensQuery}) is an
     * assignment, a call or a collection method ({@code merge := 1}, {@code p(delete => 1)}, {@code purge;},
     * {@code t.DELETE(1)}) and is not given out: PL/SQL reads no SQL statement there. A quoted first word is a name too.
     * {@code UPDATE (SELECT …) SET …} stays one. In a query ({@code SELECT} or {@code WITH} first) the INTO clause, the word
     * and its targets ({@link #getIntoTargetsEnd}), is left out, with FROM after it or without (Oracle runs a query without
     * FROM): in PL/SQL it names variables, which the query only fills ({@code SELECT … INTO v FROM t},
     * {@code SELECT SYSDATE INTO d} read), while outside PL/SQL JSQLParser takes its names for tables written. The rest of
     * the query is judged ({@code SELECT s.NEXTVAL INTO n} still advances a sequence). A statement in such a list holds no semicolon, so
     * the judgement of it does not read a block again.
     */
    @NotNull
    static List<BlockStatement> getBlockStatements(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String text
    ) {
        SQLDialect dialect = syntaxManager.getDialect();
        return dialect.getInnerBlockPrefixes() == null ? List.of()
            : readBlock(dataSource, syntaxManager, text, dialect.getStatementPrefixLength(text), false);
    }

    /**
     * The SQL statements of the body of a PostgreSQL {@code DO}, which PL/pgSQL builds like a PL/SQL block. Besides, ELSEIF is
     * ELSIF there, FOREACH is a loop, and a FOR runs over the rows a statement returns:
     * {@code FOR r IN DELETE FROM t RETURNING * LOOP}.
     */
    @NotNull
    static List<BlockStatement> getDoBlockStatements(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String body
    ) {
        return readBlock(dataSource, syntaxManager, body, 0, true);
    }

    @NotNull
    private static List<BlockStatement> readBlock(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull String text,
        int from,
        boolean plpgsql
    ) {
        int start = skipSpaceAndComments(text, from);
        String head = text.substring(start, wordEnd(text, start)).toUpperCase(Locale.ENGLISH);
        if (!head.equals("BEGIN") && !head.equals("DECLARE") && !text.startsWith("<<", start)) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return List.of();
        }
        List<CodeToken> tokens = getCodeTokens(dataSource, syntaxManager, text);
        List<BlockStatement> statements = new ArrayList<>();
        // Per open block or subprogram: whether its declarations are being read (true) or its statements (false)
        Deque<Boolean> sections = new ArrayDeque<>();
        int count = tokens.size();
        int k = 0;
        while (k < count) {
            CodeToken token = tokens.get(k);
            if (!sections.isEmpty() && sections.peek()) {
                if (isKeyword(token, "BEGIN")) { //$NON-NLS-1$
                    sections.pop();
                    sections.push(false);
                    k++;
                } else if (isKeyword(token, "PROCEDURE") || isKeyword(token, "FUNCTION")) { //$NON-NLS-1$ //$NON-NLS-2$
                    // Its heading ends at a semicolon (a declaration only) or at AS / IS, after which its declarations follow
                    int heading = skipTo(tokens, k + 1, "IS", "AS"); //$NON-NLS-1$ //$NON-NLS-2$
                    if (heading < count && tokens.get(heading).name()
                        && !(heading + 1 < count && (isKeyword(tokens.get(heading + 1), "LANGUAGE") //$NON-NLS-1$
                            || isKeyword(tokens.get(heading + 1), "EXTERNAL")))) { //$NON-NLS-1$
                        sections.push(true);
                        k = heading + 1;
                    } else {
                        k = skipTo(tokens, heading, null) + 1;
                    }
                } else {
                    k = skipTo(tokens, k, null) + 1;
                }
                continue;
            }
            if (!token.name()) {
                // A label <<name>> is passed with its name; other characters here (the / after a block, an empty
                // statement's semicolon) start no statement
                boolean label = token.text().equals("<") && k + 1 < count && tokens.get(k + 1).text().equals("<"); //$NON-NLS-1$ //$NON-NLS-2$
                k += label ? 3 : 1;
                while (label && k < count && tokens.get(k).text().equals(">")) { //$NON-NLS-1$
                    k++;
                }
                continue;
            }
            if (token.quoted()) {
                // A quoted name is never a key word: an assignment or a call
                k = skipTo(tokens, k, null) + 1;
                continue;
            }
            String word = token.text().toUpperCase(Locale.ENGLISH);
            if (plpgsql) {
                word = word.equals("ELSEIF") ? "ELSIF" : word.equals("FOREACH") ? "WHILE" : word; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                int rows = word.equals("FOR") ? skipTo(tokens, k + 1, "IN", "LOOP") : count; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                if (rows + 1 < count && isKeyword(tokens.get(rows), "IN")) { //$NON-NLS-1$
                    addBlockStatement(text, tokens, rows + 1, skipTo(tokens, rows + 1, "LOOP"), statements); //$NON-NLS-1$
                }
            }
            switch (word) {
                case "BEGIN" -> { //$NON-NLS-1$
                    sections.push(false);
                    k++;
                }
                case "DECLARE" -> { //$NON-NLS-1$
                    sections.push(true);
                    k++;
                }
                case "EXCEPTION", "ELSE", "LOOP" -> k++; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                case "END" -> { //$NON-NLS-1$
                    boolean statementEnd = k + 1 < count && (isKeyword(tokens.get(k + 1), "IF") //$NON-NLS-1$
                        || isKeyword(tokens.get(k + 1), "LOOP") || isKeyword(tokens.get(k + 1), "CASE")); //$NON-NLS-1$ //$NON-NLS-2$
                    if (!statementEnd && !sections.isEmpty()) {
                        sections.pop();
                    }
                    k = skipTo(tokens, k + 1, null) + 1;
                }
                case "IF", "ELSIF", "WHEN" -> k = skipTo(tokens, k + 1, "THEN") + 1; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                case "CASE" -> k = skipTo(tokens, k + 1, "WHEN"); //$NON-NLS-1$ //$NON-NLS-2$
                case "WHILE", "FOR" -> k = skipTo(tokens, k + 1, "LOOP") + 1; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                case "FORALL" -> { //$NON-NLS-1$
                    int end = skipTo(tokens, k + 1, null);
                    int depth = 0;
                    for (int i = k + 1; i < end; i++) {
                        String part = tokens.get(i).text();
                        if (!tokens.get(i).name()) {
                            depth += part.equals("(") ? 1 : part.equals(")") ? -1 : 0; //$NON-NLS-1$ //$NON-NLS-2$
                        } else if (depth == 0) {
                            addBlockStatement(text, tokens, i, end, statements);
                        }
                    }
                    k = end + 1;
                }
                default -> {
                    int end = skipTo(tokens, k, null);
                    addBlockStatement(text, tokens, k, end, statements);
                    k = end + 1;
                }
            }
        }
        return statements;
    }

    /**
     * Adds the statement of the block from token {@code from} to the semicolon at {@code end} ({@link #getBlockStatements}),
     * unless its first word is a name PL/SQL reads as an assignment, a call or a collection method; a query without its
     * INTO clause.
     */
    private static void addBlockStatement(
        @NotNull String text,
        @NotNull List<CodeToken> tokens,
        int from,
        int end,
        @NotNull List<BlockStatement> statements
    ) {
        CodeToken first = tokens.get(from);
        if (!first.name() || first.quoted() || isDot(tokens, from - 1) || from + 1 >= end) {
            return;
        }
        CodeToken next = tokens.get(from + 1);
        if (!next.name() && (next.text().equals(":") || next.text().equals(".") //$NON-NLS-1$ //$NON-NLS-2$
            || next.text().equals("(") && !opensQuery(tokens, from + 1))) { //$NON-NLS-1$
            return;
        }
        int statementEnd = end < tokens.size() ? tokens.get(end).start() : text.length();
        String statement = text.substring(first.start(), statementEnd);
        String head = first.text().toUpperCase(Locale.ENGLISH);
        if (QUERY_START_WORDS.contains(head)) {
            // SELECT … [BULK COLLECT] INTO variables …: the INTO clause names variables of the block
            int depth = 0;
            for (int i = from + 1; i < end; i++) {
                CodeToken token = tokens.get(i);
                if (!token.name()) {
                    depth += token.text().equals("(") ? 1 : token.text().equals(")") ? -1 : 0; //$NON-NLS-1$ //$NON-NLS-2$
                } else if (depth == 0 && isKeyword(token, "INTO")) { //$NON-NLS-1$
                    int into = i >= 2 && isKeyword(tokens.get(i - 1), "COLLECT") && isKeyword(tokens.get(i - 2), "BULK") ? i - 2 : i; //$NON-NLS-1$ //$NON-NLS-2$
                    int listEnd = getIntoTargetsEnd(tokens, i + 1, end);
                    statement = text.substring(first.start(), tokens.get(into).start())
                        + text.substring(listEnd < end ? tokens.get(listEnd).start() : statementEnd, statementEnd);
                    break;
                }
            }
        }
        statements.add(new BlockStatement(statement, first.start(), statementEnd));
    }

    /**
     * The index of the first token after the targets of a PL/SQL INTO clause that start at {@code from}, or {@code end}
     * when they run to it. A target is a variable: a name with its fields and subscripts ({@code n}, {@code r.a},
     * {@code c(1)}, {@code c(i).a}) or a bind variable ({@code :x}); targets are separated by commas. After the last one
     * stands FROM, or in a query without FROM (Oracle 23ai and later) WHERE, GROUP BY, ORDER BY, a set operator, FETCH, or
     * the end of the statement.
     */
    private static int getIntoTargetsEnd(@NotNull List<CodeToken> tokens, int from, int end) {
        int i = from;
        while (i < end) {
            if (!tokens.get(i).name() && tokens.get(i).text().equals(":")) { //$NON-NLS-1$
                i++;
            }
            if (i >= end || !tokens.get(i).name()) {
                return i;
            }
            i++;
            while (i < end) {
                if (isDot(tokens, i) && i + 1 < end && tokens.get(i + 1).name()) {
                    i += 2;
                } else if (!tokens.get(i).name() && tokens.get(i).text().equals("(")) { //$NON-NLS-1$
                    int depth = 0;
                    do {
                        String part = tokens.get(i).name() ? "" : tokens.get(i).text(); //$NON-NLS-1$
                        depth += part.equals("(") ? 1 : part.equals(")") ? -1 : 0; //$NON-NLS-1$ //$NON-NLS-2$
                        i++;
                    } while (i < end && depth > 0);
                } else {
                    break;
                }
            }
            if (i < end && !tokens.get(i).name() && tokens.get(i).text().equals(",")) { //$NON-NLS-1$
                i++;
            } else {
                return i;
            }
        }
        return i;
    }

    /**
     * The index of the first token from {@code from} on that is the key word {@code word} or {@code otherWord} outside
     * parentheses and outside a CASE expression ({@code CASE … END}), or of the semicolon there that ends the statement
     * first; the number of tokens when there is neither. Without a word, the semicolon is looked for.
     */
    private static int skipTo(@NotNull List<CodeToken> tokens, int from, @Nullable String word, @Nullable String otherWord) {
        int depth = 0;
        int cases = 0;
        for (int i = from; i < tokens.size(); i++) {
            CodeToken token = tokens.get(i);
            if (!token.name()) {
                switch (token.text()) {
                    case "(" -> depth++; //$NON-NLS-1$
                    case ")" -> depth = Math.max(0, depth - 1); //$NON-NLS-1$
                    case ";" -> { //$NON-NLS-1$
                        if (depth == 0) {
                            return i;
                        }
                    }
                    default -> {
                    }
                }
            } else if (depth == 0 && !isDot(tokens, i - 1)) {
                if (cases == 0 && (word != null && isKeyword(token, word) || otherWord != null && isKeyword(token, otherWord))) {
                    return i;
                }
                if (isKeyword(token, "CASE")) { //$NON-NLS-1$
                    cases++;
                } else if (cases > 0 && isKeyword(token, "END")) { //$NON-NLS-1$
                    cases--;
                }
            }
        }
        return tokens.size();
    }

    private static int skipTo(@NotNull List<CodeToken> tokens, int from, @Nullable String word) {
        return skipTo(tokens, from, word, null);
    }

    /**
     * Whether the code of the statement calls a built-in function that ends or cancels another session, or that does what a
     * command this check refuses does (user decision 2026-12-14; {@link #POSTGRESQL_SERVER_FUNCTIONS},
     * {@link #MYSQL_SERVER_FUNCTIONS}): a {@code SELECT} that calls one changes what other sessions see, as KILL, NOTIFY,
     * CHECKPOINT-like WAL control, replication commands or SET GLOBAL do, and the servers run these functions in a read-only
     * transaction. Like {@link #advancesSequence} it is one reading of the whole statement's code ({@link #getCodeTokens}),
     * so it covers every place a call can stand, and EXPLAIN without ANALYZE runs nothing ({@link #explainsWithoutRunning}).
     * A name counts only where its server reads it as that built-in:
     * <ul>
     *     <li>PostgreSQL, in the dialects that list one of the names among their functions: a call, unqualified or qualified
     *     by {@link #BUILT_IN_FUNCTION_SCHEMA}, the name quoted only in lower case ({@link #isWord}). Another schema names a
     *     user function. An unqualified name is the built-in unless a schema before {@code pg_catalog} in the search path
     *     has a function of that name, which the text does not show: it is refused;</li>
     *     <li>MySQL, in the dialects with executable comments: an unqualified call, quoted or not, in any case (the server
     *     resolves {@code `name`(…)} to its loadable function too); a qualified name is a stored function. MariaDB has none
     *     of these functions and calls a stored function of such a name unqualified: it is refused, as the dialect does not
     *     tell the two servers apart.</li>
     * </ul>
     * Functions that only lock, write statistics or set the own session (advisory locks, {@code GET_LOCK},
     * {@code pg_stat_reset}, {@code set_config}, {@code LAST_INSERT_ID(expr)}) stay sent, and so do calls the text does not
     * show (procedures, user functions, dynamic SQL; user decision 2026-12-02).
     */
    private static boolean callsServerFunction(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull String text) {
        SQLDialect dialect = syntaxManager.getDialect();
        boolean mysql = dialect.getExecutableCommentPrefixes().length > 0;
        Set<String> functions = mysql ? MYSQL_SERVER_FUNCTIONS : POSTGRESQL_SERVER_FUNCTIONS;
        // Most statements name none of the functions and are not read further
        if (functions.stream().noneMatch(name -> containsIgnoreCase(text, name)) || !mysql && !listsAnyFunction(dialect, functions)
            || explainsWithoutRunning(dialect, text)) {
            return false;
        }
        DBPIdentifierCase unquotedCase = dialect.storesUnquotedCase();
        List<CodeToken> tokens = getCodeTokens(dataSource, syntaxManager, text);
        for (int k = 0; k + 1 < tokens.size(); k++) {
            CodeToken token = tokens.get(k);
            if (!token.name() || tokens.get(k + 1).name() || !tokens.get(k + 1).text().equals("(")) { //$NON-NLS-1$
                continue;
            }
            boolean qualified = isDot(tokens, k - 1);
            for (String function : functions) {
                if (mysql ? !qualified && token.text().equalsIgnoreCase(function)
                    : isWord(token, function, unquotedCase)
                        && (!qualified || k >= 2 && isWord(tokens.get(k - 2), BUILT_IN_FUNCTION_SCHEMA, unquotedCase))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean listsAnyFunction(@NotNull SQLDialect dialect, @NotNull Set<String> functions) {
        for (String listed : dialect.getFunctions()) {
            if (functions.contains(listed.toUpperCase(Locale.ENGLISH))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the statement is EXPLAIN (DESCRIBE, DESC) that only shows a plan and runs nothing (no ANALYZE,
     * {@link #getExplainedStatementStart}).
     */
    private static boolean explainsWithoutRunning(@NotNull SQLDialect dialect, @NotNull String text) {
        int start = skipSpaceAndComments(text, dialect.getStatementPrefixLength(text));
        int end = wordEnd(text, start);
        String head = text.substring(start, end).toUpperCase(Locale.ENGLISH);
        return EXPLAIN_WORDS.contains(head) && getExplainedStatementStart(text, head, end) < 0;
    }

    /**
     * Whether the code of the statement advances or sets a sequence (user decision 2026-12-11: that changes an object, which
     * every other session sees and no rollback undoes). The rule is one reading of the whole statement, so it covers every
     * place a form can stand: the select list, WHERE, a subquery, a CTE, VALUES, a window's ORDER BY, the statements after
     * the first one and inside T-SQL blocks and conditions, and a statement that otherwise writes only objects of the
     * session ({@code INSERT INTO #t SELECT NEXT VALUE FOR s}). The forms, each where its server reads it so:
     * <ul>
     *     <li>{@code NEXT VALUE FOR name} (SQL Server, MariaDB and the standard; PostgreSQL and Oracle refuse the words, so no
     *     reading of them is lost there);</li>
     *     <li>the functions {@code nextval(…)} and {@code setval(…)} ({@link #isSequenceFunction}: PostgreSQL, also
     *     {@code pg_catalog.}-qualified, MariaDB);</li>
     *     <li>the pseudo-column {@code name.NEXTVAL} ({@link #getPseudoColumnQualifier}: Oracle, MariaDB in Oracle mode),
     *     unless the name stands in a table position of the statement ({@link #getTablePositionNames}): then it is a table or
     *     a table alias and NEXTVAL its column (every one of the four servers reads {@code c.nextval … FROM t c} so). The
     *     name used as a column, a column alias, a schema, a function or a variable shows no table: Oracle then reads the
     *     sequence ({@code SELECT s.NEXTVAL AS s FROM dual} advances).</li>
     * </ul>
     * What is code is the dialect's own reading of the text ({@link #getCodeTokens}): strings, comments and quoted names as
     * the SQL editor and the script parser read them, Oracle {@code q'[…]'} and PostgreSQL {@code E'…'} and {@code $$…$$}
     * included. A quoted name counts as the function or pseudo-column only where it is the same name ({@link #isWord}).
     * EXPLAIN (DESCRIBE, DESC) without ANALYZE runs nothing and is not one ({@link #getExplainedStatementStart}); MariaDB
     * ANALYZE runs what follows it, and the other servers' ANALYZE is followed by a table, which holds no form. What the text
     * does not show stays sent (user decision 2026-12-02): procedure and user function calls, {@code EXEC('…')},
     * {@code sp_sequence_get_range}, a PostgreSQL {@code DO $$ … $$} body.
     */
    private static boolean advancesSequence(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull String text) {
        // Every form has NEXT (NEXTVAL) or SETVAL in it: most statements are not read further
        if (!containsIgnoreCase(text, "NEXT") && !containsIgnoreCase(text, "SETVAL")) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        SQLDialect dialect = syntaxManager.getDialect();
        if (explainsWithoutRunning(dialect, text)) {
            return false;
        }
        DBPIdentifierCase unquotedCase = dialect.storesUnquotedCase();
        List<CodeToken> tokens = getCodeTokens(dataSource, syntaxManager, text);
        Set<String> advancedPseudoColumnNames = new HashSet<>();
        for (int k = 0; k < tokens.size(); k++) {
            CodeToken token = tokens.get(k);
            if (!token.name()) {
                continue;
            }
            if (isNextValueFor(tokens, k) || isSequenceFunction(dialect, tokens, k, unquotedCase)) {
                return true;
            }
            if (NEXT_VALUE_PSEUDO_COLUMN.equals(getPseudoColumnQualifier(tokens, k, unquotedCase))) {
                advancedPseudoColumnNames.add(getComparedName(token, unquotedCase));
            }
        }
        advancedPseudoColumnNames.removeAll(getTablePositionNames(tokens, unquotedCase));
        return !advancedPseudoColumnNames.isEmpty();
    }

    /**
     * The names that stand in a table position of the statement (compared as {@link #getComparedName}): in a FROM list the
     * last part of a table name and the alias after a table or a derived table; a CTE is used there by its name too.
     * A FROM list starts after FROM, JOIN or APPLY only where a query stands: at the statement level, or in a parenthesis level
     * that holds a query ({@link #opensQuery}). The FROM inside a function call ({@code EXTRACT(YEAR FROM x)},
     * {@code TRIM(' ' FROM x)}, {@code SUBSTRING(x FROM 1)}) and of {@code IS [NOT] DISTINCT FROM} is followed by an
     * expression, not a table. The list ends at a word of {@link #TABLE_LIST_END_WORDS} or at the end of its parenthesis
     * level. Parts followed by a dot (schemas), function names (followed by a parenthesis) and the join and option words
     * ({@link #TABLE_LIST_KEYWORDS}) are not tables. The targets of UPDATE, DELETE, INSERT and MERGE are not looked for:
     * those statements are already changes.
     */
    @NotNull
    private static Set<String> getTablePositionNames(@NotNull List<CodeToken> tokens, @NotNull DBPIdentifierCase unquotedCase) {
        Set<String> names = new HashSet<>();
        // Per open parenthesis level: whether the level outside it was in a table list and held a query
        Deque<boolean[]> outerLevels = new ArrayDeque<>();
        boolean tableList = false;
        boolean query = true;
        for (int k = 0; k < tokens.size(); k++) {
            CodeToken token = tokens.get(k);
            if (!token.name()) {
                switch (token.text()) {
                    case "(" -> { //$NON-NLS-1$
                        outerLevels.push(new boolean[]{tableList, query});
                        tableList = false;
                        query = opensQuery(tokens, k);
                    }
                    case ")" -> { //$NON-NLS-1$
                        boolean[] outer = outerLevels.isEmpty() ? new boolean[]{false, true} : outerLevels.pop();
                        tableList = outer[0];
                        query = outer[1];
                    }
                    case ";" -> { //$NON-NLS-1$
                        outerLevels.clear();
                        tableList = false;
                        query = true;
                    }
                    default -> {
                    }
                }
                continue;
            }
            if (!token.quoted()) {
                String word = token.text().toUpperCase(Locale.ENGLISH);
                if (TABLE_LIST_START_WORDS.contains(word)) {
                    tableList = query && !(k >= 1 && isKeyword(tokens.get(k - 1), "DISTINCT")); //$NON-NLS-1$
                    continue;
                }
                if (TABLE_LIST_END_WORDS.contains(word)) {
                    tableList = false;
                    continue;
                }
                if (TABLE_LIST_KEYWORDS.contains(word)) {
                    continue;
                }
            }
            boolean call = k + 1 < tokens.size() && !tokens.get(k + 1).name() && tokens.get(k + 1).text().equals("("); //$NON-NLS-1$
            if (tableList && !isDot(tokens, k + 1) && !call) {
                names.add(getComparedName(token, unquotedCase));
            }
        }
        return names;
    }

    /**
     * Whether the parenthesis at token {@code k} opens a level that holds a query: the first token inside it, after any
     * further opening parentheses, is a word of {@link #QUERY_START_WORDS} ({@code (SELECT …)}, {@code ((SELECT …) UNION …)},
     * {@code (WITH …)}). A function's arguments and a column list start otherwise.
     */
    private static boolean opensQuery(@NotNull List<CodeToken> tokens, int k) {
        int i = k + 1;
        while (i < tokens.size() && !tokens.get(i).name() && tokens.get(i).text().equals("(")) { //$NON-NLS-1$
            i++;
        }
        return i < tokens.size() && tokens.get(i).name() && !tokens.get(i).quoted()
            && QUERY_START_WORDS.contains(tokens.get(i).text().toUpperCase(Locale.ENGLISH));
    }

    /**
     * A name as the server compares it: an unquoted name in the case the dialect stores it, a quoted one as written. Where
     * unquoted names keep their case, names are compared ignoring case.
     */
    @NotNull
    private static String getComparedName(@NotNull CodeToken token, @NotNull DBPIdentifierCase unquotedCase) {
        if (unquotedCase == DBPIdentifierCase.UPPER || unquotedCase == DBPIdentifierCase.LOWER) {
            if (token.quoted()) {
                return token.text();
            }
            return unquotedCase == DBPIdentifierCase.UPPER ? token.text().toUpperCase(Locale.ENGLISH) : token.text().toLowerCase(Locale.ENGLISH);
        }
        return token.text().toUpperCase(Locale.ENGLISH);
    }

    /**
     * Whether the unquoted words NEXT VALUE FOR and a name start at token {@code k}, not as the part of a qualified name.
     */
    private static boolean isNextValueFor(@NotNull List<CodeToken> tokens, int k) {
        return k + 3 < tokens.size() && isKeyword(tokens.get(k), "NEXT") && isKeyword(tokens.get(k + 1), "VALUE") //$NON-NLS-1$ //$NON-NLS-2$
            && isKeyword(tokens.get(k + 2), "FOR") && tokens.get(k + 3).name() && !isDot(tokens, k - 1); //$NON-NLS-1$
    }

    /**
     * Whether token {@code k} calls a built-in function that advances or sets a sequence ({@link #SEQUENCE_CHANGING_FUNCTIONS}
     * before an opening parenthesis), unqualified or qualified by {@link #BUILT_IN_FUNCTION_SCHEMA}: another qualifier names
     * a user function (PostgreSQL schema, MariaDB database). Only where the dialect reads the names as built-ins: the dialects
     * that list them among their functions (PostgreSQL and the dialects built on it), and the MySQL family, whose dialect
     * also serves MariaDB but lists only MySQL's functions; it is known by its executable comments
     * ({@link SQLDialect#getExecutableCommentPrefixes}), as {@link SQLUtils#getExecutedText} knows it. Oracle calls a user function
     * {@code setval}, and MySQL, which has no sequences, a stored function of either name: there the dialect lists neither
     * (Oracle), or the name stays a built-in of MariaDB (MySQL, refused).
     */
    private static boolean isSequenceFunction(
        @NotNull SQLDialect dialect,
        @NotNull List<CodeToken> tokens,
        int k,
        @NotNull DBPIdentifierCase unquotedCase
    ) {
        if (k + 1 >= tokens.size() || !tokens.get(k + 1).text().equals("(") || tokens.get(k + 1).name()) { //$NON-NLS-1$
            return false;
        }
        String function = null;
        for (String name : SEQUENCE_CHANGING_FUNCTIONS) {
            if (isWord(tokens.get(k), name, unquotedCase)) {
                function = name;
            }
        }
        if (function == null || isDot(tokens, k - 1) && !(k >= 2 && isWord(tokens.get(k - 2), BUILT_IN_FUNCTION_SCHEMA, unquotedCase))) {
            return false;
        }
        for (String listed : dialect.getFunctions()) {
            if (listed.equalsIgnoreCase(function)) {
                return true;
            }
        }
        return dialect.getExecutableCommentPrefixes().length > 0;
    }

    /**
     * The pseudo-column ({@link #NEXT_VALUE_PSEUDO_COLUMN} or {@link #CURRENT_VALUE_PSEUDO_COLUMN}) whose qualifier is the
     * name at token {@code k}: {@code name.NEXTVAL} as the last part of a name, not a function call. An Oracle database
     * link after it ({@code name.NEXTVAL@link}) is part of the word. Null when the name is not such a qualifier.
     */
    @Nullable
    private static String getPseudoColumnQualifier(@NotNull List<CodeToken> tokens, int k, @NotNull DBPIdentifierCase unquotedCase) {
        if (k + 2 >= tokens.size() || !isDot(tokens, k + 1) || isDot(tokens, k + 3)
            || k + 3 < tokens.size() && tokens.get(k + 3).text().equals("(") && !tokens.get(k + 3).name()) { //$NON-NLS-1$
            return null;
        }
        CodeToken column = tokens.get(k + 2);
        if (!column.quoted()) {
            // Oracle reads NEXTVAL@link as the pseudo-column of a sequence over a database link; @ is part of a word here
            int link = column.text().indexOf('@');
            column = link > 0 ? new CodeToken(column.text().substring(0, link), true, false, column.start(), column.start() + link) : column;
        }
        for (String pseudoColumn : List.of(NEXT_VALUE_PSEUDO_COLUMN, CURRENT_VALUE_PSEUDO_COLUMN)) {
            if (isWord(column, pseudoColumn, unquotedCase)) {
                return pseudoColumn;
            }
        }
        return null;
    }

    private static boolean isDot(@NotNull List<CodeToken> tokens, int k) {
        return k >= 0 && k < tokens.size() && !tokens.get(k).name() && tokens.get(k).text().equals("."); //$NON-NLS-1$
    }

    // A key word is never quoted
    private static boolean isKeyword(@NotNull CodeToken token, @NotNull String word) {
        return token.name() && !token.quoted() && token.text().equalsIgnoreCase(word);
    }

    /**
     * Whether the name token is the name {@code word} (upper case): unquoted in any case; quoted only where the dialect
     * stores unquoted names in one case and the quoted name is that form (PostgreSQL {@code "nextval"}, Oracle
     * {@code "NEXTVAL"}). Where unquoted names keep their case (SQL Server, MySQL, MariaDB) a quoted name is another name:
     * MariaDB calls {@code `nextval`(…)} as a stored function.
     */
    private static boolean isWord(@NotNull CodeToken token, @NotNull String word, @NotNull DBPIdentifierCase unquotedCase) {
        if (!token.name()) {
            return false;
        }
        if (!token.quoted()) {
            return token.text().equalsIgnoreCase(word);
        }
        return switch (unquotedCase) {
            case UPPER -> token.text().equals(word);
            case LOWER -> token.text().equals(word.toLowerCase(Locale.ENGLISH));
            default -> false;
        };
    }

    /**
     * The tokens of the code of the text ({@link CodeToken}). Which parts are strings, quoted names and comments is the
     * dialect's own reading, the partitioning the SQL editor and the script parser use ({@link SQLPartitionScanner}): the
     * string and quoted-name characters of the dialect ({@link SQLDialect#getStringQuoteStrings},
     * {@link SQLDialect#getIdentifierQuoteStrings}; {@code "…"} is a quoted name where the dialect names no other use) with
     * its escape character, its comments, and its own rules (Oracle {@code q'[…]'}, PostgreSQL {@code E'…'} and
     * {@code $tag$…$tag$}, always as strings there). A character the dialect does not quote with ({@code [} in PostgreSQL)
     * is code. A string is one token of the text {@link #STRING_TOKEN_TEXT}, a quoted name one name token; the code between
     * them is split into words and single characters here.
     */
    @NotNull
    static List<CodeToken> getCodeTokens(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull String text) {
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules(dataSource, true);
        SQLPartitionScanner scanner = new SQLPartitionScanner(dataSource, syntaxManager.getDialect(), ruleManager);
        scanner.setRange(new Document(text), 0, text.length());
        List<CodeToken> tokens = new ArrayList<>();
        int code = 0;
        for (IToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            Object type = token.getData();
            int offset = scanner.getTokenOffset();
            int end = offset + scanner.getTokenLength();
            if (SQLParserPartitions.CONTENT_TYPE_SQL_STRING.equals(type)) {
                addCodeTokens(text, code, offset, tokens);
                tokens.add(new CodeToken(STRING_TOKEN_TEXT, false, false, offset, end));
            } else if (SQLParserPartitions.CONTENT_TYPE_SQL_QUOTED.equals(type)) {
                addCodeTokens(text, code, offset, tokens);
                tokens.add(new CodeToken(text.substring(offset + 1, Math.max(offset + 1, end - 1)), true, true, offset, end));
            } else if (SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT.equals(type)
                || SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT.equals(type)) {
                addCodeTokens(text, code, offset, tokens);
            } else {
                continue;
            }
            code = end;
        }
        addCodeTokens(text, code, text.length(), tokens);
        return tokens;
    }

    // The words (isWordStart, wordEnd) and single other characters of code between from and to
    private static void addCodeTokens(@NotNull String text, int from, int to, @NotNull List<CodeToken> tokens) {
        int i = from;
        while (i < to) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isWordStart(c)) {
                int end = Math.min(wordEnd(text, i), to);
                tokens.add(new CodeToken(text.substring(i, end), true, false, i, end));
                i = end;
            } else {
                tokens.add(new CodeToken(String.valueOf(c), false, false, i, i + 1));
                i++;
            }
        }
    }

    private static boolean containsIgnoreCase(@NotNull String text, @NotNull String word) {
        for (int i = 0; i + word.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, word, 0, word.length())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The judgements of the statement the parsers read (the first one of a T-SQL text): a T-SQL statement that writes only
     * objects of the session ({@link #writesOnlySessionLocal}) is none of them, whatever type the parser gave it.
     */
    private static boolean isWritingFirstStatement(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull SQLQuery query
    ) {
        SQLDialect dialect = dataSource.getSQLDialect();
        String text = query.getText();
        if (isTransactSql(dialect)
            && writesOnlySessionLocal(text, dialect.getStatementPrefixLength(text), 0, getRedefinedNames(text))) {
            return false;
        }
        return query.isMutatingStatement() || query.isTruncate() || isDropStatement(dataSource, syntaxManager, query)
            || isPermissionStatement(dataSource, query) || isUntypedWriting(dataSource, query)
            || !SQLObjectOperationRecognizer.recognizeAll(dataSource, dialect, syntaxManager, query).isEmpty();
    }

    /**
     * The statement as the server runs it. In a dialect whose server runs the content of some comments
     * ({@link SQLDialect#getExecutableCommentPrefixes}: MySQL and MariaDB {@code /*!}, MariaDB {@code /*M!}), that content
     * is statement text, but both parsers read it as a comment: JSQLParser gives {@code /*! INSERT …} no statement and reads
     * an INSERT whose head is in such a comment as the SELECT after it. So a statement with such a comment is parsed again
     * from its text without the comment marks ({@link SQLUtils#getExecutedText}); any other statement is the query itself.
     */
    @NotNull
    private static SQLQuery getExecutedQuery(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        String text = query.getText();
        String executed = SQLUtils.getExecutedText(dataSource.getSQLDialect(), text);
        return executed.equals(text) ? query : new SQLQuery(dataSource, executed);
    }

    /**
     * MariaDB {@code SET STATEMENT var = value [, …] FOR statement}: the server runs the statement after FOR as a statement
     * of its own, with those settings for its duration, so it is judged as one ({@link #isWriting}); the head SET says
     * nothing about it. MySQL and the other dialects have no such statement (their servers refuse it), so the judgement
     * changes nothing there.
     */
    private static boolean hasWritingSetStatementTarget(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull SQLQuery query
    ) {
        String text = query.getText();
        int target = getSetStatementTarget(text, dataSource.getSQLDialect().getStatementPrefixLength(text));
        return target >= 0 && isWriting(dataSource, syntaxManager, new SQLQuery(dataSource, text.substring(target)));
    }

    /**
     * The offset after the FOR of a statement starting at {@code from} with {@code SET STATEMENT}: the first FOR at the top
     * level (outside parentheses, strings and comments; the values before it are literals or expressions). -1 for any
     * other statement.
     */
    private static int getSetStatementTarget(@NotNull String text, int from) {
        int start = skipSpaceAndComments(text, from);
        int end = wordEnd(text, start);
        if (!text.substring(start, end).equalsIgnoreCase("SET") || !nextWord(text, end).equals("STATEMENT")) { //$NON-NLS-1$ //$NON-NLS-2$
            return -1;
        }
        int forStart = topLevelWordStart(text, end, SET_STATEMENT_TARGET);
        return forStart < 0 ? -1 : wordEnd(text, forStart);
    }

    /**
     * A statement JSQLParser gave no type ({@link SQLQueryType#UNKNOWN}) whose head changes data, objects or settings of the
     * database ({@link #isWritingHead}). JSQLParser 5.3 returns no statement and no error for many forms it cannot read (SQL
     * Server {@code INSERT/DELETE/MERGE … OUTPUT}, a CTE before {@code DELETE … OUTPUT} or {@code MERGE}, {@code BULK INSERT},
     * Oracle {@code INSERT ALL/FIRST}, PostgreSQL {@code COPY … FROM} and {@code VACUUM}, MySQL {@code LOAD DATA} and
     * {@code OPTIMIZE}, Oracle {@code FLASHBACK}, SQL Server {@code DISABLE TRIGGER}), keeps most ALTER forms other than
     * ALTER TABLE, VIEW and SEQUENCE as an {@code UnsupportedStatement}, and reads others into kinds {@link SQLQuery} does
     * not type ({@code Upsert} for {@code REPLACE}, {@code Comment}, {@code AlterSystemStatement}, {@code PurgeStatement},
     * {@code RefreshMaterializedViewStatement}). Such statements reached none of the checks above; the LSM recognizer reads
     * only some ALTER forms (ALTER DATABASE, ALTER SCHEMA, ALTER PROCEDURE, PostgreSQL and Oracle ALTER INDEX), not
     * ALTER USER, ROLE, LOGIN, SYSTEM, TRIGGER or DEFAULT PRIVILEGES. A statement the parser typed is left to it, so this
     * check never judges a parsed SELECT or reading CTE by its words (only {@link #hasWritingNextStatement} looks past the
     * first T-SQL statement); an untyped reading CTE (SQL Server {@code … OPTION (MAXRECURSION n)}) has SELECT heads and stays a read.
     * COMMIT and ROLLBACK are judged by their heads too: JSQLParser types Oracle {@code ROLLBACK FORCE 'id'} as a ROLLBACK,
     * but it ends an in-doubt transaction of another session ({@link #FOREIGN_TRANSACTION_END_WORDS}); the session's own
     * COMMIT and ROLLBACK have no writing head.
     */
    private static boolean isUntypedWriting(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        SQLQueryType type = query.getType();
        if (type != SQLQueryType.UNKNOWN && type != SQLQueryType.COMMIT && type != SQLQueryType.ROLLBACK) {
            return false;
        }
        String text = query.getText();
        SQLDialect dialect = dataSource.getSQLDialect();
        return isWritingHead(text, dialect.getStatementPrefixLength(text), 0, isTransactSql(dialect));
    }

    /**
     * Whether the dialect is of the T-SQL family (SQL Server, Azure SQL, Sybase): the dialects that declare batch delimiters
     * ({@code GO}). The dialect, not the syntax manager: ignoring the native delimiters (a preference) changes how the editor
     * splits a script, not what the server runs.
     */
    static boolean isTransactSql(@NotNull SQLDialect dialect) {
        return dialect.getBatchDelimiters().length > 0;
    }

    /**
     * Whether the statement starting at {@code from} (after spaces and comments) changes data, objects or settings of the
     * database or server by its head ({@code transactSql}: the dialect is of the T-SQL family, {@link #isTransactSql}):
     * <ul>
     *     <li>a first word that only starts such statements in every dialect the product ships ({@link #WRITING_WORDS}):
     *     INSERT, UPDATE, DELETE, MERGE, UPSERT, REPLACE (MySQL; the function cannot start a statement), TRUNCATE, RENAME,
     *     CREATE, DROP; the maintenance that rewrites tables or indexes, VACUUM, CLUSTER, REINDEX (PostgreSQL), OPTIMIZE and
     *     REPAIR (MySQL, MariaDB; Spark {@code REPAIR TABLE} writes partitions to the metastore); FLASHBACK, PURGE (Oracle;
     *     MySQL {@code PURGE BINARY LOGS} deletes log files), AUDIT and NOAUDIT (Oracle); the commands of the server or
     *     instance, which change what every session sees: CHECKPOINT (SQL Server, PostgreSQL, H2, HSQLDB, DuckDB, Teradata),
     *     KILL (SQL Server, MySQL, MariaDB, TiDB, ClickHouse, Hive), SHUTDOWN (SQL Server, MySQL, MariaDB, H2, HSQLDB),
     *     RESTART, CLONE (MySQL), RECONFIGURE (SQL Server), BINLOG, CHANGE (replication source and filters) (MySQL,
     *     MariaDB), FLUSH (MySQL, MariaDB, TiDB) except Exasol {@code FLUSH STATISTICS}, which only publishes statistics;
     *     IMPORT (MySQL {@code IMPORT TABLE}, PostgreSQL {@code IMPORT FOREIGN SCHEMA}, DuckDB {@code IMPORT DATABASE},
     *     Hive {@code IMPORT TABLE}, Exasol {@code IMPORT INTO}: all load data or create objects), REASSIGN
     *     ({@code REASSIGN OWNED}) and NOTIFY (PostgreSQL); WRITETEXT, UPDATETEXT, SEND and RECEIVE (Service Broker queues)
     *     (SQL Server); ADMINISTER ({@code ADMINISTER KEY MANAGEMENT}) and DISASSOCIATE ({@code … STATISTICS}) (Oracle);</li>
     *     <li>words that start a session statement in another shipped dialect count only with their second word: ADD with
     *     SIGNATURE or COUNTER (SQL Server; Hive and Spark {@code ADD JAR|FILE|ARCHIVE} add a session resource), INSTALL and
     *     UNINSTALL with PLUGIN, COMPONENT or SONAME (MySQL, MariaDB; DuckDB {@code INSTALL name} downloads an extension file),
     *     ASSOCIATE with STATISTICS (Oracle; DB2 {@code ASSOCIATE LOCATORS} assigns result set locators);</li>
     *     <li>ALTER, except {@code ALTER SESSION}: that one only sets the session (Oracle), every other ALTER of the supported
     *     dialects changes an object, an account or a setting of the database or server ({@code ALTER USER},
     *     {@code ALTER DEFAULT PRIVILEGES}, {@code ALTER SYSTEM}, {@code ALTER INDEX}, …);</li>
     *     <li>UPDATE STATISTICS in T-SQL is the exception to UPDATE: it only writes statistics, like ANALYZE (STATISTICS is
     *     reserved there; in other dialects {@code UPDATE statistics SET …} updates a table of that name);</li>
     *     <li>the pairs COMMENT ON, BULK INSERT, LOAD DATA, LOAD XML, REFRESH MATERIALIZED (PostgreSQL), SECURITY LABEL
     *     (PostgreSQL), DISABLE TRIGGER and ENABLE TRIGGER (SQL Server), CACHE INDEX (MySQL, MariaDB), MOVE CONVERSATION and
     *     END CONVERSATION (SQL Server), PREPARE TRANSACTION with its identifier (PostgreSQL), COMMIT or ROLLBACK with
     *     PREPARED (PostgreSQL) or FORCE (Oracle), XA PREPARE, COMMIT and ROLLBACK (MySQL, MariaDB), RESET of a server
     *     state ({@link #SERVER_RESET_WORDS}), START and STOP of replication ({@link #REPLICATION_WORDS}). The first words
     *     alone also start statements that do not change the database (a REFRESH of a cache, PostgreSQL MOVE and END,
     *     PREPARE of a statement, the session's own COMMIT, RESET of a session setting, START TRANSACTION; in the other
     *     shipped dialects Spark {@code CACHE TABLE}, Spark {@code RESET}, Trino {@code RESET SESSION} and {@code PREPARE … FROM},
     *     Vertica {@code END}, Teradata {@code END TRANSACTION}), so the second word decides;</li>
     *     <li>SET ({@link #isWritingSet}) of IDENTITY_INSERT (SQL Server), of an account's password or default role, of a
     *     resource group for other threads, or of a server setting (MySQL, MariaDB GLOBAL, PERSIST); other SET statements
     *     set the session;</li>
     *     <li>BACKUP, except the locks of MariaDB ({@link #BACKUP_LOCK_WORDS}); RESTORE, except the forms that read a backup's
     *     description ({@link #READING_RESTORE_WORDS}, VERIFYONLY without LOADHISTORY) (SQL Server);</li>
     *     <li>DBCC whose sub-command is not one that only reads or checks, or that repairs or clears ({@link #isWritingDbcc});</li>
     *     <li>CHECK with FOR UPGRADE at the top level (MySQL, MariaDB {@code CHECK TABLE … FOR UPGRADE}, {@link #hasTopLevelForUpgrade});
     *     other CHECK TABLE reads (also ClickHouse);</li>
     *     <li>EXPLAIN (MySQL DESCRIBE, DESC) with ANALYZE, and MariaDB ANALYZE of a statement, which run the statement after
     *     their options: a writing one is a change ({@link #isWritingExplained});</li>
     *     <li>COPY whose direction word at the top level (outside parentheses) is FROM (PostgreSQL loads rows); COPY … TO reads;</li>
     *     <li>WITH: the head of the statement after the CTE list, or the head of a CTE body (PostgreSQL data-changing CTE),
     *     judged by the same rule. A reading CTE has SELECT (or VALUES, a nested reading WITH) in both places;</li>
     *     <li>in T-SQL, SELECT with an INTO clause ({@link #selectIntoTarget}). The parser types a first {@code SELECT … INTO}
     *     itself; this one is for the statements {@link #hasWritingNextStatement} finds after it.</li>
     * </ul>
     * A T-SQL statement that writes only objects of the session is set apart before this judgement, by the callers that see
     * where a statement starts ({@link #isWritingFirstStatement}, {@link #hasWritingNextHead}): {@link #writesOnlySessionLocal}.
     * Procedure calls, blocks and other verbs (EXEC, CALL, BEGIN, DO, SET, USE, SHOW, EXPLAIN, ALTER SESSION) are not
     * changes here and still go to the server (user decision 2026-12-02; the statements inside a T-SQL block are judged by
     * {@link #hasWritingNextStatement}, those inside a PL/SQL block by {@link #getBlockStatements}), and so do statements
     * that only lock or only
     * write statistics or a plan (LOCK, ANALYZE, HANDLER, Oracle {@code EXPLAIN PLAN}, UPDATE STATISTICS, LOAD INDEX,
     * BACKUP STAGE; user decision 2026-12-11).
     */
    private static boolean isWritingHead(@NotNull String text, int from, int nesting, boolean transactSql) {
        int start = skipSpaceAndComments(text, from);
        int end = wordEnd(text, start);
        if (end == start || nesting > MAX_WITH_NESTING) {
            return false;
        }
        String word = text.substring(start, end).toUpperCase(Locale.ENGLISH);
        String next = nextWord(text, end);
        if (word.equals("UPDATE") && transactSql && next.equals("STATISTICS")) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        if (WRITING_WORDS.contains(word)) {
            return true;
        }
        return switch (word) {
            case "ALTER" -> !next.equals("SESSION"); //$NON-NLS-1$ //$NON-NLS-2$
            case "COMMENT" -> next.equals("ON"); //$NON-NLS-1$ //$NON-NLS-2$
            case "BULK" -> next.equals("INSERT"); //$NON-NLS-1$ //$NON-NLS-2$
            case "LOAD" -> next.equals("DATA") || next.equals("XML"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "REFRESH" -> next.equals("MATERIALIZED"); //$NON-NLS-1$ //$NON-NLS-2$
            case "SET" -> isWritingSet(text, end, next); //$NON-NLS-1$
            case "SECURITY" -> next.equals("LABEL"); //$NON-NLS-1$ //$NON-NLS-2$
            case "DISABLE", "ENABLE" -> next.equals("TRIGGER"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "CACHE" -> next.equals("INDEX"); //$NON-NLS-1$ //$NON-NLS-2$
            case "ADD" -> SIGNATURE_WORDS.contains(next); //$NON-NLS-1$
            case "INSTALL", "UNINSTALL" -> SERVER_EXTENSION_WORDS.contains(next); //$NON-NLS-1$ //$NON-NLS-2$
            case "ASSOCIATE" -> next.equals("STATISTICS"); //$NON-NLS-1$ //$NON-NLS-2$
            // Exasol FLUSH STATISTICS only publishes the collected statistics; every MySQL and MariaDB FLUSH resets server state
            case "FLUSH" -> !next.equals("STATISTICS"); //$NON-NLS-1$ //$NON-NLS-2$
            case "MOVE", "END" -> next.equals("CONVERSATION"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            // PostgreSQL PREPARE TRANSACTION 'id'; a prepared statement's name is not followed by a string
            case "PREPARE" -> next.equals("TRANSACTION") && text.startsWith("'", skipSpaceAndComments(text, wordEnd(text, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                skipSpaceAndComments(text, end))));
            case "COMMIT", "ROLLBACK" -> FOREIGN_TRANSACTION_END_WORDS.contains(next); //$NON-NLS-1$ //$NON-NLS-2$
            case "XA" -> XA_ENDING_WORDS.contains(next); //$NON-NLS-1$
            case "RESET" -> SERVER_RESET_WORDS.contains(next); //$NON-NLS-1$
            case "START", "STOP" -> REPLICATION_WORDS.contains(next); //$NON-NLS-1$ //$NON-NLS-2$
            case "BACKUP" -> !next.isEmpty() && !BACKUP_LOCK_WORDS.contains(next); //$NON-NLS-1$
            case "RESTORE" -> !READING_RESTORE_WORDS.contains(next) || topLevelWordStart(text, end, LOAD_HISTORY) >= 0; //$NON-NLS-1$
            case "DBCC" -> isWritingDbcc(text, end); //$NON-NLS-1$
            case "CHECK" -> hasTopLevelForUpgrade(text, end); //$NON-NLS-1$
            case "EXPLAIN", "DESCRIBE", "DESC", "ANALYZE" -> isWritingExplained(text, word, end, nesting, transactSql); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            case "COPY" -> { //$NON-NLS-1$
                int direction = topLevelWordStart(text, end, COPY_DIRECTIONS);
                yield direction >= 0 && nextWord(text, direction).equals("FROM"); //$NON-NLS-1$
            }
            case "WITH" -> isWritingWith(text, end, nesting, transactSql); //$NON-NLS-1$
            case "SELECT" -> transactSql && selectIntoTarget(text, end) >= 0; //$NON-NLS-1$
            default -> false;
        };
    }

    /**
     * SET whose first word {@code next} (after SET, ending at {@code end}) changes something beyond the session:
     * IDENTITY_INSERT (SQL Server: explicit values into an identity column), PASSWORD and DEFAULT ROLE (MySQL, MariaDB: an
     * account), RESOURCE GROUP with FOR (MySQL: the group of other threads), or an assignment with a server scope
     * ({@link #SERVER_SET_SCOPES}): {@code GLOBAL name} or {@code @@global.name} right after SET or after a comma at the top
     * level, before a top-level FOR (the statement of MariaDB {@code SET STATEMENT … FOR} is judged by itself). A scope word
     * counts only before a name (a word, or the dot of {@code @@global.}), so a value that happens to be the word
     * ({@code SET search_path = public, global}) is not one.
     */
    private static boolean isWritingSet(@NotNull String text, int end, @NotNull String next) {
        switch (next) {
            case "IDENTITY_INSERT", "PASSWORD" -> { //$NON-NLS-1$ //$NON-NLS-2$
                return true;
            }
            case "DEFAULT" -> { //$NON-NLS-1$
                return nextWord(text, wordEnd(text, skipSpaceAndComments(text, end))).equals("ROLE"); //$NON-NLS-1$
            }
            case "RESOURCE" -> { //$NON-NLS-1$
                return topLevelWordStart(text, end, SET_STATEMENT_TARGET) >= 0;
            }
            default -> {
            }
        }
        int depth = 0;
        boolean assignmentStart = true;
        int i = end;
        int length = text.length();
        while (i < length) {
            i = skipSpaceAndComments(text, i);
            if (i >= length) {
                break;
            }
            char c = text.charAt(i);
            if (c == '(' || c == ')') {
                depth += c == '(' ? 1 : -1;
                assignmentStart = false;
                i++;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(text, i);
                assignmentStart = false;
            } else if (isWordStart(c)) {
                int after = wordEnd(text, i);
                String word = text.substring(i, after).toUpperCase(Locale.ENGLISH);
                if (depth == 0 && SET_STATEMENT_TARGET.contains(word)) {
                    return false;
                }
                if (depth == 0 && assignmentStart) {
                    if (word.startsWith("@@") ? SERVER_SET_SCOPES.contains(word.substring(2)) && text.startsWith(".", after) //$NON-NLS-1$ //$NON-NLS-2$
                        : SERVER_SET_SCOPES.contains(word) && isWordStart(charAt(text, skipSpaceAndComments(text, after)))) {
                        return true;
                    }
                }
                assignmentStart = false;
                i = after;
            } else {
                assignmentStart = depth == 0 && c == ',';
                i++;
            }
        }
        return false;
    }

    /**
     * SQL Server DBCC (sub-command after {@code end}) that changes something: a sub-command that is not one of
     * {@link #READING_DBCC} (caches, trace flags, shrinking, index and space maintenance, undocumented and unknown ones), or one
     * whose arguments after the first (the parenthesis after the sub-command, outside strings and comments; the repair
     * options of the checks, SQLPERF's CLEAR and CHECKIDENT's NORESEED are never the first argument) repair or clear
     * ({@link #CHANGING_DBCC_ARGUMENTS}), or CHECKIDENT without NORESEED there: with RESEED, and also without a second
     * argument, it corrects the table's identity value. The WITH options of the reading sub-commands only shape their output.
     */
    private static boolean isWritingDbcc(@NotNull String text, int end) {
        int start = skipSpaceAndComments(text, end);
        int subEnd = wordEnd(text, start);
        String subCommand = text.substring(start, subEnd).toUpperCase(Locale.ENGLISH);
        if (!READING_DBCC.contains(subCommand)) {
            return true;
        }
        // The words of the second and later arguments: the first one names the database, table or constraint, so a table
        // named fix, clear or noreseed is not taken for the option
        Set<String> arguments = new HashSet<>();
        int i = skipSpaceAndComments(text, subEnd);
        if (i < text.length() && text.charAt(i) == '(') {
            int depth = 0;
            boolean afterFirst = false;
            int length = text.length();
            while (i < length) {
                char c = text.charAt(i);
                if (c == '(' || c == ')') {
                    depth += c == '(' ? 1 : -1;
                    i++;
                    if (depth == 0) {
                        break;
                    }
                } else if (c == '\'' || c == '"' || c == '[') {
                    i = quotedEnd(text, i);
                } else if (isWordStart(c)) {
                    int after = wordEnd(text, i);
                    if (afterFirst) {
                        arguments.add(text.substring(i, after).toUpperCase(Locale.ENGLISH));
                    }
                    i = after;
                } else if (c == ',' && depth == 1) {
                    afterFirst = true;
                    i++;
                } else {
                    int next = skipSpaceAndComments(text, i);
                    i = next == i ? i + 1 : next;
                }
            }
        }
        if (!Collections.disjoint(arguments, CHANGING_DBCC_ARGUMENTS)) {
            return true;
        }
        return subCommand.equals("CHECKIDENT") && !arguments.contains("NORESEED"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * EXPLAIN (MySQL DESCRIBE, DESC) or ANALYZE ({@code word}, ending at {@code end}) that runs a writing statement:
     * the options ({@link #EXPLAIN_OPTION_WORDS} with {@code = value}, or a parenthesized list) are skipped and the
     * statement after them is judged by its head. EXPLAIN runs it only with ANALYZE (PostgreSQL {@code EXPLAIN ANALYZE},
     * {@code EXPLAIN (ANALYZE[, …])} unless the value is off, MySQL {@code EXPLAIN ANALYZE}); without it EXPLAIN only
     * writes a plan and is sent. MariaDB ANALYZE runs the statement after it ({@link #isAnalyzedStatement}); after
     * PostgreSQL, MySQL and Oracle ANALYZE comes a table (statistics only).
     */
    private static boolean isWritingExplained(@NotNull String text, @NotNull String word, int end, int nesting, boolean transactSql) {
        int statement = getExplainedStatementStart(text, word, end);
        return statement >= 0 && isWritingHead(text, statement, nesting + 1, transactSql);
    }

    /**
     * Where the statement that EXPLAIN (MySQL DESCRIBE, DESC) or ANALYZE ({@code word}, ending at {@code end}) runs starts,
     * after the options ({@link #isWritingExplained}); -1 when it runs none: EXPLAIN without ANALYZE only writes a plan, and
     * after PostgreSQL, MySQL and Oracle ANALYZE comes a table.
     */
    private static int getExplainedStatementStart(@NotNull String text, @NotNull String word, int end) {
        boolean analyze = word.equals("ANALYZE"); //$NON-NLS-1$
        boolean runs = analyze;
        int i = end;
        int length = text.length();
        while (i < length) {
            i = skipSpaceAndComments(text, i);
            if (i >= length) {
                break;
            }
            char c = text.charAt(i);
            if (c == '(') {
                int close = i;
                int depth = 0;
                while (close < length) {
                    int skipped = skipSpaceAndComments(text, close);
                    if (skipped != close) {
                        close = skipped;
                        continue;
                    }
                    char k = text.charAt(close);
                    if (k == '\'' || k == '"') {
                        close = quotedEnd(text, close);
                        continue;
                    }
                    if (k == '(' || k == ')') {
                        depth += k == '(' ? 1 : -1;
                    } else if (depth == 1 && isWordStart(k)) {
                        int after = wordEnd(text, close);
                        if (isAnalyzeOption(text.substring(close, after)) && !OFF_VALUES.contains(valueAt(text, after))) {
                            runs = true;
                        }
                        close = after;
                        continue;
                    }
                    close++;
                    if (depth == 0) {
                        break;
                    }
                }
                i = close;
            } else if (c == '=') {
                int value = skipSpaceAndComments(text, i + 1);
                i = value < length && (text.charAt(value) == '\'' || text.charAt(value) == '"') ? quotedEnd(text, value) : wordEnd(text, value);
            } else if (isWordStart(c) && EXPLAIN_OPTION_WORDS.contains(text.substring(i, wordEnd(text, i)).toUpperCase(Locale.ENGLISH))) {
                if (isAnalyzeOption(text.substring(i, wordEnd(text, i)))) {
                    runs = true;
                }
                i = wordEnd(text, i);
            } else {
                break;
            }
        }
        if (!runs || analyze && !isAnalyzedStatement(text, i)) {
            return -1;
        }
        return i;
    }

    /**
     * Whether a statement MariaDB ANALYZE runs starts at {@code from}: one of {@link #ANALYZED_STATEMENT_WORDS} followed by a
     * name or keyword. PostgreSQL ANALYZE takes table names, and UPDATE, DELETE and INSERT are not reserved there: a table
     * of that name ({@code ANALYZE update}, {@code ANALYZE delete (col)}) is followed by nothing, a column list or a comma.
     */
    private static boolean isAnalyzedStatement(@NotNull String text, int from) {
        int start = skipSpaceAndComments(text, from);
        int end = wordEnd(text, start);
        if (!ANALYZED_STATEMENT_WORDS.contains(text.substring(start, end).toUpperCase(Locale.ENGLISH))) {
            return false;
        }
        char next = charAt(text, skipSpaceAndComments(text, end));
        return isWordStart(next) || next == '`' || next == '"' || next == '[';
    }

    /**
     * MySQL and MariaDB {@code CHECK TABLE … FOR UPGRADE} (marks the tables with the server's version): FOR followed by
     * UPGRADE at the top level after {@code from}. The pair, not UPGRADE alone, so a table named upgrade
     * ({@code CHECK TABLE upgrade}) stays a check.
     */
    private static boolean hasTopLevelForUpgrade(@NotNull String text, int from) {
        int i = from;
        while (true) {
            int forStart = topLevelWordStart(text, i, SET_STATEMENT_TARGET);
            if (forStart < 0) {
                return false;
            }
            i = wordEnd(text, forStart);
            if (nextWord(text, i).equals("UPGRADE")) { //$NON-NLS-1$
                return true;
            }
        }
    }

    // PostgreSQL also takes the spelling ANALYSE
    private static boolean isAnalyzeOption(@NotNull String word) {
        return word.equalsIgnoreCase("ANALYZE") || word.equalsIgnoreCase("ANALYSE"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    static char charAt(@NotNull String text, int index) {
        return index < text.length() ? text.charAt(index) : ' ';
    }

    /**
     * A WITH whose CTE bodies or statement proper ({@link #getCteStatementStart}) start with a writing head.
     */
    private static boolean isWritingWith(@NotNull String text, int from, int nesting, boolean transactSql) {
        List<Integer> bodies = new ArrayList<>();
        int statement = getCteStatementStart(text, from, bodies);
        for (int body : bodies) {
            if (isWritingHead(text, body, nesting + 1, transactSql)) {
                return true;
            }
        }
        return statement >= 0 && isWritingHead(text, statement, nesting + 1, transactSql);
    }

    /**
     * The first word of the statement after a leading WITH and its list, upper case; empty when the text has no such WITH.
     * T-SQL is often written with a semicolon before the WITH.
     */
    @NotNull
    static String getWordAfterWith(@NotNull String text) {
        int start = skipSpaceAndComments(text, 0);
        while (text.startsWith(";", start)) { //$NON-NLS-1$
            start = skipSpaceAndComments(text, start + 1);
        }
        if (!nextWord(text, start).equals("WITH")) { //$NON-NLS-1$
            return ""; //$NON-NLS-1$
        }
        int statement = getCteStatementStart(text, wordEnd(text, start), null);
        return statement < 0 ? "" : nextWord(text, statement); //$NON-NLS-1$
    }

    /**
     * The CTE list of a WITH from {@code from} on, read by {@link SQLWithListReader}. Strings, quoted names and comments are
     * skipped. Returns where the statement after the list starts, or -1 when the list is not closed by one; the start of the
     * statement of each item read until then goes to {@code bodies}.
     */
    static int getCteStatementStart(@NotNull String text, int from, @Nullable List<Integer> bodies) {
        SQLWithListReader list = new SQLWithListReader();
        int depth = 0;
        int i = skipSpaceAndComments(text, from);
        while (i < text.length()) {
            char c = text.charAt(i);
            int end = c == '\'' || c == '"' || c == '`' || c == '[' ? quotedEnd(text, i) : isWordStart(c) ? wordEnd(text, i) : i + 1;
            if (list.startsStatement(text.substring(i, end))) {
                if (depth == 0) {
                    return i;
                }
                if (depth == 1 && bodies != null) {
                    bodies.add(i);
                }
            }
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                return -1;
            }
            i = skipSpaceAndComments(text, end);
        }
        return -1;
    }

    /**
     * In the T-SQL family (SQL Server, Azure SQL, Sybase: the dialects with batch delimiters, {@code GO}), whether the text
     * holds, after its first statement or inside a block or condition, another statement that changes data, objects,
     * settings or permissions. T-SQL needs no separator between statements, so the parser's statement
     * ({@code SELECT 1 INSERT INTO t …}, {@code IF @x = 1 DELETE FROM t}, {@code BEGIN … END}) may be several. JSQLParser
     * gives such texts no type, reads them as an {@code IfElseStatement} or {@code Block} whose statements no check looks
     * into, or reads the next statement into the first ({@code SELECT 1 DELETE FROM t} is a SELECT with the alias DELETE),
     * and the server runs them all. The judgement does not depend on the type the parser gave. Other dialects need a
     * separator and are not judged here: PL/SQL blocks are read by {@link #getBlockStatements}, and
     * {@code DO} is still sent.
     */
    private static boolean hasWritingNextStatement(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        SQLDialect dialect = dataSource.getSQLDialect();
        if (!isTransactSql(dialect)) {
            return false;
        }
        String text = query.getText();
        return hasWritingNextHead(text, dialect.getStatementPrefixLength(text));
    }

    /**
     * Whether a word at the top level (outside parentheses, strings, quoted names and comments) after the first word from
     * {@code from} on starts a statement that changes data, objects, settings or permissions: one of
     * {@link #TSQL_WRITING_HEADS} judged by {@link #isWritingHead} or {@link #startsWithPermissionWord}. Most of these words
     * are reserved in T-SQL, so outside a name they are a statement head, except where a statement holds them:
     * <ul>
     *     <li>a function call, the word before an opening parenthesis ({@code UPDATE(col)} in a trigger);</li>
     *     <li>a word right after FOR (cursor {@code FOR UPDATE}, trigger {@code FOR INSERT}, {@code CURSOR FOR SELECT});</li>
     *     <li>the action of a MERGE after THEN ({@code WHEN MATCHED THEN UPDATE SET …}, {@link #isMergeAction}), which names no
     *     table and writes the MERGE's own target, judged with the MERGE;</li>
     *     <li>the join and union hints MERGE JOIN and MERGE UNION ({@code INNER MERGE JOIN}, {@code OPTION (MERGE UNION)});</li>
     *     <li>a part of a qualified name ({@code t.update}).</li>
     * </ul>
     * SELECT counts only with an INTO clause ({@link #selectIntoTarget}): the parser judges such a SELECT only when it is
     * the first statement (user decision 2026-12-12). SEND, RECEIVE, MOVE and END count only in the Service Broker forms no
     * alias can stand before ({@link #isServiceBrokerStatement}). Two more places write: every INTO names the object it
     * writes (also {@code OUTPUT … INTO}, which follows the first word of the statement it belongs to, and one in
     * parentheses), and
     * INSERT, UPDATE, DELETE or MERGE right after an opening parenthesis is a statement in another statement (SQL Server's
     * {@code INSERT … SELECT … FROM (DELETE … OUTPUT …) AS d}), judged like a head. A statement or INTO that writes only
     * objects of the session is not a change ({@link #writesOnlySessionLocal}, {@link #sessionLocalNameEnd}).
     * The words of blocks and conditions ({@code BEGIN … END}, {@code BEGIN TRY … END CATCH}, IF, ELSE, WHILE, labels) are
     * not heads and do not end the scan, so a statement inside them, or after them, is judged by the same heads as one
     * written after the first statement outside a block (user decision 2026-12-12; until then the scan stopped at BEGIN,
     * IF and WHILE and their statements were sent). A text that starts with such a word is judged from its second word on.
     * A number ends where the server ends it ({@link #numberEnd}), so a statement written right after one is found.
     * Strings stay unjudged: what {@code EXEC('…')} or {@code sp_executesql} runs and what a called procedure does are
     * sent (user decision 2026-12-02).
     */
    private static boolean hasWritingNextHead(@NotNull String text, int from) {
        int first = skipSpaceAndComments(text, from);
        // Read once, when a written object is first judged: judging every statement of a long script reads the text once
        Set<String> redefined = null;
        int depth = 0;
        String previous = ""; //$NON-NLS-1$
        int i = first;
        int length = text.length();
        while (i < length) {
            i = skipSpaceAndComments(text, i);
            if (i >= length) {
                break;
            }
            char c = text.charAt(i);
            if (c == '(') {
                int inner = skipSpaceAndComments(text, i + 1);
                int innerEnd = wordEnd(text, inner);
                String word = text.substring(inner, innerEnd).toUpperCase(Locale.ENGLISH);
                if (TSQL_ROW_WRITING_HEADS.contains(word) && isNextStatementHead(text, word, "(", innerEnd)) { //$NON-NLS-1$
                    redefined = redefined == null ? getRedefinedNames(text) : redefined;
                    if (isWritingNextStatementAt(text, inner, redefined)) {
                        return true;
                    }
                }
                depth++;
                previous = ""; //$NON-NLS-1$
                i++;
            } else if (c == ')') {
                depth--;
                previous = ""; //$NON-NLS-1$
                i++;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(text, i);
                previous = ""; //$NON-NLS-1$
            } else if (isNumberStart(text, i)) {
                i = numberEnd(text, i);
                previous = ""; //$NON-NLS-1$
            } else if (isWordStart(c)) {
                int end = wordEnd(text, i);
                if (!isNamePart(text, i, end)) {
                    String word = text.substring(i, end).toUpperCase(Locale.ENGLISH);
                    if (word.equals("INTO")) { //$NON-NLS-1$
                        redefined = redefined == null ? getRedefinedNames(text) : redefined;
                        if (sessionLocalNameEnd(text, end, redefined) < 0) {
                            return true;
                        }
                    } else if (depth == 0 && i != first && TSQL_WRITING_HEADS.contains(word) && isNextStatementHead(text, word, previous, end)) {
                        redefined = redefined == null ? getRedefinedNames(text) : redefined;
                        if (isWritingNextStatementAt(text, i, redefined)) {
                            return true;
                        }
                    }
                    if (depth == 0) {
                        previous = word;
                    }
                }
                i = end;
            } else {
                previous = ""; //$NON-NLS-1$
                i++;
            }
        }
        return false;
    }

    /**
     * The judgement of a T-SQL statement head found by {@link #hasWritingNextHead} at {@code from}: it changes something,
     * unless it writes only objects of the session ({@link #writesOnlySessionLocal}).
     */
    private static boolean isWritingNextStatementAt(@NotNull String text, int from, @NotNull Set<String> redefined) {
        return !writesOnlySessionLocal(text, from, 0, redefined) && (isWritingHead(text, from, 0, true) || startsWithPermissionWord(text, from));
    }

    /**
     * Whether the word ending at {@code end} starts a statement rather than standing in one (see
     * {@link #hasWritingNextHead}): not a function call (SELECT is never one: {@code SELECT (SELECT …) AS a INTO t}),
     * not after FOR, not a MERGE action after THEN ({@link #isMergeAction}), not the hints MERGE JOIN and MERGE UNION, and
     * SEND, RECEIVE, MOVE and END only as Service Broker statements ({@link #isServiceBrokerStatement}).
     */
    private static boolean isNextStatementHead(@NotNull String text, @NotNull String word, @NotNull String previous, int end) {
        int next = skipSpaceAndComments(text, end);
        if (next < text.length() && text.charAt(next) == '(' && !word.equals("SELECT") //$NON-NLS-1$
            || previous.equals("FOR") || previous.equals("THEN") && isMergeAction(text, word, end)) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        return switch (word) {
            case "MERGE" -> isMergeStatement(text, end); //$NON-NLS-1$
            case "SEND", "RECEIVE", "MOVE", "END" -> isServiceBrokerStatement(text, word, end); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            default -> true;
        };
    }

    /**
     * Whether the word MERGE ending at {@code end} starts a MERGE statement rather than being the join or union hint
     * ({@code INNER MERGE JOIN}, {@code OPTION (MERGE JOIN)}, {@code OPTION (MERGE UNION)}; JOIN and UNION are reserved, so
     * they are never the target of a MERGE).
     */
    static boolean isMergeStatement(@NotNull String text, int end) {
        String next = nextWord(text, end);
        return !next.equals("JOIN") && !next.equals("UNION"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Whether {@code word} (ending at {@code end}, right after THEN) is the action of a MERGE, which names no table and
     * writes the MERGE's own target: {@code UPDATE SET …}, {@code DELETE} (before WHEN, OUTPUT, OPTION, {@code ;} or the
     * end), {@code INSERT (…)}, {@code INSERT VALUES …}, {@code INSERT DEFAULT VALUES}. The T-SQL dialects have no other
     * statement after THEN (IF has none; CASE takes expressions), so any other word there is judged like any other head.
     */
    static boolean isMergeAction(@NotNull String text, @NotNull String word, int end) {
        int next = skipSpaceAndComments(text, end);
        String nextWord = nextWord(text, end);
        return switch (word) {
            case "UPDATE" -> nextWord.equals("SET"); //$NON-NLS-1$ //$NON-NLS-2$
            case "DELETE" -> next >= text.length() || text.charAt(next) == ';' //$NON-NLS-1$
                || nextWord.equals("WHEN") || nextWord.equals("OUTPUT") || nextWord.equals("OPTION"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "INSERT" -> charAt(text, next) == '(' || nextWord.equals("VALUES") || nextWord.equals("DEFAULT"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            default -> false;
        };
    }

    /**
     * SQL Server Service Broker statements ({@code word} ending at {@code end}) told apart from a name: SEND, RECEIVE and
     * MOVE are not reserved and may be an alias, and END may close a CASE whose alias is {@code conversation}
     * ({@code CASE … END conversation FROM t}). What follows decides, as nothing that follows an alias can stand there:
     * <ul>
     *     <li>{@code SEND ON CONVERSATION}, {@code MOVE CONVERSATION} and {@code END CONVERSATION} followed by a
     *     conversation handle: a variable, a string ({@code N'…'} too) or, for SEND, a parenthesized list of handles;</li>
     *     <li>{@code RECEIVE * FROM}, {@code RECEIVE TOP (n)} and {@code RECEIVE @v = column}. A RECEIVE that starts with a
     *     column name ({@code RECEIVE message_body FROM q}) is still sent: after an alias {@code receive} a statement
     *     may start with a word that is not reserved either ({@code SELECT * FROM t receive THROW 50000, 'x', 1}).</li>
     * </ul>
     */
    private static boolean isServiceBrokerStatement(@NotNull String text, @NotNull String word, int end) {
        if (word.equals("RECEIVE")) { //$NON-NLS-1$
            int next = skipSpaceAndComments(text, end);
            char c = charAt(text, next);
            if (c == '*') {
                // a column receive times something (SELECT receive * 2 FROM t) is not followed by FROM
                return nextWord(text, next + 1).equals("FROM"); //$NON-NLS-1$
            }
            if (c == '@') {
                return charAt(text, skipSpaceAndComments(text, wordEnd(text, next))) == '=';
            }
            return nextWord(text, end).equals("TOP") && charAt(text, skipSpaceAndComments(text, wordEnd(text, next))) == '('; //$NON-NLS-1$
        }
        int i = end;
        if (word.equals("SEND")) { //$NON-NLS-1$
            if (!nextWord(text, i).equals("ON")) { //$NON-NLS-1$
                return false;
            }
            i = wordEnd(text, skipSpaceAndComments(text, i));
        }
        if (!nextWord(text, i).equals("CONVERSATION")) { //$NON-NLS-1$
            return false;
        }
        int handle = skipSpaceAndComments(text, wordEnd(text, skipSpaceAndComments(text, i)));
        char c = charAt(text, handle);
        return c == '@' || c == '\'' || c == '(' && word.equals("SEND") //$NON-NLS-1$
            || (c == 'N' || c == 'n') && charAt(text, handle + 1) == '\'';
    }

    /**
     * T-SQL {@code SELECT … INTO target} after SELECT (ending at {@code end}): where the target after an INTO at the top
     * level of its select list starts (before FROM, WHERE, GROUP, HAVING, ORDER, a set operator, OPTION, FOR or the next
     * SELECT; outside parentheses, strings, quoted names and comments; a {@code ;} ends the statement), or -1 when the
     * SELECT has no INTO. Whether the target is a table other sessions see is {@link #writesOnlySessionLocal}'s question:
     * a local temporary table, and a variable ({@code FETCH … INTO @v} after a SELECT without FROM), is not one.
     */
    private static int selectIntoTarget(@NotNull String text, int end) {
        int depth = 0;
        int i = end;
        int length = text.length();
        while (i < length) {
            i = skipSpaceAndComments(text, i);
            if (i >= length) {
                break;
            }
            char c = text.charAt(i);
            if (c == '(' || c == ')') {
                depth += c == '(' ? 1 : -1;
                if (depth < 0) {
                    return -1;
                }
                i++;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(text, i);
            } else if (c == ';' && depth == 0) {
                return -1;
            } else if (isWordStart(c)) {
                int after = wordEnd(text, i);
                if (depth == 0 && !isNamePart(text, i, after)) {
                    String word = text.substring(i, after).toUpperCase(Locale.ENGLISH);
                    if (word.equals("INTO")) { //$NON-NLS-1$
                        return after;
                    }
                    if (TSQL_SELECT_LIST_END_WORDS.contains(word)) {
                        return -1;
                    }
                }
                i = after;
            } else {
                i++;
            }
        }
        return -1;
    }

    /**
     * In the T-SQL family, whether the statement starting at {@code from} (after spaces and comments) writes, and writes
     * only objects that live in the session alone: local temporary tables and table variables ({@link #sessionLocalNameEnd}).
     * Such a statement is not a change for the read-only judgement (user decision 2026-12-13): a reading script keeps its
     * intermediate results there, and no other session sees them. The rule is about the written object, read where each
     * statement names it:
     * <ul>
     *     <li>INSERT [TOP (n) [PERCENT]] [INTO] name, UPDATE [TOP (n) [PERCENT]] name, DELETE [TOP (n) [PERCENT]] [FROM] name,
     *     MERGE [TOP (n) [PERCENT]] [INTO] name;</li>
     *     <li>CREATE TABLE name, ALTER TABLE name (not with SWITCH, which moves the rows into another table), TRUNCATE TABLE
     *     name, DROP TABLE [IF EXISTS] name[, name …];</li>
     *     <li>{@code SELECT … INTO name} ({@link #selectIntoTarget});</li>
     *     <li>WITH: the statement after the CTE list (T-SQL CTE bodies only read).</li>
     * </ul>
     * What else the text writes is judged where it stands: {@link #hasWritingNextHead} judges every INTO
     * ({@code OUTPUT … INTO}) and every statement in parentheses by the same rule. A statement that names its target by an
     * alias ({@code UPDATE a SET … FROM #t a}, {@code DELETE a FROM #t a}) or a CTE ({@code WITH c AS (SELECT … FROM #t)
     * DELETE FROM c}) is not one: the text does not show what the name stands for without resolving it, and T-SQL lets an
     * alias or a CTE name start with # too ({@code redefined}, {@link #getRedefinedNames}). Statements that name the table
     * in another place (CREATE INDEX … ON, CREATE STATISTICS, SET IDENTITY_INSERT, DBCC CHECKIDENT, BULK INSERT) and
     * temporary procedures are not covered. A statement that advances a sequence on the way
     * ({@code INSERT INTO #t SELECT NEXT VALUE FOR s}) is still a change: {@link #isWriting} asks {@link #advancesSequence}
     * besides.
     */
    static boolean writesOnlySessionLocal(@NotNull String text, int from, int nesting, @NotNull Set<String> redefined) {
        int start = skipSpaceAndComments(text, from);
        int end = wordEnd(text, start);
        if (end == start || nesting > MAX_WITH_NESTING) {
            return false;
        }
        String head = text.substring(start, end).toUpperCase(Locale.ENGLISH);
        int name;
        switch (head) {
            case "INSERT", "MERGE" -> name = afterOptionalWord(text, afterTop(text, end), "INTO"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "UPDATE" -> name = afterTop(text, end); //$NON-NLS-1$
            case "DELETE" -> name = afterOptionalWord(text, afterTop(text, end), "FROM"); //$NON-NLS-1$ //$NON-NLS-2$
            case "CREATE", "ALTER", "TRUNCATE", "DROP" -> { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                if (!nextWord(text, end).equals("TABLE")) { //$NON-NLS-1$
                    return false;
                }
                name = wordEnd(text, skipSpaceAndComments(text, end));
            }
            case "SELECT" -> name = selectIntoTarget(text, end); //$NON-NLS-1$
            case "WITH" -> { //$NON-NLS-1$
                int statement = getCteStatementStart(text, end, null);
                return statement >= 0 && writesOnlySessionLocal(text, statement, nesting + 1, redefined);
            }
            default -> {
                return false;
            }
        }
        if (name < 0) {
            return false;
        }
        if (head.equals("DROP")) { //$NON-NLS-1$
            if (nextWord(text, name).equals("IF")) { //$NON-NLS-1$
                name = wordEnd(text, skipSpaceAndComments(text, name));
                if (!nextWord(text, name).equals("EXISTS")) { //$NON-NLS-1$
                    return false;
                }
                name = wordEnd(text, skipSpaceAndComments(text, name));
            }
            while (true) {
                int nameEnd = sessionLocalNameEnd(text, name, redefined);
                if (nameEnd < 0) {
                    return false;
                }
                int next = skipSpaceAndComments(text, nameEnd);
                if (charAt(text, next) != ',') {
                    return true;
                }
                name = next + 1;
            }
        }
        int nameEnd = sessionLocalNameEnd(text, name, redefined);
        return nameEnd >= 0 && !(head.equals("ALTER") && nextWord(text, nameEnd).equals("SWITCH")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The end of the name starting at {@code from} (after spaces and comments) when it names an object of the session, -1
     * otherwise. As SQL Server reads names (SQL Server 2022): a local temporary table is a name whose last part starts with
     * one {@code #} ({@code #t}, {@code [#t]}, {@code "#t"}, {@code #} alone), with up to two parts before it that the server
     * ignores ({@code tempdb..#t}, {@code tempdb.dbo.#t}, {@code dbo.#t}, {@code otherdb.dbo.#t}); a table variable is an
     * unquoted name of one part that starts with one {@code @}. A global temporary table ({@code ##t}), a quoted
     * {@code [@t]} and a name with {@code #} inside ({@code t#1}) are tables other sessions see, and a name of four parts is
     * refused by the server. A {@code #} name the text also defines as an alias or a CTE ({@code redefined}) is not one.
     */
    static int sessionLocalNameEnd(@NotNull String text, int from, @NotNull Set<String> redefined) {
        int i = skipSpaceAndComments(text, from);
        int parts = 0;
        while (true) {
            char c = charAt(text, i);
            boolean quoted = i < text.length() && (c == '[' || c == '"');
            int end;
            String part;
            if (quoted) {
                end = quotedEnd(text, i);
                part = text.substring(i + 1, Math.max(i + 1, end - 1));
            } else if (i < text.length() && isWordStart(c)) {
                end = wordEnd(text, i);
                part = text.substring(i, end);
            } else if (parts > 0 && c == '.') {
                // An empty part: the default schema of tempdb..#t
                end = i;
                part = ""; //$NON-NLS-1$
            } else {
                return -1;
            }
            parts++;
            int next = skipSpaceAndComments(text, end);
            if (charAt(text, next) == '.') {
                i = skipSpaceAndComments(text, next + 1);
                continue;
            }
            boolean temporary = part.startsWith("#") && !part.startsWith("##") //$NON-NLS-1$ //$NON-NLS-2$
                && !redefined.contains(part.toUpperCase(Locale.ENGLISH));
            boolean variable = !quoted && parts == 1 && part.startsWith("@") && !part.startsWith("@@"); //$NON-NLS-1$ //$NON-NLS-2$
            return parts <= MAX_SESSION_LOCAL_NAME_PARTS && (temporary || variable) ? end : -1;
        }
    }

    /**
     * The names starting with {@code #} that the text defines as a table alias or a CTE, upper case, without brackets or
     * quotes. T-SQL lets both start with # (SQL Server 2022 runs {@code UPDATE #x SET … FROM t #x},
     * {@code … FROM apply #x}, {@code … FROM dbo.using #x} and {@code WITH #c AS (SELECT … FROM t) INSERT INTO #c …} on
     * the table, also when a temporary table #x exists), so a written {@code #} name of the same text may stand for a
     * table other sessions see ({@link #sessionLocalNameEnd}). An occurrence outside strings, comments and qualified names
     * refers to a table only where the text shows it ({@link #isTableReferencePosition}); everywhere else (after a string,
     * a number, an operator, any other word, a closing parenthesis, a quoted or qualified name) and before
     * {@code [(columns)] AS (} it defines the name. When in doubt it is a definition and the statement stays refused.
     * Table variables cannot be either (the server refuses an alias or a CTE named {@code @…}).
     */
    @NotNull
    static Set<String> getRedefinedNames(@NotNull String text) {
        Set<String> names = new HashSet<>();
        // Whether a name at the current position refers to a table (isTableReferencePosition)
        boolean reference = false;
        // The previous token when it is an unqualified word (upper case), "TOP)" after TOP (n); empty after anything else
        String previousWord = ""; //$NON-NLS-1$
        // For each open parenthesis, whether it is the one of TOP (n)
        ArrayDeque<Boolean> topParentheses = new ArrayDeque<>();
        // The offsets of the USING words of MERGE statements (getMergeUsingStart)
        Set<Integer> mergeUsings = new HashSet<>();
        // Whether the previous token is a dot: T-SQL allows spaces around the dots of a qualified name (tempdb . dbo . #t)
        boolean afterDot = false;
        int i = 0;
        int length = text.length();
        while (i < length) {
            i = skipSpaceAndComments(text, i);
            if (i >= length) {
                break;
            }
            char c = text.charAt(i);
            if (c == '(' || c == ',') {
                if (c == '(') {
                    topParentheses.push(previousWord.equals("TOP")); //$NON-NLS-1$
                }
                reference = true;
                previousWord = ""; //$NON-NLS-1$
                i++;
            } else if (c == ')') {
                boolean top = !topParentheses.isEmpty() && topParentheses.pop();
                reference = top;
                previousWord = top ? "TOP)" : ""; //$NON-NLS-1$ //$NON-NLS-2$
                i++;
            } else if (c == '\'' || c == '`') {
                i = quotedEnd(text, i);
                reference = false;
                previousWord = ""; //$NON-NLS-1$
            } else if (c == '[' || c == '"' || isWordStart(c)) {
                boolean quoted = c == '[' || c == '"';
                int end = quoted ? quotedEnd(text, i) : wordEnd(text, i);
                String name = quoted ? text.substring(i + 1, Math.max(i + 1, end - 1)) : text.substring(i, end);
                boolean namePart = afterDot || isNamePart(text, i, end) || charAt(text, skipSpaceAndComments(text, end)) == '.';
                if (name.startsWith("#") && !namePart && (!reference || isFollowedByCteBody(text, end))) { //$NON-NLS-1$
                    names.add(name.toUpperCase(Locale.ENGLISH));
                }
                if (quoted || namePart) {
                    reference = false;
                    previousWord = ""; //$NON-NLS-1$
                } else {
                    String word = name.toUpperCase(Locale.ENGLISH);
                    if (word.equals("MERGE")) { //$NON-NLS-1$
                        int using = getMergeUsingStart(text, end);
                        if (using >= 0) {
                            mergeUsings.add(using);
                        }
                    }
                    reference = isTableReferencePosition(word, previousWord, mergeUsings.contains(i));
                    previousWord = word;
                }
                i = end;
            } else {
                reference = false;
                previousWord = ""; //$NON-NLS-1$
                i++;
            }
            afterDot = c == '.';
        }
        return names;
    }

    /**
     * Whether a name right after the unqualified word {@code word} (after {@code previousWord}) refers to a table: one of
     * {@link #TSQL_TABLE_REFERENCE_WORDS}, which are reserved in T-SQL and so are never a table name or an alias, APPLY
     * after CROSS or OUTER, PERCENT after TOP (n), and USING where it follows the target of a MERGE ({@code usingOfMerge}).
     * APPLY and USING are not reserved (SQL Server 2022 creates tables named {@code apply} and {@code using}), so elsewhere
     * they are a table or an alias and the name after them defines an alias. The other positions that refer to a table
     * are an opening parenthesis, a comma and the closing parenthesis of TOP (n) ({@link #getRedefinedNames}).
     */
    private static boolean isTableReferencePosition(@NotNull String word, @NotNull String previousWord, boolean usingOfMerge) {
        return switch (word) {
            case "APPLY" -> previousWord.equals("CROSS") || previousWord.equals("OUTER"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            case "PERCENT" -> previousWord.equals("TOP)"); //$NON-NLS-1$ //$NON-NLS-2$
            case "USING" -> usingOfMerge; //$NON-NLS-1$
            default -> TSQL_TABLE_REFERENCE_WORDS.contains(word);
        };
    }

    /**
     * Whether {@code [(columns)] AS (} follows the name ending at {@code end}: the name of a CTE.
     */
    static boolean isFollowedByCteBody(@NotNull String text, int end) {
        int next = skipSpaceAndComments(text, end);
        if (charAt(text, next) == '(') {
            next = parenthesesEnd(text, next);
        }
        if (!nextWord(text, next).equals("AS")) { //$NON-NLS-1$
            return false;
        }
        return charAt(text, skipSpaceAndComments(text, wordEnd(text, skipSpaceAndComments(text, next)))) == '(';
    }

    /**
     * The offset of the USING of the MERGE whose word ends at {@code end}: after {@code [TOP (n) [PERCENT]] [INTO] target
     * [WITH (hints)] [[AS] alias]}; -1 when USING does not stand there or the word is a hint ({@link #isMergeStatement}:
     * after {@code MERGE JOIN} a table name can follow, {@code … INNER MERGE JOIN using #x} writes the table {@code using}).
     */
    private static int getMergeUsingStart(@NotNull String text, int end) {
        if (!isMergeStatement(text, end)) {
            return -1;
        }
        int target = afterOptionalWord(text, afterTop(text, end), "INTO"); //$NON-NLS-1$
        int i = qualifiedNameEnd(text, target);
        if (i < 0) {
            return -1;
        }
        if (nextWord(text, i).equals("WITH")) { //$NON-NLS-1$
            int open = skipSpaceAndComments(text, wordEnd(text, skipSpaceAndComments(text, i)));
            if (charAt(text, open) != '(') {
                return -1;
            }
            i = parenthesesEnd(text, open);
        }
        i = afterOptionalWord(text, i, "AS"); //$NON-NLS-1$
        if (!nextWord(text, i).equals("USING")) { //$NON-NLS-1$
            int alias = skipSpaceAndComments(text, i);
            char c = charAt(text, alias);
            if (alias < text.length() && (c == '[' || c == '"')) {
                i = quotedEnd(text, alias);
            } else if (alias < text.length() && isWordStart(c)) {
                i = wordEnd(text, alias);
            } else {
                return -1;
            }
        }
        int using = skipSpaceAndComments(text, i);
        return nextWord(text, using).equals("USING") ? using : -1; //$NON-NLS-1$
    }

    /**
     * The end of the name of one to any number of parts (plain or quoted, an empty part allowed after the first) starting
     * at {@code from} after spaces and comments; -1 when no name starts there.
     */
    static int qualifiedNameEnd(@NotNull String text, int from) {
        int i = skipSpaceAndComments(text, from);
        boolean first = true;
        while (true) {
            char c = charAt(text, i);
            int end;
            if (i < text.length() && (c == '[' || c == '"')) {
                end = quotedEnd(text, i);
            } else if (i < text.length() && isWordStart(c)) {
                end = wordEnd(text, i);
            } else if (!first && c == '.') {
                end = i;
            } else {
                return -1;
            }
            first = false;
            int next = skipSpaceAndComments(text, end);
            if (charAt(text, next) != '.') {
                return end;
            }
            i = skipSpaceAndComments(text, next + 1);
        }
    }

    /**
     * The offset after TOP (n) [PERCENT] of a statement that writes rows when it follows from {@code from} on (the
     * parentheses are required there); {@code from} itself otherwise.
     */
    static int afterTop(@NotNull String text, int from) {
        if (!nextWord(text, from).equals("TOP")) { //$NON-NLS-1$
            return from;
        }
        int open = skipSpaceAndComments(text, wordEnd(text, skipSpaceAndComments(text, from)));
        if (charAt(text, open) != '(') {
            return open;
        }
        return afterOptionalWord(text, parenthesesEnd(text, open), "PERCENT"); //$NON-NLS-1$
    }

    /**
     * The offset after {@code word} when it is the next word from {@code from} on; {@code from} itself otherwise.
     */
    static int afterOptionalWord(@NotNull String text, int from, @NotNull String word) {
        return nextWord(text, from).equals(word) ? wordEnd(text, skipSpaceAndComments(text, from)) : from;
    }

    /**
     * The offset after the parenthesis that closes the one at {@code open}, skipping strings, quoted names and comments; the
     * end of the text when it is not closed.
     */
    private static int parenthesesEnd(@NotNull String text, int open) {
        int depth = 0;
        int i = open;
        int length = text.length();
        while (i < length) {
            int skipped = skipSpaceAndComments(text, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            char c = text.charAt(i);
            if (c == '\'' || c == '"' || c == '[') {
                i = quotedEnd(text, i);
                continue;
            }
            if (c == '(' || c == ')') {
                depth += c == '(' ? 1 : -1;
                if (depth == 0) {
                    return i + 1;
                }
            }
            i++;
        }
        return length;
    }

    /**
     * Whether the word from {@code start} to {@code end} is a part of a qualified name (a dot right before or after it).
     */
    static boolean isNamePart(@NotNull String text, int start, int end) {
        return start > 0 && text.charAt(start - 1) == '.' && !endsNumber(text, start - 1) || end < text.length() && text.charAt(end) == '.';
    }

    // The dot of 1. or $1., not of a name
    private static boolean endsNumber(@NotNull String text, int dot) {
        int i = dot;
        while (i > 0 && isDigit(text.charAt(i - 1))) {
            i--;
        }
        boolean digits = i < dot;
        if (i > 0 && text.charAt(i - 1) == '$') {
            i--;
        }
        return digits && (i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1)) && "_$#@.]\"".indexOf(text.charAt(i - 1)) < 0); //$NON-NLS-1$
    }

    /**
     * Whether a T-SQL number or amount of money starts at {@code from}, which is not inside a word.
     */
    static boolean isNumberStart(@NotNull String text, int from) {
        return isDigit(text.charAt(from)) || text.charAt(from) == '$' && isDigit(charAt(text, from + 1));
    }

    /**
     * The end of the T-SQL number starting at {@code from}, as far as the server reads it. It needs no digit after the
     * {@code e} or the {@code 0x}, and no blank before the next statement: {@code SELECT 1eDELETE FROM t} is a SELECT and a
     * DELETE, {@code SELECT 0xUPDATE t SET …} a SELECT and an UPDATE.
     */
    static int numberEnd(@NotNull String text, int from) {
        int i = from;
        if (text.charAt(i) == '0' && (charAt(text, i + 1) | 0x20) == 'x') {
            i += 2;
            while (charAt(text, i) < 0x80 && Character.digit(charAt(text, i), 16) >= 0) {
                i++;
            }
            return i;
        }
        boolean money = text.charAt(i) == '$';
        i = digitsEnd(text, money ? i + 1 : i);
        if (charAt(text, i) == '.') {
            i = digitsEnd(text, i + 1);
        }
        if (!money && (charAt(text, i) | 0x20) == 'e') {
            i++;
            i = digitsEnd(text, charAt(text, i) == '+' || charAt(text, i) == '-' ? i + 1 : i);
        }
        return i;
    }

    private static int digitsEnd(@NotNull String text, int from) {
        int i = from;
        while (isDigit(charAt(text, i))) {
            i++;
        }
        return i;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /**
     * The offset of the first of {@code words} that appears as a word at the top level (outside parentheses, strings and
     * comments) from {@code from} on, or -1.
     */
    private static int topLevelWordStart(@NotNull String text, int from, @NotNull Set<String> words) {
        int depth = 0;
        int i = from;
        int length = text.length();
        while (i < length) {
            i = skipSpaceAndComments(text, i);
            if (i >= length) {
                break;
            }
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
                i++;
            } else if (c == ')') {
                depth--;
                i++;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(text, i);
            } else if (isWordStart(c)) {
                int end = wordEnd(text, i);
                String word = text.substring(i, end).toUpperCase(Locale.ENGLISH);
                if (depth == 0 && words.contains(word)) {
                    return i;
                }
                i = end;
            } else {
                i++;
            }
        }
        return -1;
    }

    /**
     * The upper-case word after spaces and comments from {@code from} on, or an empty string.
     */
    @NotNull
    static String nextWord(@NotNull String text, int from) {
        int start = skipSpaceAndComments(text, from);
        return text.substring(start, wordEnd(text, start)).toUpperCase(Locale.ENGLISH);
    }

    /**
     * The offset after a string or quoted name starting at {@code from} (', ", `, or [ … ]); a doubled closing quote stays
     * inside. An unclosed one ends the text.
     */
    static int quotedEnd(@NotNull String text, int from) {
        char close = text.charAt(from) == '[' ? ']' : text.charAt(from);
        int i = from + 1;
        while (i < text.length()) {
            if (text.charAt(i) == close) {
                if (i + 1 < text.length() && text.charAt(i + 1) == close && close != ']') {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return text.length();
    }

    static boolean isWordStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '@' || c == '#' || c == '$';
    }

    /**
     * The end of the name or keyword starting at {@code from}: letters (any language), digits and {@code _ $ # @}.
     */
    static int wordEnd(@NotNull String text, int from) {
        int i = from;
        if (i < text.length() && !isWordStart(text.charAt(i))) {
            return i;
        }
        while (i < text.length()) {
            char c = text.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '$' && c != '#' && c != '@') {
                break;
            }
            i++;
        }
        return i;
    }

    /**
     * A DROP of any object. JSQLParser ({@link SQLQuery#isDropDangerous()}) cannot read a DROP whose object kind is one
     * of its keywords (DATABASE, USER, TABLESPACE, PROCEDURE, TRIGGER, ...); the LSM parser reads those, as the SWT
     * editor did ({@link SQLObjectOperationRecognizer}). The LSM parser runs only when JSQLParser failed: a statement
     * it read is not a DROP unless it said so, and long scripts are mostly such statements. A DROP in a comment the server
     * runs counts ({@link #getExecutedQuery}); the query window's confirmation of DROP statements uses this check too.
     */
    public static boolean isDrop(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        return isDropStatement(dataSource, syntaxManager, getExecutedQuery(dataSource, query));
    }

    private static boolean isDropStatement(@NotNull DBPDataSource dataSource, @NotNull SQLSyntaxManager syntaxManager, @NotNull SQLQuery query) {
        return query.isDropDangerous()
            || query.getParseError() != null && SQLObjectOperationRecognizer.isDropStatement(dataSource.getSQLDialect(), syntaxManager, query.getText());
    }

    /**
     * GRANT, REVOKE or DENY (SQL Server), read from the first word of the statement after the dialect's statement prefix and
     * leading comments. They change the database's permissions, but neither parser classifies them as a change: JSQLParser 5.3
     * has a {@code Grant} statement that {@link SQLQuery#isMutatingStatement()} does not count, and no REVOKE or DENY; the LSM
     * grammar has none of them.
     */
    private static boolean isPermissionStatement(@NotNull DBPDataSource dataSource, @NotNull SQLQuery query) {
        String text = query.getText();
        return startsWithPermissionWord(text, dataSource.getSQLDialect().getStatementPrefixLength(text));
    }

    /**
     * Whether the text from {@code from} on starts, after spaces and comments, with GRANT, REVOKE or DENY as a whole word
     * (any case; a letter, digit or underscore right after it makes it another word).
     */
    private static boolean startsWithPermissionWord(@NotNull String text, int from) {
        int start = skipSpaceAndComments(text, from);
        for (String word : PERMISSION_WORDS) {
            int end = start + word.length();
            if (text.regionMatches(true, start, word, 0, word.length()) && (end == text.length() || !isWordChar(text.charAt(end)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The offset of the first character from {@code from} on that is not a space, part of a {@code --} line comment or of a
     * closed block comment. One pass with no backtracking, so a long run of spaces or comments costs linear time. An
     * unclosed block comment is not skipped (the text then does not start with a word).
     */
    static int skipSpaceAndComments(@NotNull String text, int from) {
        int i = from;
        int length = text.length();
        while (i < length) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\u000B') {
                i++;
            } else if (c == '-' && i + 1 < length && text.charAt(i + 1) == '-') {
                int lineEnd = text.indexOf('\n', i + 2);
                i = lineEnd < 0 ? length : lineEnd + 1;
            } else if (c == '/' && i + 1 < length && text.charAt(i + 1) == '*') {
                int commentEnd = text.indexOf("*/", i + 2); //$NON-NLS-1$
                if (commentEnd < 0) {
                    return i;
                }
                i = commentEnd + 2;
            } else {
                return i;
            }
        }
        return i;
    }

    private static boolean isWordChar(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_';
    }

    /**
     * The single statements of the elements. Batches of dialects with batch delimiters ({@link SQLScriptBatches}) are
     * split again, because the SQL parser recognizes one statement only. So is any other element with a separator inside:
     * it may be several statements the server runs from one text (PostgreSQL), when the text was selected and run as one
     * statement or the delimiter of the settings is another one. A repeated batch ({@code GO 2}) is the same element
     * several times and is checked once. A statement whose block or bracket has no end comes whole and also in its parts
     * ({@link #addOpenBlockStatements}), and so does a block outside of any routine ({@link SQLQuery#isCompound}).
     */
    @NotNull
    public static List<Statement> getStatements(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull List<? extends SQLScriptElement> elements
    ) {
        boolean batches = syntaxManager.getBatchDelimiters().length > 0;
        Set<SQLQuery> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Statement> statements = new ArrayList<>();
        for (SQLScriptElement element : elements) {
            if (!(element instanceof SQLQuery query) || !seen.add(query)) {
                continue;
            }
            if (!batches) {
                addStatements(dataSource, syntaxManager, query, statements);
                continue;
            }
            String batchText = query.getText();
            for (SQLScriptElement part : SQLScriptParser.extractScriptQueries(
                SQLScriptBatches.createParserContext(dataSource, batchText), 0, batchText.length(), true, false, false)) {
                if (part instanceof SQLQuery statement) {
                    statements.add(new Statement(statement, query.getOffset() + statement.getOffset()));
                    if (statement.hasOpenBlock()) {
                        addOpenBlockStatements(dataSource, syntaxManager, statement, query.getOffset() + statement.getOffset(), statements);
                    }
                }
            }
        }
        return statements;
    }

    private static void addStatements(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull SQLQuery query,
        @NotNull List<Statement> statements
    ) {
        String text = query.getText();
        boolean openBlock = query.hasOpenBlock();
        boolean compound = query.isCompound();
        int separator = text.indexOf(SQLConstants.DEFAULT_STATEMENT_DELIMITER);
        if (separator >= 0 && !text.substring(separator + 1).isBlank() && !TRIGGER_DEFINITION.matcher(text).lookingAt()) {
            List<SQLScriptElement> parts = SQLScriptParser.extractScriptQueries(
                SQLScriptParser.prepareSqlParserContext(dataSource, dataSource.getSQLDialect(), new ServerSeparatorStore(), text),
                0, text.length(), true, false, false);
            if (parts.size() > 1) {
                for (SQLScriptElement part : parts) {
                    // What the parser takes for a command of the app is text for the server here
                    SQLQuery statement = part instanceof SQLQuery partQuery ? partQuery
                        : new SQLQuery(dataSource, part.getText(), part.getOffset(), part.getLength());
                    statements.add(new Statement(statement, query.getOffset() + statement.getOffset()));
                    if (statement.isCompound()) {
                        addCompoundStatements(dataSource, statement, query.getOffset() + statement.getOffset(), statements);
                    } else if (statement.hasOpenBlock()) {
                        addOpenBlockStatements(dataSource, syntaxManager, statement, query.getOffset() + statement.getOffset(), statements);
                    }
                }
                return;
            }
            if (parts.size() == 1 && parts.getFirst() instanceof SQLQuery part) {
                openBlock |= part.hasOpenBlock();
                compound |= part.isCompound();
            }
        }
        statements.add(new Statement(query, query.getOffset()));
        if (compound) {
            addCompoundStatements(dataSource, query, query.getOffset(), statements);
        } else if (openBlock) {
            addOpenBlockStatements(dataSource, syntaxManager, query, query.getOffset(), statements);
        }
    }

    // Adds the statements in a block outside of any routine: its first word doesn't tell what it changes
    private static void addCompoundStatements(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLQuery query,
        int offset,
        @NotNull List<Statement> statements
    ) {
        String text = query.getText();
        for (SQLScriptParser.TextRange part : SQLScriptParser.getCompoundStatements(
            SQLScriptParser.prepareSqlParserContext(dataSource, dataSource.getSQLDialect(), new ServerSeparatorStore(), text))) {
            statements.add(new Statement(new SQLQuery(dataSource, text.substring(part.start(), part.end())), offset + part.start(), true));
        }
    }

    /**
     * Adds the parts of a statement whose block or bracket has no end: the text goes to the server as one, and no parser reads
     * it, so a change behind its first word would not be seen. A part starts at the start of the text, after a separator or
     * after the words that open a block or end a condition, and goes on to the next separator.
     */
    private static void addOpenBlockStatements(
        @NotNull DBPDataSource dataSource,
        @NotNull SQLSyntaxManager syntaxManager,
        @NotNull SQLQuery query,
        int offset,
        @NotNull List<Statement> statements
    ) {
        String text = query.getText();
        int start = -1;
        boolean condition = false;
        for (CodeToken token : getCodeTokens(dataSource, syntaxManager, text)) {
            String word = token.name() && !token.quoted() ? token.text().toUpperCase(Locale.ENGLISH) : ""; //$NON-NLS-1$
            boolean separator = !token.name() && token.text().equals(SQLConstants.DEFAULT_STATEMENT_DELIMITER);
            if (separator || (start < 0 || condition) && BEFORE_BLOCK_STATEMENT.contains(word)) {
                if (start >= 0) {
                    statements.add(new Statement(new SQLQuery(dataSource, text.substring(start, token.start())), offset + start));
                }
                start = -1;
                condition = word.equals("DECLARE"); //$NON-NLS-1$
            } else if (start < 0) {
                start = token.start();
                condition |= BLOCK_CONDITION_HEADS.contains(word);
            }
        }
        if (start >= 0) {
            statements.add(new Statement(new SQLQuery(dataSource, text.substring(start)), offset + start));
        }
    }

    /**
     * The parser's settings without the user's: statements end at the separator of the servers only.
     */
    private static final class ServerSeparatorStore extends SimplePreferenceStore {
        private ServerSeparatorStore() {
            setValue(ModelPreferences.SCRIPT_STATEMENT_DELIMITER, SQLConstants.DEFAULT_STATEMENT_DELIMITER);
            setValue(ModelPreferences.SCRIPT_STATEMENT_DELIMITER_BLANK, ModelPreferences.SQLScriptStatementDelimiterMode.ONLY_SEPARATOR.getName());
        }

        @Override
        public void save() {
            // Never stored
        }
    }
}
