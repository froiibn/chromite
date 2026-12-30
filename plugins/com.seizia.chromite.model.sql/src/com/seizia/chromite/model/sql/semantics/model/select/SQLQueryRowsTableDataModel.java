/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.sql.semantics.model.select;


import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.data.DBDPseudoAttributeContainer;
import com.seizia.chromite.model.impl.struct.RelationalObjectType;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.*;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryNodeModelVisitor;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSView;
import org.jkiss.utils.Pair;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;


/**
 * Describes table definition
 * <p>
 * 설계: 이름은 WITH의 이름, 실제 테이블 순서로 찾는다. WITH가 앞에 온 INSERT, UPDATE, DELETE, MERGE가 바꾸는 테이블만 거꾸로 찾는다.
 * 같은 이름의 실제 테이블이 있으면 대부분의 DB가 그 테이블을 바꾸기 때문이다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 문장이 바꾸는 테이블의 이름을 실제 테이블에서 먼저 찾음
 *   (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 */
public class SQLQueryRowsTableDataModel extends SQLQueryRowsSourceModel
    implements SQLQuerySymbolDefinition, SQLQueryNodeModel.NodeSubtreeTraverseControl<SQLQueryRowsSourceModel, SQLQueryRowsDataContext> {

    private static final Log log = Log.getLog(SQLQueryRowsTableDataModel.class);

    @Nullable
    private final SQLQueryComplexName name;
    @Nullable
    private DBSEntity table = null;
    @Nullable
    private DBSObject immediateTargetObject = null;

    private final boolean forDdl;

    private boolean statementTarget = false;

    @Nullable
    protected SQLQueryRowsSourceModel referencedSource = null;

    public SQLQueryRowsTableDataModel(@NotNull STMTreeNode syntaxNode, @Nullable SQLQueryComplexName name, boolean forDdl) {
        super(syntaxNode);
        this.name = name;
        this.forDdl = forDdl;
    }

    /**
     * Mark the table as the one a statement with WITH changes: its name is looked up among the real tables before those of WITH,
     * and completion proposes only the real ones
     */
    public void markAsStatementTarget() {
        this.statementTarget = true;
    }

    @NotNull
    private SQLQuerySymbolOrigin prepareNameOrigin(@NotNull SQLQueryRowsSourceContext nameContext) {
        return new SQLQuerySymbolOrigin.RowsSourceRef(this.statementTarget ? nameContext.withoutCteSources() : nameContext);
    }

    private boolean isRealTableTaken(@NotNull SQLQueryRowsSourceContext context, @NotNull SQLQueryRecognitionContext statistics) {
        // Without metadata every name would be a table
        return this.statementTarget && this.name != null && !context.getConnectionInfo().isDummy()
            && !context.getConnectionInfo().findRealObjects(
                statistics.getMonitor(), RelationalObjectType.TYPE_UNKNOWN, this.name.stringParts).isEmpty();
    }

    @Nullable
    @Override
    public SQLQuerySymbolClass getAssociatedSymbolClass() {
        return SQLQuerySemanticUtils.getIdentifierSymbolClass(this.name);
    }

    @Nullable
    public SQLQueryComplexName getName() {
        return this.name;
    }

    @Nullable
    public DBSEntity getTable() {
        return this.table;
    }

    @Nullable
    public DBSObject getImmediateTargetObject() {
        return this.immediateTargetObject;
    }

    @Nullable
    public SQLQueryRowsSourceModel getReferencedSource() {
        return this.referencedSource;
    }

    @NotNull
    @Override
    public SQLQuerySymbolClass getSymbolClass() {
        return this.table != null ? SQLQuerySymbolClass.TABLE : SQLQuerySymbolClass.ERROR;
    }

    @NotNull
    protected Pair<List<SQLQueryResultColumn>, List<SQLQueryResultPseudoColumn>> prepareResultColumnsList(
        @NotNull STMTreeNode cause,
        @NotNull SQLDialect dialect,
        @NotNull SQLQueryRecognitionContext statistics,
        @NotNull List<? extends DBSEntityAttribute> attributes
    ) {
        return SQLQuerySemanticUtils.prepareResultColumnsList(cause, this, this.table, dialect, statistics, attributes);
    }

    @Override
    protected SQLQueryRowsSourceContext resolveRowSourcesImpl(
        @NotNull SQLQueryRowsSourceContext originalContext,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        if (this.name == null) {
            statistics.appendError(this.getSyntaxNode(), "Invalid table reference");
            return originalContext.resetAsUnresolved();
        }
        if (this.name.invalidPartsCount > 0) {
            SQLQueryRowsSourceContext nameContext = originalContext.resetAsUnresolved();
            SQLQuerySemanticUtils.performPartialResolution(
                nameContext,
                statistics,
                this.name,
                this.prepareNameOrigin(nameContext),
                SQLQuerySymbolOrigin.DbObjectFilterMode.ROWSET,
                SQLQuerySymbolClass.ERROR
            );
            statistics.appendError(this.getSyntaxNode(), "Invalid table reference");
            return nameContext;
        }

        if (this.name.parts.size() == 1) {
            if (this.name.stringParts.getLast().equalsIgnoreCase(originalContext.getDialect().getDualTableName())) {
                this.name.parts.getLast().getSymbol().setSymbolClass(SQLQuerySymbolClass.TABLE);
                return originalContext.reset();
            } else {
                SourceResolutionResult dynamicSource = originalContext.findDynamicRowsSource(this.name.parts.getFirst());
                if (dynamicSource != null && !this.isRealTableTaken(originalContext, statistics)) {
                    this.referencedSource = dynamicSource.source;
                    SQLQueryComplexName referenceName = dynamicSource.referenceName;
                    SQLQueryRowsSourceContext nameContext = originalContext.reset();
                    if (referenceName != null) {
                        this.name.parts.getFirst().setDefinition(referenceName.parts.getLast());
                        this.name.parts.getFirst().setOrigin(this.prepareNameOrigin(nameContext));
                    }
                    return nameContext.appendSource(this, name, null);
                }
            }
        }

        List<? extends DBSObject> candidates = originalContext.getConnectionInfo().findRealObjects(
            statistics.getMonitor(),
            RelationalObjectType.TYPE_UNKNOWN,
            this.name.stringParts
        );
        DBSObject refTarget = candidates.size() == 1 ? candidates.getFirst() : null;
        DBSObject obj = forDdl ? refTarget : SQLQueryConnectionContext.expandAliases(statistics.getMonitor(), refTarget);

        this.table = obj instanceof DBSEntity e && (obj instanceof DBSTable || obj instanceof DBSView) ? e : null;

        SQLQueryRowsSourceContext resultContext;
        if (this.table != null) {
            this.immediateTargetObject = refTarget;
            SQLQueryRowsSourceContext nameContext = originalContext.reset();
            SQLQuerySemanticUtils.setNamePartsDefinition(
                nameContext, this.name, refTarget, SQLQuerySymbolClass.TABLE,
                this.prepareNameOrigin(nameContext),
                SQLQuerySymbolOrigin.DbObjectFilterMode.ROWSET
            );
            resultContext = nameContext.appendSource(this, name, this.table);
        } else {
            SQLQueryRowsSourceContext nameContext = originalContext.resetAsUnresolved();
            SQLQuerySymbolClass tableSymbolClass = statistics.isTreatErrorsAsWarnings()
                ? SQLQuerySymbolClass.TABLE
                : SQLQuerySymbolClass.ERROR;
            SQLQuerySemanticUtils.performPartialResolution(
                nameContext,
                statistics,
                this.name,
                this.prepareNameOrigin(nameContext),
                SQLQuerySymbolOrigin.DbObjectFilterMode.ROWSET,
                tableSymbolClass
            );
            resultContext = nameContext;
            if (candidates.isEmpty() || candidates.size() == 1) {
                statistics.appendError(this.name.syntaxNode, "Table " + this.name.getNameString() + " not found");
            }
        }
        return resultContext;
    }

    @Nullable
    @Override
    public List<SQLQueryNodeModel> getChildren() {
        return this.referencedSource == null ? null : List.of(this.referencedSource);
    }

    @Override
    protected SQLQueryRowsDataContext resolveRowDataImpl(
        @NotNull SQLQueryRowsDataContext context,
        @NotNull SQLQueryRecognitionContext statistics
    ) {
        SQLQueryRowsDataContext result;
        if (this.table != null && this.name != null) {
            try {
                List<? extends DBSEntityAttribute> attributes = this.table.getAttributes(statistics.getMonitor());
                if (attributes != null) {
                    Pair<List<SQLQueryResultColumn>, List<SQLQueryResultPseudoColumn>> columns = prepareResultColumnsList(
                        this.name.syntaxNode,
                        this.getRowsSources().getDialect(),
                        statistics,
                        attributes
                    );
                    List<SQLQueryResultPseudoColumn> inferredPseudoColumns = table instanceof DBDPseudoAttributeContainer pac
                        ? SQLQuerySemanticUtils.prepareResultPseudoColumnsList(
                            this.getRowsSources().getDialect(),
                            this,
                            this.table,
                            Stream.of(pac.getAllPseudoAttributes(statistics.getMonitor()))
                                .filter(a -> a.getPropagationPolicy().providedByTable)
                        )
                        : Collections.emptyList();
                    List<SQLQueryResultPseudoColumn> pseudoColumns = Stream.of(
                        columns.getSecond(), inferredPseudoColumns
                    ).flatMap(Collection::stream).collect(Collectors.toList());
                    result = this.getRowsSources().makeTuple(this, columns.getFirst(), pseudoColumns);
                } else {
                    result = this.getRowsSources().makeEmptyTuple();
                }
            } catch (DBException ex) {
                result = this.getRowsSources().makeEmptyTuple();
                statistics.appendError(
                    this.name.syntaxNode,
                    "Failed to resolve columns of the table " + this.name.getNameString(),
                    ex
                );
            }
        } else if (this.referencedSource != null) {
            if (this.referencedSource.isResolved()) {
                SQLQueryRowsDataContext referencedData = this.referencedSource.getRowsDataContext();
                List<SQLQueryResultColumn> resultColumns = referencedData.getColumnsList().stream()
                    .map(c -> c.withNewSource(this))
                    .toList();
                result = this.getRowsSources().makeTuple(this, resultColumns, Collections.emptyList());
            } else {
                statistics.appendError(this.name.syntaxNode, "Circular dependency detected at " + this.name.getNameString());
                result = this.getRowsSources().makeTuple(this, Collections.emptyList(), Collections.emptyList());
            }
        } else {
            result = this.getRowsSources().makeEmptyTuple();
        }
        return result;
    }

    @Override
    protected <R, T> R applyImpl(@NotNull SQLQueryNodeModelVisitor<T, R> visitor, @NotNull T arg) {
        return visitor.visitRowsTableData(this, arg);
    }
}