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

import com.seizia.chromite.model.DBPDataSource;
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
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityRounded;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Finds the stored key of a row whose key a result set shows rounded ({@link DBSEntityRounded}).
 *
 * 설계: 보이는 값으로 비교하면 행을 찾지 못하거나, 똑같이 보이는 다른 행을 찾는다. 그래서 문장을 보내기 전에 저장과 같은 세션에서 저장된 값을 읽어
 * 그 값과 같은 행만 찾는다. 똑같이 보이는 행이 여럿이면 어느 행인지 알 수 없으므로 아무것도 고르지 않는다.
 * 보이는 값의 범위를 문장의 조건으로 쓰고 행 수를 먼저 세는 방법은 안전하지 않다: 격리 수준이 REPEATABLE READ이면 세는 문장은 트랜잭션이 시작된
 * 때의 행을 보고, 고치는 문장은 그 뒤에 다른 세션이 넣은 행까지 고친다(MySQL 8.4에서 1행으로 센 뒤 2행을 고침).
 *
 * 반올림되는 열은 서버에 묻는다. 저장 하나가 이 개체 하나를 쓰므로 테이블마다 한 번만 묻는다. 근삿값 형식의 열이 키에 없으면 묻지 않는다: 읽어 둔 열과
 * 결과의 열 가운데 하나라도, 또는 값이 그런 형식이면 묻는다. 결과의 열은 조회할 때의 형식이라, 읽어 둔 뒤에 바뀐 형식도 안다. 결과를 읽은 뒤에 바뀐 열의 값은
 * 반올림되지 않은 값이므로 그대로 비교해도 다른 행을 찾지 않는다. 서버가 답하지 않으면 읽어 둔 형식으로 대신하지 않고 실패한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 931, docs/chromite/swing-grid-editing.md "FLOAT 키로 찾는 행")
 * - 2026-12-28 키 열의 이름을 서버에 있는 열의 이름으로 쌈 (작업 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-28 정수로 읽어 둔 키 열의 값이 소수이고 처리기가 소수를 자르면 저장하지 않음({@link #isCut}). 소수를 잘라 보내므로 키가 0.5인 행 대신 0인 행이 바뀌었다
 *   (작업 966, 같은 문서 같은 절)
 * - 2026-12-28 반올림되는 열을 읽어 둔 형식으로 정하지 않고 서버에 물음({@link #getRoundedColumns}). 앱이 읽은 뒤 FLOAT으로 바뀐 열의 키로
 *   고치면 똑같이 보이는 다른 행이 바뀌었다 (작업 966, 같은 문서 같은 절)
 */
public final class StoredRowKey {

    /**
     * How many stored keys look like a key.
     */
    public enum Match {
        /** The key has no rounded column */
        NOT_ROUNDED,
        NONE,
        ONE,
        SEVERAL
    }

    /**
     * @param key     the key, with the stored values when one stored key looks like it
     * @param columns the names of its rounded columns
     */
    public record Result(@NotNull Match match, @NotNull List<DBDAttributeValue> key, @NotNull List<String> columns) {
    }

    private final Map<DBSEntity, Set<String>> roundedColumns = new HashMap<>();

    /**
     * Reads the stored values in the session's context, and so in its transaction.
     *
     * @throws DBException also when a value of the key would be sent as another number: that key may be the one of another row
     */
    @NotNull
    public Result find(
        @NotNull DBCSession session,
        @NotNull DBSEntity entity,
        @NotNull List<DBDAttributeValue> key
    ) throws DBException {
        for (DBDAttributeValue value : key) {
            DBSAttributeBase column = getColumn(value.getAttribute());
            if (column != null && value.getValue() instanceof Number number && hasFraction(number) && isCut(session, column)) {
                throw new DBCException(NLS.bind(DataMessages.controls_resultset_key_no_integer,
                    new Object[]{entity.getName(), column.getName(), column.getTypeName(), number}));
            }
        }
        if (!(entity instanceof DBSEntityRounded table) || key.stream().noneMatch(StoredRowKey::mayBeRounded)) {
            return new Result(Match.NOT_ROUNDED, key, List.of());
        }
        try (DBCSession readSession = session.getExecutionContext().openSession(
            session.getProgressMonitor(), DBCExecutionPurpose.UTIL, "Read the stored key of a row")
        ) {
            Set<String> roundedNames = getRoundedColumns(readSession, entity, key);
            List<Integer> rounded = new ArrayList<>();
            List<String> names = new ArrayList<>();
            List<DBDAttributeConstraint> constraints = SavedRowCheck.createConstraints(key);
            StringJoiner columns = new StringJoiner(", ");
            for (int i = 0; i < key.size(); i++) {
                DBDAttributeValue value = key.get(i);
                String name = getColumnName(value);
                if (roundedNames.contains(name) && !DBUtils.isNullValue(value.getValue())) {
                    rounded.add(i);
                    names.add(name);
                    constraints.get(i).setCriteria(table.getRoundedCondition(toDouble(value)));
                    String quotedName = getQuotedColumn(entity.getDataSource(), value);
                    columns.add(quotedName).add(table.getStoredValueExpression(quotedName));
                }
            }
            if (rounded.isEmpty()) {
                return new Result(Match.NOT_ROUNDED, key, names);
            }
            // Rows with the same stored key are no reason to refuse: the user may have chosen a key that several rows share
            StringBuilder query = new StringBuilder("SELECT DISTINCT ").append(columns).append(" FROM ")
                .append(DBUtils.getObjectFullName(entity, DBPEvaluationContext.DML));
            SQLUtils.appendQueryConditions(entity.getDataSource(), query, null, new DBDDataFilter(constraints));
            Set<List<Number>> found = new LinkedHashSet<>();
            // Not a prepared statement: with one the driver may read all digits, and the rows would not look as they do in a result
            try (DBCStatement statement = DBUtils.makeStatement(
                null, readSession, DBCStatementType.SCRIPT, query.toString(), 0, 0)
            ) {
                if (statement.executeStatement()) {
                    try (DBCResultSet resultSet = statement.openResultSet()) {
                        while (resultSet != null && resultSet.nextRow()) {
                            List<Number> stored = readStoredValues(resultSet, key, rounded);
                            if (stored != null) {
                                found.add(stored);
                            }
                        }
                    }
                }
            }
            if (found.size() != 1) {
                return new Result(found.isEmpty() ? Match.NONE : Match.SEVERAL, key, names);
            }
            List<DBDAttributeValue> result = new ArrayList<>(key);
            List<Number> stored = found.iterator().next();
            for (int i = 0; i < stored.size(); i++) {
                result.set(rounded.get(i), new DBDAttributeValue(key.get(rounded.get(i)).getAttribute(), stored.get(i)));
            }
            return new Result(Match.ONE, result, names);
        }
    }

    /**
     * The columns of the table that the server gives out rounded. The server is asked once, and only when one of the values may be
     * of such a column.
     */
    @NotNull
    Set<String> getRoundedColumns(
        @NotNull DBCSession readSession,
        @NotNull DBSEntity entity,
        @NotNull List<DBDAttributeValue> values
    ) throws DBException {
        if (!(entity instanceof DBSEntityRounded table) || values.stream().noneMatch(StoredRowKey::mayBeRounded)) {
            return Set.of();
        }
        Set<String> result = roundedColumns.get(entity);
        if (result == null) {
            try {
                result = table.readRoundedColumns(readSession);
            } catch (DBException e) {
                throw new DBCException("Can't read which columns of " + entity.getName() + " the server gives out rounded", e);
            }
            roundedColumns.put(entity, result);
        }
        return result;
    }

    private static boolean mayBeRounded(@NotNull DBDAttributeValue value) {
        DBSAttributeBase attribute = value.getAttribute();
        return value.getValue() instanceof Double || value.getValue() instanceof Float || isApproximate(getColumn(attribute))
            // The type at the time of the query: the column may have been read before the last ALTER TABLE
            || attribute instanceof DBDAttributeBinding binding && isApproximate(binding.getMetaAttribute());
    }

    /**
     * Whether the value handler sends a fraction to the column as a whole number. Not every one does: a column of SQLite holds
     * 0.5 whatever its type is, and its handler takes and sends any object.
     */
    private static boolean isCut(@NotNull DBCSession session, @NotNull DBSAttributeBase column) {
        return switch (column.getTypeID()) {
            case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT, Types.BIT, Types.BOOLEAN -> {
                Class<?> valueType = DBUtils.findValueHandler(session, column).getValueObjectType(column);
                yield valueType == Boolean.class || Number.class.isAssignableFrom(valueType);
            }
            default -> false;
        };
    }

    private static boolean hasFraction(@NotNull Number number) {
        if (number instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros().scale() > 0;
        }
        return (number instanceof Double || number instanceof Float) && number.doubleValue() != Math.rint(number.doubleValue());
    }

    /**
     * Whether the column is of a type that a server may give out rounded.
     */
    public static boolean isApproximate(@Nullable DBSAttributeBase attribute) {
        return attribute != null
            && (attribute.getTypeID() == Types.REAL || attribute.getTypeID() == Types.FLOAT || attribute.getTypeID() == Types.DOUBLE);
    }

    /**
     * The number of a value. It is a text when the column was one of text when it was read.
     */
    static double toDouble(@NotNull DBDAttributeValue value) throws DBCException {
        if (value.getValue() instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value.getValue()).trim());
        } catch (NumberFormatException e) {
            throw new DBCException("The value of the FLOAT column " + getColumnName(value) + " is no number", e);
        }
    }

    @NotNull
    static String getColumnName(@NotNull DBDAttributeValue value) {
        DBSAttributeBase column = getColumn(value.getAttribute());
        return column == null ? value.getAttribute().getName() : column.getName();
    }

    @NotNull
    static String getQuotedColumn(@NotNull DBPDataSource dataSource, @NotNull DBDAttributeValue value) {
        DBSAttributeBase column = getColumn(value.getAttribute());
        return DBUtils.getQuotedIdentifier(dataSource, column == null ? value.getAttribute() : column);
    }

    /**
     * @return null when the row does not look like the key. A value the user typed has all digits, so it may also be the stored one
     */
    @Nullable
    private static List<Number> readStoredValues(
        @NotNull DBCResultSet resultSet,
        @NotNull List<DBDAttributeValue> key,
        @NotNull List<Integer> rounded
    ) throws DBException {
        List<Number> result = new ArrayList<>();
        for (int i = 0; i < rounded.size(); i++) {
            double value = toDouble(key.get(rounded.get(i)));
            // As floats: a result gives 0.1 as a double or as a float, by the type of the column, and these are two numbers. The six
            // digits of another shown value are always another float
            if (!(resultSet.getAttributeValue(i * 2) instanceof Number shown)
                || !(resultSet.getAttributeValue(i * 2 + 1) instanceof Number stored)
                || shown.floatValue() != (float) value && stored.doubleValue() != value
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
    private static DBSAttributeBase getColumn(@NotNull DBSAttributeBase attribute) {
        return attribute instanceof DBDAttributeBinding binding ? binding.getEntityAttribute() : attribute;
    }
}
