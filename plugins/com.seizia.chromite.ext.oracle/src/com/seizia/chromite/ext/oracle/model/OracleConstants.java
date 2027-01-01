/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
import com.seizia.chromite.ext.oracle.internal.OracleMessages;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.data.DBDPseudoAttribute;
import com.seizia.chromite.model.data.DBDPseudoAttributeType;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSIndexType;

/**
 * Oracle constants
 *
 * 변경 이력:
 * - 2026-11-22 권한 오류 코드 {@link #EC_INSUFFICIENT_PRIVILEGES}, {@link #EC_METADATA_OBJECT_NOT_FOUND}
 *   (앱 변경 #159, docs/chromite/swing-routines.md "DDL 권한과 취소")
 * - 2026-11-22 {@link #OPTIMIZER_VERSION_DEFAULT_23}: 23ai 이상에서 메타데이터 세션의 기본 옵티마이저 버전(10.2.0.5에서는 서버의
 *   DBMS_METADATA가 ORA-38802, 앱 변경 #162, docs/chromite/model-fixes.md #30)
 * - 2026-11-22 취소 오류 코드 {@link #EC_USER_REQUESTED_CANCEL} (앱 변경 #169, docs/chromite/swing-frontend.md "DB별 취소 오류의 분류")
 * - 2026-12-06 IDENTITY 열과 그 시스템 시퀀스를 읽는 열 이름·뷰 이름({@link #VIEW_TAB_IDENTITY_COLS} 등, 앱 변경 #285,
 *   docs/chromite/schema-compare.md "Oracle IDENTITY와 PostgreSQL 소유 시퀀스")
 * - 2026-12-20 설정 키 {@code oracle.read.all.synonyms}의 상수를 지움. 설정을 없앴다 (task 594, docs/chromite/oracle-schema-ddl.md
 *   "동의어 목록 질의")
 * - 2026-12-26 구체화된 뷰가 데이터 변경을 받는지 읽는 뷰·열 이름({@link #VIEW_MVIEWS}, {@link #COLUMN_MVIEW_UPDATABLE}, 작업 760,
 *   docs/chromite/oracle-materialized-view-names.md)
 * - 2026-12-27 고유 키 위반 {@link #EC_UNIQUE_CONSTRAINT_VIOLATED} (작업 915,
 *   docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 */
public class OracleConstants {

    public static final String CMD_COMPILE = "com.seizia.chromite.ext.oracle.code.compile"; //$NON-NLS-1$

    public static final int DEFAULT_PORT = 1521;

    public static final String SCHEMA_SYS = "SYS";
    public static final String VIEW_ALL_SOURCE = "ALL_SOURCE";
    public static final String VIEW_DBA_SOURCE = "DBA_SOURCE";
    public static final String VIEW_DBA_TAB_PRIVS = "DBA_TAB_PRIVS";

    public static final String OPTIMIZER_VERSION_102 = "10.2.0.5";
    public static final String OPTIMIZER_VERSION_121 = "12.1.0.1";
    public static final String OPTIMIZER_VERSION_181 = "18.1.0";
    public static final String OPTIMIZER_VERSION_191 = "19.1.0";
    public static final String OPTIMIZER_VERSION_231 = "23.1.0";
    public static final String OPTIMIZER_VERSION_DEFAULT = OPTIMIZER_VERSION_102;
    // From this server major version DBMS_METADATA fails with ORA-38802 under OPTIMIZER_VERSION_DEFAULT (any value up to
    // 11.2.0.2), so the default there is the last 11.2 value: as fast as 10.2.0.5 for the dictionary queries
    public static final int OPTIMIZER_VERSION_DEFAULT_23_SERVER = 23;
    public static final String OPTIMIZER_VERSION_DEFAULT_23 = "11.2.0.4";
    public static final String[] OPTIMIZER_VERSIONS = {
        OPTIMIZER_VERSION_102,
        OPTIMIZER_VERSION_121,
        OPTIMIZER_VERSION_181,
        OPTIMIZER_VERSION_191,
        OPTIMIZER_VERSION_231,
    };
    public static final String OPTIMIZER_DOCS_LINK = "https://docs.oracle.com/en/database/oracle/oracle-database/23/refrn/OPTIMIZER_FEATURES_ENABLE.html";

