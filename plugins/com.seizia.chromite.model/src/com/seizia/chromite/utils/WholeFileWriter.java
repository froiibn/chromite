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
package com.seizia.chromite.utils;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.messages.ModelMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;

import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Writes a settings file or an exported file so that an interrupted write leaves the old or the new file whole.
 *
 * 설계:
 * <ul>
 *     <li>같은 폴더의 임시 파일({@code .<이름>.tmp})에 쓰고 디스크에 내린 뒤 이름을 바꿔 넣는다. 다른 폴더의 임시 파일은 다른 디스크일 수
 *     있어 한 번에 바꿔 넣을 수 없다. 바꿔 넣지 못하면 오류를 내고 옛 파일을 그대로 둔다.</li>
 *     <li>임시 파일의 이름은 파일마다 하나로 정해져 있다. 남은 것을 정확한 이름으로 찾아 지울 수 있고, 여러 개가 쌓이지 않는다.
 *     임시 파일을 읽는 코드는 없다.</li>
 *     <li>새 파일은 폴더의 권한을 받으므로, 원래 파일의 권한을 내용을 쓰기 전에 임시 파일에 준다.</li>
 *     <li>권한을 읽거나 줄 수 없거나, 폴더에 임시 파일을 만들 권한이 없거나, 원래 파일을 지울 권한이 없으면 원래 파일에
 *     바로 쓴다. 권한이 다른 새 파일을 넣으면 남이 읽게 될 수 있고, 실패로 내면 그 폴더의 설정을 다시는 저장하지
 *     못한다. 그 밖의 오류로는 바로 쓰지 않는다.</li>
 *     <li>Windows에서는 다른 프로그램(백신, 백업)이 파일을 열고 있는 동안 바꿔 넣을 수 없어 잠깐 기다렸다가 다시 한다. 화면을 다루는
 *     스레드에서도 저장하므로 기다리는 시간은 파일마다가 아니라 모든 파일을 합해 {@link #MAX_WAIT}를 넘지 않는다.</li>
 *     <li>사용자가 고치는 파일(쿼리)은 늘 그 자리에 쓴다({@link #writeInPlace}). 새 파일로 바꾸면 하드 링크와 소유자가 달라지고, 다른 프로그램이 열고 있을 때
 *     저장하지 못한다.</li>
 * </ul>
 * 자세한 내용은 docs/chromite/settings-files.md에 있다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1207)
 * - 2026-12-29 {@link #replace}: Equinox처럼 파일에 직접 쓰는 코드도 임시 파일에 쓰게 함 (작업 1207)
 * - 2026-12-29 {@link #writeInPlace}: 사용자의 파일도 디스크가 가득 찼을 때 옛 내용이 남게 씀 (작업 1213)
 * - 2026-12-29 {@link #writeText}: 내보낸 파일도 이렇게 씀 (작업 1267)
 */
public final class WholeFileWriter {

    private static final Log log = Log.getLog(WholeFileWriter.class);

    private static final String TEMPORARY_PREFIX = "."; //$NON-NLS-1$
    private static final String TEMPORARY_SUFFIX = ".tmp"; //$NON-NLS-1$
    private static final int MAX_LINKS = 40;
    private static final long RETRY_INTERVAL = TimeUnit.MILLISECONDS.toNanos(10);
    private static final long MAX_WAIT = TimeUnit.MILLISECONDS.toNanos(500);
    // The waits of all files within this time share MAX_WAIT
    private static final long WAIT_PERIOD = TimeUnit.SECONDS.toNanos(5);
    // A younger temporary file may belong to another running Chromite
    private static final long LEFTOVER_AGE = TimeUnit.SECONDS.toMillis(10);

    // One lock for each file: the temporary file has a fixed name
    private static final Map<Path, Object> fileLocks = new ConcurrentHashMap<>();

    // The files logged as written in place
    private static final Set<Path> inPlaceFiles = ConcurrentHashMap.newKeySet();

    private static long waitPeriodStart;
    private static long waited;

    /**
     * Writes the new content into the temporary file, which is there, empty and has the rights of the file it will replace.
     */
    public interface ContentWriter<E extends Exception> {
        void write(@NotNull Path temporary) throws IOException, E;
    }

    private WholeFileWriter() {
    }

    public static void writeString(@NotNull Path file, @NotNull String content) throws IOException {
        write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * {@link #writeString} for a text of the user's. A text that UTF-8 can't hold (half of a surrogate pair) is an error as in
     * {@link Files#writeString}, and does not get a question mark in its place.
     */
    public static void writeText(@NotNull Path file, @NotNull String text) throws IOException {
        ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
        byte[] content = new byte[encoded.remaining()];
        encoded.get(content);
        write(file, content);
    }

    /**
     * Replaces the content of a file, or creates the file. The folder must exist. Where the rights do not allow a new file in
     * the place of the old one, the old one is written in place.
     *
     * @throws IOException if the file could not be written; its old content is then still there, unless writing in place was
     *                     interrupted
     */
    public static void write(@NotNull Path file, @NotNull byte[] content) throws IOException {
        Path target = resolveLinks(file);
        // The same lock as in replace
        synchronized (getLock(target)) {
            boolean replaced = replace(target, temporary -> {
                // Not a channel: it would close when the saving thread is interrupted
                try (FileOutputStream stream = new FileOutputStream(temporary.toFile())) {
                    stream.write(content);
                }
            });
            if (!replaced) {
                try (RandomAccessFile opened = new RandomAccessFile(target.toFile(), "rw")) {
                    overwrite(opened, content);
                }
            }
        }
    }

    /**
     * Writes a file of the user's, or creates it. No new file takes its place, so it keeps its rights, links and owner, and it
     * can be written where another program has it open. A full disk leaves the old content whole.
     *
     * @throws IOException if the file could not be written; its old content is then still there, unless the write was
     *                     interrupted after it began
     */
    public static void writeInPlace(@NotNull Path file, @NotNull byte[] content) throws IOException {
        RandomAccessFile opened;
        try {
            opened = new RandomAccessFile(file.toFile(), "rw");
        } catch (FileNotFoundException e) {
            // This opening is refused where a plain write is not: without the right to read the file, or while another program
            // is about to delete it
            Files.write(file, content);
            return;
        }
        try (opened) {
            overwrite(opened, content);
        }
    }

    /**
     * Replaces a file with what {@code writer} writes, or creates the file. The folder must exist. Any exception leaves the old
     * file as it was.
     *
     * @return false if the rights do not allow a new file in the place of the old one; the file is then unchanged, and the
     *         caller writes it in place
     */
    public static <E extends Exception> boolean replace(@NotNull Path file, @NotNull ContentWriter<E> writer) throws IOException, E {
        Path target = resolveLinks(file);
        synchronized (getLock(target)) {
            boolean exists = Files.exists(target);
            if (exists && !Files.isWritable(target) && !canOpenForWriting(target)) {
                // The swap itself would replace a read-only file on some systems
                throw new IOException(NLS.bind(ModelMessages.file_not_writable_error, target));
            }
            Path temporary = getTemporaryFile(target);
            if (!prepareTemporaryFile(target, temporary, exists)) {
                return false;
            }
            boolean replaced = false;
            try {
                writer.write(temporary);
                try (RandomAccessFile written = new RandomAccessFile(temporary.toFile(), "rw")) {
                    written.getFD().sync();
                }
                if (exists && RuntimeUtils.isWindows()) {
                    // Windows does not open a hidden file for writing, so this comes last
                    copyHiddenFlag(target, temporary);
                }
                replaced = swap(temporary, target);
                return replaced;
            } finally {
                if (!replaced) {
                    try {
                        Files.deleteIfExists(temporary);
                    } catch (IOException e) {
                        // Found again by the next write and by deleteLeftover
                        log.debug("Can't delete the temporary file of " + target, e);
                    }
                }
            }
        }
    }

    @NotNull
    private static Object getLock(@NotNull Path target) {
        return fileLocks.computeIfAbsent(target, path -> new Object());
    }

    /**
     * Deletes the temporary file that an interrupted write of an earlier run left beside a file. Readers of the file call
     * this; only the first call for a file does anything. A link is not followed: the folder behind it is not ours.
     */
    public static void deleteLeftover(@NotNull Path file) {
        try {
            Path target = file.toAbsolutePath().normalize();
            if (Files.isSymbolicLink(target) || fileLocks.putIfAbsent(target, new Object()) != null) {
                return;
            }
            Path temporary = getTemporaryFile(target);
            if (Files.isRegularFile(temporary, LinkOption.NOFOLLOW_LINKS)
                && System.currentTimeMillis() - Files.getLastModifiedTime(temporary).toMillis() > LEFTOVER_AGE
            ) {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException e) {
            log.warn("Can't delete the temporary file of " + file, e);
        }
    }

    @NotNull
    private static Path getTemporaryFile(@NotNull Path target) {
        return target.resolveSibling(TEMPORARY_PREFIX + target.getFileName() + TEMPORARY_SUFFIX);
    }

    /**
     * The file behind symbolic links, so that the file is replaced and not the link. It may not exist yet.
     */
    @NotNull
    private static Path resolveLinks(@NotNull Path file) throws IOException {
        Path target = file.toAbsolutePath().normalize();
        for (int i = 0; Files.isSymbolicLink(target); i++) {
            if (i == MAX_LINKS) {
                throw new FileSystemLoopException(file.toString());
            }
            target = target.resolveSibling(Files.readSymbolicLink(target)).normalize();
        }
        return target;
    }

    /**
     * {@link Files#isWritable} asks the rights, and says no where the file system has none.
     */
    private static boolean canOpenForWriting(@NotNull Path target) {
        try (RandomAccessFile file = new RandomAccessFile(target.toFile(), "rw")) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Creates the temporary file with the rights of the file it will replace.
     *
     * @return false if the rights do not allow that; there is no temporary file then
     */
    private static boolean prepareTemporaryFile(@NotNull Path target, @NotNull Path temporary, boolean exists) throws IOException {
        try {
            createTemporaryFile(target, temporary);
        } catch (AccessDeniedException e) {
            if (!exists) {
                throw e;
            }
            logInPlace(target, e);
            return false;
        }
        if (exists) {
            try {
                copyRights(target, temporary);
            } catch (IOException | UnsupportedOperationException e) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException deleteError) {
                    e.addSuppressed(deleteError);
                }
                logInPlace(target, e);
                return false;
            }
        }
        return true;
    }

    private static void logInPlace(@NotNull Path target, @NotNull Exception reason) {
        if (inPlaceFiles.add(target)) {
            log.warn("The rights do not allow replacing " + target + ", so it is written in place", reason);
        }
    }

    /**
     * Writes over the old content. The part beyond the old length comes first: only that needs room on the disk, so a full
     * disk leaves the old content whole. A shorter file is cut first: that fails where another program has the file mapped.
     *
     * @param file opened without cutting it, unlike FileOutputStream
     */
    private static void overwrite(@NotNull RandomAccessFile file, @NotNull byte[] content) throws IOException {
        long oldLength = file.length();
        int overwritten = (int) Math.min(oldLength, content.length);
        if (overwritten < content.length) {
            try {
                file.seek(oldLength);
                file.write(content, overwritten, content.length - overwritten);
                file.getFD().sync();
            } catch (IOException e) {
                try {
                    file.setLength(oldLength);
                } catch (IOException truncateError) {
                    e.addSuppressed(truncateError);
                }
                throw e;
            }
        } else if (content.length < oldLength) {
            file.setLength(content.length);
        }
        file.seek(0);
        file.write(content, 0, overwritten);
        file.getFD().sync();
    }

    private static void createTemporaryFile(@NotNull Path target, @NotNull Path temporary) throws IOException {
        while (true) {
            long tryStart = System.nanoTime();
            try {
                Files.createFile(temporary);
                return;
            } catch (FileAlreadyExistsException e) {
                // Another running Chromite may be writing the same file: it is done long before the wait ends. Not where the
                // temporary file stayed because the rights do not allow deleting it
                if (inPlaceFiles.contains(target) || !waitForRetry(tryStart)) {
                    if (!Files.isRegularFile(temporary, LinkOption.NOFOLLOW_LINKS)) {
                        throw e;
                    }
                    Files.deleteIfExists(temporary);
                }
            }
        }
    }

    private static void copyRights(@NotNull Path target, @NotNull Path temporary) throws IOException {
        PosixFileAttributeView posix = Files.getFileAttributeView(target, PosixFileAttributeView.class);
        if (posix != null) {
            Files.setPosixFilePermissions(temporary, posix.readAttributes().permissions());
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(target, AclFileAttributeView.class);
        AclFileAttributeView temporaryAcl = Files.getFileAttributeView(temporary, AclFileAttributeView.class);
        if (acl != null && temporaryAcl != null) {
            List<AclEntry> entries;
            try {
                entries = acl.getAcl();
            } catch (IOException e) {
                if (!Files.getFileStore(target).supportsFileAttributeView(AclFileAttributeView.class)) {
                    // Files have no rights of their own there (a Linux folder opened from Windows)
                    return;
                }
                throw e;
            }
            if (!entries.equals(temporaryAcl.getAcl())) {
                // Rights that come from the folder stay inherited when they are the same
                temporaryAcl.setAcl(entries);
            }
        }
    }

    private static void copyHiddenFlag(@NotNull Path target, @NotNull Path temporary) throws IOException {
        if (Files.isHidden(target)) {
            Files.getFileAttributeView(temporary, DosFileAttributeView.class).setHidden(true);
        }
    }

    /**
     * @return false if the rights do not allow replacing the file
     */
    private static boolean swap(@NotNull Path temporary, @NotNull Path target) throws IOException {
        while (true) {
            long tryStart = System.nanoTime();
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (AtomicMoveNotSupportedException | NoSuchFileException e) {
                throw e;
            } catch (FileSystemException e) {
                if (!RuntimeUtils.isWindows()) {
                    throw e;
                }
                if (!waitForRetry(tryStart)) {
                    // Windows gives the same error for an open file and for one that may not be deleted. The temporary file has
                    // the same rights, so deleting it tells which one it is
                    try {
                        Files.deleteIfExists(temporary);
                    } catch (AccessDeniedException deleteError) {
                        logInPlace(target, e);
                        return false;
                    } catch (IOException deleteError) {
                        e.addSuppressed(deleteError);
                    }
                    // The cause names the temporary file, which says nothing to the user who sees the causes
                    IOException error = new IOException(NLS.bind(ModelMessages.file_not_replaced_error, target));
                    error.addSuppressed(e);
                    throw error;
                }
            }
        }
    }

    /**
     * Waits a little before the next try.
     *
     * @param tryStart when the failed try began: a try can take longer than the wait
     * @return false when the time to wait is used up
     */
    private static boolean waitForRetry(long tryStart) {
        synchronized (WholeFileWriter.class) {
            long now = System.nanoTime();
            if (waitPeriodStart == 0 || now - waitPeriodStart > WAIT_PERIOD) {
                waitPeriodStart = now;
                waited = 0;
            }
            waited += now - tryStart;
            if (waited >= MAX_WAIT) {
                return false;
            }
            waited += RETRY_INTERVAL;
        }
        try {
            TimeUnit.NANOSECONDS.sleep(RETRY_INTERVAL);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
