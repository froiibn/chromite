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

import com.formdev.flatlaf.ui.FlatComboBoxUI;

import javax.swing.*;
import javax.swing.plaf.ComponentUI;
import javax.swing.plaf.basic.BasicComboBoxEditor;

/**
 * 콤보 UI: 직접 입력하는 콤보의 글 칸이 테마를 바꿔도 그대로 남게 한다.
 *
 * 설계: Swing의 기본 콤보 UI는 테마를 바꿀 때 자기가 만든 편집기({@code UIResource})를 버리고({@code setEditor(null)}) 새로 만든다. 그래서 글 칸에 붙인
 * 리스너와 잡아 둔 글 칸은 버려진 칸을 가리키고, 아직 입력을 끝내지 않은 글은 사라진다. 편집기가 {@code null}이 되는 순간의 알림을 받은 코드가 예외를 내면 그 창은
 * 반만 새 테마가 되고, 그 콤보는 편집기를 잃어 다음 테마 변경도 모두 실패한다. 화면마다 새 칸을 다시 찾지 않고 UI에서 고쳐 모든 콤보에 적용한다: 편집기가
 * {@code UIResource}가 아니면 Swing은 그것을 버리지 않는다. 다시 설치할 때 Swing이 고른 항목을 칸에 다시 쓰는 것은 막는다({@link TextEditor#setItem}).
 * 색, 글꼴, 안쪽 여백은 UI가 다시 설치될 때 글 칸에 다시 준다({@code FlatComboBoxUI.configureEditor}).
 * Look and Feel의 {@code ComboBoxUI}로 등록한다({@link ChromiteLightLaf#getDefaults()}, {@link ChromiteDarkLaf#getDefaults()}).
 * {@code UIDefaults.getUI}가 리플렉션으로 {@link #createUI}를 부르므로 public이다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: 라이브러리 쿼리를 연 뒤 테마를 바꾸면 나던 NullPointerException, 연결 대화상자의 서버 이름·DB 칸이 비던 문제
 *   (작업 734, docs/chromite/swing-frontend.md "테마를 바꿀 때의 콤보 글 칸")
 */
public class ChromiteComboBoxUI extends FlatComboBoxUI {

    private boolean installing;

    public static ComponentUI createUI(JComponent c) {
        return new ChromiteComboBoxUI();
    }

    /**
     * Registers this UI in the look and feel defaults (as {@link ChromiteTabbedPaneUI#install}).
     */
    static void install(UIDefaults defaults) {
        defaults.put("ComboBoxUI", ChromiteComboBoxUI.class.getName()); //$NON-NLS-1$
        defaults.put(ChromiteComboBoxUI.class.getName(), ChromiteComboBoxUI.class);
    }

    @Override
    public void installUI(JComponent c) {
        installing = true;
        try {
            super.installUI(c);
        } finally {
            installing = false;
        }
    }

    @Override
    public void uninstallUI(JComponent c) {
        if (comboBox.getEditor() instanceof TextEditor editor && editor.getEditorComponent().hasFocus()) {
            // As the basic UI does for its own editor: the focus returns to the text field with the new UI
            comboBox.requestFocusInWindow();
        }
        super.uninstallUI(c);
    }

    @Override
    protected ComboBoxEditor createEditor() {
        return new TextEditor();
    }

    @Override
    protected void configureEditor() {
        TextEditor kept = installing && comboBox.getEditor() instanceof TextEditor editor ? editor : null;
        if (kept != null) {
            kept.keepText = true;
        }
        try {
            super.configureEditor();
        } finally {
            if (kept != null) {
                kept.keepText = false;
            }
        }
    }

    /**
     * The basic editor, but not a {@code UIResource}: the combo keeps it when its UI is replaced.
     */
    private static final class TextEditor extends BasicComboBoxEditor {
        private boolean keepText;

        /**
         * Not while a new UI takes the editor over: the text may be typed and not taken as the selected item yet.
         */
        @Override
        public void setItem(Object item) {
            if (!keepText) {
                super.setItem(item);
            }
        }
    }
}
