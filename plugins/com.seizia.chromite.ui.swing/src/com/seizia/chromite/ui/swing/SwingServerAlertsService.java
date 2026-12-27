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
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.admin.alerts.BlockedSessionsAlert;
import com.seizia.chromite.model.admin.alerts.UIServiceServerAlerts;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.ui.swing.internal.ServerAlertMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Swing side of the server alerts ({@code BlockedSessionsCheck}): the notices in the corner of the main window.
 *
 * 설계:
 * <ul>
 *     <li>차단 알림은 닫을 때까지 남고 단추는 하나다. 보통은 Activity Monitor의 잠금 탭을 열고, 막는 것이 열린 트랜잭션이 있는 자기 쿼리 창이면 그 창으로
 *     간다: 그 창에서 커밋하거나 롤백하면 풀린다. 알림은 세션도 트랜잭션도 끝내지 않는다.</li>
 *     <li>연결 이름은 제목이 아니라 본문에 둔다. 제목은 한 줄이라 긴 이름이 잘린다.</li>
 *     <li>알림을 쓸 수 없다는 알림(권한 없음, 쉼, 실패)은 연결마다 마지막 하나만 둔다. 권한을 주는 문은 고를 수 없는 글이라 복사 단추를 둔다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 816, docs/chromite/server-alerts.md)
 */
public class SwingServerAlertsService implements UIServiceServerAlerts {

    private static final Log log = Log.getLog(SwingServerAlertsService.class);

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss"); //$NON-NLS-1$
    private static final DateTimeFormatter DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"); //$NON-NLS-1$

    // EDT only: the shown notices of each connection
    private final Map<DBPDataSourceContainer, NotificationToast> blockedSessions = new IdentityHashMap<>();
    private final Map<DBPDataSourceContainer, NotificationToast> states = new IdentityHashMap<>();

    @Override
    public void showBlockedSessions(@NotNull BlockedSessionsAlert alert) {
        SwingUtilities.invokeLater(() -> {
            DBPDataSourceContainer container = alert.container();
            dismiss(blockedSessions, container);
            if (!(SwingIdleTransactionService.findMainFrame() instanceof MainFrame frame)) {
                alert.closed().run();
                return;
            }
            SqlEditorPanel window = findQueryWindow(frame, alert.ownContext());
            String message = NLS.bind(ServerAlertMessages.blocked_message, new Object[]{
                container.getName(), describeBlocker(alert, window), alert.blockedCount(), formatTime(alert.since())});
            if (alert.otherBlockers() > 0) {
                message += "\n" + NLS.bind(ServerAlertMessages.blocked_more, alert.otherBlockers()); //$NON-NLS-1$
            }
            log.info("Blocked sessions: " + message); //$NON-NLS-1$
            Runnable closed = () -> {
                blockedSessions.remove(container);
                alert.closed().run();
            };
            boolean toWindow = window != null && hasOpenTransaction(alert.ownContext());
            Action action = createAction(toWindow ? ServerAlertMessages.blocked_show_window : ServerAlertMessages.blocked_show_locks, () -> {
                closed.run();
                // Looked for again: the window may have been closed or got another session meanwhile
                SqlEditorPanel current = toWindow ? findQueryWindow(frame, alert.ownContext()) : null;
                if (current != null) {
                    frame.showQueryWindow(current);
                } else {
                    frame.showCurrentLocks(container);
                }
            });
            blockedSessions.put(container, NotificationToast.showWithActions(frame, ServerAlertMessages.blocked_title, message,
                NotificationToast.Kind.WARNING, List.of(action), closed));
        });
    }

    @Override
    public void closeBlockedSessions(@NotNull DBPDataSourceContainer container, boolean over) {
        SwingUtilities.invokeLater(() -> {
            boolean shown = dismiss(blockedSessions, container);
            JFrame frame = SwingIdleTransactionService.findMainFrame();
            if (shown && over && frame != null) {
                NotificationToast.show(frame, ServerAlertMessages.over_title,
                    NLS.bind(ServerAlertMessages.over_message, container.getName()), NotificationToast.Kind.INFO, null);
            }
        });
    }

