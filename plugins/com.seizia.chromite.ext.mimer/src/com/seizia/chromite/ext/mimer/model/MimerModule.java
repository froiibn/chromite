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
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mimer.MimerConstants;
import com.seizia.chromite.model.DBPSaveableObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCObjectCache;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectWithScript;
import com.seizia.chromite.model.struct.rdb.DBSProcedureType;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Mimer SQL module - a named collection of routines and their shared declarations. Carries
 * **create/drop** support (see {@link com.seizia.chromite.ext.mimer.edit.MimerModuleManager}) via
 * a second constructor for a not-yet-persisted module. No ALTER - Mimer SQL has no {@code ALTER
 * MODULE}, only drop-and-recreate.
 * <p>
 * Implements {@link DBSObjectWithScript} for {@link #setObjectDefinitionText}, and declares
 * {@code objectDefinitionText} as an editable property, for the drop-and-recreate edit of {@code
 * MimerModuleManager#addObjectModifyActions}. The Swing app does not offer that edit for a module:
 * Object Explorer's Modify and Script as &gt; ALTER To apply to procedures, functions, views,
 * triggers and packages only ({@code SourceScripts#appliesModify} in ui.swing). The module's text
 * is shown by Script as &gt; CREATE To and View DDL, read through {@link #getObjectDefinitionText}.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 클래스 주석의 지운 SWT 소스 탭({@code MimerModuleSourceViewEditor}, {@code GenericSourceViewEditor}) 설명을 지금의
 *   Swing 동작(Modify가 모듈에는 해당하지 않음)으로 고침 (결함 670, docs/chromite/model-fixes.md "Mimer 모듈 안의 루틴 지우기")
 *
 * @author Mimer Information Technology
 */
public class MimerModule implements DBSObject, DBPScriptObject, DBPSaveableObject, DBSObjectWithScript, MimerCommentable {

    private final RoutineCache routineCache = new RoutineCache();
    private final MimerSchema schema;
    private String name;
    private String source;
    private boolean persisted = true;
    private String comment;

    public MimerModule(@NotNull MimerSchema schema, @NotNull JDBCResultSet dbResult) {
        this.schema = schema;
        this.name = JDBCUtils.safeGetString(dbResult, "MODULE_NAME");
    }

    /**
     * For a brand-new, not-yet-created module - see {@link com.seizia.chromite.ext.mimer.edit.MimerModuleManager}.
     */
    public MimerModule(@NotNull MimerSchema schema, @NotNull String name) {
        this.schema = schema;
        this.name = name;
        this.persisted = false;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    public void setName(@NotNull String name) {
        this.name = name;
    }

    @NotNull
    public MimerSchema getSchema() {
        return schema;
    }

    @Nullable
    @Override
    public String getDescription() {
        return null;
    }

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    @NotNull
    @Override
    public DBSObject getParentObject() {
        return schema;
    }

    @NotNull
    @Override
    public MimerDataSource getDataSource() {
        return (MimerDataSource) schema.getDataSource();
    }

    /**
     * The {@code @Property} annotation is required - without it the Source tab's Save silently
     * discards edits instead of calling {@link #setObjectDefinitionText} (see {@code
     * MimerProcedure}'s identical getter).
     * <p>
     * {@code source} must be cached on first read regardless of {@code persisted} (same pattern
     * as {@code GenericProcedure}/{@code GenericTrigger}): re-querying {@code
     * EXT_SOURCE_DEFINITION} on every call would return the old, pre-edit body when {@code
     * MimerModuleManager.addObjectModifyActions} builds its {@code CREATE MODULE} action - the
     * object is still {@code persisted == true} at that point, since the DROP hasn't run yet.
     */
    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (source == null) {
            source = persisted
                ? MimerUtils.readSourceDefinition(monitor, this, schema.getName(), name, MimerConstants.SOURCE_TYPE_MODULE, "OBJECT_NAME")
                : "";
        }
        return source;
    }

    @Override
    public void setObjectDefinitionText(@NotNull String source) {
        this.source = source;
    }

    /**
     * {@code COMMENT ON MODULE "schema"."name" IS '...'}. See {@link
     * com.seizia.chromite.ext.mimer.edit.MimerModuleManager} for the write side.
     */
    @Nullable
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getComment(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (comment == null && persisted) {
            comment = MimerUtils.readObjectComment(monitor, this, schema.getName(), null, name, "MODULE");
        }
        return comment;
    }

    public void setComment(@Nullable String comment) {
        this.comment = comment;
    }

    @NotNull
    @Association
    public Collection<MimerModuleRoutine> getRoutines(@NotNull DBRProgressMonitor monitor) throws DBException {
        return routineCache.getAllObjects(monitor, this);
    }

    @NotNull
    @Association
    public Collection<MimerModuleRoutine> getProceduresOnly(@NotNull DBRProgressMonitor monitor) throws DBException {
        return filterByType(monitor, DBSProcedureType.PROCEDURE);
    }

    @NotNull
    @Association
    public Collection<MimerModuleRoutine> getFunctionsOnly(@NotNull DBRProgressMonitor monitor) throws DBException {
        return filterByType(monitor, DBSProcedureType.FUNCTION);
    }

    @NotNull
    private Collection<MimerModuleRoutine> filterByType(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSProcedureType type
    ) throws DBException {
        List<MimerModuleRoutine> result = new ArrayList<>();
        for (MimerModuleRoutine routine : routineCache.getAllObjects(monitor, this)) {
            if (routine.getProcedureType() == type) {
                result.add(routine);
            }
        }
        return result;
    }

    /**
     * A module's own {@code DECLARE PROCEDURE}/{@code DECLARE FUNCTION} routines, shown only
     * nested here (not in the schema-level Procedures/Functions folders - {@code
     * MimerMetaModel#loadProcedures} filters them out there) since a module routine isn't
     * independently creatable, alterable, or droppable; only the module's own {@code CREATE
     * MODULE} text changes one. Uses {@link MimerModuleRoutine}, not {@code MimerProcedure}, so
     * the Source tab renders genuinely read-only - see that class's Javadoc.
     */
    static class RoutineCache extends JDBCObjectCache<MimerModule, MimerModuleRoutine> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MimerModule module) throws SQLException {
            JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT ROUTINE_NAME, SPECIFIC_NAME, ROUTINE_TYPE\n" +
                "FROM INFORMATION_SCHEMA.ROUTINES\n" +
                "WHERE MODULE_SCHEMA = ? AND MODULE_NAME = ?\n" +
                "ORDER BY ROUTINE_NAME");
            dbStat.setString(1, module.getSchema().getName());
            dbStat.setString(2, module.getName());
            return dbStat;
        }

        @NotNull
        @Override
        protected MimerModuleRoutine fetchObject(
            @NotNull JDBCSession session,
            @NotNull MimerModule module,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            String routineName = JDBCUtils.safeGetString(resultSet, "ROUTINE_NAME");
            String specificName = JDBCUtils.safeGetString(resultSet, "SPECIFIC_NAME");
            DBSProcedureType type = "FUNCTION".equalsIgnoreCase(JDBCUtils.safeGetStringTrimmed(resultSet, "ROUTINE_TYPE"))
                ? DBSProcedureType.FUNCTION : DBSProcedureType.PROCEDURE;
            return new MimerModuleRoutine(module, routineName, specificName, type);
        }
    }
}
