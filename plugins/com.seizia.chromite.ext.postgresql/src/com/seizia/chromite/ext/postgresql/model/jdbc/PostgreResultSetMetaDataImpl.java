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
package com.seizia.chromite.ext.postgresql.model.jdbc;

import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.ext.postgresql.model.PostgreDataSource;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetMetaDataImpl;

import java.lang.reflect.InvocationTargetException;
import java.sql.SQLException;
import java.sql.Types;

/**
 * PostgreResultSetMetaDataImpl
 *
 * 변경 이력:
 * - 2027-01-02 드라이버가 2047로 주는 음수의 소수 자리를 바로잡음({@link #getScale}) (작업 1422, docs/chromite/postgresql-negative-scale.md)
 * - 2027-01-02 결과 열이 테이블의 어느 열인지도 드라이버에서 읽음 (작업 1027, docs/chromite/swing-grid-editing.md
 *   "PostgreSQL이 알려 주는 열")
 */
public class PostgreResultSetMetaDataImpl extends JDBCResultSetMetaDataImpl
{

    public PostgreResultSetMetaDataImpl(JDBCResultSet resultSet) throws SQLException {
        super(resultSet);
    }

    @Override
    protected JDBCColumnMetaData createColumnMetaDataImpl(int index) throws SQLException {
        return resultSet.getSession().getDataSource() instanceof PostgreDataSource dataSource
            && dataSource.getServerType().supportsBaseColumnsInResults()
            ? new PostgreColumnMetaData(this, index) : super.createColumnMetaDataImpl(index);
    }

    /**
     * Always return current instance as catalog name
     */
    @Override
    public String getCatalogName(int column) throws SQLException {
        return resultSet.getSession().getExecutionContext().getOwnerInstance().getName();
    }

    @Override
    public int getScale(int column) throws SQLException {
        int scale = super.getScale(column);
        int type = getColumnType(column);
        return type == Types.NUMERIC || type == Types.ARRAY ? PostgreUtils.getNumericScale(scale) : scale;
    }

    @Override
    public String getSchemaName(int column) throws SQLException {
        String schemaName;
        try {
            schemaName = (String)original.getClass().getMethod("getBaseSchemaName", Integer.TYPE).invoke(original, column);
        } catch (InvocationTargetException e) {
            throw new SQLException("Error getting schema name", e.getTargetException());
        } catch (Exception e) {
            throw new SQLException("Error getting schema name", e);
        }
        return JDBCUtils.normalizeIdentifier(schemaName);
    }

    @Override
    public String getTableName(int column) throws SQLException {
        String tableName;
        try {
            tableName = (String)original.getClass().getMethod("getBaseTableName", Integer.TYPE).invoke(original, column);
        } catch (InvocationTargetException e) {
            throw new SQLException("Error getting table name", e.getTargetException());
        } catch (Exception e) {
            throw new SQLException("Error getting table name", e);
        }
        return JDBCUtils.normalizeIdentifier(tableName);
    }

    /**
     * Name of the column in the table of {@link #getTableName}, empty when the result column is no table column.
     */
    String getBaseColumnName(int column) throws SQLException {
        try {
            return (String) original.getClass().getMethod("getBaseColumnName", Integer.TYPE).invoke(original, column);
        } catch (InvocationTargetException e) {
            throw new SQLException("Error getting base column name", e.getTargetException());
        } catch (Exception e) {
            throw new SQLException("Error getting base column name", e);
        }
    }
}
