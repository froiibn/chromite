/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ui.swing;

import com.seizia.chromite.Log;
import com.seizia.chromite.LogOutputStream;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPConnectionBootstrap;
import com.seizia.chromite.model.connection.DBPConnectionConfiguration;
import com.seizia.chromite.model.connection.DBPDataSourceProviderDescriptor;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.connection.DBPDriverLibrary;
import com.seizia.chromite.model.net.DBWHandlerConfiguration;
import com.seizia.chromite.model.net.DBWNetworkProfile;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.SupportMessages;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.osgi.framework.Bundle;
import org.osgi.service.prefs.BackingStoreException;
import org.osgi.service.prefs.Preferences;

import javax.management.MBeanServer;
import javax.management.ObjectName;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.awt.Rectangle;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Help &gt; Collect Diagnostic Information: one zip file for support, with no secret and no connection detail.
 *
 * 설계:
 * <ul>
 *     <li>항목({@link #plan}): {@code contents.txt}(이 목록과 거른 방법), {@code system.txt}(제품 버전·빌드, 운영체제, Java 런타임,
 *     메모리, 화면, 작업 공간의 프로젝트·연결 수, JVM 인수), {@code bundles.txt}(OSGi 번들과 상태), {@code drivers.txt}(연결이 쓰는
 *     드라이버와 사용자 드라이버: ID, 이름, 클래스, 라이브러리 파일 이름, 쓰는 연결 수), {@code settings.txt}(Chromite 번들의 사용자 설정 값),
 *     {@code logs/}(작업 공간의 디버그 로그와 회전된 것, Eclipse 플랫폼 로그). 저장 전에 사용자에게 이 목록을 보인다(결정 D16).</li>
 *     <li>넣지 않는 것: OS 보안 저장소와 자격 증명 파일, 연결 설정 파일, 쿼리 기록, 쿼리 창 복원 파일, 스크립트와 쿼리 라이브러리,
 *     작업 실행 로그와 쿼리 관리자 로그 파일(SQL 문과 결과가 들어 있다). SWT는 작업 실행 로그를 넣었으나, 실행한 SQL이 그대로 들어 있어 뺐다.</li>
 *     <li>거르기: 모든 글은 {@link DiagnosticFilter}를 지난다. 이 작업 공간의 연결·네트워크 프로필에서 모은 값(이름, 호스트, 서버, 데이터베이스,
 *     사용자, URL, 비밀번호, 속성 값)과 OS 사용자 이름·컴퓨터 이름·로컬 폴더를 메모리에서만 쓰고 파일에는 남기지 않는다. 로그는 구조 줄만 남긴다.
 *     설정 값은 키가 비밀·경로·이름·기록처럼 보이지 않고 값이 참·거짓·숫자·짧은 낱말일 때만 보이고, 나머지는 {@code [removed]}다.</li>
 *     <li>파일은 사용자가 고른 곳에만 쓴다. 같은 폴더의 임시 파일에 다 쓴 뒤 옮기므로, 취소나 실패가 반쯤 쓴 파일을 남기지 않는다.
 *     어디로도 보내지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (앱 변경 388, docs/chromite/support-tools.md)
 * - 2026-12-29 네트워크 경로의 라이브러리는 열어 보지 않음 (작업 1177, docs/chromite/settings-transfer.md "네트워크 경로")
 */
final class DiagnosticBundle {

    private static final Log log = Log.getLog(DiagnosticBundle.class);

    static final String ENTRY_CONTENTS = "contents.txt"; //$NON-NLS-1$
    static final String ENTRY_SYSTEM = "system.txt"; //$NON-NLS-1$
    static final String ENTRY_BUNDLES = "bundles.txt"; //$NON-NLS-1$
    static final String ENTRY_DRIVERS = "drivers.txt"; //$NON-NLS-1$
    static final String ENTRY_SETTINGS = "settings.txt"; //$NON-NLS-1$
    private static final String LOGS_FOLDER = "logs/"; //$NON-NLS-1$
    // Eclipse platform log in the workspace's .metadata
    private static final String PLATFORM_LOG = ".log"; //$NON-NLS-1$
    // Instance preference nodes of the product's bundles
    private static final String PREFERENCE_NODE_PREFIX = "com.seizia.chromite"; //$NON-NLS-1$

    // Settings whose value is shown only when it is a plain value: no secret, path, name, address or history in a key like these
    private static final Pattern PRIVATE_KEY = Pattern.compile(
        "(?i)pass|pwd|secret|token|key|credential|auth|host|server|user|login|url|uri|path|folder|dir|home|file|root|histor|recent|"
            + "last|expanded|proxy|address|database|catalog|schema|name|value|filter|endpoint"); //$NON-NLS-1$
    private static final Pattern PLAIN_VALUE = Pattern.compile("true|false|-?\\d{1,12}(?:\\.\\d+)?|[A-Za-z_][A-Za-z0-9_-]{0,39}"); //$NON-NLS-1$
    private static final Pattern JVM_PROPERTY = Pattern.compile("(-D[^=]+)=(.*)"); //$NON-NLS-1$
    // Environment variables that name this computer or its user
    private static final List<String> LOCAL_NAME_VARIABLES = List.of("COMPUTERNAME", "USERNAME", "USERDOMAIN", "USERDNSDOMAIN", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        "LOGONSERVER", "HOSTNAME", "USER", "LOGNAME", "HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "CHROMITE_DATA"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$

    /**
     * One file of the bundle.
     *
     * @param name        its name in the zip file
     * @param description what it holds (shown before saving)
     * @param source      the log file it is filtered from, or null for a generated text
     */
    record Entry(@NotNull String name, @NotNull String description, @Nullable Path source) {
    }

    private DiagnosticBundle() {
    }

    /**
     * The files the bundle holds, in their order.
     */
    @NotNull
    static List<Entry> plan() {
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(ENTRY_CONTENTS, SupportMessages.support_entry_contents, null));
        entries.add(new Entry(ENTRY_SYSTEM, SupportMessages.support_entry_system, null));
        entries.add(new Entry(ENTRY_BUNDLES, SupportMessages.support_entry_bundles, null));
        entries.add(new Entry(ENTRY_DRIVERS, SupportMessages.support_entry_drivers, null));
        entries.add(new Entry(ENTRY_SETTINGS, SupportMessages.support_entry_settings, null));
        Path metadata = GeneralUtils.getMetadataFolder();
        Path platformLog = metadata.resolve(PLATFORM_LOG);
        if (Files.isRegularFile(platformLog)) {
            entries.add(new Entry(LOGS_FOLDER + PLATFORM_LOG, SupportMessages.support_entry_log, platformLog));
        }
        // The rotated debug logs (oldest first), then the current one, which also records this collection
        Predicate<String> rotated = LogOutputStream.getArchivedLogFileNamePredicate(DBConstants.DEBUG_LOG_FILE_NAME);
        List<Path> logs = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(metadata)) {
            for (Path file : stream) {
                if (rotated.test(file.getFileName().toString()) && Files.isRegularFile(file)) {
                    logs.add(file);
                }
            }
        } catch (IOException e) {
            log.debug("Can't list the rotated debug logs: " + e.getMessage());
        }
        logs.sort(null);
        Path debugLog = metadata.resolve(DBConstants.DEBUG_LOG_FILE_NAME);
        if (Files.isRegularFile(debugLog)) {
            logs.add(debugLog);
        }
        for (Path file : logs) {
            entries.add(new Entry(LOGS_FOLDER + file.getFileName(), SupportMessages.support_entry_log, file));
        }
        return entries;
    }

    /**
     * Writes the bundle to the file. Runs in a background job.
     */
    static void write(@NotNull DBRProgressMonitor monitor, @NotNull List<Entry> entries, @NotNull Path target) throws DBException {
        monitor.beginTask(SupportMessages.support_diag_progress, entries.size() + 1);
        Path temp = target.resolveSibling(target.getFileName() + ".part"); //$NON-NLS-1$
        boolean done = false;
        try {
            DiagnosticFilter filter = new DiagnosticFilter(collectKnownValues());
            monitor.worked(1);
            try (OutputStream file = Files.newOutputStream(temp); ZipOutputStream zip = new ZipOutputStream(file, StandardCharsets.UTF_8)) {
                for (Entry entry : entries) {
                    if (monitor.isCanceled()) {
                        throw new DBInterruptedException("Diagnostic information canceled"); //$NON-NLS-1$
                    }
                    monitor.subTask(entry.name());
                    zip.putNextEntry(new ZipEntry(entry.name()));
                    // Not closed here: closing the writer would close the zip
                    Writer writer = new BufferedWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8));
                    if (entry.source() != null) {
                        try (BufferedReader reader = Files.newBufferedReader(entry.source(), StandardCharsets.UTF_8)) {
                            filter.filterLog(reader, writer);
                        } catch (IOException e) {
                            // A log that rotated away or is not UTF-8: say so instead of failing the whole bundle
                            writer.write("[not readable: " + e.getClass().getSimpleName() + "]\n"); //$NON-NLS-1$ //$NON-NLS-2$
                        }
                    } else {
                        writer.write(generate(entry.name(), entries, filter));
                    }
                    writer.flush();
                    zip.closeEntry();
                    monitor.worked(1);
                }
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            done = true;
        } catch (IOException e) {
            throw new DBException("Can't write the diagnostic information", e); //$NON-NLS-1$
        } finally {
            monitor.done();
            if (!done) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.debug("Can't delete " + temp.getFileName() + ": " + e.getMessage()); //$NON-NLS-1$
                }
            }
        }
    }

    @NotNull
    private static String generate(@NotNull String name, @NotNull List<Entry> entries, @NotNull DiagnosticFilter filter) {
        StringWriter text = new StringWriter();
        switch (name) {
            case ENTRY_CONTENTS -> writeContents(text, entries);
            case ENTRY_SYSTEM -> writeSystem(text, filter);
            case ENTRY_BUNDLES -> writeBundles(text);
            case ENTRY_DRIVERS -> writeDrivers(text, filter);
            case ENTRY_SETTINGS -> writeSettings(text, filter);
            default -> throw new IllegalArgumentException(name);
        }
        return text.toString();
    }

    private static void writeContents(@NotNull StringWriter text, @NotNull List<Entry> entries) {
        line(text, GeneralUtils.getProductName() + " diagnostic information"); //$NON-NLS-1$
        line(text, ""); //$NON-NLS-1$
        for (Entry entry : entries) {
            line(text, entry.name());
        }
        line(text, ""); //$NON-NLS-1$
        line(text, "Not included: secure storage, credentials, connection settings, query history, query window recovery, " //$NON-NLS-1$
            + "scripts, query library, task run logs, query manager log files."); //$NON-NLS-1$
        line(text, "Logs keep only log lines, exception lines and stack frames; other lines are counted as removed."); //$NON-NLS-1$
        line(text, "Removed from every text: connection names, hosts, servers, databases, users, URLs, passwords and properties " //$NON-NLS-1$
            + "of this workspace's connections and network profiles, the user and computer names, local folders, and anything " //$NON-NLS-1$
            + "shaped like a URL, e-mail address, credential, host or database setting, SQL statement, quoted text, path, " //$NON-NLS-1$
            + "IP address or domain name. Removed text reads " + DiagnosticFilter.REMOVED + "."); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static void writeSystem(@NotNull StringWriter text, @NotNull DiagnosticFilter filter) {
        line(text, "Product: " + GeneralUtils.getProductName() + " " + GeneralUtils.getProductVersion()); //$NON-NLS-1$ //$NON-NLS-2$
        line(text, "Build time: " + GeneralUtils.getProductBuildTime()); //$NON-NLS-1$
        line(text, "Operating system: " + System.getProperty("os.name") + " " + System.getProperty("os.version") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            + " (" + System.getProperty("os.arch") + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        line(text, "Java: " + System.getProperty("java.runtime.version") + ", " + System.getProperty("java.vendor") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            + ", " + System.getProperty("java.vm.name")); //$NON-NLS-1$ //$NON-NLS-2$
        line(text, "Locale: " + Locale.getDefault() + ", time zone: " + ZoneId.systemDefault() //$NON-NLS-1$ //$NON-NLS-2$
            + ", file encoding: " + System.getProperty("file.encoding")); //$NON-NLS-1$ //$NON-NLS-2$
        Runtime runtime = Runtime.getRuntime();
        line(text, "Processors: " + runtime.availableProcessors()); //$NON-NLS-1$
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        line(text, "Heap: used " + megabytes(heap.getUsed()) + ", committed " + megabytes(heap.getCommitted()) //$NON-NLS-1$ //$NON-NLS-2$
            + ", max " + megabytes(heap.getMax())); //$NON-NLS-1$
        line(text, "Physical memory: total " + megabytes(getOsAttribute("TotalMemorySize")) //$NON-NLS-1$ //$NON-NLS-2$
            + ", free " + megabytes(getOsAttribute("FreeMemorySize"))); //$NON-NLS-1$ //$NON-NLS-2$
        try {
            for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
                Rectangle bounds = device.getDefaultConfiguration().getBounds();
                line(text, "Display: " + bounds.width + "x" + bounds.height + " at " + bounds.x + "," + bounds.y //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    + ", scale " + device.getDefaultConfiguration().getDefaultTransform().getScaleX()); //$NON-NLS-1$
            }
        } catch (HeadlessException e) {
            line(text, "Display: none"); //$NON-NLS-1$
        }
        int projects = 0;
        int connections = 0;
        int connected = 0;
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            projects++;
            for (DBPDataSourceContainer container : getConnections(project)) {
                connections++;
                if (container.isConnected()) {
                    connected++;
                }
            }
        }
        line(text, "Projects: " + projects + ", connections: " + connections + ", connected now: " + connected); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        line(text, "JVM arguments:"); //$NON-NLS-1$
        for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            Matcher property = JVM_PROPERTY.matcher(argument);
            if (property.matches()) {
                // The name always, the value only when it is plain
                line(text, "  " + filter.clean(property.group(1)) + "=" + plainValue(property.group(1), property.group(2), filter)); //$NON-NLS-1$ //$NON-NLS-2$
            } else {
                line(text, "  " + filter.clean(argument)); //$NON-NLS-1$
            }
        }
    }

    private static void writeBundles(@NotNull StringWriter text) {
        Bundle[] bundles = ChromiteSwingActivator.getInstance().getBundle().getBundleContext().getBundles();
        Arrays.sort(bundles, (a, b) -> String.valueOf(a.getSymbolicName()).compareTo(String.valueOf(b.getSymbolicName())));
        for (Bundle bundle : bundles) {
            line(text, bundle.getSymbolicName() + " " + bundle.getVersion() + " " + describeState(bundle.getState())); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    private static void writeDrivers(@NotNull StringWriter text, @NotNull DiagnosticFilter filter) {
        Map<String, Integer> used = new HashMap<>();
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            for (DBPDataSourceContainer container : getConnections(project)) {
                used.merge(container.getDriver().getFullId(), 1, Integer::sum);
            }
        }
        Map<String, DBPDriver> drivers = new TreeMap<>();
        for (DBPDataSourceProviderDescriptor provider : DBWorkbench.getPlatform().getDataSourceProviderRegistry().getDataSourceProviders()) {
            for (DBPDriver driver : provider.getDrivers()) {
                if (driver.isCustom() || used.containsKey(driver.getFullId())) {
                    drivers.put(driver.getFullId(), driver);
                }
            }
        }
        for (DBPDriver driver : drivers.values()) {
            line(text, filter.clean(driver.getFullId()) + (driver.isCustom() ? " (added)" : "")); //$NON-NLS-1$ //$NON-NLS-2$
            line(text, "  name: " + filter.clean(driver.getName())); //$NON-NLS-1$
            line(text, "  class: " + filter.clean(driver.getDriverClassName())); //$NON-NLS-1$
            line(text, "  connections: " + used.getOrDefault(driver.getFullId(), 0)); //$NON-NLS-1$
            for (DBPDriverLibrary library : driver.getDriverLibraries()) {
                String path = library.getPath();
                // A Maven artifact names itself; a local file only by its name (its folder is a local path)
                String shown = path.startsWith("maven:") ? path //$NON-NLS-1$
                    : path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
                boolean network = NetworkPaths.isNetwork(path);
                Path local = network ? null : library.getLocalFile();
                line(text, "  library: " + filter.clean(shown) + " [" + library.getType() + (library.isDisabled() ? ", disabled" : "") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    + (network ? ", network path, not checked" : local != null && Files.exists(local) ? ", present" : ", missing") + "]"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            }
        }
        if (drivers.isEmpty()) {
            line(text, "No connection and no added driver."); //$NON-NLS-1$
        }
    }

    private static void writeSettings(@NotNull StringWriter text, @NotNull DiagnosticFilter filter) {
        Preferences root = Platform.getPreferencesService().getRootNode().node(InstanceScope.SCOPE);
        try {
            String[] nodes = root.childrenNames();
            Arrays.sort(nodes);
            for (String nodeName : nodes) {
                if (!nodeName.startsWith(PREFERENCE_NODE_PREFIX)) {
                    continue;
                }
                IEclipsePreferences node = InstanceScope.INSTANCE.getNode(nodeName);
                String[] keys = node.keys();
                if (keys.length == 0) {
                    continue;
                }
                Arrays.sort(keys);
                line(text, "[" + nodeName + "]"); //$NON-NLS-1$ //$NON-NLS-2$
                for (String key : keys) {
                    line(text, filter.clean(key) + " = " + plainValue(key, node.get(key, ""), filter)); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
        } catch (BackingStoreException e) {
            line(text, "[settings not readable: " + e.getClass().getSimpleName() + "]"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * The value when it is plain and its key does not look private, else {@link DiagnosticFilter#REMOVED}.
     */
    @NotNull
    private static String plainValue(@NotNull String key, @NotNull String value, @NotNull DiagnosticFilter filter) {
        return !PRIVATE_KEY.matcher(key).find() && PLAIN_VALUE.matcher(value).matches() && !filter.isKnownValue(value)
            ? value : DiagnosticFilter.REMOVED;
    }

    /**
     * Every value of this workspace that names a connection, a server or a user, or opens one; and the names of this computer,
     * its user and the local folders. Kept in memory only, to remove them ({@link DiagnosticFilter}).
     */
    @NotNull
    private static Collection<String> collectKnownValues() {
        Set<String> values = new LinkedHashSet<>();
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            values.add(project.getName());
            for (DBPDataSourceContainer container : getConnections(project)) {
                values.add(container.getName());
                values.add(container.getDescription());
                DBPConnectionConfiguration configuration = container.getConnectionConfiguration();
                values.add(configuration.getHostName());
                values.add(configuration.getServerName());
                values.add(configuration.getDatabaseName());
                values.add(configuration.getUserName());
                values.add(configuration.getUserPassword());
                values.add(configuration.getUrl());
                values.addAll(configuration.getProperties().values());
                values.addAll(configuration.getProviderProperties().values());
                values.addAll(configuration.getAuthProperties().values());
                DBPConnectionBootstrap bootstrap = configuration.getBootstrap();
                values.add(bootstrap.getDefaultCatalogName());
                values.add(bootstrap.getDefaultSchemaName());
                if (bootstrap.getInitQueries() != null) {
                    values.addAll(bootstrap.getInitQueries());
                }
                addHandlers(values, configuration.getHandlers());
            }
            DBPDataSourceRegistry registry = getRegistry(project);
            if (registry != null) {
                for (DBWNetworkProfile profile : registry.getNetworkProfiles().getAllProfiles()) {
                    values.add(profile.getProfileName());
                    addHandlers(values, profile.getConfigurations());
                }
            }
        }
        values.add(System.getProperty("user.name")); //$NON-NLS-1$
        values.add(System.getProperty("user.home")); //$NON-NLS-1$
        for (String variable : LOCAL_NAME_VARIABLES) {
            values.add(System.getenv(variable));
        }
        values.add(DBWorkbench.getPlatform().getWorkspace().getAbsolutePath().toString());
        URL install = Platform.getInstallLocation() == null ? null : Platform.getInstallLocation().getURL();
        if (install != null) {
            values.add(install.getPath());
        }
        return values;
    }

    private static void addHandlers(@NotNull Set<String> values, @NotNull List<DBWHandlerConfiguration> handlers) {
        for (DBWHandlerConfiguration handler : handlers) {
            values.add(handler.getUserName());
            values.add(handler.getPassword());
            for (Object value : handler.getProperties().values()) {
                if (value instanceof String string) {
                    values.add(string);
                }
            }
            if (handler.getSecureProperties() != null) {
                values.addAll(handler.getSecureProperties().values());
            }
        }
    }

    @NotNull
    private static List<? extends DBPDataSourceContainer> getConnections(@NotNull DBPProject project) {
        DBPDataSourceRegistry registry = getRegistry(project);
        return registry == null ? List.of() : registry.getDataSources();
    }

    @Nullable
    private static DBPDataSourceRegistry getRegistry(@NotNull DBPProject project) {
        // A closed project is not opened just to collect diagnostics
        return project.isOpen() ? project.getDataSourceRegistry() : null;
    }

    private static long getOsAttribute(@NotNull String name) {
        try {
            MBeanServer server = ManagementFactory.getPlatformMBeanServer();
            Object value = server.getAttribute(new ObjectName(ManagementFactory.OPERATING_SYSTEM_MXBEAN_NAME), name);
            return value instanceof Number number ? number.longValue() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    @NotNull
    private static String megabytes(long bytes) {
        return bytes < 0 ? "unknown" : (bytes / (1024 * 1024)) + " MB"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private static String describeState(int state) {
        return switch (state) {
            case Bundle.ACTIVE -> "ACTIVE"; //$NON-NLS-1$
            case Bundle.RESOLVED -> "RESOLVED"; //$NON-NLS-1$
            case Bundle.STARTING -> "STARTING"; //$NON-NLS-1$
            case Bundle.STOPPING -> "STOPPING"; //$NON-NLS-1$
            case Bundle.INSTALLED -> "INSTALLED"; //$NON-NLS-1$
            default -> String.valueOf(state);
        };
    }

    private static void line(@NotNull StringWriter text, @NotNull String line) {
        text.write(line);
        text.write('\n');
    }
}
