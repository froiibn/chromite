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

import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeConstraint;
import com.seizia.chromite.model.data.DBDAttributeValue;
import com.seizia.chromite.model.data.DBDDataFilter;
import com.seizia.chromite.model.data.messages.DataMessages;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.exec.DBCStatementType;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSAttributeRounded;
import com.seizia.chromite.model.struct.DBSEntity;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Finds the stored key of a row whose key a result set shows rounded ({@link DBSAttributeRounded}).
 *
 * 설계: 보이는 값으로 비교하면 행을 찾지 못하거나, 똑같이 보이는 다른 행을 찾는다. 그래서 문장을 보내기 전에 저장과 같은 세션에서 저장된 값을 읽어
 * 그 값과 같은 행만 찾는다. 똑같이 보이는 행이 여럿이면 어느 행인지 알 수 없으므로 아무것도 고르지 않는다.
 * 보이는 값의 범위를 문장의 조건으로 쓰고 행 수를 먼저 세는 방법은 안전하지 않다: 격리 수준이 REPEATABLE READ이면 세는 문장은 트랜잭션이 시작된
 * 때의 행을 보고, 고치는 문장은 그 뒤에 다른 세션이 넣은 행까지 고친다(MySQL 8.4에서 1행으로 센 뒤 2행을 고침).
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 931, docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 * - 2026-12-28 키 열의 이름을 서버에 있는 열의 이름으로 쌈 (작업 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 */
public final class StoredRowKey {

    private StoredRowKey() {
    }

    /**
     * Reads the stored values in the session's context, and so in its transaction.
     *
     * @return the key with the stored values; the same key when it has no rounded value or no row shows it; null when several
     *     stored keys look like it
     */
    @Nullable
    public static List<DBDAttributeValue> find(
        @NotNull DBCSession session,
        @NotNull DBSEntity entity,
        @NotNull List<DBDAttributeValue> key
    ) throws DBException {
        List<Integer> rounded = new ArrayList<>();
        List<DBDAttributeConstraint> constraints = SavedRowCheck.createConstraints(key);
        StringJoiner columns = new StringJoiner(", ");
        for (int i = 0; i < key.size(); i++) {
            DBDAttributeValue value = key.get(i);
            if (getColumn(value.getAttribute()) instanceof DBSAttributeRounded column && column.isRoundedInResults()
                && value.getValue() instanceof Number number
            ) {
                rounded.add(i);
                constraints.get(i).setCriteria(column.getRoundedCondition(number));
                String name = DBUtils.getQuotedIdentifier(entity.getDataSource(), getColumn(value.getAttribute()));
                columns.add(name).add(column.getStoredValueExpression(name));
            }
        }
        if (rounded.isEmpty()) {
            return key;
        }
        // Rows with the same stored key are no reason to refuse: the user may have chosen a key that several rows share
        StringBuilder query = new StringBuilder("SELECT DISTINCT ").append(columns).append(" FROM ")
            .append(DBUtils.getObjectFullName(entity, DBPEvaluationContext.DML));
        SQLUtils.appendQueryConditions(entity.getDataSource(), query, null, new DBDDataFilter(constraints));
        Set<List<Number>> found = new LinkedHashSet<>();
        try (
            DBCSession readSession = session.getExecutionContext().openSession(
                session.getProgressMonitor(), DBCExecutionPurpose.UTIL, "Read the stored key of a row");
            // Not a prepared statement: with one the driver may read all digits, and the rows would not look as they do in a result
            DBCStatement statement = DBUtils.makeStatement(null, readSession, DBCStatementType.SCRIPT, query.toString(), 0, 0)
        ) {
            if (statement.executeStatement()) {
                try (DBCResultSet resultSet = statement.openResultSet()) {
                    while (resultSet != null && resultSet.nextRow()) {
                        List<Number> stored = readStoredValues(readSession, resultSet, key, rounded);
                        if (stored != null) {
                            found.add(stored);
                        }
                    }
                }
            }
        }
        if (found.size() > 1) {
            return null;
        }
        List<DBDAttributeValue> result = new ArrayList<>(key);
        for (List<Number> stored : found) {
            for (int i = 0; i < stored.size(); i++) {
                result.set(rounded.get(i), new DBDAttributeValue(key.get(rounded.get(i)).getAttribute(), stored.get(i)));
            }
        }
        return result;
    }

    /**
     * @return null when the row does not look like the key. A value the user typed has all digits, so it may also be the stored one
     */
    @Nullable
    private static List<Number> readStoredValues(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull List<DBDAttributeValue> key,
        @NotNull List<Integer> rounded
    ) throws DBException {
        List<Number> result = new ArrayList<>();
        for (int i = 0; i < rounded.size(); i++) {
            double value = ((Number) key.get(rounded.get(i)).getValue()).doubleValue();
            DBSAttributeBase column = getColumn(key.get(rounded.get(i)).getAttribute());
            // Read as the grid reads it: 0.1 as a double and as a float are two numbers
            Object read = DBUtils.findValueHandler(session, column).fetchValueObject(session, resultSet, column, i * 2);
            if (!(read instanceof Number shown)
                || !(resultSet.getAttributeValue(i * 2 + 1) instanceof Number stored)
                || shown.doubleValue() != value && stored.doubleValue() != value
            ) {
                return null;
            }
            result.add(stored);
        }
        return result;
    }

    @NotNull
    static DBCException refuse(@NotNull DBSEntity entity, @NotNull List<DBDAttributeValue> key) {
        StringJoiner columns = new StringJoiner(", ");
        for (DBDAttributeValue value : key) {
            columns.add(value.getAttribute().getName());
        }
        return new DBCException(NLS.bind(DataMessages.controls_resultset_key_looks_same, entity.getName(), columns));
    }

    @Nullable
    static DBSAttributeBase getColumn(@NotNull DBSAttributeBase attribute) {
        return attribute instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : attribute;
    }
}
