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
package com.seizia.chromite.model.sql;

/**
 * What a statement that is no COMMIT did to the transaction that was open before it, when it ran without an error.
 *
 * 설계(docs/chromite/idle-transactions.md "커밋하는 다른 문장"): 앞의 문장을 잊는 쪽이 위험하다. 아직 열린 변경이 보이지 않게 되기 때문이다.
 * 그래서 {@link #NONE}은 "커밋하지 않음"이 아니라 "커밋했다고 확실히 말할 수 없음"이고, 방언은 글 전체로 알아본 문장만 나머지 둘로 답한다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1165)
 */
public enum SQLImplicitCommit {
    /** Not known to commit. */
    NONE,
    /** Commits what was open, with its own work: nothing before it and nothing of itself is in a transaction any more. */
    ENDS,
    /** Commits what was open, and begins the transaction that is open after it (START TRANSACTION, LOCK TABLES). */
    BEGINS
}
