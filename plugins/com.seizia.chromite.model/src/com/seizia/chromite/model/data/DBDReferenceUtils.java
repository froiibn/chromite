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
package com.seizia.chromite.model.data;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCLogicalOperator;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.*;
import com.seizia.chromite.model.virtual.DBVUtils;
import org.jkiss.utils.ArrayUtils;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Utilities for resolving result set association navigation
 *
 * 설계: the pairs of columns are the foreign key's own ({@link DBUtils#getReferencedAttributes}), not the columns of both keys by
 * position: a foreign key may name the columns of the key in another order, or only some of them.
 *
 * 변경 이력:
 * - 2026-12-29 Chromite: the pairs are the foreign key's. By position they led to other rows (task 1172,
 *   docs/chromite/generic-keys.md "외래 키의 참조 열")
 * - 2026-12-29 Chromite: a row with NULL in the key refers to nothing. The filter asked for NULL and found rows without a
 *   relation, and also among several rows (task 1178, docs/chromite/swing-grid-navigation.md "NULL이 있는 키")
 */
public final class DBDReferenceUtils {

    private static final Log log = Log.getLog(DBDReferenceUtils.class);

    private DBDReferenceUtils() {
    }

    /**
     * @return null if every given row has NULL in the foreign key: they refer to nothing
     */
    @Nullable
    public static DBDReferenceNavigation resolveAssociationNavigation(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDResultSetModel sourceModel,
        @NotNull DBSEntityAssociation association,
        @NotNull List<? extends DBDValueRow> rows
    ) throws DBException {
        if (rows.isEmpty()) {
            throw new DBException("Can't navigate association without selected rows");
        }
        DBSEntityConstraint refConstraint = association.getReferencedConstraint();
        if (refConstraint == null) {
            throw new DBException("Broken association (referenced constraint missing)");
        }
        if (!(association instanceof DBSEntityReferrer)) {
            throw new DBException("Association [" + association + "] is not a referrer");
        }
        if (!(refConstraint instanceof DBSEntityReferrer)) {
            throw new DBException("Referenced constraint [" + refConstraint + "] is not a referrer");
        }
        DBSEntity targetEntity = refConstraint.getParentObject();
        targetEntity = DBVUtils.getRealEntity(monitor, targetEntity);
        if (!(targetEntity instanceof DBSDataContainer)) {
            throw new DBException(
                "Entity [" + DBUtils.getObjectFullName(targetEntity, DBPEvaluationContext.UI) + "] is not a data container");
        }

        // make constraints
        List<DBDAttributeConstraint> constraints = new ArrayList<>();

        // Set conditions
        List<? extends DBSEntityAttributeRef> ownAttrs = CommonUtils.safeList(((DBSEntityReferrer) association).getAttributeReferences(
            monitor));
        List<DBSEntityAttribute> refAttrs = DBUtils.getReferencedAttributes(monitor, association);
        if (ownAttrs.size() != refAttrs.size()) {
            throw new DBException(
                "Entity [" + DBUtils.getObjectFullName(targetEntity, DBPEvaluationContext.UI) + "] association [" + association.getName() +
                    "] columns differs from referenced constraint [" + refConstraint.getName() + "] (" + ownAttrs.size() + "<>"
                    + refAttrs.size() + ")");
        }
        List<DBDValueRow> keyRows = getRowsWithKey(sourceModel, rows, ownAttrs.stream().map(DBSEntityAttributeRef::getAttribute).toList());
        if (keyRows.isEmpty()) {
            return null;
        }
        boolean useDisjunctiveNormalForm = ownAttrs.size() > 1 && keyRows.size() > 1;
        // Add association constraints
        for (int i = 0; i < ownAttrs.size(); i++) {
            DBSEntityAttributeRef ownAttr = ownAttrs.get(i);
            DBDAttributeBinding ownBinding = DBUtils.findBinding(sourceModel.getAttributes(), ownAttr.getAttribute());
            if (ownBinding == null) {
                throw new DBException("Attribute " + ownAttr.getAttribute() + " is missing in result set");
            }

            DBSEntityAttribute attribute = refAttrs.get(i);
            if (attribute != null) {
                DBDAttributeConstraint constraint = new DBDAttributeConstraint(attribute, DBDAttributeConstraint.NULL_VISUAL_POSITION);
                constraint.setVisible(true);
                constraints.add(constraint);
                createFilterConstraint(sourceModel, keyRows, ownBinding, constraint, useDisjunctiveNormalForm);
            }

        }
        DBDDataFilter filter = new DBDDataFilter(constraints);
        filter.setUseDisjunctiveNormalForm(useDisjunctiveNormalForm);
        return new DBDReferenceNavigation(targetEntity, filter);
    }

