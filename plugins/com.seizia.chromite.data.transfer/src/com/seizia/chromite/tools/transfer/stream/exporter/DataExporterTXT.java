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
package com.seizia.chromite.tools.transfer.stream.exporter;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.stream.IAppendableDataExporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Map;

/**
 * TXT Exporter
 *
 * 설계: 최대 열 길이는 머리글, 값, LOB 글의 모든 글 칸에 같은 한 규칙(cutToMaxColumnSize)으로 적용한다. LOB 글은 따옴표로 감싸고, 길면
 * 끝을 넘침 표시와 닫는 따옴표로 바꿔 칸이 최대 열 길이와 같게 한다. 표시가 들어가지 않을 만큼 짧은 최대 길이에서는 다른 칸처럼 자른다.
 * LOB 글도 다른 글 칸처럼 한 줄로 바꾸고(getSingleLineString), 값이 없는 LOB도 다른 null 칸처럼 "Show NULLs" 설정을 따른다(getNullString):
 * TXT 표의 한 칸은 값의 종류와 관계없이 같은 규칙으로 쓴다. 한 줄로 바꾸기는 한 글자를 한 글자로 바꾸거나 지우므로, 자르는 곳이 바꾼 글을
 * 가르는 것은 이스케이프(\\, \")뿐이고 자르는 두 곳 모두 이를 가르지 않는다(cutEnd). 역슬래시도 따옴표처럼 이스케이프해서, 역슬래시로
 * 끝나는 글이 닫는 따옴표와 붙어 \"로 읽히지 않는다.
 * 열 너비는 한 묶음(batchSize)의 모든 칸을 쓸 글 그대로 잰 뒤 정하므로, 한 묶음의 행은 모두 같은 너비로 쓴다. 이진 LOB의 글은 LOB
 * 인코딩(Binary, Base64, Hex, Native)이 정하고 길이가 바이트 수와 다르므로, 사이트가 같은 글을 길이만 세는 Writer에 한 번 써서 잰다
 * (writeBinaryText). 내용은 행을 받을 때 값의 메모리나 임시 파일로 읽어 두고(묶음을 쓸 때는 다음 행이나 닫힌 연결 때문에 드라이버가 주지 않을
 * 수 있다) 실제로 쓸 때 거기서 다시 읽는다. 앞 묶음은 이미 쓰였으므로 뒤 묶음의 더 긴 값은 뒤 묶음의 너비만 늘린다: 내보내기 전체를 메모리에
 * 두지 않기 위한 묶음 설계다.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 칸 글(최대 열 길이)과 넘침 표시 앞의 LOB 글을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음
 *   (결함 658, docs/chromite/model-fixes.md "다른 번들의 글 자르기와 두 반쪽 문자")
 * - 2026-12-21 Chromite: LOB 글이 최대 열 길이를 넘지 않음. 전에는 첫 2000자 조각을 모두 남기고, 최대 길이가 짧으면 20자를 남겼다. 늘 참인
 *   QUOTE_BLOBS와 그 분기, 쓰지 않게 된 BLOB_CONTENT_MIN_LENGTH와 blobContentMaxLength를 지움
 *   (결함 668, docs/chromite/model-fixes.md "TXT 내보내기의 LOB 글과 최대 열 길이")
 * - 2026-12-21 Chromite: 최대 열 길이가 0(제한 없음)일 때 실제 길이가 더 긴 칸이 열 너비를 0으로 만들지 않음. LOB 글을 한 줄로 바꾸고, 짧은
 *   최대 길이에서도 \"를 가르지 않음. 값이 없는 LOB이 "Show NULLs" 설정과 최대 열 길이를 다른 null 칸처럼 따름(전에는 늘 [NULL], 빈
 *   따옴표 또는 빈 [BLOB[]]이었고 이진 LOB의 [NULL]은 자르지 않았다)
 *   (결함 669, docs/chromite/model-fixes.md "TXT 내보내기의 LOB 칸")
 * - 2026-12-21 Chromite: 이진 LOB 칸의 길이를 바이트 수가 아니라 LOB 인코딩으로 쓴 글의 길이로 잼. 전에는 Hex, Base64, Native, Binary의
 *   글이 바이트 수와 달라 열이 어긋났고, 묶음 중간에 늘어난 너비가 앞서 쓴 행에 닿지 않았다. 쓰는 중에 너비를 늘리던 writeRow의 분기는 닿을
 *   일이 없어 지움. LOB 글의 역슬래시를 \\로 씀
 *   (결함 673, docs/chromite/model-fixes.md "TXT 내보내기의 이진 LOB 열 너비와 LOB 글의 역슬래시")
 * - 2026-12-28 Chromite: 이진 LOB을 행을 받을 때 읽음. 마지막 묶음은 연결을 닫은 뒤에 쓰여 Oracle BLOB이 있는 테이블의 내보내기가 ORA-17008로
 *   실패했다. 쓰지 못한 행의 내용도 놓음({@link #dispose}) (작업 1005, docs/chromite/model-fixes.md "TXT 내보내기의 이진 LOB을 읽는 때")
 * - 2026-12-28 Chromite: 결과 표가 가진 값(로컬 결과 집합)은 다른 형식처럼 놓지 않음 (작업 1016, docs/chromite/model-fixes.md
 *   "내보내기가 LOB 값을 놓는 때")
 * - 2026-12-29 Chromite: 칸 글을 다른 형식과 같은 메서드로 만듦: 이진 값의 앞부분만 쓰는 일이 없음 (작업 1209,
 *   docs/chromite/swing-data-transfer.md "잘린 글")
 */
