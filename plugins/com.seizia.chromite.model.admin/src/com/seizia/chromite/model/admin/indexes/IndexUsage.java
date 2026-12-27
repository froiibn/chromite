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
package com.seizia.chromite.model.admin.indexes;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

/**
 * What the server counted for an index. A value the server does not keep is null.
 *
 * @param reads        how often a statement read it; null = the server has no counter for it
 * @param writes       how often a change of the table changed it
 * @param bytes        its size
 * @param lastRead     when it was last read, as the server writes it
 * @param inCachedPlan a plan the server keeps uses it (Oracle, whose read counts are sampled)
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 897, docs/chromite/index-advice.md)
 */
public record IndexUsage(
    @Nullable Long reads,
    @Nullable Long writes,
    @Nullable Long bytes,
    @Nullable String lastRead,
    @Nullable Boolean inCachedPlan
) {
    @NotNull
    public static final IndexUsage UNKNOWN = new IndexUsage(null, null, null, null, null);
}
