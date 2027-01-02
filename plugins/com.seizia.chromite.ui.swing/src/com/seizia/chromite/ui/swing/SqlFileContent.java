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

import com.seizia.chromite.model.sql.SQLFileText;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.utils.WholeFileWriter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SQL 파일 하나의 내용과 저장 형식(문자 집합, BOM, 줄바꿈).
 *
 * 설계: 글은 파일에 있는 줄바꿈 그대로 둔다. 편집기는 {@code \n}만 다루므로 문서에는 {@link #editorText}를 넣고, 원래 줄바꿈은 문서가 기억해
 * ({@link SqlDocument}) 실행하고 저장할 때 되돌린다. 문자 집합은 BOM(UTF-8, UTF-16 LE/BE)이 있으면 그것을 따르고 저장할 때 BOM도 다시 쓴다.
 * BOM이 없으면 UTF-8로 엄격하게 읽고(잘못된 바이트가 있으면 실패), UTF-8이 아니면 운영체제 기본 문자 집합
 * ({@code native.encoding}, 예: 한국어 Windows의 MS949)으로 읽는다. 대체 문자로 읽은 뒤 저장해 원본을 망가뜨리지 않기 위해서다.
 * 저장도 같은 이유로 그 문자 집합으로 표현할 수 없는 글자가 있으면 쓰지 않고 실패한다.
 * 새 줄에 쓸 줄바꿈({@link #lineSeparator})은 글의 첫 줄바꿈이다. 새 창에 넣는 생성 스크립트({@link #newFile})도 같다: 값 안의 줄바꿈을 저장하면서
 * 바꾸면 저장한 파일은 다른 값을 넣는다. 줄바꿈이 없는 새 쿼리는 아직 정해지지 않았고(null), 저장할 때 플랫폼의 줄바꿈으로 정한다.
 *
 * 변경 이력:
 * - 2026-11-06 E단계: 최초 작성 (docs/chromite/swing-frontend.md "구현 현황 — E단계")
 *
 * @param text          the text with the line breaks of the file
 * @param charset       character set of the file
 * @param bom           whether the file starts with a byte order mark
 * @param lineSeparator line break of new lines, null when the text has none to follow and was never saved: {@code \n}, and
 *                      the platform's when it is written
 * @param fileHash      hash of the file's bytes that this content was read from or written as; null for a text that is in no file
 * - 2026-11-06 화면 문구를 CoreMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 {@link #parse}: 디스크에 없는 파일 바이트(Query Library 묶음 파일의 항목)도 같은 규칙으로 읽음 (docs/chromite/swing-query-library.md "공유")
 * - 2026-12-02 생성자가 글의 줄바꿈을 {@code \n}으로 바꿈({@link #toEditorText}, 앱 변경 #217): Generate SQL ▸ DDL 같은 생성 스크립트의 CR이
 *   편집기 문서에 들어가고, 저장한 파일의 줄바꿈이 {@code \r\r\n}이나 CRLF·LF 섞임이 됐다 (docs/chromite/swing-sql-editor-plus.md "SQL 서식과 편집 명령")
 * - 2026-12-02 {@link #fromEditorText}: 작업 단계·이벤트 본문처럼 서버 글을 고쳐 돌려보내는 대화상자가 원래 글의 줄바꿈으로 되돌림(앱 변경 #223).
 *   고치지 않은 글은 원래 글 그대로라 서버에 바뀐 것이 없다 (docs/chromite/swing-sql-editor-plus.md "대화상자와 패널의 줄바꿈")
 * - 2026-12-28 읽는 규칙을 {@link #decode}로 나눔: 결과 칸에 불러오는 글 파일도 같은 규칙으로 읽는다. 시스템 문자 집합이 UTF-8이면 "UTF-8도 UTF-8도
 *   아니다" 대신 올바른 UTF-8이 아니라고 알린다 (작업 1061, docs/chromite/swing-grid-editing.md "글 파일의 문자 집합")
 * - 2026-12-29 읽는 규칙을 스크립트 작업, {@code @include}와 함께 쓰는 {@link SQLFileText}로 옮김 (작업 1079, docs/chromite/script-file-charset.md)
 * - 2026-12-29 {@link #write}: 디스크가 가득 차도 파일의 옛 내용이 남음 (작업 1213, docs/chromite/settings-files.md "사용자의 파일")
 * - 2026-12-30 글의 줄바꿈을 바꾸지 않음: 섞인 줄바꿈이 저장할 때 첫 줄바꿈 하나로 바뀌었고, 문자열 값 안의 CRLF가 LF로 실행됐다
 *   (작업 1325, docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 * - 2026-12-30 {@link #newFile(String, String)}: Modify 창의 새 줄이 정의의 줄바꿈을 받음 (작업 1325, docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 * - 2027-01-02 {@link #fileHash}: 저장할 때 다른 프로그램이 바꾼 파일을 알아봄. 바이트로 비교하는 이유: 같은 글을 다른 문자 집합으로 바꿔 쓴 것도 변경이다
 *   (작업 1488, docs/chromite/swing-sql-editor-plus.md "저장할 때 디스크의 파일과 비교")
 */
record SqlFileContent(
    @NotNull String text,
    @NotNull Charset charset,
    boolean bom,
    @Nullable String lineSeparator,
    @Nullable String fileHash
) {

    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final byte[] UTF16LE_BOM = {(byte) 0xFF, (byte) 0xFE};
    private static final byte[] UTF16BE_BOM = {(byte) 0xFE, (byte) 0xFF};

    /**
     * A content that is in no file, or not as it is there.
     */
    SqlFileContent(@NotNull String text, @NotNull Charset charset, boolean bom, @Nullable String lineSeparator) {
        this(text, charset, bom, lineSeparator, null);
    }

    /**
     * The text with the editor's line breaks: {@code \r\n} and {@code \r} become {@code \n}.
     */
    @NotNull
    static String toEditorText(@NotNull String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n'); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Editor text that goes back where {@code original} came from (a job step, an event body): {@code original} itself
     * when the text is unchanged, else the text with the line break of {@code original} (CRLF if its first line break is
     * {@code \r\n}).
     */
    @NotNull
    static String fromEditorText(@NotNull String text, @NotNull String original) {
        if (text.equals(toEditorText(original))) {
            return original;
        }
        int lineBreak = original.indexOf('\n');
        return lineBreak > 0 && original.charAt(lineBreak - 1) == '\r' ? text.replace("\n", "\r\n") : text; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Format of a new (never saved) query: UTF-8 without BOM, the line breaks of its text; without one the platform's
     * (CRLF on Windows, as SSMS).
     */
    @NotNull
    static SqlFileContent newFile(@NotNull String text) {
        return newFile(text, getLineSeparator(text));
    }

    /**
     * As {@link #newFile(String)} for a text whose first line doesn't tell the line break of the new lines (an object's
     * definition after a header that the server writes).
     */
    @NotNull
    static SqlFileContent newFile(@NotNull String text, @Nullable String lineSeparator) {
        return new SqlFileContent(text, StandardCharsets.UTF_8, false, lineSeparator);
    }

    /**
     * The line break that new lines of a text get: that of its first line that ends with {@code \n}, a CR alone when no
     * line does, null for a text without line breaks.
     */
    @Nullable
    private static String getLineSeparator(@NotNull String text) {
        int lineBreak = text.indexOf('\n');
        if (lineBreak < 0) {
            return text.indexOf('\r') < 0 ? null : "\r"; //$NON-NLS-1$
        }
        return lineBreak > 0 && text.charAt(lineBreak - 1) == '\r' ? "\r\n" : "\n"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    static SqlFileContent read(@NotNull Path file) throws IOException {
        return parse(Files.readAllBytes(file));
    }

    /**
     * The content of file bytes that are not on disk (an entry of a Query Library archive).
     */
    @NotNull
    static SqlFileContent parse(@NotNull byte[] bytes) throws IOException {
        SQLFileText decoded = decode(bytes);
        return new SqlFileContent(decoded.text(), decoded.charset(), decoded.bom(), getLineSeparator(decoded.text()), hash(bytes));
    }

    /**
     * Decodes a text file by the rule of script files ({@link SQLFileText#decode}), with the reason of a refusal in the
     * language of the app.
     *
     * @throws IOException the bytes are not text in that encoding
     */
    @NotNull
    static SQLFileText decode(@NotNull byte[] bytes) throws IOException {
        try {
            return SQLFileText.decode(bytes);
        } catch (SQLFileText.InvalidTextException e) {
            throw new IOException(NLS.bind(e.isNativeCharset() ? CoreMessages.sql_file_neither : CoreMessages.sql_file_invalid_text,
                e.getCharset().displayName()), e);
        }
    }

    /**
     * The text for the editor: every line break is {@code \n}.
     */
    @NotNull
    String editorText() {
        return toEditorText(text);
    }

    /**
     * This content as it is in the file once it was written.
     */
    @NotNull
    SqlFileContent written() {
        if (lineSeparator != null) {
            return this;
        }
        String platform = System.lineSeparator();
        // The new lines are \n; a CRLF or a CR in the text came with it
        String written = "\r\n".equals(platform) ? text.replace("\r\n", "\n").replace("\n", platform) : text; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        return new SqlFileContent(written, charset, bom, platform);
    }

    /**
     * The same format with other text, which has its own line breaks.
     */
    @NotNull
    SqlFileContent withText(@NotNull String newText) {
        return new SqlFileContent(newText, charset, bom, lineSeparator);
    }

    /**
     * Writes the text in this format. Nothing is written if a character can't be encoded.
     *
     * @return the content as it is in the file now
     */
    @NotNull
    SqlFileContent write(@NotNull Path file) throws IOException {
        byte[] bytes = encode();
        WholeFileWriter.writeInPlace(file, bytes);
        SqlFileContent written = written();
        return new SqlFileContent(written.text, charset, bom, written.lineSeparator, hash(bytes));
    }

    @NotNull
    static String hash(@NotNull byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); //$NON-NLS-1$
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform has it
            throw new IllegalStateException(e);
        }
    }

    /**
     * The bytes of the file.
     *
     * @throws IOException a character can't be encoded
     */
    @NotNull
    byte[] encode() throws IOException {
        CharsetEncoder encoder = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer encoded;
        try {
            encoded = encoder.encode(CharBuffer.wrap(written().text));
        } catch (CharacterCodingException e) {
            throw new IOException(NLS.bind(CoreMessages.sql_file_unmappable, charset.displayName()), e);
        }
        byte[] bomBytes = !bom ? new byte[0]
            : charset == StandardCharsets.UTF_16LE ? UTF16LE_BOM
            : charset == StandardCharsets.UTF_16BE ? UTF16BE_BOM
            : UTF8_BOM;
        byte[] bytes = new byte[bomBytes.length + encoded.remaining()];
        System.arraycopy(bomBytes, 0, bytes, 0, bomBytes.length);
        encoded.get(bytes, bomBytes.length, encoded.remaining());
        return bytes;
    }
}
