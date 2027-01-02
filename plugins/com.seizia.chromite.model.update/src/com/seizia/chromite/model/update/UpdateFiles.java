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
package com.seizia.chromite.model.update;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * File helpers of the updates folder.
 *
 * 설계: 업데이트 폴더({@link UpdateService#defaultFolder()}) 안의 버전 폴더만 지운다. 심볼릭 링크는 따라가지 않는다
 * ({@link Files#walk}의 기본값). 지우지 못한 파일은 남기고 다음 차례에 다시 받거나 확인한다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/auto-update.md)
 * - 2027-01-02 {@link #copy}: 사용자가 고른 파일을 업데이트 폴더로 복사 (작업 1442, docs/chromite/auto-update.md "파일에서 업데이트")
 */
final class UpdateFiles {

    private UpdateFiles() {
    }

    /**
     * Copies the bytes of {@code source} into the new file {@code target}, and nothing else of it (no mark of its origin, as
     * with a download).
     *
     * @param stopped polled between reads; true ends the copy
     * @return the SHA-256 of the bytes written, or null when stopped
     */
    @Nullable
    static String copy(@NotNull Path source, @NotNull Path target, long maxBytes, @NotNull BooleanSupplier stopped) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256"); //$NON-NLS-1$
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        long bytes = 0;
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(source); OutputStream out = Files.newOutputStream(target)) {
            for (int n; (n = in.read(buffer)) > 0; ) {
                if (stopped.getAsBoolean()) {
                    return null;
                }
                bytes += n;
                if (bytes > maxBytes) {
                    throw new IOException("The file is larger than " + maxBytes + " bytes"); //$NON-NLS-1$ //$NON-NLS-2$
                }
                out.write(buffer, 0, n);
                digest.update(buffer, 0, n);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static void deleteTree(@NotNull Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // (left for the next round)
                }
            });
        } catch (IOException ignored) {
            // (left for the next round)
        }
    }
}
