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

import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.connection.ConnectionUrlMask;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Check list of the registered groups and servers.
 *
 * 설계: 연결 내보내기와 연결 테스트가 같은 목록에서 서버를 고르므로 한 표로 둔다. Registered Servers와 같은 순서(그룹 다음 서버, 이름의
 * 자연 정렬, {@link RegisteredServerCommands})로 들여 써서 보인다. 그룹을 체크하면 그 아래 모든 그룹과 서버가 함께 체크된다. 연결 테스트는
 * 서버마다 결과를 보일 열을 하나 더한다.
 *
 * 변경 이력:
 * - 2026-12-29 {@link ConnectionExportDialog}에서 나눔: 연결 테스트({@link ConnectionTestDialog})가 같은 목록을 쓴다
 *   (작업 1164, docs/chromite/connection-transfer.md "연결 테스트")
 */
final class ServerCheckList extends JTable {

    private static final int COLUMN_CHECK = 0;
    private static final int COLUMN_NAME = 1;
    private static final int COLUMN_HOST = 2;

    /**
     * A group or server row of the list.
     */
    private static final class Row {
        @NotNull
        final Object item;
        final int depth;
        boolean checked;

        Row(@NotNull Object item, int depth) {
            this.item = item;
            this.depth = depth;
        }
    }

    /**
     * One more column with a text for each server.
     */
    record ResultColumn(@NotNull String title, @NotNull Function<DBPDataSourceContainer, String> text) {
    }

    private final List<Row> rows = new ArrayList<>();
    private final boolean policyServers;
    @Nullable
    private final ResultColumn resultColumn;

    /**
     * @param policyServers whether the connections of the company policy are listed
     */
    ServerCheckList(@NotNull DBPDataSourceRegistry registry, boolean policyServers, @Nullable ResultColumn resultColumn) {
        this.policyServers = policyServers;
        this.resultColumn = resultColumn;
        addRows(registry, null, 0);
        setModel(new RowsModel());
        setFillsViewportHeight(true);
        setShowGrid(false);
        setRowHeight(Math.max(getRowHeight(), UIScale.scale(22)));
        getColumnModel().getColumn(COLUMN_CHECK).setMaxWidth(UIScale.scale(32));
        getColumnModel().getColumn(COLUMN_NAME).setPreferredWidth(UIScale.scale(300));
        getColumnModel().getColumn(COLUMN_HOST).setPreferredWidth(UIScale.scale(200));
        getColumnModel().getColumn(COLUMN_NAME).setCellRenderer(new NameRenderer());
        if (resultColumn != null) {
            getColumnModel().getColumn(COLUMN_HOST + 1).setPreferredWidth(UIScale.scale(330));
        }
    }

    @NotNull
    List<DBPDataSourceContainer> getConnections() {
        List<DBPDataSourceContainer> result = new ArrayList<>();
        for (Row row : rows) {
            if (row.checked && row.item instanceof DBPDataSourceContainer container) {
                result.add(container);
            }
        }
        return result;
    }

    @NotNull
    List<DBPDataSourceFolder> getFolders() {
        List<DBPDataSourceFolder> result = new ArrayList<>();
        for (Row row : rows) {
            if (row.checked && row.item instanceof DBPDataSourceFolder folder) {
                result.add(folder);
            }
        }
        return result;
    }

    private void addRows(@NotNull DBPDataSourceRegistry registry, @Nullable DBPDataSourceFolder parent, int depth) {
        for (DBPDataSourceFolder group : RegisteredServerCommands.getGroups(registry, parent)) {
            Row row = new Row(group, depth);
            rows.add(row);
            addRows(registry, group, depth + 1);
            // A group only connections of the company policy are in is not the user's
            if (rows.getLast() == row && registry.getTemporaryFolders().contains(group)) {
                rows.removeLast();
            }
        }
        for (DBPDataSourceContainer server : RegisteredServerCommands.getServers(registry, parent)) {
            if (policyServers || !DBPCompanyPolicy.isPolicyConnection(server)) {
                rows.add(new Row(server, depth));
            }
        }
    }

