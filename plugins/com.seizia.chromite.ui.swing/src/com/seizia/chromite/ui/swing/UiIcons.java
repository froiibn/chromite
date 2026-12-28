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
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.util.UIScale;
import com.github.weisj.jsvg.SVGDocument;
import com.github.weisj.jsvg.parser.DomElement;
import com.github.weisj.jsvg.parser.DomProcessor;
import com.github.weisj.jsvg.parser.LoaderContext;
import com.github.weisj.jsvg.parser.SVGLoader;
import com.github.weisj.jsvg.view.ViewBox;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.ui.swing.internal.CoreMessages;

import javax.accessibility.AccessibleContext;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

/**
 * Chromite UI 아이콘(아이콘 팩의 16px SVG)과 아이콘 단추.
 *
 * 설계:
 * <ul>
 *     <li>아이콘 파일은 번들의 {@code icons/ui/<팩>/<light|dark>/<id>.svg}다. 생성기({@code tools/branding/gen_ui_icons.py})가 두 팩
 *     ({@link UiIconStyle})과 두 테마의 파일을 같은 모양, 다른 색으로 만든다. 색이 파일에 들어 있으므로 다시 칠하지 않는다
 *     (테마 색이 필요한 곳만 {@link #inColor}, {@link #inLineColor}로 칠한다).</li>
 *     <li>{@link #get}이 주는 아이콘은 그릴 때마다 현재 팩과 테마(어두운 Look and Feel인지)의 문서를 고른다. 그래서 테마나 팩을 바꾼 뒤
 *     다시 그리기만 하면 모든 단추·트리·탭의 아이콘이 바뀐다(컴포넌트마다 아이콘을 다시 넣지 않는다).</li>
 *     <li>SVG는 JSVG로 읽어 그릴 때마다 벡터로 그린다(화면 배율과 관계없이 선명, {@link NodeIcons}와 같은 방식). 읽은 문서는 캐시한다.
 *     배지 자리를 비우는 {@code <mask>}도 JSVG가 그대로 그린다(2026-11-06 확인).</li>
 *     <li>비활성 단추는 FlatLaf가 일반 {@link Icon}의 흐린 모양을 만들지 못하므로({@code FlatLaf.getDisabledIcon}은 {@link ImageIcon}만 처리)
 *     {@link FlatLaf.DisabledIconProvider}로 반투명하게 그린 아이콘을 준다.</li>
 *     <li>연결 상태 점({@link #withStatusDot})은 아이콘 오른쪽 아래에 지름 6의 점과 행 바탕색 1px 테두리를 그린다(공급자 로고는 다시 칠하지 않음).</li>
 *     <li>아이콘 단추({@link #createActionButton})와 아이콘 토글({@link #createActionToggleButton})의 접근성 이름은 동작의 이름이다
 *     ({@link #getAccessibleName}). Swing은 단추 이름을 글자에서만 가져오므로 글자 없는 단추는 화면 낭독기에 이름이 없다. 이름을 단추마다
 *     넣지 않고 두 공장의 단추 클래스가 물을 때마다 동작에서 읽어, 새 단추와 나중에 이름이 바뀌는 동작도 따로 챙기지 않아도 된다.</li>
 * </ul>
 * EDT에서만 호출한다(캐시를 동기화하지 않는다).
 *
 * 변경 이력:
 * - 2026-11-06 디자인 적용: 최초 작성 (docs/chromite/design-spec.md "적용 현황")
 * - 2026-11-07 밀도 B: 글자 단추의 위 여백을 줄여 아이콘 단추와 높이를 맞춤 (docs/chromite/design-spec.md "치수 토큰")
 * - 2026-11-07 UI 글꼴 12: 글자 단추 여백 주석을 고침(12px 글자 줄 15는 아이콘보다 낮아 여백을 줄이지 않음)
 * - 2026-11-12 UI 글꼴 13(운영체제 글꼴): 글자 단추 여백 주석을 고침(글자 줄 18, 위 여백에서 2를 뺌) (앱 변경 #67)
 * - 2026-11-07 {@link #statusDot}: 아이콘 없는 상태 점(쿼리 상태 줄의 커밋 방식, 사용자 요청) (docs/chromite/swing-frontend.md "자동 커밋 상태")
 * - 2026-11-07 {@link Status#WARNING}: 쿼리 상태 줄의 열린 트랜잭션 점(status.warning) (docs/chromite/idle-transactions.md)
 * - 2026-11-08 촘촘한 모드: 글자 단추의 여백을 UI가 바뀔 때 다시 정함(실행 중 밀도 전환) (docs/chromite/design-spec.md "적용 현황 — 촘촘한 모드")
 * - 2026-11-08 {@link #useToolButtonMargin}: 글자 단추 여백을 토글 단추(주 도구 막대의 Chromite Agent, 앱 변경 #6)에도
 *   (docs/chromite/swing-frontend.md "도구 막대")
 * - 2026-11-09 {@link Status#QUIET}: 쿼리 상태 줄의 조회 트랜잭션 점(보조 글자 색, 주의가 아님) (docs/chromite/idle-transactions.md
 *   "조회만 한 트랜잭션 끝내기")
 * - 2026-11-11 아이콘 단추의 도구 설명이 동작의 단축키를 함께 보임({@link ShortcutTipButton}, 앱 변경 #50: 단축키가 있는 줄 몰랐다)
 *   (docs/chromite/swing-sql-editor-session-ui.md "단축키를 도구 설명에")
 * - 2026-11-12 아이콘 단추의 도구 설명은 설명문이 아니라 기능 이름(동작의 이름, 끝의 "…" 뺌)과 단축키다. 설명문은 같은 동작의 메뉴 항목이
 *   쓴다. 꺼진 이유·상태를 말하는 단추는 {@link #DESCRIPTION_TIP}, 패널이 키를 묶은 단추는 {@link #TIP_SHORTCUT} (앱 변경 #103,
 *   docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-11-13 {@link #inColor}: 아이콘을 테마 색 하나의 모양으로(Chromite Agent 입력 상자의 강조색 보내기·중지 단추, 앱 변경 #110).
 *   팩의 색은 파일에 들어 있어 강조색 바탕에서 보이지 않으므로 그릴 때 모양만 테마 색으로 칠한다 (docs/chromite/ai-agent.md "채팅 도구 창")
 * - 2026-11-15 {@link #inLineColor}: 팩 아이콘의 선과 강조 채움만 테마 색으로(메모리·휘발성 테이블 아이콘, 앱 변경 #130). {@link #inColor}의
 *   평평한 모양은 표 아이콘의 밝은 칸까지 칠해 꽉 찬 사각형이 되므로, 읽을 때 SVG의 선 색을 바꾼 문서를 팩·테마·색마다 캐시한다
 *   (docs/chromite/altibase.md "테이블 저장 방식 표시")
 * - 2026-12-15 화면 낭독기용 이름: 아이콘 단추와 {@link #createActionToggleButton}의 접근성 이름이 동작의 이름(도구 설명에서 단축키를 뺀 것)
 *   (앱 변경 415, P27, docs/chromite/swing-frontend.md "아이콘 단추의 접근성 이름")
 * - 2026-12-27 아이콘 단추의 둥글기를 {@link UiSizes#ICON_BUTTON_STYLE}로 옮김(값은 그대로) (작업 778, docs/chromite/design-spec.md "모서리 토큰")
 * - 2026-12-29 단축키를 HTML 도구 설명 안에 넣는 것은 앱의 HTML({@link UiHtml#isOwn})일 때만 (작업 1157, docs/chromite/outside-text.md)
 */
