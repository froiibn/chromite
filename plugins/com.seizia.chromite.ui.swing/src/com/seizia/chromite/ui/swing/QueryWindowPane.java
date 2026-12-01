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
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.dnd.DragSource;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 탭에서 옮겨 온 쿼리 창 하나를 담는 칸: 별도 창({@link QueryWindowFrame})의 내용이자 메인 창 문서 영역의 오른쪽 칸(우측 표시, 앱 변경 #200).
 *
 * 설계:
 * <ul>
 *     <li>별도 창이 갖던 내용을 그대로 꺼낸 것이다. 그래서 별도 창과 오른쪽 칸이 같은 코드로 같은 것을 보인다: 가운데 편집기 카드와 그 아래 결과
 *     카드(분할선), 아래 상태 표시줄(연결 색 띠). 별도 창만 위에 SQL Editor 도구 막대({@link SqlEditorToolBar}, Query 메뉴 동작의 이 칸만의 사본이라
 *     켜짐·선택·도구 설명과 DB 콤보는 이 칸 편집기의 것이고, 누르면 이 칸의 쿼리 창에 적용된다)를 둔다. 메인 창 안의 오른쪽 칸에는 도구 막대가 없고
 *     메인 창의 도구 막대가 초점이 있는 쪽에 적용된다(앱 변경 #208). 창만의 일(제목, 크기·자리, 단축키 다시 걸기, 창 닫기)은
 *     {@link QueryWindowFrame}에 남는다. 메인 창 안의 오른쪽 칸은 메뉴 막대와 단축키를 메인 창 것으로 쓴다.</li>
 *     <li>새 쿼리 창을 만들지 않고 탭에 있던 {@link SqlEditorPanel} 객체를 그대로 담는다. 편집기, 그 결과 탭 줄({@link QueryResultsView}),
 *     상태 칸({@link QueryStatusLine}), DB 콤보는 쿼리 창마다의 컴포넌트라 메인 창이 선택한 탭의 것을 끼워 보이던 것을 이 칸이 늘 끼워 둔다
 *     (DB 콤보는 도구 막대가 있는 별도 창만; 오른쪽 칸의 것은 그 칸이 일하는 쪽일 때 메인 도구 막대에 들어간다).
 *     그래서 옮겨도 세션, 실행 중인 쿼리, 결과, 트랜잭션, 고침 상태가 같은 객체로 남고 다시 연결하거나 문장을 보내지 않는다.</li>
 *     <li>편집기 카드는 메인 창의 문서 카드처럼 위에 탭 줄을 두고 그 탭 하나가 이 칸의 쿼리 창이다(앱 변경 #178). 탭 줄은 메인 창과 같은
 *     {@link MainFrame.EditorTabbedPane}({@code MainFrame#createDocumentTabs})이라 탭이 메인 창에서와 같게 그려지고, 제목·아이콘·도구 설명은
 *     {@link #updateTab}이 맞춘다. 탭을 메인 창의 탭 줄로 끌어 놓으면 그 자리로 돌아가고({@link Host#queryTabDropped}), 오른쪽 클릭은 메인 창의
 *     탭 메뉴({@link Host#showQueryTabMenu})다. 닫기 단추와 가운데 단추는 탭 닫기와 같은 경로({@link Host#closeQueryWindow})다.</li>
 *     <li>결과 카드의 높이는 담는 쪽이 정한다({@link #setResultsHeight}): 별도 창은 쿼리 창이 메인 창에서 차지하던 결과 크기, 오른쪽 칸은 왼쪽
 *     Results 카드와 같은 크기(나누는 동안 왼쪽도 아래에 같은 높이의 상태 표시줄이 있어 두 칸의 그리드 행이 나란히 온다, 앱 변경 #203).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-01 최초 작성: {@link QueryWindowFrame}의 내용(도구 막대, 탭 줄, 편집기·결과 카드, 상태 표시줄, 탭 끌기)을 꺼내 별도 창과 메인 창의
 *   오른쪽 칸이 함께 씀(앱 변경 #200, docs/chromite/swing-frontend.md "쿼리 창을 오른쪽에 나란히")
 * - 2026-12-01 오른쪽 칸의 결과 높이가 왼쪽 Results 카드와 같음: 나누는 동안 왼쪽 쿼리 창의 상태 칸이 왼쪽 아래 상태 표시줄로 가서 두 칸 모두 아래에
 *   상태 표시줄이 있음. 상태 표시줄만큼 낮추던 {@code getStatusBarHeight} 삭제(앱 변경 #203, 같은 문서 같은 절)
 * - 2026-12-02 도구 막대는 별도 창만({@code toolBar}가 null일 수 있음): 메인 창 안의 오른쪽 칸은 메인 창의 도구 막대를 쓴다(앱 변경 #208, 같은 문서 같은 절)
 */
final class QueryWindowPane extends JPanel {

    /**
     * The main window side.
     */
    interface Host {
        /**
         * Closes the query window through the questions of closing its tab; its pane goes away when it closes.
         *
         * @return false if the user canceled
         */
        boolean closeQueryWindow(@NotNull SqlEditorPanel editor);

        /**
         * The pane's tab is dragged to a screen point: the main window shows where it would land there.
         */
        void queryTabDragged(@NotNull SqlEditorPanel editor, @NotNull Point screen);

        /**
         * The pane's tab was dropped at a screen point: over the main window's tab strip the query window goes back
         * there, at that place; anywhere else nothing happens.
         */
        void queryTabDropped(@NotNull SqlEditorPanel editor, @NotNull Point screen);

        /**
         * Shows the tab menu of the pane's tab.
         */
        void showQueryTabMenu(@NotNull SqlEditorPanel editor, @NotNull Component invoker, int x, int y);
    }

    /**
     * Share of a change of the pane's height that goes to the editor above the results (resize weight).
     */
    private static final double EDITOR_SHARE = 0.6;

    private final SqlEditorPanel editor;
    @Nullable
    private final SqlEditorToolBar toolBar;
    // The tab strip with the query window's one tab, the main window's kind of document tabs
    private final MainFrame.EditorTabbedPane tabs;
    private final JPanel resultsCard;
    private final JSplitPane split;
    private final MainFrame.StatusBar statusBar;

    /**
     * @param toolBar  a SQL Editor tool bar of its own, with its own copies of the main window's Query actions: a window of
     *                 its own; none in the main window, whose tool bar serves the part worked in (app change #208)
     * @param sideGaps the canvas gap at the left and right of the cards: a window of its own; the main window's split
     *                 already has it between the documents and this pane
     */
    QueryWindowPane(@NotNull SqlEditorPanel editor, @Nullable SqlEditorToolBar toolBar, @NotNull Host host, boolean sideGaps) {
        super(new BorderLayout());
        // On the canvas of what holds it (the separate window's content, the main window's split). Not a
        // MainFrame.CanvasPanel itself: MainFrame implements this pane's Host, and a nested class of it as the superclass
        // would make the type hierarchy cyclic
        setOpaque(false);
        this.editor = editor;
        this.toolBar = toolBar;

        if (toolBar != null) {
            toolBar.setActiveEditor(editor);
        }
        // The close button and a middle click close the query window as closing its tab does
        tabs = MainFrame.createDocumentTabs(() -> { }, index -> host.closeQueryWindow(editor));
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        editor.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_CLOSABLE, true);
        tabs.addTab(editor.getTitle(), editor.getTabIcon(), editor);
        installTabDrag(host);

        JPanel editorCard = new IslandPanel(tabs);
        resultsCard = new IslandPanel(editor.getResultsView().getComponent());
        split = new MainFrame.LineSplitPane(JSplitPane.VERTICAL_SPLIT);
        split.setContinuousLayout(true);
        split.setResizeWeight(EDITOR_SHARE);
        split.setTopComponent(editorCard);
        split.setBottomComponent(resultsCard);
        if (sideGaps) {
            // The canvas gap at the sides, as around the main window's cards (the divider size)
            int gap = UIScale.scale(UIManager.getInt("SplitPane.dividerSize")); //$NON-NLS-1$
            split.setBorder(BorderFactory.createEmptyBorder(0, gap, 0, gap));
        } else {
            split.setBorder(BorderFactory.createEmptyBorder());
        }

        statusBar = new MainFrame.StatusBar(""); //$NON-NLS-1$
        statusBar.setLine(editor.getStatusLine());

        if (toolBar != null) {
            add(toolBar.getComponent(), BorderLayout.NORTH);
        }
        add(split, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);
        updateTab();
    }

    /**
     * The tab's right click menu (the main window's tab menu, {@link Host#showQueryTabMenu}) and its dragging: a left
     * press on the tab, not on its close button, moved past the platform's drag threshold, as on the main window's strip
     * ({@link DocumentTabDrag}). While it is dragged the main window shows where it lands; the release decides there.
     */
    private void installTabDrag(@NotNull Host host) {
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
                if (SwingUtilities.isLeftMouseButton(e) && index >= 0 && !tabs.isCloseButtonAt(index, e.getPoint())) {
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
                host.queryTabDragged(editor, e.getLocationOnScreen());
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
                    host.queryTabDropped(editor, e.getLocationOnScreen());
                }
            }

            private void showMenu(@NotNull MouseEvent e) {
                if (tabs.indexAtLocation(e.getX(), e.getY()) >= 0) {
                    host.showQueryTabMenu(editor, tabs, e.getX(), e.getY());
                }
            }
        };
        tabs.addMouseListener(listener);
        tabs.addMouseMotionListener(listener);
    }

    @NotNull
    SqlEditorPanel getEditor() {
        return editor;
    }

    /**
     * The pane's own SQL Editor tool bar, or null in the main window.
     */
    @Nullable
    SqlEditorToolBar getToolBar() {
        return toolBar;
    }

    /**
     * The results card, which a separate window sizes before it is packed ({@code QueryWindowFrame#place}).
     */
    @NotNull
    JPanel getResultsCard() {
        return resultsCard;
    }

    int getDividerSize() {
        return split.getDividerSize();
    }

    /**
     * Moves the divider so that the results card's content is this high; the editor gets the rest. Call once the pane
     * is laid out.
     */
    void setResultsHeight(int height) {
        Insets insets = resultsCard.getInsets();
        split.setDividerLocation(Math.max(0, split.getHeight() - split.getDividerSize() - height - insets.top - insets.bottom));
    }

    /**
     * The tab's title, tool tip and icon, as the main window sets a tab ({@code MainFrame#titleChanged}).
     */
    void updateTab() {
        int index = tabs.indexOfComponent(editor);
        if (index >= 0) {
            tabs.setTitleAt(index, editor.getTitle());
            tabs.setToolTipTextAt(index, editor.getToolTip());
            tabs.setIconAt(index, editor.getTabIcon());
        }
    }

    /**
     * Lets the query window's components go, before they go back to the main window's tabs or into another holder, or
     * the window closes: the picker leaves the tool bar, the status cells the status bar, the editor its tab and the
     * results their card.
     */
    void release() {
        if (toolBar != null) {
            toolBar.setActiveEditor(null);
        }
        statusBar.setLine(null);
        tabs.remove(editor);
        resultsCard.remove(editor.getResultsView().getComponent());
    }
}
