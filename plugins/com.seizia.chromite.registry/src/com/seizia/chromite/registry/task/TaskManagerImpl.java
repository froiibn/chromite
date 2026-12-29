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
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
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
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArraySet;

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
    private Job serviceJob;
    private final BaseProjectImpl projectMetadata;
    private final List<TaskImpl> tasks = new ArrayList<>();
    private final List<TaskFolderImpl> tasksFolders = new ArrayList<>();
    private final Path statisticsFolder;
    private final SaveErrorNotice saveError = new SaveErrorNotice();
    // Saving would write a file without the tasks that were not read
    private Throwable readError;
    // Tasks of the file that can't be read, by ID, as they are there
    private final Map<String, JsonElement> unreadTasks = new LinkedHashMap<>();
    private final List<String> unreadTaskNames = new ArrayList<>();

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

        saveConfiguration();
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
        saveConfiguration();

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
        if (serviceJob == null) {
            serviceJob = new ServiceJob();
            serviceJob.schedule();
        }
        addRunningTask(job);
        final IStatus result;
        try {
            result = job.runDirectly(monitor);
        } finally {
            runningTasks.remove(job);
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
        if (serviceJob == null) {
            serviceJob = new ServiceJob();
            serviceJob.schedule();
        }
        return runJob;
    }
 
    @NotNull
    private TaskRunJob createJob(@NotNull TaskImpl task, @NotNull DBTTaskExecutionListener listener) {
        TaskRunJob runJob = new TaskRunJob(task, Locale.getDefault(), listener);
        runJob.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                runningTasks.remove((TaskRunJob) event.getJob());
            }
        });
        return runJob;
    }

    private void loadConfiguration() {
        if (!getProject().hasRealmPermission(RMConstants.PERMISSION_PROJECT_DATASOURCES_VIEW)) {
            log.warn("The user has no permission to see tasks for this project: " + getProject().getDisplayName());
            return;
        }
        try {
            String configFile = loadConfigFile();
            if (!CommonUtils.isEmpty(configFile)) {
                parseConfiguration(configFile);
            }
        } catch (DBException | RuntimeException e) {
            log.error("Error loading task configuration file.", e);
            readError = e instanceof DBException
                ? e : new DBException("Error parsing task configuration file '" + TaskConstants.CONFIG_FILE + "'", e);
        }
    }

    private void parseConfiguration(@NotNull String configFile) {
        Map<String, Object> jsonMap = JSONUtils.parseMap(CONFIG_GSON, new StringReader(configFile));
        // First read and create folders
        for (Map.Entry<String, Map<String, Object>> folderMap : JSONUtils.getNestedObjects(jsonMap, TaskConstants.TASKS_FOLDERS_TAG)) {
            String folderName = folderMap.getKey();
            if (CommonUtils.isNotEmpty(folderName)) {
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

        List<String> unreadIds = new ArrayList<>();
        for (Map.Entry<String, Object> taskMap : jsonMap.entrySet()) {
            String id = taskMap.getKey();
            try {
                Map<String, Object> taskJSON = (Map<String, Object>) taskMap.getValue();
                if (!id.startsWith(TaskConstants.TASKS_FOLDERS_TAG)) {
                    String task = JSONUtils.getString(taskJSON, TaskConstants.TAG_TASK);
                    String label = CommonUtils.toString(JSONUtils.getString(taskJSON, TaskConstants.TAG_LABEL), id);
                    String description = JSONUtils.getString(taskJSON, TaskConstants.TAG_DESCRIPTION);
                    String taskFolderName = JSONUtils.getString(taskJSON, TaskConstants.TAG_TASK_FOLDER);
                    Date createTime = systemDateFormat.parse(JSONUtils.getString(taskJSON, TaskConstants.TAG_CREATE_TIME));
                    Date updateTime = systemDateFormat.parse(JSONUtils.getString(taskJSON, TaskConstants.TAG_UPDATE_TIME));
                    Duration maxExecutionTime = Duration.ofSeconds(JSONUtils.getInteger(taskJSON, TaskConstants.TAG_MAX_EXEC_TIME));
                    Map<String, Object> state = JSONUtils.getObject(taskJSON, TaskConstants.TAG_STATE);

                    DBTTaskType taskDescriptor = getRegistry().getTaskType(task);
                    if (taskDescriptor == null) {
                        log.error("Can't find task descriptor " + task);
                        unreadIds.add(id);
                        if (taskJSON.containsKey(TaskConstants.TAG_SCHEDULE)) {
                            unreadTaskNames.add(label);
                        }
                        continue;
                    }

                    TaskFolderImpl taskFolder = searchTaskFolderByName(taskFolderName);
                    TaskImpl taskConfig = createTask(
                        taskDescriptor,
                        id,
                        label,
                        description,
                        createTime,
                        updateTime,
                        taskFolder,
                        state
                    );

                    taskConfig.setMaxExecutionTime(maxExecutionTime);
                    taskConfig.setSchedule(JSONUtils.deserializeStringMap(taskJSON, TaskConstants.TAG_SCHEDULE));

                    if (taskFolder != null) {
                        taskFolder.addTaskToFolder(taskConfig);
                        if (!tasksFolders.contains(taskFolder)) {
                            synchronized (tasksFolders) {
                                tasksFolders.add(taskFolder);
                            }
                        }
                    }

                    synchronized (tasks) {
                        tasks.add(taskConfig);
                    }
                }

            } catch (Exception e) {
                log.warn("Error parsing task configuration", e);
                unreadIds.add(id);
                unreadTaskNames.add(taskMap.getValue() instanceof Map<?, ?> map
                    ? CommonUtils.toString(map.get(TaskConstants.TAG_LABEL), id) : id);
            }

        }
        if (!unreadIds.isEmpty()) {
            JsonObject json = CONFIG_GSON.fromJson(configFile, JsonObject.class);
            for (String id : unreadIds) {
                unreadTasks.put(id, json.get(id));
            }
        }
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
        if (readError != null) {
            saveError.failed(RegistryMessages.tasks_title, RegistryMessages.tasks_not_saved_unread, readError);
            return;
        }
        DBPProject project = getProject();
        try {
            if (tasks.isEmpty() && CommonUtils.isEmpty(tasksFolders) && unreadTasks.isEmpty()) {
                DBWorkbench.getPlatform().getTaskController().saveTaskConfigurationFile(project.getId(), TaskConstants.CONFIG_FILE, null);
                saveError.saved();
                return;
            }
        } catch (Exception e) {
            log.error("Error processing config file", e);
        }

        ByteArrayOutputStream dsConfigBuffer = new ByteArrayOutputStream(10000);
        try (OutputStreamWriter osw = new OutputStreamWriter(dsConfigBuffer, StandardCharsets.UTF_8)) {
            try (JsonWriter jsonWriter = CONFIG_GSON.newJsonWriter(osw)) {
                synchronized (tasks) {
                    serializeTasks(jsonWriter);
                }
            }
        } catch (IOException e) {
            saveError.failed(RegistryMessages.tasks_title, RegistryMessages.tasks_not_saved, e);
            return;
        }

        try {
            DBWorkbench.getPlatform().getTaskController().saveTaskConfigurationFile(
                project.getId(),
                TaskConstants.CONFIG_FILE, dsConfigBuffer.toString(StandardCharsets.UTF_8));
            saveError.saved();
        } catch (Exception e) {
            saveError.failed(RegistryMessages.tasks_title, RegistryMessages.tasks_not_saved, e);
        }
    }

    @Override
    public void updateConfiguration() {
        saveConfiguration();
    }

    protected void cancelJobIfNeeded(@NotNull TaskRunJob job) {
        // does nothing.
    }

    private void serializeTasks(@NotNull JsonWriter jsonWriter) throws IOException {
        jsonWriter.setIndent("\t");
        jsonWriter.beginObject();
        if (!CommonUtils.isEmpty(tasksFolders)) {
            jsonWriter.name(TaskConstants.TASKS_FOLDERS_TAG);
            jsonWriter.beginObject();
            for (TaskFolderImpl taskFolder : tasksFolders) {
                jsonWriter.name(taskFolder.getName());
                jsonWriter.beginObject();
                if (taskFolder.getParentFolder() != null) {
                    JSONUtils.field(jsonWriter, TaskConstants.TAG_PARENT, taskFolder.getParentFolder().getName());
                }
                jsonWriter.endObject();
            }
            jsonWriter.endObject();
        }
        for (TaskImpl task : tasks) {
            jsonWriter.name(task.getId());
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
            if (task.getMaxExecutionTime().isPositive()) {
                JSONUtils.field(jsonWriter, TaskConstants.TAG_MAX_EXEC_TIME, task.getMaxExecutionTime().toSeconds());
            }
            JSONUtils.serializeProperties(jsonWriter, TaskConstants.TAG_STATE, task.getProperties(), true);
            JSONUtils.serializeProperties(jsonWriter, TaskConstants.TAG_SCHEDULE, task.getSchedule());
            jsonWriter.endObject();
        }
        for (Map.Entry<String, JsonElement> task : unreadTasks.entrySet()) {
            jsonWriter.name(task.getKey());
            CONFIG_GSON.toJson(task.getValue(), jsonWriter);
        }
        jsonWriter.endObject();
    }

    private class ServiceJob extends Job {
        private static final int TASK_SLEEP_TIME = 1000;

        public ServiceJob() {
            super("Task canceling job");
            setSystem(true);
        }

        @Override
        protected IStatus run(IProgressMonitor monitor) {
            CopyOnWriteArraySet<TaskRunJob> copyOfRunningTasks = new CopyOnWriteArraySet<>(runningTasks);
            for (TaskRunJob taskJob : copyOfRunningTasks) {
                if (taskJob.isFinished() || taskJob.isCanceled()) {
                    continue;
                }
                cancelJobIfNeeded(taskJob);
            }
            schedule(TASK_SLEEP_TIME);
            return Status.OK_STATUS;
        }
    }

}
