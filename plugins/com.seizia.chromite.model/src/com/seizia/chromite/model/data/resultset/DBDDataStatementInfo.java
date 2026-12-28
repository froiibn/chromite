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
package com.seizia.chromite.model.data.resultset;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityConstraint;

import java.util.ArrayList;
import java.util.List;

/**
 * One statement of a result set save and the values it runs with.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 자식 행 삭제 표시({@link #isCascade})와 스크립트의 주석 줄({@link #getScriptComment}) (P41, docs/chromite/swing-grid-editing.md
 *   "자식 행과 함께 지우기")
 * - 2026-12-27 키가 한 행을 가리키는지 확인할 문 표시({@link #isKeyChecked}) (작업 798, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-27 {@link #isKeyChecked} 설명: 상속하는 테이블이 있는 테이블의 기본 키도 확인함 (작업 820)
 * - 2026-12-27 {@link #isKeyChecked} 설명: 값이 NULL이거나 DB가 한 행을 보장하지 않는 기본 키도 확인함 (작업 828)
 * - 2026-12-27 실행했는지 대신 저장된 것으로 아는지를 남김({@link Result}). 아무 행도 바꾸지 않은 문장도 실행된 것이라 저장으로 보였다
 *   (작업 930, docs/chromite/swing-grid-editing.md "행을 바꾸지 못한 저장")
 * - 2026-12-28 여러 행을 지우는 것이 맞는 문장을 표시함({@link #isForSeveralRows}) (작업 1032, 같은 문서 "여러 행을 바꾼 저장")
 * - 2026-12-29 INSERT가 싣는 NULL이 사용자의 값인지를 표시함({@link #isNullsWritten}) (작업 1194, 같은 문서 "새 행의 NULL")
 */
public class DBDDataStatementInfo {

    /**
     * What is known of the row of a statement that ran without an error.
     */
    public enum Result {
        SAVED,
        /** The database does not have the change. */
        NOT_SAVED,
        /** Neither is known. */
        UNKNOWN
    }

    protected final List<DBDAttributeValue> updateAttributes = new ArrayList<>();
    protected final List<DBDAttributeValue> keyAttributes = new ArrayList<>();
    protected final DBSEntity entity;
    private final List<DBDAttributeValue> loadedAttributes = new ArrayList<>();
    @Nullable
    private Result result;
    private long changedRows = -1;
    private boolean countMisleading;
    private boolean replaceable;
    private boolean keysRequired;
    private boolean cascade;
    private boolean keyChecked;
    private boolean forSeveralRows;
    private boolean nullsWritten;
    @Nullable
    private String scriptComment;

    public DBDDataStatementInfo(@NotNull DBSEntity entity) {
        this.entity = entity;
    }

    @NotNull
    public DBSEntity getEntity() {
        return entity;
    }

    @NotNull
    public List<DBDAttributeValue> getUpdateAttributes() {
        return updateAttributes;
    }

    @NotNull
    public List<DBDAttributeValue> getKeyAttributes() {
        return keyAttributes;
    }

    /**
     * The changed attributes of an UPDATE with the values that the result set had loaded.
     */
    @NotNull
    public List<DBDAttributeValue> getLoadedAttributes() {
        return loadedAttributes;
    }

    /**
     * The statement ran and its change is known to be in the database (in the open transaction of the save).
     */
    public boolean isExecuted() {
        return result == Result.SAVED;
    }

    /**
     * Null when the statement did not run or failed.
     */
    @Nullable
    public Result getResult() {
        return result;
    }

    /**
     * Rows the statement changed as the driver told them, zero when it is known that the row was not changed, below zero when
     * not known.
     */
    public long getChangedRows() {
        return changedRows;
    }

    void setResult(@Nullable Result result, long changedRows) {
        this.result = result;
        this.changedRows = result == Result.NOT_SAVED ? 0 : changedRows;
    }

    /**
     * A count of changed rows does not prove that the row was changed: the entity is a view or has triggers, and an INSTEAD OF
     * trigger may do nothing.
     */
    public boolean isCountMisleading() {
        return countMisleading;
    }

    void setCountMisleading(boolean countMisleading) {
        this.countMisleading = countMisleading;
    }

    /**
     * An INSTEAD OF trigger may run in place of the statement.
     */
    public boolean isReplaceable() {
        return replaceable;
    }

    void setReplaceable(boolean replaceable) {
        this.replaceable = replaceable;
    }

    public boolean needKeys() {
        if (keysRequired) {
            return true;
        }
        for (DBDAttributeValue col : keyAttributes) {
            if (col.getAttribute().isAutoGenerated() && DBUtils.isNullValue(col.getValue())) {
                return true;
            }
        }
        return false;
    }

    public void setKeysRequired(boolean keysRequired) {
        this.keysRequired = keysRequired;
    }

    /**
     * The statement deletes a child row of the deleted row it belongs to (delete cascade), not that row itself.
     */
    public boolean isCascade() {
        return cascade;
    }

    public void setCascade(boolean cascade) {
        this.cascade = cascade;
    }

    /**
     * The key attributes are a unique key other than the primary key, or a primary key that may match several rows: the table
     * has rows it does not cover ({@link DBSDataManipulator#FEATURE_DATA_INHERITED_ROWS}), the database does not hold it for one
     * row ({@link DBSEntityConstraint#canMatchSeveralRows}) or a value is NULL. The rows it matches are counted before the
     * statement runs.
     */
    public boolean isKeyChecked() {
        return keyChecked;
    }

    public void setKeyChecked(boolean keyChecked) {
        this.keyChecked = keyChecked;
    }

    /**
     * The statement deletes child rows of a table without a key, all of them at once by the columns of the foreign key.
     */
    public boolean isForSeveralRows() {
        return forSeveralRows;
    }

    public void setForSeveralRows(boolean forSeveralRows) {
        this.forSeveralRows = forSeveralRows;
    }

    /**
     * The NULLs of an INSERT are values of the new row ({@link DBSDataManipulator#OPTION_WRITE_NULLS}); the columns without a
     * value are not among its attributes.
     */
    public boolean isNullsWritten() {
        return nullsWritten;
    }

    public void setNullsWritten(boolean nullsWritten) {
        this.nullsWritten = nullsWritten;
    }

    /**
     * The comment line written before the statement in a generated script, or null.
     */
    @Nullable
    public String getScriptComment() {
        return scriptComment;
    }

    public void setScriptComment(@Nullable String scriptComment) {
        this.scriptComment = scriptComment;
    }

}
