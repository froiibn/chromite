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
package com.seizia.chromite.tools.transfer.database;

import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.Select;
import org.eclipse.core.runtime.IAdaptable;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBIcon;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPImage;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.runtime.DBRRunnableContext;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLQueryContainer;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.stream.StreamEntityMapping;
import org.jkiss.utils.CommonUtils;

import java.util.*;

/**
 * DatabaseMappingContainer
 *
 * 변경 이력:
 * - 2026-11-07 Chromite: {@link #getTargetFullName()}이 이름 필드 대신 {@link #getTargetName()}을 씀. 기존 테이블로 보낼 때는
 *   이름 필드가 비어 전송 오류의 대상이 {@code 'schema.null'}로 나왔다 (docs/chromite/swing-followup-fixes.md "전송 대상 이름")
 * - 2026-12-28 Chromite: 새 열이 있으면 SQLite 원본 테이블의 키를 대응을 정한 뒤에 읽어 둠({@link #readSourceKeys}). 마법사가 화면 스레드에서
 *   형식을 보일 때 읽지 않게 한다 (작업 1060, docs/chromite/sqlite-text-length.md)
 * - 2026-12-28 Chromite: 키를 읽지 못한 테이블을 기억함({@link #hasUnreadKeys}). 전에는 화면 스레드가 형식마다 다시 읽었다 (작업 1098)
 * - 2026-12-29 Chromite: 다른 열을 모아 주는 열(SQL Server의 열 집합)은 잇지 않음 (작업 1229, docs/chromite/swing-data-transfer.md
 *   "결과에 없는 원본 열")
 * - 2026-12-29 Chromite: Oracle의 INVISIBLE 열도 이음. 저장한 매핑에 없으면 건너뜀 (작업 1246, 같은 문서 "INVISIBLE 열")
 * - 2026-12-29 Chromite: 저장한 작업이 모르는 원본 열을 이미 있는 대상 테이블에 더하지 않음({@link #skipUnknownAttributes}) (작업 1256, 같은 문서
 *   "저장한 작업이 모르는 열")
 * - 2026-12-29 Chromite: 저장한 매핑이 옮기는데 원본에 없는 열을 앎({@link #getColumnsGone}). 그 작업은 말없이 그 열을 빼고 성공이라 했다
 *   (작업 1302, 같은 문서 "원본에서 사라진 열")
 * - 2026-12-29 Chromite: 머리글이 있어야 하는 파일에 줄이 하나도 없으면 저장한 열이 모두 사라진 것으로 봄. 작업은 말없이 성공했다
 *   (작업 1305, 같은 문서 "내용이 없는 파일")
 * - 2026-12-29 {@link #getAttributeMapping}이 원본의 이름 그대로 먼저 찾음: 원본에 a와 A가 있고 대상이 Oracle이나 H2이면 A가 a의 매핑을 받았다
 *   (작업 1282)
 * - 2027-01-02 Chromite: 번호 열의 새 형식이 기본 키에서의 자리에 달렸으면 그 키도 미리 읽음({@link #getKeyPlace}) (작업 1435,
 *   docs/chromite/swing-data-transfer.md "번호를 옮기지 않는 새 테이블")
 */
public class DatabaseMappingContainer implements DatabaseMappingObject {

    private static final Log log = Log.getLog(DatabaseMappingContainer.class);

    static final String SQLITE_DIALECT_ID = "sqlite"; //$NON-NLS-1$

    private final DatabaseConsumerSettings consumerSettings;
    private final DBSDataContainer source;
    private DBSDataManipulator target;
    private String targetName;
    private DatabaseMappingType mappingType;
    private final List<DatabaseMappingAttribute> attributeMappings = new ArrayList<>();
    private Map<DBPPropertyDescriptor, Object> changedPropertiesMap;
    private Map<String, Object> rawChangedPropertiesMap; // For tasks with empty container
    private Object extraMappingState;
    // Read again only by the next readSourceKeys. The types are asked for on the UI thread
    private volatile Set<DBSEntity> tablesWithUnreadKeys = Set.of();
    // Of the source, read with the other keys and only when the type of a numbering column depends on it
    private volatile List<String> primaryKeyNames = List.of();
    // Columns of the source that the loaded mapping doesn't name
    private final List<DatabaseMappingAttribute> unknownAttributes = new ArrayList<>();
    private final Set<String> columnsNotMapped = Collections.synchronizedSet(new LinkedHashSet<>());
    private boolean unknownSkipped;
    // Saved as transferred, as the saved mapping names them
    private List<String> columnsGone = List.of();
    private boolean savedTask;

