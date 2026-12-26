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

import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * The row of a question about a write where the user types the connection's name: the buttons that write stay disabled
 * until the name matches. Shown for a connection type with "Type the connection name before writes"
 * ({@link com.seizia.chromite.model.connection.DBPConnectionType#isTypeNameBeforeWrites()}).
 *
 * 설계:
 * <ul>
 *     <li>쓰기 전에 묻는 대화상자가 여럿이고 모양도 다르다({@link SqlConfirmDialog}, {@link ScriptPreviewDialog}, {@link JOptionPane} 질문, 디버그·추적
 *     시작, Chromite Agent 승인). 규칙(비교, 단추, Enter, 포커스)을 한곳에 두려고 대화상자 대신 단추 위에 놓는 줄 하나를 함께 쓴다.</li>
 *     <li>쓰는 단추는 이 줄만 켜고 끈다. 대화상자 자신의 조건(되돌리기 스크립트를 저장하는 동안)은 {@link #setWriteEnabled}로 받아 함께 본다.
 *     Enter는 정한 단추를 누르는 것이라 단추가 꺼져 있으면 아무 일도 없다. 입력 칸이 Enter를 쓰므로 기본 단추(취소)로 가지 않는다. 쓰는 길이
 *     둘이고 어느 쪽도 당연하지 않은 질문(Chromite Agent의 커밋/롤백)에서는 Enter가 아무 단추도 누르지 않는다.</li>
 *     <li>비교는 앞뒤 공백만 떼고 대소문자까지 같아야 한다. 이름은 화면에 보이는 그대로 입력할 수 있어야 하므로 두 가지만 같게 본다: 한글 자모
 *     결합 방식(같은 글로 보인다)과, 이어진 공백이 하나로 보이는 이름.</li>
 *     <li>긴 이름은 줄을 바꾼다({@link WrappingNote}, HTML로 읽지 않음).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성 (작업 721, docs/chromite/production-protection.md)
 */
final class ConnectionNameRow extends JPanel {

    private static final int LABEL_WIDTH = 380;
    private static final int FIELD_COLUMNS = 18;

    private final List<String> names = new ArrayList<>();
    private final List<JTextField> fields = new ArrayList<>();
    @Nullable
    private final AbstractButton enterButton;
    private final List<AbstractButton> writeButtons = new ArrayList<>();
    private boolean writeEnabled = true;

    /**
     * @param connections  whose names are typed, a line each
     * @param enterButton  the button that writes and that Enter in the field presses; null when Enter presses none
     * @param otherButtons other buttons that write
     */
    ConnectionNameRow(
        @NotNull Collection<DBPDataSourceContainer> connections,
        @Nullable AbstractButton enterButton,
        @NotNull AbstractButton... otherButtons
    ) {
        super(new GridBagLayout());
        this.enterButton = enterButton;
        if (enterButton != null) {
            writeButtons.add(enterButton);
        }
        writeButtons.addAll(Arrays.asList(otherButtons));
        setOpaque(false);
        for (DBPDataSourceContainer connection : connections) {
            addName(connection.getName());
        }
        updateButtons();
    }

    static boolean isRequired(@Nullable DBPDataSourceContainer connection) {
        return connection != null && connection.getConnectionConfiguration().getConnectionType().isTypeNameBeforeWrites();
    }

    private void addName(@NotNull String name) {
        String prompt = NLS.bind(CoreMessages.common_connection_name_prompt, name);
        JTextField field = new JTextField(FIELD_COLUMNS);
        field.setName("connectionName"); //$NON-NLS-1$
        field.getAccessibleContext().setAccessibleName(prompt);
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updateButtons();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updateButtons();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updateButtons();
            }
        });
        field.addActionListener(e -> {
            if (enterButton != null && enterButton.isEnabled()) {
                enterButton.doClick();
            }
        });
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = names.size();
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(c.gridy == 0 ? 0 : 6, 0, 0, 8);
        add(new WrappingNote(prompt, LABEL_WIDTH), c);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(c.gridy == 0 ? 0 : 6, 0, 0, 0);
        add(field, c);
        names.add(name);
        fields.add(field);
    }

    /**
     * Whether the dialog itself allows to write now; the buttons are enabled only with the name typed as well.
     */
    void setWriteEnabled(boolean enabled) {
        writeEnabled = enabled;
        updateButtons();
    }

    void requestFocusInField() {
        fields.getFirst().requestFocusInWindow();
    }

    private void updateButtons() {
        boolean enabled = writeEnabled && isTyped();
        writeButtons.forEach(button -> button.setEnabled(enabled));
    }

    private boolean isTyped() {
        for (int i = 0; i < names.size(); i++) {
            if (!matches(names.get(i), fields.get(i).getText())) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(@NotNull String name, @NotNull String typed) {
        String expected = Normalizer.normalize(name, Normalizer.Form.NFC).strip();
        String actual = Normalizer.normalize(typed, Normalizer.Form.NFC).strip();
        return actual.equals(expected) || actual.equals(CommonUtils.compactWhiteSpaces(expected));
    }
}
