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

import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.NavigatorMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPDataSourceFolder;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.connection.DBPCompanyPolicy;
import com.seizia.chromite.model.navigator.DBNDataSource;
import com.seizia.chromite.model.navigator.DBNLocalFolder;
import com.seizia.chromite.model.navigator.DBNModel;
import com.seizia.chromite.model.navigator.DBNProject;
import com.seizia.chromite.model.navigator.DBNProjectDatabases;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.AlphanumericComparator;

import javax.swing.*;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Registered Servers의 서버 그룹·서버 명령: 그룹 만들기·이름 바꾸기·삭제, 서버와 그룹 옮기기, 정렬, Object Explorer의 서버 고르기.
 *
 * 설계: 서버 그룹은 DBeaver 연결 폴더({@link DBPDataSourceFolder}, 중첩 가능)이고 서버는 연결({@link DBPDataSourceContainer})이다.
 * 새 저장 형식 없이 SWT 탐색기의 폴더 명령과 같은 모델 API를 같은 순서로 부른다. 바꾼 뒤에는 SWT처럼
 * {@link DBNModel#updateConfigAndRefreshDatabases}로 연결 설정 파일을 저장하고(flushConfig) 탐색기 모델에 알린다(연결 목록 STRUCT_REFRESH).
 * <ul>
 *     <li>그룹 만들기: {@code NavigatorHandlerLocalFolderCreate.createFolder}(ui.navigator, 89–99행)처럼 {@code addFolder} 뒤 저장.</li>
 *     <li>그룹 이름 바꾸기·그룹 옮기기: {@link DBNLocalFolder#rename}, {@link DBNLocalFolder#dropNodes}처럼
 *     {@code DBPDataSourceRegistry.moveFolder}(폴더 경로를 바꿈).</li>
 *     <li>그룹 삭제: {@code NavigatorObjectsDeleter.deleteLocalFolder}(ui.navigator, 234–237행)처럼 {@code removeFolder(folder, false)}.
 *     {@code DataSourceRegistry.removeFolderContents}(registry, 349–368행)에 따라 하위 그룹은 모두 지워지고, 그 안의 서버는 모두
 *     지운 그룹의 상위 그룹(맨 위 그룹이면 최상위)으로 옮겨진다. 서버(연결)는 지우지 않는다. 확인 질문에 이 결과를 적는다.</li>
 *     <li>서버 옮기기: {@link DBNDataSource#moveToFolder}(분산 모드면 그 자리에서 저장).</li>
 *     <li>그룹 이름: 비어 있으면 안 되고, 모델의 자원 이름 규칙({@link GeneralUtils#validateResourceNameUnconditionally}: 경로 구분자 / 등
 *     금지)을 따른다. 같은 상위 그룹에 같은 이름이 있으면 경로가 겹쳐 하나로 합쳐지므로 막는다.</li>
 *     <li>정렬: 이름의 자연 정렬({@link AlphanumericComparator}, 대소문자 무시)로 "01. DEV", "02. QAS", "10. ..." 순이 된다.
 *     DBeaver 탐색기의 이름 정렬({@code DBNUtils.NodeNameComparator})과 같은 비교기다.</li>
 * </ul>
 * EDT에서 부른다(레지스트리 변경은 메모리와 설정 파일만 건드린다).
 *
 * 변경 이력:
 * - 2026-11-06 Registered Servers: 최초 작성 (docs/chromite/swing-registered-servers.md)
 * - 2026-11-06 화면 문구를 CoreMessages로 옮김(OS 언어를 따름)
 * - 2026-11-07 오류 문구를 {@link ErrorText}로 만듦(클래스 이름이 화면에 나오지 않게, docs/chromite/swing-frontend.md "오류 문구")
 * - 2026-11-07 {@link #updateConfig}를 패키지 안에 엶: 연결 가져오기가 가져온 그룹을 탐색기에 알린다 (docs/chromite/connection-transfer.md)
 * - 2026-11-08 그룹 삭제 확인은 삭제 / 취소 단추(취소가 기본) (docs/chromite/swing-frontend.md "실행 확인의 기본 단추")
 * - 2026-11-11 새 그룹 대화상자에서 위치(최상위 / 고른 그룹 안)를 고름: 트리는 늘 무언가가 골라져 있어 최상위 그룹을 만들 길이 없었다
 *   (앱 변경 #47, docs/chromite/swing-registered-servers.md "최상위 그룹 만들기")
 * - 2026-12-26 회사가 주는 연결이 있는 그룹은 옮기거나 지우거나 이름을 바꾸지 않음 (작업 740, docs/chromite/company-policy.md "회사가 주는 연결")
 * - 2026-12-29 새 그룹의 이름과 위치만 묻는 {@link #askNewGroup}과 경로를 트리 순서로 놓는 {@link #sortPaths}: 연결 가져오기가 아직 없는 그룹을
 *   고르고, 그룹은 가져올 때 만든다. 이름 확인은 그룹 객체 대신 경로로 한다 (작업 1162, docs/chromite/connection-transfer.md)
 */
final class RegisteredServerCommands {

    /**
     * Natural order of names ("2" before "10"), ignoring case.
     */
    static final Comparator<String> NAME_ORDER = AlphanumericComparator.getInstance()::compareIgnoreCase;

    private RegisteredServerCommands() {
    }

    /**
     * The groups directly in a group (or the top-level groups), in name order.
     */
    @NotNull
    static List<DBPDataSourceFolder> getGroups(@NotNull DBPDataSourceRegistry registry, @Nullable DBPDataSourceFolder parent) {
        List<DBPDataSourceFolder> groups = new ArrayList<>();
        for (DBPDataSourceFolder folder : registry.getAllFolders()) {
            if (folder.getParent() == parent) {
                groups.add(folder);
            }
        }
        groups.sort(Comparator.comparing(DBPDataSourceFolder::getName, NAME_ORDER));
        return groups;
    }

    /**
     * The servers directly in a group (or at the top level), in name order; hidden connections are left out as in the navigator.
     */
    @NotNull
    static List<DBPDataSourceContainer> getServers(@NotNull DBPDataSourceRegistry registry, @Nullable DBPDataSourceFolder folder) {
        List<DBPDataSourceContainer> servers = new ArrayList<>();
        for (DBPDataSourceContainer container : registry.getDataSources()) {
            if (container.getFolder() == folder && !container.isHidden()) {
                servers.add(container);
            }
        }
        servers.sort(Comparator.comparing(DBPDataSourceContainer::getName, NAME_ORDER));
        return servers;
    }

    /**
     * Whether the group or one of its subgroups has a connection of the company policy, which stays in the group the policy
     * gives: the group is not renamed, moved or deleted.
     */
    static boolean hasPolicyServer(@NotNull DBPDataSourceFolder folder) {
        List<DBPDataSourceContainer> servers = new ArrayList<>();
        collectServers(folder.getDataSourceRegistry(), folder, servers);
        return servers.stream().anyMatch(DBPCompanyPolicy::isPolicyConnection);
    }

    /**
     * New Server Group: asks for a name and adds the group.
     *
     * @param parentGroup    the group to create it in (null: the top level)
     * @param chooseLocation with a parent group, the dialog also offers the top level (the parent group is the default):
     *                       the tool bar command works on the selection, and the tree always has one once a row was clicked
     * @return the new group, or null if canceled or failed
     */
    @Nullable
    static DBPDataSourceFolder newGroup(
        @NotNull Component parent,
        @NotNull DBPDataSourceRegistry registry,
        @Nullable DBPDataSourceFolder parentGroup,
        boolean chooseLocation
    ) {
        String path = askNewGroup(parent, getGroupPaths(registry), parentGroup == null ? null : parentGroup.getFolderPath(), chooseLocation);
        if (path == null) {
            return null;
        }
        DBPDataSourceFolder folder = registry.addFolder(getParentPath(path) == null ? null : parentGroup, getGroupName(path));
        updateConfig(registry);
        return folder;
    }

    /**
     * The New Server Group dialog without making the group.
     *
     * @param groupPaths the groups there are
     * @param parentPath the group to create it in (null: the top level); see {@link #newGroup} for {@code chooseLocation}
     * @return the path of the new group, or null if canceled
     */
    @Nullable
    static String askNewGroup(
        @NotNull Component parent,
        @NotNull Collection<String> groupPaths,
        @Nullable String parentPath,
        boolean chooseLocation
    ) {
        if (chooseLocation && parentPath != null) {
            return askNewGroupAndLocation(parent, groupPaths, parentPath);
        }
        String name = askGroupName(parent, CoreMessages.servers_new_group_title,
            parentPath == null ? CoreMessages.servers_group_name : NLS.bind(CoreMessages.servers_group_name_in, getGroupName(parentPath)),
            "", groupPaths, parentPath);
        return name == null ? null : getPath(parentPath, name);
    }

    @NotNull
    static List<String> getGroupPaths(@NotNull DBPDataSourceRegistry registry) {
        List<String> paths = new ArrayList<>();
        for (DBPDataSourceFolder folder : registry.getAllFolders()) {
            paths.add(folder.getFolderPath());
        }
        return paths;
    }

    /**
     * Group paths in the order of the tree: each group before its subgroups, the groups of one level in name order.
     *
     * @param paths with the path of every upper group
     */
    @NotNull
    static List<String> sortPaths(@NotNull Collection<String> paths) {
        Map<String, List<String>> children = new HashMap<>();
        for (String path : paths) {
            children.computeIfAbsent(getParentPath(path), key -> new ArrayList<>()).add(path);
        }
        List<String> result = new ArrayList<>();
        addSubgroups(null, children, result);
        return result;
    }

    private static void addSubgroups(@Nullable String parentPath, @NotNull Map<String, List<String>> children, @NotNull List<String> result) {
        List<String> paths = children.getOrDefault(parentPath, new ArrayList<>());
        paths.sort(Comparator.comparing(RegisteredServerCommands::getGroupName, NAME_ORDER));
        for (String path : paths) {
            result.add(path);
            addSubgroups(path, children, result);
        }
    }

    @NotNull
    static String getGroupName(@NotNull String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    @Nullable
    static String getParentPath(@NotNull String path) {
        int separator = path.lastIndexOf('/');
        return separator < 0 ? null : path.substring(0, separator);
    }

    @NotNull
    private static String getPath(@Nullable String parentPath, @NotNull String name) {
        return parentPath == null ? name : parentPath + "/" + name; //$NON-NLS-1$
    }

    static void renameGroup(@NotNull Component parent, @NotNull DBPDataSourceFolder folder) {
        if (hasPolicyServer(folder)) {
            return;
        }
        DBPDataSourceRegistry registry = folder.getDataSourceRegistry();
        String name = askGroupName(parent, CoreMessages.servers_rename_group_title, CoreMessages.servers_new_name, folder.getName(), getGroupPaths(registry),
            folder.getParent() == null ? null : folder.getParent().getFolderPath());
        if (name == null || name.equals(folder.getName())) {
            return;
        }
        DBNLocalFolder node = getFolderNode(folder);
        try {
            if (node != null) {
                // Moves the folder path and saves the configuration (DBNLocalFolder.rename)
                node.rename(new VoidProgressMonitor(), name);
            }
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(CoreMessages.servers_rename_group_title, NLS.bind(CoreMessages.servers_cant_rename_group, folder.getName()), e);
        }
    }

    /**
     * Asks for confirmation (saying where the servers go) and deletes a group with its subgroups; the servers are kept.
     */
    static void deleteGroup(@NotNull Component parent, @NotNull DBPDataSourceFolder folder) {
        if (hasPolicyServer(folder)) {
            return;
        }
        int servers = countServers(folder);
        int subgroups = countSubgroups(folder);
        String target = folder.getParent() == null ? CoreMessages.servers_target_top_level
            : NLS.bind(CoreMessages.servers_target_group, folder.getParent().getName());
        StringBuilder message = new StringBuilder(NLS.bind(CoreMessages.servers_delete_group_question, folder.getName()));
        if (subgroups > 0) {
            message.append("\n\n").append(NLS.bind(subgroups == 1 ? CoreMessages.servers_delete_subgroup : CoreMessages.servers_delete_subgroups, subgroups)); //$NON-NLS-1$
        }
        if (servers > 0) {
            // One whole sentence per case (one or more servers, with or without subgroups) so that translations can
            // order the words freely; only the target (the top level or a group name) is passed in
            String serversMessage = servers == 1
                ? (subgroups > 0 ? CoreMessages.servers_delete_server_moves_sub : CoreMessages.servers_delete_server_moves)
                : (subgroups > 0 ? CoreMessages.servers_delete_servers_move_sub : CoreMessages.servers_delete_servers_move);
            message.append(subgroups > 0 ? "\n" : "\n\n").append(NLS.bind(serversMessage, target, servers)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (!SwingPlatformUI.confirmChange(getWindow(parent), message.toString(), CoreMessages.servers_delete_group_title,
            NavigatorMessages.navigator_delete_button, JOptionPane.WARNING_MESSAGE)) {
            return;
        }
        DBPDataSourceRegistry registry = folder.getDataSourceRegistry();
        registry.removeFolder(folder, false);
        updateConfig(registry);
    }

    /**
     * Moves a server to a group (null: the top level).
     */
    static void moveServer(@NotNull DBPDataSourceContainer container, @Nullable DBPDataSourceFolder folder) {
        if (container.getFolder() == folder) {
            return;
        }
        DBNProjectDatabases databases = getDatabasesNode(container.getRegistry());
        DBNDataSource node = databases == null ? null : databases.getDataSource(container);
        if (node != null) {
            node.moveToFolder(container.getProject(), folder);
        } else {
            container.setFolder(folder);
        }
        updateConfig(container.getRegistry());
    }

    /**
     * True if a group may be moved into another group (null: the top level): not into itself or one of its subgroups, and
     * not a group with a connection of the company policy.
     */
    static boolean canMoveGroup(@NotNull DBPDataSourceFolder folder, @Nullable DBPDataSourceFolder target) {
        return folder.getParent() != target && (target == null || folder.canMoveTo(target)) && !hasPolicyServer(folder);
    }

    /**
     * Moves a group with its contents into another group (null: the top level).
     */
    static void moveGroup(@NotNull Component parent, @NotNull DBPDataSourceFolder folder, @Nullable DBPDataSourceFolder target) {
        if (!canMoveGroup(folder, target)) {
            return;
        }
        DBPDataSourceRegistry registry = folder.getDataSourceRegistry();
        if (findGroup(registry, target, folder.getName()) != null) {
            JOptionPane.showMessageDialog(getWindow(parent),
                target == null ? NLS.bind(CoreMessages.servers_top_level_has_group, folder.getName())
                    : NLS.bind(CoreMessages.servers_group_has_group, target.getName(), folder.getName()),
                CoreMessages.servers_move_group_title, JOptionPane.WARNING_MESSAGE);
            return;
        }
        String newPath = target == null ? folder.getName() : target.getFolderPath() + "/" + folder.getName(); //$NON-NLS-1$
        try {
            registry.moveFolder(folder.getFolderPath(), newPath);
        } catch (DBException e) {
            DBWorkbench.getPlatformUI().showError(CoreMessages.servers_move_group_title, NLS.bind(CoreMessages.servers_cant_move_group, folder.getName()), e);
            return;
        }
        updateConfig(registry);
    }

    /**
     * Object Explorer "Connect": the server to open, chosen among the registered servers (shown with their group path).
     *
     * @return the chosen server, or null if canceled or there is none
     */
    @Nullable
    static DBPDataSourceContainer chooseServer(@NotNull Component parent, @NotNull DBPDataSourceRegistry registry) {
        List<DBPDataSourceContainer> servers = new ArrayList<>();
        collectServers(registry, null, servers);
        if (servers.isEmpty()) {
            JOptionPane.showMessageDialog(getWindow(parent), CoreMessages.servers_none_registered,
                CoreMessages.servers_connect_title, JOptionPane.INFORMATION_MESSAGE);
            return null;
        }
        JComboBox<DBPDataSourceContainer> combo = new JComboBox<>(servers.toArray(new DBPDataSourceContainer[0]));
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof DBPDataSourceContainer container) {
                    setText(getDisplayPath(container));
                    setIcon(NodeIcons.getDataSourceIcon(container));
                }
                return this;
            }
        });
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(new JLabel(CoreMessages.servers_server), BorderLayout.NORTH);
        panel.add(combo, BorderLayout.CENTER);
        int answer = JOptionPane.showConfirmDialog(getWindow(parent), panel, CoreMessages.servers_connect_title,
            JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return answer == JOptionPane.OK_OPTION ? (DBPDataSourceContainer) combo.getSelectedItem() : null;
    }

    /**
     * "Group / Subgroup / Server" (the server name alone at the top level).
     */
    @NotNull
    static String getDisplayPath(@NotNull DBPDataSourceContainer container) {
        DBPDataSourceFolder folder = container.getFolder();
        return folder == null ? container.getName() : folder.getFolderPath().replace("/", " / ") + " / " + container.getName(); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /**
     * The navigator node of a connection (rename uses it, as in Object Explorer).
     */
    @Nullable
    static DBNDataSource getServerNode(@NotNull DBPDataSourceContainer container) {
        DBNProjectDatabases databases = getDatabasesNode(container.getRegistry());
        return databases == null ? null : databases.getDataSource(container);
    }

    @Nullable
    private static DBNLocalFolder getFolderNode(@NotNull DBPDataSourceFolder folder) {
        DBNProjectDatabases databases = getDatabasesNode(folder.getDataSourceRegistry());
        return databases == null ? null : databases.getFolderNode(folder);
    }

    @Nullable
    private static DBNProjectDatabases getDatabasesNode(@NotNull DBPDataSourceRegistry registry) {
        DBNProject projectNode = DBWorkbench.getPlatform().getNavigatorModel().getRoot().getProjectNode(registry.getProject());
        return projectNode == null ? null : projectNode.getDatabases();
    }

    /**
     * Saves the connection configuration and tells the navigator model (DBNModel.updateConfigAndRefreshDatabases).
     */
    static void updateConfig(@NotNull DBPDataSourceRegistry registry) {
        DBNProjectDatabases databases = getDatabasesNode(registry);
        if (databases != null) {
            DBNModel.updateConfigAndRefreshDatabases(databases);
        } else {
            registry.flushConfig();
        }
    }

    private static void collectServers(@NotNull DBPDataSourceRegistry registry, @Nullable DBPDataSourceFolder folder, @NotNull List<DBPDataSourceContainer> result) {
        for (DBPDataSourceFolder group : getGroups(registry, folder)) {
            collectServers(registry, group, result);
        }
        result.addAll(getServers(registry, folder));
    }

    private static int countServers(@NotNull DBPDataSourceFolder folder) {
        List<DBPDataSourceContainer> servers = new ArrayList<>();
        collectServers(folder.getDataSourceRegistry(), folder, servers);
        return servers.size();
    }

    private static int countSubgroups(@NotNull DBPDataSourceFolder folder) {
        int count = 0;
        for (DBPDataSourceFolder child : folder.getChildren()) {
            count += 1 + countSubgroups(child);
        }
        return count;
    }

    @Nullable
    private static DBPDataSourceFolder findGroup(@NotNull DBPDataSourceRegistry registry, @Nullable DBPDataSourceFolder parent, @NotNull String name) {
        for (DBPDataSourceFolder group : getGroups(registry, parent)) {
            if (group.getName().equalsIgnoreCase(name)) {
                return group;
            }
        }
        return null;
    }

    /**
     * New Server Group with a location: the name and either the top level or {@code parentPath}, asked until the name
     * is valid and not used at the chosen location.
     *
     * @return the path of the new group, or null if canceled
     */
    @Nullable
    private static String askNewGroupAndLocation(
        @NotNull Component parent,
        @NotNull Collection<String> groupPaths,
        @NotNull String parentPath
    ) {
        JTextField nameField = new JTextField(24);
        JRadioButton topLevelRadio = new JRadioButton(CoreMessages.servers_location_top);
        JRadioButton inGroupRadio = new JRadioButton(NLS.bind(CoreMessages.servers_location_in, getGroupName(parentPath)), true);
        ButtonGroup locationGroup = new ButtonGroup();
        locationGroup.add(topLevelRadio);
        locationGroup.add(inGroupRadio);
        JPanel locationPanel = new JPanel(new GridLayout(0, 1));
        locationPanel.add(topLevelRadio);
        locationPanel.add(inGroupRadio);
        JPanel form = new JPanel(new GridBagLayout());
        int row = OptionsDialog.addRow(form, 0, CoreMessages.servers_group_name_label, nameField, null);
        OptionsDialog.addRow(form, row, CoreMessages.servers_group_location, locationPanel, null);
        // The option pane focuses its OK button; the name is typed right away
        nameField.addAncestorListener(new AncestorListener() {
            @Override
            public void ancestorAdded(AncestorEvent event) {
                SwingUtilities.invokeLater(nameField::requestFocusInWindow);
            }

            @Override
            public void ancestorRemoved(AncestorEvent event) {
            }

            @Override
            public void ancestorMoved(AncestorEvent event) {
            }
        });
        while (true) {
            if (JOptionPane.showConfirmDialog(getWindow(parent), form, CoreMessages.servers_new_group_title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return null;
            }
            String target = topLevelRadio.isSelected() ? null : parentPath;
            String value = nameField.getText().trim();
            String problem = validateGroupName(groupPaths, target, value, "");
            if (problem == null) {
                return getPath(target, value);
            }
            JOptionPane.showMessageDialog(getWindow(parent), problem, CoreMessages.servers_new_group_title, JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * Asks for a group name until it is valid and not used in the parent group.
     *
     * @return the name, or null if canceled
     */
    @Nullable
    private static String askGroupName(
        @NotNull Component parent,
        @NotNull String title,
        @NotNull String prompt,
        @NotNull String initial,
        @NotNull Collection<String> groupPaths,
        @Nullable String parentPath
    ) {
        String value = initial;
        while (true) {
            Object input = JOptionPane.showInputDialog(getWindow(parent), prompt, title, JOptionPane.PLAIN_MESSAGE, null, null, value);
            if (input == null) {
                return null;
            }
            value = input.toString().trim();
            String problem = validateGroupName(groupPaths, parentPath, value, initial);
            if (problem == null) {
                return value;
            }
            JOptionPane.showMessageDialog(getWindow(parent), problem, title, JOptionPane.WARNING_MESSAGE);
        }
    }

    /**
     * Why a group name can't be used in the parent group, or null: it is empty, breaks the resource name rules, or
     * another group there has it ({@code initial} is the group's current name when renaming).
     */
    @Nullable
    private static String validateGroupName(
        @NotNull Collection<String> groupPaths,
        @Nullable String parentPath,
        @NotNull String value,
        @NotNull String initial
    ) {
        if (value.isEmpty()) {
            return CoreMessages.servers_enter_group_name;
        }
        try {
            GeneralUtils.validateResourceNameUnconditionally(value);
        } catch (DBException e) {
            return ErrorText.describe(e);
        }
        for (String path : groupPaths) {
            String name = getGroupName(path);
            if (Objects.equals(getParentPath(path), parentPath) && name.equalsIgnoreCase(value) && !name.equals(initial)) {
                return NLS.bind(CoreMessages.servers_group_exists, name);
            }
        }
        return null;
    }

    @Nullable
    private static Window getWindow(@NotNull Component component) {
        return component instanceof Window window ? window : SwingUtilities.getWindowAncestor(component);
    }
}