    public static final String[] SYSTEM_SCHEMAS = {
        "CTXSYS",
        "DBSNMP",
        "DMSYS",
        "EXFSYS",
        "IX",
        "MDDATA",
        "MDSYS",
        "DMSYS",
        "MGMT_VIEW",
        "OLAPSYS",
        "ORDPLUGINS",
        "ORDSYS",
        "ORDDATA",
        "SI_INFORMTN_SCHEMA",
        "OWBSYS",
        "OWBSYS_AUDIT",
        "OUTLN",
        "ORACLE_OCM",
        "SYS",
        "SYSMAN",
        "SYSTEM",
        "TSMSYS",
        "WMSYS",
        "XDB",
    };

    public static final String PROP_CONNECTION_TYPE = DBConstants.INTERNAL_PROP_PREFIX + "connection-type@";
    public static final String PROP_SID_SERVICE = DBConstants.INTERNAL_PROP_PREFIX + "sid-service@";
    public static final String PROP_CONNECTION_TARGET = "connection_target";
    public static final String PROP_DRIVER_TYPE = DBConstants.INTERNAL_PROP_PREFIX + "driver-type@";
    public static final String PROP_INTERNAL_LOGON = DBConstants.INTERNAL_PROP_PREFIX + "internal-logon@";
    public static final String PROP_TNS_PATH = DBConstants.INTERNAL_PROP_PREFIX + "tns-path@";
    public static final String PROP_AUTH_LOGON_AS = "oracle.logon-as";
    public static final String PROP_SET_OS_USER = "oracle.set-os-user"; //$NON-NLS-1$
    public static final String CONN_PROP_SESSION_OS_USER = "v$session.osuser"; //$NON-NLS-1$

    public static final String PROP_SESSION_LANGUAGE = DBConstants.INTERNAL_PROP_PREFIX + "session-language@";
    public static final String PROP_SESSION_TERRITORY = DBConstants.INTERNAL_PROP_PREFIX + "session-territory@";
    public static final String PROP_SESSION_NLS_DATE_FORMAT = DBConstants.INTERNAL_PROP_PREFIX + "session-nls-date-format@";
    public static final String PROP_SESSION_NLS_TIMESTAMP_FORMAT = "session-nls-timestamp-format";
    public static final String PROP_SESSION_NLS_LENGTH_FORMAT = "session-nls-length-format";
    public static final String PROP_SESSION_NLS_CURRENCY_FORMAT = "session-nls-currency-format";
    public static final String PROP_SHOW_ONLY_ONE_SCHEMA = "show-only-one-schema@";
    public static final String PROP_CHECK_SCHEMA_CONTENT = DBConstants.INTERNAL_PROP_PREFIX + "check-schema-content@";
    public static final String PROP_ALWAYS_SHOW_DBA = DBConstants.INTERNAL_PROP_PREFIX + "always-show-dba@";
    public static final String PROP_ALWAYS_USE_DBA_VIEWS = DBConstants.INTERNAL_PROP_PREFIX + "always-use-dba-views@";
    public static final String PROP_USE_RULE_HINT = DBConstants.INTERNAL_PROP_PREFIX + "use-rule-hint@";
    public static final String PROP_USE_META_OPTIMIZER = DBConstants.INTERNAL_PROP_PREFIX + "use-meta-optimizer@";
    public static final String PROP_USE_META_OPTIMIZER_VERSION = "oracle-meta-optimizer-version";
    public static final String PROP_METADATA_USE_SYS_SCHEMA = DBConstants.INTERNAL_PROP_PREFIX + "meta-use-sys-schema@";
    public static final String PROP_METADATA_USE_SIMPLE_CONSTRAINTS = DBConstants.INTERNAL_PROP_PREFIX + "meta-use-simple-constraints@";
    public static final String PROP_METADATA_USE_ALTERNATIVE_TABLE_QUERY = DBConstants.INTERNAL_PROP_PREFIX + "meta-use-alternative-table-query@";
    public static final String PROP_METADATA_READ_COLUMN_COMMENTS = DBConstants.INTERNAL_PROP_PREFIX + "meta-read-column-comments@";
    public static final String PROP_SEARCH_METADATA_IN_SYNONYMS = "oracle.meta-search-in-synonyms"; //$NON-NLS-1$
    public static final String PROP_SEARCH_METADATA_IN_SEQUENCES = "oracle.meta-search-in-sequences"; //$NON-NLS-1$
    public static final String PROP_SHOW_DATE_AS_DATE = "oracle.show-date-as-date"; //$NON-NLS-1$
    public static final String PROP_ID_LOCKED = "locked";
    public static final String PROP_ID_PASSWORD = "password";
    public static final String PROP_ID_CONFIRM_PASSWORD = "confirmPassword";

