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
package com.seizia.chromite.model.sql.semantics;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.impl.struct.RelationalObjectType;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryExprType;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsDataContext;
import com.seizia.chromite.model.sql.semantics.context.SQLQueryRowsSourceContext;
import com.seizia.chromite.model.sql.semantics.context.SourceResolutionResult;
import com.seizia.chromite.model.stm.LSMInspections;
import com.seizia.chromite.model.stm.STMTreeNode;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectType;

import java.util.Collections;
import java.util.Set;

/**
 * The origin providing symbols occurring as identifiers in a query text (actually faced with or potential)
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: 호출문(CALL/EXEC)의 루틴 이름을 나타내는 {@link DbObjectFilterMode#CALL}과 {@link DbObjectRef}의 거르기 방식을 추가.
 *   CALL 뒤는 테이블 자리가 아니라서 이름 원천이 자동완성에 쓰이지 않았다 (docs/chromite/swing-sql-completion.md)
 * - 2026-12-30 Chromite: 모델이 읽지 않은 자리의 이름 원천 {@link KnownRowsSources}
 *   (작업 1340, docs/chromite/swing-sql-completion.md "INSERT, UPDATE, DELETE, MERGE 앞의 WITH")
 */
public abstract class SQLQuerySymbolOrigin {

    public interface Visitor {
        void visitDbObjectFromDbObject(DbObjectFromDbObject origin);

        void visitDbObjectRef(DbObjectRef origin);

        void visitColumnRefFromReferencedContext(ColumnRefFromReferencedContext origin);

        void visitMemberOfType(MemberOfType origin);

        void visitRowsSourceRef(RowsSourceRef rowsSourceRef);

        void visitRowsDataRef(RowsDataRef rowsDataRef);

        void visitExpandableRowsTupleRef(ExpandableRowsTupleRef tupleRef);

        void visitColumnNameFromRowsData(ColumnNameFromRowsData origin);

        void visitSyntaxBasedFromRowsData(SyntaxBasedFromRowsData origin);

        void visitScriptVariableRef(ScriptVariableRef origin);
    }

    public abstract boolean isChained();

    public abstract void apply(Visitor visitor);

    public boolean isApplicable(@NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult) {
        return true;
    }

    /**
     * Purpose of the objects produced by the origin in the corresponding lexical context
     */
    public enum DbObjectFilterMode {
        DEFAULT,
        ROWSET,
        VALUE,
        FUNCTION,
        TABLE,
        TYPE,
        OBJECT,
        /**
         * Name of a routine invoked by a call statement ({@code CALL}, {@code EXEC})
         */
        CALL
    }

    /**
     * DB object is a scope for its child name
     */
    public static class DbObjectFromDbObject extends SQLQuerySymbolOrigin {

        @NotNull
        private final DBSObject object;

        @NotNull
        private final Set<DBSObjectType> objectTypes;

        @NotNull
        private final SQLQueryRowsSourceContext rowsContext;

        @NotNull
        private final DbObjectFilterMode  filterMode;

        public DbObjectFromDbObject(
            @NotNull DBSObject object,
            @NotNull SQLQueryRowsSourceContext rowsContext,
            @NotNull DbObjectFilterMode filterMode
        ) {
            this.object = object;
            this.objectTypes = Collections.emptySet();
            this.rowsContext = rowsContext;
            this.filterMode = filterMode;
        }

        @NotNull
        public DBSObject getObject() {
            return this.object;
        }

        @NotNull
        public Set<DBSObjectType> getMemberTypes() {
            return this.objectTypes;
        }

        @NotNull
        public SQLQueryRowsSourceContext getRowsContext() {
            return this.rowsContext;
        }

        @NotNull
        public DbObjectFilterMode getFilterMode() {
            return this.filterMode;
        }

        @Override
        public boolean isChained() {
            return true;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitDbObjectFromDbObject(this);
        }
    }

    /**
     * Context is a scope for DB object name
     */
    public static class DbObjectRef extends RowsSourceRef {

        @NotNull
        private final Set<DBSObjectType> objectTypes;

        private final boolean includingRowsets;

        @NotNull
        private final DbObjectFilterMode filterMode;

        public DbObjectRef(
            @NotNull SQLQueryRowsSourceContext rowsSourceContext,
            @NotNull DBSObjectType objectType
        ) {
            this(rowsSourceContext, Set.of(objectType), false);
        }

        public DbObjectRef(
            @NotNull SQLQueryRowsSourceContext rowsSourceContext,
            @NotNull Set<DBSObjectType> objectTypes,
            boolean includingRowsets
        ) {
            this(rowsSourceContext, objectTypes, includingRowsets, DbObjectFilterMode.DEFAULT);
        }

        public DbObjectRef(
            @NotNull SQLQueryRowsSourceContext rowsSourceContext,
            @NotNull Set<DBSObjectType> objectTypes,
            boolean includingRowsets,
            @NotNull DbObjectFilterMode filterMode
        ) {
            super(rowsSourceContext);
            this.objectTypes = objectTypes;
            this.includingRowsets = includingRowsets;
            this.filterMode = filterMode;
        }

        @NotNull
        public Set<DBSObjectType> getObjectTypes() {
            return this.objectTypes;
        }

        public boolean isIncludingRowsets() {
            return this.includingRowsets;
        }

        @NotNull
        public DbObjectFilterMode getFilterMode() {
            return this.filterMode;
        }

