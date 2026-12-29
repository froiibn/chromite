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
package com.seizia.chromite.ext.mssql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.model.SQLServerExternalTable;
import com.seizia.chromite.ext.mssql.model.SQLServerSchema;
import com.seizia.chromite.ext.mssql.model.SQLServerTableColumn;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.utils.CommonUtils;

import java.util.Map;

/**
 * SQL Server external table manager
 *
 * 설계: 외부 테이블의 {@code WITH (LOCATION, DATA_SOURCE, FILE_FORMAT)}은 테이블의 일부다. 읽지 못하면 일반 테이블처럼 보이는 DDL을 쓰지
 * 않고 키의 열을 읽지 못할 때처럼 오류로 멈춘다({@code SQLObjectEditor.ColumnsReadException}).
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 외부 테이블 정보를 읽지 못하면 DDL이 오류로 멈춤. 오류를 로그에만 남기고 {@code WITH (…)} 없이 썼다
 *   (결함 516, docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class SQLServerExternalTableManager extends SQLServerBaseTableManager<SQLServerExternalTable> {

    // What can't be read, in the error that stops the declaration
    private static final String EXTERNAL_OPTIONS = "external table options"; //$NON-NLS-1$

    private static final Class<? extends DBSObject>[] CHILD_TYPES = CommonUtils.array(
        SQLServerTableColumn.class);

    @NotNull
    @Override
    protected SQLServerExternalTable createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        final SQLServerSchema schema = (SQLServerSchema) container;
        final SQLServerExternalTable table = new SQLServerExternalTable(schema);
        setNewObjectName(monitor, schema, table);
        return table;
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return false;
    }

    @Override
    protected void appendTableModifiers(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerExternalTable table,
        @NotNull NestedObjectCommand tableProps,
        @NotNull  StringBuilder ddl,
        boolean alter,
        @NotNull Map<String, Object> options
    ) {
        try {
            String delimiter = getDelimiter(options);
            String indent = delimiter.equals(" ") ? "" : "\t";
            final SQLServerExternalTable.AdditionalInfo info = table.getAdditionalInfo(monitor);
            ddl.append(" WITH (");

            if (CommonUtils.isNotEmpty(info.getExternalLocation())) {
                ddl.append(delimiter)
                    .append(indent).append("LOCATION = ")
                    .append(SQLUtils.quoteString(table, info.getExternalLocation()))
                    .append(",");
            }

            ddl.append(delimiter)
                .append(indent).append("DATA_SOURCE = ")
                .append(table.getDataSource().getSQLDialect().getQuotedObjectName(info.getExternalDataSource()));

            if (CommonUtils.isNotEmpty(info.getExternalFileFormat())) {
                ddl.append(",")
                    .append(delimiter)
                    .append(indent).append("FILE_FORMAT = ")
                    .append(SQLUtils.quoteString(table, info.getExternalFileFormat()));
            }

            ddl.append(delimiter).append(")");
        } catch (DBCException e) {
            // Without them the table would look complete as a plain one: the declaration stops instead, as for a key's columns
            throw SQLObjectEditor.ColumnsReadException.carry(EXTERNAL_OPTIONS, table, e);
        }
    }

    @Override
    public void renameObject(@NotNull DBECommandContext commandContext, @NotNull SQLServerExternalTable object, @NotNull Map<String, Object> options, @NotNull String newName) throws DBException {
        processObjectRename(commandContext, object, options, newName);
    }

    @NotNull
    @Override
    public Class<? extends DBSObject>[] getChildTypes() {
        return CHILD_TYPES;
    }

    @Override
    protected String getCreateTableType(SQLServerExternalTable table) {
        return "EXTERNAL TABLE";
    }
}
