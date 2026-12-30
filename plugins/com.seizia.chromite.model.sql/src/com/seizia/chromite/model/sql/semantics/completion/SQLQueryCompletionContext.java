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
package com.seizia.chromite.model.sql.semantics.completion;

import org.antlr.v4.runtime.misc.Interval;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.impl.struct.RelationalObjectType;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardLexer;
import com.seizia.chromite.model.lsm.sql.impl.syntax.SQLStandardParser;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.LocalCacheProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLSearchUtils;
import com.seizia.chromite.model.sql.completion.SQLCompletionRequest;
import com.seizia.chromite.model.sql.semantics.*;
import com.seizia.chromite.model.sql.semantics.context.*;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryMemberAccessEntry;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryModel;
import com.seizia.chromite.model.sql.semantics.model.SQLQueryTupleRefEntry;
import com.seizia.chromite.model.sql.semantics.model.select.SQLQueryRowsSourceModel;
import com.seizia.chromite.model.stm.LSMInspections;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.stm.STMTreeTermErrorNode;
import com.seizia.chromite.model.stm.STMTreeTermNode;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.*;
import org.jkiss.utils.Pair;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Completion context of the semantic completion engine
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: 호출문(CALL/EXEC) 뒤에 부를 수 있는 루틴과 패키지·스키마를 제안({@code prepareCallTargetCompletions}).
 *   이름 원천이 있었지만 테이블 자리가 아니라서 버려졌고, 프로시저 목록은 "프로시저도 제안" 설정이 켜져 있을 때만 읽었다.
 *   호출문은 루틴 이름을 기대하는 자리이므로 그 설정(SELECT·WHERE의 값 제안용)과 상관없이 제안한다 (docs/chromite/swing-sql-completion.md)
 * - 2026-12-15 Chromite: 값 자리에서 스키마·패키지 이름 뒤({@code SELECT dbo.fn})에 그 스키마의 루틴을 제안({@code collectPrefixedRoutines}).
 *   루틴 목록을 읽고도 결과를 버렸고, 스키마의 자식 목록에는 루틴이 없다. 설정은 이름 없는 값 자리와 같다
 *   (앱 변경 359, docs/chromite/swing-sql-completion.md)
 * - 2026-12-15 Chromite: 블록 안 문장 맨 앞에서 이름만으로 루틴을 부르는 방언(PL/SQL)이면 그 자리에서 호출 대상을 제안
 *   ({@code prepareBlockCallCompletions}, {@code isProceduralStatementStart}). 문법은 그 문장을 알 수 없는 토큰으로 두어 이름의
 *   원천이 없으므로, 문법을 바꾸지 않고 구문 트리에서 커서 앞 토큰으로 문장이 시작될 자리인지 본다. 이름이 대입받는 변수일 수도 있어
 *   "프로시저도 제안" 설정을 따른다 (앱 변경 387, docs/chromite/swing-sql-completion.md "PL/SQL 블록 안의 이름만 쓴 호출")
 * - 2026-12-29 Chromite: {@code @}로 시작하는 낱말에는 문법이 읽지 못한 자리에서도 변수를 제안({@code prepareTypedVariableCompletions}).
 *   {@code @}만 쓴 자리는 문법에 없는 글이라 열을 기대하는 자리로 보이지 않거나({@code UPDATE … SET a = @}) 구문 트리에 들지도 않는다
 *   ({@code VALUES (@}). 그래서 낱말을 글에서 읽는다 (작업 1170, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 * - 2026-12-30 Chromite: 모델이 읽지 않은 자리에서도 문장 앞 WITH의 이름을 앎 ({@code KnownRowsSources})
 *   (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 * - 2026-12-30 Chromite: 열 이름만 오는 자리(INSERT의 열 목록, SET 대상, USING)에서 첫 글자를 친 뒤에도 열을 제안
 *   ({@code isColumnNameTyped}) (작업 1339, docs/chromite/swing-sql-completion.md "열 이름의 첫 글자를 친 뒤")
 */
public abstract class SQLQueryCompletionContext {

    private static final Log log = Log.getLog(SQLQueryCompletionContext.class);

    private static final Set<String> statementStartKeywords = LSMInspections.prepareOffquerySyntaxInspection().predictedWords();
    private static final int statementStartKeywordMaxLength = statementStartKeywords.stream().mapToInt(String::length).max().orElse(0);

    private static final Set<SQLQuerySymbolClass> potentialKeywordPartClassification = Set.of(
        SQLQuerySymbolClass.UNKNOWN,
        SQLQuerySymbolClass.ERROR,
        SQLQuerySymbolClass.RESERVED
    );

    /**
     * Returns maximum length of all keywords
     */
    public static int getMaxKeywordLength() {
        return statementStartKeywordMaxLength;
    }

    /**
     * Empty completion context which always provides no completion items
     */
    public static SQLQueryCompletionContext prepareEmpty(int scriptItemOffset, int requestOffset) {
        return new SQLQueryCompletionContext(0, requestOffset) {

            @NotNull
            @Override
            public SQLQueryDataContextInfo getDataContext() {
                return SQLQueryDataContextInfo.empty();
            }

            @NotNull
            @Override
            public LSMInspections.SyntaxInspectionResult getInspectionResult() {
                return LSMInspections.SyntaxInspectionResult.EMPTY;
            }

            @NotNull
            @Override
            public Collection<SQLQueryCompletionSet> prepareProposal(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request
            ) {
                return List.of(new SQLQueryCompletionSet(getRequestOffset(), 0, Collections.emptyList()));
            }
        };
    }

    /**
     * Prepare completion context for the script item at given offset treating current position as outside-of-query
     */
    @NotNull
    public static SQLQueryCompletionContext prepareOffquery(int scriptItemOffset, int requestOffset) {
        return new SQLQueryCompletionContext(scriptItemOffset, requestOffset) {
            private static final LSMInspections.SyntaxInspectionResult syntaxInspectionResult = LSMInspections.prepareOffquerySyntaxInspection();
            private static final Pattern KEYWORD_FILTER_PATTERN = Pattern.compile("([a-zA-Z0-9]+)");

            @NotNull
            @Override
            public SQLQueryDataContextInfo getDataContext() {
                return SQLQueryDataContextInfo.empty();
            }

            @NotNull
            @Override
            public LSMInspections.SyntaxInspectionResult getInspectionResult() {
                return syntaxInspectionResult;
            }

            @NotNull
            @Override
            public Collection<SQLQueryCompletionSet> prepareProposal(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request
            ) {
                int lineStartOffset;
                String lineText;
                try {
                    IDocument doc = request.getDocument();
                    IRegion lineInfo = doc.getLineInformationOfOffset(this.getRequestOffset());
                    lineStartOffset = lineInfo.getOffset();
                    lineText = doc.get(lineStartOffset, lineInfo.getLength());
                } catch (BadLocationException ex) {
                    lineStartOffset = -1;
                    lineText = "";
                }

                // First keyword handling, when there is no query model
                Matcher m = KEYWORD_FILTER_PATTERN.matcher(lineText);
                SQLQueryWordEntry filter = null;
                if (m.find() && lineStartOffset >= 0) {
                    MatchResult mr = m.toMatchResult();
                    int inLineOffset = this.getRequestOffset() - lineStartOffset;
                    for (int i = 0; i < mr.groupCount(); i++) {
                        int start = mr.start(i);
                        int end = mr.end(i);
                        if (start <= inLineOffset && end >= inLineOffset) {
                            String filterKeyString = lineText.substring(m.start(), m.end()).toLowerCase();
                            int filterStart = start + lineStartOffset - scriptItemOffset;
                            filter = new SQLQueryWordEntry(filterStart, filterKeyString);
                            break;
                        }
                    }
                }

                List<SQLQueryCompletionSet> results = new ArrayList<>();
                this.prepareKeywordCompletions(statementStartKeywords, filter, results);
                return results;
            }
        };
    }

    private final int scriptItemOffset;
    private final int requestOffset;

    protected boolean searchInsideWords;

    private SQLQueryCompletionContext(int scriptItemOffset, int requestOffset) {
        this.scriptItemOffset = scriptItemOffset;
        this.requestOffset = requestOffset;
    }

    public int getOffset() {
        return this.scriptItemOffset;
    }

    public int getRequestOffset() {
        return this.requestOffset;
    }

    @NotNull
    public abstract SQLQueryDataContextInfo getDataContext();

    @NotNull
    public abstract LSMInspections.SyntaxInspectionResult getInspectionResult();

    @NotNull
    public Set<String> getAliasesInUse() {
        return Collections.emptySet();
    }

    /**
     * Returns contexts participating in identifiers resolution
     */
    @NotNull
    public Set<DBSObjectContainer> getExposedContexts() {
        return Collections.emptySet();
    }

    public boolean isColumnNameConflicting(String name) {
        return false;
    }

    /**
     * Whether the word at the caret is the name of a column where nothing but one can stand: in the columns of an INSERT, in SET or
     * in USING. The syntax inspection does not tell it: inside a name the grammar expects no other name.
     */
    public boolean isColumnNameTyped() {
        return false;
    }

    /**
     * Prepare a set of completion proposal items for a given position in the text of the script item
     */
    @NotNull
    public abstract Collection<SQLQueryCompletionSet> prepareProposal(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLCompletionRequest request
    );

    @NotNull
    protected SQLQueryWordEntry makeFilterInfo(@Nullable SQLQueryWordEntry filterKey, @NotNull String filterString) {
        return new SQLQueryWordEntry(filterKey == null ? -1 : (this.getOffset() + filterKey.offset), filterString);
    }

    /**
     * Prepare completion context for the script item in the given contexts (execution, syntax and semantics)
     */
    public static SQLQueryCompletionContext prepare(
        @NotNull SQLScriptItemAtOffset scriptItem,
        int requestOffset,
        @Nullable DBCExecutionContext dbcExecutionContext,
        @NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult,
        @NotNull SQLQueryModel.LexicalContextResolutionResult context,
        @Nullable SQLQueryLexicalScopeItem lexicalItem,
        @NotNull STMTreeNode[] nameNodes,
        boolean hasPeriod,
        @Nullable STMTreeNode currentTerm,
        boolean blockCallStart,
        @NotNull SQLQueryModel model
    ) {
        return new SQLQueryCompletionContext(scriptItem.offset, requestOffset) {
            private final Set<DBSObjectContainer> exposedContexts = SQLQueryCompletionContext.obtainExposedContexts(dbcExecutionContext);
            private Map<String, Boolean> columnNameConflicts = null;

            private SQLQueryDataContextInfo nearestContext = SQLQueryDataContextInfo.empty();
            private SQLQueryDataContextInfo deepestContext = SQLQueryDataContextInfo.empty();

            private AssociationsResolutionContext associationsResolutionContext = null;

            private void setContextInfo(SQLQueryDataContextInfo contextInfo) {
                this.nearestContext = contextInfo;
                this.deepestContext = contextInfo;
            }

            private void tryApplyOriginContext() {
                if (context.symbolsOrigin() instanceof SQLQuerySymbolOrigin.RowsSourceRef rowsSourceOrigin) {
                    this.setContextInfo(SQLQueryDataContextInfo.makeFor(rowsSourceOrigin.getRowsSourceContext()));
                } else if (context.symbolsOrigin() instanceof SQLQuerySymbolOrigin.RowsDataRef rowsDataOrigin) {
                    this.setContextInfo(SQLQueryDataContextInfo.makeFor(rowsDataOrigin.getRowsDataContext()));
                }
            }

            @NotNull
            private AssociationsResolutionContext getAssociationsContext(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLQueryDataContextInfo context,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                return this.associationsResolutionContext != null
                    && this.associationsResolutionContext.context == context
                    && this.associationsResolutionContext.filterOrNull == filterOrNull ? this.associationsResolutionContext : (
                        this.associationsResolutionContext = new AssociationsResolutionContext(monitor, context, filterOrNull)
                    );
            }

            @NotNull
            @Override
            public SQLQueryDataContextInfo getDataContext() {
                return this.deepestContext;
            }

            @NotNull
            @Override
            public LSMInspections.SyntaxInspectionResult getInspectionResult() {
                return syntaxInspectionResult;
            }

            @NotNull
            @Override
            public Set<String> getAliasesInUse() {
                return this.nearestContext.getKnownSources().getAliasesInUse();
            }

            @NotNull
            @Override
            public Set<DBSObjectContainer> getExposedContexts() {
                return this.exposedContexts;
            }

            @NotNull
            @Override
            public Collection<SQLQueryCompletionSet> prepareProposal(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request
            ) {
                this.searchInsideWords = request.getContext().isSearchInsideNames();

                int position = this.getRequestOffset() - this.getOffset();
                
                SQLQueryWordEntry currentWord = this.obtainCurrentWord(currentTerm, position);
                List<SQLQueryWordEntry> parts = this.obtainIdentifierParts(position);

                List<SQLQueryCompletionSet> completionSets = new LinkedList<>();

                if (lexicalItem != null) {
                    this.prepareLexicalItemCompletions(monitor, request, lexicalItem, position, parts, completionSets);
                }  else if (this.nameNodesAreUseful(parts)) {
                    this.tryApplyOriginContext();
                    this.prepareInspectedIdentifierCompletions(monitor, request, parts, completionSets);
                } else if (context.symbolsOrigin() != null
                    && !(context.symbolsOrigin() instanceof SQLQuerySymbolOrigin.KnownRowsSources)
                ) {
                    this.accomplishFromKnownOrigin(monitor, request, context.symbolsOrigin(), null, completionSets);
                } else if (syntaxInspectionResult.expectingIdentifier()) {
                    this.tryApplyOriginContext();
                    this.prepareInspectedIdentifierCompletions(monitor, request, parts, completionSets);
                } else {
                    this.tryApplyOriginContext();
                    this.prepareInspectedFreeCompletions(monitor, request, completionSets);
                }

                if (blockCallStart && request.getContext().isSearchProcedures()) {
                    this.prepareBlockCallCompletions(monitor, request, parts, completionSets);
                }

                boolean keywordsAllowed = (lexicalItem == null || (lexicalItem.getOrigin() != null && !lexicalItem.getOrigin().isChained()) || (lexicalItem.getSymbolClass() != null && potentialKeywordPartClassification.contains(lexicalItem.getSymbolClass()))) && !hasPeriod;
                if (keywordsAllowed) {
                    this.prepareKeywordCompletions(syntaxInspectionResult.predictedWords(), currentWord, completionSets);
                }

                completionSets.removeIf(c -> c == null || c.getItems().isEmpty());

                this.prepareTypedVariableCompletions(request, completionSets);

                return completionSets;
            }

            /**
             * The variables for a word that starts as one, wherever it stands: the grammar does not know the prefix alone, so
             * such a word is no name of the syntax tree, or not even in it. Proposals that match the word are left as they are.
             */
            private void prepareTypedVariableCompletions(
                @NotNull SQLCompletionRequest request,
                @NotNull List<SQLQueryCompletionSet> completionSets
            ) {
                int wordStart = findVariableWordStart(request);
                if (wordStart < this.getOffset() || completionSets.stream().anyMatch(s -> s.getReplacementPosition() == wordStart)) {
                    return;
                }
                if (nameNodes.length > 0 && syntaxInspectionResult.expectingTableReference()
                    && !syntaxInspectionResult.expectingColumnReference()
                    && findLastTermBefore(model.getSyntaxNode(), wordStart - this.getOffset()) instanceof STMTreeTermNode
                ) {
                    // Only a table variable can stand here, and none matches. Behind text the grammar did not read, what it
                    // expects is not for this place.
                    return;
                }
                SQLQueryWordEntry word;
                try {
                    word = new SQLQueryWordEntry(
                        wordStart - this.getOffset(), request.getDocument().get(wordStart, this.getRequestOffset() - wordStart));
                } catch (BadLocationException e) {
                    log.debug(e);
                    return;
                }
                List<SQLQueryCompletionItem> variables = this.prepareVariableCompletions(
                    this.deepestContext.getLocalVariables(), model.getScriptVariables().getVariables(), word);
                if (!variables.isEmpty()) {
                    // What was found without the word is for a place where nothing is typed yet
                    completionSets.clear();
                    this.makeFilteredCompletionSet(word, variables, completionSets);
                }
            }

            private void prepareInspectedFreeCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull List<SQLQueryCompletionSet> completionSets
            ) {
                if ((syntaxInspectionResult.expectingColumnName() || syntaxInspectionResult.expectingColumnReference())
                    && nameNodes.length == 0
                ) {
                    this.prepareNonPrefixedColumnCompletions(monitor, request, this.deepestContext, null, completionSets);
                }
                if (syntaxInspectionResult.expectingTableReference() && nameNodes.length == 0) {
                    this.prepareTableCompletions(monitor, request, this.deepestContext.getKnownSources(), null, completionSets);
                }
            }

            private boolean nameNodesAreUseful(@NotNull List<SQLQueryWordEntry> parts) {
                return nameNodes.length > 0 && (parts.size() > 1 || (parts.size() == 1 && parts.get(0) != null));
            }

            @Nullable
            private SQLQueryWordEntry obtainCurrentWord(STMTreeNode currentTerm, int position) {
                if (currentTerm == null) {
                    return null;
                }
                Interval wordRange = currentTerm.getRealInterval();
                if (wordRange.b >= position - 1 && ((currentTerm instanceof STMTreeTermNode t && t.symbol.getType() != SQLStandardLexer.Period) || currentTerm instanceof STMTreeTermErrorNode)) {
                    return new SQLQueryWordEntry(wordRange.a, currentTerm.getTextContent().substring(0, position - currentTerm.getRealInterval().a));
                } else {
                    return null;
                }
            }

            private void prepareInspectedIdentifierCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull List<SQLQueryWordEntry> parts,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                List<SQLQueryWordEntry> prefix = parts.subList(0, parts.size() - 1);
                SQLQueryWordEntry tail = parts.get(parts.size() - 1);
                if (tail != null) {
                    String[][] quoteStrs = request.getContext().getDataSource().getSQLDialect().getIdentifierQuoteStrings();
                    if (quoteStrs != null && quoteStrs.length > 0) {
                        // The "word" being accomplished may be a quoted or a beginning of the quoted identifier,
                        // so we should remove potential quotes.
                        // TODO Consider identifiers containing escape-sequences
                        String qp = Stream.of(quoteStrs).flatMap(ss -> Stream.of(ss)).map(Pattern::quote).distinct()
                            .collect(Collectors.joining("|"));
                        tail = new SQLQueryWordEntry(tail.offset, tail.string.replaceAll(qp, ""));

                        // TODO Consider force identifier quotation (see testQuotedNamesCompletion)
                    }
                }

                // using inferred context when semantics didn't provide the origin
                SQLQueryDataContextInfo defaultContext = this.deepestContext;

                if (syntaxInspectionResult.expectingColumnReference() || syntaxInspectionResult.expectingColumnName()) {
                    this.accomplishColumnReference(monitor, request, defaultContext, prefix, tail, results);
                } else if (syntaxInspectionResult.expectingTableReference()) {
                    this.accomplishTableReference(monitor, request, defaultContext, prefix, tail, results);
                } else {
                    // do nothing
                }
            }

            private void accomplishTableReference(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQueryDataContextInfo context,
                @NotNull List<SQLQueryWordEntry> prefix,
                @Nullable SQLQueryWordEntry tail,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                if (dbcExecutionContext == null || dbcExecutionContext.getDataSource() == null || !DBStructUtils.isConnectedContainer(dbcExecutionContext.getDataSource())) {
                    // do nothing
                } else if (prefix.isEmpty()) {
                    this.prepareTableCompletions(monitor, request, context.getKnownSources(), tail, results);
                } else {
                    List<String> contextName = prefix.stream().map(e -> e.string).collect(Collectors.toList());
                    DBSObject prefixObject = SQLSearchUtils.findObjectByFQN(
                        monitor,
                        (DBSObjectContainer) dbcExecutionContext.getDataSource(),
                        dbcExecutionContext,
                        contextName,
                        false,
                        request.getWordDetector()
                    );

                    if (prefixObject != null) {
                        SQLQueryCompletionItem.ContextObjectInfo prefixInfo = this.prepareContextInfo(prefix, tail, prefixObject);
                        List<SQLQueryCompletionItem> items = this.accomplishTableReferences(
                            monitor,
                            request,
                            context.getKnownSources(),
                            prefixObject,
                            prefixInfo,
                            tail
                        );
                        this.makeFilteredCompletionSet(prefix.isEmpty() ? tail : prefix.get(0), items, results);
                    } else {
                        // do nothing
                    }
                }
            }

            private List<SQLQueryCompletionItem> accomplishTableReferences(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @NotNull DBSObject prefixContext,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo prefixInfo,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                LinkedList<SQLQueryCompletionItem> items = new LinkedList<>();
                if (prefixContext instanceof DBSObjectContainer container) {
                    Set<Class<?>> expectedTypes = new HashSet<>();
                    expectedTypes.add(DBSSchema.class);
                    expectedTypes.add(DBSCatalog.class);
                    expectedTypes.add(DBSTable.class);
                    expectedTypes.add(DBSView.class);
                    expectedTypes.add(DBSAlias.class);
                    if (request.getContext().isSearchProcedures()) {
                        expectedTypes.add(DBSProcedure.class);
                        expectedTypes.add(DBSPackage.class);
                    }
                    try {
                        this.collectImmediateChildren(
                            monitor,
                            knownSources,
                            List.of(container),
                            o -> expectedTypes.stream().anyMatch(c -> c.isAssignableFrom(o.getClass())),
                            prefixInfo,
                            filterOrNull,
                            items
                        );
                    } catch (DBException e) {
                        log.error(e);
                    }
                }
                return items;
            }

            private void collectImmediateChildren(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @NotNull Collection<DBSObjectContainer> containers,
                @Nullable Predicate<DBSObject> filter,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObjext,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull LinkedList<SQLQueryCompletionItem> accumulator
            ) throws DBException {
                AssociationsResolutionContext associations = this.getAssociationsContext(monitor, this.deepestContext, filterOrNull);
                for (DBSObjectContainer container : containers) {
                    Collection<? extends DBSObject> children = container.getChildren(monitor);
                    for (DBSObject child : children) {
                        if (!DBUtils.isHiddenObject(child) && (filter == null || filter.test(child))) {
                            SQLQueryWordEntry childName = makeFilterInfo(filterOrNull, child.getName());
                            int score = childName.matches(filterOrNull, this.searchInsideWords);
                            if (score > 0) {
                                if (child instanceof DBSEntity o && (child instanceof DBSTable || child instanceof DBSView)) {
                                    accumulator.addLast(SQLQueryCompletionItem.forRealTable(
                                        score, childName, contextObjext, o,
                                        knownSources.getReferencedTables().contains(o),
                                        associations.hasRelatedAssociationsWithTable(o)
                                    ));
                                } else {
                                    accumulator.addLast(this.makeDbObjectCompletionItem(score, childName, contextObjext, child));
                                }
                            }
                        }
                    }
                }
            }

            private SQLQueryCompletionItem makeDbObjectCompletionItem(
                int score,
                @NotNull SQLQueryWordEntry childName,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObjext,
                @NotNull DBSObject child
            ) {
                SQLQueryCompletionItem item;
                if (child instanceof DBSProcedure p) {
                    item = SQLQueryCompletionItem.forProcedureObject(score, childName, contextObjext, p);
                } else if (child instanceof DBSDataType type) {
                    item = SQLQueryCompletionItem.forDbDataType(score, childName, contextObjext, type);
                } else if (child instanceof DBSCatalog p) {
                    item = SQLQueryCompletionItem.forDbCatalogObject(score, childName, contextObjext, child);
                } else if (child instanceof DBSSchema p) {
                    item = SQLQueryCompletionItem.forDbSchemaObject(score, childName, contextObjext, child);
                } else {
                    item = SQLQueryCompletionItem.forDbObject(score, childName, contextObjext, child);
                }
                return item;
            }

            @NotNull
            private void accomplishColumnReference(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQueryDataContextInfo context,
                @NotNull List<SQLQueryWordEntry> prefix,
                @Nullable SQLQueryWordEntry tail,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                if (prefix.size() > 0) { // table-ref-prefixed column
                    this.preparePrefixedColumnCompletions(context, prefix, tail, results);
                } else { // table-ref not introduced yet or non-prefixed column, so try both cases
                    this.prepareNonPrefixedColumnCompletions(monitor, request, context, tail, results);
                }
            }

            private void preparePrefixedColumnCompletions(
                @NotNull SQLQueryDataContextInfo context,
                @NotNull List<SQLQueryWordEntry> prefix,
                @Nullable SQLQueryWordEntry tail,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                LinkedList<SQLQueryCompletionItem> byAliasItems = new LinkedList<>();
                LinkedList<SQLQueryCompletionItem> byFullNameItems = new LinkedList<>();

                for (SourceResolutionResult rr : context.getKnownSources().getResolutionResults().values()) {

                    boolean sourceAliasMatch;
                    if (prefix.size() == 1) {
                        SQLQueryWordEntry mayBeAliasName = prefix.get(0);
                        sourceAliasMatch = rr.aliasOrNull != null && rr.aliasOrNull.getName().equalsIgnoreCase(mayBeAliasName.filterString);
                    } else {
                        sourceAliasMatch = false;
                    }

                    boolean sourceFullnameMatch;
                    if (rr.tableOrNull != null) {
                        List<String> parts = SQLQueryCompletionItem.prepareQualifiedNameParts(rr.tableOrNull, null);
                        int partsMatched = 0;
                        for (int i = prefix.size() - 1, j = parts.size() - 1; i >= 0 && j >= 0; i--, j--) {
                            if (parts.get(j).equalsIgnoreCase(prefix.get(i).filterString)) { // TODO consider comparison mode here
                                partsMatched++;
                            }
                        }
                        sourceFullnameMatch = partsMatched == prefix.size();
                    } else {
                        sourceFullnameMatch = false;
                    }

                    if (sourceAliasMatch || sourceFullnameMatch) {
                        for (SQLQueryResultColumn c : rr.source.getRowsDataContext().getColumnsList()) {
                            SQLQueryWordEntry key = makeFilterInfo(tail, c.symbol.getName());
                            int nameScore = key.matches(tail, this.searchInsideWords);
                            if (nameScore > 0) {
                                if (sourceAliasMatch) {
                                    byAliasItems.addLast(SQLQueryCompletionItem.forSubsetColumn(nameScore, key, c, rr, false));
                                }
                                if (sourceFullnameMatch) {
                                    byFullNameItems.addLast(SQLQueryCompletionItem.forSubsetColumn(nameScore, key, c, rr, true));
                                }
                            }
                        }
                    }
                }

                if (byAliasItems.size() > 0) {
                    this.makeFilteredCompletionSet(tail, byAliasItems, results);
                }
                if (byFullNameItems.size() > 0) {
                    this.makeFilteredCompletionSet(prefix.get(0), byFullNameItems, results);
                }
            }

            /**
             * Prepare list of completion items intended to accomplish complex name
             * referencing relevant entity for the value expression context
             * based on existing prefix resolved for a certain database object:
             * <pre>
             *     dbName.schemaName.|
             *                ^     ^
             *                |     |
             *    [prefixContext] [objFromObj origin of the member access entry]
             *
             *     dbName.schemaName.something|
             *                          ^
             *                          |
             *                       [filter word]
             * </pre>
             */
            private List<SQLQueryCompletionItem> accomplishQualifiedValueReferences(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @NotNull DBSObject prefixContext,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo prefixInfo,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                Map<DBSObject, SourceResolutionResult> knownTables = knownSources.getResolutionResults()
                    .values().stream()
                    .filter(rr -> rr.referenceName != null && rr.tableOrNull != null)
                    .collect(Collectors.toMap(rr -> rr.tableOrNull, Function.identity()));
                LinkedList<SQLQueryCompletionItem> items = new LinkedList<>();
                SourceResolutionResult currentTableSource = knownTables.get(prefixContext);
                if (currentTableSource != null) {
                    for (SQLQueryResultColumn c : currentTableSource.source.getRowsDataContext().getColumnsList()) {
                        SQLQueryWordEntry key = makeFilterInfo(filterOrNull, c.symbol.getName());
                        int nameScore = key.matches(filterOrNull, this.searchInsideWords);
                        if (nameScore > 0) {
                            items.addLast(SQLQueryCompletionItem.forSubsetColumn(nameScore, key, c, currentTableSource, false));
                        }
                    }
                } else if (prefixContext instanceof DBSObjectContainer container) {
                    Set<Class<?>> expectedTypes = new HashSet<>();
                    expectedTypes.add(DBSSchema.class);
                    expectedTypes.add(DBSCatalog.class);
                    expectedTypes.add(DBSTable.class);
                    expectedTypes.add(DBSView.class);
                    if (request.getContext().isSearchProcedures()) {
                        expectedTypes.add(DBSProcedure.class);
                        expectedTypes.add(DBSPackage.class);
                    }
                    expectedTypes.add(DBSSequence.class);
                    try {
                        this.collectImmediateChildren(
                            monitor,
                            knownSources,
                            List.of(container),
                            makeObjectForValueRefFilterPredicate(expectedTypes, knownTables),
                            prefixInfo,
                            filterOrNull,
                            items
                        );
                    } catch (DBException e) {
                        log.error(e);
                    }
                }
                return items;
            }

            @NotNull
            private static Predicate<DBSObject> makeObjectForValueRefFilterPredicate(
                Set<Class<?>> expectedTypes,
                Map<DBSObject, SourceResolutionResult> knownTables
            ) {
                return object -> expectedTypes.stream().anyMatch(expectedTypeClass -> expectedTypeClass.isAssignableFrom(object.getClass()))
                    && (!(object instanceof DBSView || object instanceof DBSTable) || knownTables.containsKey(object));
            }

            private void prepareObjectComponentCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull DBSObject object,
                @NotNull SQLQueryWordEntry componentNamePart,
                @NotNull List<Class<? extends DBSObject>> componentTypes,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                try {
                    Collection<? extends DBSObject> components;
                    if (object instanceof DBSEntity entity) {
                        List<? extends DBSEntityAttribute> attrs = entity.getAttributes(monitor);
                        if (attrs != null) {
                            components = attrs;
                        } else {
                            components = Collections.emptyList();
                        }
                    } else if (object instanceof DBSObjectContainer container && DBStructUtils.isConnectedContainer(container)) {
                        components = container.getChildren(monitor);
                    } else {
                        components = Collections.emptyList();
                    }

                    LinkedList<SQLQueryCompletionItem> items = new LinkedList<>();
                    for (DBSObject o : components) {
                        if (componentTypes.stream().anyMatch(t -> t.isInstance(o))) {
                            SQLQueryWordEntry filter = makeFilterInfo(componentNamePart, o.getName());
                            int score = filter.matches(componentNamePart, this.searchInsideWords);
                            if (score > 0) {
                                items.addLast(this.makeDbObjectCompletionItem(score, filter, null, o));
                            }
                        }
                    }
                    this.makeFilteredCompletionSet(componentNamePart, items, results);
                } catch (DBException ex) {
                    log.error(ex);
                }
            }

            private List<SQLQueryWordEntry> obtainIdentifierParts(int position) {
                List<SQLQueryWordEntry> parts = new ArrayList<>(nameNodes.length);
                int i = 0;
                for (; i < nameNodes.length; i++) {
                    STMTreeNode term = nameNodes[i];
                    if ((term instanceof STMTreeTermNode t && t.symbol.getType() != SQLStandardLexer.Period)||term instanceof  STMTreeTermErrorNode) {
                        if (term.getRealInterval().b + 1 < position) {
                            parts.add(new SQLQueryWordEntry(term.getRealInterval().a, term.getTextContent()));
                        } else {
                            break;
                        }
                    }
                }
                STMTreeNode currentNode = i >= nameNodes.length ? null : nameNodes[i];
                String currentPart = currentNode == null
                    ? null
                    : currentNode.getTextContent().substring(0, position - currentNode.getRealInterval().a);
                parts.add(currentPart == null ? null : new SQLQueryWordEntry(currentNode.getRealInterval().a, currentPart));
                return parts;
            }

            private SQLQuerySymbolDefinition unrollSymbolDefinition(SQLQuerySymbolDefinition def) {
                while (def instanceof SQLQuerySymbolEntry entry) {
                    def = entry.getDefinition();
                }
                return def;
            }

            private void prepareLexicalItemCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQueryLexicalScopeItem lexicalItem,
                int position,
                List<SQLQueryWordEntry> parts,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                if (lexicalItem instanceof SQLQueryTupleRefEntry tupleRef) {
                    this.accomplishFromKnownOriginOrFallback(monitor, request, tupleRef.getOrigin(), null, parts, results);
                } else if (lexicalItem instanceof SQLQueryMemberAccessEntry entry) {
                    this.accomplishFromKnownOriginOrFallback(monitor, request, entry.getOrigin(), null, parts, results);
                } else if (lexicalItem instanceof SQLQuerySymbolEntry entry) {
                    Interval nameRange = entry.getSyntaxNode().getRealInterval();
                    SQLQueryWordEntry namePart = new SQLQueryWordEntry(nameRange.a, entry.getRawName().substring(0, position - nameRange.a));
                    this.accomplishFromKnownOriginOrFallback(monitor, request, entry.getOrigin(), namePart, parts, results);
                } else {
                    throw new UnsupportedOperationException("Unexpected lexical item kind to complete " + lexicalItem.getClass().getName());
                }
            }

            private void accomplishFromKnownOriginOrFallback(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @Nullable SQLQuerySymbolOrigin origin,
                @Nullable SQLQueryWordEntry originBasedFilterOrNull,
                @NotNull List<SQLQueryWordEntry> parts,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                if (origin != null) {
                    this.accomplishFromKnownOrigin(monitor, request, origin, originBasedFilterOrNull, results);
                } else if (this.nameNodesAreUseful(parts)) {
                    this.prepareInspectedIdentifierCompletions(monitor, request, parts, results);
                } else {
                    // do nothing
                }
            }

            /**
             * Provide completion sets to the results list based on the current query symbols origin
             */
            private void accomplishFromKnownOrigin(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySymbolOrigin origin,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                SQLQueryCompletionContext completionContext = this;
                boolean isTypedName = filterOrNull != null && this.isColumnNameTyped();
                if (!origin.isChained() && !isTypedName && !origin.isApplicable(syntaxInspectionResult)) {
                    return;
                }
                origin.apply(new SQLQuerySymbolOrigin.Visitor() {
                    @Override
                    public void visitDbObjectFromDbObject(SQLQuerySymbolOrigin.DbObjectFromDbObject origin) {
                        SQLQueryCompletionItem.ContextObjectInfo prefix = new SQLQueryCompletionItem.ContextObjectInfo(
                            "",
                            origin.getObject(),
                            true
                        );
                        SQLQueryDataContextInfo contextInfo = SQLQueryDataContextInfo.makeFor(origin.getRowsContext());
                        setContextInfo(contextInfo);
                        switch (origin.getFilterMode()) {
                            case DEFAULT -> this.prepareDefaultObjectCompletion(prefix, origin.getMemberTypes());
                            case ROWSET -> {
                                makeFilteredCompletionSet(
                                    filterOrNull,
                                    accomplishTableReferences(
                                        monitor,
                                        request,
                                        deepestContext.getKnownSources(),
                                        prefix.object(),
                                        prefix,
                                        filterOrNull
                                    ),
                                    results
                                );
                                if (origin.getObject() instanceof DBSObjectContainer c) {
                                    prepareProceduresCompletions(monitor, request, contextInfo.getKnownSources(), List.of(c), filterOrNull);
                                }
                            }
                            case VALUE, FUNCTION -> {
                                List<SQLQueryCompletionItem> items = accomplishQualifiedValueReferences(
                                    monitor,
                                    request,
                                    deepestContext.getKnownSources(),
                                    prefix.object(),
                                    prefix,
                                    filterOrNull
                                );
                                if (origin.getObject() instanceof DBSObjectContainer c) {
                                    collectPrefixedRoutines(monitor, request, c, prefix, filterOrNull, items);
                                }
                                makeFilteredCompletionSet(filterOrNull, items, results);
                            }
                            case OBJECT, TABLE, TYPE -> {
                                if (origin.getObject() instanceof DBSObjectContainer objectContainer) {
                                    List<DBSObjectContainer> contexts = List.of(objectContainer);
                                    DBSObjectType objectTypesToPropose = switch (origin.getFilterMode()) {
                                        case TABLE -> RelationalObjectType.TYPE_TABLE;
                                        case TYPE -> RelationalObjectType.TYPE_DATA_TYPE;
                                        default -> RelationalObjectType.TYPE_UNKNOWN;
                                    };
                                    prepareObjectCompletions(
                                        monitor,
                                        request,
                                        deepestContext.getKnownSources(),
                                        contexts,
                                        prefix,
                                        Set.of(objectTypesToPropose),
                                        filterOrNull,
                                        results
                                    );
                                    prepareContextSchemasAndCatalogs(monitor, contexts, prefix, filterOrNull, results);
                                }
                            }
                            case CALL -> {
                                if (origin.getObject() instanceof DBSObjectContainer objectContainer) {
                                    List<DBSObjectContainer> contexts = List.of(objectContainer);
                                    prepareCallTargetCompletions(
                                        monitor, request, deepestContext.getKnownSources(), contexts, prefix, filterOrNull, results
                                    );
                                    prepareContextSchemasAndCatalogs(monitor, contexts, prefix, filterOrNull, results);
                                }
                            }
                            default -> throw new UnsupportedOperationException("Unexpected filter mode: " + origin.getFilterMode());
                        };
                    }

                    /**
                     * Default completion proposals preparation behavior for object-from-object symbols origin
                     */
                    private void prepareDefaultObjectCompletion(
                        @NotNull SQLQueryCompletionItem.ContextObjectInfo prefix,
                        @NotNull Set<DBSObjectType> memberTypes
                    ) {
                        if (memberTypes.size() == 1 && (memberTypes.contains(RelationalObjectType.TYPE_UNKNOWN) || memberTypes.isEmpty())) {
                            makeFilteredCompletionSet(
                                filterOrNull,
                                accomplishTableReferences(
                                    monitor,
                                    request,
                                    deepestContext.getKnownSources(),
                                    prefix.object(),
                                    prefix,
                                    filterOrNull
                                ),
                                results
                            );
                        } else if (prefix.object() instanceof DBSObjectContainer container) {
                            prepareObjectCompletions(
                                monitor,
                                request,
                                deepestContext.getKnownSources(),
                                List.of(container),
                                prefix,
                                memberTypes,
                                filterOrNull,
                                results
                            );
                        }
                    }

                    @Override
                    public void visitDbObjectRef(SQLQuerySymbolOrigin.DbObjectRef origin) {
                        SQLQueryDataContextInfo contextInfo = SQLQueryDataContextInfo.makeFor(origin.getRowsSourceContext());
                        setContextInfo(contextInfo);

                        if (origin.getFilterMode() == SQLQuerySymbolOrigin.DbObjectFilterMode.CALL) {
                            Collection<DBSObjectContainer> container = obtainDefaultContext(monitor, request);
                            if (container != null) {
                                prepareCallTargetCompletions(
                                    monitor, request, contextInfo.getKnownSources(), container, null, filterOrNull, results
                                );
                            }
                            prepareContextSchemasAndCatalogs(monitor, exposedContexts, null, filterOrNull, results);
                        } else if (origin.isIncludingRowsets()) {
                            prepareTableCompletions(monitor, request, contextInfo.getKnownSources(), filterOrNull, results);
                        } else {
                            Collection<DBSObjectContainer> container = obtainDefaultContext(monitor, request);
                            if (container != null) {
                                prepareObjectCompletions(
                                    monitor,
                                    request,
                                    contextInfo.getKnownSources(),
                                    container,
                                    null,
                                    origin.getObjectTypes(),
                                    filterOrNull,
                                    results
                                );
                            }
                            prepareContextSchemasAndCatalogs(monitor, exposedContexts, null, filterOrNull, results);
                        }
                    }

                    @Override
                    public void visitColumnRefFromReferencedContext(SQLQuerySymbolOrigin.ColumnRefFromReferencedContext origin) {
                        makeFilteredCompletionSet(filterOrNull, prepareTupleColumns(
                            SQLQueryDataContextInfo.makeFor(origin.getRowsSource().source.getRowsDataContext()),
                            filterOrNull,
                            false
                        ), results);
                    }

                    @Override
                    public void visitMemberOfType(SQLQuerySymbolOrigin.MemberOfType origin) {
                        accomplishMemberReference(monitor, origin.getType(), filterOrNull, results);
                    }

                    @Override
                    public void visitRowsSourceRef(@NotNull SQLQuerySymbolOrigin.RowsSourceRef rowsSourceRef) {
                        SQLQuerySourcesInfoCollection knownSources = rowsSourceRef.getRowsSourceContext().getKnownSources(false);
                        setContextInfo(SQLQueryDataContextInfo.makeFor(rowsSourceRef.getRowsSourceContext()));
                        prepareTableCompletions(monitor, request, knownSources, filterOrNull, results);
                    }

                    @Override
                    public void visitRowsDataRef(@NotNull SQLQuerySymbolOrigin.RowsDataRef rowsDataRef) {
                        SQLQueryDataContextInfo contextInfo = SQLQueryDataContextInfo.makeFor(rowsDataRef.getRowsDataContext());
                        setContextInfo(contextInfo);
                        prepareNonPrefixedColumnCompletions(monitor, request, contextInfo, filterOrNull, results);
                    }

                    @Override
                    public void visitExpandableRowsTupleRef(SQLQuerySymbolOrigin.ExpandableRowsTupleRef origin) {
                        SQLQueryRowsDataContext tupleSource = origin.getReferencedSource() != null
                            ? origin.getReferencedSource().source.getRowsDataContext()
                            : origin.getRowsDataContext();

                        SQLQueryDataContextInfo contextInfo = SQLQueryDataContextInfo.makeFor(tupleSource);
                        setContextInfo(contextInfo);
                        prepareTupleRefExpansionCompletiom(origin.getPlaceholder(), contextInfo, request, completionContext, monitor, results);
                    }

                    @Override
                    public void visitColumnNameFromRowsData(SQLQuerySymbolOrigin.ColumnNameFromRowsData origin) {
                        SQLQueryDataContextInfo contextInfo = SQLQueryDataContextInfo.makeFor(origin.getRowsDataContext());
                        setContextInfo(contextInfo);
                        makeFilteredCompletionSet(filterOrNull, prepareTupleColumns(contextInfo, filterOrNull, false), results);
                    }

                    @Override
                    public void visitSyntaxBasedFromRowsData(SQLQuerySymbolOrigin.SyntaxBasedFromRowsData origin) {
                        SQLQueryDataContextInfo contextInfo = SQLQueryDataContextInfo.makeFor(origin.getRowsDataContext());
                        setContextInfo(contextInfo);
                        prepareInspectedFreeCompletions(monitor, request, results);
                    }

                    @Override
                    public void visitScriptVariableRef(SQLQuerySymbolOrigin.ScriptVariableRef origin) {
                        SQLQueryDataContextInfo contextInfo = SQLQueryDataContextInfo.makeFor(origin.getRowsSourceContext());
                        setContextInfo(contextInfo);
                        makeFilteredCompletionSet(filterOrNull, prepareVariableCompletions(
                            contextInfo.getLocalVariables(), contextInfo.getVariablesList(), filterOrNull), results);
                    }
                });
            }

            private void prepareTupleRefExpansionCompletiom(
                STMTreeNode placeholder,
                SQLQueryDataContextInfo contextInfo,
                @NotNull SQLCompletionRequest request,
                SQLQueryCompletionContext completionContext,
                @NotNull DBRProgressMonitor monitor,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                Interval placeholderInterval = placeholder.getRealInterval();
                if (getRequestOffset() - getOffset() == placeholderInterval.b + 1) {
                    SQLQueryWordEntry placeholderEntry = new SQLQueryWordEntry(
                        placeholderInterval.a,
                        placeholder.getTextContent()
                    );

                    SQLQueryCompletionTextProvider formatter = new SQLQueryCompletionTextProvider(
                        request,
                        completionContext,
                        monitor
                    );
                    String columnListString = prepareTupleColumns(contextInfo, null, true)
                        .stream()
                        .map(c -> c.apply(formatter))
                        .collect(Collectors.joining(", "));
                    request.setWordPart(SQLConstants.ASTERISK);

                    makeFilteredCompletionSet(placeholderEntry, List.of(
                        SQLQueryCompletionItem.forSpecialText(
                            1, makeFilterInfo(placeholderEntry, ""), columnListString, "Tuple columns expansion"
                        )
                    ), results);
                }
            }

            private void accomplishMemberReference(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLQueryExprType compositeType,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                LinkedList<SQLQueryCompletionItem> items = new LinkedList<>();
                try {
                    List<SQLQueryExprType.SQLQueryExprTypeMemberInfo> members = compositeType.getNamedMembers(monitor);
                    for (SQLQueryExprType.SQLQueryExprTypeMemberInfo member : members) {
                        SQLQueryWordEntry itemKey = makeFilterInfo(filterOrNull, member.name());
                        int score = itemKey.matches(filterOrNull, searchInsideWords);
                        if (score > 0) {
                            SQLQueryCompletionItem item;
                            if (member.column() != null) {
                                item = SQLQueryCompletionItem.forSubsetColumn(score, itemKey, member.column(), null, false);
                            } else if (member.attribute() != null) {
                                item = SQLQueryCompletionItem.forCompositeField(score, itemKey, member.attribute(), member);
                            } else {
                                item = SQLQueryCompletionItem.forSpecialCompositeField(score, itemKey, member);
                            }
                            items.addLast(item);
                        }
                    }
                } catch (DBException e) {
                    log.error(e);
                }
                makeFilteredCompletionSet(filterOrNull, items, results);
            }

            private List<SQLQueryCompletionItem> prepareJoinConditionCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLQueryDataContextInfo context,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                LinkedList<SQLQueryCompletionItem> result = new LinkedList<>();

                Map<SQLQueryRowsSourceModel, SourceResolutionResult> resolutionResults = context.getKnownSources().getResolutionResults();
                if (resolutionResults.size() > 1 && context.isJoin()) {
                    AssociationsResolutionContext associations = this.getAssociationsContext(monitor, context, filterOrNull);
                    for (SQLQueryResultColumn leftColumn : context.getLeftParentColumnsList()) {
                        if (leftColumn.realAttr != null) {
                            var leftRels = associations.findAssociatedAttributes(monitor, leftColumn.realAttr);
                            for (SQLQueryResultColumn rightColumn : context.getRightParentColumnsList()) {
                                if (rightColumn.realAttr != null) {
                                    var rightRels = associations.findAssociatedAttributes(monitor, rightColumn.realAttr);
                                    if (leftRels.contains(rightColumn.realAttr) || rightRels.contains(leftColumn.realAttr)) {
                                        SQLQueryWordEntry leftWord = makeFilterInfo(null, leftColumn.symbol.getName());
                                        int leftScore = leftWord.matches(filterOrNull, searchInsideWords);
                                        SQLQueryWordEntry rightWord = makeFilterInfo(null, rightColumn.symbol.getName());
                                        int rightScore = rightWord.matches(filterOrNull, searchInsideWords);
                                        if (leftScore > 0 || rightScore > 0) {
                                            var leftColumnRef = SQLQueryCompletionItem.forSubsetColumn(
                                                leftScore, leftWord, leftColumn, resolutionResults.get(leftColumn.source), true
                                            );
                                            var rightColumnRef = SQLQueryCompletionItem.forSubsetColumn(
                                                rightScore, rightWord, rightColumn, resolutionResults.get(rightColumn.source), true
                                            );
                                            int score = Math.max(leftScore, rightScore);
                                            SQLQueryWordEntry matchedWord = (
                                                leftScore >= rightScore ? leftColumnRef : rightColumnRef
                                            ).getFilterInfo();
                                            result.addLast(
                                                SQLQueryCompletionItem.forJoinCondition(score, matchedWord, leftColumnRef, rightColumnRef)
                                            );
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                return result;
            }

            private void prepareNonPrefixedColumnCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQueryDataContextInfo context,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                // directly available column
                List<? extends SQLQueryCompletionItem> subsetColumns = this.prepareTupleColumns(context, filterOrNull, true);

                List<? extends SQLQueryCompletionItem> resultItems;
                if (syntaxInspectionResult.expectingColumnReference()) {
                    // already referenced tables
                    LinkedList<SQLQueryCompletionItem> tableRefs = new LinkedList<>();
                    if (request.getContext().getDataSource().getSQLDialect().supportsQualifiedColumnNames()) {
                        for (SourceResolutionResult rr : context.getKnownSources().getResolutionResults().values()) {
                            if (rr.aliasOrNull != null && !rr.isNamedRowsSource) {
                                SQLQueryWordEntry sourceAlias = makeFilterInfo(filterOrNull, rr.aliasOrNull.getName());
                                int score = sourceAlias.matches(filterOrNull, this.searchInsideWords);
                                if (score > 0) {
                                    tableRefs.add(SQLQueryCompletionItem.forRowsSourceAlias(score, sourceAlias, rr.aliasOrNull, rr, false));
                                }
                            } else if (rr.tableOrNull != null) {
                                SQLQueryWordEntry tableName = makeFilterInfo(filterOrNull, rr.tableOrNull.getName());
                                int score = tableName.matches(filterOrNull, this.searchInsideWords);
                                if (score > 0) {
                                    tableRefs.add(SQLQueryCompletionItem.forRealTable(score, tableName, null, rr.tableOrNull, true, false));
                                }
                            }
                        }
                    }

                    List<SQLQueryCompletionItem> joinConditions = syntaxInspectionResult.expectingJoinCondition()
                        ? this.prepareJoinConditionCompletions(monitor, context, filterOrNull)
                        : Collections.emptyList();

                    LinkedList<SQLQueryCompletionItem> procedureItems = this.prepareProceduresCompletions(
                        monitor,
                        request,
                        context.getKnownSources(),
                        null,
                        filterOrNull
                    );
                    LinkedList<SQLQueryCompletionItem> sequenceItems = this.prepareSequencesCompletions(
                        monitor,
                        request,
                        context.getKnownSources(),
                        null,
                        filterOrNull
                    );
                    LinkedList<SQLQueryCompletionItem> globalPseudoColumnItems = this.prepareGlobalPseudoColumnCompletions(
                        context,
                        filterOrNull
                    );
                    LinkedList<SQLQueryCompletionItem> variableItems = this.prepareVariableCompletions(
                        context.getLocalVariables(),
                        context.getVariablesList(),
                        filterOrNull
                    );
                    resultItems = Stream.of(
                        joinConditions,
                        subsetColumns,
                        tableRefs,
                        procedureItems,
                        sequenceItems,
                        globalPseudoColumnItems,
                        variableItems
                    ).flatMap(Collection::stream).toList();
                } else {
                    resultItems = subsetColumns;
                }

                this.makeFilteredCompletionSet(filterOrNull, resultItems, results);
            }

            @NotNull
            private LinkedList<SQLQueryCompletionItem> prepareGlobalPseudoColumnCompletions(
                @NotNull SQLQueryDataContextInfo context,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                LinkedList<SQLQueryCompletionItem> globalPseudoColumnItems = new LinkedList<>();
                for (SQLQueryResultPseudoColumn pseudoColumn : context.getGlobalPseudoColumnsList()) {
                    SQLQueryWordEntry columnName = makeFilterInfo(filterOrNull, pseudoColumn.symbol.getName());
                    int score = columnName.matches(filterOrNull, this.searchInsideWords);
                    if (score > 0) {
                        globalPseudoColumnItems.addLast(SQLQueryCompletionItem.forGlobalPseudoColumn(
                            score,
                            columnName,
                            pseudoColumn
                        ));
                    }
                }
                return globalPseudoColumnItems;
            }

            @NotNull
            private LinkedList<SQLQueryCompletionItem> prepareVariableCompletions(
                @NotNull List<SQLQueryLocalVariableInfo> localVariables,
                @NotNull Collection<SQLQueryVariableInfo> scriptVariables,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                LinkedList<SQLQueryCompletionItem> variableItems = new LinkedList<>();
                for (SQLQueryLocalVariableInfo binding : localVariables) {
                    SQLQueryWordEntry filterWord = makeFilterInfo(filterOrNull, binding.declaration().getRawName());
                    int score = filterWord.matches(filterOrNull, this.searchInsideWords);
                    if (score > 0) {
                        variableItems.add(SQLQueryCompletionItem.forLocalVariable(score, filterWord, binding));
                    }
                }
                Set<String> locallyShadowedNames = localVariables.stream()
                    .map(binding -> binding.declaration().getName())
                    .collect(Collectors.toSet());
                for (SQLQueryVariableInfo variable : scriptVariables) {
                    if (!locallyShadowedNames.contains(variable.canonicalName())) {
                        SQLQueryWordEntry filterWord = makeFilterInfo(filterOrNull, variable.rawName());
                        int score = filterWord.matches(filterOrNull, this.searchInsideWords);
                        if (score > 0) {
                            variableItems.add(SQLQueryCompletionItem.forScriptVariable(score, filterWord, variable));
                        }
                    }
                }
                return variableItems;
            }

            @NotNull
            private LinkedList<SQLQueryCompletionItem> prepareProceduresCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @Nullable List<DBSObjectContainer> container,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                Collection<DBSObjectContainer> objectContainers = container;
                if (objectContainers == null) {
                    objectContainers = this.obtainDefaultContext(monitor, request);
                }
                LinkedList<SQLQueryCompletionItem> proceduresItems = new LinkedList<>();
                try {
                    this.collectProcedures(monitor, request, objectContainers, null, filterOrNull, proceduresItems);
                    this.collectPackages(monitor, request, knownSources, this.exposedContexts, null, filterOrNull, proceduresItems);
                } catch (DBException ex) {
                    log.error(ex);
                }
                return proceduresItems;
            }

            /**
            * Prepare list of completion items intended to accomplish sequence object name
            */
            @NotNull
            private LinkedList<SQLQueryCompletionItem> prepareSequencesCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @Nullable List<DBSObjectContainer> container,
                @Nullable SQLQueryWordEntry filterOrNull
            ) {
                Collection<DBSObjectContainer> objectContainers = container;
                if (objectContainers == null) {
                    objectContainers = this.obtainDefaultContext(monitor, request);
                }
                LinkedList<SQLQueryCompletionItem> sequenceItems = new LinkedList<>();
                try {
                    this.collectImmediateChildren(
                        monitor, knownSources, objectContainers,
                        o -> o instanceof DBSSequence,
                        null, filterOrNull, sequenceItems
                    );
                } catch (DBException ex) {
                    log.error(ex);
                }
                return sequenceItems;
            }

            @Override
            public boolean isColumnNameConflicting(String name) {
                if (this.columnNameConflicts == null) {
                    this.columnNameConflicts = this.getDataContext().getColumnsList().stream()
                        .collect(Collectors.groupingBy(c -> c.symbol.getName())).entrySet().stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, kv -> kv.getValue().size() > 1));
                }
                return this.columnNameConflicts.get(name);
            }

            @Override
            public boolean isColumnNameTyped() {
                return lexicalItem instanceof SQLQuerySymbolEntry
                    && lexicalItem.getOrigin() instanceof SQLQuerySymbolOrigin.ColumnNameFromRowsData;
            }

            @NotNull
            private List<? extends SQLQueryCompletionItem> prepareTupleColumns(
                @NotNull SQLQueryDataContextInfo dataContext,
                @Nullable SQLQueryWordEntry filterOrNull,
                boolean useAbsoluteName
            ) {
                SQLQuerySourcesInfoCollection knownSources = dataContext.getKnownSources();
                Stream<? extends SQLQueryCompletionItem> subsetColumns = dataContext.getColumnsList().stream()
                    .map(rc -> {
                        SQLQueryWordEntry filterKey = makeFilterInfo(filterOrNull, rc.symbol.getName());
                        int score = filterKey.matches(filterOrNull, this.searchInsideWords);
                        return score <= 0 ? null : SQLQueryCompletionItem.forSubsetColumn(
                            score, filterKey, rc, knownSources.getResolutionResults().get(rc.source), useAbsoluteName
                        );
                    }).filter(Objects::nonNull);

                return subsetColumns.toList();
            }

            private void prepareTableCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                LinkedList<SQLQueryCompletionItem> completions = new LinkedList<>();

                AssociationsResolutionContext associations = this.getAssociationsContext(monitor, this.deepestContext, filterOrNull);
                for (SourceResolutionResult rr : knownSources.getResolutionResults().values()) {
                    if (rr.aliasOrNull != null && rr.isNamedRowsSource) {
                        SQLQueryWordEntry aliasName = makeFilterInfo(filterOrNull, rr.aliasOrNull.getName());
                        int score = aliasName.matches(filterOrNull, this.searchInsideWords);
                        if (score > 0) {
                            completions.add(SQLQueryCompletionItem.forRowsSourceAlias(
                                score, aliasName, rr.aliasOrNull, rr,
                                associations.hasRelatedAssociationsWithTable(rr.source)
                            ));
                        }
                    }
                }

                if (dbcExecutionContext != null) {
                    try {
                        Collection<DBSObjectContainer> containers = this.obtainDefaultContext(monitor, request);
                        this.collectTables(monitor, knownSources, containers, null, filterOrNull, completions);
                        // usually we don't want procedures in FROM
                        //this.collectProcedures(monitor, request, containers, null, filterOrNull, completions);
                        this.collectPackages(monitor, request, knownSources, this.exposedContexts,  null, filterOrNull, completions);
                    } catch (DBException e) {
                        log.error(e);
                    }
                }
                
                this.makeFilteredCompletionSet(filterOrNull, completions, results);
                this.prepareContextSchemasAndCatalogs(monitor, this.exposedContexts, null, filterOrNull, results);
            }

            private void prepareObjectCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @NotNull Collection<DBSObjectContainer> contexts,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObjext,
                @NotNull Set<DBSObjectType> objectTypes,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                LinkedList<SQLQueryCompletionItem> completions = new LinkedList<>();
                Set<DBSObject> objs = new HashSet<>();
                try {
                    if (objectTypes.equals(Set.of(RelationalObjectType.TYPE_DATA_TYPE))) {
                        this.collectTypes(monitor, request, contexts, contextObjext, filterOrNull, completions);
                    } else {
                        this.collectImmediateChildren(
                            monitor,
                            knownSources,
                            contexts,
                            o -> objectTypes.stream().anyMatch(t -> t.getTypeClass().isAssignableFrom(o.getClass())) && objs.add(o),
                            contextObjext,
                            filterOrNull,
                            completions
                        );
                    }
                    if (request.getContext().isSearchProcedures()
                        && objectTypes.stream().anyMatch(t -> DBSProcedure.class.isAssignableFrom(t.getTypeClass()))
                    ) {
                        this.collectProcedures(monitor, request, contexts, contextObjext, filterOrNull, completions);
                    }
                } catch (DBException e) {
                    log.error(e);
                }
                this.makeFilteredCompletionSet(filterOrNull, completions, results);
            }

            private void collectTypes(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull Collection<DBSObjectContainer> containers,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObject,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull LinkedList<SQLQueryCompletionItem> accumulator
            ) throws DBException {
                Set<DBSObject> seen = new HashSet<>();
                for (DBSObjectContainer container : containers) {
                    DBSNamespace namespace = container instanceof DBSNamespaceContainer namespaces
                        ? namespaces.getNamespaceForObjectType(RelationalObjectType.TYPE_DATA_TYPE) : null;
                    // Some containers expose types only through their namespace, not through getChildren().
                    Collection<? extends DBSObject> children = namespace == null
                        ? container.getChildren(monitor)
                        : namespace.getObjectsByType(monitor, RelationalObjectType.TYPE_DATA_TYPE);
                    for (DBSObject child : children) {
                        if (child instanceof DBSDataType type && !DBUtils.isHiddenObject(type) && seen.add(type)) {
                            SQLQueryWordEntry childName = makeFilterInfo(filterOrNull, type.getName());
                            int score = childName.matches(filterOrNull, this.searchInsideWords);
                            if (score > 0) {
                                accumulator.addLast(SQLQueryCompletionItem.forDbDataType(score, childName, contextObject, type));
                            }
                        }
                    }
                }
                if (contextObject == null) {
                    DBPDataSource dataSource = request.getContext().getDataSource();
                    for (String name : dataSource.getSQLDialect().getDataTypes(dataSource)) {
                        if (name != null && !name.isBlank()) {
                            SQLQueryWordEntry typeName = makeFilterInfo(filterOrNull, name);
                            int score = typeName.matches(filterOrNull, this.searchInsideWords);
                            if (score > 0) {
                                accumulator.addLast(SQLQueryCompletionItem.forTypeName(score, typeName, name));
                            }
                        }
                    }
                }
            }

            @Nullable
            private Collection<DBSObjectContainer> obtainDefaultContext(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request
            ) {
                if (dbcExecutionContext == null) {
                    return Collections.emptyList();
                }
                DBCExecutionContextDefaults<?, ?> defaults = dbcExecutionContext.getContextDefaults();
                if (defaults != null) {
                    DBSSchema defaultSchema = defaults.getDefaultSchema();
                    DBSCatalog defaultCatalog = defaults.getDefaultCatalog();
                    if (defaultCatalog == null && defaultSchema == null
                        && dbcExecutionContext.getDataSource() instanceof DBSObjectContainer container
                    ) {
                        return List.of(container);
                    } else if (defaultCatalog != null && request.getContext().isSearchGlobally()) {
                        Set<DBSObjectContainer> result = new HashSet<>();
                        findAllSchemaContainers(monitor, defaultCatalog, result);
                        return result;
                    } else if (defaultCatalog != null && defaultSchema == null) {
                        return List.of(defaultCatalog);
                    } else if (defaultSchema != null) {
                        return List.of(defaultSchema);
                    }
                } else if (dbcExecutionContext.getDataSource() instanceof DBSObjectContainer container) {
                    return List.of(container);
                }
                return Collections.emptyList();
            }

            private void findAllSchemaContainers(
                @NotNull DBRProgressMonitor monitor,
                @NotNull DBSObjectContainer container,
                @NotNull Set<DBSObjectContainer> result
            ) {
                try {
                    if (result.add(container)) {
                        Collection<? extends DBSObject> dbObjs = container.getChildren(monitor);
                        for (DBSObject obj : dbObjs) {
                            if (obj instanceof DBSObjectContainer child && (obj instanceof DBSCatalog || obj instanceof DBSSchema)) {
                                findAllSchemaContainers(monitor, child, result);
                            }
                        }
                    }
                } catch (DBException ex) {
                    log.error(ex);
                }
            }

            private void prepareContextSchemasAndCatalogs(
                @NotNull DBRProgressMonitor monitor,
                @NotNull Collection<DBSObjectContainer> contexts,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObject,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                LinkedList<SQLQueryCompletionItem> completions = new LinkedList<>();
                try {
                    for (DBSObjectContainer container : contexts) {
                        Collection<? extends DBSObject> children = container.getChildren(monitor);
                        for (DBSObject child : children) {
                            if (child instanceof DBSSchema || child instanceof DBSCatalog) {
                                SQLQueryWordEntry childName = makeFilterInfo(filterOrNull, child.getName());
                                int score = childName.matches(filterOrNull, this.searchInsideWords);
                                if (score > 0) {
                                    completions.addLast(this.makeDbObjectCompletionItem(score, childName, contextObject, child));
                                }
                            }
                        }
                    }
                } catch (DBException ex) {
                    log.error(ex);
                }
                this.makeFilteredCompletionSet(filterOrNull, completions, results);
            }

            private void collectPackages(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @NotNull Collection<DBSObjectContainer> contexts,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObjext,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull LinkedList<SQLQueryCompletionItem> accumulator
            ) throws DBException {
                if (request.getContext().isSearchProcedures()) {
                    this.collectImmediateChildren(
                        monitor,
                        knownSources,
                        contexts,
                        o -> o instanceof DBSProcedureContainer,
                        contextObjext,
                        filterOrNull,
                        accumulator
                    );
                }
            }

            private void collectProcedures(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull Collection<DBSObjectContainer> containers,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObjext,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull LinkedList<SQLQueryCompletionItem> accumulator
            ) throws DBException {
                for (DBSObjectContainer container : containers) {
                    if (request.getContext().isSearchProcedures() && container instanceof DBSProcedureContainer pc
                        && request.getContext().getDataSource().getInfo().supportsStoredCode()
                    ) {
                        Collection<? extends DBSProcedure> procedures = pc.getProcedures(monitor);
                        if (procedures != null) {
                            for (DBSProcedure p : procedures) {
                                SQLQueryWordEntry childName = makeFilterInfo(filterOrNull, p.getName());
                                int score = childName.matches(filterOrNull, this.searchInsideWords);
                                if (score > 0) {
                                    accumulator.addLast(SQLQueryCompletionItem.forProcedureObject(score, childName, contextObjext, p));
                                }
                            }
                        }
                    }
                    if (filterOrNull != null && contextObjext == null) {
                        for (String fname : request.getContext().getDataSource().getSQLDialect().getFunctions()) {
                            SQLQueryWordEntry childName = makeFilterInfo(filterOrNull, fname);
                            int score = childName.matches(filterOrNull, this.searchInsideWords);
                            if (score > 0) {
                                accumulator.addLast(SQLQueryCompletionItem.forBuiltinFunction(score, childName, fname));
                            }
                        }
                    }
                }
            }

            /**
             * Routines of the schema, catalog or package named before the period in a value position
             * ({@code SELECT dbo.fn}), with the same "search procedures" option as an unqualified routine name. A schema
             * lists its routines in its procedure container, not among its children (which the value references read);
             * a package lists them among its children too, so routines already proposed are not repeated.
             */
            private void collectPrefixedRoutines(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull DBSObjectContainer container,
                @NotNull SQLQueryCompletionItem.ContextObjectInfo contextObject,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionItem> accumulator
            ) {
                LinkedList<SQLQueryCompletionItem> routines = new LinkedList<>();
                try {
                    this.collectProcedures(monitor, request, List.of(container), contextObject, filterOrNull, routines);
                } catch (DBException e) {
                    log.error(e);
                }
                Set<DBSObject> proposed = new HashSet<>();
                for (SQLQueryCompletionItem item : accumulator) {
                    if (item.getObject() != null) {
                        proposed.add(item.getObject());
                    }
                }
                for (SQLQueryCompletionItem routine : routines) {
                    if (proposed.add(routine.getObject())) {
                        accumulator.add(routine);
                    }
                }
            }

            /**
             * Routines a call statement can name (by the dialect rule) and the packages holding them.
             * Proposed regardless of the "search procedures" option, which is about value positions.
             */
            private void prepareCallTargetCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @NotNull Collection<DBSObjectContainer> containers,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObject,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                LinkedList<SQLQueryCompletionItem> completions = new LinkedList<>();
                DBPDataSource dataSource = request.getContext().getDataSource();
                try {
                    if (dataSource.getInfo().supportsStoredCode()) {
                        SQLDialect dialect = dataSource.getSQLDialect();
                        for (DBSObjectContainer container : containers) {
                            if (container instanceof DBSProcedureContainer procedureContainer) {
                                Collection<? extends DBSProcedure> procedures = procedureContainer.getProcedures(monitor);
                                if (procedures != null) {
                                    for (DBSProcedure procedure : procedures) {
                                        if (!DBUtils.isHiddenObject(procedure) && dialect.isCallStatementTarget(procedure)) {
                                            SQLQueryWordEntry name = makeFilterInfo(filterOrNull, procedure.getName());
                                            int score = name.matches(filterOrNull, this.searchInsideWords);
                                            if (score > 0) {
                                                completions.addLast(
                                                    SQLQueryCompletionItem.forCallTarget(score, name, contextObject, procedure)
                                                );
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    this.collectImmediateChildren(
                        monitor, knownSources, containers, o -> o instanceof DBSPackage, contextObject, filterOrNull, completions
                    );
                } catch (DBException e) {
                    log.error(e);
                }
                this.makeFilteredCompletionSet(filterOrNull, completions, results);
            }

            /**
             * Call targets at a statement start inside a procedural block of a dialect that calls a routine by its name
             * alone ({@code BEGIN proc|}, {@code BEGIN pkg.|}): the same routines, packages and schemas as after CALL, and
             * after a schema or package name the routines it holds. The grammar keeps such a statement as unknown tokens,
             * so no symbol origin names it a call target.
             */
            private void prepareBlockCallCompletions(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLCompletionRequest request,
                @NotNull List<SQLQueryWordEntry> parts,
                @NotNull List<SQLQueryCompletionSet> results
            ) {
                if (dbcExecutionContext == null
                    || !(dbcExecutionContext.getDataSource() instanceof DBSObjectContainer dataSourceContainer)
                    || !DBStructUtils.isConnectedContainer(dataSourceContainer)
                ) {
                    return;
                }
                List<SQLQueryWordEntry> prefix = parts.subList(0, parts.size() - 1);
                SQLQueryWordEntry tail = parts.get(parts.size() - 1);
                SQLQuerySourcesInfoCollection knownSources = this.deepestContext.getKnownSources();
                if (prefix.isEmpty()) {
                    Collection<DBSObjectContainer> containers = this.obtainDefaultContext(monitor, request);
                    if (containers != null) {
                        this.prepareCallTargetCompletions(monitor, request, knownSources, containers, null, tail, results);
                    }
                    this.prepareContextSchemasAndCatalogs(monitor, this.exposedContexts, null, tail, results);
                } else {
                    DBSObject prefixObject = SQLSearchUtils.findObjectByFQN(
                        monitor,
                        dataSourceContainer,
                        dbcExecutionContext,
                        prefix.stream().map(e -> e.string).toList(),
                        false,
                        request.getWordDetector()
                    );
                    if (prefixObject instanceof DBSObjectContainer container) {
                        // Only the name after the period is replaced, as after "CALL schema."
                        SQLQueryCompletionItem.ContextObjectInfo prefixInfo = new SQLQueryCompletionItem.ContextObjectInfo(
                            "", prefixObject, true
                        );
                        List<DBSObjectContainer> contexts = List.of(container);
                        this.prepareCallTargetCompletions(monitor, request, knownSources, contexts, prefixInfo, tail, results);
                        this.prepareContextSchemasAndCatalogs(monitor, contexts, prefixInfo, tail, results);
                    }
                }
            }

            private void collectTables(
                @NotNull DBRProgressMonitor monitor,
                @NotNull SQLQuerySourcesInfoCollection knownSources,
                @NotNull Collection<DBSObjectContainer> containers,
                @Nullable SQLQueryCompletionItem.ContextObjectInfo contextObjext,
                @Nullable SQLQueryWordEntry filterOrNull,
                @NotNull LinkedList<SQLQueryCompletionItem> accumulator
            ) throws DBException {
                this.collectImmediateChildren(
                    monitor, knownSources, containers,
                    o -> o instanceof DBSTable || o instanceof DBSView,
                    contextObjext, filterOrNull, accumulator
                );
            }

            private SQLQueryCompletionItem.ContextObjectInfo prepareContextInfo(
                @NotNull List<SQLQueryWordEntry> prefix,
                @Nullable SQLQueryWordEntry tail,
                @NotNull DBSObject contextObject
            ) {
                if (contextObject != null) {
                    int prefixStart = prefix.get(0).offset;
                    int requestPosition = tail != null ? tail.offset : (requestOffset - scriptItem.offset);
                    String prefixString = scriptItem.item.getOriginalText().substring(prefixStart, requestPosition);
                    return new SQLQueryCompletionItem.ContextObjectInfo(prefixString, contextObject, false);
                } else {
                    return null;
                }
            }
        };
    }

    protected void prepareKeywordCompletions(
        @NotNull Set<String> keywords,
        @Nullable SQLQueryWordEntry filterOrNull,
        @NotNull List<SQLQueryCompletionSet> results
    ) {
        LinkedList<SQLQueryCompletionItem> items = new LinkedList<>();
        for (String s : keywords) {
            SQLQueryWordEntry filterWord = makeFilterInfo(filterOrNull, s);
            int score = filterWord.matches(filterOrNull, this.searchInsideWords);
            if (score > 0) {
                items.addLast(SQLQueryCompletionItem.forReservedWord(score, filterWord, s));
            }
        }
        this.makeFilteredCompletionSet(filterOrNull, items, results);
    }

    protected void makeFilteredCompletionSet(
        @Nullable SQLQueryWordEntry filterOrNull,
        List<? extends SQLQueryCompletionItem> items,
        @NotNull List<SQLQueryCompletionSet> results
    ) {
        int replacementPosition = filterOrNull == null ? this.getRequestOffset() : this.getOffset() + filterOrNull.offset;
        int replacementLength = this.getRequestOffset() - replacementPosition;
        results.add(new SQLQueryCompletionSet(replacementPosition, replacementLength, items));
    }

    /**
     * Where the word before the caret starts when it starts as a variable does ({@code @name}, also {@code @} alone), or -1.
     * Read from the text: the syntax tree may end before the word.
     */
    private static int findVariableWordStart(@NotNull SQLCompletionRequest request) {
        if (!IDocument.DEFAULT_CONTENT_TYPE.equals(request.getContentType())) {
            return -1;
        }
        IDocument document = request.getDocument();
        // The prefix is a part of the word only in a dialect that says so (T-SQL)
        int start = request.getWordDetector().getStartOffset();
        try {
            while (start > 0 && LSMInspections.isVariableNamePrefix(document.getChar(start - 1))) {
                start--;
            }
            if (start >= request.getDocumentOffset() || !LSMInspections.isVariableNamePrefix(document.getChar(start))) {
                return -1;
            }
            // The host of an account: user@host, 'user'@host
            char before = start > 0 ? document.getChar(start - 1) : ' ';
            return Character.isJavaIdentifierPart(before) || before == '\'' || before == '"' || before == '`' ? -1 : start;
        } catch (BadLocationException e) {
            log.debug(e);
            return -1;
        }
    }

    @NotNull
    private static Set<DBSObjectContainer> obtainExposedContexts(@Nullable DBCExecutionContext dbcExecutionContext) {
        Set<DBSObjectContainer> exposedContexts = new LinkedHashSet<>();
        if (dbcExecutionContext != null) {
            for (
                DBSObject contextObject = DBUtils.getSelectedObject(dbcExecutionContext);
                contextObject != null;
                contextObject = contextObject.getParentObject()
            ) {
                if (contextObject instanceof DBSObjectContainer container) {
                    exposedContexts.add(container);
                }
            }

            DBPDataSource dataSource = dbcExecutionContext.getDataSource();
            if (dataSource instanceof DBSObjectContainer container) {
                exposedContexts.add(container);
            }
        }
        return exposedContexts;
    }

    @FunctionalInterface
    private interface CompletionItemProducer<T> {
        SQLQueryCompletionItem produce(int score, SQLQueryWordEntry key, T object);
    }

    /**
     * Gather and prepare the information of the completion request
     */
    @NotNull
    public static SQLQueryCompletionContext prepareCompletionContext(
        @NotNull SQLScriptItemAtOffset scriptItem,
        int offset,
        @Nullable DBCExecutionContext executionContext,
        @NotNull SQLDialect dialect
    ) {
        int position = offset - scriptItem.offset;

        SQLQueryModel model = scriptItem.item.getQueryModel();
        if (model != null) {
            if (scriptItem.item.hasContextBoundaryAtLength() && position >= scriptItem.item.length()) {
                return SQLQueryCompletionContext.prepareOffquery(scriptItem.offset, offset);
            } else {
                STMTreeNode syntaxNode = model.getSyntaxNode();
                Interval parsedInterval = syntaxNode.getRealInterval();
                if (parsedInterval.a < 0 || parsedInterval.b < 0) {
                    return SQLQueryCompletionContext.prepareEmpty(scriptItem.offset, offset);
                } else if (scriptItem.item.getOriginalText().length() <= SQLQueryCompletionContext.getMaxKeywordLength()
                    && LSMInspections.matchesAnyWord(scriptItem.item.getOriginalText())
                    && position <= scriptItem.item.getOriginalText().length()
                ) {
                    return SQLQueryCompletionContext.prepareOffquery(scriptItem.offset, offset);
                }

                LSMInspections inspections = new LSMInspections(dialect, syntaxNode);
                LSMInspections.SyntaxInspectionResult syntaxInspectionResult = inspections.prepareAbstractSyntaxInspection(position);
                if (syntaxInspectionResult == null) {
                    return SQLQueryCompletionContext.prepareOffquery(scriptItem.offset, offset);
                }

                SQLQueryModel.LexicalContextResolutionResult context = model.findLexicalContext(
                    Math.min(position, model.getSyntaxNode().getRealInterval().b + 1)
                );

                LSMInspections.NameInspectionResult nameInspectionResult = inspections.collectNameNodes(position);
                if (nameInspectionResult.positionToInspect() != position) {
                    syntaxInspectionResult = inspections.prepareAbstractSyntaxInspection(nameInspectionResult.positionToInspect());
                }
                ArrayDeque<STMTreeNode> nameNodes = nameInspectionResult.nameNodes();

                SQLQueryLexicalScopeItem lexicalItem = context.lexicalItem();
                // if (nameNodes.isEmpty()
                //     || (lexicalItem != null&& nameNodes.getLast().getRealInterval().b != lexicalItem.getSyntaxNode().getRealInterval().b)
                // ) {
                // no name nodes OR
                if ((lexicalItem instanceof SQLQuerySymbolEntry && (
                        nameNodes.isEmpty() || (
                            nameNodes.getFirst().getRealInterval().a > lexicalItem.getSyntaxNode().getRealInterval().a ||
                            nameNodes.getLast().getRealInterval().b < lexicalItem.getSyntaxNode().getRealInterval().b
                        )
                    )) || (lexicalItem instanceof SQLQueryTupleRefEntry e &&  e.getSyntaxNode().getRealInterval().b + 1 != position)
                ) {
                    // lexicalItem is identifier (not an isolated Period character) outside nameNodes (actually, WTF?!)
                    lexicalItem = null;
                }
                boolean blockCallStart = dialect.getDialectFeatures().isRoutineCallByNameInBlocks() && isProceduralStatementStart(
                    syntaxNode,
                    nameNodes.isEmpty() ? position : nameNodes.getFirst().getRealInterval().a,
                    !nameNodes.isEmpty()
                );
                return SQLQueryCompletionContext.prepare(
                    scriptItem,
                    offset,
                    executionContext,
                    syntaxInspectionResult,
                    context,
                    lexicalItem,
                    nameNodes.toArray(STMTreeNode[]::new),
                    nameInspectionResult.hasPeriod(),
                    nameInspectionResult.currentTerm(),
                    blockCallStart,
                    model
                );
            }
        } else {
            return SQLQueryCompletionContext.prepareEmpty(0, offset);
        }
    }

    /**
     * Whether a statement of a procedural block starts at the given position of the statement text: the term before it
     * opens a list of block statements (BEGIN of a block, THEN or ELSE of IF / CASE / an exception handler, the LOOP
     * that opens a loop body) or ends the statement before (";" between block statements). Declarations, expressions,
     * labels and text after END are not statement starts. A position inside a string or a word gets the word itself
     * as the term before it, which is none of these.
     *
     * @param nameTyped whether a name begins at the position (otherwise the position is the caret, and a keyword right
     *                  before it is still being typed)
     */
    private static boolean isProceduralStatementStart(@NotNull STMTreeNode root, int position, boolean nameTyped) {
        if (!(findLastTermBefore(root, position) instanceof STMTreeTermNode term)) {
            return false;
        }
        int type = term.symbol.getType();
        if (!nameTyped && type != SQLStandardLexer.Semicolon && term.getRealInterval().b + 1 >= position) {
            return false;
        }
        STMTreeNode parent = term.getParentNode();
        int rule = parent == null ? -1 : parent.getNodeKindId();
        return switch (type) {
            case SQLStandardLexer.Semicolon -> rule == SQLStandardParser.RULE_proceduralStatements;
            case SQLStandardLexer.BEGIN -> rule == SQLStandardParser.RULE_proceduralBlock;
            case SQLStandardLexer.THEN, SQLStandardLexer.ELSE -> rule == SQLStandardParser.RULE_proceduralExceptionSection
                // The grammar also reads a CASE expression after other statement text (v := CASE WHEN ...) as a CASE
                // statement, so the IF / CASE itself must start a statement
                || ((rule == SQLStandardParser.RULE_proceduralIf || rule == SQLStandardParser.RULE_proceduralCase)
                    && isProceduralStatementStart(root, parent.getRealInterval().a, true));
            case SQLStandardLexer.LOOP -> rule == SQLStandardParser.RULE_proceduralLoop
                && !(findLastTermBefore(root, term.getRealInterval().a) instanceof STMTreeTermNode before
                    && before.symbol.getType() == SQLStandardLexer.END)
                && isProceduralStatementStart(root, parent.getRealInterval().a, true);
            default -> false;
        };
    }

    /**
     * The last term of the syntax tree that starts before the position, found by descending into the last child that
     * starts before it (a few nodes per tree level instead of a walk over all terms of a long block).
     */
    @Nullable
    private static STMTreeNode findLastTermBefore(@NotNull STMTreeNode root, int position) {
        STMTreeNode node = root;
        while (node.getChildCount() > 0) {
            STMTreeNode next = null;
            for (int i = node.getChildCount() - 1; i >= 0 && next == null; i--) {
                STMTreeNode child = node.getChildNode(i);
                int start = child.getRealInterval().a;
                if (start >= 0 && start < position) {
                    next = child;
                }
            }
            if (next == null) {
                return null;
            }
            node = next;
        }
        return node;
    }

    public interface SQLQueryDataContextInfo {

        @NotNull
        SQLQuerySourcesInfoCollection getKnownSources();

        @NotNull
        List<SQLQueryResultColumn> getColumnsList();

        @NotNull
        Collection<SQLQueryResultPseudoColumn> getGlobalPseudoColumnsList();

        @NotNull
        Collection<SQLQueryVariableInfo> getVariablesList();

        @NotNull
        List<SQLQueryLocalVariableInfo> getLocalVariables();

        @Nullable
        SourceResolutionResult resolveSource(@NotNull DBRProgressMonitor monitor, @NotNull List<String> s);

        boolean isJoin();

        @NotNull
        List<? extends SQLQueryResultColumn> getRightParentColumnsList();

        @NotNull
        List<? extends SQLQueryResultColumn> getLeftParentColumnsList();

        @Nullable
        SQLQueryDataContextInfo getRelatedContext();

        @NotNull
        static SQLQueryDataContextInfo empty() {
            return EMPTY_DATA_CONTEXT_INFO;
        }

        @NotNull
        static SQLQueryDataContextInfo makeFor(@NotNull SQLQueryRowsSourceContext rowsSourceContext) {
            return new SQLQueryRowsSourceContextInfo(rowsSourceContext);
        }

        @NotNull
        static SQLQueryDataContextInfo makeFor(@NotNull SQLQueryRowsDataContext rowsDataContext) {
            return new SQLQueryRowsDataContextInfo(rowsDataContext);
        }
    }

    private static class SQLQueryRowsSourceContextInfo implements SQLQueryDataContextInfo {
        @NotNull
        private final SQLQueryRowsSourceContext rowsSourceContext;
        @NotNull
        private final SQLQuerySourcesInfoCollection subquerySources;
        @Nullable
        private Supplier<SQLQueryDataContextInfo> relatedContextInfoProvider = null;

        public SQLQueryRowsSourceContextInfo(@NotNull SQLQueryRowsSourceContext rowsSourceContext) {
            this.rowsSourceContext = rowsSourceContext;
            this.subquerySources = rowsSourceContext.getKnownSources(true);
        }

        @NotNull
        @Override
        public SQLQuerySourcesInfoCollection getKnownSources() {
            return this.subquerySources;
        }

        @NotNull
        @Override
        public List<SQLQueryResultColumn> getColumnsList() {
            return Collections.emptyList();
        }

        @NotNull
        @Override
        public Collection<SQLQueryResultPseudoColumn> getGlobalPseudoColumnsList() {
            return this.rowsSourceContext.getConnectionInfo().getGlobalPseudoColumns();
        }

        @NotNull
        @Override
        public Collection<SQLQueryVariableInfo> getVariablesList() {
            return this.rowsSourceContext.getVariablesSubset().getVariables();
        }

        @NotNull
        @Override
        public List<SQLQueryLocalVariableInfo> getLocalVariables() {
            return this.rowsSourceContext.getLocalVariables().getVisibleValueVariables();
        }

        @Nullable
        @Override
        public SourceResolutionResult resolveSource(@NotNull DBRProgressMonitor monitor, @NotNull List<String> tableName) {
            List<DBSEntity> tables = rowsSourceContext.getConnectionInfo().findRealTables(monitor, tableName);
            return this.subquerySources.getResolutionResults().values()
                .stream().filter(r -> tables.contains(r.tableOrNull)).findFirst().orElse(null);
        }

        @Override
        public boolean isJoin() {
            return false;
        }

        @NotNull
        @Override
        public List<? extends SQLQueryResultColumn> getRightParentColumnsList() {
            return Collections.emptyList();
        }

        @NotNull
        @Override
        public List<? extends SQLQueryResultColumn> getLeftParentColumnsList() {
            return Collections.emptyList();
        }

        @Nullable
        @Override
        public final SQLQueryDataContextInfo getRelatedContext() {
            if (this.relatedContextInfoProvider == null) {
                this.relatedContextInfoProvider = this.prepareRelatedContextInfoProvider();
            }
            return this.relatedContextInfoProvider.get();
        }

        @NotNull
        protected Supplier<SQLQueryDataContextInfo> prepareRelatedContextInfoProvider() {
            SQLQueryDataContextInfo relatedContextInfo = this.rowsSourceContext.getRelatedContextProvider() == null
                ? null
                : SQLQueryDataContextInfo.makeFor(this.rowsSourceContext.getRelatedContextProvider().get());
            return () -> relatedContextInfo;
        }
    }

    private static class SQLQueryRowsDataContextInfo extends SQLQueryRowsSourceContextInfo {
        @NotNull
        private final SQLQueryRowsDataContext rowsDataContext;

        public SQLQueryRowsDataContextInfo(@NotNull SQLQueryRowsDataContext rowsDataContext) {
            super(rowsDataContext.getRowsSources());
            this.rowsDataContext = rowsDataContext;
        }

        @NotNull
        @Override
        public List<SQLQueryResultColumn> getColumnsList() {
            return this.rowsDataContext.getColumnsList();
        }

        @Override
        public boolean isJoin() {
            return this.rowsDataContext.getJoinInfo() != null;
        }

        @NotNull
        @Override
        public List<? extends SQLQueryResultColumn> getRightParentColumnsList() {
            return this.isJoin() ? this.rowsDataContext.getJoinInfo().right().getColumnsList() : Collections.emptyList();
        }

        @NotNull
        @Override
        public List<? extends SQLQueryResultColumn> getLeftParentColumnsList() {
            return this.isJoin() ? this.rowsDataContext.getJoinInfo().left().getColumnsList() : Collections.emptyList();
        }

        @NotNull
        @Override
        protected Supplier<SQLQueryDataContextInfo> prepareRelatedContextInfoProvider() {
            return () -> this;
        }
    }

    private static final SQLQueryDataContextInfo EMPTY_DATA_CONTEXT_INFO = new SQLQueryDataContextInfo() {
        static final SQLQuerySourcesInfoCollection EMPTY_SOURCES_COLLECTION = new SQLQuerySourcesInfoCollection() {
            @NotNull
            @Override
            public Map<SQLQueryRowsSourceModel, SourceResolutionResult> getResolutionResults() {
                return Collections.emptyMap();
            }

            @NotNull
            @Override
            public Set<DBSEntity> getReferencedTables() {
                return Collections.emptySet();
            }

            @NotNull
            @Override
            public Set<String> getAliasesInUse() {
                return Collections.emptySet();
            }
        };

        @NotNull
        @Override
        public SQLQuerySourcesInfoCollection getKnownSources() {
            return EMPTY_SOURCES_COLLECTION;
        }

        @NotNull
        @Override
        public List<SQLQueryResultColumn> getColumnsList() {
            return Collections.emptyList();
        }

        @NotNull
        @Override
        public Collection<SQLQueryResultPseudoColumn> getGlobalPseudoColumnsList() {
            return Collections.emptyList();
        }

        @NotNull
        @Override
        public Collection<SQLQueryVariableInfo> getVariablesList() {
            return Collections.emptyList();
        }

        @NotNull
        @Override
        public List<SQLQueryLocalVariableInfo> getLocalVariables() {
            return Collections.emptyList();
        }

        @Nullable
        @Override
        public SourceResolutionResult resolveSource(@NotNull DBRProgressMonitor monitor, @NotNull List<String> s) {
            return null;
        }

        @Override
        public boolean isJoin() {
            return false;
        }

        @NotNull
        @Override
        public List<? extends SQLQueryResultColumn> getRightParentColumnsList() {
            return Collections.emptyList();
        }

        @NotNull
        @Override
        public List<? extends SQLQueryResultColumn> getLeftParentColumnsList() {
            return Collections.emptyList();
        }

        @Nullable
        @Override
        public SQLQueryDataContextInfo getRelatedContext() {
            return null;
        }
    };

    private record EntityAssociationTargetsInfo(
        @NotNull Set<DBSEntityAttribute> attributes,
        @NotNull Set<DBSEntity> entities
    ) {
    }

    private record EntityAssociationsInfo(
        @NotNull DBSEntity entity,
        @NotNull Map<DBSEntityAttribute, EntityAssociationTargetsInfo> associationsByAttribute,
        @NotNull Set<DBSEntity> allAssociatedEntities,
        @NotNull Set<DBSEntityAttribute> allAssociatedAttributes
    ) {
    }

    private class AssociationsResolutionContext {
        @NotNull
        private final SQLQueryDataContextInfo context;
        @NotNull
        private final SQLQueryDataContextInfo relatedContext;
        @Nullable
        private final SQLQueryWordEntry filterOrNull;
        @Nullable
        private Map<DBSEntityAttribute, List<SQLQueryCompletionItem.SQLColumnNameCompletionItem>> realColumnRefsByEntityAttribute = null;
        @NotNull
        private final Map<DBSEntity, EntityAssociationsInfo> associatedAttrsByEntity = new HashMap<>();
        @Nullable
        private Set<DBSEntity> allAssociatedEntitiesOfColumnsList = null;

        private final DBRProgressMonitor associationPresenceResolutionMonitor;

        public AssociationsResolutionContext(
            @NotNull DBRProgressMonitor monitor,
            @NotNull SQLQueryDataContextInfo context,
            @Nullable SQLQueryWordEntry filterOrNull
        ) {
            this.context = context;
            this.relatedContext = this.context.getRelatedContext() == null ? this.context : this.context.getRelatedContext();
            this.filterOrNull = filterOrNull;
            this.associationPresenceResolutionMonitor = new LocalCacheProgressMonitor(monitor);
        }

        private Set<DBSEntity> getAssociatedEntitiesOfColumnsList(@NotNull DBRProgressMonitor monitor) {
            if (this.allAssociatedEntitiesOfColumnsList == null) {
                this.allAssociatedEntitiesOfColumnsList = this.relatedContext.getColumnsList().stream()
                    .filter(a -> a.realAttr != null)
                    .flatMap(a -> this.findAssociatedEntities(monitor, a.realAttr).stream())
                    .collect(Collectors.toUnmodifiableSet());
            }
            return this.allAssociatedEntitiesOfColumnsList;
        }

        private Set<DBSEntityAttribute> extractRealAttributes(@NotNull List<SQLQueryResultColumn> columnsList) {
            return columnsList.stream()
                .filter(c -> c.realAttr != null)
                .map(c -> c.realAttr)
                .collect(Collectors.toSet());
        }

        public boolean hasRelatedAssociationsWithTable(@NotNull DBSEntity table) {
            if (this.getAssociatedEntitiesOfColumnsList(this.associationPresenceResolutionMonitor).contains(table)) {
                return true;
            }
            Set<DBSEntityAttribute> realAttrs = this.extractRealAttributes(this.relatedContext.getColumnsList());
            if (!realAttrs.isEmpty()) {
                EntityAssociationsInfo tableAssociations = this.findAssociationsInfo(this.associationPresenceResolutionMonitor, table);
                return realAttrs.stream().anyMatch(tableAssociations.allAssociatedAttributes::contains);
            }
            return false;
        }

        public boolean hasRelatedAssociationsWithTable(@NotNull SQLQueryRowsSourceModel source) {
            Set<DBSEntityAttribute> tupleAttributes = this.extractRealAttributes(this.relatedContext.getColumnsList());
            Set<DBSEntityAttribute> sourceAttributes = this.extractRealAttributes(source.getRowsDataContext().getColumnsList());

            Set<DBSEntityAttribute> tupleAssociations = tupleAttributes.stream()
                .flatMap(a -> this.findAssociatedAttributes(this.associationPresenceResolutionMonitor, a).stream())
                .collect(Collectors.toSet());

            if (sourceAttributes.stream().anyMatch(tupleAssociations::contains)) {
                return true;
            }

            Set<DBSEntityAttribute> sourceAssociations = sourceAttributes.stream()
                .flatMap(a -> this.findAssociatedAttributes(this.associationPresenceResolutionMonitor, a).stream())
                .collect(Collectors.toSet());

            if (tupleAttributes.stream().anyMatch(sourceAssociations::contains)) {
                return true;
            }

            return false;
        }

        @NotNull
        private Map<DBSEntityAttribute, List<SQLQueryCompletionItem.SQLColumnNameCompletionItem>> getRealColumnNameCompletionItems() {
            return this.realColumnRefsByEntityAttribute != null
                ? this.realColumnRefsByEntityAttribute
                : (
                    this.realColumnRefsByEntityAttribute = this.context.getColumnsList().stream()
                        .filter(rc -> rc.realAttr != null && rc.realAttr.getParentObject() == rc.realSource)
                        .collect(Collectors.groupingBy(rc -> rc.realAttr)).entrySet().stream()
                        .collect(Collectors.toUnmodifiableMap(
                            Map.Entry::getKey, g -> g.getValue().stream().map(rc -> {
                                SQLQueryWordEntry word = makeFilterInfo(null, rc.symbol.getName());
                                int score = word.matches(filterOrNull, searchInsideWords);
                                return SQLQueryCompletionItem.forSubsetColumn(
                                    score, word, rc, context.getKnownSources().getResolutionResults().get(rc.source), true
                                );
                            }).toList()
                        ))
                );
        }

        @NotNull
        public List<SQLQueryCompletionItem.SQLColumnNameCompletionItem> getRealColumnRefsByEntityAttribute(
            @NotNull DBSEntityAttribute attr
        ) {
            return Optional.ofNullable(this.getRealColumnNameCompletionItems().get(attr)).orElse(Collections.emptyList());
        }

        @NotNull
        public EntityAssociationsInfo findAssociationsInfo(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) {
            return this.associatedAttrsByEntity.computeIfAbsent(table, e -> this.prepareAllAssociations(monitor, e));
        }

        @NotNull
        public Set<DBSEntityAttribute> findAssociatedAttributes(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute key) {
            return Optional.ofNullable(this.findAssociationsInfo(monitor, key.getParentObject()).associationsByAttribute.get(key))
                .map(t -> t.attributes)
                .orElse(Collections.emptySet());
        }

        @NotNull
        public Set<DBSEntity> findAssociatedEntities(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute key) {
            return Optional.ofNullable(this.findAssociationsInfo(monitor, key.getParentObject()).associationsByAttribute.get(key))
                .map(t -> t.entities)
                .orElse(Collections.emptySet());
        }

        @NotNull
        private EntityAssociationsInfo prepareAllAssociations(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) {
            try {
                Map<DBSEntityAttribute, EntityAssociationTargetsInfo> associatedAttributes =
                    Optional.ofNullable(entity.getAssociations(monitor))
                    .stream()
                    .flatMap(Collection::stream) // don't remove flatMap here, it exposes elements of the Optional collection!
                    .filter(c -> c instanceof DBSTableForeignKey fk)
                    .map(c -> {
                        try {
                            return ((DBSTableForeignKey) c).getAttributeReferences(monitor);
                        } catch (DBException e) {
                            return null;
                        }
                    })
                    .filter(aa -> aa != null && aa.size() == 1 && aa.getFirst() instanceof DBSTableForeignKeyColumn)
                    // TODO consider compound keys and filtered by the common path to the context of origin
                    .map(aa -> (DBSTableForeignKeyColumn) aa.getFirst())
                    .map(attrRef -> {
                        DBSEntityAttribute sourceAttr = attrRef.getAttribute();
                        DBSEntityAttribute targetAttr = attrRef.getReferencedColumn();
                        if (targetAttr != null && sourceAttr != null) {
                            if (sourceAttr.getParentObject() == entity) {
                                return Pair.of(sourceAttr, targetAttr);
                            } else {
                                return Pair.of(targetAttr, sourceAttr);
                            }
                        } else {
                            return null;
                        }
                    })
                    .filter(Objects::nonNull)
                    .collect(Collectors.groupingBy(
                        Pair::getFirst, // relation source attr is a key
                        Collectors.mapping(
                            Pair::getSecond,
                            Collectors.collectingAndThen(
                                Collectors.toSet(),
                                (Set<DBSEntityAttribute> targetAttrs) -> new EntityAssociationTargetsInfo(
                                    targetAttrs,
                                    targetAttrs.stream()
                                        .map(DBSEntityElement::getParentObject)
                                        .collect(Collectors.toUnmodifiableSet())
                                )
                            )
                        )
                    ));
                Set<DBSEntity> allAssociationTargets = associatedAttributes.values().stream()
                    .flatMap(t -> t.entities.stream())
                    .collect(Collectors.toUnmodifiableSet());
                Set<DBSEntityAttribute> allAssociatedAttributes = associatedAttributes.values().stream()
                    .flatMap(t -> t.attributes.stream())
                    .collect(Collectors.toUnmodifiableSet());
                return new EntityAssociationsInfo(entity, associatedAttributes, allAssociationTargets, allAssociatedAttributes);
            } catch (DBException e) {
                return new EntityAssociationsInfo(entity, Collections.emptyMap(), Collections.emptySet(), Collections.emptySet());
            }
        }
    }
}
