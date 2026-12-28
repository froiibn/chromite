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

import com.formdev.flatlaf.ui.FlatCheckBoxMenuItemUI;
import com.formdev.flatlaf.ui.FlatMenuItemRenderer;
import com.formdev.flatlaf.ui.FlatMenuItemUI;
import com.formdev.flatlaf.ui.FlatRadioButtonMenuItemUI;

import javax.swing.*;
import javax.swing.plaf.ComponentUI;
import java.awt.*;

/**
 * Menu items (menu bar menus and right-click menus) whose shortcut is written as {@link UiKeys#getText} writes it: punctuation
 * keys by their character ("Ctrl+/", "Ctrl+Alt+'", macOS "⌘/"), not by the AWT key name ("Ctrl+Slash", "Ctrl+Alt+Quote").
 *
 * 설계: FlatLaf가 메뉴 항목의 단축키 글자를 그린다({@code FlatMenuItemRenderer.getTextForAccelerator}). 키 이름은 {@code KeyEvent.getKeyText}라
 * 문장 부호 키가 AWT 이름("Slash", "Quote", "Back Quote")으로 나왔다(앱 변경 #222). 도구 설명·안내 글은 이미 {@link UiKeys#getText}가
 * 글자로 썼으므로 메뉴도 그 한 함수로 쓰게 하려고 렌더러의 그 메서드만 덮는다. 단축키가 있는 메뉴 항목 UI 셋(보통, 체크, 라디오)이 같은
 * 렌더러를 쓰고, Look and Feel의 UI로 등록한다({@link ChromiteLightLaf#getDefaults()}, {@link ChromiteDarkLaf#getDefaults()}).
 * {@code UIDefaults.getUI}가 리플렉션으로 {@code createUI}를 부르므로 클래스와 그 메서드는 public이다. 오른쪽에서 왼쪽으로 쓰는 메뉴는 FlatLaf의
 * 글자 그대로 둔다(수정자를 키 뒤에 붙이는 순서가 다르다).
 *
 * 변경 이력:
 * - 2026-12-02 최초 작성 (앱 변경 #222: 메뉴에 "Ctrl+Slash"로 보임, docs/chromite/shortcuts.md "단축키 글자")
 * - 2026-12-29 항목의 글을 HTML로 읽지 않음: 연결·개체·파일 이름이 들어감 (작업 1157, docs/chromite/outside-text.md)
 */
public class ChromiteMenuItemUI extends FlatMenuItemUI {

    public static ComponentUI createUI(JComponent c) {
        return new ChromiteMenuItemUI();
    }

    static void install(UIDefaults defaults) {
        put(defaults, "MenuItemUI", ChromiteMenuItemUI.class); //$NON-NLS-1$
        put(defaults, "CheckBoxMenuItemUI", CheckBox.class); //$NON-NLS-1$
        put(defaults, "RadioButtonMenuItemUI", RadioButton.class); //$NON-NLS-1$
    }

    private static void put(UIDefaults defaults, String uiClassId, Class<? extends ComponentUI> uiClass) {
        defaults.put(uiClassId, uiClass.getName());
        // The class itself: the bundle's classes are not visible to UIDefaults' class loading by name
        defaults.put(uiClass.getName(), uiClass);
    }

    @Override
    public void installUI(JComponent c) {
        UiHtml.disable(c);
        super.installUI(c);
    }

    @Override
    protected FlatMenuItemRenderer createRenderer() {
        return new Renderer(menuItem, checkIcon, arrowIcon, acceleratorFont, acceleratorDelimiter);
    }

    /**
     * Check box menu items (View menu tool windows, Word Wrap).
     */
    public static class CheckBox extends FlatCheckBoxMenuItemUI {

        public static ComponentUI createUI(JComponent c) {
            return new CheckBox();
        }

        @Override
        public void installUI(JComponent c) {
            UiHtml.disable(c);
            super.installUI(c);
        }

        @Override
        protected FlatMenuItemRenderer createRenderer() {
            return new Renderer(menuItem, checkIcon, arrowIcon, acceleratorFont, acceleratorDelimiter);
        }
    }

    /**
     * Radio button menu items.
     */
    public static class RadioButton extends FlatRadioButtonMenuItemUI {

        public static ComponentUI createUI(JComponent c) {
            return new RadioButton();
        }

        @Override
        public void installUI(JComponent c) {
            UiHtml.disable(c);
            super.installUI(c);
        }

        @Override
        protected FlatMenuItemRenderer createRenderer() {
            return new Renderer(menuItem, checkIcon, arrowIcon, acceleratorFont, acceleratorDelimiter);
        }
    }

    private static final class Renderer extends FlatMenuItemRenderer {

        Renderer(JMenuItem menuItem, Icon checkIcon, Icon arrowIcon, Font acceleratorFont, String acceleratorDelimiter) {
            super(menuItem, checkIcon, arrowIcon, acceleratorFont, acceleratorDelimiter);
        }

        @Override
        protected String getTextForAccelerator(KeyStroke accelerator) {
            return menuItem.getComponentOrientation().isLeftToRight() ? UiKeys.getText(accelerator) : super.getTextForAccelerator(accelerator);
        }
    }
}