    /**
     * @return null if every given row has NULL in the referenced columns: nothing refers to them
     */
    @Nullable
    public static DBDReferenceNavigation resolveReferenceNavigation(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBDResultSetModel sourceModel,
        @NotNull DBSEntityAssociation association,
        @NotNull List<? extends DBDValueRow> rows
    ) throws DBException {
        DBSEntity targetEntity = association.getParentObject();
        //DBSDataContainer dataContainer = DBUtils.getAdapter(DBSDataContainer.class, targetEntity);
        targetEntity = DBVUtils.getRealEntity(monitor, targetEntity);
        if (!(targetEntity instanceof DBSDataContainer)) {
            throw new DBException("Referencing entity [" + DBUtils.getObjectFullName(targetEntity, DBPEvaluationContext.UI) + "] is not a data container");
        }

        // make constraints
        List<DBDAttributeConstraint> constraints = new ArrayList<>();

        // Set conditions
        DBSEntityConstraint refConstraint = association.getReferencedConstraint();
        if (refConstraint == null) {
            throw new DBException("Can't obtain association '" + DBUtils.getQuotedIdentifier(association) + "' target constraint (table " +
                (association.getAssociatedEntity() == null ? "???" : DBUtils.getQuotedIdentifier(association.getAssociatedEntity())) + ")");
        }
        List<? extends DBSEntityAttributeRef> ownAttrs = CommonUtils.safeList(((DBSEntityReferrer) association).getAttributeReferences(monitor));
        List<DBSEntityAttribute> refAttrs = DBUtils.getReferencedAttributes(monitor, association);
        if (ownAttrs.size() != refAttrs.size()) {
            throw new DBException(
                "Entity [" + DBUtils.getObjectFullName(targetEntity, DBPEvaluationContext.UI) + "] association [" + association.getName() +
                    "] columns differ from referenced constraint [" + refConstraint.getName() + "] (" + ownAttrs.size() + "<>" + refAttrs.size() + ")");
        }
        if (ownAttrs.isEmpty()) {
            throw new DBException("Association '" + DBUtils.getQuotedIdentifier(association) + "' has empty column list");
        }
        List<DBDValueRow> keyRows = getRowsWithKey(sourceModel, rows, refAttrs);
        if (keyRows.isEmpty()) {
            return null;
        }
        boolean useDisjunctiveNormalForm = ownAttrs.size() > 1 && keyRows.size() > 1;
        // Add association constraints
        for (int i = 0; i < refAttrs.size(); i++) {
            DBSEntityAttribute refAttr = refAttrs.get(i);

            DBDAttributeBinding attrBinding = DBUtils.findBinding(sourceModel.getAttributes(), refAttr);
            if (attrBinding == null) {
                log.error("Can't find attribute binding for ref attribute '" + refAttr.getName() + "'");
            } else {
                // Constrain use corresponding own attr
                DBSEntityAttributeRef ownAttr = ownAttrs.get(i);
                DBDAttributeConstraint constraint = new DBDAttributeConstraint(ownAttr.getAttribute(), DBDAttributeConstraint.NULL_VISUAL_POSITION);
                constraint.setVisible(true);
                constraints.add(constraint);

                createFilterConstraint(sourceModel, keyRows, attrBinding, constraint, useDisjunctiveNormalForm);

            }
        }
        DBDDataFilter filter = new DBDDataFilter(constraints);
        filter.setUseDisjunctiveNormalForm(useDisjunctiveNormalForm);
        return new DBDReferenceNavigation(targetEntity, filter);
    }

    /**
     * The rows with a value in every column of the key. A foreign key relates no other rows: with NULL in one of several
     * columns it isn't checked at all (MATCH SIMPLE), and MATCH FULL allows NULL only in all of them.
     */
    @NotNull
    private static List<DBDValueRow> getRowsWithKey(
        @NotNull DBDResultSetModel sourceModel,
        @NotNull List<? extends DBDValueRow> rows,
        @NotNull List<DBSEntityAttribute> keyAttributes
    ) throws DBException {
        List<DBDValueRow> keyRows = new ArrayList<>();
        for (DBDValueRow row : rows) {
            boolean hasKey = true;
            for (DBSEntityAttribute attribute : keyAttributes) {
                DBDAttributeBinding binding = DBUtils.findBinding(sourceModel.getAttributes(), attribute);
                if (binding != null && DBUtils.isNullValue(sourceModel.getCellValue(binding, row))) {
                    hasKey = false;
                    break;
                }
            }
            if (hasKey) {
                keyRows.add(row);
            }
        }
        return keyRows;
    }

    private static void createFilterConstraint(
        @NotNull DBDResultSetModel sourceModel,
        @NotNull List<? extends DBDValueRow> rows,
        @NotNull DBDAttributeBinding attrBinding,
        @NotNull DBDAttributeConstraint constraint,
        boolean useDisjunctiveNormalForm
    ) throws DBException {
        if (rows.size() == 1) {
            Object keyValue = sourceModel.getCellValue(attrBinding, rows.getFirst());
            constraint.setOperator(DBCLogicalOperator.EQUALS);
            constraint.setValue(keyValue);
        } else {
            Object[] keyValues = new Object[rows.size()];
            for (int k = 0; k < rows.size(); k++) {
                keyValues[k] = sourceModel.getCellValue(attrBinding, rows.get(k));
            }
            DBCLogicalOperator[] supportedOperators = attrBinding.getValueHandler().getSupportedOperators(attrBinding);
            if (useDisjunctiveNormalForm || ArrayUtils.contains(supportedOperators, DBCLogicalOperator.IN)) {
                constraint.setOperator(DBCLogicalOperator.IN);
            } else {
                constraint.setOperator(DBCLogicalOperator.EQUALS);
            }
            constraint.setValue(keyValues);
        }
    }
}
