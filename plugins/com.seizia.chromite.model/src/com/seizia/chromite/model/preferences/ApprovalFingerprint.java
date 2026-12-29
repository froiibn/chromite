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
package com.seizia.chromite.model.preferences;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.secret.DBSSecretController;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Fingerprints of what the user approved, for the files that remember approvals.
 *
 * 설계: 승인한 설정에는 비밀이 들어 있을 수 있다(변수의 값, URL의 비밀번호). 키 없는 해시는 파일을 얻은 사람이 값을 대입해 맞혀 볼 수 있으므로
 * 무작위 키로 만든다(HMAC-SHA256). 키는 보안 저장소에 둔다. 저장소를 쓸 수 없으면 지문이 없고, 부르는 쪽은 기억하지 않고 매번 묻는다.
 *
 * 변경 이력:
 * - 2026-12-29 {@link ConfirmedShellCommandsStore}에서 나눔: 초기화 SQL과 SQLite 확장의 승인도 쓴다
 *   (작업 1185, docs/chromite/shell-command-approval.md "변수", docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 */
public final class ApprovalFingerprint {

    private static final Log log = Log.getLog(ApprovalFingerprint.class);

    // The name is of the first approvals that used it; another one would make every approval ask again
    private static final String KEY_ID = "shell-command-approval-key";
    private static final int KEY_LENGTH = 32;
    private static final String ALGORITHM = "HmacSHA256";

    private ApprovalFingerprint() {
    }

    /**
     * Whether approvals can be remembered: the key needs the protected storage.
     */
    public static boolean isAvailable() {
        return getKey() != null;
    }

    /**
     * @return null if the protected storage is not available: the approval can't be remembered then
     */
    @Nullable
    public static String of(@NotNull String approved) {
        byte[] key = getKey();
        if (key == null) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(approved.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Nullable
    private static synchronized byte[] getKey() {
        try {
            DBSSecretController secrets = DBSSecretController.getGlobalSecretController();
            String value = secrets.getPrivateSecretValue(KEY_ID);
            if (value == null) {
                byte[] key = new byte[KEY_LENGTH];
                new SecureRandom().nextBytes(key);
                value = HexFormat.of().formatHex(key);
                secrets.setPrivateSecretValue(KEY_ID, value);
                secrets.flushChanges();
            }
            return HexFormat.of().parseHex(value);
        } catch (DBException | IllegalArgumentException e) {
            log.warn("Approvals can't be remembered", e);
            return null;
        }
    }
}
