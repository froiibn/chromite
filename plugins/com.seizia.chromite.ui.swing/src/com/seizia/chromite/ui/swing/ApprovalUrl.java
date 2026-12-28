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

import com.seizia.chromite.model.ai.agent.AISecretMask;
import com.seizia.chromite.model.connection.DataSourceVariableResolver;
import org.jkiss.code.NotNull;

import java.util.Locale;
import java.util.Set;

/**
 * The connection URL as an approval shows it: without its passwords.
 *
 * 설계: 비밀번호는 {@link AISecretMask#maskConnectionText}가 가린다. 그것은 아무 글이나 읽으므로 빈칸, 따옴표, 쉼표에서 값이 끝난다고 본다.
 * H2의 비밀번호에는 빈칸이 들 수 있어(파일 암호와 사용자 암호) 뒷부분이 남는다. 그래서 여기서 먼저 URL을 드라이버처럼 매개 변수로 나눠 값을 통째로 가린다.
 * 변수로 들어온 비밀은 연결을 아는 {@link DataSourceVariableResolver#maskUrl}이 그 전에 가린다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1192, docs/chromite/connection-lifecycle.md "초기화 SQL과 SQLite 확장 승인")
 */
final class ApprovalUrl {

    private static final String H2_PREFIX = "jdbc:h2:"; //$NON-NLS-1$
    // Encryption keys of SQLite builds with encryption; as a word they are no secret elsewhere
    private static final Set<String> KEY_NAMES = Set.of("key", "hexkey"); //$NON-NLS-1$ //$NON-NLS-2$

    private ApprovalUrl() {
    }

    @NotNull
    static String mask(@NotNull String url) {
        boolean h2 = url.regionMatches(true, 0, H2_PREFIX, 0, H2_PREFIX.length());
        int start = url.indexOf(h2 ? ';' : '?');
        if (start < 0) {
            return AISecretMask.maskConnectionText(url);
        }
        StringBuilder result = new StringBuilder(url.substring(0, start));
        while (start < url.length()) {
            int end = getEnd(url, start + 1, h2);
            result.append(url.charAt(start)).append(maskParameter(url.substring(start + 1, end), h2));
            start = end;
        }
        return AISecretMask.maskConnectionText(result.toString());
    }

    /**
     * H2 takes a separator after a backslash as a character of the value.
     */
    private static int getEnd(@NotNull String url, int start, boolean h2) {
        for (int i = start; i < url.length(); i++) {
            char c = url.charAt(i);
            if (h2 && c == '\\') {
                i++;
            } else if (c == (h2 ? ';' : '&')) {
                return i;
            }
        }
        return url.length();
    }

    @NotNull
    private static String maskParameter(@NotNull String parameter, boolean h2) {
        int equals = parameter.indexOf('=');
        if (equals < 0 || equals == parameter.length() - 1) {
            return parameter;
        }
        String name = parameter.substring(0, equals);
        String plainName = (h2 ? name.replace("\\", "") : name).trim(); //$NON-NLS-1$ //$NON-NLS-2$
        return DataSourceVariableResolver.isSecretVariable(plainName) || !h2 && KEY_NAMES.contains(plainName.toLowerCase(Locale.ENGLISH))
            ? name + '=' + AISecretMask.MASK : parameter;
    }
}