    public DatabaseMappingContainer(DatabaseConsumerSettings consumerSettings, DBSDataContainer source) {
        this.consumerSettings = consumerSettings;
        this.source = source;
        this.mappingType = DatabaseMappingType.unspecified;
    }

    public DatabaseMappingContainer(DBRProgressMonitor monitor, DatabaseConsumerSettings consumerSettings, DBSDataContainer sourceObject, DBSDataManipulator targetObject) throws DBException {
        this.consumerSettings = consumerSettings;
        this.source = sourceObject;
        this.target = targetObject;
        refreshMappingType(monitor, DatabaseMappingType.existing, false, false);
    }

    public DatabaseMappingContainer(DatabaseMappingContainer container, DBSDataContainer sourceObject) {
        this.consumerSettings = container.consumerSettings;
        this.source = sourceObject;
        this.target = container.target;
        this.targetName = container.targetName;
        this.mappingType = container.mappingType;
        for (DatabaseMappingAttribute attribute : container.attributeMappings) {
            this.attributeMappings.add(new DatabaseMappingAttribute(attribute, this));
        }
    }

    public DatabaseConsumerSettings getSettings() {
        return consumerSettings;
    }

    @Nullable
    @Override
    public DBSDataManipulator getTarget() {
        return target;
    }

    public void setTarget(DBSDataManipulator target) {
        this.target = target;
        this.targetName = null;
    }

    @NotNull
    @Override
    public DatabaseMappingType getMappingType() {
        return mappingType;
    }

    public void refreshMappingType(
        DBRProgressMonitor monitor,
        DatabaseMappingType mappingType,
        boolean forceRefresh,
        boolean updateAttributesNames
    ) throws DBException {
        this.mappingType = mappingType;
        refreshAttributesMappingTypes(monitor, forceRefresh, updateAttributesNames);
    }

    public void refreshAttributesMappingTypes(
        DBRProgressMonitor monitor,
        boolean forceRefresh,
        boolean updateAttributesNames
    ) throws DBException {
        updateAttributesMappingTypes(monitor, forceRefresh, updateAttributesNames);
        readSourceKeys(monitor);
    }

    private void updateAttributesMappingTypes(
        @NotNull DBRProgressMonitor monitor,
        boolean forceRefresh,
        boolean updateAttributesNames
    ) throws DBException {
        final Collection<DatabaseMappingAttribute> mappings = getAttributeMappings(monitor);
        if (!CommonUtils.isEmpty(mappings)) {
            for (DatabaseMappingAttribute attr : mappings) {
                attr.updateMappingType(monitor, forceRefresh, updateAttributesNames);
            }
        }
    }

    /**
     * For a saved task that runs without the user: a column that came into the source later is not added to a target table that
     * exists. The user has not agreed to that change. A column of the same name in the target is still filled, and a table that
     * the task makes gets all columns.
     */
    public void skipUnknownAttributes() {
        savedTask = true;
        unknownSkipped = mappingType == DatabaseMappingType.existing;
        for (DatabaseMappingAttribute attribute : unknownAttributes) {
            if (unknownSkipped && attribute.getMappingType() == DatabaseMappingType.create) {
                attribute.setMappingType(DatabaseMappingType.skip);
            }
            if (mappingType != DatabaseMappingType.skip && attribute.getMappingType() == DatabaseMappingType.skip) {
                columnsNotMapped.add(describeSourceColumn(attribute.getSourceAttributeName(attribute.getSource())));
            }
        }
    }

    /**
     * The columns that the loaded mapping transfers and the source doesn't have.
     */
    @NotNull
    public List<String> getColumnsGone() {
        return columnsGone;
    }

    /**
     * Whether this mapping runs as it was saved, without the user.
     */
    boolean isSavedTask() {
        return savedTask;
    }

    /**
     * For a column that the rows have and the source's columns, read earlier, don't.
     *
     * @return false when the target needs it or the user has seen the mapping
     */
    boolean skipUnknownColumn(@NotNull String name) {
        // Without any column the read of the source's columns failed: nothing is known of them
        if (!unknownSkipped || attributeMappings.isEmpty()) {
            return false;
        }
        columnsNotMapped.add(describeSourceColumn(name));
        return true;
    }

