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

import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.ui.swing.internal.SettingsMessages;
import org.jkiss.code.NotNull;

import javax.swing.*;
import java.awt.*;
import java.util.Collection;
import java.util.List;

/**
 * Tools &gt; Options &gt; Notifications: SWT's Notifications page ({@code PrefPageNotifications}) without the per-notification
 * table and the sound file.
 *
 * 설계: 정보 알림 표시, 닫힘 시간, 작업 완료 소리는 SWT와 같은 모델 키를 쓰고 {@link NotificationToast}가 알림을 띄우거나 닫거나
 * 소리를 낼 때마다 읽는다. 기본값은 {@link NotificationToast#getPreferences}가 정한다(정보 알림 켬, 6초, 소리 없음: 이 설정이 생기기 전의 동작).
 * 정보 알림을 꺼도 경고·오류 알림은 끌 수 없다(사용자 결정 D10). 그래서 닫힘 시간은 정보 알림을 꺼도 쓸 수 있다(경고·오류도 그보다 일찍 닫히지 않음).
 * 소리 크기 키({@code notifications.soundVolume})는 두지 않는다: SWT도 소리 파일에만 썼고 JDK의 시스템 소리에는 크기가 없다.
 * 오래 걸린 작업 알림(네이티브 도구 작업이 기준보다 오래 걸리면 {@link SwingSystemAgent}가 띄움)의 키와 기본값(켬, 30초)은 그 클래스의 것을 쓴다.
 * 커밋·롤백 뒤 알림(결정 D4, SWT Transactions 페이지의 "Show transaction end notification")은 SWT와 같은 모델 키
 * ({@code transaction.show.notifications}, 모델 기본값 켬)를 쓰고 {@link SwingIdleTransactionService}가 사용자가 고른 커밋·롤백이 끝날 때
 * 연결의 저장소에서 읽는다. 정보 알림이라 정보 알림을 끄면 보이지 않으므로 그때는 이 칸을 끈다.
 * 모두 쓸 때 읽으므로 바로 적용된다.
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/swing-options.md "남은 키 (2026-11-08 오후)")
 * - 2026-11-12 저장은 읽는 방식(설정 없음 = 켬, 30초)과 비교: 새 작업 공간에서 끄기가 저장되지 않고 기본값이 늘 다시 쓰이던 것
 *   (앱 변경 #59, docs/chromite/swing-options.md "옵션 화면 모양과 저장 (#59)")
 * - 2026-12-15 정보 알림 표시, 닫힘 시간(초), 작업이 끝나면 소리(앱 변경 379, 결정 D10, docs/chromite/swing-notifications.md)
 * - 2026-12-15 커밋·롤백 뒤 알림(앱 변경 392 P29, 결정 D4, docs/chromite/transactions.md "커밋·롤백 뒤 알림")
 */
final class NotificationsOptionsPage extends SettingsPage {

    private static final int MAX_CLOSE_DELAY_SECONDS = 600;

    private final JCheckBox infoBox = new JCheckBox(SettingsMessages.notify_info);
    private final JSpinner closeDelaySpinner = new JSpinner(new SpinnerNumberModel(1, 1, MAX_CLOSE_DELAY_SECONDS, 1));
    private final JCheckBox soundBox = new JCheckBox(SettingsMessages.notify_sound);
    private final JCheckBox txnEndBox = new JCheckBox(SettingsMessages.notify_txn_end);
    private final JCheckBox notifyBox = new JCheckBox(SettingsMessages.notify_long);
    private final JSpinner timeoutSpinner = new JSpinner(new SpinnerNumberModel(1, 0, 86400, 5));

    NotificationsOptionsPage() {
        soundBox.setToolTipText(SettingsMessages.notify_sound_tip);
        txnEndBox.setToolTipText(SettingsMessages.notify_txn_end_tip);
        notifyBox.setToolTipText(SettingsMessages.notify_long_tip);
        infoBox.addActionListener(e -> updateEnablement());
        notifyBox.addActionListener(e -> updateEnablement());
        JPanel form = new JPanel(new GridBagLayout());
        int row = OptionsDialog.addSection(form, 0, SettingsMessages.notify_tab);
        row = OptionsDialog.addRow(form, row, null, infoBox, SettingsMessages.notify_info_hint);
        row = OptionsDialog.addRow(form, row, SettingsMessages.notify_close_delay, closeDelaySpinner, null);
        row = OptionsDialog.addRow(form, row, null, soundBox, null);
        row = OptionsDialog.addRow(form, row, null, txnEndBox, null);
        row = OptionsDialog.addRow(form, row, null, notifyBox, null);
        OptionsDialog.addRow(form, row, SettingsMessages.notify_timeout, timeoutSpinner, null);
        add(OptionsDialog.wrapPage(form), BorderLayout.CENTER);
        load(NotificationToast.getPreferences());
    }

