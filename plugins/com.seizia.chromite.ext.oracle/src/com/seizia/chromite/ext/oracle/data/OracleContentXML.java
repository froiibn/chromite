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
package com.seizia.chromite.ext.oracle.data;

import com.seizia.chromite.ext.oracle.model.OracleConstants;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentXML;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.registry.driver.DriverUtils;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.code.NotNull;
import org.jkiss.utils.BeanUtils;

import java.sql.SQLException;
import java.sql.SQLXML;

/**
 * XML content
 * <p>
 * 변경 이력:
 * - 2026-12-28 Chromite: 바인딩을 {@link #bindXml} 하나로 모으고 바이트가 아니라 글로 XMLType을 만듦
 *   (작업 1055, docs/chromite/swing-grid-editing.md "Oracle의 XMLTYPE과 중첩 테이블")
 */
public class OracleContentXML extends JDBCContentXML {
    OracleContentXML(DBCExecutionContext executionContext, SQLXML xml)
    {
        super(executionContext, xml);
    }

    @Override
    protected OracleContentXML createNewContent()
    {
        return new OracleContentXML(executionContext, null);
    }

    @Override
    public void bindParameter(
        JDBCSession session,
        JDBCPreparedStatement preparedStatement,
        DBSTypedObject columnType,
        int paramIndex)
        throws DBCException
    {
        try {
            bindXml(session, preparedStatement, columnType, paramIndex, this);
        }
        catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    /**
     * Binds the text of a value as a new XMLType of the statement's connection. The one a row was read with belongs to its own
     * connection, and the driver doesn't take the wrapper around it (ORA-17004).
     */
    static void bindXml(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject columnType,
        int paramIndex,
        @NotNull DBDContent content
    ) throws DBCException, SQLException {
        String text = ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
        if (text == null) {
            statement.setNull(paramIndex, java.sql.Types.SQLXML, columnType.getTypeName());
        } else {
            statement.setObject(paramIndex, createXmlObject(session, text));
        }
    }

    /**
     * Takes the text, not its bytes: they would be read in the encoding the XML declaration names.
     */
    static Object createXmlObject(@NotNull JDBCSession session, @NotNull String text) throws DBCException
    {
        try {
            return BeanUtils.invokeStaticMethod(
                DriverUtils.getDriverClass(session.getExecutionContext().getDataSource(), OracleConstants.XMLTYPE_CLASS_NAME),
                "createXML",
                new Class[] {java.sql.Connection.class, String.class},
                new Object[] {session.getOriginal(), text});
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        } catch (Throwable e) {
            throw new DBCException("Internal error when creating XMLType", e, session.getExecutionContext());
        }
    }

/*
    @Override
    protected XMLType createNewOracleObject(Connection connection) throws DBCException, IOException, SQLException
    {
        final InputStream contentStream = storage.getContentStream();
        try {
            return XMLType.createXML(connection, contentStream);
        } finally {
            ContentUtils.close(contentStream);
        }
    }

    @Override
    protected DBDContentStorage makeStorageFromOpaque(DBRProgressMonitor monitor, XMLType opaque) throws DBCException
    {
        long contentLength = opaque.getLength();
        if (contentLength < 4000) {
            try {
                return new StringContentStorage(opaque.getStringVal());
            } catch (SQLException e) {
                throw new DBCException(e);
            }
        } else {
            // Create new local storage
            IFile tempFile;
            try {
                tempFile = ContentUtils.createTempContentFile(monitor, "opaque" + opaque.hashCode());
            }
            catch (IOException e) {
                throw new DBCException(e);
            }
            try {
                ContentUtils.copyReaderToFile(monitor, opaque.getClobVal().getCharacterStream(), contentLength, null, tempFile);
            } catch (Exception e) {
                ContentUtils.deleteTempFile(monitor, tempFile);
                throw new DBCException(e);
            }
            return new TemporaryContentStorage(tempFile);
        }
    }
*/
}
