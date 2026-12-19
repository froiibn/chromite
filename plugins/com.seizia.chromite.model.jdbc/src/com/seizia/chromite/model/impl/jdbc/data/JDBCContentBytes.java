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
package com.seizia.chromite.model.impl.jdbc.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDContentCached;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.MimeTypes;

import java.io.*;
import java.sql.SQLException;
import java.util.Arrays;

/**
 * JDBCContentBytes
 *
 * 설계: 글자로 만드는 값({@link #JDBCContentBytes(DBCExecutionContext, String)})은 이진 표시 형식이 글자를 읽는다. 형식에 맞지 않는
 * 글자(16진수 형식의 {@code 0x12G4}, 홀수 개의 숫자)는 {@link DBCException}이다. 숫자·날짜 같은 다른 형식의 잘못된 글자처럼 결과 표의
 * 열 필터 팝업, 칸 값 설정, 데이터 가져오기가 이미 값의 오류로 알리는 예외이기 때문이다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 형식의 {@link IllegalArgumentException}을 {@link DBCException}으로 알림. 전에는 형식이 아닌 글자도 다른 바이트로
 *   읽혔다(결함 492, docs/chromite/swing-grid-column-filters.md "이진 값")
 *
 * @author Serge Rider
 */
public class JDBCContentBytes extends JDBCContentAbstract implements DBDContentStorage, DBDContentCached {

    private static final Log log = Log.getLog(JDBCContentBytes.class);

    private final byte[] originalData;
    private byte[] data;

    public JDBCContentBytes(DBCExecutionContext executionContext) {
        super(executionContext);
        this.data = this.originalData = null;
    }

    public JDBCContentBytes(DBCExecutionContext executionContext, byte[] data) {
        super(executionContext);
        this.data = this.originalData = data;
    }

    /**
     * @throws DBCException the text is not of the data source's binary format
     */
    public JDBCContentBytes(DBCExecutionContext executionContext, String data) throws DBCException {
        super(executionContext);
        byte[] bytes;
        try {
            bytes = DBValueFormatting.getBinaryPresentation(executionContext.getDataSource()).toBytes(data);
        } catch (IllegalArgumentException e) {
            throw new DBCException(e.getMessage(), e);
        }
        this.data = this.originalData = bytes;
    }

    private JDBCContentBytes(JDBCContentBytes copyFrom) {
        super(copyFrom);
        this.originalData = copyFrom.originalData;
        this.data = copyFrom.data;
    }

    @NotNull
    @Override
    public InputStream getContentStream() {
        if (data == null) {
            return new ByteArrayInputStream(new byte[0]);
        } else {
            return new ByteArrayInputStream(data);
        }
    }

    @NotNull
    @Override
    public Reader getContentReader() {
        return new InputStreamReader(
            getContentStream());
    }

    @Override
    public long getContentLength() {
        if (data == null) {
            return 0;
        }
        return data.length;
    }

    @NotNull
    @Override
    public String getCharset()
    {
        return DBValueFormatting.getDefaultBinaryFileEncoding(executionContext.getDataSource());
    }

    @NotNull
    @Override
    public JDBCContentBytes cloneStorage(@NotNull DBRProgressMonitor monitor) {
        return cloneValue(monitor);
    }

    @NotNull
    @Override
    public String getContentType()
    {
        return MimeTypes.OCTET_STREAM;
    }

    @Override
    public DBDContentStorage getContents(@NotNull DBRProgressMonitor monitor)
        throws DBCException
    {
        return this;
    }

    @Override
    public boolean updateContents(
        @NotNull DBRProgressMonitor monitor,
        @Nullable DBDContentStorage storage)
        throws DBException
    {
        if (storage == null) {
            data = null;
        } else {
            try {
                InputStream is = storage.getContentStream();
                try {
                    byte[] newData = new byte[(int)storage.getContentLength()];
                    int count = is.read(newData);
                    if (count != newData.length) {
                        log.warn("Actual content length (" + count + ") is less than declared (" + newData.length + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    }
                    if (data != null && Arrays.equals(data, newData)) {
                        return false;
                    }
                    data = newData;
                }
                finally {
                    ContentUtils.close(is);
                }
            }
            catch (IOException e) {
                throw new DBCException("IO error while reading content", e);
            }
        }
        this.modified = true;
        return false;
    }

    @Override
    public void resetContents()
    {
        this.data = this.originalData;
        this.modified = false;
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
            if (data != null) {
                preparedStatement.setBytes(paramIndex, data);
            } else {
                preparedStatement.setNull(paramIndex, columnType.getTypeID());
            }
        }
        catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

    @Nullable
    @Override
    public byte[] getRawValue() {
        return data;
    }

    @Override
    public boolean isNull()
    {
        return data == null;
    }

    @Override
    public void release()
    {
        // Return original data
        this.data = this.originalData;
    }

    @Nullable
    @Override
    public String getDisplayString(@NotNull DBDDisplayFormat format)
    {
        if (data == null) {
            return null;
        }
        return DBValueFormatting.formatBinaryString(executionContext.getDataSource(), data, format);
    }

    @NotNull
    @Override
    public JDBCContentBytes cloneValue(@NotNull DBRProgressMonitor monitor)
    {
        return new JDBCContentBytes(this);
    }

    @NotNull
    @Override
    public Object getCachedValue()
    {
        return data;
    }

    @Override
    public boolean equals(Object obj)
    {
        if (this == obj) return true;
        if (obj instanceof JDBCContentBytes) {
            byte[] data2 = ((JDBCContentBytes) obj).data;
            if (data == null) return data2 == null;
            if (data2 != null) return Arrays.equals(data, data2);
        }
        return false;
    }

    @Override
    public int hashCode() {
        return data == null ? 0 : Arrays.hashCode(data);
    }

}