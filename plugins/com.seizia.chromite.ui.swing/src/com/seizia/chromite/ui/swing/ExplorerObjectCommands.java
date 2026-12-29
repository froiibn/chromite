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

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPOrderedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBECommandRename;
import com.seizia.chromite.model.edit.DBEObjectEditor;
import com.seizia.chromite.model.edit.DBEObjectMaker;
import com.seizia.chromite.model.edit.DBEObjectManager;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEObjectWithDependencies;
import com.seizia.chromite.model.edit.DBEObjectReorderer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.prop.DBECommandDeleteObject;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTable;
import com.seizia.chromite.model.navigator.DBNContainer;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseItem;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.LocalCacheProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.registry.SQLGeneratorDescriptor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSInstance;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.NavigatorMessages;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Object Explorer commands on database objects: Delete (Delete key), Rename (F2), Move to Top / Move Up / Move Down / Move to
 * Bottom, Copy Name (Ctrl+C), Copy Qualified Name (Ctrl+Shift+C), the Generate SQL menu and Script as &gt; DROP To. Delete, the
 * move commands, the copy commands and Generate SQL work on the whole selection.
 *
 * 설계: 탐색기({@code ObjectExplorerPanel})에는 메뉴 항목과 키만 두고 판단과 실행은 이 클래스가 한다(다른 기능과 겹치는 파일을 적게 고치기 위해,
 * {@link SecurityCommands}와 같은 나눔). SWT 탐색기의 동작을 옮겼고 코드는 옮기지 않았다.
 * <ul>
 *     <li>삭제·이름 바꾸기는 SWT {@code NavigatorObjectsDeleter}·{@code NavigatorHandlerObjectRename}처럼 모델의 객체 관리자
 *     ({@link DBEObjectMaker#deleteObject}, {@link DBEObjectRenamer#renameObject})로 명령을 만들고 명령 묶음
 *     ({@link DBECommandContext#saveChanges})으로 실행한다. SWT처럼 객체마다 연결의 기본 실행 문맥
 *     ({@code DBUtils.getDefaultContext(object, false)}, 자기 세션을 가진 DB의 삭제·이름 바꾸기는 부모의 것: {@link #getChangeContextObject})으로
 *     원자적 명령 묶음({@code SimpleCommandContext(context, true)}과 같은
 *     {@link AbstractCommandContext})을 만든다. 원자적 묶음은 저장이 끝난 뒤에야 모델과 탐색기를 바꾸므로(이름, 캐시, 노드 제거, 순서),
 *     미리 보기에서 취소하면 아무것도 바뀌지 않는다. 저장 뒤 모델이 객체 이벤트를 보내 탐색기 노드가 빠지거나 이름·순서가 바뀐다.</li>
 *     <li>맨 위로·위로·아래로·맨 아래로 이동은 SWT {@code NavigatorHandlerObjectMove}의 네 명령처럼 순서 바꾸기 관리자
 *     ({@link DBEObjectReorderer#setObjectOrdinalPosition}, MySQL·MariaDB와 Firebird의 열)로 명령을 만든다. 고른 개체 모두에 쓰고
 *     그들의 순서를 지킨다: 맨 위·맨 아래는 고른 개체를 차례대로 그 끝에 모으고, 위·아래는 고른 개체가 이어진 덩어리마다 한 칸 옮긴다
 *     ({@link #getMovedOrder}). SWT는 덩어리를 나누었지만 맨 위·맨 아래의 새 위치를 첫·끝 고른 개체에서 세어 떨어진 개체는 끝에 모이지 않았고,
 *     개체마다 따로 미리 보기와 저장을 했다.
 *     <br>한 명령 묶음은 저장 뒤에야 모델의 위치를 바꾸므로, 개체 하나의 이동을 한 걸음으로 차례로 만든다({@link #getMoveSteps}):
 *     위쪽 이동은 위의 개체부터, 아래쪽 이동은 아래의 개체부터 마지막 자리로 바로 옮긴다. 그러면 한 걸음이 아직 옮기지 않은 개체의 위치를
 *     바꾸지 않아, 저장 뒤 모델의 위치 고치기(관리자의 reflector: 명령을 만들 때 읽은 옛 위치와 새 위치 사이의 형제를 민다)가 걸음마다 맞다.
 *     걸음마다 관리자에 그 걸음 뒤의 형제 순서와, 새 위치로 자리를 내주는 형제의 (앞 걸음들 뒤의) 위치를 준다: 관리자는 문장을 순서에서
 *     만들고(MySQL·MariaDB {@code AFTER} 앞 열, Firebird {@code POSITION} 자리), 모델은 위치로 고친다. 지운 열 때문에 위치에 빈 번호가
 *     있어도 그 형제와 자리를 바꾼다(지금 위치 ± 1이면 빈 번호로 가서 순서가 그대로일 수 있다). 걸음마다 따로 명령 묶음
 *     ({@link Change})이라 실패하면 실패한 열의 이름을 알리고 남은 걸음은 버린다.
 *     <br>고른 노드가 모두 같은 부모 노드(같은 테이블의 열 폴더) 아래의 같은 종류이고, 관리자가 모두를 편집하고({@link DBEObjectEditor#canEditObject},
 *     뷰의 열은 아님) 관리자의 최소·최대 순번이 같지 않고(MySQL·MariaDB 생성 열은 같다) 순서가 바뀔 때만 켜진다(이미 맨 위·맨 아래면 꺼짐).
 *     고른 것에 옮길 수 있는 종류가 하나라도 있으면 메뉴에 보인다. 최소·최대를 형제의 순번과 비교하지 않는 것은 빈 번호가 있으면 마지막 열의
 *     순번이 열 개수보다 클 수 있어서다.</li>
 *     <li>실행 전에는 언제나 스크립트를 보여 준다({@link ScriptPreviewDialog#confirmChange}: 실행, 쿼리 창으로 열기, 취소; 취소가 기본).
 *     SWT는 미리 보기가 선택(View Script)이었지만 DROP은 되돌릴 수 없으므로 SSMS "Script" 단계처럼 늘 보인다. 그래서 연결 유형의
 *     "데이터 변경 확인"을 따로 볼 필요가 없다. 스크립트는 저장과 같은 명령의 실행 동작({@link DBECommand#getPersistActions})으로 만든다.
 *     새 개체의 암호({@link Secrets})는 미리 보기·복사·쿼리 창으로 열기에 가린 값으로 나가고, 저장하는 동안에만 객체에 들어간다
 *     (보안 편집기의 {@code SecurityStatement#displaySql}과 같은 방식). 실행 동작은 저장할 때 객체에서 다시 만들어지기 때문이다.</li>
 *     <li>삭제 확인은 객체 목록(이름·형식)과, 관리자가 지원할 때만 {@link DeleteOption} 확인란(테이블스페이스의 내용·데이터 파일, 연쇄 삭제, 기존 연결 닫기)을 보인다
 *     ({@link DBEObjectMaker#getMakerOptions}의 기능 비트, SWT와 같다). 서로 다른 연결의 객체는 SWT처럼 함께 지우지 않는다.
 *     질문·목록·오류의 이름과 이름 바꾸기 질문의 이름은 {@link ObjectExplorerPanel#getObjectFullName}·{@link ObjectExplorerPanel#addOverloadArguments}다:
 *     오버로드된 루틴은 인자 목록이 붙어 어느 오버로드를 지우거나 바꾸는지 보인다.</li>
 *     <li>열 삭제의 종속 개체: 열의 관리자가 {@link DBEObjectWithDependencies}이면 그 열을 쓰는 키·외래 키·인덱스를 작업에서 읽어 같은 확인 창에
 *     목록으로 보이고, 열보다 먼저 지우는 명령으로 같은 미리 보기에 넣는다(SWT {@code confirmDependenciesDelete}는 확인 창을 하나 더 띄우고 먼저 지웠다).
 *     SQL Server는 쓰이는 열을 지우지 않으므로 먼저 지워야 한다. 키가 덮는 인덱스는 SWT처럼 뺀다.</li>
 *     <li>Script as &gt; DROP To: 삭제와 같은 명령({@link #createDeleteBuilder})과 같은 스크립트({@link #prepare})를 만들고 바로 버린다. 창은 미리 보기의
 *     "쿼리 창에서 열기"와 같은 곳에서 연다({@link #openScript}). 옵션과 종속 개체는 넣지 않는다(SSMS Script as DROP처럼 그 객체의 문장만).</li>
 *     <li>제한: 읽기 전용 연결({@link DBPDataSourceContainer#isConnectionReadOnly})과 메타데이터 변경 제한·읽기 전용 메타데이터
 *     ({@link DBUtils#isReadOnly})이면 실행하지 않고 알린다(테이블 디자이너의 저장과 같은 권한).</li>
 *     <li>트랜잭션(사용자 규칙 "트랜잭션 안전"): 실행 직전에 {@link ExitTransactionCheck#confirmObjectChange}로 그 연결의 열린 트랜잭션을 묻는다.
 *     모델의 저장 경로는 명령마다 커밋하므로 같은 세션의 열린 트랜잭션이 함께 커밋되고, 다른 세션의 트랜잭션은 DDL이 기다릴 잠금을 잡고 있을 수 있다.
 *     DDL을 바로 커밋하는 DB(JDBC {@code DatabaseMetaData#dataDefinitionCausesTransactionCommit}, MySQL·Oracle 등)는 미리 보기 머리글에 그렇게 적는다.</li>
 *     <li>이름 복사: 이름은 객체 이름({@link DBSObject#getName}, SWT Copy와 같음), 정규화된 이름은 SQL에 넣을 수 있게 방언의 따옴표를 붙인
 *     {@link DBUtils#getObjectFullName}({@link DBPEvaluationContext#DML})이다. 여러 개면 줄마다 하나다. Ctrl+C와 Edit &gt; Copy는 트리의
 *     전송 처리기({@link #createTransferHandler})를 지나므로 Swing 기본(노드 글자)이 아닌 이름이 복사된다.</li>
 *     <li>끌기: 같은 전송 처리기가 끌기에는 쿼리에 넣을 이름({@link #getDragNames})을 준다. 이름은 정규화된 이름 복사와 같은 함수이고,
 *     SQL 한 줄에 들어가도록 ", "로 잇는다(복사는 줄마다 하나 그대로). Columns 폴더는 메모리에 있는 열 이름을 준다. 열을 아직 읽지 않았으면
 *     끌리지 않는다: 끌기는 이벤트 스레드에서 시작하고, 읽으면 DB에 물을 수 있어서다. 복사만 하므로 트리는 바뀌지 않는다.
 *     JVM 안에서만 쓰는 표시 형식({@link #DRAG_FLAVOR})을 붙여 쿼리 편집기가 탐색기에서 온 놓기를 알아본다.
 *     놓을 창은 끌기를 시작할 때 모르므로, 개체마다 전체 이름과 DB를 뺀 이름(DB.스키마.개체로 만든 이름만, {@link DragName})을 실어 보내고
 *     놓는 쿼리 창이 자기 연결과 현재 DB로 고른다({@link DragNames#getText}). 두 이름 모두 같은 {@link DBUtils} 함수로 만들고 글을 자르지 않는다.</li>
 *     <li>Generate SQL: 생성기 확장점에서 선택에 맞는 생성기를 고르고({@link ObjectScripts#getGenerators}) 결과를 새 쿼리 창에 연다(실행하지 않음).
 *     SWT는 미리 보기 대화상자였지만 Swing의 Script as(New Query Editor Window)와 같은 흐름으로 했다. 복사는 쿼리 창에서 한다.</li>
 * </ul>
 * 모델을 읽거나 DB에 접속하는 일은 진행 대화상자({@link ProgressDialog})의 작업 스레드에서 한다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/swing-explorer-object-actions.md)
 * - 2026-11-08 미리 보기·트랜잭션 질문·실행 경로({@link #runChange})를 패키지 안에 열어 새 개체 만들기({@link NewObjectCommands})도 같은 길로 실행
 *   (docs/chromite/swing-create-objects.md)
 * - 2026-11-08 새 개체의 암호를 미리 보기에서 가리고 저장하는 동안에만 넣음({@link Secrets}, swing-create-objects.md "새 사용자의 암호")
 * - 2026-11-08 {@link #runChange}를 속성 편집({@link ObjectPropertyEdits})도 씀. 문장이 없는 변경은 빈 미리 보기 대신 알리고 되돌림
 *   (docs/chromite/swing-object-properties.md)
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md)
 * - 2026-11-12 {@link #runChange}: 저장 중 연결이 끊기면 다시 연결만 하고 변경을 다시 실행하지 않음({@code DBExecUtils.tryExecuteReconnectOnly},
 *   앱 변경 #86, docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-11-13 트리에서 끌어 쿼리 창에 이름 넣기({@link #getDragNames}, {@link DragNames}, 앱 변경 #112,
 *   docs/chromite/swing-explorer-object-actions.md "끌어서 이름 넣기")
 * - 2026-11-13 끌어 놓은 이름이 놓는 창에 맞게: 같은 연결의 창이 개체의 DB에 있으면 DB.스키마.개체 이름에서 DB를 뺌({@link DragName}, 앱 변경 #112 검토)
 * - 2026-11-15 삭제 옵션 내용·데이터 파일({@link DeleteOption#CONTENTS}, {@link DeleteOption#DATA_FILES}): 데이터 파일과 연쇄는 내용을 고를 때만
 *   켜짐(Altibase 테이블스페이스, 앱 변경 #126, docs/chromite/altibase.md "테이블스페이스 관리")
 * - 2026-11-16 {@link #runChange}의 스크립트 미리 보기와 열린 트랜잭션 질문이 주인 패널 대신 그 창 가운데에 뜸(다른 확인·알림과 같음,
 *   앱 변경 #132, docs/chromite/swing-create-objects.md "대화상자 크기와 위치")
 * - 2026-11-16 이름 바꾸기·삭제를 종류({@link #appliesRename}, {@link #appliesDelete}, 메뉴에 보임)와 지금 상태({@link #canRename},
 *   {@link #canDelete})로 나눔, 복사·Generate SQL은 해당할 때만 보임(앱 변경 #137, docs/chromite/context-menus.md)
 * - 2026-11-22 Generate SQL 오류 창의 첫 줄: 권한 오류면 권한 문구(앱 변경 #159, docs/chromite/swing-explorer-object-actions.md)
 * - 2026-11-22 개체 변경 실행 오류의 취소 검사를 지움: 오류 창이 사용자의 취소를 스스로 건너뛰고, 남은 변경 버리기는 전처럼 늘 함(앱 변경 #168,
 *   docs/chromite/cancel-busy-connection.md "취소는 오류가 아님")
 * - 2026-11-28 Generate SQL과 {@link #runChange}의 "쿼리 창에서 열기"가 개체를 창에 넘김: 창이 개체의 DB/스키마에서 돈다. 전에는 연결의 기본 DB에서
 *   열려, PostgreSQL에서 다른 데이터베이스 개체의 DROP·DML이 기본 DB의 같은 이름 개체에 닿을 수 있었다
 *   (docs/chromite/swing-sql-editor-session-ui.md "개체에서 연 창의 DB")
 * - 2026-12-01 Generate SQL ▸ DDL(SQL Server 객체 하나, 글이 {@code USE}로 시작)의 창을 {@code openPlacedScript}로 엶: 창이 그 객체의 DB에서 돈다.
 *   전에는 주 세션을 함께 쓰는 창에서 그 {@code USE}가 공유 세션을 옮겼다(앱 변경 #199, docs/chromite/swing-sql-editor-session-ui.md
 *   "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창")
 * - 2026-12-01 {@link #runChange}의 "쿼리 창에서 열기": 바꾸는 개체가 주 세션의 DB/스키마 밖에 있으면(관리자가 그곳으로 가고 돌아오는 문장을 넣는 경우)
 *   {@code openMovingScript}로 엶: 주 세션을 함께 쓰는 창은 자기 세션에서 돈다. 전에는 가운데 문장이 실패하거나 취소되면 공유 세션이 개체의 곳에
 *   남았다. Generate SQL ▸ CALL(SQL Server, 여러 DB의 프로시저)도 같다({@link ObjectScripts.GeneratedScript#leavesPlace}) (앱 변경 #202,
 *   docs/chromite/swing-sql-editor-session-ui.md "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창")
 * - 2026-12-02 데이터베이스·스키마 삭제의 "쿼리 창에서 열기" 창이 지우는 그 곳이 아니라 그것이 든 곳(스키마의 DB, DB면 연결의 기본값)에서 돎
 *   ({@link #getWindowPlace}): 전에는 창의 세션이 지울 DB에서 열려 SQL Server는 3702("currently in use"), PostgreSQL은 "cannot drop the
 *   currently open database"로 실패했다. 자기 세션을 가진 PostgreSQL DB의 삭제 실행도 기본 DB의 문맥에서 함({@code getDropContextObject}):
 *   전에는 삭제 동작이 닫은 그 DB의 세션에서 돌아 "연결이 닫혔습니다"로 실패했다 (앱 변경 #216,
 *   docs/chromite/swing-sql-editor-session-ui.md "지우는 DB·스키마의 미리 보기 창")
 * - 2026-12-02 자기 세션을 가진 PostgreSQL DB(연결의 기본 DB가 아닌 것)의 이름 바꾸기도 연결의 기본 DB의 문맥에서 실행하고 "쿼리 창에서 열기" 창도
 *   기본 DB에서 엶: 삭제의 {@code getDropContextObject}를 {@link #getChangeContextObject}로 이름을 바꿔 함께 씀, {@link #getWindowPlace}가 그 이름 바꾸기도
 *   봄. 전에는 두 길 모두 그 DB의 세션에서 돌아 "current database cannot be renamed"로 실패했다. 실행 전 그 DB의 Chromite 세션은 이름 바꾸기 동작이 닫는다
 *   ({@code PostgreDatabaseManager}) (앱 변경 #227, docs/chromite/swing-explorer-object-actions.md "PostgreSQL 데이터베이스 이름 바꾸기")
 * - 2026-12-15 Script as &gt; DROP To({@link #scriptDrop})와 열 삭제의 종속 개체({@link #findDependents}): SWT 이식 C-11
 *   (앱 변경 360, docs/chromite/swing-explorer-object-actions.md "Script as ▸ DROP 대상", "열 삭제의 종속 개체")
 * - 2026-12-15 트리에 놓은 파일을 메인 창의 파일 열기로 넘김({@link FileDropHandler}): 데이터베이스 파일은 연결이 됨
 *   (앱 변경 375, docs/chromite/swing-frontend.md "데이터베이스 파일 열기")
 * - 2026-12-15 위로 이동·아래로 이동({@link #appliesMove}, {@code getMoveTarget}, {@link #move}; SWT 이식, 앱 변경 368,
 *   docs/chromite/swing-explorer-object-actions.md "열 순서 바꾸기"). 읽기 전용 알림의 제목이 명령의 제목({@link #checkModifiable}):
 *   전에는 이름 바꾸기·이동에서도 "삭제"였다
 * - 2026-12-16 맨 위로 이동·맨 아래로 이동과 여러 개 옮기기({@link #getMoveSiblings}, {@link #getMovedOrder}, {@link #getMoveSteps};
 *   SWT 이식, 앱 변경 426, docs/chromite/swing-explorer-object-actions.md "열 순서 바꾸기"). 관리자에 그 걸음 뒤의 형제 순서를 줌
 * - 2026-12-18 결과 표 머리글에서 끈 열 이름도 {@link DragNames}로 옴(DB 부분 없음): 편집기가 같은 놓기 경로로 넣는다(주석만, 앱 변경 330,
 *   docs/chromite/swing-grid-column-filters.md "열 이름을 편집기로 끌기")
 * - 2026-12-19 삭제 확인(질문·목록), 변경 실패 오류, 이름 바꾸기 질문의 이름에 오버로드된 루틴의 인자 목록을 붙임: 전에는 PostgreSQL
 *   {@code s.f}의 오버로드가 모두 같은 이름이었다 (결함 494, docs/chromite/swing-explorer-object-actions.md "오버로드된 루틴의 이름")
 * - 2026-12-20 {@link #runChange}가 변경이 오류 없이 실행됐는지 돌려줌: 속성 변경이 성공하면 개체의 변경 알림을 낸다
 *   ({@link ObjectPropertyEdits#apply}, 결함 550, docs/chromite/swing-object-properties.md "저장 뒤 다른 보기")
 * - 2026-12-26 확인 질문에 연결 이름을 입력하는 줄({@link ConnectionNameRow}, 그런 연결 유형에서만) (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 회사 정책으로 읽기 전용인 연결은 정책을 말하는 글로 거절 (작업 738, docs/chromite/company-policy.md)
 * - 2026-12-27 {@link #runChange}가 여러 문장 사이에서 취소되면 적용한 문장과 하지 않은 문장을 알림. 전에는 다 된 것처럼 끝났다 (작업 837,
 *   docs/chromite/swing-explorer-object-actions.md "실행 중 취소")
 * - 2026-12-27 {@link #runChange}가 여러 문장 가운데서 실패해도 적용한 문장과 하지 않은 문장을 알림. 전에는 실패한 개체의 이름만 보였다 (작업 844,
 *   docs/chromite/swing-explorer-object-actions.md "실행 중 실패")
 * - 2026-12-27 서버가 멈춘 문장(시간 한도, KILL QUERY)은 적용되었는지 알 수 없다고 하지 않음 (작업 879,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 취소된 문장이 적용되었는지 모르면 하나뿐이어도 그렇다고 알림
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-28 {@link #runChange}가 문장을 보내기 전에 테이블이 서버에서도 그 테이블인지 물음({@link #checkTablesOnServer}). 다른 곳에서 이름을
 *   바꾼 테이블을 옛 이름으로 지우면 그 이름의 다른 테이블이 지워졌다 (작업 1093, docs/chromite/swing-explorer-object-actions.md
 *   "바꿀 테이블을 서버에 묻기")
 * - 2026-12-29 삭제와 이름 바꾸기는 읽은 뒤 바뀐 테이블을 거절함({@link #checkTablesOnServer}). MySQL, MariaDB, SQLite에는 객체 번호가 없어, 열을 읽지 않은
 *   테이블의 이름을 넘겨받은 다른 테이블이 지워졌다 (작업 1112, docs/chromite/swing-explorer-object-actions.md "바꿀 테이블을 서버에 묻기")
 * - 2026-12-29 끌기에 이름과 함께 개체를 실음({@link DragNames#getObjects}): 쿼리 디자이너가 놓은 테이블을 앎 (docs/chromite/query-designer.md)
 */
final class ExplorerObjectCommands {

    private static final Log log = Log.getLog(ExplorerObjectCommands.class);

    /**
     * Rows of the object list in the delete confirmation before it scrolls.
     */
    private static final int DELETE_LIST_ROWS = 10;

    /**
     * Marks names dragged from Object Explorer or a result grid header ({@link DragNames}); JVM-local, so it never reaches
     * another application.
     * Null if the flavor cannot be created (then nothing is dragged).
     */
    @Nullable
    static final DataFlavor DRAG_FLAVOR = createDragFlavor();

    /**
     * Options of the delete confirmation, offered when the object manager supports them (SWT
     * {@code NavigatorObjectsDeleter.Option}). In the dialog's order: a tablespace's contents come first, because its data
     * files and cascade are possible only with them ({@link #CONTENTS}).
     */
    private enum DeleteOption {
        CONTENTS(DBEObjectMaker.FEATURE_DELETE_CONTENTS, DBEObjectManager.OPTION_DELETE_CONTENTS,
            NavigatorMessages.navigator_delete_contents, NavigatorMessages.navigator_delete_contents_tip),
        DATA_FILES(DBEObjectMaker.FEATURE_DELETE_DATA_FILES, DBEObjectManager.OPTION_DELETE_DATA_FILES,
            NavigatorMessages.navigator_delete_data_files, NavigatorMessages.navigator_delete_data_files_tip),
        CASCADE(DBEObjectMaker.FEATURE_DELETE_CASCADE, DBEObjectManager.OPTION_DELETE_CASCADE,
            NavigatorMessages.navigator_delete_cascade, NavigatorMessages.navigator_delete_cascade_tip),
        CLOSE_EXISTING_CONNECTIONS(DBEObjectMaker.FEATURE_CLOSE_EXISTING_CONNECTIONS, DBEObjectManager.OPTION_CLOSE_EXISTING_CONNECTIONS,
            NavigatorMessages.navigator_delete_close_connections, NavigatorMessages.navigator_delete_close_connections_tip);

        private final long feature;
        private final String optionKey;
        private final String label;
        private final String tip;

        DeleteOption(long feature, @NotNull String optionKey, @NotNull String label, @NotNull String tip) {
            this.feature = feature;
            this.optionKey = optionKey;
            this.label = label;
            this.tip = tip;
        }

        boolean isSupported(@NotNull DBEObjectMaker<?, ?> maker, @Nullable DBPDataSource dataSource) {
            return dataSource != null && (maker.getMakerOptions(dataSource) & feature) != 0;
        }
    }

    /**
     * One object's pending change: its own atomic command context, the options its persist actions read and the new
     * object's secrets (null when it has none).
     */
    record Change(
        @NotNull DBSObject object,
        @NotNull DBECommandContext context,
        @NotNull Map<String, Object> options,
        @Nullable Secrets secrets
    ) {
        Change(@NotNull DBSObject object, @NotNull DBECommandContext context, @NotNull Map<String, Object> options) {
            this(object, context, options, null);
        }
    }

    /**
     * Secret values (passwords) of a new object. While the script is built the object holds masked values, so the
     * preview, copy and "Open in query window" never show them; the real values are in the object only during the save.
     */
    interface Secrets {
        /**
         * Puts the real values into the object; job thread, right before the save.
         */
        void reveal(@NotNull DBSObject object) throws DBException;

        /**
         * Removes the values from the object after the save, whether it succeeded or not.
         */
        void clear(@NotNull DBSObject object);
    }

    /**
     * Changes of one command with their script, built in a job.
     *
     * @param ddlCommits  the database commits DDL statements at once
     * @param leavesPlace an object is elsewhere than the session the script was made with ({@link #isElsewhere})
     * @param place       where the "Open in query window" window runs ({@link #getWindowPlace}), null for the connection's default
     * @param statements  the statements of each change as the script shows them (a new object's secrets masked), without comments
     */
    private record PreparedChange(
        @NotNull List<Change> changes,
        @NotNull String script,
        boolean ddlCommits,
        boolean leavesPlace,
        @Nullable DBSObject place,
        @NotNull List<List<DBEPersistAction>> statements
    ) {
    }

    /**
     * What a canceled or failed change left: the script of the statements that stay in the database and of those that do not.
     *
     * @param unknown it is not known whether the first of those that do not was applied
     */
    private record PartialChange(@NotNull String appliedScript, @NotNull String notAppliedScript, boolean unknown) {
    }

    @FunctionalInterface
    interface ChangeBuilder {
        /**
         * Adds the commands; job thread.
         */
        void addCommands(@NotNull DBRProgressMonitor monitor, @NotNull List<Change> changes) throws DBException;
    }

    private final Component owner;
    private final Supplier<List<DBNNode>> selection;
    private final ObjectExplorerPanel.QueryWindows queryWindows;
    private final Action copyNameAction;
    private final Action copyQualifiedNameAction;
    private final Map<Move, Action> moveActions = new EnumMap<>(Move.class);
    private final JMenu generateSqlMenu = new JMenu(NavigatorMessages.navigator_generate_sql);
    private final JMenu dropToMenu = new JMenu(NavigatorMessages.navigator_drop_to);

    /**
     * @param selection the selected navigator nodes (several with multi-select)
     */
    ExplorerObjectCommands(
        @NotNull Component owner,
        @NotNull Supplier<List<DBNNode>> selection,
        @NotNull ObjectExplorerPanel.QueryWindows queryWindows
    ) {
        this.owner = owner;
        this.selection = selection;
        this.queryWindows = queryWindows;
        copyNameAction = new AbstractAction(NavigatorMessages.navigator_copy_name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                copyNames(false);
            }
        };
        copyNameAction.putValue(Action.SHORT_DESCRIPTION, NavigatorMessages.navigator_copy_name_tip);
        copyNameAction.putValue(Action.ACCELERATOR_KEY, UiKeys.command(KeyEvent.VK_C));
        copyQualifiedNameAction = new AbstractAction(NavigatorMessages.navigator_copy_qualified_name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                copyNames(true);
            }
        };
        copyQualifiedNameAction.putValue(Action.SHORT_DESCRIPTION, NavigatorMessages.navigator_copy_qualified_name_tip);
        copyQualifiedNameAction.putValue(Action.ACCELERATOR_KEY, UiKeys.command(KeyEvent.VK_C, InputEvent.SHIFT_DOWN_MASK));
        addMoveAction(Move.TOP, NavigatorMessages.navigator_move_top, NavigatorMessages.navigator_move_top_tip);
        addMoveAction(Move.UP, NavigatorMessages.navigator_move_up, NavigatorMessages.navigator_move_up_tip);
        addMoveAction(Move.DOWN, NavigatorMessages.navigator_move_down, NavigatorMessages.navigator_move_down_tip);
        addMoveAction(Move.BOTTOM, NavigatorMessages.navigator_move_bottom, NavigatorMessages.navigator_move_bottom_tip);
        generateSqlMenu.setToolTipText(NavigatorMessages.navigator_generate_sql_tip);
        JMenuItem dropToWindow = new JMenuItem(CoreMessages.explorer_new_query_window);
        dropToWindow.addActionListener(e -> scriptDrop(false));
        dropToMenu.add(dropToWindow);
        JMenuItem dropToClipboard = new JMenuItem(CoreMessages.explorer_clipboard);
        dropToClipboard.addActionListener(e -> scriptDrop(true));
        dropToMenu.add(dropToClipboard);
    }

    @NotNull
    Action getCopyNameAction() {
        return copyNameAction;
    }

    @NotNull
    Action getCopyQualifiedNameAction() {
        return copyQualifiedNameAction;
    }

    private void addMoveAction(@NotNull Move move, @NotNull String name, @NotNull String tip) {
        Action action = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                move(move, name);
            }
        };
        action.putValue(Action.SHORT_DESCRIPTION, tip);
        moveActions.put(move, action);
    }

    /**
     * Move to Top, Move Up, Move Down and Move to Bottom, in this (the menu's) order.
     */
    @NotNull
    List<Action> getMoveActions() {
        return List.copyOf(moveActions.values());
    }

    @NotNull
    JMenu getGenerateSqlMenu() {
        return generateSqlMenu;
    }

    /**
     * The "DROP To" submenu of "Script as".
     */
    @NotNull
    JMenu getDropToMenu() {
        return dropToMenu;
    }

    /**
     * The tree's transfer handler: Ctrl+C (the tree's own copy key) and Edit &gt; Copy copy the plain names of the
     * selected objects, as Copy Name does. A drag gives the names a query needs ({@link #getDragNames}), marked with
     * {@link #DRAG_FLAVOR}; nothing is ever moved. Files dropped on the tree go to the main window ({@link FileDropHandler}).
     */
    @NotNull
    TransferHandler createTransferHandler() {
        return new TransferHandler() {
            // True while a drag starts: the drag gesture creates the transferable inside exportAsDrag (TransferHandler.DragHandler)
            private boolean dragging;

            @Override
            public int getSourceActions(JComponent c) {
                return COPY;
            }

            @Override
            public void exportAsDrag(JComponent comp, InputEvent e, int action) {
                dragging = true;
                try {
                    super.exportAsDrag(comp, e, action);
                } finally {
                    dragging = false;
                }
            }

            @Nullable
            @Override
            protected Transferable createTransferable(JComponent c) {
                if (dragging) {
                    return DRAG_FLAVOR == null ? null : getDragNames(selection.get());
                }
                String names = getNames(selection.get(), false);
                return names == null ? null : new StringSelection(names);
            }

            @Override
            public boolean canImport(TransferSupport support) {
                // Files dropped on the tree open as on the main window: a database file shows its connection here
                return FileDropHandler.acceptsFiles(support);
            }

            @Override
            public boolean importData(TransferSupport support) {
                return FileDropHandler.importFiles(support);
            }
        };
    }

    /**
     * One dragged name.
     *
     * @param fullName           the qualified name, as Copy Qualified Name gives it
     * @param nameWithoutCatalog the name without its database when the full name is database.schema.object, else null
     * @param catalog            the object's database (with {@code nameWithoutCatalog})
     * @param container          the object's connection (with {@code nameWithoutCatalog})
     */
    record DragName(
        @NotNull String fullName,
        @Nullable String nameWithoutCatalog,
        @Nullable String catalog,
        @Nullable DBPDataSourceContainer container
    ) {
    }

    /**
     * Names dragged from the tree: the full names as plain text for any drop target, and {@link #DRAG_FLAVOR} (this object)
     * so that the query editor knows the drop comes from Object Explorer and picks the names for its own window.
     * Result grid column names dragged out of the header come as these too ({@code ResultSetViewerPanel.createColumnNames},
     * without a database part), so the editor drops them on the same path.
     */
    static final class DragNames extends StringSelection {
        private final List<DragName> names;
        private final List<DBSObject> objects;

        /**
         * @param objects the objects of the names, for drop targets that take tables; empty for names of no object
         */
        DragNames(@NotNull List<DragName> names, @NotNull List<DBSObject> objects) {
            super(getText(names, null, null));
            this.names = names;
            this.objects = objects;
        }

        @NotNull
        List<DBSObject> getObjects() {
            return objects;
        }

        /**
         * The names for a query window, joined by ", ": a name loses its database when the window is on the object's
         * connection and its current database is the object's database. Null window values give the full names.
         */
        @NotNull
        String getText(@Nullable DBPDataSourceContainer windowContainer, @Nullable String windowCatalog) {
            return getText(names, windowContainer, windowCatalog);
        }

        @NotNull
        private static String getText(@NotNull List<DragName> names, @Nullable DBPDataSourceContainer windowContainer, @Nullable String windowCatalog) {
            List<String> text = new ArrayList<>(names.size());
            for (DragName name : names) {
                boolean sameDatabase = name.nameWithoutCatalog() != null && windowContainer != null && name.container() == windowContainer
                    && name.catalog() != null && name.catalog().equals(windowCatalog);
                text.add(sameDatabase ? name.nameWithoutCatalog() : name.fullName());
            }
            return String.join(", ", text); //$NON-NLS-1$
        }

        @Override
        public DataFlavor[] getTransferDataFlavors() {
            return ArrayUtils.add(DataFlavor.class, super.getTransferDataFlavors(), DRAG_FLAVOR);
        }

        @Override
        public boolean isDataFlavorSupported(DataFlavor flavor) {
            return DRAG_FLAVOR.equals(flavor) || super.isDataFlavorSupported(flavor);
        }

        @NotNull
        @Override
        public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException, IOException {
            return DRAG_FLAVOR.equals(flavor) ? this : super.getTransferData(flavor);
        }
    }

    @Nullable
    private static DataFlavor createDragFlavor() {
        try {
            return new DataFlavor(DataFlavor.javaJVMLocalObjectMimeType + ";class=" + DragNames.class.getName(), "Object Explorer names", //$NON-NLS-1$ //$NON-NLS-2$
                DragNames.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            log.error("No Object Explorer drag flavor", e); //$NON-NLS-1$
            return null;
        }
    }

    /**
     * Shows and enables the commands for the selection and rebuilds the Generate SQL menu (shown when a generator applies
     * to the selected objects, {@link ContextMenus}). EDT, model data in memory only.
     */
    void update(@NotNull List<DBNNode> nodes) {
        ContextMenus.set(copyNameAction, getNames(nodes, false) != null, true);
        ContextMenus.set(copyQualifiedNameAction, getObjects(nodes) != null, true);
        boolean appliesMove = nodes.stream().anyMatch(ExplorerObjectCommands::appliesMove);
        List<DBSObject> objects = getObjects(nodes);
        List<DBSObject> siblings = getMoveSiblings(nodes);
        moveActions.forEach((move, action) -> ContextMenus.set(action, appliesMove,
            siblings != null && objects != null && !getMovedOrder(siblings, objects, move).equals(siblings)));
        generateSqlMenu.removeAll();
        DBPDataSourceContainer container = objects == null ? null : getContainer(objects);
        if (objects != null && container != null) {
            int lastGroup = 0;
            for (SQLGeneratorDescriptor generator : ObjectScripts.getGenerators(objects)) {
                // Groups as the SWT menu: table statements, then routines and DDL (order 1000 and up)
                int group = generator.getOrder() / 1000;
                if (group > lastGroup && generateSqlMenu.getItemCount() > 0) {
                    generateSqlMenu.addSeparator();
                }
                lastGroup = group;
                JMenuItem item = new JMenuItem(generator.getLabel());
                item.setToolTipText(generator.getDescription());
                item.addActionListener(e -> generateSql(generator, objects, container));
                generateSqlMenu.add(item);
            }
        }
        ContextMenus.set(generateSqlMenu, generateSqlMenu.getItemCount() > 0, true);
        // One object, as the other Script as commands
        List<DBNNode> single = nodes.size() == 1 ? nodes : List.of();
        ContextMenus.set(dropToMenu, appliesDelete(single), canDelete(single));
    }

    //////////////////////////////////////////////////////////
    // Copy names

    private void copyNames(boolean qualified) {
        String names = getNames(selection.get(), qualified);
        if (names != null) {
            DBWorkbench.getPlatformUI().copyTextToClipboard(names, false);
        }
    }

    /**
     * Names a drag of the nodes inserts into a query: the qualified names (as Copy Qualified Name; a column's is its
     * quoted name), the columns of a Columns folder in their place. Null if a node is not a database object or a folder's
     * columns are not read yet: reading them may query the database, and the drag starts on the event thread.
     */
    @Nullable
    private static DragNames getDragNames(@NotNull List<DBNNode> nodes) {
        List<DBNNode> named = new ArrayList<>();
        for (DBNNode node : nodes) {
            if (node instanceof DBNDatabaseFolder folder && folder.getChildrenClass() != null
                && DBSEntityAttribute.class.isAssignableFrom(folder.getChildrenClass())) {
                // Only the children in memory, as DataTransferObjects reads a folder
                DBNNode[] columns;
                try {
                    columns = folder.needsInitialization() ? null : folder.getChildren(new LocalCacheProgressMonitor(new VoidProgressMonitor()));
                } catch (DBException e) {
                    log.debug("Cannot read the columns of " + folder.getNodeDisplayName(), e); //$NON-NLS-1$
                    return null;
                }
                if (columns == null) {
                    return null;
                }
                named.addAll(List.of(columns));
            } else {
                named.add(node);
            }
        }
        List<DragName> names = new ArrayList<>();
        List<DBSObject> objects = new ArrayList<>();
        for (DBNNode node : named) {
            DBSObject object = getObject(node);
            if (object == null) {
                return null;
            }
            names.add(createDragName(object));
            objects.add(object);
        }
        return names.isEmpty() ? null : new DragNames(names, objects);
    }

    /**
     * The object's full name and, when that name is database.schema.object (SQL Server, Generic engines with catalogs and
     * schemas), the schema.object name. Both come from the same quoting function; the full name is compared with the
     * database.schema.object form instead of cutting text, so other name forms (MySQL database.table, a SQL Server
     * procedure's schema.name, a schema itself, a column) keep their full name.
     */
    @NotNull
    private static DragName createDragName(@NotNull DBSObject object) {
        String fullName = DBUtils.getObjectFullName(object, DBPEvaluationContext.DML);
        DBPDataSource dataSource = object.getDataSource();
        DBSCatalog catalog = DBUtils.getParentOfType(DBSCatalog.class, object);
        DBSSchema schema = DBUtils.getParentOfType(DBSSchema.class, object);
        if (dataSource != null && catalog != null && schema != null && DBUtils.getParentOfType(DBSCatalog.class, schema) == catalog
            && fullName.equals(DBUtils.getFullQualifiedName(dataSource, catalog, schema, object))) {
            return new DragName(fullName, DBUtils.getFullQualifiedName(dataSource, schema, object), catalog.getName(), dataSource.getContainer());
        }
        return new DragName(fullName, null, null, null);
    }

    /**
     * Names of the nodes, one per line; null if there is none. Qualified names exist for database objects only (null if
     * another node is selected); other nodes (connections, folders) give their text in the tree.
     */
    @Nullable
    private static String getNames(@NotNull List<DBNNode> nodes, boolean qualified) {
        List<String> names = new ArrayList<>();
        for (DBNNode node : nodes) {
            DBSObject object = getObject(node);
            if (qualified) {
                if (object == null) {
                    return null;
                }
                names.add(DBUtils.getObjectFullName(object, DBPEvaluationContext.DML));
            } else {
                String name = object == null ? null : object.getName();
                // An unnamed return value parameter shows its tree text
                names.add(CommonUtils.isEmpty(name) ? ObjectExplorerPanel.getNodeText(node) : name);
            }
        }
        return names.isEmpty() ? null : String.join(System.lineSeparator(), names);
    }

    //////////////////////////////////////////////////////////
    // Generate SQL

    private void generateSql(
        @NotNull SQLGeneratorDescriptor generator,
        @NotNull List<DBSObject> objects,
        @NotNull DBPDataSourceContainer container
    ) {
        ObjectScripts.GeneratedScript script;
        try {
            script = ProgressDialog.runTask(NavigatorMessages.navigator_generate_sql + " - " + generator.getLabel(), //$NON-NLS-1$
                monitor -> ObjectScripts.generate(monitor, generator, objects));
        } catch (DBInterruptedException e) {
            return;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(NavigatorMessages.navigator_generate_sql, ObjectScripts.errorMessage(e, NavigatorMessages.navigator_generate_sql_error), e);
            return;
        }
        if (script.place() != null && script.leavesPlace()) {
            // The script moves its session to several databases (SQL Server CALL of procedures of several databases)
            queryWindows.openMovingScript(container, script.place(), script.text());
        } else if (script.place() != null) {
            // The script moves its session to the object's database (SQL Server USE): every run of the window happens there
            queryWindows.openPlacedScript(container, script.place(), script.text());
        } else {
            // Several objects of one connection: the window runs where the first one is (a script can run in one database only)
            queryWindows.openScript(container, objects.getFirst(), script.text(), 0, false);
        }
    }

    //////////////////////////////////////////////////////////
    // Rename

    /**
     * True if Rename applies to the kind of node: a database object in a folder or container whose kind has an object
     * renamer ({@link DBEObjectRenamer}). Whether this object can be renamed now is {@link #canRename}.
     */
    static boolean appliesRename(@Nullable DBNNode node) {
        DBSObject object = getObject(node);
        return object != null && node.getParentNode() instanceof DBNContainer && getRenamer(object) != null;
    }

    /**
     * True if the node is a saved database object that its object manager can rename ({@link DBEObjectRenamer}) now (a
     * manager refuses system objects, for example).
     */
    static boolean canRename(@Nullable DBNNode node) {
        DBSObject object = getEditableObject(node);
        DBEObjectRenamer<DBSObject> renamer = object == null ? null : getRenamer(object);
        return renamer != null && renamer.canRenameObject(object);
    }

    /**
     * Asks the new name, shows the script and renames the object (SWT {@code NavigatorHandlerObjectRename}).
     */
    void rename(@NotNull DBNNode node) {
        DBSObject object = getEditableObject(node);
        DBEObjectRenamer<DBSObject> renamer = object == null ? null : getRenamer(object);
        String title = NLS.bind(NavigatorMessages.navigator_rename_title, node.getNodeTypeLabel());
        if (renamer == null || !checkModifiable(List.of(object), title)) {
            return;
        }
        String oldName = object.getName();
        Object input = JOptionPane.showInputDialog(SwingUtilities.getWindowAncestor(owner),
            NLS.bind(NavigatorMessages.navigator_rename_prompt, ObjectExplorerPanel.addOverloadArguments(object, oldName)), title,
            JOptionPane.PLAIN_MESSAGE, null, null, oldName);
        String newName = input == null ? null : input.toString().trim();
        if (CommonUtils.isEmpty(newName) || newName.equals(oldName)) {
            return;
        }
        runChange(title, object.getDataSource().getContainer(), NavigatorMessages.navigator_rename_error, (monitor, changes) -> {
            DBECommandContext context = createCommandContext(getChangeContextObject(object));
            // Options of the command (the SWT handler passes its UI source); the persist actions get none, as in SWT
            Map<String, Object> commandOptions = new HashMap<>();
            commandOptions.put(DBEObjectManager.OPTION_UI_SOURCE, this);
            changes.add(new Change(object, context, new HashMap<>()));
            renamer.renameObject(context, object, commandOptions, newName);
        });
    }

    //////////////////////////////////////////////////////////
    // Move to top / up / down / to bottom

    /**
     * Where the move commands put the selected objects (SWT {@code NavigatorHandlerObjectMove}'s four commands).
     */
    private enum Move {
        TOP(true), UP(true), DOWN(false), BOTTOM(false);

        /**
         * The objects move towards the first place.
         */
        private final boolean upwards;

        Move(boolean upwards) {
            this.upwards = upwards;
        }
    }

    /**
     * One object's move in a move of the selected objects ({@link #getMoveSteps}).
     *
     * @param order    the siblings in their order after this step, which the reorderer writes its statement from
     * @param position the new position: that of the sibling whose place the object takes, in the positions the steps
     *                 before leave, which the model takes after the save
     */
    private record MoveStep(@NotNull DBSObject object, @NotNull List<DBSObject> order, int position) {
    }

    /**
     * True if the move commands apply to the kind of node: an ordered database object in a folder or container whose
     * kind has an object reorderer ({@link DBEObjectReorderer}: MySQL/MariaDB and Firebird columns). Whether the selection
     * can move now is {@link #getMoveSiblings} and {@link #getMovedOrder}.
     */
    private static boolean appliesMove(@Nullable DBNNode node) {
        DBSObject object = getObject(node);
        return object instanceof DBPOrderedObject && node.getParentNode() instanceof DBNContainer && getReorderer(object) != null;
    }

    /**
     * The siblings of the selected objects in their order, if they can move together: saved ordered objects of one kind
     * under the same parent node (the columns of one table), each edited by its manager (not a view's column) and given more
     * than one place (minimum and maximum position not the same). Null otherwise.
     * The range is not compared with the siblings' positions, which may be past the maximum when the positions have gaps.
     * In-memory model data only.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    private static List<DBSObject> getMoveSiblings(@NotNull List<DBNNode> nodes) {
        List<DBSObject> siblings = null;
        for (DBNNode node : nodes) {
            DBSObject object = getEditableObject(node);
            DBEObjectReorderer<DBSObject> reorderer = object instanceof DBPOrderedObject ? getReorderer(object) : null;
            if (reorderer == null || node.getParentNode() != nodes.getFirst().getParentNode()
                || reorderer instanceof DBEObjectEditor<?> && !((DBEObjectEditor<DBSObject>) reorderer).canEditObject(object)
                || reorderer.getMinimumOrdinalPosition(object) >= reorderer.getMaximumOrdinalPosition(object)) {
                return null;
            }
            if (siblings == null) {
                siblings = getSiblings(node, object);
            }
            if (!siblings.contains(object)) {
                // Another kind of object under the same node
                return null;
            }
        }
        return siblings;
    }

    /**
     * The siblings' order after the move: Move to Top / Move to Bottom gather the selected objects at that end, Move Up /
     * Move Down move each run of selected objects one place, past the object before / after it (a run at that end stays).
     * The selected objects keep their order among themselves, and so do the others.
     */
    @NotNull
    private static List<DBSObject> getMovedOrder(@NotNull List<DBSObject> siblings, @NotNull Collection<DBSObject> selected, @NotNull Move move) {
        List<DBSObject> order = new ArrayList<>(siblings);
        switch (move) {
            case TOP, BOTTOM -> {
                List<DBSObject> moved = new ArrayList<>(siblings);
                moved.retainAll(selected);
                order.removeAll(moved);
                order.addAll(move == Move.TOP ? 0 : order.size(), moved);
            }
            // The object before a run changes places with each of its objects in turn, so it ends up after the run
            case UP -> {
                for (int i = 1; i < order.size(); i++) {
                    if (selected.contains(order.get(i)) && !selected.contains(order.get(i - 1))) {
                        Collections.swap(order, i - 1, i);
                    }
                }
            }
            case DOWN -> {
                for (int i = order.size() - 2; i >= 0; i--) {
                    if (selected.contains(order.get(i)) && !selected.contains(order.get(i + 1))) {
                        Collections.swap(order, i, i + 1);
                    }
                }
            }
        }
        return order;
    }

    /**
     * The moves of single objects that give {@link #getMovedOrder}, one per object whose place changes. The model's
     * positions change only after the save, and its reorder reflector shifts the siblings between the position the object
     * had when its command was made and the new one. So no step may shift an object that has not moved yet: upward moves
     * go from the top object down, downward moves from the bottom one up, each straight to its last place. The positions
     * are followed as the reflector changes them, so that each step's new position is the one its target has then.
     */
    @NotNull
    private static List<MoveStep> getMoveSteps(@NotNull List<DBSObject> siblings, @NotNull Collection<DBSObject> selected, @NotNull Move move) {
        List<DBSObject> moved = getMovedOrder(siblings, selected, move);
        List<DBSObject> order = new ArrayList<>(siblings);
        Map<DBSObject, Integer> positions = new IdentityHashMap<>();
        for (DBSObject sibling : siblings) {
            positions.put(sibling, ((DBPOrderedObject) sibling).getOrdinalPosition());
        }
        List<DBSObject> objects = new ArrayList<>(siblings);
        objects.retainAll(selected);
        if (!move.upwards) {
            Collections.reverse(objects);
        }
        List<MoveStep> steps = new ArrayList<>();
        for (DBSObject object : objects) {
            int from = order.indexOf(object);
            int to = moved.indexOf(object);
            if (from == to) {
                continue;
            }
            int oldPosition = positions.get(object);
            int newPosition = positions.get(order.get(to));
            // As the reorder reflector of the object's manager (SQLObjectEditor) does after the save
            for (DBSObject sibling : order) {
                int position = positions.get(sibling);
                if (sibling == object) {
                    continue;
                }
                if (newPosition < oldPosition && position >= newPosition && position < oldPosition) {
                    positions.put(sibling, position + 1);
                } else if (newPosition > oldPosition && position <= newPosition && position > oldPosition) {
                    positions.put(sibling, position - 1);
                }
            }
            positions.put(object, newPosition);
            order.remove(from);
            order.add(to, object);
            steps.add(new MoveStep(object, List.copyOf(order), newPosition));
        }
        return steps;
    }

    /**
     * The objects of the object's kind under its parent node, in their order (the reorderer shifts their positions), as
     * SWT collects them. Only children already read: the node is shown, so its parent's children are in memory.
     */
    @NotNull
    private static List<DBSObject> getSiblings(@NotNull DBNNode node, @NotNull DBSObject object) {
        List<DBSObject> siblings = new ArrayList<>();
        DBNNode[] children = null;
        try {
            if (node.getParentNode() instanceof DBNDatabaseNode parent && !parent.needsInitialization()) {
                children = parent.getChildren(new LocalCacheProgressMonitor(new VoidProgressMonitor()));
            }
        } catch (DBException e) {
            log.debug("Cannot read the siblings of " + object.getName(), e); //$NON-NLS-1$
        }
        for (DBNNode child : ArrayUtils.safeArray(children)) {
            DBSObject sibling = getObject(child);
            if (sibling instanceof DBPOrderedObject && sibling.getClass() == object.getClass()) {
                siblings.add(sibling);
            }
        }
        siblings.sort(Comparator.comparingInt(sibling -> ((DBPOrderedObject) sibling).getOrdinalPosition()));
        return siblings;
    }

    /**
     * Shows the script and moves the selected objects (SWT {@code NavigatorHandlerObjectMove}): one change per step
     * ({@link #getMoveSteps}), all in one preview.
     *
     * @param title the command's name
     */
    private void move(@NotNull Move move, @NotNull String title) {
        List<DBNNode> nodes = selection.get();
        List<DBSObject> siblings = getMoveSiblings(nodes);
        List<DBSObject> objects = getObjects(nodes);
        List<MoveStep> steps = siblings == null || objects == null ? List.of() : getMoveSteps(siblings, objects, move);
        if (steps.isEmpty() || !checkModifiable(objects, title)) {
            return;
        }
        DBEObjectReorderer<DBSObject> reorderer = getReorderer(objects.getFirst());
        runChange(title, objects.getFirst().getDataSource().getContainer(), NavigatorMessages.navigator_move_error, (monitor, changes) -> {
            for (MoveStep step : steps) {
                DBECommandContext context = createCommandContext(getChangeContextObject(step.object()));
                changes.add(new Change(step.object(), context, new HashMap<>()));
                reorderer.setObjectOrdinalPosition(context, step.object(), step.order(), step.position());
            }
        });
    }

    //////////////////////////////////////////////////////////
    // Delete

    /**
     * True if Delete applies to the kind of every node: a database object in a folder or container whose kind has an
     * object maker ({@link DBEObjectMaker}). Whether they can be deleted now (saved, allowed by the manager, one
     * connection) is {@link #canDelete}.
     */
    static boolean appliesDelete(@NotNull List<DBNNode> nodes) {
        for (DBNNode node : nodes) {
            DBSObject object = getObject(node);
            if (object == null || !(node.getParentNode() instanceof DBNContainer) || getMaker(object) == null) {
                return false;
            }
        }
        return !nodes.isEmpty();
    }

    /**
     * True if every node is a saved database object of one connection that its object manager can delete.
     */
    static boolean canDelete(@NotNull List<DBNNode> nodes) {
        List<DBSObject> objects = new ArrayList<>();
        for (DBNNode node : nodes) {
            DBSObject object = getEditableObject(node);
            DBEObjectMaker<DBSObject, ?> maker = object == null ? null : getMaker(object);
            if (maker == null || !maker.canDeleteObject(object)) {
                return false;
            }
            objects.add(object);
        }
        return !objects.isEmpty() && getContainer(objects) != null;
    }

    /**
     * Confirms (object list, options), shows the script and deletes the selected objects (SWT
     * {@code NavigatorHandlerObjectDelete}).
     */
    void delete(@NotNull List<DBNNode> nodes) {
        List<DBNNode> targets = new ArrayList<>();
        List<DBSObject> objects = new ArrayList<>();
        for (DBNNode node : nodes) {
            DBSObject object = getEditableObject(node);
            if (object != null && getMaker(object) != null) {
                targets.add(node);
                objects.add(object);
            }
        }
        if (objects.isEmpty()) {
            return;
        }
        DBPDataSourceContainer container = getContainer(objects);
        if (container == null) {
            JOptionPane.showMessageDialog(SwingUtilities.getWindowAncestor(owner), NavigatorMessages.navigator_delete_different_connections,
                NavigatorMessages.navigator_delete_title, JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!checkModifiable(objects, NavigatorMessages.navigator_delete_title)) {
            return;
        }
        Map<DBSObject, DBNNode> dependents = findDependents(objects);
        if (dependents == null) {
            return;
        }
        Set<DeleteOption> enabledOptions = confirmDelete(targets, objects, dependents, container);
        if (enabledOptions == null) {
            return;
        }
        // The dependent objects first: a database may refuse to drop a column that a key or an index still uses (SQL Server)
        List<DBSObject> dropped = new ArrayList<>(dependents.keySet());
        dropped.addAll(objects);
        runChange(NavigatorMessages.navigator_delete_title, container, NavigatorMessages.navigator_delete_error, createDeleteBuilder(dropped, enabledOptions));
    }

    /**
     * Adds the delete command of each object to its own atomic context, with the options its manager supports.
     */
    @NotNull
    private static ChangeBuilder createDeleteBuilder(@NotNull List<DBSObject> objects, @NotNull Set<DeleteOption> enabledOptions) {
        return (monitor, changes) -> {
            for (DBSObject object : objects) {
                DBEObjectMaker<DBSObject, ?> maker = getMaker(object);
                if (maker == null) {
                    continue;
                }
                // The persist actions read the options (DROP ... CASCADE); only those this object's manager supports
                Map<String, Object> options = new HashMap<>();
                for (DeleteOption option : enabledOptions) {
                    if (option.isSupported(maker, object.getDataSource())) {
                        options.put(option.optionKey, Boolean.TRUE);
                    }
                }
                DBECommandContext context = createCommandContext(getChangeContextObject(object));
                changes.add(new Change(object, context, options));
                maker.deleteObject(context, object, options);
            }
        };
    }

    /**
     * The objects that use the deleted columns (keys, foreign keys, indexes; SWT {@code confirmDependenciesDelete}), with
     * their nodes, in the order they are dropped. Read in a job when a column's manager knows them
     * ({@link DBEObjectWithDependencies}); empty for other objects.
     *
     * @return null if the user canceled the reading
     */
    @Nullable
    private static Map<DBSObject, DBNNode> findDependents(@NotNull List<DBSObject> objects) {
        if (objects.stream().noneMatch(object -> object instanceof DBSEntityAttribute && getMaker(object) instanceof DBEObjectWithDependencies)) {
            return Map.of();
        }
        try {
            return ProgressDialog.runTask(NavigatorMessages.navigator_delete_dependents_progress, monitor -> readDependents(monitor, objects));
        } catch (DBInterruptedException e) {
            return null;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(NavigatorMessages.navigator_delete_title, null, e);
            return null;
        }
    }

    /**
     * Job thread: the dependents of the columns, as SWT collects them. An index that a dependent key already covers is
     * left out (dropping the key drops it on the server). Foreign keys come first, indexes last, so that no statement
     * drops what a later one still needs. A dependent without a navigator node or that its manager cannot delete is left
     * out, as SWT does; the database then tells if it still blocks the column.
     */
    @NotNull
    private static Map<DBSObject, DBNNode> readDependents(@NotNull DBRProgressMonitor monitor, @NotNull List<DBSObject> objects) {
        Set<DBSObject> found = new LinkedHashSet<>();
        for (DBSObject object : objects) {
            if (object instanceof DBSEntityAttribute && getMaker(object) instanceof DBEObjectWithDependencies manager) {
                try {
                    found.addAll(manager.getDependentObjectsList(monitor, object));
                } catch (DBException e) {
                    // As SWT: the column is deleted without the list
                    log.debug("Cannot read the dependent objects of " + object.getName(), e); //$NON-NLS-1$
                }
            }
        }
        objects.forEach(found::remove);
        removeIndexesOfKeys(monitor, found);
        List<DBSObject> ordered = new ArrayList<>(found);
        ordered.sort(Comparator.comparingInt(ExplorerObjectCommands::getDropRank).thenComparing(DBSObject::getName));
        Map<DBSObject, DBNNode> dependents = new LinkedHashMap<>();
        for (DBSObject dependent : ordered) {
            DBEObjectMaker<DBSObject, ?> maker = getMaker(dependent);
            DBNDatabaseNode node = DBNUtils.getNodeByObject(monitor, dependent, false);
            if (node != null && maker != null && maker.canDeleteObject(dependent)) {
                dependents.put(dependent, node);
            } else {
                log.debug("The dependent object " + dependent.getName() + " is not deleted with the column"); //$NON-NLS-1$
            }
        }
        return dependents;
    }

    /**
     * Removes the indexes that duplicate a dependent key: some databases create an index for a key and drop it with the
     * key (SWT {@code changeDependentObjectsList}). Only a key that is not itself an index counts: some drivers' indexes
     * are also constraints (SQL Server), and each would otherwise match and remove itself.
     */
    private static void removeIndexesOfKeys(@NotNull DBRProgressMonitor monitor, @NotNull Set<DBSObject> dependents) {
        List<DBSTableIndex> indexes = dependents.stream().filter(DBSTableIndex.class::isInstance).map(DBSTableIndex.class::cast).toList();
        for (DBSObject dependent : List.copyOf(dependents)) {
            if (!(dependent instanceof DBSTableConstraint key) || dependent instanceof DBSTableIndex) {
                continue;
            }
            for (DBSTableIndex index : indexes) {
                try {
                    if (DBUtils.referrerMatches(monitor, key, DBUtils.getEntityAttributes(monitor, index))) {
                        dependents.remove(index);
                    }
                } catch (DBException e) {
                    log.debug("Cannot compare " + key.getName() + " with " + index.getName(), e); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
        }
    }

    private static int getDropRank(@NotNull DBSObject object) {
        if (object instanceof DBSEntityAssociation) {
            return 0;
        }
        return object instanceof DBSTableIndex ? 2 : 1;
    }

    /**
     * The delete confirmation: the question, the objects (several), the objects deleted first because they use a deleted
     * column, the options the object managers support.
     *
     * @return the options to use, or null if canceled
     */
    @Nullable
    private Set<DeleteOption> confirmDelete(
        @NotNull List<DBNNode> nodes,
        @NotNull List<DBSObject> objects,
        @NotNull Map<DBSObject, DBNNode> dependents,
        @NotNull DBPDataSourceContainer container
    ) {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        String question = nodes.size() == 1
            ? NLS.bind(NavigatorMessages.navigator_delete_question_one,
                new Object[]{nodes.get(0).getNodeTypeLabel(), ObjectExplorerPanel.getObjectFullName(objects.get(0)), container.getName()})
            : NLS.bind(NavigatorMessages.navigator_delete_question_many, nodes.size(), container.getName());
        panel.add(new JLabel(question), BorderLayout.NORTH);
        JPanel lists = new JPanel(new BorderLayout(0, 8));
        if (nodes.size() > 1) {
            lists.add(createObjectList(nodes, objects), BorderLayout.NORTH);
        }
        if (!dependents.isEmpty()) {
            JPanel dependentsPanel = new JPanel(new BorderLayout(0, 4));
            dependentsPanel.add(new JLabel(NavigatorMessages.navigator_delete_dependents), BorderLayout.NORTH);
            dependentsPanel.add(createObjectList(List.copyOf(dependents.values()), List.copyOf(dependents.keySet())), BorderLayout.CENTER);
            lists.add(dependentsPanel, BorderLayout.CENTER);
        }
        if (lists.getComponentCount() > 0) {
            panel.add(lists, BorderLayout.CENTER);
        }
        // The options apply to the dependent objects too (a key dropped with CASCADE)
        List<DBSObject> dropped = new ArrayList<>(dependents.keySet());
        dropped.addAll(objects);
        Map<DeleteOption, JCheckBox> optionBoxes = new HashMap<>();
        for (DeleteOption option : DeleteOption.values()) {
            for (DBSObject object : dropped) {
                DBEObjectMaker<DBSObject, ?> maker = getMaker(object);
                if (maker != null && option.isSupported(maker, object.getDataSource())) {
                    JCheckBox box = new JCheckBox(option.label);
                    box.setToolTipText(option.tip);
                    optionBoxes.put(option, box);
                    break;
                }
            }
        }
        JCheckBox contentsBox = optionBoxes.get(DeleteOption.CONTENTS);
        if (contentsBox != null) {
            // DROP TABLESPACE accepts AND DATAFILES and CASCADE CONSTRAINTS only after INCLUDING CONTENTS
            List<JCheckBox> dependent = new ArrayList<>();
            for (DeleteOption option : List.of(DeleteOption.DATA_FILES, DeleteOption.CASCADE)) {
                if (optionBoxes.get(option) != null) {
                    dependent.add(optionBoxes.get(option));
                }
            }
            Runnable sync = () -> dependent.forEach(box -> {
                box.setEnabled(contentsBox.isSelected());
                if (!contentsBox.isSelected()) {
                    box.setSelected(false);
                }
            });
            contentsBox.addItemListener(e -> sync.run());
            sync.run();
        }
        if (!optionBoxes.isEmpty()) {
            JPanel optionsPanel = new JPanel(new GridLayout(0, 1));
            for (DeleteOption option : DeleteOption.values()) {
                JCheckBox box = optionBoxes.get(option);
                if (box != null) {
                    optionsPanel.add(box);
                }
            }
            panel.add(optionsPanel, BorderLayout.SOUTH);
        }
        Object[] buttons = {NavigatorMessages.navigator_delete_button, CoreMessages.common_cancel};
        // Cancel is the default button, as SWT: Enter must not start a DROP
        int answer = JOptionPane.showOptionDialog(SwingUtilities.getWindowAncestor(owner), panel, NavigatorMessages.navigator_delete_title,
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, buttons, buttons[1]);
        if (answer != 0) {
            return null;
        }
        Set<DeleteOption> enabled = EnumSet.noneOf(DeleteOption.class);
        optionBoxes.forEach((option, box) -> {
            if (box.isSelected()) {
                enabled.add(option);
            }
        });
        return enabled;
    }

    @NotNull
    private static JComponent createObjectList(@NotNull List<DBNNode> nodes, @NotNull List<DBSObject> objects) {
        DefaultTableModel model = new DefaultTableModel(
            new Object[]{NavigatorMessages.navigator_delete_column_name, NavigatorMessages.navigator_delete_column_type}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        for (int i = 0; i < nodes.size(); i++) {
            model.addRow(new Object[]{ObjectExplorerPanel.getObjectFullName(objects.get(i)), nodes.get(i).getNodeTypeLabel()});
        }
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(320);
        table.getColumnModel().getColumn(1).setPreferredWidth(120);
        int rows = Math.min(DELETE_LIST_ROWS, nodes.size());
        table.setPreferredScrollableViewportSize(new Dimension(440, rows * table.getRowHeight()));
        // All rows fit: no vertical scroll bar. The option pane may lay the list out a pixel shorter than its preferred
        // height at a fractional display scale (150%: 47 of 48), which showed a needless scroll bar.
        return new JScrollPane(table, nodes.size() > DELETE_LIST_ROWS ? ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
            : ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    }

    //////////////////////////////////////////////////////////
    // Script and execution

    /**
     * Builds the commands and their script in a job, shows the script and executes it if the user chooses so (after
     * the open transaction question). Canceled or failed changes are discarded; nothing is left in the model.
     *
     * @param errorMessage the error of a failed object, {@code {0}} = the object
     * @return true if the change ran without an error; false if it had no statement, was canceled or opened in a query
     *         window, or failed
     */
    boolean runChange(
        @NotNull String title,
        @NotNull DBPDataSourceContainer container,
        @NotNull String errorMessage,
        @NotNull ChangeBuilder builder
    ) {
        PreparedChange prepared;
        try {
            prepared = ProgressDialog.runTask(NavigatorMessages.navigator_change_progress, monitor -> prepare(monitor, builder));
        } catch (DBInterruptedException e) {
            return false;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(title, null, e);
            return false;
        }
        if (prepared.script().isBlank()) {
            // The object manager makes no statement for the change (e.g. a property the database cannot alter): nothing to run
            discard(prepared.changes());
            JOptionPane.showMessageDialog(SwingUtilities.getWindowAncestor(owner), NavigatorMessages.navigator_change_no_script, title,
                JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        String header = NLS.bind(prepared.ddlCommits()
            ? NavigatorMessages.navigator_change_preview_header_ddl_commit
            : NavigatorMessages.navigator_change_preview_header, container.getName());
        Window window = SwingUtilities.getWindowAncestor(owner);
        ScriptPreviewDialog.Result result = ScriptPreviewDialog.confirmChange(window, container, title, header, prepared.script());
        if (result != ScriptPreviewDialog.Result.EXECUTE || !ExitTransactionCheck.confirmObjectChange(window, container)) {
            discard(prepared.changes());
            if (result == ScriptPreviewDialog.Result.OPEN_IN_EDITOR) {
                openScript(container, prepared);
            }
            return false;
        }
        DBSObject[] current = new DBSObject[1];
        int[] saved = new int[1];
        try {
            ProgressDialog.runTask(NavigatorMessages.navigator_change_execute_progress, monitor -> {
                List<DBSEntity> changedElsewhere = checkTablesOnServer(monitor, prepared.changes(), current);
                for (Change change : prepared.changes()) {
                    current[0] = change.object();
                    DBPDataSource dataSource = change.context().getExecutionContext().getDataSource();
                    Secrets secrets = change.secrets();
                    if (secrets != null) {
                        secrets.reveal(change.object());
                    }
                    try {
                        // Reconnects when the connection was lost but does not run the change again, as the table
                        // designer's save: the statement in flight may or may not have been done
                        DBExecUtils.tryExecuteReconnectOnly(monitor, dataSource, param -> change.context().saveChanges(monitor, change.options()));
                    } finally {
                        if (secrets != null) {
                            secrets.clear(change.object());
                        }
                    }
                    saved[0]++;
                    // Our own change must not look like another program's at the next one. What another program did stays seen
                    JDBCTable<?, ?> table = getSavedTable(change.object());
                    if (table != null && !changedElsewhere.contains(table)) {
                        table.refreshServerSign(monitor);
                    }
                }
                return null;
            });
        } catch (DBException e) {
            // Objects changed before the failing one or the cancel stay changed (each command commits); the rest are discarded
            PartialChange partial = getPartialChange(prepared, saved[0]);
            discard(prepared.changes());
            if (ErrorText.isUserCancel(e) && (partial.unknown() || !partial.appliedScript().isEmpty())) {
                ScriptPreviewDialog.showCanceled(window, title, partial.appliedScript(), partial.notAppliedScript(), partial.unknown());
                return false;
            }
            String objectName = current[0] == null ? "" : ObjectExplorerPanel.getObjectFullName(current[0]); //$NON-NLS-1$
            String message = NLS.bind(errorMessage, objectName);
            if (partial.appliedScript().isEmpty()) {
                DBWorkbench.getPlatformUI().showError(title, message, e);
            } else {
                SwingPlatformUI.showPartialError(title, message, NLS.bind(
                    partial.unknown() ? ToolsMessages.script_error_partial_lost : ToolsMessages.script_error_partial,
                    partial.appliedScript().strip(), partial.notAppliedScript().strip()), e);
            }
            return false;
        }
        return true;
    }

    /**
     * Job thread, before the first statement: refuses the changes if one of the changed tables, or the table of a changed
     * child, is no longer that table on the server ({@link JDBCTable#findNotSameOnServer}). The statements
     * name it by the name it was read with, which another table may have by now. All tables are asked for first, so that
     * nothing is changed when one is refused.
     *
     * @param current gets the object of the refused change, for the error
     * @return the tables that differ from what was read but may still be the same: they were altered elsewhere or replaced
     */
    @NotNull
    private static List<DBSEntity> checkTablesOnServer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<Change> changes,
        @NotNull DBSObject[] current
    ) throws DBException {
        // Several changes may be of one table
        Map<JDBCTable<?, ?>, DBSObject> objects = new IdentityHashMap<>();
        for (Change change : changes) {
            JDBCTable<?, ?> table = getSavedTable(change.object());
            if (table != null) {
                objects.putIfAbsent(table, change.object());
            }
        }
        if (objects.isEmpty()) {
            return List.of();
        }
        DBSEntity[] notSame = new DBSEntity[1];
        // Only reads: after a lost connection it asks again
        DBExecUtils.tryExecuteRecover(monitor, changes.getFirst().context().getExecutionContext().getDataSource(), param -> {
            try {
                notSame[0] = JDBCTable.findNotSameOnServer(monitor, objects.keySet());
            } catch (DBException e) {
                throw new InvocationTargetException(e);
            }
        });
        if (notSame[0] != null) {
            current[0] = objects.get(notSame[0]);
            throw new DBException(NLS.bind(NavigatorMessages.navigator_change_table_not_same, notSame[0].getName()));
        }
        // A table that was only altered differs too, so only what takes the whole table away is refused
        List<DBSEntity> changed = JDBCTable.findChangedOnServer(monitor, objects.keySet());
        for (Change change : changes) {
            if (change.object() instanceof DBSEntity table && changed.contains(table) && isDeletedOrRenamed(change)) {
                current[0] = table;
                throw new DBException(NLS.bind(NavigatorMessages.navigator_change_table_changed, table.getName()));
            }
        }
        return changed;
    }

    private static boolean isDeletedOrRenamed(@NotNull Change change) {
        for (DBECommand<?> command : change.context().getFinalCommands()) {
            if (command.getObject() == change.object() && (command instanceof DBECommandDeleteObject<?> || command instanceof DBECommandRename)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The object itself or the closest object above it that is a table the server has; null for other objects and new tables.
     */
    @Nullable
    private static JDBCTable<?, ?> getSavedTable(@NotNull DBSObject object) {
        for (DBSObject parent = object; parent != null; parent = parent.getParentObject()) {
            if (parent instanceof JDBCTable<?, ?> table && table.isPersisted()) {
                return table;
            }
        }
        return null;
    }

    /**
     * What a canceled or failed change left, before its commands are discarded. Statements that take the session elsewhere
     * and back (SQL Server's USE) are listed too: the list may be run again, and the others are right only in their place.
     *
     * @param saved how many of the changes were saved completely; the next one may have run in part
     */
    @NotNull
    private static PartialChange getPartialChange(@NotNull PreparedChange prepared, int saved) {
        List<DBEPersistAction> applied = new ArrayList<>();
        List<DBEPersistAction> notApplied = new ArrayList<>();
        for (int i = 0; i < prepared.changes().size(); i++) {
            Change change = prepared.changes().get(i);
            List<DBEPersistAction> statements = prepared.statements().get(i);
            if (i < saved) {
                applied.addAll(statements);
                continue;
            }
            // The save ran the statements in this order. Those of an object with secrets hold the real ones, not the text shown
            Iterator<DBEPersistAction> ran = change.context() instanceof AbstractCommandContext context
                ? context.getAppliedActions().iterator() : Collections.emptyIterator();
            DBEPersistAction next = ran.hasNext() ? ran.next() : null;
            for (DBEPersistAction statement : statements) {
                if (next != null && (change.secrets() != null || Objects.equals(next.getScript(), statement.getScript()))) {
                    applied.add(statement);
                    next = ran.hasNext() ? ran.next() : null;
                } else {
                    notApplied.add(statement);
                }
            }
        }
        boolean unknown = saved < prepared.changes().size()
            && prepared.changes().get(saved).context() instanceof AbstractCommandContext stopped && stopped.isStoppedStatementUnknown();
        DBPDataSource dataSource = prepared.changes().getFirst().context().getExecutionContext().getDataSource();
        return new PartialChange(
            SQLUtils.generateScript(dataSource, applied.toArray(new DBEPersistAction[0]), false),
            SQLUtils.generateScript(dataSource, notApplied.toArray(new DBEPersistAction[0]), false),
            unknown);
    }

    /**
     * Opens a change's script in a new query window without running it, where the window of "Open in query window" runs
     * ({@link #getWindowPlace}).
     */
    private void openScript(@NotNull DBPDataSourceContainer container, @NotNull PreparedChange prepared) {
        DBSObject location = prepared.place();
        if (prepared.leavesPlace()) {
            // The script switches to the objects' place and back: in a shared session a failed or canceled statement
            // between them would leave that session there
            queryWindows.openMovingScript(container, location, prepared.script());
        } else {
            queryWindows.openScript(container, location, prepared.script(), 0, false);
        }
    }

    /**
     * Script as &gt; DROP To: the script Delete would show for the selected object (no options, no dependent objects),
     * in a new query window as "Open in query window" opens it, or on the clipboard. The commands are built only for their
     * script and discarded: nothing is sent, the model and the tree stay as they are.
     */
    private void scriptDrop(boolean toClipboard) {
        List<DBNNode> nodes = selection.get();
        DBSObject object = nodes.size() == 1 && canDelete(nodes) ? getEditableObject(nodes.getFirst()) : null;
        if (object == null) {
            return;
        }
        DBPDataSourceContainer container = object.getDataSource().getContainer();
        PreparedChange prepared;
        try {
            prepared = ProgressDialog.runTask(NavigatorMessages.navigator_change_progress,
                monitor -> prepare(monitor, createDeleteBuilder(List.of(object), EnumSet.noneOf(DeleteOption.class))));
        } catch (DBInterruptedException e) {
            return;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(NavigatorMessages.navigator_script_drop, null, e);
            return;
        }
        discard(prepared.changes());
        if (prepared.script().isBlank()) {
            JOptionPane.showMessageDialog(SwingUtilities.getWindowAncestor(owner), NavigatorMessages.navigator_change_no_script,
                NavigatorMessages.navigator_script_drop, JOptionPane.INFORMATION_MESSAGE);
        } else if (toClipboard) {
            DBWorkbench.getPlatformUI().copyTextToClipboard(prepared.script(), false);
        } else {
            openScript(container, prepared);
        }
    }

    /**
     * Job thread: adds the commands and renders their persist actions, as the save will execute them.
     */
    @NotNull
    private static PreparedChange prepare(@NotNull DBRProgressMonitor monitor, @NotNull ChangeBuilder builder) throws DBException {
        List<Change> changes = new ArrayList<>();
        try {
            builder.addCommands(monitor, changes);
            StringBuilder script = new StringBuilder();
            boolean ddlCommits = false;
            boolean leavesPlace = false;
            List<List<DBEPersistAction>> statements = new ArrayList<>();
            for (Change change : changes) {
                List<DBEPersistAction> changeStatements = new ArrayList<>();
                statements.add(changeStatements);
                DBCExecutionContext executionContext = change.context().getExecutionContext();
                DBPDataSource dataSource = executionContext.getDataSource();
                leavesPlace |= isElsewhere(change.object(), executionContext);
                for (DBECommand<?> command : change.context().getFinalCommands()) {
                    DBEPersistAction[] actions = command.getPersistActions(monitor, executionContext, change.options());
                    String text = SQLUtils.generateScript(dataSource, actions, false);
                    if (text.isEmpty()) {
                        // Only comments (e.g. a manual step the driver describes)
                        text = SQLUtils.generateComments(dataSource, actions, false);
                    }
                    script.append(text);
                    if (actions != null) {
                        for (DBEPersistAction action : actions) {
                            if (action.getType() != DBEPersistAction.ActionType.COMMENT) {
                                changeStatements.add(action);
                            }
                        }
                    }
                }
                ddlCommits |= isDdlCommitting(monitor, executionContext);
            }
            // Before a canceled preview discards the commands, which tell a drop
            DBSObject place = changes.isEmpty() ? null : getWindowPlace(changes.getFirst());
            return new PreparedChange(changes, script.toString(), ddlCommits, leavesPlace, place, statements);
        } catch (DBException | RuntimeException e) {
            discard(changes);
            throw e;
        }
    }

    /**
     * Where the "Open in query window" window of a change runs: the (first) changed object's database/schema, where the
     * window's own session opens ({@code QueryWindows.openScript}). A database or schema the change drops is no such place:
     * a session in it cannot drop it (SQL Server 3702 "currently in use", PostgreSQL "cannot drop the currently open
     * database"), and where the drop is allowed (MySQL, Oracle) the session stays in nothing or in a dropped schema. That
     * window runs where the dropped object is (the database of a schema, or the connection's default database), as SSMS
     * scripts a database drop in master and the preview's Execute runs it in the connection's main session. A database
     * with sessions of its own that the change renames ({@link #getChangeContextObject}, PostgreSQL: "current database
     * cannot be renamed") is no such place either. In-memory model data only.
     *
     * @return the object whose place the window gets, null for the connection's default
     */
    @Nullable
    private static DBSObject getWindowPlace(@NotNull Change change) {
        DBSObject object = change.object();
        if (object instanceof DBSCatalog || object instanceof DBSSchema) {
            for (DBECommand<?> command : change.context().getFinalCommands()) {
                if (command.getObject() == object && (command instanceof DBECommandDeleteObject<?>
                    || command instanceof DBECommandRename && getChangeContextObject(object) != object)) {
                    return object.getParentObject();
                }
            }
        }
        return object;
    }

    /**
     * The object whose default execution context drops or renames this one ({@link #createCommandContext}): the object
     * itself, except a database with sessions of its own ({@link DBSInstance}, PostgreSQL) that is not the connection's
     * default database. Its object's context is one of its own sessions: its delete action closes them before the
     * {@code DROP DATABASE} and its rename action before the {@code ALTER DATABASE … RENAME} ({@code PostgreDatabaseManager}),
     * and PostgreSQL cannot rename the database a session is in ("current database cannot be renamed"). It is changed from
     * the context its connection creates a database in (its parent's, as {@code NewObjectCommands}). The connection's
     * default database has no other session to be renamed from.
     */
    @NotNull
    private static DBSObject getChangeContextObject(@NotNull DBSObject object) {
        DBPDataSource dataSource = object.getDataSource();
        DBSObject parent = object.getParentObject();
        return object instanceof DBSInstance && dataSource != null && object != dataSource.getDefaultInstance() && parent != null
            ? parent : object;
    }

    /**
     * Whether the object is in another database/schema than the defaults of the context its script is made with, where
     * that context changes them (SQL Server and MySQL databases, Oracle schemas): the object managers then write a switch
     * to the object's place and back around its statements (SQL Server and MySQL {@code USE}, Oracle
     * {@code ALTER SESSION SET CURRENT_SCHEMA}), where they need one; a statement that names its database needs none, and
     * is run there just as well. The object's own database/schema (a dropped database) is no place its script goes to.
     * In-memory model data only.
     */
    private static boolean isElsewhere(@NotNull DBSObject object, @NotNull DBCExecutionContext context) {
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        if (defaults == null) {
            return false;
        }
        DBSCatalog catalog = DBUtils.getParentOfType(DBSCatalog.class, object);
        DBSSchema schema = DBUtils.getParentOfType(DBSSchema.class, object);
        return defaults.supportsCatalogChange() && catalog != null && catalog != defaults.getDefaultCatalog()
            || defaults.supportsSchemaChange() && schema != null && schema != defaults.getDefaultSchema();
    }

    /**
     * True when the database commits a DDL statement at once, also committing the session's transaction (JDBC
     * {@code DatabaseMetaData#dataDefinitionCausesTransactionCommit}: MySQL, Oracle). The model's
     * {@code DBCTransactionManager#getDDLTransactionBehavior} answers when DDL becomes visible to other sessions, which
     * is not this question.
     */
    static boolean isDdlCommitting(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext) {
        try (DBCSession session = executionContext.openSession(monitor, DBCExecutionPurpose.META, "Read DDL transaction behavior")) { //$NON-NLS-1$
            return session instanceof JDBCSession jdbcSession && jdbcSession.getMetaData().dataDefinitionCausesTransactionCommit();
        } catch (SQLException | RuntimeException e) {
            log.debug("Cannot read the DDL transaction behavior", e); //$NON-NLS-1$
            return false;
        }
    }

    private static void discard(@NotNull List<Change> changes) {
        for (Change change : changes) {
            change.context().resetChanges(true);
        }
    }

    /**
     * Tells the user and returns false when the connection does not allow changing the objects' metadata.
     *
     * @param title the command's title, also the notice's title
     */
    private boolean checkModifiable(@NotNull List<DBSObject> objects, @NotNull String title) {
        for (DBSObject object : objects) {
            DBPDataSource dataSource = object.getDataSource();
            if (dataSource == null) {
                return false;
            }
            DBPDataSourceContainer container = dataSource.getContainer();
            if (container.isConnectionReadOnly() || DBUtils.isReadOnly(object)) {
                JOptionPane.showMessageDialog(SwingUtilities.getWindowAncestor(owner),
                    SwingPlatformUI.createMessageComponent(CompanyPolicyUi.getChangeRefusal(container)),
                    title, JOptionPane.WARNING_MESSAGE);
                return false;
            }
        }
        return true;
    }

    /**
     * An atomic command context on the object's default execution context, as SWT's navigator commands create
     * ({@code NavigatorHandlerObjectBase.getCommandTarget}): the model is changed only after the save.
     */
    @NotNull
    static DBECommandContext createCommandContext(@NotNull DBSObject object) throws DBException {
        DBCExecutionContext executionContext = DBUtils.getDefaultContext(object, false);
        if (executionContext == null) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_not_connected, object.getName()));
        }
        return new AbstractCommandContext(executionContext, true) {
        };
    }

    //////////////////////////////////////////////////////////
    // Selection

    /**
     * The database object of a node in a folder (tables, views, routines, schemas, ...), not connections or folders.
     */
    @Nullable
    private static DBSObject getObject(@Nullable DBNNode node) {
        return node instanceof DBNDatabaseItem item ? item.getObject() : null;
    }

    /**
     * The object of a node that object managers can change: a saved object whose parent node is a folder or another
     * container (as SWT checks).
     */
    @Nullable
    private static DBSObject getEditableObject(@Nullable DBNNode node) {
        DBSObject object = getObject(node);
        return object != null && object.isPersisted() && node.getParentNode() instanceof DBNContainer ? object : null;
    }

    /**
     * The objects of the nodes, or null if a node is not a database object.
     */
    @Nullable
    private static List<DBSObject> getObjects(@NotNull List<DBNNode> nodes) {
        List<DBSObject> objects = new ArrayList<>();
        for (DBNNode node : nodes) {
            DBSObject object = getObject(node);
            if (object == null) {
                return null;
            }
            objects.add(object);
        }
        return objects.isEmpty() ? null : objects;
    }

    /**
     * The connection of all objects, or null if they belong to several.
     */
    @Nullable
    private static DBPDataSourceContainer getContainer(@NotNull List<DBSObject> objects) {
        DBPDataSourceContainer container = null;
        for (DBSObject object : objects) {
            DBPDataSource dataSource = object.getDataSource();
            if (dataSource == null || container != null && container != dataSource.getContainer()) {
                return null;
            }
            container = dataSource.getContainer();
        }
        return container;
    }

    @Nullable
    @SuppressWarnings("unchecked")
    static DBEObjectMaker<DBSObject, ?> getMaker(@NotNull DBSObject object) {
        return DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(object.getClass(), DBEObjectMaker.class);
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static DBEObjectRenamer<DBSObject> getRenamer(@NotNull DBSObject object) {
        return DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(object.getClass(), DBEObjectRenamer.class);
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static DBEObjectReorderer<DBSObject> getReorderer(@NotNull DBSObject object) {
        return DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(object.getClass(), DBEObjectReorderer.class);
    }
}
