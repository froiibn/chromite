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
import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;

/**
 * Query &gt; Query History: the statements executed in query windows ({@link QueryHistory}), newest first.
 *
 * 설계: 하나만 여는 모달 아닌 창이다(편집기를 쓰면서 옆에 둔다). 찾기 글자(문장, 연결, DB 이름에서 대소문자 무시), 연결, 기간으로 거른다.
 * 아래 미리 보기는 읽기 전용 SQL 편집 영역이다. 두 번 누르기·Enter·Open in Editor는 기록의 연결로 새 쿼리 창을 열어 문장을 넣고,
 * Execute는 열고 바로 실행한다(편집기를 여는 일은 메인 창이 한다: {@link Opener}). 기록이 바뀌면(다른 창에서 실행) 목록을 다시 채운다.
 * 값을 바인딩한 실행은 미리 보기에서 문장 아래에 값을 주석 줄({@code -- :name = 값})로 보인다(문장에는 {@code :name}이 남아 있다).
 * 기간은 날짜로도 고른다({@link QueryHistoryDateRange}). Export…는 목록에 보이는 기록을 내보낸다({@link QueryHistoryExport}).
 * "Changes only"는 읽기라고 확실한 문장만 감춘다({@link QueryHistoryReads}). 기록이 많으면 판정이 화면을 멈추게 하므로 작업 스레드에서 한 번만 하고 남겨 둔다.
 * 판정이 끝나기 전의 기록은 목록에 보인다: 그 사이에 내보내도 변경이 빠지지 않는다.
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-08 기록 지우기 확인은 기록 지우기 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-08 바인딩한 실행의 값: 미리 보기에 보이고 Open·Execute에 기록 전체를 넘김 (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-12 개수 글의 "(Tools &gt; Options)" 대신 General 페이지를 여는 링크, 닫으면 보관 일수를 다시 읽음
 *   (B12, docs/chromite/swing-options.md "특정 페이지로 여는 곳")
 * - 2026-12-21 문장 도구 설명(500자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-27 Export…, Choose dates…, Changes only (작업 810, docs/chromite/swing-sql-editor-plus.md "기록 내보내기")
 * - 2026-12-27 쿼리 창 밖의 변경: Source와 Transaction 열(그 항목이 있는 기록이 있을 때만), 에이전트의 변경을 합침, 기록을 작업 스레드에서 읽음. 창 밖의
 *   변경은 열 수만 있고 바로 실행할 수 없다 (작업 810, docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 * - 2026-12-30 Chromite: 오류 글의 CR 뒤에도 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 * - 2026-12-30 미리 보기에 줄바꿈을 {@code \n}으로 바꿔 넣음: 기록은 실행한 글의 줄바꿈을 그대로 가진다 (작업 1325,
 *   docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
final class QueryHistoryDialog extends JDialog {

    private static final Log log = Log.getLog(QueryHistoryDialog.class);

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"); //$NON-NLS-1$
    private static final int RELOAD_DELAY_MS = 300;
    private static final int CONNECTION_COLUMN = 1;
    private static final int DATABASE_COLUMN = 2;
    private static final int SOURCE_COLUMN = 3;
    private static final int DURATION_COLUMN = 4;
    private static final int ROWS_COLUMN = 5;
    private static final int TRANSACTION_COLUMN = 7;
    private static final int STATEMENT_COLUMN = 8;
    private static final String ALL_CONNECTIONS = EditorMessages.editor_history_all_connections;

    /**
     * Opens a statement in a new query window (main window).
     */
    interface Opener {
        /**
         * @param container the recorded connection, or null when it no longer exists
         */
        void openHistoryQuery(@Nullable DBPDataSourceContainer container, @NotNull QueryHistory.Entry entry, boolean execute);
    }

    private enum Period {
        TODAY(EditorMessages.editor_history_period_today, 0), WEEK(EditorMessages.editor_history_period_week, 7),
        MONTH(EditorMessages.editor_history_period_month, 30), ALL(EditorMessages.editor_history_period_all, -1),
        // The dates are in dateRange
        DATES(EditorMessages.editor_history_period_dates, -1);

        private final String label;
        private final int days;

        Period(@NotNull String label, int days) {
            this.label = label;
            this.days = days;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    @Nullable
    private static QueryHistoryDialog instance;

    private final Opener opener;
    private final JTextField searchField = new JTextField(24);
    private final JComboBox<String> connectionCombo = new JComboBox<>();
    private final JComboBox<Period> periodCombo = new JComboBox<>(Period.values());
    private final JCheckBox changesCheck = new JCheckBox(EditorMessages.editor_history_changes_only);
    private final HistoryModel model = new HistoryModel();
    private final JTable table = new JTable(model);
    private final SqlEditorPanel.SqlTextArea preview = new SqlEditorPanel.SqlTextArea();
    private final JLabel countLabel = new JLabel();
    private final JButton openButton = new JButton(EditorMessages.editor_history_open);
    private final JButton executeButton = new JButton(EditorMessages.editor_common_execute);
    private final JButton exportButton = new JButton(EditorMessages.editor_history_export);
    // A save of many rows changes the history many times
    private final Timer reloadTimer = new Timer(RELOAD_DELAY_MS, e -> reload());
    private final Runnable historyListener = () -> SwingUtilities.invokeLater(reloadTimer::start);
    private final TableColumn sourceColumn;
    private final TableColumn transactionColumn;
    private boolean loading;
    private boolean changedMeanwhile;
    private boolean updatingCombo;
    private Period period = Period.ALL;
    @Nullable
    private QueryHistoryDateRange.Range dateRange;
    // Whether an entry only reads, for the entries judged so far (by identity: the entries of the history stay the same objects)
    private Map<QueryHistory.Entry, Boolean> reads = new IdentityHashMap<>();
    private boolean judging;

    private QueryHistoryDialog(@NotNull Frame owner, @NotNull Opener opener) {
        super(owner, EditorMessages.editor_history_title, false);
        this.opener = opener;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, EditorMessages.editor_history_search);
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });
        connectionCombo.addActionListener(e -> {
            if (!updatingCombo) {
                applyFilter();
            }
        });
        periodCombo.setSelectedItem(period);
        periodCombo.setRenderer(new PeriodRenderer());
        periodCombo.addActionListener(e -> {
            if (!updatingCombo) {
                periodSelected();
            }
        });
        changesCheck.setToolTipText(EditorMessages.editor_history_changes_only_tip);
        changesCheck.addActionListener(e -> applyFilter());
        JButton clearButton = new JButton(EditorMessages.editor_history_clear);
        clearButton.addActionListener(e -> clearHistory());

        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        filters.add(searchField);
        filters.add(connectionCombo);
        filters.add(periodCombo);
        filters.add(changesCheck);
        JPanel top = new JPanel(new BorderLayout());
        top.add(filters, BorderLayout.WEST);
        top.add(clearButton, BorderLayout.EAST);

        table.setAutoCreateRowSorter(false);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setShowVerticalLines(false);
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new HistoryRenderer());
        // The columns before the statement keep room for their text; the statement takes the rest
        int[] widths = {170, 170, 150, 110, 90, 70, 120, 110, 480};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(UIScale.scale(widths[i]));
            if (i < widths.length - 1) {
                table.getColumnModel().getColumn(i).setMinWidth(UIScale.scale(Math.min(widths[i], 120)));
            }
        }
        // Only in a history that has them (showRecordedColumns)
        sourceColumn = table.getColumnModel().getColumn(SOURCE_COLUMN);
        transactionColumn = table.getColumnModel().getColumn(TRANSACTION_COLUMN);
        table.removeColumn(sourceColumn);
        table.removeColumn(transactionColumn);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                selectionChanged();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && table.rowAtPoint(e.getPoint()) >= 0) {
                    openSelected(false);
                }
            }
        });
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "chromite.open"); //$NON-NLS-1$
        table.getActionMap().put("chromite.open", new AbstractAction() { //$NON-NLS-1$
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                openSelected(false);
            }
        });

        preview.setEditable(false);
        preview.setHighlightCurrentLine(false);
        JScrollPane previewScroll = new JScrollPane(preview);
        preview.applyTheme();
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), previewScroll);
        split.setResizeWeight(0.7);
        split.setContinuousLayout(true);

        exportButton.addActionListener(e -> showExportMenu());
        openButton.setToolTipText(EditorMessages.editor_history_open_tip);
        openButton.addActionListener(e -> openSelected(false));
        executeButton.setToolTipText(EditorMessages.editor_history_execute_tip);
        executeButton.addActionListener(e -> openSelected(true));
        JButton closeButton = new JButton(EditorMessages.editor_common_close);
        closeButton.addActionListener(e -> dispose());
        countLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(exportButton);
        buttons.add(openButton);
        buttons.add(executeButton);
        buttons.add(closeButton);
        // The retention is a setting (General > Query History): a link next to the count opens that page
        JPanel count = new JPanel(new BorderLayout(6, 0));
        count.add(countLabel, BorderLayout.WEST);
        count.add(OptionsLinks.createLink(OptionsLinks.PAGE_GENERAL, this::applyFilter), BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(count, BorderLayout.WEST);
        bottom.add(buttons, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        content.add(top, BorderLayout.NORTH);
        content.add(split, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().registerKeyboardAction(e -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        reloadTimer.setRepeats(false);
        QueryHistory.addListener(historyListener);
        reload();
        // Two more columns
        setSize(QueryHistory.isRecordingOutside() ? 1300 : 1100, 640);
        setLocationRelativeTo(owner);
    }

    /**
     * Shows the window (one per application).
     */
    static void open(@NotNull Frame owner, @NotNull Opener opener) {
        if (instance == null || !instance.isDisplayable()) {
            instance = new QueryHistoryDialog(owner, opener);
        }
        instance.setVisible(true);
        instance.toFront();
        instance.searchField.requestFocusInWindow();
    }

    @Override
    public void dispose() {
        QueryHistory.removeListener(historyListener);
        reloadTimer.stop();
        if (instance == this) {
            instance = null;
        }
        super.dispose();
    }

    /**
     * Reads the entries in the background, the first time from the file, then shows them.
     */
    private void reload() {
        if (loading) {
            changedMeanwhile = true;
            return;
        }
        loading = true;
        new SwingWorker<List<QueryHistory.Entry>, Void>() {
            @Override
            protected List<QueryHistory.Entry> doInBackground() {
                List<QueryHistory.Entry> entries = QueryHistory.getEntries();
                return QueryHistory.isRecordingOutside() ? merge(entries, QueryHistoryAgent.getEntries()) : entries;
            }

            @Override
            protected void done() {
                loading = false;
                if (!isDisplayable()) {
                    return;
                }
                try {
                    showEntries(get());
                } catch (InterruptedException | ExecutionException e) {
                    log.warn("Can't show the query history", e);
                }
                if (changedMeanwhile) {
                    changedMeanwhile = false;
                    reloadTimer.start();
                }
            }
        }.execute();
    }

    /**
     * Two lists, each newest first, as one.
     */
    @NotNull
    private static List<QueryHistory.Entry> merge(@NotNull List<QueryHistory.Entry> entries, @NotNull List<QueryHistory.Entry> others) {
        if (others.isEmpty()) {
            return entries;
        }
        List<QueryHistory.Entry> result = new ArrayList<>(entries.size() + others.size());
        int next = 0;
        for (QueryHistory.Entry entry : entries) {
            while (next < others.size() && others.get(next).time() > entry.time()) {
                result.add(others.get(next++));
            }
            result.add(entry);
        }
        result.addAll(others.subList(next, others.size()));
        return result;
    }

    private void showRecordedColumns(boolean show) {
        TableColumnModel columns = table.getColumnModel();
        if (show == (columns.getColumnCount() == model.getColumnCount())) {
            return;
        }
        if (show) {
            columns.addColumn(sourceColumn);
            columns.moveColumn(columns.getColumnCount() - 1, SOURCE_COLUMN);
            columns.addColumn(transactionColumn);
            columns.moveColumn(columns.getColumnCount() - 1, TRANSACTION_COLUMN);
        } else {
            columns.removeColumn(sourceColumn);
            columns.removeColumn(transactionColumn);
        }
        // Their room comes from the names rather than from the statement
        columns.getColumn(CONNECTION_COLUMN).setPreferredWidth(UIScale.scale(show ? 110 : 170));
        columns.getColumn(DATABASE_COLUMN).setPreferredWidth(UIScale.scale(show ? 100 : 150));
    }

    private void showEntries(@NotNull List<QueryHistory.Entry> entries) {
        model.setAll(entries);
        showRecordedColumns(entries.stream().anyMatch(entry -> entry.source() != null));
        Map<QueryHistory.Entry, Boolean> known = new IdentityHashMap<>();
        for (QueryHistory.Entry entry : entries) {
            Boolean read = reads.get(entry);
            if (read != null) {
                known.put(entry, read);
            }
        }
        reads = known;
        // Connection filter: the connection names in the history
        Object selected = connectionCombo.getSelectedItem();
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (QueryHistory.Entry entry : entries) {
            if (!CommonUtils.isEmpty(entry.connectionName())) {
                names.add(entry.connectionName());
            }
        }
        updatingCombo = true;
        try {
            DefaultComboBoxModel<String> comboModel = new DefaultComboBoxModel<>();
            comboModel.addElement(ALL_CONNECTIONS);
            names.forEach(comboModel::addElement);
            comboModel.setSelectedItem(selected != null && (selected.equals(ALL_CONNECTIONS) || names.contains(selected.toString()))
                ? selected : ALL_CONNECTIONS);
            connectionCombo.setModel(comboModel);
        } finally {
            updatingCombo = false;
        }
        applyFilter();
    }

    private void periodSelected() {
        Period selected = (Period) periodCombo.getSelectedItem();
        if (selected == Period.DATES) {
            QueryHistoryDateRange.Range range = QueryHistoryDateRange.choose(this,
                dateRange != null ? dateRange : new QueryHistoryDateRange.Range(LocalDate.now().minusDays(Period.WEEK.days), LocalDate.now()));
            if (range == null) {
                updatingCombo = true;
                try {
                    periodCombo.setSelectedItem(period);
                } finally {
                    updatingCombo = false;
                }
                return;
            }
            dateRange = range;
            // The closed list gets the width of the dates, which PeriodRenderer shows there
            periodCombo.setPrototypeDisplayValue(null);
            periodCombo.setPrototypeDisplayValue(Period.DATES);
        }
        period = selected == null ? Period.ALL : selected;
        applyFilter();
    }

    private void applyFilter() {
        String search = searchField.getText().trim().toLowerCase(Locale.ROOT);
        String connection = connectionCombo.getSelectedItem() instanceof String name && !name.equals(ALL_CONNECTIONS) ? name : null;
        boolean changesOnly = changesCheck.isSelected();
        long since = Long.MIN_VALUE;
        long until = Long.MAX_VALUE;
        if (period == Period.DATES && dateRange != null) {
            since = dateRange.getStart();
            until = dateRange.getEnd();
        } else if (period.days >= 0) {
            since = LocalDate.now().minusDays(period.days).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        }
        QueryHistory.Entry selected = getSelectedEntry();
        List<QueryHistory.Entry> visible = new ArrayList<>();
        for (QueryHistory.Entry entry : model.all) {
            if (entry.time() < since || entry.time() >= until || (connection != null && !connection.equals(entry.connectionName()))) {
                continue;
            }
            if (!search.isEmpty() && !contains(entry.query(), search) && !contains(entry.connectionName(), search)
                && !contains(entry.database(), search)) {
                continue;
            }
            if (changesOnly && Boolean.TRUE.equals(reads.get(entry))) {
                continue;
            }
            visible.add(entry);
        }
        model.setVisible(visible);
        int index = selected == null ? -1 : indexOf(visible, selected);
        if (index < 0 && !visible.isEmpty()) {
            index = 0;
        }
        if (index >= 0) {
            table.getSelectionModel().setSelectionInterval(index, index);
        }
        selectionChanged();
        exportButton.setEnabled(!visible.isEmpty());
        if (changesOnly) {
            judgeReads();
        }
        countLabel.setText(NLS.bind(model.all.size() == 1 ? EditorMessages.editor_history_count_one : EditorMessages.editor_history_count_many,
            new Object[]{visible.size(), model.all.size(), QueryHistory.getRetentionDays()}));
    }

    /**
     * Finds out in the background which of the entries not judged yet only read, then filters again.
     */
    private void judgeReads() {
        List<QueryHistory.Entry> entries = model.all.stream().filter(entry -> !reads.containsKey(entry)).toList();
        if (judging || entries.isEmpty()) {
            return;
        }
        judging = true;
        new SwingWorker<Map<QueryHistory.Entry, Boolean>, Void>() {
            @Override
            protected Map<QueryHistory.Entry, Boolean> doInBackground() {
                Map<QueryHistory.Entry, Boolean> result = new IdentityHashMap<>();
                // The same statement is often executed again
                Map<String, Boolean> texts = new HashMap<>();
                for (QueryHistory.Entry entry : entries) {
                    result.put(entry, texts.computeIfAbsent(entry.query(), QueryHistoryReads::isRead));
                }
                return result;
            }

            @Override
            protected void done() {
                judging = false;
                try {
                    reads.putAll(get());
                } catch (InterruptedException | ExecutionException e) {
                    // The entries stay in the list
                    log.debug("Can't find the statements that only read", e);
                    return;
                }
                if (isDisplayable()) {
                    applyFilter();
                }
            }
        }.execute();
    }

    private void showExportMenu() {
        List<QueryHistory.Entry> entries = model.visible;
        JPopupMenu menu = new JPopupMenu();
        menu.add(EditorMessages.editor_grid_export_csv).addActionListener(e -> QueryHistoryExport.exportCsv(this, entries));
        menu.add(EditorMessages.editor_grid_export_xlsx).addActionListener(e -> QueryHistoryExport.exportXlsx(this, entries));
        menu.show(exportButton, 0, exportButton.getHeight());
    }

    // The same entry has another transaction once that has ended
    private static int indexOf(@NotNull List<QueryHistory.Entry> entries, @NotNull QueryHistory.Entry wanted) {
        for (int i = 0; i < entries.size(); i++) {
            QueryHistory.Entry entry = entries.get(i);
            if (entry.time() == wanted.time() && (entry.id() == null ? entry.equals(wanted) : entry.id().equals(wanted.id()))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean contains(@Nullable String text, @NotNull String search) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(search);
    }

    @Nullable
    private QueryHistory.Entry getSelectedEntry() {
        int row = table.getSelectedRow();
        return row >= 0 && row < model.visible.size() ? model.visible.get(row) : null;
    }

    private void selectionChanged() {
        QueryHistory.Entry entry = getSelectedEntry();
        preview.setDataSourceContainer(entry == null ? null : findConnection(entry.connectionId()));
        preview.setText(entry == null ? "" : getPreviewText(entry)); //$NON-NLS-1$
        preview.setCaretPosition(0);
        openButton.setEnabled(entry != null);
        // The text of a change made outside may be cut, have masked passwords or name a tool of the Agent
        executeButton.setEnabled(entry != null && (entry.source() == null || entry.source() == QueryHistory.Source.QUERY_WINDOW));
    }

    private void openSelected(boolean execute) {
        QueryHistory.Entry entry = getSelectedEntry();
        if (entry == null) {
            return;
        }
        DBPDataSourceContainer container = findConnection(entry.connectionId());
        opener.openHistoryQuery(container, entry, execute && container != null);
    }

    /**
     * The statement, the bound values and the error as comment lines below it.
     */
    @NotNull
    private static String getPreviewText(@NotNull QueryHistory.Entry entry) {
        StringBuilder text = new StringBuilder(SqlFileContent.toEditorText(entry.query()));
        if (entry.parameters() != null && !entry.parameters().isEmpty()) {
            text.append("\n\n").append(QueryHistory.Parameter.toCommentLines(entry.parameters())); //$NON-NLS-1$
        }
        if (entry.error() != null) {
            text.append("\n\n").append(SQLUtils.toCommentLines(null, entry.error())); //$NON-NLS-1$
        }
        return text.toString();
    }

    private void clearHistory() {
        if (SwingPlatformUI.confirmChange(this, EditorMessages.editor_history_clear_confirm, EditorMessages.editor_history_clear_title,
            EditorMessages.editor_history_clear_title, JOptionPane.WARNING_MESSAGE)) {
            QueryHistory.clear();
        }
    }

    /**
     * The connection with the recorded id in any project of the workspace.
     */
    @Nullable
    static DBPDataSourceContainer findConnection(@Nullable String id) {
        if (id == null) {
            return null;
        }
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            DBPDataSourceContainer container = project.getDataSourceRegistry().getDataSource(id);
            if (container != null) {
                return container;
            }
        }
        return null;
    }

    @NotNull
    static String formatDuration(long millis) {
        if (millis < 1000) {
            return millis + " ms";
        }
        return String.format(Locale.ROOT, "%.2f s", millis / 1000.0); //$NON-NLS-1$
    }

    @NotNull
    static String getStatusText(@NotNull QueryHistory.Status status) {
        return switch (status) {
            case SUCCESS -> EditorMessages.editor_history_status_success;
            case ERROR -> EditorMessages.editor_history_status_error;
            case CANCELED -> EditorMessages.editor_history_status_canceled;
        };
    }

    @NotNull
    static String getSourceText(@Nullable QueryHistory.Source source) {
        return switch (source) {
            case null -> ""; //$NON-NLS-1$
            case QUERY_WINDOW -> EditorMessages.editor_history_source_window;
            case RESULTS_GRID -> EditorMessages.editor_history_source_grid;
            case OBJECT_CHANGE -> EditorMessages.editor_history_source_object;
            case TASK -> EditorMessages.editor_history_source_task;
            case TOOL -> EditorMessages.editor_history_source_tool;
            case AGENT -> EditorMessages.editor_history_source_agent;
            case MCP -> EditorMessages.editor_history_source_mcp;
        };
    }

    @NotNull
    static String getTransactionText(@Nullable QueryHistory.Transaction transaction) {
        return switch (transaction) {
            case null -> ""; //$NON-NLS-1$
            case AUTO_COMMIT -> EditorMessages.editor_history_transaction_auto;
            case COMMITTED -> EditorMessages.editor_history_transaction_committed;
            case ROLLED_BACK -> EditorMessages.editor_history_transaction_rolled_back;
            case NOT_KNOWN -> EditorMessages.editor_history_transaction_unknown;
        };
    }

    /**
     * The chosen dates in the closed list; the open list keeps "Choose dates…", which asks for them again.
     */
    private final class PeriodRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
            return super.getListCellRendererComponent(list, index < 0 && value == Period.DATES && dateRange != null ? dateRange : value,
                index, isSelected, cellHasFocus);
        }
    }

    private static final class HistoryModel extends AbstractTableModel {
        private static final String[] COLUMNS = {EditorMessages.editor_history_column_time, EditorMessages.editor_history_column_connection,
            EditorMessages.editor_history_column_database, EditorMessages.editor_history_column_source, EditorMessages.editor_history_column_duration,
            EditorMessages.editor_history_column_rows, EditorMessages.editor_history_column_status, EditorMessages.editor_history_column_transaction,
            EditorMessages.editor_history_column_statement};
        private List<QueryHistory.Entry> all = List.of();
        private List<QueryHistory.Entry> visible = List.of();

        void setAll(@NotNull List<QueryHistory.Entry> entries) {
            all = entries;
        }

        void setVisible(@NotNull List<QueryHistory.Entry> entries) {
            visible = entries;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return visible.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            QueryHistory.Entry entry = visible.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> TIME_FORMAT.format(Instant.ofEpochMilli(entry.time()).atZone(ZoneId.systemDefault()));
                case 1 -> CommonUtils.notEmpty(entry.connectionName());
                case 2 -> CommonUtils.notEmpty(entry.database());
                case SOURCE_COLUMN -> getSourceText(entry.source());
                case DURATION_COLUMN -> formatDuration(entry.durationMs());
                case ROWS_COLUMN -> entry.rows() < 0 ? "" : String.valueOf(entry.rows());
                case 6 -> entry.status();
                case TRANSACTION_COLUMN -> getTransactionText(entry.getOutcome());
                default -> entry.query().strip().replaceAll("\\s+", " "); //$NON-NLS-1$ //$NON-NLS-2$
            };
        }
    }

    /**
     * Status with its icon, numbers right-aligned, the statement on one line.
     */
    private static final class HistoryRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int viewColumn) {
            super.getTableCellRendererComponent(table, value, isSelected, false, row, viewColumn);
            int column = table.convertColumnIndexToModel(viewColumn);
            setIcon(null);
            setHorizontalAlignment(column == DURATION_COLUMN || column == ROWS_COLUMN ? RIGHT : LEFT);
            if (value instanceof QueryHistory.Status status) {
                setText(getStatusText(status));
                setIcon(UiIcons.get(switch (status) {
                    case SUCCESS -> "check"; //$NON-NLS-1$
                    case ERROR -> "error"; //$NON-NLS-1$
                    case CANCELED -> "warning"; //$NON-NLS-1$
                }));
            }
            setToolTipText(column == STATEMENT_COLUMN && value != null ? GeneralUtils.truncateText(value.toString(), 500) : null);
            return this;
        }
    }
}
