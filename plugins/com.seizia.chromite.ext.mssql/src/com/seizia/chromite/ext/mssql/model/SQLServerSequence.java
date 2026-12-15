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
package com.seizia.chromite.ext.mssql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSSequence;

/**
 * SQLServerSequence
 *
 * 설계: ALTER SEQUENCE가 바꿀 수 있는 값(증분, 최소값, 최대값, 순환, 캐시, 다시 시작 값)은 {@code updatable} 속성이라 Properties 창과
 * Object Details 속성 탭에서 고친다. 문장은 {@code SQLServerSequenceManager}가 바뀐 속성의 절만으로 만든다.
 * 시작 값은 따로 바꾸는 절이 없고 {@code RESTART WITH}가 바꾸므로(서버가 {@code sys.sequences.start_value}와 {@code current_value}를 그 값으로 둠)
 * 시작 값을 고치면 시퀀스가 그 값에서 다시 시작한다. 캐시는 Oracle 모델처럼 한 속성이다: 0은 {@code NO CACHE}, 빈 값은 서버 기본 크기의
 * {@code CACHE}({@code is_cached} 1, {@code cache_size} NULL), 그 밖의 수는 {@code CACHE n}.
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 시작 값·순환·캐시를 읽고, 증분·최소값·최대값·시작 값·순환·캐시를 고칠 수 있게 함
 *   (앱 변경 400 P16, docs/chromite/swing-object-properties.md "SQL Server·MariaDB 시퀀스")
 */
public class SQLServerSequence implements DBSSequence, DBPQualifiedObject
{
    private SQLServerSchema schema;
    private long objectId;
    private String name;
    private String description;
    private Number lastValue;
    private Number minValue;
    private Number maxValue;
    private Number incrementBy;
    private Number startValue;
    private boolean cycle;
    private Number cacheSize;
    private boolean persisted;

    public SQLServerSequence(
        SQLServerSchema schema,
        long objectId,
        String name,
        Number lastValue,
        Number minValue,
        Number maxValue,
        Number incrementBy,
        Number startValue,
        boolean cycle,
        boolean cached,
        @Nullable Integer cacheSize,
        boolean persisted
    ) {
        this.schema = schema;
        this.name = name;
        this.objectId = objectId;
        this.description = description;
        this.lastValue = lastValue;
        this.minValue = minValue;
        this.maxValue = maxValue;
        this.incrementBy = incrementBy;
        this.startValue = startValue;
        this.cycle = cycle;
        // 0 stands for NO CACHE, no value for the server's default cache size
        this.cacheSize = cached ? cacheSize : Integer.valueOf(0);

        this.persisted = persisted;
    }

    @NotNull
    @Override
    @Property(viewable = true, order = 1)
    public String getName() {
        return name;
    }

    @Override
    public boolean isPersisted() {
        return true;
    }

    @Nullable
    @Override
    @Property(viewable = true, length = PropertyLength.MULTILINE, order = 10)
    public String getDescription() {
        return description;
    }

    @Nullable
    @Override
    public DBSObject getParentObject() {
        return schema;
    }

    @NotNull
    @Override
    public SQLServerDataSource getDataSource() {
        return schema.getDataSource();
    }

    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        if (!SQLServerUtils.supportsCrossDatabaseQueries(getDataSource())) {
            return DBUtils.getFullQualifiedName(getDataSource(), schema, this);
        }
        return DBUtils.getFullQualifiedName(getDataSource(),
            schema.getDatabase(),
            schema,
            this);
    }

    @Override
    @Property(viewable = true, order = 2)
    public Number getLastValue() {
        return lastValue;
    }

    public void setLastValue(Number lastValue) {
        this.lastValue = lastValue;
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 3)
    public Number getMinValue() {
        return minValue;
    }

    public void setMinValue(Number minValue) {
        this.minValue = minValue;
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 4)
    public Number getMaxValue() {
        return maxValue;
    }

    public void setMaxValue(Number maxValue) {
        this.maxValue = maxValue;
    }

    @Override
    @Property(viewable = true, editable = true, updatable = true, order = 5)
    public Number getIncrementBy() {
        return incrementBy;
    }

    public void setIncrementBy(Number incrementBy) {
        this.incrementBy = incrementBy;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 6)
    public Number getStartValue() {
        return startValue;
    }

    public void setStartValue(Number startValue) {
        this.startValue = startValue;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 7)
    public boolean isCycle() {
        return cycle;
    }

    public void setCycle(boolean cycle) {
        this.cycle = cycle;
    }

    @Nullable
    @Property(viewable = true, editable = true, updatable = true, order = 8)
    public Number getCacheSize() {
        return cacheSize;
    }

    public void setCacheSize(@Nullable Number cacheSize) {
        this.cacheSize = cacheSize;
    }

    /**
     * The schema-qualified name: ALTER SEQUENCE takes no database name (Msg 166), so the statement runs in the
     * sequence's database.
     */
    @NotNull
    public String getSchemaQualifiedName() {
        return DBUtils.getFullQualifiedName(getDataSource(), schema, this);
    }

    public SQLServerSchema getSchema() {
        return schema;
    }

}
