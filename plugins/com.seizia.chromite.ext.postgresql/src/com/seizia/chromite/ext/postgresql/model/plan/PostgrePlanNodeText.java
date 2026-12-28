/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.model.plan;

import com.seizia.chromite.model.DBPDataSource;

import java.util.*;


/**
 * Postgre execution plan node
 *
 * 설계: TEXT 형식 계획(XML 계획이 없는 서버)의 노드 줄을 XML 계획과 같은 속성으로 읽는다. 노드 형식은 XML의 "Node Type"(서버의
 * 노드 형식 이름)으로 두고, TEXT 형식이 노드 이름에 섞어 쓰는 것(병렬·비동기 앞말, 조인 종류, 집계 전략과 부분 모드, 집합 연산의 전략과
 * 명령, ModifyTable과 외부 테이블 읽기의 연산, Custom Scan 제공자, 역방향 인덱스 읽기)은 XML과 같은 이름의 속성으로 옮긴다. 그래서 같은
 * 질의의 XML 계획과 TEXT 계획이 같은 노드 형식과 종류({@link PostgrePlanNodeBase#getNodeKind})를 갖는다. 이름 뒤의 "using 인덱스",
 * "on 대상 [별칭]", 괄호 안의 비용과 실제 값도 XML의 속성 이름으로 둔다. 이름은 PostgreSQL 17 explain.c(ExplainNode,
 * ExplainIndexScanDetails, ExplainTargetRel)가 쓰는 이름 전체로 찾고, 모르는 이름은 그대로 형식으로 둔다. 속성 줄("Index Cond: …")은
 * explain.c가 XML 요소 이름을 만드는 규칙(ExplainXMLTag)대로 이름을 바꿔("Index-Cond") 계획 표와 그림이 XML 계획과 같은 이름으로 찾는다.
 *
 * 변경 이력:
 * - 2026-12-21 노드 줄의 첫 낱말을 떼고 나머지를 형식으로 읽어 "Seq Scan"이 "Scan", "Nested Loop"이 "Loop", "Hash Join"이 "Join",
 *   "Index Scan using i on t a"가 "Scan using i a"가 되었고 노드 종류가 거의 나오지 않았다. 줄 전체를 위 설계대로 읽음(결함 639,
 *   docs/chromite/model-fixes.md "PostgreSQL TEXT 계획의 노드 이름")
 * - 2026-12-21 속성 줄을 XML 이름으로 둠. 전에는 "Index Cond", "Hash Cond"처럼 빈칸 든 이름 그대로라 XML 이름("Index-Cond")을 찾는
 *   Condition 열에 Filter만 나왔다(결함 642, docs/chromite/model-fixes.md "PostgreSQL TEXT 계획의 나무 다음 줄과 속성 이름")
 * - 2026-12-28 {@link #getXmlPropertyName}을 패키지에 엶: JSON 계획도 같은 이름을 씀 (작업 1130)
 */
public class PostgrePlanNodeText extends PostgrePlanNodeBase<PostgrePlanNodeText> {

    private static final String OPTIONS_SEPARATOR = ":";

    public static final String ATTR_ADD_NAME = "Info";

    // Attributes of the XML format (explain.c property names, spaces written as '-') that only this reader puts
    private static final String ATTR_ASYNC_CAPABLE = "Async-Capable";
    private static final String ATTR_STRATEGY = "Strategy";
    private static final String ATTR_PARTIAL_MODE = "Partial-Mode";
    private static final String ATTR_COMMAND = "Command";
    private static final String ATTR_SCAN_DIRECTION = "Scan-Direction";
    private static final String ATTR_CUSTOM_PLAN_PROVIDER = "Custom-Plan-Provider";
    private static final String ATTR_SCHEMA = "Schema";
    private static final String ATTR_TABLE_FUNCTION_NAME = "Table-Function-Name";
    private static final String ATTR_TUPLESTORE_NAME = "Tuplestore-Name";
    private static final String ATTR_PLAN_WIDTH = "Plan-Width";
    private static final String ATTR_ACTUAL_STARTUP_TIME = "Actual-Startup-Time";
    private static final String ATTR_ACTUAL_LOOPS = "Actual-Loops";

