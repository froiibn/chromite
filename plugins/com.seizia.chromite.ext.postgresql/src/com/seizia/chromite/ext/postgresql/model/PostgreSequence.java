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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.postgresql.PostgreConstants;
import com.seizia.chromite.ext.postgresql.PostgreUtils;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.struct.RelationalObjectType;
import com.seizia.chromite.model.meta.*;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityType;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectType;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PostgreSequence
 *
 * 설계: identity 열과 serial 열은 자기 시퀀스를 만든다({@code <테이블>_<열>_seq}, pg_depend의 'i'·'a' 의존). 그 시퀀스는 열 정의의
 * 일부라 열을 다시 만들면 따라 생긴다. 따로 만들면 열이 이름이 겹치지 않는 둘째 시퀀스({@code …_seq1})를 만든다.
 * {@link #getIdentityOf}가 그 열을 알려 주어 시퀀스를 따로 다루는 기능(스키마 비교)이 그것을 독립된 객체로 내놓지 않게 한다.
 * 열이 소유한 시퀀스는 열이 그 시퀀스로 serial로 읽힐 때만({@link PostgreAttribute#getSerialSequenceId}) 열의 것으로 본다. 열은 serial로
 * 다시 만들어 같은 열과 시퀀스가 될 때만 serial로 읽힌다: 기본값이 그 시퀀스의 {@code nextval} 그대로, 이름이 {@code <테이블>_<열>_seq},
 * 옵션이 serial의 것. 테이블 이름을 바꾼 뒤, 옵션을 바꾼 뒤처럼 그렇지 않으면 열은 {@code int4 DEFAULT nextval('<시퀀스>')}로 읽히고 다시
 * 만들어도 시퀀스를 만들지 않으므로 시퀀스가 따로 있어야 한다. serial 열이 소유한 다른 시퀀스도 그렇다. 탐색기에는 그대로 보인다.
 * 이 판단은 {@link PostgreServerExtension#supportsSerialSequenceCatalog} 서버 형식에서만 한다. 다른 서버 형식은 전처럼 소유한 열이 serial
 * 형식이면 열의 시퀀스로 본다.
 * DDL은 pg_dump처럼 쓴다. PostgreSQL 10부터 시퀀스에는 형식(smallint·integer·bigint)이 있고 `AS`가 없으면 bigint가 되므로 bigint가 아닐 때
 * `AS`를 쓴다. 서버의 MINVALUE·MAXVALUE·START 기본값은 그 형식과 증분의 부호로 정해지므로, 증분과 START는 늘 쓰고 MINVALUE·MAXVALUE는
 * 그 기본값일 때만 NO MINVALUE·NO MAXVALUE로 쓴다. identity 열의 옵션은 형식 없이 같은 본문({@link #getSequenceBody})을 쓴다.
 * 열이 만들지 않는데 열이 소유한 시퀀스({@code ALTER SEQUENCE … OWNED BY}, 위처럼 serial로 읽히지 않는 열)의 소유는 시퀀스 DDL이 아니라
 * 그 테이블의 DDL이 쓴다({@link #getSequencesOwnedBy}). 시퀀스는 그것을 기본값으로 쓰는 테이블보다 먼저 있어야 하고, 소유는 테이블이 있어야
 * 정할 수 있기 때문이다. pg_dump도 그 테이블을 함께 덤프할 때만, 테이블 뒤에 쓴다.
 *
 * 변경 이력:
 * - 2026-12-06 identity·serial 열이 만드는 시퀀스에 그 열을 적음({@link #getIdentityOf}) (docs/chromite/schema-compare.md
 *   "Oracle IDENTITY와 PostgreSQL 소유 시퀀스")
 * - 2026-12-20 DDL에 `AS 형식`을 쓰고 속성 Data Type으로 보임. 음수 증분·START와 형식의 기본값이 아닌 음수 MINVALUE·MAXVALUE를 씀
 *   (docs/chromite/postgresql-schema-ddl.md, 결함 561)
 * - 2026-12-20 열이 소유하되 만들지 않는 시퀀스를 테이블 쪽에서 읽음({@link #getSequencesOwnedBy}). 테이블 DDL이 그 소유를
 *   {@code ALTER SEQUENCE … OWNED BY}로 써서 스키마 DDL로 다시 만들어도 소유가 남는다(docs/chromite/postgresql-schema-ddl.md, 결함 563)
 * - 2026-12-20 소유한 열이 이 시퀀스로 serial로 읽힐 때만 열의 시퀀스로 봄. 열의 형식만 보아 serial 열이 소유한 다른 시퀀스를 스키마 DDL에서
 *   뺐다. 카탈로그가 같다고 알려진 서버 형식에서만, 다른 서버 형식은 전의 규칙 그대로(docs/chromite/postgresql-schema-ddl.md, 결함 567)
 * - 2026-12-29 값이나 소유한 열을 읽지 못하면 오류. 로그에만 남아 DDL과 스키마 비교가 {@code MINVALUE 0 MAXVALUE 0}을 썼다(작업 1083,
 *   docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-30 Chromite: 주석으로 쓰는 DROP 문은 이름의 줄마다 주석 기호를 붙임 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public class PostgreSequence extends PostgreTableBase implements DBSSequence, DBPQualifiedObject
{
    // pg_depend.deptype of a sequence made by an identity column and of one owned by a column (serial, OWNED BY)
    private static final String DEPENDENCY_IDENTITY = "i"; //$NON-NLS-1$
    private static final String DEPENDENCY_AUTO = "a"; //$NON-NLS-1$

    public static class AdditionalInfo {
        private volatile boolean loaded = false;
        @Nullable
        private String dataType;
        private long startValue;
        private Long lastValue;
        private long minValue;
        private long maxValue;
        private long incrementBy;
        private long cacheValue;
        private boolean isCycled;

        /**
         * smallint, integer or bigint (pg_sequence.seqtypid, PostgreSQL 10+); null where the server does not give it.
         */
        @Nullable
        @Property(viewable = true, order = 9)
        public String getDataType() {
            return dataType;
        }

        @Property(viewable = true, editable = true, updatable = true, order = 10)
        public Long getLastValue() {
            return lastValue;
        }

        public void setLastValue(long lastValue) {
            this.lastValue = lastValue;
        }

        @Property(viewable = true, editable = true, updatable = true, order = 20)
        public long getStartValue() {
            return startValue;
        }

        public void setStartValue(long startValue) {
            this.startValue = startValue;
        }

        @Property(viewable = true, editable = true, updatable = true, order = 21)
        public long getMinValue() {
            return minValue;
        }

        public void setMinValue(long minValue) {
            this.minValue = minValue;
        }

        @Property(viewable = true, editable = true, updatable = true, order = 22)
        public long getMaxValue() {
            return maxValue;
        }

        public void setMaxValue(long maxValue) {
            this.maxValue = maxValue;
        }

        @Property(viewable = true, editable = true, updatable = true, order = 23)
        public long getIncrementBy() {
            return incrementBy;
        }

        public void setIncrementBy(long incrementBy) {
            this.incrementBy = incrementBy;
        }

        @Property(viewable = true, editable = true, updatable = true, order = 24, visibleIf = CacheAndCycleValidator.class)
        public long getCacheValue() {
            return cacheValue;
        }

        public void setCacheValue(long cacheValue) {
            this.cacheValue = cacheValue;
        }

        @Property(viewable = true, editable = true, updatable = true, order = 25, visibleIf = CacheAndCycleValidator.class)
        public boolean isCycled() {
            return isCycled;
        }

        public void setCycled(boolean cycled) {
            isCycled = cycled;
        }

        public void setLoaded(boolean loaded) {
            this.loaded = loaded;
        }
    }

    public static class AdditionalInfoValidator implements IPropertyCacheValidator<PostgreSequence> {
        @Override
        public boolean isPropertyCached(@NotNull PostgreSequence object, @NotNull Object propertyId)
        {
            return object.additionalInfo.loaded;
        }
    }

    public static class IdentityOfValidator implements IPropertyCacheValidator<PostgreSequence> {
        @Override
        public boolean isPropertyCached(@NotNull PostgreSequence object, @NotNull Object propertyId)
        {
            return object.identityOfLoaded;
        }
    }

    private final AdditionalInfo additionalInfo = new AdditionalInfo();
    private volatile boolean identityOfLoaded;
    @Nullable
    private String identityOf;

    public PostgreSequence(PostgreSchema schema, JDBCResultSet dbResult) {
        super(schema, dbResult);
    }

    public PostgreSequence(PostgreSchema catalog) {
        super(catalog);
    }

    @PropertyGroup()
    @LazyProperty(cacheValidator = AdditionalInfoValidator.class)
    public AdditionalInfo getAdditionalInfo(DBRProgressMonitor monitor) throws DBCException
    {
        synchronized (additionalInfo) {
            if (!additionalInfo.loaded) {
                loadAdditionalInfo(monitor);
            }
            return additionalInfo;
        }
    }

    protected AdditionalInfo getAdditionalInfo() {
        return additionalInfo;
    }

    /**
     * @throws DBCException the values could not be read: the zeros they start with would be written as the sequence's options
     */
    protected void loadAdditionalInfo(@NotNull DBRProgressMonitor monitor) throws DBCException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load sequence additional info")) {
            if (getDataSource().isServerVersionAtLeast(10, 0)) {
                try (JDBCPreparedStatement dbSeqStat = session.prepareStatement(
                    "SELECT * from pg_catalog.pg_sequences WHERE schemaname=? AND sequencename=?")) {
                    dbSeqStat.setString(1, getSchema().getName());
                    dbSeqStat.setString(2, getName());
                    try (JDBCResultSet seqResults = dbSeqStat.executeQuery()) {
                        if (seqResults.next()) {
                            additionalInfo.dataType = JDBCUtils.safeGetString(seqResults, "data_type");
                            additionalInfo.startValue = JDBCUtils.safeGetLong(seqResults, "start_value");
                            additionalInfo.lastValue = JDBCUtils.safeGetLongNullable(seqResults, "last_value");
                            additionalInfo.minValue = JDBCUtils.safeGetLong(seqResults, "min_value");
                            additionalInfo.maxValue = JDBCUtils.safeGetLong(seqResults, "max_value");
                            additionalInfo.incrementBy = JDBCUtils.safeGetLong(seqResults, "increment_by");
                            additionalInfo.cacheValue = JDBCUtils.safeGetLong(seqResults, "cache_size");
                            additionalInfo.isCycled = JDBCUtils.safeGetBoolean(seqResults, "cycle");
                        } else if (isPersisted()) {
                            throw new DBCException("Sequence " + getFullyQualifiedName(DBPEvaluationContext.UI) + " not found");
                        }
                    }
                }
            } else {
                try (JDBCPreparedStatement dbSeqStat = session.prepareStatement(
                    "SELECT * from " + getFullyQualifiedName(DBPEvaluationContext.DML))) {
                    try (JDBCResultSet seqResults = dbSeqStat.executeQuery()) {
                        if (seqResults.next()) {
                            additionalInfo.startValue = JDBCUtils.safeGetLong(seqResults, "start_value");
                            additionalInfo.lastValue = JDBCUtils.safeGetLongNullable(seqResults, "last_value");
                            additionalInfo.minValue = JDBCUtils.safeGetLong(seqResults, "min_value");
                            additionalInfo.maxValue = JDBCUtils.safeGetLong(seqResults, "max_value");
                            additionalInfo.incrementBy = JDBCUtils.safeGetLong(seqResults, "increment_by");
                            additionalInfo.cacheValue = JDBCUtils.safeGetLong(seqResults, "cache_size");
                            additionalInfo.isCycled = JDBCUtils.safeGetBoolean(seqResults, "is_cycled");
                        }
                    }
                }
            }
            additionalInfo.loaded = true;
        } catch (SQLException e) {
            throw new DBCException("Error reading the values of sequence " + getFullyQualifiedName(DBPEvaluationContext.UI), e);
        }
    }

    /**
     * The identity or serial column ({@code table.column}) whose definition makes this sequence, or null for a sequence
     * of its own (see the class comment).
     */
    @Nullable
    @Property(order = 30)
    @LazyProperty(cacheValidator = IdentityOfValidator.class)
    public String getIdentityOf(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!identityOfLoaded && isPersisted()) {
            identityOf = readIdentityOf(monitor);
        }
        identityOfLoaded = true;
        return identityOf;
    }

    @Nullable
    private String readIdentityOf(@NotNull DBRProgressMonitor monitor) throws DBException {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Read the column of sequence " + getName())) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT d.refobjid, a.attname, d.deptype FROM pg_catalog.pg_depend d\n" +
                    "JOIN pg_catalog.pg_attribute a ON a.attrelid = d.refobjid AND a.attnum = d.refobjsubid\n" +
                    "WHERE d.classid = 'pg_catalog.pg_class'::regclass AND d.refclassid = 'pg_catalog.pg_class'::regclass\n" +
                    "AND d.objid = ? AND d.deptype IN ('" + DEPENDENCY_IDENTITY + "','" + DEPENDENCY_AUTO + "')")) {
                dbStat.setLong(1, getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (!dbResult.next()) {
                        return null;
                    }
                    long tableId = JDBCUtils.safeGetLong(dbResult, "refobjid");
                    String columnName = JDBCUtils.safeGetString(dbResult, "attname");
                    String dependency = JDBCUtils.safeGetString(dbResult, "deptype");
                    PostgreTableBase table = getSchema().getTable(monitor, tableId);
                    PostgreTableColumn column = table == null || columnName == null ? null : table.getAttribute(monitor, columnName);
                    if (column == null) {
                        return null;
                    }
                    if (DEPENDENCY_AUTO.equals(dependency)) {
                        if (getDataSource().getServerType().supportsSerialSequenceCatalog()) {
                            // Owned only: the column makes the sequence again only when it is read as serial with this sequence
                            if (column.getSerialSequenceId() != getObjectId()) {
                                return null;
                            }
                        } else {
                            // The older rule (see PostgreAttribute): a column read as int4 DEFAULT nextval(...) does not make
                            // the sequence again
                            PostgreDataType dataType = column.getDataType();
                            if (dataType == null || !PostgreConstants.SERIAL_TYPES.containsKey(dataType.getName())) {
                                return null;
                            }
                        }
                    }
                    return table.getName() + "." + column.getName();
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, getDataSource());
        }
    }

    /**
     * The sequences a column of the table owns ({@code ALTER SEQUENCE … OWNED BY}) without making them (their
     * {@link #getIdentityOf} is null), each with its column, in the order of the columns. The server keeps an owned sequence in
     * its table's schema.
     */
    @NotNull
    public static Map<PostgreSequence, PostgreTableColumn> getSequencesOwnedBy(
        @NotNull DBRProgressMonitor monitor,
        @NotNull PostgreTableBase table
    ) throws DBException {
        Map<Long, String> columnNames = new LinkedHashMap<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, table, "Read the sequences owned by " + table.getName())) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT d.objid, a.attname FROM pg_catalog.pg_depend d\n" +
                    "JOIN pg_catalog.pg_class c ON c.oid = d.objid AND c.relkind = 'S'\n" +
                    "JOIN pg_catalog.pg_attribute a ON a.attrelid = d.refobjid AND a.attnum = d.refobjsubid\n" +
                    "WHERE d.classid = 'pg_catalog.pg_class'::regclass AND d.refclassid = 'pg_catalog.pg_class'::regclass\n" +
                    "AND d.refobjid = ? AND d.deptype = '" + DEPENDENCY_AUTO + "'\n" +
                    "ORDER BY a.attnum, c.relname")) {
                dbStat.setLong(1, table.getObjectId());
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    while (dbResult.next()) {
                        columnNames.put(JDBCUtils.safeGetLong(dbResult, "objid"), JDBCUtils.safeGetString(dbResult, "attname"));
                    }
                }
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, table.getDataSource());
        }
        Map<PostgreSequence, PostgreTableColumn> owned = new LinkedHashMap<>();
        for (Map.Entry<Long, String> entry : columnNames.entrySet()) {
            // A serial column makes its sequence: its ownership is in the column's type
            if (table.getSchema().getTable(monitor, entry.getKey()) instanceof PostgreSequence sequence
                && sequence.getIdentityOf(monitor) == null
            ) {
                PostgreTableColumn column = table.getAttribute(monitor, entry.getValue());
                if (column != null) {
                    owned.put(sequence, column);
                }
            }
        }
        return owned;
    }

    @Override
    public Number getLastValue() {
        return additionalInfo.lastValue;
    }

    @Override
    public Number getMinValue() {
        return additionalInfo.minValue;
    }

    @Override
    public Number getMaxValue() {
        return additionalInfo.maxValue;
    }

    @Override
    public Number getIncrementBy() {
        return additionalInfo.incrementBy;
    }

    @Override
    public String getTableTypeName() {
        return "SEQUENCE";
    }

    public boolean supportsCacheAndCycle() {
        return true;
    }

    ///////////////////////////////////////////////////////////////////////
    // Entity

    @NotNull
    @Override
    public DBSEntityType getEntityType() {
        return DBSEntityType.SEQUENCE;
    }

    @Override
    public boolean isView() {
        return false;
    }

    @Override
    public Collection<? extends DBSTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor) throws DBException {
        return null;
    }

    @Override
    public void setObjectDefinitionText(String sourceText) throws DBException {

    }

    @Nullable
    @Override
    public String[] getRelOptions() {
        return null;
    }

    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        StringBuilder sql = new StringBuilder()
            .append(SQLUtils.toCommentLines(getDataSource(), "DROP SEQUENCE " + DBUtils.getEntityScriptName(this, options) + ";")).append("\n\n")
            .append("CREATE SEQUENCE ").append(DBUtils.getEntityScriptName(this, options));

        // Without AS the sequence is made bigint; pg_dump also leaves out bigint
        String dataType = getAdditionalInfo(monitor).getDataType();
        if (dataType != null && !PostgreConstants.TYPE_BIGINT.equals(dataType)) {
            addIndentation(sql, true);
            sql.append("AS ").append(dataType);
        }
        getSequenceBody(monitor, sql, true);
        sql.append(';');

		if (!CommonUtils.isEmpty(getDescription())) {
			sql.append("\nCOMMENT ON SEQUENCE ").append(DBUtils.getEntityScriptName(this, options)).append(" IS ")
					.append(SQLUtils.quoteString(this, getDescription())).append(";");
		}
        
        List<DBEPersistAction> actions = new ArrayList<>();
        PostgreUtils.getObjectGrantPermissionActions(monitor, this, actions, options);
        if (!actions.isEmpty()) {
            sql.append("\n\n");
            sql.append(SQLUtils.generateScript(getDataSource(), actions.toArray(new DBEPersistAction[actions.size()]), false));
        }

        return sql.toString();
    }

    /**
     * Adds sequence body parts - only parameters, without the data type - into the StringBuilder. The options of an
     * identity column use it too; their sequence always has the column's type.
     *
     * @param monitor to read additional info about sequence
     * @param sql StringBuilder to append query parts
     * @param hasIndentation add or not add tabulation and new line in the result
     * @throws DBCException can happen during the additional info reading
     */
    public void getSequenceBody(@NotNull DBRProgressMonitor monitor, @NotNull StringBuilder sql, boolean hasIndentation)
        throws DBCException {
        AdditionalInfo info = getAdditionalInfo(monitor);
        // The server's defaults of MINVALUE, MAXVALUE and START follow the sign of the increment, so it is written
        // whatever its sign; zero is only the value of a new sequence
        if (info.getIncrementBy() != 0) {
            addIndentation(sql, hasIndentation);
            sql.append("INCREMENT BY ").append(info.getIncrementBy());
        }
        // Like pg_dump: NO MINVALUE / NO MAXVALUE only where the value is the default of the type and the direction
        boolean ascending = info.getIncrementBy() >= 0;
        String typeName = info.getDataType() == null ? null : PostgreConstants.DATA_TYPE_ALIASES.get(info.getDataType());
        long typeMin = PostgreConstants.TYPE_INT2.equals(typeName) ? Short.MIN_VALUE
            : PostgreConstants.TYPE_INT4.equals(typeName) ? Integer.MIN_VALUE : Long.MIN_VALUE;
        long typeMax = PostgreConstants.TYPE_INT2.equals(typeName) ? Short.MAX_VALUE
            : PostgreConstants.TYPE_INT4.equals(typeName) ? Integer.MAX_VALUE : Long.MAX_VALUE;
        addIndentation(sql, hasIndentation);
        if (info.getMinValue() == (ascending ? 1 : typeMin)) {
            sql.append("NO MINVALUE");
        } else {
            sql.append("MINVALUE ").append(info.getMinValue());
        }
        addIndentation(sql, hasIndentation);
        if (info.getMaxValue() == (ascending ? typeMax : -1)) {
            sql.append("NO MAXVALUE");
        } else {
            sql.append("MAXVALUE ").append(info.getMaxValue());
        }
        addIndentation(sql, hasIndentation);
        sql.append("START ").append(info.getStartValue());
        if (info.getCacheValue() > 0) {
            addIndentation(sql, hasIndentation);
            sql.append("CACHE ").append(info.getCacheValue());
        }
        addIndentation(sql, hasIndentation);
        sql.append(info.isCycled() ? "" : "NO ").append("CYCLE");
    }

    private void addIndentation(@NotNull StringBuilder sql, boolean hasIndentation) {
        if (hasIndentation) {
            sql.append("\n\t");
        } else {
            sql.append(" ");
        }
    }

    public String generateChangeOwnerQuery(@NotNull String owner, @NotNull Map<String, Object> options) {
        return "ALTER SEQUENCE " + DBUtils.getEntityScriptName(this, options) + " OWNER TO " + owner;
    }

    @Override
    public boolean supportsObjectDefinitionOption(@NotNull String option) {
        return DBPScriptObject.OPTION_INCLUDE_PERMISSIONS.equals(option) || DBPScriptObject.OPTION_INCLUDE_COMMENTS.equals(option);
    }

    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        additionalInfo.loaded = false;
        identityOfLoaded = false;
        return super.refreshObject(monitor);
    }

    @NotNull
    @Override
    public DBSObjectType getObjectType() {
        return RelationalObjectType.TYPE_SEQUENCE;
    }

    public static class CacheAndCycleValidator implements IPropertyValueValidator<PostgreSequence, Object> {
        @Override
        public boolean isValidValue(@NotNull PostgreSequence object, @Nullable Object value) throws IllegalArgumentException {
            return object.supportsCacheAndCycle();
        }
    }

}
