/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.runtime;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.Collection;
import java.util.List;

/**
 * Resolves variable value
 *
 * 변경 이력:
 * - 2026-12-29 {@link #getApprovedValue}, {@link #getSecretValues}: 셸 명령의 승인이 값에 묶이고, 풀린 명령을 보일 때 비밀을 가림
 *   (작업 1176, docs/chromite/shell-command-approval.md "변수")
 */
@FunctionalInterface
public interface IVariableResolver {

    @Nullable
    String get(@NotNull String name);

    /**
     * The value for an approval of what is made with it. What the app itself puts into the value, and differs each time
     * without a change of any setting (the present time, a port it picked), is replaced by a name.
     */
    @NotNull
    default String getApprovedValue(@NotNull String name, @NotNull String value) {
        return value;
    }

    /**
     * Passwords and other secrets that the values of variables may hold. They are not shown.
     */
    @NotNull
    default Collection<String> getSecretValues() {
        return List.of();
    }

}