        @Override
        public boolean isApplicable(@NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult) {
            // Data type and call target names are not table references for the syntax inspection,
            // but their statement model already says that a name of this kind is expected here
            return this.objectTypes.contains(RelationalObjectType.TYPE_DATA_TYPE)
                || this.filterMode == DbObjectFilterMode.CALL
                || super.isApplicable(syntaxInspectionResult);
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitDbObjectRef(this);
        }
    }

    /**
     * Explicitly referenced source is a scope for column name provided by the underlying rowset query node
     * (like a column provided by the table or subquery through the corresponding alias, or through the fully-qualified table name)
     */
    public static class ColumnRefFromReferencedContext extends SQLQuerySymbolOrigin {

        private final SourceResolutionResult referencedSource;

        public ColumnRefFromReferencedContext(SourceResolutionResult referencedSource) {
            this.referencedSource = referencedSource;
        }

        @Override
        public boolean isChained() {
            return true;
        }

        public SourceResolutionResult getRowsSource() {
            return this.referencedSource;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitColumnRefFromReferencedContext(this);
        }
    }

    /**
     * Type is a scope for its member name
     */
    public static class MemberOfType extends SQLQuerySymbolOrigin {
        @NotNull
        private final SQLQueryExprType type;

        public MemberOfType(@NotNull SQLQueryExprType type) {
            this.type = type;
        }

        @NotNull
        public final SQLQueryExprType getType() {
            return this.type;
        }

        @Override
        public boolean isChained() {
            return true;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitMemberOfType(this);
        }
    }

    public static class RowsSourceRef extends SQLQuerySymbolOrigin {

        @NotNull
        private final SQLQueryRowsSourceContext rowsSourceContext;

        public RowsSourceRef(@NotNull SQLQueryRowsSourceContext rowsSourceContext) {
            this.rowsSourceContext = rowsSourceContext;
        }

        public boolean isChained() {
            return false;
        }

        @Override
        public boolean isApplicable(@NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult) {
            return syntaxInspectionResult.expectingTableReference();
        }

        @NotNull
        public SQLQueryRowsSourceContext getRowsSourceContext() {
            return this.rowsSourceContext;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitRowsSourceRef(this);
        }
    }

    /**
     * The rows sources known at a place the model does not describe: what can stand there is left to the syntax inspection
     */
    public static class KnownRowsSources extends RowsSourceRef {
        public KnownRowsSources(@NotNull SQLQueryRowsSourceContext rowsSourceContext) {
            super(rowsSourceContext);
        }
    }

    public static class RowsDataRef extends SQLQuerySymbolOrigin {
        
        @NotNull
        private final SQLQueryRowsDataContext rowsDataContext;

        public RowsDataRef(@NotNull SQLQueryRowsDataContext rowsDataContext) {
            this.rowsDataContext = rowsDataContext;
        }

        public boolean isChained() {
            return false;
        }

        @Override
        public boolean isApplicable(@NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult) {
            return syntaxInspectionResult.expectingColumnReference();
        }

        @NotNull
        public SQLQueryRowsDataContext getRowsDataContext() {
            return this.rowsDataContext;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitRowsDataRef(this);
        }
    }

    /**
     * Context is a scope for strictly simple separate column name
     */
    public static class ColumnNameFromRowsData extends RowsDataRef {

        public ColumnNameFromRowsData(@NotNull SQLQueryRowsDataContext dataContext) {
            super(dataContext);
        }

        @Override
        public boolean isApplicable(@NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult) {
            return syntaxInspectionResult.expectingColumnName();
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitColumnNameFromRowsData(this);
        }
    }

    /**
     * Placeholder is a reference to a columns subset provided by the referencedSource or to all columns of the rows data
     */
    public static class ExpandableRowsTupleRef extends RowsDataRef {

        @NotNull
        private final STMTreeNode placeholder;

        @Nullable
        private final SourceResolutionResult referencedSource;

        public ExpandableRowsTupleRef(
            @NotNull STMTreeNode placeholder,
            @NotNull SQLQueryRowsDataContext dataContext,
            @Nullable SourceResolutionResult referencedSource
        ) {
            super(dataContext);
            this.placeholder = placeholder;
            this.referencedSource = referencedSource;
        }

        @Override
        public boolean isChained() {
            return true;
        }

        @Override
        public boolean isApplicable(@NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult) {
            return true;
        }

        @NotNull
        public STMTreeNode getPlaceholder() {
            return this.placeholder;
        }

        @Nullable
        public SourceResolutionResult getReferencedSource() {
            return this.referencedSource;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitExpandableRowsTupleRef(this);
        }
    }

    /**
     * Context is a scope for strictly simple separate column name
     */
    public static class SyntaxBasedFromRowsData extends RowsDataRef {

        public SyntaxBasedFromRowsData(@NotNull SQLQueryRowsDataContext dataContext) {
            super(dataContext);
        }

        @Override
        public boolean isApplicable(@NotNull LSMInspections.SyntaxInspectionResult syntaxInspectionResult) {
            return true;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitSyntaxBasedFromRowsData(this);
        }
    }

    /**
     * Context is a scope for strictly variable name
     */
    public static class ScriptVariableRef extends SQLQuerySymbolOrigin {

        @NotNull
        private final SQLQueryRowsSourceContext rowsSourceContext;

        public ScriptVariableRef(@NotNull SQLQueryRowsSourceContext rowsSourceContext) {
            this.rowsSourceContext = rowsSourceContext;
        }

        @NotNull
        public SQLQueryRowsSourceContext getRowsSourceContext() {
            return this.rowsSourceContext;
        }

        @Override
        public boolean isChained() {
            return false;
        }

        @Override
        public void apply(Visitor visitor) {
            visitor.visitScriptVariableRef(this);
        }
    }
}