public class DataExporterTXT extends StreamExporterAbstract implements IAppendableDataExporter {
    
    private class ExportTextTarget {
        private final PrintWriter writer;
        private final DBRProgressMonitor monitor;
        private final StringBuilder stringBuilder = new StringBuilder();

        public ExportTextTarget(PrintWriter writer, DBRProgressMonitor monitor) {
            this.writer = writer;
            this.monitor = monitor;
        }

        /**
         * Write string builder content to print writer
         */
        public void flush() {
            writer.write(stringBuilder.toString());
            stringBuilder.setLength(0);
        }
        
        /**
         * Append character to string builder
         * Return the length of appended characters
         */
        public int append(char ch) {
            stringBuilder.append(ch);
            return 1;
        }

        /**
         * Appends string to string builder
         * Returns the length of appended string
         */
        public int append(String text) {
            stringBuilder.append(text);
            return text.length();
        }

        /**
         * Appends content to string builder
         * Returns the length of appended content
         */
        public int append(DBDContent content) throws IOException, DBCException {
            DBDContentStorage cs = content.getContents(monitor);
            if (cs == null) {
                return this.append(cutToMaxColumnSize(getNullString()));
            } else {
                this.append(RAW_BLOB_OPEN);
                // flush the buffered row to the writer before the binary text, which goes to the writer directly
                this.flush();
                TextLengthWriter binaryText = new TextLengthWriter(writer);
                getSite().writeBinaryText(cs, binaryText);
                this.append(RAW_BLOB_CLOSE);
                return getRawBlobLength(binaryText.length);
            }
        }
    }
    
    private interface CellValue {

        int getTextLength(DBRProgressMonitor monitor) throws DBCException, IOException;

        int exportTo(ExportTextTarget target) throws DBCException, IOException;
    }
    
    private static class CellTextValue implements CellValue {
        public final String text;

        public CellTextValue(String text) {
            this.text = text;
        } 
        
        @Override
        public int getTextLength(DBRProgressMonitor monitor) {
            return text.length();
        }

        @Override
        public int exportTo(ExportTextTarget target) {
            return target.append(text);
        }
    }
    
    private class CellContentValue implements CellValue {
        private final DBDContent content;
        private final boolean owned;

        public CellContentValue(DBDContent content, boolean owned) {
            this.content = content;
            this.owned = owned;
        }

        private void release() {
            if (owned) {
                content.release();
            }
        }
        
        /**
         * The length of the text written for the binary content: its LOB encoding (Binary, Base64, Hex, Native) writes a text
         * whose length is not the byte count, so the site writes the same text once here and only its length is kept. The
         * contents stay with the value (memory or a temporary file) until exportTo writes them.
         */
        @Override
        public int getTextLength(DBRProgressMonitor monitor) throws DBCException, IOException {
            DBDContentStorage cs = content.getContents(monitor);
            if (cs == null) {
                return cutToMaxColumnSize(getNullString()).length();
            }
            TextLengthWriter binaryText = new TextLengthWriter(null);
            getSite().writeBinaryText(cs, binaryText);
            return getRawBlobLength(binaryText.length);
        }

