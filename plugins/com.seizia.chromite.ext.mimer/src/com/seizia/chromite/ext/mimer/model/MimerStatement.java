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
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBPSaveableObject;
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
import com.seizia.chromite.model.struct.cache.DBSObjectCache;

import java.sql.SQLException;
import java.util.Collection;
import java.util.Map;

/**
 * A Mimer SQL {@code STATEMENT} - a precompiled, stored SQL statement (like PostgreSQL {@code
 * PREPARE}), executed by name once created. Needs {@code EXECUTE} privilege to use (see {@link
 * MimerStatementPrivilege}).
 * <p>
 * {@link #scrollable}/{@link #forwardOnly} back the {@code CREATE [SCROLL|NO SCROLL] STATEMENT}
 * header (from {@code INFORMATION_SCHEMA.EXT_STATEMENTS}), omitted entirely when both are
 * {@code true}. The body text is read separately from {@code EXT_STATEMENT_DEFINITION} (see
 * {@link MimerUtils#readStatementDefinition}) - a different view from every other Mimer SQL
 * schema object's {@code EXT_SOURCE_DEFINITION}, though both views hold the same body text for
 * a statement.
 * <p>
 * There's no {@code ALTER STATEMENT} that changes the text - only {@code ALTER STATEMENT ...
 * REFRESH}, a recompile with no text change, not modeled here - so editing an existing
 * statement's source drops and recreates it, same as {@link MimerModule}/{@link
 * MimerProcedure}/{@link MimerTableTrigger}. See {@link
 * com.seizia.chromite.ext.mimer.edit.MimerStatementManager}.
 * <p>
 * 설계: 문장은 이름만으로 만들 수 없다. {@code CREATE STATEMENT}의 글 전체가 문장이다. 그래서 {@code objectDefinitionText}를 필수 속성
 * ({@code required = true})으로 선언해 이름만 받는 Swing의 New … 길({@code NewObjectDialogs.hasUnaskedRequiredValue})이 이 종류를 빼게 한다
 * ({@link MimerModule}과 같음).
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: {@code objectDefinitionText}를 필수로 선언해 이름만 받는 New Statement…을 없앰. 그 길은 이름을 넣지 못해 실패했고,
 *   넣었어도 빈 문장이었다. 지운 SWT UI를 적은 주석을 고침 (결함 674, docs/chromite/model-fixes.md "Mimer 모듈 만들기")
 *
 * @author Mimer Information Technology
 */
public class MimerStatement implements DBSObject, DBPSaveableObject, DBPRefreshableObject, DBSObjectWithScript, MimerCommentable {

    private final PrivilegeCache privilegeCache = new PrivilegeCache();
    private final UsesCache usesCache = new UsesCache();
    private final MimerSchema schema;
    private String name;
    private boolean scrollable;
    private boolean forwardOnly;
    private String source;
    private boolean persisted = true;
    private String comment;

    public MimerStatement(@NotNull MimerSchema schema, @NotNull JDBCResultSet dbResult) {
        this.schema = schema;
        this.name = JDBCUtils.safeGetString(dbResult, "STATEMENT_NAME");
        this.scrollable = "YES".equalsIgnoreCase(JDBCUtils.safeGetStringTrimmed(dbResult, "IS_SCROLLABLE"));
        this.forwardOnly = "YES".equalsIgnoreCase(JDBCUtils.safeGetStringTrimmed(dbResult, "IS_FORWARD_ONLY"));
    }

