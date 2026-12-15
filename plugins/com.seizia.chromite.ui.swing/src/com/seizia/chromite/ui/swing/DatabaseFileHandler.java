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
import com.seizia.chromite.ext.sqlite.SQLiteUtils;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.connection.DBPDriver;
import com.seizia.chromite.model.file.FileOpenHandler;
import com.seizia.chromite.model.file.FileTypeAction;
import com.seizia.chromite.model.file.FileTypeHandlerDescriptor;
import com.seizia.chromite.model.file.FileTypeHandlerRegistry;
import com.seizia.chromite.model.navigator.fs.DBNPathBase;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.api.CompositeObjectId;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.IOUtils;

import java.awt.*;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Opens a database file (SQLite, DuckDB, MS Access) as a connection: File &gt; Open and files dropped on the main window.
 *
 * 설계:
 * <ul>
 *     <li>어떤 확장자가 어떤 드라이버의 파일인지는 모델의 파일 처리기 확장점({@code com.seizia.chromite.fileTypeHandler},
 *     {@link FileTypeHandlerRegistry})이 안다. SWT는 {@code ext.sqlite.ui}·{@code ext.duckdb.ui}·{@code ext.generic.ui}의
 *     {@code plugin.xml}에서 이 확장점에 처리기를 냈고, 그 번들이 지워져 확장점만 남았다. 같은 확장자 목록과 드라이버를 이 번들의
 *     {@code plugin.xml}에서 다시 낸다(처리기 클래스는 아래의 {@link Sqlite}, {@link DuckDb}, {@link MsAccess}).
 *     그래서 명령줄로 파일을 여는 길(D13)도 같은 등록부로 이 처리기를 찾아 쓸 수 있다. 등록부가 다른 번들에서 인자 없는 공개 생성자로
 *     만들므로 클래스들이 공개다.</li>
 *     <li>연결: 같은 프로젝트에 같은 드라이버로 같은 파일을 가리키는 연결이 있으면 그것을 쓴다(파일 경로는 수동 입력이든 URL이든
 *     연결 설정의 데이터베이스 이름에 들어 있다, {@code ConnectionSettingsPanel.writeAddress}). 없으면 새 연결 대화상자가 Connect에서
 *     하는 것과 같이 만들고 저장한다({@link ConnectionDialog#addFileConnection}: 기본 연결 종류, 파일 이름으로 지은 겹치지 않는 이름,
 *     최상위). SWT는 "File - 전체 경로" 이름의 임시 연결(저장 안 됨)을 "File databases" 폴더에 만들었지만, 대화상자로 만든 연결과
 *     같이 남아야 다음에 다시 열 때 같은 연결을 찾는다.</li>
 *     <li>그 뒤: Object Explorer에 보이고 고른다. 연결되지 않은 연결은 펼쳐 연결한다(Registered Servers의 "Object Explorer"와 같은 길,
 *     드라이버 파일이 없으면 기존 다운로드 질문). SWT는 연결한 뒤 기본 노드의 편집기를 열었는데, 그 대신 트리에서 펼친다.
 *     이미 연결된 연결은 고르기만 한다: 세션을 건드리지 않는다.</li>
 *     <li>확인을 묻지 않는다: 사용자가 그 파일을 열라고 한 것이고, 연결 복제({@link ConnectionCommands#duplicate})처럼 대화상자를
 *     거치지 않고 연결을 만드는 명령이 이미 있다. 파일의 내용은 보지 않는다(SWT와 같음): SQLite가 아닌 {@code .db} 파일도 SQLite
 *     연결이 되고, 연결할 때 드라이버의 오류가 보인다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성: SWT 파일 처리기(SQLite, DuckDB, MS Access)의 이식 (앱 변경 375, P37, docs/chromite/swing-frontend.md "데이터베이스 파일 열기")
 */
public abstract class DatabaseFileHandler implements FileOpenHandler {

    private static final Log log = Log.getLog(DatabaseFileHandler.class);

    /**
     * The driver of this kind of file (SWT {@code AbstractFileDatabaseHandler.getDriverReference}).
     */
    @NotNull
    protected abstract CompositeObjectId getDriverReference();

    /**
     * The handler of a database file by its extension, or null for any other file.
     */
    @Nullable
    static DatabaseFileHandler find(@NotNull Path file) {
        String extension = IOUtils.getFileExtension(file);
        if (CommonUtils.isEmpty(extension)) {
            return null;
        }
        FileTypeHandlerDescriptor descriptor = FileTypeHandlerRegistry.getInstance().findHandler(extension.toLowerCase(Locale.ROOT));
        return descriptor == null ? null : createHandler(descriptor);
    }

    /**
     * File chooser filters of the database files, one per handler in the registry's order: the driver's category or name
     * ("SQLite", "DuckDB", "MS Access") and its extensions.
     */
    @NotNull
    static List<Filter> getFilters() {
        List<Filter> filters = new ArrayList<>();
        for (FileTypeHandlerDescriptor descriptor : FileTypeHandlerRegistry.getInstance().getHandlers()) {
            DatabaseFileHandler handler = createHandler(descriptor);
            DBPDriver driver = handler == null ? null : handler.findDriver();
            if (driver == null) {
                continue;
            }
            List<String> extensions = new ArrayList<>();
            for (FileTypeHandlerDescriptor.Extension extension : descriptor.getExtensions()) {
                extensions.addAll(List.of(extension.getExtensions()));
            }
            String name = CommonUtils.isEmpty(driver.getCategory()) ? driver.getName() : driver.getCategory();
            filters.add(new Filter(name, extensions.toArray(new String[0])));
        }
        return filters;
    }

    @Nullable
    private static DatabaseFileHandler createHandler(@NotNull FileTypeHandlerDescriptor descriptor) {
        if (!descriptor.isDatabaseHandler()) {
            return null;
        }
        try {
            return descriptor.createHandler() instanceof DatabaseFileHandler handler ? handler : null;
        } catch (DBException | RuntimeException e) {
            log.error("Can't create the file handler '" + descriptor.getId() + "'", e);
            return null;
        }
    }

    @Nullable
    private DBPDriver findDriver() {
        return DBWorkbench.getPlatform().getDataSourceProviderRegistry().findDriver(getDriverReference());
    }

    @Override
    public void setSourceNode(@Nullable DBNPathBase sourceNode) {
        // Files are opened from the file chooser or a drop, never from a file node
    }

    @NotNull
    @Override
    public Set<FileTypeAction> supportedActions() {
        return Set.of(FileTypeAction.DATABASE);
    }

    /**
     * Uses or creates the connection of each file (existing, regular files) and shows it in Object Explorer, in order.
     */
    @Override
    public void openFiles(@NotNull List<Path> fileList, @Nullable DBPDataSourceContainer dataSource, @NotNull FileTypeAction action)
        throws DBException {
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        if (project == null) {
            throw new DBException("No active project");
        }
        DBPDriver driver = findDriver();
        if (driver == null) {
            throw new DBException("Driver '" + getDriverReference() + "' not found");
        }
        DBPDataSourceRegistry registry = project.getDataSourceRegistry();
        for (Path path : fileList) {
            Path file = path.toAbsolutePath().normalize();
            DBPDataSourceContainer connection = findConnection(registry, driver, file);
            if (connection == null) {
                connection = ConnectionDialog.addFileConnection(registry, driver, file);
            }
            for (Frame frame : Frame.getFrames()) {
                if (frame instanceof MainFrame mainFrame && mainFrame.isDisplayable()) {
                    // A connection already connected is only selected: its sessions stay as they are
                    mainFrame.showInObjectExplorer(connection, !connection.isConnected());
                    break;
                }
            }
        }
    }

    /**
     * A saved connection of the driver to the file. The file path is the database name of the connection, typed or read
     * from its URL; a name that is not an absolute path (a relative or in-memory database) never matches.
     */
    @Nullable
    private static DBPDataSourceContainer findConnection(@NotNull DBPDataSourceRegistry registry, @NotNull DBPDriver driver, @NotNull Path file) {
        for (DBPDataSourceContainer connection : registry.getDataSources()) {
            if (connection.isTemporary() || connection.isHidden() || connection.getDriver() != driver) {
                continue;
            }
            String databaseName = connection.getConnectionConfiguration().getDatabaseName();
            if (CommonUtils.isEmpty(databaseName)) {
                continue;
            }
            try {
                Path path = Path.of(databaseName.trim());
                // Path equality follows the file system's rules (no case on Windows)
                if (path.isAbsolute() && path.normalize().equals(file)) {
                    return connection;
                }
            } catch (InvalidPathException e) {
                // Not a file path
            }
        }
        return null;
    }

    /**
     * A file chooser filter: the kind of database and its file extensions.
     */
    record Filter(@NotNull String name, @NotNull String[] extensions) {
    }

    /**
     * SQLite files (SWT {@code SQLiteFileDatabaseHandler}).
     */
    public static final class Sqlite extends DatabaseFileHandler {
        @NotNull
        @Override
        protected CompositeObjectId getDriverReference() {
            return SQLiteUtils.DRIVER_REFERENCE;
        }
    }

    /**
     * DuckDB files (SWT {@code DuckDBFileDatabaseHandler}).
     */
    public static final class DuckDb extends DatabaseFileHandler {
        @NotNull
        @Override
        protected CompositeObjectId getDriverReference() {
            return new CompositeObjectId("duckdb", "duckdb_jdbc"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * MS Access files through UCanAccess (SWT {@code MSAccessFileDatabaseHandler}).
     */
    public static final class MsAccess extends DatabaseFileHandler {
        @NotNull
        @Override
        protected CompositeObjectId getDriverReference() {
            return new CompositeObjectId("generic", "msaccess_ucanaccess"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }
}
