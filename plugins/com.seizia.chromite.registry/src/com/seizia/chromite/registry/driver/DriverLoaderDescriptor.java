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

package com.seizia.chromite.registry.driver;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBFileController;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceProvider;
import com.seizia.chromite.model.app.DBPApplication;
import com.seizia.chromite.model.connection.DBPDriverDependencies;
import com.seizia.chromite.model.connection.DBPDriverLibrary;
import com.seizia.chromite.model.connection.DBPDriverLibraryProvider;
import com.seizia.chromite.model.connection.DBPDriverLoader;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.LoggingProgressMonitor;
import com.seizia.chromite.registry.internal.RegistryMessages;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.ui.UIServiceDrivers;
import com.seizia.chromite.utils.VersionUtils;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/**
 * DriverLoaderDescriptor
 *
 * 변경 이력:
 * - 2026-11-06 드라이버 오프라인 모드({@link DriverUtils#isOfflineMode()}): 다운로드 대화상자를 열지 않고
 *   로컬 소스(설치 폴더의 maven-local, Maven 캐시, file: 저장소)에서만 파일을 찾는다. 그래도 드라이버 클래스를
 *   불러오지 못하면 파일을 직접 추가하라는 안내로 실패한다(docs/chromite/drivers.md).
 * - 2026-11-08 로컬 파일 우선({@link #hasCustomLocalDriverClass}): 사용자가 추가한 로컬 라이브러리에 드라이버 클래스가 있으면
 *   plugin.xml의 기본 다운로드 항목(Maven 등)을 내려받지도, 클래스패스에 넣지도 않는다. 기본 Maven 항목 때문에 연결할 때마다
 *   다운로드를 묻고, 취소하면 로컬 jar가 있어도 "Class not found"로 끝나던 문제(Altibase 등, docs/chromite/drivers.md "로컬 파일 우선").
 * - 2026-11-12 {@link #checkFilesPresence}: 연결 시도의 처음에 파일을 내려받지 않았으면(질문·다운로드 취소, 실패) 그 시도를 끝냄. 취소해도
 *   드라이버 클래스를 읽는 단계마다 다시 물어 한 번의 연결에 질문이 세 번 떴다(앱 변경 #85, docs/chromite/drivers.md "내려받기를 취소하면")
 * - 2026-12-25 {@link #findFileToAdd}: 제품에 없고 내려받지도 않는 드라이버 파일이 없으면 그 파일을 추가하라는 안내로 끝냄
 *   (작업 714, docs/chromite/drivers.md "사용자가 추가하는 드라이버 파일")
 */
public class DriverLoaderDescriptor implements DBPDriverLoader {

    public static final String DEFAULT_LOADER_ID = "default";

    private static final Log log = Log.getLog(DriverLoaderDescriptor.class);

    private final DriverDescriptor driver;
    private final List<DBPDriverLibraryProvider> libraryProviders = new ArrayList<>();
    private final Map<DBPDriverLibrary, List<DriverFileInfo>> resolvedFiles = new HashMap<>();

    /**
     * Parent classloader of every driver classloader that loads global libraries.
     * <p>
     * Initializes upon the initialization of the very first driver.
     */
    private static ClassLoader rootClassLoader;
    private final String loaderId;

    private Class<?> driverClass;
    private boolean isLoaded;
    private DriverClassLoader classLoader;

    private transient boolean isFailed = false;

    protected DriverLoaderDescriptor(@NotNull String loaderId, @NotNull DriverDescriptor driver) {
        this.loaderId = loaderId;
        this.driver = driver;
    }

    @NotNull
    public DriverDescriptor getDriver() {
        return driver;
    }

    public boolean isLoaded() {
        return isLoaded;
    }

    public boolean isFailed() {
        return isFailed;
    }

    @NotNull
    @Override
    public String getLoaderId() {
        return loaderId;
    }

    @NotNull
    @Override
    public List<DBPDriverLibraryProvider> getLibraryProviders() {
        return libraryProviders;
    }

    @Nullable
    @Override
    public DriverClassLoader getClassLoader() {
        return classLoader;
    }

    @NotNull
    @Override
    public <T> T getDriverInstance(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (driverClass == null) {
            loadDriver(monitor);
        }
        return (T) createDriverInstance();
    }

    public void resetDriverInstance() {
        this.driverClass = null;
        this.isLoaded = false;

        this.resolvedFiles.clear();
    }

    public void addLibraryProvider(DBPDriverLibraryProvider libraryProvider) {
        libraryProviders.add(libraryProvider);
    }

