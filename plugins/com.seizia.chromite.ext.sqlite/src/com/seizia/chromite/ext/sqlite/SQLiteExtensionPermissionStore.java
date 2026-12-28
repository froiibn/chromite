/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.sqlite;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.preferences.ApprovalFingerprint;
import com.seizia.chromite.model.preferences.ConfirmedActionsStore;
import com.seizia.chromite.runtime.DBWorkbench;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * What the user allowed to load native extensions: a connection with the settings it had then.
 *
 * 설계: 설정에는 비밀번호가 든 URL이 있을 수 있어, 파일에는 키로 만든 지문({@link ApprovalFingerprint})만 적는다. 보안 저장소를 쓸 수 없으면
 * 기억하지 않고 매번 묻는다. 키 없이 만든 예전 항목은 더 쓰지 않으므로 처음 확인할 때 모두 지운다.
 *
 * 변경 이력:
 * - 2026-12-29 지문을 보안 저장소의 키로 만듦(작업 1185, docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 */
public final class SQLiteExtensionPermissionStore {
    private static final Log log = Log.getLog(SQLiteExtensionPermissionStore.class);

    private static final String PERMISSIONS_FILE_NAME = "sqlite-extension-permissions.json";
    private static final int MAX_TEMPORARY_PERMISSIONS = 100;
    // Tells the entries from those of earlier versions, whose fingerprint has no key
    private static final String FINGERPRINT_PREFIX = "hmac:";
    private static SQLiteExtensionPermissionStore instance;

    private final ConfirmedActionsStore actions;
    private final UnaryOperator<String> fingerprints;
    private final Map<String, String> temporaryPermissions = new LinkedHashMap<>();

    /**
     * @param fingerprints makes the fingerprint for the file; null if approvals can't be remembered
     */
    SQLiteExtensionPermissionStore(@NotNull Path path, @NotNull UnaryOperator<String> fingerprints) {
        this.actions = new ConfirmedActionsStore(path);
        this.fingerprints = fingerprints;
        try {
            actions.removeIf(action -> !action.contains(":" + FINGERPRINT_PREFIX));
        } catch (DBException e) {
            // They do not count anyway; a file that can't be read is reported when an approval is looked for
            log.warn("Can't remove SQLite extension permissions of earlier versions", e);
        }
    }

    @NotNull
    public static synchronized SQLiteExtensionPermissionStore getInstance() {
        if (instance == null) {
            instance = new SQLiteExtensionPermissionStore(
                DBWorkbench.getPlatform().getGlobalConfigurationFile(PERMISSIONS_FILE_NAME), ApprovalFingerprint::of);
        }
        return instance;
    }

    public synchronized boolean isApproved(@NotNull SQLiteExtensionSettings settings) throws DBException {
        if (!settings.enabled()) {
            return false;
        }
        if (settings.temporary() && settings.fingerprint().equals(temporaryPermissions.get(settings.temporaryKey()))) {
            return true;
        }
        String approval = approval(settings);
        return approval != null && actions.contains(approval);
    }

    public synchronized void approve(@NotNull SQLiteExtensionSettings settings) throws DBException {
        if (!settings.enabled()) {
            revoke(settings);
        } else if (settings.temporary()) {
            temporaryPermissions.put(settings.temporaryKey(), settings.fingerprint());
            if (temporaryPermissions.size() > MAX_TEMPORARY_PERMISSIONS) {
                temporaryPermissions.remove(temporaryPermissions.keySet().iterator().next());
            }
        } else {
            // Without the key the approval counts for this time only; what was remembered before stays
            String approval = approval(settings);
            if (approval != null) {
                actions.replaceWithPrefix(settings.connectionKey() + ":", approval);
            }
        }
    }

    public synchronized void invalidate(@NotNull SQLiteExtensionSettings settings) throws DBException {
        // Without the key nothing tells whether the settings are the approved ones
        if (approval(settings) != null && !isApproved(settings)) {
            revoke(settings);
        }
    }

    public synchronized void revoke(@NotNull SQLiteExtensionSettings settings) throws DBException {
        if (settings.temporary()) {
            temporaryPermissions.remove(settings.temporaryKey());
        } else {
            actions.replaceWithPrefix(settings.connectionKey() + ":", null);
        }
    }

    /**
     * @return null if approvals can't be remembered
     */
    @Nullable
    private String approval(@NotNull SQLiteExtensionSettings settings) {
        String fingerprint = fingerprints.apply(settings.connectionKey() + ":" + settings.fingerprint());
        return fingerprint == null ? null : settings.connectionKey() + ":" + FINGERPRINT_PREFIX + fingerprint;
    }
}
