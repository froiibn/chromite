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
package com.seizia.chromite.model.impl.sql.edit.struct;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.struct.AbstractTableConstraint;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSTableColumn;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;

import java.util.List;
import java.util.Map;

/**
 * Keys that go into CREATE TABLE
 * <p>
 * 설계: ALTER TABLE로 키를 더할 수 없는 데이터베이스(SQLite, Hive, Databricks, CUBRID 샤드)에서는 새 테이블의 키를 같은 명령 컨텍스트에서
 * 만들어 테이블 관리자({@link SQLTableManager})가 CREATE TABLE 안에 쓰게 한다. 테이블을 만드는 도구마다 이 규칙을 따로 두면 서로 달라지므로
 * 판단({@link #isRequired})과 만들기({@link #createKey})를 여기 한 곳에 둔다. 데이터베이스 이름이 아니라 방언의 답을 본다.
 * <p>
 * 변경 이력:
 * - 2026-12-26 최초 작성: 테이블 복사({@code DatabaseTransferUtils}, 결함 729)의 규칙을 옮겨 Schema Compare와 함께 씀
 *   (결함 731, docs/chromite/schema-compare.md "ALTER TABLE이 없는 대상의 키")
 */
public final class SQLCreateTableKeys {

    private SQLCreateTableKeys() {
    }

    /**
     * Whether the tables of the data source take their keys in CREATE TABLE only.
     */
    public static boolean isRequired(@NotNull DBPDataSource dataSource) {
        return !dataSource.getSQLDialect().supportsAlterTableStatement();
    }

    /**
     * Makes a key of a new table in the table's command context: the table's create command takes it into CREATE TABLE.
     */
    public static void createKey(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext commandContext,
        @NotNull SQLObjectEditor<DBSEntityConstraint, ?> keyManager,
        @NotNull DBSEntity table,
        @NotNull DBSEntityConstraintType type,
        @NotNull String name,
        @NotNull List<? extends DBSEntityAttribute> columns,
        @NotNull Map<String, Object> options
    ) throws DBException {
        DBSEntityConstraint key = keyManager.createNewObject(monitor, commandContext, table, null, options);
        if (!(key instanceof AbstractTableConstraint<?, ?> tableKey)) {
            throw new DBException("Key columns cannot be set for " + (key == null ? null : key.getClass().getName()));
        }
        tableKey.setConstraintType(type);
        tableKey.setName(name);
        for (DBSEntityAttribute column : columns) {
            tableKey.addAttributeReference((DBSTableColumn) column);
        }
    }
}
