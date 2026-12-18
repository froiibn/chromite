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
import com.seizia.chromite.ui.swing.internal.DocumentTabMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.dnd.DragSource;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.IntConsumer;

/**
 * 쿼리 창의 결과 탭 하나를 따로 띄운 창(앱 변경 448, SWT 대조 B-S3, 결정 D31: 쿼리 탭 떼기를 다시 씀).
 *
 * 설계:
 * <ul>
 *     <li>쿼리 창을 별도 창으로 옮기는 것({@link QueryWindowFrame})과 같은 방식이다: 결과를 새로 만들지 않고 결과 탭의 결과 뷰어
 *     ({@link ResultSetViewerPanel}) 객체를 그대로 옮긴다. 그래서 행, 필터, 고침, 읽은 세션이 같은 객체로 남고 연결하거나 문장을 보내지 않는다.
 *     결과 뷰어는 옮긴 뒤에도 쿼리 창의 것이다(오류와 저장 결과는 쿼리 창의 Messages, 다시 읽기는 쿼리 창의 실행 표시, 저장은 쿼리 창의 세션과
 *     그 트랜잭션). 떼기·돌아가기·닫기 규칙은 결과를 가진 {@link QueryResultsView}가 정하고, 이 창은 창만의 일(제목, 아이콘, 크기·자리,
 *     탭 메뉴와 끌기, 창 닫기)을 맡는다.</li>
 *     <li>모양: 결과 탭처럼 아래쪽에 탭 하나의 탭 줄(도구 탭 크기, 고정 결과의 핀 아이콘과 닫기 단추)과 그 결과 뷰어를 카드 하나에 담는다.
 *     탭의 오른쪽 클릭은 이름 바꾸기 │ 닫기 │ 주 창으로 이동이다(별도 쿼리 창의 탭 메뉴와 같은 이름). 닫기 단추와 창 닫기(X)는 메뉴의 닫기와
 *     같다. 그래서 {@code DO_NOTHING_ON_CLOSE}로 직접 처리한다.</li>
 *     <li>탭을 끌어 쿼리 창의 결과 영역에 놓으면 돌아간다(별도 쿼리 창의 탭을 메인 창 탭 줄로 끌어 넣는 것과 같음). 끄는 동안 놓을 자리(결과
 *     영역)는 탭 끌기 선과 같은 색의 테두리로 보인다. 다른 곳에 놓으면 아무 일도 없다.</li>
 *     <li>제목은 결과 탭 제목, 쿼리 창 제목, 제품 이름. 소유 창이 없는 보통 창(작업 표시줄에 따로, 항상 위 아님)이다. 크기는 결과가 쿼리 창에서
 *     차지하던 크기(Grid 탭 영역)이고 그리드 {@link #MIN_GRID_ROWS}행은 보이게 한다. 자리는 놓은 점 또는 쿼리 창에서 계단식이며 화면 안으로
 *     옮긴다({@link QueryWindowFrame#fitToScreen}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-19 최초 작성(앱 변경 448, P44) (docs/chromite/swing-sql-editor-ergonomics.md "결과 탭을 따로 창으로")
 */
final class ResultWindowFrame extends JFrame {

    /**
     * The side that owns the result ({@link QueryResultsView}).
     */
    interface Host {
        /**
         * Rename on the tab menu.
         */
        void renameResult(@NotNull ResultWindowFrame window);

        /**
         * Close on the tab menu, the tab's close button, the window's close: the result closes after the question about its
         * unsaved changes; Cancel keeps the window.
         */
        void closeResult(@NotNull ResultWindowFrame window);

        /**
         * Move to Main Window on the tab menu: the result goes back to its query window.
         */
        void moveResultBack(@NotNull ResultWindowFrame window);

        /**
         * The tab is dragged to a screen point: the query window shows whether the result comes back there.
         */
        void resultTabDragged(@NotNull ResultWindowFrame window, @NotNull Point screen);

        /**
         * The tab was dropped at a screen point: over its query window's results the result goes back there; anywhere
         * else nothing happens.
         */
        void resultTabDropped(@NotNull ResultWindowFrame window, @NotNull Point screen);
    }

    /**
     * Grid rows a new window shows at least, with the result viewer's own lines around them (edit line, column header,
     * a status line of up to two lines), about one grid row high each; as a separate query window's results
     * ({@link QueryWindowFrame}).
     */
    private static final int MIN_GRID_ROWS = 5;
    private static final int RESULT_VIEWER_LINES = 4;
    private static final int CASCADE_STEP = 32;

    private final ResultSetViewerPanel viewer;
    // The result's one tab, at the bottom like the result tabs of a query window
    private final JTabbedPane tabs = new JTabbedPane(JTabbedPane.BOTTOM);

    ResultWindowFrame(@NotNull ResultSetViewerPanel viewer, @NotNull Host host) {
        this.viewer = viewer;
        setIconImages(ChromiteIcons.getWindowIcons());
        // Closing asks the question of closing the result first
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);

