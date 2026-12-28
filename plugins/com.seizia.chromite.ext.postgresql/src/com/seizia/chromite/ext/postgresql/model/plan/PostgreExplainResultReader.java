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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.exec.plan.DBCPlanCostNode;
import com.seizia.chromite.model.exec.plan.DBCPlanNode;
import com.seizia.chromite.model.exec.plan.DBCPlanSourceFormat;
import com.seizia.chromite.model.impl.plan.AbstractExecutionPlan;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLPlanResultReader;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.xml.XMLException;
import org.jkiss.utils.xml.XMLUtils;
import org.w3c.dom.Element;

import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The plan in the result of an {@code EXPLAIN} the user typed, in the TEXT, JSON or XML format.
 *
 * 설계: 형식은 문장의 옵션이 아니라 받은 글로 가린다(JSON과 XML은 한 행이고 '['와 '&lt;'로 시작한다). YAML은 읽지 않는다.
 * 확실하지 않은 나무는 보이지 않는다. 결과 표에 원문이 있으므로 틀린 그림보다 그림이 없는 편이 낫다.
 * 그래서 TEXT는 {@link PostgreExecutionPlan}의 읽기를 쓰지 않는다. 그것은 계획만 묻는 앱의 EXPLAIN용이라 자리가 맞지 않는 줄도 가까운 노드에
 * 붙인다. 여기서는 explain.c가 쓰는 자리(자식의 화살표는 부모의 속성 자리에, 속성은 화살표에서 {@value #NODE_INDENT}칸 뒤에)에
 * 꼭 맞을 때만 읽는다. 서버는 줄바꿈이 든 이름과 글을 그대로 나눠 여러 행으로 보내므로, 줄 끝에서 따옴표가 닫히지 않으면 다음 행은 노드처럼
 * 보여도 노드가 아니다. 노드 줄을 속성으로 읽는 일은 {@link PostgrePlanNodeText}가 그대로 한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1130, docs/chromite/swing-sql-editor-plus.md "직접 친 EXPLAIN의 계획")
 */
public class PostgreExplainResultReader implements SQLPlanResultReader {

    // The only column of an EXPLAIN result (ExplainResultDesc)
    private static final List<String> PLAN_COLUMNS = List.of("QUERY PLAN");
    private static final Pattern EXPLAIN_STATEMENT = Pattern.compile("\\s*EXPLAIN\\b.*", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    // The plan views walk the tree recursively
    private static final int MAX_DEPTH = 100;

    // Columns from a node's arrow to its properties and to the arrows of its children; the root has no arrow
    private static final int NODE_INDENT = 6;
    private static final int ROOT_INDENT = 2;
    // The line above a subplan's arrow, this many columns before it (the "Subplan Name" of the other formats)
    private static final Pattern SUBPLAN_NAME = Pattern.compile("(CTE|InitPlan|SubPlan) .+");
    private static final int SUBPLAN_INDENT = 2;
    // The only name of the statement that the server writes without quotes, so a line break in it can't be seen in the plan
    private static final String CTE_PREFIX = "CTE ";
    // A line of the statement that would look like a node, or a name with escaped characters
    private static final Pattern NODE_IN_STATEMENT = Pattern.compile("(?m)^ *->  |U&\"", Pattern.CASE_INSENSITIVE);

    private final PostgreDataSource dataSource;

    public PostgreExplainResultReader(@NotNull PostgreDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public boolean isPlanResultSet(@NotNull String query, @NotNull List<String> columnLabels) {
        return PLAN_COLUMNS.equals(columnLabels)
            && EXPLAIN_STATEMENT.matcher(SQLUtils.stripComments(dataSource.getSQLDialect(), query)).matches();
    }

    @Nullable
    @Override
    public PlanResult readPlan(@NotNull String query, @NotNull List<String> values) throws DBException {
        String text = String.join("\n", values);
        List<PostgrePlanNodeBase<?>> roots;
        DBCPlanSourceFormat format;
        if (text.startsWith("[")) {
            format = DBCPlanSourceFormat.JSON;
            roots = readJson(text);
        } else if (text.startsWith("<")) {
            format = DBCPlanSourceFormat.XML;
            roots = readXml(text);
        } else {
            format = DBCPlanSourceFormat.TEXT;
            roots = readText(query, values);
        }
        if (roots.isEmpty()) {
            return null;
        }
        checkNodes(roots);
        return new PlanResult(new ReceivedPlan(query, text, format, roots), isActual(roots.getFirst()));
    }

    @NotNull
    private List<PostgrePlanNodeBase<?>> readJson(@NotNull String text) {
        List<PostgrePlanNodeBase<?>> roots = new ArrayList<>();
        for (JsonElement statement : JsonParser.parseString(text).getAsJsonArray()) {
            JsonObject plan = statement.getAsJsonObject().getAsJsonObject("Plan");
            roots.add(new PostgrePlanNodeJSON(dataSource, null, plan));
        }
        return roots;
    }

    @NotNull
    private List<PostgrePlanNodeBase<?>> readXml(@NotNull String text) throws DBException {
        List<PostgrePlanNodeBase<?>> roots = new ArrayList<>();
        try {
            // Refuses a DOCTYPE and loads nothing
            Element explain = XMLUtils.parseDocument(new StringReader(text)).getDocumentElement();
            for (Element statement : XMLUtils.getChildElementList(explain)) {
                roots.add(new PostgrePlanNodeXML(dataSource, null, XMLUtils.getChildElement(statement, "Plan")));
            }
        } catch (XMLException e) {
            throw new DBException("Can't parse plan XML", e);
        }
        return roots;
    }

    /**
     * Reads the lines of one plan as explain.c places them. After the tree come lines at the left margin ("Planning Time:",
     * "Trigger …:", "JIT:") with their own lines indented; they are no nodes. Several plans of one statement (rules), which
     * an empty line separates, are not read: a name with line breaks can look the same.
     */
    @NotNull
    private List<PostgrePlanNodeBase<?>> readText(@NotNull String query, @NotNull List<String> lines) throws DBException {
        String rootLine = lines.getFirst();
        if (PostgreExecutionPlan.NO_PLAN_LINES.contains(rootLine)) {
            return List.of();
        }
        checkNodeLine(rootLine);
        PostgrePlanNodeText root = new PostgrePlanNodeText(dataSource, null, rootLine, ROOT_INDENT);
        // The last node read and its ancestors; the indent of each is where its properties and its children's arrows start
        Deque<PostgrePlanNodeText> path = new ArrayDeque<>();
        path.push(root);
        String subplanName = null;
        int i = 1;
        for (; i < lines.size() && lines.get(i).startsWith(" "); i++) {
            String line = lines.get(i);
            int column = getColumn(line);
            String content = line.substring(column);
            if (content.startsWith(PostgreExecutionPlan.NODE_PREFIX)) {
                String nodeLine = content.substring(PostgreExecutionPlan.NODE_PREFIX.length());
                checkNodeLine(nodeLine);
                PostgrePlanNodeText parent = getNodeAt(path, subplanName == null ? column : column - SUBPLAN_INDENT);
                PostgrePlanNodeText node = new PostgrePlanNodeText(dataSource, parent, nodeLine, column + NODE_INDENT);
                if (subplanName != null) {
                    node.addProp("Subplan Name: " + subplanName);
                    subplanName = null;
                }
                path.push(node);
                continue;
            }
            checkQuotes(line);
            if (SUBPLAN_NAME.matcher(content).matches() && i + 1 < lines.size()
                && lines.get(i + 1).startsWith(" ".repeat(column + SUBPLAN_INDENT) + PostgreExecutionPlan.NODE_PREFIX)) {
                if (content.startsWith(CTE_PREFIX) && NODE_IN_STATEMENT.matcher(query).find()) {
                    throw new DBException("The nodes may be the text of a name: " + line);
                }
                subplanName = content;
            } else if (column >= path.element().getIndent() && content.indexOf(':') > 0) {
                path.element().addProp(line);
            } else {
                throw new DBException("Unexpected plan line: " + line);
            }
        }
        for (; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.substring(getColumn(line)).startsWith(PostgreExecutionPlan.NODE_PREFIX)
                || !line.startsWith(" ") && line.indexOf(':') < 0) {
                throw new DBException("Unexpected line after the plan: " + line);
            }
        }
        return List.of(root);
    }

    private static int getColumn(@NotNull String line) {
        int column = 0;
        while (column < line.length() && line.charAt(column) == ' ') {
            column++;
        }
        return column;
    }

    /**
     * The node of the path whose children's arrows start at the column. The nodes below it are complete and leave the path.
     */
    @NotNull
    private static PostgrePlanNodeText getNodeAt(@NotNull Deque<PostgrePlanNodeText> path, int column) throws DBException {
        while (!path.isEmpty() && path.element().getIndent() > column) {
            path.pop();
        }
        if (path.isEmpty() || path.element().getIndent() != column) {
            throw new DBException("Plan node at an unexpected column " + column);
        }
        return path.element();
    }

    private static void checkNodeLine(@NotNull String line) throws DBException {
        // Every node name starts with a capital letter
        if (line.isEmpty() || !Character.isUpperCase(line.charAt(0))) {
            throw new DBException("Not a plan node: " + line);
        }
        checkQuotes(line);
    }

    /**
     * Refuses a line that ends inside a quoted name or text, or that has a line break itself (YAML is one value of many
     * lines). A quote inside quotes is doubled, which closes and opens them again.
     */
    private static void checkQuotes(@NotNull String line) throws DBException {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote == 0 && (c == '\'' || c == '"')) {
                quote = c;
            } else if (c == quote) {
                quote = 0;
            }
        }
        if (quote != 0 || line.indexOf('\n') >= 0) {
            throw new DBException("Plan line with a line break: " + line);
        }
    }

    /**
     * The server gives a cost, and the figures of a run, for all nodes or for none.
     */
    private static void checkNodes(@NotNull List<PostgrePlanNodeBase<?>> roots) throws DBException {
        PostgrePlanNodeBase<?> first = roots.getFirst();
        List<PostgrePlanNodeBase<?>> level = roots;
        for (int depth = 1; !level.isEmpty(); depth++) {
            if (depth > MAX_DEPTH) {
                throw new DBException("The plan is deeper than " + MAX_DEPTH + " nodes");
            }
            List<PostgrePlanNodeBase<?>> next = new ArrayList<>();
            for (PostgrePlanNodeBase<?> node : level) {
                if (CommonUtils.isEmpty(node.serverNodeType) || isActual(node) != isActual(first)
                    || (node.getNodeCost() == null) != (first.getNodeCost() == null)) {
                    throw new DBException("Incomplete plan node: " + node);
                }
                next.addAll(node.getNested());
            }
            level = next;
        }
    }

    private static boolean isActual(@NotNull PostgrePlanNodeBase<?> node) {
        return node.attributes.containsKey(PostgrePlanNodeBase.ATTR_ACTUAL_ROWS);
    }

    /**
     * The plan as the user's own statement gave it.
     */
    private static final class ReceivedPlan extends AbstractExecutionPlan {
        private final String query;
        private final String text;
        private final DBCPlanSourceFormat format;
        private final List<PostgrePlanNodeBase<?>> roots;

        ReceivedPlan(
            @NotNull String query,
            @NotNull String text,
            @NotNull DBCPlanSourceFormat format,
            @NotNull List<PostgrePlanNodeBase<?>> roots
        ) {
            this.query = query;
            this.text = text;
            this.format = format;
            this.roots = roots;
        }

        @NotNull
        @Override
        public String getQueryString() {
            return query;
        }

        @NotNull
        @Override
        public String getPlanQueryString() {
            return query;
        }

        @NotNull
        @Override
        public DBCPlanSourceFormat getPlanSourceDataFormat() {
            return format;
        }

        @NotNull
        @Override
        public Object getPlanSourceData() {
            return text;
        }

        @Nullable
        @Override
        public Object getPlanFeature(@NotNull String feature) {
            return switch (feature) {
                case DBCPlanCostNode.FEATURE_PLAN_COST, DBCPlanCostNode.FEATURE_PLAN_DURATION, DBCPlanCostNode.FEATURE_PLAN_ROWS -> true;
                default -> super.getPlanFeature(feature);
            };
        }

        @NotNull
        @Override
        public List<? extends DBCPlanNode> getPlanNodes(@NotNull Map<String, Object> options) {
            return roots;
        }
    }
}
