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
import com.seizia.chromite.ui.swing.internal.DictionaryMessages;
import com.seizia.chromite.ui.swing.internal.ValueEditMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDLabelValuePair;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDictionary;
import com.seizia.chromite.model.struct.DBSDictionaryAccessor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 외래 키 열의 값을 참조하는 테이블의 키 값에서 고르는 대화상자(SWT {@code ReferenceValueEditor}).
 *
 * 설계:
 * <ul>
 *     <li>값 목록은 모델의 사전 접근기({@link DBSDictionaryAccessor})가 읽는다. 어느 관계를 쓸지는 SWT처럼
 *     {@link DBStructUtils#getEnumerableConstraint}(열의 첫 외래 키 중 참조 테이블이 값을 나열할 수 있는 것)가 정하고,
 *     참조되는 열은 {@link DBUtils#getReferenceAttribute}로 찾는다. 설명 열(가상 엔터티의 설명 열, 없으면 모델이 고른 글자 열)과
 *     정렬·검색 SQL도 접근기가 만든다. 그래서 실제 외래 키와 가상 외래 키 모두에 쓰고 DB마다 다른 코드는 없다.</li>
 *     <li>여러 열 외래 키는 같은 행의 다른 키 열 값을 조건으로 준다(SWT {@code restColumns}와 같음): 그 값과 맞는 키만 나온다.</li>
 *     <li>한 번에 읽는 수는 연결 설정 {@link ModelPreferences#DICTIONARY_MAX_ROWS}(기본 200)이다. 검색어가 없으면 처음부터({@code getValues}),
 *     있으면 값과 설명에서 대소문자 없이 찾는다({@code getSimilarValues}). "더 읽기"가 다음 묶음을 붙인다. SWT의 지금 값 주변 읽기
 *     ({@code getValuesNear})는 접근기마다 지원이 달라 쓰지 않고, 읽은 목록에 지금 값이 있으면 고른다.</li>
 *     <li>"더 읽기"는 행을 끝에 붙인다고만 표에 알린다(행 추가 이벤트). 데이터 전체가 바뀌었다는 이벤트는 표가 선택을 지우므로, 고른 값과 스크롤 위치가 그대로 남게 하려는 것이다.
 *     새 목록(찾기, 설명 열 저장)은 그때까지 고른 값이 새 목록에 있으면 그 값을, 없으면 셀의 지금 값을 고르고, 둘 다 없으면 고른 것 없이(확인 꺼짐) 목록 맨 위를 보인다.
 *     새 목록은 첫 묶음만 읽으므로 "더 읽기"로 읽었던 뒤쪽 값은 다시 "더 읽기"를 해도 고른 상태로 돌아오지 않는다.</li>
 *     <li>읽기는 백그라운드 Job이 하고, 입력이 바뀌면 0.3초 뒤 다시 읽는다. 늦게 끝난 이전 읽기 결과는 버린다(세대 번호).</li>
 *     <li>고른 값은 키 열의 값이고, 열의 값 처리기가 셀 값으로 바꾼다({@link ResultSetValueDialogs.Picked}). 셀만 바뀌므로 OK가 기본 단추다.</li>
 *     <li>아래 줄 "더 읽기" 다음의 "설명 열" 단추가 참조하는 테이블의 설명 열 대화상자({@link DictionaryColumnsDialog})를 연다(SWT "Define description"). 설명이 틀린 것을 본 자리에서
 *     고치고, 저장하면 목록을 다시 읽는다. 테이블은 관계를 푼 뒤에야 알므로 첫 읽기가 관계를 푼 뒤 켜진다.</li>
 *     <li>상태 글(값 수, 읽는 중)은 목록 바로 아래 제 줄에 대화상자 폭 전체로 있고, 그 아래가 단추 줄(왼쪽 더 읽기·설명 열, 오른쪽 확인·취소)이다.
 *     단추 줄에 끼우면 기본 크기에서 남는 폭이 몇 글자뿐이라 값 수가 잘렸다. 대화상자 폭보다 긴 글만 "…"로 줄고 전체 글은 도구 설명이다.
 *     흐름 배치(FlowLayout)는 긴 글을 줄 높이가 보여 주지 않는 둘째 줄로 넘기므로 쓰지 않는다.</li>
 *     <li>첫 읽기나 찾기가 실패하면 그 이유(DB 오류 전체, 원인마다 한 줄)를 목록 자리에 줄을 바꾸는 글로 보인다(관리 표의 "읽을 수 없음" 안내와
 *     같은 방식, {@link WrappingNote.MessageArea}). 목록은 그때 비었거나 다른 검색의 값이다. 글이 목록 자리보다 길면 스크롤 막대로 본다.</li>
 *     <li>"더 읽기"가 실패하면 목록은 같은 검색에서 이미 읽은 값이므로 목록과 선택을 그대로 두고, 이유를 상태 줄에 오류 색 한 줄(전체 글은 도구 설명)로
 *     보이며 "더 읽기"를 다시 켜 다시 시도하게 한다. 다음 읽기가 상태 줄을 보통 색으로 되돌린다.</li>
 *     <li>최소 크기는 배치한 크기에서 셈한다: 두 단추 묶음이 겹치지 않고 상태 한 줄이 들어가는 폭과 높이.</li>
 *     <li>값과 설명은 결과 표의 칸과 같은 한 줄 글자로 보인다({@link ResultSetDisplayOptions#toCellText}, 결과 연결의 공백 문자 표시 설정을 따름).
 *     표의 칸 그리기는 줄바꿈을 그리지 않아 "a⏎b"가 "ab"인 값과 같아 보이기 때문이다. 복사되는 글자는 그대로다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성: 참조 값 고르기 (docs/chromite/swing-value-editors.md)
 * - 2026-11-28 Ctrl+C가 결과 표처럼 복사({@link ResultSetCopyFormats.TableCopyHandler}: 필요할 때 따옴표, 이스케이프한 HTML) (앱 변경 #189,
 *   docs/chromite/swing-grid-editing.md "엑셀로 붙여넣는 복사")
 * - 2026-12-15 "설명 열" 단추(앱 변경 407, docs/chromite/swing-value-editors.md "설명 열")
 * - 2026-12-15 읽지 못한 이유가 보이지 않던 것: 첫 읽기·찾기의 이유는 목록 자리에, "더 읽기"의 이유는 상태 줄에. 상태 글은 목록 아래 제 줄로,
 *   최소 크기는 배치한 크기에서. 단추 줄(FlowLayout)에서는 긴 글이 보이지 않는 둘째 줄로 넘어가 빈 목록만 보였다(결함 413, 같은 문서 "설명 열")
 * - 2026-12-16 "더 읽기"가 고른 행을 지우던 것: 붙인 행만 알리고, 찾기·설명 열 저장의 새 목록은 고른 값이 있으면 그 값을 다시 고름(결함 421,
 *   같은 문서 "참조 값 고르기")
 * - 2026-12-19 값과 설명이 결과 표처럼 한 줄로 보임({@link ResultSetDisplayOptions#toCellText}): 줄바꿈이 빠져 "a⏎b"가 "ab"로 보였다
 *   (결함 480, docs/chromite/swing-value-editors.md "참조 값 고르기")
 * - 2026-12-29 복사한 이진 키가 화면의 앞부분이 아니라 값 전체임
 *   (작업 1253, docs/chromite/swing-result-viewer.md "표 밖의 복사")
 */
final class ResultSetReferencePicker extends JDialog {

    private static final int SEARCH_DELAY_MS = 300;

    private final ResultSetEditModel model;
    private final DBDAttributeBinding binding;
    private final int column;
    private final Object[] rowValues;
    @Nullable
    private final Object current;
    private final int pageSize;
    private final List<DBDLabelValuePair> pairs = new ArrayList<>();
    private final PairsModel pairsModel = new PairsModel();
    private final JTable table = new JTable(pairsModel);
    private final JTextField searchField = new JTextField(28);
    private final JLabel sourceLabel = new JLabel(" "); //$NON-NLS-1$
    private final JLabel statusLabel = new JLabel(" "); //$NON-NLS-1$
    /**
     * Why no values could be read, shown in the list's place.
     */
    private final JTextArea reasonArea = new WrappingNote.MessageArea(""); //$NON-NLS-1$
    private final JScrollPane scroll = new JScrollPane(table);
    private final JButton moreButton = new JButton(ValueEditMessages.valueedit_ref_more);
    private final JButton descriptionButton = new JButton(DictionaryMessages.dict_command);
    private final JButton okButton = new JButton(CoreMessages.common_ok);
    private final Timer searchTimer;
    private int generation;
    /**
     * The referenced table, known once a load resolved the foreign key (the description columns button edits it).
     */
    @Nullable
    private DBSEntity referencedTable;
    @Nullable
    private ResultSetValueDialogs.Picked result;

    private ResultSetReferencePicker(@NotNull Window owner, @NotNull ResultSetEditModel model, int row, int column) {
        super(owner, NLS.bind(ValueEditMessages.valueedit_ref_title, model.getAttributes()[column].getName()), ModalityType.APPLICATION_MODAL);
        this.model = model;
        this.binding = model.getAttributes()[column];
        this.column = column;
        this.rowValues = model.getRow(row).values.clone();
        this.current = rowValues[column];
        int rows = model.getExecutionContext().getDataSource().getContainer().getPreferenceStore().getInt(ModelPreferences.DICTIONARY_MAX_ROWS);
        this.pageSize = rows > 0 ? rows : 200;

        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, ValueEditMessages.valueedit_ref_search);
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
        searchTimer = new Timer(SEARCH_DELAY_MS, e -> load(false));
        searchTimer.setRepeats(false);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                searchTimer.restart();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                searchTimer.restart();
            }
        });
        // Down moves from the search field to the list
        searchField.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "chromite.toList"); //$NON-NLS-1$
        searchField.getActionMap().put("chromite.toList", new AbstractAction() { //$NON-NLS-1$
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (table.getRowCount() > 0) {
                    table.requestFocusInWindow();
                    if (table.getSelectedRow() < 0) {
                        table.changeSelection(0, 0, false, false);
                    }
                }
            }
        });

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setTransferHandler(new ResultSetCopyFormats.TableCopyHandler() {
            @Nullable
            @Override
            protected Object getCellValue(@NotNull JTable pairsTable, int row, int col) {
                Object shown = super.getCellValue(pairsTable, row, col);
                return col == 0 ? ResultSetCopyFormats.getCopyText(binding, pairs.get(row).getValue(), String.valueOf(shown)) : shown;
            }
        });
        table.setFillsViewportHeight(true);
        // One line, as the grid shows a cell: the label would draw "a<LF>b" as "ab"
        ResultSetDisplayOptions displayOptions = ResultSetDisplayOptions.read(model.getExecutionContext());
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int col) {
                return super.getTableCellRendererComponent(t, value instanceof String text ? displayOptions.toCellText(text) : value,
                    isSelected, hasFocus, row, col);
            }
        });
        table.getTableHeader().setReorderingAllowed(false);
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(300);
        table.getSelectionModel().addListSelectionListener(e -> okButton.setEnabled(table.getSelectedRow() >= 0));
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && table.rowAtPoint(e.getPoint()) >= 0) {
                    pickSelected();
                }
            }
        });
        // Enter in the list picks the row (the table would move to the next row)
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "chromite.pick"); //$NON-NLS-1$
        table.getActionMap().put("chromite.pick", new AbstractAction() { //$NON-NLS-1$
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                pickSelected();
            }
        });
        setStatus(" ", false); //$NON-NLS-1$
        moreButton.setEnabled(false);
        moreButton.addActionListener(e -> load(true));
        descriptionButton.setToolTipText(DictionaryMessages.dict_command_tip);
        descriptionButton.setEnabled(false);
        descriptionButton.addActionListener(e -> {
            if (referencedTable != null && DictionaryColumnsDialog.edit(this, referencedTable)) {
                load(false);
            }
        });
        okButton.setEnabled(false);
        okButton.addActionListener(e -> pickSelected());
        JButton cancelButton = new JButton(CoreMessages.common_cancel);
        cancelButton.addActionListener(e -> dispose());

        JPanel north = new JPanel(new BorderLayout(0, 6));
        north.add(sourceLabel, BorderLayout.NORTH);
        north.add(searchField, BorderLayout.CENTER);
        reasonArea.setEditable(false);
        reasonArea.setLineWrap(true);
        reasonArea.setWrapStyleWord(true);
        reasonArea.setOpaque(false);
        reasonArea.setFocusable(false);
        reasonArea.setFont(UIManager.getFont("Label.font")); //$NON-NLS-1$
        reasonArea.setBorder(BorderFactory.createEmptyBorder(16, 10, 16, 10));
        reasonArea.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.status.error"); //$NON-NLS-1$
        scroll.setPreferredSize(new Dimension(480, 320));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(okButton);
        buttons.add(cancelButton);
        JPanel listButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        listButtons.add(moreButton);
        listButtons.add(descriptionButton);
        JPanel buttonRow = new JPanel(new BorderLayout(8, 0));
        buttonRow.add(listButtons, BorderLayout.WEST);
        buttonRow.add(buttons, BorderLayout.EAST);
        // The status has a line of its own, the full width of the dialog: between the button groups only a few
        // characters fit. A text wider than the dialog is cut with "…" (the full text is its tool tip)
        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.add(statusLabel, BorderLayout.NORTH);
        south.add(buttonRow, BorderLayout.SOUTH);
        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        root.add(north, BorderLayout.NORTH);
        root.add(scroll, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        // Picking a value changes the cell, not the database: OK is the default, Esc cancels
        getRootPane().setDefaultButton(okButton);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        // Narrower, the two button groups would overlap; lower, the list and the status line would have no room.
        // The list keeps a few rows: the packed height less what the list asked for, plus a quarter of it
        Insets frame = getInsets();
        Insets pad = root.getInsets();
        Dimension packed = getSize();
        setMinimumSize(new Dimension(
            listButtons.getPreferredSize().width + 8 + buttons.getPreferredSize().width + pad.left + pad.right + frame.left + frame.right,
            packed.height - scroll.getPreferredSize().height * 3 / 4));
        setLocationRelativeTo(owner);
    }

    /**
     * Shows the picker of a foreign key cell and waits.
     *
     * @return the key value picked, or null if canceled
     */
    @Nullable
    static ResultSetValueDialogs.Picked pick(@NotNull Component parent, @NotNull ResultSetEditModel model, int row, int column) {
        Window window = parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent);
        ResultSetReferencePicker picker = new ResultSetReferencePicker(window, model, row, column);
        picker.load(false);
        picker.setVisible(true);
        picker.searchTimer.stop();
        // A load still running delivers to a closed dialog: its generation no longer matches
        picker.generation++;
        return picker.result;
    }

    private void pickSelected() {
        int selected = table.getSelectedRow();
        if (selected < 0) {
            return;
        }
        result = new ResultSetValueDialogs.Picked(pairs.get(selected).getValue());
        dispose();
    }

    /**
     * Reads the values of the search text: the first page, or the next one after those shown.
     */
    private void load(boolean more) {
        int loadGeneration = ++generation;
        String search = searchField.getText().strip();
        int offset = more ? pairs.size() : 0;
        setStatus(ValueEditMessages.valueedit_ref_loading, false);
        moreButton.setEnabled(false);
        new AbstractJob("Read referenced values") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                List<DBDLabelValuePair> read = null;
                String source = null;
                DBSEntity table = null;
                Throwable error = null;
                try {
                    Reader reader = new Reader(monitor);
                    source = reader.source;
                    table = reader.table;
                    read = reader.read(search, offset);
                } catch (Throwable e) {
                    error = e;
                }
                List<DBDLabelValuePair> values = read;
                String sourceText = source;
                Throwable failure = error;
                DBSEntity refTable = table;
                SwingUtilities.invokeLater(() -> {
                    if (loadGeneration == generation) {
                        if (refTable != null) {
                            // Set before the values: a read that fails on the description columns can still be fixed here
                            referencedTable = refTable;
                            descriptionButton.setEnabled(DictionaryColumnsDialog.canEdit(refTable));
                        }
                        show(values, sourceText, failure, more);
                    }
                });
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    private void show(@Nullable List<DBDLabelValuePair> values, @Nullable String source, @Nullable Throwable error, boolean more) {
        if (source != null) {
            sourceLabel.setText(source);
        }
        if (error != null || values == null) {
            if (more) {
                // The list holds the values of this search read so far: it stays, and the next page can be tried again
                setStatus(reason(error, false), true);
                moreButton.setEnabled(true);
                return;
            }
            // A first read or a search: the list is empty, or would show values of another search, so the reason takes its place
            reasonArea.setText(reason(error, true));
            reasonArea.setCaretPosition(0);
            table.clearSelection();
            scroll.setViewportView(reasonArea);
            setStatus(" ", false); //$NON-NLS-1$
            return;
        }
        if (scroll.getViewport().getView() != table) {
            scroll.setViewportView(table);
        }
        if (more) {
            // Only rows added at the end: the table keeps its selection and scroll position (a data change clears the selection)
            int first = pairs.size();
            pairs.addAll(values);
            if (!values.isEmpty()) {
                pairsModel.fireTableRowsInserted(first, pairs.size() - 1);
            }
        } else {
            // A new list (search, description columns): the value picked so far stays picked if the list has it,
            // else the cell's value; with neither the list starts at its top
            int selected = table.getSelectedRow();
            Object picked = selected >= 0 ? pairs.get(selected).getValue() : null;
            pairs.clear();
            pairs.addAll(values);
            pairsModel.fireTableDataChanged();
            if (!selectKey(picked) && !selectKey(current)) {
                table.scrollRectToVisible(new Rectangle(0, 0, 1, 1));
            }
        }
        boolean hasMore = values.size() >= pageSize;
        moreButton.setEnabled(hasMore);
        setStatus(NLS.bind(hasMore ? ValueEditMessages.valueedit_ref_count_more : ValueEditMessages.valueedit_ref_count, pairs.size()), false);
    }

    /**
     * Selects the row of a key value and scrolls to it.
     *
     * @return false if the list does not have the value
     */
    private boolean selectKey(@Nullable Object key) {
        if (key == null) {
            return false;
        }
        for (int i = 0; i < pairs.size(); i++) {
            if (isSameKey(key, pairs.get(i).getValue())) {
                table.changeSelection(i, 0, false, false);
                return true;
            }
        }
        return false;
    }

    /**
     * Why the values could not be read: every cause on its own line, or all on one line for the status line.
     */
    @NotNull
    private static String reason(@Nullable Throwable error, boolean lines) {
        if (error instanceof NoDictionaryException) {
            return ValueEditMessages.valueedit_ref_no_dictionary;
        }
        return NLS.bind(ValueEditMessages.valueedit_ref_error,
            error == null ? "" : lines ? ErrorText.describe(error) : ErrorText.describeLine(error)); //$NON-NLS-1$
    }

    /**
     * The status is cut with "…" when it is wider than the dialog: its tool tip is the whole text.
     */
    private void setStatus(@NotNull String text, boolean error) {
        statusLabel.setText(text);
        statusLabel.setToolTipText(text.isBlank() ? null : text);
        statusLabel.putClientProperty(FlatClientProperties.STYLE,
            error ? "foreground: $Chromite.status.error" : "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Key values of the cell and of the referenced column may come as different number classes (Integer, Long):
     * equal values or equal text.
     */
    private static boolean isSameKey(@NotNull Object cellValue, @Nullable Object keyValue) {
        return Objects.equals(cellValue, keyValue) || (keyValue != null && cellValue.toString().equals(keyValue.toString()));
    }

    private static final class NoDictionaryException extends DBException {
        NoDictionaryException() {
            super("The referenced table can't list its key values"); //$NON-NLS-1$
        }
    }

    /**
     * Resolves the foreign key and reads values in the job thread.
     */
    private final class Reader {
        private final DBRProgressMonitor monitor;
        private final DBSEntityAssociation association;
        private final DBSEntityAttribute referencedColumn;
        private final DBSDictionary dictionary;
        @NotNull
        final String source;
        @NotNull
        final DBSEntity table;

        Reader(@NotNull DBRProgressMonitor monitor) throws DBException {
            this.monitor = monitor;
            DBSEntityAttribute tableColumn = binding.getEntityAttribute();
            DBSEntityReferrer referrer = DBStructUtils.getEnumerableConstraint(monitor, binding);
            if (tableColumn == null || !(referrer instanceof DBSEntityAssociation fk) || fk.getReferencedConstraint() == null
                || !(fk.getReferencedConstraint().getParentObject() instanceof DBSDictionary refDictionary)) {
                throw new NoDictionaryException();
            }
            DBSEntityAttribute refColumn = DBUtils.getReferenceAttribute(monitor, fk, tableColumn, false);
            if (refColumn == null) {
                throw new NoDictionaryException();
            }
            this.association = fk;
            this.referencedColumn = refColumn;
            this.dictionary = refDictionary;
            DBSEntity refTable = fk.getReferencedConstraint().getParentObject();
            this.table = refTable;
            this.source = NLS.bind(ValueEditMessages.valueedit_ref_source, binding.getName(),
                refTable.getName() + "." + refColumn.getName() + " (" + fk.getName() + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }

        @NotNull
        List<DBDLabelValuePair> read(@NotNull String search, int offset) throws Exception {
            try (DBSDictionaryAccessor accessor = dictionary.getDictionaryAccessor(monitor, referencedColumn, getRestColumns(), true, false)) {
                return search.isEmpty()
                    ? accessor.getValues(offset, pageSize)
                    : accessor.getSimilarValues(search, true, true, offset, pageSize);
            }
        }

        /**
         * The other columns of a multi-column foreign key, with the row's values, as conditions on the referenced
         * keys (SWT {@code ReferenceValueEditor}); columns not in the result or NULL in the row are left out.
         */
        @Nullable
        private List<DBDAttributeValue> getRestColumns() throws DBException {
            List<? extends DBSEntityAttributeRef> references = ((DBSEntityReferrer) association).getAttributeReferences(monitor);
            if (references == null || references.size() <= 1) {
                return null;
            }
            List<DBDAttributeValue> rest = new ArrayList<>();
            DBSEntityAttribute tableColumn = binding.getEntityAttribute();
            DBDAttributeBinding[] bindings = model.getAttributes();
            for (DBSEntityAttributeRef reference : references) {
                DBSEntityAttribute attribute = reference.getAttribute();
                if (attribute == null || attribute == tableColumn) {
                    continue;
                }
                for (int i = 0; i < bindings.length; i++) {
                    if (i != column && bindings[i].getEntityAttribute() == attribute && !DBUtils.isNullValue(rowValues[i])) {
                        DBSEntityAttribute referenced = DBUtils.getReferenceAttribute(monitor, association, attribute, false);
                        if (referenced != null) {
                            rest.add(new DBDAttributeValue(referenced, rowValues[i]));
                        }
                        break;
                    }
                }
            }
            return rest.isEmpty() ? null : rest;
        }
    }

    private final class PairsModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return pairs.size();
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? ValueEditMessages.valueedit_ref_col_value : ValueEditMessages.valueedit_ref_col_description;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            DBDLabelValuePair pair = pairs.get(rowIndex);
            String value = DBUtils.isNullValue(pair.getValue()) ? ResultSetGrid.NULL_VALUE.toString()
                : binding.getValueHandler().getValueDisplayString(binding, pair.getValue(), DBDDisplayFormat.UI);
            if (columnIndex == 0) {
                return value;
            }
            // The accessor gives the key itself as the label when the table has no description column
            String label = CommonUtils.notEmpty(pair.getLabel());
            return label.equals(value) ? "" : label; //$NON-NLS-1$
        }
    }
}
