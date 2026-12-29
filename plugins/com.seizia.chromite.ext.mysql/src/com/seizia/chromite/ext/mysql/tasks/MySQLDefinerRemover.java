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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.function.LongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copies a dump of mysqldump or mariadb-dump without the DEFINER clauses of its views, triggers, routines and events.
 * <p>
 * 설계: DEFINER는 개체를 만드는 문장의 머리에서만 지운다. 데이터, 루틴 본문, 문자열, 주석에도 같은 글이 있을 수 있다. 나머지는 바이트 그대로 옮긴다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 처음 만듦 (작업 1279, docs/chromite/swing-backup-restore.md "DEFINER 제거")
 * - 2026-12-29 읽는 부분을 {@link MySQLScriptReader}로 옮김 (작업 1280, 같은 문서 "루틴 본문의 주석")
 */
final class MySQLDefinerRemover extends MySQLScriptReader {

    private static final int PROGRESS_INTERVAL_MS = 300;

    private static final String NAME = "`(?:[^`]|``)*+`"; //$NON-NLS-1$
    // CREATE DEFINER=`u`@`h` PROCEDURE, or with each part in a version comment of its own (triggers, events), or a view, with its
    // algorithm before. A role of MariaDB has no host.
    private static final Pattern DEFINER = Pattern.compile(
        "(?:" + VERSION_COMMENT + ")?CREATE(?:\\s+OR\\s+REPLACE)?(?:\\s+ALGORITHM\\s*=\\s*\\w+)?\\s*(?:\\*/\\s*)?" + //$NON-NLS-1$ //$NON-NLS-2$
            "(?:" + VERSION_COMMENT + ")?(DEFINER\\s*=\\s*" + NAME + "(?:@" + NAME + ")?)", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        Pattern.CASE_INSENSITIVE);

    private final OutputStream output;
    private final LongConsumer progress;

    private long written;
    private long progressTime;

    MySQLDefinerRemover(@NotNull InputStream input, @NotNull OutputStream output, @NotNull LongConsumer progress) {
        super(input);
        this.output = output;
        this.progress = progress;
    }

    /**
     * @return number of bytes written
     */
    long run() throws IOException {
        read();
        return written;
    }

    @Override
    protected void readHead() throws IOException {
        Matcher matcher = matchHead('C', DEFINER);
        if (matcher != null) {
            leaveOut(matcher.start(1), matcher.end(1));
        }
    }

    @Override
    protected void leave(@NotNull byte[] bytes, int from, int length) throws IOException {
        output.write(bytes, from, length);
        written += length;
        long time = System.currentTimeMillis();
        if (time - progressTime > PROGRESS_INTERVAL_MS) {
            progress.accept(written);
            progressTime = time;
        }
    }
}
