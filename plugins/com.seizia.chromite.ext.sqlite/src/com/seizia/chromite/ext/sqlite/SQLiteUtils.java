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

package com.seizia.chromite.ext.sqlite;

import org.jkiss.api.CompositeObjectId;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.ext.generic.model.GenericSchema;
import com.seizia.chromite.ext.generic.model.GenericTableBase;
import com.seizia.chromite.ext.generic.model.GenericTableForeignKey;
import com.seizia.chromite.ext.sqlite.model.SQLiteObjectType;
import com.seizia.chromite.ext.sqlite.model.SQLiteTable;
import com.seizia.chromite.ext.sqlite.edit.SQLiteTableManager;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;

/**
 * SQLiteUtils
 * <p>
 * 설계: 표·뷰·트리거·인덱스의 정의는 SQLite가 {@code sqlite_master}에 둔 글이다({@link #readMasterDefinition}). 읽기 오류와, 이름으로 찾은
 * 개체의 행이 없는 것(목록을 읽은 뒤 다른 연결이 지운 개체)은 오류로 올린다. 전에는 오류를 디버그 로그에만 남기고 {@code null}을, 행이 없으면
 * 빈 글을 돌려주어 DDL 탭이 오류 없이 비었다. SQLite가 행을 두지 않는 자기 스키마 표({@code sqlite_schema} 등)는 정의가 정말 없으므로 전처럼
 * 빈 글이다.
 * <p>
 * 변경 이력:
 * - 2026-12-16 {@link #makeRecreateTableCommand}: 외래 키 변경만 테이블 다시 만들기를 쓰고(열 삭제는 DROP COLUMN), 그 외래 키와 추가·삭제를
 *   함께 넘김(결함 430, docs/chromite/swing-table-designer.md "SQLite 테이블 다시 만들기")
 * - 2026-12-20 {@link #readMasterDefinition}: 읽기 오류를 올리고, 이름으로 찾은 개체의 행이 없으면 "definition not found" 오류
 *   (결함 541, docs/chromite/table-ddl-read-errors.md "SQLite 정의")
 */
public class SQLiteUtils {

    public static final CompositeObjectId DRIVER_REFERENCE = new CompositeObjectId("sqlite", "sqlite_jdbc");
    // SQLite reserves names with this prefix (any letter case) for its own objects
    private static final String INTERNAL_NAME_PREFIX = "sqlite_";


    /**
     * Reads the SQL text SQLite keeps for objects of the table in {@code sqlite_master} (and {@code sqlite_temp_master}).
     *
     * @param sourceObjectName the object's name, or null for every object of the type on the table (the table's indexes)
     * @return the objects' texts, each ending with {@code ;}; empty when the rows have no text (indexes SQLite makes for
     * {@code UNIQUE} and {@code PRIMARY KEY}), when a table has no index, or for an internal object without a row
     * @throws DBException a read error, or no row for a named object (another connection dropped it since the list was read)
     */
    @NotNull
    public static String readMasterDefinition(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject sourceObject,
        @NotNull SQLiteObjectType objectType,
        @Nullable String sourceObjectName,
        @NotNull GenericTableBase table
    ) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, sourceObject, "Load SQLite description")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT sql FROM " + (sourceObject.getParentObject() instanceof GenericSchema ?
                                      DBUtils.getQuotedIdentifier(sourceObject.getParentObject()) + "." : "")
                    + "sqlite_master WHERE type=? AND tbl_name=?" + (sourceObjectName != null ? " AND name=?" : "")
                    + "\n" + "UNION ALL\n" + "SELECT sql FROM "
                    + "sqlite_temp_master WHERE type=? AND tbl_name=?" + (sourceObjectName != null ? " AND name=?" : "")
                    + "\n"))
            {
                int paramIndex = 1;
                dbStat.setString(paramIndex++, objectType.name());
                dbStat.setString(paramIndex++, table.getName());
                if (sourceObjectName != null) {
                    dbStat.setString(paramIndex++, sourceObjectName);
                }
                dbStat.setString(paramIndex++, objectType.name());
                dbStat.setString(paramIndex++, table.getName());
                if (sourceObjectName != null) {
                    dbStat.setString(paramIndex++, sourceObjectName);
                }
                try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                    StringBuilder sql = new StringBuilder();
                    boolean found = false;
                    while (resultSet.next()) {
                        found = true;
                        String ddl = resultSet.getString(1);
                        if (ddl != null) {
                            sql.append(ddl);
                            sql.append(";\n");
                        }
                    }
                    // SQLite keeps no row for its schema tables (sqlite_schema, sqlite_temp_schema and their sqlite_master
                    // names): their definition is really absent. Other objects cannot have such a name (it is reserved), so for
                    // them no row means the object is gone
                    if (!found && sourceObjectName != null && !isInternalName(sourceObjectName)) {
                        throw new DBException(CommonUtils.capitalizeWord(objectType.name()) + " "
                            + DBUtils.getQuotedIdentifier(sourceObject) + " definition not found");
                    }
                    return sql.toString();
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, sourceObject.getDataSource());
        }
    }

    /**
     * True for a name SQLite reserves for its own objects: it refuses to create a table, view, index or trigger whose name
     * starts with {@code sqlite_} in any letter case.
     */
    private static boolean isInternalName(@NotNull String name) {
        return name.regionMatches(true, 0, INTERNAL_NAME_PREFIX, 0, INTERNAL_NAME_PREFIX.length());
    }

    /**
     * Puts a foreign key change of a saved table into the table's rebuild command ({@link SQLiteTableManager#addRecreateCommand}).
     *
     * @param created true for a new foreign key, false for a deleted one
     */
    public static void makeRecreateTableCommand(@NotNull DBECommandContext commandContext, @NotNull SQLiteTable table, @NotNull DBECommand<?> sourceCommand,
                                                @NotNull GenericTableForeignKey foreignKey, boolean created) {
        if (DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(table.getClass()) instanceof SQLiteTableManager tableManager) {
            tableManager.addRecreateCommand(commandContext, table, sourceCommand, foreignKey, created);
        }
    }
}
