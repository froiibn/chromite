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
package com.seizia.chromite.model.ai.impl;

/**
 * Token count of a chat message, by which {@link ChatTruncator} keeps the history within the model's context window.
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 부르는 곳이 없던 {@code truncateToTokenLimit}를 지움. 글 자르기는 {@link ChatTruncator}가 한다 (작업 667,
 *   docs/chromite/model-fixes.md "작업 중 찾은 죽은 코드와 틀린 주석")
 */
public interface TokenCounter {
    /**
     * Count tokens for the WHOLE message as the model sees it (role + content if applicable).
     */
    int count(String message);
}
