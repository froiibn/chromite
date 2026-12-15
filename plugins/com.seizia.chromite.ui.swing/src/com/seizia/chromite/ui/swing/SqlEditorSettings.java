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

import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.PrefUtils;
import org.jkiss.code.NotNull;

import java.awt.*;

/**
 * Code editing settings of the SQL text areas (Options &gt; Editor &gt; Code Editing): closing quotes and brackets,
 * tab width, spaces for tabs and folding.
 *
 * 설계: SWT 편집기의 "코드 편집" 설정({@code PrefPageSQLCodeEditing}, {@code SQLEditorPreferencesInitializer})을 옮겼다.
 * 따옴표·괄호·접기 키는 SWT와 같은 이름({@code SQLEditor.closeSingleQuotes} 등)이고, 탭 너비와 공백 탭은 SWT에서 Eclipse 글 편집기
 * 공통 설정이라 앱 설정 키를 새로 둔다. 기본값은 오늘의 편집기 동작이다: 따옴표 닫기 켬(RSyntaxTextArea가 이미 닫았다), 괄호 닫기 끔
 * (SWT 기본값은 켬이었지만 지금까지 Swing 편집기는 닫지 않았다), 탭 너비 4, 탭 문자, 접기 켬. 따옴표·괄호 설정은 글자를 칠 때마다
 * 읽고({@link SqlSymbolInserter}), 탭과 접기는 편집 영역을 만들 때와 설정을 바꿀 때 모든 창의 편집 영역에 적용한다({@link #applyToAll}).
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: 따옴표·괄호 자동 닫기, 탭 너비, 공백 탭, 접기 켜기·끄기 (작업 412, SWT 대조 B-S45·S31,
 *   docs/chromite/swing-sql-editor-ergonomics.md "코드 편집 설정")
 */
final class SqlEditorSettings {

    static final String PREF_CLOSE_SINGLE_QUOTES = "SQLEditor.closeSingleQuotes"; //$NON-NLS-1$
    static final String PREF_CLOSE_DOUBLE_QUOTES = "SQLEditor.closeDoubleQuotes"; //$NON-NLS-1$
    static final String PREF_CLOSE_BRACKETS = "SQLEditor.closeBrackets"; //$NON-NLS-1$
    static final String PREF_FOLDING = "SQLEditor.Folding.enabled"; //$NON-NLS-1$
    static final String PREF_TAB_WIDTH = "sqlEditor.tabWidth"; //$NON-NLS-1$
    static final String PREF_SPACES_FOR_TABS = "sqlEditor.spacesForTabs"; //$NON-NLS-1$

    static final int DEFAULT_TAB_WIDTH = 4;
    static final int MIN_TAB_WIDTH = 1;
    static final int MAX_TAB_WIDTH = 16;

    // The defaults go into the store once: it drops a value equal to its default, so a key without a registered default
    // would read as unset after it was turned off
    private static volatile boolean defaultsSet;

    private SqlEditorSettings() {
    }

    static boolean isCloseSingleQuotes() {
        return getPreferences().getBoolean(PREF_CLOSE_SINGLE_QUOTES);
    }

    static void setCloseSingleQuotes(boolean close) {
        setBoolean(PREF_CLOSE_SINGLE_QUOTES, close);
    }

    static boolean isCloseDoubleQuotes() {
        return getPreferences().getBoolean(PREF_CLOSE_DOUBLE_QUOTES);
    }

    static void setCloseDoubleQuotes(boolean close) {
        setBoolean(PREF_CLOSE_DOUBLE_QUOTES, close);
    }

    static boolean isCloseBrackets() {
        return getPreferences().getBoolean(PREF_CLOSE_BRACKETS);
    }

    static void setCloseBrackets(boolean close) {
        setBoolean(PREF_CLOSE_BRACKETS, close);
    }

    static boolean isFolding() {
        return getPreferences().getBoolean(PREF_FOLDING);
    }

    static void setFolding(boolean folding) {
        setBoolean(PREF_FOLDING, folding);
        applyToAll();
    }

    static boolean isSpacesForTabs() {
        return getPreferences().getBoolean(PREF_SPACES_FOR_TABS);
    }

    static void setSpacesForTabs(boolean spaces) {
        setBoolean(PREF_SPACES_FOR_TABS, spaces);
        applyToAll();
    }

    static int getTabWidth() {
        return Math.clamp(getPreferences().getInt(PREF_TAB_WIDTH), MIN_TAB_WIDTH, MAX_TAB_WIDTH);
    }

    static void saveTabWidth(int width) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_TAB_WIDTH, Math.clamp(width, MIN_TAB_WIDTH, MAX_TAB_WIDTH));
        PrefUtils.savePreferenceStore(preferences);
        applyToAll();
    }

    /**
     * Applies the tab and folding settings to a text area (only what differs: turning folding on parses the text again).
     */
    static void apply(@NotNull SqlEditorPanel.SqlTextArea textArea) {
        int tabWidth = getTabWidth();
        if (textArea.getTabSize() != tabWidth) {
            textArea.setTabSize(tabWidth);
        }
        textArea.setTabsEmulated(isSpacesForTabs());
        boolean folding = isFolding();
        if (textArea.isCodeFoldingEnabled() != folding) {
            textArea.setCodeFoldingEnabled(folding);
        }
    }

    /**
     * Applies the settings to every SQL text area of every window (query windows, DDL tabs, dialogs).
     */
    static void applyToAll() {
        for (Window window : Window.getWindows()) {
            applyToAll(window);
        }
    }

    private static void applyToAll(@NotNull Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof SqlEditorPanel.SqlTextArea textArea) {
                apply(textArea);
            } else if (child instanceof Container childContainer) {
                applyToAll(childContainer);
            }
        }
    }


    private static void setBoolean(@NotNull String key, boolean value) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(key, value);
        PrefUtils.savePreferenceStore(preferences);
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        DBPPreferenceStore preferences = DBWorkbench.getPlatform().getPreferenceStore();
        if (!defaultsSet) {
            PrefUtils.setDefaultPreferenceValue(preferences, PREF_CLOSE_SINGLE_QUOTES, true);
            PrefUtils.setDefaultPreferenceValue(preferences, PREF_CLOSE_DOUBLE_QUOTES, true);
            PrefUtils.setDefaultPreferenceValue(preferences, PREF_CLOSE_BRACKETS, false);
            PrefUtils.setDefaultPreferenceValue(preferences, PREF_FOLDING, true);
            PrefUtils.setDefaultPreferenceValue(preferences, PREF_TAB_WIDTH, DEFAULT_TAB_WIDTH);
            PrefUtils.setDefaultPreferenceValue(preferences, PREF_SPACES_FOR_TABS, false);
            defaultsSet = true;
        }
        return preferences;
    }
}