    private Object createDriverInstance() throws DBException {
        try {
            return driverClass.getConstructor().newInstance();
        } catch (InstantiationException ex) {
            throw new DBException("Can't instantiate driver class", ex);
        } catch (IllegalAccessException ex) {
            throw new DBException("Illegal access", ex);
        } catch (ClassCastException ex) {
            throw new DBException("Bad driver class name specified", ex);
        } catch (Throwable ex) {
            throw new DBException("Error during driver instantiation", ex);
        }
    }

    @Override
    public void loadDriver(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.loadDriver(monitor, false);
    }

    public void loadDriver(@NotNull DBRProgressMonitor monitor, boolean forceReload) throws DBException {
        if (isLoaded && !forceReload) {
            return;
        }
        isLoaded = false;

        loadGlobalLibraries();
        loadLibraries(monitor);

        if (driver.isLicenseRequired()) {
            String licenseText = driver.getLicense();
            if (!CommonUtils.isEmpty(licenseText) && !driver.acceptLicense(licenseText)) {
                throw new DBException("You have to accept driver '" + driver.getFullName() + "' license to be able to connect");
            }
        }

        try {
            if (!driver.isCustomDriverLoader()) {
                try {
                    // Load driver classes into core module using plugin class loader
                    driverClass = Class.forName(driver.getDriverClassName(), true, classLoader);
                } catch (Throwable ex) {
                    DBPDriverLibrary fileToAdd = findFileToAdd();
                    if (fileToAdd != null) {
                        throw createFileToAddException(fileToAdd);
                    }
                    if (DriverUtils.isOfflineMode() && needsExternalDependencies()) {
                        // Required files could not be resolved locally and offline mode forbids downloading them.
                        // The cause is logged, not chained: error dialogs show the root cause message, which
                        // would hide this explanation behind "Class not found".
                        log.debug("Driver '" + driver.getFullName() + "' class load failed in offline mode", ex);
                        throw new DBException(NLS.bind(RegistryMessages.driver_offline_files_missing, driver.getFullName()));
                    }
                    throw new DBException("Error creating driver '" + driver.getFullName()
                        + "' instance.\nMost likely required jar files are missing.\nYou should configure jars in driver settings.\n\n"
                        + "Reason: can't load driver class '" + driver.getDriverClassName() + "'",
                        ex);
                }

                isLoaded = true;
                isFailed = false;
            }
        } catch (DBException e) {
            isFailed = true;
            throw e;
        }
    }

    private void loadLibraries(@NotNull DBRProgressMonitor monitor) throws DBException {
        this.classLoader = null;

        List<Path> allLibraryFiles = validateFilesPresence(monitor);

        Set<URL> libraryURLs = new LinkedHashSet<>();
        // Load libraries
        for (Path file : allLibraryFiles) {
            URL url;
            try {
                url = file.toUri().toURL();
            } catch (MalformedURLException e) {
                log.error(e);
                continue;
            }
            libraryURLs.add(url);
        }
        // Make class loader
        ClassLoader baseClassLoader = rootClassLoader;
        if (baseClassLoader == null) {
            DBPDataSourceProvider dataSourceProvider = driver.getDataSourceProvider();
            if (dataSourceProvider.providesDriverClasses(driver)) {
                // Use driver provider class loader
                baseClassLoader = dataSourceProvider.getClass().getClassLoader();
            } else {
                // Use model classloader
                baseClassLoader = DBPDataSource.class.getClassLoader();
            }
        }
        this.classLoader = new DriverClassLoader(
            this,
            libraryURLs.toArray(new URL[0]),
            baseClassLoader);
    }

    private static synchronized void loadGlobalLibraries() {
        if (rootClassLoader == null) {
            final List<URL> libraries = new ArrayList<>();
            for (String library : DriverDescriptor.getGlobalLibraries()) {
                try {
                    libraries.add(new File(library).toURI().toURL());
                } catch (Exception e) {
                    log.error("Can't load global library '" + library + "'", e);
                }
            }
            if (libraries.isEmpty()) {
                // No point in creating redundant classloader
                return;
            }
            rootClassLoader = new URLClassLoader(libraries.toArray(new URL[0]), DriverDescriptor.class.getClassLoader());
        }
    }

    @Nullable
    public static ClassLoader getRootClassLoader() {
        return rootClassLoader;
    }

    public List<Path> getAllLibraryFiles(@NotNull DBRProgressMonitor monitor) {
        return validateFilesPresence(monitor);
    }

    public void updateFiles(boolean isExpanded) {
        validateFilesPresence(new LoggingProgressMonitor(log), true, isExpanded);
    }

    @NotNull
    @Override
    public List<Path> validateFilesPresence(@NotNull DBRProgressMonitor monitor) {
        List<Path> files = validateFilesPresence(monitor, false, false);
        return files != null ? files : Collections.emptyList();
    }

