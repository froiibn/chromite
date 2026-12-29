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
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLException;
import org.jkiss.utils.xml.XMLUtils;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.DocumentFilter;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL templates of the editor: type a template name and press Tab to insert it ({@code sel} + Tab).
 *
 * 설계: SWT 편집기의 템플릿({@code SQLTemplatesRegistry}, {@code SQLTemplateStore})은 JFace 템플릿 저장소라 SWT UI 플러그인에만 있다.
 * 같은 데이터를 Swing에서 쓰도록 필요한 부분만 다시 만들었다.
 * <ul>
 *     <li>기본 템플릿: SWT 플러그인의 {@code templates/default-templates.xml} 다섯 개(같은 id)와 Chromite의 짧은 이름 템플릿(sel, ins, upd, del).</li>
 *     <li>사용자 템플릿은 SWT와 같은 작업 공간 설정 파일({@value #CONFIG_FILE}, {@code DBConfigurationController})에 JFace
 *     {@code TemplateReaderWriter} 형식으로 둔다: id가 없는 항목은 사용자 템플릿, id가 기본 템플릿과 같으면 그 기본 템플릿을 바꾼 것,
 *     {@code deleted="true"}면 지운 것이다. 그래서 같은 작업 공간의 SWT 제품과 템플릿을 함께 쓴다.</li>
 *     <li>변수: {@code ${name}}(또는 {@code ${name:type(args)}})은 이름 글자로 넣고, 넣은 뒤 첫 변수를 선택한다. 템플릿을 넣은 동안에는
 *     SWT의 linked mode처럼 같은 이름 변수의 모든 자리가 함께 바뀌고, Tab이 다음 변수로, 마지막 변수 뒤에는 {@code ${cursor}}(없으면 템플릿 끝)로,
 *     Shift+Tab이 앞 변수로 옮겨 가며 변수나 끝 자리에서 누른 Esc가 세션을 끝낸다({@link Session}). {@code $$}는 {@code $}다. 여러 줄 템플릿은 현재 줄의 들여쓰기를 이어 간다.
 *     변수의 형식({@link Variable}, 없으면 이름)이 {@code table}·{@code column}이면 그 변수에 들어가면 연결의 테이블·열 이름을 목록으로
 *     보인다({@link SqlTemplateValues}, SWT의 변수 해석기). 그 밖의 형식은 이름 글자만 넣는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-08 설정 가져오기·되돌리기가 파일을 바꾼 뒤 다시 읽게 {@link #reload()} (docs/chromite/settings-transfer.md)
 * - 2026-11-28 여러 문장 템플릿이 잘 안 되던 결함(VOC V190): 같은 이름 변수는 첫 자리만 바뀌고 나머지는 변수 이름으로 남았고
 *   ({@code delete ... where deptno = deptno}), Tab이 마지막 변수 뒤 첫 변수로 돌아가 {@code ${cursor}}에 닿지 않았으며, 템플릿 바로 뒤에 친
 *   글까지 템플릿으로 쳐서 다음 템플릿 이름의 Tab을 가로챘다. 변수 자리를 묶어 함께 고치고 세션 끝을 정했다({@link Session}).
 *   템플릿 끝의 자기 이름을 다음 Tab이 다시 펼치지 않는다. 범위를 받는 {@link #expand(SqlEditorPanel.SqlTextArea, Template, int, int)}:
 *   Ctrl+K Ctrl+X 목록이 캐럿 앞 낱말까지 지웠다 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-12-15 변수 형식·인자를 읽어 둠({@link Variable}), 세션이 지금 변수와 그 글을 알려 주고 고른 값을 넣음({@link Session#replaceCurrent}):
 *   테이블·열 변수의 이름 목록 (작업 412, SWT 대조 B-S29, docs/chromite/swing-sql-editor-plus.md "템플릿")
 * - 2026-12-16 {@link Session} 주석이 끝 자리를 "SWT linked mode를 나온 것과 같다"고 했으나 SWT는 끝 자리에서 Tab이 첫 변수로 돌아갔다:
 *   다른 점(끝의 Tab, Shift+Tab, Esc)을 적음. 동작은 그대로 (작업 420)
 * - 2026-12-16 Shift+Tab이 앞 변수로 감({@link Session#backTab()}, 첫 변수에서는 끝 자리, 끝 자리에서는 마지막 변수), 캐럿이 변수나 끝 자리에
 *   있을 때의 Esc가 세션을 끝냄({@link Session#isAtPosition()}):
 *   SWT linked mode처럼. Shift+Tab은 편집기의 내어쓰기라 줄을 고쳐 세션이 끝났고, scgb는 테이블을 고른 뒤 열 변수로 돌아갈 수 없었다 (작업 422)
 * - 2026-12-29 템플릿 파일을 읽지 못했으면 저장하지 않음: 기본 템플릿만으로 사용자의 템플릿을 덮어썼다 (작업 1261, docs/chromite/settings-files.md)
 * - 2026-12-29 {@link #isUnread}: 설정 가져오기가 읽지 못한 파일을 백업하지 않음 (작업 1292, docs/chromite/settings-files.md)
 */
final class SqlTemplates {

    private static final Log log = Log.getLog(SqlTemplates.class);

    /**
     * Workspace configuration file of the custom templates ({@code SQLTemplateStore.TEMPLATES_CONFIG_XML}).
     */
    static final String CONFIG_FILE = "templates.xml"; //$NON-NLS-1$
    private static final String CONTEXT = "sql"; //$NON-NLS-1$
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([^}]*)}|\\$\\$"); //$NON-NLS-1$
    private static final String CURSOR_VARIABLE = "cursor"; //$NON-NLS-1$

    /**
     * One template.
     *
     * @param id      id of a built-in template, null for a template the user added
     * @param enabled disabled templates are not inserted
     */
    record Template(@Nullable String id, @NotNull String name, @NotNull String description, @NotNull String pattern, boolean enabled) {
    }

    /**
     * Built-in templates. The first five are the defaults of the SWT SQL editor (same ids and English text).
     * Descriptions follow the UI language; only a built-in template the user changed is saved, with its text as shown.
     */
    static final List<Template> DEFAULTS = List.of(
        new Template("com.seizia.chromite.templates.scount", "scount", EditorMessages.editor_templates_default_scount, "select count(*) from ${table};", true), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new Template("com.seizia.chromite.templates.swhere", "swhere", EditorMessages.editor_templates_default_swhere, //$NON-NLS-1$ //$NON-NLS-2$
            "select * from ${table} where ${column}='${value}';", true), //$NON-NLS-1$
        new Template("com.seizia.chromite.templates.scgb", "scgb", EditorMessages.editor_templates_default_scgb, //$NON-NLS-1$ //$NON-NLS-2$
            "select ${col:column(table)},count(*)\n    from ${table} t group by ${col};", true), //$NON-NLS-1$
        new Template("com.seizia.chromite.templates.scob", "sob", EditorMessages.editor_templates_default_sob, //$NON-NLS-1$ //$NON-NLS-2$
            "select * from ${table} t order by ${column};", true), //$NON-NLS-1$
        new Template("com.seizia.chromite.templates.sf", "sf", "select * from ", "select * from ${table};", true), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-4$
        new Template("com.seizia.chromite.templates.sel", "sel", EditorMessages.editor_templates_default_sel, "select * from ${table};", true), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new Template("com.seizia.chromite.templates.ins", "ins", EditorMessages.editor_templates_default_ins, //$NON-NLS-1$ //$NON-NLS-2$
            "insert into ${table} (${columns})\nvalues (${values});", true), //$NON-NLS-1$
        new Template("com.seizia.chromite.templates.upd", "upd", EditorMessages.editor_templates_default_upd, //$NON-NLS-1$ //$NON-NLS-2$
            "update ${table}\nset ${column} = ${value}\nwhere ${condition};", true), //$NON-NLS-1$
        new Template("com.seizia.chromite.templates.del", "del", EditorMessages.editor_templates_default_del, //$NON-NLS-1$ //$NON-NLS-2$
            "delete from ${table}\nwhere ${condition};", true) //$NON-NLS-1$
    );

    // EDT only
    @Nullable
    private static List<Template> templates;
    // Saving would write only the built-in templates
    @Nullable
    private static Throwable readError;

    private SqlTemplates() {
    }

    /**
     * Built-in templates (with the user's changes) followed by the user's own, in that order.
     */
    @NotNull
    static synchronized List<Template> getTemplates() {
        if (templates == null) {
            templates = load();
        }
        return templates;
    }

    @NotNull
    private static List<Template> load() {
        Map<String, Template> byId = new LinkedHashMap<>();
        for (Template template : DEFAULTS) {
            byId.put(template.id(), template);
        }
        List<Template> custom = new ArrayList<>();
        readError = null;
        try {
            String content = DBWorkbench.getPlatform().getProductConfigurationController().loadConfigurationFile(CONFIG_FILE);
            if (!CommonUtils.isEmpty(content)) {
                Element root = XMLUtils.parseDocument(new StringReader(content)).getDocumentElement();
                for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
                    if (!(node instanceof Element element) || !"template".equals(element.getTagName())) { //$NON-NLS-1$
                        continue;
                    }
                    String id = CommonUtils.nullIfEmpty(element.getAttribute("id")); //$NON-NLS-1$
                    boolean deleted = CommonUtils.toBoolean(element.getAttribute("deleted")); //$NON-NLS-1$
                    String context = element.getAttribute("context"); //$NON-NLS-1$
                    if (!CommonUtils.isEmpty(context) && !CONTEXT.equals(context)) {
                        continue;
                    }
                    Template template = new Template(id, element.getAttribute("name"), element.getAttribute("description"), //$NON-NLS-1$ //$NON-NLS-2$
                        element.getTextContent(), !"false".equals(element.getAttribute("enabled"))); //$NON-NLS-1$ //$NON-NLS-2$
                    if (id != null && byId.containsKey(id)) {
                        if (deleted) {
                            byId.remove(id);
                        } else {
                            byId.put(id, template);
                        }
                    } else if (!deleted) {
                        // Templates contributed by plugins that are not in this product are kept as the user's own
                        custom.add(new Template(null, template.name(), template.description(), template.pattern(), template.enabled()));
                    }
                }
            }
        } catch (DBException | XMLException e) {
            log.warn("Can't read the SQL templates", e);
            readError = e;
        }
        List<Template> result = new ArrayList<>(byId.values());
        result.addAll(custom);
        return result;
    }

    /**
     * Reads the templates from the configuration file again when they are next used (Import Settings wrote the file).
     */
    static synchronized void reload() {
        templates = null;
    }

    /**
     * Whether the user's templates could not be read.
     */
    static synchronized boolean isUnread() {
        getTemplates();
        return readError != null;
    }

    /**
     * Saves the templates: built-in ones that were changed or removed, and the user's own.
     */
    static synchronized void save(@NotNull List<Template> newTemplates) throws DBException {
        if (readError != null) {
            throw new DBException(EditorMessages.editor_templates_not_saved_unread, readError);
        }
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?><templates>"); //$NON-NLS-1$
        for (Template builtIn : DEFAULTS) {
            Template current = newTemplates.stream().filter(t -> builtIn.id().equals(t.id())).findFirst().orElse(null);
            if (current == null) {
                appendTemplate(xml, builtIn, true);
            } else if (!current.equals(builtIn)) {
                appendTemplate(xml, current, false);
            }
        }
        for (Template template : newTemplates) {
            if (template.id() == null) {
                appendTemplate(xml, template, false);
            }
        }
        xml.append("</templates>"); //$NON-NLS-1$
        DBWorkbench.getPlatform().getProductConfigurationController().saveConfigurationFile(CONFIG_FILE, xml.toString());
        templates = List.copyOf(newTemplates);
    }

    private static void appendTemplate(@NotNull StringBuilder xml, @NotNull Template template, boolean deleted) {
        xml.append("<template autoinsert=\"true\" context=\"").append(CONTEXT).append('"') //$NON-NLS-1$
            .append(" deleted=\"").append(deleted).append('"') //$NON-NLS-1$
            .append(" description=\"").append(XMLUtils.escapeXml(template.description())).append('"') //$NON-NLS-1$
            .append(" enabled=\"").append(template.enabled()).append('"'); //$NON-NLS-1$
        if (template.id() != null) {
            xml.append(" id=\"").append(XMLUtils.escapeXml(template.id())).append('"'); //$NON-NLS-1$
        }
        xml.append(" name=\"").append(XMLUtils.escapeXml(template.name())).append("\">") //$NON-NLS-1$ //$NON-NLS-2$
            .append(XMLUtils.escapeXml(template.pattern()))
            .append("</template>"); //$NON-NLS-1$
    }

    /**
     * The enabled template whose name is the word just before the caret (no selection), or null.
     */
    @Nullable
    static Template findAtCaret(@NotNull SqlEditorPanel.SqlTextArea textArea) {
        if (!textArea.isEditable() || textArea.getSelectionStart() != textArea.getSelectionEnd()) {
            return null;
        }
        String word = getWordBeforeCaret(textArea);
        if (word.isEmpty()) {
            return null;
        }
        for (Template template : getTemplates()) {
            if (template.enabled() && template.name().equalsIgnoreCase(word)) {
                return template;
            }
        }
        return null;
    }

    @NotNull
    private static String getWordBeforeCaret(@NotNull SqlEditorPanel.SqlTextArea textArea) {
        int caret = textArea.getCaretPosition();
        Document document = textArea.getDocument();
        try {
            if (caret < document.getLength() && isWordPart(document.getText(caret, 1).charAt(0))) {
                // In the middle of a word
                return "";
            }
            int start = caret;
            while (start > 0 && isWordPart(document.getText(start - 1, 1).charAt(0))) {
                start--;
            }
            return document.getText(start, caret - start);
        } catch (BadLocationException e) {
            return "";
        }
    }

    private static boolean isWordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * Replaces the template name before the caret with the template (Tab after a name), see {@link #expand(SqlEditorPanel.SqlTextArea, Template, int, int)}.
     */
    @Nullable
    static Session expand(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull Template template) {
        int caret = textArea.getCaretPosition();
        return expand(textArea, template, caret - getWordBeforeCaret(textArea).length(), caret);
    }

    /**
     * Replaces the text from start to end with the template, selects its first variable (or puts the caret on
     * {@code ${cursor}}, else at the end) and returns the session that moves between the variables with Tab.
     */
    @Nullable
    static Session expand(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull Template template, int start, int end) {
        Document document = textArea.getDocument();
        String indent = getLineIndent(textArea, start);

        StringBuilder text = new StringBuilder();
        // Every occurrence of every variable in the order of the text: variable index, start, end
        List<int[]> occurrences = new ArrayList<>();
        Map<String, Integer> variables = new LinkedHashMap<>();
        List<Variable> variableList = new ArrayList<>();
        int cursor = -1;
        int cursorOrder = 0;
        String pattern = template.pattern().replace("\r\n", "\n").replace("\n", "\n" + indent); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        Matcher matcher = VARIABLE.matcher(pattern);
        int last = 0;
        while (matcher.find()) {
            text.append(pattern, last, matcher.start());
            last = matcher.end();
            if (matcher.group(1) == null) {
                text.append('$');
                continue;
            }
            String variable = matcher.group(1);
            int colon = variable.indexOf(':');
            String name = (colon < 0 ? variable : variable.substring(0, colon)).trim();
            if (name.equalsIgnoreCase(CURSOR_VARIABLE)) {
                cursor = text.length();
                cursorOrder = occurrences.size();
                continue;
            }
            String key = name.toLowerCase(Locale.ENGLISH);
            Integer index = variables.get(key);
            if (index == null) {
                index = variables.size();
                variables.put(key, index);
                variableList.add(parseVariable(name, colon < 0 ? null : variable.substring(colon + 1)));
            }
            occurrences.add(new int[]{index, start + text.length(), start + text.length() + name.length()});
            text.append(name);
        }
        text.append(pattern.substring(last));

        textArea.beginAtomicEdit();
        try {
            document.remove(start, end - start);
            document.insertString(start, text.toString(), null);
        } catch (BadLocationException e) {
            log.debug(e);
            return null;
        } finally {
            textArea.endAtomicEdit();
        }
        int exit = start + (cursor >= 0 ? cursor : text.length());
        Session session = new Session(textArea, occurrences, variableList, exit, cursor >= 0 ? cursorOrder : occurrences.size());
        session.select(0);
        return session;
    }

    /**
     * A template variable: its name, and its type and arguments as in JFace ({@code ${name:type(arg, 'arg')}}; without a
     * type the type is the name, so {@code ${table}} is a table variable).
     */
    record Variable(@NotNull String name, @NotNull String type, @NotNull List<String> params) {
    }

    @NotNull
    private static Variable parseVariable(@NotNull String name, @Nullable String typeText) {
        if (typeText == null || typeText.isBlank()) {
            return new Variable(name, name, List.of());
        }
        int open = typeText.indexOf('(');
        String type = (open < 0 ? typeText : typeText.substring(0, open)).trim();
        List<String> params = new ArrayList<>();
        int close = typeText.lastIndexOf(')');
        if (open >= 0 && close > open) {
            for (String param : typeText.substring(open + 1, close).split(",")) { //$NON-NLS-1$
                String value = param.strip();
                if (value.length() >= 2 && value.startsWith("'") && value.endsWith("'")) { //$NON-NLS-1$ //$NON-NLS-2$
                    value = value.substring(1, value.length() - 1);
                }
                if (!value.isEmpty()) {
                    params.add(value);
                }
            }
        }
        return new Variable(name, type.isEmpty() ? name : type, List.copyOf(params));
    }

    @NotNull
    private static String getLineIndent(@NotNull SqlEditorPanel.SqlTextArea textArea, int offset) {
        javax.swing.text.Element root = textArea.getDocument().getDefaultRootElement();
        javax.swing.text.Element line = root.getElement(root.getElementIndex(offset));
        try {
            String text = textArea.getDocument().getText(line.getStartOffset(), offset - line.getStartOffset());
            return text.substring(0, text.length() - text.stripLeading().length());
        } catch (BadLocationException e) {
            return "";
        }
    }

    /**
     * What Tab and Shift+Tab do while a template session is open ({@link Session#tab()}, {@link Session#backTab()}).
     */
    enum TabResult {
        /** Another variable or the end of the template is selected. */
        MOVED,
        /** The caret is at the end of the template: a plain Tab, never the template name the template itself just inserted. */
        PLAIN,
        /** The caret is somewhere else: the session is over, Tab works as usual. */
        OUTSIDE
    }

    /**
     * Variables of an inserted template, edited as in the SWT editor's linked mode.
     *
     * 설계: 같은 이름 변수의 모든 자리를 한 변수로 묶는다. 한 자리를 고치면 문서 필터({@link LinkedEdits})가 같은 편집을 다른 자리에도
     * 한다(여러 문장 템플릿의 {@code ${table}}이 첫 문장에만 들어가고 나머지는 변수 이름으로 남던 결함). 자리의 오프셋은 Swing
     * {@code Position}이 아니라 이 세션이 편집마다 직접 고친다: {@code Position}은 바꾼 변수 자리가 빈 범위로 줄고, 템플릿 끝은 바로 뒤에
     * 친 글까지 늘어나 다음 템플릿의 Tab을 가로챘다. Tab은 다음 변수, 마지막 변수 뒤에는 {@code ${cursor}}(없으면 템플릿 끝)로 간다. 그 끝
     * 자리에서는 어떤 편집이든 세션을 끝내고(SWT linked mode와 같다), 거기서 누른 Tab은 보통 Tab이다(템플릿이 자기 이름으로 끝나면 다시
     * 펼쳐지던 결함). SWT는 끝 자리도 Tab 자리로 두어 거기서 Tab을 누르면 첫 변수로 돌아갔다. 이것만 SWT와 다르다.
     * Shift+Tab은 SWT의 맨 위 linked mode(순환 켬)처럼 앞 변수로, 첫 변수에서는 끝 자리로, 끝 자리에서는 마지막 변수로 간다({@link #backTab()}):
     * 열 변수가 테이블 변수보다 앞인 템플릿(scgb)도 테이블을 고른 뒤 열 변수로 돌아가 그 테이블의 열을 고른다. 끝 자리로 가는 것은 세션을
     * 끝내지 않으므로 거기서 다시 Shift+Tab을 누르면 마지막 변수로 돌아온다.
     * 변수 밖을 고치거나(입력, 되돌리기 포함), 다른 곳에서 Tab·Shift+Tab을 누르면 세션이 끝난다. Esc는 캐럿(선택)이 변수 자리 안이나 끝 자리에
     * 있을 때만({@link #isAtPosition()}) 세션을 끝낸다({@link #finish()}). 캐럿을 다른 곳으로 옮겼으면 사용자는 템플릿을 떠난 것이라(SWT는 그때
     * linked mode를 나왔다) Esc는 세션이 없을 때처럼 부모 창의 키로 넘어가고, 남은 세션은 위처럼 밖의 편집이나 다른 곳의 Tab·Shift+Tab에서 끝난다.
     */
    static final class Session implements DocumentListener {
        private final SqlEditorPanel.SqlTextArea textArea;
        private final AbstractDocument document;
        @Nullable
        private final DocumentFilter previousFilter;
        // Occurrences in the order of the text: variable index, start, end (document offsets, kept up to date by every edit)
        private final List<int[]> occurrences;
        // By variable index
        private final List<Variable> variables;
        private final int variableCount;
        // ${cursor} or the end of the template, and the number of occurrences before it
        private int exit;
        private final int exitOrder;
        private int current;
        private boolean active = true;
        // The session's own edits are running (the listener ignores their events)
        private boolean editing;

        private Session(@NotNull SqlEditorPanel.SqlTextArea textArea, @NotNull List<int[]> occurrences, @NotNull List<Variable> variables,
                        int exit, int exitOrder) {
            this.textArea = textArea;
            this.document = (AbstractDocument) textArea.getDocument();
            this.previousFilter = document.getDocumentFilter();
            this.occurrences = occurrences;
            this.variables = variables;
            this.variableCount = variables.size();
            this.exit = exit;
            this.exitOrder = exitOrder;
            document.setDocumentFilter(new LinkedEdits());
            document.addDocumentListener(this);
        }

        boolean isActive() {
            return active;
        }

        /**
         * Ends the session: the text stays as it is.
         */
        void finish() {
            if (active) {
                active = false;
                document.setDocumentFilter(previousFilter);
                document.removeDocumentListener(this);
            }
        }

        @NotNull
        TabResult tab() {
            if (active && textArea.getDocument() == document) {
                if (current == variableCount) {
                    // At the exit: the session is over, this Tab is a plain one (SWT went back to the first variable)
                    boolean atExit = textArea.getSelectionStart() == exit && textArea.getSelectionEnd() == exit;
                    finish();
                    return atExit ? TabResult.PLAIN : TabResult.OUTSIDE;
                }
                int index = findOccurrence(textArea.getSelectionStart(), textArea.getSelectionEnd());
                if (index >= 0) {
                    select(occurrences.get(index)[0] + 1);
                    return TabResult.MOVED;
                }
            }
            finish();
            return TabResult.OUTSIDE;
        }

        /**
         * Shift+Tab: the previous variable; from the first one the end of the template and from the end the last variable,
         * as SWT's linked mode cycled (its exit position was the last tab stop). Never {@link TabResult#PLAIN}.
         */
        @NotNull
        TabResult backTab() {
            if (active && textArea.getDocument() == document) {
                if (current == variableCount) {
                    if (variableCount > 0 && textArea.getSelectionStart() == exit && textArea.getSelectionEnd() == exit) {
                        select(variableCount - 1);
                        return TabResult.MOVED;
                    }
                } else {
                    int index = findOccurrence(textArea.getSelectionStart(), textArea.getSelectionEnd());
                    if (index >= 0) {
                        int variable = occurrences.get(index)[0];
                        // select(variableCount) puts the caret on the exit
                        select(variable == 0 ? variableCount : variable - 1);
                        return TabResult.MOVED;
                    }
                }
            }
            finish();
            return TabResult.OUTSIDE;
        }

        /**
         * The variable Tab or Shift+Tab moved to (selected first), or null after the last one or when the session is over.
         */
        @Nullable
        Variable getCurrentVariable() {
            return active && current < variableCount ? variables.get(current) : null;
        }

        /**
         * Whether the selection is still the first occurrence of the current variable (nothing typed or moved since).
         */
        boolean isCurrentSelected() {
            int[] occurrence = getFirstOccurrence(current);
            return occurrence != null && textArea.getSelectionStart() == occurrence[1] && textArea.getSelectionEnd() == occurrence[2];
        }

        /**
         * The text of a variable now (its first occurrence), or null if the template has no variable of that name.
         */
        @Nullable
        String getText(@NotNull String variableName) {
            for (int i = 0; i < variableCount; i++) {
                int[] occurrence = getFirstOccurrence(i);
                if (variables.get(i).name().equalsIgnoreCase(variableName) && occurrence != null) {
                    try {
                        return document.getText(occurrence[1], occurrence[2] - occurrence[1]);
                    } catch (BadLocationException e) {
                        return null;
                    }
                }
            }
            return null;
        }

        /**
         * Replaces the current variable's text in all its occurrences (a value chosen from its list) and selects it.
         */
        void replaceCurrent(@NotNull String value) {
            int variable = current;
            int[] occurrence = getFirstOccurrence(variable);
            if (occurrence == null || !textArea.isEditable()) {
                return;
            }
            textArea.select(occurrence[1], occurrence[2]);
            // Through the filter: every occurrence of the variable takes the value
            textArea.replaceSelection(value);
            int[] replaced = getFirstOccurrence(variable);
            if (replaced != null) {
                textArea.select(replaced[1], replaced[2]);
            }
        }

        @Nullable
        private int[] getFirstOccurrence(int variable) {
            if (!active || variable >= variableCount) {
                return null;
            }
            for (int[] occurrence : occurrences) {
                if (occurrence[0] == variable) {
                    return occurrence;
                }
            }
            return null;
        }

        /**
         * Selects the first occurrence of the variable, or puts the caret on the exit after the last variable.
         */
        private void select(int variable) {
            current = variable;
            for (int[] occurrence : occurrences) {
                if (occurrence[0] == variable) {
                    textArea.select(occurrence[1], occurrence[2]);
                    return;
                }
            }
            current = variableCount;
            textArea.setCaretPosition(exit);
        }

        /**
         * Whether the session is open and the selection is at one of its places: inside (or exactly selecting) a variable
         * occurrence, or the caret on the exit. Esc belongs to the session only there; with the caret elsewhere the user has
         * left the template (SWT left linked mode then) and Esc goes to whatever handles it without a session.
         */
        boolean isAtPosition() {
            if (!active || textArea.getDocument() != document) {
                return false;
            }
            int from = textArea.getSelectionStart();
            int to = textArea.getSelectionEnd();
            return (from == exit && to == exit) || findOccurrence(from, to) >= 0;
        }

        /**
         * The occurrence that holds the range (the current variable's first), or -1.
         */
        private int findOccurrence(int from, int to) {
            int found = -1;
            for (int i = 0; i < occurrences.size(); i++) {
                int[] occurrence = occurrences.get(i);
                if (occurrence[1] <= from && to <= occurrence[2]) {
                    if (occurrence[0] == current) {
                        return i;
                    }
                    if (found < 0) {
                        found = i;
                    }
                }
            }
            return found;
        }

        /**
         * An edit of the document: inside a variable it is made in every occurrence of that variable, outside it ends the session.
         */
        private void edit(@NotNull DocumentFilter.FilterBypass bypass, int offset, int length, @Nullable String text, @Nullable AttributeSet attributes)
            throws BadLocationException {
            // After the last variable (at the exit) every edit ends the session
            int index = active && current < variableCount ? findOccurrence(offset, offset + length) : -1;
            if (index < 0) {
                finish();
                bypass.replace(offset, length, text, attributes);
                return;
            }
            int variable = occurrences.get(index)[0];
            int relative = offset - occurrences.get(index)[1];
            int inserted = text == null ? 0 : text.length();
            boolean linked = occurrences.stream().filter(o -> o[0] == variable).count() > 1;
            editing = true;
            if (linked) {
                // One undo step for all occurrences
                textArea.beginAtomicEdit();
            }
            try {
                // From the last occurrence: the offsets of the earlier ones stay valid. All occurrences hold the same text.
                for (int i = occurrences.size() - 1; i >= 0; i--) {
                    int[] occurrence = occurrences.get(i);
                    if (occurrence[0] != variable) {
                        continue;
                    }
                    int at = occurrence[1] + relative;
                    int removed = Math.clamp(occurrence[2] - at, 0, length);
                    bypass.replace(at, removed, text, attributes);
                    shift(i, inserted - removed);
                }
            } finally {
                if (linked) {
                    textArea.endAtomicEdit();
                }
                editing = false;
            }
        }

        /**
         * The occurrence grew or shrank by delta: the occurrences and the exit after it move.
         */
        private void shift(int index, int delta) {
            occurrences.get(index)[2] += delta;
            for (int i = index + 1; i < occurrences.size(); i++) {
                occurrences.get(i)[1] += delta;
                occurrences.get(i)[2] += delta;
            }
            if (exitOrder > index) {
                exit += delta;
            }
        }

        @Override
        public void insertUpdate(DocumentEvent e) {
            changedOutside();
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            changedOutside();
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            // Attributes only
        }

        private void changedOutside() {
            // Undo, redo and other changes that do not go through the filter: the offsets are no longer known
            if (!editing) {
                finish();
            }
        }

        /**
         * Every edit of the document while the session is open.
         */
        private final class LinkedEdits extends DocumentFilter {
            @Override
            public void insertString(FilterBypass fb, int offset, String string, AttributeSet attr) throws BadLocationException {
                edit(fb, offset, 0, string, attr);
            }

            @Override
            public void remove(FilterBypass fb, int offset, int length) throws BadLocationException {
                edit(fb, offset, length, null, null);
            }

            @Override
            public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs) throws BadLocationException {
                edit(fb, offset, length, text, attrs);
            }
        }
    }
}
