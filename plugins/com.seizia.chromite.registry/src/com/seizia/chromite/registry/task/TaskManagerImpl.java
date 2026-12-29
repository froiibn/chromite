/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.registry.task;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonWriter;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.impl.app.BaseProjectImpl;
import com.seizia.chromite.model.rm.RMConstants;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.task.*;
import com.seizia.chromite.registry.SaveErrorNotice;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.registry.timezone.TimezoneRegistry;
import com.seizia.chromite.runtime.DBServiceConnections;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * TaskManagerImpl
 *
 * 변경 이력(Chromite):
 * - 2026-11-12 작업의 앱 안 예약을 tasks.json의 {@code schedule}에 읽고 씀(없으면 쓰지 않음) (앱 변경 #104, docs/chromite/task-scheduling.md "저장")
 * - 2026-12-26 같은 작업의 실행이 있으면 새 실행을 거절함. 확인과 등록이 한 잠금 안이라 손 실행과 예약 실행이 동시에 시작해도 하나만 돎(결함 725)
 * - 2026-12-29 작업을 저장하지 못하면 화면에 보임 (작업 1221, docs/chromite/settings-files.md)
 * - 2026-12-29 작업 파일을 읽지 못했으면 저장하지 않고, 읽지 못한 작업 하나는 파일에 있던 그대로 다시 씀. 손상된 파일이 시작을 막던 것도 고침
 *   (작업 1245, docs/chromite/settings-files.md)
 * - 2026-12-29 읽지 못한 작업의 이름({@link #getUnreadTaskNames}): 시작할 때 알린다 (작업 1262, docs/chromite/settings-files.md)
 * - 2026-12-29 효과가 없던 시간 제한과, 그것을 살피려고 첫 실행부터 1초마다 깨던 작업을 없앰 (작업 1274,
 *   docs/chromite/swing-database-tasks.md "없앤 시간 제한")
 * - 2026-12-29 저장하기 전에 파일을 다시 읽어 실행 중에 밖에서 바뀐 작업을 이어받음. 읽기와 합치기를 한 길({@link #takeOver})로 둔다: 시작할 때는
 *   모든 작업이 밖에서 더해진 것이다. 같은 작업이 양쪽에서 바뀌었으면 저장을 거절하고 밖의 것을 쓴다: 예약이 묻지 않고 도는 설정이라 섞거나
 *   덮어쓸 수 없다 (작업 1286, docs/chromite/settings-files.md "실행 중에 밖에서 바뀌었을 때")
 */
public class TaskManagerImpl implements DBTTaskManager {

    private static final Log log = Log.getLog(TaskManagerImpl.class);

    private static final Gson CONFIG_GSON = new GsonBuilder()
        .setStrictness(Strictness.LENIENT)
        .serializeNulls()
        .setPrettyPrinting()
        .create();

    final SimpleDateFormat systemDateFormat;

    private final Set<TaskRunJob> runningTasks = Collections.synchronizedSet(new HashSet<>());
    private final BaseProjectImpl projectMetadata;
    // Read without a lock, and changed by any thread that saves
    private final List<TaskImpl> tasks = new CopyOnWriteArrayList<>();
    private final List<TaskFolderImpl> tasksFolders = new CopyOnWriteArrayList<>();
    private final Path statisticsFolder;
    private final SaveErrorNotice saveError = new SaveErrorNotice();
    // Saving would write a file without the tasks that were not read
    private Throwable readError;
    // The tasks of the file as last read or written, by ID: tells what changed here from what changed outside
    private final Map<String, SavedTask> savedTasks = new LinkedHashMap<>();
    private final Set<String> savedFolders = new HashSet<>();
    // The tasks that changed outside while they run, by ID, as they are in the file (null: deleted). Taken over after the run
    private final Map<String, JsonElement> changedWhileRunning = new HashMap<>();
    private final List<String> unreadTaskNames = new ArrayList<>();

    /**
     * @param json the task as it is in the file. An unchanged task is written so: nothing in it needs to be understood
     * @param own  the same task as the memory writes it, or null for a task that can't be read
     */
    private record SavedTask(@NotNull JsonElement json, @Nullable JsonObject own) {
    }

    public TaskManagerImpl(BaseProjectImpl projectMetadata, Path statisticsFolder) {
        this.projectMetadata = projectMetadata;
        this.statisticsFolder = statisticsFolder;
        this.systemDateFormat = new SimpleDateFormat(GeneralUtils.DEFAULT_TIMESTAMP_PATTERN, Locale.ENGLISH);
        systemDateFormat.setTimeZone(TimeZone.getTimeZone(TimezoneRegistry.getUserDefaultTimezone()));
        loadConfiguration();
    }

    /**
     * Whether the whole file could not be read; there are no tasks then.
     */
    public boolean isUnread() {
        return readError != null;
    }

    /**
     * The tasks that the user misses: damaged ones, and those of an unknown type (of an extension that is not installed)
     * only if they have a schedule.
     */
    @NotNull
    public List<String> getUnreadTaskNames() {
        return unreadTaskNames;
    }

    @NotNull
    @Override
    public DBTTaskRegistry getRegistry() {
        return TaskRegistry.getInstance();
    }

    @NotNull
    @Override
    public DBPProject getProject() {
        return projectMetadata;
    }

    @NotNull
    @Override
    public DBTTask[] getAllTasks() {
        return tasks.toArray(new DBTTask[0]);
    }

    @Nullable
    @Override
    public DBTTask getTaskById(@NotNull String id) {
        for (DBTTask task : tasks) {
            if (id.equals(task.getId())) {
                return task;
            }
        }
        return null;
    }

    @Nullable
    @Override
    public DBTTask getTaskByName(@NotNull String name) {
        for (DBTTask task : tasks) {
            if (name.equalsIgnoreCase(task.getName())) {
                return task;
            }
        }
        return null;
    }

    @NotNull
    @Override
    public DBTTaskType[] getExistingTaskTypes() {
        Set<DBTTaskType> result = new LinkedHashSet<>();
        for (DBTTask tc : tasks) {
            result.add(tc.getType());
        }
        return result.toArray(new DBTTaskType[0]);
    }

    @NotNull
    @Override
    public DBTTask[] getAllTaskByType(DBTTaskType task) {
        List<DBTTask> result = new ArrayList<>();
        for (DBTTask tc : tasks) {
            if (tc.getType() == task) {
                result.add(tc);
            }
        }
        return result.toArray(new DBTTask[0]);
    }

    public DBTTaskFolder[] getTasksFolders() {
        return tasksFolders.toArray(new DBTTaskFolder[0]);
    }

    @NotNull
    @Override
    public DBTTask createTask(
        @NotNull DBTTaskType taskDescriptor,
        @NotNull String label,
        @Nullable String description,
        @Nullable String taskFolderName,
        @NotNull Map<String, Object> properties) throws DBException {
        if (getTaskByName(label) != null) {
            throw new DBException("Task with name '" + label + "' already exists");
        }
        Date createTime = new Date();
        String id = UUID.randomUUID().toString();
        TaskFolderImpl taskFolder = searchTaskFolderByName(taskFolderName);
        TaskImpl task = createTask(
            taskDescriptor,
            id,
            label,
            description,
            createTime,
            createTime,
            taskFolder,
            properties
        );

        return task;
    }

    @NotNull
    @Override
    public DBTTask createTemporaryTask(@NotNull DBTTaskType type, @NotNull String label) {
        return new TaskImpl(getProject(), type, TaskConstants.TEMPORARY_ID, label, label, new Date(), null, null);
    }

    @NotNull
    @Override
    public DBTTaskFolder createTaskFolder(@NotNull DBPProject project,
                                          @NotNull String folderName,
                                          @Nullable DBTTaskFolder parentFolder,
                                          @Nullable DBTTask[] folderTasks) throws DBException {
        if (!CommonUtils.isEmpty(tasksFolders)
            && tasksFolders.stream().anyMatch(taskFolder -> taskFolder.getName().equals(folderName))) {
            throw new DBException("Task folder with name '" + folderName + "' already exists");
        }
        TaskFolderImpl taskFolder = new TaskFolderImpl(folderName, parentFolder, project, folderTasks != null ?
            new ArrayList<>(Arrays.asList(folderTasks))
            : new ArrayList<>());
        synchronized (tasksFolders) {
            tasksFolders.add(taskFolder);
        }
        if (parentFolder != null) {
            parentFolder.addFolderToFoldersList(taskFolder);
        }

        TaskRegistry.getInstance().notifyTaskFoldersListeners(new DBTTaskFolderEvent(taskFolder, DBTTaskFolderEvent.Action.TASK_FOLDER_ADD));
        return taskFolder;
    }

    @Override
    public void updateTaskConfiguration(@NotNull DBTTask task) throws DBException {
        if (task.isTemporary()) {
            return;
        }
        DBTTask prevTask = getTaskByName(task.getName());
        if (prevTask != null && prevTask != task) {
            throw new DBException("Task with name '" + task.getName() + "' already exists");
        }

        boolean newTask = false;
        synchronized (tasks) {
            // A task deleted outside and back again is another object than the one an open dialog has
            tasks.removeIf(other -> other != task && other.getId().equals(task.getId()));
            if (!tasks.contains(task)) {
                tasks.add((TaskImpl) task);
                newTask = true;
            }
        }

        TaskRegistry.getInstance().notifyTaskListeners(
            new DBTTaskEvent(
                task,
                newTask ? DBTTaskEvent.Action.TASK_ADD : DBTTaskEvent.Action.TASK_UPDATE));

        if (task.getTaskFolder() != null) {
            TaskRegistry.getInstance().notifyTaskFoldersListeners(new DBTTaskFolderEvent(task.getTaskFolder(), DBTTaskFolderEvent.Action.TASK_FOLDER_UPDATE));
        }

        saveConfiguration(task);
    }

    @Override
    public void deleteTaskConfiguration(@NotNull DBTTask task) throws DBException {
        DBTScheduler scheduler = TaskRegistry.getInstance().getActiveSchedulerInstance();
        if (scheduler != null) {
            DBTTaskScheduleInfo info = scheduler.getScheduledTaskInfo(task);
            if (info != null) {
                scheduler.removeTaskSchedule(task, info);
            }
        }
        synchronized (tasks) {
            tasks.remove(task);
        }
        saveConfiguration(task);

        TaskRegistry.getInstance().notifyTaskListeners(new DBTTaskEvent(task, DBTTaskEvent.Action.TASK_REMOVE));
    }

    @Override
    public void removeTaskFolder(@NotNull DBTTaskFolder taskFolder) throws DBException {
        if (!tasksFolders.contains(taskFolder)) {
            throw new DBException("Task folder with name '" + taskFolder.getName() + "' is missing");
        }

        DBTTaskFolder parentFolder = taskFolder.getParentFolder();
        if (parentFolder != null) {
            // Remove folder from parent
            parentFolder.removeFolderFromFoldersList(taskFolder);
        }

        // Remove empty task folder or make task folder empty and then remove it
        // Move all task to the parent folder if it exists
        List<DBTTask> folderTasks = taskFolder.getTasks();
        if (!CommonUtils.isEmpty(folderTasks)) {
            for (DBTTask task : folderTasks) {
                if (task instanceof TaskImpl) {
                    ((TaskImpl) task).setTaskFolder(parentFolder);
                }
            }
        }

        synchronized (tasksFolders) {
            tasksFolders.remove(taskFolder);
        }
        saveConfiguration();

        TaskRegistry.getInstance().notifyTaskFoldersListeners(new DBTTaskFolderEvent(taskFolder, DBTTaskFolderEvent.Action.TASK_FOLDER_REMOVE));
    }

    @Override
    public boolean hasRunningTasks() {
        return !runningTasks.isEmpty();
    }

    @Override
    public boolean isTaskRunning(@NotNull DBTTask task) {
        // Temporary tasks share one ID and are never the same task
        if (task.isTemporary()) {
            return false;
        }
        synchronized (runningTasks) {
            return runningTasks.stream().anyMatch(job -> job.getTask().getId().equals(task.getId()));
        }
    }

    private void addRunningTask(@NotNull TaskRunJob job) throws DBTTaskRunningException {
        synchronized (runningTasks) {
            if (isTaskRunning(job.getTask())) {
                throw new DBTTaskRunningException(job.getTask());
            }
            runningTasks.add(job);
        }
    }

    @Override
    public void cancelRunningTasks() {
        final TaskRunJob[] tasks = runningTasks.toArray(TaskRunJob[]::new);
        for (TaskRunJob task : tasks) {
            task.cancelExecution();
        }
    }

    @NotNull
    @Override
    public Path getStatisticsFolder() {
        return statisticsFolder;
    }

    @NotNull
    @Override
    public Path getStatisticsFolder(@NotNull DBTTask task) {
        return statisticsFolder.resolve(task.getId());
    }

    @NotNull
    @Override
    public DBTTaskRunStatus runTask(@NotNull DBRProgressMonitor monitor, @NotNull DBTTask task, @NotNull DBTTaskExecutionListener listener) throws DBException {
        final TaskRunJob job = createJob((TaskImpl) task, listener);
        log.debug("Submitting " + job.getExecutionDescription() + " for direct execution");
        addRunningTask(job);
        final IStatus result;
        try {
            result = job.runDirectly(monitor);
        } finally {
            runEnded(job);
        }
        final Throwable error = result.getException();
        if (error != null) {
            if (error instanceof DBException e) {
                throw e;
            } else {
                throw new DBException("Error executing task", error);
            }
        }
        return job.getTaskRunStatus();
    }

    @NotNull
    @Override
    public TaskRunJob scheduleTask(@NotNull DBTTask task, @NotNull DBTTaskExecutionListener listener) throws DBException {
        final TaskRunJob runJob = createJob((TaskImpl) task, listener);
        log.debug("Submitting " + runJob.getExecutionDescription() + " for background execution");
        // Include queued jobs in cancellation and completion checks, not just jobs that have started.
        synchronized (runningTasks) {
            addRunningTask(runJob);
            try {
                runJob.schedule();
            } catch (RuntimeException e) {
                runningTasks.remove(runJob);
                throw e;
            }
        }
        return runJob;
    }
 
    @NotNull
    private TaskRunJob createJob(@NotNull TaskImpl task, @NotNull DBTTaskExecutionListener listener) {
        TaskRunJob runJob = new TaskRunJob(task, Locale.getDefault(), listener);
        runJob.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                runEnded((TaskRunJob) event.getJob());
            }
        });
        return runJob;
    }

    /**
     * A task that was changed outside during the run gets those changes now, before its next run.
     */
    private void runEnded(@NotNull TaskRunJob job) {
        runningTasks.remove(job);
        List<DBTTaskEvent> events = new ArrayList<>();
        Map<String, String> refused = new LinkedHashMap<>();
        synchronized (tasks) {
            if (!changedWhileRunning.containsKey(job.getTask().getId())) {
                return;
            }
            try {
                String configFile = loadConfigFile();
                if (!CommonUtils.isEmptyTrimmed(configFile)) {
                    takeOver(configFile, events, refused);
                }
            } catch (DBException | RuntimeException e) {
                log.warn("Can't read the changes of a task that ran. They are read at the next save", e);
            }
        }
        events.forEach(TaskRegistry.getInstance()::notifyTaskListeners);
        showRefused(refused.values());
    }

    private void loadConfiguration() {
        if (!getProject().hasRealmPermission(RMConstants.PERMISSION_PROJECT_DATASOURCES_VIEW)) {
            log.warn("The user has no permission to see tasks for this project: " + getProject().getDisplayName());
            return;
        }
        try {
            String configFile = loadConfigFile();
            if (!CommonUtils.isEmptyTrimmed(configFile)) {
                takeOver(configFile, new ArrayList<>(), new LinkedHashMap<>());
            }
        } catch (DBException | RuntimeException e) {
            log.error("Error loading task configuration file.", e);
            readError = e instanceof DBException
                ? e : new DBException("Error parsing task configuration file '" + TaskConstants.CONFIG_FILE + "'", e);
        }
    }

    /**
     * Takes over, task by task, what changed in the file since it was last read or written here. The changes made here
     * stay in the memory for the save, except for the refused ones. The caller fires the events without the lock.
     *
     * @param refused receives the tasks changed both here and outside (ID and name), which have the outside version now
     * @throws RuntimeException if the file is damaged; nothing is taken over then
     */
    private void takeOver(@NotNull String configFile, @NotNull List<DBTTaskEvent> events, @NotNull Map<String, String> refused) {
        JsonObject file = CONFIG_GSON.fromJson(configFile, JsonObject.class);
        Map<String, Object> values = JSONUtils.parseMap(CONFIG_GSON, new StringReader(configFile));
        readFolders(values);

        Set<String> ids = new LinkedHashSet<>(file.keySet());
        ids.addAll(savedTasks.keySet());
        ids.removeIf(id -> id.startsWith(TaskConstants.TASKS_FOLDERS_TAG));
        for (String id : ids) {
            JsonElement json = file.get(id);
            SavedTask saved = savedTasks.get(id);
            // What is in the memory is not saved then: it is of the run, or refused before
            boolean ranMeanwhile = changedWhileRunning.containsKey(id);
            if (Objects.equals(json, saved == null ? null : saved.json)) {
                changedWhileRunning.remove(id);
                continue;
            }
            TaskImpl task = (TaskImpl) getTaskById(id);
            JsonObject own = task == null ? null : toJson(task);
            if (!Objects.equals(own, saved == null ? null : saved.own)) {
                if (json == null && !ranMeanwhile) {
                    // Deleted outside and changed here: written again, nothing of the outside is lost
                    continue;
                }
                if (json != null && json.equals(own)) {
                    savedTasks.put(id, new SavedTask(json, own));
                    changedWhileRunning.remove(id);
                    continue;
                }
                if (!ranMeanwhile || task == null) {
                    refused.put(id, getTaskName(id, task, values.get(id)));
                }
            }
            // A run that starts now waits for the lock and reads the new settings
            synchronized (runningTasks) {
                if (task != null && isTaskRunning(task)) {
                    changedWhileRunning.put(id, json);
                } else {
                    changedWhileRunning.remove(id);
                    takeOverTask(id, json, values.get(id), task, events);
                }
            }
        }
    }

    private void takeOverTask(
        @NotNull String id,
        @Nullable JsonElement json,
        @Nullable Object value,
        @Nullable TaskImpl task,
        @NotNull List<DBTTaskEvent> events
    ) {
        TaskImpl read = json == null ? null : readTask(id, value);
        if (task != null && task.getTaskFolder() != null) {
            task.getTaskFolder().removeTaskFromFolder(task);
        }
        TaskImpl current = task;
        if (read == null) {
            if (task != null) {
                tasks.remove(task);
                events.add(new DBTTaskEvent(task, DBTTaskEvent.Action.TASK_REMOVE));
            }
        } else if (task == null) {
            current = read;
            tasks.add(read);
            events.add(new DBTTaskEvent(read, DBTTaskEvent.Action.TASK_ADD));
        } else {
            // The same object: the windows and the scheduler have it
            task.takeOver(read);
            events.add(new DBTTaskEvent(task, DBTTaskEvent.Action.TASK_UPDATE));
        }
        if (read != null && current.getTaskFolder() != null) {
            current.getTaskFolder().addTaskToFolder(current);
        }
        if (json == null) {
            savedTasks.remove(id);
        } else {
            savedTasks.put(id, new SavedTask(json, read == null ? null : toJson(current)));
        }
    }

    /**
     * Adds the folders of the file that are not here, except those deleted here.
     */
    private void readFolders(@NotNull Map<String, Object> jsonMap) {
        Set<String> fileFolders = new HashSet<>();
        for (Map.Entry<String, Map<String, Object>> folderMap : JSONUtils.getNestedObjects(jsonMap, TaskConstants.TASKS_FOLDERS_TAG)) {
            String folderName = folderMap.getKey();
            if (CommonUtils.isNotEmpty(folderName)) {
                fileFolders.add(folderName);
                if (savedFolders.contains(folderName) || DBUtils.findObject(tasksFolders, folderName) != null) {
                    continue;
                }
                Object property = JSONUtils.getObjectProperty(folderMap.getValue(), TaskConstants.TAG_PARENT);
                TaskFolderImpl parentFolder = null;
                if (property != null) {
                    Optional<TaskFolderImpl> first = tasksFolders.stream()
                        .filter(e -> e.getName().equals(property.toString()))
                        .findFirst();
                    if (first.isPresent()) {
                        parentFolder = first.get();
                    }
                }
                try {
                    createTaskFolder(projectMetadata, folderName, parentFolder, new DBTTask[0]);
                } catch (DBException ex) {
                    log.error("Error creating tasks folder.", ex);
                }
            }
        }
        savedFolders.clear();
        savedFolders.addAll(fileFolders);
    }

    /**
     * @return null for a task of an unknown type and for a damaged one; it stays in the file as it is
     */
    @Nullable
    private TaskImpl readTask(@NotNull String id, @Nullable Object value) {
        try {
            Map<String, Object> taskJSON = (Map<String, Object>) value;
            String task = JSONUtils.getString(taskJSON, TaskConstants.TAG_TASK);
            String label = CommonUtils.toString(JSONUtils.getString(taskJSON, TaskConstants.TAG_LABEL), id);
            String description = JSONUtils.getString(taskJSON, TaskConstants.TAG_DESCRIPTION);
            String taskFolderName = JSONUtils.getString(taskJSON, TaskConstants.TAG_TASK_FOLDER);
            Date createTime = systemDateFormat.parse(JSONUtils.getString(taskJSON, TaskConstants.TAG_CREATE_TIME));
            Date updateTime = systemDateFormat.parse(JSONUtils.getString(taskJSON, TaskConstants.TAG_UPDATE_TIME));
            Map<String, Object> state = JSONUtils.getObject(taskJSON, TaskConstants.TAG_STATE);

            DBTTaskType taskDescriptor = getRegistry().getTaskType(task);
            if (taskDescriptor == null) {
                log.error("Can't find task descriptor " + task);
                if (taskJSON.containsKey(TaskConstants.TAG_SCHEDULE)) {
                    unreadTaskNames.add(label);
                }
                return null;
            }

            TaskImpl taskConfig = createTask(
                taskDescriptor,
                id,
                label,
                description,
                createTime,
                updateTime,
                searchTaskFolderByName(taskFolderName),
                state
            );
            taskConfig.setSchedule(JSONUtils.deserializeStringMap(taskJSON, TaskConstants.TAG_SCHEDULE));
            return taskConfig;
        } catch (Exception e) {
            log.warn("Error parsing task configuration", e);
            unreadTaskNames.add(getTaskName(id, null, value));
            return null;
        }
    }

    @NotNull
    private static String getTaskName(@NotNull String id, @Nullable TaskImpl task, @Nullable Object value) {
        if (task != null) {
            return task.getName();
        }
        return value instanceof Map<?, ?> map ? CommonUtils.toString(map.get(TaskConstants.TAG_LABEL), id) : id;
    }

    @NotNull
    protected TaskImpl createTask(
        @NotNull DBTTaskType taskType,
        @NotNull String id,
        @NotNull String label,
        @Nullable String description,
        @NotNull Date createTime,
        @NotNull Date updateTime,
        @Nullable TaskFolderImpl taskFolder,
        @NotNull Map<String, Object> properties
    ) {
        TaskImpl taskConfig = new TaskImpl(
            getProject(),
            taskType,
            id,
            label,
            description,
            createTime,
            updateTime,
            taskFolder
        );
        taskConfig.setProperties(properties);
        return taskConfig;
    }

    protected String loadConfigFile() throws DBException {
        return DBWorkbench.getPlatform()
            .getTaskController()
            .loadTaskConfigurationFile(getProject().getId(), TaskConstants.CONFIG_FILE);
    }

    private TaskFolderImpl searchTaskFolderByName(String taskFolderName) {
        TaskFolderImpl taskFolder = null;
        if (CommonUtils.isNotEmpty(taskFolderName)) {
            taskFolder = DBUtils.findObject(tasksFolders, taskFolderName);
            if (taskFolder == null) {
                taskFolder = new TaskFolderImpl(taskFolderName, null, projectMetadata, new ArrayList<>());
                synchronized (tasksFolders) {
                    tasksFolders.add(taskFolder);
                }
            }
        }
        return taskFolder;
    }

    public void saveConfiguration() {
        showRefused(save().values());
    }

    /**
     * @throws DBException if this task was changed outside as well, so that the change made here is not saved
     */
    private void saveConfiguration(@NotNull DBTTask task) throws DBException {
        Map<String, String> refused = save();
        String name = refused.remove(task.getId());
        synchronized (tasks) {
            if (changedWhileRunning.containsKey(task.getId())) {
                name = task.getName();
            }
        }
        showRefused(refused.values());
        if (name != null) {
            throw new DBException(NLS.bind(RegistryMessages.tasks_changed_outside, name));
        }
    }

    /**
     * For the tasks whose save has no caller to tell: a change that an earlier save could not write.
     */
    private void showRefused(@NotNull Collection<String> names) {
        if (!names.isEmpty()) {
            String message = NLS.bind(RegistryMessages.tasks_changed_outside, String.join(", ", names));
            showNotSaved(message, new DBException(message));
        }
    }

    /**
     * A run without the user and the Agent only leave it in the log.
     */
    private void showNotSaved(@NotNull String message, @NotNull Throwable error) {
        DBServiceConnections service = DBWorkbench.findService(DBServiceConnections.class);
        if (service != null && !service.isUserAction()) {
            log.warn(message, error);
        } else {
            saveError.failed(RegistryMessages.tasks_title, message, error);
        }
    }

    /**
     * @return the tasks (ID and name) that were changed both here and outside: they have the outside version now
     */
    @NotNull
    private Map<String, String> save() {
        Map<String, String> refused = new LinkedHashMap<>();
        if (readError != null) {
            showNotSaved(RegistryMessages.tasks_not_saved_unread, readError);
            return refused;
        }
        List<DBTTaskEvent> events = new ArrayList<>();
        synchronized (tasks) {
            try {
                String configFile = loadConfigFile();
                if (CommonUtils.isEmptyTrimmed(configFile)) {
                    // No deletion of all tasks
                    changedWhileRunning.clear();
                } else {
                    takeOver(configFile, events, refused);
                }
            } catch (DBException | RuntimeException e) {
                // Another program may have the file for a moment. The memory has everything for the next save
                showNotSaved(RegistryMessages.tasks_not_saved, e);
                return refused;
            }
            try {
                writeConfiguration();
                saveError.saved();
            } catch (Exception e) {
                showNotSaved(RegistryMessages.tasks_not_saved, e);
            }
        }
        events.forEach(TaskRegistry.getInstance()::notifyTaskListeners);
        return refused;
    }

    private void writeConfiguration() throws DBException, IOException {
        JsonObject json = new JsonObject();
        if (!CommonUtils.isEmpty(tasksFolders)) {
            json.add(TaskConstants.TASKS_FOLDERS_TAG, foldersToJson());
        }
        Map<String, SavedTask> written = new LinkedHashMap<>();
        for (TaskImpl task : tasks) {
            String id = task.getId();
            SavedTask saved = savedTasks.get(id);
            if (changedWhileRunning.containsKey(id)) {
                JsonElement outside = changedWhileRunning.get(id);
                if (outside != null) {
                    json.add(id, outside);
                }
                written.put(id, saved);
                continue;
            }
            JsonObject own = toJson(task);
            if (saved == null || !own.equals(saved.own)) {
                saved = new SavedTask(own, own);
            }
            json.add(id, saved.json);
            written.put(id, saved);
        }
        savedTasks.forEach((id, saved) -> {
            if (saved.own == null && !written.containsKey(id)) {
                json.add(id, saved.json);
                written.put(id, saved);
            }
        });

        String data = null;
        if (!json.isEmpty()) {
            StringWriter writer = new StringWriter();
            try (JsonWriter jsonWriter = CONFIG_GSON.newJsonWriter(writer)) {
                jsonWriter.setIndent("\t");
                CONFIG_GSON.toJson(json, jsonWriter);
            }
            data = writer.toString();
        }
        DBWorkbench.getPlatform().getTaskController().saveTaskConfigurationFile(
            getProject().getId(), TaskConstants.CONFIG_FILE, data);
        savedTasks.clear();
        savedTasks.putAll(written);
        savedFolders.clear();
        tasksFolders.forEach(folder -> savedFolders.add(folder.getName()));
    }

    @Override
    public void updateConfiguration() {
        saveConfiguration();
    }

    @NotNull
    private JsonObject foldersToJson() {
        JsonObject json = new JsonObject();
        for (TaskFolderImpl taskFolder : tasksFolders) {
            JsonObject folder = new JsonObject();
            if (taskFolder.getParentFolder() != null) {
                folder.addProperty(TaskConstants.TAG_PARENT, taskFolder.getParentFolder().getName());
            }
            json.add(taskFolder.getName(), folder);
        }
        return json;
    }

    /**
     * The task as it is written, read back: numbers and texts compare with those of the file then.
     */
    @NotNull
    private JsonObject toJson(@NotNull TaskImpl task) {
        StringWriter writer = new StringWriter();
        try (JsonWriter jsonWriter = CONFIG_GSON.newJsonWriter(writer)) {
            jsonWriter.beginObject();
            JSONUtils.field(jsonWriter, TaskConstants.TAG_TASK, task.getType().getId());
            JSONUtils.field(jsonWriter, TaskConstants.TAG_LABEL, task.getName());
            JSONUtils.field(jsonWriter, TaskConstants.TAG_DESCRIPTION, task.getDescription());
            DBTTaskFolder taskFolder = task.getTaskFolder();
            if (taskFolder != null) {
                JSONUtils.field(jsonWriter, TaskConstants.TAG_TASK_FOLDER, taskFolder.getName());
            }
            JSONUtils.field(jsonWriter, TaskConstants.TAG_CREATE_TIME, systemDateFormat.format(task.getCreateTime()));
            JSONUtils.field(jsonWriter, TaskConstants.TAG_UPDATE_TIME, systemDateFormat.format(task.getUpdateTime()));
            JSONUtils.serializeProperties(jsonWriter, TaskConstants.TAG_STATE, task.getProperties(), true);
            JSONUtils.serializeProperties(jsonWriter, TaskConstants.TAG_SCHEDULE, task.getSchedule());
            jsonWriter.endObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return CONFIG_GSON.fromJson(writer.toString(), JsonObject.class);
    }
}
