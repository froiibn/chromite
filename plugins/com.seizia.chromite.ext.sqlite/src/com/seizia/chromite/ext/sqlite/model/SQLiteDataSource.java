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
package com.seizia.chromite.ext.sqlite.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ext.generic.model.GenericDataSource;
import com.seizia.chromite.ext.generic.model.GenericExecutionContext;
import com.seizia.chromite.ext.generic.model.meta.GenericMetaModel;
import com.seizia.chromite.ext.sqlite.SQLiteExtensionConfirmation;
import com.seizia.chromite.ext.sqlite.SQLiteExtensionLoading;
import com.seizia.chromite.ext.sqlite.SQLiteExtensionLoadingException;
import com.seizia.chromite.ext.sqlite.SQLiteExtensionPermissionStore;
import com.seizia.chromite.ext.sqlite.SQLiteExtensionSettings;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceInfo;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.jdbc.JDBCDatabaseMetaData;
import com.seizia.chromite.model.exec.jdbc.JDBCFactory;
import com.seizia.chromite.model.impl.jdbc.JDBCExecutionContext;
import com.seizia.chromite.model.impl.jdbc.JDBCRemoteInstance;
import com.seizia.chromite.model.impl.jdbc.JDBCResultReading;
import com.seizia.chromite.model.impl.jdbc.JDBCUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.struct.DBSDataType;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SQLite data source.
 * <p>
 * 설계: 모델에는 데이터베이스(스키마) 단계가 없고 루트의 자식이 바로 테이블이다. SQLite가 쿼리에서 읽는 데이터베이스 이름 중
 * {@code main}만 이 데이터 원본 자신이다({@code temp}와 ATTACH한 데이터베이스의 테이블은 모델에 없음).
 * <p>
 * 변경 이력:
 * - 2026-11-15 {@link #getChild}: 같은 이름의 테이블이 없으면 {@code main}(대소문자 무시)은 데이터 원본 자신. 쿼리 글의
 *   {@code main.t}가 {@code t}로 풀려 결과 그리드가 묶이고, 풀리지 않는 {@code temp.t}·{@code other.t}는 읽기 전용이 된다
 *   (앱 변경 #125, docs/chromite/swing-frontend.md "결과 그리드의 테이블 묶기")
 * - 2026-12-26 {@link #getResultReading}: 다른 세션이 결과를 읽는 동안에는 취소를 미룬다 (작업 746, docs/chromite/transactions.md
 *   "다른 세션이 결과를 읽는 동안")
 * - 2026-12-27 {@link #discoverErrorType}: 취소된 문장의 오류(SQLITE_INTERRUPT). SQLSTATE가 없어 취소가 실패로 보였다 (작업 852,
 *   docs/chromite/swing-frontend.md "DB별 취소 오류의 분류")
 * - 2026-12-27 {@link #discoverErrorType}: 고유 키 위반은 확장 오류 코드로 앎. 오류 번호 19는 CHECK, NOT NULL, 외래 키 위반에도 온다
 *   (작업 915, docs/chromite/swing-data-transfer.md "고유 키를 어기는 행만 건너뛰기")
 * - 2026-12-28 {@link #getDateSetting}: 드라이버가 날짜를 쓰는 방법을 사용자가 정했는지 (작업 1017, docs/chromite/sqlite-date-text.md)
 * - 2026-12-28 {@link #isRefusedDuringRead}: 열린 결과가 있으면 SQLite가 거절하는 문장은 앱의 읽기를 기다림 (작업 999, docs/chromite/transactions.md
 *   "앱의 읽기를 기다리는 문장")
 * - 2026-12-28 {@link #getDataSourceFeature}: 글자의 최대 길이를 알림 (작업 1088, docs/chromite/swing-data-transfer.md "최대 형식 길이")
 * - 2026-12-28 {@link #createJdbcFactory}: 행을 바꾸지 않은 문장이 앞 문장의 행 수를 말하지 않게 함 (작업 1090, docs/chromite/model-fixes.md
 *   "SQLite의 행 수")
 * - 2026-12-29 {@link #getDataSourceFeature}: 드라이버가 결과 열의 형식을 첫 행의 값으로 이름 붙임을 알림 (작업 1004,
 *   docs/chromite/sqlite-untyped-columns.md "쿼리 결과의 새 열")
 * - 2027-01-02 {@link #getLocalDataType}: {@code BIGINT}처럼 INT로 시작하지 않는 정수 형식도 정수. 새 PostgreSQL·Oracle 테이블에서 실수 열이 되어 큰 정수가
 *   말없이 바뀌었다 (작업 1402, docs/chromite/sqlite-type-mapping.md "SQLite의 정수 열")
 * - 2027-01-02 {@link #getLocalDataType}: 낱말의 일부가 INT인 형식({@code POINT}, {@code INTERVAL})과 배열은 글. 다른 DB의 새 테이블에서 수 열이 되어 모든 행이
 *   거절되었다 (작업 1408, docs/chromite/sqlite-type-mapping.md "이름에 INT가 든 글자 열")
 */
public class SQLiteDataSource extends GenericDataSource {

    private static final Log log = Log.getLog(SQLiteDataSource.class);

    /** The schema name SQLite gives the database opened by the connection */
    private static final String MAIN_DATABASE_NAME = "main";

    /**
     * INT as a word of a type name, also as INT64, INT_ID, INTUNSIGNED and with the sizes that databases put before it (HUGEINT of
     * DuckDB, LARGEINT of Doris, BYTEINT of Teradata, VARINT of Cassandra), but not in POINT, INTERVAL and INT4RANGE
     */
    private static final Pattern INTEGER_WORD = Pattern.compile("(?<![A-Z])(U|(UN)?SIGNED)?"
        + "(TINY|BYTE|SMALL|SHORT|MEDIUM|MIDDLE|BIG|LONG|LARGE|HUGE|VAR)?U?INT(EGER)?\\d*((UN)?SIGNED)?(?![A-Z\\d])");

    /** SQLITE_INTERRUPT: the statement was stopped by {@code Statement.cancel} */
    private static final int EC_INTERRUPT = 9;

    /** SQLITE_CONSTRAINT: a constraint of any kind was violated */
    private static final int EC_CONSTRAINT = 19;

    /** The extended result codes of a violated unique key, as the driver names them */
    private static final Set<String> UNIQUE_KEY_RESULT_CODES = Set.of(
        "SQLITE_CONSTRAINT_PRIMARYKEY",
        "SQLITE_CONSTRAINT_ROWID",
        "SQLITE_CONSTRAINT_UNIQUE"
    );

    /**
     * A single statement that runs beside an open result of the connection, whatever that reads (measured with the bundled
     * driver). Everything else counts as refused.
     */
    private static final Pattern RUNS_DURING_READ = Pattern.compile(
        "(?:\\s++|--[^\\n]*+\\n|/\\*.*?\\*/)*+" + //$NON-NLS-1$
        "(?:SELECT|VALUES|WITH|INSERT|REPLACE|UPDATE|DELETE|CREATE|ALTER|EXPLAIN|ANALYZE|REINDEX|" + //$NON-NLS-1$
        "BEGIN|SAVEPOINT|RELEASE|COMMIT|END|ROLLBACK)\\b[^;]*+(?:;\\s*+)?", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    /** How the driver writes dates: its settings that the user may set */
    public static final String SETTING_DATE_CLASS = "date_class";
    public static final String SETTING_DATE_PRECISION = "date_precision";
    public static final String SETTING_DATE_STRING_FORMAT = "date_string_format";

    /** The default SQLITE_MAX_LENGTH (https://www.sqlite.org/limits.html) */
    static final int MAX_TEXT_LENGTH = 1_000_000_000;

    private SQLiteExtensionLoading extensionLoading;
    // No initial value: it would replace the one of the first connection, which the superclass constructor opens
    private volatile Map<String, String> dateSettings;

    public SQLiteDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull GenericMetaModel metaModel
    ) throws DBException {
        super(monitor, container, metaModel, new SQLiteSQLDialect());

    }

    public SQLiteDataSource(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer container,
        @NotNull GenericMetaModel metaModel,
        @NotNull SQLDialect dialect
    ) throws DBException {
        super(monitor, container, metaModel, dialect);
    }


    @NotNull
    @Override
    protected JDBCExecutionContext createExecutionContext(@NotNull JDBCRemoteInstance instance, @NotNull String type) {
        return new GenericExecutionContext(instance, type) {
            @Override
            protected boolean initContextBootstrap(@NotNull DBRProgressMonitor monitor, boolean autoCommit) throws DBException {
                try {
                    return super.initContextBootstrap(monitor, autoCommit);
                } catch (DBException exception) {
                    if (SQLiteExtensionLoading.isLoadingDenied(exception)) {
                        throw new SQLiteExtensionLoadingException(exception, this);
                    }
                    throw exception;
                }
            }
        };
    }

    @Override
    public Object getDataSourceFeature(String featureId) {
        return switch (featureId) {
            case DBPDataSource.FEATURE_MAX_STRING_LENGTH -> MAX_TEXT_LENGTH;
            case DBPDataSource.FEATURE_RESULT_TYPES_BY_VALUE -> true;
            default -> super.getDataSourceFeature(featureId);
        };
    }

    @NotNull
    @Override
    protected DBPDataSourceInfo createDataSourceInfo(@NotNull DBRProgressMonitor monitor, @NotNull JDBCDatabaseMetaData metaData) {
        return new SQLiteDataSourceInfo(container.getDriver(), metaData);
    }

    /**
     * The driver's cancel is {@code sqlite3_interrupt}: it ends every open statement of the connection, also one whose rows
     * nobody asks for at that moment.
     */
    @NotNull
    @Override
    public JDBCResultReading getResultReading(@Nullable Statement statement) {
        return JDBCResultReading.ENDED_BY_CANCEL;
    }

    /**
     * SQLite refuses to drop a table or an index and to vacuum while any result of the connection is open, whatever it reads.
     * LibSQL and Cloudflare D1 share this class, but their drivers ask a server.
     */
    @Override
    protected boolean isRefusedDuringRead(@Nullable String query) {
        return SQLiteSQLDialect.isXerialDriver(this)
            && (query == null || !RUNS_DURING_READ.matcher(query).matches());
    }

    @NotNull
    @Override
    protected JDBCFactory createJdbcFactory() {
        return SQLiteSQLDialect.isXerialDriver(this) ? new SQLiteJdbcFactory() : super.createJdbcFactory();
    }

    @Override
    protected boolean isPopulateClientAppName() {
        return false;
    }

    @Nullable
    @Override
    public DBSDataType getLocalDataType(@Nullable String typeName) {
        if (typeName == null) {
            return super.getLocalDataType(defaultAffinity().name());
        }
        // Resolve type name according to https://www.sqlite.org/datatype3.html
        // except for the GUID type name considered as BLOB to allow its conversion to UUID, and for names with INT inside another
        // word and arrays, whose values are texts: a column of another database is made of the type found here
        typeName = typeName.toUpperCase(Locale.ENGLISH);
        SQLiteAffinity affinity;
        boolean integerWord = INTEGER_WORD.matcher(typeName).find();
        if (SQLiteTableColumn.isArrayType(typeName)) {
            affinity = SQLiteAffinity.TEXT;
        } else if (integerWord && typeName.startsWith(SQLConstants.DATA_TYPE_INT) || SQLiteTableColumn.isIntegerType(typeName)) {
            affinity = SQLiteAffinity.INTEGER;
        } else if (typeName.contains("CHAR") || typeName.contains("CLOB") || typeName.contains("TEXT") || typeName.startsWith("DATE") || typeName.startsWith("TIME")) {
            affinity = SQLiteAffinity.TEXT;
        } else if (typeName.contains("BLOB") || typeName.contains("GUID")) {
            affinity = SQLiteAffinity.BLOB;
        } else if (typeName.startsWith("REAL") || typeName.startsWith("FLOA") || typeName.startsWith("DOUB")) {
            affinity = SQLiteAffinity.REAL;
        } else if (integerWord || typeName.contains("NUMERIC") || typeName.contains("DECIMAL") ||
            typeName.contains("BOOL")) {
            affinity = SQLiteAffinity.NUMERIC;
        } else {
            affinity = defaultAffinity();
        }
        return super.getLocalDataType(affinity.name());
    }

    private static SQLiteAffinity defaultAffinity() {
        // If type is unknown, let's assume it's a text. Otherwise, search and data editor doesn't work right.
        return SQLiteAffinity.TEXT;
    }

    @Override
    protected boolean isConnectionReadOnlyBroken() {
        return true;
    }

    @NotNull
    @Override
    protected Map<String, String> getInternalConnectionProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDriver driver,
        @Nullable JDBCExecutionContext context,
        @NotNull String purpose,
        @NotNull DBPConnectionConfiguration connectionInfo
    ) throws DBCException {
        Map<String, String> connectionsProps = new HashMap<>();
        if (getContainer().isConnectionReadOnly()) {
            // Read-only prop
            connectionsProps.put("open_mode", "1");  //1 == readonly
        }
        String enabled = connectionInfo.getProviderProperty(SQLiteExtensionLoading.PROP_ENABLED);
        if (enabled != null) {
            connectionsProps.put(SQLiteExtensionLoading.ENABLE_LOAD_EXTENSION, enabled);
        } else if (CommonUtils.isNotEmpty(
            connectionInfo.getProviderProperty(SQLiteExtensionLoading.PROP_EXTENSIONS))) {
            connectionsProps.put(SQLiteExtensionLoading.ENABLE_LOAD_EXTENSION, Boolean.TRUE.toString());
        }
        return connectionsProps;
    }

    @Override
    protected void validateConnectionParameters(
        @NotNull DBRProgressMonitor monitor,
        @Nullable String url,
        @NotNull Properties connectProps
    ) throws DBCException {
        Map<String, String> dates = new HashMap<>();
        for (String name : new String[]{SETTING_DATE_CLASS, SETTING_DATE_PRECISION, SETTING_DATE_STRING_FORMAT}) {
            dates.put(name, SQLiteExtensionLoading.getDriverSetting(url, connectProps, name));
        }
        dateSettings = dates;
        SQLiteExtensionSettings settings = SQLiteExtensionSettings.capture(getContainer(), url, connectProps);
        var application = DBWorkbench.getPlatform().getApplication();
        if (settings.enabled() && (application.isHeadlessMode() || application.isMultiuser())) {
            throw new DBCException("SQLite native extensions require local approval in the desktop application");
        }
        getExtensionLoading().validate(settings, connectProps, SQLiteExtensionPermissionStore.getInstance(), () -> {
            SQLiteExtensionConfirmation confirmation = DBWorkbench.getService(SQLiteExtensionConfirmation.class);
            return confirmation != null && confirmation.confirmExtensionLoading(settings, true);
        });
    }

    /**
     * One of the driver's date settings of the last connection, null if the user did not set it: in the connection, in the driver
     * or in the URL.
     */
    @Nullable
    public String getDateSetting(@NotNull String name) {
        Map<String, String> settings = dateSettings;
        return settings == null ? null : settings.get(name);
    }

    @NotNull
    private synchronized SQLiteExtensionLoading getExtensionLoading() {
        // generic datasource opens its first connection from the superclass constructor
        if (extensionLoading == null) {
            extensionLoading = new SQLiteExtensionLoading();
        }
        return extensionLoading;
    }

    @NotNull
    @Override
    public Class<? extends DBSObject> getPrimaryChildType(@Nullable DBRProgressMonitor monitor) throws DBException {
        return SQLiteTable.class;
    }

    /**
     * A table of that name, else the main database itself for {@code main} (SQLite compares database names ignoring
     * case), so that a name qualified with {@code main} resolves to this data source's table. A table named
     * {@code main} keeps its name. Only when the children are tables: a subclass whose children are databases
     * (Cloudflare D1) has no single main database.
     */
    @Nullable
    @Override
    public DBSObject getChild(@NotNull DBRProgressMonitor monitor, @NotNull String childName) throws DBException {
        DBSObject child = super.getChild(monitor, childName);
        if (child == null && MAIN_DATABASE_NAME.equalsIgnoreCase(childName)
            && DBSEntity.class.isAssignableFrom(getPrimaryChildType(monitor))) {
            return this;
        }
        return child;
    }

    @NotNull
    @Override
    public ErrorType discoverErrorType(@NotNull Throwable error) {
        if (error instanceof SQLException sqlException && sqlException.getErrorCode() == EC_CONSTRAINT
            && UNIQUE_KEY_RESULT_CODES.contains(getExtendedResultCode(sqlException))
        ) {
            return ErrorType.UNIQUE_KEY_VIOLATION;
        }
        // Also as a cause: the SQLiteException itself does not know its data source, only the errors around it do
        if (JDBCUtils.matchesSQLException(error, exception -> exception.getErrorCode() == EC_INTERRUPT)) {
            return ErrorType.EXECUTION_CANCELED;
        }
        return super.discoverErrorType(error);
    }

    /**
     * The name of the extended result code: the error number the driver gives is the primary code only. The driver's classes
     * come from its own class loader, so the property is read by name.
     *
     * @return an empty string when the driver has no such code
     */
    @NotNull
    private static String getExtendedResultCode(@NotNull SQLException error) {
        try {
            // Not toString(): that is a sentence
            return BeanUtils.readObjectProperty(error, "resultCode") instanceof Enum<?> code ? code.name() : ""; //$NON-NLS-1$
        } catch (ReflectiveOperationException e) {
            log.debug("Can't read the extended result code", e); //$NON-NLS-1$
            return "";
        }
    }

    public boolean supportsStrictTyping() {
        return isServerVersionAtLeast(3, 37);
    }
}
