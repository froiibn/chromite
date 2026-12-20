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

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPHiddenObject;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.app.DBPDataSourceRegistry;
import com.seizia.chromite.model.navigator.DBNDataSource;
import com.seizia.chromite.model.navigator.DBNDatabaseFolder;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.navigator.INavigatorListener;
import com.seizia.chromite.model.navigator.meta.DBXTreeItem;
import com.seizia.chromite.model.navigator.meta.DBXTreeNode;
import com.seizia.chromite.model.preferences.DBPPropertyDescriptor;
import com.seizia.chromite.model.preferences.DBPPropertySource;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.runtime.properties.DataSourcePropertyFilter;
import com.seizia.chromite.runtime.properties.ObjectAttributeDescriptor;
import com.seizia.chromite.runtime.properties.ObjectPropertyDescriptor;
import com.seizia.chromite.runtime.properties.PropertySourceEditable;
import com.seizia.chromite.ui.swing.internal.CoreMessages;
import com.seizia.chromite.ui.swing.internal.ObjectExplorerMessages;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.CommonUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EventObject;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Object Details: the children of an Object Explorer node as tables with property columns (SSMS "Object Explorer Details",
 * SWT {@code FolderEditor}/{@code ItemListControl} and the list tabs of the object editor).
 *
 * 설계:
 * <ul>
 *     <li>폴더(Tables, Columns 등)를 열면 그 자식 목록 하나, 객체(테이블, 스키마, 루틴 등)를 열면 자식 폴더마다 탭 하나다. 폴더가 아닌 자식
 *     (루틴 매개 변수처럼 객체 바로 아래 항목)은 탐색기 메타({@link DBXTreeNode})별로 탭을 묶는다. 그래서 테이블에서는 SWT 객체 편집기의
 *     Columns·Constraints·Foreign Keys·Indexes·References·Dependencies·Triggers·Partitions 탭이 된다. 어떤 탭이 있는지는 드라이버 모델의
 *     탐색기 구성({@code plugin.xml})이 정한다(가상 폴더 References·Dependencies 포함). 이 앱에는 SWT 객체 편집기가 없어 이 문서가 그 목록 탭을 대신한다.
 *     객체를 열면 첫 탭은 SWT 편집기처럼 속성 탭이다(속성 창과 같은 {@link PropertiesPanel}, 고칠 수 있는 속성은 거기서 고친다).</li>
 *     <li>열은 자식 클래스의 {@code @Property} 중 {@code viewable}이고 숨김이 아닌 것({@link ObjectListTable}과 같은 규칙, 연결의 속성 필터
 *     {@link DataSourcePropertyFilter})이다. 자식의 클래스가 여럿이면 처음 나온 순서로 합친다. 첫 열이 노드 글자(이름, 겹친 이름은 형식까지)와 아이콘이라
 *     {@code name} 속성 열은 뺀다.</li>
 *     <li>인라인 자식({@code inline="true"}: 인덱스·키 열, Oracle 종속성 묶음의 개체)은 그 항목 아래 들여 쓴 행이다. SWT 목록도 항목 아래에 보였고,
 *     빼면 Oracle 종속성 탭이 묶음 이름 두 줄만 남는다. 들여 쓴 행이 있는 목록은 정렬하지 않는다(행이 항목에서 떨어지지 않게).</li>
 *     <li>읽기는 탭을 처음 볼 때 작업 스레드에서 한다. 게으른 속성(값마다 DB 조회)은 두 번째로 읽어 행이 먼저 보이고 값이 채워진다(SWT
 *     {@code ObjectListControl}의 지연 읽기와 같은 순서). 문서를 닫거나 새로 고치면 읽기를 취소하고 늦게 온 결과는 번호로 버린다.</li>
 *     <li>행을 두 번 누르거나 Enter를 누르면 Object Explorer에서 그 노드를 고른다. 고칠 수 있는 값의 칸을 두 번 누르면 대신 그 값을 고친다(아래).
 *     찾기 상자는 어느 열 글자에든 들어 있는 행만 남긴다.</li>
 *     <li>목록 칸 편집: 칸은 그 행 객체의 속성 탭에서 같은 속성을 고칠 수 있을 때만 고칠 수 있고, 고치면 속성 탭과 똑같이 저장된다(값 하나마다
 *     스크립트 미리 보기 → 열린 트랜잭션 질문 → 실행, 취소·오류면 모델을 되돌림). 판단·편집기·저장은 속성 탭과 같은 {@link ObjectPropertyEdits}다:
 *     편집 길을 따로 두면 규칙이 어긋나기 때문이다. 행마다 속성 탭처럼 편집 가능한 속성 원본을 만들고 목록 열과 속성 ID로 맞춘다(그 열의 속성이
 *     행 객체 클래스에 없으면 고칠 수 없다). 원본 만들기와 가능한 값 읽기는 DB를 읽을 수 있어 그리는 중이나 EDT가 아니라 게으른 값과 함께 읽기
 *     작업의 두 번째 단계에서 한다. 고친 값은 편집을 시작한 행에 간다: 여러 줄 대화상자는 시작할 때 행을 잡아 두고, 칸 편집기는 JTable이
 *     정렬 중에도 편집 행을 같은 모델 행으로 옮겨 주며(찾기 상자가 그 행을 숨기면 편집을 버림), 목록을 다시 읽기 전에는 열린 편집을 취소한다
 *     ({@code setContent}). 열 머리글을 누르거나 포커스가 다른 곳(찾기 상자)으로 가면 편집이 먼저 끝나 바뀐 값은 저장 흐름을 탄다. 저장한 뒤에는 속성 탭처럼 목록을
 *     모델에서 다시 읽고 DDL 탭도 다시 읽는다. 속성 탭처럼 고칠 수 있는 값이 있는 행의 읽기 전용 값은 흐리게 보인다. 이름은 칸에서 고치지 않는다
 *     (F2 이름 바꾸기). 칸 편집은 두 번 누르기로만 시작하고(글자를 쳐서 시작하지 않음), 편집기가 열려 있는 동안 Enter·F2·Delete·메뉴 키는
 *     탐색기 명령을 부르지 않는다.</li>
 *     <li>디자인 단추: 문서의 객체가 테이블 디자이너로 열 수 있는 테이블({@link TableDesignSession#canDesign})이면 도구 막대에 Object Explorer의
 *     디자인 명령(같은 글자·설명, 이미 열린 디자이너는 그 탭을 고름)이 있다. 다른 객체(스키마, 뷰, 열, 폴더)의 문서에는 이 단추를 두지 않는다:
 *     문서의 객체는 바뀌지 않으므로, 세션 관리자의 스크립트 단추처럼 그 문서에서 쓸 수 없는 명령은 도구 막대에 넣지 않는다.</li>
 *     <li>DDL 탭: View DDL로 DDL을 볼 수 있는 객체({@link ObjectScripts#canScriptCreate})는 마지막 탭이 DDL이다. View DDL과 같은 생성기와
 *     보기({@link DdlViewerPanel}, Oracle DDL 형식 포함)를 써서 글이 같다(SQL Server는 {@code USE}/{@code GO}로 시작). 처음 볼 때 작업 스레드에서
 *     읽고, 오류는 View DDL 오류 창처럼 첫 줄(권한 없음 등)과 그 아래 서버의 글(오류 번호·SQLSTATE 포함)로 보인다. SWT 객체 편집기의 DDL 탭에
 *     해당한다.</li>
 *     <li>탭 자리의 안내(읽는 중, 항목 없음, 오류)는 가운데 맞춘 {@link WrappingNote}다: 탭보다 넓거나 여러 줄인 오류를 줄을 바꿔 다 보인다.</li>
 *     <li>목록 탭의 메뉴: 행을 오른쪽 클릭하면 Object Explorer가 그 노드에 보이는 메뉴, 빈 곳이면 그 탭 폴더의 메뉴(New Column… 등)다.
 *     메뉴를 따로 만들지 않고 탐색기 메뉴를 그 노드들에 대해 받아 쓴다({@link ObjectExplorerPanel#createContextMenu}): 명령·켜짐·여러 개 선택 규칙·
 *     확인·스크립트 미리 보기·트랜잭션 질문이 탐색기와 같아야 하고, 따로 두면 탐색기 메뉴가 바뀔 때마다 어긋나기 때문이다. 메뉴 키·Shift+F10은
 *     고른 행에서 메뉴를 열고, F2·Delete는 탐색기 트리의 그 키를 부른다({@link ObjectExplorerPanel#runKey}). 폴더 없이 묶인 항목 탭(루틴 매개 변수 등)의
 *     빈 곳에는 메뉴가 없다: 그 자리의 폴더가 없고, 객체 자신의 메뉴(삭제 등)를 빈 곳에 두면 잘못 누르기 쉽다.</li>
 *     <li>다른 곳에서 바뀐 객체: Object Explorer처럼 내비게이터 사건을 받아, 그 노드·폴더를 보이는 목록을 모델에서 다시 읽는다. 이 객체나 바로 아래
 *     자식의 사건이면 탭을 다시 만든다. 메뉴의 명령으로 지우거나 이름을 바꾼 행이 이렇게 사라지거나 바뀐다. 위·아래 노드의 사건이면 DDL 탭만
 *     다시 읽는다: DDL은 그 이름을 쓰므로(트리거·인덱스의 {@code ON 테이블}, 루틴의 스키마, 테이블 DDL 안의 제약·인덱스·트리거) 이름을 바꾸면
 *     글이 바뀐다.</li>
 *     <li>머리글(이름·아이콘, 종류·연결)과 문서 탭(제목·도구 설명·아이콘)은 이 노드나 위 노드(스키마, 연결)의 갱신 사건마다 모델에서 다시 읽는다
 *     ({@link #showHeader}, 탭은 {@link ToolDocument#TAB_PROPERTY}로 메인 창이 다시 읽음). Object Explorer는 행을 그릴 때마다 같은 값을 읽으므로,
 *     한 번만 읽으면 이름 바꾸기·연결 상태 뒤에 탐색기와 어긋난다. 연결이 닫혀 모델이 버린 노드는 이름이 없으므로 마지막에 보인 것을 둔다.</li>
 *     <li>연결을 닫으면 모델은 그 아래 노드를 모두 버리고, 다시 연결하면 같은 객체에 새 노드를 만든다(Object Explorer는 다시 펼칠 때 새 노드를 읽음).
 *     그래서 문서는 노드가 있는 자리(연결 ID와 연결 노드부터 그 노드까지의 노드 ID, {@link DBNNode#getNodeId})를 들고 있다가, 연결이 닫히거나 노드가
 *     버려지면 목록·속성·DDL 탭을 내리고 "연결되어 있지 않음"을 보이며(버려진 노드로는 아무것도 하지 않음: 새로 고침 단추도 끔), 연결이 열리면
 *     그 자리를 처음부터 다시 따라가 찾은 새 노드로 문서를 다시 만든다({@link #rebind}). 이름만 같은 다른 곳의 객체를 고르지 않도록 이름이 아니라
 *     자리 전체로 찾고, 노드 ID에는 객체 번호(PostgreSQL OID, SQL Server object_id)가 들어 있어 지우고 같은 이름으로 다시 만든 객체도 다른 객체다.
 *     한 연결의 문서들은 연결이 열리면 한꺼번에 찾는데, 모델은 같은 노드의 자식을 동시에 두 번 읽으면 따로 만든 노드 중 마지막 목록만 두므로
 *     문서가 모델이 들지 않은 노드를 받을 수 있다. 그래서 찾기는 한 번에 하나씩 한다({@code REBIND_LOCK}).
 *     그 자리에 노드가 없으면(연결이 닫힌 사이에 지운 객체) 문서는 열린 채 그 객체가 더 없다고 보인다. 연결 노드 자신의 문서도 그 아래 목록과
 *     속성(연결 시각 등)이 연결 상태에 따라 바뀌므로 같은 길을 탄다.</li>
 *     <li>Refresh는 노드를 DB에서 다시 읽는다({@code DBNNode#refreshNode}, Object Explorer의 새로 고침과 같음). DDL 탭도 다시 읽는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성: 폴더 내용 표(C-16)와 객체의 종속성·참조 등 목록 탭(B-E7) (docs/chromite/swing-explorer-productivity.md "Object Details")
 * - 2026-11-08 암호 속성(사용자의 암호 해시 등)을 읽는 자리에서 가림({@link ObjectListTable#maskPassword},
 *   docs/chromite/password-handling.md)
 * - 2026-11-08 객체의 첫 탭으로 속성 탭(고칠 수 있는 속성 편집, {@link PropertiesPanel}, SWT 객체 편집기의 Properties 탭, C-15).
 *   자식이 없는 객체(시퀀스)도 속성 탭으로 열린다 (docs/chromite/swing-object-properties.md)
 * - 2026-11-12 아이콘 단추의 도구 설명을 설명문 대신 기능 이름(동작·메뉴의 이름)과 단축키로 (앱 변경 #103, docs/chromite/swing-frontend.md "아이콘 단추의 도구 설명")
 * - 2026-12-04 DDL 탭({@link DdlView}), 목록 탭의 오른쪽 클릭 메뉴·메뉴 키·F2·Delete(Object Explorer의 명령), 여러 행 선택, 다른 곳의 변경을
 *   내비게이터 사건으로 반영 (앱 변경 #249, docs/chromite/swing-explorer-productivity.md "Object Details")
 * - 2026-12-09 목록 탭의 칸 편집(속성 탭과 같은 규칙과 저장)과 도구 막대의 디자인 단추. 12-04(#249)에 목록 안 편집을 뺀 결정을 사용자가 바꿈
 *   (앱 변경 #310, docs/chromite/swing-object-properties.md "목록 탭의 칸 편집")
 * - 2026-12-09 주석만: 고친 값이 편집한 행에 가는 이유를 실제 보장(대화상자는 시작 때 행을 잡음, 칸 편집기는 JTable의 편집 행 옮기기와
 *   다시 읽기 전 취소)대로 고침. 전에는 두 길 모두 행을 잡아 둔다고 적었다 (앱 변경 #310)
 * - 2026-12-19 위·아래 노드(스키마, 테이블, 제약, 인덱스 등)의 사건이면 DDL 탭을 다시 읽음(그때 보이지 않던 DDL 탭은 다시 보일 때). 열린
 *   문서의 DDL 탭이 그 이름을 바꾸기 전의 글을 보였다 (결함 473, docs/chromite/postgresql-ddl-after-rename.md)
 * - 2026-12-19 탭 설명과 DDL 탭 머리글의 이름에 오버로드된 루틴의 인자 목록을 붙임({@link ObjectExplorerPanel#addOverloadArguments}): 전에는
 *   PostgreSQL {@code s.f}의 오버로드 문서가 모두 같은 설명이었다 (결함 494, docs/chromite/swing-explorer-object-actions.md "오버로드된 루틴의 이름")
 * - 2026-12-20 탭 자리의 안내를 줄을 바꾸는 {@link WrappingNote}로, DDL 탭의 오류를 View DDL 오류 창처럼 여러 줄로. 한 줄 라벨이라 보통 폭에서
 *   오류의 뒤(서버의 글, SQLSTATE)가 잘렸다 (결함 514, docs/chromite/table-ddl-read-errors.md "DDL을 보이는 곳의 오류")
 * - 2026-12-20 머리글과 문서 탭이 노드의 갱신 사건을 따름({@link #showHeader}). 전에는 열 때 한 번만 읽어 이름 바꾸기·연결 상태 뒤에도 옛 이름과
 *   아이콘이 남았다 (결함 581, docs/chromite/swing-explorer-productivity.md "Object Details")
 * - 2026-12-20 연결을 끊었다 다시 연결하면 노드의 자리(연결 ID + 노드 ID 경로)로 새 노드를 찾아 문서를 다시 만듦({@link #rebind}), 끊긴 동안과
 *   찾지 못한 객체는 그렇다고 보임. 전에는 모델이 버린 노드를 계속 들고 있어 F2가 아무것도 하지 않고, 새로 고침은 연결의 목록을 보였다
 *   (결함 585, docs/chromite/swing-explorer-productivity.md "연결을 다시 열면 문서가 새 노드를 따른다")
 */
final class ObjectDetailsPanel extends JPanel implements ToolDocument {

    private static final Log log = Log.getLog(ObjectDetailsPanel.class);

    /**
     * Shown in a lazy property's cell until its value is read.
     */
    private static final Object PENDING = new Object();
    /**
     * Rows read before a batch of lazy values goes to the table.
     */
    private static final int LAZY_BATCH = 25;
    private static final int MAX_COLUMN_WIDTH = 320;
    /**
     * Keys of a list that run Object Explorer's binding of the same key on the selected rows (Rename, Delete); the menu shows
     * only these keys.
     */
    private static final List<KeyStroke> EXPLORER_KEYS = List.of(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0));
    /**
     * Held while a document looks for its node again after a reconnect ({@link #rebind}).
     */
    private static final Object REBIND_LOCK = new Object();

    /**
     * The node shown; after its connection was closed and opened again, the model's new node of the same object
     * ({@link #rebind}).
     */
    private DBNDatabaseNode node;
    /**
     * Where the node is, to find it again after a reconnect: its connection (by id in the registry) and the navigator ids
     * of the nodes from below the connection's node down to it ({@link #readPath}). Read again on every update of the node
     * or of a node above it, as a rename changes an id.
     */
    private final DBPDataSourceRegistry registry;
    private final String connectionId;
    private List<String> nodePath;
    /**
     * False while the node and what was read from it are no longer the model's (the connection was closed, or the node
     * was removed): the document shows that, and nothing acts on the node until {@link #rebind} found it again.
     */
    private boolean bound = true;
    @Nullable
    private AbstractJob rebindJob;
    private int rebindSerial;
    private final Consumer<DBNNode> reveal;
    /**
     * Gives the rows and the lists their Object Explorer context menu and keys.
     */
    private final ObjectExplorerPanel explorer;
    /**
     * Saves a value edited in a list (script preview, transaction question, execution), as the Properties tab does.
     */
    private final ExplorerObjectCommands objectCommands;
    private final INavigatorListener navigatorListener = this::navigatorNodeChanged;
    /**
     * The Properties tab of an object (not of a folder), first as in the SWT object editor.
     */
    @Nullable
    private final PropertiesPanel propertiesPanel;
    private final JPanel body = new JPanel(new BorderLayout());
    private final JTextField searchField = new JTextField(18);
    private final JLabel statusLabel = new JLabel(" ");
    /**
     * The node's name and icon, and its kind and connection under it ({@link #showHeader}).
     */
    private final JLabel titleLabel = new JLabel();
    private final JLabel typeLabel = new JLabel();
    /**
     * Refresh, and Design for a table: off while the document is not bound to a node of the model.
     */
    private final Action refreshAction;
    @Nullable
    private final Action designAction;
    private final List<ListView> views = new ArrayList<>();
    @Nullable
    private JTabbedPane tabs;
    /**
     * The DDL tab of an object whose DDL View DDL shows, the last tab; null for none.
     */
    @Nullable
    private DdlView ddlView;
    @Nullable
    private AbstractJob groupsJob;
    private int groupsSerial;
    /**
     * The tabs are read again from the model once the current batch of navigator events is handled.
     */
    private boolean groupsReloadPending;
    private boolean disposed;

    /**
     * @param reveal       selects a node in Object Explorer (double click on a row)
     * @param queryWindows opens a property change script in a query window, and the table designer (Design)
     * @param explorer     the context menu and keys of the rows and lists (Object Explorer's commands)
     */
    ObjectDetailsPanel(@NotNull DBNDatabaseNode node, @NotNull Consumer<DBNNode> reveal, @NotNull ObjectExplorerPanel.QueryWindows queryWindows,
                       @NotNull ObjectExplorerPanel explorer) {
        super(new BorderLayout());
        this.node = node;
        registry = node.getDataSourceContainer().getRegistry();
        connectionId = node.getDataSourceContainer().getId();
        nodePath = readPath(node);
        this.reveal = reveal;
        this.explorer = explorer;
        objectCommands = new ExplorerObjectCommands(this, List::of, queryWindows);
        propertiesPanel = node instanceof DBNDatabaseFolder ? null : new PropertiesPanel(queryWindows, false);

        titleLabel.putClientProperty(FlatClientProperties.STYLE_CLASS, "h4"); //$NON-NLS-1$
        typeLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        showHeader();
        JPanel header = new JPanel(new GridLayout(0, 1, 0, 2));
        header.setBorder(BorderFactory.createEmptyBorder(8, 10, 4, 10));
        header.add(titleLabel);
        header.add(typeLabel);

        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, ObjectExplorerMessages.oe_details_search);
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, UiIcons.get("search")); //$NON-NLS-1$
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
        searchField.setMaximumSize(searchField.getPreferredSize());
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                views.forEach(view -> view.setSearchText(searchField.getText()));
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                insertUpdate(e);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                insertUpdate(e);
            }
        });
        refreshAction = new AbstractAction(CoreMessages.explorer_refresh) {
            @Override
            public void actionPerformed(ActionEvent e) {
                refresh();
            }
        };
        JToolBar toolBar = new JToolBar();
        toolBar.setFloatable(false);
        toolBar.setOpaque(false);
        toolBar.setBorder(UiSizes.createPadding(UiSizes.TOOL_WINDOW_TOOL_BAR_PADDING));
        toolBar.add(UiIcons.createActionButton(refreshAction, "refresh")); //$NON-NLS-1$
        if (TableDesignSession.canDesign(node.getObject())) {
            // Object Explorer's Design (its text, description and rule); a document of any other object has no such button, as
            // a tool bar leaves out a command its document never offers (the session script button of Session Manager)
            designAction = new AbstractAction(CoreMessages.explorer_design) {
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (node.getObject() instanceof DBSEntity table) {
                        queryWindows.designTable(table);
                    }
                }
            };
            designAction.putValue(Action.SHORT_DESCRIPTION, CoreMessages.explorer_design_tip);
            // The table icon of the designer's own document tab
            toolBar.add(UiIcons.createToolButton(designAction, "table")); //$NON-NLS-1$
        } else {
            designAction = null;
        }
        toolBar.addSeparator();
        toolBar.add(searchField);
        toolBar.add(Box.createHorizontalGlue());

        JPanel top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.NORTH);
        top.add(toolBar, BorderLayout.SOUTH);
        statusLabel.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        statusLabel.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        add(top, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        add(statusLabel, BorderLayout.SOUTH);
        build();
        // Objects created, changed or dropped elsewhere (a command of a row's menu, Object Explorer, a query window)
        DBWorkbench.getPlatform().getNavigatorModel().addListener(navigatorListener);
    }

    /**
     * Shows the node's name, icon, kind and connection as the model has them now; Object Explorer draws its row from the
     * same values.
     */
    private void showHeader() {
        titleLabel.setText(ObjectExplorerPanel.getNodeText(node));
        titleLabel.setIcon(NodeIcons.getNodeIcon(node, false));
        typeLabel.setText(CommonUtils.notEmpty(node.getNodeTypeLabel()) + "  ·  " + node.getDataSourceContainer().getName()); //$NON-NLS-1$
    }

    /**
     * The navigator ids of the nodes from below the connection's node down to the node (empty for the connection's own
     * node): the node's URI below its connection ({@link DBNNode#getNodeUri}). An id holds the object's number where the
     * driver has one (PostgreSQL OID, SQL Server object_id), so an object dropped and created again under the same name has
     * another path.
     */
    @NotNull
    private static List<String> readPath(@NotNull DBNNode node) {
        List<String> path = new ArrayList<>();
        for (DBNNode item = node; item != null && !(item instanceof DBNDataSource); item = item.getParentNode()) {
            path.addFirst(item.getNodeId());
        }
        return path;
    }

    /**
     * The node shown (Link with Editor, an open document for the same node): after a reconnect the model's new node of the
     * same object; while the document is not bound, the node the model discarded.
     */
    @NotNull
    DBNDatabaseNode getNode() {
        return node;
    }

    @NotNull
    @Override
    public String getTitle() {
        return NLS.bind(ObjectExplorerMessages.oe_details_title, ObjectExplorerPanel.getNodeText(node));
    }

    @NotNull
    @Override
    public String getToolTip() {
        DBSObject object = node.getObject();
        String fullName = object == null ? node.getNodeFullName() : ObjectExplorerPanel.addOverloadArguments(object, node.getNodeFullName());
        return NLS.bind(ObjectExplorerMessages.oe_details_tooltip, fullName, node.getDataSourceContainer().getName());
    }

    @NotNull
    @Override
    public Icon getIcon() {
        return NodeIcons.getNodeIcon(node, false);
    }

    @Override
    public void dispose() {
        if (!disposed) {
            DBWorkbench.getPlatform().getNavigatorModel().removeListener(navigatorListener);
        }
        disposed = true;
        cancelRebind();
        cancelGroups();
        views.forEach(ListView::cancel);
        cancelDdl();
        if (propertiesPanel != null) {
            // Cancels its reading
            propertiesPanel.showNode(null);
        }
    }

    /**
     * A folder: one list. Any other node: its children grouped into tabs, read in a job.
     */
    private void build() {
        body.removeAll();
        views.forEach(ListView::cancel);
        views.clear();
        cancelDdl();
        tabs = null;
        if (node instanceof DBNDatabaseFolder) {
            ListView view = new ListView(node, null);
            views.add(view);
            body.add(view, BorderLayout.CENTER);
            view.load(false);
        } else {
            body.add(createMessage(CoreMessages.common_loading), BorderLayout.CENTER);
            loadGroups(false);
        }
        body.revalidate();
        body.repaint();
    }

    private void refresh() {
        if (!bound) {
            // The button is off; a node the model discarded is never refreshed (it would read its connection's children)
            return;
        }
        if (node instanceof DBNDatabaseFolder) {
            if (!views.isEmpty()) {
                views.get(0).load(true);
            }
        } else {
            views.forEach(ListView::cancel);
            cancelDdl();
            loadGroups(true);
        }
    }

    private void cancelDdl() {
        if (ddlView != null) {
            ddlView.cancel();
            ddlView = null;
        }
    }

    private void cancelGroups() {
        groupsSerial++;
        if (groupsJob != null) {
            groupsJob.cancel();
            groupsJob = null;
        }
    }

    /**
     * Reads the node's children and groups them: each folder is a tab, other children make a tab per navigator meta.
     */
    private void loadGroups(boolean refresh) {
        cancelGroups();
        int serial = groupsSerial;
        statusLabel.setText(CoreMessages.common_loading);
        groupsJob = new AbstractJob("Read details of " + node.getNodeDisplayName()) {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                try {
                    DBNNode source = node;
                    if (refresh) {
                        DBNNode refreshed = node.refreshNode(monitor, ObjectDetailsPanel.this);
                        source = refreshed != null ? refreshed : node;
                    }
                    Map<Object, Group> groups = new LinkedHashMap<>();
                    for (DBNNode child : readChildren(monitor, source)) {
                        if (child instanceof DBNDatabaseFolder folder) {
                            groups.put(folder, new Group(ObjectExplorerPanel.getNodeText(folder), folder, null));
                        } else if (child instanceof DBNDatabaseNode databaseNode) {
                            DBXTreeNode meta = databaseNode.getMeta();
                            Group group = groups.computeIfAbsent(meta, m -> new Group(getGroupLabel(databaseNode), null, new ArrayList<>()));
                            group.items().add(child);
                        }
                    }
                    List<Group> result = new ArrayList<>(groups.values());
                    SwingUtilities.invokeLater(() -> showGroups(serial, result, null));
                } catch (Throwable e) {
                    log.debug("Error reading details of " + node.getNodeDisplayName(), e);
                    SwingUtilities.invokeLater(() -> showGroups(serial, List.of(), e));
                }
                return Status.OK_STATUS;
            }
        };
        groupsJob.schedule();
    }

    private void showGroups(int serial, @NotNull List<Group> groups, @Nullable Throwable error) {
        if (serial != groupsSerial || disposed) {
            return;
        }
        int selectedIndex = tabs != null ? tabs.getSelectedIndex() : 0;
        body.removeAll();
        views.forEach(ListView::cancel);
        views.clear();
        cancelDdl();
        if (error != null || groups.isEmpty() && propertiesPanel == null) {
            tabs = null;
            String message = error != null
                ? NLS.bind(ObjectExplorerMessages.oe_details_error, ObjectExplorerPanel.getNodeText(node), ErrorText.describe(error))
                : ObjectExplorerMessages.oe_details_no_items;
            body.add(createMessage(message), BorderLayout.CENTER);
            statusLabel.setText(" ");
        } else {
            JTabbedPane groupTabs = new JTabbedPane();
            groupTabs.putClientProperty(FlatClientProperties.STYLE, UiSizes.TOOL_TABS_STYLE);
            if (propertiesPanel != null) {
                // An object without children (a sequence) still has its properties; read again on Refresh
                groupTabs.addTab(CoreMessages.main_properties, propertiesPanel);
                propertiesPanel.showNode(node);
            }
            for (Group group : groups) {
                ListView view = new ListView(group.folder(), group.items());
                views.add(view);
                groupTabs.addTab(group.label(), group.folder() != null ? NodeIcons.getNodeIcon(group.folder(), false) : null, view);
            }
            if (propertiesPanel != null && ObjectScripts.canScriptCreate(node.getObject())) {
                // The object's DDL as View DDL shows it, last as in the SWT object editor
                ddlView = new DdlView();
                groupTabs.addTab(ObjectExplorerMessages.oe_details_ddl, ddlView);
            }
            // A tab reads its list or DDL the first time it is shown
            groupTabs.addChangeListener(e -> tabShown(groupTabs));
            tabs = groupTabs;
            body.add(groupTabs, BorderLayout.CENTER);
            groupTabs.setSelectedIndex(Math.clamp(selectedIndex, 0, groupTabs.getTabCount() - 1));
            tabShown(groupTabs);
        }
        body.revalidate();
        body.repaint();
    }

    /**
     * The selected tab reads its list or DDL the first time it is shown; the status line is the list's.
     */
    private void tabShown(@NotNull JTabbedPane groupTabs) {
        if (groupTabs.getSelectedComponent() instanceof ListView view) {
            view.showing();
        } else {
            statusLabel.setText(" ");
            if (groupTabs.getSelectedComponent() instanceof DdlView ddl) {
                ddl.showing();
            }
        }
    }

    /**
     * A navigator event, as Object Explorer gets it (a command of a row's menu dropped or renamed an object, a designer added
     * a column, Object Explorer refreshed a folder): a list that shows the node, its folder or its parent is read again from
     * the model; a change of this node itself or of its direct children reads the tabs again; a change of a node above or
     * below it (a renamed schema, table, constraint or index) reads the DDL tab again. Events of this document's own refresh
     * are left out of these reads (that refresh shows its result), as are a connection's unload and lock events. Any update
     * of this node or of a node above it shows the header and the tab again ({@link #showHeader}). The connection's unload
     * (closed) or a removed node unbinds the document ({@link #unbind}); while it is unbound, any other update of its open
     * connection looks for the node again ({@link #rebind}). EDT.
     */
    private void navigatorNodeChanged(@NotNull DBNEvent event) {
        if (disposed) {
            return;
        }
        DBNNode changed = event.getNode();
        if (event.getAction() == DBNEvent.Action.UPDATE && changed instanceof DBNDataSource dataSourceNode
            && connectionId.equals(dataSourceNode.getDataSourceContainer().getId())) {
            if (event.getNodeChange() == DBNEvent.NodeChange.UNLOAD) {
                // Closed: the model disposed every node below the connection (Object Explorer collapses it)
                unbind();
            } else if (!bound && dataSourceNode.getDataSourceContainer().isConnected()) {
                // Opened again (or its children were read): the model makes new nodes, as Object Explorer reads them on expanding
                rebind();
            }
        }
        if (bound && isRemoved(node)) {
            // Removed by the model (dropped, or replaced by a refresh of a node above it): found again at its path while the
            // connection is open, else shown as gone
            unbind();
            rebind();
        }
        if (event.getAction() == DBNEvent.Action.UPDATE && (bound || node instanceof DBNDataSource) && !node.isDisposed()
            && (changed == node || node.isChildOf(changed))) {
            // The node's name, icon or connection may have changed (a rename, a state the icon shows, the connection connected,
            // disconnected or renamed), also by this document's own Refresh: the header and the tab show them again, and the
            // path follows a rename. A node the model discarded (its connection was closed) keeps what it showed last; the
            // connection's own node stays and shows its state
            showHeader();
            firePropertyChange(ToolDocument.TAB_PROPERTY, false, true);
            if (bound) {
                nodePath = readPath(node);
            }
        }
        if (!bound || event.getSource() == this || event.getAction() == DBNEvent.Action.UPDATE
            && event.getNodeChange() != DBNEvent.NodeChange.REFRESH && event.getNodeChange() != DBNEvent.NodeChange.STRUCT_REFRESH) {
            return;
        }
        boolean shown = false;
        for (ListView view : views) {
            if (view.shows(changed)) {
                view.reloadLater();
                shown = true;
            }
        }
        if (!shown && !(node instanceof DBNDatabaseFolder) && (changed == node || changed.getParentNode() == node)) {
            reloadGroupsLater();
        }
        if (ddlView != null && (node.isChildOf(changed) || changed.isChildOf(node))) {
            // The DDL writes the names of the nodes above (the table of a trigger or index, the schema of a routine) and
            // below (the constraints, indexes and triggers in a table's DDL)
            ddlView.readAgain();
        }
    }

    /**
     * Reads the tabs again from the model (not from the database) once the current batch of navigator events is handled.
     */
    private void reloadGroupsLater() {
        if (groupsReloadPending) {
            return;
        }
        groupsReloadPending = true;
        SwingUtilities.invokeLater(() -> {
            groupsReloadPending = false;
            if (!disposed && bound) {
                views.forEach(ListView::cancel);
                cancelDdl();
                loadGroups(false);
            }
        });
    }

    /**
     * Whether the model removed the node: it, or a node above it below its connection, was disposed. (A folder disposed
     * with its connection's children does not say so itself; the connection's unload event tells that case.)
     */
    private static boolean isRemoved(@NotNull DBNNode node) {
        for (DBNNode item = node; item != null; item = item.getParentNode()) {
            if (item.isDisposed()) {
                return true;
            }
            if (item instanceof DBNDataSource) {
                break;
            }
        }
        return false;
    }

    /**
     * The node and everything read from it are no longer the model's: stops the reading, takes the lists, the Properties
     * tab and the DDL tab down and turns Refresh and Design off, so that nothing acts on a node the model discarded. The
     * header and the tab keep what they showed last.
     */
    private void unbind() {
        cancelRebind();
        bound = false;
        refreshAction.setEnabled(false);
        if (designAction != null) {
            designAction.setEnabled(false);
        }
        cancelGroups();
        if (propertiesPanel != null) {
            // Cancels its reading
            propertiesPanel.showNode(null);
        }
        showMessage(NLS.bind(ObjectExplorerMessages.oe_details_not_connected, getConnectionName()));
    }

    /**
     * Finds the node again at its path ({@link #nodePath}) below its connection's node, reading the children on the way as
     * Object Explorer does on expanding them, and shows it: the document is built again for the found node. A connection
     * that is not open is never opened for this (the next connect event looks again); a path that leads nowhere (the
     * object was dropped) leaves the document showing that. A search that is running ends with what it finds.
     */
    private void rebind() {
        if (rebindJob != null) {
            return;
        }
        int serial = ++rebindSerial;
        List<String> path = nodePath;
        showMessage(CoreMessages.common_loading);
        rebindJob = new AbstractJob("Find " + String.join("/", path) + " again") {
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                DBNDatabaseNode found = null;
                Throwable error = null;
                try {
                    // One search at a time: every document of a connection looks when it opens, and two reads of the same
                    // node's children at once each make their own child nodes (DBNDatabaseNode#getChildren reads outside its
                    // lock and keeps the last list), so a document could get a node the model's tree does not hold
                    synchronized (REBIND_LOCK) {
                        found = findNode(monitor, path);
                    }
                } catch (Throwable e) {
                    log.debug("Error finding " + String.join("/", path) + " again", e);
                    error = e;
                }
                DBNDatabaseNode result = found;
                Throwable resultError = error;
                SwingUtilities.invokeLater(() -> rebound(serial, result, resultError));
                return Status.OK_STATUS;
            }
        };
        rebindJob.schedule();
    }

    /**
     * The node at the path below the open connection's node, matched by navigator id at every level (never by name alone,
     * which another schema or database may have too); null when the connection is not open or the path leads nowhere.
     */
    @Nullable
    private DBNDatabaseNode findNode(@NotNull DBRProgressMonitor monitor, @NotNull List<String> path) throws DBException {
        DBPDataSourceContainer container = registry.getDataSource(connectionId);
        if (container == null || !container.isConnected()) {
            return null;
        }
        DBNNode current = DBWorkbench.getPlatform().getNavigatorModel().getNodeByObject(container);
        for (String id : path) {
            // Reading the children of a closed connection's node would open it: stop when it was closed meanwhile
            if (!(current instanceof DBNDatabaseNode parent) || monitor.isCanceled() || !container.isConnected()) {
                return null;
            }
            DBNNode next = null;
            DBNNode[] children = parent.getChildren(monitor);
            if (children != null) {
                for (DBNNode child : children) {
                    if (id.equals(child.getNodeId())) {
                        next = child;
                        break;
                    }
                }
            }
            current = next;
        }
        return current instanceof DBNDatabaseNode found && !isRemoved(found) ? found : null;
    }

    /**
     * Shows the result of {@link #rebind}: the found node's document, else why there is none (the connection is not open,
     * the object is not there any more, an error). EDT.
     */
    private void rebound(int serial, @Nullable DBNDatabaseNode found, @Nullable Throwable error) {
        if (serial != rebindSerial || disposed) {
            return;
        }
        rebindJob = null;
        DBPDataSourceContainer container = registry.getDataSource(connectionId);
        boolean connected = container != null && container.isConnected();
        if (found != null && connected && !isRemoved(found)) {
            node = found;
            nodePath = readPath(found);
            bound = true;
            refreshAction.setEnabled(true);
            if (designAction != null) {
                designAction.setEnabled(true);
            }
            showHeader();
            firePropertyChange(ToolDocument.TAB_PROPERTY, false, true);
            build();
        } else if (!connected) {
            showMessage(NLS.bind(ObjectExplorerMessages.oe_details_not_connected, getConnectionName()));
        } else if (error != null) {
            showMessage(NLS.bind(ObjectExplorerMessages.oe_details_error, titleLabel.getText(), ErrorText.describe(error)));
        } else {
            showMessage(NLS.bind(ObjectExplorerMessages.oe_details_gone, titleLabel.getText(), getConnectionName()));
        }
    }

    private void cancelRebind() {
        rebindSerial++;
        if (rebindJob != null) {
            rebindJob.cancel();
            rebindJob = null;
        }
    }

    @NotNull
    private String getConnectionName() {
        DBPDataSourceContainer container = registry.getDataSource(connectionId);
        return container != null ? container.getName() : connectionId;
    }

    /**
     * Shows a message in place of the lists (the document is not bound to a node).
     */
    private void showMessage(@NotNull String message) {
        body.removeAll();
        views.forEach(ListView::cancel);
        views.clear();
        cancelDdl();
        tabs = null;
        body.add(createMessage(message), BorderLayout.CENTER);
        statusLabel.setText(" ");
        body.revalidate();
        body.repaint();
    }

    @NotNull
    private static String getGroupLabel(@NotNull DBNDatabaseNode child) {
        DBXTreeNode meta = child.getMeta();
        String label = meta instanceof DBXTreeItem item
            ? item.getChildrenTypeLabel(child.getDataSource(), null) : null;
        return CommonUtils.isEmpty(label) ? CommonUtils.notEmpty(child.getNodeTypeLabel()) : label;
    }

    /**
     * Children as Object Explorer lists them: hidden objects left out, sorted as the navigator sorts them.
     */
    @NotNull
    private static List<DBNNode> readChildren(@NotNull DBRProgressMonitor monitor, @NotNull DBNNode source) throws DBException {
        DBNNode[] children = source.getChildren(monitor);
        if (children == null) {
            return List.of();
        }
        List<DBNNode> shown = new ArrayList<>(children.length);
        for (DBNNode child : children) {
            if (!(child instanceof DBPHiddenObject hiddenObject && hiddenObject.isHidden())) {
                shown.add(child);
            }
        }
        return List.of(DBNUtils.filterNavigableChildren(shown.toArray(new DBNNode[0]), false));
    }

    @NotNull
    private static JComponent createMessage(@NotNull String text) {
        // An error with the server's message and code has several lines and may be wider than the tab: the note wraps where
        // a label cut it off, and keeps the label's look (centred, secondary colour), as the value panel's message does
        WrappingNote note = new WrappingNote(text);
        note.putClientProperty(FlatClientProperties.STYLE, "foreground: $Chromite.secondaryForeground"); //$NON-NLS-1$
        note.setCentered(true);
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        panel.add(note, constraints);
        return panel;
    }

    /**
     * Display text of a property value: names of objects, lists joined with commas, else the UI format.
     */
    @NotNull
    static String formatValue(@Nullable Object value) {
        if (value == null || value == PENDING) {
            return value == PENDING ? "…" : ""; //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (value instanceof DBPNamedObject namedObject && !(value instanceof Enum<?>)) {
            return CommonUtils.notEmpty(namedObject.getName());
        }
        if (value instanceof Object[] array) {
            return Stream.of(array).map(ObjectDetailsPanel::formatValue).collect(Collectors.joining(", ")); //$NON-NLS-1$
        }
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(ObjectDetailsPanel::formatValue).collect(Collectors.joining(", ")); //$NON-NLS-1$
        }
        return ObjectListTable.formatValue(value);
    }

    /**
     * A tab: a folder whose children are read when shown, or the items found among the object's children.
     */
    private record Group(@NotNull String label, @Nullable DBNDatabaseFolder folder, @Nullable List<DBNNode> items) {
    }

    /**
     * One row: the child node and its property values (raw for sorting, {@link #PENDING} while a lazy value is read).
     *
     * @param edits per value, its editor where the row object's Properties tab edits that property, else null (all null
     *              until read with the lazy values)
     * @param depth 1 for an inline child of the row above it
     */
    private record Row(@NotNull DBNNode node, @NotNull Object[] values, @NotNull ObjectPropertyEdits.Edit[] edits, int depth) {

        /**
         * Some value of the row may be edited (its other values are dimmed, as in the Properties tab).
         */
        boolean isEditable() {
            return Stream.of(edits).anyMatch(Objects::nonNull);
        }
    }

    /**
     * True when the item has inline children ({@code inline="true"} in the navigator configuration).
     */
    private static boolean hasInlineChildren(@NotNull DBNDatabaseNode item) {
        for (DBXTreeNode child : item.getMeta().getChildren(item)) {
            if (child.isInline()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The list of one folder or group, with its own reading job.
     */
    private final class ListView extends JPanel {
        private final DetailsModel model = new DetailsModel();
        private final TableRowSorter<DetailsModel> sorter = new TableRowSorter<>(model);
        private final JTable table = new JTable(model) {
            @Override
            public void updateUI() {
                super.updateUI();
                // The renderer is not in the component tree; a new one picks up the colors of a new theme
                setDefaultRenderer(Object.class, new ValueRenderer(model));
            }

            @Override
            public TableCellEditor getCellEditor(int row, int column) {
                ObjectPropertyEdits.Edit edit = getEdit(row, column);
                return edit != null ? ObjectPropertyEdits.createCellEditor(edit, ObjectDetailsPanel::formatValue) : super.getCellEditor(row, column);
            }

            @Override
            public boolean editCellAt(int row, int column, EventObject e) {
                ObjectPropertyEdits.Edit edit = getEdit(row, column);
                if (edit != null) {
                    // Multi-line text (comments) is edited in a dialog, as in the Properties tab
                    Row editedRow = model.rows.get(convertRowIndexToModel(row));
                    if (ObjectPropertyEdits.editInDialog(ObjectDetailsPanel.this, edit, e, text -> commitEdit(editedRow, edit, text))) {
                        return false;
                    }
                }
                return super.editCellAt(row, column, e);
            }

            /**
             * The editor of the value in a view cell, null for the name column and for a value the user may not change.
             */
            @Nullable
            private ObjectPropertyEdits.Edit getEdit(int row, int column) {
                if (row < 0 || column < 0 || row >= getRowCount() || column >= getColumnCount()) {
                    return null;
                }
                int modelColumn = convertColumnIndexToModel(column);
                return modelColumn == 0 ? null : model.rows.get(convertRowIndexToModel(row)).edits()[modelColumn - 1];
            }
        };
        @Nullable
        private final DBNNode folder;
        @Nullable
        private final List<DBNNode> items;
        @Nullable
        private AbstractJob job;
        private int serial;
        private boolean loaded;
        private boolean reloadPending;
        private String searchText = "";
        private String status = " ";

        ListView(@Nullable DBNNode folder, @Nullable List<DBNNode> items) {
            super(new BorderLayout());
            this.folder = folder;
            this.items = items;
            table.setRowSorter(sorter);
            table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            table.setFillsViewportHeight(true);
            table.setShowHorizontalLines(false);
            table.setShowVerticalLines(false);
            table.setIntercellSpacing(new Dimension(0, 0));
            // Several rows for the commands that take several objects (Delete, Copy Name, Generate SQL), as the tree
            table.getSelectionModel().setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    // A value the user may change is edited by the double click (its cell editor); the name and the other
                    // values select the node in Object Explorer
                    int row = table.rowAtPoint(e.getPoint());
                    int column = table.columnAtPoint(e.getPoint());
                    if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && !(row >= 0 && column >= 0 && table.isCellEditable(row, column))) {
                        revealSelected();
                    }
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    // The menu acts on the row under the mouse (a row of a multi-selection keeps it), on empty space on the list's folder
                    if (SwingUtilities.isRightMouseButton(e)) {
                        int row = table.rowAtPoint(e.getPoint());
                        if (row < 0) {
                            table.clearSelection();
                        } else if (!table.isRowSelected(row)) {
                            table.setRowSelectionInterval(row, row);
                        }
                    }
                    if (e.isPopupTrigger()) {
                        showMenu(e.getPoint());
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (e.isPopupTrigger()) {
                        showMenu(e.getPoint());
                    }
                }
            });
            table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "chromite.reveal"); //$NON-NLS-1$
            table.getActionMap().put("chromite.reveal", new AbstractAction() { //$NON-NLS-1$
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (!table.isEditing()) {
                        revealSelected();
                    }
                }
            });
            // The context menu key and Shift+F10 show the menu at the selected row
            for (KeyStroke key : List.of(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK))) {
                table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(key, "chromite.menu"); //$NON-NLS-1$
            }
            table.getActionMap().put("chromite.menu", new AbstractAction() { //$NON-NLS-1$
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (!table.isEditing()) {
                        showMenu(null);
                    }
                }
            });
            // Rename and Delete as on Object Explorer's tree (its bindings of these keys). A key the open cell editor does
            // not use itself (F2 in a text field, Delete in a combo box) reaches these bindings too: it does nothing then
            for (KeyStroke key : EXPLORER_KEYS) {
                String actionKey = "chromite.explorerKey." + key.getKeyCode(); //$NON-NLS-1$
                table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(key, actionKey);
                table.getActionMap().put(actionKey, new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        List<DBNNode> selected = getSelectedNodes();
                        if (!selected.isEmpty() && !table.isEditing()) {
                            explorer.runKey(selected, key);
                        }
                    }
                });
            }
            // Only a double click edits a value: a typed key does not start the cell editor (F2 renames, as before)
            table.putClientProperty("JTable.autoStartsEdit", Boolean.FALSE); //$NON-NLS-1$
            table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE); //$NON-NLS-1$
            model.setEditListener(this::commitEdit);
            JScrollPane scrollPane = new JScrollPane(table);
            scrollPane.setBorder(BorderFactory.createEmptyBorder());
            add(scrollPane, BorderLayout.CENTER);
        }

        void showing() {
            statusLabel.setText(status);
            if (!loaded) {
                load(false);
            }
        }

        void cancel() {
            serial++;
            if (job != null) {
                job.cancel();
                job = null;
            }
        }

        /**
         * Whether a navigator event about the node concerns this list: the node is its folder, one of its rows, or a new
         * child of its folder.
         */
        boolean shows(@NotNull DBNNode changed) {
            if (folder != null && (changed == folder || changed.getParentNode() == folder)) {
                return true;
            }
            return model.rows.stream().anyMatch(row -> row.node() == changed);
        }

        /**
         * Reads the list again from the model once the current batch of navigator events is handled (a list not read yet
         * reads when it is shown).
         */
        void reloadLater() {
            if (!loaded || reloadPending) {
                return;
            }
            reloadPending = true;
            SwingUtilities.invokeLater(() -> {
                reloadPending = false;
                if (!disposed && views.contains(this)) {
                    if (items != null) {
                        // A group of items is made when the tabs are read: a dropped or added item regroups them
                        reloadGroupsLater();
                    } else {
                        load(false);
                    }
                }
            });
        }

        /**
         * The nodes of the selected rows, in the order shown.
         */
        @NotNull
        private List<DBNNode> getSelectedNodes() {
            List<DBNNode> selected = new ArrayList<>();
            for (int viewRow : table.getSelectedRows()) {
                selected.add(model.rows.get(table.convertRowIndexToModel(viewRow)).node());
            }
            return selected;
        }

        /**
         * Object Explorer's context menu for the selected rows, or with no row selected for the list's folder (a group of
         * items without a folder has none): the same commands, enabled states and confirmations
         * ({@link ObjectExplorerPanel#createContextMenu}).
         *
         * @param at the mouse position, or null for the keyboard (at the first selected row)
         */
        private void showMenu(@Nullable Point at) {
            List<DBNNode> selected = getSelectedNodes();
            List<DBNNode> nodes = !selected.isEmpty() ? selected : folder != null ? List.of(folder) : List.of();
            if (nodes.isEmpty()) {
                return;
            }
            JPopupMenu menu = explorer.createContextMenu(nodes, EXPLORER_KEYS);
            if (menu.getComponentCount() == 0) {
                return;
            }
            Point location = at;
            if (location == null) {
                int row = table.getSelectedRow();
                Rectangle cell = row >= 0 ? table.getCellRect(row, 0, true) : null;
                Rectangle visible = table.getVisibleRect();
                location = cell != null ? new Point(cell.x + UIScale.scale(20), cell.y + cell.height) : new Point(visible.x, visible.y);
            }
            menu.show(table, location.x, location.y);
        }

        private void setStatus(@NotNull String text) {
            status = text;
            if (tabs == null || tabs.getSelectedComponent() == this) {
                statusLabel.setText(text);
            }
        }

        /**
         * Reads the children and their values: the rows with the plain values first, then the lazy values in batches.
         *
         * @param refresh read the folder from the database again first
         */
        void load(boolean refresh) {
            cancel();
            loaded = true;
            int loadSerial = serial;
            setStatus(CoreMessages.common_loading);
            job = new AbstractJob("Read list of " + (folder != null ? folder.getNodeDisplayName() : node.getNodeDisplayName())) {
                @NotNull
                @Override
                protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                    try {
                        List<DBNNode> children;
                        if (folder != null) {
                            DBNNode source = folder;
                            if (refresh) {
                                DBNNode refreshed = folder.refreshNode(monitor, ObjectDetailsPanel.this);
                                source = refreshed != null ? refreshed : folder;
                            }
                            children = readChildren(monitor, source);
                        } else {
                            children = items != null ? items : List.of();
                        }
                        readRows(monitor, loadSerial, children);
                    } catch (Throwable e) {
                        log.debug("Error reading the list of " + node.getNodeDisplayName(), e);
                        SwingUtilities.invokeLater(() -> {
                            if (loadSerial == serial) {
                                setContent(List.of(), List.of());
                                setStatus(NLS.bind(ObjectExplorerMessages.oe_details_error,
                                    folder != null ? ObjectExplorerPanel.getNodeText(folder) : ObjectExplorerPanel.getNodeText(node), ErrorText.describe(e)));
                            }
                        });
                    }
                    return Status.OK_STATUS;
                }
            };
            job.schedule();
        }

        /**
         * Job thread: columns of the children's classes, the plain values, then the lazy values.
         */
        private void readRows(@NotNull DBRProgressMonitor monitor, int loadSerial, @NotNull List<DBNNode> children) throws DBException {
            // Inline children (index and key columns, Oracle dependency entries) follow their item as indented rows, as the
            // SWT list shows them under it
            List<DBNNode> entries = new ArrayList<>(children.size());
            List<Integer> depths = new ArrayList<>(children.size());
            for (DBNNode child : children) {
                entries.add(child);
                depths.add(0);
                if (child instanceof DBNDatabaseNode databaseNode && hasInlineChildren(databaseNode)) {
                    for (DBNNode inline : readChildren(monitor, databaseNode)) {
                        entries.add(inline);
                        depths.add(1);
                    }
                }
            }
            List<DBSObject> objects = new ArrayList<>();
            Set<Class<?>> classes = new LinkedHashSet<>();
            for (DBNNode child : entries) {
                if (child instanceof DBNDatabaseNode databaseNode && databaseNode.getObject() != null) {
                    objects.add(databaseNode.getObject());
                    classes.add(databaseNode.getObject().getClass());
                }
            }
            List<ObjectPropertyDescriptor> columns = new ArrayList<>();
            if (!classes.isEmpty()) {
                for (ObjectPropertyDescriptor property : ObjectAttributeDescriptor.extractAnnotations(null, new ArrayList<>(classes),
                    new DataSourcePropertyFilter(node.getDataSourceContainer()))) {
                    // The first column already shows the node text (the name, with the type of an overloaded object)
                    if (property.isViewable() && !property.isHidden() && !DBConstants.PROP_ID_NAME.equals(property.getId())
                        && objects.stream().anyMatch(object -> isVisible(property, object))) {
                        columns.add(property);
                    }
                }
            }
            List<Row> rows = new ArrayList<>(entries.size());
            boolean anyLazy = false;
            for (int entry = 0; entry < entries.size(); entry++) {
                if (monitor.isCanceled()) {
                    return;
                }
                DBNNode child = entries.get(entry);
                Object object = child instanceof DBNDatabaseNode databaseNode ? databaseNode.getObject() : null;
                Object[] values = new Object[columns.size()];
                for (int i = 0; i < columns.size(); i++) {
                    ObjectPropertyDescriptor property = columns.get(i);
                    if (object == null || !property.getDeclaringClass().isInstance(object)) {
                        values[i] = null;
                    } else if (property.isLazy(object, true)) {
                        values[i] = PENDING;
                        anyLazy = true;
                    } else {
                        values[i] = readValue(monitor, property, object);
                    }
                }
                rows.add(new Row(child, values, new ObjectPropertyEdits.Edit[columns.size()], depths.get(entry)));
            }
            // As ObjectListControl: an optional property is a column only if some row has a value (lazy ones are kept)
            List<Integer> keep = new ArrayList<>();
            for (int i = 0; i < columns.size(); i++) {
                int column = i;
                if (!columns.get(i).isOptional() || rows.stream().anyMatch(row -> row.values()[column] != null)) {
                    keep.add(i);
                }
            }
            List<ObjectPropertyDescriptor> keptColumns = keep.stream().map(columns::get).toList();
            List<Row> keptRows = rows.stream()
                .map(row -> new Row(row.node(), keep.stream().map(i -> row.values()[i]).toArray(), new ObjectPropertyEdits.Edit[keep.size()], row.depth()))
                .toList();
            boolean readLazy = anyLazy;
            SwingUtilities.invokeLater(() -> {
                if (loadSerial == serial) {
                    setContent(keptColumns, keptRows);
                    installComparators();
                    packColumns();
                    applySearch();
                    setStatus(readLazy ? NLS.bind(ObjectExplorerMessages.oe_details_reading_values, keptRows.size())
                        : NLS.bind(ObjectExplorerMessages.oe_details_count, keptRows.size()));
                }
            });
            // Second pass: the lazy values (one database read each) and the editors of the values the user may change (as
            // the row object's Properties tab reads them, with their possible values), shown in batches. Not while painting:
            // building a property source and reading possible values may read the database
            List<Runnable> batch = new ArrayList<>();
            for (int rowIndex = 0; rowIndex < keptRows.size(); rowIndex++) {
                if (monitor.isCanceled()) {
                    return;
                }
                Row row = keptRows.get(rowIndex);
                Object object = row.node() instanceof DBNDatabaseNode databaseNode ? databaseNode.getObject() : null;
                Object[] lazyValues = row.values().clone();
                for (int i = 0; i < keptColumns.size(); i++) {
                    if (lazyValues[i] == PENDING) {
                        lazyValues[i] = object == null ? null : readValue(monitor, keptColumns.get(i), object);
                    }
                }
                ObjectPropertyEdits.Edit[] edits = readEdits(monitor, row.node(), object, keptColumns);
                int finalRow = rowIndex;
                batch.add(() -> {
                    System.arraycopy(lazyValues, 0, row.values(), 0, lazyValues.length);
                    System.arraycopy(edits, 0, row.edits(), 0, edits.length);
                    model.fireTableRowsUpdated(finalRow, finalRow);
                });
                if (batch.size() >= LAZY_BATCH || rowIndex == keptRows.size() - 1) {
                    List<Runnable> updates = new ArrayList<>(batch);
                    batch.clear();
                    boolean last = rowIndex == keptRows.size() - 1;
                    SwingUtilities.invokeLater(() -> {
                        if (loadSerial == serial) {
                            updates.forEach(Runnable::run);
                            if (last) {
                                setStatus(NLS.bind(ObjectExplorerMessages.oe_details_count, keptRows.size()));
                            }
                        }
                    });
                }
            }
        }

        @Nullable
        private Object readValue(@NotNull DBRProgressMonitor monitor, @NotNull ObjectPropertyDescriptor property, @NotNull Object object) {
            try {
                return ObjectListTable.maskPassword(property, property.readValue(object, monitor, true));
            } catch (Throwable e) {
                log.debug("Can't read property " + property.getId(), e);
                return null;
            }
        }

        private boolean isVisible(@NotNull ObjectPropertyDescriptor property, @NotNull Object object) {
            try {
                return !property.getDeclaringClass().isInstance(object) || property.isPropertyVisible(object, object);
            } catch (Throwable e) {
                return false;
            }
        }

        void setSearchText(@NotNull String text) {
            searchText = text.trim().toLowerCase(Locale.ROOT);
            applySearch();
        }

        private void applySearch() {
            if (searchText.isEmpty()) {
                sorter.setRowFilter(null);
                return;
            }
            sorter.setRowFilter(new RowFilter<>() {
                @Override
                public boolean include(Entry<? extends DetailsModel, ? extends Integer> entry) {
                    Row row = model.rows.get(entry.getIdentifier());
                    if (ObjectExplorerPanel.getNodeText(row.node()).toLowerCase(Locale.ROOT).contains(searchText)) {
                        return true;
                    }
                    for (Object value : row.values()) {
                        if (formatValue(value).toLowerCase(Locale.ROOT).contains(searchText)) {
                            return true;
                        }
                    }
                    return false;
                }
            });
        }

        private void revealSelected() {
            int viewRow = table.getSelectedRow();
            if (viewRow >= 0) {
                reveal.accept(model.rows.get(table.convertRowIndexToModel(viewRow)).node());
            }
        }

        /**
         * A value of a row was edited: saved as its Properties tab saves it ({@link ObjectPropertyEdits#commit}), then the
         * list is read again from the model (the saved value, or the old one when the change was canceled or failed) and
         * the DDL tab reads the object's DDL again when shown. EDT.
         *
         * @param row the row edited: the multi-line dialog keeps it from the start of the edit; for a cell editor it is the
         *            model row JTable passes when the edit stops (JTable keeps its editing row on that model row while the
         *            list is sorted and drops the edit when the row is filtered out; reading the list again cancels the edit)
         */
        private void commitEdit(@NotNull Row row, @NotNull ObjectPropertyEdits.Edit edit, @Nullable Object input) {
            if (!(row.node() instanceof DBNDatabaseNode databaseNode) || databaseNode.getObject() == null) {
                return;
            }
            ObjectPropertyEdits.commit(ObjectDetailsPanel.this, objectCommands, databaseNode, databaseNode.getObject(), edit, input, () -> {
                if (!disposed && views.contains(this)) {
                    load(false);
                }
                if (ddlView != null) {
                    ddlView.readAgain();
                }
            });
        }

        /**
         * Job thread: the editors of a row's values, as the row object's own Properties tab has them: its editable property
         * source ({@link ObjectPropertyEdits#createSource}) and, for each column whose property the object has, that source's
         * property with the column's id ({@link ObjectPropertyEdits#describe}). Nothing is editable when that fails.
         */
        @NotNull
        private ObjectPropertyEdits.Edit[] readEdits(
            @NotNull DBRProgressMonitor monitor,
            @NotNull DBNNode child,
            @Nullable Object object,
            @NotNull List<ObjectPropertyDescriptor> columns
        ) {
            ObjectPropertyEdits.Edit[] edits = new ObjectPropertyEdits.Edit[columns.size()];
            // An object that is its own property source shows read-only properties in its Properties tab
            if (object == null || object instanceof DBPPropertySource) {
                return edits;
            }
            try {
                PropertySourceEditable source = ObjectPropertyEdits.createSource(child, object);
                if (source == null) {
                    return edits;
                }
                for (int i = 0; i < columns.size(); i++) {
                    ObjectPropertyDescriptor column = columns.get(i);
                    // A column of another class's property shows no value for this row
                    DBPPropertyDescriptor property = column.getDeclaringClass().isInstance(object) ? source.getProperty(column.getId()) : null;
                    if (property != null && !property.isHidden()) {
                        edits[i] = ObjectPropertyEdits.describe(monitor, source, property);
                    }
                }
            } catch (Throwable e) {
                log.debug("Can't read the editable properties of " + child.getNodeDisplayName(), e);
                return new ObjectPropertyEdits.Edit[columns.size()];
            }
            return edits;
        }

        /**
         * Replaces the rows; a value being edited belongs to the rows that are replaced.
         */
        private void setContent(@NotNull List<ObjectPropertyDescriptor> columns, @NotNull List<Row> rows) {
            if (table.isEditing()) {
                table.getCellEditor().cancelCellEditing();
            }
            model.setContent(columns, rows);
        }

        /**
         * Sorting by the raw values: numbers and dates by value, nodes by their text, the rest by display text.
         */
        @SuppressWarnings({"unchecked", "rawtypes"})
        private void installComparators() {
            Comparator<Object> comparator = (a, b) -> {
                Object left = a == PENDING ? null : a;
                Object right = b == PENDING ? null : b;
                if (left == null || right == null) {
                    return left == null ? (right == null ? 0 : -1) : 1;
                }
                if (left instanceof DBNNode leftNode && right instanceof DBNNode rightNode) {
                    return ObjectExplorerPanel.getNodeText(leftNode).compareToIgnoreCase(ObjectExplorerPanel.getNodeText(rightNode));
                }
                if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
                    return Double.compare(leftNumber.doubleValue(), rightNumber.doubleValue());
                }
                if (left instanceof Comparable comparable && left.getClass() == right.getClass()) {
                    return comparable.compareTo(right);
                }
                return formatValue(left).compareToIgnoreCase(formatValue(right));
            };
            // Indented inline rows belong under their item: such a list keeps its order
            boolean nested = model.rows.stream().anyMatch(row -> row.depth() > 0);
            for (int column = 0; column < model.getColumnCount(); column++) {
                sorter.setComparator(column, comparator);
                sorter.setSortable(column, !nested);
            }
        }

        /**
         * Widths from the header and the first rows, capped so that long texts do not take the window.
         */
        private void packColumns() {
            FontMetrics metrics = table.getFontMetrics(table.getFont());
            int padding = UIScale.scale(20);
            int rowsToMeasure = Math.min(model.rows.size(), 50);
            for (int column = 0; column < model.getColumnCount(); column++) {
                int width = metrics.stringWidth(model.getColumnName(column)) + padding;
                for (int row = 0; row < rowsToMeasure; row++) {
                    width = Math.max(width, metrics.stringWidth(formatValue(model.getValueAt(row, column))) + padding
                        + (column == 0 ? UIScale.scale(20) : 0));
                }
                table.getColumnModel().getColumn(column).setPreferredWidth(Math.min(width, UIScale.scale(MAX_COLUMN_WIDTH)));
            }
        }
    }

    /**
     * The DDL tab: the text View DDL shows (the same generator, {@link ObjectScripts#generateCreate}, and viewer,
     * {@link DdlViewerPanel} with its DDL formats), read in a job the first time the tab is shown. An error shows the lines
     * of View DDL's error window: its first line (no privilege, or that the script cannot be generated), then the error
     * with the server's message and code.
     */
    private final class DdlView extends JPanel {
        @Nullable
        private AbstractJob job;
        private int serial;
        private boolean loaded;

        DdlView() {
            super(new BorderLayout());
            // Read again when it is shown next (readAgain while another document or tab was in front)
            addHierarchyListener(e -> {
                if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                    showing();
                }
            });
        }

        void showing() {
            if (!loaded) {
                load();
            }
        }

        void cancel() {
            serial++;
            if (job != null) {
                job.cancel();
                job = null;
            }
        }

        /**
         * The object changed (a value edited in a list): the DDL is read again when the tab is shown next, at once when it
         * is shown now.
         */
        void readAgain() {
            cancel();
            loaded = false;
            if (isShowing()) {
                load();
            }
        }

        private void load() {
            cancel();
            loaded = true;
            int loadSerial = serial;
            DBSObject object = node.getObject();
            setContent(createMessage(CoreMessages.common_loading));
            if (object == null) {
                return;
            }
            job = new AbstractJob("Read DDL of " + node.getNodeDisplayName()) {
                @NotNull
                @Override
                protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                    try {
                        String ddl = ObjectScripts.generateCreate(monitor, object);
                        SwingUtilities.invokeLater(() -> {
                            if (loadSerial == serial && !disposed) {
                                setContent(new DdlViewerPanel(node.getDataSourceContainer(), ObjectExplorerPanel.getObjectFullName(object),
                                    ddl, ObjectExplorerPanel.createDdlFormats(object)));
                            }
                        });
                    } catch (Throwable e) {
                        log.debug("Error reading the DDL of " + node.getNodeDisplayName(), e);
                        // The lines of View DDL's error window: its first line, then the error with the server's code
                        String message = (e instanceof DBException dbException
                            ? ObjectScripts.errorMessage(dbException, CoreMessages.explorer_cant_generate)
                            : CoreMessages.explorer_cant_generate) + "\n" + ErrorText.describe(e); //$NON-NLS-1$
                        SwingUtilities.invokeLater(() -> {
                            if (loadSerial == serial && !disposed) {
                                setContent(createMessage(message));
                            }
                        });
                    }
                    return Status.OK_STATUS;
                }
            };
            job.schedule();
        }

        private void setContent(@NotNull JComponent content) {
            removeAll();
            add(content, BorderLayout.CENTER);
            revalidate();
            repaint();
        }
    }

    /**
     * Saves a value edited in a list: the row (see {@code ListView.commitEdit} for why it is the row being edited), the
     * value's editor and the editor's value.
     */
    @FunctionalInterface
    private interface EditListener {
        void valueEdited(@NotNull Row row, @NotNull ObjectPropertyEdits.Edit edit, @Nullable Object input);
    }

    /**
     * Columns: the node text with its icon, then the properties. Sorting uses the raw values (numbers, dates). A value
     * is editable where its row has an editor for it ({@link Row#edits}).
     */
    private static final class DetailsModel extends AbstractTableModel {
        private List<ObjectPropertyDescriptor> columns = List.of();
        private List<Row> rows = List.of();
        @Nullable
        private EditListener editListener;

        void setEditListener(@NotNull EditListener editListener) {
            this.editListener = editListener;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return columnIndex > 0 && rows.get(rowIndex).edits()[columnIndex - 1] != null;
        }

        @Override
        public void setValueAt(Object value, int rowIndex, int columnIndex) {
            Row row = rows.get(rowIndex);
            ObjectPropertyEdits.Edit edit = columnIndex > 0 ? row.edits()[columnIndex - 1] : null;
            if (edit != null && editListener != null) {
                // The list keeps showing the old value until it is read again after the save
                editListener.valueEdited(row, edit, value);
            }
        }

        void setContent(@NotNull List<ObjectPropertyDescriptor> columns, @NotNull List<Row> rows) {
            boolean structure = !columns.equals(this.columns);
            this.columns = columns;
            this.rows = rows;
            if (structure) {
                fireTableStructureChanged();
            } else {
                fireTableDataChanged();
            }
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return columns.size() + 1;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? ObjectExplorerMessages.oe_details_name : columns.get(column - 1).getDisplayName();
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return Object.class;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Row row = rows.get(rowIndex);
            return columnIndex == 0 ? row.node() : row.values()[columnIndex - 1];
        }
    }

    /**
     * The name column shows the node icon (an inline child indented under its item); numbers are right aligned.
     */
    private static final class ValueRenderer extends DefaultTableCellRenderer {
        private final DetailsModel model;

        ValueRenderer(@NotNull DetailsModel model) {
            this.model = model;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            String text = value instanceof DBNNode nodeValue ? ObjectExplorerPanel.getNodeText(nodeValue) : formatValue(value);
            super.getTableCellRendererComponent(table, text, isSelected, false, row, column);
            setIcon(value instanceof DBNNode nodeValue ? NodeIcons.getNodeIcon(nodeValue, false) : null);
            setHorizontalAlignment(value instanceof Number ? SwingConstants.RIGHT : SwingConstants.LEFT);
            int modelRow = table.convertRowIndexToModel(row);
            int depth = column == 0 && modelRow >= 0 && modelRow < model.rows.size() ? model.rows.get(modelRow).depth() : 0;
            setBorder(BorderFactory.createEmptyBorder(0, UIScale.scale(6 + depth * 18), 0, UIScale.scale(6)));
            if (!isSelected) {
                // As the Properties tab: in an object with values the user may change, its read-only values are dimmed
                int modelColumn = table.convertColumnIndexToModel(column);
                boolean dimmed = modelColumn > 0 && modelRow >= 0 && modelRow < model.rows.size() && model.rows.get(modelRow).isEditable()
                    && !model.isCellEditable(modelRow, modelColumn);
                Color foreground = dimmed ? UIManager.getColor("Label.disabledForeground") : null; //$NON-NLS-1$
                setForeground(foreground != null ? foreground : table.getForeground());
            }
            setToolTipText(text.length() > 40 ? text : null);
            return this;
        }
    }
}
