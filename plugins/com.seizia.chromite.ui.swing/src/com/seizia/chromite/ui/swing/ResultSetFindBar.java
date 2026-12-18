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
import com.seizia.chromite.ui.swing.internal.GridNavMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.IntStream;

/**
 * 결과 안 찾기·바꾸기 줄(SWT 결과 그리드의 Find/Replace, {@code ResultsetFindReplaceOverlay}·{@code SpreadsheetFindReplaceTarget}): 결과 위에 붙는
 * 줄로, 표에 보이는 글자에서 찾는 말을 차례로 찾아 그 칸으로 가고, 바꾸기 줄이 보이면 찾은 칸의 글자를 바꾼다.
 *
 * 설계:
 * <ul>
 *     <li>찾는 곳은 표의 표시 문자열(보이는 열, 표의 열 순서, 행 순서)이다. NULL 칸은 건너뛴다(값이 아니라 표지). 지금 칸 다음부터 찾고 끝에 닿으면
 *     처음부터 다시 찾는다. 대소문자 구분, 단어 단위, 정규식을 고를 수 있다(SWT와 같음, 기본은 모두 끔). 단어 단위는 글자·숫자·밑줄이 앞뒤에 붙지 않은
 *     곳이다(한국어도 글자로 봄. Java의 {@code \b}는 ASCII만 글자로 봄). 정규식을 켜면 단어 단위는 꺼진다(SWT·Eclipse와 같음).</li>
 *     <li>"선택 영역에서"를 켜면 고른 칸(고른 행 × 고른 열)만 찾고 바꾼다. 여러 칸을 고르고 열면 켜진다(SSMS "현재 선택 영역", Excel). 그때는
 *     선택을 그대로 두고 현재 칸만 옮긴다(Excel처럼). 그래서 표에 초점이 없어도 현재 칸에 초점 테두리를 그린다({@link ResultSetGrid#setFoundCellShown}).
 *     끄면 결과 전체이고 찾은 칸 하나를 고른다.</li>
 *     <li>바꾸기는 칸 단위다. 바꾸기는 현재 칸이 맞으면 그 칸 안의 맞는 곳을 모두 바꾸고 다음 칸으로 가고, 맞지 않으면 다음 칸으로만 간다. 모두 바꾸기는
 *     범위의 맞는 칸을 모두 바꾼다. 새 글자는 칸이 보이는 글자에서 맞는 곳을 바꾼 것이고, 셀 편집기에 친 글자처럼 열의 값 처리기가 값을 만든다
 *     ({@link ResultSetGrid#replaceCellTexts}). 그래서 바꾼 칸은 바뀐 칸으로 보이고 Save에서만 저장되며 Cancel·실행 취소로 되돌린다. 고칠 수 없는 칸
 *     (읽기 전용 결과, LOB·이진, 지운 행)과 열이 받지 않는 값은 건너뛰고 몇 개인지와 첫 이유를 보인다. 정규식이면 바꿀 글자의 {@code $1}이 묶음이다.</li>
 *     <li>모두 몇 개인지와 지금 몇 번째인지 보인다("3 / 17", {@link #MAX_COUNTED_CELLS}칸이 넘는 범위는 세지 않음).</li>
 *     <li>Ctrl+F가 찾기 줄만, Ctrl+H가 바꾸기 줄과 함께 연다(쿼리 편집기의 찾기·바꾸기와 같은 키, 고른 칸의 짧은 글자를 처음 찾는 말로). Enter/F3은
 *     다음, Shift+Enter/Shift+F3은 이전, 바꾸기 칸의 Enter는 바꾸기, Esc는 닫고 표로 돌아간다.</li>
 *     <li>읽은 행만 찾고 바꾼다. 서버에서 거르려면 열 필터를 쓴다.</li>
 * </ul>
 * 모든 메서드는 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/swing-grid-navigation.md "결과 안 찾기")
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-12-19 바꾸기 줄(Ctrl+H, 바꾸기·모두 바꾸기), 단어 단위·정규식·선택 영역에서. 찾기는 정규식 하나로 맞춤(앱 변경 458 P42 결정 D28,
 *   docs/chromite/swing-grid-navigation.md "결과 안 찾기와 바꾸기")
 */
final class ResultSetFindBar extends JPanel {

