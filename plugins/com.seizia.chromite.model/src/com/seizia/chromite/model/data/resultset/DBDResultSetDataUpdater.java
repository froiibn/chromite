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
package com.seizia.chromite.model.data.resultset;

import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.DBValueFormatting;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.data.messages.DataMessages;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.*;
import com.seizia.chromite.model.impl.AbstractExecutionSource;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistActionComment;
import com.seizia.chromite.model.qm.QMUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.DBSDataContainer;
import com.seizia.chromite.model.struct.DBSDataManipulator;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityConstraint;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.rdb.DBSForeignKeyModifyRule;
import com.seizia.chromite.model.struct.rdb.DBSManipulationType;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableForeignKey;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSTrigger;
import com.seizia.chromite.model.struct.rdb.DBSView;
import com.seizia.chromite.model.virtual.DBVEntityConstraint;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Saves the edited rows of a result set: generates and runs their INSERT, UPDATE and DELETE statements.
 *
 * 설계: 트랜잭션 안의 저장(수동 커밋 세션, 저장이 자동 커밋을 잠시 끈 세션, 또는 자동 커밋에서 사용자가 BEGIN으로 연 트랜잭션
 * {@link QMUtils#isAutoCommitTransactionOpen})은 문장 앞에 저장점({@link SessionSavepoints})을 잡고, 문장이 실패하면 그 저장점까지만
 * 롤백한다. 실패한 저장이 되돌리는 것은 그 저장이 보낸 문장뿐이고, 사용자가 그 전에 같은 트랜잭션에서 한 일은 남는다(트랜잭션 안전 규칙,
 * 사용자 결정 2026-12-05 "명령이 자기 문장을 롤백"). 저장 전 트랜잭션이 잃을 것을 쥐지 않았으면(DB가 없다거나 쥔 것이 없다고, 또는 DB와
 * 쿼리 관리자가 조회만 했다고 답함) 그 트랜잭션은 저장의 것이므로 저장점 없이 실패할 때 통째로 롤백해 트랜잭션을 남기지 않는다.
 * 저장점을 만들 수 없는 드라이버에서 그 전 작업이 있을 수 있으면 아무것도 롤백하지 않는다({@link FailedSaveRollback#KEPT}): 되돌릴 수 있는 것은
 * 트랜잭션 전체뿐이라 사용자의 그 전 작업까지 지우게 되므로, 화면이 실패 뒤 롤백 / 유지를 묻는다(사용자 결정 2026-12-07 "B: 실패 뒤 묻기").
 * 저장점은 드라이버에 직접 만들어 보고 정한다({@code supportsSavepoints()}는 JDBC에서 늘 거짓이다. 열 값 목록 읽기({@code SQLQueryColumnValues})도 그 값을 묻지 않고,
 * 트랜잭션이 잃을 것을 쥐었을 때만 저장점을 만들어 보며, 쥐지 않았으면 저장점 없이 읽고 실패하면 트랜잭션 전체를 롤백한다). 무엇을 되돌렸는지는 {@link #getFailedSaveRollback()}로 넘겨 화면 알림이
 * 사실대로 말하게 한다(docs/chromite/swing-grid-editing.md "실패한 저장의 롤백").
 * 취소된 저장도 실패한 저장으로 끝낸다: 문장 사이나 마지막 문장 뒤에 취소를 알아채거나 취소가 저장점 놓기를 멈추면 같은 규칙으로 되돌리고
 * 취소 오류를 돌려준다.
 * 오류 없이 끝내면 실행된 문은 열린 트랜잭션에 남는데 호출한 쪽은 취소를 보고 모든 변경을 다시 저장할 것으로 남긴다.
 *
 * 변경 이력:
 * - 2026-11-12 Chromite: 저장 중 연결이 끊기면 다시 연결만 하고 저장을 다시 실행하지 않음({@code DBExecUtils.tryExecuteReconnectOnly},
 *   앱 변경 #86). 전에는 복구가 모든 문장을 다시 실행해, 자동 커밋이면 끊기기 전에 반영된 INSERT가 두 번 들어갔다
 *   (docs/chromite/transactions.md "연결이 끊긴 쿼리")
 * - 2026-12-06 실패한 저장은 저장 앞에 잡은 저장점까지만 롤백(앱 변경 290). 전에는 저장점을 {@code supportsSavepoints()}가 참일 때만
 *   잡아 JDBC에서는 늘 없었고, 실패하면 {@code Connection.rollback()}으로 수동 커밋 세션의 열린 트랜잭션 전체(그 전의 작업 포함)를 묻지 않고
 *   롤백했다. 저장점 필드를 실행마다 비우고, 서버가 이미 끝낸 트랜잭션은 롤백하지 않으며, 무엇을 되돌렸는지 알린다
 *   (docs/chromite/swing-grid-editing.md "실패한 저장의 롤백")
 * - 2026-12-06 저장 전 트랜잭션이 잃을 것을 쥐지 않았으면(없음, 쥔 것 없음, 조회만 함) 저장점 대신 실패할 때 트랜잭션 전체를 롤백
 *   (앱 변경 290 검토). 저장점까지만 되돌리면 쥔 것 없는 트랜잭션이 열린 채 남아 Oracle·SQL Server에서 "변경 있음"으로 보이고 커밋·롤백을
 *   물었다(SQL Server는 저장점이 트랜잭션을 열었다)
 * - 2026-12-07 저장점을 만들 수 없는 드라이버에서 그 전 작업이 있을 수 있는 트랜잭션은 롤백하지 않고 {@link FailedSaveRollback#KEPT}로 알림
 *   (앱 변경 293, 사용자 결정 "B: 실패 뒤 묻기"). 전에는 묻지 않고 트랜잭션 전체를 롤백하고 {@code TRANSACTION}으로 알렸다(그 값은 지움).
 *   서버가 이미 끝낸 트랜잭션은 이 경우에도 {@link FailedSaveRollback#SERVER_ENDED}
 * - 2026-12-07 "잃을 것 없음" 판단을 {@link QMUtils#isNothingToLose}로 옮김: 데이터 내보내기 원본 읽기도 같은 판단을 씀(앱 변경 291)
 * - 2026-12-07 취소된 저장을 실패한 저장처럼 되돌림({@link #cancelStatements}, 앱 변경 295). 전에는 문장 사이에서 취소를 알아채면 오류 없이
 *   돌아가 아무것도 되돌리지 않았다: 실행된 문이 수동 커밋 세션의 열린 트랜잭션에 남았는데 화면은 "이번 저장의 문만 롤백"이라 알리고
 *   모든 변경을 보류로 남겨, 다시 저장하면 같은 문을 또 보냈다. 마지막 문장 뒤의 취소와 저장점 놓기를 멈춘 취소(PostgreSQL은 그때
 *   트랜잭션을 중단시켰고 엔진은 성공으로 돌아갔다)도 같은 길로 끝낸다. 성공한 저장의 저장점은 그래서 finally가 아니라 성공 길에서 놓는다
 *   (docs/chromite/swing-grid-editing.md "실패한 저장의 롤백")
 * - 2026-12-07 클래스 설명과 {@code setSaveSavepoint} 주석: 열 값 목록 읽기도 {@code supportsSavepoints()}를 묻지 않는다(앱 변경 294 B). 전에는
 *   그 값을 켜면 열 값 목록의 저장점이 바뀐다고 적었다 (docs/chromite/swing-grid-column-filters.md "같은 실행 문맥인 이유")
 * - 2026-12-19 자식 행과 함께 지우기({@link #prepareDeleteCascade}, P41 결정 D26): 자식 행을 DB에서 읽어 모든 단계를 순서대로 지우는 계획
 *   ({@link DeleteCascadePlanner})을 기본 구현으로 둠. 전에는 빈 목록을 돌려주는 자리만 있어 켜면 지울 문장이 모두 사라졌고, 계획의 오류는
 *   로그에만 남기고 연쇄 없이 저장했다. 이제 오류는 저장 오류로 돌려준다. 미리 보기에서 만든 계획을 같은 객체의 저장이 다시 쓰고(보인 행이
 *   지울 행), 스크립트에는 자식 행 문장 앞에 주석 줄을 넣는다 (docs/chromite/swing-grid-editing.md "자식 행과 함께 지우기")
 * - 2026-12-19 새 행의 INSERT에 데이터베이스가 늘 값을 만드는 열({@code DBExecUtils.isGeneratedAlways})을 넣지 않음. 복제한 행은
 *   원본 행의 생성 열 값을 가져 서버가 거절했다 (결함 460, docs/chromite/swing-grid-editing.md "데이터베이스가 만드는 열")
 * - 2026-12-26 자동 커밋에서 사용자가 BEGIN으로 연 트랜잭션 안의 저장도 저장점까지만 롤백하고, 이때는 트랜잭션 전체를 롤백하지 않음(사용자가
 *   연 것이다). 저장점은 {@link SessionSavepoints}로 만듦 (작업 751, docs/chromite/swing-grid-editing.md "자동 커밋에서 BEGIN으로 연 트랜잭션 안의 저장")
 * - 2026-12-27 저장의 문장 앞뒤에서 같은 트랜잭션으로 일할 자리({@link #beforeStatements}, {@link #afterStatements}): 되돌리기 스크립트가 바뀔
 *   행의 값과 새 키를 읽는다. 오류는 실패한 문장처럼 저장을 되돌린다 (작업 766, docs/chromite/undo-script.md "결과 표의 저장")
 * - 2026-12-27 기본 키가 아닌 고유 키로 고치거나 지우기 전에 그 키의 행 수를 세고 여럿이면 저장을 실패로 끝냄({@link #checkKey}). 테이블
 *   일부에만 고유한 인덱스(부분 인덱스, 열과 콜레이션이 다른 인덱스)도 키로 쓰여, 한 행을 고치면 다른 행까지 바뀌었다. 문장이 바꾼 행 수로
 *   보지 않는 것은 트리거가 있으면 그 수가 다른 문장의 것일 수 있기 때문이다 (작업 798, docs/chromite/swing-grid-editing.md "키가 한 행을 가리키지 않을 때")
 * - 2026-12-27 상속하는 테이블이 있는 테이블({@link DBSDataManipulator#FEATURE_DATA_INHERITED_ROWS})은 기본 키의 행 수도 셈. PostgreSQL의 기본 키는
 *   INHERITS로 상속하는 테이블의 행에 걸리지 않아, 한 행을 고치거나 지우면 같은 키 값의 상속 행까지 바뀌었다 (작업 820, 같은 문서)
 * - 2026-12-27 기본 키라도 값이 NULL이거나 DB가 한 행을 보장하지 않으면({@link DBSEntityConstraint#canMatchSeveralRows}) 행 수를 셈. 꺼진
 *   제약 조건, 유효하지 않은 인덱스, 비교가 더 느슨한 콜레이션의 기본 키로 고치거나 지우면 다른 행까지 바뀌었다. 첫 문장 앞의 일(되돌리기
 *   스크립트의 읽기)이 그런 키 때문에 실패하면 그 오류 대신 키의 오류를 알림({@link #findKeyError}) (작업 828, 같은 문서)
 * - 2026-12-27 오류 없이 끝난 문장의 행이 저장되었는지 확인함({@link SavedRowCheck}). 0행을 바꾼 문장도 저장된 것으로 넘겨, 화면이 서버에 없는
 *   값을 저장된 것으로 보였다 (작업 930, 같은 문서 "행을 바꾸지 못한 저장")
 * - 2026-12-28 반올림되어 보이는 키는 첫 문장 앞에서 저장된 값으로 바꿈({@link #findStoredKeys}). MySQL·MariaDB의 FLOAT 키로 고치거나 지우면
 *   똑같이 보이는 다른 행이 바뀌거나 지워졌다 (작업 931, 같은 문서 "FLOAT 키로 찾는 행")
 * - 2026-12-28 처리기가 소수를 잘라 보낼 값은 저장하지 않음({@link #checkWrittenValues}). 정수 열에 넣은 2.7이 알림 없이 2로 저장되었다
 *   (작업 981, 같은 문서 "정수 열에 넣은 소수")
 * - 2026-12-28 한 행을 고치거나 지우는 문장이 여러 행을 바꾸었으면 저장을 실패로 끝내고 되돌림({@link #checkChangedRows}). 앱이 고유하다고 아는
 *   키와 가상 키는 세지 않으므로, 그 키가 여러 행에 맞으면 모두 바뀌고 저장되었다고 했다. 되돌릴 수 없는 곳에서는 첫 문장 앞에서 행 수를 셈
 *   ({@link #checkLastingChanges}) (작업 1032, 같은 문서 "여러 행을 바꾼 저장")
 * - 2026-12-29 새 행에서 사용자가 준 NULL({@link #isNullGiven})을 보내고 값이 없는 열은 INSERT에서 뺌. 표는 NULL을 보였는데 열의 기본값이
 *   저장되었다 (작업 1194, 같은 문서 "새 행의 NULL")
 * - 2026-12-29 SQL이 다른 열로 읽을 이름의 열을 쓰는 저장은 첫 문장 전에 거절함({@link #checkWrittenValues})
 *   (작업 979, docs/chromite/generic-keys.md "이름이 따옴표째인 열")
 */
public abstract class DBDResultSetDataUpdater<T extends DBDDataStatementInfo, R extends DBDValueRow, M extends DBDResultSetModel> {
    private static final Log log = Log.getLog(DBDResultSetDataUpdater.class);

    private static final int MAX_SHOWN_KEY_LENGTH = 100;

    public record ExecutionResult(@Nullable Throwable error) {
        public boolean isSuccess() {
            return error == null;
        }
    }

    /**
     * What a failed save in a transaction undid ({@link #rollbackChanges}).
     */
    public enum FailedSaveRollback {
        /** Nothing: no failure, no transaction (auto-commit), or a script. */
        NONE,
        /**
         * Only the save's statements are undone: rolled back to the savepoint taken before the save, or the transaction
         * that held nothing to lose before the save was rolled back as a whole.
         */
        OWN,
        /** The server had ended the transaction itself, with everything it held before the save. */
        SERVER_ENDED,
        /**
         * Nothing was undone: no savepoint (the driver has none) and the transaction may hold work from before the save.
         * The save's statements that ran before the failed one ({@link DBDDataStatementInfo#isExecuted()}) are still in
         * the open transaction with that work; the caller asks the user whether to roll back the whole transaction.
         */
        KEPT,
        /** The rollback failed: the save's statements before the failed one may still be in the transaction. */
        FAILED
    }

    private final DBCExecutionContext executionContext;
    private final List<DBEPersistAction> actions;
    protected boolean autocommit = true;
    // The save runs in a transaction: manual commit mode, or one the user began with a statement in auto-commit mode
    protected boolean inTransaction;
    protected DBCSavepoint savepoint;
    // The session's transaction held nothing to lose before the save: a failure rolls back the whole transaction
    protected boolean ownTransaction;
    @NotNull
    private FailedSaveRollback failedSaveRollback = FailedSaveRollback.NONE;
    protected final M model;
    protected final List<R> deletedRows = new ArrayList<>();
    protected final List<R> addedRows = new ArrayList<>();
    protected final List<R> changedRows = new ArrayList<>();
    private final List<DBDValue> clonedValues = new ArrayList<>();
    protected final Map<R, Map<DBDRowIdentifier, List<DBDAttributeBinding>>> rowIdentifiers = new LinkedHashMap<>();
    protected final List<T> updateStatements;
    protected final List<T> insertStatements;
    protected final List<T> deleteStatements;
    protected final DBCStatistics updateStats = new DBCStatistics();
    protected final DBCStatistics insertStats = new DBCStatistics();
    protected final DBCStatistics deleteStats = new DBCStatistics();
    // The deletes with child rows planned by the first preparation that asked for them; later preparations of this
    // updater (the save after its preview) run the same rows
    @Nullable
    private List<DeleteCascadePlanner.PlannedDelete> cascadePlan;
    private boolean cascadePlanDeep;
    // Asks the server about each table once in a save
    private StoredRowKey storedRowKey = new StoredRowKey();
    // The count of a DELETE may not tell of its row: a trigger is there, or another DELETE of this save may delete it too
    private boolean rowsReadBeforeDelete;

    public DBDResultSetDataUpdater(@NotNull M model, @Nullable DBCExecutionContext executionContext) {
        this.model = model;
        this.executionContext = executionContext;
        this.actions = new ArrayList<>();
        this.updateStatements = new ArrayList<>();
        this.insertStatements = new ArrayList<>();
        this.deleteStatements = new ArrayList<>();
    }

    @NotNull
    public DBCStatistics getUpdateStats() {
        return updateStats;
    }

    @NotNull
    public DBCStatistics getInsertStats() {
        return insertStats;
    }

    @NotNull
    public DBCStatistics getDeleteStats() {
        return deleteStats;
    }

    @NotNull
    public List<DBEPersistAction> getActions() {
        return actions;
    }

    public void prepareStatements(@NotNull DBRProgressMonitor monitor, @NotNull ResultSetSaveSettings settings) throws DBException {
        releasePreparedStatements();
        try {
            if (hasDeletes()) {
                prepareDeleteStatements(monitor, settings.isDeleteCascade(), settings.isDeepCascade());
            }
            if (hasInserts()) {
                prepareInsertStatements(monitor);
            }
            prepareUpdateStatements(monitor);
            checkWrittenValues(monitor);
        } catch (DBException | RuntimeException e) {
            releasePreparedStatements();
            throw e;
        }
    }

    /**
     * Before the transaction is touched and before anything is asked. The cells the user did not change are not written, and
     * neither is the old key of a row.
     */
    private void checkWrittenValues(@NotNull DBRProgressMonitor monitor) throws DBCException {
        for (List<T> statements : List.of(deleteStatements, insertStatements, updateStatements)) {
            for (T statement : statements) {
                for (DBDAttributeValue value : statement.getKeyAttributes()) {
                    DBStructUtils.checkWrittenNames(monitor, value.getAttribute());
                }
            }
        }
        for (T statement : insertStatements) {
            for (DBDAttributeValue value : statement.getKeyAttributes()) {
                WholeNumberColumns.checkWrittenValue(statement.getEntity(), value);
            }
        }
        for (T statement : updateStatements) {
            for (DBDAttributeValue value : statement.getUpdateAttributes()) {
                WholeNumberColumns.checkWrittenValue(statement.getEntity(), value);
            }
        }
    }

    @NotNull
    protected abstract T getDataStatementInfo(
        @NotNull DBSManipulationType type,
        @NotNull R row,
        @NotNull DBSEntity entity
    );

    protected void prepareUpdateStatements(@NotNull DBRProgressMonitor monitor) throws DBException {
        for (var rowEntry : rowIdentifiers.entrySet()) {
            R row = rowEntry.getKey();
            loadFinalRowValues(row);
            Map<DBDAttributeBinding, Object> changes = collectUpdateChanges(row);

            for (var identifierEntry : rowEntry.getValue().entrySet()) {
                DBDRowIdentifier rowIdentifier = identifierEntry.getKey();
                List<DBDAttributeBinding> changedAttrsForTable = identifierEntry.getValue();

                DBSEntity table = rowIdentifier.getEntity();
                T statement = getDataStatementInfo(DBSManipulationType.UPDATE, row, table);

                for (DBDAttributeBinding changedAttr : changedAttrsForTable) {
                    if (!isVirtualColumn(changedAttr)) {
                        statement.getUpdateAttributes().add(new DBDAttributeValue(changedAttr, model.getCellValue(changedAttr, row)));
                        if (changes != null) {
                            statement.getLoadedAttributes().add(new DBDAttributeValue(changedAttr, changes.get(changedAttr)));
                        }
                    }
                }
                statement.setCountMisleading(isCountMisleading(monitor, table));

                List<DBDAttributeBinding> idColumns = rowIdentifier.getAttributes();
                for (DBDAttributeBinding metaColumn : idColumns) {
                    Object keyValue = getKeyValue(metaColumn, row);
                    if (changes != null && changes.containsKey(metaColumn)) {
                        keyValue = changes.get(metaColumn);
                        if (keyValue instanceof DBDContent) {
                            if (keyValue instanceof DBDValueCloneable vc) {
                                keyValue = vc.cloneValue(monitor);
                                if (keyValue instanceof DBDContent copiedContext) {
                                    clonedValues.add(copiedContext);
                                    copiedContext.resetContents();
                                }
                            } else {
                                throw new DBCException("Column '" + metaColumn.getFullyQualifiedName(DBPEvaluationContext.UI)
                                    + "' can't be used as a key. Value clone is not supported.");
                            }
                        }
                    }
                    statement.getKeyAttributes().add(new DBDAttributeValue(metaColumn, keyValue));
                }
                statement.setKeyChecked(isKeyChecked(monitor, rowIdentifier, statement.getKeyAttributes()));
                updateStatements.add(statement);
            }
        }
    }

    @Nullable
    protected abstract Map<DBDAttributeBinding, Object> collectUpdateChanges(@NotNull R row);

    @Nullable
    protected Object getKeyValue(@NotNull DBDAttributeBinding attribute, @NotNull R row) throws DBException {
        return model.getCellValue(attribute, row);
    }

    protected void prepareInsertStatements(@NotNull DBRProgressMonitor monitor) throws DBException {
        // Make insert statements
        final DBSEntity table = model.getSingleSource();
        if (table == null) {
            throw new DBCException("Internal error: can't get single entity metadata, insert is not possible");
        }
        boolean countMisleading = isCountMisleading(monitor, table);
        boolean replaceable = countMisleading && isReplaceable(monitor, table);
        for (R row : addedRows) {
            loadFinalRowValues(row);
            T statement = getDataStatementInfo(DBSManipulationType.INSERT, row, table);
            statement.setCountMisleading(countMisleading);
            statement.setReplaceable(replaceable);
            DBDAttributeBinding docAttr = model.getDocumentAttribute();
            if (docAttr != null) {
                statement.getKeyAttributes().add(new DBDAttributeValue(docAttr, getInsertDocumentValue(docAttr, row)));
            } else {
                List<DBDAttributeValue> withoutValue = new ArrayList<>();
                for (DBDAttributeBinding column : model.getAttributes()) {
                    if (!isVirtualColumn(column)) {
                        Object value = model.getCellValue(column, row);
                        if (column.isAutoGenerated() && DBUtils.isNullValue(value)) {
                            statement.setKeysRequired(true);
                        }
                        if (DBExecUtils.getWriteRefusal(column) != null && DBUtils.isNullValue(value) && !isNullGiven(column, row)) {
                            // No value was given for it: the INSERT needn't name it
                            continue;
                        }
                        // A column the database always makes refuses any value, also one copied into a duplicated row
                        if (!DBExecUtils.isGeneratedAlways(column) && shouldInsertAttribute(column, value)) {
                            DBDAttributeValue attributeValue = new DBDAttributeValue(column, value);
                            statement.getKeyAttributes().add(attributeValue);
                            if (DBUtils.isNullValue(value)) {
                                if (isNullGiven(column, row)) {
                                    statement.setNullsWritten(true);
                                } else {
                                    withoutValue.add(attributeValue);
                                }
                            }
                        }
                    }
                }
                if (statement.isNullsWritten()) {
                    // The INSERT can't tell them from the NULLs it writes
                    statement.getKeyAttributes().removeAll(withoutValue);
                }
            }
            insertStatements.add(statement);
        }
    }

    @Nullable
    protected Object getInsertDocumentValue(@NotNull DBDAttributeBinding attribute, @NotNull R row) throws DBException {
        return model.getCellValue(attribute, row);
    }

    protected void loadFinalRowValues(@NotNull R row) throws DBException {

    }

    protected boolean shouldInsertAttribute(@NotNull DBDAttributeBinding attribute, @Nullable Object value) {
        return true;
    }

    /**
     * Whether the NULL of a new row's cell is its value. Otherwise the cell has no value yet, and the database puts the default
     * of the column there.
     */
    protected boolean isNullGiven(@NotNull DBDAttributeBinding attribute, @NotNull R row) {
        return false;
    }

    @NotNull
    protected DBDAttributeValue getDeleteKeyAttributeValue(
        @NotNull DBDAttributeBinding attribute,
        @NotNull R row
    ) throws DBException {
        return new DBDAttributeValue(attribute, getKeyValue(attribute, row));
    }

    protected void prepareDeleteStatements(
        @NotNull DBRProgressMonitor monitor,
        boolean deleteCascade,
        boolean deepCascade
    ) throws DBException {
        // Make delete statements
        DBDRowIdentifier rowIdentifier = model.getDefaultRowIdentifier();
        if (rowIdentifier == null) {
            throw new DBCException("Internal error: can't find entity identifier, delete is not possible");
        }
        DBSDataManipulator dataManipulator = getDataManipulator(rowIdentifier.getEntity());
        boolean supportsRI = dataManipulator.getDataSource().getInfo().supportsReferentialIntegrity();
        boolean countMisleading = isCountMisleading(monitor, rowIdentifier.getEntity());
        // Several rows may have the key that a user chose, and where the triggers are not known the count does not tell it
        rowsReadBeforeDelete = countMisleading || deletedRows.size() > 1 && isDeletingOwnRows(monitor, rowIdentifier.getEntity())
            || rowIdentifier.getUniqueKey() instanceof DBVEntityConstraint && !isWithoutTriggers(monitor, rowIdentifier.getEntity());

        for (R row : deletedRows) {
            loadFinalRowValues(row);
            T statement = getDataStatementInfo(DBSManipulationType.DELETE, row, rowIdentifier.getEntity());
            statement.setCountMisleading(countMisleading);
            List<DBDAttributeBinding> keyColumns = rowIdentifier.getAttributes();
            for (DBDAttributeBinding binding : keyColumns) {
                statement.getKeyAttributes().add(getDeleteKeyAttributeValue(binding, row));
            }
            statement.setKeyChecked(isKeyChecked(monitor, rowIdentifier, statement.getKeyAttributes()));
            deleteStatements.add(statement);
        }

        if (supportsRI && deleteCascade) {
            // A failed plan fails the save: without the child rows the deletes would fail on them or delete less than asked
            List<T> cascadeStats = prepareDeleteCascade(monitor, rowIdentifier, deleteStatements, deepCascade);
            deleteStatements.clear();
            deleteStatements.addAll(cascadeStats);
        }
    }

    /**
     * A unique index or constraint of the database other than the primary key, or also the primary key when statements on
     * the table reach rows it does not cover, when it does not hold for one row ({@link DBSEntityConstraint#canMatchSeveralRows})
     * or when a value of it is NULL (SQLite takes several NULLs in a primary key). Any other key, a virtual one too, is checked by
     * the rows its statement changed ({@link #checkChangedRows}).
     */
    private static boolean isKeyChecked(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDRowIdentifier rowIdentifier,
        @NotNull List<DBDAttributeValue> keyValues
    ) throws DBException {
        DBSEntityConstraint key = rowIdentifier.getUniqueKey();
        if (!(key instanceof DBSEntityReferrer) || key instanceof DBVEntityConstraint || key instanceof DBDPseudoReferrer) {
            return false;
        }
        boolean primary = key.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY || key instanceof DBSTableIndex index && index.isPrimary();
        return !primary
            || rowIdentifier.getEntity() instanceof DBSDataManipulator manipulator
                && manipulator.isFeatureSupported(DBSDataManipulator.FEATURE_DATA_INHERITED_ROWS)
            || key.canMatchSeveralRows(monitor)
            || keyValues.stream().anyMatch(keyValue -> DBUtils.isNullValue(keyValue.getValue()));
    }

    /**
     * Whether a count of changed rows does not prove a change ({@link DBDDataStatementInfo#isCountMisleading}).
     */
    private static boolean isCountMisleading(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) {
        try {
            return entity instanceof DBSView
                || entity instanceof DBSTable table && !CommonUtils.isEmpty(table.getTriggers(monitor));
        } catch (DBException e) {
            log.debug("Can't read the triggers of " + entity.getName(), e);
            return true;
        }
    }

    /**
     * Whether an INSTEAD OF trigger may run in place of a statement on the entity.
     */
    private static boolean isReplaceable(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) {
        try {
            return entity instanceof DBSView || entity instanceof DBSTable table
                && CommonUtils.safeCollection(table.getTriggers(monitor)).stream().anyMatch(DBSTrigger::isInsteadOfTrigger);
        } catch (DBException e) {
            log.debug("Can't read the triggers of " + entity.getName(), e);
            return true;
        }
    }

    /**
     * Whether a count of changed rows says nothing of the rows that the key matches: other statements may run in place of one on
     * the entity, and a view may show one row of its table several times.
     */
    private static boolean isCountReplaced(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) {
        try {
            return isReplaceable(monitor, entity)
                || entity instanceof DBSDataManipulator manipulator && manipulator.isRowChangeReplaced(monitor);
        } catch (DBException e) {
            log.debug("Can't read what replaces a change of " + entity.getName(), e);
            return true;
        }
    }

    /**
     * Whether the table is known to have no triggers: a driver may add the rows a trigger changed to the count.
     */
    private static boolean isWithoutTriggers(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) {
        try {
            return entity instanceof DBSTable table && table.getTriggers(monitor) instanceof List<?> triggers && triggers.isEmpty();
        } catch (DBException e) {
            log.debug("Can't read the triggers of " + entity.getName(), e);
            return false;
        }
    }

    /**
     * Whether deleting a row also deletes the rows of the table that refer to it.
     */
    private static boolean isDeletingOwnRows(@NotNull DBRProgressMonitor monitor, @NotNull DBSEntity entity) {
        try {
            for (DBSEntityAssociation association : CommonUtils.safeCollection(entity.getAssociations(monitor))) {
                if (association.getAssociatedEntity() == entity
                    && association instanceof DBSTableForeignKey foreignKey
                    && foreignKey.getDeleteRule() == DBSForeignKeyModifyRule.CASCADE) {
                    return true;
                }
            }
            return false;
        } catch (DBException e) {
            log.debug("Can't read the foreign keys of " + entity.getName(), e);
            return true;
        }
    }

    /**
     * The delete statements with those of the child rows of the deleted rows (rows that reference them through foreign
     * keys), in the order they can run: every child row before the row it references ({@link DeleteCascadePlanner}).
     *
     * @param statements  the deleted rows' own statements, in the order of {@link #deletedRows}
     * @param deepCascade also the child rows of child rows, at every level
     */
    @NotNull
    protected List<T> prepareDeleteCascade(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDRowIdentifier rowIdentifier,
        @NotNull List<T> statements,
        boolean deepCascade
    ) throws DBException {
        if (cascadePlan == null || cascadePlanDeep != deepCascade) {
            DBCExecutionContext context = getExecutionContext();
            if (context == null) {
                throw new DBCException("No execution context");
            }
            List<List<DBDAttributeValue>> rootKeys = new ArrayList<>();
            for (T statement : statements) {
                rootKeys.add(statement.getKeyAttributes());
            }
            cascadePlan = new DeleteCascadePlanner(context, rowIdentifier.getEntity(), rowIdentifier.getAttributes(), deepCascade)
                .plan(monitor, rootKeys);
            cascadePlanDeep = deepCascade;
        }
        List<T> result = new ArrayList<>();
        for (DeleteCascadePlanner.PlannedDelete delete : cascadePlan) {
            T statement;
            if (delete.rootIndex() >= 0) {
                statement = statements.get(delete.rootIndex());
            } else {
                statement = getDataStatementInfo(DBSManipulationType.DELETE, deletedRows.get(delete.rootRow()), delete.entity());
                statement.getKeyAttributes().addAll(delete.keys());
                statement.setCascade(true);
                statement.setKeyChecked(delete.keyChecked());
                statement.setForSeveralRows(delete.forSeveralRows());
            }
            statement.setScriptComment(delete.comment());
            result.add(statement);
        }
        return result;
    }

    public boolean execute(
        @Nullable DBRProgressMonitor monitor,
        boolean generateScript,
        @NotNull ResultSetSaveSettings settings,
        @Nullable DBDDataUpdateListener listener
    ) throws DBException {
        DBCExecutionContext executionContext = getExecutionContext();
        if (executionContext == null) {
            throw new DBCException("No execution context");
        }
        if (monitor == null) {
            DataUpdaterJob job = createDataUpdaterJob(generateScript, settings, listener, executionContext);
            job.schedule();
            return true;
        } else {
            return executeSynchronously(monitor, generateScript, settings, listener).isSuccess();
        }
    }

    @NotNull
    public ExecutionResult executeSynchronously(
        @NotNull DBRProgressMonitor monitor,
        boolean generateScript,
        @NotNull ResultSetSaveSettings settings,
        @Nullable DBDDataUpdateListener listener
    ) throws DBException {
        DBCExecutionContext executionContext = getExecutionContext();
        if (executionContext == null) {
            throw new DBCException("No execution context");
        }
        DataUpdaterJob job = createDataUpdaterJob(generateScript, settings, listener, executionContext);
        job.run(monitor);
        return new ExecutionResult(job.getError());
    }

    @NotNull
    protected DataUpdaterJob createDataUpdaterJob(
        boolean generateScript,
        @NotNull ResultSetSaveSettings settings,
        @Nullable DBDDataUpdateListener listener,
        @NotNull DBCExecutionContext executionContext
    ) {
        return new DataUpdaterJob(this, generateScript, settings, listener, executionContext);
    }

    @Nullable
    protected DBCSmartTransactionManager getSmartTransactionManager() {
        return null;
    }

    @Nullable
    public Throwable executeStatements(
        @NotNull DBRProgressMonitor monitor,
        @NotNull Map<String, Object> options,
        @Nullable DBCSmartTransactionManager stm,
        boolean generateScript
    ) {
        DBCExecutionContext executionContext = getExecutionContext();
        if (executionContext == null) {
            return new DBCException("No execution context");
        }
        monitor.beginTask(
            DataMessages.controls_resultset_viewer_monitor_aply_changes,
            deleteStatements.size()
                + insertStatements.size()
                + updateStatements.size() + 1
        );

        try (
            DBCSession session = executionContext.openSession(
                monitor,
                DBCExecutionPurpose.USER,
                DataMessages.controls_resultset_viewer_job_update
            )
        ) {
            if (!generateScript) {
                if (stm != null && stm.isSmartAutoCommit()) {
                    DBCTransactionManager txnManager = DBUtils.getTransactionManager(session.getExecutionContext());
                    if (txnManager != null && txnManager.isSupportsTransactions() && txnManager.isAutoCommit()) {
                        monitor.subTask("Disable auto-commit mode");
                        txnManager.setAutoCommit(monitor, false);
                    }
                }
            }

            Throwable[] error = new Throwable[1];
            // A lost connection reconnects but does not save again: the statements before it may be saved already
            DBExecUtils.tryExecuteReconnectOnly(
                monitor, session.getDataSource(), param -> {
                    error[0] = executeStatements(session, options, generateScript);
                    if (error[0] != null) {
                        throw new InvocationTargetException(error[0]);
                    }
                }
            );
            return error[0];

        } catch (DBException e) {
            return e;
        } finally {
            monitor.done();
        }
    }

    @Nullable
    private Throwable executeStatements(@NotNull DBCSession session, @NotNull Map<String, Object> options, boolean generateScript) {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(getExecutionContext());
        if (!generateScript && txnManager != null) {
            monitor.subTask(DataMessages.controls_resultset_check_autocommit_state);
            try {
                this.autocommit = txnManager.isAutoCommit();
            } catch (DBCException e) {
                log.warn("Can't determine autocommit state", e);
                this.autocommit = true;
            }
        }
        monitor.worked(1);
        this.savepoint = null;
        this.inTransaction = false;
        this.ownTransaction = false;
        this.failedSaveRollback = FailedSaveRollback.NONE;
        this.storedRowKey = new StoredRowKey();
        if (!generateScript && txnManager != null) {
            try {
                this.inTransaction = !this.autocommit || QMUtils.isAutoCommitTransactionOpen(getExecutionContext());
            } catch (DBCException e) {
                log.warn("Can't determine whether a transaction is open", e);
            }
        }
        if (this.inTransaction) {
            // A savepoint would leave an open transaction that holds nothing but is shown and asked about (and on SQL
            // Server is opened by the savepoint itself): a failure rolls back the whole transaction, the save's own.
            // Not one the user began with a statement
            this.ownTransaction = !this.autocommit && QMUtils.isNothingToLose(getExecutionContext());
            if (!this.ownTransaction) {
                this.savepoint = setSaveSavepoint(monitor);
            }
        }
        try {
            Set<DBDDataStatementInfo> foundRows = Set.of();
            if (!generateScript) {
                try {
                    findStoredKeys(session);
                    checkLastingChanges(session);
                    if (monitor.isCanceled()) {
                        return cancelStatements(session, false);
                    }
                    beforeStatements(session);
                    if (rowsReadBeforeDelete) {
                        foundRows = findRowsToDelete(session);
                    }
                } catch (DBException | RuntimeException e) {
                    DBException keyError = findKeyError(session);
                    rollbackChanges(session, false);
                    return keyError == null ? e : keyError;
                }
            }
            for (DBDDataStatementInfo statement : deleteStatements) {
                if (monitor.isCanceled()) {
                    return cancelStatements(session, generateScript);
                }
                try {
                    DBSDataManipulator dataContainer = getDataManipulator(statement.getEntity());
                    if (generateScript && statement.getScriptComment() != null) {
                        // Which rows the next statements delete (child rows of a delete cascade)
                        actions.add(new SQLDatabasePersistActionComment(dataContainer.getDataSource(), statement.getScriptComment()));
                    }
                    try (
                        DBSDataManipulator.ExecuteBatch batch = dataContainer.deleteData(
                            session,
                            DBDAttributeValue.getAttributes(statement.getKeyAttributes()),
                            createExecutionSource(dataContainer)
                        )
                    ) {
                        Object[] attributes = new Object[statement.getKeyAttributes().size()];
                        DBCStatistics bs = extractDataAndProcessBatch(session, options, statement, batch, attributes, generateScript);
                        if (bs != null) {
                            checkChangedRows(session, statement, bs.getRowsUpdated());
                            // The delete of a child row says nothing of the result row it was found under
                            finishStatement(statement, bs, deleteStats, statement.isCascade() ? DBDDataStatementInfo.Result.SAVED
                                : new SavedRowCheck(session, storedRowKey, statement, bs.getRowsUpdated())
                                    .checkDelete(foundRows.contains(statement)));
                        }
                    }
                } catch (DBException e) {
                    processStatementError(statement, session, generateScript);
                    return e;
                }
                monitor.worked(1);
            }
            for (DBDDataStatementInfo statement : insertStatements) {
                if (monitor.isCanceled()) {
                    return cancelStatements(session, generateScript);
                }
                try {
                    DBSDataManipulator dataContainer = getDataManipulator(statement.getEntity());
                    Map<String, Object> insertOptions = new HashMap<>(options);
                    insertOptions.put(DBSDataManipulator.OPTION_WRITE_NULLS, statement.isNullsWritten());
                    try (
                        DBSDataManipulator.ExecuteBatch batch = dataContainer.insertData(
                            session,
                            DBDAttributeValue.getAttributes(statement.getKeyAttributes()),
                            statement.needKeys() ? getKeyReceiver(statement) : null,
                            createExecutionSource(dataContainer),
                            insertOptions
                        )
                    ) {
                        batch.add(DBDAttributeValue.getValues(statement.getKeyAttributes()));
                        if (generateScript) {
                            batch.generatePersistActions(session, actions, insertOptions);
                        } else {
                            DBCStatistics bs = batch.execute(session, insertOptions);
                            // Notify rsv container about statement execute
                            this.notifyContainer(bs);

                            finishStatement(statement, bs, insertStats,
                                new SavedRowCheck(session, storedRowKey, statement, bs.getRowsUpdated())
                                    .checkInsert(getInsertedKey(statement)));
                        }
                    }
                } catch (DBException e) {
                    processStatementError(statement, session, generateScript);
                    return e;
                }
                monitor.worked(1);
            }
            for (DBDDataStatementInfo statement : updateStatements) {
                if (monitor.isCanceled()) {
                    return cancelStatements(session, generateScript);
                }
                try {
                    DBSDataManipulator dataContainer = getDataManipulator(statement.getEntity());
                    try (
                        DBSDataManipulator.ExecuteBatch batch = dataContainer.updateData(
                            session,
                            DBDAttributeValue.getAttributes(statement.getUpdateAttributes()),
                            DBDAttributeValue.getAttributes(statement.getKeyAttributes()),
                            null,
                            createExecutionSource(dataContainer)
                        )
                    ) {
                        // Make single array of values
                        Object[] attributes = new Object[statement.getUpdateAttributes().size() + statement.getKeyAttributes().size()];
                        for (int i = 0; i < statement.getUpdateAttributes().size(); i++) {
                            attributes[i] = statement.getUpdateAttributes().get(i).getValue();
                        }
                        DBCStatistics bs = extractDataAndProcessBatch(session, options, statement, batch, attributes, generateScript);
                        if (bs != null) {
                            checkChangedRows(session, statement, bs.getRowsUpdated());
                            finishStatement(statement, bs, updateStats,
                                new SavedRowCheck(session, storedRowKey, statement, bs.getRowsUpdated()).checkUpdate());
                        }
                    }
                } catch (DBException e) {
                    processStatementError(statement, session, generateScript);
                    return e;
                }
                monitor.worked(1);
            }
            if (!generateScript) {
                try {
                    afterStatements(session);
                } catch (DBException | RuntimeException e) {
                    rollbackChanges(session, false);
                    return e;
                }
            }
            if (monitor.isCanceled()) {
                // Canceled after the last statement, while the savepoint is still there: undone as a cancel between statements
                return cancelStatements(session, generateScript);
            }
            if (this.savepoint != null) {
                try {
                    SessionSavepoints.release(monitor, this.savepoint);
                } catch (Throwable e) {
                    if (monitor.isCanceled()) {
                        // The cancel stopped the release (PostgreSQL then aborts the transaction); the savepoint is still there
                        return cancelStatements(session, generateScript);
                    }
                    // Oracle and SQL Server have no release: their savepoint stays until the transaction ends
                    log.debug("Can't release the savepoint of the save: " + e.getMessage());
                }
                this.savepoint = null;
            }
            return null;
        } finally {
            if (this.savepoint != null) {
                // After a failed or canceled save, once it was rolled back to the savepoint
                try {
                    SessionSavepoints.release(monitor, this.savepoint);
                } catch (Throwable e) {
                    log.debug("Can't release the savepoint of the save: " + e.getMessage());
                }
            }
        }
    }

    /**
     * Called in the save's transaction before its first statement, after the savepoint. An error ends the save as a failed
     * statement does.
     */
    protected void beforeStatements(@NotNull DBCSession session) throws DBException {
    }

    /**
     * Called in the save's transaction after its last statement ran, before anything is committed. An error ends the save as
     * a failed statement does.
     */
    protected void afterStatements(@NotNull DBCSession session) throws DBException {
    }

    /**
     * A savepoint before the statements of a save in a transaction, or null when the driver has none. The driver is
     * asked by trying, as {@code DatabaseTransferConsumer.setInsertSavepoint}: {@code supportsSavepoints()} of JDBC data
     * sources is always false (upstream). The column value read ({@code SQLQueryColumnValues}) does not ask it either: it tries
     * a savepoint only when the transaction holds something to lose, and otherwise reads without one and rolls the whole
     * transaction back if the read fails.
     */
    @Nullable
    private DBCSavepoint setSaveSavepoint(@NotNull DBRProgressMonitor monitor) {
        try {
            return SessionSavepoints.set(monitor, getExecutionContext());
        } catch (Throwable e) {
            log.debug("Can't set a savepoint before the save: " + e.getMessage());
            return null;
        }
    }

    /**
     * How the failed save of the last execution ended its own statements.
     */
    @NotNull
    public FailedSaveRollback getFailedSaveRollback() {
        return failedSaveRollback;
    }

    public boolean isAutoCommitEnabled() {
        return autocommit;
    }

    /**
     * The rows to delete that are there before the first DELETE. Fails when a key matches several rows: the count of the
     * DELETE may not tell it on such a table.
     */
    @NotNull
    private Set<DBDDataStatementInfo> findRowsToDelete(@NotNull DBCSession session) throws DBException {
        Set<DBDDataStatementInfo> found = new HashSet<>();
        for (DBDDataStatementInfo statement : deleteStatements) {
            int rows = statement.isCascade() ? 0 : new SavedRowCheck(session, storedRowKey, statement, -1).countFoundRows();
            if (rows > 1 && !isCountReplaced(session.getProgressMonitor(), statement.getEntity())) {
                throw createKeyError(DataMessages.controls_resultset_key_not_unique, statement,
                    Math.max(rows, countRows(session, statement, statement.getKeyAttributes())));
            }
            if (rows > 0) {
                found.add(statement);
            }
        }
        return found;
    }

    /**
     * Fails the save when a statement for one row changed several, which undoes them. The count is read after the statement, so
     * that a save sends nothing more than its statements.
     *
     * @param changedRows as the driver told them, below zero when it did not
     */
    private void checkChangedRows(
        @NotNull DBCSession session,
        @NotNull DBDDataStatementInfo statement,
        long changedRows
    ) throws DBException {
        DBRProgressMonitor monitor = session.getProgressMonitor();
        if (changedRows <= 1 || statement.isForSeveralRows() || isCountReplaced(monitor, statement.getEntity())) {
            return;
        }
        long rows = changedRows;
        if (!isWithoutTriggers(monitor, statement.getEntity())) {
            // The count may have the rows of a trigger: the rows with the key tell. Deleted ones were read before
            rows = statement.getUpdateAttributes().isEmpty() ? 0
                : countRows(session, statement, SavedRowCheck.getKeyAfterUpdate(statement));
            if (rows <= 1) {
                return;
            }
        }
        throw createKeyError(
            canRollBack(session, statement)
                ? DataMessages.controls_resultset_key_not_unique : DataMessages.controls_resultset_key_not_unique_kept,
            statement, rows);
    }

    /**
     * Whether a failure of the save undoes the statement ({@link #rollbackChanges}).
     */
    private boolean canRollBack(@NotNull DBCSession session, @NotNull DBDDataStatementInfo statement) {
        if (!inTransaction || savepoint == null && !ownTransaction || !session.getDataSource().getInfo().supportsTransactions()) {
            return false;
        }
        try {
            return !(statement.getEntity() instanceof DBSDataManipulator manipulator)
                || manipulator.canRollBackRows(session.getProgressMonitor());
        } catch (DBException e) {
            log.debug("Can't find out whether changes of " + statement.getEntity().getName() + " can be undone", e);
            return false;
        }
    }

    /**
     * Counts the rows of the keys before the first statement where changed rows can't be undone: there the count of changed
     * rows ({@link #checkChangedRows}) comes too late.
     */
    private void checkLastingChanges(@NotNull DBCSession session) throws DBException {
        for (List<T> statements : List.of(deleteStatements, updateStatements)) {
            for (T statement : statements) {
                if (session.getProgressMonitor().isCanceled()) {
                    return;
                }
                if (statement.isKeyChecked() || statement.isForSeveralRows() || canRollBack(session, statement)
                    || isCountReplaced(session.getProgressMonitor(), statement.getEntity())) {
                    continue;
                }
                DBException keyError = checkKey(session, statement);
                if (keyError != null) {
                    throw keyError;
                }
            }
        }
    }

    /**
     * The key of the row that an INSERT added, from the values sent and those the database generated. Empty when not all of it
     * is known.
     */
    @NotNull
    private List<DBDAttributeValue> getInsertedKey(@NotNull DBDDataStatementInfo statement) {
        DBDRowIdentifier identifier = model.getDefaultRowIdentifier();
        List<DBDAttributeValue> key = new ArrayList<>();
        for (DBDAttributeBinding attribute : identifier == null ? List.<DBDAttributeBinding>of() : identifier.getAttributes()) {
            Object value = statement.getKeyAttributes().stream().filter(sent -> sent.getAttribute() == attribute)
                .map(DBDAttributeValue::getValue).filter(sent -> !DBUtils.isNullValue(sent)).findFirst()
                .orElseGet(() -> getGeneratedValue(statement, attribute));
            if (DBUtils.isNullValue(value)) {
                return List.of();
            }
            key.add(new DBDAttributeValue(attribute, value));
        }
        return key;
    }

    /**
     * The value that the database generated for a new row, as far as the save has received it.
     */
    @Nullable
    protected Object getGeneratedValue(@NotNull DBDDataStatementInfo statement, @NotNull DBDAttributeBinding attribute) {
        return null;
    }

    private static void finishStatement(
        @NotNull DBDDataStatementInfo statement,
        @NotNull DBCStatistics statistics,
        @NotNull DBCStatistics total,
        @NotNull DBDDataStatementInfo.Result result
    ) {
        statement.setResult(result, statistics.getRowsUpdated());
        if (statement.isExecuted()) {
            total.accumulate(statistics);
        }
    }

    /**
     * @return what the statement did, null for a script
     */
    @Nullable
    private DBCStatistics extractDataAndProcessBatch(
        @NotNull DBCSession session,
        @NotNull Map<String, Object> options,
        @NotNull DBDDataStatementInfo statement,
        @NotNull DBSDataManipulator.ExecuteBatch batch,
        @NotNull Object[] attributes,
        boolean generateScript
    ) throws DBException {
        if (!generateScript && statement.isKeyChecked()) {
            DBException keyError = checkKey(session, statement);
            if (keyError != null) {
                throw keyError;
            }
        }
        for (int i = 0; i < statement.getKeyAttributes().size(); i++) {
            if (DBUtils.isNullValue(statement.getKeyAttributes().get(i).getValue())) {
                attributes[statement.getUpdateAttributes().size() + i] = DBDNull.INSTANCE;
            } else {
                attributes[statement.getUpdateAttributes().size() + i] = statement.getKeyAttributes().get(i).getValue();
            }
        }
        batch.add(attributes);
        if (generateScript) {
            batch.generatePersistActions(session, actions, options);
            return null;
        }
        DBCStatistics bs = batch.execute(session, options);
        // Notify rsv container about statement execute
        this.notifyContainer(bs);
        return bs;
    }

    /**
     * Replaces the key values that the result set shows rounded with the stored ones, before the first statement: a row that the
     * save changes or adds must not be taken for the row of a later one.
     */
    private void findStoredKeys(@NotNull DBCSession session) throws DBException {
        for (List<T> statements : List.of(deleteStatements, updateStatements)) {
            for (T statement : statements) {
                if (session.getProgressMonitor().isCanceled()) {
                    return;
                }
                if (statement.isCascade()) {
                    // Read by the planner with its row
                    continue;
                }
                List<DBDAttributeValue> key = statement.getKeyAttributes();
                StoredRowKey.Result stored = storedRowKey.find(session, statement.getEntity(), key);
                if (stored.match() == StoredRowKey.Match.SEVERAL) {
                    throw StoredRowKey.refuse(statement.getEntity(), key);
                }
                for (int i = 0; i < key.size(); i++) {
                    key.set(i, stored.key().get(i));
                }
            }
        }
    }

    /**
     * The error of the first statement whose key matches several rows, or null. The work before the statements (the undo
     * script reads the rows by the same keys) fails on such a key too, without telling the rows it matches.
     */
    @Nullable
    private DBException findKeyError(@NotNull DBCSession session) {
        try {
            for (List<T> statements : List.of(deleteStatements, updateStatements)) {
                for (T statement : statements) {
                    if (session.getProgressMonitor().isCanceled()) {
                        return null;
                    }
                    DBException keyError = statement.isKeyChecked() ? checkKey(session, statement) : null;
                    if (keyError != null) {
                        return keyError;
                    }
                }
            }
        } catch (DBException e) {
            // The error of the work before the statements may have ended the transaction (PostgreSQL): that one is told
            log.debug("Can't check the keys of the rows to change", e);
        }
        return null;
    }

    /**
     * The error when the key of the row to change matches several rows, null when it matches one. The index may be unique only for a part of the rows
     * (a partial index), or by other rules than the comparison in WHERE (another collation, NULL values). A primary key
     * does not cover the rows of tables that inherit from the table, and may not be held by the database (disabled).
     */
    @Nullable
    private DBException checkKey(@NotNull DBCSession session, @NotNull DBDDataStatementInfo statement) throws DBException {
        long count = countRows(session, statement, statement.getKeyAttributes());
        return count > 1 ? createKeyError(DataMessages.controls_resultset_key_not_unique, statement, count) : null;
    }

    /**
     * The rows of the statement's table that have the key, below zero when they can't be counted.
     */
    private long countRows(
        @NotNull DBCSession session,
        @NotNull DBDDataStatementInfo statement,
        @NotNull List<DBDAttributeValue> key
    ) throws DBException {
        if (!(statement.getEntity() instanceof DBSDataContainer container)
            || !container.isFeatureSupported(DBSDataContainer.FEATURE_DATA_COUNT)) {
            return -1;
        }
        try (
            DBCSession countSession = session.getExecutionContext().openSession(
                session.getProgressMonitor(), DBCExecutionPurpose.UTIL, "Check the key of the row to change")
        ) {
            return container.countData(
                new AbstractExecutionSource(container, session.getExecutionContext(), this),
                countSession, new DBDDataFilter(SavedRowCheck.createConstraints(key)),
                DBSDataContainer.FLAG_NONE);
        }
    }

    @NotNull
    private static DBCException createKeyError(@NotNull String message, @NotNull DBDDataStatementInfo statement, long rows) {
        // With the values: a save may have several rows
        StringJoiner key = new StringJoiner(", ");
        for (DBDAttributeValue value : statement.getKeyAttributes()) {
            key.add(value.getAttribute().getName() + " = " + CommonUtils.truncateString(
                DBValueFormatting.getDefaultValueDisplayString(value.getValue(), DBDDisplayFormat.UI), MAX_SHOWN_KEY_LENGTH));
        }
        return new DBCException(NLS.bind(message, new Object[]{rows, statement.getEntity().getName(), key}));
    }

    private void processStatementError(@NotNull DBDDataStatementInfo statement, @NotNull DBCSession session, boolean generateScript) {
        statement.setResult(null, -1);
        rollbackChanges(session, generateScript);
    }

    /**
     * The save was canceled between its statements, after the last one, or the cancel stopped the release of its
     * savepoint (a statement the cancel stopped while it ran fails and goes through {@link #processStatementError}):
     * it ends as a failed save, so the statements it ran are undone by the same rules ({@link #rollbackChanges}) and the
     * caller learns what was undone. Ending without an error would leave the statements that ran in the open
     * transaction while the caller, seeing a cancel, keeps every change to be saved again.
     */
    @NotNull
    private DBCException cancelStatements(@NotNull DBCSession session, boolean generateScript) {
        rollbackChanges(session, generateScript);
        return new DBCException(generateScript ? "Script generation was canceled" : "Save was canceled");
    }

    /**
     * After a failed statement of a save in a transaction, or a canceled save ({@link #cancelStatements}): undoes the
     * statements of this save, and nothing the transaction held before it (the user's earlier work in a manual-commit
     * session, or in a transaction begun with a statement).
     * <ul>
     *     <li>The transaction held nothing to lose before the save ({@link QMUtils#isNothingToLose}): the whole
     *     transaction is rolled back, and the session is left without one (it had none, or one that only read).</li>
     *     <li>Rolled back to the savepoint taken before the save. Not when the database says it has no transaction any
     *     more ({@link DBCTransactionProbe}): the server ended it with everything in it (SQL Server {@code XACT_ABORT ON},
     *     a deadlock victim), and the SQL Server driver skips a rollback to a savepoint without a transaction
     *     ({@code IF @@TRANCOUNT > 0}), so it would look undone. A failed rollback to the savepoint is not followed by a
     *     rollback of the whole transaction.</li>
     *     <li>No savepoint (the driver has none) and the transaction may hold earlier work: nothing is rolled back
     *     ({@link FailedSaveRollback#KEPT}), since only the whole transaction could be, the user's earlier work with it.
     *     The caller asks the user (user decision 2026-12-07, docs/chromite/swing-grid-editing.md "실패한 저장의 롤백").
     *     Not when the database says it has no transaction any more, as above.</li>
     * </ul>
     */
    private void rollbackChanges(@NotNull DBCSession session, boolean generateScript) {
        if (generateScript || !inTransaction) {
            return;
        }
        DBCTransactionManager txnManager = DBUtils.getTransactionManager(getExecutionContext());
        if (txnManager == null) {
            return;
        }
        try {
            if (txnManager.isAutoCommit() != autocommit) {
                // The session is not in the mode the save ran in any more: its transaction is over
                return;
            }
        } catch (Throwable e) {
            log.debug("Can't determine auto-commit state", e);
            return;
        }
        if (savepoint != null) {
            if (isEndedByServer()) {
                failedSaveRollback = FailedSaveRollback.SERVER_ENDED;
                savepoint = null;
                return;
            }
            try {
                SessionSavepoints.rollback(session, savepoint);
                failedSaveRollback = FailedSaveRollback.OWN;
            } catch (Throwable e) {
                log.debug("Can't roll back to the savepoint of the save: " + e.getMessage());
                failedSaveRollback = FailedSaveRollback.FAILED;
                savepoint = null;
            }
            return;
        }
        if (ownTransaction) {
            // Nothing to lose before the save: the transaction is the save's own (also when the server ended it already)
            try {
                txnManager.rollback(session, null);
                failedSaveRollback = FailedSaveRollback.OWN;
            } catch (Throwable e) {
                log.debug("Can't roll back the transaction of the save: " + e.getMessage());
                failedSaveRollback = FailedSaveRollback.FAILED;
            }
            return;
        }
        if (isEndedByServer()) {
            failedSaveRollback = FailedSaveRollback.SERVER_ENDED;
            return;
        }
        log.debug("No savepoint before the failed save: the open transaction is left for the user to end");
        failedSaveRollback = FailedSaveRollback.KEPT;
    }

    /**
     * The database says the session has no transaction any more after the failed statement: the server ended it with
     * everything in it.
     */
    private boolean isEndedByServer() {
        DBCServerTransaction server = getExecutionContext() instanceof DBCTransactionProbe probe ? probe.probeTransaction() : null;
        if (server != null && server.kind() == DBCServerTransaction.Kind.NONE) {
            log.debug("The server ended the transaction with the failed save statement");
            return true;
        }
        return false;
    }

    @Nullable
    protected DBCExecutionContext getExecutionContext() {
        return executionContext;
    }

    public boolean hasInserts() {
        return !addedRows.isEmpty();
    }

    public boolean hasDeletes() {
        return !deletedRows.isEmpty();
    }

    public boolean hasUpdates() {
        return !changedRows.isEmpty();
    }

    @NotNull
    private DBSDataManipulator getDataManipulator(@NotNull DBSEntity entity) throws DBCException {
        if (entity instanceof DBSDataManipulator dm) {
            return dm;
        } else {
            throw new DBCException("Entity " + entity.getName() + " doesn't support data manipulation");
        }
    }

    private boolean isVirtualColumn(@Nullable DBDAttributeBinding column) {
        return column instanceof DBDAttributeBindingCustom;
    }

    protected final void collectChanges() {
        rowIdentifiers.clear();
        collectUpdatedRows();

        // Prepare rows
        for (R row : changedRows) {
            Map<DBDAttributeBinding, Object> changes = collectUpdateChanges(row);
            if (changes == null) {
                continue;
            }
            Map<DBDRowIdentifier, List<DBDAttributeBinding>> identifierGroups = new LinkedHashMap<>();
            for (DBDAttributeBinding changedAttr : changes.keySet()) {
                DBDRowIdentifier rowIdentifier = changedAttr.getRowIdentifier();
                if (rowIdentifier != null) {
                    identifierGroups.computeIfAbsent(rowIdentifier, k -> new ArrayList<>()).add(changedAttr);
                }
            }
            if (!identifierGroups.isEmpty()) {
                rowIdentifiers.put(row, identifierGroups);
            }
        }
    }

    final void releaseClonedValues() {
        for (DBDValue value : clonedValues) {
            value.release();
        }
        clonedValues.clear();
    }

    private void releasePreparedStatements() {
        releaseClonedValues();
        updateStatements.clear();
        insertStatements.clear();
        deleteStatements.clear();
        actions.clear();
    }

    protected abstract void collectUpdatedRows();

    protected void notifyContainer(@NotNull DBCStatistics statistics) {
    }

    @NotNull
    protected abstract DBCExecutionSource createExecutionSource(@NotNull DBSDataManipulator dataContainer);

    @Nullable
    protected abstract DBDDataReceiver getKeyReceiver(@NotNull DBDDataStatementInfo statement);


}
