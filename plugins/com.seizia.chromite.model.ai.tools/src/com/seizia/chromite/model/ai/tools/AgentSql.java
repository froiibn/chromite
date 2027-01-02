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
import com.google.gson.JsonObject;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.ext.postgresql.model.PostgreExecutionContext;
import com.seizia.chromite.ext.postgresql.model.jdbc.PostgreParameterTypes;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AIPendingTransaction;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolArgumentException;
import com.seizia.chromite.model.ai.agent.AIToolCallContext;
import com.seizia.chromite.model.ai.agent.AIToolExecutor;
import com.seizia.chromite.model.ai.agent.AIToolRowChange;
import com.seizia.chromite.model.ai.tools.internal.AIToolsMessages;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCServerTransaction;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.SessionStatementGuard;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionRestore;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionStart;
import com.seizia.chromite.model.impl.data.formatters.DateTimeDataFormatter;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.qm.meta.QMMConnectionInfo;
import com.seizia.chromite.model.runtime.DBRBlockingObject;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsPreview;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsQuery;
import com.seizia.chromite.model.sql.exec.SQLBatchErrors;
import com.seizia.chromite.model.sql.exec.SQLUncommittedChanges;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSInstanceLazy;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import org.jkiss.utils.CommonUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * SQL execution of agent tools: an isolated execution context per connection, database and schema, read-only protection,
 * and cancellation.
 *
 * 설계(docs/chromite/ai-agent.md "실행 문맥", "읽기 전용 보호"):
 * <ul>
 *     <li>문맥: 연결(그리고 {@code database} 인수)마다 {@code openIsolatedContext}로 연 에이전트 전용 문맥의 작은 풀(최대 {@value #MAX_CONTEXTS}개).
 *     사용자 쿼리 창과 탐색기 문맥을 건드리지 않으므로 자동 커밋·읽기 전용 상태를 마음대로 바꾸고 되돌릴 수 있다. PostgreSQL처럼 DB마다 인스턴스가
 *     다르면 그 DB의 인스턴스에서 열고, SQL Server·MySQL처럼 한 인스턴스면 연 문맥의 기본 DB를 바꾼다. 한 문맥은 잠금으로 한 번에 한 호출만 쓴다.
 *     문맥이 하나뿐이면 잠금에 걸린 쓰기(예: 블로킹된 CREATE INDEX) 하나가 그 연결의 모든 진단과 취소 확인을 막는다(2026-11-07 시험에서 확인).
 *     그래서 바쁜 문맥이 있으면 새 문맥을 연다. 쓰기는 열린 트랜잭션이 있는 문맥을 이어서 써야 하므로 그 문맥을 기다리고, 읽기는 그 문맥이 비어
 *     있으면 그것을(아직 커밋하지 않은 변경이 보이게), 아니면 다른 문맥을 쓴다.</li>
 *     <li>시작하는 곳: 모든 호출은 자기 자리({@code database} 인수, 없으면 setCurrentDatabase의 값, 그것도 없으면 연결의 기본 DB·스키마)에서 시작한다.
 *     SQL이 세션을 옮긴 것({@code USE}, {@code SET search_path}, {@code ALTER SESSION SET CURRENT_SCHEMA})은 그 호출에만 남는다. 뒤 호출까지 남기면
 *     풀의 어느 세션을 받느냐에 따라 호출이 다른 DB에서 돌고, DB를 정한 호출도 다른 DB에서 쓴다. 그래서 세션마다 처음 놓인 자리
 *     ({@link AgentContext#home})를 기억하고 호출마다 서버에 물어 다르면 되돌린다({@link #applyPlace}). 되돌리지 못하면 트랜잭션이 없는 세션은
 *     버리고 새로 열고, 있으면 거절한다(끝내지 않는다). 옮긴 SQL의 결과에는 그 사실을 알린다({@link #noteMoved}).</li>
 *     <li>스키마를 정한 호출(setCurrentDatabase, 라이브러리 쿼리의 {@code @schema})은 스키마마다 자기 풀을 쓴다. 세션 하나에 자리가 하나라야
 *     되돌릴 곳이 정해지고, 번갈아 부르는 호출이 세션을 옮기지 않는다. 문장을 보내기 전에 세션이 정말 그곳인지 서버에 묻고 아니면
 *     거절한다({@link #applyPlace}).</li>
 *     <li>연결이 다시 이어지면 데이터 소스 객체가 바뀐다. 문맥의 데이터 소스가 지금 연결의 것과 다르거나 끊겼으면 새로 연다.</li>
 *     <li>실행은 JDBC를 직접 쓴다({@link JDBCSession#getOriginal()}). 여러 결과 집합, 서버 메시지(SQLWarning: SQL Server PRINT,
 *     SET STATISTICS IO/TIME), 실행 중 취소를 DBeaver 문장 래퍼보다 직접 다루기 쉽다.</li>
 *     <li>배치의 부분 실패(docs/chromite/ai-agent.md "배치의 부분 실패"): {@link Runner#execute}는 오류가 나도 결과를 끝까지 읽는다. SQL Server는
 *     문장 오류 뒤에도 배치의 나머지를 실행하므로, 첫 오류에서 멈추면 이미 실행된 뒤 문장(DML 포함)이 결과에서 사라져 모델과 사용자는 "실패"만 보고
 *     다시 실행할 수 있다. 오류 뒤를 계속 읽을지는 쿼리 창과 같은 규칙({@link SQLBatchErrors#canReadPast})이다. 오류와 함께 다른 결과가 있으면
 *     {@link PartialResultException}으로 모든 결과·행 수·오류를 순서대로 넘기고, {@link #run}이 그 호출 뒤의 트랜잭션 상태(열림, 자동 커밋으로
 *     이미 커밋됨, 롤백됨)를 덧붙인다. 오류 때문에 트랜잭션을 커밋·롤백하지 않는다(읽기 전용·측정 호출의 원래 롤백과 ATOMIC의 자기 트랜잭션 롤백만 그대로).</li>
 *     <li>트랜잭션 안전(사용자 규칙 2026-11-07, docs/chromite/ai-agent.md "트랜잭션 안전"): 열린 트랜잭션을 조용히 커밋·롤백하지 않는다.
 *     에이전트 문맥은 연결의 기본 커밋 방식을 그대로 쓰고, 쓰기 뒤에 DB에 직접 물어({@link #isTransactionOpen}: 쿼리 창과 같은
 *     방언의 질의 {@link JDBCTransactionProbe}) 무언가를 쥔 트랜잭션을 {@code pending}으로 기록한다. 자동 커밋 문맥에서 runSql로
 *     BEGIN TRAN을 연 경우도 포함한다. 커밋·롤백은 {@link #endTransaction}만 한다
 *     (확인을 거친 commitTransaction/rollbackTransaction, 또는 실행기의 Commit/Roll back 답). 서버의 오류나 끊긴 세션이 그 트랜잭션을
 *     끝냈으면 자리를 적어 두고({@link #lostTransactions}) 다음 쓰기를 한 번 거절한다. 모델은 앞 변경이 아직 열려 있다고 알 수 있고, 그 쓰기는
 *     혼자 커밋된다.</li>
 *     <li>{@link Mode#READ_ONLY}: 열린 트랜잭션이 없으면 자동 커밋 끔, 읽기 전용 트랜잭션(PostgreSQL {@code setReadOnly}, MySQL/MariaDB·Oracle
 *     {@code SET TRANSACTION READ ONLY}), 끝나면 롤백(쓴 것이 없어 잃는 것이 없음). 열린 트랜잭션이 있으면 그 안에서 읽는다. PostgreSQL, MySQL, MariaDB에서는
 *     저장점까지 되돌려 읽기의 오류나 숨은 쓰기가 그 트랜잭션에 남지 않게 한다({@link #runUndone}). 바깥 트랜잭션은 끝내지 않는다.
 *     {@link Mode#METADATA}: 에이전트 문맥에서는 READ_ONLY와 같고, 모델·사용자의 글을 보내지 않으므로 공유 세션에서도 실행한다(아래).
 *     {@link Mode#NATIVE}: 문맥의 커밋 방식 그대로(runSql, runScript, BACKUP 같은 트랜잭션 밖 명령). {@link Mode#ATOMIC}: 자동 커밋 문맥이면
 *     호출 전체를 한 트랜잭션으로 묶어 끝에 커밋, 수동 커밋 문맥이면 그대로 실행하고 열어 둔다(행 편집, 가져오기, 복사).</li>
 *     <li>에이전트의 열린 트랜잭션 안에서 실행하는 호출은(PostgreSQL) 먼저 통계 스냅숏을 비운다({@link #clearStatisticsSnapshot}).
 *     PostgreSQL은 트랜잭션에서 처음 읽은 {@code pg_stat_activity}·통계 뷰를 트랜잭션이 끝날 때까지 그대로 돌려주어, 진단 도구가 그 뒤에 생긴
 *     세션과 대기를 보지 못한다(Activity Monitor 잠금 탭과 같은 원인, docs/chromite/swing-admin-tools.md "모니터링 연결의 커밋 방식").
 *     열린 트랜잭션이 없는 읽기는 호출마다 새 트랜잭션이라 해당하지 않는다.</li>
 *     <li>취소: 실행 중 문장을 연결별로 기록해 {@code cancelQuery}가 취소하고, 모니터에도 블록으로 등록해 MCP 취소 알림·채팅 중지가 같은
 *     문장을 취소한다. 취소는 쿼리 창 문장과 같은 문맥의 취소 관문({@link JDBCExecutionContext#sendCancel})을 지나 문장이 아직 실행 중일
 *     때만 {@link Statement#cancel()}로 간다({@link StatementBlock}). 문장의 실행부터 결과를 다 읽을 때까지가 관문이 추적하는 호출 하나다.
 *     끝은 관문에서 기다리므로 보내는 중인 취소가 같은 세션의 다음 호출(다음 문장, 읽기 호출의 롤백·자동 커밋 복원, 트랜잭션 확인 질의)에
 *     닿지 않는다(docs/chromite/transactions.md "늦은 취소"). 그 구간은 문맥의 실행 중인 문장이기도 해서(#161,
 *     {@link JDBCExecutionContext#statementExecuteStarted}) 다른 세션의 문장이 연결을 쓰는 동안 문장은 드라이버가 아니라 앱에서 기다리고,
 *     "단일 연결 사용" 연결의 호출은 첫 드라이버 호출 전에도 기다린다({@link Runner#awaitConnection}, Oracle은 문장을 열 때 연결 잠금을 기다림).
 *     기다리는 동안의 취소는 기다림을 끝내고 문장·호출을 실행하지 않는다. 드라이버의 취소는 구간 안의 문장, 곧 연결이 실행하는 문장에만 가서
 *     에이전트 취소가 사용자 쿼리 창의 문장을, 쿼리 창 중지가 에이전트 문장을 멈추지 않는다(앱 변경 308, 309).</li>
 *     <li>"단일 연결 사용" 연결은 격리 문맥을 열 수 없어 기본 문맥을 쓴다. 이때는 사용자 트랜잭션을 건드리지 않도록 자동 커밋을 바꾸지 않는다.
 *     그 세션에는 읽기 전용 트랜잭션도 롤백할 자기 트랜잭션도 없어 읽기 보호가 분류기 하나뿐인데, 분류기는 글만 보므로 쓰는 함수를 부르는
 *     SELECT를 읽기로 본다. 그래서 그 세션에서는 SQL을 보내는 읽기·측정 호출({@link Mode#READ_ONLY}, {@link Mode#ROLLBACK})을 실행하지 않고
 *     거절한다({@link #sharedSessionReadRefusal}, 사용자 결정 2026-12-22). 드라이버 메타데이터·연결 값과 시스템 뷰의 고정 질의만 읽는 호출
 *     ({@link Mode#METADATA}), 사용자가 확인하는 쓰기({@link Mode#NATIVE}, {@link Mode#ATOMIC})는 그대로 실행한다. 전에는 읽기를 실행해
 *     쓰는 함수를 부르는 SELECT가 사용자 세션에서 썼고, 롤백에 기대어 쓰는 호출만 거절했다. 호출 뒤에는 그 세션의 트랜잭션을 쿼리 창과 같은
 *     규칙으로 DB에 물어 기록하고(상태 줄·Query 메뉴·getTransactionStatus가 보게), 결과에 열림을 알린다. 에이전트 세션은 기록을 끄므로,
 *     수동 커밋이면 먼저 호출이 실행한 문장을 기록에 알린다({@link #recordSharedWork}, {@code QMUtils.handleUnloggedWork}): DB에 물을 수 없는 연결(방언의 질의가 없는 SQLite)은
 *     상태를 문장으로 정하는데, 알리지 않으면 남긴 변경이 "트랜잭션 없음"으로 보이고 끊기·종료가 묻지 않았다. 쿼리 관리자 행이나
 *     트랜잭션 로그 줄은 만들지 않는다(기록을 끈 세션의 규칙). 문장은 쿼리 창과 같은 기준으로 센다: 읽기는 읽기(사용자 SELECT처럼
 *     "확인할 수 없는 트랜잭션"), 변경·행 수·오류는 변경. 문장의 끝에는 문장의 글과 오류를 문맥에 넘긴다. 그 문장이 트랜잭션을
 *     끝냈으면 문맥이 끝을 글대로 커밋·롤백으로 기록하며(SQLite는 드라이버가 다음 트랜잭션을 스스로 시작하므로 엔진이 자동 커밋이 되어 문맥이
 *     먼저 다시 시작한다, 다른 DB는 COMMIT·ROLLBACK 하나뿐인 글이 성공했을 때만), 알림은 마지막 끝 뒤의 문장만 센다(끝난 트랜잭션의
 *     문장을 새 트랜잭션에 세지 않도록). 그 트랜잭션은 사용자 쿼리 창의 것이기도 하므로 에이전트의 커밋·롤백 도구는 끝내지
 *     않고 사용자에게 맡긴다. 세션의 커밋 방식을 바꾸거나 트랜잭션을 열어 롤백하는 방법은 쓰지 않는다: 그 세션은 사용자의 것이다.
 *     같은 이유로 그 세션의 DB·스키마도 바꾸지 않는다. 호출의 {@code database} 인수나 setCurrentDatabase의 값이 세션의 지금 DB·스키마와
 *     다르면(바꿔야 하면) 실행하지 않고 거절한다. 같으면 바꿀 것이 없어 그대로 실행한다. 규칙은 모든 도구가 지나는 {@link #run} 한 곳에
 *     있다. 전에는 DB가 조용히 무시되고(지금 DB에서 실행) 스키마는 쿼리 창들의 기본 스키마를 바꿨다(PostgreSQL, SQL Server·MySQL은 무시).</li>
 *     <li>유휴 연결 닫기: 에이전트 문장은 쿼리 관리자에 기록되지 않으므로 사용 중 여부와 마지막 사용 시각({@link #isInUse},
 *     {@link #getLastUseTime})을 {@link AgentSessionsService}로 알린다. 열린 트랜잭션이 있거나 실행 중인 연결은 닫히지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성
 * - 2026-11-07 열린 트랜잭션의 DB 목록({@link #getPendingTransactionDatabases})과 확인 대화상자용 지역화된 설명
 *   ({@link #pendingAgentTransaction})을 나눔. 모델에 돌려주는 {@link #getPendingTransactions}는 영어 그대로
 *   (docs/chromite/swing-l10n.md "남은 한국어 문구 정리")
 * - 2026-11-07 유휴 연결 닫기용 사용 중 여부와 마지막 사용 시각 (docs/chromite/idle-transactions.md "유휴 연결 닫기")
 * - 2026-11-07 격리 문맥 이름을 기능의 공식 이름 "Chromite Agent"로 바꿈. 서버 세션 목록의 프로그램 이름에 보이는 값이다
 *   (docs/chromite/ai-agent.md "명칭", "실행 문맥")
 * - 2026-11-08 열린 에이전트 트랜잭션 안의 호출은 PostgreSQL 통계 스냅숏을 먼저 비움(docs/chromite/ai-agent.md "실행 문맥")
 * - 2026-11-08 DB에 묻는 질의를 모델 계층의 방언 질의({@link JDBCTransactionProbe})로 옮김. SELECT만 한 MySQL의 INNODB_TRX 행이나
 *   SQL Server 암시적 트랜잭션처럼 쥔 것 없는 트랜잭션은 열림이 아니고, 자동 커밋 문맥의 명시적 트랜잭션은 열림이다. 자동 커밋 문맥의
 *   커밋·롤백은 COMMIT/ROLLBACK 문장, 중첩 BEGIN TRAN은 끝까지 커밋 (docs/chromite/ai-agent.md "트랜잭션 안전")
 * - 2026-11-12 배치 중간의 오류에서 결과 읽기를 멈추지 않음: 오류 앞의 결과와 오류 뒤에 실행된 문장(SQL Server)이 도구 결과에서 사라졌다.
 *   모든 결과·행 수·오류를 순서대로 담은 {@link PartialResultException}과 호출 뒤 트랜잭션 상태 (docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-11-12 "단일 연결" 연결(격리 문맥 없음): 호출 뒤 공유 세션의 트랜잭션을 쿼리 창과 같은 규칙으로 DB에 묻고 기록함
 *   ({@code QMUtils.refreshTransactionState}). 그 세션에 남은 일을 "열린 트랜잭션 없음"으로 알리던 것을 고침. 그 트랜잭션은 사용자의 것이기도
 *   해서 pending으로 두지 않고, commitTransaction/rollbackTransaction도 끝내지 않는다 (docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-11-12 "단일 연결" 연결에서 {@link Mode#ROLLBACK} 호출을 거절함(앱 변경 #91). 공유 세션 분기가 모드를 적용하지 않아 실제 계획을 구한
 *   UPDATE가 사용자 세션에서 실행·커밋됐다 (docs/chromite/ai-agent.md "공유 세션에서 롤백에 기대는 호출")
 * - 2026-11-13 "단일 연결" 연결에서 DB·스키마를 바꿔야 하는 호출을 거절함(앱 변경 #94, {@link #sharedSessionRefusal}). {@code database}가
 *   조용히 무시되고 setCurrentDatabase의 {@code schema}가 쿼리 창의 기본 스키마를 바꿨다(PostgreSQL) (docs/chromite/ai-agent.md "공유 세션의 DB·스키마")
 * - 2026-11-13 공유 세션의 DB 이름이 대소문자만 다르면 격리 경로와 같은 찾기({@link #open}의 {@code getChild})로 세션의 DB가 될 때만 통과
 *   ({@link #isSessionDatabase}). 이름이 대소문자를 가리는 서버에서 다른 DB를 그 DB인 것처럼 실행할 수 있었다(#94 검토 후속)
 * - 2026-12-07 문장 취소(채팅 중지, MCP 취소 알림, {@code cancelQuery})가 문맥의 취소 관문을 지남({@link StatementBlock}): 문장이 아직
 *   실행 중일 때만 보내고, 문장의 끝은 보내는 중인 취소가 돌아올 때까지 기다린다. 전에는 {@link Statement#cancel()}을 바로 불러, 문장이 끝난
 *   뒤 도착한 MariaDB {@code KILL QUERY}가 같은 세션의 다음 문장을 멈췄다 (앱 변경 303, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-07 문장의 구간을 호출 세션의 실행 중인 문장으로 문맥에 알리고, 다른 세션의 문장 뒤에서 기다리는 문장에는 취소를 보내지 않음
 *   ({@link StatementBlock}, #161 규칙). "단일 연결 사용" 연결에서 에이전트 취소(세 경로 모두)가 사용자 쿼리 창의 문장을 멈추고, 쿼리 창 중지가
 *   에이전트 문장을 멈췄다(PostgreSQL·MariaDB) (앱 변경 308, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-08 다른 세션의 문장 뒤에서는 문장이 앱에서 기다리고({@link StatementBlock#started}), 공유 세션의 호출은 첫 드라이버 호출 전에,
 *   {@link Runner}의 문장은 문장을 열기 전에도 기다림({@link Runner#awaitConnection}, Oracle은 문장을 열 때 연결 잠금을 기다림).
 *   세 경로의 취소가 기다림을 끝내 문장·호출이 실행되지 않는다. 전에는 드라이버의 연결 잠금에서 기다리는 문장에 취소를 보내지 않아, 취소한 문장(쓰기 포함)이 앞 문장이 끝난 뒤 실행되고 호출은 정상 결과를 돌려줬다. {@link Runner#track}은
 *   기다림이 취소되면 {@link SQLException}을 던진다 (앱 변경 309, docs/chromite/transactions.md "기다리는 문장의 취소")
 * - 2026-12-08 {@link #endTransaction}의 커밋과 {@link #runAtomic}의 커밋은 드라이버가 트랜잭션이 오류로 중단됐다고 하면 보내지 않는다
 *   ({@link JDBCTransactionProbe#isAborted}). PostgreSQL은 중단된 트랜잭션의 커밋을 롤백하고 성공으로 답해, commitTransaction이 "끝냄"으로
 *   답했다. commitTransaction은 실패하고 트랜잭션은 열린 채 남으며, 원자 호출은 다른 실패처럼 롤백한다 (앱 변경 287,
 *   docs/chromite/ai-agent.md "트랜잭션 안전")
 * - 2026-12-10 "단일 연결 사용" 연결의 수동 커밋 세션에서 호출이 실행한 문장을 기록에 알림({@link #recordSharedWork}). 방언의 질의가 없는
 *   SQLite에서 에이전트의 UPDATE가 상태 줄에 보이지 않고, commitTransaction이 상태를 답하며, 끊기·종료가 묻지 않아 변경을 잃었다
 *   (앱 변경 314, docs/chromite/ai-agent.md "공유 세션의 작업과 기록")
 * - 2026-12-10 문장의 끝에 글과 오류를 문맥에 넘기고({@link Runner}의 {@code endTracking}), 문장이 트랜잭션을 끝냈다는 답이면
 *   {@link #recordSharedWork}가 그 뒤 문장만 셈. SQLite에서 에이전트의 COMMIT·ROLLBACK 뒤 엔진이 자동 커밋이 되어 뒤 사용자 문장이
 *   모르게 커밋됐고, 끝을 고친 뒤에도 COMMIT이 변경으로 세어 빈 새 트랜잭션이 열림·"not committed"로 보였다. 도구가 스스로 실행한 문장
 *   ({@link Runner#track})은 글이 없어 끝이 있으면 롤백으로 기록된다 (앱 변경 315, docs/chromite/transactions.md
 *   "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN")
 * - 2026-12-14 {@link Mode#ROLLBACK}의 설명이 롤백이 되돌리지 못하는 것은 남는다고 말함(앱 변경 340, docs/chromite/ai-agent.md
 *   "실제 계획 측정의 롤백이 되돌리지 못하는 것")
 * - 2026-12-15 {@link Mode#ROLLBACK}의 설명과 "단일 연결"의 거절 글에 MariaDB·MySQL 데이터 변경의 예상 계획을 넣음(앱 변경 348,
 *   docs/chromite/ai-agent.md "MariaDB·MySQL 데이터 변경의 예상 계획")
 * - 2026-12-15 주석만: 문맥이 문장의 끝을 기록하는 DB가 SQLite만이 아님(물어볼 수 없는 DB의 COMMIT·ROLLBACK 하나뿐인 글)을 적음
 *   (앱 변경 352, docs/chromite/transactions.md "보낸 텍스트 안의 끝")
 * - 2026-12-15 {@link Runner#getSession}: 그 밖의 DB의 계획기가 에이전트 문맥의 {@link Mode#ROLLBACK} 호출 안에서 계획함(앱 변경 351). 전에는
 *   연결의 기본 문맥에서 보호 없이 계획했다. {@link Mode#ROLLBACK} 호출 동안 자동 커밋 문맥의 기록도 수동 커밋으로 둠({@link #recordManualCommit}):
 *   드라이버에서만 자동 커밋을 끄면 기록은 자동 커밋으로 남아, 기록을 보고 수동 커밋 세션을 거절하는 계획기(SAP HANA, Exasol)가 자동 커밋
 *   연결에서 거절한다 (docs/chromite/ai-agent.md "드라이버 계획기의 예상 계획")
 * - 2026-12-20 {@link #open}의 {@code database}와 {@link #applySchema}의 스키마를 모델에서 찾지 못하면 연결의 목록(스키마는 그 데이터베이스)을
 *   한 번 새로 고친 뒤 다시 찾음({@link AgentModelLookup}). 연결한 뒤 만든 데이터베이스는 "not found"였고, 새 스키마로의 setCurrentDatabase는
 *   성공으로 답하고 스키마를 바꾸지 않았다 (결함 575, docs/chromite/ai-agent.md "모델에서 이름 찾기")
 * - 2026-12-21 {@link Runner#queryPage}의 쪽 크기를 쪽 전체(offset, nextOffset, 서버 메시지, 도구의 멤버)로 잼({@link AgentJson.Rows#page}).
 *   전에는 행만 세어 쪽이 1 MB를 넘었고, 실행기가 끝 행을 빼도 {@code nextOffset}이 그 행을 지나갔다 (결함 651, docs/chromite/ai-agent.md "결과 자르기")
 * - 2026-12-22 "단일 연결" 연결의 공유 세션에서 {@link Mode#READ_ONLY}·{@link Mode#ROLLBACK} 호출을 모두 거절함({@link #sharedSessionReadRefusal},
 *   작업 692, 사용자 결정). 쓰는 함수를 부르는 SELECT({@code SELECT f()})가 읽기로 실행되어 사용자 세션에서 썼다. 메타데이터만 읽는 호출은
 *   {@link Mode#METADATA}로 남김. 롤백에 기대는 호출만의 거절 글과 그 오버로드를 지우고, 공유 세션에서 읽기 호출이 없어진
 *   {@link #recordSharedWork}의 실패 인수를 지움 (docs/chromite/ai-agent.md "단일 연결 연결의 읽기 도구")
 * - 2026-12-24 배치 단계의 오류 글에서도 연결 문자열의 비밀번호를 가림({@link AISecretMask}): 서버의 오류가 원격 서버의 연결 문자열을 담을 수 있다
 *   (작업 703, docs/chromite/ai-agent.md "저장된 비밀번호 가리기")
 * - 2026-12-26 라이브러리 쿼리의 DB·스키마에서 실행({@link #runInPlace})하고 그곳인지 확인({@link #applyPlace}), 문맥 풀을 스키마마다 나눔: 지운
 *   setCurrentDatabase의 스키마가 세션에 남았고, SQL Server에서 바꿀 수 없는 스키마를 조용히 무시했다. 공유 세션은 대소문자만 다른 스키마를 같다고
 *   보지 않음. 라이브러리 쿼리의 값은 PostgreSQL에서 앱처럼 묶음({@link PostgreParameterTypes}) (작업 743, docs/chromite/ai-agent.md
 *   "Query Library 매개변수")
 * - 2026-12-26 모든 호출이 자기 자리에서 시작함({@link AgentContext#home}, {@link #applyPlace}): 앞 호출의 USE가 세션에 남아 {@code database} 인수를
 *   준 호출도 옮긴 DB에서 읽고 썼다. 풀의 키는 소문자로 바꾼 이름이 아니라 모델이 찾은 DB의 이름({@link #findDatabase}): 대소문자를 가리는
 *   서버에서 {@code Sales}와 {@code sales}가 한 세션을 썼다. DB를 바꿀 수 없는 드라이버에서는 다른 DB를 조용히 무시하지 않고 거절함
 *   (작업 747, docs/chromite/ai-agent.md "호출이 시작하는 DB와 스키마")
 * - 2026-12-26 공유 세션에서 다른 세션이 결과를 읽는 동안의 취소({@link StatementBlock}): 버리지 않고 문맥이 미뤘다가 보낸다
 *   (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 드라이버가 글 없이 던진 오류도 결과에 말로 적음({@link AIToolExecutor#getMessage}) (작업 773)
 * - 2026-12-27 쓰는 호출의 확인 질문이 그 호출이 쓸 세션에서 행을 세고 되돌리기 스크립트를 저장함({@link RowChange}). 저장한 뒤에는 그 세션을 쥔 채
 *   실행한다({@link #runChange}). 에이전트 문장은 쿼리 관리자에 없으므로 열린 트랜잭션과 다음 트랜잭션의 설정을 문맥마다 기억해 넘긴다. 세션을
 *   기다리는 동안의 취소는 기다림을 끝낸다 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 연결이 끊긴 세션을 풀에서 빼고({@link #discard}) 다음 호출은 새 세션에서 실행함. 전에는 다시 연결할 때까지 모든 호출이 실패했다. 끊긴 호출의
 *   결과는 아는 것만 말한다({@link #describeLostSession}): 서버가 커밋한 UPDATE를 "열린 트랜잭션에 있고 커밋되지 않음"(MariaDB·SQL Server)이나 "모두
 *   롤백됨"(PostgreSQL)이라고 했다. 답이 오지 않은 커밋은 실패가 아니라 모른다고 답한다. 롤백이 실패한 호출의 세션은 자동 커밋으로 되돌리지 않고 끊는다
 *   ({@link #rollbackOwn}) (작업 806, docs/chromite/ai-agent.md "연결이 끊긴 호출")
 * - 2026-12-27 자동 커밋에서 에이전트가 BEGIN으로 연 트랜잭션이 있으면 {@link Mode#ATOMIC} 호출도 그 안에서 실행함({@link #runWithoutOwnTransaction}).
 *   전에는 그 트랜잭션을 이어받아 호출 끝의 커밋이 에이전트의 앞 변경까지 묻지 않고 커밋했고, 실패하면 함께 롤백했다. SQLite의 BEGIN도 알아봄
 *   ({@link #isTransactionOpen}). 열린 트랜잭션에서 실패한 호출의 결과가 무엇이 남았는지 말함 (작업 815, docs/chromite/ai-agent.md
 *   "BEGIN으로 연 트랜잭션 안의 호출")
 * - 2026-12-27 오류와 함께 끝난 에이전트 트랜잭션(교착 상태, SQL Server XACT_ABORT)을 결과가 말함({@link #describeTransaction}): 서버가 롤백한 앞
 *   변경을 "이미 커밋됨"이라고 했고, 읽기가 끝낸 트랜잭션은 열린 것으로 남았다. "단일 연결"에서 실패한 {@link Mode#ATOMIC} 호출의 결과에도
 *   트랜잭션 상태를 붙임 (작업 817, docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-12-27 열린 트랜잭션에서 도구가 스스로 거부한 호출({@link PartialResultException#refusal})의 안내가 PostgreSQL이 트랜잭션을 중단했다고
 *   하지 않음. 실패한 문장이 없어 트랜잭션은 그대로 커밋할 수 있다 (작업 822, docs/chromite/ai-agent.md "키 하나는 한 행")
 * - 2026-12-27 스크립트 안에서 연 트랜잭션이 오류와 함께 끝났으면({@link #TRANSACTION_ENDED_AT}) 롤백된 문장을 "이미 커밋됨"이라고 하지 않음
 *   (작업 830, docs/chromite/ai-agent.md "배치의 부분 실패")
 * - 2026-12-27 공유 세션의 쓰는 호출 뒤 세션의 DB·스키마를 다시 읽음: {@code USE}가 옮긴 것을 모델이 몰라 탐색기가 다른 DB의 개체를 삭제했다
 *   (작업 855, docs/chromite/ai-agent.md "공유 세션의 DB·스키마")
 * - 2026-12-27 자동 커밋에서 취소된 문장이 적용되었을 수 있으면 결과가 말함({@link Runner#checkAnswer}): SQL Server의 드라이버는 끝난 문장에도 취소
 *   오류를 내는데 그 문장에 대해서는 아무 말도 없었다 (작업 907, docs/chromite/ai-agent.md "답 없이 끝난 문장")
 * - 2026-12-27 {@link #cancelRunning}이 실행 중인 스크립트도 끝냄({@link #runScript}). 전에는 문장만 멈춰, 오류를 무시하는 스크립트가 다음 문장으로 갔다
 *   (작업 910, docs/chromite/ai-agent.md "취소된 스크립트")
 * - 2026-12-28 공유 세션에서 {@code SET autocommit}이 바꾼 방식을 사용자의 창이 따름({@link JDBCExecutionContext#takeTypedCommitMode}). 창은 자동 커밋을
 *   보이는데 세션은 수동 커밋이어서, 사용자의 다음 변경이 커밋되지 않은 채 보이지 않았다 (작업 988, docs/chromite/transactions.md "입력한 SET autocommit")
 * - 2026-12-28 Query Library의 날짜 매개변수를 {@link AgentValues#bindDate}로 묶고, {@code java.sql}에 없는 날짜를 옮기지 않음
 *   (작업 1008, docs/chromite/missing-times.md)
 * - 2026-12-28 공유 세션에서 사용자의 열린 트랜잭션을 끝내거나 커밋 방식을 바꾸는 글을 실행 전에 거절함({@link SharedSessionRules},
 *   {@link Runner#refuseInSharedSession}). 허용 규칙에서는 묻지도 않고 사용자의 변경을 커밋하거나 롤백했다 (작업 1010, docs/chromite/ai-agent.md
 *   "공유 세션의 트랜잭션을 끝내는 글")
 * - 2026-12-28 공유 세션에서 실패한 문장이 PostgreSQL의 열린 트랜잭션을 중단시키지 않게 저장점으로 지킴({@link Runner#runGuarded}). 없는 열 이름
 *   하나로 사용자의 커밋하지 않은 변경을 잃었다 (작업 1010, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-28 {@link #isSharedSessionTransactionOpen}이 호출마다 적어 두던 표시 대신 그 호출의 세션 상태를 읽음. 표시는 DB 이름마다 따로 남아,
 *   사용자가 커밋한 뒤 다른 이름으로 부른 호출이 계속 열린 트랜잭션이 있다고 답했다 (작업 1062, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-28 공유 세션에서 사용자의 열린 트랜잭션이 호출 중에 끝났으면 결과가 말함. 전에는 SQL Server가 오류에서 롤백한 뒤에도 "커밋을 기다리는
 *   것이 없다"고만 답해 사용자의 변경을 잃은 것을 알 수 없었다 (작업 1062)
 * - 2026-12-28 "단일 연결" 연결에서 세션이 아직 없는 PostgreSQL DB를 부르면 그 DB의 세션을 먼저 엶({@link #open}). 전에는 빈 문맥이 풀에 남아,
 *   앱을 다시 시작할 때까지 그 DB의 모든 호출이 실패했다 (작업 1068, docs/chromite/ai-agent.md "공유 세션의 DB·스키마")
 * - 2026-12-28 서버가 값을 바꿔 저장해서 멈춘 호출의 안내가 어느 행이 남았는지 말함({@link WrittenRows}) (작업 1067, docs/chromite/ai-agent.md
 *   "서버가 바꿔 저장한 값")
 * - 2026-12-28 {@link #refuseSeveralStatements}: 드라이버가 첫 문장의 결과만 주는 DB에서 여러 문장이 든 글을 거절함 (작업 1109, docs/chromite/ai-agent.md
 *   "한 글에 든 여러 문장")
 * - 2026-12-28 SQLite에서 행을 바꾸지 않은 문장은 0행이라고 답함. 앞 문장의 수를 답했다 (작업 1090, docs/chromite/model-fixes.md
 *   "SQLite의 행 수")
 * - 2026-12-28 {@link #catalog}: 조회를 판단하기 전에 같은 자리의 세션에서 이름이 함수인지 물음. {@link Runner#isErrorKept}는 그 물음의
 *   실패가 열린 트랜잭션을 망칠 수 있는지 답함 (작업 1121, docs/chromite/ai-agent.md "괄호 없는 호출")
 * - 2026-12-29 읽기 호출이 에이전트의 열린 트랜잭션을 중단시키거나 그 안에 쓰지 않음({@link #runUndone}). 트랜잭션이 오류로 없어졌으면 결과가 말하고
 *   다음 쓰기를 한 번 거절함({@link #refuseAfterLostTransaction}). 전에는 그 쓰기가 앞 변경 없이 바로 커밋되었다
 *   (작업 1116, docs/chromite/ai-agent.md "열린 트랜잭션 안의 읽기")
 * - 2026-12-29 기본 데이터베이스나 기본 스키마를 이름으로 정한 호출도 정하지 않은 호출과 같은 세션을 씀({@link #createKey}). 전에는 다른
 *   세션이라 열린 트랜잭션 밖에서 바로 커밋되었다. {@link #isCallTransactionOpen}은 그 호출이 쓴 세션만 답함
 *   (작업 1158, docs/chromite/ai-agent.md "호출이 쓰는 세션")
 * - 2026-12-29 세션의 DB를 확인할 때 MySQL·MariaDB는 서버의 답만 봄({@link #checkDatabase}, {@link #refuseSharedSessionSwitch}). 드라이버가 기억하던
 *   DB와 같기만 해도 통과해, 공유 세션에서 다른 DB에 썼다. 답이 없으면 거절함
 *   (작업 1216, docs/chromite/ai-agent.md "호출의 DB와 드라이버")
 * - 2026-12-29 {@link Runner#execute}가 보내는 문장을 {@link JDBCTransactionStart}에 알림. BEGIN 뒤에 트랜잭션의 상태를 묻는 질의가
 *   트랜잭션의 첫 질의가 되어 다음 호출의 SET TRANSACTION이 거절되었다 (작업 1139, docs/chromite/transactions.md "첫 질의 전의 트랜잭션")
 * - 2026-12-29 {@link #getCallTransactionDatabases}, {@link #endCallTransaction}: 암묵적 커밋 앞의 질문이 호출이 쓰는 세션의 트랜잭션만 적고 끝냄. 전에는
 *   그 연결의 다른 DB 세션에 열린 것까지 끝냈다 (작업 1175, docs/chromite/ai-agent.md "암묵적 커밋 앞의 질문")
 * - 2026-12-29 오래 걸리는 호출({@link #watchLock})과 실패한 호출({@link #describeTransaction})이, 에이전트의 다른 세션에 열린 트랜잭션이 잠금을 쥐고
 *   있을 수 있다고 말함. MySQL은 그 잠금을 기본으로 1년 기다린다. 실패한 호출의 "열린 트랜잭션 없음"은 그 호출의 세션만 말함 (작업 1175)
 * - 2026-12-29 성공한 호출이 에이전트의 열린 트랜잭션을 끝냈으면 결과가 말함 (작업 1208,
 *   docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 * - 2026-12-29 {@link #getCallDatabase}: 호출이 실행될 데이터베이스 (작업 1231,
 *   docs/chromite/ai-agent.md "질문의 데이터베이스")
 * - 2027-01-02 {@link #getPendingSessions}, {@link #closeSessions}: 연결을 끊기 전 질문이 답이 없는 에이전트 세션을 가려냄
 *   (작업 1453, docs/chromite/transactions.md "닫히지 않는 연결")
 */
public final class AgentSql {

    private static final Log log = Log.getLog(AgentSql.class);
    private static final String CONTEXT_NAME = "Chromite Agent"; //$NON-NLS-1$

    public enum Mode {
        /**
         * Run in a read-only transaction that is rolled back (a statement of the agent's tools, the model's or a saved query).
         * Refused on a "single connection" connection: its shared session has no transaction of the agent's own, so only the
         * classifier would keep a statement that looks like a read (a SELECT calling a function that writes) from writing.
         */
        READ_ONLY,
        /**
         * Read only through the driver's metadata API and the connection's own values (catalog, schema, product), or with a
         * fixed query of a system view whose values are bound (killSession's transaction check): no text of the model or a
         * user reaches the server and no user object is read, so no user function can run. Run as {@link #READ_ONLY} in an
         * agent context; the only reading mode allowed in a "single connection" connection's shared session, where the app's
         * own metadata reads also run.
         */
        METADATA,
        NATIVE,
        /**
         * Keep the call's changes whole: in auto-commit mode it runs in a transaction of its own, committed at the end and
         * rolled back at an error. While a transaction of the agent is open, begun by the driver (manual commit) or with a
         * statement (BEGIN in auto-commit mode), it runs in that one and ends nothing.
         */
        ATOMIC,
        /**
         * Run in a transaction that is always rolled back (Oracle EXPLAIN PLAN writes PLAN_TABLE; the actual plan of a DML
         * statement measures it without keeping its changes, except what a rollback can't undo, e.g. a sequence advance or a
         * write to a non-transactional table; MariaDB and MySQL plan a data change only outside a read-only transaction, where
         * functions the statement reaches can write; a database's own query planner may write plan tables, end the
         * transaction or execute the statement). Refused while the agent has an open transaction, which the
         * rollback would discard, and on a "single connection" connection, whose shared session it can't roll back.
         */
        ROLLBACK
    }

    /**
     * Work done on the agent's JDBC connection.
     */
    @FunctionalInterface
    public interface Work<T> {
        T run(@NotNull Connection connection, @NotNull Runner runner) throws Exception;
    }

    /**
     * The place of a call. One place has one key, however the call names it ({@link #createKey}): the agent's open
     * transaction belongs to a session, and a call that goes on in the same place must get that session.
     *
     * @param database the database the call asked for, as the model names it ({@link #findDatabase}); empty for the
     *                 connection's default, also when the call names it
     * @param schema   the schema the call asked for, as the model names it; empty for the session's own, also when the call
     *                 names it. A session moved to a schema keeps it, so a call that asks for none never gets such a session
     */
    private record ContextKey(@NotNull String containerId, @NotNull String database, @NotNull String schema) {
    }

    /**
     * Where a session is: its database and default schema as its context read them, and on PostgreSQL its search path as
     * the server writes it (null elsewhere).
     */
    private record Place(@Nullable String database, @Nullable String schema, @Nullable String searchPath) {
        @NotNull
        static Place of(@NotNull DBCExecutionContextDefaults<?, ?> contextDefaults, @Nullable String searchPath) {
            DBCCachedContextDefaults names = contextDefaults.getCachedDefault();
            return new Place(CommonUtils.nullIfEmpty(names.catalogName()), CommonUtils.nullIfEmpty(names.schemaName()), searchPath);
        }

        @NotNull
        String describe() {
            if (searchPath != null) {
                return "search path '" + searchPath + "'"; //$NON-NLS-1$ //$NON-NLS-2$
            }
            String text = database == null ? "no database" : "database '" + database + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return schema == null ? text : (database == null ? "" : text + ", ") + "schema '" + schema + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
    }

    /**
     * Where the new sessions of an instance start, before a call moves them.
     *
     * @param schemaChange whether a session can go to another schema there. If not, a schema a call names is only checked
     */
    private record Start(@NotNull Place place, boolean schemaChange) {
        @NotNull
        static Start of(@NotNull DBCExecutionContext context) {
            DBCExecutionContextDefaults<?, ?> contextDefaults = context.getContextDefaults();
            return contextDefaults == null ? new Start(new Place(null, null, null), true)
                : new Start(Place.of(contextDefaults, null), contextDefaults.supportsSchemaChange());
        }
    }

    /**
     * Whether the session of a call's writes holds an open transaction of the agent after the call.
     */
    private record CallTransaction(@NotNull String containerId, boolean open) {
    }

    private static final class AgentContext {
        final DBCExecutionContext context;
        final boolean isolated;
        // The pool the context belongs to
        final List<AgentContext> pool;
        final ReentrantLock lock = new ReentrantLock();
        // The agent left an uncommitted transaction open (manual-commit connection). Never in the shared session: that
        // transaction is the user's too, so commitTransaction/rollbackTransaction leave it to the user
        volatile boolean pending;
        // A statement of the agent may have left settings for the session's next transaction. Under the lock
        boolean settingsPending;
        // Where every call of this session starts; null until the first call is placed. Under the lock
        @Nullable
        Place home;
        // Closed and taken out of the pool (discard): a call that waited for it takes another. Under the lock
        boolean replaced;
        // A call's own transaction could not be rolled back (rollbackOwn): no later call may use the session. Under the lock
        boolean rollbackFailed;
        final ContextKey key;
        // Where the session started, null for the shared session
        @Nullable
        final Start start;

        AgentContext(
            @NotNull DBCExecutionContext context,
            boolean isolated,
            @NotNull List<AgentContext> pool,
            @NotNull ContextKey key
        ) {
            this.context = context;
            this.isolated = isolated;
            this.pool = pool;
            this.key = key;
            this.start = isolated ? Start.of(context) : null;
        }
    }

    /**
     * In a script's result: the number of the statement at whose error the open transaction ended ({@link ScriptTransaction}).
     */
    static final String TRANSACTION_ENDED_AT = "transactionEndedAt"; //$NON-NLS-1$
    /**
     * In a result: what the call did to an open transaction, or what is to be done about it.
     */
    static final String TRANSACTION_NOTE = "transactionNote"; //$NON-NLS-1$

    /**
     * What the model is told when the agent's work is in the open transaction of a "single connection" connection's shared
     * session: the agent's commit and rollback tools end only the agent's own sessions ({@link #endTransaction}).
     */
    public static final String SHARED_SESSION_NOTE = "This connection uses one shared session (its \"single connection\" " + //$NON-NLS-1$
        "setting) that the user's query windows also use: what ran is in that session's open transaction and not committed. " + //$NON-NLS-1$
        "commitTransaction and rollbackTransaction do not end it (they end only the agent's own sessions); ask the user to " + //$NON-NLS-1$
        "commit or roll it back in a query window (status bar or Query menu)."; //$NON-NLS-1$

    /**
     * Whether the agent's calls on a connection run in its shared session: the driver (or the authentication) forces a
     * single connection, so no isolated context can be opened and the agent uses the session of the user's query windows.
     */
    public static boolean isSharedSession(@NotNull DBPDataSourceContainer container) {
        return container.isForceUseSingleConnection();
    }

    /**
     * The refusal of a call that the shared session ({@link #isSharedSession}) can't run as asked: "Refused, nothing ran",
     * what the call would do, that the session is the user's query windows' too, why Chromite does not do it there, and what
     * the model can do instead.
     *
     * @param why     what the call would do there (a sentence fragment that follows "Refused, nothing ran: ")
     * @param cannot  what Chromite does not do in that session and why (a sentence fragment that follows "so Chromite ")
     * @param instead what the model can do instead
     */
    @NotNull
    public static AIToolArgumentException sharedSessionRefusal(@NotNull String why, @NotNull String cannot, @NotNull String instead) {
        return new AIToolArgumentException("Refused, nothing ran: " + why + ". This connection uses one shared session " + //$NON-NLS-1$
            "(its \"single connection\" setting) that the user's query windows also use, so Chromite " + cannot + ". " + instead); //$NON-NLS-1$
    }

    /**
     * The refusal of a reading or measuring call ({@link Mode#READ_ONLY}, {@link Mode#ROLLBACK}) on a connection whose agent
     * calls run in the shared session ({@link #isSharedSession}): the agent sends no SQL of its read, plan and export tools
     * there, because without a read-only transaction of its own that it rolls back a statement that looks like a read can
     * write in the user's session. Writes the user confirms (runSql) and the metadata tools ({@link Mode#METADATA}) still run.
     */
    @NotNull
    public static AIToolArgumentException sharedSessionReadRefusal() {
        return sharedSessionRefusal("the agent's read, plan and export tools send no SQL on this connection", //$NON-NLS-1$
            "has no read-only transaction of its own there that it rolls back, and a statement that only looks like a read " + //$NON-NLS-1$
                "(a SELECT calling a function that writes) would change data in the user's session", //$NON-NLS-1$
            "Ask the user to run it in a query window, or run it with runSql (the user sees and confirms it). The metadata " + //$NON-NLS-1$
                "tools (listTables, describeTable, getObjectDdl and the like) still work."); //$NON-NLS-1$
    }

    /**
     * Refuses, before the user is asked to confirm it, a call that would read or measure with SQL on a connection whose
     * agent calls run in the shared session ({@link #sharedSessionReadRefusal}). For a tool whose call is asked about (a
     * write, or a class raised by its statement) the classifier calls this, so that the user never confirms a call that is
     * then refused; {@link #run} refuses the same calls in any case. The authentication may set the single connection only
     * when it connects (SQL Server MFA): the data source is asked for, so that the executor decides an unconnected call
     * again after connecting ({@link AIToolCallContext#getDataSource}).
     */
    public static void refuseSharedSessionRead(@NotNull AIToolCallContext context, @NotNull DBPDataSourceContainer container)
        throws AIToolArgumentException {
        context.getDataSource();
        if (isSharedSession(container)) {
            throw sharedSessionReadRefusal();
        }
    }

    /**
     * Refuses a text of several statements, before the user is asked about it, where the driver answers for the first one
     * only. SQLite's leaves out the others without a word and H2's runs them without telling their counts: a success would
     * tell of one statement what the caller asked of all. Other drivers run them all and answer for each, or refuse the text.
     *
     * @param dataSource null while the connection is not connected: the executor decides again once it is
     */
    static void refuseSeveralStatements(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBPDataSource dataSource,
        @NotNull String sql
    ) throws DBException {
        if (dataSource == null || dataSource.getInfo().supportsMultipleResults()) {
            return;
        }
        int statements = QueryTools.findStatements(dataSource, sql).size();
        if (statements > 1 && !isEveryStatementAnswered(monitor, dataSource)) {
            throw new AIToolArgumentException("The text holds " + statements + " statements, and the driver of this database " +
                "answers for the first one only. None of them was executed: send them one at a time, or all together with runScript");
        }
    }

    // The data source's own answer above is also false where nobody has said it: the driver knows
    private static boolean isEveryStatementAnswered(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource)
        throws DBException {
        try (DBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Read what the driver supports")) { //$NON-NLS-1$
            return !(session instanceof JDBCSession jdbcSession) || jdbcSession.getMetaData().supportsMultipleResultSets();
        } catch (SQLException e) {
            throw new DBCException("Can't read what the driver supports", e);
        }
    }

    /**
     * What getCurrentDatabase and setCurrentDatabase say on a connection whose agent calls run in the shared session.
     */
    public static final String SHARED_SESSION_DEFAULTS_NOTE = "The agent has no session of its own on this connection: its " + //$NON-NLS-1$
        "calls run in the connection's one shared session (its \"single connection\" setting), which the user's query windows " + //$NON-NLS-1$
        "also use. agentDatabase and agentSchema are that session's, and they change when the user switches the database in a " + //$NON-NLS-1$
        "query window. setCurrentDatabase and the tools' database argument do not switch it: a database or schema other than " + //$NON-NLS-1$
        "the session's is refused. Qualify the names in the SQL instead, or ask the user to switch the database in a query window."; //$NON-NLS-1$

    // What a refused switch of the shared session's database or schema says Chromite does not do, and what to do instead
    private static final String SHARED_SWITCH_CANNOT = "does not switch that session's database or schema for the agent: " + //$NON-NLS-1$
        "the user's query windows would switch with it"; //$NON-NLS-1$
    private static final String SHARED_SWITCH_INSTEAD = "Qualify the names in the SQL with their database and schema instead, " + //$NON-NLS-1$
        "or ask the user to switch the database in a query window; getCurrentDatabase shows the session's database and schema."; //$NON-NLS-1$
    // An atomic call whose transaction an error aborted: its work is rolled back, as on any failure of the call
    private static final String ATOMIC_ABORTED_MESSAGE = "Not committed: an error aborted the call's transaction, " + //$NON-NLS-1$
        "so none of its work was kept (rolled back)."; //$NON-NLS-1$
    private static final String OPEN_TRANSACTION_LOST = "The agent's open transaction ended with its session: the server rolls " + //$NON-NLS-1$
        "back what was not committed"; //$NON-NLS-1$
    private static final String NEXT_CALL_NOTE = " The next call runs in a new session."; //$NON-NLS-1$
    private static final String TRANSACTION_LOST_NOTE = "The agent's open transaction ended at an error of this call: the " + //$NON-NLS-1$
        "server rolled it back, and its uncommitted changes are lost. Tell the user, and check the data before running " + //$NON-NLS-1$
        "anything again."; //$NON-NLS-1$
    // The savepoint before a reading call in the agent's open transaction (runUndone)
    private static final String READ_SAVEPOINT = "chromite_agent_read"; //$NON-NLS-1$

    private static final int MAX_CONTEXTS = 4;
    // How often a call that waits for a session looks whether it was canceled
    private static final int LOCK_WAIT_MS = 100;
    // Errors in a row while moving to the next result, after which the reading stops (a driver that keeps throwing)
    private static final int MAX_BATCH_ERRORS = 1000;
    // Commits of one commitTransaction at most (nested BEGIN TRANs of SQL Server)
    private static final int MAX_NESTED_COMMITS = 32;
    // Pools of agent contexts; a pool list is guarded by synchronizing on it
    private static final Map<ContextKey, List<AgentContext>> pools = new ConcurrentHashMap<>();
    // Per connection: the statements the agent is running (cancelQuery)
    private static final Map<String, Set<StatementBlock>> running = new ConcurrentHashMap<>();
    // Per connection: the scripts the agent is running, also between two of their statements (cancelQuery)
    private static final Map<String, Set<Runner>> scripts = new ConcurrentHashMap<>();
    // Per connection: when the agent last finished work on it (the query manager does not see the agent's statements)
    private static final Map<String, Long> lastUse = new ConcurrentHashMap<>();
    // Where the server ended the agent's open transaction, or its session was lost, and no write was refused for it yet
    // (refuseAfterLostTransaction). Of the place, not the session: a lost session is closed, and the next write goes to
    // whichever session is there. True: the SQL of the call may have committed it out of sight (a procedure)
    private static final Map<ContextKey, Boolean> lostTransactions = new ConcurrentHashMap<>();
    // Per connected data source and instance (PostgreSQL: a database): where new sessions start (findKey)
    private static final Map<DBPDataSource, Map<String, Start>> starts = Collections.synchronizedMap(new WeakHashMap<>());
    // Per thread: the session the running tool call wrote in (isCallTransactionOpen)
    private static final ThreadLocal<CallTransaction> callTransaction = new ThreadLocal<>();
    // Per thread: where the running tool call shows its progress (watchLock)
    private static final ThreadLocal<Consumer<String>> callProgress = new ThreadLocal<>();
    // How long a call runs before it says that a lock may be what it waits for
    private static final int LOCK_HINT_SECONDS = 5;
    // Per thread: what the running tool call has to say about the open transaction (takeTransactionNote)
    private static final ThreadLocal<String> transactionNote = new ThreadLocal<>();
    // setCurrentDatabase: per connection, {database, schema}
    private static final Map<String, String[]> defaults = new ConcurrentHashMap<>();

    private AgentSql() {
    }

    /**
     * Connects the connection if needed and returns its data source.
     */
    @NotNull
    public static DBPDataSource connect(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container)
        throws DBException {
        if (!container.isConnected()) {
            container.connect(monitor, true, true);
        }
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            throw new DBException("Connection '" + container.getName() + "' is not available");
        }
        return dataSource;
    }

    /**
     * Agent default database/schema set by {@code setCurrentDatabase}: {database, schema}, either may be null.
     */
    @Nullable
    public static String[] getAgentDefaults(@NotNull DBPDataSourceContainer container) {
        return defaults.get(container.getId());
    }

    public static void setAgentDefaults(
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema
    ) {
        if (database == null && schema == null) {
            defaults.remove(container.getId());
        } else {
            defaults.put(container.getId(), new String[] {database, schema});
        }
    }

    /**
     * Where a call starts, and where that comes from (for a refusal on the shared session).
     */
    private record CallPlace(@Nullable String database, @Nullable String schema, @NotNull String source) {
        /**
         * @param database the call's database argument, or null for the agent default or the connection default
         */
        @NotNull
        static CallPlace of(@NotNull DBPDataSourceContainer container, @Nullable String database) {
            String[] agentDefaults = getAgentDefaults(container);
            return database == null && agentDefaults != null
                ? new CallPlace(agentDefaults[0], agentDefaults[1],
                    "the agent default from setCurrentDatabase; setCurrentDatabase without arguments clears it") //$NON-NLS-1$
                : new CallPlace(database, null, "the call's database argument"); //$NON-NLS-1$
        }
    }

    /**
     * The one UPDATE or DELETE of a writing call ({@link Mode#NATIVE}), read before it runs in the session the call will use.
     * The session is taken as for the call itself, so an open transaction of the agent is the one that is read.
     */
    static final class RowChange extends AIToolRowChange {
        private final DBPDataSourceContainer container;
        @Nullable
        private final String database;
        @Nullable
        private final SQLQuery query;
        private final boolean delete;
        @Nullable
        private final Long expectedRows;
        // Locked by this thread
        @Nullable
        private AgentContext taken;

        /**
         * @param query        the statement as it will be sent; null while the connection is not connected, whose rows can't be read
         * @param expectedRows {@link #getExpectedRows}
         */
        RowChange(
            @NotNull DBPDataSourceContainer container,
            @Nullable String database,
            @Nullable SQLQuery query,
            boolean delete,
            @Nullable Long expectedRows
        ) {
            this.container = container;
            this.database = database;
            this.query = query;
            this.delete = delete;
            this.expectedRows = expectedRows;
        }

        @Override
        public boolean isDelete() {
            return delete;
        }

        @Nullable
        @Override
        public Long getExpectedRows() {
            return expectedRows;
        }

        @NotNull
        @Override
        public SQLAffectedRowsPreview open(@NotNull DBRProgressMonitor monitor) throws DBException {
            DBPDataSource dataSource = container.getDataSource();
            if (query == null || dataSource == null) {
                throw new DBException("Connection '" + container.getName() + "' is not connected");
            }
            CallPlace place = CallPlace.of(container, database);
            AgentContext agentContext = acquire(
                monitor, container, dataSource, place.database(), place.schema(), false, place.source(), Mode.NATIVE);
            boolean ready = false;
            try {
                if (!agentContext.isolated) {
                    try (JDBCSession session = (JDBCSession) agentContext.context.openSession(monitor, DBCExecutionPurpose.UTIL, CONTEXT_NAME)) {
                        new Runner(monitor, container, session, agentContext, false, null).awaitConnection();
                        refuseSharedSessionSwitch(monitor, session.getOriginal(), agentContext.context, place.database(), place.schema(),
                            false, place.source());
                    } catch (SQLException e) {
                        throw new DBException(AIToolExecutor.getMessage(e), e);
                    }
                }
                ready = true;
            } finally {
                if (!ready) {
                    agentContext.lock.unlock();
                }
            }
            taken = agentContext;
            return new SQLAffectedRowsPreview(agentContext.context, query, agentContext.pending, agentContext.settingsPending);
        }

        @Override
        public void release() {
            AgentContext agentContext = take();
            if (agentContext != null) {
                agentContext.lock.unlock();
            }
        }

        // The caller unlocks it
        @Nullable
        private AgentContext take() {
            AgentContext agentContext = taken;
            taken = null;
            return agentContext;
        }
    }

    /**
     * What a call will do to the rows of a table, for the question about it; null for any other statement.
     *
     * @param sql          the statement as it will be sent
     * @param expectedRows {@link AIToolRowChange#getExpectedRows}
     */
    @Nullable
    static AIToolRowChange createRowChange(
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @Nullable String database,
        @NotNull String sql,
        @Nullable Long expectedRows
    ) {
        SQLQuery query = new SQLQuery(dataSource, sql);
        return SQLAffectedRowsQuery.isUpdateOrDelete(dataSource, query)
            ? new RowChange(container, database, query, SQLAffectedRowsQuery.isDelete(dataSource, query), expectedRows) : null;
    }

    /**
     * Runs the statement that the user was asked about ({@link Mode#NATIVE}): in the session that the question kept for it,
     * and with its undo script told what became of it ({@link AIToolCallContext#getRowChange}).
     */
    static <T> T runChange(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull Work<T> work
    ) throws DBException {
        CallPlace place = CallPlace.of(container, database);
        return run(context.getMonitor(), container, place.database(), place.schema(), false, place.source(), Mode.NATIVE, work,
            context.getRowChange() instanceof RowChange rowChange ? rowChange : null);
    }

    /**
     * {@link #runChange} for a script that the work runs statement by statement: {@link #cancelRunning} also ends the script,
     * which must look at {@link Runner#isCanceled} before each statement.
     */
    static <T> T runScript(
        @NotNull AIToolCallContext context,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull Work<T> work
    ) throws DBException {
        return runChange(context, container, database, (connection, runner) -> {
            Set<Runner> running = scripts.computeIfAbsent(container.getId(), id -> ConcurrentHashMap.newKeySet());
            running.add(runner);
            try {
                return work.run(connection, runner);
            } finally {
                running.remove(runner);
            }
        });
    }

    /**
     * Runs work on the agent context of the connection (and database).
     *
     * @param database database (catalog) to run in, or null for the agent default (setCurrentDatabase) or the connection default.
     *                 On a connection whose calls run in the shared session ({@link #isSharedSession}), a database or agent
     *                 schema other than the session's is refused ({@link #sharedSessionRefusal}): it is never switched there
     */
    public static <T> T run(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @NotNull Mode mode,
        @NotNull Work<T> work
    ) throws DBException {
        CallPlace place = CallPlace.of(container, database);
        return run(monitor, container, place.database(), place.schema(), place.source(), mode, work);
    }

    /**
     * Asks the catalog where a call with this database runs, before the call is judged.
     */
    @NotNull
    static BareCalls.Catalog catalog(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database
    ) {
        return query -> run(monitor, container, database, Mode.METADATA, query);
    }

    /**
     * Runs work in the database and schema a saved query names, as the query window does: the session is checked to be there
     * before the work, and the call is refused when it can't be. A database level the connection does not have (Oracle) is
     * ignored. A schema without a database is in the agent's default database.
     */
    static <T> T runInPlace(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema,
        @NotNull String source,
        @NotNull Mode mode,
        @NotNull Work<T> work
    ) throws DBException {
        String named = getNamedDatabase(monitor, container, database);
        if (named == null && schema == null) {
            return run(monitor, container, null, mode, work);
        }
        String[] agentDefaults = getAgentDefaults(container);
        String target = named != null || agentDefaults == null ? named : agentDefaults[0];
        return run(monitor, container, target, schema, named != null, source, mode, work, null);
    }

    /**
     * The database that a saved query names, or null on a connection without that level (Oracle).
     */
    @Nullable
    static String getNamedDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database
    ) throws DBException {
        if (database == null) {
            return null;
        }
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, connect(monitor, container));
        return root != null && !DBSCatalog.class.isAssignableFrom(root.getPrimaryChildType(monitor)) ? null : database;
    }

    /**
     * Runs work on the agent context of the connection in a database and schema given by the caller (setCurrentDatabase
     * checks its values with it on the shared session).
     *
     * @param source where the database and schema come from, for a refusal on the shared session
     */
    static <T> T run(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema,
        @NotNull String source,
        @NotNull Mode mode,
        @NotNull Work<T> work
    ) throws DBException {
        return run(monitor, container, database, schema, false, source, mode, work, null);
    }

    /**
     * @param databaseNamed the caller names the database apart from the schema (a saved query's header): on a server without
     *                      schemas the schema is then ignored, where it otherwise can only mean the database
     * @param rowChange     what the user was asked about the statement; the session it keeps is used
     */
    private static <T> T run(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema,
        boolean databaseNamed,
        @NotNull String source,
        @NotNull Mode mode,
        @NotNull Work<T> work,
        @Nullable RowChange rowChange
    ) throws DBException {
        DBPDataSource dataSource = connect(monitor, container);
        AgentContext kept = rowChange == null ? null : rowChange.take();
        AgentContext agentContext = kept != null ? kept
            : acquire(monitor, container, dataSource, database, schema, databaseNamed, source, mode);
        DbFamily family = DbFamily.of(container);
        // The connection's own commit mode, before a read-only or measuring call changes it. False too for an ATOMIC call in a
        // transaction that was begun with a statement: what it leaves is what it leaves in manual commit
        boolean autoCommit = true;
        boolean pendingBefore = agentContext.pending;
        boolean sharedOpen = !agentContext.isolated && QMUtils.getTransactionState(agentContext.context).isOpen();
        // The user's transaction was open when the call began to run and is gone after it
        boolean sharedEnded = false;
        // PostgreSQL: the agent's open transaction can only be rolled back any more
        boolean aborted = false;
        SharedError sharedError = SharedError.NONE;
        Runner runner = null;
        T result;
        Future<?> lockHint = watchLock(container, agentContext);
        try {
            if (!agentContext.isolated && (mode == Mode.READ_ONLY || mode == Mode.ROLLBACK)) {
                // The user's session: no read-only transaction to rely on, and no transaction of the call's own to roll back
                throw sharedSessionReadRefusal();
            }
            try (JDBCSession session = (JDBCSession) agentContext.context.openSession(
                monitor, DBCExecutionPurpose.UTIL, CONTEXT_NAME)
            ) {
                Connection connection = session.getOriginal();
                // Whether what the call runs may stay (no rollback of its own): then even a lone error says what became of it
                boolean keepsChanges = !agentContext.isolated || mode == Mode.NATIVE || mode == Mode.ATOMIC || agentContext.pending;
                runner = new Runner(monitor, container, session, agentContext, keepsChanges, rowChange);
                if (mode == Mode.NATIVE) {
                    runner.sendsAll = true;
                } else {
                    JDBCTransactionStart.forget(connection);
                }
                if (!agentContext.isolated) {
                    // The user's query windows share the connection: wait here, where a cancel ends the call, rather than in
                    // the driver behind a window's statement
                    runner.awaitConnection();
                }
                autoCommit = connection.getAutoCommit();
                if (!agentContext.isolated) {
                    // The user's own context: never touch its transaction mode, its database or its schema
                    refuseSharedSessionSwitch(monitor, connection, agentContext.context, database, schema, databaseNamed, source);
                    long start = System.currentTimeMillis();
                    QMTransactionState before = QMUtils.getTransactionState(agentContext.context);
                    try {
                        Runner callRunner = runner;
                        if (mode == Mode.ATOMIC) {
                            result = runner.runGuarded(() -> runWithoutOwnTransaction(connection, callRunner, work));
                        } else if (mode == Mode.METADATA && before.isOpen()) {
                            // Without a transaction the savepoint would begin one
                            result = runner.runGuarded(() -> work.run(connection, callRunner));
                        } else {
                            result = work.run(connection, runner);
                        }
                    } finally {
                        if (runner.hold != null) {
                            runner.hold.close();
                        }
                        // A SET autocommit of the call switched the session: the mode it left counts. A refused call ran nothing
                        if (!runner.refused && (runner.typedAutoCommit == null ? !autoCommit : !runner.typedAutoCommit)) {
                            recordSharedWork(agentContext.context, runner, mode, start);
                        }
                        DBCExecutionContextDefaults<?, ?> defaults = agentContext.context.getContextDefaults();
                        if (defaults != null && (mode == Mode.NATIVE || mode == Mode.ATOMIC)) {
                            // The SQL may have moved the session, also when it failed or was canceled. The Explorer leaves out
                            // the USE of a statement when it believes the session is in the object's database already
                            DBUtils.refreshContextDefaultsAndReflect(
                                monitor.isCanceled() ? new VoidProgressMonitor() : monitor, defaults, agentContext.context);
                        }
                        // Asked from the database with the query windows' rule and recorded for them, so that their status
                        // line, Query menu and getTransactionStatus show what the agent left in the shared session
                        sharedOpen = QMUtils.refreshTransactionState(agentContext.context).isOpen();
                        sharedEnded = before.getStatus() == QMTransactionState.Status.OPEN && !sharedOpen;
                        sharedError = JDBCTransactionProbe.isAborted(dataSource, connection) ? SharedError.ABORTED
                            : !dataSource.getSQLDialect().isTransactionAbortedByError(agentContext.context) ? SharedError.NONE
                            : mode == Mode.ATOMIC ? SharedError.CALL_UNDONE : SharedError.STATEMENT_UNDONE;
                    }
                    if (sharedEnded && mode == Mode.NATIVE && result instanceof JsonObject json) {
                        // A procedure that commits, for one: why it ended is not known without an error
                        json.addProperty(TRANSACTION_NOTE, "The transaction that was open in the user's session (the shared session " +
                            "of this connection, which the query windows also use) ended during this call. Tell the user.");
                    }
                    return result;
                }
                if (mode == Mode.ATOMIC && autoCommit && isTransactionOpen(dataSource, connection)) {
                    // The driver would take the open transaction over when auto-commit goes off, and the call's own commit or
                    // rollback would end the agent's earlier work with it. The database is asked, not the record of the last call
                    agentContext.pending = true;
                    pendingBefore = true;
                    autoCommit = false;
                }
                try {
                    result = switch (mode) {
                        case READ_ONLY, METADATA -> agentContext.pending
                            ? runUndone(dataSource, connection, family, runner, work)
                            : runReadOnly(agentContext, connection, family, runner, work);
                        case NATIVE -> work.run(connection, runner);
                        case ATOMIC -> autoCommit
                            ? runAtomic(agentContext, dataSource, connection, runner, work)
                            : runWithoutOwnTransaction(connection, runner, work);
                        case ROLLBACK -> runRolledBack(agentContext, connection, runner, work);
                    };
                } finally {
                    // A read too can end the open transaction by its error (a deadlock, SQL Server XACT_ABORT)
                    if (mode == Mode.NATIVE || mode == Mode.ATOMIC || pendingBefore) {
                        agentContext.pending = isTransactionOpen(dataSource, connection);
                        aborted = agentContext.pending && JDBCTransactionProbe.isAborted(dataSource, connection);
                    }
                }
                if (pendingBefore && !agentContext.pending && (mode == Mode.READ_ONLY || mode == Mode.METADATA)) {
                    // The tool went on after the error that ended the transaction
                    lostTransactions.put(agentContext.key, false);
                    transactionNote.set(TRANSACTION_LOST_NOTE);
                }
            } catch (Exception e) {
                String lostNote = isSessionLost(agentContext)
                    ? describeLostSession(mode, agentContext.isolated, autoCommit, pendingBefore) : null;
                if (agentContext.isolated && isTransactionLost(agentContext, mode, dataSource, family, runner, pendingBefore, e)) {
                    lostTransactions.put(agentContext.key, mode == Mode.NATIVE);
                    if (lostNote == null) {
                        transactionNote.set(TRANSACTION_LOST_NOTE);
                    }
                }
                if (e instanceof PartialResultException partial) {
                    describeTransaction(partial, family, mode, agentContext.isolated, autoCommit, pendingBefore, agentContext.pending,
                        aborted, runner != null && runner.undone, sharedOpen, sharedEnded, sharedError,
                        runner != null && runner.unanswered, lostNote, getOtherTransactions(container, agentContext));
                    if (agentContext.isolated && mode == Mode.NATIVE && !isSessionLost(agentContext)) {
                        noteMoved(monitor, agentContext, family, autoCommit, partial.getResult());
                    }
                } else if (lostNote != null && !(e instanceof CommitUnansweredException)) {
                    throw new DBException(AIToolExecutor.getMessage(e) + "\n" + lostNote, e); //$NON-NLS-1$
                }
                throw e instanceof DBException dbe ? dbe : new DBException(AIToolExecutor.getMessage(e), e);
            }
            if (mode == Mode.NATIVE && result instanceof JsonObject json) {
                if (pendingBefore && !agentContext.pending) {
                    json.addProperty(TRANSACTION_NOTE, "The agent's transaction that was open before this call ended during it: its " +
                        "changes are committed, unless what ran rolled them back. Tell the user.");
                }
                noteMoved(monitor, agentContext, family, autoCommit, json);
            }
            return result;
        } finally {
            if (lockHint != null) {
                lockHint.cancel(false);
            }
            // The shared session of a "single connection" connection is the user's: the application reconnects it
            if (agentContext.isolated && isSessionLost(agentContext)) {
                discard(agentContext);
            }
            if (mode == Mode.NATIVE || mode == Mode.ATOMIC) {
                callTransaction.set(new CallTransaction(container.getId(), agentContext.pending));
            }
            lastUse.put(container.getId(), System.currentTimeMillis());
            agentContext.lock.unlock();
        }
    }

    /**
     * Whether a failed call took the agent's open transaction with it, committed neither by a call that ends transactions nor
     * by the SQL of this one. Called after the database was asked whether it is open ({@code pending}).
     */
    private static boolean isTransactionLost(
        @NotNull AgentContext agentContext,
        @NotNull Mode mode,
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @Nullable Runner runner,
        boolean pendingBefore,
        @NotNull Exception error
    ) {
        if (agentContext.pending && !isSessionLost(agentContext)) {
            return false;
        }
        if (error instanceof PartialResultException partial && partial.getResult().has(TRANSACTION_ENDED_AT)) {
            // Also one that the script itself had begun
            return true;
        }
        return pendingBefore && (mode != Mode.NATIVE || runner == null
            || runner.sent.stream().noneMatch(sql -> ScriptTransaction.mayCommit(dataSource, family, sql)));
    }

    /**
     * Refuses the first writing call after the agent's open transaction was lost where the call runs
     * ({@link #lostTransactions}): the model may still take the transaction for open, and the write would be committed by
     * itself. Called before the user is asked; {@link #pick} refuses a call whose transaction was lost while the user was asked.
     *
     * @param database the call's database argument
     * @param schema   the schema a saved query names, or null
     */
    static void refuseAfterLostTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema
    ) throws DBException {
        if (container.getDataSource() == null || lostTransactions.keySet().stream().noneMatch(key -> key.containerId().equals(container.getId()))) {
            return;
        }
        ContextKey key;
        try {
            key = findKey(monitor, container, database, schema);
        } catch (AIToolArgumentException e) {
            // No such database: the call itself says so
            return;
        }
        refuseAfterLostTransaction(key, container);
    }

    private static void refuseAfterLostTransaction(@NotNull ContextKey key, @NotNull DBPDataSourceContainer container)
        throws AIToolArgumentException {
        Boolean mayBeCommitted = lostTransactions.remove(key);
        if (mayBeCommitted != null) {
            throw new AIToolArgumentException("Nothing was run: " + //$NON-NLS-1$
                describeLostTransaction(container, key.database(), mayBeCommitted) +
                " This call would have run without them and outside that transaction. Check the data and tell the user, " + //$NON-NLS-1$
                "then send again what is still wanted."); //$NON-NLS-1$
        }
    }

    @NotNull
    private static String describeLostTransaction(
        @NotNull DBPDataSourceContainer container,
        @NotNull String database,
        boolean mayBeCommitted
    ) {
        return "the agent's transaction that was open on connection '" + container.getName() + "'" +
            (database.isEmpty() ? "" : ", database '" + database + "',") +
            " has already ended: the server rolled it back at an earlier error, or its session was lost" + (mayBeCommitted
                ? ", or a procedure that the SQL called ended it. Its uncommitted changes are lost unless that committed them."
                : ". Its uncommitted changes are lost.");
    }

    /**
     * What to say of the agent's transactions on a connection that were lost ({@link #lostTransactions}), or null.
     *
     * @param forget commit or rollback was called: the model learns it now, so that no write is refused for it any more
     */
    @Nullable
    static String describeLostTransactions(@NotNull DBPDataSourceContainer container, boolean forget) {
        List<String> notes = new ArrayList<>();
        for (Map.Entry<ContextKey, Boolean> e : lostTransactions.entrySet()) {
            if (e.getKey().containerId().equals(container.getId())) {
                notes.add(describeLostTransaction(container, e.getKey().database(), e.getValue()));
                if (forget) {
                    lostTransactions.remove(e.getKey());
                }
            }
        }
        return notes.isEmpty() ? null : String.join(" ", notes); //$NON-NLS-1$
    }

    /**
     * A tool call starts on this thread.
     *
     * @param progress shows a text while the call runs
     */
    static void beginCall(@NotNull Consumer<String> progress) {
        transactionNote.remove();
        callTransaction.remove();
        callProgress.set(progress);
    }

    /**
     * The tool call of this thread is over.
     */
    static void endCall() {
        callProgress.remove();
    }

    /**
     * Says in a call that takes long that a transaction the agent left open in another session may hold the lock it waits
     * for: the agent waits for itself then, and only the user can end that. The server is not asked whether it is a lock.
     *
     * @return to cancel when the call is over, or null when nothing shows its progress
     */
    @Nullable
    private static Future<?> watchLock(@NotNull DBPDataSourceContainer container, @NotNull AgentContext agentContext) {
        Consumer<String> progress = callProgress.get();
        if (progress == null) {
            return null;
        }
        return CompletableFuture.runAsync(() -> {
            List<String> others = getOtherTransactions(container, agentContext);
            if (!others.isEmpty()) {
                // The database first: a narrow tool window cuts the end of the line
                progress.accept(others.contains("") ? AIToolsMessages.progress_lock_wait_default //$NON-NLS-1$
                    : NLS.bind(AIToolsMessages.progress_lock_wait, String.join(", ", others))); //$NON-NLS-1$
            }
        }, CompletableFuture.delayedExecutor(LOCK_HINT_SECONDS, TimeUnit.SECONDS));
    }

    /**
     * The databases of the agent's open transactions on a connection in other sessions than the given one. The default
     * database goes by its name, for the texts that say where a lock may be held; "" where there is no database level.
     */
    @NotNull
    private static List<String> getOtherTransactions(@NotNull DBPDataSourceContainer container, @NotNull AgentContext agentContext) {
        List<String> result = new ArrayList<>();
        for (Map.Entry<ContextKey, List<AgentContext>> e : pools.entrySet()) {
            if (e.getKey().containerId().equals(container.getId())) {
                for (AgentContext other : snapshot(e.getValue())) {
                    if (other != agentContext && other.pending) {
                        String database = e.getKey().database();
                        result.add(database.isEmpty() && other.start != null
                            ? CommonUtils.notEmpty(other.start.place().database()) : database);
                    }
                }
            }
        }
        return result;
    }

    /**
     * What the call that ran on this thread did to the agent's open transaction, or null: for answers that don't say it
     * themselves.
     */
    @Nullable
    static String takeTransactionNote() {
        String note = transactionNote.get();
        transactionNote.remove();
        return note;
    }

    /**
     * Whether the session can't be used any more: the driver closed it (a lost connection), or a call's own transaction
     * could not be rolled back in it.
     */
    private static boolean isSessionLost(@NotNull AgentContext agentContext) {
        return agentContext.rollbackFailed || agentContext.context instanceof JDBCExecutionContext context && context.isSessionGone();
    }

    /**
     * Closes an agent session and takes it out of its pool, so that the next call opens another. The caller holds its lock.
     */
    private static void discard(@NotNull AgentContext agentContext) {
        synchronized (agentContext.pool) {
            agentContext.pool.remove(agentContext);
        }
        agentContext.pending = false;
        agentContext.replaced = true;
        closeQuietly(agentContext.context);
    }

    /**
     * What became of the work of a call whose session was lost, or null when nothing of it could stay: it ran in a
     * transaction of its own, which the server rolls back.
     */
    @Nullable
    private static String describeLostSession(@NotNull Mode mode, boolean isolated, boolean autoCommit, boolean pendingBefore) {
        if (pendingBefore) {
            return OPEN_TRANSACTION_LOST + (mode == Mode.NATIVE ? ", unless the SQL of this call committed" : "") + //$NON-NLS-1$
                ". Nothing was sent again." + NEXT_CALL_NOTE; //$NON-NLS-1$
        }
        if (mode != Mode.NATIVE && (mode != Mode.ATOMIC || isolated && autoCommit)) {
            return null;
        }
        return (autoCommit
            ? "The connection was lost before the server answered. Auto-commit: what this call sent may be committed, all or part of it." //$NON-NLS-1$
            : "The connection was lost before the server answered. What this call did not commit is rolled back with the session, " + //$NON-NLS-1$
                "unless the SQL committed by itself.") //$NON-NLS-1$
            + " Nothing was sent again: check the data before running anything again." + (isolated ? NEXT_CALL_NOTE : ""); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Tells the query windows' record what a call ran in the shared session in manual-commit mode, where it stays in the
     * session's transaction ({@link QMUtils#handleUnloggedWork}): the agent's session has logging off, so without it a
     * database that can't be asked about the transaction (SQLite) showed none. The statements of the {@link Runner} count
     * as the record counts a user's: a read stays a read (a SELECT shows as an unverified transaction, not as changes),
     * and a statement that changed data, returned an update count or failed counts as a change. A statement the tool ran
     * itself ({@link Runner#track}) counts as a change. A writing call that ran its statements on the connection directly,
     * untracked, counts as one change (also when it failed before any, which may over-report but never hides); a
     * {@link Mode#METADATA} call, the only reading call the shared session runs ({@link #sharedSessionReadRefusal}), counts
     * as nothing, like the app's own metadata reads in the query windows.
     * <p>
     * When a statement of the call ended the transaction and its context recorded the end (a COMMIT or ROLLBACK statement
     * on a database that can't be asked; on SQLite the context began a transaction again, {@link JDBCTransactionRestore}),
     * only the statements after the last such end count: the ones before it are in the ended transaction. Nothing after it
     * leaves nothing to tell.
     */
    private static void recordSharedWork(
        @NotNull DBCExecutionContext context,
        @NotNull Runner runner,
        @NotNull Mode mode,
        long start
    ) {
        int statements = runner.started - runner.endedStarted;
        int changes = statements - (runner.reads - runner.endedReads);
        boolean ended = runner.endedTime != 0;
        if (ended && statements == 0) {
            return;
        }
        if (mode == Mode.METADATA) {
            changes = 0;
        } else if (statements == 0) {
            statements = 1;
            changes = 1;
        }
        QMUtils.handleUnloggedWork(context, statements, changes, ended ? runner.endedTime : start, System.currentTimeMillis());
    }

    /**
     * Says in a partial failure's result what became of the statements that ran (transaction safety: the tool never ends
     * a transaction because of the error, docs/chromite/ai-agent.md "배치의 부분 실패"). Called after the call's
     * transaction state was asked from the database ({@code pending}).
     *
     * @param aborted     an error aborted the agent's open transaction (PostgreSQL)
     * @param undone      the call was undone in the agent's open transaction ({@link #runUndone})
     * @param sharedEnded the user's transaction, open in the shared session before the call, is gone after it
     * @param sharedError what an error did to the transaction of the shared session
     * @param unanswered a statement that may change data ended without the server's answer ({@link Runner#checkAnswer})
     * @param lostNote   {@link #describeLostSession}, or null
     * @param others     {@link #getOtherTransactions}
     */
    private static void describeTransaction(
        @NotNull PartialResultException failure,
        @NotNull DbFamily family,
        @NotNull Mode mode,
        boolean isolated,
        boolean autoCommit,
        boolean pendingBefore,
        boolean pending,
        boolean aborted,
        boolean undone,
        boolean sharedOpen,
        boolean sharedEnded,
        @NotNull SharedError sharedError,
        boolean unanswered,
        @Nullable String lostNote,
        @NotNull List<String> others
    ) {
        String note;
        if (lostNote != null) {
            note = lostNote;
        } else if (failure.getResult().has(TRANSACTION_ENDED_AT)) {
            // As at pendingBefore below, but the script stopped there: nothing ran after the end
            note = "The transaction that was open before the error of statement " + failure.getResult().get(TRANSACTION_ENDED_AT) +
                " has ended: the server rolled it back at the error (as at a deadlock, or with SQL Server XACT_ABORT), " +
                "or the SQL ended it (a procedure, for one). Its uncommitted changes are lost unless the SQL committed them. Check the data before running anything again." +
                (sharedEnded ? " It was the user's transaction, in the shared session that the query windows also use: tell the user." : "");
        } else if (sharedEnded) {
            note = "The transaction that was open in the user's session (the shared session of this connection, which the query windows " +
                "also use) has ended at this call's error: the server rolled it back, or the SQL ended it. The user's uncommitted " +
                "changes are lost unless the SQL committed them. Tell the user, and check the data before running anything again.";
        } else if (failure.writtenRows != null && (pending || !pendingBefore)) {
            boolean ownTransaction = isolated && autoCommit;
            note = describeWrittenRows(failure.writtenRows, ownTransaction, autoCommit && !pending && !sharedOpen) +
                (pending
                    ? " The agent's transaction is open and not committed. Ask the user, then call commitTransaction or rollbackTransaction " +
                        "(both ask the user to confirm)."
                    : !isolated && sharedOpen
                    ? " The transaction that is open in the shared session, which the user's query windows also use, is otherwise as it was."
                    : "");
        } else if (!isolated && sharedOpen) {
            note = sharedError == SharedError.CALL_UNDONE
                ? "Nothing this call did was kept: the application undid it at the error. The transaction that is open in the shared " +
                    "session, which the user's query windows also use, is otherwise as it was."
                : SHARED_SESSION_NOTE + (failure.refusal ? "" : switch (sharedError) {
                    case ABORTED -> " PostgreSQL aborted that transaction at the error: only a rollback ends it.";
                    case STATEMENT_UNDONE -> " The error undid only what was sent with the failed statement; the rest of that transaction stays.";
                    default -> "";
                });
        } else if (!isolated && !autoCommit) {
            note = "No transaction is open in the connection's shared session after the call: nothing that ran is waiting for a commit.";
        } else if (pending && aborted && !failure.refusal) {
            // The server refuses every statement until the transaction ends, and a COMMIT rolls back
            note = "The agent's transaction is open but PostgreSQL aborted it at the error: nothing in it can be committed any more. " +
                "Ask the user, then call rollbackTransaction (it asks the user to confirm).";
        } else if (pending && undone) {
            note = "The agent's transaction is open and as it was before this call: the error did not touch it. " +
                "Ask the user, then call commitTransaction or rollbackTransaction (both ask the user to confirm).";
        } else if (pending) {
            // A statement after the error may have opened a new transaction: the one before it is gone when the server ended it
            note = (failure.getResult().has("ranAfterError")
                ? "The agent's transaction is open and not committed. If the server rolled back at the error (as at a deadlock, or with " +
                    "SQL Server XACT_ABORT), only what ran after it is in there and what was open before is lost: check the data first. "
                : "What ran, before and after the error, is in the agent's open transaction and not committed. ") +
                "Ask the user, then call commitTransaction or rollbackTransaction (both ask the user to confirm).";
        } else if (pendingBefore && (mode == Mode.READ_ONLY || mode == Mode.METADATA)) {
            note = TRANSACTION_LOST_NOTE;
        } else if (pendingBefore) {
            // Which of the two it was is not known: the server does not say it, and a procedure may have committed
            note = "The agent's transaction that was open before this call has ended: the server rolled it back at the error (as at a " +
                "deadlock, or with SQL Server XACT_ABORT), or the SQL ended it. Its uncommitted changes are lost unless the SQL committed " +
                "them, and what ran after its end may be committed. Check the data before running anything again.";
        } else if (isolated && (mode == Mode.READ_ONLY || mode == Mode.ROLLBACK || mode == Mode.ATOMIC && autoCommit)) {
            // READ_ONLY and ROLLBACK roll back every call; ATOMIC rolls back its own transaction on an error (runAtomic)
            note = "Nothing this call did was kept: this tool runs the call in its own transaction and rolled it back.";
        } else if (autoCommit && family == DbFamily.POSTGRESQL && failure.oneExecution) {
            // pgjdbc sends the statements of one execute with one Sync: the server runs them as one implicit transaction
            note = "Auto-commit: PostgreSQL ran the statements of this call as one transaction, so the error rolled all of them " +
                "back, unless the SQL committed by itself. Check the data before running anything again.";
        } else if (autoCommit) {
            note = "Auto-commit: " + (unanswered
                ? "the statement that was canceled or timed out ended without the server's answer, so it may have been done and committed; "
                : "") +
                "statements that ran before or after the error are already committed; a failed procedure call " +
                "may have committed part of its work. Check the data before running anything again.";
        } else {
            note = "No agent transaction is open in the session of this call: nothing that ran is waiting for a commit.";
        }
        if (!others.isEmpty()) {
            note += " Another session of the agent holds an open transaction that this call was not part of (" +
                String.join(", ", others.stream().map(AgentSql::describeDatabase).toList()) + "): it is not committed, and if this " +
                "call waited for a lock, that transaction may hold it. In that case ask the user, then call commitTransaction or " +
                "rollbackTransaction (both ask the user to confirm) before running this again.";
        }
        failure.getResult().addProperty("transactionOpen", lostNote == null && (pending || !isolated && sharedOpen));
        failure.getResult().addProperty(TRANSACTION_NOTE, note);
    }

    /**
     * @param ownTransaction the call ran in a transaction of its own, which was rolled back
     * @param committed      the server committed each statement of the call
     */
    @NotNull
    private static String describeWrittenRows(@NotNull WrittenRows written, boolean ownTransaction, boolean committed) {
        String rows = Character.toUpperCase(written.rows().charAt(0)) + written.rows().substring(1);
        boolean several = written.rows().startsWith("rows"); //$NON-NLS-1$
        String stay = several ? "stay" : "stays";
        if (Boolean.FALSE.equals(written.transactional())) {
            return "Nothing could be taken back: " + written.table() + " has no transactions (engine " + written.engine() + "). " + rows +
                " of this call " + stay + " in it, with the changed values. Tell the user.";
        }
        if (ownTransaction || written.undone()) {
            return written.transactional() != null
                ? "Nothing this call did was kept: the application took its rows back."
                : "The application took back the rows of this call, unless the engine of " + written.table() +
                    " has no transactions (such as MyISAM). Check the data before running anything again.";
        }
        return rows + " of this call " + (committed
            ? (several ? "are" : "is") + " committed and " + stay + ", with the changed values: this session commits every statement at once"
            : stay + " in the open transaction, with the changed values") + ". Tell the user.";
    }

    /**
     * The rows of a call that had been written when it was found that the server stored other values than the given ones.
     *
     * @param rows          their numbers in the call, in words
     * @param engine        the table's engine, null if the server does not tell it
     * @param transactional whether the engine can roll back, null if the server does not tell it
     * @param undone        the application rolled back to a savepoint before the call's first row
     */
    record WrittenRows(
        @NotNull String table,
        @NotNull String rows,
        @Nullable String engine,
        @Nullable Boolean transactional,
        boolean undone
    ) {
    }

    /**
     * The result a failed call carries ({@link PartialResultException}) somewhere in an exception chain, or null.
     */
    @Nullable
    public static JsonObject getPartialResult(@NotNull Throwable error) {
        for (Throwable e = error; e != null; e = e.getCause() == e ? null : e.getCause()) {
            if (e instanceof PartialResultException partial) {
                return partial.getResult();
            }
        }
        return null;
    }

    /**
     * A failed call whose result must still go to the model: everything it returned around the error, in order, and what
     * became of what it ran (the transaction state, added by {@link #run}). Its message summarizes the failure. The tool's
     * result is an error that shows all of it (docs/chromite/ai-agent.md "배치의 부분 실패").
     */
    public static final class PartialResultException extends SQLException {
        private final transient JsonObject result;
        // The statements went to the server in one execution (runSql), not one by one (runScript)
        private final boolean oneExecution;
        // The tool did not go on (it refused, or the script was canceled between two statements); no statement failed
        private final boolean refusal;
        // What the server had stored already when the tool found it wrong
        @Nullable
        private final transient WrittenRows writtenRows;

        PartialResultException(@NotNull String message, @NotNull SQLException error, @NotNull WrittenRows writtenRows) {
            super(message, error);
            this.result = new JsonObject();
            this.oneExecution = false;
            this.refusal = false;
            this.writtenRows = writtenRows;
        }

        PartialResultException(
            @NotNull String message,
            @NotNull SQLException firstError,
            @NotNull JsonObject result,
            boolean oneExecution
        ) {
            super(message, firstError.getSQLState(), firstError.getErrorCode(), firstError);
            this.result = result;
            this.oneExecution = oneExecution;
            this.refusal = false;
            this.writtenRows = null;
        }

        /**
         * The tool itself did not go on after something may have run: a refusal, or a script canceled between two statements.
         */
        PartialResultException(@NotNull String message, @Nullable AIToolArgumentException cause, @NotNull JsonObject result) {
            super(message, cause);
            this.result = result;
            this.oneExecution = false;
            this.refusal = true;
            this.writtenRows = null;
        }

        @NotNull
        public JsonObject getResult() {
            return result;
        }
    }

    /**
     * A commit was sent and its answer never came. The message is for the model; the user is told in the UI language.
     */
    public static final class CommitUnansweredException extends DBException {
        CommitUnansweredException(@NotNull Throwable error) {
            super("The server did not answer the commit: it is not known whether the changes were saved. " +
                "Nothing was sent again. Check the data before running anything again.", error);
        }
    }

    /**
     * Rolls back the transaction of a call that ran in one of its own. When that fails, the session is not used again: a
     * switch back to auto-commit or a later commit would commit what could not be rolled back. It is aborted, not closed:
     * closing commits on Oracle.
     *
     * @return false when the session was given up
     */
    private static boolean rollbackOwn(@NotNull AgentContext agentContext, @NotNull Connection connection) {
        try {
            connection.rollback();
            return true;
        } catch (SQLException e) {
            if (JDBCUtils.isRollbackWarning(e)) {
                return true;
            }
            log.debug("Rollback of an agent call failed, its session is given up", e);
        }
        agentContext.rollbackFailed = true;
        try {
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException e) {
            log.debug("Can't abort the session of an agent call", e);
        }
        return false;
    }

    /**
     * The call reads in the agent's open transaction (PostgreSQL): the server would answer {@code pg_stat_activity} and the
     * statistics views from the snapshot taken at their first read in that transaction, so sessions, waits and counters that
     * changed since would not show. Clearing it changes nothing else in the transaction.
     */
    private static void clearStatisticsSnapshot(@NotNull Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT pg_catalog.pg_stat_clear_snapshot()"); //$NON-NLS-1$
        } catch (SQLException e) {
            // An aborted transaction fails the call's own statements with the server's message
            log.debug("Can't clear the statistics snapshot of the agent transaction", e);
        }
    }

    /**
     * Runs a reading call in the agent's open transaction. Where the server has savepoints for it, all that the call did is
     * undone: on PostgreSQL its error would abort the transaction, and on all three a view or a function behind a read may
     * write there, unasked. PostgreSQL also refuses such a write, as in the call's own read-only transaction
     * ({@link #runReadOnly}); in an open one MySQL and MariaDB don't take that, and tables without transactions keep it.
     * SQL Server has no use for a savepoint: an error that rolls back takes the whole transaction. Oracle refuses a write in a
     * SELECT, and its errors undo only their statement.
     */
    private static <T> T runUndone(
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Runner runner,
        @NotNull Work<T> work
    ) throws Exception {
        SqlReadings.Server server = SqlReadings.Server.of(dataSource);
        boolean postgres = server == SqlReadings.Server.POSTGRESQL;
        if (!postgres && server != SqlReadings.Server.MYSQL && server != SqlReadings.Server.MARIADB) {
            if (family == DbFamily.POSTGRESQL) {
                clearStatisticsSnapshot(connection);
            }
            return work.run(connection, runner);
        }
        try {
            execute(connection, "SAVEPOINT " + READ_SAVEPOINT); //$NON-NLS-1$
        } catch (SQLException e) {
            // The transaction is aborted already: the result says so
            throw new PartialResultException(AIToolExecutor.getMessage(e), e, new JsonObject(), true);
        }
        runner.undone = true;
        T result;
        try {
            if (postgres) {
                execute(connection, "SET TRANSACTION READ ONLY"); //$NON-NLS-1$
                clearStatisticsSnapshot(connection);
            }
            result = work.run(connection, runner);
        } catch (Exception e) {
            try {
                undoRead(dataSource, connection);
            } catch (SQLException undoError) {
                // The transaction is asked about after the call; the call's own error is the one to tell
                log.debug("Can't undo a failed read of the agent", undoError);
            }
            throw e;
        }
        try {
            undoRead(dataSource, connection);
        } catch (SQLException e) {
            if (isTransactionOpen(dataSource, connection) || connection.isClosed()) {
                throw e;
            }
            // An error that the tool went on after ended the transaction (MySQL, MariaDB: a deadlock)
            log.debug("The agent's transaction ended during a read", e);
        }
        return result;
    }

    private static void undoRead(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        String rollback = "ROLLBACK TO SAVEPOINT " + READ_SAVEPOINT; //$NON-NLS-1$
        try {
            execute(connection, rollback);
        } catch (SQLException e) {
            if (!JDBCTransactionProbe.isAborted(dataSource, connection)) {
                throw e;
            }
            // PostgreSQL: a cancel meant for the read's statement reached this one. The savepoint is still there
            execute(connection, rollback);
        }
        execute(connection, "RELEASE SAVEPOINT " + READ_SAVEPOINT); //$NON-NLS-1$
    }

    private static void execute(@NotNull Connection connection, @NotNull String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static <T> T runReadOnly(
        @NotNull AgentContext agentContext,
        @NotNull Connection connection,
        @NotNull DbFamily family,
        @NotNull Runner runner,
        @NotNull Work<T> work
    ) throws Exception {
        boolean autoCommit = connection.getAutoCommit();
        boolean readOnly = connection.isReadOnly();
        try {
            connection.setAutoCommit(false);
            switch (family) {
                // pgjdbc starts the transaction with BEGIN READ ONLY
                case POSTGRESQL -> connection.setReadOnly(true);
                // MySQL/MariaDB: SET TRANSACTION would only apply to the NEXT transaction, and a call that starts none (SHOW)
                // would leave it for a later write; START TRANSACTION begins the read-only transaction now
                case MYSQL, MARIADB -> {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("START TRANSACTION READ ONLY"); //$NON-NLS-1$
                    }
                }
                // Oracle: SET TRANSACTION begins the transaction
                case ORACLE -> {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("SET TRANSACTION READ ONLY"); //$NON-NLS-1$
                    }
                }
                default -> {
                    // SQL Server has no read-only transactions: the rollback below is the second guard
                }
            }
            return work.run(connection, runner);
        } finally {
            if (rollbackOwn(agentContext, connection)) {
                try {
                    if (connection.isReadOnly() != readOnly) {
                        connection.setReadOnly(readOnly);
                    }
                    connection.setAutoCommit(autoCommit);
                } catch (SQLException e) {
                    log.debug("Can't restore the agent connection state", e);
                }
            }
        }
    }

    /**
     * Runs the work in a transaction of its own that is always rolled back. Auto-commit is turned off on the driver
     * connection; while it is off the context's record says manual-commit mode too ({@link #recordManualCommit}), and
     * says auto-commit again when the call ends, also after a failure.
     */
    private static <T> T runRolledBack(
        @NotNull AgentContext agentContext,
        @NotNull Connection connection,
        @NotNull Runner runner,
        @NotNull Work<T> work
    ) throws Exception {
        boolean autoCommit = connection.getAutoCommit();
        QMMConnectionInfo recorded = null;
        try {
            connection.setAutoCommit(false);
            recorded = autoCommit ? recordManualCommit(runner.context) : null;
            return work.run(connection, runner);
        } finally {
            try {
                if (rollbackOwn(agentContext, connection)) {
                    connection.setAutoCommit(autoCommit);
                }
            } finally {
                if (recorded != null) {
                    recorded.changeTransactional(false);
                }
            }
        }
    }

    /**
     * Makes the record of an auto-commit agent context ({@link QMUtils#getTransactionState}) say manual-commit mode, as
     * its driver connection is during a {@link Mode#ROLLBACK} call. Model code given the call's session reads that record:
     * a database's own query planner that ends the session's transaction finds the session in manual-commit mode and
     * goes on only when the record says manual-commit mode with nothing in it. After the switch on the driver alone the
     * record still said auto-commit mode, and the planner refused. With the record true it sees a manual-commit session
     * in which nothing was recorded since it began (the agent's session has logging off), which is the call's own new
     * transaction. Set on the record only: no event goes out and the transaction tracker is not told, so nothing shows
     * the agent's context or asks its database beside the call.
     *
     * @return the record to set back to auto-commit mode when the call ends, or null when there is none to change
     */
    @Nullable
    private static QMMConnectionInfo recordManualCommit(@NotNull DBCExecutionContext context) {
        QMMConnectionInfo record = QMUtils.getCurrentConnection(context);
        if (record == null || record.isClosed() || record.isTransactional()) {
            return null;
        }
        record.changeTransactional(true);
        return record;
    }

    /**
     * What an error of a call did to the open transaction of the shared session.
     */
    private enum SharedError {
        /** Nothing that the application knows of: the server undid the failed statement, or the whole transaction (SQL Server) */
        NONE,
        /** The transaction can only be rolled back any more (PostgreSQL) */
        ABORTED,
        /** The application undid what was sent with the failed statement ({@link Runner#runGuarded}) */
        STATEMENT_UNDONE,
        /** The application undid the whole call */
        CALL_UNDONE
    }

    /**
     * An {@link Mode#ATOMIC} call in the agent's open transaction or in the shared session of a "single connection" connection:
     * an error rolls nothing back here, so what ran before it stays, unless {@link Runner#runGuarded} undoes the call. The
     * failure carries a result, to which {@link #run} adds the state of the transaction as for a {@link Mode#NATIVE} call.
     */
    private static <T> T runWithoutOwnTransaction(
        @NotNull Connection connection,
        @NotNull Runner runner,
        @NotNull Work<T> work
    ) throws Exception {
        try {
            return work.run(connection, runner);
        } catch (PartialResultException e) {
            throw e;
        } catch (Exception e) {
            if (!(e instanceof SQLException) && runner.started == 0) {
                // A wrong argument, found before anything ran
                throw e;
            }
            String message = AIToolExecutor.getMessage(e);
            if (e instanceof AIToolArgumentException refusal) {
                throw new PartialResultException(message, refusal, new JsonObject());
            }
            throw new PartialResultException(
                message, e instanceof SQLException error ? error : new SQLException(message, e), new JsonObject(), false);
        }
    }

    // Auto-commit context without an open transaction: the call's own statements in one transaction (what auto-commit would
    // keep anyway, without half-applied batches); a failure rolls back only this call's own work
    private static <T> T runAtomic(
        @NotNull AgentContext agentContext,
        @NotNull DBPDataSource dataSource,
        @NotNull Connection connection,
        @NotNull Runner runner,
        @NotNull Work<T> work
    ) throws Exception {
        boolean ended = true;
        try {
            connection.setAutoCommit(false);
            T result = work.run(connection, runner);
            if (JDBCTransactionProbe.isAborted(dataSource, connection)) {
                // PostgreSQL would roll the aborted transaction back and report success: the call must not say it committed
                throw new SQLException(ATOMIC_ABORTED_MESSAGE);
            }
            try {
                connection.commit();
            } catch (SQLException e) {
                if (connection.isClosed() || DBExecUtils.isAnswerLost(dataSource, e)) {
                    throw new CommitUnansweredException(e);
                }
                throw e;
            }
            return result;
        } catch (Exception e) {
            ended = rollbackOwn(agentContext, connection);
            throw e;
        } finally {
            if (ended) {
                connection.setAutoCommit(true);
            }
        }
    }

    /**
     * Whether the agent's connection has a transaction that holds something or was begun explicitly, asked from the
     * database with the same rule as the query windows ({@link JDBCTransactionProbe}). Unknown counts as open: a false
     * "closed" could let a later call end the transaction silently. A database without a probe is unknown in manual
     * commit; in auto-commit mode its statements ended their own transactions, except after a BEGIN, which SQLite's
     * dialect tells ({@link JDBCTransactionRestore#isTransactionOpen}). A lost session has no transaction.
     */
    static boolean isTransactionOpen(@NotNull DBPDataSource dataSource, @NotNull Connection connection) throws SQLException {
        if (connection.isClosed()) {
            return false;
        }
        DBCServerTransaction answer = JDBCTransactionProbe.probe(dataSource, connection);
        if (answer == null) {
            if (!connection.getAutoCommit()) {
                return true;
            }
            try {
                return dataSource.getSQLDialect() instanceof JDBCTransactionRestore restore
                    && restore.isTransactionOpen(dataSource, connection);
            } catch (SQLException e) {
                log.debug("Can't ask whether the agent's transaction is open", e);
                return true;
            }
        }
        return switch (answer.kind()) {
            case NONE, EMPTY -> false;
            case HOLDING, UNVERIFIED, FAILED -> true;
        };
    }

    /**
     * After a commit or rollback: whether the database says a transaction is still there. A database without a probe,
     * or a failed question, counts as ended: the driver's commit or rollback succeeded.
     */
    private static boolean isStillOpen(@NotNull DBPDataSource dataSource, @NotNull Connection connection) {
        DBCServerTransaction answer = JDBCTransactionProbe.probe(dataSource, connection);
        return answer != null && (answer.kind() == DBCServerTransaction.Kind.HOLDING || answer.kind() == DBCServerTransaction.Kind.UNVERIFIED);
    }

    /**
     * Describes the agent's open transactions on a connection (one per agent context), empty when none.
     * English: the text goes to the AI model (getTransactionStatus).
     */
    @NotNull
    public static List<String> getPendingTransactions(@NotNull DBPDataSourceContainer container) {
        List<String> result = new ArrayList<>();
        for (String database : getPendingTransactionDatabases(container)) {
            result.add(describeDatabase(database));
        }
        return result;
    }

    @NotNull
    private static String describeDatabase(@NotNull String database) {
        return database.isEmpty() ? "default database" : "database " + database; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Those of {@link #getPendingTransactions} that an error aborted (PostgreSQL), as the driver knows it.
     */
    @NotNull
    static List<String> getAbortedTransactions(@NotNull DBPDataSourceContainer container) {
        List<String> result = new ArrayList<>();
        for (Map.Entry<ContextKey, List<AgentContext>> e : pools.entrySet()) {
            if (e.getKey().containerId().equals(container.getId())) {
                for (AgentContext agentContext : snapshot(e.getValue())) {
                    if (agentContext.pending && agentContext.context instanceof JDBCExecutionContext context
                        && context.getConnectionOrNull() instanceof Connection connection
                        && JDBCTransactionProbe.isAborted(context.getDataSource(), connection)
                    ) {
                        result.add(describeDatabase(e.getKey().database()));
                    }
                }
            }
        }
        return result;
    }

    /**
     * Databases of the agent's open transactions on a connection (one per agent context; empty string for the default
     * database), empty when none.
     */
    @NotNull
    public static List<String> getPendingTransactionDatabases(@NotNull DBPDataSourceContainer container) {
        List<String> result = new ArrayList<>();
        for (Map.Entry<ContextKey, List<AgentContext>> e : pools.entrySet()) {
            if (!e.getKey().containerId().equals(container.getId())) {
                continue;
            }
            for (AgentContext agentContext : snapshot(e.getValue())) {
                if (agentContext.pending) {
                    result.add(e.getKey().database());
                }
            }
        }
        return result;
    }

    /**
     * The agent's sessions on a connection that hold its open transactions.
     */
    @NotNull
    public static List<DBCExecutionContext> getPendingSessions(@NotNull DBPDataSourceContainer container) {
        return pools.entrySet().stream()
            .filter(e -> e.getKey().containerId().equals(container.getId()))
            .flatMap(e -> snapshot(e.getValue()).stream())
            .filter(agentContext -> agentContext.pending)
            .map(agentContext -> agentContext.context)
            .toList();
    }

    /**
     * Closes these sessions of the agent without ending their transactions first: they do not answer, and the user chose to
     * end them. A session that a call still uses is left to the close of its connection.
     */
    public static void closeSessions(@NotNull Collection<DBCExecutionContext> sessions) {
        for (List<AgentContext> pool : pools.values()) {
            for (AgentContext agentContext : snapshot(pool)) {
                if (sessions.contains(agentContext.context) && agentContext.lock.tryLock()) {
                    try {
                        discard(agentContext);
                    } finally {
                        agentContext.lock.unlock();
                    }
                }
            }
        }
    }

    /**
     * Like {@link #getPendingTransactionDatabases(DBPDataSourceContainer)}, but only the transactions that a writing call may
     * run in. More than one only when two calls at once have left one each: the call takes the first, and once that is ended
     * the other.
     *
     * @param database the call's database argument
     * @param schema   the schema a saved query names, or null
     */
    @NotNull
    static List<String> getCallTransactionDatabases(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema
    ) throws DBException {
        ContextKey key = findKey(monitor, container, database, schema);
        return snapshot(pools.getOrDefault(key, List.of())).stream().filter(c -> c.pending).map(c -> key.database()).toList();
    }

    /**
     * The agent's open transaction in a database as the confirmation dialog lists it, in the UI language.
     *
     * @param database        database of the transaction, empty for the default database
     * @param implicitCommitBy product that commits it implicitly before the call's DDL, or null
     */
    @NotNull
    public static AIPendingTransaction pendingAgentTransaction(@NotNull String database, @Nullable String implicitCommitBy) {
        String description;
        if (implicitCommitBy == null) {
            description = database.isEmpty() ? AIToolsMessages.pending_agent_work_default
                : NLS.bind(AIToolsMessages.pending_agent_work_database, database);
        } else {
            description = database.isEmpty() ? NLS.bind(AIToolsMessages.pending_agent_work_ddl_default, implicitCommitBy)
                : NLS.bind(AIToolsMessages.pending_agent_work_ddl_database, database, implicitCommitBy);
        }
        return new AIPendingTransaction(AIToolsMessages.pending_owner_agent, description, true);
    }

    /**
     * Commits or rolls back the agent's open transactions on a connection. Only for an explicit, confirmed user decision.
     *
     * @return number of transactions ended
     */
    public static int endTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        boolean commit
    ) throws DBException {
        return endTransaction(monitor, container, commit, List.of());
    }

    /**
     * @param except sessions to leave as they are ({@link #getPendingSessions})
     */
    public static int endTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        boolean commit,
        @NotNull Collection<DBCExecutionContext> except
    ) throws DBException {
        return endTransactions(monitor, key -> key.containerId().equals(container.getId()), except, commit);
    }

    /**
     * Commits or rolls back the transactions of {@link #getCallTransactionDatabases} and no other: the call that the user was
     * asked about leaves the rest open.
     */
    static void endCallTransaction(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema,
        boolean commit
    ) throws DBException {
        endTransactions(monitor, findKey(monitor, container, database, schema)::equals, List.of(), commit);
    }

    private static int endTransactions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Predicate<ContextKey> asked,
        @NotNull Collection<DBCExecutionContext> except,
        boolean commit
    ) throws DBException {
        int count = 0;
        for (Map.Entry<ContextKey, List<AgentContext>> e : List.copyOf(pools.entrySet())) {
            if (!asked.test(e.getKey())) {
                continue;
            }
            for (AgentContext agentContext : snapshot(e.getValue())) {
                if (!agentContext.pending || except.contains(agentContext.context)) {
                    continue;
                }
                agentContext.lock.lock();
                boolean commitSent = false;
                try (JDBCSession session = (JDBCSession) agentContext.context.openSession(
                    monitor, DBCExecutionPurpose.UTIL, CONTEXT_NAME)
                ) {
                    Connection connection = session.getOriginal();
                    DBPDataSource dataSource = agentContext.context.getDataSource();
                    // Commit until the database has no transaction left (SQL Server: one COMMIT per nested BEGIN TRAN)
                    for (int i = 0; i < MAX_NESTED_COMMITS && (i == 0 || isStillOpen(dataSource, connection)); i++) {
                        if (commit && JDBCTransactionProbe.isAborted(dataSource, connection)) {
                            // PostgreSQL would roll the aborted transaction back and report success; it stays pending
                            throw JDBCTransactionProbe.abortedCommitError();
                        }
                        commitSent |= commit && !connection.isClosed();
                        JDBCTransactionStart.forget(connection);
                        if (connection.getAutoCommit()) {
                            // A transaction begun explicitly (BEGIN TRAN, BEGIN): the drivers refuse commit() in auto-commit mode
                            try (Statement statement = connection.createStatement()) {
                                statement.execute(commit ? "COMMIT" : "ROLLBACK"); //$NON-NLS-1$ //$NON-NLS-2$
                            }
                        } else if (commit) {
                            connection.commit();
                        } else {
                            connection.rollback();
                        }
                        if (!commit) {
                            break;
                        }
                    }
                    agentContext.pending = isStillOpen(dataSource, connection);
                    count++;
                } catch (SQLException ex) {
                    if (commitSent && (isSessionLost(agentContext)
                        || DBExecUtils.isAnswerLost(agentContext.context.getDataSource(), ex))
                    ) {
                        throw new CommitUnansweredException(ex);
                    }
                    String message = (commit ? "Commit" : "Rollback") + " failed: " + AIToolExecutor.getMessage(ex);
                    throw new DBException(isSessionLost(agentContext)
                        ? message + "\n" + OPEN_TRANSACTION_LOST + "." + NEXT_CALL_NOTE : message, ex); //$NON-NLS-1$ //$NON-NLS-2$
                } finally {
                    if (isSessionLost(agentContext)) {
                        discard(agentContext);
                    }
                    agentContext.lock.unlock();
                }
            }
        }
        return count;
    }

    /**
     * Whether a context is one of the agent's own (so that it is not counted as a query window).
     */
    public static boolean isAgentContext(@NotNull DBCExecutionContext context) {
        for (List<AgentContext> pool : pools.values()) {
            for (AgentContext agentContext : snapshot(pool)) {
                if (agentContext.isolated && agentContext.context == context) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the agent left a transaction open on this connection.
     */
    public static boolean hasPendingTransaction(@NotNull DBPDataSourceContainer container) {
        return !getPendingTransactions(container).isEmpty();
    }

    /**
     * Whether the agent's transaction is open in the session that the running tool call wrote in. Another session of the agent
     * on the connection can hold one that the call is not part of ({@link #hasPendingTransaction}).
     */
    static boolean isCallTransactionOpen(@NotNull DBPDataSourceContainer container) {
        CallTransaction call = callTransaction.get();
        return call != null && call.containerId().equals(container.getId()) && call.open();
    }

    /**
     * Whether the shared session a call ran in ({@link #isSharedSession}) holds a transaction now, by the same rule as the
     * query windows. Also when that can't be told: "not open" is only said when it is known.
     *
     * @param database the call's database argument: each PostgreSQL database has its own shared session
     */
    static boolean isSharedSessionTransactionOpen(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database
    ) {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null || !isSharedSession(container)) {
            return false;
        }
        try {
            DBCExecutionContext context = findSharedContext(monitor, container, dataSource, database);
            if (context != null) {
                return QMUtils.getTransactionState(context).isOpen();
            }
        } catch (DBException e) {
            log.debug("Can't find the shared session of the call", e); //$NON-NLS-1$
        }
        // The call is done and must not fail here: any shared session of the connection the agent used
        for (Map.Entry<ContextKey, List<AgentContext>> e : pools.entrySet()) {
            if (!e.getKey().containerId().equals(container.getId())) {
                continue;
            }
            for (AgentContext agentContext : snapshot(e.getValue())) {
                if (!agentContext.isolated && QMUtils.getTransactionState(agentContext.context).isOpen()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the agent works on the connection now (one of its contexts is taken) or left a transaction open on it.
     */
    public static boolean isInUse(@NotNull DBPDataSourceContainer container) {
        for (Map.Entry<ContextKey, List<AgentContext>> e : pools.entrySet()) {
            if (!e.getKey().containerId().equals(container.getId())) {
                continue;
            }
            for (AgentContext agentContext : snapshot(e.getValue())) {
                if (agentContext.pending || agentContext.lock.isLocked()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * When the agent last finished work on the connection, or 0 when it never worked on it.
     */
    public static long getLastUseTime(@NotNull DBPDataSourceContainer container) {
        return lastUse.getOrDefault(container.getId(), 0L);
    }

    /**
     * Picks a context of the pool and locks it (see the class comment for the rules); the caller unlocks it.
     */
    @NotNull
    private static AgentContext acquire(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @Nullable String database,
        @Nullable String schema,
        boolean databaseNamed,
        @NotNull String source,
        @NotNull Mode mode
    ) throws DBException {
        DBSCatalog catalog = database == null ? null : findDatabase(monitor, container, dataSource, database);
        ContextKey key = findKey(monitor, container, dataSource, catalog, schema);
        List<AgentContext> pool = pools.computeIfAbsent(key, k -> new ArrayList<>());
        while (true) {
            AgentContext chosen = pick(monitor, container, dataSource, catalog, pool, key, mode);
            if (chosen.replaced) {
                // Closed by the call this one waited for
                chosen.lock.unlock();
                continue;
            }
            boolean placed = false;
            try {
                if (mode == Mode.ROLLBACK && chosen.pending) {
                    throw new DBException("The agent has an uncommitted transaction on this connection; " +
                        "commit or roll it back first (commitTransaction / rollbackTransaction)");
                }
                if (chosen.start != null && chosen.home == null
                    && !chosen.start.equals(getStarts(dataSource).put(getInstance(dataSource, catalog).getName(), chosen.start))
                ) {
                    // The server or the connection's settings gave the session another place than the ones before it: the key
                    // was made for that one
                    discard(chosen);
                    key = findKey(monitor, container, dataSource, catalog, schema);
                    pool = pools.computeIfAbsent(key, k -> new ArrayList<>());
                    continue;
                }
                if (chosen.isolated) {
                    if (!chosen.pending && mode != Mode.NATIVE && mode != Mode.ATOMIC && chosen.context instanceof PostgreExecutionContext) {
                        endEmptyTransaction(monitor, chosen.context);
                    }
                    // The shared session's place is the user's: run refuses a different one (refuseSharedSessionSwitch)
                    applyPlace(monitor, chosen, DbFamily.of(container), catalog == null ? null : catalog.getName(), schema,
                        databaseNamed, source);
                }
                placed = true;
                return chosen;
            } catch (DBException e) {
                if (chosen.pending && isSessionLost(chosen)) {
                    discard(chosen);
                    throw openTransactionLost(key, mode, e);
                }
                if (chosen.home == null || chosen.pending) {
                    throw e;
                }
                // The session can't be moved back to where its calls start (MySQL: a session once in a database can't be in
                // none again) and holds nothing: a new one takes its place
                log.debug("The agent session can't be moved back, opening another one", e);
                discard(chosen);
            } finally {
                if (!placed) {
                    chosen.lock.unlock();
                }
            }
        }
    }

    /**
     * The key of the pool that a call takes its session from.
     *
     * @param database the call's database argument
     * @param schema   the schema a saved query names, or null
     */
    @NotNull
    private static ContextKey findKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database,
        @Nullable String schema
    ) throws DBException {
        CallPlace place = CallPlace.of(container, database);
        DBPDataSource dataSource = connect(monitor, container);
        DBSCatalog catalog = place.database() == null ? null : findDatabase(monitor, container, dataSource, place.database());
        return findKey(monitor, container, dataSource, catalog, schema != null ? schema : place.schema());
    }

    /**
     * {@link #createKey} after it is known where sessions start. The first call on an instance opens a session to learn it;
     * that session goes to the call's pool.
     */
    @NotNull
    private static ContextKey findKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @Nullable DBSCatalog catalog,
        @Nullable String schema
    ) throws DBException {
        DBSInstance instance = getInstance(dataSource, catalog);
        if (container.isForceUseSingleConnection() || getStarts(dataSource).containsKey(instance.getName())) {
            return createKey(monitor, container, dataSource, catalog, schema);
        }
        DBCExecutionContext first = instance.openIsolatedContext(monitor, CONTEXT_NAME, null);
        getStarts(dataSource).put(instance.getName(), Start.of(first));
        ContextKey key = createKey(monitor, container, dataSource, catalog, schema);
        List<AgentContext> pool = pools.computeIfAbsent(key, k -> new ArrayList<>());
        synchronized (pool) {
            pool.add(new AgentContext(first, true, pool, key));
        }
        return key;
    }

    @NotNull
    private static Map<String, Start> getStarts(@NotNull DBPDataSource dataSource) {
        return starts.computeIfAbsent(dataSource, d -> new ConcurrentHashMap<>());
    }

    /**
     * The key of a call's place. The connection's default database and the schema that sessions start in are the default place
     * also when the call names them. The shared session is the user's: its place is not the agent's to compare.
     */
    @NotNull
    private static ContextKey createKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @Nullable DBSCatalog catalog,
        @Nullable String schema
    ) {
        String database = catalog == null ? "" : catalog.getName(); //$NON-NLS-1$
        String schemaName = CommonUtils.notEmpty(schema);
        DBSInstance instance = getInstance(dataSource, catalog);
        Start start = getStarts(dataSource).get(instance.getName());
        if (container.isForceUseSingleConnection() || start == null) {
            return new ContextKey(container.getId(), database, schemaName);
        }
        String startDatabase = start.place().database();
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        boolean defaultInstance = instance == dataSource.getDefaultInstance();
        try {
            if (catalog != null && defaultInstance && startDatabase != null && isSame(monitor, root, startDatabase, database)) {
                database = ""; //$NON-NLS-1$
            }
            if (!schemaName.isEmpty() && !start.schemaChange()) {
                schemaName = ""; //$NON-NLS-1$
            } else if (!schemaName.isEmpty()) {
                DBSObject parent = catalog;
                if (catalog == null && root != null && startDatabase != null) {
                    parent = root.getChild(monitor, startDatabase);
                }
                DBSObjectContainer schemas = parent instanceof DBSObjectContainer schemaContainer ? schemaContainer : root;
                if (schemas != null && DBExecUtils.findDefaultObject(monitor, schemas, schemaName) instanceof DBSSchema found) {
                    schemaName = found.getName();
                }
                if ((database.isEmpty() || !defaultInstance) && schemaName.equals(start.place().schema())) {
                    schemaName = ""; //$NON-NLS-1$
                }
            }
        } catch (DBException e) {
            // The call itself reads the list again and says what is wrong
            log.debug("Can't compare the place of the call with where the sessions start", e);
        }
        return new ContextKey(container.getId(), database, schemaName);
    }

    /**
     * The call found the session of the agent's open transaction lost. It is refused, not run in a new session: the model
     * takes its earlier work for open and would commit only what follows. After a read the next write is refused too.
     */
    @NotNull
    private static DBException openTransactionLost(@NotNull ContextKey key, @NotNull Mode mode, @Nullable DBException error) {
        if (mode != Mode.NATIVE && mode != Mode.ATOMIC) {
            lostTransactions.put(key, false);
        }
        String message = "Not run. " + OPEN_TRANSACTION_LOST + ". Check the data before going on." + NEXT_CALL_NOTE; //$NON-NLS-1$ //$NON-NLS-2$
        return error == null ? new DBException(message) : new DBException(message + "\n" + AIToolExecutor.getMessage(error), error); //$NON-NLS-1$
    }

    /**
     * Takes a context of the pool, or a new one, and locks it.
     */
    @NotNull
    private static AgentContext pick(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @Nullable DBSCatalog catalog,
        @NotNull List<AgentContext> pool,
        @NotNull ContextKey key,
        @NotNull Mode mode
    ) throws DBException {
        AgentContext chosen = null;
        boolean locked = false;
        synchronized (pool) {
            // A reconnect replaces the data source: contexts of the old one are gone (with any transaction they had)
            for (AgentContext agentContext : List.copyOf(pool)) {
                if (agentContext.context.getDataSource() != dataSource || !agentContext.context.isConnected()) {
                    pool.remove(agentContext);
                    if (agentContext.pending) {
                        lostTransactions.put(key, false);
                    }
                    if (agentContext.isolated) {
                        closeQuietly(agentContext.context);
                    }
                } else if (agentContext.isolated && isSessionLost(agentContext) && agentContext.lock.tryLock()) {
                    // Lost since its last call
                    boolean pendingLost = agentContext.pending;
                    discard(agentContext);
                    agentContext.lock.unlock();
                    if (pendingLost) {
                        throw openTransactionLost(key, mode, null);
                    }
                }
            }
            if (mode == Mode.NATIVE || mode == Mode.ATOMIC) {
                refuseAfterLostTransaction(key, container);
            }
            AgentContext pending = pool.stream().filter(c -> c.pending).findFirst().orElse(null);
            if (pending != null && (mode == Mode.NATIVE || mode == Mode.ATOMIC)) {
                // Writes continue the open transaction
                chosen = pending;
            } else {
                if (pending != null && (mode == Mode.READ_ONLY || mode == Mode.METADATA) && pending.lock.tryLock()) {
                    chosen = pending;
                    locked = true;
                }
                for (AgentContext agentContext : pool) {
                    if (chosen == null && !agentContext.pending && agentContext.lock.tryLock()) {
                        chosen = agentContext;
                        locked = true;
                    }
                }
                if (chosen == null && pool.size() < MAX_CONTEXTS) {
                    chosen = open(monitor, container, dataSource, catalog, pool, key);
                    chosen.lock.lock();
                    locked = true;
                    pool.add(chosen);
                }
                if (chosen == null) {
                    chosen = pool.stream().filter(c -> !c.pending).findFirst().orElse(pool.getFirst());
                }
            }
        }
        if (!locked) {
            try {
                while (!chosen.lock.tryLock(LOCK_WAIT_MS, TimeUnit.MILLISECONDS)) {
                    if (monitor.isCanceled()) {
                        throw new DBException("Canceled while waiting for the agent's session");
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DBException("Interrupted while waiting for the agent's session", e);
            }
        }
        return chosen;
    }

    /**
     * The database a call named, by the lookup the query window uses: the one spelled exactly so, else the one the server
     * takes for it ignoring case. Its own name identifies the agent's sessions there: {@code Sales} and {@code sales} are
     * two databases on a server that tells them apart, and one on a server that does not.
     */
    @NotNull
    private static DBSCatalog findDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @NotNull String database
    ) throws DBException {
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        AgentModelLookup.Lookup<DBSCatalog> lookup = () ->
            root != null && DBExecUtils.findDefaultObject(monitor, root, database) instanceof DBSCatalog child ? child : null;
        // A database created after the model read the list is found after the connection's list is read again; a
        // connection whose model has no databases (Oracle: schemas) has nothing to read again for a database name
        DBSCatalog found = root != null && DBSCatalog.class.isAssignableFrom(root.getPrimaryChildType(monitor))
            ? AgentModelLookup.find(monitor, dataSource, database, null, lookup)
            : lookup.find();
        if (found == null) {
            throw new AIToolArgumentException("Database '" + database + "' not found on connection '" +
                container.getName() + "'. Call listDatabases.");
        }
        return found;
    }

    /**
     * Opens a session on the database's own instance (PostgreSQL) or the connection's; {@link #applyPlace} moves it. On a
     * connection whose calls run in the shared session, that session.
     */
    @NotNull
    private static AgentContext open(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @Nullable DBSCatalog catalog,
        @NotNull List<AgentContext> pool,
        @NotNull ContextKey key
    ) throws DBException {
        DBSInstance instance = getInstance(dataSource, catalog);
        if (!container.isForceUseSingleConnection()) {
            return new AgentContext(instance.openIsolatedContext(monitor, CONTEXT_NAME, null), true, pool, key);
        }
        if (instance instanceof DBSInstanceLazy lazy) {
            // A database without a session yet: opened as Object Explorer and a query window open it, and shared with them
            lazy.checkInstanceConnection(monitor);
        }
        DBCExecutionContext context = DBUtils.getDefaultContext(instance, false);
        if (context == null) {
            // A connection that is being opened again has none for a moment. In the pool it would fail every later call
            throw new DBException("Not run: connection '" + container.getName() + "' has no open session at the moment. Try again.");
        }
        return new AgentContext(context, false, pool, key);
    }

    @NotNull
    private static DBSInstance getInstance(@NotNull DBPDataSource dataSource, @Nullable DBSCatalog catalog) {
        DBSInstance owner = catalog == null ? null : DBUtils.getObjectOwnerInstance(catalog);
        return owner != null ? owner : dataSource.getDefaultInstance();
    }

    /**
     * The session that a call would run in on a connection whose agent calls run in the shared session
     * ({@link #isSharedSession}). Null when there is no such database, which the call itself says, and when the database has
     * no session yet: the user has no transaction there, and only the call opens the session ({@link #open}).
     *
     * @param database the call's database argument
     */
    @Nullable
    static DBCExecutionContext findSharedContext(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull DBPDataSource dataSource,
        @Nullable String database
    ) throws DBException {
        String name = CallPlace.of(container, database).database();
        DBSCatalog catalog = null;
        if (name != null) {
            try {
                catalog = findDatabase(monitor, container, dataSource, name);
            } catch (AIToolArgumentException e) {
                return null;
            }
        }
        return DBUtils.getDefaultContext(getInstance(dataSource, catalog), false);
    }

    /**
     * The database that a call will run in, for the question about it, or null when it is not known. No statement is sent for
     * it. A session of the agent's own is put where the call starts before each call ({@link #applyPlace}), so that place is
     * the answer; the shared session stays where the user has it, and its driver says where. For SQL Server and PostgreSQL:
     * the drivers of MySQL and MariaDB may not notice a {@code USE} ({@link AgentNames#currentDatabase}).
     */
    @Nullable
    static String getCallDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @Nullable String database
    ) throws DBException {
        CallPlace place = CallPlace.of(container, database);
        DBPDataSource dataSource = connect(monitor, container);
        DBSCatalog catalog = place.database() == null ? null : findDatabase(monitor, container, dataSource, place.database());
        if (isSharedSession(container)
            && DBUtils.getDefaultContext(getInstance(dataSource, catalog), false) instanceof JDBCExecutionContext shared) {
            Connection connection = shared.getConnectionOrNull();
            try {
                return connection == null ? null : connection.getCatalog();
            } catch (SQLException e) {
                throw new DBException("Can't read the current database of the session", e);
            }
        }
        if (catalog != null) {
            return catalog.getName();
        }
        // Opens the agent's session if there is none yet: until then it is not known where it starts
        findKey(monitor, container, dataSource, null, place.schema());
        Start start = getStarts(dataSource).get(getInstance(dataSource, null).getName());
        return start == null ? null : start.place().database();
    }

    @NotNull
    private static List<AgentContext> snapshot(@NotNull List<AgentContext> pool) {
        synchronized (pool) {
            return List.copyOf(pool);
        }
    }

    /**
     * Puts an agent session where the call starts and checks that it is there, by the rules of the query window
     * (docs/chromite/swing-query-library.md "머리말 DB를 쓸 수 없을 때"): some changes are ignored without an error (a schema
     * on SQL Server, a system schema on PostgreSQL). A new session is moved to the database and schema asked for, and where
     * it then is becomes its home; before every later call it is moved back there. Asked of the server each time: a
     * statement of an earlier call may have moved the session, and a rollback undoes PostgreSQL's {@code SET search_path}.
     *
     * @param database the database to be in as the model names it, or null for the connection's default
     */
    private static void applyPlace(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AgentContext agentContext,
        @NotNull DbFamily family,
        @Nullable String database,
        @Nullable String schema,
        boolean databaseNamed,
        @NotNull String source
    ) throws DBException {
        DBCExecutionContext context = agentContext.context;
        DBCExecutionContextDefaults<?, ?> contextDefaults = context.getContextDefaults();
        DBPDataSource dataSource = context.getDataSource();
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        if (contextDefaults == null) {
            if (database != null) {
                checkDatabase(monitor, context, root, database, null, schema, source);
            }
            return;
        }
        Place home = agentContext.home;
        PostgreExecutionContext postgres = context instanceof PostgreExecutionContext postgreContext ? postgreContext : null;
        String searchPath = null;
        if (postgres != null) {
            try {
                searchPath = postgres.readSearchPath(monitor);
            } catch (DBException e) {
                if (agentContext.pending) {
                    // An aborted transaction: nothing but its rollback can run, and the call's statement gets the server's error
                    log.debug("Can't read the search path of the agent session", e);
                    return;
                }
                throw e;
            }
            if (home != null && schema == null && searchPath.equals(home.searchPath())) {
                return;
            }
        }
        readPlace(monitor, contextDefaults, family);
        Place now = Place.of(contextDefaults, searchPath);
        if (home != null ? isAtHome(home, now, family, schema != null)
            : (database == null || database.equals(now.database())) && (schema == null || schema.equals(now.schema()))) {
            if (home == null) {
                agentContext.home = now;
                return;
            }
            // The key says that the call's place is where the session is (createKey): asked of the session itself
            if (database != null && now.database() != null) {
                checkDatabase(monitor, context, root, database, now.database(), schema, source);
            }
            if (schema != null) {
                checkSchema(monitor, context, contextDefaults, root, now, database, schema, databaseNamed, source);
            }
            return;
        }
        String target = database != null ? database : home != null ? home.database() : now.database();
        String targetSchema = schema != null || home == null ? schema : home.schema();
        String from = database == null && schema == null
            ? "the connection's default, which the SQL of an earlier call left" : source; //$NON-NLS-1$
        try {
            if (home != null && postgres != null) {
                // Not the change of the default schema: that one puts a schema in front of the path the session started with,
                // and it may recover from an error by ending the transaction
                postgres.restoreSearchPath(monitor, CommonUtils.notEmpty(home.searchPath()));
            } else {
                if (targetSchema != null && root != null && contextDefaults.supportsSchemaChange()) {
                    // The change looks the schema up in the model: one created after the model read the list is found after
                    // the list is read again
                    AgentModelLookup.find(monitor, dataSource, target, targetSchema, () -> {
                        DBSObject parent = target == null ? root : root.getChild(monitor, target);
                        return parent instanceof DBSObjectContainer schemas
                            && schemas.getChild(monitor, targetSchema) instanceof DBSSchema found ? found : null;
                    });
                }
                DBExecUtils.setExecutionContextDefaults(monitor, dataSource, context, target, now.database(), targetSchema);
            }
            readPlace(monitor, contextDefaults, family);
        } catch (DBException e) {
            throw placeRefusal(target, targetSchema, from, AIToolExecutor.getMessage(e));
        }
        now = Place.of(contextDefaults, postgres == null ? null : postgres.readSearchPath(monitor));
        if (target != null) {
            checkDatabase(monitor, context, root, target, now.database(), targetSchema, from);
        } else if (home != null && now.database() != null && family != DbFamily.OTHER) {
            // MySQL, MariaDB: a session that is in a database can't be in none again. Without an open transaction the caller
            // opens another session instead
            throw placeRefusal(null, null, from, "the session is in database '" + now.database() + "' and holds the agent's " + //$NON-NLS-1$ //$NON-NLS-2$
                "open transaction. The next call after commitTransaction or rollbackTransaction starts in no database again"); //$NON-NLS-1$
        }
        if (schema != null) {
            checkSchema(monitor, context, contextDefaults, root, now, database, schema, databaseNamed, from);
        } else if (home != null && postgres == null && isMoved(home.schema(), now.schema(), family)) {
            throw placeRefusal(target, targetSchema, from, "the session's default schema is '" + now.schema() + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (home == null) {
            agentContext.home = now;
        }
    }

    /**
     * PostgreSQL in manual commit: a statement that holds nothing (SET, SHOW) leaves the transaction the driver began for it.
     * It is not reported as open, and a reading call can't start its own read-only transaction inside it: the driver
     * refused the call after a {@code SET search_path}. The call's own rollback would end it anyway. No round trip without one.
     */
    private static void endEmptyTransaction(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        try (JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL, CONTEXT_NAME)) {
            Connection connection = session.getOriginal();
            if (!connection.getAutoCommit()) {
                JDBCTransactionStart.forget(connection);
                connection.rollback();
            }
        } catch (SQLException e) {
            throw new DBException(AIToolExecutor.getMessage(e), e);
        }
    }

    /**
     * Whether a session is still where its calls start. PostgreSQL compares the whole search path: a statement can add a
     * schema to it and leave the current schema the same.
     */
    private static boolean isAtHome(@NotNull Place home, @NotNull Place now, @NotNull DbFamily family, boolean schemaAsked) {
        if (home.searchPath() != null) {
            // The current schema also changes when the schema is dropped: it matters only to a call that asked for it
            return home.searchPath().equals(now.searchPath()) && (!schemaAsked || CommonUtils.equalObjects(home.schema(), now.schema()));
        }
        return !isMoved(home.database(), now.database(), family) && !isMoved(home.schema(), now.schema(), family);
    }

    /**
     * Whether a name of the session changed. No name means "none" where the database's own context reads it (a MySQL
     * session without a database), and "not known" for the drivers of the other databases, whose model names it.
     */
    private static boolean isMoved(@Nullable String home, @Nullable String now, @NotNull DbFamily family) {
        return home == null || now == null ? home != now && family != DbFamily.OTHER : !home.equals(now);
    }

    /**
     * Refuses the call when the session is not in the database. The context's answer counts, which it read from the server
     * for this call. The driver is asked only where the context can't tell: it names no database, or it names the session's
     * schema as one (generic connections whose session is asked with a statement). MySQL's driver does not notice a
     * {@code USE}, so its answer must not outweigh the server's. Where neither names the session's database there is nothing
     * to compare, and the call runs as in the query window.
     *
     * @param known the session's database as its context read it, or null
     */
    private static void checkDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @Nullable DBSObjectContainer root,
        @NotNull String database,
        @Nullable String known,
        @Nullable String schema,
        @NotNull String source
    ) throws DBException {
        if (isSame(monitor, root, database, known)) {
            return;
        }
        String actual = known;
        if (known == null || !(context instanceof PostgreExecutionContext) && known.equals(readName(monitor, context, false))) {
            // PostgreSQL's context knows its database, and asking the driver for the schema could begin a transaction
            String reported = readName(monitor, context, true);
            actual = reported != null ? reported : known;
        }
        if (actual != null && !isSame(monitor, root, database, actual)) {
            throw placeRefusal(database, schema, source, "the session is in database '" + actual + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Refuses the call when the schema it asked for is not the session's default schema.
     */
    private static void checkSchema(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull DBCExecutionContextDefaults<?, ?> contextDefaults,
        @Nullable DBSObjectContainer root,
        @NotNull Place now,
        @Nullable String database,
        @NotNull String schema,
        boolean databaseNamed,
        @NotNull String source
    ) throws DBException {
        if (now.schema() == null && !contextDefaults.supportsSchemaChange() && now.database() != null && !databaseNamed) {
            // A server without schemas (MySQL): the name can only mean a database
            if (!isSame(monitor, root, schema, now.database())) {
                throw placeRefusal(database, schema, source, "this server has no schemas and the session is in database '" + //$NON-NLS-1$
                    now.database() + "'"); //$NON-NLS-1$
            }
            return;
        }
        DBSObjectContainer schemas = contextDefaults.getDefaultCatalog() instanceof DBSObjectContainer container ? container : root;
        if (!isSame(monitor, schemas, schema, now.schema())) {
            // PostgreSQL names it above, and asking its driver would begin a transaction in a manual-commit session
            String reported = context instanceof PostgreExecutionContext ? null : readName(monitor, context, false);
            String actual = reported != null ? reported : now.schema();
            // Neither says a schema: the connection has none (SQLite), and the name is ignored as in the query window
            if (actual != null && !isSame(monitor, schemas, schema, reported)) {
                throw placeRefusal(database, schema, source, "the session's default schema is '" + actual + "'" + //$NON-NLS-1$ //$NON-NLS-2$
                    (contextDefaults.supportsSchemaChange() ? "" : " and this server can't change it for a session")); //$NON-NLS-1$
            }
        }
    }

    /**
     * Tells the model that the SQL it ran left the session in another database or schema: that place lasts for the call,
     * the next one starts at the session's home again ({@link #applyPlace}). Reads only; the move back waits for the next
     * call, so that nothing is added to an open transaction here.
     */
    private static void noteMoved(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AgentContext agentContext,
        @NotNull DbFamily family,
        boolean autoCommit,
        @NotNull JsonObject result
    ) {
        DBCExecutionContextDefaults<?, ?> contextDefaults = agentContext.context.getContextDefaults();
        Place home = agentContext.home;
        if (home == null || contextDefaults == null || family == DbFamily.OTHER && !autoCommit && !agentContext.pending) {
            // The last case: the read could begin a transaction that nothing would end
            return;
        }
        String searchPath = null;
        if (agentContext.context instanceof PostgreExecutionContext postgres) {
            try {
                searchPath = postgres.readSearchPath(monitor);
            } catch (DBException e) {
                // The SQL aborted its transaction
                log.debug("Can't read the search path of the agent session", e);
                return;
            }
        } else {
            refreshDefaults(monitor, contextDefaults);
        }
        Place now = Place.of(contextDefaults, searchPath);
        if (!isAtHome(home, now, family, false)) {
            result.addProperty("sessionNote", "This SQL moved its session to " + now.describe() + //$NON-NLS-1$ //$NON-NLS-2$
                " for this call only. The next call with the same database argument starts in " + home.describe() + //$NON-NLS-1$
                " again. To work there in later calls, call setCurrentDatabase."); //$NON-NLS-1$
        }
    }

    @NotNull
    private static AIToolArgumentException placeRefusal(
        @Nullable String database,
        @Nullable String schema,
        @NotNull String source,
        @Nullable String reason
    ) {
        String place = (database == null ? "" : "database '" + database + "'") + (database == null || schema == null ? "" : ", ") + //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            (schema == null ? "" : "schema '" + schema + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        return new AIToolArgumentException("Refused, nothing ran: the call can't run " + //$NON-NLS-1$
            (place.isEmpty() ? "without a database" : "in " + place) + " (" + source + "): " + reason); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Reads where the session is before a call runs in it. MySQL and MariaDB must answer: an earlier call's {@code USE} may
     * have left the session in another database.
     */
    private static void readPlace(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContextDefaults<?, ?> contextDefaults,
        @NotNull DbFamily family
    ) throws DBException {
        if (!AgentNames.isMySQL(family)) {
            refreshDefaults(monitor, contextDefaults);
            return;
        }
        try {
            contextDefaults.refreshDefaults(monitor, false);
        } catch (DBException e) {
            throw new DBException("Nothing ran: the session's current database can't be read: " + AIToolExecutor.getMessage(e), e);
        }
    }

    private static void refreshDefaults(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContextDefaults<?, ?> contextDefaults) {
        try {
            contextDefaults.refreshDefaults(monitor, false);
        } catch (DBException e) {
            // The names known before are compared, and the call's statement gets the server's error
            log.debug("Can't read the agent session's database and schema", e);
        }
    }

    /**
     * Whether the session's name is the one asked for: spelled the same, or the same object of a server that ignores case.
     */
    private static boolean isSame(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBSObjectContainer container,
        @NotNull String requested,
        @Nullable String actual
    ) throws DBException {
        if (requested.equals(actual)) {
            return true;
        }
        if (container == null || !requested.equalsIgnoreCase(actual)) {
            return false;
        }
        DBSObject object = DBExecUtils.findDefaultObject(monitor, container, requested);
        return object != null && object.getName().equals(actual);
    }

    /**
     * The current database ({@link AgentNames#currentDatabase}) or the schema as the driver reports it, or null: the
     * contexts of some drivers don't know it.
     */
    @Nullable
    private static String readName(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context, boolean database) {
        try (JDBCSession session = (JDBCSession) context.openSession(monitor, DBCExecutionPurpose.UTIL, CONTEXT_NAME)) {
            Connection connection = session.getOriginal();
            return CommonUtils.nullIfEmpty(database
                ? AgentNames.currentDatabase(connection, DbFamily.of(context.getDataSource().getContainer())) : connection.getSchema());
        } catch (Exception | LinkageError e) {
            log.debug("Can't read the agent session's current database or schema", e);
            return null;
        }
    }

    /**
     * The shared session's rule (app change #94): the agent never switches the database or schema of the session the user's
     * query windows use. A database or schema the call needs that is not the session's current one is refused; the same one
     * needs no switch and passes. The current one is what {@link AgentNames#currentDatabase} and the driver say now, or the
     * context's last read when the driver can't say; not on MySQL and MariaDB, where the server is asked and no answer
     * refuses the call.
     * A database whose own instance the call runs in (PostgreSQL) is that instance's current database. A server without
     * schemas compares or ignores the schema name as {@link #applyPlace} does on the isolated path.
     */
    private static void refuseSharedSessionSwitch(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Connection connection,
        @NotNull DBCExecutionContext context,
        @Nullable String database,
        @Nullable String schema,
        boolean databaseNamed,
        @NotNull String source
    ) throws DBException {
        DBCExecutionContextDefaults<?, ?> contextDefaults = context.getContextDefaults();
        DbFamily family = DbFamily.of(context.getDataSource().getContainer());
        if (database != null) {
            String current = readSharedDatabase(connection, family);
            if (CommonUtils.isEmpty(current) && contextDefaults != null && !AgentNames.isMySQL(family)) {
                current = contextDefaults.getCachedDefault().catalogName();
            }
            if (!isSessionDatabase(monitor, context, database, current)) {
                throw sharedSessionRefusal("this call would run in database '" + database + "' (" + source + "), but the session " + //$NON-NLS-1$
                    (CommonUtils.isEmpty(current) ? "can't tell its current database" : "is in database '" + current + "'"), //$NON-NLS-1$ //$NON-NLS-2$
                    SHARED_SWITCH_CANNOT, SHARED_SWITCH_INSTEAD);
            }
        }
        if (schema != null) {
            String current = null;
            try {
                JDBCTransactionStart.forget(connection);
                current = AgentNames.isMySQL(family) ? null : connection.getSchema();
            } catch (Throwable e) {
                // Drivers without schemas (MySQL) or without getSchema
                log.debug("Can't read the current schema of the shared session", e);
            }
            if (CommonUtils.isEmpty(current) && contextDefaults != null) {
                current = contextDefaults.getCachedDefault().schemaName();
            }
            DBSObjectContainer schemas = DBUtils.getAdapter(DBSObjectContainer.class, context.getDataSource());
            if (CommonUtils.isEmpty(current) && contextDefaults != null && !contextDefaults.supportsSchemaChange()) {
                current = AgentNames.isMySQL(family) ? readSharedDatabase(connection, family) : contextDefaults.getCachedDefault().catalogName();
                if (databaseNamed || current == null) {
                    return;
                }
            } else if (contextDefaults != null && contextDefaults.getDefaultCatalog() instanceof DBSObjectContainer catalog) {
                schemas = catalog;
            }
            if (!isSame(monitor, schemas, schema, CommonUtils.nullIfEmpty(current))) {
                throw sharedSessionRefusal("this call would run in schema '" + schema + "' (" + source + "), but the session " + //$NON-NLS-1$
                    (CommonUtils.isEmpty(current) ? "has no current schema" : "is in schema '" + current + "'"), //$NON-NLS-1$ //$NON-NLS-2$
                    SHARED_SWITCH_CANNOT, SHARED_SWITCH_INSTEAD);
            }
        }
    }

    /**
     * @throws DBException MySQL and MariaDB gave no answer: the call may not guess where it would run
     */
    @Nullable
    private static String readSharedDatabase(@NotNull Connection connection, @NotNull DbFamily family) throws DBException {
        try {
            return AgentNames.currentDatabase(connection, family);
        } catch (SQLException e) {
            if (AgentNames.isMySQL(family)) {
                throw new DBException("Nothing ran: the session's current database can't be read: " + AIToolExecutor.getMessage(e), e);
            }
            log.debug("Can't read the current database of the shared session", e);
            return null;
        }
    }

    /**
     * Whether a database name the call gave is the shared session's current database. The same name passes. A name that
     * differs only in case passes only when the lookup the isolated path uses ({@link #findDatabase}) resolves it to the
     * session's database: on a server with case-sensitive names ({@code Sales} and {@code sales} are two databases) the call
     * would otherwise run in the other one and answer as if it were the one asked for.
     */
    private static boolean isSessionDatabase(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull String database,
        @Nullable String current
    ) {
        if (CommonUtils.isEmpty(current)) {
            return false;
        }
        if (database.equals(current)) {
            return true;
        }
        if (!database.equalsIgnoreCase(current)) {
            return false;
        }
        try {
            DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, context.getDataSource());
            DBSObject child = root == null ? null : DBExecUtils.findDefaultObject(monitor, root, database);
            return child instanceof DBSCatalog catalog && current.equals(catalog.getName());
        } catch (DBException e) {
            log.debug("Can't resolve database '" + database + "' of the shared session", e);
            return false;
        }
    }

    /**
     * Cancels the statements the agent is running on a connection, through the cancel gate of their context
     * ({@link StatementBlock#cancel}), and ends its scripts there ({@link #runScript}).
     *
     * @return the number of statements and calls canceled: a wait for the connection behind another session's statement
     * ended, or the driver's cancel sent (a statement that ended meanwhile gets none); a script none of whose statements was
     * canceled counts as one
     */
    public static int cancelRunning(@NotNull DBPDataSourceContainer container) {
        // The scripts first: the error of a canceled statement must find its script canceled
        List<Runner> canceledScripts = List.copyOf(scripts.getOrDefault(container.getId(), Set.of()));
        canceledScripts.forEach(script -> script.cancelRequested = true);
        Set<JDBCSession> reached = new HashSet<>();
        int count = 0;
        for (StatementBlock block : List.copyOf(running.getOrDefault(container.getId(), Set.of()))) {
            try {
                if (block.cancel()) {
                    count++;
                    reached.add(block.session);
                }
            } catch (DBException e) {
                log.debug("Can't cancel an agent statement", e);
            }
        }
        for (Runner script : canceledScripts) {
            if (!reached.contains(script.session)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Forgets the agent contexts of a connection. Called after a disconnect, which the transaction guard of the disconnect
     * tool confirmed first (docs/chromite/ai-agent.md "트랜잭션 안전").
     */
    public static void closeContexts(@NotNull DBPDataSourceContainer container) {
        for (Map.Entry<ContextKey, List<AgentContext>> e : List.copyOf(pools.entrySet())) {
            if (e.getKey().containerId().equals(container.getId())) {
                pools.remove(e.getKey());
                for (AgentContext agentContext : snapshot(e.getValue())) {
                    if (agentContext.isolated) {
                        closeQuietly(agentContext.context);
                    }
                }
            }
        }
    }

    private static void closeQuietly(@NotNull DBCExecutionContext context) {
        try {
            context.close();
        } catch (Exception e) {
            log.debug("Can't close an agent context", e);
        }
    }

    /**
     * Runs statements with cancellation, parameters and result reading.
     */
    public static final class Runner {
        @FunctionalInterface
        private interface Wait {
            void run() throws DBCException, SQLException;
        }

        @FunctionalInterface
        private interface GuardedWork<T, E extends Exception> {
            T run() throws E;
        }

        private final DBRProgressMonitor monitor;
        private final DBPDataSourceContainer container;
        // The call's session: on a "single connection" connection its context is the query windows' one too
        private final JDBCSession session;
        private final JDBCExecutionContext context;
        private final AgentContext agentContext;
        // The user was asked about the call's one statement
        @Nullable
        private final AIToolRowChange rowChange;
        // A lone error also goes out as a PartialResultException, so that the result says the transaction state
        private final boolean keepsChanges;
        // Statements of the call that reached the driver, and those of them known to have only read (for the record of
        // the shared session, run())
        private int started;
        private int reads;
        // started and reads when a statement of the call last ended the session's transaction (endTracking), and when
        private int endedStarted;
        private int endedReads;
        private long endedTime;
        // The commit mode that a text of the call switched the shared session to, or null
        @Nullable
        private Boolean typedAutoCommit;
        // A statement of the call that may change data ended without the server's answer (checkAnswer)
        private boolean unanswered;
        // cancelQuery was called for the script that this runner runs (cancelRunning)
        private volatile boolean cancelRequested;
        // Of the last execute(): started before it, and the error at which the reading of its results ended
        private int startedBefore;
        @Nullable
        private SQLException lastError;
        // The parameters are values of a saved query (matchParameterTypes)
        private boolean matchTypes;
        // Kept until the call's work is done (refuseInSharedSession)
        @Nullable
        private DBCTransactionManager.ConnectionHold hold;
        // The call was refused before it ran anything
        private boolean refused;
        // The whole call runs in runGuarded
        private boolean guarded;
        // The call is undone in the agent's open transaction (runUndone)
        private boolean undone;
        // The texts of execute(), for what they did to the open transaction (isTransactionLost)
        private final List<String> sent = new ArrayList<>();

        // The call sends its statements with this runner only (NATIVE): what an open transaction holds is known from them
        private boolean sendsAll;

        Runner(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBPDataSourceContainer container,
            @NotNull JDBCSession session,
            @NotNull AgentContext agentContext,
            boolean keepsChanges,
            @Nullable AIToolRowChange rowChange
        ) {
            this.monitor = monitor;
            this.container = container;
            this.session = session;
            this.agentContext = agentContext;
            this.rowChange = rowChange;
            this.context = session.getExecutionContext();
            this.keepsChanges = keepsChanges;
        }

        @NotNull
        public DBRProgressMonitor getMonitor() {
            return monitor;
        }

        /**
         * Whether the state that an error leaves in the transaction outlasts the call: no rollback of the call's own ends it.
         */
        boolean isErrorKept() throws SQLException {
            return agentContext.pending && !undone
                || !agentContext.isolated && (!session.getOriginal().getAutoCommit() || QMUtils.getTransactionState(context).isOpen());
        }

        /**
         * Whether the call was canceled: by its monitor (the chat's Stop, an MCP cancel) or, for a script, by cancelQuery.
         */
        boolean isCanceled() {
            return cancelRequested || monitor.isCanceled();
        }

        /**
         * Whether the last {@link #execute}, which threw, was ended by the cancel of this call: before it reached the driver, or
         * by the error of a cancel. The same error without a cancel of this call is another session's or a time limit's.
         */
        boolean isEndedByCancel() {
            return isCanceled() && (lastError == null
                ? started == startedBefore
                : DBExecUtils.isExecutionCanceled(context.getDataSource(), lastError));
        }

        /**
         * The call's session, for model code that sends its statements through a session (a database's own query planner,
         * {@code PlanTools}): what it runs stays in the call's mode, on the agent's context.
         */
        @NotNull
        public JDBCSession getSession() {
            return session;
        }

        /**
         * The parameters bound from now on are values of a saved query, which the user ran in the query window: on PostgreSQL
         * they are bound as there, with the types the server accepts at their places ({@link PostgreParameterTypes}).
         */
        void matchParameterTypes() {
            matchTypes = true;
        }

        /**
         * Executes one statement (which may be a batch of several, or a procedure call) and reads every result to the
         * end: {@code {results:[table...], updateCounts:[], messages:[]}}.
         * <p>
         * An error does not end the reading while the driver can read past it (SQL Server: the server runs the rest of
         * the batch after a statement error; the same rule as the query window, {@link SQLBatchErrors#canReadPast}). An
         * error with anything else returned before or after it is thrown as a {@link PartialResultException} whose result
         * lists, in order, every result set, update count and error ({@code steps}) and says when statements ran after the
         * error ({@code ranAfterError}). A lone error is thrown as it is in a call that rolls back its own work, and
         * otherwise as a {@link PartialResultException} with the same message, so that the result says the transaction state.
         *
         * @param parameters values of {@code ?} placeholders (null binds SQL NULL)
         */
        @NotNull
        public JsonObject execute(
            @NotNull Connection connection,
            @NotNull String sql,
            @Nullable List<Object> parameters,
            @NotNull AgentLimits limits,
            boolean objects
        ) throws SQLException {
            startedBefore = started;
            lastError = null;
            sent.add(sql);
            awaitConnection();
            return agentContext.isolated || guarded || !SharedSessionRules.isGuardable(context, DbFamily.of(container), List.of(sql))
                ? executeStatement(connection, sql, parameters, limits, objects)
                : runGuarded(() -> executeStatement(connection, sql, parameters, limits, objects));
        }

        @NotNull
        private JsonObject executeStatement(
            @NotNull Connection connection,
            @NotNull String sql,
            @Nullable List<Object> parameters,
            @NotNull AgentLimits limits,
            boolean objects
        ) throws SQLException {
            BatchReport report = new BatchReport();
            List<String> messages = new ArrayList<>();
            boolean ended = false;
            try (Statement statement = parameters == null ? connection.createStatement() : prepare(connection, sql, parameters)) {
                startTracking(statement);
                Throwable thrown = null;
                if (rowChange != null) {
                    rowChange.statementStarted();
                }
                try {
                    // null: the reading stopped at an error that can't be read past
                    Boolean isResultSet;
                    JDBCTransactionStart.Sending sending = JDBCTransactionStart.sending(
                        context.getDataSource(), connection, sendsAll ? sql : null);
                    try {
                        isResultSet = parameters == null ? statement.execute(sql) : ((PreparedStatement) statement).execute();
                        sending.ended(true);
                    } catch (SQLException e) {
                        sending.ended(false);
                        // The first statement failed; the later ones of a batch may still have run
                        report.error(e);
                        isResultSet = canReadPast(e) ? nextResult(statement, report) : null;
                    }
                    while (isResultSet != null) {
                        collectWarnings(statement.getWarnings(), messages);
                        statement.clearWarnings();
                        if (isResultSet) {
                            try (ResultSet rs = statement.getResultSet()) {
                                report.table(AgentJson.readResultSet(rs, limits, objects));
                            } catch (SQLException e) {
                                // SQL Server reports a statement error while its rows are read (SELECT 1/0)
                                report.error(e);
                                if (!canReadPast(e)) {
                                    break;
                                }
                            }
                        } else {
                            int count = statement.getUpdateCount();
                            if (count == -1) {
                                break;
                            }
                            // Not a statement of the app's, which knows this by itself
                            report.count(context.getDataSource() instanceof SQLiteDataSource
                                ? (int) SQLiteUtils.getChangedRows(sql, count) : count);
                        }
                        isResultSet = nextResult(statement, report);
                    }
                } catch (Throwable e) {
                    thrown = e;
                    throw e;
                } finally {
                    Throwable error = thrown != null ? thrown : report.errors.isEmpty() ? null : report.errors.getFirst();
                    ended = endTracking(statement, sql, error);
                    if (rowChange != null) {
                        List<Long> counts = new ArrayList<>();
                        report.updateCounts.forEach(count -> counts.add(count.getAsLong()));
                        List<Throwable> errors = new ArrayList<>(report.errors);
                        if (thrown != null) {
                            errors.add(thrown);
                        }
                        rowChange.statementEnded(session, counts, errors);
                    }
                }
            }
            if (!report.errors.isEmpty()) {
                // The reading stops at the error of a cancel, so it is the last one
                lastError = report.errors.getLast();
                checkAnswer(sql, lastError);
                if (report.errors.size() == 1 && report.results.isEmpty() && report.updateCounts.isEmpty()) {
                    SQLException error = report.errors.getFirst();
                    if (!keepsChanges) {
                        throw error;
                    }
                    // A procedure or batch may have done work before its error that the driver did not return (MySQL and
                    // MariaDB read a CALL's response at execute and drop its earlier results): run() adds the transaction state
                    throw new PartialResultException(AIToolExecutor.getMessage(error), error, new JsonObject(), true);
                }
                throw failure(report, messages, sql);
            }
            if (!ended && report.updateCounts.isEmpty() && !context.getDataSource().getSQLDialect().isTransactionModifyingQuery(sql)) {
                // Read only, by the rule of the query manager's record (no update count, not a data-changing statement); a
                // statement that ended the transaction or switched the commit mode belongs to what was before
                reads++;
            }
            JsonObject result = new JsonObject();
            result.add("results", report.results);
            if (!report.updateCounts.isEmpty()) {
                result.add("updateCounts", report.updateCounts);
            }
            if (!messages.isEmpty()) {
                result.add("messages", toJson(messages));
            }
            return result;
        }

        /**
         * Moves to the next result ({@link Statement#getMoreResults()}). An error reported there for a later statement goes
         * to the report and the move is tried again while the driver can read past it.
         *
         * @return whether the next result is a result set, or null when the reading stops at an error
         */
        @Nullable
        private Boolean nextResult(@NotNull Statement statement, @NotNull BatchReport report) throws SQLException {
            for (int errors = 0; ; errors++) {
                try {
                    return statement.getMoreResults();
                } catch (SQLException e) {
                    report.error(e);
                    if (errors >= MAX_BATCH_ERRORS || !canReadPast(e) || statement.isClosed()) {
                        return null;
                    }
                }
            }
        }

        private boolean canReadPast(@NotNull SQLException error) {
            return SQLBatchErrors.canReadPast(context.getDataSource(), monitor, error);
        }

        /**
         * The failure of a call that returned an error and something more: the error positions are looked up only now,
         * after every result was read (the SQL Server driver reads the following results ahead when the error chain is walked).
         */
        @NotNull
        private PartialResultException failure(@NotNull BatchReport report, @NotNull List<String> messages, @NotNull String sql) {
            DBPErrorAssistant assistant = DBUtils.getAdapter(DBPErrorAssistant.class, context.getDataSource());
            for (int i = 0; i < report.errors.size(); i++) {
                SQLException error = report.errors.get(i);
                JsonObject step = report.errorSteps.get(i);
                if (error.getErrorCode() != 0) {
                    step.addProperty("code", error.getErrorCode());
                }
                DBPErrorAssistant.ErrorPosition[] positions = null;
                if (assistant != null) {
                    try {
                        positions = assistant.getErrorPosition(monitor, context, sql, error);
                    } catch (RuntimeException e) {
                        log.debug("Can't find the error position", e);
                    }
                }
                if (positions != null && positions.length > 0) {
                    if (positions[0].line >= 0) {
                        step.addProperty("line", positions[0].line + 1);
                    } else if (positions[0].position >= 0) {
                        step.addProperty("position", positions[0].position + 1);
                    }
                }
            }
            JsonObject result = new JsonObject();
            result.add("steps", report.steps);
            result.add("results", report.results);
            if (!report.updateCounts.isEmpty()) {
                result.add("updateCounts", report.updateCounts);
            }
            if (!messages.isEmpty()) {
                result.add("messages", toJson(messages));
            }
            JsonObject firstStep = report.errorSteps.getFirst();
            String first = AIToolExecutor.getMessage(report.errors.getFirst()) + (firstStep.has("line") ? " (line " + firstStep.get("line") + ")" : "");
            String after = describeCounts(report.updateCountsAfterError, report.resultSetsAfterError, report.errors.size() - 1);
            String message;
            if (after != null) {
                result.addProperty("ranAfterError", "Statements after the first error ran: " + after +
                    " came after it. The error did not undo them; transactionNote says whether they are committed.");
                message = "Statements after the error ran (" + after + " came after it). First error: " + first;
            } else {
                String before = describeCounts(report.updateCounts.size(), report.results.size(), 0);
                message = before == null ? first : first + "; before it: " + before;
            }
            return new PartialResultException(message, report.errors.getFirst(), result, true);
        }

        /**
         * Executes a query and returns one page of its rows: skips {@code offset} rows, reads up to the row limit.
         */
        @NotNull
        public JsonObject queryPage(
            @NotNull Connection connection,
            @NotNull String sql,
            int offset,
            @NotNull AgentLimits limits,
            boolean objects
        ) throws SQLException {
            return queryPage(connection, sql, offset, limits, objects, new JsonObject());
        }

        /**
         * Executes a query and returns one page of its rows: skips {@code offset} rows, reads up to the row limit and the size
         * limit of the whole page as written ({@link AgentJson.Rows#page}).
         *
         * @param members the tool's own members of the page, after its messages; they count in its size
         */
        @NotNull
        public JsonObject queryPage(
            @NotNull Connection connection,
            @NotNull String sql,
            int offset,
            @NotNull AgentLimits limits,
            boolean objects,
            @NotNull JsonObject members
        ) throws SQLException {
            awaitConnection();
            try (Statement statement = connection.createStatement()) {
                statement.setMaxRows(offset + limits.maxRows() + 1);
                startTracking(statement);
                Throwable thrown = null;
                try (ResultSet rs = statement.executeQuery(sql)) {
                    for (int i = 0; i < offset && rs.next(); i++) {
                        // skip
                    }
                    AgentJson.Rows rows = AgentJson.readRows(rs, limits, objects);
                    JsonObject more = new JsonObject();
                    List<String> messages = new ArrayList<>();
                    collectWarnings(statement.getWarnings(), messages);
                    if (!messages.isEmpty()) {
                        JsonArray json = new JsonArray();
                        messages.forEach(json::add);
                        more.add("messages", json);
                    }
                    members.entrySet().forEach(e -> more.add(e.getKey(), e.getValue()));
                    reads++;
                    return rows.page(offset, more);
                } catch (Throwable e) {
                    thrown = e;
                    throw e;
                } finally {
                    endTracking(statement, sql, thrown);
                }
            }
        }

        /**
         * Registers a statement the caller runs itself, for cancelQuery and the monitor; call again with false when done (in a
         * finally block: until then the statement counts as a tracked driver call of its context, {@link StatementBlock}).
         * The start waits while another session's statement runs on the connection.
         *
         * @throws SQLException at the start: the statement was canceled while it waited; it must not be executed, and no
         *                      call with false follows
         */
        public void track(@NotNull Statement statement, boolean start) throws SQLException {
            if (start) {
                startTracking(statement);
            } else {
                // The tools' own statements (inserts, exports, plans, server checks) cannot end a transaction but by an error,
                // which is not passed here: the context asks after each (SQLite) and records an end as rolled back
                endTracking(statement, null, null);
            }
        }

        /**
         * Runs the caller's prepared query of one number, as a tracked read of the call.
         */
        long count(@NotNull PreparedStatement statement) throws SQLException {
            startTracking(statement);
            try (ResultSet rs = statement.executeQuery()) {
                reads++;
                return rs.next() ? rs.getLong(1) : 0;
            } finally {
                endTracking(statement, null, null);
            }
        }

        /**
         * Executes a query and returns its first result set as a table.
         */
        @NotNull
        public JsonObject query(
            @NotNull Connection connection,
            @NotNull String sql,
            @Nullable List<Object> parameters,
            @NotNull AgentLimits limits,
            boolean objects
        ) throws SQLException {
            return firstTable(execute(connection, sql, parameters, limits, objects));
        }

        /**
         * The first result set of {@link #execute}'s result with its messages, or an empty table.
         */
        @NotNull
        static JsonObject firstTable(@NotNull JsonObject result) {
            JsonArray results = result.getAsJsonArray("results");
            if (results.isEmpty()) {
                JsonObject empty = new JsonObject();
                empty.add("columns", new JsonArray());
                empty.add("rows", new JsonArray());
                empty.addProperty("rowCount", 0);
                empty.addProperty("hasMore", false);
                return empty;
            }
            JsonObject table = results.get(0).getAsJsonObject();
            if (result.has("messages")) {
                table.add("messages", result.get("messages"));
            }
            return table;
        }

        /**
         * Runs an update with parameters and returns the update count.
         */
        public int update(@NotNull Connection connection, @NotNull String sql, @Nullable List<Object> parameters) throws SQLException {
            awaitConnection();
            try (PreparedStatement statement = prepare(connection, sql, parameters == null ? List.of() : parameters)) {
                startTracking(statement);
                Throwable thrown = null;
                try {
                    return statement.executeUpdate();
                } catch (Throwable e) {
                    thrown = e;
                    checkAnswer(sql, e);
                    throw e;
                } finally {
                    endTracking(statement, sql, thrown);
                }
            }
        }

        @NotNull
        private PreparedStatement prepare(
            @NotNull Connection connection,
            @NotNull String sql,
            @NotNull List<Object> parameters
        ) throws SQLException {
            PreparedStatement statement = connection.prepareStatement(sql);
            boolean postgres = matchTypes && context.getDataSource() instanceof PostgreDataSource;
            List<Object> values = postgres ? parameters.stream().map(Runner::toDriverDate).toList() : parameters;
            for (int i = 0; i < values.size(); i++) {
                bindValue(statement, i, values.get(i));
            }
            if (postgres) {
                PostgreParameterTypes.adjust(session, statement,
                    values.stream().map(value -> value instanceof NullValue ? null : value).toList(),
                    values.stream().map(Runner::getKind).toList(),
                    (original, i) -> bindValue(original, i, values.get(i)));
            }
            return statement;
        }

        private void bindValue(@NotNull PreparedStatement statement, int index, @Nullable Object value) throws SQLException {
            if (value instanceof NullValue typed) {
                statement.setNull(index + 1, typed.sqlType());
            } else if (value == null) {
                statement.setNull(index + 1, java.sql.Types.VARCHAR);
            } else if (value instanceof Long l) {
                statement.setLong(index + 1, l);
            } else if (value instanceof Integer n) {
                statement.setInt(index + 1, n);
            } else if (value instanceof String s) {
                statement.setString(index + 1, s);
            } else if (value instanceof LocalDate || value instanceof LocalDateTime) {
                Temporal date = (Temporal) value;
                if (matchTypes && context.getDataSource() instanceof PostgreDataSource) {
                    PostgreParameterTypes.bindDate(statement, index, date);
                } else {
                    AgentValues.bindDate(statement, index + 1, date, container);
                }
            } else {
                statement.setObject(index + 1, value);
            }
        }

        // pgjdbc sends the java.time values with a type, which a date the server reads by its place must not have. A date
        // that java.sql does not have stays: it is bound without a type by itself (bindValue)
        @Nullable
        private static Object toDriverDate(@Nullable Object value) {
            return value instanceof LocalDate date && DateTimeDataFormatter.isInJavaCalendar(date) ? java.sql.Date.valueOf(date)
                : value instanceof LocalDateTime time && DateTimeDataFormatter.isInJavaCalendar(time) ? java.sql.Timestamp.valueOf(time)
                : value;
        }

        @NotNull
        private static PostgreParameterTypes.Kind getKind(@Nullable Object value) {
            if (value == null || value instanceof String) {
                return PostgreParameterTypes.Kind.TEXT;
            }
            if (value instanceof java.sql.Date || value instanceof LocalDate
                || value instanceof NullValue date && date.sqlType() == java.sql.Types.DATE
            ) {
                return PostgreParameterTypes.Kind.DATE;
            }
            if (value instanceof java.sql.Timestamp || value instanceof LocalDateTime
                || value instanceof NullValue time && time.sqlType() == java.sql.Types.TIMESTAMP
            ) {
                return PostgreParameterTypes.Kind.DATETIME;
            }
            return PostgreParameterTypes.Kind.OTHER;
        }

        /**
         * Waits, before the call's first driver call and before this runner opens a statement, while another session's
         * statement runs on the shared connection ({@link JDBCExecutionContext#awaitConnection}). Oracle opens a statement
         * under its connection lock, so the wait at the statement's start ({@link StatementBlock#started}) comes too late
         * there. A cancel of the call (cancelQuery, the monitor) ends the wait, and the statement or call does not run.
         * Returns at once when no other session's statement runs (always in an isolated context).
         */
        void awaitConnection() throws SQLException {
            await(() -> context.awaitConnection(session));
        }

        /**
         * Before the call runs anything: refuses the texts it is about to send when they would end the user's open transaction
         * or change how the session commits ({@link SharedSessionRules}). For a text that ends a transaction the connection
         * stays the call's until its work is done, so that no statement of the user's gets into what the text ends.
         *
         * @param texts as {@link SharedSessionRules#find} takes them
         */
        void refuseInSharedSession(@NotNull List<String> texts) throws DBException, SQLException {
            SharedSessionRules.Finding finding = agentContext.isolated ? null
                : SharedSessionRules.find(context, DbFamily.of(container), texts);
            if (finding == null) {
                return;
            }
            refused = true;
            await(() -> hold = context.holdConnection(session));
            SharedSessionRules.refuse(context, finding);
            refused = false;
        }

        /**
         * Runs work in the shared session so that an error of it leaves the user's open transaction usable
         * ({@link SessionStatementGuard}): where an error would abort that transaction, only the work is undone.
         */
        private <T, E extends Exception> T runGuarded(@NotNull GuardedWork<T, E> work) throws E, SQLException {
            SessionStatementGuard[] begun = new SessionStatementGuard[1];
            await(() -> begun[0] = SessionStatementGuard.begin(session));
            guarded = true;
            try (SessionStatementGuard guard = begun[0]) {
                T result = work.run();
                guard.succeeded();
                return result;
            } finally {
                guarded = false;
            }
        }

        private void await(@NotNull Wait wait) throws SQLException {
            Set<StatementBlock> statements = running.computeIfAbsent(container.getId(), id -> ConcurrentHashMap.newKeySet());
            StatementBlock block = new StatementBlock(session, null);
            statements.add(block);
            monitor.startBlock(block, "Agent call"); //$NON-NLS-1$
            try {
                wait.run();
            } catch (DBCException e) {
                throw new SQLException(e.getMessage(), e);
            } finally {
                statements.remove(block);
                monitor.endBlock();
            }
        }

        private void startTracking(@NotNull Statement statement) throws SQLException {
            Set<StatementBlock> statements = running.computeIfAbsent(container.getId(), id -> ConcurrentHashMap.newKeySet());
            StatementBlock block = new StatementBlock(session, statement);
            // Registered before it may wait, so that cancelQuery and the monitor reach the waiting statement
            statements.add(block);
            monitor.startBlock(block, "Agent statement"); //$NON-NLS-1$
            try {
                block.started();
            } catch (SQLException e) {
                statements.remove(block);
                monitor.endBlock();
                throw e;
            }
            this.started++;
        }

        /**
         * Notes a statement that may have been done although it failed: the driver ended it without the server's answer, as
         * SQL Server's does at a cancel and a timeout, and its text does not show that it changes nothing.
         */
        private void checkAnswer(@NotNull String sql, @NotNull Throwable error) {
            DBPDataSource dataSource = context.getDataSource();
            if (DBExecUtils.isStatementAnswerLost(dataSource, error) && SQLUncommittedChanges.mayChange(dataSource, new SQLQuery(dataSource, sql))) {
                unanswered = true;
            }
        }

        /**
         * Ends the span of a statement. When the statement ended the session's transaction and the context recorded the end
         * (on SQLite after it began a transaction again, {@link JDBCTransactionRestore}), what the call ran so far is in the
         * ended transaction: the record of the shared session counts only what follows ({@link #recordSharedWork}). The same after
         * a text that switched the shared session's commit mode: all before it was committed, or is now.
         *
         * @param sql   the statement's text, or null for a statement the tool ran itself ({@link #track})
         * @param error the statement's error, or null
         * @return whether the statement ended the transaction or switched the commit mode
         */
        private boolean endTracking(
            @NotNull Statement statement,
            @Nullable String sql,
            @Nullable Throwable error
        ) {
            Set<StatementBlock> statements = running.computeIfAbsent(container.getId(), id -> ConcurrentHashMap.newKeySet());
            boolean ended = false;
            for (StatementBlock block : List.copyOf(statements)) {
                if (block.statement == statement) {
                    statements.remove(block);
                    ended |= block.ended(sql, error, !agentContext.isolated) != null;
                    if (block.typedAutoCommit != null) {
                        typedAutoCommit = block.typedAutoCommit;
                        ended = true;
                    }
                }
            }
            monitor.endBlock();
            if (sql != null) {
                agentContext.settingsPending = SQLAffectedRowsPreview.isSettingsPending(
                    context.getDataSource(), sql, error != null, agentContext.settingsPending);
            }
            if (ended) {
                endedStarted = started;
                endedReads = reads;
                endedTime = System.currentTimeMillis();
            }
            return ended;
        }
    }

    /**
     * SQL NULL of a given JDBC type: PostgreSQL infers a parameter's type from its first use, so an integer parameter that is
     * NULL must not be sent as VARCHAR ({@code pid = $1} would fail with "integer = character varying").
     */
    public record NullValue(int sqlType) {
    }

    /**
     * What one execution returned, in the order the driver reported it, while reading goes on past errors.
     */
    private static final class BatchReport {
        final JsonArray results = new JsonArray();
        final JsonArray updateCounts = new JsonArray();
        // Every result set (by its index in results), update count and error, in order
        final JsonArray steps = new JsonArray();
        final List<SQLException> errors = new ArrayList<>();
        final List<JsonObject> errorSteps = new ArrayList<>();
        int updateCountsAfterError;
        int resultSetsAfterError;

        void table(@NotNull JsonObject table) {
            results.add(table);
            JsonObject step = new JsonObject();
            step.addProperty("resultSet", results.size() - 1);
            steps.add(step);
            if (!errors.isEmpty()) {
                resultSetsAfterError++;
            }
        }

        void count(int count) {
            updateCounts.add(count);
            JsonObject step = new JsonObject();
            step.addProperty("updateCount", count);
            steps.add(step);
            if (!errors.isEmpty()) {
                updateCountsAfterError++;
            }
        }

        void error(@NotNull SQLException error) {
            errors.add(error);
            JsonObject step = new JsonObject();
            step.addProperty("error", AISecretMask.maskConnectionText(AIToolExecutor.getMessage(error)));
            steps.add(step);
            errorSteps.add(step);
        }
    }

    /**
     * "2 update counts, 1 result set, 1 more error", or null when all are zero.
     */
    @Nullable
    private static String describeCounts(int updateCounts, int resultSets, int moreErrors) {
        List<String> parts = new ArrayList<>();
        if (updateCounts > 0) {
            parts.add(updateCounts + (updateCounts == 1 ? " update count" : " update counts"));
        }
        if (resultSets > 0) {
            parts.add(resultSets + (resultSets == 1 ? " result set" : " result sets"));
        }
        if (moreErrors > 0) {
            parts.add(moreErrors + (moreErrors == 1 ? " more error" : " more errors"));
        }
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    @NotNull
    private static JsonArray toJson(@NotNull List<String> messages) {
        JsonArray json = new JsonArray();
        messages.forEach(json::add);
        return json;
    }

    static void collectWarnings(@Nullable SQLWarning warning, @NotNull List<String> messages) {
        for (SQLWarning w = warning; w != null && messages.size() < 500; w = w.getNextWarning()) {
            if (w.getMessage() != null) {
                messages.add(w.getMessage());
            }
        }
    }

    /**
     * An agent statement while the agent runs it: from {@link Runner#track} with true (before its execute) to false (after its
     * results were read). Its cancel goes through the cancel gate of the statement's context like the cancel of a query
     * window statement ({@link JDBCExecutionContext#sendCancel}, docs/chromite/transactions.md "늦은 취소"): it is sent only
     * while the statement is still in this span, and the span counts as one tracked driver call of the context.
     * <p>
     * The span is also an executing statement of the call's session in the context
     * ({@link JDBCExecutionContext#isServingOtherSession}, app change #161): on a "single connection" connection the agent
     * shares the connection with the user's query windows, and the drivers' statement cancel (PostgreSQL backend cancel,
     * MariaDB {@code KILL QUERY}) reaches whatever the connection runs. So a statement does not start while another session's
     * statement runs: it waits in the app ({@link JDBCExecutionContext#statementExecuteStarted}), where its cancel ends the wait
     * and it never runs (app change 309). The driver's cancel goes only to a statement in its span, which is then the one the
     * connection runs: the agent's cancel does not stop the window's statement, and the window's Stop does not stop the
     * agent's statement.
     * <p>
     * Without a statement the block stands for a call that waits before its first driver call ({@link Runner#awaitConnection}).
     */
    private static final class StatementBlock implements DBRBlockingObject {
        private final JDBCSession session;
        private final JDBCExecutionContext context;
        @Nullable
        private final Statement statement;
        // In the span: only then a cancel for this statement goes to the driver
        private volatile boolean inSpan;
        private volatile Thread thread;
        // The commit mode that the statement's text switched the user's session to, or null
        @Nullable
        private Boolean typedAutoCommit;

        StatementBlock(@NotNull JDBCSession session, @Nullable Statement statement) {
            this.session = session;
            this.context = session.getExecutionContext();
            this.statement = statement;
        }

        /**
         * @throws SQLException the statement was canceled while it waited behind another session's statement
         */
        void started() throws SQLException {
            // The wait is outside the cancel gate: a cancel of the other session's statement must pass it meanwhile
            context.statementExecuteStarted(statement, session);
            thread = Thread.currentThread();
            context.driverCallStarted(() -> inSpan = true);
        }

        /**
         * @param sql   the statement's text, or null when the tool ran it itself ({@link Runner#track})
         * @param error the statement's error, or null
         * @param shared whether the session is the user's: its windows follow a commit mode the text switched
         *               ({@link JDBCExecutionContext#takeTypedCommitMode})
         * @return how the statement ended the session's transaction when the context recorded the end, else null
         */
        @Nullable
        JDBCTransactionRestore.End ended(@Nullable String sql, @Nullable Throwable error, boolean shared) {
            // The span ends at the gate: a cancel of this statement that is being sent holds the gate until the driver's
            // cancel returned, so it reaches the server before the session's next call. That call is often not a tracked one
            // (the rollback and auto-commit restore of a read-only call, the transaction probe after a write), so waiting at
            // the start of the agent's next statement would not be enough. Passing the gate counts as a tracked call of its own,
            // hence the two ends.
            JDBCTransactionRestore.End[] end = new JDBCTransactionRestore.End[1];
            context.driverCallStarted(() -> {
                inSpan = false;
                if (shared) {
                    typedAutoCommit = context.takeTypedCommitMode(statement, sql, error);
                }
                end[0] = context.statementExecuteEnded(statement, sql, error);
            });
            context.driverCallEnded();
            context.driverCallEnded();
            return end[0];
        }

        /**
         * @return whether the statement or call was canceled: its wait for the connection ended, or the driver's cancel was
         * sent, or it is held until another session's read ends (false: the statement left its span first, or it is about to
         * wait behind another session's statement)
         */
        boolean cancel() throws DBException {
            if (context.cancelWaiting(session)) {
                return true;
            }
            Statement statement = this.statement;
            if (statement == null) {
                return false;
            }
            return context.cancelCall(session, thread, () -> inSpan, () -> !context.isServingOtherSession(session), () -> {
                try {
                    statement.cancel();
                } catch (SQLException e) {
                    throw new DBException("Can't cancel the statement", e);
                }
            });
        }

        @Override
        public void cancelBlock(@NotNull DBRProgressMonitor monitor, @Nullable Thread blockThread) throws DBException {
            if (!cancel()) {
                log.debug("Agent statement is no longer running or is about to wait behind another session; cancel not sent");
            }
        }
    }
}
