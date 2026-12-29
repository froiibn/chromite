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

import com.seizia.chromite.ui.swing.internal.ConnectionMessages;
import com.seizia.chromite.ui.swing.internal.GridFilterMessages;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataKind;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeConstraint;
import com.seizia.chromite.model.data.DBDDisplayFormat;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.exec.DBCExecutionPurpose;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.utils.ArrayUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * A condition on one column: the operators its type has, and the typed texts made a constraint of the model.
 *
 * 설계: 결과 그리드의 열 필터({@link ResultSetColumnFilterPopup})와 쿼리 디자이너({@link QueryDesignerModel})가 같이 쓴다. 같은 연산자와 값이면 두
 * 화면의 SQL이 같다. 값은 모델이 방언으로 바꾼다: 연산자 조건은 열 제약의 연산자와 값으로 두고, 모델 연산자로 나타낼 수 없는 조건(포함·시작·끝, 범위)은
 * {@link SQLUtils#convertValueToSQL}과 방언의 {@code getQuotedString}으로 조건 글자를 만든다. 사용자가 쓴 글자가 그대로 SQL에 들어가지 않는다.
 *
 * 변경 이력:
 * - 2026-12-29 {@link ResultSetColumnFilterPopup}에서 나눔: 쿼리 디자이너의 조건이 같은 연산자와 값 처리를 쓴다 (docs/chromite/query-designer.md)
 */
final class ColumnCondition {

    private static final Log log = Log.getLog(ColumnCondition.class);

    private static final char LIKE_ESCAPE = '!';

    /**
     * The operators. {@link #VALUES} is the value list of the column filter, not a condition of this class.
     */
    enum Op {
        VALUES(0, null),
        EQUALS(1, DBCLogicalOperator.EQUALS),
        NOT_EQUALS(1, DBCLogicalOperator.NOT_EQUALS),
        CONTAINS(1, null),
        STARTS_WITH(1, null),
        ENDS_WITH(1, null),
        LIKE(1, DBCLogicalOperator.LIKE),
        GREATER(1, DBCLogicalOperator.GREATER),
        GREATER_EQUALS(1, DBCLogicalOperator.GREATER_EQUALS),
        LESS(1, DBCLogicalOperator.LESS),
        LESS_EQUALS(1, DBCLogicalOperator.LESS_EQUALS),
        BETWEEN(2, null),
        IS_NULL(0, DBCLogicalOperator.IS_NULL),
        IS_NOT_NULL(0, DBCLogicalOperator.IS_NOT_NULL);

        final int arguments;
        @Nullable
        final DBCLogicalOperator operator;

        Op(int arguments, @Nullable DBCLogicalOperator operator) {
            this.arguments = arguments;
            this.operator = operator;
        }

        @NotNull
        String getLabel() {
            return switch (this) {
                case VALUES -> GridFilterMessages.gridfilter_op_values;
                case EQUALS -> "="; //$NON-NLS-1$
                case NOT_EQUALS -> "≠"; //$NON-NLS-1$
                case CONTAINS -> GridFilterMessages.gridfilter_op_contains;
                case STARTS_WITH -> GridFilterMessages.gridfilter_op_starts_with;
                case ENDS_WITH -> GridFilterMessages.gridfilter_op_ends_with;
                case LIKE -> "LIKE"; //$NON-NLS-1$
                case GREATER -> ">"; //$NON-NLS-1$
                case GREATER_EQUALS -> "≥"; //$NON-NLS-1$
                case LESS -> "<"; //$NON-NLS-1$
                case LESS_EQUALS -> "≤"; //$NON-NLS-1$
                case BETWEEN -> GridFilterMessages.gridfilter_op_between;
                case IS_NULL -> "IS NULL"; //$NON-NLS-1$
                case IS_NOT_NULL -> "IS NOT NULL"; //$NON-NLS-1$
            };
        }

        @Override
        public String toString() {
            return getLabel();
        }
    }

    /**
     * What a condition is compared with.
     *
     * @param text   the text of the field
     * @param filled the field was filled with the text and nothing was typed in it since: the text is a value's own text
     * @param value  the value a filled text is the text of, if there is one
     */
    record Operand(@NotNull String text, boolean filled, @Nullable Object value) {
        @NotNull
        static Operand typed(@NotNull String text) {
            return new Operand(text, false, null);
        }
    }

    /**
     * Input no condition can be made of; its message is for the user.
     */
    static final class InvalidInput extends Exception {
        InvalidInput(@NotNull String message) {
            super(message);
        }
    }

    private final DBPDataSource dataSource;
    @Nullable
    private final DBCExecutionContext context;
    private final DBSTypedObject type;
    private final DBDValueHandler valueHandler;

    /**
     * @param context the context the value handler makes values in, null when there is no connection: then only conditions
     *                without a value of the column's type can be made
     */
    ColumnCondition(@NotNull DBPDataSource dataSource, @Nullable DBCExecutionContext context, @NotNull DBSTypedObject type,
                    @NotNull DBDValueHandler valueHandler) {
        this.dataSource = dataSource;
        this.context = context;
        this.type = type;
        this.valueHandler = valueHandler;
    }

    /**
     * Operators for the column's data kind, as far as its value handler supports them (like the SWT filter menu); numbers
     * and dates that compare get all comparisons and the range, and every column gets IS NULL and IS NOT NULL.
     */
    @NotNull
    List<Op> getOperators() {
        DBCLogicalOperator[] supported = valueHandler.getSupportedOperators(type);
        DBPDataKind kind = type.getDataKind();
        List<Op> ops = new ArrayList<>();
        addIfSupported(ops, supported, Op.EQUALS, Op.NOT_EQUALS);
        if (kind == DBPDataKind.STRING && ArrayUtils.contains(supported, DBCLogicalOperator.LIKE)) {
            ops.add(Op.CONTAINS);
            ops.add(Op.STARTS_WITH);
            ops.add(Op.ENDS_WITH);
            ops.add(Op.LIKE);
        }
        if ((kind == DBPDataKind.NUMERIC || kind == DBPDataKind.DATETIME)
            && (ArrayUtils.contains(supported, DBCLogicalOperator.GREATER) || ArrayUtils.contains(supported, DBCLogicalOperator.LESS))) {
            // Value handlers list only > and < (e.g. the JDBC number handler); a column that compares also takes ≥, ≤ and BETWEEN
            ops.add(Op.GREATER);
            ops.add(Op.GREATER_EQUALS);
            ops.add(Op.LESS);
            ops.add(Op.LESS_EQUALS);
            ops.add(Op.BETWEEN);
        }
        // Value handlers don't list the NULL tests; every column can be tested for NULL
        ops.add(Op.IS_NULL);
        ops.add(Op.IS_NOT_NULL);
        return ops;
    }

    private static void addIfSupported(@NotNull List<Op> ops, @NotNull DBCLogicalOperator[] supported, @NotNull Op... candidates) {
        for (Op op : candidates) {
            if (ArrayUtils.contains(supported, op.operator)) {
                ops.add(op);
            }
        }
    }

    /**
     * Sets the condition of a constraint.
     *
     * @param second the end of a range; not used by other operators
     */
    void apply(@NotNull DBDAttributeConstraint constraint, @NotNull Op op, @NotNull Operand first, @NotNull Operand second) throws InvalidInput {
        switch (op) {
            case VALUES -> throw new IllegalArgumentException("Not a condition: " + op);
            case IS_NULL, IS_NOT_NULL -> constraint.setOperator(op.operator);
            case LIKE -> {
                constraint.setOperator(op.operator);
                constraint.setValue(requireText(first));
            }
            case EQUALS, NOT_EQUALS, GREATER, GREATER_EQUALS, LESS, LESS_EQUALS -> {
                constraint.setOperator(op.operator);
                constraint.setValue(parseValue(first));
            }
            case CONTAINS -> constraint.setCriteria(likeCriteria("%" + escapeLike(requireText(first)) + "%")); //$NON-NLS-1$ //$NON-NLS-2$
            case STARTS_WITH -> constraint.setCriteria(likeCriteria(escapeLike(requireText(first)) + "%")); //$NON-NLS-1$
            case ENDS_WITH -> constraint.setCriteria(likeCriteria("%" + escapeLike(requireText(first)))); //$NON-NLS-1$
            case BETWEEN -> {
                String low = toSqlLiteral(parseValue(first));
                String high = toSqlLiteral(parseValue(second));
                constraint.setCriteria("BETWEEN " + low + " AND " + high); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
    }

    /**
     * Whether a typed text is the value as it is: the value of a string column is its text, with the spaces and tabs
     * around it. The value handlers of other kinds don't read them (a number with spaces is invalid, a boolean with spaces
     * is false), so a text typed for them is trimmed.
     */
    private boolean isTextValue() {
        return type.getDataKind() == DBPDataKind.STRING;
    }

    /**
     * The text of a condition, refused when nothing was entered: an empty field, or for a column that is not a string one
     * a field of spaces only. A string column's spaces are a value ({@link #isTextValue}), and a filled text is a value's
     * own text, an empty string too.
     */
    @NotNull
    private String requireText(@NotNull Operand operand) throws InvalidInput {
        String text = operand.text;
        if (!operand.filled && (isTextValue() ? text.isEmpty() : text.isBlank())) {
            throw new InvalidInput(GridFilterMessages.gridfilter_value_required);
        }
        return text;
    }

    /**
     * The value of a text as the column's value handler makes it (as the grid's cell editor does, which does not trim
     * either). A filled text is a value's own text and a string column's text is its value, so neither is trimmed; a
     * text typed for another kind is trimmed for its value handler ({@link #isTextValue}). A text filled with a value's
     * text stands for that value, as the cell editor keeps the value of an unchanged text: its text need not read back to
     * the same value (a binary value in the text format).
     */
    @NotNull
    private Object parseValue(@NotNull Operand operand) throws InvalidInput {
        String text = requireText(operand);
        if (operand.filled && operand.value != null) {
            return operand.value;
        }
        if (context == null) {
            throw new InvalidInput(NLS.bind(ConnectionMessages.activity_not_connected, dataSource.getContainer().getName()));
        }
        String input = operand.filled || isTextValue() ? text : text.trim();
        Object value;
        try (DBCSession session = context.openSession(new VoidProgressMonitor(), DBCExecutionPurpose.UTIL, "Make filter value")) { //$NON-NLS-1$
            value = valueHandler.getValueFromObject(session, type, input, false, true);
        } catch (DBCException | RuntimeException e) {
            // The value handler's message is technical ("Value [abc] can't be read as a value of …"): name the input instead
            log.debug("Invalid filter value " + text, e);
            throw new InvalidInput(NLS.bind(GridFilterMessages.gridfilter_value_invalid, input));
        }
        if (DBUtils.isNullValue(value)) {
            throw new InvalidInput(NLS.bind(GridFilterMessages.gridfilter_value_invalid, text));
        }
        return value;
    }

    /**
     * A value as an SQL literal of the dialect (the model's conversion for filter conditions).
     */
    @NotNull
    private String toSqlLiteral(@NotNull Object value) {
        return SQLUtils.convertValueToSQL(dataSource, type, valueHandler, value, DBDDisplayFormat.NATIVE, true);
    }

    /**
     * A LIKE condition with a literal pattern: case-insensitive where the column supports ILIKE (PostgreSQL), like the
     * value search.
     */
    @NotNull
    private String likeCriteria(@NotNull String pattern) {
        boolean caseInsensitive = ArrayUtils.contains(valueHandler.getSupportedOperators(type), DBCLogicalOperator.ILIKE);
        return (caseInsensitive ? DBCLogicalOperator.ILIKE : DBCLogicalOperator.LIKE).getExpression() + " " //$NON-NLS-1$
            + dataSource.getSQLDialect().getQuotedString(pattern)
            + " ESCAPE '" + LIKE_ESCAPE + "'"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Makes the LIKE wildcards of a text literal: %, _ and [ (a character class in SQL Server) and the escape character.
     */
    @NotNull
    private static String escapeLike(@NotNull String text) {
        StringBuilder result = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == LIKE_ESCAPE || c == '%' || c == '_' || c == '[') {
                result.append(LIKE_ESCAPE);
            }
            result.append(c);
        }
        return result.toString();
    }
}
