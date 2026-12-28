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
package com.seizia.chromite.tools.transfer.stream.importer;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import org.jkiss.utils.io.ByteOrderMark;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;

/**
 * 가져올 파일을 설정에서 고른 인코딩으로 읽는다. 그 인코딩의 글이 아닌 바이트를 만나면 파일, 줄, 인코딩을 말하는 오류로 끝난다.
 * <p>
 * 설계
 * <ul>
 * <li>{@link java.io.InputStreamReader}는 읽지 못한 바이트를 U+FFFD로 바꿔 준다. 그 글이 값으로 저장되면 원래 글을 되찾을 수 없으므로 바꾸지 않고
 * 거절한다. 인코딩을 짐작하지도 않는다: 사용자가 고른 값이 있고, 다른 인코딩으로도 읽히는 파일이 많다.</li>
 * <li>오류를 말하도록 만든 {@code InputStreamReader}는 오류 앞에서 이미 읽은 글을 버리므로 몇 번째 줄인지 알 수 없다. 그래서 바이트를 여기서 풀고,
 * 오류 앞의 글을 먼저 다 준다.</li>
 * <li>파일이 다른 인코딩의 바이트 순서 표시로 시작하면 첫 글자를 주기 전에 거절한다. 한 바이트 인코딩은 모든 바이트를 글자로 읽어 다른 오류가 나지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1078, docs/chromite/swing-data-transfer.md "가져올 파일의 인코딩")
 */
public class ImportFileReader extends Reader {

    private static final int BUFFER_SIZE = 64 * 1024;
    private static final char BYTE_ORDER_MARK = '\uFEFF';

    private final InputStream in;
    private final Path file;
    private final CharsetDecoder decoder;
    private final ByteBuffer bytes = ByteBuffer.allocate(BUFFER_SIZE).limit(0);
    private final CharBuffer chars = CharBuffer.allocate(BUFFER_SIZE).limit(0);
    private boolean endOfBytes;
    private boolean endOfText;
    private long linesRead;
    private char lastChar;

    /**
     * @param in       the bytes of the file; closed with this reader
     * @param file     the file that an error names
     * @param encoding the encoding chosen for the file
     * @throws IOException the file can't be read, it starts with the byte order mark of another encoding, or Java has no such encoding
     */
    public ImportFileReader(@NotNull InputStream in, @NotNull Path file, @NotNull String encoding) throws IOException {
        this.in = in;
        this.file = file;
        Charset charset;
        try {
            charset = Charset.forName(encoding);
        } catch (IllegalArgumentException e) {
            throw new FormatException(NLS.bind(DTMessages.stream_import_unknown_encoding, encoding));
        }
        this.decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        while (bytes.remaining() < Integer.BYTES && !endOfBytes) {
            readBytes();
        }
        checkByteOrderMark();
        if (readChars() && chars.charAt(0) == BYTE_ORDER_MARK) {
            chars.get();
        }
    }

    @Override
    public int read(@NotNull char[] buffer, int offset, int length) throws IOException {
        if (length == 0) {
            return 0;
        }
        while (!chars.hasRemaining()) {
            if (!readChars()) {
                return -1;
            }
        }
        int count = Math.min(length, chars.remaining());
        chars.get(buffer, offset, count);
        return count;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }

    private void checkByteOrderMark() throws IOException {
        ByteOrderMark mark = Arrays.stream(ByteOrderMark.values())
            // The mark of UTF-32LE starts with that of UTF-16LE
            .sorted(Comparator.comparingInt(ByteOrderMark::length).reversed())
            .filter(m -> bytes.remaining() >= m.length() && bytes.slice(0, m.length()).equals(ByteBuffer.wrap(m.getBytes())))
            .findFirst().orElse(null);
        if (mark == null) {
            return;
        }
        String text;
        try {
            text = decoder.decode(ByteBuffer.wrap(mark.getBytes())).toString();
        } catch (CharacterCodingException e) {
            text = null;
        }
        decoder.reset();
        // UTF-16 and UTF-32 take the mark of either byte order and leave it out
        if (text == null || !text.isEmpty() && !text.equals(String.valueOf(BYTE_ORDER_MARK))) {
            throw new FormatException(
                NLS.bind(DTMessages.stream_import_other_byte_order_mark, new Object[]{file, mark.getCharset(), decoder.charset()}));
        }
    }

    /**
     * @return false at the end of the file
     * @throws FormatException the next bytes are no text; everything before them has been read
     */
    private boolean readChars() throws IOException {
        if (endOfText) {
            return false;
        }
        chars.clear();
        while (true) {
            CoderResult result = decoder.decode(bytes, chars, endOfBytes);
            if (endOfBytes && result.isUnderflow()) {
                decoder.flush(chars);
                endOfText = true;
            }
            if (chars.position() > 0 || endOfText) {
                chars.flip();
                countLines();
                return chars.hasRemaining();
            }
            if (result.isError()) {
                chars.flip();
                throw new FormatException(
                    NLS.bind(DTMessages.stream_import_bytes_not_in_encoding, new Object[]{file, linesRead + 1, decoder.charset()}));
            }
            readBytes();
        }
    }

    private void readBytes() throws IOException {
        bytes.compact();
        int count = in.read(bytes.array(), bytes.position(), bytes.remaining());
        if (count < 0) {
            endOfBytes = true;
        } else {
            bytes.position(bytes.position() + count);
        }
        bytes.flip();
    }

    private void countLines() {
        for (int i = chars.position(); i < chars.limit(); i++) {
            char c = chars.get(i);
            if (c == '\r' || c == '\n' && lastChar != '\r') {
                linesRead++;
            }
            lastChar = c;
        }
    }

    /**
     * The file can't be read with the chosen settings. The message is for the user.
     */
    public static class FormatException extends IOException {
        FormatException(@NotNull String message) {
            super(message);
        }
    }
}
