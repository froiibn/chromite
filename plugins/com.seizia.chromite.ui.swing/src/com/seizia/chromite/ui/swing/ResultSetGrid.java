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

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.ext.postgresql.model.data.PostgreBitStringValueHandler;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.GridEditMessages;
import com.seizia.chromite.ui.swing.internal.GridNavMessages;
import com.seizia.chromite.ui.swing.internal.UpdateMessages;
import com.seizia.chromite.ui.swing.internal.ValueEditMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.resultset.DBDResultSetDataUpdater;
import com.seizia.chromite.model.data.resultset.DataUpdaterJob;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCUnansweredCommitException;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentChars;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.exec.SQLUndoScript;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import java.awt.*;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.font.TextAttribute;
import java.io.IOException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EventObject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/**
 * 결과 집합 하나를 보여 주는 표(SSMS 결과 그리드 하나). 단일 테이블 결과는 편집하고 저장할 수 있다(SSMS "Edit Top 200 Rows").
 *
 * 설계: 값은 Job 스레드의 {@link ResultSetGridReceiver}가 결과 집합이 열려 있는 동안 표시 문자열로 바꿔 넘긴다
 * ({@link Data}). 그래서 EDT에서는 모델 계층(값 처리기, LOB 읽기)을 부르지 않고, 결과 집합을 닫은 뒤에도 값을 그대로 보여 줄 수 있다.
 * NULL은 표시 문자열과 구분되는 표지({@link #NULL_VALUE})로 두어 "NULL"이라는 문자열 값과 다르게 그린다(SSMS처럼 "NULL", 보조 글자색 text.secondary).
 * 숫자 열은 오른쪽 정렬한다(표시 설정 {@link ResultSetDisplayOptions}가 정렬·줄무늬·행 강조·공백 표시를 정한다). 열 너비는 머리글과 앞쪽 행들의
 * 글자 너비로 정하고, 표는 자동 맞춤을 끄고 가로 스크롤한다. 앞쪽 열 몇 개는 고정할 수 있다({@link ResultSetFrozenColumns}).
 * 왼쪽에 SSMS처럼 행 번호 열을 둔다(행 머리글, 새 행은 {@code *}). 번호를 누르면 그 행 전체를 고르고, 열 머리글 이름 자리처럼 Ctrl+클릭은 행을
 * 더하거나 빼고 Shift+클릭은 기준 행부터 범위를 고르며, 번호 위로 끌면 지나간 행을 고른다({@link #selectRows}). 열 머리글 이름 자리의 열 선택도
 * 여기서 한다({@link #selectColumns}). 이렇게 고른 행·열 전체는 Shift 키(화살표, Page Up/Down, Home/End, Ctrl+Shift 조합, Shift+Space)로 넓혀도
 * 전체로 남고, 표는 움직이는 쪽으로만 스크롤한다({@link #extendHeaderSelection}).
 * 행 번호 칸은 선택·포커스와 관계없이 늘 그리드 바탕이다:
 * 선택한 행의 번호를 칠하면 셀 선택이 번호 열까지 이어졌다가 끊긴 것처럼 보였다.
 * 복사(Ctrl+C)와 머리글 포함 복사는 선택한 칸의 표시 문자열을 탭으로 나눈 글자와 HTML 표로 복사한다({@link ResultSetCopyFormats#copySelection}):
 * 탭·줄바꿈·{@code "}가 든 값만 큰따옴표로 감싸고(고급 복사의 "필요할 때"), HTML은 값을 이스케이프해 엑셀에서 칸이 깨지지 않는다.
 * 칸 글자가 값의 일부인 LOB는 DB 없이 얻을 수 있으면 전문을 복사한다({@link #installCopy}, {@link #getCopyData}): 파일은 백그라운드 Job에서 읽고,
 * 오래 걸리면 진행 대화상자가 뜬다. 읽지 않은 LOB는 서버를 부르지 않고 칸 글자(자리 표시)를 복사한다.
 * 오른쪽 클릭 메뉴(SSMS 결과 그리드와 같은 항목): Copy, Copy with Headers(Ctrl+Shift+C), Export to CSV…, Export to Excel (XLSX)…, Open in Excel({@link ResultSetExport}).
 * Export Data…는 쿼리를 다시 실행해 모든 행을 모델의 모든 형식으로 내보내는 마법사({@link DataExportWizard})다. 다시 실행할 수 있는 결과
 * (그 결과를 만든 문장이 바꾸지 않는 SELECT 하나인 결과: 배치의 결과는 그 문장만 다시 실행한다, {@link Fetched#exportQuery()}, {@link DataExportWizard#appliesExportQuery})에서만 보인다. CSV·XLSX 항목과 Open in Excel은 그대로 표에 보이는 행(편집 중인 값 포함)을 쓴다.
 * 오른쪽 클릭한 칸이 선택 밖이면 그 칸을 선택한 뒤 메뉴를 연다.
 * 메뉴는 앱의 오른쪽 클릭 메뉴 규칙({@link ContextMenus}, docs/chromite/context-menus.md "결과 그리드")을 따른다: 결과와 칸의 종류에 해당하지 않는
 * 명령은 숨고, 해당하지만 지금 할 수 없는 명령은 꺼진다. 숨김은 메뉴에만 있고 동작의 켜짐은 그대로라 단축키와 Save / Cancel 단추는 전과 같다.
 * 연결이 편집을 막을 때 읽은 결과({@link Fetched#editingApplies()}이고 편집 모델 없음)는 편집 명령을 꺼진 채 보이고 그 키는 묶지 않는다.
 * 값 전체를 보이지 않는 LOB 칸("[CLOB]" 같은 자리 표시나 앞부분, {@link Host#getPartialContent})은 앱의 링크 색으로 그린다. 칸 글자를 누르거나
 * 칸을 두 번 누르거나 F2를 누르면 값 패널이 값 전체를 보인다({@link Host#editInValuePanel}). 글자 밖을 누르면 다른 칸처럼 고르기만 한다.
 * 읽기 전용 결과도 같다(편집하는 칸의 F2와 같은 키).
 * <p>
 * 편집(G단계): 수신기가 편집할 수 있다고 정한 결과({@link Fetched#editModel()}, 판단은 {@link ResultSetEditModel#getReadOnlyReason})는
 * 표 위 줄에 Save / Cancel 단추와 상태(바뀐 수, "Saving…")를 두고, 읽기 전용 결과는 같은 줄에 이유("read-only: no unique key")를 쓴다.
 * <ul>
 *     <li>셀 편집은 두 번 누르기나 F2로 시작한다. 글자 입력으로는 시작하지 않는다({@code JTable.autoStartsEdit} 끔): 그러지 않으면 표가 처리하지 않은
 *     단축키(F5, Ctrl+N 등)가 메뉴로 가기 전에 셀 편집을 시작한다. 편집기 글자는 값 처리기의 편집 형식이고, 끝낼 때 값 처리기로 값을 만든다.
 *     값이 맞지 않으면 편집기에 빨간 테두리를 두르고 이유를 상태 줄에 쓴 뒤 편집을 계속한다. 이유는 그 편집기가 열려 있는 동안만 보인다:
 *     편집이 끝나는 모든 길(맞는 값의 Enter, Esc, 포커스 이동, 표가 바뀌어 편집기가 없어짐)이 지나는 {@code JTable.removeEditor}에서 지운다.
 *     글자를 바꾸지 않았으면 값도 바꾸지 않는다(NULL이 빈 문자열이 되지 않게).</li>
 *     <li>NULL은 Ctrl+0 또는 메뉴 "Set NULL", 새 행은 Alt+Insert 또는 메뉴 "Insert Row"(선택한 행 아래), 행 삭제는 Delete 또는 메뉴 "Delete Row"
 *     (저장 전까지 취소선으로 남는다). 바뀐 셀·새 행·지울 행은 배경색으로 구분한다.</li>
 *     <li>저장은 Ctrl+S(포커스가 이 표나 셀 편집기에 있을 때. 편집할 수 있는 표에서는 바뀐 것이 없어도 SQL 파일 저장으로 넘기지 않는다), Save 단추, 메뉴 "Save Changes"다.
 *     {@link ResultSetEditPersister}가 백그라운드 Job에서 한 트랜잭션으로 저장하고, 실패하면 오류를 Messages에 쓰고 바뀐 내용은 그대로 둔다.
 *     열린 트랜잭션 안의 저장에서 드라이버에 저장점이 없어 엔진이 아무것도 되돌리지 않았으면 롤백 / 유지를 먼저 묻는다({@link #askAfterFailedSave}).
 *     성공하면 저장한 행을 키로 다시 읽는다. Cancel은 바뀐 내용을 모두 되돌린다. 저장 중에는 편집을 막는다.</li>
 *     <li>저장 전 스크립트 미리 보기({@link #confirmSave}): SWT {@code ResultSetViewer.applyChanges}처럼 설정 {@value #PREF_CONFIRM_BEFORE_SAVE}가
 *     켜졌거나 연결 유형의 "데이터 변경 확인"(기본: Test, Production)이 켜졌으면 저장할 문장을 먼저 보여 주고 Save를 눌러야 저장한다.
 *     Cancel이면 아무것도 실행하지 않고 바뀐 내용은 표에 남는다. 설정은 SWT처럼 연결의 설정 저장소에서 읽는다(연결별 값이 없으면 전체 설정).
 *     지운 행이 있고 외래 키가 그 테이블을 참조하면 미리 보기에 "자식 행도 삭제"가 있다(SWT 저장 미리 보기의 "Delete cascade", 기본은 끔):
 *     켜면 자식 행을 모든 단계에서 읽어 그 삭제 문장을 먼저 보여 주고 저장도 그 문장을 실행한다. 저장마다 정하며 기억하지 않는다
 *     (docs/chromite/swing-grid-editing.md "자식 행과 함께 지우기").</li>
 *     <li>복사와 내보내기는 지금 표에 보이는 내용({@link #getCurrentData})을 쓴다.</li>
 *     <li>저장하고 커밋(SWT {@code applyAndCommitChanges}): 저장이 열린 트랜잭션에 드는 세션({@link #isSavedInOpenTransaction}: 수동 커밋, 또는
 *     자동 커밋에서 BEGIN으로 연 트랜잭션)에서만 보인다. 그 세션에서 Save는 변경을 열린 트랜잭션에 두고(사용자 규칙:
 *     묻지 않고 커밋하지 않음) 이 명령만 저장 뒤 커밋한다. 트랜잭션에 그 전 변경이 있으면 함께 커밋된다고 먼저 묻는다(기본 단추 Cancel).
 *     커밋이 실패하면 알림은 저장 Job이 DB에 물은 답을 따른다: 트랜잭션이 남았으면 행은 저장된 것이고 사용자가 끝내며, DB가 롤백했으면
 *     저장 실패처럼 변경을 보류로 남긴다. 아무것도 커밋하거나 롤백하지 않는다.
 *     변경 미리 보기(SWT "Generate Script")는 설정과 관계없이 저장할 문장을 보여 주고 Save를 누르면 저장한다.</li>
 *     <li>형식별 칸 편집기: 불리언·ENUM 열은 값 목록({@link ChoiceCellEditor}), 날짜·시각 열은 글자 편집기에 달력 단추({@link ResultSetDateTimePicker}).
 *     LOB 열은 칸에서 고치지 않고 F2·두 번 누르기로 값 패널을 연다({@link Host#editInValuePanel}). 편집 글자에 줄바꿈이 있는 칸도
 *     F2·두 번 누르기·Edit Cell이 값 패널을 연다({@link #isLineBreakCell}): 글자 편집기는 한 줄이라 줄바꿈을 공백으로 바꿔 저장한다.</li>
 *     <li>행 복제, 위·아래 행 값 복사, 기본값으로, 칸 되돌리기, 실행 취소·다시 실행(칸 값), 붙여넣기(Ctrl+V, 여러 칸)와 특수 붙여넣기(새 행, NULL 표지)는
 *     SWT 결과 명령과 같은 단축키다. 한 동작의 변경은 한 번에 되돌린다.</li>
 *     <li>값 편집…(Shift+Enter, SWT "Open value editor")은 외래 키·SET·배열·구조체·hstore 칸의 대화상자({@link ResultSetValueDialogs})를 연다.
 *     글자 편집기 끝의 단추도 같다. UUID 만들기(Ctrl+Shift+Alt+U)는 고른 글자·UUID 칸에 새 UUID를 넣는다. 둘 다 칸 값만 바꾸고
 *     DB는 저장할 때 바뀐다(Save와 저장하고 커밋 규칙 그대로).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 C단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — C단계")
 * - 2026-11-06 E단계: 오른쪽 클릭 메뉴(복사, 머리글 포함 복사, CSV 내보내기) (docs/chromite/swing-frontend.md "구현 현황 — E단계")
 * - 2026-11-06 F단계: XLSX 내보내기 메뉴, {@link Data}에 원래 값(숫자·불리언·날짜)과 열 바인딩 (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-11-06 G단계: 셀 편집·NULL·행 추가·삭제, 저장·취소, 편집 상태 줄 (docs/chromite/swing-frontend.md "구현 현황 — G단계")
 * - 2026-11-06 디자인 적용: DataGrip 그리드 모양(편집기 글꼴, 세로·가로 격자선, 왼쪽 정렬 머리글, 행 번호 열, NULL 보조 글자색,
 *   편집 색을 테마 키로) (docs/chromite/design-spec.md "적용 현황")
 * - 2026-11-06 P1: 열 너비의 여백을 고정값(18) 대신 Look and Feel의 머리글 렌더러·셀 테두리 여백으로 계산, 행 번호를 눌러 행을 고를 때
 *   표가 가로로 스크롤되지 않게 함 (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 데이터 전송: "Export Data…" 메뉴, {@link Fetched#exportQuery()} (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 결과 뷰어: {@link Fetched}에 다시 읽기 정보와 칸 값({@link ResultSetSource}), 결과 뷰어가 쓰는 표 접근과 글자로 칸 값 바꾸기
 *   ({@link #getTable}, {@link #setCellText}). 정렬·필터·값 패널 등은 이 표를 감싸는 {@link ResultSetViewerPanel}에 있다
 *   (docs/chromite/swing-result-viewer.md)
 * - 2026-11-06 Export Data…를 {@link Host#exportData}로 열어 결과 뷰어가 필터·정렬을 넘김 (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 {@link Host#rowsChanged}: 결과 뷰어가 다시 읽은 행 수를 쿼리 상태 줄에 알림 (docs/chromite/swing-result-viewer.md)
 * - 2026-11-06 꺼진 Export Data…의 도구 설명에 수신기가 아는 실제 이유(예: 이번 실행에만 바인딩한 값)를 보임 (docs/chromite/swing-data-transfer.md)
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-07 칸과 행 번호를 고정폭 글꼴 대신 UI 글꼴(Pretendard 12)로(사용자 요청). 숫자 폭이 글자마다 달라 행 번호 열 폭을
 *   가장 넓은 숫자로 계산 (docs/chromite/design-spec.md "적용 현황 — 그리드 글꼴 Pretendard")
 * - 2026-11-07 저장 전 스크립트 미리 보기: 설정과 연결 유형의 "데이터 변경 확인"이 다시 동작함 (docs/chromite/swing-frontend.md "저장 전 스크립트 미리 보기")
 * - 2026-11-08 촘촘한 모드: 행 번호의 행 높이가 그리드 행 높이를 따라가고, 열·행 번호 폭이 칸 여백의 차이만큼 바뀜(실행 중 밀도 전환)
 *   (docs/chromite/design-spec.md "적용 현황 — 촘촘한 모드")
 * - 2026-11-08 Export Data… 도구 설명의 예를 고침: 값을 바인딩한 실행도 이제 다시 읽음 (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-08 저장하고 커밋, 변경 미리 보기, 불리언·ENUM·날짜 편집기, LOB 칸은 값 패널로, 행 복제·위아래 값 복사·기본값·칸 되돌리기,
 *   실행 취소, 붙여넣기·특수 붙여넣기 (docs/chromite/swing-grid-editing.md)
 * - 2026-11-08 결과 탐색: 결과 뷰어가 외래 키로 떠나며 남기는 결과의 변경을 버리도록 {@link #cancelChanges}를 열고, 읽기 전용 줄에
 *   "키가 없음"이면 가상 키 정하기 링크({@link Host#defineVirtualKey}) (docs/chromite/swing-grid-navigation.md)
 * - 2026-11-08 값 편집…(참조 값·SET·배열·구조체·hstore 대화상자), UUID 만들기, 비트 문자열 칸은 0·1만, 결과 뷰어의 값 명령이 쓰는
 *   상태 알림({@link #showStatus}) (docs/chromite/swing-value-editors.md)
 * - 2026-11-08 결과 행에서 SQL 만들기: 만든 문장을 쿼리 창에 여는 {@link Host#openScript}·{@link Host#canOpenScript}
 *   (docs/chromite/swing-result-generate-sql.md)
 * - 2026-11-08 Export Data 쿼리를 첫 결과 집합만이 아니라 쿼리 창의 모든 결과가 가짐: 배치 결과도 그 결과를 만든 문장으로 다시 실행
 *   (docs/chromite/sql-batch-reread.md)
 * - 2026-11-08 행 번호 칸에 선택·포커스 바탕을 칠하지 않음, 그 칠하기만을 위한 선택·포커스 리스너 삭제(사용자 요청)
 *   (docs/chromite/swing-result-viewer.md "표 편의 기능")
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md), macOS 다시 실행 ⇧⌘Z·아래 행 값 복사 ⇧⌘D
 * - 2026-11-12 행 번호 폭 주석: UI 글꼴이 운영체제 글꼴이 되어 비례 숫자를 Pretendard로 단정하지 않음 (앱 변경 #67)
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-16 오른쪽 클릭 메뉴가 해당하는 명령만 보임({@link ContextMenus}): 테이블이 받지 않는 행 추가·삭제, SELECT 하나가 아닌 결과의
 *   Export Data…는 숨김(그 도구 설명 문구 삭제), 읽기 전용 연결에서 읽은 결과는 편집 명령을 꺼진 채 보임 (앱 변경 #137, docs/chromite/context-menus.md "결과 그리드")
 * - 2026-11-22 값 전체를 보이지 않는 LOB 칸을 링크로 그리고 누르기·두 번 누르기·F2로 값 패널을 엶. 전에는 읽기 전용 결과(DDL을 돌려주는
 *   쿼리 등)의 "[CLOB]" 칸에서 값 패널로 가는 길이 F7·상태 줄 단추뿐이었다 (앱 변경 #160, docs/chromite/swing-result-viewer.md "긴 LOB 칸")
 * - 2026-11-22 복사·머리글 포함 복사·Copy As·CSV 내보내기가 이미 읽은 LOB의 전문을 씀(앞 10,000자와 "..." 대신, 사용자 결정 "권장대로").
 *   {@code Host.isPartialContent}를 칸의 LOB 내용을 돌려주는 {@link Host#getPartialContent}로 바꿈 (앱 변경 #160 후속)
 * - 2026-11-28 {@link Host#openScript}가 새 창이 돌 곳(결과 세션의 기본 스키마·DB)을 받음 (docs/chromite/swing-sql-editor-session-ui.md
 *   "개체에서 연 창의 DB")
 * - 2026-11-28 복사(Ctrl+C)가 Swing 기본 표 복사 대신 {@link ResultSetCopyFormats#copySelection}을 씀(필요할 때 따옴표, 이스케이프한 HTML),
 *   머리글 포함 복사도 같은 글자와 HTML 표. 복사하는 동안 모델이 LOB 전문을 주던 {@code copyTexts}를 지우고 {@link #getCopyData}의 행을 씀
 *   (앱 변경 #189, docs/chromite/swing-grid-editing.md "엑셀로 붙여넣는 복사")
 * - 2026-12-04 {@link Host#readStarted}, {@link Host#readFinished}: 결과 뷰어가 결과를 다시 읽는 Job을 쿼리 창에 알려, 창이 첫 실행처럼
 *   실행 중으로 보이고 Stop으로 취소한다 (앱 변경 #243, docs/chromite/swing-result-viewer.md "다시 읽는 동안의 표시")
 * - 2026-12-06 수동 커밋 연결의 저장 실패 알림을 엔진이 되돌린 것에 따라 고름: 이번 저장의 문만, 서버가 트랜잭션 전체를, 저장점이 없어 트랜잭션
 *   전체를, 롤백 실패. 전에는 늘 "이번 저장의 문을 롤백했다"고 했으나 실제로는 열린 트랜잭션 전체가 롤백되었다. "이번 저장의 문만"은
 *   저장 전 트랜잭션이 없던 경우({@code OWN})도 덮는다
 *   (앱 변경 290, docs/chromite/swing-grid-editing.md "실패한 저장의 롤백")
 * - 2026-12-07 저장점이 없는 드라이버의 실패한 저장 뒤 롤백 / 유지를 물음({@link #askAfterFailedSave}, 사용자 결정 "B: 실패 뒤 묻기").
 *   전에는 엔진이 묻지 않고 트랜잭션 전체를 롤백했다. 유지면 오류 전에 실행된 행을 저장된 것으로 보임
 *   (앱 변경 293, docs/chromite/swing-grid-editing.md "실패한 저장의 롤백")
 * - 2026-12-07 그 질문에 DB 오류의 짧은 글({@code ErrorText.summary})을 넣음: 어느 답이 맞는지는 오류에 달렸다(앱 변경 293 검토)
 * - 2026-12-07 저장하고 커밋의 커밋이 실패하면 저장 Job이 DB에 물은 답({@code Outcome.failedCommit})에 따라 알림: 트랜잭션이 남았으면 전과 같고,
 *   DB가 롤백했으면 저장하지 못한 것으로 알리고 변경을 보류로 남기며, 알 수 없으면 둘 다 주장하지 않는다. 전에는 늘 "열린 트랜잭션에
 *   저장했다"고 하고 행을 저장된 것으로 받아들였다(PostgreSQL·Oracle의 지연 제약) (앱 변경 300, docs/chromite/swing-grid-editing.md
 *   "커밋이 실패한 저장하고 커밋")
 * - 2026-12-15 위 상태 줄의 긴 글(잘못된 값의 오류, 읽기 전용 이유)이 보이지 않던 것: 상태 글을 단추 뒤의 남은 폭에 두고("…"로 줄임)
 *   전체 글을 도구 설명으로. 흐름 배치에서는 줄 높이가 보여 주지 않는 둘째 줄로 넘어갔다 (결함 413, docs/chromite/swing-frontend.md "편집 동작")
 * - 2026-12-15 Export Data…가 표의 가져온 행과 선택(행·열)을 {@link ResultSetFetchedRows}로 함께 넘김: 마법사가 쿼리를 다시 실행하지 않고
 *   그 행이나 선택한 행·열만 내보낼 수 있다({@link Host#exportData}, 앱 변경 411, docs/chromite/swing-data-transfer.md "가져온 행 내보내기")
 * - 2026-12-15 칸의 값 객체도 함께 넘김({@link Host#getCellValue}): 표가 따로 남기는 숫자·불리언·날짜 밖의 값은 표시 글자로 나가 이진 값이 깨진 글자가
 *   됐다(앱 변경 411 검토)
 * - 2026-12-16 잘못된 값의 이유를 편집기의 것({@code editorInvalidStatus})으로 따로 두고 편집기가 없어질 때 지움: Esc, 포커스 이동, 열이 바뀌어
 *   편집기가 없어진 뒤에도 이유가 상태 줄에 남았다. 그 전의 알림(저장 실패 등)은 덮어쓰지 않고 다시 보인다 (결함 417, docs/chromite/swing-frontend.md "편집 동작")
 * - 2026-12-15 Oracle 객체 형식 칸은 편집하면(F2, 두 번 클릭, Shift+Enter) 값 대화상자를 엶. "값 편집"이 편집하지 않는 칸은
 *   {@link Host#viewValue}로 커서 행·구조체 속성을 보임 (앱 변경 414 P11, docs/chromite/swing-value-editors.md)
 * - 2026-12-18 행 번호가 여러 행을 고름({@link #selectRows}): Ctrl+클릭은 행을 더하거나 빼고, Shift+클릭은 기준 행부터 범위, 번호 위로 끌기는
 *   지나간 행. 전에는 누름이 수정 키를 보지 않고 늘 그 한 행만 골랐고 끌기는 표 선택에 닿지 않아, 열 머리글에서 되는 여러 개 선택이
 *   행에서는 되지 않았다. 선택 모델을 직접 바꿔 가로 스크롤을 막으므로 autoscroll을 잠시 끄던 코드를 지움.
 *   번호 열이 표를 따름: 반쯤 보이는 행의 번호를 누르거나 번호 위로 끌면 번호 표만 스크롤해(스크롤 창은 행 머리글을 표에 맞출 뿐 반대로는 하지 않음)
 *   번호가 다른 행 옆에 섰고, 그 뒤 번호를 누르면 옆의 행이 아닌 행이 골라졌다. 이제 표가 그 행으로 세로로만 스크롤하고 번호를 표에 다시 맞춤
 *   (결함 442, docs/chromite/swing-result-viewer.md "표 편의 기능")
 * - 2026-12-19 메뉴 Open in Excel(Export to Excel (XLSX)… 다음): 가져온 행을 임시 .xlsx로 써 기본 앱으로 엶({@link ResultSetExport#openXlsx}),
 *   파일을 여는 기능이 없는 플랫폼에서는 숨음 (앱 변경 447 P43, docs/chromite/swing-data-transfer.md "Excel에서 열기")
 * - 2026-12-19 행 번호·열 머리글로 고른 줄을 Shift 키가 줄 전체로 둠({@link #extendHeaderSelection}, {@link #installShiftKeys}): 열을 고른 뒤
 *   Shift+↓가 행을 둘째 행부터 마지막 행으로 줄였고, 행을 고른 뒤 Shift+↓가 표를 마지막 열로 가로 스크롤했다. {@code JTable.changeSelection}은
 *   기준 칸부터 옮긴 현재 칸까지의 사각형을 고르고 그 칸으로 스크롤하는데, 머리글 선택은 그런 사각형이 아니어서다. 키가 부른 넓히기만 머리글
 *   선택을 이어 가고(칸 누르기·Shift+칸 누르기는 전과 같음), 다른 선택과 Ctrl+A가 끝낸다. 열 선택({@link #selectColumns})을 머리글 표시
 *   패널에서 이리로 옮겨 행 선택과 같은 표지를 씀. 행을 고른 뒤 현재 칸을 마지막 열 대신 첫 열에 둠: 화살표, 값 패널, 붙여넣기가 줄 끝에서
 *   시작했다(열을 고른 뒤 현재 칸이 첫 행인 것과 같음) (결함 443·445, docs/chromite/swing-result-viewer.md "표 편의 기능")
 * - 2026-12-19 저장 미리 보기의 "자식 행도 삭제"({@link #createDeleteChildRowsOption}, 기본은 끔): 지운 행을 참조하는 행을 모든 단계에서
 *   먼저 지운다 (P41 결정 D26, docs/chromite/swing-grid-editing.md "자식 행과 함께 지우기")
 * - 2026-12-19 열 고정({@link #setFrozenColumnCount}, {@link ResultSetFrozenColumns}): 표의 열 모델·머리글·그리기·칸 좌표·스크롤이 고정 열을 거침.
 *   행 번호와 머리글 선택의 세로 스크롤은 가로 자리를 지키는 사각형({@code ResultSetFrozenColumns.pinned})으로. 표시 설정
 *   ({@link ResultSetDisplayOptions}): 한 행 걸러 배경색, 고른 칸이 있는 행 강조, 숫자·날짜 오른쪽 정렬, 공백 문자 표시, 값에만 맞춘 열 너비
 *   (앱 변경 452 P03, docs/chromite/swing-grid-navigation.md "열 고정", docs/chromite/swing-options.md "결과 표 표시")
 * - 2026-12-19 결과 안 바꾸기({@link #replaceCellTexts}): 찾기 줄이 만든 글자를 셀 편집기처럼 열의 값 처리기로 칸에 넣는다(실행 취소 한 단계,
 *   고칠 수 없는 칸과 열이 거절한 값은 세어 알림). 선택 안 찾기가 현재 칸을 옮기면 표에 초점이 없어도 그 칸에 초점 테두리를 그린다
 *   ({@link #setFoundCellShown}) (앱 변경 458 P42 결정 D28, docs/chromite/swing-grid-navigation.md "결과 안 찾기와 바꾸기")
 * - 2026-12-19 줄바꿈이 있는 칸의 F2·두 번 누르기·Edit Cell은 값 패널을 엶(표의 {@code editCellAt}, {@link #isLineBreakCell}). 한 줄
 *   {@code JTextField} 편집기가 LF를 공백으로 바꿔, 편집을 끝내면(Enter, 다른 칸 누르기) 아무것도 치지 않아도 줄바꿈이 공백으로 저장되었다
 *   (결함 462, docs/chromite/swing-grid-editing.md "줄바꿈이 있는 값")
 * - 2026-12-19 ENUM 목록의 값이 칸처럼 한 줄로 보임({@code ChoiceCellEditor}, {@link ResultSetDisplayOptions#toCellText}): 줄바꿈이 빠져
 *   "a⏎b"가 "ab"로 보였다 (결함 486, docs/chromite/swing-grid-editing.md "ENUM")
 * - 2026-12-19 칸 정렬을 {@link #isRightAligned}로 모음: 레코드 보기·텍스트 보기가 같은 판단을 쓴다. 둘은 숫자 열을 늘 오른쪽에 두고
 *   숫자·날짜 오른쪽 정렬 설정을 보지 않았다 (결함 489, docs/chromite/swing-result-viewer.md "레코드 보기")
 * - 2026-12-26 쓰기 전에 연결 이름을 입력하게 하는 연결 유형이면 저장할 때 늘 스크립트를 먼저 보이고 이름을 입력하게 함
 *   (작업 721, docs/chromite/production-protection.md)
 * - 2026-12-26 {@link #save(boolean, boolean, boolean)}: 연결 유형의 쓰기 허용 시간 밖이면 묻지 않고 거절. 편집한 값은 그대로 남음 (작업 722,
 *   docs/chromite/production-protection.md "쓰기 허용 시간")
 * - 2026-12-26 자동 커밋에서 BEGIN으로 연 트랜잭션이 있으면 수동 커밋처럼 저장하고 커밋을 보이고, 저장이 열린 트랜잭션에 있다고 알림
 *   (작업 751, docs/chromite/swing-grid-editing.md "자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장")
 * - 2026-12-27 커밋의 답이 오지 않은 저장은 저장 여부를 알 수 없다고 알리고 변경을 보류로 남김. 커밋 전에 연결이 끊긴 저장, 롤백하지 못한 저장,
 *   자동 커밋을 되돌리지 못한 저장도 따로 알림. 전에는 모두 "아무것도 저장하지 않음"이라고 했다
 *   (작업 797, docs/chromite/swing-grid-editing.md "결과를 알 수 없는 저장")
 * - 2026-12-27 저장 확인에 되돌리기 스크립트의 확인란({@link UndoScriptRow})과 만들 수 없는 이유, 저장한 뒤의 알림 (작업 766,
 *   docs/chromite/undo-script.md "결과 표의 저장")
 * - 2026-12-27 저장 트랜잭션이 커밋 전에 끊기면 "앞에 보낸 것은 저장되었을 수 있다"는 글을 붙이지 않음: 커밋하지 않은 것은 저장되지 않는다 (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 저장 확인의 확인란 아래에 외래 키로 함께 지워지거나 바뀔 행과, 되돌리기 스크립트에 행이 없는 테이블을 보임 (작업 768)
 * - 2026-12-27 저장이 오류 없이 끝났어도 서버에 없는 행은 저장 실패처럼 보류로 남기고 알림({@link #reportPendingRows}). 전에는 저장된 것으로 보이고
 *   메시지 탭에만 경고가 남았다 (작업 930, docs/chromite/swing-grid-editing.md "행을 바꾸지 못한 저장")
 * - 2026-12-28 키의 열을 읽지 못한 테이블에도 가상 키 단추를 보임. 키 이름이 든 까닭은 길 수 있어 단추 뒤에 둠 (작업 964,
 *   docs/chromite/generic-keys.md)
 * - 2026-12-28 행 복제와 위·아래 행 값 복사가 메모리에 다 있는 LOB와 기하도 복사하고, 복사하지 못한 칸은 경고 색으로 보이며 값 없이 저장하는
 *   열을 저장 확인이나 저장 뒤 메시지에 적음 (작업 975, docs/chromite/swing-grid-editing.md "복사하지 못한 값")
 * - 2026-12-28 오류를 보이는 칸을 값과 구별되는 {@link ErrorCell}로 두고 복사할 때 NULL로 바꿈. 오류 글이 값으로 복사되었다
 *   (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-29 목록 편집기를 고르지 않고 떠나면 칸을 그대로 둠. 새 행의 값 없는 칸이 NULL을 넣은 칸이 된다 (작업 1194,
 *   docs/chromite/swing-grid-editing.md "새 행의 NULL")
 * - 2026-12-29 내보내기가 읽을 칸의 내용({@link #getExportContents})에 표에서 넣은 LOB와, 읽지 않은 LOB가 든 배열·구조체를 더함 (작업 1209,
 *   docs/chromite/swing-data-transfer.md "잘린 글")
 * - 2026-12-29 CSV 내보내기는 표가 줄여 보이는 소수 초도 씀({@link Host#getCellValues}) (작업 1184, docs/chromite/exact-times.md "CSV와 XML")
 * - 2026-12-29 복사가 이진 값을 파일처럼 {@code 0x…}로 전부 씀({@link #getCopyData}). {@code abab...}이 값처럼 복사되었다 (작업 1223,
 *   docs/chromite/swing-result-viewer.md "긴 LOB 칸"). 붙여넣기는 그 글을 이진 열의 바이트로 읽음 ({@link #pasteValue})
 * - 2026-12-29 SQL이 다른 열로 읽을 이름의 열은 도움말, 값 편집, 붙여넣기가 고칠 수 없는 까닭을 말함
 *   (작업 979, docs/chromite/generic-keys.md "이름이 따옴표째인 열")
 * - 2026-12-29 SQL Server sql_variant의 이진 값도 {@code 0x…}로 복사함({@link #getCopyData}): 다시 붙여넣으면 이진 값이다 (작업 1254,
 *   docs/chromite/swing-result-viewer.md "긴 LOB 칸")
 */
