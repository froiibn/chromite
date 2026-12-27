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
package com.seizia.chromite.model.admin.postgresql;

/**
 * 다른 세션이 {@code ACCESS EXCLUSIVE}로 잠갔거나 잠그려고 기다리는 테이블·인덱스를 가리는 SQL 조각.
 *
 * 설계: 크기 함수({@code pg_relation_size}, {@code pg_total_relation_size}, {@code pg_indexes_size})와 식을 글로 푸는 함수
 * ({@code pg_get_indexdef}, {@code pg_get_expr})는 테이블을 열므로 그 잠금이 끝날 때까지 기다린다. 기다리는 잠금도 함께 보는 것은 뒤에 온 읽기가
 * 그 잠금 뒤에 줄을 서기 때문이다. {@code lock_timeout}을 쓰지 않는 것은 오류 하나가 질의 전체와(수동 커밋이면) 트랜잭션을 깨고, 세션 설정을
 * 바꾸어야 하기 때문이다. 확인과 읽기 사이에 새로 잠기면 기다린다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 900, docs/chromite/swing-admin-tools.md "DDL 잠금 뒤의 읽기")
 */
final class PostgreLockedRelations {

    /**
     * {@code locked_relations}: the first part of a WITH clause.
     */
    static final String CTE = "locked_relations AS (SELECT l.relation FROM pg_catalog.pg_locks l WHERE l.locktype = 'relation' " //$NON-NLS-1$
        + "AND l.mode = 'AccessExclusiveLock' AND l.pid <> pg_catalog.pg_backend_pid() " //$NON-NLS-1$
        + "AND l.database = (SELECT d.oid FROM pg_catalog.pg_database d WHERE d.datname = pg_catalog.current_database())) "; //$NON-NLS-1$

    /**
     * Whether the table {@code c} (pg_class), its TOAST table or an index of either is locked.
     */
    static final String IS_TABLE_LOCKED = "EXISTS (SELECT 1 FROM locked_relations k WHERE k.relation IN (c.oid, c.reltoastrelid) " //$NON-NLS-1$
        + "OR k.relation IN (SELECT x.indexrelid FROM pg_catalog.pg_index x WHERE x.indrelid IN (c.oid, NULLIF(c.reltoastrelid, 0))))"; //$NON-NLS-1$

    private PostgreLockedRelations() {
    }
}
