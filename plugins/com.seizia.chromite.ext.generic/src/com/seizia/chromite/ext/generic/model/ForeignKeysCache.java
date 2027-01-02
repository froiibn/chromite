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
package com.seizia.chromite.ext.generic.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.generic.GenericConstants;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModelForeignKeyFetcher;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.cache.JDBCCompositeCache;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.DBSPartiallyRead;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyDeferability;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import org.jkiss.utils.CommonUtils;

import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.*;

/**
 * Foreign key cache
 *
 * 설계: 외래 키가 가리키는 열은 드라이버가 준 PKCOLUMN_NAME이고, 가리키는 키는 PK_NAME으로 찾거나 그 열이 든 유일 키에서 찾는다. 그렇게 찾은
 * 키의 열이 외래 키의 열과 다를 수 있어(드라이버가 언제나 기본 키의 이름을 줌, 같은 열이 든 키가 여럿) 행을 다 읽은 뒤 열이 똑같은 키로 바꾼다.
 * 그런 키가 테이블에 없으면 외래 키마다 가리킬 키를 하나 만든다. 이 키는 외래 키만 알고 테이블의 제약 목록에는 넣지 않는다: 유일하다는 보장이
 * 없어, 목록에 있으면 이 키로 행을 고칠 때 다른 행까지 바뀌고 DDL에 없는 기본 키가 나온다.
 *
 * 변경 이력:
 * - 2026-12-26 UNIQUE 키나 유일 인덱스를 가리키는 외래 키의 열을 잃지 않음. 이름으로 찾은 키에 없는 열은 버려져 열이 없는 외래 키가 되었다
 *   (작업 744, docs/chromite/sqlite-metadata.md)
 * - 2026-12-28 만든 키를 테이블에 넣지 않고, 외래 키마다 따로 모든 열로 만듦. 외래 키를 읽고 나면 키가 없는 테이블을 고칠 수 있었고 같은 값의 다른
 *   행까지 바뀌었다 (작업 973, docs/chromite/generic-keys.md)
 * - 2026-12-29 참조하는 테이블이나 열을 찾지 못한 외래 키를 테이블에 적음 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2027-01-02 참조하는 테이블의 열을 서버가 읽지 못하는(깨진 뷰) 외래 키도 적음. 그 오류가 테이블의 외래 키 목록을 끝냈고, SQLite에서는 파일의 모든
 *   테이블의 참조 목록도 끝냈다 (작업 1391, 같은 문서)
 */
