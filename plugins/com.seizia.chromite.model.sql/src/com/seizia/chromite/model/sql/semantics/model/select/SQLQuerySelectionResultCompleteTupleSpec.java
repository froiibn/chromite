/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.model.sql.semantics.model.select;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.sql.semantics.SQLQueryRecognitionContext;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolClass;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolOrigin;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryResultColumn;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryTupleRefEntry;
import com.seizia.chromite.model.stm.STMTreeNode;

import java.util.LinkedList;

/**
 * Describes all columns of the table of a selection result
 * <p>
 * 설계: 별표는 자기 쿼리의 FROM만 펼친다. 서브쿼리의 다른 식이 보는 바깥 쿼리의 열은 들어가지 않는다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 바깥 쿼리의 열을 뺌 (작업 1437, docs/chromite/swing-sql-completion.md "서브쿼리의 이름")
 */
public class SQLQuerySelectionResultCompleteTupleSpec extends SQLQuerySelectionResultSublistSpec {

    @NotNull
    private final SQLQueryTupleRefEntry tupleRefEntry;

    public SQLQuerySelectionResultCompleteTupleSpec(
        @NotNull STMTreeNode syntaxNode,
        @NotNull SQLQueryTupleRefEntry tupleRefEntry
    ) {
        super(syntaxNode);
        this.tupleRefEntry = tupleRefEntry;
    }

    @Nullable
    @Override
    public SQLQuerySymbolClass getAssociatedSymbolClass() {
        return null;
    }

    @Override
    protected void collectColumns(
        @NotNull SQLQueryRowsDataContext knownValues,
        @NotNull SQLQueryRowsProjectionModel rowsSourceModel,
        @NotNull SQLQueryRecognitionContext statistics,
        @NotNull LinkedList<SQLQueryResultColumn> resultColumns
    ) {
        SQLQueryRowsDataContext ownRows = rowsSourceModel.getFromSource().getRowsDataContext();
        this.tupleRefEntry.setOrigin(
            new SQLQuerySymbolOrigin.ExpandableRowsTupleRef(this.tupleRefEntry.getSyntaxNode(), ownRows, null)
        );
        this.collectForeignColumns(ownRows.getColumnsList(), rowsSourceModel, resultColumns);
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitSelectCompleteTupleSpec(this, arg);
    }
}