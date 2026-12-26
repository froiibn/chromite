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
package com.seizia.chromite.model.ai.utils;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.ai.*;
import com.seizia.chromite.model.ai.engine.AIDatabaseContext;
import com.seizia.chromite.model.ai.engine.AIModel;
import com.seizia.chromite.model.ai.internal.AIMessages;
import com.seizia.chromite.model.ai.registry.AISettingsManager;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.impl.app.SecurePreferencesSecretController;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.rm.RMConstants;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.secret.DBSSecretController;
import com.seizia.chromite.model.security.DBSecurityUtils;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryCategory;
import com.seizia.chromite.model.sql.SQLScriptElement;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.exec.SQLAffectedRowsQuery;
import com.seizia.chromite.model.sql.exec.SQLCommandStatementConfirmation;
import com.seizia.chromite.model.sql.exec.SQLTransactionEnds;
import com.seizia.chromite.model.sql.parser.SQLIdentifierDetector;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.*;
import com.seizia.chromite.registry.DataSourceDescriptor;
import com.seizia.chromite.runtime.DBSecurityException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.ui.UIServiceSQL;
import org.jkiss.utils.CommonUtils;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * AI helpers: secrets of the AI settings, object eligibility and DDL, SQL and context helpers.
 *
 * 설계:
 * - AI 비밀(API 키, Copilot 토큰, OpenAI 사용자 헤더)은 OS 보안 저장소(Eclipse secure storage + OS 제공자: Windows는 DPAPI로 보호한
 *   마스터 비밀번호, macOS는 키체인)에 둔다(Eclipse 기본 저장 파일, 노드 {@code chromite} 바로 아래). 작업 공간의 전역 비밀 컨트롤러는
 *   0.1.0에서 값을 작업 공간 설정 파일에 평문으로 썼다({@code LocalSecretController}). 데스크톱의 전역 컨트롤러는 이제 작업 공간 범위의
 *   OS 보안 저장소({@code WorkspaceSecretController}, Chromite 저장 파일)지만 AI 비밀은 그 전에 따로 옮겼으므로 여기 그대로 두고, 전역
 *   컨트롤러는 예전 값의 출처로만 읽는다. 평문 값이 남아 있으면 전역 컨트롤러가 먼저 자기 저장소로 옮기고, 이 클래스가 그 값을 AI
 *   위치로 옮긴 뒤 전역 컨트롤러 쪽을 지운다 (docs/chromite/credential-storage.md).
 * - OS 보안 저장소를 쓸 수 없거나 값을 암호화하지 않으면 예외를 낸다. 평문으로 대신 저장하지 않는다.
 * - 0.1.0이 평문으로 저장한 값은 처음 읽을 때 보안 저장소로 옮기고(쓰고 flush한 뒤) 평문 항목을 지운다. 보안 저장소는 OS 사용자
 *   단위라(OpenAI 계정 토큰과 같은 노드) 이미 값이 있으면 그 작업 공간의 평문 사본은 쓰이지 않으므로 지운다.
 * - AI가 만든 스크립트에 트랜잭션을 끝내거나 바꾸는 문장(COMMIT, ROLLBACK과 그 변형)이 있으면 문장 종류 규칙과 상관없이 늘 묻는다
 *   ({@link #confirmExecutionIfNeeded}). 트랜잭션은 사용자에게 묻지 않고 커밋하거나 롤백하지 않는다는 제품 규칙이라 끄는 설정을 두지
 *   않는다. 파서가 TCL로 분류하지 못하는 형태(COMMIT WORK, END, ROLLBACK TRANSACTION 등)도 잡으려고 쿼리 창 밖 경로가 함께 쓰는
 *   첫 낱말 판단({@link SQLTransactionEnds})을 같이 본다 (docs/chromite/swing-sql-exec-safety.md "@ai 명령의 확인 규칙").
 *
 * 변경 이력:
 * - 2026-11-07 AI 비밀을 OS 보안 저장소로 옮김, 평문 값 이전 (docs/chromite/ai-agent.md "엔진")
 * - 2026-11-07 설계 주석 갱신: 전역 비밀 컨트롤러도 OS 보안 저장소를 쓰게 됨(코드 변경 없음)
 * - 2026-12-15 {@code @ai}가 만든 COMMIT·ROLLBACK을 묻지 않고 실행해 열린 트랜잭션을 끝내던 결함: 트랜잭션 문장이 있으면 늘 묻는다
 *   (앱 변경 397)
 * - 2026-12-19 설계 주석에서 DataDam을 뺌(DataDam 삭제, 작업 505, docs/chromite/datadam-removal.md)
 * - 2026-12-27 {@code @ai}가 만든 UPDATE·DELETE 하나는 실행한 쿼리 창이 묻는다: 바뀔 행과 되돌리기 스크립트의 확인란을 보인다
 *   (작업 767, docs/chromite/undo-script.md "@ai")
 */
public final class AIUtils {
    private static final Log log = Log.getLog(AIUtils.class);
    public static final double DEFAULT_TEMPERATURE = 0.0;
    private static final String INTEGRATED_ACCOUNT_TOKEN_PREFIX = "integrated.";

    @NotNull
    public static String getSettingsAccessMessage(
        @NotNull String plain,
        @NotNull String linked,
        @NotNull String contactAdmin
    ) {
        if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
            return plain;
        }
        if (DBWorkbench.getPlatform().getWorkspace().hasRealmPermission(RMConstants.PERMISSION_CONFIGURATION_MANAGER)) {
            return linked;
        }
        return contactAdmin;
    }

    public static boolean hasValidConfiguration() throws DBException {
        AISettings aiSettings = AISettingsManager.getInstance().getSettings();
        aiSettings.resolveSecrets();
        AIConfigurationProfile profile = aiSettings.getDefaultConfigurationOrNull();
        return profile != null && profile.getConfiguration().isValidConfiguration();
    }

    /**
     * Retrieves a secret value (API key, token, custom headers) from the OS secure storage.
     * A value that an earlier version saved in plain text with the global secret controller is moved to the secure storage
     * on this first read. If the secret value is empty, it returns the provided default value.
     *
     * @throws DBException if the OS secure storage is not available
     */
    @Nullable
    public static String getSecretValueOrDefault(
        @NotNull AIConfigurationProfile profile,
        @NotNull String secretId,
        @Nullable String defaultValue
    ) throws DBException {
        DBSSecretController globalSecretController = DBSSecretController.getGlobalSecretControllerOrNull();
        if (globalSecretController == null) {
            return defaultValue;
        }
        String key = secretId + getSecretSuffix(profile);
        SecurePreferencesSecretController secureController = getSecureSecretController();
        String secretValue = secureController.getPrivateSecretValue(key);
        if (secretValue == null) {
            secretValue = moveLegacySecret(globalSecretController, secureController, key);
        } else {
            // The secure storage is per OS user: another workspace may have moved its key first. The plain text copy of
            // this workspace is then never used, and it must not stay in the settings file.
            removeLegacySecret(globalSecretController, key);
        }
        if (CommonUtils.isEmpty(secretValue)) {
            return defaultValue;
        }

        return secretValue;
    }

    /**
     * Saves a secret value in the OS secure storage (an empty value removes it) and removes any plain text copy an earlier
     * version left with the global secret controller.
     *
     * @throws DBException if the OS secure storage is not available or did not encrypt the value; nothing is saved then
     */
    public static void setSecretValue(
        @NotNull AIConfigurationProfile profile,
        @NotNull String secret,
        @Nullable String value
    ) throws DBException {
        DBSSecretController globalSecretController = DBSSecretController.getGlobalSecretControllerOrNull();
        if (globalSecretController == null) {
            return;
        }
        String key = secret + getSecretSuffix(profile);
        SecurePreferencesSecretController secureController = getSecureSecretController();
        if (CommonUtils.isEmpty(value)) {
            secureController.setPrivateSecretValue(key, null);
            secureController.flushChanges();
        } else {
            putSecureSecret(secureController, key, value);
        }
        removeLegacySecret(globalSecretController, key);
    }

    public static void deleteSecretValue(
        @NotNull AIConfigurationProfile profile,
        @NotNull String secret
    ) throws DBException {
        setSecretValue(profile, secret, null);
    }

    /**
     * The OS secure storage of AI secrets.
     */
    @NotNull
    private static SecurePreferencesSecretController getSecureSecretController() throws DBException {
        SecurePreferencesSecretController controller = getNativeSecretController();
        if (controller == null) {
            // Never fall back to the global secret controller: it keeps values in plain text in a workspace settings file
            throw new DBSecurityException("The secure storage of the operating system is not available. "
                + "AI keys can't be read or saved.");
        }
        return controller;
    }

    private static void putSecureSecret(
        @NotNull SecurePreferencesSecretController secureController,
        @NotNull String key,
        @NotNull String value
    ) throws DBException {
        secureController.setPrivateSecretValue(key, value);
        if (!secureController.isPrivateSecretEncrypted(key)) {
            // Equinox can store the value unencrypted when the OS provider cannot supply a password
            secureController.setPrivateSecretValue(key, null);
            secureController.flushChanges();
            throw new DBSecurityException("The secure storage of the operating system did not encrypt the AI secret");
        }
        secureController.flushChanges();
    }

    /**
     * Moves a secret that Chromite 0.1.0 saved in plain text with the global secret controller to the secure storage.
     * The plain text copy is removed only after the secure copy was written and flushed.
     */
    @Nullable
    private static String moveLegacySecret(
        @NotNull DBSSecretController legacyController,
        @NotNull SecurePreferencesSecretController secureController,
        @NotNull String key
    ) throws DBException {
        String legacyValue = legacyController.getPrivateSecretValue(key);
        if (CommonUtils.isEmpty(legacyValue)) {
            return null;
        }
        putSecureSecret(secureController, key, legacyValue);
        removeLegacySecret(legacyController, key);
        log.info("AI secret '" + key + "' was moved from the workspace settings to the secure storage");
        return legacyValue;
    }

    private static void removeLegacySecret(@NotNull DBSSecretController legacyController, @NotNull String key) throws DBException {
        if (legacyController.getPrivateSecretValue(key) != null) {
            legacyController.setPrivateSecretValue(key, null);
            legacyController.flushChanges();
        }
    }

    /** Read account tokens from integrated storage, falling back to older global secrets. */
    @Nullable
    public static String getAccountTokenOrDefault(
        @NotNull AIConfigurationProfile profile,
        @NotNull String secretId,
        @Nullable String defaultValue
    ) throws DBException {
        DBSSecretController globalController = DBSSecretController.getGlobalSecretControllerOrNull();
        if (globalController == null) {
            return defaultValue;
        }
        String key = INTEGRATED_ACCOUNT_TOKEN_PREFIX + secretId + getSecretSuffix(profile);
        DBSSecretController nativeController = getNativeSecretController();
        if (nativeController != null) {
            String value = nativeController.getPrivateSecretValue(key);
            if (value != null) {
                return value;
            }
        }
        String value = globalController.getPrivateSecretValue(key);
        if (value != null) {
            return value;
        }
        // Tokens of older versions without the integrated prefix: read in place, deleteAccountToken removes them
        value = globalController.getPrivateSecretValue(secretId + getSecretSuffix(profile));
        return CommonUtils.isEmpty(value) ? defaultValue : value;
    }

    public static void setAccountToken(
        @NotNull AIConfigurationProfile profile,
        @NotNull String secretId,
        @Nullable String value
    ) throws DBException {
        DBSSecretController globalController = DBSSecretController.getGlobalSecretControllerOrNull();
        if (globalController == null) {
            return;
        }
        String key = INTEGRATED_ACCOUNT_TOKEN_PREFIX + secretId + getSecretSuffix(profile);
        SecurePreferencesSecretController nativeController = getNativeSecretController();
        if (value == null) {
            if (nativeController != null) {
                nativeController.setPrivateSecretValue(key, null);
            }
            globalController.setPrivateSecretValue(key, null);
            globalController.setPrivateSecretValue(secretId + getSecretSuffix(profile), null);
        } else if (nativeController == null) {
            globalController.setPrivateSecretValue(key, value);
        } else {
            nativeController.setPrivateSecretValue(key, value);
            if (!nativeController.isPrivateSecretEncrypted(key)) {
                nativeController.setPrivateSecretValue(key, null);
                throw new DBException("Native secure storage did not encrypt account token");
            }
        }
        if (nativeController != null) {
            nativeController.flushChanges();
        }
    }

    public static void deleteAccountToken(@NotNull AIConfigurationProfile profile, @NotNull String secretId) throws DBException {
        setAccountToken(profile, secretId, null);
    }

    /**
     * Eclipse secure storage with the OS provider (Windows: master password protected by DPAPI, macOS: Keychain),
     * or null when there is none (headless application, no usable provider).
     */
    @Nullable
    private static SecurePreferencesSecretController getNativeSecretController() {
        if (!DBWorkbench.isPlatformStarted() || DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
            return null;
        }
        String providerId = DBSecurityUtils.findNativeOSProvider();
        return providerId == null ? null : SecurePreferencesSecretController.create(
            SecurePreferencesSecretController.SECRET_PREFS_ROOT, providerId);
    }

    @NotNull
    private static String getSecretSuffix(@NotNull AIConfigurationProfile profile) {
        if (!profile.isMigrated()) {
            return  "_" + profile.getProfileId();
        }
        // Legacy configurations didn't have a prefix
        return "";
    }

    /**
     * Checks if the given DBPObject is eligible for AI description.
     *
     * @param dbpObject the object to check
     * @return true if the object can be described by AI, false otherwise
     */
    public static boolean isEligible(@Nullable DBPObject dbpObject) {
        if (dbpObject instanceof DataSourceDescriptor descriptor) {
            return descriptor.getDriver().isEmbedded();
        }
        return dbpObject instanceof DBSEntity
            || dbpObject instanceof DBSSchema
            || dbpObject instanceof DBSTableColumn
            || dbpObject instanceof DBSProcedure
            || dbpObject instanceof DBSTrigger
            || dbpObject instanceof DBSEntityConstraint;
    }

    /**
     * Retrieves the DDL for the given DBSObject if applicable.
     *
     * @param object  the DBSObject from which to retrieve the DDL
     * @param monitor the progress monitor
     */
    @Nullable
    public static String getObjectDDL(@Nullable DBSObject object, @NotNull DBRProgressMonitor monitor) {
        if (object instanceof DBSProcedure
            || object instanceof DBSTrigger
            || object instanceof DBSEntityConstraint
            || object instanceof DBSView
        ) {
            if (object instanceof DBPScriptObject scriptObject) {
                try {
                    return scriptObject.getObjectDefinitionText(
                        monitor, Map.of(
                            DBPScriptObject.OPTION_INCLUDE_COMMENTS, false,
                            DBPScriptObject.OPTION_INCLUDE_NESTED_OBJECTS, false,
                            DBPScriptObject.OPTION_SKIP_INDEXES, true, // Exclude indexes
                            DBPScriptObject.OPTION_SKIP_DROPS, true // Exclude --DROP
                        )
                    );
                } catch (DBException e) {
                    log.debug(e);
                }
            }
        }
        return null;
    }

    /**
     * @param contextProvider the session that will run the statements
     */
    public static boolean confirmExecutionIfNeeded(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull List<SQLScriptElement> scriptElements,
        @NotNull DBPContextProvider contextProvider,
        boolean isCommand
    ) {
        if (DBWorkbench.getPlatform().getApplication().isMultiuser()) {
            // TODO: change behavior in multiuser mode
            return true;
        }
        Set<SQLQueryCategory> queryCategories = SQLQueryCategory.categorizeScript(scriptElements);
        if (controlsTransaction(dataSource, queryCategories, scriptElements)) {
            // Never commit or roll back the user's transaction without asking: no rule turns this question off, and it is
            // the only question of the run
            return confirmExecute(monitor, AIMessages.ai_execute_query_title, AIMessages.ai_execute_confirm_transaction_message,
                dataSource, scriptElements, contextProvider);
        }
        if (queryCategories.contains(SQLQueryCategory.UNKNOWN) && isConfirmationNeeded(AIConstants.AI_CONFIRM_OTHER)) {
            String message = isCommand ? AIMessages.ai_execute_command_confirm_other_message :
                AIMessages.ai_execute_query_confirm_other_message;
            return confirmExecute(monitor, AIMessages.ai_execute_query_title, message, dataSource, scriptElements, contextProvider);
        }

        if (queryCategories.contains(SQLQueryCategory.DDL) && isConfirmationNeeded(AIConstants.AI_CONFIRM_DDL)) {
            String message = isCommand ? AIMessages.ai_execute_command_confirm_ddl_message :
                AIMessages.ai_execute_query_confirm_ddl_message;
            return confirmExecute(monitor, AIMessages.ai_execute_query_title, message, dataSource, scriptElements, contextProvider);
        }
        if (queryCategories.contains(SQLQueryCategory.DML) && isConfirmationNeeded(AIConstants.AI_CONFIRM_DML)) {
            String message = isCommand ? AIMessages.ai_execute_command_confirm_dml_message :
                AIMessages.ai_execute_query_confirm_dml_message;
            return confirmExecute(monitor, AIMessages.ai_execute_query_title, message, dataSource, scriptElements, contextProvider);
        }
        if (queryCategories.contains(SQLQueryCategory.SQL) && isConfirmationNeeded(AIConstants.AI_CONFIRM_SQL)) {
            String message = isCommand ? AIMessages.ai_execute_command_confirm_sql_message :
                AIMessages.ai_execute_query_confirm_sql_message;
            return confirmExecute(monitor, AIMessages.ai_execute_query_title, message, dataSource, scriptElements, contextProvider);
        }
        return true;
    }

    /**
     * Whether a statement of the script ends or changes the session's transaction. The parser classifies only plain
     * COMMIT and ROLLBACK [WORK] as {@link SQLQueryCategory#TCL}; COMMIT WORK, COMMIT/ROLLBACK TRANSACTION, END and
     * ROLLBACK TO SAVEPOINT stay UNKNOWN, so the statement's first word is read too, as for every text a session sends.
     */
    private static boolean controlsTransaction(
        @NotNull DBPDataSource dataSource,
        @NotNull Set<SQLQueryCategory> queryCategories,
        @NotNull List<SQLScriptElement> scriptElements
    ) {
        if (queryCategories.contains(SQLQueryCategory.TCL)) {
            return true;
        }
        for (SQLScriptElement element : scriptElements) {
            if (SQLTransactionEnds.read(dataSource, element.getText()).mayEnd()) {
                return true;
            }
        }
        return false;
    }

    public static void disableAutoCommitIfNeeded(
        @NotNull DBRProgressMonitor monitor,
        @NotNull List<SQLScriptElement> scriptElements,
        @Nullable DBCExecutionContext context
    ) throws DBException {
        if (!SQLQueryCategory.categorizeScript(scriptElements).contains(SQLQueryCategory.DML)) {
            return;
        }

        AIQueryConfirmationRule dmlRule = CommonUtils.valueOf(
            AIQueryConfirmationRule.class,
            DBWorkbench.getPlatform().getPreferenceStore().getString(AIConstants.AI_CONFIRM_DML),
            AIQueryConfirmationRule.CONFIRM
        );
        if (dmlRule == AIQueryConfirmationRule.DISABLE_AUTOCOMMIT) {
            DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
            if (txnManager != null && txnManager.isAutoCommit()) {
                txnManager.setAutoCommit(monitor, false);
                showAutoCommitDisabledNotification();
            }
        }
    }

    private static void showAutoCommitDisabledNotification() {
        DBWorkbench.getPlatformUI().showWarningNotification(
            AIMessages.ai_execute_query_auto_commit_disabled_title,
            AIMessages.ai_execute_query_auto_commit_disabled_message
        );
    }

    private static boolean isConfirmationNeeded(@NotNull String actionName) {
        return CommonUtils.valueOf(
            AIQueryConfirmationRule.class,
            DBWorkbench.getPlatform().getPreferenceStore().getString(actionName),
            AIQueryConfirmationRule.CONFIRM
        ) == AIQueryConfirmationRule.CONFIRM;
    }

    private static boolean confirmExecute(
        @NotNull DBRProgressMonitor monitor,
        @NotNull String title,
        @NotNull String message,
        @NotNull DBPDataSource dataSource,
        @NotNull List<SQLScriptElement> scriptElements,
        @NotNull DBPContextProvider contextProvider
    ) {
        // Parameters and variables get their values after this question: what is sent is not known yet
        if (contextProvider instanceof SQLCommandStatementConfirmation confirmation
            && scriptElements.size() == 1 && scriptElements.getFirst() instanceof SQLQuery query
            && CommonUtils.isEmpty(query.getParameters()) && SQLAffectedRowsQuery.isUpdateOrDelete(dataSource, query)
        ) {
            return confirmation.confirmUpdateOrDelete(monitor, title, message, query);
        }
        String delimiter = SQLUtils.getDefaultScriptDelimiter(dataSource.getSQLDialect());
        String scriptText = scriptElements.stream()
            .map(Object::toString)
            .collect(Collectors.joining(delimiter + "\n"));
        UIServiceSQL serviceSQL = DBWorkbench.getService(UIServiceSQL.class);
        return serviceSQL != null ?
            serviceSQL.confirmQueryExecution(title, message, scriptText, contextProvider, true) :
            DBWorkbench.getPlatformUI().confirmAction(title, message, true);
    }

    public static void updateScopeSettingsIfNeeded(
        @NotNull AIContextSettings settings,
        @NotNull DBPDataSourceContainer container,
        @Nullable DBCExecutionContext executionContext
    ) {
        if (settings.getScope() != null || !container.isConnected()) {
            return;
        }
        if (executionContext == null || executionContext.getContextDefaults() == null) {
            // default scope
            settings.setScope(AIDatabaseScope.CURRENT_DATABASE);
            return;
        }
        DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
        if (contextDefaults.getDefaultCatalog() != null || contextDefaults.supportsCatalogChange()) {
            settings.setScope(AIDatabaseScope.CURRENT_DATABASE);
        } else {
            settings.setScope(AIDatabaseScope.CURRENT_DATASOURCE);
        }
    }

    public static boolean isExcludableObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObject obj
    ) {
        return DBUtils.isSystemObject(obj)
            || DBUtils.isHiddenObject(obj)
            || obj instanceof DBSTablePartition
            || DBNUtils.getNodeByObject(monitor, obj, false) == null;
    }

    @NotNull
    public static Map<String, AIModel> modelMap(@NotNull AIModel ... models) {
        return Stream.of(models).collect(Collectors.toMap(
            AIModel::name,
            Function.identity()
        ));
    }

    @NotNull
    public static Optional<AIModel> getModelByName(@NotNull Map<String, AIModel> models, @Nullable String modelName) {
        if (modelName == null || modelName.isEmpty()) {
            return Optional.empty();
        }
        modelName = modelName.toLowerCase(Locale.ROOT);

        // Try to find more generic model
        String tmpName = modelName;
        for (;;) {
            AIModel model = models.get(tmpName);
            if (model != null) {
                return Optional.of(model);
            }
            int divPos = tmpName.lastIndexOf('-');
            if (divPos > 0) {
                tmpName = tmpName.substring(0, divPos);
            } else {
                break;
            }
        }

        return Optional.empty();
    }

    public static boolean isCatalogInScope(
        @NotNull AIDatabaseContext context,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSCatalog catalog
    ) {
        if (!context.isObjectAllowed(catalog)) {
            return false;
        }
        switch (context.getScope()) {
            case CURRENT_DATABASE, CURRENT_SCHEMA -> {
                DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
                if (contextDefaults == null) {
                    return false;
                }
                return contextDefaults.getDefaultCatalog() == catalog;
            }
            case CURRENT_DATASOURCE -> {
                return true;
            }
            case CUSTOM -> {
                return context.getCustomCatalogs().contains(catalog);
            }
            default -> {
                return false;
            }
        }
    }

    public static boolean isSchemaInScope(
        @NotNull AIDatabaseContext context,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSSchema schema
    ) {
        if (!context.isObjectAllowed(schema)) {
            return false;
        }
        switch (context.getScope()) {
            case CURRENT_DATABASE -> {
                if (schema.getParentObject() instanceof DBSCatalog parentCatalog) {
                    DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
                    if (contextDefaults != null) {
                        DBSCatalog defaultCatalog = contextDefaults.getDefaultCatalog();
                        if (defaultCatalog != null) {
                            return parentCatalog == defaultCatalog;
                        }
                    }
                }
                // If there is no default catalog or server doesn't support catalogs
                return true;
            }
            case CURRENT_SCHEMA -> {
                DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
                if (contextDefaults == null) {
                    return false;
                }
                return contextDefaults.getDefaultSchema() == schema;
            }
            case CURRENT_DATASOURCE -> {
                return true;
            }
            case CUSTOM -> {
                List<DBSObject> customEntities = context.getCustomEntities();
                return context.getCustomSchemas().contains(schema) ||
                    (customEntities != null && customEntities.contains(schema.getParentObject()));
            }
            default -> {
                return false;
            }
        }
    }

    public static boolean isObjectInScope(
        @NotNull AIDatabaseContext context,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObject object
    ) {
        if (object instanceof DBPDataSource || object instanceof DBPDataSourceContainer) {
            return true;
        }
        if (object instanceof DBSCatalog catalog) {
            return isCatalogInScope(context, executionContext, catalog);
        } else if (object instanceof DBSSchema schema) {
            return isSchemaInScope(context, executionContext, schema);
        } else {
            if (!context.isObjectAllowed(object)) {
                return false;
            }
            if (context.getScope() == AIDatabaseScope.CUSTOM) {
                // Check that this object in the custom entity list
                List<DBSObject> customEntities = context.getCustomEntities();
                if (customEntities != null) {
                    if (customEntities.contains(object)) {
                        return true;
                    }
                    DBSSchema schema = DBStructUtils.getObjectSchema(object);
                    if (schema != null && customEntities.contains(schema)) {
                        return true;
                    }
                    DBSCatalog catalog = DBStructUtils.getObjectCatalog(object);
                    if (catalog != null && customEntities.contains(catalog)) {
                        return true;
                    }
                }
                return false;
            } else {
                // Just check that parent schema/catalog/datasource is in scope
                DBSObject parentObject = object.getParentObject();
                return parentObject != null && isObjectInScope(context, executionContext, parentObject);
            }
        }
    }

    /**
     * Normalizes a temperature value used for AI model inference.
     * If the supplied value is not a finite number (e.g. {@code NaN} or {@code Infinity})
     * it is replaced with {@link #DEFAULT_TEMPERATURE}.
     */
    public static double normalizeTemperature(double temperature) {
        return Double.isFinite(temperature) ? temperature : DEFAULT_TEMPERATURE;
    }

    public static boolean hasInformationFunctions(@NotNull AIToolboxManager toolboxManager, @NotNull List<AIFunctionCall> functionCalls) {
        for (AIFunctionCall fc : functionCalls) {
            AIFunctionDescriptor function = fc.getOrResolveFunction(toolboxManager);
            if (function != null && function.getType() == AIFunctionType.INFORMATION) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns a formatted string with the type and full name of the DBSObject.
     *
     * @param dbsObject the DBSObject to format
     */
    @NotNull
    public static String getDatabaseObjectInfo(@NotNull DBSObject dbsObject, boolean isPromptInfo) {
        String objectInfo;
        String objectFullName = DBUtils.getObjectFullName(dbsObject, DBPEvaluationContext.DDL);
        if (dbsObject instanceof DataSourceDescriptor) {
            objectInfo = isPromptInfo ? "database with following tables" : "listed database tables";
        } else if (dbsObject instanceof DBSSchema) {
            objectInfo = "schema '" + objectFullName + "'";
        } else if (dbsObject instanceof DBSEntity) {
            objectInfo = "table '" + objectFullName + "'";
        } else if (dbsObject instanceof DBSEntityAttribute) {
            objectInfo = "column '" + objectFullName + "' in the table '" +
                DBUtils.getObjectFullName(dbsObject.getParentObject(), DBPEvaluationContext.DDL) + "'";
        } else {
            objectInfo = DBUtils.getObjectTypeName(dbsObject) + " '" + objectFullName + "'";
        }
        return objectInfo;
    }

    /**
     * Finds a schema within the given function context and schema name.
     * The method identifies and retrieves the schema from the specified database or schema scope
     * based on the provided context and schema name.
     *
     * @param context the function context containing the database connection and related settings; must not be null
     * @param schemaName the full or partial name of the schema to search; must not be null
     * @return the schema object if found
     * @throws DBException if the schema cannot be found or if there are issues with database access or scope determination
     */
    @NotNull
    public static DBSSchema findSchemaInContext(
        @NotNull AIFunctionContext context,
        @NotNull String schemaName
    ) throws DBException {
        AIDatabaseContext dbContext = context.getContext();
        if (dbContext == null) {
            throw new DBException("Not connected to database");
        }
        DBCExecutionContext executionContext = dbContext.getExecutionContext();
        if (!(executionContext.getDataSource() instanceof DBSObjectContainer dsObjectContainer)) {
            throw new DBException("Cannot determine object container in data source " + executionContext.getDataSource());
        }
        SQLDialect dialect = dsObjectContainer.getDataSource().getSQLDialect();
        var contextDefaults = executionContext.getContextDefaults();
        DBSCatalog defaultCatalog = null;
        if (contextDefaults != null) {
            defaultCatalog = contextDefaults.getDefaultCatalog();
        }

        String[] nameParts = schemaName.split("\\.");
        DBSObjectContainer searchContainer;
        String actualSchemaName;

        if (nameParts.length == 2) {
            String databaseName = nameParts[0];
            actualSchemaName = nameParts[1];

            DBSObject database = dsObjectContainer.getChild(context.getMonitor(), databaseName);
            if (database instanceof DBSObjectContainer databaseContainer) {
                searchContainer = databaseContainer;
            } else {
                throw new DBException("Database '" + databaseName + "' not found");
            }
        } else {
            actualSchemaName = schemaName;
            searchContainer = defaultCatalog != null ? defaultCatalog : dsObjectContainer;
        }

        actualSchemaName = dialect.getUnquotedIdentifier(actualSchemaName);
        DBSObject schema = searchContainer.getChild(context.getMonitor(), actualSchemaName);

        if (schema == null) {
            throw new DBException("Cannot find schema '" + schemaName + "' in current scope");
        } else if (schema instanceof DBSSchema dbsSchema) {
            return dbsSchema;
        } else {
            throw new DBException("Schema '" + schemaName + "' is not a valid schema object");
        }
    }

    /**
     * Finds a database table within the given function context and table name.
     * Searches the table in the current database or schema scope based on the context settings and the provided table name.
     *
     * @param context the function context containing database-related information; must not be null
     * @param tableName the full or partial name of the table to search; must not be null
     * @return the data container representing the table if found
     * @throws DBException if the table cannot be found or other database-related errors occur
     */
    @NotNull
    public static DBSDataContainer findTableInContext(
        @NotNull AIFunctionContext context,
        @NotNull String tableName
    ) throws DBException {
        return findTableInContext(context, null, null, tableName);
    }

    @NotNull
    public static DBSDataContainer findTableInContext(
        @NotNull AIFunctionContext context,
        @Nullable String catalogName,
        @Nullable String schemaName,
        @NotNull String tableName
    ) throws DBException {
        AIDatabaseContext dbContext = context.getContext();
        if (dbContext == null) {
            throw new DBException("Not connected to database");
        }
        DBCExecutionContext executionContext = dbContext.getExecutionContext();
        DBPDataSource dataSource = executionContext.getDataSource();
        if (!(dataSource instanceof DBSObjectContainer dsObjectContainer)) {
            throw new DBException("Cannot determine object container in data source " + dataSource);
        }
        SQLDialect dialect = dataSource.getSQLDialect();

        SQLIdentifierDetector wordDetector = new SQLIdentifierDetector(dialect);
        String[] nameParts = wordDetector.splitIdentifier(tableName);
        if (nameParts.length == 1) {
            if (!CommonUtils.isEmpty(schemaName)) {
                if (!CommonUtils.isEmpty(catalogName)) {
                    nameParts = new String[] { catalogName, schemaName, nameParts[0] };
                } else {
                    nameParts = new String[] { schemaName, nameParts[0] };
                }
            } else if (!CommonUtils.isEmpty(catalogName)) {
                nameParts = new String[] { catalogName, nameParts[0] };
            }
        }
        DBSObject table = findObjectByFQN(
            context.getMonitor(),
            executionContext,
            dsObjectContainer,
            nameParts
        );

        if (table == null) {
            throw new DBException("Table '" + tableName + "' not found");
        } else if (table instanceof DBSDataContainer entity) {
            return entity;
        } else {
            throw new DBException("Table '" + tableName + "' is not a data container (" + table + ")");
        }
    }

    /**
     * Find object by FQN.
     * This is tricky. We may receive short name (just a table) or partial FQN
     * schema.table or full FQN catalog.schema.table.
     * We need to guess what each part means.
     */
    @Nullable
    public static DBSObject findObjectByFQN(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBSObjectContainer rootContainer,
        @NotNull String[] nameParts
    ) throws DBException {
        SQLDialect dialect = executionContext.getDataSource().getSQLDialect();
        DBCExecutionContextDefaults<?, ?> contextDefaults = executionContext.getContextDefaults();
        boolean supportsSchemas = contextDefaults != null &&
            ((contextDefaults.getDefaultSchema() != null || contextDefaults.supportsSchemaChange()) ||
                DBSSchema.class.isAssignableFrom(rootContainer.getPrimaryChildType(monitor)));
        String objectName = DBUtils.getUnQuotedNormalizedIdentifier(dialect, nameParts[nameParts.length - 1]);
        String schemaName = null;
        String catalogName = null;

        if (nameParts.length > 2) {
            // Full FQN
            catalogName = DBUtils.getUnQuotedNormalizedIdentifier(dialect, nameParts[nameParts.length - 3]);
            schemaName = DBUtils.getUnQuotedNormalizedIdentifier(dialect, nameParts[nameParts.length - 2]);
        } else if (nameParts.length > 1) {
            // Full or partial
            // First part is schema or catalog
            String parentName = DBUtils.getUnQuotedNormalizedIdentifier(dialect, nameParts[nameParts.length - 2]);
            if (supportsSchemas) {
                schemaName = parentName;
            } else {
                catalogName = parentName;
            }
        }

        DBSObject object = DBUtils.getObjectByPath(
            monitor, executionContext, rootContainer, catalogName, schemaName, objectName, true);
        if (object == null) {
            object = DBUtils.getObjectByPath(
                monitor, executionContext, rootContainer, catalogName, schemaName, objectName, true, false);
        }
        return object;
    }

    public static boolean useStreamMode() {
        return DBWorkbench.getPlatform().getPreferenceStore().getBoolean(AIConstants.AI_USE_STREAM_MODE);
    }

}