        tabs.putClientProperty(FlatClientProperties.STYLE, UiSizes.TOOL_TABS_STYLE);
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSE_CALLBACK, (IntConsumer) index -> host.closeResult(this));
        viewer.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        viewer.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSE_TOOLTIPTEXT, DocumentTabMessages.tab_close);
        tabs.addTab("", UiIcons.get("pin"), viewer); //$NON-NLS-1$ //$NON-NLS-2$
        installTabMouse(host);

        // The card on the canvas with the gap of the main window's cards around it
        JPanel content = new MainFrame.CanvasPanel(new BorderLayout());
        int gap = UIScale.scale(UIManager.getInt("SplitPane.dividerSize")); //$NON-NLS-1$
        content.setBorder(BorderFactory.createEmptyBorder(gap, gap, gap, gap));
        content.add(new IslandPanel(tabs), BorderLayout.CENTER);
        setContentPane(content);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                host.closeResult(ResultWindowFrame.this);
            }
        });
    }

    /**
     * The tab's title and tool tip, and the window's title.
     */
    void setTexts(@NotNull String tabTitle, @Nullable String toolTip, @NotNull String windowTitle) {
        tabs.setTitleAt(0, tabTitle);
        tabs.setToolTipTextAt(0, toolTip);
        setTitle(windowTitle);
    }

    /**
     * The tab's right click menu and its dragging: a left press on the tab, not on its close button, moved past the
     * platform's drag threshold, as a separate query window's tab ({@link QueryWindowPane}). While it is dragged the query
     * window shows whether the result comes back there; the release decides there.
     */
    private void installTabMouse(@NotNull Host host) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem renameItem = new JMenuItem(DocumentTabMessages.tab_rename);
        renameItem.addActionListener(e -> host.renameResult(this));
        JMenuItem closeItem = new JMenuItem(DocumentTabMessages.tab_close);
        closeItem.addActionListener(e -> host.closeResult(this));
        JMenuItem backItem = new JMenuItem(DocumentTabMessages.tab_move_to_main);
        backItem.addActionListener(e -> host.moveResultBack(this));
        menu.add(renameItem);
        menu.addSeparator();
        menu.add(closeItem);
        menu.addSeparator();
        menu.add(backItem);

        MouseAdapter listener = new MouseAdapter() {
            @Nullable
            private Point pressedPoint;
            private boolean dragging;

            @Override
            public void mousePressed(MouseEvent e) {
                pressedPoint = null;
                dragging = false;
                if (e.isPopupTrigger()) {
                    showMenu(e);
                    return;
                }
                int index = tabs.indexAtLocation(e.getX(), e.getY());
                boolean onClose = tabs.getUI() instanceof ChromiteTabbedPaneUI ui && ui.isCloseButtonAt(index, e.getPoint());
                if (SwingUtilities.isLeftMouseButton(e) && index >= 0 && !onClose) {
                    pressedPoint = e.getPoint();
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (pressedPoint == null) {
                    return;
                }
                if (!dragging) {
                    if (pressedPoint.distance(e.getPoint()) < DragSource.getDragThreshold()) {
                        return;
                    }
                    dragging = true;
                }
                host.resultTabDragged(ResultWindowFrame.this, e.getLocationOnScreen());
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showMenu(e);
                }
                if (!SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                boolean dropped = dragging;
                pressedPoint = null;
                dragging = false;
                if (dropped) {
                    host.resultTabDropped(ResultWindowFrame.this, e.getLocationOnScreen());
                }
            }

            private void showMenu(@NotNull MouseEvent e) {
                if (tabs.indexAtLocation(e.getX(), e.getY()) >= 0) {
                    menu.show(tabs, e.getX(), e.getY());
                }
            }
        };
        tabs.addMouseListener(listener);
        tabs.addMouseMotionListener(listener);
    }

    /**
     * Sizes and places a new window: the result keeps the size it had in its query window (the Grid tab's area), at least
     * {@link #MIN_GRID_ROWS} grid rows high; at the point where the tab was dropped, or cascaded from the query window's
     * window; moved into a screen ({@link QueryWindowFrame#fitToScreen}).
     *
     * @param drop  screen point where the tab was dropped, or null
     * @param from  the window of the query window, or null
     * @param index how many results of the query window are in windows of their own already (the cascade step)
     * @param size  the Grid tab's area in the query window, or null if it is not shown
     */
    void place(@Nullable Point drop, @Nullable Window from, int index, @Nullable Dimension size) {
        int rowHeight = UIScale.scale(UIManager.getInt("Table.rowHeight")); //$NON-NLS-1$
        int minHeight = UiSizes.get(UiSizes.TOOL_TAB_HEIGHT) + (RESULT_VIEWER_LINES + MIN_GRID_ROWS) * rowHeight;
        Dimension preferred = tabs.getPreferredSize();
        int width = size != null ? size.width : preferred.width;
        int height = Math.max(size != null ? size.height : preferred.height, minHeight);
        // Only for this size; later the user's resizing decides
        tabs.setPreferredSize(new Dimension(width, height));
        pack();
        tabs.setPreferredSize(null);
        Point location;
        if (drop != null) {
            // The pointer stays over the window's title bar, near its left end (as a separate query window)
            location = new Point(drop.x - UIScale.scale(48), drop.y - UIScale.scale(12));
        } else if (from != null) {
            int step = UIScale.scale(CASCADE_STEP) * (index + 1);
            location = new Point(from.getX() + step, from.getY() + step);
        } else {
            location = new Point();
        }
        setBounds(QueryWindowFrame.fitToScreen(new Rectangle(location, getSize()), from != null ? from.getGraphicsConfiguration() : null));
    }

    /**
     * Lets the result viewer go, before it goes back to its query window's tabs.
     */
    void release() {
        tabs.remove(viewer);
    }
}
