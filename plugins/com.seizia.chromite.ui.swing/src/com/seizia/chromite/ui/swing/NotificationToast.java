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
import com.formdev.flatlaf.ui.FlatLineBorder;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * 메인 창 오른쪽 아래에 잠깐 떠 있는 알림(토스트).
 *
 * 설계: {@code DBPPlatformUI.showNotification}은 백그라운드 작업이 결과를 알릴 때 쓰므로 모달 대화상자로 막으면 안 된다
 * (SWT 버전도 비모달 알림 팝업을 쓴다). 별도 창 대신 메인 창의 레이어 창({@link JLayeredPane#POPUP_LAYER})에 올려
 * 포커스를 빼앗지 않고 창과 함께 움직이게 했다. 여러 알림은 위로 쌓이고, 일정 시간 뒤 사라진다(오류는 더 오래).
 * 알림을 누르면 {@code feedback} 동작(있으면)을 실행하고 닫는다. 모든 메서드는 EDT에서 호출한다.
 *
 * 변경 이력:
 * - 2026-11-06 B단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — B단계")
 * - 2026-11-06 새 토스트가 창 높이만큼 크게 그려지던 문제: 줄 바꿈 글 상자의 너비가 정해지기 전에 선호 높이를 재던 것을
 *   토스트를 먼저 배치한 뒤 재도록 고침 (docs/chromite/swing-frontend.md)
 * - 2026-11-06 화면 문구를 CoreMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 답 단추가 있는 알림({@link #showWithActions}): 시간이 지나도 사라지지 않고, 단추나 ×를 누르거나 연 쪽이
 *   {@link #dismiss}할 때까지 남는다. 유휴 트랜잭션 알림(커밋/롤백/열어 두기)과 자동 롤백 알림이 쓴다. 자리를 비운 사이 사라지면
 *   돌아온 사용자가 볼 수 없기 때문이다 (docs/chromite/idle-transactions.md)
 * - 2026-11-07 닫을 때까지 남는 단순 알림({@link #showUntilClosed}): 모델 알림 중 경고·오류(유휴 연결 닫힘, 다시 연결 실패)가 쓴다
 *   (docs/chromite/idle-transactions.md "모델 알림")
 * - 2026-12-15 알림 설정(Tools &gt; Options &gt; Notifications, 앱 변경 379, 결정 D10): 정보 알림 끄기({@link #show}에서 정보만 거름,
 *   경고·오류와 답 단추·닫을 때까지 남는 알림은 거르지 않음), 닫힘 시간(정보는 그 시간, 경고·오류는 그보다 짧지 않게),
 *   작업 완료 소리({@link #playCompletionSound}). 키는 SWT와 같은 모델 키이고, 기본값은 이 제품의 전 동작(정보 6초, 소리 없음)을
 *   지키도록 {@link #getPreferences}가 모델 기본값(10초, 소리 켬)을 바꿔 둔다 (docs/chromite/swing-notifications.md)
 * - 2026-12-15 × 단추의 화면 낭독기용 이름 "닫기"(앱 변경 415, P27, docs/chromite/swing-frontend.md "아이콘 단추의 접근성 이름")
 */
final class NotificationToast extends JPanel {

    enum Kind {
        INFO("OptionPane.informationIcon", 6_000), //$NON-NLS-1$
        WARNING("OptionPane.warningIcon", 8_000), //$NON-NLS-1$
        ERROR("OptionPane.errorIcon", 12_000); //$NON-NLS-1$

        private final String iconKey;
        // INFO: the default of the close delay setting. WARNING, ERROR: the least time they stay, whatever the setting
        private final int displayMillis;

        Kind(@NotNull String iconKey, int displayMillis) {
            this.iconKey = iconKey;
            this.displayMillis = displayMillis;
        }
    }

    private static final Log log = Log.getLog(NotificationToast.class);

    // Two finishes reported together (a native tool's long task notice and its saved task's notice) sound once
    private static final long SOUND_REPEAT_MILLIS = 2_000;
    private static long lastSoundTime;
    private static volatile boolean defaultsSet;

    private static final int MARGIN = 12;
    private static final int GAP = 8;
    private static final int WIDTH = 360;
    private static final String TOASTS_PROPERTY = "chromite.notificationToasts"; //$NON-NLS-1$

    private final JRootPane rootPane;
    private final Timer closeTimer;
    private final boolean persistent;

    /**
     * @param actions   answer buttons below the message; each closes the toast, then runs
     * @param dismissed run when the user closes a persistent toast with ×
     */
    private NotificationToast(
        @NotNull JRootPane rootPane,
        @NotNull String title,
        @Nullable String message,
        @NotNull Kind kind,
        @Nullable Runnable feedback,
        @NotNull List<? extends Action> actions,
        boolean persistent,
        @Nullable Runnable dismissed
    ) {
        super(new BorderLayout(10, 4));
        this.rootPane = rootPane;
        this.persistent = persistent;
        setBorder(BorderFactory.createCompoundBorder(
            new FlatLineBorder(new Insets(0, 0, 0, 0), UIManager.getColor("Component.borderColor"), 1, 10), //$NON-NLS-1$
            BorderFactory.createEmptyBorder(10, 12, 10, 8)));
        // Rounded background matching the rounded border (FlatLaf panel style)
        putClientProperty(FlatClientProperties.STYLE, "arc: 10"); //$NON-NLS-1$

        JLabel titleLabel = new JLabel(title);
        titleLabel.putClientProperty(FlatClientProperties.STYLE_CLASS, "semibold"); //$NON-NLS-1$
        JButton closeButton = new JButton("×"); //$NON-NLS-1$
        // A screen reader reads "Close" (the tool window × button's name), not the sign
        closeButton.getAccessibleContext().setAccessibleName(CoreMessages.toolwindow_close);
        closeButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        closeButton.setFocusable(false);
        closeButton.addActionListener(e -> {
            close();
            if (dismissed != null) {
                dismissed.run();
            }
        });

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(titleLabel, BorderLayout.CENTER);
        header.add(closeButton, BorderLayout.EAST);

        JPanel text = new JPanel(new BorderLayout(0, 4));
        text.setOpaque(false);
        text.add(header, BorderLayout.NORTH);
        if (!CommonUtils.isEmpty(message)) {
            JTextArea messageArea = new JTextArea(message);
            messageArea.setEditable(false);
            messageArea.setFocusable(false);
            messageArea.setOpaque(false);
            messageArea.setLineWrap(true);
            messageArea.setWrapStyleWord(true);
            messageArea.setFont(UIManager.getFont("Label.font")); //$NON-NLS-1$
            messageArea.setBorder(null);
            messageArea.setRows(Math.min(4, Math.max(1, message.length() / 45 + 1)));
            text.add(messageArea, BorderLayout.CENTER);
            if (feedback != null) {
                messageArea.addMouseListener(createFeedbackListener(feedback));
            }
        }
        if (!actions.isEmpty()) {
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            buttons.setOpaque(false);
            for (Action action : actions) {
                if (buttons.getComponentCount() > 0) {
                    buttons.add(Box.createHorizontalStrut(6));
                }
                JButton button = new JButton(action);
                button.addActionListener(e -> close());
                buttons.add(button);
            }
            text.add(buttons, BorderLayout.SOUTH);
        }
        add(new JLabel(UIManager.getIcon(kind.iconKey)), BorderLayout.WEST);
        add(text, BorderLayout.CENTER);
        if (feedback != null) {
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(CoreMessages.toast_click_details);
            addMouseListener(createFeedbackListener(feedback));
        }

        closeTimer = new Timer(getDisplayMillis(kind), e -> close());
        closeTimer.setRepeats(false);
    }

    /**
     * Shows a notification in the lower right corner of the frame. An information notice is not shown when information
     * notices are turned off (Options &gt; Notifications); warnings and errors are always shown.
     */
    static void show(
        @NotNull JFrame frame,
        @NotNull String title,
        @Nullable String message,
        @NotNull Kind kind,
        @Nullable Runnable feedback
    ) {
        if (kind == Kind.INFO && !isInformationShown(getPreferences())) {
            return;
        }
        display(frame, new NotificationToast(frame.getRootPane(), title, message, kind, feedback, List.of(), false, null));
    }

    /**
     * Shows a notification that stays until the user closes it with × or clicks it (which runs {@code feedback}).
     */
    static void showUntilClosed(
        @NotNull JFrame frame,
        @NotNull String title,
        @Nullable String message,
        @NotNull Kind kind,
        @Nullable Runnable feedback
    ) {
        display(frame, new NotificationToast(frame.getRootPane(), title, message, kind, feedback, List.of(), true, null));
    }

    /**
     * Shows a notification that stays until the user presses one of its buttons or ×, or the caller dismisses it.
     *
     * @param actions   answer buttons (may be empty); a button closes the toast, then runs its action
     * @param dismissed run when the user closes the toast with ×
     */
    @NotNull
    static NotificationToast showWithActions(
        @NotNull JFrame frame,
        @NotNull String title,
        @Nullable String message,
        @NotNull Kind kind,
        @NotNull List<? extends Action> actions,
        @Nullable Runnable dismissed
    ) {
        return display(frame, new NotificationToast(frame.getRootPane(), title, message, kind, null, actions, true, dismissed));
    }

    @NotNull
    private static NotificationToast display(@NotNull JFrame frame, @NotNull NotificationToast toast) {
        JRootPane rootPane = frame.getRootPane();
        List<NotificationToast> toasts = getToasts(rootPane);
        toasts.add(toast);
        rootPane.getLayeredPane().add(toast, JLayeredPane.POPUP_LAYER);
        layoutToasts(rootPane);
        if (!toast.persistent) {
            toast.closeTimer.start();
        }
        return toast;
    }

    /**
     * Closes the toast without running anything (its question is no longer current).
     */
    void dismiss() {
        close();
    }

    /**
     * The platform settings with this product's defaults of the notice keys. The model registers SWT's defaults (10 s, sound on);
     * this product showed an information notice for 6 s and played no sound before the settings existed, and keeps doing so
     * until the user changes them. Declared on first use, because Tools &gt; Options may read the keys before any notice.
     */
    @NotNull
    static DBPPreferenceStore getPreferences() {
        DBPPreferenceStore store = DBWorkbench.getPlatform().getPreferenceStore();
        if (!defaultsSet) {
            store.setDefault(ModelPreferences.NOTIFICATIONS_CLOSE_DELAY_TIMEOUT, (long) Kind.INFO.displayMillis);
            store.setDefault(ModelPreferences.NOTIFICATIONS_SOUND_ENABLED, false);
            defaultsSet = true;
        }
        return store;
    }

    static boolean isInformationShown(@NotNull DBPPreferenceStore store) {
        return store.getBoolean(ModelPreferences.NOTIFICATIONS_ENABLED);
    }

    /**
     * How long an information notice stays, in milliseconds (at least one second).
     */
    static long getCloseDelay(@NotNull DBPPreferenceStore store) {
        return Math.max(1_000, store.getLong(ModelPreferences.NOTIFICATIONS_CLOSE_DELAY_TIMEOUT));
    }

    static boolean isCompletionSound(@NotNull DBPPreferenceStore store) {
        return store.getBoolean(ModelPreferences.NOTIFICATIONS_SOUND_ENABLED);
    }

    /**
     * An information notice stays for the set time; a warning or an error never closes sooner than that, nor sooner than its
     * own time (they matter more and were never shorter).
     */
    private static int getDisplayMillis(@NotNull Kind kind) {
        long delay = Math.min(Integer.MAX_VALUE, getCloseDelay(getPreferences()));
        return kind == Kind.INFO ? (int) delay : (int) Math.max(kind.displayMillis, delay);
    }

    /**
     * Plays the system sound when long work has finished (a saved task, a data transfer, a long task notice), if turned on in
     * Options &gt; Notifications. The JDK's beep is what the SWT product played (its "System beep"); no sound file is shipped.
     * Call on the EDT.
     */
    static void playCompletionSound() {
        if (!isCompletionSound(getPreferences())) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastSoundTime < SOUND_REPEAT_MILLIS) {
            return;
        }
        lastSoundTime = now;
        log.debug("Completion sound"); //$NON-NLS-1$
        Toolkit.getDefaultToolkit().beep();
    }

    @NotNull
    private MouseAdapter createFeedbackListener(@NotNull Runnable feedback) {
        return new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                close();
                feedback.run();
            }
        };
    }

    private void close() {
        closeTimer.stop();
        if (getToasts(rootPane).remove(this)) {
            JLayeredPane layeredPane = rootPane.getLayeredPane();
            layeredPane.remove(this);
            layeredPane.repaint(getBounds());
            layoutToasts(rootPane);
        }
    }

    /**
     * The open toasts of a frame, newest last. Kept as a client property of the root pane, together with
     * the listener that moves them when the frame is resized.
     */
    @NotNull
    @SuppressWarnings("unchecked")
    private static List<NotificationToast> getToasts(@NotNull JRootPane rootPane) {
        Object toasts = rootPane.getClientProperty(TOASTS_PROPERTY);
        if (toasts == null) {
            toasts = new ArrayList<NotificationToast>();
            rootPane.putClientProperty(TOASTS_PROPERTY, toasts);
            rootPane.getLayeredPane().addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    layoutToasts(rootPane);
                }
            });
        }
        return (List<NotificationToast>) toasts;
    }

    /**
     * Stacks the toasts upwards from the lower right corner (newest at the bottom).
     */
    private static void layoutToasts(@NotNull JRootPane rootPane) {
        JLayeredPane layeredPane = rootPane.getLayeredPane();
        List<NotificationToast> toasts = getToasts(rootPane);
        int bottom = layeredPane.getHeight() - MARGIN - getStatusBarHeight(rootPane);
        for (int i = toasts.size() - 1; i >= 0; i--) {
            NotificationToast toast = toasts.get(i);
            // The wrapped message's preferred height follows its current width: lay the toast out at its width first.
            // A new toast has never been laid out, and a message area without a width wraps after every few characters
            // (a toast almost as tall as the window).
            toast.setSize(WIDTH, Short.MAX_VALUE);
            toast.validate();
            Dimension size = toast.getPreferredSize();
            toast.setBounds(layeredPane.getWidth() - WIDTH - MARGIN, bottom - size.height, WIDTH, size.height);
            toast.validate();
            bottom -= size.height + GAP;
        }
        layeredPane.repaint();
    }

    private static int getStatusBarHeight(@NotNull JRootPane rootPane) {
        if (rootPane.getContentPane() instanceof JComponent content && content.getLayout() instanceof BorderLayout layout) {
            Component statusBar = layout.getLayoutComponent(BorderLayout.SOUTH);
            return statusBar == null ? 0 : statusBar.getHeight();
        }
        return 0;
    }
}
