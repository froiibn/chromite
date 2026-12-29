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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.ui.swing.internal.EditorMessages;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.DBDContentCached;
import com.seizia.chromite.model.data.DBDContentStorage;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentBytes;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentChars;
import com.seizia.chromite.model.impl.jdbc.data.JDBCContentLOB;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Supplier;

/**
 * 결과 칸 하나의 LOB 내용(값 패널용). 수신기가 Job 스레드에서 만든다({@link ResultSetGridReceiver}).
 *
 * 설계: 그리드는 칸마다 표시 문자열만 갖고 LOB 값 객체({@link DBDContent})는 놓아 주지만, 값 패널은 JSON·XML·이미지·16진수로 보려면
 * 내용 전체가 필요하다. SWT 결과 뷰어는 값 객체를 결과 모델에 남겨 두고 패널이 열 때 읽는다({@code ContentPanelEditor}).
 * 같은 방식으로 하되 이미 메모리에 있는 내용({@link DBDContentCached}: PostgreSQL bytea·json, SQL Server varbinary·image, MariaDB BLOB처럼
 * 드라이버가 바이트·문자열로 준 값)은 그 배열·문자열만 남기고 값 객체는 놓아 준다. 메모리에 없는 LOB(BLOB·CLOB 로케이터, SQLXML)는
 * 값 객체를 남겼다가 패널이 처음 보여 줄 때 백그라운드 Job에서 {@link DBDContent#getContents}로 읽는다(SWT와 같은 지연 읽기).
 * 읽는 양은 {@link #MAX_LOAD_SIZE}까지다(SWT 기본 LOB 캐시 크기 {@code content.cache.maxsize}와 같은 1,000,000바이트).
 * 결과를 지울 때 {@link #release}로 남긴 값 객체를 놓아 준다.
 * 파일로 저장할 때는({@link #writeTo}) 다 읽은 내용은 메모리에서, 잘라 읽었거나 아직 읽지 않은 LOB는 DB 값에서 끝까지 쓴다.
 * 칸 글자가 값 전체가 아닌 LOB({@link #isPartial}: "[CLOB]" 같은 자리 표시나 앞부분만 보이는 값)는 그리드가 링크로 그리고 누르면 값 패널을 연다.
 * 이미 읽어 로컬 임시 파일에 있는 LOB는 자리 표시 대신 앞부분을 보인다({@link #readPreview}): 모델은 {@code content.memory.maxsize}(10,000자)
 * 이상인 CLOB을 임시 파일에 두고 표시 문자열로 "[CLOB]"만 주는데, 그 파일을 읽는 일은 서버를 부르지 않는다. 앞부분 길이는 같은 설정이라
 * 칸 하나가 메모리에 두는 글자는 그 설정보다 작은 CLOB이 이미 두는 만큼을 넘지 않는다. 읽지 않은 LOB는 칸마다 서버를 부르지 않도록 자리 표시를 그대로 둔다.
 * 복사와 CSV 내보내기는 칸 글자 대신 DB 없이 얻을 수 있는 전문을 쓴다({@link #readFullText}): 값 패널이 다 읽은 글자, 모델의 메모리 글자, 또는
 * {@link #MAX_LOAD_SIZE}자 이하의 로컬 임시 파일. 그보다 긴 파일은 메모리로 읽지 않고 칸 글자(앞부분과 표시)를 둔다.
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성: 값 패널 (docs/chromite/swing-result-viewer.md "값 패널")
 * - 2026-11-06 화면 문구를 EditorMessages로 옮김(OS 언어를 따름)
 * - 2026-11-08 파일로 저장({@link #writeTo}), 글자 내용 판단({@link #isText}) (docs/chromite/swing-grid-editing.md "LOB 파일")
 * - 2026-11-08 만든 문장의 값({@link #toStatementValue}): 결과 행에서 SQL 만들기가 LOB 칸을 리터럴로 쓰도록 남긴 값 객체나 받은 바이트·글자를
 *   값 객체로 돌려줌 (docs/chromite/swing-result-generate-sql.md)
 * - 2026-11-22 칸이 값 전체를 보이지 않는지({@link #isPartial}, 링크로 그림)와 로컬 임시 파일에 읽은 LOB의 앞부분({@link #readPreview}):
 *   DDL을 돌려주는 Oracle 쿼리의 결과가 "[CLOB]"로만 보이고 칸에서 전문을 열 길이 보이지 않던 결함 (앱 변경 #160,
 *   docs/chromite/swing-result-viewer.md "긴 LOB 칸")
 * - 2026-11-22 복사·CSV 내보내기용 전문({@link #readFullText}): 사용자 결정 "권장대로", 이미 읽은 LOB는 앞 10,000자와 "..." 대신 전문을 복사
 *   (앱 변경 #160 후속, docs/chromite/swing-result-viewer.md "긴 LOB 칸")
 * - 2026-12-15 메모리에 다 있는 바이트({@link #getCompleteBytes}): 가져온 행 내보내기가 이진 칸을 표시 글자 대신 그 바이트로 씀
 *   (앱 변경 411 검토, docs/chromite/swing-data-transfer.md "가져온 행 내보내기")
 * - 2026-12-17 복사한 문장의 값({@link #toCopyValue}): Copy As SQL이 LOB·이진 칸을 SQL 만들기와 같은 리터럴로 쓰되 DB를 읽지 않음.
 *   DB만 가진 LOB는 null (결함 431, docs/chromite/swing-result-generate-sql.md "결과 칸의 SQL 값")
 * - 2026-12-21 값 패널이 읽는 LOB 글({@link #MAX_LOAD_SIZE}자)과 칸의 앞부분({@link #readPreview})을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음: 자른 곳 뒤 한 자를 더 읽어 정함(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-28 {@link #toCopyValue}를 행 복제와 위·아래 행 값 복사도 씀 (작업 975, docs/chromite/swing-grid-editing.md "복사하지 못한 값")
 * - 2026-12-28 메모리에 다 있는 글을 가상 열의 식에 줌({@link #getCompleteText}) (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 * - 2026-12-29 DB만 가진 내용인지({@link #isUnread}): 빠른 CSV·Excel 내보내기가 화면의 글을 쓴 칸을 알림 (작업 1197,
 *   docs/chromite/swing-data-transfer.md "읽지 않은 값")
 * - 2026-12-29 파일에 쓸 바이트({@link #getBytesInMemory}), 표에서 넣은 바이트({@link #ofBytes}), 처리기가 없는 바이트의 글({@link #ofWholeText}), 읽지 않은 LOB가 든 배열과 구조체({@link #UNREAD}).
 *   {@code isUnread}는 지움: 내보내기가 쓰면서 셈 (작업 1209, 같은 문서 "잘린 글")
 * - 2026-12-29 읽지 않고 얻을 수 있는 글 전체를 집계에 줌({@link #getTextInMemory})
 *   (작업 1287, docs/chromite/swing-grid-navigation.md "집계 패널")
 */
