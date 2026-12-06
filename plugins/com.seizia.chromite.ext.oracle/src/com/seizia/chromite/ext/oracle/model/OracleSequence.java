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
package com.seizia.chromite.ext.oracle.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypeDescriptor;
import com.seizia.chromite.model.struct.DBSTypedObjectEx2;
import com.seizia.chromite.model.struct.rdb.DBSSequence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Oracle sequence
 *
 * 설계: CREATE는 모든 절을 적고({@link #buildStatement()}), ALTER는 바뀐 속성의 절만 적는다({@link #buildAlterStatement}).
 * Oracle은 ALTER SEQUENCE의 절마다 지금 값과 맞는지 검사하므로 바꾸지 않은 절을 다시 적으면 실패할 수 있다(23ai에서 한 번도 쓰지 않은
 * 시퀀스의 MINVALUE를 다시 적으면 ORA-04007).
 *
 * 설계: IDENTITY 열마다 Oracle이 만드는 시스템 시퀀스({@code ISEQ$$_n})는 그 열 정의의 일부다. 이름으로 만들거나 지울 수 없고
 * (ORA-32794) 열을 만들면 따라 생긴다. {@link #getIdentityOf()}가 그 열을 알려 주어, 시퀀스를 따로 다루는 기능(스키마 비교)이
 * 그것을 독립된 객체로 내놓지 않게 한다. 탐색기에는 그대로 보인다(값을 볼 수 있음).
 *
 * 변경 이력:
 * - 2026-11-08 ALTER SEQUENCE는 바뀐 절만 적음(전에는 MINVALUE·MAXVALUE·CYCLE·CACHE·ORDER를 늘 다시 적어 ORA-04007),
 *   CREATE와 ALTER 문을 나눔 (docs/chromite/model-fixes.md "Oracle ALTER SEQUENCE")
 * - 2026-12-06 IDENTITY 열의 시스템 시퀀스에 그 열을 적음({@link #getIdentityOf()}) (docs/chromite/schema-compare.md
 *   "Oracle IDENTITY와 PostgreSQL 소유 시퀀스")
 */
public class OracleSequence extends OracleSchemaObject implements DBSSequence, DBPScriptObject, DBSTypedObjectEx2 {

    // Ids of the updatable properties (the getter names without get/is), as the property commands record them
    private static final String PROP_INCREMENT_BY = "incrementBy"; //$NON-NLS-1$
    private static final String PROP_MIN_VALUE = "minValue"; //$NON-NLS-1$
    private static final String PROP_MAX_VALUE = "maxValue"; //$NON-NLS-1$
    private static final String PROP_CYCLE = "cycle"; //$NON-NLS-1$
    private static final String PROP_CACHE_SIZE = "cacheSize"; //$NON-NLS-1$
    private static final String PROP_ORDER = "order"; //$NON-NLS-1$

    private BigDecimal minValue;
    private BigDecimal maxValue;
    private long incrementBy;
    private long cacheSize;
    private BigDecimal lastValue;
    private boolean flagCycle;
    private boolean flagOrder;
    @Nullable
    private String identityOf;

    private String sourceText;

    private OracleDataType valueType = null;
    private DBSTypeDescriptor typeDescriptor = null;

    public OracleSequence(OracleSchema schema, String name) {
        super(schema, name, false);
        this.minValue = null;
        this.maxValue = null;
        this.incrementBy = 0;
        this.cacheSize = 0;
        this.lastValue = new BigDecimal(0);
        this.flagCycle = false;
        this.flagOrder = false;
    }

    public OracleSequence(OracleSchema schema, ResultSet dbResult)
    {
        super(schema, JDBCUtils.safeGetString(dbResult, "SEQUENCE_NAME"), true);
        this.minValue = JDBCUtils.safeGetBigDecimal(dbResult, "MIN_VALUE");
        this.maxValue = JDBCUtils.safeGetBigDecimal(dbResult, "MAX_VALUE");
        this.incrementBy = JDBCUtils.safeGetLong(dbResult, "INCREMENT_BY");
        this.cacheSize = JDBCUtils.safeGetLong(dbResult, "CACHE_SIZE");
        this.lastValue = JDBCUtils.safeGetBigDecimal(dbResult, "LAST_NUMBER");
        this.flagCycle = JDBCUtils.safeGetBoolean(dbResult, "CYCLE_FLAG", OracleConstants.RESULT_YES_VALUE);
        this.flagOrder = JDBCUtils.safeGetBoolean(dbResult, "ORDER_FLAG", OracleConstants.RESULT_YES_VALUE);
        this.identityOf = JDBCUtils.safeGetString(dbResult, OracleConstants.COLUMN_IDENTITY_OF);
    }

    public OracleDataType getValueType() {
        if (valueType == null) {
            this.valueType = this.getSchema().getDataSource().getLocalDataType(OracleConstants.TYPE_NUMBER);
        }
        return this.valueType;
    }

    @Nullable
    @Override
    public DBSTypeDescriptor getTypeDescriptor(@NotNull DBRProgressMonitor monitor) {
        if (this.typeDescriptor == null) {
            this.typeDescriptor = new OracleSequenceTypeDescriptor();
        }
        return this.typeDescriptor;
    }

    @NotNull
    @Override
    @Property(viewable = true, editable = true, valueTransformer = DBObjectNameCaseTransformer.class, order = 1)
    public String getName()
    {
        return super.getName();
    }

    @Property(viewable = true, editable = true, updatable = true, order = 2)
    public BigDecimal getLastValue()
    {
        return lastValue;
    }

    public void setLastValue(BigDecimal lastValue) {
        this.lastValue = lastValue;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 3)
    public BigDecimal getMinValue()
    {
        return minValue;
    }

    public void setMinValue(BigDecimal minValue) {
        this.minValue = minValue;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 4)
    public BigDecimal getMaxValue()
    {
        return maxValue;
    }

    public void setMaxValue(BigDecimal maxValue) {
        this.maxValue = maxValue;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 5)
    public Long getIncrementBy()
    {
        return incrementBy;
    }

    public void setIncrementBy(Long incrementBy) {
        this.incrementBy = incrementBy;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 6)
    public long getCacheSize()
    {
        return cacheSize;
    }

    public void setCacheSize(long cacheSize) {
        this.cacheSize = cacheSize;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 7)
    public boolean isCycle()
    {
        return flagCycle;
    }

    public void setCycle(boolean flagCycle) {
        this.flagCycle = flagCycle;
    }

    @Property(viewable = true, editable = true, updatable = true, order = 8)
    public boolean isOrder()
    {
        return flagOrder;
    }

    public void setOrder(boolean flagOrder) {
        this.flagOrder = flagOrder;
    }

    /**
     * The identity column ({@code TABLE.COLUMN}) this system sequence was made for, or null for a sequence of its own.
     */
    @Nullable
    @Property(order = 9)
    public String getIdentityOf() {
        return identityOf;
    }

    /**
     * CREATE SEQUENCE with every clause (new sequences and the DDL view).
     */
    @NotNull
    public String buildStatement() {
        StringBuilder sb = new StringBuilder();
        sb.append("CREATE SEQUENCE ");
        sb.append(getFullyQualifiedName(DBPEvaluationContext.DDL)).append(" ");

        if (getIncrementBy() != null) {
            sb.append("INCREMENT BY ").append(getIncrementBy()).append(" ");
        }
        if (getMinValue() != null) {
            sb.append("MINVALUE ").append(getMinValue()).append(" ");
        }
        if (getMaxValue() != null) {
            sb.append("MAXVALUE ").append(getMaxValue()).append(" ");
        }
        appendCycle(sb);
        appendCache(sb);
        appendOrder(sb);

        return sb.toString();
    }

    /**
     * ALTER SEQUENCE with the clauses of the changed properties only, or {@code null} when none of them has a clause
     * here (the last value is not written by CREATE or ALTER).
     * Oracle validates every clause of the statement against the sequence's current value, so restating an unchanged
     * clause can fail: 23ai rejects the unchanged MINVALUE of a sequence that was never used (ORA-04007).
     *
     * @param changed tells whether the property with this id was changed
     */
    @Nullable
    public String buildAlterStatement(@NotNull Predicate<String> changed) {
        StringBuilder clauses = new StringBuilder();
        if (changed.test(PROP_INCREMENT_BY)) {
            clauses.append("INCREMENT BY ").append(getIncrementBy()).append(" ");
        }
        if (changed.test(PROP_MIN_VALUE)) {
            clauses.append(getMinValue() == null ? "NOMINVALUE " : "MINVALUE " + getMinValue() + " ");
        }
        if (changed.test(PROP_MAX_VALUE)) {
            clauses.append(getMaxValue() == null ? "NOMAXVALUE " : "MAXVALUE " + getMaxValue() + " ");
        }
        if (changed.test(PROP_CYCLE)) {
            appendCycle(clauses);
        }
        if (changed.test(PROP_CACHE_SIZE)) {
            appendCache(clauses);
        }
        if (changed.test(PROP_ORDER)) {
            appendOrder(clauses);
        }
        if (clauses.isEmpty()) {
            return null;
        }
        return "ALTER SEQUENCE " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " " + clauses.toString().trim();
    }

    private void appendCycle(@NotNull StringBuilder sb) {
        sb.append(isCycle() ? "CYCLE " : "NOCYCLE ");
    }

    private void appendCache(@NotNull StringBuilder sb) {
        if (getCacheSize() > 0) {
            sb.append("CACHE ").append(getCacheSize()).append(" ");
        } else {
            sb.append("NOCACHE ");
        }
    }

    private void appendOrder(@NotNull StringBuilder sb) {
        sb.append(isOrder() ? "ORDER " : "NOORDER ");
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (sourceText == null) {
            sourceText = buildStatement();
        }
        return sourceText;
    }

    private class OracleSequenceTypeDescriptor implements DBSTypeDescriptor {
        private final DBSTypeDescriptor valueTypeDescriptor = new DBSTypeDescriptor() {
            @NotNull
            @Override
            public String getTypeName() {
                return OracleSequence.this.getValueType().getName();
            }

            @Nullable
            @Override
            public DBSDataType getUnderlyingType() {
                return OracleSequence.this.getValueType();
            }
        };

        private final List<CompositeMemberInfo> members = List.of(
            new CompositeMemberInfo(OracleConstants.SEQ_CURRVAL, valueTypeDescriptor),
            new CompositeMemberInfo(OracleConstants.SEQ_NEXTVAL, valueTypeDescriptor)
        );

        @NotNull
        @Override
        public Kind getKind() {
            return Kind.COMPOSITE;
        }

        @Override
        public Collection<CompositeMemberInfo> getCompositeMembers(@NotNull DBRProgressMonitor monitor) throws DBException {
            return this.members;
        }

        @Nullable
        @Override
        public DBSTypeDescriptor findCompositeMember(@NotNull DBRProgressMonitor monitor, @NotNull String name) throws DBException {
            return this.members.stream()
                .filter(m -> m.name().equalsIgnoreCase(name))
                .findFirst().map(CompositeMemberInfo::type).orElse(null);
        }

        @NotNull
        @Override
        public String getTypeName() {
            return OracleSequence.this.getName();
        }
    }

}
