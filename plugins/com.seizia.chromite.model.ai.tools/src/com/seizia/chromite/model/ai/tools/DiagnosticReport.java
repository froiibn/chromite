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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jkiss.code.NotNull;

/**
 * What a diagnostic answer does not cover: the parts that were not checked, and the parts whose rows are incomplete, with the reason.
 *
 * 설계: 꺼져 있거나 이 로그인에 숨긴 원천은 오류 없이 빈 행을 준다. 모델과 사용자가 빈 행을 "문제 없음"으로 읽지 않도록, 못 본 것을 행과 섞지 않고
 * 답의 맨 앞에 따로 말한다. 한 이유가 여러 부분에 걸치면 한 번만 적는다(토큰을 줄이고, 같은 글을 되풀이하지 않게).
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 893, docs/chromite/ai-agent.md "확인하지 못한 것을 말하기")
 */
final class DiagnosticReport {

    static final String NOT_CHECKED = "notChecked"; //$NON-NLS-1$
    static final String INCOMPLETE = "incomplete"; //$NON-NLS-1$
    private static final String PARTS = "parts"; //$NON-NLS-1$
    private static final String REASON = "reason"; //$NON-NLS-1$

    private final JsonArray notChecked = new JsonArray();
    private final JsonArray incomplete = new JsonArray();

    void addNotChecked(@NotNull String part, @NotNull String reason) {
        add(notChecked, part, reason.strip());
    }

    void addIncomplete(@NotNull String part, @NotNull String reason) {
        add(incomplete, part, reason.strip());
    }

    boolean isIncomplete(@NotNull String part) {
        return incomplete.asList().stream()
            .anyMatch(entry -> entry.getAsJsonObject().getAsJsonArray(PARTS).contains(new JsonPrimitive(part)));
    }

    /**
     * Puts both lists into an answer. They stay live: what is added until {@link #finish} is in the answer.
     */
    void addTo(@NotNull JsonObject output) {
        output.add(NOT_CHECKED, notChecked);
        output.add(INCOMPLETE, incomplete);
    }

    /**
     * Takes the lists that stayed empty out of an answer.
     */
    void finish(@NotNull JsonObject output) {
        if (notChecked.isEmpty()) {
            output.remove(NOT_CHECKED);
        }
        if (incomplete.isEmpty()) {
            output.remove(INCOMPLETE);
        }
    }

    /**
     * What stands in the place of the rows of a part that was not checked.
     */
    @NotNull
    static JsonObject notCheckedPart() {
        JsonObject part = new JsonObject();
        part.addProperty(NOT_CHECKED, true);
        return part;
    }

    private static void add(@NotNull JsonArray list, @NotNull String part, @NotNull String reason) {
        for (int i = 0; i < list.size(); i++) {
            JsonObject entry = list.get(i).getAsJsonObject();
            if (entry.get(REASON).getAsString().equals(reason)) {
                JsonArray parts = entry.getAsJsonArray(PARTS);
                if (!parts.contains(new JsonPrimitive(part))) {
                    parts.add(part);
                }
                return;
            }
        }
        JsonArray parts = new JsonArray();
        parts.add(part);
        JsonObject entry = new JsonObject();
        entry.add(PARTS, parts);
        entry.addProperty(REASON, reason);
        list.add(entry);
    }
}
