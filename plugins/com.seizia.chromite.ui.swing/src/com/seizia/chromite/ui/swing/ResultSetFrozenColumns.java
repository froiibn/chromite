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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import javax.swing.plaf.ComponentUI;
import javax.swing.table.DefaultTableColumnModel;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import java.awt.*;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/**
 * 결과 표의 열 고정(SWT "Pin column", B-R24): 앞쪽 열 몇 개가 표를 옆으로 스크롤해도 왼쪽에 남는다.
 *
 * 설계:
 * <ul>
 *     <li>표는 하나다. 고정 열을 두 번째 표로 떼면 선택·키 이동·편집·복사·값 패널·머리글 선택이 모두 두 표를 맞춰야 한다. 대신 표가 스크롤된 만큼
 *     ({@code getVisibleRect().x}) 옮긴 그래픽으로 고정 열을 한 번 더 그려 덮는다({@link #paintFrozen}). 머리글도 같다.</li>
 *     <li>그림 밖의 좌표는 보이는 자리를 쓴다: 덮은 자리를 누르면 고정 열({@link #toNatural}), 고정 열 칸의 사각형은 덮은 자리({@link #toShown}).
 *     그래서 누르기·편집기 자리·도구 설명·필터 팝업·머리글 크기 바꾸기가 보이는 대로 맞는다. 그리는 동안에는 표 UI가 열 자리로 칸을 그리도록
 *     원래 좌표를 쓴다({@link #naturalDepth}).</li>
 *     <li>고정 열 칸으로 스크롤하는 요청은 가로로 움직이지 않고, 덮인 자리의 다른 열 칸은 고정 열 오른쪽에 오도록 스크롤한다
 *     ({@link #toScrollTarget}). 고정 열 칸의 사각형은 {@link PinnedRect}로 표시해 둔다(사각형만으로는 덮인 칸과 구별되지 않는다).</li>
 *     <li>고정은 앞쪽 열의 수다(Excel의 틀 고정처럼). 머리글을 끌어 옮기면 수는 그대로라 그 자리에 온 열이 고정된다. 숨기기와 다시 보이기는
 *     고정된 열을 그대로 둔다(고정 열을 숨기면 수가 줄고, 고정 열 사이 자리로 다시 보인 열은 함께 고정된다, {@link ColumnModel}).</li>
 *     <li>고정 열이 보이는 폭보다 넓으면 고정하지 않은 것처럼 스크롤한다(덮으면 다른 열이 보일 자리가 없다).</li>
 * </ul>
 * 모든 메서드는 EDT에서 부른다.
 *
 * 변경 이력:
 * - 2026-12-19 최초 작성 (앱 변경 452 P03, docs/chromite/swing-grid-navigation.md "열 고정")
 */
final class ResultSetFrozenColumns {

    /**
     * A cell or header rectangle of a frozen column, where it is shown: a scroll to it needs no sideways move.
     */
    static final class PinnedRect extends Rectangle {
        PinnedRect(@NotNull Rectangle rect) {
            super(rect);
        }
    }

    private int count;
    // Painting runs: the table and header UIs paint the columns where the column model puts them
    private int naturalDepth;
    @Nullable
    private JTable table;
    @Nullable
    private JTableHeader header;

    /**
     * The table's column model (from {@code JTable.createDefaultColumnModel}).
     */
    @NotNull
    TableColumnModel createColumnModel() {
        return new ColumnModel();
    }

    /**
     * The table's header (from {@code JTable.createDefaultTableHeader}).
     */
    @NotNull
    JTableHeader createHeader(@NotNull TableColumnModel columns) {
        Header created = new Header(columns);
        header = created;
        return created;
    }

    /**
     * Binds to the table once it is built and placed in its scroll pane: a sideways scroll repaints the frozen columns
     * at their new place and moves the editor of a frozen cell with them.
     */
    void install(@NotNull JTable grid, @NotNull JScrollPane scrollPane) {
        table = grid;
        // The table puts its header into the scroll pane when it is shown, maybe after columns were frozen
        scrollPane.addPropertyChangeListener("columnHeader", e -> applyScrollMode(scrollPane)); //$NON-NLS-1$
        scrollPane.getViewport().addChangeListener(e -> {
            if (count == 0) {
                return;
            }
            grid.repaint();
            if (header != null) {
                header.repaint();
            }
            Component editor = grid.getEditorComponent();
            if (editor != null && grid.getEditingColumn() >= 0 && grid.getEditingColumn() < count) {
                editor.setBounds(grid.getCellRect(grid.getEditingRow(), grid.getEditingColumn(), false));
            }
        });
    }