    /**
     * Checks a server or group alone; null checks everything.
     */
    void preselect(@Nullable Object preselect) {
        if (preselect == null) {
            setAllChecked(true);
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).item == preselect) {
                setChecked(i, true);
            }
        }
    }

    void setAllChecked(boolean checked) {
        for (Row row : rows) {
            row.checked = checked;
        }
        repaintRows();
    }

    /**
     * Checks a row; a group row checks (or unchecks) everything below it.
     */
    private void setChecked(int index, boolean checked) {
        Row row = rows.get(index);
        row.checked = checked;
        if (row.item instanceof DBPDataSourceFolder) {
            for (int i = index + 1; i < rows.size() && rows.get(i).depth > row.depth; i++) {
                rows.get(i).checked = checked;
            }
        }
        repaintRows();
    }

    /**
     * Shows the changed values; the selection stays.
     */
    void repaintRows() {
        if (!rows.isEmpty()) {
            ((AbstractTableModel) getModel()).fireTableRowsUpdated(0, rows.size() - 1);
        }
    }

    /**
     * Scrolls to the first checked row.
     */
    void showFirstChecked() {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).checked) {
                Rectangle cell = getCellRect(i, 0, true);
                // To the top of the view, so that the servers of a checked group are seen
                cell.height = getVisibleRect().height;
                scrollRectToVisible(cell);
                return;
            }
        }
    }

    /**
     * The whole text of the result: a driver's message is longer than the column.
     */
    @Nullable
    @Override
    public String getToolTipText(@NotNull MouseEvent event) {
        int row = rowAtPoint(event.getPoint());
        int column = columnAtPoint(event.getPoint());
        if (row >= 0 && column >= 0 && convertColumnIndexToModel(column) > COLUMN_HOST) {
            String text = CommonUtils.toString(getValueAt(row, column));
            // Lines that fit on the screen, broken at spaces where there are any
            return CommonUtils.nullIfEmpty(text.replaceAll("(.{1,100})(?:\\s+|$)|(.{100})", "$1$2\n").strip()); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return super.getToolTipText(event);
    }

    private final class RowsModel extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return resultColumn == null ? 3 : 4;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case COLUMN_CHECK -> ""; //$NON-NLS-1$
                case COLUMN_NAME -> ConnectionTransferMessages.transfer_export_column_name;
                case COLUMN_HOST -> ConnectionTransferMessages.transfer_export_column_host;
                default -> resultColumn == null ? "" : resultColumn.title(); //$NON-NLS-1$
            };
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == COLUMN_CHECK ? Boolean.class : Object.class;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == COLUMN_CHECK && ServerCheckList.this.isEnabled();
        }

        @Override
        public Object getValueAt(int rowIndex, int column) {
            Row row = rows.get(rowIndex);
            return switch (column) {
                case COLUMN_CHECK -> row.checked;
                case COLUMN_NAME -> row;
                case COLUMN_HOST -> row.item instanceof DBPDataSourceContainer container ? getHost(container) : ""; //$NON-NLS-1$
                default -> row.item instanceof DBPDataSourceContainer container && resultColumn != null
                    ? resultColumn.text().apply(container) : ""; //$NON-NLS-1$
            };
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int column) {
            if (column == COLUMN_CHECK) {
                setChecked(rowIndex, Boolean.TRUE.equals(value));
            }
        }
    }

    @NotNull
    private static String getHost(@NotNull DBPDataSourceContainer container) {
        String address = QueryStatusLine.describeAddress(container);
        return address != null ? address
            : ConnectionUrlMask.mask(CommonUtils.notEmpty(container.getConnectionConfiguration().getUrl()));
    }

    /**
     * Name with the group or server icon, indented by depth.
     */
    private static final class NameRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, "", isSelected, hasFocus, row, column); //$NON-NLS-1$
            if (value instanceof Row item) {
                if (item.item instanceof DBPDataSourceFolder folder) {
                    setText(folder.getName());
                    setIcon(UiIcons.get("folder")); //$NON-NLS-1$
                } else if (item.item instanceof DBPDataSourceContainer container) {
                    setText(container.getName());
                    setIcon(NodeIcons.getDataSourceIcon(container));
                }
                setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(4 + 16 * item.depth), 0, 0));
            }
            return this;
        }
    }
}