final class UiIcons {

    private static final Log log = Log.getLog(UiIcons.class);

    static final int SIZE = 16;
    private static final float DISABLED_ALPHA = 0.4f;
    private static final int DOT_SIZE = 6;

    /**
     * State color of {@link #withStatusDot} (connection state) and {@link #statusDot}.
     */
    enum Status {
        CONNECTED("Chromite.status.success"), //$NON-NLS-1$
        CONNECTING("Chromite.status.warning"), //$NON-NLS-1$
        ERROR("Chromite.status.error"), //$NON-NLS-1$
        // Attention without an error (an open transaction)
        WARNING("Chromite.status.warning"), //$NON-NLS-1$
        // A state to know about, not to act on (a read-only transaction that only holds read locks or a snapshot)
        QUIET("Chromite.secondaryForeground"); //$NON-NLS-1$

        private final String colorKey;

        Status(@NotNull String colorKey) {
            this.colorKey = colorKey;
        }
    }

    private static final Map<String, Icon> icons = new HashMap<>();
    // Documents by "<pack>/<light|dark>/<id>"; files that can't be read are cached as null
    private static final Map<String, SVGDocument> documents = new HashMap<>();

    private UiIcons() {
    }

    /**
     * The icon with the given id (file name in the packs); it follows the current icon pack and theme.
     */
    @NotNull
    static Icon get(@NotNull String id) {
        return icons.computeIfAbsent(id, ThemedIcon::new);
    }

