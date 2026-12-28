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
import com.formdev.flatlaf.ui.FlatListUI;
import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.AITextUtils;
import com.seizia.chromite.model.ai.AIUsage;
import com.seizia.chromite.model.ai.agent.AIAgentProviders;
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.ai.agent.AIToolRowChange;
import com.seizia.chromite.model.ai.registry.AISettingsEventListener;
import com.seizia.chromite.model.ai.registry.AISettingsManager;
import com.seizia.chromite.model.ai.tools.chat.AIAgentChat;
import com.seizia.chromite.model.ai.tools.chat.AIAgentChatRunner;
import com.seizia.chromite.model.ai.tools.chat.AIAgentChatStore;
import com.seizia.chromite.model.ai.tools.chat.AIAgentToolSets;
import com.seizia.chromite.model.ai.tools.mcp.AIAgentPlaybooks;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.SQLScriptParser;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.ui.swing.internal.AiMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.utils.PrefUtils;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.border.AbstractBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.io.IOException;
import java.text.DateFormat;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The "Chromite Agent" tool window: conversations with an AI model that works on the user's connections through the agent
 * tools (docs/chromite/ai-agent.md "2단계").
 *
 * 설계:
 * <ul>
 *     <li>대화 실행은 모델 번들의 {@link AIAgentChatRunner}가 작업({@link AbstractJob}) 안에서 한다. 이 창은 EDT에서 화면만 고친다(모델 호출을 EDT에서
 *     하지 않는다). 작업의 진행은 {@link AIAgentChatRunner.Listener}로 받아 {@link SwingUtilities#invokeLater}로 넘긴다. 글 조각은 짧은 타이머로 모아
 *     다시 그린다(조각마다 Markdown을 다시 해석하지 않게). 그릴 항목은 하나가 아니라 모음({@code pendingRender})이다. 도구가 타이머 간격보다
 *     빨리 끝나면 다음 응답의 글이 타이머 전에 오는데, 항목 하나만 기억하면 앞 글의 남은 조각이 그려지지 않아 첫 조각에서 멈춘다.</li>
 *     <li>제공자·모델·연결·데이터베이스는 대화마다 저장한다. 새 대화는 활성 쿼리 창의 연결과 현재 데이터베이스(쿼리 창이 쓰는 기본 실행 문맥의
 *     기본 카탈로그·스키마)로 시작한다. 모델은 이 연결을 도구의 기본 {@code connection} 인수로 쓴다.</li>
 *     <li>입력은 상자 하나({@link ComposerPanel})다. 위에 글, 상자 안 아래 줄 왼쪽에 모델 단추({@code modelButton}), 오른쪽에
 *     보내기·중지 단추(강조색 정사각형)가 있다. 상자는 입력란의, 단추는 보통 단추의 모서리 값을 테마에서 받는다: 창 안에서만 쓰는 모서리는
 *     앱의 다른 입력란·단추와 달라 보인다. 제공자는 상자 아래의 콤보({@code providerCombo})로 고르고, 모델 단추는 고른 제공자의 모델만 보인다.
 *     제공자와 모델을 한 목록에 묶으면 다른 제공자를 설정한 뒤에도 대화가 설정되지 않은 제공자에 남아, 사용자가 긴 목록에서 맞는 줄을 찾아야
 *     안내가 사라졌다(앱 변경 #110). 같은 이유로, 빈 대화가 설정되지 않은 제공자에 있을 때 제공자가 하나만 설정되어 있거나 하나가 새로
 *     설정되면 그 제공자로 넘어간다({@link #settingsChanged}). 메시지가 있는 대화는 스스로 넘어가지 않는다.</li>
 *     <li>대화 기록은 도구 막대의 단추가 여는 팝업 목록(거르기 입력란, 최근 순)이다. 대화를 늘 보이는 콤보로 두지 않고 필요할 때 여는 목록으로 두어
 *     맨 위 줄을 도구 막대만 남겼다. 빈 대화는 목록에 넣지 않는다(빈 대화는 새 대화로 다시 쓴다).</li>
 *     <li>플레이북 단추는 MCP 프롬프트와 같은 글({@link AIAgentPlaybooks#getText})을 채워 보낸다. 대화에는 짧은 이름만 보인다.</li>
 *     <li>쓰기 도구의 확인과 트랜잭션 질문은 {@link AiConfirmationDialog}가 한다(실행기가 부름). 이 창은 그 결과를 도구 카드로 보여 줄 뿐이다.</li>
 *     <li>실행 중에는 대화를 바꾸거나 지울 수 없다. 작업이 쓰는 대화 객체를 화면이 바꾸지 않게 하기 위해서다. 중지는 작업을 취소하고(모니터 취소),
 *     실행기가 HTTP 스트림을 닫고 실행 중인 도구와 열린 확인 대화상자를 끝낸다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "2단계")
 * - 2026-11-07 화면 이름을 Chromite Agent로 바꾼 데 맞춰 화면 문구를 인용한 주석을 고침(docs/chromite/ai-agent.md "명칭")
 * - 2026-11-07 새 대화와 "이 쿼리에 대해 묻기"의 현재 데이터베이스를 쿼리 창의 실행 문맥에서 읽음({@link #getCurrentDatabase(SqlEditorPanel)},
 *   쿼리 창마다 별도 연결, docs/chromite/transactions.md)
 * - 2026-11-08 대화 삭제 확인은 대화 삭제 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 다시 그릴 글 항목을 모음으로 둠: 도구 뒤 글이 첫 조각에서 멈추던 문제(docs/chromite/ai-agent.md "글 조각 그리기")
 * - 2026-11-08 실행 중인 도구의 진행 글로 도구 카드를 고침({@code toolProgress}, 백업·복원 도구)
 * - 2026-11-08 설정 단추(도구 막대, 공급자 미설정 안내)가 Options를 Chromite Agent 페이지(Providers 탭)로 엶
 *   (docs/chromite/ai-agent.md "설정 열기")
 * - 2026-11-08 위쪽 제공자·모델 줄을 없애고 제공자를 함께 고르는 모델 선택 하나를 보내기와 같은 줄 왼쪽에 둠, 맨 위 대화 콤보를 없애고
 *   대화 기록 팝업(거르기, 이동, 삭제)을 둠, 차례가 끝나면 토큰 사용량을 상태 줄에 보임 (docs/chromite/ai-agent.md "채팅 도구 창")
 * - 2026-11-08 대화를 보일 때 공급자 미설정 안내를 다시 정함: 창이 시작할 때부터 보이면(기본 배치, 앱 변경 #12) 대화를 읽기 전 빈 모델
 *   선택으로 정해 안내가 안 보이던 문제 (docs/chromite/ai-agent.md "채팅 도구 창")
 * - 2026-11-12 경고 글자는 아이콘 색 대신 글자용 경고 색 {@code Chromite.status.warningForeground}(앱 변경 #55: 밝은 테마의 경고 색 #FFAF0F는
 *   흰 바탕에서 1.8:1) (docs/chromite/design-spec.md "적용 현황 — 글자 선명도와 대비")
 * - 2026-11-12 도구 호출을 못 하는 제공자·모델이면 입력란 위에 늘 보이는 안내({@code toolsOffNotice}): 채팅은 도구 없이 SQL을 제안하고 사용자가
 *   [쿼리 창에서 열기]로 연다 (앱 변경 #64, docs/chromite/ai-agent.md "도구 묶음")
 * - 2026-11-12 제공자 설정 안내의 글이 패널 폭을 씀: 글자 단추 옆에서 좁은 칸으로 접혀 잘렸다(Mac 1024px, Windows 100%).
 *   두 안내를 HTML 라벨 대신 {@link WrappingNote}로(HTML 라벨의 높이는 마지막으로 그린 폭을 따라가 한 번 늦음) (앱 변경 #71 f,
 *   docs/chromite/ai-agent.md "채팅 도구 창")
 * - 2026-11-12 제공자 설정 안내의 [Chromite Agent 설정] 글자 단추를 도구 막대와 같은 톱니 아이콘 단추로, 글 오른쪽 첫 줄 가운데에(사용자 결정
 *   "그냥 톱니바퀴 아이콘으로 교체해. 그러면 편하잖아", 앱 변경 #72)
 * - 2026-11-13 입력을 둥근 상자({@link ComposerPanel})로: 글 아래 상자 안에 모델 단추(고른 제공자의 모델 목록)와 강조색 원 보내기·중지 단추,
 *   상자 아래에 제공자 콤보. 합친 모델 선택(제공자 제목, "설정 필요" 항목)과 직접 입력의 제공자 질문을 지움. 설정이 바뀌면 빈 대화를 하나뿐인
 *   또는 새로 설정된 제공자로 옮기고, 새 대화는 설정된 제공자로 시작함 (사용자 요청 "모델 선택 ux흐름을 개선", 앱 변경 #110,
 *   docs/chromite/ai-agent.md "채팅 도구 창")
 * - 2026-12-21 대화 제목을 48자에서 자를 때 두 반쪽 문자를 가르지 않음({@link AITextUtils#characterEnd}). 반쪽이 남은 제목은 화면에 깨진
 *   글자로 보였고, 대화 파일을 UTF-8로 쓰지 못해 그 대화가 저장되지 않았다 (결함 655, docs/chromite/ai-agent.md "화면에서 자르는 글")
 * - 2026-12-24 고른 제공자·모델은 콤보·모델 목록에서 고르거나 보낼 때만 기억함({@link AIAgentProviders#saveChoice}). {@code @ai}도 이 값을 쓰는데,
 *   전에는 옛 대화를 열거나 연결이 채워지기만 해도 그 대화의 제공자로 바뀌었다 (작업 702, docs/chromite/ai-agent.md "{@code @ai}의 제공자")
 * - 2026-12-25 GitHub Copilot은 보내기 전에 실행 파일이 있는지 봄({@link CopilotSetup}) (작업 36, docs/chromite/copilot-provider.md)
 * - 2026-12-26 회사 정책이 허용한 제공자만 콤보에 넣고, 허용하지 않은 제공자의 대화는 안내에 그것을 적음 (작업 739, docs/chromite/company-policy.md)
 * - 2026-12-27 모서리를 앱의 나머지와 맞춤: 입력 상자는 입력란의 둥글기, 모델·보내기·중지 단추는 보통 단추의 둥글기, 사용자 글 상자는 도구 카드와
 *   같은 8, 대화 기록에서 고른 줄은 테마의 목록 선택 모양 (작업 776, docs/chromite/ai-agent.md "채팅 도구 창")
 * - 2026-12-27 보내지 못한 중지를 상태 줄에 알리고, 다시 누르면 다시 보냄 (작업 787,
 *   docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-27 도구 카드의 되돌리기 스크립트 링크({@link Host#openUndoScript}) (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 쿼리 창의 문장을 묻는 글에서 그 문장의 비밀번호를 가림 (결함 811, docs/chromite/ai-agent.md "문장에 적힌 비밀번호 가리기")
 * - 2026-12-27 플레이북 "성능 점검" (작업 899, docs/chromite/performance-report.md "Agent")
 * - 2026-12-29 앱의 HTML 글을 {@link UiHtml#own}으로 표시: 표시하지 않은 글은 {@code <html>}로 시작해도 글자 그대로 보임 (작업 1157, docs/chromite/outside-text.md)
 */
final class AiAssistantPanel extends JPanel {

    private static final Log log = Log.getLog(AiAssistantPanel.class);

    private static final String PREF_MODELS_PREFIX = "ai.chat.models."; //$NON-NLS-1$
    private static final int RENDER_DELAY_MS = 80;
    private static final int TITLE_CHARS = 48;
    // The model list gets a filter field above this many models (a vLLM or Ollama server can serve many)
    private static final int MODEL_FILTER_THRESHOLD = 10;
    // The send and stop buttons: filled with the accent color like a dialog's primary button, the focus as a ring in the
    // on-accent color (an accent ring would not show on the accent fill). The ring's width is set here because the light
    // theme shows a button's focus by its background alone (Button.innerFocusWidth 0), which is the accent for both states
    private static final String ACCENT_BUTTON_STYLE = "background: $Button.default.background; innerFocusWidth: 1; " //$NON-NLS-1$
        + "foreground: $Button.default.foreground; hoverBackground: $Button.default.hoverBackground; " //$NON-NLS-1$
        + "pressedBackground: $Button.default.pressedBackground; focusedBackground: $Button.default.focusedBackground; " //$NON-NLS-1$
        + "borderColor: $Button.default.borderColor; hoverBorderColor: $Button.default.hoverBorderColor; " //$NON-NLS-1$
        + "focusedBorderColor: $Button.default.focusedBorderColor; focusColor: $Button.default.foreground"; //$NON-NLS-1$

    /**
     * What the tool window needs from the main window.
     */
    interface Host {
        /** The active query window, or null. */
        @Nullable
        SqlEditorPanel getActiveEditor();

        /** A new query window with the text (not executed). */
        void openSqlEditor(@Nullable DBPDataSourceContainer connection, @NotNull String sql, @Nullable String title);

        /** Shows the Chromite Agent tool window. */
        void showAssistant();

        /** Tools &gt; Options at a page ({@link OptionsDialog#PAGE_AGENT}). */
        void openOptions(@NotNull String pageId);

        /** The undo script of a tool call, in a query window (not executed). */
        void openUndoScript(@NotNull AIToolRowChange.Outcome undoScript);
    }

    private record Playbook(@NotNull String name, @NotNull String label, boolean needsSql) {
    }

    /** "Enter Model Name" at the end of the model list. */
    private enum PickerAction {
        ENTER_MODEL
    }

    private final Host host;
    private final List<AIAgentChat> chats = new ArrayList<>();
    @Nullable
    private AIAgentChat chat;
    @Nullable
    private AbstractJob runningJob;

    // The conversation's model, in the input box: as wide as the name, narrower (with "...") in a narrow tool window
    // (BoxLayout grows a component up to its maximum and shrinks it down to its minimum)
    private final JButton modelButton = new JButton() {
        @Override
        public Dimension getMinimumSize() {
            Dimension size = getPreferredSize();
            return new Dimension(Math.min(size.width, size.height), size.height);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }
    };
    // Below the input box, as wide as the longest provider name, narrower (with "...") in a narrow tool window
    private final JComboBox<String> providerCombo = new JComboBox<>(AIAgentProviders.getAllowedProviders().toArray(String[]::new)) {
        @Override
        public Dimension getMinimumSize() {
            Dimension size = getPreferredSize();
            // The arrow and a little of the name, so the combo fits the narrowest tool window (the minimum card width)
            return new Dimension(Math.min(size.width, size.height * 2), size.height);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }
    };
    // Providers that were set up when the settings were last read: settingsChanged compares them to tell a new one
    private final Set<String> readyProviders = new HashSet<>();
    // The providers the company policy refuses, with what to tell the user; read together with the ready ones
    private final Map<String, String> refusedProviders = new HashMap<>();
    private final JComboBox<Object> connectionCombo = new JComboBox<>();
    private final JComboBox<String> databaseCombo = new JComboBox<>();
    private final JPanel transcript = new TranscriptPanel();
    private final JScrollPane transcriptScroll;
    private final JTextArea input = new JTextArea(3, 20);
    private final ComposerPanel composer = new ComposerPanel();
    private final JButton sendButton = new SquareButton();
    private final JButton stopButton = new SquareButton();
    private final JLabel statusLabel = new JLabel(" "); //$NON-NLS-1$
    private final JPanel setupNotice = new JPanel(new BorderLayout(UIScale.scale(4), 0));
    private final JTextArea setupNoticeText = new WrappingNote(AiMessages.ai_setup_notice);
    // The provider's model can't call tools: the chat works without them (AIAgentToolSets.isToolsOff)
    private final JTextArea toolsOffNotice = new WrappingNote(AiMessages.ai_tools_off_notice);
    private final Action newChatAction;
    private final Action deleteChatAction;
    private final Action historyAction;
    private final Action playbooksAction;
    private final Map<String, JComponent> entryViews = new HashMap<>();
    private final Timer renderTimer;
    private final AISettingsEventListener settingsListener = registry -> SwingUtilities.invokeLater(this::settingsChanged);
    // Text entries with appended text not drawn yet (see the class comment)
    private final Set<AIAgentChat.Entry> pendingRender = new LinkedHashSet<>();
    private boolean updating;
    // Tokens of the last turn, shown in the status line when the turn ends
    @Nullable
    private AIUsage turnUsage;

    AiAssistantPanel(@NotNull Host host) {
        super(new BorderLayout());
        this.host = host;
        setOpaque(false);

        newChatAction = createAction(AiMessages.ai_new_chat, this::newChat);
        deleteChatAction = createAction(AiMessages.ai_delete_chat, this::deleteChat);
        historyAction = createAction(AiMessages.ai_history, null);
        playbooksAction = createAction(AiMessages.ai_playbooks, null);

        readReadyProviders();
        providerCombo.setRenderer(new ProviderRenderer());
        providerCombo.setToolTipText(AiMessages.ai_provider);
        providerCombo.getAccessibleContext().setAccessibleName(AiMessages.ai_provider);
        providerCombo.addActionListener(e -> {
            if (!updating && providerCombo.getSelectedItem() instanceof String engineId) {
                providerChosen(engineId);
            }
        });
        connectionCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof DBPDataSourceContainer container) {
                    setText(container.getName());
                    setIcon(NodeIcons.getIcon(container.getDriver().getIcon()));
                } else {
                    setText(AiMessages.ai_no_connection);
                    setIcon(null);
                }
                return this;
            }
        });
        connectionCombo.setToolTipText(AiMessages.ai_connection_tip);
        connectionCombo.addActionListener(e -> {
            if (!updating) {
                connectionChanged(connectionCombo.getSelectedItem() instanceof DBPDataSourceContainer c ? getCurrentDatabase(c) : null);
            }
        });
        databaseCombo.setEditable(true);
        databaseCombo.setToolTipText(AiMessages.ai_database_tip);
        databaseCombo.addActionListener(e -> {
            if (!updating) {
                contextChanged();
            }
        });

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(createToolBar());
        top.add(createRow(connectionCombo, databaseCombo));
        add(top, BorderLayout.NORTH);

        transcriptScroll = new JScrollPane(transcript, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        transcriptScroll.setBorder(BorderFactory.createEmptyBorder());
        transcriptScroll.getViewport().setOpaque(false);
        transcriptScroll.setOpaque(false);
        transcriptScroll.getVerticalScrollBar().setUnitIncrement(16);
        add(transcriptScroll, BorderLayout.CENTER);
        add(createInput(), BorderLayout.SOUTH);

        renderTimer = new Timer(RENDER_DELAY_MS, e -> renderPending());
        renderTimer.setRepeats(false);
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                refreshConnections();
                updateSetupNotice();
                if (chat != null && chat.isEmpty() && runningJob == null) {
                    applyActiveEditorContext();
                }
            }
        });
        AISettingsManager.getInstance().addChangedListener(settingsListener);
        loadChats();
    }

    //////////////////////////////////////////////////////////
    // Layout

    /**
     * The top row: the tool bar alone, at the left like the other tool windows' tool bars.
     */
    @NotNull
    private JComponent createToolBar() {
        JToolBar toolBar = new OverflowToolBar();
        toolBar.setOpaque(false);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        toolBar.add(UiIcons.createActionButton(newChatAction, "new-query")); //$NON-NLS-1$
        toolBar.add(UiIcons.createActionButton(deleteChatAction, "close")); //$NON-NLS-1$
        JButton historyButton = UiIcons.createActionButton(historyAction, "history"); //$NON-NLS-1$
        historyButton.addActionListener(e -> showHistory(historyButton, "")); //$NON-NLS-1$
        toolBar.add(historyButton);
        toolBar.addSeparator();
        JButton playbooksButton = UiIcons.createActionButton(playbooksAction, "library"); //$NON-NLS-1$
        playbooksButton.addActionListener(e -> showPlaybooks(playbooksButton));
        toolBar.add(playbooksButton);
        toolBar.add(UiIcons.createActionButton(createAction(AiMessages.ai_settings, () -> host.openOptions(OptionsDialog.PAGE_AGENT)), "settings")); //$NON-NLS-1$
        return toolBar;
    }

    @NotNull
    private static JComponent createRow(@NotNull JComponent left, @NotNull JComponent right) {
        JPanel row = new JPanel(new GridLayout(1, 2, UIScale.scale(4), 0));
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(8), UIScale.scale(4), UIScale.scale(8)));
        left.setPreferredSize(new Dimension(UIScale.scale(60), left.getPreferredSize().height));
        right.setPreferredSize(new Dimension(UIScale.scale(60), right.getPreferredSize().height));
        row.add(left);
        row.add(right);
        return row;
    }

    @NotNull
    private JComponent createInput() {
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        input.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, AiMessages.ai_input_placeholder);
        input.setToolTipText(AiMessages.ai_input_tip);
        // Enter sends, Shift+Enter starts a new line
        input.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "chromite.ai.send"); //$NON-NLS-1$
        input.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "insert-break"); //$NON-NLS-1$
        input.getActionMap().put("chromite.ai.send", createAction(AiMessages.ai_send, this::sendInput)); //$NON-NLS-1$
        // The box paints the text's background and its focus (see ComposerPanel)
        input.setOpaque(false);
        input.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                composer.repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                composer.repaint();
            }
        });
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updateSendButton();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updateSendButton();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updateSendButton();
            }
        });
        sendButton.addActionListener(e -> sendInput());
        stopButton.addActionListener(e -> stop());
        // Icon buttons: the tool tip and the accessible name are the function's name (app change #103)
        for (JButton button : List.of(sendButton, stopButton)) {
            String name = button == sendButton ? AiMessages.ai_send : AiMessages.ai_stop;
            button.setIcon(UiIcons.inColor(UiIcons.get(button == sendButton ? "run" : "stop"), //$NON-NLS-1$ //$NON-NLS-2$
                "Button.default.foreground", "Button.disabledText")); //$NON-NLS-1$ //$NON-NLS-2$
            button.setToolTipText(name);
            button.getAccessibleContext().setAccessibleName(name);
            button.putClientProperty(FlatClientProperties.STYLE, ACCENT_BUTTON_STYLE);
        }
        stopButton.setVisible(false);
        // The model button is a plain button, so it has the theme's corners and its hover, pressed, focus and disabled
        // looks; Enter and Down open the list like a combo's, Space presses it like any button
        modelButton.addActionListener(e -> showModels());
        for (int key : new int[]{KeyEvent.VK_ENTER, KeyEvent.VK_DOWN}) {
            modelButton.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), "chromite.ai.models"); //$NON-NLS-1$
        }
        modelButton.getActionMap().put("chromite.ai.models", createAction(AiMessages.ai_model_choose, this::showModels)); //$NON-NLS-1$

        JScrollPane inputScroll = new JScrollPane(input);
        inputScroll.setBorder(BorderFactory.createEmptyBorder());
        inputScroll.setOpaque(false);
        inputScroll.getViewport().setOpaque(false);
        // The bottom row inside the box: the model at the left, send / stop at the right
        JPanel modelRow = new JPanel();
        modelRow.setOpaque(false);
        modelRow.setLayout(new BoxLayout(modelRow, BoxLayout.X_AXIS));
        modelRow.add(modelButton);
        modelRow.add(Box.createHorizontalGlue());
        modelRow.add(Box.createHorizontalStrut(UIScale.scale(4)));
        modelRow.add(sendButton);
        modelRow.add(stopButton);
        composer.add(inputScroll, BorderLayout.CENTER);
        composer.add(modelRow, BorderLayout.SOUTH);

        // Below the box: the provider at the left, the status line under it
        JPanel providerRow = new JPanel();
        providerRow.setOpaque(false);
        providerRow.setLayout(new BoxLayout(providerRow, BoxLayout.X_AXIS));
        providerRow.add(providerCombo);
        providerRow.add(Box.createHorizontalGlue());
        statusLabel.putClientProperty(FlatClientProperties.STYLE_CLASS, "small"); //$NON-NLS-1$
        statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        JPanel statusRow = new JPanel(new BorderLayout(0, UIScale.scale(2)));
        statusRow.setOpaque(false);
        statusRow.add(providerRow, BorderLayout.CENTER);
        statusRow.add(statusLabel, BorderLayout.SOUTH);

        // The text takes the panel's width but the gear's and wraps in a narrow tool window; the gear (the tool bar's settings
        // button, user decision app change 72) sits at its right, in the middle of the first line
        setupNoticeText.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.warningForeground"); //$NON-NLS-1$
        JButton noticeButton = UiIcons.createActionButton(createAction(AiMessages.ai_settings, () -> host.openOptions(OptionsDialog.PAGE_AGENT)), "settings"); //$NON-NLS-1$
        noticeButton.getAccessibleContext().setAccessibleName(AiMessages.ai_settings);
        // Reachable with the Tab key like the text button it replaces (tool bar buttons are not)
        noticeButton.setFocusable(true);
        setupNotice.setOpaque(false);
        setupNotice.add(alignFirstLine(setupNoticeText, noticeButton, true), BorderLayout.CENTER);
        setupNotice.add(alignFirstLine(noticeButton, setupNoticeText, false), BorderLayout.EAST);
        setupNotice.setVisible(false);

        JPanel panel = new JPanel(new BorderLayout(0, UIScale.scale(4)));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(8), UIScale.scale(6), UIScale.scale(8)));
        toolsOffNotice.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.warningForeground"); //$NON-NLS-1$
        toolsOffNotice.setVisible(false);
        JPanel notices = new JPanel(new BorderLayout(0, UIScale.scale(4)));
        notices.setOpaque(false);
        notices.add(setupNotice, BorderLayout.NORTH);
        notices.add(toolsOffNotice, BorderLayout.SOUTH);
        panel.add(notices, BorderLayout.NORTH);
        panel.add(composer, BorderLayout.CENTER);
        panel.add(statusRow, BorderLayout.SOUTH);
        return panel;
    }

    /**
     * The input box (app change #110): a box in the text field colors and with the text field corners (TextComponent.arc)
     * around the text and the row of the model and send buttons. The box shows the text's focus as a text field does
     * (Component.focusedBorderColor, border + inner focus width); the text area has no border of its own. The padding is
     * Button.toolbar.margin (smaller in compact mode). Read when laid out and painted, so the box follows theme, scale and
     * density changes.
     */
    private final class ComposerPanel extends JPanel {
        ComposerPanel() {
            super(new BorderLayout());
            setOpaque(false);
            setBorder(new AbstractBorder() {
                @Override
                public Insets getBorderInsets(Component c, Insets insets) {
                    int inset = getLineWidth(true) + getPadding();
                    insets.set(inset, inset, inset, inset);
                    return insets;
                }
            });
        }

        // The border, wider by the inner focus width while the text has the focus; the focused width is kept free always
        private static int getLineWidth(boolean focused) {
            return UIScale.scale(UIManager.getInt("Component.borderWidth") //$NON-NLS-1$
                + (focused ? UIManager.getInt("Component.innerFocusWidth") : 0)); //$NON-NLS-1$
        }

        private static int getPadding() {
            Insets margin = UIManager.getInsets("Button.toolbar.margin"); //$NON-NLS-1$
            return UIScale.scale(margin == null ? 0 : margin.bottom);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                FlatUIUtils.setRenderingHints(g2);
                float arc = UIScale.scale((float) UIManager.getInt("TextComponent.arc")); //$NON-NLS-1$
                g2.setColor(UIManager.getColor("TextArea.background")); //$NON-NLS-1$
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), arc, arc));
                boolean focused = FlatUIUtils.isPermanentFocusOwner(input);
                g2.setColor(UIManager.getColor(focused ? "Component.focusedBorderColor" : "Component.borderColor")); //$NON-NLS-1$ //$NON-NLS-2$
                FlatUIUtils.paintOutline(g2, 0, 0, getWidth(), getHeight(), getLineWidth(focused), arc);
            } finally {
                g2.dispose();
            }
        }
    }

    /**
     * The send and stop buttons: squares as high as the model button next to them.
     */
    private final class SquareButton extends JButton {
        @Override
        public Dimension getPreferredSize() {
            int height = modelButton.getPreferredSize().height;
            return new Dimension(height, height);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }
    }

    /**
     * The notice text or its gear in a holder whose top space puts the middle of the gear on the middle of the text's first
     * line: the lower one of the two moves down by half the difference. Read when laid out, so it follows theme and
     * density changes.
     */
    @NotNull
    private static JComponent alignFirstLine(@NotNull JComponent component, @NotNull JComponent other, boolean text) {
        JPanel holder = new JPanel(new BorderLayout());
        holder.setOpaque(false);
        holder.add(component, text ? BorderLayout.CENTER : BorderLayout.NORTH);
        holder.setBorder(new AbstractBorder() {
            @Override
            public Insets getBorderInsets(Component c, Insets insets) {
                JComponent textComponent = text ? component : other;
                int line = textComponent.getFontMetrics(textComponent.getFont()).getHeight();
                int gear = (text ? other : component).getPreferredSize().height;
                // The text goes down when the gear is higher than a line, the gear when a line is higher
                int difference = text ? gear - line : line - gear;
                insets.set(Math.max(0, difference / 2), 0, 0, 0);
                return insets;
            }
        });
        return holder;
    }

    @NotNull
    private static Action createAction(@NotNull String name, @Nullable Runnable task) {
        Action action = new AbstractAction(name) {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (task != null) {
                    task.run();
                }
            }
        };
        action.putValue(Action.SHORT_DESCRIPTION, name);
        return action;
    }

    //////////////////////////////////////////////////////////
    // Conversations (EDT)

    private void loadChats() {
        new AbstractJob("Read AI conversations") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                List<AIAgentChat> loaded = AIAgentChatStore.loadAll();
                SwingUtilities.invokeLater(() -> {
                    chats.clear();
                    chats.addAll(loaded);
                    if (chats.isEmpty()) {
                        newChat();
                    } else {
                        showChat(chats.getFirst());
                    }
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    private void newChat() {
        if (runningJob != null) {
            return;
        }
        // An empty conversation is reused instead of piling up empty ones
        AIAgentChat empty = chats.stream().filter(AIAgentChat::isEmpty).findFirst().orElse(null);
        AIAgentChat created = empty != null ? empty : AIAgentChat.create(""); //$NON-NLS-1$
        if (empty == null) {
            chats.addFirst(created);
        }
        String engineId = AIAgentProviders.getChosenEngine();
        List<String> allowed = AIAgentProviders.getAllowedProviders();
        if (engineId == null || !allowed.contains(engineId)) {
            engineId = allowed.isEmpty() ? AIAgentProviders.ANTHROPIC : allowed.getFirst();
        }
        // The last chosen provider while it is set up, else the first one that is (app change #110), else the last chosen one
        if (!readyProviders.contains(engineId)) {
            engineId = AIAgentProviders.PROVIDERS.stream().filter(readyProviders::contains).findFirst().orElse(engineId);
        }
        created.setEngineId(engineId);
        created.setModel(AIAgentProviders.getChosenModel(engineId));
        showChat(created);
        applyActiveEditorContext();
        input.requestFocusInWindow();
    }

    private void deleteChat() {
        if (chat != null) {
            deleteChat(chat);
        }
    }

    /**
     * Deletes a conversation (the current one or one picked in the conversation history) after asking, Cancel being the
     * default; an empty conversation goes without asking. Deleting the current conversation shows the most recent one.
     */
    private void deleteChat(@NotNull AIAgentChat target) {
        if (runningJob != null) {
            return;
        }
        if (!target.isEmpty() && !SwingPlatformUI.confirmChange(this,
            NLS.bind(AiMessages.ai_delete_chat_question, target.getTitle()), AiMessages.ai_delete_chat,
            AiMessages.ai_delete_chat, JOptionPane.QUESTION_MESSAGE)) {
            return;
        }
        chats.remove(target);
        new AbstractJob("Delete AI conversation") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                AIAgentChatStore.delete(target);
                return Status.OK_STATUS;
            }
        }.schedule();
        if (target != chat) {
            return;
        }
        chat = null;
        if (chats.isEmpty()) {
            newChat();
        } else {
            showChat(chats.getFirst());
        }
    }

    private void showChat(@NotNull AIAgentChat selected) {
        chat = selected;
        // The last turn's tokens belong to the conversation that was shown
        turnUsage = null;
        statusLabel.setText(" "); //$NON-NLS-1$
        // The conversations are read after the panel may already be showing (shown in the default layout), when no
        // conversation could tell the provider
        updateSetupNotice();
        refreshConnections();
        transcript.removeAll();
        entryViews.clear();
        for (AIAgentChat.Entry entry : selected.getEntries()) {
            addEntryView(entry);
        }
        if (selected.isEmpty()) {
            transcript.add(createEmptyState());
        }
        transcript.revalidate();
        transcript.repaint();
        updateActions();
        scrollToEnd();
    }

    //////////////////////////////////////////////////////////
    // Provider and model (EDT)

    /**
     * The conversation's provider; Anthropic for a conversation saved without one.
     */
    @NotNull
    private static String getEngineId(@NotNull AIAgentChat current) {
        return current.getEngineId() != null ? current.getEngineId() : AIAgentProviders.ANTHROPIC;
    }

    /**
     * The conversation's model: the provider's default model when the conversation has none yet.
     */
    @Nullable
    private static String getModel(@NotNull AIAgentChat current) {
        return current.getModel() != null ? current.getModel() : AIAgentProviders.getDefaultModel(getEngineId(current));
    }

    /**
     * Reads which providers are set up. Reading a profile resolves its secrets from the secure storage: cheap, but not for
     * every repaint of the provider list, so the set is kept until the settings change.
     */
    private void readReadyProviders() {
        readyProviders.clear();
        refusedProviders.clear();
        for (String engineId : AIAgentProviders.PROVIDERS) {
            String refusal = AIAgentProviders.getPolicyRefusal(engineId);
            if (refusal != null) {
                refusedProviders.put(engineId, refusal);
            } else if (AIAgentProviders.isConfigured(engineId)) {
                readyProviders.add(engineId);
            }
        }
    }

    @NotNull
    private static List<String> getModels(@NotNull String engineId) {
        List<String> models = new ArrayList<>(AIAgentProviders.getSuggestedModels(engineId));
        for (String loaded : CommonUtils.notEmpty(getPreferences().getString(PREF_MODELS_PREFIX + engineId)).split(",")) { //$NON-NLS-1$
            if (!loaded.isBlank() && !models.contains(loaded.trim())) {
                models.add(loaded.trim());
            }
        }
        // A model name entered by hand stays in the list
        String last = AIAgentProviders.getChosenModel(engineId);
        if (last != null && !models.contains(last)) {
            models.add(last);
        }
        return models;
    }

    /**
     * Shows the conversation's provider and model in the provider combo and the model button, and which of the composer's
     * controls can be used: none of them while a turn runs; the model button only when the provider is set up.
     */
    private void updateComposer() {
        AIAgentChat current = chat;
        boolean running = runningJob != null;
        String engineId = current == null ? null : getEngineId(current);
        updating = true;
        try {
            // Through the model: the combo itself ignores a provider that is not in its list, such as the one of a
            // conversation from before the company policy
            providerCombo.getModel().setSelectedItem(engineId);
        } finally {
            updating = false;
        }
        providerCombo.setEnabled(!running);
        boolean ready = engineId != null && readyProviders.contains(engineId);
        String model = current == null ? null : getModel(current);
        // A provider that is not set up has no model to choose; the setup notice above the box says what to do
        String text = !ready ? AiMessages.ai_model_none : model != null ? model : AiMessages.ai_model_choose;
        modelButton.setText(text);
        // The button may cut the name: the tool tip has all of it
        modelButton.setToolTipText(NLS.bind(AiMessages.ai_model_tip, text));
        modelButton.getAccessibleContext().setAccessibleName(NLS.bind(AiMessages.ai_model_tip, text));
        modelButton.setEnabled(ready && !running);
        updateSendButton();
    }

    // Send needs a text and a provider that is set up (Enter in the text still tells why nothing was sent)
    private void updateSendButton() {
        String engineId = chat == null ? null : getEngineId(chat);
        sendButton.setEnabled(runningJob == null && engineId != null && readyProviders.contains(engineId) && !input.getText().isBlank());
    }

    /**
     * The provider combo's choice: the conversation goes to that provider with its last used model, else its default model.
     * Choosing the provider the combo already shows is a choice too: a conversation can show one nobody chose.
     */
    private void providerChosen(@NotNull String engineId) {
        AIAgentChat current = chat;
        if (current == null || runningJob != null) {
            return;
        }
        if (engineId.equals(getEngineId(current))) {
            AIAgentProviders.saveChoice(engineId, getModel(current));
            return;
        }
        current.setEngineId(engineId);
        String last = AIAgentProviders.getChosenModel(engineId);
        current.setModel(last != null ? last : AIAgentProviders.getDefaultModel(engineId));
        contextChanged();
        AIAgentProviders.saveChoice(engineId, current.getModel());
        updateComposer();
        updateSetupNotice();
    }

    /**
     * The model list of the model button: the chosen provider's models (the known names, the ones Test loaded, the last
     * used one), the current one marked, "Enter Model Name" at the end, and a filter field above a long list. It opens
     * above the button (the button is at the bottom of the tool window). Enter or a click picks, Escape closes.
     */
    private void showModels() {
        AIAgentChat current = chat;
        if (current == null || runningJob != null || !modelButton.isEnabled()) {
            return;
        }
        String engineId = getEngineId(current);
        String currentModel = getModel(current);
        List<String> models = getModels(engineId);
        if (currentModel != null && !models.contains(currentModel)) {
            models.addFirst(currentModel);
        }
        boolean filtered = models.size() > MODEL_FILTER_THRESHOLD;
        JPopupMenu popup = new JPopupMenu();
        JTextField filter = new JTextField();
        filter.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, AiMessages.ai_model_filter);
        filter.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
        DefaultListModel<Object> model = new DefaultListModel<>();
        JList<Object> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(l, value, index, isSelected, cellHasFocus);
                boolean marked = value instanceof String name && name.equals(currentModel);
                // The current model as in the conversation history: bold with a check mark
                setText(value == PickerAction.ENTER_MODEL ? AiMessages.ai_model_enter : String.valueOf(value));
                setIcon(marked ? UiIcons.get("check") : null); //$NON-NLS-1$
                setFont(l.getFont().deriveFont(marked ? Font.BOLD : Font.PLAIN));
                return this;
            }
        });
        // The filter keeps the focus when there is one, else the list
        list.setFocusable(!filtered);
        JComponent keys = filtered ? filter : list;
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        JPanel panel = new JPanel(new BorderLayout(0, UIScale.scale(4)));
        panel.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(4), UIScale.scale(4), UIScale.scale(4)));
        if (filtered) {
            panel.add(filter, BorderLayout.NORTH);
        }
        panel.add(scroll, BorderLayout.CENTER);
        popup.add(panel);

        Runnable refill = () -> {
            String text = filter.getText().strip().toLowerCase(Locale.ROOT);
            model.clear();
            for (String name : models) {
                if (text.isEmpty() || name.toLowerCase(Locale.ROOT).contains(text)) {
                    model.addElement(name);
                }
            }
            model.addElement(PickerAction.ENTER_MODEL);
            list.setSelectedIndex(Math.max(0, model.indexOf(currentModel)));
            list.ensureIndexIsVisible(list.getSelectedIndex());
            list.setVisibleRowCount(Math.min(MODEL_FILTER_THRESHOLD, model.size()));
            scroll.setPreferredSize(null);
            Dimension size = scroll.getPreferredSize();
            scroll.setPreferredSize(new Dimension(Math.max(size.width, Math.max(modelButton.getWidth(), UIScale.scale(200))), size.height));
            if (popup.isVisible()) {
                popup.pack();
            }
            panel.revalidate();
            panel.repaint();
        };
        Runnable pick = () -> {
            Object selected = list.getSelectedValue();
            popup.setVisible(false);
            modelButton.requestFocusInWindow();
            if (selected == PickerAction.ENTER_MODEL) {
                enterModel();
            } else if (selected instanceof String name) {
                modelChosen(name);
            }
        };
        refill.run();
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refill.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refill.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refill.run();
            }
        });
        if (filtered) {
            // The filter keeps the focus: the keys move in the list (bound on the field, before the popup's own menu keys)
            bindKey(filter, KeyEvent.VK_DOWN, 0, () -> moveSelection(list, 1));
            bindKey(filter, KeyEvent.VK_UP, 0, () -> moveSelection(list, -1));
        }
        bindKey(keys, KeyEvent.VK_ENTER, 0, pick);
        bindKey(keys, KeyEvent.VK_ESCAPE, 0, () -> {
            popup.setVisible(false);
            modelButton.requestFocusInWindow();
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                Rectangle bounds = index < 0 ? null : list.getCellBounds(index, index);
                if (bounds != null && bounds.contains(e.getPoint()) && SwingUtilities.isLeftMouseButton(e)) {
                    list.setSelectedIndex(index);
                    pick.run();
                }
            }
        });
        popup.show(modelButton, 0, -popup.getPreferredSize().height - UIScale.scale(2));
        SwingUtilities.invokeLater(keys::requestFocusInWindow);
    }

    private void modelChosen(@NotNull String name) {
        AIAgentChat current = chat;
        if (current == null || runningJob != null) {
            return;
        }
        current.setModel(name);
        contextChanged();
        AIAgentProviders.saveChoice(getEngineId(current), name);
        updateComposer();
        updateSetupNotice();
    }

    /**
     * "Enter Model Name": a model name of the conversation's provider that the list does not know (as the editable model
     * combo allowed before).
     */
    private void enterModel() {
        AIAgentChat current = chat;
        if (current == null || runningJob != null) {
            return;
        }
        JTextField name = new JTextField(CommonUtils.notEmpty(getModel(current)), 24);
        JPanel panel = new JPanel(new BorderLayout(UIScale.scale(8), 0));
        panel.add(new JLabel(AiMessages.ai_model_name), BorderLayout.WEST);
        panel.add(name, BorderLayout.CENTER);
        name.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && name.isShowing()) {
                name.selectAll();
                name.requestFocusInWindow();
            }
        });
        if (JOptionPane.showConfirmDialog(this, panel, AiMessages.ai_model_enter_title, JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION || CommonUtils.isEmptyTrimmed(name.getText())) {
            return;
        }
        modelChosen(name.getText().trim());
    }

    /**
     * A provider was set up or removed, or Test loaded its models. An empty conversation on a provider that is not set up
     * goes to the provider that has just been set up, or to the only one that is: setting up a provider is then enough to
     * start (before, the conversation stayed on the first provider and the setup notice stayed). A conversation with
     * messages keeps its provider. The move counts as the user's choice only when it replaces none: a provider that was
     * chosen and then removed stays the choice, so {@code @ai} stops instead of going to another one.
     */
    private void settingsChanged() {
        Set<String> before = new HashSet<>(readyProviders);
        readReadyProviders();
        AIAgentChat current = chat;
        if (current != null && current.isEmpty() && runningJob == null && !readyProviders.contains(getEngineId(current))) {
            List<String> ready = AIAgentProviders.PROVIDERS.stream().filter(readyProviders::contains).toList();
            List<String> added = ready.stream().filter(engineId -> !before.contains(engineId)).toList();
            String target = added.size() == 1 ? added.getFirst() : ready.size() == 1 ? ready.getFirst() : null;
            if (target != null) {
                current.setEngineId(target);
                current.setModel(AIAgentProviders.getDefaultModel(target));
                contextChanged();
                String chosen = AIAgentProviders.getChosenEngine();
                if (chosen == null || AIAgentProviders.getProfile(chosen) == null) {
                    AIAgentProviders.saveChoice(target, current.getModel());
                }
            }
        }
        updateComposer();
        updateSetupNotice();
    }

    /**
     * Provider combo items: the provider's name, with "(setup required)" in the warning color for one that is not set up
     * (it can be chosen: the setup notice then shows).
     */
    private final class ProviderRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof String engineId) {
                String label = AIAgentProviders.getLabel(engineId);
                // One the company policy does not allow can't be set up; the notice above the box says so
                boolean ready = readyProviders.contains(engineId) || index < 0 && refusedProviders.containsKey(engineId);
                setText(ready ? label : NLS.bind(AiMessages.ai_provider_setup, label));
                if (!ready && !isSelected && index >= 0) {
                    setForeground(UIManager.getColor("Chromite.status.warningForeground")); //$NON-NLS-1$
                }
            }
            return this;
        }
    }

    private void refreshConnections() {
        AIAgentChat current = chat;
        updating = true;
        try {
            DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<>();
            model.addElement(AiMessages.ai_no_connection);
            DBPDataSourceContainer selected = null;
            for (DBPDataSourceContainer container : QueryLibraryEditor.getConnections()) {
                model.addElement(container);
                if (current != null && container.getId().equals(current.getConnectionId())) {
                    selected = container;
                }
            }
            model.setSelectedItem(selected != null ? selected : AiMessages.ai_no_connection);
            connectionCombo.setModel(model);
            databaseCombo.setModel(new DefaultComboBoxModel<>());
            databaseCombo.setSelectedItem(current == null ? null : current.getDatabase());
        } finally {
            updating = false;
        }
        if (connectionCombo.getSelectedItem() instanceof DBPDataSourceContainer container) {
            loadDatabases(container, current == null ? null : current.getDatabase());
        }
    }

    /**
     * New conversations start with the active query window's connection and current database.
     */
    private void applyActiveEditorContext() {
        SqlEditorPanel editor = host.getActiveEditor();
        DBPDataSourceContainer container = editor == null ? null : editor.getDataSourceContainer();
        if (container == null || chat == null) {
            return;
        }
        updating = true;
        try {
            connectionCombo.setSelectedItem(container);
        } finally {
            updating = false;
        }
        connectionChanged(getCurrentDatabase(editor));
    }

    /**
     * The default catalog or schema of the connection's default (main) execution context: the database of the query
     * windows that share it, and the one a window's own session starts with.
     */
    @Nullable
    static String getCurrentDatabase(@NotNull DBPDataSourceContainer container) {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null || !container.isConnected()) {
            return null;
        }
        return getDefaultObjectName(DBUtils.getDefaultContext(dataSource.getDefaultInstance(), false));
    }

    /**
     * The default catalog or schema of the query window's own execution context (its own session, or the main context it
     * shares); the connection's main context when the window has not used the connection yet.
     */
    @Nullable
    private static String getCurrentDatabase(@NotNull SqlEditorPanel editor) {
        DBCExecutionContext context = editor.getExecutionContext();
        if (context != null) {
            return getDefaultObjectName(context);
        }
        DBPDataSourceContainer container = editor.getDataSourceContainer();
        return container == null ? null : getCurrentDatabase(container);
    }

    @Nullable
    private static String getDefaultObjectName(@Nullable DBCExecutionContext context) {
        DBCExecutionContextDefaults<?, ?> defaults = context == null ? null : context.getContextDefaults();
        if (defaults == null) {
            return null;
        }
        if (defaults.getDefaultCatalog() != null) {
            return defaults.getDefaultCatalog().getName();
        }
        return defaults.getDefaultSchema() != null ? defaults.getDefaultSchema().getName() : null;
    }

    private void connectionChanged(@Nullable String database) {
        if (chat == null) {
            return;
        }
        updating = true;
        try {
            databaseCombo.setModel(new DefaultComboBoxModel<>());
            databaseCombo.setSelectedItem(database);
        } finally {
            updating = false;
        }
        contextChanged();
        if (connectionCombo.getSelectedItem() instanceof DBPDataSourceContainer container) {
            loadDatabases(container, database);
        }
    }

    /**
     * Fills the database list of a connected connection in a job (the names of its catalogs, else schemas).
     */
    private void loadDatabases(@NotNull DBPDataSourceContainer container, @Nullable String selected) {
        if (!container.isConnected()) {
            return;
        }
        new AbstractJob("Read databases for the AI assistant") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                List<String> names = new ArrayList<>();
                try {
                    DBPDataSource dataSource = container.getDataSource();
                    if (dataSource instanceof DBSObjectContainer objectContainer) {
                        for (DBSObject child : objectContainer.getChildren(monitor)) {
                            if (child instanceof DBSCatalog || child instanceof DBSSchema) {
                                names.add(child.getName());
                            }
                        }
                    }
                } catch (Exception e) {
                    log.debug("Can't read the databases of " + container.getName(), e);
                }
                SwingUtilities.invokeLater(() -> {
                    if (connectionCombo.getSelectedItem() != container) {
                        return;
                    }
                    updating = true;
                    try {
                        Object current = databaseCombo.getEditor().getItem();
                        databaseCombo.setModel(new DefaultComboBoxModel<>(names.toArray(String[]::new)));
                        // Nothing chosen yet: the database of the connection's main context
                        Object shown = selected != null ? selected : CommonUtils.isEmpty(CommonUtils.toString(current, null))
                            ? getCurrentDatabase(container) : current;
                        databaseCombo.setSelectedItem(shown);
                        if (chat != null && chat.getDatabase() == null && shown != null && runningJob == null) {
                            contextChanged();
                        }
                    } finally {
                        updating = false;
                    }
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    /**
     * Copies the connection pickers into the conversation and fixes its provider and model (the default model when it has
     * none yet). It also runs when the panel fills the pickers by itself, so it does not remember the provider as the user's
     * choice: showing an old conversation must not change where new requests go.
     */
    private void contextChanged() {
        AIAgentChat current = chat;
        if (current == null || runningJob != null) {
            return;
        }
        String engineId = getEngineId(current);
        String model = CommonUtils.nullIfEmpty(getModel(current));
        current.setEngineId(engineId);
        current.setModel(model == null ? null : model.trim());
        current.setConnectionId(connectionCombo.getSelectedItem() instanceof DBPDataSourceContainer c ? c.getId() : null);
        current.setDatabase(CommonUtils.nullIfEmpty(CommonUtils.toString(databaseCombo.getEditor().getItem(), "").trim())); //$NON-NLS-1$
    }

    private void updateSetupNotice() {
        AIAgentChat current = chat;
        String engineId = current == null ? null : getEngineId(current);
        boolean ready = engineId != null && readyProviders.contains(engineId);
        if (engineId != null && !ready) {
            setupNoticeText.setText(getSetupNotice(engineId));
        }
        setupNotice.setVisible(engineId != null && !ready);
        String model = current == null ? null : getModel(current);
        toolsOffNotice.setVisible(engineId != null && AIAgentToolSets.isToolsOff(engineId,
            CommonUtils.isEmptyTrimmed(model) ? AIAgentProviders.getDefaultModel(engineId) : model));
    }

    /**
     * Why nothing can be sent to a provider that is not ready: the company policy, or that it has to be set up.
     */
    @NotNull
    private String getSetupNotice(@NotNull String engineId) {
        return refusedProviders.getOrDefault(engineId, AiMessages.ai_setup_notice);
    }

    //////////////////////////////////////////////////////////
    // Sending (EDT) and the running turn

    private void sendInput() {
        String text = input.getText().strip();
        if (text.isEmpty() || runningJob != null) {
            return;
        }
        if (send(text, null)) {
            input.setText(""); //$NON-NLS-1$
        }
    }

    /**
     * Starts a turn with the prompt.
     *
     * @param label short text shown in the conversation instead of the prompt (playbooks), or null
     * @return false if nothing was sent (running, not configured)
     */
    private boolean send(@NotNull String prompt, @Nullable String label) {
        AIAgentChat current = chat;
        if (current == null || runningJob != null) {
            return false;
        }
        contextChanged();
        String engineId = current.getEngineId();
        if (engineId == null || !AIAgentProviders.isConfigured(engineId)) {
            updateSetupNotice();
            JOptionPane.showMessageDialog(this, engineId == null ? AiMessages.ai_setup_notice : getSetupNotice(engineId),
                AiMessages.ai_title, JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        if (engineId.equals(AIAgentProviders.COPILOT) && !CopilotSetup.ensureRuntime(this)) {
            return false;
        }
        AIAgentProviders.saveChoice(engineId, current.getModel());
        if (current.getTitle().isEmpty()) {
            String title = (label != null ? label : prompt).replaceAll("\\s+", " ").strip(); //$NON-NLS-1$ //$NON-NLS-2$
            current.setTitle(title.length() > TITLE_CHARS ? title.substring(0, AITextUtils.characterEnd(title, TITLE_CHARS)) + "..." : title); //$NON-NLS-1$
        }
        if (current.isEmpty()) {
            transcript.removeAll();
        }
        addEntryView(current.addUser(prompt, label));
        // The most recent conversation first
        chats.remove(current);
        chats.addFirst(current);
        turnUsage = null;

        AiAssistantPanel panel = this;
        AIAgentChatRunner.Listener listener = new AIAgentChatRunner.Listener() {
            @Override
            public void entryAdded(@NotNull AIAgentChat.Entry entry) {
                SwingUtilities.invokeLater(() -> {
                    panel.addEntryView(entry);
                    if (entry.getKind() == AIAgentChat.Kind.TOOL) {
                        statusLabel.setText(NLS.bind(AiMessages.ai_status_tool, AiToolCard.getToolId(entry)));
                    }
                });
            }

            @Override
            public void textAppended(@NotNull AIAgentChat.Entry entry, @NotNull String delta) {
                SwingUtilities.invokeLater(() -> {
                    pendingRender.add(entry);
                    if (!renderTimer.isRunning()) {
                        renderTimer.start();
                    }
                });
            }

            @Override
            public void entryUpdated(@NotNull AIAgentChat.Entry entry) {
                SwingUtilities.invokeLater(() -> {
                    if (entryViews.get(entry.getId()) instanceof AiToolCard card) {
                        card.update();
                    }
                    statusLabel.setText(AiMessages.ai_status_thinking);
                });
            }

            @Override
            public void toolProgress(@NotNull AIAgentChat.Entry entry) {
                SwingUtilities.invokeLater(() -> {
                    if (entry.isRunning() && entryViews.get(entry.getId()) instanceof AiToolCard card) {
                        card.update();
                    }
                });
            }

            @Override
            public void toolsOff() {
                SwingUtilities.invokeLater(panel::updateSetupNotice);
            }

            @Override
            public void usage(@NotNull AIUsage usage) {
                // Before turnFinished, which the job posts after the runner returns
                SwingUtilities.invokeLater(() -> turnUsage = usage);
            }
        };
        AbstractJob job = new AbstractJob("AI assistant") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                AIAgentChatRunner.run(monitor, current, listener);
                SwingUtilities.invokeLater(() -> turnFinished(this));
                return Status.OK_STATUS;
            }
        };
        job.setUser(false);
        job.setCancelErrorHandler(e -> SwingUtilities.invokeLater(() -> {
            if (runningJob == job) {
                String failure = NLS.bind(CoreMessages.progress_cancel_failed, ErrorText.describeLine(e));
                statusLabel.setText(failure);
                statusLabel.setToolTipText(failure);
            }
        }));
        runningJob = job;
        statusLabel.setText(AiMessages.ai_status_thinking);
        updateActions();
        job.schedule();
        return true;
    }

    private void turnFinished(@NotNull AbstractJob job) {
        if (runningJob != job) {
            return;
        }
        boolean canceled = job.isCanceled();
        runningJob = null;
        renderPending();
        statusLabel.setToolTipText(null);
        statusLabel.setText(canceled ? AiMessages.ai_status_stopped : turnUsage != null ? describeUsage(turnUsage) : " "); //$NON-NLS-1$
        // Tool calls still shown as running were canceled with the turn
        for (JComponent view : entryViews.values()) {
            if (view instanceof AiToolCard card) {
                card.update();
            }
        }
        updateActions();
        if (databaseCombo.getItemCount() == 0 && connectionCombo.getSelectedItem() instanceof DBPDataSourceContainer container) {
            loadDatabases(container, chat == null ? null : chat.getDatabase());
        }
    }

    /**
     * The tokens of a turn as the provider counted them (every request of the turn sends the conversation again, so the
     * input is the sum over the requests).
     */
    @NotNull
    private static String describeUsage(@NotNull AIUsage usage) {
        NumberFormat format = NumberFormat.getIntegerInstance();
        String input = format.format(usage.totalInputTokens());
        String output = format.format(usage.totalOutputTokens());
        return usage.cachedTokens() > 0
            ? NLS.bind(AiMessages.ai_status_usage_cached, new Object[]{input, output, format.format(usage.cachedTokens())})
            : NLS.bind(AiMessages.ai_status_usage, input, output);
    }

    private void stop() {
        AbstractJob job = runningJob;
        if (job != null) {
            job.cancelByUser();
            statusLabel.setText(AiMessages.ai_status_stopping);
            statusLabel.setToolTipText(null);
        }
    }

    private void updateActions() {
        boolean running = runningJob != null;
        sendButton.setVisible(!running);
        stopButton.setVisible(running);
        updateComposer();
        connectionCombo.setEnabled(!running);
        databaseCombo.setEnabled(!running);
        newChatAction.setEnabled(!running);
        deleteChatAction.setEnabled(!running && chat != null);
        historyAction.setEnabled(!running);
        playbooksAction.setEnabled(!running);
    }

    //////////////////////////////////////////////////////////
    // Conversation history (EDT)

    /**
     * The conversation history: a popup list under the button, most recent first, with a filter field. Enter or a click
     * switches to the conversation; Delete or the row's × deletes it (asking first) and opens the list again.
     *
     * @param filterText the filter to start with (the list opens again after a delete)
     */
    private void showHistory(@NotNull JComponent anchor, @NotNull String filterText) {
        if (runningJob != null) {
            return;
        }
        Map<String, String> connectionNames = new HashMap<>();
        for (DBPDataSourceContainer container : QueryLibraryEditor.getConnections()) {
            connectionNames.put(container.getId(), container.getName());
        }
        JPopupMenu popup = new JPopupMenu();
        JTextField filter = new JTextField(filterText);
        filter.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, AiMessages.ai_history_filter);
        filter.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
        DefaultListModel<AIAgentChat> model = new DefaultListModel<>();
        JList<AIAgentChat> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new HistoryRenderer(connectionNames));
        list.setFocusable(false);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        JLabel emptyLabel = new JLabel();
        emptyLabel.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(8), UIScale.scale(8), UIScale.scale(8), UIScale.scale(8)));
        emptyLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$

        JPanel panel = new JPanel(new BorderLayout(0, UIScale.scale(4)));
        panel.setBorder(BorderFactory.createEmptyBorder(UIScale.scale(4), UIScale.scale(4), UIScale.scale(4), UIScale.scale(4)));
        panel.add(filter, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        popup.add(panel);

        Runnable refill = () -> {
            String text = filter.getText().strip().toLowerCase(Locale.ROOT);
            model.clear();
            for (AIAgentChat c : chats) {
                if (!c.isEmpty() && (text.isEmpty() || describeForFilter(c, connectionNames).contains(text))) {
                    model.addElement(c);
                }
            }
            int current = chat == null ? -1 : model.indexOf(chat);
            list.setSelectedIndex(model.isEmpty() ? -1 : Math.max(0, current));
            list.setVisibleRowCount(Math.max(1, Math.min(8, model.size())));
            boolean empty = model.isEmpty();
            emptyLabel.setText(chats.stream().anyMatch(c -> !c.isEmpty()) ? AiMessages.ai_history_no_match : AiMessages.ai_history_empty);
            panel.remove(empty ? scroll : emptyLabel);
            panel.add(empty ? emptyLabel : scroll, BorderLayout.CENTER);
            scroll.setPreferredSize(null);
            Dimension size = scroll.getPreferredSize();
            scroll.setPreferredSize(new Dimension(Math.max(size.width, UIScale.scale(320)), size.height));
            if (popup.isVisible()) {
                popup.pack();
            }
            panel.revalidate();
            panel.repaint();
        };
        Runnable open = () -> {
            AIAgentChat selected = list.getSelectedValue();
            popup.setVisible(false);
            if (selected != null && selected != chat && runningJob == null) {
                showChat(selected);
            }
        };
        Runnable delete = () -> {
            AIAgentChat selected = list.getSelectedValue();
            if (selected == null) {
                return;
            }
            String text = filter.getText();
            popup.setVisible(false);
            // Open again after the question, deleted or not, to go on in the list
            deleteChat(selected);
            showHistory(anchor, text);
        };
        refill.run();
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refill.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refill.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refill.run();
            }
        });
        // The filter keeps the focus: the keys move in the list (bound on the field, before the popup's own menu keys)
        bindKey(filter, KeyEvent.VK_DOWN, 0, () -> moveSelection(list, 1));
        bindKey(filter, KeyEvent.VK_UP, 0, () -> moveSelection(list, -1));
        bindKey(filter, KeyEvent.VK_ENTER, 0, open);
        bindKey(filter, KeyEvent.VK_ESCAPE, 0, () -> popup.setVisible(false));
        bindKey(filter, KeyEvent.VK_DELETE, InputEvent.SHIFT_DOWN_MASK, delete);
        bindKey(filter, KeyEvent.VK_DELETE, 0, () -> {
            // Delete edits the filter while it has text; on an empty filter it deletes the selected conversation
            if (filter.getText().isEmpty()) {
                delete.run();
            } else {
                int caret = filter.getCaretPosition();
                if (filter.getSelectionStart() != filter.getSelectionEnd()) {
                    filter.replaceSelection(""); //$NON-NLS-1$
                } else if (caret < filter.getText().length()) {
                    filter.select(caret, caret + 1);
                    filter.replaceSelection(""); //$NON-NLS-1$
                }
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                Rectangle bounds = index < 0 ? null : list.getCellBounds(index, index);
                if (bounds == null || !bounds.contains(e.getPoint()) || !SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                list.setSelectedIndex(index);
                if (e.getX() >= bounds.x + bounds.width - HistoryRenderer.getDeleteWidth()) {
                    delete.run();
                } else {
                    open.run();
                }
            }
        });
        popup.show(anchor, 0, anchor.getHeight());
        // Later: when the list opens again after the delete question, the closed dialog gives the focus back first
        SwingUtilities.invokeLater(filter::requestFocusInWindow);
    }

    @NotNull
    private static String describeForFilter(@NotNull AIAgentChat c, @NotNull Map<String, String> connectionNames) {
        String connection = c.getConnectionId() == null ? "" : CommonUtils.notEmpty(connectionNames.get(c.getConnectionId())); //$NON-NLS-1$
        return (c.getTitle() + " " + connection).toLowerCase(Locale.ROOT); //$NON-NLS-1$
    }

    private static void moveSelection(@NotNull JList<?> list, int step) {
        int size = list.getModel().getSize();
        if (size == 0) {
            return;
        }
        int index = Math.max(0, Math.min(size - 1, list.getSelectedIndex() + step));
        list.setSelectedIndex(index);
        list.ensureIndexIsVisible(index);
    }

    private static void bindKey(@NotNull JComponent component, int keyCode, int modifiers, @NotNull Runnable task) {
        String name = "chromite.ai.history." + keyCode + "." + modifiers; //$NON-NLS-1$ //$NON-NLS-2$
        component.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(keyCode, modifiers), name);
        component.getActionMap().put(name, createAction(name, task));
    }

    /**
     * A history row: the title (bold with a check mark for the current conversation), the last time and the connection
     * below it, and × at the right end.
     */
    private final class HistoryRenderer extends JPanel implements ListCellRenderer<AIAgentChat> {
        private final Map<String, String> connectionNames;
        private final JLabel title = new JLabel();
        private final JLabel details = new JLabel();
        private final JLabel deleteLabel = new JLabel(UiIcons.get("close")); //$NON-NLS-1$
        private final DateFormat timeFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        // The list and the row this renderer paints the selection for, -1 for a row that is not selected
        @Nullable
        private JList<?> selectionList;
        private int selectionRow = -1;

        HistoryRenderer(@NotNull Map<String, String> connectionNames) {
            super(new BorderLayout(UIScale.scale(6), 0));
            setOpaque(false);
            this.connectionNames = connectionNames;
            JPanel text = new JPanel(new GridLayout(2, 1));
            text.setOpaque(false);
            text.add(title);
            text.add(details);
            details.putClientProperty(FlatClientProperties.STYLE_CLASS, "small"); //$NON-NLS-1$
            deleteLabel.setToolTipText(AiMessages.ai_history_delete_tip);
            add(text, BorderLayout.CENTER);
            add(deleteLabel, BorderLayout.EAST);
            setBorder(BorderFactory.createEmptyBorder(UIScale.scale(3), UIScale.scale(6), UIScale.scale(3), UIScale.scale(6)));
        }

        // The theme's list selection (List.selectionArc, List.selectionInsets), as the model list has it: the list paints it
        // itself only for its default renderers
        @Override
        protected void paintComponent(Graphics g) {
            if (selectionList != null && selectionRow >= 0) {
                g.setColor(selectionList.getSelectionBackground());
                FlatListUI.paintCellSelection(selectionList, g, selectionRow, 0, 0, getWidth(), getHeight());
            }
            super.paintComponent(g);
        }

        // The × area at the right end of a row
        static int getDeleteWidth() {
            return UIScale.scale(UiIcons.SIZE + 12);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends AIAgentChat> list, AIAgentChat value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            boolean current = value == chat;
            title.setText(value.getTitle().isEmpty() ? AiMessages.ai_chat_untitled : value.getTitle());
            title.setIcon(current ? UiIcons.get("check") : null); //$NON-NLS-1$
            title.setFont(list.getFont().deriveFont(current ? Font.BOLD : Font.PLAIN));
            String connection = value.getConnectionId() == null ? null : connectionNames.get(value.getConnectionId());
            String time = timeFormat.format(new Date(value.getUpdated()));
            details.setText(connection == null ? time : time + "  ·  " + connection); //$NON-NLS-1$
            Color foreground = isSelected ? list.getSelectionForeground() : list.getForeground();
            selectionList = list;
            selectionRow = isSelected ? index : -1;
            title.setForeground(foreground);
            details.setForeground(isSelected ? foreground : UIManager.getColor("Chromite.secondaryForeground")); //$NON-NLS-1$
            deleteLabel.setVisible(isSelected);
            return this;
        }
    }

    //////////////////////////////////////////////////////////
    // Transcript (EDT)

    private void addEntryView(@NotNull AIAgentChat.Entry entry) {
        JComponent view = switch (entry.getKind()) {
            case USER -> createUserView(entry);
            case ASSISTANT -> {
                AiMarkdownView markdown = new AiMarkdownView(this::openInEditor);
                markdown.setMarkdown(entry.getText());
                yield markdown;
            }
            case TOOL -> new AiToolCard(entry, host::openUndoScript);
            case ERROR -> createErrorView(entry);
        };
        view.setAlignmentX(LEFT_ALIGNMENT);
        entryViews.put(entry.getId(), view);
        if (transcript.getComponentCount() > 0) {
            transcript.add(Box.createVerticalStrut(UIScale.scale(6)));
        }
        transcript.add(view);
        transcript.revalidate();
        transcript.repaint();
        scrollToEnd();
    }

    private void renderPending() {
        if (pendingRender.isEmpty()) {
            return;
        }
        for (AIAgentChat.Entry entry : pendingRender) {
            if (entryViews.get(entry.getId()) instanceof AiMarkdownView markdown) {
                markdown.setMarkdown(entry.getText());
            }
        }
        pendingRender.clear();
        scrollToEnd();
    }

    @NotNull
    private JComponent createUserView(@NotNull AIAgentChat.Entry entry) {
        JComponent text;
        if (entry.getLabel() != null) {
            // A playbook: the label; the full prompt is in the tool tip
            JLabel label = new JLabel(entry.getLabel());
            label.setToolTipText(UiHtml.own("<html><pre>" + CommonUtils.escapeHtml(entry.getText()) + "</pre></html>")); //$NON-NLS-1$ //$NON-NLS-2$
            text = label;
        } else {
            // The prompt may hold SQL in a code block ("Ask Chromite Agent"): shown like the answers, with Copy and Open in Query Window
            AiMarkdownView markdown = new AiMarkdownView(this::openInEditor);
            markdown.setMarkdown(entry.getText());
            text = markdown;
        }
        JPanel bubble = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        bubble.putClientProperty(FlatClientProperties.STYLE,
            "background: $Chromite.island.tabSelectedBackground; border: 6,8,6,8,$Chromite.island.tabSelectedBackground,1,8"); //$NON-NLS-1$
        bubble.add(text, BorderLayout.CENTER);
        return bubble;
    }

    @NotNull
    private static JComponent createErrorView(@NotNull AIAgentChat.Entry entry) {
        JTextArea text = new JTextArea(entry.getText());
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setOpaque(false);
        text.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$
        text.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        return text;
    }

    @NotNull
    private JComponent createEmptyState() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        JTextArea hint = new JTextArea(AiMessages.ai_empty_hint);
        hint.setEditable(false);
        hint.setLineWrap(true);
        hint.setWrapStyleWord(true);
        hint.setOpaque(false);
        hint.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        hint.setAlignmentX(LEFT_ALIGNMENT);
        panel.add(hint);
        panel.add(Box.createVerticalStrut(UIScale.scale(8)));
        for (Playbook playbook : getPlaybooks()) {
            JButton button = new JButton(playbook.label());
            button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_BORDERLESS);
            button.setHorizontalAlignment(SwingConstants.LEFT);
            button.setAlignmentX(LEFT_ALIGNMENT);
            button.addActionListener(e -> runPlaybook(playbook));
            panel.add(button);
        }
        panel.setAlignmentX(LEFT_ALIGNMENT);
        return panel;
    }

    private void scrollToEnd() {
        SwingUtilities.invokeLater(() -> {
            transcript.revalidate();
            JScrollBar bar = transcriptScroll.getVerticalScrollBar();
            bar.setValue(bar.getMaximum());
        });
    }

    private void openInEditor(@NotNull String sql) {
        DBPDataSourceContainer container = connectionCombo.getSelectedItem() instanceof DBPDataSourceContainer c ? c : null;
        host.openSqlEditor(container, sql, null);
    }

    /**
     * The {@code openInEditor} agent tool ({@code AIEditorBridge}, called on the EDT): a new query window with the text.
     */
    void openInEditor(@Nullable DBPDataSourceContainer connection, @NotNull String sql, @Nullable String title) {
        host.openSqlEditor(connection, sql, title);
    }

    //////////////////////////////////////////////////////////
    // Playbooks and the editor's "Ask Chromite Agent"

    @NotNull
    private static List<Playbook> getPlaybooks() {
        return List.of(
            new Playbook("tune-slow-query", AiMessages.ai_playbook_tune, true), //$NON-NLS-1$
            new Playbook("database-health", AiMessages.ai_playbook_health, false), //$NON-NLS-1$
            new Playbook("performance-check", AiMessages.ai_playbook_performance, false), //$NON-NLS-1$
            new Playbook("slow-query-root-cause", AiMessages.ai_playbook_why_slow, true), //$NON-NLS-1$
            new Playbook("library-monitoring", AiMessages.ai_playbook_system_check, false), //$NON-NLS-1$
            new Playbook("blocking-root-cause", AiMessages.ai_playbook_blocking, false), //$NON-NLS-1$
            new Playbook("routine-review", AiMessages.ai_playbook_routine, false)); //$NON-NLS-1$
    }

    private void showPlaybooks(@NotNull JComponent anchor) {
        JPopupMenu menu = new JPopupMenu();
        for (Playbook playbook : getPlaybooks()) {
            JMenuItem item = new JMenuItem(playbook.label());
            item.addActionListener(e -> runPlaybook(playbook));
            menu.add(item);
        }
        menu.show(anchor, 0, anchor.getHeight());
    }

    private void runPlaybook(@NotNull Playbook playbook) {
        if (runningJob != null || chat == null) {
            return;
        }
        if (!(connectionCombo.getSelectedItem() instanceof DBPDataSourceContainer container)) {
            JOptionPane.showMessageDialog(this, AiMessages.ai_playbook_no_connection, playbook.label(), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Map<String, String> values = new HashMap<>();
        values.put("connection", container.getName()); //$NON-NLS-1$
        if (playbook.needsSql()) {
            String sql = getActiveStatement();
            if (sql == null) {
                JOptionPane.showMessageDialog(this, AiMessages.ai_playbook_no_sql, playbook.label(), JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            values.put("sql", sql); //$NON-NLS-1$
        }
        if (playbook.name().equals("library-monitoring")) { //$NON-NLS-1$
            String folder = (String) JOptionPane.showInputDialog(this, AiMessages.ai_playbook_folder, playbook.label(),
                JOptionPane.QUESTION_MESSAGE, null, null, "Monitoring"); //$NON-NLS-1$
            if (folder == null) {
                return;
            }
            values.put("folder", folder.strip()); //$NON-NLS-1$
        } else if (playbook.name().equals("routine-review")) { //$NON-NLS-1$
            String object = JOptionPane.showInputDialog(this, AiMessages.ai_playbook_object, playbook.label(), JOptionPane.QUESTION_MESSAGE);
            if (CommonUtils.isEmptyTrimmed(object)) {
                return;
            }
            values.put("object", object.strip()); //$NON-NLS-1$
        }
        String text;
        try {
            text = AIAgentPlaybooks.getText(playbook.name());
        } catch (IOException e) {
            ErrorDialog.show(this, playbook.label(), null, e);
            return;
        }
        for (Map.Entry<String, String> value : values.entrySet()) {
            text = text.replace("{" + value.getKey() + "}", value.getValue()); //$NON-NLS-1$ //$NON-NLS-2$
        }
        String label = playbook.label() + (values.containsKey("object") ? ": " + values.get("object") : ""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        send(text, label);
    }

    @Nullable
    private String getActiveStatement() {
        SqlEditorPanel editor = host.getActiveEditor();
        return editor == null ? null : getStatement(editor);
    }

    /**
     * The selected text of a query window, else the statement at the caret (the parser of the connection's dialect, as
     * code completion finds it), else the whole text.
     */
    @Nullable
    static String getStatement(@NotNull SqlEditorPanel editor) {
        SqlEditorPanel.SqlTextArea textArea = editor.getTextArea();
        String selected = textArea.getSelectedText();
        if (!CommonUtils.isEmptyTrimmed(selected)) {
            return selected.strip();
        }
        String text = textArea.getText();
        if (CommonUtils.isEmptyTrimmed(text)) {
            return null;
        }
        SQLScriptElement element = findStatementAtCaret(editor);
        return element != null ? element.getText().strip() : text.strip();
    }

    /**
     * The statement at the caret of a query window as the parser of its connection's dialect finds it (as code completion
     * does); null when the window has no connected connection, no text or no statement there. Also used by the
     * {@code getQueryWindowText} agent tool ({@link AiQueryWindowBridge}).
     */
    @Nullable
    static SQLScriptElement findStatementAtCaret(@NotNull SqlEditorPanel editor) {
        SqlEditorPanel.SqlTextArea textArea = editor.getTextArea();
        String text = textArea.getText();
        DBPDataSourceContainer container = editor.getDataSourceContainer();
        DBPDataSource dataSource = container == null ? null : container.getDataSource();
        if (CommonUtils.isEmptyTrimmed(text) || dataSource == null || !container.isConnected()) {
            return null;
        }
        try {
            SQLParserContext parserContext = SQLScriptBatches.createParserContext(dataSource, text);
            SQLScriptElement element = SQLScriptParser.extractQueryAtPos(parserContext, textArea.getCaretPosition(), false);
            return element == null || CommonUtils.isEmptyTrimmed(element.getText()) ? null : element;
        } catch (RuntimeException e) {
            log.debug("Can't find the statement at the caret", e);
            return null;
        }
    }

    /**
     * Adds "Ask Chromite Agent About This Query" to the context menu of a query window's editor.
     */
    void installEditorActions(@NotNull SqlEditorPanel editor) {
        JPopupMenu menu = editor.getTextArea().getPopupMenu();
        if (menu == null) {
            return;
        }
        JMenuItem item = new JMenuItem(AiMessages.ai_ask_about_query, UiIcons.get("ai-assistant")); //$NON-NLS-1$
        item.addActionListener(e -> askAbout(editor));
        CompanyPolicyUi.setLocked(item, DBPCompanyPolicy.getAgentRefusal() != null);
        menu.addSeparator();
        menu.add(item);
    }

    private void askAbout(@NotNull SqlEditorPanel editor) {
        String sql = getStatement(editor);
        if (sql == null) {
            UIManager.getLookAndFeel().provideErrorFeedback(editor);
            return;
        }
        host.showAssistant();
        if (runningJob != null) {
            JOptionPane.showMessageDialog(this, AiMessages.ai_busy, AiMessages.ai_title, JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (chat != null && !chat.isEmpty()) {
            chat = null;
            newChat();
        }
        DBPDataSourceContainer container = editor.getDataSourceContainer();
        if (container != null) {
            updating = true;
            try {
                connectionCombo.setSelectedItem(container);
            } finally {
                updating = false;
            }
            connectionChanged(getCurrentDatabase(editor));
        }
        // The query window keeps the statement; only the copy that goes to the provider is masked
        send(NLS.bind(AiMessages.ai_ask_prompt, AISecretMask.maskStatements(sql)), null);
    }

    //////////////////////////////////////////////////////////

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        return ChromiteSwingActivator.getInstance().getPreferences();
    }

    /**
     * Remembers the model names loaded from a provider (Options &gt; Chromite Agent &gt; Test), for the model list.
     */
    static void rememberModels(@NotNull String engineId, @NotNull List<String> models) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_MODELS_PREFIX + engineId, String.join(",", models)); //$NON-NLS-1$
        PrefUtils.savePreferenceStore(preferences);
    }

    /**
     * Stops a running turn (the main window closes).
     */
    void dispose() {
        AbstractJob job = runningJob;
        if (job != null) {
            job.cancel();
        }
        renderTimer.stop();
        AISettingsManager.getInstance().removeChangedListener(settingsListener);
    }

    /**
     * The conversation column: entries stacked from the top, as wide as the viewport (text wraps), as tall as needed.
     */
    private static final class TranscriptPanel extends JPanel implements Scrollable {
        TranscriptPanel() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(UIScale.scale(6), UIScale.scale(8), UIScale.scale(6), UIScale.scale(8)));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return UIScale.scale(16);
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return visibleRect.height;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