    int getCount() {
        return count;
    }

    /**
     * Whether the grid paints while columns are frozen ({@link #paintFrozen}).
     */
    boolean isPainting() {
        return naturalDepth > 0 && count > 0;
    }

    /**
     * Freezes the first {@code columns} columns (0 unfreezes).
     */
    void setCount(int columns) {
        count = table == null ? 0 : Math.clamp(columns, 0, table.getColumnCount());
        countChanged();
    }

    private void countChanged() {
        if (table == null) {
            return;
        }
        if (SwingUtilities.getAncestorOfClass(JScrollPane.class, table) instanceof JScrollPane scrollPane) {
            applyScrollMode(scrollPane);
        }
        table.repaint();
        if (header != null) {
            header.repaint();
        }
    }

    /**
     * A blit of the viewports would move the frozen columns with the others: while columns are frozen, every scroll
     * paints the whole view.
     */
    private void applyScrollMode(@NotNull JScrollPane scrollPane) {
        int mode = count > 0 ? JViewport.SIMPLE_SCROLL_MODE : JViewport.BLIT_SCROLL_MODE;
        scrollPane.getViewport().setScrollMode(mode);
        if (scrollPane.getColumnHeader() != null) {
            scrollPane.getColumnHeader().setScrollMode(mode);
        }
    }

    /**
     * The width the frozen columns cover, or 0 when nothing is frozen or the frozen columns are not narrower than the
     * visible part of the grid.
     */
    int getShownWidth() {
        JTable grid = table;
        if (count == 0 || grid == null || !(grid.getParent() instanceof JViewport viewport)) {
            return 0;
        }
        TableColumnModel columns = grid.getColumnModel();
        int width = 0;
        for (int i = 0; i < Math.min(count, columns.getColumnCount()); i++) {
            width += columns.getColumn(i).getWidth();
        }
        return width < viewport.getExtentSize().width ? width : 0;
    }

    /**
     * How far the frozen columns are shown right of their own place (the sideways scroll), 0 while painting.
     */
    private int getShift(@NotNull JComponent component) {
        return naturalDepth > 0 ? 0 : component.getVisibleRect().x;
    }

    /**
     * A point on the frozen columns where they are shown, moved to where the column model has them.
     */
    @NotNull
    Point toNatural(@NotNull JComponent component, @NotNull Point point) {
        int width = getShownWidth();
        int shift = width == 0 ? 0 : getShift(component);
        if (shift > 0 && point.x >= shift && point.x < shift + width) {
            return new Point(point.x - shift, point.y);
        }
        return point;
    }

    /**
     * The rectangle of a frozen column's cell or header where it is shown.
     */
    @NotNull
    Rectangle toShown(@NotNull JComponent component, int column, @NotNull Rectangle rect) {
        if (naturalDepth > 0 || column < 0 || column >= count || getShownWidth() == 0) {
            return rect;
        }
        PinnedRect shown = new PinnedRect(rect);
        shown.x += getShift(component);
        return shown;
    }

    /**
     * Where to scroll for a rectangle of the grid: a frozen column's cell is shown already sideways, and a cell of
     * another column comes right of the frozen columns instead of under them.
     */
    @NotNull
    Rectangle toScrollTarget(@NotNull JComponent component, @NotNull Rectangle rect) {
        int width = getShownWidth();
        if (width == 0) {
            return rect;
        }
        Rectangle visible = component.getVisibleRect();
        if (rect instanceof PinnedRect) {
            return new Rectangle(visible.x, rect.y, 1, rect.height);
        }
        if (rect.x < visible.x + width) {
            return new Rectangle(Math.max(0, rect.x - width), rect.y, rect.width + width, rect.height);
        }
        return rect;
    }