    /**
     * An icon with a connection state dot in its lower right corner.
     */
    @NotNull
    static Icon withStatusDot(@NotNull Icon icon, @NotNull Status status) {
        return new StatusDotIcon(icon, status);
    }

    /**
     * A state dot without an icon (the query status line's commit mode: success color for auto-commit, error color
     * for manual commit).
     */
    @NotNull
    static Icon statusDot(@NotNull Status status) {
        return new DotIcon(status);
    }

    /**
     * The icon as one flat shape in a theme color read when painting: {@code colorKey}'s, or {@code disabledKey}'s on a
     * disabled component. For an icon on a filled button whose background is a theme color, such as the accent-colored send
     * button of the Chromite Agent panel ({@code Button.default.foreground} on {@code Button.default.background}), where
     * the pack's own colors would not stand out.
     */
    @NotNull
    static Icon inColor(@NotNull Icon icon, @NotNull String colorKey, @NotNull String disabledKey) {
        return new ColorIcon(icon, colorKey, disabledKey);
    }

    /**
     * The pack's icon {@code id} with its lines and accent fills in a theme color read when painting: {@code colorKey}'s,
     * or {@code disabledKey}'s at the pack's disabled alpha on a disabled component. The light body fill of the drawing (its {@code <rect>}) keeps the
     * pack's color, so the icon keeps its look and only changes hue, unlike the flat shape of {@link #inColor}. Used for
     * the table icon of tables whose storage kind is shown ({@link TableStorageStyle}).
     * The returned icon is meant to be created once and kept by the caller.
     */
    @NotNull
    static Icon inLineColor(@NotNull String id, @NotNull String colorKey, @NotNull String disabledKey) {
        return new LineColorIcon(id, colorKey, disabledKey);
    }

    /**
     * Client property of an icon button ({@link #createActionButton}, value {@link Boolean#TRUE}): its tool tip is the action's
     * description (or a text set on the button), not the action's name, because it says what the name can't: why the action is
     * disabled, the state it acts in. Without a description the name is shown.
     */
    static final String DESCRIPTION_TIP = "chromite.descriptionTip"; //$NON-NLS-1$

    /**
     * Client property of an icon button ({@link #createActionButton}): the {@link KeyStroke} its tool tip names when the action
     * has no accelerator of its own, because the panel binds the key (F5 of a tool window's tree).
     */
    static final String TIP_SHORTCUT = "chromite.tipShortcut"; //$NON-NLS-1$

    /**
     * Icon-only tool bar button (size.actionButton: 16 + Button.toolbar.margin, radius.action 6, hover background).
     * The tool tip is the function's name, the action's name, with its shortcut: "Save (Ctrl+S)" (user request, app change
     * #103: a name, not a description). The action's description is written for the menu items that share the action; see
     * {@link #DESCRIPTION_TIP} and {@link #TIP_SHORTCUT} for the exceptions. The accessible name is the same name without the
     * shortcut ({@link #getAccessibleName}); a name set on the button wins.
     */
    @NotNull
    static JButton createActionButton(@NotNull Action action, @NotNull String iconId) {
        JButton button = createButton(action, iconId, true);
        button.setHideActionText(true);
        if (action.getValue(Action.SHORT_DESCRIPTION) == null) {
            button.setToolTipText(String.valueOf(action.getValue(Action.NAME)));
        }
        return button;
    }

    /**
     * An icon button ({@link #createActionButton(Action, String)}) whose tool tip names a key that the panel binds to the
     * action, not the action's accelerator ({@link #TIP_SHORTCUT}).
     */
    @NotNull
    static JButton createActionButton(@NotNull Action action, @NotNull String iconId, @NotNull KeyStroke shortcut) {
        JButton button = createActionButton(action, iconId);
        button.putClientProperty(TIP_SHORTCUT, shortcut);
        return button;
    }

