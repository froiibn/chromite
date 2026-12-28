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
package com.seizia.chromite.ext.oracle.data;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.impl.jdbc.data.handlers.JDBCContentValueHandler;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * CLOB handler
 * <p>
 * 변경 이력:
 * - 2026-12-28 Chromite: 긴 글의 조각을 글자 수가 아니라 바이트로 나눔. 한글 2,000자는 리터럴의 한도를 넘어 내보낸 INSERT가 실행되지 않았다(ORA-01704).
 *   빈 CLOB은 {@code EMPTY_CLOB()}으로 씀. SQL 생성과 SQL 복사도 긴 글을 나누어 씀({@link #getValueLiteral})
 *   (작업 1055, docs/chromite/swing-result-generate-sql.md "Oracle의 긴 글과 XML")
 */
public class OracleCLOBValueHandler extends JDBCContentValueHandler {

    private static final Log log = Log.getLog(OracleCLOBValueHandler.class);

    public static final OracleCLOBValueHandler INSTANCE = new OracleCLOBValueHandler();
    // Bytes of a text literal (ORA-01704)
    private static final int MAX_LITERAL_SIZE = 4000;

    /**
     * A text too long for one literal is written in parts, a short one like other texts.
     */
    @Nullable
    @Override
    public String getValueLiteral(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull Object value) {
        if (!(value instanceof DBDContent content) || !ContentUtils.isTextContent(content)) {
            return null;
        }
        try {
            DBRProgressMonitor monitor = new VoidProgressMonitor();
            String text = ContentUtils.getContentStringValue(monitor, content);
            if (text == null || splitText(text).size() < 2) {
                return null;
            }
            StringWriter literal = new StringWriter();
            writeStreamValue(monitor, dataSource, type, content, literal);
            return literal.toString();
        } catch (DBCException | IOException e) {
            log.debug("Can't write the literal of a content value", e);
            return null;
        }
    }

    @Override
    public void writeStreamValue(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSource dataSource, @NotNull DBSTypedObject type, @NotNull DBDContent object, @NotNull Writer writer) throws DBCException, IOException {
        DBDContentStorage contents = object.getContents(monitor);
        if (DBUtils.isNullValue(contents)) {
            writer.write("NULL");
            return;
        }
        String strValue = ContentUtils.getContentStringValue(monitor, object);
        if (CommonUtils.isEmpty(strValue)) {
            // Oracle reads '' as NULL
            writer.write("EMPTY_CLOB()");
            return;
        }
        List<String> parts = splitText(strValue);
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) writer.write("||");
            writer.write("TO_CLOB('");
            writer.write(parts.get(i).replace("'", "''"));
            writer.write("')");
        }
    }

    /**
     * The limit is in bytes of the database's character set. Counts the most any of them takes: a character of two UTF-16 units
     * has 6 bytes in Oracle's UTF8. Doesn't cut such a character: each half would be stored as another one.
     */
    @NotNull
    private static List<String> splitText(@NotNull String text) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int size = 0;
        for (int i = 0; i < text.length(); ) {
            int character = text.codePointAt(i);
            int bytes = character < 0x80 ? 1 : character < 0x800 ? 2 : character < 0x10000 ? 3 : 6;
            if (size + bytes > MAX_LITERAL_SIZE) {
                parts.add(text.substring(start, i));
                start = i;
                size = 0;
            }
            size += bytes;
            i += Character.charCount(character);
        }
        parts.add(text.substring(start));
        return parts;
    }
}
