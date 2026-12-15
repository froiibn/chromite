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

import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.SettingsMessages;
import org.jkiss.code.NotNull;

import javax.swing.*;
import java.awt.*;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tools &gt; Options &gt; PostgreSQL: the values a new PostgreSQL connection starts with (SWT {@code PrefPagePostgreSQL}).
 *
 * 설계:
 * <ul>
 *     <li>모든 값은 PostgreSQL 연결의 공급자 속성이다(모든 DB 보기, 템플릿 DB, 연결할 수 없는 DB, DB 통계, 모든 데이터 형식 읽기, 키를 열과 함께
 *     읽기, 옛 시간대 바꾸기). 모델은 연결의 값만 읽는다. SWT 연결 화면은 연결에 값이 없으면 전역 값을 보이고 저장할 때 모두 연결에 썼다. 그래서
 *     전역 값은 새 연결이 처음 갖는 값이었다. 여기서도 연결 대화상자가 새 PostgreSQL 연결의 Provider Properties 표를 이 값으로 채우고
 *     ({@link #seedNewConnection}), 저장하면 연결의 값이 된다. 이미 있는 연결은 이 페이지로 바뀌지 않는다.</li>
 *     <li>저장 키는 SWT와 같이 공급자 속성 ID를 플랫폼 저장소에 쓴다. 이 일곱 키는 모델이 플랫폼 저장소에서 읽지 않는다.</li>
 *     <li>SWT 페이지의 {@code $$}·{@code $tag$} 처리는 두지 않는다: 모델이 연결에 값이 없을 때 플랫폼 저장소의 같은 키를 읽어
 *     ({@code PostgreDialect.extendRules}) 값이 없는 기존 연결이 바뀌고, 2026-11-08 사용자 결정 5가 전역 기본값을 두지 않기로 했다
 *     (docs/chromite/swing-options.md "다음 작업" 13). 연결마다 Provider Properties 표에서 바꾼다.</li>
 *     <li>SWT처럼 GaussDB·Kingbase 같은 다른 공급자의 드라이버에는 채우지 않는다(그 공급자는 기본값이 다르다).</li>
 *     <li>템플릿 DB와 연결할 수 없는 DB는 모든 DB 보기에서만 효과가 있어(모델이 DB 목록을 읽을 때만 봄), 그것이 꺼지면 끄고 잠근다(SWT와 같음).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 365, docs/chromite/swing-options.md "PostgreSQL과 H2 (#365)")
 */
final class PostgreSQLOptionsPage extends SettingsPage {

    private static final String PROVIDER_POSTGRESQL = "postgresql"; //$NON-NLS-1$

    // Provider property ID (also the key of the global value) -> check box, in the page's order
    private final Map<String, JCheckBox> boxes = new LinkedHashMap<>();
    private final JCheckBox showNonDefaultBox;
    private final JCheckBox showTemplatesBox;
    private final JCheckBox showUnavailableBox;

    PostgreSQLOptionsPage() {
        showNonDefaultBox = addBox(PostgreConstants.PROP_SHOW_NON_DEFAULT_DB, SettingsMessages.postgresql_show_non_default);
        showTemplatesBox = addBox(PostgreConstants.PROP_SHOW_TEMPLATES_DB, SettingsMessages.postgresql_show_templates);
        showUnavailableBox = addBox(PostgreConstants.PROP_SHOW_UNAVAILABLE_DB, SettingsMessages.postgresql_show_unavailable);
        addBox(PostgreConstants.PROP_SHOW_DATABASE_STATISTICS, SettingsMessages.postgresql_show_statistics);
        addBox(PostgreConstants.PROP_READ_ALL_DATA_TYPES, SettingsMessages.postgresql_read_all_types);
        addBox(PostgreConstants.PROP_READ_KEYS_WITH_COLUMNS, SettingsMessages.postgresql_read_keys_with_columns);
        addBox(PostgreConstants.PROP_REPLACE_LEGACY_TIMEZONE, SettingsMessages.postgresql_replace_legacy_timezone);
        showNonDefaultBox.addActionListener(e -> updateEnablement());

        JPanel form = new JPanel(new GridBagLayout());
        int row = OptionsDialog.addSection(form, 0, SettingsMessages.postgresql_section_new_connections);
        for (JCheckBox box : boxes.values()) {
            row = OptionsDialog.addRow(form, row, null, box, null);
        }
        add(OptionsDialog.wrapPage(form), BorderLayout.CENTER);
        load(DBWorkbench.getPlatform().getPreferenceStore());
    }

    @NotNull
    private JCheckBox addBox(@NotNull String propertyId, @NotNull String label) {
        JCheckBox box = new JCheckBox(label);
        boxes.put(propertyId, box);
        return box;
    }

    /**
     * Puts the page's values into the provider properties of a new connection of the PostgreSQL provider, for the properties the
     * connection does not have yet (SWT {@code PostgreConnectionPage}/{@code PostgreConnectionPageAdvanced.loadSettings}).
     */
    static void seedNewConnection(@NotNull DBPDriver driver, @NotNull Map<String, Object> providerProperties) {
        if (!PROVIDER_POSTGRESQL.equals(driver.getProviderId())) {
            return;
        }
        DBPPreferenceStore store = DBWorkbench.getPlatform().getPreferenceStore();
        for (String propertyId : getPropertyIds()) {
            providerProperties.putIfAbsent(propertyId, String.valueOf(store.getBoolean(propertyId)));
        }
    }

    @NotNull
    private static Collection<String> getPropertyIds() {
        return List.of(PostgreConstants.PROP_SHOW_NON_DEFAULT_DB, PostgreConstants.PROP_SHOW_TEMPLATES_DB,
            PostgreConstants.PROP_SHOW_UNAVAILABLE_DB, PostgreConstants.PROP_SHOW_DATABASE_STATISTICS,
            PostgreConstants.PROP_READ_ALL_DATA_TYPES, PostgreConstants.PROP_READ_KEYS_WITH_COLUMNS,
            PostgreConstants.PROP_REPLACE_LEGACY_TIMEZONE);
    }

    @NotNull
    @Override
    String getTitle() {
        return SettingsMessages.postgresql_tab;
    }

    @NotNull
    @Override
    Collection<String> getKeys() {
        return getPropertyIds();
    }

    @Override
    void load(@NotNull DBPPreferenceStore store) {
        boxes.forEach((propertyId, box) -> box.setSelected(store.getBoolean(propertyId)));
        updateEnablement();
    }

    @Override
    void save(@NotNull Writer writer) {
        boxes.forEach((propertyId, box) -> writer.setBoolean(propertyId, box.isSelected()));
    }

    @Override
    void updateEnablement() {
        boolean all = showNonDefaultBox.isEnabled() && showNonDefaultBox.isSelected();
        if (!all) {
            showTemplatesBox.setSelected(false);
            showUnavailableBox.setSelected(false);
        }
        showTemplatesBox.setEnabled(all);
        showUnavailableBox.setEnabled(all);
    }
}