    /**
     * Tool bar button with icon and text (New Query, Execute), as high as the icon-only buttons.
     */
    @NotNull
    static JButton createToolButton(@NotNull Action action, @NotNull String iconId) {
        JButton button = createButton(action, iconId, false);
        useToolButtonMargin(button);
        return button;
    }

    /**
     * The margin of a tool bar button with icon and text ({@link #createToolButton}) for another button with both, such
     * as a toggle button (the Chromite Agent button of the main tool bar).
     */
    static void useToolButtonMargin(@NotNull AbstractButton button) {
        setToolButtonMargin(button);
        // The explicit margin is kept by a new UI: set it again from the new Button.toolbar.margin and font (theme and
        // density changes, UiDensity)
        button.addPropertyChangeListener("UI", e -> setToolButtonMargin(button)); //$NON-NLS-1$
    }

    private static void setToolButtonMargin(@NotNull AbstractButton button) {
        // A text line higher than the icon (16) would make the button and its tool bar higher than size.actionButton:
        // take the difference off the top margin (the margin is unscaled, like the theme value). The 13px UI font's line
        // (18, Segoe UI) takes 2 off
        Insets margin = UIManager.getInsets("Button.toolbar.margin"); //$NON-NLS-1$
        if (margin != null) {
            int excess = Math.max(0, UIScale.unscale(button.getFontMetrics(button.getFont()).getHeight()) - SIZE);
            button.setMargin(new Insets(Math.max(0, margin.top - excess), margin.left, margin.bottom, margin.right));
        }
    }

    /**
     * An icon-only toggle button of an action (a tool window's button, Link with Editor): its accessible name is the action's
     * name ({@link #getAccessibleName}), and a screen reader reads its pressed state as checked (Swing's toggle button).
     * The caller gives it the icon, tool tip and look.
     */
    @NotNull
    static JToggleButton createActionToggleButton(@NotNull Action action) {
        return new ActionToggleButton(action);
    }

    /**
     * The accessible name of a button that shows no words, only an icon or a symbol ("◀", "×"): the name set on it
     * ({@code name}, from its text when the text has words), else its action's name as its tool tip shows it
     * ({@link #getTipName}: "New Connection", not "New Connection…"). Swing takes a button's name from its text only and
     * puts the tool tip into the description, so without this a screen reader reads such a button as "button".
     */
    @Nullable
    private static String getAccessibleName(@Nullable String name, @Nullable Action action) {
        if (action == null || action.getValue(Action.NAME) == null
            || (name != null && name.codePoints().anyMatch(Character::isLetterOrDigit))) {
            return name;
        }
        return getTipName(action);
    }

    @NotNull
    private static JButton createButton(@NotNull Action action, @NotNull String iconId, boolean nameTip) {
        JButton button = new ShortcutTipButton(action, nameTip);
        button.setIcon(get(iconId));
        button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        button.putClientProperty(FlatClientProperties.STYLE, UiSizes.ICON_BUTTON_STYLE);
        button.setFocusable(false);
        return button;
    }

    /**
     * A button whose tool tip names the shortcut of its action ({@link Action#ACCELERATOR_KEY}, else {@link #TIP_SHORTCUT}),
     * "Hide Results (Ctrl+R)", unless the tool tip already does ({@link UiKeys#formatDescription}). Read when the tool tip
     * shows, so a description the action changes later (enabled or not, the active window) keeps the shortcut too. An icon
     * button ({@code nameTip}) shows the action's name in place of its description, unless {@link #DESCRIPTION_TIP} is set.
     */
    private static final class ShortcutTipButton extends JButton {
        private final boolean nameTip;

        ShortcutTipButton(@NotNull Action action, boolean nameTip) {
            super(action);
            this.nameTip = nameTip;
        }

        @Override
        public void setToolTipText(String text) {
            // An action whose description becomes null (it says only why it is disabled) would unregister the button from
            // the tool tip manager: keep the name. False while the superclass constructor sets the first tool tip
            Action action = getAction();
            super.setToolTipText(text == null && nameTip && action != null ? getTipName(action) : text);
        }

