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
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.DocumentTabMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.ui.swing.internal.GridNavMessages;
import com.seizia.chromite.ui.swing.internal.TerminalMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.utils.GeneralUtils;

import javax.swing.*;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.*;
import java.awt.dnd.DragSource;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * 쿼리 창 하나의 결과 영역: 위 탭 {@code Grid | Text | Messages | Server Output | Execution plan | Terminal}, Grid 안 아래쪽 자식 탭
 * {@code Result 1 | Result 2 | …}.
 *
 * 설계: 결과는 쿼리 창마다 따로 있다. 탭 줄도 쿼리 창마다 하나이고, 메인 창이 활성 쿼리 창의 위 탭 줄을 Results 카드에 통째로 끼운다
 * ({@link MainFrame}). 탭 줄이 쿼리 창의 것이라 고른 탭(위 탭과 자식 탭)은 창을 바꿨다 돌아와도 그대로다(따로 기억할 상태가 없다).
 * <ul>
 *     <li>두 단계 탭(2026-11-11 사용자 결정, 앱 변경 #54, 2026-11-08 #7의 한 줄 탭을 바꿈): 위 탭은 종류별이고 순서가 고정이다. 결과가 몇 개든
 *     Messages·Server Output·계획 탭 자리가 밀리지 않게 하려는 것이다. 결과 집합은 Grid 안의 자식 탭(엑셀 시트처럼 아래쪽) "Result 1",
 *     "Result 2"…이고 자식 탭은 결과 뷰어({@link ResultSetViewerPanel}) 하나를 채운다. 이름은 화면 언어와 관계없이 영어다. 결과가 하나여도 자식 탭
 *     줄을 보인다. 번호는 실행마다 1부터, 결과가 나온 순서다. 자식 탭 도구 설명은 그 결과를 만든 SQL의 첫 줄이다. 자식 탭이 넘치면 FlatLaf의 탭 줄
 *     스크롤과 숨은 탭 목록이다.</li>
 *     <li>Text: Grid의 자식 탭 모두를 그 순서대로 고정폭 글자로 이어 쓴다(SSMS "Results to Text"를 실행 뒤에 고르는 보기). 탭이 앞에 있을 때만
 *     만들고, 결과가 늘거나 다시 읽히면 다시 만든다. 결과마다의 보기 단추(텍스트 보기 포함)는 결과 뷰어에 그대로 있다.</li>
 *     <li>계획과 터미널 내용은 쿼리 창이 넘긴다. Terminal은 쿼리 창이 켰을 때만 맨 끝에 붙는다.</li>
 *     <li>앞으로 오는 탭: 실행을 시작하면 Messages(아직 결과가 없다), 그 실행의 첫 결과가 나오면 Grid와 Result 1이다. 뒤의 결과는 자식 탭만
 *     생기고 사용자가 고른 탭을 빼앗지 않는다. 오류로 멈췄거나 결과가 없으면 쿼리 창이 Messages를 앞으로 가져온다.</li>
 *     <li>Messages: 쿼리별 행 수, 실행 시간, 경고, 오류를 차례로 쓴다. 오류는 빨간색이다. 원인을 바꾸는 곳이 있는 오류는 그 아래 줄에 그곳을 여는 링크가 붙는다
 *     ({@link ErrorAction}). 결과 표의 저장 결과와 저장 오류도 여기에 쓴다.
 *     오류가 있으면 탭에 오류 점과 개수를 붙인다(오류에서 멈추지 않고 이어 가는 설정에서도 오류가 있었음을 알린다). 다음 실행에서 지운다.</li>
 *     <li>Server Output: 서버가 낸 출력만(DBMS_OUTPUT, PRINT, RAISE NOTICE 등, 무엇이 출력인지는 쿼리 창이 가른다). 오류·행 수와 성격이 달라
 *     Messages와 따로 둔다. 출력이 없는 실행에서도 탭은 그 자리에 비어 있다(위치 고정). 탭이 앞에 있지 않을 때 새 출력이 오면 탭에 점을 붙이고,
 *     탭을 고르면 지운다. 다음 실행에서 비운다.</li>
 *     <li>결과 편집: 결과 표마다 바뀐 내용을 따로 가진다. 쿼리 창은 이 객체를 통해 저장하지 않은 변경이 있는지, 저장 중인지 묻고
 *     닫거나 다시 실행하기 전에 모두 저장한다({@link #saveChanges}).</li>
 *     <li>결과 고정(SWT의 결과 탭 고정, Query &gt; Pin Results): Grid에서 고른 자식 탭(다른 위 탭이 앞에 있어도 Grid 안에서 고른 탭)을 고정한다.
 *     탭에 핀 아이콘과 고정 시각이 붙고, 다음 실행은 고정하지 않은 자식 탭만 지우고 새 결과를 고정 탭 앞에 놓는다. 고정 탭은 닫을 수 있고,
 *     저장하지 않은 변경이 있으면 닫기 전에 묻는다(기본 Cancel). 고정 결과도 실행한 문맥으로 다시 읽고 저장하며, 창을 닫을 때의 저장 묻기
 *     ({@link #getChangeCount})에 들어간다. 다시 실행 전의 버리기 묻기는 지울 결과만 본다({@link #getCurrentChangeCount}).</li>
 *     <li>탭 이름 바꾸기(SWT 결과 탭 메뉴 "Rename Tab"): 결과 탭 오른쪽 클릭. SWT는 다음 실행이 같은 탭을 다시 썼으므로 이름이 남았다.
 *     여기서는 실행마다 탭을 새로 만들므로, 바꾼 이름을 자리(몇 번째 결과)로 기억해 다음 실행의 같은 자리 탭이 받는다({@link #addGrid}).
 *     고정한 탭은 닫을 때까지 이름을 지니고, 연결을 바꾸면({@link #clearAll}) 잊는다.</li>
 *     <li>결과 탭을 따로 창으로(결정 D31, 앱 변경 448): 결과 탭 오른쪽 클릭 "새 창으로 이동"과 결과 탭을 탭 줄 밖으로 끌어 놓기로 결과 뷰어
 *     객체를 그대로 {@link ResultWindowFrame}으로 옮긴다(쿼리 탭 떼기와 같은 이름과 몸짓). 떼어 낸 결과는 고정 결과다: 다음 실행이 지우지 않고
 *     새 결과는 늘 이 쿼리 창의 Grid로 오며, 고정하지 않았던 결과는 뗄 때 고정 시각을 받아 창 제목과 탭이 지난 결과임을 보인다. 결과는 계속
 *     이 쿼리 창의 것이라 저장하지 않은 변경은 창을 닫을 때·연결을 바꿀 때·끝낼 때의 질문({@link #getChangeCount})과 모두 저장에 들고, 다시 실행
 *     전의 질문({@link #getCurrentChangeCount})에는 들지 않는다. 결과 창의 "주 창으로 이동"과 그 탭을 이 결과 영역으로 끌어 놓기는 고정 탭으로
 *     Grid 끝에 돌려놓는다. 결과 창 닫기는 고정 탭 닫기와 같은 질문 뒤에 결과를 닫는다. 쿼리 창이 닫히거나 연결을 바꾸면 결과 창도 닫힌다.
 *     실행 중에는 떼지 않는다(결과 고정처럼, 실행이 아직 결과 탭을 더한다).</li>
 *     <li>행 수(쿼리 상태 줄)는 Grid가 앞일 때 고른 자식 탭의 행 수다({@link #getRowCount}). 다른 위 탭이 앞에 있으면 쿼리 창이 실행에서 읽은
 *     행 수를 보인다.</li>
 * </ul>
 * 모든 메서드는 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-11-06 C단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — C단계")
 * - 2026-11-06 G단계: 편집할 수 있는 결과 표, 저장 메시지, 저장하지 않은 변경 묻기 (docs/chromite/swing-frontend.md "구현 현황 — G단계")
 * - 2026-11-06 디자인 적용: Messages 글꼴 font.code, 오류 색 status.error (docs/chromite/design-spec.md "적용 현황")
 * - 2026-11-06 결과 뷰어: 결과 표마다 {@link ResultSetViewerPanel}(필터 줄, 값 패널, 레코드 보기, 상태 줄)로 감싸고, 지울 때 값 패널용 LOB 값을 놓아 줌
 *   (docs/chromite/swing-result-viewer.md)
 * - 2026-11-06 결과 뷰어가 다시 읽은 뒤의 행 수({@link #getRowCount()}, {@link Listener#resultsRowsChanged()}): 쿼리 상태 줄이 실행 때 행 수에
 *   머물던 문제 (docs/chromite/swing-result-viewer.md)
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 결과 뷰어의 필터 줄이 없어져 최소 높이 주석을 고침(값은 그대로) (docs/chromite/swing-grid-column-filters.md)
 * - 2026-11-08 결과 고정({@link #pinResults}): 고정 탭, 지금 결과만 세는 {@link #getCurrentChangeCount}
 *   (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-11-08 오류 위치로 가기: 위치를 아는 오류 글자를 두 번 누르거나 오른쪽 클릭 "오류 위치로 가기"로 쿼리 창의 그 자리로
 *   ({@link Listener#goToSource}), Messages 오른쪽 클릭에 복사 (docs/chromite/swing-grid-navigation.md "오류 위치로 가기")
 * - 2026-11-08 결과 행에서 SQL 만들기: 만든 문장을 새 쿼리 창에 여는 {@link Listener#openScript} (docs/chromite/swing-result-generate-sql.md)
 * - 2026-11-08 결과 집합마다 탭(사용자 결정, 앱 변경 #7): 쿼리 창마다의 탭 줄 Result1… | Messages | Execution plan | Terminal이 메인 창의
 *   Results / Messages 바깥 탭과 결과 표 쌓기({@code GridStack})를 대신함, 고정은 고른 결과 탭 하나, Messages 탭의 오류 점·개수, 행 수는 고른 결과 탭
 *   (docs/chromite/swing-frontend.md "결과 탭")
 * - 2026-11-12 두 단계 탭(사용자 결정, 앱 변경 #54): 위 탭 Grid | Text | Messages | Server Output | Execution plan | Terminal, Grid 안 아래쪽
 *   자식 탭 "Result 1"…(영어), 서버 출력은 Messages에서 Server Output 탭으로(새 출력 점), Text 탭, 고정은 Grid에서 고른 자식 탭이라
 *   마지막으로 고른 결과 탭을 따로 기억하던 {@code lastResultTab}을 지움 (docs/chromite/swing-frontend.md "결과 영역 두 단계 탭")
 * - 2026-11-12 실제 계획을 켠 실행이 끝나면 Execution plan 탭에 점({@link #markPlanUnread}: 계획이 왔으면 초록, 이유만 있으면 노랑).
 *   결과가 앞에 남아 계획이 온 줄 몰랐다(앱 변경 #58, docs/chromite/swing-sql-editor-plus.md "실제 계획 토글 점검")
 * - 2026-11-12 {@link #clearAll}: 쿼리 창이 연결을 바꾸면 고정 결과까지 지움(옛 서버의 문맥으로 다시 읽고 저장하므로, 앱 변경 #73)
 *   (docs/chromite/swing-frontend.md "쿼리 창의 연결 변경")
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-16 Messages 메뉴의 "오류 위치로 가기"는 위치를 아는 오류 글자에서만 보임(전에는 꺼짐, 앱 변경 #137, docs/chromite/context-menus.md)
 * - 2026-11-28 {@link Listener#openScript}가 새 창이 돌 곳(결과 세션의 기본 스키마·DB)을 넘김 (docs/chromite/swing-sql-editor-session-ui.md
 *   "개체에서 연 창의 DB")
 * - 2026-12-04 결과 뷰어가 결과를 다시 읽는 Job을 쿼리 창에 넘김({@link Listener#resultReadStarted}, {@link Listener#resultReadFinished}):
 *   창이 그 읽기를 실행처럼 보인다 (앱 변경 #243, docs/chromite/swing-result-viewer.md "다시 읽는 동안의 표시")
 * - 2026-12-15 오류 아래의 링크({@link ErrorAction}): 오류의 원인을 바꾸는 곳으로 안내. 지금은 SQLite 확장 불러오기가 꺼진 오류 하나
 *   (앱 변경 376, docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 * - 2026-12-15 결과 탭 이름 바꾸기({@link #renameTab}), 다음 실행의 같은 자리 탭이 그 이름을 받음. 포함한 파일 안의 오류는 오류 위치로 가기가
 *   그 파일을 열어 그 줄로 감({@link FilePosition}, {@link Listener#goToFile}) (작업 412, SWT 대조 B-S3·R27,
 *   docs/chromite/swing-grid-navigation.md "오류 위치로 가기", docs/chromite/swing-sql-editor-ergonomics.md "결과 탭 이름")
 * - 2026-12-19 결과 탭을 따로 창으로({@link ResultWindowFrame}): 결과 탭 메뉴의 새 창으로 이동과 탭 줄 밖으로 끌기, 결과 창의 주 창으로 이동과
 *   결과 영역으로 끌어 놓기, 닫기 질문을 고정 탭과 함께 씀 (앱 변경 448, P44, 결정 D31, SWT 대조 B-S3,
 *   docs/chromite/swing-sql-editor-ergonomics.md "결과 탭을 따로 창으로")
 * - 2026-12-21 도구 설명의 SQL 첫 줄을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-26 {@link #appendMessage(String, boolean, ErrorAction)}: 되돌리기 스크립트의 알림과 여는 링크. 오류 수에 넣지 않음
 *   (docs/chromite/undo-script.md)
 * - 2026-12-27 결과 표를 저장한 뒤의 되돌리기 스크립트도 같은 링크로 알림 (작업 766)
 * - 2026-12-28 Messages에 밀린 글을 한 번에 넣음({@link TextPaneAppender}): 문장이 많은 스크립트에서 화면이 멈췄다 (작업 1052,
 *   docs/chromite/swing-frontend.md "Results / Messages")
 * - 2026-12-28 {@link #markPlanUnread}의 점을 직접 친 EXPLAIN의 계획에도 씀. 예상 계획일 수 있어 도구 설명에서 "실제"를 뺌 (작업 1130)
 * - 2026-12-28 "Export Data…"에 이 창의 다시 읽을 수 있는 결과를 탭 이름과 함께 넘김 (로드맵 8,
 *   docs/chromite/swing-data-transfer.md "여러 결과 내보내기")
 */
final class QueryResultsView {

    /**
     * The query window side: Messages tab and edit state of the grids.
     */
    interface Listener {
        /**
         * Brings the Messages tab to the front.
         */
        void showMessages();

        /**
         * Pending changes or the saving state of a grid changed.
         */
        void resultsEditStateChanged();

        /**
         * {@link #getRowCount()} may have changed: another result tab was selected, or a result viewer read its rows
         * again (filter, sort, more rows).
         */
        void resultsRowsChanged();

        /**
         * A result viewer started reading its result again ({@link ResultSetGrid.Host#readStarted}).
         */
        void resultReadStarted(@NotNull AbstractJob job, @NotNull String text);

        /**
         * The read given to {@link #resultReadStarted} ended ({@link ResultSetGrid.Host#readFinished}).
         */
        void resultReadFinished(@NotNull AbstractJob job, boolean failed, boolean canceled);

        /**
         * Go to Error: a double click on an error that knows its position in the query window's text.
         */
        default void goToSource(int offset) {
        }

        /**
         * Go to Error on an error of a file an {@code @include} command ran: opens the file at the error.
         */
        default void goToFile(@NotNull FilePosition position) {
        }

        /**
         * Opens statements made from a result (Generate SQL) in a new query window, without running them.
         *
         * @param location where the new window runs (the default schema or database of the result's session), or null
         */
        void openScript(@NotNull DBPDataSourceContainer container, @Nullable DBSObject location, @NotNull String script);

        /**
         * Opens the undo script of a grid's save in a query window ({@link SqlEditorPanel.Host#openUndoScript}).
         */
        void openUndoScript(
            @NotNull Path file,
            @NotNull DBPDataSourceContainer container,
            @Nullable SqlEditorPanel.DefaultObjectNames names
        );

        /**
         * The query window's title (file, connection, session, modified mark), which the title of a result's own window
         * names.
         */
        @NotNull
        String getQueryWindowTitle();

        /**
         * A run is adding result tabs: no result tab moves to a window of its own (as Pin Results waits).
         */
        boolean isRunning();

        /**
         * Brings the query window into view with Grid in front: a result came back from its own window.
         */
        void showQueryWindow();
    }

    /**
     * A link in Messages: under an error to where its cause is changed (SWT {@code IResultSetErrorAction}), or to an undo script.
     *
     * @param action runs on the EDT when the link is clicked; gets the link (the owner of a dialog it opens)
     */
    record ErrorAction(@NotNull String label, @NotNull Consumer<Component> action) {
    }

    /**
     * Where an error of an included file is ({@code @include}): the file, and the 1-based line and column (column 0 when
     * unknown).
     */
    record FilePosition(@NotNull Path file, int line, int column) {
    }

    /**
     * What Query &gt; Pin Results did.
     */
    enum PinResult {
        PINNED, NOTHING_TO_PIN, ALREADY_PINNED
    }

    /**
     * Character attribute of an error's text in Messages: its offset in the query window's text (an Integer), or its
     * place in an included file ({@link FilePosition}).
     */
    private static final Object ERROR_OFFSET_ATTRIBUTE = new Object() {
        @Override
        public String toString() {
            return "chromite.errorOffset"; //$NON-NLS-1$
        }
    };

    private static final DateTimeFormatter PIN_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss"); //$NON-NLS-1$
    /**
     * Longest SQL line shown as a result tab's tool tip.
     */
    private static final int TOOL_TIP_SQL_LENGTH = 120;

    // The top tabs, in a fixed order
    private final JTabbedPane tabs = new JTabbedPane();
    // The Grid tab: a child tab per result, at the bottom like the sheets of a spreadsheet. Its selected tab is the one
    // Pin Results pins and the one shown when the Grid tab comes back
    private final JTabbedPane resultTabs = new JTabbedPane(JTabbedPane.BOTTOM);
    // The results of the last run, in tab order; a new run replaces them
    private final List<ResultTab> currentTabs = new ArrayList<>();
    // Pinned results, kept by the next runs until their tabs are closed
    private final List<ResultTab> pinnedTabs = new ArrayList<>();
    // Results moved into windows of their own (Move to New Window), kept by the next runs as the pinned ones
    private final List<ResultTab> detachedTabs = new ArrayList<>();
    // Over the results while a result window's tab dragged there would bring the result back
    private final JComponent dropOutline = MainFrame.createDropOutline();
    // The names the user gave the result tabs of the last run, by their place (null: "Result N"); the next run's tabs take them
    private final List<String> keptNames = new ArrayList<>();
    private final JTextArea textArea = new JTextArea();
    private final JScrollPane textComponent;
    private final JTextPane messagesPane = new JTextPane();
    private final TextPaneAppender messagesAppender = new TextPaneAppender(messagesPane, null);
    private final JScrollPane messagesComponent;
    private final JTextArea outputArea = new JTextArea();
    private final JScrollPane outputComponent;
    private final JComponent planComponent;
    // Errors written to Messages since the last clear
    private int errorCount;
    // Server output came while the Server Output tab was not in front
    private boolean outputUnread;
    // A run's actual plan (success) or why it has none (warning) came while the Execution plan tab was not in front
    @Nullable
    private UiIcons.Status planUnread;
    @Nullable
    private JComponent terminalComponent;
    private final Listener listener;
    private final ResultSetGrid.Host gridHost = new ResultSetGrid.Host() {
        @Override
        public void appendMessage(@NotNull String text) {
            QueryResultsView.this.appendMessage(text);
        }

        @Override
        public void appendError(@NotNull String text) {
            QueryResultsView.this.appendError(text);
        }

        @Override
        public void appendUndoScript(@NotNull SqlEditorPanel.UndoOutcome outcome, @NotNull DBPDataSourceContainer container) {
            Path file = outcome.file();
            QueryResultsView.this.appendMessage(outcome.message(), outcome.warning(), file == null ? null
                : new ErrorAction(file.getFileName().toString(), link -> listener.openUndoScript(file, container, outcome.names())));
        }

        @Override
        public void showMessages() {
            listener.showMessages();
        }

        @Override
        public void editStateChanged() {
            listener.resultsEditStateChanged();
        }

        @Override
        public void rowsChanged() {
            refreshTextIfShown();
            listener.resultsRowsChanged();
        }

        @Override
        public void readStarted(@NotNull AbstractJob job, @NotNull String text) {
            listener.resultReadStarted(job, text);
        }

        @Override
        public void readFinished(@NotNull AbstractJob job, boolean failed, boolean canceled) {
            listener.resultReadFinished(job, failed, canceled);
        }

        @NotNull
        @Override
        public List<DataExportWizard.ResultSource> getExportResults() {
            List<DataExportWizard.ResultSource> results = new ArrayList<>();
            for (List<ResultTab> list : List.of(currentTabs, pinnedTabs)) {
                for (ResultTab tab : list) {
                    DataExportWizard.ResultSource source = tab.viewer.getExportSource(getTitle(tab));
                    if (source != null) {
                        results.add(source);
                    }
                }
            }
            return results;
        }

        @Override
        public boolean canOpenScript() {
            return true;
        }

        @Override
        public void openScript(@NotNull DBPDataSourceContainer container, @Nullable DBSObject location, @NotNull String script) {
            listener.openScript(container, location, script);
        }
    };
    private final ResultWindowFrame.Host windowHost = new ResultWindowFrame.Host() {
        @Override
        public void renameResult(@NotNull ResultWindowFrame window) {
            ResultTab tab = findDetached(window);
            if (tab != null && rename(tab, window)) {
                updateWindow(tab);
            }
        }

        @Override
        public void closeResult(@NotNull ResultWindowFrame window) {
            ResultTab tab = findDetached(window);
            if (tab != null) {
                closeWindow(tab);
            }
        }

        @Override
        public void moveResultBack(@NotNull ResultWindowFrame window) {
            ResultTab tab = findDetached(window);
            if (tab != null) {
                moveBack(tab);
            }
        }

        @Override
        public void resultTabDragged(@NotNull ResultWindowFrame window, @NotNull Point screen) {
            showDropOutline(isDropTarget(window, screen));
        }

        @Override
        public void resultTabDropped(@NotNull ResultWindowFrame window, @NotNull Point screen) {
            boolean target = isDropTarget(window, screen);
            showDropOutline(false);
            ResultTab tab = findDetached(window);
            if (target && tab != null) {
                moveBack(tab);
            }
        }
    };

    /**
     * @param planComponent the Execution plan tab's content
     */
    QueryResultsView(@NotNull Listener listener, @NotNull JComponent planComponent) {
        this.listener = listener;
        this.planComponent = planComponent;
        // size.tab.tool with a 3px underline (size.tabUnderline); one row that scrolls, with FlatLaf's list of hidden tabs
        tabs.putClientProperty(FlatClientProperties.STYLE, UiSizes.TOOL_TABS_STYLE);
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        resultTabs.putClientProperty(FlatClientProperties.STYLE, UiSizes.TOOL_TABS_STYLE);
        resultTabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        resultTabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSE_CALLBACK, (IntConsumer) this::closePinned);

        // font.code, like the DataGrip console output
        textArea.setEditable(false);
        textArea.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
        textComponent = new JScrollPane(textArea);
        textComponent.setBorder(BorderFactory.createEmptyBorder());
        messagesPane.setEditable(false);
        messagesPane.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
        installGoToError();
        messagesComponent = new JScrollPane(messagesPane);
        messagesComponent.setBorder(BorderFactory.createEmptyBorder());
        outputArea.setEditable(false);
        outputArea.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
        outputComponent = new JScrollPane(outputArea);
        outputComponent.setBorder(BorderFactory.createEmptyBorder());
        tabs.addTab(EditorMessages.editor_results_grid, UiIcons.get("results"), resultTabs); //$NON-NLS-1$
        tabs.addTab(EditorMessages.editor_results_text, UiIcons.get("format"), textComponent); //$NON-NLS-1$
        tabs.addTab(CoreMessages.main_messages, UiIcons.get("messages"), messagesComponent); //$NON-NLS-1$
        tabs.addTab(EditorMessages.editor_results_server_output, UiIcons.get("comment"), outputComponent); //$NON-NLS-1$
        tabs.addTab(CoreMessages.main_execution_plan, UiIcons.get("plan"), planComponent); //$NON-NLS-1$
        clear();
        // After the first tabs: the query window is still being built while they are added
        tabs.addChangeListener(e -> {
            Component selected = tabs.getSelectedComponent();
            if (selected == outputComponent && outputUnread) {
                outputUnread = false;
                updateOutputTab();
            }
            if (selected == planComponent && planUnread != null) {
                planUnread = null;
                updatePlanTab();
            }
            refreshTextIfShown();
            listener.resultsRowsChanged();
        });
        resultTabs.addChangeListener(e -> listener.resultsRowsChanged());
        installTabMenu();
        installTabDrag();
    }

    /**
     * The top tab row with its contents, put into the main window's Results card while the query window is active.
     */
    @NotNull
    JTabbedPane getComponent() {
        return tabs;
    }

    /**
     * Removes the results of the last run and clears the messages and the server output for a new run; pinned results
     * stay.
     */
    void clear() {
        keptNames.clear();
        for (ResultTab tab : currentTabs) {
            keptNames.add(tab.renamed ? tab.name : null);
            removeTab(tab);
        }
        currentTabs.clear();
        messagesAppender.clear();
        errorCount = 0;
        updateMessagesTab();
        outputArea.setText("");
        outputUnread = false;
        updateOutputTab();
        planUnread = null;
        updatePlanTab();
        refreshTextIfShown();
    }

    /**
     * Removes all results, pinned ones too, and clears the messages and the server output: the query window changed its
     * connection, and the grids read again and save through the session of the server they came from. Unsaved changes are
     * discarded (the query window asked).
     */
    void clearAll() {
        for (ResultTab tab : pinnedTabs) {
            removeTab(tab);
        }
        pinnedTabs.clear();
        closeWindows();
        clear();
        // Another connection: the names were for the results of the old one
        keptNames.clear();
    }

    private void removeTab(@NotNull ResultTab tab) {
        tab.viewer.dispose();
        resultTabs.remove(tab.viewer);
    }

    @Nullable
    private ResultTab findTab(@Nullable Component component) {
        for (List<ResultTab> list : List.of(currentTabs, pinnedTabs)) {
            for (ResultTab tab : list) {
                if (tab.viewer == component) {
                    return tab;
                }
            }
        }
        return null;
    }

    /**
     * Adds a result of the running query as the next "Result N" child tab of Grid, before the pinned ones. The tab in
     * front does not change (the query window brings the run's first result to the front, {@link #showResult}).
     *
     * @param sql the query that gave the result; its first line is the tab's tool tip
     */
    void addGrid(@NotNull ResultSetGrid.Fetched fetched, @NotNull String sql) {
        // The name the user gave the tab at this place in the last run stays (SWT kept the renamed tab for the next runs)
        int place = currentTabs.size();
        String keptName = place < keptNames.size() ? keptNames.get(place) : null;
        ResultTab tab = new ResultTab(new ResultSetViewerPanel(fetched, gridHost),
            keptName != null ? keptName : NLS.bind(EditorMessages.editor_results_tab, place + 1), firstLine(sql));
        tab.renamed = keptName != null;
        // No icon: the sheet tabs are told apart by their names; a pinned one gets the pin
        resultTabs.insertTab(tab.name, null, tab.viewer, tab.sql, currentTabs.size());
        currentTabs.add(tab);
        if (currentTabs.size() == 1 && tabs.getSelectedComponent() != resultTabs) {
            // The run's first result is the one Grid shows when it comes to the front (also later, after a run with the
            // terminal in front); a Grid that is in front keeps the child tab the user is looking at
            resultTabs.setSelectedComponent(tab.viewer);
        }
        refreshTextIfShown();
    }

    @NotNull
    private static String firstLine(@NotNull String sql) {
        for (String line : sql.strip().split("\\R")) { //$NON-NLS-1$
            if (!line.isBlank()) {
                String text = line.strip();
                return text.length() > TOOL_TIP_SQL_LENGTH ? text.substring(0, GeneralUtils.characterEnd(text, TOOL_TIP_SQL_LENGTH)) + "…" : text; //$NON-NLS-1$
            }
        }
        return ""; //$NON-NLS-1$
    }

    /**
     * Query &gt; Pin Results: pins the child tab selected in Grid (also while another top tab is in front), so the next
     * runs leave it; Grid comes to the front with it.
     */
    @NotNull
    PinResult pinResults() {
        ResultTab tab = findTab(resultTabs.getSelectedComponent());
        if (tab == null) {
            return PinResult.NOTHING_TO_PIN;
        }
        if (pinnedTabs.contains(tab)) {
            return PinResult.ALREADY_PINNED;
        }
        // The tab stays where it is; the next run puts its results before the pinned tabs
        currentTabs.remove(tab);
        pinnedTabs.add(tab);
        tab.pinTime = LocalTime.now().format(PIN_TIME_FORMAT);
        showPinned(tab);
        tabs.setSelectedComponent(resultTabs);
        return PinResult.PINNED;
    }

    /**
     * A pinned result's tab: its title with the pin time, the pin, the close button, the pin time in the tool tip.
     */
    private void showPinned(@NotNull ResultTab tab) {
        int index = resultTabs.indexOfComponent(tab.viewer);
        tab.viewer.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        tab.viewer.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSE_TOOLTIPTEXT, DocumentTabMessages.tab_close);
        resultTabs.setTitleAt(index, getTitle(tab));
        resultTabs.setIconAt(index, UiIcons.get("pin")); //$NON-NLS-1$
        resultTabs.setToolTipTextAt(index, getPinnedToolTip(tab));
    }

    @NotNull
    private static String getPinnedToolTip(@NotNull ResultTab tab) {
        return NLS.bind(EditorMessages.editor_results_pinned_tip, tab.sql, tab.pinTime);
    }

    /**
     * Closes a pinned tab; unsaved changes of its grid are discarded after asking (Cancel is the default).
     */
    private void closePinned(int tabIndex) {
        ResultTab tab = findTab(resultTabs.getComponentAt(tabIndex));
        if (tab == null || !pinnedTabs.contains(tab) || tab.viewer.getGrid().isSaving() || !confirmDiscard(tab, tabs)) {
            return;
        }
        pinnedTabs.remove(tab);
        removeTab(tab);
        refreshTextIfShown();
        listener.resultsEditStateChanged();
    }

    /**
     * Before a pinned result (a tab, or a result in its own window) closes: whether its grid's unsaved changes may be
     * discarded (Cancel is the default); true when it has none.
     */
    private boolean confirmDiscard(@NotNull ResultTab tab, @NotNull Component parent) {
        int changes = tab.viewer.getGrid().getChangeCount();
        if (changes == 0) {
            return true;
        }
        String[] options = {EditorMessages.editor_results_unpin_discard, EditorMessages.editor_common_cancel};
        return JOptionPane.showOptionDialog(parent,
            NLS.bind(changes == 1 ? EditorMessages.editor_results_unpin_confirm_one : EditorMessages.editor_results_unpin_confirm_many, changes),
            getTitle(tab), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]) == 0;
    }

    /**
     * A result tab's title: its name, with the pin time when it is pinned.
     */
    @NotNull
    private static String getTitle(@NotNull ResultTab tab) {
        return tab.pinTime == null ? tab.name : NLS.bind(EditorMessages.editor_results_pinned, tab.name, tab.pinTime);
    }

    /**
     * A result tab's context menu: Rename Tab (SWT result tab menu "Rename Tab") and Move to New Window (SWT "Detach Tab",
     * named as on a query window's tab), which waits while a run adds result tabs.
     */
    private void installTabMenu() {
        JPopupMenu menu = new JPopupMenu();
        int[] menuIndex = {-1};
        JMenuItem renameItem = new JMenuItem(DocumentTabMessages.tab_rename);
        renameItem.addActionListener(e -> renameTab(menuIndex[0]));
        JMenuItem windowItem = new JMenuItem(DocumentTabMessages.tab_move_to_window);
        windowItem.addActionListener(e -> {
            ResultTab tab = menuIndex[0] < resultTabs.getTabCount() ? findTab(resultTabs.getComponentAt(menuIndex[0])) : null;
            if (tab != null) {
                moveToNewWindow(tab, null);
            }
        });
        menu.add(renameItem);
        menu.addSeparator();
        menu.add(windowItem);
        resultTabs.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                showMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                showMenu(e);
            }

            private void showMenu(@NotNull MouseEvent e) {
                int index = resultTabs.indexAtLocation(e.getX(), e.getY());
                if (e.isPopupTrigger() && index >= 0) {
                    menuIndex[0] = index;
                    windowItem.setEnabled(!listener.isRunning());
                    menu.show(resultTabs, e.getX(), e.getY());
                }
            }
        });
    }

    /**
     * Asks a new name for the result tab; the tab at that place keeps it in the next runs, a pinned tab until it is closed.
     */
    private void renameTab(int index) {
        ResultTab tab = index >= 0 && index < resultTabs.getTabCount() ? findTab(resultTabs.getComponentAt(index)) : null;
        if (tab == null || !rename(tab, SwingUtilities.getWindowAncestor(resultTabs))) {
            return;
        }
        resultTabs.setTitleAt(resultTabs.indexOfComponent(tab.viewer), getTitle(tab));
        refreshTextIfShown();
    }

    /**
     * Asks a result a new name.
     *
     * @return false if the name stayed
     */
    private boolean rename(@NotNull ResultTab tab, @Nullable Component parent) {
        Object input = JOptionPane.showInputDialog(parent, NLS.bind(DocumentTabMessages.tab_rename_prompt, tab.name),
            DocumentTabMessages.tab_rename_title, JOptionPane.PLAIN_MESSAGE, null, null, tab.name);
        String name = input != null ? input.toString().strip() : ""; //$NON-NLS-1$
        if (name.isEmpty() || name.equals(tab.name)) {
            return false;
        }
        tab.name = name;
        tab.renamed = true;
        return true;
    }

    /**
     * A result tab dragged off its tab row moves into a window of its own at the drop point, as a query window's tab dragged
     * off the main window's tab strip ({@link DocumentTabDrag}): a left press on the tab, not on its close button, moved past
     * the platform's drag threshold and released more than a tab's height away from the tab row (the row's half-tab spare
     * and another half beyond it). A release nearer the row does nothing, so that a sloppy click does not open a window.
     */
    private void installTabDrag() {
        MouseAdapter drag = new MouseAdapter() {
            @Nullable
            private Component pressed;
            @Nullable
            private Point pressedPoint;
            private boolean dragging;

            @Override
            public void mousePressed(MouseEvent e) {
                pressed = null;
                pressedPoint = null;
                dragging = false;
                if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger()) {
                    return;
                }
                int index = resultTabs.indexAtLocation(e.getX(), e.getY());
                if (index < 0 || resultTabs.getUI() instanceof ChromiteTabbedPaneUI ui && ui.isCloseButtonAt(index, e.getPoint())) {
                    return;
                }
                pressed = resultTabs.getComponentAt(index);
                pressedPoint = e.getPoint();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (pressedPoint != null && !dragging && pressedPoint.distance(e.getPoint()) >= DragSource.getDragThreshold()) {
                    dragging = true;
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                ResultTab tab = dragging ? findTab(pressed) : null;
                pressed = null;
                pressedPoint = null;
                dragging = false;
                if (tab != null && isWellOffTabRow(e.getPoint())) {
                    moveToNewWindow(tab, e.getLocationOnScreen());
                }
            }
        };
        resultTabs.addMouseListener(drag);
        resultTabs.addMouseMotionListener(drag);
    }

    private boolean isWellOffTabRow(@NotNull Point point) {
        Rectangle first = resultTabs.getTabCount() > 0 ? resultTabs.getBoundsAt(0) : null;
        return first != null && (point.y < first.y - first.height || point.y >= first.y + 2 * first.height);
    }

    /**
     * Result tab menu "Move to New Window" and a result tab dragged off its row: the result, the same viewer object with its
     * rows, edits and the session it reads and saves through, goes into a window of its own ({@link ResultWindowFrame}).
     * Nothing connects and no statement is sent. It is a pinned result from then on: the next runs leave it and their
     * results come to this Grid; a result of the last run gets its pin time now.
     *
     * @param drop screen point where the tab was dropped, or null (cascaded from the query window's window)
     */
    private void moveToNewWindow(@NotNull ResultTab tab, @Nullable Point drop) {
        if (listener.isRunning()) {
            UIManager.getLookAndFeel().provideErrorFeedback(resultTabs);
            return;
        }
        // The window starts at the size the result has here: the Grid tab's area with its tab row
        Dimension size = resultTabs.isShowing() ? resultTabs.getSize() : null;
        Window from = SwingUtilities.getWindowAncestor(tabs);
        if (currentTabs.remove(tab)) {
            tab.pinTime = LocalTime.now().format(PIN_TIME_FORMAT);
        } else {
            pinnedTabs.remove(tab);
        }
        resultTabs.remove(tab.viewer);
        ResultWindowFrame window = new ResultWindowFrame(tab.viewer, windowHost);
        tab.window = window;
        detachedTabs.add(tab);
        updateWindow(tab);
        window.place(drop, from, detachedTabs.size() - 1, size);
        window.setVisible(true);
        window.toFront();
        refreshTextIfShown();
        // A next run replaces fewer changes (getCurrentChangeCount)
        listener.resultsEditStateChanged();
        SwingUtilities.invokeLater(() -> tab.viewer.getGrid().getTable().requestFocusInWindow());
    }

    /**
     * A result window's "Move to Main Window" and its tab dropped on these results: the result comes back as the last
     * pinned tab of Grid, selected, and the query window comes into view. The same object, as when it moved out.
     */
    private void moveBack(@NotNull ResultTab tab) {
        ResultWindowFrame window = tab.window;
        if (window == null) {
            return;
        }
        detachedTabs.remove(tab);
        tab.window = null;
        window.release();
        window.dispose();
        pinnedTabs.add(tab);
        resultTabs.addTab(getTitle(tab), tab.viewer);
        showPinned(tab);
        resultTabs.setSelectedComponent(tab.viewer);
        refreshTextIfShown();
        listener.resultsEditStateChanged();
        listener.showQueryWindow();
        SwingUtilities.invokeLater(() -> tab.viewer.getGrid().getTable().requestFocusInWindow());
    }

    /**
     * A result window's Close, close button and window close: the result closes after the question of closing a pinned
     * tab about its unsaved changes; Cancel keeps it. A result being saved stays, as a pinned tab does.
     */
    private void closeWindow(@NotNull ResultTab tab) {
        ResultWindowFrame window = tab.window;
        if (window == null || tab.viewer.getGrid().isSaving() || !confirmDiscard(tab, window)) {
            return;
        }
        detachedTabs.remove(tab);
        tab.window = null;
        window.dispose();
        tab.viewer.dispose();
        listener.resultsEditStateChanged();
    }

    /**
     * Closes the result windows without asking: the query window is closing or changes its connection (it asked about
     * their changes with its own, {@link #getChangeCount}), or the application exits.
     */
    void closeWindows() {
        for (ResultTab tab : detachedTabs) {
            if (tab.window != null) {
                tab.window.dispose();
                tab.window = null;
            }
            tab.viewer.dispose();
        }
        detachedTabs.clear();
        showDropOutline(false);
    }

    /**
     * The result windows' titles name the query window: its title changed (file, connection, session, modified mark).
     */
    void updateWindowTitles() {
        for (ResultTab tab : detachedTabs) {
            updateWindow(tab);
        }
    }

    private void updateWindow(@NotNull ResultTab tab) {
        if (tab.window != null) {
            String title = getTitle(tab);
            tab.window.setTexts(title, getPinnedToolTip(tab), NLS.bind(DocumentTabMessages.tab_window_title,
                NLS.bind(DocumentTabMessages.tab_window_title, title, listener.getQueryWindowTitle()), GeneralUtils.getProductName()));
        }
    }

    @Nullable
    private ResultTab findDetached(@NotNull ResultWindowFrame window) {
        for (ResultTab tab : detachedTabs) {
            if (tab.window == window) {
                return tab;
            }
        }
        return null;
    }

    /**
     * Whether a result window's tab dropped at a screen point brings its result back: over these results while they are
     * shown, not minimized, and not under the result window itself. AWT does not tell the stacking order of windows, so
     * another window lying over the results there is not known.
     */
    private boolean isDropTarget(@NotNull Window dragged, @NotNull Point screen) {
        Window window = SwingUtilities.getWindowAncestor(tabs);
        if (window == null || !tabs.isShowing() || window instanceof Frame frame && (frame.getExtendedState() & Frame.ICONIFIED) != 0
            || dragged.getBounds().contains(screen)) {
            return false;
        }
        Point point = new Point(screen);
        SwingUtilities.convertPointFromScreen(point, tabs);
        return tabs.contains(point);
    }

    /**
     * The results' outline in the tab drop line's color ({@link MainFrame#createDropOutline}) while a result window's tab
     * dragged over them would bring the result back.
     */
    private void showDropOutline(boolean show) {
        JRootPane root = show ? SwingUtilities.getRootPane(tabs) : null;
        Container parent = dropOutline.getParent();
        if (root != null) {
            JLayeredPane layers = root.getLayeredPane();
            if (parent != layers) {
                if (parent != null) {
                    parent.remove(dropOutline);
                    parent.repaint();
                }
                layers.add(dropOutline, JLayeredPane.DRAG_LAYER);
            }
            dropOutline.setBounds(SwingUtilities.convertRectangle(tabs.getParent(), tabs.getBounds(), layers));
            dropOutline.repaint();
        } else if (parent != null) {
            Rectangle bounds = dropOutline.getBounds();
            parent.remove(dropOutline);
            parent.repaint(bounds.x, bounds.y, bounds.width, bounds.height);
        }
    }

    /**
     * Brings the Messages tab to the front.
     */
    void showMessages() {
        tabs.setSelectedComponent(messagesComponent);
    }

    /**
     * Brings a result to the front: Grid with the child tab selected in it (the run's first result unless the user picked
     * another, {@link #addGrid}); Messages when there is no result.
     */
    void showResult() {
        tabs.setSelectedComponent(resultTabs.getTabCount() > 0 ? resultTabs : messagesComponent);
    }

    void showPlan() {
        tabs.setSelectedComponent(planComponent);
    }

    /**
     * The Terminal tab's content while the query window has Query &gt; SQL Terminal on, or null to remove the tab. It is
     * there only while the terminal is on: the switch is per window, so a tab that is always there would be empty in
     * the other windows.
     */
    void setTerminalComponent(@Nullable JComponent component) {
        if (component == terminalComponent) {
            return;
        }
        if (terminalComponent != null) {
            boolean selected = tabs.getSelectedComponent() == terminalComponent;
            tabs.remove(terminalComponent);
            if (selected) {
                // The window's output without the terminal
                showResult();
            }
        }
        terminalComponent = component;
        if (component != null) {
            tabs.addTab(TerminalMessages.terminal_tab, UiIcons.get("terminal"), component); //$NON-NLS-1$
        }
    }

    void showTerminal() {
        if (terminalComponent != null) {
            tabs.setSelectedComponent(terminalComponent);
        }
    }

    /**
     * Result tabs of the last run (not the pinned ones).
     */
    int getGridCount() {
        return currentTabs.size();
    }

    /**
     * Rows shown now (after filters and fetching more rows) in the child tab selected in Grid; -1 while another top tab
     * is in front.
     */
    long getRowCount() {
        ResultTab tab = tabs.getSelectedComponent() == resultTabs ? findTab(resultTabs.getSelectedComponent()) : null;
        return tab != null ? tab.viewer.getRowCount() : -1;
    }

    /**
     * Makes the Text tab's text again while it is in front; it is made when the tab is selected otherwise (a grid's text
     * is made in the EDT, so only for a tab that is seen).
     */
    private void refreshTextIfShown() {
        if (tabs.getSelectedComponent() != textComponent) {
            return;
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < resultTabs.getTabCount(); i++) {
            ResultTab tab = findTab(resultTabs.getComponentAt(i));
            if (tab == null) {
                continue;
            }
            if (!text.isEmpty()) {
                text.append('\n');
            }
            // The child tab's title (with the pin time) and the query's first line tell the results apart
            text.append(NLS.bind(EditorMessages.editor_results_text_title, resultTabs.getTitleAt(i), tab.sql)).append('\n');
            text.append(tab.viewer.formatText());
        }
        textArea.setText(text.toString());
        textArea.setCaretPosition(0);
    }

    /**
     * Writes a line the server printed (DBMS_OUTPUT, PRINT, RAISE NOTICE) to the Server Output tab; the tab gets a dot
     * while it is not in front.
     */
    void appendServerOutput(@NotNull String text) {
        outputArea.append(text.endsWith("\n") ? text : text + "\n"); //$NON-NLS-1$ //$NON-NLS-2$
        if (tabs.getSelectedComponent() != outputComponent && !outputUnread) {
            outputUnread = true;
            updateOutputTab();
        }
    }

    /**
     * The Server Output tab with a dot while it has output that was not seen.
     */
    private void updateOutputTab() {
        int index = tabs.indexOfComponent(outputComponent);
        Icon icon = UiIcons.get("comment"); //$NON-NLS-1$
        tabs.setIconAt(index, outputUnread ? UiIcons.withStatusDot(icon, UiIcons.Status.WARNING) : icon);
        tabs.setToolTipTextAt(index, outputUnread ? EditorMessages.editor_results_server_output_new_tip : null);
    }

    /**
     * A run gave the Execution plan tab a plan (Include Actual Execution Plan, a typed EXPLAIN): the tab gets a dot while
     * it is not in front, as in SSMS the results stay in front. The dot says whether the plan came or the tab says why it
     * did not.
     */
    void markPlanUnread(boolean planShown) {
        if (tabs.getSelectedComponent() != planComponent) {
            planUnread = planShown ? UiIcons.Status.CONNECTED : UiIcons.Status.WARNING;
            updatePlanTab();
        }
    }

    private void updatePlanTab() {
        int index = tabs.indexOfComponent(planComponent);
        Icon icon = UiIcons.get("plan"); //$NON-NLS-1$
        tabs.setIconAt(index, planUnread != null ? UiIcons.withStatusDot(icon, planUnread) : icon);
        tabs.setToolTipTextAt(index, planUnread == null ? null : planUnread == UiIcons.Status.CONNECTED
            ? EditorMessages.editor_results_plan_new_tip : EditorMessages.editor_results_plan_none_tip);
    }

    /**
     * The grids of the current results and of the pinned ones, in tabs and in windows of their own.
     */
    @NotNull
    private List<ResultSetGrid> getGrids() {
        List<ResultSetGrid> grids = new ArrayList<>(getGrids(currentTabs));
        grids.addAll(getGrids(pinnedTabs));
        grids.addAll(getGrids(detachedTabs));
        return grids;
    }

    @NotNull
    private static List<ResultSetGrid> getGrids(@NotNull List<ResultTab> list) {
        List<ResultSetGrid> grids = new ArrayList<>();
        for (ResultTab tab : list) {
            grids.add(tab.viewer.getGrid());
        }
        return grids;
    }

    /**
     * Pending (unsaved) changes in all result grids, pinned ones and those in windows of their own included (closing the
     * window, changing its connection).
     */
    int getChangeCount() {
        int count = 0;
        for (ResultSetGrid grid : getGrids()) {
            count += grid.getChangeCount();
        }
        return count;
    }

    /**
     * Pending changes in the results of the last run, the ones a new run replaces.
     */
    int getCurrentChangeCount() {
        int count = 0;
        for (ResultSetGrid grid : getGrids(currentTabs)) {
            count += grid.getChangeCount();
        }
        return count;
    }

    boolean isSaving() {
        for (ResultSetGrid grid : getGrids()) {
            if (grid.isSaving()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Saves the pending changes of all grids, waiting for each in a progress dialog.
     *
     * @return false if a save failed (the error is in the Messages tab) or was canceled
     */
    boolean saveChanges() {
        for (ResultSetGrid grid : getGrids()) {
            if (grid.isDirty() && !grid.save(true)) {
                return false;
            }
        }
        return true;
    }

    void appendMessage(@NotNull String text) {
        append(text, null);
    }

    /**
     * A message, or one that needs the user's attention but is no error, followed by its link on the same line.
     */
    void appendMessage(@NotNull String text, boolean warning, @Nullable ErrorAction action) {
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        Color color = warning ? UIManager.getColor("Chromite.status.warningForeground") : null; //$NON-NLS-1$
        if (color != null) {
            StyleConstants.setForeground(attributes, color);
        }
        if (action == null) {
            append(text, attributes);
            return;
        }
        messagesAppender.append(text + ' ', attributes);
        appendLink(action);
    }

    void appendError(@NotNull String text) {
        appendError(text, null);
    }

    /**
     * @param position the error's position (a double click goes there): its offset in the query window's text (an
     *                 Integer) or its {@link FilePosition} in an included file; null if unknown
     */
    private void appendError(@NotNull String text, @Nullable Object position) {
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        Color errorColor = UIManager.getColor("Chromite.status.error"); //$NON-NLS-1$
        StyleConstants.setForeground(attributes, errorColor != null ? errorColor : Color.RED);
        if (position != null) {
            attributes.addAttribute(ERROR_OFFSET_ATTRIBUTE, position);
        }
        append(text, attributes);
        errorCount++;
        updateMessagesTab();
    }

    /**
     * An error followed by its link on a line of its own, when it has one.
     *
     * @param sourceOffset the error's position in the query window's text (a double click goes there), or -1
     * @param filePosition the error's position in an included file (a double click opens the file there), or null
     */
    void appendError(@NotNull String text, int sourceOffset, @Nullable FilePosition filePosition, @Nullable ErrorAction action) {
        appendError(text, filePosition != null ? filePosition : sourceOffset >= 0 ? (Object) sourceOffset : null);
        if (action != null) {
            appendLink(action);
        }
    }

    private void appendLink(@NotNull ErrorAction action) {
        // The look of the app's other links (OptionsLinks); a button, so it is also reached with the keyboard
        JButton link = new JButton(action.label());
        link.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_BORDERLESS);
        link.putClientProperty(FlatClientProperties.STYLE, "foreground: $Component.linkColor; margin: 0,2,0,2"); //$NON-NLS-1$
        link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.addActionListener(e -> action.action().accept(link));
        // On the baseline of the text before it
        Dimension size = link.getPreferredSize();
        link.setAlignmentY((float) link.getBaseline(size.width, size.height) / size.height);
        // Put into the document: insertComponent refuses a read-only pane
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setComponent(attributes, link);
        messagesAppender.append(" ", attributes); //$NON-NLS-1$
        messagesAppender.append("\n", null); //$NON-NLS-1$
    }

    /**
     * The Messages tab with an error dot and the number of errors while it has any, so they are seen also when a
     * result is in front (Options: skip failed statements and continue).
     */
    private void updateMessagesTab() {
        int index = tabs.indexOfComponent(messagesComponent);
        Icon icon = UiIcons.get("messages"); //$NON-NLS-1$
        if (errorCount == 0) {
            tabs.setTitleAt(index, CoreMessages.main_messages);
            tabs.setIconAt(index, icon);
            tabs.setToolTipTextAt(index, null);
        } else {
            tabs.setTitleAt(index, NLS.bind(EditorMessages.editor_results_messages_errors, CoreMessages.main_messages, errorCount));
            tabs.setIconAt(index, UiIcons.withStatusDot(icon, UiIcons.Status.ERROR));
            tabs.setToolTipTextAt(index, NLS.bind(EditorMessages.editor_results_messages_errors_tip, errorCount));
        }
    }

    /**
     * Go to Error (SWT {@code GoToErrorAction}): a double click on an error with a position, or its context menu item,
     * moves the query window's caret there. The pointer and the tool tip show which texts have a position.
     */
    private void installGoToError() {
        JPopupMenu menu = new JPopupMenu();
        Object[] menuPosition = {null};
        JMenuItem goToItem = new JMenuItem(GridNavMessages.gridnav_goto_error);
        goToItem.addActionListener(e -> goToError(menuPosition[0]));
        JMenuItem copyItem = new JMenuItem(EditorMessages.editor_grid_copy);
        copyItem.addActionListener(e -> messagesPane.copy());
        menu.add(goToItem);
        menu.add(copyItem);
        messagesPane.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    goToError(getErrorPositionAt(e.getPoint()));
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                showMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                showMenu(e);
            }

            private void showMenu(@NotNull MouseEvent e) {
                if (e.isPopupTrigger()) {
                    // Go to Error applies to an error text with a position (what was clicked); Copy needs a selection (now)
                    menuPosition[0] = getErrorPositionAt(e.getPoint());
                    ContextMenus.set(goToItem, menuPosition[0] != null, true);
                    copyItem.setEnabled(messagesPane.getSelectionStart() != messagesPane.getSelectionEnd());
                    ContextMenus.tidy(menu);
                    menu.show(messagesPane, e.getX(), e.getY());
                }
            }
        });
        messagesPane.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                boolean onError = getErrorPositionAt(e.getPoint()) != null;
                messagesPane.setCursor(Cursor.getPredefinedCursor(onError ? Cursor.HAND_CURSOR : Cursor.TEXT_CURSOR));
                messagesPane.setToolTipText(onError ? GridNavMessages.gridnav_goto_error_tip : null);
            }
        });
    }

    /**
     * The position of the error text at a point of Messages (an offset in the query window's text or a
     * {@link FilePosition}), or null.
     */
    @Nullable
    private Object getErrorPositionAt(@NotNull Point point) {
        int position = messagesPane.viewToModel2D(point);
        if (position < 0) {
            return null;
        }
        Object target = messagesPane.getStyledDocument().getCharacterElement(position).getAttributes().getAttribute(ERROR_OFFSET_ATTRIBUTE);
        return target instanceof Integer || target instanceof FilePosition ? target : null;
    }

    private void goToError(@Nullable Object position) {
        if (position instanceof Integer offset) {
            listener.goToSource(offset);
        } else if (position instanceof FilePosition filePosition) {
            listener.goToFile(filePosition);
        }
    }

    private void append(@NotNull String text, @Nullable SimpleAttributeSet attributes) {
        messagesAppender.append(text.endsWith("\n") ? text : text + "\n", attributes);
    }

    /**
     * A child tab of Grid: its viewer (the tab's content), "Result N" or the name the user gave it, and the first line of
     * the query that gave it.
     */
    private static final class ResultTab {
        @NotNull
        final ResultSetViewerPanel viewer;
        @NotNull
        final String sql;
        @NotNull
        String name;
        // The user's name (Rename Tab), kept by the tab at the same place in the next runs
        boolean renamed;
        // When Pin Results pinned it or it moved into a window of its own, null while not pinned
        @Nullable
        String pinTime;
        // Its window while it is in a window of its own
        @Nullable
        ResultWindowFrame window;

        ResultTab(@NotNull ResultSetViewerPanel viewer, @NotNull String name, @NotNull String sql) {
            this.viewer = viewer;
            this.name = name;
            this.sql = sql;
        }
    }
}
