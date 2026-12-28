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
package com.seizia.chromite.ext.generic.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/**
 * Primary and unique key cache
 *
 * 설계: 열 하나라도 찾지 못한 키는 열이 없는 키로 둔다. 찾은 열만 든 키는 행 하나를 가리키지 못해, 그 키로 고치거나 지우면 다른 행까지 바뀐다.
 * 열이 없는 키는 행을 가리키는 데 쓰이지 않고({@code DBUtils.isIdentifierConstraint}) 선언을 쓰려 하면 오류로 멈춘다
 * ({@code SQLConstraintManager.appendConstraintDefinition}). 키를 목록에서 빼지 않는 것은 사용자가 있는 키를 보고 까닭을 알게 하기 위해서다.
 * CHECK 제약은 열 없이 오는 것이 있어 그대로 둔다.
 * 이름이 따옴표째 {@code "v"}인 열은, 방언이 그 이름을 이미 따옴표로 싼 것으로 보면 SQL에 열 {@code v}로 쓰인다. 열 {@code v}도 있으면 그 키로
 * 만든 조건이 다른 행을 찾으므로 읽지 못한 열과 같게 다룬다.
 *
 * 변경 이력:
 * - 2026-12-28 찾은 열만으로 키를 만들지 않음. 다른 행까지 말없이 바뀌었다 (작업 964, docs/chromite/generic-keys.md)
 * - 2026-12-29 모델에 없는 열을 쓰는 키를 테이블에 적음 (작업 1083, docs/chromite/unread-table-parts.md)
 */
public class ConstraintKeysCache
    extends JDBCCompositeCache<GenericStructContainer, GenericTableBase, GenericUniqueKey, GenericTableConstraintColumn> {

    private final GenericMetaObject pkObject;

    ConstraintKeysCache(TableCache tableCache) {
        super(
            tableCache,
            GenericTableBase.class,
            GenericUtils.getColumn(tableCache.getDataSource(), GenericConstants.OBJECT_PRIMARY_KEY, JDBCConstants.TABLE_NAME),
            GenericUtils.getColumn(tableCache.getDataSource(), GenericConstants.OBJECT_PRIMARY_KEY, JDBCConstants.PK_NAME)
        );
        pkObject = tableCache.getDataSource().getMetaObject(GenericConstants.OBJECT_PRIMARY_KEY);
    }

    @NotNull
    @Override
    protected JDBCStatement prepareObjectsStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forParent
    ) throws SQLException {
        try {
            return owner.getDataSource().getMetaModel().prepareUniqueConstraintsLoadStatement(
                session,
                owner,
                forParent
            );
        } catch (SQLException e) {
            throw e;
        } catch (Exception e) {
            if (forParent == null) {
                throw new SQLException("Global primary keys read not supported", e);
            } else {
                throw new SQLException(e);
            }
        }
    }

    protected String getDefaultObjectName(JDBCResultSet dbResult, String parentName) {
        int keySeq = GenericUtils.safeGetInt(pkObject, dbResult, JDBCConstants.KEY_SEQ);
        return parentName.toUpperCase(Locale.ENGLISH) + "_PK";
    }

    @Nullable
    @Override
    protected GenericUniqueKey fetchObject(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @NotNull GenericTableBase parent,
        @NotNull String pkName,
        @NotNull JDBCResultSet dbResult
    ) throws SQLException, DBException {
        return owner.getDataSource().getMetaModel().createConstraintImpl(
            parent,
            pkName,
            owner.getDataSource().getMetaModel().getUniqueConstraintType(dbResult),
            dbResult,
            true
        );
    }

    @Nullable
    @Override
    protected GenericTableConstraintColumn[] fetchObjectRow(
        @NotNull JDBCSession session,
        @NotNull GenericTableBase parent,
        @NotNull GenericUniqueKey object,
        @NotNull JDBCResultSet dbResult
    ) throws SQLException, DBException {
        GenericTableConstraintColumn[] columns = parent.getDataSource().getMetaModel()
            .createConstraintColumnsImpl(session, parent, object, pkObject, dbResult);
        if ((columns == null || columns.length == 0) && object.getConstraintType().isUnique()) {
            // A column that was not found: cacheChildren must know of it
            noteMissingColumn(object, parent, GenericUtils.safeGetString(pkObject, dbResult, JDBCConstants.COLUMN_NAME));
            return new GenericTableConstraintColumn[] { new GenericTableConstraintColumn(object, null, 0) };
        }
        return columns;
    }

    @Override
    protected void cacheChildren(@NotNull DBRProgressMonitor monitor, @NotNull GenericUniqueKey primaryKey, @NotNull List<GenericTableConstraintColumn> rows) {
        if (primaryKey.getConstraintType().isUnique()) {
            for (GenericTableConstraintColumn row : rows) {
                if (row.getAttribute() == null || isWrittenAsOtherColumn(monitor, row.getAttribute())) {
                    log.warn("Can't read all columns of key '" + primaryKey.getName() + "' in table '"
                        + primaryKey.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + "'. The key is not used to identify rows.");
                    primaryKey.setAttributeReferences(List.of());
                    return;
                }
            }
        }
        primaryKey.setAttributeReferences(rows);
    }

    /**
     * Whether SQL would name another column of the table: the dialect writes a name in quotes as it is, so the column
     * {@code "v"} becomes {@code v}.
     */
    private static boolean isWrittenAsOtherColumn(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableColumn column) {
        SQLDialect dialect = column.getDataSource().getSQLDialect();
        String name = column.getName();
        if (dialect.isObjectNamePlain() || !dialect.isQuotedIdentifier(name)) {
            return false;
        }
        try {
            GenericTableColumn other = column.getTable().getAttribute(monitor, dialect.getUnquotedIdentifier(name));
            return other != null && other != column;
        } catch (DBException e) {
            log.debug("Error reading table columns", e);
            return true;
        }
    }

}