    /**
     * {@link #validateFilesPresence(DBRProgressMonitor)} at the start of a connection attempt: when the missing files
     * were not downloaded (the user canceled the question or the download, or it failed), the attempt ends here.
     * Otherwise each later step that loads the driver class (connection properties, the driver instance) asked again,
     * and one attempt showed the question several times. In offline mode nothing is asked, and the class loading gives
     * its own explanation, so this does not fail there.
     * <p>
     * A file that only the user can add is checked first: without it the driver cannot work, so there is no point in
     * asking to download the others. It may also be one of the global libraries; then only the class loading can tell.
     *
     * @throws DBException the driver files were not downloaded, or the user has to add one
     */
    public void checkFilesPresence(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBPDriverLibrary fileToAdd = DriverDescriptor.getGlobalLibraries().length == 0 ? findFileToAdd() : null;
        if (fileToAdd != null) {
            throw createFileToAddException(fileToAdd);
        }
        if (validateFilesPresence(monitor, false, false) == null && !DriverUtils.isOfflineMode()) {
            throw new DBException(NLS.bind(RegistryMessages.driver_files_not_downloaded, driver.getFullName()));
        }
    }

    /**
     * A predefined JAR file of the driver that neither comes with the product nor is downloaded (a local path in the
     * plugin.xml) and is not on this computer. Once the user has added a JAR file or an artifact to the driver, that is
     * taken as the missing file: its name and version need not be the predefined ones.
     *
     * @return the missing library, or null when the user has nothing to add
     */
    @Nullable
    private DBPDriverLibrary findFileToAdd() {
        DBPDriverLibrary missing = null;
        for (DBPDriverLibrary library : driver.getDriverLibraries()) {
            if (library.isDisabled() || !library.matchesCurrentPlatform() || library.getType() != DBPDriverLibrary.FileType.jar) {
                continue;
            }
            Path localFile = library.isDownloadable() ? null : library.getLocalFile();
            boolean present = localFile != null && Files.exists(localFile);
            if (library.isCustom()) {
                if (library.isDownloadable() || present) {
                    return null;
                }
            } else if (missing == null && !present && !library.isOptional() && library instanceof DriverLibraryLocal
                && !library.isDownloadable()) {
                missing = library;
            }
        }
        return missing;
    }

    /**
     * The class not found cause is what makes the connect error dialog offer to edit the driver, where the file is added.
     * That dialog shows only the causes of the connect error (the connect status drops the outermost message), so what
     * to do is said in a cause of its own.
     */
    @NotNull
    private DBException createFileToAddException(@NotNull DBPDriverLibrary library) {
        Path fileName = Path.of(library.getPath()).getFileName();
        return new DBException(
            NLS.bind(RegistryMessages.driver_file_missing, driver.getFullName(), fileName),
            new DBException(
                NLS.bind(RegistryMessages.driver_file_to_add, fileName),
                new ClassNotFoundException(driver.getDriverClassName())));
    }

