/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.ext.cubrid.model;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBDatabaseException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericSQLDialect;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.sql.SQLDialect;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;
import com.seizia.chromite.model.struct.DBSTypedObject;

import java.sql.SQLException;
import java.util.Arrays;

/**
 * CUBRID SQL dialect.
 *
 * 설계: 샤드 여부와 서버 버전(11.2부터 다중 스키마, 9 이하는 EOL)은 {@link #readServerSettings}가 읽고, 연결 초기화
 * ({@link CubridDataSource#initialize})가 스키마 목록을 읽기 전에 부른다. 읽지 못하면 {@link DBDatabaseException}으로 연결이 서버의 오류로
 * 실패한다. {@code initDriverSettings}에서 읽지 않는 것은 그것을 부르는 {@code JDBCDataSource.initialize}가 던진 오류를 기록만 하기 때문이다.
 * 드라이버에 {@code isShard()}가 없으면 그 드라이버는 샤드 연결을 모르므로 샤드가 아닌 연결이다.
 *
 * 변경 이력:
 * - 2026-12-22 서버 버전과 샤드 여부를 읽지 못하면 연결이 실패함. 11.2 전, EOL 아님, 샤드 아님으로 짐작해 연결을 열던 것을 고침
 *   (결함 690, docs/chromite/model-fixes.md "CUBRID 연결 정보 읽기 실패")
 */
public class CubridSQLDialect extends GenericSQLDialect
{
    public static final String CUBRID_DIALECT_ID = "cubrid";
    private static final String PROP_SHARD_TYPE = "shardType";
    private static final String PROP_SHARD_VALUE = "shardValue";
    private static final String PROP_IS_SHARD = "isShard";
    private static final String SHARD_TYPE_ID = "SHARD ID";
    private static final String DEFAULT_SHARD_VALUE = "0";
    private static final Log log = Log.getLog(CubridSQLDialect.class);
    private boolean isShard = false;

    private static final String[] CUBRID_KEYWORD = {
            "BIT", "CONNECT_BY_ISCYCLE", "CONNECT_BY_ISLEAF", "CONNECT_BY_ROOT", "CURRENT_DATE", "CURRENT_DATETIME", "CURRENT_TIME", "CURRENT_TIMESTAMP", "CURRENT_USER", "DATA_TYPE",
            "DATABASE", "DATETIME", "DAY_HOUR", "DAY_MILLISECOND", "DAY_MINUTE", "DAY_SECOND", "DISTINCTROW", "DIV", "DO", "DUPLICATE",
            "HOUR_MILLISECOND", "HOUR_MINUTE", "HOUR_SECOND", "LOCAL_TRANSACTION_ID", "MILLISECOND", "MINUTE_MILLISECOND", "MINUTE_SECOND", "MODULE", "NAMES", "NCHAR",
            "ROWNUM", "SECOND_MILLISECOND", "SIBLINGS", "SQLCODE", "SQLERROR", "STATISTICS", "SYS_CONNECT_BY_PATH", "SYSDATE",
            "SYSDATETIME", "SYSTIME", "TRUNCATE", "VALUE", "XOR", "YEAR_MONTH"
    };

    private static final String[] REMOVE_KEYWORD = {
            "ALIAS", "ALWAYS", "ARRAY", "ASENSITIVE", "ASSIGNMENT", "ASYMMETRIC", "ATOMIC",
            "AUTHORIZATION", "BINARY", "CALLED", "CARDINALITY", "CHAIN", "CHARACTERISTICS",
            "CLUSTER", "COLLECT", "COMPLETION", "CONDITION", "CONSTRUCTOR", "CONTAINS", "CORR",
            "COVAR_POP", "COVAR_SAMP", "CUBE", "CUME_DIST", "CURSOR_NAME", "DATA_TYPE___", "DEFINED", "DEFINER",
            "DENSE_RANK", "DEREF", "DERIVED", "DETERMINISTIC", "DICTIONARY", "DISPATCH", "DYNAMIC", "ELEMENT", "END-EXEC", "EVERY",
            "EXCLUDE", "EXCLUDING", "FILTER", "FINAL", "FOLLOWING", "FREE", "FUSION", "GENERATED",
            "GRANTED", "GROUPING", "HIERARCHY", "HOLD", "IMPLEMENTATION", "INCLUDING", "INCREMENT", "INSENSITIVE", "INSTANCE", "INSTANTIABLE",
            "INVOKER", "KEY_TYPE", "LAST_DAY", "LATERAL", "LDB", "LN", "LOCATOR", "LPAD",
            "MAP", "MATCHED", "MAXVALUE", "MEMBER", "MODIFIES",
            "MORE", "MUMPS", "NESTING", "NEW", "NOMAXVALUE", "NOMINVALUE", "NORMALIZE", "NORMALIZED",
            "NULLS", "OLD", "OPERATION", "OPERATORS", "OPTIONS", "ORDERING", "ORDINALITY",
            "OTHERS", "OVERLAY", "OVERRIDING", "PARAMETER", "PATH", "PENDANT", "PERCENTILE_CONT",
            "PERCENTILE_DISC", "PERCENT_RANK", "PLACING", "PRECEDING", "PREORDER", "PRIVATE", "PROTECTED", "PROXY", "QUALIFY",
            "READS", "REGISTER", "REGR_AVGX", "REGR_AVGY", "REGR_COUNT", "REGR_INTERCEPT", "REGR_R2", "REGR_SLOPE",
            "REGR_SXX", "REGR_SXY", "REGR_SYY", "RELEASE", "REPEATABLE", "RESTART", "RESULT", "ROW_NUMBER", "RTRIM",
            "SCALE", "SCOPE___", "SECURITY", "SELF", "SERIAL",
            "SOURCE", "SPECIFIC", "SPECIFICTYPE", "STDDEV", "STRUCTURE",
            "STYLE", "SUBMULTISET", "SYMMETRIC", "SYSTEM", "TABLESAMPLE", "TATISTICS",
            "TEST", "THERE", "TIES", "TRANSFORM",
            "TRANSFORMS", "TREAT", "TYPE", "UESCAPE", "UNBOUNDED", "UNNAMED", "UNNEST", "VARBINARY", "VARIANCE",
            "VIRTUAL", "VISIBLE", "WAIT", "WIDTH_BUCKET", "WINDOW", "WITHIN"
    };

