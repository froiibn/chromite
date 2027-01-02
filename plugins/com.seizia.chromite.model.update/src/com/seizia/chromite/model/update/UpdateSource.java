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
package com.seizia.chromite.model.update;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.nio.file.Path;

/**
 * Where new versions come from.
 *
 * 설계: 곳은 늘 하나다. 회사 폴더가 정해진 PC가 웹사이트도 함께 보면 바깥으로 요청하지 않는다는 약속이 깨진다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1444, docs/chromite/auto-update.md "회사 폴더")
 *
 * @param folder the folder of {@link Kind#FOLDER}, else null
 */
public record UpdateSource(@NotNull Kind kind, @Nullable Path folder) {

    public enum Kind {
        /** The update site ({@link UpdateService#getOrigin}). */
        SITE,
        /** A folder of the company, instead of the site. */
        FOLDER,
        /** Not known: nothing is checked over the network. */
        UNKNOWN
    }

    public static final UpdateSource SITE = new UpdateSource(Kind.SITE, null);
    public static final UpdateSource UNKNOWN = new UpdateSource(Kind.UNKNOWN, null);

    @NotNull
    public static UpdateSource folder(@NotNull Path folder) {
        return new UpdateSource(Kind.FOLDER, folder);
    }
}
