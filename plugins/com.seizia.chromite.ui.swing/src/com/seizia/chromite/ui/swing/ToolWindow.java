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

import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;

import javax.swing.*;
import java.awt.event.ActionEvent;

/**
 * 메인 창의 도구 창 하나(Object Explorer, Registered Servers, Properties, Query Library, Results): 제목, View 메뉴 토글,
 * 숨기기 단추, 보이기·숨기기.
 *
 * 설계:
 * <ul>
 *     <li>도구 창이 어디에 어떻게 놓이는지는 {@link Host}가 맡는다. 다른 코드(View 메뉴, 도구 막대, 명령)는 이 클래스의
 *     {@link #getToggleAction()}, {@link #setShown}, {@link #isShown()}, {@link #createHideButton()}만 쓰므로 배치 방식이 바뀌어도 고치지 않는다.</li>
 *     <li>Object Explorer, Registered Servers, Properties, Query Library는 도킹 라이브러리 위의 {@link ToolWindowDocking}이 호스트다
 *     (끌어서 옮기기, 탭으로 합치기, 떠 있는 창, 자동 숨기기, 배치 저장).</li>
 *     <li>Results는 SSMS처럼 쿼리 창(문서 카드) 안에 있으므로 도킹하지 않고 문서 영역의 분할 창 아래쪽을 쓴다({@link SplitHost}).
 *     보일지는 호스트의 전역 상태가 아니라 활성 쿼리 창이 정한다({@link SplitHost.Context}).</li>
 *     <li>토글의 선택 상태는 호스트가 실제 상태에서 다시 읽는다({@link #shownChanged()}). 떠 있는 창을 닫거나 끌어서 옮기는 것처럼
 *     이 클래스를 거치지 않은 변경도 View 메뉴에 보인다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 B단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — B단계")
 * - 2026-11-06 디자인 적용: 머리말 높이 40, 아이콘 숨기기 단추, 쓰지 않게 된 머리말 도구 인자 삭제 (docs/chromite/design-spec.md "적용 현황")
 * - 2026-11-06 Islands: 도구 창을 둥근 카드({@link IslandPanel})로 감쌈 (docs/chromite/design-spec.md "Islands 적용")
 * - 2026-11-06 P1: 기본 크기로 되돌리기(Window &gt; Reset Window Layout) (docs/chromite/swing-frontend.md "P1 디자인 적용")
 * - 2026-11-06 Registered Servers: 한 열에 두 도구 창 쌓기 (docs/chromite/swing-registered-servers.md)
 * - 2026-11-06 Query Library: 처음에는 숨긴 도구 창(Query Library) (docs/chromite/swing-query-library.md)
 * - 2026-11-06 화면 문구를 CoreMessages로 옮김(OS 언어를 따름)
 * - 2026-11-06 도킹: 배치를 {@link Host}로 나눔. 분할 창 열 쌓기({@code stackBelow}), 처음 숨김({@code setDefaultShown}), 머리말을 지우고
 *   도킹 도구 창은 {@link ToolWindowDocking}으로 옮김, 분할 창은 Results만 씀({@link SplitHost}) (docs/chromite/swing-frontend.md "도구 창 도킹")
 * - 2026-11-07 Results 자동 숨김: {@link SplitHost}가 표시 여부를 {@link SplitHost.Context}(쿼리 창마다 기억)에서 읽고,
 *   쓰지 않게 된 전역 표시 여부 설정({@code results.visible})을 삭제 (docs/chromite/swing-frontend.md "Results 자동 숨김")
 * - 2026-11-08 Results 배치: 문서 오른쪽에 놓기({@link SplitHost#setBeside})와 최대화({@link SplitHost#setMaximized})
 *   (docs/chromite/swing-sql-editor-ergonomics.md)
 * - 2026-11-11 숨기기 단추: 도구 설명에 보이기·숨기기 단축키(앱 변경 #50: 사용자가 Ctrl+R이 있는 줄 몰랐다), 아이콘 "−"을 "×"(close)로,
 *   도구 설명 "닫기"(앱 변경 #57: Windows 사용자는 "−"를 최소화로 읽는다)
 *   (docs/chromite/swing-sql-editor-session-ui.md "단축키를 도구 설명에")
 * - 2026-12-26 이번 실행에서 보일 수 없는 도구 창({@link #turnOff}): 회사 정책이 끈 Chromite Agent (작업 739, docs/chromite/company-policy.md)
 */
final class ToolWindow {

    /**
     * Where the tool window lives: the docking layout or the document area split pane.
     */
    interface Host {
        boolean isShown();

        /**
         * Shows or hides the tool window; showing a shown one brings it to front.
         */
        void setShown(boolean shown);
    }

    private final String id;
    private final String title;
    private final Action toggleAction;
    @Nullable
    private Host host;

