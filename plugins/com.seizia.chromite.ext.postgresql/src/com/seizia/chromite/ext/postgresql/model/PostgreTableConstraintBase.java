/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCTableConstraint;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSDescriptionStatement;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * PostgreTableConstraintBase
 *
 * 설계: 정의({@code CONSTRAINT 이름}과 {@code pg_get_constraintdef})는 처음 읽은 것을 다음 읽기에 쓰지만, 제약 이름과 그것이 가리키는
 * 이름을 담는다. 그래서 DDL 생성기가 새로 읽기를 청하면({@link DBPScriptObject#OPTION_REFRESH}, 뷰와 같다) 서버에서 다시 읽어 DDL 탭과
 * 테이블 DDL이 서버의 지금 이름을 쓴다. 정의는 제약의 OID로 읽으므로, 다른 연결이 제약을 지우거나 다시 만들어 서버에 그 OID가 없으면
 * 새로 고칠 때까지 읽기가 {@link PostgreUtils#makeDefinitionNotFoundError} 오류다. 테이블 DDL은 그때 모델이 만든 선언을 쓴다
 * ({@code PostgreConstraintManager.getNestedDeclaration}).
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 제약 조건 관리자가 지운 키의 인덱스를 찾도록 인덱스 OID({@link #getIndexId})를 내보냄(앱 변경 382)
 * - 2026-12-19 Chromite: 새로 읽기를 청하면 정의를 다시 읽음. 처음 읽은 것을 계속 써서 제약 이름을 바꾼 뒤 DDL 탭과 테이블 DDL이 옛 이름을
 *   보였다 (결함 473, docs/chromite/postgresql-ddl-after-rename.md)
 * - 2026-12-19 Chromite: OID로 정의를 찾지 못하면 오류. 서버가 준 NULL이 글 "null"이 되어 DDL 탭과 테이블 DDL에 {@code CONSTRAINT 이름 null}이
 *   나왔다 (결함 503, docs/chromite/postgresql-ddl-after-rename.md)
 * - 2026-12-27 Chromite: 여러 행에 맞을 수 있는지는 키의 인덱스가 답함({@link #canMatchSeveralRows}). 유효하지 않은 것은 인덱스에만 적혀 있다
 *   (작업 828, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-28 Chromite: 키를 지키지 않는 DB의 드라이버(Redshift, Yellowbrick)면 인덱스를 보지 않고 그렇다고 답함 (작업 849, 같은 문서)
 * - 2027-01-02 Chromite: 다시 만든 것에 설명을 쓰는 문장을 내놓음({@link #getDescriptionStatement}). 스키마 비교가 씀 (작업 1484,
 *   docs/chromite/schema-compare.md "다시 만드는 개체의 설명")
 */
public abstract class PostgreTableConstraintBase<COLUMN extends PostgreTableConstraintColumn> extends JDBCTableConstraint<PostgreTableBase, COLUMN>
        implements PostgreObject, PostgreScriptObject, DBPInheritedObject, DBPNamedObject2, DBSDescriptionStatement {
    private static final Log log = Log.getLog(PostgreTableConstraintBase.class);

    private long oid;
    private String constrDDL;
    private long indexId;
    private boolean isLocal;
    private boolean deferrable;
    private boolean deferred;

    public PostgreTableConstraintBase(PostgreTableBase table, String name, DBSEntityConstraintType constraintType, JDBCResultSet resultSet) throws DBException {
        super(table, name, null, constraintType, true);

        this.oid = JDBCUtils.safeGetLong(resultSet, "oid");
        this.indexId = JDBCUtils.safeGetLong(resultSet, "conindid");
        this.isLocal =
            !getDataSource().getServerType().supportsInheritance() ||
            this instanceof PostgreTableInheritance ||
            JDBCUtils.safeGetBoolean(resultSet, "conislocal", true);
        this.deferrable = JDBCUtils.safeGetBoolean(resultSet, "condeferrable");
        this.deferred = JDBCUtils.safeGetBoolean(resultSet, "condeferred");

        this.description = JDBCUtils.safeGetString(resultSet, "description");
    }

    public PostgreTableConstraintBase(PostgreTableBase table, String constraintName, DBSEntityConstraintType constraintType) {
        super(table, constraintName, null, constraintType, false);
        // conislocal is true by default for constraints which have such a parameter in metadata
        this.isLocal = getDataSource().getServerType().supportsInheritance() || this instanceof PostgreTableInheritance;
    }

    public PostgreTableConstraintBase(DBRProgressMonitor monitor, PostgreTableReal owner, PostgreTableConstraintBase srcConstr) throws DBException {
        super(owner, srcConstr, false);
        // Make constraint name unique
        int postfix = 1;
        while (owner.getSchema().getConstraintCache().getObject(monitor, owner.getSchema(), getName()) != null) {
            setName(srcConstr.getName() + "_" + postfix);
            postfix++;
        }
        this.isLocal = srcConstr.isLocal;
        this.deferrable = srcConstr.deferrable;
        this.deferred = srcConstr.deferred;

        this.description = srcConstr.description;
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context)
    {
        return DBUtils.getFullQualifiedName(getDataSource(),
            getTable().getContainer(),
            getTable(),
            this);
    }

    @NotNull
    @Override
    public PostgreDataSource getDataSource()
    {
        return getTable().getDataSource();
    }

    @NotNull
    @Override
    public PostgreDatabase getDatabase() {
        return getParentObject().getDatabase();
    }

    @Property(viewable = false, order = 10)
    @Override
    public long getObjectId() {
        return oid;
    }

    @Property(viewable = false, order = 11)
    public boolean isDeferrable() {
        return deferrable;
    }

    public void setDeferrable(boolean deferrable) {
        this.deferrable = deferrable;
    }

    @Property(viewable = false, order = 12)
    public boolean isDeferred() {
        return deferred;
    }

    public void setDeferred(boolean deferred) {
        this.deferred = deferred;
    }

    @Property(viewable = true, editable = true, updatable = true, length = PropertyLength.MULTILINE, order = 100)
    @Nullable
    @Override
    public String getDescription()
    {
        return super.getDescription();
    }

    @NotNull
    @Override
    public String getDescriptionStatement(@NotNull String name, @NotNull String description) {
        return "COMMENT ON CONSTRAINT " + getDataSource().getSQLDialect().getQuotedObjectName(name) + " ON " +
            getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " IS " + SQLUtils.quoteString(this, description);
    }

    /**
     * The OID of the constraint's index ({@code pg_constraint.conindid}), 0 if it has none. For a foreign key it is the
     * referenced key's index, not an index of this table.
     */
    public long getIndexId() {
        return indexId;
    }

    //@Property(viewable = true, order = 12)
    public PostgreIndex getIndex(DBRProgressMonitor monitor) throws DBException {
        return indexId == 0 ? null : getTable().getSchema().getIndex(monitor, indexId);
    }

    /**
     * No key of a driver that says so holds (Redshift, Yellowbrick). Otherwise the index knows. The indexes of the table, not
     * of the schema ({@link #getIndex}): those are read when the row key is chosen.
     */
    @Override
    public boolean canMatchSeveralRows(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (super.canMatchSeveralRows(monitor)) {
            return true;
        }
        for (DBSTableIndex index : CommonUtils.safeCollection(getTable().getIndexes(monitor))) {
            if (index instanceof PostgreIndex keyIndex && keyIndex.getObjectId() == indexId) {
                return keyIndex.canMatchSeveralRows(monitor);
            }
        }
        return false;
    }

    @Override
    public boolean isInherited() {
        return !isLocal;
    }

    abstract void cacheAttributes(DBRProgressMonitor monitor, List<? extends PostgreTableConstraintColumn> children, boolean secondPass);

    @NotNull
    @Override
    @Property(hidden = true, editable = true, updatable = true, order = -1)
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException
    {
        // A refresh (the DDL generator asks for one) reads the server's current definition: a rename since the last read
        // changed the names in it
        if (isPersisted() && (constrDDL == null || CommonUtils.getOption(options, DBPScriptObject.OPTION_REFRESH))) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read constraint definition")) {
                constrDDL = null;
                String definition = JDBCUtils.queryString(session, "SELECT pg_catalog.pg_get_constraintdef(?)", getObjectId());
                // NULL: the constraint was dropped, or dropped and created again under a new OID, since it was read
                if (definition == null) {
                    throw PostgreUtils.makeDefinitionNotFoundError(this);
                }
                constrDDL = "CONSTRAINT " + DBUtils.getQuotedIdentifier(this) + " " + definition;
            } catch (SQLException e) {
                throw new DBDatabaseException(e, getDataSource());
            }
        }
        if (CommonUtils.getOption(options, DBPScriptObject.OPTION_EMBEDDED_SOURCE)) {
            return constrDDL;
        } else {
            return "ALTER TABLE " + getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " ADD " + constrDDL;
        }
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {
        throw new DBException("Constraints DDL is read-only");
    }
}