    public static final String OS_AUTH_PROP = DBConstants.INTERNAL_PROP_PREFIX + "os-authentication@";

    public static final String DRIVER_TYPE_THIN = "THIN";
    public static final String DRIVER_TYPE_OCI = "OCI";

    public static final String USER_PUBLIC = "PUBLIC";

    public static final String YES = "YES";

    public static final String TYPE_NAME_XML = "XMLTYPE";
    public static final String TYPE_NAME_JSON = "JSON";
    public static final String TYPE_FQ_XML = "SYS.XMLTYPE";
    public static final String TYPE_NAME_GEOMETRY = "PUBLIC.SDO_GEOMETRY";
    public static final String TYPE_FQ_GEOMETRY = "MDSYS.SDO_GEOMETRY";
    public static final String TYPE_NAME_BFILE = "BFILE";
    public static final String TYPE_NAME_CFILE = "CFILE";
    public static final String TYPE_CONTENT_POINTER = "CONTENT POINTER";
    public static final String TYPE_NAME_DATE = "DATE";
    public static final String TYPE_NAME_ROWID = "ROWID";
    public static final String TYPE_NAME_VARCHAR2 = "VARCHAR2";
    public static final String TYPE_CLOB = "CLOB";
    public static final String TYPE_NCLOB = "NCLOB";
    public static final String TYPE_NAME_TIMESTAMP = "TIMESTAMP";
    public static final String TYPE_NUMBER = "NUMBER";
    public static final String TYPE_DECIMAL = "DECIMAL";
    public static final String TYPE_NAME_REFCURSOR = "REFCURSOR";
    public static final String TYPE_LONG = "LONG";
    public static final String TYPE_LONG_RAW = "LONG RAW";
    public static final String TYPE_OCTET = "OCTET";
    public static final String TYPE_INTERVAL_YEAR_MONTH = "INTERVAL YEAR TO MONTH";
    public static final String TYPE_INTERVAL_DAY_SECOND = "INTERVAL DAY TO SECOND";
    public static final String TYPE_NAME_BLOB = "BLOB";
    public static final String TYPE_NAME_NUMERIC = "NUMERIC";
    public static final String TYPE_UUID = "VARCHAR2(36)";
    public static final String TYPE_BOOLEAN = "VARCHAR(1)";
    public static final String OPERATION_MODIFY = "MODIFY";
    public static final String SEQ_CURRVAL = "CURRVAL";
    public static final String SEQ_NEXTVAL = "NEXTVAL";


    public static final int TIMESTAMP_TYPE_LENGTH = 13;
    public static final int DATE_TYPE_LENGTH = 7;

    public static final DBSIndexType INDEX_TYPE_NORMAL = new DBSIndexType("NORMAL", "Normal");
    public static final DBSIndexType INDEX_TYPE_BITMAP = new DBSIndexType("BITMAP", "Bitmap");
    public static final DBSIndexType INDEX_TYPE_FUNCTION_BASED_NORMAL = new DBSIndexType("FUNCTION-BASED NORMAL", "Function-based Normal");
    public static final DBSIndexType INDEX_TYPE_FUNCTION_BASED_BITMAP = new DBSIndexType("FUNCTION-BASED BITMAP", "Function-based Bitmap");
    public static final DBSIndexType INDEX_TYPE_DOMAIN = new DBSIndexType("DOMAIN", "Domain");

    public static final String PROP_OBJECT_DEFINITION = "objectDefinitionText";
    public static final String PROP_OBJECT_BODY_DEFINITION = "extendedDefinitionText";
    public static final String JOB_ACTION_DEFINITION = "jobAction";

    public static final String COL_OWNER = "OWNER";
    public static final String COL_TABLE_NAME = "TABLE_NAME";
    public static final String COL_CONSTRAINT_NAME = "CONSTRAINT_NAME";
    public static final String COL_CONSTRAINT_TYPE = "CONSTRAINT_TYPE";