        @Override
        public String getToolTipText() {
            String tip = super.getToolTipText();
            Action action = getAction();
            if (action == null) {
                return tip;
            }
            if (nameTip && !Boolean.TRUE.equals(getClientProperty(DESCRIPTION_TIP))) {
                tip = getTipName(action);
            }
            KeyStroke key = action.getValue(Action.ACCELERATOR_KEY) instanceof KeyStroke accelerator ? accelerator
                : getClientProperty(TIP_SHORTCUT) instanceof KeyStroke shortcut ? shortcut : null;
            return tip == null || key == null ? tip : withShortcut(tip, key);
        }

        // Read when a screen reader asks, so it follows the action's name like the tool tip does
        @Override
        public AccessibleContext getAccessibleContext() {
            if (accessibleContext == null) {
                accessibleContext = new AccessibleJButton() {
                    @Override
                    public String getAccessibleName() {
                        return UiIcons.getAccessibleName(super.getAccessibleName(), getAction());
                    }
                };
            }
            return accessibleContext;
        }
    }

    /**
     * The toggle button of {@link #createActionToggleButton}.
     */
    private static final class ActionToggleButton extends JToggleButton {
        ActionToggleButton(@NotNull Action action) {
            super(action);
        }

        @Override
        public AccessibleContext getAccessibleContext() {
            if (accessibleContext == null) {
                accessibleContext = new AccessibleJToggleButton() {
                    @Override
                    public String getAccessibleName() {
                        return UiIcons.getAccessibleName(super.getAccessibleName(), getAction());
                    }
                };
            }
            return accessibleContext;
        }
    }

    /**
     * The name an icon button's tool tip shows: the action's name, which its menu item shows too, without the "…" that marks
     * a menu item opening a dialog ("New Connection…" is "New Connection").
     */
    @NotNull
    static String getTipName(@NotNull Action action) {
        String name = String.valueOf(action.getValue(Action.NAME));
        if (name.endsWith("…")) { //$NON-NLS-1$
            return name.substring(0, name.length() - 1);
        }
        return name.endsWith("...") ? name.substring(0, name.length() - 3) : name; //$NON-NLS-1$
    }

    /**
     * A tool tip with the shortcut text after it ("Hide Results (Ctrl+R)", "⌘R" on macOS), unless it already names it.
     * An HTML tool tip of the app gets it before its end tag.
     */
    @NotNull
    static String withShortcut(@NotNull String tip, @NotNull KeyStroke key) {
        String keyText = UiKeys.getText(key);
        if (tip.contains(keyText)) {
            return tip;
        }
        int endIndex = UiHtml.isOwn(tip) ? tip.lastIndexOf("</html>") : -1; //$NON-NLS-1$
        if (endIndex >= 0) {
            return UiHtml.own(
                tip.substring(0, endIndex) + NLS.bind(CoreMessages.common_tip_shortcut, "", keyText) + tip.substring(endIndex)); //$NON-NLS-1$
        }
        return NLS.bind(CoreMessages.common_tip_shortcut, tip, keyText);
    }

    @Nullable
    private static SVGDocument getDocument(@NotNull String id) {
        String key = UiIconStyle.getCurrent().getFolder() + "/" + (FlatLaf.isLafDark() ? "dark" : "light") + "/" + id; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        if (documents.containsKey(key)) {
            return documents.get(key);
        }
        SVGDocument document = loadDocument(key, null);
        documents.put(key, document);
        return document;
    }

    /**
     * The document of {@link #getDocument} with its lines and accent fills in {@code color} ({@link #inLineColor}), cached by
     * pack, theme and color, so a theme or pack change loads it once more and painting never parses.
     */
    @Nullable
    private static SVGDocument getDocument(@NotNull String id, @NotNull Color color) {
        String key = UiIconStyle.getCurrent().getFolder() + "/" + (FlatLaf.isLafDark() ? "dark" : "light") + "/" + id; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        String colorKey = key + "#" + Integer.toHexString(color.getRGB()); //$NON-NLS-1$
        if (documents.containsKey(colorKey)) {
            return documents.get(colorKey);
        }
        String svgColor = String.format("#%06X", color.getRGB() & 0xFFFFFF); //$NON-NLS-1$
        SVGDocument document = loadDocument(key, root -> recolorLines(root, svgColor));
        documents.put(colorKey, document);
        return document;
    }

