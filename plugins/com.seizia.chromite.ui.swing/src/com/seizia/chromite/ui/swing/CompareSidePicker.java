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

import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPSystemObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.ui.swing.internal.CompareMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Connection, database, schema and, for a comparison of rows, the table of one side of a comparison
 * ({@link SchemaComparePanel}, {@link DataComparePanel}).
 *
 * 설계: 연결 → 데이터베이스 → 스키마 → 테이블. 모델 계층 구조({@link DBSObjectContainer#getPrimaryChildType})로 단계를 정하므로
 * 카탈로그만 있는 DB(MySQL), 스키마만 있는 DB(Oracle), 둘 다 있는 DB(SQL Server, PostgreSQL), 둘 다 없는 DB(SQLite)를 같은 코드로 다룬다.
 * 연결되지 않은 연결은 고를 때 연결한다(모달 진행 대화상자, 비밀번호 질문 가능). 테이블은 처음에 다른 쪽과 같은 이름을 고르고, 없으면 비워 둔다:
 * 아무 테이블이나 골라 두면 뜻하지 않은 비교를 시작한다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성: 스키마 비교의 고르기를 옮기고 테이블을 더함 (작업 833, docs/chromite/data-compare.md)
 * - 2026-12-27 좁은 창에서는 스키마와 테이블을 다음 줄에 둠: 테이블 칸이 창 밖으로 잘려 고를 수 없었다 (작업 833)
 */
final class CompareSidePicker {

    /**
     * A database, a schema or a table.
     */
    private record Choice<T extends DBSObject>(@NotNull T object) {
        @Override
        public String toString() {
            return object.getName();
        }
    }

    private final boolean withTables;
    private final Runnable changed;
    private final BiConsumer<String, DBException> errorHandler;
    private final JComboBox<DBPDataSourceContainer> connectionCombo = new JComboBox<>();
    private final JComboBox<Choice<DBSObjectContainer>> databaseCombo = new JComboBox<>();
    private final JComboBox<Choice<DBSObjectContainer>> schemaCombo = new JComboBox<>();
    private final JComboBox<Choice<DBSEntity>> tableCombo = new JComboBox<>();
    @Nullable
    private CompareSidePicker otherSide;
    @Nullable
    private DBSObjectContainer root;
    // The table to choose when the tables are read next
    @Nullable
    private String preferredTable;
    @Nullable
    private String lastTable;
    private boolean updating;

    /**
     * @param changed      something else was chosen
     * @param errorHandler shows what could not be read
     */
    CompareSidePicker(boolean withTables, @NotNull Runnable changed, @NotNull BiConsumer<String, DBException> errorHandler) {
        this.withTables = withTables;
        this.changed = changed;
        this.errorHandler = errorHandler;
        connectionCombo.addItem(null);
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        if (project != null) {
            for (DBPDataSourceContainer container : project.getDataSourceRegistry().getDataSources()) {
                connectionCombo.addItem(container);
            }
        }
        setRenderer(connectionCombo, DBPDataSourceContainer::getName, CompareMessages.compare_choose_connection, () -> true);
        setRenderer(tableCombo, Choice::toString, CompareMessages.compare_choose_table, tableCombo::isEnabled);
        for (JComboBox<?> combo : List.of(connectionCombo, databaseCombo, schemaCombo, tableCombo)) {
            combo.setPreferredSize(new Dimension(UIScale.scale(withTables ? 170 : 200), combo.getPreferredSize().height));
            if (withTables) {
                // Four of them in a row: names get cut
                combo.setMinimumSize(new Dimension(UIScale.scale(combo == tableCombo ? 90 : 50), combo.getPreferredSize().height));
                combo.addActionListener(e -> combo.setToolTipText(getName(combo.getSelectedItem())));
            }
        }
        databaseCombo.setEnabled(false);
        schemaCombo.setEnabled(false);
        tableCombo.setEnabled(false);
        connectionCombo.addActionListener(e -> {
            if (!updating) {
                loadConnection((DBPDataSourceContainer) connectionCombo.getSelectedItem(), null);
            }
        });
        databaseCombo.addActionListener(e -> {
            if (!updating && databaseCombo.getSelectedItem() instanceof Choice<?> choice) {
                loadSchemas((DBSObjectContainer) choice.object(), null);
            }
        });
        schemaCombo.addActionListener(e -> {
            changed.run();
            if (!updating) {
                loadTables();
            }
        });
        tableCombo.addActionListener(e -> {
            if (!updating) {
                changed.run();
                tableChosen();
            }
        });
    }

    @Nullable
    private static String getName(@Nullable Object item) {
        return item instanceof DBPDataSourceContainer container ? container.getName() : item == null ? null : item.toString();
    }

    private static <T> void setRenderer(
        @NotNull JComboBox<T> combo,
        @NotNull Function<T, String> getName,
        @NotNull String emptyText,
        @NotNull BooleanSupplier isEmptyShown
    ) {
        combo.setRenderer(new DefaultListCellRenderer() {
            @SuppressWarnings("unchecked")
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                setText(value != null ? getName.apply((T) value) : isEmptyShown.getAsBoolean() ? emptyText : " "); //$NON-NLS-1$
                return this;
            }
        });
    }

    /**
     * The side whose table this one follows by its name.
     */
    void setOtherSide(@NotNull CompareSidePicker otherSide) {
        this.otherSide = otherSide;
    }

    void addRow(@NotNull JPanel form, int row, @NotNull String label) {
        addRow(form, row, label, false);
    }

    /**
     * @param folded puts the schema and the table on a line of their own, the next one
     */
    void addRow(@NotNull JPanel form, int row, @NotNull String label, boolean folded) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridy = row;
        constraints.anchor = GridBagConstraints.WEST;
        constraints.insets = new Insets(UIScale.scale(2), 0, UIScale.scale(2), UIScale.scale(8));
        constraints.gridx = 0;
        form.add(new JLabel(label), constraints);
        addCombo(form, connectionCombo, constraints, 1);
        addLabeledCombo(form, CompareMessages.compare_label_database, databaseCombo, constraints);
        if (folded) {
            constraints.gridx = -1;
            constraints.gridy++;
            // Apart from the other side
            constraints.insets.bottom = UIScale.scale(8);
        }
        addLabeledCombo(form, CompareMessages.compare_label_schema, schemaCombo, constraints);
        if (withTables) {
            // The names of tables are the longest
            constraints.gridx++;
            form.add(new JLabel(CompareMessages.compare_label_table), constraints);
            addCombo(form, tableCombo, constraints, folded ? 1 : 4);
        }
    }

    private void addLabeledCombo(@NotNull JPanel form, @NotNull String label, @NotNull JComboBox<?> combo, @NotNull GridBagConstraints constraints) {
        constraints.gridx++;
        form.add(new JLabel(label), constraints);
        addCombo(form, combo, constraints, 1);
    }

    private void addCombo(@NotNull JPanel form, @NotNull JComboBox<?> combo, @NotNull GridBagConstraints constraints, int weight) {
        constraints.gridx++;
        if (withTables) {
            constraints.fill = GridBagConstraints.HORIZONTAL;
            constraints.weightx = weight;
        }
        form.add(combo, constraints);
        constraints.fill = GridBagConstraints.NONE;
        constraints.weightx = 0;
    }

    /**
     * The chosen container: the schema, else the database, else the connection when it has neither.
     */
    @Nullable
    DBSObjectContainer getContainer() {
        if (schemaCombo.isEnabled()) {
            return schemaCombo.getSelectedItem() instanceof Choice<?> choice ? (DBSObjectContainer) choice.object() : null;
        }
        if (databaseCombo.isEnabled()) {
            return databaseCombo.getSelectedItem() instanceof Choice<?> choice ? (DBSObjectContainer) choice.object() : null;
        }
        return root;
    }

    @Nullable
    DBSEntity getTable() {
        return tableCombo.getSelectedItem() instanceof Choice<?> choice ? (DBSEntity) choice.object() : null;
    }

    /**
     * Chooses a container (Object Explorer selection, Swap): its connection, then its database and schema.
     *
     * @param table the name of the table to choose in it
     */
    void select(@NotNull DBSObjectContainer container, @Nullable String table) {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            return;
        }
        updating = true;
        try {
            connectionCombo.setSelectedItem(dataSource.getContainer());
        } finally {
            updating = false;
        }
        preferredTable = table;
        loadConnection(dataSource.getContainer(), container);
        preferredTable = null;
    }

    /**
     * Reads the chosen table again when its connection was closed or opened anew since.
     */
    void refresh() {
        DBSObjectContainer container = getContainer();
        DBSEntity table = getTable();
        DBPDataSource dataSource = container == null ? null : container.getDataSource();
        if (table != null && dataSource != null
            && (!dataSource.getContainer().isConnected() || dataSource.getContainer().getDataSource() != dataSource)) {
            select(container, table.getName());
        }
    }

    /**
     * Connects if needed and lists the connection's databases (or schemas).
     *
     * @param preferred container to choose, or null for the connection's defaults
     */
    private void loadConnection(@Nullable DBPDataSourceContainer connection, @Nullable DBSObjectContainer preferred) {
        changed.run();
        root = null;
        setChoices(databaseCombo, List.of(), null);
        setChoices(schemaCombo, List.of(), null);
        setTables(List.of());
        if (connection == null) {
            return;
        }
        Level level;
        try {
            level = ProgressDialog.runTask(CompareMessages.compare_progress_read, monitor -> readRoot(monitor, connection));
        } catch (DBException e) {
            errorHandler.accept(NLS.bind(CompareMessages.compare_read_failed, connection.getName()), e);
            return;
        }
        root = level.parent();
        if (level.choices() == null) {
            loadTables();
            return;
        }
        DBSObjectContainer preferredCatalog = getSelfOrParent(DBSCatalog.class, preferred);
        DBSObjectContainer preferredSchema = getSelfOrParent(DBSSchema.class, preferred);
        if (level.catalogs()) {
            DBSObjectContainer chosen = setChoices(databaseCombo, level.choices(),
                preferredCatalog != null ? preferredCatalog.getName() : level.defaultName());
            if (chosen != null) {
                loadSchemas(chosen, preferredSchema);
            }
        } else {
            setChoices(schemaCombo, level.choices(), preferredSchema != null ? preferredSchema.getName() : level.defaultName());
            loadTables();
        }
    }

    private void loadSchemas(@NotNull DBSObjectContainer database, @Nullable DBSObjectContainer preferred) {
        changed.run();
        setChoices(schemaCombo, List.of(), null);
        setTables(List.of());
        Level level;
        try {
            level = ProgressDialog.runTask(CompareMessages.compare_progress_read, monitor -> readLevel(monitor, database));
        } catch (DBException e) {
            errorHandler.accept(NLS.bind(CompareMessages.compare_read_failed, database.getName()), e);
            return;
        }
        if (level.choices() != null) {
            setChoices(schemaCombo, level.choices(), preferred != null ? preferred.getName() : level.defaultName());
        }
        loadTables();
    }

    private void loadTables() {
        if (!withTables) {
            return;
        }
        setTables(List.of());
        DBSObjectContainer container = getContainer();
        if (container == null) {
            return;
        }
        try {
            setTables(ProgressDialog.runTask(CompareMessages.compare_progress_tables, monitor -> readTables(monitor, container)));
        } catch (DBException e) {
            errorHandler.accept(NLS.bind(CompareMessages.compare_read_failed, container.getName()), e);
        }
    }

    private void setTables(@NotNull List<DBSEntity> tables) {
        DBSEntity otherTable = otherSide == null ? null : otherSide.getTable();
        String name = preferredTable != null ? preferredTable : otherTable == null ? null : otherTable.getName();
        updating = true;
        try {
            tableCombo.removeAllItems();
            if (!tables.isEmpty()) {
                tableCombo.addItem(null);
            }
            tables.forEach(table -> tableCombo.addItem(new Choice<>(table)));
            tableCombo.setEnabled(!tables.isEmpty());
            selectTable(name);
        } finally {
            updating = false;
        }
        tableChosen();
    }

    private void selectTable(@Nullable String name) {
        Choice<DBSEntity> found = null;
        for (int i = 0; name != null && i < tableCombo.getItemCount(); i++) {
            Choice<DBSEntity> choice = tableCombo.getItemAt(i);
            if (choice != null && choice.toString().equals(name)) {
                found = choice;
                break;
            }
            if (choice != null && found == null && choice.toString().equalsIgnoreCase(name)) {
                found = choice;
            }
        }
        tableCombo.setSelectedItem(found);
    }

    // The other side goes along while it has the same table or none
    private void tableChosen() {
        DBSEntity table = getTable();
        String previous = lastTable;
        lastTable = table == null ? null : table.getName();
        if (table == null || otherSide == null) {
            return;
        }
        DBSEntity otherTable = otherSide.getTable();
        if (otherTable == null || previous != null && otherTable.getName().equalsIgnoreCase(previous)
            && !previous.equalsIgnoreCase(table.getName())) {
            otherSide.follow(table.getName());
        }
    }

    private void follow(@NotNull String name) {
        updating = true;
        try {
            selectTable(name);
            lastTable = getTable() == null ? null : getTable().getName();
        } finally {
            updating = false;
        }
    }

    /**
     * Fills a combo and selects the choice with the name (else the first); a combo without choices is disabled.
     */
    @Nullable
    private DBSObjectContainer setChoices(
        @NotNull JComboBox<Choice<DBSObjectContainer>> combo,
        @NotNull List<DBSObjectContainer> choices,
        @Nullable String selectName
    ) {
        updating = true;
        try {
            combo.removeAllItems();
            Choice<DBSObjectContainer> selected = null;
            for (DBSObjectContainer container : choices) {
                Choice<DBSObjectContainer> choice = new Choice<>(container);
                combo.addItem(choice);
                if (selected == null || !selected.toString().equals(selectName) && container.getName().equals(selectName)) {
                    selected = choice;
                }
            }
            combo.setSelectedItem(selected);
            combo.setEnabled(!choices.isEmpty());
            return selected == null ? null : selected.object();
        } finally {
            updating = false;
        }
    }

    /**
     * The children of a container that are databases or schemas.
     *
     * @param choices     null when the container holds objects itself (no databases or schemas below it)
     * @param catalogs    the choices are databases (catalogs)
     * @param defaultName the connection's default database or schema at this level, or null
     */
    private record Level(
        @NotNull DBSObjectContainer parent,
        @Nullable List<DBSObjectContainer> choices,
        boolean catalogs,
        @Nullable String defaultName
    ) {
    }

    @NotNull
    private static Level readRoot(@NotNull DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer connection) throws DBException {
        if (!connection.isConnected()) {
            DBUtils.initDataSource(monitor, connection, null);
        }
        DBPDataSource dataSource = connection.getDataSource();
        if (!connection.isConnected() || !(dataSource instanceof DBSObjectContainer container)) {
            throw new DBException(NLS.bind(CompareMessages.compare_read_failed, connection.getName()));
        }
        return readLevel(monitor, container);
    }

    @NotNull
    private static Level readLevel(@NotNull DBRProgressMonitor monitor, @NotNull DBSObjectContainer parent) throws DBException {
        Class<? extends DBSObject> childType = parent.getPrimaryChildType(monitor);
        boolean catalogs = childType != null && DBSCatalog.class.isAssignableFrom(childType);
        if (childType == null || !catalogs && !DBSSchema.class.isAssignableFrom(childType)) {
            return new Level(parent, null, false, null);
        }
        List<DBSObjectContainer> choices = new ArrayList<>();
        Collection<? extends DBSObject> children = parent.getChildren(monitor);
        for (DBSObject child : CommonUtils.safeCollection(children)) {
            if (child instanceof DBSObjectContainer container && (child instanceof DBSCatalog || child instanceof DBSSchema)
                && !DBUtils.isHiddenObject(child) && !(child instanceof DBPSystemObject system && system.isSystem())) {
                choices.add(container);
            }
        }
        String defaultName = null;
        DBPDataSource dataSource = parent.getDataSource();
        DBCExecutionContext context = dataSource == null ? null : DBUtils.getDefaultContext(dataSource, true);
        DBCExecutionContextDefaults<?, ?> defaults = context == null ? null : context.getContextDefaults();
        if (defaults != null) {
            DBSObject current = catalogs ? defaults.getDefaultCatalog() : defaults.getDefaultSchema();
            defaultName = current == null ? null : current.getName();
        }
        return new Level(parent, choices, catalogs, defaultName);
    }

    @NotNull
    private static List<DBSEntity> readTables(@NotNull DBRProgressMonitor monitor, @NotNull DBSObjectContainer container) throws DBException {
        List<DBSEntity> tables = new ArrayList<>();
        for (DBSDataContainer child : DataTransferObjects.readDataContainers(monitor, container)) {
            if (isTable(child)) {
                tables.add((DBSEntity) child);
            }
        }
        return tables;
    }

    /**
     * Whether the object is a table with rows of its own.
     */
    static boolean isTable(@Nullable DBSObject object) {
        return object instanceof DBSEntity && object instanceof DBSDataContainer && !(object instanceof DBSView)
            && !(object instanceof DBSTable table && table.isView());
    }

    @Nullable
    private static DBSObjectContainer getSelfOrParent(@NotNull Class<? extends DBSObjectContainer> type, @Nullable DBSObject object) {
        if (object == null) {
            return null;
        }
        return type.isInstance(object) ? type.cast(object) : DBUtils.getParentOfType(type, object);
    }
}
