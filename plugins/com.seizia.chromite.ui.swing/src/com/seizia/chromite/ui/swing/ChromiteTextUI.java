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

import com.formdev.flatlaf.ui.FlatButtonUI;
import com.formdev.flatlaf.ui.FlatCheckBoxUI;
import com.formdev.flatlaf.ui.FlatLabelUI;
import com.formdev.flatlaf.ui.FlatMenuUI;
import com.formdev.flatlaf.ui.FlatRadioButtonUI;
import com.formdev.flatlaf.ui.FlatRootPaneUI;
import com.formdev.flatlaf.ui.FlatTitlePane;
import com.formdev.flatlaf.ui.FlatToggleButtonUI;
import com.formdev.flatlaf.ui.FlatToolTipUI;
import com.formdev.flatlaf.ui.FlatUIUtils;

import javax.swing.*;
import javax.swing.plaf.ComponentUI;
import java.awt.Component;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;

/**
 * The UIs of the components that show a text of their own: labels, tool tips, buttons. They show a text from outside as it is,
 * also when it starts like HTML ({@link UiHtml}).
 *
 * 설계: 표·트리·목록의 렌더러, 열 머리글, 메시지 창의 줄, 테두리의 제목은 모두 {@link JLabel}이고, 도구 설명은 어느 컴포넌트의 것이든
 * {@link JToolTip}이다. 그래서 Look and Feel의 UI 몇 개로 모든 자리를 덮는다. 새 렌더러도 따로 할 일이 없다.
 * Swing은 글이 바뀔 때 HTML 보기를 만들고 그때 컴포넌트의 속성을 본다. 라벨과 도구 설명은 앱의 HTML도 보이므로 글마다 그 전에 정하고, 단추와 메뉴는 앱의
 * HTML을 보이는 곳이 없어 처음부터 끈다. FlatLaf의 창 제목은 라벨이지만 자기 UI를 쓰므로 만드는 곳에서 끈다. 탭은 {@link ChromiteTabbedPaneUI},
 * 메뉴 항목은 {@link ChromiteMenuItemUI}가 끈다.
 * {@code UIDefaults.getUI}가 리플렉션으로 {@code createUI}를 부르므로 클래스와 그 메서드는 public이다.
 * RSyntaxTextArea의 클래스는 이름으로만 본다: 이 Look and Feel은 그 라이브러리가 없는 업데이트 창({@link UpdateWindowCopy})에서도 쓰인다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1157, docs/chromite/outside-text.md)
 */
public final class ChromiteTextUI {

    // Library components that show the script's lines in their colors: HTML that RSyntaxTextArea makes and escapes
    private static final String FOLD_INDICATOR_CLASS = "org.fife.ui.rtextarea.FoldIndicator"; //$NON-NLS-1$
    private static final String BRACKET_POPUP_CLASS = "org.fife.ui.rsyntaxtextarea.MatchedBracketPopup"; //$NON-NLS-1$

    private ChromiteTextUI() {
    }

    static void install(UIDefaults defaults) {
        put(defaults, "LabelUI", Label.class); //$NON-NLS-1$
        put(defaults, "ToolTipUI", ToolTip.class); //$NON-NLS-1$
        put(defaults, "ButtonUI", Button.class); //$NON-NLS-1$
        put(defaults, "ToggleButtonUI", ToggleButton.class); //$NON-NLS-1$
        put(defaults, "CheckBoxUI", CheckBox.class); //$NON-NLS-1$
        put(defaults, "RadioButtonUI", RadioButton.class); //$NON-NLS-1$
        put(defaults, "MenuUI", Menu.class); //$NON-NLS-1$
        put(defaults, "RootPaneUI", RootPane.class); //$NON-NLS-1$
    }

    private static void put(UIDefaults defaults, String uiClassId, Class<? extends ComponentUI> uiClass) {
        defaults.put(uiClassId, uiClass.getName());
        // The class itself: the bundle's classes are not visible to UIDefaults' class loading by name
        defaults.put(uiClass.getName(), uiClass);
    }

    private static boolean isInstance(Component component, String className) {
        return component != null && className.equals(component.getClass().getName());
    }

    /**
     * Labels, and with them the cell renderers, column headers, border titles and message box lines.
     */
    public static class Label extends FlatLabelUI {

        protected Label(boolean shared) {
            super(shared);
        }

        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                ? FlatUIUtils.createSharedUI(Label.class, () -> new Label(true)) : new Label(false);
        }

        @Override
        protected void installComponents(JLabel c) {
            UiHtml.apply(c, c.getText());
            super.installComponents(c);
        }