    @Nullable
    private static SVGDocument loadDocument(@NotNull String key, @Nullable DomProcessor recolor) {
        String path = "/icons/ui/" + key + ".svg"; //$NON-NLS-1$ //$NON-NLS-2$
        URL url = UiIcons.class.getResource(path);
        if (url == null) {
            log.warn("UI icon not found: " + path);
            return null;
        }
        try {
            SVGDocument document = recolor == null ? new SVGLoader().load(url)
                : new SVGLoader().load(url, LoaderContext.builder().preProcessor(recolor).build());
            if (document == null) {
                log.warn("Can't parse UI icon " + path);
            }
            return document;
        } catch (Exception e) {
            log.warn("Error loading UI icon " + path, e);
            return null;
        }
    }

    /**
     * Sets every stroke, and the fill of every shape but the body {@code <rect>}, to {@code color}. The generator draws an
     * icon's body as a rect with the pack's light fill and its lines and accent areas (the table header band of the color
     * pack) as other shapes, so this gives the icon the color the way the pack colors its own red icons (red lines on the
     * light fill), not a flat shape. Masks keep their black and white, or the cut-outs would change.
     */
    private static void recolorLines(@NotNull DomElement element, @NotNull String color) {
        if ("mask".equals(element.tagName())) { //$NON-NLS-1$
            return;
        }
        String stroke = element.attribute("stroke"); //$NON-NLS-1$
        if (stroke != null && !"none".equals(stroke)) { //$NON-NLS-1$
            element.setAttribute("stroke", color); //$NON-NLS-1$
        }
        String fill = element.attribute("fill"); //$NON-NLS-1$
        if (fill != null && !"none".equals(fill) && !"rect".equals(element.tagName())) { //$NON-NLS-1$ //$NON-NLS-2$
            element.setAttribute("fill", color); //$NON-NLS-1$
        }
        for (DomElement child : element.children()) {
            recolorLines(child, color);
        }
    }