final class ResultSetCellContent {

    private static final Log log = Log.getLog(ResultSetCellContent.class);

    /**
     * Bytes or characters read from a LOB for the value panel (SWT default {@code content.cache.maxsize}).
     */
    static final int MAX_LOAD_SIZE = 1_000_000;

    /**
     * Marks a preview that is not the whole value, as the model's binary display strings do.
     */
    private static final String PREVIEW_MORE = "..."; //$NON-NLS-1$

    /**
     * Loaded content: bytes or text, the full length, and whether it was cut at {@link #MAX_LOAD_SIZE}.
     */
    record Loaded(@Nullable byte[] bytes, @Nullable String text, long length, boolean truncated) {
    }

    /**
     * A cell whose text has the placeholder of a LOB that was not read, inside an array or a structure.
     */
    static final ResultSetCellContent UNREAD = new ResultSetCellContent("", null, null, true); //$NON-NLS-1$

    @NotNull
    private final String contentType;
    @Nullable
    private DBDContent liveContent;
    @Nullable
    private volatile Loaded loaded;
    private final boolean partial;
    /**
     * Makes the text for files of a value that the app has, one cell at a time: it may be long.
     */
    @Nullable
    private Supplier<String> wholeText;

    private ResultSetCellContent(@NotNull String contentType, @Nullable DBDContent liveContent, @Nullable Loaded loaded, boolean partial) {
        this.contentType = contentType;
        this.liveContent = liveContent;
        this.loaded = loaded;
        this.partial = partial;
    }

