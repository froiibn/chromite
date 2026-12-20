/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
 * Copyright (C) 2019 Andrew Khitrin (ahitrin@gmail.com)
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
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlanSerializer;

import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;

/**
 * Plan node loaded from external JSON file
 *
 * 변경 이력:
 * - 2026-12-21 병렬 노드의 형식에서 저장할 때 붙은 "Parallel "을 뗌: 파일에는 표시용 형식("Parallel Seq Scan")과 Parallel-Aware가 함께
 *   있어 불러온 계획이 "Parallel Parallel Seq Scan"이 되었고 노드 종류를 정하지 못했다(결함 636, docs/chromite/model-fixes.md
 *   "Oracle·PostgreSQL 계획 노드의 종류")
 */
public class PostgrePlanNodeExternal extends PostgrePlanNodeBase<PostgrePlanNodeExternal> {

    private PostgrePlanNodeExternal(PostgreDataSource dataSource, PostgrePlanNodeExternal parent) {
        super(dataSource, parent);
    }

    protected PostgrePlanNodeExternal(PostgreDataSource dataSource, JsonObject data, PostgrePlanNodeExternal parent) {
        super(dataSource, parent);

        Map<String, String> attributes = new HashMap<String, String>(); 
        JsonArray attrs =  data.getAsJsonArray(AbstractExecutionPlanSerializer.PROP_ATTRIBUTES);

        String type = data.get(AbstractExecutionPlanSerializer.PROP_TYPE).getAsString();

        for(JsonElement attr : attrs) {
            Object[] props =   attr.getAsJsonObject().entrySet().toArray();
            if (props.length > 0) {
                Entry<String, JsonElement> p = (Entry<String, JsonElement>) props[0];
                attributes.put(p.getKey(), p.getValue().getAsString());
            }

        }

        // The file has the displayed type of a parallel-aware node; setAttributes puts "Parallel " before the server's type
        if ("true".equals(attributes.get(PostgrePlanNodeBase.ATTR_PARALLEL_AWARE)) && type.startsWith(PostgrePlanNodeBase.PARALLEL_PREFIX)) {
            type = type.substring(PostgrePlanNodeBase.PARALLEL_PREFIX.length());
        }
        attributes.put(PostgrePlanNodeBase.ATTR_NODE_TYPE, type);

        setAttributes(attributes);
    }



}
