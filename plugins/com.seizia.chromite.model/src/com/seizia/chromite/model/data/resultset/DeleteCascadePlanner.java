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
package com.seizia.chromite.model.data.resultset;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBPInheritedObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeConstraint;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.DBDDataReceiver;
import com.seizia.chromite.model.data.messages.DataMessages;
import com.seizia.chromite.model.exec.DBCAttributeMetaData;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSavepoint;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCTransactionManager;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.exec.SessionSavepoints;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKeyColumn;
import com.seizia.chromite.model.struct.rdb.DBSTablePartition;
import com.seizia.chromite.runtime.DBInterruptedException;
import org.eclipse.osgi.util.NLS;
import org.jkiss.utils.CommonUtils;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Plans the deletes of a result set save with the rows that reference the deleted rows through foreign keys (child rows,
 * "delete cascade"): which child rows there are, at every level, and the order of the statements.
 *
 * 설계:
 * <ul>
 *     <li>자식 행은 DB에서 읽어 정한다(외래 키 열 = 부모 행의 참조된 열 값, {@link DBSDataContainer#readData}). 읽은 자식 행은 저마다 자기 고유 키로
 *     지운다: 미리 보기에 보인 행이 저장이 지우는 행이고, 미리 보기 뒤에 새로 생긴 자식 행은 지우지 않아 부모 삭제가 외래 키 오류로 실패한다(실패한
 *     저장의 규칙으로 되돌림). 외래 키 값으로 지우면(SWT {@code ResultSetPersister.prepareDeleteCascade}) 보이지 않은 행까지 지우고, 그 행의 자식은
 *     알 수 없다.</li>
 *     <li>고유 키가 없는 테이블의 자식 행은 하나씩 가리킬 수 없어 외래 키 값으로 한 문장에 지운다. 그런 테이블은 다른 테이블이 참조할 수 없으므로
 *     (외래 키는 고유 키를 참조) 그 아래 단계가 없다. 그래도 참조가 있으면(고유하지 않은 인덱스를 참조하는 DB) 거절한다.</li>
 *     <li>순서: 행 사이의 "먼저 지울 것" 관계로 위상 정렬한다. 참조하는 행이 모두 지워진 행만 지운다. 정렬이 끝나지 않으면 행이 서로를 참조하는
 *     고리라 한 문장씩 지울 수 없으므로 거절한다(무한 반복 없음). 자기 자신을 참조하는 행은 자기 문장 하나로 지워지므로 고리로 보지 않는다.
 *     같은 행에 여러 길로 닿아도 한 번만 지운다.</li>
 *     <li>ON DELETE SET NULL / SET DEFAULT 외래 키는 따르지 않는다: DB가 그 행을 남기고 열만 바꾸므로 지우면 스키마가 남기는 행까지 지운다.
 *     ON DELETE CASCADE 외래 키는 따른다: DB도 지울 행이라 미리 보기에 보이고, 그 아래의 제한 외래 키도 순서대로 풀린다.</li>
 *     <li>테이블의 상속({@link DBSEntityConstraintType#INHERITANCE}: 파티션, PostgreSQL INHERITS)은 참조 목록에 함께 오지만 외래 키가 아니므로
 *     따르지 않는다. 파티션은 위 테이블의 키를 저마다 다시 가지므로 위 테이블의 키 하나만 따르고, 여러 파티션 테이블에서 찾은 같은 행은 한 번만 지운다.
 *     INHERITS로 상속하는 테이블이 있는 테이블은 거절한다: 그 테이블로 읽고 지우면 상속하는 테이블의 행까지 닿는데, 기본 키도 외래 키도 그 행에는
 *     미치지 않아 다른 행을 지운다.</li>
 *     <li>읽기는 저장과 같은 실행 문맥(사용자의 세션)에서 한다. 수동 커밋 트랜잭션이 잃을 것을 쥐었을 수 있거나 자동 커밋에서 사용자가 BEGIN으로
 *     연 트랜잭션이 있으면({@link QMUtils#isAutoCommitTransactionOpen}) 읽기 앞에 저장점({@link SessionSavepoints})을 잡고 실패하면
 *     거기까지만 되돌린다(PostgreSQL은 실패한 읽기 뒤 트랜잭션 전체를 중단시킨다). 쥐지 않았으면 읽기가 연 트랜잭션이므로 끝에서 전체를
 *     롤백한다({@code SQLQueryColumnValues}와 같은 규칙). 저장은 미리 보기에서 취소할 수 있고, 하면 자기 트랜잭션을 새로 연다.</li>
 *     <li>읽기 전용 연결이면 읽기 전에 거절한다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-19 최초 작성: 결과 표의 행을 자식 행과 함께 지우기 (P41, 결정 D26, docs/chromite/swing-grid-editing.md "자식 행과 함께 지우기")
 * - 2026-12-26 자동 커밋에서 BEGIN으로 연 트랜잭션 안에서도 읽기 앞에 저장점을 잡음 (작업 751, docs/chromite/swing-grid-editing.md
 *   "자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장")
 * - 2026-12-27 읽는 동안 다른 세션의 문장을 기다리게 함. 읽기가 실패하면 그 사이 사용자가 같은 세션에서 실행한 문장까지 롤백했다
 *   (작업 782, docs/chromite/transactions.md "묻고 롤백하기를 한 동작으로")
 * - 2026-12-27 기본 키가 아닌 고유 키로 지우는 자식 행의 문을 표시함({@link PlannedDelete#keyChecked}): 키가 여러 행에 맞으면
 *   지우지 않는다 (작업 798, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-27 읽기가 연 트랜잭션을 성공한 뒤에도 끝냄. 저장을 취소하면 손대지 않은 창에 조회 트랜잭션이 남았다
 *   (작업 783, docs/chromite/transactions.md "앱이 통째로 롤백해도 되는 트랜잭션")
 * - 2026-12-27 파티션과 INHERITS의 상속 연결을 열이 없는 외래 키로 보아 실패하던 것을 고침. 파티션마다 있는 같은 키는 한 번만 따르고,
 *   상속하는 테이블이 있으면 거절함 (작업 819, docs/chromite/swing-grid-editing.md "파티션과 상속하는 테이블")
 * - 2026-12-27 자식 행은 기본 키로 찾고({@link #getIdentity}), 기본 키가 한 행을 보장하지 않거나 값이 NULL이거나 다른 키로 찾았으면 문을
 *   표시함({@link #isOneRowKey}). 기본 키가 있어도 다른 고유 인덱스(부분 인덱스일 수 있음)로 찾고 세지 않았고, 꺼진 기본 키도 세지 않아 다른
 *   부모의 자식 행까지 지울 수 있었다 (작업 828, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-28 반올림되어 보이는 열은 저장된 값으로 바꿔 자식 행을 찾음({@link StoredRowKey}). 똑같이 보이는 다른 행의 자식 행을 지울 수 있었다
 *   (작업 931, docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 * - 2026-12-28 키 없는 자식 테이블의 문을 표시함({@link PlannedDelete#forSeveralRows}): 여러 행을 바꾼 저장은 실패하는데 이 문은 여러 행이 맞는 답이다
 *   (작업 1032, docs/chromite/swing-grid-editing.md "여러 행을 바꾼 저장")
 */
final class DeleteCascadePlanner {

    private static final Log log = Log.getLog(DeleteCascadePlanner.class);

    /**
     * One delete of the plan, in execution order.
     *
     * @param rootIndex the index of the deleted result row whose own statement goes here, or -1 for a child row
     * @param rootRow   for a child row: the index of the deleted result row it was found under
     * @param entity    the table of a child row
     * @param keys      the WHERE columns and values of a child row's statement
     * @param keyChecked the keys are a unique key of the child table that may match several rows
     * @param forSeveralRows the child table has no key: the keys are the foreign key's, of all the child rows
     * @param comment   comment line before the statement in a script, or null
     */
    record PlannedDelete(
        int rootIndex,
        int rootRow,
        @Nullable DBSEntity entity,
        @NotNull List<DBDAttributeValue> keys,
        boolean keyChecked,
        boolean forSeveralRows,
        @Nullable String comment
    ) {
    }

    /**
     * A foreign key that references a table, with its column pairs.
     */
    private record Reference(
        @NotNull DBSEntityAssociation association,
        @NotNull DBSEntity child,
        @NotNull List<DBSEntityAttribute> childAttributes,
        @NotNull List<DBSEntityAttribute> parentAttributes
    ) {
    }

    private record RowKey(@NotNull String table, @NotNull List<Object> values) {
    }

    /**
     * A row to delete. Its children must be deleted before it.
     */
    private static final class Node {
        final int order;
        final int rootIndex;
        final int rootRow;
        final DBSEntity entity;
        final Map<String, Object> values;
        final List<DBDAttributeValue> keys;
        @Nullable
        final String group;
        @Nullable
        final String comment;
        final Set<Node> children = new LinkedHashSet<>();
        final Set<Node> parents = new LinkedHashSet<>();

        Node(
            int order,
            int rootIndex,
            int rootRow,
            @NotNull DBSEntity entity,
            @NotNull Map<String, Object> values,
            @NotNull List<DBDAttributeValue> keys,
            @Nullable String group,
            @Nullable String comment
        ) {
            this.order = order;
            this.rootIndex = rootIndex;
            this.rootRow = rootRow;
            this.entity = entity;
            this.values = values;
            this.keys = keys;
            this.group = group;
            this.comment = comment;
        }
    }

    private final DBCExecutionContext context;
    private final DBSEntity rootEntity;
    private final List<DBSEntityAttribute> rootIdentity;
    private final boolean deep;
    private final StoredRowKey storedRowKey = new StoredRowKey();
    private final Map<String, List<Reference>> references = new HashMap<>();
    private final Map<String, List<DBSEntityAttribute>> identities = new HashMap<>();
    // Tables with tables that inherit from them and are no partitions, filled with the references
    private final Set<String> inheritedTables = new HashSet<>();
    // Every row to delete, in the order found; a row may be found by several keys (a deleted result row by the values
    // of the result and by those read from the database)
    private final List<Node> nodes = new ArrayList<>();
    private final Map<RowKey, Node> nodesByKey = new HashMap<>();
    // The order of the first row of each group (table, referenced table, foreign key): runs of a step are sorted by it
    private final Map<String, Integer> groupOrder = new HashMap<>();
    private final Deque<Node> toExpand = new ArrayDeque<>();

    /**
     * @param rootIdentity the result's row identifier columns (the WHERE columns of the deleted rows' own statements)
     * @param deep         also the child rows of child rows, at every level; else only the rows that reference a deleted row
     */
    DeleteCascadePlanner(
        @NotNull DBCExecutionContext context,
        @NotNull DBSEntity rootEntity,
        @NotNull List<DBDAttributeBinding> rootIdentity,
        boolean deep
    ) throws DBException {
        this.context = context;
        this.rootEntity = rootEntity;
        this.deep = deep;
        List<DBSEntityAttribute> attributes = new ArrayList<>();
        for (DBDAttributeBinding binding : rootIdentity) {
            DBSEntityAttribute attribute = binding.getEntityAttribute();
            if (attribute == null) {
                throw new DBCException("Key column '" + binding.getName() + "' is not a column of table '"
                    + getTableName(rootEntity) + "': child rows can't be found");
            }
            attributes.add(attribute);
        }
        this.rootIdentity = attributes;
        identities.put(getTableName(rootEntity), attributes);
    }

    /**
     * Reads the child rows of the deleted rows and orders every delete.
     *
     * @param rootKeys the key values of each deleted result row, in the order of the rows
     */
    @NotNull
    List<PlannedDelete> plan(@NotNull DBRProgressMonitor monitor, @NotNull List<List<DBDAttributeValue>> rootKeys) throws DBException {
        if (DBExecUtils.isResultSetReadOnly(context)) {
            throw new DBCException("The connection is read-only: rows can't be deleted");
        }
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(context);
        // The read is rolled back: a statement of the user must not get in between
        try (DBCSession session = context.openSession(monitor, DBCExecutionPurpose.UTIL, "Read child rows of deleted rows");
             DBCTransactionManager.ConnectionHold hold = txnManager == null ? null : txnManager.holdConnection(session)
        ) {
            boolean ownTransaction = false;
            DBCSavepoint savepoint = null;
            if (txnManager != null && txnManager.isSupportsTransactions() && !txnManager.isAutoCommit()) {
                // A savepoint itself opens a transaction on Oracle and SQL Server: taken only when the transaction may hold the user's work
                ownTransaction = QMUtils.isNothingToLose(context);
                if (!ownTransaction) {
                    savepoint = setReadSavepoint(monitor);
                }
            } else if (QMUtils.isAutoCommitTransactionOpen(context)) {
                savepoint = setReadSavepoint(monitor);
            }
            boolean readFailed = true;
            try {
                readRows(session, rootKeys);
                readFailed = false;
            } finally {
                if (ownTransaction || readFailed && savepoint != null) {
                    // Only the read is undone: the whole transaction when it held nothing to lose before, since it would stay
                    // open when the user cancels the save and keep locks on the tables. Else only a failed read, back to the
                    // savepoint (PostgreSQL leaves the whole transaction aborted after it)
                    try {
                        if (ownTransaction) {
                            txnManager.rollback(session, null);
                        } else {
                            SessionSavepoints.rollback(session, savepoint);
                        }
                    } catch (Throwable rollbackError) {
                        log.debug("Can't roll back the read of child rows", rollbackError);
                    }
                }
                if (savepoint != null) {
                    try {
                        SessionSavepoints.release(monitor, savepoint);
                    } catch (Throwable releaseError) {
                        // Oracle and SQL Server have no release: their savepoint stays until the transaction ends
                        log.debug("Can't release the savepoint of the read of child rows: " + releaseError.getMessage());
                    }
                }
            }
        }
        return order(monitor);
    }

    private void readRows(@NotNull DBCSession session, @NotNull List<List<DBDAttributeValue>> rootKeys) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        checkInheritingTables(monitor, rootEntity);
        String rootTable = getRowTable(monitor, rootEntity);
        // The deleted result rows first: a child row that is one of them is the same row
        List<Node> roots = new ArrayList<>();
        for (int i = 0; i < rootKeys.size(); i++) {
            // A key that looks like another row's would find the child rows of that one
            StoredRowKey.Result storedKey = storedRowKey.find(session, rootEntity, rootKeys.get(i));
            if (storedKey.match() == StoredRowKey.Match.SEVERAL) {
                throw StoredRowKey.refuse(rootEntity, rootKeys.get(i));
            }
            List<DBDAttributeValue> keys = storedKey.key();
            List<Object> keyValues = new ArrayList<>();
            for (DBDAttributeValue key : keys) {
                keyValues.add(key.getValue());
            }
            Map<String, Object> values = new HashMap<>();
            for (int k = 0; k < rootIdentity.size(); k++) {
                values.put(rootIdentity.get(k).getName(), keyValues.get(k));
            }
            Node root = new Node(nodes.size(), i, i, rootEntity, values, keys, null,
                NLS.bind(DataMessages.controls_resultset_delete_cascade_deleted_rows, getTableName(rootEntity)));
            nodes.add(root);
            nodesByKey.putIfAbsent(new RowKey(rootTable, normalize(keyValues)), root);
            roots.add(root);
        }
        for (Node root : roots) {
            checkCanceled(monitor);
            // The values of the columns that child rows reference, as the database has them now
            List<Map<String, Object>> rows = readRows(session, rootEntity, rootIdentity, getValues(root, rootIdentity), getReadColumns(monitor, rootEntity));
            if (!rows.isEmpty()) {
                root.values.putAll(rows.getFirst());
                // The row's key as a child row read from the database has it (the result may hold the values in other types)
                nodesByKey.putIfAbsent(new RowKey(rootTable, normalize(getValues(root, rootIdentity))), root);
                toExpand.add(root);
            }
        }
        while (!toExpand.isEmpty()) {
            checkCanceled(monitor);
            expand(session, toExpand.poll());
        }
    }

    /**
     * Finds the rows that reference the given row and adds them to the plan.
     */
    private void expand(@NotNull DBCSession session, @NotNull Node parent) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        for (Reference reference : getReferences(monitor, parent.entity)) {
            checkCanceled(monitor);
            List<Object> parentValues = getValues(parent, reference.parentAttributes);
            if (parentValues.stream().anyMatch(DBUtils::isNullValue)) {
                // A NULL is never referenced
                continue;
            }
            DBSEntity child = reference.child;
            String childTable = getTableName(child);
            if (!(child instanceof DBSDataManipulator) || !(child instanceof DBSDataContainer)) {
                throw new DBCException("Table '" + childTable + "' doesn't support data manipulation: its rows that reference '"
                    + getTableName(parent.entity) + "' can't be deleted");
            }
            String fkName = reference.association.getName();
            String group = childTable + '\u0000' + getTableName(parent.entity) + '\u0000' + fkName;
            List<DBSEntityAttribute> identity = getIdentity(monitor, child);
            if (identity.isEmpty()) {
                addKeylessRows(session, parent, reference, parentValues, group);
                continue;
            }
            String comment = NLS.bind(DataMessages.controls_resultset_delete_cascade_child_rows,
                new Object[]{childTable, getTableName(parent.entity), fkName});
            List<Map<String, Object>> rows = readRows(session, child, reference.childAttributes, parentValues, getReadColumns(monitor, child));
            if (rows.isEmpty()) {
                continue;
            }
            checkInheritingTables(monitor, child);
            String rowTable = getRowTable(monitor, child);
            for (Map<String, Object> row : rows) {
                List<Object> identityValues = new ArrayList<>();
                for (DBSEntityAttribute attribute : identity) {
                    identityValues.add(row.get(attribute.getName()));
                }
                RowKey key = new RowKey(rowTable, normalize(identityValues));
                Node node = nodesByKey.get(key);
                if (node == parent) {
                    // The row references itself: its own statement deletes it
                    continue;
                }
                if (node == null) {
                    List<DBDAttributeValue> keys = new ArrayList<>();
                    for (int i = 0; i < identity.size(); i++) {
                        keys.add(new DBDAttributeValue(identity.get(i), identityValues.get(i)));
                    }
                    node = addNode(key, parent, child, row, keys, group, comment);
                    if (deep) {
                        toExpand.add(node);
                    }
                }
                node.parents.add(parent);
                parent.children.add(node);
            }
        }
    }

    /**
     * The rows of a table without a unique key that reference the row: one statement by the foreign key's values.
     */
    private void addKeylessRows(
        @NotNull DBCSession session,
        @NotNull Node parent,
        @NotNull Reference reference,
        @NotNull List<Object> parentValues,
        @NotNull String group
    ) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        DBSEntity child = reference.child;
        String childTable = getTableName(child);
        if (deep && !getReferences(monitor, child).isEmpty()) {
            throw new DBCException("Table '" + childTable + "' has no unique key but is referenced by other tables: "
                + "its rows that reference '" + getTableName(parent.entity) + "' can't be deleted with their child rows");
        }
        RowKey key = new RowKey(group, normalize(parentValues));
        if (nodesByKey.containsKey(key)) {
            return;
        }
        long count = ((DBSDataContainer) child).countData(new AbstractExecutionSource((DBSDataContainer) child, context, this),
            session, createFilter(reference.childAttributes, parentValues), DBSDataContainer.FLAG_NONE);
        if (count <= 0) {
            return;
        }
        checkInheritingTables(monitor, child);
        List<DBDAttributeValue> keys = new ArrayList<>();
        for (int i = 0; i < parentValues.size(); i++) {
            keys.add(new DBDAttributeValue(reference.childAttributes.get(i), parentValues.get(i)));
        }
        String comment = NLS.bind(DataMessages.controls_resultset_delete_cascade_keyless_rows,
            new Object[]{childTable, getTableName(parent.entity), reference.association.getName(), count});
        Node node = addNode(key, parent, child, Map.of(), keys, group + '\u0000' + nodes.size(), comment);
        node.parents.add(parent);
        parent.children.add(node);
    }

    @NotNull
    private Node addNode(
        @NotNull RowKey key,
        @NotNull Node parent,
        @NotNull DBSEntity entity,
        @NotNull Map<String, Object> values,
        @NotNull List<DBDAttributeValue> keys,
        @NotNull String group,
        @NotNull String comment
    ) {
        Node node = new Node(nodes.size(), -1, parent.rootRow, entity, values, keys, group, comment);
        nodes.add(node);
        nodesByKey.put(key, node);
        groupOrder.putIfAbsent(group, node.order);
        return node;
    }

    /**
     * Orders the deletes: a row after every row that references it. Rows that become free at the same step go together,
     * grouped by table and reference, so that one comment line describes a run of statements.
     */
    @NotNull
    private List<PlannedDelete> order(@NotNull DBRProgressMonitor monitor) throws DBException {
        Map<Node, Integer> waiting = new HashMap<>();
        List<Node> ready = new ArrayList<>();
        for (Node node : nodes) {
            waiting.put(node, node.children.size());
            if (node.children.isEmpty()) {
                ready.add(node);
            }
        }
        List<PlannedDelete> result = new ArrayList<>();
        // The group of the statement before: a comment starts each run of statements of one group
        String lastGroup = null;
        while (!ready.isEmpty()) {
            // Child rows first within a step, by the group they were found in; the deleted result rows last, in their order
            ready.sort((a, b) -> {
                if ((a.rootIndex >= 0) != (b.rootIndex >= 0)) {
                    return a.rootIndex >= 0 ? 1 : -1;
                }
                int byGroup = a.group == null || b.group == null ? 0 : Integer.compare(groupOrder.get(a.group), groupOrder.get(b.group));
                return byGroup != 0 ? byGroup : Integer.compare(a.order, b.order);
            });
            List<Node> next = new ArrayList<>();
            for (Node node : ready) {
                String group = node.group == null ? "" : node.group;
                String comment = group.equals(lastGroup) ? null : node.comment;
                if (comment != null && node.rootIndex >= 0 && result.stream().noneMatch(d -> d.rootIndex() < 0)) {
                    // Without child rows before them the deleted rows need no comment
                    comment = null;
                }
                lastGroup = group;
                // Only a child row found by its unique key has the values that were read
                boolean forSeveralRows = node.rootIndex < 0 && node.values.isEmpty();
                boolean keyChecked = node.rootIndex < 0 && !forSeveralRows && !isOneRowKey(monitor, node);
                result.add(new PlannedDelete(node.rootIndex, node.rootRow, node.rootIndex >= 0 ? null : node.entity, node.keys,
                    keyChecked, forSeveralRows, comment));
                for (Node parent : node.parents) {
                    int left = waiting.merge(parent, -1, Integer::sum);
                    if (left == 0) {
                        next.add(parent);
                    }
                }
            }
            ready = next;
        }
        if (result.size() < nodes.size()) {
            Set<String> tables = new TreeSet<>();
            for (Node node : nodes) {
                if (waiting.get(node) > 0) {
                    tables.add(getTableName(node.entity));
                }
            }
            throw new DBCException("Rows of " + String.join(", ", tables) + " reference each other in a cycle: "
                + "they can't be deleted with their child rows one statement after another");
        }
        return result;
    }

    /**
     * Reads the given columns of the rows whose columns {@code filterAttributes} have the given values.
     */
    @NotNull
    private List<Map<String, Object>> readRows(
        @NotNull DBCSession session,
        @NotNull DBSEntity entity,
        @NotNull List<DBSEntityAttribute> filterAttributes,
        @NotNull List<Object> filterValues,
        @NotNull Collection<DBSEntityAttribute> columns
    ) throws DBException {
        DBSDataContainer container = (DBSDataContainer) entity;
        RowsReceiver receiver = new RowsReceiver(entity, columns);
        container.readData(new AbstractExecutionSource(container, context, this), session, receiver,
            createFilter(filterAttributes, filterValues), 0, 0, DBSDataContainer.FLAG_NONE, 0);
        for (Map<String, Object> row : receiver.rows) {
            List<DBDAttributeValue> shown = new ArrayList<>();
            for (DBSEntityAttribute column : columns) {
                shown.add(new DBDAttributeValue(column, row.get(column.getName())));
            }
            StoredRowKey.Result stored = storedRowKey.find(session, entity, shown);
            if (stored.match() == StoredRowKey.Match.SEVERAL) {
                throw StoredRowKey.refuse(entity, shown);
            }
            for (DBDAttributeValue value : stored.key()) {
                row.put(value.getAttribute().getName(), value.getValue());
            }
        }
        return receiver.rows;
    }

    @NotNull
    private static DBDDataFilter createFilter(@NotNull List<DBSEntityAttribute> attributes, @NotNull List<Object> values) {
        List<DBDAttributeConstraint> constraints = new ArrayList<>();
        for (int i = 0; i < attributes.size(); i++) {
            DBDAttributeConstraint constraint = new DBDAttributeConstraint(attributes.get(i), i);
            constraint.setOperator(DBCLogicalOperator.EQUALS);
            constraint.setValue(values.get(i));
            constraint.setRowKey(true);
            constraints.add(constraint);
        }
        return new DBDDataFilter(constraints);
    }

    /**
     * The columns to read from a table's rows: its unique key and the columns its references point to.
     */
    @NotNull
    private Collection<DBSEntityAttribute> getReadColumns(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        Map<String, DBSEntityAttribute> columns = new LinkedHashMap<>();
        for (DBSEntityAttribute attribute : getIdentity(monitor, entity)) {
            columns.put(attribute.getName(), attribute);
        }
        if (deep || entity == rootEntity) {
            for (Reference reference : getReferences(monitor, entity)) {
                for (DBSEntityAttribute attribute : reference.parentAttributes) {
                    columns.putIfAbsent(attribute.getName(), attribute);
                }
            }
        }
        return columns.values();
    }

    /**
     * The unique key that names one row of the table: the result's row identifier for the result's table, else its
     * best identifier (primary key, else a unique key or index); empty if it has none.
     */
    @NotNull
    private List<DBSEntityAttribute> getIdentity(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        String table = getTableName(entity);
        List<DBSEntityAttribute> identity = identities.get(table);
        if (identity == null) {
            // The best identifier may be another unique index than the primary key's, and hold for a part of the rows only
            DBSEntityReferrer primaryKey = getPrimaryKey(monitor, entity);
            identity = new ArrayList<>(primaryKey != null
                ? DBUtils.getEntityAttributes(monitor, primaryKey)
                : DBUtils.getBestTableIdentifier(monitor, entity));
            identities.put(table, identity);
        }
        return identity;
    }

    /**
     * The keys of a child row are the primary key of its table, the database holds that key for one row, and no value is
     * NULL. The rows of the result's own table are found by the result's key, which may be another unique key.
     */
    private static boolean isOneRowKey(@NotNull DBRProgressMonitor monitor, @NotNull Node node) throws DBException {
        DBSEntityReferrer primaryKey = getPrimaryKey(monitor, node.entity);
        if (primaryKey == null || node.keys.stream().anyMatch(key -> DBUtils.isNullValue(key.getValue()))) {
            return false;
        }
        Set<String> keyColumns = new TreeSet<>();
        for (DBDAttributeValue key : node.keys) {
            keyColumns.add(key.getAttribute().getName());
        }
        Set<String> primaryColumns = new TreeSet<>();
        for (DBSEntityAttribute attribute : DBUtils.getEntityAttributes(monitor, primaryKey)) {
            primaryColumns.add(attribute.getName());
        }
        return primaryColumns.equals(keyColumns) && !primaryKey.canMatchSeveralRows(monitor);
    }

    /**
     * The primary key of the table if it names its rows, or null.
     */
    @Nullable
    private static DBSEntityReferrer getPrimaryKey(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        Collection<? extends DBSEntityConstraint> constraints = entity.getConstraints(monitor);
        if (constraints != null) {
            for (DBSEntityConstraint constraint : constraints) {
                if (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY && constraint instanceof DBSEntityReferrer primaryKey
                    && DBUtils.isIdentifierConstraint(monitor, constraint)) {
                    return primaryKey;
                }
            }
        }
        return null;
    }

    /**
     * The foreign keys that reference the table and that the database does not resolve by changing the child row (SET NULL,
     * SET DEFAULT). Of a key that a partitioned table and its partitions have, only the one of the partitioned table.
     */
    @NotNull
    private List<Reference> getReferences(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        String table = getTableName(entity);
        List<Reference> result = references.get(table);
        if (result != null) {
            return result;
        }
        result = new ArrayList<>();
        Collection<? extends DBSEntityAssociation> associations = entity.getReferences(monitor);
        if (associations != null) {
            for (DBSEntityAssociation association : associations) {
                if (association.getConstraintType() == DBSEntityConstraintType.INHERITANCE) {
                    if (association.getParentObject() instanceof DBSEntity inheriting && !isPartition(monitor, inheriting)) {
                        inheritedTables.add(table);
                    }
                    continue;
                }
                if (association instanceof DBSTableForeignKey foreignKey && isResolvedByDatabase(foreignKey.getDeleteRule())) {
                    continue;
                }
                if (!(association instanceof DBSEntityReferrer referrer) || !(association.getParentObject() instanceof DBSEntity child)) {
                    log.debug("Reference '" + association.getName() + "' has no columns: not followed");
                    continue;
                }
                List<? extends DBSEntityAttributeRef> childRefs = referrer.getAttributeReferences(monitor);
                List<? extends DBSEntityAttributeRef> parentRefs = null;
                DBSEntityConstraint referenced = association.getReferencedConstraint();
                if (referenced instanceof DBSEntityReferrer referencedReferrer) {
                    parentRefs = referencedReferrer.getAttributeReferences(monitor);
                }
                List<DBSEntityAttribute> childAttributes = new ArrayList<>();
                List<DBSEntityAttribute> parentAttributes = new ArrayList<>();
                if (childRefs != null) {
                    for (int i = 0; i < childRefs.size(); i++) {
                        DBSEntityAttributeRef childRef = childRefs.get(i);
                        DBSEntityAttribute parentAttribute = childRef instanceof DBSTableForeignKeyColumn column
                            ? column.getReferencedColumn()
                            : parentRefs != null && parentRefs.size() == childRefs.size() ? parentRefs.get(i).getAttribute() : null;
                        if (childRef.getAttribute() == null || parentAttribute == null) {
                            childAttributes.clear();
                            break;
                        }
                        // The child rows are found by it
                        DBStructUtils.checkWrittenNames(monitor, childRef.getAttribute());
                        childAttributes.add(childRef.getAttribute());
                        parentAttributes.add(parentAttribute);
                    }
                }
                if (childAttributes.isEmpty()) {
                    throw new DBCException("Can't read the columns of foreign key '" + association.getName() + "' of table '"
                        + getTableName(child) + "'");
                }
                result.add(new Reference(association, child, childAttributes, parentAttributes));
            }
            List<Reference> all = List.copyOf(result);
            for (Reference reference : all) {
                if (!isInherited(reference.association)) {
                    continue;
                }
                DBSEntity partitioned = getPartitionedTable(monitor, reference.child);
                while (partitioned != null) {
                    if (hasSameKey(all, partitioned, reference)) {
                        // The rows of the partition are read through the table it belongs to
                        result.remove(reference);
                        break;
                    }
                    partitioned = getPartitionedTable(monitor, partitioned);
                }
            }
        }
        references.put(table, result);
        return result;
    }

    private static boolean hasSameKey(@NotNull List<Reference> references, @NotNull DBSEntity child, @NotNull Reference key) {
        return references.stream().anyMatch(reference -> getTableName(reference.child).equals(getTableName(child))
            && getNames(reference.childAttributes).equals(getNames(key.childAttributes))
            && getNames(reference.parentAttributes).equals(getNames(key.parentAttributes)));
    }

    @NotNull
    private static List<String> getNames(@NotNull List<DBSEntityAttribute> attributes) {
        return attributes.stream().map(DBSEntityAttribute::getName).toList();
    }

    /**
     * Refuses a table that other tables inherit from without being its partitions: a statement on it also reaches their rows,
     * which neither its unique key nor the foreign keys cover.
     */
    private void checkInheritingTables(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        getReferences(monitor, entity);
        if (inheritedTables.contains(getTableName(entity))) {
            throw new DBCException(NLS.bind(DataMessages.controls_resultset_delete_cascade_inherited_table, getTableName(entity)));
        }
    }

    /**
     * The table that names a row found through the given table: the topmost partitioned table with the same unique key, since
     * the same row can be found through it and through its partitions.
     */
    @NotNull
    private String getRowTable(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        if (!(entity instanceof DBSTablePartition) && !hasInheritedKey(entity.getConstraints(monitor))) {
            return getTableName(entity);
        }
        List<String> key = getNames(getIdentity(monitor, entity));
        DBSEntity result = entity;
        DBSEntity partitioned = getPartitionedTable(monitor, entity);
        while (partitioned != null && getNames(getIdentity(monitor, partitioned)).equals(key)) {
            result = partitioned;
            partitioned = getPartitionedTable(monitor, partitioned);
        }
        return getTableName(result);
    }

    /**
     * The table that the given table is a partition of, or null.
     */
    @Nullable
    private static DBSEntity getPartitionedTable(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        for (DBSEntityAssociation association : CommonUtils.safeCollection(entity.getAssociations(monitor))) {
            if (association.getConstraintType() == DBSEntityConstraintType.INHERITANCE) {
                return isPartition(monitor, entity) ? association.getAssociatedEntity() : null;
            }
        }
        return null;
    }

    /**
     * Whether a table that inherits from another one is its partition. A partition that has partitions itself is no
     * {@link DBSTablePartition} on PostgreSQL; its keys tell: a partition takes over the unique and foreign keys of the
     * partitioned table, a table made with INHERITS none of them.
     */
    private static boolean isPartition(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) throws DBException {
        return entity instanceof DBSTablePartition
            || hasInheritedKey(entity.getConstraints(monitor))
            || hasInheritedKey(entity.getAssociations(monitor));
    }

    private static boolean hasInheritedKey(@Nullable Collection<? extends DBSEntityConstraint> constraints) {
        return CommonUtils.safeCollection(constraints).stream().anyMatch(constraint -> isInherited(constraint)
            && (constraint.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY
            || constraint.getConstraintType() == DBSEntityConstraintType.UNIQUE_KEY
            || constraint.getConstraintType() == DBSEntityConstraintType.FOREIGN_KEY));
    }

    private static boolean isInherited(@NotNull DBSEntityConstraint constraint) {
        return constraint instanceof DBPInheritedObject inherited && inherited.isInherited();
    }

    private static boolean isResolvedByDatabase(@NotNull DBSForeignKeyModifyRule rule) {
        return DBSForeignKeyModifyRule.SET_NULL.getId().equals(rule.getId())
            || DBSForeignKeyModifyRule.SET_DEFAULT.getId().equals(rule.getId());
    }

    @NotNull
    private static List<Object> getValues(@NotNull Node node, @NotNull List<DBSEntityAttribute> attributes) throws DBException {
        List<Object> values = new ArrayList<>();
        for (DBSEntityAttribute attribute : attributes) {
            if (!node.values.containsKey(attribute.getName())) {
                throw new DBCException("Column '" + attribute.getName() + "' of table '" + getTableName(node.entity) + "' was not read");
            }
            values.add(node.values.get(attribute.getName()));
        }
        return values;
    }

    /**
     * Key values that compare by content (binary keys are arrays).
     */
    @NotNull
    private static List<Object> normalize(@NotNull List<Object> values) {
        List<Object> result = new ArrayList<>(values.size());
        for (Object value : values) {
            result.add(value instanceof byte[] bytes ? ByteBuffer.wrap(bytes.clone()) : value);
        }
        return result;
    }

    @NotNull
    private static String getTableName(@NotNull DBSEntity entity) {
        return DBUtils.getObjectFullName(entity, DBPEvaluationContext.UI);
    }

    private static void checkCanceled(@NotNull DBRProgressMonitor monitor) throws DBInterruptedException {
        if (monitor.isCanceled()) {
            throw new DBInterruptedException("Reading child rows was canceled");
        }
    }

    @Nullable
    private DBCSavepoint setReadSavepoint(@NotNull DBRProgressMonitor monitor) {
        try {
            return SessionSavepoints.set(monitor, context);
        } catch (Throwable e) {
            log.debug("Can't set a savepoint before the read of child rows: " + e.getMessage());
            return null;
        }
    }

    /**
     * Keeps the given columns of the rows read, by column name.
     */
    private static final class RowsReceiver implements DBDDataReceiver {
        private final DBSEntity entity;
        private final Collection<DBSEntityAttribute> columns;
        private final List<Map<String, Object>> rows = new ArrayList<>();
        private final Map<String, Integer> indexes = new HashMap<>();
        private List<? extends DBCAttributeMetaData> metaAttributes = List.of();

        RowsReceiver(@NotNull DBSEntity entity, @NotNull Collection<DBSEntityAttribute> columns) {
            this.entity = entity;
            this.columns = columns;
        }

        @Override
        public void fetchStart(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, long offset, long maxRows) throws DBException {
            metaAttributes = resultSet.getMeta().getAttributes();
            for (DBSEntityAttribute column : columns) {
                int index = -1;
                for (int i = 0; i < metaAttributes.size() && index < 0; i++) {
                    if (column.getName().equals(metaAttributes.get(i).getName())) {
                        index = i;
                    }
                }
                for (int i = 0; i < metaAttributes.size() && index < 0; i++) {
                    if (column.getName().equalsIgnoreCase(metaAttributes.get(i).getName())) {
                        index = i;
                    }
                }
                if (index < 0) {
                    throw new DBCException("Column '" + column.getName() + "' of table '" + getTableName(entity) + "' was not read");
                }
                indexes.put(column.getName(), index);
            }
        }

        @Override
        public void fetchRow(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) throws DBException {
            Map<String, Object> row = new HashMap<>();
            for (Map.Entry<String, Integer> entry : indexes.entrySet()) {
                DBCAttributeMetaData attribute = metaAttributes.get(entry.getValue());
                row.put(entry.getKey(), DBUtils.findValueHandler(session, attribute).fetchValueObject(session, resultSet, attribute, entry.getValue()));
            }
            rows.add(row);
        }

        @Override
        public void fetchEnd(@NotNull DBCSession session, @NotNull DBCResultSet resultSet) {
        }

        @Override
        public void close() {
        }
    }
}