    // Words of the node line (ExplainNode, ExplainIndexScanDetails, ExplainTargetRel)
    private static final String WORD_PARALLEL = "Parallel";
    private static final String WORD_ASYNC = "Async";
    private static final String WORD_BACKWARD = "Backward";
    private static final String SCAN_FORWARD = "Forward";
    private static final String WORD_USING = "using";
    private static final String WORD_ON = "on";
    private static final String CUSTOM_SCAN = "Custom Scan";
    private static final String NEVER_EXECUTED = "never executed";

    /**
     * The node names of the TEXT format that are not the XML "Node Type", by the whole name, with the attributes the
     * XML format writes instead: "Hash Left Join" is the Hash Join node with Join-Type Left, "Partial HashAggregate"
     * the Aggregate node with Strategy Hashed and Partial-Mode Partial, "Update" the ModifyTable node with Operation
     * Update. A name not listed is the node type itself ("Seq Scan", "Sort", "Gather Merge").
     */
    private static final Map<String, Map<String, String>> TEXT_NODE_NAMES = new HashMap<>();

    static {
        for (String operation : List.of("Insert", "Update", "Delete", "Merge")) {
            addTextNodeName(operation, "ModifyTable", PostgrePlanNodeBase.ATTR_OPERATION, operation);
        }
        // A read of the foreign table, or an INSERT, UPDATE or DELETE done by the foreign server
        addTextNodeName("Foreign Scan", "Foreign Scan", PostgrePlanNodeBase.ATTR_OPERATION, "Select");
        for (String operation : List.of("Insert", "Update", "Delete")) {
            addTextNodeName("Foreign " + operation, "Foreign Scan", PostgrePlanNodeBase.ATTR_OPERATION, operation);
        }
        // The join type is part of the name except for inner joins: "Nested Loop", "Hash Join", "Nested Loop Semi Join"
        Map<String, String> joins = Map.of("Nested Loop", "Nested Loop", "Hash", "Hash Join", "Merge", "Merge Join");
        for (Map.Entry<String, String> join : joins.entrySet()) {
            addTextNodeName(join.getValue(), join.getValue(), PostgrePlanNodeBase.ATTR_JOIN_TYPE, "Inner");
            for (String joinType : List.of("Left", "Full", "Right", "Semi", "Anti", "Right Anti")) {
                addTextNodeName(join.getKey() + " " + joinType + " Join", join.getValue(), PostgrePlanNodeBase.ATTR_JOIN_TYPE, joinType);
            }
        }
        Map<String, String> aggregates = Map.of("Aggregate", "Plain", "GroupAggregate", "Sorted", "HashAggregate", "Hashed", "MixedAggregate", "Mixed");
        for (Map.Entry<String, String> aggregate : aggregates.entrySet()) {
            // The text leaves out the Simple partial mode, as it leaves out the Inner join type
            addTextNodeName(aggregate.getKey(), "Aggregate", ATTR_STRATEGY, aggregate.getValue(), ATTR_PARTIAL_MODE, "Simple");
            // Parallel aggregation: the workers' partial aggregates and the leader's finalizing one
            for (String partialMode : List.of("Partial", "Finalize")) {
                addTextNodeName(partialMode + " " + aggregate.getKey(), "Aggregate", ATTR_STRATEGY, aggregate.getValue(), ATTR_PARTIAL_MODE, partialMode);
            }
        }
        Map<String, String> setOps = Map.of("SetOp", "Sorted", "HashSetOp", "Hashed");
        for (Map.Entry<String, String> setOp : setOps.entrySet()) {
            for (String command : List.of("Intersect", "Intersect All", "Except", "Except All")) {
                addTextNodeName(setOp.getKey() + " " + command, "SetOp", ATTR_STRATEGY, setOp.getValue(), ATTR_COMMAND, command);
            }
        }
    }
    
    private int infoSeq = 0;
    
    private int indent;
    
    public int getIndent() {
        return indent;
    }