        @Override
        public int exportTo(ExportTextTarget target) throws DBCException, IOException {
            try {
                return target.append(content);
            } finally {
                release();
            }
        }
    }

    /**
     * Counts the characters written to it and passes them on to the target, when there is one.
     */
    private static final class TextLengthWriter extends Writer {
        @Nullable
        private final Writer target;
        private long length;

        TextLengthWriter(@Nullable Writer target) {
            this.target = target;
        }

        @Override
        public void write(@NotNull char[] buffer, int offset, int count) throws IOException {
            length += count;
            if (target != null) {
                target.write(buffer, offset, count);
            }
        }

        @Override
        public void write(@NotNull String text, int offset, int count) throws IOException {
            length += count;
            if (target != null) {
                target.write(text, offset, count);
            }
        }

        @Override
        public void flush() throws IOException {
            if (target != null) {
                target.flush();
            }
        }

        @Override
        public void close() {
            // The target is the export's writer: it stays open
        }
    }

    private static int getRawBlobLength(long binaryTextLength) {
        return (int) Math.min(Integer.MAX_VALUE, RAW_BLOB_OPEN.length() + binaryTextLength + RAW_BLOB_CLOSE.length());
    }

    private static final String PROP_BATCH_SIZE = "batchSize";
    private static final String PROP_MIN_COLUMN_LENGTH = "minColumnLength";
    private static final String PROP_MAX_COLUMN_LENGTH = "maxColumnLength";
    private static final String PROP_SHOW_NULLS = "showNulls";
    private static final String PROP_DELIM_LEADING = "delimLeading";
    private static final String PROP_DELIM_HEADER = "delimHeader";
    private static final String PROP_DELIM_TRAILING = "delimTrailing";
    private static final String PROP_DELIM_BETWEEN = "delimBetween";
    private static final String PROP_SHOW_HEADER = "showHeader";

    private int batchSize = 200;
    private int maxColumnSize = 0;
    private int minColumnSize = 1;
    private boolean showHeader;
    private boolean showNulls;
    private boolean delimLeading;
    private boolean delimHeader;
    private boolean delimTrailing;
    private String delimBetween;
    private Deque<CellValue[]> batchQueue;

    // The followings may be a setting some time
    private static final char QUOTE_BLOB_CHAR = '"';
    private static final char ESCAPE_BLOB_CHAR = '\\';
    private static final String BLOB_OVERFLOW_MARK = " [BLOB is too large]";
    private static final String RAW_BLOB_OPEN = "[BLOB[";
    private static final String RAW_BLOB_CLOSE = "]]";
    
    private final StringBuilder blobContentBuffer = new StringBuilder();
    private DBDAttributeBinding[] columns;
    private int[] colWidths;

    @Override
    public void init(IStreamDataExporterSite site) throws DBException {
        super.init(site);
        Map<String, Object> properties = site.getProperties();
        this.batchSize = Math.max(CommonUtils.toInt(properties.get(PROP_BATCH_SIZE), 200), 200);
        this.minColumnSize = Math.max(CommonUtils.toInt(properties.get(PROP_MIN_COLUMN_LENGTH), 1), 1);
        this.maxColumnSize = Math.max(CommonUtils.toInt(properties.get(PROP_MAX_COLUMN_LENGTH), 0), 0);
        this.showNulls = CommonUtils.getBoolean(properties.get(PROP_SHOW_NULLS), false);
        this.delimLeading = CommonUtils.getBoolean(properties.get(PROP_DELIM_LEADING), true);
        this.delimHeader = CommonUtils.getBoolean(properties.get(PROP_DELIM_HEADER), true);
        this.delimTrailing = CommonUtils.getBoolean(properties.get(PROP_DELIM_TRAILING), true);
        String prop = CommonUtils.toString(properties.get(PROP_DELIM_BETWEEN));
        if (Boolean.FALSE.toString().equals(prop)) {
            // Backward compatibility - use space.
            delimBetween = " ";
        } else {
            delimBetween = prop;
        }
        this.showHeader = CommonUtils.getBoolean(properties.get(PROP_SHOW_HEADER), true);
        this.batchQueue = new ArrayDeque<>(this.batchSize);
        if (this.maxColumnSize > 0) {
            this.maxColumnSize = Math.max(this.maxColumnSize, this.minColumnSize);
        }
    }

