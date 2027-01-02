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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;
import com.seizia.chromite.Log;
import com.seizia.chromite.utils.RuntimeUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Query Library 루트가 Git 작업 사본일 때의 Git 명령: 상태(브랜치, 앞섬/뒤처짐, 충돌 파일), Pull, Commit &amp; Push.
 *
 * 설계:
 * <ul>
 *     <li>시스템 {@code git} 명령을 실행한다. 대상 플랫폼에 JGit이 없고(2026-11-07 {@code org.eclipse.jgit} 검색 결과 없음) 새 의존성을 넣지 않기 위해서다.
 *     사용자의 Git 설정(이름·메일, 자격 증명 도우미, SSH 키, 프록시)을 그대로 쓰므로 Chromite는 자격 증명을 저장하지 않는다.
 *     {@code GIT_TERMINAL_PROMPT=0}이라 Git이 터미널에서 비밀번호를 묻느라 멈추지 않는다(자격 증명 도우미의 창은 그대로 뜬다).
 *     원격 명령은 제한 시간(5분)이 지나면 끝낸다.</li>
 *     <li>새 커밋의 자동 확인({@link #fetchInBackground})은 아무것도 묻지 않고 작업 폴더, 색인, 로컬 브랜치를 바꾸지 않는다({@link QueryLibraryFetcher}).</li>
 *     <li>Git이 없으면({@link #isAvailable}) 명령을 끄고 이유를 도구 설명으로 보인다. 확인은 처음 한 번 작업 스레드에서 한다.</li>
 *     <li>작업 사본인지는 루트 폴더부터 위로 {@code .git}을 찾아 정한다(프로세스를 띄우지 않음). 루트가 저장소의 하위 폴더여도 된다.
 *     다만 하위 폴더는 Git이 추적하는 파일이 있을 때만 그 저장소의 것으로 본다({@link #isTracked}). 무시된 폴더나 추적하지 않는 폴더
 *     (예: 저장소 안의 작업 공간에 있는 기본 루트)에서 상태를 읽으면 바깥 저장소의 브랜치·뒤처짐이 보이고, Pull·Commit &amp; Push가 바깥 저장소를
 *     당기거나 그 폴더를 바깥 저장소에 커밋해 올린다.
 *     상태는 {@code git status --porcelain=v2 --branch -z}(사람용 문구가 아니라 기계용 형식, 경로는 저장소 최상위 기준)를 읽는다.
 *     {@code --no-optional-locks}로 상태를 읽는 동안 색인 파일을 다시 쓰지 않는다.</li>
 *     <li>Pull은 {@code git fetch}({@link #fetch})와 받은 커밋의 {@code git merge}({@link #merge})이다. {@code git pull}이 하는 일과 같지만,
 *     양쪽에 커밋이 있으면 병합 커밋을 만들기 전에 물으려고 나눴다. 묻는 동안 다른 프로그램이 {@code FETCH_HEAD}나 브랜치를 바꿀 수 있으므로,
 *     받은 커밋을 이름이 아니라 ID로 기억해({@link Incoming}) 물어본 것만 병합한다. 커밋 메시지는 {@code git pull}처럼 {@code git fmt-merge-msg}가 만든다. 겹치지 않는 변경은 Git이 합치고, 같은 줄을 고친 충돌은 Git이 충돌 표시를 남긴 채 멈춘다.
 *     Chromite는 충돌을 합치지 않는다: 충돌 파일을 트리에 표시하고 알린다.</li>
 *     <li>충돌 파일은 파일의 글자가 아니라 Git의 색인에서 읽는다({@link #conflicts}, 저장소 전체). Git은 바이너리로 보는 파일(UTF-16)과 한쪽이 지우거나
 *     이름을 바꾼 파일에 충돌 표시를 쓰지 않고 한쪽 것만 폴더에 남기므로, 표시가 없다고 해결된 것이 아니다. 그런 파일은 사용자가 고른 것({@link Choice})으로만
 *     해결하고({@link #examine}), Git이 표시를 쓴 파일은 표시가 없어지면 해결된 것으로 본다. {@code git add -A}가 충돌을 저절로 해결된 것으로 만들지 않게
 *     {@link #commitAndPush}는 충돌을 먼저 하나씩 정하고, 정하지 않은 충돌이 있으면 커밋하지 않는다.</li>
 *     <li>Commit &amp; Push는 루트 폴더 아래만 올린다({@code git add -A -- .}, {@code git commit -- .}). 병합 중에는 Git이 일부 커밋을 받지 않으므로
 *     색인 전체를 커밋한다. 메시지는 표준 입력(UTF-8)으로 넘긴다. 올라갈 브랜치가 없으면 {@code origin}에 같은 이름으로 올린다.
 *     루트 밖의 충돌은 해결하지 않고 멈춘다(루트 밖의 파일은 건드리지 않는다).</li>
 *     <li>복제({@link #cloneRepository})와 저장소 만들기({@link #init})도 시스템 git이 한다. 원격이 없는 저장소는 처음 Commit &amp; Push 할 때 받은 주소를
 *     {@code origin}으로 더한다. 커밋하기 전에 주소에 연결되는지, 그 저장소에 여기 없는 커밋이 있는지 본다({@link #findUnknownBranches}).
 *     비밀번호가 든 주소는 Git이 {@code .git/config}에 그대로 적으므로 받지 않는다({@link #hasPassword}).</li>
 *     <li>브랜치를 바꿀 때({@link #switchBranch}) 강제 옵션이나 stash를 쓰지 않는다. 커밋하지 않은 변경은 Git이 그대로 들고 가고, 덮어쓰게 되면 Git이 거절한다.
 *     무시된 파일은 Git이 기본으로 덮어쓰므로 그것도 거절하게 한다({@code --no-overwrite-ignore}).</li>
 *     <li>Git의 사람용 출력은 언어 설정에 따라 바뀌므로 해석하지 않는다. 성공 여부는 종료 코드, 충돌은 다시 읽은 상태로 정하고, 출력은 사용자에게 그대로 보인다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-07 Query Library ④ 공유: 최초 작성 (docs/chromite/swing-query-library.md "공유")
 * - 2026-12-05 {@link #isTracked}: 저장소의 무시된·추적하지 않는 폴더인 루트가 바깥 저장소의 Git 상태와 명령을 갖던 문제
 *   (앱 변경 245, docs/chromite/swing-query-library.md "Git 루트")
 * - 2027-01-02 충돌을 Git의 색인에서 읽고 표시가 없는 충돌은 사용자가 고름: UTF-16 파일과 한쪽이 지운 파일의 충돌에서 다른 사람의 변경이 말없이 사라지고,
 *   UTF-8이 아닌 파일의 충돌 표시가 그대로 올라가던 문제 (작업 1449, docs/chromite/swing-query-library.md "충돌 해결")
 * - 2027-01-02 Pull을 받기와 병합으로 나누고 병합 취소({@link #abortMerge})를 더함 (작업 1448, docs/chromite/swing-query-library.md "Git 루트")
 * - 2027-01-02 새 커밋의 자동 확인({@link #fetchInBackground}), 끝내는 명령은 그것이 띄운 프로세스도 끝냄({@link #kill}), Pull은 물어본 커밋만
 *   병합함({@link Incoming}) (작업 1448, docs/chromite/swing-query-library.md "새 커밋 확인", "Git 루트")
 * - 2027-01-02 복제({@link #cloneRepository}), 저장소 만들기({@link #init}), 원격 더하기({@link #addRemote}) (작업 1448,
 *   docs/chromite/swing-query-library.md "복제와 저장소 만들기")
 * - 2027-01-02 거절된 로그인을 알아봄({@link #isSignInRefused}), 원격의 서버({@link #getServer}) (작업 1448,
 *   docs/chromite/swing-query-library.md "새 커밋 확인")
 * - 2027-01-02 브랜치 목록, 바꾸기, 만들기({@link #readBranches}, {@link #switchBranch}, {@link #createBranch}) (작업 1448,
 *   docs/chromite/swing-query-library.md "브랜치")
 */
final class QueryLibraryGit {

    private static final Log log = Log.getLog(QueryLibraryGit.class);

    private static final String GIT = "git"; //$NON-NLS-1$
    private static final long LOCAL_TIMEOUT_SECONDS = 30;
    private static final long REMOTE_TIMEOUT_SECONDS = 300;
    private static final long BACKGROUND_TIMEOUT_SECONDS = 60;
    // The user can cancel a clone, and a large one on a slow network takes long
    private static final long CLONE_TIMEOUT_SECONDS = TimeUnit.DAYS.toSeconds(1);
    // Exit code of a command that was ended after its time limit
    static final int TIMED_OUT = -1;
    private static final String CONFLICT_MARKER = "<<<<<<< "; //$NON-NLS-1$
    private static final String CONFLICT_END_MARKER = ">>>>>>> "; //$NON-NLS-1$
    // An entry of "git ls-files -u -z": mode, blob, stage (1 base, 2 mine, 3 theirs) and path
    private static final Pattern UNMERGED_ENTRY = Pattern.compile("([0-7]{6}) ([0-9a-f]{40,64}) ([123])\t(.+)$", Pattern.DOTALL); //$NON-NLS-1$
    private static final String DEFAULT_REMOTE = "origin"; //$NON-NLS-1$
    // Scheme, and host with port, of the address of a remote
    private static final Pattern SERVER = Pattern.compile("([a-z][a-z0-9+.-]*)://(?:[^/]*@)?([^/]+)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern PROXY_REFUSED = Pattern.compile("(?:error:|HTTP code|response) 407\\b"); //$NON-NLS-1$
    // scheme://user:password@host
    private static final Pattern ADDRESS_WITH_PASSWORD = Pattern.compile("[a-z][a-z0-9+.-]*://[^/?#]*:[^/?#]*@.*", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final String LOCAL_BRANCHES = "refs/heads/"; //$NON-NLS-1$
    private static final String REMOTE_BRANCHES = "refs/remotes/"; //$NON-NLS-1$
    private static final String FETCH_HEAD = "FETCH_HEAD"; //$NON-NLS-1$
    private static final String MERGE_HEAD = "MERGE_HEAD"; //$NON-NLS-1$

    // null until checked, then whether "git --version" ran
    @Nullable
    private static volatile Boolean available;

    /**
     * State of a working copy.
     *
     * @param branch      current branch, or null when detached
     * @param upstream    whether the branch has an upstream (ahead and behind are known)
     * @param ahead       local commits not pushed
     * @param behind      remote commits not pulled, as of the last fetch
     * @param conflicts   files with merge conflicts, in the whole repository: one outside the root stops a commit too
     * @param changes     changed, new and deleted files under the root
     */
    record Status(
        @Nullable String branch,
        boolean upstream,
        int ahead,
        int behind,
        @NotNull Set<Path> conflicts,
        @NotNull List<Path> changes
    ) {
        @NotNull
        Status withDistance(@NotNull Distance distance) {
            return new Status(branch, upstream, distance.ahead(), distance.behind(), conflicts, changes);
        }
    }

    /**
     * How far a branch and its upstream are apart.
     *
     * @param ahead  local commits not pushed
     * @param behind remote commits not pulled, as of the last fetch
     */
    record Distance(int ahead, int behind) {
    }

    /**
     * A branch to switch to.
     *
     * @param ref     full name of the reference
     * @param name    name for the user: "main", or "origin/main" for a branch that only the remote has
     * @param current whether it is checked out
     */
    record Branch(@NotNull String ref, @NotNull String name, boolean current) {
        boolean isLocal() {
            return ref.startsWith(LOCAL_BRANCHES);
        }

        /**
         * The name of the local branch for a branch of a remote: without the remote's name.
         */
        @NotNull
        private String localName() {
            return isLocal() ? name : name.substring(name.indexOf('/') + 1);
        }
    }

    /**
     * What {@link #fetch} got for the current branch. Two equal ones are the same merge.
     *
     * @param branch   the current branch, or null when detached
     * @param head     the current commit, or null if there is none yet
     * @param fetched  the entries of FETCH_HEAD to merge: commit, tab, tab, where it comes from
     * @param distance how far the current commit and the ones to merge are apart
     */
    record Incoming(@Nullable String branch, @Nullable String head, @NotNull List<String> fetched, @NotNull Distance distance) {
        /**
         * Whether both sides have commits, so that a merge commit is needed.
         */
        boolean isDiverged() {
            return distance.ahead() > 0 && distance.behind() > 0;
        }

        @NotNull
        private List<String> commits() {
            return fetched.stream().map(line -> line.substring(0, line.indexOf('\t'))).toList();
        }
    }

    /**
     * Result of a git command: exit code 0 is success; the output is stdout and stderr together.
     */
    record Result(int exitCode, @NotNull String output) {
        boolean ok() {
            return exitCode == 0;
        }
    }

    /**
     * A file that Git could not merge.
     *
     * @param path   path in the repository, as Git writes it
     * @param file   the file
     * @param base   blob of the common version, or null if there is none
     * @param mine   blob of the version of this working copy, or null if it was deleted (or renamed) here
     * @param theirs blob of the version of the others, or null if they deleted (or renamed) it
     */
    record Conflict(@NotNull String path, @NotNull Path file, @Nullable String base, @Nullable String mine, @Nullable String theirs) {
    }

    /**
     * What a conflict needs before it can be committed.
     */
    enum ConflictState {
        /** The file is outside the root: Chromite does not touch it */
        OUTSIDE,
        /** The conflict markers are still in the file */
        MARKERS,
        /** Git wrote no markers and left one version in the folder: the user chooses between the two */
        CHOOSE_VERSION,
        /** Only one side still has the file: the user chooses whether it stays */
        CHOOSE_FILE,
        /** The user edited the markers away or deleted the file */
        RESOLVED
    }

    /**
     * How a conflict is resolved.
     */
    enum Choice {
        /** The file as it is in the folder (also if it is deleted there) */
        KEEP,
        THEIRS,
        DELETE
    }

    private QueryLibraryGit() {
    }

    /**
     * Whether {@code git} can be run. The first call runs {@code git --version} (job thread); later calls are cached.
     */
    static boolean checkAvailable() {
        Boolean result = available;
        if (result == null) {
            try {
                result = run(Path.of(".").toAbsolutePath(), LOCAL_TIMEOUT_SECONDS, null, "--version").ok(); //$NON-NLS-1$ //$NON-NLS-2$
            } catch (IOException e) {
                log.debug("Git is not available: " + e.getMessage());
                result = false;
            }
            available = result;
        }
        return result;
    }

    /**
     * The cached answer of {@link #checkAvailable} for the EDT: false while unknown.
     */
    static boolean isAvailable() {
        return Boolean.TRUE.equals(available);
    }

    /**
     * The top folder of the Git working copy that contains a folder, or null.
     */
    @Nullable
    static Path findWorkTree(@NotNull Path folder) {
        for (Path dir = folder.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            // A folder for a repository, a file for a linked worktree or a submodule
            if (Files.exists(dir.resolve(".git"))) { //$NON-NLS-1$
                return dir;
            }
        }
        return null;
    }

    /**
     * Whether a root belongs to the working copy found by {@link #findWorkTree}: it is the working copy's top folder,
     * or Git tracks at least one file under it. An ignored or untracked folder is not part of the repository, so its
     * Git state and commands would be the enclosing repository's. A subfolder that git can't check is not taken.
     */
    static boolean isTracked(@NotNull Path root, @NotNull Path workTree) {
        if (root.toAbsolutePath().normalize().equals(workTree)) {
            return true;
        }
        try {
            // Exit code 0: some index entry is under the root; 1: none; anything else: git failed
            return run(root, LOCAL_TIMEOUT_SECONDS, null, "ls-files", "--error-unmatch", "--", ".").ok(); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        } catch (IOException e) {
            log.debug("Can't check whether " + root + " is tracked: " + e.getMessage());
            return false;
        }
    }

    /**
     * Reads the state of the working copy, limited to the files under the root.
     */
    @NotNull
    static Status status(@NotNull Path root, @NotNull Path workTree) throws IOException {
        Result result = run(root, LOCAL_TIMEOUT_SECONDS, null,
            "--no-optional-locks", "status", "--porcelain=v2", "--branch", "-z", "--untracked-files=all", "--", "."); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
        if (!result.ok()) {
            throw new IOException(result.output().strip());
        }
        Set<Path> conflicts = new LinkedHashSet<>();
        conflicts(workTree).forEach(conflict -> conflicts.add(conflict.file()));
        return parseStatus(result.output(), workTree, conflicts);
    }

    @NotNull
    private static Status parseStatus(@NotNull String output, @NotNull Path workTree, @NotNull Set<Path> conflicts) {
        String branch = null;
        boolean upstream = false;
        int ahead = 0;
        int behind = 0;
        List<Path> changes = new ArrayList<>();
        String[] entries = output.split("\0"); //$NON-NLS-1$
        for (int i = 0; i < entries.length; i++) {
            String entry = entries[i];
            if (entry.startsWith("# branch.head ")) { //$NON-NLS-1$
                String head = entry.substring("# branch.head ".length()); //$NON-NLS-1$
                branch = head.equals("(detached)") ? null : head; //$NON-NLS-1$
            } else if (entry.startsWith("# branch.upstream ")) { //$NON-NLS-1$
                upstream = true;
            } else if (entry.startsWith("# branch.ab ")) { //$NON-NLS-1$
                // "# branch.ab +1 -2"
                String[] parts = entry.substring("# branch.ab ".length()).split(" "); //$NON-NLS-1$ //$NON-NLS-2$
                if (parts.length == 2) {
                    ahead = parseCount(parts[0]);
                    behind = parseCount(parts[1]);
                }
            } else if (entry.startsWith("1 ")) { //$NON-NLS-1$
                addPath(changes, workTree, entry, 9);
            } else if (entry.startsWith("2 ")) { //$NON-NLS-1$
                addPath(changes, workTree, entry, 10);
                // The original path of a rename follows as its own entry
                i++;
            } else if (entry.startsWith("u ")) { //$NON-NLS-1$
                addPath(changes, workTree, entry, 11);
            } else if (entry.startsWith("? ")) { //$NON-NLS-1$
                changes.add(workTree.resolve(entry.substring(2)).normalize());
            }
        }
        return new Status(branch, upstream, ahead, behind, Collections.unmodifiableSet(conflicts), List.copyOf(changes));
    }

    private static void addPath(@NotNull List<Path> changes, @NotNull Path workTree, @NotNull String entry, int fields) {
        String[] parts = entry.split(" ", fields); //$NON-NLS-1$
        if (parts.length == fields) {
            changes.add(workTree.resolve(parts[fields - 1]).normalize());
        }
    }

    private static int parseCount(@NotNull String value) {
        try {
            return Math.abs(Integer.parseInt(value.replace("+", ""))); //$NON-NLS-1$ //$NON-NLS-2$
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * {@code git fetch}: gets the commits of the branch's upstream without changing a file. {@link #readIncoming} tells which, and
     * {@link #merge} merges them.
     */
    @NotNull
    static Result fetch(@NotNull Path root) throws IOException {
        Result fetched = run(root, REMOTE_TIMEOUT_SECONDS, null, "fetch"); //$NON-NLS-1$
        // Nothing to merge: no branch, no upstream, or its branch is gone from the remote. git fetch doesn't mind, git pull says why
        return !fetched.ok() || !readFetched(root).isEmpty() ? fetched
            : run(root, REMOTE_TIMEOUT_SECONDS, null, "pull", "--no-rebase", "--no-edit"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Gets the commits of the upstream of a branch without anybody waiting for it: nothing is asked, and only the remote-tracking
     * branch changes. Only the remote of the branch is contacted, also if Git is set to fetch from all. It fails where the user has
     * to sign in or to accept a host key; {@link #fetch} asks for that. Its output is in English, for {@link #isSignInRefused}.
     */
    @NotNull
    static Result fetchInBackground(@NotNull Path root, @NotNull String branch) throws IOException {
        String remote = getConfig(root, "branch." + branch + ".remote"); //$NON-NLS-1$ //$NON-NLS-2$
        String remoteBranch = getConfig(root, "branch." + branch + ".merge"); //$NON-NLS-1$ //$NON-NLS-2$
        if (remote == null || remote.equals(".") || remoteBranch == null) { //$NON-NLS-1$
            // The upstream is a branch of this repository
            return new Result(0, ""); //$NON-NLS-1$
        }
        String ssh = getSshCommand(root);
        return run(root, BACKGROUND_TIMEOUT_SECONDS, null, environment -> {
                environment.remove("GIT_ASKPASS"); //$NON-NLS-1$
                environment.remove("SSH_ASKPASS"); //$NON-NLS-1$
                // Git Credential Manager uses what it has stored and shows no window
                environment.put("GCM_INTERACTIVE", "never"); //$NON-NLS-1$ //$NON-NLS-2$
                environment.put("GIT_SSH_COMMAND", ssh); //$NON-NLS-1$
                environment.put("LC_ALL", "C"); //$NON-NLS-1$ //$NON-NLS-2$
            },
            "-c", "core.askPass=", "-c", "credential.interactive=false", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            // No clean-up of the repository, which could hold up a command of the user
            "-c", "maintenance.auto=false", "-c", "gc.auto=0", "-c", "fetch.writeCommitGraph=false", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            // If Chromite itself is ended by force, a server that never answers does not keep git running
            "-c", "http.lowSpeedLimit=1", "-c", "http.lowSpeedTime=" + BACKGROUND_TIMEOUT_SECONDS, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            // FETCH_HEAD belongs to the user's own git fetch
            "fetch", "-q", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head", "--", remote, remoteBranch); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    }

    /**
     * Whether the server took no stored sign-in. Git has no exit code for it. It is another failure if nothing was stored.
     */
    static boolean isSignInRefused(@NotNull Result fetched) {
        return !fetched.ok() && fetched.output().contains("Authentication failed"); //$NON-NLS-1$
    }

    /**
     * Whether the proxy in Git's configuration wants a sign-in, or took none of the one it got.
     */
    static boolean isProxyRefused(@NotNull Result fetched) {
        return !fetched.ok() && PROXY_REFUSED.matcher(fetched.output()).find();
    }

    /**
     * The server a branch is fetched from: scheme, host and port of its remote's address, or the whole address if it has none (a
     * folder, "host:path"). Null without a remote. Nothing is contacted.
     */
    @Nullable
    static String getServer(@NotNull Path root, @NotNull String branch) throws IOException {
        String remote = getConfig(root, "branch." + branch + ".remote"); //$NON-NLS-1$ //$NON-NLS-2$
        if (remote == null) {
            return null;
        }
        // The address as Git uses it, after url.<base>.insteadOf
        String address = run(root, LOCAL_TIMEOUT_SECONDS, null, "ls-remote", "--get-url", "--", remote).output().strip(); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Matcher matcher = SERVER.matcher(address);
        if (!matcher.lookingAt()) {
            return address;
        }
        String server = (matcher.group(1) + "://" + matcher.group(2)).toLowerCase(Locale.ROOT); //$NON-NLS-1$
        return server.replaceFirst("^(https://.*):443$|^(http://.*):80$", "$1$2"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The user's ssh command (in Git's order of precedence) with the option that makes it fail instead of asking.
     */
    @NotNull
    private static String getSshCommand(@NotNull Path root) throws IOException {
        String command = System.getenv("GIT_SSH_COMMAND"); //$NON-NLS-1$
        if (CommonUtils.isEmptyTrimmed(command)) {
            command = getConfig(root, "core.sshCommand"); //$NON-NLS-1$
        }
        if (command == null) {
            String program = System.getenv("GIT_SSH"); //$NON-NLS-1$
            // Git gives the command to a shell
            command = CommonUtils.isEmptyTrimmed(program) ? "ssh" : "'" + program.replace("'", "'\\''") + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        }
        // PuTTY's plink and TortoisePlink have another option than OpenSSH
        return command + (command.toLowerCase(Locale.ROOT).contains("plink") ? " -batch" : " -o BatchMode=yes"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @Nullable
    private static String getConfig(@NotNull Path root, @NotNull String key) throws IOException {
        Result result = run(root, LOCAL_TIMEOUT_SECONDS, null, "config", "--get", key); //$NON-NLS-1$ //$NON-NLS-2$
        return result.ok() && !result.output().isBlank() ? result.output().strip() : null;
    }

    /**
     * Counts the commits between a branch and its upstream, without reading the files as {@link #status} does.
     */
    @NotNull
    static Distance readDistance(@NotNull Path root, @NotNull String branch) throws IOException {
        Result result = run(root, LOCAL_TIMEOUT_SECONDS, null, "rev-list", "--count", "--left-right", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            branch + "@{upstream}...refs/heads/" + branch); //$NON-NLS-1$
        String[] counts = result.output().strip().split("\\s+"); //$NON-NLS-1$
        if (!result.ok() || counts.length != 2) {
            throw new IOException(result.output().strip());
        }
        return new Distance(parseCount(counts[1]), parseCount(counts[0]));
    }

    /**
     * The entries of FETCH_HEAD for the branch that the current one is merged with: Git marks all others.
     */
    @NotNull
    private static List<String> readFetched(@NotNull Path root) throws IOException {
        Result path = run(root, LOCAL_TIMEOUT_SECONDS, null, "rev-parse", "--git-path", FETCH_HEAD); //$NON-NLS-1$ //$NON-NLS-2$
        Path file = root.resolve(path.output().strip());
        if (!path.ok() || !Files.exists(file)) {
            return List.of();
        }
        // Not readAllLines: the address of a remote may have another character set, which must not stop a Pull
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().filter(line -> line.contains("\t\t")).toList(); //$NON-NLS-1$
    }

    /**
     * Reads what a merge after {@link #fetch} takes. The commits are counted by their IDs: FETCH_HEAD and the remote-tracking branch
     * can change at any time, also by another program.
     */
    @NotNull
    static Incoming readIncoming(@NotNull Path root) throws IOException {
        List<String> fetched = readFetched(root);
        Result branch = run(root, LOCAL_TIMEOUT_SECONDS, null, "symbolic-ref", "-q", "HEAD"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Result head = run(root, LOCAL_TIMEOUT_SECONDS, null, "rev-parse", "-q", "--verify", "HEAD"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        Incoming incoming = new Incoming(branch.ok() ? branch.output().strip() : null, head.ok() ? head.output().strip() : null, fetched,
            new Distance(0, 0));
        List<String> mine = incoming.head() != null ? List.of(incoming.head()) : List.of();
        List<String> theirs = incoming.commits();
        return new Incoming(incoming.branch(), incoming.head(), fetched, new Distance(countCommits(root, mine, theirs), countCommits(root, theirs, mine)));
    }

    /**
     * Counts the commits that are in some of the first ones and in none of the second ones.
     */
    private static int countCommits(@NotNull Path root, @NotNull List<String> in, @NotNull List<String> notIn) throws IOException {
        if (in.isEmpty()) {
            return 0;
        }
        List<String> args = new ArrayList<>(List.of("rev-list", "--count")); //$NON-NLS-1$ //$NON-NLS-2$
        args.addAll(in);
        args.add("--not"); //$NON-NLS-1$
        args.addAll(notIn);
        Result result = run(root, LOCAL_TIMEOUT_SECONDS, null, args.toArray(String[]::new));
        if (!result.ok()) {
            throw new IOException(result.output().strip());
        }
        return parseCount(result.output().strip());
    }

    /**
     * Merges what {@link #readIncoming} read, as {@code git pull} does: forward to it if there are no own commits, else with a merge
     * commit. Conflicts stop the merge; read them with {@link #status}.
     */
    @NotNull
    static Result merge(@NotNull Path root, @NotNull Incoming incoming) throws IOException {
        if (incoming.fetched().isEmpty()) {
            // Without a commit, git merge would take the remote-tracking branch
            return new Result(0, ""); //$NON-NLS-1$
        }
        // Merging by commit ID would make Git write only that ID into the message. The first commit of a branch is taken as it is
        Result message = incoming.head() == null ? new Result(0, "") //$NON-NLS-1$
            : run(root, LOCAL_TIMEOUT_SECONDS, String.join("\n", incoming.fetched()) + "\n", "fmt-merge-msg"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (!message.ok()) {
            return message;
        }
        // git merge reads no message from the standard input
        Path file = Files.createTempFile("chromite-merge", ".txt"); //$NON-NLS-1$ //$NON-NLS-2$
        try {
            Files.writeString(file, message.output());
            // --no-log: with merge.log set, the message already lists the commits
            List<String> args = new ArrayList<>(List.of("merge", "--no-edit", "--no-log", "-F", file.toString())); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            args.addAll(incoming.commits());
            // A large file may be downloaded only now (Git LFS)
            return run(root, REMOTE_TIMEOUT_SECONDS, null, args.toArray(String[]::new));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /**
     * Whether a merge was started and neither committed nor canceled.
     */
    static boolean isMerging(@NotNull Path root) throws IOException {
        return run(root, LOCAL_TIMEOUT_SECONDS, null, "rev-parse", "-q", "--verify", MERGE_HEAD).ok(); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Cancels the merge: {@code git merge --abort}. It puts back every file of the index, so a change of the user that has nothing
     * to do with the merge would be lost once a Commit &amp; Push that failed had staged it. Such files leave the index first.
     */
    @NotNull
    static Result abortMerge(@NotNull Path workTree) throws IOException {
        Set<String> own = listFiles(workTree, "diff", "--cached", "--no-renames", "--name-only", "-z", "HEAD"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        own.removeAll(listFiles(workTree, "diff", "--no-renames", "--name-only", "-z", "HEAD..." + MERGE_HEAD)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        StringBuilder output = new StringBuilder();
        if (!own.isEmpty()) {
            // Standard input: a command line has a limit
            Result reset = append(output, run(workTree, LOCAL_TIMEOUT_SECONDS, String.join("\0", own), //$NON-NLS-1$
                "--literal-pathspecs", "reset", "-q", "--pathspec-from-file=-", "--pathspec-file-nul", "HEAD")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
            if (!reset.ok()) {
                return new Result(reset.exitCode(), output.toString());
            }
        }
        Result abort = append(output, run(workTree, LOCAL_TIMEOUT_SECONDS, null, "merge", "--abort")); //$NON-NLS-1$ //$NON-NLS-2$
        return new Result(abort.exitCode(), output.toString());
    }

    @NotNull
    private static Set<String> listFiles(@NotNull Path workTree, @NotNull String... args) throws IOException {
        Result result = run(workTree, LOCAL_TIMEOUT_SECONDS, null, args);
        if (!result.ok()) {
            throw new IOException(result.output().strip());
        }
        Set<String> files = new LinkedHashSet<>(List.of(result.output().split("\0"))); //$NON-NLS-1$
        files.remove(""); //$NON-NLS-1$
        return files;
    }

    /**
     * The conflicts of the whole repository, from Git's index: the markers in the files don't tell them all.
     */
    @NotNull
    static List<Conflict> conflicts(@NotNull Path workTree) throws IOException {
        Result result = run(workTree, LOCAL_TIMEOUT_SECONDS, null, "ls-files", "-u", "-z"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (!result.ok()) {
            throw new IOException(result.output().strip());
        }
        Map<String, String[]> blobs = new LinkedHashMap<>();
        for (String entry : result.output().split("\0")) { //$NON-NLS-1$
            // find, not matches: a warning of git on the error stream may stand before an entry
            Matcher matcher = UNMERGED_ENTRY.matcher(entry);
            if (matcher.find()) {
                blobs.computeIfAbsent(matcher.group(4), path -> new String[3])[Integer.parseInt(matcher.group(3)) - 1] = matcher.group(2);
            }
        }
        List<Conflict> conflicts = new ArrayList<>();
        blobs.forEach((path, stages) -> conflicts.add(new Conflict(path, workTree.resolve(path).normalize(), stages[0], stages[1], stages[2])));
        return conflicts;
    }

    /**
     * What a conflict still needs. Without markers in the file it is only resolved if Git could write them.
     */
    @NotNull
    static ConflictState examine(@NotNull Path root, @NotNull Path workTree, @NotNull Conflict conflict) throws IOException {
        if (!conflict.file().startsWith(root.toAbsolutePath().normalize())) {
            return ConflictState.OUTSIDE;
        }
        // Git leaves a file in the folder unless neither side has it: a missing one was deleted by the user
        if (!Files.exists(conflict.file(), LinkOption.NOFOLLOW_LINKS) || conflict.mine() == null && conflict.theirs() == null) {
            return ConflictState.RESOLVED;
        }
        if (hasMarkers(conflict.file())) {
            return ConflictState.MARKERS;
        }
        if (conflict.mine() == null || conflict.theirs() == null) {
            return ConflictState.CHOOSE_FILE;
        }
        return canWriteMarkers(workTree, conflict) ? ConflictState.RESOLVED : ConflictState.CHOOSE_VERSION;
    }

    /**
     * Whether a file still has conflict markers, in any character set: the markers are ASCII, and the bytes that UTF-16
     * puts between the characters (and its byte order mark) are left out.
     */
    private static boolean hasMarkers(@NotNull Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).replace("\0", ""); //$NON-NLS-1$ //$NON-NLS-2$
        if (text.startsWith("\u00FF\u00FE") || text.startsWith("\u00FE\u00FF")) { //$NON-NLS-1$ //$NON-NLS-2$
            text = text.substring(2);
        }
        return text.lines().anyMatch(line -> line.startsWith(CONFLICT_MARKER) || line.startsWith(CONFLICT_END_MARKER));
    }

    /**
     * Whether Git merges the lines of a file, so that it marked the conflict in it. It does not for a file it takes for
     * binary (one of the three versions is enough) or whose {@code merge} attribute is off.
     */
    private static boolean canWriteMarkers(@NotNull Path workTree, @NotNull Conflict conflict) throws IOException {
        Result attribute = run(workTree, LOCAL_TIMEOUT_SECONDS, null, "check-attr", "-z", "merge", "--", conflict.path()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        if (!attribute.ok() || attribute.output().endsWith("\0unset\0") || attribute.output().endsWith("\0binary\0")) { //$NON-NLS-1$ //$NON-NLS-2$
            return false;
        }
        return isText(workTree, conflict.mine(), conflict.theirs())
            && (conflict.base() == null || isText(workTree, conflict.base(), conflict.mine()));
    }

    private static boolean isText(@NotNull Path workTree, @Nullable String blob, @Nullable String otherBlob) throws IOException {
        // "-\t-\t" instead of the numbers of lines: one of the two is binary
        Result result = run(workTree, LOCAL_TIMEOUT_SECONDS, null, "diff", "--numstat", blob, otherBlob); //$NON-NLS-1$ //$NON-NLS-2$
        return result.ok() && !result.output().contains("-\t-\t"); //$NON-NLS-1$
    }

    /**
     * Whether a branch without an upstream can be pushed: the remote that {@link #commitAndPush} sets as its upstream exists.
     */
    static boolean hasDefaultRemote(@NotNull Path root) throws IOException {
        return run(root, LOCAL_TIMEOUT_SECONDS, null, "remote", "get-url", DEFAULT_REMOTE).ok(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The local branches, then the branches of remotes (as of the last fetch) that no local branch has the name of.
     */
    @NotNull
    static List<Branch> readBranches(@NotNull Path root) throws IOException {
        Result result = run(root, LOCAL_TIMEOUT_SECONDS, null,
            "for-each-ref", "--format=%(refname)%09%(HEAD)%09%(symref)", LOCAL_BRANCHES, REMOTE_BRANCHES); //$NON-NLS-1$ //$NON-NLS-2$
        if (!result.ok()) {
            throw new IOException(result.output().strip());
        }
        List<Branch> branches = new ArrayList<>();
        Set<String> local = new HashSet<>();
        for (String line : result.output().split("\n")) { //$NON-NLS-1$
            String[] parts = line.split("\t", -1); //$NON-NLS-1$
            if (parts.length != 3 || !parts[2].isEmpty()) {
                // origin/HEAD is another name of a branch
                continue;
            }
            boolean isLocal = parts[0].startsWith(LOCAL_BRANCHES);
            Branch branch = new Branch(parts[0], parts[0].substring((isLocal ? LOCAL_BRANCHES : REMOTE_BRANCHES).length()), "*".equals(parts[1])); //$NON-NLS-1$
            if (isLocal) {
                local.add(branch.name());
            }
            if (isLocal || !local.contains(branch.localName())) {
                branches.add(branch);
            }
        }
        return branches;
    }

    /**
     * Counts the commits that only HEAD has: without a branch checked out they are hard to find after a switch.
     */
    static int countLoneCommits(@NotNull Path root) throws IOException {
        Result result = run(root, LOCAL_TIMEOUT_SECONDS, null, "rev-list", "--count", "HEAD", "--not", "--branches", "--remotes", "--tags"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
        return result.ok() ? parseCount(result.output().strip()) : 0;
    }

    /**
     * {@code git switch}; a branch of a remote gets a local one that follows it. Changes that are not committed go along, and Git
     * refuses a switch that would overwrite one.
     */
    @NotNull
    static Result switchBranch(@NotNull Path root, @NotNull Branch branch) throws IOException {
        // A large file may be downloaded only now (Git LFS)
        return branch.isLocal()
            ? run(root, REMOTE_TIMEOUT_SECONDS, null, "switch", "--no-overwrite-ignore", "--no-guess", branch.name()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            : run(root, REMOTE_TIMEOUT_SECONDS, null, "switch", "--no-overwrite-ignore", "-c", branch.localName(), "--track", branch.ref()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * Creates a branch at the current commit and switches to it. It gets its upstream from the first {@link #commitAndPush}.
     */
    @NotNull
    static Result createBranch(@NotNull Path root, @NotNull String name) throws IOException {
        return run(root, LOCAL_TIMEOUT_SECONDS, null, "switch", "--no-track", "-c", name); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Whether an address of a repository contains a password.
     */
    static boolean hasPassword(@NotNull String address) {
        return ADDRESS_WITH_PASSWORD.matcher(address).matches();
    }

    /**
     * The name of the folder that Git makes for an address: its last part without ".git". Empty if there is none.
     */
    @NotNull
    static String getRepositoryName(@NotNull String address) {
        String name = address.strip().replaceFirst("[/\\\\]+$", ""); //$NON-NLS-1$ //$NON-NLS-2$
        name = name.substring(Math.max(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')), name.lastIndexOf(':')) + 1);
        return name.endsWith(".git") ? name.substring(0, name.length() - ".git".length()) : name; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * {@code git clone} into a folder that is not there or empty. Interrupting the thread cancels it.
     *
     * @return null if it was canceled; the folder is then as it was
     */
    @Nullable
    static Result cloneRepository(@NotNull String address, @NotNull Path folder) throws IOException {
        boolean exists = Files.exists(folder);
        boolean clean = !exists || isEmptyFolder(folder);
        Result result = null;
        try {
            result = run(Path.of(".").toAbsolutePath(), CLONE_TIMEOUT_SECONDS, null, "clone", "--", address, folder.toString()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        } catch (IOException e) {
            if (!Thread.interrupted()) {
                throw e;
            }
        }
        // Git itself removes what it wrote when it fails, but not when it is ended
        if (clean && (result == null || result.exitCode() == TIMED_OUT)) {
            deleteClone(folder, exists);
        }
        return result;
    }

    private static boolean isEmptyFolder(@NotNull Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return false;
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.findAny().isEmpty();
        }
    }

    /**
     * Deletes what an ended clone wrote into a folder that had nothing in it.
     */
    private static void deleteClone(@NotNull Path folder, boolean keepFolder) throws IOException {
        for (int attempt = 0; Files.exists(folder); attempt++) {
            try (Stream<Path> files = Files.walk(folder)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                    if (keepFolder && path.equals(folder)) {
                        continue;
                    }
                    if (!Files.isSymbolicLink(path)) {
                        // Git writes its object files read-only, and Windows does not delete such a file
                        path.toFile().setWritable(true);
                    }
                    Files.delete(path);
                }
                return;
            } catch (IOException | UncheckedIOException e) {
                // The processes that were ended hold their files a moment longer
                if (attempt == 20) {
                    throw new IOException(e.getMessage(), e);
                }
                RuntimeUtils.pause(100);
            }
        }
    }

    /**
     * {@code git init}: makes a folder a repository. Its files are not committed.
     */
    @NotNull
    static Result init(@NotNull Path root) throws IOException {
        return run(root, LOCAL_TIMEOUT_SECONDS, null, "init"); //$NON-NLS-1$
    }

    /**
     * Whether the current branch has a commit: a new repository has none.
     */
    static boolean hasCommit(@NotNull Path root) throws IOException {
        return run(root, LOCAL_TIMEOUT_SECONDS, null, "rev-parse", "-q", "--verify", "HEAD").ok(); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    /**
     * Asks a remote that is not configured for its branches. The output lists the ones with a commit that this repository does not
     * have: nothing can be pushed to them, and Git does not merge a history that has nothing in common with this one.
     */
    @NotNull
    static Result findUnknownBranches(@NotNull Path root, @NotNull String address) throws IOException {
        Result branches = run(root, REMOTE_TIMEOUT_SECONDS, null, "ls-remote", "--heads", "--", address); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (!branches.ok()) {
            return branches;
        }
        // Git may write a warning between the lines
        List<String> commits = branches.output().lines().filter(line -> line.contains("\trefs/heads/")) //$NON-NLS-1$
            .map(line -> line.substring(0, line.indexOf('\t'))).toList();
        if (commits.isEmpty()) {
            return new Result(0, ""); //$NON-NLS-1$
        }
        Result known = run(root, LOCAL_TIMEOUT_SECONDS, String.join("\n", commits) + "\n", "cat-file", "--batch-check=%(objectname)"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        return new Result(known.exitCode(), known.ok()
            ? String.join("\n", known.output().lines().filter(line -> line.endsWith(" missing")).toList()) : known.output()); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Adds the remote that {@link #commitAndPush} pushes a branch without an upstream to.
     */
    @NotNull
    static Result addRemote(@NotNull Path root, @NotNull String address) throws IOException {
        return run(root, LOCAL_TIMEOUT_SECONDS, null, "remote", "add", "--", DEFAULT_REMOTE, address); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * Takes back {@link #addRemote}.
     */
    static void removeRemote(@NotNull Path root) throws IOException {
        run(root, LOCAL_TIMEOUT_SECONDS, null, "remote", "remove", DEFAULT_REMOTE); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Resolves the conflicts as chosen, stages everything under the root, commits it with the message (if there is something
     * to commit, or a merge to conclude) and pushes. Each step's output is appended; the first failure stops.
     *
     * @param choices how each conflict ({@link Conflict#path}) is resolved; nothing is done if one has no choice
     */
    @NotNull
    static Result commitAndPush(
        @NotNull Path root,
        @NotNull Path workTree,
        @NotNull String message,
        boolean upstream,
        @NotNull Map<String, Choice> choices
    ) throws IOException {
        StringBuilder output = new StringBuilder();
        List<Conflict> conflicts = conflicts(workTree);
        for (Conflict conflict : conflicts) {
            if (!choices.containsKey(conflict.path())) {
                // A conflict that came after the questions
                output.append("unmerged: ").append(conflict.path()).append('\n'); //$NON-NLS-1$
            }
        }
        if (!output.isEmpty()) {
            return new Result(-1, output.toString());
        }
        for (Conflict conflict : conflicts) {
            Result resolved = append(output, resolve(workTree, conflict, choices.get(conflict.path())));
            if (!resolved.ok()) {
                return new Result(resolved.exitCode(), output.toString());
            }
        }
        Result add = append(output, run(root, LOCAL_TIMEOUT_SECONDS, null, "add", "-A", "--", ".")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        if (!add.ok()) {
            return new Result(add.exitCode(), output.toString());
        }
        boolean merging = isMerging(root);
        // Exit code 1: staged changes under the root
        boolean staged = run(root, LOCAL_TIMEOUT_SECONDS, null, "diff", "--cached", "--quiet", "--", ".").exitCode() == 1; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        if (merging || staged) {
            // A merge can only be concluded as a whole; otherwise only the root's files are committed
            Result commit = append(output, merging
                ? run(root, LOCAL_TIMEOUT_SECONDS, message, "commit", "-F", "-") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                : run(root, LOCAL_TIMEOUT_SECONDS, message, "commit", "-F", "-", "--", ".")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            if (!commit.ok()) {
                return new Result(commit.exitCode(), output.toString());
            }
        }
        Result push = append(output, upstream
            ? run(root, REMOTE_TIMEOUT_SECONDS, null, "push") //$NON-NLS-1$
            : run(root, REMOTE_TIMEOUT_SECONDS, null, "push", "-u", DEFAULT_REMOTE, "HEAD")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return new Result(push.exitCode(), output.toString());
    }

    @NotNull
    private static Result resolve(@NotNull Path workTree, @NotNull Conflict conflict, @NotNull Choice choice) throws IOException {
        // The path as it is: brackets and stars in a file name are not a pattern
        if (choice == Choice.DELETE) {
            return run(workTree, LOCAL_TIMEOUT_SECONDS, null, "--literal-pathspecs", "rm", "-q", "-f", "--", conflict.path()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        }
        if (choice == Choice.THEIRS) {
            Result result = run(workTree, LOCAL_TIMEOUT_SECONDS, null, "--literal-pathspecs", "checkout", "-q", "--theirs", "--", conflict.path()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            if (!result.ok()) {
                return result;
            }
        }
        // With -A also for a file that is deleted in the folder
        return run(workTree, LOCAL_TIMEOUT_SECONDS, null, "--literal-pathspecs", "add", "-A", "--", conflict.path()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    @NotNull
    private static Result append(@NotNull StringBuilder output, @NotNull Result result) {
        if (!result.output().isBlank()) {
            output.append(result.output().strip()).append('\n');
        }
        return result;
    }

    /**
     * Runs git in a folder and waits for it.
     *
     * @param input text for the standard input (UTF-8), or null
     * @throws IOException if git can't be started
     */
    @NotNull
    private static Result run(@NotNull Path dir, long timeoutSeconds, @Nullable String input, @NotNull String... args) throws IOException {
        return run(dir, timeoutSeconds, input, environment -> {
        }, args);
    }

    @NotNull
    private static Result run(
        @NotNull Path dir,
        long timeoutSeconds,
        @Nullable String input,
        @NotNull Consumer<Map<String, String>> environment,
        @NotNull String... args
    ) throws IOException {
        List<String> command = new ArrayList<>();
        command.add(GIT);
        // File names as they are (not octal escapes) in the human output
        command.add("-c"); //$NON-NLS-1$
        command.add("core.quotepath=off"); //$NON-NLS-1$
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(dir.toFile());
        builder.redirectErrorStream(true);
        // Never wait for a password typed into a terminal nobody sees; credential helpers still work
        builder.environment().put("GIT_TERMINAL_PROMPT", "0"); //$NON-NLS-1$ //$NON-NLS-2$
        environment.accept(builder.environment());
        Process process = builder.start();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream stream = process.getInputStream()) {
                stream.transferTo(bytes);
            } catch (IOException e) {
                log.debug("Git output: " + e.getMessage());
            }
        }, "Query Library git output"); //$NON-NLS-1$
        reader.setDaemon(true);
        reader.start();
        try (OutputStream stdin = process.getOutputStream()) {
            if (input != null) {
                stdin.write(input.getBytes(StandardCharsets.UTF_8));
            }
        }
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                kill(process);
                reader.join(1000);
                return new Result(TIMED_OUT, bytes.toString(StandardCharsets.UTF_8) + "\ngit " + String.join(" ", args) //$NON-NLS-1$ //$NON-NLS-2$
                    + ": timed out after " + timeoutSeconds + " s"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            reader.join(5000);
        } catch (InterruptedException e) {
            kill(process);
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
        return new Result(process.exitValue(), bytes.toString(StandardCharsets.UTF_8));
    }

    /**
     * Ends a command and what it started: git leaves the contact with a server to another process (git-remote-https, ssh), which
     * would go on waiting.
     */
    private static void kill(@NotNull Process process) {
        List<ProcessHandle> started = process.descendants().toList();
        process.destroyForcibly();
        started.forEach(ProcessHandle::destroyForcibly);
    }
}