    @Override
    public boolean needsExternalDependencies() {
        List<DBPDriverLibrary> libraries = getAllLibraries();
        boolean localDriverClass = hasCustomLocalDriverClass(driver.getDriverClassName(), libraries);
        for (DBPDriverLibrary library : libraries) {
            if (library.isDisabled() || library.isOptional() || !library.matchesCurrentPlatform()
                || isReplacedByLocalLibrary(library, localDriverClass)) {
                continue;
            }
            if (library.getType() == DBPDriverLibrary.FileType.license) {
                continue;
            }
            if (!isResolvedLibraryPresent(library)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the library files, or null when the missing files were not downloaded
     */
    @Nullable
    private List<Path> validateFilesPresence(@NotNull DBRProgressMonitor monitor, boolean resetVersions, boolean isShowExpanded) {
        if (DBWorkbench.isDistributed()) {
            // We are in distributed mode
            return syncDistributedDependencies(monitor);
        }
        DBPApplication application = DBWorkbench.getPlatform().getApplication();

        // don't download driver libraries in web application
        if (!application.isMultiuser() && !downloadDriverLibraries(monitor, resetVersions, isShowExpanded)) {
            return null;
        }

        List<Path> result = new ArrayList<>();

        List<DBPDriverLibrary> libraries = getAllLibraries();
        boolean localDriverClass = hasCustomLocalDriverClass(driver.getDriverClassName(), libraries);
        for (DBPDriverLibrary library : libraries) {
            if (library.isDisabled() || !library.matchesCurrentPlatform()) {
                // Wrong OS or architecture
                continue;
            }
            if (isReplacedByLocalLibrary(library, localDriverClass)) {
                // Files downloaded earlier are left out too: the user's driver class must not be shadowed by them
                continue;
            }
            if (library.isDownloadable()) {
                List<DriverFileInfo> files = resolvedFiles.get(library);
                if (files != null) {
                    for (DriverFileInfo file : files) {
                        if (file.getFile() == null) {
                            continue;
                        }
                        if (!IOUtils.isFileFromDefaultFS(file.getFile())) {
                            copyLibsFromExternalStorage(library, file.getFile(), result);
                        } else if (!result.contains(file.getFile())) {
                            result.add(file.getFile());
                        }
                    }
                }
            } else {
                if (library.getType() == DBPDriverLibrary.FileType.license) {
                    continue;
                }
                Path localFile = library.getLocalFile();
                if (localFile == null) {
                    continue;
                }

                if (IOUtils.isFileFromDefaultFS(localFile)) {
                    if (Files.isDirectory(localFile)) {
                        result.addAll(readJarsFromDir(localFile));
                    }
                    if (!result.contains(localFile)) {
                        result.add(localFile);
                    }
                } else {
                    copyLibsFromExternalStorage(library, localFile, result);
                }
            }
        }

        // Check if local files are zip archives with jars inside
        return DriverUtils.extractZipArchives(result);
    }

    private void copyLibsFromExternalStorage(DBPDriverLibrary library, Path localFile, List<Path> result) {
        Path tempDriversDir = DriverDescriptor.getExternalDriversStorageFolder();
        Path driverLibsFolder = Files.isDirectory(localFile) ? Path.of(library.getPath()) :
            Path.of(library.getPath()).getParent();
        Path realDriverLibsFolder = tempDriversDir.resolve(driverLibsFolder);

        List<Path> externalLibraryFiles = new ArrayList<>();

        if (Files.isDirectory(localFile)) {
            externalLibraryFiles.addAll(readJarsFromDir(localFile));
        } else {
            externalLibraryFiles.add(localFile);
        }

        try {
            for (Path externalLibraryFilePath : externalLibraryFiles) {
                // toString to avoid conflict between fs
                String jarName = externalLibraryFilePath.getFileName().toString();
                Path realLibraryPath = realDriverLibsFolder.resolve(jarName);

                if (!Files.exists(realLibraryPath.getParent())) {
                    Files.createDirectories(realLibraryPath.getParent());
                }
                if (!Files.exists(realLibraryPath) ||
                    Files.getLastModifiedTime(realLibraryPath).toInstant()
                        .isBefore(Files.getLastModifiedTime(externalLibraryFilePath).toInstant())) {
                    log.info("Copy driver library from from external file system " + externalLibraryFilePath + " to " +
                        "the temporary location " + realLibraryPath);
                    Files.copy(
                        externalLibraryFilePath,
                        realLibraryPath,
                        StandardCopyOption.REPLACE_EXISTING
                    );
                }
                if (!result.contains(realLibraryPath)) {
                    result.add(realLibraryPath);
                }
            }
        } catch (Exception e) {
            log.error("Error during copy of library file '" + library + "'", e);
        }
    }

    /**
     * Whether a user-added (custom) local jar or folder that exists has the driver class.
     * <p>
     * Then the user's files are the driver, and the predefined downloadable libraries (the default Maven entries of
     * plugin.xml) are not needed: {@link #isReplacedByLocalLibrary} leaves them out. Only custom libraries count, because
     * a predefined local library may come with a predefined Maven entry that the driver needs at run time (for example
     * the Cloud SQL socket factory of {@code postgres-gcloud-jdbc} next to the bundled PostgreSQL jar). The jars are
     * only looked into (no class loader, no class initialization); ZIP archives with nested jars are not.
     */
    public static boolean hasCustomLocalDriverClass(@Nullable String driverClassName, @NotNull Collection<? extends DBPDriverLibrary> libraries) {
        if (CommonUtils.isEmpty(driverClassName)) {
            return false;
        }
        String classEntry = driverClassName.replace('.', '/') + ".class";
        for (DBPDriverLibrary library : libraries) {
            if (!library.isCustom() || library.isDownloadable() || library.isDisabled() || !library.matchesCurrentPlatform()
                || library.getType() != DBPDriverLibrary.FileType.jar) {
                continue;
            }
            Path localFile = library.getLocalFile();
            if (localFile == null || !IOUtils.isFileFromDefaultFS(localFile) || !Files.exists(localFile)) {
                continue;
            }
            if (Files.isDirectory(localFile)) {
                // A folder library puts the folder itself and its jars on the class path
                if (Files.isRegularFile(localFile.resolve(classEntry))) {
                    return true;
                }
                try (Stream<Path> list = Files.list(localFile)) {
                    if (list.anyMatch(file -> file.getFileName().toString().endsWith(DBPDriverLibrary.FILE_EXT_JAR)
                        && jarHasEntry(file, classEntry))) {
                        return true;
                    }
                } catch (IOException e) {
                    log.debug("Error reading driver directory '" + localFile + "'", e);
                }
            } else if (jarHasEntry(localFile, classEntry)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A predefined downloadable library that a custom local library replaces (see {@link #hasCustomLocalDriverClass}).
     */
    public static boolean isReplacedByLocalLibrary(@NotNull DBPDriverLibrary library, boolean customLocalDriverClass) {
        return customLocalDriverClass && library.isDownloadable() && !library.isCustom();
    }

    private static boolean jarHasEntry(@NotNull Path file, @NotNull String entry) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return zip.getEntry(entry) != null;
        } catch (IOException e) {
            log.debug("Can't read driver library '" + file + "'", e);
            return false;
        }
    }

    @NotNull
    private List<DBPDriverLibrary> getAllLibraries() {
        List<DBPDriverLibrary> libraries = new ArrayList<>(driver.getDriverLibraries());
        if (!libraryProviders.isEmpty()) {
            for (DBPDriverLibraryProvider dlp : libraryProviders) {
                libraries.addAll(dlp.getDriverLibraries());
            }
        }
        return libraries;
    }

    @Override
    public boolean downloadDriverLibraries(@NotNull DBRProgressMonitor monitor, boolean resetVersions) {
        return downloadDriverLibraries(monitor, resetVersions, false);
    }

    public boolean downloadDriverLibraries(@NotNull DBRProgressMonitor monitor, boolean resetVersions, boolean isShowExpanded) {
        final DriverDependencies dependencies = getDriverDependencies(resetVersions, false);
        if (dependencies == null) {
            return true;
        }
        boolean downloadOk;
        if (DriverUtils.isOfflineMode()) {
            // No download dialog: resolve silently from local sources, remote access is blocked further down
            downloadOk = DriverUtils.downloadDriverFiles(monitor, driver, dependencies);
        } else {
            UIServiceDrivers serviceDrivers = DBWorkbench.getService(UIServiceDrivers.class);
            downloadOk = serviceDrivers != null ?
                serviceDrivers.downloadDriverFiles(monitor, driver, dependencies, isShowExpanded) :
                DriverUtils.downloadDriverFiles(monitor, driver, dependencies);
        }
        if (!downloadOk) {
            return false;
        }
        if (resetVersions) {
            Map<DBPDriverLibrary, List<DriverFileInfo>> tempResolvedFiles = new HashMap<>();
            // some drivers need to have embedded driver files so we cannot remove it from resolved files
            resolvedFiles.forEach((key, value) -> {
                if (key.isEmbedded()) {
                    tempResolvedFiles.put(key, value);
                }
            });
            resetDriverInstance();
            resolvedFiles.putAll(tempResolvedFiles);
        }
        for (DBPDriverDependencies.DependencyNode node : dependencies.getLibraryMap()) {
            List<DriverFileInfo> info = new ArrayList<>();
            resolvedFiles.put(node.library, info);
            collectLibraryFiles(node, info);
        }
        try {
            driver.getProviderDescriptor().getRegistry().saveDrivers();
        } catch (DBException e) {
            log.error("Error saving drivers config", e);
        }
        return true;
    }

    @Override
    public boolean isDriverInstalled() {
        return getDriverDependencies(false, true) == null;
    }

    /**
     * Returns driver dependencies if some driver files are not found and can be downloaded.
     */
    @Nullable
    public DriverDependencies getDriverDependencies(boolean resetVersions, boolean skipLicense) {
        boolean localLibsExists = false;
        final List<DBPDriverLibrary> downloadCandidates = new ArrayList<>();
        List<DBPDriverLibrary> libraries = getAllLibraries();
        boolean localDriverClass = hasCustomLocalDriverClass(driver.getDriverClassName(), libraries);
        for (DBPDriverLibrary library : libraries) {
            if (library.isDisabled()) {
                // Nothing we can do about it
                continue;
            }
            if (isReplacedByLocalLibrary(library, localDriverClass)) {
                // Not used, so not downloaded (not even by Download/Update)
                continue;
            }
            if (!library.matchesCurrentPlatform()) {
                // Wrong OS or architecture
                continue;
            }
            if (skipLicense && library.getType() == DBPDriverLibrary.FileType.license) {
                // Do not validate driver presence if not a license is absent
                continue;
            }
            if (library.isDownloadable()) {
                boolean allExists = true;
                if (resetVersions) {
                    allExists = false;
                } else {
                    List<DriverFileInfo> files = resolvedFiles.get(library);
                    if (files == null) {
                        allExists = false;
                    } else {
                        if (DBWorkbench.isDistributed()) {
                            break;
                        }
                        for (DriverFileInfo file : files) {
                            if (file.getFile() == null || !Files.exists(getDriverFilePath(file))) {
                                allExists = false;
                                break;
                            }
                        }
                    }
                }
                if (!allExists) {
                    downloadCandidates.add(library);
                }
            } else {
                localLibsExists = true;
            }
        }

        if (downloadCandidates.isEmpty() && (localLibsExists || driver.getDriverFileSources().isEmpty())) {
            return null;
        }
        return new DriverDependencies(downloadCandidates);
    }

    private boolean isResolvedLibraryPresent(@NotNull DBPDriverLibrary library) {
        if (library.isDownloadable()) {
            List<DriverFileInfo> files = resolvedFiles.get(library);
            if (files == null) {
                return false;
            } else {
                for (DriverFileInfo file : files) {
                    if (file.getFile() == null || !Files.exists(getDriverFilePath(file))) {
                        return false;
                    }
                }
            }
            return true;
        } else {
            Path localFile = library.getLocalFile();
            return localFile != null && Files.exists(localFile);
        }
    }

    private Path getDriverFilePath(@NotNull DriverFileInfo file) {
        if (DBWorkbench.isDistributed()) {
            return DriverDescriptor.getExternalDriversStorageFolder().resolve(file.getFile());
        }
        return file.getFile();
    }


    public Map<DBPDriverLibrary, List<DriverFileInfo>> getResolvedFiles() {
        return resolvedFiles;
    }

    @NotNull
    private Collection<? extends Path> readJarsFromDir(@NotNull Path localFile) {
        try (Stream<Path> list = Files.list(localFile)) {
            return list
                .filter(p -> {
                    String fileName = p.getFileName().toString();
                    return fileName.endsWith(DBPDriverLibrary.FILE_EXT_JAR) || fileName.endsWith(DBPDriverLibrary.FILE_EXT_ZIP);
                })
                .collect(Collectors.toList());
        } catch (IOException e) {
            log.error("Error reading driver directory '" + localFile + "'", e);
            return Collections.emptyList();
        }
    }

    /**
     * Sync driver libs with remote server
     */
    @NotNull
    private List<Path> syncDistributedDependencies(@NotNull DBRProgressMonitor monitor) {
        List<Path> localFilePaths = new ArrayList<>();

        final Map<DBPDriverLibrary, List<DriverFileInfo>> downloadCandidates = new LinkedHashMap<>();
        Path driverFolder = DriverDescriptor.getExternalDriversStorageFolder();
        for (DBPDriverLibrary library : getAllLibraries()) {
            if (monitor.isCanceled()) {
                break;
            }
            if (library.isDisabled() || !library.matchesCurrentPlatform()) {
                continue;
            }
            if ((library instanceof DriverLibraryLocal localLib && localLib.isUseOriginalJar()) || library instanceof DriverLibraryBundle) {
                var localFile = library.getLocalFile();
                if (localFile == null) {
                    continue;
                }
                localFilePaths.add(localFile);
                if (Files.isDirectory(localFile)) {
                    localFilePaths.addAll(readJarsFromDir(localFile));
                }
            }
            List<DriverFileInfo> files = resolvedFiles.get(library);
            if (files != null) {
                for (DriverFileInfo depFile : files) {
                    if (monitor.isCanceled()) {
                        break;
                    }
                    Path localDriverFile = driverFolder.resolve(depFile.getFile().toString());
                    if (crcNotMatch(depFile, localDriverFile))
                    {
                        downloadCandidates
                            .computeIfAbsent(library, key -> new ArrayList<>())
                            .add(depFile);
                    } else {
                        localFilePaths.add(localDriverFile);
                    }
                }
            }
        }

        if (!downloadCandidates.isEmpty()) {
            DBFileController fileController = DBWorkbench.getPlatform().getFileController();
            for (var libEntry : downloadCandidates.entrySet()) {
                if (monitor.isCanceled()) {
                    break;
                }
                DBPDriverLibrary library = libEntry.getKey();
                List<DriverFileInfo> libFiles = libEntry.getValue();
                monitor.beginTask("Load driver library '" + library.getDisplayName() + "'", libFiles.size());
                for (DriverFileInfo fileInfo : libFiles) {
                    if (monitor.isCanceled()) {
                        break;
                    }
                    try {
                        Path localDriverFile = driverFolder.resolve(fileInfo.getFile().toString());
                        if (!Files.exists(localDriverFile.getParent())) {
                            Files.createDirectories(localDriverFile.getParent());
                        }

                        monitor.subTask("Load driver file '" + fileInfo.getId() + "'");
                        byte[] fileData = fileController.loadFileData(
                            DBFileController.TYPE_DATABASE_DRIVER,
                            DriverUtils.getDistributedLibraryPath(fileInfo.getFile())
                        );
                        Files.write(localDriverFile, fileData, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.CREATE);
                        fileInfo.setFileCRC(DriverUtils.calculateFileCRC(localDriverFile));
                        localFilePaths.add(localDriverFile);
                    } catch (Exception e) {
                        log.error("Error downloading driver file '" + fileInfo.getFile() + "'", e);
                    } finally {
                        monitor.worked(1);
                    }
                }
                monitor.done();
            }
        }

        if (!libraryProviders.isEmpty()) {
            // Add resolved files from default loader
            resolvedFiles.putAll(driver.getDefaultDriverLoader().resolvedFiles);
        }
        return DriverUtils.extractZipArchives(localFilePaths);
    }

    private static boolean crcNotMatch(@NotNull DriverFileInfo depFile, @NotNull Path localDriverFile) {
        return !Files.exists(localDriverFile) || depFile.getFileCRC() == 0 ||
            depFile.getFileCRC() != DriverUtils.calculateFileCRC(localDriverFile);
    }

    List<DriverFileInfo> getCachedFiles(@NotNull DBPDriverLibrary library) {
        return resolvedFiles.get(library);
    }

    private void checkDriverVersion(@NotNull DBRProgressMonitor monitor) throws IOException {
        for (DBPDriverLibrary library : getAllLibraries()) {
            final Collection<String> availableVersions = library.getAvailableVersions(monitor);
            if (!CommonUtils.isEmpty(availableVersions)) {
                final String curVersion = library.getVersion();
                String latestVersion = VersionUtils.findLatestVersion(availableVersions);
                if (latestVersion != null && !latestVersion.equals(curVersion)) {
                    log.debug("Update driver " + driver.getName() + " " + curVersion + "->" + latestVersion);
                }
            }
        }

    }

    public boolean isLibraryResolved(@NotNull DBPDriverLibrary library) {
        return !library.isDownloadable() || !CommonUtils.isEmpty(resolvedFiles.get(library));
    }

    public Collection<DriverFileInfo> getLibraryFiles(@NotNull DBPDriverLibrary library) {
        return resolvedFiles.get(library);
    }

    private void collectLibraryFiles(@NotNull DBPDriverDependencies.DependencyNode node, @NotNull List<DriverFileInfo> files) {
        if (node.duplicate) {
            return;
        }
        files.add(new DriverFileInfo(node.library));
        for (DBPDriverDependencies.DependencyNode sub : node.dependencies) {
            collectLibraryFiles(sub, files);
        }
    }


    /**
     * Removes all resolved files associated with the given driver library.
     * This effectively resets the library's file list to an empty state.
     *
     * @param library the driver library whose associated files should be removed
     */
    public void removeLibraryFiles(@NotNull DBPDriverLibrary library) {
        resolvedFiles.put(library, new ArrayList<>());
    }

    public void addLibraryFile(@NotNull DBPDriverLibrary library, @NotNull DriverFileInfo fileInfo) {
        List<DriverFileInfo> files = resolvedFiles.computeIfAbsent(library, k -> new ArrayList<>());
        files.add(fileInfo);
    }

    /**
     * Add resolved files to all libraries
     */
    @Override
    public boolean resolveDriverFiles(@NotNull Path targetFileLocation) {
        List<? extends DBPDriverLibrary> libraries = getAllLibraries();
        if (libraries.isEmpty()) {
            return false;
        }
        // we need to check resolved files from config for remove or maven libraries
        Map<DBPDriverLibrary, List<DriverFileInfo>> tempResolvedFiles = new HashMap<>(resolvedFiles);
        resolvedFiles.clear();
        for (DBPDriverLibrary library : libraries) {
            // We need to sync resolved files with real files of library
            // - Local files are linked directly
            // - Local folders are linked to folder's contents
            if (library instanceof DriverLibraryLocal && !library.isDownloadable()) {
                List<DriverFileInfo> libraryFiles = new ArrayList<>();

                if (library.isCustom()) {
                    // Resolve custom libraries directly from file
                    Path customFile = targetFileLocation
                        .resolve(library.getPath());
                    if (Files.exists(customFile)) {
                        customFile = targetFileLocation.relativize(customFile);
                        DriverFileInfo fileInfo = new DriverFileInfo(
                            library.getId(),
                            library.getVersion(),
                            library.getType(),
                            customFile,
                            library.getPath()
                        );
                        libraryFiles.add(fileInfo);
                        resolvedFiles.put(library, libraryFiles);
                        continue;
                    } else {
                        log.debug("Driver library path '" + library.getPath() + "' cannot be resolved at '" + customFile + "'. Skipping.");
                    }
                }
                Path srcLocalFile = library.getLocalFile();
                if (srcLocalFile == null) {
                    if (library.getType() != DBPDriverLibrary.FileType.license) {
                        log.warn("\t-Driver '" + driver.getFullId() + "' library file '" + library.getPath() + "' is missing");
                    }
                    continue;
                }
                if (!Files.exists(srcLocalFile)) {
                    if (library.getType() != DBPDriverLibrary.FileType.license) {
                        log.warn("\tDriver '" + driver.getFullId() + "' library file '" + srcLocalFile.toAbsolutePath() + "' doesn't exist");
                    }
                    continue;
                }

                String targetPath = library.getPath();
                int divPos = targetPath.indexOf(":");
                if (divPos != -1) {
                    targetPath = targetPath.substring(divPos + 1);
                    while (targetPath.startsWith("/")) targetPath = targetPath.substring(1);
                }

                if (Files.isDirectory(srcLocalFile)) {
                    Path targetFolder = targetFileLocation.resolve(targetPath);

                    try {
                        resolveDirectories(targetFileLocation, library, srcLocalFile, targetFolder, libraryFiles);
                    } catch (IOException e) {
                        log.error("Error resolving directory files at '" + srcLocalFile + "'", e);
                    }
                } else {
                    Path trgLocalFile = targetFileLocation.resolve(targetPath);
                    DriverFileInfo fileInfo = resolveFile(targetFileLocation, library, srcLocalFile, trgLocalFile);
                    if (fileInfo != null) {
                        libraryFiles.add(fileInfo);
                    }
                }

                if (!libraryFiles.isEmpty()) {
                    resolvedFiles.put(library, libraryFiles);
                }

            } else {
                // we need to check that resolved files from drivers.xml are exist
                // we don't want to resolve maven artifact from maven registry (it takes a long time)
                List<DriverFileInfo> libraryResolvedFiles = tempResolvedFiles.get(library);
                if (libraryResolvedFiles == null || libraryResolvedFiles.isEmpty()) {
                    continue;
                }
                List<DriverFileInfo> libraryFiles = new ArrayList<>();
                for (DriverFileInfo fileInfo : libraryResolvedFiles) {
                    try {
                        Path targetFile = IOUtils.isFileFromDefaultFS(targetFileLocation)
                                          ? targetFileLocation.resolve(fileInfo.getFile())
                                          : targetFileLocation.resolve(fileInfo.getFileLocation());

                        if (Files.exists(targetFile)) {
                            libraryFiles.add(fileInfo);
                        }
                    } catch (Exception e) {
                        log.error("Error resolve: " + targetFileLocation + " with " + fileInfo.getFile());
                        log.error(e.getMessage(), e);
                    }
                }
                if (!libraryFiles.isEmpty()) {
                    resolvedFiles.put(library, libraryFiles);
                }
            }
        }
        if (resolvedFiles.isEmpty()) {
            return false;
        }
        driver.setModified(true);
        return true;
    }

    private void resolveDirectories(
        @NotNull Path targetFileLocation,
        @NotNull DBPDriverLibrary library,
        @NotNull Path srcLocalFile,
        @NotNull Path trgLocalFile,
        @NotNull List<DriverFileInfo> libraryFiles
    ) throws IOException {
        // Resolve directory contents
        try (Stream<Path> list = Files.list(srcLocalFile)) {
            List<Path> srcDirFiles = list.toList();
            for (Path dirFile : srcDirFiles) {
                String fileName = dirFile.getFileName().toString();
                // Skip non-libraries
                if (fileName.endsWith(DBPDriverLibrary.FILE_EXT_TXT)) {
                    continue;
                }
                Path trgDirFile = trgLocalFile.resolve(dirFile.getFileName().toString());
                if (Files.isDirectory(dirFile)) {
                    resolveDirectories(targetFileLocation, library, dirFile, trgDirFile, libraryFiles);
                } else {
                    DriverFileInfo fileInfo = resolveFile(targetFileLocation, library, dirFile, trgDirFile);
                    if (fileInfo != null) {
                        libraryFiles.add(fileInfo);
                    }
                }
            }
        }
    }

    @NotNull
    private DriverFileInfo resolveFile(
        @NotNull Path targetFileLocation,
        @NotNull DBPDriverLibrary library,
        @NotNull Path srcLocalFile,
        @NotNull Path trgLocalFile
    ) {
        Path relPath = targetFileLocation.relativize(trgLocalFile);
        DriverFileInfo info = new DriverFileInfo(trgLocalFile.getFileName().toString(), null, library.getType(),
            relPath, trgLocalFile.toString());
        info.setFileCRC(DriverUtils.calculateFileCRC(srcLocalFile));
        return info;
    }


}