    /**
     * Makes the panel content of a fetched LOB value (job thread, the result set is open). If it is not
     * {@link #isLive() live}, the receiver releases the value object as before.
     */
    @NotNull
    static ResultSetCellContent capture(@NotNull DBDContent content) {
        String contentType = CommonUtils.notEmpty(content.getContentType());
        String display = content.getDisplayString(DBDDisplayFormat.UI);
        if (content instanceof DBDContentCached cached) {
            Object value = cached.getCachedValue();
            if (value instanceof byte[] bytes) {
                return new ResultSetCellContent(contentType, null, new Loaded(bytes, null, bytes.length, false), isBinaryCut(content, bytes));
            }
            if (value instanceof String text) {
                return new ResultSetCellContent(contentType, null, new Loaded(null, text, text.length(), false), !text.equals(display));
            }
        }
        // A LOB read already shows its text in full when it is in memory (a CLOB under content.memory.maxsize); a LOB
        // in a temporary file or not read shows a placeholder
        DBDContentStorage storage = content instanceof JDBCContentLOB lob ? lob.getLoadedContents() : null;
        boolean partial = true;
        if (storage instanceof DBDContentCached cached) {
            Object value = cached.getCachedValue();
            if (value instanceof String text) {
                partial = !text.equals(display);
            } else if (value instanceof byte[] bytes) {
                partial = isBinaryCut(content, bytes);
            }
        }
        return new ResultSetCellContent(contentType, content, null, partial);
    }

    /**
     * The content of a binary cell that was set in the grid as bytes.
     */
    @NotNull
    static ResultSetCellContent ofBytes(@NotNull byte[] bytes, @NotNull DBPDataSource dataSource) {
        return new ResultSetCellContent("", null, new Loaded(bytes, null, bytes.length, false), bytes.length > getBinaryDisplayLength(dataSource)); //$NON-NLS-1$
    }

    /**
     * The content of a cell whose value is displayed in part ({@link DBValueFormatting#isDisplayedInPart}).
     */
    @NotNull
    static ResultSetCellContent ofWholeText(@NotNull Supplier<String> text) {
        ResultSetCellContent content = new ResultSetCellContent("", null, null, true); //$NON-NLS-1$
        content.wholeText = text;
        return content;
    }

    /**
     * Whether only the text of the cell is cut: its value object is the whole value.
     */
    boolean isValueWhole() {
        return wholeText != null;
    }

    /**
     * Whether the text of an array or a structure has the placeholder of a LOB that was not read.
     */
    static boolean hasUnreadPart(@Nullable Object value) {
        if (DBUtils.isNullValue(value)) {
            return false;
        }
        if (value instanceof JDBCContentLOB lob) {
            return !(lob.getLoadedContents() instanceof DBDContentCached);
        }
        if (value instanceof DBDCollection collection) {
            for (int i = 0; i < collection.getItemCount(); i++) {
                if (hasUnreadPart(collection.getItem(i))) {
                    return true;
                }
            }
        } else if (value instanceof JDBCComposite composite && composite.getValues() != null) {
            return Arrays.stream(composite.getValues()).anyMatch(ResultSetCellContent::hasUnreadPart);
        }
        return false;
    }

    /**
     * Whether the display string of binary content shows only its first bytes: the grid's display format cuts it at
     * {@code resultset.binary.stringMaxLength} ({@link DBValueFormatting#formatBinaryString}).
     */
    private static boolean isBinaryCut(@NotNull DBDContent content, @NotNull byte[] bytes) {
        return bytes.length > getBinaryDisplayLength(content.getDataSource());
    }

    private static int getBinaryDisplayLength(@NotNull DBPDataSource dataSource) {
        return dataSource.getContainer().getPreferenceStore().getInt(ModelPreferences.RESULT_SET_BINARY_STRING_MAX_LEN);
    }

