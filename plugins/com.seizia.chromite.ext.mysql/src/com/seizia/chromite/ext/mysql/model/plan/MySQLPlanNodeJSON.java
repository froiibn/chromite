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
package com.seizia.chromite.ext.mysql.model.plan;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.impl.PropertyDescriptor;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.preferences.DBPPropertySource;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * MySQL execution plan node based on JSON format
 *
 * 변경 이력:
 * - 2026-11-07 비용이 없는 노드의 비용(자식 비용의 합)을 소수로 더함: 정수로 더해 중간 노드가 0%로 보이던 문제
 *   (docs/chromite/model-fixes.md)
 * - 2026-12-15 저장한 계획의 노드가 형식(연산 이름)을 되찾음: 읽을 때 형식을 받지 않아 불러온 계획의 연산 열이 비었다
 *   (앱 변경 410, docs/chromite/swing-sql-editor-plus.md "계획 파일 저장과 불러오기")
 */
public class MySQLPlanNodeJSON extends MySQLPlanNode implements DBPPropertySource {

    private MySQLPlanNodeJSON parent;
    private String name;
    private JsonObject object;
    private Map<String, Object> nodeProps = new LinkedHashMap<>();
    private List<MySQLPlanNodeJSON> nested = new ArrayList<>();

    public MySQLPlanNodeJSON(MySQLPlanNodeJSON parent, String name, JsonObject object) {
        this.parent = parent;
        this.name = name;
        this.object = object;

        parseObject(name, object);
    }

    /**
     * A node of a saved plan: its type (the saved node's {@code type}, the name a live node takes from its JSON key) and
     * its properties.
     */
    public MySQLPlanNodeJSON(MySQLPlanNodeJSON parent, @Nullable String name, Map<String, Object> attributes) {
        this.parent = parent;
        this.name = name;
        this.nodeProps.putAll(attributes);
    }

    public Map<String, Object> getNodeProps() {
        return nodeProps;
    }

    private void parseObject(String objName, JsonObject object) {
        for (Map.Entry<String, JsonElement> prop : object.entrySet()) {
            String propName = prop.getKey();
            JsonElement value = prop.getValue();
            if (value instanceof JsonObject) {
                if ("cost_info".equals(propName)) {
                    parseObject(propName, (JsonObject) value);
                } else if ("query_block".equals(propName)) {
                    this.name = "query_block";
                    parseObject(propName, (JsonObject) value);
                } else if ("table".equals(propName) && "query_block".equals(objName)) {
                    this.name = "table";
                    parseObject(propName, (JsonObject) value);
                } else {
                    addNested(propName, (JsonObject) value);
                }
            } else if (value instanceof JsonArray) {
                boolean isProp = false;
                int itemIndex = 0;
                for (JsonElement item : (JsonArray) value) {
                    if (item instanceof JsonObject) {
                        itemIndex++;
                        addNested(propName + "#" + itemIndex, (JsonObject) item);
                    } else {
                        isProp = true;
                        break;
                    }
                }
                if (isProp) {
                    nodeProps.put(propName, value.toString());
                }
            } else {
                nodeProps.put(propName, value.getAsString());
            }
        }
    }

    private void addNested(String name, JsonObject value) {
        if (nested == null) {
            nested = new ArrayList<>();
        }
        nested.add(
            new MySQLPlanNodeJSON(this, name, value)
        );
    }

    @Nullable
    @Property(order = 0, viewable = true)
    @Override
    public String getNodeType() {
        return name;
    }

    @Nullable
    @Property(order = 1, viewable = true)
    @Override
    public String getNodeName() {
        Object nodeName = nodeProps.get("table_name");
        if (nodeName == null) {

        } else {
            Object accessType = nodeProps.get("access_type");
            if (accessType != null) {
                return nodeName + " (" + accessType + ")";
            }
        }
        return nodeName == null ? null : String.valueOf(nodeName);
    }

    @Property(order = 10, viewable = true)
    @Override
    public Number getNodeCost() {
        Object readCost = nodeProps.get("read_cost");
        if (readCost == null) {
            readCost = nodeProps.get("query_cost");
        }
        if (readCost == null) {
            readCost = nodeProps.get("cost");
        }
        if (readCost == null) {
            if (nested != null) {
                // Child costs are fractional (MySQL cost_info, e.g. 0.35): summing them as long made parents 0
                double totalCost = 0;
                for (MySQLPlanNodeJSON child : nested) {
                    Number childCost = child.getNodeCost();
                    if (childCost != null) {
                        totalCost += childCost.doubleValue();
                    }
                }
                return totalCost;
            }
            return null;
        }
        return CommonUtils.toDouble(readCost);
    }

    @Override
    public Number getNodePercent() {
        return null;
    }

    @Override
    public Number getNodeDuration() {
        return null;
    }

    @Property(order = 11, viewable = true)
    @Override
    public Number getNodeRowCount() {
        Object rowCount = nodeProps.get("rows_examined_per_scan");
        if (rowCount == null) {
            rowCount = nodeProps.get("rows"); // MariaDB-specific plan
            if (rowCount == null) {
                if (nested != null) {
                    long totalRC = 0;
                    for (MySQLPlanNodeJSON child : nested) {
                        Number childRC = child.getNodeRowCount();
                        if (childRC != null) {
                            totalRC += childRC.longValue();
                        }
                    }
                    return totalRC;
                }
            }
        }
        return rowCount == null ? null : CommonUtils.toLong(rowCount);
    }

    @Nullable
    @Override
    public MySQLPlanNodeJSON getParent() {
        return parent;
    }

    @NotNull
    @Override
    public Collection<MySQLPlanNodeJSON> getNested() {
        return nested;
    }

    public Object getProperty(String name) {
        return nodeProps.get(name);
    }

    @Override
    public String toString() {
        return object == null ? nodeProps.toString() : object.toString();
    }

    //////////////////////////////////////////////////////////
    // Properties

    @NotNull
    @Override
    public Object getEditableValue() {
        return this;
    }

    @NotNull
    @Override
    public DBPPropertyDescriptor[] getProperties() {
        DBPPropertyDescriptor[] props = new DBPPropertyDescriptor[nodeProps.size()];
        int index = 0;
        for (Map.Entry<String, Object> attr : nodeProps.entrySet()) {
            props[index++] = new PropertyDescriptor(
                "Details",
                attr.getKey(),
                attr.getKey(),
                null,
                String.class,
                false,
                null,
                null,
                false);
        }
        return props;
    }

    @Nullable
    @Override
    public Object getPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id) {
        return nodeProps.get(id);
    }

    @Override
    public boolean isPropertySet(@NotNull String id) {
        return false;//attributes.containsKey(id.toString());
    }

    @Override
    public boolean isPropertyResettable(@NotNull String id) {
        return false;
    }

    @Override
    public void resetPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id) {

    }

    @Override
    public void resetPropertyValueToDefault(@NotNull String id) {

    }

    @Override
    public void setPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id, @Nullable Object value) {

    }

}
