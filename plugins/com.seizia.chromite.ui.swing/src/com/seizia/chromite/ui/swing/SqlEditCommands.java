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
import org.fife.ui.rsyntaxtextarea.RSyntaxTextAreaEditorKit;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLModelPreferences;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.format.SQLFormatter;
import com.seizia.chromite.model.sql.format.SQLFormatterConfiguration;
import com.seizia.chromite.model.sql.registry.SQLFormatterConfigurationRegistry;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.Element;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Text commands of the SQL editor: Format SQL, upper/lower case, comment/uncomment lines, increase/decrease indent.
 *
 * 설계:
 * <ul>
 *     <li>Format SQL은 SWT 편집기의 서식 전략({@code SQLFormattingStrategy.format})과 같이 DBeaver 서식기를 쓴다:
 *     연결 방언과 연결 설정 저장소로 {@link SQLSyntaxManager}를 만들고 설정의 서식기
 *     ({@link SQLModelPreferences#SQL_FORMAT_FORMATTER}: default, compact)와 키워드 대소문자({@link ModelPreferences#SQL_FORMAT_KEYWORD_CASE})를 적용한다.
 *     서식기는 Options가 보이는 둘만 쓴다: 저장된 값이 다른 서식기(SWT 설정을 가져온 외부 서식기는 사용자 PC의 프로그램을 실행함)이면
 *     Options에 보이는 대로 Default로 서식한다(결정 D33: 외부 서식기는 두지 않음).
 *     두 설정은 플랫폼 설정 저장소에 두고(SWT 설정과 같은 키) Tools &gt; Options에서 바꾼다. 연결 설정 저장소는 플랫폼 저장소를 부모로 가지므로
 *     연결별로 따로 정하지 않은 연결에 적용된다. 서식기가 직접 읽는 모델 키 셋(쉼표 앞 줄 바꿈, 닫는 괄호 앞 줄 바꿈, 빈 줄에 구분 기호)도
 *     같은 저장소의 SWT 키다. 들여쓰기는 모델 키가 없어(SWT는 텍스트 편집기의 탭 설정을 씀) 이 번들 키(공백 수, 탭)로 정해 서식기에 넘긴다.
 *     서식할 때마다 설정을 읽으므로 저장한 값은 열린 쿼리 창의 다음 서식부터 적용된다.
 *     연결이 없으면 표준 SQL 방언이다. 서식기는 줄을 플랫폼 줄바꿈(Windows에서 {@code \r\n})으로
 *     나누므로 결과를 문서에 넣기 전에 {@code \n}으로 바꾼다({@link SqlFileContent#toEditorText}): 문서는 {@code \n}만 두고, 저장할 때 파일의
 *     줄바꿈으로 되돌린다.</li>
 *     <li>선택이 있으면 선택한 부분만, 없으면 문서 전체를 바꾼다. 바꾸기는 되돌리기 한 번에 취소되도록 한 편집({@code beginAtomicEdit})으로 묶는다.</li>
 *     <li>주석 넣기·빼기는 선택한 줄(또는 커서 줄) 단위로, 방언의 한 줄 주석 기호(대부분 {@code --})를 쓴다. 넣을 때는 빈 줄을 빼고
 *     가장 작은 들여쓰기 위치에 넣는다(SQL Server 편집기와 같은 모양). 주석 토글(Ctrl+/)은 빈 줄이 아닌 모든 줄이 주석이면 빼고, 아니면 넣는다:
 *     넣기와 빼기가 같은 두 메서드라 두 번 누르면 글이 그대로 돌아온다. 들여쓰기는 RSyntaxTextArea의 동작(여러 줄 선택 시 Tab, Shift+Tab)을 그대로 부른다.</li>
 * </ul>
 * 모든 메서드는 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-08 Edit &gt; Advanced에 블록 주석 토글, 공백 다듬기, 구분 목록, 소스 코드로 복사, 웹에서 찾기({@link SqlTextTools}), 자동 줄 바꿈,
 *   접기 명령. 글자를 바꾸지 않는 명령은 읽기 전용 편집기(DDL 탭)에서도 켬 (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-11-09 단축키를 플랫폼 명령 키로({@link UiKeys}: macOS Command, 앱 변경 #24) (docs/chromite/shortcuts.md), Edit > Advanced의 두 키 조합·접기 키 글자를 키에서 만듦, macOS 블록 주석 ⌥⌘/
 * - 2026-11-12 Edit &gt; Advanced: 글자를 바꾸는 도구(공백 다듬기, 구분 목록)와 선택 영역을 밖으로 보내는 명령(소스 코드로 복사, 웹에서 찾기)
 *   사이에 구분선 (앱 변경 #98, docs/chromite/swing-frontend.md "메뉴 간격과 구분선")
 * - 2026-12-02 방언의 한 줄 주석 기호({@link #getLineComment})를 편집기의 Ctrl+/(RSyntaxTextArea 줄 주석 토글)도 씀(앱 변경 #209,
 *   docs/chromite/shortcuts.md)
 * - 2026-12-02 주석 토글({@link #toggleComment}, Ctrl+/)과 Edit &gt; Advanced의 "주석 토글" 항목, 두 키 조합 글자를 없애고 한 번 누르는 키를
 *   가속기로(서식 Ctrl+Shift+F, 템플릿 삽입 Ctrl+Shift+X). RSyntaxTextArea의 줄 주석 토글을 쓰지 않으므로 방언 기호는 이 클래스에서만 씀
 *   (앱 변경 #220, docs/chromite/shortcuts.md "주석 키와 템플릿 키")
 * - 2026-12-02 Format SQL 결과의 줄바꿈을 {@code \n}으로 바꿈(앱 변경 #217): 서식기의 {@code \r\n}이 문서에 들어가 저장한 CRLF 파일의 줄 끝이
 *   {@code \r\r\n}, LF 파일은 CRLF·LF 섞임이 됐다 (docs/chromite/swing-sql-editor-plus.md "SQL 서식과 편집 명령")
 * - 2026-12-15 서식기 세부 설정: 들여쓰기(공백 수, 탭)와 모델 키 셋의 읽기·쓰기, Options 미리 보기가 저장하지 않은 값으로 서식하는
 *   {@code formatSql}(앱 변경 389, P45, docs/chromite/swing-options.md "서식기 세부 설정"). Format SQL은 default·compact 서식기만 씀:
 *   저장된 외부 서식기 값(SWT 설정 가져오기)으로 외부 프로그램을 실행하던 경로를 막음(결정 D33)
 * - 2026-12-15 Edit &gt; Advanced &gt; Copy as Source Code 끝에 "옵션"(형식·옵션·미리 보기 대화상자), 접기가 꺼지면 Folding 하위 메뉴를 끔
 *   (작업 412, SWT 대조 B-S37·S31, docs/chromite/swing-sql-editor-ergonomics.md)
 */
final class SqlEditCommands {

    private static final Log log = Log.getLog(SqlEditCommands.class);

    /**
     * Formatter ids of {@code com.seizia.chromite.sqlFormatter} offered in Options (the external formatter needs a command line).
     */
    static final String FORMATTER_DEFAULT = "default"; //$NON-NLS-1$
    static final String FORMATTER_COMPACT = "compact"; //$NON-NLS-1$

    /**
     * Formatter indentation (no model key: SWT took it from the text editor's tab settings). In this bundle's store; the default is
     * four spaces, the indentation before these settings existed.
     */
    static final int DEFAULT_INDENT_SIZE = 4;
    static final int MIN_INDENT_SIZE = 1;
    static final int MAX_INDENT_SIZE = 16;
    private static final String PREF_INDENT_SIZE = "sqlEditor.format.indentSize"; //$NON-NLS-1$
    // Tabs, not spaces: false (the default) is not stored, so the key has no registered default to keep in step
    private static final String PREF_INDENT_TABS = "sqlEditor.format.indentTabs"; //$NON-NLS-1$

    private SqlEditCommands() {
    }

    /**
     * Formats the selection, or the whole text without a selection.
     */
    static void format(@NotNull SqlEditorPanel.SqlTextArea textArea, @Nullable DBPDataSourceContainer container) {
        replaceSelectionOrAll(textArea, text -> formatSql(text, container));
    }

    @NotNull
    static String formatSql(@NotNull String text, @Nullable DBPDataSourceContainer container) {
        DBPDataSource dataSource = container != null && container.isConnected() ? container.getDataSource() : null;
        DBPPreferenceStore preferences = container != null ? container.getPreferenceStore() : DBWorkbench.getPlatform().getPreferenceStore();
        return formatSql(text, dataSource, getDialect(container), preferences, getIndent(isIndentTabs(), getIndentSize()));
    }

    /**
     * Formats with the given settings: the formatter, the keyword case and the formatter options are read from the store (the
     * Options preview passes its unsaved values in a layer over the platform store).
     */
    @NotNull
    static String formatSql(
        @NotNull String text,
        @Nullable DBPDataSource dataSource,
        @NotNull SQLDialect dialect,
        @NotNull DBPPreferenceStore preferences,
        @NotNull String indent
    ) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dialect, preferences);
        try {
            // Only the formatters Options offers: another saved id (the external formatter of imported SWT settings, which runs a
            // program) formats as Default, as Options shows it
            String formatterId = FORMATTER_COMPACT.equalsIgnoreCase(preferences.getString(SQLModelPreferences.SQL_FORMAT_FORMATTER))
                ? FORMATTER_COMPACT : FORMATTER_DEFAULT;
            SQLFormatterConfiguration configuration = new SQLFormatterConfiguration(dataSource, syntaxManager, formatterId);
            configuration.setIndentString(indent);
            SQLFormatter formatter = SQLFormatterConfigurationRegistry.getInstance().createFormatter(configuration);
            if (formatter == null) {
                return text;
            }
            // The formatter writes the platform line separator (CRLF on Windows); the document holds "\n" only
            String formatted = SqlFileContent.toEditorText(formatter.format(text, configuration));
            // The formatter drops trailing line breaks of the selection; keep them so the following line stays apart
            String trailing = text.substring(text.stripTrailing().length());
            return formatted.stripTrailing() + (trailing.contains("\n") ? trailing : ""); //$NON-NLS-1$ //$NON-NLS-2$
        } catch (Exception e) {
            log.warn("SQL formatting failed", e);
            return text;
        }
    }

    /**
     * One indentation level of the formatter: a tab, or the given number of spaces.
     */
    @NotNull
    static String getIndent(boolean tabs, int size) {
        return tabs ? "\t" : " ".repeat(Math.clamp(size, MIN_INDENT_SIZE, MAX_INDENT_SIZE)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    static SQLDialect getDialect(@Nullable DBPDataSourceContainer container) {
        if (container == null) {
            return BasicSQLDialect.INSTANCE;
        }
        DBPDataSource dataSource = container.isConnected() ? container.getDataSource() : null;
        if (dataSource != null) {
            return dataSource.getSQLDialect();
        }
        try {
            return container.getScriptDialect().createInstance();
        } catch (Exception e) {
            log.debug("Can't create the SQL dialect of " + container.getName(), e);
            return BasicSQLDialect.INSTANCE;
        }
    }

    /**
     * Upper or lower case of the selection, or of the word at the caret without a selection.
     */
    static void changeCase(@NotNull SqlEditorPanel.SqlTextArea textArea, boolean upper) {
        if (textArea.getSelectionStart() == textArea.getSelectionEnd()) {
            selectWordAtCaret(textArea);
        }
        if (textArea.getSelectionStart() == textArea.getSelectionEnd()) {
            return;
        }
        int start = textArea.getSelectionStart();
        int end = textArea.getSelectionEnd();
        String text = textArea.getSelectedText();
        String changed = upper ? text.toUpperCase(Locale.ROOT) : text.toLowerCase(Locale.ROOT);
        if (!changed.equals(text)) {
            textArea.replaceSelection(changed);
            textArea.select(start, end);
        }
    }

    private static void selectWordAtCaret(@NotNull SqlEditorPanel.SqlTextArea textArea) {
        String text = textArea.getText();
        int caret = textArea.getCaretPosition();
        int start = caret;
        while (start > 0 && isWordPart(text.charAt(start - 1))) {
            start--;
        }
        int end = caret;
        while (end < text.length() && isWordPart(text.charAt(end))) {
            end++;
        }
        textArea.select(start, end);
    }

    private static boolean isWordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * Puts the dialect's line comment before every non-blank selected line (at the smallest indentation).
     */
    static void comment(@NotNull SqlEditorPanel.SqlTextArea textArea, @Nullable DBPDataSourceContainer container) {
        String prefix = getLineComment(getDialect(container));
        int[] lines = getSelectedLines(textArea);
        Element root = textArea.getDocument().getDefaultRootElement();
        String text = textArea.getText();
        int indent = Integer.MAX_VALUE;
        for (int line = lines[0]; line <= lines[1]; line++) {
            String lineText = getLineText(text, root.getElement(line));
            if (!lineText.isBlank()) {
                indent = Math.min(indent, lineText.length() - lineText.stripLeading().length());
            }
        }
        if (indent == Integer.MAX_VALUE) {
            return;
        }
        textArea.beginAtomicEdit();
        try {
            // Bottom-up, so the offsets of the lines above stay valid
            for (int line = lines[1]; line >= lines[0]; line--) {
                Element element = root.getElement(line);
                if (!getLineText(textArea.getText(), element).isBlank()) {
                    textArea.getDocument().insertString(element.getStartOffset() + indent, prefix, null);
                }
            }
        } catch (BadLocationException e) {
            log.debug(e);
        } finally {
            textArea.endAtomicEdit();
        }
        selectLines(textArea, lines);
    }

    /**
     * Removes the dialect's line comment from the start (after indentation) of every selected line.
     */
    static void uncomment(@NotNull SqlEditorPanel.SqlTextArea textArea, @Nullable DBPDataSourceContainer container) {
        String prefix = getLineComment(getDialect(container));
        int[] lines = getSelectedLines(textArea);
        Element root = textArea.getDocument().getDefaultRootElement();
        textArea.beginAtomicEdit();
        try {
            for (int line = lines[1]; line >= lines[0]; line--) {
                Element element = root.getElement(line);
                String lineText = getLineText(textArea.getText(), element);
                String stripped = lineText.stripLeading();
                if (stripped.startsWith(prefix)) {
                    textArea.getDocument().remove(element.getStartOffset() + lineText.length() - stripped.length(), prefix.length());
                }
            }
        } catch (BadLocationException e) {
            log.debug(e);
        } finally {
            textArea.endAtomicEdit();
        }
        selectLines(textArea, lines);
    }

    /**
     * Increase indent: the text area's Tab (indents every line of a multi-line selection).
     */
    static void indent(@NotNull SqlEditorPanel.SqlTextArea textArea) {
        runTextAction(textArea, DefaultEditorKit.insertTabAction);
    }

    /**
     * Decrease indent: the text area's Shift+Tab.
     */
    static void outdent(@NotNull SqlEditorPanel.SqlTextArea textArea) {
        runTextAction(textArea, RSyntaxTextAreaEditorKit.rstaDecreaseIndentAction);
    }

    private static void runTextAction(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull String actionKey) {
        Action action = textArea.getActionMap().get(actionKey);
        if (action != null) {
            action.actionPerformed(new ActionEvent(textArea, ActionEvent.ACTION_PERFORMED, actionKey));
        }
    }

    /**
     * Toggle Comment (Ctrl+/): Uncomment when every non-blank selected line starts with the dialect's line comment (after
     * its indentation), else Comment. Both are one undoable edit, and one undoes the other: twice gives the text back.
     */
    static void toggleComment(@NotNull SqlEditorPanel.SqlTextArea textArea, @Nullable DBPDataSourceContainer container) {
        String prefix = getLineComment(getDialect(container));
        int[] lines = getSelectedLines(textArea);
        Element root = textArea.getDocument().getDefaultRootElement();
        String text = textArea.getText();
        boolean commented = false;
        for (int line = lines[0]; line <= lines[1]; line++) {
            String lineText = getLineText(text, root.getElement(line));
            if (lineText.isBlank()) {
                continue;
            }
            if (!lineText.stripLeading().startsWith(prefix)) {
                comment(textArea, container);
                return;
            }
            commented = true;
        }
        if (commented) {
            uncomment(textArea, container);
        }
    }

    /**
     * The dialect's line comment ("--", MySQL and MariaDB "-- ": without the space it is no comment there).
     */
    @NotNull
    private static String getLineComment(@NotNull SQLDialect dialect) {
        String[] comments = dialect.getSingleLineComments();
        return comments != null && comments.length > 0 && !CommonUtils.isEmpty(comments[0]) ? comments[0] : "--"; //$NON-NLS-1$
    }

    /**
     * First and last line of the selection; a selection that ends at the start of a line does not include that line.
     */
    @NotNull
    private static int[] getSelectedLines(@NotNull SqlEditorPanel.SqlTextArea textArea) {
        Element root = textArea.getDocument().getDefaultRootElement();
        int start = textArea.getSelectionStart();
        int end = textArea.getSelectionEnd();
        int first = root.getElementIndex(start);
        int last = root.getElementIndex(end);
        if (end > start && last > first && root.getElement(last).getStartOffset() == end) {
            last--;
        }
        return new int[]{first, last};
    }

    private static void selectLines(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull int[] lines) {
        Element root = textArea.getDocument().getDefaultRootElement();
        int start = root.getElement(lines[0]).getStartOffset();
        int end = Math.min(root.getElement(lines[1]).getEndOffset() - 1, textArea.getDocument().getLength());
        if (lines[0] == lines[1]) {
            // A single line keeps a caret, like the editor of SQL Server tools
            textArea.setCaretPosition(Math.min(textArea.getCaretPosition(), end));
        } else {
            textArea.select(start, end);
        }
    }

    @NotNull
    private static String getLineText(@NotNull String text, @NotNull Element line) {
        int end = Math.min(line.getEndOffset(), text.length());
        String lineText = text.substring(line.getStartOffset(), end);
        return lineText.endsWith("\n") ? lineText.substring(0, lineText.length() - 1) : lineText; //$NON-NLS-1$
    }

    /**
     * Replaces the selection (or the whole text) with the transformed text as one undoable edit and selects the result.
     */
    private static void replaceSelectionOrAll(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull UnaryOperator<String> transform) {
        boolean selection = textArea.getSelectionStart() != textArea.getSelectionEnd();
        int start = selection ? textArea.getSelectionStart() : 0;
        int end = selection ? textArea.getSelectionEnd() : textArea.getDocument().getLength();
        String original = textArea.getText().substring(start, end);
        if (original.isBlank()) {
            return;
        }
        String result = transform.apply(original);
        if (result.equals(original)) {
            return;
        }
        int caret = textArea.getCaretPosition();
        textArea.beginAtomicEdit();
        try {
            textArea.getDocument().remove(start, end - start);
            textArea.getDocument().insertString(start, result, null);
        } catch (BadLocationException e) {
            log.debug(e);
        } finally {
            textArea.endAtomicEdit();
        }
        if (selection) {
            textArea.select(start, start + result.length());
        } else {
            textArea.setCaretPosition(Math.min(caret, textArea.getDocument().getLength()));
        }
    }

    //////////////////////////////////////////////////////////
    // Edit > Advanced

    /**
     * Edit &gt; Advanced: the editing commands of the active query window. The keys are handled by the text area
     * ({@code SqlTextArea}); the menu shows them.
     *
     * @param activeTextArea text area of the active document tab, or null
     */
    @NotNull
    static JMenu createAdvancedMenu(@NotNull Supplier<SqlEditorPanel.SqlTextArea> activeTextArea) {
        JMenu menu = new JMenu(EditorMessages.editor_edit_advanced);
        menu.setMnemonic(KeyEvent.VK_V);
        List<JMenuItem> items = new ArrayList<>();
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_format_sql, null,
            UiKeys.command(KeyEvent.VK_F, InputEvent.SHIFT_DOWN_MASK), SqlEditorPanel.SqlTextArea.Command.FORMAT);
        menu.addSeparator();
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_upper_case, null,
            UiKeys.command(KeyEvent.VK_U, InputEvent.SHIFT_DOWN_MASK), SqlEditorPanel.SqlTextArea.Command.UPPER_CASE);
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_lower_case, null,
            UiKeys.command(KeyEvent.VK_L, InputEvent.SHIFT_DOWN_MASK), SqlEditorPanel.SqlTextArea.Command.LOWER_CASE);
        menu.addSeparator();
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_comment, null, null, SqlEditorPanel.SqlTextArea.Command.COMMENT);
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_uncomment, null, null, SqlEditorPanel.SqlTextArea.Command.UNCOMMENT);
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_toggle_comment, null,
            SqlEditorPanel.SqlTextArea.TOGGLE_COMMENT_KEY, SqlEditorPanel.SqlTextArea.Command.TOGGLE_COMMENT);
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_toggle_block_comment, null,
            UiKeys.command(KeyEvent.VK_SLASH, InputEvent.SHIFT_DOWN_MASK), SqlEditorPanel.SqlTextArea.Command.TOGGLE_BLOCK_COMMENT);
        menu.addSeparator();
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_indent, null,
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), SqlEditorPanel.SqlTextArea.Command.INDENT);
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_outdent, null,
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK), SqlEditorPanel.SqlTextArea.Command.OUTDENT);
        menu.addSeparator();
        // Text tools of the SWT editor
        JMenu trimMenu = new JMenu(EditorMessages.editor_edit_trim);
        addItem(trimMenu, items, activeTextArea, EditorMessages.editor_edit_trim_spaces, null, null, SqlEditorPanel.SqlTextArea.Command.TRIM);
        addItem(trimMenu, items, activeTextArea, EditorMessages.editor_edit_trim_leading, null, null, SqlEditorPanel.SqlTextArea.Command.TRIM_LEADING);
        addItem(trimMenu, items, activeTextArea, EditorMessages.editor_edit_trim_trailing, null, null, SqlEditorPanel.SqlTextArea.Command.TRIM_TRAILING);
        menu.add(trimMenu);
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_morph_list, null, null, SqlEditorPanel.SqlTextArea.Command.MORPH_LIST);
        // The text tools above change the text; the two below take the selection elsewhere
        menu.addSeparator();
        JMenu sourceMenu = new JMenu(EditorMessages.editor_edit_copy_as_source);
        for (SqlTextTools.SourceFormat format : SqlTextTools.SourceFormat.values()) {
            JMenuItem item = new JMenuItem(format.getLabel());
            item.addActionListener(e -> {
                SqlEditorPanel.SqlTextArea textArea = activeTextArea.get();
                if (textArea != null) {
                    textArea.copyAsSourceCode(format);
                }
            });
            sourceMenu.add(item);
        }
        // The format and its options with a preview (SWT's Copy as Source Code dialog); the items above use the options saved there
        sourceMenu.addSeparator();
        JMenuItem sourceOptionsItem = new JMenuItem(EditorMessages.editor_edit_copy_as_source_options);
        sourceOptionsItem.addActionListener(e -> {
            SqlEditorPanel.SqlTextArea textArea = activeTextArea.get();
            if (textArea != null) {
                textArea.showCopyAsSourceDialog();
            }
        });
        sourceMenu.add(sourceOptionsItem);
        menu.add(sourceMenu);
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_search_web, null, null, SqlEditorPanel.SqlTextArea.Command.SEARCH_WEB);
        menu.addSeparator();
        JCheckBoxMenuItem wordWrapItem = new JCheckBoxMenuItem(EditorMessages.editor_edit_word_wrap);
        wordWrapItem.setAccelerator(UiKeys.command(KeyEvent.VK_W, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
        wordWrapItem.addActionListener(e -> {
            SqlEditorPanel.SqlTextArea textArea = activeTextArea.get();
            if (textArea != null) {
                textArea.runCommand(SqlEditorPanel.SqlTextArea.Command.WORD_WRAP);
            }
        });
        menu.add(wordWrapItem);
        // The folding keys are the text area's own (RSyntaxTextArea: the command key and the numeric keypad); the menu shows them
        JMenu foldingMenu = new JMenu(EditorMessages.editor_edit_folding);
        addItem(foldingMenu, items, activeTextArea, EditorMessages.editor_edit_fold_collapse, UiKeys.getText(UiKeys.command(KeyEvent.VK_SUBTRACT)), null,
            SqlEditorPanel.SqlTextArea.Command.COLLAPSE_FOLD);
        addItem(foldingMenu, items, activeTextArea, EditorMessages.editor_edit_fold_expand, UiKeys.getText(UiKeys.command(KeyEvent.VK_ADD)), null,
            SqlEditorPanel.SqlTextArea.Command.EXPAND_FOLD);
        addItem(foldingMenu, items, activeTextArea, EditorMessages.editor_edit_fold_collapse_all, UiKeys.getText(UiKeys.command(KeyEvent.VK_DIVIDE)), null,
            SqlEditorPanel.SqlTextArea.Command.COLLAPSE_ALL_FOLDS);
        addItem(foldingMenu, items, activeTextArea, EditorMessages.editor_edit_fold_expand_all, UiKeys.getText(UiKeys.command(KeyEvent.VK_MULTIPLY)), null,
            SqlEditorPanel.SqlTextArea.Command.EXPAND_ALL_FOLDS);
        addItem(foldingMenu, items, activeTextArea, EditorMessages.editor_edit_fold_collapse_comments, null, null,
            SqlEditorPanel.SqlTextArea.Command.COLLAPSE_COMMENT_FOLDS);
        menu.add(foldingMenu);
        menu.addSeparator();
        addItem(menu, items, activeTextArea, EditorMessages.editor_edit_insert_template, null,
            SqlEditorPanel.SqlTextArea.INSERT_TEMPLATE_KEY, SqlEditorPanel.SqlTextArea.Command.INSERT_TEMPLATE);
        menu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                SqlEditorPanel.SqlTextArea textArea = activeTextArea.get();
                boolean editable = textArea != null && textArea.isEditable();
                // Commands that do not change the text work in read-only text areas too (DDL tabs)
                items.forEach(item -> item.setEnabled(textArea != null
                    && (editable || !((SqlEditorPanel.SqlTextArea.Command) item.getClientProperty(COMMAND_KEY)).isEdit())));
                sourceMenu.setEnabled(textArea != null);
                // Folding can be off (Options > Editor > Code Editing)
                foldingMenu.setEnabled(textArea != null && textArea.isCodeFoldingEnabled());
                wordWrapItem.setEnabled(textArea != null);
                wordWrapItem.setSelected(textArea != null && textArea.getLineWrap());
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });
        return menu;
    }

    /**
     * Client property of an Edit &gt; Advanced item: its {@link SqlEditorPanel.SqlTextArea.Command}.
     */
    private static final String COMMAND_KEY = "chromite.editCommand"; //$NON-NLS-1$

    private static void addItem(
        @NotNull JMenu menu,
        @NotNull List<JMenuItem> items,
        @NotNull Supplier<SqlEditorPanel.SqlTextArea> activeTextArea,
        @NotNull String text,
        @Nullable String keyText,
        @Nullable KeyStroke shortcut,
        @NotNull SqlEditorPanel.SqlTextArea.Command command
    ) {
        String keys = keyText;
        if (shortcut != null && shortcut.getKeyCode() == KeyEvent.VK_TAB) {
            // Tab must stay the text area's key: named in the text, not registered as a window accelerator
            keys = shortcut.getModifiers() == 0 ? "Tab" : "Shift+Tab"; //$NON-NLS-1$ //$NON-NLS-2$
            shortcut = null;
        }
        // Keys that are not accelerators (the text area's own folding keys, Tab) are named in the item text
        JMenuItem item = new JMenuItem(keys == null ? text : text + "    (" + keys + ")"); //$NON-NLS-1$ //$NON-NLS-2$
        item.setAccelerator(shortcut);
        item.putClientProperty(COMMAND_KEY, command);
        item.addActionListener(e -> {
            SqlEditorPanel.SqlTextArea textArea = activeTextArea.get();
            if (textArea != null) {
                textArea.requestFocusInWindow();
                textArea.runCommand(command);
            }
        });
        items.add(item);
        menu.add(item);
    }

    //////////////////////////////////////////////////////////
    // Settings (Tools > Options)

    /**
     * Saved formatter id ({@link #FORMATTER_DEFAULT} or {@link #FORMATTER_COMPACT}; other formatters show as default).
     */
    @NotNull
    static String getFormatterId() {
        String id = getPreferences().getString(SQLModelPreferences.SQL_FORMAT_FORMATTER);
        return FORMATTER_COMPACT.equalsIgnoreCase(id) ? FORMATTER_COMPACT : FORMATTER_DEFAULT;
    }

    /**
     * Saved keyword case, or null for the database's own case (the default).
     */
    @Nullable
    static DBPIdentifierCase getKeywordCase() {
        String name = getPreferences().getString(ModelPreferences.SQL_FORMAT_KEYWORD_CASE);
        return CommonUtils.isEmpty(name) ? null : CommonUtils.valueOf(DBPIdentifierCase.class, name.toUpperCase(Locale.ENGLISH), null);
    }

    static void saveFormatSettings(@NotNull String formatterId, @Nullable DBPIdentifierCase keywordCase) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(SQLModelPreferences.SQL_FORMAT_FORMATTER, formatterId);
        preferences.setValue(ModelPreferences.SQL_FORMAT_KEYWORD_CASE, keywordCase == null ? "" : keywordCase.name()); //$NON-NLS-1$
        PrefUtils.savePreferenceStore(preferences);
    }

    /**
     * A formatter option of the model ({@link ModelPreferences#SQL_FORMAT_LF_BEFORE_COMMA},
     * {@link ModelPreferences#SQL_FORMAT_BREAK_BEFORE_CLOSE_BRACKET}, {@link ModelPreferences#SQL_FORMAT_INSERT_DELIMITERS_IN_EMPTY_LINES}).
     */
    static boolean getFormatOption(@NotNull String key) {
        return getPreferences().getBoolean(key);
    }

    static void setFormatOption(@NotNull String key, boolean value) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(key, value);
        PrefUtils.savePreferenceStore(preferences);
    }

    static int getIndentSize() {
        DBPPreferenceStore preferences = getPreferences();
        return preferences.contains(PREF_INDENT_SIZE)
            ? Math.clamp(preferences.getInt(PREF_INDENT_SIZE), MIN_INDENT_SIZE, MAX_INDENT_SIZE) : DEFAULT_INDENT_SIZE;
    }

    static void saveIndentSize(int size) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_INDENT_SIZE, size);
        PrefUtils.savePreferenceStore(preferences);
    }

    static boolean isIndentTabs() {
        return getPreferences().getBoolean(PREF_INDENT_TABS);
    }

    static void setIndentTabs(boolean tabs) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_INDENT_TABS, tabs);
        PrefUtils.savePreferenceStore(preferences);
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        return DBWorkbench.getPlatform().getPreferenceStore();
    }
}
