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
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.IPropertyValueValidator;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSTypeDescriptor;
import com.seizia.chromite.model.struct.DBSTypedObjectEx2;
import com.seizia.chromite.model.struct.rdb.DBSSequence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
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
 * 설계: 데이터베이스에 있는 시퀀스의 DDL은 {@code START WITH <LAST_NUMBER>}로 시작한다. Oracle 자신의 DDL
 * ({@code DBMS_METADATA.GET_DDL('SEQUENCE')})과 같은 값이다. 딕셔너리는 처음 {@code START WITH}를 두지 않고, {@code LAST_NUMBER}는 아직 내지 않은 값
 * (캐시를 쓰면 캐시에 받아 둔 값들 다음)이라 그 DDL로 다시 만든 시퀀스는 이미 낸 값을 다시 내지 않는다(데이터를 옮긴 뒤 키가 겹치지 않음). 시퀀스는 쓸 때마다
 * 값이 바뀌므로 정의를 만들 때마다 {@code LAST_NUMBER}를 서버에서 다시 읽는다(목록을 읽은 때의 값이면 그 뒤에 나간 값을 다시 냄). 새 시퀀스
 * (만들기)는 그 값이 없어 전처럼 {@code START WITH}를 쓰지 않는다(Oracle은 MINVALUE에서, 내림차순은 MAXVALUE에서 시작).
 *
 * 설계: {@code KEEP}·{@code SCALE}({@code EXTEND})·{@code SESSION}은 Oracle 자신의 DDL(DBMS_METADATA의 시퀀스 스타일시트)과 같이 늘 켜짐·꺼짐을
 * 모두 쓴다({@code NOKEEP}·{@code NOSCALE}·{@code GLOBAL}). 쓰지 않으면 다시 만든 시퀀스가 기본값이 되어 {@code SCALE} 시퀀스는 다른 모양의 값을,
 * {@code SESSION} 시퀀스는 세션 사이에 이어지는 값을 낸다. 값은 시퀀스 목록({@code s.*})에 그 열이 있을 때만 읽고, 없는 서버(그 절이 없는 옛 버전)에서는
 * null이라 절을 쓰지 않고 속성도 보이지 않는다. {@code SHARD}는 쓰지 않는다: DBMS_METADATA도 기본으로 쓰지 않고, 샤딩 DDL이 꺼진 곳에서는
 * {@code SHARD}·{@code NOSHARD} 모두 ORA-02511로 거절된다.
 *
 * 변경 이력:
 * - 2026-11-08 ALTER SEQUENCE는 바뀐 절만 적음(전에는 MINVALUE·MAXVALUE·CYCLE·CACHE·ORDER를 늘 다시 적어 ORA-04007),
 *   CREATE와 ALTER 문을 나눔 (docs/chromite/model-fixes.md "Oracle ALTER SEQUENCE")
 * - 2026-12-06 IDENTITY 열의 시스템 시퀀스에 그 열을 적음({@link #getIdentityOf()}) (docs/chromite/schema-compare.md
 *   "Oracle IDENTITY와 PostgreSQL 소유 시퀀스")
 * - 2026-12-20 데이터베이스에 있는 시퀀스의 DDL에 {@code START WITH <LAST_NUMBER>}를 씀(정의를 만들 때 서버에서 다시 읽음). 전에는 그 절이
 *   없어 DDL로 다시 만든 시퀀스가 처음 값에서 시작했고, 옮긴 데이터 뒤에 넣는 행이 키 중복(ORA-00001)으로 실패했다
 *   (결함 555, docs/chromite/model-fixes.md "Oracle 시퀀스 DDL의 START WITH")
 * - 2026-12-20 DDL에 {@code KEEP}·{@code SCALE}({@code EXTEND})·{@code SESSION}을 씀(서버에 그 열이 있을 때만), 그 속성을 Properties에서 보고
 *   바꿈(ALTER는 바뀐 절만). 전에는 DDL로 다시 만든 시퀀스가 {@code NOKEEP}·{@code NOSCALE}·{@code GLOBAL}이 되었다
 *   (결함 557, docs/chromite/model-fixes.md "Oracle 시퀀스 DDL의 KEEP·SCALE·SESSION")
 */
public class OracleSequence extends OracleSchemaObject implements DBSSequence, DBPScriptObject, DBSTypedObjectEx2 {

    // Ids of the updatable properties (the getter names without get/is), as the property commands record them
    private static final String PROP_INCREMENT_BY = "incrementBy"; //$NON-NLS-1$
    private static final String PROP_MIN_VALUE = "minValue"; //$NON-NLS-1$
    private static final String PROP_MAX_VALUE = "maxValue"; //$NON-NLS-1$
    private static final String PROP_CYCLE = "cycle"; //$NON-NLS-1$
    private static final String PROP_CACHE_SIZE = "cacheSize"; //$NON-NLS-1$
    private static final String PROP_ORDER = "order"; //$NON-NLS-1$
    private static final String PROP_KEEP = "keep"; //$NON-NLS-1$
    private static final String PROP_SCALE = "scale"; //$NON-NLS-1$
    private static final String PROP_EXTEND = "extend"; //$NON-NLS-1$
    private static final String PROP_SESSION = "session"; //$NON-NLS-1$

    private BigDecimal minValue;
    private BigDecimal maxValue;
    private long incrementBy;
    private long cacheSize;
    private BigDecimal lastValue;
    private boolean flagCycle;
    private boolean flagOrder;
    // Null where the server's sequence list has no such column (and a new sequence): no clause, no property
    @Nullable
    private Boolean flagKeep;
    @Nullable
    private Boolean flagScale;
    @Nullable
    private Boolean flagExtend;
    @Nullable
    private Boolean flagSession;
    @Nullable
    private String identityOf;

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

    public OracleSequence(OracleSchema schema, ResultSet dbResult) throws SQLException
    {
        super(schema, JDBCUtils.safeGetString(dbResult, "SEQUENCE_NAME"), true);
        this.minValue = JDBCUtils.safeGetBigDecimal(dbResult, "MIN_VALUE");
        this.maxValue = JDBCUtils.safeGetBigDecimal(dbResult, "MAX_VALUE");
        this.incrementBy = JDBCUtils.safeGetLong(dbResult, "INCREMENT_BY");
        this.cacheSize = JDBCUtils.safeGetLong(dbResult, "CACHE_SIZE");
        this.lastValue = JDBCUtils.safeGetBigDecimal(dbResult, "LAST_NUMBER");
        this.flagCycle = JDBCUtils.safeGetBoolean(dbResult, "CYCLE_FLAG", OracleConstants.RESULT_YES_VALUE);
        this.flagOrder = JDBCUtils.safeGetBoolean(dbResult, "ORDER_FLAG", OracleConstants.RESULT_YES_VALUE);
        this.flagKeep = readFlag(dbResult, "KEEP_VALUE");
        this.flagScale = readFlag(dbResult, "SCALE_FLAG");
        this.flagExtend = readFlag(dbResult, "EXTEND_FLAG");
        this.flagSession = readFlag(dbResult, "SESSION_FLAG");
        this.identityOf = JDBCUtils.safeGetString(dbResult, OracleConstants.COLUMN_IDENTITY_OF);
    }

    /**
     * A Y/N column of the sequence list ({@code s.*}), or null when the server's dictionary view has no such column: the
     * clause it stands for does not exist there (DBMS_METADATA writes KEEP and SESSION from 12.1 on, SCALE from 12.2 on).
     */
    @Nullable
    private static Boolean readFlag(@NotNull ResultSet dbResult, @NotNull String column) throws SQLException {
        ResultSetMetaData metaData = dbResult.getMetaData();
        for (int i = 1; i <= metaData.getColumnCount(); i++) {
            if (column.equalsIgnoreCase(metaData.getColumnLabel(i))) {
                return OracleConstants.RESULT_YES_VALUE.equals(dbResult.getString(i));
            }
        }
        return null;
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

    @Nullable
    @Property(updatable = true, visibleIf = KeepVisibility.class, order = 10)
    public Boolean getKeep() {
        return flagKeep;
    }

    public void setKeep(@Nullable Boolean keep) {
        this.flagKeep = keep;
    }

    @Nullable
    @Property(updatable = true, visibleIf = ScaleVisibility.class, order = 11)
    public Boolean getScale() {
        return flagScale;
    }

    public void setScale(@Nullable Boolean scale) {
        this.flagScale = scale;
    }

    /**
     * EXTEND of a scalable sequence (Oracle writes and keeps it only with SCALE: NOSCALE clears it).
     */
    @Nullable
    @Property(updatable = true, visibleIf = ExtendVisibility.class, order = 12)
    public Boolean getExtend() {
        return flagExtend;
    }

    public void setExtend(@Nullable Boolean extend) {
        this.flagExtend = extend;
    }

    @Nullable
    @Property(updatable = true, visibleIf = SessionVisibility.class, order = 13)
    public Boolean getSession() {
        return flagSession;
    }

    public void setSession(@Nullable Boolean session) {
        this.flagSession = session;
    }

    /**
     * CREATE SEQUENCE with every clause (new sequences and the DDL view). A sequence of the database starts with its last
     * number ({@code LAST_NUMBER}), as Oracle's own DDL writes it, so that the sequence made from it does not give again the
     * values already given; a new one has no last number and starts where Oracle starts it.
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
        if (isPersisted() && getLastValue() != null) {
            sb.append("START WITH ").append(getLastValue().toPlainString()).append(" ");
        }
        appendCycle(sb);
        appendCache(sb);
        appendOrder(sb);
        appendKeep(sb);
        appendScale(sb);
        appendSession(sb);

        return sb.toString();
    }

    /**
     * ALTER SEQUENCE with the clauses of the changed properties only, or {@code null} when none of them has a clause
     * here (the last value has no ALTER clause here). A change of EXTEND writes it with SCALE, the only place Oracle takes it.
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
        if (changed.test(PROP_KEEP)) {
            appendKeep(clauses);
        }
        if (changed.test(PROP_SCALE) || changed.test(PROP_EXTEND)) {
            appendScale(clauses);
        }
        if (changed.test(PROP_SESSION)) {
            appendSession(clauses);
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

    private void appendKeep(@NotNull StringBuilder sb) {
        if (flagKeep != null) {
            sb.append(flagKeep ? "KEEP " : "NOKEEP ");
        }
    }

    private void appendScale(@NotNull StringBuilder sb) {
        if (flagScale != null) {
            // As DBMS_METADATA: EXTEND or NOEXTEND only after SCALE (NOSCALE EXTEND is ORA-64600)
            sb.append(!flagScale ? "NOSCALE " : Boolean.TRUE.equals(flagExtend) ? "SCALE EXTEND " : "SCALE NOEXTEND ");
        }
    }

    private void appendSession(@NotNull StringBuilder sb) {
        if (flagSession != null) {
            sb.append(flagSession ? "SESSION " : "GLOBAL ");
        }
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        if (isPersisted()) {
            // Every NEXTVAL moves the last number: the one read with the sequence list would give values already given
            readLastValue(monitor);
        }
        return buildStatement();
    }

    /**
     * Reads the sequence's current {@code LAST_NUMBER} from the same dictionary view as the sequence list.
     *
     * @throws DBException if it cannot be read or the sequence no longer exists
     */
    private void readLastValue(@NotNull DBRProgressMonitor monitor) throws DBException {
        OracleDataSource dataSource = getDataSource();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read sequence last number");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT LAST_NUMBER FROM " + OracleUtils.getAdminAllViewPrefix(monitor, dataSource, "SEQUENCES") +
                     " WHERE SEQUENCE_OWNER=? AND SEQUENCE_NAME=?"))
        {
            dbStat.setString(1, getSchema().getName());
            dbStat.setString(2, getName());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (!dbResult.next()) {
                    throw new DBException("Sequence " + getFullyQualifiedName(DBPEvaluationContext.DDL) + " not found");
                }
                lastValue = dbResult.getBigDecimal(1);
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, dataSource);
        }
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

    // The flag properties show where the server has the flag (see readFlag), EXTEND only with SCALE

    public static class KeepVisibility implements IPropertyValueValidator<OracleSequence, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleSequence object, @Nullable Object value) {
            return object.flagKeep != null;
        }
    }

    public static class ScaleVisibility implements IPropertyValueValidator<OracleSequence, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleSequence object, @Nullable Object value) {
            return object.flagScale != null;
        }
    }

    public static class ExtendVisibility implements IPropertyValueValidator<OracleSequence, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleSequence object, @Nullable Object value) {
            return Boolean.TRUE.equals(object.flagScale) && object.flagExtend != null;
        }
    }

    public static class SessionVisibility implements IPropertyValueValidator<OracleSequence, Object> {
        @Override
        public boolean isValidValue(@NotNull OracleSequence object, @Nullable Object value) {
            return object.flagSession != null;
        }
    }

}
