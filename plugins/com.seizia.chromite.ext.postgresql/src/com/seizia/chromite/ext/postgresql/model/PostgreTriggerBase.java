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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;

/**
 * Base of PostgreSQL table triggers and event triggers.
 *
 * 설계: both kinds keep the firing state the catalog gives ({@code tgenabled}, {@code evtenabled}: {@code O} origin,
 * {@code D} disabled, {@code R} replica, {@code A} always). {@code CREATE [EVENT] TRIGGER} always makes the origin state, so a
 * definition that creates the trigger again is followed by the clause that gives back any other state
 * ({@link #getEnabledStateClause}); the subclasses write the statement around it.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #getEnabledStateClause}. Modify dropped and created the trigger again, so a disabled, replica
 *   or always trigger came back enabled on origin (defect 478, docs/chromite/swing-source-editor.md).
 */
public abstract class PostgreTriggerBase implements DBSTrigger, DBPQualifiedObject, PostgreObject, PostgreScriptObject, DBPStatefulObject, DBPScriptObjectExt2, DBPNamedObject2, DBPRefreshableObject, DBPSaveableObject {

    private final PostgreDatabase database;
    protected String name;
    private boolean persisted;

    PostgreTriggerBase(@NotNull PostgreDatabase database, String name, boolean persisted) {
        this.database = database;
        this.name = name;
        this.persisted = persisted;
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource() {
        return database.getDataSource();
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return database;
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

    @Override
    public boolean isPersisted() {
        return persisted;
    }

    @Override
    public void setPersisted(boolean persisted) {
        this.persisted = persisted;
    }

    public abstract String getEnabledState();

    /**
     * The clause of {@code ALTER TABLE … TRIGGER} / {@code ALTER EVENT TRIGGER} that gives a saved trigger its firing state
     * ({@code DISABLE}, {@code ENABLE REPLICA}, {@code ENABLE ALWAYS}); null for the origin state {@code CREATE} makes, for an
     * unknown state and for a trigger not saved yet.
     */
    @Nullable
    protected String getEnabledStateClause() {
        if (!isPersisted() || getEnabledState() == null) {
            return null;
        }
        return switch (getEnabledState()) {
            case "D" -> "DISABLE";
            case "R" -> "ENABLE REPLICA";
            case "A" -> "ENABLE ALWAYS";
            default -> null;
        };
    }

    public abstract String getBody();

    public abstract PostgreProcedure getFunction(DBRProgressMonitor monitor) throws DBException;

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_INCLUDE_COMMENTS.equals(option);
    }
}
