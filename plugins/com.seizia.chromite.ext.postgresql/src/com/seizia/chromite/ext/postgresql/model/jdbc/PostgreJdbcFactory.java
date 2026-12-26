/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.postgresql.model.jdbc;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSetMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCStatement;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCFactoryDefault;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCResultSetMetaDataImpl;

import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * PostgreJdbcFactory
 *
 * 변경 이력:
 * - 2026-12-26 Chromite: {@link #createResultSet}: a refcursor is read as its name; the driver would read and close the user's
 *   cursor (task 763, docs/chromite/swing-value-editors.md "PostgreSQL 커서")
 */
public class PostgreJdbcFactory extends JDBCFactoryDefault
{
    @NotNull
    @Override
    public JDBCResultSet createResultSet(
        @NotNull JDBCSession session,
        @NotNull JDBCStatement statement,
        @NotNull ResultSet original,
        boolean disableLogging
    ) throws SQLException {
        return new PostgreResultSetImpl(session, statement, original, disableLogging);
    }

    @Override
    public JDBCResultSetMetaData createResultSetMetaData(@NotNull JDBCResultSet resultSet) throws SQLException {
        if (resultSet.getSession().getDataSource().isDriverVersionAtLeast(9, 0)) {
            // Only for real PG driver
            return new PostgreResultSetMetaDataImpl(resultSet);
        } else {
            return new JDBCResultSetMetaDataImpl(resultSet);
        }
    }
}
