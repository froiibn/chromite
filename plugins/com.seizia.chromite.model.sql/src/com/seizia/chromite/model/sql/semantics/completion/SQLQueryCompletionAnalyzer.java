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

import org.eclipse.jface.text.BadLocationException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableParametrized;
import com.seizia.chromite.model.sql.completion.SQLCompletionAnalyzer;
import com.seizia.chromite.model.sql.completion.SQLCompletionContext;
import com.seizia.chromite.model.sql.completion.SQLCompletionRequest;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryConnectionDummyContext;
import com.seizia.chromite.model.stm.LSMInspections;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.Pair;

import java.lang.reflect.InvocationTargetException;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;


/**
 * Turns the items of the completion context into proposals
 * <p>
 * 설계: 이름 뒤의 빈칸은 여기서 정한다. 항목은 어느 자리에 들어가는지 모르기 때문이다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 첫 글자를 친 열 이름 뒤에도 빈 자리에서처럼 빈칸을 넣음
 *   (작업 1339, docs/chromite/swing-sql-completion.md "열 이름의 첫 글자를 친 뒤")
 */
public class SQLQueryCompletionAnalyzer implements DBRRunnableParametrized<DBRProgressMonitor> {

    private static final Log log = Log.getLog(SQLCompletionAnalyzer.class);

    @NotNull
    private final Function<DBRProgressMonitor, SQLQueryCompletionContext> completionContextSupplier;
    @NotNull
    protected final SQLCompletionRequest request;
    @NotNull
    private final Supplier<Integer> currentCompletionOffsetSupplier;
    @NotNull
    private final AtomicReference<Pair<Integer, List<SQLQueryCompletionProposal>>> result = new AtomicReference<>(Pair.of(
        null,
        Collections.emptyList()
    ));
    private SQLQueryCompletionProposalContext proposalContext;

    public SQLQueryCompletionAnalyzer(
        @NotNull Function<DBRProgressMonitor, SQLQueryCompletionContext> completionContextSupplier,
        @NotNull SQLCompletionRequest request,
        @NotNull Supplier<Integer> currentCompletionOffsetSupplier
    ) {
        this.completionContextSupplier = completionContextSupplier;
        this.request = request;
        this.currentCompletionOffsetSupplier = currentCompletionOffsetSupplier;
    }

    @Override
    public void run(@NotNull DBRProgressMonitor monitor) throws InvocationTargetException, InterruptedException {
        SQLQueryCompletionContext completionContext = this.completionContextSupplier.apply(monitor);
        //        while (completionContext.getRequestOffset() != this.completionRequestPostion.getOffset()) {
        //            // Context preparation was initiated after the parsing when the user stopped typing,
        //            // but then he started typing again, before the context preparation was finished.
        //            // No need to proceed with actual proposals preparation, we can just repeat the completion context preparation.
        //            completionContext = this.editor.obtainCompletionContext(this.completionRequestPostion);
        //        }

        Pair<Integer, List<SQLQueryCompletionProposal>> result;
        SQLCompletionContext requestContext = this.request.getContext();
        if (completionContext != null && requestContext.getDataSource() != null && requestContext.getExecutionContext() != null) {
            // TODO don't we want to be able to accomplish subqueries and such even without the connection?
            this.proposalContext = this.createProposalContext(completionContext);
            List<SQLQueryCompletionProposal> proposals = this.prepareContextfulCompletion(monitor, completionContext);
            result = Pair.of(completionContext.getRequestOffset(), proposals);
        } else {
            int completionRequestPosition = completionContext != null
                ? completionContext.getRequestOffset()
                : this.currentCompletionOffsetSupplier.get();
            result = Pair.of(completionRequestPosition, Collections.emptyList());
        }

        this.result.set(result);
    }

    @NotNull
    protected SQLQueryCompletionProposalContext createProposalContext(@NotNull SQLQueryCompletionContext completionContext) {
        return new SQLQueryCompletionProposalContext(this.request, completionContext.getRequestOffset());
    }

    @Nullable
    private String getTextFragmentAt(int offset, int length) {
        if (offset >= 0 && offset + length <= this.request.getDocument().getLength()) {
            try {
                return this.request.getDocument().get(offset, length);
            } catch (BadLocationException e) {
                return null;
            }
        } else {
            return null;
        }
    }

