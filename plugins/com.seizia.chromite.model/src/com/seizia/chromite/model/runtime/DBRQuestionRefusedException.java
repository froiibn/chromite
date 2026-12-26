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
package com.seizia.chromite.model.runtime;

import org.jkiss.code.NotNull;

/**
 * A question to the user that the running job may not ask (a scheduled run nobody watches): the run fails with this message.
 *
 * 설계: 모델도 이 실패를 알아야 해서 모델에 둔다. 묻지 못해 끝난 연결은 연결의 실패가 아니라 그 실행의 실패라, 그 연결을 기다리던 호출자는
 * 스스로 연결한다({@code DataSourceDescriptor.connect}). 모델이 답을 정할 수 없는 자리라 검사하지 않는 예외다.
 *
 * 변경 이력:
 * - 2026-12-26 최초 작성: 무인 실행의 거절 예외를 화면 번들에서 옮김(결함 726, docs/chromite/connection-lifecycle.md "함께 온 연결 요청")
 */
public class DBRQuestionRefusedException extends RuntimeException {

    public DBRQuestionRefusedException(@NotNull String message) {
        super(message);
    }
}
