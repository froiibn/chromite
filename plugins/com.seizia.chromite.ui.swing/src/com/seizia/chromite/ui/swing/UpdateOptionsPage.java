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
import com.seizia.chromite.model.update.UpdatePlace;
import com.seizia.chromite.model.update.UpdateService;
import com.seizia.chromite.model.update.UpdateSource;
import com.seizia.chromite.model.update.UpdateStep;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.ui.swing.internal.UpdateMessages;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Tools &gt; Options &gt; Updates: the automatic check switch, the current version and [Check now].
 *
 * 설계: 설정은 업데이트 모델({@link UpdateService#setEnabled})이 업데이트 폴더의 {@code update.json}에 저장한다(작업 공간이 아니라
 * 설치 단위). 자동 확인은 켜고 끄는 토글이라 누를 때 바로 저장한다(Options 저장 표준, 저장할 값이 없어 페이지 아래 줄도 없음).
 * [지금 확인]은 바로 돌고(자동 확인이 꺼져 있어도),
 * 결과는 모델의 상태를 받아 아래 줄에 보인다. [파일에서 업데이트]는 사용자가 고른 파일을 모델에 넘기고, 통과하면 지금 다시 시작할지 묻는다.
 * 통과하지 못한 까닭은 이곳에서만 알린다(제목 표시줄의 실패 단추는 받기를 다시 시도하는 것이다). 확인이 보내는 것(고정된 요청 하나)을 탭에 적어 둔다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/auto-update.md)
 * - 2026-11-09 모든 사용자 설치의 "준비됨" 문구: [지금 다시 시작]과 관리자 확인으로 설치 (docs/chromite/auto-update.md "관리자 권한으로 설치")
 * - 2026-11-12 자동 확인을 누를 때 바로 저장(OK 없앰, 앱 변경 #59, docs/chromite/swing-options.md "옵션 화면 모양과 저장 (#59)")
 * - 2027-01-02 [파일에서 업데이트]. "준비됨" 줄이 언제 설치되는지를 모델의 판단으로 고름 (작업 1442, docs/chromite/auto-update.md "파일에서 업데이트")
 * - 2027-01-02 업데이트가 오는 곳을 말함: 회사 폴더, 또는 정책을 읽을 수 없어 확인하지 않음 (작업 1444, docs/chromite/auto-update.md "회사 폴더")
 */
final class UpdateOptionsPage extends JPanel {

    private final UpdateService service = UpdateService.getInstance();
    private final JCheckBox autoBox = new JCheckBox(UpdateMessages.update_options_auto);
    private final JButton checkButton = new JButton(UpdateMessages.update_options_check_now);
    private final JButton fileButton = new JButton(UpdateMessages.update_options_file);
    private final JLabel statusLabel = new JLabel(" "); //$NON-NLS-1$
    private final JLabel placeLabel = new JLabel();
    private final UpdateService.Listener listener = state -> SwingUtilities.invokeLater(() -> show(state));
    private boolean checkRequested;

    UpdateOptionsPage() {
        super(new BorderLayout());
        UpdateService.State state = service.getState();
        autoBox.setSelected(state.enabled());
        // A toggle: saved when it is clicked (Options save standard)
        autoBox.addActionListener(e -> service.setEnabled(autoBox.isSelected()));
        checkButton.addActionListener(e -> {
            checkRequested = true;
            statusLabel.setText(UpdateMessages.update_options_checking);
            service.checkNow();
        });
        fileButton.setToolTipText(UpdateMessages.update_options_file_tip);
        fileButton.addActionListener(e -> updateFromFile());

        UpdateSource source = service.getSource();
        // Wraps: a folder can be longer than the page is wide, and a label that does not fit takes the space of all other rows
        JTextArea privacyLabel = new WrappingNote(switch (source.kind()) {
            case SITE -> NLS.bind(UpdateMessages.update_options_privacy, service.getOrigin().getHost());
            case FOLDER -> NLS.bind(UpdateMessages.update_options_folder, source.folder());
            case UNKNOWN -> " "; //$NON-NLS-1$
        }, UIScale.scale(560));
        privacyLabel.putClientProperty(FlatClientProperties.STYLE_CLASS, "small"); //$NON-NLS-1$
        privacyLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        placeLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 8, 0);
        c.gridy = 0;
        form.add(autoBox, c);
        c.gridy++;
        c.gridwidth = 1;
        form.add(new JLabel(UpdateMessages.update_options_version), c);
        c.gridx = 1;
        c.insets = new Insets(0, 8, 8, 0);
        form.add(new JLabel(GeneralUtils.getPlainVersion()), c);
        c.gridx = 0;
        c.gridy++;
        c.insets = new Insets(0, 0, 8, 0);
        c.gridwidth = 2;
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.add(checkButton);
        buttons.add(Box.createHorizontalStrut(8));
        buttons.add(fileButton);
        form.add(buttons, c);
        c.gridy++;
        form.add(statusLabel, c);
        c.gridy++;
        c.insets = new Insets(4, 0, 4, 0);
        form.add(placeLabel, c);
        c.gridy++;
        form.add(privacyLabel, c);
        // Takes the free width, so the rows start at the left edge of the tab
        GridBagConstraints filler = new GridBagConstraints();
        filler.gridx = 2;
        filler.gridy = 0;
        filler.weightx = 1;
        form.add(Box.createHorizontalGlue(), filler);

        setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
        add(form, BorderLayout.NORTH);
        show(state);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        service.addListener(listener);
    }

    @Override
    public void removeNotify() {
        service.removeListener(listener);
        super.removeNotify();
    }

    private void show(@NotNull UpdateService.State state) {
        boolean off = state.mode() == UpdatePlace.Mode.OFF;
        boolean unknown = service.getSource().kind() == UpdateSource.Kind.UNKNOWN;
        checkButton.setEnabled(!off && !unknown && !state.checking());
        autoBox.setEnabled(!off && !unknown);
        fileButton.setEnabled(state.mode() == UpdatePlace.Mode.APPLY);
        placeLabel.setText(off ? UpdateMessages.update_options_off
            : unknown ? UpdateMessages.update_options_unknown
            : state.mode() == UpdatePlace.Mode.NOTIFY ? UpdateMessages.update_options_notify : " "); //$NON-NLS-1$
        String text = describe(state);
        if (text != null) {
            statusLabel.setText(text);
        }
    }

    /**
     * [Update from File]: takes the file ({@link UpdateService#receiveFile}), says why not, or asks whether to restart now.
     */
    private void updateFromFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(UpdateMessages.update_file_open_title);
        chooser.setFileFilter(RuntimeUtils.isWindows()
            ? new FileNameExtensionFilter(UpdateMessages.update_file_filter_windows, "exe") //$NON-NLS-1$
            : new FileNameExtensionFilter(UpdateMessages.update_file_filter_mac, "zip")); //$NON-NLS-1$
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) {
            return;
        }
        Path file = chooser.getSelectedFile().toPath();
        UpdateService.FileResult result;
        try {
            result = ProgressDialog.runTask(UpdateMessages.update_file_checking, monitor -> {
                try {
                    return service.receiveFile(file, monitor::isCanceled);
                } catch (UpdateService.NoAnswerException e) {
                    throw new DBException(NLS.bind(UpdateMessages.update_file_not_read, UpdateMessages.update_file_no_answer), e);
                } catch (IOException e) {
                    throw new DBException(NLS.bind(UpdateMessages.update_file_not_read, ErrorText.describeLine(e)), e);
                }
            });
        } catch (DBInterruptedException e) {
            return;
        } catch (DBException e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), UpdateMessages.update_file_title, JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (result.outcome() == UpdateService.FileOutcome.READY) {
            askRestart(NLS.bind(UpdateMessages.update_file_ready, result.version()));
            return;
        }
        String refusal = describeRefusal(result);
        if (refusal != null) {
            JOptionPane.showMessageDialog(this, refusal, UpdateMessages.update_file_title, JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * Why the picked file is not installed; null when the user cancelled.
     */
    @Nullable
    private String describeRefusal(@NotNull UpdateService.FileResult result) {
        return switch (result.outcome()) {
            case OTHER_FILE -> RuntimeUtils.isWindows() ? UpdateMessages.update_file_other_windows : UpdateMessages.update_file_other_mac;
            case SAME_VERSION -> NLS.bind(UpdateMessages.update_file_same, result.version());
            case OLDER_VERSION -> NLS.bind(UpdateMessages.update_file_older, result.version(), GeneralUtils.getPlainVersion());
            case BELOW_READY -> NLS.bind(UpdateMessages.update_file_below_ready, result.version(), service.getState().version());
            case REFUSED -> result.step() == UpdateStep.TRUST ? UpdateMessages.update_file_untrusted
                : NLS.bind(UpdateMessages.update_file_refused, UpdateUi.describeStep(result.step()));
            case READY, CANCELLED -> null;
        };
    }

    private void askRestart(@NotNull String question) {
        String[] options = {UpdateMessages.update_restart_now, UpdateMessages.update_window_later};
        int answer = JOptionPane.showOptionDialog(this, question, UpdateMessages.update_file_title, JOptionPane.YES_NO_OPTION,
            JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        Window dialog = SwingUtilities.getWindowAncestor(this);
        if (answer == 0 && dialog != null && dialog.getOwner() != null) {
            // Options closes first: the questions of the exit belong to the main window. No unsaved change gets lost, as
            // Options asked about those when the user came to this page
            dialog.dispose();
            UpdateUi.restart(dialog.getOwner());
        }
    }

    /**
     * The line under the buttons: what the updater holds, else (after a check asked here) what the check found.
     */
    @Nullable
    private String describe(@NotNull UpdateService.State state) {
        String version = state.version();
        switch (state.phase()) {
            case DOWNLOADING:
                return NLS.bind(UpdateMessages.update_options_downloading, version, state.progress());
            case READY:
                return NLS.bind(UpdateUi.describeReady(UpdateMessages.update_options_ready, UpdateMessages.update_options_ready_restart,
                    UpdateMessages.update_options_ready_all_users), version);
            case AVAILABLE:
                return NLS.bind(service.getSource().folder() == null ? UpdateMessages.update_options_available
                    : UpdateMessages.update_available_folder, version);
            case FAILED:
                return NLS.bind(UpdateMessages.update_options_failed, version, UpdateUi.describeStep(state.step()));
            default:
                break;
        }
        if (state.checking()) {
            return UpdateMessages.update_options_checking;
        }
        if (!checkRequested) {
            return null;
        }
        return switch (state.lastCheck()) {
            case UP_TO_DATE -> UpdateMessages.update_options_up_to_date;
            case UNREACHABLE -> service.getSource().folder() == null ? UpdateMessages.update_options_unreachable
                : UpdateMessages.update_options_unreachable_folder;
            default -> null;
        };
    }
}