    /**
     * With its table. The name of a query is its whole text, so its column comes with the target.
     */
    @NotNull
    public String describeSourceColumn(@NotNull String name) {
        return source instanceof DBSEntity ? source.getName() + "." + name : name + " \u2192 " + getTargetName(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The source columns that a saved task left out ({@link #skipUnknownAttributes}).
     */
    @NotNull
    public List<String> getColumnsNotMapped() {
        synchronized (columnsNotMapped) {
            return List.copyOf(columnsNotMapped);
        }
    }

    /**
     * The type of a new column can depend on the keys of its SQLite table (MySQL and MariaDB have a limit for a row). The table
     * keeps them once they are read, and the wizards, which show the types on the UI thread, find them. When they can't be read,
     * the type is chosen without them.
     */
    private void readSourceKeys(@NotNull DBRProgressMonitor monitor) {
        Set<DBSEntity> tables = new HashSet<>();
        for (DatabaseMappingAttribute attribute : attributeMappings) {
            DBSEntityAttribute column = attribute.getMappingType() == DatabaseMappingType.create ? attribute.getSourceTableColumn() : null;
            if (column != null && column.getDataSource() != null &&
                SQLITE_DIALECT_ID.equals(column.getDataSource().getSQLDialect().getDialectId())
            ) {
                tables.add(column.getParentObject());
            }
        }
        Set<DBSEntity> unread = new HashSet<>();
        for (DBSEntity table : tables) {
            try {
                DBStructUtils.getKeyColumns(monitor, table);
            } catch (DBException e) {
                log.debug("Can't read the keys of " + table.getName(), e);
                unread.add(table);
            }
        }
        tablesWithUnreadKeys = unread;
        primaryKeyNames = readPrimaryKeyNames(monitor);
    }

    @NotNull
    private List<String> readPrimaryKeyNames(@NotNull DBRProgressMonitor monitor) {
        // Also while the option to copy generated values is on: turning it off doesn't map the columns again
        for (DatabaseMappingAttribute attribute : hasNewTargetObject() ? attributeMappings : List.<DatabaseMappingAttribute>of()) {
            DBPDataSource targetDataSource = consumerSettings.getTargetDataSource(attribute);
            if (targetDataSource != null && attribute.findNumberingType(targetDataSource) != null) {
                try {
                    return DatabaseTransferUtils.getPrimaryKeyNames(monitor, source);
                } catch (DBException e) {
                    log.debug("Can't read the primary key of " + source.getName(), e);
                    return List.of();
                }
            }
        }
        return List.of();
    }

    /**
     * The place that a source column gets in the primary key of the new table. A table that lacks a column of its key gets none.
     */
    @NotNull
    DBSAttributeNumbering.KeyPlace getKeyPlace(@NotNull String sourceColumn) {
        List<String> names = primaryKeyNames;
        for (String name : names) {
            if (attributeMappings.stream().noneMatch(attribute ->
                attribute.getMappingType() == DatabaseMappingType.create && attribute.getSource().getName().equals(name))
            ) {
                return DBSAttributeNumbering.KeyPlace.NONE;
            }
        }
        return DatabaseTransferUtils.getKeyPlace(names, sourceColumn);
    }

    /**
     * @return true if the last try to read the keys of the source table failed. Another one can wait seconds for a locked file
     */
    boolean hasUnreadKeys(@NotNull DBSEntity table) {
        return tablesWithUnreadKeys.contains(table);
    }

    void setMappingType(DatabaseMappingType mappingType) {
        this.mappingType = mappingType;
    }

    public boolean isCompleted() {
        if (mappingType == DatabaseMappingType.skip) {
            return true;
        }
        for (DatabaseMappingAttribute attr : attributeMappings) {
            if (attr.getMappingType() == DatabaseMappingType.unspecified) {
                return false;
            }
        }
        return true;
    }

    @NotNull
    @Override
    public DBPImage getIcon() {
        return DBIcon.TREE_TABLE;
    }

    @Nullable
    @Override
    public DBSDataContainer getSource() {
        return source;
    }

    public Map<DBPPropertyDescriptor, Object> getChangedPropertiesMap() {
        return changedPropertiesMap;
    }

    public void setChangedPropertiesMap(Map<DBPPropertyDescriptor, Object> changedPropertiesMap) {
        this.changedPropertiesMap = changedPropertiesMap;
    }

    public Map<String, Object> getRawChangedPropertiesMap() {
        return rawChangedPropertiesMap;
    }

    @NotNull
    @Override
    public String getTargetName() {
        String targetTableName = targetName;
        if (CommonUtils.isEmpty(targetTableName)) {
            if (target != null) {
                targetTableName = target.getName();
            } else {
                DBSDataContainer theSource = this.source;
                if (theSource != null) {
                    if (theSource instanceof IAdaptable adaptable) {
                        DBSDataContainer adapterSource = adaptable.getAdapter(DBSDataContainer.class);
                        if (adapterSource != null) {
                            theSource = adapterSource;
                        }
                    }
                    if (theSource instanceof SQLQueryContainer sqlQueryContainer) {
                        if (sqlQueryContainer.getQuery() instanceof SQLQuery sqlQuery) {
                            if (sqlQuery.getStatement() instanceof Select) {
                                final Table table = SQLSemanticProcessor.getTableFromSelect((Select) sqlQuery.getStatement());
                                if (table != null) {
                                    targetTableName = table.getName();
                                }
                            }
                        }
                    }
                    if (CommonUtils.isEmpty(targetTableName)) {
                        targetTableName = theSource.getName();
                    }
                } else {
                    targetTableName = "";
                }
            }
        }
        return switch (mappingType) {
            case existing, recreate -> {
                if (target != null) {
                    yield target.getName();
                }
                yield targetTableName;
            }
            case skip -> DatabaseMappingAttribute.TARGET_NAME_SKIP;
            default -> targetTableName;
        };
    }

    public void setTargetName(@NotNull String targetName) {
        this.targetName = targetName;
    }

    @Nullable
    public Object getExtraMappingState() {
        return extraMappingState;
    }

    public void setExtraMappingState(@Nullable Object extraMappingState) {
        this.extraMappingState = extraMappingState;
    }


    @Nullable
    DatabaseMappingAttribute getAttributeMapping(@NotNull DBDAttributeBinding sourceAttr) {
        return getAttributeMapping((DBSAttributeBase) sourceAttr);
    }

    @Nullable
    public DatabaseMappingAttribute getAttributeMapping(@NotNull DBSAttributeBase sourceAttr) {
        String name = sourceAttr instanceof DBDAttributeBinding binding
            ? CommonUtils.notNull(binding.getLabel(), binding.getName())
            : sourceAttr.getName();
        for (DatabaseMappingAttribute mapping : attributeMappings) {
            // Before the name in the case of the target: Oracle would have a as A, and so A would get the mapping of a
            if (mapping.getSource() != null && mapping.getSourceAttributeName(mapping.getSource()).equals(name)) {
                return mapping;
            }
        }
        return CommonUtils.findBestCaseAwareMatch(
            attributeMappings,
            name,
            attr -> attr.getSourceLabelOrName(attr.getSource(), false, false));
    }

    /**
     * Returns attribute mappings collection without a monitor
     */
    @NotNull
    public Collection<DatabaseMappingAttribute> getAttributeMappings() {
        if (attributeMappings.isEmpty()) {
            try {
                // Do not use runnable context! It changes active focus and locks UI, which breaks the whole jface editing framework
                readAttributes(new VoidProgressMonitor());
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(DTMessages.database_mapping_container_title_attributes_read_failed,
                        NLS.bind(DTMessages.database_mapping_container_message_get_attributes_from, DBUtils.getObjectFullName(source, DBPEvaluationContext.UI)), e);
            }
        }
        return attributeMappings;
    }

    @NotNull
    public Collection<DatabaseMappingAttribute> getAttributeMappings(@NotNull DBRProgressMonitor monitor) {
        if (attributeMappings.isEmpty()) {
            try {
                readAttributes(monitor);
            } catch (DBException e) {
                DBWorkbench.getPlatformUI().showError(
                    DTMessages.database_mapping_container_title_attributes_read_failed,
                    NLS.bind(
                        DTMessages.database_mapping_container_message_get_attributes_from,
                        DBUtils.getObjectFullName(source, DBPEvaluationContext.UI)),
                    e);
            }
        }
        return attributeMappings;
    }

    private void readAttributes(@NotNull DBRProgressMonitor monitor) throws DBException {
        List<? extends DBSEntityAttribute> separateColumns = source instanceof DBSEntitySeparateColumns table ? table.getSeparateColumns(monitor) : null;
        // Oracle's model says that INVISIBLE columns are hidden, which the other list leaves out
        for (DBSAttributeBase attr : separateColumns != null ? separateColumns : DTUtils.getAttributes(monitor, source, this)) {
            addAttributeMapping(monitor, attr);
        }
    }

    private void addAttributeMapping(DBRProgressMonitor monitor, DBSAttributeBase attr) throws DBException {
        DatabaseMappingAttribute mapping = new DatabaseMappingAttribute(this, attr);
        mapping.updateMappingType(monitor, false, false);
        attributeMappings.add(mapping);
    }


    public void saveSettings(@NotNull Map<String, Object> settings) {
        if (!CommonUtils.isEmpty(targetName)) {
            settings.put("targetName", targetName);
        } else if (target != null) {
            settings.put("targetName", target.getName());
        }
        if (mappingType != null) {
            settings.put("mappingType", mappingType.name());
        }
        if (!attributeMappings.isEmpty()) {
            Map<String, Object> attrsSection = new LinkedHashMap<>();
            settings.put("attributes", attrsSection);
            for (DatabaseMappingAttribute attrMapping : attributeMappings) {
                DBSAttributeBase sourceAttr = attrMapping.getSource();
                if (sourceAttr != null) {
                    Map<String, Object> attrSettings = new LinkedHashMap<>();
                    attrsSection.put(attrMapping.getSourceLabelOrName(sourceAttr, false, false), attrSettings);
                    attrMapping.saveSettings(attrSettings);
                }
            }
        }
        if (!CommonUtils.isEmpty(changedPropertiesMap)) {
            Map<String, Object> propertiesMap = new LinkedHashMap<>();
            settings.put("changedProperties", propertiesMap);
            for (Map.Entry<DBPPropertyDescriptor, Object> entry : changedPropertiesMap.entrySet()) {
                Object value = entry.getValue();
                propertiesMap.put(entry.getKey().getId(), value.toString());
            }
        } else if (!CommonUtils.isEmpty(rawChangedPropertiesMap)) {
            // In case then we have only the raw map of changed container properties
            settings.put("changedProperties", rawChangedPropertiesMap);
        }
        consumerSettings.saveContainerExtraSettings(this, settings);
    }

    public void loadSettings(DBRRunnableContext context, Map<String, Object> settings) {
        targetName = CommonUtils.toString(settings.get("targetName"), targetName);
        if (settings.get("mappingType") != null) {
            try {
                DatabaseMappingType newMappingType = DatabaseMappingType.valueOf((String) settings.get("mappingType"));
                if (!CommonUtils.isEmpty(targetName)) {
                    DBSObjectContainer objectContainer = consumerSettings.getContainer();
                    if (objectContainer != null) {
                        DBSObject child = objectContainer.getChild(new VoidProgressMonitor(), targetName);
                        if (child instanceof DBSDataManipulator) {
                            target = (DBSDataManipulator) child;
                        }
                    }
                }

                if (target != null && newMappingType == DatabaseMappingType.create) {
                    // Change create to existing.
                    newMappingType = DatabaseMappingType.existing;
                } else if (target == null && newMappingType == DatabaseMappingType.existing) {
                    newMappingType = DatabaseMappingType.create;
                }
                mappingType = newMappingType;
                // The keys are read below: a column without a match by name can still get an existing one from its settings
                updateAttributesMappingTypes(new VoidProgressMonitor(), false, false);

            } catch (Exception e) {
                log.error(e);
            }
        }
        unknownAttributes.clear();
        columnsGone = List.of();
        // An empty file has no columns, and without its header the saved ones are gone
        if (!attributeMappings.isEmpty() || source instanceof StreamEntityMapping file && file.isHeaderMissing()) {
            Map<String, Object> attrsSection = JSONUtils.getObject(settings, "attributes");
            if (attrsSection.isEmpty()) {
                unknownAttributes.addAll(attributeMappings);
            } else {
                loadAttributes(attrsSection);
            }
        }
        readSourceKeys(new VoidProgressMonitor());
        rawChangedPropertiesMap = JSONUtils.getObject(settings, "changedProperties");
        consumerSettings.loadContainerExtraSettings(this, settings);
    }

    private void loadAttributes(@NotNull Map<String, Object> attrsSection) {
        Set<String> savedNames = new LinkedHashSet<>(attrsSection.keySet());
        for (DatabaseMappingAttribute attrMapping : attributeMappings) {
            DBSAttributeBase sourceAttr = attrMapping.getSource();
            if (sourceAttr != null) {
                String name = attrMapping.getSourceLabelOrName(sourceAttr, false, false);
                Map<String, Object> attrSettings = JSONUtils.getObject(attrsSection, name);
                if (!attrSettings.isEmpty()) {
                    savedNames.remove(name);
                    attrMapping.loadSettings(attrSettings);
                } else {
                    // A skipped column is in the saved mapping too
                    unknownAttributes.add(attrMapping);
                }
            }
        }
        for (Iterator<DatabaseMappingAttribute> attributes = unknownAttributes.iterator(); attributes.hasNext(); ) {
            DatabaseMappingAttribute attrMapping = attributes.next();
            String name = attrMapping.getSourceLabelOrName(attrMapping.getSource(), false, false);
            // The case of a name follows the settings of the target connection too
            String savedName = savedNames.stream().filter(name::equalsIgnoreCase).findFirst().orElse(null);
            if (savedName != null) {
                savedNames.remove(savedName);
                attrMapping.loadSettings(JSONUtils.getObject(attrsSection, savedName));
                attributes.remove();
            } else if (DBUtils.isHiddenObject(attrMapping.getSource())) {
                // The user has not seen this column in the saved mapping, which had no hidden ones up to 26.5.1.
                // A saved task must not add it to the target
                attrMapping.setMappingType(DatabaseMappingType.skip);
            }
        }
        if (!(source instanceof DBSDocumentContainer)) {
            savedNames.removeIf(name -> !isTransferred(JSONUtils.getObject(attrsSection, name)) || hasSourceColumn(name));
            columnsGone = List.copyOf(savedNames);
        }
    }

    private static boolean isTransferred(@NotNull Map<String, Object> attrSettings) {
        String type = CommonUtils.toString(attrSettings.get("mappingType"), DatabaseMappingType.skip.name());
        return !type.equals(DatabaseMappingType.skip.name()) && !type.equals(DatabaseMappingType.unspecified.name());
    }

    /**
     * Also a column that the mapping leaves out by itself, as the column set of SQL Server, which older versions had saved. Not one
     * that has its own mapping: its name can differ from a gone one only by case.
     */
    private boolean hasSourceColumn(@NotNull String name) {
        try {
            if (source instanceof DBSEntity entity) {
                for (DBSEntityAttribute attribute : CommonUtils.safeCollection(entity.getAttributes(new VoidProgressMonitor()))) {
                    if (attribute.getName().equalsIgnoreCase(name)
                        && attributeMappings.stream().noneMatch(mapping -> attribute.getName().equals(mapping.getSource().getName()))
                    ) {
                        return true;
                    }
                }
            }
            return false;
        } catch (DBException e) {
            log.debug("Can't read the columns of " + source.getName(), e);
            return true;
        }
    }

    /**
     * Reads the source table again when columns are gone from the list that the app has: it can be older than the table.
     *
     * @return true if the table has one of them after all, so that the mapping must be loaded again
     */
    public boolean isColumnBack(@NotNull DBRProgressMonitor monitor) throws DBException {
        if (columnsGone.isEmpty() || !(source instanceof DBSEntity) || !(source instanceof DBPRefreshableObject table)
            || !(table.refreshObject(monitor) instanceof DBSEntity entity)
        ) {
            return false;
        }
        for (DBSEntityAttribute attribute : CommonUtils.safeCollection(entity.getAttributes(monitor))) {
            if (columnsGone.stream().anyMatch(attribute.getName()::equalsIgnoreCase)) {
                return true;
            }
        }
        return false;
    }

    public boolean isSameMapping(DatabaseMappingContainer mapping) {
        if (!CommonUtils.equalObjects(source, mapping.source) ||
            attributeMappings.size() != mapping.attributeMappings.size()) {
            return false;
        }
        for (int i = 0; i < attributeMappings.size(); i++) {
            if (!CommonUtils.equalObjects(
                attributeMappings.get(i).getSource().getName(),
                mapping.attributeMappings.get(i).getSource().getName())) {
                return false;
            }
        }
        return true;
    }

    public boolean hasNewTargetObject() {
        return mappingType == DatabaseMappingType.create || mappingType == DatabaseMappingType.recreate;
    }

    public String getTargetFullName() {
        DBSObjectContainer container = consumerSettings.getContainer();

        if (container instanceof DBSSchema || container instanceof DBSCatalog) {
            // The targetName field is set only for a new or renamed target; an existing one is known by the target object
            return DBUtils.getObjectFullName(container, DBPEvaluationContext.DML) + "." + getTargetName();
        }
        return getTargetName();
    }
}
