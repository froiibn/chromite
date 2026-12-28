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

import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.registry.confirmation.ConfirmationConstants;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;

/**
 * 확인 질문의 기억한 답: 질문마다 묻는지를 SWT 확인 대화상자와 같은 키({@code com.seizia.chromite.core.confirm.<id>})와 값으로
 * 플랫폼 설정 저장소에 둔다. 가벼운 질문(끝내기, 드라이버 파일 다운로드)의 "다시 묻지 않음"과 Options의 끄고 켜기가 이 클래스를 쓴다.
 *
 * 설계:
 * <ul>
 *     <li>값: SWT {@code ConfirmationDialog}는 "다시 묻지 않음"을 켠 채 예를 고르면 {@code always}, 아니요를 고르면 {@code never}를
 *     썼고 그 밖의 값(비어 있음, {@code prompt})은 물었다. 여기서는 {@code always}와 {@code never}를 모두 "묻지 않고 계속"으로 읽는다.
 *     SWT 끝내기도 {@code never}를 {@code always}처럼 읽었다({@code closeOpenEditors}, "NEVER doesn't make sense for Exit
 *     confirmation"). 기억한 "아니요"가 끝내기나 다운로드를 말없이 막으면 사용자가 왜 안 되는지 알 수 없으므로, 이 클래스는 계속하는
 *     답({@code always})만 쓰고 취소는 기억하지 않는다.</li>
 *     <li>키를 새로 만들지 않고 SWT 확인 등록의 id({@code exit}, {@code driver_download})를 그대로 쓴다. 키 머리는 모델에 남은
 *     {@link ConfirmationConstants#CONFIRM_PREF_KEY_PREFIX}다(SWT {@code ChromitePreferences.CONFIRM_EXIT} 등은 SWT 번들과 함께 지워짐).</li>
 *     <li>트랜잭션 질문(커밋 / 롤백 / 취소)과 위험한 SQL 질문에는 "다시 묻지 않음"을 두지 않는다(사용자 결정 D8). 위험한 SQL의
 *     켜고 끄기({@link SqlExecutionSafety})는 같은 값 규칙을 쓰려고 {@link #isAsking}, {@link #setAsking}만 쓴다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: 끝내기 질문, 드라이버 다운로드의 "다시 묻지 않음", Options의 되돌리기
 *   (앱 변경 384, 결정 D8·D9, docs/chromite/connection-lifecycle.md "끝내기 질문과 다시 묻지 않음")
 * - 2026-12-29 {@link #isAskingAnswer}: 설정 파일의 답도 같은 규칙으로 읽음 (작업 1177, docs/chromite/settings-transfer.md)
 */
final class ConfirmationAnswers {

    /**
     * "Exit Chromite?" (SWT confirmation id {@code exit}).
     */
    static final String EXIT = ConfirmationConstants.CONFIRM_PREF_KEY_PREFIX + "exit"; //$NON-NLS-1$
    /**
     * "Download driver files now?" (SWT confirmation id {@code driver_download}).
     */
    static final String DRIVER_DOWNLOAD = ConfirmationConstants.CONFIRM_PREF_KEY_PREFIX + "driver_download"; //$NON-NLS-1$

    // Values of the SWT confirmation toggle (JFace MessageDialogWithToggle)
    private static final String ALWAYS = "always"; //$NON-NLS-1$
    private static final String NEVER = "never"; //$NON-NLS-1$
    private static final String PROMPT = "prompt"; //$NON-NLS-1$

    private ConfirmationAnswers() {
    }

    /**
     * Whether the question of this key is asked (no answer remembered).
     */
    static boolean isAsking(@NotNull String key) {
        return isAskingAnswer(getPreferences().getString(key));
    }

    /**
     * Whether a question with this stored answer is asked.
     */
    static boolean isAskingAnswer(@Nullable String value) {
        return !ALWAYS.equals(value) && !NEVER.equals(value);
    }

    /**
     * Asks the question again ({@code true}) or goes on without asking ({@code false}); saved at once.
     */
    static void setAsking(@NotNull String key, boolean ask) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(key, ask ? PROMPT : ALWAYS);
        PrefUtils.savePreferenceStore(preferences);
    }

    /**
     * EDT. Asks with a "Don't ask again" check box under the message, unless the answer was remembered. Only the action
     * is remembered (the box is ignored on Cancel, Esc and the window's close).
     *
     * @param message       the text (lines split at line breaks) or component, as {@link JOptionPane} takes it
     * @param cancelDefault Cancel is the default button (Enter does not run the action)
     * @return {@code true} to go on with the action
     */
    static boolean confirm(
        @Nullable Component parent,
        @NotNull String key,
        @NotNull Object message,
        @NotNull String title,
        int messageType,
        @NotNull String actionLabel,
        boolean cancelDefault
    ) {
        if (!isAsking(key)) {
            return true;
        }
        JCheckBox dontAskAgain = new JCheckBox(CoreMessages.common_dont_ask_again);
        Object[] options = {actionLabel, CoreMessages.common_cancel};
        int choice = JOptionPane.showOptionDialog(parent, new Object[]{message, dontAskAgain}, title, JOptionPane.DEFAULT_OPTION,
            messageType, null, options, cancelDefault ? options[1] : options[0]);
        if (choice != 0) {
            return false;
        }
        if (dontAskAgain.isSelected()) {
            setAsking(key, false);
        }
        return true;
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        return DBWorkbench.getPlatform().getPreferenceStore();
    }
}
