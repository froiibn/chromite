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
package com.seizia.chromite.ext.sqlite.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.edit.SQLiteTableDefinition;
import com.seizia.chromite.ext.sqlite.internal.SQLiteMessages;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDPseudoAttribute;
import com.seizia.chromite.model.data.DBDPseudoAttributeContainer;
import com.seizia.chromite.model.data.DBDPseudoAttributeType;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyValueValidator;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;

import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * SQLite table
 *
 * 설계: CHECK, STRICT·WITHOUT ROWID, 열의 선언한 형식과 생성 식은 pragma에 없거나 드라이버가 빼므로 SQLite가 저장한 글에서 읽는다
 * ({@link #readDefinition}). 스키마 비교만 쓰는 숨은 속성이고, 묻는 때에 테이블마다 한 번 읽는다.
 *
 * 변경 이력:
 * - 2026-12-28 저장된 정의의 것을 숨은 속성으로 알려 줌: 스키마 비교가 그 차이를 보인다 (작업 960,
 *   docs/chromite/schema-compare.md "SQLite에서 알리기만 하는 차이")
 * - 2026-12-28 가상 테이블의 내부 테이블인지 알려 줌({@link #isShadowTable}) (작업 1031, 같은 문서 "SQLite 가상 테이블의 내부 테이블")
 */
public class SQLiteTable extends GenericTable implements DBDPseudoAttributeContainer,DBPNamedObject2 {

    private static final Log log = Log.getLog(SQLiteTable.class);

    private static final DBDPseudoAttribute PSEUDO_ATTR_ROWID = new DBDPseudoAttribute(
        DBDPseudoAttributeType.ROWID,
        "rowid",
        "$alias.rowid",
        null,
        SQLiteMessages.pseudo_column_rowid_description,
        true,
        DBDPseudoAttribute.PropagationPolicy.TABLE_LOCAL
    );

    private static final List<DBDPseudoAttribute> ALL_KNOWN_PSEUDO_ATTRS = Stream.of("rowid", "oid", "_rowid_")
        .map(name -> new DBDPseudoAttribute(
            DBDPseudoAttributeType.ROWID,
            name,
            null,
            null,
            SQLiteMessages.pseudo_column_rowid_description,
            true,
            DBDPseudoAttribute.PropagationPolicy.TABLE_LOCAL
        )).toList();

    private DBDPseudoAttribute[] allPseudoAttributes = null;

    private boolean hasStrictTyping;
    private final boolean shadowTable;

    // Null for a table that has none (a virtual table, a table of SQLite itself) and until it is read
    @Nullable
    private SQLiteTableDefinition definition;
    private boolean definitionRead;

    public SQLiteTable(GenericStructContainer container, @Nullable String tableName, @Nullable String tableType, @Nullable JDBCResultSet dbResult) {
        super(container, tableName, tableType, dbResult);
        hasStrictTyping = dbResult != null &&
            this.getDataSource() instanceof SQLiteDataSource dataSource &&
            dataSource.supportsStrictTyping() &&
            JDBCUtils.safeGetBoolean(dbResult, "STRICT"); //$NON-NLS-1$
        shadowTable = dbResult != null &&
            this.getDataSource() instanceof SQLiteDataSource sqliteDataSource &&
            sqliteDataSource.supportsStrictTyping() &&
            JDBCUtils.safeGetBoolean(dbResult, "SHADOW"); //$NON-NLS-1$
    }

    @Override
    protected boolean isTruncateSupported() {
        return false;
    }

    // We use ROWID only if we don't have primary key. Looks like it is the only way to determine ROWID column presence.
    @Nullable
    @Override
    public DBDPseudoAttribute[] getPseudoAttributes() throws DBException {
        if (hasPrimaryKey()) {
            return null;
        }
        return new DBDPseudoAttribute[] { PSEUDO_ATTR_ROWID };
    }

    @NotNull
    @Override
    public DBDPseudoAttribute[] getAllPseudoAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (this.allPseudoAttributes == null) {

            boolean isWithoutRowId = this.obtainIsWithoutRowId(monitor);
            if (isWithoutRowId) {
                this.allPseudoAttributes = DBDPseudoAttribute.EMPTY_ARRAY;
            } else {
                // see https://www.sqlite.org/lang_createtable.html#rowid (5. ROWIDs and the INTEGER PRIMARY KEY):
                //     If a table contains a user defined column named "rowid", "oid" or "_rowid_",
                //     then that name always refers the explicitly declared column and cannot be used to retrieve the integer rowid value.

                Set<String> columnNames = this.getAttributes(monitor).stream()
                    .map(a -> a.getName().toLowerCase())
                    .collect(Collectors.toSet());
                this.allPseudoAttributes = ALL_KNOWN_PSEUDO_ATTRS.stream()
                    .filter(a -> !columnNames.contains(a.getName())) // all names are lowercased here
                    .toArray(DBDPseudoAttribute[]::new);
            }
        }
        return this.allPseudoAttributes;
    }

    private boolean obtainIsWithoutRowId(@NotNull DBRProgressMonitor monitor) throws DBException {
        // https://www.sqlite.org/releaselog/3_8_2.html - Added support for WITHOUT ROWID tables.
        // https://www.sqlite.org/releaselog/3_30_0.html - The index_info and index_xinfo pragmas are enhanced
        //                      to provide information about the on-disk representation of WITHOUT ROWID tables.

        if (this.getDataSource().isServerVersionAtLeast(3, 30)) { // obtain metainfo in a normal way
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Obtaining table's extra metadata")) {
                try (JDBCPreparedStatement dbStat = session.prepareStatement("SELECT EXISTS(SELECT 1 FROM pragma_index_info(?)) as isWithoutRowId")) {
                    dbStat.setString(1, this.getName());
                    try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                        return resultSet.next() && resultSet.getBoolean("isWithoutRowId");
                    }
                } catch (SQLException e) {
                    throw new DBException("Failed to obtain isWithoutRowId flag for table", e);
                }
            }
        } else if (this.getDataSource().isServerVersionAtLeast(3, 8)) { // try to execute query with all the possible rowid names
            try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Obtaining table's extra metadata")) {
                String tableName = this.getFullyQualifiedName(DBPEvaluationContext.DML);
                String sql = "SELECT EXISTS(SELECT rowid, oid, _rowid_ FROM " + tableName + ") as test";
                try (JDBCPreparedStatement dbStat = session.prepareStatement(sql)) {
                    try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                        if (resultSet.next()) {
                            resultSet.getBoolean("test");
                            // All known rowid names resolved, so two possible situations:
                            // 1. rowid presented --> isWithoutRowId is false
                            // 2. user-defined columns for all known rowid names presented --> pseudo-columns will be excluded anyway
                            return false;
                        } else { // should never happen
                            throw new DBException("Failed to obtain isWithoutRowId flag for table due to unexpected investigation result");
                        }
                    }
                } catch (SQLException e) {
                    String msg = e.getMessage();
                    if (msg.contains("rowid") || msg.contains("oid") || msg.contains("_rowid_")) { // "no such column: rowid"
                        return true;
                    } else {
                        throw new DBException("Failed to obtain isWithoutRowId flag for table", e);
                    }
                }
            }
        } else {
            return false;
        }
    }

    private boolean hasPrimaryKey() throws DBException {
        List<GenericUniqueKey> constraints = getConstraints(new VoidProgressMonitor());
        if (constraints != null) {
            for (DBSTableConstraint cons : constraints) {
                if (cons.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
                    return true;
                }
            }
        }
        return false;
    }

    @Property(visibleIf = TableStrictTypingValidator.class, viewable = true, editable = true, order = 40)
    public boolean isHasStrictTyping() {
        return hasStrictTyping;
    }

    public void setHasStrictTyping(boolean hasStrictTyping) {
        this.hasStrictTyping = hasStrictTyping;
    }

    /**
     * Whether this is an internal table of a virtual table (fts5: {@code docs_content}), which SQLite makes and drops with the
     * virtual table. SQLite says it since 3.37; before, such a table looks like any other.
     */
    @Property(hidden = true)
    public boolean isShadowTable() {
        return shadowTable;
    }

    /**
     * The options of the table (STRICT, WITHOUT ROWID), empty for none; null when the definition is not known.
     */
    @Nullable
    @Property(hidden = true)
    public String getTableOptions(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLiteTableDefinition stored = readDefinition(monitor);
        return stored == null ? null : String.join(", ", stored.getOptions());
    }

    /**
     * The conditions of the table's own CHECK constraints; those of a column belong to {@link SQLiteTableColumn}. Null when the
     * definition is not known.
     */
    @Nullable
    @Property(hidden = true)
    public List<String> getCheckConditions(@NotNull DBRProgressMonitor monitor) throws DBException {
        SQLiteTableDefinition stored = readDefinition(monitor);
        return stored == null ? null : stored.getChecks(null);
    }

    /**
     * The definition that SQLite stored, read once.
     */
    @Nullable
    SQLiteTableDefinition readDefinition(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!definitionRead && isPersisted() && !isView()) {
            String text = SQLiteUtils.readMasterDefinition(monitor, this, SQLiteObjectType.table, getName(), this);
            boolean virtual = SQLiteTableDefinition.isVirtualTable(text);
            definition = virtual ? null : SQLiteTableDefinition.parse(text);
            if (definition == null && !virtual && !text.isEmpty()) {
                log.warn("The stored definition of table '" + getName() + "' is not understood");
            }
            definitionRead = true;
        }
        return definition;
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        definition = null;
        definitionRead = false;
        return super.refreshObject(monitor);
    }

    @SuppressWarnings("unchecked")
    @Nullable
    @Override
    public List<SQLiteTableColumn> getAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return (List<SQLiteTableColumn>) super.getAttributes(monitor);
    }

    @SuppressWarnings("unchecked")
    @Override
    public Collection<SQLiteTableForeignKey> getAssociations(@NotNull DBRProgressMonitor monitor) throws DBException {
        return (Collection<SQLiteTableForeignKey>) super.getAssociations(monitor);
    }

    @Override
    public SQLiteTableForeignKey getAssociation(@NotNull DBRProgressMonitor monitor, String name) throws DBException {
        return (SQLiteTableForeignKey) super.getAssociation(monitor, name);
    }

    @Override
    public Collection<SQLiteTableForeignKey> getReferences(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!isPersisted() || !getDataSource().getInfo().supportsReferentialIntegrity() || monitor.isForceCacheUsage()) {
            return new ArrayList<>();
        }
        List<SQLiteTableForeignKey> list = new ArrayList<>();
        for (GenericTableBase table : getDataSource().getTables(monitor)) {
            Collection<? extends GenericTableForeignKey> tableForeignKeys = table.getAssociations(monitor);
            if (Objects.nonNull(tableForeignKeys)) {
                tableForeignKeys
                    .stream()
                    .filter(fk -> fk instanceof SQLiteTableForeignKey)
                    .map(fk -> (SQLiteTableForeignKey) fk)
                    .filter(fk -> fk.refersToTable(this))
                    .forEach(list::add);
            }
        }
        return list;
    }

    public static class TableStrictTypingValidator implements IPropertyValueValidator<SQLiteTable, Object> {

        @Override
        public boolean isValidValue(@NotNull SQLiteTable object, @Nullable Object value) throws IllegalArgumentException {
            return object.getDataSource() instanceof SQLiteDataSource dataSource &&
                dataSource.supportsStrictTyping();
        }
    }
}
