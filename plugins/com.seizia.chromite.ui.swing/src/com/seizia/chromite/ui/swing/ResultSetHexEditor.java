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
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ValueEditMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.DocumentFilter;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 이진 값을 16진수로 고치는 대화상자(SWT {@code ui.editors.hex}의 {@code HexEditControl}).
 *
 * 설계:
 * <ul>
 *     <li>SWT 16진수 편집기는 바이트 칸마다 커서가 움직이는 전용 컨트롤(삽입·덮어쓰기 모드, 찾기·바꾸기)이었다. Swing에는 그런 컨트롤이 없어
 *     16진수 글자를 고치는 글 상자로 했다: 한 줄 16바이트, 왼쪽에 오프셋, 오른쪽에 글자(ASCII) 미리 보기. 글자 편집이라 붙여넣기·지우기·
 *     끼워 넣기가 그대로 되고, 공백과 줄 바꿈은 무시한다.</li>
 *     <li>삽입·덮어쓰기(SWT의 Insert 키): Insert 키가 바꾸고 아래 줄에 지금 방식을 쓴다. 덮어쓰기에서는 입력한 16진수 숫자 하나가 커서 뒤의
 *     다음 숫자(공백·줄 바꿈은 건너뜀)를 바꾼다. 뒤에 숫자가 없으면 덧붙인다. 붙여넣기와 다른 글자는 두 방식 모두 끼워 넣는다.</li>
 *     <li>찾기·바꾸기(SWT {@code FindReplaceDialog}, Ctrl+F·Ctrl+H)는 글자가 아니라 바이트에서 찾는다: 찾을 값은 16진수 바이트나
 *     글자(UTF-8 바이트)다. 그래서 줄 바꿈에 걸친 값도 찾는다. 찾은 바이트는 16진수 글에 표시하고(글 상자에 포커스가 없어도 보이게 강조),
 *     바꾸기·모두 바꾸기는 바이트를 바꾼 뒤 16바이트 줄로 다시 맞춘다. 바꿀 값의 길이가 달라도 된다(바이트가 늘거나 줄어듦).
 *     16진수 글이 읽히지 않으면(잘못된 글자, 홀수 개 숫자) 찾지 않고 그 이유를 쓴다.</li>
 *     <li>오프셋으로 이동(Ctrl+G, SWT "Go to"): 10진수나 0x로 시작하는 16진수 오프셋의 바이트를 표시하고 커서를 그 앞에 둔다.</li>
 *     <li>고치는 동안 0.2초 뒤 글자를 바이트로 읽어 오프셋·미리 보기·바이트 수를 다시 그린다. 16진수가 아닌 글자나 홀수 개 숫자는 아래 줄에
 *     이유를 쓰고 OK를 끈다. 줄 맞춤은 고치는 중에 바꾸지 않는다(커서가 튐). "정리"가 16바이트 줄로 다시 맞춘다.</li>
 *     <li>여는 크기는 값 패널이 읽는 크기({@link ResultSetCellContent#MAX_LOAD_SIZE})까지다. 더 큰 값은 파일 불러오기나 외부 편집기를 쓴다.</li>
 *     <li>OK는 바이트를 돌려주고, 결과 뷰어가 열의 값 처리기로 셀 값을 만든다(파일 불러오기와 같은 길, {@link ResultSetGrid#setCellObject}).
 *     셀만 바뀌므로 OK가 기본 단추다. 읽기 전용 셀은 보기만 한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성: 이진 값 16진수 편집 (docs/chromite/swing-value-editors.md)
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md)
 * - 2026-12-15 찾기·바꾸기(16진수 바이트·글자), 오프셋으로 이동, 삽입·덮어쓰기 (앱 변경 414 P11, docs/chromite/swing-value-editors.md "16진수 편집")
 * - 2026-12-26 테마를 바꾼 뒤에도 찾은 바이트 표시가 보임(작업 734, docs/chromite/swing-frontend.md "테마를 바꿀 때의 콤보 글 칸")
 */
final class ResultSetHexEditor extends JDialog {

    static final int BYTES_PER_LINE = 16;
    private static final int PARSE_DELAY_MS = 200;
    private static final char[] HEX_DIGITS = "0123456789ABCDEF".toCharArray(); //$NON-NLS-1$

    private final JTextArea hexArea = new JTextArea();
    private final JTextArea offsetArea = new JTextArea();
    private final JTextArea textArea = new JTextArea();
    private final JLabel sizeLabel = new JLabel(" "); //$NON-NLS-1$
    private final JLabel errorLabel = new JLabel(" "); //$NON-NLS-1$
    private final JButton okButton = new JButton(CoreMessages.common_ok);
    private final Timer parseTimer;
    private final boolean editable;
    // Find and replace: a row above the bytes, shown by Find (Ctrl+F) or Replace (Ctrl+H)
    private final JPanel findPanel = new JPanel(new GridBagLayout());
    private final JTextField findField = new JTextField(24);
    private final JTextField replaceField = new JTextField(24);
    private final JComboBox<String> findModeCombo = new JComboBox<>(new String[]{
        ValueEditMessages.valueedit_hex_find_hex, ValueEditMessages.valueedit_hex_find_text});
    private final JLabel findStatusLabel = new JLabel(" "); //$NON-NLS-1$
    private final Object matchHighlight;
    /**
     * The bytes found last (offset, length), or -1 when the text changed since or nothing was found.
     */
    private int matchOffset = -1;
    private int matchLength;
    private boolean overwrite;
    private boolean settingText;
    private int shownSize;
    @Nullable
    private byte[] parsed;
    @Nullable
    private byte[] result;

    private ResultSetHexEditor(@NotNull Window owner, @NotNull String columnName, @NotNull byte[] bytes, boolean editable) {
        super(owner, NLS.bind(ValueEditMessages.valueedit_hex_title, columnName), ModalityType.APPLICATION_MODAL);
        this.editable = editable;
        // The code font of the value panel and Messages (design-spec font.code)
        Font font = UIManager.getFont("monospaced.font"); //$NON-NLS-1$
        if (font == null) {
            font = new Font(Font.MONOSPACED, Font.PLAIN, UIManager.getFont("TextArea.font").getSize()); //$NON-NLS-1$
        }
        for (JTextArea area : new JTextArea[]{hexArea, offsetArea, textArea}) {
            area.setFont(font);
        }
        offsetArea.setEditable(false);
        offsetArea.setFocusable(false);
        textArea.setEditable(false);
        offsetArea.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        textArea.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        hexArea.setEditable(editable);
        hexArea.setText(format(bytes));
        hexArea.setCaretPosition(0);
        parseTimer = new Timer(PARSE_DELAY_MS, e -> parse());
        parseTimer.setRepeats(false);
        hexArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                textChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                textChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                parseTimer.restart();
            }
        });
        if (editable && hexArea.getDocument() instanceof AbstractDocument document) {
            document.setDocumentFilter(new OverwriteFilter());
            // Insert switches between inserting and overwriting digits (SWT's Insert key)
            hexArea.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, 0), "chromite.toggleOverwrite"); //$NON-NLS-1$
            hexArea.getActionMap().put("chromite.toggleOverwrite", //$NON-NLS-1$
                ResultSetViewerPanel.createAction("toggleOverwrite", null, this::toggleOverwrite)); //$NON-NLS-1$
        }
        // The bytes found stay marked while the focus is in the find row (a selection shows only with the focus). The area's
        // own highlighter and the mark on it would be replaced by a theme change; the painter follows the selection color
        hexArea.setHighlighter(new DefaultHighlighter());
        Object highlight;
        try {
            highlight = hexArea.getHighlighter().addHighlight(0, 0, new DefaultHighlighter.DefaultHighlightPainter(null));
        } catch (BadLocationException e) {
            highlight = null;
        }
        matchHighlight = highlight;

        // Offsets, hex and the text preview scroll together: one row of three areas in one scroll pane
        JPanel rows = new JPanel(new BorderLayout(12, 0));
        rows.add(offsetArea, BorderLayout.WEST);
        rows.add(hexArea, BorderLayout.CENTER);
        rows.add(textArea, BorderLayout.EAST);
        rows.setBackground(hexArea.getBackground());
        JScrollPane scroll = new JScrollPane(rows);
        FontMetrics metrics = hexArea.getFontMetrics(font);
        scroll.setPreferredSize(new Dimension(metrics.charWidth('0') * (10 + BYTES_PER_LINE * 3 + BYTES_PER_LINE + 8),
            metrics.getHeight() * 18));
        scroll.getVerticalScrollBar().setUnitIncrement(metrics.getHeight());

        errorLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$
        sizeLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        JButton formatButton = new JButton(ValueEditMessages.valueedit_hex_format);
        formatButton.setEnabled(editable);
        formatButton.addActionListener(e -> {
            parse();
            if (parsed != null) {
                hexArea.setText(format(parsed));
                hexArea.setCaretPosition(0);
            }
        });
        okButton.setEnabled(editable);
        okButton.addActionListener(e -> {
            parse();
            if (parsed != null) {
                result = parsed;
                dispose();
            }
        });
        JButton cancelButton = new JButton(CoreMessages.common_cancel);
        cancelButton.addActionListener(e -> dispose());
        Action findAction = ResultSetViewerPanel.createAction(ValueEditMessages.valueedit_hex_find, UiKeys.command(KeyEvent.VK_F),
            () -> showFind(false));
        findAction.putValue(Action.SHORT_DESCRIPTION, UiKeys.format(ValueEditMessages.valueedit_hex_find_tip,
            UiKeys.command(KeyEvent.VK_F), UiKeys.command(KeyEvent.VK_H)));
        Action gotoAction = ResultSetViewerPanel.createAction(ValueEditMessages.valueedit_hex_goto, UiKeys.command(KeyEvent.VK_G),
            this::goToOffset);
        gotoAction.putValue(Action.SHORT_DESCRIPTION, UiKeys.format(ValueEditMessages.valueedit_hex_goto_tip, gotoAction));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(new JButton(findAction));
        buttons.add(new JButton(gotoAction));
        buttons.add(formatButton);
        buttons.add(okButton);
        buttons.add(cancelButton);
        if (editable) {
            sizeLabel.setToolTipText(ValueEditMessages.valueedit_hex_mode_tip);
        }
        JPanel info = new JPanel(new GridLayout(0, 1));
        info.add(sizeLabel);
        info.add(errorLabel);
        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.add(info, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.EAST);
        createFindPanel();
        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        root.add(findPanel, BorderLayout.NORTH);
        root.add(scroll, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        // The cell changes, not the database: OK is the default (Ctrl+Enter, as Enter types a line break), Esc cancels
        getRootPane().registerKeyboardAction(e -> okButton.doClick(), UiKeys.command(KeyEvent.VK_ENTER),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        // Text components bind Ctrl+H to "delete previous character": their own bindings take these keys first
        Action replaceAction = ResultSetViewerPanel.createAction("replace", null, () -> showFind(true)); //$NON-NLS-1$
        for (JComponent target : new JComponent[]{getRootPane(), hexArea, findField, replaceField}) {
            int condition = target == getRootPane() ? JComponent.WHEN_IN_FOCUSED_WINDOW : JComponent.WHEN_FOCUSED;
            target.getInputMap(condition).put(UiKeys.command(KeyEvent.VK_F), "chromite.hexFind"); //$NON-NLS-1$
            target.getInputMap(condition).put(UiKeys.command(KeyEvent.VK_H), "chromite.hexReplace"); //$NON-NLS-1$
            target.getInputMap(condition).put(UiKeys.command(KeyEvent.VK_G), "chromite.hexGoTo"); //$NON-NLS-1$
            target.getActionMap().put("chromite.hexFind", findAction); //$NON-NLS-1$
            target.getActionMap().put("chromite.hexReplace", replaceAction); //$NON-NLS-1$
            target.getActionMap().put("chromite.hexGoTo", gotoAction); //$NON-NLS-1$
        }
        getRootPane().registerKeyboardAction(e -> find(true), KeyStroke.getKeyStroke(KeyEvent.VK_F3, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> find(false), KeyStroke.getKeyStroke(KeyEvent.VK_F3, KeyEvent.SHIFT_DOWN_MASK),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        parse();
        if (!editable) {
            errorLabel.setText(ValueEditMessages.valueedit_hex_read_only);
        }
        pack();
        setLocationRelativeTo(owner);
    }

    /**
     * Shows the editor and waits.
     *
     * @param editable false shows the bytes only
     * @return the edited bytes, or null if canceled (or not editable)
     */
    @Nullable
    static byte[] edit(@NotNull Component parent, @NotNull String columnName, @NotNull byte[] bytes, boolean editable) {
        Window window = parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent);
        ResultSetHexEditor editor = new ResultSetHexEditor(window, columnName, bytes, editable);
        editor.setVisible(true);
        editor.parseTimer.stop();
        return editor.result;
    }

    /**
     * Reads the hex text and redraws the offsets and the text preview.
     */
    private void parse() {
        parseTimer.stop();
        String text = hexArea.getText();
        ByteArrayOutputStream out = new ByteArrayOutputStream(text.length() / 3 + 1);
        String error = null;
        int high = -1;
        int line = 1;
        for (int i = 0; i < text.length() && error == null; i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                line++;
            }
            if (Character.isWhitespace(c)) {
                continue;
            }
            int digit = Character.digit(c, 16);
            if (digit < 0) {
                error = NLS.bind(ValueEditMessages.valueedit_hex_invalid_char, String.valueOf(c), line);
            } else if (high < 0) {
                high = digit;
            } else {
                out.write(high << 4 | digit);
                high = -1;
            }
        }
        if (error == null && high >= 0) {
            error = ValueEditMessages.valueedit_hex_odd;
        }
        parsed = error == null ? out.toByteArray() : null;
        if (parsed != null) {
            drawSides(parsed);
        }
        updateSizeLabel();
        if (editable) {
            errorLabel.setText(error == null ? " " : error); //$NON-NLS-1$
            okButton.setEnabled(parsed != null);
        }
    }

    /**
     * The byte count of the last readable text, and the typing mode of an editable value.
     */
    private void updateSizeLabel() {
        if (parsed != null) {
            shownSize = parsed.length;
        }
        String size = NLS.bind(ValueEditMessages.valueedit_hex_size, String.format("%,d", shownSize)); //$NON-NLS-1$
        sizeLabel.setText(editable
            ? size + " · " + (overwrite ? ValueEditMessages.valueedit_hex_overwrite : ValueEditMessages.valueedit_hex_insert) //$NON-NLS-1$
            : size);
    }

    private void textChanged() {
        parseTimer.restart();
        if (!settingText) {
            clearMatch();
        }
    }

    private void toggleOverwrite() {
        overwrite = !overwrite;
        updateSizeLabel();
    }

    //////////////////////////////////////////////////////////
    // Find, replace, go to offset

    private void createFindPanel() {
        JButton nextButton = new JButton(CoreMessages.find_find_next);
        nextButton.addActionListener(e -> find(true));
        JButton previousButton = new JButton(CoreMessages.find_find_previous);
        previousButton.addActionListener(e -> find(false));
        JButton replaceButton = new JButton(CoreMessages.find_replace);
        replaceButton.addActionListener(e -> replace());
        JButton replaceAllButton = new JButton(CoreMessages.find_replace_all);
        replaceAllButton.addActionListener(e -> replaceAll());
        findField.addActionListener(e -> find(true));
        replaceField.addActionListener(e -> replace());
        findModeCombo.setToolTipText(ValueEditMessages.valueedit_hex_find_mode_tip);
        findModeCombo.addActionListener(e -> clearMatch());
        findStatusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$

        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 6, 6);
        c.gridy = 0;
        findPanel.add(new JLabel(ValueEditMessages.valueedit_hex_find_what), c);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        findPanel.add(findField, c);
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        findPanel.add(findModeCombo, c);
        findPanel.add(nextButton, c);
        c.insets = new Insets(0, 0, 6, 0);
        findPanel.add(previousButton, c);
        c.gridy = 1;
        c.insets = new Insets(0, 0, 6, 6);
        c.gridx = 0;
        findPanel.add(new JLabel(ValueEditMessages.valueedit_hex_replace_with), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        findPanel.add(replaceField, c);
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        c.gridx = 3;
        findPanel.add(replaceButton, c);
        c.gridx = 4;
        c.insets = new Insets(0, 0, 6, 0);
        findPanel.add(replaceAllButton, c);
        c.gridy = 2;
        c.gridx = 1;
        c.gridwidth = 4;
        c.fill = GridBagConstraints.HORIZONTAL;
        findPanel.add(findStatusLabel, c);
        // A read-only value is searched, not changed
        for (JComponent replaceControl : new JComponent[]{replaceField, replaceButton, replaceAllButton}) {
            replaceControl.setEnabled(editable);
        }
        // Esc in the find row closes the row, not the dialog
        findPanel.registerKeyboardAction(e -> hideFind(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        findPanel.setVisible(false);
    }

    private void showFind(boolean replace) {
        boolean wasShown = findPanel.isVisible();
        findPanel.setVisible(true);
        if (!wasShown) {
            pack();
        }
        JTextField field = replace && editable ? replaceField : findField;
        field.selectAll();
        field.requestFocusInWindow();
    }

    private void hideFind() {
        clearMatch();
        findPanel.setVisible(false);
        pack();
        hexArea.requestFocusInWindow();
    }

    /**
     * The bytes to find: hexadecimal digits (spaces ignored) or the UTF-8 bytes of the text.
     *
     * @return the bytes, or null when the hex value is not readable (the status line says why)
     */
    @Nullable
    private byte[] readFindValue(@NotNull JTextField field) {
        String text = field.getText();
        if (findModeCombo.getSelectedIndex() == 1) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
        byte[] bytes = parseHex(text);
        if (bytes == null) {
            findStatusLabel.setText(NLS.bind(ValueEditMessages.valueedit_hex_find_not_hex, text));
        }
        return bytes;
    }

    /**
     * Bytes of hexadecimal digits with any spaces between them, or null when a character is not a digit or a byte is
     * incomplete.
     */
    @Nullable
    static byte[] parseHex(@NotNull String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(text.length() / 2 + 1);
        int high = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            int digit = Character.digit(c, 16);
            if (digit < 0) {
                return null;
            }
            if (high < 0) {
                high = digit;
            } else {
                out.write(high << 4 | digit);
                high = -1;
            }
        }
        return high >= 0 ? null : out.toByteArray();
    }

    /**
     * The bytes of the hex text now, or null when it is not readable (the find row's status says why).
     */
    @Nullable
    private byte[] readBytes() {
        parse();
        if (parsed == null) {
            findStatusLabel.setText(NLS.bind(ValueEditMessages.valueedit_hex_fix_first, errorLabel.getText()));
        }
        return parsed;
    }

    /**
     * Find Next (F3) or Find Previous (Shift+F3) from the caret, continuing at the other end.
     */
    private void find(boolean forward) {
        if (!findPanel.isVisible()) {
            showFind(false);
            return;
        }
        byte[] data = readBytes();
        byte[] pattern = data == null ? null : readFindValue(findField);
        if (data == null || pattern == null || pattern.length == 0) {
            return;
        }
        int[] digits = digitPositions(hexArea.getText());
        int from;
        if (matchOffset >= 0) {
            from = forward ? matchOffset + 1 : matchOffset - 1;
        } else {
            from = byteAt(digits, hexArea.getCaretPosition());
            if (!forward) {
                from--;
            }
        }
        int found = forward ? indexOf(data, pattern, Math.max(from, 0)) : lastIndexOf(data, pattern, from);
        boolean wrapped = false;
        if (found < 0) {
            found = forward ? indexOf(data, pattern, 0) : lastIndexOf(data, pattern, data.length - pattern.length);
            wrapped = found >= 0;
        }
        if (found < 0) {
            clearMatch();
            findStatusLabel.setText(ValueEditMessages.valueedit_hex_not_found);
            UIManager.getLookAndFeel().provideErrorFeedback(findField);
            return;
        }
        showMatch(found, pattern.length, digits);
        String where = NLS.bind(ValueEditMessages.valueedit_hex_found, String.format("%,d", found), //$NON-NLS-1$
            Integer.toHexString(found).toUpperCase(Locale.ROOT));
        findStatusLabel.setText(wrapped
            ? where + " · " + (forward ? CoreMessages.find_wrapped_beginning : CoreMessages.find_wrapped_end) //$NON-NLS-1$
            : where);
    }

    /**
     * Replaces the bytes found last and finds the next ones; without a match it finds first.
     */
    private void replace() {
        if (!editable) {
            return;
        }
        if (matchOffset < 0) {
            find(true);
            return;
        }
        byte[] data = readBytes();
        byte[] replacement = data == null ? null : readFindValue(replaceField);
        if (data == null || replacement == null) {
            return;
        }
        byte[] changed = splice(data, matchOffset, matchLength, replacement);
        int next = matchOffset + replacement.length;
        setBytes(changed);
        // Continue after the replacement, so a replacement that contains the value is not found again
        int[] digits = digitPositions(hexArea.getText());
        hexArea.setCaretPosition(next * 2 < digits.length ? digits[next * 2] : hexArea.getDocument().getLength());
        find(true);
    }

    private void replaceAll() {
        if (!editable) {
            return;
        }
        byte[] data = readBytes();
        byte[] pattern = data == null ? null : readFindValue(findField);
        byte[] replacement = pattern == null ? null : readFindValue(replaceField);
        if (data == null || pattern == null || replacement == null || pattern.length == 0) {
            return;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        int count = 0;
        int start = 0;
        for (int found = indexOf(data, pattern, 0); found >= 0; found = indexOf(data, pattern, start)) {
            out.write(data, start, found - start);
            out.writeBytes(replacement);
            start = found + pattern.length;
            count++;
        }
        if (count == 0) {
            clearMatch();
            findStatusLabel.setText(ValueEditMessages.valueedit_hex_not_found);
            return;
        }
        out.write(data, start, data.length - start);
        setBytes(out.toByteArray());
        hexArea.setCaretPosition(0);
        findStatusLabel.setText(NLS.bind(count == 1 ? CoreMessages.find_replaced_one : CoreMessages.find_replaced_many, count));
    }

    /**
     * Go to Offset (Ctrl+G): marks the byte at a decimal or 0x hexadecimal offset and puts the caret before it.
     */
    private void goToOffset() {
        byte[] data = readBytes();
        if (data == null) {
            // The line under the bytes says why the text is not readable
            UIManager.getLookAndFeel().provideErrorFeedback(hexArea);
            return;
        }
        int last = Math.max(data.length - 1, 0);
        String prompt = NLS.bind(ValueEditMessages.valueedit_hex_goto_prompt, String.format("%,d", last), //$NON-NLS-1$
            Integer.toHexString(last).toUpperCase(Locale.ROOT));
        int caretByte = Math.min(byteAt(digitPositions(hexArea.getText()), hexArea.getCaretPosition()), last);
        Object input = JOptionPane.showInputDialog(this, prompt, ValueEditMessages.valueedit_hex_goto_title,
            JOptionPane.QUESTION_MESSAGE, null, null, "0x" + Integer.toHexString(caretByte).toUpperCase(Locale.ROOT)); //$NON-NLS-1$
        if (input == null) {
            return;
        }
        String text = input.toString().trim();
        int offset;
        try {
            offset = text.regionMatches(true, 0, "0x", 0, 2) //$NON-NLS-1$
                ? Integer.parseInt(text.substring(2), 16)
                : Integer.parseInt(text.replace(",", "")); //$NON-NLS-1$ //$NON-NLS-2$
        } catch (NumberFormatException e) {
            offset = -1;
        }
        if (offset < 0 || offset >= data.length) {
            JOptionPane.showMessageDialog(this, NLS.bind(ValueEditMessages.valueedit_hex_goto_invalid, text, String.format("%,d", last)), //$NON-NLS-1$
                ValueEditMessages.valueedit_hex_goto_title, JOptionPane.WARNING_MESSAGE);
            return;
        }
        int[] digits = digitPositions(hexArea.getText());
        showMatch(offset, 1, digits);
        hexArea.requestFocusInWindow();
    }

    /**
     * Marks bytes in the hex text and puts the caret before them.
     */
    private void showMatch(int offset, int length, @NotNull int[] digits) {
        int start = digits[offset * 2];
        int end = digits[(offset + length) * 2 - 1] + 1;
        matchOffset = offset;
        matchLength = length;
        try {
            if (matchHighlight != null) {
                hexArea.getHighlighter().changeHighlight(matchHighlight, start, end);
            }
            hexArea.setCaretPosition(start);
            Rectangle shown = hexArea.modelToView2D(start).getBounds().union(hexArea.modelToView2D(end).getBounds());
            hexArea.scrollRectToVisible(shown);
        } catch (BadLocationException e) {
            // The positions come from the text itself
        }
    }

    private void clearMatch() {
        matchOffset = -1;
        if (matchHighlight != null) {
            try {
                hexArea.getHighlighter().changeHighlight(matchHighlight, 0, 0);
            } catch (BadLocationException e) {
                // 0 is always a position
            }
        }
    }

    /**
     * Puts changed bytes in the editor, 16 per line.
     */
    private void setBytes(@NotNull byte[] bytes) {
        settingText = true;
        try {
            hexArea.setText(format(bytes));
        } finally {
            settingText = false;
        }
        clearMatch();
        parse();
    }

    /**
     * Text positions of the hexadecimal digits: digit i of the bytes is at {@code positions[i]}.
     */
    @NotNull
    private static int[] digitPositions(@NotNull String text) {
        int[] positions = new int[text.length()];
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (Character.digit(text.charAt(i), 16) >= 0) {
                positions[count++] = i;
            }
        }
        return java.util.Arrays.copyOf(positions, count);
    }

    /**
     * The byte a text position is in or before: the number of whole bytes whose digits start before it.
     */
    private static int byteAt(@NotNull int[] digits, int position) {
        int before = 0;
        while (before < digits.length && digits[before] < position) {
            before++;
        }
        return (before + 1) / 2;
    }

    static int indexOf(@NotNull byte[] data, @NotNull byte[] pattern, int from) {
        for (int i = Math.max(from, 0); i <= data.length - pattern.length; i++) {
            if (matchesAt(data, pattern, i)) {
                return i;
            }
        }
        return -1;
    }

    static int lastIndexOf(@NotNull byte[] data, @NotNull byte[] pattern, int from) {
        for (int i = Math.min(from, data.length - pattern.length); i >= 0; i--) {
            if (matchesAt(data, pattern, i)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean matchesAt(@NotNull byte[] data, @NotNull byte[] pattern, int at) {
        for (int k = 0; k < pattern.length; k++) {
            if (data[at + k] != pattern[k]) {
                return false;
            }
        }
        return true;
    }

    @NotNull
    static byte[] splice(@NotNull byte[] data, int offset, int length, @NotNull byte[] replacement) {
        byte[] changed = new byte[data.length - length + replacement.length];
        System.arraycopy(data, 0, changed, 0, offset);
        System.arraycopy(replacement, 0, changed, offset, replacement.length);
        System.arraycopy(data, offset + length, changed, offset + replacement.length, data.length - offset - length);
        return changed;
    }

    /**
     * Overwrite mode: a typed hexadecimal digit replaces the next digit after the caret (spaces and line breaks
     * skipped), or is added at the end. Other input is inserted.
     */
    private final class OverwriteFilter extends DocumentFilter {
        @Override
        public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs) throws BadLocationException {
            if (!overwrite || settingText || length != 0 || text == null || text.length() != 1 || Character.digit(text.charAt(0), 16) < 0) {
                super.replace(fb, offset, length, text, attrs);
                return;
            }
            String content = fb.getDocument().getText(0, fb.getDocument().getLength());
            int target = offset;
            while (target < content.length() && Character.digit(content.charAt(target), 16) < 0) {
                target++;
            }
            if (target >= content.length()) {
                super.replace(fb, offset, length, text, attrs);
                return;
            }
            super.replace(fb, target, 1, text, attrs);
            int caret = target + 1;
            SwingUtilities.invokeLater(() -> hexArea.setCaretPosition(Math.min(caret, hexArea.getDocument().getLength())));
        }
    }

    /**
     * Offsets and printable characters, by the lines of the hex text as it is typed (a line of the hex area may
     * hold more or fewer than 16 bytes until it is formatted).
     */
    private void drawSides(@NotNull byte[] bytes) {
        StringBuilder offsets = new StringBuilder();
        StringBuilder chars = new StringBuilder();
        String[] lines = hexArea.getText().split("\n", -1); //$NON-NLS-1$
        int offset = 0;
        for (int i = 0; i < lines.length; i++) {
            int count = 0;
            for (int j = 0; j < lines[i].length(); j++) {
                if (Character.digit(lines[i].charAt(j), 16) >= 0) {
                    count++;
                }
            }
            int lineBytes = count / 2;
            if (i > 0) {
                offsets.append('\n');
                chars.append('\n');
            }
            offsets.append(String.format("%08X", offset)); //$NON-NLS-1$
            for (int k = offset; k < Math.min(offset + lineBytes, bytes.length); k++) {
                int b = bytes[k] & 0xFF;
                chars.append(b >= 0x20 && b < 0x7F ? (char) b : '.');
            }
            offset += lineBytes;
        }
        offsetArea.setText(offsets.toString());
        textArea.setText(chars.toString());
    }

    /**
     * Hex text of bytes: 16 per line, separated by spaces.
     */
    @NotNull
    static String format(@NotNull byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 3);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) {
                text.append(i % BYTES_PER_LINE == 0 ? '\n' : ' ');
            }
            text.append(HEX_DIGITS[(bytes[i] >> 4) & 0xF]).append(HEX_DIGITS[bytes[i] & 0xF]);
        }
        return text.toString();
    }
}
