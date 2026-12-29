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
import com.seizia.chromite.Log;
import com.seizia.chromite.model.exec.plan.DBCPlan;
import com.seizia.chromite.model.exec.plan.DBCPlanSourceFormat;
import com.seizia.chromite.model.exec.plan.DBCPlanUtils;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerSerializable;
import com.seizia.chromite.model.impl.local.CachedResultSet;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.PlanMessages;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.WholeFileWriter;
import org.eclipse.osgi.util.NLS;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Style;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.SyntaxScheme;
import org.fife.ui.rsyntaxtextarea.Theme;
import org.fife.ui.rsyntaxtextarea.TokenTypes;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The raw view of the plan tab: the plan exactly as the server returned it, read-only, with Copy and Save As.
 *
 * 설계:
 * <ul>
 *     <li>글자는 계획 모델이 남긴 원문({@link DBCPlan#getPlanSourceData})을 바꾸지 않고 보인다: SQL Server showplan XML,
 *     PostgreSQL {@code EXPLAIN (FORMAT XML)} 결과(DBeaver 계획기가 XML 형식으로 요청한다), MySQL/MariaDB {@code EXPLAIN FORMAT=JSON},
 *     Oracle {@code DBMS_XPLAN.DISPLAY} 글자. 원문이 결과 집합(MySQL 예전 EXPLAIN, DBMS_XPLAN을 읽지 못한 Oracle)이면 열을 맞춘 표 글자로 보인다.
 *     서식을 다시 맞추지 않으므로 SQL Server XML은 한 줄이다. 아주 긴 줄이 있으면 화면에서만 줄을 접는다(복사·저장은 원문 그대로).</li>
 *     <li>구문 색은 RSyntaxTextArea가 아는 XML·JSON만 쓴다. 테마·글꼴은 값 패널과 같이 SQL 편집기 테마 파일과 고정폭 글꼴이다.
 *     SQL 테마는 XML 토큰을 모두 글자색으로 두므로 태그 이름·구분자·속성 값에 같은 테마의 키워드·연산자·문자열 색을 옮겨 쓴다.</li>
 *     <li>계획마다 원문이 따로라서(실제 계획은 문장마다 XML 하나) 여럿이면 고르는 목록({@link #getSelector})을 계획 탭 도구 막대에 보인다.</li>
 *     <li>저장: 형식에 맞는 확장자 하나로 저장한다. SQL Server showplan은 계획 파일 확장자 {@code .sqlplan}이다(다른 도구에서 열 수 있게).
 *     예상 계획이고 연결의 계획기가 계획을 파일로 쓸 수 있으면({@link #setSerializer}, {@link DBCQueryPlannerSerializable}) 두 번째 형식으로
 *     Chromite 계획 파일({@code .dbplan}, SWT의 계획 저장과 같은 JSON)을 고를 수 있다. 원문은 서버의 글이라 계획 불러오기가 읽지 못하고,
 *     불러오기({@code SqlEditorPanel.loadPlan})는 이 파일만 읽는다. 원문이 없는 계획(불러온 계획)은 계획 파일로만 저장한다.</li>
 *     <li>글이 없을 때의 안내: 계획기가 실패한 문장(계획 없음)은 그래픽 보기와 같은 "No plan: 오류"이고, "서버가 계획 텍스트를 반환하지 않았다"는
 *     계획이 왔는데 글이 없을 때만이다. 오류는 보기보다 길 수 있어 안내는 줄을 바꾸는 {@link WrappingNote}다(값 패널의 메시지와 같은 배치).</li>
 * </ul>
 * EDT에서만 쓴다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/swing-sql-editor-plus.md "실행 계획 세 보기")
 * - 2026-11-08 파일 덮어쓰기 확인은 바꾸기 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-17 오른쪽 클릭 메뉴는 {@link ContextMenus#tidyTextArea}: 늘 읽기 전용이고 접기를 끈 보기라 편집 항목과 Folding을 숨김
 *   (앱 변경 #141, docs/chromite/context-menus.md)
 * - 2026-11-28 원문 보기는 창이 배율이 다른 화면으로 옮겨지면 토큰 너비를 다시 잼({@link TextAreaScale}, 앱 변경 #187, docs/chromite/design-spec.md "편집기 글꼴과 SQL 색")
 * - 2026-12-15 계획기가 실패한 문장에 "No plan: 오류"를 보임(전에는 "서버가 계획 텍스트를 반환하지 않았다"였다), 안내를 줄을 바꾸는
 *   {@link WrappingNote}로(한 줄 라벨이라 좁은 창에서 끝이 잘렸다) (앱 변경 350, docs/chromite/swing-sql-editor-plus.md "계획을 만들지 못한 문장")
 * - 2026-12-15 예상 계획을 계획 파일(.dbplan)로도 저장: 원문 파일은 계획 불러오기가 읽지 못한다
 *   (앱 변경 410, P24, docs/chromite/swing-sql-editor-plus.md "계획 파일 저장과 불러오기")
 * - 2026-12-21 계획 파일은 다 쓴 뒤에 파일로: 계획기가 계획을 쓰다 실패하면 빈 파일이 남았다(결함 645,
 *   docs/chromite/swing-sql-editor-plus.md "보이지 못하는 계획")
 * - 2026-12-21 문장 수의 뿌리 노드 목록은 모델의 {@link DBCPlanUtils}로: 계획 보기의 같은 사본을 지움(결함 647,
 *   docs/chromite/swing-sql-editor-plus.md "보이지 못하는 계획")
 * - 2026-12-21 결과 집합 글의 칸(열 너비)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-27 원문 보기는 초점을 받기 전에는 캐럿을 보이지 않음(작업 791, docs/chromite/ai-agent.md "초점 없는 편집 영역의 캐럿")
 * - 2026-12-29 한 줄로 온 긴 계획을 조각으로 보임 ({@link LongLineTokenMaker}, 작업 1232, docs/chromite/swing-sql-editor-ergonomics.md "아주 긴 줄")
 * - 2026-12-29 저장이 실패해도 있던 파일이 남음({@link WholeFileWriter}) (작업 1267, docs/chromite/settings-files.md "내보낸 파일")
 */
final class PlanRawView {

    private static final Log log = Log.getLog(PlanRawView.class);

    /**
     * Lines longer than this are wrapped on screen (a SQL Server showplan is a single line).
     */
    private static final int WRAP_LINE_LENGTH = 2000;
    private static final int MAX_COLUMN_WIDTH = 80;
    private static final String SHOWPLAN_ROOT = "<ShowPlanXML"; //$NON-NLS-1$
    static final String DBPLAN_EXTENSION = "dbplan"; //$NON-NLS-1$

    @Nullable
    private static File lastDirectory;

    /**
     * The raw plan of one entry.
     *
     * @param text  the plan text, or null when the plan has none or there is no plan
     * @param error why there is no plan (the entry's error), null when a plan came back
     * @param plan  the estimated plan, which can be saved as a plan file; null for an actual plan or no plan
     */
    private record Source(@NotNull String label, @Nullable String text, @NotNull DBCPlanSourceFormat format, @Nullable String error, @Nullable DBCPlan plan) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final JPanel component = new JPanel(new BorderLayout());
    private final PlanTextArea textArea = new PlanTextArea();
    private final JComboBox<Source> selector = new JComboBox<>();
    // A message in the middle of the empty view: lines centred, wrapped at spaces (a planner's error can be longer than the view)
    private final WrappingNote messageNote = new WrappingNote(""); //$NON-NLS-1$
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    @Nullable
    private DBCQueryPlannerSerializable serializer;

    PlanRawView() {
        textArea.setEditable(false);
        textArea.setCodeFoldingEnabled(false);
        RTextScrollPane scrollPane = new RTextScrollPane(textArea, true);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        // The gutter takes its colors from the theme too, so the theme is applied once the scroll pane exists
        textArea.applyTheme();
        messageNote.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        messageNote.setCentered(true);
        // The note takes the width and keeps the height of its lines, centred in the card as the label's text was
        JPanel messagePanel = new JPanel(new GridBagLayout());
        GridBagConstraints messageConstraints = new GridBagConstraints();
        messageConstraints.weightx = 1;
        messageConstraints.fill = GridBagConstraints.HORIZONTAL;
        messagePanel.add(messageNote, messageConstraints);
        center.add(scrollPane, "text"); //$NON-NLS-1$
        center.add(messagePanel, "message"); //$NON-NLS-1$
        component.add(center, BorderLayout.CENTER);
        selector.setFocusable(false);
        selector.addActionListener(e -> showSelected());
        selector.setVisible(false);
    }

    @NotNull
    JComponent getComponent() {
        return component;
    }

    /**
     * Statement picker, shown when the tab has several plans.
     */
    @NotNull
    JComboBox<?> getSelector() {
        return selector;
    }

    /**
     * The planner of the shown estimated plans when it writes plan files, or null: Save As offers a plan file then.
     */
    void setSerializer(@Nullable DBCQueryPlannerSerializable serializer) {
        this.serializer = serializer;
    }

    void setEntries(@NotNull List<ExecutionPlanView.Entry> entries) {
        Source previous = (Source) selector.getSelectedItem();
        List<Source> sources = new ArrayList<>();
        int number = 1;
        for (ExecutionPlanView.Entry entry : entries) {
            int statements = entry.plan() == null ? 1 : Math.max(1, DBCPlanUtils.getRootNodes(entry.plan(), ExecutionPlanView.NODE_OPTIONS).size());
            String label = statements == 1 ? NLS.bind(PlanMessages.plan_raw_query, number)
                : NLS.bind(PlanMessages.plan_raw_queries, number, number + statements - 1);
            number += statements;
            sources.add(createSource(label, entry));
        }
        selector.setModel(new DefaultComboBoxModel<>(sources.toArray(new Source[0])));
        selector.setVisible(sources.size() > 1);
        // Keep showing the same statement when more plans arrive
        int index = previous == null ? 0 : Math.min(sources.size() - 1, indexOf(sources, previous.label()));
        if (!sources.isEmpty()) {
            selector.setSelectedIndex(Math.max(0, index));
        }
        showSelected();
    }

    private static int indexOf(@NotNull List<Source> sources, @NotNull String label) {
        for (int i = 0; i < sources.size(); i++) {
            if (sources.get(i).label().equals(label)) {
                return i;
            }
        }
        return 0;
    }

    @NotNull
    private static Source createSource(@NotNull String label, @NotNull ExecutionPlanView.Entry entry) {
        DBCPlan plan = entry.plan();
        if (plan == null) {
            // The planner failed: the view says why, as the other views do
            return new Source(label, null, DBCPlanSourceFormat.NONE, entry.error(), null);
        }
        DBCPlan estimated = entry.actual() ? null : plan;
        Object data;
        DBCPlanSourceFormat format;
        try {
            data = plan.getPlanSourceData();
            format = plan.getPlanSourceDataFormat();
        } catch (Exception e) {
            log.debug("Can't read the plan source", e);
            return new Source(label, null, DBCPlanSourceFormat.NONE, null, estimated);
        }
        if (data instanceof CachedResultSet resultSet) {
            return new Source(label, formatResultSet(resultSet), DBCPlanSourceFormat.TEXT, null, estimated);
        }
        String text = data == null ? null : CommonUtils.nullIfEmpty(data.toString());
        return new Source(label, text, text == null ? DBCPlanSourceFormat.NONE : format, null, estimated);
    }

    /**
     * A result set source (plan table rows) as a text table with aligned columns.
     */
    @NotNull
    private static String formatResultSet(@NotNull CachedResultSet resultSet) {
        String[] names = resultSet.getColumnNames();
        List<String[]> rows = new ArrayList<>();
        int[] widths = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            widths[i] = Math.min(MAX_COLUMN_WIDTH, names[i].length());
        }
        for (Object[] row : resultSet.getRows()) {
            String[] cells = new String[names.length];
            for (int i = 0; i < names.length; i++) {
                Object value = i < row.length ? row[i] : null;
                cells[i] = GeneralUtils.truncateText(value == null ? "" : value.toString().replace('\n', ' '), MAX_COLUMN_WIDTH); //$NON-NLS-1$
                widths[i] = Math.max(widths[i], cells[i].length());
            }
            rows.add(cells);
        }
        StringBuilder text = new StringBuilder();
        appendRow(text, names, widths);
        for (int i = 0; i < names.length; i++) {
            text.append("-".repeat(widths[i])).append(i < names.length - 1 ? "  " : "\n"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }
        for (String[] row : rows) {
            appendRow(text, row, widths);
        }
        return text.toString();
    }

    private static void appendRow(@NotNull StringBuilder text, @NotNull String[] cells, int[] widths) {
        for (int i = 0; i < cells.length; i++) {
            String cell = GeneralUtils.truncateText(cells[i], widths[i]);
            text.append(cell);
            if (i < cells.length - 1) {
                text.append(" ".repeat(widths[i] - cell.length() + 2)); //$NON-NLS-1$
            }
        }
        text.append('\n');
    }

    private void showSelected() {
        Source source = (Source) selector.getSelectedItem();
        if (source == null || source.text() == null) {
            textArea.setText(""); //$NON-NLS-1$
            // A failed plan in the graphical view's words; "no plan text" only for a plan that came back without text
            messageNote.setText(source == null ? "" //$NON-NLS-1$
                : source.error() != null ? NLS.bind(PlanMessages.plan_no_plan, source.error()) : PlanMessages.plan_raw_none);
            cards.show(center, "message"); //$NON-NLS-1$
            return;
        }
        textArea.setSyntaxEditingStyle(switch (source.format()) {
            case XML -> SyntaxConstants.SYNTAX_STYLE_XML;
            case JSON -> SyntaxConstants.SYNTAX_STYLE_JSON;
            default -> SyntaxConstants.SYNTAX_STYLE_NONE;
        });
        textArea.setLineWrap(source.text().lines().anyMatch(line -> line.length() > WRAP_LINE_LENGTH));
        textArea.setText(source.text());
        textArea.setCaretPosition(0);
        cards.show(center, "text"); //$NON-NLS-1$
    }

    boolean hasText() {
        Source source = (Source) selector.getSelectedItem();
        return source != null && source.text() != null;
    }

    void copy() {
        Source source = (Source) selector.getSelectedItem();
        if (source != null && source.text() != null) {
            StringSelection selection = new StringSelection(source.text());
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);
        }
    }

    void saveAs() {
        Source source = (Source) selector.getSelectedItem();
        DBCQueryPlannerSerializable planSerializer = source == null || source.plan() == null ? null : serializer;
        if (source == null || source.text() == null && planSerializer == null) {
            return;
        }
        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setDialogTitle(PlanMessages.plan_raw_save_tip);
        chooser.setAcceptAllFileFilterUsed(false);
        FileNameExtensionFilter rawFilter = source.text() == null ? null : createRawFilter(source);
        FileNameExtensionFilter planFilter = planSerializer == null ? null : new FileNameExtensionFilter(PlanMessages.plan_filter_dbplan, DBPLAN_EXTENSION);
        if (rawFilter != null) {
            chooser.addChoosableFileFilter(rawFilter);
        }
        if (planFilter != null) {
            chooser.addChoosableFileFilter(planFilter);
        }
        // The server's text stays the default; the plan file when there is no text
        FileNameExtensionFilter defaultFilter = rawFilter != null ? rawFilter : planFilter;
        chooser.setFileFilter(defaultFilter);
        chooser.setSelectedFile(new File("execution-plan." + defaultFilter.getExtensions()[0])); //$NON-NLS-1$
        // The file name follows the chosen format
        chooser.addPropertyChangeListener(JFileChooser.FILE_FILTER_CHANGED_PROPERTY, e -> {
            if (e.getNewValue() instanceof FileNameExtensionFilter filter && chooser.getSelectedFile() != null) {
                String name = chooser.getSelectedFile().getName();
                int dot = name.lastIndexOf('.');
                chooser.setSelectedFile(new File((dot > 0 ? name.substring(0, dot) : name) + "." + filter.getExtensions()[0])); //$NON-NLS-1$
            }
        });
        if (chooser.showSaveDialog(SwingUtilities.getWindowAncestor(component)) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        boolean planFile = chooser.getFileFilter() == planFilter;
        String extension = (planFile ? planFilter : rawFilter).getExtensions()[0];
        Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith("." + extension)) { //$NON-NLS-1$
            file = file.resolveSibling(file.getFileName() + "." + extension); //$NON-NLS-1$
        }
        lastDirectory = file.getParent() != null ? file.getParent().toFile() : null;
        if (Files.exists(file) && !SwingPlatformUI.confirmChange(component,
            NLS.bind(CoreMessages.main_file_exists, file.getFileName()), PlanMessages.plan_raw_save_tip,
            CoreMessages.common_replace, JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        try {
            if (planFile) {
                // In memory first: a plan the serializer can't write (a node it can't read) must not leave an empty or cut file
                StringWriter writer = new StringWriter();
                planSerializer.serialize(writer, source.plan());
                WholeFileWriter.writeText(file, writer.toString());
            } else {
                WholeFileWriter.writeText(file, source.text());
            }
        } catch (Throwable e) {
            // A planner's serializer may fail with a runtime error on a plan it did not make
            DBWorkbench.getPlatformUI().showError(PlanMessages.plan_raw_save_tip, PlanMessages.plan_raw_save_failed, e);
        }
    }

    /**
     * The filter of the server's text: one extension by its format (the plan file extension of SQL Server showplan).
     */
    @NotNull
    private static FileNameExtensionFilter createRawFilter(@NotNull Source source) {
        if (source.format() == DBCPlanSourceFormat.XML && source.text() != null && source.text().stripLeading().startsWith(SHOWPLAN_ROOT)) {
            return new FileNameExtensionFilter(PlanMessages.plan_filter_sqlplan, "sqlplan"); //$NON-NLS-1$
        } else if (source.format() == DBCPlanSourceFormat.XML) {
            return new FileNameExtensionFilter(PlanMessages.plan_filter_xml, "xml"); //$NON-NLS-1$
        } else if (source.format() == DBCPlanSourceFormat.JSON) {
            return new FileNameExtensionFilter(PlanMessages.plan_filter_json, "json"); //$NON-NLS-1$
        }
        return new FileNameExtensionFilter(PlanMessages.plan_filter_text, "txt"); //$NON-NLS-1$
    }

    /**
     * Read-only text area themed like the SQL editor (the theme is applied again after a look and feel switch).
     */
    private static final class PlanTextArea extends RSyntaxTextArea {
        PlanTextArea() {
            LongLineTokenMaker.install(this);
            // Token widths measured again when the window moves to a screen of another scale
            TextAreaScale.follow(this);
            // The constructor of RTextArea turns the caret on, also without the focus (see SqlEditorPanel.SqlTextArea)
            getCaret().setVisible(false);
        }

        @Override
        protected void configurePopupMenu(JPopupMenu popupMenu) {
            super.configurePopupMenu(popupMenu);
            ContextMenus.tidyTextArea(this, popupMenu);
        }

        @Override
        public void updateUI() {
            super.updateUI();
            if (getParent() != null) {
                SwingUtilities.invokeLater(this::applyTheme);
            }
        }

        void applyTheme() {
            String resource = ChromiteTheme.getCurrent() == ChromiteTheme.DARK ? "SqlEditorDark.xml" : "SqlEditorLight.xml"; //$NON-NLS-1$ //$NON-NLS-2$
            try (InputStream in = SqlEditorPanel.class.getResourceAsStream(resource)) {
                if (in != null) {
                    Theme.load(in).apply(this);
                }
            } catch (IOException e) {
                log.debug("Can't load the raw plan theme " + resource, e);
            }
            Font codeFont = UIManager.getFont("monospaced.font"); //$NON-NLS-1$
            if (codeFont != null) {
                setFont(codeFont);
            }
            // The SQL theme leaves XML plain (all markup tokens in the text color): color tags and values with the SQL
            // keyword, operator and string colors of the same theme, so both themes stay readable
            SyntaxScheme scheme = getSyntaxScheme();
            copyStyle(scheme, TokenTypes.RESERVED_WORD, TokenTypes.MARKUP_TAG_NAME);
            copyStyle(scheme, TokenTypes.OPERATOR, TokenTypes.MARKUP_TAG_DELIMITER);
            copyStyle(scheme, TokenTypes.LITERAL_STRING_DOUBLE_QUOTE, TokenTypes.MARKUP_TAG_ATTRIBUTE_VALUE);
            setSyntaxScheme(scheme);
            setHighlightCurrentLine(false);
        }

        private static void copyStyle(@NotNull SyntaxScheme scheme, int from, int to) {
            Style style = scheme.getStyle(from);
            if (style != null) {
                scheme.setStyle(to, (Style) style.clone());
            }
        }
    }
}
