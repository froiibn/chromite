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
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.TokenTypes;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.Document;
import javax.swing.text.Element;
import javax.swing.text.Position;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Closing quotes and brackets as they are typed in a SQL text area, by the settings of Options &gt; Editor &gt; Code Editing
 * ({@link SqlEditorSettings}).
 *
 * 설계: 글자 키의 RSyntaxTextArea 동작 위에 설정 확인을 얹는다. 꺼진 글자는 보통 글자로 들어간다.
 * <ul>
 *     <li>따옴표({@code '}, {@code "}): 켜져 있으면 지금까지처럼 RSyntaxTextArea의 따옴표 동작이다(문자열·주석 안에서는 하나만, 닫는 따옴표
 *     자리에서는 그 위로 지나감, 선택은 감쌈). SWT {@code SQLSymbolInserter}와 거의 같아, 설정이 없던 사용자의 동작을 바꾸지 않으려고 그대로 둔다.</li>
 *     <li>괄호({@code (}, {@code [}): 켜져 있으면 SWT {@code SQLSymbolInserter}의 규칙으로 닫는다. 선택 끝 뒤가 공백(또는 문서 끝)이고 같은 줄의
 *     다음 글자가 같은 괄호가 아니며, 커서가 문자열·주석 안이 아닐 때만 닫는다. 닫은 괄호는 SWT linked mode처럼 커서가 두 괄호 사이에 있는 동안
 *     기억한다: 그 자리에서 친 닫는 괄호는 새로 넣지 않고 지나가며, 여는 괄호 바로 뒤의 Backspace는 두 괄호를 함께 지운다. 선택이 있으면 선택을
 *     감싸고 선택을 남긴다(RSyntaxTextArea의 따옴표와 같은 동작, SWT는 선택을 풀었다). 꺼져 있으면 지금까지의 동작이다.</li>
 *     <li>넣기와 지우기는 되돌리기 한 번에 취소되도록 한 편집으로 묶는다. 열 선택 중이거나 읽기 전용이면 원래 동작이다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (작업 412, SWT 대조 B-S45, docs/chromite/swing-sql-editor-ergonomics.md "코드 편집 설정")
 * - 2026-12-29 아주 긴 줄에서도 문자열과 주석 안인지 진짜 토큰으로 봄 ({@link LongLineTokenMaker}, 작업 1232, docs/chromite/swing-sql-editor-ergonomics.md "아주 긴 줄")
 */
final class SqlSymbolInserter {

    private static final Log log = Log.getLog(SqlSymbolInserter.class);

    /**
     * A closing bracket this class inserted, kept while the caret stays between the brackets.
     */
    private record Pair(@NotNull Position opener, @NotNull Position closer, char closing) {
    }

    private final SqlEditorPanel.SqlTextArea textArea;
    private final BooleanSupplier columnSelectionActive;
    // EDT only: innermost last
    private final List<Pair> pairs = new ArrayList<>();

    private SqlSymbolInserter(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull BooleanSupplier columnSelectionActive) {
        this.textArea = textArea;
        this.columnSelectionActive = columnSelectionActive;
    }

    /**
     * Binds the quote and bracket keys of the text area; the text area's own actions stay for what the settings leave to them.
     */
    static void install(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull BooleanSupplier columnSelectionActive) {
        SqlSymbolInserter inserter = new SqlSymbolInserter(textArea, columnSelectionActive);
        inserter.bindQuote('\'', SqlEditorSettings::isCloseSingleQuotes);
        inserter.bindQuote('"', SqlEditorSettings::isCloseDoubleQuotes);
        inserter.bindOpening('(', ')');
        inserter.bindOpening('[', ']');
        inserter.bindClosing(')');
        inserter.bindClosing(']');
        String backspace = inserter.bind(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "chromite.symbolBackspace"); //$NON-NLS-1$
        inserter.setAction("chromite.symbolBackspace", e -> { //$NON-NLS-1$
            if (!inserter.deletePair()) {
                inserter.runAction(backspace, e.getActionCommand());
            }
        });
        // The caret left the brackets: they are plain text again (SWT linked mode exit)
        textArea.addCaretListener(e -> inserter.dropPairsOutside());
    }

    private void bindQuote(char quote, @NotNull BooleanSupplier enabled) {
        String key = "chromite.symbol" + quote; //$NON-NLS-1$
        String original = bind(KeyStroke.getKeyStroke(quote), key);
        setAction(key, e -> runAction(enabled.getAsBoolean() ? original : DefaultEditorKit.defaultKeyTypedAction, String.valueOf(quote)));
    }

    private void bindOpening(char opening, char closing) {
        String key = "chromite.symbol" + opening; //$NON-NLS-1$
        String original = bind(KeyStroke.getKeyStroke(opening), key);
        setAction(key, e -> {
            if (!SqlEditorSettings.isCloseBrackets() || !insertPair(opening, closing)) {
                runAction(original, String.valueOf(opening));
            }
        });
    }

    private void bindClosing(char closing) {
        String key = "chromite.symbol" + closing; //$NON-NLS-1$
        String original = bind(KeyStroke.getKeyStroke(closing), key);
        setAction(key, e -> {
            if (!skipClosing(closing)) {
                runAction(original, String.valueOf(closing));
            }
        });
    }

    /**
     * Binds the key stroke to the action key in the text area's own map.
     *
     * @return the action the key had (the text area's), else the plain key typed action
     */
    @NotNull
    private String bind(@NotNull KeyStroke keyStroke, @NotNull String actionKey) {
        InputMap map = textArea.getInputMap(JComponent.WHEN_FOCUSED);
        Object original = map.get(keyStroke);
        map.put(keyStroke, actionKey);
        return original instanceof String name ? name : DefaultEditorKit.defaultKeyTypedAction;
    }

    private void setAction(@NotNull String actionKey, @NotNull Consumer<ActionEvent> task) {
        textArea.getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                task.accept(e);
            }
        });
    }

    /**
     * Runs a text area action by its key (looked up now: a look and feel change installs new actions).
     */
    private void runAction(@NotNull String actionKey, @Nullable String command) {
        Action action = textArea.getActionMap().get(actionKey);
        if (action == null) {
            action = textArea.getActionMap().get(DefaultEditorKit.defaultKeyTypedAction);
        }
        if (action != null) {
            action.actionPerformed(new ActionEvent(textArea, ActionEvent.ACTION_PERFORMED, command));
        }
    }

    private boolean canEdit() {
        return textArea.isEditable() && textArea.isEnabled() && !columnSelectionActive.getAsBoolean();
    }

    /**
     * Inserts the bracket with its closing one by the SWT rules; false if they do not apply (the key is a plain key then).
     */
    private boolean insertPair(char opening, char closing) {
        if (!canEdit()) {
            return false;
        }
        Document document = textArea.getDocument();
        int start = textArea.getSelectionStart();
        int end = textArea.getSelectionEnd();
        try {
            // Only before white space (or the end), and not before the same bracket further on the line
            if (end < document.getLength() && !Character.isWhitespace(document.getText(end, 1).charAt(0))) {
                return false;
            }
            if (nextCharOnLine(document, end) == opening) {
                return false;
            }
            if (isInStringOrComment(start)) {
                return false;
            }
            String selected = document.getText(start, end - start);
            textArea.beginAtomicEdit();
            try {
                textArea.replaceSelection(opening + selected + closing);
            } finally {
                textArea.endAtomicEdit();
            }
            if (selected.isEmpty()) {
                textArea.setCaretPosition(start + 1);
                pairs.add(new Pair(document.createPosition(start), document.createPosition(start + 1), closing));
            } else {
                textArea.select(start + 1, start + 1 + selected.length());
            }
            return true;
        } catch (BadLocationException e) {
            log.debug(e);
            return false;
        }
    }

    /**
     * The closing bracket typed where the inserted one is: the caret goes over it.
     */
    private boolean skipClosing(char closing) {
        Pair pair = findPair();
        if (pair == null || pair.closing() != closing || textArea.getSelectionStart() != textArea.getSelectionEnd()
            || textArea.getCaretPosition() != pair.closer().getOffset()) {
            return false;
        }
        pairs.remove(pair);
        textArea.setCaretPosition(pair.closer().getOffset() + 1);
        return true;
    }

    /**
     * Backspace right after the inserted opening bracket, with its closing one right after the caret: both go.
     */
    private boolean deletePair() {
        Pair pair = findPair();
        int caret = textArea.getCaretPosition();
        if (pair == null || !canEdit() || textArea.getSelectionStart() != textArea.getSelectionEnd()
            || caret != pair.opener().getOffset() + 1 || caret != pair.closer().getOffset()) {
            return false;
        }
        pairs.remove(pair);
        textArea.beginAtomicEdit();
        try {
            textArea.getDocument().remove(pair.opener().getOffset(), 2);
        } catch (BadLocationException e) {
            log.debug(e);
        } finally {
            textArea.endAtomicEdit();
        }
        return true;
    }

    /**
     * The innermost kept pair whose brackets are still in the text, or null.
     */
    @Nullable
    private Pair findPair() {
        dropPairsOutside();
        return pairs.isEmpty() ? null : pairs.getLast();
    }

    private void dropPairsOutside() {
        if (pairs.isEmpty()) {
            return;
        }
        Document document = textArea.getDocument();
        int caret = textArea.getCaretPosition();
        pairs.removeIf(pair -> {
            int opener = pair.opener().getOffset();
            int closer = pair.closer().getOffset();
            try {
                return caret <= opener || caret > closer || closer >= document.getLength()
                    || document.getText(closer, 1).charAt(0) != pair.closing()
                    || lineOf(document, opener) != lineOf(document, closer);
            } catch (BadLocationException e) {
                return true;
            }
        });
    }

    private static int lineOf(@NotNull Document document, int offset) {
        return document.getDefaultRootElement().getElementIndex(offset);
    }

    /**
     * The first character after the offset on its line that is not white space, or 0.
     */
    private static char nextCharOnLine(@NotNull Document document, int offset) throws BadLocationException {
        Element line = document.getDefaultRootElement().getElement(lineOf(document, offset));
        int lineEnd = Math.min(line.getEndOffset() - 1, document.getLength());
        for (int i = offset; i < lineEnd; i++) {
            char c = document.getText(i, 1).charAt(0);
            if (!Character.isWhitespace(c)) {
                return c;
            }
        }
        return 0;
    }

    /**
     * Whether the offset is inside a string or a comment (SWT: a partition other than the default one around the caret):
     * after an unclosed string or a line comment, or within a string or block comment.
     */
    private boolean isInStringOrComment(int offset) {
        if (offset == 0) {
            return false;
        }
        Token token = LongLineTokenMaker.getTokenAt(textArea, offset - 1);
        if (token == null) {
            return false;
        }
        int type = token.getType();
        boolean string = type == TokenTypes.LITERAL_CHAR || type == TokenTypes.LITERAL_STRING_DOUBLE_QUOTE
            || type == TokenTypes.ERROR_CHAR || type == TokenTypes.ERROR_STRING_DOUBLE;
        if (type == TokenTypes.COMMENT_EOL) {
            return true;
        }
        if (!string && type != TokenTypes.COMMENT_MULTILINE && type != TokenTypes.COMMENT_DOCUMENTATION) {
            return false;
        }
        if (token.getEndOffset() > offset) {
            return true;
        }
        // The token ends at the caret: inside if it is not closed there
        String text = token.getLexeme();
        if (string) {
            return text.length() < 2 || text.charAt(text.length() - 1) != text.charAt(0);
        }
        return !text.endsWith("*/"); //$NON-NLS-1$
    }
}
