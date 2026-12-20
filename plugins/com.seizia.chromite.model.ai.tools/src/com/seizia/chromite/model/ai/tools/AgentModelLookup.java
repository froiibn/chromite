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
package com.seizia.chromite.model.ai.tools;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.runtime.DBWorkbench;

import java.util.HashSet;
import java.util.Set;

/**
 * Names the agent tools look up in the connection's object model (the caches Object Explorer shows): an object, a database,
 * a schema. When the model does not have the name, the nearest container of its path that the model has is read again once,
 * as Object Explorer's Refresh does, and the name is looked up again.
 *
 * 설계: 모델은 목록(데이터베이스, 스키마, 표 등)을 처음 읽은 뒤 새로 고치기 전까지 그대로 둔다. 연결한 뒤 다른 연결이나 에이전트가 만든
 * 데이터베이스·스키마·개체는 모델에 없다. 없는 이름의 바로 위 컨테이너(스키마)만 새로 고치면, 스키마나 데이터베이스가 새것일 때는 그
 * 컨테이너도 모델에 없어 아무것도 새로 고치지 못했다. 그래서 경로(카탈로그, 스키마)에서 모델에 있는 가장 가까운 컨테이너를 고른다:
 * 스키마, 없으면 데이터베이스(카탈로그, 카탈로그를 주지 않았으면 세션의 기본 데이터베이스), 그것도 없으면 연결(데이터 소스의 탐색기
 * 노드). 경로에 컨테이너가 없는 이름(스키마도 데이터베이스도 주지 않은 이름)은 세션의 기본 스키마, 없으면 기본 데이터베이스다: 모델은
 * 그런 이름을 거기서 찾는다({@link DBUtils#getObjectByPath}). 오타 하나로 연결 전체(모든 데이터베이스·스키마 목록과 사용자가 펼친 트리)를
 * 다시 읽지 않기 위해서다. 더 좁은 컨테이너가 있으면 연결 전체를 새로 고치지 않는다. 새로 고침은 탐색기 노드로 한다({@link DBNDatabaseNode#refreshNode}):
 * 모델 캐시와 Object Explorer의 폴더가 함께 새로 읽혀 사용자가 보는 트리도 맞는다. 노드가 없으면 객체의 캐시만 새로 고친다. 세션의
 * 기본 데이터베이스·스키마는 바꾸지 않는다(새로 고침은 서버를 다시 읽기만 한다. PostgreSQL 연결 새로 고침도 세션을 닫지 않는다,
 * docs/chromite/connection-lifecycle.md "연결 새로 고침과 세션").
 * 새로 고침은 도구 호출 하나에 연결마다 한 번이다({@link #beginCall}, {@link #endCall}). 한 호출이 이름을 여러 번 찾아도(데이터베이스 인수,
 * 그 안의 개체) 새로 고침 뒤의 모델은 그 호출에서 새것이고, 없는 이름마다 다시 읽으면 서버를 여러 번 읽는다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성: 연결한 뒤 만든 스키마·데이터베이스의 개체를 getObjectDdl이 찾지 못했다. 다시 찾기 전에 그 개체의 스키마만 새로
 *   고쳤는데 스키마가 모델에 없어 아무것도 새로 고치지 않았다. 도구의 {@code database} 인수, setCurrentDatabase의 {@code schema},
 *   네이티브 백업·복원의 데이터베이스·스키마·표도 같은 이유로 새 이름을 찾지 못했다 (결함 575, docs/chromite/ai-agent.md "모델에서 이름 찾기")
 * - 2026-12-20 컨테이너 없는 이름(경로에 스키마도 데이터베이스도 없는 이름, 모델에 데이터베이스 단계가 없어 무시되는 데이터베이스만 준
 *   이름)은 연결이 아니라 세션의 기본 스키마(없으면 기본 데이터베이스)를 새로 고침: 없는 이름 하나가 연결 전체를 다시 읽었다
 *   (결함 575 검토)
 */
final class AgentModelLookup {

    // Per thread: the connections whose model the running tool call read again, and how deep tool calls are nested
    private static final ThreadLocal<CallState> CALL = new ThreadLocal<>();

