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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDInsertReplaceMethod;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.rdb.DBSTable;

import java.sql.SQLException;

/**
 * An INSERT that leaves out the rows whose key exists, by the hint IGNORE_ROW_ON_DUPKEY_INDEX.
 *
 * 설계: 힌트는 고유 인덱스 하나를 이름으로 받는다. 그 이름은 제약조건의 이름과 다를 수 있어, 문장을 만들 때마다 서버에 묻는다. 인덱스가 다른
 * 스키마에 있어도 스키마 없이 쓴다: 스키마를 붙이면 서버가 힌트를 오류 없이 버린다. 중복된 행을 뺄 수 없으면 보통 INSERT를 대신 쓰지 않고 이유를 알린다.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 행을 오류 없이 빼는 변형임을 알림 (작업 919, docs/chromite/swing-data-transfer.md "INSERT 변형이 넣지 않은 행")
 * - 2026-12-30 Chromite: 이름에 {@code *}{@code /}가 있으면 힌트를 쓰지 않음. 힌트가 이름 안에서 끝났다 (작업 1324,
 *   docs/chromite/script-comments.md)
 * - 2026-12-30 Chromite: 힌트의 이름을 필요하면 따옴표로 쌈. 서버가 힌트를 버려 중복 키에서 오류가 났다 (작업 1334,
 *   docs/chromite/quoted-names.md)
 * - 2026-12-30 Chromite: 제약조건의 이름 대신 서버가 말하는 인덱스를 씀. 이름이 다르면 모든 INSERT가 ORA-38913으로 실패했다. 뺄 수 없는 키는
 *   이유와 함께 거절하고, 기본 키가 없으면 하나뿐인 고유 인덱스를 씀. 행은 하나씩 보냄: 일괄 처리에서는 서버가 연결을 끊었다 (작업 1342, docs/chromite/swing-data-transfer.md
 *   "INSERT 변형이 넣지 않은 행")
 */
public class OracleInsertReplaceMethodIgnore implements DBDInsertReplaceMethod {
    @Nullable
    @Override
    public String getOpeningClause(@NotNull DBRProgressMonitor monitor, @NotNull DBSTable table) throws DBException {
        String index = table instanceof OracleTableBase oracleTable ? readKeyIndex(monitor, oracleTable) : null;
        if (index == null) {
            // No key: no row can be a duplicate
            return "INSERT INTO";
        }
        if (table.getName().contains(SQLConstants.ML_COMMENT_END) || index.contains(SQLConstants.ML_COMMENT_END)) {
            // The hint would end inside the name, and the rest of the name would be SQL of the statement
            throw cannotLeaveOut(table, "the name of the table or of its index " + index + " can't be written in a hint");
        }
        return "INSERT /*+ IGNORE_ROW_ON_DUPKEY_INDEX(" + DBUtils.getQuotedIdentifier(table) + ", " +
            DBUtils.getQuotedIdentifier(table.getDataSource(), index) + ") */ INTO";
    }

    /**
     * The unique index that enforces the primary key, or the only unique index of a table without a primary key.
     *
     * @return null if the table has neither
     * @throws DBException if the table has a key whose duplicate rows the hint can't leave out
     */
    @Nullable
    private static String readKeyIndex(@NotNull DBRProgressMonitor monitor, @NotNull OracleTableBase table) throws DBException {
        OracleDataSource dataSource = table.getDataSource();
        String constraints = OracleUtils.getAdminAllViewPrefix(monitor, dataSource, "CONSTRAINTS");
        String indexes = OracleUtils.getAdminAllViewPrefix(monitor, dataSource, "INDEXES");
        try (JDBCSession session = DBUtils.openMetaSession(monitor, table, "Read the index of the key")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT c.CONSTRAINT_NAME, c.INDEX_NAME, i.UNIQUENESS\n" +
                "FROM " + constraints + " c\n" +
                "LEFT JOIN " + indexes + " i ON i.OWNER = c.INDEX_OWNER AND i.INDEX_NAME = c.INDEX_NAME\n" +
                "WHERE c.OWNER = ? AND c.TABLE_NAME = ? AND c.CONSTRAINT_TYPE = 'P'")) {
                dbStat.setString(1, table.getSchema().getName());
                dbStat.setString(2, table.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        String key = dbResult.getString(1);
                        String index = dbResult.getString(2);
                        if (index == null) {
                            throw cannotLeaveOut(table, "its primary key " + key + " is disabled");
                        }
                        if (!"UNIQUE".equals(dbResult.getString(3))) {
                            throw cannotLeaveOut(table, "the index " + index + " of its primary key " + key + " isn't unique");
                        }
                        return index;
                    }
                }
            }
            // The index of a LOB column is unique too, but isn't a key
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT i.INDEX_NAME FROM " + indexes + " i\n" +
                "WHERE i.TABLE_OWNER = ? AND i.TABLE_NAME = ? AND i.UNIQUENESS = 'UNIQUE' AND i.INDEX_TYPE <> 'LOB'")) {
                dbStat.setString(1, table.getSchema().getName());
                dbStat.setString(2, table.getName());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    String index = dbResult.next() ? dbResult.getString(1) : null;
                    if (index != null && dbResult.next()) {
                        throw cannotLeaveOut(table, "it has no primary key and several unique indexes, and Oracle takes only one");
                    }
                    return index;
                }
            }
        } catch (SQLException e) {
            throw new DBException("Can't read the index of the key of table " + table.getName(), e);
        }
    }

    @NotNull
    private static DBException cannotLeaveOut(@NotNull DBSTable table, @NotNull String reason) {
        return new DBException("Oracle can't leave out duplicate rows of table " +
            DBUtils.getObjectFullName(table, DBPEvaluationContext.UI) + ": " + reason);
    }

    @Nullable
    @Override
    public String getTrailingClause(@NotNull DBRProgressMonitor monitor, @NotNull DBSTable table, @NotNull DBSAttributeBase[] attributes) {
        return null;
    }

    @Override
    public boolean isLeavingRowsOut() {
        return true;
    }

    /**
     * The server ends the session with an internal error when a row of a JDBC batch is left out by the hint.
     */
    @Override
    public boolean isBatchSupported() {
        return false;
    }
}
