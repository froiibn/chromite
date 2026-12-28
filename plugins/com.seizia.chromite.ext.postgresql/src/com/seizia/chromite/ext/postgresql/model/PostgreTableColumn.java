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
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.data.type.PostgreGeometryTypeHandler;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.gis.GisAttribute;
import com.seizia.chromite.model.impl.jdbc.struct.JDBCColumnKeyType;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSAttributeCollation;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBStructUtils;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PostgreTableColumn
 *
 * 변경 이력:
 * - 2026-12-26 {@link #isInUniqueKey}가 기본 키의 열을 객체가 아니라 열 번호로, 테이블을 OID로 찾음. 새로 고침은 열을 새 객체로 읽어서, 전에 받은
 *   열을 든 탐색기 노드(상위 테이블의 Child tables 아래)가 열쇠 아이콘을 잃었다 (작업 752, docs/chromite/postgresql-references-after-refresh.md)
 * - 2026-12-26 {@link #isInUniqueKey}가 테이블의 제약 조건을 아직 읽지 않았으면 열 목록과 함께 읽은 기본 키의 열 번호를 봄
 *   ({@link PostgreTable#readAttributeKeys}, 작업 755, docs/chromite/column-key-icons.md)
 * - 2026-12-28 정렬 규칙을 이름으로 주고받음({@link DBSAttributeCollation}): 스키마 비교와 데이터 전송이 새 열에서 말없이 빼서 정렬과 비교가
 *   달라졌다 (작업 884, docs/chromite/schema-compare.md "PostgreSQL과 SQLite의 열 정렬 규칙")
 * - 2026-12-29 {@link #getDomainBaseColumn}: 도메인 열이 다른 종류의 DB에서 바탕 형식의 열처럼 만들어짐 (작업 903,
 *   docs/chromite/swing-data-transfer.md "도메인과 uuid")
 */
public class PostgreTableColumn extends PostgreAttribute<PostgreTableBase>
    implements PostgrePrivilegeOwner, PostgreScriptObject, GisAttribute, JDBCColumnKeyType, DBSAttributeCollation {
    private static final Log log = Log.getLog(PostgreTableColumn.class);

    public PostgreTableColumn(DBRProgressMonitor monitor, PostgreTableBase table, PostgreTableColumn source) throws DBException {
        super(monitor, table, source);
    }

    public PostgreTableColumn(PostgreTableBase table) {
        super(table);
    }

    public PostgreTableColumn(DBRProgressMonitor monitor, PostgreTableBase table, JDBCResultSet dbResult) throws DBException {
        super(monitor, table, dbResult);
    }

    @Override
    protected boolean supportsDependencies() {
        return true;
    }

    @NotNull
    @Override
    public PostgreSchema getSchema() {
        return getTable().getSchema();
    }

    @Override
    public PostgreRole getOwner(DBRProgressMonitor monitor) throws DBException {
        return getTable().getOwner(monitor);
    }

    @Override
    public Collection<PostgrePrivilege> getPrivileges(@NotNull DBRProgressMonitor monitor, boolean includeNestedObjects) throws DBException {
        return PostgreUtils.extractPermissionsFromACL(monitor, this, getAcl(), false);
    }

    @Override
    public String generateChangeOwnerQuery(@NotNull String owner, @NotNull Map<String, Object> options) {
        return null;
    }

    @Override
    public int getAttributeGeometrySRID(DBRProgressMonitor monitor) {
        return PostgreGeometryTypeHandler.getGeometrySRID(getTypeMod());
    }

    @Nullable
    @Override
    public String getAttributeGeometryType(DBRProgressMonitor monitor) {
        return PostgreGeometryTypeHandler.getGeometryType(getTypeMod());
    }

    @Nullable
    @Override
    public DBSEntityAttribute getDomainBaseColumn() {
        PostgreDataType domain = PostgreUtils.getDomainOverBaseType(this);
        PostgreDataType baseType = PostgreUtils.getDomainBaseType(this);
        if (domain == null || baseType == null) {
            return null;
        }
        try {
            PostgreTableColumn column = new PostgreTableColumn(new VoidProgressMonitor(), getTable(), this);
            // PostgreSQL keeps the length with the domain: the column has none
            column.setDomainBaseType(baseType, domain.getTypeMod());
            return column;
        } catch (DBException e) {
            log.debug("Can't read the base type of column " + getName(), e);
            return null;
        }
    }

    @Nullable
    @Override
    public String getCollationName() {
        try {
            PostgreCollation collation = getCollation(new VoidProgressMonitor());
            return collation == null ? null : collation.getName();
        } catch (DBException e) {
            log.debug("Can't read the collation of column " + getName(), e);
            return null;
        }
    }

    /**
     * Takes the default collation of the database when it lacks the given one.
     */
    @Override
    public void setCollationName(@Nullable String collationName) {
        PostgreCollation collation = null;
        if (!CommonUtils.isEmpty(collationName)) {
            try {
                VoidProgressMonitor monitor = new VoidProgressMonitor();
                collation = getDatabase().getCollation(monitor, collationName, getSchema());
                if (collation == null) {
                    collation = getDatabase().getCollation(monitor, PostgreConstants.COLLATION_DEFAULT, null);
                }
            } catch (DBException e) {
                log.debug("Can't find collation " + collationName, e);
            }
        }
        setCollation(collation);
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        return DBStructUtils.generateObjectDDL(monitor, this, options, false);
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {

    }

    @Nullable
    @Override
    protected JDBCColumnKeyType getKeyType() {
        return this;
    }

    @Override
    public boolean isInUniqueKey() {
        final PostgreTableBase table = getTable();
        final PostgreSchema schema = table.getSchema();
        List<PostgreTableConstraintBase<?>> cCache = schema.getConstraintCache().getCachedObjects(table);
        Set<Integer> keyColumns = getPrimaryKeyColumns(table);
        if (cCache == null && keyColumns == null) {
            // After a refresh of the schema the keys belong to the new object of this table
            final PostgreTableBase current = schema.getTableCache().getCachedObject(table.getName());
            if (current != null && table.isSameTable(current)) {
                cCache = schema.getConstraintCache().getCachedObjects(current);
                keyColumns = getPrimaryKeyColumns(current);
            }
        }
        if (cCache == null) {
            return keyColumns != null && isPersisted() && keyColumns.contains(getOrdinalPosition());
        }
        if (!CommonUtils.isEmpty(cCache)) {
            for (PostgreTableConstraintBase<?> key : cCache) {
                if (key instanceof PostgreTableConstraint && key.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
                    List<PostgreTableConstraintColumn> cColumns = ((PostgreTableConstraint) key).getColumns();
                    if (!CommonUtils.isEmpty(cColumns)) {
                        for (PostgreTableConstraintColumn cCol : cColumns) {
                            if (isSameColumn(cCol.getAttribute())) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    @Nullable
    private static Set<Integer> getPrimaryKeyColumns(@NotNull PostgreTableBase table) {
        return table instanceof PostgreTable realTable ? realTable.getPrimaryKeyColumns() : null;
    }

    /**
     * Another column object of the same table may be the same column on the server: a refresh reads the columns into new objects.
     * A column not saved yet has no number of the server.
     */
    private boolean isSameColumn(@Nullable PostgreAttribute<?> column) {
        return column == this
            || (column != null && isPersisted() && column.isPersisted() && column.getOrdinalPosition() == getOrdinalPosition());
    }

    @Override
    public boolean isInReferenceKey() {
        return false;
    }

}
