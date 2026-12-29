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

import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.impl.net.SSLHandlerTrustStoreImpl;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;

/**
 * SQL Server constants.
 *
 * 변경 이력:
 * - 2026-11-12 Chromite: {@link #EC_SESSION_KILLED}(596). 세션이 KILL되면 실행 중인 문장의 첫 오류가 596이라 연결 끊김으로
 *   분류되지 않았다 (docs/chromite/connection-lifecycle.md "끊긴 세션의 오류 분류")
 * - 2026-12-06 Chromite: 트랜잭션 안에서 거절되는 문장의 오류 번호 226, 574, 3021, 15002. 드라이버의 SQLState는 "S000" + 오류의
 *   상태 번호라 원인을 말하지 않는다(앱 변경 #268, docs/chromite/swing-sql-exec-safety.md "트랜잭션 안에서 실행할 수 없는 문장")
 * - 2026-12-20 Chromite: 모든 DB에 있는 스키마의 id({@link #LAST_BUILT_IN_SCHEMA_ID}, 고정 역할 스키마의 범위). 스키마 DDL이 그 스키마에
 *   {@code CREATE SCHEMA}를 써서 늘 실패했다 (결함 536, docs/chromite/table-list-ddl.md "SQL Server 스키마 DDL")
 * - 2026-12-20 Chromite: {@link #DBO_USER_NAME}. 스키마 DDL이 dbo가 아닌 소유자만 {@code AUTHORIZATION}으로 쓴다
 *   (결함 552, docs/chromite/mssql-schema-ddl.md)
 * - 2026-12-20 Chromite: {@link #SQL_SERVER_2022_VERSION_MAJOR}. 클러스터형 columnstore 인덱스의 정렬 열({@code ORDER})은 2022부터
 *   카탈로그에 있다 (결함 611, docs/chromite/mssql-schema-ddl.md "XML·공간·columnstore 인덱스")
 * - 2026-12-27 Chromite: 고유 키 위반의 오류 번호 2627, 2601 (작업 915, docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-28 Chromite: {@link #PROP_SEND_TIME_AS_DATETIME}, {@link #TIME_DIGITS} (작업 1001, docs/chromite/exact-times.md)
 * - 2026-12-28 Chromite: Azure와 Babelfish 드라이버의 ID (작업 954, docs/chromite/sqlserver-server-kind.md)
 */
public class SQLServerConstants {

    public static final int DEFAULT_PORT = 1433;
    public static final String DEFAULT_HOST = "localhost";
    public static final String DEFAULT_HOST_AZURE = ".database.windows.net";
    public static final String MASTER_DATABASE = "master";
    public static final String TEMPDB_DATABASE = "tempdb";
    public static final String DATABASE_STATE_ONLINE = "ONLINE";

    public static final String[] SYSTEM_DATABASES = {
        "msdb",
        "model",
        MASTER_DATABASE,
        TEMPDB_DATABASE
    };

    public static final String PROVIDER_SQL_SERVER = "sqlserver";
    public static final String PROVIDER_GENERIC = "mssql";

    public static final String DRIVER_JTDS = "mssql_jdbc_jtds";
    public static final String DRIVER_AZURE = "azure";
    public static final String DRIVER_AZURE_GENERIC = "mssql_jdbc_azure";
    public static final String DRIVER_BABELFISH = "babelfish";
    public static final String DRIVER_MS = "mssql_jdbc_ms";

    public static final String HANDLER_SSL = "mssql_ssl";

    /** @deprecated Use {@link SSLHandlerTrustStoreImpl#PROP_SSL_KEYSTORE} instead */
    @Deprecated
    public static final String PROP_SSL_KEYSTORE = "sslKeyStore";
    /** @deprecated Use {@link DBWHandlerConfiguration#getPassword()} instead */
    @Deprecated
    public static final String PROP_SSL_KEYSTORE_PASSWORD = "sslKeyStorePassword";
    public static final String PROP_SSL_KEYSTORE_HOSTNAME = "sslKeyStoreHostname";
    public static final String PROP_SSL_TRUST_SERVER_CERTIFICATE = "sslTrustServerCertificate";
    public static final String PROP_DRIVER_TRUST_SERVER_CERTIFICATE = "trustServerCertificate";

    public static final boolean USE_GSS = false;

    public static final String DEFAULT_SCHEMA_NAME = "dbo";
    /** The database user that owns the database's objects (sys.database_principals) */
    public static final String DBO_USER_NAME = "dbo";

