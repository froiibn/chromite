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
package com.seizia.chromite.tools.transfer.stream;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import org.jkiss.utils.CommonUtils;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 내보내기가 쓰는 파일 하나. 다 쓰기 전에는 그 이름의 파일이 생기거나 바뀌지 않는다.
 *
 * 설계:
 * <ul>
 *     <li>같은 폴더의 임시 파일에 쓰고 {@link #commit()}이 이름을 바꿔 바꿔치기한다. 전에는 있던 파일을 열자마자 비웠으므로 실패한
 *     내보내기가 어제 파일까지 없앴고, 쓰다 만 파일이 다 된 보고서로 보일 수 있었다. 같은 폴더여야 이름 바꾸기가 한 번에 끝난다.</li>
 *     <li>있던 파일의 권한(Windows ACL, POSIX 권한과 그룹)을 임시 파일에 먼저 옮긴다. 운영자가 그 파일만 공유했을 수 있다. 심볼릭 링크는
 *     가리키는 파일을 바꾸고 링크는 남긴다. 이름을 바꾸면 잃는 것이 있거나(POSIX에서 주인이 다름, 하드 링크) 이름을 바꿀 수 없으면(읽는
 *     프로그램이 삭제 공유 없이 엶, 폴더에 새 파일을 만들 수 없음, 로컬이 아닌 파일 시스템) 다 쓴 임시 파일의 내용을 있던 파일에 옮겨
 *     쓴다. 이 길은 옮기는 동안의 실패나 정전에는 있던 파일을 지키지 못한다.</li>
 *     <li>덧붙이기(텍스트)는 있던 파일의 끝에 바로 쓰고, 실패하면 전 길이로 자른다. 큰 파일을 매번 복사하지 않기 위해서다.</li>
 *     <li>닫을 때 디스크까지 내려쓴다. 그러지 않으면 정전 뒤에 이름만 바뀌고 내용이 빈 파일이 남을 수 있다.</li>
 *     <li>실패하면 임시 파일을 지운다. 프로세스가 죽어 남은 임시 파일은 보고서로 볼 이름이 아니고, 하루가 지나면 같은 폴더의 다음
 *     내보내기가 지운다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 892, docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 */
public final class ExportFile implements AutoCloseable {

    private static final Log log = Log.getLog(ExportFile.class);

    private static final String TEMP_PREFIX = "~chromite-export-"; //$NON-NLS-1$
    private static final String TEMP_SUFFIX = ".tmp"; //$NON-NLS-1$
    // Longer than any export: the file of a running one may stay untouched for hours (a workbook is written at the end)
    private static final Duration LEFTOVER_AGE = Duration.ofDays(1);

    private final Path target;
    private final boolean existed;
    private final long oldLength;
    // Null: the rows are added to the end of the target
    @Nullable
    private Path temp;
    private boolean renameTemp;
    @Nullable
    private List<AclEntry> tempAcl;
    @Nullable
    private String zipEntryName;
    private boolean written;
    private boolean finished;

    private ExportFile(@NotNull Path file, boolean append) throws IOException {
        if (Files.isDirectory(file)) {
            throw new FileSystemException(file.toString(), null, DTMessages.stream_transfer_consumer_is_folder);
        }
        this.target = Files.isSymbolicLink(file) ? file.toRealPath() : file;
        this.existed = Files.exists(target);
        boolean local = isLocal(target);
        boolean plain = local && (!existed || Files.isRegularFile(target));
        if (existed && plain) {
            // Read-only or held by another program: tell it now, not after the rows were read
            FileChannel.open(target, StandardOpenOption.WRITE).close();
        }
        this.oldLength = existed ? Files.size(target) : 0;
        if (append && existed) {
            return;
        }
        if (plain) {
            try {
                temp = createTemp(target.toAbsolutePath().getParent());
                renameTemp = !existed || keepAccess();
            } catch (IOException e) {
                if (!existed) {
                    throw e;
                }
                log.debug("Can't write beside " + target + ", its content will be replaced in place", e);
            }
        } else if (!existed) {
            Files.createFile(target);
            Files.delete(target);
        }
        if (temp == null) {
            temp = Files.createTempFile(TEMP_PREFIX, TEMP_SUFFIX);
        }
    }

    /**
     * Prepares a file for writing. Nothing under its name changes until {@link #commit()}, unless rows are added to it.
     *
     * @param append keep the content the file has and write behind it
     */
    @NotNull
    public static ExportFile open(@NotNull Path file, boolean append) throws IOException {
        return new ExportFile(file, append);
    }

    /**
     * Checks that a new file can be made in the folder.
     */
    static void checkFolder(@NotNull Path folder) throws IOException {
        if (isLocal(folder)) {
            Files.delete(createTemp(folder));
        } else {
            Path probe = folder.resolve(TEMP_PREFIX + Long.toHexString(ThreadLocalRandom.current().nextLong()) + TEMP_SUFFIX);
            Files.createFile(probe);
            Files.delete(probe);
        }
    }

    /**
     * The error of a file that could not be written.
     */
    @NotNull
    public static DBException createError(@NotNull Path file, @NotNull IOException error) {
        return createError(DTMessages.stream_transfer_consumer_cannot_write_file, file, error);
    }

    /**
     * An error that says which file could not be written and why. The original error stays its cause only if it adds nothing
     * that is not said: it names the temporary file, and the innermost cause is what a task shows.
     */
    @NotNull
    static DBException createError(@NotNull String pattern, @NotNull Object file, @NotNull IOException error) {
        String reason;
        if (error instanceof AccessDeniedException) {
            reason = DTMessages.stream_transfer_consumer_access_denied;
        } else if (error instanceof FileAlreadyExistsException) {
            reason = DTMessages.stream_transfer_consumer_file_appeared;
        } else if (error instanceof FileSystemException e && CommonUtils.isNotEmpty(e.getReason())) {
            reason = e.getReason();
        } else {
            reason = CommonUtils.isEmpty(error.getMessage()) ? error.getClass().getSimpleName() : error.getMessage();
        }
        String message = NLS.bind(pattern, file, reason.strip());
        log.debug(message, error);
        return new DBException(message, message.contains(CommonUtils.notEmpty(error.getMessage())) ? error : null);
    }

    /**
     * Compresses the content when it is committed. For a file several sources are written to one after another: a ZIP file
     * can't be added to.
     */
    void setZipEntryName(@NotNull String zipEntryName) {
        this.zipEntryName = zipEntryName;
    }

    /**
     * The file that holds what the export has so far: the written rows, or else the target's old content.
     */
    @NotNull
    Path getContent() {
        return temp != null && written ? temp : target;
    }

    /**
     * @param append keep what was written before (always so for a file rows are added to)
     */
    @NotNull
    public OutputStream openStream(boolean append) throws IOException {
        written = true;
        if (temp == null) {
            return isLocal(target) ? new SyncedFileStream(target.toFile(), true)
                : Files.newOutputStream(target, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        }
        return new SyncedFileStream(temp.toFile(), append);
    }

    /**
     * Puts the written content under the file's name. The streams must be closed.
     */
    public void commit() throws IOException {
        if (finished) {
            return;
        }
        if (temp != null) {
            if (zipEntryName != null) {
                compress();
            }
            replaceTarget();
        }
        finished = true;
    }

    private void compress() throws IOException {
        Path plain = temp;
        temp = createTemp(plain.toAbsolutePath().getParent());
        try {
            if (existed && renameTemp) {
                renameTemp = keepAccess();
            }
            try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new SyncedFileStream(temp.toFile(), false)))) {
                zip.putNextEntry(new ZipEntry(zipEntryName));
                Files.copy(plain, zip);
                zip.closeEntry();
            }
        } finally {
            deleteTemp(plain);
        }
    }

    private void replaceTarget() throws IOException {
        if (!existed && Files.exists(target)) {
            // The export was to make a new file: another one made it meanwhile
            throw new FileAlreadyExistsException(target.toString());
        }
        if (renameTemp) {
            try {
                // Not REPLACE_EXISTING: on Windows Java deletes the old file first then
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (IOException e) {
                if (!existed || !Files.exists(target)) {
                    throw e;
                }
                log.debug("Can't replace " + target + " by renaming, its content is replaced in place", e);
            }
        }
        boolean plain = isLocal(target) && Files.isRegularFile(target);
        if (plain && Files.getFileStore(target).getUsableSpace() + Files.size(target) < Files.size(temp)) {
            // Before the old content is gone
            throw new IOException(DTMessages.stream_transfer_consumer_no_space);
        }
        try (InputStream in = Files.newInputStream(temp)) {
            OutputStream out = plain ? new SyncedFileStream(target.toFile(), false) : Files.newOutputStream(target);
            try (out) {
                in.transferTo(out);
            } catch (IOException e) {
                removeBrokenTarget(e);
                throw e;
            }
        }
        deleteTemp(temp);
    }

    private void removeBrokenTarget(@NotNull IOException error) {
        try {
            if (Files.isRegularFile(target)) {
                Files.delete(target);
            }
        } catch (IOException e) {
            log.warn("Can't delete " + target + ", which holds a part of an export", e);
            error.addSuppressed(e);
        }
    }

    /**
     * Leaves the target as it was before the export, unless the export was committed. The streams must be closed.
     */
    public void discard() throws IOException {
        if (finished) {
            return;
        }
        finished = true;
        if (temp != null) {
            deleteTemp(temp);
        } else if (written) {
            try (FileChannel channel = FileChannel.open(target, StandardOpenOption.WRITE)) {
                channel.truncate(oldLength);
            }
        }
    }

    /**
     * {@link #discard()} for try-with-resources: what stays behind is only logged, the export has its own error.
     */
    @Override
    public void close() {
        try {
            discard();
        } catch (IOException | RuntimeException e) {
            log.warn("Can't undo a failed export to " + target, e);
        }
    }

    /**
     * Gives the temporary file the access rights of the file it will replace.
     *
     * @return false if a renamed file would lose something of the old one
     */
    private boolean keepAccess() {
        try {
            AclFileAttributeView oldAcl = Files.getFileAttributeView(target, AclFileAttributeView.class);
            AclFileAttributeView newAcl = Files.getFileAttributeView(temp, AclFileAttributeView.class);
            if (oldAcl != null && newAcl != null) {
                List<AclEntry> acl = newAcl.getAcl();
                // Equal: both have what the folder gives its files
                if (!oldAcl.getAcl().equals(acl)) {
                    tempAcl = acl;
                    newAcl.setAcl(oldAcl.getAcl());
                }
                return true;
            }
            PosixFileAttributeView newView = Files.getFileAttributeView(temp, PosixFileAttributeView.class);
            if (newView != null) {
                PosixFileAttributes old = Files.readAttributes(target, PosixFileAttributes.class);
                PosixFileAttributes own = newView.readAttributes();
                // First: also a copy that is not renamed lies beside the old file until the export ends
                newView.setPermissions(old.permissions());
                if (!old.owner().equals(own.owner()) || ((Number) Files.getAttribute(target, "unix:nlink")).intValue() > 1) { //$NON-NLS-1$
                    return false;
                }
                if (!old.group().equals(own.group())) {
                    newView.setGroup(old.group());
                }
                // Again: a change of the group may clear bits
                newView.setPermissions(old.permissions());
            }
            return true;
        } catch (IOException | RuntimeException e) {
            log.debug("Can't keep the access rights of " + target, e);
            return false;
        }
    }

    private void deleteTemp(@NotNull Path file) throws IOException {
        try {
            Files.deleteIfExists(file);
        } catch (AccessDeniedException e) {
            if (tempAcl == null) {
                throw e;
            }
            // The old file's rights let its user write but not delete
            Files.getFileAttributeView(file, AclFileAttributeView.class).setAcl(tempAcl);
            Files.deleteIfExists(file);
        }
    }

    @NotNull
    private static Path createTemp(@NotNull Path folder) throws IOException {
        deleteLeftovers(folder);
        while (true) {
            try {
                // Not createTempFile: on POSIX that makes a file only its owner can read
                return Files.createFile(folder.resolve(TEMP_PREFIX + Long.toHexString(ThreadLocalRandom.current().nextLong()) + TEMP_SUFFIX));
            } catch (FileAlreadyExistsException e) {
                // The next random name
            }
        }
    }

    /**
     * Exports that ended with their process (a crash, a power loss) could not delete their temporary files.
     */
    private static void deleteLeftovers(@NotNull Path folder) {
        Instant oldest = Instant.now().minus(LEFTOVER_AGE);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, TEMP_PREFIX + "*" + TEMP_SUFFIX)) { //$NON-NLS-1$
            for (Path file : files) {
                try {
                    if (Files.getLastModifiedTime(file).toInstant().isBefore(oldest)) {
                        Files.delete(file);
                    }
                } catch (IOException e) {
                    log.debug("Can't delete the leftover " + file, e);
                }
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Can't look for leftovers in " + folder, e);
        }
    }

    private static boolean isLocal(@NotNull Path path) {
        return path.getFileSystem() == FileSystems.getDefault();
    }

    /**
     * Writes the content to the disk before it closes: an error the operating system finds late fails the export too.
     */
    private static final class SyncedFileStream extends FileOutputStream {
        SyncedFileStream(@NotNull File file, boolean append) throws IOException {
            super(file, append);
        }

        @Override
        public void close() throws IOException {
            try {
                if (getFD().valid()) {
                    getFD().sync();
                }
            } finally {
                super.close();
            }
        }
    }
}
