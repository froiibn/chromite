/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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

package com.seizia.chromite.ext.iotdb.model.meta;

import org.jkiss.code.NotNull;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;

import java.sql.SQLException;
import java.util.Map;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 변경 이력:
 * - 2026-12-30 Chromite: 테이블의 DDL을 읽는 문장이 이름을 패턴이 아니라 따옴표로 싼 값과 식별자로 씀 (작업 1119, docs/chromite/model-fixes.md "패턴으로 읽히는 이름")
 * - 2027-01-02 Chromite: {@code show tables details}의 TTL도 그 테이블의 것. DROP TABLE의 이름을 CREATE TABLE의 이름과 같게 씀 (작업 1382, 같은 문서 같은 절)
 * - 2027-01-02 Chromite: DDL의 열 이름도 필요하면 따옴표로 쌈 (작업 1382, 같은 문서 같은 절)
 */
public class IoTDBTableMetaModel extends GenericMetaModel {

    private static final Log log = Log.getLog(IoTDBTableMetaModel.class);

    private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private static final String[] allIotdbTableSQLKeywords = {
        "ALTER",
        "AND",
        "AS",
        "BETWEEN",
        "BY",
        "CASE",
        "CAST",
        "CONSTRAINT",
        "CREATE",
        "CROSS",
        "CUBE",
        "CURRENT_CATALOG",
        "CURRENT_DATE",
        "CURRENT_ROLE",
        "CURRENT_SCHEMA",
        "CURRENT_TIME",
        "CURRENT_TIMESTAMP",
        "CURRENT_USER",
        "DEALLOCATE",
        "DELETE",
        "DESCRIBE",
        "DISTINCT",
        "DROP",
        "ELSE",
        "END",
        "ESCAPE",
        "EXCEPT",
        "EXISTS",
        "EXTRACT",
        "FALSE",
        "FOR",
        "FROM",
        "FULL",
        "GROUP",
        "GROUPING",
        "HAVING",
        "IN",
        "INNER",
        "INSERT",
        "INTERSECT",
        "INTO",
        "IS",
        "JOIN",
        "JSON_ARRAY",
        "JSON_EXISTS",
        "JSON_OBJECT",
        "JSON_QUERY",
        "JSON_TABLE",
        "JSON_VALUE",
        "LEFT",
        "LIKE",
        "LISTAGG",
        "LOCALTIME",
        "LOCALTIMESTAMP",
        "NATURAL",
        "NORMALIZE",
        "NOT",
        "NULL",
        "ON",
        "OR",
        "ORDER",
        "OUTER",
        "PREPARE",
        "RECURSIVE",
        "RIGHT",
        "ROLLUP",
        "SELECT",
        "SKIP",
        "TABLE",
        "THEN",
        "TRIM",
        "TRUE",
        "UESCAPE",
        "UNION",
        "UNNEST",
        "USING",
        "VALUES",
        "WHEN",
        "WHERE",
        "WITH",
        "FILL"
    };

    private String quoteKeyword(String name) {
        String quotedName = name;
        for (String keyword : allIotdbTableSQLKeywords) {
            if (name.equalsIgnoreCase(keyword)) {
                quotedName = "\"" + name + "\"";
                break;
            }
        }
        return quotedName;
    }

    /**
     * The dialect doesn't decide whether to quote: it knows TIME as a type and would quote the time column every table has.
     */
    @NotNull
    private String quoteColumnName(@NotNull GenericTableBase table, @NotNull String name) {
        return PLAIN_NAME.matcher(name).matches() ? quoteKeyword(name) : DBUtils.getQuotedIdentifier(table.getDataSource(), name, true, true);
    }

