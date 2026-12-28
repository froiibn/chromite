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

package com.seizia.chromite.model.connection;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceProvider;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialectMetadata;
import org.jkiss.utils.Pair;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DBPDriver
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: {@link #matchesId}가 복사한 드라이버의 원본에도 맞음(작업 954, docs/chromite/driver-copies.md)
 * - 2026-12-28 Chromite: 회사 정책이 복사한 드라이버의 원본을 물음({@link #getSourceDriverId}, 작업 1131, docs/chromite/company-policy.md)
 */
public interface DBPDriver extends DBPNamedObject, DBPDriverLibraryProvider {

    @Nullable
    default DBPDataSourceType getDataSourceType() {
        return getProviderDescriptor().getDataSourceType();
    }

    /**
     * Driver contributor
     */
    @NotNull
    DBPDataSourceProvider<?> getDataSourceProvider();

    @NotNull
    DBPDataSourceProviderDescriptor getProviderDescriptor();

    @NotNull
    String getId();

    @NotNull
    String getProviderId();

    @Deprecated
    @Nullable
    String getCategory();

    @NotNull
    List<String> getCategories();

    @NotNull
    String getFullName();

    @Nullable
    String getDescription();

    @NotNull
    DBPImage getIcon();

    @NotNull
    DBPImage getPlainIcon();

    @NotNull
    DBPImage getIconBig();

    @Nullable
    DBPImage getLogoImage();

    @Nullable
    String getDriverClassName();

    /**
     * The class name before the user edited the driver; null for a driver the user registered.
     */
    @Nullable
    String getOrigClassName();

    @Nullable
    String getDefaultHost();

    @Nullable
    String getDefaultPort();

    /**
     * The default port before the user edited the driver; null for a driver the user registered.
     */
    @Nullable
    String getOrigDefaultPort();

    @Nullable
    String getDefaultDatabase();

    @Nullable
    String getDefaultServer();

    @Nullable
    String getDefaultUser();

    @Nullable
    String getSampleURL();

    @Nullable
    String getWebURL();

    @Nullable
    String getPropertiesWebURL();

    @Nullable
    String getDatabaseDocumentationSuffixURL();

    @NotNull
    SQLDialectMetadata getScriptDialect();

    boolean isClientRequired();

    boolean supportsDriverProperties();

    boolean isEmbedded();

    /**
     * {@link #isEmbedded()} before the user edited the driver; false for a driver the user registered.
     */
    boolean isOrigEmbedded();
    boolean isPropagateDriverProperties();
    boolean isAnonymousAccess();
    boolean isAllowsEmptyPassword();
    boolean isLicenseRequired();
    boolean isCustomDriverLoader();
    boolean isSampleURLApplicable();
    boolean isCustomEndpointInformation();

    // Check that driver needs only on connection for all operations
    boolean isSingleConnection();
    // Check that driver is thread safe (default mode)
    boolean isThreadSafeDriver();

    // Can be created
    boolean isInstantiable();
    // Driver shipped along with JDK/DBeaver, doesn't need any additional libraries. Basically it is ODBC driver.
    boolean isInternalDriver();
    // Custom driver: created by user
    boolean isCustom();
    // Temporary driver: used for automatically created drivers when connection  configuration is broken
    boolean isTemporary();

    boolean isDisabled();
    @Nullable
    DBPDriver getReplacedBy();

    // Driver stub. If not null then this driver instance cannot be created
    @Nullable
    DBPDriverStub getDriverStub();

    /**
     * @return a pair of providerId and driverId for each of driver replacement
     */
    @NotNull
    List<Pair<String,String>> getDriverReplacementsInfo();

    int getPromotedScore();

    @Nullable
    DBXTreeNode getNavigatorRoot();

    @NotNull
    DBPPropertyDescriptor[] getMainPropertyDescriptors();

    @NotNull
    DBPPropertyDescriptor[] getProviderPropertyDescriptors();

    @NotNull
    Map<String, Object> getDefaultConnectionProperties();

    @NotNull
    Map<String, Object> getConnectionProperties();

    @NotNull
    Map<String, Object> getDriverParameters();

    @Nullable
    Object getDriverParameter(String name);

    boolean isSupportedByLocalSystem();

    @Nullable
    String getLicense();

    /**
     * Client manager or null
     */
    @Nullable
    DBPNativeClientLocationManager getNativeClientManager();

    @NotNull
    List<DBPNativeClientLocation> getNativeClientLocations();

    @NotNull
    List<? extends DBPDriverFileSource> getDriverFileSources();

    @NotNull
    DBPDriverLoader getDefaultDriverLoader();

    @NotNull
    DBPDriverLoader getDriverLoader(@NotNull DBPDataSourceContainer dataSourceContainer);

    @NotNull
    List<DBPDriverLoader> getAllDriverLoaders();

    void validateFilesPresence(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer dataSourceContainer
    ) throws DBException;

    void resetDriverInstance();

    @Nullable
    String getConnectionURL(DBPConnectionConfiguration configuration) throws DBException;

    /**
     * Create copy of
     */
    @NotNull
    DBPDriver createOriginalCopy();

    /**
     * Show supported configuration types
     */
    @NotNull
    Set<DBPDriverConfigurationType> getSupportedConfigurationTypes();

    @NotNull
    Set<String> getSupportedPageFields();

    @NotNull
    default String getFullId() {
        return getProviderId() + ":" + getId();
    }

    // Anonymized driver ID for statistics
    @NotNull
    default String getPreconfiguredId() {
        return isCustom() ? getProviderId() + ":custom-driver" : getFullId();
    }

    /**
     * Compare driverId to this driver, its replacements and, for a copy, the driver it was copied from
     */
    boolean matchesId(@NotNull String driverId);

    /**
     * The ID of the built-in driver this one was copied from, also through other copies. Null for a built-in driver, empty for
     * one the user made that is no copy or whose original is not known (an older version wrote it).
     */
    @Nullable
    String getSourceDriverId();

    /**
     * Returns true if the driver supports virtual keys.
     * @return true or false
     */
    boolean supportsVirtualKeys();

}
