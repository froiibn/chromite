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
package com.seizia.chromite.ui.swing;

import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;

import javax.swing.*;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 같은 작업 영역의 두 번째 실행이 떠 있는 Chromite에 "앞으로 와서 이 파일들을 열어 달라"고 넘기는 이 PC 안의 통로(결정 D12).
 *
 * 설계:
 * <ul>
 *     <li>작업 영역을 잠근 프로세스가 루프백 주소({@link InetAddress#getLoopbackAddress})에만 묶인 TCP 소켓을 열고, 포트와 이번 실행의
 *     무작위 비밀(32바이트)을 작업 영역 {@code .metadata}의 {@value #FILE_NAME}에 둔다. 이 파일은 운영체제가 허락하면 지금 사용자만 읽고 쓸 수
 *     있게 만든 뒤 내용을 쓴다(Windows ACL: 소유자만, POSIX: 600). 비밀이 맞는 요청만 받는다. 다른 PC에서는 닿을 수 없다.</li>
 *     <li>잠금에 실패한 시작({@code ChromiteSwingApplication.lockWorkspace})이 이 파일을 읽어 요청을 보낸다. 파일의 프로세스가 살아 있고
 *     시작 시각이 같으며(죽은 실행이 남긴 파일, 같은 번호를 다시 쓴 다른 프로세스), 파일의 소유자와 그 프로세스의 사용자가 이 프로세스의
 *     사용자와 같을 때만 연결한다(다른 사용자의 Chromite나 다른 사용자가 써 둔 파일). 연결이 안 되거나, 답이 짧은 시간 안에
 *     없거나, "끝나는 중"이면 오늘의 잠긴 작업 영역 질문으로 돌아간다. 멈춰 기다리거나 잠금을 무시하지 않는다.</li>
 *     <li>요청에 담는 것은 "앞으로 오기"와 절대 경로 목록뿐이다(SQL, 명령, 연결 이름 없음, 아무것도 실행하지 않음). 줄 길이, 줄 수,
 *     전체 크기, 시간을 제한하고, 어긋난 요청은 내용을 남기지 않고 로그에 이유만 적고 버린다. 요청은 한 번에 하나씩 받는다.</li>
 *     <li>받은 요청은 EDT에서 {@link StartFiles#request}가 처리하고 그 답(받음 / 끝나는 중)을 돌려준다. EDT가 정한 시간 안에 처리하지
 *     못하면 그 요청은 취소되고(나중에 처리되지 않음) 두 번째 실행은 잠긴 작업 영역 질문으로 간다. 파일이 두 번 열리지 않게 하기 위해서다.</li>
 *     <li>메인 창이 닫히면(끝내기, 작업 영역 전환) 통로를 닫고 파일을 지운다. 비정상 종료로 남은 파일은 다음에 잠그는 시작이 새로 쓰고,
 *     잠그지 못한 시작은 프로세스 확인에서 걸러낸다.</li>
 *     <li>SWT 제품의 인스턴스 서버({@code ChromiteInstanceServer}, 모델 {@code ApplicationInstanceServer}의 REST 서버)는 쓰지 않았다:
 *     명령줄 명령 실행, 연결 열기, 끝내기, 편집기 닫기, 명령 실행, 이벤트, 스레드 덤프까지 받는 통로였고 모든 주소에 묶은 뒤 원격 주소로
 *     걸렀다. 여기서는 파일 열기와 앞으로 오기만 둔다(결정 D13).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 402, SWT 이식 P36, docs/chromite/single-instance.md)
 */
final class InstanceChannel {

    private static final Log log = Log.getLog(InstanceChannel.class);

    /** In the workspace's {@code .metadata}; not the SWT product's {@code chromite-instance.properties}, whose server took commands. */
    static final String FILE_NAME = "chromite-instance-channel.properties"; //$NON-NLS-1$

    private static final String PROP_PORT = "port"; //$NON-NLS-1$
    private static final String PROP_SECRET = "secret"; //$NON-NLS-1$
    private static final String PROP_PID = "pid"; //$NON-NLS-1$
    private static final String PROP_STARTED = "started"; //$NON-NLS-1$

    /** The first line of a request: the protocol and its version. */
    private static final String HEADER = "CHROMITE-INSTANCE 1"; //$NON-NLS-1$
    private static final String END = "END"; //$NON-NLS-1$
    private static final String ANSWER_OK = "OK"; //$NON-NLS-1$
    private static final String ANSWER_CLOSING = "CLOSING"; //$NON-NLS-1$
    private static final String ANSWER_BUSY = "BUSY"; //$NON-NLS-1$

    private static final int SECRET_BYTES = 32;
    /** One path in UTF-8; Windows paths are at most 32767 UTF-16 characters, real ones far shorter. */
    private static final int MAX_LINE_BYTES = 8 * 1024;
    private static final int MAX_REQUEST_BYTES = 128 * 1024;
    private static final int MAX_FILE_BYTES = 4 * 1024;
    /** A request must arrive completely within this time (also each read). */
    private static final int REQUEST_TIMEOUT_MS = 3000;
    /** How long the event thread may take to accept a request. */
    private static final int ACCEPT_TIMEOUT_MS = 3000;
    /** The second start: connecting, then the whole answer. */
    private static final int CONNECT_TIMEOUT_MS = 1000;
    private static final int ANSWER_TIMEOUT_MS = 6000;
    /** The second start waits this long for the file: the first start writes it just after locking the workspace. */
    private static final int FILE_WAIT_MS = 2000;
    private static final int FILE_POLL_MS = 100;

    /** A request handed to the event thread: not taken yet, taken, given up by the channel (never taken then). */
    private static final int STATE_WAITING = 0;
    private static final int STATE_RUNNING = 1;
    private static final int STATE_ABANDONED = 2;

    private final ServerSocket server;
    private final Path file;
    private final byte[] secret;
    private volatile boolean closed;

    private InstanceChannel(@NotNull ServerSocket server, @NotNull Path file, @NotNull byte[] secret) {
        this.server = server;
        this.file = file;
        this.secret = secret;
    }

    /**
     * Opens the channel of the workspace this process has locked. Call once the workspace is locked.
     *
     * @return null when it could not be opened (logged): then a second start gets the locked workspace's question
     */
    @Nullable
    static InstanceChannel open(@NotNull Path workspace) {
        Path file = GeneralUtils.getMetadataFolder(workspace).resolve(FILE_NAME);
        ServerSocket server = null;
        try {
            byte[] secret = new byte[SECRET_BYTES];
            new SecureRandom().nextBytes(secret);
            server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
            Properties props = new Properties();
            props.setProperty(PROP_PORT, String.valueOf(server.getLocalPort()));
            props.setProperty(PROP_SECRET, HexFormat.of().formatHex(secret));
            props.setProperty(PROP_PID, String.valueOf(ProcessHandle.current().pid()));
            props.setProperty(PROP_STARTED, String.valueOf(startedAt(ProcessHandle.current())));
            writePrivate(file, props);
            InstanceChannel channel = new InstanceChannel(server, file, secret);
            Thread thread = new Thread(channel::serve, "Instance channel"); //$NON-NLS-1$
            thread.setDaemon(true);
            thread.start();
            log.debug("Instance channel on " + server.getLocalSocketAddress());
            return channel;
        } catch (Exception e) {
            log.warn("Instance channel not opened: " + e.getMessage());
            if (server != null) {
                try {
                    server.close();
                } catch (IOException ignored) {
                }
            }
            return null;
        }
    }

    /**
     * Stops taking requests and deletes the file. Repeated calls do nothing.
     */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            server.close();
        } catch (IOException e) {
            log.debug("Instance channel close: " + e.getMessage());
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.debug("Instance channel file not deleted: " + e.getMessage());
        }
        log.debug("Instance channel closed");
    }

    private void serve() {
        while (!closed) {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(REQUEST_TIMEOUT_MS);
                handle(socket);
            } catch (IOException e) {
                if (!closed) {
                    log.debug("Instance channel: connection failed (" + e.getClass().getSimpleName() + ")");
                }
            }
        }
    }

    /**
     * One request: header, secret, number of files, the files, END. Anything else drops it without an answer; the reason is
     * logged, the content is not.
     */
    private void handle(@NotNull Socket socket) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REQUEST_TIMEOUT_MS);
        LineReader in = new LineReader(new BufferedInputStream(socket.getInputStream()), deadline);
        List<Path> files;
        try {
            if (!HEADER.equals(in.readLine())) {
                throw new BadRequest("unknown protocol");
            }
            byte[] given;
            try {
                given = HexFormat.of().parseHex(in.readLine());
            } catch (IllegalArgumentException e) {
                throw new BadRequest("wrong secret");
            }
            if (!MessageDigest.isEqual(secret, given)) {
                throw new BadRequest("wrong secret");
            }
            int count;
            try {
                count = Integer.parseInt(in.readLine());
            } catch (NumberFormatException e) {
                throw new BadRequest("bad count");
            }
            if (count < 0 || count > StartFiles.MAX_FILES) {
                throw new BadRequest("bad count");
            }
            files = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                files.add(toPath(in.readLine()));
            }
            if (!END.equals(in.readLine())) {
                throw new BadRequest("no end");
            }
        } catch (BadRequest e) {
            log.warn("Instance channel: request dropped (" + e.getMessage() + ")");
            return;
        } catch (SocketTimeoutException e) {
            log.warn("Instance channel: request dropped (timeout)");
            return;
        }
        String answer = accept(files);
        log.debug("Instance channel: request with " + files.size() + " files, " + answer);
        OutputStream out = socket.getOutputStream();
        out.write((answer + "\n").getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$
        out.flush();
    }

    @NotNull
    private static Path toPath(@NotNull String line) throws BadRequest {
        try {
            Path path = Path.of(line);
            if (!path.isAbsolute()) {
                throw new BadRequest("relative path");
            }
            return path.normalize();
        } catch (InvalidPathException e) {
            throw new BadRequest("invalid path");
        }
    }

    /**
     * Hands the request to the event thread and waits for its answer. If the event thread does not take it in time it never
     * will: the second start then asks about the locked workspace instead, so the files are not opened twice.
     */
    @NotNull
    private static String accept(@NotNull List<Path> files) {
        AtomicInteger state = new AtomicInteger(STATE_WAITING);
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            if (state.compareAndSet(STATE_WAITING, STATE_RUNNING)) {
                try {
                    result.complete(StartFiles.request(files));
                } catch (Throwable e) {
                    result.completeExceptionally(e);
                }
            }
        });
        try {
            try {
                return result.get(ACCEPT_TIMEOUT_MS, TimeUnit.MILLISECONDS) ? ANSWER_OK : ANSWER_CLOSING;
            } catch (TimeoutException e) {
                if (state.compareAndSet(STATE_WAITING, STATE_ABANDONED)) {
                    return ANSWER_BUSY;
                }
                // Taken just now: its answer comes at once
                return result.get() ? ANSWER_OK : ANSWER_CLOSING;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ANSWER_BUSY;
        } catch (ExecutionException e) {
            log.error("Instance channel: request failed", e.getCause());
            return ANSWER_BUSY;
        }
    }

    /**
     * The second start of a workspace that another process has locked: asks the Chromite holding it to come to the front and
     * open the files. Never waits long and never throws.
     *
     * @return true when that Chromite took the request: this start ends without a window
     */
    static boolean handOver(@NotNull Path workspace, @NotNull List<Path> files) {
        Path file = GeneralUtils.getMetadataFolder(workspace).resolve(FILE_NAME);
        try {
            Properties props = readWhenThere(file);
            if (props == null) {
                log.debug("Instance channel: no running Chromite answers for this workspace");
                return false;
            }
            int port = Integer.parseInt(props.getProperty(PROP_PORT, ""));
            long pid = Long.parseLong(props.getProperty(PROP_PID, ""));
            long started = Long.parseLong(props.getProperty(PROP_STARTED, ""));
            byte[] secret = HexFormat.of().parseHex(props.getProperty(PROP_SECRET, ""));
            Optional<ProcessHandle> process = ProcessHandle.of(pid);
            if (pid == ProcessHandle.current().pid() || process.isEmpty() || !process.get().isAlive()
                || startedAt(process.get()) != started) {
                log.debug("Instance channel: the file is from a Chromite that is gone");
                return false;
            }
            // Same OS user only: the file written by this user (a workspace folder others can write to could hold another
            // user's file) and the process run by this user (the system does not show another user's process owner)
            String user = ProcessHandle.current().info().user().orElse(null);
            if (user == null || !user.equalsIgnoreCase(Files.getOwner(file).getName())
                || !user.equalsIgnoreCase(process.get().info().user().orElse(""))) {
                log.debug("Instance channel: the workspace is held by another user");
                return false;
            }
            allowForeground(pid);
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_TIMEOUT_MS);
                socket.setSoTimeout(ANSWER_TIMEOUT_MS);
                // A line break would end the path early (possible in POSIX file names): such a file is left out
                List<String> paths = files.stream().map(Path::toString).filter(path -> path.indexOf('\n') < 0 && path.indexOf('\r') < 0).toList();
                StringBuilder request = new StringBuilder();
                request.append(HEADER).append('\n').append(HexFormat.of().formatHex(secret)).append('\n').append(paths.size()).append('\n');
                for (String path : paths) {
                    request.append(path).append('\n');
                }
                request.append(END).append('\n');
                OutputStream out = socket.getOutputStream();
                out.write(request.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ANSWER_TIMEOUT_MS);
                String answer = new LineReader(socket.getInputStream(), deadline).readLine();
                log.debug("Instance channel: the running Chromite answered " + answer);
                return ANSWER_OK.equals(answer);
            }
        } catch (Exception e) {
            log.debug("Instance channel: no answer (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    /**
     * The channel file, waiting a moment for it: a Chromite that has just locked the workspace writes it next.
     */
    @Nullable
    private static Properties readWhenThere(@NotNull Path file) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(FILE_WAIT_MS);
        while (!Files.isRegularFile(file)) {
            if (System.nanoTime() > deadline) {
                return null;
            }
            Thread.sleep(FILE_POLL_MS);
        }
        if (Files.size(file) > MAX_FILE_BYTES) {
            return null;
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.ISO_8859_1)) {
            props.load(reader);
        }
        return props;
    }

    /**
     * Lets the running Chromite take the foreground: Windows gives it only to the process the user started last, this one.
     */
    private static void allowForeground(long pid) {
        if (!RuntimeUtils.isWindows()) {
            return;
        }
        try {
            Function function = NativeLibrary.getInstance("user32").getFunction("AllowSetForegroundWindow"); //$NON-NLS-1$ //$NON-NLS-2$
            function.invokeInt(new Object[]{(int) pid});
        } catch (Throwable e) {
            log.debug("AllowSetForegroundWindow: " + e.getMessage());
        }
    }

    private static long startedAt(@NotNull ProcessHandle process) {
        return process.info().startInstant().map(Instant::toEpochMilli).orElse(-1L);
    }

    /**
     * Writes the file so that only the current user can read it, where the file system allows it: the content goes into a
     * file restricted first, which then replaces the old one.
     */
    private static void writePrivate(@NotNull Path file, @NotNull Properties props) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp"); //$NON-NLS-1$
        Files.deleteIfExists(temp);
        Files.createFile(temp);
        boolean moved = false;
        try {
            restrictToOwner(temp);
            try (OutputStream out = Files.newOutputStream(temp)) {
                props.store(out, null);
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                Files.deleteIfExists(temp);
            }
        }
    }

    private static void restrictToOwner(@NotNull Path file) throws IOException {
        PosixFileAttributeView posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (posix != null) {
            posix.setPermissions(EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (acl != null) {
            // The owner only, nothing inherited from the workspace folder
            acl.setAcl(List.of(AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(acl.getOwner())
                .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .build()));
        }
    }

    /**
     * UTF-8 lines ending with LF, each at most {@link #MAX_LINE_BYTES}, all together at most {@link #MAX_REQUEST_BYTES}, all
     * before the deadline.
     */
    private static final class LineReader {
        private final InputStream in;
        private final long deadline;
        private int total;

        LineReader(@NotNull InputStream in, long deadline) {
            this.in = in;
            this.deadline = deadline;
        }

        @NotNull
        String readLine() throws IOException, BadRequest {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            while (true) {
                if (System.nanoTime() > deadline) {
                    throw new SocketTimeoutException();
                }
                int b = in.read();
                if (b < 0) {
                    throw new BadRequest("incomplete");
                }
                if (++total > MAX_REQUEST_BYTES) {
                    throw new BadRequest("too large");
                }
                if (b == '\n') {
                    return line.toString(StandardCharsets.UTF_8);
                }
                if (line.size() >= MAX_LINE_BYTES) {
                    throw new BadRequest("line too long");
                }
                line.write(b);
            }
        }
    }

    private static final class BadRequest extends Exception {
        BadRequest(@NotNull String reason) {
            super(reason);
        }
    }
}
