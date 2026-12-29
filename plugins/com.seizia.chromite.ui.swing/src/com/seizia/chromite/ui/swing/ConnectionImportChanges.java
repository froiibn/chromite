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

import com.seizia.chromite.registry.ConnectionComparison;
import com.seizia.chromite.registry.ConnectionComparison.Change;
import com.seizia.chromite.registry.ConnectionTransfer.ImportEntry;
import com.seizia.chromite.registry.RegistryConstants;
import com.seizia.chromite.registry.network.NetworkHandlerDescriptor;
import com.seizia.chromite.registry.network.NetworkHandlerRegistry;
import com.seizia.chromite.ui.swing.internal.ConnectionTransferMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * How the import preview says what "Replace" changes in an existing connection.
 *
 * 설계: 칸에는 바뀌는 항목의 이름만, 도구 설명에는 항목마다 지금 값과 파일의 값을 쓴다. 이름을 정해 두지 않은 항목은 "기타 설정"이고
 * 도구 설명에 저장 파일의 이름이 보인다. 빼면 "변경 없음"으로 읽힌다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1164, docs/chromite/connection-transfer.md "기존 연결과 비교")
 */
final class ConnectionImportChanges {

    private ConnectionImportChanges() {
    }

    /**
     * The names of what changes, each one once.
     */
    @NotNull
    static String getText(@NotNull List<Change> changes) {
        if (changes.isEmpty()) {
            return ConnectionTransferMessages.transfer_import_unchanged;
        }
        Set<String> names = new LinkedHashSet<>();
        changes.forEach(change -> names.add(getGroupName(change.path())));
        return NLS.bind(ConnectionTransferMessages.transfer_import_changed, HiddenCharacters.escape(String.join(", ", names))); //$NON-NLS-1$
    }

    /**
     * The changes of a server under its name, and whether a saved password goes with them; null if there is nothing.
     */
    @Nullable
    static String getTip(@NotNull ImportEntry entry) {
        List<Change> changes = entry.getChanges();
        if (changes == null || changes.isEmpty() && !entry.isPasswordRemoved()) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        lines.add(HiddenCharacters.escape(entry.getName()));
        for (Change change : changes) {
            String text = change.hidden() ? ConnectionTransferMessages.transfer_import_change_hidden
                : getValue(change, change.oldValue()) + " → " + getValue(change, change.newValue()); //$NON-NLS-1$
            ConnectionImportDialog.addText(lines, HiddenCharacters.escape(getName(change.path())), text);
        }
        if (entry.isPasswordRemoved()) {
            lines.add(ConnectionTransferMessages.transfer_import_password_removed);
        }
        return ConnectionImportDialog.getTip(lines);
    }

    @NotNull
    private static String getValue(@NotNull Change change, @Nullable String value) {
        if (value == null) {
            return ConnectionTransferMessages.transfer_import_change_none;
        }
        // The value of a driver property is what the driver reads
        if (change.path().getFirst().equals(RegistryConstants.TAG_PROPERTIES)) {
            return value;
        }
        return switch (value) {
            case "true" -> ConnectionTransferMessages.transfer_import_change_on; //$NON-NLS-1$
            case "false" -> ConnectionTransferMessages.transfer_import_change_off; //$NON-NLS-1$
            default -> value;
        };
    }

    @NotNull
    private static String getName(@NotNull List<String> path) {
        String group = getGroupName(path);
        String name = path.getLast();
        if (path.getFirst().equals(RegistryConstants.TAG_HANDLERS) && path.size() > 2) {
            // The last one is enough: the same names are not used twice in a handler
            String text = getGroupName(List.of(name));
            boolean known = !name.equals(RegistryConstants.ATTR_TYPE) && !text.equals(ConnectionTransferMessages.transfer_import_change_other);
            return group + " " + (known ? text : name); //$NON-NLS-1$
        }
        boolean other = group.equals(ConnectionTransferMessages.transfer_import_change_other);
        List<String> names = path.subList(other ? 0 : 1, path.size());
        return names.isEmpty() ? group : group + " " + String.join(" / ", names); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The name of a setting, or of the settings that it belongs to.
     */
    @NotNull
    private static String getGroupName(@NotNull List<String> path) {
        String name = path.getFirst();
        return switch (name) {
            case ConnectionComparison.NAME -> ConnectionTransferMessages.transfer_import_column_name;
            case ConnectionComparison.DRIVER -> ConnectionTransferMessages.transfer_import_column_driver;
            case ConnectionComparison.USER -> ConnectionTransferMessages.transfer_import_column_user;
            case ConnectionComparison.PASSWORD -> ConnectionTransferMessages.transfer_import_column_passwords;
            case ConnectionComparison.VIRTUAL_MODEL -> ConnectionTransferMessages.transfer_import_change_virtual_model;
            case RegistryConstants.ATTR_SAVE_PASSWORD -> ConnectionTransferMessages.transfer_import_change_save_password;
            case RegistryConstants.ATTR_HOST -> ConnectionTransferMessages.transfer_import_column_host;
            case RegistryConstants.ATTR_PORT -> ConnectionTransferMessages.transfer_import_change_port;
            case RegistryConstants.ATTR_DATABASE -> ConnectionTransferMessages.transfer_import_change_database;
            case RegistryConstants.ATTR_URL -> "URL"; //$NON-NLS-1$
            case RegistryConstants.ATTR_CONFIGURATION_TYPE -> ConnectionTransferMessages.transfer_import_change_by;
            case "virtual-model-id" -> ConnectionTransferMessages.transfer_import_change_virtual_model; //$NON-NLS-1$
            case RegistryConstants.ATTR_TYPE -> ConnectionTransferMessages.transfer_import_change_type;
            case RegistryConstants.TAG_DESCRIPTION -> ConnectionTransferMessages.transfer_import_change_description;
            case RegistryConstants.ATTR_COLOR -> ConnectionTransferMessages.transfer_import_change_color;
            case RegistryConstants.ATTR_READ_ONLY -> ConnectionTransferMessages.transfer_import_change_read_only;
            case RegistryConstants.ATTR_AUTH_MODEL -> ConnectionTransferMessages.transfer_import_change_auth;
            case "config-profile" -> ConnectionTransferMessages.transfer_import_change_profile; //$NON-NLS-1$
            case RegistryConstants.TAG_PROPERTIES -> ConnectionTransferMessages.transfer_import_change_properties;
            case RegistryConstants.TAG_BOOTSTRAP -> ConnectionTransferMessages.transfer_import_change_bootstrap;
            case RegistryConstants.TAG_EVENTS -> ConnectionTransferMessages.transfer_import_change_events;
            case RegistryConstants.TAG_FILTERS -> ConnectionTransferMessages.transfer_import_change_filters;
            case RegistryConstants.TAG_HANDLERS -> {
                NetworkHandlerDescriptor handler = path.size() < 2 ? null : NetworkHandlerRegistry.getInstance().getDescriptor(path.get(1));
                yield handler == null ? path.get(path.size() < 2 ? 0 : 1) : handler.getLabel();
            }
            default -> ConnectionTransferMessages.transfer_import_change_other;
        };
    }
}
