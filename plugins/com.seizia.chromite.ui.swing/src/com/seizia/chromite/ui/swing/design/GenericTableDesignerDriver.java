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
package com.seizia.chromite.ui.swing.design;

import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableColumn;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKey;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKeyColumnTable;
import com.seizia.chromite.ext.generic.model.GenericTableIndex;
import com.seizia.chromite.ext.generic.model.GenericTableIndexColumn;
import com.seizia.chromite.ext.generic.model.GenericUniqueKey;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.model.SQLiteSQLDialect;
import com.seizia.chromite.ext.sqlite.model.SQLiteTable;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyDeferability;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSTableCheckConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.eclipse.core.runtime.IAdapterFactory;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.Collection;
import java.util.List;

/**
 * Generic 계열(SQLite, H2, DuckDB, Altibase 계열 등 {@code ext.generic} 모델 위의 드라이버) 테이블 디자이너 드라이버
 * ({@link TableDesignerDriver}).
 *
 * 설계: SWT의 {@code GenericTableIndexConfigurator}·{@code GenericTableForeignKeyConfigurator}(지운 {@code ext.generic.ui})가
 * 대화상자 뒤에 하던 일을 그대로 한다. 테이블 클래스({@link GenericTableBase})의 어댑터로 등록하므로 Generic 모델을 이어받는
 * 모든 드라이버에 적용되고, 만들 수 있는지는 드라이버 이름이 아니라 각 드라이버의 객체 관리자({@code canCreateObject})와 방언이 정한다.
 * <ul>
 *     <li>인덱스: 새 인덱스의 종류는 SWT 대화상자({@code EditIndexPage})가 처음 고르는 값, 곧 테이블이 주는 첫 종류
 *     ({@link GenericTableBase#getTableIndexTypes})다. 테이블이 고유 인덱스를 받지 않으면({@link GenericTableBase#supportUniqueIndexes})
 *     SWT 대화상자는 고유 칸을 보이지 않았으므로, 여기서는 고유를 고르면 이유와 함께 거절한다.</li>
 *     <li>외래 키: 규칙 다섯 가지와 {@code NOT DEFERRABLE}을 SWT 설정기처럼 넣는다. 규칙 절은 메타 모델이 쓴다
 *     ({@code GenericMetaModel.generateOnDeleteFK}).</li>
 *     <li>CHECK: SWT {@code GenericTablePrimaryKeyConfigurator}처럼 키 객체가 {@link DBSTableCheckConstraint}이면 식을 넣는다.
 *     내주는 조건은 SWT 대화상자의 종류 목록({@code GenericTable.getSupportedConstraints})과 같이 메타 모델의
 *     {@code supportsCheckConstraints}다(H2, Altibase 계열 등). SQLite·DuckDB 메타 모델은 CHECK를 읽지도 쓰지도 않아 내주지 않는다.
 *     새 키는 PK·UK와 같은 클래스({@link GenericUniqueKey}, 곧 Generic 키 관리자)로 만든다. 그 관리자가 새 테이블에서는
 *     {@code CONSTRAINT 이름 CHECK (식)}을 CREATE TABLE 안에, 저장된 테이블에서는 {@code ALTER TABLE … ADD CONSTRAINT 이름 CHECK (식)}을 쓴다.
 *     관리자가 메타 모델로 만든 객체가 식을 받지 못하면 거절하고 이유를 알린다(식을 버리지 않는다).</li>
 *     <li>저장된 테이블의 키·외래 키({@link #isNewTableOnly}): Generic 관리자는 이 변경을 ALTER TABLE로 쓰고, 방언에 ALTER TABLE이
 *     없으면 만들기·지우기를 막는다({@code GenericUtils.canAlterTable}). 그 관리자를 이어받아 허용하는 관리자(SQLite 외래 키)는
 *     테이블을 다시 만드는 문장(임시 테이블로 옮기고 DROP·CREATE·INSERT)을 내므로, 디자이너는 같은 방언 조건으로 새 테이블에서만 내준다.
 *     인덱스는 CREATE·DROP INDEX라 이 조건과 상관없다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: Generic 계열 인덱스·외래 키(앱 변경 395, P07, docs/chromite/swing-table-designer.md)
 * - 2026-12-16 CHECK 제약: 메타 모델이 CHECK를 지원하는 Generic 계열 드라이버(작업 427, P07, docs/chromite/swing-table-designer.md
 *   "Generic 계열 CHECK 제약")
 * - 2026-12-28 SQLite는 테이블 이름의 대소문자를 가리지 않음 (작업 1101, docs/chromite/swing-table-designer.md
 *   "테이블의 새 이름은 저장까지 디자이너에만")
 * - 2026-12-29 SQLite의 인덱스 이름을 서버에 물음 (작업 1122, 같은 문서)
 */
