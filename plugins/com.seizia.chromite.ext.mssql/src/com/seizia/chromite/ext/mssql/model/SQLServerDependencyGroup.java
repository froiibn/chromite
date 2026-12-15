/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerMessages;
import com.seizia.chromite.model.meta.Association;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;

import java.util.Collection;
import java.util.List;

/**
 * One of the two groups of a SQL Server object's "Dependencies" folder: the objects it depends on, or the objects that
 * depend on it ({@link SQLServerDependency}).
 *
 * 설계: Oracle의 {@code OracleDependencyGroup}과 같다. 두 방향을 한 폴더의 두 묶음으로 두어 Object Details의 한 탭에 함께 보인다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 400 P16, docs/chromite/swing-explorer-productivity.md "Object Details")
 */
public class SQLServerDependencyGroup implements DBSObject {

    private final SQLServerObject owner;
    private final boolean dependents;

    private SQLServerDependencyGroup(@NotNull SQLServerObject owner, boolean dependents) {
        this.owner = owner;
        this.dependents = dependents;
    }

    /**
     * Both groups of the object: what it depends on first, then what depends on it.
     */
    @NotNull
    static List<SQLServerDependencyGroup> of(@NotNull SQLServerObject owner) {
        return List.of(new SQLServerDependencyGroup(owner, false), new SQLServerDependencyGroup(owner, true));
    }

    @NotNull
    SQLServerObject getOwner() {
        return owner;
    }

    @Association
    public Collection<SQLServerDependency> getEntries(DBRProgressMonitor monitor) throws DBException {
        return SQLServerDependency.readDependencies(monitor, this, dependents);
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return dependents ? SQLServerMessages.dependencies_dependent_name : SQLServerMessages.dependencies_dependency_name;
    }

    @Nullable
    @Override
    public String getDescription() {
        return dependents ? SQLServerMessages.dependencies_dependent_description : SQLServerMessages.dependencies_dependency_description;
    }

    @Override
    public boolean isPersisted() {
        return owner.isPersisted();
    }

    @NotNull
    @Override
    public DBSObject getParentObject() {
        return owner;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return owner.getDataSource();
    }
}
