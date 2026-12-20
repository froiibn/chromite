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

package com.seizia.chromite.model.impl.plan;


import com.google.gson.*;
import org.jkiss.code.NotNull;
import com.seizia.chromite.model.exec.plan.DBCPlan;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanUtils;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerSerialInfo;
import com.seizia.chromite.model.exec.plan.DBCQueryPlannerSerializable;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 설계: 계획기들이 같이 쓰는 계획 파일 쓰기·읽기. 노드 속성은 읽는 계획기의 노드 생성자가 해석하므로 여기서는 JSON을 Java 값으로만 바꾼다.
 * 쓰기는 노드 목록의 null을 건너뛰고, 읽지 못하는 노드(게터의 런타임 예외)는 그 계획의 오류로 알린다({@link DBCPlanUtils}).
 *
 * 변경 이력:
 * - 2026-12-15 {@link #getNodeAttributes}가 JSON 값 대신 그 값(글자, 수, 참거짓)을 넘김: 노드 생성자는 {@code JSONUtils}로
 *   글자·수를 읽는데, JSON 값의 {@code toString()}은 글자를 따옴표째 돌려줘 불러온 계획의 연산 이름에 따옴표가 붙고
 *   글자로 저장된 수(MySQL 비용·행 수)는 읽히지 않았다. 파일의 순서대로 담는다(MySQL JSON 노드의 속성 순서) (앱 변경 410, docs/chromite/swing-sql-editor-plus.md "계획 파일 저장과 불러오기")
 * - 2026-12-21 쓰기가 노드 목록의 null을 건너뛰고({@link DBCPlanUtils}), 노드를 읽다 난 런타임 예외를 {@link DBCPlanUtils#UNREADABLE_NODE}
 *   글의 {@link IOException}으로 알림: null 자식·뿌리에서 NPE로 멈춰, 계획 보기가 보이는 계획을 저장하지 못하고 "Unexpected error"만 보였다
 *   (결함 646, docs/chromite/model-fixes.md "계획 파일 쓰기와 Agent 실행 계획의 null 노드")
 */
public abstract class AbstractExecutionPlanSerializer  implements DBCQueryPlannerSerializable{

    public static final String PROP_DESC = "desc";
    public static final String PROP_COND = "cond";
    public static final String PROP_TYPE = "type";
    public static final String PROP_KIND = "kind";
    public static final String PROP_NAME = "name";

    public static final String PROP_DATE = "date";
    public static final String PROP_SIGNATURE = "signature";
    public static final String PROP_VERSION = "version";

    public static final String PROP_SQL = "sql";

    public static final String PROP_CHILD = "child";

    public static final String PROP_NODES = "root";

    public static final String PROP_ATTRIBUTES = "attributes";

    public static final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    private JsonElement serializeNode(DBCPlanNode node,DBCQueryPlannerSerialInfo info) {

        JsonObject nodeJson = new JsonObject();

        nodeJson.add(PROP_NAME, new JsonPrimitive(CommonUtils.notEmpty(node.getNodeName())));
        nodeJson.add(PROP_KIND, node.getNodeKind() == null ? new JsonPrimitive("") : new JsonPrimitive(CommonUtils.notEmpty(node.getNodeKind().getTitle())));
        nodeJson.add(PROP_TYPE, new JsonPrimitive(CommonUtils.notEmpty(node.getNodeType())));
        nodeJson.add(PROP_COND, new JsonPrimitive(CommonUtils.notEmpty(node.getNodeCondition())));
        nodeJson.add(PROP_DESC, new JsonPrimitive(CommonUtils.notEmpty(node.getNodeDescription())));

        info.addNodeProperties(node,nodeJson);

        List<DBCPlanNode> children = DBCPlanUtils.getChildNodes(node);
        if (!children.isEmpty()) {
            JsonArray nodes = new JsonArray();
            for(DBCPlanNode childNode : children) {
                nodes.add(serializeNode(childNode,info));
            }
            nodeJson.add(PROP_CHILD, nodes);
        }


        return nodeJson;
    }


    protected void serializeJson(Writer writer, DBCPlan plan, String signature, DBCQueryPlannerSerialInfo info) throws IOException {

        JsonObject root = new JsonObject();

        root.add(PROP_VERSION, new JsonPrimitive(info.version()));
        root.add(PROP_SIGNATURE,  new JsonPrimitive(signature));
        root.add(PROP_DATE, new JsonPrimitive(LocalDateTime.now().toString()));
        root.add(PROP_SQL, new JsonPrimitive(plan.getQueryString()));

        JsonArray nodes = new JsonArray();


        try {
            for(DBCPlanNode node : DBCPlanUtils.getRootNodes(plan, Map.of())) {
                nodes.add(serializeNode(node,info));
            }
        } catch (RuntimeException e) {
            // A planner's node getter or property writer failed: the plan's error, not only the JVM's text of an NPE
            throw new IOException(DBCPlanUtils.UNREADABLE_NODE, e);
        }


        root.add(PROP_NODES, nodes);

        writer.write(gson.toJson(root));
    }
    
     protected String getVersion(@NotNull JsonObject o)  throws InvocationTargetException {
        
        JsonElement queryElement = o.get(AbstractExecutionPlanSerializer.PROP_VERSION);
        
        if (queryElement == null) {
            
            throw new InvocationTargetException(new Exception("Incorrect file format"));
            
        }

        return queryElement.getAsString();
    }
    
    protected String getQuery(@NotNull JsonObject o)  throws InvocationTargetException {
        
        JsonElement queryElement = o.get(AbstractExecutionPlanSerializer.PROP_SQL);
        
        if (queryElement == null) {
            
            throw new InvocationTargetException(new Exception("Incorrect file format"));
            
        }

        return queryElement.getAsString();
    }

    /**
     * Returns map of node objects from the json object for deserializer: a JSON string as {@link String}, a number as
     * {@link Number}, a boolean as {@link Boolean} (as the nodes read them with {@code JSONUtils}/{@code CommonUtils}),
     * anything else as its JSON element.
     *
     * @param nodeObject json node object
     * @return map of attributes from the json object
     */
    protected Map<String, Object> getNodeAttributes(@NotNull JsonObject nodeObject) {
        // In the file's order: a node that lists its properties (MySQL JSON) shows them as the live plan did
        Map<String, Object> attributes = new LinkedHashMap<>();
        JsonElement attrs = nodeObject.get(AbstractExecutionPlanSerializer.PROP_ATTRIBUTES);
        if (attrs instanceof JsonArray) {
            for (JsonElement attr : (JsonArray)attrs) {
                for (Map.Entry<String, JsonElement> p : attr.getAsJsonObject().entrySet()) {
                    attributes.put(p.getKey(), toAttributeValue(p.getValue()));
                }
            }
        } else if (attrs instanceof JsonObject) {
            for (Map.Entry<String, JsonElement> p : ((JsonObject)attrs).entrySet()) {
                attributes.put(p.getKey(), toAttributeValue(p.getValue()));
            }
        }
        return attributes;
    }

    private static Object toAttributeValue(@NotNull JsonElement value) {
        if (value instanceof JsonPrimitive primitive) {
            if (primitive.isString()) {
                return primitive.getAsString();
            } else if (primitive.isNumber()) {
                return primitive.getAsNumber();
            } else if (primitive.isBoolean()) {
                return primitive.getAsBoolean();
            }
        }
        return value;
    }

    /**
     * Returns map of node objects from the json object for deserializer as strings
     *
     * @param nodeObject json node object
     * @return map of attributes from the json object
     */
    protected Map<String, String> getNodeAttributesAsStrings(@NotNull JsonObject nodeObject) {
        Map<String, String> attributes = new HashMap<>();
        JsonElement attrs = nodeObject.get(AbstractExecutionPlanSerializer.PROP_ATTRIBUTES);
        if (attrs instanceof JsonArray) {
            for (JsonElement attr : (JsonArray)attrs) {
                for (Map.Entry<String, JsonElement> p : attr.getAsJsonObject().entrySet()) {
                    attributes.put(p.getKey(), p.getValue().getAsString());
                }
            }
        } else if (attrs instanceof JsonObject) {
            for (Map.Entry<String, JsonElement> p : ((JsonObject)attrs).entrySet()) {
                attributes.put(p.getKey(), p.getValue().getAsString());
            }
        }
        return attributes;
    }


}
