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
package com.seizia.chromite.ext.postgresql.model.plan;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.seizia.chromite.model.DBPDataSource;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Postgre execution plan node of the JSON format
 *
 * 설계: explain.c는 JSON과 XML에 같은 속성을 쓰고 XML 이름만 빈칸을 '-'로 바꾼다("Node Type", Node-Type). 그래서 이름을 XML 이름으로 바꿔 두어
 * 계획 표와 그림이 형식과 관계없이 같은 이름으로 찾는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1130, docs/chromite/swing-sql-editor-plus.md "직접 친 EXPLAIN의 계획")
 */
public class PostgrePlanNodeJSON extends PostgrePlanNodeBase<PostgrePlanNodeJSON> {

    private static final String PLANS = "Plans";

    PostgrePlanNodeJSON(@NotNull DBPDataSource dataSource, @Nullable PostgrePlanNodeJSON parent, @NotNull JsonObject plan) {
        super(dataSource, parent);

        Map<String, String> attributes = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> property : plan.entrySet()) {
            if (!PLANS.equals(property.getKey())) {
                attributes.put(PostgrePlanNodeText.getXmlPropertyName(property.getKey()), getText(property.getValue()));
            }
        }
        setAttributes(attributes);

        JsonArray nestedPlans = plan.getAsJsonArray(PLANS);
        if (nestedPlans != null) {
            for (JsonElement nestedPlan : nestedPlans) {
                nested.add(new PostgrePlanNodeJSON(dataSource, this, nestedPlan.getAsJsonObject()));
            }
        }
    }

    /**
     * A value as the TEXT format writes it, a list ("Output", "Sort Key") with commas; groups (the workers) stay JSON.
     */
    @NotNull
    private static String getText(@NotNull JsonElement value) {
        if (value.isJsonPrimitive()) {
            return value.getAsString();
        }
        if (value.isJsonArray() && value.getAsJsonArray().asList().stream().allMatch(JsonElement::isJsonPrimitive)) {
            StringJoiner text = new StringJoiner(", ");
            value.getAsJsonArray().forEach(item -> text.add(item.getAsString()));
            return text.toString();
        }
        return value.toString();
    }
}