    /**
     * The part of the visible rectangle the other columns scroll in, for the scroll increments: a sideways step
     * brings the next column to the frozen columns' edge.
     */
    @NotNull
    Rectangle toScrollingArea(@NotNull Rectangle visibleRect, int orientation) {
        int width = orientation == SwingConstants.HORIZONTAL ? getShownWidth() : 0;
        if (width == 0) {
            return visibleRect;
        }
        return new Rectangle(visibleRect.x + width, visibleRect.y, Math.max(1, visibleRect.width - width), visibleRect.height);
    }

    /**
     * Runs a computation of the table in the column model's places (the scroll increments of {@code JTable}).
     */
    int natural(@NotNull IntSupplier computation) {
        naturalDepth++;
        try {
            return computation.getAsInt();
        } finally {
            naturalDepth--;
        }
    }

    /**
     * A rectangle to scroll to whose sideways position must not change (a vertical scroll to a row).
     */
    @NotNull
    static Rectangle pinned(@NotNull Rectangle rect) {
        return new PinnedRect(rect);
    }

    /**
     * {@code target} kept as a frozen column's rectangle when {@code cell} is one.
     */
    @NotNull
    static Rectangle like(@NotNull Rectangle cell, @NotNull Rectangle target) {
        return cell instanceof PinnedRect ? new PinnedRect(target) : target;
    }

    /**
     * Paints the table or header, then its frozen columns again at the left edge of the visible part, and a line at
     * their right edge.
     *
     * @param paintAll the component's own painting
     * @param extras   what the component paints over its cells (the grid's horizontal lines), for the frozen part
     */
    void paintFrozen(@NotNull JComponent component, @NotNull Graphics g, @NotNull Runnable paintAll, @Nullable Consumer<Graphics> extras) {
        naturalDepth++;
        try {
            paintAll.run();
            int width = getShownWidth();
            if (width == 0) {
                return;
            }
            int shift = component.getVisibleRect().x;
            if (shift > 0) {
                Graphics frozen = g.create();
                try {
                    frozen.clipRect(shift, 0, width, component.getHeight());
                    frozen.translate(shift, 0);
                    ComponentUI ui = component instanceof JTable grid ? grid.getUI() : ((JTableHeader) component).getUI();
                    ui.update(frozen, component);
                    if (extras != null) {
                        extras.accept(frozen);
                    }
                } finally {
                    frozen.dispose();
                }
            }
            Color line = UIManager.getColor("Chromite.Table.frozenLineColor"); //$NON-NLS-1$
            if (line != null) {
                g.setColor(line);
                g.fillRect(shift + width - 1, 0, 1, component.getHeight());
            }
        } finally {
            naturalDepth--;
        }
    }

    /**
     * Keeps the frozen columns frozen when columns are hidden or shown again: a hidden frozen column leaves the count,
     * a column shown again between frozen columns joins it. A drag of a header keeps the count, so the frozen places
     * stay.
     */
    private final class ColumnModel extends DefaultTableColumnModel {
        @Override
        public void removeColumn(@Nullable TableColumn column) {
            int index = column == null ? -1 : tableColumns.indexOf(column);
            super.removeColumn(column);
            if (index >= 0 && index < count) {
                count--;
                countChanged();
            }
        }

        @Override
        public void moveColumn(int columnIndex, int newIndex) {
            boolean crosses = count > 0 && (columnIndex < count) != (newIndex < count)
                && (header == null || header.getDraggedColumn() == null);
            super.moveColumn(columnIndex, newIndex);
            if (crosses) {
                count += columnIndex < count ? -1 : 1;
                countChanged();
            }
        }
    }

    private final class Header extends JTableHeader {
        Header(@NotNull TableColumnModel columns) {
            super(columns);
        }

        @Override
        protected void paintComponent(Graphics g) {
            paintFrozen(this, g, () -> super.paintComponent(g), null);
        }

        @Override
        public int columnAtPoint(Point point) {
            return super.columnAtPoint(toNatural(this, point));
        }

        @Override
        public Rectangle getHeaderRect(int column) {
            return toShown(this, column, super.getHeaderRect(column));
        }
    }
}
