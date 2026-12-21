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
package com.seizia.chromite.ext.mimer.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.model.GenericProcedure;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

import java.sql.SQLException;
import java.util.Collection;

/**
 * A procedure/function declared inside a Mimer SQL module ({@code DECLARE PROCEDURE}/{@code
 * DECLARE FUNCTION} inside a {@code CREATE MODULE}) - see {@link MimerModule#getRoutines}.
 * Mimer SQL has no way to add, alter, or drop a single routine independently of the module's own
 * {@code CREATE MODULE} text, so this must be genuinely read-only.
 * <p>
 * Deliberately a separate class from {@link MimerProcedure} rather than that class plus a
 * "belongs to a module" flag: what the app offers for a routine is decided per class, not per
 * instance. {@code MimerProcedure} declares an editable {@code objectDefinitionText} property and
 * has its own manager ({@code MimerProcedureManager}) for its standalone editing. This class
 * declares no such property, so Object Explorer's Modify and Script as &gt; ALTER To do not apply
 * to it (they need that property, {@code SourceScripts#appliesModify} in ui.swing).
 * <p>
 * Its own manager, {@code MimerModuleRoutineManager}, is no maker, editor or renamer, so Object
 * Explorer offers no Delete, Rename or property edits for it. The object manager registry picks a
 * manager registered for the class itself before one registered for a superclass; without it,
 * {@code GenericProcedureManager} (ext.generic, registered for {@link GenericProcedure}) would
 * apply and allow Delete with {@code DROP PROCEDURE|FUNCTION schema.name(argument types)}, which
 * names a single routine of the module. The whole module is deleted with {@code DROP MODULE}
 * ({@code MimerModuleManager}).
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 주석을 지금 코드에 맞춤. 지운 SWT 소스 탭({@code GenericSourceViewEditor})과 열기 처리기
 *   ({@code NavigatorHandlerObjectOpen}) 대신 Swing의 Modify 조건과 속성 그리드의 링크를 적고, 이 클래스에도 상위 클래스의
 *   관리자가 적용되어 Delete가 보인다고 고침(전에는 관리자가 없어 지우기가 보이지 않는다고 적었다) (작업 667,
 *   docs/chromite/model-fixes.md "작업 중 찾은 죽은 코드와 틀린 주석")
 * - 2026-12-21 Chromite: 이 클래스의 관리자({@code MimerModuleRoutineManager})를 등록해 상위 클래스의 {@code GenericProcedureManager}가
 *   주던 Delete를 없앰. 모듈의 루틴은 모듈과 따로 지워지지 않는다 (결함 670, docs/chromite/model-fixes.md "Mimer 모듈 안의 루틴 지우기")
 *
 * @author Mimer Information Technology
 */
public class MimerModuleRoutine extends GenericProcedure {

    private final MimerModule module;
    private final UsedByCache usedByCache = new UsedByCache();
    private final UsesCache usesCache = new UsesCache();

    public MimerModuleRoutine(
        @NotNull MimerModule module,
        @NotNull String procedureName,
        @NotNull String specificName,
        @NotNull DBSProcedureType procedureType
    ) {
        super(module.getSchema(), procedureName, specificName, null, procedureType, null);
        this.module = module;
    }

    @NotNull
    public MimerModule getModule() {
        return module;
    }

    /**
     * Overridden to the real owning module, not the schema {@code super(...)} was constructed
     * with as its container. {@code AbstractProcedure#getParentObject()} just returns {@code
     * container} unchanged, but the container here is deliberately the schema - needed for
     * {@code getSchema()}/parameter-loading queries that key off it - while the real navigator
     * tree position is Schema -&gt; Modules -&gt; Module -&gt; Procedures/Functions -&gt; this
     * routine.
     * <p>
     * This override matters because {@link com.seizia.chromite.model.DBUtils#getObjectPath} walks
     * {@code getParentObject()} to rebuild a path back to the root, when the navigator needs to
     * resolve/open an object with no existing tree node yet - e.g. opening the real target of a
     * "Used By"/"Uses" row for a module-declared routine, whose lookup ({@link
     * MimerUtils#resolveDependencyObject}) reads the module's routine cache directly and never
     * needed a navigator node. Without this override, that walk would skip the module entirely
     * and land one level too high, where no schema-level folder is typed for a {@link
     * MimerModuleRoutine} (the schema's own Procedures/Functions folders are typed {@link
     * MimerProcedure}, a sibling class, not this one). The walk would then dead-end silently -
     * the row's Object link in the property grid of the Properties window and Object Details
     * ({@code PropertiesPanel#openLink} in ui.swing) does nothing when no node is found, with only a
     * debug log line - so the row would look correct but clicking it would do nothing.
     */
    @NotNull
    @Override
    public DBSObject getParentObject() {
        return module;
    }

    @Override
    public void loadProcedureColumns(@NotNull DBRProgressMonitor monitor) throws DBException {
        MimerUtils.loadProcedureColumns(this, monitor);
    }

    @NotNull
    @Association
    public Collection<MimerObjectUsedBy> getUsedBy(@NotNull DBRProgressMonitor monitor) throws DBException {
        return usedByCache.getAllObjects(monitor, this);
    }

    @NotNull
    @Association
    public Collection<MimerObjectUses> getUses(@NotNull DBRProgressMonitor monitor) throws DBException {
        return usesCache.getAllObjects(monitor, this);
    }

    @NotNull
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        usedByCache.clearCache();
        usesCache.clearCache();
        return super.refreshObject(monitor);
    }

    static class UsedByCache extends JDBCObjectCache<MimerModuleRoutine, MimerObjectUsedBy> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull MimerModuleRoutine owner
        ) throws SQLException {
            String objectType = owner.getProcedureType() == DBSProcedureType.FUNCTION ? "FUNCTION" : "PROCEDURE";
            return MimerObjectUsedBy.prepareUsedByStatementBySpecificName(
                session,
                owner.getSchema().getName(),
                owner.getUniqueName(),
                objectType
            );
        }

        @NotNull
        @Override
        protected MimerObjectUsedBy fetchObject(
            @NotNull JDBCSession session,
            @NotNull MimerModuleRoutine owner,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            return new MimerObjectUsedBy(owner, resultSet);
        }
    }

    static class UsesCache extends JDBCObjectCache<MimerModuleRoutine, MimerObjectUses> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull MimerModuleRoutine owner
        ) throws SQLException {
            String objectType = owner.getProcedureType() == DBSProcedureType.FUNCTION ? "FUNCTION" : "PROCEDURE";
            return MimerObjectUses.prepareUsesStatementBySpecificName(
                session,
                owner.getSchema().getName(),
                owner.getUniqueName(),
                objectType
            );
        }

        @NotNull
        @Override
        protected MimerObjectUses fetchObject(
            @NotNull JDBCSession session,
            @NotNull MimerModuleRoutine owner,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            return new MimerObjectUses(owner, resultSet);
        }
    }
}