    /**
     * @param id          persistent id (layout file, preference key prefix)
     * @param title       header title and View menu label
     * @param accelerator shortcut of the View menu toggle
     */
    ToolWindow(@NotNull String id, @NotNull String title, @Nullable KeyStroke accelerator) {
        this.id = id;
        this.title = title;
        this.toggleAction = new AbstractAction(title) {
            @Override
            public void actionPerformed(ActionEvent e) {
                setShown(Boolean.TRUE.equals(getValue(SELECTED_KEY)));
            }
        };
        toggleAction.putValue(Action.SELECTED_KEY, Boolean.FALSE);
        toggleAction.putValue(Action.ACCELERATOR_KEY, accelerator);
    }

    @NotNull
    String getId() {
        return id;
    }

    @NotNull
    String getTitle() {
        return title;
    }

    /**
     * Called once by the host that places this tool window.
     */
    void setHost(@NotNull Host host) {
        this.host = host;
        shownChanged();
    }

    /**
     * Check box action for the View menu; also used by the hide button.
     */
    @NotNull
    Action getToggleAction() {
        return toggleAction;
    }

    /**
     * The close icon button (×) for the tool window header or for content with its own header. It hides the tool window
     * (the View menu shows it again); a "−" read as minimize to Windows users.
     */
    @NotNull
    JButton createHideButton() {
        Action hideAction = new AbstractAction(CoreMessages.toolwindow_close) {
            @Override
            public void actionPerformed(ActionEvent e) {
                setShown(false);
            }
        };
        // The toggle's shortcut also hides the tool window: the button's tool tip names it ("Close (Ctrl+R)").
        // A button does not bind its action's accelerator, so the key still goes through the View menu only
        hideAction.putValue(Action.ACCELERATOR_KEY, toggleAction.getValue(Action.ACCELERATOR_KEY));
        return UiIcons.createActionButton(hideAction, "close"); //$NON-NLS-1$
    }

    /**
     * Makes the tool window one that can't be shown in this run; its commands stay, disabled, and tell the reason. Called
     * before the layout is restored.
     */
    void turnOff(@NotNull String reason) {
        toggleAction.setEnabled(false);
        toggleAction.putValue(Action.SHORT_DESCRIPTION, reason);
    }

    boolean isOff() {
        return !toggleAction.isEnabled();
    }

    boolean isShown() {
        return host != null && host.isShown();
    }

    /**
     * Shows or hides the tool window. Showing a shown tool window brings it to front (its tab, if it shares a tab group).
     */
    void setShown(boolean shown) {
        if (host != null) {
            host.setShown(shown);
        }
        shownChanged();
    }

    /**
     * Updates the View menu toggle from the host's real state (also after changes the host made by itself).
     */
    void shownChanged() {
        toggleAction.putValue(Action.SELECTED_KEY, isShown());
    }

    /**
     * Results: the trailing (bottom) side of the document area split pane, as an Islands card, with its size in the
     * preferences.
     * <ul>
     *     <li>Whether it is shown belongs to a {@link Context} (for the Results: the active query window), so the host
     *     keeps no shown state of its own and saves none. It applies the context's state ({@link #update()}) and passes
     *     the user's choice (View menu, hide button, commands) to the context.</li>
     *     <li>Hiding keeps the card in the split pane and only makes it invisible, so theme changes ({@code FlatLaf.updateUI()})
     *     still reach it. {@link JSplitPane} gives no space to an invisible side but keeps the divider, so the divider size is 0 while hidden.</li>
     *     <li>The saved value is the card's height, not the divider location; the split pane gives extra space to the
     *     documents ({@code resizeWeight = 1}), so the results keep their height when the window grows.</li>
     *     <li>Layout (SWT {@code toggleLayout}, {@code maximize.result.panel}): the card goes below or beside (right of) the
     *     documents; the size is then its width, and switching gives it half of the area. Maximizing leaves the documents
     *     the minimum size (their tab row) and restores the earlier size when turned off; the maximized state is not saved.</li>
     * </ul>
     */
    static final class SplitHost implements Host {
        /**
         * Where the shown state of the tool window is kept.
         */
        interface Context {
            /**
             * @return whether the tool window is shown now; false while there is nothing to show it for
             */
            boolean isShown();

            /**
             * Remembers the user's choice (View menu, hide button, commands) for the current context.
             */
            void setShown(boolean shown);
        }

        private static final String PREF_SIZE_SUFFIX = ".size"; //$NON-NLS-1$
        private static final int MIN_SIZE = 50;

        private final ToolWindow toolWindow;
        private final JSplitPane splitPane;
        private final JComponent component;
        private final Context context;
        private final int defaultSize;
        private int size;
        // Size before Maximize Results, -1 while not maximized
        private int sizeBeforeMaximize = -1;