final class ResultSetGrid extends JPanel {

    private static final Log log = Log.getLog(ResultSetGrid.class);

    /**
     * Marker of a NULL value in {@link Data#rows()}; its text is what Ctrl+C copies.
     */
    static final Object NULL_VALUE = new Object() {
        @Override
        public String toString() {
            return "NULL"; //$NON-NLS-1$
        }
    };

    /**
     * A cell of {@link Data#rows()} whose value can't be read or calculated: the grid shows the error, and what takes values from
     * the grid takes NULL.
     */
    record ErrorCell(@NotNull String error) {
        @Override
        public String toString() {
            return NLS.bind(EditorMessages.editor_grid_cell_error, error);
        }
    }

    private static final int MIN_COLUMN_WIDTH = 40;
    private static final int MAX_COLUMN_WIDTH = 320;
    private static final int MEASURED_ROWS = 200;

    // The look and feel's (BasicTableUI) action names of the Shift keys: "selectNextRowExtendSelection",
    // "scrollDownExtendSelection", "selectLastColumnExtendSelection"…, and Shift+Space
    private static final String EXTEND_SELECTION_ACTION_SUFFIX = "ExtendSelection"; //$NON-NLS-1$
    private static final String EXTEND_TO_ACTION = "extendTo"; //$NON-NLS-1$

    /**
     * The lines a press on the row numbers or the column names selected whole.
     */
    private enum HeaderLines {
        ROWS,
        COLUMNS
    }

    /**
     * Show the script before every save (SWT {@code ResultSetPreferences.RESULT_SET_CONFIRM_BEFORE_SAVE}, off by default).
     */
    static final String PREF_CONFIRM_BEFORE_SAVE = "resultset.confirm.beforeSave"; //$NON-NLS-1$

    /**
     * Fetched result set.
     *
     * @param columns   column labels
     * @param numeric   whether a column holds numbers (right-aligned by default, {@link ResultSetDisplayOptions})
     * @param rows      display strings, {@link #NULL_VALUE} or {@link ErrorCell}s
     * @param values    per row, the original numbers, booleans and dates by column (null elsewhere), or null when the
     *                  row has none; used by the XLSX export for typed cells
     * @param bindings  column bindings of the result set (labels, data kinds, value handlers for the export)
     * @param truncated fetching stopped at the maximum row count
     */
    record Data(
        @NotNull String[] columns,
        @NotNull boolean[] numeric,
        @NotNull List<Object[]> rows,
        @NotNull List<Object[]> values,
        @NotNull DBDAttributeBinding[] bindings,
        boolean truncated
    ) {
    }

    /**
     * What a receiver delivers: the data, either the edit model of an editable result or why it is read-only, and
     * where the result was read from (with the cell values of the value panel).
     *
     * @param editingApplies the result is editable by what it is ({@link ResultSetEditModel#appliesEditing}): true with an
     *                       edit model, and without one when only the connection did not allow edits when it was read
     * @param exportQuery the query container that reads this result again on its own (the statement of the query
     *                    window's run that produced it; "Export Data…" runs it again for all rows), or null
     */
    record Fetched(
        @NotNull Data data,
        @Nullable ResultSetEditModel editModel,
        @Nullable String readOnlyReason,
        boolean editingApplies,
        @NotNull ResultSetSource source,
        @Nullable DBSDataContainer exportQuery
    ) {
        Fetched(@NotNull Data data, @Nullable ResultSetEditModel editModel, @Nullable String readOnlyReason, @NotNull ResultSetSource source) {
            this(data, editModel, readOnlyReason, editModel != null, source, null);
        }

        @NotNull
        Fetched withExportQuery(@NotNull DBSDataContainer query) {
            return new Fetched(data, editModel, readOnlyReason, editingApplies, source, query);
        }
    }

    /**
     * The query window side of a grid: where save results and errors go.
     */
    interface Host {
        void appendMessage(@NotNull String text);

        void appendError(@NotNull String text);

        /**
         * Tells about the undo script of a save; a query window adds a link that opens it.
         */
        default void appendUndoScript(@NotNull SqlEditorPanel.UndoOutcome outcome, @NotNull DBPDataSourceContainer container) {
            appendMessage(outcome.message());
        }

        /**
         * Brings the Messages tab to the front (a save failed).
         */
        void showMessages();

        /**
         * Pending changes or the saving state changed.
         */
        void editStateChanged();

        /**
         * The rows of a result changed after its query ran: the result viewer read it again (filter, server-side sort) or
         * read more rows.
         */
        default void rowsChanged() {
        }

        /**
         * A result viewer started a job that reads its result again after the query ran (Fetch next, Fetch all, a
         * re-read with a filter or a server sort, a foreign key navigation, Count Rows). The query window shows it as it
         * shows a run of the query (running state with the elapsed time, tab spinner, Stop) until {@link #readFinished};
         * Stop cancels the job. A host without a query window shows nothing more.
         *
         * @param text what the running state says ("Reading…", "Counting…")
         */
        default void readStarted(@NotNull AbstractJob job, @NotNull String text) {
        }

        /**
         * The job given to {@link #readStarted} ended (EDT).
         *
         * @param failed   it ended with an error, which the viewer shows
         * @param canceled it was canceled; the viewer did not show what it read
         */
        default void readFinished(@NotNull AbstractJob job, boolean failed, boolean canceled) {
        }

        /**
         * "Export Data…": runs the result's query again to export all rows, or exports the grid's fetched rows (all, or
         * the selected rows and columns) when the user chooses so in the wizard. The result viewer overrides it to apply
         * its filter and sort to the query.
         *
         * @param fetched the grid's rows and selection, or null when the query is not a query container
         */
        default void exportData(@NotNull Component parent, @NotNull DBSDataContainer query, @Nullable ResultSetFetchedRows fetched) {
            DataExportWizard.openForQuery(parent, new DataExportWizard.ResultSource("", query, null, null), fetched, List.of()); //$NON-NLS-1$
        }

