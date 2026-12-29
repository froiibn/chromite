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
package com.seizia.chromite.ext.mssql.model;

import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.SQLServerMessages;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.utils.ContentUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.BitSet;

/**
 * The characters that the varchar, char and text columns of one collation can hold.
 *
 * 설계: 서버는 열의 코드 페이지에 없는 글자를 오류 없이 다른 글자로 저장한다({@code 가}는 {@code ?}, {@code é}는 {@code e}). 모든 글자를 한 매개 변수로
 * 보내 코드 페이지로 바꾸었다가 되받아 견준다. 정렬 규칙마다 쿼리 하나고, ASCII가 아닌 글자를 처음 쓸 때만 묻는다. Java의 글자 표를 쓰지 않은 것은 서버의
 * 표와 다르기 때문이다: 서버가 그대로 두는 U+0081 같은 글자가 빠져 있고, 936에서는 {@code ♁}을 담을 수 있다고 한다. 사용자의 트랜잭션을 건드리지 않도록
 * 메타데이터 세션에서 묻는다. 답을 받지 못하면 아무 값도 거절하지 않는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1242, docs/chromite/swing-data-transfer.md "SQL Server varchar 열의 글자")
 */
class SQLServerCodePage {

    private static final Log log = Log.getLog(SQLServerCodePage.class);

    // Every code page has these characters
    private static final int ASCII_COUNT = 0x80;
    // Beyond 16 bits only UTF-8 has any, and then all
    private static final String SUPPLEMENTARY_CHARACTER = Character.toString(0x1F600);
    private static final int MAX_MESSAGE_VALUE_LENGTH = 100;

    private final SQLServerDataSource dataSource;
    private final String collation;
    private boolean read;
    private boolean supplementaryHeld = true;
    private final BitSet lostCharacters = new BitSet();

    SQLServerCodePage(@NotNull SQLServerDataSource dataSource, @NotNull String collation) {
        this.dataSource = dataSource;
        this.collation = collation;
    }

    /**
     * @throws DBCException if the server would store another character
     */
    void checkValue(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String columnName,
        @NotNull String columnType,
        @Nullable Object value
    ) throws DBCException {
        try {
            if (value instanceof String text) {
                checkText(monitor, columnName, columnType, new StringReader(text));
            } else if (value instanceof DBDContent content && ContentUtils.isTextContent(content)) {
                // The storage gives a new reader to each caller, so the value can still be written
                DBDContentStorage storage = content.getContents(monitor);
                if (storage != null) {
                    try (Reader reader = storage.getContentReader()) {
                        checkText(monitor, columnName, columnType, reader);
                    }
                }
            }
        } catch (IOException e) {
            throw new DBCException("Can't read the text for column '" + columnName + "'", e);
        }
    }

    private void checkText(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String columnName,
        @NotNull String columnType,
        @NotNull Reader text
    ) throws IOException, DBCException {
        StringBuilder start = new StringBuilder();
        char[] buffer = new char[8192];
        char high = 0;
        for (int count = text.read(buffer); count >= 0; count = text.read(buffer)) {
            // One more than shown: then the message shows that the value goes on
            start.append(buffer, 0, Math.clamp(MAX_MESSAGE_VALUE_LENGTH + 1 - start.length(), 0, count));
            for (int i = 0; i < count; i++) {
                char character = buffer[i];
                if (Character.isHighSurrogate(character)) {
                    high = character;
                } else if (character >= ASCII_COUNT && !isHeld(monitor, character)) {
                    throw new DBCException(NLS.bind(SQLServerMessages.column_character_not_held, new Object[]{
                        columnName,
                        columnType,
                        collation,
                        Character.isLowSurrogate(character) ? new String(new char[]{high, character}) : String.valueOf(character),
                        CommonUtils.truncateString(start.toString(), MAX_MESSAGE_VALUE_LENGTH)}));
                }
            }
        }
    }

    private synchronized boolean isHeld(@NotNull DBRProgressMonitor monitor, char character) {
        if (!read) {
            // Not again after a failure: it would be asked for each row
            read = true;
            try {
                readCharacters(monitor);
            } catch (DBException e) {
                log.warn("Can't read the characters of collation " + collation, e);
            }
        }
        return Character.isLowSurrogate(character) ? supplementaryHeld : !lostCharacters.get(character);
    }

    private void readCharacters(@NotNull DBRProgressMonitor monitor) throws DBException {
        StringBuilder characters = new StringBuilder();
        for (char c = ASCII_COUNT; c < Character.MAX_VALUE; c++) {
            if (!Character.isSurrogate(c)) {
                characters.append(c);
            }
        }
        int supplementaryStart = characters.length();
        characters.append(SUPPLEMENTARY_CHARACTER);

        String stored;
        try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Read characters of collation " + collation);
             JDBCPreparedStatement statement = session.prepareStatement(
                 "SELECT CAST(CAST(CAST(? AS nvarchar(max)) COLLATE " + collation + " AS varchar(max)) AS nvarchar(max))") //$NON-NLS-1$ //$NON-NLS-2$
        ) {
            // Unicode also if the connection sends other parameters in the code page of the database
            statement.setNString(1, characters.toString());
            try (JDBCResultSet row = statement.executeQuery()) {
                stored = row.next() ? row.getString(1) : null;
            }
        } catch (SQLException e) {
            throw new DBCException("Can't read the characters of collation " + collation, e);
        }
        if (stored == null || stored.length() != characters.length()) {
            throw new DBCException("Unexpected answer to the characters of collation " + collation);
        }
        // Compared here, as é and e can be equal to a collation
        for (int i = 0; i < supplementaryStart; i++) {
            if (stored.charAt(i) != characters.charAt(i)) {
                lostCharacters.set(characters.charAt(i));
            }
        }
        supplementaryHeld = stored.endsWith(SUPPLEMENTARY_CHARACTER);
    }
}
