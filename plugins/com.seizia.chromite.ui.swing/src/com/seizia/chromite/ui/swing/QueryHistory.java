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

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.preferences.DBPPreferenceStore;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.PrefUtils;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.SwingUtilities;

/**
 * Query history: every statement executed in a query window, and on request the changes made outside them, kept in the
 * workspace across restarts.
 *
 * 설계:
 * <ul>
 *     <li>DBeaver의 쿼리 관리자(QM, {@code QMUtils.getEventBrowser})는 CE에서 이번 실행의 메모리 기록뿐이고({@code QMRegistryImpl}의 기본 이벤트 브라우저),
 *     파일 기록({@code QMLogFileWriter})은 메타데이터 읽기 같은 내부 쿼리까지 섞인 글자 로그라 다시 읽을 수 없다. 그래서 편집기가 실행한
 *     문장만 Chromite 저장소에 남긴다. 편집기는 엔진의 문장 끝 이벤트({@code SQLQueryListener.onEndQuery})에서 {@link #add}를 부른다.</li>
 *     <li>저장: 작업 공간 {@code .metadata/chromite-query-history.jsonl}에 기록마다 JSON 한 줄을 덧붙인다. 덧붙이기라 실행할 때마다 파일 전체를
 *     다시 쓰지 않고, 앱이 비정상 종료되어도 그때까지의 기록이 남는다. 처음 읽을 때 보관 기간({@link #getRetentionDays}, Tools &gt; Options)이 지난 기록과
 *     깨진 줄을 빼고 파일을 다시 쓴다. {@value #MAX_ENTRIES}개를 넘으면 오래된 조회부터 버리고, 변경은 {@value #MAX_CHANGES}개까지 남긴다.</li>
 *     <li>쿼리 창 밖의 변경({@link QueryHistoryRecorder}, Options에서 켤 때만): 문장이 끝난 때에는 트랜잭션이 어떻게 끝날지 모르므로, 끝난 뒤
 *     그 결과를 새 줄({@link Outcome})로 덧붙인다. 읽을 때 기록에 합치고, 그 줄이 없는 기록은 "알 수 없음"으로 읽는다. 앱이 먼저 끝나도 결과를
 *     꾸미지 않는다. 옵션을 끄면 이 항목들이 비고 파일은 전과 같다.</li>
 *     <li>연결은 ID와 이름을 함께 남긴다. 다시 열 때는 ID로 찾고, 지웠거나 다른 작업 공간이면 이름만 보인다.</li>
 *     <li>DB/스키마는 둘을 남긴다. {@link Entry#database}는 목록에 보이는 글자로, 문장이 세션을 옮겼으면 옮긴 뒤의 것이다. {@link Entry#catalog}와
 *     {@link Entry#schema}는 문장이 시작한 곳이고, 기록에서 연 창은 거기서 돈다({@link Entry#getPlace}): 옮긴 뒤의 곳에서 다시 돌면 배치의 앞
 *     문장이 다른 DB에서 돈다. 이름을 따로 두는 것은 이름에 점이 있으면 글자 하나에서 나눌 수 없기 때문이다. 두 칸이 없는 예전 기록은 글자로 찾는다.</li>
 *     <li>값을 바인딩한 실행(Query Library)은 {@code :name}이 남은 문장과 바인딩한 값·형식({@link Entry#parameters})을 남긴다.
 *     기록에서 다시 실행할 때 같은 값을 다시 바인딩하기 위해서다. 이 항목이 없는 예전 기록과 다른 실행은 그대로 읽힌다.</li>
 * </ul>
 * 메서드는 어느 스레드에서 불러도 된다(파일 쓰기는 이 클래스의 잠금 안). UI 스레드에서 바꾸면 작업에서 쓴다. {@link #getEntries}만 UI 스레드에서
 * 부르지 않는다: 처음에는 파일을 읽는다.
 *
 * 변경 이력:
 * - 2026-11-06 최초 작성 (docs/chromite/swing-sql-editor-plus.md)
 * - 2026-11-08 바인딩한 실행의 값({@link Parameter}) (docs/chromite/swing-query-library.md "매개변수 대화상자와 바인딩 하나로")
 * - 2026-11-08 값의 주석 줄({@link Parameter#toCommentLines})을 기록 미리 보기와 SQL 터미널이 함께 씀 (docs/chromite/swing-sql-terminal.md)
 * - 2026-12-26 문장이 시작한 DB/스키마({@link Entry#catalog}, {@link Entry#schema}, {@link Entry#getPlace}): 기록에서 연 창이 연결의 기본 DB에서 돌아
 *   다른 DB의 같은 이름 표를 바꿨다 (작업 735, docs/chromite/swing-sql-editor-plus.md "기록의 DB에서 다시 실행")
 * - 2026-12-27 쿼리 창 밖의 변경과 함께 남기는 항목({@link Entry#source}부터), 트랜잭션 결과 줄, 변경을 더 오래 남기는 한도, UI 스레드에서
 *   파일을 쓰지 않음 (작업 810, docs/chromite/swing-sql-editor-plus.md "쿼리 창 밖의 변경")
 * - 2026-12-28 기록마다 파일을 열고 닫지 않고 열어 두며, 연 지 1초가 지났으면 다음 기록이 다시 엶: 문장이 많은 스크립트에서 기록 시간의 대부분이 열기였다. 쓰다 만 줄은
 *   지움 (작업 1107, docs/chromite/swing-sql-editor-plus.md "쿼리 기록")
 * - 2026-12-28 깨진 바이트는 그 줄에서만 잃음. 전에는 글자 하나가 잘려도 기록 전체가 비어 보였고, 다음에 파일을 다시 쓸 때 모두 사라졌다.
 *   다 읽지 못한 파일은 다시 쓰지 않음 (작업 1133, docs/chromite/swing-sql-editor-plus.md "쿼리 기록")
 * - 2026-12-28 줄바꿈 없이 끝난 파일에는 새 줄에서 시작함({@link #lineEndKnown}). 전에는 앞서 죽은 앱이 줄바꿈만 못 쓴 경우 첫 기록이
 *   마지막 줄에 붙어 둘 다 사라졌다 (작업 1137, docs/chromite/swing-sql-editor-plus.md "쿼리 기록")
 * - 2026-12-30 Chromite: 매개변수 값의 CR도 공백으로. 주석이 그 자리에서 끝났다 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
final class QueryHistory {

    private static final Log log = Log.getLog(QueryHistory.class);

    static final String PREF_RETENTION_DAYS = "sqlEditor.history.retentionDays"; //$NON-NLS-1$
    static final int DEFAULT_RETENTION_DAYS = 30;
    static final int MAX_RETENTION_DAYS = 3650;
    static final String PREF_RECORD_OUTSIDE = "sqlEditor.history.recordOutside"; //$NON-NLS-1$
    // Agent calls up to this time are not listed: Clear History cannot remove them from the Agent's own audit log
    private static final String PREF_AGENT_CLEARED = "sqlEditor.history.agentClearedUntil"; //$NON-NLS-1$
    private static final int MAX_ENTRIES = 20000;
    private static final int MAX_CHANGES = 100000;
    // Of all statements together: a save of many large values must not fill the memory
    private static final long MAX_CHARACTERS = 100_000_000;
    // Statements of one outcome line
    private static final int MAX_OUTCOME_IDS = 500;
    private static final String FILE_NAME = "chromite-query-history.jsonl"; //$NON-NLS-1$

    enum Status {
        SUCCESS, ERROR, CANCELED
    }

    /**
     * What ran the statement.
     */
    enum Source {
        QUERY_WINDOW, RESULTS_GRID, OBJECT_CHANGE, TASK, TOOL, AGENT, MCP
    }

    /**
     * How the statement's transaction ended, as {@link QueryHistoryTransactions} saw it.
     */
    enum Transaction {
        AUTO_COMMIT, COMMITTED, ROLLED_BACK, NOT_KNOWN
    }

    /**
     * One executed statement.
     *
     * @param time         start time (epoch milliseconds)
     * @param connectionId data source container id
     * @param database     default catalog/schema after it ran, as one text for the list, or null
     * @param query        the statement; a bound one with its {@code :name} markers
     * @param durationMs   execution time
     * @param rows         rows fetched or affected, -1 when unknown
     * @param error        error message of a failed statement
     * @param parameters   the values bound to the statement's {@code :name} markers, or null if it was not bound
     * @param catalog      default catalog when it started, or null (also in entries of versions that did not record it)
     * @param schema       default schema when it started, or null (as {@code catalog})
     * @param id           names the entry in a later outcome line; null when only the statement was recorded
     *                     ({@link #isRecordingOutside}) and in entries of versions that did not record it, as the next ones
     * @param source       what ran it
     * @param login        the user name of the connection
     * @param osUser       the user of this computer
     * @param computer     the name of this computer
     * @param transaction  how its transaction ended, or null when that is not known (yet)
     */
    record Entry(
        long time,
        @Nullable String connectionId,
        @Nullable String connectionName,
        @Nullable String database,
        @NotNull String query,
        long durationMs,
        long rows,
        @NotNull Status status,
        @Nullable String error,
        @Nullable List<Parameter> parameters,
        @Nullable String catalog,
        @Nullable String schema,
        @Nullable String id,
        @Nullable Source source,
        @Nullable String login,
        @Nullable String osUser,
        @Nullable String computer,
        @Nullable Transaction transaction
    ) {
        /**
         * How the transaction ended, or null for an entry that was recorded without it.
         */
        @Nullable
        Transaction getOutcome() {
            return id == null && source == null ? null : transaction == null ? Transaction.NOT_KNOWN : transaction;
        }

        @NotNull
        Entry with(@Nullable Transaction transaction) {
            return new Entry(time, connectionId, connectionName, database, query, durationMs, rows, status, error, parameters, catalog, schema,
                id, source, login, osUser, computer, transaction);
        }

        /**
         * Where a window opened from the entry runs, or null when nothing was recorded.
         */
        @Nullable
        SqlEditorPanel.RecordedPlace getPlace() {
            if (catalog != null || schema != null) {
                return new SqlEditorPanel.RecordedPlace(new SqlEditorPanel.DefaultObjectNames(catalog, schema), null);
            }
            return CommonUtils.isEmpty(database) ? null : new SqlEditorPanel.RecordedPlace(null, database);
        }
    }

    /**
     * A value bound to a statement.
     *
     * @param value the value as typed, empty for NULL
     * @param type  the type it was bound with ({@link QueryLibraryParameter.Type#getId})
     */
    record Parameter(@NotNull String name, @Nullable String value, @Nullable String type) {

        /**
         * The values as SQL comment lines ({@code -- :name = value}, NULL for an empty value), one per parameter, shown
         * below the statement by the history preview and the SQL terminal.
         */
        @NotNull
        static String toCommentLines(@NotNull List<Parameter> parameters) {
            StringBuilder text = new StringBuilder();
            for (Parameter parameter : parameters) {
                if (!text.isEmpty()) {
                    text.append('\n');
                }
                text.append("-- :").append(parameter.name()).append(" = ") //$NON-NLS-1$ //$NON-NLS-2$
                    .append(CommonUtils.isEmpty(parameter.value()) ? "NULL" //$NON-NLS-1$
                        : parameter.value().replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ')); //$NON-NLS-1$ //$NON-NLS-2$
            }
            return text.toString();
        }
    }

    /**
     * Added after the entries when their transaction ended.
     */
    private record Outcome(@Nullable List<String> outcomeOf, @Nullable Transaction transaction) {
    }

    private static final String OUTCOME_PREFIX = "{\"outcomeOf\":"; //$NON-NLS-1$

    private static final Gson GSON = new Gson();
    private static final Object lock = new Object();
    // Oldest first; null until the file was read
    @Nullable
    private static List<Entry> entries;
    // The file has entries that could not be read: only Clear may replace it in this run
    private static boolean unreadable;
    // The file, kept open between entries: opening it took most of the time of an entry, and a script adds thousands. No buffer:
    // the Agent reads the file itself, and a crash must not lose entries
    @Nullable
    private static OutputStream writer;
    private static long writerOpened;
    // An entry after this time opens the file again: another program may have deleted or moved it
    private static final long REOPEN_NANOS = 1_000_000_000L;
    // The length of the file up to the last whole line, while writer is open
    private static long writtenLength;
    // The file ends with a whole line: this run wrote the last one. Before that, and after a failed write, a crash or a full disk
    // may have left a line without its end. Not looked at again when the file is only opened again
    private static boolean lineEndKnown;
    // The number of entries at which the next ones are dropped
    private static int trimAt = MAX_ENTRIES * 11 / 10;
    private static long characters;
    private static final String ID_PREFIX = Long.toString(System.currentTimeMillis(), Character.MAX_RADIX) + "-"; //$NON-NLS-1$
    private static final AtomicLong lastId = new AtomicLong();
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static volatile boolean defaultsSet;

    private QueryHistory() {
    }

    /**
     * An id no other entry has.
     */
    @NotNull
    static String newId() {
        return ID_PREFIX + Long.toString(lastId.incrementAndGet(), Character.MAX_RADIX);
    }

    /**
     * Records a statement (nothing when the retention is 0 days).
     */
    static void add(@NotNull Entry entry) {
        if (getRetentionDays() <= 0) {
            return;
        }
        change(() -> {
            List<Entry> list = load();
            list.add(entry);
            append(GSON.toJson(entry));
            characters += entry.query().length();
            if (list.size() > trimAt || characters > MAX_CHARACTERS) {
                trim(list);
                rewrite(list);
            }
        });
    }

    /**
     * Records how the transaction of entries ended. Entries that are gone meanwhile are left out.
     */
    static void setTransaction(@NotNull List<String> ids, @NotNull Transaction transaction) {
        if (ids.isEmpty() || getRetentionDays() <= 0) {
            return;
        }
        change(() -> {
            List<Entry> list = load();
            Set<String> wanted = new HashSet<>(ids);
            // Most of them are the last ones
            for (int i = list.size() - 1; i >= 0 && !wanted.isEmpty(); i--) {
                Entry entry = list.get(i);
                if (entry.id() != null && wanted.remove(entry.id())) {
                    list.set(i, entry.with(transaction));
                }
            }
            for (int from = 0; from < ids.size(); from += MAX_OUTCOME_IDS) {
                append(GSON.toJson(new Outcome(ids.subList(from, Math.min(ids.size(), from + MAX_OUTCOME_IDS)), transaction)));
            }
        });
    }

    /**
     * All entries, newest first. Reads the file the first time: not for the UI thread.
     */
    @NotNull
    static List<Entry> getEntries() {
        synchronized (lock) {
            List<Entry> result = new ArrayList<>(load());
            return result.reversed();
        }
    }

    /**
     * Removes every entry (Query History window: Clear).
     */
    static void clear() {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_AGENT_CLEARED, System.currentTimeMillis());
        PrefUtils.savePreferenceStore(preferences);
        change(() -> {
            List<Entry> list = load();
            list.clear();
            characters = 0;
            unreadable = false;
            rewrite(list);
        });
    }

    /**
     * The end of the agent calls that Clear History took from the list (epoch milliseconds), 0 when it was never used.
     */
    static long getAgentClearedUntil() {
        return getPreferences().getLong(PREF_AGENT_CLEARED);
    }

    /**
     * Changes the entries and their file, never on the UI thread.
     */
    private static void change(@NotNull Runnable change) {
        Runnable locked = () -> {
            synchronized (lock) {
                change.run();
            }
            listeners.forEach(Runnable::run);
        };
        if (!SwingUtilities.isEventDispatchThread()) {
            locked.run();
            return;
        }
        new AbstractJob("Write query history") { //$NON-NLS-1$
            {
                setSystem(true);
                setUser(false);
                setRule(WRITE_RULE);
            }

            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                locked.run();
                return org.eclipse.core.runtime.Status.OK_STATUS;
            }
        }.schedule();
    }

    // Changes made on the UI thread run one after another
    private static final ISchedulingRule WRITE_RULE = new ISchedulingRule() {
        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    };

    /**
     * Called (in any thread) after the history changed.
     */
    static void addListener(@NotNull Runnable listener) {
        listeners.add(listener);
    }

    static void removeListener(@NotNull Runnable listener) {
        listeners.remove(listener);
    }

    static int getRetentionDays() {
        return Math.max(0, getPreferences().getInt(PREF_RETENTION_DAYS));
    }

    static void setRetentionDays(int days) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_RETENTION_DAYS, Math.clamp(days, 0, MAX_RETENTION_DAYS));
        PrefUtils.savePreferenceStore(preferences);
        change(() -> {
            if (entries != null && prune(entries)) {
                rewrite(entries);
            }
        });
    }

    /**
     * Whether changes made outside query windows are recorded, and with every statement who ran it and how its transaction
     * ended ({@link QueryHistoryRecorder}).
     */
    static boolean isRecordingOutside() {
        return getPreferences().getBoolean(PREF_RECORD_OUTSIDE);
    }

    static void setRecordingOutside(boolean record) {
        DBPPreferenceStore preferences = getPreferences();
        preferences.setValue(PREF_RECORD_OUTSIDE, record);
        PrefUtils.savePreferenceStore(preferences);
    }

    @NotNull
    private static List<Entry> load() {
        if (entries != null) {
            return entries;
        }
        List<Entry> list = new ArrayList<>();
        Path file = getFile();
        boolean dirty = false;
        if (Files.exists(file)) {
            // Entries whose outcome may follow
            Map<String, Integer> open = new HashMap<>();
            // Every entry has the same few names
            Map<String, String> names = new HashMap<>();
            // Not Files.newBufferedReader: it ends at the first damaged byte, and the entries after it would be lost
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                    if (line.isBlank()) {
                        continue;
                    }
                    try {
                        if (line.startsWith(OUTCOME_PREFIX)) {
                            Outcome outcome = GSON.fromJson(line, Outcome.class);
                            if (outcome.outcomeOf() != null && outcome.transaction() != null) {
                                for (String id : outcome.outcomeOf()) {
                                    Integer index = open.remove(id);
                                    if (index != null) {
                                        list.set(index, list.get(index).with(outcome.transaction()));
                                    }
                                }
                                continue;
                            }
                        }
                        Entry entry = GSON.fromJson(line, Entry.class);
                        if (entry != null && entry.query() != null && entry.status() != null) {
                            if (entry.id() != null && entry.transaction() == null) {
                                open.put(entry.id(), list.size());
                            }
                            list.add(share(entry, names));
                            continue;
                        }
                    } catch (JsonParseException e) {
                        // A line cut short by a crash; dropped below
                    }
                    dirty = true;
                }
            } catch (IOException e) {
                log.warn("Can't read the query history", e);
                unreadable = true;
            }
        }
        dirty |= prune(list);
        dirty |= trim(list);
        if (dirty) {
            rewrite(list);
        }
        entries = list;
        return list;
    }

    @NotNull
    private static Entry share(@NotNull Entry entry, @NotNull Map<String, String> names) {
        return new Entry(entry.time(), share(entry.connectionId(), names), share(entry.connectionName(), names), share(entry.database(), names),
            entry.query(), entry.durationMs(), entry.rows(), entry.status(), entry.error(), entry.parameters(),
            share(entry.catalog(), names), share(entry.schema(), names), entry.id(), entry.source(),
            share(entry.login(), names), share(entry.osUser(), names), share(entry.computer(), names), entry.transaction());
    }

    @Nullable
    private static String share(@Nullable String name, @NotNull Map<String, String> names) {
        return name == null ? null : names.computeIfAbsent(name, n -> n);
    }

    /**
     * Drops the oldest statements that only read down to {@value #MAX_ENTRIES} entries, and the oldest entries over
     * {@value #MAX_CHANGES} or, by a tenth more, over {@value #MAX_CHARACTERS} characters.
     *
     * @return true if something was dropped
     */
    private static boolean trim(@NotNull List<Entry> list) {
        int size = list.size();
        int[] over = {size - MAX_ENTRIES};
        // From the oldest on; a statement is judged only while entries are over
        list.removeIf(entry -> over[0] > 0 && QueryHistoryReads.isRead(entry.query()) && over[0]-- > 0);
        if (list.size() > MAX_CHANGES) {
            list.subList(0, list.size() - MAX_CHANGES).clear();
        }
        characters = list.stream().mapToLong(entry -> entry.query().length()).sum();
        if (characters > MAX_CHARACTERS) {
            int from = 0;
            for (; characters > MAX_CHARACTERS * 9 / 10; from++) {
                characters -= list.get(from).query().length();
            }
            list.subList(0, from).clear();
        }
        // Now and then rather than on every statement
        trimAt = Math.max(list.size(), MAX_ENTRIES) * 11 / 10;
        return list.size() < size;
    }

    /**
     * Drops the entries older than the retention period.
     *
     * @return true if something was dropped
     */
    private static boolean prune(@NotNull List<Entry> list) {
        int days = getRetentionDays();
        long oldest = System.currentTimeMillis() - Duration.ofDays(days).toMillis();
        return list.removeIf(entry -> days <= 0 || entry.time() < oldest);
    }

    private static void append(@NotNull String line) {
        Path file = getFile();
        try {
            if (writer != null && System.nanoTime() - writerOpened > REOPEN_NANOS) {
                closeWriter();
            }
            if (writer == null) {
                Files.createDirectories(file.getParent());
                // Before it is open: an old length must not cut the file after an error
                writtenLength = Files.exists(file) ? Files.size(file) : 0;
                writer = Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                writerOpened = System.nanoTime();
            }
            String start = lineEndKnown || !endsInsideLine(file) ? "" : "\n"; //$NON-NLS-1$ //$NON-NLS-2$
            lineEndKnown = false;
            byte[] bytes = (start + line + "\n").getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
            writer.write(bytes);
            lineEndKnown = true;
            writtenLength += bytes.length;
        } catch (IOException e) {
            log.warn("Can't write the query history", e);
            // The next entry tries again
            boolean opened = writer != null;
            closeWriter();
            if (opened) {
                removePartOfLine(file);
            }
        }
    }

    /**
     * If this can't be read, yes: an empty line does no harm, two entries on one line are both lost.
     */
    private static boolean endsInsideLine(@NotNull Path file) {
        try (RandomAccessFile access = new RandomAccessFile(file.toFile(), "r")) { //$NON-NLS-1$
            if (access.length() == 0) {
                return false;
            }
            access.seek(access.length() - 1);
            return access.read() != '\n';
        } catch (IOException e) {
            return true;
        }
    }

    /**
     * A full disk may take a part of a line. A file cut inside a character can't be read at all, and the next entry would be
     * on the same line.
     */
    private static void removePartOfLine(@NotNull Path file) {
        try (RandomAccessFile access = new RandomAccessFile(file.toFile(), "rw")) { //$NON-NLS-1$
            if (access.length() > writtenLength) {
                access.setLength(writtenLength);
            }
        } catch (IOException e) {
            log.warn("Can't remove a part of a line from the query history", e);
        }
    }

    private static void closeWriter() {
        if (writer != null) {
            IOUtils.close(writer);
            writer = null;
        }
    }

    /**
     * Closes the file at the end of the application. An entry that comes later opens it again.
     */
    static void close() {
        synchronized (lock) {
            closeWriter();
        }
    }

    private static void rewrite(@NotNull List<Entry> list) {
        if (unreadable) {
            // The rest of the file would be lost
            return;
        }
        // Windows doesn't replace a file that is open
        closeWriter();
        Path file = getFile();
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(FILE_NAME + ".tmp"); //$NON-NLS-1$
            try (BufferedWriter writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                for (Entry entry : list) {
                    writer.write(GSON.toJson(entry));
                    writer.write('\n');
                }
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warn("Can't write the query history", e);
        }
    }

    @NotNull
    private static Path getFile() {
        return GeneralUtils.getMetadataFolder().resolve(FILE_NAME);
    }

    @NotNull
    private static DBPPreferenceStore getPreferences() {
        DBPPreferenceStore preferences = ChromiteSwingActivator.getInstance().getPreferences();
        if (!defaultsSet) {
            preferences.setDefault(PREF_RETENTION_DAYS, DEFAULT_RETENTION_DAYS);
            defaultsSet = true;
        }
        return preferences;
    }
}
