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
package com.seizia.chromite.model.impl.jdbc.cache;

import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.ProxyProgressMonitor;
import org.jkiss.code.NotNull;

import java.sql.SQLException;
import java.sql.Statement;

/**
 * Marks the read of one object that is not in a list read before ({@link JDBCObjectCache#readMissingObject}): it waits only
 * for a short time.
 *
 * 설계: SQL Server의 메타데이터 읽기는 커밋하지 않은 DDL의 잠금을 기다린다. 쿼리 창의 트랜잭션이 만든 테이블을 메타데이터 세션이 읽으면 창은 그 읽기를,
 * 읽기는 그 트랜잭션을 기다려 끝나지 않는다. 서버는 이것을 교착으로 보지 못한다. 이 모니터는 {@code isMissingObjectReadAllowed}를 물려받지
 * 않으므로, 개체를 읽는 중에 찾는 다른 이름은 서버에 묻지 않는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1011, docs/chromite/swing-grid-editing.md "다른 연결이 만든 테이블의 결과")
 */
final class JDBCLimitedReadMonitor extends ProxyProgressMonitor {

    private static final int TIMEOUT_SECONDS = 2;

    JDBCLimitedReadMonitor(@NotNull DBRProgressMonitor original) {
        super(original);
    }

    static void limit(@NotNull DBRProgressMonitor monitor, @NotNull Statement statement) throws SQLException {
        if (monitor instanceof JDBCLimitedReadMonitor) {
            statement.setQueryTimeout(TIMEOUT_SECONDS);
        }
    }
}
