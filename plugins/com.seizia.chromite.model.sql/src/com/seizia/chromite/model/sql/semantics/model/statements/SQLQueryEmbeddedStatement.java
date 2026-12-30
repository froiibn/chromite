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
package com.seizia.chromite.model.sql.semantics.model.statements;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.sql.semantics.SQLQueryModelRecognizer;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModelContent;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryTableCreateModel;
import com.seizia.chromite.model.sql.semantics.model.ddl.SQLQueryTableDropModel;
import com.seizia.chromite.model.sql.semantics.model.dml.SQLQueryCallModel;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsTableDataModel;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.List;

/**
 * Existing SQL semantic model embedded in a procedural statement.
 * <p>
 * 설계: 문장의 모델은 최상위 문장과 같은 곳({@link SQLQueryModelRecognizer})에서 만든다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 여기 따로 있던 SELECT, INSERT, UPDATE, DELETE, MERGE의 분기를 없앰
 *   (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 */
public final class SQLQueryEmbeddedStatement extends SQLQueryStatementModel {
    @Nullable
    private final SQLQueryModelContent sql;

    private SQLQueryEmbeddedStatement(@NotNull STMTreeNode node, @Nullable SQLQueryModelContent sql) {
        super(node, sql);
        this.sql = sql;
    }

    @NotNull
    public static SQLQueryEmbeddedStatement recognize(@NotNull SQLQueryModelRecognizer recognizer, @NotNull STMTreeNode node) {
        SQLQueryModelContent sql = switch (node.getNodeKindId()) {
            case SQLStandardParser.RULE_directSqlDataStatement -> recognizer.recognizeDataStatement(node);
            case SQLStandardParser.RULE_selectStatementSingleRow -> recognizer.collectQueryExpression(node);
            case SQLStandardParser.RULE_dropTableStatement -> SQLQueryTableDropModel.recognize(recognizer, node, false);
            case SQLStandardParser.RULE_createTableStatement -> SQLQueryTableCreateModel.recognize(recognizer, node);
            case SQLStandardParser.RULE_callStatement -> SQLQueryCallModel.recognize(recognizer, node);
            default -> null;
        };
        return new SQLQueryEmbeddedStatement(node, sql);
    }

    @Nullable
    public SQLQueryModelContent getSql() {
        return this.sql;
    }

    @NotNull
    @Override
    protected SQLQueryRowsSourceContext resolveStatementImpl(
        @NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics
    ) {
        if (this.sql != null) {
            this.sql.resolveObjectAndRowsReferences(context, statistics);
        }
        if (this.sql instanceof SQLQueryTableDropModel drop && drop.getTables() != null) {
            List<String> names = drop.getTables().stream()
                .map(SQLQueryRowsTableDataModel::getName)
                .filter(name -> name != null && name.invalidPartsCount == 0 && name.parts.size() == 1 &&
                    name.parts.getFirst() != null)
                .map(name -> name.parts.getFirst().getName())
                .toList();
            context = context.withoutTemporaryRelations(names);
        }
        return context;
    }

    @Override
    public boolean tryResolveValueRelations(@NotNull SQLQueryRowsDataContext context, @NotNull SQLQueryRecognitionContext statistics) {
        return this.sql == null || this.sql.tryResolveValueRelations(this.valueContext(context), statistics);
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, T arg) {
        return visitor.visitEmbeddedStatement(this, arg);
    }
}
