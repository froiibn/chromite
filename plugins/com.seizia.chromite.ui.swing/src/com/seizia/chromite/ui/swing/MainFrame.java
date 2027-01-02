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
import com.seizia.chromite.ui.swing.internal.AiMessages;
import com.seizia.chromite.ui.swing.internal.BackupRestoreMessages;
import com.seizia.chromite.ui.swing.internal.CompareMessages;
import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.DashboardMessages;
import com.seizia.chromite.ui.swing.internal.DatabaseTasksMessages;
import com.seizia.chromite.ui.swing.internal.DriverManagerMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.LifecycleMessages;
import com.seizia.chromite.ui.swing.internal.ObjectExplorerMessages;
import com.seizia.chromite.ui.swing.internal.PlanMessages;
import com.seizia.chromite.ui.swing.internal.QueryCommandMessages;
import com.seizia.chromite.ui.swing.internal.QueryDesignerMessages;
import com.seizia.chromite.ui.swing.internal.QueryManagerMessages;
import com.seizia.chromite.ui.swing.internal.ScriptsMessages;
import com.seizia.chromite.ui.swing.internal.SettingsTransferMessages;
import com.seizia.chromite.ui.swing.internal.SupportMessages;
import com.seizia.chromite.ui.swing.internal.TerminalMessages;
import com.seizia.chromite.ui.swing.internal.ToolbarMessages;
import io.github.andrewauclair.moderndocking.DockingRegion;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvent;
import com.seizia.chromite.model.DBPEventListener;
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.agent.AIAgentServices;
import com.seizia.chromite.model.ai.agent.AIToolRowChange;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.app.DBPWorkspace;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.file.FileTypeAction;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.qm.QMTransactionState;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.registry.DataSourceRegistry;
import com.seizia.chromite.registry.ProjectCredentialsStorage;
import com.seizia.chromite.registry.UnreadSettingsNotice;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.PrefUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import javax.swing.filechooser.FileFilter;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import java.awt.*;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.InputEvent;
import java.awt.event.ItemEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Chromite Swing 메인 창 (SSMS식 배치).
 *
 * 설계: 가운데 문서 영역(문서 탭, 그 아래 결과 영역 Grid(Result 1…) / Text / Messages / Server Output)은 고정이고, 도구 창(Object Explorer, Registered Servers, Properties,
 * Query Library, Scripts, Outline, Database Tasks, Chromite Agent, Query Manager)은 도킹 배치({@link ToolWindowDocking})에 놓인다. 기본 배치(첫 실행과
 * Window &gt; Reset Window Layout)는 왼쪽 열에 Object Explorer(위)와 Registered Servers(아래), 오른쪽 열에 Query Library(위 40%)와 Chromite Agent
 * (아래 60%)다(2026-11-08 사용자 결정: 첫 화면에서 대화를 바로 쓰게). 오른쪽 열 폭은 예전 Agent 열 폭이다. Properties, Scripts {@link ScriptsPanel},
 * Outline, Database Tasks는 처음에 숨김이고 보이면 오른쪽 열 위쪽(Query Library 자리)의 탭이 된다. 저장된 배치는 그대로 복원한다(창 id와 저장 형식 같음).
 * 도구 창은 머리말을 끌어 옮기거나 탭으로 합치거나 떠 있는 창으로 띄울 수 있다. Results는 쿼리 창 안에 있으므로 도킹하지 않고
 * 문서 영역의 분할 창 아래쪽이다({@link ToolWindow.SplitHost}).
 * <ul>
 *     <li>창 위치·크기·최대화 여부와 Results 크기는 이 번들의 설정 저장소에, 도킹 배치는 작업 공간의 배치 파일에 저장한다
 *     ({@link ChromiteTheme}, {@link ToolWindowDocking} 참고). 저장은 창을 닫을 때({@link #dispose()}) 한 번 한다.</li>
 *     <li>Results 크기는 창이 실제 크기를 가진 뒤(windowOpened 이후) 적용하고, 떠 있는 도구 창도 그때 연다.</li>
 *     <li>모양은 DataGrip Islands다: 메인 창 바탕은 캔버스({@code Chromite.island.canvas})이고 문서 탭·편집기와 Results는 각각 둥근 카드({@link IslandPanel}),
 *     도구 창(탭 묶음 포함)은 도킹 루트가 그리는 둥근 카드다. 카드 사이 틈은 분할선(6px, 선 없음)과 좌우 바깥 여백이다. 주 도구 막대와 상태 표시줄은 캔버스 위에 있다
 *     (상태 표시줄은 활성 쿼리 창의 연결에 색이 있으면 그 색).</li>
 *     <li>메뉴는 SSMS 순서로 File(새 연결·쿼리, 파일, Exit), Edit({@link EditMenu}), View(도구 창 토글, Theme), Query(실행, 취소, 자동완성),
 *     Tools(Activity Monitor, Locks, Find Objects, Driver Manager {@link DriverManagerDialog}, Network Profiles {@link NetworkProfilesDialog}, SSH Tunnels {@link SshTunnelsDialog}, Options {@link OptionsDialog}), Window(Reset Window Layout, 열린 문서 탭 목록), Help(About)이다. FlatLaf의 통합 제목 표시줄(Windows)에서
 *     메뉴 막대는 A단계처럼 제목 표시줄 안에 들어간다. Tools &gt; Options와 같은 설정을 보이는 메뉴 항목(Theme, Icon Style, Auto-Complete While Typing)은
 *     메뉴를 열 때 현재 값으로 맞춘다.
 *     도구 창 단축키는 SSMS와 같다(Object Explorer F8, Registered Servers Ctrl+Alt+G, Properties F4, Results Ctrl+R).</li>
 *     <li>Registered Servers({@link RegisteredServersPanel})의 "Object Explorer" 명령은 Object Explorer를 보이고 서버를 넣으며,
 *     "New Query"는 SQL 편집기만 연다.</li>
 *     <li>문서 탭: SQL 편집기 탭({@link SqlEditorPanel})과 도구 문서 탭. 문서가 하나도 없으면 문서 카드에 빈 화면({@link WelcomePanel})이 보인다. 편집기는 Object Explorer의 "New Query", File > New Query(Ctrl+N),
 *     도구 막대의 New Query로 연다. 제목은 SSMS처럼 {@code SQLQueryN.sql - 연결 이름}이고, 도구 설명은 전체 파일 경로와 연결·서버다.
 *     닫기 단추는 DataGrip처럼 선택한 탭과 마우스를 올린 탭에만 보이고({@link IslandTabbedPaneUI}), 가운데 단추로 눌러도 닫는다.</li>
 *     <li>Query 메뉴의 Execute(F5)와 Cancel Executing Query(Alt+Break)는 활성 편집기에 적용된다. 메뉴 단축키라 포커스가 결과 표에 있어도 동작한다.
 *     Complete(Ctrl+Space)는 활성 편집기의 자동완성을 띄우고, Auto-Complete While Typing은 글자 입력 뒤 자동완성 설정을 켜고 끈다({@link SqlCompletionPopup}).</li>
 *     <li>결과는 SSMS처럼 쿼리 창마다 따로 있다. 위 탭 줄 {@code Grid | Text | Messages | Server Output | Execution plan | Terminal}(결과는 Grid 안의
 *     자식 탭)도 쿼리 창마다 하나이고({@link QueryResultsView}, 2026-11-11 사용자 결정), Results 카드에는 활성 쿼리 창의 탭 줄을 통째로 끼운다({@link #attachResults}). 그래서 고른 탭은
 *     창마다 그대로 남는다. 숨기기 단추는 끼운 탭 줄의 오른쪽 끝으로 옮긴다. 탭 줄에서 빠져 있던 동안의 테마 전환은 끼울 때 맞춘다.
 *     쿼리 상태 칸({@link QueryStatusLine})도 같은 방식으로, 활성 쿼리 창의 것을 메인 창 상태 표시줄에 끼운다(2026-11-08 사용자 요청). 그동안 상태 표시줄 전체가
 *     그 창 연결의 색이다. 빈 문서 영역과 쿼리 창이 아닌 문서(DDL 탭, 도구 문서)에서는 상태 표시줄이 작업 공간 연결 수다.
 *     Terminal 탭(Query &gt; SQL Terminal, Ctrl+T)은 쿼리 창이 터미널을 켰을 때만 그 창의 탭 줄 끝에 붙는다.</li>
 *     <li>Results 카드는 DataGrip처럼 활성 문서가 쿼리 창일 때만 보인다. 빈 문서 영역과 다른 문서(테이블 디자이너, ER 다이어그램, 도구 문서, DDL 탭)에서는
 *     숨겨 빈 화면·문서가 문서 영역을 다 쓴다. 사용자가 숨긴 것(Ctrl+R, View 메뉴, — 단추)은 전역이 아니라 그 쿼리 창에 기억하고
 *     ({@link #RESULTS_HIDDEN_KEY}), 실행·실행 계획은 그 쿼리 창의 Results를 다시 보인다. 활성 문서가 바뀔 때 {@link ToolWindow.SplitHost#update()}가
 *     이 규칙대로 보이거나 숨기므로 표시 여부는 저장하지 않고, 크기만 저장한다. 쿼리 창이 없으면 Ctrl+R과 View 메뉴의 Results는 꺼지고 도구 설명이 이유를 알린다.</li>
 *     <li>File > New Connection과 도구 막대의 New Connection은 Object Explorer의 같은 명령으로 연결 대화상자({@link ConnectionDialog})를 연다.</li>
 *     <li>상태 표시줄의 연결 수는 모든 프로젝트의 연결 레지스트리 이벤트({@link DBPEventListener}, 연결 추가·삭제)를 받아 다시 센다.
 *     같은 이벤트의 연결 변경(이름 바꾸기, 연결, 끊기)은 그 연결을 쓰는 편집기의 탭 제목과 기본 스키마 콤보에 알린다.</li>
 *     <li>SQL 파일(SSMS): File > Open File(Ctrl+O), Save(Ctrl+S), Save As, Recent Files(최근 10개, {@link RecentFiles}).
 *     연 파일은 스크립트에 묶은 연결({@link ScriptFiles}), 없으면 Object Explorer에서 고른 연결(없으면 활성 편집기의 연결, 그것도 없으면 연결 없음)로 연다.
 *     이미 열린 파일은 그 탭을 보여 준다. 스크립트 폴더에 저장한 파일은 묶은 연결이 없으면 쿼리 창의 연결에 묶고 Scripts 창을 다시 읽는다.
 *     파일 대화상자의 폴더는 실행 중에만 기억한다.</li>
 *     <li>고친 편집기 탭을 닫거나 앱을 끝낼 때(창 닫기, File > Exit) SSMS처럼 Save / Don't Save / Cancel을 묻는다.
 *     결과 표에 저장하지 않은 변경이 있는 편집기도 같이 묻고, Save면 결과 변경을 진행 대화상자에서 저장한다(실패하면 닫지 않고 오류는 Messages에).
 *     결과를 저장하는 중인 편집기는 닫지 않는다.
 *     그래서 창 닫기는 직접 처리하고({@code DO_NOTHING_ON_CLOSE}), 끝내기로 하면 dispose한다. 외부 종료 요청({@code IApplication.stop})은 묻지 않고 닫는다.
 *     열린 쿼리 창은 주기적으로, 그리고 dispose할 때 복원 파일에 저장되고, 다음 시작에서 창이 열린 뒤 복원할지 묻는다({@link QueryWindowRecovery}).</li>
 *     <li>Object Explorer의 스크립트 명령({@link ObjectExplorerPanel.QueryWindows}): 스크립트를 담은 새 편집기, "View DDL"의 읽기 전용 탭({@link DdlViewerPanel}).</li>
 *     <li>관리 도구 문서 탭({@link ToolDocument}): Activity Monitor({@link ActivityMonitorPanel}, 연결마다 하나, 이미 열려 있으면 그 탭)와
 *     Find Objects({@link ObjectSearchPanel}). Tools 메뉴와 Object Explorer 오른쪽 클릭 메뉴에서 연다. 탭을 닫거나 창을 닫으면 정리한다(타이머, 서버 연결).</li>
 *     <li>테이블 디자이너 탭({@link TableDesignerPanel}): Object Explorer의 Design·New Table…. 같은 테이블은 열린 탭을 보여 준다.
 *     Ctrl+S는 디자이너의 Save(스크립트 미리 보기 후 적용), 닫을 때·끝낼 때 저장하지 않은 변경을 디자이너마다 묻는다.</li>
 *     <li>주 도구 막대는 SSMS Standard 도구 막대 순서다: New Query(아이콘 + 글자), New Connection │ Open, Save, Save All │ Undo, Redo │
 *     Activity Monitor │ Registered Servers, Object Explorer, Query Library, Properties(도구 창 켜고 끄기, 보이면 눌린 모양) │ Find, 그리고
 *     남는 공간 뒤 오른쪽 끝에 Chromite Agent(아이콘 + 글자, 도구 창 토글, 2026-11-08 사용자 결정: DataGrip의 AI 단추 자리).
 *     단추는 메뉴와 같은 동작({@link Action})을 써서 켜고 끄기와 단축키가 메뉴와 같다. 좁은 창에서는 넘치는 단추가 넘침 메뉴로 가고
 *     Chromite Agent는 그 앞 단추들이 먼저 넘친 뒤에도 오른쪽 끝에 남는다({@link OverflowToolBar}).
 *     Save All(Ctrl+Shift+S)은 고친 쿼리 창을 Save와 같은 방법으로, 변경이 있는 테이블 디자이너를 디자이너의 Save로 저장한다.
 *     Activity Monitor(Ctrl+Alt+A)는 Object Explorer에서 고른 연결(없으면 활성 쿼리 창의 연결)에 열고, 둘 다 없으면 꺼지며 도구 설명이 이유를 알린다.</li>
 *     <li>도구 막대는 SSMS처럼 두 줄이다(2026-11-07 사용자 결정): 위는 Standard, 아래는 활성 쿼리 창에 적용하는 SQL Editor 도구 막대
 *     ({@link SqlEditorToolBar}: 연결 변경, DB 콤보, 실행, 중지, 계획, 커밋·롤백·커밋 방식, 편집 명령, Query History). 쿼리 창마다의 도구 막대는 없다.
 *     실행·중지·계획 단추는 Query 메뉴 동작의 막대마다의 사본이고({@link #createSqlEditorToolBar}), 그 켜짐은 {@link #updateQueryActions()}가
 *     메뉴와 같은 규칙으로 그 막대 창의 쿼리 창(메인 창은 {@link #getMainWindowEditor}: 선택한 탭, 우측 표시 동안은 마지막으로 초점이 있던 쪽)에서
 *     정한다. 그 쿼리 창이 바뀌면 그 창의 DB 콤보를 끼우고, 쿼리 창이 아니면 막대는 보인 채 모두 꺼진다.</li>
 *     <li>쿼리 창은 별도 창({@link QueryWindowFrame})으로 옮길 수 있다(앱 변경 #173). "활성 편집기" 규칙은 {@link #getActiveDocument} 한 곳이다:
 *     마지막으로 활성이 된 별도 창의 쿼리 창, 그 뒤에 메인 창이 활성이 되었으면 메인 창의 선택한 탭(오른쪽 칸이 있으면 아래 우측 표시). Query 메뉴 동작과 단축키, 메뉴의 켜짐, Find,
 *     Outline, Link with Editor, Chromite Agent, Query Library, New Query의 연결이 이 규칙을 따른다. 결과 카드와 상태 표시줄은 늘 메인 창의
 *     선택한 탭의 것이고({@link #getTabEditor}), 메인 도구 막대는 메인 창 안에서 일하는 쪽의 것(아래 우측 표시), 별도 창의 도구 막대는 그 창의 것이다(앱 변경 #175: 도구 막대 단추를
 *     누르면 그 창의 쿼리 창을 먼저 활성 편집기로 한다). 별도 창은 탭 목록({@link #getEditors})에 들어가 끝내기·모두 저장·
 *     다시 시작 후 복원(탭으로 돌아옴)·연결 변경 알림이 함께 다루고, 닫기는 탭 닫기와 같은 {@link #closeQueryWindow}다. 열린 창 목록인 비교의
 *     고르기({@link TextCompareCommand})와 Window 메뉴도 탭 뒤에 별도 창을 넣는다({@link #getSeparateEditors}, 앱 변경 #176). 별도 창의 탭 줄은
 *     문서 탭과 같은 {@link #createDocumentTabs}이고, 그 탭을 이 창의 탭 줄로 끌면 이 창이 놓을 자리를 보이고 놓은 자리로 되돌린다
 *     ({@link #queryTabDropped}, 앱 변경 #178).</li>
 *     <li>우측 표시(앱 변경 #200): 쿼리 창 하나를 문서 영역 오른쪽 칸에 둘 수 있다({@link #moveToRight}). 문서 영역은 처음부터 가로 분할
 *     ({@code documentsSplit}: 왼쪽 = 문서 탭과 Results 카드, 오른쪽 = 칸)이고, 칸이 없으면 오른쪽이 숨고 분할선이 없다. 칸은 별도 창의 내용
 *     ({@link QueryWindowPane}: 탭, 편집기, 결과, 상태 줄. 도구 막대는 없다, 앱 변경 #208)라 별도 창과 같은 그릇 목록({@link #getQueryPanes})에 들어가 끝내기·모두
 *     저장·복원(탭으로 돌아옴)·Window 메뉴·비교·Agent가 함께 다룬다. 칸은 하나라 다른 탭을 우측 표시하면 있던 것은 그 탭 자리로 돌아간다. 나누는
 *     동안 왼쪽 쿼리 창의 상태 칸은 메인 창 상태 표시줄 대신 왼쪽 아래 상태 표시줄({@code leftStatusBar})에 있어 칸마다 자기 줄이 그 아래에 있다
 *     (앱 변경 #203, 메인 창 표시줄은 작업 공간 글만). 메인 창
 *     안의 활성 편집기는 키보드 초점이 있는 쪽이다({@code focusListener}, {@link #activateMainWindowPane}): 오른쪽 칸 안이면 칸의 쿼리 창, 왼쪽
 *     문서 영역 안이면 선택한 탭, 도구 창이면 그대로. 메인 창이 다시 활성이 되면 마지막으로 일한 쪽으로 돌아간다. 메인 창의 SQL Editor 도구 막대는
 *     그 쪽의 쿼리 창을 보이고 그 창에 적용된다(앱 변경 #208, {@link #getMainWindowEditor}): 누르면 그 쪽이 활성 편집기가 되고 초점은 옮기지 않는다.</li>
 * </ul>
 * 창을 닫으면 dispose되고, {@link ChromiteSwingApplication}이 windowClosed 이벤트로 앱을 종료한다.
 * 창 아이콘은 Java 런타임(JBR) 기본 아이콘 대신 Chromite 아이콘을 쓴다({@link ChromiteIcons}).
 *
 * 변경 이력:
 * - 2026-11-06 A단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — A단계")
 * - 2026-11-06 B단계: SSMS식 배치(Object Explorer, 문서 탭, Results/Messages, Properties), View/Help 메뉴, 테마 전환,
 *   창·도구 창 배치 저장, 알림 표시 (docs/chromite/swing-frontend.md "구현 현황 — B단계")
 * - 2026-11-06 C단계: SQL 편집기 탭, New Query(메뉴·도구 막대·Object Explorer), Query 메뉴(F5 실행, 취소),
 *   편집기별 Results / Messages 표시 (docs/chromite/swing-frontend.md "구현 현황 — C단계")
 * - 2026-11-06 D단계: New Connection(메뉴·도구 막대), 연결 추가·삭제 때 상태 표시줄 연결 수 갱신
 *   (docs/chromite/swing-frontend.md "구현 현황 — D단계")
 * - 2026-11-06 E단계: SQL 파일 열기·저장·최근 파일, 닫을 때 저장 확인, 스크립트 편집기와 DDL 탭, 연결 변경을 편집기에 알림
 *   (docs/chromite/swing-frontend.md "구현 현황 — E단계")
 * - 2026-11-06 F단계: Query > Complete(Ctrl+Space), Auto-Complete While Typing (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-11-06 G단계: 닫을 때·끝낼 때 결과 표의 저장하지 않은 변경도 묻기 (docs/chromite/swing-frontend.md "구현 현황 — G단계")
 * - 2026-11-06 디자인 적용: 아이콘 도구 막대(New Query만 글자), 문서 탭 40·밑줄 4·아이콘, 결과 탭 32·아이콘, 1px 분할선,
 *   상태 표시줄 28, View > Theme > Icon Style (docs/chromite/design-spec.md "적용 현황")
 * - 2026-11-06 Islands: 캔버스 위 둥근 카드(Object Explorer, 문서, Results, Properties), 카드 사이 6px 틈의 분할선, 문서 탭 알약 모양 선택,
 *   주 도구 막대·상태 표시줄은 캔버스 (docs/chromite/design-spec.md "Islands 적용")
 * - 2026-11-06 P1: Edit·Tools·Window 메뉴(SSMS 순서) (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 P1: 쿼리 상태 줄을 결과 아래에 둠 (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 P1: 문서 탭 닫기 단추를 선택·마우스 올린 탭에만, 가운데 단추로 닫기 (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 DDL 탭에 객체의 연결을 넘김(구문 강조의 SQL 방언) (docs/chromite/design-spec.md "편집기 글꼴과 SQL 색")
 * - 2026-11-06 Registered Servers 도구 창(Object Explorer 위, Ctrl+Alt+G) (docs/chromite/swing-registered-servers.md)
 * - 2026-11-06 관리 도구: Tools &gt; Activity Monitor, Locks, Find Objects와 도구 문서 탭 (docs/chromite/swing-admin-tools.md)
 * - 2026-11-06 Execution plan 탭, Query 메뉴의 실행 계획(Ctrl+L, Ctrl+M)·Query History, Edit &gt; Advanced
 *   (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 테이블 디자이너: 디자이너 탭 열기·닫기·Ctrl+S·끝낼 때 확인 (docs/chromite/swing-table-designer.md)
 * - 2026-11-06 Query Library: 오른쪽 열에서 Properties 위의 Query Library 도구 창(처음에는 숨김, Ctrl+Alt+T), Query &gt; Save to Query Library…,
 *   확장이 붙은 쿼리 창의 저장은 확장이 함 (docs/chromite/swing-query-library.md)
 * - 2026-11-06 Query Library ③: 창을 닫을 때 예약 실행 정지 (docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-11-06 연결이 바뀌면(이름) 그 연결의 테이블 디자이너 탭 제목도 다시 씀(제목에 연결 이름) (docs/chromite/swing-table-designer.md)
 * - 2026-11-06 화면 문구를 CoreMessages로 옮김(OS 언어를 따름)
 * - 2026-11-06 ER 다이어그램: Object Explorer View Diagram의 도구 문서 탭({@link ErdDiagramPanel}) (docs/chromite/swing-erd.md)
 * - 2026-11-06 개체 정의 편집: Modify·New View 등의 스크립트 창(실행 뒤 Object Explorer 노드를 다시 읽음) (docs/chromite/swing-source-editor.md)
 * - 2026-11-06 주 도구 막대를 SSMS Standard 배치로 확장(Save All, Undo/Redo, Activity Monitor, 도구 창 켜고 끄기, Find, 넘침 메뉴),
 *   File &gt; Save All, Activity Monitor 단축키 Ctrl+Alt+A, 쿼리 창 도구 막대의 Query History (docs/chromite/swing-frontend.md "도구 막대")
 * - 2026-11-06 도구 창 도킹: 분할 창 배치를 {@link ToolWindowDocking}(ModernDocking)으로 바꿈, 기본 배치에서 Object Explorer를
 *   Registered Servers 위로, Reset Window Layout은 기본 도킹 배치 (docs/chromite/swing-frontend.md "도구 창 도킹")
 * - 2026-11-06 빈 문서 영역: Welcome 탭 삭제, 문서가 없으면 문서 카드에 {@link WelcomePanel} (docs/chromite/swing-frontend.md "빈 문서 영역")
 * - 2026-11-07 Results 자동 숨김: Results는 활성 문서가 쿼리 창일 때만 보이고 숨김은 쿼리 창마다 기억, 쿼리 창이 없으면 Results 토글을 끔,
 *   쓰지 않게 된 Results 자리 표시 내용 삭제 (docs/chromite/swing-frontend.md "Results 자동 숨김")
 * - 2026-11-07 밀도 B: 치수를 테마의 Chromite.size.* 키({@link UiSizes})에서 읽음 (docs/chromite/design-spec.md "치수 토큰")
 * - 2026-11-07 서버 대시보드: Tools &gt; Server Dashboard(Activity Monitor의 개요 탭) (docs/chromite/swing-dashboard.md)
 * - 2026-11-07 Tools &gt; Driver Manager… ({@link DriverManagerDialog}) (docs/chromite/swing-driver-manager.md)
 * - 2026-11-07 자동 업데이트: 제목 표시줄 단추와 상태 표시줄 진행({@link UpdateUi}), 끝낼 때 커밋하지 않은 트랜잭션을 묻기
 *   ({@link ExitTransactionCheck}) (docs/chromite/auto-update.md)
 * - 2026-11-07 Object Explorer·Properties의 기본 위치에 같은 열의 이웃(Registered Servers 위, Query Library 아래)을 둠 (docs/chromite/swing-frontend.md "Query Library 자리")
 * - 2026-11-07 Results 기본 높이 220 → 280(사용자 결정), {@link #DEFAULT_RESULTS_HEIGHT} (docs/chromite/swing-frontend.md "Results 자동 숨김")
 * - 2026-11-07 Tools &gt; Disk Usage·Server Logs(Activity Monitor의 탭, {@link AdminViewCommands}) (docs/chromite/swing-admin-tools.md)
 * - 2026-11-07 도구 막대 두 줄(사용자 결정): SQL Editor 도구 막대 {@link SqlEditorToolBar}를 Standard 아래에 두고 활성 쿼리 창을 따름,
 *   Include Actual Execution Plan을 선택 상태가 있는 동작으로(메뉴와 도구 막대 단추가 같이 씀), 실행·계획 켜짐을 쿼리 창의
 *   {@code canExecute}·{@code canCancel}·{@code canExplain}으로 (docs/chromite/swing-frontend.md "SQL Editor 도구 막대")
 * - 2026-11-07 쿼리 창이 활성이 되면 쿼리 상태 줄의 커밋 방식을 다시 읽음 (docs/chromite/swing-frontend.md "자동 커밋 상태")
 * - 2026-11-07 테마를 바꾼 뒤 문서 탭을 모두 닫고 새로 열면 탭 영역이 깨지던 문제: 빈 화면 전환을 컨테이너 리스너 대신
 *   {@link EditorTabbedPane}의 탭 추가·삭제가 끝난 뒤에 함 (docs/chromite/swing-frontend.md "빈 문서 영역")
 * - 2026-11-07 제목 표시줄 가운데의 창 제목("Chromite")을 그리지 않음(사용자 결정, 작업 표시줄·Alt+Tab 이름은 그대로)
 *   (docs/chromite/swing-frontend.md "제목 표시줄")
 * - 2026-11-07 열쇠로 찾아 여는 도구 문서 탭 {@link #openToolDocument}(SQL Server 에이전트 작업 활동·기록·로그) (docs/chromite/swing-sqlserver-agent.md)
 * - 2026-11-07 AI Assistant 도구 창(오른쪽 가장자리, 기본 숨김, View 메뉴·도구 막대 토글), AI 도구 확인 대화상자와 쿼리 창 연결 등록,
 *   쿼리 창 편집기의 "Ask AI About This Query" ({@link AiAssistantPanel}, docs/chromite/ai-agent.md "2단계")
 * - 2026-11-07 File 메뉴에 Import Connections… / Export Connections… ({@link ConnectionTransferCommands}, docs/chromite/connection-transfer.md)
 * - 2026-11-07 프로시저 디버거: Query &gt; Debug…(Modify 창의 루틴), 도구 문서의 닫기 전 확인({@link ToolDocument#confirmClose})을
 *   탭 닫기와 끝내기 전에 부름 (docs/chromite/procedure-debugger.md)
 * - 2026-11-07 Query Library 쿼리 창의 Save As는 확장의 {@link SqlEditorExtension#saveAs}(SQL을 평범한 .sql로 내보냄) (docs/chromite/swing-query-library.md "공유")
 * - 2026-11-07 Query &gt; Commit / Roll Back(SWT 단축키, SQL Editor 도구 막대 단추)·Transaction Log, Tools &gt; Open Transactions…
 *   ({@link OpenTransactionsDialog}) (docs/chromite/transactions.md)
 * - 2026-11-07 쿼리 창을 닫을 때 그 창의 자기 세션에 커밋하지 않은 트랜잭션이 있으면 저장 질문 뒤에 묻기(쿼리 창마다 별도 연결)
 *   (docs/chromite/transactions.md "쿼리 창마다 별도 연결")
 * - 2026-11-08 문서 탭 UI가 {@link ChromiteTabbedPaneUI}를 상속: 테마를 바꾼 뒤 숨겨진 탭 단추의 도구 설명이 사라지던 문제
 *   (docs/chromite/swing-followup-fixes.md "작은 화면 수정")
 * - 2026-11-08 Save As 덮어쓰기 확인은 바꾸기 / 취소 단추(취소가 기본), 결과 표 변경 저장 질문은 취소가 기본 (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 openSourceScript가 보일 위치(패키지 안 루틴, 컴파일 오류 줄)를 받음, showDdl이 DDL 형식을 받음 (docs/chromite/swing-routines.md)
 * - 2026-11-08 File > Import Connections를 하위 메뉴로: Chromite 파일에서… / 다른 도구에서… (docs/chromite/connection-transfer.md "다른 도구에서 가져오기")
 * - 2026-11-08 Query &gt; Trace Execution…(Modify 창의 SQL Server 프로시저, {@link ExecutionTraceCommands}) (docs/chromite/sqlserver-execution-trace.md)
 * - 2026-11-08 View &gt; Compact Mode(촘촘한 모드, {@link UiDensity}) (docs/chromite/design-spec.md "적용 현황 — 촘촘한 모드")
 * - 2026-11-08 Query History에서 연 바인딩 실행은 기록된 값으로 다시 바인딩(Execute는 묻지 않음)
 *   (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-08 Tools &gt; Compare Schemas… ({@link SchemaComparePanel}, docs/chromite/schema-compare.md)
 * - 2026-11-08 Query &gt; SQL Terminal(Ctrl+T)과 활성 쿼리 창이 켰을 때만 붙는 Terminal 탭 (docs/chromite/swing-sql-terminal.md)
 * - 2026-11-08 Scripts 도구 창(Ctrl+Alt+L, Properties 위, 기본 숨김), 스크립트에 묶은 연결로 파일 열기, 스크립트 폴더에 저장할 때 연결 묶기
 *   (docs/chromite/swing-scripts-explorer.md)
 * - 2026-11-08 Query 메뉴의 문장 명령: Execute Current Statement(Ctrl+Enter), Execute from Cursor(Alt+P), Count Rows,
 *   Evaluate Expression(Ctrl+Alt+'), Previous / Next Statement(Alt+PageUp/PageDown), Copy Current Statement, Variables…
 *   (docs/chromite/swing-query-commands.md)
 * - 2026-11-08 Execute, 문장 명령, 예상 계획의 단축키는 키보드 초점이 쿼리 창(편집기, 결과)에 있을 때만 동작. 다른 글자 칸(Chromite Agent 입력 등)의
 *   F5·Ctrl+Enter가 활성 쿼리 창을 실행하던 것 (docs/chromite/swing-query-commands.md "단축키는 쿼리 창 안에서만")
 * - 2026-11-08 탐색기 생산성: Object Details 문서 탭({@link ObjectDetailsPanel}, 같은 노드는 열린 탭), 활성 문서를 Object Explorer에 알림
 *   (Link with Editor, {@link #linkExplorerToDocument}), Query &gt; Select Connection…(Ctrl+9)·Select Database/Schema…(Ctrl+0)는
 *   걸러 고르는 목록({@link ObjectChooserDialog})으로 활성 쿼리 창의 콤보를 바꿈(Ctrl+9는 2026-11-12부터 서버 없는 창에서만), Set as Default 뒤 그 연결의 쿼리 창 DB 콤보를 다시 읽음
 *   (docs/chromite/swing-explorer-productivity.md)
 * - 2026-11-08 편집 편의: Outline 도구 창({@link SqlOutlinePanel}, 기본 숨김, Ctrl+Alt+O), Query &gt; Pin Results(Ctrl+Shift+P),
 *   View &gt; Results Beside Editor·Maximize Results(Ctrl+Shift+T, 놓는 방향은 저장), 쿼리 창의 Ctrl+클릭을 Object Explorer에 보임
 *   (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-11-08 끝낼 때 실행 중인 작업 질문({@link RunningJobsCheck}: 기다리기 / 멈추고 끝내기 / 취소, 트랜잭션 질문 앞)
 *   (docs/chromite/connection-lifecycle.md "끝낼 때 실행 중인 작업")
 * - 2026-11-08 Database Tasks 도구 창(저장한 작업, {@link DatabaseTasksPanel}, 기본 숨김, Query Library와 같은 탭 묶음)과
 *   Query &gt; Run with Native Client…(저장한 쿼리 창 파일을 psql·mysql·sqlplus로 실행) (docs/chromite/swing-database-tasks.md)
 * - 2026-11-08 Tools &gt; Network Profiles… ({@link NetworkProfilesDialog}, docs/chromite/swing-conn-advanced.md "네트워크 프로필")
 * - 2026-11-08 쿼리 창 자동 저장과 다시 시작할 때 복원({@link QueryWindowRecovery}: 창이 열린 뒤 한 번 묻고, 닫을 때 마지막으로 저장),
 *   복원한 {@code SQLQueryN.sql} 이름 뒤로 새 창 번호를 넘김, Object Explorer의 Recent Scripts가 스크립트를 엶
 *   (docs/chromite/swing-query-window-recovery.md, docs/chromite/swing-scripts-explorer.md "연결별 최근 스크립트")
 * - 2026-11-08 Properties 창과 Object Details 속성 탭이 변경 스크립트를 쿼리 창으로 열 수 있게 쿼리 창 호스트를 넘김(속성 편집)
 *   (docs/chromite/swing-object-properties.md)
 * - 2026-11-08 Query &gt; Auto-Commit(확인 표시)과 SQL Editor 도구 막대의 커밋 방식 단추: 활성 쿼리 창 세션의 자동/수동 커밋 전환({@link CommitModeSwitch}, B-S18)
 *   (docs/chromite/transactions.md "커밋 방식 전환")
 * - 2026-11-08 File &gt; Export Settings… / Import Settings… / Undo Settings Import… ({@link SettingsTransferCommands},
 *   docs/chromite/settings-transfer.md)
 * - 2026-11-08 Query Manager 도구 창({@link QueryManagerPanel}, 메인 창 아래 가장자리, 기본 숨김): 쿼리 관리자가 기록한 모든 실행,
 *   문장은 새 쿼리 창에 넣기만 함 (docs/chromite/swing-query-manager.md)
 * - 2026-11-08 Include Actual Execution Plan: 활성 쿼리 창의 연결이 실제 계획을 주지 않으면 꺼지고 도구 설명이 이유를 말함
 *   (docs/chromite/swing-sql-editor-plus.md "실제 계획 토글을 Altibase·Oracle로")
 * - 2026-11-08 결과 탭에 활성 쿼리 창의 컴포넌트를 끼운 뒤 다시 그림: 결과 표가 없는 쿼리 창(Query Library 탭)으로 가면 앞 창의 결과 그림이
 *   남던 문제 (docs/chromite/swing-frontend.md "앞 쿼리 창의 결과가 남던 문제")
 * - 2026-11-08 결과 집합마다 탭(앱 변경 #7): Results / Messages / Execution plan / Terminal 바깥 탭과 탭 번호 상수, 창마다 고른 탭 기억을 지우고
 *   활성 쿼리 창의 탭 줄({@link QueryResultsView})을 Results 카드에 끼움, 쿼리 창이 활성이 아니어도 그 창의 탭 줄은 실행 결과를 따름
 *   (docs/chromite/swing-frontend.md "결과 탭")
 * - 2026-11-08 쿼리 상태 칸을 메인 창 상태 표시줄로(앱 변경 #2): 결과 아래·편집기 아래의 상태 줄 자리({@code resultsStatusHolder},
 *   {@code documentStatusHolder}, {@code placeStatusLine})를 지우고 상태 표시줄이 활성 쿼리 창의 칸을 보이며 그 연결 색으로 칠함
 *   (docs/chromite/swing-frontend.md "상태 표시줄의 쿼리 창 칸")
 * - 2026-11-08 Query Library 머리말의 저장 단추가 쓰도록 Save 동작을 넘김({@link #getSaveAction}) (docs/chromite/swing-query-library.md "머리말 저장 단추")
 * - 2026-11-08 Chromite Agent 창의 설정 단추는 Options를 그 페이지로 엶({@link OptionsDialog#open(Frame, String)},
 *   docs/chromite/ai-agent.md "설정 열기")
 * - 2026-11-08 Chromite Agent 편집기 연결을 {@link AiQueryWindowBridge}로: 쿼리 창 목록·읽기·고치기 도구 (docs/chromite/ai-agent.md "편집기 도구")
 * - 2026-11-08 주 도구 막대의 Chromite Agent 단추를 오른쪽 끝에 아이콘 + 글자로(앱 변경 #6) (docs/chromite/swing-frontend.md "도구 막대")
 * - 2026-11-08 기본 도구 창 배치(앱 변경 #12): 오른쪽 열 = Query Library(위 0.4) + Chromite Agent(아래 0.6), 둘 다 보임, 폭 = 예전 Agent 열
 *   ({@link #DEFAULT_RIGHT_SHARE} 0.18 → 0.25). Properties는 기본 숨김, Properties·Scripts·Outline·Database Tasks는 오른쪽 위 탭으로
 *   (docs/chromite/swing-frontend.md "기본 배치: Query Library와 Chromite Agent")
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 실제 계획 ⇧⌘M), 도구 설명의 키 글자는 단축키에서 만듦(앱 변경 #24)
 *   (docs/chromite/shortcuts.md); macOS: 메뉴는 화면 메뉴 막대({@link MacOSScreenMenuBar}), 앱 메뉴와 겹치는 Exit·Options·Help(About)는
 *   창 메뉴에서 뺌(앱 변경 #27) (docs/chromite/mac-ui.md)
 * - 2026-11-11 View &gt; Theme에 시스템 설정 따르기를 더하고 저장된 선택을 표시 (앱 변경 #38, docs/chromite/swing-options.md "테마")
 * - 2026-11-11 제목 줄 높이를 루트 창 속성으로 40 유지: 대화상자 제목 줄은 테마 값 30으로 낮춤 (앱 변경 #56, docs/chromite/design-spec.md "대화상자 제목 줄")
 * - 2026-11-12 주 도구 막대의 Chromite Agent 단추를 창 오른쪽 끝에서 단추 묶음의 마지막(Find 뒤 구분선 다음)으로(앱 변경 #53)
 *   (docs/chromite/swing-frontend.md "Chromite Agent 단추를 단추 묶음의 마지막으로")
 * - 2026-11-12 문서 탭 오른쪽 클릭 메뉴({@link DocumentTabMenu}: 저장, 이름 바꾸기, 닫기·모든 탭·다른 탭 닫기, 닫은 탭 다시 열기(Window 메뉴에도),
 *   경로 복사, 상위 폴더 열기, 탭 고정, 탭 위치, 여러 행), 닫기가 취소를 돌려줌({@link #closeDocument}) (앱 변경 #42,
 *   docs/chromite/swing-frontend.md "문서 탭 메뉴")
 * - 2026-11-12 상태 표시줄 글자를 text.secondary에서 text.primary로 (앱 변경 #55, docs/chromite/design-spec.md "적용 현황 — 글자 선명도와 대비")
 * - 2026-11-12 macOS 통합 제목 줄: Standard 도구 막대 줄이 신호등 단추 줄로 올라감({@link MacOSUnifiedTitleBar}, 앱 변경 #62,
 *   docs/chromite/mac-ui.md "통합 제목 줄")
 * - 2026-11-12 클래스 설명의 결과 탭 줄을 두 단계 탭으로 고침(코드는 그대로, 앱 변경 #54, docs/chromite/swing-frontend.md "결과 영역 두 단계 탭")
 * - 2026-11-12 Query &gt; Select Connection…(Ctrl+9)은 서버가 없는 쿼리 창의 서버만 한 번 고름({@link SqlEditorPanel#chooseServer}). 쿼리 창은
 *   한 서버의 창이라 창의 서버를 바꾸지 않음(앱 변경 #69, docs/chromite/swing-frontend.md "쿼리 창은 한 서버의 창")
 * - 2026-11-12 View &gt; Maximize Results 단축키를 Ctrl+Shift+T에서 Ctrl+Shift+R(macOS ⇧⌘R)로: Ctrl+Shift+T는 닫은 탭 다시 열기
 *   (앱 변경 #66, docs/chromite/shortcuts.md)
 * - 2026-11-12 Query &gt; Change Connection…({@code changeConnectionAction}, 단축키 없음): SQL Editor 도구 막대의 서버 이름 옆 단추와 문서 탭
 *   메뉴가 같은 명령({@link SqlEditorPanel#changeConnection}), 켜짐은 {@link SqlEditorPanel#canChangeConnection}(앱 변경 #73,
 *   docs/chromite/swing-frontend.md "쿼리 창의 연결 변경")
 * - 2026-11-12 SQL Editor 도구 막대가 서버를 보이지 않고 연결 변경 단추로 시작(앱 변경 #74): 서버가 없는 창에서는 그 동작의 도구 설명이
 *   "서버 선택"(docs/chromite/swing-frontend.md "도구 막대는 연결 변경부터")
 * - 2026-11-12 주석만: 실제 계획이 없는 서버의 창은 Actual Plan 동작(메뉴, 도구 막대 단추, Ctrl+M)이 연결 전부터 꺼짐
 *   ({@link SqlEditorPanel#getActualPlanSupport}, 앱 변경 #70, docs/chromite/swing-sql-editor-plus.md "실제 계획 토글 점검")
 * - 2026-11-12 메뉴 묶음 구분선: 보기의 결과 묶음 앞, 도구의 개체 찾기 앞과 옵션 앞(macOS는 옵션이 앱 메뉴에 있어 넣지 않음). 순서는 그대로
 *   (앱 변경 #98, docs/chromite/swing-frontend.md "메뉴 간격과 구분선")
 * - 2026-11-12 주 도구 막대 아이콘 단추의 도구 설명을 기능 이름과 단축키로(메뉴·창 제목과 같은 키). 작업 모니터는 켜져 있으면 설명 없이
 *   이름, 꺼지면 이유(앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-12 Windows: 마우스에 쓴 Alt를 떼도 메뉴 막대가 골라지지 않게 {@link AltMouseMenuGuard}를 설치(앱 변경 #102)
 * - 2026-11-12 예약 실행기({@link RunScheduler}, 쿼리와 저장된 작업이 함께 씀)를 이 창이 열릴 때 시작하고 닫힐 때 멈춤. 전에는 Query Library
 *   창이 했다. 저장된 작업의 일정({@link TaskScheduler})도 함께 시작·정지(앱 변경 #104, docs/chromite/task-scheduling.md)
 * - 2026-11-12 비교: 열린 두 창의 글을 나란히 비교하는 문서 탭({@link TextCompareCommand}, Query 메뉴와 SQL Editor 도구 막대, 앱 변경 #105)
 *   (docs/chromite/text-compare.md)
 * - 2026-11-15 Execute가 F5 외에 Alt+X(macOS ⌥X, DBeaver의 스크립트 실행 키)도 받음: 같은 동작의 추가 키라 메뉴·도구 설명은 F5,
 *   F5처럼 초점이 쿼리 창(편집기와 결과)에 있을 때만 걸림({@link #createEditorAction}의 추가 키) (앱 변경 #122, docs/chromite/shortcuts.md)
 * - 2026-11-15 macOS: 단축키가 처리한 Option 키의 글자(⌥P "π", ⌥X "≈")가 편집기에 들어가지 않게 {@link MacOptionKeyGuard}를 설치(앱 변경 #122)
 * - 2026-11-22 문서 탭을 끌어서 순서 바꾸기: {@link EditorTabbedPane#moveTab}이 탭 옮기기의 한 경로(옮기는 동안 선택 이벤트를 막고 한 번만 냄),
 *   놓을 자리 선, 닫기 단추 판정({@link DocumentTabDrag}, 앱 변경 #171, docs/chromite/swing-frontend.md "문서 탭 메뉴")
 * - 2026-11-22 New Query(메뉴, 도구 막대, Ctrl+N)가 활성 문서 탭의 연결로, 쿼리 창이면 그 창의 현재 DB/스키마로 엶. 탭이 연결을 모르면
 *   전처럼 Object Explorer에서 고른 연결({@link #newQuery}, 앱 변경 #172, docs/chromite/swing-frontend.md "새 쿼리는 활성 탭의 연결과 DB로")
 * - 2026-11-22 쿼리 창을 별도 창으로({@link QueryWindowFrame}, 앱 변경 #173): 활성 편집기 규칙 {@link #getActiveDocument}와 탭의 쿼리 창
 *   {@link #getTabEditor}를 나눔, 탭 닫기와 창 닫기의 한 경로 {@link #closeQueryWindow}, 쿼리 창 보이기는 {@link #showQueryWindow}로, 별도 창의
 *   질문·파일 대화상자는 그 창 위에({@link #getDialogParent}), 모두 저장·끝내기·복원이 별도 창도 다룸, 단축키가 쓰는 결과 영역에 별도 창의 결과,
 *   {@code StatusBar}·{@code CanvasPanel}·{@code LineSplitPane}을 별도 창이 함께 씀 (docs/chromite/swing-frontend.md "쿼리 창을 별도 창으로")
 * - 2026-11-22 {@link #moveToNewWindow}가 탭이 빠지기 전에 문서 탭의 편집기 영역과 아래 Results 카드의 크기를 재어 별도 창에 넘김(창이 메인 창의
 *   60% 대신 그 크기로 열림, 앱 변경 #174, docs/chromite/swing-frontend.md "쿼리 창을 별도 창으로")
 * - 2026-11-23 비교와 Window 메뉴에 별도 창의 쿼리 창: 비교 명령에 별도 창 목록({@link #getSeparateEditors})과 활성 문서를 알리고 별도 창을
 *   옮기거나 닫으면 켜짐을 다시 정함, Window 메뉴는 탭 뒤 구분선 다음에 별도 창을 이어 번호 매기고 고르면 그 창을 앞으로(편집기에 초점),
 *   표시는 선택한 탭 대신 활성 문서 (앱 변경 #176, docs/chromite/swing-frontend.md "쿼리 창을 별도 창으로")
 * - 2026-11-23 SQL Editor 도구 막대마다 Query 동작의 사본({@link #createSqlEditorToolBar}): 켜짐·선택·도구 설명이 그 막대 창의 쿼리 창을
 *   따르고(규칙은 {@link #updateQueryActions(SqlEditorToolBar.QueryActions, SqlEditorPanel)} 한 곳), 누르면 그 창의 쿼리 창을 먼저 활성 편집기로.
 *   메뉴와 단축키는 활성 편집기 그대로 (앱 변경 #175, docs/chromite/swing-frontend.md "쿼리 창을 별도 창으로")
 * - 2026-11-23 별도 창을 탭으로 되돌리기: 문서 탭 만들기를 별도 창과 함께 쓰는 static {@link #createDocumentTabs}로, 별도 창의 탭을 끄는 동안 놓을
 *   자리(탭 줄의 선, 탭이 없으면 문서 영역 테두리, 앞에 놓인 창 아래는 아님 {@link #isCoveredAt})와 놓은 자리로 {@link #moveToMainWindow},
 *   별도 창의 탭 메뉴는 {@link DocumentTabMenu} (앱 변경 #178, docs/chromite/swing-frontend.md "쿼리 창을 별도 창으로")
 * - 2026-11-25 Results 숨김 표시({@link #RESULTS_HIDDEN_KEY})를 별도 창의 쿼리 창에서도 지움: Window &gt; Reset Window Layout은 모든 쿼리 창
 *   ({@link #getEditors}), 별도 창에서의 실행·계획·터미널은 {@link #showResultsCard}. 전에는 탭만 지워 별도 창을 탭으로 되돌리면 Results가
 *   숨은 채였음 (앱 변경 #186, docs/chromite/swing-frontend.md "쿼리 창을 별도 창으로")
 * - 2026-11-25 세션의 기본 DB/스키마가 바뀐 모델 이벤트(OBJECT_SELECT, 실행 문맥이 붙은 것)를 그 세션을 보이는 쿼리 창에 넘김
 *   ({@link SqlEditorPanel#contextDefaultsChanged}). 전에는 Modify 등이 연결의 주 세션을 개체의 DB로 옮겨도 주 세션을 함께 쓰는 창이 옛 DB를
 *   보인 채 다음 문장을 새 DB에서 실행했다 (docs/chromite/swing-sql-editor-session-ui.md "다른 곳에서 바뀐 세션의 DB")
 * - 2026-11-28 개체에서 연 쿼리 창(New Query, Select Top N, Script as, Generate SQL, 바꾸기 스크립트의 쿼리 창에서 열기 등)은 개체의
 *   DB/스키마에서 돈다({@link #runWhereObjectIs}, New Query·다시 시작 복원과 같은 {@link SqlEditorPanel#setRestoredDefaults}). 전에는 연결의
 *   기본 DB에서 열려, PostgreSQL에서 다른 데이터베이스 표의 스크립트가 기본 DB의 같은 이름 표에서 돌았다
 *   (docs/chromite/swing-sql-editor-session-ui.md "개체에서 연 창의 DB")
 * - 2026-11-28 주석만: 주 세션을 함께 쓰는 창도 PostgreSQL에서는 개체의 DB의 주 세션을 함께 씀({@link #runWhereObjectIs}, 같은 문서 같은 절)
 * - 2026-11-29 {@link #openCallScript}: 프로시저 실행 창은 루틴의 DB/스키마에서 열고 실행마다 그 스키마를 본다({@link SqlEditorPanel#setRunDefaults})
 * - 2026-11-29 {@link #openSourceScript}(Modify, 새 개체 틀, Go to Source, 오류로 가기)도 개체의 DB/스키마에서 돈다({@link #runWhereObjectIs}).
 *   전에는 명령이 연결의 주 세션을 개체의 곳으로 옮겨 새 창이 따라갔다
 *   (docs/chromite/swing-sql-editor-session-ui.md "주 세션을 옮기던 명령: 개체의 DB/스키마에서 여는 창")
 * - 2026-11-30 {@link #openSourceScript}와 새 {@link #openPlacedScript}(Schema Compare)의 창은 개체의 곳을 글이 옮겨 가는 곳으로 가진다
 *   ({@link #runWhereScriptGoes}, {@link SqlEditorPanel#setScriptPlace}): 주 세션을 함께 쓰는 SQL Server·MySQL/MariaDB·Oracle 창은 그곳으로 연 자기 세션에서
 *   돈다. 전에는 글의 {@code USE}·{@code ALTER SESSION}이 함께 쓰는 세션을 옮겼다(앱 변경 #197,
 *   docs/chromite/swing-sql-editor-session-ui.md "개체의 곳으로 옮겨 가는 글: 주 세션을 함께 쓰는 창")
 * - 2026-12-01 {@link #runWhereScriptGoes} 설명: SQL Server 개체의 CREATE 글(CREATE 대상, SQL 생성 ▸ DDL)도 {@link #openPlacedScript}로 열림
 *   (주석만, 앱 변경 #199, 같은 문서 같은 절)
 * - 2026-12-01 우측 표시: 문서 영역의 가로 분할과 오른쪽 칸({@link #moveToRight}, {@link QueryWindowPane}), 활성 편집기를 별도 창 대신 칸
 *   기준으로({@code activeQueryPane}, 메인 창 안은 초점), 별도 창 목록을 그릇 목록({@link #getQueryPanes})으로 넓히고 "별도 창이 아니면 탭" 분기
 *   ({@link #showQueryWindow}, {@link #showResultsCard}, {@link #executionStateChanged}, {@link #titleChanged}, {@link #moveToNewWindow},
 *   {@link #moveToMainWindow}, {@link #closeQueryWindow}, 새 탭이 열릴 때)를 칸 기준으로 고침 (앱 변경 #200,
 *   docs/chromite/swing-frontend.md "쿼리 창을 오른쪽에 나란히")
 * - 2026-12-01 우측 표시 동안 왼쪽 쿼리 창의 상태 칸을 왼쪽 아래 상태 표시줄({@code leftStatusBar}, {@link #attachStatusLine})로: 전에는 메인 창
 *   상태 표시줄 오른쪽 끝, 곧 오른쪽 칸과 도구 창 아래에 있었다. 오른쪽 칸의 결과는 왼쪽 Results 카드와 같은 높이로 (앱 변경 #203, 같은 문서 같은 절)
 * - 2026-12-01 {@link #openMovingScript}(새): 글이 여러 곳으로 세션을 옮기는 창은 개체의 곳에서 열리고 공유 세션 대신 늘 자기 세션에서 돈다
 *   (앱 변경 #202, docs/chromite/swing-sql-editor-session-ui.md "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창")
 * - 2026-12-02 오른쪽 칸을 담는 {@code rightArea}의 선호 크기를 0으로: 나눈 동안 도구 창을 다시 보이면 그 열이 좁아졌다(오른쪽 열 636 → 105).
 *   문서 영역의 선호 폭에 오른쪽 칸의 선호 폭이 더해져, 도킹 라이브러리가 새 분할을 기억한 비율 전에 선호 크기로 배치할 때 문서 쪽이 자리를 가져갔다
 *   (앱 변경 #200의 동작, #203 검토, 같은 문서 같은 절)
 * - 2026-12-02 우측 표시의 오른쪽 칸에 도구 막대를 두지 않음: 메인 창의 SQL Editor 도구 막대가 초점이 있는 쪽(마지막으로 일한 쪽)의 쿼리 창을
 *   보이고 그 창에 적용된다({@link #getMainWindowEditor}). 전에는 메인 도구 막대가 늘 왼쪽 선택한 탭의 것이고 누르면 왼쪽으로 초점을 옮겼다
 *   (앱 변경 #208, 같은 문서 같은 절)
 * - 2026-12-02 주석만: {@link #confirmClose}의 트랜잭션 질문이 다른 DB의 주 세션에서 도는 마지막 창도 물음({@link #getQueryWindows}가
 *   {@link SqlEditorPanel.Host}의 메서드도 됨) (앱 변경 #212, docs/chromite/swing-sql-editor-session-ui.md "다른 DB에 묶인 마지막 창이 떠날 때")
 * - 2026-12-04 Object Details 문서에 Object Explorer를 넘김: 목록 탭의 메뉴와 F2·Delete가 탐색기의 명령을 씀 (앱 변경 #249,
 *   docs/chromite/swing-explorer-productivity.md "Object Details")
 * - 2026-12-05 이미 열린 문서를 다시 보일 때({@link #openObjectDetails} 등 같은 문서면 그 탭을 고르는 곳, Window 메뉴의 탭 항목)도 새 탭이 열릴
 *   때와 같이 별도 창이 활성이면 메인 창을 앞으로, 오른쪽 칸이 활성이면 탭을 활성 쪽으로({@link #showDocumentTabs}). 전에는 새 탭에만 있어서
 *   별도 창에서 Ctrl+클릭한 개체의 세부 정보 탭이 이미 열려 있으면 메인 창 뒤에서 골라지고 아무 일도 없는 것처럼 보였다 (앱 변경 247,
 *   docs/chromite/swing-sql-editor-ergonomics.md "별도 창에서 Ctrl+클릭")
 * - 2026-12-05 탭에 있는 쿼리 창을 보이는 {@link #showQueryWindow}와 Save All·끝내기가 묻기 전에 테이블 디자이너 탭을 고르는 곳도
 *   {@link #showDocumentTab}을 씀. 전에는 탭만 골라, 별도 창에서 Save All·Ctrl+O(이미 연 파일)·끝내기를 하면 메인 창이 최소화된 채로
 *   그 탭의 저장 대화상자가 뜨거나 메인 창이 별도 창 뒤에 남았다 (앱 변경 253, docs/chromite/swing-frontend.md "별도 창에서 탭을 보일 때")
 * - 2026-12-15 File &gt; Open과 메인 창에 놓은 파일({@link #openFiles}, {@link FileDropHandler}): SQLite·DuckDB·Access 파일은 그 파일의 연결을
 *   Object Explorer에 보이고({@link DatabaseFileHandler}), 다른 파일은 전처럼 스크립트로 엶. 파일 대화상자에 데이터베이스 파일 필터 (앱 변경 375,
 *   SWT 이식 P37, docs/chromite/swing-frontend.md "데이터베이스 파일 열기")
 * - 2026-12-15 끝내기가 맨 먼저 "Chromite를 끝내시겠습니까?"를 "다시 묻지 않음"과 함께 물음({@link #confirmExit}, 업데이트 다시 시작은 묻지 않음).
 *   뒤의 저장·작업·트랜잭션 질문은 그대로 (앱 변경 384, 결정 D9, docs/chromite/connection-lifecycle.md "끝내기 질문과 다시 묻지 않음")
 * - 2026-12-15 Tools > Recent Tasks(Tools 메뉴를 열 때 채움, 실행은 Database Tasks 창의 실행과 같은 길) (앱 변경 385,
 *   docs/chromite/swing-database-tasks.md "최근 작업")
 * - 2026-12-15 Help 메뉴에 진단 정보 모으기·기록 지우기·설정 초기화({@link SupportCommands}). macOS에도 Help 메뉴를 두고 About만 앱 메뉴에 남김
 *   (앱 변경 388, SWT 이식 P38, docs/chromite/support-tools.md)
 * - 2026-12-15 Query &gt; Auto-Commit 아래 Isolation Level 하위 메뉴: Query 메뉴를 열 때 활성 쿼리 창 DB가 지원하는 수준으로 채움
 *   ({@link #fillIsolationMenu}, 앱 변경 392, 결정 D1, docs/chromite/transactions.md "격리 수준 바꾸기")
 * - 2026-12-15 File &gt; Switch Workspace(최근 작업 영역과 Other, File 메뉴를 열 때 채움, macOS 제외): 끝내기 경로의 질문을 거쳐
 *   고른 작업 영역으로 다시 시작, "끝내시겠습니까?"는 묻지 않음 ({@link WorkspaceSwitch}, 앱 변경 394, SWT 이식 P35,
 *   docs/chromite/workspace-switch.md)
 * - 2026-12-15 Query &gt; Load Execution Plan(SWT {@code load.plan}), Outline에 창의 연결을 넘겨 문장 안 구조를 분석하게 함
 *   (앱 변경 410, P24, docs/chromite/swing-sql-editor-plus.md "계획 파일 저장과 불러오기", docs/chromite/swing-sql-editor-ergonomics.md "Outline (S28)")
 * - 2026-12-15 {@link #openFileAt}: 포함한({@code @include}) 파일 안의 오류에서 오류 위치로 가기가 File &gt; Open처럼 그 파일을 열고 그 줄로
 *   감 (작업 412, SWT 대조 B-R27, docs/chromite/swing-grid-navigation.md "오류 위치로 가기")
 * - 2026-12-15 주 도구 막대의 도구 창 토글에 화면 낭독기용 이름(창 제목, {@link UiIcons#createActionToggleButton}, 앱 변경 415, P27)
 * - 2026-12-16 Tools &gt; SSH Tunnels… ({@link SshTunnelsDialog}, 앱 변경 428, docs/chromite/swing-conn-advanced.md "SSH 터널 목록")
 * - 2026-12-19 쿼리 창의 결과를 따로 띄운 창({@link ResultWindowFrame}): 제목이 쿼리 창 제목을 따르고({@link #titleChanged}) 메인 창과 함께
 *   닫힘, 놓을 자리 테두리를 {@link #createDropOutline}로 함께 씀, 닫기 단추 자리는 {@link ChromiteTabbedPaneUI}로 옮김
 *   (앱 변경 448, P44, docs/chromite/swing-sql-editor-ergonomics.md "결과 탭을 따로 창으로")
 * - 2026-12-19 주석만: {@link #confirmClose}가 연결의 기본 DB의 주 세션에서 도는 마지막 창의 트랜잭션도 물음(결함 449,
 *   docs/chromite/swing-sql-editor-session-ui.md "함께 쓰는 주 세션의 마지막 창이 떠날 때")
 * - 2026-12-20 도구 문서가 {@link ToolDocument#TAB_PROPERTY}를 알리면 탭의 제목·도구 설명·아이콘을 다시 읽음({@link #updateToolDocumentTab},
 *   결함 581, docs/chromite/swing-explorer-productivity.md "Object Details")
 * - 2026-12-20 테이블 디자이너 탭의 아이콘도 {@link #designerChanged}에서 다시 읽음(테이블 노드의 아이콘, 고정한 탭은 핀을 그대로): 디자이너가
 *   노드의 갱신 사건마다 알림 (결함 584, docs/chromite/swing-table-designer.md "다른 곳에서 바꾼 이름")
 * - 2026-12-26 되돌리기 스크립트 열기({@link #openUndoScript}, 쿼리 메뉴의 {@code main_undo_script})와 시작할 때 오래된 스크립트 정리
 *   (docs/chromite/undo-script.md)
 * - 2026-12-26 쿼리 기록과 Query Manager의 문장을 연결의 기본 DB 대신 돌았던 DB/스키마에서 엶({@link #openRecordedText})
 *   (작업 735, docs/chromite/swing-sql-editor-plus.md "기록의 DB에서 다시 실행")
 * - 2026-12-26 회사 정책이 Chromite Agent를 끄면 도구 창을 보이지 않고 그 명령을 끔 (작업 739, docs/chromite/company-policy.md)
 * - 2026-12-27 Chromite Agent의 호출이 저장한 되돌리기 스크립트를 카드의 링크와 MCP 호출의 알림({@link #reportUndoScript})에서 엶
 *   (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 차단된 세션 알림이 잠금 탭을 새로 읽어 엶({@link #showCurrentLocks}). 오래 열린 트랜잭션 알림은 프로세스 탭 (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-27 데이터 비교 항목({@link DataComparePanel}) (작업 833, docs/chromite/data-compare.md)
 * - 2026-12-28 디스크 공간 알림이 공간 사용량 탭을 새로 읽어 엶({@link #showCurrentDiskUsage}) (작업 816, docs/chromite/server-alerts.md)
 * - 2026-12-29 File 메뉴에서 가져온 연결을 Registered Servers에 보임 (작업 1162, docs/chromite/connection-transfer.md)
 * - 2026-12-29 쿼리 디자이너 문서 탭({@link QueryDesignerPanel}) (docs/chromite/query-designer.md)
 * - 2026-12-29 창을 연 뒤 읽을 수 없는 연결을 알림 (작업 1203, docs/chromite/connection-files.md)
 * - 2026-12-29 읽을 수 없는 드라이버, 연결 유형, 네트워크 프로필, 작업도 알림 (작업 1262, docs/chromite/settings-files.md)
 * - 2026-12-29 쿼리 창의 문장을 쿼리 디자이너로 여는 항목: Query 메뉴와 편집기의 오른쪽 클릭 (docs/chromite/query-designer.md "쿼리 창의 문장")
 * - 2026-12-30 Modify 창에 서버의 줄바꿈을 둠({@link #openSourceScript}) (작업 1325, docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 * - 2027-01-02 디스크에서 바뀌었다고 알린 창은 저장할 때 덮어쓸지 물음 (작업 1448, docs/chromite/swing-query-library.md "바뀐 SQL 파일의 창")
 * - 2027-01-02 무엇이 바꿨든 디스크의 파일이 달라졌으면 저장할 때 물음 (작업 1488, docs/chromite/swing-sql-editor-plus.md "저장할 때 디스크의 파일과 비교")
 */
final class MainFrame extends JFrame implements SqlEditorPanel.Host, ObjectExplorerPanel.QueryWindows, TableDesignerPanel.Host, QueryLibraryPanel.Host,
    QueryWindowRecovery.Host, DocumentTabMenu.Host, QueryWindowFrame.Host {

    private static final String PREF_BOUNDS = "mainWindow.bounds"; //$NON-NLS-1$
    private static final String PREF_MAXIMIZED = "mainWindow.maximized"; //$NON-NLS-1$
    /**
     * The Results card beside (right of) the documents instead of below them.
     */
    private static final String PREF_RESULTS_BESIDE = "results.beside"; //$NON-NLS-1$
    private static final Dimension DEFAULT_SIZE = new Dimension(1280, 800);
    /**
     * Default shares of the main window width for the left and right tool window columns. The right column holds the
     * Chromite Agent's chat and is as wide as the Agent's own column was (user decision 2026-11-08): the former
     * Properties column's 0.18 + 0.07. The documents keep 53%.
     */
    private static final double DEFAULT_LEFT_SHARE = 0.22;
    private static final double DEFAULT_RIGHT_SHARE = 0.25;
    /**
     * Default share of the right column's height for its upper part (Query Library); the Chromite Agent below gets the
     * rest, as a conversation uses the height (user decision 2026-11-08).
     */
    private static final double UPPER_RIGHT_SHARE = 0.4;
    /**
     * Default share of the main window height for the Query Manager along the bottom edge.
     */
    private static final double DEFAULT_QUERY_MANAGER_SHARE = 0.3;
    /**
     * Height of the Results card until the user resizes it (user decision 2026-11-07: 280, before 220). A layout default
     * like {@link #DEFAULT_SIZE}, not a density token ({@link UiSizes}): the user's own size is saved and wins, and
     * Window &gt; Reset Window Layout returns to it.
     */
    private static final int DEFAULT_RESULTS_HEIGHT = 280;
    private static final String UPDATED_LAF_KEY = "chromite.updatedLookAndFeel"; //$NON-NLS-1$
    /**
     * Client property of the status bar: the text color on the active query window's connection color when the theme's
     * text is unreadable on it, else null. Labels on the bar that are not the query window's ({@link UpdateUi}) read it.
     */
    static final String STATUS_BAR_FOREGROUND_KEY = "chromite.statusBarForeground"; //$NON-NLS-1$
    /**
     * Name of a new query window: {@code SQLQueryN.sql} as in SSMS.
     */
    private static final String QUERY_NAME_PREFIX = "SQLQuery"; //$NON-NLS-1$
    private static final String QUERY_NAME_SUFFIX = ".sql"; //$NON-NLS-1$
    /**
     * Client property of a query window whose results the user hid; kept on the editor so the choice lives and dies with it.
     */
    private static final String RESULTS_HIDDEN_KEY = "chromite.resultsHidden"; //$NON-NLS-1$
    /**
     * Client property of a document tab opened with {@link #openToolDocument}: its key.
     */
    private static final String TOOL_DOCUMENT_KEY = "chromite.toolDocumentKey"; //$NON-NLS-1$
    private static final String DOCUMENTS_CARD = "documents"; //$NON-NLS-1$
    private static final String WELCOME_CARD = "welcome"; //$NON-NLS-1$

    private final ObjectExplorerPanel explorerPanel;
    private final ToolWindow explorerWindow;
    private final RegisteredServersPanel registeredServersPanel;
    private final QueryLibraryPanel queryLibraryPanel;
    private final ScriptsPanel scriptsPanel;
    private final QueryManagerPanel queryManagerPanel;
    // Tools > Recent Tasks runs through its Run (also while the window is hidden)
    private final DatabaseTasksPanel databaseTasksPanel;
    private final AiAssistantPanel aiAssistantPanel;
    private final ToolWindow aiWindow;
    private final StatusBar statusBar;
    private final List<DBPDataSourceRegistry> listenedRegistries = new ArrayList<>();
    private final DBPEventListener registryListener = event -> {
        if ((event.getAction() == DBPEvent.Action.OBJECT_ADD || event.getAction() == DBPEvent.Action.OBJECT_REMOVE)
            && event.getObject() instanceof DBPDataSourceContainer) {
            // Registry events come from any thread
            SwingUtilities.invokeLater(this::updateStatusText);
        } else if (event.getAction() == DBPEvent.Action.OBJECT_UPDATE && event.getObject() instanceof DBPDataSourceContainer container) {
            SwingUtilities.invokeLater(() -> connectionUpdated(container));
        } else if (event.getAction() == DBPEvent.Action.OBJECT_SELECT && event.getData() instanceof DBCExecutionContext context) {
            // A session's default database or schema changed (the model fires this from setDefaultCatalog/Schema): also when
            // the change came from outside the windows that show that session (Modify, Execute Procedure and New object
            // templates bind the connection's main session to the object's database)
            SwingUtilities.invokeLater(() -> {
                for (SqlEditorPanel editor : getEditors()) {
                    editor.contextDefaultsChanged(context);
                }
            });
        }
    };
    private final EditorTabbedPane documentTabs;
    private final DocumentTabMenu documentTabMenu;
    /**
     * Query windows moved out of the document tabs into windows of their own (app change #173), in the order they were
     * moved out.
     */
    private final List<QueryWindowFrame> queryFrames = new ArrayList<>();
    /**
     * The query window shown on the right of the document area (app change #200), or null while the area is not split.
     */
    @Nullable
    private QueryWindowPane rightPane;
    /**
     * The document area split into the documents with their Results card (left) and {@link #rightArea}; its divider is
     * only there while the right pane is.
     */
    private final JSplitPane documentsSplit = createSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    /**
     * Holds {@link #rightPane}; hidden while there is none. Its preferred size is none, as without the pane.
     */
    private final JPanel rightArea = new JPanel(new BorderLayout());
    /**
     * Status bar under the documents and their Results card, shown while the right pane is (app change #203): the left
     * query window's status cells are there, as the right pane's are under it ({@link #attachStatusLine}).
     */
    private final StatusBar leftStatusBar = new StatusBar(""); //$NON-NLS-1$
    /**
     * The pane whose query window is the active editor ({@link #getActiveDocument}): a separate window's (activated last)
     * or the right pane; null for the main window's selected tab.
     */
    @Nullable
    private QueryWindowPane activeQueryPane;
    /**
     * The part of the main window worked in last: the right pane, or null for the documents on the left. The active
     * editor again once the main window is activated.
     */
    @Nullable
    private QueryWindowPane mainWindowPane;
    /**
     * Inside the main window the query window with the keyboard focus is the active editor: the right pane's, or the
     * documents' on the left. A focus elsewhere (tool windows, the Agent's input) changes nothing.
     */
    private final PropertyChangeListener focusListener = e -> {
        if (rightPane != null && e.getNewValue() instanceof Component focus && SwingUtilities.getWindowAncestor(focus) == this) {
            if (SwingUtilities.isDescendingFrom(focus, rightPane)) {
                activateMainWindowPane(rightPane, false);
            } else if (SwingUtilities.isDescendingFrom(focus, documentsSplit)) {
                activateMainWindowPane(null, false);
            }
        }
    };
    /**
     * The menus whose shortcuts work in a separate query window too (File, Edit, Query, Window; {@link QueryWindowFrame}).
     */
    private List<JMenu> queryWindowMenus = List.of();
    // EDT only: a query window is moving into or out of the document tabs (moveToNewWindow, moveToMainWindow)
    private boolean movingQueryWindow;
    /**
     * The application's windows activated since this window was activated last, in that order: the windows that may lie in
     * front of it where a separate query window's tab is dragged over it ({@link #isCoveredAt}, app change #178).
     */
    private final List<Window> windowsInFront = new ArrayList<>();
    private final AWTEventListener activationListener = event -> {
        if (event.getSource() instanceof Window window) {
            if (event.getID() == WindowEvent.WINDOW_ACTIVATED) {
                if (window == this) {
                    windowsInFront.clear();
                } else {
                    windowsInFront.remove(window);
                    windowsInFront.add(window);
                }
            } else if (event.getID() == WindowEvent.WINDOW_CLOSED) {
                windowsInFront.remove(window);
            }
        }
    };
    /**
     * Painted over the document area while a separate query window's tab dragged there would land in it (no tab open,
     * {@link #showDocumentDropOutline}).
     */
    private final JComponent documentDropOutline = createDropOutline();
    /**
     * The document tabs, or the welcome content while no document is open.
     */
    private final JPanel documentCards = new JPanel(new CardLayout());
    /**
     * The Results card's content: the active query window's tab row ({@link QueryResultsView}) in the center.
     */
    private final JPanel resultsArea = new JPanel(new BorderLayout());
    /**
     * The tab row in the Results card now, or null without a query window.
     */
    @Nullable
    private JTabbedPane attachedResults;
    /**
     * The Results card's hide button at the right end of the attached tab row.
     */
    private final JPanel resultTabsTrailing = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
    private final ToolWindow resultsWindow;
    private final ToolWindow.SplitHost resultsSplit;
    private final ToolWindowDocking toolWindowDocking;
    private final Action newQueryAction;
    private final Action openFileAction;
    private final Action saveAction;
    private final Action saveAsAction;
    private final Action saveAllAction;
    private final Action activityMonitorAction;
    private final Action executeQueryAction;
    private final Action cancelQueryAction;
    private final Action completeAction;
    /**
     * Query &gt; Execute Current Statement (Ctrl+Enter), Execute from Cursor (Alt+P), Count Rows, Evaluate Expression: runs of
     * the active query window, enabled like Execute.
     */
    private final List<Action> statementRunActions;
    /**
     * Query &gt; Previous / Next Statement, Copy Current Statement, Query Designer: enabled with a query window.
     */
    private final List<Action> statementEditActions;
    /**
     * Query &gt; Variables…: the active window's {@code @set} variables, not while it runs.
     */
    private final Action variablesAction;
    /**
     * Query &gt; Change Connection…, the first button of the SQL Editor tool bar and the document tab's
     * menu item: the one command that moves an open query window to another server ({@link SqlEditorPanel#changeConnection}).
     */
    private final Action changeConnectionAction;
    private final Action estimatedPlanAction;
    // Query > Load Execution Plan: a saved plan file in the active query window's plan tab
    private final Action loadPlanAction;
    /**
     * Query &gt; Include Actual Execution Plan and the SQL Editor tool bar's Actual Plan button: selected
     * ({@link Action#SELECTED_KEY}) while the active query window includes the actual plan.
     */
    private final Action actualPlanAction;
    /**
     * Query &gt; SQL Terminal (Ctrl+T, SSMS "Results to Text"): selected ({@link Action#SELECTED_KEY}) while the active
     * query window writes its runs to the Terminal tab.
     */
    private final Action terminalAction;
    /**
     * Query &gt; Debug…: debugs the routine of the active Modify window (enabled when the Query menu opens).
     */
    private final Action debugAction;
    /**
     * Query &gt; Trace Execution…: traces the SQL Server procedure of the active Modify window (enabled when the Query menu opens).
     */
    private final Action traceAction;
    /**
     * Query &gt; Run with Native Client…: runs the active query window's saved file with psql, mysql or sqlplus (enabled when
     * the Query menu opens).
     */
    private final Action nativeScriptAction;
    /**
     * Query &gt; Commit / Roll Back (each SQL Editor tool bar has copies, {@link #createSqlEditorToolBar}): enabled while the
     * active query window shows an open transaction that no statement is running in.
     */
    private final Action commitAction;
    private final Action rollbackAction;
    private final Action transactionLogAction;
    /**
     * Query &gt; Auto-Commit (the SQL Editor tool bars' commit mode buttons are copies): switches the active query window's session
     * between auto-commit and manual commit; selected ({@link Action#SELECTED_KEY}) in auto-commit mode, enabled while
     * the window is connected and nothing of it runs ({@link SqlEditorPanel#canSwitchCommitMode}).
     */
    private final Action commitModeAction;
    /**
     * Query &gt; Pin Results and the View menu's results layout, for the active query window.
     */
    private final Action pinResultsAction;
    private final Action resultsBesideAction;
    private final Action maximizeResultsAction;
    private final SqlOutlinePanel outlinePanel;
    /**
     * The Query menu actions that the SQL Editor tool bars show, in the set {@link #updateQueryActions(SqlEditorToolBar.QueryActions,
     * SqlEditorPanel)} updates: these for the active editor, each tool bar's copies for its own window.
     */
    private final SqlEditorToolBar.QueryActions queryActions;
    private final SqlEditorToolBar sqlEditorToolBar;
    private final TextCompareCommand textCompareCommand;
    private final EditMenu editMenu;
    /**
     * Saves the query windows periodically and on close, and offers them again at the next start.
     */
    private final QueryWindowRecovery recovery = new QueryWindowRecovery(this);
    private int queryCounter;
    /**
     * Folder of the last file dialog, for this run of the application.
     */
    @Nullable
    private Path lastDirectory;
    // View menu order; Object Explorer first
    private final List<ToolWindow> toolWindows;
    @Nullable
    private Rectangle normalBounds;
    private boolean layoutSaved;

    MainFrame(@NotNull String title, @NotNull String statusText) {
        super(title);
        setIconImages(ChromiteIcons.getWindowIcons());
        // The title stays the window's name for the taskbar and Alt+Tab, but the title bar does not paint it (user
        // decision 2026-11-07); dialogs keep their titles because this is set on the main window only
        getRootPane().putClientProperty(FlatClientProperties.TITLE_BAR_SHOW_TITLE, false);
        // The title bar embeds the menu bar and is higher than the one of dialogs (TitlePane.buttonSize, app change #56);
        // FlatLaf scales the value
        getRootPane().putClientProperty(FlatClientProperties.TITLE_BAR_HEIGHT, UIManager.getInt(UiSizes.MAIN_TITLE_BAR_HEIGHT));
        // Closing asks to save modified query windows first (requestExit)
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        // Files dropped where no component takes them (tool bars, the document tab row, the start page) open as File > Open
        setTransferHandler(new FileDropHandler());

        PropertiesPanel propertiesPanel = new PropertiesPanel(this, true);
        explorerPanel = new ObjectExplorerPanel(node -> {
            propertiesPanel.showNode(node);
            // Activity Monitor opens for the selected connection
            updateActivityMonitorAction();
        }, this);
        documentTabs = createDocumentTabs(this::updateDocumentCard, this::closeDocumentTab);
        documentTabMenu = new DocumentTabMenu(documentTabs, this);

        JSplitPane documentSplit = createSplitPane(JSplitPane.VERTICAL_SPLIT);
        // Islands: the document tabs and their editors are one card
        JPanel documentArea = new JPanel(new BorderLayout());
        // No open document: the document area shows the welcome content instead of the tabs (updateDocumentCard)
        documentCards.add(documentTabs, DOCUMENTS_CARD);
        documentArea.add(documentCards, BorderLayout.CENTER);
        documentSplit.setTopComponent(new IslandPanel(documentArea));
        // The center gets the active query window's tab row (activeEditorChanged); without one the Results card is hidden
        resultsArea.setOpaque(false);
        // Show on Right (app change #200): a query window on the right of the documents and their Results card. Without
        // it the right side is hidden and there is no divider, as for a hidden Results card (ToolWindow.SplitHost)
        documentsSplit.setResizeWeight(0.5);
        JPanel leftArea = new JPanel(new BorderLayout());
        leftArea.setOpaque(false);
        leftArea.add(documentSplit, BorderLayout.CENTER);
        leftStatusBar.setVisible(false);
        leftArea.add(leftStatusBar, BorderLayout.SOUTH);
        documentsSplit.setLeftComponent(leftArea);
        rightArea.setOpaque(false);
        rightArea.setVisible(false);
        // No preferred size of its own: the split's halves set the pane's width. Otherwise the document area's preferred
        // size grows by the pane's (its editor and results), and a tool window docked again while the area is split
        // (shown again, back from floating) took the room from its column: the docking library lays a new split out by
        // the preferred sizes before it applies the remembered proportion (app change #203 review)
        rightArea.setPreferredSize(new Dimension(0, 0));
        documentsSplit.setRightComponent(rightArea);
        documentsSplit.setDividerSize(0);
        // The document area (documents, results card and right pane) is the fixed center of the docking layout
        toolWindowDocking = new ToolWindowDocking(this, documentsSplit);
        // Windows: Alt released after a mouse gesture (Alt+drag, Alt+wheel) does not select the menu bar; removed when this closes
        AltMouseMenuGuard.install(this);
        // macOS: the character of an Option key press a shortcut handled (⌥P, ⌥X) is not typed into the SQL
        MacOptionKeyGuard.install(this);

        explorerWindow = new ToolWindow("objectExplorer", CoreMessages.main_object_explorer, //$NON-NLS-1$
            KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0));
        // Default layout: Object Explorer above Registered Servers in the left column (user decision 2026-11-06)
        toolWindowDocking.addToolWindow(explorerWindow, explorerPanel, true,
            ToolWindowDocking.Place.next("registeredServers", DockingRegion.NORTH, 0.6), //$NON-NLS-1$
            ToolWindowDocking.Place.edge(DockingRegion.WEST, DEFAULT_LEFT_SHARE));
        registeredServersPanel = new RegisteredServersPanel(new RegisteredServersPanel.Host() {
            @Override
            public void openQuery(@NotNull DBPDataSourceContainer dataSource) {
                MainFrame.this.openQuery(dataSource);
            }

            @Override
            public void showInObjectExplorer(@NotNull DBPDataSourceContainer dataSource) {
                MainFrame.this.showInObjectExplorer(dataSource, true);
            }
        });
        ToolWindow registeredServersWindow = new ToolWindow("registeredServers", CoreMessages.main_registered_servers, //$NON-NLS-1$
            UiKeys.command(KeyEvent.VK_G, InputEvent.ALT_DOWN_MASK));
        toolWindowDocking.addToolWindow(registeredServersWindow, registeredServersPanel, true,
            ToolWindowDocking.Place.next(explorerWindow.getId(), DockingRegion.SOUTH, 0.4),
            ToolWindowDocking.Place.edge(DockingRegion.WEST, DEFAULT_LEFT_SHARE));
        // Default layout of the right column (user decision 2026-11-08): Query Library above the Chromite Agent, both shown.
        // The other right-hand tool windows (Properties, Scripts, Outline, Database Tasks) are hidden and open as tabs of
        // the upper part: next to the Query Library, else Properties, else above the Agent, else a column of their own
        ToolWindowDocking.Place[] upperRightPlaces = {
            ToolWindowDocking.Place.next("queryLibrary", DockingRegion.CENTER, 0.5), //$NON-NLS-1$
            ToolWindowDocking.Place.next("properties", DockingRegion.CENTER, 0.5), //$NON-NLS-1$
            ToolWindowDocking.Place.next("aiAssistant", DockingRegion.NORTH, UPPER_RIGHT_SHARE), //$NON-NLS-1$
            ToolWindowDocking.Place.edge(DockingRegion.EAST, DEFAULT_RIGHT_SHARE)};
        ToolWindow propertiesWindow = new ToolWindow("properties", CoreMessages.main_properties, //$NON-NLS-1$
            KeyStroke.getKeyStroke(KeyEvent.VK_F4, 0));
        toolWindowDocking.addToolWindow(propertiesWindow, propertiesPanel, false, upperRightPlaces);
        // The query window's result tabs are their own header; the hide button sits next to the tabs. The results stay in the
        // query window (below the documents), so they are not dockable
        resultsWindow = new ToolWindow("results", CoreMessages.main_results, //$NON-NLS-1$
            UiKeys.command(KeyEvent.VK_R));
        // Shown only for the active query window, unless the user hid them there (user decision 2026-11-06, as in DataGrip)
        resultsSplit = new ToolWindow.SplitHost(resultsWindow, resultsArea, documentSplit, DEFAULT_RESULTS_HEIGHT, new ToolWindow.SplitHost.Context() {
            @Override
            public boolean isShown() {
                SqlEditorPanel editor = getTabEditor();
                return editor != null && editor.getClientProperty(RESULTS_HIDDEN_KEY) == null;
            }

            @Override
            public void setShown(boolean shown) {
                SqlEditorPanel editor = getTabEditor();
                if (editor != null) {
                    editor.putClientProperty(RESULTS_HIDDEN_KEY, shown ? null : Boolean.TRUE);
                }
            }
        });
        // The trailing component fills the rest of the tab row; keep the button at its right end. It moves to the active
        // query window's tab row (attachResults)
        resultTabsTrailing.setOpaque(false);
        resultTabsTrailing.add(resultsWindow.createHideButton());
        queryLibraryPanel = new QueryLibraryPanel(this);
        // Query Library at the top of the right column, shown (SSMS docks its Template Browser on the right). Placed before
        // the Agent, it makes the column in the default layout
        ToolWindow libraryWindow = new ToolWindow("queryLibrary", CoreMessages.main_query_library, //$NON-NLS-1$
            UiKeys.command(KeyEvent.VK_T, InputEvent.ALT_DOWN_MASK));
        toolWindowDocking.addToolWindow(libraryWindow, queryLibraryPanel, true, upperRightPlaces);
        queryLibraryPanel.setShowWindow(() -> libraryWindow.setShown(true));
        scriptsPanel = new ScriptsPanel(new ScriptsPanel.Host() {
            @NotNull
            @Override
            public Component getComponent() {
                return MainFrame.this;
            }

            @NotNull
            @Override
            public List<SqlEditorPanel> getQueryWindows() {
                return getEditors();
            }

            @Override
            public void openScript(@NotNull Path file) {
                openFile(file);
            }
        });
        // Scripts in the right column, like SSMS's Solution Explorer; hidden until opened (Ctrl+Alt+L, the Solution Explorer
        // shortcut)
        ToolWindow scriptsWindow = new ToolWindow("scripts", ScriptsMessages.scripts_title, //$NON-NLS-1$
            UiKeys.command(KeyEvent.VK_L, InputEvent.ALT_DOWN_MASK));
        toolWindowDocking.addToolWindow(scriptsWindow, scriptsPanel, false, upperRightPlaces);
        // The statements of the active query window, in the right column like the SWT Outline view; hidden until opened
        outlinePanel = new SqlOutlinePanel();
        ToolWindow outlineWindow = new ToolWindow("outline", CoreMessages.main_outline, //$NON-NLS-1$
            UiKeys.command(KeyEvent.VK_O, InputEvent.ALT_DOWN_MASK));
        toolWindowDocking.addToolWindow(outlineWindow, outlinePanel, false, upperRightPlaces);
        aiWindow =new ToolWindow("aiAssistant", AiMessages.ai_title, //$NON-NLS-1$
            UiKeys.command(KeyEvent.VK_I, InputEvent.ALT_DOWN_MASK));
        if (DBPCompanyPolicy.getAgentRefusal() != null) {
            aiWindow.turnOff(ModelMessages.company_policy_locked);
        }
        aiAssistantPanel = new AiAssistantPanel(new AiAssistantPanel.Host() {
            @Nullable
            @Override
            public SqlEditorPanel getActiveEditor() {
                return MainFrame.this.getActiveEditor();
            }

            @Override
            public void openSqlEditor(@Nullable DBPDataSourceContainer connection, @NotNull String sql, @Nullable String title) {
                SqlEditorPanel editor = openQueryEditor(connection, title == null || title.endsWith(".sql") ? title : title + ".sql"); //$NON-NLS-1$ //$NON-NLS-2$
                editor.setContent(SqlFileContent.newFile(sql), null);
            }

            @Override
            public void showAssistant() {
                aiWindow.setShown(true);
            }

            @Override
            public void openOptions(@NotNull String pageId) {
                OptionsDialog.open(MainFrame.this, pageId);
            }

            @Override
            public void openUndoScript(@NotNull AIToolRowChange.Outcome undoScript) {
                MainFrame.this.openUndoScript(undoScript);
            }
        });
        // Below the Query Library in the right column, shown; the chat gets the larger part of the height. Without the Query
        // Library it goes below the upper tool window that is shown instead (Properties), else it makes the column
        toolWindowDocking.addToolWindow(aiWindow, aiAssistantPanel, true,
            ToolWindowDocking.Place.next(libraryWindow.getId(), DockingRegion.SOUTH, 1 - UPPER_RIGHT_SHARE),
            ToolWindowDocking.Place.next(propertiesWindow.getId(), DockingRegion.SOUTH, 1 - UPPER_RIGHT_SHARE),
            ToolWindowDocking.Place.edge(DockingRegion.EAST, DEFAULT_RIGHT_SHARE));
        // Tool calls of the in-app chat and of the MCP server ask in this window; the editor tools open, read and edit its query windows
        AIAgentServices.setConfirmationHandler(new AiConfirmationDialog.Handler(() -> this, this::reportUndoScript));
        AIAgentServices.setEditorBridge(new AiQueryWindowBridge(this::getEditors, this::getActiveEditor, this::showQueryWindow, aiAssistantPanel));
        // Saved tasks (backups, restores, native script runs): a tab next to the Query Library, hidden until opened
        ToolWindow tasksWindow = new ToolWindow("databaseTasks", DatabaseTasksMessages.tasks_title, null); //$NON-NLS-1$
        databaseTasksPanel = new DatabaseTasksPanel();
        toolWindowDocking.addToolWindow(tasksWindow, databaseTasksPanel, false, upperRightPlaces);
        // Scheduled library queries and saved tasks run while this window is open (docs/chromite/task-scheduling.md)
        QueryHistoryRecorder.update();
        RunScheduler.getInstance().start();
        TaskScheduler.getInstance().start();
        // Every statement the query manager recorded: a wide table along the bottom edge, like SWT's bottom views; hidden until
        // opened. Statements open in a new query window and never run
        queryManagerPanel = new QueryManagerPanel(this::openRecordedText);
        ToolWindow queryManagerWindow = new ToolWindow("queryManager", QueryManagerMessages.qm_title, null); //$NON-NLS-1$
        toolWindowDocking.addToolWindow(queryManagerWindow, queryManagerPanel, false,
            ToolWindowDocking.Place.edge(DockingRegion.SOUTH, DEFAULT_QUERY_MANAGER_SHARE));
        toolWindows = List.of(explorerWindow, registeredServersWindow, propertiesWindow, libraryWindow, scriptsWindow, outlineWindow, tasksWindow,
            queryManagerWindow, aiWindow, resultsWindow);

        // The tool tips name the platform's key ({0}, UiKeys.formatDescription)
        newQueryAction = UiKeys.formatDescription(createAction(CoreMessages.main_new_query, CoreMessages.main_new_query_tip,
            UiKeys.command(KeyEvent.VK_N), this::newQuery));
        openFileAction = UiKeys.formatDescription(createAction(CoreMessages.main_open_file, CoreMessages.main_open_file_tip,
            UiKeys.command(KeyEvent.VK_O), this::openFile));
        saveAction = UiKeys.formatDescription(createAction(CoreMessages.common_save, CoreMessages.main_save_tip,
            UiKeys.command(KeyEvent.VK_S), () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    saveEditor(editor, false);
                } else if (getActiveDocument() instanceof TableDesignerPanel designer) {
                    designer.save();
                }
            }));
        saveAsAction = createAction(CoreMessages.main_save_as, CoreMessages.main_save_as_tip, null, () -> {
            SqlEditorPanel editor = getActiveEditor();
            if (editor != null) {
                saveEditor(editor, true);
            }
        });
        saveAllAction = UiKeys.formatDescription(createAction(ToolbarMessages.toolbar_save_all, ToolbarMessages.toolbar_save_all_tip,
            UiKeys.command(KeyEvent.VK_S, InputEvent.SHIFT_DOWN_MASK), this::saveAll));
        // A description only while disabled (the reason, updateActivityMonitorAction)
        activityMonitorAction = createAction(CoreMessages.main_activity_monitor, null, UiKeys.command(KeyEvent.VK_A, InputEvent.ALT_DOWN_MASK),
            () -> openActivityMonitor(ActivityMonitorPanel.PROCESSES_TAB));
        // Alt+X is DBeaver's Execute Script key, for users coming from it; F5 (SSMS) stays the key the menu and tool tips show
        executeQueryAction = createEditorAction(CoreMessages.main_execute, CoreMessages.main_execute_tip,
            KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), List.of(KeyStroke.getKeyStroke(KeyEvent.VK_X, InputEvent.ALT_DOWN_MASK)),
            SqlEditorPanel::execute);
        cancelQueryAction = createAction(CoreMessages.main_cancel_query, null,
            KeyStroke.getKeyStroke(KeyEvent.VK_PAUSE, InputEvent.ALT_DOWN_MASK), () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    editor.cancel();
                }
            });
        // Control+Space on macOS too (Cmd+Space is Spotlight), as in the JetBrains IDEs
        completeAction = createAction(CoreMessages.main_complete, CoreMessages.main_complete_tip,
            UiKeys.control(KeyEvent.VK_SPACE), () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    editor.complete();
                }
            });
        // Ctrl+Enter, Alt+P and Ctrl+Alt+' are the SWT editor's keys
        statementRunActions = List.of(
            createEditorAction(QueryCommandMessages.query_execute_statement, QueryCommandMessages.query_execute_statement_tip,
                UiKeys.command(KeyEvent.VK_ENTER),
                editor -> editor.execute(SqlQueryCommands.ExecuteMode.STATEMENT)),
            createEditorAction(QueryCommandMessages.query_execute_from_cursor, QueryCommandMessages.query_execute_from_cursor_tip,
                KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.ALT_DOWN_MASK),
                editor -> editor.execute(SqlQueryCommands.ExecuteMode.FROM_CURSOR)),
            createEditorAction(QueryCommandMessages.query_row_count, QueryCommandMessages.query_row_count_tip, null,
                editor -> editor.execute(SqlQueryCommands.ExecuteMode.ROW_COUNT)),
            createEditorAction(QueryCommandMessages.query_evaluate_expression, QueryCommandMessages.query_evaluate_expression_tip,
                UiKeys.command(KeyEvent.VK_QUOTE, InputEvent.ALT_DOWN_MASK),
                editor -> editor.execute(SqlQueryCommands.ExecuteMode.EXPRESSION)));
        // SWT used Alt+Up / Alt+Down, which the editor uses to move lines
        statementEditActions = List.of(
            createEditorAction(QueryCommandMessages.query_previous_statement, null,
                KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, InputEvent.ALT_DOWN_MASK), editor -> editor.selectStatement(false)),
            createEditorAction(QueryCommandMessages.query_next_statement, null,
                KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, InputEvent.ALT_DOWN_MASK), editor -> editor.selectStatement(true)),
            createEditorAction(QueryCommandMessages.query_copy_statement, null, null, SqlEditorPanel::copyCurrentStatement),
            createEditorAction(QueryDesignerMessages.qd_title, null, null, this::designStatement));
        variablesAction = createEditorAction(QueryCommandMessages.query_variables, QueryCommandMessages.query_variables_tip, null,
            SqlEditorPanel::showVariables);
        // No shortcut (Ctrl+9 stays Select Connection…): the tool tip names the command, as the button has no text
        changeConnectionAction = createEditorAction(EditorMessages.editor_sql_change_connection, EditorMessages.editor_sql_change_connection,
            null, SqlEditorPanel::changeConnection);
        estimatedPlanAction = createEditorAction(CoreMessages.main_estimated_plan,
            CoreMessages.main_estimated_plan_tip,
            UiKeys.command(KeyEvent.VK_L), SqlEditorPanel::explainEstimatedPlan);
        loadPlanAction = createEditorAction(PlanMessages.plan_load, PlanMessages.plan_load_tip, null, SqlEditorPanel::loadPlan);
        actualPlanAction = createAction(CoreMessages.main_actual_plan, CoreMessages.main_actual_plan_tip,
            UiKeys.command(KeyEvent.VK_M), () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    editor.setIncludeActualPlan(!editor.isIncludeActualPlan());
                }
                // The menu item shows the active window's state, each tool bar button its own window's (updateQueryActions)
                updateQueryActions();
            });
        // Menu items and toggle buttons write their state back to the action only if it has one
        actualPlanAction.putValue(Action.SELECTED_KEY, Boolean.FALSE);
        // Ctrl+T is SSMS's Results to Text, the nearest SSMS command to a console-style output
        terminalAction = createAction(TerminalMessages.terminal_action, TerminalMessages.terminal_action_tip,
            UiKeys.command(KeyEvent.VK_T), () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    // Turned off, the Terminal tab goes away and a result (or Messages) comes to the front
                    editor.setTerminalEnabled(!editor.isTerminalEnabled());
                    if (editor.isTerminalEnabled()) {
                        showTerminal(editor);
                    }
                }
                updateQueryActions();
            });
        terminalAction.putValue(Action.SELECTED_KEY, Boolean.FALSE);
        // The SWT shortcuts: Ctrl+Alt+Shift+K / R on Windows, Ctrl+4 / Ctrl+8 elsewhere (core plugin.xml key bindings), with
        // the command key: Cmd+4 / Cmd+8 on macOS
        boolean windows = RuntimeUtils.isWindows();
        int windowsModifiers = InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK;
        commitAction = createAction(CoreMessages.main_commit, CoreMessages.main_commit_tip,
            windows ? UiKeys.command(KeyEvent.VK_K, windowsModifiers) : UiKeys.command(KeyEvent.VK_4),
            () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    editor.endOpenTransaction(true);
                }
            });
        rollbackAction = createAction(CoreMessages.main_rollback, CoreMessages.main_rollback_tip,
            windows ? UiKeys.command(KeyEvent.VK_R, windowsModifiers) : UiKeys.command(KeyEvent.VK_8),
            () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    editor.endOpenTransaction(false);
                }
            });
        transactionLogAction = createAction(CoreMessages.main_transaction_log, CoreMessages.main_transaction_log_tip, null, () -> {
            SqlEditorPanel editor = getActiveEditor();
            if (editor != null) {
                editor.showTransactionLog();
            }
        });
        commitModeAction = createAction(LifecycleMessages.commit_mode_auto, null, null, () -> {
            SqlEditorPanel editor = getActiveEditor();
            if (editor != null) {
                editor.switchCommitMode();
            }
            // A check box item selects itself when clicked: show the window's actual mode again
            updateQueryActions();
        });
        commitModeAction.putValue(Action.SELECTED_KEY, Boolean.FALSE);
        // Ctrl+Shift+P pins the result tab (SWT key). Maximize Results is Ctrl+Shift+R, the pair of Ctrl+R (show or hide the
        // results); SWT's Ctrl+Shift+T reopens a closed tab, as in browsers (DocumentTabMenu)
        pinResultsAction = createAction(CoreMessages.main_pin_results, CoreMessages.main_pin_results_tip,
            UiKeys.command(KeyEvent.VK_P, InputEvent.SHIFT_DOWN_MASK), () -> {
                SqlEditorPanel editor = getActiveEditor();
                if (editor != null) {
                    editor.pinResults();
                }
            });
        resultsBesideAction = createAction(CoreMessages.main_results_beside, CoreMessages.main_results_beside_tip, null, () -> {
            resultsSplit.setBeside(!resultsSplit.isBeside(), true);
            updateQueryActions();
        });
        resultsBesideAction.putValue(Action.SELECTED_KEY, Boolean.FALSE);
        maximizeResultsAction = createAction(CoreMessages.main_maximize_results, CoreMessages.main_maximize_results_tip,
            UiKeys.command(KeyEvent.VK_R, InputEvent.SHIFT_DOWN_MASK), () -> {
                if (getTabEditor() == null) {
                    return;
                }
                boolean maximize = !resultsSplit.isMaximized();
                if (maximize) {
                    resultsWindow.setShown(true);
                }
                resultsSplit.setMaximized(maximize);
                updateQueryActions();
            });
        maximizeResultsAction.putValue(Action.SELECTED_KEY, Boolean.FALSE);
        debugAction = DebugCommands.createAction(this, () -> {
            SqlEditorPanel editor = getActiveEditor();
            return editor != null ? editor.getSourceObject() : null;
        }, this);
        traceAction = ExecutionTraceCommands.createAction(this, () -> {
            SqlEditorPanel editor = getActiveEditor();
            return editor != null ? editor.getSourceObject() : null;
        }, this);
        nativeScriptAction = createAction(BackupRestoreMessages.native_script_editor_menu, BackupRestoreMessages.native_script_editor_menu_tip, null, () -> {
            SqlEditorPanel editor = getActiveEditor();
            if (editor != null) {
                BackupRestoreCommands.runEditorScript(this, editor);
            }
        });
        textCompareCommand = new TextCompareCommand(this, this, documentTabs, this::getSeparateEditors);
        queryActions = new SqlEditorToolBar.QueryActions(changeConnectionAction, executeQueryAction, cancelQueryAction, estimatedPlanAction,
            actualPlanAction, commitAction, rollbackAction, commitModeAction);
        // A click on the main window's tool bar acts on the query window of the part worked in last (app change #208): its
        // window's activation may come after the click
        sqlEditorToolBar = createSqlEditorToolBar(() -> setActiveQueryPane(mainWindowPane));
        editMenu = new EditMenu(this::getActiveTextArea);
        documentTabs.addChangeListener(e -> activeEditorChanged());
        // A tab that opens while a separate query window is active (New Query or Open File there, a statement opened from
        // its results, Move to Main Window) is shown (app change #200)
        documentTabs.addContainerListener(new ContainerAdapter() {
            @Override
            public void componentAdded(ContainerEvent e) {
                // A document, not a part of the tab row the look and feel adds
                if (documentTabs.indexOfComponent(e.getChild()) >= 0) {
                    showDocumentTabs();
                }
            }
        });
        updateQueryActions();
        documentCards.add(new WelcomePanel(List.of(CoreMessages.main_welcome_hint, UiKeys.format(CoreMessages.main_welcome_next, newQueryAction)),
            List.of(newQueryAction, openFileAction, registeredServersWindow.getToggleAction())), WELCOME_CARD);
        updateDocumentCard();

        setJMenuBar(createMenuBar());

        JPanel content = new CanvasPanel(new BorderLayout());
        // Two tool bar rows as in SSMS: Standard, then SQL Editor (user decision 2026-11-07)
        JPanel toolBars = new JPanel(new BorderLayout());
        toolBars.setOpaque(false);
        // macOS: the Standard row is in the title bar, after the traffic-light buttons (app change #62)
        toolBars.add(MacOSUnifiedTitleBar.install(this, createToolBar(registeredServersWindow, explorerWindow, libraryWindow, propertiesWindow)),
            BorderLayout.NORTH);
        toolBars.add(sqlEditorToolBar.getComponent(), BorderLayout.SOUTH);
        content.add(toolBars, BorderLayout.NORTH);
        content.add(toolWindowDocking.getComponent(), BorderLayout.CENTER);
        statusBar = new StatusBar(statusText);
        content.add(statusBar, BorderLayout.SOUTH);
        UpdateUi.install(this, statusBar);
        setContentPane(content);
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            DBPDataSourceRegistry registry = project.getDataSourceRegistry();
            registry.addDataSourceListener(registryListener);
            listenedRegistries.add(registry);
        }

        restoreLayout();
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                rememberNormalBounds();
            }

            @Override
            public void componentMoved(ComponentEvent e) {
                rememberNormalBounds();
            }
        });
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                requestExit();
            }

            @Override
            public void windowActivated(WindowEvent e) {
                // The query window worked in last in this window is the active editor again: the selected tab's, or the
                // right pane's
                setActiveQueryPane(mainWindowPane);
            }

            @Override
            public void windowOpened(WindowEvent e) {
                // Split panes have their real size only after the window is shown and laid out
                SwingUtilities.invokeLater(() -> {
                    resultsSplit.applySize();
                    // Floating tool windows open after the main window, so they stay in front of it
                    toolWindowDocking.restoreFloatingWindows();
                    explorerPanel.focusTree();
                    // The query windows of the last session, once the window is there to show them
                    recovery.start();
                    UndoScripts.scheduleCleanup();
                    ProjectCredentialsStorage.showUnreadStorage();
                    UnreadSettingsNotice.show();
                    for (DBPDataSourceRegistry registry : listenedRegistries) {
                        if (registry instanceof DataSourceRegistry<?> files) {
                            files.showDamagedConnections();
                            files.askAboutMissingFile();
                        }
                    }
                });
            }
        });
        // Removed when this closes (dispose)
        Toolkit.getDefaultToolkit().addAWTEventListener(activationListener, AWTEvent.WINDOW_EVENT_MASK);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("permanentFocusOwner", focusListener); //$NON-NLS-1$
    }

    /**
     * Shows a non-modal notification in the lower right corner (used by {@link SwingPlatformUI#showNotification}).
     */
    void showNotification(@NotNull String title, @Nullable String message, @NotNull NotificationToast.Kind kind, @Nullable Runnable feedback) {
        NotificationToast.show(this, title, message, kind, feedback);
    }

    @Override
    public void dispose() {
        if (!layoutSaved && isDisplayable()) {
            layoutSaved = true;
            saveLayout();
            // While the query windows are still open (also when the application is stopped from outside, without questions)
            recovery.stop();
            // The windows of the query windows' results and the separate query windows close with the main window (their
            // questions were asked by requestExit)
            for (SqlEditorPanel editor : getEditors()) {
                editor.getResultsView().closeWindows();
            }
            for (QueryWindowFrame frame : List.copyOf(queryFrames)) {
                frame.dispose();
            }
            queryFrames.clear();
            activeQueryPane = null;
            Toolkit.getDefaultToolkit().removeAWTEventListener(activationListener);
            KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener("permanentFocusOwner", focusListener); //$NON-NLS-1$
            windowsInFront.clear();
            // Also closes the floating tool windows
            toolWindowDocking.dispose();
        }
        explorerPanel.dispose();
        registeredServersPanel.dispose();
        TaskScheduler.getInstance().stop();
        RunScheduler.getInstance().stop();
        queryLibraryPanel.dispose();
        queryManagerPanel.dispose();
        aiAssistantPanel.dispose();
        AIAgentServices.setConfirmationHandler(null);
        AIAgentServices.setEditorBridge(null);
        editMenu.dispose();
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof ToolDocument document) {
                document.dispose();
            }
        }
        for (DBPDataSourceRegistry registry : listenedRegistries) {
            registry.removeDataSourceListener(registryListener);
        }
        listenedRegistries.clear();
        super.dispose();
    }

    /**
     * Status bar text: the number of connections in all projects of the workspace.
     */
    @NotNull
    static String describeWorkspace(@NotNull DBPWorkspace workspace) {
        int connections = 0;
        for (DBPProject project : workspace.getProjects()) {
            connections += project.getDataSourceRegistry().getDataSources().size();
        }
        return NLS.bind(connections == 1 ? CoreMessages.main_status_connection : CoreMessages.main_status_connections, connections);
    }

    private void updateStatusText() {
        if (isDisplayable()) {
            statusBar.setText(describeWorkspace(DBWorkbench.getPlatform().getWorkspace()));
        }
    }

    @NotNull
    private static JSplitPane createSplitPane(int orientation) {
        JSplitPane splitPane = new LineSplitPane(orientation);
        splitPane.setContinuousLayout(true);
        splitPane.setBorder(BorderFactory.createEmptyBorder());
        return splitPane;
    }

    /**
     * An action on the active query window (Execute, the statement commands, the estimated plan); nothing happens without
     * one. Its shortcut acts only while the keyboard focus is in the query window ({@link #isShortcutFromOutside}); the
     * menu item and the tool bar button always act.
     */
    @NotNull
    private Action createEditorAction(
        @NotNull String name,
        @Nullable String description,
        @Nullable KeyStroke accelerator,
        @NotNull Consumer<SqlEditorPanel> task
    ) {
        return createEditorAction(name, description, accelerator, List.of(), task);
    }

    /**
     * An action on the active query window with more keys besides its accelerator. The accelerator is the key the menu
     * item and the tool tips show; a menu item has only one, so the other keys are bound in the root pane's
     * {@link JComponent#WHEN_IN_FOCUSED_WINDOW} map, the same window-wide level as the menu accelerator, to the same
     * action object: the same enabled state, and the same focus rule ({@link #isShortcutFromOutside}).
     */
    @NotNull
    private Action createEditorAction(
        @NotNull String name,
        @Nullable String description,
        @Nullable KeyStroke accelerator,
        @NotNull List<KeyStroke> otherKeys,
        @NotNull Consumer<SqlEditorPanel> task
    ) {
        List<KeyStroke> keys = new ArrayList<>(otherKeys);
        if (accelerator != null) {
            keys.add(accelerator);
        }
        Action action = createAction(name, description, accelerator, () -> {
            SqlEditorPanel editor = getActiveEditor();
            if (editor != null && !isShortcutFromOutside(editor, keys)) {
                task.accept(editor);
            }
        });
        for (KeyStroke key : otherKeys) {
            getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(key, action);
            getRootPane().getActionMap().put(action, action);
        }
        return action;
    }

    /**
     * Whether the action runs because one of its shortcuts was pressed while the keyboard focus is outside the query window.
     * Menu shortcuts work in the whole main window, so without this F5 or Ctrl+Enter typed in another text field (the
     * Chromite Agent input, which many chat inputs send with, Object Explorer's filter, the Query Library) would run the
     * active window's statements. The query window is its editor and its results (the result tabs show the active
     * window's results, plan and terminal). A shortcut is told from a menu or button click by the event being handled:
     * the key event of one of the action's key strokes. Choosing the item in the open menu with the keyboard is another
     * key (Enter).
     */
    private boolean isShortcutFromOutside(@NotNull SqlEditorPanel editor, @NotNull List<KeyStroke> keys) {
        if (!(EventQueue.getCurrentEvent() instanceof KeyEvent keyEvent) || !keys.contains(KeyStroke.getKeyStrokeForEvent(keyEvent))) {
            return false;
        }
        // The component the key went to: the focus owner when the key was pressed
        Component focus = keyEvent.getComponent() != null ? keyEvent.getComponent() : KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        // In a separate query window or the right pane its results are below its editor, not in the Results card (QueryWindowPane)
        return focus == null || !SwingUtilities.isDescendingFrom(focus, editor) && !SwingUtilities.isDescendingFrom(focus, resultsArea)
            && !SwingUtilities.isDescendingFrom(focus, editor.getResultsView().getComponent());
    }

    @NotNull
    private static Action createAction(@NotNull String name, @Nullable String description, @Nullable KeyStroke accelerator, @NotNull Runnable task) {
        Action action = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.run();
            }
        };
        action.putValue(Action.SHORT_DESCRIPTION, description);
        action.putValue(Action.ACCELERATOR_KEY, accelerator);
        return action;
    }

    /**
     * SSMS standard tool bar: [New Query (icon and text)] [New Connection] | [Open File] [Save] [Save All] | [Undo] [Redo] |
     * [Activity Monitor] | [Registered Servers] [Object Explorer] [Query Library] [Properties] | [Find] |
     * [Chromite Agent (icon and text)]; the other buttons are icons with tool tips that name the menu shortcut
     * (size.toolbar.main 32 = 24px buttons + 4px above and below; 28 = 22 + 3 in compact mode).
     */
    @NotNull
    private JComponent createToolBar(
        @NotNull ToolWindow registeredServersWindow,
        @NotNull ToolWindow explorerWindow,
        @NotNull ToolWindow libraryWindow,
        @NotNull ToolWindow propertiesWindow
    ) {
        JToolBar toolBar = new OverflowToolBar();
        // On the Islands canvas (MainToolbar.background = main-window-bg)
        toolBar.setOpaque(false);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.MAIN_TOOL_BAR_PADDING));
        toolBar.add(UiIcons.createToolButton(newQueryAction, "new-query")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(explorerPanel.getNewConnectionAction(), "new-connection")); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(openFileAction, "open")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(saveAction, "save")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(saveAllAction, "save-all")); //$NON-NLS-1$
        toolBar.addSeparator();
        // Edit menu actions: they act on the focused component, which keeps the focus (tool bar buttons don't take it)
        toolBar.add(UiIcons.createActionButton(editMenu.getUndoAction(), "undo")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(editMenu.getRedoAction(), "redo")); //$NON-NLS-1$
        toolBar.addSeparator();
        JButton activityMonitorButton = UiIcons.createActionButton(activityMonitorAction, "activity-monitor"); //$NON-NLS-1$
        // While disabled the tool tip says why (the action's description)
        activityMonitorButton.putClientProperty(UiIcons.DESCRIPTION_TIP, Boolean.TRUE);
        toolBar.add(activityMonitorButton);
        toolBar.addSeparator();
        toolBar.add(createToolWindowButton(registeredServersWindow, "registered-servers")); //$NON-NLS-1$
        toolBar.add(createToolWindowButton(explorerWindow, "object-explorer")); //$NON-NLS-1$
        toolBar.add(createToolWindowButton(libraryWindow, "library")); //$NON-NLS-1$
        toolBar.add(createToolWindowButton(propertiesWindow, "properties")); //$NON-NLS-1$
        toolBar.addSeparator();
        toolBar.add(UiIcons.createActionButton(editMenu.getFindAction(), "search")); //$NON-NLS-1$
        // Chromite Agent as the last button of the group, right after Find, with icon and name (user decision 2026-11-11:
        // "rightmost" is the last button, not the window's right edge); in a narrow window it overflows like the others
        toolBar.addSeparator();
        JToggleButton agentButton = createToolWindowButton(aiWindow, "ai-assistant"); //$NON-NLS-1$
        agentButton.setHideActionText(false);
        UiIcons.useToolButtonMargin(agentButton);
        toolBar.add(agentButton);
        return toolBar;
    }

    /**
     * Toggle button of a tool window: pressed while the window is shown, like its View menu item (same action). The tool tip
     * is the window's title, the View menu item's name, with its shortcut ("Object Explorer (F8)"), and the title is its
     * accessible name.
     */
    @NotNull
    private static JToggleButton createToolWindowButton(@NotNull ToolWindow toolWindow, @NotNull String iconId) {
        JToggleButton button = UiIcons.createActionToggleButton(toolWindow.getToggleAction());
        button.setHideActionText(true);
        button.setIcon(UiIcons.get(iconId));
        if (!toolWindow.isOff()) {
            button.setToolTipText(UiIcons.withShortcut(toolWindow.getTitle(), (KeyStroke) toolWindow.getToggleAction().getValue(Action.ACCELERATOR_KEY)));
        }
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        button.putClientProperty(FlatClientProperties.STYLE, "arc: 6"); //$NON-NLS-1$
        button.setFocusable(false);
        return button;
    }

    //////////////////////////////////////////////////////////
    // Query editors

    /**
     * File &gt; New Query, the tool bar and Ctrl+N (app change #172): the connection of the active document tab, and for a
     * query window also its default database/schema as its picker shows it; else the connection selected in Object
     * Explorer. The active window is only read: its names reach the new window through the path of a restored window
     * ({@link SqlEditorPanel#setRestoredDefaults}), which sets them on the new window's own session when that opens and
     * never on a session it shares with other windows.
     */
    private void newQuery() {
        SqlEditorPanel activeEditor = getActiveEditor();
        if (activeEditor != null && activeEditor.getDataSourceContainer() != null) {
            SqlEditorPanel.DefaultObjectNames defaults = activeEditor.getDefaultObjectNames();
            SqlEditorPanel editor = openQueryEditor(activeEditor.getDataSourceContainer(), null);
            if (defaults != null) {
                editor.setRestoredDefaults(defaults);
            }
            return;
        }
        DBPDataSourceContainer dataSource = getDocumentConnection(getActiveDocument());
        if (dataSource == null) {
            dataSource = explorerPanel.getSelectedDataSource();
        }
        if (dataSource == null) {
            JOptionPane.showMessageDialog(this, CoreMessages.common_select_connection_first,
                CoreMessages.main_new_query, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        openQuery(dataSource);
    }

    /**
     * The connection of a document tab that is not a query window, from the accessors the tab kinds have already: a DDL tab,
     * a designed table, a diagram's root, a details document's node, an Activity Monitor. Null for other kinds (a tab of
     * no connection, or of several: compare, search, Agent jobs).
     */
    @Nullable
    private static DBPDataSourceContainer getDocumentConnection(@Nullable Component document) {
        DBSObject object = null;
        if (document instanceof DdlViewerPanel viewer) {
            return viewer.getDataSourceContainer();
        } else if (document instanceof ObjectDetailsPanel details) {
            return details.getNode().getDataSourceContainer();
        } else if (document instanceof ActivityMonitorPanel monitor) {
            return monitor.getContainer();
        } else if (document instanceof TableDesignerPanel designer) {
            object = designer.getSession().getTable();
        } else if (document instanceof ErdDiagramPanel diagram) {
            object = diagram.getRoot();
        }
        return object != null && object.getDataSource() != null ? object.getDataSource().getContainer() : null;
    }

    /**
     * An empty query window in the connection's default database (New Query of a connection, Registered Servers).
     */
    private void openQuery(@NotNull DBPDataSourceContainer dataSource) {
        openQueryEditor(dataSource, null);
    }

    @Override
    public void openQuery(@NotNull DBPDataSourceContainer dataSource, @Nullable DBSObject location) {
        runWhereObjectIs(openQueryEditor(dataSource, null), location);
    }

    @Override
    public void openScript(@NotNull DBPDataSourceContainer dataSource, @NotNull String script, long maxRows, boolean execute) {
        openScript(dataSource, null, script, maxRows, execute);
    }

    @Override
    public void openScript(@NotNull DBPDataSourceContainer dataSource, @Nullable DBSObject location, @NotNull String script, long maxRows,
                           boolean execute) {
        SqlEditorPanel editor = openQueryEditor(dataSource, null);
        // Before the run below opens the window's session
        runWhereObjectIs(editor, location);
        editor.setContent(SqlFileContent.newFile(script), null);
        editor.setMaxRows(maxRows);
        if (execute) {
            editor.execute();
        }
    }

    /**
     * A window opened from an object runs in the object's database and schema. The names reach the window by the path of
     * New Query and of a window restored after a restart ({@link SqlEditorPanel#setRestoredDefaults}): its own session gets
     * them when it opens, the first job of the window (a run included) waits for that, and no other session changes. A
     * window that shares the connection's main session does not move it: that would move every window that shares it, and
     * on PostgreSQL (another database is another server session) without a sign in those windows, whose picker shows only
     * the schema. On PostgreSQL such a window shares the main session of the object's database instead
     * ({@code QueryWindowContext.shareInstance}); elsewhere it stays where the main session is and shows that.
     */
    private static void runWhereObjectIs(@NotNull SqlEditorPanel editor, @Nullable DBSObject location) {
        SqlEditorPanel.DefaultObjectNames names = getObjectPlace(location);
        if (names != null) {
            editor.setRestoredDefaults(names);
        }
    }

    /**
     * The catalog and schema names of an object (itself or its parents), or null when it is in neither.
     */
    @Nullable
    private static SqlEditorPanel.DefaultObjectNames getObjectPlace(@Nullable DBSObject location) {
        if (location == null) {
            return null;
        }
        DBSCatalog catalog = location instanceof DBSCatalog self ? self : DBUtils.getParentOfType(DBSCatalog.class, location);
        DBSSchema schema = location instanceof DBSSchema self ? self : DBUtils.getParentOfType(DBSSchema.class, location);
        return catalog == null && schema == null ? null
            : new SqlEditorPanel.DefaultObjectNames(catalog != null ? catalog.getName() : null, schema != null ? schema.getName() : null);
    }

    @Override
    public void openScriptIn(@NotNull DBPDataSourceContainer dataSource, @Nullable SqlEditorPanel.DefaultObjectNames names,
                             @NotNull String script) {
        SqlEditorPanel editor = openQueryEditor(dataSource, null);
        if (names != null) {
            editor.setRestoredDefaults(names);
        }
        editor.setContent(SqlFileContent.newFile(script), null);
    }

    @Override
    public void openCallScript(@NotNull DBPDataSourceContainer dataSource, @NotNull DBSObject routine, @NotNull String script, boolean execute) {
        SqlEditorPanel editor = openQueryEditor(dataSource, null);
        SqlEditorPanel.DefaultObjectNames names = getObjectPlace(routine);
        if (names != null) {
            // Before the run below opens the window's session
            editor.setRestoredDefaults(names);
            editor.setRunDefaults(names);
        }
        editor.setContent(SqlFileContent.newFile(script), null);
        if (execute) {
            editor.execute();
        }
    }

    @Override
    public void openPlacedScript(@NotNull DBPDataSourceContainer dataSource, @NotNull DBSObject location, @NotNull String script) {
        SqlEditorPanel editor = openQueryEditor(dataSource, null);
        runWhereScriptGoes(editor, location);
        editor.setContent(SqlFileContent.newFile(script), null);
    }

    /**
     * A window whose script moves its session to the object's database/schema (an object's ALTER script, a new object's
     * template, Schema Compare's script, a SQL Server object's CREATE text: SQL Server and MySQL {@code USE}, Oracle
     * {@code ALTER SESSION SET CURRENT_SCHEMA})
     * opens there as {@link #runWhereObjectIs}, and every run of it happens there ({@link SqlEditorPanel#setScriptPlace}):
     * a window that shares the connection's main session runs in a session of its own there instead of moving that session
     * with the script, which a failed statement would leave there before the script's switch back.
     */
    private static void runWhereScriptGoes(@NotNull SqlEditorPanel editor, @Nullable DBSObject location) {
        SqlEditorPanel.DefaultObjectNames names = getObjectPlace(location);
        if (names != null) {
            editor.setRestoredDefaults(names);
            editor.setScriptPlace(names);
        }
    }

    @Override
    public void openMovingScript(@NotNull DBPDataSourceContainer dataSource, @Nullable DBSObject location, @NotNull String script) {
        SqlEditorPanel editor = openQueryEditor(dataSource, null);
        runWhereScriptGoes(editor, location);
        editor.setScriptLeavesPlace();
        editor.setContent(SqlFileContent.newFile(script), null);
    }

    @Override
    public void openSourceScript(@NotNull DBPDataSourceContainer dataSource, @Nullable DBSObject location, @NotNull SqlFileContent script,
                                 @NotNull DBNDatabaseNode refreshNode, @Nullable SqlEditorPanel.SourcePosition position) {
        SqlEditorPanel editor = openQueryEditor(dataSource, null);
        runWhereScriptGoes(editor, location);
        editor.setContent(script, null);
        editor.setExecutionFinishedListener(() -> SourceScripts.refreshAfterRun(refreshNode));
        // Modify: Query > Debug… and Trace Execution… use the routine of the window (a New window's node is its folder: neither applies)
        editor.setSourceObject(refreshNode.getObject());
        if (position != null) {
            // After the new tab is laid out, so the text scrolls to the place
            SwingUtilities.invokeLater(() -> editor.showSourcePosition(position));
        }
    }

    @Override
    public void showDdl(@Nullable DBPDataSourceContainer dataSource, @NotNull String objectName, @NotNull String ddl,
                        @Nullable DdlViewerPanel.Formats formats) {
        DdlViewerPanel viewer = new DdlViewerPanel(dataSource, objectName, ddl, formats);
        viewer.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        documentTabs.addTab(viewer.getTitle(), UiIcons.get("file-sql"), viewer); //$NON-NLS-1$
        int index = documentTabs.indexOfComponent(viewer);
        documentTabs.setToolTipTextAt(index, viewer.getTitle());
        documentTabs.setSelectedIndex(index);
    }

    @Override
    public void openActivityMonitor(@NotNull DBPDataSourceContainer dataSource, int tab) {
        openActivityMonitor(dataSource, tab, monitor -> { });
    }

    /**
     * @param prepare called before the tab is shown and, if it has not been read yet, read
     */
    private void openActivityMonitor(
        @NotNull DBPDataSourceContainer dataSource,
        int tab,
        @NotNull Consumer<ActivityMonitorPanel> prepare
    ) {
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof ActivityMonitorPanel monitor && monitor.getContainer() == dataSource) {
                prepare.accept(monitor);
                showDocumentTab(i);
                monitor.showTab(tab);
                return;
            }
        }
        ActivityMonitorPanel monitor = new ActivityMonitorPanel(dataSource, this);
        prepare.accept(monitor);
        addToolDocument(monitor);
        monitor.showTab(tab);
    }

    /**
     * Opens the Locks tab of the Activity Monitor with the locks of now, also when an open one has read them before.
     */
    void showCurrentLocks(@NotNull DBPDataSourceContainer dataSource) {
        openActivityMonitor(dataSource, ActivityMonitorPanel.LOCKS_TAB, ActivityMonitorPanel::expireLocks);
    }

    /**
     * Opens the Processes tab of the Activity Monitor with the sessions of now, the idle ones too.
     */
    void showCurrentProcesses(@NotNull DBPDataSourceContainer dataSource) {
        openActivityMonitor(dataSource, ActivityMonitorPanel.PROCESSES_TAB, ActivityMonitorPanel::expireProcesses);
    }

    /**
     * Opens the Disk Usage tab of the Activity Monitor with the sizes of now.
     */
    void showCurrentDiskUsage(@NotNull DBPDataSourceContainer dataSource) {
        openActivityMonitor(dataSource, ActivityMonitorPanel.DISK_USAGE_TAB, ActivityMonitorPanel::expireDiskUsage);
    }

    @Override
    public void openObjectSearch(@Nullable DBNNode selectedNode) {
        addToolDocument(new ObjectSearchPanel(selectedNode, node -> {
            // Object Explorer is the first tool window
            toolWindows.get(0).setShown(true);
            explorerPanel.revealNode(node);
        }));
    }

    @Override
    public void viewDiagram(@NotNull DBSObject root) {
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof ErdDiagramPanel diagram && diagram.getRoot() == root) {
                showDocumentTab(i);
                return;
            }
        }
        addToolDocument(new ErdDiagramPanel(root, this, node -> {
            // Object Explorer is the first tool window
            toolWindows.get(0).setShown(true);
            explorerPanel.revealNode(node);
        }));
    }

    @Override
    public void designQuery(@NotNull List<DBSEntity> tables) {
        addToolDocument(new QueryDesignerPanel(tables, this));
    }

    @Override
    public void designStatement(@NotNull QueryDesignerStatement statement, @NotNull QueryDesignerModel model) {
        addToolDocument(new QueryDesignerPanel(statement, model, this));
    }

    /**
     * Query &gt; Query Designer and the editor's context menu.
     */
    private void designStatement(@NotNull SqlEditorPanel editor) {
        QueryDesignerStatement.open(editor, this, this::showQueryWindow);
    }

    @NotNull
    @Override
    public ToolDocument openToolDocument(@NotNull String key, @NotNull Supplier<ToolDocument> factory) {
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof ToolDocument document
                && key.equals(((JComponent) document).getClientProperty(TOOL_DOCUMENT_KEY))) {
                showDocumentTab(i);
                return document;
            }
        }
        ToolDocument document = factory.get();
        ((JComponent) document).putClientProperty(TOOL_DOCUMENT_KEY, key);
        addToolDocument(document);
        return document;
    }

    @Override
    public void openObjectDetails(@NotNull DBNDatabaseNode node) {
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof ObjectDetailsPanel details && details.getNode() == node) {
                showDocumentTab(i);
                return;
            }
        }
        addToolDocument(new ObjectDetailsPanel(node, target -> {
            // Object Explorer is the first tool window
            toolWindows.get(0).setShown(true);
            explorerPanel.revealNode(target);
        }, this, explorerPanel));
    }

    @Override
    public void connectionDefaultsChanged(@NotNull DBPDataSourceContainer dataSource) {
        // The query windows of the connection read their database picker again (those sharing the main session changed)
        connectionUpdated(dataSource);
    }

    @Override
    public void openScriptFile(@NotNull Path file) {
        openFile(file);
    }

    @Override
    public void openFileAt(@NotNull Path file, int line, int column) {
        Path path = file.toAbsolutePath().normalize();
        openFile(path);
        for (SqlEditorPanel editor : getEditors()) {
            if (path.equals(editor.getFile())) {
                editor.showLine(line, column);
                return;
            }
        }
    }

    /**
     * Tells Object Explorer which object and connection the active document is about (Link with Editor): a query window's
     * routine (Modify) or default database/schema, a designed table, a diagram's root, a details document's node, an
     * Activity Monitor's connection.
     */
    private void linkExplorerToDocument() {
        Component document = getActiveDocument();
        DBSObject object = null;
        DBPDataSourceContainer container = null;
        if (document instanceof SqlEditorPanel editor) {
            container = editor.getDataSourceContainer();
            object = editor.getSourceObject();
            if (object == null && editor.getSchemaCombo().getSelectedItem() instanceof DBSObject schema) {
                object = schema;
            }
        } else if (document instanceof TableDesignerPanel designer) {
            object = designer.getSession().getTable();
        } else if (document instanceof ErdDiagramPanel diagram) {
            object = diagram.getRoot();
        } else if (document instanceof ObjectDetailsPanel details) {
            object = details.getNode().getObject();
            container = details.getNode().getDataSourceContainer();
        } else if (document instanceof ActivityMonitorPanel monitor) {
            container = monitor.getContainer();
        }
        if (container == null && object != null && object.getDataSource() != null) {
            container = object.getDataSource().getContainer();
        }
        explorerPanel.activeDocumentChanged(object, container);
    }

    /**
     * Query &gt; Select Connection… (Ctrl+9, SWT): chooses the server of an active query window that has none, from a
     * filtered list. On a window with a server it changes nothing and says that Change Connection… does (app changes #69,
     * #73): a key combination alone does not move a window to another server.
     */
    private void selectActiveConnection() {
        SqlEditorPanel editor = getActiveEditor();
        if (editor == null) {
            JOptionPane.showMessageDialog(this, ObjectExplorerMessages.oe_choose_no_editor, ObjectExplorerMessages.oe_select_connection,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        editor.chooseServer();
    }

    /**
     * Query &gt; Select Database/Schema… (Ctrl+0, SWT): chooses the active query window's default database or schema from
     * the window's own picker list; the picker then changes it (the same transaction question as choosing it there).
     */
    private void selectActiveSchema() {
        SqlEditorPanel editor = getActiveEditor();
        if (editor == null) {
            JOptionPane.showMessageDialog(this, ObjectExplorerMessages.oe_choose_no_editor, ObjectExplorerMessages.oe_select_schema,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JComboBox<Object> combo = editor.getSchemaCombo();
        List<DBSObject> objects = new ArrayList<>();
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (combo.getItemAt(i) instanceof DBSObject object) {
                objects.add(object);
            }
        }
        if (!combo.isEnabled() || objects.isEmpty()) {
            JOptionPane.showMessageDialog(this, ObjectExplorerMessages.oe_choose_schema_unavailable, ObjectExplorerMessages.oe_select_schema,
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        DBSObject current = combo.getSelectedItem() instanceof DBSObject selected ? selected : null;
        DBSObject chosen = ObjectChooserDialog.choose(this, ObjectExplorerMessages.oe_select_schema, objects, current,
            DBSObject::getName, object -> {
                DBNDatabaseNode node = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(object);
                return node != null ? NodeIcons.getNodeIcon(node, false) : null;
            });
        if (chosen != null && chosen != current) {
            combo.setSelectedItem(chosen);
        }
    }

    private void addToolDocument(@NotNull ToolDocument document) {
        JComponent component = (JComponent) document;
        component.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        documentTabs.addTab(document.getTitle(), document.getIcon(), component);
        int index = documentTabs.indexOfComponent(component);
        documentTabs.setToolTipTextAt(index, document.getToolTip());
        documentTabs.setSelectedIndex(index);
        component.addPropertyChangeListener(ToolDocument.TAB_PROPERTY, e -> updateToolDocumentTab(document));
    }

    /**
     * Reads a tool document's title, tool tip and icon again (it changed them, {@link ToolDocument#TAB_PROPERTY}); a pinned
     * tab keeps its pin.
     */
    private void updateToolDocumentTab(@NotNull ToolDocument document) {
        Component component = (Component) document;
        int index = documentTabs.indexOfComponent(component);
        if (index >= 0) {
            documentTabs.setTitleAt(index, document.getTitle());
            documentTabs.setToolTipTextAt(index, document.getToolTip());
            documentTabs.setIconAt(index, DocumentTabMenu.getTabIcon(component, document.getIcon()));
        }
    }

    /**
     * An open document asked for again (the same object's details, diagram, designer, monitor or tool document; a query
     * window's tab, {@link #showQueryWindow}) or one that Save All or the exit asks about: its tab, selected and shown as a
     * new tab is ({@link #showDocumentTabs}). Selecting the tab alone happens behind a separate query window that is in
     * front, or in a minimized main window (app changes 247, 253).
     */
    private void showDocumentTab(int index) {
        documentTabs.setSelectedIndex(index);
        showDocumentTabs();
    }

    /**
     * Shows the document tabs after a tab opened or was selected for a command: while a separate query window is active,
     * the main window comes to the front (restored if minimized); while the right pane is active, the tabs become the
     * part worked in (app change #200). While the tabs are active already nothing moves, so the focus stays where the
     * command left it.
     */
    private void showDocumentTabs() {
        if (activeQueryPane == null) {
            return;
        }
        if (activeQueryPane == rightPane) {
            SwingUtilities.invokeLater(() -> activateMainWindowPane(null, true));
        } else {
            SwingUtilities.invokeLater(this::toFront);
        }
    }

    /**
     * Tools menu and the tool bar: the Activity Monitor of the connection selected in Object Explorer (or of the active editor).
     */
    private void openActivityMonitor(int tab) {
        DBPDataSourceContainer dataSource = explorerPanel.getSelectedDataSource();
        if (dataSource == null) {
            SqlEditorPanel activeEditor = getActiveEditor();
            dataSource = activeEditor != null ? activeEditor.getDataSourceContainer() : null;
        }
        if (dataSource == null) {
            JOptionPane.showMessageDialog(this, CoreMessages.common_select_connection_first,
                CoreMessages.main_activity_monitor, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        openActivityMonitor(dataSource, tab);
    }

    @Override
    public void designTable(@NotNull DBSEntity table) {
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof TableDesignerPanel designer && designer.getSession().getTable() == table) {
                showDocumentTab(i);
                return;
            }
        }
        addDesigner(TableDesignerPanel.open(this, table));
    }

    @Override
    public void newTable(@NotNull DBNDatabaseFolder folder) {
        addDesigner(TableDesignerPanel.createTable(this, folder));
    }

    private void addDesigner(@Nullable TableDesignerPanel designer) {
        if (designer == null) {
            return;
        }
        designer.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        documentTabs.addTab(designer.getTitle(), designer.getIcon(), designer);
        int index = documentTabs.indexOfComponent(designer);
        documentTabs.setToolTipTextAt(index, designer.getToolTip());
        documentTabs.setSelectedIndex(index);
    }

    @Override
    public void designerChanged(@NotNull TableDesignerPanel designer) {
        int index = documentTabs.indexOfComponent(designer);
        if (index >= 0) {
            documentTabs.setTitleAt(index, designer.getTitle());
            documentTabs.setToolTipTextAt(index, designer.getToolTip());
            documentTabs.setIconAt(index, DocumentTabMenu.getTabIcon(designer, designer.getIcon()));
        }
        // Modified or saved: Save All
        saveAllAction.setEnabled(hasModifiedDocuments());
    }

    /**
     * Adds a query window tab.
     *
     * @param dataSource connection of the window, or null (chosen once later, {@link SqlEditorPanel#chooseServer})
     * @param fileName   name of the window, or null for the next {@code SQLQueryN.sql}; a given {@code SQLQueryN.sql} (a restored
     *                   window) moves the counter past N
     */
    @NotNull
    private SqlEditorPanel openQueryEditor(@Nullable DBPDataSourceContainer dataSource, @Nullable String fileName) {
        if (fileName == null) {
            queryCounter++;
            fileName = QUERY_NAME_PREFIX + queryCounter + QUERY_NAME_SUFFIX;
        } else if (fileName.startsWith(QUERY_NAME_PREFIX) && fileName.endsWith(QUERY_NAME_SUFFIX)) {
            // A window restored after a restart keeps its SQLQueryN name: the next new window does not take it again
            int number = CommonUtils.toInt(fileName.substring(QUERY_NAME_PREFIX.length(), fileName.length() - QUERY_NAME_SUFFIX.length()), 0);
            queryCounter = Math.max(queryCounter, number);
        }
        SqlEditorPanel editor = new SqlEditorPanel(dataSource, fileName, this);
        JPopupMenu editorMenu = editor.getTextArea().getPopupMenu();
        editorMenu.addSeparator();
        editorMenu.add(createAction(QueryDesignerMessages.qd_title, null, null, () -> designStatement(editor)));
        aiAssistantPanel.installEditorActions(editor);
        // Link with Editor follows the window's default database/schema (chosen, or read again into a new picker model)
        editor.getSchemaCombo().addItemListener(e -> {
            if (e.getStateChange() == ItemEvent.SELECTED && editor == getActiveEditor()) {
                linkExplorerToDocument();
            }
        });
        editor.getSchemaCombo().addPropertyChangeListener("model", e -> { //$NON-NLS-1$
            if (editor == getActiveEditor()) {
                linkExplorerToDocument();
            }
        });
        addQueryTab(editor, documentTabs.getTabCount());
        SwingUtilities.invokeLater(editor::focusEditor);
        return editor;
    }

    /**
     * Closes a document tab after its own questions: the close button, a middle click and the document tab menu.
     *
     * @return false if the user canceled
     */
    private boolean closeDocumentTab(int index) {
        Component component = documentTabs.getComponentAt(index);
        if (component instanceof SqlEditorPanel editor) {
            return closeQueryWindow(editor);
        } else if (component instanceof DdlViewerPanel) {
            documentTabs.removeTabAt(index);
        } else if (component instanceof ToolDocument document) {
            if (!document.confirmClose()) {
                return false;
            }
            document.dispose();
            // By component: the question may have run events that moved the tab
            documentTabs.remove(component);
        } else if (component instanceof TableDesignerPanel designer) {
            documentTabs.setSelectedComponent(designer);
            if (!designer.confirmClose()) {
                return false;
            }
            designer.dispose();
            documentTabs.remove(designer);
        }
        return true;
    }

    @Override
    public boolean closeDocument(@NotNull Component document) {
        int index = documentTabs.indexOfComponent(document);
        return index < 0 || closeDocumentTab(index);
    }

    /**
     * Closes a query window, in a tab, in a window of its own or on the right, after its questions (result changes,
     * unsaved text, open transaction of its own session); one path for the tab's close button, the tab menu and the
     * separate window's close. Closing the right pane's query window ends the split.
     *
     * @return false if the user canceled (the window stays)
     */
    @Override
    public boolean closeQueryWindow(@NotNull SqlEditorPanel editor) {
        if (!confirmClose(editor)) {
            return false;
        }
        // After the questions: the text that was not saved can come back with Reopen Closed Tab
        documentTabMenu.queryWindowClosing(editor);
        editor.dispose();
        QueryWindowFrame frame = getQueryFrame(editor);
        if (frame != null) {
            removeQueryFrame(frame);
        } else if (isOnRight(editor)) {
            removeRightPane();
        } else {
            documentTabs.remove(editor);
        }
        return true;
    }

    /**
     * Document tab menu "Move to New Window" and a query window's tab dropped off the tab strip (app change #173), also
     * from the right pane's tab menu (app change #200): the query window, the same object with its session, run, results
     * and text, goes into a window of its own. Nothing connects and no statement is sent; a pinned tab is unpinned (the
     * window comes back as the last unpinned tab).
     *
     * @param drop screen point where the tab was dropped, or null (cascaded from the main window)
     */
    @Override
    public void moveToNewWindow(@NotNull SqlEditorPanel editor, @Nullable Point drop) {
        boolean onRight = isOnRight(editor);
        if (!onRight && documentTabs.indexOfComponent(editor) < 0) {
            return;
        }
        // The window keeps the size the query window has here (app change #174): the tabs' editor area, the same for every
        // tab, and the Results card if it is below the documents; on the right the pane's editor and results. Measured
        // before the query window leaves, which hides the card when no query window is left; a minimized main window
        // gives none
        Dimension editorSize = null;
        Dimension resultsSize = null;
        if ((getExtendedState() & ICONIFIED) == 0) {
            if (onRight) {
                editorSize = editor.getSize();
                resultsSize = editor.getResultsView().getComponent().getSize();
            } else {
                editorSize = documentTabs.getSelectedComponent().getSize();
                resultsSize = resultsSplit.isShown() && !resultsSplit.isBeside() ? resultsArea.getSize() : null;
            }
        }
        if (onRight) {
            removeRightPane();
        } else {
            documentTabMenu.setPinned(editor, false);
            // The main window's Results card, status bar and tool bar let it go as another tab becomes the selected one
            movingQueryWindow = true;
            try {
                documentTabs.remove(editor);
            } finally {
                movingQueryWindow = false;
            }
        }
        QueryWindowFrame frame = new QueryWindowFrame(editor, createSqlEditorToolBar(() -> setActiveQueryPane(getQueryPane(editor))), this,
            queryWindowMenus, getRootPane());
        frame.place(drop, this, queryFrames.size(), editorSize, resultsSize);
        queryFrames.add(frame);
        textCompareCommand.update();
        frame.setVisible(true);
        frame.toFront();
        SwingUtilities.invokeLater(editor::focusEditor);
    }

    /**
     * A separate query window or the right pane's back into the document tabs, selected: "Move to Main Window" and "Stop
     * Showing on Right" of its tab menu as the last tab, its tab dropped on the tab strip at that place (app change #178,
     * #200; the split ends). The same object, as when it moved out.
     *
     * @param index the place among the tabs, or -1 for after the last tab
     */
    @Override
    public void moveToMainWindow(@NotNull SqlEditorPanel editor, int index) {
        QueryWindowFrame frame = getQueryFrame(editor);
        if (frame != null) {
            removeQueryFrame(frame);
        } else if (isOnRight(editor)) {
            removeRightPane();
        } else {
            return;
        }
        movingQueryWindow = true;
        try {
            int count = documentTabs.getTabCount();
            addQueryTab(editor, index < 0 ? count : Math.min(index, count));
        } finally {
            movingQueryWindow = false;
        }
        toFront();
        SwingUtilities.invokeLater(editor::focusEditor);
    }

    /**
     * Document tab menu "Show on Right" (app change #200): the query window, the same object with its session, run,
     * results and text, goes into a pane on the right of the document area, the separate window's content
     * ({@link QueryWindowPane}). Nothing connects and no statement is sent; a pinned tab is unpinned. A query window
     * that was on the right already goes back into the tabs, in the place of the one that comes.
     */
    @Override
    public void moveToRight(@NotNull SqlEditorPanel editor) {
        if (documentTabs.indexOfComponent(editor) < 0) {
            return;
        }
        documentTabMenu.setPinned(editor, false);
        int index = documentTabs.indexOfComponent(editor);
        // The right pane's results start at the height of the Results card below the documents, so that both grids' rows
        // are side by side; measured before the tab leaves, which hides the card when no query window is left
        int resultsHeight = resultsSplit.isShown() && !resultsSplit.isBeside() ? resultsArea.getHeight() : -1;
        SqlEditorPanel previous = rightPane != null ? rightPane.getEditor() : null;
        if (previous != null) {
            removeRightPane();
        }
        movingQueryWindow = true;
        try {
            documentTabs.remove(editor);
            if (previous != null) {
                addQueryTab(previous, Math.min(index, documentTabs.getTabCount()));
            }
        } finally {
            movingQueryWindow = false;
        }
        // No tool bar of its own: the main window's serves the part worked in (app change #208)
        QueryWindowPane pane = new QueryWindowPane(editor, null, this, false);
        rightPane = pane;
        rightArea.add(pane, BorderLayout.CENTER);
        rightArea.setVisible(true);
        documentsSplit.setDividerSize(UIManager.getInt("SplitPane.dividerSize")); //$NON-NLS-1$
        // Half of the document area each; both keep their share when the window is resized (resize weight)
        documentsSplit.setDividerLocation(Math.max(0, (documentsSplit.getWidth() - documentsSplit.getDividerSize()) / 2));
        // The tabs' query window's status cells go under the left side
        attachStatusLine();
        documentsSplit.validate();
        if (resultsHeight > 0) {
            // Both sides end in a status bar of the same height and the Results card keeps its height (the documents
            // above it give up the room of the left one): the same height, the grids start side by side
            pane.setResultsHeight(resultsHeight);
        }
        textCompareCommand.update();
        activateMainWindowPane(pane, false);
        SwingUtilities.invokeLater(editor::focusEditor);
    }

    /**
     * The right pane goes away and the document area is not split any more: its query window is closing or moving
     * elsewhere (the tabs, a window of its own). The tabs' query window is the active editor when the right pane's was.
     */
    private void removeRightPane() {
        QueryWindowPane pane = rightPane;
        if (pane == null) {
            return;
        }
        rightPane = null;
        // Also while a question of closing it is the focused window: the main window gives the focus back afterwards
        Component focus = getMostRecentFocusOwner();
        boolean hadFocus = focus != null && SwingUtilities.isDescendingFrom(focus, pane);
        pane.release();
        rightArea.remove(pane);
        rightArea.setVisible(false);
        documentsSplit.setDividerSize(0);
        // The tabs' query window's status cells go back into the main window's status bar
        attachStatusLine();
        documentsSplit.revalidate();
        documentsSplit.repaint();
        textCompareCommand.update();
        if (mainWindowPane == pane) {
            mainWindowPane = null;
        }
        if (activeQueryPane == pane) {
            setActiveQueryPane(null);
        } else {
            // The main window's tool bar showed the pane's query window while a separate window is active
            activeDocumentChanged();
        }
        if (hadFocus) {
            // Not the next component of the focus cycle (a tool bar combo, a filter field): the tabs are the active part
            // now. A query window that moves into the tabs or a window of its own takes the focus after this; while the
            // main window is not focused the request waits until it is
            SqlEditorPanel tabEditor = getTabEditor();
            if (tabEditor != null) {
                tabEditor.focusEditor();
            } else {
                documentTabs.requestFocusInWindow();
            }
        }
    }

    private boolean isOnRight(@NotNull SqlEditorPanel editor) {
        return rightPane != null && rightPane.getEditor() == editor;
    }

    @Nullable
    @Override
    public SqlEditorPanel getRightQueryWindow() {
        return rightPane != null ? rightPane.getEditor() : null;
    }

    /**
     * The part of the main window the user works in (app change #200): the right pane, or null for the documents on the
     * left. Its query window is the active editor, also once the main window is activated again.
     *
     * @param moveFocus the part was chosen without the focus (a tab opened, a tab picked in the Window menu): a keyboard
     *                  focus in the other part moves to this part's query window, so that the focus and the active editor
     *                  stay in the same part (a shortcut acts only inside the active query window, {@link #isShortcutFromOutside})
     */
    private void activateMainWindowPane(@Nullable QueryWindowPane pane, boolean moveFocus) {
        mainWindowPane = pane;
        setActiveQueryPane(pane);
        Component focus = getFocusOwner();
        if (!moveFocus || rightPane == null || focus == null) {
            return;
        }
        if (pane != null && !SwingUtilities.isDescendingFrom(focus, pane) && SwingUtilities.isDescendingFrom(focus, documentsSplit)) {
            pane.getEditor().focusEditor();
        } else if (pane == null && SwingUtilities.isDescendingFrom(focus, rightPane)) {
            SqlEditorPanel tabEditor = getTabEditor();
            if (tabEditor != null) {
                tabEditor.focusEditor();
            } else {
                documentTabs.requestFocusInWindow();
            }
        }
    }

    @Override
    public void queryTabDragged(@NotNull SqlEditorPanel editor, @NotNull Point screen) {
        updateQueryTabTarget(screen);
    }

    @Override
    public void queryTabDropped(@NotNull SqlEditorPanel editor, @NotNull Point screen) {
        int index = updateQueryTabTarget(screen);
        updateQueryTabTarget(null);
        if (index >= 0) {
            moveToMainWindow(editor, index);
        }
    }

    @Override
    public void showQueryTabMenu(@NotNull SqlEditorPanel editor, @NotNull Component invoker, int x, int y) {
        documentTabMenu.showQueryWindowMenu(editor, invoker, x, y);
    }

    /**
     * Where a separate query window's tab dragged to a screen point lands in this window (app change #178), shown here
     * as a tab of this window's strip shows it ({@link DocumentTabDrag}): a place on the tab strip, or the document area
     * while no tab is open (there is no strip then). Nothing while this window is minimized or not showing, or where a
     * window lies in front of it ({@link #isCoveredAt}).
     *
     * @param screen the pointer, or null to end showing it
     * @return the place among the tabs, or -1 for none
     */
    private int updateQueryTabTarget(@Nullable Point screen) {
        boolean target = screen != null && isShowing() && (getExtendedState() & ICONIFIED) == 0 && !isCoveredAt(screen);
        int index = -1;
        if (target && documentTabs.isShowing()) {
            Point point = new Point(screen);
            SwingUtilities.convertPointFromScreen(point, documentTabs);
            index = documentTabMenu.getTabDrag().dragFromOutside(point);
        } else {
            documentTabMenu.getTabDrag().dragFromOutside(null);
        }
        boolean area = false;
        if (target && documentTabs.getTabCount() == 0 && documentCards.isShowing()) {
            Point point = new Point(screen);
            SwingUtilities.convertPointFromScreen(point, documentCards);
            area = documentCards.contains(point);
        }
        showDocumentDropOutline(area);
        return area ? 0 : index;
    }

    /**
     * Whether a window lies over this one at a screen point. AWT does not tell the stacking order of windows, so it is
     * taken from what raises a window: the windows activated since this one was activated last ({@link #windowsInFront},
     * among them the separate window whose tab is dragged, which the press activated) and the windows this one owns
     * (dialogs, which stay in front of it). Windows of other applications are not known.
     */
    private boolean isCoveredAt(@NotNull Point screen) {
        for (Window window : windowsInFront) {
            if (coversAt(window, screen)) {
                return true;
            }
        }
        for (Window window : getOwnedWindows()) {
            if (coversAt(window, screen)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A minimized window covers nothing: it stays showing and keeps the bounds it had before it was minimized.
     */
    private static boolean coversAt(@NotNull Window window, @NotNull Point screen) {
        boolean minimized = window instanceof Frame frame && (frame.getExtendedState() & ICONIFIED) != 0;
        return window.isShowing() && !minimized && window.getBounds().contains(screen);
    }

    /**
     * An outline in the color and thickness of the tab drop line ({@link EditorTabbedPane}, {@link DocumentTabDrag}),
     * painted in a layered pane over the area a dragged tab lands in: the document area, a query window's results
     * ({@link QueryResultsView}).
     */
    @NotNull
    static JComponent createDropOutline() {
        return new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Color color = UIManager.getColor("TabbedPane.underlineColor"); //$NON-NLS-1$
                g.setColor(color != null ? color : getForeground());
                int thickness = UIScale.scale(2);
                g.fillRect(0, 0, getWidth(), thickness);
                g.fillRect(0, getHeight() - thickness, getWidth(), thickness);
                g.fillRect(0, 0, thickness, getHeight());
                g.fillRect(getWidth() - thickness, 0, thickness, getHeight());
            }
        };
    }

    /**
     * The document area's outline in the tab drop line's color while a separate query window's tab dragged over it would
     * land there (no tab open, app change #178).
     */
    private void showDocumentDropOutline(boolean show) {
        JLayeredPane layers = getLayeredPane();
        if (show) {
            if (documentDropOutline.getParent() != layers) {
                layers.add(documentDropOutline, JLayeredPane.DRAG_LAYER);
            }
            documentDropOutline.setBounds(SwingUtilities.convertRectangle(documentCards.getParent(), documentCards.getBounds(), layers));
            documentDropOutline.repaint();
        } else if (documentDropOutline.getParent() == layers) {
            Rectangle bounds = documentDropOutline.getBounds();
            layers.remove(documentDropOutline);
            layers.repaint(bounds);
        }
    }

    @Override
    public void queryWindowActivated(@NotNull QueryWindowFrame frame) {
        setActiveQueryPane(frame.getPane());
    }

    /**
     * The pane whose query window is the active editor changed (a separate query window or the main window was
     * activated, the focus moved between the main window's documents and right pane, or the active pane went away).
     */
    private void setActiveQueryPane(@Nullable QueryWindowPane pane) {
        if (pane == activeQueryPane) {
            return;
        }
        activeQueryPane = pane;
        activeDocumentChanged();
    }

    private void removeQueryFrame(@NotNull QueryWindowFrame frame) {
        queryFrames.remove(frame);
        textCompareCommand.update();
        frame.getPane().release();
        frame.dispose();
        if (frame.getPane() == activeQueryPane) {
            setActiveQueryPane(mainWindowPane);
        }
    }

    @Nullable
    private QueryWindowFrame getQueryFrame(@NotNull SqlEditorPanel editor) {
        for (QueryWindowFrame frame : queryFrames) {
            if (frame.getEditor() == editor) {
                return frame;
            }
        }
        return null;
    }

    /**
     * The panes that hold a query window apart from the tabs: the right pane, then the separate windows' in the order
     * they were moved out.
     */
    @NotNull
    private List<QueryWindowPane> getQueryPanes() {
        List<QueryWindowPane> panes = new ArrayList<>();
        if (rightPane != null) {
            panes.add(rightPane);
        }
        for (QueryWindowFrame frame : queryFrames) {
            panes.add(frame.getPane());
        }
        return panes;
    }

    @Nullable
    private QueryWindowPane getQueryPane(@NotNull SqlEditorPanel editor) {
        for (QueryWindowPane pane : getQueryPanes()) {
            if (pane.getEditor() == editor) {
                return pane;
            }
        }
        return null;
    }

    /**
     * A query window's tab at a place, selected: a new window ({@link #openQueryEditor}, the last tab) and one that comes
     * back from its own window.
     */
    private void addQueryTab(@NotNull SqlEditorPanel editor, int index) {
        editor.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        documentTabs.insertTab(editor.getTitle(), editor.getTabIcon(), editor, editor.getToolTip(), index);
        documentTabs.setSelectedIndex(index);
    }

    /**
     * A SQL Editor tool bar: the main window's, and one per separate query window (app change #175). Its Query buttons are
     * its own copies of the Query menu actions, so that their enabled state, selection and tool tips are its window's
     * query window's ({@link #updateToolBarState}) whichever window is active; with the menu's actions, a tool bar of a
     * window that is not active showed the active window's state. A click first makes its window's query window the
     * active editor, then runs the menu's action: it acts on that query window whether the window's activation event
     * comes before or after the click, and the menu's action keeps the one place of what each command does.
     *
     * @param activate makes the tool bar's window the one whose query window is the active editor
     */
    @NotNull
    private SqlEditorToolBar createSqlEditorToolBar(@NotNull Runnable activate) {
        return new SqlEditorToolBar(queryActions.map(action -> createToolBarAction(action, activate)), this::openQueryHistory,
            textCompareCommand.getAction());
    }

    /**
     * A tool bar's copy of a Query menu action: the same name, description, shortcut (which the button's tool tip names; a
     * button binds no key) and selection key, with its own state.
     */
    @NotNull
    private static Action createToolBarAction(@NotNull Action menuAction, @NotNull Runnable activate) {
        Action action = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                activate.run();
                menuAction.actionPerformed(e);
            }
        };
        for (String key : new String[]{Action.NAME, Action.SHORT_DESCRIPTION, Action.ACCELERATOR_KEY, Action.SELECTED_KEY}) {
            action.putValue(key, menuAction.getValue(key));
        }
        return action;
    }

    @Override
    public boolean saveQueryWindow(@NotNull SqlEditorPanel editor) {
        return saveEditor(editor, false);
    }

    @Override
    public void queryFileRenamed(@NotNull Path from, @NotNull Path to) {
        ScriptFiles.moved(from, to);
        RecentFiles.remove(from);
        RecentFiles.add(to);
        if (ScriptFiles.findRoot(to) != null) {
            scriptsPanel.reload();
        }
    }

    @Nullable
    @Override
    public SqlEditorPanel reopenQueryWindow(@NotNull QueryWindowRecovery.Window window) {
        // Its file may have been opened again since it was closed
        Path file = window.file() != null ? Path.of(window.file()) : null;
        for (SqlEditorPanel editor : getEditors()) {
            if (file != null && file.equals(editor.getFile())) {
                showQueryWindow(editor);
                return editor;
            }
        }
        return recovery.restore(window);
    }

    @Override
    public void pinQueryWindow(@NotNull SqlEditorPanel editor) {
        documentTabMenu.setPinned(editor, true);
    }

    /**
     * Every open query window: the tabs in their order, then the right pane's, then the separate windows in the order
     * they were moved out (exit, restart recovery, connection changes, the Agent's editor tools, Scripts and Query
     * Library see them all).
     */
    @NotNull
    private List<SqlEditorPanel> getEditors() {
        List<SqlEditorPanel> editors = new ArrayList<>();
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof SqlEditorPanel editor) {
                editors.add(editor);
            }
        }
        editors.addAll(getSeparateEditors());
        return editors;
    }

    /**
     * The query windows that are no tab: the right pane's, then those in windows of their own in the order they were
     * moved out (Compare's choices, the Window menu's items after the tabs, app change #176, #200).
     */
    @NotNull
    private List<SqlEditorPanel> getSeparateEditors() {
        List<SqlEditorPanel> editors = new ArrayList<>();
        for (QueryWindowPane pane : getQueryPanes()) {
            editors.add(pane.getEditor());
        }
        return editors;
    }

    private void connectionUpdated(@NotNull DBPDataSourceContainer container) {
        for (SqlEditorPanel editor : getEditors()) {
            if (editor.getDataSourceContainer() == container) {
                editor.connectionChanged();
            }
        }
        // Table designer tabs name their connection too (renamed connection)
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof TableDesignerPanel designer
                && designer.getSession().getTable().getDataSource().getContainer() == container) {
                designerChanged(designer);
            }
        }
    }

    //////////////////////////////////////////////////////////
    // SQL files

    private void openFile() {
        JFileChooser chooser = createSqlFileChooser(CoreMessages.main_open_file_title);
        // The database files after the SQL files, which stay selected (SWT listed the file handlers' extensions too);
        // adding a filter selects it
        FileFilter sqlFilter = chooser.getFileFilter();
        for (DatabaseFileHandler.Filter filter : DatabaseFileHandler.getFilters()) {
            String patterns = Arrays.stream(filter.extensions()).map(extension -> "*." + extension).collect(Collectors.joining(", ")); //$NON-NLS-1$ //$NON-NLS-2$
            chooser.addChoosableFileFilter(new FileNameExtensionFilter(NLS.bind(CoreMessages.main_database_files, filter.name(), patterns), filter.extensions()));
        }
        chooser.setFileFilter(sqlFilter);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            openFiles(List.of(chooser.getSelectedFile().toPath()));
        }
    }

    /**
     * File &gt; Open and dropped files ({@link FileDropHandler}), in order: a database file (by its extension,
     * {@link DatabaseFileHandler}) is shown in Object Explorer as its connection, any other file opens as a script
     * ({@link #openFile(Path)}, which also tells a missing file).
     */
    void openFiles(@NotNull List<Path> files) {
        for (Path path : files) {
            Path file = path.toAbsolutePath().normalize();
            DatabaseFileHandler handler = Files.isRegularFile(file) ? DatabaseFileHandler.find(file) : null;
            if (handler == null) {
                openFile(file);
                continue;
            }
            lastDirectory = file.getParent();
            try {
                handler.openFiles(List.of(file), null, FileTypeAction.DATABASE);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(CoreMessages.main_open_file_title, NLS.bind(CoreMessages.main_cant_open, file), e);
            }
        }
    }

    /**
     * Shows Object Explorer with the connection selected (added to it if it was not there).
     *
     * @param expand also expand it, which connects it
     */
    void showInObjectExplorer(@NotNull DBPDataSourceContainer dataSource, boolean expand) {
        explorerWindow.setShown(true);
        explorerPanel.showServer(dataSource, expand);
    }

    /**
     * Opens a SQL file in a new query window, or shows the window that has it open already.
     */
    private void openFile(@NotNull Path path) {
        Path file = path.toAbsolutePath().normalize();
        lastDirectory = file.getParent();
        if (showOpenFile(file)) {
            RecentFiles.add(file);
            return;
        }
        if (!Files.isRegularFile(file)) {
            RecentFiles.remove(file);
        }
        SqlFileContent content = readFile(file);
        if (content == null) {
            return;
        }
        // A script linked to a connection (Scripts tool window) opens with it, wherever it is opened from
        DBPDataSourceContainer dataSource = ScriptFiles.getLink(file).connection();
        if (dataSource == null) {
            dataSource = getSelectedConnection();
        }
        SqlEditorPanel editor = openQueryEditor(dataSource, file.getFileName().toString());
        editor.setContent(content, file);
        RecentFiles.add(file);
    }

    /**
     * The connection of Object Explorer's selection, else of the active query window.
     */
    @Nullable
    private DBPDataSourceContainer getSelectedConnection() {
        DBPDataSourceContainer dataSource = explorerPanel.getSelectedDataSource();
        SqlEditorPanel activeEditor = getActiveEditor();
        return dataSource != null || activeEditor == null ? dataSource : activeEditor.getDataSourceContainer();
    }

    private boolean showOpenFile(@NotNull Path file) {
        for (SqlEditorPanel editor : getEditors()) {
            if (file.equals(editor.getFile())) {
                showQueryWindow(editor);
                return true;
            }
        }
        return false;
    }

    /**
     * Null when the file is missing or can't be read, which the user was told.
     */
    @Nullable
    private SqlFileContent readFile(@NotNull Path file) {
        if (!Files.isRegularFile(file)) {
            JOptionPane.showMessageDialog(this, NLS.bind(CoreMessages.main_file_not_found, file), CoreMessages.main_open_file_title, JOptionPane.WARNING_MESSAGE);
            return null;
        }
        try {
            return SqlFileContent.read(file);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(CoreMessages.main_open_file_title, NLS.bind(CoreMessages.main_cant_open, file), e);
            return null;
        }
    }

    /**
     * Not among the recent files, and File &gt; Open stays in its folder: the app deletes these files again.
     */
    @Override
    public void openUndoScript(
        @NotNull Path path,
        @Nullable DBPDataSourceContainer dataSource,
        @Nullable SqlEditorPanel.DefaultObjectNames names
    ) {
        Path file = path.toAbsolutePath().normalize();
        if (showOpenFile(file)) {
            return;
        }
        SqlFileContent content = readFile(file);
        if (content == null) {
            return;
        }
        SqlEditorPanel editor = openQueryEditor(dataSource, file.getFileName().toString());
        if (names != null) {
            editor.setRestoredDefaults(names);
            editor.setScriptPlace(names);
        }
        editor.setContent(content, file);
    }

    private void openUndoScript(@NotNull AIToolRowChange.Outcome undoScript) {
        if (undoScript.file() != null) {
            openUndoScript(UndoScripts.getFolder().resolve(undoScript.file()), DBUtils.findDataSource(undoScript.connectionId()),
                undoScript.database() == null && undoScript.schema() == null ? null
                    : new SqlEditorPanel.DefaultObjectNames(undoScript.database(), undoScript.schema()));
        }
    }

    /**
     * The undo script of an MCP call, which has no card in the chat: a notification that opens it. Any thread.
     */
    private void reportUndoScript(@NotNull AIToolRowChange.Outcome undoScript) {
        String message = undoScript.file() == null ? undoScript.message() : undoScript.message() + '\n' + undoScript.file();
        SwingUtilities.invokeLater(() -> showNotification(AiMessages.ai_title, message,
            undoScript.warning() ? NotificationToast.Kind.WARNING : NotificationToast.Kind.INFO,
            undoScript.file() == null ? null : () -> openUndoScript(undoScript)));
    }

    /**
     * Query &gt; Open Undo Script: a script of an earlier run, in the connection that is selected, as File &gt; Open.
     */
    private void openUndoScript() {
        JFileChooser chooser = createSqlFileChooser(CoreMessages.main_undo_script);
        Path folder = UndoScripts.getFolder();
        if (Files.isDirectory(folder)) {
            chooser.setCurrentDirectory(folder.toFile());
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            openUndoScript(chooser.getSelectedFile().toPath(), getSelectedConnection(), null);
        }
    }

    /**
     * Saves a query window to its file, or asks for a file (Save As, or never saved).
     *
     * @return false if it was not saved (canceled or failed)
     */
    private boolean saveEditor(@NotNull SqlEditorPanel editor, boolean saveAs) {
        // A Query Library query is saved to the library (with its header); Save As exports its SQL as a plain file
        if (editor.getExtension() != null) {
            return saveAs ? editor.getExtension().saveAs(editor) : editor.getExtension().save(editor);
        }
        Path file = editor.getFile();
        if (saveAs || file == null) {
            JFileChooser chooser = createSqlFileChooser(saveAs ? CoreMessages.main_save_as_title : CoreMessages.common_save);
            File directory = file != null ? file.getParent().toFile() : chooser.getCurrentDirectory();
            chooser.setSelectedFile(new File(directory, editor.getFileName()));
            if (chooser.showSaveDialog(getDialogParent(editor)) != JFileChooser.APPROVE_OPTION) {
                return false;
            }
            Path selected = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
            if (!selected.getFileName().toString().contains(".")) {
                selected = selected.resolveSibling(selected.getFileName() + ".sql"); //$NON-NLS-1$
            }
            if (!selected.equals(file) && Files.exists(selected) && !SwingPlatformUI.confirmChange(getDialogParent(editor),
                NLS.bind(CoreMessages.main_file_exists, selected.getFileName()), CoreMessages.main_save_as_title,
                CoreMessages.common_replace, JOptionPane.WARNING_MESSAGE)) {
                return false;
            }
            file = selected;
        }
        SqlFileContent content = editor.getContent();
        try {
            // A folder that can't be reached ends here, so that Save waits for it only once
            if (file.equals(editor.getFile()) && editor.isFileChanged(content) && !SwingPlatformUI.confirmChange(getDialogParent(editor),
                NLS.bind(Files.exists(file) ? CoreMessages.main_file_changed : CoreMessages.main_file_gone, file.getFileName()),
                CoreMessages.common_save, Files.exists(file) ? CoreMessages.common_replace : CoreMessages.common_save,
                JOptionPane.WARNING_MESSAGE)) {
                return false;
            }
            content = content.write(file);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError(CoreMessages.common_save, NLS.bind(CoreMessages.main_cant_save, file), e);
            return false;
        }
        editor.saved(file, content);
        lastDirectory = file.getParent();
        RecentFiles.add(file);
        if (ScriptFiles.findRoot(file) != null) {
            // A script saved into the script folder remembers the connection it was written for, unless the user linked
            // it already (an explicit link is not replaced by the connection of whichever window saves it)
            DBPDataSourceContainer connection = editor.getDataSourceContainer();
            if (connection != null && ScriptFiles.getLink(file).dataSourceId() == null) {
                ScriptFiles.setLink(file, connection);
            }
            scriptsPanel.reload();
        }
        return true;
    }

    /**
     * File &gt; Save All and the tool bar: every modified query window is saved like Save (a query that was never saved
     * asks for its file), every table designer with changes with its own Save (change script preview). Each document is
     * brought to the front while it is saved, a tab with its main window also when Save All runs from a separate query window
     * ({@link #showDocumentTab}); the first one that is not saved (canceled or failed) stops the others. The tabs come
     * first, then the right pane's and the separate query windows.
     */
    private void saveAll() {
        Component selected = documentTabs.getSelectedComponent();
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            Component component = documentTabs.getComponentAt(i);
            if (component instanceof SqlEditorPanel editor && editor.isDirty()) {
                showQueryWindow(editor);
                if (!saveEditor(editor, false)) {
                    return;
                }
            } else if (component instanceof TableDesignerPanel designer && designer.isDirty()) {
                showDocumentTab(i);
                if (!designer.save()) {
                    return;
                }
            }
        }
        if (selected != null && documentTabs.indexOfComponent(selected) >= 0) {
            documentTabs.setSelectedComponent(selected);
        }
        for (SqlEditorPanel editor : getSeparateEditors()) {
            if (editor.isDirty()) {
                showQueryWindow(editor);
                if (!saveEditor(editor, false)) {
                    return;
                }
            }
        }
    }

    private boolean hasModifiedDocuments() {
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            Component component = documentTabs.getComponentAt(i);
            if (component instanceof SqlEditorPanel editor && editor.isDirty()
                || component instanceof TableDesignerPanel designer && designer.isDirty()) {
                return true;
            }
        }
        for (SqlEditorPanel editor : getSeparateEditors()) {
            if (editor.isDirty()) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private JFileChooser createSqlFileChooser(@NotNull String title) {
        JFileChooser chooser = new JFileChooser(lastDirectory != null ? lastDirectory.toFile() : null);
        chooser.setDialogTitle(title);
        chooser.setFileFilter(new FileNameExtensionFilter(CoreMessages.main_sql_files, "sql")); //$NON-NLS-1$
        return chooser;
    }

    /**
     * Asks to save a modified query window before it is closed, then what to do with the uncommitted transaction of its
     * own session, which closes with the window, or of a main session that no window would show after it
     * ({@link SqlEditorPanel#confirmEndSession}).
     *
     * @return true if the window may be closed
     */
    private boolean confirmClose(@NotNull SqlEditorPanel editor) {
        if (!confirmResultChanges(editor)) {
            return false;
        }
        if (editor.isDirty()) {
            showQueryWindow(editor);
            boolean saved = switch (askSave(editor, NLS.bind(CoreMessages.main_save_changes, editor.getFileName()), false)) {
                case 0 -> saveEditor(editor, false);
                case 1 -> true;
                default -> false;
            };
            if (!saved) {
                return false;
            }
        }
        return editor.confirmEndSession();
    }

    /**
     * Asks to save the unsaved changes in a query window's result grids, like its text (Save / Don't Save / Cancel).
     *
     * @return true if the window may be closed
     */
    private boolean confirmResultChanges(@NotNull SqlEditorPanel editor) {
        if (!checkNotSavingResults(editor)) {
            return false;
        }
        if (!editor.hasPendingResultChanges()) {
            return true;
        }
        showQueryWindow(editor);
        return switch (askSave(editor, NLS.bind(CoreMessages.main_save_result_changes, editor.getFileName(), describeResultChanges(editor)), true)) {
            case 0 -> editor.saveResultChanges();
            case 1 -> true;
            default -> false;
        };
    }

    /**
     * A query window whose results are being saved stays open until the save is over.
     */
    private boolean checkNotSavingResults(@NotNull SqlEditorPanel editor) {
        if (!editor.isSavingResults()) {
            return true;
        }
        showQueryWindow(editor);
        JOptionPane.showMessageDialog(getDialogParent(editor), NLS.bind(CoreMessages.main_results_being_saved, editor.getFileName()),
            GeneralUtils.getProductName(), JOptionPane.INFORMATION_MESSAGE);
        return false;
    }

    @NotNull
    private static String describeResultChanges(@NotNull SqlEditorPanel editor) {
        int changes = editor.getPendingResultChangeCount();
        return NLS.bind(changes == 1 ? CoreMessages.main_result_change : CoreMessages.main_result_changes, editor.getFileName(), changes);
    }

    /**
     * Window closing, File > Exit, the macOS Quit, an update's [Restart now] and File > Switch Workspace: asks whether to exit ({@link #confirmExit}), then to
     * save the modified query windows and the unsaved changes of their result grids (SSMS lists them in one question), then lets
     * the tool documents end their own
     * sessions ({@link ToolDocument#confirmClose}: the debugger), then what to do with jobs that still run
     * ({@link RunningJobsCheck}), then with uncommitted transactions ({@link ExitTransactionCheck}), then closes the window.
     * A designer or query window asked about one by one is shown first, with the main window when it is a tab
     * ({@link #showDocumentTab}, {@link #showQueryWindow}: also when the exit starts while a separate query window is active
     * or the main window is minimized, app change 253).
     */
    private void requestExit() {
        if (!confirmExit()) {
            return;
        }
        // Table designers ask one by one: saving shows each change script
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof TableDesignerPanel designer && designer.isDirty()) {
                showDocumentTab(i);
                if (!designer.confirmClose()) {
                    return;
                }
            }
        }
        List<SqlEditorPanel> modified = new ArrayList<>();
        List<SqlEditorPanel> resultsModified = new ArrayList<>();
        for (SqlEditorPanel editor : getEditors()) {
            if (!checkNotSavingResults(editor)) {
                return;
            }
            if (editor.isDirty()) {
                modified.add(editor);
            }
            if (editor.hasPendingResultChanges()) {
                resultsModified.add(editor);
            }
        }
        if (!modified.isEmpty() || !resultsModified.isEmpty()) {
            StringBuilder message = new StringBuilder(CoreMessages.main_save_following);
            for (SqlEditorPanel editor : modified) {
                message.append('\n').append(editor.getFile() != null ? editor.getFile().toString() : editor.getFileName());
            }
            for (SqlEditorPanel editor : resultsModified) {
                message.append('\n').append(describeResultChanges(editor));
            }
            int answer = askSave(this, message.toString(), !resultsModified.isEmpty());
            if (answer == 0) {
                for (SqlEditorPanel editor : resultsModified) {
                    showQueryWindow(editor);
                    if (!editor.saveResultChanges()) {
                        return;
                    }
                }
                for (SqlEditorPanel editor : modified) {
                    showQueryWindow(editor);
                    if (!saveEditor(editor, false)) {
                        return;
                    }
                }
            } else if (answer != 1) {
                return;
            }
        }
        // Tool documents that end sessions of their own (the debugger's) ask first, one by one
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            if (documentTabs.getComponentAt(i) instanceof ToolDocument document) {
                documentTabs.setSelectedIndex(i);
                if (!document.confirmClose()) {
                    return;
                }
            }
        }
        // Running queries, exports and tasks: wait for them, stop them, or keep Chromite open (before the transactions,
        // which can be ended only once their statements stopped)
        if (!RunningJobsCheck.confirm(this)) {
            return;
        }
        // Closing ends every session: open transactions are committed or rolled back only as the user says
        if (!ExitTransactionCheck.confirm(this)) {
            return;
        }
        dispose();
    }

    /**
     * "Exit Chromite?", with "Don't ask again" ({@link ConfirmationAnswers#EXIT}, asked by default as in SWT). It comes first, as
     * SWT's did (before the editors were saved): Cancel then leaves everything as it was, and the questions after it (unsaved
     * work, running jobs, open transactions) are asked whatever was remembered here. Not asked for an update's [Restart now]
     * and File &gt; Switch Workspace, which the user chose in their menus. Cancel is the default button (SWT's default was No).
     */
    private boolean confirmExit() {
        if (UpdateUi.isRestartRequested() || WorkspaceSwitch.getRequested() != null) {
            return true;
        }
        String product = GeneralUtils.getProductName();
        return ConfirmationAnswers.confirm(this, ConfirmationAnswers.EXIT, NLS.bind(CoreMessages.main_exit_question, product), product,
            JOptionPane.QUESTION_MESSAGE, CoreMessages.main_menu_exit, true);
    }

    /**
     * @param parent        the query window asked about, or the main window ({@link #getDialogParent})
     * @param resultChanges Save also writes result grid changes to the database (DML, without a preview when the connection
     *                      does not ask for one): Cancel is then the default button, so that Enter does not run it
     * @return 0 Save, 1 Don't Save, anything else Cancel
     */
    private int askSave(@NotNull Component parent, @NotNull String message, boolean resultChanges) {
        String[] options = {CoreMessages.common_save, CoreMessages.common_dont_save, CoreMessages.common_cancel};
        return JOptionPane.showOptionDialog(getDialogParent(parent), message, GeneralUtils.getProductName(), JOptionPane.YES_NO_CANCEL_OPTION,
            JOptionPane.WARNING_MESSAGE, null, options, resultChanges ? options[2] : options[0]);
    }

    /**
     * The window of a query window, for its questions and file dialogs: a separate query window keeps the focus and is
     * the active window again when they close, instead of the main window.
     */
    @NotNull
    private Component getDialogParent(@NotNull Component component) {
        Window window = SwingUtilities.getWindowAncestor(component);
        return window != null ? window : this;
    }

    /**
     * File > Recent Files, rebuilt each time the File menu opens.
     */
    private void fillRecentFilesMenu(@NotNull JMenu recentMenu) {
        recentMenu.removeAll();
        List<Path> files = RecentFiles.get();
        for (int i = 0; i < files.size(); i++) {
            Path file = files.get(i);
            JMenuItem item = new JMenuItem((i + 1) + " " + file);
            if (i < 9) {
                item.setMnemonic(KeyEvent.VK_1 + i);
            }
            item.addActionListener(e -> openFile(file));
            recentMenu.add(item);
        }
        recentMenu.setEnabled(!files.isEmpty());
    }

    //////////////////////////////////////////////////////////
    // Query Library

    @NotNull
    @Override
    public Component getComponent() {
        return this;
    }

    @Nullable
    @Override
    public DBPDataSourceContainer getCurrentConnection() {
        DBPDataSourceContainer dataSource = explorerPanel.getSelectedDataSource();
        SqlEditorPanel activeEditor = getActiveEditor();
        return dataSource != null ? dataSource : activeEditor != null ? activeEditor.getDataSourceContainer() : null;
    }

    @NotNull
    @Override
    public List<SqlEditorPanel> getQueryWindows() {
        return getEditors();
    }

    @Nullable
    @Override
    public SqlEditorPanel getActiveQueryWindow() {
        return getActiveEditor();
    }

    /**
     * Shows a query window: selects its tab and shows the tabs as for any document asked for ({@link #showDocumentTab}: the
     * main window comes to the front while a separate window is active, app change 253), or brings its separate window to
     * the front (restored if minimized). The right pane's is in view already.
     */
    @Override
    public void showQueryWindow(@NotNull SqlEditorPanel editor) {
        if (isOnRight(editor)) {
            return;
        }
        QueryWindowFrame frame = getQueryFrame(editor);
        if (frame == null) {
            showDocumentTab(documentTabs.indexOfComponent(editor));
            return;
        }
        if ((frame.getExtendedState() & Frame.ICONIFIED) != 0) {
            frame.setExtendedState(frame.getExtendedState() & ~Frame.ICONIFIED);
        }
        frame.toFront();
    }

    @NotNull
    @Override
    public SqlEditorPanel openQueryWindow(@Nullable DBPDataSourceContainer container, @NotNull String fileName) {
        return openQueryEditor(container, fileName);
    }

    @NotNull
    @Override
    public Action getSaveAction() {
        return saveAction;
    }

    @NotNull
    @Override
    public Action getSaveAsAction() {
        return saveAsAction;
    }

    /**
     * The active document, the one rule for what the commands, the Query menu and its enabled state, Find, Outline, Link
     * with Editor, the Chromite Agent and the Query Library act on (app change #173; the SQL Editor tool bars show their own
     * window's query window, {@link #updateToolBarState}): the query window of
     * the separate window activated last, unless the main window was activated after it; then, of the main window, the
     * part with the keyboard focus (app change #200): the right pane's query window or the selected tab. A dialog or a
     * floating tool window being active, or the focus in a tool window, changes nothing: the place the user worked in
     * last stays.
     */
    @Nullable
    private Component getActiveDocument() {
        return activeQueryPane != null ? activeQueryPane.getEditor() : documentTabs.getSelectedComponent();
    }

    @Nullable
    private SqlEditorPanel getActiveEditor() {
        return getActiveDocument() instanceof SqlEditorPanel editor ? editor : null;
    }

    /**
     * The query window of the main window's selected tab, whichever window is active: the one whose results, status cells
     * and picker the main window shows (Results card, status bar, SQL Editor tool bar).
     */
    @Nullable
    private SqlEditorPanel getTabEditor() {
        return documentTabs.getSelectedComponent() instanceof SqlEditorPanel editor ? editor : null;
    }

    /**
     * The query window the main window's SQL Editor tool bar shows and acts on (app change #208): the right pane's while it
     * is the part worked in last (the keyboard focus was there), else the selected tab's. A focus in a tool window keeps it.
     */
    @Nullable
    private SqlEditorPanel getMainWindowEditor() {
        return mainWindowPane != null ? mainWindowPane.getEditor() : getTabEditor();
    }

    /**
     * Text of the active document (query window or DDL tab, {@link #getActiveDocument}), for Edit &gt; Find / Replace.
     */
    @Nullable
    private SqlEditorPanel.SqlTextArea getActiveTextArea() {
        Component component = getActiveDocument();
        if (component instanceof SqlEditorPanel editor) {
            return editor.getTextArea();
        }
        return component instanceof DdlViewerPanel viewer ? viewer.getTextArea() : null;
    }

    /**
     * The connection and session Outline analyses the active document's statements with: the query window's, or the DDL
     * tab's connection (its default session).
     */
    @Nullable
    private SqlOutlinePanel.Connection getActiveOutlineConnection() {
        Component component = getActiveDocument();
        if (component instanceof SqlEditorPanel editor) {
            return new SqlOutlinePanel.Connection(editor::getDataSourceContainer, editor::getExecutionContext);
        }
        return component instanceof DdlViewerPanel viewer ? new SqlOutlinePanel.Connection(viewer::getDataSourceContainer, () -> null) : null;
    }

    /**
     * The main window's selected tab changed: its query window's results and status cells go into the main window, and
     * its picker into the main tool bar unless the right pane is the part worked in ({@link #activeDocumentChanged}).
     */
    private void activeEditorChanged() {
        SqlEditorPanel editor = getTabEditor();
        // No query window: the card lets go of the last window's tab row (the Results card is hidden)
        attachResults(editor != null ? editor.getResultsView().getComponent() : null);
        resultsSplit.update();
        attachStatusLine();
        // A window that shares the connection's main context shares its commit mode with the other windows. Reading it
        // opens the window's session, which a query window moving in or out must not do to the tab that becomes selected
        if (editor != null && (!movingQueryWindow || editor.getExecutionContext() != null)) {
            editor.refreshTransactionMode();
        }
        activeDocumentChanged();
    }

    /**
     * The active document changed ({@link #getActiveDocument}): Outline, the Query actions, Link with Editor and Compare's
     * first choices follow it, and the main tool bar takes the query window of the main window's part worked in
     * ({@link #getMainWindowEditor}).
     * Switching between windows reads nothing from the server.
     */
    private void activeDocumentChanged() {
        sqlEditorToolBar.setActiveEditor(getMainWindowEditor());
        textCompareCommand.activeDocumentChanged(getActiveDocument());
        outlinePanel.setTextArea(getActiveTextArea(), getActiveOutlineConnection());
        updateQueryActions();
        linkExplorerToDocument();
    }

    /**
     * Puts a query window's tab row (its results, Messages, plan and terminal, {@link QueryResultsView}) into the Results
     * card, with the hide button at its right end. The tab row keeps the window's selected tab. A tab row of an inactive
     * window is not in the window and misses theme switches, so its look and feel is brought up to date here (also for
     * the hide button, which is out of the window while no query window is active).
     * The card is repainted: a tab row that had the card's bounds before is not moved by the layout, so without it
     * nothing asked to paint it and the previous window's results stayed on the screen (app change #18, a query window
     * with no results such as a Query Library tab).
     */
    private void attachResults(@Nullable JTabbedPane tabs) {
        if (tabs == attachedResults) {
            return;
        }
        if (attachedResults != null) {
            attachedResults.putClientProperty(FlatClientProperties.TABBED_PANE_TRAILING_COMPONENT, null);
            resultsArea.remove(attachedResults);
        }
        attachedResults = tabs;
        if (tabs != null) {
            updateLookAndFeel(tabs);
            updateLookAndFeel(resultTabsTrailing);
            tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TRAILING_COMPONENT, resultTabsTrailing);
            resultsArea.add(tabs, BorderLayout.CENTER);
        }
        resultsArea.revalidate();
        resultsArea.repaint();
    }

    /**
     * Brings a component that was out of the window (and missed theme switches) up to the current look and feel; also
     * used by {@link SqlEditorToolBar} for the pickers it puts in.
     */
    static void updateLookAndFeel(@NotNull JComponent component) {
        LookAndFeel lookAndFeel = UIManager.getLookAndFeel();
        if (component.getClientProperty(UPDATED_LAF_KEY) != lookAndFeel) {
            SwingUtilities.updateComponentTreeUI(component);
            component.putClientProperty(UPDATED_LAF_KEY, lookAndFeel);
        }
    }

    /**
     * Shows the status cells of the selected tab's query window in the main window's status bar; other documents (DDL,
     * tool documents) and the empty document area show the workspace text there. While the right pane is there the
     * cells are in the status bar under the left side instead, so that each side has its own under it (app change #203),
     * and the main window's bar keeps the workspace text; under a left side without a query window that bar is empty.
     */
    private void attachStatusLine() {
        // The status bar is made after the document tabs, whose listener calls this
        if (statusBar == null) {
            return;
        }
        SqlEditorPanel editor = getTabEditor();
        QueryStatusLine statusLine = editor != null ? editor.getStatusLine() : null;
        if (statusLine != null) {
            updateLookAndFeel(statusLine);
        }
        boolean split = rightPane != null;
        // The bar that lets go first: a line is in one bar at a time
        (split ? statusBar : leftStatusBar).setLine(null);
        (split ? leftStatusBar : statusBar).setLine(statusLine);
        leftStatusBar.setVisible(split);
    }

    private void updateQueryActions() {
        SqlEditorPanel editor = getActiveEditor();
        // The Query menu (and its shortcuts in every window) follows the active editor; each SQL Editor tool bar shows its
        // own window's query window by the same rule, on its own copies of the actions
        updateQueryActions(queryActions, editor);
        updateToolBarState(sqlEditorToolBar, getMainWindowEditor());
        for (QueryWindowPane pane : getQueryPanes()) {
            SqlEditorToolBar toolBar = pane.getToolBar();
            if (toolBar != null) {
                updateToolBarState(toolBar, pane.getEditor());
            }
        }
        statementRunActions.forEach(action -> action.setEnabled(editor != null && editor.canExecute()));
        loadPlanAction.setEnabled(editor != null && editor.canExplain());
        statementEditActions.forEach(action -> action.setEnabled(editor != null));
        variablesAction.setEnabled(editor != null && !editor.isExecuting());
        completeAction.setEnabled(editor != null);
        terminalAction.setEnabled(editor != null);
        terminalAction.putValue(Action.SELECTED_KEY, editor != null && editor.isTerminalEnabled());
        transactionLogAction.setEnabled(editor != null);
        pinResultsAction.setEnabled(editor != null);
        resultsBesideAction.putValue(Action.SELECTED_KEY, resultsSplit.isBeside());
        maximizeResultsAction.setEnabled(editor != null);
        maximizeResultsAction.putValue(Action.SELECTED_KEY, resultsSplit.isMaximized());
        saveAction.setEnabled(editor != null || getActiveDocument() instanceof TableDesignerPanel);
        saveAsAction.setEnabled(editor != null);
        // Results belong to a query window: without one, Ctrl+R and the View menu item are disabled and say why
        Action resultsToggle = resultsWindow.getToggleAction();
        resultsToggle.setEnabled(editor != null);
        resultsToggle.putValue(Action.SHORT_DESCRIPTION, editor != null ? null : UiKeys.format(CoreMessages.main_results_unavailable_tip, resultsToggle));
        saveAllAction.setEnabled(hasModifiedDocuments());
        updateActivityMonitorAction();
        editMenu.activeDocumentChanged();
    }

    /**
     * What a query window allows of the Query actions that a SQL Editor tool bar shows: enabled, selected, and the tool
     * tips that say what the action does or why it is off. The one rule for the Query menu's set (the active editor's)
     * and each tool bar's copies (its own window's query window, {@link #updateToolBarState}).
     *
     * @param editor the query window, or null (no query window: everything off)
     */
    private static void updateQueryActions(@NotNull SqlEditorToolBar.QueryActions actions, @Nullable SqlEditorPanel editor) {
        actions.execute().setEnabled(editor != null && editor.canExecute());
        actions.cancel().setEnabled(editor != null && editor.canCancel());
        actions.changeConnection().setEnabled(editor != null && editor.canChangeConnection());
        // The tool bar's first button says what it does: a window without a server chooses one
        actions.changeConnection().putValue(Action.SHORT_DESCRIPTION, editor != null && editor.getDataSourceContainer() == null
            ? EditorMessages.editor_sql_select_server : EditorMessages.editor_sql_change_connection);
        actions.estimatedPlan().setEnabled(editor != null && editor.canExplain());
        // A server that gives no actual plans (they would need a second run of the statements) has the toggle off from the
        // start, with the reason as its tool tip: its driver tells before connecting. A window without a server can turn it on
        boolean actualPlanUnsupported = editor != null && Boolean.FALSE.equals(editor.getActualPlanSupport());
        actions.actualPlan().setEnabled(editor != null && !actualPlanUnsupported);
        actions.actualPlan().putValue(Action.SELECTED_KEY, editor != null && !actualPlanUnsupported && editor.isIncludeActualPlan());
        actions.actualPlan().putValue(Action.SHORT_DESCRIPTION,
            actualPlanUnsupported ? EditorMessages.editor_sql_actual_plan_unsupported : CoreMessages.main_actual_plan_tip);
        // Ending the transaction needs it idle: a running statement or script of this window would be refused
        QMTransactionState transaction = editor == null ? null : editor.getOpenTransaction();
        boolean canEndTransaction = transaction != null && !transaction.isExecuting() && !editor.canCancel();
        actions.commit().setEnabled(canEndTransaction);
        actions.rollback().setEnabled(canEndTransaction);
        Boolean autoCommit = editor == null ? null : editor.getAutoCommit();
        actions.commitMode().setEnabled(editor != null && editor.canSwitchCommitMode());
        actions.commitMode().putValue(Action.SELECTED_KEY, Boolean.TRUE.equals(autoCommit));
        actions.commitMode().putValue(Action.SHORT_DESCRIPTION, CommitModeSwitch.describe(autoCommit, editor != null && editor.isSharedSession()));
    }

    /**
     * A SQL Editor tool bar shows the query window of its own window, whichever window is active: its Query buttons
     * ({@link #updateQueryActions(SqlEditorToolBar.QueryActions, SqlEditorPanel)}), its commit mode and why Actual Plan is off.
     */
    private static void updateToolBarState(@NotNull SqlEditorToolBar toolBar, @Nullable SqlEditorPanel editor) {
        updateQueryActions(toolBar.getQueryActions(), editor);
        toolBar.setActualPlanUnsupported(editor != null && Boolean.FALSE.equals(editor.getActualPlanSupport()));
        toolBar.setCommitMode(editor == null ? null : editor.getAutoCommit());
    }

    /**
     * Query &gt; Isolation Level, filled when the Query menu opens: the levels the active query window's database supports,
     * the session's level checked when it is known. Enabled when the commit mode could be switched (connected, nothing runs).
     */
    private static void fillIsolationMenu(@NotNull JMenu menu, @Nullable SqlEditorPanel editor) {
        menu.removeAll();
        List<DBPTransactionIsolation> levels = editor == null ? List.of() : editor.getIsolationLevels();
        menu.setEnabled(editor != null && editor.canSwitchCommitMode() && !levels.isEmpty());
        if (!menu.isEnabled()) {
            return;
        }
        DBPTransactionIsolation current = editor.getIsolationLevel();
        ButtonGroup group = new ButtonGroup();
        for (DBPTransactionIsolation level : levels) {
            boolean selected = current != null && current.getCode() == level.getCode();
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(level.getTitle(), selected);
            item.addActionListener(e -> {
                if (!selected) {
                    editor.switchIsolation(level);
                }
            });
            group.add(item);
            menu.add(item);
        }
    }

    /**
     * Activity Monitor needs a connection: the one selected in Object Explorer, or the active query window's. Without one
     * it is disabled and its tool tip says what to do.
     */
    private void updateActivityMonitorAction() {
        // The Object Explorer selection listener may run while the window is being built
        if (activityMonitorAction == null) {
            return;
        }
        boolean enabled = getCurrentConnection() != null;
        activityMonitorAction.setEnabled(enabled);
        activityMonitorAction.putValue(Action.SHORT_DESCRIPTION,
            enabled ? null : UiKeys.format(ToolbarMessages.toolbar_activity_monitor_disabled_tip, activityMonitorAction));
    }

    /**
     * The window's own tab row changes also while it is not active, so it shows the output of its run when the user comes
     * back; the Results card is shown for the active window only.
     */
    @Override
    public void showResults(@NotNull SqlEditorPanel editor, boolean messages) {
        if (messages) {
            editor.getResultsView().showMessages();
        } else {
            editor.getResultsView().showResult();
        }
        showResultsCard(editor);
    }

    /**
     * The Results card is the selected tab's; a separate query window or the right pane shows its results below its
     * editor at all times, so only its hidden mark goes, which would hide them once the window comes back as a tab.
     */
    private void showResultsCard(@NotNull SqlEditorPanel editor) {
        if (editor == getTabEditor()) {
            resultsWindow.setShown(true);
        } else if (getQueryPane(editor) != null) {
            editor.putClientProperty(RESULTS_HIDDEN_KEY, null);
        }
    }

    @Override
    public void revealNode(@NotNull DBNDatabaseNode node) {
        // Object Explorer is the first tool window
        toolWindows.get(0).setShown(true);
        explorerPanel.revealNode(node);
    }

    @Override
    public void showPlan(@NotNull SqlEditorPanel editor) {
        editor.getResultsView().showPlan();
        showResultsCard(editor);
    }

    @Override
    public void showTerminal(@NotNull SqlEditorPanel editor) {
        if (!editor.isTerminalEnabled()) {
            // Turned off while a run that started with it was going on: its output still goes to the (hidden) terminal
            showResults(editor, false);
            return;
        }
        editor.getResultsView().showTerminal();
        showResultsCard(editor);
    }

    /**
     * Query History: opens a recorded statement in a new query window of its connection, to run in the database/schema it
     * ran in ({@link #openRecordedText}). A bound statement (Query Library) binds its recorded values again: Execute runs
     * with them, a later run asks with them filled in.
     */
    private void openHistoryQuery(@Nullable DBPDataSourceContainer container, @NotNull QueryHistory.Entry entry, boolean execute) {
        SqlEditorPanel editor = openRecordedText(container, entry.getPlace(), entry.query());
        if (entry.parameters() != null) {
            editor.setRecordedParameters(new QueryParameterBinder.Recorded(entry.parameters()), execute);
        }
        if (execute) {
            editor.execute();
        }
        toFront();
    }

    /**
     * A new query window with a text that ran before, to run where it ran ({@link SqlEditorPanel#setRecordedPlace}): the
     * connection's default database may have the same tables.
     *
     * @param container the connection it ran on, or null when it no longer exists: the names mean nothing on another one
     */
    @NotNull
    private SqlEditorPanel openRecordedText(
        @Nullable DBPDataSourceContainer container,
        @Nullable SqlEditorPanel.RecordedPlace place,
        @NotNull String sql
    ) {
        SqlEditorPanel editor = openQueryEditor(container, null);
        if (container != null && place != null) {
            // Before a run opens the window's session
            editor.setRecordedPlace(place);
        }
        editor.setContent(SqlFileContent.newFile(sql), null);
        return editor;
    }

    @Override
    public void executionStateChanged(@NotNull SqlEditorPanel editor) {
        // Also a window whose tool bar shows it without being active (the main window's part, a separate window)
        if (editor == getActiveEditor() || editor == getTabEditor() || getQueryPane(editor) != null) {
            updateQueryActions();
        }
        if (editor == getActiveDocument()) {
            // Connected, disconnected or another session: Outline analyses the statements with the window's connection
            outlinePanel.connectionChanged();
        }
    }

    @Override
    public void titleChanged(@NotNull SqlEditorPanel editor) {
        int index = documentTabs.indexOfComponent(editor);
        if (index >= 0) {
            documentTabs.setTitleAt(index, editor.getTitle());
            documentTabs.setToolTipTextAt(index, editor.getToolTip());
            documentTabs.setIconAt(index, DocumentTabMenu.getTabIcon(editor, editor.getTabIcon()));
        }
        QueryWindowFrame frame = getQueryFrame(editor);
        if (frame != null) {
            frame.updateTitle();
        } else if (isOnRight(editor)) {
            rightPane.updateTab();
        }
        // The windows of its results name the query window
        editor.getResultsView().updateWindowTitles();
        // Modified or saved (Save All), or another connection (Activity Monitor, Link with Editor)
        saveAllAction.setEnabled(hasModifiedDocuments());
        updateActivityMonitorAction();
        if (editor == getActiveEditor()) {
            linkExplorerToDocument();
        }
    }

    /**
     * Query &gt; Query History and the SQL Editor tool bar's Query History button.
     */
    private void openQueryHistory() {
        QueryHistoryDialog.open(this, this::openHistoryQuery);
    }

    /**
     * Document tabs: the center document area's (all closable, but not while pinned; without tabs the area shows
     * {@link WelcomePanel}; their position, rows and menu are {@link DocumentTabMenu}'s), and the one-tab strip of a
     * separate query window ({@link QueryWindowFrame}, app change #178), so that a tab looks and closes the same in both.
     *
     * @param tabsChanged called after a tab was added or removed
     * @param closeTab    closes the tab at an index after its questions: the close button and a middle click
     */
    @NotNull
    static EditorTabbedPane createDocumentTabs(@NotNull Runnable tabsChanged, @NotNull IntConsumer closeTab) {
        EditorTabbedPane tabs = new EditorTabbedPane(tabsChanged);
        // DataGrip editor tabs: size.tab.editor; the selected tab is an Islands pill (IslandTabbedPaneUI), no underline.
        // In several rows (DocumentTabMenu) the rows stay where they are: the selected tab's row does not move next to the content
        tabs.putClientProperty(FlatClientProperties.STYLE, UiSizes.DOCUMENT_TABS_STYLE + "; rotateTabRuns: false"); //$NON-NLS-1$
        tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSE_CALLBACK, closeTab);
        tabs.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                // Middle click closes a tab, as in DataGrip and SSMS
                if (SwingUtilities.isMiddleMouseButton(e)) {
                    int index = tabs.indexAtLocation(e.getX(), e.getY());
                    if (index >= 0 && tabs.getComponentAt(index) instanceof JComponent component
                        && Boolean.TRUE.equals(component.getClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE))) {
                        closeTab.accept(index);
                    }
                }
            }
        });
        return tabs;
    }

    @NotNull
    private JMenuBar createMenuBar() {
        // macOS: the application menu has About, Options (Cmd+,) and Quit (Cmd+Q) (MacOSAppMenu, installDesktopHandlers in
        // ChromiteSwingApplication), so the window menus leave them out, as macOS applications do
        boolean appMenu = RuntimeUtils.isMacOS();
        JMenuItem exitItem = new JMenuItem(CoreMessages.main_menu_exit);
        exitItem.setMnemonic(KeyEvent.VK_X);
        exitItem.addActionListener(e -> requestExit());

        JMenu recentMenu = new JMenu(CoreMessages.main_menu_recent_files);
        recentMenu.setMnemonic(KeyEvent.VK_R);
        JMenu fileMenu = new JMenu(CoreMessages.main_menu_file);
        fileMenu.setMnemonic(KeyEvent.VK_F);
        fileMenu.add(new JMenuItem(explorerPanel.getNewConnectionAction()));
        fileMenu.add(new JMenuItem(newQueryAction));
        fileMenu.addSeparator();
        fileMenu.add(new JMenuItem(openFileAction));
        fileMenu.add(recentMenu);
        fileMenu.addSeparator();
        fileMenu.add(new JMenuItem(saveAction));
        fileMenu.add(new JMenuItem(saveAsAction));
        fileMenu.add(new JMenuItem(saveAllAction));
        fileMenu.addSeparator();
        JMenu importConnectionsMenu = new JMenu(ConnectionTransferMessages.transfer_menu_import_group);
        JMenuItem importConnectionsItem = new JMenuItem(ConnectionTransferMessages.transfer_menu_import_file);
        importConnectionsItem.addActionListener(e -> registeredServersPanel.showImported(ConnectionTransferCommands.importConnections(this, null)));
        importConnectionsMenu.add(importConnectionsItem);
        JMenuItem importOtherToolItem = new JMenuItem(ConnectionTransferMessages.transfer_menu_import_other);
        importOtherToolItem.addActionListener(e -> registeredServersPanel.showImported(ConnectionTransferCommands.importFromOtherTool(this)));
        importConnectionsMenu.add(importOtherToolItem);
        fileMenu.add(importConnectionsMenu);
        JMenuItem exportConnectionsItem = new JMenuItem(ConnectionTransferMessages.transfer_menu_export);
        exportConnectionsItem.addActionListener(e -> ConnectionTransferCommands.exportConnections(this, null));
        fileMenu.add(exportConnectionsItem);
        fileMenu.addSeparator();
        JMenuItem exportSettingsItem = new JMenuItem(SettingsTransferMessages.settings_menu_export);
        exportSettingsItem.addActionListener(e -> SettingsTransferCommands.exportSettings(this));
        fileMenu.add(exportSettingsItem);
        JMenuItem importSettingsItem = new JMenuItem(SettingsTransferMessages.settings_menu_import);
        importSettingsItem.addActionListener(e -> SettingsTransferCommands.importSettings(this, () -> scriptsPanel.reload()));
        fileMenu.add(importSettingsItem);
        JMenuItem undoSettingsItem = new JMenuItem(SettingsTransferMessages.settings_menu_undo);
        undoSettingsItem.addActionListener(e -> SettingsTransferCommands.undoImport(this, () -> scriptsPanel.reload()));
        fileMenu.add(undoSettingsItem);
        // Where the SWT product had it: File > Switch Workspace, before Exit (not on macOS, WorkspaceSwitch.isAvailable)
        JMenu switchWorkspaceMenu = WorkspaceSwitch.isAvailable() ? new JMenu(CoreMessages.workspace_menu_switch) : null;
        if (switchWorkspaceMenu != null) {
            fileMenu.addSeparator();
            fileMenu.add(switchWorkspaceMenu);
        }
        if (!appMenu) {
            fileMenu.addSeparator();
            fileMenu.add(exitItem);
        }
        onMenuSelected(fileMenu, () -> {
            fillRecentFilesMenu(recentMenu);
            if (switchWorkspaceMenu != null) {
                WorkspaceSwitch.fillMenu(switchWorkspaceMenu, this);
            }
        });
        fillRecentFilesMenu(recentMenu);

        JMenu queryMenu = new JMenu(CoreMessages.main_menu_query);
        queryMenu.setMnemonic(KeyEvent.VK_Q);
        queryMenu.add(new JMenuItem(executeQueryAction));
        queryMenu.add(new JMenuItem(cancelQueryAction));
        queryMenu.addSeparator();
        statementRunActions.forEach(action -> queryMenu.add(new JMenuItem(action)));
        queryMenu.addSeparator();
        statementEditActions.forEach(action -> queryMenu.add(new JMenuItem(action)));
        queryMenu.addSeparator();
        queryMenu.add(new JMenuItem(completeAction));
        JCheckBoxMenuItem autoCompleteItem = new JCheckBoxMenuItem(CoreMessages.main_auto_complete, SqlCompletionPopup.isAutoActivateOnLetters());
        autoCompleteItem.setToolTipText(CoreMessages.main_auto_complete_tip);
        autoCompleteItem.addActionListener(e -> SqlCompletionPopup.setAutoActivateOnLetters(autoCompleteItem.isSelected()));
        queryMenu.add(autoCompleteItem);
        queryMenu.addSeparator();
        queryMenu.add(new JMenuItem(estimatedPlanAction));
        queryMenu.add(new JMenuItem(loadPlanAction));
        queryMenu.add(new JCheckBoxMenuItem(actualPlanAction));
        queryMenu.add(new JCheckBoxMenuItem(terminalAction));
        queryMenu.addSeparator();
        queryMenu.add(new JMenuItem(debugAction));
        queryMenu.add(new JMenuItem(traceAction));
        queryMenu.add(new JMenuItem(nativeScriptAction));
        queryMenu.addSeparator();
        // SWT shortcuts of the active connection and schema selectors
        JMenuItem selectConnectionItem = new JMenuItem(ObjectExplorerMessages.oe_select_connection);
        selectConnectionItem.setToolTipText(ObjectExplorerMessages.oe_select_connection_tip);
        selectConnectionItem.setAccelerator(UiKeys.command(KeyEvent.VK_9));
        selectConnectionItem.addActionListener(e -> selectActiveConnection());
        queryMenu.add(selectConnectionItem);
        queryMenu.add(new JMenuItem(changeConnectionAction));
        JMenuItem selectSchemaItem = new JMenuItem(ObjectExplorerMessages.oe_select_schema);
        selectSchemaItem.setToolTipText(ObjectExplorerMessages.oe_select_schema_tip);
        selectSchemaItem.setAccelerator(UiKeys.command(KeyEvent.VK_0));
        selectSchemaItem.addActionListener(e -> selectActiveSchema());
        queryMenu.add(selectSchemaItem);
        queryMenu.addSeparator();
        queryMenu.add(new JMenuItem(commitAction));
        queryMenu.add(new JMenuItem(rollbackAction));
        queryMenu.add(new JMenuItem(transactionLogAction));
        queryMenu.add(new JCheckBoxMenuItem(commitModeAction));
        JMenu isolationMenu = new JMenu(LifecycleMessages.isolation_menu);
        isolationMenu.setToolTipText(LifecycleMessages.isolation_menu_tip);
        queryMenu.add(isolationMenu);
        queryMenu.addSeparator();
        queryMenu.add(new JMenuItem(pinResultsAction));
        queryMenu.addSeparator();
        JMenuItem historyItem = new JMenuItem(CoreMessages.main_query_history, UiIcons.get("history")); //$NON-NLS-1$
        historyItem.setToolTipText(CoreMessages.main_query_history_tip);
        historyItem.addActionListener(e -> openQueryHistory());
        queryMenu.add(historyItem);
        JMenuItem undoScriptItem = new JMenuItem(CoreMessages.main_undo_script);
        undoScriptItem.setToolTipText(CoreMessages.main_undo_script_tip);
        undoScriptItem.addActionListener(e -> openUndoScript());
        queryMenu.add(undoScriptItem);
        queryMenu.add(new JMenuItem(textCompareCommand.getAction()));
        queryMenu.add(new JMenuItem(queryLibraryPanel.getSaveToLibraryAction()));
        queryMenu.add(new JMenuItem(variablesAction));
        // Tools > Options changes the same setting
        onMenuSelected(queryMenu, () -> {
            autoCompleteItem.setSelected(SqlCompletionPopup.isAutoActivateOnLetters());
            SqlEditorPanel editor = getActiveEditor();
            debugAction.setEnabled(editor != null && DebugCommands.canDebug(editor.getSourceObject()));
            traceAction.setEnabled(editor != null && ExecutionTraceCommands.canTrace(editor.getSourceObject()));
            nativeScriptAction.setEnabled(editor != null && BackupRestoreCommands.findEditorTarget(editor) != null);
            fillIsolationMenu(isolationMenu, editor);
        });

        JMenu viewMenu = new JMenu(CoreMessages.main_menu_view);
        viewMenu.setMnemonic(KeyEvent.VK_V);
        for (ToolWindow toolWindow : toolWindows) {
            // The results panel opens the group of the result area (Results Beside the Editor, Maximize Results)
            if (toolWindow == resultsWindow) {
                viewMenu.addSeparator();
            }
            viewMenu.add(new JCheckBoxMenuItem(toolWindow.getToggleAction()));
        }
        viewMenu.add(new JCheckBoxMenuItem(resultsBesideAction));
        viewMenu.add(new JCheckBoxMenuItem(maximizeResultsAction));
        viewMenu.addSeparator();
        viewMenu.add(createThemeMenu());
        viewMenu.add(createCompactModeItem());

        JMenuItem aboutItem = new JMenuItem(NLS.bind(CoreMessages.main_about, GeneralUtils.getProductName()));
        aboutItem.setMnemonic(KeyEvent.VK_A);
        aboutItem.addActionListener(e -> AboutDialog.open(this));

        JMenuItem diagnosticsItem = new JMenuItem(SupportMessages.support_menu_diagnostics);
        diagnosticsItem.addActionListener(e -> SupportCommands.collectDiagnostics(this));
        JMenuItem clearHistoryItem = new JMenuItem(SupportMessages.support_menu_clear_history);
        clearHistoryItem.addActionListener(e -> SupportCommands.clearHistory(this));
        JMenuItem resetSettingsItem = new JMenuItem(SupportMessages.support_menu_reset);
        resetSettingsItem.addActionListener(e -> SupportCommands.resetSettings(this));
        JMenu helpMenu = new JMenu(CoreMessages.main_menu_help);
        helpMenu.setMnemonic(KeyEvent.VK_H);
        helpMenu.add(diagnosticsItem);
        helpMenu.add(clearHistoryItem);
        helpMenu.add(resetSettingsItem);
        // macOS: About is in the application menu
        if (!appMenu) {
            helpMenu.addSeparator();
            helpMenu.add(aboutItem);
        }

        JMenuItem optionsItem = new JMenuItem(CoreMessages.main_options);
        optionsItem.setMnemonic(KeyEvent.VK_O);
        optionsItem.addActionListener(e -> OptionsDialog.open(this));
        JMenuItem activityMonitorItem = new JMenuItem(activityMonitorAction);
        activityMonitorItem.setMnemonic(KeyEvent.VK_A);
        JMenuItem locksItem = new JMenuItem(CoreMessages.main_locks);
        locksItem.setMnemonic(KeyEvent.VK_L);
        locksItem.addActionListener(e -> openActivityMonitor(ActivityMonitorPanel.LOCKS_TAB));
        JMenuItem dashboardItem = new JMenuItem(DashboardMessages.dashboard_command);
        dashboardItem.setToolTipText(DashboardMessages.dashboard_command_tip);
        dashboardItem.addActionListener(e -> openActivityMonitor(ActivityMonitorPanel.OVERVIEW_TAB));
        JMenuItem openTransactionsItem = new JMenuItem(CoreMessages.main_open_transactions);
        openTransactionsItem.setToolTipText(CoreMessages.main_open_transactions_tip);
        openTransactionsItem.addActionListener(e -> OpenTransactionsDialog.open(this));
        JMenuItem findObjectsItem = new JMenuItem(CoreMessages.main_find_objects);
        findObjectsItem.setMnemonic(KeyEvent.VK_F);
        findObjectsItem.addActionListener(e -> openObjectSearch(explorerPanel.getSelectedNode()));
        JMenuItem compareSchemasItem = new JMenuItem(CompareMessages.compare_command);
        compareSchemasItem.setToolTipText(CompareMessages.compare_command_tip);
        compareSchemasItem.addActionListener(e -> SchemaComparePanel.open(this, explorerPanel.getSelectedNode()));
        JMenuItem compareDataItem = new JMenuItem(CompareMessages.compare_data_command);
        compareDataItem.setToolTipText(CompareMessages.compare_data_command_tip);
        compareDataItem.addActionListener(e -> DataComparePanel.open(this, explorerPanel.getSelectedNavigatorNodes()));
        JMenuItem driverManagerItem = new JMenuItem(DriverManagerMessages.drivermgr_menu);
        driverManagerItem.setToolTipText(DriverManagerMessages.drivermgr_menu_tip);
        driverManagerItem.addActionListener(e -> DriverManagerDialog.open(this));
        JMenuItem networkProfilesItem = new JMenuItem(ConnectionMessages.profiles_menu);
        networkProfilesItem.setToolTipText(ConnectionMessages.profiles_menu_tip);
        networkProfilesItem.addActionListener(e -> NetworkProfilesDialog.open(this, DBWorkbench.getPlatform().getWorkspace().getActiveProject()));
        JMenuItem sshTunnelsItem = new JMenuItem(ConnectionMessages.tunnels_menu);
        sshTunnelsItem.setToolTipText(ConnectionMessages.tunnels_menu_tip);
        sshTunnelsItem.addActionListener(e -> SshTunnelsDialog.open(this));
        JMenu toolsMenu = new JMenu(CoreMessages.main_menu_tools);
        toolsMenu.setMnemonic(KeyEvent.VK_T);
        toolsMenu.add(activityMonitorItem);
        toolsMenu.add(locksItem);
        toolsMenu.add(dashboardItem);
        AdminViewCommands.addMenuItems(toolsMenu, this::openActivityMonitor);
        toolsMenu.add(openTransactionsItem);
        toolsMenu.addSeparator();
        toolsMenu.add(findObjectsItem);
        toolsMenu.add(compareSchemasItem);
        toolsMenu.add(compareDataItem);
        // SWT's Database > Tasks had the recent tasks; Database Tasks itself is in View
        JMenu recentTasksMenu = new JMenu(DatabaseTasksMessages.tasks_recent);
        toolsMenu.add(recentTasksMenu);
        toolsMenu.addSeparator();
        toolsMenu.add(driverManagerItem);
        toolsMenu.add(networkProfilesItem);
        toolsMenu.add(sshTunnelsItem);
        // macOS: Options is in the application menu, so no separator would be left last
        if (!appMenu) {
            toolsMenu.addSeparator();
            toolsMenu.add(optionsItem);
        }
        // Read when Tools opens, as File > Recent Files: the list follows runs and deleted tasks
        onMenuSelected(toolsMenu, () -> databaseTasksPanel.fillRecentTasksMenu(recentTasksMenu, this));
        databaseTasksPanel.fillRecentTasksMenu(recentTasksMenu, this);

        JMenu windowMenu = new JMenu(CoreMessages.main_menu_window);
        windowMenu.setMnemonic(KeyEvent.VK_W);
        onMenuSelected(windowMenu, () -> fillWindowMenu(windowMenu));
        fillWindowMenu(windowMenu);

        // SSMS order
        JMenuBar menuBar = new JMenuBar() {
            @Override
            public void updateUI() {
                super.updateUI();
                // macOS: the menus go to the screen menu bar, also after a theme change
                MacOSScreenMenuBar.attach(this);
            }
        };
        menuBar.add(fileMenu);
        editMenu.getMenu().addSeparator();
        editMenu.getMenu().add(SqlEditCommands.createAdvancedMenu(this::getActiveTextArea));
        menuBar.add(editMenu.getMenu());
        menuBar.add(viewMenu);
        menuBar.add(queryMenu);
        menuBar.add(toolsMenu);
        menuBar.add(windowMenu);
        menuBar.add(helpMenu);
        // View and Tools act on the main window's Results card and tool windows: not bound in a separate query window
        queryWindowMenus = List.of(fileMenu, editMenu.getMenu(), queryMenu, windowMenu);
        return menuBar;
    }

    /**
     * Window menu (SSMS): Reset Window Layout, Reopen Closed Tab (also when no tab is left for the tab menu), then the
     * open documents, rebuilt each time the menu opens: the document tabs, then after a separator the query windows in
     * windows of their own (app change #176), numbered on across both. The active document ({@link #getActiveDocument})
     * is checked; choosing a separate window brings it to the front with the focus in its editor.
     */
    private void fillWindowMenu(@NotNull JMenu windowMenu) {
        windowMenu.removeAll();
        JMenuItem resetItem = new JMenuItem(CoreMessages.main_reset_layout);
        resetItem.setMnemonic(KeyEvent.VK_R);
        resetItem.addActionListener(e -> resetWindowLayout());
        windowMenu.add(resetItem);
        windowMenu.add(new JMenuItem(documentTabMenu.getReopenAction()));
        Component activeDocument = getActiveDocument();
        if (documentTabs.getTabCount() > 0) {
            windowMenu.addSeparator();
        }
        for (int i = 0; i < documentTabs.getTabCount(); i++) {
            int index = i;
            JMenuItem item = createWindowItem(i, documentTabs.getTitleAt(i), documentTabs.getToolTipTextAt(i),
                documentTabs.getComponentAt(i) == activeDocument);
            item.addActionListener(e -> {
                if (index < documentTabs.getTabCount()) {
                    // Also from a separate query window's Window menu: the main window comes to the front (app change 247)
                    showDocumentTab(index);
                    // The tabs become the part worked in, also while the right pane was (app change #200)
                    activateMainWindowPane(null, true);
                }
            });
            windowMenu.add(item);
        }
        List<SqlEditorPanel> separateEditors = getSeparateEditors();
        if (!separateEditors.isEmpty()) {
            // The windows apart from the tabs: their items look like the tabs' (the same titles)
            windowMenu.addSeparator();
        }
        for (int i = 0; i < separateEditors.size(); i++) {
            SqlEditorPanel editor = separateEditors.get(i);
            JMenuItem item = createWindowItem(documentTabs.getTabCount() + i, editor.getTitle(), editor.getToolTip(), editor == activeDocument);
            item.addActionListener(e -> {
                if (getEditors().contains(editor)) {
                    showQueryWindow(editor);
                    SwingUtilities.invokeLater(editor::focusEditor);
                }
            });
            windowMenu.add(item);
        }
    }

    /**
     * A Window menu item of an open document: its number (mnemonic 1-9), title and tab tool tip. No icon: the radio mark
     * shows the active document.
     */
    @NotNull
    private static JMenuItem createWindowItem(int index, @NotNull String title, @Nullable String toolTip, boolean active) {
        JRadioButtonMenuItem item = new JRadioButtonMenuItem((index + 1) + " " + title, active);
        if (index < 9) {
            item.setMnemonic(KeyEvent.VK_1 + index);
        }
        item.setToolTipText(toolTip);
        return item;
    }

    /**
     * Window &gt; Reset Window Layout: the default docking layout (floating tool windows docked again, Query Library and
     * Chromite Agent shown in the right column, Properties hidden) and the results with their default height, shown again
     * in every query window (still hidden without one). A separate window shows its results at all times, but loses the
     * mark too: it would hide them once the window comes back as a tab.
     */
    private void resetWindowLayout() {
        toolWindowDocking.resetLayout();
        for (SqlEditorPanel editor : getEditors()) {
            editor.putClientProperty(RESULTS_HIDDEN_KEY, null);
        }
        resultsSplit.setBeside(false, false);
        resultsSplit.reset();
        updateQueryActions();
    }

    /**
     * The welcome content while no document tab is open (it comes back when the last one is closed). Called once a tab
     * add or remove has finished ({@link EditorTabbedPane}), because the card switch lays out the tab pane at once.
     */
    private void updateDocumentCard() {
        ((CardLayout) documentCards.getLayout()).show(documentCards, documentTabs.getTabCount() == 0 ? WELCOME_CARD : DOCUMENTS_CARD);
    }

    private static void onMenuSelected(@NotNull JMenu menu, @NotNull Runnable task) {
        menu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                task.run();
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });
    }

    @NotNull
    private static JMenu createThemeMenu() {
        JMenu themeMenu = new JMenu(CoreMessages.main_menu_theme);
        themeMenu.setMnemonic(KeyEvent.VK_T);
        ButtonGroup group = new ButtonGroup();
        ChromiteTheme.Choice current = ChromiteTheme.getSavedChoice();
        List<JRadioButtonMenuItem> themeItems = new ArrayList<>();
        for (ChromiteTheme.Choice choice : ChromiteTheme.Choice.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(choice.getLabel(), choice == current);
            item.setMnemonic(choice.getLabel().charAt(0));
            item.addActionListener(e -> {
                if (ChromiteTheme.getSavedChoice() != choice) {
                    choice.apply();
                }
            });
            group.add(item);
            themeMenu.add(item);
            themeItems.add(item);
        }
        themeMenu.addSeparator();
        JMenu iconStyleMenu = new JMenu(CoreMessages.main_menu_icon_style);
        iconStyleMenu.setMnemonic(KeyEvent.VK_I);
        ButtonGroup iconStyleGroup = new ButtonGroup();
        UiIconStyle currentIconStyle = UiIconStyle.getCurrent();
        for (UiIconStyle iconStyle : UiIconStyle.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(iconStyle.getLabel(), iconStyle == currentIconStyle);
            item.addActionListener(e -> {
                if (UiIconStyle.getCurrent() != iconStyle) {
                    iconStyle.apply();
                }
            });
            iconStyleGroup.add(item);
            iconStyleMenu.add(item);
        }
        themeMenu.add(iconStyleMenu);
        // Tools > Options changes the same settings
        onMenuSelected(themeMenu, () -> {
            ChromiteTheme.Choice choice = ChromiteTheme.getSavedChoice();
            UiIconStyle iconStyle = UiIconStyle.getCurrent();
            for (int i = 0; i < themeItems.size(); i++) {
                themeItems.get(i).setSelected(ChromiteTheme.Choice.values()[i] == choice);
            }
            for (int i = 0; i < iconStyleMenu.getItemCount(); i++) {
                iconStyleMenu.getItem(i).setSelected(UiIconStyle.values()[i] == iconStyle);
            }
        });
        return themeMenu;
    }

    /**
     * View &gt; Compact Mode: density C (lower rows, tool bars, tabs and status lines) instead of the default density B,
     * switched at runtime and saved ({@link UiDensity}).
     */
    @NotNull
    private static JMenuItem createCompactModeItem() {
        JCheckBoxMenuItem item = new JCheckBoxMenuItem(CoreMessages.main_menu_compact_mode, UiDensity.isCompact());
        item.setMnemonic(KeyEvent.VK_C);
        item.addActionListener(e -> {
            if (item.isSelected() != UiDensity.isCompact()) {
                UiDensity.apply(item.isSelected());
            }
        });
        return item;
    }

    private void rememberNormalBounds() {
        if (isShowing() && (getExtendedState() & Frame.MAXIMIZED_BOTH) == 0) {
            normalBounds = getBounds();
        }
    }

    /**
     * Restores the window bounds and the tool windows from the preferences. Saved bounds that are no longer
     * on any screen (e.g. a disconnected monitor) are ignored.
     */
    private void restoreLayout() {
        DBPPreferenceStore preferences = getPreferences();
        Rectangle bounds = parseBounds(preferences.getString(PREF_BOUNDS));
        if (bounds != null && isOnScreen(bounds)) {
            setBounds(bounds);
        } else {
            setSize(DEFAULT_SIZE);
            setLocationRelativeTo(null);
        }
        normalBounds = getBounds();
        if (preferences.getBoolean(PREF_MAXIMIZED)) {
            setExtendedState(Frame.MAXIMIZED_BOTH);
        }
        toolWindowDocking.restoreLayout(preferences);
        // The size saved for the results is their width when they are beside the documents
        resultsSplit.setBeside(preferences.getBoolean(PREF_RESULTS_BESIDE), false);
        resultsSplit.load(preferences);
    }

    private void saveLayout() {
        DBPPreferenceStore preferences = getPreferences();
        Rectangle bounds = normalBounds != null ? normalBounds : getBounds();
        preferences.setValue(PREF_BOUNDS, bounds.x + "," + bounds.y + "," + bounds.width + "," + bounds.height); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        preferences.setValue(PREF_MAXIMIZED, (getExtendedState() & Frame.MAXIMIZED_BOTH) != 0);
        toolWindowDocking.saveLayout(preferences);
        resultsSplit.save(preferences);
        preferences.setValue(PREF_RESULTS_BESIDE, resultsSplit.isBeside());
        PrefUtils.savePreferenceStore(preferences);
    }

    @Nullable
    private static Rectangle parseBounds(@Nullable String value) {
        if (CommonUtils.isEmpty(value)) {
            return null;
        }
        String[] parts = value.split(","); //$NON-NLS-1$
        if (parts.length != 4) {
            return null;
        }
        try {
            Rectangle bounds = new Rectangle(
                Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim()));
            return bounds.width >= 400 && bounds.height >= 300 ? bounds : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isOnScreen(@NotNull Rectangle bounds) {
        for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            Rectangle screen = device.getDefaultConfiguration().getBounds();
            Rectangle visible = screen.intersection(bounds);
            if (visible.width >= 100 && visible.height >= 50) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        return ChromiteSwingActivator.getInstance().getPreferences();
    }

    /**
     * Document tabs whose tab row has the editor background (bg.editor), like the DataGrip editor tabs.
     * <ul>
     *     <li>The background is set after every look and feel change as a plain (non-UIResource) color: the scrolling
     *     tab row copies it only from a background change event, which a FlatLaf style value does not always fire when
     *     the theme is switched at runtime (the tabs then kept the panel color).</li>
     *     <li>Opaque, because FlatLaf tabbed panes are not: the empty part of the tab row would show the parent's panel color.</li>
     *     <li>The UI is {@link IslandTabbedPaneUI} (Islands pill tabs, close buttons of the selected and the hovered tab only).</li>
     *     <li>Tab adds and removes are reported ({@code tabsChanged}, the empty document area) after {@code insertTab} /
     *     {@code removeTabAt} has finished, not from a {@code ContainerListener}. A container event comes in the middle of
     *     the add, and {@code BasicTabbedPaneUI} keeps its per-tab title views in step from its own container listener,
     *     which {@code updateUI} adds again behind every listener added before. After a theme switch, the card switch
     *     (a synchronous layout) ran before the UI knew the new tab: {@code ArrayIndexOutOfBoundsException}, and the tab
     *     pane stayed broken. All adds and removes ({@code addTab}, {@code add}, {@code remove}, {@code removeAll}) go
     *     through these two methods.</li>
     *     <li>{@link #moveTab} is the one way to move a tab (pinning in {@link DocumentTabMenu}, dragging in
     *     {@link DocumentTabDrag}, app change #171). Swing has no move API, so it removes the tab and inserts it again,
     *     and while it does, the selection events stay out: removing the selected tab would otherwise make its neighbour
     *     the active document for a moment (Results, tool bar, status line and Link with Editor follow it, and Link with
     *     Editor can load Object Explorer nodes). The dragged tab's landing place is painted over the tabs
     *     ({@link #setDropIndicator}).</li>
     * </ul>
     */
    static final class EditorTabbedPane extends JTabbedPane {
        private final Runnable tabsChanged;
        // EDT only: moveTab is removing and inserting a tab
        private boolean moving;
        @Nullable
        private Rectangle dropIndicator;

        EditorTabbedPane(@NotNull Runnable tabsChanged) {
            this.tabsChanged = tabsChanged;
            setOpaque(true);
        }

        @Override
        public void insertTab(String title, Icon icon, Component component, String tip, int index) {
            super.insertTab(title, icon, component, tip, index);
            if (!moving) {
                tabsChanged.run();
            }
        }

        @Override
        public void removeTabAt(int index) {
            super.removeTabAt(index);
            if (!moving) {
                tabsChanged.run();
            }
        }

        @Override
        protected void fireStateChanged() {
            if (!moving) {
                super.fireStateChanged();
            }
        }

        /**
         * Moves a tab with everything it carries: title, icon, tool tip, tab component and enabled state as tab
         * attributes; pin state, closable property and the document itself (caret, scroll position, running query,
         * results, modified mark) stay on the component. The selection stays on the tab, and the keyboard focus goes
         * back into it when it was there. The per-tab colors, disabled icon and mnemonic are not copied: no document tab
         * sets them, and their getters return values derived from the pane and the icon that copying would freeze.
         */
        void moveTab(int from, int to) {
            int count = getTabCount();
            if (from == to || from < 0 || to < 0 || from >= count || to >= count) {
                return;
            }
            // FlatLaf swaps the close button's tool tip into the hovered tab and puts it back by index later: put it
            // back now, so that it neither travels with the tab nor lands on another one
            dispatchEvent(new MouseEvent(this, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, -1, -1, 0, false));
            Component component = getComponentAt(from);
            String title = getTitleAt(from);
            Icon icon = getIconAt(from);
            String toolTip = getToolTipTextAt(from);
            Component tabComponent = getTabComponentAt(from);
            boolean enabled = isEnabledAt(from);
            boolean selected = getSelectedIndex() == from;
            Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            boolean focused = focusOwner != null && SwingUtilities.isDescendingFrom(focusOwner, component);
            moving = true;
            try {
                removeTabAt(from);
                insertTab(title, icon, component, toolTip, to);
                setTabComponentAt(to, tabComponent);
                setEnabledAt(to, enabled);
                if (selected) {
                    setSelectedIndex(to);
                }
            } finally {
                moving = false;
            }
            if (selected) {
                // One selection event for the whole move: the same document is active, at its new place
                fireStateChanged();
                if (focused) {
                    focusOwner.requestFocusInWindow();
                }
            }
            // The rollover (hovered tab, close button) of the tabs as they are now
            Point mouse = getMousePosition(true);
            if (mouse != null) {
                dispatchEvent(new MouseEvent(this, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, mouse.x, mouse.y, 0, false));
            }
        }

        /**
         * Where a dragged tab will land ({@link DocumentTabDrag}), painted over the tabs; null for none.
         */
        void setDropIndicator(@Nullable Rectangle indicator) {
            if (Objects.equals(indicator, dropIndicator)) {
                return;
            }
            dropIndicator = indicator;
            repaint();
        }

        /**
         * Whether a point is on the close button of a tab (a press there closes the tab instead of dragging it).
         */
        boolean isCloseButtonAt(int index, @NotNull Point point) {
            return getUI() instanceof IslandTabbedPaneUI ui && ui.isCloseButtonAt(index, point);
        }

        @Override
        public void paint(Graphics g) {
            super.paint(g);
            // Over the children: in the scrolling layout the tabs are painted by a child (the tab viewport)
            if (dropIndicator != null) {
                Color color = UIManager.getColor("TabbedPane.underlineColor"); //$NON-NLS-1$
                g.setColor(color != null ? color : getForeground());
                g.fillRect(dropIndicator.x, dropIndicator.y, dropIndicator.width, dropIndicator.height);
            }
        }

        @Override
        public void updateUI() {
            setUI(new IslandTabbedPaneUI());
            Color background = UIManager.getColor("Chromite.editorBackground"); //$NON-NLS-1$
            if (background != null) {
                setBackground(new Color(background.getRGB()));
            }
        }
    }

    /**
     * Islands editor tabs (EditorTabs.* of ManyIslands*.theme.json): the selected tab is a rounded pill with a 1px
     * border (Chromite.island.tabSelected*, or tabInactive* when the tabs don't have the focus), 6px below and above the
     * tab row edges (tabInsets -6); a hovered tab gets a pill of tab-bg-hovered. No underline.
     * The pill is painted as the tab border, which FlatLaf paints before the close button and the title.
     */
    private static final class IslandTabbedPaneUI extends ChromiteTabbedPaneUI {
        @Override
        protected void paintTabBackground(Graphics g, int tabPlacement, int tabIndex, int x, int y, int w, int h, boolean isSelected) {
            // The tab row background is the tabbed pane's own (opaque) background; pills are painted in paintTabBorder
        }

        @Override
        protected void paintTabBorder(Graphics g, int tabPlacement, int tabIndex, int x, int y, int w, int h, boolean isSelected) {
            boolean focused = isTabbedPaneOrChildFocused();
            Color fill;
            Color border = null;
            if (isSelected) {
                fill = UIManager.getColor(focused ? "Chromite.island.tabSelectedBackground" : "Chromite.island.tabInactiveBackground"); //$NON-NLS-1$ //$NON-NLS-2$
                border = UIManager.getColor(focused ? "Chromite.island.tabSelectedBorderColor" : "Chromite.island.tabInactiveBorderColor"); //$NON-NLS-1$ //$NON-NLS-2$
            } else if (tabIndex == getRolloverTab()) {
                fill = UIManager.getColor("Chromite.island.tabHoverBackground"); //$NON-NLS-1$
            } else {
                return;
            }
            int arc = UIScale.scale(UIManager.getInt("Chromite.island.tabArc")); //$NON-NLS-1$
            int insetY = UiSizes.get(UiSizes.DOCUMENT_TAB_PILL_INSET);
            int insetX = UIScale.scale(2);
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                float px = x + insetX;
                float py = y + insetY;
                float pw = w - 2 * insetX;
                float ph = h - 2 * insetY;
                if (fill != null) {
                    g2.setColor(fill);
                    g2.fill(new RoundRectangle2D.Float(px, py, pw, ph, arc, arc));
                }
                if (border != null) {
                    g2.setColor(border);
                    g2.draw(new RoundRectangle2D.Float(px + 0.5f, py + 0.5f, pw - 1, ph - 1, arc, arc));
                }
            } finally {
                g2.dispose();
            }
        }

        @Override
        protected void paintTabSelection(Graphics g, int tabPlacement, int tabIndex, int x, int y, int w, int h) {
            // No underline in Islands: the pill shows the selection
        }

        /**
         * DataGrip: the close button (×) shows on the selected tab and on the tab under the mouse only. Its space stays
         * reserved on every closable tab, so the tabs don't change width when the mouse moves over them. A click on a
         * hidden button can't happen: the tab under the mouse is the hovered one, whose button is shown.
         */
        @Override
        protected void paintTabCloseButton(Graphics g, int tabIndex, int x, int y, int w, int h) {
            if (tabIndex == tabPane.getSelectedIndex() || tabIndex == getRolloverTab()) {
                super.paintTabCloseButton(g, tabIndex, x, y, w, h);
            }
        }
    }

    /**
     * Islands canvas (main-window-bg): the background around the cards, under the main tool bar and the status bar.
     */
    static class CanvasPanel extends JPanel {
        CanvasPanel(@NotNull LayoutManager layout) {
            super(layout);
        }

        @Override
        public void updateUI() {
            super.updateUI();
            Color canvas = UIManager.getColor("Chromite.island.canvas"); //$NON-NLS-1$
            if (canvas != null) {
                setBackground(canvas);
            }
        }
    }

    /**
     * Split pane between islands: its divider is the 6px canvas gap between two cards (size.divider, Island.borderWidth),
     * draggable but without a line or FlatLaf's grip dots ({@code SplitPaneDivider.style = plain} paints nothing).
     * The split pane paints the canvas color, so the gap shows the canvas; set again on every look and feel change.
     */
    static final class LineSplitPane extends JSplitPane {
        LineSplitPane(int orientation) {
            super(orientation);
        }

        @Override
        public void updateUI() {
            super.updateUI();
            Color canvas = UIManager.getColor("Chromite.island.canvas"); //$NON-NLS-1$
            if (canvas != null) {
                setBackground(canvas);
            }
            if (getUI() instanceof BasicSplitPaneUI splitPaneUI && splitPaneUI.getDivider() != null) {
                splitPaneUI.getDivider().setBorder(BorderFactory.createEmptyBorder());
            }
        }
    }

    /**
     * Status bar (size.statusBar) on the Islands canvas, without a separator line (StatusBar.background =
     * main-window-bg, topBorderWidth 0); the background is set again on theme changes. Its text is text.primary like
     * the query window's cells: text.secondary was hard to read on the dark canvas (app change #55).
     * While a query window is active it shows that window's status cells ({@link QueryStatusLine}) instead of the
     * workspace text, and the whole bar is painted in the window connection's color (user decision 2026-11-08), with
     * the text color the line picked when the theme's text is unreadable on it ({@link #STATUS_BAR_FOREGROUND_KEY},
     * also read by the update progress at the right end, {@link UpdateUi}).
     */
    static final class StatusBar extends JPanel {
        private final JLabel statusLabel;
        @Nullable
        private QueryStatusLine line;
        private final PropertyChangeListener bandListener = e -> applyBand();

        StatusBar(@NotNull String statusText) {
            super(new BorderLayout());
            statusLabel = new JLabel(statusText);
            statusLabel.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(12), 0, UIScale.scale(12)));
            add(statusLabel, BorderLayout.WEST);
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            return new Dimension(size.width, UiSizes.get(UiSizes.STATUS_BAR_HEIGHT));
        }

        void setText(@NotNull String text) {
            statusLabel.setText(text);
        }

        /**
         * The active query window's status cells in place of the workspace text, or null for none.
         */
        void setLine(@Nullable QueryStatusLine line) {
            if (line == this.line) {
                return;
            }
            if (this.line != null) {
                this.line.removePropertyChangeListener(QueryStatusLine.BAND_PROPERTY, bandListener);
                remove(this.line);
            }
            this.line = line;
            if (line != null) {
                // Its connection color follows tab switches, connection settings and theme changes
                line.addPropertyChangeListener(QueryStatusLine.BAND_PROPERTY, bandListener);
                add(line, BorderLayout.CENTER);
            }
            statusLabel.setVisible(line == null);
            applyBand();
            revalidate();
        }

        /**
         * The connection color of the shown query window as the background (the canvas without one), and its text color
         * for the update progress.
         */
        private void applyBand() {
            Color band = line != null ? line.getBandColor() : null;
            Color background = band != null ? band : UIManager.getColor("Chromite.island.canvas"); //$NON-NLS-1$
            if (background != null) {
                setBackground(background);
            }
            putClientProperty(STATUS_BAR_FOREGROUND_KEY, line != null ? line.getBandForeground() : null);
            repaint();
        }

        @Override
        public void updateUI() {
            super.updateUI();
            // Called by the super constructor too, before the fields are set
            applyBand();
        }
    }
}