    @Override
    public void exportHeader(DBCSession session) throws DBException, IOException {
        columns = getSite().getAttributes();
        colWidths = new int[columns.length];
        Arrays.fill(colWidths, minColumnSize);

        if (showHeader) {
            final CellValue[] header = new CellValue[columns.length];

            for (int index = 0; index < columns.length; index++) {
                header[index] = new CellTextValue(cutToMaxColumnSize(getAttributeName(columns[index])));
            }

            appendRow(header, session.getProgressMonitor());
        }
    }

    @Override
    public void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row) throws DBException, IOException {
        final CellValue[] values = new CellValue[columns.length];

        for (int index = 0; index < columns.length; index++) {
            if (row[index] instanceof DBDContent) {
                DBDContent content = (DBDContent) row[index];
                if (DBUtils.isNullValue(content)) {
                    // Checked before the contents are read: a null LOB may still give empty contents
                    DTUtils.closeContents(resultSet, content);
                    values[index] = new CellTextValue(cutToMaxColumnSize(getNullString()));
                } else if (ContentUtils.isTextContent(content)) {
                    try {
                        DBDContentStorage cs = content.getContents(session.getProgressMonitor());
                        String cell = cs == null ? getNullString() : stringifyContent(cs.getContentReader());
                        values[index] = new CellTextValue(cutToMaxColumnSize(cell));
                    } finally {
                        DTUtils.closeContents(resultSet, content);
                    }
                } else {
                    // Read while the row is current: the batch is written after later rows were read or the connection was
                    // closed, when a driver no longer gives the contents of a LOB (Oracle)
                    content.getContents(session.getProgressMonitor());
                    values[index] = new CellContentValue(content, DTUtils.ownsContents(resultSet));
                }
            } else {
                values[index] = new CellTextValue(cutToMaxColumnSize(getCellString(columns[index], row[index])));
            }
        }

        appendRow(values, session.getProgressMonitor());
    }

    /**
     * Every text cell (header, value, LOB text, null of any kind) obeys the same maximum column length.
     */
    private String cutToMaxColumnSize(String cell) {
        return maxColumnSize > 0 ? GeneralUtils.truncateText(cell, maxColumnSize) : cell;
    }

    /**
     * The LOB text in quotes, made single-line like every other text cell. When the quoted text is longer than the maximum
     * column length, the end is replaced by the overflow mark and the closing quote, so the cell is exactly that long.
     * When the mark does not fit, the text is cut at the maximum like any other cell, without the closing quote.
     */
    private String stringifyContent(Reader reader) throws IOException {
        try {
            blobContentBuffer.setLength(0);
            blobContentBuffer.append(QUOTE_BLOB_CHAR);
            char[] buffer = new char[2000];
            // Read past the maximum, so that the character after every cut is known and a cut never splits a pair
            while (maxColumnSize <= 0 || blobContentBuffer.length() <= maxColumnSize) {
                int count = reader.read(buffer, 0, buffer.length);
                if (count <= 0) {
                    break;
                }
                // Each replacement is one character or none, so a chunk is replaced on its own and the maximum is
                // measured on the replaced text
                String chunk = CommonUtils.getSingleLineString(new String(buffer, 0, count));
                for (int i = 0; i < chunk.length(); i++) {
                    char ch = chunk.charAt(i);
                    // A backslash is escaped like a quote, so a text ending in one does not escape the closing quote
                    if (ch == QUOTE_BLOB_CHAR || ch == ESCAPE_BLOB_CHAR) {
                        blobContentBuffer.append(ESCAPE_BLOB_CHAR);
                    }
                    blobContentBuffer.append(ch);
                }
            }
            if (maxColumnSize > 0 && blobContentBuffer.length() >= maxColumnSize) {
                // When the closing quote does not fit, the opening quote, the text, the mark and the closing quote fill the maximum
                int textEnd = maxColumnSize - BLOB_OVERFLOW_MARK.length() - 1;
                if (textEnd <= 0) {
                    if (blobContentBuffer.length() > maxColumnSize) {
                        blobContentBuffer.setLength(cutEnd(maxColumnSize));
                    }
                    return blobContentBuffer.toString();
                }
                blobContentBuffer.setLength(cutEnd(textEnd));
                blobContentBuffer.append(BLOB_OVERFLOW_MARK);
            }
            blobContentBuffer.append(QUOTE_BLOB_CHAR);
            return blobContentBuffer.toString();
        } finally {
            ContentUtils.close(reader);
        }
    }

    /**
     * Where the LOB text in the buffer is cut after its first {@code end} characters (fewer than the buffer holds): never
     * between the two halves of a character, and never inside an escape ({@code \\} or {@code \"}). Every backslash after
     * the opening quote starts an escape or ends one, so the run of backslashes right before the cut pairs up from its
     * start: when the run is odd, its last backslash starts an escape that the cut would split, and it goes too.
     */
    private int cutEnd(int end) {
        int cut = GeneralUtils.characterEnd(blobContentBuffer, end);
        int backslashes = 0;
        while (blobContentBuffer.charAt(cut - backslashes - 1) == ESCAPE_BLOB_CHAR) {
            backslashes++;
        }
        return backslashes % 2 == 0 ? cut : cut - 1;
    }
    
    @Override
    public void exportFooter(DBRProgressMonitor monitor) throws DBException, IOException {
        writeQueue(monitor);
    }

    /**
     * Releases the contents (temporary files) of the rows that a failed or canceled export did not write.
     */
    @Override
    public void dispose() throws IOException {
        if (batchQueue != null) {
            for (CellValue[] row : batchQueue) {
                for (CellValue value : row) {
                    if (value instanceof CellContentValue contentValue) {
                        contentValue.release();
                    }
                }
            }
            batchQueue.clear();
        }
        super.dispose();
    }

    @Override
    public void importData(@NotNull IStreamDataExporterSite site) {
        // No pre-initialization process is needed.
    }

    @Override
    public boolean shouldTruncateOutputFileBeforeExport() {
        return false;
    }

    private void appendRow(CellValue[] row, DBRProgressMonitor monitor) throws DBCException, IOException {
        if (batchQueue.size() == batchSize) {
            writeQueue(monitor);
        }

        batchQueue.add(row);
    }

    private void writeQueue(DBRProgressMonitor monitor) throws DBCException, IOException {
        if (batchQueue.isEmpty()) {
            return;
        }
        
        ExportTextTarget target = new ExportTextTarget(getWriter(), monitor);

        // Every cell of the batch is measured as it will be written before the first row is written, so all rows of the
        // batch share the final widths. Rows of earlier batches are already written: a later batch can only widen its own.
        for (CellValue[] row : batchQueue) {
            for (int index = 0; index < columns.length; index++) {
                final CellValue value = row[index];
                int valueLength = value.getTextLength(monitor);
                if (maxColumnSize > 0 && valueLength > maxColumnSize) {
                    colWidths[index] = maxColumnSize;
                } else if (valueLength > colWidths[index]) {
                    colWidths[index] = valueLength;
                }
            }
        }

        while (!batchQueue.isEmpty()) {
            if (showHeader) {
                writeRow(target, batchQueue.poll(), ' ');
            }

            if (delimHeader) {
                delimHeader = false;
                writeRow(target, null, '-');
            }

            if (!showHeader) {
                writeRow(target, batchQueue.poll(), ' ');
            }
        }

        getWriter().flush();
    }

    private void writeRow(ExportTextTarget target, CellValue[] values, char fill) throws DBCException, IOException {
        if (delimLeading) {
            target.append('|');
        }

        for (int index = 0, length = columns.length; index < length; index++) {
            int actualLength = ArrayUtils.isEmpty(values) ? 0 : values[index].exportTo(target);

            if (index < length - 1 || delimTrailing || fill != ' ') {
                for (int width = actualLength; width < colWidths[index]; width++) {
                    target.append(fill);
                }
            }

            if (index < length - 1) {
                target.append(delimBetween);
            }
        }

        if (delimTrailing) {
            target.append('|');
        }

        target.append(CommonUtils.getLineSeparator());
        target.flush();
    }

    private String getCellString(DBDAttributeBinding attr, Object value) {
        final String displayString = getValueDisplayString(attr, value);

        if (DBUtils.isNullValue(value)) {
            return getNullString();
        }
        return CommonUtils.getSingleLineString(displayString);
    }

    /**
     * Every null cell, a LOB without content included, follows the "Show NULLs" setting.
     */
    private String getNullString() {
        return showNulls ? DBConstants.NULL_VALUE_LABEL : "";
    }

    private static String getAttributeName(DBDAttributeBinding attr) {
        if (CommonUtils.isEmpty(attr.getLabel())) {
            return attr.getName();
        } else {
            return attr.getLabel();
        }
    }
}
