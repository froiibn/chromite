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

import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.ext.h2.util.H2Utils;
import com.seizia.chromite.ext.mimer.MimerConstants;
import com.seizia.chromite.model.DBPDataSourcePermission;
import com.seizia.chromite.model.ai.AIConstants;
import com.seizia.chromite.model.ai.AIContextSettingsDataSource;
import com.seizia.chromite.model.ai.AIQueryConfirmationRule;
import com.seizia.chromite.model.ai.tools.mcp.AIMcpSettings;
import com.seizia.chromite.model.connection.DBPConnectionType;
import com.seizia.chromite.model.connection.DBPWriteHours;
import com.seizia.chromite.model.sql.SQLModelPreferences;
import com.seizia.chromite.model.sql.format.external.SQLFormatterExternal;
import com.seizia.chromite.registry.SettingsTransfer;
import com.seizia.chromite.registry.SettingsTransfer.Change;
import com.seizia.chromite.registry.SettingsTransfer.ConnectionTypeChange;
import com.seizia.chromite.registry.confirmation.ConfirmationConstants;
import com.seizia.chromite.registry.driver.DriverDescriptor;
import com.seizia.chromite.ui.swing.internal.AiMessages;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.DriverManagerMessages;
import com.seizia.chromite.ui.swing.internal.LifecycleMessages;
import com.seizia.chromite.ui.swing.internal.SettingsMessages;
import com.seizia.chromite.ui.swing.internal.SettingsTransferMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Which items of a settings file the user must choose on purpose: those that weaken a protection of this computer, and
 * drivers with files that would run here.
 *
 * 설계:
 * <ul>
 *     <li>약해지는지는 기본값이 아니라 이 PC의 지금 값과 견줘 정한다. 지금 값과 같거나 더 엄격해지는 항목은 보통 항목이다.</li>
 *     <li>설정은 키로만 본다. 같은 키를 어느 노드에 넣어도 표시를 피할 수 없게 하기 위해서다. 값은 그 설정을 읽는 코드와 같은 규칙으로 읽는다.</li>
 *     <li>프록시와 인증서 저장소는 어느 쪽이 안전한지 앱이 알 수 없으므로 바뀌면 언제나 표시한다.</li>
 *     <li>이름은 옵션 화면의 글을 다시 쓴다. 여기 없는 키는 미리 보기가 키 그대로 보인다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1177, docs/chromite/settings-transfer.md "직접 골라야 하는 항목")
 */
final class SettingsImportWarnings {

    private static final int MINUTES_OF_DAY = 24 * 60;
    // The preference is a constant of a package that the H2 bundle keeps to itself
    private static final String H2_ALLOWED_CLASSES = "h2.allowedClasses"; //$NON-NLS-1$

    private SettingsImportWarnings() {
    }

    /**
     * Marks the items of a preview.
     */
    static void mark(@NotNull List<Change> changes) throws DBException {
        for (Change change : changes) {
            String key = SettingsTransfer.getPreferenceKey(change);
            if (key != null) {
                markPreference(change, key);
            } else if (!SettingsTransfer.getNewDriverPaths(change).isEmpty()) {
                change.warn(change.getName(), change.getCurrent(), change.getImported());
            } else {
                List<String> weaker = describeWeakerTypes(SettingsTransfer.getConnectionTypeChanges(change));
                if (!weaker.isEmpty()) {
                    change.warn(SettingsMessages.types_tab, null, String.join("; ", weaker)); //$NON-NLS-1$
                }
            }
        }
    }

    /**
     * Why an item is marked.
     */
    @NotNull
    static String getReason(@NotNull Change change) {
        if (change.getSection() == SettingsTransfer.Section.DRIVERS) {
            return SettingsTransferMessages.settings_import_warning_driver;
        }
        String key = SettingsTransfer.getPreferenceKey(change);
        return key == null ? SettingsTransferMessages.settings_import_warning
            : SettingsTransferMessages.settings_import_warning + "\n" + key; //$NON-NLS-1$
    }