        /**
         * The results shown beside this one that their queries can read again, this one among them: "Export Data…" lists them.
         */
        @NotNull
        default List<DataExportWizard.ResultSource> getExportResults() {
            return List.of();
        }

        /**
         * Edit Cell (F2, double click) on a LOB cell or on a value with a line break, or a click on the link of a LOB
         * cell that does not show its whole value ({@link #getPartialContent}): the value panel, which the result viewer
         * opens, shows and edits its value.
         * A grid without a viewer does nothing.
         */
        default void editInValuePanel() {
        }

        /**
         * Edit Value on a cell the grid does not edit: the result viewer shows a cursor's rows or a structure's
         * attributes read-only ({@link ResultSetValueDialogs#view}). A grid without a viewer shows nothing.
         *
         * @param row    row index of the table model
         * @param column model column index
         * @return whether a value was shown
         */
        default boolean viewValue(int row, int column) {
            return false;
        }

        /**
         * The LOB content of a cell whose text does not show it in full (a placeholder such as "[CLOB]", or the
         * value's beginning), or null: the grid draws the cell as a link to the value panel, and Copy and the CSV
         * export use its whole text when it is available without the database. A grid without a viewer has none.
         *
         * @param row    row index of the table model
         * @param column model column index
         */
        @Nullable
        default ResultSetCellContent getPartialContent(int row, int column) {
            return null;
        }

        /**
         * As {@link #getPartialContent}, and also for every binary value, for a LOB set in the grid and for an array or a structure
         * with a LOB that was not read ({@link ResultSetCellContent#UNREAD}): the cells whose text an export must not write as
         * their value.
         */
        @Nullable
        default ResultSetCellContent getExportContent(int row, int column) {
            return null;
        }

        /**
         * The values of all cells as they are now, by row and column of the table model, for an export that reads them in its
         * own thread. Empty when the host has none.
         */
        @NotNull
        default List<Object[]> getCellValues() {
            return List.of();
        }

        /**
         * The value object of a cell as the driver read it (or as the grid edited it), or null for NULL and when the host
         * has none: the export of the fetched rows writes it instead of the cell's text, which is not the value for binary
         * and other value objects. A grid without a viewer has none.
         *
         * @param row    row index of the table model
         * @param column model column index
         */
        @Nullable
        default Object getCellValue(int row, int column) {
            return null;
        }

        /**
         * "Define Virtual Key…" on a result that is read-only for want of a unique key, or null when the host can't
         * define one (a grid without a result viewer). The result viewer defines it and reads the result again.
         */
        @Nullable
        default Runnable defineVirtualKey() {
            return null;
        }

        /**
         * Whether {@link #openScript} opens a query window (a grid of a query window); otherwise statements are only
         * copied.
         */
        default boolean canOpenScript() {
            return false;
        }

        /**
         * Opens statements made from a result (Generate SQL) in a new query window of the connection, without running
         * them.
         *
         * @param location where the new window runs (the default schema or database of the result's session), or null
         */
        default void openScript(@NotNull DBPDataSourceContainer container, @Nullable DBSObject location, @NotNull String script) {
        }
    }

    /**
     * Value of a finished cell edit (the parsed value may be null).
     */
    private record EditedValue(@Nullable Object value) {
    }

    private final Data data;
    @Nullable
    private final DBSDataContainer exportQuery;
    @Nullable
    private final ResultSetEditModel editModel;
    /**
     * The result is editable by what it is ({@link Fetched#editingApplies()}): the edit commands are in its menu, enabled
     * only with an edit model.
     */
    private final boolean editingApplies;
    /**
     * Whether rows can be added to and deleted from the result's table (the table's features): Insert Row, Duplicate Row
     * and Delete Row apply.
     */
    private final boolean insertApplies;
    private final boolean deleteApplies;
    @Nullable
    private final DBCExecutionContext context;
    private final Host host;
    private final JTable table;
    private final GridModel gridModel;
    // Frozen leading columns (B-R24): the table's column model, header, painting and scrolling go through it
    private final ResultSetFrozenColumns frozen = new ResultSetFrozenColumns();
    private final ResultSetDisplayOptions displayOptions;
    private final JTable rowHeader;
    // The whole lines of the last press on row numbers or column names, until a selection of cells or Ctrl+A replaces it
    @Nullable
    private HeaderLines headerLines;
    // A Shift key action of the grid runs (installShiftKeys)
    private boolean shiftKeyRunning;
    private final JLabel statusLabel = new JLabel();
    private final List<Action> editActions = new ArrayList<>();
    private Action saveAction;
    private Action saveCommitAction;
    private JButton saveCommitButton;
    private Action cancelChangesAction;
    private Action previewChangesAction;
    private Action setNullAction;
    private Action setDefaultAction;
    private Action resetCellAction;
    private Action insertRowAction;
    private Action duplicateRowAction;
    private Action copyFromAboveAction;
    private Action copyFromBelowAction;
    private Action deleteRowsAction;
    private Action editCellAction;
    private Action editValueAction;
    private Action generateUuidAction;
    private Action undoAction;
    private Action redoAction;
    private Action pasteAction;
    private Action pasteSpecialAction;
    private Action copyAction;
    private Action copyWithHeadersAction;
    @Nullable
    private TextCellEditor textEditor;
    @Nullable
    private ChoiceCellEditor choiceEditor;
    @Nullable
    private String transientStatus;
    /**
     * Whether the save asked first: its question named the columns that lack a value in copied rows.
     */
    private boolean saveConfirmed;
    /**
     * Why the open cell editor did not take its text. It is true only while that editor is open: the strip shows it
     * until the editor is removed (Enter with a valid value, Esc, focus moving away, the table changing under it).
     */
    @Nullable
    private String editorInvalidStatus;
    /**
     * Why the result can't be edited (no edit model), as the strip above the grid says it.
     */
    @Nullable
    private final String readOnlyReason;
    /**
     * The find bar moved the current cell inside the selection: the cell shows the focus border also while the bar
     * has the keyboard focus.
     */
    private boolean foundCellShown;

    ResultSetGrid(@NotNull Fetched fetched, @NotNull Host host) {
        super(new BorderLayout());
        this.data = fetched.data();
        this.exportQuery = fetched.exportQuery();
        this.editModel = fetched.editModel();
        this.readOnlyReason = fetched.readOnlyReason();
        this.editingApplies = fetched.editingApplies();
        if (editModel != null) {
            insertApplies = editModel.isInsertSupported();
            deleteApplies = editModel.isDeleteSupported();
        } else {
            DBSEntity source = editingApplies ? DBExecUtils.detectSingleSourceTable(data.bindings()) : null;
            insertApplies = ResultSetEditModel.isFeatureSupported(source, DBSDataManipulator.FEATURE_DATA_INSERT);
            deleteApplies = ResultSetEditModel.isFeatureSupported(source, DBSDataManipulator.FEATURE_DATA_DELETE);
        }
        this.context = fetched.source().context();
        this.host = host;
        this.displayOptions = ResultSetDisplayOptions.read(context);
        gridModel = new GridModel();
        table = new JTable(gridModel) {
            @Override
            protected void paintComponent(Graphics g) {
                frozen.paintFrozen(this, g, () -> {
                    super.paintComponent(g);
                    paintHorizontalLines(this, g);
                }, frozenPart -> paintHorizontalLines(this, frozenPart));
            }

            @Override
            protected TableColumnModel createDefaultColumnModel() {
                return frozen.createColumnModel();
            }

            @Override
            protected JTableHeader createDefaultTableHeader() {
                return frozen.createHeader(columnModel);
            }

            @Override
            public int columnAtPoint(Point point) {
                return super.columnAtPoint(frozen.toNatural(this, point));
            }

            @Override
            public Rectangle getCellRect(int row, int column, boolean includeSpacing) {
                return frozen.toShown(this, column, super.getCellRect(row, column, includeSpacing));
            }

            /**
             * The table UI moves the cell editor to where it paints the cell, which is not where a frozen cell shows:
             * while frozen columns paint, the editor keeps its place and the cell under it paints as the others.
             */
            @Override
            public boolean isEditing() {
                return super.isEditing() && !frozen.isPainting();
            }

            @Override
            public void scrollRectToVisible(Rectangle rect) {
                super.scrollRectToVisible(frozen.toScrollTarget(this, rect));
            }

            @Override
            public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
                Rectangle area = frozen.toScrollingArea(visibleRect, orientation);
                return frozen.natural(() -> super.getScrollableUnitIncrement(area, orientation, direction));
            }

            @Override
            public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
                Rectangle area = frozen.toScrollingArea(visibleRect, orientation);
                return frozen.natural(() -> super.getScrollableBlockIncrement(area, orientation, direction));
            }

            @Override
            public TableCellEditor getCellEditor(int row, int column) {
                // Boolean and ENUM columns pick from a list; the others are typed (dates with a picker)
                if (choiceEditor != null && ChoiceCellEditor.hasChoices(editModel, convertColumnIndexToModel(column))) {
                    return choiceEditor;
                }
                return super.getCellEditor(row, column);
            }

            /**
             * Every way a cell edit starts passes here (F2 and Edit Cell, a double click): a value with a line break
             * opens the value panel instead, as a LOB cell does ({@link #isLineBreakCell}).
             */
            @Override
            public boolean editCellAt(int row, int column, EventObject event) {
                if (row >= 0 && row < getRowCount() && column >= 0 && column < getColumnCount()
                    && getCellEditor(row, column).isCellEditable(event) && isLineBreakCell(row, column)) {
                    // An open editor ends first, as super.editCellAt does
                    if (!isEditing() || getCellEditor().stopCellEditing()) {
                        host.editInValuePanel();
                    }
                    return false;
                }
                return super.editCellAt(row, column, event);
            }

            @Override
            public void removeEditor() {
                // Every way an edit ends passes here, also a removal without stop or cancel (columns replaced)
                super.removeEditor();
                if (editorInvalidStatus != null) {
                    editorInvalidStatus = null;
                    updateState();
                }
            }

            /**
             * Every cell selection passes here: a click or Shift+click on a cell, a drag, the plain arrow keys and the
             * Shift keys ({@code installShiftKeys}). Only a Shift key keeps a header selection's whole lines; any other
             * selection ends the header selection.
             */
            @Override
            public void changeSelection(int rowIndex, int columnIndex, boolean toggle, boolean extend) {
                if (shiftKeyRunning && extend && !toggle && extendHeaderSelection(rowIndex, columnIndex)) {
                    return;
                }
                headerLines = null;
                super.changeSelection(rowIndex, columnIndex, toggle, extend);
            }