    /**
     * Scopes up to this many cells get the match count ("3 / 17").
     */
    private static final long MAX_COUNTED_CELLS = 2_000_000;
    /**
     * A character that continues a word: a whole-word match has none of them right before or after it.
     */
    private static final String WORD_CHARACTER = "[\\p{L}\\p{N}_]"; //$NON-NLS-1$

    private final Supplier<ResultSetGrid> gridSupplier;
    private final JTextField field = new BarField();
    private final JTextField replaceField = new BarField();
    private final JCheckBox matchCase = new JCheckBox(GridNavMessages.gridnav_find_match_case);
    private final JCheckBox wholeWord = new JCheckBox(GridNavMessages.gridnav_find_whole_word);
    private final JCheckBox regex = new JCheckBox(GridNavMessages.gridnav_find_regex);
    private final JCheckBox inSelection = new JCheckBox(GridNavMessages.gridnav_find_in_selection);
    // Takes only the room left in its line, cut with "…" (the whole text is its tool tip): a long outcome must not widen
    // the bar, which would make the grid bag lay every part out at its minimum size (the options line would get no width)
    private final JLabel resultLabel = new JLabel() {
        @Override
        public Dimension getMinimumSize() {
            return new Dimension(0, super.getMinimumSize().height);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(0, super.getPreferredSize().height);
        }
    };
    private final JLabel replaceLabel = new JLabel(GridNavMessages.gridnav_replace_label);
    private final JPanel replaceTools = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 1));

    /**
     * A field of the bar: keeps its width when the bar is narrow (a grid bag shrinks a text field to nothing first).
     */
    private static final class BarField extends JTextField {
        BarField() {
            super(24);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }
    }

    /**
     * The cells a search goes through, in order: every row of {@code rows} with every column of {@code columns}.
     *
     * @param rows      row indexes of the table, ascending
     * @param columns   column indexes of the table (view), ascending
     * @param selection the scope is the selection: finding moves the current cell and keeps the selection
     */
    private record Scope(int[] rows, int[] columns, boolean selection) {
        long size() {
            return (long) rows.length * columns.length;
        }

        int row(long index) {
            return rows[(int) (index / columns.length)];
        }

        int column(long index) {
            return columns[(int) (index % columns.length)];
        }
    }

    /**
     * @param gridSupplier the result's current grid (null while there is none)
     */
    ResultSetFindBar(@NotNull Supplier<ResultSetGrid> gridSupplier) {
        super(new GridBagLayout());
        this.gridSupplier = gridSupplier;
        field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, GridNavMessages.gridnav_find_placeholder);
        replaceField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, GridNavMessages.gridnav_replace_placeholder);
        JButton previous = new JButton(GridNavMessages.gridnav_find_previous);
        previous.setToolTipText(GridNavMessages.gridnav_find_previous_tip);
        previous.addActionListener(e -> find(false));
        JButton next = new JButton(GridNavMessages.gridnav_find_next);
        next.setToolTipText(GridNavMessages.gridnav_find_next_tip);
        next.addActionListener(e -> find(true));
        JButton replace = new JButton(GridNavMessages.gridnav_replace_one);
        replace.setToolTipText(GridNavMessages.gridnav_replace_one_tip);
        replace.addActionListener(e -> replace());
        JButton replaceAll = new JButton(GridNavMessages.gridnav_replace_all);
        replaceAll.setToolTipText(GridNavMessages.gridnav_replace_all_tip);
        replaceAll.addActionListener(e -> replaceAll());
        for (JCheckBox option : new JCheckBox[]{matchCase, wholeWord, regex, inSelection}) {
            option.addActionListener(e -> resultLabel.setText(""));
        }
        // A pattern has its own word boundaries
        regex.addActionListener(e -> wholeWord.setEnabled(!regex.isSelected()));
        resultLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        Action close = ResultSetViewerPanel.createAction(GridNavMessages.gridnav_find_close, null, this::close);
        for (JComponent component : new JComponent[]{previous, next, matchCase, wholeWord, regex, inSelection, replace, replaceAll}) {
            component.setFocusable(false);
        }

        JPanel findButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 1));
        findButtons.add(previous);
        findButtons.add(next);
        replaceTools.add(replace);
        replaceTools.add(replaceAll);
        // Cut at the right when the bar is narrow rather than pushing the close button away
        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0)) {
            @Override
            public Dimension getMinimumSize() {
                return new Dimension(0, super.getMinimumSize().height);
            }
        };
        options.add(matchCase);
        options.add(wholeWord);
        options.add(regex);
        options.add(inSelection);
        // Labels in one column so both fields start at the same place, the options below them (as Edit > Find shows them),
        // the result taking the room that is left before the close button
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.gridy = 0;
        c.gridx = 0;
        c.insets = new Insets(1, 4, 1, 0);
        add(new JLabel(GridNavMessages.gridnav_find_label), c);
        c.gridx = 1;
        add(field, c);
        c.gridx = 2;
        c.insets = new Insets(0, 0, 0, 0);
        add(findButtons, c);
        c.gridx = 3;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(1, 4, 1, 4);
        add(resultLabel, c);
        c.gridx = 4;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(0, 0, 0, 2);
        add(UiIcons.createActionButton(close, "close"), c); //$NON-NLS-1$
        c.gridy = 1;
        c.gridx = 0;
        c.insets = new Insets(1, 4, 1, 0);
        add(replaceLabel, c);
        c.gridx = 1;
        add(replaceField, c);
        c.gridx = 2;
        c.insets = new Insets(0, 0, 0, 0);
        add(replaceTools, c);
        c.gridy = 2;
        c.gridx = 1;
        c.gridwidth = GridBagConstraints.REMAINDER;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 1, 0);
        add(options, c);

        field.addActionListener(e -> find(true));
        replaceField.addActionListener(e -> replace());
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "chromite.findPrevious", () -> find(false)); //$NON-NLS-1$
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F3, 0), "chromite.findNext", () -> find(true)); //$NON-NLS-1$
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F3, InputEvent.SHIFT_DOWN_MASK), "chromite.findPreviousF3", () -> find(false)); //$NON-NLS-1$
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "chromite.findClose", this::close); //$NON-NLS-1$
        // The text fields' own Ctrl+H deletes the character before the caret
        for (JTextField textField : new JTextField[]{field, replaceField}) {
            textField.getInputMap(WHEN_FOCUSED).put(UiKeys.command(KeyEvent.VK_H), "chromite.replaceBar"); //$NON-NLS-1$
            textField.getActionMap().put("chromite.replaceBar", ResultSetViewerPanel.createAction("chromite.replaceBar", null, () -> open(true))); //$NON-NLS-1$ //$NON-NLS-2$
        }
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                resultLabel.setText("");
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                resultLabel.setText("");
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });
        setReplaceShown(false);
        setVisible(false);
    }

    private void bind(@NotNull KeyStroke key, @NotNull String name, @NotNull Runnable task) {
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(key, name);
        getActionMap().put(name, ResultSetViewerPanel.createAction(name, null, task));
    }

    private void setReplaceShown(boolean shown) {
        replaceLabel.setVisible(shown);
        replaceField.setVisible(shown);
        replaceTools.setVisible(shown);
    }

    /**
     * Shows the bar with the text of the selected cell (a short one) and puts the focus in it.
     *
     * @param replace with the replace line (Ctrl+H), or without it (Ctrl+F)
     */
    void open(boolean replace) {
        ResultSetGrid grid = gridSupplier.get();
        JTable table = grid == null ? null : grid.getTable();
        if (table != null) {
            if (field.getText().isEmpty()) {
                int row = table.getSelectionModel().getLeadSelectionIndex();
                int column = table.getColumnModel().getSelectionModel().getLeadSelectionIndex();
                String text = cellText(table, row, column);
                if (text != null && text.length() <= 100 && text.indexOf('\n') < 0) {
                    field.setText(text);
                }
            }
            // Several selected cells are where to look (SSMS "Current selection"); one cell is only where to start
            inSelection.setSelected((long) table.getSelectedRowCount() * table.getSelectedColumnCount() > 1);
            // The current cell is the selected one until a find moves it inside the selection
            grid.setFoundCellShown(false);
        }
        setReplaceShown(replace);
        resultLabel.setText("");
        setVisible(true);
        revalidate();
        repaint();
        field.selectAll();
        field.requestFocusInWindow();
    }

    private void close() {
        setVisible(false);
        revalidate();
        ResultSetGrid grid = gridSupplier.get();
        if (grid != null) {
            grid.setFoundCellShown(false);
            grid.getTable().requestFocusInWindow();
        }
    }

    /**
     * Finds the next (or previous) cell with the text after the current one and moves there.
     */
    void find(boolean forward) {
        ResultSetGrid grid = gridSupplier.get();
        Pattern pattern = compile();
        if (grid == null || pattern == null) {
            return;
        }
        JTable table = grid.getTable();
        Scope scope = getScope(table);
        long found = findNext(table, scope, pattern, forward);
        if (found < 0) {
            showResult(GridNavMessages.gridnav_find_none);
            return;
        }
        moveTo(grid, scope, found);
        showResult(describePosition(table, scope, pattern, found));
    }

    /**
     * Replaces the matches in the current cell when it has any, then finds the next cell.
     */
    private void replace() {
        ResultSetGrid grid = gridSupplier.get();
        Pattern pattern = compile();
        if (grid == null || pattern == null) {
            return;
        }
        JTable table = grid.getTable();
        Scope scope = getScope(table);
        int row = table.getSelectionModel().getLeadSelectionIndex();
        int column = table.getColumnModel().getSelectionModel().getLeadSelectionIndex();
        String text = isInScope(scope, row, column) ? cellText(table, row, column) : null;
        ResultSetGrid.ReplaceOutcome outcome = null;
        if (text != null && pattern.matcher(text).find()) {
            String newText = replaceText(pattern, text);
            if (newText == null) {
                return;
            }
            outcome = grid.replaceCellTexts(new int[]{row}, new int[]{table.convertColumnIndexToModel(column)}, new String[]{newText});
        }
        long found = findNext(table, scope, pattern, true);
        if (found < 0) {
            showResult(outcome != null ? describeOutcome(outcome) : GridNavMessages.gridnav_find_none);
            return;
        }
        moveTo(grid, scope, found);
        // A skipped cell says why; otherwise the position of the next match, as Next shows it
        showResult(outcome != null && outcome.skipped() > 0 ? describeOutcome(outcome) : describePosition(table, scope, pattern, found));
    }

    /**
     * Replaces the matches in every cell of the scope.
     */
    private void replaceAll() {
        ResultSetGrid grid = gridSupplier.get();
        Pattern pattern = compile();
        if (grid == null || pattern == null) {
            return;
        }
        JTable table = grid.getTable();
        Scope scope = getScope(table);
        IntStream.Builder rows = IntStream.builder();
        IntStream.Builder columns = IntStream.builder();
        List<String> texts = new ArrayList<>();
        for (long index = 0; index < scope.size(); index++) {
            int row = scope.row(index);
            int column = scope.column(index);
            String text = cellText(table, row, column);
            if (text != null && pattern.matcher(text).find()) {
                String newText = replaceText(pattern, text);
                if (newText == null) {
                    return;
                }
                rows.add(row);
                columns.add(table.convertColumnIndexToModel(column));
                texts.add(newText);
            }
        }
        if (texts.isEmpty()) {
            showResult(GridNavMessages.gridnav_find_none);
            return;
        }
        showResult(describeOutcome(grid.replaceCellTexts(rows.build().toArray(), columns.build().toArray(), texts.toArray(String[]::new))));
    }

    /**
     * The pattern of the find text and options, or null (no text, or an invalid regular expression, which the bar shows).
     */
    @Nullable
    private Pattern compile() {
        String text = field.getText();
        if (text.isEmpty()) {
            return null;
        }
        int flags = matchCase.isSelected() ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        if (regex.isSelected()) {
            try {
                return Pattern.compile(text, flags);
            } catch (PatternSyntaxException e) {
                showResult(NLS.bind(CoreMessages.find_invalid_regex, e.getDescription()));
                return null;
            }
        }
        String quoted = Pattern.quote(text);
        if (wholeWord.isSelected()) {
            quoted = "(?<!" + WORD_CHARACTER + ")" + quoted + "(?!" + WORD_CHARACTER + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        return Pattern.compile(quoted, flags);
    }

    /**
     * The text of a cell with every match replaced, or null when the replacement refers to a group the pattern does not
     * have (the bar shows it).
     */
    @Nullable
    private String replaceText(@NotNull Pattern pattern, @NotNull String text) {
        // Without a regular expression, "$" and "\" of the replacement are plain characters
        String replacement = regex.isSelected() ? replaceField.getText() : Matcher.quoteReplacement(replaceField.getText());
        try {
            return pattern.matcher(text).replaceAll(replacement);
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            showResult(NLS.bind(CoreMessages.find_invalid_regex, e.getMessage()));
            return null;
        }
    }

    @NotNull
    private Scope getScope(@NotNull JTable table) {
        if (inSelection.isSelected()) {
            return new Scope(table.getSelectedRows(), table.getSelectedColumns(), true);
        }
        return new Scope(IntStream.range(0, table.getRowCount()).toArray(), IntStream.range(0, table.getColumnCount()).toArray(), false);
    }

    private static boolean isInScope(@NotNull Scope scope, int row, int column) {
        return Arrays.binarySearch(scope.rows(), row) >= 0 && Arrays.binarySearch(scope.columns(), column) >= 0;
    }

    /**
     * The scope index of the next (or previous) matching cell after the current one, going on from the other end, or -1.
     */
    private static long findNext(@NotNull JTable table, @NotNull Scope scope, @NotNull Pattern pattern, boolean forward) {
        // long: rows times columns can pass the int range
        long total = scope.size();
        if (total == 0) {
            return -1;
        }
        int rowIndex = Arrays.binarySearch(scope.rows(), table.getSelectionModel().getLeadSelectionIndex());
        int columnIndex = Arrays.binarySearch(scope.columns(), table.getColumnModel().getSelectionModel().getLeadSelectionIndex());
        long start = rowIndex < 0 || columnIndex < 0 ? (forward ? -1 : total) : (long) rowIndex * scope.columns().length + columnIndex;
        for (long step = 1; step <= total; step++) {
            long index = Math.floorMod(start + (forward ? step : -step), total);
            if (matches(table, scope.row(index), scope.column(index), pattern)) {
                return index;
            }
        }
        return -1;
    }

    /**
     * Makes the found cell the current one: the only selected cell, or inside the selection that is the scope.
     */
    private static void moveTo(@NotNull ResultSetGrid grid, @NotNull Scope scope, long index) {
        JTable table = grid.getTable();
        int row = scope.row(index);
        int column = scope.column(index);
        if (scope.selection()
            && table.getSelectionModel() instanceof DefaultListSelectionModel rows
            && table.getColumnModel().getSelectionModel() instanceof DefaultListSelectionModel columns) {
            rows.moveLeadSelectionIndex(row);
            columns.moveLeadSelectionIndex(column);
            table.scrollRectToVisible(table.getCellRect(row, column, true));
            grid.setFoundCellShown(true);
            table.repaint();
        } else {
            grid.setFoundCellShown(false);
            table.changeSelection(row, column, false, false);
        }
    }

    @NotNull
    private static String describePosition(@NotNull JTable table, @NotNull Scope scope, @NotNull Pattern pattern, long found) {
        long total = scope.size();
        if (total > MAX_COUNTED_CELLS) {
            // Counting every match of a very large result would hold up the UI
            return GridNavMessages.gridnav_find_found;
        }
        int matches = 0;
        int position = 0;
        for (long index = 0; index < total; index++) {
            if (matches(table, scope.row(index), scope.column(index), pattern)) {
                matches++;
                if (index == found) {
                    position = matches;
                }
            }
        }
        return NLS.bind(GridNavMessages.gridnav_find_position, position, matches);
    }

    @NotNull
    private static String describeOutcome(@NotNull ResultSetGrid.ReplaceOutcome outcome) {
        if (outcome.skipped() == 0) {
            return NLS.bind(GridNavMessages.gridnav_replace_done, outcome.replaced());
        }
        return NLS.bind(GridNavMessages.gridnav_replace_skipped, new Object[]{outcome.replaced(), outcome.skipped(), outcome.reason()});
    }

    private void showResult(@NotNull String text) {
        resultLabel.setText(text);
        // A skip reason may hold a database error
        resultLabel.setToolTipText(text);
    }

    private static boolean matches(@NotNull JTable table, int row, int column, @NotNull Pattern pattern) {
        String text = cellText(table, row, column);
        return text != null && pattern.matcher(text).find();
    }

    /**
     * The text a cell shows, or null for NULL and cells out of the table.
     */
    @Nullable
    private static String cellText(@NotNull JTable table, int row, int column) {
        if (row < 0 || column < 0 || row >= table.getRowCount() || column >= table.getColumnCount()) {
            return null;
        }
        Object value = table.getValueAt(row, column);
        return value == null || value == ResultSetGrid.NULL_VALUE ? null : value.toString();
    }
}