    private String getTTL(DBRProgressMonitor monitor,
                          GenericTableBase sourceObject,
                          String databaseName) {
        String ttl = "";

        try (JDBCSession session = DBUtils.openMetaSession(monitor, (DBSObject) sourceObject, "Get IoTDB table details")) {
            String sql = String.format("select * from information_schema.tables where database = %s and table_name = %s",
                SQLUtils.quoteString(sourceObject, databaseName), SQLUtils.quoteString(sourceObject, sourceObject.getName()));
            try (JDBCStatement stmt = session.createStatement()) {
                try (JDBCResultSet rs = stmt.executeQuery(sql)) {
                    if (rs != null && rs.next()) {
                        ttl = rs.getString("ttl(ms)");
                    }
                }
            }
        } catch (Exception e) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, (DBSObject) sourceObject, "Get IoTDB table details")) {
                String sql = String.format("show tables details from %s", DBUtils.getQuotedIdentifier(((DBSEntity)sourceObject).getDataSource(), databaseName, true, true));
                try (JDBCStatement stmt = session.createStatement()) {
                    try (JDBCResultSet rs = stmt.executeQuery(sql)) {
                        while (rs != null && rs.next()) {
                            if (sourceObject.getName().equals(rs.getString("TableName"))) {
                                ttl = rs.getString("TTL(ms)");
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e1) {
                log.error("Error executing sql", e1);
            }
        }

        if (ttl.equals("INF")) {
            ttl = SQLUtils.quoteString(sourceObject, "INF");
        }

        return ttl;
    }

    private String getTableDDLInfoWithISPrivilege(JDBCSession session,
                                                  GenericTableBase sourceObject,
                                                  String databaseName,
                                                  String insertTableName,
                                                  String ttl) throws SQLException {
        String sql = String.format(
                "select * from information_schema.columns where database = %s and table_name = %s",
                SQLUtils.quoteString(sourceObject, databaseName), SQLUtils.quoteString(sourceObject, sourceObject.getName()));
        return getTableDDLWithSQL(session, sourceObject, insertTableName, ttl, sql, List.of("column_name", "datatype", "category", "comment"));
    }

    private String getTableDDLInfoWithoutISPrivilege(JDBCSession session,
                                                     GenericTableBase sourceObject,
                                                     String databaseName,
                                                     String insertTableName,
                                                     String ttl) throws SQLException {
        String sql = String.format("desc %s.%s details",
                DBUtils.getQuotedIdentifier(sourceObject.getDataSource(), databaseName, true, true),
                DBUtils.getQuotedIdentifier(sourceObject.getDataSource(), sourceObject.getName(), true, true));
        return getTableDDLWithSQL(session, sourceObject, insertTableName, ttl, sql, List.of("ColumnName", "DataType", "Category", "Comment"));
    }

    @NotNull
    private String getTableDDLWithSQL(
            @NotNull JDBCSession session,
            @NotNull GenericTableBase sourceObject,
            @NotNull String insertTableName,
            @NotNull String ttl,
            @NotNull String sql,
            @NotNull List<String> columnTitles) throws SQLException {
        StringBuilder toAppend = new StringBuilder(200);
        try (JDBCStatement stmt = session.createStatement()) {
            try (JDBCResultSet rs = stmt.executeQuery(sql)) {
                toAppend.append("CREATE TABLE ").append(insertTableName).append(" (\n");
                boolean hasColumn = false;
                while (rs.next()) {
                    hasColumn = true;
                    toAppend.append("\t").append(quoteColumnName(sourceObject, rs.getString(columnTitles.get(0)))).append(" ");
                    toAppend.append(rs.getString(columnTitles.get(1))).append(" ");
                    toAppend.append(rs.getString(columnTitles.get(2)));
                    String columnComment = rs.getString(columnTitles.get(3));
                    if (columnComment != null && !columnComment.isEmpty()) {
                        toAppend.append(" COMMENT ").append(SQLUtils.quoteString(sourceObject, columnComment)).append("");
                    }
                    toAppend.append(",\n");
                }
                if (hasColumn) {
                    toAppend.setLength(toAppend.length() - 2);
                }
                String tableComment = sourceObject.getDescription();
                toAppend.append("\n) ");
                if (tableComment != null && !tableComment.isEmpty()) {
                    toAppend.append("COMMENT ").append(SQLUtils.quoteString(sourceObject, tableComment)).append(" ");
                }
                toAppend.append("WITH (TTL=").append(ttl).append(");");
            }
        }
        return toAppend.toString();
    }

    /**
     * Get DDL for IoTDB table.
     *
     * @param monitor to create session or to read metadata
     * @param sourceObject source object with required name and parents info
     * @param options for generated DDL
     *
     * @return "test" for temporary
     */
    @Override
    public String getTableDDL(@NotNull DBRProgressMonitor monitor,
                              @NotNull GenericTableBase sourceObject,
                              @NotNull Map<String, Object> options) {

        String databaseName = ((DBSEntity) sourceObject).getParentObject().getName();
        String tableName = ((DBSEntity) sourceObject).getName();
        String insertTableName = DBUtils.getQuotedIdentifier(sourceObject.getDataSource(), quoteKeyword(tableName));

        StringBuilder ddl = new StringBuilder(200);
        ddl.append("DROP TABLE IF EXISTS ").append(insertTableName).append(";\n\n");
        String ttl = getTTL(monitor, sourceObject, databaseName);
        String toAppend = "";

        try (JDBCSession session = DBUtils.openMetaSession(monitor, (DBSObject) sourceObject, "Get IoTDB table column details")) {
            toAppend = getTableDDLInfoWithISPrivilege(session, sourceObject, databaseName, insertTableName, ttl);
        } catch (Exception e) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, (DBSObject) sourceObject, "Get IoTDB table column details")) {
                toAppend = getTableDDLInfoWithoutISPrivilege(session, sourceObject, databaseName, insertTableName, ttl);
            } catch (Exception e1) {
                log.error("Error executing sql", e1);
            }
        }

        ddl.append(toAppend);
        return ddl.toString();
    }

    /**
     * Check if object names should be trimmed.
     *
     * @return true to trim extra spaces around columns, tables, objects names
     */
    @Override
    public boolean isTrimObjectNames() {
        return true;
    }
}
