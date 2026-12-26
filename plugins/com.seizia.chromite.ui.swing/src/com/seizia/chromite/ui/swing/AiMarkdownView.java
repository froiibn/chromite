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
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.AiMessages;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.text.DefaultCaret;
import javax.swing.text.Element;
import javax.swing.text.StyleConstants;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.InlineView;
import java.awt.*;
import java.awt.event.MouseWheelEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shows the model's Markdown answer: text blocks and tables as HTML, fenced code blocks as read-only SQL editors with Copy and
 * Open in Editor buttons.
 *
 * 설계:
 * <ul>
 *     <li>Markdown 라이브러리를 더하지 않고 모델 답에 실제로 나오는 부분만 해석한다: 제목, 굵게·기울임, 인라인 코드, 목록, 인용, 표, 가로줄,
 *     울타리 코드 블록. 글 블록은 {@link JEditorPane}(HTML)이고 글꼴·색은 컴포넌트 값을 따른다({@link JEditorPane#HONOR_DISPLAY_PROPERTIES}).
 *     모델 글은 HTML로 쓰기 전에 모두 이스케이프한다(모델이 낸 HTML·스크립트는 글자로만 보인다).</li>
 *     <li>표는 글과 떨어진 블록이다({@link TableBlock}). 좁은 패널에서 뒤쪽 열을 볼 수 있으려면 표만 가로로 스크롤해야 한다.</li>
 *     <li>코드 블록은 쿼리 창과 같은 SQL 편집기 색({@code SqlEditorPanel.SqlTextArea#applyTheme})으로 보이고, "쿼리 창에서 열기"는
 *     대화의 연결로 새 쿼리 창을 연다(실행하지 않음).</li>
 *     <li>스트리밍: 글이 늘 때마다 블록 목록을 다시 해석하되, 바뀌지 않은 앞 블록의 컴포넌트는 그대로 두고 바뀐 블록부터 고친다. 긴 답에서도
 *     이미 읽은 부분이 깜빡이지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md "2단계")
 * - 2026-12-15 코드 블록 아이콘 단추의 화면 낭독기용 이름(앱 변경 415, P27, docs/chromite/swing-frontend.md "아이콘 단추의 접근성 이름")
 * - 2026-12-27 코드 블록 아이콘 단추의 둥글기를 다른 아이콘 단추와 같은 6으로 (작업 776, docs/chromite/ai-agent.md "채팅 도구 창")
 * - 2026-12-27 코드 블록 아이콘 단추의 둥글기를 {@link UiSizes#ICON_BUTTON_STYLE}에서 읽음(값은 그대로) (작업 778, docs/chromite/design-spec.md "모서리 토큰")
 * - 2026-12-27 표의 테두리를 테마 색의 가는 선 하나로, 머리글은 왼쪽 정렬로({@link #addTableRule}) (작업 779, docs/chromite/ai-agent.md "답변의 표")
 * - 2026-12-27 패널보다 넓은 표의 뒤쪽 열을 볼 수 없던 문제: 표를 자기 블록으로 나누고 줄바꿈·가로 스크롤({@link TableBlock}), 구분 줄의 정렬 (작업 785,
 *   docs/chromite/ai-agent.md "답변의 표")
 */
final class AiMarkdownView extends JPanel {

    private static final Pattern FENCE = Pattern.compile("^\\s*```\\s*([\\w+-]*)\\s*$"); //$NON-NLS-1$
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$"); //$NON-NLS-1$
    private static final Pattern BULLET = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$"); //$NON-NLS-1$
    private static final Pattern NUMBERED = Pattern.compile("^(\\s*)\\d+[.)]\\s+(.*)$"); //$NON-NLS-1$
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$"); //$NON-NLS-1$
    private static final Pattern RULE = Pattern.compile("^\\s*(?:(?:-\\s*){3,}|(?:\\*\\s*){3,}|(?:_\\s*){3,})$"); //$NON-NLS-1$

    /**
     * Opens SQL in a new query window of the conversation's connection.
     */
    private final Consumer<String> openInEditor;
    private final List<Block> blocks = new ArrayList<>();
    private final List<JComponent> components = new ArrayList<>();

    private enum BlockKind {
        TEXT, TABLE, CODE
    }

    private record Block(@NotNull BlockKind kind, @NotNull String language, @NotNull String text) {
    }

    AiMarkdownView(@NotNull Consumer<String> openInEditor) {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setOpaque(false);
        this.openInEditor = openInEditor;
    }

    /**
     * Shows the text, updating only the blocks that changed.
     */
    void setMarkdown(@NotNull String markdown) {
        List<Block> parsed = parse(markdown);
        int keep = 0;
        while (keep < parsed.size() && keep < blocks.size() && parsed.get(keep).equals(blocks.get(keep))) {
            keep++;
        }
        // The first changed block: update it in place when its kind did not change (the streamed last block)
        if (keep < parsed.size() && keep < blocks.size() && keep == blocks.size() - 1
            && parsed.get(keep).kind() == blocks.get(keep).kind() && parsed.get(keep).language().equals(blocks.get(keep).language())) {
            update(components.get(keep), parsed.get(keep));
            blocks.set(keep, parsed.get(keep));
            keep++;
        }
        while (blocks.size() > keep) {
            blocks.removeLast();
            remove(components.removeLast());
        }
        for (int i = keep; i < parsed.size(); i++) {
            Block block = parsed.get(i);
            JComponent component = switch (block.kind()) {
                case TEXT -> createTextPane(block.text(), new HTMLEditorKit());
                case TABLE -> new TableBlock(block);
                case CODE -> new CodeBlock(block);
            };
            component.setAlignmentX(LEFT_ALIGNMENT);
            blocks.add(block);
            components.add(component);
            add(component);
        }
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i).kind() != BlockKind.CODE) {
                // No extra space between a text and its table: they were one text
                boolean joinsPrevious = i > 0 && blocks.get(i - 1).kind() != BlockKind.CODE;
                boolean joinsNext = i < blocks.size() - 1 && blocks.get(i + 1).kind() != BlockKind.CODE;
                components.get(i).setBorder(BorderFactory.createEmptyBorder(joinsPrevious ? 0 : 2, 0, joinsNext ? 0 : 2, 0));
            }
        }
        revalidate();
        repaint();
    }

    private void update(@NotNull JComponent component, @NotNull Block block) {
        if (component instanceof CodeBlock codeBlock) {
            codeBlock.setCode(block.text());
        } else if (component instanceof TableBlock tableBlock) {
            tableBlock.setTable(block.text());
        } else if (component instanceof JEditorPane pane) {
            pane.setText(toHtml(block.text()));
        }
    }

    @NotNull
    private static JEditorPane createTextPane(@NotNull String markdown, @NotNull HTMLEditorKit kit) {
        JEditorPane pane = new JEditorPane() {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }

            @Override
            public void updateUI() {
                // Before the look and feel builds the views again: they read the rule
                if (getDocument() instanceof HTMLDocument document) {
                    addTableRule(document);
                }
                super.updateUI();
            }
        };
        pane.setEditorKit(kit);
        addTableRule((HTMLDocument) pane.getDocument());
        pane.setEditable(false);
        pane.setOpaque(false);
        // The component's font and color (from the look and feel, so a theme switch updates them) instead of the HTML defaults
        pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.setText(toHtml(markdown));
        return pane;
    }

    /**
     * The lines of a table: one thin line in the color of the code blocks' border. A style rule of the document, not of the
     * HTML: a theme switch replaces the rule and the shown text (selection, scroll position) stays as it is. Swing's HTML
     * has no border-collapse, and a table's border attribute draws a 3D frame around the table and every cell. So each cell
     * draws its right and bottom line, the header row the top one and a row's first cell the left one. The table draws none:
     * Swing leaves a gap between a table's border and its cells.
     */
    private static void addTableRule(@NotNull HTMLDocument document) {
        String line = String.format(": 1px solid #%06x; ", UIManager.getColor("Component.borderColor").getRGB() & 0xffffff); //$NON-NLS-1$ //$NON-NLS-2$
        document.getStyleSheet().addRule("th, td { border-right" + line + "border-bottom" + line + "} " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            + "th { border-top" + line + "} th.first, td.first { border-left" + line + "}"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    //////////////////////////////////////////////////////////
    // Markdown

    /**
     * Splits the text into text blocks, tables and fenced code blocks; an unclosed fence (still streaming) is a code block too.
     */
    @NotNull
    static List<Block> parse(@NotNull String markdown) {
        List<Block> result = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        StringBuilder code = null;
        String language = ""; //$NON-NLS-1$
        String[] lines = markdown.replace("\r\n", "\n").split("\n", -1); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher fence = FENCE.matcher(line);
            if (code == null && fence.matches()) {
                flushText(result, text);
                code = new StringBuilder();
                language = fence.group(1).toLowerCase(Locale.ROOT);
            } else if (code != null && line.strip().equals("```")) { //$NON-NLS-1$
                result.add(new Block(BlockKind.CODE, language, stripLastNewline(code)));
                code = null;
            } else if (code != null) {
                code.append(line).append('\n');
            } else if (isTableStart(lines, i)) {
                flushText(result, text);
                int end = tableEnd(lines, i);
                result.add(new Block(BlockKind.TABLE, "", String.join("\n", Arrays.copyOfRange(lines, i, end)))); //$NON-NLS-1$ //$NON-NLS-2$
                i = end - 1;
            } else {
                text.append(line).append('\n');
            }
        }
        if (code != null) {
            result.add(new Block(BlockKind.CODE, language, stripLastNewline(code)));
        } else {
            flushText(result, text);
        }
        return result;
    }

    private static void flushText(@NotNull List<Block> result, @NotNull StringBuilder text) {
        if (!text.toString().isBlank()) {
            result.add(new Block(BlockKind.TEXT, "", text.toString().strip())); //$NON-NLS-1$
        }
        text.setLength(0);
    }

    private static boolean isTableStart(@NotNull String[] lines, int i) {
        return lines[i].trim().startsWith("|") && i + 1 < lines.length && TABLE_SEPARATOR.matcher(lines[i + 1]).matches(); //$NON-NLS-1$
    }

    // Returns the index after the table's last line
    private static int tableEnd(@NotNull String[] lines, int start) {
        int i = start + 2;
        while (i < lines.length && lines[i].trim().startsWith("|")) { //$NON-NLS-1$
            i++;
        }
        return i;
    }

    @NotNull
    private static String stripLastNewline(@NotNull StringBuilder code) {
        int length = code.length();
        return length > 0 && code.charAt(length - 1) == '\n' ? code.substring(0, length - 1) : code.toString();
    }

    /**
     * HTML of a text block or a table. Everything from the model is escaped first; only the Markdown marks become tags.
     */
    @NotNull
    static String toHtml(@NotNull String markdown) {
        // Compact spacing for a narrow tool window (the HTML defaults are for pages)
        StringBuilder html = new StringBuilder("<html><head><style>" //$NON-NLS-1$
            + "p { margin-top: 2px; margin-bottom: 4px; } ul, ol { margin-top: 2px; margin-bottom: 4px; margin-left: 18px; } " //$NON-NLS-1$
            + "h3 { margin-top: 6px; margin-bottom: 2px; font-size: 115%; } h4 { margin-top: 4px; margin-bottom: 2px; font-size: 100%; } " //$NON-NLS-1$
            + "blockquote { margin-left: 8px; } td, th { padding: 2px 4px; } th { text-align: left; }" //$NON-NLS-1$
            + "</style></head><body>"); //$NON-NLS-1$
        String[] lines = markdown.split("\n", -1); //$NON-NLS-1$
        StringBuilder paragraph = new StringBuilder();
        String listTag = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            boolean rule = RULE.matcher(line).matches();
            Matcher heading = HEADING.matcher(line);
            // "* * *" is a rule, not a list item
            Matcher bullet = BULLET.matcher(rule ? "" : line); //$NON-NLS-1$
            Matcher numbered = NUMBERED.matcher(line);
            boolean table = isTableStart(lines, i);
            if (line.isBlank() || heading.matches() || bullet.matches() || numbered.matches() || table
                || line.startsWith(">") || rule) { //$NON-NLS-1$
                flushParagraph(html, paragraph);
            }
            String wantedList = bullet.matches() ? "ul" : numbered.matches() ? "ol" : null; //$NON-NLS-1$ //$NON-NLS-2$
            if (listTag != null && (wantedList == null || !wantedList.equals(listTag)) && !line.isBlank()) {
                html.append("</").append(listTag).append('>'); //$NON-NLS-1$
                listTag = null;
            }
            if (line.isBlank()) {
                continue;
            }
            if (heading.matches()) {
                // # and ## are the section titles of an answer; deeper levels are bold lines
                int level = heading.group(1).length() <= 2 ? 3 : 4;
                html.append("<h").append(level).append('>').append(inline(heading.group(2))).append("</h").append(level).append('>'); //$NON-NLS-1$ //$NON-NLS-2$
            } else if (wantedList != null) {
                if (listTag == null) {
                    html.append('<').append(wantedList).append('>');
                    listTag = wantedList;
                }
                html.append("<li>").append(inline(bullet.matches() ? bullet.group(2) : numbered.group(2))).append("</li>"); //$NON-NLS-1$ //$NON-NLS-2$
            } else if (table) {
                i = appendTable(html, lines, i);
            } else if (line.startsWith(">")) { //$NON-NLS-1$
                html.append("<blockquote>").append(inline(line.substring(1).strip())).append("</blockquote>"); //$NON-NLS-1$ //$NON-NLS-2$
            } else if (rule) {
                html.append("<hr>"); //$NON-NLS-1$
            } else {
                if (!paragraph.isEmpty()) {
                    paragraph.append("<br>"); //$NON-NLS-1$
                }
                paragraph.append(inline(line.strip()));
            }
        }
        flushParagraph(html, paragraph);
        if (listTag != null) {
            html.append("</").append(listTag).append('>'); //$NON-NLS-1$
        }
        return html.append("</body></html>").toString(); //$NON-NLS-1$
    }

    private static void flushParagraph(@NotNull StringBuilder html, @NotNull StringBuilder paragraph) {
        if (!paragraph.isEmpty()) {
            html.append("<p>").append(paragraph).append("</p>"); //$NON-NLS-1$ //$NON-NLS-2$
            paragraph.setLength(0);
        }
    }

    // Returns the index of the table's last line
    private static int appendTable(@NotNull StringBuilder html, @NotNull String[] lines, int start) {
        html.append("<table cellspacing=\"0\" cellpadding=\"3\">"); //$NON-NLS-1$
        String[] separators = cells(lines[start + 1]);
        appendRow(html, lines[start], "th", separators); //$NON-NLS-1$
        int end = tableEnd(lines, start);
        for (int i = start + 2; i < end; i++) {
            appendRow(html, lines[i], "td", separators); //$NON-NLS-1$
        }
        html.append("</table>"); //$NON-NLS-1$
        return end - 1;
    }

    @NotNull
    private static String[] cells(@NotNull String line) {
        String row = line.trim();
        if (row.startsWith("|")) { //$NON-NLS-1$
            row = row.substring(1);
        }
        if (row.endsWith("|")) { //$NON-NLS-1$
            row = row.substring(0, row.length() - 1);
        }
        return row.split("\\|", -1); //$NON-NLS-1$
    }

    private static void appendRow(@NotNull StringBuilder html, @NotNull String line, @NotNull String cellTag, @NotNull String[] separators) {
        html.append("<tr>"); //$NON-NLS-1$
        String[] cells = cells(line);
        for (int i = 0; i < cells.length; i++) {
            html.append('<').append(cellTag).append(i == 0 ? " class=\"first\"" : ""); //$NON-NLS-1$ //$NON-NLS-2$
            // The column's alignment: "---:" right, ":---:" center
            String separator = i < separators.length ? separators[i].strip() : ""; //$NON-NLS-1$
            if (separator.endsWith(":")) { //$NON-NLS-1$
                html.append(separator.startsWith(":") ? " style=\"text-align: center\"" : " style=\"text-align: right\""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            }
            html.append('>').append(inline(cells[i].strip())).append("</").append(cellTag).append('>'); //$NON-NLS-1$
        }
        html.append("</tr>"); //$NON-NLS-1$
    }

    /**
     * Inline marks: `code`, **bold**, *italic* / _italic_, [text](url) shown as text.
     */
    @NotNull
    static String inline(@NotNull String text) {
        StringBuilder out = new StringBuilder();
        String[] parts = text.split("`", -1); //$NON-NLS-1$
        for (int i = 0; i < parts.length; i++) {
            String part = escape(parts[i]);
            if (i % 2 == 1 && i < parts.length - 1) {
                out.append("<code>").append(part).append("</code>"); //$NON-NLS-1$ //$NON-NLS-2$
                continue;
            }
            if (i % 2 == 1) {
                // An unpaired backtick (still streaming)
                out.append('`');
            }
            part = part.replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>"); //$NON-NLS-1$ //$NON-NLS-2$
            part = part.replaceAll("(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![\\w*])", "<i>$1</i>"); //$NON-NLS-1$ //$NON-NLS-2$
            part = part.replaceAll("(?<!\\w)_(?!\\s)(.+?)(?<!\\s)_(?!\\w)", "<i>$1</i>"); //$NON-NLS-1$ //$NON-NLS-2$
            part = part.replaceAll("\\[([^\\]]+)]\\(([^)]+)\\)", "$1"); //$NON-NLS-1$ //$NON-NLS-2$
            out.append(part);
        }
        return out.toString();
    }

    @NotNull
    private static String escape(@NotNull String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '<' -> out.append("&lt;"); //$NON-NLS-1$
                case '>' -> out.append("&gt;"); //$NON-NLS-1$
                case '&' -> out.append("&amp;"); //$NON-NLS-1$
                case '"' -> out.append("&quot;"); //$NON-NLS-1$
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * A table. While its columns fit with whole words it looks like a part of the text. In a narrower panel its words break,
     * like the long lines of a code block, but only down to columns of {@link #MIN_COLUMN_CHARS} characters: words of two
     * characters a line can be reached but not read. A number, date or time never breaks, because its two parts would be read
     * as two values. A table that is still too wide scrolls sideways; the bar has its own height below the last row and does
     * not cover it.
     */
    private static final class TableBlock extends JScrollPane {
        private static final int MIN_COLUMN_CHARS = 6;
        /**
         * A longer run of digits breaks like a word: one hash or 60-digit value would push all other columns out of the view.
         */
        private static final int MAX_NUMBER_CHARS = 20;
        /**
         * Digits with the signs that belong to them: 1250000.50, -3.5, $1,250, 1.5E+10, 2026-12-01, 14:05:33, 12%. Digits after
         * a letter are a part of an identifier (order_12), except the time of 2026-12-01T14:05:33. The signs in front are
         * limited, else a long row of dashes would be searched again from each dash.
         */
        private static final Pattern NUMBER = Pattern.compile(
            "(?:(?<![A-Za-z0-9_])|(?<=\\dT))[\\p{Sc}+\\-\u2212.]{0,3}\\d[\\d.,:/+\\-\u2212']*(?:[eE][+\\-]?\\d+)?[%\\p{Sc}]*"); //$NON-NLS-1$

        private final JEditorPane pane;
        private boolean breakWords;

        TableBlock(@NotNull Block block) {
            super(VERTICAL_SCROLLBAR_NEVER, HORIZONTAL_SCROLLBAR_NEVER);
            setOpaque(false);
            getViewport().setOpaque(false);
            pane = createTextPane("", new HTMLEditorKit() { //$NON-NLS-1$
                @Override
                public ViewFactory getViewFactory() {
                    return new HTMLFactory() {
                        @Override
                        public View create(Element element) {
                            return element.getAttributes().getAttribute(StyleConstants.NameAttribute) == HTML.Tag.CONTENT ?
                                new CellTextView(element) : super.create(element);
                        }
                    };
                }
            });
            // A theme or font switch builds the views again
            pane.addPropertyChangeListener("UI", e -> fit()); //$NON-NLS-1$
            setViewportView(pane);
            setTable(block.text());
        }

        void setTable(@NotNull String markdown) {
            // A caret that follows the new text would scroll the table to its last column, at every piece of a streamed answer
            if (pane.getCaret() instanceof DefaultCaret caret) {
                caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
            }
            pane.setText(toHtml(markdown));
            fit();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        @Override
        public void setBounds(int x, int y, int width, int height) {
            boolean resized = width != getWidth();
            super.setBounds(x, y, width, height);
            if (resized) {
                fit();
            }
        }

        /**
         * The wheel scrolls the conversation, also at its end, where the scroll pane would turn it into a sideways scroll.
         * Shift and the wheel scroll the table.
         */
        @Override
        protected void processMouseWheelEvent(MouseWheelEvent e) {
            Container conversation = SwingUtilities.getAncestorOfClass(JScrollPane.class, this);
            if (e.isShiftDown() || conversation == null) {
                super.processMouseWheelEvent(e);
            } else {
                conversation.dispatchEvent(SwingUtilities.convertMouseEvent(this, e, conversation));
            }
        }

        private void fit() {
            View root = pane.getUI().getRootView(pane);
            // Without a width yet: as wide as the table likes
            int width = getWidth() > 0 ? getWidth() : (int) Math.ceil(root.getPreferredSpan(View.X_AXIS));
            breakWords = false;
            invalidateCells(root);
            // The text component's minimum, not the view's: the viewport compares with it, and it has room for the caret
            if (pane.getUI().getMinimumSize(pane).width > width) {
                breakWords = true;
                invalidateCells(root);
            }
            int tableWidth = Math.max(width, pane.getUI().getMinimumSize(pane).width);
            // Swing's body view is never laid out wider than the viewport, which would get its new width only after this
            getViewport().setSize(width, getViewport().getHeight());
            root.setSize(tableWidth, 0);
            pane.setPreferredSize(new Dimension(tableWidth, (int) Math.ceil(root.getPreferredSpan(View.Y_AXIS))));
            setHorizontalScrollBarPolicy(tableWidth > width ? HORIZONTAL_SCROLLBAR_ALWAYS : HORIZONTAL_SCROLLBAR_NEVER);
        }

        // The views keep their sizes until told; the text of a cell is laid out by the cell's paragraphs
        private static void invalidateCells(@NotNull View view) {
            if (view instanceof javax.swing.text.ParagraphView) {
                view.preferenceChanged(null, true, true);
                return;
            }
            for (int i = 0; i < view.getViewCount(); i++) {
                invalidateCells(view.getView(i));
            }
        }

        /**
         * Text of a cell: at least as wide as its longest word or, when words break, as its widest {@link #MIN_COLUMN_CHARS}
         * characters in a row, and always as its widest number. The line breaks keep the numbers whole too: the width alone
         * does not, a number can start in the middle of a line.
         */
        private final class CellTextView extends InlineView {
            // The lines of the text are copies of this view and share it; a new text gets new views
            @Nullable
            private List<int[]> numbers;

            CellTextView(@NotNull Element element) {
                super(element);
            }

            @Override
            public float getMinimumSpan(int axis) {
                float span = super.getMinimumSpan(axis);
                if (axis != X_AXIS) {
                    return span;
                }
                if (breakWords) {
                    float widest = 0;
                    for (int i = getStartOffset(); i < getEndOffset(); i++) {
                        widest = Math.max(widest, getPartialSpan(i, Math.min(i + MIN_COLUMN_CHARS, getEndOffset())));
                    }
                    span = Math.min(span, widest);
                }
                for (int[] number : numbers()) {
                    if (number[0] >= getStartOffset() && number[1] <= getEndOffset()) {
                        span = Math.max(span, getPartialSpan(number[0], number[1]));
                    }
                }
                // The columns are whole pixels: rounded down, the widest text would not fit
                return (float) Math.ceil(span);
            }

            @Override
            public int getBreakWeight(int axis, float pos, float len) {
                int weight = super.getBreakWeight(axis, pos, len);
                if (axis != X_AXIS || weight == BadBreakWeight) {
                    return weight;
                }
                int start = getStartOffset();
                return breakBeforeNumber(super.breakView(axis, start, pos, len).getEndOffset()) > start ? weight : BadBreakWeight;
            }

            @Override
            public View breakView(int axis, int offset, float pos, float len) {
                View line = super.breakView(axis, offset, pos, len);
                int end = axis == X_AXIS ? breakBeforeNumber(line.getEndOffset()) : line.getEndOffset();
                return end > offset && end < line.getEndOffset() ? createFragment(offset, end) : line;
            }

            // The offset itself, or the start of the number that a line break at the offset would cut
            private int breakBeforeNumber(int offset) {
                for (int[] number : numbers()) {
                    if (number[0] < offset && offset < number[1]) {
                        return number[0];
                    }
                }
                return offset;
            }

            // Start and end offsets. From the whole text, not from this line of it, which can start after a letter
            @NotNull
            private List<int[]> numbers() {
                if (numbers == null) {
                    numbers = new ArrayList<>();
                    int start = getElement().getStartOffset();
                    Matcher matcher = NUMBER.matcher(getText(start, getElement().getEndOffset()));
                    while (matcher.find()) {
                        if (matcher.end() - matcher.start() <= MAX_NUMBER_CHARS) {
                            numbers.add(new int[]{start + matcher.start(), start + matcher.end()});
                        }
                    }
                }
                return numbers;
            }
        }
    }

    /**
     * A fenced code block: language, Copy and Open in Editor above a read-only SQL editor.
     */
    private final class CodeBlock extends JPanel {
        private final SqlEditorPanel.SqlTextArea textArea = new SqlEditorPanel.SqlTextArea();

        CodeBlock(@NotNull Block block) {
            super(new BorderLayout());
            setOpaque(false);
            putClientProperty(FlatClientProperties.STYLE, "border: 2,2,2,2,$Component.borderColor,1,8"); //$NON-NLS-1$
            JPanel bar = new JPanel(new BorderLayout());
            bar.setOpaque(false);
            JLabel language = new JLabel(block.language().isEmpty() ? AiMessages.ai_code_block : block.language());
            language.putClientProperty(FlatClientProperties.STYLE_CLASS, "small"); //$NON-NLS-1$
            language.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
            language.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
            bar.add(language, BorderLayout.WEST);
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
            buttons.setOpaque(false);
            buttons.add(createButton(AiMessages.ai_code_copy, "copy", //$NON-NLS-1$
                () -> DBWorkbench.getPlatformUI().copyTextToClipboard(textArea.getText(), false)));
            buttons.add(createButton(AiMessages.ai_code_open, "new-query", () -> openInEditor.accept(textArea.getText()))); //$NON-NLS-1$
            bar.add(buttons, BorderLayout.EAST);
            add(bar, BorderLayout.NORTH);
            if (!isSql(block.language())) {
                textArea.setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_NONE);
            }
            textArea.setEditable(false);
            // Read-only text without a caret; Copy and Open in Query Window take the whole block
            textArea.setFocusable(false);
            textArea.setHighlightCurrentLine(false);
            // Long lines wrap: a horizontal scroll bar in a narrow tool window would hide the last line
            textArea.setLineWrap(true);
            textArea.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
            setCode(block.text());
            textArea.applyTheme();
            add(textArea, BorderLayout.CENTER);
        }

        void setCode(@NotNull String code) {
            textArea.setText(code);
            textArea.setCaretPosition(0);
            textArea.discardAllEdits();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        private static boolean isSql(@Nullable String language) {
            return language == null || language.isEmpty() || language.contains("sql") || language.equals("plsql"); //$NON-NLS-1$ //$NON-NLS-2$
        }

        @NotNull
        private static JButton createButton(@NotNull String toolTip, @NotNull String icon, @NotNull Runnable task) {
            JButton button = new JButton(UiIcons.get(icon));
            button.setToolTipText(toolTip);
            // The tool tip is the command's name: a screen reader reads it as the name of the icon-only button
            button.getAccessibleContext().setAccessibleName(toolTip);
            button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
            button.putClientProperty(FlatClientProperties.STYLE, UiSizes.ICON_BUTTON_STYLE);
            button.setFocusable(false);
            button.addActionListener(e -> task.run());
            return button;
        }
    }
}
