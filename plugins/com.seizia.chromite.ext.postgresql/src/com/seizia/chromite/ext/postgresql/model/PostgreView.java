/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.struct.RelationalObjectType;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObjectType;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.sql.ResultSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * PostgreView
 *
 * 설계: the view's definition with {@link DBPScriptObject#OPTION_OBJECT_ALTER} is the statement that replaces the view in
 * place: its own {@code CREATE OR REPLACE VIEW}, as Modify writes it ({@code PostgreViewManager}), without its triggers
 * ({@link DBPScriptObject#OPTION_DDL_SKIP_ATTACHED_OBJECTS}). Replacing keeps the view's permissions, comments, triggers,
 * rules and the views that read it; dropping it loses them or fails. The schema compare script uses it for a changed view
 * whose columns stay ({@code SQLDialect.isViewReplaceKeepingColumns}). A text that is the server's own {@code CREATE}
 * (RisingWave {@code SHOW CREATE}, a Redshift late-binding view) can't replace the view and gives none (empty).
 * A materialized view has no {@code OR REPLACE} and is no {@code PostgreView}.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: the in-place statement ({@link DBPScriptObject#OPTION_OBJECT_ALTER}). The schema compare script
 *   dropped and created a changed view, which lost its permissions, comments and rules and failed when another view read it
 *   (defect 601, docs/chromite/schema-compare.md "뷰 바꾸기").
 */
public class PostgreView extends PostgreViewBase
{
    private static final Pattern REPLACING_VIEW = Pattern.compile("^\\s*CREATE\\s+OR\\s+REPLACE\\s+VIEW\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    public PostgreView(PostgreSchema catalog)
    {
        super(catalog);
    }

    public PostgreView(
        PostgreSchema catalog,
        ResultSet dbResult)
    {
        super(catalog, dbResult);
    }

    @NotNull
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    @Override
    public String getName()
    {
        return super.getName();
    }

    @Override
    public boolean isView()
    {
        return true;
    }

    @Override
    public List<? extends DBSTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException
    {
        return null;
    }

    public String getTableTypeName() {
        return "VIEW";
    }

    /**
     * With {@link DBPScriptObject#OPTION_OBJECT_ALTER}: the statement that replaces the view in place (see the class comment),
     * or an empty text when the definition is no {@code CREATE OR REPLACE VIEW}.
     */
    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (!CommonUtils.getOption(options, DBPScriptObject.OPTION_OBJECT_ALTER)) {
            return super.getObjectDefinitionText(monitor, options);
        }
        // Replacing keeps the view's triggers and rules: written again, they would fail with "already exists"
        Map<String, Object> viewOptions = new HashMap<>(options);
        viewOptions.put(DBPScriptObject.OPTION_DDL_SKIP_ATTACHED_OBJECTS, true);
        String text = super.getObjectDefinitionText(monitor, viewOptions);
        return REPLACING_VIEW.matcher(SQLUtils.stripComments(getDataSource().getSQLDialect(), text)).lookingAt() ? text : "";
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_OBJECT_ALTER.equals(option) || super.supportsObjectDefinitionOption(option);
    }

    @NotNull
    @Override
    public DBSObjectType getObjectType() {
        return RelationalObjectType.TYPE_VIEW;
    }
}
