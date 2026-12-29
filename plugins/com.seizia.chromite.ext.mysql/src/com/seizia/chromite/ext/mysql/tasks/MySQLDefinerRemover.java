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
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.LongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copies a dump of mysqldump or mariadb-dump without the DEFINER clauses of its views, triggers, routines and events.
 * <p>
 * 설계: 덤프는 글이 아니다. 이진 값의 바이트가 그대로 들어 있으므로 글자로 바꾸지 않고 바이트로 옮긴다. DEFINER는 개체를 만드는 문장의 머리에서만 지운다.
 * 데이터, 루틴 본문, 문자열, 주석에도 같은 글이 있을 수 있으므로 문장의 시작을 알아야 하고, 그래서 따옴표와 주석, {@code DELIMITER}를 {@code mysql}처럼 읽는다.
 * 줄 단위로 읽지 않는다. INSERT 한 줄이 수십 MB일 수 있다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 처음 만듦 (작업 1279, docs/chromite/swing-backup-restore.md "DEFINER 제거")
 */
final class MySQLDefinerRemover {

    private static final int BUFFER_SIZE = 65536;
    // More than the longest head of a statement up to its DEFINER with the longest names
    private static final int HEAD_SIZE = 8192;
    private static final int PROGRESS_INTERVAL_MS = 300;

    private static final String VERSION_COMMENT = "/\\*M?!\\d*\\s*"; //$NON-NLS-1$
    private static final String NAME = "`(?:[^`]|``)*+`"; //$NON-NLS-1$
    // CREATE DEFINER=`u`@`h` PROCEDURE, or with each part in a version comment of its own (triggers, events), or a view, with its
    // algorithm before. A role of MariaDB has no host.
    private static final Pattern DEFINER = Pattern.compile(
        "(?:" + VERSION_COMMENT + ")?CREATE(?:\\s+OR\\s+REPLACE)?(?:\\s+ALGORITHM\\s*=\\s*\\w+)?\\s*(?:\\*/\\s*)?" + //$NON-NLS-1$ //$NON-NLS-2$
            "(?:" + VERSION_COMMENT + ")?(DEFINER\\s*=\\s*" + NAME + "(?:@" + NAME + ")?)", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        Pattern.CASE_INSENSITIVE);
    private static final Pattern SQL_MODE = Pattern.compile(
        "(?:" + VERSION_COMMENT + ")?SET\\s+sql_mode\\s*=\\s*([^;]*)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$ //$NON-NLS-2$
    private static final Pattern DELIMITER = Pattern.compile("DELIMITER[ \\t]+(\\S+)[^\\n]*", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    private final InputStream input;
    private final OutputStream output;
    private final LongConsumer progress;

    private final byte[] buffer = new byte[BUFFER_SIZE];
    // What is in the buffer: written up to start, looked at up to pos, read up to end
    private int start;
    private int pos;
    private int end;
    private boolean inputEnded;
    private long written;
    private long progressTime;

    private byte[] delimiter = {';'};
    private boolean backslashEscapes = true;

    MySQLDefinerRemover(@NotNull InputStream input, @NotNull OutputStream output, @NotNull LongConsumer progress) {
        this.input = input;
        this.output = output;
        this.progress = progress;
    }

    /**
     * @return number of bytes written
     */
    long run() throws IOException {
        while (skipToStatement()) {
            readHead();
            skipStatement();
        }
        write(pos);
        return written;
    }

    /**
     * Stops at the first byte of a statement: after spaces, comments and DELIMITER lines.
     */
    private boolean skipToStatement() throws IOException {
        while (has(1)) {
            if (buffer[pos] <= ' ' && buffer[pos] >= 0) {
                pos++;
            } else if (!skipComment()) {
                Matcher matcher = matchHead('D', DELIMITER);
                if (matcher == null) {
                    return true;
                }
                delimiter = matcher.group(1).getBytes(StandardCharsets.ISO_8859_1);
                pos += matcher.end();
            }
        }
        return false;
    }

    private void readHead() throws IOException {
        Matcher matcher = matchHead('C', DEFINER);
        if (matcher != null) {
            int statement = pos;
            write(statement + matcher.start(1));
            start = pos = statement + matcher.end(1);
            return;
        }
        // The bodies of routines are written in the mode they were created with
        matcher = matchHead('S', SQL_MODE);
        if (matcher != null) {
            backslashEscapes = !matcher.group(1).contains("NO_BACKSLASH_ESCAPES"); //$NON-NLS-1$
        }
    }

    @Nullable
    private Matcher matchHead(char first, @NotNull Pattern pattern) throws IOException {
        byte b = buffer[pos];
        // Most statements are large INSERTs: don't make a text of their beginning
        if (b != '/' && (b & ~0x20) != first) {
            return null;
        }
        has(HEAD_SIZE);
        // One character for each byte
        Matcher matcher = pattern.matcher(new String(buffer, pos, Math.min(end - pos, HEAD_SIZE), StandardCharsets.ISO_8859_1));
        return matcher.lookingAt() ? matcher : null;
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
            } else if (b != '-' && b != '#' && b != '/' || !skipComment()) {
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
    private boolean skipComment() throws IOException {
        byte b = buffer[pos];
        if (b == '#' || b == '-' && has(2) && buffer[pos + 1] == '-' && (!has(3) || buffer[pos + 2] <= ' ' && buffer[pos + 2] >= 0)) {
            while (has(1) && buffer[pos] != '\n') {
                pos++;
            }
            return true;
        }
        if (b != '/' || !has(3) || buffer[pos + 1] != '*' || buffer[pos + 2] == '!' ||
            buffer[pos + 2] == 'M' && has(4) && buffer[pos + 3] == '!'
        ) {
            return false;
        }
        pos += 2;
        while (has(1)) {
            if (buffer[pos++] == '*' && has(1) && buffer[pos] == '/') {
                pos++;
                break;
            }
        }
        return true;
    }

    /**
     * Reads until the buffer has this many bytes from the current position.
     *
     * @return false if the dump ends before
     */
    private boolean has(int count) throws IOException {
        while (end - pos < count && !inputEnded) {
            if (pos + count > buffer.length) {
                write(pos);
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

    private void write(int to) throws IOException {
        if (to > start) {
            output.write(buffer, start, to - start);
            written += to - start;
            start = to;
        }
        long time = System.currentTimeMillis();
        if (time - progressTime > PROGRESS_INTERVAL_MS) {
            progress.accept(written);
            progressTime = time;
        }
    }
}
