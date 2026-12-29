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
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AITextUtils;
import com.seizia.chromite.model.ai.agent.AIAgentServices;
import com.seizia.chromite.model.ai.agent.AIPendingTransaction;
import com.seizia.chromite.model.ai.agent.AIToolAccess;
import com.seizia.chromite.model.ai.agent.AIToolClient;
import com.seizia.chromite.model.ai.agent.AIToolConfirmationAnswer;
import com.seizia.chromite.model.ai.agent.AIToolConfirmationHandler;
import com.seizia.chromite.model.ai.agent.AIToolConfirmationRequest;
import com.seizia.chromite.model.ai.agent.AIToolDecision;
import com.seizia.chromite.model.ai.agent.AIToolPermission;
import com.seizia.chromite.model.ai.agent.AIToolPreviewProvider;
import com.seizia.chromite.model.ai.agent.AIToolPolicy;
import com.seizia.chromite.model.ai.agent.AIToolRowChange;
import com.seizia.chromite.model.ai.agent.AIToolTransactionRisk;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsPreview;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.AiMessages;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.text.BadLocationException;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Asks the user before an AI tool call runs: Allow / Deny, or Commit / Roll back / Cancel when the call would end an open
 * transaction. Serves the in-app assistant and the local MCP server (the same {@link AIToolConfirmationHandler}).
 *
 * 설계:
 * <ul>
 *     <li>계약은 docs/chromite/ai-agent.md "2단계(채팅 화면) 인터페이스"다. 실행기는 작업 스레드(채팅 작업, MCP HTTP 스레드)에서
 *     {@link Handler#confirm}을 부르고 답이 올 때까지 기다린다. 처리기는 EDT에 모달 대화상자를 띄우고, 기다리는 동안 모니터 취소(채팅의 중지,
 *     MCP {@code notifications/cancelled})를 보면 대화상자를 닫고 DENY를 돌려준다.</li>
 *     <li>대화상자는 한 번에 하나다(공정 잠금). MCP 클라이언트가 여러 쓰기 도구를 한꺼번에 불러도 질문이 겹쳐 쌓이지 않고 차례로 나온다.</li>
 *     <li>보이는 것: 요청한 쪽(이 앱의 Chromite Agent / 외부 에이전트 MCP), 도구 이름과 ID, 실제 분류(WRITE/DANGEROUS), 연결(운영 표시 포함), 실행할
 *     SQL·DDL·명령 줄 전체 또는 쿼리 창에서 바뀌는 글(미리 보기, 읽기 전용 SQL 편집기. 제목은 미리 보기 종류를 따른다), 비밀을 지운 인수(실행기가
 *     이미 지움), 정책 이유.</li>
 *     <li>"이 연결에서 이 도구 항상 허용"은 WRITE에만 둔다. DANGEROUS는 설정 화면의 연결별·도구별 규칙으로만 자동 실행할 수 있다(사용자 결정).
 *     트랜잭션 질문에도 두지 않는다: 열린 트랜잭션을 어떻게 끝낼지는 매번 묻는다(사용자 규칙 "트랜잭션 안전").</li>
 *     <li>쓰기 전에 연결 이름을 입력하게 하는 연결 유형이면 단추 위에 그 줄({@link ConnectionNameRow})을 둔다. 그런 연결의 쓰기는 규칙이 있어도 매번
 *     물으므로 "항상 허용"은 두지 않는다. 트랜잭션 질문에서는 답한 뒤 도구가 쓰므로 Commit·Roll back 단추도 이름을 기다린다(커밋·롤백만 하는
 *     도구에는 이 줄이 없다).</li>
 *     <li>기본 단추는 Deny / Cancel이다. Enter를 잘못 눌러 쓰기가 실행되지 않게 하기 위해서다.</li>
 *     <li>UPDATE·DELETE 하나를 실행하는 호출({@link AIToolConfirmationRequest#rowChange})에는 쿼리 창의 확인과 같은 행 수·행·되돌리기 스크립트
 *     확인란({@link SqlConfirmDialog.AffectedRowsPanel})을 둔다. 행은 기다리는 스레드가 {@link SqlConfirmDialog#askWithRows}로 센다. 저장하는 동안
 *     열려 있고, 저장하지 못하면 다시 정하게 한다. "항상 허용"은 호출을 정말 허용했을 때 저장한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "2단계")
 * - 2026-11-07 화면 이름을 Chromite Agent로 바꾼 데 맞춰 요청한 쪽 설명을 고침(docs/chromite/ai-agent.md "명칭")
 * - 2026-11-08 미리 보기 종류에 맞는 제목과 첫 줄: 쿼리 창 글 고치기는 "바뀌는 글"(지운 줄·넣은 줄 색 표시)이고 DB를 바꾸지 않는다고 알림
 *   (docs/chromite/ai-agent.md "편집기 도구")
 * - 2026-11-12 항상 허용·위험 도구 안내 옆에 Options의 Chromite Agent 페이지를 여는 링크(B12, docs/chromite/swing-options.md "특정 페이지로 여는 곳")
 * - 2026-12-02 미리 보기 SQL의 줄바꿈을 {@code \n}으로 바꿔 넣음({@link SqlFileContent#toEditorText}, 앱 변경 #223): CRLF가 문서에
 *   CR로 남아 End가 CR 뒤에 섰다 (docs/chromite/swing-sql-editor-plus.md "대화상자와 패널의 줄바꿈")
 * - 2026-12-21 인수 값을 400자에서 자를 때 두 반쪽 문자를 가르지 않음({@link AITextUtils#characterEnd}): 반쪽이 깨진 글자로 보였다
 *   (결함 655, docs/chromite/ai-agent.md "화면에서 자르는 글")
 * - 2026-12-26 연결 이름을 입력하는 줄 (작업 721, docs/chromite/ai-agent.md "운영 연결")
 * - 2026-12-26 회사 정책이 상한을 둔 도구에는 "이 연결에서 항상 허용"을 보이지 않음: 저장해도 효과가 없다 (작업 739, docs/chromite/company-policy.md)
 * - 2026-12-27 바뀔 행과 되돌리기 스크립트 확인란 (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 * - 2026-12-27 높이가 모자라면 행 표, 인수 표, SQL의 차례로 줄고({@link QuestionBody}) 화면보다 커지지 않음: 행 10개가 보이면 SQL이 반 줄만
 *   남았고, 긴 한 줄 SQL이 대화상자를 화면보다 넓혔다 (작업 808, docs/chromite/swing-sql-exec-safety.md "확인 대화상자의 크기")
 * - 2026-12-27 센 행 수가 모델의 예상과 다르면 예상 수도 보임 (작업 807, docs/chromite/ai-agent.md "데이터 변경")
 * - 2026-12-28 문장이 실패하면 사용자의 열린 트랜잭션이 취소될 수 있음을 이유 아래에 보임 (작업 1010, docs/chromite/ai-agent.md "공유 세션에서 실패한 문장")
 * - 2026-12-29 숨은 문자({@link HiddenCharacters})를 알림: SQL 아래에 자리를 한 줄로, 인수·연결 이름·열린 트랜잭션에는 이스케이프로
 *   (작업 1148, docs/chromite/ai-agent.md "숨은 문자")
 * - 2026-12-29 부른 코드가 열린 트랜잭션을 커밋할 수 있다는 줄 (작업 1208,
 *   docs/chromite/ai-agent.md "열린 트랜잭션을 커밋할 수 있는 호출")
 * - 2026-12-29 둘째 연결의 규칙이 물으면 그 연결을 적고 "항상 허용"을 보이지 않음 (작업 1231,
 *   docs/chromite/ai-agent.md "둘째 연결의 규칙")
 * - 2026-12-29 읽거나 파일만 쓰는 도구의 제목이 데이터베이스를 바꾼다고 하지 않음 (작업 1265,
 *   docs/chromite/ai-agent.md "질문의 제목")
 */
final class AiConfirmationDialog extends JDialog implements AffectedRowsDialog {

    private static final Log log = Log.getLog(AiConfirmationDialog.class);
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_VALUE_CHARS = 400;
    private static final long WAIT_STEP_MS = 100;
    private static final int MIN_WIDTH = 640;
    // A wider statement scrolls
    private static final int MAX_WIDTH = 960;

    /**
     * The confirmation handler registered in {@link AIAgentServices}.
     */
    static final class Handler implements AIToolConfirmationHandler {
        private final Supplier<Window> owner;
        private final Consumer<AIToolRowChange.Outcome> undoScriptReport;
        private final ReentrantLock oneAtATime = new ReentrantLock(true);

        /**
         * @param undoScriptReport tells the user about the undo script of an MCP call, which has no card in the chat; called
         *                         in the thread of the call
         */
        Handler(@NotNull Supplier<Window> owner, @NotNull Consumer<AIToolRowChange.Outcome> undoScriptReport) {
            this.owner = owner;
            this.undoScriptReport = undoScriptReport;
        }

        @NotNull
        @Override
        public AIToolConfirmationAnswer confirm(@NotNull DBRProgressMonitor monitor, @NotNull AIToolConfirmationRequest request) {
            if (SwingUtilities.isEventDispatchThread()) {
                // Not expected (tools run in jobs), but a modal dialog on the EDT is safe
                return new AiConfirmationDialog(owner.get(), request).ask();
            }
            try {
                while (!oneAtATime.tryLock(WAIT_STEP_MS, TimeUnit.MILLISECONDS)) {
                    if (monitor.isCanceled()) {
                        return AIToolConfirmationAnswer.DENY;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return AIToolConfirmationAnswer.DENY;
            }
            try {
                return request.rowChange() == null ? ask(monitor, request) : askWithRows(monitor, request, request.rowChange());
            } finally {
                oneAtATime.unlock();
            }
        }

        @NotNull
        private AIToolConfirmationAnswer ask(@NotNull DBRProgressMonitor monitor, @NotNull AIToolConfirmationRequest request) {
            CompletableFuture<AIToolConfirmationAnswer> answer = new CompletableFuture<>();
            AtomicReference<AiConfirmationDialog> shown = new AtomicReference<>();
            SwingUtilities.invokeLater(() -> {
                try {
                    AiConfirmationDialog dialog = new AiConfirmationDialog(owner.get(), request);
                    shown.set(dialog);
                    answer.complete(dialog.ask());
                } catch (Throwable e) {
                    log.error("Can't show the AI tool confirmation", e);
                    answer.complete(AIToolConfirmationAnswer.DENY);
                }
            });
            while (true) {
                try {
                    return answer.get(WAIT_STEP_MS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    if (monitor.isCanceled()) {
                        SwingUtilities.invokeLater(() -> {
                            AiConfirmationDialog dialog = shown.get();
                            if (dialog != null) {
                                dialog.close(AIToolConfirmationAnswer.DENY);
                            }
                        });
                        return AIToolConfirmationAnswer.DENY;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return AIToolConfirmationAnswer.DENY;
                } catch (ExecutionException e) {
                    return AIToolConfirmationAnswer.DENY;
                }
            }
        }

        // The calling thread reads the rows
        @NotNull
        private AIToolConfirmationAnswer askWithRows(
            @NotNull DBRProgressMonitor monitor,
            @NotNull AIToolConfirmationRequest request,
            @NotNull AIToolRowChange rowChange
        ) {
            DBPDataSourceContainer connection = Objects.requireNonNull(request.connection());
            // The call connects after the question: it does not connect to count
            SQLAffectedRowsPreview.Source source = connection.isConnected() ? rowChange : openMonitor -> {
                throw new DBException(NLS.bind(EditorMessages.editor_sql_not_connected_to_short, connection.getName()));
            };
            AtomicReference<AiConfirmationDialog> shown = new AtomicReference<>();
            SqlConfirmDialog.Answer answer = SqlConfirmDialog.askWithRows(AiMessages.ai_confirm_title, monitor, source, true, listener -> {
                AiConfirmationDialog dialog = new AiConfirmationDialog(owner.get(), request, new SqlConfirmDialog.AffectedRowsPanel(
                    rowChange.isDelete(), rowChange.getExpectedRows(), ResultSetDisplayOptions.read(connection.getPreferenceStore()), true), listener);
                shown.set(dialog);
                return dialog;
            });
            if (answer.notSent()) {
                rowChange.setNotSent();
            }
            if (answer.choice() != SqlConfirmDialog.Choice.EXECUTE) {
                return AIToolConfirmationAnswer.DENY;
            }
            if (answer.undoScript() != null) {
                rowChange.setUndoScript(new UndoScript(answer.undoScript(), request, undoScriptReport));
            }
            if (shown.get().alwaysAllow) {
                saveAlwaysAllow(request);
            }
            return AIToolConfirmationAnswer.ALLOW;
        }
    }

    /**
     * The script that the user saved for a call.
     */
    private record UndoScript(
        @NotNull UndoScripts.File file,
        @NotNull AIToolConfirmationRequest request,
        @NotNull Consumer<AIToolRowChange.Outcome> report
    ) implements AIToolRowChange.UndoScript {
        @Override
        public void statementStarted() {
            file.setStatementStarted();
        }

        @Nullable
        @Override
        public AIToolRowChange.Outcome statementEnded(
            @NotNull DBCSession session,
            @NotNull List<Long> updateCounts,
            @NotNull List<Throwable> errors
        ) {
            SqlEditorPanel.UndoOutcome undo = SqlEditorPanel.finishUndoScript(session, updateCounts, errors, true, file);
            if (undo == null) {
                return null;
            }
            SqlEditorPanel.DefaultObjectNames names = undo.names();
            AIToolRowChange.Outcome outcome = new AIToolRowChange.Outcome(
                undo.file() == null ? null : undo.file().getFileName().toString(), file.getRows(), undo.message(), undo.warning(),
                request.connection().getId(), names == null ? null : names.catalog(), names == null ? null : names.schema());
            if (request.client() == AIToolClient.MCP) {
                report.accept(outcome);
            }
            return outcome;
        }

        @Override
        public void delete() {
            file.delete();
        }
    }

    private final AIToolConfirmationRequest request;
    private AIToolConfirmationAnswer answer = AIToolConfirmationAnswer.DENY;
    @Nullable
    private JCheckBox alwaysAllowBox;
    // Read by the calling thread after the choice was given to the listener
    private boolean alwaysAllow;
    @Nullable
    private final SqlConfirmDialog.AffectedRowsPanel rowsPanel;
    @Nullable
    private final Consumer<SqlConfirmDialog.Choice> listener;
    @Nullable
    private JButton allowButton;
    @Nullable
    private JButton denyButton;
    @Nullable
    private ConnectionNameRow nameRow;

    private AiConfirmationDialog(@Nullable Window owner, @NotNull AIToolConfirmationRequest request) {
        this(owner, request, null, null);
    }

    /**
     * @param listener takes the choices when there is a rows panel ({@link SqlConfirmDialog#askWithRows}); closing the dialog
     *                 any other way is a cancel
     */
    private AiConfirmationDialog(
        @Nullable Window owner,
        @NotNull AIToolConfirmationRequest request,
        @Nullable SqlConfirmDialog.AffectedRowsPanel rowsPanel,
        @Nullable Consumer<SqlConfirmDialog.Choice> listener
    ) {
        super(owner, request.pendingTransactions().isEmpty() ? AiMessages.ai_confirm_title : AiMessages.ai_confirm_tx_title,
            ModalityType.APPLICATION_MODAL);
        this.request = request;
        this.rowsPanel = rowsPanel;
        this.listener = listener;
        setIconImages(ChromiteIcons.getWindowIcons());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        boolean transaction = !request.pendingTransactions().isEmpty();

        JPanel content = new JPanel(new BorderLayout(0, 10));
        // Dialog insets 10/12 (design-spec space tokens)
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JLabel headline = new JLabel(getHeadline(transaction));
        headline.setIcon(UiIcons.get(request.access() == AIToolAccess.DANGEROUS ? "error" : "warning")); //$NON-NLS-1$ //$NON-NLS-2$
        headline.putClientProperty(FlatClientProperties.STYLE_CLASS, "h4"); //$NON-NLS-1$
        content.add(headline, BorderLayout.NORTH);

        QuestionBody body = new QuestionBody(10);
        // The statement that the user approves gives way last
        List<JComponent> yielding = new ArrayList<>();
        body.add(createFacts());
        if (transaction) {
            body.add(createTransactions());
        }
        if (!CommonUtils.isEmptyTrimmed(request.preview())) {
            boolean textChange = request.previewKind() == AIToolPreviewProvider.Kind.TEXT_CHANGE;
            JComponent preview = createSection(textChange ? AiMessages.ai_confirm_preview_change : AiMessages.ai_confirm_preview,
                createPreview(request.preview(), textChange));
            body.add(preview);
            yielding.addFirst(preview);
        }
        if (!request.arguments().isEmpty()) {
            JComponent arguments = createSection(AiMessages.ai_confirm_arguments, createArguments(request.arguments()));
            body.add(arguments);
            yielding.addFirst(arguments);
        }
        JComponent growing = yielding.isEmpty() ? null : yielding.getLast();
        if (rowsPanel != null) {
            body.add(rowsPanel);
            yielding.addFirst(rowsPanel);
        }
        body.setPriorities(growing, yielding);
        content.add(body.createScrollPane(), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        // The rules live in the settings (Chromite Agent > Tool Policy): a link opens that page
        JPanel rule = new JPanel(new BorderLayout(6, 0));
        if (!transaction && request.access() == AIToolAccess.WRITE && request.connection() != null && !request.typeConnectionName()
            // Allowed already: only the open transaction asks, which it does every time
            && !AIToolTransactionRisk.Risk.isReason(request.reason())
            // The box sets a rule for the call's own connection, and the other one's would go on asking
            && request.otherRule() == null
            && AIToolPolicy.getCompanyLimit(request.connection(), request.toolId(), request.access()) == null) {
            alwaysAllowBox = new JCheckBox(NLS.bind(AiMessages.ai_confirm_always_allow, request.toolName(),
                HiddenCharacters.escape(request.connection().getName())));
            alwaysAllowBox.setToolTipText(AiMessages.ai_confirm_always_allow_tip);
            rule.add(alwaysAllowBox, BorderLayout.CENTER);
        } else if (!transaction && request.access() == AIToolAccess.DANGEROUS) {
            JLabel note = new JLabel(AiMessages.ai_confirm_dangerous_note);
            note.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            rule.add(note, BorderLayout.CENTER);
        }
        if (rule.getComponentCount() > 0) {
            rule.add(OptionsLinks.createLink(OptionsDialog.PAGE_AGENT), BorderLayout.EAST);
            bottom.add(rule, BorderLayout.NORTH);
        }
        bottom.add(createButtons(transaction), BorderLayout.SOUTH);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);

        getRootPane().registerKeyboardAction(e -> close(AIToolConfirmationAnswer.DENY),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                answer = AIToolConfirmationAnswer.DENY;
            }
        });
        pack();
        Dimension size = getSize();
        // The rows come after the dialog is laid out
        QuestionBody.setBounds(this, new Dimension(Math.clamp(size.width, MIN_WIDTH, MAX_WIDTH),
            size.height + (rowsPanel == null ? 0 : SqlConfirmDialog.AffectedRowsPanel.getRowsHeight())));
    }

    @NotNull
    private String getHeadline(boolean transaction) {
        if (transaction) {
            return AiMessages.ai_confirm_tx_headline;
        }
        boolean mcp = request.client() == AIToolClient.MCP;
        if (request.previewKind() == AIToolPreviewProvider.Kind.TEXT_CHANGE) {
            // A query window edit changes the user's text, not the database
            return mcp ? AiMessages.ai_confirm_headline_edit_mcp : AiMessages.ai_confirm_headline_edit;
        }
        if (request.access() == AIToolAccess.DANGEROUS) {
            return mcp ? AiMessages.ai_confirm_headline_dangerous_mcp : AiMessages.ai_confirm_headline_dangerous;
        }
        if (!request.changesDatabase()) {
            return mcp ? AiMessages.ai_confirm_headline_read_mcp : AiMessages.ai_confirm_headline_read;
        }
        return mcp ? AiMessages.ai_confirm_headline_mcp : AiMessages.ai_confirm_headline;
    }

    @NotNull
    private JComponent createFacts() {
        JPanel facts = new JPanel(new GridBagLayout());
        facts.setAlignmentX(LEFT_ALIGNMENT);
        int row = 0;
        JPanel tool = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        tool.add(new JLabel(request.toolName() + "  (" + request.toolId() + ")  ")); //$NON-NLS-1$ //$NON-NLS-2$
        tool.add(AiToolCard.createAccessBadge(request.access().name()));
        row = addFact(facts, row, AiMessages.ai_confirm_tool, tool);
        DBPDataSourceContainer connection = request.connection();
        if (connection != null) {
            JPanel target = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            target.add(new JLabel(HiddenCharacters.escape(connection.getName()) + "  ")); //$NON-NLS-1$
            if (AIToolPolicy.isProduction(connection)) {
                target.add(AiToolCard.createBadge(AiMessages.ai_badge_production, "Chromite.status.error")); //$NON-NLS-1$
            }
            row = addFact(facts, row, AiMessages.ai_confirm_connection, target);
        }
        row = addFact(facts, row, AiMessages.ai_confirm_requested_by, new JLabel(
            request.client() == AIToolClient.MCP ? AiMessages.ai_confirm_client_mcp : AiMessages.ai_confirm_client_chat));
        AIToolTransactionRisk.Risk risk = request.transactionRisk();
        boolean onlyRiskAsks = risk != null && AIToolTransactionRisk.Risk.isReason(request.reason());
        AIToolDecision.Other other = request.otherRule();
        String otherReason = other == null ? null
            : NLS.bind(AiMessages.ai_reason_other_connection, HiddenCharacters.escape(other.connection().getName()));
        JLabel reason = new JLabel(onlyRiskAsks ? describeRisk(risk)
            : other != null && other.only() ? otherReason : describeReason(request.reason(), request.previewKind()));
        reason.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        row = addFact(facts, row, AiMessages.ai_confirm_reason, reason);
        if (other != null && !other.only()) {
            row = addFact(facts, row, "", new JLabel(otherReason)); //$NON-NLS-1$
        }
        if (risk != null && !onlyRiskAsks) {
            addFact(facts, row, "", new JLabel(describeRisk(risk))); //$NON-NLS-1$
        }
        return facts;
    }

    private static int addFact(@NotNull JPanel panel, int row, @NotNull String label, @NotNull JComponent value) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 0, 2, 12);
        panel.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(2, 0, 2, 0);
        panel.add(value, c);
        return row + 1;
    }

    @NotNull
    private static String describeRisk(@NotNull AIToolTransactionRisk.Risk risk) {
        return switch (risk) {
            case LOSS -> AiMessages.ai_reason_transaction_risk;
            case COMMIT -> AiMessages.ai_reason_transaction_commit;
            case COMMIT_OR_LOSS -> AiMessages.ai_reason_transaction_commit_or_loss;
        };
    }

    /**
     * The policy reason in the user's language (the model writes it in English for the audit log). A query window edit
     * changes no data: its default reason names the text and where to let it run without asking.
     */
    @NotNull
    private static String describeReason(@NotNull String reason, @NotNull AIToolPreviewProvider.Kind previewKind) {
        if (reason.startsWith("connection rule")) { //$NON-NLS-1$
            return AiMessages.ai_reason_connection_rule;
        } else if (reason.startsWith("global rule")) { //$NON-NLS-1$
            return AiMessages.ai_reason_global_rule;
        } else if (reason.startsWith("default for")) { //$NON-NLS-1$
            return previewKind == AIToolPreviewProvider.Kind.TEXT_CHANGE ? AiMessages.ai_reason_default_edit : AiMessages.ai_reason_default;
        } else if (reason.contains("uncommitted transaction")) { //$NON-NLS-1$
            return AiMessages.ai_reason_transaction;
        } else if (reason.startsWith("company policy")) { //$NON-NLS-1$
            return ModelMessages.company_policy_locked;
        }
        return reason;
    }

    @NotNull
    private JComponent createTransactions() {
        DefaultListModel<String> model = new DefaultListModel<>();
        for (AIPendingTransaction pending : request.pendingTransactions()) {
            model.addElement(pending.owner() + " - " + pending.description() //$NON-NLS-1$
                + (pending.canCommit() ? "" : "  " + AiMessages.ai_confirm_tx_no_commit)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        JList<String> list = new JList<>(model);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focused) {
                return super.getListCellRendererComponent(list, HiddenCharacters.escape((String) value), index, selected, focused);
            }
        });
        list.setVisibleRowCount(Math.min(4, model.size()));
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.add(new JLabel(AiMessages.ai_confirm_tx_question), BorderLayout.NORTH);
        panel.add(new JScrollPane(list), BorderLayout.CENTER);
        panel.setAlignmentX(LEFT_ALIGNMENT);
        return panel;
    }

    @NotNull
    private static JComponent createSection(@NotNull String title, @NotNull JComponent content) {
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        JLabel label = new JLabel(title);
        label.putClientProperty(FlatClientProperties.STYLE_CLASS, "semibold"); //$NON-NLS-1$
        panel.add(label, BorderLayout.NORTH);
        panel.add(content, BorderLayout.CENTER);
        panel.setAlignmentX(LEFT_ALIGNMENT);
        return panel;
    }

    /**
     * The preview in a read-only SQL editor. A text change marks its removed ("- ") and added ("+ ") lines with the
     * result grid's removed and added row colors. Characters that are not seen but change how the text looks get a line below it.
     */
    @NotNull
    private static JComponent createPreview(@NotNull String sql, boolean textChange) {
        SqlEditorPanel.SqlTextArea textArea = new SqlEditorPanel.SqlTextArea();
        // A tool's SQL may come with CRLF line breaks; the document holds "\n" only (the line indexes below stay the same)
        String text = SqlFileContent.toEditorText(sql);
        textArea.setText(text);
        textArea.setCaretPosition(0);
        textArea.setEditable(false);
        textArea.discardAllEdits();
        String[] lines = sql.split("\n", -1); //$NON-NLS-1$
        RTextScrollPane scrollPane = new RTextScrollPane(textArea, true);
        textArea.applyTheme();
        QuestionBody.setSqlSize(scrollPane, MAX_WIDTH);
        if (textChange) {
            Color removed = UIManager.getColor("Chromite.Table.removedBackground"); //$NON-NLS-1$
            Color added = UIManager.getColor("Chromite.Table.addedBackground"); //$NON-NLS-1$
            for (int line = 0; line < lines.length; line++) {
                Color color = lines[line].startsWith("- ") ? removed : lines[line].startsWith("+ ") ? added : null; //$NON-NLS-1$ //$NON-NLS-2$
                if (color != null) {
                    try {
                        textArea.addLineHighlight(line, color);
                    } catch (BadLocationException e) {
                        log.debug(e);
                    }
                }
            }
        }
        HiddenCharacters.Found hidden = HiddenCharacters.find(text);
        if (hidden == null) {
            return scrollPane;
        }
        JLabel note = new JLabel(hidden.count() == 1
            ? NLS.bind(AiMessages.ai_confirm_hidden_character, new Object[]{hidden.codePointName(), hidden.line(), hidden.character()})
            : NLS.bind(AiMessages.ai_confirm_hidden_characters,
                new Object[]{hidden.codePointName(), hidden.line(), hidden.character(), hidden.count() - 1}));
        note.setIcon(UiIcons.get("warning")); //$NON-NLS-1$
        note.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.warningForeground"); //$NON-NLS-1$
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.add(scrollPane, BorderLayout.CENTER);
        panel.add(note, BorderLayout.SOUTH);
        return panel;
    }

    @NotNull
    private static JComponent createArguments(@NotNull Map<String, Object> arguments) {
        DefaultTableModel model = new DefaultTableModel(new Object[]{AiMessages.ai_confirm_argument_name, AiMessages.ai_confirm_argument_value}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        for (Map.Entry<String, Object> e : arguments.entrySet()) {
            Object value = e.getValue();
            String text = value instanceof String s ? s : GSON.toJson(value);
            if (text.length() > MAX_VALUE_CHARS) {
                text = text.substring(0, AITextUtils.characterEnd(text, MAX_VALUE_CHARS)) + "..."; //$NON-NLS-1$
            }
            model.addRow(new Object[]{e.getKey(), text.replace("\r\n", " ").replace('\n', ' ')}); //$NON-NLS-1$ //$NON-NLS-2$
        }
        JTable table = new JTable(model);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            protected void setValue(Object value) {
                super.setValue(value instanceof String s ? HiddenCharacters.escape(s) : value);
            }
        });
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(120);
        table.getColumnModel().getColumn(1).setPreferredWidth(480);
        table.setPreferredScrollableViewportSize(new Dimension(600, table.getRowHeight() * Math.min(6, model.getRowCount())));
        JScrollPane scrollPane = new JScrollPane(table);
        // The header and one argument
        Insets insets = scrollPane.getInsets();
        scrollPane.setMinimumSize(new Dimension(0,
            table.getTableHeader().getPreferredSize().height + table.getRowHeight() + insets.top + insets.bottom));
        return scrollPane;
    }

    @NotNull
    private JComponent createButtons(boolean transaction) {
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton defaultButton;
        // The buttons that let the call run: Allow, or either answer to the transaction question (Enter chooses none of the two)
        JButton enterButton = null;
        List<JButton> writeButtons = new ArrayList<>();
        if (transaction) {
            JButton commitButton = new JButton(AiMessages.ai_confirm_commit);
            commitButton.setEnabled(request.pendingTransactions().stream().allMatch(AIPendingTransaction::canCommit));
            commitButton.addActionListener(e -> close(AIToolConfirmationAnswer.COMMIT));
            JButton rollbackButton = new JButton(AiMessages.ai_confirm_rollback);
            rollbackButton.addActionListener(e -> close(AIToolConfirmationAnswer.ROLLBACK));
            JButton cancelButton = new JButton(AiMessages.ai_confirm_cancel);
            cancelButton.addActionListener(e -> close(AIToolConfirmationAnswer.DENY));
            buttons.add(commitButton);
            buttons.add(rollbackButton);
            buttons.add(cancelButton);
            writeButtons.add(commitButton);
            writeButtons.add(rollbackButton);
            defaultButton = cancelButton;
        } else {
            allowButton = new JButton(AiMessages.ai_confirm_allow);
            allowButton.addActionListener(e -> allow());
            denyButton = new JButton(AiMessages.ai_confirm_deny);
            denyButton.addActionListener(e -> close(AIToolConfirmationAnswer.DENY));
            buttons.add(allowButton);
            buttons.add(denyButton);
            enterButton = allowButton;
            defaultButton = denyButton;
        }
        getRootPane().setDefaultButton(defaultButton);
        if (request.typeConnectionName() && request.connection() != null) {
            // Buttons that stay disabled whatever is typed (Commit of a transaction that can't be committed) are none of the row's
            AbstractButton[] others = writeButtons.stream().filter(AbstractButton::isEnabled).toArray(AbstractButton[]::new);
            nameRow = new ConnectionNameRow(List.of(request.connection()), enterButton, others);
            SwingUtilities.invokeLater(nameRow::requestFocusInField);
            JPanel panel = new JPanel(new BorderLayout(0, 10));
            panel.add(nameRow, BorderLayout.CENTER);
            panel.add(buttons, BorderLayout.SOUTH);
            return panel;
        }
        SwingUtilities.invokeLater(defaultButton::requestFocusInWindow);
        return buttons;
    }

    private void allow() {
        alwaysAllow = alwaysAllowBox != null && alwaysAllowBox.isSelected();
        if (rowsPanel != null && listener != null) {
            boolean saveUndo = rowsPanel.isUndoSelected();
            if (saveUndo) {
                setAllowEnabled(false);
                rowsPanel.showSaving();
            }
            listener.accept(SqlConfirmDialog.Choice.EXECUTE);
            if (!saveUndo) {
                dispose();
            }
            return;
        }
        if (alwaysAllow) {
            saveAlwaysAllow(request);
        }
        close(AIToolConfirmationAnswer.ALLOW);
    }

    private static void saveAlwaysAllow(@NotNull AIToolConfirmationRequest request) {
        DBPDataSourceContainer connection = request.connection();
        if (connection == null) {
            return;
        }
        try {
            AIToolPolicy.getInstance().setPermission(connection.getId(), request.toolId(), AIToolPermission.AUTO);
        } catch (Exception e) {
            // The call itself is still allowed; only the rule was not saved
            DBWorkbench.getPlatformUI().showError(AiMessages.ai_confirm_title, AiMessages.ai_confirm_rule_failed, e);
        }
    }

    private void setAllowEnabled(boolean enabled) {
        if (nameRow != null) {
            nameRow.setWriteEnabled(enabled);
        } else if (allowButton != null) {
            allowButton.setEnabled(enabled);
        }
        if (alwaysAllowBox != null) {
            alwaysAllowBox.setEnabled(enabled);
        }
        if (!enabled && denyButton != null) {
            denyButton.requestFocusInWindow();
        }
    }

    @NotNull
    @Override
    public SqlConfirmDialog.AffectedRowsPanel getRowsPanel() {
        return Objects.requireNonNull(rowsPanel);
    }

    @Override
    public void showNotSaved(@NotNull String reason) {
        getRowsPanel().showNotSaved(reason);
        setAllowEnabled(true);
    }

    @Override
    public void open() {
        setVisible(true);
    }

    private void close(@NotNull AIToolConfirmationAnswer answer) {
        this.answer = answer;
        dispose();
    }

    @NotNull
    private AIToolConfirmationAnswer ask() {
        open();
        return answer;
    }
}
