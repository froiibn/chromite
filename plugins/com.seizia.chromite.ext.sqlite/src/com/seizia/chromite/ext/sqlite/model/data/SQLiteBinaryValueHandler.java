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
package com.seizia.chromite.ext.sqlite.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.sqlite.model.SQLiteDataSource;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDContentValueHandler;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentChars;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCAbstractValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.io.Writer;
import java.sql.SQLException;

/**
 * The values of a BLOB column, and of a result column whose first row holds a blob (the driver names an untyped column after it).
 * <p>
 * 설계: SQLite의 BLOB 열은 넣은 값을 그대로 두므로 숫자와 글자도 들어 있다. 이진 값만 아는 {@link JDBCContentValueHandler}는 숫자를 그 글자의
 * 바이트로 바꿨다. 숫자는 그대로 주고, 나머지는 그 처리기에 맡긴다. 숫자를 담는 {@link DBDContent}를 만들지 않은 것은 그리드가 내용 값을
 * 바이트로 복사해 두어, 거기서 만드는 문장과 필터에서 다시 이진 값이 되기 때문이다.
 * <p>
 * 다른 DB의 글자는 전처럼 바이트로 저장한다. 글자가 SQLite의 것인지는 {@link DBDContent}의 데이터 소스로 안다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 992, docs/chromite/sqlite-untyped-columns.md "값의 저장 종류")
 * - 2026-12-30 NaN을 글로 저장함({@link SQLiteValueHandler#checkNaN}): 드라이버가 NULL을 저장했다 (작업 1354, docs/chromite/sqlite-type-mapping.md
 *   "NaN과 값이 없는 기하")
 * - 2026-12-30 다른 DB의 numeric도 바이트가 아니라 형식 없는 열처럼 저장함 (작업 1360, docs/chromite/sqlite-untyped-columns.md "값의 저장 종류")
 */
class SQLiteBinaryValueHandler extends JDBCAbstractValueHandler implements DBDContentValueHandler {

    static final SQLiteBinaryValueHandler INSTANCE = new SQLiteBinaryValueHandler();

    private static final JDBCContentValueHandler CONTENT_HANDLER = JDBCContentValueHandler.INSTANCE;

    @Nullable
    @Override
    protected Object fetchColumnValue(
        @NotNull DBCSession session,
        @NotNull JDBCResultSet resultSet,
        @NotNull DBSTypedObject type,
        int index
    ) throws DBCException, SQLException {
        Object value = resultSet.getObject(index);
        // The content handler counts columns from zero
        return isStoredNumber(value) ? value : CONTENT_HANDLER.fetchValueObject(session, resultSet, type, index - 1);
    }

    @Override
    protected void bindParameter(
        @NotNull JDBCSession session,
        @NotNull JDBCPreparedStatement statement,
        @NotNull DBSTypedObject paramType,
        int paramIndex,
        @Nullable Object value
    ) throws DBCException, SQLException {
        if (value instanceof Number) {
            statement.setObject(paramIndex, SQLiteValueHandler.checkNaN(paramType, value));
        } else {
            CONTENT_HANDLER.bindValueObject(session, statement, paramType, paramIndex - 1, value);
        }
    }

    @NotNull
    @Override
    public Class<?> getValueObjectType(@NotNull DBSTypedObject attribute) {
        return CONTENT_HANDLER.getValueObjectType(attribute);
    }

    @NotNull
    @Override
    public String getValueContentType(@NotNull DBSTypedObject attribute) {
        return CONTENT_HANDLER.getValueContentType(attribute);
    }

    @Nullable
    @Override
    public Object getValueFromObject(
        @NotNull DBCSession session,
        @NotNull DBSTypedObject type,
        @Nullable Object object,
        boolean copy,
        boolean validateValue
    ) throws DBCException {
        if (object instanceof Number) {
            // The driver stores the ones with more digits than a double as their text, as in a column without a type
            return object;
        }
        if (object instanceof DBDContent content && !content.isNull() && content.getDataSource() != session.getDataSource()
            && content.getDataSource() instanceof SQLiteDataSource && ContentUtils.isTextContent(content)
        ) {
            return new JDBCContentChars(
                session.getExecutionContext(), ContentUtils.getContentStringValue(session.getProgressMonitor(), content));
        }
        return CONTENT_HANDLER.getValueFromObject(session, type, object, copy, validateValue);
    }

    /**
     * Whether the value is of a class the driver gives for numbers and stores as one. It stores the others as text.
     */
    static boolean isStoredNumber(@Nullable Object value) {
        return value instanceof Integer || value instanceof Long || value instanceof Double
            || value instanceof Short || value instanceof Byte || value instanceof Float;
    }

    @NotNull
    @Override
    public String getValueDisplayString(@NotNull DBSTypedObject column, @Nullable Object value, @NotNull DBDDisplayFormat format) {
        return isStoredNumber(value) ? value.toString() : CONTENT_HANDLER.getValueDisplayString(column, value, format);
    }

    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        return SQLiteValueHandler.getStoredLiteral(dataSource, value);
    }

    @Override
    public void writeStreamValue(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull DBSTypedObject type,
        @NotNull DBDContent object,
        @NotNull Writer writer
    ) throws DBCException, IOException {
        DBDContentStorage storage = object.isNull() || !ContentUtils.isTextContent(object) ? null : object.getContents(monitor);
        if (storage == null) {
            CONTENT_HANDLER.writeStreamValue(monitor, dataSource, type, object, writer);
            return;
        }
        // Read here: a text that can't be read has to end the export, ContentUtils gives another text for it
        StringWriter text = new StringWriter();
        try (Reader reader = storage.getContentReader()) {
            reader.transferTo(text);
        }
        writer.write(SQLiteValueHandler.getTextLiteral(dataSource, text.toString()));
    }
}
