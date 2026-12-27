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
package com.seizia.chromite.tools.transfer.stream;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Counts the bytes of an export file and remembers the first write error.
 * <p>
 * 설계: 텍스트 형식은 {@link java.io.PrintWriter}로 쓰는데 그 클래스는 쓰기 오류를 삼킨다. 그래서 파일 바로 위의 이 스트림이 첫 오류를 기억하고
 * {@link #checkFailure()}로 돌려준다. 한 번 실패한 뒤에는 더 쓰지 않는다: 뒤의 쓰기가 성공하면 가운데 행만 빠진 파일이 된다.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 첫 쓰기 오류를 기억함. 한 번 실패한 쓰기가 조용히 넘어가 행이 빠진 CSV가 성공으로 끝났다 (작업 892,
 *   docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 */
public class StatOutputStream extends OutputStream {
    private final OutputStream stream;
    private long bytesWritten = 0;
    @Nullable
    private IOException failure;

    public StatOutputStream(OutputStream stream) {
        this.stream = stream;
    }

    public long getBytesWritten() {
        return bytesWritten;
    }

    /**
     * Throws the first write error, if there was one.
     */
    public void checkFailure() throws IOException {
        if (failure != null) {
            // Not the same object again: a caller may add one of its throws to the other as suppressed
            throw new IOException(failure.getMessage(), failure);
        }
    }

    @NotNull
    private IOException fail(@NotNull IOException e) {
        if (failure == null) {
            failure = e;
        }
        return e;
    }

    @Override
    public void write(int b) throws IOException {
        checkFailure();
        try {
            stream.write(b);
        } catch (IOException e) {
            throw fail(e);
        }
        bytesWritten++;
    }

    @Override
    public void write(@NotNull byte[] b) throws IOException {
        write(b, 0, b.length);
    }

    @Override
    public void write(@NotNull byte[] b, int off, int len) throws IOException {
        checkFailure();
        try {
            stream.write(b, off, len);
        } catch (IOException e) {
            throw fail(e);
        }
        bytesWritten += len;
    }

    @Override
    public void flush() throws IOException {
        checkFailure();
        try {
            stream.flush();
        } catch (IOException e) {
            throw fail(e);
        }
    }

    @Override
    public void close() throws IOException {
        try {
            stream.close();
        } catch (IOException e) {
            throw fail(e);
        }
    }
}
