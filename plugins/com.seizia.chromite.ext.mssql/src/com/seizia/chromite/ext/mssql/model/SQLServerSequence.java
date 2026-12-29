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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.ext.mssql.SQLServerConstants;
import com.seizia.chromite.ext.mssql.SQLServerUtils;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPQualifiedObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.meta.Property;
import com.seizia.chromite.model.meta.PropertyLength;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.rdb.DBSSequence;
import org.jkiss.utils.CommonUtils;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Map;

/**
 * SQLServerSequence
 *
 * 설계: ALTER SEQUENCE가 바꿀 수 있는 값(증분, 최소값, 최대값, 순환, 캐시, 다시 시작 값)은 {@code updatable} 속성이라 Properties 창과
 * Object Details 속성 탭에서 고친다. 문장은 {@code SQLServerSequenceManager}가 바뀐 속성의 절만으로 만든다.
 * 시작 값은 따로 바꾸는 절이 없고 {@code RESTART WITH}가 바꾸므로(서버가 {@code sys.sequences.start_value}와 {@code current_value}를 그 값으로 둠)
 * 시작 값을 고치면 시퀀스가 그 값에서 다시 시작한다. 캐시는 Oracle 모델처럼 한 속성이다: 0은 {@code NO CACHE}, 빈 값은 서버 기본 크기의
 * {@code CACHE}({@code is_cached} 1, {@code cache_size} NULL), 그 밖의 수는 {@code CACHE n}.
 * ALTER가 성공하면 관리자가 같은 세션에서 이 시퀀스의 행을 다시 읽는다({@link #readValues}): 서버가 정한 값(비운 최소값·최대값의 형식 끝값,
 * RESTART 뒤의 현재 값)을 새로 고치지 않아도 보이고, 실패한 변경은 읽지 않으니 되돌리기가 이전 값을 되살린다.
 * DDL({@link #getObjectDefinitionText})은 읽어 둔 값으로 만든 {@code CREATE SEQUENCE} 한 문장이다(주석을 쓰라고 하면 설명 문장이 뒤따른다).
 * 스크립트 개체라 DDL 탭, Generate SQL ▸ DDL, Schema Compare의 DDL 창과 스크립트, Agent의 DDL 도구가 이 글을 쓰고, 스키마 DDL도 같은 글을 쓴다.
 * 값을 서버에서 다시 읽지 않는 것은 Properties 창과 같은 값을 보이기 위해서다(스키마를 새로 고치면 다시 읽는다). 형식은 Properties에도 보인다.
 * DDL의 이름({@link #getFullyQualifiedName}의 DDL 문맥)은 스키마까지다. 시퀀스 문장(CREATE·ALTER·DROP SEQUENCE)은 DB 이름을 앞에 받지 않으므로
 * (Msg 166) 이 모델의 시노님·뷰·루틴·트리거·형식처럼 스키마까지 쓰고 시퀀스의 DB에서 실행한다(관리자의 {@code USE} 쌍, 쿼리 창의 {@code USE}).
 *
 * 변경 이력:
 * - 2026-12-15 Chromite: 시작 값·순환·캐시를 읽고, 증분·최소값·최대값·시작 값·순환·캐시를 고칠 수 있게 함
 *   (앱 변경 400 P16, docs/chromite/swing-object-properties.md "SQL Server·MariaDB 시퀀스")
 * - 2026-12-15 Chromite: 성공한 ALTER 뒤 서버 값을 다시 읽음({@link #readValues}). 생성자의 설명 자기 대입은 그대로(범위 밖, 보고만)
 * - 2026-12-20 Chromite: 시퀀스 목록과 함께 형식 이름(사용자 형식은 그 스키마)을 읽고 {@code CREATE SEQUENCE} 문을 씀({@code getCreateDefinition}).
 *   스키마 DDL이 시퀀스를 쓰지 않아 그 시퀀스를 쓰는 열 기본값이 빈 DB에서 실패했다. 형식을 DB의 형식 목록에서 찾지 않는 것은, 그 목록이
 *   시퀀스보다 오래되면 형식 id가 이름처럼 나오기 때문이다. 시퀀스는 스크립트 개체가 아니라(DDL 탭 없음) 스키마 DDL만 이 글을 쓴다
 *   (결함 552, docs/chromite/mssql-schema-ddl.md)
 * - 2026-12-20 Chromite: 스크립트 개체({@link DBPScriptObject})로 함. 그 {@code CREATE SEQUENCE} 문이 {@link #getObjectDefinitionText}다.
 *   DDL 탭이 없고 Generate SQL ▸ DDL이 메뉴에 없었으며, Schema Compare의 DDL 창은 "(not in this schema)"를, 스크립트는 정의가 없다는 주석을
 *   썼다. 형식을 Properties에 보임({@link #getDataType}) (결함 560, docs/chromite/mssql-schema-ddl.md)
 * - 2026-12-20 Chromite: DDL 문맥의 이름을 스키마까지로({@link #getFullyQualifiedName}). DB까지 붙인 이름은 어떤 시퀀스 문장도 받지 않아, 관리자와
 *   CREATE 글은 따로 둔 스키마 이름 메서드({@code getSchemaQualifiedName}, 지움)를 썼고, DDL 이름을 쓰는 길(관리자가 바꾸지 못할 때 Schema Compare가
 *   쓰는 표준 {@code ALTER SEQUENCE})은 Msg 166으로 실패했다 (결함 565, docs/chromite/mssql-schema-ddl.md)
 * - 2026-12-20 Chromite: 설명을 시퀀스의 확장 속성 {@code MS_Description}에서 읽음(목록과 함께, {@code SQLServerSchema.SequenceCache}). 생성자가
 *   설명을 자기에게 대입해 늘 비어 있었다. 형식 글과 {@code CREATE SEQUENCE} 글을 일반 SQL Server 모델의 시퀀스와 함께 쓰는 정적 메서드로 옮김
 *   ({@link #getDataTypeText}, {@link #getCreateStatement}, 글은 같음) (결함 569, docs/chromite/mssql-schema-ddl.md)
 * - 2026-12-20 Chromite: DDL이 주석을 쓰라고 하면({@code OPTION_INCLUDE_COMMENTS}) 읽어 둔 설명을 {@code CREATE SEQUENCE} 뒤에 씀
 *   (결함 574, docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 설계에서 "Agent의 DDL 도구는 시퀀스를 이름으로 찾지 못한다"를 지움. 그 도구는 froiibn/chromite#757부터
 *   {@code SQLServerSchema.getChild}에 없는 개체를 Object Explorer 폴더의 개체에서 찾는다 (결함 580)
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public class SQLServerSequence implements DBSSequence, DBPQualifiedObject, DBPScriptObject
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
    // The sequence's type (sys.sequences.user_type_id): its name, its schema when it is a user (alias) type, and its precision
    // (decimal, numeric). Read with the sequence, so its DDL doesn't depend on the database's type list being current
    @Nullable
    private final String typeName;
    @Nullable
    private final String typeSchemaName;
    private final int precision;
    private boolean persisted;

    public SQLServerSequence(
        SQLServerSchema schema,
        long objectId,
        String name,
        @Nullable String description,
        Number lastValue,
        Number minValue,
        Number maxValue,
        Number incrementBy,
        Number startValue,
        boolean cycle,
        boolean cached,
        @Nullable Integer cacheSize,
        @Nullable String typeName,
        @Nullable String typeSchemaName,
        int precision,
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
        this.typeName = typeName;
        this.typeSchemaName = typeSchemaName;
        this.precision = precision;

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

    /**
     * The name with its database, except in DDL: no sequence statement takes a database prefix (CREATE, ALTER and DROP
     * SEQUENCE fail with Msg 166), so DDL names it with its schema and runs in the sequence's database, as for the
     * synonyms, views, routines, triggers and types of this model. Other text (NEXT VALUE FOR) may name another database.
     */
    @NotNull
    @Override
    public String getFullyQualifiedName(@NotNull DBPEvaluationContext context) {
        if (context == DBPEvaluationContext.DDL || !SQLServerUtils.supportsCrossDatabaseQueries(getDataSource())) {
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

    public SQLServerSchema getSchema() {
        return schema;
    }

    /**
     * The sequence's type as its {@code CREATE SEQUENCE} names it: an alias type with its schema, decimal and numeric with
     * their precision.
     */
    @Nullable
    @Property(viewable = true, order = 9)
    public String getDataType() {
        return getDataTypeText(getDataSource(), typeName, typeSchemaName, precision);
    }

    /**
     * The type of a sequence as its {@code CREATE SEQUENCE} names it, from its row of {@code sys.sequences} and its type's
     * row of {@code sys.types}: an alias type with its schema, decimal and numeric with their precision. Null without a
     * type name. The generic SQL Server model's sequences ({@code SQLServerGenericSequence}) name theirs the same way.
     */
    @Nullable
    public static String getDataTypeText(@NotNull DBPDataSource dataSource, @Nullable String typeName, @Nullable String typeSchemaName, int precision) {
        if (typeName == null) {
            return null;
        }
        if (typeSchemaName != null) {
            return dataSource.getSQLDialect().getQuotedObjectName(typeSchemaName) + '.' + dataSource.getSQLDialect().getQuotedObjectName(typeName);
        }
        if (precision > 0 && isDecimalType(typeName)) {
            // The scale of a sequence's type is 0
            return typeName + '(' + precision + ')';
        }
        return typeName;
    }

    /**
     * The {@code CREATE SEQUENCE} statement of the sequence as it is: its type ({@link #getDataType}), start value,
     * increment, limits, cycling and cache, ended with a semicolon. The name is the DDL name ({@link #getFullyQualifiedName}).
     * With comments asked for ({@link DBPScriptObject#OPTION_INCLUDE_COMMENTS}) the description (the one read with the
     * sequence) follows in the same batch, as tables write theirs.
     */
    @NotNull
    @Override
    public String getObjectDefinitionText(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
        String ddl = getCreateStatement(getFullyQualifiedName(DBPEvaluationContext.DDL), getDataType(), startValue, incrementBy, minValue,
            maxValue, cycle, cacheSize);
        if (!CommonUtils.isEmpty(description) && CommonUtils.getOption(options, DBPScriptObject.OPTION_INCLUDE_COMMENTS)) {
            ddl += "\n" + SQLServerUtils.getCommentStatement(schema.getDatabase(), description, false, schema.getName(), "sequence", name, null) + ";";
        }
        return ddl;
    }

    /**
     * The {@code CREATE SEQUENCE} statement of a sequence named {@code ddlName} (its schema and name: no sequence statement
     * takes a database prefix, Msg 166) with these values; a cache size of 0 is {@code NO CACHE}, none the server's default
     * {@code CACHE}. The generic SQL Server model's sequences ({@code SQLServerGenericSequence}) write theirs with it.
     *
     * @throws DBException without a data type (the type of the sequence was not read)
     */
    @NotNull
    public static String getCreateStatement(
        @NotNull String ddlName,
        @Nullable String dataType,
        @Nullable Number startValue,
        @Nullable Number incrementBy,
        @Nullable Number minValue,
        @Nullable Number maxValue,
        boolean cycle,
        @Nullable Number cacheSize
    ) throws DBException {
        if (dataType == null) {
            throw new DBException("Data type of sequence " + ddlName + " not found (refresh the schema)");
        }
        StringBuilder sql = new StringBuilder();
        sql.append("CREATE SEQUENCE ").append(ddlName);
        sql.append("\n    AS ").append(dataType);
        if (startValue != null) {
            sql.append("\n    START WITH ").append(toText(startValue));
        }
        if (incrementBy != null) {
            sql.append("\n    INCREMENT BY ").append(toText(incrementBy));
        }
        sql.append(minValue != null ? "\n    MINVALUE " + toText(minValue) : "\n    NO MINVALUE");
        sql.append(maxValue != null ? "\n    MAXVALUE " + toText(maxValue) : "\n    NO MAXVALUE");
        sql.append(cycle ? "\n    CYCLE" : "\n    NO CYCLE");
        if (cacheSize == null) {
            sql.append("\n    CACHE");
        } else if (cacheSize.longValue() == 0) {
            sql.append("\n    NO CACHE");
        } else {
            sql.append("\n    CACHE ").append(toText(cacheSize));
        }
        return sql.append(';').toString();
    }

    private static boolean isDecimalType(@NotNull String typeName) {
        return SQLServerConstants.TYPE_DECIMAL.equalsIgnoreCase(typeName) || SQLServerConstants.TYPE_NUMERIC.equalsIgnoreCase(typeName);
    }

    @NotNull
    private static String toText(@NotNull Number value) {
        return value instanceof BigDecimal decimal ? decimal.toPlainString() : value.toString();
    }

    /**
     * Reads this sequence's row of {@code sys.sequences} again in the session that changed it (after a successful
     * ALTER SEQUENCE): the values the server set, as the cache would read them.
     */
    public void readValues(@NotNull DBCSession session) throws DBCException {
        String sql = "SELECT * FROM " + SQLServerUtils.getSystemTableName(schema.getDatabase(), "sequences") + " WHERE object_id=?"; //$NON-NLS-1$ //$NON-NLS-2$
        try (JDBCPreparedStatement dbStat = ((JDBCSession) session).prepareStatement(sql)) {
            dbStat.setLong(1, objectId);
            try (JDBCResultSet resultSet = dbStat.executeQuery()) {
                if (resultSet.next()) {
                    lastValue = CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "current_value"));
                    minValue = CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "minimum_value"));
                    maxValue = CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "maximum_value"));
                    incrementBy = CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "increment"));
                    startValue = CommonUtils.toLong(JDBCUtils.safeGetObject(resultSet, "start_value"));
                    cycle = JDBCUtils.safeGetBoolean(resultSet, "is_cycling");
                    cacheSize = JDBCUtils.safeGetBoolean(resultSet, "is_cached") ? JDBCUtils.safeGetInteger(resultSet, "cache_size") : Integer.valueOf(0);
                }
            }
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        }
    }

}
