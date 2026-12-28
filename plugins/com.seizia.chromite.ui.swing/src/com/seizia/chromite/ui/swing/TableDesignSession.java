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

import com.seizia.chromite.model.impl.jdbc.struct.JDBCTable;
import com.seizia.chromite.ui.swing.design.TableDesignerDriver;
import com.seizia.chromite.ui.swing.internal.ToolsMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourcePermission;
import com.seizia.chromite.model.DBPNamedObject2;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPStatefulObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandContext;
import com.seizia.chromite.model.edit.DBEObjectMaker;
import com.seizia.chromite.model.edit.DBEObjectManager;
import com.seizia.chromite.model.edit.DBEObjectRenamer;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.edit.DBEStructEditor;
import com.seizia.chromite.model.edit.prop.DBECommandDeleteObject;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext;
import com.seizia.chromite.model.impl.sql.edit.SQLObjectEditor;
import com.seizia.chromite.model.impl.sql.edit.struct.SQLForeignKeyManager;
import com.seizia.chromite.model.impl.struct.AbstractTableConstraint;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstrainable;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintInfo;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.DBSObjectReference;
import com.seizia.chromite.model.struct.DBSStructureAssistant;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableColumn;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.DBInterruptedException;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.properties.DataSourcePropertyFilter;
import com.seizia.chromite.runtime.properties.ObjectAttributeDescriptor;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import com.seizia.chromite.runtime.properties.PropertySourceEditable;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.BeanUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 테이블 디자이너의 편집 세션(UI 없음): 한 테이블의 열·키·외래 키·인덱스를 바꾸는 명령을 모아 두었다가 스크립트로 보여 주고 저장한다.
 *
 * 설계: SWT 객체 편집기({@code EntityEditor})가 쓰는 모델 계층의 명령 체계를 그대로 쓴다.
 * <ul>
 *     <li>명령 묶음은 {@link DBECommandContext}다. SWT는 편집기 입력({@code DatabaseEditorInput})이 연결의 기본 실행 문맥
 *     ({@code DBUtils.getDefaultContext(object, false)})으로 {@code SimpleCommandContext(context, false)}를 만든다.
 *     그 클래스는 SWT 명령 서비스를 새로 고치는 것만 더한 것이라, 여기서는 {@link AbstractCommandContext}에
 *     디자이너에서 적은 식의 이름을 아는 것만 더한 {@link DesignerCommandContext}를 쓴다.</li>
 *     <li>속성 편집은 SWT 목록 편집({@code ItemListControl.CellEditingSupport} → {@code NodeListPropertySource})처럼
 *     모델 계층의 {@link PropertySourceEditable#setPropertyValue}로 한다. 이 메서드가 객체 관리자의 속성 처리기로 명령을 만들고
 *     같은 객체·속성의 연속 편집은 한 명령으로 합친다. 그래서 드라이버마다 다른 속성(형식, ID, 기본값 등)을 공통 코드로 편집한다.</li>
 *     <li>새 객체·삭제는 SWT의 {@code NavigatorHandlerObjectCreateBase}·{@code NavigatorHandlerObjectDelete}처럼 객체 관리자
 *     ({@link DBEObjectMaker#createNewObject}, {@link DBEObjectMaker#deleteObject})로 한다. 설정 대화상자({@code DBEObjectConfigurator})는
 *     SWT 플러그인에 있으므로 {@link SQLObjectEditor#OPTION_SKIP_CONFIGURATION}으로 건너뛰고, 대화상자 결과는 이 클래스가 넣는다:
 *     PK·UK·열의 키 표시는 SWT {@code EditAttributePage.createConstrainForColumn}과 같은 공통 API
 *     ({@link AbstractTableConstraint#addAttributeReference}), 인덱스·외래 키·CHECK는 드라이버 구현({@link TableDesignerDriver}).</li>
 *     <li>스크립트 미리 보기와 저장은 {@code EntityEditor.showChanges}·{@code saveCommandContext}와 같다(명령 검사 → 실행 동작 →
 *     {@link SQLUtils#generateScript}, 저장은 {@link DBExecUtils#tryExecuteRecover} 안의 {@link DBECommandContext#saveChanges}).
 *     저장 뒤 탐색기 노드를 새 객체면 {@link DBNEvent#FORCE_REFRESH}, 아니면 {@link DBNEvent#UPDATE_ON_SAVE}로 새로 읽는다.
 *     SWT는 이것을 따로 Job으로 돌리지만, 여기서는 디자이너가 새로 읽힌 객체를 다시 보여 주어야 하므로 저장 작업 안에서 이어서 한다.</li>
 *     <li>목록은 탐색기 노드가 아니라 테이블 객체의 API({@link DBSEntity#getAttributes}, {@link DBSEntity#getConstraints},
 *     {@link DBSEntity#getAssociations}, {@link DBSTable#getIndexes})로 읽는다. 새로 만든 객체도 관리자가 모델 캐시에 넣으므로
 *     저장 전 새 테이블에서도 같은 경로로 보인다.</li>
 * </ul>
 * 모든 메서드는 작업 스레드에서 부른다(모델을 읽거나 DB에 접속할 수 있다).
 *
 * 변경 이력:
 * - 2026-11-06 테이블 디자이너: 최초 작성 (docs/chromite/swing-table-designer.md)
 * - 2026-11-06 canCreateTable: 뷰 폴더(Views, Materialized Views)에서 New Table…이 켜지던 문제 수정. 뷰 클래스도 대부분
 *   DBSTable이라 DBSView를 따로 뺀다.
 * - 2026-11-06 화면 문구를 ToolsMessages로 옮김(OS 언어를 따름)
 * - 2026-11-08 키·인덱스·외래 키 설정이 실패하면(드라이버가 값을 거절) 만든 객체를 거둠({@code discardNew}): 이름 없는 빈 객체가
 *   명령 묶음에 남아 다음 스크립트가 "Empty foreign key name"으로 실패하던 것 (docs/chromite/swing-create-objects.md)
 * - 2026-11-08 저장된 열·키·테이블의 이름은 객체 관리자의 이름 바꾸기({@link DBEObjectRenamer})로 바꿈: 이름 칸이 잠겨 있었고, 속성 변경으로는
 *   SQL Server에서 sp_rename 없이 ALTER COLUMN만 나갔다(오류 4924). 저장이 일부 문장을 적용한 뒤 실패하면 적용한 것과 못 한 것을
 *   {@link PartialSaveException}으로 알리고 테이블을 DB에서 다시 읽음 (docs/chromite/swing-table-designer.md "후속 29 d–f")
 * - 2026-11-12 저장 중 연결이 끊기면 다시 연결만 하고 저장을 다시 실행하지 않음({@code DBExecUtils.tryExecuteReconnectOnly}, 앱 변경 #86):
 *   실행 중이던 문장(SQL Server 테이블 다시 만들기의 INSERT … SELECT 등)이 반영되었는지 알 수 없다 (docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-12-15 키·인덱스·외래 키 추가는 객체 관리자의 {@code canCreateObject}와 드라이버의 새 테이블 조건
 *   ({@link TableDesignerDriver#isNewTableOnly})을 따름, PK 확인란·저장된 키 삭제도 같은 조건: Generic 계열 드라이버(앱 변경 395, P07)에서
 *   SQLite처럼 ALTER TABLE이 없는 DB의 저장된 테이블에 실패하는 문장이나 테이블 다시 만들기를 내지 않게 (docs/chromite/swing-table-designer.md)
 * - 2026-12-16 키 대화상자의 CHECK도 고유 키와 같은 조건(관리자의 {@code canCreateObject}, 새 테이블 조건)으로 내줌: Generic 계열 CHECK
 *   (작업 427, P07)에서 저장된 테이블을 ALTER TABLE로 바꿀 수 없는 DB에 실패할 문장을 내지 않게 (docs/chromite/swing-table-designer.md)
 * - 2026-12-20 저장 전에 테이블이 아직 모델의 객체인지 봄({@link #checkSaveTarget}), 변경이 없을 때 노드의 새 객체를 받음({@link #followObject}):
 *   폴더·스키마를 새로 고쳐 모델이 새 객체를 읽은 뒤 다른 곳에서 이름을 바꾸면, 디자이너의 옛 객체는 옛 이름 그대로라 저장 문장이 그 이름의
 *   다른 테이블을 바꿀 수 있었다 (결함 584, docs/chromite/swing-table-designer.md "다른 곳에서 바꾼 이름")
 * - 2026-12-20 연결을 닫은 뒤에는 편집·추가·삭제를 끄고({@link #isCurrent}), 다시 연결한 뒤 변경이 없으면 새 연결의 테이블 객체로 다시 엶
 *   ({@link #reopen}). 저장 전 검사가 새 테이블도 연결의 데이터 소스를 봄: 전에는 닫힌 연결의 옛 객체를 끊긴 뒤에도 편집할 수 있었고, 다시 연결한
 *   뒤의 저장하지 않은 새 테이블은 닫힌 연결의 실행 문맥으로 저장하려 했다 (결함 592, docs/chromite/swing-table-designer.md "연결을 끊었다 다시 연결하면")
 * - 2026-12-20 PK 확인란이 저장된 기본 키를 지우고 다시 만들 때 옛 키를 관리자의 복사 원본({@code copyFrom})으로 넘김: 새 키가 빈 키로 만들어져
 *   SQL Server의 비클러스터형 기본 키가 클러스터형으로, 내림차순 열이 오름차순으로 바뀌고 파티션된 테이블의 키가 놓인 곳을 잃었다
 *   (결함 609, docs/chromite/swing-table-designer.md "저장된 기본 키의 열 바꾸기")
 * - 2026-12-27 {@link PartialSaveException#isAnswerLost}: 연결이 끊긴 저장의 나머지를 "적용하지 못함"이라고만 하지 않음 (작업 803,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 저장을 취소한 뒤에도 적용한 문장과 하지 않은 문장을 알리고 테이블을 다시 읽음({@link #readSaved}) (작업 837,
 *   docs/chromite/swing-table-designer.md "저장을 취소할 때")
 * - 2026-12-27 저장이 미리 보기와 같은 옵션으로 문장을 만듦({@link #createSaveOptions}): PostgreSQL 새 테이블의 열 설명이 미리 보기에만 있고
 *   실행되지 않았다 (작업 841, docs/chromite/swing-table-designer.md "미리 보기와 저장의 옵션")
 * - 2026-12-27 서버가 멈춘 문장(시간 한도, KILL QUERY)은 적용되었는지 알 수 없다고 하지 않음 (작업 879,
 *   docs/chromite/transactions.md "답이 오지 않은 커밋")
 * - 2026-12-27 {@link #isStoppedStatementUnknown}: 롤백한 저장의 문장은 적용되었는지 알 수 없다고 하지 않음
 *   (작업 894, docs/chromite/transactions.md "드라이버가 만든 취소")
 * - 2026-12-28 저장 전 검사가 테이블의 스키마·데이터베이스가 새로 읽혔는지도 보고, 서버의 지금 테이블이 그 테이블인지 물음({@link #checkSaveTarget}).
 *   옛 부모에게 물어서, 이름이 바뀐 테이블의 옛 이름을 가진 다른 테이블을 바꿀 수 있었다 (작업 1087, docs/chromite/swing-table-designer.md
 *   "저장할 테이블을 서버에 묻기")
 * - 2026-12-28 테이블의 새 이름은 저장까지 이 세션에만 있음({@link #getName}). 저장하지 않은 이름을 모델에 넣으면 DDL 탭, 결과 표, 내보내기, Agent가
 *   그 이름을 가진 다른 테이블을 읽었다. 이름 바꾸기는 저장의 마지막 문장이고, 첫 문장 전에 그 이름이 비었는지 봄({@link #checkNewName})
 *   (작업 1101, docs/chromite/swing-table-designer.md "테이블의 새 이름은 저장까지 디자이너에만")
 * - 2026-12-28 열·키·인덱스의 새 이름도 저장까지 이 세션에만 있음. 두 열의 이름을 맞바꾼 채 저장하지 않으면 열려 있던 결과 표가 다른 열이나 다른 행에
 *   썼다. 저장이 중간에 멈추면 남은 새 이름을 서버의 지금 이름에서 이어 감({@link KeptName}) (작업 1127·1080, 같은 문서
 *   "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 */
final class TableDesignSession {

    private static final Log log = Log.getLog(TableDesignSession.class);

    /**
     * Property of {@code DBSTypedObjectExt2#setRequired} ("Not Null"), set when a column joins the primary key.
     */
    private static final String PROP_REQUIRED = "required"; //$NON-NLS-1$
    /**
     * Names to read when looking for the table's new name, which is a pattern for the search.
     */
    private static final int MAX_NAMES = 1000;

    /**
     * Grids of the designer, in tab order.
     */
    enum Section {
        COLUMNS(ToolsMessages.designer_section_columns, DBSEntityAttribute.class),
        KEYS(ToolsMessages.designer_section_keys, DBSEntityConstraint.class),
        FOREIGN_KEYS(ToolsMessages.designer_section_foreign_keys, DBSTableForeignKey.class),
        INDEXES(ToolsMessages.designer_section_indexes, DBSTableIndex.class);

        final String title;
        final Class<?> type;

        Section(@NotNull String title, @NotNull Class<?> type) {
            this.title = title;
            this.type = type;
        }
    }

    /**
     * A key the user chose in the key dialog.
     *
     * @param columns    key columns (PK, UK)
     * @param expression CHECK expression
     */
    record KeySpec(@NotNull String name, @NotNull DBSEntityConstraintType type, @NotNull List<DBSEntityAttribute> columns,
                   @Nullable String expression) {
    }

    /**
     * The connection's context and the commands on it; replaced, with the property source, filter and driver part below,
     * when the table is opened again on the connection opened again ({@link #reopen}).
     */
    private DBCExecutionContext executionContext;
    private DesignerCommandContext commandContext;
    /**
     * One editable property source for all rows, like the SWT list ({@code NodeListPropertySource}): it merges consecutive
     * edits of the same property into one command.
     */
    private PropertySourceEditable propertySource;
    private DataSourcePropertyFilter propertyFilter;
    @Nullable
    private TableDesignerDriver driver;
    private final Class<? extends DBSObject>[] childTypes;
    private DBSEntity table;
    /**
     * The table was created by this session and has not been saved yet.
     */
    private boolean newTable;
    /**
     * The new names that a save applied in part did not reach: pending again when the table is read ({@link #readSaved}).
     */
    private List<KeptName> keptNames = List.of();

    /**
     * @param section null for the table itself
     * @param name    the name on the server, which may be a temporary one
     */
    private record KeptName(@Nullable Section section, @NotNull String name, @NotNull String newName) {
        @Override
        public String toString() {
            return name + " \u2192 " + newName; //$NON-NLS-1$
        }
    }

    private TableDesignSession(@NotNull DBCExecutionContext executionContext, @NotNull DBSEntity table, boolean newTable,
                               @NotNull DesignerCommandContext commandContext) throws DBException {
        this.newTable = newTable;
        bind(executionContext, table, commandContext);
        DBEStructEditor<?> tableManager = DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(table.getClass(), DBEStructEditor.class);
        if (tableManager == null) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_edit_not_supported, getDriverName(table)));
        }
        this.childTypes = tableManager.getChildTypes();
    }

    private void bind(@NotNull DBCExecutionContext executionContext, @NotNull DBSEntity table, @NotNull DesignerCommandContext commandContext) {
        this.executionContext = executionContext;
        this.commandContext = commandContext;
        this.keptNames = List.of();
        this.table = table;
        this.propertySource = new PropertySourceEditable(commandContext, table, table);
        this.propertyFilter = new DataSourcePropertyFilter(table.getDataSource());
        this.driver = GeneralUtils.adapt(table, TableDesignerDriver.class);
    }

    /**
     * Opens an existing table.
     */
    @NotNull
    static TableDesignSession open(@NotNull DBSEntity table) throws DBException {
        DBCExecutionContext executionContext = getExecutionContext(table);
        return new TableDesignSession(executionContext, table, false, new DesignerCommandContext(executionContext));
    }

    /**
     * Creates a new (unsaved) table in a "Tables" folder, as the SWT "Create New" command: the folder's children are
     * read first so that the navigator gets a node for the new table.
     */
    @NotNull
    static TableDesignSession createTable(@NotNull DBRProgressMonitor monitor, @NotNull DBNDatabaseFolder folder) throws DBException {
        Class<? extends DBSObject> tableClass = folder.getChildrenClass();
        if (!(folder.getValueObject() instanceof DBSObject container) || tableClass == null) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_table_type, folder.getNodeDisplayName()));
        }
        DBEObjectMaker<DBSObject, Object> tableMaker = getObjectMaker(tableClass);
        if (tableMaker == null || !tableMaker.canCreateObject(container)) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_create_not_supported, getDriverName(container)));
        }
        if (folder.hasChildren(false)) {
            folder.getChildren(monitor);
        }
        DBCExecutionContext executionContext = getExecutionContext(container);
        DesignerCommandContext commandContext = new DesignerCommandContext(executionContext);
        Map<String, Object> options = new HashMap<>();
        options.put(DBEObjectManager.OPTION_CONTAINER, folder);
        options.put(DBEObjectManager.OPTION_OBJECT_TYPE, tableClass);
        DBSObject newObject = tableMaker.createNewObject(monitor, commandContext, container, null, options);
        if (!(newObject instanceof DBSEntity newTable)) {
            throw new DBException("Table was not created");
        }
        return new TableDesignSession(executionContext, newTable, true, commandContext);
    }

    /**
     * True if the designer can open the object: a table (not a view) whose driver has a table manager.
     */
    static boolean canDesign(@Nullable DBSObject object) {
        return object instanceof DBSTable table && !table.isView()
            && DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(table.getClass(), DBEStructEditor.class) != null;
    }

    /**
     * True if "New Table" applies to the folder: its children are tables (not views) that the driver can create.
     */
    static boolean canCreateTable(@Nullable DBNDatabaseFolder folder) {
        if (folder == null || !(folder.getValueObject() instanceof DBSObject container)) {
            return false;
        }
        Class<? extends DBSObject> childClass = folder.getChildrenClass();
        // Views (and materialized views) are DBSTable too in most drivers (e.g. SQLServerView, PostgreViewBase)
        if (childClass == null || !DBSTable.class.isAssignableFrom(childClass) || DBSView.class.isAssignableFrom(childClass)
            || DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(childClass, DBEStructEditor.class) == null) {
            return false;
        }
        DBEObjectMaker<DBSObject, Object> maker = getObjectMaker(childClass);
        return maker != null && maker.canCreateObject(container);
    }

    @NotNull
    private static DBCExecutionContext getExecutionContext(@NotNull DBSObject object) throws DBException {
        DBCExecutionContext executionContext = DBUtils.getDefaultContext(object, false);
        if (executionContext == null) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_not_connected, object.getName()));
        }
        return executionContext;
    }

    @NotNull
    private static String getDriverName(@NotNull DBSObject object) {
        DBPDataSourceContainer container = object.getDataSource() == null ? null : object.getDataSource().getContainer();
        return container == null ? ToolsMessages.designer_this_connection : container.getDriver().getName();
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static DBEObjectMaker<DBSObject, Object> getObjectMaker(@NotNull Class<?> objectClass) {
        return DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(objectClass, DBEObjectMaker.class);
    }

    //////////////////////////////////////////////////////////
    // State

    @NotNull
    DBSEntity getTable() {
        return table;
    }

    /**
     * The name of the table or of one of its columns, keys or indexes as the designer shows it: the new one while its rename is
     * pending. The object itself keeps the name it has on the server until the save has renamed it, because the rest of the
     * application (open result grids too) names it on the server by that.
     */
    @NotNull
    String getName(@NotNull DBSObject object) {
        String newName = getPendingNames().get(object);
        return newName == null ? CommonUtils.notEmpty(object.getName()) : newName;
    }

    /**
     * The new names that are not saved yet, by object (identity).
     */
    @NotNull
    Map<DBPObject, String> getPendingNames() {
        return commandContext.getPendingNames();
    }

    /**
     * Takes the object the model now has for the table: a refresh of its folder or schema read a new one, which its node
     * now holds. Only without pending changes, which are bound to the old objects.
     */
    void followObject(@NotNull DBSEntity object) {
        if (!isDirty()) {
            table = object;
        }
    }

    /**
     * Takes the table's object of its connection opened again (closed, then opened: the model read new objects) with a new
     * context and command context, as {@link #open} makes them. Only without pending changes, which belong to the objects
     * of the closed connection.
     */
    void reopen(@NotNull DBSEntity object) throws DBException {
        if (isDirty()) {
            return;
        }
        DBCExecutionContext context = getExecutionContext(object);
        bind(context, object, new DesignerCommandContext(context));
    }

    /**
     * Whether the table's objects belong to the connection as it is now: false once the connection was closed (and still
     * after it was opened again, which reads new objects) until {@link #reopen}. Nothing is edited, scripted or saved on
     * objects of a closed connection: their context is closed, and a lazy read on it would open the connection again.
     */
    boolean isCurrent() {
        DBPDataSource dataSource = table.getDataSource();
        return dataSource != null && dataSource.getContainer().getDataSource() == dataSource;
    }

    /**
     * Refuses a save when the table is no longer the object the model has: its connection was closed after the changes were
     * made (also a new table, whose changes would run on the closed connection's context), or for a saved table a refresh
     * of its folder, schema, database or connection read new objects while changes were pending, or the table was dropped.
     * That old object keeps the name it was read with, which another object may have now (the table was renamed, another one
     * created), and the statements name the table by it. Nobody may have refreshed anything since, so the server is asked
     * too. A rename of the table itself in Object Explorer renames this object. Last, the table's new name must be free.
     */
    void checkSaveTarget(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!isCurrent()) {
            throw new DBException(NLS.bind(ToolsMessages.designer_changes_connection_closed, table.getName(),
                table.getDataSource().getContainer().getName()));
        }
        if (newTable) {
            return;
        }
        if (!(table.getParentObject() instanceof DBSObjectContainer container) || container.getChild(monitor, table.getName()) != table) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_table_replaced, table.getName()));
        }
        // A replaced schema still gives its own old table: each container has to be the one its own container has
        for (DBSObject object = table.getParentObject(); object != null; object = object.getParentObject()) {
            if (object.getParentObject() instanceof DBSObjectContainer parent) {
                DBSObject current = parent.getChild(monitor, object.getName());
                if (current != null && current != object) {
                    throw new DBException(NLS.bind(ToolsMessages.designer_error_table_replaced, table.getName()));
                }
            }
        }
        if (table instanceof JDBCTable<?, ?> jdbcTable && !isSameOnServer(monitor, jdbcTable)) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_table_not_same, table.getName()));
        }
        checkNewChildNames(monitor);
        checkNewName(monitor);
    }

    /**
     * Refuses the save when two columns, keys or indexes of the table would get the same name: the renames are the last
     * statements, and the server would refuse them after the others were applied.
     */
    private void checkNewChildNames(@NotNull DBRProgressMonitor monitor) throws DBException {
        Map<DBPObject, String> pendingNames = getPendingNames();
        if (pendingNames.isEmpty()) {
            return;
        }
        boolean ignoreCase = table.getDataSource().getSQLDialect().useCaseInsensitiveNameLookup();
        for (Section section : Section.values()) {
            Map<String, DBSObject> objects = new HashMap<>();
            for (DBSObject object : readObjects(monitor, section)) {
                String name = getName(object);
                DBSObject other = objects.put(ignoreCase ? name.toLowerCase(Locale.ENGLISH) : name, object);
                if (other != null && (pendingNames.containsKey(object) || pendingNames.containsKey(other))) {
                    throw new DBException(NLS.bind(ToolsMessages.designer_error_name_taken, name, table.getName()));
                }
            }
        }
    }

    /**
     * Refuses the save when another object of the schema already has the table's new name: the rename is the last statement,
     * and the server would refuse it after the others were applied. When the server gives no answer the save goes on.
     */
    private void checkNewName(@NotNull DBRProgressMonitor monitor) throws DBException {
        String newName = getPendingNames().get(table);
        DBSObject container = table.getParentObject();
        if (newName == null || container == null) {
            return;
        }
        for (DBPObject object : commandContext.getEditedObjects()) {
            if ((object instanceof DBSTableIndex || object instanceof DBSEntityConstraint)
                && newName.equalsIgnoreCase(((DBSObject) object).getName())) {
                // The same save may free this name
                return;
            }
        }
        if (isNameTaken(monitor, container, newName)) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_name_taken, newName, container.getName()));
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private boolean isNameTaken(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject container, @NotNull String newName) {
        if (driver == null) {
            return false;
        }
        try {
            DBSStructureAssistant assistant = DBUtils.getAdapter(DBSStructureAssistant.class, table.getDataSource());
            if (assistant != null) {
                DBSStructureAssistant.ObjectsSearchParams params = new DBSStructureAssistant.ObjectsSearchParams(
                    driver.getTableNamespaceTypes(), newName);
                params.setParentObject(container);
                params.setCaseSensitive(!table.getDataSource().getSQLDialect().useCaseInsensitiveNameLookup());
                params.setMaxResults(MAX_NAMES);
                // The name is a pattern there: other names may come too
                for (DBSObjectReference reference : (List<DBSObjectReference>) assistant.findObjectsByMask(monitor, executionContext, params)) {
                    if ((reference.getContainer() == null || reference.getContainer().getName().equals(container.getName()))
                        && driver.isTableNameTaken(table, reference.getName(), newName)) {
                        return true;
                    }
                }
            }
            for (DBSObject object : driver.readTableNamespace(monitor, table, newName)) {
                if (driver.isTableNameTaken(table, object.getName(), newName)) {
                    return true;
                }
            }
        } catch (DBException e) {
            log.debug("Can't find out whether the name " + newName + " is free", e);
        }
        return false;
    }

    private boolean isSameOnServer(@NotNull DBRProgressMonitor monitor, @NotNull JDBCTable<?, ?> jdbcTable) throws DBException {
        List<String> columnNames = new ArrayList<>();
        for (DBSEntityAttribute column : CommonUtils.safeCollection(table.getAttributes(monitor))) {
            if (column.isPersisted()) {
                columnNames.add(column.getName());
            }
        }
        boolean[] same = new boolean[1];
        // Only reads: after a lost connection it asks again
        DBExecUtils.tryExecuteRecover(monitor, jdbcTable.getDataSource(), param -> {
            try {
                same[0] = jdbcTable.isSameOnServer(monitor, table.getName(), columnNames);
            } catch (DBException e) {
                throw new InvocationTargetException(e);
            }
        });
        return same[0];
    }

    boolean isNewTable() {
        return newTable;
    }

    boolean isDirty() {
        return commandContext.isDirty();
    }

    boolean isReadOnly() {
        return DBUtils.isReadOnly(table);
    }

    /**
     * Whether the table can be changed now: not read-only, and its objects are the connection's ({@link #isCurrent}).
     */
    private boolean canEdit() {
        return !isReadOnly() && isCurrent();
    }

    /**
     * Objects with pending changes (marked in the grids).
     */
    @NotNull
    Set<DBPObject> getEditedObjects() {
        return new LinkedHashSet<>(commandContext.getEditedObjects());
    }

    //////////////////////////////////////////////////////////
    // Lists and properties

    /**
     * The objects of a grid, as the model has them now: the table's lists, plus the new objects of pending create
     * commands and without the objects of pending delete commands. The command context is consulted because some
     * managers keep new objects in another cache than the one the table reads (PostgreSQL foreign keys go to the
     * table's foreign key cache, {@code PostgreTable.getForeignKeys} reads the schema's constraint cache); the SWT editor
     * sees them through the navigator nodes that the add/remove events create.
     */
    @NotNull
    List<DBSObject> readObjects(@NotNull DBRProgressMonitor monitor, @NotNull Section section) throws DBException {
        Collection<? extends DBSObject> objects = switch (section) {
            case COLUMNS -> table.getAttributes(monitor);
            case KEYS -> {
                List<DBSEntityConstraint> keys = new ArrayList<>(CommonUtils.safeCollection(table.getConstraints(monitor)));
                if (driver != null) {
                    keys.addAll(driver.getExtraConstraints(monitor, table));
                }
                yield keys;
            }
            case FOREIGN_KEYS -> table.getAssociations(monitor);
            case INDEXES -> table instanceof DBSTable dbsTable ? dbsTable.getIndexes(monitor) : null;
        };
        Set<DBPObject> deleted = new HashSet<>();
        List<DBSObject> created = new ArrayList<>();
        for (DBECommand<?> command : commandContext.getFinalCommands()) {
            if (command instanceof DBECommandDeleteObject<?>) {
                deleted.add(command.getObject());
            } else if (command.getObject() instanceof DBSObject object && !object.isPersisted() && object.getParentObject() == table) {
                created.add(object);
            }
        }
        List<DBSObject> candidates = new ArrayList<>(CommonUtils.safeCollection(objects));
        for (DBSObject object : created) {
            if (!candidates.contains(object)) {
                candidates.add(object);
            }
        }
        List<DBSObject> result = new ArrayList<>();
        for (DBSObject object : candidates) {
            if (DBUtils.isHiddenObject(object) || !section.type.isInstance(object) || deleted.contains(object)) {
                continue;
            }
            if (section == Section.KEYS && (object instanceof DBSTableForeignKey || object instanceof DBSTableIndex)) {
                // Indexes and foreign keys are constraints too; they have their own grids
                continue;
            }
            result.add(object);
        }
        return result;
    }

    /**
     * Grid columns: the viewable properties of the objects' classes, as the SWT object lists show them
     * ({@code ObjectListControl}): non-hidden, visible for at least one object, ordered by the property order.
     */
    @NotNull
    List<ObjectPropertyDescriptor> getGridProperties(@NotNull Section section, @NotNull List<DBSObject> objects) {
        List<Class<?>> classes = new ArrayList<>();
        Class<?> childType = getChildType(section);
        if (childType != null) {
            classes.add(childType);
        }
        for (DBSObject object : objects) {
            if (!classes.contains(object.getClass())) {
                classes.add(object.getClass());
            }
        }
        // Keep the most specific classes only (a subclass has the properties of its superclasses)
        classes.removeIf(c -> classes.stream().anyMatch(other -> other != c && c.isAssignableFrom(other)));
        List<ObjectPropertyDescriptor> properties = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (ObjectPropertyDescriptor property : ObjectAttributeDescriptor.extractAnnotations(propertySource, classes, propertyFilter)) {
            if (!property.isViewable() || property.isHidden() || !ids.add(property.getId())) {
                continue;
            }
            if (!objects.isEmpty() && objects.stream().noneMatch(o -> property.getDeclaringClass().isInstance(o) && property.isPropertyVisible(o, o))) {
                continue;
            }
            properties.add(property);
        }
        return properties;
    }

    /**
     * All properties of one object for the property sheet below a grid (including the non-viewable ones).
     */
    @NotNull
    List<ObjectPropertyDescriptor> getObjectProperties(@NotNull DBSObject object) {
        List<ObjectPropertyDescriptor> properties = new ArrayList<>();
        for (ObjectPropertyDescriptor property : ObjectAttributeDescriptor.extractAnnotations(propertySource, List.of(object.getClass()), propertyFilter)) {
            if (!property.isHidden() && property.isPropertyVisible(object, object)) {
                properties.add(property);
            }
        }
        return properties;
    }

    /**
     * The value of a property (lazy values are read with the monitor), formatted as the property renders it.
     */
    @Nullable
    Object readValue(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object, @NotNull ObjectPropertyDescriptor property) {
        if (!property.getDeclaringClass().isInstance(object)) {
            return null;
        }
        if (property.isNameProperty() && getPendingNames().containsKey(object)) {
            return getName(object);
        }
        return propertySource.getPropertyValue(monitor, object, property, true);
    }

    /**
     * Whether a property cell can be edited: the object manager allows it and the property is editable for new
     * objects or updatable for saved ones ({@link ObjectPropertyDescriptor#isEditable}).
     */
    boolean isEditable(@NotNull DBSObject object, @NotNull ObjectPropertyDescriptor property) {
        return canEdit() && property.getDeclaringClass().isInstance(object)
            && (property.isEditable(object) || getRenamer(object, property) != null);
    }

    /**
     * Changes a property: a command in the command context (SWT {@code ItemListControl.CellEditingSupport.setValue}).
     * Texts are trimmed like the SWT editors do ({@code UIUtils.normalizePropertyValue}). The name of a saved object
     * is renamed by its object manager, as the explorer's Rename does.
     */
    @SuppressWarnings("unchecked")
    void setValue(@NotNull DBRProgressMonitor monitor, @NotNull DBSObject object, @NotNull ObjectPropertyDescriptor property, @Nullable Object value)
        throws DBException {
        Object normalized = value instanceof String text ? text.trim() : value;
        DBEObjectRenamer<DBSObject> renamer = getRenamer(object, property);
        if (renamer != null) {
            // The same case rule as a new object's name (the property's transformer)
            Object newName = property.getValueTransformer() == null ? normalized : property.getValueTransformer().transform(object, normalized);
            if (newName instanceof String name && !name.isEmpty() && !name.equals(getName(object))) {
                rename(renamer, object, name);
            }
            return;
        }
        propertySource.setPropertyValue(monitor, object, property, normalized);
    }

    private void rename(@NotNull DBEObjectRenamer<DBSObject> renamer, @NotNull DBSObject object, @NotNull String newName) throws DBException {
        Map<String, Object> options = new HashMap<>();
        options.put(DBEObjectRenamer.OPTION_RENAME_LAST, true);
        renamer.renameObject(commandContext, object, options, newName);
    }

    /**
     * The renamer of a saved object's name ({@link DBEObjectRenamer}): the name of a saved column, key or table is not
     * an updatable property, and a property change would only be an ALTER of the old name (SQL Server error 4924).
     */
    @Nullable
    @SuppressWarnings("unchecked")
    private static DBEObjectRenamer<DBSObject> getRenamer(@NotNull DBSObject object, @NotNull ObjectPropertyDescriptor property) {
        if (!property.isNameProperty() || !object.isPersisted()) {
            return null;
        }
        DBEObjectRenamer<DBSObject> renamer = DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(object.getClass(), DBEObjectRenamer.class);
        return renamer != null && renamer.canRenameObject(object) ? renamer : null;
    }

    //////////////////////////////////////////////////////////
    // Create and delete

    @Nullable
    @SuppressWarnings("unchecked")
    private Class<? extends DBSObject> getChildType(@NotNull Section section) {
        return section == Section.KEYS ? null : (Class<? extends DBSObject>) BeanUtils.findAssignableType(childTypes, (Class<Object>) section.type);
    }

    /**
     * Whether a grid can add objects: the table manager has a child type for it with an object manager.
     * Keys, indexes and foreign keys also need the object manager to allow it on this table ({@code canCreateObject},
     * as the SWT create commands check) and not to be a change the database makes only with a new table
     * ({@link #isNewTableOnly}). Indexes and foreign keys also need the driver part ({@link TableDesignerDriver}).
     */
    boolean canCreate(@NotNull Section section) {
        if (!canEdit()) {
            return false;
        }
        return switch (section) {
            case COLUMNS -> getChildType(section) != null && getObjectMaker(getChildType(section)) != null;
            case KEYS -> !getKeyTypes().isEmpty();
            case FOREIGN_KEYS, INDEXES -> driver != null && canCreateChild(getChildType(section));
        };
    }

    /**
     * Whether adding to the grid is refused only because the table is saved and the database makes that change only
     * together with a new table (the disabled add action says so).
     */
    boolean isNewTableOnly(@NotNull Section section) {
        Class<?> childType = section == Section.KEYS
            ? getUniqueKeyInfos().stream().map(DBSEntityConstraintInfo::getImplClass).findFirst().orElse(null)
            : getChildType(section);
        return childType != null && isNewTableOnly(childType);
    }

    private boolean isNewTableOnly(@NotNull Class<?> childType) {
        return driver != null && table.isPersisted() && driver.isNewTableOnly(table, childType);
    }

    private boolean canCreateChild(@Nullable Class<?> childType) {
        if (childType == null || isNewTableOnly(childType)) {
            return false;
        }
        DBEObjectMaker<DBSObject, Object> maker = getObjectMaker(childType);
        return maker != null && maker.canCreateObject(table);
    }

    boolean canDelete(@NotNull DBSObject object) {
        DBEObjectMaker<DBSObject, Object> maker = getObjectMaker(object.getClass());
        return canEdit() && maker != null && maker.canDeleteObject(object)
            && !(object.isPersisted() && isNewTableOnly(object.getClass()));
    }

    /**
     * Adds a column with the manager's defaults (name, type), like a new row in the SSMS designer.
     */
    @NotNull
    DBSObject createColumn(@NotNull DBRProgressMonitor monitor) throws DBException {
        DBSObject column = createChild(monitor, getRequiredChildType(Section.COLUMNS));
        // The manager doesn't know the new names that are not saved yet
        if (getPendingNames().values().stream().anyMatch(name -> name.equalsIgnoreCase(column.getName()))
            && column instanceof DBPNamedObject2 named) {
            named.setName(makeUniqueName(monitor, Section.COLUMNS, column.getName()));
            recache(column);
        }
        return column;
    }

    void delete(@NotNull DBSObject object) throws DBException {
        DBEObjectMaker<DBSObject, Object> maker = getObjectMaker(object.getClass());
        if (maker == null) {
            throw new DBException("Can't delete " + object.getName() + ": no object manager");
        }
        maker.deleteObject(commandContext, object, new HashMap<>());
    }

    @NotNull
    private Class<? extends DBSObject> getRequiredChildType(@NotNull Section section) throws DBException {
        Class<? extends DBSObject> childType = getChildType(section);
        if (childType == null) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_section_not_supported, section.title, getDriverName(table)));
        }
        return childType;
    }

    @NotNull
    private DBSObject createChild(@NotNull DBRProgressMonitor monitor, @NotNull Class<?> childClass) throws DBException {
        return createChild(monitor, childClass, null);
    }

    /**
     * @param copyFrom the object the new one replaces, given to the manager as its copy source; null for a new object
     */
    @NotNull
    private DBSObject createChild(@NotNull DBRProgressMonitor monitor, @NotNull Class<?> childClass, @Nullable DBSObject copyFrom)
        throws DBException {
        DBEObjectMaker<DBSObject, Object> maker = getObjectMaker(childClass);
        if (maker == null) {
            throw new DBException("Object manager not found for type '" + childClass.getName() + "'");
        }
        Map<String, Object> options = new HashMap<>();
        // The SWT configuration dialogs are not available; the designer fills the object itself
        options.put(SQLObjectEditor.OPTION_SKIP_CONFIGURATION, true);
        options.put(DBEObjectManager.OPTION_OBJECT_TYPE, childClass);
        DBSObject newObject = maker.createNewObject(monitor, commandContext, table, copyFrom, options);
        if (newObject == null) {
            throw new DBException("Object of type '" + childClass.getSimpleName() + "' was not created");
        }
        return newObject;
    }

    /**
     * Key types offered by the key dialog: the unique keys the table supports with the generic column API
     * ({@code EditAttributePage.createKeysGroup}) and whose manager can create them on this table, and CHECK if the
     * driver part supports it and its manager can create it on this table (the same condition as the unique keys).
     */
    @NotNull
    List<DBSEntityConstraintType> getKeyTypes() {
        List<DBSEntityConstraintType> types = new ArrayList<>();
        if (!canEdit()) {
            return types;
        }
        for (DBSEntityConstraintInfo info : getUniqueKeyInfos()) {
            if (canCreateChild(info.getImplClass()) && !types.contains(info.getType())) {
                types.add(info.getType());
            }
        }
        if (driver != null && canCreateChild(driver.getCheckConstraintClass(table))) {
            types.add(DBSEntityConstraintType.CHECK);
        }
        return types;
    }

    @NotNull
    private List<DBSEntityConstraintInfo> getUniqueKeyInfos() {
        List<DBSEntityConstraintInfo> infos = new ArrayList<>();
        if (table instanceof DBSEntityConstrainable constrainable) {
            for (DBSEntityConstraintInfo info : constrainable.getSupportedConstraints()) {
                if (info.getType().isUnique() && AbstractTableConstraint.class.isAssignableFrom(info.getImplClass())
                    && getObjectMaker(info.getImplClass()) != null) {
                    infos.add(info);
                }
            }
        }
        return infos;
    }

    /**
     * Default name of a new key ({@code ConstraintNameGenerator}: table name with a type suffix), unique in the table.
     */
    @NotNull
    String suggestKeyName(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityConstraintType type) throws DBException {
        String suffix = type == DBSEntityConstraintType.PRIMARY_KEY ? "_pk" //$NON-NLS-1$
            : type == DBSEntityConstraintType.CHECK ? "_check" : "_unique"; //$NON-NLS-1$ //$NON-NLS-2$
        return makeUniqueName(monitor, Section.KEYS, getName(table) + suffix);
    }

    @NotNull
    String suggestIndexName(@NotNull DBRProgressMonitor monitor, @Nullable DBSEntityAttribute firstColumn) throws DBException {
        // As the SWT index configurators: table, first column, "_idx"
        return makeUniqueName(monitor, Section.INDEXES,
            getName(table) + (firstColumn == null ? "" : "_" + getName(firstColumn)) + "_idx"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    private String makeUniqueName(@NotNull DBRProgressMonitor monitor, @NotNull Section section, @NotNull String baseName) throws DBException {
        String base = DBObjectNameCaseTransformer.transformName(table.getDataSource(), baseName);
        Set<String> names = new HashSet<>();
        for (DBSObject object : readObjects(monitor, section)) {
            names.add(getName(object).toLowerCase(Locale.ENGLISH));
            names.add(object.getName().toLowerCase(Locale.ENGLISH));
        }
        String name = base;
        for (int i = 1; names.contains(name.toLowerCase(Locale.ENGLISH)); i++) {
            name = base + "_" + i; //$NON-NLS-1$
        }
        return name;
    }

    /**
     * Adds a PK, UK or CHECK constraint.
     */
    @NotNull
    DBSEntityConstraint createKey(@NotNull DBRProgressMonitor monitor, @NotNull KeySpec spec) throws DBException {
        return createKey(monitor, spec, null);
    }

    /**
     * Adds a PK, UK or CHECK constraint.
     *
     * @param replaced the saved key the new one replaces (dropped in the same change), given to the key manager as the copy
     *                 source so that the new key keeps what the manager keeps of it (SQL Server: the clustering, data space
     *                 and column directions of the key's index); null for a new key
     */
    @NotNull
    private DBSEntityConstraint createKey(@NotNull DBRProgressMonitor monitor, @NotNull KeySpec spec,
                                          @Nullable DBSEntityConstraint replaced) throws DBException {
        Class<?> keyClass;
        if (!getKeyTypes().contains(spec.type())) {
            keyClass = null;
        } else if (spec.type() == DBSEntityConstraintType.CHECK) {
            keyClass = driver == null ? null : driver.getCheckConstraintClass(table);
        } else {
            keyClass = getUniqueKeyInfos().stream().filter(i -> i.getType() == spec.type()).map(DBSEntityConstraintInfo::getImplClass)
                .findFirst().orElse(null);
        }
        if (keyClass == null) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_key_not_supported, spec.type().getLocalizedName(), getDriverName(table)));
        }
        DBSObject newObject = createChild(monitor, keyClass, replaced);
        if (!(newObject instanceof DBSEntityConstraint constraint)) {
            throw new DBException("Unexpected key object " + newObject.getClass().getName());
        }
        if (constraint instanceof DBPNamedObject2 named && !CommonUtils.isEmpty(spec.name())) {
            named.setName(DBObjectNameCaseTransformer.transformName(table.getDataSource(), spec.name()));
        }
        try {
            if (spec.type() == DBSEntityConstraintType.CHECK) {
                if (driver == null || CommonUtils.isEmpty(spec.expression())) {
                    throw new DBException(ToolsMessages.designer_error_check_empty);
                }
                driver.setCheckExpression(constraint, spec.expression());
                commandContext.setCheckExpression(constraint, spec.expression());
            } else if (constraint instanceof AbstractTableConstraint<?, ?> tableConstraint) {
                // EditAttributePage.createConstrainForColumn
                tableConstraint.setConstraintType(spec.type());
                for (DBSEntityAttribute column : spec.columns()) {
                    tableConstraint.addAttributeReference((DBSTableColumn) column);
                }
            }
        } catch (DBException | RuntimeException e) {
            discardNew(constraint);
            throw e;
        }
        recache(constraint);
        return constraint;
    }

    /**
     * Adds an index (configured by the driver part, as the SWT index configurators do after their dialog).
     */
    @NotNull
    DBSTableIndex createIndex(@NotNull DBRProgressMonitor monitor, @NotNull String name, boolean unique,
                              @NotNull List<TableDesignerDriver.IndexColumn> columns) throws DBException {
        if (!canCreate(Section.INDEXES)) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_index_not_supported, getDriverName(table)));
        }
        DBSObject newObject = createChild(monitor, getRequiredChildType(Section.INDEXES));
        if (!(newObject instanceof DBSTableIndex index)) {
            throw new DBException("Unexpected index object " + newObject.getClass().getName());
        }
        try {
            driver.configureIndex(index, unique, columns);
        } catch (DBException | RuntimeException e) {
            discardNew(index);
            throw e;
        }
        if (index instanceof DBPNamedObject2 named) {
            named.setName(DBObjectNameCaseTransformer.transformObjectName(index, name));
        }
        recache(index);
        return index;
    }

    /**
     * Adds a foreign key. An empty name gets the manager's generated name ({@link SQLForeignKeyManager#updateForeignKeyName}),
     * as the SWT foreign key configurators do.
     */
    @NotNull
    DBSTableForeignKey createForeignKey(
        @NotNull DBRProgressMonitor monitor,
        @Nullable String name,
        @NotNull DBSEntityConstraint referencedKey,
        @NotNull DBSForeignKeyModifyRule deleteRule,
        @NotNull DBSForeignKeyModifyRule updateRule,
        @NotNull List<TableDesignerDriver.ForeignKeyColumn> columns
    ) throws DBException {
        if (!canCreate(Section.FOREIGN_KEYS)) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_foreign_key_not_supported, getDriverName(table)));
        }
        DBSObject newObject = createChild(monitor, getRequiredChildType(Section.FOREIGN_KEYS));
        if (!(newObject instanceof DBSTableForeignKey foreignKey)) {
            throw new DBException("Unexpected foreign key object " + newObject.getClass().getName());
        }
        try {
            driver.configureForeignKey(foreignKey, referencedKey, deleteRule, updateRule, columns);
        } catch (DBException | RuntimeException e) {
            discardNew(foreignKey);
            throw e;
        }
        if (!CommonUtils.isEmpty(name) && foreignKey instanceof DBPNamedObject2 named) {
            named.setName(DBObjectNameCaseTransformer.transformObjectName(foreignKey, name));
        } else if (foreignKey instanceof AbstractTableConstraint<?, ?> tableConstraint) {
            SQLForeignKeyManager.updateForeignKeyName(monitor, tableConstraint);
        }
        recache(foreignKey);
        return foreignKey;
    }

    /**
     * Takes back a new key, index or foreign key whose configuration failed (a driver refusing a value): the manager
     * added it to the command context and the cache already, and an unnamed, empty object left there made the next
     * script fail ("Empty foreign key name"). The delete command cancels the create command (nothing is saved).
     */
    private void discardNew(@NotNull DBSObject object) {
        try {
            delete(object);
        } catch (DBException | RuntimeException e) {
            log.debug("Can't discard the new " + object.getClass().getSimpleName(), e);
        }
    }

    /**
     * Object caches are keyed by name; the name was set after the manager cached the new object
     * (as {@code PropertySourceEditable} does after a rename).
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void recache(@NotNull DBSObject object) {
        DBEObjectMaker maker = getObjectMaker(object.getClass());
        DBSObjectCache cache = maker == null ? null : maker.getObjectsCache(object);
        if (cache != null && cache.isFullyCached()) {
            cache.setCache(CommonUtils.copyList(cache.getCachedObjects()));
        }
    }

    /**
     * Tables a new foreign key can reference: the tables of the edited table's container (schema or catalog).
     */
    @NotNull
    List<DBSEntity> readReferenceTables(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<DBSEntity> tables = new ArrayList<>();
        if (table.getParentObject() instanceof DBSObjectContainer container) {
            for (DBSObject child : CommonUtils.safeCollection(container.getChildren(monitor))) {
                if (child instanceof DBSTable childTable && !childTable.isView() && child.isPersisted()) {
                    tables.add(childTable);
                }
            }
        }
        if (!tables.contains(table)) {
            tables.add(table);
        }
        return tables;
    }

    /**
     * Unique keys (PK, UK) of a table, which a foreign key can reference.
     */
    @NotNull
    static List<DBSEntityConstraint> readUniqueKeys(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        List<DBSEntityConstraint> keys = new ArrayList<>();
        for (DBSEntityConstraint constraint : CommonUtils.safeCollection(entity.getConstraints(monitor))) {
            if (constraint.getConstraintType().isUnique() && !(constraint instanceof DBSTableIndex)) {
                keys.add(constraint);
            }
        }
        return keys;
    }

    /**
     * Columns of a key, in key order.
     */
    @NotNull
    static List<DBSEntityAttribute> readKeyColumns(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityConstraint key) throws DBException {
        List<DBSEntityAttribute> columns = new ArrayList<>();
        if (key instanceof DBSEntityReferrer referrer) {
            for (DBSEntityAttributeRef ref : CommonUtils.safeCollection(referrer.getAttributeReferences(monitor))) {
                if (ref.getAttribute() != null) {
                    columns.add(ref.getAttribute());
                }
            }
        }
        return columns;
    }

    //////////////////////////////////////////////////////////
    // Primary key column flag (SSMS "Set Primary Key")

    boolean canEditPrimaryKey() {
        return getUniqueKeyInfos().stream().anyMatch(i -> i.getType() == DBSEntityConstraintType.PRIMARY_KEY);
    }

    /**
     * Whether the PK flags of the Columns grid can be changed: the primary key can be created on this table now
     * ({@link #getKeyTypes}). Otherwise the flags only show the key (a saved table whose database adds keys only with
     * a new table).
     */
    boolean canChangePrimaryKey() {
        return getKeyTypes().contains(DBSEntityConstraintType.PRIMARY_KEY);
    }

    @Nullable
    DBSEntityConstraint findPrimaryKey(@NotNull DBRProgressMonitor monitor) throws DBException {
        for (DBSObject object : readObjects(monitor, Section.KEYS)) {
            if (object instanceof DBSEntityConstraint constraint && constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY) {
                return constraint;
            }
        }
        return null;
    }

    /**
     * Adds a column to the primary key or removes it, as the SSMS designer's key toggle. A new (unsaved) key is changed
     * in place; a saved key is dropped and created again with the new column list (SSMS does the same), from the saved key
     * so that the manager keeps the key's own options (otherwise a nonclustered SQL Server key came back clustered). A column
     * that joins the key becomes NOT NULL.
     */
    void setPrimaryKeyColumn(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column, boolean inKey) throws DBException {
        if (!canChangePrimaryKey()) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_key_not_supported,
                DBSEntityConstraintType.PRIMARY_KEY.getLocalizedName(), getDriverName(table)));
        }
        DBSEntityConstraint primaryKey = findPrimaryKey(monitor);
        List<DBSEntityAttribute> keyColumns = primaryKey == null ? new ArrayList<>() : readKeyColumns(monitor, primaryKey);
        if (keyColumns.contains(column) == inKey) {
            return;
        }
        if (inKey) {
            keyColumns.add(column);
            setRequired(monitor, column);
        } else {
            keyColumns.remove(column);
        }
        if (primaryKey == null) {
            createKey(monitor, new KeySpec(suggestKeyName(monitor, DBSEntityConstraintType.PRIMARY_KEY),
                DBSEntityConstraintType.PRIMARY_KEY, keyColumns, null));
            return;
        }
        if (!primaryKey.isPersisted() && primaryKey instanceof AbstractTableConstraint<?, ?> tableConstraint) {
            if (keyColumns.isEmpty()) {
                delete(primaryKey);
            } else if (inKey) {
                tableConstraint.addAttributeReference((DBSTableColumn) column);
            } else {
                removeKeyColumn(monitor, tableConstraint, column);
            }
            return;
        }
        if (!canDelete(primaryKey)) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_key_not_supported,
                DBSEntityConstraintType.PRIMARY_KEY.getLocalizedName(), getDriverName(table)));
        }
        String keyName = getName(primaryKey);
        delete(primaryKey);
        if (!keyColumns.isEmpty()) {
            createKey(monitor, new KeySpec(keyName, DBSEntityConstraintType.PRIMARY_KEY, keyColumns, null), primaryKey);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void removeKeyColumn(@NotNull DBRProgressMonitor monitor, @NotNull AbstractTableConstraint constraint,
                                        @NotNull DBSEntityAttribute column) throws DBException {
        List refs = new ArrayList(CommonUtils.safeCollection(constraint.getAttributeReferences(monitor)));
        refs.removeIf(ref -> ref instanceof DBSEntityAttributeRef attributeRef && attributeRef.getAttribute() == column);
        constraint.setAttributeReferences(refs);
    }

    private void setRequired(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntityAttribute column) throws DBException {
        for (ObjectPropertyDescriptor property : getObjectProperties(column)) {
            if (PROP_REQUIRED.equals(property.getId()) && property.isEditable(column)
                && !Boolean.TRUE.equals(readValue(monitor, column, property))) {
                setValue(monitor, column, property, Boolean.TRUE);
                return;
            }
        }
    }

    //////////////////////////////////////////////////////////
    // Script and save

    /**
     * The script of the pending changes ({@code EntityEditor.showChanges}); empty when nothing changed.
     */
    @NotNull
    String generateScript(@NotNull DBRProgressMonitor monitor) throws DBException {
        return generateScript(monitor, List.of());
    }

    /**
     * The script of the pending changes without the statements already applied (the first statements of a command
     * that failed where DDL is not transactional).
     */
    @NotNull
    private String generateScript(@NotNull DBRProgressMonitor monitor, @NotNull List<DBEPersistAction> applied) throws DBException {
        List<String> appliedScripts = new ArrayList<>();
        for (DBEPersistAction action : applied) {
            appliedScripts.add(action.getScript());
        }
        Collection<? extends DBECommand<?>> commands = commandContext.getFinalCommands();
        StringBuilder script = new StringBuilder();
        monitor.beginTask(ToolsMessages.designer_progress_generate_script, commands.size());
        Map<String, Object> validateOptions = commandContext.createValidateOptions();
        for (DBECommand<?> command : commands) {
            monitor.subTask(command.getTitle());
            command.validateCommand(monitor, validateOptions);
            List<DBEPersistAction> actions = new ArrayList<>();
            DBEPersistAction[] commandActions = command.getPersistActions(monitor, executionContext, createSaveOptions());
            if (commandActions != null) {
                for (DBEPersistAction action : commandActions) {
                    if (!appliedScripts.remove(action.getScript())) {
                        actions.add(action);
                    }
                }
            }
            script.append(SQLUtils.generateScript(table.getDataSource(), actions.toArray(new DBEPersistAction[0]), false));
            monitor.worked(1);
        }
        monitor.done();
        return script.toString();
    }

    /**
     * The options the object managers write the statements with. One place for the preview and the save: what the save runs
     * must be what the user saw.
     */
    @NotNull
    private static Map<String, Object> createSaveOptions() {
        Map<String, Object> options = new HashMap<>();
        options.put(DBPScriptObject.OPTION_OBJECT_SAVE, true);
        return options;
    }

    /**
     * Executes the pending changes ({@code EntityEditor.saveCommandContext}) and reads the table again from the database.
     * When the save fails or is canceled after some statements were applied, the rest is discarded, except the new
     * names, and {@link PartialSaveException} tells both parts; the caller tells the user and then reads the table again
     * ({@link #readSaved}). Without an applied statement the changes stay pending. A table that is no longer the model's
     * object is refused first ({@link #checkSaveTarget}).
     */
    void save(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (!table.getDataSource().getContainer().hasModifyPermission(DBPDataSourcePermission.PERMISSION_EDIT_METADATA)) {
            throw new DBException(NLS.bind(ToolsMessages.designer_error_metadata_restricted,
                table.getDataSource().getContainer().getName()));
        }
        checkSaveTarget(monitor);
        boolean isNewObject = newTable || !table.isPersisted();
        if (!isNewObject) {
            for (DBECommand<?> command : commandContext.getFinalCommands()) {
                if (command.getObject() instanceof DBSObject object && !object.isPersisted()) {
                    isNewObject = true;
                    break;
                }
            }
        }
        try {
            // A lost connection reconnects but does not save again: the statement in flight may or may not have been done
            DBExecUtils.tryExecuteReconnectOnly(monitor, executionContext.getDataSource(), param ->
                commandContext.saveChanges(monitor, createSaveOptions()));
        } catch (DBException e) {
            List<DBEPersistAction> applied = commandContext.getAppliedActions();
            if (applied.isEmpty()) {
                // Nothing reached the database: the changes stay pending, to be corrected and saved again
                throw e;
            }
            // Each command commits, so the statements before the failed one or the cancel stay in the database: the designer
            // would show them as pending and the next save would run them again. Tell what was applied and what was not. The
            // table is read again only after that, in a progress window of its own: the canceled one either does not wait for
            // a metadata read, and what this save ends with would be lost, or could not be left when the read hangs
            String appliedScript = SQLUtils.generateScript(table.getDataSource(), applied.toArray(new DBEPersistAction[0]), false);
            // A read with the canceled monitor may be cut short
            String notAppliedScript = generateScript(monitor.isCanceled() ? new VoidProgressMonitor() : monitor, applied);
            // When the answer was lost, nobody knows which name the object has now: only what is read again tells it
            boolean answerLost = isStoppedStatementUnknown();
            keptNames = answerLost ? List.of() : getPendingNames().entrySet().stream()
                .map(entry -> new KeptName(getSection(entry.getKey()), ((DBSObject) entry.getKey()).getName(), entry.getValue())).toList();
            commandContext.resetChanges(true);
            throw new PartialSaveException(appliedScript, notAppliedScript, answerLost,
                keptNames.stream().map(KeptName::toString).collect(Collectors.joining(", ")), e); //$NON-NLS-1$
        }
        checkReadCanceled(monitor);
        readFromDatabase(monitor, isNewObject);
    }

    /**
     * Whether the statement at which the last save ended may be applied although it is not among the applied ones.
     */
    boolean isStoppedStatementUnknown() {
        return commandContext.isStoppedStatementUnknown();
    }

    /**
     * Ends a save whose changes are all in the database when its cancel came too late: the caller sees that nothing is pending
     * any more ({@link #isDirty}) and reads the table again ({@link #readSaved}). What a canceled read left would not be the
     * table as it is now.
     */
    static void checkReadCanceled(@NotNull DBRProgressMonitor monitor) throws DBInterruptedException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Canceled after everything was saved");
        }
    }

    /**
     * Reads the table again from the database after a save that told no more than its end: applied in part, or canceled when
     * everything was saved. The new names that the save did not reach are pending again.
     */
    @SuppressWarnings("unchecked")
    void readSaved(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<KeptName> names = keptNames;
        readFromDatabase(monitor, true);
        keptNames = List.of();
        for (KeptName kept : names) {
            DBSObject object = kept.section() == null ? table : readObjects(monitor, kept.section()).stream()
                .filter(o -> kept.name().equals(o.getName())).findFirst().orElse(null);
            DBEObjectRenamer<DBSObject> renamer = object == null ? null
                : DBWorkbench.getPlatform().getEditorsRegistry().getObjectManager(object.getClass(), DBEObjectRenamer.class);
            if (renamer != null) {
                rename(renamer, object, kept.newName());
            }
        }
    }

    @Nullable
    private Section getSection(@NotNull DBPObject object) {
        return object == table ? null
            : object instanceof DBSEntityAttribute ? Section.COLUMNS
            : object instanceof DBSTableForeignKey ? Section.FOREIGN_KEYS
            : object instanceof DBSTableIndex ? Section.INDEXES
            : Section.KEYS;
    }

    /**
     * A save that failed or was canceled after some of its statements were applied. The rest was discarded, except the
     * new names; the table is still the one before the save until {@link #readSaved}.
     */
    static final class PartialSaveException extends DBException {
        private final String appliedScript;
        private final String notAppliedScript;
        private final boolean answerLost;
        private final String keptNames;

        PartialSaveException(
            @NotNull String appliedScript,
            @NotNull String notAppliedScript,
            boolean answerLost,
            @NotNull String keptNames,
            @NotNull DBException cause
        ) {
            super(cause.getMessage(), cause);
            this.appliedScript = appliedScript;
            this.notAppliedScript = notAppliedScript;
            this.answerLost = answerLost;
            this.keptNames = keptNames;
        }

        /**
         * The names on the server and the new names that stay pending, or empty.
         */
        @NotNull
        String getKeptNames() {
            return keptNames;
        }

        /**
         * The first statement of {@link #getNotAppliedScript} may have been applied.
         */
        boolean isAnswerLost() {
            return answerLost;
        }

        @NotNull
        String getAppliedScript() {
            return appliedScript;
        }

        @NotNull
        String getNotAppliedScript() {
            return notAppliedScript;
        }
    }

    /**
     * Reads the saved table and its children from the database (EntityEditor refreshes the editor's node).
     */
    private void readFromDatabase(@NotNull DBRProgressMonitor monitor, boolean isNewObject) throws DBException {
        newTable = false;
        if (table instanceof DBPStatefulObject statefulObject) {
            try {
                statefulObject.refreshObjectState(monitor);
            } catch (DBCException e) {
                log.error(e);
            }
        }
        // Read the saved object and its children from the database (EntityEditor refreshes the editor's node)
        DBNDatabaseNode node = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(monitor, table, false);
        if (node != null) {
            node.refreshNode(monitor, isNewObject ? DBNEvent.FORCE_REFRESH : DBNEvent.UPDATE_ON_SAVE);
            if (node.getObject() instanceof DBSEntity refreshed) {
                table = refreshed;
            }
        }
    }

    /**
     * Discards the pending changes (a new table disappears).
     */
    void revert() {
        commandContext.resetChanges(true);
        keptNames = List.of();
    }
}
