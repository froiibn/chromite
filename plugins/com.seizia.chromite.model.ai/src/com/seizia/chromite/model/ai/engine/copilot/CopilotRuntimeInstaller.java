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
package com.seizia.chromite.model.ai.engine.copilot;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.WebUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLConnection;
import java.net.UnknownHostException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Downloads the GitHub Copilot runtime on first use and keeps it under {@code ChromiteData/copilot/runtime}.
 *
 * 설계:
 * <ul>
 *     <li>실행 파일은 플랫폼마다 약 100MB라 설치 파일에 넣지 않고, 사용자가 처음 쓸 때 한 번 묻고 받는다. 묻는 것은 화면의 일이고
 *     이 클래스는 받기만 한다. {@link #getExecutable}은 스스로 내려받지 않는다.</li>
 *     <li>받는 동안과 푸는 동안의 파일은 모두 {@value #TEMP_PREFIX}로 시작하는 폴더 하나에 두고, 해시까지 맞고 다 풀린 뒤에만 폴더 이름을
 *     제자리로 바꾼다. 중간에 끊기거나 취소되거나 앱이 죽어도 제자리에는 아무것도 없으므로 "반쯤 받은 실행 파일"이 쓰일 수 없다.</li>
 *     <li>크기와 SHA-256은 {@link CopilotRuntimePackage}의 고정값과 비교한다. 크기를 넘는 순간 끊는다.</li>
 *     <li>연결은 드라이버 내려받기와 같은 {@link WebUtils}로 연다. 앱의 프록시 설정과 프록시 비밀번호를 그대로 따른다.</li>
 *     <li>압축 안의 경로가 폴더 밖을 가리키면 거부한다. macOS에서 실행할 수 있도록 {@value #ASSET_LIST}에 적힌 권한을 준다.
 *     파일 내용은 바꾸지 않는다(라이선스와 macOS 서명).</li>
 *     <li>새 버전을 받으면 다른 버전의 폴더를 지운다. 쓰고 있어서 지울 수 없으면 다음 설치 때 다시 지운다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-25 최초 작성 (작업 36, docs/chromite/copilot-provider.md "실행 파일 내려받기")
 */
public final class CopilotRuntimeInstaller {

    private static final Log log = Log.getLog(CopilotRuntimeInstaller.class);

    private static final String TEMP_PREFIX = ".part-"; //$NON-NLS-1$
    private static final String ASSET_ROOT = "native/"; //$NON-NLS-1$
    private static final String ASSET_LIST = "runtime-assets.list"; //$NON-NLS-1$
    private static final String EXECUTABLE = "copilot-runtime"; //$NON-NLS-1$
    // A virus scanner may hold a fresh file for a moment, and Windows then refuses to rename its folder
    private static final int MOVE_ATTEMPTS = 20;
    private static final long MOVE_RETRY_MS = 500;

    private final Path root;
    private final CopilotRuntimePackage runtime;

    CopilotRuntimeInstaller(@NotNull Path root, @NotNull CopilotRuntimePackage runtime) {
        this.root = root;
        this.runtime = runtime;
    }

    /**
     * The installer for this computer, or null when GitHub publishes no runtime Chromite supports for it.
     */
    @Nullable
    public static CopilotRuntimeInstaller getInstance() {
        CopilotRuntimePackage current = CopilotRuntimePackage.current();
        return current == null ? null : new CopilotRuntimeInstaller(getDataFolder().resolve("runtime"), current); //$NON-NLS-1$
    }

    /**
     * The folder of everything the Copilot provider keeps on disk.
     */
    @NotNull
    static Path getDataFolder() {
        return DBWorkbench.getPlatform().getApplication().getGlobalDataPath().resolve("copilot"); //$NON-NLS-1$
    }

    @NotNull
    public CopilotRuntimePackage getPackage() {
        return runtime;
    }

    /**
     * The runtime's program file, or null when this version is not installed.
     */
    @Nullable
    public Path getExecutable() {
        Path folder = getFolder().resolve(ASSET_ROOT).resolve(runtime.classifier());
        for (String name : List.of(EXECUTABLE + ".exe", EXECUTABLE)) { //$NON-NLS-1$
            Path file = folder.resolve(name);
            if (Files.isRegularFile(file)) {
                return file;
            }
        }
        return null;
    }

    @NotNull
    private Path getFolder() {
        return root.resolve(CopilotRuntimePackage.VERSION + "-" + runtime.classifier()); //$NON-NLS-1$
    }

    /**
     * Downloads and unpacks the runtime unless it is installed.
     *
     * @throws DBInterruptedException when the monitor was canceled
     */
    public void install(@NotNull DBRProgressMonitor monitor) throws DBException {
        // One download at a time in this process; a second caller then finds the runtime installed
        synchronized (CopilotRuntimeInstaller.class) {
            if (getExecutable() != null) {
                return;
            }
            Path temp = root.resolve(TEMP_PREFIX + UUID.randomUUID());
            try {
                Files.createDirectories(temp);
                Path archive = temp.resolve("runtime.jar"); //$NON-NLS-1$
                download(monitor, archive);
                monitor.subTask(AIMessages.ai_copilot_unpacking);
                Path unpacked = temp.resolve("runtime"); //$NON-NLS-1$
                unpack(monitor, archive, unpacked);
                moveIntoPlace(monitor, unpacked);
            } catch (IOException e) {
                checkCanceled(monitor);
                throw new DBException(NLS.bind(AIMessages.ai_copilot_download_failed, getReason(e)), e);
            } finally {
                deleteFolder(temp);
            }
            deleteOtherVersions();
        }
    }

    private void download(@NotNull DBRProgressMonitor monitor, @NotNull Path archive) throws IOException, DBException {
        reportProgress(monitor, 0);
        MessageDigest digest = createDigest();
        URLConnection connection = WebUtils.openConnection(monitor, runtime.url(), null, null);
        // A read ends after ten seconds without a byte (WebUtils), so Cancel is noticed then at the latest
        try (InputStream in = connection.getInputStream(); OutputStream out = Files.newOutputStream(archive)) {
            byte[] buffer = new byte[1 << 16];
            long received = 0;
            long reported = 0;
            for (int n; (n = read(in, buffer)) > 0; ) {
                checkCanceled(monitor);
                received += n;
                if (received > runtime.size()) {
                    throw new DBException(AIMessages.ai_copilot_download_damaged);
                }
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
                if (received / 1_000_000 != reported) {
                    reported = received / 1_000_000;
                    reportProgress(monitor, reported);
                }
            }
            checkCanceled(monitor);
            if (received < runtime.size()) {
                throw new IOException(AIMessages.ai_copilot_download_cut);
            }
        }
        if (!HexFormat.of().formatHex(digest.digest()).equals(runtime.sha256())) {
            throw new DBException(AIMessages.ai_copilot_download_damaged);
        }
    }

    /**
     * Reads the next bytes; a network failure says that the connection was cut instead of the JDK's own words.
     */
    private static int read(@NotNull InputStream in, @NotNull byte[] buffer) throws IOException {
        try {
            return in.read(buffer);
        } catch (IOException e) {
            log.debug("Copilot runtime download ended: " + e.getMessage());
            throw new IOException(AIMessages.ai_copilot_download_cut);
        }
    }

    private void reportProgress(@NotNull DBRProgressMonitor monitor, long megabytes) {
        monitor.subTask(NLS.bind(AIMessages.ai_copilot_downloading, megabytes, runtime.sizeInMegabytes()));
    }

    private void unpack(@NotNull DBRProgressMonitor monitor, @NotNull Path archive, @NotNull Path target) throws IOException, DBException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                checkCanceled(monitor);
                Path file = resolveInside(target, entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(file);
                    continue;
                }
                Files.createDirectories(file.getParent());
                try (InputStream in = zip.getInputStream(entry)) {
                    Files.copy(in, file);
                }
            }
        }
        applyPermissions(target.resolve(ASSET_ROOT).resolve(runtime.classifier()));
    }

    @NotNull
    private static Path resolveInside(@NotNull Path folder, @NotNull String name) throws IOException {
        Path file = folder.resolve(name).normalize();
        if (!file.startsWith(folder)) {
            throw new IOException("Path outside of the archive: " + name);
        }
        return file;
    }

    /**
     * Gives the files the permissions of the package's list (lines of {@code <octal mode><tab><path>}): a zip loses the
     * permission to execute, which macOS needs.
     */
    private static void applyPermissions(@NotNull Path folder) throws IOException {
        if (!folder.getFileSystem().supportedFileAttributeViews().contains("posix")) { //$NON-NLS-1$
            return;
        }
        PosixFilePermission[] permissions = PosixFilePermission.values();
        for (String line : Files.readAllLines(folder.resolve(ASSET_LIST))) {
            int tab = line.indexOf('\t');
            if (tab <= 0) {
                continue;
            }
            int mode = Integer.parseInt(line.substring(0, tab), 8);
            EnumSet<PosixFilePermission> set = EnumSet.noneOf(PosixFilePermission.class);
            for (int i = 0; i < permissions.length; i++) {
                // The constants go from OWNER_READ (0400) down to OTHERS_EXECUTE (0001)
                if ((mode & (0400 >> i)) != 0) {
                    set.add(permissions[i]);
                }
            }
            Files.setPosixFilePermissions(resolveInside(folder, line.substring(tab + 1)), set);
        }
    }

    private void moveIntoPlace(@NotNull DBRProgressMonitor monitor, @NotNull Path unpacked) throws IOException, DBException {
        for (int attempt = 1; ; attempt++) {
            try {
                Files.move(unpacked, getFolder(), StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (IOException e) {
                if (getExecutable() != null) {
                    // Another Chromite installed it meanwhile
                    return;
                }
                if (attempt == MOVE_ATTEMPTS) {
                    throw e;
                }
            }
            checkCanceled(monitor);
            try {
                Thread.sleep(MOVE_RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DBInterruptedException("Interrupted while installing the runtime", e);
            }
        }
    }

    private void deleteOtherVersions() {
        try (Stream<Path> folders = Files.list(root)) {
            for (Path folder : folders.toList()) {
                String name = folder.getFileName().toString();
                if (folder.equals(getFolder()) || name.startsWith(TEMP_PREFIX) && isRecent(folder)) {
                    continue;
                }
                Path trash = name.startsWith(TEMP_PREFIX) ? folder : root.resolve(TEMP_PREFIX + UUID.randomUUID());
                if (trash != folder) {
                    // Renamed first: a version in use by another Chromite can't be renamed on Windows and then stays whole
                    Files.move(folder, trash, StandardCopyOption.ATOMIC_MOVE);
                }
                deleteFolder(trash);
            }
        } catch (IOException e) {
            log.debug("Older Copilot runtime not deleted: " + e.getMessage());
        }
    }

    /**
     * Whether another Chromite may still be downloading into the folder.
     */
    private static boolean isRecent(@NotNull Path folder) throws IOException {
        return System.currentTimeMillis() - Files.getLastModifiedTime(folder).toMillis() < TimeUnit.HOURS.toMillis(1);
    }

    /**
     * Deletes a folder with everything in it; what can't be deleted stays and is only logged.
     */
    static void deleteFolder(@NotNull Path folder) {
        if (!Files.exists(folder)) {
            return;
        }
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @NotNull
                @Override
                public FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @NotNull
                @Override
                public FileVisitResult postVisitDirectory(@NotNull Path dir, @Nullable IOException e) throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.debug("Copilot folder not deleted: " + e.getMessage());
        }
    }

    private static void checkCanceled(@NotNull DBRProgressMonitor monitor) throws DBInterruptedException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Download canceled");
        }
    }

    @NotNull
    private static String getReason(@NotNull IOException error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        if (cause instanceof UnknownHostException) {
            return NLS.bind(AIMessages.ai_copilot_host_not_found, cause.getMessage());
        }
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    @NotNull
    private static MessageDigest createDigest() {
        try {
            return MessageDigest.getInstance("SHA-256"); //$NON-NLS-1$
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
