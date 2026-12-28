/*
 * Modifications Copyright (C) 2026 Chromite contributors
 */
package com.seizia.chromite.ext.tidb.mysql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.mysql.MySQLUtils;
import com.seizia.chromite.ext.mysql.model.MySQLDialect;
import com.seizia.chromite.model.DBPDataTypeProvider;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.Arrays;

/**
 * TiDB dialect
 *
 * 설계: TiDB는 MySQL의 형식을 같은 글로 받으므로 새 열의 형식은 MySQL 방언이 정한다. 공간 형식만 없다.
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: {@link #convertExternalDataType}: MySQL과 MariaDB의 공간 형식은 글자(WKT) 열이 된다 (작업 1179,
 *   docs/chromite/swing-data-transfer.md "MySQL 계열 서버 사이의 형식")
 */
public class TiDBDialect extends MySQLDialect {
    public static final String[] TIDB_NON_TRANSACTIONAL_KEYWORDS = new String[]{ "OPTIMISTIC", "PESSIMISTIC" };
    
    private static final String[] TIDB_ADVANCED_KEYWORDS = {
        "AUTO_RANDOM",
        "PLACEMENT",
        "POLICY",
        "REORGANIZE",
        "EXCHANGE",
        "CACHE",
        "NONCLUSTERED",
        "CLUSTERED"
    };
    
    private static final String[] TIDB_EXTRA_FUNCTIONS = {
        "TIDB_BOUNDED_STALENESS",
        "TIDB_DECODE_KEY",
        "TIDB_DECODE_PLAN",
        "TIDB_IS_DDL_OWNER",
        "TIDB_PARSE_TSO",
        "TIDB_VERSION",
        "TIDB_DECODE_SQL_DIGESTS",
        "TIDB_SHARD"
    };
    
    public TiDBDialect() {
        super("TiDB", "tidb");
    }
    
    @Override
    public void initDriverSettings(JDBCSession session, JDBCDataSource dataSource, JDBCDatabaseMetaData metaData) {
        super.initBaseDriverSettings(session, dataSource, metaData);
        
        for (String kw : TIDB_ADVANCED_KEYWORDS) {
            addSQLKeyword(kw);
        }
        for (String kw : TIDB_NON_TRANSACTIONAL_KEYWORDS) {
            addSQLKeyword(kw);
        }
        addFunctions(Arrays.asList(TIDB_EXTRA_FUNCTIONS));
    }
    
    @Nullable
    @Override
    public String convertExternalDataType(
        @NotNull SQLDialect sourceDialect,
        @NotNull DBSTypedObject sourceTypedObject,
        @Nullable DBPDataTypeProvider targetTypeProvider
    ) {
        if (sourceDialect instanceof MySQLDialect && MySQLUtils.isSpatialDataType(CommonUtils.notEmpty(sourceTypedObject.getTypeName()))) {
            // Whatever the driver says, TiDB has no spatial types
            return "LONGTEXT"; //$NON-NLS-1$
        }
        return super.convertExternalDataType(sourceDialect, sourceTypedObject, targetTypeProvider);
    }

    @NotNull
    public String[] getNonTransactionKeywords() {
        return ArrayUtils.concatArrays(
            MySQLDialect.MYSQL_NON_TRANSACTIONAL_KEYWORDS,
            TIDB_NON_TRANSACTIONAL_KEYWORDS
        );
    }
    
    @NotNull
    @Override
    public String[] getExecuteKeywords() {
        // TiDB do not support the stored procedures
        return new String[]{};
    }
}
