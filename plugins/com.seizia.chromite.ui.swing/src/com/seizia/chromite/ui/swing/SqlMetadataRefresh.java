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

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.utils.Pair;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.DBPEvent;
import com.seizia.chromite.model.DBPRefreshableObject;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionContextDefaults;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.navigator.DBNDatabaseNode;
import com.seizia.chromite.model.navigator.DBNEvent;
import com.seizia.chromite.model.navigator.DBNNode;
import com.seizia.chromite.model.navigator.DBNUtils;
import com.seizia.chromite.model.runtime.AbstractJob;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLMetadataRefreshTargetResolver;
import com.seizia.chromite.model.sql.SQLMetadataRefreshTargetResolver.RefreshTarget;
import com.seizia.chromite.model.sql.SQLObjectOperation;
import com.seizia.chromite.model.sql.SQLQuery;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.semantics.SQLObjectOperationRecognizer;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBSObjectContainer;
import com.seizia.chromite.model.struct.rdb.DBSCatalog;
import com.seizia.chromite.model.struct.rdb.DBSSchema;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Object Explorer after DDL in a query window: reads again the schemas, databases or connections whose objects a
 * statement of the window created, changed or dropped.
 *
 * 설계:
 * <ul>
 *     <li>SWT {@code SQLMetadataRefreshCoordinator}(ui.editors.sql, 삭제됨)와 같은 모델 부품을 쓴다. 문장이 성공하면 LSM 파서로 바뀐
 *     개체를 찾고({@link SQLObjectOperationRecognizer#recognizeAll}) 그 개체를 담는 가장 좁은 그릇(스키마, DB, 연결 전체)을
 *     {@link SQLMetadataRefreshTargetResolver}로 정한다. 이름을 생략한 개체는 실행한 세션의 기본 DB/스키마에 있다.</li>
 *     <li>CREATE, ALTER, DROP, RENAME 낱말이 없는 문장은 파서를 부르지 않는다. 긴 스크립트의 SELECT·DML마다 파서를 돌리지 않기 위해서다.</li>
 *     <li>DDL 문법이 아닌 이름 바꾸기는 글에서 읽는다({@link #recognizeRenameProcedure}, {@link #recognizeRenameWithoutKind}).
 *     SQL Server·Sybase는 시스템 프로시저 호출({@code EXEC sp_rename 'dbo.t', 't2'})로 이름을 바꾸어 위 낱말도 LSM 문법의 문장도 없고,
 *     Oracle·Altibase의 {@code RENAME old TO new}는 개체 종류가 없어 인식기({@link SQLObjectOperationRecognizer})가 개체를 찾지 않는다.
 *     다시 읽을 그릇만 알면 되므로 여기서 이름만 읽어 같은 그릇 해석({@link SQLMetadataRefreshTargetResolver})에 넘긴다.
 *     종류는 그릇을 고르는 데만 쓰므로 표로 둔다(이름이 가리키는 스키마를 다시 읽음).</li>
 *     <li>다시 읽기는 실행이 끝나고 세션에 열린 트랜잭션이 없을 때 한다. 수동 커밋 세션의 DDL은 탐색기의 메타데이터 연결에서
 *     커밋 전에 보이지 않으므로(PostgreSQL, SQL Server는 DDL도 트랜잭션 안), 지금 다시 읽으면 바뀌지 않은 목록을 읽는다.
 *     그래서 커밋하거나 롤백해 트랜잭션이 끝난 뒤(어디서 끝내든: Query 메뉴, 상태 줄, 유휴 트랜잭션 알림, 스크립트의 COMMIT) 읽는다.
 *     SWT는 같은 이유로 트랜잭션 조정기({@code SQLMetadataRefreshTransactionCoordinator})를 두었다.</li>
 *     <li>탐색기에 이미 있는 노드만 다시 읽는다({@link DBNNode#refreshNode}, 위쪽 노드를 먼저, 다시 읽은 노드 아래는 건너뜀). 노드가 아직 없으면
 *     모델의 캐시만 비운다({@link DBPRefreshableObject#refreshObject}). 펼치지 않은 탐색기 가지를 읽으려고 서버를 부르지 않기 위해서다.
 *     다시 읽은 뒤에는 세션의 기본 DB/스키마 객체를 다시 맞춘다(다시 읽은 그릇의 옛 객체를 가리키지 않게, SWT와 같음).</li>
 *     <li>설정은 두지 않는다(SWT의 "DDL 뒤 메타데이터 새로 고침" 알림·끄기 설정은 Swing에 없음). 실패는 기록만 하고 실행 결과를 바꾸지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/swing-query-commands.md "DDL 뒤 탐색기 갱신")
 * - 2026-12-20 SQL Server {@code sp_rename}·{@code sp_renamedb}와 종류 없는 {@code RENAME old TO new} 뒤에도 그 그릇을 다시 읽음
 *   (결함 598, docs/chromite/swing-query-commands.md "이름 바꾸기 문장 뒤 (결함 598)")
 * - 2026-12-20 이름 바꾸기 글 읽기가 사용자 글에서 되짚기(backtracking)로 오래 걸리지 않게 함: 문장 앞 공백·주석은 방언의 주석 표시로
 *   한 번 훑어 건너뛰고({@link #skipSpacesAndComments}), 나머지 패턴은 독점 수량자와 이름 길이 상한(128자)으로 되짚지 않음(CodeQL java/redos)
 */
final class SqlMetadataRefresh {

    private static final Log log = Log.getLog(SqlMetadataRefresh.class);

    // Statements without these words or a rename procedure call (RENAME_PROCEDURE) do not change metadata; the others are parsed
    // to find the objects
    private static final Pattern DDL_WORD = Pattern.compile("\\b(CREATE|ALTER|DROP|RENAME)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    // The patterns below run over the user's statement text, which can be long. So that a failed match costs time linear
    // in the text, a repeated part never overlaps the part after it, and names are read possessively (*+, ++) and at
    // most 128 characters long (the longest name SQL Server allows)

    // A plain or [quoted] T-SQL name
    private static final String TSQL_NAME = "(?:\\[[^\\]]{1,128}+]|[\\p{L}_][\\p{L}\\p{N}_$#@]{0,127}+)"; //$NON-NLS-1$
    // A call of the rename procedure of SQL Server and Sybase, optionally in another database: [EXEC] [db.[schema].|schema.]sp_rename.
    // It starts only where a name starts, so a long word is not tried again from each of its letters
    private static final Pattern RENAME_PROCEDURE = Pattern.compile(
        "(?<![\\p{L}\\p{N}_@#$.\\]\"])(?:(?<db>" + TSQL_NAME + ")\\s*+\\.\\s*+(?:" + TSQL_NAME + "\\s*+)?\\.\\s*+|" + TSQL_NAME + "\\s*+\\.\\s*+)?" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            + "\\[?(?<procedure>sp_renamedb|sp_rename)]?(?![\\w$#@])", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE);
    // One argument of the rename procedure: a string literal, positional or named (@objname = N'dbo.t'); '' is a quote in it
    private static final Pattern RENAME_PROCEDURE_ARGUMENT = Pattern.compile(
        "\\s*+(?:@(?<parameter>\\w++)\\s*+=\\s*+)?N?'(?<value>[^']*+(?:''[^']*+)*+)'\\s*+", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    // The parameters of sp_rename in their order; sp_renamedb has @dbname, @newname
    private static final String[] RENAME_PROCEDURE_PARAMETERS = {"objname", "newname", "objtype"}; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    // One part of the object name a rename procedure gets: [quoted], "quoted" or plain
    private static final Pattern RENAME_NAME_PART = Pattern.compile("\\[(?:[^\\]]|]]){1,128}+]|\"[^\"]{1,128}+\"|[^.\\s]++"); //$NON-NLS-1$
    // RENAME without an object kind (Oracle, Altibase): a table, view, sequence or synonym of the session's schema. Matched
    // where skipSpacesAndComments stops, not after a repeated group of spaces and comments, which backtracks exponentially
    private static final Pattern RENAME_WITHOUT_KIND = Pattern.compile(
        "RENAME\\s++(?<name>\"[^\"]++\"|[\\p{L}_][\\p{L}\\p{N}_$#]*+)\\s++TO\\s", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$

    // Guarded by this: the containers to read again, per session, until the run and the session's transaction end
    private final Map<DBCExecutionContext, Set<RefreshTarget>> pending = new LinkedHashMap<>();

    /**
     * A statement succeeded (job thread): remembers the containers of the objects it changed.
     */
    void collect(@NotNull DBCSession session, @NotNull SQLQuery query) {
        String text = query.getText();
        boolean ddl = DDL_WORD.matcher(text).find();
        if (!ddl && !RENAME_PROCEDURE.matcher(text).find()) {
            return;
        }
        DBCExecutionContext context = session.getExecutionContext();
        try {
            List<SQLObjectOperation> operations = new ArrayList<>(recognizeRenameProcedure(text));
            if (ddl) {
                DBPDataSource dataSource = context.getDataSource();
                SQLDialect dialect = dataSource.getSQLDialect();
                SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
                syntaxManager.init(dialect, dataSource.getContainer().getPreferenceStore());
                List<SQLObjectOperation> recognized = SQLObjectOperationRecognizer.recognizeAll(dataSource, dialect, syntaxManager, query);
                operations.addAll(recognized.isEmpty() ? recognizeRenameWithoutKind(dialect, text) : recognized);
            }
            if (operations.isEmpty()) {
                return;
            }
            List<RefreshTarget> targets = new ArrayList<>();
            for (SQLObjectOperation operation : operations) {
                targets.add(SQLMetadataRefreshTargetResolver.createTarget(session.getProgressMonitor(), context, operation));
            }
            synchronized (this) {
                pending.computeIfAbsent(context, c -> new LinkedHashSet<>()).addAll(targets);
            }
        } catch (Throwable e) {
            log.debug("Can't find the objects a statement changed", e);
        }
    }

    /**
     * No run is going on and the window's session has no open transaction (EDT): reads the remembered containers again
     * in a job. Cheap when nothing is remembered.
     */
    void refreshPending() {
        Map<DBCExecutionContext, Set<RefreshTarget>> targets;
        synchronized (this) {
            if (pending.isEmpty()) {
                return;
            }
            targets = new LinkedHashMap<>(pending);
            pending.clear();
        }
        AbstractJob job = new AbstractJob("Refresh metadata after DDL") { //$NON-NLS-1$
            @NotNull
            @Override
            protected IStatus run(@NotNull DBRProgressMonitor monitor) {
                for (Map.Entry<DBCExecutionContext, Set<RefreshTarget>> entry : targets.entrySet()) {
                    try {
                        refresh(monitor, entry.getKey(), entry.getValue());
                    } catch (Throwable e) {
                        log.debug("Can't refresh the metadata after DDL", e);
                    }
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    /**
     * The window closes: nothing is read again for its session any more.
     */
    synchronized void clear() {
        pending.clear();
    }

    private static void refresh(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull Set<RefreshTarget> targets
    ) throws DBException {
        DBPDataSourceContainer container = context.getDataSource().getContainer();
        if (!context.isConnected() || !container.isConnected()) {
            return;
        }
        List<DBNDatabaseNode> nodes = new ArrayList<>();
        boolean cacheRefreshed = false;
        for (RefreshTarget target : targets) {
            DBSObject object = resolveTarget(monitor, context, target);
            if (object == null) {
                continue;
            }
            // Only a node Object Explorer has loaded; an unloaded branch reads the server when it is expanded
            DBNDatabaseNode node = DBNUtils.getNodeByObject(object);
            if (node != null && !node.isDisposed()) {
                if (!nodes.contains(node)) {
                    nodes.add(node);
                }
            } else if (object instanceof DBPRefreshableObject refreshable) {
                refreshable.refreshObject(monitor);
                cacheRefreshed = true;
            }
        }
        // Outer nodes first; a node inside a node that was read again is read with it
        nodes.sort(Comparator.comparingInt(SqlMetadataRefresh::getDepth));
        List<DBNDatabaseNode> refreshed = new ArrayList<>();
        for (DBNDatabaseNode node : nodes) {
            if (node.isDisposed() || refreshed.stream().anyMatch(node::isChildOf)) {
                continue;
            }
            node.refreshNode(monitor, DBNEvent.FORCE_REFRESH);
            refreshed.add(node);
        }
        if (cacheRefreshed) {
            container.fireEvent(new DBPEvent(DBPEvent.Action.OBJECT_UPDATE, container, DBPEvent.METADATA_REFRESH));
        }
        if (!refreshed.isEmpty() || cacheRefreshed) {
            // The session's default database and schema objects may belong to a container that was read again
            DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
            if (defaults != null && context.isConnected()) {
                DBUtils.refreshContextDefaultsAndReflect(monitor, defaults, context);
            }
        }
    }

    /**
     * The object of a refresh target, as SWT resolved it: the default catalog or schema of the session when the name is
     * the default's, else looked up by name; the narrowest container found when a name is not found.
     */
    @Nullable
    private static DBSObject resolveTarget(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext context,
        @NotNull RefreshTarget target
    ) throws DBException {
        DBSObjectContainer root = DBUtils.getAdapter(DBSObjectContainer.class, context.getDataSource());
        String catalogName;
        switch (target) {
            case RefreshTarget.DataSource ignored -> {
                return root;
            }
            case RefreshTarget.Catalog catalog -> catalogName = catalog.catalogName();
            case RefreshTarget.Schema schema -> catalogName = schema.catalogName();
        }
        DBCExecutionContextDefaults<?, ?> defaults = context.getContextDefaults();
        DBSCatalog defaultCatalog = defaults == null ? null : defaults.getDefaultCatalog();
        DBSObject catalog = defaultCatalog;
        if (catalogName != null && (defaultCatalog == null || !catalogName.equals(defaultCatalog.getName()))) {
            catalog = root == null ? null : root.getChild(monitor, catalogName);
        }
        if (target instanceof RefreshTarget.Catalog) {
            return catalog != null ? catalog : root;
        }
        if (catalogName != null && catalog == null) {
            return root;
        }
        String schemaName = ((RefreshTarget.Schema) target).schemaName();
        DBSSchema defaultSchema = defaults == null ? null : defaults.getDefaultSchema();
        if (defaultSchema != null && schemaName.equals(defaultSchema.getName()) && (catalogName == null || catalog == defaultCatalog)) {
            return defaultSchema;
        }
        DBSObjectContainer schemaContainer = catalog instanceof DBSObjectContainer objectContainer ? objectContainer : root;
        DBSObject schema = schemaContainer == null ? null : schemaContainer.getChild(monitor, schemaName);
        return schema != null ? schema : catalog != null ? catalog : root;
    }

    /**
     * The objects the calls of {@code sp_rename} and {@code sp_renamedb} in the statement rename (SQL Server, Sybase). A
     * column, index or statistics ({@code @objtype}) is renamed in its table, so the table's name is taken; a database
     * ({@code sp_renamedb}, or {@code @objtype = 'DATABASE'}) reads the connection again, as other database renames do. A
     * call in another database ({@code db.sys.sp_rename}) names that database: the object's schema in it when the name
     * has one, else the database. Arguments that are not string literals (variables) are not read.
     */
    @NotNull
    private static List<SQLObjectOperation> recognizeRenameProcedure(@NotNull String text) {
        List<SQLObjectOperation> operations = new ArrayList<>();
        Matcher call = RENAME_PROCEDURE.matcher(text);
        while (call.find()) {
            boolean database = call.group("procedure").equalsIgnoreCase("sp_renamedb"); //$NON-NLS-1$
            String objectName = null;
            String objectType = null;
            Matcher argument = RENAME_PROCEDURE_ARGUMENT.matcher(text);
            argument.region(call.end(), text.length());
            for (int index = 0; index < RENAME_PROCEDURE_PARAMETERS.length && argument.lookingAt(); index++) {
                String parameter = argument.group("parameter"); //$NON-NLS-1$
                String name = parameter == null ? RENAME_PROCEDURE_PARAMETERS[index] : parameter.toLowerCase(Locale.ENGLISH);
                String value = argument.group("value").replace("''", "'"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                if (name.equals("objname") || name.equals("dbname")) { //$NON-NLS-1$ //$NON-NLS-2$
                    objectName = value;
                } else if (name.equals("objtype")) { //$NON-NLS-1$
                    objectType = value.strip().toUpperCase(Locale.ENGLISH);
                }
                int next = argument.end();
                if (next >= text.length() || text.charAt(next) != ',') {
                    break;
                }
                argument.region(next + 1, text.length());
            }
            if (objectName == null) {
                continue;
            }
            List<String> nameParts = new ArrayList<>();
            Matcher part = RENAME_NAME_PART.matcher(objectName);
            while (part.find()) {
                nameParts.add(part.group());
            }
            if (database || "DATABASE".equals(objectType)) { //$NON-NLS-1$
                operations.add(new SQLObjectOperation(SQLObjectOperation.Operation.RENAME, SQLObjectOperation.ObjectKind.DATABASE, nameParts));
                continue;
            }
            if (!nameParts.isEmpty() && ("COLUMN".equals(objectType) || "INDEX".equals(objectType) || "STATISTICS".equals(objectType))) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                // schema.table.column: the table
                nameParts.removeLast();
            }
            if (nameParts.isEmpty()) {
                continue;
            }
            String databaseName = call.group("db"); //$NON-NLS-1$
            if (databaseName != null && nameParts.size() < 2) {
                // The schema of the object in the other database is the default schema there, which is not known here
                operations.add(new SQLObjectOperation(SQLObjectOperation.Operation.ALTER, SQLObjectOperation.ObjectKind.CATALOG, List.of(databaseName)));
                continue;
            }
            if (databaseName != null && nameParts.size() == 2) {
                nameParts.addFirst(databaseName);
            }
            operations.add(new SQLObjectOperation(SQLObjectOperation.Operation.RENAME, SQLObjectOperation.ObjectKind.TABLE, nameParts));
        }
        return operations;
    }

    /**
     * The object of {@code RENAME old TO new} (Oracle, Altibase), which has no object kind and renames an object of the
     * session's schema. The LSM grammar reads RENAME only with a kind ({@code RENAME TABLE}).
     */
    @NotNull
    private static List<SQLObjectOperation> recognizeRenameWithoutKind(@NotNull SQLDialect dialect, @NotNull String text) {
        Matcher matcher = RENAME_WITHOUT_KIND.matcher(text);
        matcher.region(skipSpacesAndComments(dialect, text, dialect.getStatementPrefixLength(text)), text.length());
        return matcher.lookingAt()
            ? List.of(new SQLObjectOperation(SQLObjectOperation.Operation.RENAME, SQLObjectOperation.ObjectKind.TABLE, List.of(matcher.group("name")))) //$NON-NLS-1$
            : List.of();
    }

    /**
     * The first position from {@code from} on that is neither white space nor a comment of the dialect. One pass over the
     * text: each character is looked at once, also when a comment is not closed.
     */
    private static int skipSpacesAndComments(@NotNull SQLDialect dialect, @NotNull String text, int from) {
        Pair<String, String> blockComment = dialect.getMultiLineComments();
        String[] lineComments = dialect.getSingleLineComments();
        int position = from;
        while (position < text.length()) {
            if (Character.isWhitespace(text.charAt(position))) {
                position++;
                continue;
            }
            int next = position;
            if (blockComment != null && !blockComment.getFirst().isEmpty() && text.startsWith(blockComment.getFirst(), position)) {
                int end = text.indexOf(blockComment.getSecond(), position + blockComment.getFirst().length());
                next = end < 0 ? text.length() : end + blockComment.getSecond().length();
            } else if (lineComments != null) {
                for (String lineComment : lineComments) {
                    if (!lineComment.isEmpty() && text.startsWith(lineComment, position)) {
                        int end = text.indexOf('\n', position + lineComment.length());
                        next = end < 0 ? text.length() : end + 1;
                        break;
                    }
                }
            }
            if (next == position) {
                return position;
            }
            position = next;
        }
        return position;
    }

    private static int getDepth(@NotNull DBNNode node) {
        int depth = 0;
        for (DBNNode parent = node.getParentNode(); parent != null; parent = parent.getParentNode()) {
            depth++;
        }
        return depth;
    }
}
