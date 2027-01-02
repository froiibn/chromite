/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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

package com.seizia.chromite.model.exec;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPAutoCloser;
import com.seizia.chromite.model.DBPCloseableObject;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.runtime.DBRBlockingObject;

/**
 * DBCStatement
 *
 * 변경 이력:
 * - 2027-01-02 {@link #getRecordedQueryString} (작업 1475, docs/chromite/model-fixes.md "함수 안을 자르던 행 수 제한")
 */
public interface DBCStatement extends DBPObject, DBRBlockingObject, DBPCloseableObject, DBPAutoCloser {

    /**
     * Statement's context
     * @return context
     */
    @NotNull
    DBCSession getSession();

    /**
     * Statement's query string.
     * @return query string
     */
    @Nullable
    String getQueryString();

    /**
     * The text that the query history has: {@link #getQueryString} without a row limit that only the application needs.
     */
    @Nullable
    default String getRecordedQueryString() {
        return getQueryString();
    }

    /**
     * Statement source.
     * In most cases it is some DBSDataContainer (e.g. table). Also it could be SQL editor.
     * @return data container or null
     */
    @Nullable
    DBCExecutionSource getStatementSource();

    /**
     * Sets statement data source
     * @param source data source object
     */
    void setStatementSource(@Nullable DBCExecutionSource source);

    /**
     * Executes statement
     * @return true if statement returned result set, false otherwise
     * @throws DBCException on error
     */
    boolean executeStatement() throws DBCException;

    /**
     * Adds statement to execution batch (if supported)
     * @throws DBCException on error
     */
    default void addToBatch() throws DBCException {
        throw new DBCFeatureNotSupportedException("Statement batches are not supported");
    }

    /**
     * Executes batch of statements
     *
     * @throws DBCException on error
     */
    default long[] executeStatementBatch() throws DBCException {
        throw new DBCFeatureNotSupportedException("Statement batches are not supported");
    }

    /**
     * Returns result set. Valid only on after {@link #executeStatement} invocation.
     * @return result set or null
     * @throws DBCException on error
     */
    @Nullable
    DBCResultSet openResultSet() throws DBCException;

    /**
     * Returns result set with generated key values. Valid only on after {@link #executeStatement} invocation.
     * @return result set or null
     * @throws DBCException on error
     */
    @Nullable
    default DBCResultSet openGeneratedKeysResultSet() throws DBCException {
        throw new DBCFeatureNotSupportedException("Generated keys reading not supported");
    }

    /**
     * Returns number of rows updated by this statement executed.
     * @return number of row updated
     * @throws DBCException on error
     */
    long getUpdateRowCount() throws DBCException;

    /**
     * The rows the executed statement itself changed. A database that sends the counts of the statement's triggers first
     * reads on to its own here; asked once per execution, after the generated keys.
     *
     * @param firstCount what {@link #getUpdateRowCount} told after the execution
     * @return the count, below zero when it is not known
     * @throws DBCException also when a trigger failed after its first count: the statement failed then
     */
    default long readOwnUpdateCount(long firstCount) throws DBCException {
        return firstCount;
    }

    /**
     * Whether {@link #readOwnUpdateCount} reads all answers of the execution, and so meets every error among them.
     */
    default boolean isEveryAnswerRead() {
        return false;
    }

    /**
     * Checks whether there are additional results (result set or update count).
     * Moves statement to the next result set if it presents.
     */
    boolean nextResults() throws DBCException;

    /**
     * Sets statement result set limitations
     * @param offset first row index
     * @param limit maximum number of rows
     * @throws DBCException on error
     */
    void setLimit(long offset, long limit) throws DBCException;

    /**
     * Returns warnings if any.
     * Also clears these warnings - immediate second invocation won't return any warnings.
     */
    @Nullable
    Throwable[] getStatementWarnings() throws DBCException;

    /**
     * Sets statement execution timeout (in seconds)
     */
    void setStatementTimeout(int timeout) throws DBCException;

    void setResultsFetchSize(int fetchSize) throws DBCException;

    default boolean isStatementClosed() throws DBCException {
        return false;
    }

    void close() throws DBException;
}
