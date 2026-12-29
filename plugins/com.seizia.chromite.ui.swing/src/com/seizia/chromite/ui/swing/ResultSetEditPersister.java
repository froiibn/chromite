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

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeConstraint;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.data.DBDPseudoAttribute;
import com.seizia.chromite.model.data.DBDPseudoAttributeContainer;
import com.seizia.chromite.model.data.DBDPseudoAttributeType;
import com.seizia.chromite.model.data.DBDRowIdentifier;
import com.seizia.chromite.model.data.DBDValue;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.resultset.DBDDataStatementInfo;
import com.seizia.chromite.model.data.resultset.DBDResultSetDataUpdater;
import com.seizia.chromite.model.data.resultset.DataUpdaterJob;
import com.seizia.chromite.model.data.resultset.ResultSetSaveSettings;
import com.seizia.chromite.model.data.resultset.StoredRowKey;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.SessionStatementGuard;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.RowDataReceiver;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLUndoRefusedException;
import com.seizia.chromite.model.sql.exec.SQLUndoRowChanges;
import com.seizia.chromite.model.sql.exec.SQLUndoScript;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSDocumentContainer;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSManipulationType;
import com.seizia.chromite.runtime.jobs.DataSourceJob;
import com.seizia.chromite.runtime.jobs.IdleTransactionMonitor;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * 결과 표의 바뀐 내용을 DB에 저장한다. 모델 계층의 저장 엔진 {@link DBDResultSetDataUpdater}를 상속한다.
 *
 * 설계:
 * <ul>
 *     <li>INSERT/UPDATE/DELETE는 직접 만들지 않는다. 엔진이 테이블의 {@link DBSDataManipulator}({@code insertData}, {@code updateData},
 *     {@code deleteData})로 문장을 만들고 실행한다. 이 클래스는 SWT {@code ResultSetPersister}처럼 행 목록, 바뀐 셀, 문장 정보,
 *     생성된 키 수신, 실행 원본만 채운다(SWT 클래스는 {@code ResultSetViewer}와 SWT 대화상자에 묶여 있어 쓰지 않았다, swing-frontend.md "결과 모델 분석").</li>
 *     <li>저장 전 검사({@link #checkEntityIdentifiers})는 SWT와 같은 규칙이다. 다만 키가 없을 때 가상 키를 정하는 대화상자는 없고 오류로 끝낸다.</li>
 *     <li>트랜잭션: 연결이 자동 커밋이면 저장하는 동안 자동 커밋을 끄고 모든 문장을 한 트랜잭션으로 실행한 뒤 커밋한다. 하나라도 실패하면 모두 롤백하고
 *     자동 커밋을 되돌린다(전부 저장되거나 하나도 저장되지 않음, 바뀐 내용은 화면에 남는다). 연결이 수동 커밋이면 SWT처럼 열린 트랜잭션 안에서 실행하고
 *     커밋은 사용자에게 맡긴다. 자동 커밋에서 사용자가 BEGIN으로 연 트랜잭션이 있어도({@link QMUtils#isAutoCommitTransactionOpen}) 수동 커밋과
 *     같이 그 트랜잭션 안에서 실행하고 자동 커밋을 끄지 않는다: 끄면 드라이버가 그 트랜잭션을 이어받아 저장의 커밋·롤백이 사용자의 트랜잭션을 끝낸다.
 *     문장이 실패하면 엔진이 저장 앞에 잡은 저장점까지만 롤백해, 그 전에 같은 트랜잭션에 있던 사용자의 작업은 남는다.
 *     저장 전 트랜잭션이 잃을 것을 쥐지 않았으면 엔진은 저장점 없이 트랜잭션 전체를 롤백해 트랜잭션을 남기지 않는다.
 *     엔진이 무엇을 되돌렸는지({@link FailedSaveRollback}: 저장의 문만, 서버가 이미 트랜잭션 전체를, 저장점이 없어 아무것도, 롤백 실패)는
 *     {@link Outcome#rollback}으로 넘겨 그리드의 알림이 고른다. 저장점이 없어 아무것도 되돌리지 않았으면 오류 전에 실행된 문의 행을
 *     {@link Outcome#executedRows}로 넘기고(문장마다 바로 적용되는 연결처럼), 그리드가 롤백 / 유지를 물은 뒤 답에 따라 받아들인다.
 *     생성된 키도 그래서 바로 넣지 않고 {@link Outcome#generatedKeys}로 넘긴다. 트랜잭션을 지원하지 않는 연결은 문장마다 바로 적용된다.
 *     취소한 저장은 실패한 저장이다: 엔진이 같은 규칙으로 되돌리고 취소 오류를 돌려준다. 엔진이 모든 문장을 실행한 뒤에 온 취소는 저장 트랜잭션이면
 *     통째로 롤백하고, 수동 커밋이면 문장을 열린 트랜잭션에 둔 채 저장된 것으로 반영하며 저장하고 커밋의 커밋만 하지 않는다({@link Outcome#commitError}).</li>
 *     <li>저장하고 커밋(SWT {@code applyAndCommitChanges}): 수동 커밋 연결에서 사용자가 고른 명령일 때만 같은 Job에서 저장 문장 뒤에 커밋한다.
 *     따로 Commit 명령을 부르지 않은 것은 저장 Job이 끝나기 전에는 Commit 명령이 "실행 중"으로 보고 아무것도 하지 않기 때문이다.
 *     커밋이 실패하면 트랜잭션이 남았다고 짐작하지 않고 같은 Job에서 DB에 묻는다({@code SwingIdleTransactionService.checkFailedCommit},
 *     쿼리 관리자의 트랜잭션 질의). 남았으면 저장 문장이 그 트랜잭션에 있으므로 행은 저장된 것으로 반영하고 커밋 오류만 따로 알린다
 *     ({@link Outcome#commitError}): 바뀐 내용으로 남기면 다시 저장할 때 같은 INSERT가 두 번 실행된다. DB가 실패한 커밋에서 트랜잭션을
 *     롤백했으면(PostgreSQL·Oracle의 지연 제약) 저장된 것이 없으므로 실행된 행을 넘기지 않아 변경이 보류로 남는다. DB가 답하지 못하면
 *     전처럼 저장된 것으로 반영하고 그리드가 알 수 없다고 알린다({@link Outcome#failedCommit}).</li>
 *     <li>INSERT: 원본 테이블 열만 넣고({@link #shouldInsertAttribute}), 생성된 키는 테이블 열 이름으로 그 열의 칸에만 넣는다. 새 행에 키 값이 없으면 열이 자동 생성으로
 *     표시되지 않았어도 생성된 키를 요청한다(SQLite {@code INTEGER} 기본 키 = rowid 별칭). 그래야 새 행을 키로 다시 읽고 이어서 고칠 수 있다.
 *     드라이버가 생성된 키 대신 새 행의 위치(Oracle ROWID, 자동 증가 열이 없는 SQLite 테이블의 rowid)를 돌려주면 그 값을 키 열에 넣지 않고,
 *     그 위치로 새 행의 빈 키 열과 자동 생성 열을 같은 연결에서 읽어 넣는다({@link KeyDataReceiver}). 키 열 이름으로 요청하지 않은 것은 모델의
 *     문장 준비 API({@code DBCSession.prepareStatement})가 생성된 키를 켜고 끄는 것만 받고, 이름으로 바꾸면 다른 DB가 돌려주는 키도 바뀌기 때문이다.</li>
 *     <li>저장 Job은 엔진의 {@link DataUpdaterJob}({@code DataSourceJob})이다. 문장 준비({@code prepareStatements})도 그 Job 안에서 해서 EDT는 기다리지 않는다.
 *     끝나면 결과를 EDT로 넘긴다({@link Outcome}).</li>
 *     <li>저장 뒤 새로 고침: SWT 기본 설정({@code resultset.edit.refreshAfterUpdate} = 켬)처럼 추가·수정한 행만 키로 다시 읽는다({@link #refreshRows}).
 *     원래 쿼리를 키 조건으로 걸러 다시 실행하므로({@code SQLQueryDataContainer.readData}) 열 구성이 같다. 스크립트 전체를 다시 실행하지 않는 것은
 *     스크립트에 다른 문장(DML 포함)이 있을 수 있고, 다른 결과 표와 화면 위치를 그대로 두기 위해서다. 정렬·필터처럼 다시 읽을 수 있는 결과
 *     ({@link ResultSetSource#getRequeryBlocker})만 다시 읽는다: 배치 결과는 그 결과를 만든 SELECT로 읽고, 그 문장을 정하지 못한 결과나
 *     SELECT가 아닌 쿼리(프로시저 호출 등)의 결과는 다시 읽지 않고 입력한 값을 그대로 둔다.
 *     다시 읽기는 사용자의 쿼리에 키 조건을 더한 것이라 사용자 문장({@code USER_FILTERED})으로 실행한다. 수동 커밋에서 저장하고 커밋한 뒤에는
 *     이 읽기가 새 트랜잭션을 열어 표를 쥐므로(PostgreSQL 잠금, MariaDB 읽기 뷰·메타데이터 잠금), 쿼리 관리자의 트랜잭션 추적이 읽기가 끝날 때
 *     DB에 다시 묻게 하기 위해서다. 커밋 앞에서 읽지 않은 것은 그 읽기가 실패하거나 취소되면 PostgreSQL 트랜잭션이 중단되어 커밋할 저장이
 *     사라지기 때문이다(docs/chromite/swing-grid-editing.md "저장 뒤 다시 읽기와 트랜잭션 상태").</li>
 *     <li>저장 전 미리 보기 스크립트({@link #createScriptJob}): 엔진의 스크립트 생성 모드로 저장과 같은 문장을 만든다(SWT
 *     {@code ResultSetViewer.generateChangesScript}). 저장 Job은 문장을 다시 준비하므로({@code prepareStatements}가 이전 문장과
 *     동작을 지움) 같은 객체로 미리 보기와 저장을 차례로 해도 미리 보기 문장의 상태가 저장에 남지 않는다(자식 행 계획만 아래처럼 일부러 다시 쓴다).</li>
 *     <li>자식 행과 함께 지우기(SWT 저장 미리 보기의 "Delete cascade"): 미리 보기와 저장이 같은 저장 설정({@link #setDeleteChildRows})을 쓴다.
 *     기본은 끄며 미리 보기에서만 켠다. 자식 행의 계획과 문장은 모델 엔진이 만들고({@code DeleteCascadePlanner}), 엔진은 미리 보기에서 읽은
 *     자식 행을 이 객체의 저장에서 다시 쓴다. 자식 행 문장은 결과 행의 것이 아니므로({@code isCascade}) 그 문장만 실행되고 결과 행의 문장이
 *     실패했으면 결과 행은 저장된 것으로 받지 않는다. 지운 행 수에는 자식 행도 든다.</li>
 *     <li>되돌리기 스크립트({@link #setUndoScript}): 저장 확인에서 켰을 때만 {@link SQLUndoRowChanges}로 만든다. 만들 수 있는지는 미리 보기 Job과
 *     저장 Job이 문장을 준비한 뒤에 각각 확인한다: 그사이에 트랜잭션이 열렸을 수 있다. 스크립트를 쓰지 못하면 저장도 실패한다. 스크립트 없이 저장하는 것은
 *     사용자가 확인란을 끄고 고른다. 파일은 저장이 모두 롤백된 것이 확실할 때만 지운다({@link SaveJob#finishUndoScript}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 G단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — G단계")
 * - 2026-11-07 저장 전 미리 보기 스크립트와 바뀐 행 수 (docs/chromite/swing-frontend.md "저장 전 스크립트 미리 보기")
 * - 2026-11-08 저장하고 커밋(수동 커밋 연결), 커밋 오류를 저장 오류와 따로 넘김 (docs/chromite/swing-grid-editing.md "저장하고 커밋")
 * - 2026-11-08 저장 뒤 다시 읽은 행의 배열·구조체 값을 놓아 주지 않음: 그리드가 다시 고칠 수 있게 (docs/chromite/swing-value-editors.md)
 * - 2026-11-08 가상(계산) 열이 있는 결과의 저장 뒤 다시 읽기: 결과 집합의 열만 맞춰 읽고 가상 열은 다시 계산한다. 전에는 열 수가 달라
 *   다시 읽기를 건너뛰었다 (docs/chromite/swing-saved-filters-virtual-columns.md)
 * - 2026-11-08 저장 뒤 다시 읽기를 다시 읽을 수 있는 결과로 한정: 전에는 결과의 쿼리를 검사 없이 키 조건으로 다시 실행했다
 *   (docs/chromite/sql-batch-reread.md)
 * - 2026-12-06 Oracle 새 행: 드라이버가 생성된 키로 준 ROWID를 키 열에 넣어 다시 읽기가 ORA-00904로 실패했다. ROWID 형식의 생성된 키는
 *   행 위치로 보고, 그 위치로 DB가 정한 키 값을 읽어 넣는다 (docs/chromite/swing-grid-editing.md "새 행의 생성된 키와 행 위치")
 * - 2026-12-06 수동 커밋의 실패한 저장이 무엇을 되돌렸는지 {@link Outcome#rollback}으로 넘김. "엔진이 저장점까지 롤백"한다던 설명을 고침:
 *   전에는 저장점이 없어 열린 트랜잭션 전체를 롤백했다. 저장 전 잃을 것이 없던 트랜잭션은 통째로 롤백함(검토 반영)
 *   (앱 변경 290, docs/chromite/swing-grid-editing.md "실패한 저장의 롤백")
 * - 2026-12-07 저장점이 없어 엔진이 아무것도 되돌리지 않은 실패({@link FailedSaveRollback#KEPT})는 오류 전에 실행된 행과 생성된 키를
 *   넘기고 받아들이기는 그리드의 롤백 / 유지 답에 맡김. 생성된 키를 넣는 일을 {@link Outcome#generatedKeys}로 옮김(앱 변경 293,
 *   docs/chromite/swing-grid-editing.md "실패한 저장의 롤백")
 * - 2026-12-07 저장 뒤 다시 읽기를 내부 작업(UTIL)에서 사용자 문장(USER_FILTERED)으로: 저장하고 커밋한 뒤 그 읽기가 연 트랜잭션을
 *   아무도 DB에 묻지 않아, DB는 표를 쥐고 있는데 앱은 트랜잭션 없음으로 보였다
 *   (앱 변경 292, docs/chromite/swing-grid-editing.md "저장 뒤 다시 읽기와 트랜잭션 상태")
 * - 2026-12-07 취소한 저장: 엔진이 실패한 저장처럼 되돌리므로 저장 Job이 취소를 오류로 바꾸던 일을 저장 트랜잭션에만 남김. 전에는 수동 커밋에서
 *   실행된 문이 열린 트랜잭션에 남았는데 "이번 저장의 문만 롤백"이라 알리고 모든 변경을 보류로 남겼다. 엔진이 끝난 뒤의 취소는 저장하고 커밋의
 *   커밋만 하지 않음. 미리 보기 스크립트 Job의 같은 변환은 엔진이 하므로 지움 (앱 변경 295, docs/chromite/swing-grid-editing.md "실패한 저장의 롤백")
 * - 2026-12-07 저장하고 커밋의 커밋이 실패하면 DB에 트랜잭션이 남았는지 묻고({@link Outcome#failedCommit}) DB가 롤백했으면 실행된 행을
 *   넘기지 않음. 전에는 늘 열린 트랜잭션에 남았다고 보고 행을 저장된 것으로 넘겼다 (앱 변경 300, docs/chromite/swing-grid-editing.md
 *   "커밋이 실패한 저장하고 커밋")
 * - 2026-12-19 자식 행과 함께 지우기: 미리 보기와 저장이 같은 저장 설정을 쓰고, 미리 보기 Job이 테이블을 참조하는 외래 키가 있는지 알림
 *   ({@link #hasChildReferences}). 자식 행 문장은 결과 행을 저장된 것으로 만들지 않음 (P41 결정 D26, docs/chromite/swing-grid-editing.md
 *   "자식 행과 함께 지우기")
 * - 2026-12-26 자동 커밋에서 사용자가 BEGIN으로 연 트랜잭션이 있으면 그 안에서 저장하고 끝내지 않음. 전에는 자동 커밋을 껐다 켜, 저장이 성공하면
 *   사용자의 트랜잭션이 커밋되고 실패하면 통째로 롤백되었으며 SQLite는 저장을 거절했다 (작업 751, docs/chromite/swing-grid-editing.md
 *   "자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장")
 * - 2026-12-26 저장한 행을 다시 읽다 실패해도 열린 트랜잭션이 중단되지 않게 저장점을 둠: 저장되었다고 보인 변경이 커밋에서 롤백되었다
 *   (작업 759, docs/chromite/transactions.md "앱이 보낸 문장의 실패")
 * - 2026-12-27 저장이 끝날 때까지 다른 세션의 문장을 기다리게 함. 저장이 실패하면 그 사이 사용자가 같은 세션에서 실행한
 *   문장까지 롤백했다 (작업 782, docs/chromite/transactions.md "묻고 롤백하기를 한 동작으로")
 * - 2026-12-27 저장 트랜잭션의 끝을 아는 만큼만 넘김: 커밋의 답이 오지 않음, 롤백 실패, 커밋 전에 연결이 끊김, 커밋했지만 자동 커밋을 되돌리지
 *   못함. 전에는 모두 "롤백하여 아무것도 저장하지 않음"이었고, 롤백하지 못한 트랜잭션은 자동 커밋을 되돌리면서 커밋되었다
 *   (작업 797, docs/chromite/swing-grid-editing.md "결과를 알 수 없는 저장")
 * - 2026-12-27 저장의 되돌리기 스크립트. 문장마다 바뀐 행 수와 드라이버가 돌려준 새 행의 값을 남긴다 (작업 766,
 *   docs/chromite/undo-script.md "결과 표의 저장")
 * - 2026-12-27 생성된 키를 그 값이 속한 테이블 열의 칸에만 넣음. 전에는 이름이 맞지 않는 값(결과에 없는 열의 값, 별칭을 쓴 열의 값)을 자동 생성
 *   열이나 비어 있는 키 열에 넣어, 새 행이 다른 행의 키를 갖고 다음 저장이 그 다른 행을 바꿨다. 다시 읽은 행이 여럿이면 쓰지 않음
 *   (작업 798, docs/chromite/swing-grid-editing.md "새 행의 생성된 키와 행 위치", "키가 한 행을 가리키지 않을 때")
 * - 2026-12-27 자동 커밋의 저장이 연결을 잃으면 다음 세션도 자동 커밋으로 열리고 수동 커밋으로 남았다는 글이 나오지 않음.
 *   저장이 잠시 끈 자동 커밋이 꺼진 채 남았다 (작업 802, docs/chromite/transactions.md "연결이 끊긴 세션의 커밋 방식")
 * - 2026-12-27 되돌리기 스크립트에 행이 없는 테이블을 미리 보기 Job이 알아내 저장 확인에 넘기고({@link #getUndoChildRows}), 저장한 뒤의 메시지에도 적음
 *   (작업 768)
 * - 2026-12-27 "자식 행도 삭제" 상자를 외래 키로 참조될 때만 보임. 파티션이나 상속하는 테이블만 있어도 보였다
 *   (작업 819, docs/chromite/swing-grid-editing.md "파티션과 상속하는 테이블")
 * - 2026-12-27 저장되지 않은 행과 저장되었는지 알 수 없는 행을 저장된 행과 나누어 넘김({@link Outcome#notSaved}). 그런 행이 있으면 저장하고 커밋의
 *   커밋을 하지 않는다 (작업 930, docs/chromite/swing-grid-editing.md "행을 바꾸지 못한 저장")
 * - 2026-12-28 저장한 행을 다시 읽을 때 반올림되어 보이는 키를 저장된 값으로 바꿈({@link StoredRowKey}). 똑같이 보이는 다른 행의 값이 표에
 *   들어왔다 (작업 931, docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 * - 2026-12-28 저장 뒤 다시 읽은 값의 글자를 {@link ResultSetEditModel#toDisplay}로 만듦: 형식 없는 SQLite 열의 바이트가 다른 글자로 바뀌어 보였다
 *   (작업 1014, docs/chromite/sqlite-untyped-columns.md "격자의 이진 값 칸")
 * - 2026-12-28 저장 뒤 다시 읽은 행의 가상 열을 메모리에 있는 글과 기하로도 계산 (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-28 저장하고 커밋이 중첩 BEGIN TRAN을 끝까지 커밋하고, 그런 DB에서는 트랜잭션이 끝났다고 답할 때만 커밋했다고 함. 수동 커밋에서는 한 번만
 *   커밋해, 커밋했다는 변경이 뒤의 Roll Back으로 사라졌다 (docs/chromite/transactions.md "중첩 트랜잭션의 커밋")
 * - 2026-12-28 되돌리기 스크립트를 만들 수 없어 멈춘 저장이 그렇다고 말하고, 끌 확인란의 이름을 알림. 이유만 보여 문장이 거절된 것으로 읽혔고,
 *   다시 저장해도 같은 자리에서 멈췄다 (작업 1118, docs/chromite/undo-script.md "저장의 결과와 파일")
 * - 2026-12-28 행을 읽은 뒤 테이블의 열이 바뀌었으면 저장하지 않음({@link #checkTableColumns}). 탐색기에서 테이블을 새로 고친 뒤 두 열의 이름을
 *   맞바꾸면 열려 있던 결과 표가 다른 열이나 다른 행에 썼다 (작업 1127, docs/chromite/swing-grid-editing.md "읽은 뒤 바뀐 열")
 * - 2026-12-29 새 행에 넣거나 복사한 NULL을 저장함({@link #isNullGiven}). 열의 기본값이 저장되었다 (작업 1194, 같은 문서 "새 행의 NULL")
 */
final class ResultSetEditPersister extends DBDResultSetDataUpdater<ResultSetEditPersister.StatementInfo, ResultSetEditModel.Row, ResultSetEditModel> {

    private static final Log log = Log.getLog(ResultSetEditPersister.class);

    /**
     * Result of a save, handed to the EDT.
     *
     * @param error          the first error, or null if everything was saved
     * @param executedRows   rows whose statements ran and stay applied
     * @param notSaved       rows whose statement ran but which the database does not have as sent: they stay pending
     * @param unknownRows    rows of which that is not known: they stay pending too
     * @param zeroRowChanges deletes of child rows that changed no rows
     * @param transaction    how the changes were committed
     * @param rollback       what a failed save in a transaction undid; for a save transaction only {@code FAILED} (its
     *                       statements are still in the session's transaction) or {@code NONE}
     * @param committed      Save and Commit committed the open transaction
     * @param commitError    Save and Commit ran the save's statements but the commit failed or was canceled
     * @param failedCommit   what the database said about the transaction after a failed commit: still open (the save's
     *                       statements stay in it, also after a canceled commit), rolled back (nothing was saved; no
     *                       executed rows) or unknown; {@code LOST} (also of a save transaction) when the server did not
     *                       answer: no executed rows, the changes may or may not be saved; {@code OPEN} when no commit failed
     * @param connectionLost the connection was lost before the commit was sent
     * @param manualCommit   auto-commit was switched off for the save and could not be switched on again
     * @param generatedKeys  puts the generated keys of the executed INSERTs into their rows; run in the EDT before the
     *                       executed rows are accepted as saved, and not when they are not (a failed save rolled back)
     * @param undoScript     what to tell about the undo script of the save, null when there is nothing to tell
     */
    record Outcome(
        @Nullable Throwable error,
        @NotNull List<ResultSetEditModel.Row> executedRows,
        int inserted,
        int updated,
        int deleted,
        int notSaved,
        int unknownRows,
        int zeroRowChanges,
        @NotNull TransactionMode transaction,
        @NotNull FailedSaveRollback rollback,
        boolean committed,
        @Nullable Throwable commitError,
        @NotNull SwingIdleTransactionService.FailedCommit failedCommit,
        boolean connectionLost,
        boolean manualCommit,
        @NotNull Runnable generatedKeys,
        @Nullable SqlEditorPanel.UndoOutcome undoScript
    ) {
    }

    enum TransactionMode {
        /** Auto-commit was switched off for the save and the transaction committed or rolled back. */
        SAVE_TRANSACTION,
        /** The changes are in the open transaction: manual commit mode, or one the user began with a statement in auto-commit mode. */
        OPEN_TRANSACTION,
        /** No transactions: each statement applied on its own. */
        NONE
    }

    /**
     * One statement and the row it saves. Generated key values ({@link KeyDataReceiver}) wait here until the row is
     * updated in the EDT.
     */
    static final class StatementInfo extends DBDDataStatementInfo {
        @NotNull
        final DBSManipulationType type;
        @NotNull
        final ResultSetEditModel.Row row;
        final Map<Integer, Object> updatedCells = new HashMap<>();
        // As the driver gave them, by its own column names
        final List<DBDAttributeValue> generatedValues = new ArrayList<>();

        StatementInfo(@NotNull DBSManipulationType type, @NotNull ResultSetEditModel.Row row, @NotNull DBSEntity entity) {
            super(entity);
            this.type = type;
            this.row = row;
        }
    }

    // The INSERT that asked for its generated keys, until it has run
    @Nullable
    private StatementInfo keyStatement;
    // One setting for the preview and the save that follows it: what the preview shows is what the save runs
    private final ResultSetSaveSettings settings = new ResultSetSaveSettings();
    // Set by the first script job: the deleted rows' table is referenced by foreign keys
    private volatile boolean childReferences;
    private boolean childReferencesChecked;
    private volatile boolean undoScript;
    // Why no undo script can be made, as the last script job found
    @Nullable
    private volatile String undoRefusal;
    // What the last script job found of the rows of other tables
    private volatile SQLUndoScript.ChildRows undoChildRows = SQLUndoScript.ChildRows.NONE;
    // Set while a save that makes an undo script runs
    @Nullable
    private SQLUndoRowChanges undoChanges;
    @Nullable
    private UndoScripts.File undoFile;
    @Nullable
    private SQLUndoRowChanges.Saved undoRows;

    ResultSetEditPersister(@NotNull ResultSetEditModel model) {
        super(model, model.getExecutionContext());
        collectChanges();
    }

    /**
     * Same checks as SWT {@code ResultSetPersister.checkEntityIdentifiers}: inserts and deletes need the single
     * source table, deletes and updates a complete unique key.
     */
    void checkEntityIdentifiers() throws DBException {
        if ((hasInserts() || hasDeletes()) && model.getSingleSource() == null) {
            throw new DBCException("Can't detect source entity");
        }
        if (hasDeletes()) {
            DBDRowIdentifier identifier = model.getDefaultRowIdentifier();
            if (identifier == null || identifier.isIncomplete()) {
                throw new DBCException("No unique row identifier is result set. Cannot proceed with row(s) delete.");
            } else if (!identifier.isValidIdentifier()) {
                throw new DBCException("Attributes of unique key '" +
                    DBUtils.getObjectFullName(identifier.getUniqueKey(), DBPEvaluationContext.UI) +
                    "' are missing in result set. Cannot proceed with row(s) delete.");
            }
        }
        for (ResultSetEditModel.Row row : changedRows) {
            for (Integer column : row.originalValues.keySet()) {
                DBDAttributeBinding attribute = model.getAttributes()[column];
                DBDRowIdentifier identifier = attribute.getRowIdentifier();
                if (identifier == null || identifier.isIncomplete()) {
                    throw new DBCException("Attribute " + attribute.getName() + " was changed but it hasn't associated unique key");
                } else if (!identifier.isValidIdentifier()) {
                    throw new DBCException("Can't update attribute '" + attribute.getName() + "' - attributes of key '" +
                        DBUtils.getObjectFullName(identifier.getUniqueKey(), DBPEvaluationContext.UI) + "' are missing in result set");
                }
            }
        }
    }

    /**
     * Creates the save job; the caller schedules it (or waits for it in a progress dialog, which schedules it).
     * {@code done} runs in the EDT when it is over.
     *
     * @param commit commit the open transaction after the statements (Save and Commit, manual commit mode only)
     */
    @NotNull
    DataUpdaterJob createSaveJob(boolean commit, @NotNull Consumer<Outcome> done) {
        return new SaveJob(settings, commit, done);
    }

    /**
     * Deletes the deleted rows with their child rows (rows of other tables that reference them through foreign keys, at
     * every level), in the preview and the save. Off unless the user turns it on in the preview.
     */
    void setDeleteChildRows(boolean deleteChildRows) {
        settings.setDeleteCascade(deleteChildRows);
        settings.setDeepCascade(deleteChildRows);
    }

    /**
     * After a {@link #createScriptJob script job}: rows are deleted and foreign keys reference their table, so they may
     * have child rows ({@link #setDeleteChildRows} applies).
     */
    boolean hasChildReferences() {
        return childReferences;
    }

    /**
     * Makes the undo script with the save; the script job then finds out whether that is possible ({@link #getUndoRefusal}).
     */
    void setUndoScript(boolean undoScript) {
        this.undoScript = undoScript;
    }

    /**
     * After a {@link #createScriptJob script job}: why no undo script can be made, null when one can (or was not asked for).
     */
    @Nullable
    String getUndoRefusal() {
        return undoRefusal;
    }

    /**
     * After a {@link #createScriptJob script job}: the rows of other tables that go along with the deleted ones, as far as an undo
     * script was asked for. The save makes no script that lacks more tables than these.
     */
    @NotNull
    SQLUndoScript.ChildRows getUndoChildRows() {
        return undoChildRows;
    }

    @Override
    public void prepareStatements(@NotNull DBRProgressMonitor monitor, @NotNull ResultSetSaveSettings settings) throws DBException {
        checkTableColumns(monitor);
        super.prepareStatements(monitor, settings);
    }

    /**
     * Refuses the save when a column name of the grid may be another column's now. A rename follows into the grid as long as
     * the grid and the model share the column objects. Then a column the model has no longer is a dropped one, or one that the
     * table designer will drop, and matters only when another column took its name. When the table was read again in between,
     * the grid has objects of its own with the names of that time, and a rename since then didn't reach them. The columns of the
     * grid alone don't tell it: the other name of a swap may be of a column that wasn't read. So all columns that the table had
     * then, but for the dropped ones, have to be its first columns now, by name and in the same order.
     */
    private void checkTableColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBSEntity table = model.getSingleSource();
        if (table == null) {
            return;
        }
        if (!(findInModel(monitor, table) instanceof DBSEntity current)) {
            log.debug("Can't check the columns of the results: table '" + table.getName() + "' isn't in the model");
            return;
        }
        List<? extends DBSEntityAttribute> columns = current.getAttributes(monitor);
        if (CommonUtils.isEmpty(columns)) {
            return;
        }
        List<DBSEntityAttribute> gridColumns = Arrays.stream(model.getAttributes())
            .filter(binding -> !binding.isPseudoAttribute() && binding.getEntityAttribute() != null
                && binding.getRowIdentifier() != null && binding.getRowIdentifier().getEntity() == table)
            .map(DBDAttributeBinding::getEntityAttribute)
            .distinct()
            .toList();
        boolean shared = gridColumns.stream().anyMatch(gridColumn -> isIn(columns, gridColumn));
        boolean droppedNameTaken = gridColumns.stream()
            .filter(gridColumn -> !isIn(columns, gridColumn) && (shared || !gridColumn.isPersisted()))
            .anyMatch(gridColumn -> DBUtils.findObject(columns, gridColumn.getName()) != null);
        List<DBSEntityAttribute> oldColumns = model.getTableColumns().isEmpty() ? gridColumns : model.getTableColumns();
        if (droppedNameTaken || !shared && !isStartOf(oldColumns, columns)) {
            throw new DBException(NLS.bind(EditorMessages.editor_grid_table_columns_changed, table.getName()));
        }
    }

    /**
     * Whether the columns the table had, without the dropped ones, are its first columns now. The position may be lower than
     * then, where the server numbers the columns again after a drop. A higher one is of another column of the name.
     */
    private static boolean isStartOf(
        @NotNull List<DBSEntityAttribute> oldColumns,
        @NotNull List<? extends DBSEntityAttribute> columns
    ) {
        List<DBSEntityAttribute> remaining = oldColumns.stream()
            .filter(DBSEntityAttribute::isPersisted)
            .sorted(Comparator.comparingInt(DBSEntityAttribute::getOrdinalPosition))
            .toList();
        if (remaining.size() > columns.size()) {
            return false;
        }
        for (int i = 0; i < remaining.size(); i++) {
            DBSEntityAttribute column = columns.get(i);
            if (!column.getName().equals(remaining.get(i).getName()) || column.getOrdinalPosition() > remaining.get(i).getOrdinalPosition()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIn(@NotNull List<? extends DBSEntityAttribute> columns, @NotNull DBSEntityAttribute gridColumn) {
        return columns.stream().anyMatch(column -> column == gridColumn);
    }

    /**
     * The object that the model has now in the place of this one, maybe the same, or null.
     */
    @Nullable
    private static DBSObject findInModel(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object) throws DBException {
        DBSObject parent = object.getParentObject();
        Object container = parent == null || parent instanceof DBPDataSource || parent instanceof DBPDataSourceContainer
            ? object.getDataSource() : findInModel(monitor, parent);
        return container instanceof DBSObjectContainer objects ? objects.getChild(monitor, object.getName()) : null;
    }

    /**
     * Creates the job that makes the statements of the save without running them; {@link #getScript} gives them when
     * it is over. Same settings as {@link #createSaveJob}, so the preview shows what the save runs.
     */
    @NotNull
    DataUpdaterJob createScriptJob() {
        return new DataUpdaterJob(this, true, settings, null, model.getExecutionContext()) {
            @Nullable
            @Override
            protected Throwable executeUpdate(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) {
                checkChildReferences(monitor);
                try {
                    prepareStatements(monitor, settings);
                } catch (DBException e) {
                    return e;
                }
                Throwable error = super.executeUpdate(monitor, options);
                undoChildRows = SQLUndoScript.ChildRows.NONE;
                undoRefusal = error == null && undoScript ? checkUndoScript(monitor) : null;
                return error;
            }
        };
    }

    @Nullable
    private String checkUndoScript(@NotNull DBRProgressMonitor monitor) {
        try {
            undoChildRows = createUndoChanges(monitor, true).getChildRows();
            return null;
        } catch (SQLUndoRefusedException e) {
            return e.getMessage();
        } catch (DBException e) {
            // A canceled check: the save checks again
            return monitor.isCanceled() ? null : NLS.bind(EditorMessages.editor_sql_undo_not_saved, ErrorText.describeLine(e));
        }
    }

    @NotNull
    private SQLUndoRowChanges createUndoChanges(@NotNull DBRProgressMonitor monitor, boolean findChildRows) throws DBException {
        return SQLUndoRowChanges.create(monitor, model.getExecutionContext(), deleteStatements, insertStatements, updateStatements,
            new UndoSource(), findChildRows);
    }

    /**
     * Whether foreign keys reference the table of the deleted rows (SWT {@code ResultSetSaveReport.isHasReferences}); asked once.
     */
    private void checkChildReferences(@NotNull DBRProgressMonitor monitor) {
        if (childReferencesChecked) {
            return;
        }
        childReferencesChecked = true;
        DBDRowIdentifier identifier = model.getDefaultRowIdentifier();
        if (!hasDeletes() || identifier == null) {
            return;
        }
        DBSEntity entity = identifier.getEntity();
        try {
            childReferences = entity.getDataSource().getInfo().supportsReferentialIntegrity()
                // Partitions and inheriting tables are listed too, without a foreign key
                && CommonUtils.safeCollection(entity.getReferences(monitor)).stream()
                .anyMatch(reference -> reference.getConstraintType() != DBSEntityConstraintType.INHERITANCE);
        } catch (DBException e) {
            log.debug("Can't read the references of " + entity.getName(), e);
        }
    }

    /**
     * The statements made by the {@link #createScriptJob script job}, after a comment line.
     */
    @NotNull
    String getScript(@NotNull String comment) {
        DBPDataSource dataSource = model.getExecutionContext().getDataSource();
        return SQLUtils.generateCommentLine(dataSource, comment)
            + SQLUtils.generateScript(dataSource, getActions().toArray(new DBEPersistAction[0]), false);
    }

    int getInsertCount() {
        return addedRows.size();
    }

    int getUpdateCount() {
        return changedRows.size();
    }

    int getDeleteCount() {
        return deletedRows.size();
    }

    //////////////////////////////////////////////////////////
    // DBDResultSetDataUpdater

    @Override
    protected void collectUpdatedRows() {
        deletedRows.clear();
        addedRows.clear();
        changedRows.clear();
        for (ResultSetEditModel.Row row : model.getAllRows()) {
            switch (row.state) {
                case NORMAL -> {
                    if (row.isChanged()) {
                        changedRows.add(row);
                    }
                }
                case ADDED -> addedRows.add(row);
                case REMOVED -> deletedRows.add(row);
            }
        }
    }

    /**
     * Changed attributes with their first values (flat columns: the grid has no nested values).
     */
    @Nullable
    @Override
    protected Map<DBDAttributeBinding, Object> collectUpdateChanges(@NotNull ResultSetEditModel.Row row) {
        if (!row.isChanged()) {
            return null;
        }
        Map<DBDAttributeBinding, Object> changes = new LinkedHashMap<>();
        for (Map.Entry<Integer, Object> entry : row.originalValues.entrySet()) {
            changes.put(model.getAttributes()[entry.getKey()], entry.getValue());
        }
        return changes;
    }

    @NotNull
    @Override
    protected StatementInfo getDataStatementInfo(
        @NotNull DBSManipulationType type,
        @NotNull ResultSetEditModel.Row row,
        @NotNull DBSEntity entity
    ) {
        StatementInfo statement = new StatementInfo(type, row, entity);
        if (type == DBSManipulationType.INSERT && lacksKeyValue(row)) {
            // The database assigns the key: read it back even when the model does not mark the column auto-generated
            // (a SQLite INTEGER PRIMARY KEY is a rowid alias); otherwise the new row could not be found again
            statement.setKeysRequired(true);
        }
        return statement;
    }

    /**
     * The row has no value for a column of the default row identifier.
     */
    private boolean lacksKeyValue(@NotNull ResultSetEditModel.Row row) {
        DBDRowIdentifier identifier = model.getDefaultRowIdentifier();
        return identifier != null && identifier.getAttributes().stream()
            .anyMatch(keyAttribute -> DBUtils.isNullValue(model.getCellValue(keyAttribute, row)));
    }

    /**
     * Only columns of the source table go into an INSERT (not expressions or pseudo columns).
     */
    @Override
    protected boolean shouldInsertAttribute(@NotNull DBDAttributeBinding attribute, @Nullable Object value) {
        DBDRowIdentifier identifier = attribute.getRowIdentifier();
        return !attribute.isPseudoAttribute() && attribute.getEntityAttribute() != null
            && identifier != null && identifier.getEntity() == model.getSingleSource();
    }

    @Override
    protected boolean isNullGiven(@NotNull DBDAttributeBinding attribute, @NotNull ResultSetEditModel.Row row) {
        return row.isGiven(attribute.getOrdinalPosition());
    }

    @NotNull
    @Override
    protected DBCExecutionSource createExecutionSource(@NotNull DBSDataManipulator dataContainer) {
        return new AbstractExecutionSource(dataContainer, model.getExecutionContext(), this);
    }

    @Nullable
    @Override
    protected Object getGeneratedValue(@NotNull DBDDataStatementInfo statement, @NotNull DBDAttributeBinding attribute) {
        return ((StatementInfo) statement).updatedCells.get(attribute.getOrdinalPosition());
    }

    @Nullable
    @Override
    protected DBDDataReceiver getKeyReceiver(@NotNull DBDDataStatementInfo statement) {
        keyStatement = statement instanceof StatementInfo info ? info : null;
        return keyStatement == null ? null : new KeyDataReceiver(keyStatement);
    }

    @Override
    protected void notifyContainer(@NotNull DBCStatistics statistics) {
        // Called after each statement: only the one that just ran may lose its key
        StatementInfo inserted = keyStatement;
        keyStatement = null;
        if (statistics.getRowsUpdated() == 0 && inserted != null && inserted.getEntity() instanceof DBDPseudoAttributeContainer) {
            // SQLite gives the key of the row it inserted last, also when this INSERT added none (ON CONFLICT IGNORE).
            // Not for every database: the driver may have given the count of a trigger, which may be zero
            inserted.updatedCells.clear();
        }
    }

    /**
     * After a save job: every change is known to be saved.
     */
    boolean isEverythingSaved() {
        return Stream.of(deleteStatements, insertStatements, updateStatements).flatMap(List::stream)
            .allMatch(StatementInfo::isExecuted);
    }

    @Override
    protected void beforeStatements(@NotNull DBCSession session) throws DBException {
        if (undoChanges == null) {
            return;
        }
        if (inTransaction && savepoint == null && !ownTransaction) {
            // Without a savepoint a failed save would stay in the user's transaction, and so would a failed read
            throw wrapUndoError(session.getProgressMonitor(), SQLUndoRowChanges.refuseOpenTransaction());
        }
        session.getProgressMonitor().subTask(EditorMessages.editor_sql_undo_saving);
        try {
            undoChanges.readRows(session, undoChildRows.unsaved());
        } catch (DBException e) {
            throw wrapUndoError(session.getProgressMonitor(), e);
        }
    }

    @Override
    protected void afterStatements(@NotNull DBCSession session) throws DBException {
        if (undoChanges == null) {
            return;
        }
        session.getProgressMonitor().subTask(EditorMessages.editor_sql_undo_saving);
        UndoScripts.File file = new UndoScripts.File();
        try {
            SQLUndoRowChanges.Saved saved = undoChanges.write(session, file);
            file.keep(saved.rows(), false);
            undoRows = saved;
            undoFile = file;
        } catch (IOException e) {
            throw wrapUndoError(session.getProgressMonitor(), e);
        } catch (DBException e) {
            throw wrapUndoError(session.getProgressMonitor(), e);
        } finally {
            if (undoFile == null) {
                file.delete();
            }
        }
    }

    // The save fails with it: the user must see that the undo script stopped it, not a statement of the save, and that the save
    // goes through without the script. Its box was shown: only the question before the save switches the script on
    @NotNull
    private static DBException wrapUndoError(@NotNull DBRProgressMonitor monitor, @NotNull Exception error) {
        return error instanceof DBException e && monitor.isCanceled() ? e
            : new DBException(NLS.bind(EditorMessages.editor_sql_undo_not_saved, ErrorText.describeLine(error)) + "\n" //$NON-NLS-1$
                + NLS.bind(EditorMessages.editor_grid_undo_untick, EditorMessages.editor_sql_undo_save), error);
    }

    /**
     * What the undo script needs to know of the grid.
     */
    private final class UndoSource implements SQLUndoRowChanges.Source {
        @NotNull
        @Override
        public Map<DBDAttributeBinding, Object> getLoadedValues(@NotNull DBDDataStatementInfo update) {
            Map<DBDAttributeBinding, Object> values = new LinkedHashMap<>();
            ResultSetEditModel.Row row = ((StatementInfo) update).row;
            row.originalValues.forEach((column, value) -> {
                if (!row.unknownOriginal.get(column)) {
                    values.put(model.getAttributes()[column], value);
                }
            });
            return values;
        }

        @NotNull
        @Override
        public List<DBDAttributeValue> getGeneratedValues(@NotNull DBDDataStatementInfo insert) {
            return ((StatementInfo) insert).generatedValues;
        }

        @Override
        public long getChangedRows(@NotNull DBDDataStatementInfo statement) {
            return statement.getChangedRows();
        }
    }

    //////////////////////////////////////////////////////////
    // Save job

    /**
     * The model's update job with the statement preparation and the save transaction around it.
     */
    private final class SaveJob extends DataUpdaterJob {
        private final ResultSetSaveSettings settings;
        private final boolean commit;
        private final Consumer<Outcome> done;
        private TransactionMode transaction = TransactionMode.NONE;
        private boolean committed;
        @Nullable
        private Throwable commitError;
        private SwingIdleTransactionService.FailedCommit failedCommit = SwingIdleTransactionService.FailedCommit.OPEN;
        private boolean connectionLost;
        private boolean saveRollbackFailed;
        private boolean manualCommit;

        SaveJob(@NotNull ResultSetSaveSettings settings, boolean commit, @NotNull Consumer<Outcome> done) {
            super(ResultSetEditPersister.this, false, settings, null, model.getExecutionContext());
            this.settings = settings;
            this.commit = commit;
            this.done = done;
        }

        @Nullable
        @Override
        protected Throwable executeUpdate(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) {
            undoChanges = null;
            undoFile = null;
            undoRows = null;
            try {
                prepareStatements(monitor, settings);
            } catch (DBException e) {
                return e;
            }
            DBCExecutionContext context = model.getExecutionContext();
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
            try {
                if (txnManager != null && txnManager.isSupportsTransactions()) {
                    // A failed save is rolled back: a statement of the user must not get in between
                    try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Hold the connection for results save");
                         DBCTransactionManager.ConnectionHold hold = txnManager.holdConnection(session)
                    ) {
                        return executeUpdate(monitor, options, context, txnManager);
                    }
                }
            } catch (DBCException e) {
                return e;
            }
            return executeUpdate(monitor, options, context, txnManager);
        }

        @Nullable
        private Throwable executeUpdate(
            @NotNull DBRProgressMonitor monitor,
            @NotNull Map<String, Object> options,
            @NotNull DBCExecutionContext context,
            @Nullable DBCTransactionManager txnManager
        ) {
            if (undoScript) {
                // Before the save's transaction: the question whether one is open must not find the save's own. With the
                // connection held: a transaction the user begins after the answer would give the script old values (MySQL)
                try {
                    undoChanges = createUndoChanges(monitor, false);
                } catch (DBException e) {
                    return wrapUndoError(monitor, e);
                }
            }
            boolean switchedAutoCommit = false;
            try {
                if (txnManager != null && txnManager.isSupportsTransactions()) {
                    if (txnManager.isAutoCommit() && !QMUtils.isAutoCommitTransactionOpen(context)) {
                        monitor.subTask("Disable auto-commit mode");
                        txnManager.setAutoCommit(monitor, false);
                        switchedAutoCommit = true;
                        transaction = TransactionMode.SAVE_TRANSACTION;
                    } else {
                        transaction = TransactionMode.OPEN_TRANSACTION;
                    }
                }
            } catch (DBCException e) {
                return e;
            }
            // A cancel during the statements ends them as a failed save: the engine undid what they did and says what
            Throwable error = super.executeUpdate(monitor, options);
            connectionLost = error != null && DBExecUtils.isConnectionLost(context.getDataSource(), error);
            if (switchedAutoCommit) {
                if (error == null && monitor.isCanceled()) {
                    // Canceled after every statement ran, before the commit: the save transaction is rolled back whole
                    error = new DBCException("Save was canceled");
                }
                error = endSaveTransaction(monitor, context, txnManager, error);
            } else if (error == null && commit && transaction == TransactionMode.OPEN_TRANSACTION && monitor.isCanceled()) {
                // Canceled after every statement ran, before the commit: the statements stay in the open transaction
                // (saved there, as after a failed commit) and nothing is committed
                commitError = new DBCException("Commit was canceled");
            } else if (error == null && commit && transaction == TransactionMode.OPEN_TRANSACTION && isEverythingSaved()) {
                // Save and Commit: the user's command commits the open transaction, the saved statements with it
                try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Commit results save")) {
                    committed = IdleTransactionMonitor.commitOrRollback(session, true);
                } catch (Throwable e) {
                    commitError = e;
                }
                if (commitError != null) {
                    // The database may have ended the transaction at the failed commit (a deferred constraint): ask it
                    failedCommit = SwingIdleTransactionService.checkFailedCommit(monitor, context, commitError);
                } else if (!committed) {
                    checkUnconfirmedCommit(context);
                }
            }
            return error;
        }

        // The commit ran without an error, but a database with nested transactions still had one or did not tell. Asked
        // again: only a transaction that is gone was committed
        private void checkUnconfirmedCommit(@NotNull DBCExecutionContext context) {
            QMTransactionState state = QMUtils.refreshTransactionState(context);
            if (state.isServerChecked() && state.getStatus() == QMTransactionState.Status.NONE) {
                committed = true;
                return;
            }
            commitError = new DBCException("The database did not confirm the end of the transaction after the commit");
            failedCommit = state.isServerChecked() && state.isOpen()
                ? SwingIdleTransactionService.FailedCommit.OPEN : SwingIdleTransactionService.FailedCommit.UNKNOWN;
        }

        @Nullable
        private Throwable endSaveTransaction(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext context,
            @NotNull DBCTransactionManager txnManager,
            @Nullable Throwable error
        ) {
            try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "End results save transaction")) {
                if (error == null) {
                    try {
                        txnManager.commit(session);
                    } catch (DBCException e) {
                        error = e;
                        if (SwingIdleTransactionService.checkFailedCommit(monitor, context, e) == SwingIdleTransactionService.FailedCommit.LOST) {
                            failedCommit = SwingIdleTransactionService.FailedCommit.LOST;
                        }
                    }
                }
                if (error != null) {
                    try {
                        txnManager.rollback(session, null);
                    } catch (DBCException e) {
                        log.debug("Error rolling back results save", e);
                        saveRollbackFailed = true;
                    }
                }
            }
            if (saveRollbackFailed) {
                // Switching to auto-commit would commit what could not be rolled back; a lost session has nothing to commit
                manualCommit = !txnManager.restoreLostSessionMode(true);
                return error;
            }
            try {
                txnManager.restoreAutoCommit(monitor, true);
            } catch (DBCException e) {
                // Not an error of the save: it is committed or rolled back already
                log.warn("Can't restore auto-commit mode after saving results", e);
                manualCommit = true;
            }
            return error;
        }

        /**
         * Keeps or deletes the file of the undo script: it goes only when it is known that nothing of the save is applied.
         *
         * @param rollback what the failed save undid, as the user is told ({@link Outcome#rollback})
         * @return what to tell
         */
        @Nullable
        private SqlEditorPanel.UndoOutcome finishUndoScript(@Nullable Throwable error, @NotNull FailedSaveRollback rollback) {
            UndoScripts.File file = undoFile;
            SQLUndoRowChanges.Saved saved = undoRows;
            if (file == null || saved == null) {
                return null;
            }
            // A connection lost before the commit took the transaction with it: nothing was saved, whatever the rollback says
            boolean unknown = failedCommit == SwingIdleTransactionService.FailedCommit.LOST
                || failedCommit == SwingIdleTransactionService.FailedCommit.UNKNOWN
                || error != null && !connectionLost && rollback == FailedSaveRollback.FAILED;
            if (!unknown && (error != null || failedCommit == SwingIdleTransactionService.FailedCommit.ROLLED_BACK)) {
                file.delete();
                return null;
            }
            String unsaved = saved.unsavedTables().isEmpty() ? "" //$NON-NLS-1$
                : SqlConfirmDialog.describeUnsavedTables(saved.unsavedTables());
            String message;
            if (unknown) {
                file.addNote(EditorMessages.editor_grid_undo_note_unknown);
                message = EditorMessages.editor_grid_undo_unknown;
            } else if (saved.missingRows() > 0) {
                message = NLS.bind(EditorMessages.editor_grid_undo_missing, saved.missingRows());
            } else if (saved.changedRows() < 0) {
                message = NLS.bind(EditorMessages.editor_grid_undo_no_count, saved.rows());
            } else if (saved.changedRows() != saved.rows()) {
                message = NLS.bind(EditorMessages.editor_grid_undo_different, saved.rows(), saved.changedRows());
            } else {
                return file.getPath() == null ? null : new SqlEditorPanel.UndoOutcome(file.getPath(),
                    NLS.bind(EditorMessages.editor_sql_undo_saved, saved.rows())
                        + (unsaved.isEmpty() ? "" : ". " + unsaved), false, //$NON-NLS-1$ //$NON-NLS-2$
                    SqlEditorPanel.getDefaultNames(model.getExecutionContext()));
            }
            return file.getPath() == null && unknown ? null
                : new SqlEditorPanel.UndoOutcome(file.getPath(), unsaved.isEmpty() ? message : message + " " + unsaved, true, //$NON-NLS-1$
                    SqlEditorPanel.getDefaultNames(model.getExecutionContext()));
        }

        @Override
        protected void handleCompletion(@Nullable Throwable error) {
            // Statements of a rolled back save transaction are not applied, whatever ran before the error. Without a
            // savepoint the statements before the error stay in the open transaction until the user's answer (KEPT).
            // A failed commit that the database answered with a rollback took every statement of the save with it; one that
            // was not answered may have.
            boolean keepExecuted = error == null && failedCommit != SwingIdleTransactionService.FailedCommit.ROLLED_BACK
                    && failedCommit != SwingIdleTransactionService.FailedCommit.LOST
                || transaction == TransactionMode.NONE
                || transaction == TransactionMode.OPEN_TRANSACTION && getFailedSaveRollback() == FailedSaveRollback.KEPT && !connectionLost;
            List<ResultSetEditModel.Row> executedRows = new ArrayList<>();
            int inserted = 0;
            int updated = 0;
            int deleted = 0;
            int zeroRowChanges = 0;
            Set<ResultSetEditModel.Row> notSaved = new HashSet<>();
            Set<ResultSetEditModel.Row> unknown = new HashSet<>();
            if (keepExecuted) {
                // The statements of a row (one for each table of a join): the row is saved when all of them are
                Set<ResultSetEditModel.Row> saved = new LinkedHashSet<>();
                Set<ResultSetEditModel.Row> pending = new HashSet<>();
                for (List<StatementInfo> statements : List.of(deleteStatements, insertStatements, updateStatements)) {
                    for (StatementInfo statement : statements) {
                        if (statement.isCascade()) {
                            // A child row's delete (delete cascade) does not save the result row it was found under
                            zeroRowChanges += statement.getChangedRows() == 0 ? 1 : 0;
                        } else if (statement.isExecuted()) {
                            saved.add(statement.row);
                        } else {
                            pending.add(statement.row);
                            if (statement.getResult() == DBDDataStatementInfo.Result.NOT_SAVED) {
                                notSaved.add(statement.row);
                            } else if (statement.getResult() == DBDDataStatementInfo.Result.UNKNOWN) {
                                unknown.add(statement.row);
                            }
                        }
                    }
                }
                saved.removeAll(pending);
                unknown.removeAll(notSaved);
                executedRows.addAll(saved);
                // Statistics without executed statements report -1
                inserted = (int) Math.max(0, getInsertStats().getRowsUpdated());
                updated = (int) Math.max(0, getUpdateStats().getRowsUpdated());
                deleted = (int) Math.max(0, getDeleteStats().getRowsUpdated());
            }
            List<StatementInfo> keyStatements = keepExecuted ? new ArrayList<>(insertStatements) : List.of();
            FailedSaveRollback rollback = transaction != TransactionMode.SAVE_TRANSACTION ? getFailedSaveRollback()
                : saveRollbackFailed ? FailedSaveRollback.FAILED : FailedSaveRollback.NONE;
            Outcome outcome = new Outcome(error, executedRows, inserted, updated, deleted,
                notSaved.size(), unknown.size(), zeroRowChanges, transaction,
                rollback, committed, commitError, failedCommit, connectionLost, manualCommit, () -> {
                    // Generated keys of the inserted rows, as SWT reflectKeysUpdate
                    for (StatementInfo statement : keyStatements) {
                        if (statement.isExecuted()) {
                            for (Map.Entry<Integer, Object> entry : statement.updatedCells.entrySet()) {
                                statement.row.values[entry.getKey()] = entry.getValue();
                                statement.row.display[entry.getKey()] = model.toDisplay(entry.getKey(), entry.getValue());
                            }
                        }
                    }
                }, finishUndoScript(error, rollback));
            SwingUtilities.invokeLater(() -> done.accept(outcome));
            super.handleCompletion(error);
        }
    }

    /**
     * Receives generated keys of an INSERT. A value goes only into the cells of the table column it belongs to: a value in
     * a wrong key cell makes the row's next save change another row. A cell whose value is not known stays empty. A
     * generated row locator (Oracle ROWID, SQLite rowid) is not a value of a column: the key values are read by it
     * ({@link #readByRowLocator}).
     */
    private final class KeyDataReceiver implements DBDDataReceiver {
        private final StatementInfo statement;

        KeyDataReceiver(@NotNull StatementInfo statement) {
            this.statement = statement;
        }

        @Override
        public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) {
        }

        @Override
        public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBCException {
            List<? extends DBCAttributeMetaData> keyAttributes = resultSet.getMeta().getAttributes();
            for (int i = 0; i < keyAttributes.size(); i++) {
                DBCAttributeMetaData keyAttribute = keyAttributes.get(i);
                DBDValueHandler valueHandler = DBUtils.findValueHandler(session, keyAttribute);
                Object keyValue = valueHandler.fetchValueObject(session, resultSet, keyAttribute, i);
                if (keyValue == null) {
                    // Some drivers return empty generated keys; nothing to update
                    continue;
                }
                statement.generatedValues.add(new DBDAttributeValue(keyAttribute, keyValue));
                if (keyAttribute.getDataKind() == DBPDataKind.ROWID) {
                    // Oracle returns it when the statement names no key columns
                    for (DBDAttributeBinding binding : model.getAttributes()) {
                        if (isTableColumn(binding) && binding.getName().equals(keyAttribute.getName())) {
                            statement.updatedCells.put(binding.getOrdinalPosition(), keyValue);
                        }
                    }
                    readByRowLocator(session, keyAttribute.getName(), keyAttribute, keyValue);
                    continue;
                }
                try {
                    storeValue(session, keyAttribute, keyValue, keyAttributes.size() == 1);
                } catch (DBException e) {
                    throw new DBCException("Can't read the columns of the new row's table", e);
                }
            }
        }

        /**
         * @param single the driver returned this value only: under a name of its own (MariaDB {@code insert_id}, SQL Server
         *               {@code GENERATED_KEYS}, SQLite {@code last_insert_rowid()}) it is the value of the table's identity
         *               column, which need not be in the result, or without one the row locator. Among several values
         *               (PostgreSQL returns the whole row) a name that is no column says nothing
         */
        private void storeValue(
            @NotNull DBCSession session,
            @NotNull DBCAttributeMetaData keyAttribute,
            @NotNull Object keyValue,
            boolean single
        ) throws DBException {
            DBRProgressMonitor monitor = session.getProgressMonitor();
            List<? extends DBSEntityAttribute> columns = CommonUtils.safeList(statement.getEntity().getAttributes(monitor));
            DBSEntityAttribute column = DBUtils.findObject(columns, keyAttribute.getName());
            if (column == null && single && keyValue instanceof Number) {
                List<? extends DBSEntityAttribute> generated = columns.stream()
                    .filter(c -> c.isAutoGenerated() && c.getDataKind() == DBPDataKind.NUMERIC).toList();
                if (generated.isEmpty()) {
                    String locatorName = getRowLocatorName(monitor);
                    if (locatorName != null) {
                        readByRowLocator(session, locatorName, keyAttribute, keyValue);
                        return;
                    }
                } else if (generated.size() == 1) {
                    column = generated.getFirst();
                } else {
                    // Computed columns are auto-generated for the model too: the driver marks the identity column in the result
                    for (DBDAttributeBinding binding : model.getAttributes()) {
                        if (isTableColumn(binding) && binding.getMetaAttribute() != null && binding.getMetaAttribute().isAutoGenerated()) {
                            column = binding.getEntityAttribute();
                        }
                    }
                }
            }
            if (column == null) {
                log.debug("Can't find target column for auto-generated key '" + keyAttribute.getName() + "'");
                return;
            }
            for (DBDAttributeBinding binding : model.getAttributes()) {
                // By the table column: the result may show it under another name
                if (isTableColumn(binding) && binding.getEntityAttribute().getName().equals(column.getName())) {
                    statement.updatedCells.put(binding.getOrdinalPosition(), keyValue);
                }
            }
        }

        private boolean isTableColumn(@NotNull DBDAttributeBinding binding) {
            DBDRowIdentifier identifier = binding.getRowIdentifier();
            return identifier != null && identifier.getEntity() == statement.getEntity() && binding.getEntityAttribute() != null;
        }

        /**
         * The name of the row locator pseudo column of the table, or null (a SQLite table WITHOUT ROWID has none).
         */
        @Nullable
        private String getRowLocatorName(@NotNull DBRProgressMonitor monitor) throws DBException {
            if (statement.getEntity() instanceof DBDPseudoAttributeContainer container) {
                DBDPseudoAttribute locator = DBDPseudoAttribute.getAttribute(
                    container.getAllPseudoAttributes(monitor), DBDPseudoAttributeType.ROWID);
                return locator == null ? null : locator.getName();
            }
            return null;
        }

        /**
         * Reads the values the database gave the new row (its empty key columns and auto-generated columns) by the row locator
         * the driver returned. A utility session of the save's execution context runs it: the same connection and transaction
         * as the INSERT, so the row is found before it is committed, and nothing is committed or rolled back. If it fails, the
         * save stands and the cells stay empty (the row is then not read again, as a row without key values).
         *
         * @param locatorName the pseudo column; quoted, the name would mean an ordinary column
         * @param locatorType the type of the locator value
         */
        private void readByRowLocator(
            @NotNull DBCSession session,
            @NotNull String locatorName,
            @NotNull DBCAttributeMetaData locatorType,
            @NotNull Object locator
        ) {
            DBDRowIdentifier identifier = model.getDefaultRowIdentifier();
            List<DBDAttributeBinding> targets = new ArrayList<>();
            for (DBDAttributeBinding binding : model.getAttributes()) {
                boolean keyColumn = identifier != null && identifier.getAttributes().contains(binding);
                if ((keyColumn || binding.isAutoGenerated()) && shouldInsertAttribute(binding, null)
                    && !statement.updatedCells.containsKey(binding.getOrdinalPosition())
                    && DBUtils.isNullValue(model.getCellValue(binding, statement.row))) {
                    targets.add(binding);
                }
            }
            if (targets.isEmpty()) {
                return;
            }
            StringBuilder query = new StringBuilder("SELECT ");
            for (int i = 0; i < targets.size(); i++) {
                query.append(i == 0 ? "" : ", ").append(DBStructUtils.getAttributeName(targets.get(i)));
            }
            query.append(" FROM ").append(DBUtils.getObjectFullName(statement.getEntity(), DBPEvaluationContext.DML))
                .append(" WHERE ").append(locatorName).append(" = ?");
            try (
                DBCSession readSession = session.getExecutionContext().openSession(
                    session.getProgressMonitor(), DBCExecutionPurpose.UTIL, "Read generated values of the new row");
                DBCStatement dbStat = readSession.prepareStatement(DBCStatementType.QUERY, query.toString(), false, false, false)
            ) {
                DBUtils.findValueHandler(readSession, locatorType).bindValueObject(readSession, dbStat, locatorType, 0, locator);
                if (dbStat.executeStatement()) {
                    try (DBCResultSet resultSet = dbStat.openResultSet()) {
                        if (resultSet != null && resultSet.nextRow()) {
                            for (int i = 0; i < targets.size(); i++) {
                                DBDAttributeBinding binding = targets.get(i);
                                statement.updatedCells.put(binding.getOrdinalPosition(),
                                    binding.getValueHandler().fetchValueObject(readSession, resultSet, binding, i));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Can't read the generated values of the new row by its locator", e);
            }
        }

        @Override
        public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void close() {
        }
    }

    //////////////////////////////////////////////////////////
    // Refresh after save

    /**
     * Reads the given rows again by their key (SWT {@code ResultSetPersister.refreshInsertedRows}): the original
     * query filtered by the key values. {@code done} gets, in the EDT, the new values and display strings by row.
     * The read is the user's query with a filter ({@link DBCExecutionPurpose#USER_FILTERED}), not internal work: in manual
     * commit mode after Save and Commit it starts a new transaction that holds the table (PostgreSQL, MariaDB), and only a
     * user statement makes the query manager's transaction tracker ask the database when the read ends.
     */
    static void refreshRows(
        @NotNull ResultSetEditModel model,
        @NotNull List<ResultSetEditModel.Row> rows,
        @NotNull Consumer<Map<ResultSetEditModel.Row, Object[][]>> done
    ) {
        DBDRowIdentifier identifier = model.getDefaultRowIdentifier();
        if (rows.isEmpty() || identifier == null || identifier.isIncomplete()) {
            return;
        }
        DBSEntity entity = identifier.getEntity();
        if (entity instanceof DBSDocumentContainer || entity.getDataSource().getInfo().isDynamicMetadata()) {
            // As SWT: documents are not refreshed
            return;
        }
        DBCExecutionContext context = model.getExecutionContext();
        DBSDataContainer dataContainer = model.getDataContainer();
        if (ResultSetSource.getRequeryBlocker(dataContainer, context) != null) {
            // Not a query that can be read again on its own (a batch, a procedure call): the grid keeps the values as entered.
            // The receiver checked the same container when it delivered the result, so the query is parsed already.
            return;
        }
        DBDAttributeBinding[] bindings = model.getAttributes();
        // Key values are read in the EDT, where the rows live
        List<ResultSetEditModel.Row> keyedRows = new ArrayList<>();
        List<List<DBDAttributeValue>> keys = new ArrayList<>();
        for (ResultSetEditModel.Row row : rows) {
            List<DBDAttributeValue> key = new ArrayList<>();
            for (DBDAttributeBinding keyAttribute : identifier.getAttributes()) {
                Object keyValue = model.getCellValue(keyAttribute, row);
                if (DBUtils.isNullValue(keyValue)) {
                    key = null;
                    break;
                }
                key.add(new DBDAttributeValue(keyAttribute, keyValue));
            }
            if (key != null) {
                keyedRows.add(row);
                keys.add(key);
            }
        }
        if (keyedRows.isEmpty()) {
            return;
        }
        new DataSourceJob("Refresh saved rows", context) {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                Map<ResultSetEditModel.Row, Object[][]> refreshed = new LinkedHashMap<>();
                try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.USER_FILTERED, "Refresh row(s) after insert/update");
                     SessionStatementGuard guard = SessionStatementGuard.begin(session)) {
                    AbstractExecutionSource source = new AbstractExecutionSource(dataContainer, context, model);
                    StoredRowKey storedRowKey = new StoredRowKey();
                    for (int i = 0; i < keyedRows.size(); i++) {
                        StoredRowKey.Result key = storedRowKey.find(session, entity, keys.get(i));
                        if (key.match() == StoredRowKey.Match.SEVERAL) {
                            // Another row looks the same
                            continue;
                        }
                        List<DBDAttributeConstraint> constraints = new ArrayList<>();
                        for (DBDAttributeValue value : key.key()) {
                            DBDAttributeConstraint constraint = new DBDAttributeConstraint((DBDAttributeBinding) value.getAttribute());
                            constraint.setOperator(DBCLogicalOperator.EQUALS);
                            constraint.setValue(value.getValue());
                            constraint.setRowKey(true);
                            constraints.add(constraint);
                        }
                        DisplayRowReceiver receiver = new DisplayRowReceiver(model, bindings);
                        dataContainer.readData(
                            source, session, receiver, new DBDDataFilter(constraints), 0, 0, DBSDataContainer.FLAG_REFRESH, 0);
                        // Several rows: the key does not identify the row (or a join repeats it), so none is known to be it
                        if (receiver.rowCount == 1) {
                            refreshed.put(keyedRows.get(i), new Object[][]{receiver.getRowValues(), receiver.display});
                        }
                    }
                    guard.succeeded();
                } catch (Throwable e) {
                    // The save itself succeeded; the grid keeps the values as entered, and the guard the open transaction with them
                    log.warn("Error refreshing rows after save", e);
                }
                SwingUtilities.invokeLater(() -> done.accept(refreshed));
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Reads one row of the refresh query, with display strings made while the result set is open (like
     * {@link ResultSetGridReceiver}); value objects (LOBs etc.) are released and kept as null, except arrays and composites.
     * The result's virtual columns are not in the result set: the row is matched and read without them, then they are
     * calculated from the new values.
     */
    private static final class DisplayRowReceiver extends RowDataReceiver {
        private final ResultSetEditModel model;
        private final DBDAttributeBinding[] allBindings;
        Object[] display;
        int rowCount;

        DisplayRowReceiver(@NotNull ResultSetEditModel model, @NotNull DBDAttributeBinding[] bindings) {
            // The virtual columns come after the result set's columns
            super(Arrays.copyOf(bindings, ResultSetVirtualColumns.getReadCount(bindings)));
            this.model = model;
            this.allBindings = bindings;
        }

        @Override
        protected void fetchRowValues(DBCSession session, DBCResultSet resultSet) throws DBCException {
            super.fetchRowValues(session, resultSet);
            rowCount++;
            display = new Object[curAttributes.length];
            // For the virtual columns only
            Object[] cells = new Object[allBindings.length];
            for (int i = 0; i < curAttributes.length; i++) {
                Object value = rowValues[i];
                DBDAttributeBinding binding = curAttributes[i];
                display[i] = model.toDisplay(i, value);
                cells[i] = value instanceof DBDContent content && !DBUtils.isNullValue(content) ? ResultSetCellContent.capture(content) : value;
                // Arrays and composites stay: the grid edits them (as ResultSetGridReceiver keeps them)
                if ((value instanceof DBDValue && !ResultSetGridReceiver.isComplexValue(value)) || binding.getDataKind() == DBPDataKind.CONTENT) {
                    DBUtils.releaseValue(value);
                    rowValues[i] = null;
                }
            }
            if (allBindings.length > curAttributes.length) {
                rowValues = Arrays.copyOf(rowValues, allBindings.length);
                display = Arrays.copyOf(display, allBindings.length);
                ResultSetVirtualColumns.computeRow(allBindings, rowValues, display, cells);
            }
        }
    }
}
