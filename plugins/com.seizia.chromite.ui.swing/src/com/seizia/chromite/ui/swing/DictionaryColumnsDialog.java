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
import com.seizia.chromite.ui.swing.internal.NavigatorMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.struct.DBSDictionary;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.virtual.DBVEntity;
import com.seizia.chromite.model.virtual.DBVUtils;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.StringTokenizer;

/**
 * 테이블의 설명 열(사전) 대화상자(SWT {@code EditDictionaryPage}): 다른 테이블의 외래 키가 이 테이블을 가리킬 때 키 값 옆에 보일 열과 그 순서.
 *
 * 설계:
 * <ul>
 *     <li>저장은 SWT처럼 연결의 가상 모델에 한다: {@link DBVEntity#setDescriptionColumnNames}에 따옴표 친 열 이름을 쉼표로 이어 넣고
 *     {@code DBPDataSourceContainer.persistConfiguration()}으로 연결 설정 파일(data-sources.json의 "virtual-models", 테이블 항목의 "description")에 쓴다. 이름만 남고
 *     DB는 바꾸지 않으므로 SQL·트랜잭션이 없다. 읽는 쪽은 모델이다({@code DBVUtils.getDictionaryDescriptionColumns}: 참조 값 고르기의 사전 접근기,
 *     SQL 자동 완성의 값 제안).</li>
 *     <li>"자동으로"는 설정을 지운다({@code null}). 그러면 모델이 키 열마다 글자 열을 고른다({@link DBVEntity#getDefaultDescriptionColumn}).
 *     대화상자에 보이는 자동 값은 SWT처럼 테이블의 가장 좋은 키({@link DBUtils#getBestTableIdentifier})의 첫 열로 셈한 것이다.
 *     아무 열도 고르지 않은 저장은 받지 않는다: 빈 글자는 모델이 SQL에 그대로 넣어 참조 값 읽기가 실패한다.</li>
 *     <li>설정 글자를 열에 맞추는 것은 모델의 규칙({@link DBVEntity#getDescriptionColumns(Collection, String)}: 쉼표로 나누고 따옴표를 벗겨
 *     대소문자 없이)을 그대로 쓴다. 맞는 열이 없는 이름(나중에 지우거나 이름을 바꾼 열, SWT의 직접 입력 식)은 "없음" 행으로 고른 채 보인다.
 *     고른 채로 두면 그 글자를 그대로 다시 쓰고, 끄면 빠진다. 그래서 대화상자는 그런 설정에서도 열리고 사용자가 고칠 수 있다.</li>
 *     <li>SWT의 직접 입력 식 칸과 열 구분자(전체 설정 {@code resultset.dictionary.columnDivider})는 옮기지 않았다: 식은 사용자가 쓴 SQL을
 *     모델 질의에 넣는 것이고, 구분자는 테이블이 아니라 앱 전체 설정이다. SWT에도 미리 보기는 없었다.</li>
 * </ul>
 * 모든 메서드는 EDT에서 부른다(열 읽기는 진행 대화상자에서).
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성(앱 변경 407, docs/chromite/swing-value-editors.md "설명 열")
 */
final class DictionaryColumnsDialog {

    private static final Log log = Log.getLog(DictionaryColumnsDialog.class);

    private DictionaryColumnsDialog() {
    }

    /**
     * Whether the object is a table (or view) whose key values the model can list with descriptions.
     */
    static boolean canEdit(@Nullable DBSObject object) {
        return object instanceof DBSEntity && object instanceof DBSDictionary && !(object instanceof DBVEntity) && object.isPersisted()
            && object.getDataSource() != null;
    }