    private static void markPreference(@NotNull Change change, @NotNull String key) {
        String current = CommonUtils.notEmpty(change.getCurrent());
        String imported = CommonUtils.notEmpty(change.getImported());
        if (key.equals(ModelPreferences.UI_DRIVERS_GLOBAL_LIBRARIES)) {
            List<String> here = readLibraries(current);
            List<String> libraries = readLibraries(imported);
            if (!here.containsAll(libraries)) {
                change.warn(DriverManagerMessages.driverglobal_title, String.join(", ", here), String.join(", ", libraries)); //$NON-NLS-1$ //$NON-NLS-2$
            }
            return;
        }
        if (key.equals(H2_ALLOWED_CLASSES)) {
            // The present list from the H2 bundle: it sets its default only when it is used
            List<String> allowed = H2Utils.getUserAllowedClasses();
            if (allowsMoreClasses(allowed, imported)) {
                change.warn(join(SettingsMessages.h2_tab, SettingsMessages.h2_allowed_classes), String.join(",", allowed), imported); //$NON-NLS-1$
            }
            return;
        }
        String name = getWeakerName(key, current, imported);
        if (name != null) {
            change.warn(name, getValueText(key, current), getValueText(key, imported));
        }
    }

    /**
     * A value as the options say it: the stored words of a question ("always") would read as the opposite.
     */
    @NotNull
    private static String getValueText(@NotNull String key, @NotNull String value) {
        if (key.startsWith(ConfirmationConstants.CONFIRM_PREF_KEY_PREFIX)) {
            return getSwitchText(ConfirmationAnswers.isAskingAnswer(value));
        }
        if (key.startsWith(DriverDescriptor.LICENSE_ACCEPT_KEY)) {
            return getSwitchText(!value.isEmpty());
        }
        if (isAiRule(key)) {
            return AiOptionsPage.describeStatementRule(getRule(value));
        }
        return "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value) ? getSwitchText(Boolean.parseBoolean(value)) : value; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static String getSwitchText(boolean on) {
        return on ? SettingsTransferMessages.settings_import_on : SettingsTransferMessages.settings_import_off;
    }

    private static boolean isAiRule(@NotNull String key) {
        return switch (key) {
            case AIConstants.AI_CONFIRM_SQL, AIConstants.AI_CONFIRM_DML, AIConstants.AI_CONFIRM_DDL, AIConstants.AI_CONFIRM_OTHER -> true;
            default -> false;
        };
    }