    public CubridSQLDialect() {
        super("Cubrid", "cubrid");
    }

    @Override
    public void initDriverSettings(
            @NotNull JDBCSession session,
            @NotNull JDBCDataSource dataSource,
            @NotNull JDBCDatabaseMetaData metaData) {
        super.initDriverSettings(session, dataSource, metaData);
        for (String removeKeyWord : REMOVE_KEYWORD) {
            this.removeSQLKeyword(removeKeyWord);
        }
        this.addSQLKeywords(Arrays.asList(CUBRID_KEYWORD));
    }

    /**
     * Reads the shard flag and the server version into the data source. Called by {@link CubridDataSource#initialize}
     * before the schema list is read, because that read depends on both and a failure here must stop the connection.
     */
    public void readServerSettings(@NotNull JDBCSession session, @NotNull CubridDataSource source) throws DBException {
        detectAndApplyShardSettings(session, source);
        source.setSupportMultiSchema(isSupportMultiSchema(session));
        source.setEOLVersion(isEOLVersion(session));
    }

    @NotNull
    public boolean isSupportMultiSchema(@NotNull JDBCSession session) throws DBException {
        try {
            int major = session.getMetaData().getDatabaseMajorVersion();
            int minor = session.getMetaData().getDatabaseMinorVersion();
            if (major > 11 || (major == 11 && minor >= 2)) {
                return true;
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, session.getDataSource());
        }
        return false;
    }

    @NotNull
    public boolean isEOLVersion(@NotNull JDBCSession session) throws DBException {
        try {
            int major = session.getMetaData().getDatabaseMajorVersion();
            if (major <= 9) {
                return true;
            }
        } catch (SQLException e) {
            throw new DBDatabaseException(e, session.getDataSource());
        }
        return false;
    }

    @NotNull
    @Override
    public int getSchemaUsage() {
        return SQLDialect.USAGE_ALL;
    }

    @Override
    public boolean supportsAlterTableStatement() {
        return !isShard;
    }

    private void detectAndApplyShardSettings(JDBCSession session, CubridDataSource source) throws DBException {
        try {
            Object conn = session.getExecutionContext().getConnection(session.getProgressMonitor());
            isShard = (boolean) BeanUtils.invokeObjectMethod(conn, PROP_IS_SHARD);

            DBPConnectionConfiguration connectionInfo = source.getContainer().getConnectionConfiguration();
            connectionInfo.setProperty(PROP_IS_SHARD, Boolean.toString(isShard));
            source.setShard(isShard);

            if (isShard) {
                String shardType = connectionInfo.getProperty(PROP_SHARD_TYPE);
                String shardValue = connectionInfo.getProperty(PROP_SHARD_VALUE);
                if (CommonUtils.isEmpty(shardType)) {
                    connectionInfo.setProperty(PROP_SHARD_TYPE, SHARD_TYPE_ID);
                    connectionInfo.setProperty(PROP_SHARD_VALUE, DEFAULT_SHARD_VALUE);
                } else {
                    source.setShardType(shardType);
                    source.setShardVal(shardValue);
                }
            }
        } catch (NoSuchMethodException e) {
            log.debug("The driver's connection has no isShard method: not a shard connection");
        } catch (Throwable e) {
            throw new DBDatabaseException(e, source);
        }
    }

    public String getColumnTypeModifiers(@NotNull DBPDataSource dataSource, @NotNull DBSTypedObject column, @NotNull String typeName, @NotNull DBPDataKind dataKind) {
        if ("VARCHAR".equalsIgnoreCase(typeName)) {
            return "(" + column.getMaxLength() + ")";
        }
        return super.getColumnTypeModifiers(dataSource, column, typeName, dataKind);
    }
}
