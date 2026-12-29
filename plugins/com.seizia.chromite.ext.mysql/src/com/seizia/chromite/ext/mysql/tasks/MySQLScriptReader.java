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
package com.seizia.chromite.ext.mysql.tasks;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a dump or a script statement by statement, as the mysql and mariadb clients do.
 * <p>
 * 설계: 덤프는 글이 아니다. 이진 값의 바이트가 그대로 들어 있으므로 글자로 바꾸지 않고 바이트로 읽는다. 데이터, 루틴 본문, 문자열, 주석에도 문장처럼 보이는
 * 글이 있을 수 있으므로 따옴표와 주석, {@code DELIMITER}를 {@code mysql}처럼 읽는다. 줄 단위로 읽지 않는다. INSERT 한 줄이 수십 MB일 수 있다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 {@link MySQLDefinerRemover}에서 나눔. 보내기 전에 주석을 살피는 {@link MySQLCommentChecker}도 같은 방법으로 읽는다
 *   (작업 1280, docs/chromite/swing-backup-restore.md "루틴 본문의 주석")
 */
abstract class MySQLScriptReader {

    private static final int BUFFER_SIZE = 65536;
    // More than the longest head of a statement up to its DEFINER with the longest names
    private static final int HEAD_SIZE = 8192;

    static final String VERSION_COMMENT = "/\\*M?!\\d*\\s*"; //$NON-NLS-1$
    private static final Pattern SQL_MODE = Pattern.compile(
        "(?:" + VERSION_COMMENT + ")?SET\\s+sql_mode\\s*=\\s*([^;]*)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Pattern DELIMITER = Pattern.compile("DELIMITER[ \\t]+(\\S+)[^\\n]*", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    private final InputStream input;

    private final byte[] buffer = new byte[BUFFER_SIZE];
    // What is in the buffer: left up to start, looked at up to pos, read up to end
    private int start;
    private int pos;
    private int end;
    private boolean inputEnded;

    private byte[] delimiter = {';'};
    private boolean backslashEscapes = true;

    MySQLScriptReader(@NotNull InputStream input) {
        this.input = input;
    }

    final void read() throws IOException {
        while (skipToStatement()) {
            if (matchHead('S', SQL_MODE) instanceof Matcher matcher) {
                // The bodies of routines are written in the mode they were created with
                backslashEscapes = !matcher.group(1).contains("NO_BACKSLASH_ESCAPES"); //$NON-NLS-1$
            }
            readHead();
            skipStatement();
        }
        leave(pos);
    }

    /**
     * Called at the first byte of each statement.
     */
    protected abstract void readHead() throws IOException;

    /**
     * Called before a DELIMITER line is read.
     */
    protected void readDelimiter() {
    }

    /**
     * Called after each comment that ends with its line.
     */
    protected void readLineComment(boolean inStatement) {
    }

    /**
     * Called after each comment that doesn't end with its line.
     *
     * @param closed false if the script ends inside it
     */
    protected void readBlockComment(boolean inStatement, boolean closed) {
    }

    /**
     * Called with the bytes that will not be looked at again.
     */
    protected void leave(@NotNull byte[] bytes, int from, int length) throws IOException {
    }

    /**
     * Stops at the first byte of a statement: after spaces, comments and DELIMITER lines.
     */
    private boolean skipToStatement() throws IOException {
        while (has(1)) {
            if (buffer[pos] <= ' ' && buffer[pos] >= 0) {
                pos++;
            } else if (!skipComment(false)) {
                Matcher matcher = matchHead('D', DELIMITER);
                if (matcher == null) {
                    return true;
                }
                readDelimiter();
                delimiter = matcher.group(1).getBytes(StandardCharsets.ISO_8859_1);
                pos += matcher.end();
            }
        }
        return false;
    }

    /**
     * Compares the head of the statement here with a pattern.
     *
     * @param first the letter the statement has to begin with, in upper case, if it doesn't begin with a version comment
     */
    @Nullable
    protected final Matcher matchHead(char first, @NotNull Pattern pattern) throws IOException {
        byte b = buffer[pos];
        // Most statements are large INSERTs: don't make a text of their beginning
        if (b != '/' && (b & ~0x20) != first) {
            return null;
        }
        Matcher matcher = pattern.matcher(getHead());
        return matcher.lookingAt() ? matcher : null;
    }

    /**
     * The beginning of the statement here, one character for each byte.
     */
    @NotNull
    protected final String getHead() throws IOException {
        has(HEAD_SIZE);
        return new String(buffer, pos, Math.min(end - pos, HEAD_SIZE), StandardCharsets.ISO_8859_1);
    }

    @NotNull
    protected final String getDelimiter() {
        return new String(delimiter, StandardCharsets.ISO_8859_1);
    }

    /**
     * Leaves out a part of the statement here and goes on after it.
     */
    protected final void leaveOut(int from, int to) throws IOException {
        int statement = pos;
        leave(statement + from);
        start = pos = statement + to;
    }

    private void skipStatement() throws IOException {
        while (has(1)) {
            byte b = buffer[pos];
            if (b == delimiter[0] && isDelimiter()) {
                pos += delimiter.length;
                return;
            }
            if (b == '\'' || b == '"' || b == '`') {
                skipQuoted(b);
            } else if (b != '-' && b != '#' && b != '/' || !skipComment(true)) {
                pos++;
            }
        }
    }

    private boolean isDelimiter() throws IOException {
        if (!has(delimiter.length)) {
            return false;
        }
        for (int i = 1; i < delimiter.length; i++) {
            if (buffer[pos + i] != delimiter[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * A doubled quote ends a string and begins the next one, which comes to the same.
     */
    private void skipQuoted(byte quote) throws IOException {
        boolean escapes = backslashEscapes && quote != '`';
        pos++;
        while (has(1)) {
            byte b = buffer[pos++];
            if (b == quote) {
                return;
            }
            if (b == '\\' && escapes && has(1)) {
                pos++;
            }
        }
    }

    /**
     * Skips a comment, if there is one here. {@code /*!50003} is not a comment: the server runs what is in it.
     */
    private boolean skipComment(boolean inStatement) throws IOException {
        byte b = buffer[pos];
        if (b == '#' || b == '-' && has(2) && buffer[pos + 1] == '-' && (!has(3) || buffer[pos + 2] <= ' ' && buffer[pos + 2] >= 0)) {
            while (has(1) && buffer[pos] != '\n') {
                pos++;
            }
            readLineComment(inStatement);
            return true;
        }
        if (b != '/' || !has(2) || buffer[pos + 1] != '*' || has(3) && buffer[pos + 2] == '!' ||
            has(4) && buffer[pos + 2] == 'M' && buffer[pos + 3] == '!'
        ) {
            return false;
        }
        pos += 2;
        boolean closed = false;
        while (!closed && has(1)) {
            if (buffer[pos++] == '*' && has(1) && buffer[pos] == '/') {
                pos++;
                closed = true;
            }
        }
        readBlockComment(inStatement, closed);
        return true;
    }

    /**
     * Reads until the buffer has this many bytes from the current position.
     *
     * @return false if the script ends before
     */
    private boolean has(int count) throws IOException {
        while (end - pos < count && !inputEnded) {
            if (pos + count > buffer.length) {
                leave(pos);
                System.arraycopy(buffer, pos, buffer, 0, end - pos);
                end -= pos;
                start = pos = 0;
            }
            int size = input.read(buffer, end, buffer.length - end);
            if (size < 0) {
                inputEnded = true;
            } else {
                end += size;
            }
        }
        return end - pos >= count;
    }

    private void leave(int to) throws IOException {
        leave(buffer, start, to - start);
        start = to;
    }
}
