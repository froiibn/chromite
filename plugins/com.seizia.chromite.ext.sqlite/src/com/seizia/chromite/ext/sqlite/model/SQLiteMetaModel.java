/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.ext.sqlite.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.*;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaObject;
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.ext.sqlite.edit.SQLiteTableDefinition;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCQueryTransformProvider;
import com.seizia.chromite.model.exec.DBCQueryTransformType;
import com.seizia.chromite.model.exec.DBCQueryTransformer;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.JDBCConstants;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.sql.QueryTransformerLimit;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyDeferability;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import org.jkiss.utils.CommonUtils;

import java.sql.DatabaseMetaData;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQLiteMetaModel
 *
 * 설계: 한 테이블의 기본 키, 외래 키, 인덱스는 드라이버의 메타데이터 대신 SQLite의 pragma 테이블 함수로 읽는다(행의 열은 JDBC 메타데이터와 같아 Generic
 * 캐시가 그대로 읽는다). 드라이버는 인덱스 열의 DESC를 알려 주지 않고, 외래 키의 PK_NAME에는 가리키는 키가 무엇이든 기본 키의 이름을 주며,
 * 외래 키의 이름을 다른 외래 키에 붙이고, 이름 없는 여러 열 외래 키를 열마다 나눈다. 기본 키의 열은 CREATE TABLE의 글을 쉼표와
 * 괄호에서 잘라 만들어, 이름에 그 글자가 있으면 열이 빠진다. 모든 테이블을 한 번에 읽는 길은 드라이버가 답하지 않아
 * 테이블마다 읽는다. 카탈로그가 있는 Cloudflare D1은 그 드라이버로 읽는다.
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: {@link #isKeyIndex}: PRIMARY KEY·UNIQUE로 SQLite가 만든 인덱스를 이름으로 알아봄. 드라이버가 UNIQUE 제약을 이 인덱스로만
 *   알려 준다 (결함 731, docs/chromite/schema-compare.md "ALTER TABLE이 없는 대상의 키")
 * - 2026-12-26 Chromite: 외래 키({@link #prepareForeignKeysLoadStatement})와 인덱스({@link #prepareIndexesLoadStatement})를 pragma로 읽음.
 *   UNIQUE 열을 가리키는 외래 키의 열이 빠지고 인덱스의 DESC를 몰라 비교 때마다 다르다고 나왔다 (작업 744, docs/chromite/sqlite-metadata.md)
 * - 2026-12-28 Chromite: ANY로 선언한 열을 형식 없는 열과 구별해 읽음 (작업 960, docs/chromite/sqlite-untyped-columns.md)
 * - 2026-12-28 Chromite: 기본 키({@link #prepareUniqueConstraintsLoadStatement})의 열도 pragma로 읽음. {@code PRIMARY KEY (id, "a,b")}가
 *   {@code (id)}로 읽혀 한 행을 고치면 id가 같은 다른 행도 바뀌었다 (작업 964, docs/chromite/sqlite-metadata.md)
 * - 2026-12-28 인덱스를 {@link SQLiteTableIndex}로 만듦: 저장된 글의 조건과 식 (작업 1029, docs/chromite/schema-compare.md "인덱스의 조건")
 * - 2026-12-28 글자 열의 선언한 길이를 읽음({@link #hasDeclaredLength}): VARCHAR(5)가 길이 없는 열로 다른 DB에 갔다 (작업 1060,
 *   docs/chromite/sqlite-text-length.md)
 * - 2026-12-28 테이블이 바뀐 것을 알아볼 값으로 저장된 글과 첫 페이지 번호를 줌({@link #prepareTableSignStatement}). SQLite에는 객체 번호가 없다
 *   (작업 1112, docs/chromite/swing-explorer-object-actions.md "바꿀 테이블을 서버에 묻기")
 * - 2026-12-30 뷰의 형식 없는 열을 테이블의 것처럼 읽음({@link #isUntypedViewColumn}): SQLite가 BLOB이라고 알려, 뷰를 복사하면 글이 바이트로
 *   저장되었다 (작업 1243, docs/chromite/sqlite-untyped-columns.md "뷰의 형식 없는 열")
 * - 2027-01-02 Chromite: 외래 키가 참조하는 열의 이름을 키마다 따로 물음({@link #readReferencedColumns}). 깨진 뷰를 가리키는 키 하나가 테이블의
 *   외래 키 목록 전체를 끝냈다 (작업 1391, docs/chromite/sqlite-metadata.md "읽지 못하는 것을 가리키는 외래 키")
 */
public class SQLiteMetaModel extends GenericMetaModel implements DBCQueryTransformProvider {
    private static final Log log = Log.getLog(SQLiteMetaModel.class);

    /**
     * The names SQLite gives the indexes it makes for PRIMARY KEY and UNIQUE; it refuses to make or drop an index so named.
     */
    private static final String KEY_INDEX_PREFIX = "sqlite_autoindex_";
    private static final Pattern TYPE_WITH_LENGTH_PATTERN = Pattern.compile("(.+)\\s*\\(([0-9]+)\\)");
    // What the bundled driver gives for a type without a length
    private static final long DRIVER_NO_LENGTH = 2_000_000_000;

    public SQLiteMetaModel() {
        super();
    }

    public String getViewDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericView sourceObject, @NotNull Map<String, Object> options) throws DBException {
        return SQLiteUtils.readMasterDefinition(monitor, sourceObject, SQLiteObjectType.view, sourceObject.getName(), sourceObject);
    }

    @Override
    public String getTableDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTableBase sourceObject, @NotNull Map<String, Object> options) throws DBException {
        String tableDDL = SQLiteUtils.readMasterDefinition(monitor, sourceObject, SQLiteObjectType.table, sourceObject.getName(), sourceObject);
        String indexesDDL = SQLiteUtils.readMasterDefinition(monitor, sourceObject, SQLiteObjectType.index, null, sourceObject);
        if (CommonUtils.isEmpty(indexesDDL)) {
            return tableDDL;
        }
        return tableDDL + "\n" + indexesDDL;
    }

    @Override
    public boolean supportsTableDDLSplit(@NotNull GenericTableBase sourceObject) {
        return false;
    }

    @Override
    public JDBCStatement prepareTableLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer owner, @Nullable GenericTableBase object, @Nullable String objectName) throws SQLException {
        if (!(session.getDataSource() instanceof SQLiteDataSource dataSource) || ! dataSource.supportsStrictTyping()) {
            return super.prepareTableLoadStatement(session, owner, object, objectName);
        }

        String sql = """
            SELECT
                NULL AS TABLE_CAT,
                NULL AS TABLE_SCHEM,
                TABLES.NAME AS TABLE_NAME,
                TABLES.TYPE AS TABLE_TYPE,
                NULL AS REMARKS,
                NULL AS TYPE_CAT,
                NULL AS TYPE_SCHEM,
                NULL AS TYPE_NAME,
                NULL AS SELF_REFERENCING_COL_NAME,
                NULL AS REF_GENERATION,
                INFOS.STRICT AS STRICT,
                INFOS.TYPE = 'shadow' AS SHADOW
            FROM
                (
                SELECT
                    'sqlite_schema' AS NAME,
                    'SYSTEM TABLE' AS TYPE
                UNION ALL
                SELECT
                    NAME,
                    UPPER(TYPE) AS TYPE
                FROM
                    sqlite_schema
                WHERE
                    NAME NOT LIKE 'sqlite\\_%' ESCAPE '\\'
                    AND UPPER(TYPE) IN ('TABLE', 'VIEW')
                UNION ALL
                SELECT
                    NAME,
                    'GLOBAL TEMPORARY' AS TYPE
                FROM
                    sqlite_temp_master
                UNION ALL
                SELECT
                    NAME,
                    'SYSTEM TABLE' AS TYPE
                FROM
                    sqlite_schema
                WHERE
                    NAME LIKE 'sqlite\\_%' ESCAPE '\\'
                ) AS TABLES
                LEFT OUTER JOIN main.pragma_table_list AS INFOS
                    ON INFOS.NAME = TABLES.NAME
            """;

        if (object == null && objectName == null) {
            sql += "ORDER BY TABLE_TYPE, TABLE_NAME";
        } else {
            sql += "WHERE TABLE_NAME = ?";
        }

        JDBCPreparedStatement dbStat = session.prepareStatement(sql);
        if (object != null || objectName != null) {
            dbStat.setString(1, (object != null ? object.getName() : objectName));
        }

        return dbStat;
    }

    @Override
    public boolean isTableSignRead() {
        return true;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableSignStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable String tableName
    ) throws SQLException {
        String select = "SELECT name, rootpage || ' ' || sql FROM %s WHERE type IN ('table', 'view')" + (tableName == null ? "" : " AND name = ?1");
        JDBCPreparedStatement dbStat = session.prepareStatement(select.formatted(getFullyQualifiedName(owner, "sqlite_master"))
            + " UNION ALL " + select.formatted("sqlite_temp_master"));
        if (tableName != null) {
            dbStat.setString(1, tableName);
        }
        return dbStat;
    }

    @Override
    public String getTriggerDDL(@NotNull DBRProgressMonitor monitor, @NotNull GenericTrigger trigger) throws DBException {
        return SQLiteUtils.readMasterDefinition(monitor, trigger, SQLiteObjectType.trigger, trigger.getName(), (GenericTableBase) trigger.getParentObject());
    }

    @Override
    public boolean supportsTriggers(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @Override
    public boolean supportsDatabaseTriggers(@NotNull GenericDataSource dataSource) {
        return false;
    }

    @NotNull
    @Override
    public JDBCStatement prepareTableTriggersLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer genericStructContainer, @Nullable GenericTableBase forParent) throws SQLException {
        JDBCPreparedStatement dbStat = session.prepareStatement("SELECT name as TRIGGER_NAME, tbl_name as OWNER FROM "
            + getFullyQualifiedName(genericStructContainer, "sqlite_master") + " WHERE type='trigger'"
            + (forParent != null ? " AND tbl_name=?" : ""));
        if (forParent != null) {
            dbStat.setString(1, forParent.getName());
        }
        return dbStat;
    }

    @NotNull
    @Override
    public GenericTrigger createTableTriggerImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer genericStructContainer, @NotNull GenericTableBase genericTableBase, String triggerName, @NotNull JDBCResultSet resultSet) throws DBException {
        if (CommonUtils.isEmpty(triggerName)) {
            triggerName = JDBCUtils.safeGetString(resultSet, 1);
        }
        return new GenericTableTrigger(genericTableBase, triggerName, null);
    }

    @Override
    public List<? extends GenericTrigger> loadTriggers(@NotNull DBRProgressMonitor monitor, @NotNull GenericStructContainer container, @Nullable GenericTableBase table) throws DBException {
        if (table == null) {
            return Collections.emptyList();
        }
        try (JDBCSession session = DBUtils.openMetaSession(monitor, container, "Read triggers")) {
            try (
                JDBCPreparedStatement dbStat = session.prepareStatement(
                    "SELECT name FROM " + getFullyQualifiedName(container,
                        "sqlite_master") + " WHERE type='trigger' AND tbl_name=?")
            ) {
                dbStat.setString(1, table.getName());
                List<GenericTrigger> result = new ArrayList<>();
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        String name = JDBCUtils.safeGetString(dbResult, 1);
                        result.add(new GenericTableTrigger(table, name, null));
                    }
                }
                return result;
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, container.getDataSource());
        }
    }

    @Nullable
    @Override
    public DBCQueryTransformer createQueryTransformer(@NotNull DBCQueryTransformType type) {
        if (type == DBCQueryTransformType.RESULT_SET_LIMIT) {
            return new QueryTransformerLimit(false);
        }
        return null;
    }

    @NotNull
    @Override
    public GenericDataSource createDataSourceImpl(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        return new SQLiteDataSource(monitor, container, this);
    }

    @Override
    public SQLiteDataTypeCache createDataTypeCache(@NotNull GenericStructContainer container) {
        return new SQLiteDataTypeCache(container);
    }

    @NotNull
    @Override
    public GenericTableBase createTableOrViewImpl(@NotNull GenericStructContainer container, @Nullable String tableName, @Nullable String tableType, @Nullable JDBCResultSet dbResult) {
        if (tableType != null && isView(tableType)) {
            return new SQLiteView(container, tableName, tableType, dbResult);
        } else {
            return new SQLiteTable(container, tableName, tableType, dbResult);
        }
    }

    @Override
    public boolean isSystemTable(@NotNull GenericTableBase table) {
        return table.getName().startsWith("sqlite_");
    }

    @Override
    public boolean isUtilityTable(@NotNull GenericTableBase table) {
        // Autoindex tables - are some kind of index tables? No information about them. But they broke our ERD diagrams.
        // Let's hide these "tables" deeper.
        return table.getName().startsWith(KEY_INDEX_PREFIX);
    }

    @Override
    public JDBCStatement prepareUniqueConstraintsLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forParent
    ) throws SQLException, DBException {
        if (forParent == null || owner.getCatalog() != null) {
            return super.prepareUniqueConstraintsLoadStatement(session, owner, forParent);
        }
        // No pragma has the name of the key; the driver reads it from the CREATE TABLE
        String name = null;
        try (JDBCResultSet dbResult = session.getMetaData().getPrimaryKeys(null, null, forParent.getName())) {
            if (dbResult.next()) {
                name = JDBCUtils.safeGetString(dbResult, JDBCConstants.PK_NAME);
            }
        }
        JDBCPreparedStatement dbStat = session.prepareStatement("""
            SELECT
                NULL AS TABLE_CAT,
                NULL AS TABLE_SCHEM,
                ? AS TABLE_NAME,
                c.name AS COLUMN_NAME,
                c.pk AS KEY_SEQ,
                ? AS PK_NAME
            FROM
                pragma_table_xinfo(?) AS c
            WHERE
                c.pk > 0
            ORDER BY
                c.pk
            """);
        dbStat.setString(1, forParent.getName());
        dbStat.setString(2, name);
        dbStat.setString(3, forParent.getName());
        return dbStat;
    }

    /**
     * The generic model takes the quotes off a column name, as some drivers report it quoted. Here it is the column's name
     * as it is, and {@code "v"} with the quotes in it is another column than {@code v}.
     */
    @Nullable
    @Override
    public GenericTableConstraintColumn[] createConstraintColumnsImpl(
        @NotNull JDBCSession session,
        @NotNull GenericTableBase parent,
        @NotNull GenericUniqueKey object,
        GenericMetaObject pkObject,
        JDBCResultSet dbResult
    ) throws DBException {
        if (parent.getCatalog() != null) {
            return super.createConstraintColumnsImpl(session, parent, object, pkObject, dbResult);
        }
        String columnName = JDBCUtils.safeGetString(dbResult, JDBCConstants.COLUMN_NAME);
        GenericTableColumn column = columnName == null ? null : parent.getAttribute(session.getProgressMonitor(), columnName);
        if (column == null) {
            log.warn("Column '" + columnName + "' of the primary key not found in table '" + parent.getName() + "'");
            return null;
        }
        return new GenericTableConstraintColumn[] {
            new GenericTableConstraintColumn(object, column, JDBCUtils.safeGetInt(dbResult, JDBCConstants.KEY_SEQ))
        };
    }

    @NotNull
    @Override
    public JDBCStatement prepareIndexesLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forParent
    ) throws SQLException {
        if (forParent == null || owner.getCatalog() != null) {
            return super.prepareIndexesLoadStatement(session, owner, forParent);
        }
        JDBCPreparedStatement dbStat = session.prepareStatement("""
            SELECT
                NULL AS TABLE_CAT,
                NULL AS TABLE_SCHEM,
                ? AS TABLE_NAME,
                NOT i."unique" AS NON_UNIQUE,
                NULL AS INDEX_QUALIFIER,
                i.name AS INDEX_NAME,
                3 AS TYPE,
                c.seqno + 1 AS ORDINAL_POSITION,
                c.name AS COLUMN_NAME,
                CASE c."desc" WHEN 1 THEN 'D' ELSE 'A' END AS ASC_OR_DESC,
                0 AS CARDINALITY,
                0 AS PAGES,
                NULL AS FILTER_CONDITION
            FROM
                pragma_index_list(?) AS i,
                pragma_index_xinfo(i.name) AS c
            WHERE
                c.key = 1
            ORDER BY
                i.name, c.seqno
            """);
        dbStat.setString(1, forParent.getName());
        dbStat.setString(2, forParent.getName());
        return dbStat;
    }

    @NotNull
    @Override
    public JDBCStatement prepareForeignKeysLoadStatement(
        @NotNull JDBCSession session,
        @NotNull GenericStructContainer owner,
        @Nullable GenericTableBase forParent
    ) throws SQLException {
        if (forParent == null || owner.getCatalog() != null) {
            return super.prepareForeignKeysLoadStatement(session, owner, forParent);
        }
        Map<Integer, String> names = readForeignKeyNames(session, forParent.getName());
        StringBuilder nameCase = new StringBuilder();
        for (Integer id : names.keySet()) {
            nameCase.append(" WHEN ").append(id).append(" THEN ?");
        }
        Map<Integer, Map<Integer, String>> refColumns = readReferencedColumns(session, forParent.getName());
        StringBuilder refColumnCase = new StringBuilder();
        List<String> refColumnNames = new ArrayList<>();
        refColumns.forEach((id, columns) -> columns.forEach((seq, name) -> {
            refColumnCase.append(" WHEN f.id = ").append(id).append(" AND f.seq = ").append(seq).append(" THEN ?");
            refColumnNames.add(name);
        }));
        // The name of the referenced table may be written in another letter case than the table's, and one table is found only
        // by its exact name while the list of tables is not read yet
        JDBCPreparedStatement dbStat = session.prepareStatement("""
            SELECT
                NULL AS PKTABLE_CAT,
                NULL AS PKTABLE_SCHEM,
                COALESCE((
                    SELECT m.name FROM sqlite_master AS m WHERE m.type = 'table' AND m.name = f."table" COLLATE NOCASE
                ), f."table") AS PKTABLE_NAME,
            """
            + (refColumnNames.isEmpty() ? "f.\"to\"" : "CASE" + refColumnCase + " ELSE f.\"to\" END") + " AS PKCOLUMN_NAME,\n" + """
                NULL AS FKTABLE_CAT,
                NULL AS FKTABLE_SCHEM,
                ? AS FKTABLE_NAME,
                f."from" AS FKCOLUMN_NAME,
                f.seq + 1 AS KEY_SEQ,
            """
            + getRuleNumber("f.on_update") + " AS UPDATE_RULE,\n"
            + getRuleNumber("f.on_delete") + " AS DELETE_RULE,\n"
            + (names.isEmpty() ? "NULL" : "CASE f.id" + nameCase + " END") + " AS FK_NAME,\n"
            + "NULL AS PK_NAME,\n"
            // What the driver says for every foreign key
            + DatabaseMetaData.importedKeyInitiallyDeferred + " AS DEFERRABILITY\n"
            + "FROM pragma_foreign_key_list(?) AS f\nORDER BY f.\"table\", f.id, f.seq");
        int index = 1;
        for (String name : refColumnNames) {
            dbStat.setString(index++, name);
        }
        dbStat.setString(index++, forParent.getName());
        for (String name : names.values()) {
            dbStat.setString(index++, name);
        }
        dbStat.setString(index, forParent.getName());
        return dbStat;
    }

    @NotNull
    private static String getRuleNumber(@NotNull String column) {
        return "CASE " + column
            + " WHEN 'CASCADE' THEN " + DatabaseMetaData.importedKeyCascade
            + " WHEN 'RESTRICT' THEN " + DatabaseMetaData.importedKeyRestrict
            + " WHEN 'SET NULL' THEN " + DatabaseMetaData.importedKeySetNull
            + " WHEN 'SET DEFAULT' THEN " + DatabaseMetaData.importedKeySetDefault
            + " ELSE " + DatabaseMetaData.importedKeyNoAction + " END";
    }

    /**
     * The referenced columns' names as the referenced tables have them, by the foreign key's id and the column's place in it:
     * the key may write them in another letter case, and REFERENCES without columns means the primary key. Each is asked for
     * alone: SQLite raises an error for the columns of a view whose table is gone and of a virtual table without its module,
     * which would end the whole list of foreign keys.
     */
    @NotNull
    private static Map<Integer, Map<Integer, String>> readReferencedColumns(
        @NotNull JDBCSession session,
        @NotNull String tableName
    ) throws SQLException {
        Map<Integer, Map<Integer, String>> columns = new LinkedHashMap<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT id, seq, \"table\", \"to\" FROM pragma_foreign_key_list(?) ORDER BY id, seq")) {
            dbStat.setString(1, tableName);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    int seq = dbResult.getInt(2);
                    String refTable = dbResult.getString(3);
                    String refColumn = dbResult.getString(4);
                    String name;
                    try {
                        name = refColumn == null
                            ? JDBCUtils.queryString(session, "SELECT name FROM pragma_table_xinfo(?) WHERE pk = ?", refTable, seq + 1)
                            : JDBCUtils.queryString(session, "SELECT name FROM pragma_table_xinfo(?) WHERE name = ? COLLATE NOCASE",
                                refTable, refColumn);
                    } catch (SQLException e) {
                        // Reading the referenced table gives the same error, and tells a lost connection from a broken table
                        log.debug("Can't read the columns of '" + refTable + "', referenced by '" + tableName + "'", e);
                        continue;
                    }
                    if (name != null) {
                        columns.computeIfAbsent(dbResult.getInt(1), k -> new LinkedHashMap<>()).put(seq, name);
                    }
                }
            }
        }
        return columns;
    }

    /**
     * The names of a table's foreign keys by their id in {@code pragma_foreign_key_list}, which has no names: from the table's
     * stored definition, where the ids count from the last declared key. A key without a name, or one that the definition
     * does not confirm, is named {@code FK_table_referenced} with a number from the second on, as the generic cache does.
     */
    @NotNull
    private static Map<Integer, String> readForeignKeyNames(@NotNull JDBCSession session, @NotNull String tableName) throws SQLException {
        Map<Integer, List<String>> columns = new LinkedHashMap<>();
        Map<Integer, String> refTables = new HashMap<>();
        try (JDBCPreparedStatement dbStat = session.prepareStatement(
            "SELECT id, \"table\", \"from\" FROM pragma_foreign_key_list(?) ORDER BY \"table\", id, seq")) {
            dbStat.setString(1, tableName);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                while (dbResult.next()) {
                    int id = dbResult.getInt(1);
                    refTables.put(id, dbResult.getString(2));
                    columns.computeIfAbsent(id, k -> new ArrayList<>()).add(dbResult.getString(3));
                }
            }
        }
        if (columns.isEmpty()) {
            return Map.of();
        }
        // A temporary table hides the one of the same name
        String text = JDBCUtils.queryString(session,
            "SELECT sql FROM (SELECT sql, 1 AS place FROM sqlite_temp_master WHERE type = 'table' AND name = ?1"
                + " UNION ALL SELECT sql, 2 FROM sqlite_master WHERE type = 'table' AND name = ?1) ORDER BY place", tableName);
        SQLiteTableDefinition definition = text == null ? null : SQLiteTableDefinition.parse(text);
        List<SQLiteTableDefinition.ForeignKey> declared = definition == null ? List.of() : definition.getForeignKeys();
        Map<Integer, String> names = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        if (declared.size() == columns.size()) {
            for (Integer id : columns.keySet()) {
                SQLiteTableDefinition.ForeignKey key = declared.get(declared.size() - 1 - id);
                if (!CommonUtils.isEmpty(key.name()) && key.refTable().equalsIgnoreCase(refTables.get(id))
                    && String.join("\n", key.columns()).equalsIgnoreCase(String.join("\n", columns.get(id))) && used.add(key.name())) {
                    names.put(id, key.name());
                }
            }
        }
        int number = 1;
        for (Integer id : columns.keySet()) {
            String baseName = "FK_" + tableName + "_" + refTables.get(id);
            while (!names.containsKey(id)) {
                String name = number == 1 ? baseName : baseName + "_" + number;
                if (used.add(name)) {
                    names.put(id, name);
                }
                number++;
            }
        }
        return names;
    }

    @NotNull
    @Override
    public GenericTableIndex createIndexImpl(
        @NotNull GenericTableBase table,
        boolean nonUnique,
        @Nullable String qualifier,
        long cardinality,
        @Nullable String indexName,
        @NotNull DBSIndexType indexType,
        boolean persisted
    ) {
        return new SQLiteTableIndex(table, nonUnique, qualifier, cardinality, indexName, indexType, persisted);
    }

    @Override
    public boolean isKeyIndex(@NotNull GenericTableIndex index) {
        return index.getName().startsWith(KEY_INDEX_PREFIX);
    }

    @Override
    public boolean supportsSequences(@NotNull GenericDataSource dataSource) {
        return true;
    }

    @Override
    public JDBCStatement prepareSequencesLoadStatement(@NotNull JDBCSession session, @NotNull GenericStructContainer container) throws SQLException {
        // The sqlite_sequence table is created and initialized automatically whenever a normal table that contains an AUTOINCREMENT column is created. Not earlier
        try {
            JDBCUtils.queryString(session, "SELECT 1 FROM " + getFullyQualifiedName(container, "sqlite_sequence"));
        } catch (SQLException e) {
            throw new SQLException("Error loading SQLite sequences. Probably sqlite_sequence info table doesn't exist yet. Please create table with AUTOINCREMENT column first.", e);
        }
        return session.prepareStatement("SELECT * FROM "  + getFullyQualifiedName(container, "sqlite_sequence"));
    }

    @Override
    public GenericSequence createSequenceImpl(@NotNull JDBCSession session, @NotNull GenericStructContainer container, @NotNull JDBCResultSet dbResult) {
        String name = JDBCUtils.safeGetString(dbResult, 1);
        if (CommonUtils.isEmpty(name)) {
            return null;
        }
        long value = JDBCUtils.safeGetLong(dbResult, 2);
        return new GenericSequence(container, name, null, value, 0, Long.MAX_VALUE, 1);
    }

    @Override
    public boolean handleSequenceCacheReadingError(Exception error) {
        if (error.getCause() instanceof SQLException) {
            log.debug("Error loading SQLite sequences.", error);
            return true;
        }
        return false;
    }

    @Override
    public GenericTableColumn createTableColumnImpl(
        @NotNull DBRProgressMonitor monitor,
        JDBCResultSet dbResult,
        @NotNull GenericTableBase table,
        String columnName,
        String typeName,
        int valueType,
        int sourceType,
        int ordinalPos,
        long columnSize,
        long charLength,
        Integer scale,
        Integer precision,
        int radix,
        boolean notNull,
        String remarks,
        String defaultValue,
        boolean autoIncrement,
        boolean autoGenerated
    ) {
        // Check for type length modifier
        Matcher matcher = TYPE_WITH_LENGTH_PATTERN.matcher(typeName);
        if (matcher.matches()) {
            typeName = matcher.group(1);
            columnSize = charLength = Integer.parseInt(matcher.group(2));
        } else if (dbResult != null && hasDeclaredLength(table, typeName, columnSize)) {
            charLength = columnSize;
        } else {
            columnSize = charLength = -1;
        }

        // The driver gives an empty name for a table's column without a type, and typeName has the default name then
        boolean untyped = dbResult != null && CommonUtils.isEmpty(JDBCUtils.safeGetString(dbResult, JDBCConstants.TYPE_NAME));
        if (dbResult != null && isUntypedViewColumn(dbResult.getSession(), table, columnName, typeName)) {
            untyped = true;
            typeName = getDefaultTypeName();
            DBSDataType dataType = table.getDataSource().getLocalDataType(typeName);
            if (dataType != null) {
                valueType = dataType.getTypeID();
            }
        }

        SQLiteTableColumn column = new SQLiteTableColumn(table, columnName, typeName, valueType, sourceType, ordinalPos, columnSize, charLength, scale, precision, radix, notNull, remarks, defaultValue, autoIncrement, autoGenerated);
        column.setKeepingValues(untyped || dbResult != null && table instanceof SQLiteTable sqliteTable && sqliteTable.isHasStrictTyping());
        return column;
    }

    /**
     * SQLite tells BLOB for a view's column that reads a column without a type. A statement on the view, which is only prepared,
     * tells the declared type of the column read. Without a table the column is an expression or a NULL, in a UNION after a
     * column that can be a real BLOB: that one stays a BLOB.
     */
    private static boolean isUntypedViewColumn(
        @NotNull JDBCSession session,
        @NotNull GenericTableBase table,
        @NotNull String columnName,
        @NotNull String typeName
    ) {
        if (!table.isView() || !SQLiteAffinity.BLOB.name().equalsIgnoreCase(typeName) || !SQLiteSQLDialect.isXerialDriver(table.getDataSource())) {
            return false;
        }
        String query = "SELECT " + DBUtils.getQuotedIdentifier(table.getDataSource(), columnName)
            + " FROM " + table.getFullyQualifiedName(DBPEvaluationContext.DML);
        try (JDBCPreparedStatement statement = session.prepareStatement(query)) {
            ResultSetMetaData column = statement.getMetaData();
            DBSDataType declaredType = table.getDataSource().getLocalDataType(column.getColumnTypeName(1));
            return !CommonUtils.isEmpty(column.getTableName(1))
                && declaredType != null && declaredType.getDataKind() != DBPDataKind.BINARY;
        } catch (SQLException e) {
            log.debug("Can't read the declared type of " + table.getName() + "." + columnName, e);
            return false;
        }
    }

    /**
     * The bundled driver takes the length out of the type's name and gives it as the size. What the drivers of LibSQL and
     * Cloudflare D1 give there is not known, and of the other types the number is no length (INT(5)) or has no meaning.
     */
    private static boolean hasDeclaredLength(@NotNull GenericTableBase table, @NotNull String typeName, long columnSize) {
        return columnSize > 0 && columnSize < DRIVER_NO_LENGTH && typeName.toUpperCase(Locale.ENGLISH).contains("CHAR")
            && SQLiteSQLDialect.isXerialDriver(table.getDataSource());
    }

    @NotNull
    protected String getFullyQualifiedName(@NotNull GenericStructContainer genericStructContainer, String value) {
        return value;
    }

    @NotNull
    @Override
    public GenericTableForeignKey createTableForeignKeyImpl(@NotNull GenericTableBase table, String name, @Nullable String remarks, DBSEntityReferrer referencedKey, DBSForeignKeyModifyRule deleteRule, DBSForeignKeyModifyRule updateRule, DBSForeignKeyDeferability deferability, boolean persisted) {
        return new SQLiteTableForeignKey(table, name, remarks, referencedKey, deleteRule, updateRule, deferability, persisted);
    }

    @Override
    public String getAutoIncrementClause(GenericTableColumn column) {
        if (column.isAutoIncrement()) {
            return "PRIMARY KEY AUTOINCREMENT";
        }
        return null;
    }

    @NotNull
    @Override
    protected String getDefaultTypeName() {
        return SQLiteAffinity.ANY.name();
    }

    @Override
    public boolean hasProcedureSupport() {
        return false;
    }
}
