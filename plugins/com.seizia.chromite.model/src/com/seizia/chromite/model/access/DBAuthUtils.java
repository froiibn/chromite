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
package com.seizia.chromite.model.access;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 변경 이력:
 * - 2026-12-29 비밀번호가 바뀌었는지 알 수 없으면 그렇게 말하고 저장을 묻지 않음 (작업 1309,
 *   docs/chromite/swing-conn-advanced.md "비밀번호 바꾸기")
 */
public class DBAuthUtils {
    private static final Log log = Log.getLog(DBAuthUtils.class);
    private static final String RUNTIME_ATTR_PASSWORD_CHANGE_INFO = "chromite.password-change.info";
    private static final String externalAuthSuccessHtml;

    static {
        try (InputStream is = DBAuthUtils.class.getResourceAsStream("external_auth_success.html")) {
            Objects.requireNonNull(is, "external_auth_success not found");
            externalAuthSuccessHtml = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     *
     * @param monitor to execute query changing password
     * @param dataSourceContainer for connection configuration using and changing
     * @param passwordChangeManager manage syntax of password changing
     * @return First, it will check the program on the headless mode and returns false if it is in this mode.
     * If not, the dialog for changing the current password will be shown.
     * If the user inputs a new password - the password will be changed in the database.
     * Other cases - false will be returned.
     */
    public static boolean promptAndChangePasswordForCurrentUser(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer dataSourceContainer,
        @NotNull DBAUserPasswordManager passwordChangeManager
    ) {
        if (DBWorkbench.getPlatform().getApplication().isHeadlessMode()) {
            return false;
        }
        DBPConnectionConfiguration connectionInfo = dataSourceContainer.getConnectionConfiguration();
        DBPConnectionConfiguration actualConnectionConfiguration = dataSourceContainer.getActualConnectionConfiguration();
        String userName = getCurrentUserName(dataSourceContainer);
        String oldPassword = getCurrentUserPassword(dataSourceContainer);
        DBAPasswordChangeInfo userPassword = DBWorkbench.getPlatformUI().promptUserPasswordChange(
            ModelMessages.dialog_user_password_change_label,
            userName,
            oldPassword,
            false,
            false);
        if (userPassword != null) {
            String newPassword = userPassword.getNewPassword();
            try {
                passwordChangeManager.changeUserPassword(monitor, userName, newPassword, oldPassword);
                if (DBWorkbench.getPlatformUI().confirmAction(
                    ModelMessages.dialog_user_password_change_question_label,
                    ModelMessages.dialog_user_password_change_question_message)
                ) {
                    actualConnectionConfiguration.setUserPassword(newPassword);
                    connectionInfo.setUserPassword(newPassword);
                    if (!dataSourceContainer.isTemporary()) {
                        dataSourceContainer.persistConfiguration();
                    }
                    return true;
                }
            } catch (SessionPasswordChange.UnknownResultException e) {
                log.warn("It is not known whether the password was changed", e);
                // Not showError: for a lost connection it shows the question about reconnecting, without this message
                DBWorkbench.getPlatformUI().showMessageBox(
                    ModelMessages.dialog_user_password_change_label,
                    NLS.bind(ModelMessages.dialog_user_password_change_unknown_message, userName) + "\n\n" + e.getMessage(),
                    true);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(
                    ModelMessages.dialog_user_password_change_label,
                    ModelMessages.dialog_user_password_change_error_message + userName, e);
            }
        }
        return false;
    }

    public static void changePasswordForCurrentUser(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer dataSourceContainer,
        @NotNull DBAUserPasswordManager passwordChangeManager,
        @NotNull DBAPasswordChangeInfo passwordInfo
    ) throws DBException {
        passwordChangeManager.changeUserPassword(
            monitor,
            passwordInfo.getUserName(),
            passwordInfo.getNewPassword(),
            passwordInfo.getOldPassword()
        );
        dataSourceContainer.getActualConnectionConfiguration().setUserPassword(passwordInfo.getNewPassword());
        dataSourceContainer.getConnectionConfiguration().setUserPassword(passwordInfo.getNewPassword());
        clearPendingPasswordChange(dataSourceContainer.getActualConnectionConfiguration());
    }

    @Nullable
    public static String getCurrentUserName(@NotNull DBPDataSourceContainer dataSourceContainer) {
        String userName = dataSourceContainer.getActualConnectionConfiguration().getUserName();
        return CommonUtils.isEmpty(userName)
            ? dataSourceContainer.getConnectionConfiguration().getUserName()
            : userName;
    }

    @Nullable
    public static String getCurrentUserPassword(@NotNull DBPDataSourceContainer dataSourceContainer) {
        String password = dataSourceContainer.getActualConnectionConfiguration().getUserPassword();
        return CommonUtils.isEmpty(password)
            ? dataSourceContainer.getConnectionConfiguration().getUserPassword()
            : password;
    }

    public static void setPendingPasswordChange(
        @NotNull DBPConnectionConfiguration configuration,
        @NotNull DBAPasswordChangeInfo passwordChangeInfo
    ) {
        configuration.setRuntimeAttribute(RUNTIME_ATTR_PASSWORD_CHANGE_INFO, passwordChangeInfo);
    }

    public static void clearPendingPasswordChange(@NotNull DBPConnectionConfiguration configuration) {
        configuration.removeRuntimeAttribute(RUNTIME_ATTR_PASSWORD_CHANGE_INFO);
    }

    @Nullable
    public static DBAPasswordChangeInfo getPendingPasswordChange(@NotNull DBPConnectionConfiguration configuration) {
        Object value = configuration.getRuntimeAttribute(RUNTIME_ATTR_PASSWORD_CHANGE_INFO);
        return value instanceof DBAPasswordChangeInfo passwordChangeInfo ? passwordChangeInfo : null;
    }

    @NotNull
    public static String getExternalBrowserSuccessResponse(@Nullable String providerName) {
        return GeneralUtils.replaceVariables(externalAuthSuccessHtml, name -> {
            var result = switch (name) {
                case "PRODUCT_NAME" -> GeneralUtils.getProductTitle();
                case "AUTH_NAME" -> providerName == null ? "for using database" : "in " + providerName;
                default -> {
                    log.error("Unknown variable: '" + name + "'");
                    yield "";
                }
            };
            return CommonUtils.escapeHtml(result);
        });
    }
}
