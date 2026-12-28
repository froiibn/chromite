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

package com.seizia.chromite.model.struct;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionSource;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatistics;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.List;
import java.util.Map;

/**
 * Data manipulator.
 * Extends data container and provides additional methods to manipulate underlying data.
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: {@link ExecuteBatch#skipFailedRows}, {@link ExecuteBatch#restoreAppliedRows}. 실행이 실패한 일괄 실행을
 *   다시 시도·복구·건너뛰기할 때 실패한 행을 잃거나 이미 넣은 행을 다시 넣지 않도록 (docs/chromite/swing-data-transfer.md)
 * - 2026-11-09 Chromite: 주석만: {@link ExecuteBatch#restoreAppliedRows}는 실행 전에 둔 저장점으로 되돌린 뒤에도 부름
 *   (docs/chromite/swing-data-transfer.md "오류가 트랜잭션을 끝내는 DB의 건너뛰기")
 * - 2026-11-12 Chromite: {@link ExecuteBatch#getRowCount}, {@link ExecuteBatch#getAppliedRowCount}, {@link ExecuteBatch#getFailedRowCount}.
 *   자동 커밋 넣기에서 실패한 실행의 어느 행이 결과를 모르는지(이미 썼을 수도 있는지) 호출자가 알아야 다시 보내지 않고 알릴 수 있다
 *   (docs/chromite/swing-data-transfer.md "연결이 끊긴 넣기")
 * - 2026-12-27 Chromite: {@link #FEATURE_DATA_INHERITED_ROWS}. 기본 키가 가리키는 행이 하나가 아닐 수 있는 테이블을 저장 엔진이 문장 없이
 *   알아야 한다 (작업 820, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-27 Chromite: {@link ExecuteBatch#takeAppliedStatistics}. 실패한 실행에서 들어가 남은 행을 호출자가 셀 수 있도록
 *   (작업 921, docs/chromite/swing-data-transfer.md "넣은 행의 수")
 * - 2026-12-28 Chromite: {@link #canRollBackRows}, {@link #isRowChangeReplaced}. 저장 엔진이 드라이버를 모른 채, 한 행의 저장이 여러 행을 바꾸었는지를
 *   행 수로 보아도 되는지와 되돌릴 수 있는지를 알아야 한다 (작업 1032, docs/chromite/swing-grid-editing.md "여러 행을 바꾼 저장")
 * - 2026-12-28 Chromite: 넘기는 곳이 없던 {@code OPTION_USE_CURRENT_DIALECT_SETTINGS}를 지움. SQL 내보내기가 늘 방언에 묻는다
 *   (작업 1065, docs/chromite/swing-data-transfer.md "SQL 내보내기의 문장당 행 수")
 * - 2026-12-29 Chromite: {@link #OPTION_WRITE_NULLS}. 데이터 옮기기의 NULL은 원본의 값인데 INSERT에서 빠져 대상 열의 기본값이 저장되었다
 *   (작업 1191, docs/chromite/swing-data-transfer.md "기본값이 있는 열의 NULL")
 */
public interface DBSDataManipulator extends DBSDataContainer {

    String FEATURE_DATA_INSERT = "data.insert";
    String FEATURE_DATA_UPDATE = "data.update";
    String FEATURE_DATA_DELETE = "data.delete";
    String FEATURE_DATA_TRUNCATE = "data.truncate";
    /** Saving a row can change other rows (for example, spreadsheet formulas). Reload the full result after saving. */
    String FEATURE_DATA_REFRESH_AFTER_UPDATE = "data.refresh.after.update";
    /** Statements on the table also reach rows of tables that inherit from it, which its primary key does not cover (PostgreSQL INHERITS). */
    String FEATURE_DATA_INHERITED_ROWS = "data.inherited.rows";

    String INSERT_NONE_METHOD = "<None>";

