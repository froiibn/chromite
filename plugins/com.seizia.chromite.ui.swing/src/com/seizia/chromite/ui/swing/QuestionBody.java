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
import org.fife.ui.rtextarea.RTextArea;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.List;

/**
 * The parts of a dialog that asks before a statement runs, one under the other: which part gives way when the height is
 * short and which one takes the height that is left.
 *
 * 설계:
 * <ul>
 *     <li>사용자는 보이는 SQL을 승인한다. 그래서 높이가 모자라면 스크롤할 수 있는 다른 부분(행 표, 인수 표)이 먼저 최소 높이까지 줄고 SQL은 마지막에
 *     준다. {@link BorderLayout}은 가운데 하나만, {@link BoxLayout}은 모두를 같은 비율로 줄여 이 차례를 정할 수 없다. 바뀔 행 10개가 보이면
 *     SQL이 반 줄만 남았다.</li>
 *     <li>줄지 않는 부분(사실, 질문 문구)은 늘 선호 높이다.</li>
 *     <li>최소 높이도 들어가지 않으면(200% 배율의 작은 화면, 사용자가 줄인 창) 전체가 스크롤된다. 단추는 이 패널 밖에 두어 늘 보인다. 스크롤 상자는 보기의
 *     선호 높이로 스크롤을 정하므로 {@link #getPreferredSize}가 최소 높이이고, 창이 처음에 원하는 높이는
 *     {@link #getPreferredScrollableViewportSize}다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 808, docs/chromite/swing-sql-exec-safety.md "확인 대화상자의 크기")
 */
final class QuestionBody extends JPanel implements Scrollable {

    private static final int MAX_SQL_LINES = 12;
    private static final int USUAL_SQL_LINES = 3;
    // SQL that is longer keeps at least these lines
    private static final int KEPT_SQL_LINES = 5;

    private final int gap;
    @Nullable
    private JComponent growing;
    private List<JComponent> yielding = List.of();

    QuestionBody(int gap) {
        this.gap = gap;
        setLayout(new Column());
    }

    /**
     * @param growing  takes the height that is left, or null
     * @param yielding the parts that give way down to their minimum height, the first one first
     */
    void setPriorities(@Nullable JComponent growing, @NotNull List<JComponent> yielding) {
        this.growing = growing;
        this.yielding = List.copyOf(yielding);
    }

    /**
     * The body in a scroll pane that scrolls only when the minimum height does not fit.
     */
    @NotNull
    JScrollPane createScrollPane() {
        JScrollPane scrollPane = new JScrollPane(
            this, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        return scrollPane;
    }

    /**
     * Sets the sizes of a SQL text: a few lines when it is short, its lines up to a limit when it is long. A line wider than
     * the limit scrolls.
     */
    static void setSqlSize(@NotNull RTextScrollPane scrollPane, int maxWidth) {
        RTextArea textArea = scrollPane.getTextArea();
        int lines = textArea.getLineCount();
        int rows = Math.clamp(lines, USUAL_SQL_LINES, MAX_SQL_LINES);
        textArea.setRows(rows);
        Dimension size = scrollPane.getPreferredSize();
        int scrollBar = scrollPane.getHorizontalScrollBar().getPreferredSize().height;
        if (size.width > maxWidth) {
            size = new Dimension(maxWidth, size.height + scrollBar);
        }
        int kept = size.height - (rows - Math.min(lines, KEPT_SQL_LINES)) * textArea.getLineHeight();
        if (size.width < maxWidth) {
            // A narrower window brings the scroll bar
            kept = Math.min(kept + scrollBar, size.height);
        }
        scrollPane.setPreferredSize(size);
        scrollPane.setMinimumSize(new Dimension(0, kept));
    }

    /**
     * Opens a dialog's window at a size, over its owner, within the usable area of the owner's screen.
     */
    static void setBounds(@NotNull Window window, @NotNull Dimension size) {
        Window owner = window.getOwner();
        GraphicsConfiguration screen = (owner == null ? window : owner).getGraphicsConfiguration();
        Rectangle onScreen = new Rectangle(screen.getBounds().getLocation(), size);
        window.setSize(QueryWindowFrame.fitToScreen(onScreen, screen).getSize());
        window.setLocationRelativeTo(owner);
        window.setBounds(QueryWindowFrame.fitToScreen(window.getBounds(), screen));
    }

    @Override
    public Dimension getPreferredSize() {
        return getMinimumSize();
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getLayout().preferredLayoutSize(this);
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
        return UIScale.scale(24);
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
        return Math.max(visibleRect.height - UIScale.scale(24), UIScale.scale(24));
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() instanceof JViewport viewport && viewport.getHeight() > getMinimumSize().height;
    }

    private final class Column implements LayoutManager {

        @Override
        public void addLayoutComponent(String name, Component component) {
            // The order of the components is all there is
        }

        @Override
        public void removeLayoutComponent(Component component) {
            // Nothing is kept
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            return getSize(false);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return getSize(true);
        }

        @NotNull
        private Dimension getSize(boolean minimum) {
            int width = 0;
            int height = gap * Math.max(0, getComponentCount() - 1);
            for (Component part : getComponents()) {
                width = Math.max(width, part.getPreferredSize().width);
                height += minimum ? getMinimumHeight(part) : part.getPreferredSize().height;
            }
            return new Dimension(width, height);
        }

        private int getMinimumHeight(@NotNull Component part) {
            int height = part.getPreferredSize().height;
            return part instanceof JComponent component && yielding.contains(component)
                ? Math.min(component.getMinimumSize().height, height) : height;
        }

        @Override
        public void layoutContainer(Container parent) {
            // Negative while the parts do not fit
            int left = getHeight() - getSize(false).height;
            int[] change = new int[getComponentCount()];
            for (JComponent part : yielding) {
                if (left < 0) {
                    int given = Math.min(-left, part.getPreferredSize().height - getMinimumHeight(part));
                    change[getComponentZOrder(part)] = -given;
                    left += given;
                }
            }
            if (left > 0 && growing != null) {
                change[getComponentZOrder(growing)] += left;
            }
            int y = 0;
            for (int i = 0; i < getComponentCount(); i++) {
                Component part = getComponent(i);
                int height = part.getPreferredSize().height + change[i];
                part.setBounds(0, y, getWidth(), height);
                y += height + gap;
            }
        }
    }
}
