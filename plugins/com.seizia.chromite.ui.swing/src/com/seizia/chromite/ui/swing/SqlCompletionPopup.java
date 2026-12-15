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

import com.formdev.flatlaf.util.UIScale;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.text.Document;
import org.fife.ui.rtextarea.RTextArea;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.sql.semantics.completion.SQLCompletionProposalComparator;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import java.awt.*;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * SQL 편집기의 자동완성 팝업(DataGrip·SSMS IntelliSense처럼 커서 아래 목록). 제안 계산은 {@link SqlCompletionAnalysis}가 작업 스레드에서 한다.
 *
 * 설계:
 * <ul>
 *     <li>띄우는 때: Ctrl+Space(편집기 키와 Query > Complete), 구조 구분자 {@code .}을 입력했을 때, 그리고 설정이 켜져 있으면 글자·{@code _}를
 *     입력했을 때(기본 켬, Query > Auto-Complete While Typing). 자동으로 띄울 때는 입력이 멈춘 뒤 지연 시간({@code sqlEditor.completion.autoActivationDelay},
 *     기본 {@value #DEFAULT_ACTIVATION_DELAY}ms, Tools &gt; Options에서 바꿈)이 지나야 분석을 시작한다. SWT 편집기도 같은 두 가지 자동 실행(점, 글자)이 기본으로 켜져 있다.</li>
 *     <li>비동기: 분석은 {@link AbstractJob}에서 돌고 EDT는 기다리지 않는다. 분석 중에 문서가 바뀌면(계속 입력) 그 Job을 취소하고
 *     지연 시간 뒤 새 위치에서 다시 분석한다. 그래서 결과는 늘 마지막 입력 기준이고, 늦게 끝난 이전 결과는 요청 번호로 버린다.</li>
 *     <li>목록이 뜬 뒤 이름 글자를 더 입력하거나 지우면 다시 분석하지 않고 받은 제안을 거른다. 거르기는 엔진의 일치 규칙
 *     ({@code SQLQueryCompletionProposal.validate}: 이름 안 어디든 일치, 점수)을 그대로 쓰고, 정렬은 SWT 팝업과 같은
 *     {@link SQLCompletionProposalComparator}(점수, 이름순, 종류)다. 남는 것이 없거나, 이름이 아닌 글자를 입력하거나, 커서가 단어 앞으로 가면 닫는다.
 *     {@code .}을 입력하면 닫고 새로 분석한다(별칭 뒤 열 목록).</li>
 *     <li>넣기: Enter·Tab·두 번 누르기. SWT 새 엔진 제안과 같이 교체 시작 위치부터 커서까지를 엔진이 만든 글자(따옴표 규칙, 뒤 공백 포함)로 바꾼다.
 *     되돌리기 한 번에 취소되도록 한 편집으로 묶는다. Ctrl+Space로 띄웠는데 제안이 하나뿐이면 목록 없이 바로 넣는다(SWT 기본 설정과 같음).</li>
 *     <li>팝업은 초점을 가져가지 않는 소유 창({@link JWindow}, {@code focusableWindowState = false})이라 입력은 계속 편집기로 가고,
 *     목록 이동 키(위·아래, Page Up/Down, Enter, Tab, Esc)는 편집기의 키 리스너가 먼저 받아 소비한다. 편집기가 초점을 잃거나 창이 움직이면 닫는다.
 *     목록 밖을 누르거나 휠을 돌려도 닫는다(앱 전체의 마우스 이벤트를 목록이 보이거나 계산하는 동안만 듣는다, {@code listenOutside}).
 *     편집기 안이나 초점을 받지 않는 곳(빈 영역, 도구 막대, 도구 창 머리말)을 누르면 초점이 그대로라 초점 잃음만으로는 닫히지 않았다.
 *     누른 동작은 소비하지 않으므로 편집기 안을 누르면 닫히고 커서도 그 자리로 간다.
 *     테마를 바꾸면 FlatLaf가 모든 창을 다시 그리므로 숨은 팝업도 함께 바뀌고, 팝업 창을 처음 만들 때는 편집기와 함께 만든 목록을 현재 테마로 맞춘다.</li>
 *     <li>설명 창: 고른 제안이 바뀌고 잠시({@value #DOC_DELAY}ms) 멈추면 그 설명을 작업 스레드에서 만들어 목록 옆(화면 오른쪽이 모자라면 왼쪽)의
 *     두 번째 소유 창에 보인다(SWT 자동완성의 추가 정보 창). 데이터베이스 개체 제안은 마우스 올림과 같은 설명(종류, 전체 이름, 열·매개변수, 주석,
 *     {@link SqlObjectNavigation#describe})이고 메타데이터를 읽을 수 있어 EDT 밖에서 만든다. 키워드 등은 엔진의 설명 글자이며, 설명이 없거나
 *     이름과 같으면 창을 숨긴다. 만든 설명은 목록이 열려 있는 동안 제안별로 기억한다.</li>
 *     <li>RSyntaxTextArea의 AutoComplete 라이브러리({@code com.fifesoft:autocomplete})는 쓰지 않았다. 3.3.2 소스 기준으로
 *     {@code AutoCompletion.refreshPopupWindow}가 입력할 때마다 EDT에서 {@code CompletionProvider.getCompletions}를 동기로 부르고,
 *     {@code insertCompletion}은 커서 앞 "이미 입력한 글자"만 바꾼다. DB 메타데이터를 읽는 분석을 EDT 밖에서 취소하며 돌리고 엔진의 교체 범위를 쓰려면
 *     제공자, 활성화, 넣기를 모두 바꿔야 해서, 남는 것은 팝업 창뿐이라 의존성(빌드 때 받기, 체크섬, NOTICE)을 늘리지 않고 직접 만들었다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 F단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — F단계")
 * - 2026-11-06 P1: 자동완성 지연 설정 접근자와 처음 쓸 때 기본값 선언(Tools &gt; Options) (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 P1: 행 24, 오른쪽 형식 글자 text.secondary, 둥근 선택(arc 8, 좌우 4)과 글자색 유지 (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 템플릿 이름 뒤의 Tab은 제안 대신 템플릿을 넣음 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-07 프로시저·함수 제안 설정({@code sqlEditor.completion.showProcedures}, SWT와 같이 기본 끔) 접근자 (docs/chromite/swing-followup-fixes.md "자동완성 프로시저")
 * - 2026-11-07 요청에 쿼리 창의 실행 문맥을 넣음(쿼리 창마다 별도 연결, docs/chromite/transactions.md)
 * - 2026-11-08 제안 설명 창(SWT 추가 정보 창). 행 도구 설명은 설명 창이 대신하므로 지움 (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-11-09 Ctrl+Space는 macOS에서도 Control({@link UiKeys#control}, 앱 변경 #24) (docs/chromite/shortcuts.md)
 * - 2026-11-11 목록 밖을 누르거나 휠을 돌리면 닫음(앱 변경 #40: Esc로만 닫혔다) (docs/chromite/swing-sql-editor-session-ui.md "자동완성 창 닫기")
 * - 2026-11-12 열 선택의 줄마다 넣기로는 자동으로 띄우지 않음(앱 변경 #49, docs/chromite/swing-sql-column-selection.md)
 * - 2026-12-15 창의 마지막 스크립트 변수({@link SqlCompletionAnalysis.KeptVariables})를 팝업이 갖고 요청에 넘김. 탭을 닫거나 연결을
 *   바꾸면 버림({@link #reset}) (앱 변경 359, docs/chromite/swing-sql-completion.md "스크립트 변수와 제어 명령")
 */
final class SqlCompletionPopup {

    private static final Log log = Log.getLog(SqlCompletionPopup.class);

    /**
     * Auto-activation after typing a letter or {@code _} (the structure separator always activates).
     */
    static final String PREF_AUTO_ACTIVATE_ON_LETTERS = "sqlEditor.completion.autoActivateOnLetters"; //$NON-NLS-1$
    /**
     * Pause after the last keystroke before an auto-activated analysis starts, in milliseconds.
     */
    static final String PREF_AUTO_ACTIVATION_DELAY = "sqlEditor.completion.autoActivationDelay"; //$NON-NLS-1$
    static final int DEFAULT_ACTIVATION_DELAY = 200;
    /**
     * Stored procedures and functions among the proposals of value and table contexts. Off by default, as the SWT
     * editor's {@code SQLPreferenceConstants.SHOW_COLUMN_PROCEDURES} ({@code SQLEditorPreferencesInitializer}).
     */
    static final String PREF_SHOW_PROCEDURES = "sqlEditor.completion.showProcedures"; //$NON-NLS-1$

    private static final int MAX_VISIBLE_ROWS = 12;
    // size.row.list
    private static final int ROW_HEIGHT = 24;
    // EDT only
    private static boolean defaultsSet;
    private static final int MIN_WIDTH = 280;
    private static final int MAX_WIDTH = 640;
    /**
     * Pause after the selection changes before the description of the selected proposal is computed.
     */
    private static final int DOC_DELAY = 150;
    private static final int DOC_WIDTH = 360;
    private static final int DOC_MAX_HEIGHT = 360;

    private final RTextArea textArea;
    private final Supplier<DBPDataSourceContainer> connectionSupplier;
    private final Supplier<DBCExecutionContext> contextSupplier;
    private final Timer activationTimer;
    private final SQLCompletionProposalComparator comparator =
        new SQLCompletionProposalComparator(SqlCompletionAnalysis.SORT_ALPHABETICALLY, SqlCompletionAnalysis.SEARCH_INSIDE_NAMES);
    // This window's last visible script variables: they hold the session and the script text, so they live with the window
    private final SqlCompletionAnalysis.KeptVariables keptVariables = new SqlCompletionAnalysis.KeptVariables();

    // EDT only
    private int requestSerial;
    @Nullable
    private AbstractJob job;
    private boolean pendingExplicit;
    private boolean pending;
    @Nullable
    private SqlCompletionAnalysis.Result shown;
    /**
     * Start of the word being completed; edits before it end the session.
     */
    private int anchor;
    private boolean inserting;
    private boolean refilterQueued;
    @Nullable
    private JWindow window;
    private final DefaultListModel<SqlCompletionAnalysis.Proposal> listModel = new DefaultListModel<>();
    private final JList<SqlCompletionAnalysis.Proposal> list = new JList<>(listModel);
    // Description window next to the list (EDT only)
    @Nullable
    private JWindow docWindow;
    private final JEditorPane docPane = new JEditorPane();
    private final Timer docTimer;
    // Descriptions computed while the list is open, by proposal (null value: none)
    private final Map<SqlCompletionAnalysis.Proposal, String> docs = new IdentityHashMap<>();
    @Nullable
    private AbstractJob docJob;
    @Nullable
    private Window listenedOwner;
    // Mouse presses and wheel turns anywhere in the application while the list is shown or computed (listenOutside)
    private final AWTEventListener outsideListener = this::outsideEvent;
    private boolean outsideListened;
    private final ComponentAdapter ownerListener = new ComponentAdapter() {
        @Override
        public void componentMoved(ComponentEvent e) {
            hide();
        }

        @Override
        public void componentResized(ComponentEvent e) {
            hide();
        }
    };

    /**
     * @param connectionSupplier connection of the editor at the time of the request (may be null)
     * @param contextSupplier    session of the editor at the time of the request (may be null: the connection's main context)
     */
    SqlCompletionPopup(
        @NotNull RTextArea textArea,
        @NotNull Supplier<DBPDataSourceContainer> connectionSupplier,
        @NotNull Supplier<DBCExecutionContext> contextSupplier
    ) {
        this.textArea = textArea;
        this.connectionSupplier = connectionSupplier;
        this.contextSupplier = contextSupplier;
        activationTimer = new Timer(DEFAULT_ACTIVATION_DELAY, e -> start(pendingExplicit));
        activationTimer.setRepeats(false);

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new ProposalRenderer());
        // A fixed height also spares the list from asking the renderer of every proposal for its height
        list.setFixedCellHeight(UIScale.scale(ROW_HEIGHT));
        list.setFocusable(false);
        docTimer = new Timer(DOC_DELAY, e -> showDescription());
        docTimer.setRepeats(false);
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                docTimer.restart();
            }
        });
        docPane.setEditable(false);
        docPane.setFocusable(false);
        docPane.setContentType("text/html"); //$NON-NLS-1$
        // The pane's font and color instead of the HTML defaults
        docPane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    insertSelected();
                }
            }
        });

        // Control+Space on macOS too, like Query > Complete (MainFrame)
        textArea.getInputMap(JComponent.WHEN_FOCUSED).put(
            UiKeys.control(KeyEvent.VK_SPACE), "chromite.complete"); //$NON-NLS-1$
        textArea.getActionMap().put("chromite.complete", new AbstractAction() { //$NON-NLS-1$
            @Override
            public void actionPerformed(ActionEvent e) {
                complete();
            }
        });
        // Key listeners run before the key bindings, so the list keys never reach the editor while the popup is open
        textArea.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                handleKeyPressed(e);
            }
        });
        textArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                documentChanged(e, true);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                documentChanged(e, false);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                // Attributes only
            }
        });
        textArea.addCaretListener(e -> {
            if (isVisible()) {
                queueRefilter();
            }
        });
        textArea.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                cancel();
            }
        });
    }

    /**
     * Ctrl+Space: proposals for the caret position; connects the editor's connection if needed.
     */
    void complete() {
        activationTimer.stop();
        start(true);
    }

    /**
     * Stops a running analysis and closes the popup (tab closed, focus lost).
     */
    void cancel() {
        activationTimer.stop();
        cancelJob();
        pending = false;
        hide();
    }

    /**
     * As {@link #cancel}, and forgets the kept script variables with the session they belong to (tab closed, connection
     * changed). Focus changes only {@link #cancel}: the variables stay valid while the text outside the statement does.
     */
    void reset() {
        cancel();
        keptVariables.clear();
    }

    /**
     * Listens to the application's mouse presses and wheel turns while the list is shown or computed (EDT).
     */
    private void listenOutside(boolean listen) {
        if (listen != outsideListened) {
            outsideListened = listen;
            if (listen) {
                Toolkit.getDefaultToolkit().addAWTEventListener(outsideListener,
                    AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_WHEEL_EVENT_MASK);
            } else {
                Toolkit.getDefaultToolkit().removeAWTEventListener(outsideListener);
            }
        }
    }

    /**
     * A mouse press or wheel turn outside the list and its description window closes them: in the editor (the click
     * then moves the caret as usual, it is not consumed), another part of the main window (tool windows, tool bars,
     * menus, the empty area), or another window. The list keeps its own clicks and wheel turns.
     */
    private void outsideEvent(@NotNull AWTEvent event) {
        if (event.getID() != MouseEvent.MOUSE_PRESSED && event.getID() != MouseEvent.MOUSE_WHEEL
            || !(event instanceof MouseEvent mouseEvent)) {
            return;
        }
        Component component = mouseEvent.getComponent();
        Window eventWindow = component instanceof Window w ? w : component == null ? null : SwingUtilities.getWindowAncestor(component);
        if (eventWindow != null && (eventWindow == window || eventWindow == docWindow)) {
            return;
        }
        cancel();
    }

    static boolean isAutoActivateOnLetters() {
        return getPreferences().getBoolean(PREF_AUTO_ACTIVATE_ON_LETTERS);
    }

    static void setAutoActivateOnLetters(boolean enabled) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_AUTO_ACTIVATE_ON_LETTERS, enabled);
        PrefUtils.savePreferenceStore(preferences);
    }

    /**
     * Pause after the last keystroke before an auto-activated analysis starts, in milliseconds.
     */
    static int getAutoActivationDelay() {
        return Math.max(0, getPreferences().getInt(PREF_AUTO_ACTIVATION_DELAY));
    }

    static void setAutoActivationDelay(int delay) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_AUTO_ACTIVATION_DELAY, Math.max(0, delay));
        PrefUtils.savePreferenceStore(preferences);
    }

    static boolean isShowProcedures() {
        return getPreferences().getBoolean(PREF_SHOW_PROCEDURES);
    }

    static void setShowProcedures(boolean show) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_SHOW_PROCEDURES, show);
        PrefUtils.savePreferenceStore(preferences);
    }

    /**
     * The bundle preferences with this popup's defaults; the defaults are declared on first use, because Tools &gt; Options
     * may read the settings before any query window (and its popup) exists.
     */
    @NotNull
    private static DBPPreferenceStore getPreferences() {
        DBPPreferenceStore preferences = ChromiteSwingActivator.getInstance().getPreferences();
        if (!defaultsSet) {
            preferences.setDefault(PREF_AUTO_ACTIVATE_ON_LETTERS, true);
            preferences.setDefault(PREF_AUTO_ACTIVATION_DELAY, DEFAULT_ACTIVATION_DELAY);
            preferences.setDefault(PREF_SHOW_PROCEDURES, false);
            defaultsSet = true;
        }
        return preferences;
    }

    private boolean isVisible() {
        return window != null && window.isVisible();
    }

    //////////////////////////////////////////////////////////
    // Activation and analysis

    private void documentChanged(@NotNull DocumentEvent e, boolean insert) {
        // A column edit changes every line of the rectangle: not typing at the caret
        if (inserting || SqlColumnSelection.isEditing(textArea)) {
            return;
        }
        if (pending) {
            // The user keeps typing: the running analysis is for an old text; analyze again once typing pauses
            cancelJob();
            schedule(pendingExplicit);
            return;
        }
        String inserted = insert && e.getLength() == 1 ? getText(e.getOffset(), 1) : null;
        if (isVisible()) {
            if (e.getOffset() < anchor || (insert && !isNamePart(getText(e.getOffset(), e.getLength())))) {
                hide();
                if (".".equals(inserted)) { //$NON-NLS-1$
                    schedule(false);
                }
            } else {
                queueRefilter();
            }
            return;
        }
        if (inserted != null && (inserted.equals(".") //$NON-NLS-1$
            || (isAutoActivateOnLetters() && (Character.isLetter(inserted.charAt(0)) || inserted.charAt(0) == '_')))) {
            schedule(false);
        }
    }

    private void schedule(boolean explicit) {
        pending = true;
        pendingExplicit = explicit;
        // A click elsewhere before the proposals are shown: they are not shown
        listenOutside(true);
        activationTimer.setInitialDelay(getAutoActivationDelay());
        activationTimer.restart();
    }

    private void start(boolean explicit) {
        cancelJob();
        hide();
        int serial = ++requestSerial;
        DBPDataSourceContainer container = connectionSupplier.get();
        if (container == null) {
            pending = false;
            if (explicit) {
                // No connection chosen for this query window yet
                UIManager.getLookAndFeel().provideErrorFeedback(textArea);
            }
            return;
        }
        pending = true;
        pendingExplicit = explicit;
        // A click elsewhere before the proposals are shown: they are not shown
        listenOutside(true);
        SqlCompletionAnalysis.Request request = new SqlCompletionAnalysis.Request(
            container, contextSupplier.get(), textArea.getText(), textArea.getCaretPosition(), explicit, keptVariables);
        AbstractJob analysisJob = new AbstractJob("Search SQL completion proposals") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                SqlCompletionAnalysis.Result result = null;
                try {
                    result = SqlCompletionAnalysis.compute(monitor, request);
                } catch (Throwable e) {
                    log.debug("SQL completion analysis failed", e);
                }
                SqlCompletionAnalysis.Result finalResult = monitor.isCanceled() ? null : result;
                SwingUtilities.invokeLater(() -> analysisDone(serial, finalResult));
                return Status.OK_STATUS;
            }
        };
        analysisJob.setSystem(true);
        analysisJob.setUser(false);
        job = analysisJob;
        analysisJob.schedule();
    }

    private void cancelJob() {
        if (job != null) {
            job.cancel();
            job = null;
        }
    }

    private void analysisDone(int serial, @Nullable SqlCompletionAnalysis.Result result) {
        if (serial != requestSerial || !pending) {
            // A newer request replaced this one, or the session was canceled
            return;
        }
        pending = false;
        job = null;
        if (result == null || result.proposals().isEmpty() || !textArea.isFocusOwner()) {
            return;
        }
        shown = result;
        anchor = result.requestOffset();
        for (SqlCompletionAnalysis.Proposal proposal : result.proposals()) {
            anchor = Math.min(anchor, proposal.getReplacementOffset());
        }
        List<SqlCompletionAnalysis.Proposal> proposals = filter(result);
        if (proposals.isEmpty()) {
            shown = null;
            return;
        }
        if (result.request().explicit() && proposals.size() == 1) {
            // As the SWT editor's default "insert single proposals automatically"
            insert(proposals.getFirst());
            return;
        }
        showList(proposals);
    }

    /**
     * Proposals that still match the text typed since the request, best first.
     */
    @NotNull
    private List<SqlCompletionAnalysis.Proposal> filter(@NotNull SqlCompletionAnalysis.Result result) {
        int caret = textArea.getCaretPosition();
        if (caret < anchor) {
            return List.of();
        }
        // The engine's matching reads the typed text from a JFace document
        Document document = new Document(textArea.getText());
        List<SqlCompletionAnalysis.Proposal> matching = new ArrayList<>();
        for (SqlCompletionAnalysis.Proposal proposal : result.proposals()) {
            if (proposal.getReplacementOffset() <= caret && proposal.validate(document, caret, null)) {
                matching.add(proposal);
            }
        }
        matching.sort(comparator);
        return matching;
    }

    private void queueRefilter() {
        if (refilterQueued) {
            return;
        }
        refilterQueued = true;
        // After the caret has followed the document change
        SwingUtilities.invokeLater(() -> {
            refilterQueued = false;
            if (!isVisible() || shown == null) {
                return;
            }
            List<SqlCompletionAnalysis.Proposal> proposals = filter(shown);
            if (proposals.isEmpty()) {
                hide();
            } else {
                showList(proposals);
            }
        });
    }

    //////////////////////////////////////////////////////////
    // Popup

    private void showList(@NotNull List<SqlCompletionAnalysis.Proposal> proposals) {
        SqlCompletionAnalysis.Proposal selected = list.getSelectedValue();
        listModel.clear();
        listModel.addAll(proposals);
        int selectedIndex = selected != null ? proposals.indexOf(selected) : -1;
        list.setSelectedIndex(Math.max(selectedIndex, 0));
        list.ensureIndexIsVisible(list.getSelectedIndex());

        JWindow popup = getWindow();
        if (popup == null) {
            return;
        }
        list.setVisibleRowCount(Math.min(MAX_VISIBLE_ROWS, proposals.size()));
        popup.pack();
        Dimension size = popup.getPreferredSize();
        size.width = Math.clamp(size.width, MIN_WIDTH, MAX_WIDTH);
        popup.setSize(size);
        popup.setLocation(computeLocation(size));
        if (!popup.isVisible()) {
            popup.setVisible(true);
        }
        listenOutside(true);
        // The list moved or its selection may have changed: the description window follows
        docTimer.restart();
    }

    @Nullable
    private JWindow getWindow() {
        Window owner = SwingUtilities.getWindowAncestor(textArea);
        if (owner == null) {
            return null;
        }
        if (window == null || window.getOwner() != owner) {
            if (window != null) {
                window.dispose();
            }
            window = new JWindow(owner);
            window.setFocusableWindowState(false);
            window.setType(Window.Type.POPUP);
            JScrollPane scrollPane = new JScrollPane(list) {
                @Override
                public void updateUI() {
                    super.updateUI();
                    // The popup menu border of the current look and feel, also after a theme switch
                    setBorder(UIManager.getBorder("PopupMenu.border")); //$NON-NLS-1$
                }
            };
            scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            window.getContentPane().add(scrollPane);
            // The list was created with the editor and missed theme switches made before the popup first appeared
            SwingUtilities.updateComponentTreeUI(window);
        }
        if (listenedOwner != owner) {
            if (listenedOwner != null) {
                listenedOwner.removeComponentListener(ownerListener);
            }
            owner.addComponentListener(ownerListener);
            listenedOwner = owner;
        }
        return window;
    }

    /**
     * Below the line of the completed word, or above it when the screen has no room below.
     */
    @NotNull
    private Point computeLocation(@NotNull Dimension size) {
        Rectangle wordBounds;
        try {
            Rectangle2D view = textArea.modelToView2D(Math.min(anchor, textArea.getDocument().getLength()));
            wordBounds = view != null ? view.getBounds() : new Rectangle();
        } catch (BadLocationException e) {
            wordBounds = new Rectangle();
        }
        Point below = new Point(wordBounds.x, wordBounds.y + wordBounds.height);
        Point above = new Point(wordBounds.x, wordBounds.y);
        SwingUtilities.convertPointToScreen(below, textArea);
        SwingUtilities.convertPointToScreen(above, textArea);
        GraphicsConfiguration configuration = textArea.getGraphicsConfiguration();
        Rectangle screen = configuration != null ? configuration.getBounds() : new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        if (configuration != null) {
            Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
            screen = new Rectangle(screen.x + insets.left, screen.y + insets.top,
                screen.width - insets.left - insets.right, screen.height - insets.top - insets.bottom);
        }
        int x = Math.max(screen.x, Math.min(below.x, screen.x + screen.width - size.width));
        int y = below.y + size.height <= screen.y + screen.height ? below.y : Math.max(screen.y, above.y - size.height);
        return new Point(x, y);
    }

    private void hide() {
        shown = null;
        if (window != null && window.isVisible()) {
            window.setVisible(false);
        }
        if (!pending) {
            listenOutside(false);
        }
        docTimer.stop();
        cancelDocJob();
        docs.clear();
        hideDescription();
    }

    //////////////////////////////////////////////////////////
    // Description window

    /**
     * Shows the description of the selected proposal, computing it first if needed.
     */
    private void showDescription() {
        cancelDocJob();
        SqlCompletionAnalysis.Proposal proposal = isVisible() ? list.getSelectedValue() : null;
        if (proposal == null) {
            hideDescription();
            return;
        }
        if (docs.containsKey(proposal)) {
            showDescription(docs.get(proposal));
            return;
        }
        DBSObject object = proposal.getObject();
        if (object == null) {
            String description = proposal.getAdditionalProposalInfo();
            String html = CommonUtils.isEmptyTrimmed(description) || description.strip().equalsIgnoreCase(proposal.getDisplayString())
                ? null
                : "<html><body>" + CommonUtils.escapeHtml(description.strip()).replace("\n", "<br>") + "</body></html>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            docs.put(proposal, html);
            showDescription(html);
            return;
        }
        // A database object: its columns or parameters may have to be read
        AbstractJob job = new AbstractJob("Describe SQL completion proposal") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                String html = null;
                try {
                    html = SqlObjectNavigation.describe(monitor, object);
                } catch (Throwable e) {
                    log.debug("Can't describe " + object.getName(), e);
                }
                if (!monitor.isCanceled()) {
                    String result = html;
                    SwingUtilities.invokeLater(() -> {
                        docs.put(proposal, result);
                        if (isVisible() && list.getSelectedValue() == proposal) {
                            showDescription(result);
                        }
                    });
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setUser(false);
        docJob = job;
        job.schedule();
    }

    private void cancelDocJob() {
        if (docJob != null) {
            docJob.cancel();
            docJob = null;
        }
    }

    private void showDescription(@Nullable String html) {
        if (html == null || window == null || !window.isVisible()) {
            hideDescription();
            return;
        }
        if (docWindow == null || docWindow.getOwner() != window.getOwner()) {
            if (docWindow != null) {
                docWindow.dispose();
            }
            docWindow = new JWindow(window.getOwner());
            docWindow.setFocusableWindowState(false);
            docWindow.setType(Window.Type.POPUP);
            JScrollPane scrollPane = new JScrollPane(docPane) {
                @Override
                public void updateUI() {
                    super.updateUI();
                    setBorder(UIManager.getBorder("PopupMenu.border")); //$NON-NLS-1$
                }
            };
            scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            docWindow.getContentPane().add(scrollPane);
            // The pane was created with the editor and missed theme switches made before the window first appeared
            SwingUtilities.updateComponentTreeUI(docWindow);
        }
        docPane.setFont(list.getFont());
        docPane.setText(html);
        docPane.setCaretPosition(0);
        int width = UIScale.scale(DOC_WIDTH);
        // The height the text needs at the window's width
        docPane.setSize(width, Short.MAX_VALUE);
        Insets insets = ((JComponent) docWindow.getContentPane().getComponent(0)).getInsets();
        int height = Math.min(UIScale.scale(DOC_MAX_HEIGHT), docPane.getPreferredSize().height + insets.top + insets.bottom);
        Rectangle popup = window.getBounds();
        GraphicsConfiguration configuration = window.getGraphicsConfiguration();
        Rectangle screen = configuration != null ? configuration.getBounds() : new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        int x = popup.x + popup.width + 2;
        if (x + width > screen.x + screen.width) {
            // No room on the right: on the left of the list
            x = Math.max(screen.x, popup.x - width - 2);
        }
        docWindow.setBounds(x, popup.y, width, height);
        if (!docWindow.isVisible()) {
            docWindow.setVisible(true);
        }
    }

    private void hideDescription() {
        if (docWindow != null && docWindow.isVisible()) {
            docWindow.setVisible(false);
        }
    }

    private void handleKeyPressed(@NotNull KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.VK_ESCAPE && pending) {
            activationTimer.stop();
            cancelJob();
            pending = false;
            e.consume();
            return;
        }
        if (!isVisible() || e.isAltDown() || e.isControlDown() || e.isMetaDown()) {
            return;
        }
        int size = listModel.getSize();
        int index = list.getSelectedIndex();
        int page = Math.max(1, list.getVisibleRowCount() - 1);
        switch (e.getKeyCode()) {
            case KeyEvent.VK_DOWN -> select(index + 1 < size ? index + 1 : 0);
            case KeyEvent.VK_UP -> select(index > 0 ? index - 1 : size - 1);
            case KeyEvent.VK_PAGE_DOWN -> select(Math.min(size - 1, index + page));
            case KeyEvent.VK_PAGE_UP -> select(Math.max(0, index - page));
            case KeyEvent.VK_ENTER, KeyEvent.VK_TAB -> {
                if (e.isShiftDown()) {
                    return;
                }
                if (e.getKeyCode() == KeyEvent.VK_TAB && textArea instanceof SqlEditorPanel.SqlTextArea sqlTextArea
                    && SqlTemplates.findAtCaret(sqlTextArea) != null) {
                    // A template name: Tab inserts the template (the editor's Tab key), Enter still takes the proposal
                    hide();
                    return;
                }
                insertSelected();
            }
            case KeyEvent.VK_ESCAPE -> hide();
            default -> {
                return;
            }
        }
        e.consume();
    }

    private void select(int index) {
        if (index >= 0 && index < listModel.getSize()) {
            list.setSelectedIndex(index);
            list.ensureIndexIsVisible(index);
        }
    }

    private void insertSelected() {
        SqlCompletionAnalysis.Proposal proposal = list.getSelectedValue();
        if (proposal != null) {
            insert(proposal);
        }
    }

    /**
     * Replaces the text from the proposal's replacement offset to the caret, as the SWT
     * {@code SQLEditorQueryCompletionProposal.apply}; the caret ends after the inserted text.
     */
    private void insert(@NotNull SqlCompletionAnalysis.Proposal proposal) {
        hide();
        int caret = textArea.getCaretPosition();
        int start = proposal.getReplacementOffset();
        if (start < 0 || start > caret) {
            return;
        }
        String text = proposal.getInsertText();
        inserting = true;
        textArea.beginAtomicEdit();
        try {
            textArea.replaceRange(text, start, caret);
            textArea.setCaretPosition(start + text.length());
        } finally {
            textArea.endAtomicEdit();
            inserting = false;
        }
    }

    @NotNull
    private String getText(int offset, int length) {
        try {
            return textArea.getDocument().getText(offset, length);
        } catch (BadLocationException e) {
            return "";
        }
    }

    /**
     * Characters of an unquoted name: typing them keeps the popup and filters it.
     */
    private static boolean isNamePart(@NotNull String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '$') {
                return false;
            }
        }
        return !text.isEmpty();
    }

    /**
     * DataGrip completion row (size.row.list 24): icon of the object kind (navigator icons) 6px before the name, and the
     * engine's decoration (e.g. the column's type or table) right-aligned in text.secondary. The selection is the
     * rounded selection.bg of the theme's lists (List.selectionArc, List.selectionInsets), painted here because the list
     * draws it only for its default renderers; the text keeps its color on it.
     */
    private static final class ProposalRenderer extends JPanel implements ListCellRenderer<SqlCompletionAnalysis.Proposal> {
        private final JLabel nameLabel = new JLabel();
        private final JLabel decorationLabel = new JLabel();
        @Nullable
        private Color selectionColor;

        ProposalRenderer() {
            super(new BorderLayout(UIScale.scale(16), 0));
            setOpaque(false);
            nameLabel.setIconTextGap(UIScale.scale(6));
            add(nameLabel, BorderLayout.CENTER);
            add(decorationLabel, BorderLayout.EAST);
            // List.selectionInsets (4) + space.8 inside the selection
            setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(12), 0, UIScale.scale(12)));
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (selectionColor != null) {
                Insets insets = UIManager.getInsets("List.selectionInsets"); //$NON-NLS-1$
                int arc = UIScale.scale(UIManager.getInt("List.selectionArc")); //$NON-NLS-1$
                int left = insets != null ? UIScale.scale(insets.left) : 0;
                int right = insets != null ? UIScale.scale(insets.right) : 0;
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(selectionColor);
                    g2.fillRoundRect(left, 0, getWidth() - left - right, getHeight(), arc, arc);
                } finally {
                    g2.dispose();
                }
            }
            super.paintComponent(g);
        }

        @Override
        public Component getListCellRendererComponent(
            JList<? extends SqlCompletionAnalysis.Proposal> list,
            SqlCompletionAnalysis.Proposal value,
            int index,
            boolean isSelected,
            boolean cellHasFocus
        ) {
            // The list never has the focus (the editor keeps it), so the focused selection color is taken from the
            // theme: FlatLaf would show its inactive selection color
            selectionColor = isSelected ? UIManager.getColor("List.selectionBackground") : null; //$NON-NLS-1$
            nameLabel.setForeground(list.getForeground());
            Color decorationColor = UIManager.getColor("Chromite.secondaryForeground"); //$NON-NLS-1$
            decorationLabel.setForeground(decorationColor != null ? decorationColor : list.getForeground());
            nameLabel.setFont(list.getFont());
            decorationLabel.setFont(list.getFont());
            nameLabel.setText(value.getDisplayString());
            nameLabel.setIcon(NodeIcons.getIcon(value.getObjectImage()));
            decorationLabel.setText(CommonUtils.notEmpty(value.getDecoration()).strip());
            return this;
        }
    }
}