    @NotNull
    @Override
    String getTitle() {
        return SettingsMessages.notify_tab;
    }

    @NotNull
    @Override
    Collection<String> getKeys() {
        return List.of(ModelPreferences.NOTIFICATIONS_ENABLED, ModelPreferences.NOTIFICATIONS_CLOSE_DELAY_TIMEOUT,
            ModelPreferences.NOTIFICATIONS_SOUND_ENABLED, ModelPreferences.TRANSACTIONS_SHOW_NOTIFICATIONS,
            SwingSystemAgent.PREF_LONG_OPERATION_NOTIFY, SwingSystemAgent.PREF_LONG_OPERATION_TIMEOUT);
    }

    @Override
    void load(@NotNull DBPPreferenceStore store) {
        infoBox.setSelected(NotificationToast.isInformationShown(store));
        closeDelaySpinner.setValue(getCloseDelaySeconds(store));
        soundBox.setSelected(NotificationToast.isCompletionSound(store));
        txnEndBox.setSelected(store.getBoolean(ModelPreferences.TRANSACTIONS_SHOW_NOTIFICATIONS));
        notifyBox.setSelected(SwingSystemAgent.isLongOperationNotify(store));
        timeoutSpinner.setValue((int) Math.clamp(SwingSystemAgent.getLongOperationTimeout(store), 0, 86400));
        updateEnablement();
    }

    @Override
    void save(@NotNull Writer writer) {
        DBPPreferenceStore store = writer.getStore();
        // The notice keys have registered defaults (NotificationToast.getPreferences), so typed values read back as written
        boolean info = infoBox.isSelected();
        if (writer.isOverride() || info != NotificationToast.isInformationShown(store)) {
            store.setValue(ModelPreferences.NOTIFICATIONS_ENABLED, info);
            writer.markChanged();
        }
        // Seconds on screen, milliseconds in the key (as SWT): compared in seconds, so a value set elsewhere in milliseconds
        // is not counted as a change only because it is shown rounded
        int closeDelay = ((Number) closeDelaySpinner.getValue()).intValue();
        if (writer.isOverride() || closeDelay != getCloseDelaySeconds(store)) {
            store.setValue(ModelPreferences.NOTIFICATIONS_CLOSE_DELAY_TIMEOUT, closeDelay * 1000L);
            writer.markChanged();
        }
        boolean sound = soundBox.isSelected();
        if (writer.isOverride() || sound != NotificationToast.isCompletionSound(store)) {
            store.setValue(ModelPreferences.NOTIFICATIONS_SOUND_ENABLED, sound);
            writer.markChanged();
        }
        // The model registers the default (on), so a typed value reads back as written
        writer.setBoolean(ModelPreferences.TRANSACTIONS_SHOW_NOTIFICATIONS, txnEndBox.isSelected());
        // Long task keys: compared with the values as they are read (no default is registered for the keys: an unset key reads
        // as on and 30 s), not with getBoolean/getLong of an unset key (false, 0): otherwise "off" on a new workspace was never
        // written and the unchanged defaults were written on every save. "Off" is written as text: the store drops a boolean
        // equal to the unregistered default (false), and an unset key reads as on.
        boolean notify = notifyBox.isSelected();
        if (writer.isOverride() || notify != SwingSystemAgent.isLongOperationNotify(store)) {
            store.setValue(SwingSystemAgent.PREF_LONG_OPERATION_NOTIFY, String.valueOf(notify));
            writer.markChanged();
        }
        long timeout = ((Number) timeoutSpinner.getValue()).longValue();
        if (writer.isOverride() || timeout != SwingSystemAgent.getLongOperationTimeout(store)) {
            store.setValue(SwingSystemAgent.PREF_LONG_OPERATION_TIMEOUT, timeout);
            writer.markChanged();
        }
    }

    @Override
    void updateEnablement() {
        // It is an information notice: hidden while information notices are off
        txnEndBox.setEnabled(infoBox.isSelected());
        timeoutSpinner.setEnabled(notifyBox.isSelected());
    }

    private static int getCloseDelaySeconds(@NotNull DBPPreferenceStore store) {
        return (int) Math.clamp(Math.round(NotificationToast.getCloseDelay(store) / 1000.0), 1, MAX_CLOSE_DELAY_SECONDS);
    }
}
