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
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * The update files in the company's folder.
 *
 * 설계: 목록 파일을 따로 두게 하지 않고 배포 파일의 이름만 본다: 관리자는 받은 파일을 그대로 넣으면 된다. 이름은 어느 파일을 복사할지만 정하고,
 * 그 폴더에서는 아무것도 확인하거나 실행하지 않는다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1444, docs/chromite/auto-update.md "회사 폴더")
 */
final class UpdateFolder {

    /**
     * @param modified with the size, whether the file is the same after its copy
     */
    record Found(@NotNull String version, @NotNull Path file, long size, long modified) {
    }

    private UpdateFolder() {
    }

    /**
     * The files of this platform directly in {@code folder}. Can take long, or hang, on a share.
     */
    @NotNull
    static List<Found> list(@NotNull Path folder, @NotNull UpdateTarget here) throws IOException {
        List<Found> found = new ArrayList<>();
        try (DirectoryStream<Path> children = Files.newDirectoryStream(folder)) {
            for (Path child : children) {
                String version = versionOf(child.getFileName().toString(), here);
                Found file = version == null ? null : read(version, child);
                if (file != null) {
                    found.add(file);
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        return found;
    }

    /**
     * The file as it is now; null when it is not a regular file of a size an update can have.
     */
    @Nullable
    static Found read(@NotNull String version, @NotNull Path file) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        return attributes.isRegularFile() && attributes.size() > 0 && attributes.size() <= UpdateFeed.MAX_FILE_BYTES
            ? new Found(version, file, attributes.size(), attributes.lastModifiedTime().toMillis()) : null;
    }

    /**
     * The version in a file name of the contract ({@link UpdateFeed#expectedFileName}), or null for another name.
     */
    @Nullable
    private static String versionOf(@NotNull String name, @NotNull UpdateTarget here) {
        String[] parts = name.split("-"); //$NON-NLS-1$
        String version = parts.length > 1 ? parts[1] : null;
        return UpdateVersion.isValid(version) && name.equals(UpdateFeed.expectedFileName(version, here.arch(), here.kind())) ? version : null;
    }

    /**
     * The file of the highest version above {@code here}'s, or null.
     */
    @Nullable
    static Found pick(@NotNull List<Found> files, @NotNull UpdateTarget here) {
        Found best = null;
        for (Found file : files) {
            if (UpdateVersion.isNewer(file.version(), best == null ? here.version() : best.version())) {
                best = file;
            }
        }
        return best;
    }

    /**
     * The file of the version installed now, or null.
     */
    @Nullable
    static Found current(@NotNull List<Found> files, @NotNull UpdateTarget here) {
        return files.stream().filter(file -> file.version().equals(here.version())).findFirst().orElse(null);
    }
}