    @NotNull
    private List<SQLQueryCompletionProposal> prepareContextfulCompletion(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLQueryCompletionContext completionContext
    ) {
        Collection<SQLQueryCompletionSet> completionSets = completionContext.prepareProposal(monitor, this.request);
        SQLQueryCompletionTextProvider textProvider = new SQLQueryCompletionTextProvider(this.request, completionContext, monitor);

        List<SQLQueryCompletionProposal> proposals = new LinkedList<>();

        // FIXME forcibly exclude duplicated completions for now;
        //  correct fix requires better completion scenarios distinguishing to not prepare unnecessary items at all
        Set<String> texts = new HashSet<>();
        for (SQLQueryCompletionSet completionSet : completionSets) {
            for (SQLQueryCompletionItem item : completionSet.getItems()) {
                DBSObject object = SQLQueryConnectionDummyContext.isDummyObject(item.getObject()) ? null : item.getObject();
                String text = item.apply(textProvider);
                if (texts.add(text)) {
                    String decoration = item.apply(SQLQueryCompletionExtraTextProvider.INSTANCE);
                    String description = item.apply(SQLQueryCompletionDescriptionProvider.INSTANCE);
                    String replacementString = this.prepareReplacementString(item, text, completionContext);
                    proposals.add(this.createProposal(
                        item.getKind(),
                        object,
                        this.prepareProposalImage(item),
                        text,
                        decoration,
                        description,
                        replacementString,
                        completionSet.getReplacementPosition(),
                        completionSet.getReplacementLength(),
                        item.getFilterInfo(),
                        item.getScore()
                    ));
                }
            }
        }

        return proposals;
    }

    @NotNull
    protected SQLQueryCompletionProposal createProposal(
        @NotNull SQLQueryCompletionItemKind itemKind,
        @Nullable DBSObject object,
        @Nullable DBPImage image,
        @Nullable String displayString,
        @Nullable String decorationString,
        @NotNull String description,
        @NotNull String replacementString,
        int replacementOffset,
        int replacementLength,
        @Nullable SQLQueryWordEntry filterString,
        int proposalScore
    ) {
        return new SQLQueryCompletionProposal(
            this.proposalContext,
            itemKind,
            object,
            image,
            displayString,
            decorationString,
            description,
            replacementString,
            replacementOffset,
            replacementLength,
            filterString,
            proposalScore
        );
    }

    @NotNull
    private String prepareReplacementString(
        @NotNull SQLQueryCompletionItem item,
        @NotNull String text,
        @NotNull SQLQueryCompletionContext completionContext
    ) {
        LSMInspections.SyntaxInspectionResult inspectionResult = completionContext.getInspectionResult();
        boolean whitespaceNeeded = item.getKind() == SQLQueryCompletionItemKind.RESERVED || (
            !text.endsWith(" ") && this.proposalContext.isInsertSpaceAfterProposal() && (
                (inspectionResult.expectingTableReference() && item.getKind().isTableName) ||
                    ((inspectionResult.expectingColumnReference() || inspectionResult.expectingColumnName()
                        || completionContext.isColumnNameTyped()) && item.getKind().isColumnName) ||
                    item.getKind() == SQLQueryCompletionItemKind.SCRIPT_VARIABLE ||
                    item.getKind() == SQLQueryCompletionItemKind.LOCAL_VARIABLE
            )
        );
        return whitespaceNeeded ? text + " " : text;
    }

    @NotNull
    public List<? extends SQLQueryCompletionProposal> getResult() {
        return this.result.get().getSecond();
    }

    public Integer getActualContextOffset() {
        return this.result.get().getFirst();
    }

    @NotNull
    protected DBPImage prepareProposalImage(@NotNull SQLQueryCompletionItem item) {
        return switch (item.getKind()) {
            case SCHEMA, CATALOG, UNKNOWN -> DBValueFormatting.getObjectImage(item.getObject());
            case TYPE -> item.getObject() == null ? DBIcon.TREE_DATA_TYPE : DBValueFormatting.getObjectImage(item.getObject());
            case RESERVED -> DBIcon.SQL_TEXT;
            case SUBQUERY_ALIAS, RELATED_SUBQUERY_ALIAS -> DBIcon.TREE_TABLE_ALIAS;
            case DERIVED_COLUMN_NAME -> DBIcon.TREE_DERIVED_COLUMN;
            case NEW_TABLE_NAME, USED_TABLE_NAME, RELATED_TABLE_NAME -> {
                DBPObject object = item.getObject();
                yield object == null ? DBIcon.TREE_TABLE : DBValueFormatting.getObjectImage(object);
            }
            case TABLE_COLUMN_NAME -> DBIcon.TREE_COLUMN;
            case GLOBAL_PSEUDO_COLUMN, SCRIPT_VARIABLE, LOCAL_VARIABLE -> DBIcon.TREE_ATTRIBUTE;
            case COMPOSITE_FIELD_NAME -> DBIcon.TREE_DATA_TYPE;
            case JOIN_CONDITION -> DBIcon.TREE_CONSTRAINT;
            case PROCEDURE -> item.getObject() == null ? DBIcon.TREE_FUNCTION : DBValueFormatting.getObjectImage(item.getObject());
            default -> throw new IllegalStateException("Unexpected completion item kind " + item.getKind());
        };
    }
}