        @Override
        public void propertyChange(PropertyChangeEvent e) {
            JLabel label = (JLabel) e.getSource();
            if ("text".equals(e.getPropertyName())) { //$NON-NLS-1$
                UiHtml.apply(label, (String) e.getNewValue());
            } else if ("ancestor".equals(e.getPropertyName()) //$NON-NLS-1$
                && isInstance(SwingUtilities.getWindowAncestor(label), BRACKET_POPUP_CLASS)) {
                UiHtml.enable(label);
                super.propertyChange(new PropertyChangeEvent(label, "text", null, label.getText())); //$NON-NLS-1$
            }
            super.propertyChange(e);
        }
    }

    /**
     * Tool tips of all components.
     */
    public static class ToolTip extends FlatToolTipUI {

        // Shared, so that it can be taken off again
        private static final PropertyChangeListener TEXT_LISTENER = e -> {
            if ("tiptext".equals(e.getPropertyName())) { //$NON-NLS-1$
                apply((JToolTip) e.getSource());
            }
        };

        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.createSharedUI(ToolTip.class, ToolTip::new);
        }

        @Override
        public void installUI(JComponent c) {
            apply((JToolTip) c);
            super.installUI(c);
        }

        @Override
        protected void installListeners(JComponent c) {
            // First: the listeners of the look and feel make the view
            c.addPropertyChangeListener(TEXT_LISTENER);
            super.installListeners(c);
        }

        @Override
        protected void uninstallListeners(JComponent c) {
            super.uninstallListeners(c);
            c.removePropertyChangeListener(TEXT_LISTENER);
        }

        private static void apply(JToolTip tip) {
            if (isInstance(tip.getComponent(), FOLD_INDICATOR_CLASS)) {
                UiHtml.enable(tip);
            } else {
                UiHtml.apply(tip, tip.getTipText());
            }
        }
    }

    /**
     * Push buttons.
     */
    public static class Button extends FlatButtonUI {

        protected Button(boolean shared) {
            super(shared);
        }

        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                ? FlatUIUtils.createSharedUI(Button.class, () -> new Button(true)) : new Button(false);
        }

        @Override
        public void installUI(JComponent c) {
            UiHtml.disable(c);
            super.installUI(c);
        }
    }

    /**
     * Toggle buttons.
     */
    public static class ToggleButton extends FlatToggleButtonUI {

        protected ToggleButton(boolean shared) {
            super(shared);
        }

        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                ? FlatUIUtils.createSharedUI(ToggleButton.class, () -> new ToggleButton(true)) : new ToggleButton(false);
        }

        @Override
        public void installUI(JComponent c) {
            UiHtml.disable(c);
            super.installUI(c);
        }
    }

    /**
     * Check boxes.
     */
    public static class CheckBox extends FlatCheckBoxUI {

        protected CheckBox(boolean shared) {
            super(shared);
        }

        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                ? FlatUIUtils.createSharedUI(CheckBox.class, () -> new CheckBox(true)) : new CheckBox(false);
        }

        @Override
        public void installUI(JComponent c) {
            UiHtml.disable(c);
            super.installUI(c);
        }
    }

    /**
     * Radio buttons.
     */
    public static class RadioButton extends FlatRadioButtonUI {

        protected RadioButton(boolean shared) {
            super(shared);
        }

        public static ComponentUI createUI(JComponent c) {
            return FlatUIUtils.canUseSharedUI(c)
                ? FlatUIUtils.createSharedUI(RadioButton.class, () -> new RadioButton(true)) : new RadioButton(false);
        }

        @Override
        public void installUI(JComponent c) {
            UiHtml.disable(c);
            super.installUI(c);
        }
    }

    /**
     * Windows and dialogs with the title bar of FlatLaf. The label of the title has a UI of its own, not {@link Label}.
     */
    public static class RootPane extends FlatRootPaneUI {

        public static ComponentUI createUI(JComponent c) {
            return new RootPane();
        }

        @Override
        protected FlatTitlePane createTitlePane() {
            return new FlatTitlePane(rootPane) {
                @Override
                protected void addSubComponents() {
                    super.addSubComponents();
                    UiHtml.disable(titleLabel);
                }
            };
        }
    }

    /**
     * Menus of the menu bar and submenus.
     */
    public static class Menu extends FlatMenuUI {

        public static ComponentUI createUI(JComponent c) {
            return new Menu();
        }

        @Override
        public void installUI(JComponent c) {
            UiHtml.disable(c);
            super.installUI(c);
        }
    }
}