    private static final class CallState {
        private int depth;
        private final Set<String> refreshed = new HashSet<>();
    }

    /**
     * A lookup in the model; null when the model does not have the name.
     */
    @FunctionalInterface
    interface Lookup<T> {
        @Nullable
        T find() throws DBException;
    }

    private AgentModelLookup() {
    }

    /**
     * A tool call starts on this thread (calls may nest).
     */
    static void beginCall() {
        CallState state = CALL.get();
        if (state == null) {
            state = new CallState();
            CALL.set(state);
        }
        state.depth++;
    }

    /**
     * The tool call {@link #beginCall} started ends.
     */
    static void endCall() {
        CallState state = CALL.get();
        if (state != null && --state.depth <= 0) {
            CALL.remove();
        }
    }

    /**
     * The lookup's result. When it is null, the nearest container of the path that the model has is read again
     * ({@link #refreshNearestContainer}) and the lookup runs once more.
     *
     * @param catalog the database (catalog) of the name's path as the model names it; null when not given
     * @param schema  the schema of the name's path; null when not given
     */
    @Nullable
    static <T> T find(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @Nullable String catalog,
        @Nullable String schema,
        @NotNull Lookup<T> lookup
    ) throws DBException {
        T result = lookup.find();
        if (result != null || !refreshNearestContainer(monitor, dataSource, catalog, schema)) {
            return result;
        }
        return lookup.find();
    }

    /**
     * Reads again the nearest container of the path that the model has (the schema, else the database, else the connection;
     * the session's default schema or database for a path without a container), through its Object Explorer node; at most
     * once per tool call and connection.
     *
     * @return whether something was read again
     */
    private static boolean refreshNearestContainer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @Nullable String catalog,
        @Nullable String schema
    ) throws DBException {
        CallState state = CALL.get();
        String connectionId = dataSource.getContainer().getId();
        if (state != null && state.refreshed.contains(connectionId)) {
            return false;
        }
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, dataSource);
        DBCExecutionContext context = DBUtils.getDefaultContext(dataSource.getDefaultInstance(), true);
        if (root == null || context == null) {
            return false;
        }
        DBSObject container = nearestContainer(monitor, context, root, catalog, schema);
        if (state != null) {
            state.refreshed.add(connectionId);
        }
        DBNDatabaseNode node = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(monitor, container, true);
        if (node != null) {
            node.refreshNode(monitor, DBNEvent.FORCE_REFRESH);
            return true;
        }
        if (container instanceof DBPRefreshableObject refreshable) {
            refreshable.refreshObject(monitor);
            return true;
        }
        return false;
    }

    /**
     * The nearest container of the path that the model has. The path's container itself when the model has it (the name is
     * missing in it); else the database of the path (the session's default database for a schema given without one, as
     * {@link DBUtils#getObjectByPath} looks it up there); else the connection's root. A path without a container (or with only
     * a database level the model doesn't have, which {@link DBUtils#getObjectByPath} ignores) is the session's default schema,
     * else its default database: {@link DBUtils#getObjectByPath} looks an unqualified name up there. Containers are taken
     * whether or not they are connected (a PostgreSQL database without a session of its own): reading them again connects
     * nothing.
     */
    @NotNull
    private static DBSObject nearestContainer(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull DBSObjectContainer root,
        @Nullable String catalog,
        @Nullable String schema
    ) throws DBException {
        // getObjectByPath gives the root for a path that names no container the model has a level for
        DBSObject container = catalog == null && schema == null
            ? root : DBUtils.getObjectByPath(monitor, context, root, catalog, schema, null, true);
        if (container == root) {
            DBSObject selected = DBUtils.getSelectedObject(context);
            return selected != null ? selected : root;
        }
        if (container != null) {
            return container;
        }
        if (catalog != null && schema != null) {
            DBSObject database = DBUtils.getObjectByPath(monitor, context, root, catalog, null, null, true);
            if (database != null && database != root) {
                return database;
            }
        } else if (catalog == null) {
            DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
            if (defaults != null && defaults.getDefaultCatalog() != null) {
                return defaults.getDefaultCatalog();
            }
        }
        return root;
    }
}