public class ForeignKeysCache
    extends JDBCCompositeCache<GenericStructContainer, GenericTableBase, GenericTableForeignKey, GenericTableForeignKeyColumnTable> {

    private final GenericMetaObject foreignKeyObject;
    private int fkIndex;

    ForeignKeysCache(TableCache tableCache) {
        super(
            tableCache,
            GenericTableBase.class,
            GenericUtils.getColumn(tableCache.getDataSource(), GenericConstants.OBJECT_FOREIGN_KEY, JDBCConstants.FKTABLE_NAME),
            GenericUtils.getColumn(tableCache.getDataSource(), GenericConstants.OBJECT_FOREIGN_KEY, JDBCConstants.FK_NAME)
        );
        foreignKeyObject = tableCache.getDataSource().getMetaObject(GenericConstants.OBJECT_FOREIGN_KEY);
        fkIndex = 1;
    }

    @NotNull
    @Override
    protected JDBCStatement prepareObjectsStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, @Nullable
    GenericTableBase forParent) throws SQLException {
        return owner.getDataSource().getMetaModel().prepareForeignKeysLoadStatement(session, owner, forParent);
    }

    @Nullable
    @Override
    protected GenericTableForeignKey fetchObject(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @NotNull GenericTableBase parent,
        @NotNull String fkName,
        @NotNull JDBCResultSet dbResult
    ) throws SQLException, DBException {
        DBSCatalog parentCatalog = DBUtils.getParentOfType(DBSCatalog.class, owner);
        String pkTableCatalog = GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.PKTABLE_CAT);
        if (CommonUtils.isEmpty(pkTableCatalog) && parentCatalog != null) {
            pkTableCatalog = parentCatalog.getName();
        }
        String pkTableSchema = GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.PKTABLE_SCHEM);
        boolean trimNames = owner.getDataSource().getMetaModel().isTrimObjectNames();
        String pkTableName = trimNames ?
            GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.PKTABLE_NAME)
            : GenericUtils.safeGetString(foreignKeyObject, dbResult, JDBCConstants.PKTABLE_NAME);
        String fkTableCatalog = GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.FKTABLE_CAT);
        if (CommonUtils.isEmpty(fkTableCatalog) && parentCatalog != null) {
            fkTableCatalog = parentCatalog.getName();
        }
        String fkTableSchema = GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.FKTABLE_SCHEM);

        int keySeq = GenericUtils.safeGetInt(foreignKeyObject, dbResult, JDBCConstants.KEY_SEQ);
        String pkName = trimNames ?
            GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.PK_NAME)
            : GenericUtils.safeGetString(foreignKeyObject, dbResult, JDBCConstants.PK_NAME);

        DBSForeignKeyModifyRule deleteRule;
        DBSForeignKeyModifyRule updateRule;
        DBSForeignKeyDeferability deferability;

        GenericMetaModel metaModel = owner.getDataSource().getMetaModel();

        if (metaModel instanceof GenericMetaModelForeignKeyFetcher foreignKeyFetcher) {
            deleteRule = foreignKeyFetcher.fetchDeleteRule(foreignKeyObject, dbResult);
            updateRule = foreignKeyFetcher.fetchUpdateRule(foreignKeyObject, dbResult);
            deferability = foreignKeyFetcher.fetchDeferability(foreignKeyObject, dbResult);
        } else {
            int updateRuleNum = GenericUtils.safeGetInt(foreignKeyObject, dbResult, JDBCConstants.UPDATE_RULE);
            int deleteRuleNum = GenericUtils.safeGetInt(foreignKeyObject, dbResult, JDBCConstants.DELETE_RULE);
            int deferabilityNum = GenericUtils.safeGetInt(foreignKeyObject, dbResult, JDBCConstants.DEFERRABILITY);

            deleteRule = JDBCUtils.getCascadeFromNum(deleteRuleNum);
            updateRule = JDBCUtils.getCascadeFromNum(updateRuleNum);
            deferability = switch (deferabilityNum) {
                case DatabaseMetaData.importedKeyInitiallyDeferred -> DBSForeignKeyDeferability.INITIALLY_DEFERRED;
                case DatabaseMetaData.importedKeyInitiallyImmediate -> DBSForeignKeyDeferability.INITIALLY_IMMEDIATE;
                case DatabaseMetaData.importedKeyNotDeferrable -> DBSForeignKeyDeferability.NOT_DEFERRABLE;
                default -> DBSForeignKeyDeferability.UNKNOWN;
            };
        }

        if (CommonUtils.isEmpty(pkTableName)) {
            log.debug("Null PK table name");
            noteUnread(parent, DBSPartiallyRead.Part.FOREIGN_KEY, fkName, "the driver gives no referenced table");
            return null;
        }
        String pkTableFullName = DBUtils.getSimpleQualifiedName(pkTableCatalog, pkTableSchema, pkTableName);
        GenericTableBase pkTable = parent.getDataSource()
            .findTable(session.getProgressMonitor(), pkTableCatalog, pkTableSchema, pkTableName);
        if (pkTable == null) {
            // Try to use FK catalog/schema
            pkTable = parent.getDataSource().findTable(session.getProgressMonitor(), fkTableCatalog, fkTableSchema, pkTableName);
            if (pkTable == null) {
                log.warn("Can't find PK table " + pkTableName);
                noteUnread(parent, DBSPartiallyRead.Part.FOREIGN_KEY, fkName, "the referenced table " + pkTableFullName + " was not found");
                return null;
            } else {
                log.debug("PK table " + pkTableFullName + " was taken from FK container.");
            }
        }

        try {
            return createForeignKey(session, owner, parent, pkTable, fkName, pkName, keySeq, deleteRule, updateRule, deferability, dbResult);
        } catch (DBException e) {
            checkTableRefused(session.getProgressMonitor(), pkTable, e);
            log.warn("Can't read PK table " + pkTableFullName, e);
            noteUnread(
                parent,
                DBSPartiallyRead.Part.FOREIGN_KEY,
                fkName,
                "the referenced table " + pkTableFullName + " can't be read: " + e.getMessage());
            return null;
        }
    }

    /**
     * Throws the error again unless it comes from the referenced table itself: the server answers, but refuses to read the
     * table's columns, as those of a view whose table is gone.
     */
    private static void checkTableRefused(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTableBase table,
        @NotNull DBException error
    ) throws DBException {
        try {
            table.getAttributes(monitor);
        } catch (DBException e) {
            GenericDataSource dataSource = table.getDataSource();
            if (!monitor.isCanceled() && !DBExecUtils.isAnswerLost(dataSource, e) && !DBExecUtils.isExecutionCanceled(dataSource, e)
                && DBExecUtils.discoverErrorType(dataSource, e) != DBPErrorAssistant.ErrorType.TRANSACTION_ABORTED) {
                return;
            }
        }
        throw error;
    }

    @Nullable
    private GenericTableForeignKey createForeignKey(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @NotNull GenericTableBase parent,
        @NotNull GenericTableBase pkTable,
        @Nullable String fkName,
        @Nullable String pkName,
        int keySeq,
        @NotNull DBSForeignKeyModifyRule deleteRule,
        @NotNull DBSForeignKeyModifyRule updateRule,
        @NotNull DBSForeignKeyDeferability deferability,
        @NotNull JDBCResultSet dbResult
    ) throws DBException {
        boolean trimNames = owner.getDataSource().getMetaModel().isTrimObjectNames();
        DBSEntityReferrer pk = null;
        if (!CommonUtils.isEmpty(pkName)) {
            pk = DBUtils.findObject(pkTable.getConstraints(session.getProgressMonitor()), pkName);
            if (pk == null) {
                log.debug("Unique key '" + pkName + "' not found in table " + pkTable.getFullyQualifiedName(DBPEvaluationContext.DDL)
                    + " for foreign key " + fkName + " in table " + parent.getName());
            }
        }
        if (pk == null) {
            String pkColumnName = trimNames ?
                GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.PKCOLUMN_NAME)
                : GenericUtils.safeGetString(foreignKeyObject, dbResult, JDBCConstants.PKCOLUMN_NAME);
            GenericTableColumn pkColumn = pkTable.getAttribute(session.getProgressMonitor(), pkColumnName);
            if (pkColumn == null && pkTable.readNewColumns(session)) {
                pkColumn = pkTable.getAttribute(session.getProgressMonitor(), pkColumnName);
            }
            if (pkColumn == null) {
                log.warn("Can't find PK table " + pkTable.getFullyQualifiedName(DBPEvaluationContext.DDL) + " column " + pkColumnName);
                pkTable.addMissingColumn(CommonUtils.notEmpty(pkColumnName));
                noteUnread(parent, DBSPartiallyRead.Part.FOREIGN_KEY, fkName, "the referenced column " + pkColumnName + " was not found");
                return null;
            }

            Collection<GenericUniqueKey> uniqueKeys = pkTable.getConstraints(session.getProgressMonitor());
            if (uniqueKeys != null) {
                for (GenericUniqueKey pkConstraint : uniqueKeys) {
                    if (pkConstraint.getConstraintType().isUnique()
                        && DBUtils.getConstraintAttribute(session.getProgressMonitor(), pkConstraint, pkColumn) != null) {
                        pk = pkConstraint;
                        break;
                    }
                }
            }
            if (pk == null) {
                // No PK. Let's try unique indexes
                Collection<? extends GenericTableIndex> indexes = pkTable.getIndexes(session.getProgressMonitor());
                if (indexes != null) {
                    for (GenericTableIndex index : indexes) {
                        if (index.isUnique() && DBUtils.getConstraintAttribute(session.getProgressMonitor(), index, pkColumn) != null) {
                            pk = index;
                            break;
                        }
                    }
                }
            }
            if (pk == null) {
                log.warn("Can't find unique key for table " + pkTable.getFullyQualifiedName(DBPEvaluationContext.DDL) + " column "
                    + pkColumn.getName() + ". Making fake one.");
                // The foreign key needs a key to point at: one of its own, which the table does not get (it has no such key).
                // Its other columns are added in setReferencedKey
                if (pkName == null) {
                    pkName = "primary_key";
                }
                GenericUniqueKey fakePk = pkTable.getDataSource().getMetaModel()
                    .createConstraintImpl(pkTable, pkName, DBSEntityConstraintType.PRIMARY_KEY, dbResult, true);
                fakePk.addColumn(new GenericTableConstraintColumn(fakePk, pkColumn, keySeq));
                pk = fakePk;
            }
        }
        if (CommonUtils.isEmpty(fkName)) {
            // [JDBC] Some drivers return empty foreign key names
            fkName = parent.getName().toUpperCase() + "_FK_" + pkTable.getName().toUpperCase(Locale.ENGLISH);
        }
        return owner.getDataSource().getMetaModel()
            .createTableForeignKeyImpl(parent, fkName, null, pk, deleteRule, updateRule, deferability, true);
    }

    @Nullable
    @Override
    protected GenericTableForeignKeyColumnTable[] fetchObjectRow(
        @NotNull JDBCSession session,
        @NotNull GenericTableBase parent, @NotNull GenericTableForeignKey foreignKey, @NotNull JDBCResultSet dbResult
    ) throws SQLException, DBException {
        boolean trimNames = parent.getDataSource().getMetaModel().isTrimObjectNames();
        String pkColumnName = trimNames ?
            GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.PKCOLUMN_NAME)
            : GenericUtils.safeGetString(foreignKeyObject, dbResult, JDBCConstants.PKCOLUMN_NAME);
        DBSEntityReferrer referencedConstraint = foreignKey.getReferencedConstraint();
        if (referencedConstraint == null) {
            log.warn("Null reference constraint in FK '" + foreignKey.getFullyQualifiedName(DBPEvaluationContext.DDL) + "'");
            return null;
        }
        DBSEntityAttributeRef pkColumnRef = DBUtils.getConstraintAttribute(
            session.getProgressMonitor(),
            referencedConstraint,
            pkColumnName
        );
        GenericTableColumn pkColumn = null;
        if (pkColumnRef != null) {
            pkColumn = (GenericTableColumn) pkColumnRef.getAttribute();
        } else if (pkColumnName != null && referencedConstraint.getParentObject() instanceof GenericTableBase pkTable) {
            // Another key than the foreign key's: cacheChildren looks for the right one
            pkColumn = pkTable.getAttribute(session.getProgressMonitor(), pkColumnName);
        }
        if (pkColumn == null) {
            log.warn("Can't find PK table " + DBUtils.getObjectFullName(referencedConstraint.getParentObject(), DBPEvaluationContext.DML)
                + " column " + pkColumnName);
            if (referencedConstraint.getParentObject() instanceof GenericTableBase pkTable) {
                noteMissingColumn(foreignKey, pkTable, pkColumnName);
            }
            return null;
        }
        int keySeq = GenericUtils.safeGetInt(foreignKeyObject, dbResult, JDBCConstants.KEY_SEQ);

        String fkColumnName = trimNames ?
            GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.FKCOLUMN_NAME)
            : GenericUtils.safeGetString(foreignKeyObject, dbResult, JDBCConstants.FKCOLUMN_NAME);
        if (CommonUtils.isEmpty(fkColumnName)) {
            log.warn("Empty FK column for table " + foreignKey.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " PK column "
                + pkColumnName);
            return null;
        }
        GenericTableColumn fkColumn = foreignKey.getTable().getAttribute(session.getProgressMonitor(), fkColumnName);
        if (fkColumn == null) {
            log.warn(
                "Can't find FK table " + foreignKey.getTable().getFullyQualifiedName(DBPEvaluationContext.DDL) + " column " + fkColumnName);
            noteMissingColumn(foreignKey, foreignKey.getTable(), fkColumnName);
            return null;
        }

        return new GenericTableForeignKeyColumnTable[] {
            new GenericTableForeignKeyColumnTable(foreignKey, fkColumn, keySeq, pkColumn)
        };
    }

    @Override
    protected void cacheChildren(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTableForeignKey foreignKey,
        @NotNull List<GenericTableForeignKeyColumnTable> rows
    ) {
        try {
            setReferencedKey(monitor, foreignKey, rows);
        } catch (DBException e) {
            log.warn("Can't find the referenced key of foreign key '" + foreignKey.getName() + "'", e);
        }
        foreignKey.setColumns(monitor, rows);
        fkIndex = 1;
    }

    /**
     * Takes the referenced table's unique key or unique index of exactly the referenced columns when the key found first has
     * others. The key found first stays if there is none; one made for this foreign key gets all the referenced columns.
     */
    private static void setReferencedKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull GenericTableForeignKey foreignKey,
        @NotNull List<GenericTableForeignKeyColumnTable> rows
    ) throws DBException {
        Set<DBSEntityAttribute> columns = new HashSet<>();
        for (GenericTableForeignKeyColumnTable row : rows) {
            columns.add(row.getReferencedColumn());
        }
        DBSEntityReferrer current = foreignKey.getReferencedConstraint();
        if (columns.isEmpty() || current == null || hasColumns(monitor, current, columns)
            || !(current.getParentObject() instanceof GenericTableBase pkTable)) {
            return;
        }
        for (GenericUniqueKey key : CommonUtils.safeCollection(pkTable.getConstraints(monitor))) {
            if (key.getConstraintType().isUnique() && hasColumns(monitor, key, columns)) {
                foreignKey.setReferencedConstraint(key);
                return;
            }
        }
        for (GenericTableIndex index : CommonUtils.safeCollection(pkTable.getIndexes(monitor))) {
            if (index.isUnique() && hasColumns(monitor, index, columns)) {
                foreignKey.setReferencedConstraint(index);
                return;
            }
        }
        if (current instanceof GenericUniqueKey key && !CommonUtils.safeCollection(pkTable.getConstraints(monitor)).contains(key)) {
            for (GenericTableForeignKeyColumnTable row : rows) {
                if (row.getReferencedColumn() instanceof GenericTableColumn column && !key.hasColumn(column)) {
                    key.addColumn(new GenericTableConstraintColumn(key, column, row.getOrdinalPosition()));
                }
            }
        }
    }

    private static boolean hasColumns(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntityReferrer key,
        @NotNull Set<DBSEntityAttribute> columns
    ) throws DBException {
        return new HashSet<>(DBUtils.getEntityAttributes(monitor, key)).equals(columns);
    }

    @Override
    protected String getDefaultObjectName(JDBCResultSet dbResult, String parentName) {
        final String pkTableName = GenericUtils.safeGetStringTrimmed(foreignKeyObject, dbResult, JDBCConstants.PKTABLE_NAME);
        int keySeq = GenericUtils.safeGetInt(foreignKeyObject, dbResult, JDBCConstants.KEY_SEQ);
        String fkName = "FK_" + parentName + "_" + pkTableName;
        if (fkIndex > 1 && keySeq == 1) {
            fkName += "_" + fkIndex;
        }
        fkIndex++;
        return fkName;
    }
}
