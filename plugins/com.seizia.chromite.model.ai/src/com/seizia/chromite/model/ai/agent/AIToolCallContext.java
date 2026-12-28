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
package com.seizia.chromite.model.ai.agent;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.ai.AIAssistant;
import com.seizia.chromite.model.ai.AIFunctionContext;
import com.seizia.chromite.model.ai.AIFunctionDescriptor;
import com.seizia.chromite.model.ai.AIPromptGenerator;
import com.seizia.chromite.model.ai.engine.AIDatabaseContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.function.Consumer;

/**
 * Function context of an agent tool call: the tool, the caller and the resolved connection.
 *
 * 설계: 기존 {@code AIFunction}의 호출 형식(문맥 + 인수)을 그대로 쓰면서, 도구가 자기 설명자(진단 SQL 자원 이름)와
 * 실행기가 찾아 둔 연결을 받을 수 있게 {@link AIFunctionContext}를 넓혔다. 채팅에서 오면 채팅의 데이터베이스 문맥과 프롬프트를 그대로 넘긴다.
 * 오래 걸리는 도구(백업·복원)는 {@link #reportProgress}로 진행 상황을 알린다. 모니터의 {@code subTask}를 쓰지 않은 것은 JDBC·처리기 같은
 * 아래 계층도 {@code subTask}를 불러, 도구가 고른 글이 아닌 것까지 채팅 카드에 나오기 때문이다.
 * 호출별 분류는 연결의 데이터 소스를 {@link #getDataSource}로 받는다. 연결이 열리지 않아 없던 것을 이 문맥이 기억하므로, 실행기가 도구마다
 * 묻지 않고도 데이터 소스가 생긴 뒤 분류를 다시 정할 호출을 안다(docs/chromite/ai-agent.md "권한 분류를 정하는 때").
 * 호출이 인수 밖에서 읽어 판단한 것(라이브러리 파일)은 {@link #getJudgedSource}로 이 호출에 남긴다. 분류·미리 보기·실행이 저마다 다시 읽으면 묻는
 * 동안 바뀐 것이 묻지 않고 실행되기 때문이다(docs/chromite/ai-agent.md "물은 것과 실행하는 것").
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성 (docs/chromite/ai-agent.md)
 * - 2026-11-08 진행 상황 알림({@link #reportProgress}): PostgreSQL·MySQL 백업·복원 도구 (docs/chromite/ai-agent.md "PostgreSQL·MySQL 백업·복원 도구")
 * - 2026-12-14 분류가 읽는 데이터 소스({@link #getDataSource})와 그것 없이 정했는지({@link #isDecidedWithoutDataSource}) (앱 변경 339,
 *   docs/chromite/ai-agent.md "권한 분류를 정하는 때")
 * - 2026-12-26 판단에 쓴 바깥 자료({@link #getJudgedSource}) (작업 743, docs/chromite/ai-agent.md "물은 것과 실행하는 것")
 * - 2026-12-27 질문에서 행을 보인 문장({@link #getRowChange}) (작업 767, docs/chromite/undo-script.md "Chromite Agent")
 *
 * @see com.seizia.chromite.model.ai.AIFunction
 */
public class AIToolCallContext extends AIFunctionContext {

    private static final AIPromptGenerator NO_PROMPT = new AIPromptGenerator() {
        @NotNull
        @Override
        public String generatorId() {
            return "agent-tool"; //$NON-NLS-1$
        }

        @NotNull
        @Override
        public String build(@NotNull AIAssistant assistant, @Nullable AIDatabaseContext context) {
            return "";
        }
    };

    @NotNull
    private final AIFunctionDescriptor tool;
    @NotNull
    private final AIToolClient client;
    @Nullable
    private final DBPDataSourceContainer connection;
    @Nullable
    private final Consumer<String> progressListener;
    // A classifier asked for the data source while the connection was not connected
    private boolean decidedWithoutDataSource;
    @Nullable
    private Object judgedSource;
    @Nullable
    private AIToolRowChange rowChange;

    public AIToolCallContext(
        @NotNull DBRProgressMonitor monitor,
        @Nullable AIFunctionContext chatContext,
        @NotNull AIFunctionDescriptor tool,
        @NotNull AIToolClient client,
        @Nullable DBPDataSourceContainer connection
    ) {
        this(monitor, chatContext, tool, client, connection, null);
    }

    /**
     * @param progressListener receives the progress texts of the tool ({@link #reportProgress}), or null when the caller does
     *                         not show progress (the MCP server answers each call with one response)
     */
    public AIToolCallContext(
        @NotNull DBRProgressMonitor monitor,
        @Nullable AIFunctionContext chatContext,
        @NotNull AIFunctionDescriptor tool,
        @NotNull AIToolClient client,
        @Nullable DBPDataSourceContainer connection,
        @Nullable Consumer<String> progressListener
    ) {
        super(
            monitor,
            chatContext == null ? null : chatContext.getContext(),
            chatContext == null ? NO_PROMPT : chatContext.getPrompt()
        );
        this.tool = tool;
        this.client = client;
        this.connection = connection;
        this.progressListener = progressListener;
    }

    @NotNull
    public AIFunctionDescriptor getTool() {
        return tool;
    }

    @NotNull
    public AIToolClient getClient() {
        return client;
    }

    /**
     * The connection named by the {@code connection} argument (or the chat's current connection), or null.
     */
    @Nullable
    public DBPDataSourceContainer getConnection() {
        return connection;
    }

    /**
     * The data source of the call's connection, for a classifier ({@link AIToolAccessClassifier}) that decides from it (the
     * connection's SQL dialect and its read-only check); null when there is no connection or it is not connected. Asked while
     * the connection is not connected, it marks the call as decided without its data source
     * ({@link #isDecidedWithoutDataSource}), so that the executor decides the call again once the connection is connected.
     */
    @Nullable
    public DBPDataSource getDataSource() {
        DBPDataSource dataSource = connection == null ? null : connection.getDataSource();
        if (dataSource == null && connection != null) {
            decidedWithoutDataSource = true;
        }
        return dataSource;
    }

    /**
     * Whether a classifier asked for the data source ({@link #getDataSource}) while the connection was not connected.
     */
    public boolean isDecidedWithoutDataSource() {
        return decidedWithoutDataSource;
    }

    /**
     * What the call was classified and shown from besides its arguments (the library file as first read), or null. The
     * executor hands it to the context the call goes on with after connecting. The tool compares what it reads later with it.
     */
    @Nullable
    public Object getJudgedSource() {
        return judgedSource;
    }

    public void setJudgedSource(@Nullable Object judgedSource) {
        this.judgedSource = judgedSource;
    }

    /**
     * The statement whose rows the user was shown when the call was asked about, or null. The tool tells it when it sends the
     * statement.
     */
    @Nullable
    public AIToolRowChange getRowChange() {
        return rowChange;
    }

    void setRowChange(@Nullable AIToolRowChange rowChange) {
        this.rowChange = rowChange;
    }

    /**
     * Shows how far a long-running tool is (for example the bytes a backup wrote so far) while it runs. The text replaces the
     * previous one. Does nothing when the caller shows no progress. May be called from another thread than the tool's, and a
     * text can still arrive just after the call ended: the listener must be ready for both.
     */
    public void reportProgress(@NotNull String text) {
        if (progressListener != null) {
            progressListener.accept(text);
        }
    }
}
