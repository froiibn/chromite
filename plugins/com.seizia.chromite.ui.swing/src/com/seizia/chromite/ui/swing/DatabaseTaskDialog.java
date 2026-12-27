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
import com.seizia.chromite.model.exec.CanceledChangesException;
import com.seizia.chromite.model.exec.DBCUnansweredCommitException;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.ui.swing.internal.BackupRestoreMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ErrorMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * 데이터베이스 작업 대화상자(백업·복원, SQL Server 에이전트의 작업·경고·운영자 속성)의 공통 틀.
 *
 * 설계: SSMS의 데이터베이스 작업 대화상자(Back Up Database, Restore Database) 배치를 따른다. 왼쪽에 "페이지 선택" 목록,
 * 그 아래 연결 정보와 진행 상태(상태 글자와 진행 막대), 오른쪽에 고른 페이지, 아래에 스크립트 단추(메뉴)와 확인·취소다.
 * 실행하면 마지막 "메시지" 페이지로 넘어가 서버 메시지(STATS 진행률 등)나 도구 출력을 차례로 보여 준다.
 * <ul>
 *     <li>실행은 백그라운드 Job({@link #runTask})이고, 그동안 페이지 목록을 잠가 설정 페이지로 돌아가지 못하게 한다
 *     (설정은 시작할 때 이미 읽었으므로 고쳐도 소용이 없다). 취소 단추와 창 닫기는 Job을 취소한다.</li>
 *     <li>성공하면 창을 닫지 않고 메시지 페이지에 결과를 남긴다(확인 단추는 끄고 취소 단추는 닫기가 된다). 서버 메시지를
 *     다시 볼 수 있게 하려는 것이다. 실패하면 오류를 메시지에 남기고 다시 고쳐 실행할 수 있게 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성: 백업·복원 (docs/chromite/swing-backup-restore.md)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만들고, 실패하면 스택 추적을 여는 "자세히…" 단추를 보여 줌 (docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-07 실행 전 확인 단계 {@link #confirmRun}(SQL Server 에이전트 창이 실행할 스크립트를 먼저 보여 줌) (docs/chromite/swing-sqlserver-agent.md)
 * - 2026-11-08 기본 단추를 없앰: Enter로 백업·복원·작업 변경이 시작되지 않게 함 (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-13 양식 안내({@code FormPanel.note})를 {@link WrappingNote.MessageArea}로: Swing 단어 줄 바꿈이 한국어 낱말 가운데서
 *   끊었다. 폭은 양식 칸이 정하고 높이가 그 폭을 따르는 것은 그대로(앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-11-16 연결의 서버를 {@link QueryStatusLine#describeAddress}로: Oracle TNS 연결은 저장된 호스트(localhost) 대신 네트워크 별칭
 *   (앱 변경 #135, docs/chromite/swing-conn-advanced.md "URL 방식 연결의 주소")
 * - 2026-11-22 취소 메시지를 {@code ErrorMessages.error_canceled}에서 읽음(문구 그대로, 키만 옮김; 앱 변경 #168,
 *   docs/chromite/cancel-busy-connection.md "취소는 오류가 아님")
 * - 2026-11-28 스크립트 메뉴의 새 쿼리 창이 돌 곳을 받는 {@link #createSqlScriptActions(ObjectExplorerPanel.QueryWindows, DBSObject, ScriptBuilder)}
 *   (docs/chromite/swing-sql-editor-session-ui.md "개체에서 연 창의 DB")
 * - 2026-12-01 스크립트가 세션을 다른 DB로 옮기는 대화상자(SQL Server 복원의 {@code USE [master]})의 새 쿼리 창은 주 세션을 함께 쓸 때 자기 세션에서 돈다
 *   ({@link #createSqlScriptActions(ObjectExplorerPanel.QueryWindows, DBSObject, boolean, ScriptBuilder)}, 앱 변경 #202,
 *   docs/chromite/swing-sql-editor-session-ui.md "여러 곳으로 옮겨 가는 글: 미리 보기·보안·복원 창")
 * - 2026-12-27 보내지 못한 취소를 메시지에 알리고 취소를 다시 누를 수 있게 함 (작업 787,
 *   docs/chromite/cancel-busy-connection.md "보내지 못한 취소")
 * - 2026-12-27 일부 문장이 남은 취소를 하위 클래스가 알리고({@link #canceledInPart}), 마지막 문장 뒤에 온 취소는 성공으로 끝낼 수 있음
 *   (작업 838, docs/chromite/swing-job-schedulers.md "실행 중 취소")
 * - 2026-12-27 취소를 누른 뒤의 오류는 그 취소일 때만 "취소됨"으로, 오류 없이 끝난 실행은 늘 성공으로 알림({@link #isCancel}). 전에는 답이 오지
 *   않은 커밋과 끊긴 연결도 "취소됨"이라 아무것도 저장되지 않은 것처럼 보였다 (작업 847, docs/chromite/swing-backup-restore.md "작업 창의 끝")
 */
abstract class DatabaseTaskDialog extends JDialog {

    private static final Log log = Log.getLog(DatabaseTaskDialog.class);

    /**
     * One page of the dialog.
     */
    record Page(@NotNull String title, @NotNull JComponent component) {
    }

    private final DBPDataSourceContainer container;
    private final DefaultListModel<String> pageModel = new DefaultListModel<>();
    private final JList<String> pageList = new JList<>(pageModel);
    private final JLabel pageTitle = new JLabel();
    private final CardLayout cards = new CardLayout();
    private final JPanel cardPanel = new JPanel(cards);
    private final JTextArea messagesArea = new JTextArea();
    private final JLabel statusLabel = new JLabel(BackupRestoreMessages.task_status_ready);
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JButton scriptButton = new JButton(BackupRestoreMessages.task_button_script);
    private final ErrorDialog.DetailsButton errorDetailsButton = new ErrorDialog.DetailsButton(this::getTitle);
    private final JButton okButton = new JButton(BackupRestoreMessages.task_button_ok);
    private final JButton cancelButton = new JButton(BackupRestoreMessages.task_button_cancel);
    private final List<Page> pages = new ArrayList<>();
    @Nullable
    private AbstractJob runningJob;
    private boolean succeeded;

    DatabaseTaskDialog(@NotNull Component owner, @NotNull String title, @NotNull DBPDataSourceContainer container) {
        super(SwingUtilities.getWindowAncestor(owner), title, ModalityType.APPLICATION_MODAL);
        this.container = container;
        setIconImages(ChromiteIcons.getWindowIcons());
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cancelOrClose();
            }
        });
        getRootPane().registerKeyboardAction(e -> cancelOrClose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    /**
     * Adds the pages (and the Messages page) and lays the dialog out; called by the subclass constructor.
     */
    protected final void initDialog(@NotNull List<Page> settingsPages) {
        pages.addAll(settingsPages);
        messagesArea.setEditable(false);
        messagesArea.setLineWrap(true);
        messagesArea.setWrapStyleWord(true);
        messagesArea.putClientProperty(FlatClientProperties.STYLE_CLASS, "monospaced"); //$NON-NLS-1$
        pages.add(new Page(BackupRestoreMessages.task_page_messages, new JScrollPane(messagesArea)));
        for (int i = 0; i < pages.size(); i++) {
            pageModel.addElement(pages.get(i).title());
            cardPanel.add(pages.get(i).component(), String.valueOf(i));
        }
        pageList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        pageList.addListSelectionListener(e -> {
            int index = pageList.getSelectedIndex();
            if (!e.getValueIsAdjusting() && index >= 0) {
                pageTitle.setText(pages.get(index).title());
                cards.show(cardPanel, String.valueOf(index));
            }
        });

        // Left: page list, connection, progress (as the database task dialogs this one follows)
        JPanel left = new JPanel();
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        addSection(left, BackupRestoreMessages.task_select_page);
        pageList.setAlignmentX(Component.LEFT_ALIGNMENT);
        pageList.setOpaque(false);
        left.add(pageList);
        left.add(Box.createVerticalGlue());
        addSection(left, BackupRestoreMessages.task_connection);
        DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
        String address = QueryStatusLine.describeAddress(container);
        addInfo(left, BackupRestoreMessages.task_connection_server, address != null ? address : CommonUtils.notEmpty(configuration.getUrl()));
        addInfo(left, BackupRestoreMessages.task_connection_name, container.getName());
        addInfo(left, BackupRestoreMessages.task_connection_user, CommonUtils.notEmpty(configuration.getUserName()));
        left.add(Box.createVerticalStrut(12));
        addSection(left, BackupRestoreMessages.task_progress);
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        left.add(statusLabel);
        left.add(Box.createVerticalStrut(6));
        progressBar.setAlignmentX(Component.LEFT_ALIGNMENT);
        progressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, progressBar.getPreferredSize().height));
        left.add(progressBar);
        left.setPreferredSize(new Dimension(230, 0));
        JPanel leftWithLine = new JPanel(new BorderLayout());
        leftWithLine.add(left, BorderLayout.CENTER);
        leftWithLine.add(new JSeparator(SwingConstants.VERTICAL), BorderLayout.EAST);

        pageTitle.putClientProperty(FlatClientProperties.STYLE_CLASS, "h3"); //$NON-NLS-1$
        pageTitle.setBorder(BorderFactory.createEmptyBorder(14, 16, 10, 16));
        cardPanel.setBorder(BorderFactory.createEmptyBorder(10, 16, 10, 16));
        JPanel right = new JPanel(new BorderLayout());
        right.add(pageTitle, BorderLayout.NORTH);
        JPanel body = new JPanel(new BorderLayout());
        body.add(new JSeparator(), BorderLayout.NORTH);
        body.add(cardPanel, BorderLayout.CENTER);
        right.add(body, BorderLayout.CENTER);

        scriptButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_BORDERLESS);
        scriptButton.setIcon(UIManager.getIcon("Tree.expandedIcon")); //$NON-NLS-1$
        scriptButton.setHorizontalTextPosition(SwingConstants.LEFT);
        scriptButton.addActionListener(e -> showScriptMenu());
        okButton.addActionListener(e -> start());
        cancelButton.addActionListener(e -> cancelOrClose());
        JPanel leftButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        leftButtons.add(scriptButton);
        leftButtons.add(errorDetailsButton);
        JPanel rightButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        rightButtons.add(okButton);
        rightButtons.add(cancelButton);
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        buttons.add(leftButtons, BorderLayout.WEST);
        buttons.add(rightButtons, BorderLayout.EAST);
        JPanel south = new JPanel(new BorderLayout());
        south.add(new JSeparator(), BorderLayout.NORTH);
        south.add(buttons, BorderLayout.CENTER);

        JPanel content = new JPanel(new BorderLayout());
        content.add(leftWithLine, BorderLayout.WEST);
        content.add(right, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        setContentPane(content);
        // No default button: OK of a backup or restore runs at once (a restore replaces a database), so Enter typed in a
        // field must not start it
        pageList.setSelectedIndex(0);

        setSize(900, 640);
        setMinimumSize(new Dimension(760, 520));
        setLocationRelativeTo(getOwner());
    }

    private static void addSection(@NotNull JPanel panel, @NotNull String title) {
        JLabel label = new JLabel(title);
        label.putClientProperty(FlatClientProperties.STYLE_CLASS, "semibold"); //$NON-NLS-1$
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
        panel.add(label);
    }

    private static void addInfo(@NotNull JPanel panel, @NotNull String name, @NotNull String value) {
        JLabel nameLabel = new JLabel(name);
        nameLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel valueLabel = new JLabel(value);
        valueLabel.setToolTipText(value);
        valueLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        valueLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        panel.add(nameLabel);
        panel.add(valueLabel);
    }

    @NotNull
    protected final DBPDataSourceContainer getContainer() {
        return container;
    }

    /**
     * Shows the dialog (blocks until it is closed).
     */
    final void open() {
        setVisible(true);
    }

    /**
     * Checks the input before running, on the EDT.
     *
     * @return why the task can't run (shown to the user), or null
     */
    @Nullable
    protected abstract String validateInput();

    /**
     * Called on the EDT after the input was checked and before the run is prepared, e.g. to show the script that will
     * run (SQL Server Agent dialogs).
     *
     * @return false to not run
     */
    protected boolean confirmRun() {
        return true;
    }

    /**
     * Prepares the run on the EDT (reads the controls); the returned runnable runs in the background job.
     */
    @NotNull
    protected abstract TaskRun prepareRun();

    /**
     * The work of a run, in a background job. A cancel that stopped it ends it with an error (an interruption, the driver's
     * error of a canceled statement, or {@link CanceledChangesException}); a run that returns is complete, also when the user
     * pressed Cancel too late to stop it.
     */
    interface TaskRun {
        void run(@NotNull DBRProgressMonitor monitor) throws Exception;
    }

    /**
     * Message shown when the run succeeded.
     */
    @NotNull
    protected abstract String getSuccessText();

    /**
     * Called on the EDT after a successful run (e.g. to refresh the navigator).
     */
    protected void runSucceeded() {
    }

    /**
     * Called on the EDT after the user canceled a run whose first statements stay applied.
     *
     * @param appliedCount how many statements, from the start of the list
     */
    protected void canceledInPart(int appliedCount) {
    }

    /**
     * Called on the EDT after a run that failed, or that was canceled before it changed anything.
     */
    protected void runFailed(@NotNull Throwable error) {
    }

    /**
     * Items of the Script button menu.
     */
    @NotNull
    protected abstract List<Action> getScriptActions();

    /**
     * Builds a script on the EDT (may read the server with a progress dialog); null after telling the user why it can't.
     */
    interface ScriptBuilder {
        @Nullable
        String build() throws Exception;
    }

    /**
     * Script menu of the SQL dialogs: the script to a new query window or to the clipboard. The input is checked first.
     * The window opens in the connection's default database (scripts that name their database).
     */
    @NotNull
    protected final List<Action> createSqlScriptActions(
        @NotNull ObjectExplorerPanel.QueryWindows queryWindows,
        @NotNull ScriptBuilder builder
    ) {
        return createSqlScriptActions(queryWindows, null, builder);
    }

    /**
     * Script menu of the SQL dialogs, the window running in a database and schema
     * ({@link ObjectExplorerPanel.QueryWindows#openScript(DBPDataSourceContainer, DBSObject, String, long, boolean)}).
     *
     * @param location where the script runs (the database its statements are for), or null for the connection's default
     */
    @NotNull
    protected final List<Action> createSqlScriptActions(
        @NotNull ObjectExplorerPanel.QueryWindows queryWindows,
        @Nullable DBSObject location,
        @NotNull ScriptBuilder builder
    ) {
        return createSqlScriptActions(queryWindows, location, false, builder);
    }

    /**
     * Script menu of the SQL dialogs, the window running in a database and schema.
     *
     * @param location    where the script runs (the database its statements are for), or null for the connection's default
     * @param leavesPlace the script moves its session to another database (SQL Server restore: {@code USE [master]}): the
     *                    window runs in a session of its own when it shares the main session
     *                    ({@link ObjectExplorerPanel.QueryWindows#openMovingScript})
     */
    @NotNull
    protected final List<Action> createSqlScriptActions(
        @NotNull ObjectExplorerPanel.QueryWindows queryWindows,
        @Nullable DBSObject location,
        boolean leavesPlace,
        @NotNull ScriptBuilder builder
    ) {
        Action toWindow = new AbstractAction(BackupRestoreMessages.task_script_new_query) {
            @Override
            public void actionPerformed(ActionEvent e) {
                String script = buildScript(builder);
                if (script != null) {
                    if (leavesPlace) {
                        queryWindows.openMovingScript(container, location, script);
                    } else {
                        queryWindows.openScript(container, location, script, 0, false);
                    }
                    dispose();
                }
            }
        };
        Action toClipboard = new AbstractAction(BackupRestoreMessages.task_script_clipboard) {
            @Override
            public void actionPerformed(ActionEvent e) {
                String script = buildScript(builder);
                if (script != null) {
                    DBWorkbench.getPlatformUI().copyTextToClipboard(script, false);
                }
            }
        };
        return List.of(toWindow, toClipboard);
    }

    /**
     * Checks the input and builds the script; null (after telling the user why) if it can't be built.
     */
    @Nullable
    protected final String buildScript(@NotNull ScriptBuilder builder) {
        String problem = validateInput();
        if (problem != null) {
            JOptionPane.showMessageDialog(this, problem, getTitle(), JOptionPane.WARNING_MESSAGE);
            return null;
        }
        try {
            return builder.build();
        } catch (Exception e) {
            log.debug("Can't build the script", e);
            ErrorDialog.show(this, getTitle(), getErrorText(e), e);
            return null;
        }
    }

    /**
     * Error text of a failed run for the Messages page.
     */
    @NotNull
    protected String getErrorText(@NotNull Throwable error) {
        return ErrorText.describe(error);
    }

    private void showScriptMenu() {
        JPopupMenu menu = new JPopupMenu();
        for (Action action : getScriptActions()) {
            menu.add(action);
        }
        menu.show(scriptButton, 0, scriptButton.getHeight());
    }

    /**
     * Appends a line to the Messages page; may be called from any thread.
     */
    protected final void appendMessage(@NotNull String text) {
        SwingUtilities.invokeLater(() -> {
            if (messagesArea.getDocument().getLength() > 0) {
                messagesArea.append("\n"); //$NON-NLS-1$
            }
            messagesArea.append(text);
            messagesArea.setCaretPosition(messagesArea.getDocument().getLength());
        });
    }

    /**
     * Shows the progress of the run (0-100, or -1 for unknown); may be called from any thread.
     */
    protected final void reportProgress(int percent) {
        SwingUtilities.invokeLater(() -> {
            if (runningJob == null) {
                return;
            }
            if (percent < 0) {
                progressBar.setIndeterminate(true);
            } else {
                progressBar.setIndeterminate(false);
                progressBar.setValue(Math.min(100, percent));
                statusLabel.setText(NLS.bind(BackupRestoreMessages.task_status_percent, percent));
            }
        });
    }

    private void start() {
        if (runningJob != null || succeeded) {
            return;
        }
        String problem = validateInput();
        if (problem != null) {
            JOptionPane.showMessageDialog(this, problem, getTitle(), JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!confirmRun()) {
            return;
        }
        TaskRun run;
        try {
            run = prepareRun();
        } catch (Exception e) {
            log.debug("Can't prepare the task", e);
            ErrorDialog.show(this, getTitle(), getErrorText(e), e);
            return;
        }
        messagesArea.setText(""); //$NON-NLS-1$
        errorDetailsButton.setError(null, null);
        pageList.setSelectedIndex(pages.size() - 1);
        pageList.setEnabled(false);
        okButton.setEnabled(false);
        scriptButton.setEnabled(false);
        statusLabel.setText(BackupRestoreMessages.task_status_executing);
        progressBar.setValue(0);
        progressBar.setIndeterminate(true);

        Throwable[] error = new Throwable[1];
        boolean[] canceled = new boolean[1];
        AbstractJob job = new AbstractJob(getTitle()) {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    run.run(monitor);
                } catch (Throwable e) {
                    error[0] = e;
                }
                canceled[0] = monitor.isCanceled();
                return Status.OK_STATUS;
            }
        };
        job.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                SwingUtilities.invokeLater(() -> finished(error[0], canceled[0]));
            }
        });
        job.setCancelErrorHandler(e -> SwingUtilities.invokeLater(() -> cancelFailed(e)));
        runningJob = job;
        job.schedule();
    }

    private void finished(@Nullable Throwable error, boolean canceled) {
        runningJob = null;
        progressBar.setIndeterminate(false);
        if (error == null) {
            succeeded = true;
            progressBar.setValue(100);
            statusLabel.setText(BackupRestoreMessages.task_status_completed);
            appendMessage(getSuccessText());
            cancelButton.setText(BackupRestoreMessages.task_button_close);
            runSucceeded();
        } else {
            progressBar.setValue(0);
            if (canceled && isCancel(error)) {
                statusLabel.setText(BackupRestoreMessages.task_status_canceled);
                appendMessage(ErrorMessages.error_canceled);
            } else {
                log.debug("Database task failed", error);
                statusLabel.setText(BackupRestoreMessages.task_status_failed);
                String errorText = getErrorText(error);
                appendMessage(errorText);
                // The stack trace (with class names) only on demand, for bug reports
                errorDetailsButton.setError(errorText, error);
            }
            pageList.setEnabled(true);
            okButton.setEnabled(true);
            scriptButton.setEnabled(true);
            cancelButton.setEnabled(true);
            if (error instanceof CanceledChangesException partial) {
                canceledInPart(partial.getAppliedCount());
            } else {
                runFailed(error);
            }
        }
    }

    /**
     * Whether the error of a run the user canceled is that cancel. A lost connection is not, nor is a commit whose answer
     * never came: the changes may be saved.
     */
    private boolean isCancel(@NotNull Throwable error) {
        return error instanceof CanceledChangesException
            || !DBCUnansweredCommitException.isCauseOf(error) && DBExecUtils.isExecutionCanceled(container.getDataSource(), error);
    }

    private void cancelOrClose() {
        if (runningJob != null) {
            cancelButton.setEnabled(false);
            statusLabel.setText(BackupRestoreMessages.task_status_canceling);
            runningJob.cancelByUser();
            return;
        }
        dispose();
    }

    private void cancelFailed(@NotNull Throwable error) {
        if (runningJob == null) {
            return;
        }
        cancelButton.setEnabled(true);
        statusLabel.setText(BackupRestoreMessages.task_status_executing);
        appendMessage(NLS.bind(CoreMessages.progress_cancel_failed, ErrorText.describe(error)));
    }

    //////////////////////////////////////////////////////////
    // Layout helpers for the pages

    /**
     * A page body: rows of label + control from the top, the rest of the height empty.
     */
    static final class FormPanel extends JPanel {
        private final GridBagConstraints constraints = new GridBagConstraints();

        FormPanel() {
            super(new GridBagLayout());
            constraints.gridy = 0;
            constraints.insets = new Insets(0, 0, 8, 8);
            constraints.anchor = GridBagConstraints.WEST;
        }

        /**
         * A section title (with a gap above unless it is the first row).
         */
        void addSection(@NotNull String title) {
            JLabel label = new JLabel(title);
            label.putClientProperty(FlatClientProperties.STYLE_CLASS, "semibold"); //$NON-NLS-1$
            if (constraints.gridy > 0) {
                label.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
            }
            addFull(label);
        }

        void addRow(@NotNull String label, @NotNull JComponent control) {
            constraints.gridx = 0;
            constraints.gridwidth = 1;
            constraints.weightx = 0;
            constraints.fill = GridBagConstraints.NONE;
            JLabel labelComponent = new JLabel(label);
            labelComponent.setLabelFor(control);
            add(labelComponent, constraints);
            constraints.gridx = 1;
            constraints.weightx = 1;
            constraints.fill = GridBagConstraints.HORIZONTAL;
            add(control, constraints);
            constraints.gridy++;
        }

        void addFull(@NotNull JComponent component) {
            constraints.gridx = 0;
            constraints.gridwidth = 2;
            constraints.weightx = 1;
            constraints.fill = GridBagConstraints.HORIZONTAL;
            add(component, constraints);
            constraints.gridy++;
        }

        /**
         * A component that takes the remaining height (a table).
         */
        void addFiller(@NotNull JComponent component) {
            constraints.gridx = 0;
            constraints.gridwidth = 2;
            constraints.weightx = 1;
            constraints.weighty = 1;
            constraints.fill = GridBagConstraints.BOTH;
            add(component, constraints);
            constraints.weighty = 0;
            constraints.gridy++;
        }

        /**
         * Ends the form: the rest of the height stays empty.
         */
        void finish() {
            constraints.gridx = 0;
            constraints.gridwidth = 2;
            constraints.weighty = 1;
            add(Box.createGlue(), constraints);
        }

        /**
         * A secondary-colored note that wraps at the page width (a label would cut long Korean sentences off), at spaces
         * only ({@link WrappingNote.MessageArea}: Swing's word wrap broke Korean words).
         */
        @NotNull
        static JTextArea note(@NotNull String text) {
            JTextArea area = new WrappingNote.MessageArea(text) {
                private int laidOutHeight = -1;

                @Override
                public Dimension getPreferredSize() {
                    // Width comes from the form column; the height follows the width it was given
                    return new Dimension(1, super.getPreferredSize().height);
                }

                @Override
                public void setBounds(int x, int y, int width, int height) {
                    super.setBounds(x, y, width, height);
                    // Wrapping at the new width changes the height: lay the form out again once
                    int wanted = super.getPreferredSize().height;
                    if (wanted != height && wanted != laidOutHeight) {
                        laidOutHeight = wanted;
                        SwingUtilities.invokeLater(this::revalidate);
                    }
                }
            };
            area.setEditable(false);
            area.setFocusable(false);
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
            area.setOpaque(false);
            area.setBorder(BorderFactory.createEmptyBorder());
            area.setFont(UIManager.getFont("Label.font")); //$NON-NLS-1$
            area.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            return area;
        }
    }
}
