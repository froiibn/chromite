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
package com.seizia.chromite.model.ai.tools.internal;

import org.eclipse.osgi.util.NLS;

/**
 * Text of the AI agent tools that the user reads (the open-transaction list of the confirmation dialog).
 *
 * 설계: 이 번들의 문구는 대부분 AI 모델이 읽는 것(도구 설명, 결과 JSON, 오류)이라 영어로 둔다. 사용자에게만 보이는 문구만
 * 여기 두고 화면 언어를 따른다. 같은 사실을 모델에 돌려주는 값(예: getTransactionStatus의 agentTransactions)은 영어 그대로다.
 *
 * 변경 이력:
 * - 2026-11-07 최초 작성: 열린 트랜잭션 확인 목록의 소유자·설명(docs/chromite/swing-l10n.md "남은 한국어 문구 정리")
 * - 2026-11-08 {@code progress_native_*}: 백업·복원 도구가 채팅 카드에 보이는 진행 글(docs/chromite/ai-agent.md)
 * - 2026-11-12 {@code chat_request_too_large}: 요청이 모델의 컨텍스트에 들어가지 않을 때 채팅에 보이는 글(앱 변경 #64)
 * - 2026-12-27 {@code chat_tool_policy_path}, {@code chat_read_only_setting}: 시스템 프롬프트가 모델에 알려 주는 화면의 이름. 모델이 사용자에게
 *   그대로 말하므로 화면 언어를 따른다 (작업 773)
 * - 2026-12-29 {@code progress_lock_wait}: 오래 걸리는 호출이 에이전트의 다른 트랜잭션을 기다리는 중일 수 있음 (작업 1175)
 */
public class AIToolsMessages extends NLS {
    private static final String BUNDLE_NAME = "com.seizia.chromite.model.ai.tools.internal.AIToolsMessages"; //$NON-NLS-1$

    public static String pending_owner_agent;
    public static String pending_owner_query_window;
    public static String pending_owner_server_session;
    public static String pending_agent_work_default;
    public static String pending_agent_work_database;
    public static String pending_agent_work_ddl_default;
    public static String pending_agent_work_ddl_database;
    public static String pending_query_window_work;
    public static String pending_server_session_work;
    public static String progress_native_dump;
    public static String progress_native_restore;
    public static String progress_lock_wait;
    public static String progress_lock_wait_default;
    public static String chat_request_too_large;
    public static String chat_tool_policy_path;
    public static String chat_read_only_setting;

    static {
        NLS.initializeMessages(BUNDLE_NAME, AIToolsMessages.class);
    }

    private AIToolsMessages() {
    }
}
