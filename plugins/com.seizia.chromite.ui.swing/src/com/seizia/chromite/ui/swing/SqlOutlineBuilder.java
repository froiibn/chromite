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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbol;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolEntry;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryConnectionDummyContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryExprType;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryResultColumn;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.model.SQLCommandModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryVariableClause;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryVariableStatementModel;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryColumnConstraintSpec;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryColumnSpec;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryObjectDataModel;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryObjectDropModel;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryTableAlterActionSpec;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryTableAlterModel;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryTableConstraintSpec;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryTableCreateModel;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryTableDropModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryCallModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryDeleteModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryInsertConflictModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryInsertModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryMergeBranchModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryMergeModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQuerySelectIntoModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryUpdateModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryUpdateSetClauseModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryWithStatementModel;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueConstantExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueFlattenedExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueFunctionExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueIndexingExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueMemberExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueReferenceExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueSubqueryExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueTargetReferenceExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueTupleReferenceExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueTypeCastExpression;
import com.seizia.chromite.model.sql.semantics.model.expressions.SQLQueryValueVariableExpression;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCorrelatedSourceModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCrossJoinModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCteModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsCteSubqueryModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsNaturalJoinModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsProjectionModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSetCorrespondingOperationModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSetOperationModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableDataModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableProcModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableValueModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQuerySelectionResultColumnSpec;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQuerySelectionResultCompleteTupleSpec;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQuerySelectionResultModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQuerySelectionResultSublistSpec;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQuerySelectionResultTupleSpec;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.EditorMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.antlr.v4.runtime.tree.ErrorNode;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The structure inside a statement for the Outline tool window ({@link SqlOutlinePanel}): the select list, the FROM sources
 * (tables, aliases, joins, subqueries, CTEs) and the clauses of a query, the target and values of INSERT, UPDATE, DELETE
 * and MERGE, the columns and constraints of CREATE TABLE, nested as the statement nests them.
 *
 * 설계:
 * <ul>
 *     <li>SWT Outline 보기({@code SQLEditorOutlinePage}의 {@code SQLOutlineNodeFullBuilder})를 옮겼다. 같은 모델의 의미 분석
 *     ({@link SQLQueryModelRecognizer}, 자동완성·마우스 올림과 같은 인식기)이 만든 문장 모델을 같은 방문자
 *     ({@link SQLQueryNodeModelVisitor})로 돌며 같은 노드(글, 형식, 문장 안 범위)를 만든다. 파서를 따로 두지 않는다.</li>
 *     <li>SWT는 펼칠 때 자식을 만들었지만 여기서는 작업 스레드에서 한 번에 다 만든다: 모델 객체를 EDT로 넘기지 않고
 *     글과 범위만 담은 {@link Node}를 넘긴다. 아주 큰 문장이 화면을 막지 않도록 노드 수와 깊이에 한도를 둔다.</li>
 *     <li>연결된 창은 그 연결의 방언·창의 세션·메타데이터 읽기 설정으로 인식한다(자동완성과 같은 인자). 연결되지 않은 창은 연결을 열지 않고
 *     표준 방언으로 메타데이터 없이 인식한다: 구조는 같고, 표 이름은 쓴 그대로이며 형식이 없다.</li>
 *     <li>메타데이터 없이 인식하면 모델은 문장의 모든 이름을 열로 가진 대역 데이터베이스({@link SQLQueryConnectionDummyContext})를 쓴다.
 *     그 표의 이름은 쓴 그대로 보이고, {@code *}가 가리키는 열은 지어낸 것이라 펼치지 않으며, SELECT 노드의 열 목록은 쓴 그대로(별칭, 열, {@code t.*})다.</li>
 *     <li>문장 접두어와 끝 구분자({@code ;}, 방언의 구분자)는 빼고 인식한다. 스크립트 파서가 인식기에 넘기는 쿼리와 같고, 둘 다 인식기 문법에는 없다.</li>
 *     <li>구문 오류가 있는 문장은 문장 노드만 보인다. 파서가 오류를 건너뛰며 짐작한 트리의 부분은 실제 구조가 아니기 때문이다.</li>
 *     <li>SWT와 다른 점: 아이콘은 Chromite 아이콘 팩이고 글자 색은 없다. 조인 노드는 "JOIN"이다(SWT는 모든 조인을 "NATURAL JOIN"이라 했는데,
 *     모델에 조인 종류가 없어 틀린 이름이었다). CTE 노드는 "WITH"이다.</li>
 * </ul>
 * {@link #analyze}는 작업 스레드에서 부른다.
 *
 * 변경 이력:
 * - 2026-12-30 INSERT의 {@code ON CONFLICT}와 {@code ON DUPLICATE KEY UPDATE}를 노드로 보임 (작업 1348, docs/chromite/swing-sql-completion.md "이미 있는 행을 만난 INSERT")
 * - 2026-12-15 최초 작성: Outline의 문장 안 구조(앱 변경 410, P24, docs/chromite/swing-sql-editor-ergonomics.md "Outline (S28)")
 * - 2026-12-15 FROM 없는 쿼리(SELECT 1, WAITFOR 뒤 SELECT 42)에 모델이 쿼리 전체에 만드는 빈 행 원본을 FROM으로 보이지 않음
 * - 2026-12-30 INSERT, UPDATE, DELETE, MERGE 앞의 WITH(작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 * - 2026-12-30 MERGE의 대상, 원본, 조건과 가지(작업 1277, docs/chromite/swing-sql-completion.md "MERGE 문장")
 * - 2026-12-21 노드 미리 보기 글을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 */
final class SqlOutlineBuilder {

    private static final int PREVIEW_LENGTH = 100;
    private static final int MAX_NODES = 3000;
    private static final int MAX_DEPTH = 40;
    private static final String JOIN = "JOIN"; //$NON-NLS-1$
    private static final String WITH = "WITH"; //$NON-NLS-1$

    /**
     * Outline-specific node kinds (SWT {@code OutlineQueryNodeKind}): a node visited again under itself shows its parts.
     */
    enum Kind {
        DEFAULT,
        STATEMENT,
        JOIN_SUBROOT,
        PROJECTION_SUBROOT,
        DELETE_SUBROOT,
        INSERT_SUBROOT,
        UPDATE_SUBROOT,
        MERGE_SUBROOT
    }

    /**
     * A node of the structure: its text, the type after it (or null), its icon id ({@link UiIcons}) and its range
     * {@code [start, end)} in the analysed statement text.
     */
    static final class Node {
        @NotNull
        final String text;
        @Nullable
        final String extra;
        @NotNull
        final String icon;
        final int start;
        final int end;
        @NotNull
        final Kind kind;
        // Below the statement: its own nodes are 1
        final int depth;
        @NotNull
        final List<Node> children = new ArrayList<>();

        Node(@NotNull String text, @Nullable String extra, @NotNull String icon, int start, int end, @NotNull Kind kind, int depth) {
            this.text = text;
            this.extra = extra;
            this.icon = icon;
            this.start = start;
            this.end = end;
            this.kind = kind;
            this.depth = depth;
        }
    }

    /**
     * What the statements are recognized with: the connection's dialect, session and metadata setting, or standard SQL
     * without metadata when the window is not connected.
     */
    record Source(@NotNull SQLDialect dialect, @NotNull DBPPreferenceStore preferences, @Nullable DBCExecutionContext context, boolean useMetadata) {

        /**
         * The source of a window (job thread): its connection when connected (the window's session, or the connection's
         * default one), otherwise standard SQL. Nothing is connected or opened.
         */
        @NotNull
        static Source of(@Nullable DBPDataSourceContainer container, @Nullable DBCExecutionContext windowContext) {
            DBPDataSource dataSource = container != null && container.isConnected() ? container.getDataSource() : null;
            if (dataSource != null) {
                DBCExecutionContext context = windowContext != null && windowContext.getDataSource() == dataSource
                    ? windowContext : DBUtils.getDefaultContext(dataSource.getDefaultInstance(), false);
                DBPPreferenceStore preferences = container.getPreferenceStore();
                // As completion: real metadata unless the connection disables extra metadata reads
                return new Source(dataSource.getSQLDialect(), preferences, context,
                    context != null && !preferences.getBoolean(ModelPreferences.META_DISABLE_EXTRA_READ));
            }
            return new Source(BasicSQLDialect.INSTANCE, DBWorkbench.getPlatform().getPreferenceStore(), null, false);
        }
    }

    private final String text;
    private int nodeCount;

    private SqlOutlineBuilder(@NotNull String text) {
        this.text = text;
    }

    /**
     * The structure of one statement (job thread), with ranges relative to the statement text; empty when the statement
     * can't be recognized or the monitor was canceled.
     */
    @NotNull
    static List<Node> analyze(@NotNull DBRProgressMonitor monitor, @NotNull Source source, @NotNull String statementText) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(source.dialect(), source.preferences());
        SQLQueryRecognitionContext recognitionContext = new SQLQueryRecognitionContext(
            monitor, source.context(), source.useMetadata(), false, syntaxManager, source.dialect());
        // The statement after its prefix and without its closing delimiter, as the script parser gives a query to the
        // recognizer (the parser knows neither: both would be syntax errors)
        int prefixLength = SqlCompletionAnalysis.getStatementProperStart(source.dialect(), statementText);
        String statement = statementText.substring(prefixLength, properEnd(syntaxManager, statementText, prefixLength));
        SQLQueryModel model = SQLQueryModelRecognizer.recognizeQuery(recognitionContext, statement);
        // The parser recovers from a syntax error with a guessed tree: its parts would be made up, so none is shown
        if (model == null || monitor.isCanceled() || hasSyntaxErrors(model.getSyntaxNode())) {
            return List.of();
        }
        SqlOutlineBuilder builder = new SqlOutlineBuilder(statement);
        Node root = new Node("", null, "", 0, statement.length(), Kind.STATEMENT, 0); //$NON-NLS-1$ //$NON-NLS-2$
        model.apply(builder.visitor, root);
        return prefixLength == 0 ? root.children : shift(root.children, prefixLength);
    }

    /**
     * The end of the statement before its trailing blanks and closing delimiter ({@code ;}, or the dialect's own).
     */
    private static int properEnd(@NotNull SQLSyntaxManager syntaxManager, @NotNull String text, int start) {
        int end = trimmedEnd(text, start, text.length());
        for (String delimiter : syntaxManager.getStatementDelimiters()) {
            int at = end - delimiter.length();
            if (!delimiter.isBlank() && at >= start && text.regionMatches(true, at, delimiter, 0, delimiter.length())
                // A word delimiter (GO) is not the end of a longer name
                && !(Character.isLetterOrDigit(delimiter.charAt(0)) && at > start && isNamePart(text.charAt(at - 1)))) {
                return trimmedEnd(text, start, at);
            }
        }
        return end;
    }

    private static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static int trimmedEnd(@NotNull String text, int start, int end) {
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    private static boolean hasSyntaxErrors(@NotNull STMTreeNode root) {
        Deque<STMTreeNode> pending = new ArrayDeque<>();
        pending.push(root);
        while (!pending.isEmpty()) {
            STMTreeNode node = pending.pop();
            if (node instanceof ErrorNode || node.hasErrorChildren()) {
                return true;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                if (node.getChild(i) instanceof STMTreeNode child) {
                    pending.push(child);
                }
            }
        }
        return false;
    }

    @NotNull
    private static List<Node> shift(@NotNull List<Node> nodes, int delta) {
        List<Node> result = new ArrayList<>(nodes.size());
        for (Node node : nodes) {
            Node moved = new Node(node.text, node.extra, node.icon, node.start + delta, node.end + delta, node.kind, node.depth);
            moved.children.addAll(shift(node.children, delta));
            result.add(moved);
        }
        return result;
    }

    /**
     * The first lines of a text in one line, at most {@value #PREVIEW_LENGTH} characters.
     */
    @NotNull
    private static String preview(@NotNull String text) {
        StringBuilder result = new StringBuilder();
        for (String line : text.split("\\R")) { //$NON-NLS-1$
            String stripped = line.strip();
            if (stripped.isEmpty()) {
                continue;
            }
            if (!result.isEmpty()) {
                result.append(' ');
            }
            result.append(stripped);
            if (result.length() >= PREVIEW_LENGTH) {
                break;
            }
        }
        String preview = result.toString().replaceAll("\\s+", " "); //$NON-NLS-1$ //$NON-NLS-2$
        return preview.length() > PREVIEW_LENGTH ? preview.substring(0, GeneralUtils.characterEnd(preview, PREVIEW_LENGTH)) + "…" : preview; //$NON-NLS-1$
    }

    @Nullable
    private static String typeName(@Nullable SQLQueryExprType type) {
        String typeName = type == null || type == SQLQueryExprType.UNKNOWN ? null : type.getDisplayName();
        return typeName == null ? null : " : " + typeName; //$NON-NLS-1$
    }

    @Nullable
    private static String typeName(@NotNull SQLQueryValueExpression expr) {
        return typeName(expr.getValueType());
    }

    @NotNull
    private String sourceText(@NotNull SQLQueryNodeModel model) {
        int start = Math.max(0, model.getInterval().a);
        int end = Math.min(text.length(), model.getInterval().b + 1);
        return start < end ? text.substring(start, end) : SQLConstants.QUESTION;
    }

    private final Visitor visitor = new Visitor();

    /**
     * The SWT outline's builder: every visit adds the node(s) of a model to the given parent node.
     */
    private final class Visitor implements SQLQueryNodeModelVisitor<Node, Object> {

        @Nullable
        @Override
        public Object visitRowsCte(@NotNull SQLQueryRowsCteModel cte, @NotNull Node node) {
            makeNode(node, cte, WITH, "folder", cte.getAllQueries().toArray(SQLQueryRowsSourceModel[]::new)); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementWith(@NotNull SQLQueryWithStatementModel withStatement, @NotNull Node node) {
            makeNode(node, withStatement, WITH, "folder", withStatement.getAllParts().toArray(SQLQueryNodeModel[]::new)); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsCteSubquery(@NotNull SQLQueryRowsCteSubqueryModel cteSubquery, @NotNull Node node) {
            String name = cteSubquery.subqueryName == null ? SQLConstants.QUESTION : cteSubquery.subqueryName.getRawName();
            SQLQueryRowsSourceModel[] children = Stream.of(cteSubquery.source).filter(Objects::nonNull).toArray(SQLQueryRowsSourceModel[]::new);
            makeNode(node, cteSubquery, name, "view", children); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitValueSubqueryExpr(@NotNull SQLQueryValueSubqueryExpression subqueryExpr, @NotNull Node node) {
            makeNode(node, subqueryExpr, EditorMessages.editor_outline_scalar_subquery, "view", subqueryExpr.getSource()); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitValueFlatExpr(@NotNull SQLQueryValueFlattenedExpression flattenedExpr, @NotNull Node node) {
            switch (flattenedExpr.getOperands().size()) {
                case 0 -> {
                }
                case 1 -> flattenedExpr.getOperands().getFirst().apply(this, node);
                default -> makeNode(node, flattenedExpr, preview(flattenedExpr.getExprContent()), "function", //$NON-NLS-1$
                    flattenedExpr.getOperands().toArray(SQLQueryNodeModel[]::new));
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitValueFunctionExpr(@NotNull SQLQueryValueFunctionExpression funcExpr, @NotNull Node node) {
            String name = funcExpr.getProcName() == null ? SQLConstants.QUESTION : funcExpr.getProcName().getNameString();
            String arguments = funcExpr.getOperands().isEmpty() ? "()" : "(...)"; //$NON-NLS-1$ //$NON-NLS-2$
            makeNode(node, funcExpr, Kind.DEFAULT, name + arguments, typeName(funcExpr), "function", //$NON-NLS-1$
                funcExpr.getOperands().toArray(SQLQueryNodeModel[]::new));
            return null;
        }

        @Nullable
        @Override
        public Object visitValueVariableExpr(@NotNull SQLQueryValueVariableExpression varExpr, @NotNull Node node) {
            makeNode(node, varExpr, Kind.DEFAULT, preview(varExpr.getRawName()), typeName(varExpr.getValueType()), "datatype"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitValueTargetRefExpr(@NotNull SQLQueryValueTargetReferenceExpression targetRefExpr, @NotNull Node node) {
            boolean named = targetRefExpr.getColumnNameIfTrivialExpression() != null && targetRefExpr.getColumnName() != null;
            makeNode(node, targetRefExpr, Kind.DEFAULT, named ? targetRefExpr.getColumnName().getRawName() : SQLConstants.QUESTION,
                named ? typeName(targetRefExpr) : null, "column"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitValueTupleRefExpr(@NotNull SQLQueryValueTupleReferenceExpression tupleRefExpr, @NotNull Node node) {
            makeNode(node, tupleRefExpr, Kind.DEFAULT, tupleRefExpr.getTableName().getNameString(), typeName(tupleRefExpr), "table"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitValueReferenceExpr(@NotNull SQLQueryValueReferenceExpression valueRefExpr, @NotNull Node node) {
            boolean named = valueRefExpr.getColumnNameIfTrivialExpression() != null && valueRefExpr.getName() != null;
            makeNode(node, valueRefExpr, Kind.DEFAULT, named ? valueRefExpr.getName().getNameString() : SQLConstants.QUESTION,
                named ? typeName(valueRefExpr) : null, "column"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitValueMemberReferenceExpr(@NotNull SQLQueryValueMemberExpression memberRefExpr, @NotNull Node node) {
            makeNode(node, memberRefExpr, Kind.DEFAULT, preview(memberRefExpr.getExprContent()), typeName(memberRefExpr), "column", //$NON-NLS-1$
                memberRefExpr.getMemberOwner());
            return null;
        }

        @Nullable
        @Override
        public Object visitValueIndexingExpr(@NotNull SQLQueryValueIndexingExpression indexingExpr, @NotNull Node node) {
            makeNode(node, indexingExpr, Kind.DEFAULT, preview(indexingExpr.getExprContent()), typeName(indexingExpr), "column", //$NON-NLS-1$
                indexingExpr.getMemberOwner());
            return null;
        }

        @Nullable
        @Override
        public Object visitValueTypeCastExpr(@NotNull SQLQueryValueTypeCastExpression typeCastExpr, @NotNull Node node) {
            typeCastExpr.getValueExpr().apply(this, node);
            return null;
        }

        @Nullable
        @Override
        public Object visitValueConstantExpr(@NotNull SQLQueryValueConstantExpression constExpr, @NotNull Node node) {
            makeNode(node, constExpr, Kind.DEFAULT, constExpr.getValueString(), typeName(constExpr), "datatype"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitSelectionResult(@NotNull SQLQuerySelectionResultModel selectionResult, @NotNull Node node) {
            selectionResult.getSublists().forEach(s -> s.apply(this, node));
            return null;
        }

        @Nullable
        @Override
        public Object visitSelectionModel(@NotNull SQLQueryModel selection, @NotNull Node node) {
            if (selection.getQueryModel() != null) {
                selection.getQueryModel().apply(this, node);
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsTableData(@NotNull SQLQueryRowsTableDataModel tableData, @NotNull Node node) {
            DBSEntity table = tableData.getTable();
            // Analysed without metadata, the model's stand-in table has no name of its own: the name as written
            String name = table != null && !SQLQueryConnectionDummyContext.isDummyObject(table)
                ? DBUtils.getObjectFullName(table, DBPEvaluationContext.DML)
                : tableData.getName() == null ? SQLConstants.QUESTION : tableData.getName().getNameString();
            makeNode(node, tableData, name, tableData.getReferencedSource() != null ? "view" : "table"); //$NON-NLS-1$ //$NON-NLS-2$
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsTableValue(@NotNull SQLQueryRowsTableValueModel tableValue, @NotNull Node node) {
            makeNode(node, tableValue, SQLConstants.KEYWORD_VALUES, "results", tableValue.getValues().toArray(SQLQueryNodeModel[]::new)); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsTableProc(@NotNull SQLQueryRowsTableProcModel tableProc, @NotNull Node node) {
            tableProc.getFunctionExpression().apply(this, node);
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsCrossJoin(@NotNull SQLQueryRowsCrossJoinModel crossJoin, @NotNull Node node) {
            List<SQLQueryNodeModel> children = flattenRowSetsCombination(crossJoin, x -> true, (x, l) -> { });
            makeNode(node, crossJoin, SQLConstants.KEYWORD_CROSS_JOIN, "link", children.toArray(SQLQueryNodeModel[]::new)); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsCorrelatedSource(@NotNull SQLQueryRowsCorrelatedSourceModel correlated, @NotNull Node node) {
            List<SQLQuerySymbolEntry> columnNames = correlated.getCorrelationColumNames();
            String suffix = columnNames.isEmpty() ? "" : columnNames.stream() //$NON-NLS-1$
                .map(SQLQuerySymbolEntry::getRawName)
                .collect(Collectors.joining(", ", " (", ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            String prefix = correlated.getSource() instanceof SQLQueryRowsTableDataModel table
                ? (table.getName() == null ? SQLConstants.QUESTION : table.getName().getNameString()) + " " + SQLConstants.KEYWORD_AS + " " //$NON-NLS-1$ //$NON-NLS-2$
                : ""; //$NON-NLS-1$
            makeNode(node, correlated, prefix + correlated.getAlias().getRawName() + suffix, "table", correlated.getSource()); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsNaturalJoin(@NotNull SQLQueryRowsNaturalJoinModel join, @NotNull Node node) {
            if (node.kind == Kind.JOIN_SUBROOT) {
                // The join's condition under the join node, after its sources
                if (join.getCondition() != null) {
                    makeNode(node, join.getCondition(), SQLConstants.KEYWORD_ON, "filter", join.getCondition()); //$NON-NLS-1$
                } else if (join.getColumnsToJoin() != null && !join.getColumnsToJoin().isEmpty()) {
                    String columns = join.getColumnsToJoin().stream()
                        .map(SQLQuerySymbolEntry::getRawName)
                        .collect(Collectors.joining(", ", "(", ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    makeNode(node, join, SQLConstants.KEYWORD_USING + " " + columns, "filter"); //$NON-NLS-1$ //$NON-NLS-2$
                }
            } else {
                List<SQLQueryNodeModel> children = flattenRowSetsCombination(join, x -> true, (x, l) -> l.add(x));
                makeNode(node, join, Kind.JOIN_SUBROOT, JOIN, null, "link", children.toArray(SQLQueryNodeModel[]::new)); //$NON-NLS-1$
            }
            return null;
        }

        /**
         * Whether the columns come from the model's stand-in database (analysis without metadata), which makes up a table
         * with every name of the statement as its columns.
         */
        private boolean isStandIn(@NotNull List<SQLQueryResultColumn> columns) {
            return columns.stream().anyMatch(c -> SQLQueryConnectionDummyContext.isDummyObject(c.realSource)
                || SQLQueryConnectionDummyContext.isDummyObject(c.realAttr));
        }

        /**
         * A select list item as written: the alias, the column name, {@code t.*} or {@code *}.
         */
        @NotNull
        private String writtenName(@NotNull SQLQuerySelectionResultSublistSpec sublist) {
            if (sublist instanceof SQLQuerySelectionResultColumnSpec columnSpec) {
                SQLQuerySymbol columnName = columnSpec.getValueExpression() == null ? null : columnSpec.getValueExpression().getColumnNameIfTrivialExpression();
                return columnSpec.getAlias() != null ? columnSpec.getAlias().getRawName()
                    : columnName != null ? columnName.getName() : SQLConstants.QUESTION;
            } else if (sublist instanceof SQLQuerySelectionResultTupleSpec tupleSpec) {
                return tupleSpec.getTableName().getNameString() + SQLConstants.DOT + SQLConstants.ASTERISK;
            }
            return SQLConstants.ASTERISK;
        }

        @NotNull
        private <T extends SQLQueryRowsSetOperationModel> List<SQLQueryNodeModel> flattenRowSetsCombination(
            @NotNull T op,
            @NotNull Predicate<T> predicate,
            @NotNull BiConsumer<T, List<SQLQueryNodeModel>> action
        ) {
            List<SQLQueryNodeModel> result = new LinkedList<>();
            flattenRowSetsCombinationImpl(op.getClass(), op, predicate, result, action);
            return result;
        }

        @SuppressWarnings("unchecked")
        private <T extends SQLQueryRowsSetOperationModel> void flattenRowSetsCombinationImpl(
            @NotNull Class<? extends SQLQueryRowsSetOperationModel> type,
            @NotNull T op,
            @NotNull Predicate<T> predicate,
            @NotNull List<SQLQueryNodeModel> result,
            @NotNull BiConsumer<T, List<SQLQueryNodeModel>> action
        ) {
            SQLQueryRowsSourceModel left = op.getLeft();
            if (type.isInstance(left) && predicate.test((T) left)) {
                flattenRowSetsCombinationImpl(type, (T) left, predicate, result, action);
            } else {
                result.add(left);
            }
            if (op.getRight() != null) {
                result.add(op.getRight());
            }
            action.accept(op, result);
        }

        @Nullable
        @Override
        public Object visitRowsProjectionInto(@NotNull SQLQuerySelectIntoModel selectIntoStatement, @NotNull Node node) {
            return visitRowsProjectionImpl(selectIntoStatement, node, selectIntoStatement.getTargets());
        }

        @Nullable
        @Override
        public Object visitRowsProjection(@NotNull SQLQueryRowsProjectionModel projection, @NotNull Node node) {
            return visitRowsProjectionImpl(projection, node, null);
        }

        @Nullable
        private Object visitRowsProjectionImpl(
            @NotNull SQLQueryRowsProjectionModel projection,
            @NotNull Node node,
            @Nullable SQLQuerySelectIntoModel.SQLQuerySelectIntoTargetsList targetsList
        ) {
            if (node.kind == Kind.PROJECTION_SUBROOT || node.kind == Kind.STATEMENT) {
                // The clauses of the query under the statement (or under the subquery's node)
                List<SQLQueryResultColumn> resultColumns = projection.getRowsDataContext().getColumnsList();
                String columns = (isStandIn(resultColumns)
                    ? projection.getResult().getSublists().stream().map(this::writtenName)
                    : resultColumns.stream().map(c -> c.symbol.getName()))
                    .collect(Collectors.joining(", ", "(", ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                makeNode(node, projection.getResult(), SQLConstants.KEYWORD_SELECT + " " + columns, "column", projection.getResult()); //$NON-NLS-1$ //$NON-NLS-2$
                if (targetsList != null) {
                    makeNode(node, targetsList, SQLConstants.KEYWORD_INTO, "folder", targetsList); //$NON-NLS-1$
                }
                // A query without FROM (SELECT 1) gets an empty rows source over the whole query from the model: no FROM node
                if (!(projection.getFromSource() instanceof SQLQueryRowsTableValueModel noFrom
                    && noFrom.getSyntaxNode() == projection.getSyntaxNode())) {
                    makeNode(node, projection.getFromSource(), SQLConstants.KEYWORD_FROM, "folder", projection.getFromSource()); //$NON-NLS-1$
                }
                if (projection.getWhereClause() != null) {
                    makeNode(node, projection.getWhereClause(), SQLConstants.KEYWORD_WHERE, "filter", projection.getWhereClause()); //$NON-NLS-1$
                }
                if (projection.getGroupByClause() != null) {
                    makeNode(node, projection.getGroupByClause(), SQLConstants.KEYWORD_GROUP_BY, "plan-aggregate", projection.getGroupByClause()); //$NON-NLS-1$
                }
                if (projection.getHavingClause() != null) {
                    makeNode(node, projection.getHavingClause(), SQLConstants.KEYWORD_HAVING, "filter", projection.getHavingClause()); //$NON-NLS-1$
                }
                if (projection.getOrderByClause() != null) {
                    makeNode(node, projection.getOrderByClause(), SQLConstants.KEYWORD_ORDER_BY, "plan-sort", projection.getOrderByClause()); //$NON-NLS-1$
                }
            } else {
                // A nested query: its text, its clauses under it
                makeNode(node, projection, Kind.PROJECTION_SUBROOT, preview(projection.getSyntaxNode().getTextContent()), null, "view", projection); //$NON-NLS-1$
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsProjectionIntoTargetsList(@NotNull SQLQuerySelectIntoModel.SQLQuerySelectIntoTargetsList targetsList, @NotNull Node node) {
            targetsList.getTargetNodes().forEach(t -> t.apply(this, node));
            return null;
        }

        @Nullable
        @Override
        public Object visitCallStatement(@NotNull SQLQueryCallModel callStatement, @NotNull Node node) {
            SQLQueryObjectDataModel object = callStatement.getObject();
            if (object != null) {
                object.apply(this, node);
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitCommand(@NotNull SQLCommandModel command, @NotNull Node node) {
            makeNode(node, command, command.getCommandText(), "terminal", command.getVariables()); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitCommandVariable(@NotNull SQLCommandModel.VariableNode variable, @NotNull Node node) {
            makeNode(node, variable, variable.name.getName() + " = " + variable.value, "datatype"); //$NON-NLS-1$ //$NON-NLS-2$
            return null;
        }

        @Nullable
        @Override
        public Object visitVariableStatement(@NotNull SQLQueryVariableStatementModel variableStatement, @NotNull Node node) {
            for (SQLQueryVariableClause clause : variableStatement.getVariableClauses()) {
                clause.apply(this, node);
            }
            if (variableStatement.getBody() != null) {
                variableStatement.getBody().apply(this, node);
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitVariableClause(@NotNull SQLQueryVariableClause variableClause, @NotNull Node node) {
            makeNode(node, variableClause, preview(variableClause.getSyntaxNode().getTextContent()), "datatype", //$NON-NLS-1$
                variableClause.getValueExpression());
            return null;
        }

        @Nullable
        @Override
        public Object visitRowsSetCorrespondingOp(@NotNull SQLQueryRowsSetCorrespondingOperationModel correspondingOp, @NotNull Node node) {
            List<SQLQueryNodeModel> children = flattenRowSetsCombination(correspondingOp,
                x -> x.getKind().equals(correspondingOp.getKind()), (x, l) -> { });
            makeNode(node, correspondingOp, correspondingOp.getKind().toString(), "link", children.toArray(SQLQueryNodeModel[]::new)); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitSelectCompleteTupleSpec(@NotNull SQLQuerySelectionResultCompleteTupleSpec completeTupleSpec, @NotNull Node node) {
            makeNode(node, completeTupleSpec, SQLConstants.ASTERISK, "column"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitSelectTupleSpec(@NotNull SQLQuerySelectionResultTupleSpec tupleSpec, @NotNull Node node) {
            Node tupleNode = makeNode(node, tupleSpec, tupleSpec.getTableName().getNameString() + SQLConstants.DOT + SQLConstants.ASTERISK, "column"); //$NON-NLS-1$
            // The columns the asterisk stands for, at the asterisk's place
            SQLQueryRowsSourceModel rowsSource = tupleSpec.getTupleSource();
            SQLQueryRowsDataContext rowsData = rowsSource == null ? null : rowsSource.getRowsDataContext();
            // Analysed without metadata, the stand-in table has every name of the statement as a column: none is listed
            if (rowsData != null && !isStandIn(rowsData.getColumnsList())) {
                for (SQLQueryResultColumn column : rowsData.getColumnsList()) {
                    addNode(tupleNode, new Node(column.symbol.getName(), typeName(column.type), "column", tupleNode.start, tupleNode.end, Kind.DEFAULT, //$NON-NLS-1$
                        tupleNode.depth + 1));
                }
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitSelectColumnSpec(@NotNull SQLQuerySelectionResultColumnSpec columnSpec, @NotNull Node node) {
            SQLQuerySymbolEntry alias = columnSpec.getAlias();
            SQLQueryValueExpression expression = columnSpec.getValueExpression();
            SQLQuerySymbol columnName = expression == null ? null : expression.getColumnNameIfTrivialExpression();
            String name = alias != null ? alias.getRawName() : columnName != null ? columnName.getName() : preview(sourceText(columnSpec));
            SQLQueryNodeModel[] children = Stream.of(expression).filter(Objects::nonNull).toArray(SQLQueryNodeModel[]::new);
            makeNode(node, columnSpec, Kind.DEFAULT, name, expression == null ? null : typeName(expression), "column", children); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementDelete(@NotNull SQLQueryDeleteModel deleteStatement, @NotNull Node node) {
            if (node.kind == Kind.DELETE_SUBROOT) {
                if (deleteStatement.getCondition() != null) {
                    makeNode(node, deleteStatement.getCondition(), SQLConstants.KEYWORD_WHERE, "filter", deleteStatement.getCondition()); //$NON-NLS-1$
                }
            } else {
                SQLQueryRowsSourceModel source = deleteStatement.getRowsSource() instanceof SQLQueryRowsCorrelatedSourceModel aliased
                    ? aliased.getSource() : deleteStatement.getRowsSource();
                String tableName = source instanceof SQLQueryRowsTableDataModel table && table.getName() != null
                    ? table.getName().getNameString() : SQLConstants.QUESTION;
                makeNode(node, deleteStatement, Kind.DELETE_SUBROOT,
                    SQLConstants.KEYWORD_DELETE + " " + SQLConstants.KEYWORD_FROM + " " + tableName, null, "plan-delete", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    deleteStatement.getRowsSource(), deleteStatement);
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementInsert(@NotNull SQLQueryInsertModel insertStatement, @NotNull Node node) {
            if (node.kind == Kind.INSERT_SUBROOT) {
                if (insertStatement.getValuesRows() != null) {
                    insertStatement.getValuesRows().apply(this, node);
                }
                if (insertStatement.getConflict() != null) {
                    insertStatement.getConflict().apply(this, node);
                }
            } else {
                String tableName = insertStatement.getTableModel() == null || insertStatement.getTableModel().getName() == null
                    ? SQLConstants.QUESTION : insertStatement.getTableModel().getName().getNameString();
                List<SQLQuerySymbolEntry> columnNames = insertStatement.getColumnNames();
                String columns = columnNames == null ? "" //$NON-NLS-1$
                    : columnNames.stream().map(SQLQuerySymbolEntry::getName).collect(Collectors.joining(", ", "(", ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                makeNode(node, insertStatement, Kind.INSERT_SUBROOT,
                    SQLConstants.KEYWORD_INSERT + " " + SQLConstants.KEYWORD_INTO + " " + tableName + columns, null, "plan-insert", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    insertStatement.getTableModel(), insertStatement);
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementInsertConflict(@NotNull SQLQueryInsertConflictModel conflict, @NotNull Node node) {
            makeNode(node, conflict, conflict.getTitle(), "folder", Stream.of( //$NON-NLS-1$
                conflict.getKeys(), conflict.getSetClauses(), conflict.getConditions()
            ).flatMap(List::stream).toArray(SQLQueryNodeModel[]::new));
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementUpdate(@NotNull SQLQueryUpdateModel updateStatement, @NotNull Node node) {
            if (node.kind == Kind.UPDATE_SUBROOT) {
                if (updateStatement.getSetClauseList() != null) {
                    makeNode(node, updateStatement, SQLConstants.KEYWORD_SET, "folder", //$NON-NLS-1$
                        updateStatement.getSetClauseList().toArray(SQLQueryNodeModel[]::new));
                }
                if (updateStatement.getSourceRows() != null) {
                    makeNode(node, updateStatement.getSourceRows(), SQLConstants.KEYWORD_FROM, "folder", updateStatement.getSourceRows()); //$NON-NLS-1$
                }
                if (updateStatement.getWhereClause() != null) {
                    makeNode(node, updateStatement.getWhereClause(), SQLConstants.KEYWORD_WHERE, "filter", updateStatement.getWhereClause()); //$NON-NLS-1$
                }
                if (updateStatement.getOrderByClause() != null) {
                    makeNode(node, updateStatement.getOrderByClause(), SQLConstants.KEYWORD_ORDER_BY, "plan-sort", updateStatement.getOrderByClause()); //$NON-NLS-1$
                }
            } else {
                List<String> targetNames = new ArrayList<>();
                if (updateStatement.getSetClauseList() != null) {
                    for (SQLQueryUpdateSetClauseModel setClause : updateStatement.getSetClauseList()) {
                        setClause.targets.stream()
                            .map(SQLQueryValueExpression::getColumnNameIfTrivialExpression)
                            .map(s -> s == null ? "..." : s.getName()) //$NON-NLS-1$
                            .forEach(targetNames::add);
                    }
                }
                String columns = targetNames.stream().collect(Collectors.joining(", ", "(", ")")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                String tableName = updateStatement.getTargetRows() instanceof SQLQueryRowsTableDataModel table && table.getName() != null
                    ? table.getName().getNameString() : "..."; //$NON-NLS-1$
                makeNode(node, updateStatement, Kind.UPDATE_SUBROOT,
                    SQLConstants.KEYWORD_UPDATE + " " + tableName + " " + SQLConstants.KEYWORD_SET + " " + columns, null, "plan-update", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    updateStatement.getTargetRows(), updateStatement);
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementUpdateSetClause(@NotNull SQLQueryUpdateSetClauseModel setClause, @NotNull Node node) {
            List<SQLQueryNodeModel> nodes = new ArrayList<>(setClause.targets.size() + setClause.sources.size());
            nodes.addAll(setClause.targets);
            nodes.addAll(setClause.sources);
            makeNode(node, setClause, preview(setClause.contents), "column", nodes.toArray(SQLQueryNodeModel[]::new)); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementMerge(@NotNull SQLQueryMergeModel mergeStatement, @NotNull Node node) {
            if (node.kind == Kind.MERGE_SUBROOT) {
                if (mergeStatement.getSourceRows() != null) {
                    makeNode(node, mergeStatement.getSourceRows(), SQLConstants.KEYWORD_USING, "folder", mergeStatement.getSourceRows()); //$NON-NLS-1$
                }
                if (mergeStatement.getCondition() != null) {
                    makeNode(node, mergeStatement.getCondition(), SQLConstants.KEYWORD_ON, "filter", mergeStatement.getCondition()); //$NON-NLS-1$
                }
                mergeStatement.getBranches().forEach(branch -> branch.apply(this, node));
            } else {
                SQLQueryRowsSourceModel target = mergeStatement.getTargetRows() instanceof SQLQueryRowsCorrelatedSourceModel aliased
                    ? aliased.getSource() : mergeStatement.getTargetRows();
                String tableName = target instanceof SQLQueryRowsTableDataModel table && table.getName() != null
                    ? table.getName().getNameString() : SQLConstants.QUESTION;
                makeNode(node, mergeStatement, Kind.MERGE_SUBROOT,
                    SQLConstants.KEYWORD_MERGE + " " + SQLConstants.KEYWORD_INTO + " " + tableName, null, "plan-update", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    mergeStatement.getTargetRows(), mergeStatement);
            }
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementMergeBranch(@NotNull SQLQueryMergeBranchModel branch, @NotNull Node node) {
            makeNode(node, branch, branch.getTitle(), "folder", Stream.of( //$NON-NLS-1$
                branch.getConditions(), branch.getSetClauses(), branch.getInsertColumns(), branch.getInsertValues()
            ).flatMap(List::stream).toArray(SQLQueryNodeModel[]::new));
            return null;
        }

        @Nullable
        @Override
        public Object visitTableStatementDrop(@NotNull SQLQueryTableDropModel dropStatement, @NotNull Node node) {
            List<SQLQueryRowsTableDataModel> tables = dropStatement.getTables() == null ? List.of() : dropStatement.getTables();
            String tableNames = tables.isEmpty() ? SQLConstants.QUESTION : tables.stream()
                .filter(Objects::nonNull)
                .map(SQLQueryRowsTableDataModel::getName)
                .filter(Objects::nonNull)
                .map(name -> name.getNameString())
                .collect(Collectors.joining(", ")); //$NON-NLS-1$
            String nodeName = "DROP " + (dropStatement.isView() ? "VIEW" : "TABLE") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + (dropStatement.getIfExists() ? " IF EXISTS " : " ") + tableNames; //$NON-NLS-1$ //$NON-NLS-2$
            makeNode(node, dropStatement, nodeName, "plan-delete", tables.toArray(SQLQueryRowsTableDataModel[]::new)); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitObjectStatementDrop(@NotNull SQLQueryObjectDropModel dropStatement, @NotNull Node node) {
            SQLQueryObjectDataModel object = dropStatement.getObject();
            String name = object == null ? SQLConstants.QUESTION : object.getName().getNameString();
            String type = object == null ? "" : object.getObjectType().getTypeName().toUpperCase(Locale.ENGLISH) + " "; //$NON-NLS-1$ //$NON-NLS-2$
            String nodeName = "DROP " + type + (dropStatement.getIfExists() ? "IF EXISTS " : "") + name; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            makeNode(node, dropStatement, nodeName, "plan-delete", object); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitObjectReference(@NotNull SQLQueryObjectDataModel objectReference, @NotNull Node node) {
            makeNode(node, objectReference, objectReference.getName().getNameString(), "procedure"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitCreateTable(@NotNull SQLQueryTableCreateModel createTable, @NotNull Node node) {
            String nodeName = "CREATE TABLE " + (createTable.getTableName() == null ? SQLConstants.QUESTION //$NON-NLS-1$
                : createTable.getTableName().getNameString());
            makeNode(node, createTable, nodeName, "table", //$NON-NLS-1$
                Stream.concat(createTable.getColumns().stream(), createTable.getConstraints().stream()).toArray(SQLQueryNodeModel[]::new));
            return null;
        }

        @Nullable
        @Override
        public Object visitColumnConstraintSpec(@NotNull SQLQueryColumnConstraintSpec columnConstraintSpec, @NotNull Node node) {
            makeNode(node, columnConstraintSpec, preview(columnConstraintSpec.getSyntaxNode().getTextContent()), "unique"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitColumnSpec(@NotNull SQLQueryColumnSpec columnSpec, @NotNull Node node) {
            String name = columnSpec.getColumnName() == null ? SQLConstants.QUESTION : columnSpec.getColumnName().getName();
            makeNode(node, columnSpec, Kind.DEFAULT, name, " " + CommonUtils.notEmpty(columnSpec.getTypeName()), "column", //$NON-NLS-1$ //$NON-NLS-2$
                Stream.concat(Stream.of(columnSpec.getDefaultValueExpression()), columnSpec.getConstraints().stream()).toArray(SQLQueryNodeModel[]::new));
            return null;
        }

        @Nullable
        @Override
        public Object visitTableConstraintSpec(@NotNull SQLQueryTableConstraintSpec tableConstraintSpec, @NotNull Node node) {
            makeNode(node, tableConstraintSpec, preview(tableConstraintSpec.getSyntaxNode().getTextContent()), "unique"); //$NON-NLS-1$
            return null;
        }

        @Nullable
        @Override
        public Object visitAlterTable(@NotNull SQLQueryTableAlterModel alterTable, @NotNull Node node) {
            makeNode(node, alterTable, preview(alterTable.getSyntaxNode().getTextContent()), "table", //$NON-NLS-1$
                Stream.concat(Stream.of(alterTable.getTargetTable()), alterTable.getAlterActions().stream()).toArray(SQLQueryNodeModel[]::new));
            return null;
        }

        @Nullable
        @Override
        public Object visitAlterTableAction(@NotNull SQLQueryTableAlterActionSpec actionSpec, @NotNull Node node) {
            makeNode(node, actionSpec, preview(actionSpec.getSyntaxNode().getTextContent()), "unique", //$NON-NLS-1$
                actionSpec.getColumnSpec(), actionSpec.getTableConstraintSpec());
            return null;
        }

        @NotNull
        private Node makeNode(@NotNull Node parent, @NotNull SQLQueryNodeModel model, @NotNull String text, @NotNull String icon, @Nullable SQLQueryNodeModel... childModels) {
            return makeNode(parent, model, Kind.DEFAULT, text, null, icon, childModels);
        }

        /**
         * Adds the node of a model to the parent, then the nodes of its child models under it (SWT made them when the
         * node was expanded). Past the limits the node is added without children.
         */
        @NotNull
        private Node makeNode(
            @NotNull Node parent,
            @NotNull SQLQueryNodeModel model,
            @NotNull Kind kind,
            @NotNull String text,
            @Nullable String extra,
            @NotNull String icon,
            @Nullable SQLQueryNodeModel... childModels
        ) {
            int start = model.getInterval().a;
            Node node = new Node(text, extra, icon, start, start + model.getInterval().length(), kind, parent.depth + 1);
            if (addNode(parent, node) && childModels != null && node.depth < MAX_DEPTH) {
                for (SQLQueryNodeModel childModel : childModels) {
                    if (childModel != null) {
                        childModel.apply(this, node);
                    }
                }
            }
            return node;
        }
    }

    private boolean addNode(@NotNull Node parent, @NotNull Node node) {
        if (nodeCount >= MAX_NODES) {
            return false;
        }
        nodeCount++;
        parent.children.add(node);
        return true;
    }
}