public final class GenericTableDesignerDriver implements TableDesignerDriver, IAdapterFactory {

    @Override
    public <T> T getAdapter(Object adaptableObject, Class<T> adapterType) {
        return adapterType == TableDesignerDriver.class ? adapterType.cast(this) : null;
    }

    @Override
    public Class<?>[] getAdapterList() {
        return new Class<?>[]{TableDesignerDriver.class};
    }

    @Nullable
    @Override
    public Class<? extends DBSEntityConstraint> getCheckConstraintClass(@NotNull DBSEntity table) {
        // GenericTable.getSupportedConstraints offers CHECK on the same condition
        return table instanceof GenericTableBase genericTable && genericTable.getDataSource().getMetaModel().supportsCheckConstraints()
            ? GenericUniqueKey.class : null;
    }

    @Override
    public void setCheckExpression(@NotNull DBSEntityConstraint constraint, @NotNull String expression) throws DBException {
        // The key manager creates the key through the meta model (createConstraintImpl); only some of its classes hold an expression
        if (!(constraint instanceof GenericUniqueKey key) || !(constraint instanceof DBSTableCheckConstraint checkConstraint)) {
            throw new DBException("CHECK constraints are not supported by the designer for this database");
        }
        key.setConstraintType(DBSEntityConstraintType.CHECK);
        checkConstraint.setCheckConstraintDefinition(expression);
    }

    @Override
    public boolean isTableNameUsedOnServer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSEntity table,
        @NotNull String newName
    ) throws DBException {
        return table instanceof SQLiteTable sqliteTable && SQLiteUtils.isIndexNameUsed(monitor, sqliteTable, newName);
    }

    @Override
    public boolean isTableNameTaken(@NotNull DBSEntity table, @NotNull String foundName, @NotNull String newName) {
        // SQLite ignores case, and refuses a new name that differs from the table's own only in case
        return table.getDataSource().getSQLDialect() instanceof SQLiteSQLDialect ? foundName.equalsIgnoreCase(newName)
            : TableDesignerDriver.super.isTableNameTaken(table, foundName, newName);
    }

    @NotNull
    @Override
    public Collection<? extends DBSEntityConstraint> getExtraConstraints(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity table) {
        return List.of();
    }

    @Override
    public void configureIndex(@NotNull DBSTableIndex index, boolean unique, @NotNull List<IndexColumn> columns) throws DBException {
        GenericTableIndex genericIndex = (GenericTableIndex) index;
        GenericTableBase table = genericIndex.getTable();
        if (unique && !table.supportUniqueIndexes()) {
            throw new DBException("Unique indexes are not supported for table " + table.getName());
        }
        Collection<DBSIndexType> indexTypes = table.getTableIndexTypes();
        if (!indexTypes.isEmpty()) {
            genericIndex.setIndexType(indexTypes.iterator().next());
        }
        genericIndex.setUnique(unique);
        int position = 1;
        for (IndexColumn column : columns) {
            genericIndex.addColumn(new GenericTableIndexColumn(
                genericIndex, (GenericTableColumn) column.attribute(), position++, column.ascending()));
        }
    }

    @Override
    public void configureForeignKey(
        @NotNull DBSTableForeignKey foreignKey,
        @NotNull DBSEntityConstraint referencedKey,
        @NotNull DBSForeignKeyModifyRule deleteRule,
        @NotNull DBSForeignKeyModifyRule updateRule,
        @NotNull List<ForeignKeyColumn> columns
    ) {
        GenericTableForeignKey genericKey = (GenericTableForeignKey) foreignKey;
        genericKey.setReferencedConstraint(referencedKey);
        genericKey.setDeleteRule(deleteRule);
        genericKey.setUpdateRule(updateRule);
        genericKey.setDeferability(DBSForeignKeyDeferability.NOT_DEFERRABLE);
        int position = 1;
        for (ForeignKeyColumn column : columns) {
            genericKey.addColumn(new GenericTableForeignKeyColumnTable(
                genericKey, (GenericTableColumn) column.ownColumn(), position++, (GenericTableColumn) column.refColumn()));
        }
    }

    @Override
    public boolean isNewTableOnly(@NotNull DBSEntity table, @NotNull Class<?> childType) {
        // Keys and foreign keys of a saved table are ALTER TABLE statements; indexes are CREATE/DROP INDEX
        return DBSEntityConstraint.class.isAssignableFrom(childType) && !DBSTableIndex.class.isAssignableFrom(childType)
            && !table.getDataSource().getSQLDialect().supportsAlterTableStatement();
    }
}
