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
import com.seizia.chromite.model.update.UpdateService;
import com.seizia.chromite.model.update.UpdateStep;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.UpdateMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The updater's place in the main window: one button at the right of the title bar (the menu bar, which FlatLaf
 * embeds into the title bar; with the macOS screen menu bar, after the progress), and the download progress at the right of
 * the status bar.
 *
 * 설계: Turbrix 데스크톱의 화면(#579, #583, #585 사용자 결정)을 따른다. 상태는 모델({@link UpdateService})이 정하고
 * 이 클래스는 보이기만 한다.
 * <ul>
 *     <li>받는 동안: 상태 표시줄 오른쪽에 "새 버전 X 받는 중 (n%)"과 막대, 제목 표시줄에 단추 "새 버전 X". 누르면 메뉴 대신
 *     업데이트 진행 창({@link UpdateProgress})이 받기를 보인다(Turbrix #747).</li>
 *     <li>받아서 확인함: 단추 "새 버전 X · 다시 시작". 누르면 메뉴 [지금 다시 시작] [업데이트 내용].</li>
 *     <li>알리기만(설치 프로그램으로 설치하지 않은 복사본): 단추 "새 버전 X". 메뉴 [받는 곳 열기] [업데이트 내용].</li>
 *     <li>확인 실패: 경고 단추 "업데이트 파일 확인 실패". 설명(회사 보안 장비가 내려받기를 막을 수 있음)은 단추의 툴팁과
 *     메뉴 첫 줄이고, 메뉴는 [다시 시도] [알림 끄기]다. 끈 실패는 보이지 않는다.</li>
 * </ul>
 * [지금 다시 시작]은 창 닫기와 같은 정상 종료 경로를 탄다({@code WINDOW_CLOSING}을 보내 {@code MainFrame.requestExit}가
 * 저장 안 한 편집기와 커밋하지 않은 트랜잭션을 묻게 한다). 사용자가 취소하면 창이 남고 다시 시작 요청도 지운다.
 * 설치는 앱이 끝난 뒤 도우미가 한다({@code ChromiteSwingApplication}이 {@link UpdateService#applyAtExit}를 부른다).
 *
 * 진행 글자는 상태 표시줄의 다른 글자와 같은 본문 글자 색(text.primary)이고, 상태 표시줄이 활성 쿼리 창 연결 색으로 칠해져 그 색 위에서
 * 읽히지 않으면 쿼리 창 칸과 같은 대비 색이다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/auto-update.md)
 * - 2026-11-08 받는 동안 제목 표시줄 단추가 업데이트 진행 창을 엶, 열린 창이 상태를 따라감 (docs/chromite/auto-update.md "업데이트 진행 창")
 * - 2026-11-08 진행 글자가 연결 색으로 칠한 상태 표시줄 위의 대비 색을 따름(앱 변경 #2) (docs/chromite/swing-frontend.md "상태 표시줄의 쿼리 창 칸")
 * - 2026-11-09 macOS 화면 메뉴 막대에는 메뉴만 보이므로 단추를 상태 표시줄 오른쪽 끝, 진행 옆에 둠({@link MacOSScreenMenuBar#isEnabled()},
 *   앱 변경 #27). Windows는 그대로 (docs/chromite/mac-ui.md)
 * - 2026-11-09 모든 사용자 설치의 "받아서 확인함" 툴팁: [지금 다시 시작]과 관리자 확인으로 설치 (docs/chromite/auto-update.md "관리자 권한으로 설치")
 * - 2026-11-12 진행 글자를 보조 글자 색에서 본문 글자 색으로(앱 변경 #55: 다크 테마 상태 표시줄 글자가 잘 보이지 않음)
 *   (docs/chromite/design-spec.md "적용 현황 — 글자 선명도와 대비")
 * - 2026-11-13 실패 메뉴의 설명을 HTML 라벨 대신 {@link WrappingNote}로: Swing 줄 바꿈이 한국어 낱말 가운데서 끊었다(앱 변경 #90,
 *   docs/chromite/swing-options.md "HTML 라벨 안내")
 * - 2027-01-02 "받아서 확인함" 툴팁이 언제 설치되는지를 모델의 판단으로 고름({@link #describeReady}), 옵션에서도 다시 시작({@link #restart})
 *   (작업 1442, docs/chromite/auto-update.md "파일에서 업데이트")
 * - 2027-01-02 회사 폴더에서 업데이트하는 PC: [받는 곳 열기] 대신 [폴더 열기], 실패 문구가 폴더를 말함 (작업 1444, docs/chromite/auto-update.md "회사 폴더")
 */
final class UpdateUi {

    private static volatile boolean restartRequested;

    private final JFrame frame;
    private final UpdateService service;
    private final JButton titleButton = new JButton();
    private final JLabel progressLabel;
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JPanel progressPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
    private final UpdateService.Listener listener;
    @NotNull
    private UpdateService.State shown;

    private UpdateUi(@NotNull JFrame frame, @NotNull JPanel statusBar) {
        this.frame = frame;
        this.service = UpdateService.getInstance();
        this.shown = service.getState();

        titleButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        titleButton.setFocusable(false);
        titleButton.setVisible(false);
        titleButton.addActionListener(e -> showMenu());
        JMenuBar menuBar = frame.getJMenuBar();
        if (menuBar != null && !MacOSScreenMenuBar.isEnabled()) {
            // Components after a glue sit at the right end of the menu bar, in the title bar when FlatLaf embeds it there
            menuBar.add(Box.createHorizontalGlue());
            menuBar.add(titleButton);
        }

        progressLabel = new JLabel() {
            /**
             * The theme's text color, or the contrast color while the status bar is painted in a query window connection's
             * color the theme's text is unreadable on ({@link MainFrame#STATUS_BAR_FOREGROUND_KEY}). Read when painting: the
             * band color changes without a theme change.
             */
            @Override
            public Color getForeground() {
                Color band = statusBar == null ? null : (Color) statusBar.getClientProperty(MainFrame.STATUS_BAR_FOREGROUND_KEY);
                return band != null ? band : super.getForeground();
            }
        };
        progressBar.setPreferredSize(new Dimension(UIScale.scale(120), UIScale.scale(4)));
        progressPanel.setOpaque(false);
        progressPanel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, UIScale.scale(12)));
        progressPanel.add(progressLabel);
        progressPanel.add(progressBar);
        progressPanel.setVisible(false);
        JPanel progressHolder = new JPanel(new GridBagLayout());
        progressHolder.setOpaque(false);
        progressHolder.add(progressPanel);
        if (MacOSScreenMenuBar.isEnabled()) {
            // The macOS screen menu bar shows menus only: the button goes after the progress, at the right end of the status bar
            progressHolder.add(titleButton);
        }
        statusBar.add(progressHolder, BorderLayout.EAST);

        listener = state -> SwingUtilities.invokeLater(() -> show(state));
        service.addListener(listener);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                service.removeListener(listener);
            }
        });
        show(service.getState());
    }

    /**
     * Puts the update button into the main window's menu bar (macOS screen menu bar: its status bar) and the progress into its
     * status bar, and starts the updater (its first check comes 10 s later).
     */
    static void install(@NotNull JFrame frame, @NotNull JPanel statusBar) {
        new UpdateUi(frame, statusBar);
        UpdateService.getInstance().start();
    }

    /**
     * Whether the main window closed because of [Restart now].
     */
    static boolean isRestartRequested() {
        return restartRequested;
    }

    /**
     * The words of a failed check.
     */
    @NotNull
    static String describeStep(@Nullable UpdateStep step) {
        if (step == null) {
            return UpdateMessages.update_step_checker;
        }
        return switch (step) {
            case SIZE -> UpdateMessages.update_step_size;
            case SHA256 -> UpdateMessages.update_step_sha256;
            case CHECKER -> UpdateMessages.update_step_checker;
            case SIGNATURE -> UpdateMessages.update_step_signature;
            case TRUST -> UpdateMessages.update_step_trust;
            case PUBLISHER -> UpdateMessages.update_step_publisher;
            case TIMESTAMP -> UpdateMessages.update_step_timestamp;
            case PRODUCT -> UpdateMessages.update_step_product;
            case VERSION -> UpdateMessages.update_step_version;
            case EXTRACT -> UpdateMessages.update_step_extract;
            case NOTARIZATION -> UpdateMessages.update_step_notarization;
        };
    }

    /**
     * The text that says when the version that is ready is installed.
     *
     * @param atClose  at a restart or a plain close
     * @param restart  only with [Restart now]
     * @param allUsers only with [Restart now], after the administrator prompt
     */
    @NotNull
    static String describeReady(@NotNull String atClose, @NotNull String restart, @NotNull String allUsers) {
        UpdateService service = UpdateService.getInstance();
        return service.isAllUsers() ? allUsers : service.isAppliedAtClose() ? atClose : restart;
    }

    private void show(@NotNull UpdateService.State state) {
        shown = state;
        UpdateService.InstallFailure installFailure = service.getInstallFailure();
        if (installFailure != null && frame.isShowing()) {
            // The update applied at the last end did not install: told once (the first check, 10 s after the start,
            // brings a state change if the window was not shown yet)
            service.acknowledgeInstallFailure();
            NotificationToast.show(frame, UpdateMessages.update_install_failed_title,
                NLS.bind(UpdateMessages.update_install_failed_message, installFailure.version(), installFailure.code()),
                NotificationToast.Kind.WARNING, null);
        }
        String version = state.version() != null ? state.version() : ""; //$NON-NLS-1$
        boolean downloading = state.phase() == UpdateService.Phase.DOWNLOADING;
        progressPanel.setVisible(downloading);
        if (downloading) {
            progressLabel.setText(NLS.bind(UpdateMessages.update_downloading, version, state.progress()));
            progressBar.setValue(state.progress());
        }
        switch (state.phase()) {
            case DOWNLOADING -> showButton(NLS.bind(UpdateMessages.update_button_available, version),
                UpdateMessages.update_window_head_downloading, "foreground: $Component.linkColor"); //$NON-NLS-1$
            case READY -> showButton(NLS.bind(UpdateMessages.update_button_ready, version),
                NLS.bind(describeReady(UpdateMessages.update_button_ready_tip, UpdateMessages.update_button_ready_tip_restart,
                    UpdateMessages.update_button_ready_tip_all_users), version), "foreground: $Component.linkColor"); //$NON-NLS-1$
            case AVAILABLE -> showButton(NLS.bind(UpdateMessages.update_button_available, version),
                NLS.bind(service.getSource().folder() == null ? UpdateMessages.update_button_available_tip
                    : UpdateMessages.update_available_folder, version), "foreground: $Component.linkColor"); //$NON-NLS-1$
            case FAILED -> {
                if (state.dismissed()) {
                    titleButton.setVisible(false);
                } else {
                    showButton(UpdateMessages.update_button_failed, failureMessage(state), "foreground: $Chromite.status.error"); //$NON-NLS-1$
                }
            }
            default -> titleButton.setVisible(false);
        }
        progressPanel.revalidate();
        Container buttonParent = titleButton.getParent();
        if (buttonParent != null) {
            buttonParent.revalidate();
            buttonParent.repaint();
        }
        // An update window opened from the button follows the state
        UpdateProgress.updaterChanged();
    }

    private void showButton(@NotNull String text, @NotNull String tip, @NotNull String style) {
        titleButton.setText(text);
        titleButton.setToolTipText(tip);
        titleButton.putClientProperty(FlatClientProperties.STYLE, style);
        titleButton.setVisible(true);
    }

    @NotNull
    private String failureMessage(@NotNull UpdateService.State state) {
        return NLS.bind(service.getSource().folder() == null ? UpdateMessages.update_failed_message
            : UpdateMessages.update_failed_folder_message, state.version(), describeStep(state.step()));
    }

    private void showMenu() {
        UpdateService.State state = shown;
        JPopupMenu menu = new JPopupMenu();
        switch (state.phase()) {
            case DOWNLOADING -> {
                // No menu: the update window shows the download
                UpdateProgress.openFromButton(frame, () -> restart(frame));
                return;
            }
            case READY -> {
                menu.add(item(UpdateMessages.update_restart_now, () -> restart(frame)));
                addNotes(menu, state);
            }
            case AVAILABLE -> {
                Path company = service.getSource().folder();
                menu.add(company != null ? item(UpdateMessages.update_open_folder, () -> openFolder(company))
                    : item(UpdateMessages.update_open_download_page, () -> openUrl(service.getOrigin().toString() + "/"))); //$NON-NLS-1$
                addNotes(menu, state);
            }
            case FAILED -> {
                // The explanation is the first line of the menu (not clickable). It wraps at spaces only (an HTML label broke
                // Korean words), at most as wide as the HTML label was (280 CSS px, which Swing's HTML draws 1.3 times as wide)
                JTextArea message = new WrappingNote(failureMessage(state), UIScale.scale(364));
                message.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
                menu.add(message);
                menu.addSeparator();
                menu.add(item(UpdateMessages.update_try_again, service::checkNow));
                menu.add(item(UpdateMessages.update_dismiss, service::dismiss));
            }
            default -> {
                return;
            }
        }
        menu.show(titleButton, 0, titleButton.getHeight());
    }

    private void addNotes(@NotNull JPopupMenu menu, @NotNull UpdateService.State state) {
        String notes = state.notesUrl();
        if (notes != null) {
            menu.add(item(UpdateMessages.update_whats_new, () -> openUrl(notes)));
        }
    }

    @NotNull
    private static JMenuItem item(@NotNull String text, @NotNull Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> action.run());
        return item;
    }

    /**
     * [Restart now]: the window's normal close, which asks about unsaved editors and open transactions first.
     */
    static void restart(@NotNull Window frame) {
        restartRequested = true;
        frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
        if (frame.isDisplayable()) {
            // The user cancelled the close
            restartRequested = false;
        }
    }

    /**
     * Opens the company's folder, and nothing but a folder. Not on the EDT: a share can take long to answer.
     */
    private void openFolder(@NotNull Path folder) {
        Thread t = new Thread(() -> {
            if (Files.isDirectory(folder)) {
                DBWorkbench.getPlatformUI().executeShellProgram(folder.toString());
            } else {
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(frame,
                    new WrappingNote(UpdateMessages.update_options_unreachable_folder + "\n" + folder, UIScale.scale(480)), //$NON-NLS-1$
                    GeneralUtils.getProductName(), JOptionPane.WARNING_MESSAGE));
            }
        }, "Chromite update folder"); //$NON-NLS-1$
        t.setDaemon(true);
        t.start();
    }

    private static void openUrl(@NotNull String url) {
        DBWorkbench.getPlatformUI().executeShellProgram(url);
    }
}
