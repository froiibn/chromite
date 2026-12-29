/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.tools.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPTransactionIsolation;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCCachedContextDefaults;
import com.seizia.chromite.model.task.DBTTask;
import com.seizia.chromite.model.task.DBTTaskSettings;
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLScriptExecuteSettings
 *
 * 설계(Chromite): 연결마다 스크립트가 시작할 DB·스키마를 {@code dataSources}의 그 연결 항목에 {@code database}, {@code schema}로 저장한다. 정하지 않은
 * 값은 쓰지 않는다. 그래서 DB가 없는 작업은 저장 글자가 예전과 같아 예약의 동의 지문({@code TaskScheduler.getConsentKey})이 그대로이고, DB를 정하거나
 * 바꾸면 지문도 바뀐다. 작업 가져오기는 항목의 {@code project}만 바꾸므로 그대로 옮겨진다.
 *
 * 변경 이력:
 * - 2026-12-26 연결마다 DB·스키마({@link #getPlace}, {@link #getStartPlace}). 전에는 저장하지 않아 스크립트가 주 세션이 그때 있던 DB에서 돌았다
 *   (작업 742, docs/chromite/swing-database-tasks.md "스크립트가 도는 세션과 DB")
 * - 2026-12-29 {@link #isOtherDatabase}: 단일 연결의 세션이 있는 스키마를 아무도 정하지 않은 것으로 볼 수 있는지 (작업 1237, 같은 문서 같은 절)
 */
public class SQLScriptExecuteSettings implements DBTTaskSettings {

    private static final Log log = Log.getLog(SQLScriptExecuteSettings.class);

    private static final String PROP_DATABASE = "database";
    private static final String PROP_SCHEMA = "schema";

    private List<DBPDataSourceContainer> dataSources = new ArrayList<>();
    private final Map<DBPDataSourceContainer, SessionPlace> places = new HashMap<>();
    private List<String> scriptFiles = new ArrayList<>();

    private boolean autoCommit;
    private DBPTransactionIsolation transactionIsolation;

    private boolean ignoreErrors;
    private boolean dumpQueryResultsToLog;

    public List<String> getScriptFiles() {
        return scriptFiles;
    }

    public void setScriptFiles(List<String> scriptFiles) {
        this.scriptFiles = scriptFiles;
    }

    public List<DBPDataSourceContainer> getDataSources() {
        return dataSources;
    }

    public void setDataSources(List<DBPDataSourceContainer> dataSources) {
        this.dataSources = dataSources;
    }

    /**
     * The database and schema the task names for the connection ({@link SessionPlace#NOT_SET}: none, the connection's default).
     */
    @NotNull
    public SessionPlace getPlace(@NotNull DBPDataSourceContainer dataSource) {
        return places.getOrDefault(dataSource, SessionPlace.NOT_SET);
    }

    public void setPlace(@NotNull DBPDataSourceContainer dataSource, @NotNull SessionPlace place) {
        places.put(dataSource, place);
    }

    /**
     * Where the scripts start on the connection: what the task names, and for the rest the connection's default database
     * and schema, which are known while it is connected.
     */
    @NotNull
    public SessionPlace getStartPlace(@NotNull DBPDataSourceContainer dataSource) {
        SessionPlace place = getPlace(dataSource);
        DBCCachedContextDefaults start = getStartDefaults(dataSource);
        if (start == null || isOtherDatabase(dataSource)) {
            return place;
        }
        return new SessionPlace(start.catalogName(), place.schema() != null ? place.schema() : start.schemaName());
    }

    /**
     * Whether the task names another database than the connection's default one: its default schema is not known.
     */
    public boolean isOtherDatabase(@NotNull DBPDataSourceContainer dataSource) {
        String database = getPlace(dataSource).database();
        DBCCachedContextDefaults start = getStartDefaults(dataSource);
        return database != null && (start == null || !database.equals(start.catalogName()));
    }

    @Nullable
    private static DBCCachedContextDefaults getStartDefaults(@NotNull DBPDataSourceContainer dataSource) {
        return dataSource instanceof DataSourceDescriptor descriptor ? descriptor.getStartDefaults() : null;
    }

    public boolean isIgnoreErrors() {
        return ignoreErrors;
    }

    public void setIgnoreErrors(boolean ignoreErrors) {
        this.ignoreErrors = ignoreErrors;
    }

    public boolean isDumpQueryResultsToLog() {
        return dumpQueryResultsToLog;
    }

    public void setDumpQueryResultsToLog(boolean dumpQueryResultsToLog) {
        this.dumpQueryResultsToLog = dumpQueryResultsToLog;
    }

    public boolean isAutoCommit() {
        return autoCommit;
    }

    public void setAutoCommit(boolean autoCommit) {
        this.autoCommit = autoCommit;
    }

    public DBPTransactionIsolation getTransactionIsolation() {
        return transactionIsolation;
    }

    public void setTransactionIsolation(DBPTransactionIsolation transactionIsolation) {
        this.transactionIsolation = transactionIsolation;
    }

    public void loadConfiguration(@NotNull DBTTask task) throws DBException {
        Map<String, Object> config = task.getProperties();
        // Legacy config support (single datasource
        String projectName = JSONUtils.getString(config, "project");
        DBPProject project = CommonUtils.isEmpty(projectName) ? null : DBWorkbench.getPlatform().getWorkspace().getProject(projectName);
        if (project != null) {
            String dataSourceContainerId = JSONUtils.getString(config, "dataSourceContainer");
            if (!CommonUtils.isEmpty(dataSourceContainerId)) {
                DBPDataSourceContainer dataSource = loadDataSourceOrThrow(project, dataSourceContainerId);
                if (dataSource != null) {
                    dataSources.add(dataSource);
                }
            }
        } else {
            // Modern config (datasource list)
            List<Map<String, Object>> dsConfig = JSONUtils.getObjectList(config, "dataSources");
            for (Map<String, Object> dsInfo : dsConfig) {
                projectName = JSONUtils.getString(dsInfo, "project");
                project = CommonUtils.isEmpty(projectName) ? null : DBWorkbench.getPlatform().getWorkspace().getProject(projectName);
                if (project == null) {
                    project = task.getProject();
                }
                if (project != null) {
                    String dataSourceContainerId = JSONUtils.getString(dsInfo, "dataSource");
                    if (!CommonUtils.isEmpty(dataSourceContainerId)) {
                        DBPDataSourceContainer dataSource = loadDataSourceOrThrow(project, dataSourceContainerId);
                        if (dataSource != null) {
                            dataSources.add(dataSource);
                            setPlace(dataSource, new SessionPlace(
                                CommonUtils.nullIfEmpty(JSONUtils.getString(dsInfo, PROP_DATABASE)),
                                CommonUtils.nullIfEmpty(JSONUtils.getString(dsInfo, PROP_SCHEMA))));
                        }
                    }
                }
            }
        }
        scriptFiles = JSONUtils.deserializeStringList(config, "scriptFiles");

        ignoreErrors = JSONUtils.getBoolean(config, "ignoreErrors");
        dumpQueryResultsToLog = JSONUtils.getBoolean(config, "dumpQueryResultsToLog");

        autoCommit = JSONUtils.getBoolean(config, "autoCommit");
    }

    @Nullable
    private DBPDataSourceContainer loadDataSourceOrThrow(@NotNull DBPProject project, @NotNull String id) throws DBException {
        DBPDataSourceRegistry dataSourceRegistry = project.getDataSourceRegistry();
        DBPDataSourceContainer dataSource = dataSourceRegistry.getDataSource(id);
        if (dataSource != null) {
            return dataSource;
        }
        Throwable lastError = dataSourceRegistry.getLastError();
        if (lastError != null) {
            throw new DBException("Unable to load data source '" + id + "' from project '" + project.getId() + "'", lastError);
        }
        return null;
    }

    public void saveConfiguration(Map<String, Object> config) {
        config.put("scriptFiles", scriptFiles);
        List<Map<String, Object>> dsConfig = new ArrayList<>();
        config.put("dataSources", dsConfig);
        for (DBPDataSourceContainer ds : dataSources) {
            Map<String, Object> dsInfo = new LinkedHashMap<>();
            dsInfo.put("project", ds.getProject().getName());
            dsInfo.put("dataSource", ds.getId());
            SessionPlace place = getPlace(ds);
            if (place.database() != null) {
                dsInfo.put(PROP_DATABASE, place.database());
            }
            if (place.schema() != null) {
                dsInfo.put(PROP_SCHEMA, place.schema());
            }
            dsConfig.add(dsInfo);
        }

        config.put("ignoreErrors", ignoreErrors);
        config.put("dumpQueryResultsToLog", dumpQueryResultsToLog);

        config.put("autoCommit", autoCommit);
    }
}
