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

import javax.swing.*;
import java.awt.*;

/**
 * A left-aligned {@link FlowLayout} for a row of a form (Find Objects, Find Data) or a tool bar (Performance) whose size counts the lines the row wraps
 * into at its width.
 *
 * 설계: {@link FlowLayout}은 컨테이너 폭에 들어가지 않는 구성 요소를 다음 줄로 넘기지만, 크기는 늘 한 줄의 높이로 알린다. 그래서
 * {@link GridBagLayout} 폼의 줄은 한 줄 높이만 받고 넘긴 구성 요소(좁은 Find Objects 탭의 찾기 단추, 종류 체크 상자)는 줄 아래로 잘려
 * 보이지도 누를 수도 없었다. 이 배치는 지금 폭에서 넘긴 줄까지 센 높이를 알린다.
 * 폭은 폼이 줄을 배치한 뒤에야 알므로, 배치한 폭이 높이를 잰 폭과 다르면 그 폭으로 다시 재도록 한 번 더 배치를 요청한다
 * ({@link #layoutContainer}): 줄의 폭은 폼의 칸 폭으로 정해지고 높이와 상관없으므로 두 번째 배치에서 멈춘다.
 * 폼이 좁아 {@link GridBagLayout}이 최소 크기로 배치할 때도 같은 높이여야 하므로 최소 크기도 넘긴 줄의 높이다.
 * 배치 하나는 컨테이너 하나에만 쓴다(잰 폭을 기억한다).
 *
 * 변경 이력:
 * - 2026-12-19 최초 작성: Find Objects·Find Data 폼 줄 (결함 494, docs/chromite/swing-admin-tools.md "Find Objects")
 * - 2026-12-27 Performance 탭의 도구 막대에도 씀 (작업 898, docs/chromite/performance-report.md)
 */
final class WrapFlowLayout extends FlowLayout {

    /** The width the last size was measured at; -1 before the first measure. */
    private int measuredWidth = -1;

    WrapFlowLayout(int hgap) {
        super(LEFT, hgap, 0);
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        Dimension size = super.preferredLayoutSize(target);
        size.height = measureHeight(target, size.height);
        return size;
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        Dimension size = super.minimumLayoutSize(target);
        size.height = measureHeight(target, size.height);
        return size;
    }

    @Override
    public void layoutContainer(Container target) {
        super.layoutContainer(target);
        if (target.getWidth() != measuredWidth && target instanceof JComponent component) {
            // The form gave this row a width its height was not measured at: measure and lay out again
            SwingUtilities.invokeLater(component::revalidate);
        }
    }

    /**
     * The height of the lines at the container's width, placed as {@link FlowLayout#layoutContainer} places them; the one-line
     * height while the container has no width yet.
     */
    private int measureHeight(Container target, int oneLineHeight) {
        synchronized (target.getTreeLock()) {
            int width = target.getWidth();
            measuredWidth = width;
            if (width <= 0) {
                return oneLineHeight;
            }
            Insets insets = target.getInsets();
            int maxWidth = width - (insets.left + insets.right + getHgap() * 2);
            int x = 0;
            int lineHeight = 0;
            int height = 0;
            for (Component component : target.getComponents()) {
                if (!component.isVisible()) {
                    continue;
                }
                Dimension d = component.getPreferredSize();
                if (x == 0 || x + d.width <= maxWidth) {
                    if (x > 0) {
                        x += getHgap();
                    }
                    x += d.width;
                    lineHeight = Math.max(lineHeight, d.height);
                } else {
                    height += lineHeight + getVgap();
                    x = d.width;
                    lineHeight = d.height;
                }
            }
            return height + lineHeight + insets.top + insets.bottom + getVgap() * 2;
        }
    }
}