    static final String COLUMN_CREATED = "CREATED";
    static final String COLUMN_OBJECT_ID = "OBJECT_ID";
    static final String COLUMN_LAST_DDL_TIME = "LAST_DDL_TIME";
    static final String COLUMN_BODY_LAST_DDL_TIME = "BODY_LAST_DDL_TIME";
    static final String COLUMN_OBJECT_NAME = "OBJECT_NAME";
    public static final String COLUMN_OBJECT_TYPE = "OBJECT_TYPE";
    public static final String COLUMN_STATUS = "STATUS";
    static final String RESULT_STATUS_VALID = "VALID";
    static final String RESULT_YES_VALUE = "Y";
    static final String RESULT_NO_VALUE = "N";
    static final String COLUMN_TEMPORARY = "TEMPORARY";
    // Identity columns (12c and later): the ALL_TAB_COLS flag, and the columns the table and sequence caches join
    // from ALL_TAB_IDENTITY_COLS under these aliases
    static final String VIEW_TAB_IDENTITY_COLS = "TAB_IDENTITY_COLS";
    static final String COLUMN_IDENTITY_COLUMN = "IDENTITY_COLUMN";
    static final String COLUMN_IDENTITY_GENERATION = "IDENTITY_GENERATION";
    static final String COLUMN_IDENTITY_OF = "IDENTITY_OF";
    // Between DEFAULT and its value. FOR INSERT is from 23ai, where ON NULL alone means ON NULL FOR INSERT ONLY in a new column
    public static final String DEFAULT_ON_NULL = "ON NULL"; //$NON-NLS-1$
    public static final String DEFAULT_ON_NULL_INSERT = "ON NULL FOR INSERT ONLY"; //$NON-NLS-1$
    public static final String DEFAULT_ON_NULL_INSERT_UPDATE = "ON NULL FOR INSERT AND UPDATE"; //$NON-NLS-1$
    static final String COLUMN_NESTED_TABLE_ID = "NESTED_TABLE_ID"; //$NON-NLS-1$
    // ALL_MVIEWS.UPDATABLE, which the table cache joins under this alias
    static final String VIEW_MVIEWS = "MVIEWS";
    static final String COLUMN_MVIEW_UPDATABLE = "MVIEW_UPDATABLE";

    public static final String XML_COLUMN_NAME = "XML";
    public static final String OBJECT_VALUE_COLUMN_NAME = "OBJECT_VALUE";

    public static final DBDPseudoAttribute PSEUDO_ATTR_ROWID = new DBDPseudoAttribute(
        DBDPseudoAttributeType.ROWID,
        "ROWID",
        "$alias.ROWID",
        null,
        OracleMessages.pseudo_column_rowid_description,
        true,
        DBDPseudoAttribute.PropagationPolicy.TABLE_LOCAL
    );

    public static final String PREF_EXPLAIN_TABLE_NAME = "oracle.explain.table";
    public static final String PREF_SUPPORT_ROWID = "oracle.support.rowid";
    public static final String PREF_DBMS_OUTPUT = "oracle.dbms.output";
    public static final String PREF_DISABLE_SCRIPT_ESCAPE_PROCESSING = "oracle.disable.script.escape";

    public static final String NLS_DEFAULT_VALUE = "Default";
    public static final String PREF_KEY_DDL_FORMAT = "oracle.ddl.format";
    public static final int MAXIMUM_DBMS_OUTPUT_SIZE = 1000000;

    public static final String VAR_ORA_HOME = "ORA_HOME";
    public static final String VAR_ORACLE_HOME = "ORACLE_HOME";
    public static final String VAR_TNS_ADMIN = "TNS_ADMIN";
    public static final String VAR_PATH = "PATH";
    public static final String VAR_ORACLE_NET_TNS_ADMIN = "oracle.net.tns_admin";

    // The app's own numbers: the driver knows 101 as BINARY_DOUBLE and does not know 102 (see OracleTimestampConverter.bindNull)
    public static final int DATA_TYPE_TIMESTAMP_WITH_TIMEZONE = 101;
    public static final int DATA_TYPE_TIMESTAMP_WITH_LOCAL_TIMEZONE = 102;
    public static final int DATA_TYPE_REFCURSOR = -10;

    public static final DBSEntityConstraintType CONSTRAINT_WITH_CHECK_OPTION = new DBSEntityConstraintType("V", "With Check Option", null, false, false, false, false);
    public static final DBSEntityConstraintType CONSTRAINT_WITH_READ_ONLY = new DBSEntityConstraintType("O", "With Read Only", null, false, false, false, false);
    public static final DBSEntityConstraintType CONSTRAINT_HASH_EXPRESSION = new DBSEntityConstraintType("H", "Hash expression", null, false, false, false, false);
    public static final DBSEntityConstraintType CONSTRAINT_REF_COLUMN = new DBSEntityConstraintType("F", "Constraint that involves a REF column", null, false, false, false, false);
    public static final DBSEntityConstraintType CONSTRAINT_SUPPLEMENTAL_LOGGING = new DBSEntityConstraintType("S", "Supplemental logging", null, false, false, false, false);