            @Override
            public void selectAll() {
                headerLines = null;
                super.selectAll();
            }
        };
        // DataGrip grid: vertical lines in grid.line, horizontal lines in the lighter grid.lineSubtle (one JTable grid
        // color can't do both), column names left-aligned. The cells keep the look and feel's Table.font, the UI font
        // like the column header (user decision 2026-11-07, design-spec "font.grid")
        table.setShowVerticalLines(true);
        table.setShowHorizontalLines(false);
        table.setIntercellSpacing(new Dimension(1, 0));
        if (table.getTableHeader().getDefaultRenderer() instanceof JLabel headerRenderer) {
            headerRenderer.setHorizontalAlignment(SwingConstants.LEFT);
        }
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setCellSelectionEnabled(true);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new CellRenderer());
        // Typing does not start editing: unbound shortcuts (F5, Ctrl+N…) would otherwise open a cell editor first
        table.putClientProperty("JTable.autoStartsEdit", Boolean.FALSE); //$NON-NLS-1$
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE); //$NON-NLS-1$
        installShiftKeys();
        if (editModel != null) {
            textEditor = new TextCellEditor();
            choiceEditor = new ChoiceCellEditor();
            table.setDefaultEditor(Object.class, textEditor);
        }

        displayOptions.install(table);
        JScrollPane scrollPane = new JScrollPane(table);
        frozen.install(table, scrollPane);
        rowHeader = createRowHeader();
        scrollPane.setRowHeaderView(rowHeader);
        add(createStatusStrip(fetched.readOnlyReason()), BorderLayout.NORTH);
        add(scrollPane, BorderLayout.CENTER);
        fitColumnWidths(table, data, displayOptions);
        followCellPadding();
        installContextMenu();
        installContentLinks();
        installCopy();
        updateState();
    }

    //////////////////////////////////////////////////////////
    // Edit state

    boolean isDirty() {
        return editModel != null && editModel.isDirty();
    }

    boolean isSaving() {
        return editModel != null && editModel.isSaving();
    }

    int getChangeCount() {
        return editModel == null ? 0 : editModel.getChangeCount();
    }

    /**
     * The table of the grid, for the result viewer around it (selection, header, menu).
     */
    @NotNull
    JTable getTable() {
        return table;
    }

    /**
     * How many leading columns stay at the left while the grid scrolls sideways (0: none).
     */
    int getFrozenColumnCount() {
        return frozen.getCount();
    }

    /**
     * Freezes the first {@code count} shown columns, or unfreezes with 0.
     */
    void setFrozenColumnCount(int count) {
        frozen.setCount(count);
    }

    /**
     * Sets a cell from text as the cell editor does: the column's value handler makes the value (value panel,
     * record view).
     *
     * @param row    row index of the table
     * @param column model column index
     * @return null if the value was set, otherwise why it was not
     */
    @Nullable
    String setCellText(int row, int column, @NotNull String text) {
        return setCellObject(row, column, text);
    }

    /**
     * Sets a cell from an editor's value (text, or the bytes or text of a file loaded into a LOB cell): the column's
     * value handler makes the value.
     *
     * @return null if the value was set, otherwise why it was not
     */
    @Nullable
    String setCellObject(int row, int column, @NotNull Object input) {
        if (editModel == null || !editModel.isCellEditable(row, column)) {
            return editModel == null ? EditorMessages.editor_grid_cell_read_only : editModel.getCellReadOnlyText(column);
        }
        if (!stopEditing()) {
            return EditorMessages.editor_grid_invalid_editor;
        }
        try {
            editModel.setContent(row, column, editModel.parseObject(column, input), host.getCellValue(row, column));
        } catch (DBCException e) {
            return NLS.bind(EditorMessages.editor_grid_invalid_value, data.columns()[column], ErrorText.describeLine(e));
        }
        repaintKeepingSelection();
        return null;
    }

    /**
     * What a replace in the result did.
     *
     * @param replaced cells that got the new text
     * @param skipped  cells left as they were
     * @param reason   why the first cell was skipped, or null when none was
     */
    record ReplaceOutcome(int replaced, int skipped, @Nullable String reason) {
    }

    /**
     * Replace in the result (the find bar): sets cells from new texts as the cell editor does, the column's value
     * handler making the value. Only cells edited as text in the grid take one: read-only cells, deleted rows, LOB and
     * binary values (the grid may show only part of them) and values made in their dialog are skipped, as are texts
     * the column rejects. All changes are one undo step; nothing is written to the database before Save.
     *
     * @param rows    row index of the table of each cell
     * @param columns model column index of each cell
     * @param texts   the new text of each cell
     */
    @NotNull
    ReplaceOutcome replaceCellTexts(@NotNull int[] rows, @NotNull int[] columns, @NotNull String[] texts) {
        if (editModel == null) {
            return new ReplaceOutcome(0, texts.length, NLS.bind(EditorMessages.editor_grid_read_only, CommonUtils.notEmpty(readOnlyReason)));
        }
        if (editModel.isSaving()) {
            return new ReplaceOutcome(0, texts.length, EditorMessages.editor_grid_saving);
        }
        if (!stopEditing()) {
            return new ReplaceOutcome(0, texts.length, EditorMessages.editor_grid_invalid_editor);
        }
        int replaced = 0;
        int skipped = 0;
        String firstError = null;
        editModel.beginStep();
        try {
            for (int i = 0; i < texts.length; i++) {
                if (!editModel.isInlineEditable(rows[i], columns[i])) {
                    skipped++;
                    continue;
                }
                try {
                    editModel.setTypedValue(rows[i], columns[i], editModel.parseValue(columns[i], texts[i]));
                    replaced++;
                } catch (DBCException e) {
                    skipped++;
                    if (firstError == null) {
                        firstError = NLS.bind(EditorMessages.editor_grid_invalid_value, data.columns()[columns[i]], ErrorText.describeLine(e));
                    }
                }
            }
        } finally {
            editModel.endStep();
        }
        repaintKeepingSelection();
        return new ReplaceOutcome(replaced, skipped,
            skipped == 0 ? null : firstError != null ? firstError : GridNavMessages.gridnav_replace_skipped_readonly);
    }

    /**
     * Shows the focus border on the current cell also while the grid does not have the keyboard focus (the find bar
     * moved it inside the selection, which stays as the scope).
     */
    void setFoundCellShown(boolean shown) {
        if (foundCellShown != shown) {
            foundCellShown = shown;
            table.repaint();
        }
    }

    /**
     * The edit model of an editable result, or null (the result viewer's access for LOB files and the value panel).
     */
    @Nullable
    ResultSetEditModel getEditModel() {
        return editModel;
    }

    /**
     * The rows as the grid shows them now (with pending changes), for copying and exporting.
     */
    @NotNull
    Data getCurrentData() {
        if (editModel == null) {
            return data;
        }
        List<Object[]> rows = new ArrayList<>(editModel.getRowCount());
        List<Object[]> values = new ArrayList<>(editModel.getRowCount());
        for (int i = 0; i < editModel.getRowCount(); i++) {
            ResultSetEditModel.Row row = editModel.getRow(i);
            rows.add(row.display.clone());
            values.add(ResultSetGridReceiver.keepValues(row.values));
        }
        return new Data(data.columns(), data.numeric(), rows, values, data.bindings(), data.truncated());
    }

    /**
     * The rows for copying the selection (Copy, Copy with Headers, Copy As, Advanced Copy): {@link #getCurrentData} with the
     * whole text of the selected LOB cells that show only part of it, when the text is available without the database
     * ({@link ResultSetCellContent#readFullText}), binary values as the exports write them, and NULL for the selected cells that
     * show an error; or null when the user canceled reading the texts.
     */
    @Nullable
    Data getCopyData() {
        int[] rows = table.getSelectedRows();
        for (int i = 0; i < rows.length; i++) {
            rows[i] = table.convertRowIndexToModel(rows[i]);
        }
        return getCopyData(rows, getSelectedModelColumns());
    }

    /**
     * What a copy of this cell alone writes (the record view). Null for a cell without a value, such as one of a virtual
     * column after a fetch that failed.
     *
     * @throws CancellationException the user canceled reading the value
     */
    @Nullable
    Object getCopyValue(int row, int column) {
        Data copied = getCopyData(new int[]{row}, new int[]{column});
        if (copied == null) {
            throw new CancellationException();
        }
        return copied.rows().get(row)[column];
    }

    @Nullable
    private Data getCopyData(@NotNull int[] rows, @NotNull int[] columns) {
        // A bit string is shown whole, and as the text that a cell of its type reads
        Map<Long, String> texts = readFullTexts(getContents(rows, columns, (row, column) ->
            column < data.bindings().length && data.bindings()[column].getTypeID() == Types.BIT ? null : host.getExportContent(row, column)), true);
        if (texts == null) {
            return null;
        }
        Data current = getCurrentData();
        Map<Long, Object> replaced = new HashMap<>(texts);
        for (int row : rows) {
            for (int column : columns) {
                if (current.rows().get(row)[column] instanceof ErrorCell) {
                    replaced.put(cellKey(row, column), NULL_VALUE);
                } else if (column < data.bindings().length && ResultSetEditModel.isVariantColumn(data.bindings()[column])
                    && host.getCellValue(row, column) instanceof byte[] bytes
                ) {
                    // The files have these bytes as the grid shows them, without 0x. Pasted here, that would be a text
                    replaced.put(cellKey(row, column), ResultSetExport.getBinaryText(bytes, bytes.length));
                }
            }
        }
        if (replaced.isEmpty()) {
            return current;
        }
        List<Object[]> copied = new ArrayList<>(current.rows());
        for (Map.Entry<Long, Object> cell : replaced.entrySet()) {
            int row = (int) (cell.getKey() >>> 32);
            if (copied.get(row) == current.rows().get(row)) {
                copied.set(row, copied.get(row).clone());
            }
            copied.get(row)[(int) (long) cell.getKey()] = cell.getValue();
        }
        return new Data(current.columns(), current.numeric(), copied, current.values(), current.bindings(), current.truncated());
    }

    /**
     * The contents that the host has for the cells, by {@link #cellKey}.
     */
    @NotNull
    private static Map<Long, ResultSetCellContent> getContents(
        @NotNull int[] rows,
        @NotNull int[] columns,
        @NotNull BiFunction<Integer, Integer, ResultSetCellContent> host
    ) {
        Map<Long, ResultSetCellContent> contents = new HashMap<>();
        for (int row : rows) {
            for (int column : columns) {
                ResultSetCellContent content = host.apply(row, column);
                if (content != null) {
                    contents.put(cellKey(row, column), content);
                }
            }
        }
        return contents;
    }

    /**
     * The contents of every cell whose text is not its value, for the exports of the fetched rows, which read them
     * one cell at a time while they write (so that only one cell's text is in memory at once).
     */
    @NotNull
    Map<Long, ResultSetCellContent> getExportContents() {
        Map<Long, ResultSetCellContent> contents = new HashMap<>();
        for (int row = 0; row < gridModel.getRowCount(); row++) {
            for (int column = 0; column < data.columns().length; column++) {
                ResultSetCellContent content = host.getExportContent(row, column);
                if (content != null) {
                    contents.put(cellKey(row, column), content);
                }
            }
        }
        return contents;
    }

    /**
     * The key of a cell (model row and column) in the maps of whole texts.
     */
    static long cellKey(int row, int column) {
        return ((long) row << 32) | column;
    }

    /**
     * Reads the whole texts of LOB cells for a copy in a background job; the progress dialog shows only when it takes
     * a while (many or long temporary files). A text that can't be read without the database, or a file that fails,
     * leaves the cell's text.
     *
     * @param binary whether binary contents have a text too, that of the exports
     * @return the texts by {@link #cellKey} (empty when there is nothing to read), or null when canceled
     */
    @Nullable
    private Map<Long, String> readFullTexts(@NotNull Map<Long, ResultSetCellContent> contents, boolean binary) {
        if (contents.isEmpty()) {
            return Map.of();
        }
        try {
            return ProgressDialog.runTask(EditorMessages.editor_grid_copy, monitor -> {
                Map<Long, String> texts = new HashMap<>();
                monitor.beginTask(EditorMessages.editor_grid_copy, contents.size());
                for (Map.Entry<Long, ResultSetCellContent> content : contents.entrySet()) {
                    if (monitor.isCanceled()) {
                        throw new DBInterruptedException("Copy canceled"); //$NON-NLS-1$
                    }
                    try {
                        String text = content.getValue().readFullText();
                        byte[] bytes = text == null && binary ? content.getValue().getBytesInMemory() : null;
                        if (bytes != null) {
                            text = ResultSetExport.getBinaryText(bytes, bytes.length);
                        }
                        if (text != null) {
                            texts.put(content.getKey(), text);
                        }
                    } catch (IOException e) {
                        log.debug("Can't read the whole text of a LOB to copy", e);
                    }
                    monitor.worked(1);
                }
                monitor.done();
                return texts;
            });
        } catch (DBException e) {
            // Canceled: nothing is copied
            return null;
        }
    }

    /**
     * Status strip above the grid: Save / Cancel and the pending changes of an editable result, or why it is read-only.
     */
    @NotNull
    private JComponent createStatusStrip(@Nullable String readOnlyReason) {
        JPanel strip = new JPanel(new BorderLayout());
        strip.setBorder(BorderFactory.createEmptyBorder(1, 2, 1, 2));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Label.disabledForeground"); //$NON-NLS-1$
        if (editingApplies) {
            saveAction = createAction(EditorMessages.editor_common_save, UiKeys.command(KeyEvent.VK_S), () -> save(false));
            saveAction.putValue(Action.SHORT_DESCRIPTION, UiKeys.format(EditorMessages.editor_grid_save_tip, saveAction));
            saveCommitAction = createAction(GridEditMessages.gridedit_save_commit, null, () -> save(false, true, false));
            saveCommitAction.putValue(Action.SHORT_DESCRIPTION, GridEditMessages.gridedit_save_commit_tip);
            cancelChangesAction = createAction(EditorMessages.editor_common_cancel, null, this::cancelChanges);
            cancelChangesAction.putValue(Action.SHORT_DESCRIPTION, EditorMessages.editor_grid_cancel_tip);
        }
        if (editModel != null) {
            buttons.add(createStripButton(saveAction));
            // Only where Save leaves the changes in the open transaction (isSavedInOpenTransaction)
            saveCommitButton = createStripButton(saveCommitAction);
            buttons.add(saveCommitButton);
            buttons.add(createStripButton(cancelChangesAction));
        } else {
            statusLabel.setText(NLS.bind(EditorMessages.editor_grid_read_only, CommonUtils.notEmpty(readOnlyReason)));
            // The reason may be a database error (reading the table's keys failed)
            statusLabel.setToolTipText(statusLabel.getText());
        }
        // No unique key: a virtual key makes the table editable (SWT ValidateUniqueKeyUsageDialog)
        Runnable defineKey = editModel == null && ResultSetEditModel.isNoKeyReason(readOnlyReason)
            ? host.defineVirtualKey() : null;
        // The short fixed text: the button follows it. With the name of a key it can be long: the button is first then
        boolean statusFirst = defineKey != null && EditorMessages.editor_grid_reason_no_unique_key.equals(readOnlyReason);
        if (statusFirst) {
            buttons.add(statusLabel);
        }
        if (defineKey != null) {
            Action defineKeyAction = createAction(GridNavMessages.gridnav_vkey_define, null, defineKey);
            defineKeyAction.putValue(Action.SHORT_DESCRIPTION, GridNavMessages.gridnav_vkey_define_tip);
            buttons.add(createStripButton(defineKeyAction));
        }
        if (!statusFirst) {
            // The status takes the room that is left and is cut with "…" there (the full text is its tool tip): a
            // flow row would wrap a long error to a second line that its height does not show
            if (buttons.getComponentCount() == 0) {
                statusLabel.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 0));
            }
            strip.add(statusLabel, BorderLayout.CENTER);
        }
        if (buttons.getComponentCount() > 0) {
            strip.add(buttons, BorderLayout.WEST);
        }
        return strip;
    }

    @NotNull
    private static JButton createStripButton(@NotNull Action action) {
        JButton button = new JButton(action);
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        button.setFocusable(false);
        return button;
    }

    /**
     * Updates the actions and the status strip after a change of the data or of the saving state.
     */
    private void updateState() {
        boolean hasRows = gridModel.getRowCount() > 0;
        copyAction.setEnabled(hasRows);
        copyWithHeadersAction.setEnabled(hasRows);
        if (editModel == null) {
            if (editingApplies) {
                // Read while the connection did not allow edits: the commands apply to the result, none is possible
                // (their keys are not bound)
                for (Action action : new Action[]{saveAction, saveCommitAction, cancelChangesAction, previewChangesAction, editCellAction,
                    editValueAction, setNullAction, setDefaultAction, generateUuidAction, resetCellAction, copyFromAboveAction,
                    copyFromBelowAction, undoAction, redoAction, pasteAction, pasteSpecialAction}) {
                    action.setEnabled(false);
                }
                ContextMenus.set(insertRowAction, insertApplies, false);
                ContextMenus.set(duplicateRowAction, insertApplies, false);
                ContextMenus.set(deleteRowsAction, deleteApplies, false);
            }
            return;
        }
        boolean saving = editModel.isSaving();
        boolean dirty = editModel.isDirty();
        boolean inOpenTransaction = isSavedInOpenTransaction();
        saveAction.setEnabled(dirty && !saving);
        saveCommitAction.setEnabled(dirty && !saving && inOpenTransaction);
        saveCommitButton.setVisible(inOpenTransaction);
        cancelChangesAction.setEnabled(dirty && !saving);
        previewChangesAction.setEnabled(dirty && !saving);
        editCellAction.setEnabled(!saving);
        editValueAction.setEnabled(!saving && hasRows);
        setNullAction.setEnabled(!saving);
        setDefaultAction.setEnabled(!saving && hasRows);
        generateUuidAction.setEnabled(!saving && hasRows);
        resetCellAction.setEnabled(!saving && dirty);
        // Insert and delete apply when the table can take them (kind); saving and rows are now
        ContextMenus.set(insertRowAction, insertApplies, !saving);
        ContextMenus.set(duplicateRowAction, insertApplies, !saving && hasRows);
        copyFromAboveAction.setEnabled(!saving && hasRows);
        copyFromBelowAction.setEnabled(!saving && hasRows);
        ContextMenus.set(deleteRowsAction, deleteApplies, !saving && hasRows);
        undoAction.setEnabled(!saving && editModel.canUndo());
        redoAction.setEnabled(!saving && editModel.canRedo());
        pasteAction.setEnabled(!saving && hasRows);
        pasteSpecialAction.setEnabled(!saving);
        String text;
        String notice = editorInvalidStatus != null ? editorInvalidStatus : transientStatus;
        if (saving) {
            text = EditorMessages.editor_grid_saving;
        } else if (notice != null) {
            text = notice;
        } else {
            int changes = editModel.getChangeCount();
            String table = editModel.getSingleSource() != null ? editModel.getSingleSource().getName() : "";
            text = changes == 0 ? NLS.bind(EditorMessages.editor_grid_editable_none, table)
                : NLS.bind(changes == 1 ? EditorMessages.editor_grid_editable_one : EditorMessages.editor_grid_editable_many, table, changes);
        }
        statusLabel.setText(text);
        // An invalid value's message holds the typed text and the parser's error: it may be cut
        statusLabel.setToolTipText(!saving ? notice : null);
        host.editStateChanged();
    }

    private void dataChanged() {
        transientStatus = null;
        gridModel.fireTableDataChanged();
        rowHeader.revalidate();
        rowHeader.repaint();
        updateState();
    }

    //////////////////////////////////////////////////////////
    // Editing (EDT)

    private void editSelectedCell() {
        int row = table.getSelectedRow();
        int column = table.getSelectedColumn();
        if (row < 0 || column < 0) {
            return;
        }
        if (isPanelEditedCell(row, column) || isContentLink(row, column)) {
            host.editInValuePanel();
            return;
        }
        if (editModel != null && editModel.isDialogOnlyColumn(table.convertColumnIndexToModel(column))) {
            // Oracle object and collection types are edited in their dialog only
            editValueInDialog();
            return;
        }
        if (table.editCellAt(row, column)) {
            Component editor = table.getEditorComponent();
            if (editor != null) {
                editor.requestFocusInWindow();
            }
        }
    }

    /**
     * An editable LOB cell: edited in the value panel, not in the grid.
     */
    private boolean isPanelEditedCell(int row, int viewColumn) {
        int column = table.convertColumnIndexToModel(viewColumn);
        return editModel != null && editModel.isContentColumn(column) && editModel.isCellEditable(row, column);
    }

    /**
     * A cell of the text editor whose edit text holds a line break: edited in the value panel, not in the grid. The
     * text editor is one line and would save its line feeds as spaces ({@link ResultSetEditModel#hasLineBreak}).
     */
    private boolean isLineBreakCell(int row, int viewColumn) {
        if (editModel == null || !table.isCellEditable(row, viewColumn) || table.getCellEditor(row, viewColumn) != textEditor) {
            return false;
        }
        return ResultSetEditModel.hasLineBreak(editModel.getEditText(table.convertRowIndexToModel(row), table.convertColumnIndexToModel(viewColumn)));
    }

    /**
     * A LOB cell that does not show its whole value ({@link Host#getPartialContent}): a link to the value panel, in
     * editable and read-only results alike.
     */
    private boolean isContentLink(int row, int viewColumn) {
        return host.getPartialContent(table.convertRowIndexToModel(row), table.convertColumnIndexToModel(viewColumn)) != null;
    }

    /**
     * Whether a point is on the text of a cell (where a link is drawn), not on the empty rest of the cell: a click
     * there opens the link, a click elsewhere only selects the cell.
     */
    private boolean isOnCellText(int row, int viewColumn, @NotNull Point point) {
        if (!(table.prepareRenderer(table.getCellRenderer(row, viewColumn), row, viewColumn) instanceof JLabel label)) {
            return false;
        }
        Rectangle cell = table.getCellRect(row, viewColumn, false);
        Insets insets = label.getInsets();
        int available = cell.width - insets.left - insets.right;
        String text = CommonUtils.notEmpty(label.getText());
        // A text of more characters than pixels fills the cell (every character is at least a pixel wide): not measured
        int textWidth = text.length() >= available ? available : Math.min(label.getFontMetrics(label.getFont()).stringWidth(text), available);
        int x = label.getHorizontalAlignment() == SwingConstants.RIGHT ? cell.x + cell.width - insets.right - textWidth : cell.x + insets.left;
        return point.x >= x && point.x < x + textWidth;
    }

    /**
     * F2 in a read-only result: a LOB cell that does not show its whole value opens the value panel, as its link does.
     */
    private void openSelectedContent() {
        int row = table.getSelectedRow();
        int column = table.getSelectedColumn();
        if (row >= 0 && column >= 0 && isContentLink(row, column)) {
            host.editInValuePanel();
        }
    }

    /**
     * The grid's rows as shown and its selection, for the export of the fetched rows (in data order, as the copy
     * of the selection), or null when the query is not a query container.
     */
    @Nullable
    private ResultSetFetchedRows createFetchedRows(@NotNull DBSDataContainer query) {
        if (!(query instanceof SQLQueryContainer queryContainer)) {
            return null;
        }
        int[] rows = table.getSelectedRows();
        for (int i = 0; i < rows.length; i++) {
            rows[i] = table.convertRowIndexToModel(rows[i]);
        }
        int[] columns = getSelectedModelColumns();
        Arrays.sort(rows);
        Arrays.sort(columns);
        Data current = getCurrentData();
        List<Object[]> cellValues = new ArrayList<>(current.rows().size());
        for (int row = 0; row < current.rows().size(); row++) {
            Object[] values = new Object[current.columns().length];
            for (int column = 0; column < values.length; column++) {
                values[column] = host.getCellValue(row, column);
            }
            cellValues.add(values);
        }
        return new ResultSetFetchedRows(queryContainer, current, cellValues, getExportContents(), rows, columns);
    }

    /**
     * Model column indexes of the selected columns.
     */
    @NotNull
    private int[] getSelectedModelColumns() {
        int[] columns = table.getSelectedColumns();
        for (int i = 0; i < columns.length; i++) {
            columns[i] = table.convertColumnIndexToModel(columns[i]);
        }
        return columns;
    }

    private void setSelectedToNull() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        boolean changed = false;
        editModel.beginStep();
        try {
            for (int row : table.getSelectedRows()) {
                for (int modelColumn : getSelectedModelColumns()) {
                    if (editModel.isCellEditable(row, modelColumn)) {
                        editModel.setValue(row, modelColumn, null);
                        changed = true;
                    }
                }
            }
        } finally {
            editModel.endStep();
        }
        if (changed) {
            repaintKeepingSelection();
        }
    }

    /**
     * Set to Default (SWT {@code cell.setDefault}): the handler's default value, e.g. the current time.
     */
    private void setSelectedToDefault() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        int count;
        editModel.beginStep();
        try {
            count = editModel.setDefaults(table.getSelectedRows(), getSelectedModelColumns());
        } finally {
            editModel.endStep();
        }
        repaintKeepingSelection();
        if (count == 0) {
            setTransientStatus(GridEditMessages.gridedit_no_default);
        }
    }

    /**
     * Edit Value… (SWT "Open value editor", Shift+Enter): the value dialog of the selected cell
     * ({@link ResultSetValueDialogs}); a LOB cell opens the value panel as Edit Cell does.
     */
    private void editValueInDialog() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        int row = table.getSelectedRow();
        int viewColumn = table.getSelectedColumn();
        if (row < 0 || viewColumn < 0) {
            return;
        }
        if (isPanelEditedCell(row, viewColumn) || isContentLink(row, viewColumn)) {
            host.editInValuePanel();
            return;
        }
        int column = table.convertColumnIndexToModel(viewColumn);
        if (!editModel.isDialogEditable(row, column)) {
            // A cursor or a structure that is not edited is still shown (View Value)
            if (!host.viewValue(row, column)) {
                setTransientStatus(editModel.getCellReadOnlyText(column));
            }
            return;
        }
        if (ResultSetValueDialogs.getKind(editModel, column) == null) {
            setTransientStatus(ValueEditMessages.valueedit_no_dialog);
            return;
        }
        ResultSetValueDialogs.Picked picked = ResultSetValueDialogs.edit(table, editModel, row, column);
        if (picked == null) {
            return;
        }
        try {
            editModel.setTypedValue(row, column, picked.input() == null ? null : editModel.parseObject(column, picked.input()));
        } catch (DBCException e) {
            setTransientStatus(NLS.bind(EditorMessages.editor_grid_invalid_value_status, data.columns()[column], ErrorText.describeLine(e)));
            return;
        }
        repaintKeepingSelection();
    }

    /**
     * Generate UUID (SWT {@code generate.uuid}): a new random UUID in each selected text or UUID cell, made by the
     * column's handler (a UUID object, or its text). Other cells are skipped and counted. One undo step.
     */
    private void generateUuids() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        int set = 0;
        int skipped = 0;
        editModel.beginStep();
        try {
            for (int row : table.getSelectedRows()) {
                for (int column : getSelectedModelColumns()) {
                    if (!editModel.isInlineEditable(row, column) || !isUuidColumn(data.bindings()[column])) {
                        skipped++;
                        continue;
                    }
                    try {
                        editModel.setValue(row, column, editModel.parseObject(column, UUID.randomUUID().toString()));
                        set++;
                    } catch (DBCException e) {
                        skipped++;
                    }
                }
            }
        } finally {
            editModel.endStep();
        }
        repaintKeepingSelection();
        if (skipped > 0) {
            setTransientStatus(NLS.bind(ValueEditMessages.valueedit_uuid_skipped, set, skipped));
        }
    }

    /**
     * A column that can hold a UUID: text (SQL Server {@code uniqueidentifier}, MariaDB {@code UUID}, character
     * columns), an {@code OBJECT} column edited as text (PostgreSQL {@code uuid}), or a UUID value handler.
     */
    private static boolean isUuidColumn(@NotNull DBDAttributeBinding binding) {
        if (binding.getDataKind() == DBPDataKind.STRING || binding.getDataKind() == DBPDataKind.OBJECT) {
            return true;
        }
        try {
            return UUID.class.isAssignableFrom(binding.getValueHandler().getValueObjectType(binding));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Reset Cell (SWT {@code cell.reset}): the selected cells get the values read from the database back.
     */
    private void resetSelectedCells() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        editModel.beginStep();
        try {
            for (int row : table.getSelectedRows()) {
                for (int modelColumn : getSelectedModelColumns()) {
                    editModel.resetCell(row, modelColumn);
                }
            }
        } finally {
            editModel.endStep();
        }
        repaintKeepingSelection();
    }

    /**
     * Duplicate Row (SWT {@code row.copy}): copies of the selected rows below them.
     */
    private void duplicateSelectedRows() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        int[] selected = table.getSelectedRows();
        if (selected.length == 0) {
            return;
        }
        ResultSetEditModel.ReceivedValues received = readReceivedValues(selected, IntStream.range(0, data.columns().length).toArray());
        if (received == null) {
            return;
        }
        int position = table.getSelectionModel().getMaxSelectionIndex() + 1;
        int skipped;
        try {
            skipped = editModel.duplicateRows(selected, position, received);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(GridEditMessages.gridedit_duplicate_row, EditorMessages.editor_grid_cant_add_row, e);
            return;
        }
        int column = Math.max(table.getSelectedColumn(), 0);
        dataChanged();
        table.changeSelection(position, column, false, false);
        table.changeSelection(position + selected.length - 1, column, false, true);
        table.requestFocusInWindow();
        if (skipped > 0) {
            setTransientStatus(NLS.bind(GridEditMessages.gridedit_duplicate_skipped, skipped));
        }
    }

    /**
     * The values of cells whose value the edit model does not hold, from what the result viewer has without the database: a
     * LOB read whole, also into a local file, and a geometry. Null when the user canceled reading the local files.
     */
    @Nullable
    private ResultSetEditModel.ReceivedValues readReceivedValues(@NotNull int[] rows, @NotNull int[] columns) {
        Map<Long, String> texts = readFullTexts(getContents(rows, columns, host::getPartialContent), false);
        if (texts == null) {
            return null;
        }
        return (row, column) -> {
            Object value = host.getCellValue(row, column);
            if (!(value instanceof ResultSetCellContent content)) {
                return value;
            }
            String wholeText = content.isPartial() ? texts.get(cellKey(row, column)) : String.valueOf(editModel.getRow(row).display[column]);
            DBDContent copy = content.toCopyValue(editModel.getExecutionContext(), wholeText);
            // As the value panel's text: the handler makes the column's own kind of content of a string (XML, JSON). In a
            // binary column it would read the string as the hexadecimal digits of bytes
            return copy instanceof JDBCContentChars && editModel.isTextContentColumn(column) ? copy.getRawValue() : copy;
        };
    }

    /**
     * Copy from the Row Above / Below (SWT {@code row.copy.from.above/below}).
     */
    private void copyFromAdjacentRow(boolean fromAbove) {
        if (editModel == null || !stopEditing()) {
            return;
        }
        int[] selected = table.getSelectedRows();
        int[] columns = getSelectedModelColumns();
        int[] sources = Arrays.stream(selected).map(row -> fromAbove ? row - 1 : row + 1)
            .filter(row -> row >= 0 && row < editModel.getRowCount()).toArray();
        ResultSetEditModel.ReceivedValues received = readReceivedValues(sources, columns);
        if (received == null) {
            return;
        }
        int skipped = 0;
        editModel.beginStep();
        try {
            skipped = editModel.copyFromAdjacent(selected, columns, fromAbove, received);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(fromAbove ? GridEditMessages.gridedit_copy_from_above : GridEditMessages.gridedit_copy_from_below,
                GridEditMessages.gridedit_cant_copy_values, e);
        } finally {
            editModel.endStep();
        }
        repaintKeepingSelection();
        if (skipped > 0) {
            setTransientStatus(NLS.bind(GridEditMessages.gridedit_copy_skipped, skipped));
        }
    }

    private void undo() {
        if (editModel != null && stopEditing() && editModel.undo()) {
            repaintKeepingSelection();
        }
    }

    private void redo() {
        if (editModel != null && stopEditing() && editModel.redo()) {
            repaintKeepingSelection();
        }
    }

    //////////////////////////////////////////////////////////
    // Paste (EDT)

    /**
     * Pastes the clipboard text into the cells from the selected one on (SWT paste and Paste Special): lines are
     * rows and tabs separate the values, as a spreadsheet copies them. One value with several selected cells fills
     * them all. Values go through the columns' handlers; cells that can't be edited and values a column rejects are
     * skipped and counted. All changes are one undo step.
     *
     * @param options null for a plain paste (no new rows, no NULL marker)
     */
    private void paste(@Nullable ResultSetPaste.Options options) {
        if (editModel == null || !stopEditing()) {
            return;
        }
        String text = ResultSetPaste.readClipboard();
        if (text == null) {
            return;
        }
        ResultSetPaste.Options effective = options != null ? options : ResultSetPaste.Options.PLAIN;
        List<String[]> lines = ResultSetPaste.parse(text, effective.ignoreQuotes());
        if (lines.isEmpty()) {
            return;
        }
        int startRow = table.getSelectionModel().getLeadSelectionIndex();
        int startColumn = table.getColumnModel().getSelectionModel().getLeadSelectionIndex();
        if (startRow < 0 || startColumn < 0) {
            if (!effective.insertNewRows() || table.getColumnCount() == 0) {
                return;
            }
            startRow = gridModel.getRowCount();
            startColumn = 0;
        }
        int[] counts = new int[2];
        String[] firstError = new String[1];
        editModel.beginStep();
        try {
            if (lines.size() == 1 && lines.getFirst().length == 1 && table.getSelectedRowCount() * table.getSelectedColumnCount() > 1) {
                // One value into every selected cell
                for (int row : table.getSelectedRows()) {
                    for (int column : getSelectedModelColumns()) {
                        pasteValue(row, column, lines.getFirst()[0], effective, counts, firstError);
                    }
                }
            } else {
                for (int i = 0; i < lines.size(); i++) {
                    int row = startRow + i;
                    if (row >= gridModel.getRowCount()) {
                        if (!effective.insertNewRows() || !editModel.isInsertSupported()) {
                            counts[1] += lines.size() - i;
                            break;
                        }
                        editModel.addRow(gridModel.getRowCount());
                    }
                    String[] values = lines.get(i);
                    for (int j = 0; j < values.length; j++) {
                        int viewColumn = startColumn + j;
                        if (viewColumn >= table.getColumnCount()) {
                            counts[1] += values.length - j;
                            break;
                        }
                        pasteValue(row, table.convertColumnIndexToModel(viewColumn), values[j], effective, counts, firstError);
                    }
                }
            }
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(GridEditMessages.gridedit_paste, EditorMessages.editor_grid_cant_add_row, e);
        } finally {
            editModel.endStep();
        }
        dataChanged();
        if (startRow < gridModel.getRowCount()) {
            table.changeSelection(startRow, startColumn, false, false);
        }
        table.requestFocusInWindow();
        if (counts[1] > 0) {
            setTransientStatus(NLS.bind(GridEditMessages.gridedit_paste_skipped, new Object[]{counts[0], counts[1],
                firstError[0] != null ? firstError[0] : GridEditMessages.gridedit_paste_skipped_readonly}));
        }
    }

    private void pasteValue(
        int row,
        int column,
        @NotNull String text,
        @NotNull ResultSetPaste.Options options,
        @NotNull int[] counts,
        @NotNull String[] firstError
    ) {
        // LOB cells take text only when their column holds text (JSON, XML, CLOB), the others the bytes of a copied binary value.
        // In a column that takes both, a binary cell stays one, as when a file is loaded
        boolean binary = editModel.isContentColumn(column) && !editModel.isTextContentColumn(column);
        byte[] bytes = binary || editModel.isAnyValueColumn(column) && ResultSetViewerPanel.isBinaryValue(host.getCellValue(row, column))
            ? ResultSetExport.parseBinaryText(text) : null;
        if (!editModel.isCellEditable(row, column) || binary && bytes == null) {
            counts[1]++;
            if (firstError[0] == null) {
                firstError[0] = editModel.getWriteRefusal(column);
            }
            return;
        }
        try {
            Object value = options.isNull(text) ? null : editModel.parseObject(column, bytes != null ? bytes : text);
            editModel.setContent(row, column, value, host.getCellValue(row, column));
            counts[0]++;
        } catch (DBCException e) {
            counts[1]++;
            if (firstError[0] == null) {
                firstError[0] = NLS.bind(EditorMessages.editor_grid_invalid_value, data.columns()[column], ErrorText.describeLine(e));
            }
        }
    }

    private void pasteSpecial() {
        ResultSetPaste.Options options = ResultSetPaste.askOptions(this);
        if (options != null) {
            paste(options);
        }
    }

    private void setTransientStatus(@NotNull String text) {
        transientStatus = text;
        updateState();
    }

    /**
     * Shows a notice in the status strip of an editable result until the next change (the result viewer's external
     * editor). A read-only result keeps its reason there.
     */
    void showStatus(@NotNull String text) {
        setTransientStatus(text);
    }

    private void insertRow() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        int selected = table.getSelectedRow();
        int index = selected < 0 ? editModel.getRowCount() : table.getSelectionModel().getMaxSelectionIndex() + 1;
        int position;
        try {
            position = editModel.addRow(index);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(EditorMessages.editor_grid_insert_row, EditorMessages.editor_grid_cant_add_row, e);
            return;
        }
        dataChanged();
        table.changeSelection(position, 0, false, false);
        table.requestFocusInWindow();
    }

    private void deleteSelectedRows() {
        if (editModel == null || !stopEditing()) {
            return;
        }
        int[] rows = table.getSelectedRows();
        if (rows.length == 0) {
            return;
        }
        int lead = rows[0];
        int column = Math.max(table.getSelectedColumn(), 0);
        editModel.deleteRows(rows);
        dataChanged();
        if (gridModel.getRowCount() > 0) {
            table.changeSelection(Math.min(lead, gridModel.getRowCount() - 1), column, false, false);
        }
    }

    /**
     * Reverts all pending changes: Cancel, and the result viewer when it keeps the result for going back after a
     * foreign key navigation whose "discard the changes?" the user confirmed.
     */
    void cancelChanges() {
        if (editModel == null || editModel.isSaving()) {
            return;
        }
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        editModel.revertAll();
        dataChanged();
    }

    /**
     * Finishes a cell edit in progress.
     *
     * @return false if the editor holds an invalid value (it stays open)
     */
    private boolean stopEditing() {
        return !table.isEditing() || table.getCellEditor().stopCellEditing();
    }

    private void repaintKeepingSelection() {
        transientStatus = null;
        table.repaint();
        rowHeader.repaint();
        updateState();
    }

    //////////////////////////////////////////////////////////
    // Save (EDT)

    /**
     * Saves the pending changes in a background job.
     *
     * @param wait wait for the save in a progress dialog (closing a query window or the application)
     * @return whether the changes were saved; without waiting, whether the save started
     */
    boolean save(boolean wait) {
        return save(wait, false, false);
    }

    /**
     * @param commit  Save and Commit: where the save goes into the open transaction ({@link #isSavedInOpenTransaction}),
     *                commit it after the statements (SWT {@code applyAndCommitChanges}); if the transaction already
     *                holds earlier changes, ask first (Cancel is the default). Elsewhere the save commits anyway.
     * @param preview show the statements first even when the option and the connection type don't ask for it
     *                (SWT "Generate Script")
     */
    private boolean save(boolean wait, boolean commit, boolean preview) {
        if (editModel == null || editModel.isSaving() || !stopEditing()) {
            return false;
        }
        if (!editModel.isDirty()) {
            return true;
        }
        if (!SwingPlatformUI.checkWriteHours(List.of(editModel.getExecutionContext().getDataSource().getContainer()), this,
            EditorMessages.editor_grid_save_job)
        ) {
            return false;
        }
        boolean commitAfter = commit && isSavedInOpenTransaction();
        if (commitAfter && !confirmCommitEarlierChanges()) {
            return false;
        }
        ResultSetEditPersister persister = new ResultSetEditPersister(editModel);
        String tableName = editModel.getSingleSource() != null ? editModel.getSingleSource().getName() : EditorMessages.editor_grid_results;
        try {
            persister.checkEntityIdentifiers();
        } catch (DBException e) {
            reportSaveError(tableName, e, ResultSetEditPersister.TransactionMode.NONE, DBDResultSetDataUpdater.FailedSaveRollback.NONE, false);
            return false;
        }
        saveConfirmed = preview || isSavePreviewRequired();
        if (saveConfirmed && !confirmSave(persister, tableName)) {
            return false;
        }
        long startTime = System.currentTimeMillis();
        editModel.setSaving(true);
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }
        updateState();
        DataUpdaterJob job = persister.createSaveJob(commitAfter, outcome -> finishSave(tableName, outcome, startTime));
        if (wait) {
            ProgressDialog.waitForJob(EditorMessages.editor_grid_save_job, job);
            return job.getError() == null && persister.isEverythingSaved();
        }
        job.schedule();
        return true;
    }

    /**
     * A save leaves the changes in the open transaction: the result's session is in manual commit mode, or the user began
     * a transaction with a statement in auto-commit mode (the query manager's record, no driver call; the save asks the database).
     */
    private boolean isSavedInOpenTransaction() {
        // Without an edit model (a result read while the connection did not allow edits) the context it was read in
        DBCExecutionContext session = editModel != null ? editModel.getExecutionContext() : context;
        if (session == null) {
            return false;
        }
        QMTransactionState state = QMUtils.getTransactionState(session);
        return state.isTransactionMode() || state.isOpen();
    }

    /**
     * Save and Commit commits the whole open transaction. When it already holds changes made before (other
     * statements of the query window, an earlier save), the user confirms that they are committed too.
     *
     * @return true to go on
     */
    private boolean confirmCommitEarlierChanges() {
        QMTransactionState state = QMUtils.getTransactionState(editModel.getExecutionContext());
        if (!state.isOpen() || state.getUpdateCount() == 0) {
            return true;
        }
        return SwingPlatformUI.confirmChange(this, NLS.bind(GridEditMessages.gridedit_commit_earlier, state.getUpdateCount()),
            GridEditMessages.gridedit_save_commit, GridEditMessages.gridedit_save_commit, JOptionPane.WARNING_MESSAGE);
    }

    /**
     * Whether the save shows its statements first, as SWT {@code ResultSetViewer.applyChanges}: the option or the
     * connection type's "Confirm data changes" or "Type the connection name before writes".
     */
    private boolean isSavePreviewRequired() {
        DBPDataSourceContainer container = editModel.getExecutionContext().getDataSource().getContainer();
        return container.getPreferenceStore().getBoolean(PREF_CONFIRM_BEFORE_SAVE)
            || container.getConnectionConfiguration().getConnectionType().isConfirmDataChange()
            || ConnectionNameRow.isRequired(container);
    }

    /**
     * Shows the statements of the save and asks whether to run them (SWT {@code SavePreviewDialog}).
     *
     * @return true to save; false if the user canceled or the statements could not be made (the changes stay pending)
     */
    private boolean confirmSave(@NotNull ResultSetEditPersister persister, @NotNull String tableName) {
        persister.setUndoScript(UndoScripts.isSaving());
        DataUpdaterJob job = persister.createScriptJob();
        ProgressDialog.waitForJob(EditorMessages.editor_grid_preview_job, job);
        if (job.getError() != null) {
            reportSaveError(tableName, job.getError(), ResultSetEditPersister.TransactionMode.NONE, DBDResultSetDataUpdater.FailedSaveRollback.NONE, false);
            return false;
        }
        DBPDataSourceContainer container = editModel.getExecutionContext().getDataSource().getContainer();
        String header = NLS.bind(EditorMessages.editor_grid_preview_header, new Object[]{
            container.getName(),
            persister.getInsertCount(), persister.getUpdateCount(), persister.getDeleteCount()});
        Set<String> notCopied = editModel.getNotCopiedColumns(editModel.getAllRows());
        if (!notCopied.isEmpty()) {
            header += "\n" + NLS.bind(GridEditMessages.gridedit_not_copied_columns, String.join(", ", notCopied)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        UndoScriptRow[] undoRow = new UndoScriptRow[1];
        undoRow[0] = new UndoScriptRow(() -> {
            persister.setUndoScript(undoRow[0].isUndoSelected());
            if (undoRow[0].isUndoSelected()) {
                ProgressDialog.waitForJob(EditorMessages.editor_grid_preview_job, persister.createScriptJob());
                showUndoRefusal(persister, undoRow[0]);
            }
        });
        showUndoRefusal(persister, undoRow[0]);
        if (ScriptPreviewDialog.confirmSave(this, container, EditorMessages.editor_grid_preview_title, header,
            persister.getScript(EditorMessages.editor_grid_preview_comment), EditorMessages.editor_common_save,
            persister.hasChildReferences() ? showScript -> createDeleteChildRowsOption(persister, showScript, undoRow[0]) : null, undoRow[0])) {
            persister.setUndoScript(undoRow[0].isUndoSelected());
            return true;
        }
        transientStatus = NLS.bind(EditorMessages.editor_grid_save_canceled, getChangeCount());
        updateState();
        return false;
    }

    /**
     * Shows why the last script job found that no undo script can be made, or that one can and what becomes of the rows of
     * other tables.
     */
    private static void showUndoRefusal(@NotNull ResultSetEditPersister persister, @NotNull UndoScriptRow undoRow) {
        String refusal = persister.getUndoRefusal();
        undoRow.setBox(refusal == null, refusal == null && UndoScripts.isSaving());
        SQLUndoScript.ChildRows childRows = persister.getUndoChildRows();
        List<String> texts = new ArrayList<>();
        if (refusal != null) {
            texts.add(refusal);
        }
        String others = SqlConfirmDialog.describeChildRows(childRows);
        if (others != null) {
            texts.add(others);
        }
        if (!childRows.unsaved().isEmpty()) {
            texts.add(SqlConfirmDialog.describeUnsavedTables(childRows.unsaved()));
        }
        undoRow.showLine(texts.isEmpty() ? null : String.join(" · ", texts), !childRows.unsaved().isEmpty()); //$NON-NLS-1$
    }

    /**
     * The preview's "Delete child rows" (SWT {@code SavePreviewDialog} "Delete cascade"): off when the preview opens and
     * not remembered. A change makes the statements again (the child rows are read in a job with a progress dialog) and
     * shows them; if that fails or is canceled, the box goes back to the setting of the script shown.
     */
    @NotNull
    private JComponent createDeleteChildRowsOption(
        @NotNull ResultSetEditPersister persister,
        @NotNull Consumer<String> showScript,
        @NotNull UndoScriptRow undoRow
    ) {
        JCheckBox box = new JCheckBox(GridEditMessages.gridedit_delete_child_rows);
        box.setToolTipText(GridEditMessages.gridedit_delete_child_rows_tip);
        box.addActionListener(e -> {
            boolean on = box.isSelected();
            persister.setDeleteChildRows(on);
            DataUpdaterJob job = persister.createScriptJob();
            ProgressDialog.waitForJob(EditorMessages.editor_grid_preview_job, job);
            Throwable error = job.getError();
            if (error == null) {
                showScript.accept(persister.getScript(EditorMessages.editor_grid_preview_comment));
                showUndoRefusal(persister, undoRow);
                return;
            }
            if (!(error instanceof DBInterruptedException)) {
                DBWorkbench.getPlatformUI().showError(EditorMessages.editor_grid_preview_title, null, error);
            }
            // The save runs with the setting of the script shown
            persister.setDeleteChildRows(!on);
            box.setSelected(!on);
        });
        return box;
    }

    private void finishSave(@NotNull String tableName, @NotNull ResultSetEditPersister.Outcome outcome, long startTime) {
        Throwable error = outcome.error();
        if (error != null && outcome.transaction() == ResultSetEditPersister.TransactionMode.OPEN_TRANSACTION
            && outcome.rollback() == DBDResultSetDataUpdater.FailedSaveRollback.KEPT && !outcome.connectionLost()) {
            // The grid stays in saving state until the answer is carried out: it decides which rows count as saved
            askAfterFailedSave(tableName, outcome, error);
            return;
        }
        editModel.setSaving(false);
        Set<String> notCopied = editModel.getNotCopiedColumns(outcome.executedRows());
        List<ResultSetEditModel.Row> refreshRows = acceptExecuted(outcome);
        Throwable commitError = outcome.commitError();
        SwingIdleTransactionService.FailedCommit failedCommit = outcome.failedCommit();
        if (failedCommit == SwingIdleTransactionService.FailedCommit.LOST) {
            reportSaveUnknown(tableName, error != null ? error : commitError, EditorMessages.editor_grid_commit_unknown);
            reportUndoScript(outcome);
        } else if (error != null && outcome.connectionLost()) {
            reportSaveInterrupted(tableName, error, outcome.transaction());
        } else if (error == null && commitError != null && failedCommit == SwingIdleTransactionService.FailedCommit.ROLLED_BACK) {
            // The database ended the transaction at the failed commit: nothing was saved, the changes stay pending
            reportSaveError(tableName, commitError, GridEditMessages.gridedit_commit_rolled_back);
        } else if (error == null) {
            boolean anySaved = !outcome.executedRows().isEmpty();
            if (anySaved) {
                host.appendMessage(NLS.bind(EditorMessages.editor_grid_saved,
                    new Object[]{tableName, outcome.inserted(), outcome.updated(), outcome.deleted()}));
                reportNotCopied(notCopied);
            }
            if (outcome.zeroRowChanges() > 0) {
                host.appendMessage(NLS.bind(EditorMessages.editor_grid_zero_rows, outcome.zeroRowChanges()));
            }
            if (outcome.committed()) {
                host.appendMessage(GridEditMessages.gridedit_committed);
            } else if (anySaved && outcome.transaction() == ResultSetEditPersister.TransactionMode.OPEN_TRANSACTION
                && failedCommit == SwingIdleTransactionService.FailedCommit.OPEN) {
                host.appendMessage(EditorMessages.editor_grid_open_transaction);
            }
            if (commitError != null) {
                // Only what the database said after the failed commit (SwingIdleTransactionService.checkFailedCommit)
                String failed = failedCommit == SwingIdleTransactionService.FailedCommit.OPEN
                    ? GridEditMessages.gridedit_commit_failed
                    : GridEditMessages.gridedit_commit_failed_unknown;
                host.appendError(failed + "\n" + ErrorText.describe(commitError)); //$NON-NLS-1$
                host.showMessages();
            }
            reportUndoScript(outcome);
            host.appendMessage(NLS.bind(EditorMessages.editor_grid_save_time, System.currentTimeMillis() - startTime));
            reportPendingRows(tableName, outcome);
            if (isDisplayable()) {
                ResultSetEditPersister.refreshRows(editModel, refreshRows, refreshed -> {
                    refreshed.forEach((row, values) -> editModel.replaceValues(row, values[0], values[1]));
                    table.repaint();
                });
            }
        } else {
            reportSaveError(tableName, error, outcome.transaction(), outcome.rollback(), !outcome.executedRows().isEmpty());
            reportNotCopied(notCopied);
            reportUndoScript(outcome);
        }
        if (outcome.manualCommit()) {
            host.appendError(EditorMessages.editor_grid_manual_commit);
            host.showMessages();
        }
    }

    /**
     * The rows of a save without an error that are not saved, or not known to be: they stay pending, and the user sees it as
     * after a failed save.
     */
    private void reportPendingRows(@NotNull String tableName, @NotNull ResultSetEditPersister.Outcome outcome) {
        if (outcome.unknownRows() > 0) {
            reportPendingRows(NLS.bind(EditorMessages.editor_grid_rows_unknown, tableName, outcome.unknownRows()),
                EditorMessages.editor_grid_save_unknown);
        }
        if (outcome.notSaved() > 0) {
            reportPendingRows(NLS.bind(EditorMessages.editor_grid_rows_not_saved, tableName, outcome.notSaved()),
                EditorMessages.editor_grid_save_failed);
        }
    }

    /**
     * @param status {@code {0}} = the pending changes
     */
    private void reportPendingRows(@NotNull String message, @NotNull String status) {
        host.appendError(message);
        host.showMessages();
        transientStatus = NLS.bind(status, getChangeCount());
        updateState();
    }

    /**
     * Names the columns that copied rows were saved without, unless the question before the save did.
     */
    private void reportNotCopied(@NotNull Set<String> columns) {
        if (!saveConfirmed && !columns.isEmpty()) {
            host.appendMessage(NLS.bind(GridEditMessages.gridedit_not_copied_columns, String.join(", ", columns))); //$NON-NLS-1$
        }
    }

    private void reportUndoScript(@NotNull ResultSetEditPersister.Outcome outcome) {
        if (outcome.undoScript() != null) {
            host.appendUndoScript(outcome.undoScript(), editModel.getExecutionContext().getDataSource().getContainer());
        }
    }

    /**
     * Accepts the rows whose statements ran as saved, with their generated keys, and keeps the user's place.
     *
     * @return the accepted rows that are still in the grid (not deleted), to be read again
     */
    @NotNull
    private List<ResultSetEditModel.Row> acceptExecuted(@NotNull ResultSetEditPersister.Outcome outcome) {
        outcome.generatedKeys().run();
        List<ResultSetEditModel.Row> refreshRows = new ArrayList<>();
        for (ResultSetEditModel.Row row : outcome.executedRows()) {
            if (row.state != ResultSetEditModel.RowState.REMOVED) {
                refreshRows.add(row);
            }
        }
        int selectedRow = table.getSelectedRow();
        int selectedColumn = table.getSelectedColumn();
        editModel.acceptSaved(outcome.executedRows());
        dataChanged();
        if (selectedRow >= 0 && selectedColumn >= 0 && gridModel.getRowCount() > 0) {
            // A data change clears the selection; keep the user's place
            table.changeSelection(Math.min(selectedRow, gridModel.getRowCount() - 1), selectedColumn, false, false);
        }
        return refreshRows;
    }

    /**
     * After a failed save in the open transaction of a driver without savepoints ({@code FailedSaveRollback.KEPT}):
     * nothing was undone, and only the whole transaction could be, with the user's work from before the save. Asks
     * Roll Back / Keep (user decision 2026-12-07 "B: 실패 뒤 묻기") with the title and Roll Back button of the other
     * uncommitted-transaction questions ({@code ExitTransactionCheck}) and the database's error in short form
     * ({@link ErrorText#summary}); Keep is the default, and closing the question keeps too. Roll Back takes the common path of Query &gt; Roll Back ({@link SwingIdleTransactionService#endTransaction}),
     * so the query manager and the transaction state see a user's rollback; the user's edits stay as unsaved changes.
     * When that path did not end the transaction, the save's statements are still in it and count as kept.
     */
    private void askAfterFailedSave(
        @NotNull String tableName,
        @NotNull ResultSetEditPersister.Outcome outcome,
        @NotNull Throwable error
    ) {
        DBCExecutionContext session = editModel.getExecutionContext();
        long transactionStart = QMUtils.getTransactionState(session).getTransactionStartTime();
        String[] options = {UpdateMessages.exit_txn_rollback, EditorMessages.editor_grid_keep};
        // The database's error decides the answer (a value to fix: Keep; anything else: Roll Back), so it is in the
        // question; its short form, in the app's message component (fixed width, a scroll bar for a long text)
        String question = NLS.bind(EditorMessages.editor_grid_no_savepoint_question, tableName) + "\n\n" + ErrorText.summary(error); //$NON-NLS-1$
        int answer = JOptionPane.showOptionDialog(this, SwingPlatformUI.createMessageComponent(question),
            UpdateMessages.exit_txn_title, JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]);
        if (answer != 0) {
            keepAfterFailedSave(tableName, outcome, error);
            return;
        }
        SwingIdleTransactionService.endTransactionAndReport(this, session, transactionStart, false, rolledBack -> {
            if (!rolledBack) {
                keepAfterFailedSave(tableName, outcome, error);
                return;
            }
            editModel.setSaving(false);
            reportSaveError(tableName, error, EditorMessages.editor_grid_rollback_whole);
        });
    }

    /**
     * Nothing is sent: the statements of the failed save that ran before the error stay in the open transaction, so their
     * rows show as saved; the failed and not run rows stay to be saved.
     */
    private void keepAfterFailedSave(
        @NotNull String tableName,
        @NotNull ResultSetEditPersister.Outcome outcome,
        @NotNull Throwable error
    ) {
        editModel.setSaving(false);
        Set<String> notCopied = editModel.getNotCopiedColumns(outcome.executedRows());
        acceptExecuted(outcome);
        reportSaveError(tableName, error, outcome.transaction(), outcome.rollback(), !outcome.executedRows().isEmpty());
        reportNotCopied(notCopied);
    }

    /**
     * @param rollback what the failed save undid in the open transaction: the message says whether the user's earlier
     *                 changes in it are still there
     */
    private void reportSaveError(
        @NotNull String tableName,
        @NotNull Throwable error,
        @NotNull ResultSetEditPersister.TransactionMode transaction,
        @NotNull DBDResultSetDataUpdater.FailedSaveRollback rollback,
        boolean partlyApplied
    ) {
        String applied = switch (transaction) {
            case SAVE_TRANSACTION -> rollback == DBDResultSetDataUpdater.FailedSaveRollback.FAILED
                ? EditorMessages.editor_grid_rollback_failed
                : EditorMessages.editor_grid_rollback_save;
            case OPEN_TRANSACTION -> switch (rollback) {
                case SERVER_ENDED -> EditorMessages.editor_grid_rollback_server;
                // The user chose Keep (askAfterFailedSave)
                case KEPT -> partlyApplied ? EditorMessages.editor_grid_kept_partly : EditorMessages.editor_grid_kept;
                case FAILED -> EditorMessages.editor_grid_rollback_failed;
                case OWN, NONE -> EditorMessages.editor_grid_rollback_open;
            };
            case NONE -> partlyApplied
                ? EditorMessages.editor_grid_partly_applied
                : EditorMessages.editor_grid_nothing_saved;
        };
        reportSaveError(tableName, error, applied);
    }

    /**
     * @param applied what of the save is applied and what is left in the grid
     */
    private void reportSaveError(@NotNull String tableName, @NotNull Throwable error, @NotNull String applied) {
        host.appendError(NLS.bind(EditorMessages.editor_grid_cant_save, tableName, applied) + "\n" + ErrorText.describe(error)); //$NON-NLS-1$
        host.showMessages();
        transientStatus = NLS.bind(EditorMessages.editor_grid_save_failed, getChangeCount());
        updateState();
    }

    /**
     * The connection was lost while the statements of a save ran: in a transaction nothing was committed yet, without
     * transactions the statement that was running may have been done.
     */
    private void reportSaveInterrupted(
        @NotNull String tableName,
        @NotNull Throwable error,
        @NotNull ResultSetEditPersister.TransactionMode transaction
    ) {
        if (transaction == ResultSetEditPersister.TransactionMode.NONE) {
            reportSaveUnknown(tableName, error, EditorMessages.editor_grid_statement_unknown);
        } else {
            // The driver's error: the reconnect's text (DBExecUtils.tryExecuteReconnectOnly) says that a part may be saved, which is
            // so only without a transaction
            boolean reconnected = error.getCause() == null && error.getSuppressed().length > 0;
            reportSaveError(tableName, reconnected ? error.getSuppressed()[0] : error, EditorMessages.editor_grid_lost_before_commit);
        }
    }

    /**
     * It is not known whether the changes were saved. They stay pending, and only the user's next save sends them again.
     *
     * @param message {@code {0}} = the table
     */
    private void reportSaveUnknown(@NotNull String tableName, @NotNull Throwable error, @NotNull String message) {
        // The message says already what an unanswered commit's own text says
        Throwable driverError = error instanceof DBCUnansweredCommitException && error.getCause() != null ? error.getCause() : error;
        host.appendError(NLS.bind(message, tableName) + "\n" + ErrorText.describe(driverError)); //$NON-NLS-1$
        host.showMessages();
        transientStatus = NLS.bind(EditorMessages.editor_grid_save_unknown, getChangeCount());
        updateState();
    }

    //////////////////////////////////////////////////////////
    // Actions and menus

    /**
     * The cell menu. Each command answers whether it applies to this result and cell (shown) and whether it is possible
     * now (enabled); {@link ContextMenus#tidy} shows the ones that apply when the menu opens (docs/chromite/context-menus.md
     * "결과 그리드").
     */
    private void installContextMenu() {
        copyAction = createAction(EditorMessages.editor_grid_copy, UiKeys.command(KeyEvent.VK_C),
            () -> TransferHandler.getCopyAction().actionPerformed(new ActionEvent(table, ActionEvent.ACTION_PERFORMED, "copy"))); //$NON-NLS-1$
        copyWithHeadersAction = createAction(EditorMessages.editor_grid_copy_with_headers,
            UiKeys.command(KeyEvent.VK_C, InputEvent.SHIFT_DOWN_MASK),
            () -> {
                Data copyData = getCopyData();
                Transferable contents = copyData == null ? null : ResultSetCopyFormats.copySelection(table, copyData, true);
                if (contents != null) {
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(contents, null);
                }
            });
        Action exportCsvAction = createAction(EditorMessages.editor_grid_export_csv, null, () -> ResultSetExport.exportCsv(table, getCurrentData(), getExportContents(), host.getCellValues()));
        Action exportXlsxAction = createAction(EditorMessages.editor_grid_export_xlsx, null, () -> ResultSetExport.exportXlsx(table, getCurrentData(), getExportContents(), host.getCellValues()));
        Action openXlsxAction = createAction(EditorMessages.editor_grid_open_xlsx, null, () -> ResultSetExport.openXlsx(getCurrentData(), getExportContents(), host.getCellValues()));
        openXlsxAction.putValue(Action.SHORT_DESCRIPTION, EditorMessages.editor_grid_open_xlsx_tip);
        ContextMenus.setApplies(openXlsxAction, ResultSetExport.canOpenXlsx());
        Action exportDataAction = createAction(EditorMessages.editor_grid_export_data, null, () -> {
            if (exportQuery != null) {
                host.exportData(table, exportQuery, createFetchedRows(exportQuery));
            }
        });
        // Applies to the result of one SELECT (kind); its statements are counted with the query's data source (now)
        boolean queryExportable = DataExportWizard.canExportQuery(exportQuery);
        ContextMenus.set(exportDataAction, DataExportWizard.appliesExportQuery(exportQuery), queryExportable);
        exportDataAction.putValue(Action.SHORT_DESCRIPTION, queryExportable
            ? EditorMessages.editor_grid_export_data_tip
            : NLS.bind(EditorMessages.editor_grid_export_data_blocked, EditorMessages.editor_common_not_connected));
        // Ctrl+C stays with the table's transfer handler; the menu only shows it
        bindKey(table, JComponent.WHEN_FOCUSED, copyWithHeadersAction, "chromite.copyWithHeaders"); //$NON-NLS-1$

        JPopupMenu popupMenu = new JPopupMenu();
        JMenuItem saveCommitItem = null;
        if (editingApplies) {
            editCellAction = createAction(EditorMessages.editor_grid_edit_cell, KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), this::editSelectedCell);
            setNullAction = createAction(EditorMessages.editor_grid_set_null, UiKeys.command(KeyEvent.VK_0), this::setSelectedToNull);
            // Shortcuts of SWT's result set commands (ui.editors.data plugin.xml at 263b8ddb45); Reset Cell's Esc is
            // left out: in the grid Esc cancels a cell edit
            setDefaultAction = createAction(GridEditMessages.gridedit_set_default,
                UiKeys.command(KeyEvent.VK_BACK_SPACE), this::setSelectedToDefault);
            resetCellAction = createAction(GridEditMessages.gridedit_reset_cell, null, this::resetSelectedCells);
            // SWT "Open value editor" (Shift+Enter) and "Generate UUID" (Ctrl+Shift+Alt+U)
            editValueAction = createAction(ValueEditMessages.valueedit_edit_value,
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), this::editValueInDialog);
            editValueAction.putValue(Action.SHORT_DESCRIPTION, ValueEditMessages.valueedit_edit_value_tip);
            generateUuidAction = createAction(ValueEditMessages.valueedit_generate_uuid,
                UiKeys.command(KeyEvent.VK_U, InputEvent.SHIFT_DOWN_MASK | InputEvent.ALT_DOWN_MASK),
                this::generateUuids);
            insertRowAction = createAction(EditorMessages.editor_grid_insert_row, KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, InputEvent.ALT_DOWN_MASK), this::insertRow);
            duplicateRowAction = createAction(GridEditMessages.gridedit_duplicate_row,
                UiKeys.command(KeyEvent.VK_INSERT, InputEvent.ALT_DOWN_MASK), this::duplicateSelectedRows);
            copyFromAboveAction = createAction(GridEditMessages.gridedit_copy_from_above,
                UiKeys.command(KeyEvent.VK_D), () -> copyFromAdjacentRow(true));
            copyFromBelowAction = createAction(GridEditMessages.gridedit_copy_from_below,
                UiKeys.command(KeyEvent.VK_D, InputEvent.ALT_DOWN_MASK), () -> copyFromAdjacentRow(false));
            deleteRowsAction = createAction(EditorMessages.editor_grid_delete_row, KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), this::deleteSelectedRows);
            undoAction = createAction(GridEditMessages.gridedit_undo, UiKeys.command(KeyEvent.VK_Z), this::undo);
            redoAction = createAction(GridEditMessages.gridedit_redo, UiKeys.command(KeyEvent.VK_Y), this::redo);
            pasteAction = createAction(GridEditMessages.gridedit_paste, UiKeys.command(KeyEvent.VK_V), () -> paste(null));
            pasteSpecialAction = createAction(GridEditMessages.gridedit_paste_special,
                UiKeys.command(KeyEvent.VK_V, InputEvent.SHIFT_DOWN_MASK), this::pasteSpecial);
            previewChangesAction = createAction(GridEditMessages.gridedit_preview_changes, null, () -> save(false, false, true));
            previewChangesAction.putValue(Action.SHORT_DESCRIPTION, GridEditMessages.gridedit_preview_changes_tip);
            Action saveMenuAction = createAction(EditorMessages.editor_grid_save_changes, (KeyStroke) saveAction.getValue(Action.ACCELERATOR_KEY), () -> save(false));
            Action cancelMenuAction = createAction(EditorMessages.editor_grid_cancel_changes, null, this::cancelChanges);
            // Keys only with an edit model: a result read while the connection did not allow edits shows the commands
            // disabled, and its keys keep reaching the table and the window as before
            if (editModel != null) {
                // F2 opens the grid's editor, or the value panel for a LOB cell
                for (Action action : new Action[]{editCellAction, editValueAction, setNullAction, setDefaultAction, generateUuidAction,
                    insertRowAction, duplicateRowAction, copyFromAboveAction, copyFromBelowAction, deleteRowsAction, undoAction, redoAction,
                    pasteAction, pasteSpecialAction}) {
                    bindKey(table, JComponent.WHEN_FOCUSED, action, "chromite." + action.getValue(Action.NAME)); //$NON-NLS-1$
                }
                // Ctrl+S in the grid or its cell editor saves the grid, even without changes, instead of reaching File > Save
                Action saveKeyAction = createAction(EditorMessages.editor_common_save, null, () -> save(false));
                getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
                    (KeyStroke) saveAction.getValue(Action.ACCELERATOR_KEY), "chromite.saveGrid"); //$NON-NLS-1$
                getActionMap().put("chromite.saveGrid", saveKeyAction); //$NON-NLS-1$
                // A double click on a LOB cell opens the value panel, on an Oracle object cell its dialog (the grid doesn't
                // edit them)
                table.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        int row = table.rowAtPoint(e.getPoint());
                        int column = table.columnAtPoint(e.getPoint());
                        if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e) || row < 0 || column < 0) {
                            return;
                        }
                        if (isPanelEditedCell(row, column)) {
                            host.editInValuePanel();
                        } else if (editModel.isDialogOnlyColumn(table.convertColumnIndexToModel(column))
                            && editModel.isCellEditable(row, table.convertColumnIndexToModel(column))) {
                            editValueInDialog();
                        }
                    }
                });
            }
            popupMenu.add(editCellAction);
            popupMenu.add(editValueAction);
            popupMenu.add(setNullAction);
            popupMenu.add(setDefaultAction);
            popupMenu.add(generateUuidAction);
            popupMenu.add(resetCellAction);
            popupMenu.addSeparator();
            popupMenu.add(insertRowAction);
            popupMenu.add(duplicateRowAction);
            popupMenu.add(copyFromAboveAction);
            popupMenu.add(copyFromBelowAction);
            popupMenu.add(deleteRowsAction);
            popupMenu.addSeparator();
            popupMenu.add(undoAction);
            popupMenu.add(redoAction);
            popupMenu.add(pasteAction);
            popupMenu.add(pasteSpecialAction);
            popupMenu.addSeparator();
            saveCommitItem = new JMenuItem(saveCommitAction);
            popupMenu.add(saveMenuAction);
            popupMenu.add(saveCommitItem);
            popupMenu.add(previewChangesAction);
            popupMenu.add(cancelMenuAction);
            popupMenu.addSeparator();
            saveMenuAction.setEnabled(false);
            cancelMenuAction.setEnabled(false);
            saveAction.addPropertyChangeListener(e -> saveMenuAction.setEnabled(saveAction.isEnabled()));
            cancelChangesAction.addPropertyChangeListener(e -> cancelMenuAction.setEnabled(cancelChangesAction.isEnabled()));
        }
        JMenuItem commitItem = saveCommitItem;
        popupMenu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                if (commitItem != null) {
                    // Save and Commit only means something where a save stays in the open transaction: hidden elsewhere although
                    // that can change (the exception of docs/chromite/context-menus.md "결과 그리드")
                    commitItem.putClientProperty(ContextMenus.APPLIES, isSavedInOpenTransaction());
                }
                // The result viewer adds its items with its own listener; either listener may run last
                ContextMenus.tidy(popupMenu);
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
            }
        });
        popupMenu.add(copyAction);
        popupMenu.add(copyWithHeadersAction);
        popupMenu.addSeparator();
        popupMenu.add(exportDataAction);
        popupMenu.add(exportCsvAction);
        popupMenu.add(exportXlsxAction);
        popupMenu.add(openXlsxAction);
        table.setComponentPopupMenu(popupMenu);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) {
                    int row = table.rowAtPoint(e.getPoint());
                    int column = table.columnAtPoint(e.getPoint());
                    if (row >= 0 && column >= 0 && !table.isCellSelected(row, column)) {
                        table.changeSelection(row, column, false, false);
                    }
                    table.requestFocusInWindow();
                }
            }
        });
    }

    /**
     * Links of LOB cells that do not show their whole value: a click on the cell's text (or a double click anywhere
     * in it) opens the value panel, a click elsewhere in the cell only selects it, and the hand cursor marks the text.
     * Modified clicks keep selecting (Ctrl / Command, Shift). F2 opens it from the keyboard: an editable result's Edit
     * Cell does, and a read-only result, which has no Edit Cell key, gets the key here.
     */
    private void installContentLinks() {
        MouseAdapter links = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.isShiftDown() || UiKeys.isCommandDown(e)) {
                    return;
                }
                int row = table.rowAtPoint(e.getPoint());
                int column = table.columnAtPoint(e.getPoint());
                if (row < 0 || column < 0 || !isContentLink(row, column)) {
                    return;
                }
                // A double click on an editable LOB cell opens the panel already (installContextMenu)
                if (e.getClickCount() == 1 ? isOnCellText(row, column, e.getPoint()) : e.getClickCount() == 2 && !isPanelEditedCell(row, column)) {
                    host.editInValuePanel();
                }
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int column = table.columnAtPoint(e.getPoint());
                boolean onLink = row >= 0 && column >= 0 && isContentLink(row, column) && isOnCellText(row, column, e.getPoint());
                Cursor cursor = onLink ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null;
                if (table.isCursorSet() ? table.getCursor() != cursor : cursor != null) {
                    table.setCursor(cursor);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (table.isCursorSet()) {
                    table.setCursor(null);
                }
            }
        };
        table.addMouseListener(links);
        table.addMouseMotionListener(links);
        if (editModel == null) {
            Action openContentAction = createAction("openContent", KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), this::openSelectedContent); //$NON-NLS-1$
            bindKey(table, JComponent.WHEN_FOCUSED, openContentAction, "chromite.openContent"); //$NON-NLS-1$
        }
    }

    /**
     * Ctrl+C (and Edit > Copy, the menu's Copy) copies the rows of {@link #getCopyData}, with the whole text of the
     * selected LOB cells that show only part of it, as {@link ResultSetCopyFormats#copySelection} writes them; nothing
     * when the user cancels reading the LOB texts.
     */
    private void installCopy() {
        table.setTransferHandler(new ResultSetCopyFormats.TableCopyHandler() {
            @Nullable
            @Override
            protected Transferable createTransferable(JComponent component) {
                Data copyData = getCopyData();
                return copyData == null ? null : ResultSetCopyFormats.copySelection(table, copyData, false);
            }
        });
    }

    private static void bindKey(@NotNull JComponent component, int condition, @NotNull Action action, @NotNull String key) {
        component.getInputMap(condition).put((KeyStroke) action.getValue(Action.ACCELERATOR_KEY), key);
        component.getActionMap().put(key, action);
    }

    @NotNull
    private static Action createAction(@NotNull String name, @Nullable KeyStroke accelerator, @NotNull Runnable task) {
        Action action = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.run();
            }
        };
        action.putValue(Action.ACCELERATOR_KEY, accelerator);
        return action;
    }

    //////////////////////////////////////////////////////////
    // Layout

    /**
     * Width of the row numbers up to {@code rowCount} (at least two digits). The digits of the UI font (the operating
     * system's) may be proportional (Pretendard, the earlier UI font: "1" is narrower than "0"), so a number's own width is not enough for the numbers
     * below it ("111" is narrower than "108"): the width is the digit count times the widest digit.
     */
    private static int getRowNumberWidth(@NotNull JTable header, int rowCount) {
        FontMetrics metrics = header.getFontMetrics(header.getFont());
        int digitWidth = 0;
        for (char digit = '0'; digit <= '9'; digit++) {
            digitWidth = Math.max(digitWidth, metrics.charWidth(digit));
        }
        return String.valueOf(Math.max(rowCount, 99)).length() * digitWidth;
    }

    /**
     * Column widths from the header and the first rows. The padding is not a constant: the header width is the
     * preferred width of the look and feel's header renderer (its cell margins, scaled), and the cells add the
     * insets of the cell border ({@code Table.cellMargins}, scaled) and the vertical grid line. With "fit to the values
     * only" the header measures one letter instead of the name ({@link ResultSetDisplayOptions#headerWidthValue}).
     */
    private static void fitColumnWidths(@NotNull JTable table, @NotNull Data data, @NotNull ResultSetDisplayOptions options) {
        FontMetrics cellMetrics = table.getFontMetrics(table.getFont());
        int cellPadding = getCellPadding(table);
        TableCellRenderer headerRenderer = table.getTableHeader().getDefaultRenderer();
        int measuredRows = Math.min(MEASURED_ROWS, data.rows().size());
        for (int column = 0; column < data.columns().length; column++) {
            int width = headerRenderer.getTableCellRendererComponent(table, options.headerWidthValue(data.columns()[column]), false, false, -1, column)
                .getPreferredSize().width + table.getIntercellSpacing().width;
            for (int row = 0; row < measuredRows; row++) {
                Object value = data.rows().get(row)[column];
                String text = value == NULL_VALUE ? NULL_VALUE.toString() : options.toCellText(toDisplayText(value));
                width = Math.max(width, cellMetrics.stringWidth(text) + cellPadding);
            }
            TableColumn tableColumn = table.getColumnModel().getColumn(column);
            tableColumn.setPreferredWidth(Math.clamp(width, UIScale.scale(MIN_COLUMN_WIDTH), UIScale.scale(MAX_COLUMN_WIDTH)));
        }
    }

    /**
     * The column widths (fitted, or changed by the user) and the row number width include the cell padding of the time
     * they were set. A density change at runtime ({@link UiDensity}) changes the cell and header margins by the same
     * amount, so every width changes by the padding difference: the texts keep their room (switching back from compact
     * mode would otherwise cut the header names).
     */
    private void followCellPadding() {
        int[] padding = {getCellPadding(table)};
        table.addPropertyChangeListener("UI", e -> { //$NON-NLS-1$
            int newPadding = getCellPadding(table);
            int delta = newPadding - padding[0];
            padding[0] = newPadding;
            if (delta == 0) {
                return;
            }
            for (int column = 0; column < table.getColumnCount(); column++) {
                TableColumn tableColumn = table.getColumnModel().getColumn(column);
                tableColumn.setPreferredWidth(tableColumn.getPreferredWidth() + delta);
            }
            TableColumn numberColumn = rowHeader.getColumnModel().getColumn(0);
            int width = numberColumn.getPreferredWidth() + delta;
            numberColumn.setPreferredWidth(width);
            rowHeader.setPreferredScrollableViewportSize(new Dimension(width, 0));
        });
    }

    /**
     * Left and right insets of a cell (the look and feel's cell border) plus the vertical grid line.
     */
    private static int getCellPadding(@NotNull JTable table) {
        Border border = UIManager.getBorder("Table.cellNoFocusBorder"); //$NON-NLS-1$
        Insets insets = border != null ? border.getBorderInsets(table) : new Insets(0, 0, 0, 0);
        return insets.left + insets.right + table.getIntercellSpacing().width;
    }

    /**
     * Horizontal grid lines (grid.lineSubtle) at the bottom of every visible row.
     */
    private static void paintHorizontalLines(@NotNull JTable table, @NotNull Graphics g) {
        Color color = UIManager.getColor("Chromite.Table.horizontalLineColor"); //$NON-NLS-1$
        Rectangle clip = g.getClipBounds();
        if (color == null || clip == null || table.getRowCount() == 0) {
            return;
        }
        int first = table.rowAtPoint(new Point(0, clip.y));
        int last = table.rowAtPoint(new Point(0, clip.y + clip.height - 1));
        if (first < 0) {
            return;
        }
        if (last < 0) {
            last = table.getRowCount() - 1;
        }
        g.setColor(color);
        for (int row = first; row <= last; row++) {
            Rectangle cell = table.getCellRect(row, 0, true);
            g.fillRect(clip.x, cell.y + cell.height - 1, clip.width, 1);
        }
    }

    /**
     * Row numbers like SSMS ({@code *} for a new row). A one-column table keeps the row heights of the grid; pressing
     * a number selects the row without scrolling the grid sideways, Ctrl and Shift add and extend as on the column names
     * ({@link #selectRows}), and a drag over the numbers selects the rows it passes. The numbers always stand beside the
     * grid's rows: the grid scrolls to the pressed or dragged row and the number column follows it.
     */
    @NotNull
    private JTable createRowHeader() {
        JTable header = new JTable(new AbstractTableModel() {
            @Override
            public int getRowCount() {
                return gridModel.getRowCount();
            }

            @Override
            public int getColumnCount() {
                return 1;
            }

            @Override
            public Object getValueAt(int rowIndex, int columnIndex) {
                if (editModel != null && editModel.getRow(rowIndex).state == ResultSetEditModel.RowState.ADDED) {
                    return "*"; //$NON-NLS-1$
                }
                return rowIndex + 1;
            }
        }) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                paintHorizontalLines(this, g);
                // 1px grid.line between the row numbers and the grid
                Color lineColor = UIManager.getColor("Table.gridColor"); //$NON-NLS-1$
                if (lineColor != null) {
                    g.setColor(lineColor);
                    g.fillRect(getWidth() - 1, 0, 1, getHeight());
                }
            }
        };
        gridModel.addTableModelListener(e -> ((AbstractTableModel) header.getModel()).fireTableDataChanged());
        header.setFocusable(false);
        header.setRowSelectionAllowed(false);
        header.setShowGrid(false);
        header.setRowHeight(table.getRowHeight());
        // The grid's row height comes from the theme (size.row.grid) and changes with the density (UiDensity)
        table.addPropertyChangeListener("rowHeight", e -> header.setRowHeight(table.getRowHeight())); //$NON-NLS-1$
        // DataGrip row numbers: grid background, text.secondary, left-aligned. A number never takes the selection or
        // focus look: a selected cell would seem to run on into the number column and then break off (user, 2026-11-08)
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable rowTable, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(rowTable, value, false, false, row, column);
                setBackground(rowTable.getBackground());
                setForeground(UIManager.getColor("Chromite.secondaryForeground")); //$NON-NLS-1$
                return this;
            }
        };
        renderer.setHorizontalAlignment(SwingConstants.LEFT);
        header.setDefaultRenderer(Object.class, renderer);
        int rowCount = gridModel.getRowCount();
        int width = getRowNumberWidth(header, rowCount) + getCellPadding(table);
        header.getColumnModel().getColumn(0).setPreferredWidth(width);
        header.setPreferredScrollableViewportSize(new Dimension(width, 0));
        MouseAdapter rowSelection = new MouseAdapter() {
            // The anchor row of a left press, from which a drag selects; -1 when no drag selects
            private int dragAnchor = -1;
            // The rows selected before a Ctrl press: a Ctrl drag adds its rows to them
            @Nullable
            private int[] keptRows;

            @Override
            public void mousePressed(MouseEvent e) {
                dragAnchor = -1;
                int row = header.rowAtPoint(e.getPoint());
                if (row < 0 || table.getColumnCount() == 0) {
                    return;
                }
                // Ctrl+click on Windows, Command-click on macOS, as on a column name
                boolean left = SwingUtilities.isLeftMouseButton(e);
                boolean add = left && UiKeys.isCommandDown(e);
                keptRows = add ? table.getSelectedRows() : null;
                selectRows(row, add, left && e.isShiftDown());
                if (left) {
                    dragAnchor = table.getSelectionModel().getAnchorSelectionIndex();
                }
                showRow(row);
                table.requestFocusInWindow();
            }

            /**
             * A drag over the numbers selects the rows from the pressed row (the anchor row with Shift) to the row under
             * the pointer, above the first row the first and below the last the last ({@link #showRow} scrolls to it).
             */
            @Override
            public void mouseDragged(MouseEvent e) {
                if (dragAnchor < 0 || dragAnchor >= table.getRowCount() || !SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                int row = e.getY() < 0 ? 0 : header.rowAtPoint(new Point(0, e.getY()));
                if (row < 0) {
                    row = table.getRowCount() - 1;
                }
                ListSelectionModel rows = table.getSelectionModel();
                rows.setValueIsAdjusting(true);
                if (keptRows != null) {
                    rows.clearSelection();
                    for (int kept : keptRows) {
                        rows.addSelectionInterval(kept, kept);
                    }
                    rows.addSelectionInterval(dragAnchor, row);
                } else {
                    rows.setSelectionInterval(dragAnchor, row);
                }
                rows.setValueIsAdjusting(false);
                showRow(row);
            }

            /**
             * Scrolls the grid down or up to the row (never sideways) and puts the numbers back beside the grid's rows.
             * The scroll pane moves the row header with the grid, not the other way, and the number table scrolls itself:
             * to a partly shown row it is pressed on, and while a drag is outside it (its autoscroll keeps sending drags
             * then). Alone, the numbers stood beside other rows, and a press on a number selected another row than the
             * one beside it.
             */
            private void showRow(int row) {
                Rectangle cell = table.getCellRect(row, 0, true);
                table.scrollRectToVisible(ResultSetFrozenColumns.pinned(new Rectangle(table.getVisibleRect().x, cell.y, 1, cell.height)));
                if (header.getParent() instanceof JViewport numbers && table.getParent() instanceof JViewport grid) {
                    numbers.setViewPosition(new Point(0, grid.getViewPosition().y));
                }
            }
        };
        header.addMouseListener(rowSelection);
        header.addMouseMotionListener(rowSelection);
        return header;
    }

    /**
     * Selects whole rows from a press on a row number, as a press on a column name selects whole columns
     * ({@link #selectColumns}): one row, {@code add} (Ctrl) adds the row or takes it out when the whole row is selected
     * already (as Ctrl does on a cell), {@code range} (Shift) selects the rows from the anchor row to this one, {@code add}
     * and {@code range} add that range.
     * <p>
     * The selection models are set directly instead of {@code changeSelection}: that scrolls to the cell it selects, so
     * selecting the row up to its last cell would scroll the grid to its right end and cut off the first columns. The
     * column anchor and the focus cell (lead) go to the first column, as the focus cell of whole columns goes to the first
     * row: arrow keys, the value panel and a paste start there, not at the row's far end. The Shift keys keep whole rows
     * ({@link #extendHeaderSelection}).
     */
    private void selectRows(int row, boolean add, boolean range) {
        ListSelectionModel rows = table.getSelectionModel();
        int anchor = rows.getAnchorSelectionIndex();
        boolean wholeRows = table.getSelectedColumnCount() == table.getColumnCount();
        if (range && anchor >= 0 && anchor < table.getRowCount()) {
            if (add) {
                rows.addSelectionInterval(anchor, row);
            } else {
                rows.setSelectionInterval(anchor, row);
            }
        } else if (add && wholeRows && rows.isSelectedIndex(row)) {
            rows.removeSelectionInterval(row, row);
        } else if (add) {
            rows.addSelectionInterval(row, row);
        } else {
            rows.setSelectionInterval(row, row);
        }
        ListSelectionModel columns = table.getColumnModel().getSelectionModel();
        columns.setSelectionInterval(table.getColumnCount() - 1, 0);
        columns.setAnchorSelectionIndex(0);
        headerLines = HeaderLines.ROWS;
    }

    /**
     * Selects whole columns from a click on a column name, like Excel: one column, {@code add} (Ctrl) adds the column to
     * the selected ones or takes it out when the whole column is selected already (as Ctrl does on a cell),
     * {@code range} (Shift) selects the shown columns from the anchor column to this one, {@code add} and {@code range}
     * add that range.
     * <p>
     * The selection models are set directly instead of {@code changeSelection}: that scrolls to the cell it selects (the
     * grid would jump to the last row) and toggles a selected cell on Ctrl. The row lead goes to the first row, so the
     * focus cell stays at the top of the column (Excel's active cell): arrow keys, the value panel and a paste of several
     * lines start there. The row anchor goes to the last row, so a Shift press on a row number or a cell selects from the
     * last row, not from the first. The Shift keys keep whole columns ({@link #extendHeaderSelection}).
     */
    void selectColumns(int column, boolean add, boolean range) {
        int rowCount = table.getRowCount();
        if (rowCount == 0) {
            return;
        }
        ListSelectionModel columns = table.getColumnModel().getSelectionModel();
        int anchor = columns.getAnchorSelectionIndex();
        if (range && anchor >= 0 && anchor < table.getColumnCount()) {
            if (add) {
                columns.addSelectionInterval(anchor, column);
            } else {
                columns.setSelectionInterval(anchor, column);
            }
        } else if (add && columns.isSelectedIndex(column) && table.getSelectedRowCount() == rowCount) {
            columns.removeSelectionInterval(column, column);
        } else if (add) {
            columns.addSelectionInterval(column, column);
        } else {
            columns.setSelectionInterval(column, column);
        }
        table.getSelectionModel().setSelectionInterval(rowCount - 1, 0);
        headerLines = HeaderLines.COLUMNS;
        table.requestFocusInWindow();
    }

    /**
     * Wraps the look and feel's Shift key actions of the grid (the arrows, Page Up/Down and Home/End with Shift or
     * Ctrl+Shift, and Shift+Space) so {@code changeSelection} knows a Shift key called it. They all select through
     * {@code changeSelection(…, extend)}, as a Shift press of the mouse on a cell does; only the keys keep a header
     * selection's whole lines ({@link #extendHeaderSelection}).
     */
    private void installShiftKeys() {
        ActionMap actions = table.getActionMap();
        Object[] keys = actions.allKeys();
        if (keys == null) {
            return;
        }
        for (Object key : keys) {
            if (!(key instanceof String name) || !(name.endsWith(EXTEND_SELECTION_ACTION_SUFFIX) || name.equals(EXTEND_TO_ACTION))) {
                continue;
            }
            Action shiftKey = actions.get(name);
            actions.put(name, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    shiftKeyRunning = true;
                    try {
                        shiftKey.actionPerformed(e);
                    } finally {
                        shiftKeyRunning = false;
                    }
                }

                @Override
                public boolean accept(Object sender) {
                    return shiftKey.accept(sender);
                }
            });
        }
    }

    /**
     * A Shift key after a press on the row numbers or the column names, like a spreadsheet: whole rows stay whole rows,
     * a key up or down (arrow, page, first or last row) moves their end row and a key left or right leaves them as they
     * are; whole columns stay whole columns, a key left or right moves their end column and a key up or down leaves them.
     * The grid scrolls only along the lines that move.
     * <p>
     * {@code JTable.changeSelection} selects the rectangle from the anchor cell to the moved lead cell and scrolls to
     * that cell. A header selection is not such a rectangle: a key along its whole lines cut them down to the anchor and
     * the lead (Shift+Down after a column name left the rows from the second to the last), and a key across them
     * scrolled to the lead at the far end of the lines (Shift+Down after a row number went to the last column).
     *
     * @return false when no header selection holds (another selection replaced it, or its lines are no longer whole):
     * the key selects as from a cell
     */
    private boolean extendHeaderSelection(int row, int column) {
        Rectangle visible = table.getVisibleRect();
        if (headerLines == HeaderLines.ROWS && table.getSelectedRowCount() > 0 && table.getSelectedColumnCount() == table.getColumnCount()) {
            ListSelectionModel rows = table.getSelectionModel();
            if (row != rows.getLeadSelectionIndex()) {
                rows.setSelectionInterval(getAnchor(rows, table.getRowCount(), row), row);
                if (table.getAutoscrolls()) {
                    Rectangle cell = table.getCellRect(row, 0, false);
                    table.scrollRectToVisible(ResultSetFrozenColumns.pinned(new Rectangle(visible.x, cell.y, 1, cell.height)));
                }
            }
            return true;
        }
        if (headerLines == HeaderLines.COLUMNS && table.getSelectedColumnCount() > 0 && table.getSelectedRowCount() == table.getRowCount()) {
            ListSelectionModel columns = table.getColumnModel().getSelectionModel();
            if (column != columns.getLeadSelectionIndex()) {
                columns.setSelectionInterval(getAnchor(columns, table.getColumnCount(), column), column);
                if (table.getAutoscrolls()) {
                    Rectangle cell = table.getCellRect(0, column, false);
                    table.scrollRectToVisible(ResultSetFrozenColumns.like(cell, new Rectangle(cell.x, visible.y, cell.width, 1)));
                }
            }
            return true;
        }
        return false;
    }

    private static int getAnchor(@NotNull ListSelectionModel model, int count, int fallback) {
        int anchor = model.getAnchorSelectionIndex();
        return anchor >= 0 && anchor < count ? anchor : fallback;
    }

    @NotNull
    private static String toDisplayText(Object value) {
        return value == null ? "" : value.toString();
    }

    private final class GridModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return editModel != null ? editModel.getRowCount() : data.rows().size();
        }

        @Override
        public int getColumnCount() {
            return data.columns().length;
        }

        @Override
        public String getColumnName(int column) {
            return data.columns()[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            return editModel != null ? editModel.getRow(rowIndex).display[columnIndex] : data.rows().get(rowIndex)[columnIndex];
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return editModel != null && editModel.isInlineEditable(rowIndex, columnIndex);
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int columnIndex) {
            if (editModel != null && value instanceof EditedValue edited) {
                editModel.setTypedValue(rowIndex, columnIndex, edited.value());
                fireTableRowsUpdated(rowIndex, rowIndex);
                transientStatus = null;
                updateState();
            }
        }
    }

    /**
     * Text editor of a cell: starts with the value in the handler's edit format and makes the value with the
     * handler when editing stops ({@link ResultSetEditModel#parseValue}). A button at its end opens the date picker,
     * or the value dialog of a foreign key, SET, array, structure or hstore cell ({@link ResultSetValueDialogs}, also
     * Shift+Enter). A PostgreSQL bit string cell takes only 0 and 1 (SWT {@code BitStringInlineEditor}). It is one
     * line: a value with a line break is not edited here ({@link #isLineBreakCell}).
     */
    private final class TextCellEditor extends AbstractCellEditor implements TableCellEditor {
        private final JTextField field = new JTextField();
        private final JButton pickerButton;
        private final JButton dialogButton;
        private final JButton referenceButton;
        private final DocumentFilter bitFilter = new BitStringFilter();
        private final Border normalBorder;
        private String initialText = "";
        private int modelColumn;
        private int modelRow;
        @Nullable
        private EditedValue value;
        /**
         * The value picked in the date picker; it ends the edit without parsing the text.
         */
        @Nullable
        private EditedValue picked;

        TextCellEditor() {
            normalBorder = field.getBorder();
            field.addActionListener(e -> stopCellEditing());
            // Date and time cells: a calendar button in the field (SWT DateTimeInlineEditor "Calendar"), also Alt+Down
            Action pickAction = createAction(GridEditMessages.gridedit_pick_date, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK),
                this::pickDate);
            pickerButton = UiIcons.createActionButton(pickAction, "schedule"); //$NON-NLS-1$
            pickerButton.setFocusable(false);
            pickerButton.setMargin(new Insets(0, 2, 0, 2));
            field.getInputMap().put((KeyStroke) pickAction.getValue(Action.ACCELERATOR_KEY), "chromite.pickDate"); //$NON-NLS-1$
            field.getActionMap().put("chromite.pickDate", pickAction); //$NON-NLS-1$
            // Value dialogs (SWT "Open value editor", Shift+Enter): a search button for foreign keys, "more" for the others
            Action dialogAction = createAction(ValueEditMessages.valueedit_edit_value,
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), this::pickFromDialog);
            dialogButton = UiIcons.createActionButton(dialogAction, "more"); //$NON-NLS-1$
            referenceButton = UiIcons.createActionButton(dialogAction, "search"); //$NON-NLS-1$
            for (JButton button : new JButton[]{dialogButton, referenceButton}) {
                button.setFocusable(false);
                button.setMargin(new Insets(0, 2, 0, 2));
            }
            field.getInputMap().put((KeyStroke) dialogAction.getValue(Action.ACCELERATOR_KEY), "chromite.editValue"); //$NON-NLS-1$
            field.getActionMap().put("chromite.editValue", dialogAction); //$NON-NLS-1$
        }

        /**
         * Opens the value dialog of the cell; its value ends the edit without parsing the text.
         */
        private void pickFromDialog() {
            if (ResultSetValueDialogs.getKind(editModel, modelColumn) == null) {
                return;
            }
            ResultSetValueDialogs.Picked result = ResultSetValueDialogs.edit(table, editModel, modelRow, modelColumn);
            if (result == null) {
                field.requestFocusInWindow();
                return;
            }
            try {
                picked = new EditedValue(result.input() == null ? null : editModel.parseObject(modelColumn, result.input()));
            } catch (DBCException e) {
                showInvalid(e);
                return;
            }
            stopCellEditing();
        }

        private boolean hasPicker() {
            return ResultSetDateTimePicker.supports(data.bindings()[modelColumn], editModel.getRow(modelRow).values[modelColumn]);
        }

        private void pickDate() {
            if (!hasPicker()) {
                return;
            }
            DBDAttributeBinding binding = data.bindings()[modelColumn];
            // Start from the typed text when it is a date, else from the cell's value
            Object start = editModel.getRow(modelRow).values[modelColumn];
            if (!field.getText().equals(initialText)) {
                try {
                    Object typed = editModel.parseValue(modelColumn, field.getText());
                    if (typed instanceof java.util.Date date) {
                        start = date;
                    }
                } catch (DBCException e) {
                    // Not a date: the picker starts from the cell's value
                }
            }
            java.util.Date result = ResultSetDateTimePicker.pick(table, ResultSetDateTimePicker.getKind(binding),
                start instanceof java.util.Date date ? date : null);
            if (result == null) {
                field.requestFocusInWindow();
                return;
            }
            try {
                picked = new EditedValue(editModel.parseObject(modelColumn, result));
            } catch (DBCException e) {
                showInvalid(e);
                return;
            }
            stopCellEditing();
        }

        private void showInvalid(@NotNull DBCException e) {
            Color errorColor = UIManager.getColor("Component.error.focusedBorderColor"); //$NON-NLS-1$
            field.setBorder(BorderFactory.createLineBorder(errorColor != null ? errorColor : Color.RED, 2));
            editorInvalidStatus = NLS.bind(EditorMessages.editor_grid_invalid_value_status, data.columns()[modelColumn], ErrorText.describeLine(e));
            updateState();
            UIManager.getLookAndFeel().provideErrorFeedback(field);
        }

        @Override
        public boolean isCellEditable(EventObject event) {
            // Double click, F2, or the Edit Cell menu
            return !(event instanceof MouseEvent mouseEvent) || mouseEvent.getClickCount() >= 2;
        }

        @Override
        public Component getTableCellEditorComponent(JTable table, Object cellValue, boolean isSelected, int row, int column) {
            modelColumn = table.convertColumnIndexToModel(column);
            modelRow = table.convertRowIndexToModel(row);
            initialText = editModel.getEditText(modelRow, modelColumn);
            value = null;
            picked = null;
            AbstractDocument document = (AbstractDocument) field.getDocument();
            document.setDocumentFilter(null);
            field.setText(initialText);
            if (data.bindings()[modelColumn].getValueHandler() instanceof PostgreBitStringValueHandler) {
                document.setDocumentFilter(bitFilter);
            }
            field.setBorder(normalBorder);
            field.setFont(table.getFont());
            ResultSetValueDialogs.Kind dialogKind = ResultSetValueDialogs.getKind(editModel, modelColumn);
            field.putClientProperty(FlatClientProperties.TEXT_FIELD_TRAILING_COMPONENT, hasPicker() ? pickerButton
                : dialogKind == ResultSetValueDialogs.Kind.REFERENCE ? referenceButton
                : dialogKind != null ? dialogButton : null);
            SwingUtilities.invokeLater(field::selectAll);
            return field;
        }

        @Override
        public Object getCellEditorValue() {
            return value;
        }

        @Override
        public boolean stopCellEditing() {
            if (picked != null) {
                value = picked;
                picked = null;
                return super.stopCellEditing();
            }
            String text = field.getText();
            if (text.equals(initialText)) {
                // Unchanged text keeps the value (an empty editor of a NULL cell must not become an empty string)
                value = null;
                return super.stopCellEditing();
            }
            try {
                value = new EditedValue(editModel.parseValue(modelColumn, text));
            } catch (DBCException e) {
                showInvalid(e);
                return false;
            }
            return super.stopCellEditing();
        }

        @Override
        public void cancelCellEditing() {
            value = null;
            picked = null;
            super.cancelCellEditing();
        }
    }

    /**
     * Lets only 0 and 1 into a bit string cell (SWT {@code BitStringInlineEditor}); the length is checked by the
     * database when the change is saved.
     */
    private static final class BitStringFilter extends DocumentFilter {
        @Override
        public void insertString(FilterBypass fb, int offset, String string, AttributeSet attr) throws BadLocationException {
            if (isBits(string)) {
                super.insertString(fb, offset, string, attr);
            }
        }

        @Override
        public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs) throws BadLocationException {
            if (isBits(text)) {
                super.replace(fb, offset, length, text, attrs);
            }
        }

        private static boolean isBits(@Nullable String text) {
            if (text == null) {
                return true;
            }
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) != '0' && text.charAt(i) != '1') {
                    UIManager.getLookAndFeel().provideErrorFeedback(null);
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * Editor of a boolean or ENUM cell (SWT {@code BooleanInlineEditor}, {@code EnumValueManager}): a list of the
     * allowed values, with NULL when the column takes it. The list opens with the editor; picking a value ends the
     * edit. A SET column holds several values: it is typed, or picked in the value dialog ({@link ResultSetValueDialogs}).
     * An allowed value is labeled on one line as its cell shows it (the list would draw "a&lt;LF&gt;b" as "ab").
     */
    private final class ChoiceCellEditor extends AbstractCellEditor implements TableCellEditor {

        /**
         * One entry: its label and the value given to the column's handler (null for NULL).
         */
        private record Choice(@NotNull String label, @Nullable Object value) {
            @Override
            public String toString() {
                return label;
            }
        }

        private final JComboBox<Choice> combo = new JComboBox<>();
        private int modelColumn;
        @Nullable
        private EditedValue value;
        private boolean filling;
        private boolean picked;

        ChoiceCellEditor() {
            // Arrow keys move in the list without selecting (no action event); Enter or a click selects and ends the edit
            combo.putClientProperty("JComboBox.isTableCellEditor", Boolean.TRUE); //$NON-NLS-1$
            combo.addActionListener(e -> {
                if (!filling) {
                    picked = true;
                    stopCellEditing();
                }
            });
        }

        static boolean hasChoices(@Nullable ResultSetEditModel model, int column) {
            return model != null && !model.isContentColumn(column)
                && ((model.getEnumValues(column) != null && !model.isMultiValueColumn(column))
                || model.getAttributes()[column].getDataKind() == DBPDataKind.BOOLEAN);
        }

        @Override
        public boolean isCellEditable(EventObject event) {
            // Double click, F2, or the Edit Cell menu
            return !(event instanceof MouseEvent mouseEvent) || mouseEvent.getClickCount() >= 2;
        }

        @Override
        public Component getTableCellEditorComponent(JTable table, Object cellValue, boolean isSelected, int row, int column) {
            modelColumn = table.convertColumnIndexToModel(column);
            DBDAttributeBinding binding = data.bindings()[modelColumn];
            Object current = editModel.getRow(table.convertRowIndexToModel(row)).values[modelColumn];
            value = null;
            picked = false;
            filling = true;
            try {
                combo.removeAllItems();
                Choice selected = null;
                String[] enumValues = editModel.getEnumValues(modelColumn);
                if (enumValues != null) {
                    String currentText = DBUtils.isNullValue(current) ? null : current.toString();
                    for (String enumValue : enumValues) {
                        Choice choice = new Choice(displayOptions.toCellText(enumValue), enumValue);
                        combo.addItem(choice);
                        if (enumValue.equals(currentText)) {
                            selected = choice;
                        }
                    }
                } else {
                    for (Boolean flag : new Boolean[]{Boolean.TRUE, Boolean.FALSE}) {
                        Choice choice = new Choice(binding.getValueHandler().getValueDisplayString(binding, flag, DBDDisplayFormat.EDIT), flag);
                        combo.addItem(choice);
                        if (flag.equals(current)) {
                            selected = choice;
                        }
                    }
                }
                if (binding.getAttribute() == null || !binding.getAttribute().isRequired()) {
                    Choice nullChoice = new Choice(ResultSetGrid.NULL_VALUE.toString(), null);
                    combo.addItem(nullChoice);
                    if (DBUtils.isNullValue(current)) {
                        selected = nullChoice;
                    }
                }
                combo.setSelectedItem(selected);
            } finally {
                filling = false;
            }
            combo.setFont(table.getFont());
            SwingUtilities.invokeLater(() -> {
                if (combo.isShowing()) {
                    combo.requestFocusInWindow();
                    combo.showPopup();
                }
            });
            return combo;
        }

        @Override
        public Object getCellEditorValue() {
            return value;
        }

        @Override
        public boolean stopCellEditing() {
            // Left without a pick, the list still shows the value the cell has, or NULL for a new row's cell without one
            if (picked && combo.getSelectedItem() instanceof Choice choice) {
                try {
                    value = new EditedValue(choice.value() == null ? null : editModel.parseObject(modelColumn, choice.value()));
                } catch (DBCException e) {
                    editorInvalidStatus = NLS.bind(EditorMessages.editor_grid_invalid_value_status, data.columns()[modelColumn], ErrorText.describeLine(e));
                    updateState();
                    UIManager.getLookAndFeel().provideErrorFeedback(combo);
                    return false;
                }
            } else {
                value = null;
            }
            if (combo.isPopupVisible()) {
                combo.hidePopup();
            }
            return super.stopCellEditing();
        }

        @Override
        public void cancelCellEditing() {
            value = null;
            super.cancelCellEditing();
        }
    }

    /**
     * Whether a model column's cells are right-aligned (numbers and date/time columns by the display settings). The record
     * and text views of the same rows ask here, so they align as the grid does.
     */
    boolean isRightAligned(int modelColumn) {
        DBDAttributeBinding binding = modelColumn >= 0 && modelColumn < data.bindings().length ? data.bindings()[modelColumn] : null;
        boolean[] numeric = data.numeric();
        return displayOptions.isRightAligned(binding, modelColumn >= 0 && modelColumn < numeric.length && numeric[modelColumn]);
    }

    private final class CellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(
            JTable table,
            Object value,
            boolean isSelected,
            boolean hasFocus,
            int row,
            int column
        ) {
            boolean isNull = value == NULL_VALUE;
            // A cell shows one line, as in SSMS; the copied value keeps its line breaks
            String text = isNull ? NULL_VALUE.toString() : displayOptions.toCellText(toDisplayText(value));
            boolean found = foundCellShown && row == table.getSelectionModel().getLeadSelectionIndex()
                && column == table.getColumnModel().getSelectionModel().getLeadSelectionIndex();
            super.getTableCellRendererComponent(table, text, isSelected, hasFocus || found, row, column);
            if (found) {
                // The look and feel draws no focus border on a selected cell of a cell selection: the find bar's current
                // cell inside the selection needs one
                setBorder(UIManager.getBorder("Table.focusCellHighlightBorder")); //$NON-NLS-1$
            }
            int modelColumn = table.convertColumnIndexToModel(column);
            setHorizontalAlignment(isRightAligned(modelColumn) ? SwingConstants.RIGHT : SwingConstants.LEFT);
            Font font = table.getFont();
            ResultSetEditModel.Row editRow = editModel != null ? editModel.getRow(table.convertRowIndexToModel(row)) : null;
            if (editRow != null && editRow.state == ResultSetEditModel.RowState.REMOVED) {
                font = font.deriveFont(Map.of(TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON));
            }
            setFont(font);
            boolean notCopied = editRow != null && editRow.isNotCopied(modelColumn);
            setToolTipText(notCopied ? GridEditMessages.gridedit_not_copied : editModel != null ? editModel.getWriteRefusal(modelColumn) : null);
            if (!isSelected) {
                // setForeground/setBackground also become the renderer's defaults, so every cell sets them. A LOB cell
                // that does not show its whole value is a link (the app's link color, as the status line's links)
                setForeground(notCopied ? UIManager.getColor("Chromite.status.warningForeground") //$NON-NLS-1$
                    : isNull ? UIManager.getColor("Chromite.secondaryForeground") //$NON-NLS-1$
                    : isContentLink(row, column) ? UIManager.getColor("Component.linkColor") : table.getForeground()); //$NON-NLS-1$
                Color changeColor = editRow == null ? null : getChangeColor(editRow, modelColumn);
                setBackground(getRowBackground(table, row, changeColor));
            }
            return this;
        }

        /**
         * The background of a cell that is not selected: its change color, the shade of every other row, and over
         * either the highlight of a row with selected cells (SWT blends a colored cell's color with it).
         */
        @NotNull
        private Color getRowBackground(@NotNull JTable table, int row, @Nullable Color changeColor) {
            Color background = changeColor;
            if (background == null && displayOptions.oddRows() && row % 2 == 1) {
                background = UIManager.getColor("Chromite.Table.oddRowBackground"); //$NON-NLS-1$
            }
            if (displayOptions.highlightSelectedRows() && table.isRowSelected(row)) {
                Color highlight = UIManager.getColor("Chromite.Table.selectedRowBackground"); //$NON-NLS-1$
                if (highlight != null) {
                    background = changeColor == null ? highlight : blend(changeColor, highlight);
                }
            }
            return background != null ? background : table.getBackground();
        }

        @NotNull
        private static Color blend(@NotNull Color first, @NotNull Color second) {
            return new Color((first.getRed() + second.getRed()) / 2, (first.getGreen() + second.getGreen()) / 2,
                (first.getBlue() + second.getBlue()) / 2);
        }

        /**
         * Background of a new row, a deleted row or a changed cell (theme keys {@code Chromite.Table.*Background}).
         */
        @Nullable
        private static Color getChangeColor(@NotNull ResultSetEditModel.Row row, int column) {
            return switch (row.state) {
                case ADDED -> UIManager.getColor("Chromite.Table.addedBackground"); //$NON-NLS-1$
                case REMOVED -> UIManager.getColor("Chromite.Table.removedBackground"); //$NON-NLS-1$
                case NORMAL -> row.isCellChanged(column) ? UIManager.getColor("Chromite.Table.changedBackground") : null; //$NON-NLS-1$
            };
        }
    }
}