    private static void paintDocument(@Nullable SVGDocument document, @Nullable Component c, @NotNull Graphics g, int x, int y, float alpha) {
        if (document == null) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.translate(x, y);
            if (alpha < 1f) {
                g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
            }
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            document.render(c, g2, new ViewBox(0, 0, SIZE, SIZE));
        } finally {
            g2.dispose();
        }
    }

    /**
     * Icon of the current pack and theme, looked up at paint time.
     */
    private static final class ThemedIcon implements Icon, FlatLaf.DisabledIconProvider {
        private final String id;
        private Icon disabledIcon;

        ThemedIcon(@NotNull String id) {
            this.id = id;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            paintDocument(getDocument(id), c, g, x, y, 1f);
        }

        @Override
        public int getIconWidth() {
            return SIZE;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }

        @Override
        public Icon getDisabledIcon() {
            if (disabledIcon == null) {
                disabledIcon = new Icon() {
                    @Override
                    public void paintIcon(Component c, Graphics g, int x, int y) {
                        paintDocument(getDocument(id), c, g, x, y, DISABLED_ALPHA);
                    }

                    @Override
                    public int getIconWidth() {
                        return SIZE;
                    }

                    @Override
                    public int getIconHeight() {
                        return SIZE;
                    }
                };
            }
            return disabledIcon;
        }
    }

    /**
     * A state dot alone (size.statusDot 6), in the state's theme color read when painting.
     */
    private record DotIcon(@NotNull Status status) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color color = UIManager.getColor(status.colorKey);
                g2.setColor(color != null ? color : Color.GRAY);
                g2.fill(new Ellipse2D.Double(x, y, DOT_SIZE, DOT_SIZE));
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return DOT_SIZE;
        }

        @Override
        public int getIconHeight() {
            return DOT_SIZE;
        }
    }

    /**
     * The icon's shape in one theme color ({@link #inColor}). The icon is painted into an image at the device scale and the
     * color is filled over its opaque pixels, so a pack's two-color icon becomes one flat shape.
     */
    private record ColorIcon(@NotNull Icon icon, @NotNull String colorKey, @NotNull String disabledKey)
        implements Icon, FlatLaf.DisabledIconProvider {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Color color = UIManager.getColor(c == null || c.isEnabled() ? colorKey : disabledKey);
            if (color == null) {
                color = c != null ? c.getForeground() : UIManager.getColor("Label.foreground"); //$NON-NLS-1$
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                AffineTransform transform = g2.getTransform();
                double scaleX = transform.getScaleX();
                double scaleY = transform.getScaleY();
                BufferedImage image = new BufferedImage(Math.max(1, (int) Math.ceil(getIconWidth() * scaleX)),
                    Math.max(1, (int) Math.ceil(getIconHeight() * scaleY)), BufferedImage.TYPE_INT_ARGB);
                Graphics2D imageGraphics = image.createGraphics();
                try {
                    imageGraphics.scale(scaleX, scaleY);
                    icon.paintIcon(c, imageGraphics, 0, 0);
                    imageGraphics.setComposite(AlphaComposite.SrcIn);
                    imageGraphics.setColor(color);
                    imageGraphics.fillRect(0, 0, getIconWidth(), getIconHeight());
                } finally {
                    imageGraphics.dispose();
                }
                g2.translate(x, y);
                g2.scale(1 / scaleX, 1 / scaleY);
                g2.drawImage(image, 0, 0, null);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return icon.getIconWidth();
        }

        @Override
        public int getIconHeight() {
            return icon.getIconHeight();
        }

        // The disabled color is chosen when painting
        @Override
        public Icon getDisabledIcon() {
            return this;
        }
    }

    /**
     * The pack's icon with its lines in one theme color ({@link #inLineColor}). Keeps the document of the last pack, theme
     * and color it painted, so painting the same rows again neither parses nor builds a cache key.
     */
    private static final class LineColorIcon implements Icon, FlatLaf.DisabledIconProvider {
        private final String id;
        private final String colorKey;
        private final String disabledKey;
        @Nullable
        private UiIconStyle lastStyle;
        private boolean lastDark;
        private int lastRgb;
        @Nullable
        private SVGDocument lastDocument;

        LineColorIcon(@NotNull String id, @NotNull String colorKey, @NotNull String disabledKey) {
            this.id = id;
            this.colorKey = colorKey;
            this.disabledKey = disabledKey;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            boolean enabled = c == null || c.isEnabled();
            // Disabled: the disabled color with the pack's disabled alpha, so the icon is as faint as its disabled neighbors
            float alpha = enabled ? 1f : DISABLED_ALPHA;
            Color color = UIManager.getColor(enabled ? colorKey : disabledKey);
            if (color == null) {
                // A theme without the key: the pack's own colors
                paintDocument(getDocument(id), c, g, x, y, alpha);
                return;
            }
            UiIconStyle style = UiIconStyle.getCurrent();
            boolean dark = FlatLaf.isLafDark();
            if (lastDocument == null || style != lastStyle || dark != lastDark || color.getRGB() != lastRgb) {
                lastDocument = getDocument(id, color);
                lastStyle = style;
                lastDark = dark;
                lastRgb = color.getRGB();
            }
            paintDocument(lastDocument, c, g, x, y, alpha);
        }

        @Override
        public int getIconWidth() {
            return SIZE;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }

        // The disabled color and alpha are chosen when painting
        @Override
        public Icon getDisabledIcon() {
            return this;
        }
    }

    /**
     * An icon with a state dot (size.statusDot 6) in its lower right corner, separated from the icon by a 1px ring
     * in the tree background color.
     */
    private record StatusDotIcon(@NotNull Icon icon, @NotNull Status status) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            icon.paintIcon(c, g, x, y);
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                double dotX = x + getIconWidth() - DOT_SIZE;
                double dotY = y + getIconHeight() - DOT_SIZE;
                Color ring = UIManager.getColor("Tree.background"); //$NON-NLS-1$
                if (ring != null) {
                    g2.setColor(ring);
                    g2.fill(new Ellipse2D.Double(dotX - 1, dotY - 1, DOT_SIZE + 2, DOT_SIZE + 2));
                }
                Color color = UIManager.getColor(status.colorKey);
                g2.setColor(color != null ? color : Color.GRAY);
                g2.fill(new Ellipse2D.Double(dotX, dotY, DOT_SIZE, DOT_SIZE));
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return icon.getIconWidth();
        }

        @Override
        public int getIconHeight() {
            return icon.getIconHeight();
        }
    }
}