    /**
     * Oracle error codes
     */
    /** ORA-00001: unique constraint violated. */
    public static final int EC_UNIQUE_CONSTRAINT_VIOLATED = 1;
    public static final int EC_INVALID_USERNAME_PASSWORD = 1017;
    public static final int EC_INVALID_OLD_PASSWORD = 28008;
    public static final int EC_FEATURE_NOT_SUPPORTED = 17023;
    public static final int EC_NO_RESULTSET_AVAILABLE = 17283;
    public static final int EC_PASSWORD_EXPIRED = 28001;
    public static final int EC_PASSWORD_WILL_EXPIRE = 28002;
    public static final int EC_PASSWORD_GRACE_PERIOD = 28098;
    public static final int EC_INSUFFICIENT_PRIVILEGES = 1031;
    /** ORA-01013: the statement was canceled: by Statement.cancel, by a query timeout or by another session's ALTER SYSTEM CANCEL SQL. */
    public static final int EC_USER_REQUESTED_CANCEL = 1013;
    /** DBMS_METADATA: object not found or not readable by the account (no ownership, no SELECT_CATALOG_ROLE). */
    public static final int EC_METADATA_OBJECT_NOT_FOUND = 31603;
    public static final int NUMERIC_MAX_PRECISION = 38;
    public static final int TIMESTAMP_DEFAULT_PRECISION = 6;
    public static final int INTERVAL_DEFAULT_SECONDS_PRECISION = 6;
    public static final int INTERVAL_DEFAULT_YEAR_DAY_PRECISION = 2;

    /**
     * Connection type
     */
    public static final class ConnectionType {
        public static final String BASIC = "BASIC";
        public static final String TNS = "TNS";
        public static final String CUSTOM = "CUSTOM";

        private ConnectionType() {
        }

        @NotNull
        public static String fromString(@Nullable String value) {
            return value == null || value.isEmpty() ? BASIC : value;
        }

        public static boolean isType(@Nullable String value, @NotNull String setting) {
            return setting.equals(fromString(value));
        }

        public static boolean isType(
            @NotNull DBPConnectionConfiguration configuration,
            @NotNull String setting
        ) {
            return isType(configuration.getProviderProperty(PROP_CONNECTION_TYPE), setting);
        }
    }

    public static final String XMLTYPE_CLASS_NAME = "oracle.xdb.XMLType";
    public static final String BFILE_CLASS_NAME = "oracle.sql.BFILE";
    public static final String TIMESTAMP_CLASS_NAME     = "oracle.sql.TIMESTAMP";
    public static final String TIMESTAMPTZ_CLASS_NAME   = "oracle.sql.TIMESTAMPTZ";
    public static final String TIMESTAMPLTZ_CLASS_NAME  = "oracle.sql.TIMESTAMPLTZ";

    public static final String PLAN_TABLE_DEFINITION =
        "create global temporary table ${TABLE_NAME} (\n" +
            "statement_id varchar2(30),\n" +
            "plan_id number,\n" +
            "timestamp date,\n" +
            "remarks varchar2(4000),\n" +
            "operation varchar2(30),\n" +
            "options varchar2(255),\n" +
            "object_node varchar2(128),\n" +
            "object_owner varchar2(30),\n" +
            "object_name varchar2(30),\n" +
            "object_alias varchar2(65),\n" +
            "object_instance numeric,\n" +
            "object_type varchar2(30),\n" +
            "optimizer varchar2(255),\n" +
            "search_columns number,\n" +
            "id numeric,\n" +
            "parent_id numeric,\n" +
            "depth numeric,\n" +
            "position numeric,\n" +
            "cost numeric,\n" +
            "cardinality numeric,\n" +
            "bytes numeric,\n" +
            "other_tag varchar2(255),\n" +
            "partition_start varchar2(255),\n" +
            "partition_stop varchar2(255),\n" +
            "partition_id numeric,\n" +
            "other long,\n" +
            "distribution varchar2(30),\n" +
            "cpu_cost numeric,\n" +
            "io_cost numeric,\n" +
            "temp_space numeric,\n" +
            "access_predicates varchar2(4000),\n" +
            "filter_predicates varchar2(4000),\n" +
            "projection varchar2(4000),\n" +
            "time numeric,\n" +
            "qblock_name varchar2(30),\n" +
            "other_xml clob\n" +
            ") on commit preserve rows";

}
