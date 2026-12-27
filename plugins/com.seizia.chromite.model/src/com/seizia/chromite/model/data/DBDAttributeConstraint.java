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
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import org.jkiss.utils.CommonUtils;

import java.util.Arrays;

/**
 * Attribute constraint
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 별칭을 모르는 열의 {@link #getAttributeLabel()}이 null이 아니라 이름임 (작업 967,
 *   docs/chromite/swing-grid-column-filters.md "별칭이 있는 열")
 */
public class DBDAttributeConstraint extends DBDAttributeConstraintBase {

//    public static final String FEATURE_HIDDEN = "hidden";

    @Nullable
    private DBSAttributeBase attribute;
    private String attributeLabel;
    private String attributeName;
    private int originalVisualPosition;
    private boolean plainNameReference; // Disables ordering by column index
    private boolean rowKey;

    public DBDAttributeConstraint(@NotNull DBDAttributeBinding attribute) {
        setAttribute(attribute);
        setVisualPosition(attribute.getOrdinalPosition());
    }

    public DBDAttributeConstraint(@NotNull DBDAttributeBinding attribute, int visualPosition, int originalVisualPosition) {
        setAttribute(attribute);
        setVisualPosition(visualPosition);
        this.originalVisualPosition = originalVisualPosition; // Can be very important for nested attributes without through ordering
    }

    public DBDAttributeConstraint(@NotNull DBSAttributeBase attribute, int visualPosition) {
        setAttribute(attribute);
        setVisualPosition(visualPosition);
    }

    public DBDAttributeConstraint(@NotNull String attributeName, int originalVisualPosition) {
        this(attributeName, attributeName, originalVisualPosition);
    }

    public DBDAttributeConstraint(
        @NotNull String attributeName,
        @NotNull String attributeLabel,
        int originalVisualPosition
    ) {
        this.attribute = null;
        this.attributeName = attributeName;
        this.attributeLabel = attributeLabel;
        this.originalVisualPosition = originalVisualPosition;
    }

    public DBDAttributeConstraint(@NotNull DBDAttributeConstraint source) {
        super(source);
        this.attribute = source.attribute;
        this.attributeName = source.attributeName;
        this.attributeLabel = source.attributeLabel;
        this.originalVisualPosition = source.originalVisualPosition;
        this.plainNameReference = source.plainNameReference;
        this.rowKey = source.rowKey;
    }

    public static boolean isVisibleByDefault(@NotNull DBDAttributeBinding binding) {
        return !binding.isPseudoAttribute();
    }

    @Nullable
    public DBSAttributeBase getAttribute() {
        return attribute;
    }

    void setAttribute(@NotNull DBSAttributeBase binding) {
        this.attribute = binding;
        this.attributeName = this.attribute.getName();
        this.attributeLabel = this.attributeName;
        if (this.attribute instanceof DBDAttributeBindingMeta) {
            DBSEntityAttribute entityAttribute = ((DBDAttributeBindingMeta) this.attribute).getEntityAttribute();
            if (entityAttribute != null) {
                this.attributeName = entityAttribute.getName();
            } else {
                this.attributeName = this.attribute.getName();
            }
            this.attributeLabel = ((DBDAttributeBindingMeta) this.attribute).getLabel();
            if (CommonUtils.isEmpty(this.attributeLabel)) {
                this.attributeLabel = this.attributeName;
            }
        }
        this.originalVisualPosition = attribute.getOrdinalPosition();
    }

    @NotNull
    public String getAttributeName() {
        return attributeName;
    }

    @NotNull
    public String getAttributeLabel() {
        return attributeLabel;
    }

    @NotNull
    public String getFullAttributeName() {
        return attribute == null ? attributeName : DBUtils.getObjectFullName(attribute, DBPEvaluationContext.DML);
    }

    public int getOriginalVisualPosition() {
        return originalVisualPosition;
    }

    // Disables ordering by column index
    public boolean isPlainNameReference() {
        return plainNameReference;
    }

    public void setPlainNameReference(boolean plainNameReference) {
        this.plainNameReference = plainNameReference;
    }

    /**
     * Whether the value is one of the key of a row to find again, not a filter of the user
     * ({@link com.seizia.chromite.model.sql.SQLDialect#getRowKeyOperand}).
     */
    public boolean isRowKey() {
        return rowKey;
    }

    public void setRowKey(boolean rowKey) {
        this.rowKey = rowKey;
    }

    @Override
    public boolean hasFilter() {
        return super.hasFilter() || // compare visual position only if it explicitly set
            (getVisualPosition() != NULL_VISUAL_POSITION && originalVisualPosition != getVisualPosition());
    }

    public void reset() {
        super.reset();
        setVisualPosition(originalVisualPosition);
    }

    public boolean equalFilters(@NotNull DBDAttributeConstraintBase obj, boolean compareOrders) {
        return
            obj instanceof DBDAttributeConstraint &&
                CommonUtils.equalObjects(this.attribute, ((DBDAttributeConstraint) obj).attribute) &&
                super.equalFilters(obj, compareOrders);
    }

    @Override
    public int hashCode() {
        return this.attributeName.hashCode() + getVisualPosition();
    }

    @Override
    public boolean equals(Object obj) {
        return
            obj instanceof DBDAttributeConstraint source &&
            CommonUtils.equalObjects(this.attribute, source.attribute) &&
            super.equals(obj);
    }

    @Override
    public String toString() {
        String clause = getOperator() == null ?
            (getCriteria() == null ? "" : getCriteria()) :
            (isReverseOperator() ? "NOT " : "") + getOperator().getExpression() + " " + getValue();
        return attributeName + " " + clause;
    }

    public boolean matches(@NotNull DBSAttributeBase attr, boolean matchByName) {
        return attribute == attr ||
            (attribute instanceof DBDAttributeBinding && ((DBDAttributeBinding) attribute).matches(attr, matchByName));
    }

    public boolean equalVisibility(@NotNull DBDAttributeConstraint constraint) {
        return isVisible() == constraint.isVisible() && getVisualPosition() == constraint.getVisualPosition() &&
            Arrays.equals(getOptions(), constraint.getOptions());
    }

}