    public static final String TYPE_DATE = "date";
    public static final String TYPE_TIME = "time";
    // The most digits of the fraction of time and datetime2, in a literal too
    public static final int TIME_DIGITS = 7;
    public static final String TYPE_DATETIME = "datetime";
    public static final String TYPE_DATETIME2 = "datetime2";
    public static final String TYPE_SMALLDATETIME = "smalldatetime";
    public static final String TYPE_DATETIMEOFFSET = "datetimeoffset";
    public static final String TYPE_UNIQUEIDENTIFIER = "uniqueidentifier";
    public static final String TYPE_CHAR = "char";
    public static final String TYPE_NCHAR = "nchar";
    public static final String TYPE_VARCHAR = "varchar";
    public static final String TYPE_NVARCHAR = "nvarchar";
    public static final String TYPE_TEXT = "text";
    public static final String TYPE_NTEXT = "ntext";
    public static final String TYPE_SYSNAME = "sysname";
    public static final String TYPE_GEOMETRY = "geometry";
    public static final String TYPE_GEOGRAPHY = "geography";
    public static final String TYPE_TIMESTAMP = "timestamp";
    public static final String TYPE_IMAGE = "image";
    public static final String TYPE_TINYINT = "tinyint";
    public static final String TYPE_SMALLINT = "smallint";
    public static final String TYPE_INT = "int";
    public static final String TYPE_REAL = "real";
    public static final String TYPE_MONEY = "money";
    public static final String TYPE_FLOAT = "float";
    public static final String TYPE_SQL_VARIANT = "sql_variant";
    public static final String TYPE_BIT = "bit";
    public static final String TYPE_DECIMAL = "decimal";
    public static final String TYPE_NUMERIC = "numeric";
    public static final String TYPE_SMALLMONEY = "smallmoney";
    public static final String TYPE_BIGINT = "bigint";
    public static final String TYPE_VARBINARY = "varbinary";
    public static final String TYPE_BINARY = "binary";
    public static final String TYPE_HIERARCHYID = "hierarchyid";
    public static final String TYPE_XML = "xml";

    public static final String OPERATION_ALTER = "alter";

    public static final int MAX_NUMERIC_PRECISION = 38;
    public static final int TABLE_TYPE_SYSTEM_ID = 243;

    public static final String PROP_AUTHENTICATION = DBConstants.INTERNAL_PROP_PREFIX + "authentication@";
    public static final String PROP_SHOW_ALL_DATABASES = "show-all-databases-azure";
    public static final String PROP_SHOW_ALL_SCHEMAS = DBConstants.INTERNAL_PROP_PREFIX + "show-all-schemas@";
    public static final String PROP_ENCRYPT_PASSWORD = DBConstants.INTERNAL_PROP_PREFIX + "encrypt-password@";

    public static final String PROP_CONNECTION_INTEGRATED_SECURITY = "integratedSecurity";
    public static final String PROP_CONNECTION_AUTHENTICATION = "authentication";
    public static final String PROP_CONNECTION_AUTHENTICATION_SCHEME = "authenticationScheme";
    public static final String PROP_SEND_TIME_AS_DATETIME = "sendTimeAsDatetime";

    public static final String PROP_DOMAIN = "domain";

    public static final String AUTH_SQL_SERVER_PASSWORD = "SqlPassword";
    public static final String AUTH_ACTIVE_DIRECTORY_PASSWORD = "ActiveDirectoryPassword";
    public static final String AUTH_ACTIVE_DIRECTORY_INTEGRATED = "ActiveDirectoryIntegrated";
    public static final String AUTH_ACTIVE_DIRECTORY_MSI = "ActiveDirectoryMSI";
    public static final String AUTH_ACTIVE_DIRECTORY_INTERACTIVE = "ActiveDirectoryInteractive";
    public static final String AUTH_NTLM = "NTLM";

    public static final String AUTH_SCHEME_KERBEROS = "JavaKerberos";

    // https://support.microsoft.com/en-us/help/321185/how-to-determine-the-version--edition-and-update-level-of-sql-server-a
    public static final int SQL_SERVER_2022_VERSION_MAJOR = 16;
    public static final int SQL_SERVER_2019_VERSION_MAJOR = 15;
    public static final int SQL_SERVER_2017_VERSION_MAJOR = 14;
    public static final int SQL_SERVER_2016_VERSION_MAJOR = 13;
    public static final int SQL_SERVER_2014_VERSION_MAJOR = 12;
    public static final int SQL_SERVER_2012_VERSION_MAJOR = 11;
    public static final int SQL_SERVER_2008_VERSION_MAJOR = 10;
    public static final int SQL_SERVER_2005_VERSION_MAJOR = 9;
    public static final int SQL_SERVER_2000_VERSION_MAJOR = 8;