    @Override
    public void showMissingRight(@NotNull DBPDataSourceContainer container, @NotNull String grant) {
        showState(container, NLS.bind(ServerAlertMessages.right_message, container.getName(), grant),
            List.of(createAction(ServerAlertMessages.right_copy,
                () -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(grant), null))));
    }

    @Override
    public void showPaused(@NotNull DBPDataSourceContainer container, @Nullable Throwable error) {
        String message = NLS.bind(ServerAlertMessages.paused_message, container.getName());
        showState(container, error == null ? message : message + "\n" + ErrorText.describeLine(error), List.of()); //$NON-NLS-1$
    }

    @Override
    public void showFailing(@NotNull DBPDataSourceContainer container, @Nullable Throwable error) {
        showState(container, error == null ? NLS.bind(ServerAlertMessages.failing_no_answer, container.getName())
            : NLS.bind(ServerAlertMessages.failing_message, container.getName()) + "\n" + ErrorText.describeLine(error), //$NON-NLS-1$
            List.of());
    }

    @Override
    public void closeProblem(@NotNull DBPDataSourceContainer container) {
        SwingUtilities.invokeLater(() -> dismiss(states, container));
    }

    private void showState(@NotNull DBPDataSourceContainer container, @NotNull String message, @NotNull List<Action> actions) {
        SwingUtilities.invokeLater(() -> {
            dismiss(states, container);
            JFrame frame = SwingIdleTransactionService.findMainFrame();
            if (frame != null) {
                log.info("Server alerts: " + message); //$NON-NLS-1$
                states.put(container, NotificationToast.showWithActions(frame, ServerAlertMessages.state_title, message,
                    NotificationToast.Kind.WARNING, actions, () -> states.remove(container)));
            }
        });
    }

    /**
     * @return whether the notice was still shown
     */
    private static boolean dismiss(@NotNull Map<DBPDataSourceContainer, NotificationToast> toasts, @NotNull DBPDataSourceContainer container) {
        NotificationToast toast = toasts.remove(container);
        if (toast == null) {
            return false;
        }
        toast.dismiss();
        return true;
    }

    @NotNull
    private static String describeBlocker(@NotNull BlockedSessionsAlert alert, @Nullable SqlEditorPanel window) {
        if (window != null) {
            return NLS.bind(ServerAlertMessages.blocker_window, window.getFileName(), alert.blocker());
        }
        if (alert.ownContext() != null) {
            return NLS.bind(ServerAlertMessages.blocker_own_session, alert.ownContext().getContextName(), alert.blocker());
        }
        return alert.blockerLogin() == null ? NLS.bind(ServerAlertMessages.blocker_session, alert.blocker())
            : NLS.bind(ServerAlertMessages.blocker_session_login, alert.blocker(), alert.blockerLogin());
    }

    @Nullable
    private static SqlEditorPanel findQueryWindow(@NotNull MainFrame frame, @Nullable DBCExecutionContext context) {
        if (context != null) {
            for (SqlEditorPanel editor : frame.getQueryWindows()) {
                if (editor.getExecutionContext() == context) {
                    return editor;
                }
            }
        }
        return null;
    }

    private static boolean hasOpenTransaction(@NotNull DBCExecutionContext context) {
        return QMUtils.isTransactionActive(context) || QMUtils.getTransactionState(context).isOpen();
    }

    @NotNull
    private static String formatTime(long time) {
        ZonedDateTime value = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault());
        return (value.toLocalDate().equals(LocalDate.now()) ? TIME_FORMAT : DATE_TIME_FORMAT).format(value);
    }

    @NotNull
    private static Action createAction(@NotNull String name, @NotNull Runnable runnable) {
        return new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                runnable.run();
            }
        };
    }
}
