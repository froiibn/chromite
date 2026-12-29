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
package com.seizia.chromite.model.impl.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.Log;
import com.seizia.chromite.ModelPreferences;
import com.seizia.chromite.model.DBPAttributeReferencePurpose;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLQueryGenerator;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.parser.SQLSemanticProcessor;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSContextBoundAttribute;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.Pair;

import java.lang.reflect.Array;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Standard SQL query generator: conditions, ordering and filters of result queries.
 *
 * 설계(Chromite): 결과 정렬(머리글 정렬)은 쿼리가 돌려주는 행을 바꾸지 않고 그 순서만 정한다. 그래서 쿼리의 ORDER BY는 정렬이 있으면 바뀌고
 * (뒤에 덧붙이면 보이는 순서가 그대로였다), ORDER BY가 행을 고르는 쿼리(TOP·LIMIT·FETCH 등)는 쿼리를 감싸 그 바깥에서 정렬한다.
 * 쿼리를 감쌀 때는 쿼리의 ORDER BY를 바깥으로 옮긴다(SQL Server는 파생 테이블 안의 ORDER BY를 거부한다).
 * 한 조건의 모든 항은 첫 항에 쓴 열 이름을 그대로 쓴다. 항마다 이름을 따로 정하면 {@code a AS b}에서 한 항은 {@code a}, 다른 항은 테이블의 다른
 * 열 {@code b}를 가리킨다. 감싼 쿼리의 바깥에는 결과 열의 이름(별칭)만 있으므로 그것을 쓴다.
 *
 * 변경 이력:
 * - 2026-11-08 Chromite: 감싼 필터 쿼리의 ORDER BY를 바깥으로 옮김(SQL Server 별칭·계산 열 필터 실패), 행을 고르는 ORDER BY가 있는
 *   쿼리의 정렬은 감싸서 함 (docs/chromite/swing-grid-column-filters.md "정렬과 쿼리의 ORDER BY")
 * - 2026-11-08 Chromite: 결과 열이 아닌 것으로 정렬하는 쿼리를 감쌀 때 바깥 열 목록을 따로 씀(숨은 정렬 열 제외, evening #23)
 * - 2026-11-17 Chromite: 문장 접두어가 있는 쿼리는 방언의 하위 질의 형태 바깥에 필터·정렬을 둠({@link #getPrefixedFilterQuery}). 괄호로
 *   감싸면 접두어가 괄호 안에 들어가 서버가 거절하고, 파싱해 조건을 넣으면 접두어를 잃는다(앱 변경 #139 작업 6b,
 *   docs/chromite/shardsphere.md "접두어 문장 다시 읽기")
 * - 2026-12-27 Chromite: 행의 키인 조건({@link DBDAttributeConstraint#isRowKey})의 값은 방언의 {@code getRowKeyOperand}로 씀
 *   (작업 848, docs/chromite/swing-grid-editing.md "한 행을 찾는 조건의 문자 값")
 * - 2026-12-28 Chromite: 결과 열의 이름은 서버의 이름이라 {@code getQuotedObjectName}으로 쌈. 이름이 {@code "v"}인 열의 필터가 열 {@code v}를
 *   골랐다 (작업 869, docs/chromite/model-fixes.md "따옴표로 싸인 것처럼 보이는 이름")
 * - 2026-12-28 Chromite: 여러 값이나 NULL이 든 조건의 둘째 항이 첫 항과 같은 이름을 씀. 감싼 쿼리의 조건과 정렬은 별칭을 씀(MySQL, MariaDB).
 *   {@code a AS b}의 필터가 말없이 다른 행을 보였다 (작업 967, docs/chromite/swing-grid-column-filters.md "별칭이 있는 열")
 * - 2026-12-29 Chromite: 조건의 큰 값을 읽지 못하면 {@link DBException} (작업 1020,
 *   docs/chromite/swing-data-transfer.md "읽지 못한 큰 값")
 */
public class StandardSQLDialectQueryGenerator implements SQLQueryGenerator {
    private static final Log log = Log.getLog(StandardSQLDialectQueryGenerator.class);
    private static final String NESTED_QUERY_AlIAS = "z_q";

    public static StandardSQLDialectQueryGenerator INSTANCE = new StandardSQLDialectQueryGenerator();

    public static final Pattern PATTERN_COLUMN_NAME = Pattern.compile(
        "(([a-z_][a-z0-9_]*)|(\\\"([a-z_][a-z0-9_]*)\\\"))(\\.(([a-z_][a-z0-9_]*)|(\\\"([a-z_][a-z0-9_]*)\\\")))*",
        Pattern.CASE_INSENSITIVE
    );


    @Override
    public void appendQueryConditions(
        @NotNull DBPDataSource dataSource,
        @NotNull StringBuilder query,
        @Nullable String tableAlias,
        @Nullable DBDDataFilter dataFilter
    ) throws DBException {
        if (dataFilter != null && dataFilter.hasConditions()) {
            query.append("\nWHERE "); //$NON-NLS-1$
            appendConditionString(dataFilter, dataSource, tableAlias, query, true);
        }
    }

    @Override
    public void appendQueryOrder(
        DBPDataSource dataSource,
        @NotNull StringBuilder query,
        @Nullable String tableAlias,
        @Nullable DBDDataFilter dataFilter
    ) {
        if (dataFilter != null) {
            // Construct ORDER BY
            if (dataFilter.hasOrdering()) {
                query.append("\nORDER BY "); //$NON-NLS-1$
                appendOrderString(dataFilter, dataSource, tableAlias, false, query);
            }
        }
    }

    @Override
    public void appendConditionString(
        @NotNull DBDDataFilter filter,
        @NotNull List<DBDAttributeConstraint> constraints,
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        @NotNull StringBuilder query,
        boolean inlineCriteria,
        boolean subQuery
    ) throws DBException {
        try {
            appendConditions(filter, constraints, dataSource, conditionTable, query, inlineCriteria, subQuery);
        } catch (DBRuntimeException e) {
            throw new DBException("Can't write the value of a condition", e);
        }
    }

    private void appendConditions(
        @NotNull DBDDataFilter filter,
        @NotNull List<DBDAttributeConstraint> constraints,
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        @NotNull StringBuilder query,
        boolean inlineCriteria,
        boolean subQuery
    ) throws DBException {
        if (filter.isUseDisjunctiveNormalForm() && constraints.size() > 1) {
            for (DBDAttributeConstraint c : constraints) {
                if (c.getOperator() != DBCLogicalOperator.IN || c.isReverseOperator()) {
                    throw new DBException("DNF requires all constraints to be IN operator without NOT");
                }
            }

            var names = constraints.stream()
                .map(constraint -> getConstraintAttributeName(dataSource, conditionTable, constraint, subQuery, true))
                .toList();

            var values = constraints.stream()
                .map(DBDAttributeConstraintBase::getValue)
                .map(Object[].class::cast)
                .toList();

            int count = values.getFirst().length;
            for (int i = 1; i < values.size(); i++) {
                if (values.get(i).length != count) {
                    throw new DBException("DNF requires all constraints to have the same number of values");
                }
            }

            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    query.append(" OR ");
                }
                query.append('(');
                for (int j = 0; j < constraints.size(); j++) {
                    if (j > 0) {
                        query.append(" AND ");
                    }

                    var name = names.get(j);
                    query.append(name);

                    var value = values.get(j)[i];
                    if (DBUtils.isNullValue(value)) {
                        if (dataSource.getSQLDialect().useEmptyStringForNulls()) {
                            query.append(" = ''");
                        } else {
                            query.append(" IS NULL");
                        }
                    } else {
                        query.append(" = ");
                        query.append(getStringValue(dataSource, constraints.get(j), inlineCriteria, value));
                    }
                }
                query.append(')');
            }
            if (count == 0) {
                // Special care for cases when we have no values. Reflects behavior in the else branch
                for (int i = 0; i < constraints.size(); i++) {
                    if (i > 0) {
                        query.append(" AND ");
                    }
                    query.append(names.get(i)).append(" IS NULL");
                }
            }
        } else {
            final String operator = filter.isAnyConstraint() ? " OR " : " AND ";  //$NON-NLS-1$ $NON-NLS-2$

            for (int index = 0; index < constraints.size(); index++) {
                final DBDAttributeConstraint constraint = constraints.get(index);
                if (index > 0) {
                    query.append(operator);
                }
                if (constraints.size() > 1) {
                    // Add parenthesis for the sake of sanity
                    // Constraint may consist of several conditions and we don't want to break operator precedence
                    query.append('(');
                }

                String attrName = getConstraintAttributeName(dataSource, conditionTable, constraint, subQuery, true);
                if (constraint.getAttribute() != null) {
                    attrName = dataSource.getSQLDialect().getTypeCastClause(constraint.getAttribute(), attrName, true, true);
                }
                query
                    .append(attrName)
                    .append(' ')
                    .append(getConstraintCondition(dataSource, constraint, attrName, inlineCriteria));
                if (constraints.size() > 1) {
                    query.append(')');
                }
            }

            if (!CommonUtils.isEmpty(filter.getWhere())) {
                if (!constraints.isEmpty()) {
                    query.append(operator).append('(').append(filter.getWhere()).append(')');
                } else {
                    query.append(filter.getWhere());
                }
            }
        }
    }

    @NotNull
    @Override
    public String getQueryWithAppliedFilters(
        @Nullable DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull String sqlQuery,
        @NotNull DBDDataFilter dataFilter
    ) throws DBException {
        if (dataSource.getSQLDialect().getStatementPrefixLength(sqlQuery) > 0) {
            return getPrefixedFilterQuery(dataSource, sqlQuery, dataFilter);
        }
        boolean isForceFilterSubQuery = dataSource.getSQLDialect().supportsSubqueries() && dataSource.getContainer()
            .getPreferenceStore()
            .getBoolean(ModelPreferences.SQL_FILTER_FORCE_SUBSELECT);
        if (isForceFilterSubQuery) {
            return getWrappedFilterQuery(dataSource, sqlQuery, dataFilter);
        }
        if (dataFilter.hasOrdering() && SQLSemanticProcessor.isSortedOutside(dataSource.getSQLDialect(), sqlQuery)) {
            // The query's ORDER BY picks its rows (TOP, LIMIT, FETCH...): a sort of the result orders those rows and must
            // not pick others, so the conditions go into the query as usual and the sort goes around it
            DBDDataFilter conditions = new DBDDataFilter(dataFilter);
            conditions.resetOrderBy();
            String filteredQuery = conditions.hasConditions()
                ? getQueryWithAppliedFilters(monitor, dataSource, sqlQuery, conditions)
                : sqlQuery;
            StringBuilder sortedQuery = new StringBuilder(filteredQuery.length() + 100);
            sortedQuery.append("SELECT * FROM (\n").append(filteredQuery).append("\n) ").append(NESTED_QUERY_AlIAS);
            sortedQuery.append(" ORDER BY "); //$NON-NLS-1$
            SQLUtils.appendOrderString(dataFilter, dataSource, NESTED_QUERY_AlIAS, true, sortedQuery);
            return sortedQuery.toString();
        }
        try {
            return SQLSemanticProcessor.injectFiltersToQuery(monitor, dataSource, sqlQuery, dataFilter);
        } catch (DBException ignored) {
            return getWrappedFilterQuery(dataSource, sqlQuery, dataFilter);
        }
    }

    @NotNull
    @Override
    public String getWrappedFilterQuery(
        @NotNull DBPDataSource dataSource,
        @NotNull String sqlQuery,
        @NotNull DBDDataFilter dataFilter
    ) throws DBException {
        // The query's own ORDER BY goes outside (SQL Server rejects it in a derived table); a sort of the result replaces it.
        // Sort values that are not result columns become hidden columns, which the outer select list leaves out.
        SQLSemanticProcessor.WrappedQuery wrapped = SQLSemanticProcessor.moveOrderByOutside(
            dataSource.getSQLDialect(), sqlQuery, NESTED_QUERY_AlIAS, dataFilter.hasOrdering());
        StringBuilder modifiedQuery = new StringBuilder(sqlQuery.length() + 100);
        modifiedQuery.append("SELECT ").append(wrapped.outerColumns() != null ? wrapped.outerColumns() : "*").append(" FROM (\n");
        modifiedQuery.append(wrapped.query());
        modifiedQuery.append("\n) ").append(NESTED_QUERY_AlIAS);
        if (dataFilter.hasConditions()) {
            modifiedQuery.append(" WHERE ");
            SQLUtils.appendConditionString(dataFilter, dataSource, NESTED_QUERY_AlIAS, modifiedQuery, true, true);
        }
        if (dataFilter.hasOrdering()) {
            modifiedQuery.append(" ORDER BY "); //$NON-NLS-1$
            SQLUtils.appendOrderString(dataFilter, dataSource, NESTED_QUERY_AlIAS, true, modifiedQuery);
        } else if (wrapped.outerOrder() != null) {
            modifiedQuery.append(" ORDER BY ").append(wrapped.outerOrder()); //$NON-NLS-1$
        }
        return modifiedQuery.toString();
    }

    /**
     * The filter and order of a statement with a statement prefix ({@code SQLDialect.getStatementPrefixLength}) go around
     * the dialect's subquery form of the whole statement ({@code SQLDialect.getPrefixedStatementSubquery}): nothing is
     * injected into the statement, whose own ORDER BY and LIMIT stay inside as the user wrote them.
     */
    @NotNull
    private String getPrefixedFilterQuery(
        @NotNull DBPDataSource dataSource,
        @NotNull String sqlQuery,
        @NotNull DBDDataFilter dataFilter
    ) throws DBException {
        String subquery = dataSource.getSQLDialect().getPrefixedStatementSubquery(sqlQuery);
        if (subquery == null) {
            throw new DBException("The statement prefix can't be kept in a filtered query");
        }
        StringBuilder modifiedQuery = new StringBuilder(subquery.length() + 100);
        modifiedQuery.append("SELECT * FROM ").append(subquery).append(' ').append(NESTED_QUERY_AlIAS);
        if (dataFilter.hasConditions()) {
            modifiedQuery.append(" WHERE ");
            SQLUtils.appendConditionString(dataFilter, dataSource, NESTED_QUERY_AlIAS, modifiedQuery, true, true);
        }
        if (dataFilter.hasOrdering()) {
            modifiedQuery.append(" ORDER BY "); //$NON-NLS-1$
            SQLUtils.appendOrderString(dataFilter, dataSource, NESTED_QUERY_AlIAS, true, modifiedQuery);
        }
        return modifiedQuery.toString();
    }

    @Override
    public void appendOrderString(
        @NotNull DBDDataFilter filter,
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        boolean subQuery,
        @NotNull StringBuilder query
    ) {
        // Construct ORDER BY
        boolean hasOrder = false;
        for (DBDAttributeConstraint co : filter.getOrderConstraints()) {
            if (hasOrder) query.append(',');
            String orderString = null;
            if (co.isPlainNameReference() || co.getAttribute() == null || co.getAttribute() instanceof DBDAttributeBindingMeta
                || co.getAttribute() instanceof DBDAttributeBindingType) {
                String orderColumn = subQuery ? co.getAttributeLabel() : co.getAttributeName();
                if (canOrderByName(dataSource, co, orderColumn) && !filter.hasNameDuplicates(orderColumn)) {
                    DBSAttributeBase attr = co.getAttribute();
                    if (attr instanceof DBDAttributeBinding attrBinding
                        && attrBinding.getEntityAttribute() instanceof DBSContextBoundAttribute entityAttribute
                    ) {
                        orderString = entityAttribute.formatMemberReference(
                            true, conditionTable, DBPAttributeReferencePurpose.DATA_SELECTION
                        );
                    } else {
                        // It is a simple column.
                        orderString = subQuery && isRenamedInResult(co)
                            ? dataSource.getSQLDialect().getQuotedObjectName(co.getAttributeLabel()) : co.getFullAttributeName();
                        if (conditionTable != null) {
                            orderString = conditionTable + '.' + orderString;
                        }
                    }
                }
            }
            if (orderString == null) {
                // Use position number
                int orderIndex = SQLUtils.getConstraintOrderIndex(filter, co);
                if (orderIndex == -1) {
                    log.debug("Can't generate column order: no name and no position found");
                    continue;
                }
                orderString = String.valueOf(orderIndex);
            }
            query.append(orderString);
            if (co.isOrderDescending()) {
                query.append(" DESC"); //$NON-NLS-1$
            }
            hasOrder = true;
        }
        if (!CommonUtils.isEmpty(filter.getOrder())) {
            if (hasOrder) query.append(',');
            query.append(filter.getOrder());
        }
    }

    protected static boolean canOrderByName(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDAttributeConstraint constraint,
        @NotNull String constraintName
    ) {
        if (constraint.getAttribute() == null) {
            return true;
        }
        if (!dataSource.getSQLDialect().supportsOrderByIndex()) {
            return true;
        }
        return PATTERN_COLUMN_NAME // we should assume columns of composite type like comp.x
            .matcher(constraintName)
            .matches();
    }

    @Nullable
    @Override
    public String getConstraintCondition(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDAttributeConstraint constraint,
        @NotNull String attributeName,
        boolean inlineCriteria
    ) {
        String criteria = constraint.getCriteria();
        if (!CommonUtils.isEmpty(criteria)) {
            final char firstChar = criteria.trim().charAt(0);
            if (!Character.isLetter(firstChar) && firstChar != '=' && firstChar != '>' && firstChar != '<' && firstChar != '!') {
                return '=' + criteria;
            } else {
                return criteria;
            }
        } else if (constraint.getOperator() != null) {
            DBCLogicalOperator operator = constraint.getOperator();
            StringBuilder conString = new StringBuilder();
            Object value = constraint.getValue();
            if (DBUtils.isNullValue(value)) {
                if (operator.getArgumentCount() == 0) {
                    return operator.getExpression();
                }
                if (dataSource.getSQLDialect().useEmptyStringForNulls()) {
                    conString.append("=''");
                } else {
                    conString.append("IS ");
                    if (constraint.isReverseOperator()) {
                        conString.append("NOT ");
                    }
                    conString.append("NULL");
                }
                return conString.toString();
            }
            if (constraint.isReverseOperator()) {
                conString.append("NOT ");
            }
            if (operator.getArgumentCount() > 0) {

                if (operator.equals(DBCLogicalOperator.EQUALS) && value instanceof Object[] array) {
                    // Special case for multiple values for IN
                    // Generate series of ORed conditions
                    for (int i = 0; i < array.length; i++) {
                        if (i > 0) {
                            conString.append(" OR ").append(attributeName).append(' ');
                        }
                        conString.append(operator.getExpression());
                        String strValue = getStringValue(dataSource, constraint, inlineCriteria, array[i]);
                        conString.append(' ').append(strValue);
                    }
                } else {
                    conString.append(operator.getExpression());
                    for (int i = 0; i < operator.getArgumentCount(); i++) {
                        if (i > 0) {
                            conString.append(" AND");
                        }
                        String strValue = getStringValue(dataSource, constraint, inlineCriteria, value);
                        conString.append(' ').append(strValue);
                    }
                }
            } else if (operator.getArgumentCount() < 0) {
                // Multiple arguments
                int valueCount = Array.getLength(value);
                boolean hasNull = false, hasNotNull = false;
                for (int i = 0; i < valueCount; i++) {
                    final boolean isNull = DBUtils.isNullValue(Array.get(value, i));
                    if (isNull && !hasNull) {
                        hasNull = true;
                    }
                    if (!isNull && !hasNotNull) {
                        hasNotNull = true;
                    }
                }
                if (!hasNotNull) {
                    return "IS NULL";
                }
                if (hasNull) {
                    conString.append("IS NULL OR ").append(attributeName).append(' ');
                }

                Pair<String, String> brackets = dataSource.getSQLDialect().getInClauseParentheses();
                conString.append(operator.getExpression());
                conString.append(' ').append(brackets.getFirst());
                if (!value.getClass().isArray()) {
                    value = new Object[] {value};
                }
                boolean hasValue = false;
                for (int i = 0; i < valueCount; i++) {
                    Object itemValue = Array.get(value, i);
                    if (DBUtils.isNullValue(itemValue)) {
                        continue;
                    }
                    if (hasValue) {
                        conString.append(",");
                    }
                    hasValue = true;
                    if (inlineCriteria) {
                        conString.append(SQLUtils.convertValueToSQL(dataSource, constraint.getAttribute(), itemValue));
                    } else {
                        conString.append(dataSource.getSQLDialect().getTypeCastClause(constraint.getAttribute(), "?", true));
                    }
                }
                conString.append(brackets.getSecond());
            }
            return conString.toString();
        } else {
            return null;
        }
    }

    public static String getStringValue(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDAttributeConstraint constraint,
        boolean inlineCriteria,
        Object value
    ) {
        String strValue;
        if (constraint.getAttribute() == null) {
            // We have only attribute name
            if (value instanceof CharSequence) {
                strValue = dataSource.getSQLDialect().getQuotedString(value.toString());
            } else {
                strValue = CommonUtils.toString(value);
            }
        } else if (inlineCriteria) {
            DBDValueHandler valueHandler = DBUtils.findValueHandler(dataSource, constraint.getAttribute());
            strValue = SQLUtils.convertValueToSQL(dataSource, constraint.getAttribute(), valueHandler, value, DBDDisplayFormat.NATIVE, true);
        } else {
            strValue = dataSource.getSQLDialect().getTypeCastClause(constraint.getAttribute(), "?", true);
        }
        if (constraint.isRowKey() && constraint.getAttribute() != null) {
            strValue = dataSource.getSQLDialect().getRowKeyOperand(constraint.getAttribute(), strValue, value);
        }
        return strValue;
    }

    @NotNull
    public String getConstraintAttributeName(
        @NotNull DBPDataSource dataSource,
        @Nullable String conditionTable,
        @NotNull DBDAttributeConstraint constraint,
        boolean subQuery,
        boolean includeContainerName
    ) {
        // Attribute name could be an expression. So check if this is a real attribute
        // and generate full/quoted name for it.
        DBSAttributeBase cAttr = constraint.getAttribute();
        if (subQuery && isRenamedInResult(constraint)) {
            return dataSource.getSQLDialect().getQuotedObjectName(constraint.getAttributeLabel());
        }
        if (cAttr instanceof DBDAttributeBinding binding) {
            if (binding.getEntityAttribute() != null &&
                binding.getMetaAttribute() != null &&
                binding.getEntityAttribute().getName().equals(binding.getMetaAttribute().getName()) ||
                binding instanceof DBDAttributeBindingType) {
                if (binding.getEntityAttribute() instanceof DBSContextBoundAttribute entityAttribute) {
                    return entityAttribute.formatMemberReference(includeContainerName, conditionTable, DBPAttributeReferencePurpose.DATA_SELECTION);
                } else {
                    return DBUtils.getObjectFullName(
                        dataSource,
                        binding,
                        DBPEvaluationContext.DML,
                        DBPAttributeReferencePurpose.DATA_SELECTION
                    );
                }
            } else {
                if (binding.getMetaAttribute() == null || binding.getEntityAttribute() != null) {
                    // Seems to a reference on a table column.
                    // It is better to use real table column in expressions because aliases may not work
                    return dataSource.getSQLDialect().getQuotedObjectName(
                        subQuery ? constraint.getAttributeLabel() : constraint.getAttributeName()
                    );
                } else {
                    // Most likely it is an expression so we don't want to quote it
                    String metaName = binding.getMetaAttribute().getName();
                    String attrName;
                    if (CommonUtils.isNotEmpty(metaName)) {
                        attrName = binding.getMetaAttribute().getName();
                    } else {
                        // Second option for some databases (like Firebird)
                        attrName = binding.getMetaAttribute().getLabel();
                    }
                    // We must quote it because aliases/column names may contain spaces
                    return dataSource.getSQLDialect().getQuotedObjectName(attrName);
                }
            }
        } else if (cAttr != null) {
            return DBUtils.getObjectFullName(dataSource, cAttr, DBPEvaluationContext.DML, DBPAttributeReferencePurpose.DATA_SELECTION);
        } else {
            return DBUtils.getQuotedIdentifier(dataSource, constraint.getAttributeName());
        }
    }

    /**
     * Whether the query gives the column another name and the driver reports the table column's own name for it (MySQL,
     * MariaDB). Around the query only the name given there exists.
     */
    private static boolean isRenamedInResult(@NotNull DBDAttributeConstraint constraint) {
        return constraint.getAttribute() instanceof DBDAttributeBindingMeta binding
            && !CommonUtils.isEmpty(binding.getLabel()) && !binding.getLabel().equals(binding.getName());
    }

    protected StandardSQLDialectQueryGenerator() {

    }

}
