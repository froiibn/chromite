/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.model.sql.semantics.context;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryMemberAccessEntry;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.STMUtils;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.utils.ListNode;
import org.jkiss.utils.Pair;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The rows sources a part of a query can name: tables, aliases and common table expressions
 * <p>
 * 설계: 바꾸지 않고 새 맥락을 만들어 넘긴다. 같은 맥락을 쿼리의 여러 부분이 함께 쓰기 때문이다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 Chromite: 서브쿼리 안 조인의 조건이 보는 맥락 (작업 1445, docs/chromite/swing-sql-completion.md "서브쿼리의 이름")
 * - 2027-01-02 Chromite: 레코드 변수와 이름이 같은 테이블이 FROM에 있으면 테이블이 앞섬 (작업 1387,
 *   docs/chromite/swing-sql-completion.md "선언한 레코드와 반복문의 행")
 * - 2026-12-30 Chromite: {@code excluded.}처럼 행을 가리키는 이름 바로 뒤의 점에서도 그 열을 찾음
 *   (작업 1348, docs/chromite/swing-sql-completion.md "이미 있는 행을 만난 INSERT")
 * - 2026-12-30 Chromite: WITH의 이름을 뺀 맥락 (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 */
public class SQLQueryRowsSourceContext {

    private static final Log log = Log.getLog(SQLQueryRowsSourceContext.class);

    @NotNull
    private final SQLQueryConnectionContext connectionInfo;

    private final boolean hasUnresolvedSource;

    @NotNull
    private final UnmodifiableMap<SQLQueryComplexName, SourceResolutionResult> rowsSources;

    @NotNull
    private final UnmodifiableMap<String, SourceResolutionResult> dynamicTableSources;

    @NotNull
    private final UnmodifiableMap<String, SourceResolutionResult> sourcesByLoweredAlias;

    @NotNull
    private SQLQueryLocalVariablesContext localVariables;

    @NotNull
    private UnmodifiableMap<String, SQLQueryLocalVariableInfo> temporaryRelations;

    @Nullable
    private ListNode<SQLQueryRowsSourceContext> targetRowContexts = null;

    @Nullable
    private ListNode<SQLQueryRowsDataContext> targetDataContexts = null;

    @Nullable
    private Supplier<SQLQueryRowsDataContext> relatedContextProvider = null;

    @NotNull
    private final SQLQueryVariablesSubset variablesSubset;

    public SQLQueryRowsSourceContext(@NotNull SQLQueryConnectionContext connectionInfo) {
        this(connectionInfo, false, UnmodifiableMap.emptyMap(), null);
    }

    private SQLQueryRowsSourceContext(
        @NotNull SQLQueryConnectionContext connectionInfo,
        boolean hasUnresolvedSource,
        @NotNull UnmodifiableMap<String, SourceResolutionResult> dynamicTableSources,
        @Nullable Supplier<SQLQueryRowsDataContext> relatedContextProvider
    ) {
        this(connectionInfo, hasUnresolvedSource, dynamicTableSources, relatedContextProvider, connectionInfo.getVariablesSubset());
    }

    private SQLQueryRowsSourceContext(
        @NotNull SQLQueryConnectionContext connectionInfo,
        boolean hasUnresolvedSource,
        @NotNull UnmodifiableMap<String, SourceResolutionResult> dynamicTableSources,
        @Nullable Supplier<SQLQueryRowsDataContext> relatedContextProvider,
        @NotNull SQLQueryVariablesSubset variablesSubset
    ) {
        this.connectionInfo = connectionInfo;
        this.hasUnresolvedSource = hasUnresolvedSource;
        this.rowsSources = UnmodifiableMap.emptyMap();
        this.dynamicTableSources = dynamicTableSources;
        this.sourcesByLoweredAlias = UnmodifiableMap.emptyMap();
        this.localVariables = new SQLQueryLocalVariablesContext(connectionInfo.dialect);
        this.temporaryRelations = UnmodifiableMap.emptyMap();
        this.relatedContextProvider = relatedContextProvider;
        this.variablesSubset = variablesSubset;
    }

    private SQLQueryRowsSourceContext(
        @NotNull SQLQueryRowsSourceContext parent,
        boolean hasUnresolvedSource,
        @NotNull UnmodifiableMap<SQLQueryComplexName, SourceResolutionResult> rowsSources,
        @NotNull UnmodifiableMap<String, SourceResolutionResult> dynamicTableSources,
        @NotNull UnmodifiableMap<String, SourceResolutionResult> sourcesByLoweredAlias,
        @Nullable Supplier<SQLQueryRowsDataContext> relatedContextProvider,
        @NotNull SQLQueryVariablesSubset variablesSubset
    ) {
        parent.registerConsumingContext(this);
        this.connectionInfo = parent.connectionInfo;
        this.hasUnresolvedSource = hasUnresolvedSource;
        this.rowsSources = rowsSources;
        this.dynamicTableSources = dynamicTableSources;
        this.sourcesByLoweredAlias = sourcesByLoweredAlias;
        this.localVariables = parent.localVariables;
        this.temporaryRelations = parent.temporaryRelations;
        this.relatedContextProvider = relatedContextProvider;
        this.variablesSubset = variablesSubset;
    }

    private void registerConsumingContext(@NotNull SQLQueryRowsSourceContext context) {
        this.targetRowContexts = ListNode.push(this.targetRowContexts, context);
    }

    void registerConsumingContext(@NotNull SQLQueryRowsDataContext context) {
        this.targetDataContexts = ListNode.push(this.targetDataContexts, context);
    }

    @NotNull
    public SQLDialect getDialect() {
        return this.connectionInfo.dialect;
    }

    @NotNull
    public SQLQueryConnectionContext getConnectionInfo() {
        return this.connectionInfo;
    }

    /**
     * Prepare new semantic context by hiding all the involved rows sources such as subqueries and table references
     */
    @NotNull
    public final SQLQueryRowsSourceContext reset() {
        SQLQueryRowsSourceContext result = new SQLQueryRowsSourceContext(
            this.connectionInfo, false, this.dynamicTableSources, this.relatedContextProvider, this.variablesSubset
        );
        result.localVariables = this.localVariables;
        result.temporaryRelations = this.temporaryRelations;
        return result;
    }

    /**
     * Prepare new semantic context by hiding all the involved rows sources such as subqueries and table references and marking this context as having unresolved rowset references
     */
    @NotNull
    public final SQLQueryRowsSourceContext resetAsUnresolved() {
        SQLQueryRowsSourceContext result = new SQLQueryRowsSourceContext(
            this.connectionInfo, true, this.dynamicTableSources, this.relatedContextProvider, this.variablesSubset
        );
        result.localVariables = this.localVariables;
        result.temporaryRelations = this.temporaryRelations;
        return result;
    }

    @NotNull
    public SQLQueryLocalVariablesContext getLocalVariables() {
        return this.localVariables;
    }

    @NotNull
    public SQLQueryRowsSourceContext withLocalVariables(@NotNull SQLQueryLocalVariablesContext variables) {
        SQLQueryRowsSourceContext result = this.setRowsSources(
            this.rowsSources, this.sourcesByLoweredAlias, this.dynamicTableSources,
            this.hasUnresolvedSource, this.relatedContextProvider
        );
        result.localVariables = variables;
        return result;
    }

    @NotNull
    public SQLQueryRowsSourceContext withTemporaryRelation(@NotNull SQLQueryLocalVariableInfo binding) {
        SQLQueryRowsSourceContext result = this.withLocalVariables(this.localVariables);
        result.temporaryRelations = this.temporaryRelations.put(binding.declaration().getName(), binding);
        return result;
    }

    @NotNull
    public SQLQueryRowsSourceContext withProgramVariablesFrom(@NotNull SQLQueryRowsSourceContext other) {
        return this.withLocalVariables(this.localVariables.withProgramVariablesFrom(other.localVariables));
    }

    @NotNull
    public SQLQueryRowsSourceContext withTemporaryRelationsFrom(@NotNull SQLQueryRowsSourceContext other) {
        SQLQueryRowsSourceContext result = this.withLocalVariables(this.localVariables);
        // The child inherits the full relation snapshot, so its final map includes creations and omits drops.
        result.temporaryRelations = other.temporaryRelations;
        return result;
    }

    @NotNull
    public SQLQueryRowsSourceContext withoutTemporaryRelations(@NotNull List<String> names) {
        List<Map.Entry<String, SQLQueryLocalVariableInfo>> entries = new ArrayList<>(names.size());
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            if (seen.add(name)) {
                SQLQueryLocalVariableInfo binding = this.temporaryRelations.get(name);
                if (binding != null) {
                    entries.add(Map.entry(name, binding));
                }
            }
        }
        if (entries.isEmpty()) {
            return this;
        }
        SQLQueryRowsSourceContext result = this.withLocalVariables(this.localVariables);
        result.temporaryRelations = this.temporaryRelations.remove(entries);
        return result;
    }

    @NotNull
    public SQLQueryRowsSourceContext setRelatedContextProvider(@NotNull Supplier<SQLQueryRowsDataContext>  relatedContextProvider) {
        return new SQLQueryRowsSourceContext(
            this,
            this.hasUnresolvedSource,
            this.rowsSources,
            this.dynamicTableSources,
            this.sourcesByLoweredAlias,
            relatedContextProvider,
            this.variablesSubset
        );
    }

    @Nullable
    public Supplier<SQLQueryRowsDataContext> getRelatedContextProvider() {
        return this.relatedContextProvider;
    }

    /**
     * Returns flag demonstrating whether all the rows' sources were correctly resolved or not
     */
    public boolean hasUnresolvedSource() {
        return this.hasUnresolvedSource;
    }

    /**
     * Find semantic model item responsible for the representation of the dynamic table data like CTE being treated as an extra table
     */
    @Nullable
    public SourceResolutionResult findDynamicRowsSource(@NotNull SQLQuerySymbolEntry name) {
        SourceResolutionResult cte = this.dynamicTableSources.get(name.getName().toLowerCase());
        if (cte != null) {
            return cte;
        }
        SQLQueryLocalVariableInfo local = this.localVariables.findLocalVariable(name, SQLDialectFeatures.LocalVariableCapability.ROWS);
        if (local == null) {
            local = this.temporaryRelations.get(name.getName());
        }
        if (local != null && local.rows() != null) {
            SQLQueryComplexName qualifiedName = new SQLQueryComplexName(
                local.declaration().getSyntaxNode(), List.of(local.declaration()), 0, null
            );
            return new SourceResolutionResult(local.rows(), qualifiedName, null, local.declaration().getSymbol());
        }
        return null;
    }

    /**
     * Find semantic model item responsible for the representation of the data rows source having a given name
     * (table reference, named subquery, etc)
     *
     * @implNote TODO consider ambiguous table names
     */
    @Nullable
    public SourceResolutionInfo findReferencedSource(@NotNull SQLQueryComplexName name) {
        if (!name.parts.isEmpty()) {
            SQLQuerySymbolEntry entry = name.parts.getFirst();
            SourceResolutionResult result = this.findSourceByAlias(entry.getName());
            SQLQueryMemberAccessEntry endingPeriod;
            if (name.parts.size() > 1 && name.parts.get(1) != null) {
                endingPeriod = name.parts.get(1).getMemberAccess();
            } else if (name.parts.size() == 2 && name.parts.get(1) == null) {
                endingPeriod = name.endingPeriodNode;
            } else {
                endingPeriod = null;
            }
            if (result != null) {
                SQLQueryComplexName key = new SQLQueryComplexName(entry.getSyntaxNode(), List.of(entry), 0, endingPeriod);
                return new SourceResolutionInfo(result, key);
            }
            SQLQueryLocalVariableInfo local = this.localVariables.findLocalVariable(entry, SQLDialectFeatures.LocalVariableCapability.FIELDS);
            if (local != null && local.rows() != null) {
                SQLQueryComplexName key = new SQLQueryComplexName(entry.getSyntaxNode(), List.of(entry), 0, endingPeriod);
                SourceResolutionResult table = this.rowsSources.get(key);
                return new SourceResolutionInfo(table != null ? table : new SourceResolutionResult(
                    local.rows(), key, null, local.declaration().getSymbol()), key);
            }
        }

        SQLQueryComplexName namePart = name;
        while (namePart != null) {
            SourceResolutionResult result = this.rowsSources.get(namePart);
            if (result != null) {
                return new SourceResolutionInfo(result, namePart);
            } else {
                namePart = namePart.trimEnd();
            }
        }
        return null;
    }

    public record SourceResolutionInfo(
        @NotNull SourceResolutionResult target,
        @NotNull SQLQueryComplexName key
    ) {
    }

    /**
     * Get the resolved query source by its name
     */
    @Nullable
    public SourceResolutionResult findReferencedSourceExact(@NotNull SQLQueryComplexName name) {
        if (name.stringParts.size() == 1 && name.invalidPartsCount == 0) {
            SourceResolutionResult result = this.findSourceByAlias(name.stringParts.getFirst());
            if (result != null) {
                return result;
            }
        }
        return this.rowsSources.get(name);
    }

    @Nullable
    private SourceResolutionResult findSourceByAlias(@NotNull String aliasName) {
        return this.sourcesByLoweredAlias.get(aliasName.toLowerCase());
    }

    /**
     * Prepare new semantic context by combining this context with the other given context
     */
    @NotNull
    public SQLQueryRowsSourceContext combine(@NotNull SQLQueryRowsSourceContext other) {
        SQLQueryRowsSourceContext result = this.setRowsSources(
            this.rowsSources.combine(other.rowsSources),
            this.sourcesByLoweredAlias.combine(other.sourcesByLoweredAlias),
            this.dynamicTableSources.combine(other.dynamicTableSources),
            SQLQueryRowsSourceContext.this.hasUnresolvedSource || other.hasUnresolvedSource,
            null
        );
        other.registerConsumingContext(result);
        return result;
    }

    /**
     * {@link #combine} for the condition of a join. What is joined later stays known to it through the context of the join.
     */
    @NotNull
    SQLQueryRowsSourceContext combineForCondition(@NotNull SQLQueryRowsSourceContext joined) {
        SQLQueryRowsSourceContext result = this.combine(joined);
        result.registerConsumingContext(joined);
        return result;
    }

    /**
     * Prepare new semantic context by introducing rows source
     */
    @NotNull
    public final SQLQueryRowsSourceContext appendSource(
        @NotNull SQLQueryRowsSourceModel source,
        @NotNull SQLQueryComplexName classifiedName,
        @Nullable DBSEntity tableOrNull
    ) {
        SourceResolutionResult srr = new SourceResolutionResult(source, classifiedName, tableOrNull, null);

        ArrayList<Map.Entry<SQLQueryComplexName, SourceResolutionResult>> newSourceEntries = new ArrayList<>(5);
        newSourceEntries.add(Map.entry(classifiedName, srr));

        if (tableOrNull != null && classifiedName.parts.getFirst().getDefinition() instanceof SQLQuerySymbolByDbObjectDefinition subparent) {
            for (SQLQueryComplexName nameFragment = classifiedName.trimStart(); nameFragment != null; nameFragment = nameFragment.trimStart()) {
                newSourceEntries.add(Map.entry(nameFragment, srr));
            }
            SQLQueryComplexName synthesizedName = classifiedName;
            for (DBSObject o = subparent.getDbObject().getParentObject(); o != null && !(o instanceof DBPDataSource); o = o.getParentObject()) {
                String canonicalName = SQLUtils.identifierToCanonicalForm(this.connectionInfo.dialect, o.getName(), false, true);
                SQLQuerySymbolEntry entry = new SQLQuerySymbolEntry(classifiedName.syntaxNode, canonicalName, o.getName(), null);
                entry.setDefinition(new SQLQuerySymbolByDbObjectDefinition(o, SQLQuerySemanticUtils.inferSymbolClass(o)));
                synthesizedName = synthesizedName.prepend(entry);
                newSourceEntries.add(Map.entry(synthesizedName, srr));
            }
        }

        return this.setRowsSources(
            this.rowsSources.put(newSourceEntries),
            this.sourcesByLoweredAlias,
            this.dynamicTableSources,
            this.hasUnresolvedSource,
            this.relatedContextProvider
        );
    }

    /**
     * Associate alias with the resolved query source
     */
    @NotNull
    public final SQLQueryRowsSourceContext replaceWithAlias(
        @NotNull SQLQueryRowsSourceModel oldSource,
        @NotNull SQLQueryRowsSourceModel newSource,
        @NotNull SQLQuerySymbolEntry alias
    ) {
        List<Map.Entry<SQLQueryComplexName, SourceResolutionResult>> oldEntries = this.rowsSources.entrySet().stream()
            .filter(s -> s.getValue().source == oldSource).toList();

        DBSEntity oldEntryTable = oldEntries.isEmpty() ? null : oldEntries.getFirst().getValue().tableOrNull;
        SourceResolutionResult newEntry = new SourceResolutionResult(newSource, null, oldEntryTable, alias.getSymbol());

        return this.setRowsSources(
            this.rowsSources.remove(oldEntries),
            this.sourcesByLoweredAlias.put(alias.getName().toLowerCase(), newEntry),
            this.dynamicTableSources,
            this.hasUnresolvedSource,
            this.relatedContextProvider
        );
    }

    /**
     * Prepare new semantic context by introducing rows source
     */
    @NotNull
    public final SQLQueryRowsSourceContext appendCteSources(@NotNull List<Pair<SQLQuerySymbolEntry, SQLQueryRowsSourceModel>> sources) {
        ArrayList<Map.Entry<String, SourceResolutionResult>> newSourceEntries = new ArrayList<>(sources.size());
        for (Pair<SQLQuerySymbolEntry, ? extends SQLQueryRowsSourceModel> entry : sources) {
            SQLQuerySymbolEntry alias = entry.getFirst();
            if (alias != null) {
                SQLQueryRowsSourceModel sourceModel = entry.getSecond();
                SQLQueryComplexName name = new SQLQueryComplexName(alias.getSyntaxNode(), List.of(alias), 0, null);
                newSourceEntries.add(Map.entry(
                    alias.getName().toLowerCase(),
                    new SourceResolutionResult(sourceModel, name, null, alias.getSymbol())
                ));
            }
        }
        return this.setDynamicRowsSources(this.dynamicTableSources.put(newSourceEntries));
    }

    /**
     * Prepare new semantic context by hiding the common table expressions: for a place where only a real table can stand
     */
    @NotNull
    public final SQLQueryRowsSourceContext withoutCteSources() {
        return this.setDynamicRowsSources(UnmodifiableMap.emptyMap());
    }

    @NotNull
    public final SQLQueryRowsSourceContext setCteSourcesFrom(@NotNull SQLQueryRowsSourceContext context) {
        return this.setDynamicRowsSources(context.dynamicTableSources);
    }

    ////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

    /**
     * Return a collection of variables available
     */
    @NotNull
    public SQLQueryVariablesSubset getVariablesSubset() {
        return this.variablesSubset;
    }

    /**
     * Return information about the script variable used in the query by the specified name
     */
    @Nullable
    public SQLQueryVariableInfo resolveScriptVariable(@NotNull SQLQuerySymbolEntry name) {
        return this.variablesSubset.resolve(name);
    }

    /**
     * Register new variable into the context for it to be resolvable in the subsequent contexts
     */
    @NotNull
    public SQLQueryRowsSourceContext registerScriptVariable(
        @NotNull SQLQuerySymbolEntry name,
        @NotNull SQLQueryExprType type,
        @NotNull SQLQueryVariableInfo.OperationKind operationKind,
        int relativeOffset
    ) {
        return new SQLQueryRowsSourceContext(
            this,
            this.hasUnresolvedSource,
            this.rowsSources,
            this.dynamicTableSources,
            this.sourcesByLoweredAlias,
            this.relatedContextProvider,
            this.variablesSubset.appendVariable(name, type, operationKind, relativeOffset)
        );
    }

    /**
     * Create empty data context
     */
    @NotNull
    public SQLQueryRowsDataContext makeEmptyTuple() {
        return new SQLQueryRowsDataContext(
            this,
            Collections.emptyList(),
            Collections.emptyList()
        );
    }

    /**
     * Create row tuple model acting as a context for column references resolution
     */
    @NotNull
    public SQLQueryRowsDataContext makeTuple(
        @NotNull List<SQLQueryResultColumn> columns,
        @NotNull List<SQLQueryResultPseudoColumn> pseudoColumns
    ) {
        return new SQLQueryRowsDataContext(this, columns, pseudoColumns);
    }

    /**
     * Create row tuple model acting as a context for column references resolution
     */
    @NotNull
    public final SQLQueryRowsDataContext makeTuple(
        @Nullable SQLQueryRowsSourceModel source,
        @NotNull List<SQLQueryResultColumn> columns,
        @NotNull List<SQLQueryResultPseudoColumn> pseudoColumns
    ) {
        // TODO: review pseudoattributes behavior in DDL expressions (not handling for now)
        List<SQLQueryResultPseudoColumn> allPseudoColumns = source == null
            ? pseudoColumns
            : STMUtils.combineLists(this.connectionInfo.obtainRowsetPseudoColumns(source), pseudoColumns);
        return new SQLQueryRowsDataContext(this, columns, allPseudoColumns);
    }

    /**
     * Create row tuple model acting as a context for column references resolution
     */
    @NotNull
    public final SQLQueryRowsDataContext makeTuple(
        @Nullable SQLQueryRowsSourceModel source,
        @NotNull Pair<List<SQLQueryResultColumn>, List<SQLQueryResultPseudoColumn>> columnsAndPseudoColumns
    ) {
        return this.makeTuple(source, columnsAndPseudoColumns.getFirst(), columnsAndPseudoColumns.getSecond());
    }

    /**
     * Create row tuple model acting as a context for column references resolution
     */
    @NotNull
    public SQLQueryRowsDataContext makeJoinTuple(
        @NotNull List<SQLQueryResultColumn> columns,
        @NotNull List<SQLQueryResultPseudoColumn> pseudoColumns,
        @NotNull SQLQueryRowsDataContext.JoinInfo joinInfo
    ) {
        return new SQLQueryRowsDataContext(this, columns, pseudoColumns, joinInfo);
    }

    /**
     * Returns information about resolved sources with ability to separately provide tables and aliases used in the query
     */
    @NotNull
    public SQLQuerySourcesInfoCollection getKnownSources(boolean forQuerySubscope) {
        Set<SourceResolutionResult>  allSourceResolutions = new HashSet<>();

        // Local relations form a snapshot at this position, not a union of later query contexts.
        for (SQLQueryLocalVariableInfo binding : this.temporaryRelations.values()) {
            if (binding.rows() != null) {
                SQLQueryComplexName name = new SQLQueryComplexName(
                    binding.declaration().getSyntaxNode(), List.of(binding.declaration()), 0, null
                );
                allSourceResolutions.add(new SourceResolutionResult(
                    binding.rows(), name, null, binding.declaration().getSymbol()
                ));
            }
        }

        for (SQLQueryLocalVariableInfo binding : this.localVariables.getVisibleRowsVariables()) {
            if (binding.rows() != null) {
                SQLQueryComplexName name = new SQLQueryComplexName(
                    binding.declaration().getSyntaxNode(), List.of(binding.declaration()), 0, null);
                allSourceResolutions.add(new SourceResolutionResult(
                    binding.rows(), name, null, binding.declaration().getSymbol()));
            }
        }

        ListNode<SQLQueryRowsSourceContext> queue = ListNode.of(this);
        Set<SQLQueryRowsSourceContext> queued = new HashSet<>();
        queued.add(this);
        while (queue != null) {
            SQLQueryRowsSourceContext source = queue.data;
            queue = queue.next;

            allSourceResolutions.addAll(source.rowsSources.values());
            allSourceResolutions.addAll(source.sourcesByLoweredAlias.values());
            allSourceResolutions.addAll(source.dynamicTableSources.values());

            if (forQuerySubscope) {
                for (ListNode<SQLQueryRowsSourceContext> item = source.targetRowContexts; item != null; item = item.next) {
                    if (queued.add(item.data)) {
                        queue = ListNode.push(queue, item.data);
                    }
                }
            }
        }

        return new SQLQuerySourcesInfoCollection() {
            // combine inferred sources (from the underlying query expression) and dynamically provided (from the enclosing CTE)
            private final Map<SQLQueryRowsSourceModel, SourceResolutionResult> resolutionResults =
                allSourceResolutions.stream().collect(Collectors.toMap(s -> s.source, Function.identity()));

            @NotNull
            private final Set<DBSEntity> referencedTables = allSourceResolutions.stream()
                .map(s -> s.tableOrNull)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

            private final Set<String> aliasesInUse = allSourceResolutions.stream()
                .map(s -> s.aliasOrNull)
                .filter(Objects::nonNull)
                .map(SQLQuerySymbol::getName)
                .map(String::toLowerCase)
                .collect(Collectors.toSet());

            @NotNull
            @Override
            public Map<SQLQueryRowsSourceModel, SourceResolutionResult> getResolutionResults() {
                return this.resolutionResults;
            }

            @NotNull
            @Override
            public Set<DBSEntity> getReferencedTables() {
                return this.referencedTables;
            }

            @NotNull
            @Override
            public Set<String> getAliasesInUse() {
                return this.aliasesInUse;
            }
        };
    }

    @NotNull
    private SQLQueryRowsSourceContext setRowsSources(
        @NotNull UnmodifiableMap<SQLQueryComplexName, SourceResolutionResult> rowsSources,
        @NotNull UnmodifiableMap<String, SourceResolutionResult> sourcesByLoweredAlias,
        @NotNull UnmodifiableMap<String, SourceResolutionResult> dynamicTableSources,
        boolean hasUnresolvedSource,
        @Nullable Supplier<SQLQueryRowsDataContext> relatedContextProvider
    ) {
        return new SQLQueryRowsSourceContext(
            this,
            hasUnresolvedSource,
            rowsSources,
            dynamicTableSources,
            sourcesByLoweredAlias,
            relatedContextProvider,
            this.variablesSubset
        );
    }

    @NotNull
    private SQLQueryRowsSourceContext setDynamicRowsSources(@NotNull UnmodifiableMap<String, SourceResolutionResult> dynamicTableSources) {
        return new SQLQueryRowsSourceContext(
            this,
            this.hasUnresolvedSource,
            this.rowsSources,
            dynamicTableSources,
            this.sourcesByLoweredAlias,
            this.relatedContextProvider,
            this.variablesSubset
        );
    }

}
