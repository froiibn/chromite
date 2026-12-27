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
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Connection, database, schema and, for a comparison of rows, the table of one side of a comparison
 * ({@link SchemaComparePanel}, {@link DataComparePanel}).
 *
 * 설계: 연결 → 데이터베이스 → 스키마 → 테이블. 모델 계층 구조({@link DBSObjectContainer#getPrimaryChildType})로 단계를 정하므로
 * 카탈로그만 있는 DB(MySQL), 스키마만 있는 DB(Oracle), 둘 다 있는 DB(SQL Server, PostgreSQL), 둘 다 없는 DB(SQLite)를 같은 코드로 다룬다.
 * 연결되지 않은 연결은 고를 때 연결한다(모달 진행 대화상자, 비밀번호 질문 가능). 테이블은 처음에 다른 쪽과 같은 이름을 고르고, 없으면 비워 둔다:
 * 아무 테이블이나 골라 두면 뜻하지 않은 비교를 시작한다. 데이터베이스와 스키마도 같다: 바라는 곳(누른 노드, 바꾸기, 연결의 기본값)이 없으면 목록의
 * 첫 번째를 대신 고르지 않는다. 그곳에 같은 이름의 테이블이 있으면 다른 테이블을 말없이 비교하게 된다. 시스템 데이터베이스와 스키마는 목록에서
 * 빼지만 바라는 곳이면 넣는다: 사용자가 고른 곳이고, Oracle의 SYSTEM처럼 사용자의 테이블이 있을 수 있다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성: 스키마 비교의 고르기를 옮기고 테이블을 더함 (작업 833, docs/chromite/data-compare.md)
 * - 2026-12-27 좁은 창에서는 스키마와 테이블을 다음 줄에 둠: 테이블 칸이 창 밖으로 잘려 고를 수 없었다 (작업 833)
 * - 2026-12-27 누른 테이블이 시스템 스키마에 있으면 목록의 첫 스키마를 골라 같은 이름의 다른 테이블을 비교하던 것을 고침: 바라는 곳은 시스템이라도
 *   목록에 넣고, 찾지 못하면 비워 두고 이유를 알림({@link #getMissing}) (작업 875)
 * - 2026-12-27 스키마 비교의 고르는 칸도 줄어들고 좁은 창에서 두 줄이 됨({@link #foldWhenNarrow}): 이름이 길거나 창이 좁으면 연결 칸과
 *   비교 단추가 창 밖으로 잘렸다 (작업 874)
 * - 2026-12-27 테이블 칸에서 여러 테이블이나 모든 테이블을 고름({@link Tables}): 이름으로 짝짓는 것이라 두 쪽이 늘 같은 것을 고른다 (작업 833)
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

    /**
     * What is compared of a schema.
     *
     * @param names the names of the tables, null for all tables
     */
    record Tables(@Nullable Set<String> names) {
        static final Tables ALL = new Tables(null);

        boolean isOne() {
            return names != null && names.size() == 1;
        }

        @Override
        public String toString() {
            return names == null ? CompareMessages.compare_all_tables : NLS.bind(CompareMessages.compare_several_tables, names.size());
        }
    }

    private final boolean withTables;
    private final Runnable changed;
    private final BiConsumer<String, DBException> errorHandler;
    private final JComboBox<DBPDataSourceContainer> connectionCombo = new JComboBox<>();
    private final JComboBox<Choice<DBSObjectContainer>> databaseCombo = new JComboBox<>();
    private final JComboBox<Choice<DBSObjectContainer>> schemaCombo = new JComboBox<>();
    // A choice, or several tables
    private final JComboBox<Object> tableCombo = new JComboBox<>();
    @Nullable
    private CompareSidePicker otherSide;
    @Nullable
    private DBSObjectContainer root;
    // What to choose when the tables are read next
    @Nullable
    private Tables preferredTables;
    @Nullable
    private String lastTable;
    @Nullable
    private String missing;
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
        setRenderer(databaseCombo, Choice::toString, CompareMessages.compare_choose_database, databaseCombo::isEnabled);
        setRenderer(schemaCombo, Choice::toString, CompareMessages.compare_choose_schema, schemaCombo::isEnabled);
        setRenderer(tableCombo, Object::toString, CompareMessages.compare_choose_table, tableCombo::isEnabled);
        for (JComboBox<?> combo : List.of(connectionCombo, databaseCombo, schemaCombo, tableCombo)) {
            combo.setPreferredSize(new Dimension(UIScale.scale(170), combo.getPreferredSize().height));
            // Up to four of them in a row: names get cut
            combo.setMinimumSize(new Dimension(UIScale.scale(combo == tableCombo ? 90 : 50), combo.getPreferredSize().height));
            combo.addActionListener(e -> combo.setToolTipText(getName(combo.getSelectedItem())));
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
            change();
            if (!updating) {
                loadTables();
            }
        });
        tableCombo.addActionListener(e -> {
            if (!updating) {
                change();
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

    /**
     * Fills the form of both sides, and again whenever the tab gets narrower or wider than a width.
     *
     * @param fillForm its argument is whether the form is folded: {@link #addRow} takes two lines for a side
     */
    static void foldWhenNarrow(@NotNull JComponent tab, int minWideWidth, @NotNull Consumer<Boolean> fillForm) {
        fillForm.accept(false);
        tab.addComponentListener(new ComponentAdapter() {
            private boolean folded;

            @Override
            public void componentResized(ComponentEvent e) {
                if (folded != tab.getWidth() < UIScale.scale(minWideWidth)) {
                    folded = !folded;
                    fillForm.accept(folded);
                }
            }
        });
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
        constraints.gridx++;
        form.add(new JLabel(CompareMessages.compare_label_database), constraints);
        addCombo(form, databaseCombo, constraints, 1);
        if (folded) {
            constraints.gridx = -1;
            constraints.gridy++;
            // Apart from the other side
            constraints.insets.bottom = UIScale.scale(8);
        }
        constraints.gridx++;
        form.add(new JLabel(CompareMessages.compare_label_schema), constraints);
        if (folded && !withTables) {
            constraints.gridwidth = GridBagConstraints.REMAINDER;
        }
        addCombo(form, schemaCombo, constraints, 1);
        if (withTables) {
            // The names of tables are the longest
            constraints.gridx++;
            form.add(new JLabel(CompareMessages.compare_label_table), constraints);
            addCombo(form, tableCombo, constraints, folded ? 1 : 4);
        }
    }

    private void addCombo(@NotNull JPanel form, @NotNull JComboBox<?> combo, @NotNull GridBagConstraints constraints, int weight) {
        constraints.gridx++;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.weightx = weight;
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
     * What is chosen of the tables, null for nothing.
     */
    @Nullable
    Tables getSelection() {
        DBSEntity table = getTable();
        return table != null ? new Tables(Set.of(table.getName())) : tableCombo.getSelectedItem() instanceof Tables tables ? tables : null;
    }

    /**
     * The chosen tables that this side has. A name that is not there stands for the one that differs in case only.
     */
    @NotNull
    List<DBSEntity> getTables() {
        Tables selection = getSelection();
        List<DBSEntity> tables = new ArrayList<>();
        for (int i = 0; selection != null && i < tableCombo.getItemCount(); i++) {
            if (tableCombo.getItemAt(i) instanceof Choice<?> choice) {
                tables.add((DBSEntity) choice.object());
            }
        }
        if (selection == null || selection.names() == null) {
            return tables;
        }
        List<String> others = new ArrayList<>(selection.names());
        tables.forEach(table -> others.remove(table.getName()));
        return tables.stream().filter(table -> selection.names().contains(table.getName())
            || others.stream().anyMatch(table.getName()::equalsIgnoreCase)).toList();
    }

    /**
     * What was asked for but is not there, so that nothing is chosen in its place.
     */
    @Nullable
    String getMissing() {
        return missing;
    }

    private void change() {
        missing = null;
        changed.run();
    }

    private void setMissing(@NotNull String name, @NotNull String place) {
        missing = NLS.bind(CompareMessages.compare_missing, name, place);
        changed.run();
    }

    /**
     * Chooses a container (Object Explorer selection, Swap): its connection, then its database and schema.
     * Nothing is chosen in place of what is not found.
     *
     * @param tables what to choose in it
     */
    void select(@NotNull DBSObjectContainer container, @Nullable Tables tables) {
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
        preferredTables = tables;
        loadConnection(dataSource.getContainer(), container);
        preferredTables = null;
    }

    /**
     * Reads the chosen tables again when its connection was closed or opened anew since.
     */
    void refresh() {
        DBSObjectContainer container = getContainer();
        Tables tables = getSelection();
        DBPDataSource dataSource = container == null ? null : container.getDataSource();
        if (tables != null && dataSource != null
            && (!dataSource.getContainer().isConnected() || dataSource.getContainer().getDataSource() != dataSource)) {
            select(container, tables);
        }
    }

    /**
     * Connects if needed and lists the connection's databases (or schemas).
     *
     * @param preferred container to choose, or null for the connection's defaults
     */
    private void loadConnection(@Nullable DBPDataSourceContainer connection, @Nullable DBSObjectContainer preferred) {
        change();
        root = null;
        setChoices(databaseCombo, List.of(), null);
        setChoices(schemaCombo, List.of(), null);
        setTables(List.of());
        if (connection == null) {
            return;
        }
        Level level;
        try {
            level = ProgressDialog.runTask(CompareMessages.compare_progress_read, monitor -> readRoot(monitor, connection, preferred));
        } catch (DBException e) {
            errorHandler.accept(NLS.bind(CompareMessages.compare_read_failed, connection.getName()), e);
            return;
        }
        root = level.parent();
        if (level.choices() == null) {
            loadTables();
            return;
        }
        if (level.catalogs()) {
            setChoices(databaseCombo, level.choices(), level.selected());
            if (level.selected() != null) {
                loadSchemas(level.selected(), preferred);
            }
        } else {
            setChoices(schemaCombo, level.choices(), level.selected());
            loadTables();
        }
        if (level.missing() != null) {
            setMissing(level.missing(), connection.getName());
        }
    }

    private void loadSchemas(@NotNull DBSObjectContainer database, @Nullable DBSObjectContainer preferred) {
        change();
        setChoices(schemaCombo, List.of(), null);
        setTables(List.of());
        Level level;
        try {
            level = ProgressDialog.runTask(CompareMessages.compare_progress_read, monitor -> readLevel(monitor, database, preferred));
        } catch (DBException e) {
            errorHandler.accept(NLS.bind(CompareMessages.compare_read_failed, database.getName()), e);
            return;
        }
        if (level.choices() != null) {
            setChoices(schemaCombo, level.choices(), level.selected());
        }
        loadTables();
        if (level.missing() != null) {
            setMissing(level.missing(), database.getName());
        }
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
            return;
        }
        if (preferredTables != null && getSelection() == null) {
            setMissing(preferredTables.isOne() ? preferredTables.names().iterator().next() : preferredTables.toString(), container.getName());
        }
    }

    private void setTables(@NotNull List<DBSEntity> tables) {
        Tables wanted = preferredTables != null ? preferredTables : otherSide == null ? null : otherSide.getSelection();
        updating = true;
        try {
            tableCombo.removeAllItems();
            if (!tables.isEmpty()) {
                tableCombo.addItem(null);
                tableCombo.addItem(Tables.ALL);
            }
            tables.forEach(table -> tableCombo.addItem(new Choice<>(table)));
            tableCombo.setEnabled(!tables.isEmpty());
            selectTables(wanted, preferredTables != null);
        } finally {
            updating = false;
        }
        tableChosen();
    }

    /**
     * @param exact the very table is wanted, not the one with the same name on another server. Of several, those that are
     *              not there are found by the comparison: the other side may have them
     */
    private void selectTables(@Nullable Tables tables, boolean exact) {
        Object found = null;
        if (tables != null && tables.isOne()) {
            String name = tables.names().iterator().next();
            for (int i = 0; i < tableCombo.getItemCount(); i++) {
                if (tableCombo.getItemAt(i) instanceof Choice<?> choice) {
                    if (choice.toString().equals(name)) {
                        found = choice;
                        break;
                    }
                    if (!exact && found == null && choice.toString().equalsIgnoreCase(name)) {
                        found = choice;
                    }
                }
            }
        } else if (tables != null && tableCombo.isEnabled()) {
            found = tables;
            if (((DefaultComboBoxModel<Object>) tableCombo.getModel()).getIndexOf(tables) < 0) {
                // After all tables
                tableCombo.insertItemAt(tables, 2);
            }
        }
        tableCombo.setSelectedItem(found);
    }

    // The other side goes along while it has the same table or none; not when its own table was not found. Several tables are
    // paired by their names: both sides have the same ones
    private void tableChosen() {
        DBSEntity table = getTable();
        Tables selection = getSelection();
        String previous = lastTable;
        lastTable = table == null ? null : table.getName();
        if (selection == null || otherSide == null || otherSide.missing != null) {
            return;
        }
        if (table == null) {
            if (!selection.equals(otherSide.getSelection())) {
                otherSide.follow(selection);
            }
            return;
        }
        DBSEntity otherTable = otherSide.getTable();
        if (otherTable == null || previous != null && otherTable.getName().equalsIgnoreCase(previous)
            && !previous.equalsIgnoreCase(table.getName())) {
            otherSide.follow(selection);
        }
    }

    private void follow(@NotNull Tables tables) {
        updating = true;
        try {
            selectTables(tables, false);
            lastTable = getTable() == null ? null : getTable().getName();
        } finally {
            updating = false;
        }
    }

    /**
     * Fills a combo; a combo without choices is disabled.
     */
    private void setChoices(
        @NotNull JComboBox<Choice<DBSObjectContainer>> combo,
        @NotNull List<DBSObjectContainer> choices,
        @Nullable DBSObjectContainer selected
    ) {
        updating = true;
        try {
            combo.removeAllItems();
            choices.forEach(container -> combo.addItem(new Choice<>(container)));
            combo.setSelectedItem(selected == null ? null : new Choice<>(selected));
            combo.setEnabled(!choices.isEmpty());
        } finally {
            updating = false;
        }
    }

    /**
     * The children of a container that are databases or schemas.
     *
     * @param choices  null when the container holds objects itself (no databases or schemas below it)
     * @param catalogs the choices are databases (catalogs)
     * @param selected the preferred choice, else the connection's default one, else the only one
     * @param missing  the name of the preferred choice when it is not there
     */
    private record Level(
        @NotNull DBSObjectContainer parent,
        @Nullable List<DBSObjectContainer> choices,
        boolean catalogs,
        @Nullable DBSObjectContainer selected,
        @Nullable String missing
    ) {
    }

    @NotNull
    private static Level readRoot(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSourceContainer connection,
        @Nullable DBSObjectContainer preferred
    ) throws DBException {
        if (!connection.isConnected()) {
            DBUtils.initDataSource(monitor, connection, null);
        }
        DBPDataSource dataSource = connection.getDataSource();
        if (!connection.isConnected() || !(dataSource instanceof DBSObjectContainer container)) {
            throw new DBException(NLS.bind(CompareMessages.compare_read_failed, connection.getName()));
        }
        return readLevel(monitor, container, preferred);
    }

    @NotNull
    private static Level readLevel(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer parent,
        @Nullable DBSObjectContainer preferred
    ) throws DBException {
        Class<? extends DBSObject> childType = parent.getPrimaryChildType(monitor);
        boolean catalogs = childType != null && DBSCatalog.class.isAssignableFrom(childType);
        if (childType == null || !catalogs && !DBSSchema.class.isAssignableFrom(childType)) {
            return new Level(parent, null, false, null, null);
        }
        DBSObjectContainer preferredChoice = getSelfOrParent(catalogs ? DBSCatalog.class : DBSSchema.class, preferred);
        String name = preferredChoice != null ? preferredChoice.getName() : getDefaultName(parent, catalogs);
        List<DBSObjectContainer> choices = new ArrayList<>();
        DBSObjectContainer selected = null;
        Collection<? extends DBSObject> children = parent.getChildren(monitor);
        for (DBSObject child : CommonUtils.safeCollection(children)) {
            if (!(child instanceof DBSObjectContainer container) || !(child instanceof DBSCatalog || child instanceof DBSSchema)) {
                continue;
            }
            if (selected == null && child.getName().equals(name)) {
                selected = container;
                choices.add(container);
            } else if (!DBUtils.isHiddenObject(child) && !(child instanceof DBPSystemObject system && system.isSystem())) {
                choices.add(container);
            }
        }
        if (selected == null && preferredChoice == null && choices.size() == 1) {
            selected = choices.getFirst();
        }
        return new Level(parent, choices, catalogs, selected, selected == null && preferredChoice != null ? name : null);
    }

    /**
     * The name of the connection's default database or schema.
     */
    @Nullable
    private static String getDefaultName(@NotNull DBSObjectContainer parent, boolean catalogs) {
        DBPDataSource dataSource = parent.getDataSource();
        DBCExecutionContext context = dataSource == null ? null : DBUtils.getDefaultContext(dataSource, true);
        DBCExecutionContextDefaults<?, ?> defaults = context == null ? null : context.getContextDefaults();
        if (defaults == null) {
            return null;
        }
        DBSObject current = catalogs ? defaults.getDefaultCatalog() : defaults.getDefaultSchema();
        return current == null ? null : current.getName();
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