    /**
     * The name of a setting that gets weaker, or null for an ordinary item.
     */
    @Nullable
    private static String getWeakerName(@NotNull String key, @NotNull String current, @NotNull String imported) {
        boolean turnedOn = Boolean.parseBoolean(imported) && !Boolean.parseBoolean(current);
        boolean turnedOff = !Boolean.parseBoolean(imported) && Boolean.parseBoolean(current);
        if (key.startsWith(ConfirmationConstants.CONFIRM_PREF_KEY_PREFIX)) {
            return ConfirmationAnswers.isAskingAnswer(current) && !ConfirmationAnswers.isAskingAnswer(imported) ? getConfirmationName(key) : null;
        }
        if (key.startsWith(MimerConstants.PREF_DROP_CASCADE_CONFIRM_PREFIX)) {
            return turnedOn ? join(SettingsMessages.mimer_tab, join(SettingsMessages.mimer_section_cascade,
                key.substring(MimerConstants.PREF_DROP_CASCADE_CONFIRM_PREFIX.length()))) : null;
        }
        if (key.startsWith(DriverDescriptor.LICENSE_ACCEPT_KEY)) {
            // Any text is an accepted license
            return current.isEmpty() && !imported.isEmpty()
                ? NLS.bind(SettingsTransferMessages.settings_import_item_license, key.substring(DriverDescriptor.LICENSE_ACCEPT_KEY.length())) : null;
        }
        if (key.endsWith(AIContextSettingsDataSource.AI_META_TRANSFER_CONFIRMED)) {
            return turnedOn ? SettingsTransferMessages.settings_import_item_ai_schema : null;
        }
        if (isAiRule(key)) {
            return getStrictness(getRule(imported)) < getStrictness(getRule(current))
                ? join(AiMessages.ai_options_command, AiOptionsPage.describeStatementKind(key)) : null;
        }
        return switch (key) {
            case ModelPreferences.CONNECTION_SANITIZE_DRIVER_PROPERTIES -> turnedOff ? SettingsMessages.conn_sanitize : null;
            case ModelPreferences.CONNECTION_SHELL_AUTH_MODEL_ENABLED -> turnedOn ? SettingsTransferMessages.settings_import_item_shell_auth : null;
            case ModelPreferences.PROP_USE_WIN_TRUST_STORE_TYPE -> SettingsMessages.conn_win_trust_store;
            case ModelPreferences.UI_PROXY_HOST -> join(SettingsMessages.drivers_section_proxy, SettingsMessages.drivers_proxy_host);
            case ModelPreferences.UI_PROXY_PORT -> join(SettingsMessages.drivers_section_proxy, SettingsMessages.drivers_proxy_port);
            case ModelPreferences.UI_PROXY_USER -> join(SettingsMessages.drivers_section_proxy, SettingsMessages.drivers_proxy_user);
            case ResultSetGrid.PREF_CONFIRM_BEFORE_SAVE -> turnedOff ? CoreMessages.options_confirm_before_save : null;
            case AIMcpSettings.PREF_ENABLED -> turnedOn ? AiMessages.ai_mcp_enable : null;
            case SQLModelPreferences.SQL_FORMAT_FORMATTER -> SQLFormatterExternal.FORMATTER_ID.equalsIgnoreCase(imported)
                ? SettingsTransferMessages.settings_import_item_formatter : null;
            case ModelPreferences.SQL_FORMAT_EXTERNAL_CMD -> imported.isBlank() ? null : SettingsTransferMessages.settings_import_item_formatter_program;
            default -> null;
        };
    }

    @NotNull
    private static String getConfirmationName(@NotNull String key) {
        return switch (key) {
            case ConfirmationConstants.CONFIRM_DANGER_SQL_KEY -> CoreMessages.options_confirm_dangerous_sql;
            case ConfirmationConstants.CONFIRM_DROP_SQL_KEY -> CoreMessages.options_confirm_drop_sql;
            default -> key.equals(ConfirmationAnswers.EXIT) ? CoreMessages.options_confirm_exit
                : key.equals(ConfirmationAnswers.DRIVER_DOWNLOAD) ? CoreMessages.options_confirm_driver_download
                : join(CoreMessages.options_confirmations, key.substring(ConfirmationConstants.CONFIRM_PREF_KEY_PREFIX.length()));
        };
    }

    @NotNull
    private static String join(@NotNull String group, @NotNull String name) {
        return group + ": " + name; //$NON-NLS-1$
    }