    /**
     * Whether the cell's text is not the whole value (a placeholder such as "[CLOB]", or its first characters or
     * bytes): the grid draws it as a link to the value panel.
     */
    boolean isPartial() {
        return partial;
    }

    /**
     * The whole binary content when it is in memory: given by the driver, held by the model, set in the grid or read
     * completely by the value panel. Null for a text, and for content in a temporary file or not read.
     */
    @Nullable
    byte[] getBytesInMemory() {
        Loaded result = loaded;
        if (result != null) {
            return result.truncated() ? null : result.bytes();
        }
        DBDContent content;
        synchronized (this) {
            content = liveContent;
        }
        return content instanceof JDBCContentLOB lob && lob.getLoadedContents() instanceof DBDContentCached cached
            && cached.getCachedValue() instanceof byte[] bytes ? bytes : null;
    }

    /**
     * The first characters (or bytes, as the grid formats binary values) of a LOB the model read into a local
     * temporary file when the row was fetched, to show instead of its placeholder; null when the content was not read
     * (reading it would query the database) or its display string already shows it. Job thread: it reads the file.
     */
    @Nullable
    String readPreview() {
        if (!partial) {
            return null;
        }
        DBDContent content;
        synchronized (this) {
            content = liveContent;
        }
        DBDContentStorage storage = content instanceof JDBCContentLOB lob ? lob.getLoadedContents() : null;
        if (storage == null || storage instanceof DBDContentCached cached && cached.getCachedValue() instanceof byte[]) {
            // Not read, or binary in memory whose display string is its first bytes already
            return null;
        }
        try {
            if (isText()) {
                // As many characters as an in-memory CLOB holds at most (content.memory.maxsize)
                int limit = DBWorkbench.getPlatform().getPreferenceStore().getInt(ModelPreferences.MEMORY_CONTENT_MAX_SIZE);
                try (Reader in = storage.getContentReader()) {
                    StringBuilder text = new StringBuilder();
                    char[] buffer = new char[8192];
                    int count;
                    while (text.length() < limit && (count = in.read(buffer, 0, Math.min(buffer.length, limit - text.length()))) > 0) {
                        text.append(buffer, 0, count);
                    }
                    int next = in.read();
                    if (next < 0) {
                        return text.toString();
                    }
                    // The character after the cut tells whether the cut splits a character of two halves
                    int end = text.length();
                    text.append((char) next);
                    return text.substring(0, GeneralUtils.characterEnd(text, end)) + PREVIEW_MORE;
                }
            }
            // One byte more than the display format shows, so that it marks the rest
            int limit = getBinaryDisplayLength(content.getDataSource()) + 1;
            try (InputStream in = storage.getContentStream()) {
                return DBValueFormatting.formatBinaryString(content.getDataSource(), in.readNBytes(limit), DBDDisplayFormat.UI);
            }
        } catch (IOException e) {
            log.debug("Can't read the beginning of a LOB", e);
            return null;
        }
    }

    /**
     * Whether the receiver must keep the value object (it is read later).
     */
    boolean isLive() {
        return liveContent != null;
    }

    /**
     * The whole binary content when the driver gave it as bytes and they are in memory (PostgreSQL bytea, SQL Server
     * varbinary), or null: a text, a LOB that only the database can give, or bytes cut at {@link #MAX_LOAD_SIZE}.
     * Reading them does not query the database.
     */
    @Nullable
    byte[] getCompleteBytes() {
        Loaded result = loaded;
        if (liveContent != null || result == null || result.bytes() == null || result.truncated()) {
            return null;
        }
        return result.bytes();
    }

    /**
     * The whole text of a text content that is in memory, or null. Reading it does not query the database.
     *
     * @param shown what the cell shows
     */
    @Nullable
    String getCompleteText(@NotNull String shown) {
        Loaded result = loaded;
        if (result != null) {
            return result.truncated() ? null : result.text();
        }
        return !partial && isText() ? shown : null;
    }