    /**
     * Shows the dialog and saves the choice in the connection's virtual model.
     *
     * @return whether the description columns were saved or set back to automatic
     */
    static boolean edit(@NotNull Component parent, @NotNull DBSEntity table) {
        String tableName = DBUtils.getObjectFullName(table, DBPEvaluationContext.UI);
        String title = NLS.bind(DictionaryMessages.dict_title, tableName);
        Snapshot snapshot;
        try {
            snapshot = ProgressDialog.runTask(DictionaryMessages.dict_reading, monitor -> {
                List<DBSEntityAttribute> columns = new ArrayList<>(CommonUtils.safeCollection(table.getAttributes(monitor)));
                List<? extends DBSEntityAttribute> key = DBUtils.getBestTableIdentifier(monitor, table);
                String automatic = key.isEmpty() ? null : DBVEntity.getDefaultDescriptionColumn(monitor, key.getFirst());
                return new Snapshot(columns, automatic);
            });
        } catch (DBInterruptedException e) {
            return false;
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(title, DictionaryMessages.dict_read_failed, e);
            return false;
        }

        DBVEntity existing = DBVUtils.getVirtualEntity(table, false);
        String saved = existing == null ? null : existing.getDescriptionColumnNames();
        RowsModel rows = new RowsModel(snapshot.columns(), saved);
        JTable rowTable = new JTable(rows);
        rowTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        rowTable.setFillsViewportHeight(true);
        rowTable.getTableHeader().setReorderingAllowed(false);
        rowTable.getColumnModel().getColumn(0).setMaxWidth(36);
        rowTable.getColumnModel().getColumn(1).setPreferredWidth(220);
        rowTable.getColumnModel().getColumn(2).setPreferredWidth(160);
        JButton upButton = new JButton(NavigatorMessages.navigator_move_up);
        JButton downButton = new JButton(NavigatorMessages.navigator_move_down);
        Runnable enableMoves = () -> {
            int selected = rowTable.getSelectedRow();
            upButton.setEnabled(selected > 0);
            downButton.setEnabled(selected >= 0 && selected < rows.getRowCount() - 1);
        };
        rowTable.getSelectionModel().addListSelectionListener(e -> enableMoves.run());
        upButton.addActionListener(e -> move(rowTable, rows, -1));
        downButton.addActionListener(e -> move(rowTable, rows, 1));
        enableMoves.run();

        JLabel automaticLabel = new JLabel(snapshot.automatic() == null ? DictionaryMessages.dict_auto_none
            : NLS.bind(DictionaryMessages.dict_auto, displayNames(snapshot.columns(), snapshot.automatic())));
        automaticLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        JScrollPane scroll = new JScrollPane(rowTable);
        scroll.setPreferredSize(new Dimension(440, Math.min(320, 26 * rows.getRowCount() + 32)));
        JPanel moves = new JPanel(new GridLayout(0, 1, 0, 4));
        moves.add(upButton);
        moves.add(downButton);
        JPanel side = new JPanel(new BorderLayout());
        side.add(moves, BorderLayout.NORTH);
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.add(automaticLabel, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(side, BorderLayout.EAST);

        List<String> options = new ArrayList<>(List.of(CoreMessages.common_ok));
        if (saved != null) {
            options.add(DictionaryMessages.dict_use_auto);
        }
        options.add(CoreMessages.common_cancel);
        // Over the picker when it opens this dialog, else over the window of the explorer
        Component owner = parent instanceof Window ? parent : SwingUtilities.getWindowAncestor(parent);
        while (true) {
            // Cancel is the default button: the dialog changes the connection's settings (as the virtual key dialog)
            int answer = JOptionPane.showOptionDialog(owner, panel, title, JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null,
                options.toArray(), options.getLast());
            if (answer < 0 || answer == options.size() - 1) {
                return false;
            }
            String names;
            if (DictionaryMessages.dict_use_auto.equals(options.get(answer))) {
                names = null;
            } else {
                names = rows.getChosenText();
                if (names.isEmpty()) {
                    DBWorkbench.getPlatformUI().showMessageBox(title, DictionaryMessages.dict_choose, true);
                    continue;
                }
            }
            DBVEntity vEntity = DBVUtils.getVirtualEntity(table, names != null);
            if (vEntity == null) {
                // Automatic without a virtual entity: nothing is stored
                return true;
            }
            vEntity.setDescriptionColumnNames(names);
            if (!table.getDataSource().getContainer().persistConfiguration()) {
                log.warn("Can't save the description columns of " + table.getName());
            }
            return true;
        }
    }

    private static void move(@NotNull JTable rowTable, @NotNull RowsModel rows, int delta) {
        int selected = rowTable.getSelectedRow();
        int target = selected + delta;
        if (selected < 0 || target < 0 || target >= rows.getRowCount()) {
            return;
        }
        rows.swap(selected, target);
        rowTable.changeSelection(target, 0, false, false);
    }

    /**
     * The column names of a description setting as the table names them (unknown parts as written).
     */
    @NotNull
    private static String displayNames(@NotNull List<DBSEntityAttribute> columns, @NotNull String setting) {
        List<String> names = new ArrayList<>();
        StringTokenizer st = new StringTokenizer(setting, ","); //$NON-NLS-1$
        while (st.hasMoreTokens()) {
            String token = st.nextToken();
            Collection<DBSEntityAttribute> matched = DBVEntity.getDescriptionColumns(columns, token);
            names.add(matched.isEmpty() ? token : matched.iterator().next().getName());
        }
        return String.join(", ", names); //$NON-NLS-1$
    }

    private record Snapshot(@NotNull List<DBSEntityAttribute> columns, @Nullable String automatic) {
    }

    /**
     * A row: a column of the table, or a part of the saved setting that names no column.
     */
    private static final class Row {
        @NotNull
        final String text;
        @NotNull
        final String name;
        @NotNull
        final String type;
        boolean chosen;

        Row(@NotNull String text, @NotNull String name, @NotNull String type, boolean chosen) {
            this.text = text;
            this.name = name;
            this.type = type;
            this.chosen = chosen;
        }
    }

    /**
     * The saved description columns first (chosen, in their order, unknown names included), then the other columns of
     * the table in table order.
     */
    private static final class RowsModel extends AbstractTableModel {
        private final List<Row> rows = new ArrayList<>();

        RowsModel(@NotNull List<DBSEntityAttribute> columns, @Nullable String saved) {
            List<DBSEntityAttribute> used = new ArrayList<>();
            if (!CommonUtils.isEmpty(saved)) {
                // The model's own split and match (DBVEntity.getDescriptionColumns): the dialog shows what the model reads
                StringTokenizer st = new StringTokenizer(saved, ","); //$NON-NLS-1$
                while (st.hasMoreTokens()) {
                    String token = st.nextToken();
                    Collection<DBSEntityAttribute> matched = DBVEntity.getDescriptionColumns(columns, token);
                    if (matched.isEmpty()) {
                        rows.add(new Row(token, token, DictionaryMessages.dict_missing, true));
                    } else {
                        DBSEntityAttribute column = matched.iterator().next();
                        if (!used.contains(column)) {
                            used.add(column);
                            rows.add(new Row(DBUtils.getQuotedIdentifier(column), column.getName(), column.getFullTypeName(), true));
                        }
                    }
                }
            }
            for (DBSEntityAttribute column : columns) {
                // System columns (PostgreSQL ctid, xmin, …) are attributes too; a saved one still matches above
                if (!used.contains(column) && !DBUtils.isHiddenObject(column) && !DBUtils.isPseudoAttribute(column)) {
                    rows.add(new Row(DBUtils.getQuotedIdentifier(column), column.getName(), column.getFullTypeName(), false));
                }
            }
        }

        /**
         * The chosen rows in order, as the model stores them: quoted column names (unknown parts as written) joined with commas.
         */
        @NotNull
        String getChosenText() {
            List<String> chosen = new ArrayList<>();
            for (Row row : rows) {
                if (row.chosen) {
                    chosen.add(row.text);
                }
            }
            return String.join(",", chosen); //$NON-NLS-1$
        }

        void swap(int first, int second) {
            Row row = rows.get(first);
            rows.set(first, rows.get(second));
            rows.set(second, row);
            fireTableRowsUpdated(Math.min(first, second), Math.max(first, second));
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case 1 -> DictionaryMessages.dict_col_column;
                case 2 -> DictionaryMessages.dict_col_type;
                default -> ""; //$NON-NLS-1$
            };
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return columnIndex == 0;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Row row = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> row.chosen;
                case 1 -> row.name;
                default -> row.type;
            };
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int columnIndex) {
            if (columnIndex == 0) {
                rows.get(rowIndex).chosen = Boolean.TRUE.equals(value);
                fireTableCellUpdated(rowIndex, columnIndex);
            }
        }
    }
}