    /**
     * For a brand-new, not-yet-created statement - see {@link
     * com.seizia.chromite.ext.mimer.edit.MimerStatementManager}. Its whole {@code CREATE
     * STATEMENT} text, header included, is set with {@link #setObjectDefinitionText};
     * {@link #scrollable}/{@link #forwardOnly} are unused until the object is actually loaded
     * back from the catalog.
     */
    public MimerStatement(@NotNull MimerSchema schema, @NotNull String name) {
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

    @Property(viewable = true, order = 2)
    public boolean isScrollable() {
        return scrollable;
    }

    @Property(viewable = true, order = 3)
    public boolean isForwardOnly() {
        return forwardOnly;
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

    /**
     * The whole {@code CREATE STATEMENT} statement: editable for the manager's drop-and-recreate
     * edit and required because a statement is made of this text (see {@code MimerModule}'s
     * identical getter for the full explanation). The Swing app does not offer that edit:
     * Object Explorer's Modify applies to procedures, functions, views, triggers and packages
     * only ({@code SourceScripts#appliesModify} in ui.swing).
     * {@code source} is cached on first read regardless of {@code persisted}, same reason as
     * {@code MimerModule}: {@code MimerStatementManager.addObjectModifyActions} reads this same
     * getter to build its {@code CREATE STATEMENT} action while the object is still {@code
     * persisted == true} (the DROP hasn't run yet), so a re-query here would silently return the
     * old, pre-edit body instead of the text just set.
     */
    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, required = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (source == null) {
            source = persisted ? buildFullSource(monitor) : "";
        }
        return source;
    }

    @Override
    public void setObjectDefinitionText(@NotNull String source) {
        this.source = source;
    }

    @NotNull
    private String buildFullSource(@NotNull DBRProgressMonitor monitor) throws DBException {
        String body = MimerUtils.readStatementDefinition(monitor, this, schema.getName(), name);
        return buildHeader() + "\n" + body;
    }

    /**
     * {@code CREATE [SCROLL|NO SCROLL] STATEMENT "schema"."name"} - the clause is only emitted
     * when {@link #scrollable}/{@link #forwardOnly} say so: {@code NO SCROLL} when not scrollable
     * at all, {@code SCROLL} when scrollable and not forward-only, omitted (both cursor modes
     * allowed) otherwise.
     */
    @NotNull
    private String buildHeader() {
        String clause;
        if (!scrollable) {
            clause = " NO SCROLL";
        } else if (!forwardOnly) {
            clause = " SCROLL";
        } else {
            clause = "";
        }
        return "CREATE" + clause + " STATEMENT \"" + schema.getName().replace("\"", "\"\"")
            + "\".\"" + name.replace("\"", "\"\"") + "\"";
    }

    /**
     * {@code COMMENT ON STATEMENT "schema"."name" IS '...'}. See {@link
     * com.seizia.chromite.ext.mimer.edit.MimerStatementManager} for the write side.
     */
    @Nullable
    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    public String getComment(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (comment == null && persisted) {
            comment = MimerUtils.readObjectComment(monitor, this, schema.getName(), null, name, "STATEMENT");
        }
        return comment;
    }

    public void setComment(@Nullable String comment) {
        this.comment = comment;
    }

    @NotNull
    @Association
    public Collection<MimerStatementPrivilege> getPrivileges(@NotNull DBRProgressMonitor monitor) throws DBException {
        return privilegeCache.getAllObjects(monitor, this);
    }

    @NotNull
    public DBSObjectCache<MimerStatement, MimerStatementPrivilege> getPrivilegeCache() {
        return privilegeCache;
    }

    @NotNull
    @Association
    public Collection<MimerObjectUses> getUses(@NotNull DBRProgressMonitor monitor) throws DBException {
        return usesCache.getAllObjects(monitor, this);
    }

    @NotNull
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) {
        privilegeCache.clearCache();
        usesCache.clearCache();
        source = null;
        comment = null;
        return this;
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
     * {@code EXECUTE} grants on this statement - see {@link MimerStatementPrivilege}.
     * <p>
     * {@code GRANTOR = '_SYSTEM'} rows (Mimer SQL's synthetic "the owner implicitly holds
     * EXECUTE" grant) are excluded - {@code EXT_OBJECT_PRIVILEGES} carries these for a
     * databank's owner too (see {@code MimerDatabankPrivilege.PrivilegeCache}); same
     * convention applied here on the assumption it's a general Mimer SQL behaviour, not
     * databank-specific.
     */
    static class PrivilegeCache extends JDBCObjectCache<MimerStatement, MimerStatementPrivilege> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(
            @NotNull JDBCSession session,
            @NotNull MimerStatement statement
        ) throws SQLException {
            JDBCPreparedStatement stmt = session.prepareStatement(
                "SELECT GRANTEE, GRANTOR, IS_GRANTABLE\n" +
                "FROM INFORMATION_SCHEMA.EXT_OBJECT_PRIVILEGES\n" +
                "WHERE OBJECT_TYPE = 'STATEMENT' AND OBJECT_SCHEMA = ? AND OBJECT_NAME = ? AND PRIVILEGE_TYPE = 'EXECUTE'\n" +
                "  AND GRANTOR <> '_SYSTEM'\n" +
                "ORDER BY GRANTEE");
            stmt.setString(1, statement.getSchema().getName());
            stmt.setString(2, statement.getName());
            return stmt;
        }

        @NotNull
        @Override
        protected MimerStatementPrivilege fetchObject(
            @NotNull JDBCSession session,
            @NotNull MimerStatement statement,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            return new MimerStatementPrivilege(statement, resultSet);
        }
    }

    static class UsesCache extends JDBCObjectCache<MimerStatement, MimerObjectUses> {
        @NotNull
        @Override
        protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull MimerStatement owner) throws SQLException {
            return MimerObjectUses.prepareUsesStatement(session, owner.getSchema().getName(), owner.getName(), "STATEMENT");
        }

        @NotNull
        @Override
        protected MimerObjectUses fetchObject(
            @NotNull JDBCSession session,
            @NotNull MimerStatement owner,
            @NotNull JDBCResultSet resultSet
        ) throws SQLException, DBException {
            return new MimerObjectUses(owner, resultSet);
        }
    }
}