    /**
     * The whole text of a text content whose cell shows only part of it, when it is in memory; else null. Unlike
     * {@link #readFullText} it reads no file either.
     */
    @Nullable
    String getTextInMemory() {
        Loaded result = loaded;
        if (result != null) {
            return result.truncated() ? null : result.text();
        }
        DBDContent content;
        synchronized (this) {
            content = liveContent;
        }
        return content instanceof JDBCContentLOB lob && lob.getLoadedContents() instanceof DBDContentCached cached
            && cached.getCachedValue() instanceof String text ? text : null;
    }

    @NotNull
    String getContentType() {
        return contentType;
    }

    /**
     * The content, read from the database on the first call (background job only: it may run a query).
     */
    @NotNull
    Loaded load(@NotNull DBRProgressMonitor monitor) throws DBException {
        Loaded result = loaded;
        if (result != null) {
            return result;
        }
        DBDContent content;
        synchronized (this) {
            content = liveContent;
        }
        if (content == null) {
            throw new DBException(EditorMessages.editor_value_released);
        }
        DBDContentStorage storage = content.getContents(monitor);
        if (storage == null) {
            result = new Loaded(null, "", 0, false);
        } else {
            try {
                if (storage instanceof DBDContentCached cached && cached.getCachedValue() instanceof String text) {
                    result = new Loaded(null, text, text.length(), false);
                } else if (contentType.startsWith("text") || contentType.endsWith("json") || contentType.endsWith("xml")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    result = readText(storage);
                } else {
                    result = readBytes(storage);
                }
            } catch (IOException e) {
                throw new DBException(EditorMessages.editor_value_cant_read_content, e);
            }
        }
        loaded = result;
        return result;
    }

