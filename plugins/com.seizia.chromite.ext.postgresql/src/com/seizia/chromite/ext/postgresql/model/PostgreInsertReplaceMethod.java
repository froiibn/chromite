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
package com.seizia.chromite.ext.postgresql.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDInsertReplaceMethod;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityConstraintType;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import com.seizia.chromite.model.struct.rdb.DBSTableConstraint;
import com.seizia.chromite.model.struct.rdb.DBSTableIndex;
import com.seizia.chromite.model.struct.rdb.DBSTableIndexColumn;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * PostgreSQL {@code INSERT … ON CONFLICT (key) DO UPDATE SET …}: the insert replace method of data transfer and of Generate
 * SQL from result rows.
 *
 * 설계: 갱신 절은 열마다 {@code 열=EXCLUDED.열}로 쓴다. 행 형태 {@code (a, b) = (EXCLUDED.a, EXCLUDED.b)}는 열이 하나일 때
 * PostgreSQL 10부터 거절된다("source for a multiple-column UPDATE item must be a sub-SELECT or ROW() expression"). 열마다 쓰는 형태는
 * 열 수와 상관없이 9.5부터 모든 판에서 통한다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: 갱신 절을 열마다 쓰는 형태로 바꿈. 열이 하나인 결과·전송에서 문장이 실행되지 않았다
 *   (결함 469, docs/chromite/swing-result-generate-sql.md "한 열의 ON CONFLICT DO UPDATE")
 */
public class PostgreInsertReplaceMethod implements DBDInsertReplaceMethod {
    private static final Log log = Log.getLog(PostgreInsertReplaceMethod.class);

    @Nullable
    @Override
    public String getOpeningClause(@NotNull DBRProgressMonitor monitor, @NotNull DBSTable table) {
        return "INSERT INTO";
    }

    @Nullable
    @Override
    public String getTrailingClause(@NotNull DBRProgressMonitor monitor, @NotNull DBSTable table, @NotNull DBSAttributeBase[] attributes) {
        StringBuilder query = new StringBuilder();
        try {
            String onConflictExpression = "ON CONFLICT (%s) DO UPDATE SET %s";
            StringBuilder constraintAttrNames = new StringBuilder();
            Collection<? extends DBSTableConstraint> constraints = table.getConstraints(monitor);
            if (!CommonUtils.isEmpty(constraints)) {
                // First we are looking for a primary key
                Optional<? extends DBSTableConstraint> tableConstraint = constraints.stream()
                    .filter(key -> key.getConstraintType() == DBSEntityConstraintType.PRIMARY_KEY)
                    .findFirst();
                if (tableConstraint.isPresent()) {
                    DBSTableConstraint dbsTableConstraint = tableConstraint.get();
                    List<? extends DBSEntityAttributeRef> attributeReferences = dbsTableConstraint.getAttributeReferences(monitor);
                    if (!CommonUtils.isEmpty(attributeReferences)) {
                        getConstraintAttributesNames(constraintAttrNames, attributeReferences);
                    }
                }
            }
            if (constraintAttrNames.isEmpty()) {
                // Let's search for a unique index
                Collection<? extends DBSTableIndex> indexes = table.getIndexes(monitor);
                if (!CommonUtils.isEmpty(indexes)) {
                    Optional<? extends DBSTableIndex> optional = indexes.stream().filter(DBSTableIndex::isUnique).findFirst();
                    if (optional.isPresent()) {
                        DBSTableIndex tableIndex = optional.get();
                        List<? extends DBSTableIndexColumn> references = tableIndex.getAttributeReferences(monitor);
                        if (!CommonUtils.isEmpty(references)) {
                            getConstraintAttributesNames(constraintAttrNames, references);
                        }
                    }
                }
            }
            if (!constraintAttrNames.isEmpty()) {
                StringBuilder updateExpression = new StringBuilder();
                addUpdateAssignments(table, attributes, updateExpression);
                query.append(" ").append(String.format(onConflictExpression, constraintAttrNames, updateExpression));
            } else {
                log.debug("Can't find table constraints for the correct update on conflict operation.");
                return null;
            }
        } catch (DBException e) {
            log.debug("Can't read table constraints list", e);
        }
        return query.toString();
    }

    private void getConstraintAttributesNames(
        @NotNull StringBuilder constraintAttrNames,
        @NotNull List<? extends DBSEntityAttributeRef> attributeReferences
    ) {
        boolean hasKey = false;
        for (DBSEntityAttributeRef column : attributeReferences) {
            DBSEntityAttribute attribute = column.getAttribute();
            if (attribute == null) {
                continue;
            }
            if (hasKey) {
                constraintAttrNames.append(",");
            }
            constraintAttrNames.append(DBUtils.getQuotedIdentifier(attribute));
            hasKey = true;
        }
    }

    /**
     * One {@code column=EXCLUDED.column} per column: the row form {@code (a) = (EXCLUDED.a)} is refused for one column.
     */
    private void addUpdateAssignments(
        @NotNull DBSTable table,
        @NotNull DBSAttributeBase[] attributes,
        @NotNull StringBuilder updateExpression
    ) {
        boolean hasKey = false;
        for (DBSAttributeBase attribute : attributes) {
            if (DBUtils.isPseudoAttribute(attribute)) {
                continue;
            }
            if (hasKey) updateExpression.append(", "); //$NON-NLS-1$
            hasKey = true;
            String name = getAttributeName(table, attribute);
            updateExpression.append(name).append("=EXCLUDED.").append(name); //$NON-NLS-1$
        }
    }

    private String getAttributeName(@NotNull DBSTable table, @NotNull DBSAttributeBase attribute) {
        // Do not quote pseudo attribute name
        return DBUtils.isPseudoAttribute(attribute) ? attribute.getName() : DBUtils.getObjectFullName(table.getDataSource(), attribute, DBPEvaluationContext.DML);
    }
}
