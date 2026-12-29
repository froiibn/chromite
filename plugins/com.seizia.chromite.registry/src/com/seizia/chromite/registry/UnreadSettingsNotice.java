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
package com.seizia.chromite.registry;

import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.registry.driver.DriverDescriptorSerializerLegacy;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.registry.task.TaskConstants;
import com.seizia.chromite.registry.task.TaskManagerImpl;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.UnreadFiles;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Tells at the start which settings files can't be read.
 *
 * 설계: 읽지 못한 파일은 저장할 때에야 알려졌다. 저장하지 않으면 예약한 작업이 돌지 않는 것도, 드라이버와 프로필이 빠진 것도 알 수 없다. 창마다 따로
 * 띄우지 않고 한 번에 모두 적는다. 연결 파일은 연결마다 읽으므로 {@link DataSourceRegistry#showDamagedConnections}가 따로 알린다. 작업은 예약이
 * 도는 활성 프로젝트의 것만 본다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1262, docs/chromite/settings-files.md "읽지 못했을 때")
 * - 2026-12-29 이때까지 읽은 다른 설정 파일({@link UnreadFiles})도 함께 알림 (작업 1281)
 */
public final class UnreadSettingsNotice {

    private UnreadSettingsNotice() {
    }

    public static void show() {
        List<String> files = new ArrayList<>();
        DataSourceProviderRegistry providers = DataSourceProviderRegistry.getInstance();
        if (providers.isDriversUnread()) {
            files.add(describe(RegistryMessages.drivers_title, DriverDescriptorSerializerLegacy.DRIVERS_FILE_NAME));
        }
        if (providers.isConnectionTypesUnread()) {
            files.add(describe(RegistryMessages.connection_types_title, RegistryConstants.CONNECTION_TYPES_FILE_NAME));
        }
        if (DBWorkbench.getPlatform().getNetworkProfiles().getReadError() != null) {
            files.add(describe(RegistryMessages.network_profiles_title, GlobalNetworkProfileManager.CONFIG_FILE_NAME));
        }
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        TaskManagerImpl tasks = project != null && project.getTaskManager() instanceof TaskManagerImpl manager ? manager : null;
        boolean tasksUnread = tasks != null && tasks.isUnread();
        if (tasksUnread) {
            files.add(describe(RegistryMessages.tasks_title, TaskConstants.CONFIG_FILE));
        }

        files.addAll(UnreadFiles.getDescriptions());

        List<String> message = new ArrayList<>();
        if (!files.isEmpty()) {
            message.add(NLS.bind(ModelMessages.settings_unread, String.join(", ", files))); //$NON-NLS-1$
        }
        if (tasksUnread) {
            message.add(RegistryMessages.settings_unread_schedules);
        }
        if (tasks != null && !tasks.getUnreadTaskNames().isEmpty()) {
            message.add(NLS.bind(RegistryMessages.tasks_damaged, DataSourceRegistry.joinNames(tasks.getUnreadTaskNames())));
        }
        if (!message.isEmpty()) {
            DBWorkbench.getPlatformUI().showWarningMessageBox(ModelMessages.settings_unread_title,
                String.join("\n\n", message)); //$NON-NLS-1$
        }
    }

    @NotNull
    private static String describe(@NotNull String title, @NotNull String file) {
        return title + " (" + file + ")"; //$NON-NLS-1$ //$NON-NLS-2$
    }
}