    @NotNull
    private static Loaded readBytes(@NotNull DBDContentStorage storage) throws IOException {
        long length = storage.getContentLength();
        try (InputStream in = storage.getContentStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(Math.max(length, 0), MAX_LOAD_SIZE));
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while (total < MAX_LOAD_SIZE && (count = in.read(buffer, 0, Math.min(buffer.length, MAX_LOAD_SIZE - total))) > 0) {
                out.write(buffer, 0, count);
                total += count;
            }
            boolean truncated = total >= MAX_LOAD_SIZE && (length > total || in.read() >= 0);
            return new Loaded(out.toByteArray(), null, Math.max(length, total), truncated);
        }
    }

    @NotNull
    private static Loaded readText(@NotNull DBDContentStorage storage) throws IOException {
        long length = storage.getContentLength();
        try (Reader in = storage.getContentReader()) {
            StringBuilder out = new StringBuilder();
            char[] buffer = new char[8192];
            int count;
            while (out.length() < MAX_LOAD_SIZE && (count = in.read(buffer, 0, Math.min(buffer.length, MAX_LOAD_SIZE - out.length()))) > 0) {
                out.append(buffer, 0, count);
            }
            int read = out.length();
            int next = read >= MAX_LOAD_SIZE ? in.read() : -1;
            boolean truncated = read >= MAX_LOAD_SIZE && (length > read || next >= 0);
            if (next >= 0) {
                // The character after the cut tells whether the cut splits a character of two halves
                out.append((char) next);
                out.setLength(GeneralUtils.characterEnd(out, read));
            }
            return new Loaded(null, out.toString(), Math.max(length, read), truncated);
        }
    }

    /**
     * The whole text of a text LOB whose cell shows only part of it, when it is available without the database, for
     * Copy and the CSV export: the text the value panel read completely, the model's in-memory text, or a local
     * temporary file of at most {@link #MAX_LOAD_SIZE} characters (the model writes one only below
     * {@code content.cache.maxsize}, 1,000,000 by default; a larger one is not read here). Null when the content was
     * not read (reading it would query the database), is binary (its cell shows the formatted first bytes), is longer,
     * or the cell shows it whole. Job thread: it reads the file.
     */
    @Nullable
    String readFullText() throws IOException {
        if (wholeText != null) {
            return wholeText.get();
        }
        if (!partial || !isText()) {
            return null;
        }
        Loaded result = loaded;
        if (result != null) {
            return result.text() != null && !result.truncated() ? result.text() : null;
        }
        DBDContent content;
        synchronized (this) {
            content = liveContent;
        }
        DBDContentStorage storage = content instanceof JDBCContentLOB lob ? lob.getLoadedContents() : null;
        if (storage == null) {
            return null;
        }
        if (storage instanceof DBDContentCached cached && cached.getCachedValue() instanceof String text) {
            return text;
        }
        try (Reader in = storage.getContentReader()) {
            StringBuilder text = new StringBuilder();
            char[] buffer = new char[8192];
            int count;
            while (text.length() < MAX_LOAD_SIZE && (count = in.read(buffer, 0, Math.min(buffer.length, MAX_LOAD_SIZE - text.length()))) > 0) {
                text.append(buffer, 0, count);
            }
            // Longer than the value panel reads: the cell's cut text and mark stay
            return in.read() >= 0 ? null : text.toString();
        }
    }

    /**
     * The content as a value of a generated statement (Generate SQL, background job only): the kept LOB value, which the
     * statement writer reads to its end, or a value of the bytes or text the driver gave (their value object was
     * released when the row was read).
     */
    @NotNull
    DBDContent toStatementValue(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext context) throws DBException {
        DBDContent content;
        synchronized (this) {
            content = liveContent;
        }
        if (content != null) {
            return content;
        }
        Loaded result = load(monitor);
        if (result.text() != null) {
            return new JDBCContentChars(context, result.text());
        }
        return new JDBCContentBytes(context, result.bytes() == null ? new byte[0] : result.bytes());
    }

    /**
     * The content as a value of a copied statement (Copy As SQL INSERT, SQL IN, EDT) or a copied cell (Duplicate Row, Copy
     * from Row Above), an object of its own made without the database: the
     * text or bytes read already (by the driver, the model or the value panel), or for text {@code wholeText}, the
     * cell's copied text when it is the whole value. Null when only the database has the content (a LOB not read, or
     * read in part): reading it would use the user's session for a copy.
     */
    @Nullable
    DBDContent toCopyValue(@NotNull DBCExecutionContext context, @Nullable String wholeText) {
        Loaded result = loaded;
        if (result != null) {
            if (result.truncated()) {
                return null;
            }
            return result.text() != null
                ? new JDBCContentChars(context, result.text())
                : new JDBCContentBytes(context, result.bytes() == null ? new byte[0] : result.bytes());
        }
        if (isText()) {
            return wholeText == null ? null : new JDBCContentChars(context, wholeText);
        }
        // Binary content in a temporary file or not read is the database's
        byte[] bytes = getBytesInMemory();
        return bytes == null ? null : new JDBCContentBytes(context, bytes);
    }

    /**
     * Whether the content is text (read as characters, saved to a file as UTF-8): the driver gave a string, or the
     * content type is text, JSON or XML.
     */
    boolean isText() {
        Loaded result = loaded;
        if (result != null) {
            return result.text() != null;
        }
        return contentType.startsWith("text") || contentType.endsWith("json") || contentType.endsWith("xml"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Writes the whole content to a file (background job only): from memory when it was read completely, otherwise
     * from the database value, so a file gets more than the {@link #MAX_LOAD_SIZE} the value panel shows.
     */
    void writeTo(@NotNull DBRProgressMonitor monitor, @NotNull Path file) throws DBException {
        Loaded result = loaded;
        if (result != null && !result.truncated()) {
            ResultSetLobFiles.writeLoaded(result.text(), result.bytes(), file);
            return;
        }
        DBDContent content;
        synchronized (this) {
            content = liveContent;
        }
        if (content == null) {
            throw new DBException(EditorMessages.editor_value_released);
        }
        ResultSetLobFiles.writeContent(monitor, content, file, isText());
    }

    /**
     * Releases a value object kept for later reading (the results are cleared).
     */
    void release() {
        DBDContent content;
        synchronized (this) {
            content = liveContent;
            liveContent = null;
        }
        if (content != null) {
            DBUtils.releaseValue(content);
        }
    }
}