    public static final String APPNAME_CLIENT_PROPERTY = "APPNAME";
    public static final String APPLICATION_NAME_CLIENT_PROPERTY = "applicationName";

    public static final String SQL_SERVER_SYSTEM_SCHEMA = "sys";
    public static final String SYBASE_SYSTEM_SCHEMA = "dbo";
    public static final String INFORMATION_SCHEMA_SCHEMA = "information_schema";
    /** Ids of the schemas SQL Server creates in every database (sys.schemas): dbo, guest, INFORMATION_SCHEMA, sys */
    public static final long LAST_BUILT_IN_SCHEMA_ID = 4;
    /** Ids of the schemas of the fixed database roles, also in every database: db_owner to db_denydatawriter */
    public static final long FIRST_FIXED_ROLE_SCHEMA_ID = 16384;
    public static final long LAST_FIXED_ROLE_SCHEMA_ID = 16393;

    public static final DBSIndexType INDEX_TYPE_HEAP = new DBSIndexType("HEAP", SQLServerMessages.index_type_Heap); //$NON-NLS-1$
    public static final DBSIndexType INDEX_TYPE_NON_CLUSTERED = new DBSIndexType("NON_CLUSTERED", SQLServerMessages.index_type_NonClustered); //$NON-NLS-1$
    public static final DBSIndexType INDEX_TYPE_DEFAULT = new DBSIndexType("DEFAULT", SQLServerMessages.index_type_Default); //$NON-NLS-1$
    public static final DBSIndexType INDEX_TYPE_XML = new DBSIndexType("XML", SQLServerMessages.index_type_XML); //$NON-NLS-1$
    public static final DBSIndexType INDEX_TYPE_SPATIAL = new DBSIndexType("SPATIAL", SQLServerMessages.index_type_Spatial); //$NON-NLS-1$

    public static final String SYS_TABLE_EXTENDED_PROPERTIES = "extended_properties";
    public static final String PROP_MS_DESCRIPTION = "MS_Description";

    public static final String SQL_SERVER_EXCEPTION_CLASS_NAME = "com.microsoft.sqlserver.jdbc.SQLServerException";

    @Deprecated
    public static final String PROP_CONNECTION_WINDOWS_AUTH = DBConstants.INTERNAL_PROP_PREFIX + "connection-windows-auth@";

    public static final CharSequence SQL_DW_SERVER_LABEL = "SQL Data Warehouse";

    public static final int EC_SQL_SERVER_LOGON_FAILED = 18456;
    public static final int EC_PASSWORD_EXPIRED = 18487;
    public static final int EC_PASSWORD_MUST_CHANGE = 18488;
    // "Cannot continue the execution because the session is in the kill state": the statement in flight when the
    // session is killed (KILL) gets this before the connection closes
    public static final int EC_SESSION_KILLED = 596;
    // "Violation of %ls constraint '%.*ls'. Cannot insert duplicate key in object" (PRIMARY KEY, UNIQUE) and "Cannot insert
    // duplicate key row in object '%.*ls' with unique index '%.*ls'"
    public static final int EC_UNIQUE_CONSTRAINT_VIOLATED = 2627;
    public static final int EC_UNIQUE_INDEX_VIOLATED = 2601;
    // Statements refused inside a transaction (in manual commit the driver keeps one open): "%ls statement not allowed
    // within multi-statement transaction" (CREATE/ALTER DATABASE), "%ls statement cannot be used inside a user transaction"
    // (DROP DATABASE, CREATE FULLTEXT CATALOG), "Cannot perform a backup or restore operation within a transaction",
    // "The procedure '%s' cannot be executed within a transaction" (sp_monitor, sp_renamedb and other system procedures)
    public static final int EC_NOT_ALLOWED_IN_MULTI_STATEMENT_TRANSACTION = 226;
    public static final int EC_NOT_ALLOWED_IN_USER_TRANSACTION = 574;
    public static final int EC_BACKUP_RESTORE_IN_TRANSACTION = 3021;
    public static final int EC_PROCEDURE_NOT_ALLOWED_IN_TRANSACTION = 15002;

    // Password policy violation errors (returned by ALTER LOGIN when changing password)
    public static final int EC_PASSWORD_TOO_SHORT = 18463;
    public static final int EC_PASSWORD_TOO_LONG = 18464;
    public static final int EC_PASSWORD_NOT_COMPLEX = 18465;
    public static final int EC_PASSWORD_NOT_SATISFACTORY = 18466;
    public static final int EC_PASSWORD_RECENTLY_USED = 18467;
    public static final int EC_PASSWORD_FILTER_REJECTED = 18468;

}