    private static void addTextNodeName(String textName, String nodeType, String... attributePairs) {
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put(PostgrePlanNodeBase.ATTR_NODE_TYPE, nodeType);
        for (int i = 0; i < attributePairs.length; i += 2) {
            attributes.put(attributePairs[i], attributePairs[i + 1]);
        }
        TEXT_NODE_NAMES.put(textName, attributes);
    }

    
    private String removePrefix(String value) {
        int firstChar = 0;
        
        for(int index =0;index < value.length();index++) {
            if(Character.isLetter(value.charAt(index))) {
                firstChar = index;
                break;
            }
        }
        
        if (firstChar == (value.length() -1) ) {
            return "";
        }
        
        return value.substring(firstChar);
    }
    
    /**
     * Splits the node line at spaces outside double quotes (quote_identifier quotes names with spaces) and keeps each
     * part in parentheses, "(cost=0.00..35.50 rows=2550 width=4)" for one, as one token.
     */
    private static List<String> tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        int pos = 0;
        while (pos < line.length()) {
            char c = line.charAt(pos);
            if (c == ' ') {
                pos++;
                continue;
            }
            int start = pos;
            if (c == '(') {
                for (int depth = 0; pos < line.length(); ) {
                    char ch = line.charAt(pos++);
                    if (ch == '(') {
                        depth++;
                    } else if (ch == ')' && --depth == 0) {
                        break;
                    }
                }
            } else {
                for (boolean quoted = false; pos < line.length(); pos++) {
                    char ch = line.charAt(pos);
                    if (ch == '"') {
                        quoted = !quoted;
                    } else if (ch == ' ' && !quoted) {
                        break;
                    }
                }
            }
            tokens.add(line.substring(start, pos));
        }
        return tokens;
    }

    private static boolean isParenthesized(String token) {
        return token.startsWith("(");
    }

    private static String getParenthesizedText(String token) {
        return token.substring(1, token.endsWith(")") ? token.length() - 1 : token.length());
    }

    /**
     * The names of an identifier as quote_identifier wrote it, qualified or not: {@code public."My Table"} gives
     * "public" and "My Table".
     */
    private static List<String> splitIdentifier(String token) {
        List<String> names = new ArrayList<>();
        StringBuilder name = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < token.length() && token.charAt(i + 1) == '"') {
                    name.append(c);
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == '.' && !quoted) {
                names.add(name.toString());
                name.setLength(0);
            } else {
                name.append(c);
            }
        }
        names.add(name.toString());
        return names;
    }

    private static String unquote(String token) {
        return String.join(".", splitIdentifier(token));
    }

    /**
     * Reads one node line: "[Parallel ][Async ]name[ Backward][ using index][ on [schema.]object[ alias]][  (cost=…)][ (actual …)]".
     */
    private static void readNodeLine(Map<String, String> attributes, String line) {
        List<String> tokens = tokenize(line);
        int pos = 0;
        // XML has these words before the name as Parallel-Aware and Async-Capable
        if (pos + 1 < tokens.size() && WORD_PARALLEL.equals(tokens.get(pos))) {
            attributes.put(PostgrePlanNodeBase.ATTR_PARALLEL_AWARE, Boolean.TRUE.toString());
            pos++;
        }
        if (pos + 1 < tokens.size() && WORD_ASYNC.equals(tokens.get(pos))) {
            attributes.put(ATTR_ASYNC_CAPABLE, Boolean.TRUE.toString());
            pos++;
        }
        List<String> nameWords = new ArrayList<>();
        String customPlanProvider = null;
        for (; pos < tokens.size(); pos++) {
            String token = tokens.get(pos);
            if (isParenthesized(token)) {
                // "Custom Scan (provider)"
                if (customPlanProvider == null && CUSTOM_SCAN.equals(String.join(" ", nameWords))) {
                    customPlanProvider = getParenthesizedText(token);
                    continue;
                }
                break;
            }
            if (WORD_USING.equals(token) || WORD_ON.equals(token)) {
                break;
            }
            nameWords.add(token);
        }
        // "Index Scan Backward using index"; without the word the index is read forward
        if (pos < tokens.size() && WORD_USING.equals(tokens.get(pos))) {
            boolean backward = nameWords.size() > 1 && WORD_BACKWARD.equals(nameWords.get(nameWords.size() - 1));
            if (backward) {
                nameWords.remove(nameWords.size() - 1);
            }
            attributes.put(ATTR_SCAN_DIRECTION, backward ? WORD_BACKWARD : SCAN_FORWARD);
        }
        String name = String.join(" ", nameWords);
        Map<String, String> nameAttributes = TEXT_NODE_NAMES.get(name);
        if (nameAttributes != null) {
            attributes.putAll(nameAttributes);
        } else {
            attributes.put(PostgrePlanNodeBase.ATTR_NODE_TYPE, name);
        }
        if (customPlanProvider != null) {
            attributes.put(ATTR_CUSTOM_PLAN_PROVIDER, customPlanProvider);
        }
        String nodeType = attributes.get(PostgrePlanNodeBase.ATTR_NODE_TYPE);
        if (pos + 1 < tokens.size() && WORD_USING.equals(tokens.get(pos))) {
            attributes.put(PostgrePlanNodeBase.ATTR_INDEX_NAME, unquote(tokens.get(pos + 1)));
            pos += 2;
        }
        if (pos + 1 < tokens.size() && WORD_ON.equals(tokens.get(pos))) {
            String target = tokens.get(pos + 1);
            pos += 2;
            String alias = null;
            if (pos < tokens.size() && !isParenthesized(tokens.get(pos))) {
                alias = unquote(tokens.get(pos++));
            }
            readTarget(attributes, nodeType, target, alias);
        }
        List<String> info = new ArrayList<>();
        for (; pos < tokens.size(); pos++) {
            String token = tokens.get(pos);
            if (!isParenthesized(token) || !readParenthesized(attributes, getParenthesizedText(token))) {
                info.add(token);
            }
        }
        if (!info.isEmpty()) {
            attributes.merge(ATTR_ADD_NAME, String.join(" ", info), (a, b) -> a + " " + b);
        }
    }

    /**
     * The part after "on": the object under the attribute XML uses for the node, its schema (EXPLAIN VERBOSE) and its
     * alias, which PostgreSQL leaves out when it is the object's name. A subquery or VALUES list has only the alias,
     * a Bitmap Index Scan names its index.
     */
    private static void readTarget(Map<String, String> attributes, String nodeType, String target, String alias) {
        List<String> names = splitIdentifier(target);
        String objectName = names.get(names.size() - 1);
        String objectAttribute = switch (nodeType) {
            case "Subquery Scan", "Values Scan" -> null;
            case "Bitmap Index Scan" -> PostgrePlanNodeBase.ATTR_INDEX_NAME;
            case "Function Scan" -> PostgrePlanNodeBase.ATTR_FUNCTION_NAME;
            case "Table Function Scan" -> ATTR_TABLE_FUNCTION_NAME;
            case "CTE Scan", "WorkTable Scan" -> PostgrePlanNodeBase.ATTR_CTE_NAME;
            case "Named Tuplestore Scan" -> ATTR_TUPLESTORE_NAME;
            case "Seq Scan", "Sample Scan", "Index Scan", "Index Only Scan", "Bitmap Heap Scan", "Tid Scan", "Tid Range Scan",
                "Foreign Scan", "Custom Scan", "ModifyTable" -> PostgrePlanNodeBase.ATTR_RELATION_NAME;
            default -> PostgrePlanNodeBase.ATTR_OBJECT_NAME;
        };
        if (objectAttribute == null) {
            attributes.put(PostgrePlanNodeBase.ATTR_ALIAS, objectName);
            return;
        }
        attributes.put(objectAttribute, objectName);
        if (PostgrePlanNodeBase.ATTR_INDEX_NAME.equals(objectAttribute)) {
            return;
        }
        if (names.size() > 1) {
            attributes.put(ATTR_SCHEMA, String.join(".", names.subList(0, names.size() - 1)));
        }
        if (alias != null) {
            attributes.put(PostgrePlanNodeBase.ATTR_ALIAS, alias);
        } else if (!PostgrePlanNodeBase.ATTR_OBJECT_NAME.equals(objectAttribute)) {
            attributes.put(PostgrePlanNodeBase.ATTR_ALIAS, objectName);
        }
    }

    /**
     * Reads "cost=… rows=… width=…", "actual time=… rows=… loops=…" (or without time) and "never executed" into the
     * attributes XML has for them; false for other text.
     */
    private static boolean readParenthesized(Map<String, String> attributes, String text) {
        if (text.equals(NEVER_EXECUTED)) {
            attributes.put(PostgrePlanNodeBase.ATTR_ACTUAL_ROWS, "0");
            attributes.put(ATTR_ACTUAL_LOOPS, "0");
            return true;
        }
        boolean actual = text.startsWith("actual ");
        if (!actual && !text.startsWith("cost=")) {
            return false;
        }
        for (String pair : (actual ? text.substring("actual ".length()) : text).split(" ")) {
            int separator = pair.indexOf('=');
            String key = separator < 0 ? pair : pair.substring(0, separator);
            String value = separator < 0 ? "" : pair.substring(separator + 1);
            switch (actual ? "actual " + key : key) {
                case "cost" -> putRange(attributes, PostgrePlanNodeBase.ATTR_STARTUP_COST, PostgrePlanNodeBase.ATTR_TOTAL_COST, value);
                case "rows" -> attributes.put(PostgrePlanNodeBase.ATTR_PLAN_ROWS, value);
                case "width" -> attributes.put(ATTR_PLAN_WIDTH, value);
                case "actual time" -> putRange(attributes, ATTR_ACTUAL_STARTUP_TIME, PostgrePlanNodeBase.ATTR_ACTUAL_TOTAL_TIME, value);
                case "actual rows" -> attributes.put(PostgrePlanNodeBase.ATTR_ACTUAL_ROWS, value);
                case "actual loops" -> attributes.put(ATTR_ACTUAL_LOOPS, value);
                default -> attributes.merge(ATTR_ADD_NAME, pair, (a, b) -> a + " " + b);
            }
        }
        return true;
    }

    // "0.00..35.50"
    private static void putRange(Map<String, String> attributes, String startAttribute, String endAttribute, String range) {
        int separator = range.indexOf("..");
        attributes.put(startAttribute, separator < 0 ? range : range.substring(0, separator));
        if (separator >= 0) {
            attributes.put(endAttribute, range.substring(separator + 2));
        }
    }
    
    /**
     * The XML name of a property line's label, as explain.c's ExplainXMLTag writes it: every character other than a
     * letter, a digit, '-', '_' and '.' becomes '-' ("Index Cond" is Index-Cond, "Rows Removed by Filter" is
     * Rows-Removed-by-Filter). The TEXT and XML formats write a property under the same label.
     */
    static String getXmlPropertyName(String label) {
        StringBuilder name = new StringBuilder(label.length());
        for (int i = 0; i < label.length(); i++) {
            char c = label.charAt(i);
            boolean valid = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.';
            name.append(valid ? c : '-');
        }
        return name.toString();
    }

    /**
     * A property line of the node: "Label: value" under the label's XML name, so the plan table (the Condition column) and
     * the plan diagram find it as they find it in an XML plan; a line without a label under "Info n".
     */
    public void addProp(String line) {
        
        
        int optIdx = line.indexOf(OPTIONS_SEPARATOR);
        
        if (optIdx == -1) {
            
            this.attributes.put("Info " + (++infoSeq), line);
            
        } else {
            
            this.attributes.put(getXmlPropertyName(line.substring(0, optIdx).trim()), line.substring(optIdx + 1).trim());
            
        }
        
    }
    
    public PostgrePlanNodeText(DBPDataSource dataSource, PostgrePlanNodeText parent, String line, int indent) {
        super(dataSource, parent);
        
        this.indent = indent;
        
        Map<String, String> attributes = new LinkedHashMap<>();
        
        readNodeLine(attributes, removePrefix(line));
        
        setAttributes(attributes);
        
        if (parent != null) {
            parent.nested.add(this);
        }
    }

}
