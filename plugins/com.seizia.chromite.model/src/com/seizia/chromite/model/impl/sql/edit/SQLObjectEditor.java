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
package com.seizia.chromite.model.impl.sql.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.model.*;
import com.seizia.chromite.model.edit.*;
import com.seizia.chromite.model.edit.prop.*;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.DBObjectNameCaseTransformer;
import com.seizia.chromite.model.impl.ProxyPropertyDescriptor;
import com.seizia.chromite.model.impl.edit.AbstractObjectManager;
import com.seizia.chromite.model.impl.edit.DBECommandAbstract;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.rm.RMConstants;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableWithProgress;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.cache.DBSCompositeCache;
import com.seizia.chromite.model.struct.cache.DBSObjectCache;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Database object editor
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 합쳐진 이름 바꾸기 명령({@code ObjectRenameCommand.merge})이 첫 명령의 옛 이름을 이어받음. 객체 이름이 이미
 *   새 이름으로 바뀐 뒤에 만들어져 옛 이름과 새 이름이 같아졌고, 명령 대기열을 다시 만들면(다른 편집 뒤의 스크립트·저장) 이름 바꾸기
 *   문장이 빠졌다 (docs/chromite/swing-table-designer.md "저장된 열 이름 바꾸기")
 * - 2026-12-20 Chromite: {@link ColumnsReadException}, 명령의 {@code getPersistActions}가 선언에서 나온 그 오류를 다시 던짐. 키·외래 키의
 *   열을 읽지 못하면 빈 열 목록({@code PRIMARY KEY ()})을 썼다 (결함 514, docs/chromite/table-ddl-read-errors.md)
 * - 2026-12-27 Chromite: 이름 바꾸기와 순서 바꾸기도 {@code DBException}으로 거절할 수 있음 (작업 845, docs/chromite/mysql-generated-columns.md)
 * - 2026-12-28 Chromite: {@link #getServerName}: 따옴표로 싸서 친 이름은 객체가 서버에 있게 되면 따옴표를 벗김. 서버에 있는 객체의 이름은
 *   따옴표까지 이름으로 읽힌다. 이름을 문자열 값으로 쓰는 관리자는 친 그대로 둔다 (작업 869, docs/chromite/model-fixes.md
 *   "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-28 Chromite: 저장까지 모델이 서버의 이름을 지키는 이름 바꾸기({@link DBEObjectRenamer#OPTION_RENAME_LAST}). 저장하지 않은 새 이름이
 *   모델에 있으면 앱의 다른 곳이 없는 테이블이나 그 이름의 다른 테이블을 읽는다 (작업 1101, docs/chromite/swing-table-designer.md
 *   "테이블의 새 이름은 저장까지 디자이너에만")
 * - 2026-12-28 Chromite: 이름을 맞바꾸는 저장이 임시 이름을 거칠 수 있게 이름 바꾸기를 나눔({@code ObjectRenameCommand.getRenameActions},
 *   {@code setNameInModel}). 새 개체는 같은 저장이 이름을 바꾸는 개체의 옛 이름을 받을 수 있음 (작업 1127·1080, 같은 문서
 *   "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 * - 2026-12-28 Chromite: 저장이 지운 열은 저장된 개체가 아님({@code ObjectDeleteCommand.updateModel}). 열려 있는 결과 표가 그 이름을 받은 다른 열에
 *   쓰지 않게 함 (작업 1127, docs/chromite/swing-grid-editing.md "읽은 뒤 바뀐 열")
 * - 2026-12-28 Chromite: 이번 저장에서 만든 개체의 삭제는 생성 명령을 보고 앎({@code ObjectDeleteCommand.merge}) (작업 1103, docs/chromite/swing-table-designer.md
 *   "고친 열을 지우기")
 */
public abstract class SQLObjectEditor<OBJECT_TYPE extends DBSObject, CONTAINER_TYPE extends DBSObject>
        extends AbstractObjectManager<OBJECT_TYPE>
        implements
        DBEObjectEditor<OBJECT_TYPE>,
        DBEObjectMaker<OBJECT_TYPE, CONTAINER_TYPE> {

    public static final String OPTION_SKIP_CONFIGURATION = "skip.object.configuration";
    // This option may be set by object configurer, e.g. to create other linked objects.
    // For example constraint for a columns.
    // Value of this property must be instance of DBRRunnableWithProgress
    public static final String OPTION_ADDITIONAL_ACTION = "additional.actions";

    public static final String PATTERN_ITEM_INDEX = "%INDEX%"; //$NON-NLS-1$
    public static final String PATTERN_ITEM_TABLE = "%TABLE%"; //$NON-NLS-1$
    public static final String PATTERN_ITEM_INDEX_SHORT = "%INDEX_SHORT%"; //$NON-NLS-1$
    public static final String PATTERN_ITEM_CONSTRAINT = "%CONSTRAINT%"; //$NON-NLS-1$
    private static final int MAX_NAME_GEN_ATTEMPTS = 100;

    @Override
    public boolean canEditObject(@NotNull OBJECT_TYPE object) {
        return DBWorkbench.getPlatform().getWorkspace().hasRealmPermission(RMConstants.PERMISSION_METADATA_EDITOR);
    }

    @NotNull
    @Override
    public final DBEPropertyHandler<OBJECT_TYPE> makePropertyHandler(@NotNull OBJECT_TYPE object, @NotNull DBPPropertyDescriptor property) {
        return new PropertyHandler(property);
    }

    @Override
    public boolean canCreateObject(@NotNull Object container) {
        return DBWorkbench.getPlatform().getWorkspace().hasRealmPermission(RMConstants.PERMISSION_METADATA_EDITOR);
    }

    @Override
    public boolean canDeleteObject(@NotNull OBJECT_TYPE object) {
        return DBWorkbench.getPlatform().getWorkspace().hasRealmPermission(RMConstants.PERMISSION_METADATA_EDITOR);
    }

    //////////////////////////////////////////////////
    // Commands

    @Nullable
    @Override
    public final OBJECT_TYPE createNewObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext commandContext,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options
    ) throws DBException {
        OBJECT_TYPE newObject;
        try {
            newObject = createDatabaseObject(monitor, commandContext, container, copyFrom, options);
        } catch (ClassCastException e) {
            throw new DBException("Can't create object here.\nWrong container type: " + container.getClass().getSimpleName());
        }
        if (!CommonUtils.getOption(options, OPTION_SKIP_CONFIGURATION)) {
            newObject = configureObject(monitor, commandContext, container, newObject, options);
            if (newObject == null) {
                return null;
            }
        }

        final ObjectCreateCommand createCommand = makeCreateCommand(newObject, options);
        commandContext.getUserParams().put(newObject, createCommand);
        commandContext.addCommand(createCommand, new CreateObjectReflector<>(this), true);

        createObjectReferences(monitor, commandContext, createCommand);

        for (;;) {
            // Process additional actions
            // Any additional action may add another action in options
            Object additionalAction = options.remove(OPTION_ADDITIONAL_ACTION);
            if (additionalAction instanceof DBRRunnableWithProgress runnableWithProgress) {
                try {
                    runnableWithProgress.run(monitor);
                } catch (InvocationTargetException e) {
                    throw new DBException("Error processing additional create action", e.getTargetException());
                } catch (InterruptedException e) {
                    // ignore
                }
            } else {
                break;
            }
        }

        return newObject;
    }

    protected void createObjectReferences(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext commandContext,
        @NotNull ObjectCreateCommand createCommand
    ) throws DBException {
        // Do nothing. Derived implementations may add extra handling
    }

    @Override
    public void deleteObject(
        @NotNull DBECommandContext commandContext,
        @NotNull OBJECT_TYPE object,
        @NotNull Map<String, Object> options
    ) throws DBException {
        commandContext.addCommand(
                new ObjectDeleteCommand(object, ModelMessages.model_jdbc_delete_object),
                new DeleteObjectReflector<>(this),
                true);
    }

    @NotNull
    public ObjectCreateCommand makeCreateCommand(
        @NotNull OBJECT_TYPE object,
        @NotNull Map<String, Object> options
    ) {
        return new ObjectCreateCommand(object, ModelMessages.model_jdbc_create_new_object, options);
    }

    protected abstract OBJECT_TYPE createDatabaseObject(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBECommandContext context,
        @NotNull Object container,
        @Nullable Object copyFrom,
        @NotNull Map<String, Object> options) throws DBException;

    //////////////////////////////////////////////////
    // Actions

    protected abstract void addObjectCreateActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectCreateCommand command,
        @NotNull Map<String, Object> options) throws DBException;

    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {

    }

    protected void addObjectExtraActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull NestedObjectCommand<OBJECT_TYPE, PropertyHandler> command,
        @NotNull Map<String, Object> options
    ) throws DBException {

    }

    protected void addObjectRenameActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectRenameCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        // Base SQL syntax do not support object properties change
        throw new IllegalStateException("Object rename is not supported in " + getClass().getSimpleName()); //$NON-NLS-1$
    }

    protected void addObjectReorderActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectReorderCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {
        if (command.getObject().isPersisted()) {
            // Not supported by implementation
            throw new IllegalStateException("Object reorder is not supported in " + getClass().getSimpleName()); //$NON-NLS-1$
        }
    }

    protected abstract void addObjectDeleteActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actions,
        @NotNull ObjectDeleteCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException;

    //////////////////////////////////////////////////
    // Name generator

    protected void setNewObjectName(
        @NotNull DBRProgressMonitor monitor,
        @NotNull CONTAINER_TYPE container,
        @NotNull OBJECT_TYPE table
    ) {
        if (table instanceof DBPNamedObject2) {
            try {
                ((DBPNamedObject2)table).setName(getNewChildName(monitor, container));
            } catch (DBException e) {
                log.error("Error settings object name", e);
            }
        }
    }

    @NotNull
    protected String getBaseObjectName() {
        return "NewObject";
    }

    @NotNull
    protected String getNewChildName(@NotNull DBRProgressMonitor monitor, @NotNull CONTAINER_TYPE container) throws DBException {
        return getNewChildName(monitor, container, getBaseObjectName());
    }

    @NotNull
    protected String getNewChildName(@NotNull DBRProgressMonitor monitor, @NotNull CONTAINER_TYPE container, @NotNull String baseName) {
        try {
            for (int i = 0; i < MAX_NAME_GEN_ATTEMPTS; i++) {
                String tableName = DBObjectNameCaseTransformer.transformName(container.getDataSource(), i == 0 ? baseName : (baseName + "_" + i));
                DBSObject child = container instanceof DBSObjectContainer ? ((DBSObjectContainer)container).getChild(monitor, tableName) : null;
                if (child == null) {
                    return tableName;
                }
            }
            log.error("Error generating child object name: max attempts reached");
            return baseName;
        } catch (DBException e) {
            log.error("Error generating child object name", e);
            return DBObjectNameCaseTransformer.transformName(container.getDataSource(), baseName);
        }
    }

    //////////////////////////////////////////////////
    // Properties

    protected StringBuilder getNestedDeclaration(
        @NotNull DBRProgressMonitor monitor,
        @NotNull CONTAINER_TYPE owner,
        @NotNull DBECommandAbstract<OBJECT_TYPE> command,
        @NotNull Map<String, Object> options
    ) {
        return null;
    }

    protected void validateObjectProperty(
        @NotNull OBJECT_TYPE object,
        @NotNull DBPPropertyDescriptor property,
        @Nullable Object value
    ) throws DBException {

    }

    protected void validateObjectProperties(
        @NotNull DBRProgressMonitor monitor,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) throws DBException {

    }

    protected void processObjectRename(DBECommandContext commandContext, OBJECT_TYPE object, Map<String, Object> options, String newName) throws DBException {
        ObjectRenameCommand command = new ObjectRenameCommand(object, ModelMessages.model_jdbc_rename_object, options, newName);
        commandContext.addCommand(command, new RenameObjectReflector(), true);
    }

    protected void processObjectReorder(DBECommandContext commandContext, OBJECT_TYPE object, List<? extends DBPOrderedObject> siblings, int newPosition) throws DBException {
        ObjectReorderCommand command = new ObjectReorderCommand(object, siblings, ModelMessages.model_jdbc_reorder_object, newPosition);
        commandContext.addCommand(command, new ReorderObjectReflector(), true);
    }

    protected OBJECT_TYPE configureObject(
        DBRProgressMonitor monitor,
        DBECommandContext commandContext,
        Object parent,
        OBJECT_TYPE object,
        Map<String, Object> options
    ) {
        DBEObjectConfigurator<OBJECT_TYPE> configurator = GeneralUtils.adapt(object, DBEObjectConfigurator.class);
        if (configurator != null) {
            return configurator.configureObject(monitor, commandContext, parent, object, options);
        }
        return object;
    }

    protected class PropertyHandler
            extends ProxyPropertyDescriptor
            implements DBEPropertyHandler<OBJECT_TYPE>, DBEPropertyReflector<OBJECT_TYPE>, DBEPropertyValidator<OBJECT_TYPE> {
        private PropertyHandler(DBPPropertyDescriptor property) {
            super(property);
        }

        @NotNull
        @Override
        public DBECommandComposite<OBJECT_TYPE, ? extends DBEPropertyHandler<OBJECT_TYPE>> createCompositeCommand(@NotNull OBJECT_TYPE object) {
            return new ObjectChangeCommand(object);
        }

        @Override
        public void reflectValueChange(@NotNull OBJECT_TYPE object, @Nullable Object oldValue, @Nullable Object newValue) {
        }

        @Override
        public String toString() {
            return original.getDisplayName();
        }

        @Override
        public int hashCode() {
            return original.getId().hashCode();
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof DBPPropertyDescriptor ph && getId().equals(ph.getId());
        }

        @Override
        public void validate(@NotNull OBJECT_TYPE object, @Nullable Object value) throws DBException {
            validateObjectProperty(object, original, value);
        }

    }

    /**
     * The columns of a key or foreign key could not be read while its declaration was written. Written anyway, the
     * declaration had an empty column list ({@code PRIMARY KEY ()}) and the DDL failed when it was run, so the DDL stops
     * with this error instead. (An index read from the database is a comment instead, a new index this error:
     * {@code SQLIndexManager}.)
     * <p>
     * The declaration methods ({@link SQLObjectEditor#getNestedDeclaration}, the index manager's create actions) are
     * overridden by the drivers without {@code throws DBException}: the managers throw it unchecked, inside a
     * {@link DBRuntimeException} ({@link #carry}), and the commands' {@code getPersistActions} throw it again as it is
     * ({@link #carried}). It is not a part of the table that could not be listed, so the table DDL does not turn it into a
     * comment
     * ({@code SQLTableManager#getTableDDL}).
     */
    public static final class ColumnsReadException extends DBException {
        public static final String COLUMNS = "columns"; //$NON-NLS-1$
        public static final String REFERENCED_COLUMNS = "referenced columns"; //$NON-NLS-1$

        private ColumnsReadException(@NotNull String message, @Nullable Throwable cause) {
            super(message, cause);
        }

        /**
         * @param columns {@link #COLUMNS} or {@link #REFERENCED_COLUMNS}
         * @param object  the key, foreign key or index
         * @param cause   the read error; null when the read gave no columns
         */
        @NotNull
        public static DBRuntimeException carry(@NotNull String columns, @NotNull DBSObject object, @Nullable DBException cause) {
            DBSObject table = object.getParentObject();
            String message = "Can't read the " + columns + " of " + object.getName()
                + (table == null ? "" : " in " + DBUtils.getObjectFullName(table, DBPEvaluationContext.UI));
            return new DBRuntimeException(message, new ColumnsReadException(message, cause));
        }

        /**
         * The error {@link #carry} put in a runtime exception; any other runtime exception is thrown as it is.
         */
        @NotNull
        static ColumnsReadException carried(@NotNull DBRuntimeException error) {
            if (error.getCause() instanceof ColumnsReadException columnsError) {
                return columnsError;
            }
            throw error;
        }
    }

    //////////////////////////////////////////////////
    // Command objects

    protected static abstract class NestedObjectCommand<OBJECT_TYPE extends DBSObject, HANDLER_TYPE extends DBEPropertyHandler<OBJECT_TYPE>> extends DBECommandComposite<OBJECT_TYPE, HANDLER_TYPE> {

        protected NestedObjectCommand(OBJECT_TYPE object, String title) {
            super(object, title);
        }

        public abstract String getNestedDeclaration(DBRProgressMonitor monitor, DBSObject owner, Map<String, Object> options);

    }

    protected static class EmptyCommand extends DBECommandAbstract<DBPObject> {
        public EmptyCommand(DBPObject object) {
            super(object, "Empty"); //$NON-NLS-1$
        }
    }

    protected class ObjectChangeCommand extends NestedObjectCommand<OBJECT_TYPE, PropertyHandler> {
        public ObjectChangeCommand(OBJECT_TYPE object) {
            super(object, "JDBC Composite"); //$NON-NLS-1$
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull Map<String, Object> options) throws DBException {
            List<DBEPersistAction> actions = new ArrayList<>();
            try {
                addObjectModifyActions(monitor, executionContext, actions, this, options);
                addObjectExtraActions(monitor, executionContext, actions, this, options);
            } catch (DBRuntimeException e) {
                throw ColumnsReadException.carried(e);
            }
            return actions.toArray(new DBEPersistAction[0]);
        }

        @Override
        public void validateCommand(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
            validateObjectProperties(monitor, this, options);
        }

        @Override
        public String getNestedDeclaration(DBRProgressMonitor monitor, DBSObject owner, Map<String, Object> options) {
            // It is a trick
            // This method may be invoked from another Editor with different OBJECT_TYPE and CONTAINER_TYPE
            // TODO: May be we should make ObjectChangeCommand static
            final StringBuilder decl = SQLObjectEditor.this.getNestedDeclaration(monitor, (CONTAINER_TYPE) owner, this, options);
            return CommonUtils.isEmpty(decl) ? null : decl.toString();
        }

        @Override
        public String toString() {
            return "CMD:UpdateObject:" + getObject();
        }
    }

    /**
     * The name a typed one, maybe in quotes, has on the server. An object that isn't there yet keeps the name as it was typed:
     * its CREATE is written with it. A manager that writes the name with the quotes the user typed as a part of it (a string
     * literal) returns the typed name.
     */
    @NotNull
    protected String getServerName(@NotNull OBJECT_TYPE object, @NotNull String typedName) {
        SQLDialect dialect = object.isPersisted() ? SQLUtils.getDialectFromObject(object) : null;
        return dialect != null && dialect.isObjectNamePlain() ? dialect.getUnquotedIdentifier(typedName) : typedName;
    }

    public class ObjectCreateCommand extends NestedObjectCommand<OBJECT_TYPE, PropertyHandler> implements DBECommandWithOptions {

        private Map<String, Object> options;

        protected ObjectCreateCommand(@NotNull OBJECT_TYPE object, @NotNull String title, @NotNull Map<String, Object> options) {
            super(object, title);
            this.options = options;
        }

        @NotNull
        @Override
        public Map<String, Object> getOptions() {
            return options;
        }

        @Override
        public void validateCommand(@NotNull DBRProgressMonitor monitor, @NotNull Map<String, Object> options) throws DBException {
            OBJECT_TYPE newObject = getObject();
            if (!newObject.isPersisted()) {
                String objectName = newObject.getName();
                if (CommonUtils.isEmpty(objectName)) {
                    throw new DBException("Empty " + DBUtils.getObjectTypeName(newObject).toLowerCase() + " name");
                }
                DBSObjectCache<? extends DBSObject, OBJECT_TYPE> objectsCache = getObjectsCache(newObject);
                if (objectsCache != null) {
                    List<OBJECT_TYPE> cachedObjects;
                    if (objectsCache instanceof DBSCompositeCache) {
                        cachedObjects = ((DBSCompositeCache) objectsCache).getCachedObjects(newObject.getParentObject());
                    } else {
                        cachedObjects = objectsCache.getCachedObjects();
                    }
                    OBJECT_TYPE cachedObject = DBUtils.findObject(cachedObjects, objectName);
                    if (cachedObject != null && cachedObject != newObject && cachedObject.isPersisted()
                        && !isRenamed(cachedObject, options)) {
                        throw new DBException(DBUtils.getObjectTypeName(cachedObject) + " '" + objectName + "' already exists");
                    }
                }
            }
        }

        // The same save gives the object that has the name another one first
        private static boolean isRenamed(@NotNull DBSObject object, @NotNull Map<String, Object> options) {
            return options.get(DBEObjectRenamer.OPTION_RENAMED_OBJECTS) instanceof Map<?, ?> renamed && renamed.containsKey(object);
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext executionContext,
            @NotNull Map<String, Object> options
        ) throws DBException {
            List<DBEPersistAction> actions = new ArrayList<>();
            try {
                addObjectCreateActions(monitor, executionContext, actions, this, options);
                addObjectExtraActions(monitor, executionContext, actions, this, options);
            } catch (DBRuntimeException e) {
                throw ColumnsReadException.carried(e);
            }
            return actions.toArray(new DBEPersistAction[0]);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            OBJECT_TYPE object = getObject();
            boolean changed = !object.isPersisted();
            if (changed && object instanceof DBPSaveableObject) {
                ((DBPSaveableObject) object).setPersisted(true);
            }
            // Also for a type that always says it is persisted (a PostgreSQL database or tablespace)
            String typedName = object.getName();
            String serverName = getServerName(object, typedName);
            if (!serverName.equals(typedName) && object instanceof DBPNamedObject2 namedObject) {
                namedObject.setName(serverName);
                DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = getObjectsCache(object);
                if (cache != null) {
                    cache.renameObject(object, typedName, serverName);
                }
                changed = true;
            }
            if (changed) {
                DBUtils.fireObjectUpdate(object);
            }
        }

        @Override
        public String getNestedDeclaration(DBRProgressMonitor monitor, DBSObject owner, Map<String, Object> options) {
            // It is a trick
            // This method may be invoked from another Editor with different OBJECT_TYPE and CONTAINER_TYPE
            // TODO: May be we should make ObjectChangeCommand static
            final StringBuilder decl = SQLObjectEditor.this.getNestedDeclaration(monitor, (CONTAINER_TYPE) owner, this, options);
            return CommonUtils.isEmpty(decl) ? null : decl.toString();
        }

        @Override
        public String toString() {
            return "CMD:CreateObject:" + getObject();
        }
    }

    protected class ObjectDeleteCommand extends DBECommandDeleteObject<OBJECT_TYPE> {
        public ObjectDeleteCommand(OBJECT_TYPE table, String title) {
            super(table, title);
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull Map<String, Object> options) throws DBException {
            List<DBEPersistAction> actions = new ArrayList<>();
            addObjectDeleteActions(monitor, executionContext, actions, this, options);
            return actions.toArray(new DBEPersistAction[0]);
        }

        @Override
        public void updateModel() {
            OBJECT_TYPE object = getObject();
            DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = getObjectsCache(object);
            if (cache != null) {
                cache.removeObject(object, false);
            }
            if (object instanceof DBSEntityAttribute && object instanceof DBPSaveableObject column) {
                // Open results still hold the column, and another one may have its name now
                column.setPersisted(false);
            }
        }

        @Nullable
        @Override
        public DBECommand<?> merge(@Nullable DBECommand<?> prevCommand, @NotNull Map<Object, Object> userParams) {
            // Some types say they are persisted before they are (a CHECK constraint of SQL Server)
            return prevCommand instanceof SQLObjectEditor<?, ?>.ObjectCreateCommand ? null : super.merge(prevCommand, userParams);
        }

        @Override
        public String toString() {
            return "CMD:DeleteObject:" + getObject();
        }
    }

    protected class ObjectRenameCommand extends DBECommandAbstract<OBJECT_TYPE> implements DBECommandRename {
        private Map<String, Object> options;
        private String oldName;
        private String newName;

        public ObjectRenameCommand(OBJECT_TYPE object, String title, Map<String, Object> options, String newName) {
            super(object, title);
            this.options = options;
            this.oldName = object.getName();
            this.newName = newName;
        }

        public Map<String, Object> getOptions() {
            return options;
        }

        public String getOldName() {
            // Until the save the object may still be renamed elsewhere
            return isRunLast() ? getObject().getName() : oldName;
        }

        @NotNull
        @Override
        public String getNewName() {
            return newName;
        }

        @Override
        public boolean isRunLast() {
            return CommonUtils.getOption(options, DBEObjectRenamer.OPTION_RENAME_LAST);
        }

        @NotNull
        @Override
        public String getNameOnServer() {
            return getServerName(getObject(), newName);
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull Map<String, Object> options) throws DBException {
            if (CommonUtils.equalObjects(getOldName(), newName)) {
                return new DBEPersistAction[0];
            }
            List<DBEPersistAction> actions = new ArrayList<>();
            addObjectRenameActions(monitor, executionContext, actions, this, options);
            return actions.toArray(new DBEPersistAction[0]);
        }

        @NotNull
        @Override
        public DBEPersistAction[] getRenameActions(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBCExecutionContext executionContext,
            @NotNull Map<String, Object> options,
            @NotNull String fromName,
            @NotNull String toName
        ) throws DBException {
            // Not run last: such a command takes the present name of the object as the old one
            ObjectRenameCommand step = new ObjectRenameCommand(getObject(), getTitle(), Map.of(), toName);
            step.oldName = fromName;
            return CommonUtils.notNull(step.getPersistActions(monitor, executionContext, options), new DBEPersistAction[0]);
        }

        @NotNull
        @Override
        public Collection<String> getSiblingNames() {
            DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = getObjectsCache(getObject());
            Collection<OBJECT_TYPE> siblings = cache == null ? List.of()
                : cache instanceof DBSCompositeCache compositeCache ? compositeCache.getCachedObjects(getObject().getParentObject())
                : cache.getCachedObjects();
            return CommonUtils.safeCollection(siblings).stream().map(DBSObject::getName).toList();
        }

        @Nullable
        @Override
        public DBECommand<?> merge(@Nullable DBECommand<?> prevCommand, @NotNull Map<Object, Object> userParams) {
            // We need to dismiss all rename commands if there is a create command in the command queue.
            // Otherwise we issue redundant rename commands
            // See https://github.com/dbeaver/dbeaver/issues/11917
            int hashCode = getObject().hashCode();
            String createId = "create#" + hashCode;
            Object createCmd = userParams.get(createId);
            if (createCmd != null) {
                return (DBECommand<?>) createCmd;
            }
            if (prevCommand instanceof SQLObjectEditor.ObjectCreateCommand) {
                userParams.put(createId, prevCommand);
                return prevCommand;
            }

            // We need very first and very last rename commands. They produce final rename
            String mergeId = "rename#" + hashCode;
            ObjectRenameCommand renameCmd = (ObjectRenameCommand) userParams.get(mergeId);
            if (renameCmd == null) {
                renameCmd = new ObjectRenameCommand(getObject(), getTitle(), options, newName);
                // The constructor takes the object's current name, which the reflector already changed when this
                // command was added: the merged rename must start from this command's old name, or it renames
                // nothing (no sp_rename / RENAME in a script that is built again, e.g. after another edit)
                renameCmd.oldName = oldName;
                userParams.put(mergeId, renameCmd);
            } else {
                renameCmd.newName = newName;
                return renameCmd;
            }
            return super.merge(prevCommand, userParams);
        }

        @Override
        public void updateModel() {
            super.updateModel();
            if (isRunLast() && !getOldName().equals(getNameOnServer())) {
                setNameInModel(newName);
            }
        }

        @Override
        public void setNameInModel(@NotNull String name) {
            OBJECT_TYPE object = getObject();
            if (object instanceof DBPNamedObject2 namedObject) {
                String previousName = getOldName();
                String serverName = getServerName(object, name);
                namedObject.setName(serverName);

                // Update cache
                DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = getObjectsCache(object);
                if (cache != null) {
                    cache.renameObject(object, previousName, serverName);
                }

                Map<String, Object> eventOptions = new LinkedHashMap<>(options);
                eventOptions.put(DBEObjectRenamer.PROP_OLD_NAME, previousName);
                eventOptions.put(DBEObjectRenamer.PROP_NEW_NAME, name);

                DBUtils.fireObjectUpdate(object, eventOptions, DBPEvent.RENAME);
            }
        }

        @Override
        public String toString() {
            return "CMD:RenameObject:" + getObject();
        }
    }

    public class RenameObjectReflector implements DBECommandReflector<OBJECT_TYPE, ObjectRenameCommand> {

        @Override
        public void redoCommand(@NotNull ObjectRenameCommand command) {
            if (!command.isRunLast()) {
                command.setNameInModel(command.getNewName());
            }
        }

        @Override
        public void undoCommand(@NotNull ObjectRenameCommand command) {
            if (!command.isRunLast() && command.getObject() instanceof DBPNamedObject2) {
                ((DBPNamedObject2) command.getObject()).setName(command.oldName);

                // Update cache
                DBSObjectCache<? extends DBSObject, OBJECT_TYPE> cache = getObjectsCache(command.getObject());
                if (cache != null) {
                    cache.renameObject(
                        command.getObject(), getServerName(command.getObject(), command.getNewName()), command.getOldName());
                }

                Map<String, Object> options = new LinkedHashMap<>(command.getOptions());
                DBUtils.fireObjectUpdate(command.getObject(), options, DBPEvent.RENAME);
            }
        }

    }

    protected class ObjectReorderCommand extends DBECommandAbstract<OBJECT_TYPE> {
        private List<? extends DBPOrderedObject> siblings;
        private int oldPosition;
        private int newPosition;

        ObjectReorderCommand(OBJECT_TYPE object, List<? extends DBPOrderedObject> siblings, String title, int newPosition) {
            super(object, title);
            this.siblings = siblings;
            this.oldPosition = ((DBPOrderedObject) object).getOrdinalPosition();
            this.newPosition = newPosition;
        }

        public List<? extends DBPOrderedObject> getSiblings() {
            return siblings;
        }

        public int getOldPosition() {
            return oldPosition;
        }

        public int getNewPosition() {
            return newPosition;
        }

        @Nullable
        @Override
        public DBEPersistAction[] getPersistActions(@NotNull DBRProgressMonitor monitor, @NotNull DBCExecutionContext executionContext, @NotNull Map<String, Object> options) throws DBException {
            List<DBEPersistAction> actions = new ArrayList<>();
            addObjectReorderActions(monitor, executionContext, actions, this, options);
            return actions.toArray(new DBEPersistAction[actions.size()]);
        }

        @Nullable
        @Override
        public DBECommand<?> merge(@Nullable DBECommand<?> prevCommand, @NotNull Map<Object, Object> userParams) {
            // We need very first and very last reorder commands. They produce final rename
            final String mergeId = "reorder" + getObject().hashCode();
            ObjectReorderCommand reorderCmd = (ObjectReorderCommand) userParams.get(mergeId);
            if (reorderCmd == null) {
                reorderCmd = new ObjectReorderCommand(getObject(), siblings, getTitle(), newPosition);
                userParams.put(mergeId, reorderCmd);
            } else {
                reorderCmd.newPosition = newPosition;
                return reorderCmd;
            }
            return super.merge(prevCommand, userParams);
        }

        @Override
        public String toString() {
            return "CMD:ReorderPosition:" + getObject() + ":" + getOldPosition() + ":" + getNewPosition();
        }
    }

    public class ReorderObjectReflector implements DBECommandReflector<OBJECT_TYPE, ObjectReorderCommand> {

        @Override
        public void redoCommand(@NotNull ObjectReorderCommand command) {
            OBJECT_TYPE object = command.getObject();

            // Update positions in sibling objects
            for (DBPOrderedObject sibling : command.getSiblings()) {
                if (sibling != object) {
                    int siblingPosition = sibling.getOrdinalPosition();
                    if (command.newPosition < command.oldPosition) {
                        if (siblingPosition >= command.newPosition && siblingPosition < command.oldPosition) {
                            sibling.setOrdinalPosition(siblingPosition + 1);
                        }
                    } else {
                        if (siblingPosition <= command.newPosition && siblingPosition > command.oldPosition) {
                            sibling.setOrdinalPosition(siblingPosition - 1);
                        }
                    }
                }
            }

            // Update target object position
            ((DBPOrderedObject) object).setOrdinalPosition(command.newPosition);
            // Refresh object AND parent
            final DBSObject parentObject = object.getParentObject();
            if (parentObject != null) {
                // We need to update order in navigator model
                DBUtils.fireObjectUpdate(parentObject, DBPEvent.REORDER);
            }
        }

        @Override
        public void undoCommand(@NotNull ObjectReorderCommand command) {
            ((DBPOrderedObject) command.getObject()).setOrdinalPosition(command.oldPosition);
            final DBSObject parentObject = command.getObject().getParentObject();
            if (parentObject != null) {
                // We need to update order in navigator model
                DBUtils.fireObjectUpdate(parentObject, DBPEvent.REORDER);
            }
        }

    }

    public static class RefreshObjectReflector<OBJECT_TYPE extends DBSObject> implements DBECommandReflector<OBJECT_TYPE, DBECommandAbstract<OBJECT_TYPE>> {

        @Override
        public void redoCommand(@NotNull DBECommandAbstract<OBJECT_TYPE> command) {
            DBUtils.fireObjectUpdate(command.getObject(), true);
        }

        @Override
        public void undoCommand(@NotNull DBECommandAbstract<OBJECT_TYPE> command) {
            DBUtils.fireObjectUpdate(command.getObject(), true);
        }

    }

}

