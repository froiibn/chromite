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

package com.seizia.chromite.ext.mssql;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.DBDatabaseException;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.mssql.model.*;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.exec.DBCEntityMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.jdbc.JDBCPreparedStatement;
import com.seizia.chromite.model.exec.jdbc.JDBCResultSet;
import com.seizia.chromite.model.exec.jdbc.JDBCSession;
import com.seizia.chromite.model.impl.jdbc.JDBCDataSource;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCConnectionImpl;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.DBSQLException;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQLServerUtils
 *
 * 변경 이력:
 * - 2026-12-11 Chromite: 정의 읽기({@link #extractSource})가 NULL 행(암호화된 모듈, VIEW DEFINITION 권한 없음)을 글 "null"로 잇지 않고,
 *   정의가 없으면 읽을 수 없다는 주석을 돌려줌. 전에는 DDL 보기·수정·스키마 비교가 "null"을 정의로 쓰고 비교 스크립트가 156 오류로 멈췄다
 *   (앱 변경 322, docs/chromite/schema-compare.md "읽을 수 없는 정의")
 * - 2026-12-20 Chromite: 설명(MS_Description) 문장 {@link #getCommentStatement}, 테이블·뷰와 열의 설명 문장 {@link #getTableCommentStatements},
 *   뷰·루틴 DDL 뒤의 설명 배치 {@link #appendCommentBatch}. DDL이 주석을 쓰라고 할 때 설명을 쓴다 (결함 574,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 데이터 소스 없이 방언으로 CREATE를 ALTER로 바꾸는 {@link #changeCreateToAlterDDL(SQLDialect, String)}. 일반 공급자의
 *   SQL Server 연결(jTDS)의 뷰·트리거 Modify가 쓴다 (결함 582, docs/chromite/model-fixes.md "일반 SQL Server 모델의 Modify와 카탈로그 없는 연결")
 * - 2026-12-20 Chromite: 수준(level)을 마음대로 받는 설명 문장 {@link #getLevelCommentStatement}. 트리거·인덱스·제약 조건·매개 변수·형식·
 *   시노님·DB 트리거의 설명도 같은 글로 쓴다. {@link #getCommentStatement}는 그것을 부른다(글은 같다) (결함 580,
 *   docs/chromite/mssql-schema-ddl.md "설명")
 * - 2026-12-20 Chromite: 데이터 소스와 DB 이름으로 쓰는 설명 문장 {@link #getLevelCommentStatement(JDBCDataSource, String, String, boolean, String...)}.
 *   일반 SQL Server 모델의 트리거·루틴·매개변수·시퀀스 DDL이 쓴다. 전용 모델의 메서드는 그것을 부른다(글은 같다) (결함 588,
 *   docs/chromite/model-fixes.md "일반 SQL Server 모델의 설명")
 * - 2026-12-20 Chromite: {@link #changeCreateToAlterDDL}와 {@link #changeCreateToCreateOrReplace}가 문장의 CREATE만 바꿈({@link #findCreateKeyword}).
 *   글에서 처음 나오는 CREATE를 바꿔, 정의 앞 주석에 CREATE가 있으면 주석이 바뀌고 문장은 CREATE 그대로였다. 소문자 {@code create or alter}는
 *   {@code ALTER or alter}가 되었다 (결함 602, docs/chromite/mssql-schema-ddl.md "CREATE를 ALTER로")
 * - 2026-12-20 Chromite: 테이블 통계 문장({@link #prepareTableStatisticLoadStatement})이 스키마·테이블을 이름으로 찾고(DB가 없으면 세션의 DB),
 *   테이블마다 한 행(힙·클러스터형 인덱스의 모든 파티션 행 수, 모든 페이지)을 돌려주며, 매개변수를 넣다 실패하면 문장을 닫음. 일반 공급자의
 *   SQL Server 테이블을 {@code SQLServerTable}로 바꾸다 ClassCastException이 나 통계가 비고 문장이 열린 채 남았다. 파티션·필터 인덱스가 있는
 *   테이블은 행 수별로 여러 행이 나와 한 파티션·인덱스의 값이 보였다 (결함 620, docs/chromite/model-fixes.md "일반 SQL Server 모델의 테이블 통계")
 * - 2026-12-21 Chromite: Sybase 테이블 통계 문장이 테이블을 {@code o.name}으로 찾고 그것으로 정렬함. 작은따옴표의 {@code 'name'}은 ASE에서 글자라
 *   한 테이블을 읽으면 행이 없었다. SQL Server 문장이 모든 페이지 수를 {@code pages}로 돌려줌 (결함 623, docs/chromite/model-fixes.md
 *   "일반 SQL Server 모델의 테이블 통계")
 * - 2026-12-25 Chromite: 정의가 없으면 카탈로그로 까닭을 가림({@link #explainMissingDefinition}): 없는 개체는 오류, 암호화·권한 없음·T-SQL 원본이
 *   없는 개체(CLR, 확장 프로시저)는 저마다의 주석, 시스템 모듈은 그 정의. 전에는 지운 개체도 "암호화되었거나 권한이 없음" 주석이 DDL로
 *   보였다 (결함 707, docs/chromite/schema-compare.md "읽을 수 없는 정의")
 * - 2026-12-27 Chromite: 문자열 리터럴 안에 쓸 글 {@link #escapeLiteral}. 서버가 줄 이음으로 지우는 줄바꿈 앞 역슬래시를 지킨다. 방언과,
 *   방언 없이 T-SQL을 쓰는 에이전트·백업·로그·유지 관리가 쓴다 (작업 857, docs/chromite/model-fixes.md "SQL Server 문자열의 줄 이음")
 * - 2026-12-28 Chromite: Babelfish인지는 서버의 답으로({@link #isBabelfish}). 드라이버로 묻는 것은 복사한 드라이버도 알아봄. 맞는 드라이버가 없던
 *   Fabric 확인은 지움 (작업 954, docs/chromite/sqlserver-server-kind.md)
 * - 2026-12-28 Chromite: 부르는 곳이 없던 {@code isDriverGeneric}을 지움 (작업 1038)
 * - 2026-12-29 Chromite: {@link #isDriverMicrosoft} (작업 1255, docs/chromite/swing-data-transfer.md "SQL Server에서 반올림되던 소수")
 * - 2026-12-29 Chromite: 서버의 이름은 따옴표로 싸인 것처럼 보여도 다시 쌈. 다른 객체를 가리켰다 (작업 869 PR 2,
 *   docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-30 Chromite: 정의를 읽지 못한 까닭의 주석은 이름에 줄바꿈이 있어도 한 줄 (작업 1324,
 *   docs/chromite/script-comments.md)
 */
public class SQLServerUtils {

    private static final Log log = Log.getLog(SQLServerUtils.class);

    private static final String KEYWORD_CREATE = "CREATE";

    private static final Pattern CROSS_DATABASE_QUERY_ERROR_PATTERN =
        Pattern.compile("Reference to database and/or server name in '([^']+)' is not supported in this version of SQL Server\\.");

    private static final Pattern TEMPDB_TABLE_NAME_PATTERN =
        Pattern.compile("^(#.*?)_*[0-9A-Z]{12}$");

    private static final Pattern LINE_CONTINUATION_PATTERN =
        Pattern.compile("\\\\(?:(\r\n|\n)|(\r))");

    /**
     * The text between the quotes of a T-SQL literal that gives the value back.
     * <p>
     * In a literal the server removes a backslash together with the line break (LF or CRLF) after it, and only the backslash
     * before a lone CR. A second backslash and a second break are written, so the pair that is removed is the added one.
     * The value stays in one literal: parts joined with {@code +} are cut at 8,000 bytes.
     */
    @NotNull
    public static String escapeLiteral(@NotNull String text) {
        return LINE_CONTINUATION_PATTERN.matcher(text.replace("'", "''")).replaceAll("\\\\\\\\$1$1$2");
    }

    public static boolean isDriverSqlServer(DBPDriver driver) {
        return driver.getSampleURL().contains(":sqlserver");
    }

    /**
     * The Azure SQL drivers and copies of them. What the server is, {@link SQLServerDataSource#isAzureDatabase} answers.
     */
    public static boolean isDriverAzure(@NotNull DBPDriver driver) {
        return driver.matchesId(SQLServerConstants.DRIVER_AZURE) || driver.matchesId(SQLServerConstants.DRIVER_AZURE_GENERIC);
    }

    /**
     * The Babelfish driver and copies of it: for a connection that is not open. An open one is asked with {@link #isBabelfish}.
     */
    public static boolean isDriverBabelfish(@NotNull DBPDriver driver) {
        return driver.matchesId(SQLServerConstants.DRIVER_BABELFISH);
    }

    /**
     * Whether the server is Babelfish, whichever driver connected to it.
     */
    public static boolean isBabelfish(@Nullable DBPDataSource dataSource) {
        return dataSource instanceof SQLServerDataSource sqlServer && sqlServer.isBabelfish();
    }

    public static boolean isDriverJtds(DBPDriver driver) {
        return driver.getSampleURL().startsWith("jdbc:jtds");
    }

    /**
     * Microsoft's driver. {@link #isDriverSqlServer} also takes jTDS for SQL Server, which declares parameters in its own way.
     */
    public static boolean isDriverMicrosoft(@NotNull DBPDriver driver) {
        return isDriverSqlServer(driver) && !isDriverJtds(driver);
    }

    public static boolean isWindowsAuth(DBPConnectionConfiguration connectionInfo) {
        return CommonUtils.toBoolean(connectionInfo.getProviderProperty(SQLServerConstants.PROP_CONNECTION_WINDOWS_AUTH)) ||
                CommonUtils.toBoolean(connectionInfo.getProperties().get(SQLServerConstants.PROP_CONNECTION_INTEGRATED_SECURITY));
    }

    public static boolean isActiveDirectoryAuth(DBPConnectionConfiguration connectionInfo) {
        return SQLServerConstants.AUTH_ACTIVE_DIRECTORY_PASSWORD.equals(
            connectionInfo.getProperty(SQLServerConstants.PROP_CONNECTION_AUTHENTICATION));
    }

    public static void setCurrentDatabase(JDBCSession session, String schema) throws SQLException {
        JDBCUtils.executeSQL(session,
            "use " + session.getDataSource().getSQLDialect().getQuotedObjectName(schema));
    }

    public static void setCurrentSchema(JDBCSession session, String currentUser, String schema) throws SQLException {
        if (!CommonUtils.isEmpty(currentUser)) {
            JDBCUtils.executeSQL(session,
                "alter user " + session.getDataSource().getSQLDialect().getQuotedObjectName(currentUser) +
                    " with default_schema = " + session.getDataSource().getSQLDialect().getQuotedObjectName(schema));
        }
    }

    public static String getCurrentUser(JDBCSession session) throws SQLException {
        /* dead code! */
        // See https://stackoverflow.com/questions/4101863/sql-server-current-user-name
        return JDBCUtils.queryString(
            session,
            "select original_login()");
    }

    public static String getCurrentDatabase(JDBCSession session) throws SQLException {
        /* dead code! */
        return JDBCUtils.queryString(
            session,
            "select db_name()");
    }

    public static String getCurrentSchema(JDBCSession session) throws SQLException {
        /* dead code! */
        return JDBCUtils.queryString(
            session,
            "select schema_name()");
    }

    public static boolean isShowAllSchemas(DBPDataSource dataSource) {
        final DBPDataSourceContainer container = dataSource.getContainer();
        if (isBabelfish(dataSource))
            return true;
        return CommonUtils.toBoolean(container.getConnectionConfiguration().getProviderProperty(SQLServerConstants.PROP_SHOW_ALL_SCHEMAS));
    }

    /**
     * Checks whether the {@code nchar} and {@code nvarchar} are stored in the UCS-2 encoding
     * which uses a byte-pair for representing a code point of the text.
     * <p>
     * Some databases return size of a given column in bytes, and in such case
     * it must be divided by {@code 2} to compensate the encoding.
     */
    public static boolean isUnicodeCharStoredAsBytePairs(@NotNull DBPDataSource dataSource) {
        return !isDriverAzure(dataSource.getContainer().getDriver());
    }

    public static int getDisplayMaxLength(@NotNull DBPDataSource dataSource, @NotNull String typeName, int rawMaxLength) {
        if (rawMaxLength > 0 && isUnicodeCharStoredAsBytePairs(dataSource)) {
            if (typeName.equals(SQLServerConstants.TYPE_NVARCHAR) || typeName.equals(SQLServerConstants.TYPE_NCHAR)) {
                // https://docs.microsoft.com/en-us/sql/t-sql/data-types/nchar-and-nvarchar-transact-sql#arguments
                return rawMaxLength / 2;
            }
        }
        return rawMaxLength;
    }

    public static boolean supportsCrossDatabaseQueries(JDBCDataSource dataSource) {
        final DBPDriver driver = dataSource.getContainer().getDriver();
        if (isBabelfish(dataSource)) {
            return false;
        }
        boolean isSqlServer = isDriverSqlServer(driver);
        if (isSqlServer && !dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2005_VERSION_MAJOR,0)) {
            return false;
        }
        boolean isDriverAzure = isSqlServer && isDriverAzure(driver);
        if (isDriverAzure && !dataSource.isServerVersionAtLeast(SQLServerConstants.SQL_SERVER_2012_VERSION_MAJOR, 0)) {
            return false;
        }
        return true;
    }

    public static String getSystemSchemaFQN(
        @NotNull JDBCDataSource dataSource,
        @Nullable String catalog,
        @NotNull String systemSchema
    ) {
        return catalog != null && supportsCrossDatabaseQueries(dataSource) ?
                dataSource.getSQLDialect().getQuotedObjectName(catalog) + "." + systemSchema :
                systemSchema;
    }

    public static String getSystemTableName(SQLServerDatabase database, String tableName) {
        final SQLServerDataSource dataSource = database.getDataSource();
        if (dataSource.isBabelfish()) {
            switch (tableName) {
                case "default_constraints":
                    return "(SELECT CAST(CONCAT('DF_',  o.relname, '_', d.oid) AS VARCHAR(20)) AS name, d.oid AS object_id, CAST(NULL AS INT) AS principal_id, o.relnamespace AS schema_id, d.adrelid AS parent_object_id, CAST('D' AS CHAR(2)) AS type, CAST('DEFAULT_CONSTRAINT' AS VARCHAR(60)) AS type_desc, CAST(NULL AS sys.datetime) AS create_date, CAST(NULL AS sys.datetime) AS modified_date, CAST(0 AS sys.bit) AS is_ms_shipped, CAST(0 AS sys.bit) AS is_published, d.adnum AS parent_column_id, pg_get_expr( d.adbin, d.adrelid ) AS definition, d.adbin, CAST(1 AS sys.bit) AS is_system_named FROM pg_catalog.pg_attrdef AS d INNER JOIN pg_catalog.pg_class AS o ON d.adrelid = o.oid) AS";
                case "check_constraints":
                    return "(SELECT CAST(c.conname AS sys.sysname) AS name, CAST(oid AS INTEGER) AS object_id, CAST(c.connamespace AS INTEGER) AS principal_id, CAST(c.connamespace AS INTEGER) AS schema_id, CAST(conrelid AS INTEGER) AS parent_object_id, CAST('C' AS CHAR(2)) AS type, CAST('CHECK_CONSTRAINT' AS VARCHAR(60)) AS type_desc, CAST(NULL AS sys.datetime) AS create_date, CAST(NULL AS sys.datetime) AS modify_date, CAST(0 AS sys.bit) AS is_ms_shipped, CAST(0 AS sys.bit) AS is_published, CAST(0 AS sys.bit) AS is_schema_published, CAST(0 AS sys.bit) AS is_disabled, CAST(0 AS sys.bit) AS is_not_for_replication, CAST(0 AS sys.bit) AS is_not_trusted, (SELECT TOP(1) CAST(parent_column_id AS INTEGER) FROM unnest(c.conkey) parent_column_id), CAST(pg_get_constraintdef(c.oid) AS text) AS definition, CAST(1 AS sys.bit) AS uses_database_collation, CAST(0 AS sys.bit) AS is_system_named FROM pg_catalog.pg_constraint AS c WHERE c.contype = 'c' AND c.conrelid <> 0) AS";
                case "index_columns":
                    return "(SELECT i.indrelid AS object_id , i.indexrelid AS index_id , a.attrelid AS index_column_id , a.attnum AS column_id , a.attnum AS key_ordinal , CAST(0 AS SMALLINT) AS partition_ordinal , CAST(0 AS SMALLINT) AS is_descending_key , CAST(1 AS SMALLINT) AS is_included_column FROM pg_index AS i INNER JOIN pg_catalog.pg_attribute a ON i.indexrelid = a.attrelid) AS";
                case "computed_columns":
                    return "(SELECT d.adrelid AS object_id, a.attname AS name, a.attnum AS column_id, a.atttypid AS system_type_id, a.atttypid AS user_type_id, CAST(0 AS SMALLINT) AS is_persisted, CAST(1 AS SMALLINT) AS is_computed, CAST(1 AS SMALLINT) AS uses_database_collation, pg_get_expr(d.adbin, d.adrelid) AS definition FROM pg_attrdef d JOIN pg_attribute a ON d.adrelid = a.attrelid AND d.adnum = a.attnum WHERE a.attgenerated = 's') AS";
                case "all_columns":
                    return "(SELECT c.oid AS object_id, a.attname AS name, a.attnum AS column_id, t.oid AS system_type_id, t.oid AS user_type_id, a.attlen AS max_length, CAST(NULL AS INTEGER) AS precision, CAST(NULL AS INTEGER) AS scale, coll.collname AS collation_name, (CASE a.attnotnull WHEN TRUE THEN 0 ELSE 1 END) AS is_nullable, 0 AS is_ansi_padded, 0 AS is_rowguidcol, 0 AS is_identity, 0 AS is_computed, 0 AS is_filestream, 0 AS is_replicated, 0 AS is_non_sql_subscribed, 0 AS is_merge_published, 0 AS is_dts_replicated, 0 AS is_xml_document, 0 AS xml_collection_id, COALESCE(d.oid, CAST(0 AS oid)) AS default_object_id, COALESCE((SELECT TOP(1) pg_constraint.oid FROM pg_constraint WHERE pg_constraint.conrelid = t.oid AND pg_constraint.contype = 'c' AND array_position(pg_constraint.conkey, a.attnum) IS NOT NULL), CAST(0 AS oid)) AS rule_object_id, 0 AS is_sparse, 0 AS is_column_set, 0 AS generated_always_type, CAST('NOT_APPLICABLE' AS VARCHAR(60)) AS generated_always_type_desc, CAST(NULL AS integer) AS encryption_type, CAST(NULL AS VARCHAR(64)) AS encryption_type_desc, CAST(NULL AS TEXT) AS encryption_algorithm_name, CAST(NULL AS INTEGER) AS column_encryption_key_id, CAST(NULL AS TEXT) AS column_encryption_key_database_name, 0 AS is_hidden, 0 AS is_masked FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid JOIN pg_type t ON t.oid = a.atttypid JOIN pg_namespace s ON s.oid = c.relnamespace LEFT JOIN pg_attrdef d ON c.oid = d.adrelid AND a.attnum = d.adnum LEFT JOIN pg_collation coll ON coll.oid = t.typcollation WHERE a.attnum > 0 AND a.attisdropped = FALSE AND (c.relkind = 'r' OR c.relkind = 'v' OR c.relkind = 'm' OR c.relkind = 'f' OR c.relkind = 'p') AND has_column_privilege(CONCAT(quote_ident(s.nspname), '.', quote_ident(c.relname)), a.attname, 'SELECT,INSERT,UPDATE,REFERENCES') = TRUE AND has_schema_privilege(s.oid, 'USAGE') = TRUE) AS";
                case "all_objects":
                    return "(SELECT t.name, t.object_id, t.principal_id, t.schema_id, t.parent_object_id, CAST('U' AS text) AS type, CAST('USER_TABLE' AS text) AS type_desc, t.create_date, t.modify_date, t.is_ms_shipped, t.is_published, t.is_schema_published FROM sys.tables t WHERE has_schema_privilege(t.schema_id, 'USAGE') = TRUE UNION ALL SELECT v.name, v.object_id, v.principal_id, v.schema_id, v.parent_object_id, CAST('V' AS text) AS type, CAST('VIEW' AS text) AS type_desc, v.create_date, v.modify_date, v.is_ms_shipped, v.is_published, v.is_schema_published FROM sys.all_views v WHERE has_schema_privilege(v.schema_id, 'USAGE') = TRUE UNION ALL SELECT f.name, f.object_id, f.principal_id, f.schema_id, f.parent_object_id, CAST('F' AS text) AS type, CAST('FOREIGN_KEY_CONSTRAINT' AS text) AS type_desc, f.create_date, f.modify_date, f.is_ms_shipped, f.is_published, f.is_schema_published FROM sys.foreign_keys f WHERE has_schema_privilege(f.schema_id, 'USAGE') = TRUE UNION ALL SELECT p.name, p.object_id, p.principal_id, p.schema_id, p.parent_object_id, CAST('PK' AS text) AS type, CAST('PRIMARY_KEY_CONSTRAINT' AS text) AS type_desc, p.create_date, p.modify_date, p.is_ms_shipped, p.is_published, p.is_schema_published FROM sys.key_constraints p WHERE has_schema_privilege(p.schema_id, 'USAGE') = TRUE UNION ALL SELECT pr.name, pr.object_id, pr.principal_id, pr.schema_id, pr.parent_object_id, pr.type, pr.type_desc, pr.create_date, pr.modify_date, pr.is_ms_shipped, pr.is_published, pr.is_schema_published FROM sys.procedures pr WHERE has_schema_privilege(pr.schema_id, 'USAGE') = TRUE UNION ALL SELECT p.relname AS name, p.oid AS object_id, CAST(NULL AS integer) AS principal_id, s.oid AS schema_id, 0 AS parent_object_id, CAST('SO' AS VARCHAR(2)) AS type, CAST('SEQUENCE_OBJECT' AS VARCHAR(60)) AS type_desc, CAST(NULL AS sys.datetime) AS create_date, CAST(NULL AS sys.datetime) AS modify_date, 0 AS is_ms_shipped, 0 AS is_published, 0 AS is_schema_published FROM pg_class p JOIN pg_namespace s ON s.oid = p.relnamespace WHERE s.nspname <> 'information_schema' AND s.nspname <> 'pg_catalog' AND p.relkind = 'S' AND has_schema_privilege(s.oid, 'USAGE') = TRUE) AS";
                case "indexes":
                    return "(SELECT i.indrelid AS object_id, c.relname AS name, CASE i.indisclustered WHEN TRUE THEN 1 ELSE 2 END AS type, CAST(CASE i.indisclustered WHEN TRUE THEN 'CLUSTERED' ELSE 'NONCLUSTERED' END AS VARCHAR(60)) AS type_desc, CASE i.indisunique WHEN TRUE THEN 1 ELSE 0 END AS is_unique, c.reltablespace AS data_space_id, 0 AS ignore_dup_key, CASE i.indisprimary WHEN TRUE THEN 1 ELSE 0 END AS is_primary_key, 1 AS is_unique_constraint, 0 AS fill_factor, 0 AS is_padded, CASE i.indisready WHEN TRUE THEN 0 ELSE 1 END AS is_disabled, 0 AS is_hypothetical, 1 AS allow_row_locks, 1 AS allow_page_locks, 0 AS has_filter, CAST(NULL AS TEXT) AS filter_definition, 0 AS auto_created, c.oid AS index_id FROM pg_class c JOIN pg_namespace s ON s.oid = c.relnamespace JOIN pg_index i ON i.indexrelid = c.oid LEFT JOIN pg_constraint constr ON constr.conindid = c.oid WHERE c.relkind = 'i' AND i.indislive = TRUE AND s.nspname <> 'information_schema' AND s.nspname <> 'pg_catalog') AS";
                case "extended_properties":
                    return "(SELECT CAST(1 AS SMALLINT) AS class, CAST('OBJECT_OR_COLUMN' AS VARCHAR(60)) AS class_desc, d.objoid AS major_id, d.objsubid AS minor_id, CAST('MS_Description' AS VARCHAR(128)) AS name, d.description AS value FROM pg_description d) AS";
                case "table_types":
                    return "(SELECT format_type(t.oid, NULL) AS name, t.oid AS system_type_id, t.oid AS user_type_id, s.oid AS schema_id, CAST(NULL AS INTEGER) AS principal_id, t.typlen AS max_length, 0 AS precision, 0 AS scale, c.collname AS collation_name, CASE t.typnotnull WHEN TRUE THEN 0 ELSE 1 END AS is_nullable, CASE t.typcategory WHEN CAST('U' AS CHAR) THEN 1 ELSE 0 END AS is_user_defined, 0 AS is_assembly_type, 0 AS default_object_id, 0 AS rule_object_id, 0 AS is_table_type, t.oid AS type_table_object_id, 0 AS is_memory_optimized FROM pg_type t JOIN pg_namespace s ON s.oid = t.typnamespace LEFT JOIN pg_collation c ON c.oid = t.typcollation) AS";
                case "all_parameters":
                    return "(SELECT parameters.object_id, parameters.name, parameters.parameter_id, parameters.system_type_id, parameters.user_type_id, CAST(CASE WHEN t.typlen < 0 THEN -1 ELSE t.typlen END AS smallint) AS max_length, CAST(0 AS sys.tinyint) AS precision, CAST(0 AS sys.tinyint) AS scale, CAST(CASE WHEN parameters.mode = 'o' OR parameters.mode = 'b' THEN 1 ELSE 0 END AS sys.bit) AS is_output, CAST(0 AS sys.bit) AS is_cursor_ref, CAST(0 AS sys.bit) AS has_default_value, CAST(0 AS sys.bit) AS is_xml_document, NULL AS default_value, CAST(0 AS sys.int) AS xml_collection_id, CAST(CASE WHEN parameters.mode <> 'o' AND parameters.mode <> 'b' THEN 1 ELSE 0 END AS sys.bit) AS is_readonly, CAST(1 AS sys.bit) AS is_nullable, CAST(1 AS sys.int) AS encryption_type, CAST(NULL AS sys.nvarchar(64)) AS encryption_type_desc, CAST(NULL AS sys.sysname) AS encryption_algorithm_name, CAST(NULL AS sys.int) AS column_encryption_key_id, CAST(NULL AS sys.sysname) AS column_encryption_key_database_name FROM (SELECT p.oid AS object_id, unnest(p.proargnames) AS name, generate_subscripts(p.proallargtypes, 1) AS parameter_id, unnest(p.proallargtypes) AS system_type_id, unnest(p.proallargtypes) AS user_type_id, unnest(p.proargmodes) AS mode FROM pg_catalog.pg_proc p UNION ALL SELECT p.oid AS object_id, '' AS name, 0 AS parameter_id, p.prorettype AS system_type_id, p.prorettype AS user_type_id, 'o' AS mode FROM pg_catalog.pg_proc p) AS parameters INNER JOIN pg_type t ON t.oid = parameters.user_type_id) AS";
                case "synonyms":
                    return "(SELECT TOP 0 *, CAST('' AS sys.nvarchar(1035)) AS base_object_name FROM sys.objects WHERE type = 'SN') AS";
                case "sequences":
                    return "(SELECT TOP 0 *, CAST(0 AS sys.SQL_VARIANT) AS start_value, CAST(1 AS sys.SQL_VARIANT) AS increment, CAST(0 AS sys.SQL_VARIANT) AS minimum_value, CAST(1 AS sys.SQL_VARIANT) AS maximum_value, CAST(0 AS sys.bit) AS is_cycling, CAST(0 AS sys.bit) AS is_cached, CAST(NULL AS INT) AS cache_size, CAST(to_regtype('int') AS sys.int) AS system_type_id, CAST(to_regtype('int') AS sys.int) AS user_type_id, CAST(1 AS sys.tinyint) AS precision, CAST(0 AS sys.tinyint) AS scale, CAST(0 AS sys.SQL_VARIANT) AS current_value, CAST(0 AS sys.bit) AS is_exhausted, CAST(NULL AS sys.SQL_VARIANT) AS last_used_value FROM sys.objects WHERE type = 'SO') AS";
                case "triggers":
                    return "(SELECT name, object_id, CAST(1 AS sys.bit) AS parent_class, CAST('OBJECT_OR_COLUMN' AS sys.nvarchar(60)) AS parent_class_desc, parent_object_id AS parent_id, type, type_desc, create_date, modify_date, is_ms_shipped, CAST(0 AS sys.bit) AS is_disabled, CAST(1 AS sys.bit) AS is_not_for_replication, CAST(0 AS sys.bit) AS is_instead_of_trigger FROM sys.objects WHERE type = 'TR' OR type = 'TA') AS";
                case "allocation_units":
                case "partitions":
                case "master_files":
                    // not expected to be necessary, usage should be disabled
                    log.debug("Babelfish doesn't currently provide filesystem information for " + tableName + "!");
                    break;
                default:
                    break;
            }
        }
        return SQLServerUtils.getSystemSchemaFQN(dataSource, database.getName(), SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA) + "." + tableName;
    }

    /**
     * The system table of the database, or of the session's database when there is no database object (a generic
     * connection without catalogs, driver parameter {@code omit-catalog}).
     */
    public static String getSystemTableFQN(@NotNull JDBCDataSource dataSource, @Nullable DBSCatalog database, @NotNull String tableName, boolean isSQLServer) {
        return SQLServerUtils.getSystemSchemaFQN(
            dataSource,
            database == null ? null : database.getName(),
            isSQLServer? SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA : SQLServerConstants.SYBASE_SYSTEM_SCHEMA)
            + "." + tableName;
    }

    public static String getExtendedPropsTableName(SQLServerDatabase database) {
        return getSystemTableName(database, SQLServerConstants.SYS_TABLE_EXTENDED_PROPERTIES);
    }

    public static DBSForeignKeyModifyRule getForeignKeyModifyRule(int actionNum) {
        switch (actionNum) {
            case 0: return DBSForeignKeyModifyRule.NO_ACTION;
            case 1: return DBSForeignKeyModifyRule.CASCADE;
            case 2: return DBSForeignKeyModifyRule.SET_NULL;
            case 3: return DBSForeignKeyModifyRule.SET_DEFAULT;
            default:
                return DBSForeignKeyModifyRule.NO_ACTION;
        }
    }

    @NotNull
    public static String extractSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerObject object
    ) throws DBException {
        SQLServerDataSource dataSource = object.getDataSource();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Read source code")) {
            String sqlQuery = selectObjectDefinitionDescriptionSQL(monitor, object, false);
            return doRequestObjectDefinition(session, object, sqlQuery);
        } catch (SQLException e) {
            try (JDBCSession session = DBUtils.openMetaSession(monitor, dataSource, "Read source code fallback to default function")) {
                String sqlQuery = selectObjectDefinitionDescriptionSQL(monitor, object, true);
                return doRequestObjectDefinition(session, object, sqlQuery);
            } catch (SQLException secondException) {
                throw new DBDatabaseException(secondException, dataSource);
            }
        }
    }

    /**
     * Generates SQL for selecting the Transact-SQL source text of the definition of a specified object.
     * After call to DB might return NULL on error or if a caller does not have permission to view the object definition.
     *
     * @param object to get definition
     * @param useDefaultFunction if true will always fall back to default function
     * @return select function with single string column containing object definition
     */
    @NotNull
    public static String selectObjectDefinitionDescriptionSQL(
        @NotNull DBRProgressMonitor monitor,
        @NotNull SQLServerObject object,
        boolean useDefaultFunction
    ) {
        long objectId = object.getObjectId();
        Optional<SQLServerDatabase> database = Optional.ofNullable(object.getDatabase());
        SQLServerDataSource dataSource = database.map(SQLServerDatabase::getDataSource).orElseGet(object::getDataSource);
        String systemSchema = getSystemSchemaFQN(
            dataSource,
            database.map(SQLServerDatabase::getName).orElse(null),
            SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA
        );

        return !useDefaultFunction
            && (dataSource.isDataWarehouseServer(monitor) || isDriverAzure(dataSource.getContainer().getDriver()))
            ? "SELECT OBJECT_DEFINITION(%d)".formatted(objectId)
            : "SELECT definition FROM " + systemSchema + ".sql_modules WHERE object_id = %d".formatted(objectId);
    }

    /**
     * Name of the stored procedure that applies a comment change: an emptied comment is dropped
     * rather than stored as an empty extended property.
     */
    @NotNull
    public static String getCommentProcedureName(@Nullable String description, boolean commentSet) {
        if (CommonUtils.isEmpty(description)) {
            return "sp_dropextendedproperty";
        }
        return commentSet ? "sp_updateextendedproperty" : "sp_addextendedproperty";
    }

    /**
     * Value argument of a comment change, empty for a comment that is being dropped.
     */
    @NotNull
    public static String getCommentValueArgument(@NotNull DBPDataSource dataSource, @Nullable String description) {
        if (CommonUtils.isEmpty(description)) {
            return "";
        }
        return ", " + SQLUtils.quoteString(dataSource, description);
    }

    /**
     * The statement that sets, changes or drops ({@link #getCommentProcedureName}) the description (MS_Description) of a
     * schema, of an object of it or of a column of the object. The procedure is the one of the object's database
     * ({@link #getSystemTableName}), so the statement works on that database from any other one.
     *
     * @param objectType the object's level-1 type (table, view, procedure, function), null for the schema itself
     * @param columnName the column, null for the object itself
     */
    @NotNull
    public static String getCommentStatement(
        @NotNull SQLServerDatabase database,
        @Nullable String description,
        boolean commentSet,
        @NotNull String schemaName,
        @Nullable String objectType,
        @Nullable String objectName,
        @Nullable String columnName
    ) {
        // The levels of getLevelCommentStatement: the text is the same
        if (objectType == null || objectName == null) {
            return getLevelCommentStatement(database, description, commentSet, "schema", schemaName);
        }
        if (columnName == null) {
            return getLevelCommentStatement(database, description, commentSet, "schema", schemaName, objectType, objectName);
        }
        return getLevelCommentStatement(database, description, commentSet, "schema", schemaName, objectType, objectName, "column", columnName);
    }

    /**
     * {@link #getCommentStatement} of the item the levels name: the level types and names of {@code sp_addextendedproperty}
     * in pairs, from level 0. Most items start with {@code 'schema', name} (a type: {@code 'type'} at level 1; an index, a
     * constraint, a DML trigger: {@code 'index'}, {@code 'constraint'}, {@code 'trigger'} at level 2 under their table or
     * view; a routine's parameter: {@code 'parameter'} under the routine); a database trigger is {@code 'trigger', name}
     * at level 0.
     */
    @NotNull
    public static String getLevelCommentStatement(
        @NotNull SQLServerDatabase database,
        @Nullable String description,
        boolean commentSet,
        @NotNull String... levels
    ) {
        return getLevelCommentStatement(database.getDataSource(), database.getName(), description, commentSet, levels);
    }

    /**
     * {@link #getLevelCommentStatement(SQLServerDatabase, String, boolean, String...)} for a connection that is no
     * {@link SQLServerDataSource} (the generic provider's SQL Server entries): the procedure of the database named
     * {@code databaseName}, or with none (a connection without catalogs) the one of the database the session is in.
     */
    @NotNull
    public static String getLevelCommentStatement(
        @NotNull JDBCDataSource dataSource,
        @Nullable String databaseName,
        @Nullable String description,
        boolean commentSet,
        @NotNull String... levels
    ) {
        StringBuilder sql = new StringBuilder("EXEC ")
            .append(getSystemSchemaFQN(dataSource, databaseName, SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA))
            .append(".").append(getCommentProcedureName(description, commentSet))
            .append(" '").append(SQLServerConstants.PROP_MS_DESCRIPTION).append("'")
            .append(getCommentValueArgument(dataSource, description));
        for (int i = 0; i + 1 < levels.length; i += 2) {
            sql.append(",").append(" '").append(levels[i]).append("', ").append(SQLUtils.quoteString(dataSource, levels[i + 1]));
        }
        return sql.toString();
    }

    /**
     * A view's, routine's or trigger's DDL with the statements of its descriptions after it, in a batch of their own: CREATE
     * VIEW, PROCEDURE, FUNCTION and TRIGGER must be the only statement of their batch, and a module's body runs to the end
     * of it. The text stays as it is without statements, without a batch delimiter in the dialect, and when it is only
     * comments (a definition the server does not give: no object is created, so there is nothing to describe).
     */
    @NotNull
    public static String appendCommentBatch(@NotNull SQLDialect dialect, @NotNull String ddl, @NotNull List<String> statements) {
        String[] batchDelimiters = dialect.getBatchDelimiters();
        if (statements.isEmpty() || ArrayUtils.isEmpty(batchDelimiters) || CommonUtils.isEmptyTrimmed(SQLUtils.stripComments(dialect, ddl))) {
            return ddl;
        }
        String delimiter = SQLUtils.getDefaultScriptDelimiter(dialect);
        StringBuilder sql = new StringBuilder(ddl.stripTrailing()).append("\n").append(batchDelimiters[0]).append("\n");
        for (String statement : statements) {
            sql.append(statement).append(delimiter).append("\n");
        }
        return sql.toString();
    }

    /**
     * A DDL whose statement need not stand alone in its batch (CREATE TYPE, SYNONYM, INDEX) with the statements of its
     * descriptions after it in the same batch, each ended with a semicolon. The DDL is ended with a semicolon first when it
     * has none (an alias type's or an index's definition), so that each statement is one of its own. The text stays as it
     * is without statements.
     */
    @NotNull
    public static String appendCommentStatements(@NotNull String ddl, @NotNull List<String> statements) {
        if (statements.isEmpty()) {
            return ddl;
        }
        StringBuilder sql = new StringBuilder(ddl.stripTrailing());
        if (sql.length() > 0 && sql.charAt(sql.length() - 1) != ';') {
            sql.append(';');
        }
        for (String statement : statements) {
            sql.append("\n").append(statement).append(";");
        }
        return sql.toString();
    }

    /**
     * The statements of the descriptions of a table or view and its columns for its DDL, in that order: sp_addextendedproperty
     * of each description that is set ({@link #getCommentStatement}).
     */
    @NotNull
    public static List<String> getTableCommentStatements(@NotNull DBRProgressMonitor monitor, @NotNull SQLServerTableBase table) throws DBException {
        List<String> statements = new ArrayList<>();
        String objectType = table.isView() ? "view" : "table";
        if (!CommonUtils.isEmpty(table.getDescription())) {
            statements.add(getCommentStatement(table.getDatabase(), table.getDescription(), false,
                table.getSchema().getName(), objectType, table.getName(), null));
        }
        for (SQLServerTableColumn column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
            if (!CommonUtils.isEmpty(column.getDescription())) {
                statements.add(getCommentStatement(table.getDatabase(), column.getDescription(), false,
                    table.getSchema().getName(), objectType, table.getName(), column.getName()));
            }
        }
        return statements;
    }

    public static boolean isCommentSet(DBRProgressMonitor monitor, SQLServerDatabase database, SQLServerObjectClass objectClass, long majorId, long minorId) {
        try (JDBCSession session = DBUtils.openMetaSession(monitor, database, "Check extended property")) {
            try (JDBCPreparedStatement dbStat = session.prepareStatement(
                "SELECT 1 FROM "+ SQLServerUtils.getExtendedPropsTableName(database) +
                " WHERE [class] = ? AND [major_id] = ? AND [minor_id] = ? AND [name] = N'MS_Description'")) {
                dbStat.setInt(1, objectClass.getClassId());
                dbStat.setLong(2, majorId);
                dbStat.setLong(3, minorId);
                try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                    if (dbResult.next()) {
                        return true;
                    }
                    return false;
                }
            }
        } catch (Throwable e) {
            log.debug("Error checking extended property in dictionary", e);
            return false;
        }
    }

    /**
     * Checks through the given context, so an unqualified extended properties table resolves in the same database
     * the change is written to, and reports a failed check instead of treating it as an absent property.
     */
    public static boolean isCommentSet(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull SQLServerDatabase database,
        @NotNull SQLServerObjectClass objectClass,
        long majorId,
        long minorId
    ) throws DBCException {
        try (JDBCSession session = (JDBCSession) executionContext.openSession(monitor, DBCExecutionPurpose.META, "Check extended property");
             JDBCPreparedStatement dbStat = session.prepareStatement(
                 "SELECT 1 FROM " + SQLServerUtils.getExtendedPropsTableName(database) +
                     " WHERE [class] = ? AND [major_id] = ? AND [minor_id] = ? AND [name] = N'MS_Description'"))
        {
            dbStat.setInt(1, objectClass.getClassId());
            dbStat.setLong(2, majorId);
            dbStat.setLong(3, minorId);
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                return dbResult.next();
            }
        } catch (SQLException e) {
            throw new DBCException(e, executionContext);
        }
    }

    @NotNull
    public static SQLServerAuthentication detectAuthSchema(DBPConnectionConfiguration connectionInfo) {
        // Detect auth schema
        // Now we use only PROP_AUTHENTICATION but here we support all legacy SQL Server configs
        SQLServerAuthentication auth = isWindowsAuth(connectionInfo) ? SQLServerAuthentication.WINDOWS_INTEGRATED :
            (isActiveDirectoryAuth(connectionInfo) ? SQLServerAuthentication.AD_PASSWORD : SQLServerAuthentication.SQL_SERVER_PASSWORD);

        {
            String authProp = connectionInfo.getProviderProperty(SQLServerConstants.PROP_AUTHENTICATION);
            if (authProp != null) {
                try {
                    auth = SQLServerAuthentication.valueOf(authProp);
                } catch (IllegalArgumentException e) {
                    log.warn("Bad auth schema: " + authProp);
                }
            }
        }

        return auth;
    }

    /**
     * Replaces the "CREATE" keyword in the given DDL statement with an appropriate alternative.
     * <p>
     * If the data source version is 16 or above (SQL Server 2016 SP1+) and the driver is not
     * the native SQL Server JDBC driver, the "CREATE" keyword is replaced with "CREATE OR ALTER".
     * Otherwise, it is replaced with "ALTER".
     * <p>
     * If the statement already starts with "CREATE OR ALTER", no replacement is performed. Only the statement's own keyword is
     * replaced ({@link #findCreateKeyword}): the comments before it are kept as they are.
     */
    @NotNull
    public static String changeCreateToAlterDDL(
        @NotNull SQLServerDataSource dataSource,
        @NotNull String ddl
    ) {
        var replacement = dataSource.isAtLeastV16() && !SQLServerUtils.isDriverSqlServer(dataSource.getContainer().getDriver())
            ? "CREATE OR ALTER" : "ALTER";
        return changeCreateTo(dataSource.getSQLDialect(), ddl, replacement, "ALTER");
    }

    /**
     * Replaces the "CREATE" keyword of the given DDL statement with "ALTER", as {@link #changeCreateToAlterDDL(SQLServerDataSource, String)}
     * for a connection that is no {@link SQLServerDataSource} (the generic provider's SQL Server entries): ALTER runs on every
     * SQL Server version. If the statement already starts with "CREATE OR ALTER", no replacement is performed. The comments
     * before the statement are kept as they are.
     */
    @NotNull
    public static String changeCreateToAlterDDL(
        @NotNull SQLDialect sqlDialect,
        @NotNull String ddl
    ) {
        return changeCreateTo(sqlDialect, ddl, "ALTER", "ALTER");
    }

    /**
     * To change original database sql with the "create" word to the "create or replace" for altering (Sybase). Only the
     * statement's own keyword is replaced ({@link #findCreateKeyword}): the comments before it are kept as they are.
     *
     * @param sql string query (can be nullable, will be checked)
     * @return changed SQL or original SQL if it does not start with "create" or already starts with "create or replace"
     */
    @Nullable
    public static String changeCreateToCreateOrReplace(@NotNull SQLDialect sqlDialect, @Nullable String sql) {
        return CommonUtils.isEmpty(sql) ? sql : changeCreateTo(sqlDialect, sql, "create or replace", "REPLACE");
    }

    /**
     * The DDL with its statement's CREATE keyword replaced, or the DDL as it is when the statement does not start with CREATE or
     * already starts with {@code CREATE OR <orKeyword>}.
     */
    @NotNull
    private static String changeCreateTo(
        @NotNull SQLDialect sqlDialect,
        @NotNull String ddl,
        @NotNull String replacement,
        @NotNull String orKeyword
    ) {
        int createPos = findCreateKeyword(sqlDialect, ddl, orKeyword);
        if (createPos < 0) {
            return ddl;
        }
        return ddl.substring(0, createPos) + replacement + ddl.substring(createPos + KEYWORD_CREATE.length());
    }

    /**
     * The position of the statement's CREATE keyword in a module definition, or -1 when the statement does not start with
     * CREATE or already starts with {@code CREATE OR <orKeyword>}.
     * <p>
     * The server keeps a module's definition from the start of its batch, so the comments before the statement are part of it
     * and may hold the word CREATE (a header comment, a commented-out older version). The keyword is therefore the first word
     * after the leading white space and comments, found by one pass over them with the dialect's comment markers; a text search
     * would change a word of a comment, and a pattern over the whole text could backtrack on long comments.
     */
    private static int findCreateKeyword(@NotNull SQLDialect dialect, @NotNull String ddl, @NotNull String orKeyword) {
        int createPos = skipWhiteSpaceAndComments(dialect, ddl, 0);
        if (!isKeywordAt(dialect, ddl, createPos, KEYWORD_CREATE)) {
            return -1;
        }
        int orPos = skipWhiteSpaceAndComments(dialect, ddl, createPos + KEYWORD_CREATE.length());
        if (isKeywordAt(dialect, ddl, orPos, SQLConstants.KEYWORD_OR) &&
            isKeywordAt(dialect, ddl, skipWhiteSpaceAndComments(dialect, ddl, orPos + SQLConstants.KEYWORD_OR.length()), orKeyword)
        ) {
            return -1;
        }
        return createPos;
    }

    /**
     * The position of the first character from {@code pos} on that is neither white space nor in a comment (the text's length if
     * there is none).
     */
    private static int skipWhiteSpaceAndComments(@NotNull SQLDialect dialect, @NotNull String text, int pos) {
        Pair<String, String> blockComment = dialect.getMultiLineComments();
        List<String> lineComments = ArrayUtils.safeArray(dialect.getSingleLineComments());
        while (pos < text.length()) {
            if (Character.isWhitespace(text.charAt(pos))) {
                pos++;
            } else if (blockComment != null && text.startsWith(blockComment.getFirst(), pos)) {
                pos = skipBlockComment(text, pos, blockComment.getFirst(), blockComment.getSecond());
            } else if (startsWithLineComment(text, pos, lineComments)) {
                int lineEnd = text.indexOf('\n', pos);
                pos = lineEnd < 0 ? text.length() : lineEnd + 1;
            } else {
                break;
            }
        }
        return pos;
    }

    /**
     * The position after the block comment that starts at {@code pos}. T-SQL nests block comments, so the comment ends where its
     * outermost end marker is (the text's length if it is not closed).
     */
    private static int skipBlockComment(@NotNull String text, int pos, @NotNull String start, @NotNull String end) {
        int depth = 0;
        while (pos < text.length()) {
            if (text.startsWith(start, pos)) {
                depth++;
                pos += start.length();
            } else if (text.startsWith(end, pos)) {
                depth--;
                pos += end.length();
                if (depth == 0) {
                    break;
                }
            } else {
                pos++;
            }
        }
        return pos;
    }

    private static boolean startsWithLineComment(@NotNull String text, int pos, @NotNull List<String> lineComments) {
        for (String lineComment : lineComments) {
            if (!CommonUtils.isEmpty(lineComment) && text.startsWith(lineComment, pos)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isKeywordAt(@NotNull SQLDialect dialect, @NotNull String text, int pos, @NotNull String keyword) {
        int end = pos + keyword.length();
        return text.regionMatches(true, pos, keyword, 0, keyword.length()) && (end == text.length() || !dialect.isWordPart(text.charAt(end)));
    }

    public static boolean isTableType(@Nullable SQLServerTableBase table) {
        return table instanceof SQLServerTableType;
    }

    public static SQLServerTableBase getTableFromQuery(DBCSession session, SQLQuery sqlQuery, SQLServerDataSource dataSource) throws DBException, SQLException {
        DBCEntityMetaData singleSource = sqlQuery.getEntityMetadata(false);
        String catalogName = null;
        if (singleSource != null) {
            catalogName = singleSource.getCatalogName();
        }
        Connection original = null;
        if (session instanceof JDBCConnectionImpl) {
            original = ((JDBCConnectionImpl) session).getOriginal();
        }
        if (catalogName == null && original != null) {
            catalogName = original.getCatalog();
        }
        if (catalogName != null) {
            SQLServerDatabase database = dataSource.getDatabase(catalogName);
            String schemaName = null;
            if (singleSource != null) {
                schemaName = singleSource.getSchemaName();
            }
            if (schemaName == null && original != null) {
                schemaName = original.getSchema();
            }
            if (database != null && schemaName != null) {
                SQLServerSchema schema = database.getSchema(schemaName);
                if (schema != null && singleSource != null) {
                    return schema.getTable(session.getProgressMonitor(), singleSource.getEntityName());
                }
            }
        }
        return null;
    }

    /**
     * The statement that reads the statistics of the tables of a schema, or of one table: per table its name, {@code rows},
     * {@code pages}, {@code totalSize} (SQL Server: KB; Sybase: bytes) and (SQL Server) {@code usedSize} in KB, so that the
     * size is the pages times the page size on both. The SQL Server model and the generic model's SQL Server and
     * Sybase entries share it, so it takes only what both table types have: the database (null: the session's database, a
     * connection without catalogs), the schema and the table name. SQL Server finds the schema by name: the generic model
     * has no schema id for a schema read through JDBC metadata, and its tables have no object id.
     * <p>
     * SQL Server: one row per table. Rows are those of the heap or clustered index (index 0 or 1) over all partitions;
     * sizes are all pages of all indexes, partitions and allocation units (in-row, row-overflow, LOB), as
     * {@code sp_spaceused} reserved and used. The allocation units are summed per partition before the join, so a
     * partition's rows are counted once.
     * <p>
     * Sybase: the table is found by owner uid and {@code o.name}. A name in single quotes is a character string in ASE, never
     * a column, so {@code 'name'} compared the text "name" with the table name and ordered by a constant.
     *
     * @param schemaId the owner's uid, used by the Sybase statement only
     * @param tableName the table, or null for all tables of the schema
     */
    public static JDBCPreparedStatement prepareTableStatisticLoadStatement(
        @NotNull JDBCSession session,
        @NotNull JDBCDataSource dataSource,
        @Nullable DBSCatalog catalog,
        @NotNull String schemaName,
        long schemaId,
        @Nullable String tableName,
        boolean isSQLServer
    ) throws SQLException {
        String query;
        if (isSQLServer) {
            query = "SELECT t.name, SUM(CASE WHEN p.index_id < 2 THEN p.rows ELSE 0 END) AS [rows],\n" +
                "SUM(a.total_pages) AS pages, SUM(a.total_pages) * 8 AS totalSize, SUM(a.used_pages) * 8 AS usedSize\n" +
                "FROM " + SQLServerUtils.getSystemTableFQN(dataSource, catalog, "tables", true) + " t\n" +
                "INNER JOIN " + SQLServerUtils.getSystemTableFQN(dataSource, catalog, "schemas", true) + " s ON s.schema_id = t.schema_id\n" +
                "INNER JOIN " + SQLServerUtils.getSystemTableFQN(dataSource, catalog, "partitions", true) + " p ON p.object_id = t.object_id\n" +
                "LEFT OUTER JOIN (SELECT container_id, SUM(total_pages) AS total_pages, SUM(used_pages) AS used_pages\n" +
                "FROM " + SQLServerUtils.getSystemTableFQN(dataSource, catalog, "allocation_units", true) + " GROUP BY container_id) a ON a.container_id = p.partition_id\n" +
                "WHERE s.name = ?\n" + (tableName != null ? "AND t.name = ?\n" : "") +
                "GROUP BY t.name";
        } else {
            query = "SELECT convert(varchar(100),o.name) AS 'name',\n" +
                "row_count(db_id(), o.id) AS 'rows',\n" +
                "data_pages(db_id(), o.id, 0) AS 'pages',\n" +
                "data_pages(db_id(), o.id, 0) * (@@maxpagesize) AS 'totalSize'\n" +
                "FROM " + SQLServerUtils.getSystemTableFQN(dataSource, catalog, "sysobjects", false) +  " o\n" +
                "WHERE type = 'U'\n" +
                "AND o.uid = ?\n" +
                (tableName != null ? "AND o.name = ?\n" : "") +
                "ORDER BY o.name";
        }
        JDBCPreparedStatement dbStat = session.prepareStatement(query);
        try {
            if (isSQLServer) {
                dbStat.setString(1, schemaName);
            } else {
                dbStat.setLong(1, schemaId);
            }
            if (tableName != null) {
                dbStat.setString(2, tableName);
            }
        } catch (SQLException | RuntimeException e) {
            // The caller's try-with-resources gets no statement to close
            dbStat.close();
            throw e;
        }
        return dbStat;
    }

    @NotNull
    public static DBException mapException(@NotNull DBException e) {
        if (e instanceof DBSQLException dbsqlException) {
            Matcher croosDatabaseMatcher = CROSS_DATABASE_QUERY_ERROR_PATTERN.matcher(dbsqlException.getMessage());
            if (croosDatabaseMatcher.find()) {
                return new DBException(
                    "Cross-database queries are not supported in this version of SQL Server. Create a new connection to the '"
                    + croosDatabaseMatcher.group(1).split("\\.")[0]
                    + "' database.");
            }
        }

        return e;
    }

    /**
     * Attempts to extract the name part from a user-created {@code tempdb} table's name.
     * <p>
     * User-created temp tables have names padded to 128 characters with underscores, with a
     * unique 6-byte hexadecimal number at the end:
     *
     * <pre>{@code
     *     #name__ <122 more underscores> __000000000018
     * }</pre>
     * <p>
     * This function will strip underscores and the tail number and return just {@code #name}.
     *
     * @param name name of a table in {@code tempdb} database
     * @return a tripped table name, or {@code null} if the supplied name
     * doesn't resemble a {@code tempdb}'s table name.
     */
    @Nullable
    public static String stripTempdbTableName(@NotNull String name) {
        Matcher matcher = TEMPDB_TABLE_NAME_PATTERN.matcher(name);
        if (matcher.matches()) {
            return matcher.group(1);
        }
        return null;
    }

    /**
     * The definition of the object, or a comment saying why it can't be read when the server gives none
     * ({@link #explainMissingDefinition}), as other drivers put a "-- … not available" comment in its place: the DDL view
     * shows why, and readers that need a statement (Schema Compare, Modify) see only a comment.
     */
    @NotNull
    private static String doRequestObjectDefinition(
        @NotNull JDBCSession session,
        @NotNull SQLServerObject object,
        @NotNull String sqlQuery
    ) throws DBException, SQLException {
        try (JDBCPreparedStatement dbStat = session.prepareStatement(sqlQuery)) {
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                String definition = readDefinitionRows(dbResult);
                if (!CommonUtils.isEmptyTrimmed(definition)) {
                    return definition;
                }
            }
        }
        return explainMissingDefinition(session, object);
    }

    /**
     * Asks the catalog why the server gave no definition: {@code sys.sql_modules} answers alike (no row or NULL) for a
     * dropped object, an encrypted module, a missing permission and an object without a Transact-SQL source.
     * <p>
     * The catalog hides an object from a login without any permission on it, so a missing row is not proof of a drop and
     * the error doesn't claim one. An object dropped and created again has a new id, which this model doesn't know until the
     * list is refreshed. A NULL definition of a visible module means encryption only when the login has VIEW DEFINITION. A
     * system module has its definition in {@code sys.all_sql_modules} only.
     *
     * @return the definition of a system module, otherwise a comment
     * @throws DBException when the catalog shows no object with the id
     */
    @NotNull
    private static String explainMissingDefinition(@NotNull JDBCSession session, @NotNull SQLServerObject object) throws DBException {
        // One line: a line break in the name would end the comment
        String objectName = CommonUtils.getSingleLineString(DBUtils.getObjectFullName(object, DBPEvaluationContext.UI));
        String databaseName = object.getDatabase() == null ? null : object.getDatabase().getName();
        String systemSchema = getSystemSchemaFQN(object.getDataSource(), databaseName, SQLServerConstants.SQL_SERVER_SYSTEM_SCHEMA);
        // A database trigger is in sys.triggers only, and its permission is the database's
        String query =
            "SELECT m.definition, o.type_desc," +
            " CASE WHEN o.type IN ('PC','FS','FT','AF','TA','X') THEN 1 ELSE 0 END," +
            " CASE WHEN o.schema_id IS NULL THEN HAS_PERMS_BY_NAME(QUOTENAME(d.name), 'DATABASE', 'VIEW DEFINITION')" +
            " ELSE HAS_PERMS_BY_NAME(QUOTENAME(d.name) + '.' + QUOTENAME(s.name) + '.' + QUOTENAME(o.name), 'OBJECT', 'VIEW DEFINITION') END\n" +
            "FROM (SELECT object_id, schema_id, name, type, type_desc FROM " + systemSchema + ".all_objects" +
            " UNION ALL SELECT object_id, NULL, name, type, type_desc FROM " + systemSchema + ".triggers WHERE parent_class = 0) o\n" +
            "CROSS JOIN (SELECT COALESCE(?, DB_NAME()) AS name) d\n" +
            "LEFT JOIN " + systemSchema + ".schemas s ON s.schema_id = o.schema_id\n" +
            "LEFT JOIN " + systemSchema + ".all_sql_modules m ON m.object_id = o.object_id\n" +
            "WHERE o.object_id = ?";
        try (JDBCPreparedStatement dbStat = session.prepareStatement(query)) {
            dbStat.setString(1, databaseName);
            dbStat.setLong(2, object.getObjectId());
            try (JDBCResultSet dbResult = dbStat.executeQuery()) {
                if (!dbResult.next()) {
                    throw new DBException(objectName + " not found: it was dropped or created again, or this login has no permission to see it." +
                        " Refresh the object list.");
                }
                String definition = dbResult.getString(1);
                if (!CommonUtils.isEmptyTrimmed(definition)) {
                    return definition;
                }
                if (dbResult.getInt(3) != 0) {
                    return NLS.bind(SQLServerMessages.source_not_sql, objectName, dbResult.getString(2));
                }
                int viewDefinition = dbResult.getInt(4);
                if (!dbResult.wasNull()) {
                    return NLS.bind(viewDefinition == 0 ? SQLServerMessages.source_no_permission : SQLServerMessages.source_encrypted, objectName);
                }
            }
        } catch (SQLException e) {
            log.warn("Can't find out why " + objectName + " has no definition", e);
        }
        return NLS.bind(SQLServerMessages.source_unavailable, objectName);
    }

    /**
     * The definition text of the rows of a definition query (first column), joined. A NULL row adds nothing: the catalog
     * gives NULL for an encrypted module ({@code sys.sql_modules.definition}, {@code OBJECT_DEFINITION}, {@code syscomments.text}).
     */
    @NotNull
    public static String readDefinitionRows(@NotNull JDBCResultSet dbResult) throws DBCException, SQLException {
        StringBuilder sql = new StringBuilder();
        while (dbResult.nextRow()) {
            String part = dbResult.getString(1);
            if (part != null) {
                sql.append(part);
            }
        }
        return sql.toString();
    }
}
