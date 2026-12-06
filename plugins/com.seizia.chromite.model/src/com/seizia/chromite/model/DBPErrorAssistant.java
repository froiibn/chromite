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

package com.seizia.chromite.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

/**
 * Error assistant
 *
 * 변경 이력:
 * - 2026-12-06 {@link ErrorType#TRANSACTION_NOT_ALLOWED}: 트랜잭션 안에서 실행할 수 없는 문장의 거절. SQLSTATE 25001은 "트랜잭션의 첫 문장이어야 함"
 *   (SET TRANSACTION)에도 쓰이고 SQL Server는 쓰지 않으므로, 원인은 데이터 원본이 서버의 답(오류 번호, 루틴)으로 가린다(앱 변경 #268,
 *   docs/chromite/swing-sql-exec-safety.md "트랜잭션 안에서 실행할 수 없는 문장")
 */
public interface DBPErrorAssistant
{
    enum ErrorType {
        NORMAL,
        EXECUTION_CANCELED,
        CONNECTION_LOST,
        DRIVER_CLASS_MISSING,
        PERMISSION_DENIED,
        AUTHENTICATION_FAILED,
        FEATURE_UNSUPPORTED,
        TRANSACTION_ABORTED,    // Txn aborted, PG-specific
        RESULT_SET_MISSING,      // No resultset, Oracle-specific (#8026)
        UNIQUE_KEY_VIOLATION,    // During insert operation
        PASSWORD_EXPIRED,
        // The statement cannot run inside a transaction (PostgreSQL VACUUM, SQL Server CREATE DATABASE): only auto-commit runs it
        TRANSACTION_NOT_ALLOWED
    }

    class ErrorPosition
    {
        // Line number (starts from zero)
        public int line = -1;
        // Position in line. If line < 0 then position from start of query (starts from zero)
        public int position = -1;
        // Position information
        public String info = null;

        @Override
        public String toString() {
            return line + ":" + position + (info == null ? "" : " (" + info + ")");
        }
    }

    @NotNull
    ErrorType discoverErrorType(@NotNull Throwable error);

    @Nullable
    ErrorPosition[] getErrorPosition(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull String query,
        @NotNull Throwable error
    );

}