        /**
         * @param content     content with its own header (it can embed {@link ToolWindow#createHideButton()})
         * @param splitPane   split pane whose trailing side hosts the tool window
         * @param defaultSize height (or width) used until the user resizes the tool window
         * @param context     decides whether the tool window is shown
         */
        SplitHost(@NotNull ToolWindow toolWindow, @NotNull JComponent content, @NotNull JSplitPane splitPane, int defaultSize,
                  @NotNull Context context) {
            this.toolWindow = toolWindow;
            this.splitPane = splitPane;
            this.context = context;
            this.defaultSize = defaultSize;
            this.size = defaultSize;
            // Islands: the tool window is a rounded card on the main window canvas
            component = new IslandPanel(content);
            splitPane.setRightComponent(component);
            // Extra space goes to the document area, so the tool window keeps its size when the main window grows
            splitPane.setResizeWeight(1.0);
            toolWindow.setHost(this);
            update();
        }

        @Override
        public boolean isShown() {
            return component.isVisible();
        }

        @Override
        public void setShown(boolean shown) {
            context.setShown(shown);
            update();
        }

        /**
         * Shows or hides the tool window as its context says; call when the context changes (e.g. another document
         * becomes active). The size is kept while it is hidden.
         */
        void update() {
            if (context.isShown() != component.isVisible()) {
                setVisible(context.isShown());
            }
            toolWindow.shownChanged();
        }

        private void setVisible(boolean shown) {
            if (shown) {
                component.setVisible(true);
                updateDivider();
                applySize();
            } else {
                size = getCurrentSize();
                component.setVisible(false);
                updateDivider();
            }
            splitPane.revalidate();
        }

        /**
         * Window &gt; Reset Window Layout: the default size. Whether it is shown stays with the context, which the
         * caller resets first.
         */
        void reset() {
            sizeBeforeMaximize = -1;
            size = defaultSize;
            update();
            applySize();
        }

        boolean isBeside() {
            return isHorizontal();
        }

        /**
         * Puts the tool window beside (right of) the documents or below them.
         *
         * @param halve give it half of the area (a switch by the user), else keep the size (restored with the layout)
         */
        void setBeside(boolean beside, boolean halve) {
            if (beside == isHorizontal()) {
                return;
            }
            sizeBeforeMaximize = -1;
            splitPane.setOrientation(beside ? JSplitPane.HORIZONTAL_SPLIT : JSplitPane.VERTICAL_SPLIT);
            int total = beside ? splitPane.getWidth() : splitPane.getHeight();
            if (halve && total > 0) {
                size = Math.max(MIN_SIZE, (total - splitPane.getDividerSize()) / 2);
            }
            applySize();
        }

        boolean isMaximized() {
            return sizeBeforeMaximize >= 0;
        }

        /**
         * Gives the tool window all of the area but the documents' minimum, or restores its size.
         */
        void setMaximized(boolean maximized) {
            if (maximized == isMaximized()) {
                return;
            }
            if (maximized) {
                sizeBeforeMaximize = component.isVisible() ? getCurrentSize() : size;
                int total = isHorizontal() ? splitPane.getWidth() : splitPane.getHeight();
                size = Math.max(MIN_SIZE, total - splitPane.getDividerSize() - MIN_SIZE);
            } else {
                size = sizeBeforeMaximize;
                sizeBeforeMaximize = -1;
            }
            applySize();
        }

        /**
         * Reads the size from the preferences. Call before the main window is shown;
         * the size is applied by {@link #applySize()} once the split pane has its real size.
         */
        void load(@NotNull DBPPreferenceStore preferences) {
            String id = toolWindow.getId();
            // The store drops values equal to their default (BundlePreferenceStore.putInt), so the size is only
            // remembered if the declared default is the one the tool window has before the user changes it
            preferences.setDefault(id + PREF_SIZE_SUFFIX, size);
            size = Math.max(MIN_SIZE, preferences.getInt(id + PREF_SIZE_SUFFIX));
        }

        void save(@NotNull DBPPreferenceStore preferences) {
            if (component.isVisible() && !isMaximized()) {
                size = getCurrentSize();
            }
            // A maximized tool window keeps its earlier size for the next start
            preferences.setValue(toolWindow.getId() + PREF_SIZE_SUFFIX, isMaximized() ? sizeBeforeMaximize : size);
        }

        /**
         * Moves the divider so that the tool window has its remembered size, and lays out the split pane at once.
         */
        void applySize() {
            if (!component.isVisible()) {
                return;
            }
            int total = isHorizontal() ? splitPane.getWidth() : splitPane.getHeight();
            if (total <= 0) {
                return;
            }
            int location = total - splitPane.getDividerSize() - size;
            splitPane.setDividerLocation(Math.max(MIN_SIZE, Math.min(location, total - MIN_SIZE)));
            splitPane.validate();
        }

        /**
         * Divider size 0 next to the hidden card.
         */
        private void updateDivider() {
            splitPane.setDividerSize(component.isVisible() ? UIManager.getInt("SplitPane.dividerSize") : 0); //$NON-NLS-1$
        }

        private int getCurrentSize() {
            int current = isHorizontal() ? component.getWidth() : component.getHeight();
            return current >= MIN_SIZE ? current : size;
        }

        private boolean isHorizontal() {
            return splitPane.getOrientation() == JSplitPane.HORIZONTAL_SPLIT;
        }
    }
}