    /**
     * The paths of the global libraries (each URL encoded, separated by '|').
     */
    @NotNull
    private static List<String> readLibraries(@NotNull String value) {
        List<String> paths = new ArrayList<>();
        for (String path : CommonUtils.splitString(value, '|')) {
            try {
                paths.add(URLDecoder.decode(path, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                paths.add(path);
            }
        }
        return paths;
    }

    /**
     * Whether a class of the new list is not allowed by the present one. A name that ends with '*' stands for all that start with it.
     */
    private static boolean allowsMoreClasses(@NotNull List<String> allowed, @NotNull String imported) {
        return CommonUtils.splitString(imported, ',').stream().anyMatch(name -> allowed.stream().noneMatch(entry ->
            entry.endsWith("*") ? name.startsWith(entry.substring(0, entry.length() - 1)) : name.equals(entry))); //$NON-NLS-1$
    }

    @NotNull
    private static AIQueryConfirmationRule getRule(@NotNull String value) {
        return CommonUtils.valueOf(AIQueryConfirmationRule.class, value, AIQueryConfirmationRule.CONFIRM);
    }

    private static int getStrictness(@NotNull AIQueryConfirmationRule rule) {
        return switch (rule) {
            case EXECUTE -> 0;
            case DISABLE_AUTOCOMMIT -> 1;
            case CONFIRM -> 2;
        };
    }

    /**
     * One line for each connection type that protects less with the file.
     */
    @NotNull
    private static List<String> describeWeakerTypes(@NotNull List<ConnectionTypeChange> types) {
        List<String> lines = new ArrayList<>();
        for (ConnectionTypeChange type : types) {
            DBPConnectionType imported = type.imported() == null ? DBPConnectionType.DEFAULT_TYPE : type.imported();
            List<String> weaker = describeWeaker(type.current(), imported);
            if (!weaker.isEmpty()) {
                String name = type.current().getName();
                lines.add((type.imported() == null ? NLS.bind(SettingsTransferMessages.settings_import_type_missing, name) : name)
                    + " - " + String.join(", ", weaker)); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        return lines;
    }

    @NotNull
    private static List<String> describeWeaker(@NotNull DBPConnectionType current, @NotNull DBPConnectionType imported) {
        List<String> weaker = new ArrayList<>();
        if (!current.isAutocommit() && imported.isAutocommit()) {
            weaker.add(join(SettingsMessages.types_auto_commit, SettingsTransferMessages.settings_import_on));
        }
        // Says nothing on a type with manual commit
        if (current.isAutocommit() && imported.isAutocommit()) {
            addTurnedOff(weaker, LifecycleMessages.smart_commit, current.isSmartCommit(), imported.isSmartCommit());
        }
        addTurnedOff(weaker, SettingsMessages.types_confirm_execute, current.isConfirmExecute(), imported.isConfirmExecute());
        addTurnedOff(weaker, SettingsMessages.types_confirm_data_change, current.isConfirmDataChange(), imported.isConfirmDataChange());
        addTurnedOff(weaker, SettingsMessages.types_type_name, current.isTypeNameBeforeWrites(), imported.isTypeNameBeforeWrites());
        addTurnedOff(weaker, SettingsMessages.types_new_read_only, current.isNewConnectionsReadOnly(), imported.isNewConnectionsReadOnly());
        DBPWriteHours hours = current.getWriteHours();
        if (hours != null) {
            DBPWriteHours importedHours = imported.getWriteHours();
            if (importedHours == null) {
                addTurnedOff(weaker, SettingsMessages.types_write_hours, true, false);
            } else if (allowsMoreTime(hours, importedHours)) {
                weaker.add(join(SettingsMessages.types_write_hours, importedHours.toString()));
            }
        }
        for (DBPDataSourcePermission permission : current.getModifyPermission()) {
            addTurnedOff(weaker, permission.getLabel(), true, imported.getModifyPermission().contains(permission));
        }
        return weaker;
    }

    private static void addTurnedOff(@NotNull List<String> weaker, @NotNull String name, boolean current, boolean imported) {
        if (current && !imported) {
            weaker.add(join(name, SettingsTransferMessages.settings_import_off));
        }
    }

    private static boolean allowsMoreTime(@NotNull DBPWriteHours current, @NotNull DBPWriteHours imported) {
        for (int minute = 0; minute < MINUTES_OF_DAY; minute++) {
            LocalTime time = LocalTime.MIDNIGHT.plusMinutes(minute);
            if (imported.contains(time) && !current.contains(time)) {
                return true;
            }
        }
        return false;
    }
}
