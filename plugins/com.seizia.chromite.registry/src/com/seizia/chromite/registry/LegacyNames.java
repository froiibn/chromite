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

import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.utils.SystemVariablesResolver;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maps the names that a connection file written before the internal rename holds (class names, bundle IDs, property
 * prefixes) to the current ones.
 *
 * 설계: 옛 이름은 이름 변경 전 작업 공간의 이전({@code model.rcp}의 {@code LegacyNameMigration})과 {@code data-sources.json}
 * 가져오기({@link DataSourcesFileImport})가 함께 읽는다. {@code model.rcp}가 이 번들에 의존하므로 규칙을 여기 둔다. 이름 변경 게이트와
 * 도구가 이 파일을 건너뛰도록 {@code tools/rename/rules.py}의 {@code EXCLUDE_FILES}에 등록했다.
 *
 * 변경 이력:
 * - 2026-12-28 {@code LegacyNameMigration}에서 옮겨 만듦 (작업 945, docs/chromite/internal-rename.md)
 */
public final class LegacyNames {

    // R1 (+R2 in the name's segments): org.jkiss.dbeaver.x.y.DBeaverZ -> com.seizia.chromite.x.y.ChromiteZ
    private static final Pattern OLD_QUALIFIED_NAME = Pattern.compile(
        "(?<![A-Za-z0-9_$.])org\\.jkiss\\.dbeaver(?![A-Za-z0-9_$])((?:\\.[A-Za-z0-9_$]+)*)"); //$NON-NLS-1$
    // The one class that kept the old package (it lives in deps/)
    private static final String KEPT_CLASS_TAIL = ".DBException"; //$NON-NLS-1$
    private static final String NEW_PACKAGE = "com.seizia.chromite"; //$NON-NLS-1$
    private static final Pattern OLD_TYPE_PREFIX = Pattern.compile("^DBeaver(?=[A-Z])"); //$NON-NLS-1$
    // R3: ids that upstream declared under com.dbeaver (not defined by deps/)
    private static final Pattern OLD_COM_DBEAVER_ID = Pattern.compile(
        "(?<![A-Za-z0-9_])com\\.dbeaver\\.(ai|secretController|preferences|ssh\\.tunnels|SecureStorage)(?![A-Za-z0-9_])"); //$NON-NLS-1$
    // R4: internal driver/connection property prefix (DBConstants.INTERNAL_PROP_PREFIX) and the home path variable
    private static final String OLD_INTERNAL_PROP_PREFIX = "@dbeaver-"; //$NON-NLS-1$
    private static final String OLD_HOME_VARIABLE = "${dbeaver_home}"; //$NON-NLS-1$
    private static final String NEW_HOME_VARIABLE = "${" + SystemVariablesResolver.VAR_CHROMITE_HOME + "}"; //$NON-NLS-1$ //$NON-NLS-2$

    private LegacyNames() {
    }

    /**
     * The text with the names stored before the rename mapped to the current ones.
     * Same rules as tools/rename/rules.py R1-R4, limited to the forms that occur in user data.
     */
    @NotNull
    public static String map(@NotNull String text) {
        if (text.indexOf("dbeaver") < 0) { //$NON-NLS-1$
            return text;
        }
        Matcher m = OLD_QUALIFIED_NAME.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String tail = m.group(1);
            String replacement = KEPT_CLASS_TAIL.equals(tail) ? m.group() : NEW_PACKAGE + mapTypeSegments(tail);
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        String result = OLD_COM_DBEAVER_ID.matcher(sb.toString()).replaceAll(Matcher.quoteReplacement(NEW_PACKAGE) + ".$1");
        return result
            .replace(OLD_INTERNAL_PROP_PREFIX, DBConstants.INTERNAL_PROP_PREFIX)
            .replace(OLD_HOME_VARIABLE, NEW_HOME_VARIABLE);
    }

    // R2: a type named DBeaver<Name> became Chromite<Name> (DBeaverIcons became SwtIcons)
    @NotNull
    private static String mapTypeSegments(@NotNull String tail) {
        if (tail.indexOf("DBeaver") < 0) { //$NON-NLS-1$
            return tail;
        }
        List<String> segments = new ArrayList<>();
        for (String segment : tail.substring(1).split("\\.")) { //$NON-NLS-1$
            if (segment.equals("DBeaverIcons")) { //$NON-NLS-1$
                segments.add("SwtIcons"); //$NON-NLS-1$
            } else {
                segments.add(OLD_TYPE_PREFIX.matcher(segment).replaceFirst("Chromite")); //$NON-NLS-1$
            }
        }
        return "." + String.join(".", segments); //$NON-NLS-1$ //$NON-NLS-2$
    }
}