    String OPTION_USE_MULTI_INSERT = "data.manipulate.useMultiInsert";//$NON-NLS-1$
    String OPTION_MULTI_INSERT_BATCH_SIZE = "data.manipulate.multiInsertBatchSize";//$NON-NLS-1$
    String OPTION_SKIP_BIND_VALUES = "data.manipulate.skipBindValues";//$NON-NLS-1$
    String OPTION_DISABLE_BATCHES = "data.manipulate.disableBatches";//$NON-NLS-1$
    String OPTION_INSERT_REPLACE_METHOD = "data.manipulate.insertReplaceMethod";//$NON-NLS-1$
    /**
     * Boolean option of {@link ExecuteBatch#execute} for inserted rows: NULL is a value to store. Without it, an INSERT leaves
     * out the columns that are NULL and the server puts their defaults there.
     */
    String OPTION_WRITE_NULLS = "data.manipulate.writeNulls";//$NON-NLS-1$

    interface ExecuteBatch extends AutoCloseable {
        @NotNull
        ExecuteBatch add(@NotNull Object[] attributeValues) throws DBCException;

        @NotNull
        DBCStatistics execute(@NotNull DBCSession session, @NotNull Map<String, Object> options) throws DBException;

        void generatePersistActions(
            @NotNull DBCSession session,
            @NotNull List<DBEPersistAction> actions,
            @NotNull Map<String, Object> options
        ) throws DBException;

        /**
         * After {@link #execute} failed: drops the rows that failed (the failing row, or the rows of the failing JDBC batch)
         * and the rows the failed execution already executed. The rows it did not reach stay for the next execution.
         * Without this call the next execution goes on from the failed row (Retry).
         */
        default void skipFailedRows() {
        }

        /**
         * After {@link #execute} failed and the session's transaction was then rolled back (the error recovery, or back to a
         * savepoint set before the execution): the rows the failed execution already executed are gone, so the next
         * execution runs them again.
         */
        default void restoreAppliedRows() {
        }

        /**
         * The rows held: added and not executed yet, including the rows a failed {@link #execute} kept (they start with
         * its {@link #getAppliedRowCount} executed rows and its {@link #getFailedRowCount} failed rows).
         */
        default int getRowCount() {
            return 0;
        }

        /**
         * After {@link #execute} failed: how many of the held rows, from the first, it executed before the failure.
         */
        default int getAppliedRowCount() {
            return 0;
        }

        /**
         * After {@link #execute} failed: how many rows right after the applied ones it failed on. More than one when the
         * failing statement carried several rows (a JDBC batch, a multi-row INSERT): without a transaction to undo
         * them, some of these rows may be written and others not.
         */
        default int getFailedRowCount() {
            return 0;
        }

        /**
         * After {@link #execute} failed: what that execution counted for the rows it executed before the failure. The error took
         * the place of its result, but without a transaction to undo them the rows stay. Given once, and empty after
         * {@link #restoreAppliedRows}.
         */
        @NotNull
        default DBCStatistics takeAppliedStatistics() {
            return new DBCStatistics();
        }

        void close();
    }

    @NotNull
    ExecuteBatch insertData(
        @NotNull DBCSession session,
        @NotNull DBSAttributeBase[] attributes,
        @Nullable DBDDataReceiver keysReceiver,
        @NotNull DBCExecutionSource source,
        @NotNull Map<String, Object> options)
        throws DBException;

    @NotNull
    ExecuteBatch updateData(
        @NotNull DBCSession session,
        @NotNull DBSAttributeBase[] updateAttributes,
        @NotNull DBSAttributeBase[] keyAttributes,
        @Nullable DBDDataReceiver keysReceiver,
        @NotNull DBCExecutionSource source)
        throws DBException;

    @NotNull
    ExecuteBatch deleteData(
        @NotNull DBCSession session,
        @NotNull DBSAttributeBase[] keyAttributes,
        @NotNull DBCExecutionSource source)
        throws DBException;

    @NotNull
    DBCStatistics truncateData(
        @NotNull DBCSession session,
        @NotNull DBCExecutionSource source)
        throws DBException;

    /**
     * Whether a rollback undoes changed rows of the table. Not so for a table whose storage has no transactions in a
     * database that has them (MySQL MyISAM), and not when it is not known: the rollback of such a table reports no error.
     */
    default boolean canRollBackRows(@NotNull DBRProgressMonitor monitor) throws DBException {
        return true;
    }

    /**
     * Whether the server may run other statements in place of one that changes rows of the table (PostgreSQL rules), so that
     * the count of changed rows is theirs.
     */
    default boolean isRowChangeReplaced(@NotNull DBRProgressMonitor monitor) throws DBException {
        return false;
    }

}
