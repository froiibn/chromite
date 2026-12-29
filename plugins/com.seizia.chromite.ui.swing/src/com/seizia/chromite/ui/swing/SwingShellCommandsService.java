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
import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.preferences.ConfirmedShellCommandsStore;
import com.seizia.chromite.model.runtime.DBRShellCommandLine;
import com.seizia.chromite.runtime.ui.UIServiceShellCommands;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ShellCommandMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.InvocationTargetException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Asks the user before a shell command from saved settings runs ({@link UIServiceShellCommands}): connection events,
 * the password command auth model and the data transfer "execute process" step.
 *
 * 설계: SWT 제품은 {@code com.seizia.chromite.core}의 {@code UIServiceShellCommandsImpl}({@code ConfirmShellCommandDialog})이
 * 이 일을 했는데 Swing 제품에는 그 번들이 없어서 명령이 승인 없이 실행됐다(docs/chromite/swt-parity/A-platform.md S4).
 * 그래서 같은 서비스를 {@code plugin.xml}의 {@code com.seizia.chromite.service} 확장으로 등록한다.
 * <ul>
 *     <li>대화상자: 정확한 명령(고정폭, 읽기 전용, 고칠 수 없음)과 변수를 푼 명령, 작업 폴더, 호출부가 준 문맥(프로젝트, 연결, 이벤트)을 보인다.
 *     Run Once / Always Allow / Cancel. 기본 단추는 Cancel이다(Enter나 창 닫기로 실행되지 않게).</li>
 *     <li>Always Allow: {@link ConfirmedShellCommandsStore}에 승인 범위(연결)·작업 폴더·명령과 변수의 값으로 기억한다. 범위가 없으면
 *     (데이터 전송 단계) 이 단추를 보이지 않는다. SWT는 승인하면 항상 기억했고 연결을 가리지 않았다.</li>
 *     <li>Cancel: 예외를 던진다. 호출부는 명령을 실행하지 않고 그 작업(연결, 연결 끊기, 데이터 전송 단계)을 멈춘다.</li>
 *     <li>호출 스레드(대개 연결 Job)는 답할 때까지 기다린다. 이벤트 스레드에서 부르면 바로 묻는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/shell-command-approval.md)
 * - 2026-11-08 문단·값 칸 만들기를 패키지 안에 공개: 초기화 SQL·SQLite 확장 승인({@link ExecutionApprovalDialog})이 같은 모양을 씀
 *   (docs/chromite/connection-lifecycle.md)
 * - 2026-11-12 예약 실행({@link UnattendedRuns})에서는 묻지 않음: 그 작업 자신의 명령은 일정을 켠 것을 동의로 보고 실행하고, 그 밖의 명령은
 *   "항상 허용"이 없으면 실행이 그 명령과 함께 실패한다(앱 변경 #104, docs/chromite/task-scheduling.md "무인 실행")
 * - 2026-11-13 문단({@link #createNote})을 HTML 라벨 대신 {@link WrappingNote}로: Swing 줄 바꿈이 한국어 낱말 가운데서 끊었다
 *   (셸 명령 승인과 {@link ExecutionApprovalDialog}, 앱 변경 #90, docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2026-12-27 질문의 주인이 진행 창이 되지 않게 함: 진행 창이 끝나면 답하기 전에 함께 닫혔다 (작업 843,
 *   docs/chromite/cancel-busy-connection.md "창이 일보다 먼저 닫힘")
 * - 2026-12-29 변수가 있으면 풀린 명령도 보임(비밀은 가림), 숨은 문자를 드러냄, 값을 기억할 수 없으면 Always Allow를 보이지 않음
 *   (작업 1176, docs/chromite/shell-command-approval.md "변수")
 */
public class SwingShellCommandsService implements UIServiceShellCommands {

    private static final Log log = Log.getLog(SwingShellCommandsService.class);

    private static final int MAX_COMMAND_COLUMNS = 80;
    private static final int MAX_COMMAND_ROWS = 8;
    // The width of the HTML label the notes were before (520 CSS px, which Swing's HTML draws 1.3 times as wide)
    private static final int NOTE_WIDTH = 676;

    private enum Answer {
        RUN_ONCE,
        ALWAYS,
        CANCEL
    }

    @Override
    public void validateByUser(
        @NotNull DBRShellCommandLine command,
        @Nullable String approvalScope,
        @NotNull Map<String, String> approvalContext
    ) throws DBException {
        String commandText = UIServiceShellCommands.getCommandText(command.getCommand());
        if (commandText.isEmpty()) {
            // Nothing that could run
            return;
        }
        ConfirmedShellCommandsStore store = ConfirmedShellCommandsStore.getInstance();
        if (approvalScope != null && store.isApproved(approvalScope, command)) {
            return;
        }
        String resolvedText = command.isResolved() ? toText(command.getShownArguments()) : null;
        if (UnattendedRuns.acceptTaskCommand(approvalScope, resolvedText != null ? resolvedText : commandText)) {
            return;
        }
        UnattendedRuns.refuseQuestion(ShellCommandMessages.shell_cmd_title, commandText);
        boolean canRemember = approvalScope != null && store.canRemember(command);
        switch (ask(commandText, resolvedText, command.getCommand().getWorkingDirectory(), canRemember, approvalContext)) {
            case RUN_ONCE -> {
            }
            case ALWAYS -> store.approve(approvalScope, command);
            case CANCEL -> throw new DBException("Shell command was not approved (" + String.join(", ", approvalContext.values())
                + "): " + commandText);
        }
    }

    @NotNull
    private static Answer ask(
        @NotNull String commandText,
        @Nullable String resolvedText,
        @Nullable String workingDirectory,
        boolean canRemember,
        @NotNull Map<String, String> approvalContext
    ) {
        AtomicInteger choice = new AtomicInteger(-1);
        Object[] options = canRemember
            ? new Object[]{ShellCommandMessages.shell_cmd_run_once, ShellCommandMessages.shell_cmd_always, CoreMessages.common_cancel}
            : new Object[]{ShellCommandMessages.shell_cmd_run_once, CoreMessages.common_cancel};
        Runnable task = () -> choice.set(JOptionPane.showOptionDialog(
            // Parent: the focused window, so that the question appears over the dialog that started the connection
            ProgressDialog.getOwnerWindow(),
            createMessage(commandText, resolvedText, workingDirectory, canRemember, approvalContext),
            ShellCommandMessages.shell_cmd_title,
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            options,
            options[options.length - 1]));
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(task);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Answer.CANCEL;
            } catch (InvocationTargetException e) {
                log.error("Error asking for shell command approval", e.getTargetException());
                return Answer.CANCEL;
            }
        }
        return switch (choice.get()) {
            case 0 -> Answer.RUN_ONCE;
            case 1 -> canRemember ? Answer.ALWAYS : Answer.CANCEL;
            default -> Answer.CANCEL;
        };
    }

    @NotNull
    private static JComponent createMessage(
        @NotNull String commandText,
        @Nullable String resolvedText,
        @Nullable String workingDirectory,
        boolean canRemember,
        @NotNull Map<String, String> approvalContext
    ) {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = 0;
        gc.gridwidth = 2;
        gc.anchor = GridBagConstraints.WEST;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.insets = new Insets(0, 0, 10, 0);
        panel.add(createNote(ShellCommandMessages.shell_cmd_message), gc);

        Map<String, String> rows = new LinkedHashMap<>(approvalContext);
        if (!CommonUtils.isEmpty(workingDirectory)) {
            rows.put(ShellCommandMessages.shell_cmd_working_directory, workingDirectory);
        }
        gc.gridwidth = 1;
        gc.insets = new Insets(0, 0, 4, 10);
        for (Map.Entry<String, String> row : rows.entrySet()) {
            gc.gridy++;
            gc.gridx = 0;
            gc.weightx = 0;
            gc.fill = GridBagConstraints.NONE;
            panel.add(new JLabel(row.getKey() + ":"), gc); //$NON-NLS-1$
            gc.gridx = 1;
            gc.weightx = 1;
            gc.fill = GridBagConstraints.HORIZONTAL;
            panel.add(createValue(HiddenCharacters.escape(row.getValue())), gc);
        }

        addCommand(panel, gc, ShellCommandMessages.shell_cmd_command, HiddenCharacters.escape(commandText), false);
        if (resolvedText != null) {
            addCommand(panel, gc, ShellCommandMessages.shell_cmd_resolved, resolvedText, true);
        }
        boolean masked = resolvedText != null && resolvedText.contains(DBRShellCommandLine.MASK);

        gc.weighty = 0;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.insets = new Insets(0, 0, 2, 0);
        if (masked) {
            gc.gridy++;
            panel.add(createNote(ShellCommandMessages.shell_cmd_masked_note), gc);
        }
        if (canRemember) {
            gc.gridy++;
            panel.add(createNote(ShellCommandMessages.shell_cmd_always_note), gc);
        }
        gc.gridy++;
        panel.add(createNote(ShellCommandMessages.shell_cmd_cancel_note), gc);
        return panel;
    }

    private static void addCommand(
        @NotNull JPanel panel,
        @NotNull GridBagConstraints gc,
        @NotNull String label,
        @NotNull String commandText,
        boolean wrap
    ) {
        gc.gridy++;
        gc.gridx = 0;
        gc.gridwidth = 2;
        gc.weightx = 1;
        gc.weighty = 0;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.insets = new Insets(8, 0, 4, 0);
        panel.add(new JLabel(label + ":"), gc); //$NON-NLS-1$

        String[] lines = commandText.split("\\R", -1); //$NON-NLS-1$
        int width = 0;
        for (String line : lines) {
            width = Math.max(width, line.length());
        }
        // The resolved command is one line: wrapped, so that no value is out of sight at its end
        int commandRows = Math.min(wrap ? width / MAX_COMMAND_COLUMNS + 1 : lines.length, MAX_COMMAND_ROWS);
        if (!wrap && width > MAX_COMMAND_COLUMNS) {
            // Room for the horizontal scroll bar, so that it does not cover the last line (no wrapping: lines stay exact)
            commandRows++;
        }
        JTextArea commandArea = new JTextArea(commandText, commandRows, Math.min(Math.max(width, 20), MAX_COMMAND_COLUMNS));
        commandArea.setEditable(false);
        commandArea.setLineWrap(wrap);
        commandArea.setFont(EditorFont.get());
        commandArea.setCaretPosition(0);
        gc.gridy++;
        gc.fill = GridBagConstraints.BOTH;
        gc.weighty = 1;
        gc.insets = new Insets(0, 0, 10, 0);
        JScrollPane commandScroll = new JScrollPane(commandArea);
        // GridBagLayout falls back to minimum sizes when the panel gets less than its preferred height; the command must
        // stay fully visible
        commandScroll.setMinimumSize(commandScroll.getPreferredSize());
        panel.add(commandScroll, gc);
    }

    /**
     * The arguments as one line in which each can be told from the next: one with a space or a quote in it, and an empty one,
     * stands in quotes. Passwords in a URL are masked; the secrets of the settings are masked already. The program is shown
     * as it is.
     */
    @NotNull
    private static String toText(@NotNull List<String> arguments) {
        StringBuilder text = new StringBuilder();
        for (String argument : arguments) {
            String shown = HiddenCharacters.escape(text.isEmpty() ? argument : AISecretMask.maskConnectionText(argument))
                .replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            if (!text.isEmpty()) {
                text.append(' ');
            }
            if (shown.isEmpty() || shown.chars().anyMatch(c -> c == '"' || c == '\'' || Character.isSpaceChar(c))) {
                // Backslashes before a quote are doubled, so that the closing quote is seen as one
                text.append('"').append(shown.replaceAll("(\\\\*)\"", "$1$1\\\\\"").replaceAll("(\\\\+)$", "$1$1")).append('"'); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            } else {
                text.append(shown);
            }
        }
        return text.toString();
    }

    /**
     * A paragraph wrapped at a fixed width, at spaces only ({@link WrappingNote}; an HTML label broke Korean words). It
     * reports its wrapped height before layout; a plain wrapping JTextArea does not, which made the dialog too short and
     * squeezed the command box.
     */
    @NotNull
    static JComponent createNote(@NotNull String text) {
        return new WrappingNote(text, NOTE_WIDTH);
    }

    /**
     * Context values (connection name, path) can be long: a borderless read-only field the user can select and copy.
     */
    @NotNull
    static JTextField createValue(@NotNull String value) {
        JTextField field = new JTextField(value);
        field.setEditable(false);
        field.setBorder(null);
        field.setOpaque(false);
        field.setColumns(Math.min(Math.max(value.length(), 20), MAX_COMMAND_COLUMNS));
        field.setCaretPosition(0);
        return field;
    }
}
