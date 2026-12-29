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
package com.seizia.chromite.model.sql;

import org.jkiss.code.NotNull;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * The text of a script file and how the file stores it.
 *
 * 설계: 스크립트 파일을 글로 읽는 곳(쿼리 창, {@code @include}, SQL 스크립트 작업, Agent의 라이브러리 도구)이 모두 이 규칙 하나를 쓴다:
 * BOM(UTF-8, UTF-16)을 따르고, 없으면 UTF-8, UTF-8이 아니면 운영체제 문자 집합({@code native.encoding}, 예: 한국어 Windows의 MS949)이다.
 * 곳마다 규칙이 다르면 창에서 열리는 파일을 예약 작업이 거절하거나, 읽지 못한 글자가 대체 문자로 바뀌어 DB에 들어간다. 그래서 대체 문자로
 * 읽는 일이 없고, 어느 문자 집합으로도 읽지 못하면 {@link InvalidTextException}이다. 명령줄 클라이언트에 넘기는 파일은 이 규칙으로 읽지 않는다:
 * 파일이 자기 문자 집합을 스스로 적거나 글이 아닌 바이트를 담을 수 있어 바이트 그대로 보낸다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성: {@code @include}와 쿼리 창이 따로 갖고 있던 같은 규칙을 모음 (작업 1079, docs/chromite/script-file-charset.md)
 *
 * @param text    the text with its line breaks as they are, without the byte order mark
 * @param charset character set of the file
 * @param bom     whether the file starts with a byte order mark
 */
public record SQLFileText(@NotNull String text, @NotNull Charset charset, boolean bom) {

    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final byte[] UTF16LE_BOM = {(byte) 0xFF, (byte) 0xFE};
    private static final byte[] UTF16BE_BOM = {(byte) 0xFE, (byte) 0xFF};

    /**
     * The bytes are not text in the encodings a script file may have. Has no cause: the message says it all, and what shows
     * the innermost cause of a failure must not show the decoder's "Input length = 1".
     */
    public static final class InvalidTextException extends IOException {
        private final Charset charset;
        private final boolean nativeCharset;

        private InvalidTextException(@NotNull Charset charset, boolean nativeCharset) {
            super(nativeCharset ? "The file is neither UTF-8 nor " + charset.displayName() + " text"
                : "The file is not valid " + charset.displayName() + " text");
            this.charset = charset;
            this.nativeCharset = nativeCharset;
        }

        /**
         * The last encoding that was tried.
         */
        @NotNull
        public Charset getCharset() {
            return charset;
        }

        /**
         * Whether that is the system's native encoding, tried because the file is not UTF-8.
         */
        public boolean isNativeCharset() {
            return nativeCharset;
        }
    }

    /**
     * Decodes the bytes of a file: the byte order mark decides, else UTF-8, else the system's native encoding. Never with
     * replacement characters.
     *
     * @throws InvalidTextException the bytes are not text in that encoding
     */
    @NotNull
    public static SQLFileText decode(@NotNull byte[] bytes) throws InvalidTextException {
        Charset charset = StandardCharsets.UTF_8;
        int bomLength = 0;
        if (startsWith(bytes, UTF8_BOM)) {
            bomLength = UTF8_BOM.length;
        } else if (startsWith(bytes, UTF16LE_BOM)) {
            charset = StandardCharsets.UTF_16LE;
            bomLength = UTF16LE_BOM.length;
        } else if (startsWith(bytes, UTF16BE_BOM)) {
            charset = StandardCharsets.UTF_16BE;
            bomLength = UTF16BE_BOM.length;
        }
        try {
            return new SQLFileText(decode(bytes, bomLength, charset), charset, bomLength > 0);
        } catch (CharacterCodingException e) {
            Charset nativeCharset = getNativeCharset();
            if (bomLength > 0 || nativeCharset.equals(charset)) {
                throw new InvalidTextException(charset, false);
            }
            // No BOM and not UTF-8: a legacy file in the system's native encoding
            try {
                return new SQLFileText(decode(bytes, 0, nativeCharset), nativeCharset, false);
            } catch (CharacterCodingException e2) {
                throw new InvalidTextException(nativeCharset, true);
            }
        }
    }

    @NotNull
    private static String decode(@NotNull byte[] bytes, int offset, @NotNull Charset charset) throws CharacterCodingException {
        return charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset))
            .toString();
    }

    @NotNull
    private static Charset getNativeCharset() {
        String name = System.getProperty("native.encoding"); //$NON-NLS-1$
        try {
            return name != null ? Charset.forName(name) : Charset.defaultCharset();
        } catch (IllegalArgumentException e) {
            return Charset.defaultCharset();
        }
    }

    private static boolean startsWith(@NotNull byte[] bytes, @NotNull byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
