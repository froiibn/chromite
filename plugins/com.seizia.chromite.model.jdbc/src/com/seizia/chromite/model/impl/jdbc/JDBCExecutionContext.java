/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.impl.jdbc;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.rules.IToken;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPAdaptable;
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.exec.jdbc.JDBCServerSessionIdReader;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionProbe;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionRestore;
import com.seizia.chromite.model.exec.jdbc.JDBCTransactionStart;
import com.seizia.chromite.model.impl.AbstractExecutionContext;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCSavepointImpl;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.BlockCanceler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLPartitionScanner;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLReadOnlyCheck;
import com.seizia.chromite.model.sql.exec.SQLTransactionEnds;
import com.seizia.chromite.model.sql.parser.SQLParserPartitions;
import com.seizia.chromite.model.sql.parser.SQLRuleManager;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.jobs.TransactionRecoveryGuard;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.StringUtils;

import java.awt.EventQueue;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * JDBCExecutionContext.
 * Implements transaction manager and execution context defaults.
 * Both depend on datasource implementation.
 *
 * 변경 이력:
 * - 2026-11-08 {@link DBCTransactionProbe}: 세션의 트랜잭션이 무엇을 쥐었는지 방언의 질의({@link JDBCTransactionProbe})로 이 문맥의
 *   JDBC 연결에 물음. 쿼리 관리자의 추적기가 사용자 작업 뒤에 부름 (docs/chromite/idle-transactions.md "트랜잭션 상태")
 * - 2026-11-22 드라이버 execute 호출 안의 문장을 시작 순서로 기억하고({@link #isServingOtherSession}), 다른 세션의 문장 뒤에서 기다리는 세션의
 *   취소가 그 문장을 멈추지 않게 함 (앱 변경 #161, docs/chromite/cancel-busy-connection.md)
 * - 2026-11-25 닫힌 세션을 읽기가 다시 열 때({@link #getConnection(DBRProgressMonitor, boolean)}) Invalidate/Reconnect처럼 이 문맥의 커밋 방식·격리
 *   수준·상태로 열고, {@code connect}는 잠금을 기다리는 동안 다른 스레드가 연 세션을 하나 더 열지 않음. Invalidate/Reconnect 중에 메타데이터를
 *   읽으면 세션이 둘 열려 하나는 연결을 끊은 뒤에도 서버에 남았고, 남은 메타데이터 세션은 연결의 기본값(수동 커밋)으로 열려 첫 읽기부터 트랜잭션을
 *   쥐었다 (앱 변경 #186, docs/chromite/connection-lifecycle.md "닫힌 세션을 다시 열 때")
 * - 2026-11-28 쿼리 관리자에 닫혔다고 알린 문맥이 다시 연결하면({@code disconnect(true)} 뒤 {@code connect}) 새 서버 세션을 다시 알림
 *   ({@code handleContextOpen}), 다른 인스턴스로 세션 옮기기({@link #reconnectTo}): 옛 인스턴스의 문맥 목록에서 빠지고 새 인스턴스의 목록에 듦.
 *   PostgreSQL 쿼리 창의 자기 세션이 다른 DB로 다시 연결된 뒤 열린 트랜잭션이 앱에 보이지 않아(상태 줄, 창 닫기 질문) 묻지 않고 끝났고,
 *   문맥은 처음 DB의 목록에 남았다 (docs/chromite/swing-sql-editor-session-ui.md "자기 세션을 다른 DB로 다시 연결할 때")
 * - 2026-11-28 {@link #getServerSessionId}: 세션을 열 때({@link #connect}) 방언({@link JDBCServerSessionIdReader})으로 서버의 세션 번호를 한 번
 *   읽어 둠. 쿼리 창 탭이 EDT에서 서버를 부르지 않고 보이게 하려는 것이다. 새 세션의 부트스트랩 문장·상태 초기화보다 먼저, 인스턴스의 배타 잠금 아래에서 읽는다
 *   (앱 변경 #193, docs/chromite/swing-sql-editor-session-ui.md "탭의 세션 번호")
 * - 2026-12-06 읽기 전용 연결의 시작 쿼리 중 쓰는 문장을 보내기 전에 거절({@link #filterBootstrapQueries}): "SQL 오류 무시"면 빼고 연결마다
 *   한 번 알리며, 아니면 {@link #connect}가 거절로 문맥 열기를 실패시킨다(서버의 시작 쿼리 오류는 전처럼 경고만). 알림과 실패 글 모두 거절한
 *   시작 쿼리를 적는다. 닫힌 문맥을 다시 열다 거절되면 쿼리 관리자에 닫힘을 알리고 다음 연결에서 다시 열림을 알린다. 판단이 없어 SQL Server·Oracle은
 *   시작 쿼리의 INSERT를 문맥마다 실행·커밋했다 (앱 변경 284, docs/chromite/swing-sql-exec-safety.md "시작 쿼리의 읽기 전용 거절")
 * - 2026-12-07 취소 관문({@link #sendCancel}, {@link #driverCallStarted}): 취소는 관문을 쥔 채 대상 호출이 아직 진행 중일 때만 드라이버에
 *   보내고, 추적하는 드라이버 호출(문장 실행·결과 열기, 이 클래스와 세션의 트랜잭션 제어)은 보내는 동안 시작하지 않는다. 기다림은 둘 다
 *   {@link #CANCEL_GATE_TIMEOUT_MS}까지다. 비동기 취소 작업이 문장이 끝난 뒤에 도착해 같은 세션의 다음 문장을 멈췄다(MariaDB {@code KILL QUERY},
 *   PostgreSQL {@code cancelQuery}가 세이브포인트 문장을 멈추면 트랜잭션이 중단됨) (앱 변경 297, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-07 실행 중인 문장 목록이 {@link DBCStatement}가 아닌 문장도 세션과 함께 받음({@code statementExecuteStarted(Object, DBCSession)}):
 *   Chromite Agent의 JDBC 문장이 "단일 연결 사용" 연결에서 쿼리 창 문장과 같은 연결을 쓰는데 목록에 없어, 에이전트 취소가 쿼리 창 문장을,
 *   쿼리 창 중지가 에이전트 문장을 멈췄다(PostgreSQL·MariaDB) (앱 변경 308, docs/chromite/transactions.md "늦은 취소")
 * - 2026-12-08 다른 세션의 문장이 실행 중이면 새 문장은 드라이버가 아니라 앱에서 기다린다({@link #statementExecuteStarted}: 확인과 등록이
 *   한 단계, {@link #awaitConnection}: Oracle의 문장 열기 앞). 기다리는 세션의 취소({@link #cancelWaiting})는 드라이버에 아무것도 보내지 않고
 *   기다림을 끝내며, 그 문장은 실행되지 않는다. 전에는 드라이버의 연결 잠금에서 기다리는 문장에 취소를 보낼 수 없어(다른 세션의 문장을
 *   멈추므로) 취소된 문장이 앞 문장이 끝난 뒤 서버에서 실행됐다. 같은 스레드가 연 다른 세션의 문장은 기다리지 않는다(자기를 기다리게 됨)
 *   (앱 변경 309, docs/chromite/transactions.md "기다리는 문장의 취소")
 * - 2026-12-08 주석만: {@link #statementExecuteStarted}에 기다림의 범위(두 세션이 쓰는 모든 문맥)와 문장을 나누지 않는 드라이버에서 바뀌는 점을 적음
 *   (앱 변경 309 검토, docs/chromite/transactions.md "기다리는 문장의 취소"의 "적용 범위"·"한계")
 * - 2026-12-08 {@link #commit}·{@link #rollback}: 기록을 끈 세션(데이터 적재)의 커밋·롤백도 성공하면 기록과 추적기에 반영
 *   ({@link QMUtils#handleUnloggedTransactionEnd}, 이벤트 없음). 전에는 적재가 사용자의 답대로 트랜잭션을 끝낸 뒤에도 앱이 열린 트랜잭션을
 *   보이고 닫기·끊기·자동 커밋 전환에서 물었다 (앱 변경 306, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@link #commit}·{@link #rollback}: 기록을 끈 세션의 커밋·롤백이 실패하면 예외를 넘기기 전에 이 스레드에서 DB에 한 번 묻는다
 *   ({@code QMUtils.handleUnloggedTransactionFailure}). 앞선 커밋 뒤 정한 "없음"이 남아 커밋하지 않은 행을 가렸다(롤백 경고는 성공)
 * - 2026-12-08 {@link #commit}·{@link #rollback}: 성공한 뒤에만 커밋·롤백으로 기록한다(전에는 {@code finally}에서 실패해도 기록). 실패하면
 *   기록을 켠 세션도 DB에 묻고 트랜잭션이 없으면 롤백으로 기록한다({@link QMUtils#handleTransactionEndFailure}). 드라이버가 중단됐다고 아는
 *   트랜잭션에는 커밋을 보내지 않고 실패시키며({@link #isTransactionAborted}), 바로 앞 COMMIT 문장이 중단된 트랜잭션을 끝내 롤백으로
 *   기록했으면({@link #abortedTransactionEndedByStatement}) 뒤따르는 커밋은 아무것도 하지 않는다. 문맥을 열 때의 커밋은 시작 쿼리가
 *   트랜잭션을 중단시켰으면 롤백으로 끝낸다. PostgreSQL에서 중단된 트랜잭션의 커밋과 지연 제약으로 실패한 커밋이 "committed"로 기록되고,
 *   커밋이 실제로는 롤백했는데 성공으로 보였다 (앱 변경 287, docs/chromite/transactions.md "기록과 서버가 다를 때")
 * - 2026-12-08 {@link #abortedTransactionEndedByStatement}의 표시를 문장을 실행한 세션에 묶고, 그 세션의 다음 문장이나 닫기에서 지운다
 *   ({@link #abortedEndMarkExpired}). 문맥 전체의 표시가 커밋이 따르지 않는 경로(스크립트 작업의 COMMIT)에서 남아, 다른 세션이 정말 커밋한
 *   COMMIT 문장 뒤의 커밋을 기록하지 않고 롤백으로 알렸다 (앱 변경 287 검토 뒤)
 * - 2026-12-10 {@link #transactionEndedByStatement}: 입력한 COMMIT·ROLLBACK 문장이 끝낸 트랜잭션은 드라이버가 뒤따르는 커밋·롤백을 거절해도
 *   끝난 것으로 기록하고, 드라이버의 수동 커밋을 되살린다({@link #restoreManualCommit}). SQLite 드라이버는 거절하며 다음 트랜잭션의 BEGIN을
 *   보내지 않아, 문장은 오류로 보이고 기록은 열린 채였으며 그 뒤 문장은 사용자가 모르게 하나씩 커밋되고 Commit·Roll Back은 다시 연결할
 *   때까지 거절됐다. 받아들이는 드라이버(PostgreSQL·MariaDB·SQL Server·Oracle)에는 전과 같은 호출이 간다 (앱 변경 313,
 *   docs/chromite/transactions.md "COMMIT/ROLLBACK 문장")
 * - 2026-12-10 문장의 실행 끝({@link #statementExecuteEnded})에서 방언({@link JDBCTransactionRestore}, SQLite)에 그 문장이 트랜잭션을 끝냈는지
 *   묻고, 끝냈으면 방언이 트랜잭션을 다시 시작한 뒤 끝을 기록한다({@link #transactionEndedAtStatement}, Chromite Agent 문장은 바로). 쿼리 창의
 *   {@code END}·{@code COMMIT TRANSACTION}, 스크립트 작업의 {@code ROLLBACK}, Agent의 {@code COMMIT}처럼 드라이버를 다시 부르지 않는 경로에서
 *   SQLite 드라이버의 {@code begin;}이 없어 뒤 문장이 사용자가 모르게 하나씩 커밋됐다. 그 끝을 기록한 세션의 {@link #transactionEndedByStatement}는
 *   아무것도 보내지 않는다. 다른 DB에는 보내는 것이 없다 (앱 변경 315, docs/chromite/transactions.md "문장이 트랜잭션을 끝낸 뒤 드라이버의 BEGIN")
 * - 2026-12-12 주석만: 추적하는 드라이버 호출에 문장의 다음 결과로 넘어가기와 닫기를 더해 적음 (앱 변경 325, docs/chromite/transactions.md
 *   "실행이 돌아온 뒤의 중지")
 * - 2026-12-12 {@link #filterBootstrapQueries}: 읽기 전용 연결의 시작 쿼리 중 세션이나 트랜잭션을 읽기·쓰기로 바꾸는 것도
 *   ({@link SQLReadOnlyCheck#hasReadWriteSwitch}) 쓰는 문장과 같은 길로 거절하고, 알림과 실패 글은 찾은 종류마다 거절 글을 적는다.
 *   {@code SET SESSION CHARACTERISTICS AS TRANSACTION READ WRITE}, {@code SET SESSION TRANSACTION READ WRITE} 같은 시작 쿼리가 드라이버의
 *   읽기 전용을 풀어, 뒤따르는 프로시저 호출이 PostgreSQL·MariaDB·MySQL에서 썼다 (앱 변경 317, docs/chromite/swing-sql-exec-safety.md
 *   "읽기·쓰기로 바꾸는 시작 쿼리")
 * - 2026-12-15 문장이 트랜잭션을 끝냈는지는 보낸 텍스트를 문장으로 나눠 한곳에서 읽는다({@link #readEndedTransaction},
 *   {@code SQLTransactionEnds}). 물어볼 수 없고 드라이버가 다음 트랜잭션을 시작하지 않는 DB(Altibase 등)에서는 COMMIT·ROLLBACK 하나뿐인
 *   텍스트가 수동 커밋에서 성공했을 때만 끝을 기록한다: Agent 문장은 바로, 문장 계층은 쿼리 창이 뒤이어 알리면 전처럼 그때, 알리지 않으면
 *   그 세션의 다음 문장이나 닫기에서({@link #abortedEndMarkExpired}). 그 사이 다른 세션의 문장이 돌면 기록하지 않는다. 전에는 Agent의
 *   COMMIT·ROLLBACK과 스크립트 작업의 COMMIT 뒤에도 기록이 열려 있어 Commit·Roll Back과 닫기 질문이 아무것도 없는 트랜잭션에 작용했고,
 *   SQLite는 주석 뒤의 COMMIT·END를 놓쳐 뒤 문장이 하나씩 커밋됐다. 물어볼 수 있는 DB({@link JDBCTransactionProbe})는 읽지 않는다
 *   (앱 변경 352, docs/chromite/transactions.md "보낸 텍스트 안의 끝")
 * - 2026-12-26 {@link #filterBootstrapQueries}: 연결 유형의 쓰기 허용 시간 밖이면 쓰는 시작 쿼리도 읽기 전용 연결처럼 거절 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 {@link #setAutoCommit}: 쿼리 관리자에는 드라이버가 답한 방식을 기록한다. 전에는 실패한 전환도 바뀐 것으로 기록해, 상태 줄의
 *   트랜잭션 표시와 도구 막대·세션의 커밋 방식이 서로 달랐다 (작업 748, docs/chromite/transactions.md "실패한 전환").
 *   {@link #readEndedTransaction}: 자동 커밋에서 BEGIN으로 연 트랜잭션을 SQLite가 오류로 롤백하면 끝을 기록한다
 * - 2026-12-26 다 읽지 않은 결과를 세션·스레드와 함께 기억한다({@link #resultOpened}). 전에는 execute 호출만 알아, 다른 세션이 행을 읽는 동안
 *   보낸 취소가 그 읽기를 멈췄다(SQLite, PostgreSQL 커서). MariaDB는 행을 두 번 주거나 오류 없이 중간에서 끝냈다. 드라이버마다
 *   ({@link JDBCResultReading}) 취소를 읽기가 끝날 때까지 미루거나({@link #cancelCall}), 문장이 앱에서 기다리거나, 남은 결과를 문장 앞에서
 *   받는다. 커밋·롤백·저장점과 {@code DatabaseMetaData}도 MariaDB의 읽기를 기다리고, 서버 상태 확인은 건너뛰었다가 읽기가 끝난 뒤 묻는다.
 *   상태 확인은 실행 중인 문장도 앱에서 기다린다: 드라이버 안에서 기다리면 제한 시간(5초)의 취소가 그 문장을 멈췄다(PostgreSQL).
 *   상태 확인이 도는 동안의 취소는 확인이 끝날 때까지 미룬다: 확인이 취소되면 PostgreSQL이 사용자의 트랜잭션을 중단시켰다(작업 759에서 재현).
 *   문장 앞의 메타데이터 조회에서 버려진 중지는 이어지는 사용자의 문장을 막는다({@link #checkUndeliveredCancel}).
 *   연결을 끊으면 기다리던 문장은 실행되지 않고 끝난다 (작업 746, docs/chromite/transactions.md "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 {@link #rollbackOwn}: "다른 세션이 그 사이 일했으면 롤백하지 않는다"를 한 동작으로 한다. 묻고 롤백하는 사이에 시작한 사용자의
 *   문장이 앱의 롤백에 들어갔다. {@link #holdConnection}: 변경을 만들고 되돌리는 실행 계획·표 저장과 함께 지우기의 읽기는 끝날 때까지 다른 세션의
 *   문장을 기다리게 한다. 트랜잭션 제어 호출은 연결에서 혼자 돈다({@link #startTransactionCall}): 상태 확인이나 다른 세션의 문장과 겹치면 PostgreSQL 드라이버가
 *   자동 커밋 세션에 트랜잭션을 열린 채 남겼다 (작업 782, docs/chromite/transactions.md "묻고 롤백하기를 한 동작으로")
 * - 2026-12-27 {@link #connect}: 데이터 원본이 상태를 넣다가 세션을 닫으면(MySQL 읽기 전용) 여는 것도 실패함. 로그만 남기고 이어 가면 시작
 *   트랜잭션을 끝내려고 그 안에서 세션을 또 열었다 (작업 792, docs/chromite/swing-sql-editor-session-ui.md "읽기 전용 연결의 다시 연결 뒤의 DB")
 * - 2026-12-27 미룬 취소를 보내다 실패하면 취소를 부른 쪽에 알림({@link BlockCanceler#getLateErrorHandler}). 전에는 디버그 로그뿐이었다
 *   (작업 787, docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-27 {@link #setOwnSavepoint}: 사용자의 트랜잭션 안에서 도는 내보내기의 저장점이 그 사이 다른 세션이 실행한 문장을 기억한다. 실패한
 *   읽기의 롤백이 그 문장을 말없이 되돌렸고, 사용자가 그 사이 커밋했으면 없는 저장점의 해제가 새 트랜잭션을 중단시켰다(PostgreSQL).
 *   {@link #holdConnection}을 기다리는 스레드가 쥔 잠금을 연결을 쥔 스레드가 기다리면 둘 다 영원히 멈추던 것도 막는다
 *   (작업 799, docs/chromite/transactions.md "앱의 저장점과 그 사이의 문장")
 * - 2026-12-27 {@link #restoreLostSessionMode}: 앱이 자기 일을 위해 커밋 방식을 바꾼 동안 세션이 없어지면 다음 연결이 사용자의 방식으로 열림.
 *   연결은 이 문맥이 기억하는 방식으로 다시 열리므로 기억하는 값을 되돌린다. {@link #setAutoCommit}도 없는 세션에는 다음 세션의 방식만 정함. 실패하면
 *   방식을 바꾸고 시작하는 저장이 다시 연결하는 문장까지 가지 못한다 (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-27 {@link #recordUnansweredCommit}: 답이 오지 않은 커밋(트랜잭션이 열린 채 자동 커밋으로 바꾸기도)을 {@link DBCUnansweredCommitException}으로
 *   알리고 롤백으로 기록하지 않음. 스크립트·개체 변경·데이터 전송이 서버가 커밋한 문장을 저장되지 않은 것처럼 알렸다
 *   (작업 803, docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 {@link #setSavepoint}이 저장점을 쿼리 관리자에 알림: 그 저장점까지의 롤백만 알려져, 쿼리 기록이 어느 문장부터 롤백됐는지 알 수 없었다
 *   (작업 810, docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 * - 2026-12-27 {@link #isDdlCommitting} (작업 837, docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 {@link #filterBootstrapQueries}: 시작 쿼리에서 CR로 끝낸 줄 주석이 뒤의 글을 삼키지 않게 함 (작업 860,
 *   docs/chromite/model-fixes.md "원문을 보내는 길의 홀로 있는 CR")
 * - 2026-12-28 {@link #isManualCommitTaken}, {@link #keepManualCommit}: H2는 입력한 BEGIN의 트랜잭션이 끝나면 세션을 자동 커밋으로 돌려, 수동 커밋
 *   창의 뒤 문장이 말없이 커밋됐다. 끝난 바로 뒤에 수동 커밋으로 되돌리고, 되돌리지 못하면 앱이 드라이버의 방식을 따르고 알림 (작업 978,
 *   docs/chromite/transactions.md "입력한 BEGIN이 끝난 뒤의 수동 커밋")
 * - 2026-12-28 커밋 방식을 말하지 못하는 드라이버는, 전환이 성공했으면 요청한 방식으로 봄. 전에는 연결할 때 늘 수동 커밋으로 보이고 전환은 된 뒤에
 *   오류로 끝나, 창은 수동 커밋인데 드라이버는 자동 커밋이었다 (작업 994, docs/chromite/transactions.md "커밋 방식을 말하지 못하는 드라이버")
 * - 2026-12-28 {@link #takeTypedCommitMode}: 입력한 {@code SET autocommit}이 바꾼 커밋 방식을 이 문맥이 따름. 전에는 창이 앞의 방식을 계속
 *   보였다: 수동 커밋을 켠 H2에서 커밋하지 않은 변경이 있는데 열린 트랜잭션이 보이지 않아 묻지 않고 닫혔고, 자동 커밋을 켜면 이미 커밋된 변경을
 *   Roll Back할 수 있는 것처럼 보였다 (작업 988, docs/chromite/transactions.md "입력한 SET autocommit")
 * - 2026-12-28 {@link #transactionEndedByStatement}: 입력한 COMMIT 뒤 SQL Server에는 드라이버의 커밋을 보내지 않고 트랜잭션이 남았는지 물음.
 *   드라이버의 커밋이 중첩 BEGIN TRAN의 바깥 트랜잭션까지 묻지 않고 커밋했다 (docs/chromite/transactions.md "중첩 트랜잭션의 커밋")
 * - 2026-12-28 {@link #awaitAppReads}: 열린 결과가 있으면 데이터베이스가 거절하는 문장(SQLite의 DROP TABLE)이 앱의 짧은 읽기를 기다림. 개체 창이
 *   목록을 읽는 동안 테이블 지우기가 "database table is locked"로 실패했다 (작업 999, docs/chromite/transactions.md "앱의 읽기를 기다리는 문장")
 * - 2026-12-28 {@link #followServerCommitMode}: SQL Server에서 입력한 {@code SET IMPLICIT_TRANSACTIONS}가 바꾼 커밋 방식을 서버에 물어 이 문맥과
 *   드라이버가 따름. 드라이버는 그 문장을 모르므로, 끈 뒤에도 창은 수동 커밋이라고 하는데 INSERT마다 바로 커밋됐다 (작업 998,
 *   docs/chromite/transactions.md "입력한 IMPLICIT_TRANSACTIONS")
 * - 2026-12-28 기다림을 포기하기 전에 상대가 아직 읽는지(쥐는지) 다시 봄({@link #awaitOtherSessions}). 이미 끝난 읽기를 두고 문장을 거절했다 (작업 1089,
 *   docs/chromite/transactions.md "목록을 읽는 두 스레드")
 * - 2026-12-28 {@link #isManualCommitTyped}: 지금의 수동 커밋을 입력한 글이 정했는지 기억함. 스마트 커밋이 입력한 방식을 자기가 바꾼 것으로 보고
 *   커밋 뒤에 자동 커밋으로 되돌렸다 (작업 1043, docs/chromite/connection-lifecycle.md "입력한 커밋 방식")
 * - 2026-12-29 {@link #isOtherModeReported}: MySQL 서버가 답마다 알리는 커밋 방식을 보고 이 문맥과 드라이버가 따름. MySQL의 드라이버는 입력한
 *   {@code SET autocommit}을 모르고, 프로시저가 바꾼 것은 어느 드라이버에서도 보지 않아, 창은 수동 커밋이라고 하는데 INSERT마다 바로 커밋됐다.
 *   드라이버 호출 하나의 앞과 뒤만 비교한다({@link #noticeReportedMode}): Agent의 읽기 호출처럼 앱이 이 문맥 모르게 드라이버만 바꾸는 일이 있다
 *   (작업 1188, docs/chromite/transactions.md "MySQL이 알리는 커밋 방식")
 * - 2026-12-29 커밋, 롤백(저장점까지도), 커밋 방식 바꾸기가 {@link JDBCTransactionStart}를 지움 (작업 1139, docs/chromite/transactions.md
 *   "첫 질의 전의 트랜잭션")
 * - 2026-12-29 {@link #disconnect(boolean)}: 닫았다고 알린 뒤에 연결을 비움. 전에는 그 사이 다른 스레드가 다시 연 세션을 쿼리 관리자가 닫힌 것으로
 *   알아 그 트랜잭션이 보이지 않았다 (작업 1296, docs/chromite/idle-transactions.md "앱의 기록이 없을 때")
 * - 2027-01-02 {@link #checkContextAlive}: 답이 없으면 살아 있다고 하지 않고 {@link DBCUnansweredCheckException}을 던짐. 드라이버에 시간 제한을 주지
 *   않고 여기서만 그만 기다린다. 제한이 지나면 드라이버가 열린 트랜잭션이 있는 세션도 닫았다. 세션마다 기다리는 확인은 하나다
 *   (작업 1453, docs/chromite/transactions.md "답이 없는 연결 확인")
 * - 2027-01-02 {@code disconnect}: 옛 연결에서 아직 도는 호출을 잊음. 답이 없는 서버를 기다리는 호출 뒤에서 새 세션의 문장이 기다려 다시 연결이 끝나지
 *   않았다 (작업 1453, docs/chromite/transactions.md "닫히지 않는 연결")
 */
public class JDBCExecutionContext extends AbstractExecutionContext<JDBCDataSource, JDBCRemoteInstance>
    implements DBCTransactionManager, DBCTransactionProbe, DBPAdaptable {
    public static final String TYPE_MAIN = "Main";
    public static final String TYPE_METADATA = "Metadata";

    protected static final String TASK_TITLE_SET_SCHEMA = "Set active schema"; //$NON-NLS-1$

    private static final Log log = Log.getLog(JDBCExecutionContext.class);

    // Time to wait for txn level/auto-commit detection
    static final int TXN_INFO_READ_TIMEOUT = 5000;
    // Longest wait at the cancel gate, for a driver call and for a cancel. The PostgreSQL driver gives up sending a cancel
    // after 10 s (cancelSignalTimeout); a cancel that hangs longer must not hold the session.
    static final long CANCEL_GATE_TIMEOUT_MS = 10_000;
    // How often a statement that waits for another session's read checks that the read does not wait for it
    private static final long READER_CHECK_MS = 500;
    private static final long HELD_CANCEL_RETRY_MS = 200;
    // How often a transaction probe that a commit or rollback overtook is asked again
    private static final int PROBE_RETRIES = 2;
    // Longest wait of a transaction probe for a statement of another thread
    private static final int PROBE_WAIT_SECONDS = 5;
    // Longest wait of the UI thread for the connection another session holds, whose work may need this thread
    private static final int UI_HOLD_WAIT_SECONDS = 5;
    // Longest wait for one open read of the app (awaitAppReads), of all statements together, and longest wait of one statement
    private static final int APP_READ_WAIT_SECONDS = 5;
    // The reader may start to wait for a lock of the waiting thread only later
    private static final long APP_READ_CHECK_MS = 50;
    // The shortest wait for the answer of a connection check, whatever the validation timeout says
    private static final long MIN_ALIVE_CHECK_MS = 1000;
    private static final String SAVEPOINT_WORD = "SAVEPOINT"; //$NON-NLS-1$
    // SET [SESSION | @@]autocommit = 0, SET AUTOCOMMIT FALSE, ALTER SESSION SET AUTOCOMMIT = FALSE
    private static final Pattern SET_AUTO_COMMIT = Pattern.compile(
        "\\bSET\\b[^;]{0,200}?\\bAUTOCOMMIT\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    // MySQL reads "..." as a string, the scanner as a quoted name
    private static final Set<String> NOT_CODE = Set.of(SQLParserPartitions.CONTENT_TYPE_SQL_STRING,
        SQLParserPartitions.CONTENT_TYPE_SQL_QUOTED, SQLParserPartitions.CONTENT_TYPE_SQL_COMMENT,
        SQLParserPartitions.CONTENT_TYPE_SQL_MULTILINE_COMMENT);

    private volatile Connection connection;
    // The server's number of the session of this connection (JDBCServerSessionIdReader), read once when it opens
    @Nullable
    private volatile String serverSessionId;
    private volatile Boolean autoCommit;
    // Whether the driver last said manual commit (isManualCommitTaken). False too for a driver that can't say its mode
    private volatile boolean driverManualCommit;
    // Of the statement that is executing, for takeTypedCommitMode
    @Nullable
    private volatile ModeBefore modeBefore;
    // A text may have set the commit mode on the server, and the server could not be asked yet (followServerCommitMode)
    private volatile boolean serverModeUnread;
    // Whether the server reports its commit mode with each answer (isOtherModeReported). Checked at each switch: a server that
    // only speaks the protocol may always report the same
    private volatile boolean serverModeReported;
    // The mode the server had reported when the thread's tracked driver call began (noticeReportedMode)
    private final Map<Thread, Boolean> modeBeforeCall = new ConcurrentHashMap<>();
    // A statement set another commit mode on the server than this context has, and the context has not followed yet
    private volatile boolean modeSetOnServer;
    // Whether a text set the commit mode after the app last switched it (isManualCommitTyped)
    private volatile boolean commitModeTyped;
    // The server has another commit mode than the driver says, because a transaction is open that the driver's switch could end
    private volatile boolean driverModeBehind;
    private volatile Integer transactionIsolationLevel;
    private transient volatile boolean txnIsolationLevelReadInProgress;
    private final List<DBCTransactionListener> transactionListeners = new CopyOnWriteArrayList<>();

    // The query manager was told this context closed (disconnect(true)): the next connect opens a new server session,
    // which it must track again (handleContextOpen)
    private volatile boolean reopenInQueryManager;
    // The session whose last statement ended an aborted transaction and recorded the rollback
    // (abortedTransactionEndedByStatement); null when no commit of that session may follow it
    @Nullable
    private volatile DBCSession abortedEndSession;
    // The session whose last statement ended the transaction, which was begun again and recorded at the statement's end
    // (transactionEndedAtStatement); null when no transactionEndedByStatement of that session may follow it
    @Nullable
    private volatile DBCSession restoredEndSession;
    // The end of the transaction that a statement of the session certainly made, on a database that can't be asked and
    // whose driver does not begin the next transaction itself, not recorded yet (statementExecuteEnded); null when none
    @Nullable
    private volatile PendingEnd pendingEnd;

    private StatementLock statementLock = NoOpLock.INSTANCE;
    // Statements inside a driver execute call, oldest first, with the session and thread each one runs for. A statement of
    // another session waits in the app until none is left (statementExecuteStarted), so the entries are of one session, apart
    // from a session that runs a call of another session on its own thread.
    // The Chromite Agent's raw JDBC statements are here too, for their tracked span: on a "single connection" connection
    // they share the connection with the query window's statements (app change 308).
    private final Queue<ExecutingStatement> executingStatements = new ConcurrentLinkedQueue<>();
    // Guards the check and the registration of a statement that may start ({@link #statementExecuteStarted}) and the waiting
    // sessions. Never held while taking the cancel gate, and never held during a driver call.
    private final ReentrantLock connectionLock = new ReentrantLock();
    private final Condition connectionFree = connectionLock.newCondition();
    private final List<Waiter> waiters = new ArrayList<>();
    // Results that are not read to their end, by the statement that has them. Guarded by connectionLock
    private final List<OpenResult> openResults = new ArrayList<>();
    // Calls of DatabaseMetaData that run now, in which the driver reads results of its own. Only awaitAppReads looks at them
    private final List<OpenResult> metadataCalls = new ArrayList<>();
    // Cancels that would reach another session's read, sent when it ends (cancelCall). Guarded by connectionLock, which the
    // cancel's check takes while it holds the gate; the other order never happens
    private final List<HeldCancel> heldCancels = new ArrayList<>();
    // Whether heldCancels has any: the query window asks in the UI thread, which must not wait for the lock
    private volatile boolean cancelHeld;
    // Threads whose cancel may not have stopped the call it came for (cancelUndelivered). Guarded by connectionLock
    private final Set<Thread> undeliveredCancels = Collections.newSetFromMap(new WeakHashMap<>());
    // Threads whose call past the statement layer runs now (startDirectCall), and whether a transaction probe was left out
    // during a read. Guarded by connectionLock
    private final List<Thread> directCalls = new ArrayList<>();
    private boolean probeSkipped;
    // Threads in a transaction control call (driverCallStarted). Each thread adds and removes only itself
    private final List<Thread> transactionCalls = new CopyOnWriteArrayList<>();
    // The thread in rollbackOwn, from its question to the end of its rollback. Guarded by connectionLock
    @Nullable
    private Thread ownRollback;
    // The last statement in the transaction that is not a metadata read, and the last one of a session other than that one's
    // (getOtherWork). Guarded by connectionLock
    @Nullable
    private SessionWork lastWork;
    @Nullable
    private SessionWork lastOtherWork;
    private long workCount;
    // Savepoints of commands that let other sessions work (setOwnSavepoint), until they are released. Guarded by connectionLock
    private final List<TrackedSavepoint> ownSavepoints = new ArrayList<>();
    // Direct calls that wait for a tracked one. Changed holding connectionLock, read without it (driverCallEnded)
    private volatile int waitingDirectCalls;
    // The check whose answer has not come yet (checkContextAlive). Guarded by connectionLock
    @Nullable
    private AliveCheck aliveCheck;
    // Whether a statement other than a metadata read has started in the session (isMetadataReadsOnly)
    private volatile boolean workStarted;
    // Whether an AI agent statement has started in the session: the query manager does not know what it left open
    private volatile boolean agentWorkStarted;
    // The thread in connect: what it runs (bootstrap queries, the context's state) runs again in every new session
    @Nullable
    private volatile Thread connectingThread;
    // A cancel goes to the driver only while holding the gate, and a tracked driver call (statement execute, result open, next
    // result or close, transaction control) or a direct call starts only after passing it: a cancel being sent cannot reach a
    // call that started after the cancel checked its target. Fair, so a call queued behind one cancel starts before a later
    // cancel checks it.
    private final ReentrantLock cancelGate = new ReentrantLock(true);
    // Tracked driver calls in progress on this connection, of any session: how many of each thread, one inside another
    private final Map<Thread, Integer> driverCalls = new ConcurrentHashMap<>();
    // Commits, rollbacks and other transaction control calls so far (probeTransaction)
    private final AtomicInteger transactionCallCount = new AtomicInteger();

    public JDBCExecutionContext(@NotNull JDBCRemoteInstance instance, String purpose) {
        super(instance, purpose);
        if (!instance.getDataSource().getContainer().getDriver().isThreadSafeDriver()) {
            statementLock = new SingleThreadLock();
        }
    }

    public JDBCExecutionContext(@NotNull JDBCRemoteInstance instance, boolean test) {
        super(instance, "Test for " + instance);
    }

    @NotNull
    private Connection getConnection() throws DBCException {
        Connection dbCon = this.connection;
        if (dbCon == null) {
            throw new DBCException("Disconnected");
        }
        return dbCon;
    }

    @Nullable
    public Connection getConnectionOrNull() {
        return this.connection;
    }

    public void connect(DBRProgressMonitor monitor) throws DBCException {
        connect(monitor, null, null, null, true);
    }

    protected void connect(@NotNull DBRProgressMonitor monitor, Boolean autoCommit, @Nullable Integer txnLevel, JDBCExecutionContext initFrom, boolean addContext) throws DBCException {
        try {
            openConnection(monitor, autoCommit, txnLevel, initFrom, addContext);
        } finally {
            if (connectingThread == Thread.currentThread()) {
                connectingThread = null;
            }
        }
    }

    private void openConnection(@NotNull DBRProgressMonitor monitor, Boolean autoCommit, @Nullable Integer txnLevel, JDBCExecutionContext initFrom, boolean addContext) throws DBCException {
        if (connection != null && addContext) {
            log.error("Reopening not-closed connection");
            close();
        }
        final JDBCRemoteInstance currentInstance = this.instance;

        DBExecUtils.startContextInitiation(dataSource.getContainer());

        Object exclusiveLock = currentInstance.getExclusiveLock().acquireExclusiveLock();
        try {
            if (this.connection != null) {
                // Opened by another thread while this one waited for the lock: Invalidate/Reconnect and a read that found
                // the session closed (getConnection) reopen the same context. A second connection here replaced the first
                // without closing it, and that session stayed open on the server, also after a disconnect
                return;
            }
            this.connection = dataSource.openConnection(monitor, this, purpose);
            if (this.connection == null) {
                throw new DBCException("Null connection returned");
            }
            workStarted = false;
            agentWorkStarted = false;
            connectingThread = Thread.currentThread();
            monitor.subTask("Set connection defaults");
            // Get defaults from preferences
            if (autoCommit == null) {
                autoCommit = dataSource.getContainer().isDefaultAutoCommit();
            }
            // Get default txn isolation level
            if (txnLevel == null) {
                txnLevel = dataSource.getContainer().getDefaultTransactionsIsolation();
            }

            if (txnLevel != null) {
                try {
                    this.getConnection().setTransactionIsolation(txnLevel);
                    this.transactionIsolationLevel = txnLevel;
                } catch (Throwable e) {
                    log.debug("Can't set transaction isolation level", e); //$NON-NLS-1$
                }
            }

            boolean switched = false;
            try {
                connection.setAutoCommit(autoCommit);
                switched = true;
            } catch (Throwable e) {
                log.debug("Can't set auto-commit state: " + e.getMessage()); //$NON-NLS-1$
            }
            {
                // Cache auto-commit. Of a driver that can't say it, the mode it was just given
                Boolean driverMode = readDriverMode(connection);
                this.autoCommit = driverMode != null ? driverMode : switched && autoCommit;
                driverManualCommit = Boolean.FALSE.equals(driverMode);
                serverModeReported = this.autoCommit.equals(readReportedMode(connection));
                modeSetOnServer = false;
                serverModeUnread = false;
                driverModeBehind = false;
            }
            boolean reportedOpen = reopenInQueryManager;
            if (reportedOpen) {
                // Before the bootstrap, which reports the commit mode to the query manager's record of this context
                QMUtils.getDefaultHandler().handleContextOpen(this, !this.autoCommit);
                reopenInQueryManager = false;
            }

            // On the new session before its bootstrap queries and state, under the instance's exclusive lock
            this.serverSessionId = JDBCServerSessionIdReader.read(dataSource, connection);

            try {
                this.initContextBootstrap(monitor, autoCommit);
            } catch (BootstrapRefusedException e) {
                // Unlike a bootstrap error of the server, the read-only refusal fails the open: swallowed, it reached nobody.
                // Nothing of the bootstrap was sent, so the session closes without a rollback
                Connection refusedConnection = this.connection;
                this.serverSessionId = null;
                this.connection = null;
                dataSource.closeConnection(refusedConnection, purpose, false);
                if (reportedOpen) {
                    // A closed context reopening (after disconnect(true): reading a closed session, moving to another
                    // instance) told the query manager it opened: tell it the close too, and report the open again at
                    // the next connect, or the query manager keeps a session that is not there and misses the next one.
                    // A new context's open (constructor) is ended by its caller: the contexts of JDBCRemoteInstance open
                    // through DBExecUtils.tryOpenContext, which closes them. Invalidate/Reconnect tells the query manager
                    // neither the close nor the open, so its record stays as after any failed Invalidate
                    super.closeContext();
                    reopenInQueryManager = true;
                }
                throw e;
            } catch (DBException e) {
                log.warn("Error while running context bootstrap", e);
            }
            if (addContext) {
                // Add self to context list
                currentInstance.addContext(this);
            }
        } finally {
            DBExecUtils.finishContextInitiation(dataSource.getContainer());
            currentInstance.getExclusiveLock().releaseExclusiveLock(exclusiveLock);
        }

        // Now initialize context state
        // Do it outside of exclusive lock to avoid dead locks
        {
            try {
                // Init (or copy) context state
                this.dataSource.initializeContextState(monitor, this, initFrom);
            } catch (DBException e) {
                if (this.connection == null) {
                    // It closed the session it could not leave in a safe state (MySQL: writable on a read-only connection).
                    // Going on would open the next one in here, which can end the same way
                    throw e instanceof DBCException dbcError ? dbcError : new DBCException(e.getMessage(), e);
                }
                log.warn("Error while initializing context state", e);
            }

            try {
                // Commit transaction. We can perform init SQL which potentially may lock some resources
                // Let's free them.
                if (!this.autoCommit) {
                    try (JDBCSession session = openSession(monitor, DBCExecutionPurpose.META, "Start transaction")) {
                        session.enableLogging(false); // Disable logging to avoid smart commit recovery activation
                        if (JDBCTransactionProbe.isAborted(dataSource, session.getOriginal())) {
                            // A bootstrap query failed and aborted the app's own start transaction (no user statement in
                            // it): the commit is refused there, and the database would have rolled it back anyway
                            session.rollback();
                        } else {
                            session.commit();
                        }
                    }
                }
            } catch (Throwable e) {
                log.error("Error ending transaction after context initialize", e);
            }
        }

    }

    /**
     * Outside the write hours of the connection's type the bootstrap queries that write are refused in the same way as below
     * ({@link SQLReadOnlyCheck#isRefusedOutsideWriteHours}); a switch to read-write is not.
     * <p>
     * On a read-only connection the bootstrap queries that change data or objects ({@link SQLReadOnlyCheck#hasWritingStatement})
     * are not sent, as the query window does not send them, and neither are those that switch the session or its
     * transactions to read-write ({@link SQLReadOnlyCheck#hasReadWriteSwitch}): the drivers of PostgreSQL, MySQL and MariaDB
     * make the session read-only on the server, and such a query lifts that for every later statement of the session.
     * "Ignore SQL errors" keeps its meaning: with it they are left out, logged and shown once per connect, and the rest
     * run; without it the open fails with the refusal naming them ({@link #connect}) before any of them is sent. Other
     * session settings and statements the check cannot judge (procedure calls, blocks) are sent as before.
     * <p>
     * On every connection the server gets the queries as the check reads them
     * ({@link SQLScriptParser#fixLineFeeds(DBPDataSource, String)}).
     */
    @NotNull
    @Override
    protected List<String> filterBootstrapQueries(@NotNull List<String> bootstrapQueries, boolean ignoreErrors) throws DBException {
        List<String> queries = bootstrapQueries.stream().map(query -> SQLScriptParser.fixLineFeeds(dataSource, query)).toList();
        boolean readOnly = dataSource.getContainer().isConnectionReadOnly();
        String writingRefusal = readOnly ? SQLReadOnlyCheck.getRefusedMessage() : DBPWriteHours.getRefusal(dataSource.getContainer());
        if (queries.isEmpty() || writingRefusal == null) {
            return queries;
        }
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        List<String> sent = new ArrayList<>(queries.size());
        List<String> refused = new ArrayList<>();
        boolean writing = false;
        boolean switching = false;
        for (String query : queries) {
            // One bootstrap query is sent as one text: it may hold several statements
            List<SQLScriptElement> statements = SQLScriptParser.parseScript(dataSource, query);
            if (readOnly ? SQLReadOnlyCheck.hasWritingStatement(dataSource, syntaxManager, statements)
                : SQLReadOnlyCheck.isRefusedOutsideWriteHours(dataSource, syntaxManager, statements)
            ) {
                writing = true;
                refused.add(query);
            } else if (readOnly && SQLReadOnlyCheck.hasReadWriteSwitch(dataSource, syntaxManager, statements)) {
                switching = true;
                refused.add(query);
            } else {
                sent.add(query);
            }
        }
        if (refused.isEmpty()) {
            return queries;
        }
        for (String query : refused) {
            log.warn((readOnly ? "Read-only connection" : "Outside write hours") + ": bootstrap query not run: " + query);
        }
        String message = getBootstrapRefusedMessage(refused, writing ? writingRefusal : null, switching);
        if (!ignoreErrors) {
            throw new BootstrapRefusedException(message);
        }
        // Main and metadata contexts open together, query windows later: one notice for the connection, not one per session
        if (dataSource.bootstrapRefusalShown.compareAndSet(false, true)) {
            DBWorkbench.getPlatformUI().showWarningNotification(dataSource.getContainer().getName(), message);
        }
        return sent;
    }

    // The refusal of each kind found and the refused queries: the queries were written into the connection's settings,
    // maybe long ago, and the refusal alone does not say that they are what failed
    @NotNull
    private static String getBootstrapRefusedMessage(@NotNull List<String> refused, @Nullable String writingRefusal, boolean switching) {
        StringBuilder message = new StringBuilder();
        if (writingRefusal != null) {
            message.append(writingRefusal).append('\n');
        }
        if (switching) {
            message.append(SQLReadOnlyCheck.getReadWriteSwitchRefusedMessage()).append('\n');
        }
        return message.append(NLS.bind(ModelMessages.model_connection_bootstrap_refused, String.join("\n", refused))).toString();
    }

    /**
     * The refusal of bootstrap queries (read-only connection, outside the write hours), naming them. It carries no database
     * error, so execution recovery does not take it for a lost connection and open the session again.
     */
    private static class BootstrapRefusedException extends DBCException {
        BootstrapRefusedException(@NotNull String message) {
            super(message);
        }
    }

    protected void disconnect() {
        disconnect(true);
    }

    protected void disconnect(boolean removeContext) {
        // Before the query manager hears of the end
        boolean transactionPossible = isTransactionPossible();
        notifyTransactionListeners(DBCTransactionListener::transactionContextClosed);
        transactionListeners.clear();
        // Before the connection closes: a statement that waits must not start on it, nor open it again
        endWaits();
        // [JDBC] Need sync here because real connection close could take some time
        // while UI may invoke callbacks to operate with connection
        synchronized (this) {
            // If we cannot determine if connection is in autocommit mode, assume that it is not
            if (connection != null
                && !dataSource.closeConnection(connection, purpose, !isAutoCommit(false), !transactionPossible)
            ) {
                log.debug("Connection close timeout");
            }
            this.serverSessionId = null;
            if (removeContext) {
                // Before the connection is empty: from then on another thread may open the next session (getConnection), which
                // must be reported after this close. Taken inside this monitor: only the query manager's own locks, and nothing
                // that holds one of those takes this monitor
                super.closeContext();
                reopenInQueryManager = true;
            }
            forgetCalls();
            this.connection = null;
        }
        forgetOpenResults();
    }

    /**
     * Moves this context's session to another instance of the data source (PostgreSQL: a database is an instance, and a
     * server session belongs to one database). The server session ends, which ends its transaction: callers ask about it
     * first. The context leaves the old instance's context list and joins the new one's, and the query manager tracks the
     * new server session as this context reopened. The new session gets the connection's default commit mode and
     * isolation, as a context opened there does.
     */
    protected void reconnectTo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCRemoteInstance newInstance) throws DBCException {
        closeContext(true);
        setOwnerInstance(newInstance);
        connect(monitor, null, null, null, true);
    }

    @NotNull
    public Connection getConnection(DBRProgressMonitor monitor) throws SQLException {
        Connection result = getConnection(monitor, true);
        if (result == null) {
            throw new SQLException("Null connection returned");
        }
        return result;
    }

    @Nullable
    public Connection getConnection(DBRProgressMonitor monitor, boolean openIfNeeded) throws SQLException {
        if (connection == null && openIfNeeded) {
            try {
                // Reopened as Invalidate/Reconnect reopens it (invalidateContext): with this context's own commit mode,
                // isolation and state. With the connection's defaults a metadata session became manual-commit and kept a
                // transaction open after its first read. A context that never connected has no state of its own yet
                connect(monitor, autoCommit, transactionIsolationLevel, autoCommit == null ? null : this, true);
            } catch (DBCException e) {
                if (e.getCause() instanceof SQLException) {
                    throw (SQLException) e.getCause();
                } else {
                    throw new SQLException(e);
                }
            }
        }
        return connection;
    }

    @NotNull
    @Override
    public JDBCSession openSession(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionPurpose purpose, @NotNull String taskTitle) {
        return dataSource.createConnection(monitor, this, purpose, taskTitle);
    }

    /**
     * The question goes to the server in a job of its own and waits there for the answer, however long that takes: a driver
     * with a limit closes the session when it passes ({@link JDBCUtils#isConnectionAlive}). Only the wait here has a limit, the
     * connection's validation timeout. While a question waits there is no second one: later calls wait for the same answer,
     * and statements wait for it as for any call past the statement layer.
     */
    @Override
    public void checkContextAlive(DBRProgressMonitor monitor) throws DBException {
        Connection dbCon = getConnection();
        AliveCheck check;
        boolean first;
        connectionLock.lock();
        try {
            first = aliveCheck == null;
            if (first) {
                aliveCheck = new AliveCheck(dbCon);
            }
            check = aliveCheck;
        } finally {
            connectionLock.unlock();
        }
        if (first) {
            AbstractJob job = new AbstractJob("Ping connection " + dataSource.getContainer().getName()) {
                @NotNull
                @Override
                protected IStatus run(@NotNull DBRProgressMonitor jobMonitor) {
                    askAlive(check);
                    return Status.OK_STATUS;
                }
            };
            job.setSystem(true);
            job.schedule();
        }
        long limit = Math.max(MIN_ALIVE_CHECK_MS, dataSource.getContainer().getPreferenceStore().getInt(ModelPreferences.CONNECTION_VALIDATION_TIMEOUT));
        boolean alive;
        try {
            alive = check.answer.get(TimeUnit.MILLISECONDS.toNanos(limit) - (System.nanoTime() - check.start), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DBCUnansweredCheckException(this, check.start);
        } catch (TimeoutException | ExecutionException e) {
            throw new DBCUnansweredCheckException(this, check.start);
        }
        if (!alive) {
            throw new DBCException("Connection is dead");
        }
    }

    private void askAlive(@NotNull AliveCheck check) {
        boolean alive = true;
        try {
            // At work: that work keeps it alive and reports when it is dead
            if (startDirectCall(false)) {
                try {
                    if (isCurrent(check)) {
                        // First what is known without the server: also a session that is not asked may be closed already
                        alive = !JDBCUtils.isConnectionClosed(check.connection)
                            && (!isAliveCheckHarmless(check.connection) || JDBCUtils.isConnectionAlive(dataSource, check.connection));
                    }
                } finally {
                    endDirectCall();
                }
            }
        } catch (RuntimeException e) {
            // An error of the driver's own says nothing about the session: it must not end a live one
            log.debug("Can't check connection", e);
        } finally {
            connectionLock.lock();
            try {
                if (aliveCheck == check) {
                    aliveCheck = null;
                }
            } finally {
                connectionLock.unlock();
            }
            check.answer.complete(alive);
        }
    }

    // Called in the thread that asks, after it started a direct call: from here on the end of the session takes that call away
    private boolean isCurrent(@NotNull AliveCheck check) {
        connectionLock.lock();
        try {
            check.thread = Thread.currentThread();
            return aliveCheck == check;
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * Whether the check cannot end an open transaction: a limit of the driver's own on every answer (a socket timeout in the
     * connection's settings) closes the session when it passes. Such a session is not asked until its transaction ends, and
     * counts as alive until a statement finds it dead. A driver that can't tell its limit counts as having one.
     */
    private boolean isAliveCheckHarmless(@NotNull Connection dbCon) {
        if (!isTransactionPossible()) {
            return true;
        }
        try {
            return dbCon.getNetworkTimeout() == 0;
        } catch (SQLException | AbstractMethodError | UnsupportedOperationException e) {
            log.debug("Can't read the driver's network timeout: " + e.getMessage());
            return false;
        }
    }

    // Whether the session may hold a transaction: also when that is not known, and while a statement runs
    private boolean isTransactionPossible() {
        QMTransactionState transaction = QMUtils.getTransactionState(this);
        return agentWorkStarted || transaction.isOpen() || transaction.isExecuting();
    }

    private void noteWork() {
        if (Thread.currentThread() != connectingThread) {
            workStarted = true;
        }
    }

    // The session ends. A call that still waits for its server may do so for as long as the network is silent: the next
    // session's calls must not wait behind it. Its own end finds nothing to take back here. This thread waits for nothing
    // and may go on with its work in the next session
    private void forgetCalls() {
        Thread current = Thread.currentThread();
        connectionLock.lock();
        try {
            aliveCheck = null;
            directCalls.removeIf(thread -> thread != current);
            transactionCalls.removeIf(thread -> thread != current);
            if (ownRollback != current) {
                ownRollback = null;
            }
            executingStatements.removeIf(executing -> executing.thread() != current);
            driverCalls.keySet().removeIf(thread -> thread != current);
            connectionFree.signalAll();
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * {@inheritDoc}
     * A statement that waits for its turn counts as started.
     */
    @Override
    public boolean isMetadataReadsOnly() {
        connectionLock.lock();
        try {
            return !workStarted && waiters.stream().noneMatch(waiter -> isWork(waiter.session));
        } finally {
            connectionLock.unlock();
        }
    }

    @Override
    public boolean isConnected() {
        return connection != null;
    }

    /**
     * Read in {@link #connect} on the new session, before anything else runs on it; Invalidate/Reconnect, reopening a
     * closed session and moving to another instance ({@link #reconnectTo}) connect again and so read the new session's
     * number, a disconnect forgets it.
     */
    @Nullable
    @Override
    public String getServerSessionId() {
        return connection != null ? serverSessionId : null;
    }

    @Override
    public void invalidateContext(@NotNull DBRProgressMonitor monitor, @NotNull DBCInvalidatePhase phase) throws DBException {
        if (phase == DBCInvalidatePhase.BEFORE_INVALIDATE) {
            closeContext(false);
        }

        if (phase == DBCInvalidatePhase.INVALIDATE) {
            // Try to connect again.
            // If connect will fail then context will remain in the list but with null connection.
            // On next invalidate it will try to reopen
            connect(monitor, autoCommit, transactionIsolationLevel, this, false);
        }
    }

    @Override
    public void close() {
        closeContext(true);
        statementLock.close();
    }

    private void closeContext(boolean removeContext) {
        // We remove context before it is actually closed.
        // Because disconnect may (potentially) hang in socket forever
        if (removeContext) {
            // Remove self from context list
            this.instance.removeContext(this);
        }

        disconnect(removeContext);
    }

    //////////////////////////////////////////////////////////////
    // Transaction manager
    //////////////////////////////////////////////////////////////

    @Override
    public DBPTransactionIsolation getTransactionIsolation() throws DBCException {
        if (transactionIsolationLevel == null) {
            if (isAutoCommit()) {
                return JDBCTransactionIsolation.getByCode(Connection.TRANSACTION_NONE);
            }
            if (!txnIsolationLevelReadInProgress) {
                txnIsolationLevelReadInProgress = true;
                new AbstractJob("Get transaction isolation level") {
                    @NotNull
                    @Override
                    protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                        try {
                            DBExecUtils.tryExecuteRecover(monitor, getDataSource(), monitor1 -> {
                                try {
                                    transactionIsolationLevel = getConnection().getTransactionIsolation();
                                } catch (Throwable e) {
                                    transactionIsolationLevel = Connection.TRANSACTION_NONE;
                                    log.error("Error getting transaction isolation level", e);
                                }
                            });
                        } catch (DBException e) {
                            log.debug("Error determining transaction isolation level", e);
                        } finally {
                            txnIsolationLevelReadInProgress = false;
                        }
                        return Status.OK_STATUS;
                    }
                }.schedule();
            }
            if (transactionIsolationLevel == null) {
                return JDBCTransactionIsolation.getByCode(Connection.TRANSACTION_NONE);
                //log.error("Cannot determine transaction isolation level due to connection hanging. Setting to NONE.");
            }
        }
        return JDBCTransactionIsolation.getByCode(transactionIsolationLevel);
    }

    @Override
    public void setTransactionIsolation(@NotNull DBRProgressMonitor monitor, @NotNull DBPTransactionIsolation transactionIsolation)
        throws DBCException {
        if (!(transactionIsolation instanceof JDBCTransactionIsolation jdbcTIL)) {
            throw new DBCException(ModelMessages.model_jdbc_exception_invalid_transaction_isolation_parameter);
        }
        awaitReadBeforeTransactionCall(monitor);
        try {
            getConnection().setTransactionIsolation(jdbcTIL.getCode());
            transactionIsolationLevel = jdbcTIL.getCode();
        } catch (SQLException e) {
            throw new JDBCException(e, this);
        } finally {
            QMUtils.getDefaultHandler().handleTransactionIsolation(this, transactionIsolation);
        }

        //QMUtils.getDefaultHandler().handleTransactionIsolation(getConnection(), jdbcTIL);
    }

    @Override
    public boolean isAutoCommit()
        throws DBCException {
        if (autoCommit == null) {
            // Run in task with timeout
            if (!RuntimeUtils.runTask(monitor -> {
                try {
                    DBExecUtils.tryExecuteRecover(monitor, getDataSource(), monitor1 -> {
                        try {
                            autoCommit = getConnection().getAutoCommit();
                            if (!autoCommit) {
                                try {
                                    transactionIsolationLevel = getConnection().getTransactionIsolation();
                                } catch (Throwable e) {
                                    transactionIsolationLevel = Connection.TRANSACTION_NONE;
                                    log.debug("Error getting transaction isolation level: " + e.getMessage());
                                }
                            }
                        } catch (Exception e) {
                            log.error("Error getting auto commit state", e);
                        }
                    });
                } catch (DBException e) {
                    throw new InvocationTargetException(e);
                }
            }, "Get auto commit state", TXN_INFO_READ_TIMEOUT)) {
                throw new DBCException("Can't determine auto-commit state - timeout");
            }
            if (autoCommit == null) {
                log.error("Cannot determine autocommit state due to connection hanging. Setting to manual commit mode.");
                autoCommit = false;
            }
        }
        return autoCommit;
    }

    private boolean isAutoCommit(boolean defaultValue) {
        try {
            return isAutoCommit();
        } catch (DBCException e) {
            log.debug("Unable to determine if connection is in autocommit mode", e);
            return defaultValue;
        }
    }

    @Override
    public void setAutoCommit(@NotNull DBRProgressMonitor monitor, boolean autoCommit)
        throws DBCException {
        if (this.autoCommit != null && this.autoCommit == autoCommit
            && !isOtherModeReported() && !(serverModeReported && serverModeUnread)
        ) {
            return;
        }
        if (isSessionGone() && !isTransactionRecorded()) {
            // No session to switch. Failing here would keep the command from its first statement, which is what finds the session
            // gone and opens the next one. A transaction still recorded as open was lost: that is told as an error, as below
            restoreLostSessionMode(autoCommit);
            return;
        }
        monitor.subTask("Set JDBC connection auto-commit " + autoCommit);
        awaitReadBeforeTransactionCall(monitor);
        Connection dbCon = getConnection();
        // The switch commits an open transaction. Asked first: the record ends with a lost session
        boolean commits = autoCommit && !isSessionGone() && isTransactionRecorded();
        try {
            switchDriverCommitMode(dbCon, autoCommit);
            Boolean driverMode = readDriverMode(dbCon);
            commitModeTyped = false;
            // The server has just reported this mode
            serverModeUnread = serverModeUnread && !serverModeReported;
            // The switch succeeded: a driver that can't say its mode is in the one it was given
            commitModeSwitched(dbCon, driverMode == null ? autoCommit : driverMode);
        } catch (SQLException e) {
            if (commits && recordUnansweredCommit(e, true)) {
                throw new DBCUnansweredCommitException(e, this);
            }
            Boolean driverMode = readDriverMode(dbCon);
            if (driverMode != null && !driverMode.equals(this.autoCommit)) {
                commitModeSwitched(dbCon, driverMode);
            } else if (autoCommit) {
                // The commit of the switch failed: the database may have rolled the transaction back
                QMUtils.handleTransactionEndFailure(this, true);
            }
            throw new JDBCException(e, this);
        }
    }

    /**
     * After a commit that was sent failed: when its answer never came, the query manager's record says so and the database is
     * not asked (a lost session would answer that there is no transaction).
     *
     * @param logged whether the session that sent it has logging on
     * @return false when the server answered: the commit was not done
     */
    public boolean recordUnansweredCommit(@NotNull Throwable error, boolean logged) {
        boolean sessionGone = isSessionGone();
        if (!sessionGone && !DBExecUtils.isAnswerLost(dataSource, error)) {
            return false;
        }
        QMUtils.handleUnansweredCommit(this, logged, sessionGone);
        return true;
    }

    private boolean isTransactionRecorded() {
        return QMUtils.isTransactionActive(this) || QMUtils.getTransactionState(this).isOpen();
    }

    @Override
    public void restoreAutoCommit(@NotNull DBRProgressMonitor monitor, boolean autoCommit) throws DBCException {
        // Asked first: the record ends with the lost session
        boolean commits = autoCommit && isTransactionRecorded();
        try {
            setAutoCommit(monitor, autoCommit);
        } catch (DBCException e) {
            if (!restoreLostSessionMode(autoCommit) || commits) {
                throw e;
            }
        }
    }

    /**
     * Gone is what the driver has closed or a failed reconnect left without a connection, not what only failed: a session that
     * still answers may hold the statements a command could not roll back.
     */
    public boolean isSessionGone() {
        Connection dbCon = this.connection;
        try {
            return dbCon == null || dbCon.isClosed();
        } catch (SQLException e) {
            log.debug("Can't ask whether the session is closed: " + e.getMessage());
            return false;
        }
    }

    @Override
    public boolean restoreLostSessionMode(boolean autoCommit) {
        if (!isSessionGone()) {
            return false;
        }
        if (this.autoCommit != null && this.autoCommit == autoCommit) {
            // Never changed: the next connect keeps the mode with its isolation level and tells a lost transaction of the user
            return true;
        }
        // Before the mode: the query manager records a transaction still open at the switch as committed
        TransactionRecoveryGuard.discardLostTransaction(this);
        // Read by the next connect (getConnection, invalidateContext); without a level it takes the connection's default
        this.autoCommit = autoCommit;
        this.transactionIsolationLevel = null;
        QMUtils.getDefaultHandler().handleTransactionAutocommit(this, autoCommit);
        notifyTransactionListeners(listener -> listener.autoCommitChanged(autoCommit));
        return true;
    }

    /**
     * Switches the driver's commit mode. A driver that begins each transaction itself ({@link JDBCTransactionRestore},
     * SQLite) takes the new mode before the statement that may fail. So manual commit is refused while a transaction the
     * user began is open, and a failed switch to auto-commit is put back.
     */
    public void switchDriverCommitMode(@NotNull Connection dbCon, boolean autoCommit) throws SQLException {
        JDBCTransactionRestore restore = dataSource.getSQLDialect() instanceof JDBCTransactionRestore r ? r : null;
        driverCallStarted(null);
        try {
            JDBCTransactionStart.forget(dbCon);
            if (restore != null && !autoCommit && dbCon.getAutoCommit() && restore.isTransactionOpen(dataSource, dbCon)) {
                throw new SQLException(ModelMessages.model_jdbc_exception_manual_commit_transaction_open);
            }
            if (driverModeBehind && !autoCommit && !dbCon.getAutoCommit()
                && dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe
            ) {
                // The driver says manual commit already and would send nothing
                probe.enterManualCommit(dbCon);
            } else {
                dbCon.setAutoCommit(autoCommit);
            }
            driverModeBehind = false;
            serverModeReported = serverModeReported && Boolean.valueOf(autoCommit).equals(readReportedMode(dbCon));
            // The app's switch, not a statement's
            modeBeforeCall.remove(Thread.currentThread());
            modeSetOnServer = false;
            // A session may switch the driver only (JDBCConnectionImpl.setAutoCommit), without the mode of this context
            driverManualCommit = !autoCommit && Boolean.FALSE.equals(readDriverMode(dbCon));
            forgetWork();
        } catch (SQLException e) {
            if (restore != null && autoCommit) {
                restore.keepManualCommit(dataSource, dbCon);
            }
            throw e;
        } finally {
            driverCallEnded();
        }
    }

    // The mode the driver says, or was given when it can't say it, for every reader: this context (tool bar), the query manager's record, the listeners
    private void commitModeSwitched(@NotNull Connection dbCon, boolean autoCommit) {
        this.autoCommit = autoCommit;
        driverManualCommit = !autoCommit && Boolean.FALSE.equals(readDriverMode(dbCon));
        if (!autoCommit) {
            try {
                transactionIsolationLevel = dbCon.getTransactionIsolation();
            } catch (Throwable e) {
                transactionIsolationLevel = Connection.TRANSACTION_NONE;
                log.debug("Error getting transaction isolation level: " + e.getMessage());
            }
        } else {
            transactionIsolationLevel = null;
        }
        if (!driverModeBehind) {
            // Later while a transaction is still open: the query manager records it as committed at the switch
            QMUtils.getDefaultHandler().handleTransactionAutocommit(this, autoCommit);
        }
        notifyTransactionListeners(listener -> listener.autoCommitChanged(autoCommit));
    }

    @Override
    public DBCSavepoint setSavepoint(@NotNull DBRProgressMonitor monitor, String name)
        throws DBCException {
        awaitReadBeforeTransactionCall(monitor);
        Savepoint savepoint;
        try {
            Connection dbCon = getConnection();
            driverCallStarted(null);
            try {
                if (name == null) {
                    savepoint = dbCon.setSavepoint();
                } else {
                    savepoint = dbCon.setSavepoint(name);
                }
            } finally {
                driverCallEnded();
            }
        } catch (SQLException e) {
            throw new DBCException(e, this);
        }
        DBCSavepoint result = new JDBCSavepointImpl(this, savepoint);
        QMUtils.getDefaultHandler().handleTransactionSavepoint(result);
        return result;
    }

    @Override
    public boolean supportsSavepoints() {
        return getDataSource().getInfo().supportsSavepoints();
    }

    @Override
    public void releaseSavepoint(@NotNull DBRProgressMonitor monitor, @NotNull DBCSavepoint savepoint)
        throws DBCException {
        awaitReadBeforeTransactionCall(monitor);
        try {
            Connection dbCon = getConnection();
            driverCallStarted(null);
            try {
                if (savepoint instanceof JDBCSavepointImpl) {
                    dbCon.releaseSavepoint(((JDBCSavepointImpl) savepoint).getOriginal());
                } else if (savepoint instanceof Savepoint) {
                    dbCon.releaseSavepoint((Savepoint) savepoint);
                } else {
                    throw new SQLFeatureNotSupportedException(ModelMessages.model_jdbc_exception_bad_savepoint_object);
                }
            } finally {
                driverCallEnded();
            }
        } catch (SQLException e) {
            throw new JDBCException(e, this);
        }
    }

    /**
     * Reported only after it succeeded: a failed commit may have left the transaction open, or the database may have
     * rolled it back; {@link QMUtils#handleTransactionEndFailure} asks which. Not sent when the driver knows that an error
     * aborted the transaction ({@link JDBCTransactionProbe#isAborted}): the database would roll it back and report
     * success, so the user would take it for a commit. The transaction then stays as it was, for the user to roll back.
     *
     * @throws DBCUnansweredCommitException the commit was sent and its answer never came
     */
    @Override
    public void commit(@NotNull DBCSession session)
        throws DBCException {
        commit(session, false);
    }

    @Override
    public boolean isStatementEndReported() throws DBCException {
        // Behind, the driver still says manual commit where the server and this context are in auto-commit already
        Connection dbCon = this.connection;
        return !isAutoCommit() || driverModeBehind && dbCon != null && Boolean.FALSE.equals(readDriverMode(dbCon));
    }

    /**
     * Sends the commit or rollback as {@link #commit} and {@link #rollback} do, so the databases whose drivers accept it see
     * the same calls. A refusal of the driver does not fail it: the statement ended the transaction, and the driver's
     * manual commit is restored ({@link #restoreManualCommit}). It is then recorded as committed or rolled back. It fails when
     * the end took manual commit from the session and the driver does not take it back ({@link #keepManualCommit}).
     * Nothing is sent when the statement's end already began the transaction again and recorded the end
     * ({@link #transactionEndedAtStatement}, SQLite): a commit or rollback now would end that new transaction and record a
     * second end. An end that the statement's end kept for the session on another database
     * ({@link #statementExecuteEnded(DBCStatement, String, Throwable)}) is recorded by this commit or rollback, as before.
     * <p>
     * Where a COMMIT statement ends only the innermost of nested transactions (SQL Server), the driver's commit would end the
     * next one, which the user has not committed. So the server is asked instead: only when it has no transaction left is the
     * end recorded, and nothing is sent. Without an answer the transaction counts as open; the next answer of
     * {@link #probeTransaction} corrects that.
     */
    @Override
    public void transactionEndedByStatement(@NotNull DBCSession session, boolean commit) throws DBCException {
        if (restoredEndSession == session) {
            restoredEndSession = null;
            if (commit) {
                notifyTransactionListeners(DBCTransactionListener::transactionCommitted);
            } else {
                notifyTransactionListeners(listener -> listener.transactionRolledBack(null));
            }
            return;
        }
        if (commit && commitMayLeaveTransaction()) {
            if (!isOpenAfterCommit()) {
                forgetWork();
                recordTransactionEnd(session, session.isLoggingEnabled(), true);
                notifyTransactionListeners(DBCTransactionListener::transactionCommitted);
            }
            return;
        }
        if (!(commit ? commit(session, true) : rollback(session, null, true))) {
            // The transaction ended as the statement said, but the script's next statements would be committed at once
            throw new DBCException(ModelMessages.model_jdbc_exception_manual_commit_lost);
        }
    }

    @Override
    public boolean commitMayLeaveTransaction() {
        return dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe && probe.commitMayLeaveTransaction(dataSource);
    }

    // True also without an answer
    private boolean isOpenAfterCommit() {
        Connection dbCon = this.connection;
        if (dbCon == null || !(dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe) || !startDirectCall(true)) {
            return true;
        }
        try {
            return probe.isOpenAfterCommit(dataSource, dbCon);
        } catch (Throwable e) {
            log.debug("Can't ask whether a transaction is open after a COMMIT statement: " + e.getMessage());
            return true;
        } finally {
            endDirectCall();
        }
    }

    // Returns false when the session is in auto-commit since (keepManualCommit)
    private boolean commit(@NotNull DBCSession session, boolean endedByStatement)
        throws DBCException {
        awaitReadBeforeTransactionCall(session);
        // The commit's own record ends the transaction that a statement ended, as before (transactionEndedByStatement)
        pendingEnd = null;
        if (takeAbortedEndByStatement(session)) {
            // The session's statement just before ended the aborted transaction, recorded as rolled back: nothing is left
            notifyTransactionListeners(listener -> listener.transactionRolledBack(null));
            return true;
        }
        // A commit on a session that is gone already is not sent: its transaction ended with the session
        boolean sent = !isSessionGone();
        try {
            Connection dbCon = getConnection();
            if (JDBCTransactionProbe.isAborted(dataSource, dbCon)) {
                throw JDBCTransactionProbe.abortedCommitError();
            }
            driverCallStarted(null);
            try {
                JDBCTransactionStart.forget(dbCon);
                dbCon.commit();
                forgetWork();
            } catch (SQLException e) {
                if (!endedByStatement || !restoreManualCommit(dbCon, e)) {
                    throw e;
                }
            } finally {
                takeManualCommitBack(dbCon);
                driverCallEnded();
            }
        } catch (SQLException e) {
            if (sent && recordUnansweredCommit(e, session.isLoggingEnabled())) {
                throw new DBCUnansweredCommitException(e, this);
            }
            QMUtils.handleTransactionEndFailure(this, session.isLoggingEnabled());
            keepManualCommit();
            throw new JDBCException(e, this);
        }
        if (session.isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionCommit(this);
        } else {
            QMUtils.handleUnloggedTransactionEnd(this, true, null);
        }
        boolean manualCommitKept = keepManualCommit();
        notifyTransactionListeners(DBCTransactionListener::transactionCommitted);
        return manualCommitKept;
    }

    /**
     * A statement of the session (a typed COMMIT or END) ended a transaction that an error had aborted, and recorded it
     * as rolled back ({@code JDBCStatementImpl}). A commit the same session sends next, before any other statement of
     * it (the query window commits after a statement it classifies as COMMIT), has nothing left to end and must not
     * record a second end, as committed. The mark belongs to that session alone: whether such a commit follows depends on
     * the caller (the query window's commit type and classification, a script task never follows), so a mark that no
     * commit takes must not reach a later commit of another session, nor one after the session's next statement, where
     * the driver's "no transaction" may come from a COMMIT that really committed.
     */
    public void abortedTransactionEndedByStatement(@NotNull DBCSession session) {
        this.abortedEndSession = session;
    }

    /**
     * Drops the marks of {@link #abortedTransactionEndedByStatement} and {@link #transactionEndedAtStatement} when the
     * session runs its next statement or closes. An end that a statement of the session made and that no
     * {@link #transactionEndedByStatement} followed ({@link #statementExecuteEnded(DBCStatement, String, Throwable)}) is
     * recorded now, before the next statement's record.
     */
    public void abortedEndMarkExpired(@NotNull DBCSession session) {
        if (abortedEndSession == session) {
            abortedEndSession = null;
        }
        if (restoredEndSession == session) {
            restoredEndSession = null;
        }
        PendingEnd pending = pendingEnd;
        if (pending != null && pending.session() == session) {
            pendingEnd = null;
            recordTransactionEnd(session, session.isLoggingEnabled(), pending.commit());
        }
    }

    // Takes the mark of abortedTransactionEndedByStatement for the committing session: true while the session still has
    // no transaction (work sent past the statement layer, such as the Chromite Agent's on a shared session, may have
    // begun a new one since). A mark of another session stays for that session.
    private boolean takeAbortedEndByStatement(@NotNull DBCSession session) {
        if (abortedEndSession != session) {
            return false;
        }
        abortedEndSession = null;
        Connection dbCon = this.connection;
        if (dbCon == null) {
            return false;
        }
        DBCServerTransaction state = JDBCTransactionProbe.readDriver(dataSource, dbCon);
        return state != null && state.kind() == DBCServerTransaction.Kind.NONE;
    }

    @Override
    public void rollback(@NotNull DBCSession session, DBCSavepoint savepoint)
        throws DBCException {
        rollback(session, savepoint, false);
    }

    // Returns what commit does
    private boolean rollback(@NotNull DBCSession session, @Nullable DBCSavepoint savepoint, boolean endedByStatement)
        throws DBCException {
        awaitReadBeforeTransactionCall(session);
        if (savepoint == null) {
            // As in commit
            pendingEnd = null;
        }
        try {
            Connection dbCon = getConnection();
            driverCallStarted(null);
            try {
                JDBCTransactionStart.forget(dbCon);
                if (savepoint != null) {
                    if (savepoint instanceof JDBCSavepointImpl) {
                        dbCon.rollback(((JDBCSavepointImpl) savepoint).getOriginal());
                    } else if (savepoint instanceof Savepoint) {
                        dbCon.rollback((Savepoint) savepoint);
                    } else {
                        throw new SQLFeatureNotSupportedException(ModelMessages.model_jdbc_exception_bad_savepoint_object);
                    }
                } else {
                    dbCon.rollback();
                    forgetWork();
                }
            } catch (SQLException e) {
                // A rollback warning is a rollback already (below)
                if (!endedByStatement || JDBCUtils.isRollbackWarning(e) || !restoreManualCommit(dbCon, e)) {
                    throw e;
                }
            } finally {
                takeManualCommitBack(dbCon);
                driverCallEnded();
            }
        } catch (SQLException e) {
            if (JDBCUtils.isRollbackWarning(e)) {
                log.debug("Rollback warning: " + e.getMessage());
            } else {
                // Not reported as a rollback: the database is asked whether the transaction is still there
                QMUtils.handleTransactionEndFailure(this, session.isLoggingEnabled());
                keepManualCommit();
                throw new JDBCException(e, this);
            }
        }
        if (session.isLoggingEnabled()) {
            QMUtils.getDefaultHandler().handleTransactionRollback(this, savepoint);
        } else {
            QMUtils.handleUnloggedTransactionEnd(this, false, savepoint);
        }
        boolean manualCommitKept = keepManualCommit();
        notifyTransactionListeners(listener -> listener.transactionRolledBack(savepoint));
        return manualCommitKept;
    }

    /**
     * The number of the last statement that another session sent in the current transaction. Metadata reads do not count: a
     * rollback takes nothing from them.
     */
    @Override
    public long getOtherWork(@Nullable DBCSession session) {
        connectionLock.lock();
        try {
            SessionWork other = lastWork != null && lastWork.session() == session ? lastOtherWork : lastWork;
            return other == null ? 0 : other.number();
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * No statement of another session starts between the question and the end of the rollback: it waits in
     * {@link #statementExecuteStarted}. A statement that waits already, or that runs, counts as work of the other session.
     */
    @Override
    public boolean rollbackOwn(@NotNull DBCSession session, long otherWork) throws DBCException {
        connectionLock.lock();
        try {
            if (isJoinedByOther(session, otherWork)) {
                return false;
            }
            // A metadata read, a question to the server
            awaitOtherSessions(session);
            if (isJoinedByOther(session, otherWork)) {
                return false;
            }
            ownRollback = Thread.currentThread();
        } catch (SQLException e) {
            throw new JDBCException(e, this);
        } finally {
            connectionLock.unlock();
        }
        try {
            rollback(session, null);
        } finally {
            connectionLock.lock();
            try {
                ownRollback = null;
                connectionFree.signalAll();
            } finally {
                connectionLock.unlock();
            }
        }
        return true;
    }

    // Called holding connectionLock
    private boolean isJoinedByOther(@NotNull DBCSession session, long otherWork) {
        return getOtherWork(session) > otherWork
            || waiters.stream().anyMatch(waiter -> waiter.session != session && isWork(waiter.session));
    }

    private static boolean isWork(@NotNull DBCSession session) {
        return session.getPurpose() != DBCExecutionPurpose.META && session.getPurpose() != DBCExecutionPurpose.META_DDL;
    }

    // The transaction ended. Called inside the driver call that ended it, before another session's statement may start
    private void forgetWork() {
        connectionLock.lock();
        try {
            lastWork = null;
            lastOtherWork = null;
            ownSavepoints.forEach(TrackedSavepoint::transactionEnded);
        } finally {
            connectionLock.unlock();
        }
    }

    @NotNull
    @Override
    public ConnectionHold holdConnection(@NotNull DBCSession session) throws DBCException {
        ConnectionHold hold = new ConnectionHold() {
            @Override
            public void close() {
                removeExecutingStatement(this);
            }
        };
        connectionLock.lock();
        try {
            awaitOtherSessions(session);
            executingStatements.add(new ExecutingStatement(hold, session, Thread.currentThread()));
            if (isWork(session)) {
                noteWork();
            }
        } catch (SQLException e) {
            throw new JDBCException(e, this);
        } finally {
            connectionLock.unlock();
        }
        return hold;
    }

    @NotNull
    @Override
    public OwnSavepoint setOwnSavepoint(@NotNull DBCSession session) throws DBException {
        // No other session's statement between the savepoint and the start of its record
        try (ConnectionHold hold = holdConnection(session)) {
            TrackedSavepoint own = new TrackedSavepoint(session, SessionSavepoints.set(new VoidProgressMonitor(), this));
            connectionLock.lock();
            try {
                // One release removes the later savepoints too
                ownSavepoints.stream().filter(earlier -> earlier.thread != own.thread).forEach(earlier -> earlier.covered = true);
                ownSavepoints.add(own);
            } finally {
                connectionLock.unlock();
            }
            return own;
        }
    }

    /**
     * {@link #setOwnSavepoint}. Rolls back and releases while it holds the connection, so that what it knows of the other
     * sessions stays true until the end of the call. A statement that waits meanwhile runs after it and is not undone.
     */
    private final class TrackedSavepoint implements OwnSavepoint {
        private final DBCSession session;
        private final Thread thread = Thread.currentThread();
        private final DBCSavepoint savepoint;
        // Changed holding connectionLock, or in a call here, which holds the connection.
        // Another session has worked in the transaction since the savepoint, or in the next one after transactionEnded
        private boolean joined;
        // A savepoint of the user's may lie after this one
        private boolean covered;
        // The transaction of the savepoint ended (forgetWork)
        private boolean ended;

        TrackedSavepoint(@NotNull DBCSession session, @NotNull DBCSavepoint savepoint) {
            this.session = session;
            this.savepoint = savepoint;
        }

        // Called holding connectionLock, as the statement starts
        void statementStarted(@NotNull Object stmt, @NotNull DBCSession stmtSession) {
            if (stmtSession == session || Thread.currentThread() == thread) {
                return;
            }
            joined = true;
            // The text of the Chromite Agent's raw statement is not known here
            String text = stmt instanceof DBCStatement statement ? statement.getQueryString() : null;
            if (text == null || stmtSession.getPurpose().isUser() && StringUtils.containsIgnoreCase(text, SAVEPOINT_WORD)) {
                covered = true;
            }
        }

        // Called holding connectionLock
        void transactionEnded() {
            ended = true;
            joined = false;
            covered = false;
        }

        @Override
        public boolean rollback() throws DBException {
            try (
                DBCSession undo = openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Undo the work since a savepoint");
                ConnectionHold hold = holdConnection(undo)
            ) {
                if (ended) {
                    if (joined) {
                        return isAborted();
                    }
                    if (!isAutoCommit()) {
                        // The command went on in the next transaction, which nobody else has used
                        JDBCExecutionContext.this.rollback(undo, null);
                    }
                    return false;
                }
                if (joined && !isAborted()) {
                    return false;
                }
                boolean undone = joined;
                try {
                    SessionSavepoints.rollback(undo, savepoint);
                    joined = false;
                    covered = false;
                } catch (DBException e) {
                    if (!undone) {
                        throw e;
                    }
                    // The user removed the savepoint (ROLLBACK TO an earlier one): the transaction stays aborted
                    log.debug("Can't roll back to the command's savepoint: " + e.getMessage());
                }
                return undone;
            }
        }

        @Override
        public void release() throws DBException {
            try (
                DBCSession end = openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Release a savepoint");
                ConnectionHold hold = holdConnection(end)
            ) {
                if (ended || covered || !SessionSavepoints.isReleaseSupported(dataSource)) {
                    return;
                }
                if (!joined) {
                    SessionSavepoints.release(new VoidProgressMonitor(), savepoint);
                    return;
                }
                // A statement of the user's may have removed it, and a failed release aborts the transaction (PostgreSQL)
                DBCSavepoint guard = SessionSavepoints.set(new VoidProgressMonitor(), JDBCExecutionContext.this);
                try {
                    SessionSavepoints.release(new VoidProgressMonitor(), savepoint);
                } catch (DBException e) {
                    SessionSavepoints.rollback(end, guard);
                    SessionSavepoints.release(new VoidProgressMonitor(), guard);
                }
            } finally {
                connectionLock.lock();
                try {
                    ownSavepoints.remove(this);
                } finally {
                    connectionLock.unlock();
                }
            }
        }

        // Whether nothing can run in the transaction any more. Only the PostgreSQL driver tells; behind its dialect are
        // other servers with the same rule, where a new savepoint shows it
        private boolean isAborted() {
            if (isTransactionAborted()) {
                return true;
            }
            if (dataSource.getSQLDialect().isTransactionAbortedByError(JDBCExecutionContext.this)
                || !SessionSavepoints.isReleaseSupported(dataSource)
            ) {
                return false;
            }
            DBCSavepoint test;
            try {
                test = SessionSavepoints.set(new VoidProgressMonitor(), JDBCExecutionContext.this);
            } catch (DBException e) {
                return true;
            }
            try {
                SessionSavepoints.release(new VoidProgressMonitor(), test);
            } catch (DBException e) {
                log.debug("Can't release the savepoint: " + e.getMessage());
            }
            return false;
        }
    }

    /**
     * The session's COMMIT or ROLLBACK statement ended the transaction, and the driver then refused its own commit or
     * rollback. SQLite's driver does ("cannot commit - no transaction is active"): its commit and rollback send COMMIT or
     * ROLLBACK and then BEGIN, so after the refusal the BEGIN is never sent. The database then runs the session's next
     * statements in auto-commit, each committed at once while the driver and the app say manual commit, and every later
     * commit or rollback is refused the same way, until the connection is opened again. Switching the driver to
     * auto-commit and back makes it begin a transaction again (JDBC has no other way to ask for it). The switch commits
     * nothing: the statement has just ended the transaction, and the driver has just said there is none. SQLite's driver
     * switches and then gets the same refusal for the COMMIT it sends; only whether it switched counts.
     * On SQLite the statement's end has usually begun the transaction again already ({@link #transactionEndedAtStatement}),
     * so that nothing is sent; this remains for an end that could not begin it, and for a driver that refuses the same way.
     * Called inside the driver call of the commit or rollback.
     *
     * @return true when the driver is in manual commit again after it switched; false leaves the refusal to the caller
     */
    private boolean restoreManualCommit(@NotNull Connection dbCon, @NotNull SQLException refusal) {
        log.debug("The driver refused to end the transaction that a statement ended: " + refusal.getMessage());
        try {
            try {
                dbCon.setAutoCommit(true);
            } catch (SQLException e) {
                log.debug("Switch to auto-commit after a statement ended the transaction: " + e.getMessage());
            }
            if (!dbCon.getAutoCommit()) {
                return false;
            }
            dbCon.setAutoCommit(false);
            return !dbCon.getAutoCommit();
        } catch (SQLException e) {
            log.debug("Can't return the connection to manual commit: " + e.getMessage());
            return false;
        }
    }

    /**
     * Whether the end of a transaction took manual commit from the session. H2 gives a session back the mode it had outside
     * the transaction that a typed BEGIN began, and that is auto-commit whatever the driver was set to: the next statements
     * would be committed one by one while the app says manual commit. The driver says it, without a request to the server.
     * Only a driver that said manual commit and says auto-commit now counts: one that never takes manual commit has nothing
     * to give back, and of one that can't say its mode nothing is known. Never true for the databases that can be asked
     * ({@link JDBCTransactionProbe}), whose drivers keep the mode, nor for SQLite, whose driver does not say it
     * ({@link JDBCTransactionRestore}).
     */
    private boolean isManualCommitTaken(@NotNull Connection dbCon) {
        SQLDialect dialect = dataSource.getSQLDialect();
        return Boolean.FALSE.equals(autoCommit) && driverManualCommit
            && !(dialect instanceof JDBCTransactionProbe) && !(dialect instanceof JDBCTransactionRestore)
            && Boolean.TRUE.equals(readDriverMode(dbCon));
    }

    // Null when the driver can't say it: some throw an unchecked exception for a call they do not support
    @Nullable
    private static Boolean readDriverMode(@NotNull Connection dbCon) {
        try {
            return dbCon.getAutoCommit();
        } catch (Throwable e) {
            log.debug("Can't read the driver's commit mode: " + e.getMessage());
            return null;
        }
    }

    /**
     * Puts the driver back to manual commit when the end of the transaction took it ({@link #isManualCommitTaken}). The switch
     * commits nothing: the driver left manual commit because the transaction ended, and nothing ran since.
     *
     * @return false when the driver said auto-commit and its switch failed or left it there
     */
    private boolean takeManualCommitBack(@NotNull Connection dbCon) {
        if (!isManualCommitTaken(dbCon)) {
            return true;
        }
        try {
            dbCon.setAutoCommit(false);
        } catch (Throwable e) {
            log.debug("Can't return the connection to manual commit: " + e.getMessage());
            return isSessionGone();
        }
        if (Boolean.TRUE.equals(readDriverMode(dbCon))) {
            return false;
        }
        log.debug("The end of the transaction left the session in auto-commit; it is in manual commit again");
        return true;
    }

    /**
     * After the end of a transaction was recorded, and before the next statement runs. When the driver can't be put back to
     * manual commit, the session takes the driver's mode, so that nobody works in a manual commit that is not there.
     *
     * @return false when the session is in auto-commit now; the user was told
     */
    public boolean keepManualCommit() {
        Connection dbCon = this.connection;
        if (dbCon == null || takeManualCommitBack(dbCon)) {
            return true;
        }
        commitModeSwitched(dbCon, true);
        DBWorkbench.getPlatformUI().showWarningNotification(
            dataSource.getContainer().getName(), ModelMessages.model_jdbc_exception_manual_commit_lost);
        return false;
    }

    /**
     * The session closed: a mode that its last statement left ({@link #keepManualCommit}) is not checked by a next one of it.
     * A statement of another session that runs now has checked it already.
     */
    public void sessionClosed() {
        if (executingStatements.isEmpty()) {
            keepManualCommit();
        }
    }

    @Override
    public boolean isSupportsTransactions() {
        return instance.getDataSource().getInfo().supportsTransactions();
    }

    @Nullable
    @Override
    public DBCServerTransaction probeTransaction() {
        Connection dbCon = this.connection;
        if (dbCon == null) {
            // Disconnected: the server ended the session and its transaction
            return DBCServerTransaction.NONE;
        }
        if (!startDirectCall(true)) {
            // Not known until the read or the other statement ends; asked again then (endOpenResults, the query manager)
            return DBCServerTransaction.FAILED;
        }
        try {
            // A probe may be several queries. A commit between them (one that waited for a read starts as the read's session
            // asks) would leave the answer from before it as the last one known
            int calls;
            DBCServerTransaction answer;
            int retries = PROBE_RETRIES;
            // The error of the last statement reported no mode. This answer does
            Boolean reportedBefore = getReportedMode();
            do {
                calls = transactionCallCount.get();
                answer = JDBCTransactionProbe.probe(dataSource, dbCon);
            } while (transactionCallCount.get() != calls && retries-- > 0);
            if (this.connection == dbCon) {
                noticeReportedMode(reportedBefore);
                if (serverModeUnread || driverModeBehind && answer != null && answer.kind() == DBCServerTransaction.Kind.NONE
                    || isOtherModeReported()
                ) {
                    readServerCommitMode(dbCon);
                }
                return answer;
            }
        } finally {
            endDirectCall();
        }
        // The session ended while it was asked: that answer says nothing about the next one
        return probeTransaction();
    }

    /**
     * After a statement that set the commit mode on the server without the driver noticing (MySQL {@code SET autocommit}), or
     * whose text may have (SQL Server {@code SET IMPLICIT_TRANSACTIONS}): asks the server, and the context and the driver take
     * its mode. Without it the window says manual commit while every change is final. Where the server reports its mode with
     * each answer, the text doesn't matter and nothing is asked while the mode is the same.
     * <p>
     * The driver is switched only right after the answer, while no other statement can start, and only when that ends no
     * transaction ({@link JDBCTransactionProbe.CommitMode#driverMayFollow}). Otherwise it follows when the server says that the
     * transaction has ended ({@link #probeTransaction}). Until then the context says auto-commit, and the driver still ends
     * the transaction, and the query manager keeps its statements as those of an open transaction. Without an answer nothing
     * changes, and the server is asked again with the next question about the transaction.
     */
    public void followServerCommitMode(@Nullable String query) {
        if (!(dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe)) {
            return;
        }
        boolean maySet = serverModeReported ? isOtherModeReported()
            : query != null && (probe.maySetCommitMode(query) || maySetAutoCommit(query));
        if (!maySet) {
            return;
        }
        serverModeUnread = true;
        Connection dbCon = this.connection;
        if (dbCon == null || !startDirectCall(true)) {
            return;
        }
        try {
            readServerCommitMode(dbCon);
        } finally {
            endDirectCall();
        }
    }

    /**
     * After a driver call: whether the server reports another commit mode than before it. Then a statement, or a procedure or
     * block that it ran, has set the mode. The app itself switches the driver alone too, without this context (the Chromite
     * Agent's calls in its own session): that happens between the calls, so the mode of this context says nothing about who
     * set the reported one. An error reports no mode. What a failed statement set shows with the next call's answer, or not at
     * all when the app switches the driver first, which sets it anew. After an agent's failed statement the server is asked
     * at once ({@link #statementExecuteEnded(Object, String, Throwable)}).
     */
    private void noticeReportedMode(@Nullable Boolean before) {
        Boolean reported = before == null ? null : getReportedMode();
        if (reported == null) {
            return;
        }
        if (reported.equals(autoCommit)) {
            modeSetOnServer = false;
        } else if (!reported.equals(before)) {
            modeSetOnServer = true;
        }
    }

    /**
     * Whether a statement set another commit mode on the server than this context has ({@link #noticeReportedMode}). No round
     * trip.
     */
    private boolean isOtherModeReported() {
        Boolean reported = modeSetOnServer ? getReportedMode() : null;
        return reported != null && !reported.equals(autoCommit);
    }

    @Nullable
    private Boolean getReportedMode() {
        Connection dbCon = this.connection;
        return serverModeReported && dbCon != null ? readReportedMode(dbCon) : null;
    }

    @Nullable
    private Boolean readReportedMode(@NotNull Connection dbCon) {
        return dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe ? probe.readReportedCommitMode(dbCon) : null;
    }

    // Any answer reports the mode
    private void refreshReportedMode(@NotNull Connection dbCon) {
        try {
            if (dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe) {
                probe.readCommitMode(dataSource, dbCon);
            }
        } catch (Throwable e) {
            log.debug("Can't read the commit mode after an error: " + e.getMessage());
        }
    }

    // Inside a direct call: no statement starts between the answer and the switch
    private void readServerCommitMode(@NotNull Connection dbCon) {
        if (!(dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe)) {
            return;
        }
        try {
            JDBCTransactionProbe.CommitMode mode = probe.readCommitMode(dataSource, dbCon);
            Boolean driverMode = readDriverMode(dbCon);
            if (this.connection != dbCon) {
                return;
            }
            if (mode == null || driverMode == null) {
                serverModeUnread = false;
                return;
            }
            if (driverMode != mode.autoCommit() && mode.driverMayFollow()) {
                dbCon.setAutoCommit(mode.autoCommit());
                driverMode = mode.autoCommit();
            }
            serverModeUnread = false;
            modeSetOnServer = false;
            boolean wasBehind = driverModeBehind;
            driverModeBehind = driverMode != mode.autoCommit();
            // Manual commit only together with the driver: one that says auto-commit does not end a transaction
            boolean newMode = mode.autoCommit() || driverMode;
            if (!Boolean.valueOf(newMode).equals(autoCommit) || wasBehind && !driverModeBehind) {
                commitModeTyped = true;
                commitModeSwitched(dbCon, newMode);
            }
        } catch (Throwable e) {
            log.debug("Can't read the commit mode of the session: " + e.getMessage());
        }
    }

    @Override
    public boolean isTransactionAborted() {
        Connection dbCon = this.connection;
        return dbCon != null && JDBCTransactionProbe.isAborted(dataSource, dbCon);
    }

    @NotNull
    @Override
    public DBCDDLTransactionBehavior getDDLTransactionBehavior() {
        try {
            return DBCDDLTransactionBehavior.resolve(this.getConnection().getMetaData());
        } catch (Throwable e) {
            log.debug("Error determining DDL transaction behavior", e);
            return DBCDDLTransactionBehavior.TRANSACTIONAL;
        }
    }

    @Override
    public boolean isDdlCommitting() {
        try {
            return this.getConnection().getMetaData().dataDefinitionCausesTransactionCommit();
        } catch (Throwable e) {
            log.debug("Error determining whether DDL commits", e);
            return false;
        }
    }

    @Override
    public boolean supportsTransactionListeners() {
        return true;
    }

    @Override
    public void addTransactionListener(@NotNull DBCTransactionListener listener) {
        transactionListeners.add(listener);
    }

    @Override
    public void removeTransactionListener(@NotNull DBCTransactionListener listener) {
        transactionListeners.remove(listener);
    }

    private void notifyTransactionListeners(@NotNull Consumer<DBCTransactionListener> notification) {
        for (DBCTransactionListener listener : transactionListeners) {
            try {
                notification.accept(listener);
            } catch (Throwable e) {
                log.debug("Error notifying transaction listener", e);
            }
        }
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        if (adapter == DBCTransactionManager.class) {
            return adapter.cast(this);
        }
        return null;
    }

    @Override
    public String toString() {
        if (CommonUtils.equalObjects(instance.getName(), dataSource.getName())) {
            return super.toString();
        }
        return dataSource.getName() + " - " + instance.getName() + " - " + getContextName();
    }

    public void lockStatementExecution(@NotNull DBCStatement stmt) {
        statementLock.lock(stmt);
    }

    public void unlockStatementExecution(@NotNull DBCStatement stmt) {
        statementLock.unlock(stmt);
    }

    private record ExecutingStatement(@NotNull Object statement, @NotNull DBCSession session, @NotNull Thread thread) {
    }

    // The driver's commit mode when a text that may set it was sent
    private record ModeBefore(@NotNull Object statement, @NotNull DBCSession session, boolean autoCommit) {
    }

    private record PendingEnd(@NotNull DBCSession session, boolean commit) {
    }

    /** A question whether the session is there, until its answer comes. */
    private static final class AliveCheck {
        private final Connection connection;
        private final long start = System.nanoTime();
        private final CompletableFuture<Boolean> answer = new CompletableFuture<>();
        // The thread that waits in the driver. Guarded by connectionLock
        @Nullable
        private Thread thread;

        AliveCheck(@NotNull Connection connection) {
            this.connection = connection;
        }
    }

    private record SessionWork(@NotNull DBCSession session, long number) {
    }

    // A session that waits in the app for the connection ({@link #awaitConnection}); canceled by cancelWaiting
    private static final class Waiter {
        final DBCSession session;
        final Thread thread = Thread.currentThread();
        boolean canceled;
        // The connection was closed meanwhile (endWaits)
        boolean disconnected;

        Waiter(@NotNull DBCSession session) {
            this.session = session;
        }

        void check() throws SQLException {
            if (disconnected) {
                throw new SQLException("The connection was closed while the statement waited for it; the statement did not run");
            }
            if (canceled) {
                throw new SQLException("Canceled while waiting for the connection, which another session's statement was using; " +
                    "the statement did not run");
            }
        }
    }

    // A result that is not read to its end. The thread is the one that executed the statement and reads the result
    private static final class OpenResult {
        final Object statement;
        final DBCSession session;
        final Thread thread;
        final JDBCResultReading reading;
        // RECEIVED_BY_NEXT: the driver has it since receiveOpenResults
        boolean received;
        // Its session was canceled, or the result or the connection is closing: the read ends, and no longer holds the cancels
        // of other sessions
        boolean stopped;
        // When the first statement began to wait for this read of the app (awaitAppReads), System.nanoTime; null if none did
        @Nullable
        Long firstAwaited;

        OpenResult(@NotNull Object statement, @NotNull DBCSession session, @NotNull JDBCResultReading reading) {
            this.statement = statement;
            this.session = session;
            this.thread = Thread.currentThread();
            this.reading = reading;
        }
    }

    // A cancel asked for with cancelCall
    private record HeldCancel(
        @NotNull DBCSession session,
        @Nullable Thread thread,
        @NotNull BooleanSupplier pending,
        @NotNull BooleanSupplier target,
        @NotNull CancelSender sender,
        @Nullable Consumer<Throwable> errorHandler
    ) {
    }

    /**
     * Waits until no statement of another session runs on the connection, then counts the statement as executing
     * ({@link #statementExecuteEnded} with the same object ends it). The statement may be a {@link DBCStatement} or a raw JDBC
     * statement of the Chromite Agent.
     * <p>
     * The wait is in the app, not in the driver: a statement that waited for the driver's connection lock could not be
     * canceled (the driver's cancel reaches the statement the connection runs, the other session's one) and ran on the server
     * after its cancel (app change 309). A waiting statement is canceled with {@link #cancelWaiting}; it then never reaches the
     * driver. The check and the registration are one step, so of several waiting statements one goes on and the others wait
     * behind it.
     * <p>
     * This holds on any context two sessions use from different threads, not only on a "single connection" one: the metadata
     * context (navigator loads run as parallel jobs) and a main context that query windows share. For a driver that runs one
     * statement per connection at a time this is the order its connection lock gave; a driver that ran two statements of one
     * connection at once now runs them one after the other (docs/chromite/transactions.md "기다리는 문장의 취소").
     * <p>
     * It also waits while another session reads a result that the driver can't keep apart from another statement
     * ({@link JDBCResultReading#EXCLUSIVE}), and a statement the user runs first receives the results that the driver would
     * otherwise receive inside its execute call ({@link JDBCResultReading#RECEIVED_BY_NEXT}). A statement that the database may
     * refuse beside an open result waits for the reads of the app itself, for a limited time ({@link #awaitAppReads}).
     *
     * @throws SQLException the wait was canceled, or the connection was closed; the statement did not run
     */
    public void statementExecuteStarted(@NotNull Object stmt, @NotNull DBCSession session) throws SQLException {
        connectionLock.lock();
        try {
            awaitOtherSessions(session);
            awaitAppReads(stmt, session);
            checkUndeliveredCancel(stmt, session);
            PendingEnd pending = pendingEnd;
            if (pending != null && pending.session() != session) {
                // Another session's statement runs before the end was recorded, and the record may count it already (a
                // statement is recorded before it waits here): recorded now or later, the end could hide that statement's
                // work, so the record stays open
                pendingEnd = null;
            }
            executingStatements.add(new ExecutingStatement(stmt, session, Thread.currentThread()));
            agentWorkStarted |= !(stmt instanceof DBCStatement);
            if (isWork(session)) {
                noteWork();
                if (lastWork != null && lastWork.session() != session) {
                    lastOtherWork = lastWork;
                }
                lastWork = new SessionWork(session, ++workCount);
                ownSavepoints.forEach(savepoint -> savepoint.statementStarted(stmt, session));
            }
        } finally {
            connectionLock.unlock();
        }
        if (!keepManualCommit()) {
            // It would be committed at once
            removeExecutingStatement(stmt);
            throw new SQLException(ModelMessages.model_jdbc_exception_manual_commit_lost);
        }
        rememberDriverMode(stmt, session);
        if (session.getPurpose().isUser()) {
            try {
                receiveOpenResults(session);
            } catch (SQLException e) {
                removeExecutingStatement(stmt);
                throw e;
            }
        }
    }

    // The text of the agent's raw statements is not known here
    private void rememberDriverMode(@NotNull Object stmt, @NotNull DBCSession session) {
        Connection dbCon = this.connection;
        Boolean driverMode = dbCon != null && (!(stmt instanceof DBCStatement statement) || maySetAutoCommit(statement.getQueryString()))
            ? readDriverMode(dbCon) : null;
        modeBefore = driverMode == null ? null : new ModeBefore(stmt, session, driverMode);
    }

    /**
     * Remembers that a cancel on a shared connection may not stop the call of the thread: it is held behind another
     * session's read, the driver drops it while it receives another session's result, or it ended the wait of a metadata read
     * whose error the caller only logs. Such a read often comes just before the user's statement, in the same thread
     * (SQL Server looks up the table of a SELECT), and the statement would run after its Stop.
     */
    private void cancelUndelivered(@Nullable Thread thread) {
        if (thread != null) {
            undeliveredCancels.add(thread);
        }
    }

    // Only a statement of the user's own: one that restores a session option after a cancel has no source and must run
    private void checkUndeliveredCancel(@NotNull Object stmt, @NotNull DBCSession session) throws SQLException {
        if (undeliveredCancels.isEmpty() || !session.getPurpose().isUser()
            || !(stmt instanceof DBCStatement statement) || statement.getStatementSource() == null
        ) {
            return;
        }
        if (undeliveredCancels.remove(Thread.currentThread()) && session.getProgressMonitor().isCanceled()) {
            throw new SQLException("Canceled before the statement was sent; the statement did not run");
        }
    }

    /**
     * Receives the open results of other sessions that the driver receives before the connection's next statement
     * ({@link JDBCResultReading#RECEIVED_BY_NEXT}). It takes as long as the driver would take inside that statement, but here a
     * cancel is not lost: the statement does not run after it.
     */
    private void receiveOpenResults(@NotNull DBCSession session) throws SQLException {
        Waiter waiter;
        List<OpenResult> receiving = new ArrayList<>();
        connectionLock.lock();
        try {
            for (OpenResult result : openResults) {
                if (result.reading == JDBCResultReading.RECEIVED_BY_NEXT && !result.received && isOfOther(result, session)) {
                    receiving.add(result);
                }
            }
            if (receiving.isEmpty()) {
                return;
            }
            waiter = new Waiter(session);
            waiters.add(waiter);
        } finally {
            connectionLock.unlock();
        }
        SQLException error = null;
        Connection dbCon = this.connection;
        try {
            if (dbCon != null) {
                dataSource.receiveOpenResults(dbCon);
            }
        } catch (SQLException e) {
            error = e;
        } finally {
            connectionLock.lock();
            try {
                waiters.remove(waiter);
                if (error == null) {
                    receiving.forEach(result -> result.received = true);
                }
            } finally {
                connectionLock.unlock();
            }
        }
        waiter.check();
        if (error != null) {
            if (dbCon.isClosed()) {
                // The error that the statement itself would have got; now it would only say that the connection is closed
                throw error;
            }
            log.debug("Can't receive the open results of other sessions: " + error.getMessage());
        }
    }

    /**
     * Waits, like {@link #statementExecuteStarted}, until no other session's statement or read keeps the connection, for a
     * driver call that blocks on the driver's connection lock before any statement executes (Oracle {@code createStatement}
     * and {@code prepareStatement}). Nothing is registered: the statement that follows waits again at its execute.
     *
     * @throws SQLException the wait was canceled, or the connection was closed
     */
    public void awaitConnection(@NotNull DBCSession session) throws SQLException {
        connectionLock.lock();
        try {
            awaitOtherSessions(session);
        } finally {
            connectionLock.unlock();
        }
    }

    // Called holding connectionLock
    private void awaitOtherSessions(@NotNull DBCSession session) throws SQLException {
        if (!isUsedByOtherSession(session, Set.of())) {
            return;
        }
        Waiter waiter = new Waiter(session);
        waiters.add(waiter);
        // A thread interrupt does not end the wait (a stale one would drop the statement); a cancel does
        boolean interrupted = false;
        // Holds this statement does not wait for
        Set<Object> passed = new HashSet<>();
        long uiWaitEnd = System.nanoTime() + TimeUnit.SECONDS.toNanos(UI_HOLD_WAIT_SECONDS);
        try {
            while (!waiter.canceled && !waiter.disconnected && isUsedByOtherSession(session, passed)) {
                Thread reader = findExclusiveReader(session);
                ExecutingStatement holder = reader == null ? findHold(session, passed) : null;
                if (reader == null && holder == null) {
                    connectionFree.awaitUninterruptibly();
                    continue;
                }
                if (EventQueue.isDispatchThread() && (reader != null || System.nanoTime() > uiWaitEnd)) {
                    // A read lasts as long as its reader takes, and the reader or the holder may need this thread to go on
                    throw new SQLException("Another session " + (reader != null ? "reads its result on" : "keeps") +
                        " the connection; the call was not made");
                }
                try {
                    connectionFree.await(READER_CHECK_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
                // isBlockedHere releases the lock: the reader or holder may be done since, and only then wait for a lock of this
                // thread. The connection is free then, so this wait goes on to its end
                if (isBlockedHere(reader != null ? reader : holder.thread())
                    && (reader != null ? findExclusiveReader(session) == reader : executingStatements.contains(holder))
                ) {
                    if (holder != null && !isWork(session)) {
                        // The holder is between its statements, and its rollback takes nothing from a metadata read
                        passed.add(holder.statement());
                        continue;
                    }
                    throw new SQLException("Another session " + (reader != null ? "reads its result on" : "keeps") +
                        " the connection and needs an object that this statement's work has locked; the statement did not run");
                }
            }
        } finally {
            waiters.remove(waiter);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        waiter.check();
    }

    /**
     * Waits until the app has read its lists and properties to their end, if the database may refuse the statement beside an
     * open result ({@link JDBCDataSource#isRefusedDuringRead}). Such a read takes milliseconds; a result of the user's or of an
     * export may stay open for long and is not waited for.
     * <p>
     * The wait may only help: after its time, and at once where the reader may need this thread or session to go on or a
     * transaction that a typed BEGIN began is open, the statement runs and gets the answer of the database. The time counts for
     * the read, so a read that stays open delays a script once and not at each statement.
     */
    // Called holding connectionLock, which it holds at the end without a statement of another session on the connection
    private void awaitAppReads(@NotNull Object stmt, @NotNull DBCSession session) throws SQLException {
        if (findAppRead(session) == null || EventQueue.isDispatchThread() || isUsedBy(session)
            || !isRefusedDuringRead(stmt)
        ) {
            return;
        }
        // The record has locks of its own
        connectionLock.unlock();
        boolean begun;
        try {
            begun = !Boolean.FALSE.equals(autoCommit) && QMUtils.getTransactionState(this).isOpen();
        } finally {
            connectionLock.lock();
        }
        // Another session's statement may have started meanwhile; its result is then a read to wait for
        awaitOtherSessions(session);
        if (begun) {
            return;
        }
        Waiter waiter = new Waiter(session);
        waiters.add(waiter);
        boolean interrupted = false;
        long waitTime = TimeUnit.SECONDS.toNanos(APP_READ_WAIT_SECONDS);
        long start = System.nanoTime();
        try {
            while (!waiter.canceled && !waiter.disconnected && System.nanoTime() - start < waitTime) {
                OpenResult read = findAppRead(session);
                if (read == null) {
                    break;
                }
                if (read.firstAwaited == null) {
                    read.firstAwaited = System.nanoTime();
                }
                if (isBlockedHere(read.thread) && (openResults.contains(read) || metadataCalls.contains(read))) {
                    // Only while it still reads, as in awaitOtherSessions
                    break;
                }
                try {
                    connectionFree.await(APP_READ_CHECK_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    // As in awaitOtherSessions
                    interrupted = true;
                }
                if (isUsedByOtherSession(session, Set.of())) {
                    // The reader's next statement, whose result is then a read to wait for
                    awaitOtherSessions(session);
                }
            }
        } finally {
            waiters.remove(waiter);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        waiter.check();
        awaitOtherSessions(session);
    }

    private boolean isRefusedDuringRead(@NotNull Object stmt) {
        return dataSource.isRefusedDuringRead(stmt instanceof DBCStatement statement ? statement.getQueryString() : null);
    }

    // An open result of the app's own reads in another session, unless a statement has waited its time for it. Called holding
    // connectionLock
    @Nullable
    private OpenResult findAppRead(@NotNull DBCSession session) {
        return Stream.concat(openResults.stream(), metadataCalls.stream())
            .filter(read -> read.session.getPurpose() == DBCExecutionPurpose.META && isOfOther(read, session)
                && (read.firstAwaited == null
                    || System.nanoTime() - read.firstAwaited < TimeUnit.SECONDS.toNanos(APP_READ_WAIT_SECONDS)))
            .findFirst()
            .orElse(null);
    }

    // Whether the session or this thread keeps the connection (holdConnection), executes on it or reads an own result: the
    // next statement of a reader would wait for it. Called holding connectionLock
    private boolean isUsedBy(@NotNull DBCSession session) {
        Thread current = Thread.currentThread();
        return executingStatements.stream().anyMatch(executing -> executing.session() == session || executing.thread() == current)
            || openResults.stream().anyMatch(result -> result.session == session || result.thread == current);
    }

    // A statement of another session executes, or its result is still coming, other than one of this thread (a session that
    // runs another session's call inside its own would wait for itself)
    private boolean isUsedByOtherSession(@NotNull DBCSession session, @NotNull Set<Object> passedHolds) {
        Thread current = Thread.currentThread();
        for (ExecutingStatement e : executingStatements) {
            if (e.session() != session && e.thread() != current && !passedHolds.contains(e.statement())) {
                return true;
            }
        }
        // A question to the server goes on in several requests; a statement between them would meet its timeout
        return !directCalls.isEmpty() || isInTransactionCallElsewhere() || findExclusiveReader(session) != null;
    }

    // The hold the session has to wait for (holdConnection), or null. Called holding connectionLock
    @Nullable
    private ExecutingStatement findHold(@NotNull DBCSession session, @NotNull Set<Object> passedHolds) {
        Thread current = Thread.currentThread();
        for (ExecutingStatement e : executingStatements) {
            if (e.statement() instanceof ConnectionHold && e.session() != session && e.thread() != current
                && !passedHolds.contains(e.statement())) {
                return e;
            }
        }
        return null;
    }

    // Called holding connectionLock
    private boolean isInTransactionCallElsewhere() {
        Thread current = Thread.currentThread();
        return ownRollback != null && ownRollback != current || transactionCalls.stream().anyMatch(thread -> thread != current);
    }

    /**
     * A transaction control call starts when no statement of another thread is in its execute call and no question to the
     * server runs; those that come now wait until it ends. The drivers send them one after the other anyway, but pgjdbc
     * decides before it waits whether a statement has to begin a transaction: one that waited for the switch back to
     * auto-commit left a transaction open in the auto-commit session.
     */
    private void startTransactionCall() {
        Thread current = Thread.currentThread();
        connectionLock.lock();
        try {
            // Not after a disconnect, whose old connection may never answer such a statement
            while (connection != null && (isInTransactionCallElsewhere()
                || directCalls.stream().anyMatch(thread -> thread != current)
                || executingStatements.stream().anyMatch(executing -> executing.thread() != current))
            ) {
                connectionFree.awaitUninterruptibly();
            }
            transactionCalls.add(current);
        } finally {
            connectionLock.unlock();
        }
    }

    private void endTransactionCall() {
        connectionLock.lock();
        try {
            transactionCalls.remove(Thread.currentThread());
            connectionFree.signalAll();
        } finally {
            connectionLock.unlock();
        }
    }

    // The thread that reads the result the session has to wait for, or null. A thread that reads such a result itself does
    // not wait: its statements are work done for that read. Called holding connectionLock
    @Nullable
    private Thread findExclusiveReader(@Nullable DBCSession session) {
        Thread current = Thread.currentThread();
        Thread reader = null;
        for (OpenResult result : openResults) {
            if (result.reading == JDBCResultReading.EXCLUSIVE) {
                if (result.thread == current) {
                    return null;
                }
                if (result.session != session) {
                    reader = result.thread;
                }
            }
        }
        return reader;
    }

    /**
     * Whether the reader or holder that this thread waits for waits for a lock of this thread. A metadata read holds its
     * object cache's monitor while it waits for the connection, and the other may need the same cache: they would wait for each
     * other for good.
     */
    private boolean isBlockedHere(@NotNull Thread user) {
        // Without the lock: the other thread may just be waiting for it, to say that its result is closed or its hold ended
        connectionLock.unlock();
        try {
            return isWaitingFor(user, Thread.currentThread());
        } finally {
            connectionLock.lock();
        }
    }

    // Whether the thread waits for a lock that the owner has, directly or through other threads
    private static boolean isWaitingFor(@NotNull Thread thread, @NotNull Thread owner) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long ownerId = owner.threadId();
        Set<Long> seen = new HashSet<>();
        for (long id = thread.threadId(); id > 0 && seen.add(id); ) {
            ThreadInfo info = threads.getThreadInfo(id);
            id = info == null ? -1 : info.getLockOwnerId();
            if (id == ownerId) {
                return true;
            }
        }
        return false;
    }

    // Called holding connectionLock
    private static boolean isOfOther(@NotNull OpenResult result, @NotNull DBCSession session) {
        return result.session != session && result.thread != Thread.currentThread();
    }

    // A commit damages another session's streaming read as a statement does, and takes until its end in the driver
    private void awaitReadBeforeTransactionCall(@NotNull DBCSession session) throws DBCException {
        try {
            awaitExclusiveRead(session);
        } catch (SQLException e) {
            throw new JDBCException(e, this);
        }
    }

    private void awaitReadBeforeTransactionCall(@NotNull DBRProgressMonitor monitor) throws DBCException {
        if (isReadExclusively()) {
            // The session makes the wait known to the monitor, whose cancel ends it
            try (DBCSession session = openSession(monitor, DBCExecutionPurpose.UTIL, "Wait for another session's read")) {
                awaitReadBeforeTransactionCall(session);
            }
        }
    }

    /**
     * Waits only for another session's exclusive read, before a call that makes requests of its own outside a statement
     * ({@code DatabaseMetaData}, transaction control).
     *
     * @throws SQLException the wait was canceled, or the connection was closed
     */
    public void awaitExclusiveRead(@NotNull DBCSession session) throws SQLException {
        connectionLock.lock();
        try {
            if (findExclusiveReader(session) != null) {
                awaitOtherSessions(session);
            }
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * Whether another thread reads a result that a request on the connection would damage
     * ({@link JDBCResultReading#EXCLUSIVE}).
     */
    public boolean isReadExclusively() {
        connectionLock.lock();
        try {
            return findExclusiveReader(null) != null;
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * A question to the server that belongs to no session (transaction probe, keep-alive) starts. It is left out during a
     * read of another thread that it would damage, which may last long. Statements that start meanwhile wait for its end.
     * <p>
     * The probe waits here, not in the driver, for a call of another thread: its query timeout already runs while the
     * driver waits (pgjdbc), and then cancels that call. No session is known to cancel here, so the wait has the length
     * of that timeout ({@link #PROBE_WAIT_SECONDS}). A thread that has an exclusive read open does not wait: the other call may
     * wait in the driver for that read.
     * <p>
     * It passes the cancel gate, and a cancel asked for while it runs is held until its end ({@link #isReachingDirectCall}):
     * a canceled probe would abort the user's transaction (PostgreSQL).
     *
     * @return false if the question must not be asked now; if true, {@link #endDirectCall} must follow
     */
    private boolean startDirectCall(boolean probe) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(PROBE_WAIT_SECONDS);
        boolean[] started = new boolean[1];
        while (!started[0]) {
            if (!awaitDirectCall(probe, end)) {
                return false;
            }
            passCancelGate(() -> {
                connectionLock.lock();
                try {
                    // Another call may have come first meanwhile
                    if (!isCalledByOtherThread() && !isReadEndedByProbe()) {
                        directCalls.add(Thread.currentThread());
                        started[0] = true;
                    }
                } finally {
                    connectionLock.unlock();
                }
            });
        }
        return true;
    }

    private boolean awaitDirectCall(boolean probe, long end) {
        connectionLock.lock();
        waitingDirectCalls++;
        try {
            while (true) {
                if (isReadEndedByProbe()) {
                    probeSkipped |= probe;
                    return false;
                }
                if (!isCalledByOtherThread()) {
                    return true;
                }
                long left = end - System.nanoTime();
                if (!probe || left <= 0) {
                    return false;
                }
                connectionFree.awaitNanos(left);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            waitingDirectCalls--;
            connectionLock.unlock();
        }
    }

    // Whether a call of another thread has to end before a direct call. A thread that asks is in no tracked call itself
    private boolean isCalledByOtherThread() {
        if (isReadExclusivelyHere()) {
            return false;
        }
        Thread current = Thread.currentThread();
        for (ExecutingStatement e : executingStatements) {
            if (e.thread() != current) {
                return true;
            }
        }
        return isInTransactionCallElsewhere() || hasDriverCallsInProgress();
    }

    // Called holding connectionLock
    private boolean isReadExclusivelyHere() {
        Thread current = Thread.currentThread();
        return openResults.stream().anyMatch(
            result -> result.reading == JDBCResultReading.EXCLUSIVE && result.thread == current);
    }

    // A cancel sent now may stop a direct call. Not if that waits in the driver for the very call to cancel (a row read, which
    // is not tracked): the call has the connection then. Called holding connectionLock
    private boolean isReachingDirectCall(@Nullable Thread thread) {
        for (Thread direct : directCalls) {
            if (thread == null || !isWaitingFor(direct, thread)) {
                return true;
            }
        }
        return false;
    }

    private boolean isToBeHeld(@NotNull HeldCancel cancel) {
        return isReachingDirectCall(cancel.thread()) || isReadByOther(cancel.session(), cancel.thread());
    }

    // Called holding connectionLock
    private boolean isReadEndedByProbe() {
        Thread current = Thread.currentThread();
        return !isReadExclusivelyHere()
            && openResults.stream().anyMatch(result -> result.thread != current && isEndedByProbe(result));
    }

    private static boolean isEndedByProbe(@NotNull OpenResult result) {
        return result.reading == JDBCResultReading.EXCLUSIVE || result.reading == JDBCResultReading.ENDED_BY_CANCEL;
    }

    private void endDirectCall() {
        List<HeldCancel> resend;
        connectionLock.lock();
        try {
            directCalls.remove(Thread.currentThread());
            connectionFree.signalAll();
            resend = takeSendableCancels();
        } finally {
            connectionLock.unlock();
        }
        resend.forEach(this::sendHeldCancel);
    }

    /**
     * A statement of the session may have a result to read from now on. Called on the thread that executes it, before its
     * driver call: a call past the statement layer that waits in the driver for the end of the execute would otherwise come
     * between the execute and the first row. {@link #resultClosed} follows if the statement has no result. Ends with
     * {@link #resultClosed} of the same statement, when the session closes ({@link #sessionResultsClosed}) or when the
     * connection does.
     */
    public void resultOpened(@NotNull Object stmt, @NotNull DBCSession session, @NotNull JDBCResultReading reading) {
        connectionLock.lock();
        try {
            openResults.removeIf(result -> result.statement == stmt);
            if (reading != JDBCResultReading.RECEIVED && connection != null) {
                OpenResult opened = new OpenResult(stmt, session, reading);
                // One read together with the call that gave the result
                metadataCalls.stream().filter(call -> call.statement == stmt).forEach(call -> opened.firstAwaited = call.firstAwaited);
                openResults.add(opened);
                while (reading == JDBCResultReading.EXCLUSIVE && !directCalls.isEmpty()) {
                    // The driver would make the statement wait for that call too
                    connectionFree.awaitUninterruptibly();
                }
            }
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * The session calls a method of {@link java.sql.DatabaseMetaData} that gives a result. The driver may run several statements
     * inside it. {@link #metadataCallEnded} follows, after {@link #resultOpened} if there is a result.
     * <p>
     * It waits for a statement of another session that the database may refuse because of these ({@link #awaitAppReads}): the
     * driver would make the call wait too, but only once that statement has reached the database.
     *
     * @param stmt what stands for the statement of the result
     */
    public void metadataCallStarted(@NotNull Object stmt, @NotNull DBCSession session) {
        connectionLock.lock();
        try {
            while (executingStatements.stream().anyMatch(executing -> executing.session() != session
                && executing.thread() != Thread.currentThread() && !(executing.statement() instanceof ConnectionHold)
                && isRefusedDuringRead(executing.statement()))
            ) {
                connectionFree.awaitUninterruptibly();
            }
            metadataCalls.add(new OpenResult(stmt, session, JDBCResultReading.SHARED));
        } finally {
            connectionLock.unlock();
        }
    }

    public void metadataCallEnded(@NotNull Object stmt) {
        connectionLock.lock();
        try {
            metadataCalls.removeIf(call -> call.statement == stmt);
            connectionFree.signalAll();
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * The statement's result or the statement is about to be closed. No more rows are read, so it no longer holds the cancels
     * of other sessions: the driver's close may wait for the very call that such a cancel is to stop (SQLite). An exclusive
     * read keeps holding them, its close still receives the rest of the rows.
     */
    public void resultClosing(@NotNull Object stmt) {
        List<HeldCancel> resend;
        connectionLock.lock();
        try {
            boolean ending = false;
            for (OpenResult result : openResults) {
                if (result.statement == stmt && !result.stopped && result.reading != JDBCResultReading.EXCLUSIVE) {
                    result.stopped = true;
                    ending = true;
                }
            }
            resend = ending ? takeSendableCancels() : List.of();
        } finally {
            connectionLock.unlock();
        }
        resend.forEach(this::sendHeldCancel);
    }

    /**
     * The statement's result is closed or failed, or the statement is closed or has no more results.
     */
    public void resultClosed(@NotNull Object stmt) {
        endOpenResults(result -> result.statement == stmt);
    }

    /**
     * The session closes: a statement that it leaves open has nothing to read any more.
     */
    public void sessionResultsClosed(@NotNull DBCSession session) {
        endOpenResults(result -> result.session == session);
    }

    private void endOpenResults(@NotNull Predicate<OpenResult> ended) {
        List<HeldCancel> resend;
        boolean probe = false;
        connectionLock.lock();
        try {
            if (!openResults.removeIf(ended)) {
                return;
            }
            connectionFree.signalAll();
            resend = takeSendableCancels();
            if (probeSkipped && openResults.stream().noneMatch(JDBCExecutionContext::isEndedByProbe)) {
                probeSkipped = false;
                probe = true;
            }
        } finally {
            connectionLock.unlock();
        }
        if (probe) {
            AbstractJob job = new AbstractJob("Check the transaction of " + getContextName()) {
                @NotNull
                @Override
                protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                    QMUtils.refreshTransactionState(JDBCExecutionContext.this);
                    return Status.OK_STATUS;
                }
            };
            job.setSystem(true);
            job.setUser(false);
            job.schedule();
        }
        resend.forEach(this::sendHeldCancel);
    }

    // Called holding connectionLock
    @NotNull
    private List<HeldCancel> takeSendableCancels() {
        List<HeldCancel> sendable = new ArrayList<>();
        heldCancels.removeIf(held -> {
            if (!held.pending().getAsBoolean()) {
                return true;
            }
            if (isToBeHeld(held)) {
                return false;
            }
            sendable.add(held);
            return true;
        });
        cancelHeld = !heldCancels.isEmpty();
        return sendable;
    }

    @Override
    public boolean isCancelHeld() {
        return cancelHeld;
    }

    // In a job: the driver's cancel may take seconds, and this thread belongs to another session
    private void sendHeldCancel(@NotNull HeldCancel held) {
        AbstractJob job = new AbstractJob("Send held cancel") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    if (!sendOrHold(held) && held.pending().getAsBoolean() && connection != null) {
                        // The session that read is in its next driver call, which the cancel must not reach
                        schedule(HELD_CANCEL_RETRY_MS);
                    }
                } catch (DBException e) {
                    log.debug("Held cancel failed: " + e.getMessage());
                    if (held.errorHandler() != null && held.pending().getAsBoolean()) {
                        held.errorHandler().accept(e);
                    }
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setUser(false);
        job.schedule();
    }

    /**
     * Asks again until the held cancel can go. For a read that only keeps the cancel while the canceled call waits for it:
     * nothing tells when that call gets the connection.
     */
    private void watchHeldCancel(@NotNull HeldCancel held) {
        AbstractJob job = new AbstractJob("Watch held cancel") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                connectionLock.lock();
                try {
                    if (!heldCancels.contains(held)) {
                        return Status.OK_STATUS;
                    }
                    if (held.pending().getAsBoolean() && isToBeHeld(held)) {
                        schedule(HELD_CANCEL_RETRY_MS);
                        return Status.OK_STATUS;
                    }
                    heldCancels.remove(held);
                    cancelHeld = !heldCancels.isEmpty();
                } finally {
                    connectionLock.unlock();
                }
                sendHeldCancel(held);
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setUser(false);
        job.schedule(HELD_CANCEL_RETRY_MS);
    }

    // The connection closes: ends the waits, whose statements then do not run. The reads end too, so the cancels they hold are
    // sent: a statement that never ends by itself would go on after the driver's close (SQLite)
    private void endWaits() {
        List<HeldCancel> resend;
        connectionLock.lock();
        try {
            openResults.forEach(result -> result.stopped = true);
            resend = takeSendableCancels();
            for (Waiter waiter : waiters) {
                waiter.disconnected = true;
            }
            connectionFree.signalAll();
        } finally {
            connectionLock.unlock();
        }
        resend.forEach(this::sendHeldCancel);
    }

    // The connection is closed: its results are gone, whether their readers close them or not
    private void forgetOpenResults() {
        connectionLock.lock();
        try {
            openResults.clear();
            heldCancels.clear();
            cancelHeld = false;
            probeSkipped = false;
            connectionFree.signalAll();
        } finally {
            connectionLock.unlock();
        }
    }

    // Another session has a result that a cancel sent to the connection now may stop. A read that is to stop too does not
    // count: two canceled sessions would wait for each other. Called holding connectionLock
    private boolean isReadByOther(@NotNull DBCSession session, @Nullable Thread thread) {
        for (OpenResult result : openResults) {
            if (result.session == session || result.thread == thread || result.stopped) {
                continue;
            }
            boolean reached = switch (result.reading) {
                case ENDED_BY_CANCEL, EXCLUSIVE -> true;
                case SHARED -> thread != null && isWaitingFor(thread, result.thread);
                case RECEIVED, RECEIVED_BY_NEXT -> false;
            };
            if (reached) {
                return true;
            }
        }
        return false;
    }

    // Another session's result that the driver may be receiving inside this session's call
    private boolean isReceivedByCallOf(@NotNull DBCSession session) {
        for (OpenResult result : openResults) {
            if (result.reading == JDBCResultReading.RECEIVED_BY_NEXT && !result.received && result.session != session) {
                return true;
            }
        }
        return false;
    }

    /**
     * Sends a cancel ({@link #sendCancel}), or holds it while another session has a result that the driver's cancel may stop
     * ({@link JDBCResultReading}): it is sent when no such read is left, and dropped if its call has ended by then.
     * {@link #cancelWaiting} comes first.
     *
     * @param thread  the thread of the call to cancel: a read of that thread is part of the same work and does not count
     * @param pending whether the call that the cancel was asked for still runs
     * @param target  whether the cancel would reach that call now
     * @return whether the cancel was sent or is held
     */
    public boolean cancelCall(
        @NotNull DBCSession session,
        @Nullable Thread thread,
        @NotNull BooleanSupplier pending,
        @NotNull BooleanSupplier target,
        @NotNull CancelSender sender
    ) throws DBException {
        return sendOrHold(new HeldCancel(session, thread, pending, target, sender, BlockCanceler.getLateErrorHandler()));
    }

    private boolean sendOrHold(@NotNull HeldCancel cancel) throws DBException {
        // Decided under the gate, so nothing starts between the answer and the cancel
        boolean[] held = new boolean[1];
        boolean sent = sendCancel(
            () -> {
                if (!cancel.pending().getAsBoolean()) {
                    return false;
                }
                held[0] = holdCancel(cancel);
                return !held[0] && cancel.target().getAsBoolean();
            },
            cancel.sender());
        if (held[0]) {
            watchHeldCancel(cancel);
        }
        return sent || held[0];
    }

    private boolean holdCancel(@NotNull HeldCancel cancel) {
        connectionLock.lock();
        try {
            heldCancels.removeIf(held -> held.session() == cancel.session() || !held.pending().getAsBoolean());
            if (isReceivedByCallOf(cancel.session())) {
                cancelUndelivered(cancel.thread());
            }
            if (!isToBeHeld(cancel)) {
                return false;
            }
            heldCancels.add(cancel);
            cancelUndelivered(cancel.thread());
        } finally {
            cancelHeld = !heldCancels.isEmpty();
            connectionLock.unlock();
        }
        log.debug("Another session reads a result or the transaction is being checked on the connection; cancel held until it ends");
        return true;
    }

    /**
     * Cancels the waits of a session in {@link #statementExecuteStarted} and {@link #awaitConnection}: the waiting calls throw
     * and their statements never reach the driver. Nothing is sent to the driver, so the other session's running statement
     * is not touched.
     * <p>
     * The first step of every cancel of a session. Its reads are to end now, so they no longer hold the cancels of other
     * sessions, which are sent: else two canceled sessions would wait for each other.
     *
     * @return whether the session was waiting
     */
    public boolean cancelWaiting(@NotNull DBCSession session) {
        List<HeldCancel> resend = List.of();
        connectionLock.lock();
        try {
            boolean stopped = false;
            for (OpenResult result : openResults) {
                if (result.session == session && !result.stopped) {
                    result.stopped = true;
                    stopped = true;
                }
            }
            if (stopped) {
                resend = takeSendableCancels();
            }
            boolean found = false;
            for (Waiter waiter : waiters) {
                if (waiter.session == session) {
                    waiter.canceled = true;
                    cancelUndelivered(waiter.thread);
                    found = true;
                }
            }
            if (found) {
                connectionFree.signalAll();
            }
            return found;
        } finally {
            connectionLock.unlock();
            resend.forEach(this::sendHeldCancel);
        }
    }

    /**
     * A raw JDBC statement of the Chromite Agent ({@link #statementExecuteStarted}) left its driver execute call and its
     * results were read; sessions waiting for the connection check again. If the statement ended the transaction
     * ({@link #readEndedTransaction}), the end is recorded for the statement's session; where the driver begins the next
     * transaction itself ({@link JDBCTransactionRestore}, SQLite), a transaction was begun again first. The agent's
     * statements are not recorded, so there is no statement record that the end must follow.
     *
     * @param query the statement's text, or null when the caller does not know it (then the end, if any, is recorded as
     *              rolled back: it is not known to have committed)
     * @param error the statement's error, or null when it succeeded or is not known
     * @return how the statement ended the transaction, else null
     */
    @Nullable
    public JDBCTransactionRestore.End statementExecuteEnded(
        @NotNull Object stmt,
        @Nullable String query,
        @Nullable Throwable error
    ) {
        DBCSession session = null;
        for (ExecutingStatement e : executingStatements) {
            if (e.statement() == stmt) {
                session = e.session();
                break;
            }
        }
        JDBCTransactionRestore.End end = null;
        Connection dbCon = this.connection;
        Boolean reportedBefore = modeBeforeCall.get(Thread.currentThread());
        if (dbCon != null && error != null && reportedBefore != null) {
            // The error reported no mode, and the agent's next question or its own switch would hide who set it
            refreshReportedMode(dbCon);
        }
        noticeReportedMode(reportedBefore);
        if (dbCon != null && isOtherModeReported()) {
            // No close of the statement layer follows the server (followServerCommitMode)
            readServerCommitMode(dbCon);
        }
        if (session != null) {
            end = readEndedTransaction(stmt, query, error);
            if (end != null) {
                recordTransactionEnd(session, session.isLoggingEnabled(), end == JDBCTransactionRestore.End.COMMITTED);
            }
        }
        removeExecutingStatement(stmt);
        return end;
    }

    /**
     * A statement of the statement layer left its driver execute call; sessions waiting for the connection check again.
     * Before that, while no other session's statement can run on the connection, a transaction that the statement ended
     * where the driver begins the next one itself ({@link JDBCTransactionRestore}, SQLite) is begun again. The caller
     * records that end after it recorded the statement ({@link #transactionEndedAtStatement}): recorded before it, the
     * statement would count in the new transaction.
     * <p>
     * An end the statement certainly made on another database that can't be asked ({@link #readEndedTransaction}) is kept
     * for the session instead: the query window tells the manager right after such a statement
     * ({@link #transactionEndedByStatement}), which then commits or rolls back as before and records the end. Where no
     * one tells (the SQL script task), the end is recorded when the session runs its next statement or closes
     * ({@link #abortedEndMarkExpired}), after the statement's own record.
     *
     * @return how the statement ended the transaction when it was begun again, else null
     */
    @Nullable
    public JDBCTransactionRestore.End statementExecuteEnded(
        @NotNull DBCStatement stmt,
        @Nullable String query,
        @Nullable Throwable error
    ) {
        takeTypedCommitMode(stmt, query, error);
        JDBCTransactionRestore.End end = readEndedTransaction(stmt, query, error);
        if (end != null && !(dataSource.getSQLDialect() instanceof JDBCTransactionRestore)) {
            // Before another session may take the connection (statementExecuteStarted drops it then)
            pendingEnd = new PendingEnd(stmt.getSession(), end == JDBCTransactionRestore.End.COMMITTED);
            end = null;
        }
        removeExecutingStatement(stmt);
        return end;
    }

    /**
     * Records the end of a transaction that the session's statement ended and that its end began again
     * ({@link #statementExecuteEnded(DBCStatement, String, Throwable)}). The query window tells the manager after a
     * COMMIT or ROLLBACK statement that the statement ended the transaction ({@link #transactionEndedByStatement}); that
     * finds the end recorded and sends nothing.
     *
     * @param logged whether the statement is recorded in the query manager
     */
    public void transactionEndedAtStatement(@NotNull DBCSession session, boolean commit, boolean logged) {
        recordTransactionEnd(session, logged, commit);
        restoredEndSession = session;
    }

    private void recordTransactionEnd(@NotNull DBCSession session, boolean logged, boolean commit) {
        if (logged) {
            if (commit) {
                QMUtils.getDefaultHandler().handleTransactionCommit(this);
            } else {
                QMUtils.getDefaultHandler().handleTransactionRollback(this, null);
            }
        } else {
            QMUtils.handleUnloggedTransactionEnd(this, commit, null);
        }
        log.debug("A statement of " + session.getTaskTitle() + " ended the transaction (" + (commit ? "committed" : "rolled back")
            + ")");
    }

    /**
     * Whether a statement that left its driver execute call ended the session's transaction, read from the text the driver
     * was given ({@link SQLTransactionEnds}, the same for every path that sends one). A database that can be asked
     * ({@link JDBCTransactionProbe}) is asked by the record's own rules instead, and is not read here.
     * <ul>
     *     <li>Where the driver begins the next transaction itself ({@link JDBCTransactionRestore}, SQLite), the dialect
     *     checks after every statement that may have ended it, a failed one or one whose text is not known included, and
     *     begins a transaction again: the database tells whether one was there.</li>
     *     <li>Elsewhere nothing is asked, and only an end that is certain counts: a text of one COMMIT or ROLLBACK statement
     *     (as the query window classifies it) that succeeded on a connection in manual commit. A failed statement, a text of
     *     several statements, a procedure call, a savepoint or a word the classification does not read as an end is not
     *     known to have ended the transaction, and the record stays open, which keeps the user asked.</li>
     * </ul>
     */
    @Nullable
    private JDBCTransactionRestore.End readEndedTransaction(
        @NotNull Object stmt,
        @Nullable String query,
        @Nullable Throwable error
    ) {
        SQLDialect dialect = dataSource.getSQLDialect();
        if (dialect instanceof JDBCTransactionProbe) {
            return null;
        }
        Connection dbCon = this.connection;
        if (dbCon == null) {
            return null;
        }
        try {
            if (dialect instanceof JDBCTransactionRestore restore) {
                SQLTransactionEnds.Reading reading = query == null ? null : SQLTransactionEnds.read(dataSource, query);
                if (reading != null && error == null && !reading.mayEnd()) {
                    return null;
                }
                if (dbCon.getAutoCommit()) {
                    // A transaction the user began (BEGIN): some errors make the database roll it back. A COMMIT or
                    // ROLLBACK that succeeded is read from its text by the record
                    return error != null && QMUtils.getTransactionState(this).isOpen() && !restore.isTransactionOpen(dataSource, dbCon)
                        ? JDBCTransactionRestore.End.ROLLED_BACK : null;
                }
                return restore.restoreTransaction(dataSource, dbCon, reading != null && error == null && reading.onlyCommits());
            }
            manualCommitChecked(dbCon, stmt, query, error);
            if (query == null || error != null) {
                return null;
            }
            Boolean commit = SQLTransactionEnds.read(dataSource, query).certainCommit();
            if (commit == null || !driverManualCommit) {
                return null;
            }
            return commit ? JDBCTransactionRestore.End.COMMITTED : JDBCTransactionRestore.End.ROLLED_BACK;
        } catch (Throwable e) {
            log.debug("Can't check whether a statement ended the transaction: " + e.getMessage());
            return null;
        }
    }

    /**
     * After a text that may set the commit mode: when the driver's commit mode is another one than before it
     * ({@code SET autocommit = 0}), the context takes the driver's mode, so that the window shows what the session really
     * does. The app never pushes its own mode onto the session here: the text is the user's choice. A failed text counts too,
     * a statement of it may have switched the mode before the error. Reading the driver's mode is no request to the server.
     * <p>
     * Compared with the driver's mode before the text, not with the context's: H2 is in manual commit inside a transaction
     * that a typed BEGIN began, and a session may have switched the driver alone for its own work
     * ({@link #switchDriverCommitMode}).
     * <p>
     * Called while the statement still counts as executing, so no other session's statement runs in between: by the statement
     * layer, and by the Chromite Agent for its raw statements in the session it shares with the query windows only. In its own
     * sessions the agent switches the driver without this context.
     *
     * @return the driver's new mode (true for auto-commit), or null when the text did not change it
     */
    @Nullable
    public Boolean takeTypedCommitMode(@NotNull Object stmt, @Nullable String query, @Nullable Throwable error) {
        if (setsCommitMode(query)) {
            commitModeTyped = true;
        }
        ModeBefore before = modeBefore;
        Connection dbCon = this.connection;
        noticeReportedMode(modeBeforeCall.get(Thread.currentThread()));
        if (dbCon != null && !(stmt instanceof DBCStatement) && isOtherModeReported()) {
            // No statement of the statement layer, whose close would follow the server (followServerCommitMode)
            modeBefore = null;
            readServerCommitMode(dbCon);
            return autoCommit;
        }
        if (before == null || before.statement() != stmt) {
            return null;
        }
        modeBefore = null;
        Boolean driverMode = dbCon != null && maySetAutoCommit(query) ? readDriverMode(dbCon) : null;
        if (driverMode == null || driverMode == before.autoCommit()) {
            return null;
        }
        driverManualCommit = !driverMode;
        if (!driverMode.equals(autoCommit)) {
            commitModeSwitched(dbCon, driverMode);
        } else if (driverMode && error == null) {
            // It ended the transaction that a typed BEGIN began in auto-commit (H2)
            recordTransactionEnd(before.session(), before.session().isLoggingEnabled(), true);
        }
        return driverMode;
    }

    @Override
    public boolean isManualCommitTyped() {
        return commitModeTyped && Boolean.FALSE.equals(autoCommit);
    }

    // In the code of the text: the words in a comment or a string set nothing
    private boolean setsCommitMode(@Nullable String query) {
        if (query == null || !hasCommitModeWords(query)) {
            return false;
        }
        String text = SQLUtils.getExecutedText(dataSource.getSQLDialect(), query);
        StringBuilder code = new StringBuilder(text);
        SQLSyntaxManager syntaxManager = SQLReadOnlyCheck.createSyntaxManager(dataSource);
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules(dataSource, true);
        SQLPartitionScanner scanner = new SQLPartitionScanner(dataSource, syntaxManager.getDialect(), ruleManager);
        scanner.setRange(new Document(text), 0, text.length());
        for (IToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            if (token.getData() instanceof String type && NOT_CODE.contains(type)) {
                int start = scanner.getTokenOffset();
                int end = start + scanner.getTokenLength();
                code.replace(start, end, " ".repeat(end - start)); //$NON-NLS-1$
            }
        }
        return hasCommitModeWords(code.toString());
    }

    private boolean hasCommitModeWords(@NotNull String text) {
        return maySetAutoCommit(text) || dataSource.getSQLDialect() instanceof JDBCTransactionProbe probe && probe.maySetCommitMode(text);
    }

    private static boolean maySetAutoCommit(@Nullable String query) {
        return query != null && SET_AUTO_COMMIT.matcher(query).find();
    }

    /**
     * Looks at the driver's mode after a statement. When it left manual commit and the statement ended the transaction
     * (a COMMIT or ROLLBACK in its text, an error, or a text that is not known), manual commit is taken back, now or, while a
     * result is still open, before the next statement ({@link #statementExecuteStarted}).
     */
    private void manualCommitChecked(
        @NotNull Connection dbCon,
        @NotNull Object stmt,
        @Nullable String query,
        @Nullable Throwable error
    ) {
        if (!isManualCommitTaken(dbCon)) {
            return;
        }
        boolean ran;
        boolean reading;
        connectionLock.lock();
        try {
            ran = executingStatements.stream().anyMatch(executing -> executing.statement() == stmt);
            reading = !openResults.isEmpty();
        } finally {
            connectionLock.unlock();
        }
        if (!ran) {
            // The result of a metadata call, wrapped as a statement: an earlier statement took the mode
            return;
        }
        if (query != null && error == null && !SQLTransactionEnds.read(dataSource, query).mayEnd()) {
            driverManualCommit = false;
            return;
        }
        if (!reading) {
            takeManualCommitBack(dbCon);
        }
    }

    private void removeExecutingStatement(@NotNull Object stmt) {
        connectionLock.lock();
        try {
            executingStatements.removeIf(e -> e.statement() == stmt);
            connectionFree.signalAll();
        } finally {
            connectionLock.unlock();
        }
    }

    /**
     * Whether the connection serves a statement of another session that entered its execute call first. A call of the given
     * session then waits (in {@link #statementExecuteStarted}, or for the driver's connection lock in a call the app does not
     * track), and a cancel sent to the driver now would stop that other
     * statement: Oracle {@code Connection.cancel}, the PostgreSQL backend cancel and MariaDB {@code KILL QUERY} reach whatever the
     * connection runs. Without executing statements (the session's own {@code DatabaseMetaData} call or result reading) this is
     * false, so such a cancel works as before.
     */
    public boolean isServingOtherSession(@NotNull DBCSession session) {
        for (ExecutingStatement e : executingStatements) {
            // A session that works under a hold of its own thread (a save) does not wait for it: its cancel must reach the driver
            if (e.session() != session && !(e.statement() instanceof ConnectionHold && isExecuting(session, e.thread()))) {
                return true;
            }
            if (e.session() == session) {
                return false;
            }
        }
        return false;
    }

    private boolean isExecuting(@NotNull DBCSession session, @NotNull Thread thread) {
        return executingStatements.stream().anyMatch(e -> e.session() == session && e.thread() == thread);
    }

    /**
     * A tracked driver call of this context starts: a statement execute, result open, next result or close, or a transaction
     * control call.
     * Waits while a cancel is being sent ({@link #sendCancel}), at most {@link #CANCEL_GATE_TIMEOUT_MS}, then starts anyway.
     * Every call must be followed by {@link #driverCallEnded}.
     *
     * @param atStart runs while the gate is held (the statement marks itself as in its call there); null for a transaction
     *                control call, which waits until it is alone ({@link #startTransactionCall})
     */
    public void driverCallStarted(@Nullable Runnable atStart) {
        if (atStart == null) {
            startTransactionCall();
        }
        passCancelGate(() -> {
            driverCalls.merge(Thread.currentThread(), 1, Integer::sum);
            Boolean reported = getReportedMode();
            if (reported != null) {
                // The first of nested calls: the span of an Agent statement goes on around the calls inside it
                modeBeforeCall.putIfAbsent(Thread.currentThread(), reported);
            }
            if (atStart != null) {
                atStart.run();
            } else {
                transactionCallCount.incrementAndGet();
            }
        });
    }

    private void passCancelGate(@NotNull Runnable atStart) {
        // An interrupt left on the thread must not skip the wait; it is kept for the caller
        boolean interrupted = Thread.interrupted();
        boolean locked = false;
        try {
            locked = cancelGate.tryLock(CANCEL_GATE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            interrupted = true;
        }
        try {
            if (!locked) {
                log.debug("A cancel is still being sent; the driver call starts without waiting longer");
            }
            atStart.run();
        } finally {
            if (locked) {
                cancelGate.unlock();
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * A tracked driver call of this context ended.
     */
    public void driverCallEnded() {
        noticeReportedMode(modeBeforeCall.remove(Thread.currentThread()));
        driverCalls.computeIfPresent(Thread.currentThread(), (thread, count) -> count > 1 ? count - 1 : null);
        if (transactionCalls.contains(Thread.currentThread())) {
            endTransactionCall();
        }
        if (waitingDirectCalls > 0) {
            connectionLock.lock();
            try {
                connectionFree.signalAll();
            } finally {
                connectionLock.unlock();
            }
        }
    }

    /**
     * Whether a tracked driver call of any session runs on this connection.
     */
    public boolean hasDriverCallsInProgress() {
        return !driverCalls.isEmpty();
    }

    /**
     * Sends a cancel to the driver if its target still holds, and starts no tracked driver call of this context until the
     * driver's cancel returned. A cancel reaches whatever the connection runs when it arrives (MariaDB
     * {@code KILL QUERY} and PostgreSQL {@code cancelQuery} arrive 0.1 s or more later over a second connection, and return
     * once the server took them), so the next call must not start while the cancel is on its way.
     *
     * @param target checked under the gate: the call the cancel was asked for is still in progress
     * @return false if not sent (the target ended, or another cancel held the gate longer than {@link #CANCEL_GATE_TIMEOUT_MS})
     */
    public boolean sendCancel(@NotNull BooleanSupplier target, @NotNull CancelSender sender) throws DBException {
        boolean locked;
        try {
            locked = cancelGate.tryLock(CANCEL_GATE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (!locked) {
            return false;
        }
        try {
            if (!target.getAsBoolean()) {
                return false;
            }
            sender.send();
            return true;
        } finally {
            cancelGate.unlock();
        }
    }

    /**
     * The driver's cancel, sent by {@link #sendCancel}.
     */
    @FunctionalInterface
    public interface CancelSender {
        void send() throws DBException;
    }

    ///////////////////////
    /// Statement locks

    private interface StatementLock {
        void lock(@NotNull Object owner);
        void unlock(@NotNull Object owner);
        void close();
    }

    private static class NoOpLock implements StatementLock {
        private static final NoOpLock INSTANCE = new NoOpLock();
        @Override
        public void lock(@NotNull Object owner) {
            // no-op
        }
        @Override
        public void unlock(@NotNull Object owner) {
            // no-op
        }
        @Override
        public void close() {
            // no-op
        }
    }

    // Used for non-thread-safe drivers
    // All statements and their result sets are executed/fetched consequently
    private static class SingleThreadLock implements StatementLock {
        private final ReentrantLock lock = new ReentrantLock(true);
        private final Map<Long, LockInfo> traces = new ConcurrentHashMap<>();
        private volatile boolean closed = false;

        public void lock(@NotNull Object owner) {
            if (closed) {
                throw new IllegalStateException("Lock already closed");
            }

            long identity = getIdentity(owner);

            if (lock.isHeldByCurrentThread() && traces.containsKey(identity)) {
                traces.put(identity, new LockInfo(Thread.currentThread()));
                return;
            }

            try {
                lock.lockInterruptibly();
                if (closed) {
                    lock.unlock();
                    throw new IllegalStateException("Lock was closed while waiting for lock");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(
                    "Thread " + Thread.currentThread().getName() + " was interrupted while waiting for lock", e
                );
            }
            traces.put(identity, new LockInfo(Thread.currentThread()));
        }

        public void unlock(@NotNull Object owner) {
            long identity = getIdentity(owner);

            if (!traces.containsKey(identity)) {
                return;
            }

            if (lock.isHeldByCurrentThread()) {
                traces.remove(identity);
                lock.unlock();
            } else {
                if (traces.containsKey(identity)) {
                    throw new IllegalMonitorStateException(
                        "unlock() called from thread " + Thread.currentThread().getName() +
                            " but owner " + owner + " belongs to another thread"
                    );
                }
            }
        }

        private static long getIdentity(Object owner) {
            return  ((long) System.identityHashCode(owner) << 32)
                | (System.identityHashCode(Thread.currentThread()) & 0xffffffffL);
        }

        public void close() {
            closed = true;
        }

        private static class LockInfo {
            final StackTraceElement[] trace;
            final Thread thread;
            final long timestamp;

            LockInfo(Thread thread) {
                this.thread = thread;
                this.trace = thread.getStackTrace();
                this.timestamp = System.currentTimeMillis();
            }
        }


    }


}
