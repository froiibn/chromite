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

import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.text.DefaultCaret;
import java.awt.*;

/**
 * The box "Save an undo script" of a question the app asks before it changes rows, and the line below it that says why there
 * is no script.
 *
 * 설계: 문장의 실행 확인({@link SqlConfirmDialog})과 결과 표의 저장 확인({@link ScriptPreviewDialog})이 함께 쓴다. 고른 값은 앱에 하나이고
 * ({@link UndoScripts#isSaving}), 사용자가 직접 누른 것만 기억한다. 만들 수 없어서 꺼진 확인란은 사용자의 선택이 아니다.
 *
 * 변경 이력:
 * - 2026-12-27 {@link SqlConfirmDialog}에 있던 것을 옮겨 결과 표의 저장도 씀 (작업 766, docs/chromite/undo-script.md "결과 표의 저장")
 * - 2026-12-27 이유를 보일 때 대화상자가 그 줄로 스크롤되지 않음: 작은 화면에서 SQL이 위로 밀려났다 (작업 808)
 */
final class UndoScriptRow extends JPanel {
    // The reason wraps, but a long error or many column names must leave room for the SQL: the rest is in the tooltip
    private static final int MAX_LINE_LENGTH = 600;

    private final JCheckBox box = new JCheckBox(EditorMessages.editor_sql_undo_save);
    // Why there is no script; hidden while there is nothing to say
    private final JTextArea line = new WrappingNote(" "); //$NON-NLS-1$

    /**
     * @param changed runs after the user's own click
     */
    UndoScriptRow(@NotNull Runnable changed) {
        super(new BorderLayout(0, 2));
        box.setSelected(UndoScripts.isSaving());
        box.addActionListener(e -> {
            UndoScripts.setSaving(box.isSelected());
            showLine(null, false);
            changed.run();
        });
        line.setVisible(false);
        // Setting the text would scroll the dialog down to it, away from the SQL
        ((DefaultCaret) line.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        add(box, BorderLayout.NORTH);
        add(line, BorderLayout.CENTER);
    }

    boolean isUndoSelected() {
        return box.isEnabled() && box.isSelected();
    }

    /**
     * Sets the box without remembering it as the user's choice.
     */
    void setBox(boolean enabled, boolean selected) {
        box.setEnabled(enabled);
        box.setSelected(selected);
    }

    void showLine(@Nullable String text, boolean warning) {
        String whole = text == null ? null : text.strip().replaceAll("\\s+", " "); //$NON-NLS-1$ //$NON-NLS-2$
        boolean cut = whole != null && whole.length() > MAX_LINE_LENGTH;
        line.setForeground(UIManager.getColor(
            warning ? "Chromite.status.warningForeground" : "Label.disabledForeground")); //$NON-NLS-1$ //$NON-NLS-2$
        line.setText(cut ? whole.substring(0, GeneralUtils.characterEnd(whole, MAX_LINE_LENGTH)) + "…" : whole); //$NON-NLS-1$
        line.setToolTipText(cut ? whole : null);
        line.setVisible(whole != null);
        Window window = SwingUtilities.getWindowAncestor(this);
        if (window != null) {
            window.validate();
        }
    }
}
