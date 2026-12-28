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
package com.seizia.chromite.model.virtual;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDAttributeBindingCustom;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.impl.data.DBDValueError;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.utils.ContentUtils;
import org.jkiss.dbeaver.DBException;

import java.util.Map;
import java.util.Set;

/**
 * Local table
 *
 * 설계(Chromite): 식의 변수는 행의 열이다. 값이 NULL인 열도 있는 변수다({@link #has}): 없는 이름과 구별되어야 {@code a == null}이 계산되고,
 * NULL로 계산한 결과와 잘못 쓴 이름이 다른 결과가 된다. 값을 계산할 수 없는 열을 읽는 식은 {@link ColumnErrorException}으로 멈추어 그 열의
 * 오류를 그대로 결과로 가진다. 글인 LOB은 그 글을 준다: 객체를 주면 긴 글이 {@code [CLOB]}이라는 글로 계산된다. 계산 중인 가상 열들의 이름을
 * 갖고 있어, 서로를 가리키는 식은 스택이 넘치기 전에 멈춘다.
 *
 * 변경 이력:
 * - 2026-12-28 Chromite: 위 설계로 바꿈. NULL인 열이 없는 변수였고, 오류인 열의 글이 다음 식의 값이 되었다
 *   (작업 1026, docs/chromite/swing-saved-filters-virtual-columns.md "식의 결과")
 */
public class DBVDataContext extends DBVAbstractContext {

    public static final String VAR_TABLE = "table";
    public static final String VAR_ROW = "row";

    private final Map<String, Class<?>> nsList;
    private final DBSObject dataContainer;
    private final DBDAttributeBinding[] attributes;
    private final Object[] row;
    private final Set<String> calculated;

    public DBVDataContext(
        @NotNull DBSObject dataContainer,
        @NotNull DBDAttributeBinding[] allAttributes,
        @NotNull Object[] row,
        @Nullable String excludeName
    ) {
        this(dataContainer, allAttributes, row, excludeName == null ? Set.of() : Set.of(excludeName));
    }

    private DBVDataContext(
        @NotNull DBSObject dataContainer,
        @NotNull DBDAttributeBinding[] allAttributes,
        @NotNull Object[] row,
        @NotNull Set<String> calculated
    ) {
        this.nsList = DBVUtils.getExpressionNamespaces();
        this.dataContainer = dataContainer;
        this.attributes = allAttributes;
        this.row = row;
        this.calculated = calculated;
    }

    /**
     * The context of a virtual column that another one may read.
     *
     * @param calculated names of the virtual columns that are being calculated: the expression's own and those that read it, in order
     */
    @NotNull
    static DBVDataContext forVirtualColumn(
        @NotNull DBSObject dataContainer,
        @NotNull DBDAttributeBinding[] allAttributes,
        @NotNull Object[] row,
        @NotNull Set<String> calculated
    ) {
        return new DBVDataContext(dataContainer, allAttributes, row, calculated);
    }

    @Override
    public boolean has(String s) {
        return nsList.containsKey(s) || s.equals(VAR_ROW) || s.equals(VAR_TABLE) || findAttribute(s) != null;
    }

    @Override
    public Object get(String s) {
        Object ns = nsList.get(s);
        if (ns != null) {
            return ns;
        }
        if (s.equals(VAR_ROW)) {
            return new RowInfo();
        } else if (s.equals(VAR_TABLE)) {
            return new TableInfo();
        }
        return getColumnValue(s);
    }

    @Nullable
    private DBDAttributeBinding findAttribute(@NotNull String name) {
        for (DBDAttributeBinding attr : attributes) {
            if (name.equals(attr.getLabel())) {
                return attr;
            }
        }
        return null;
    }

    @Nullable
    private Object getColumnValue(@NotNull String name) {
        DBDAttributeBinding attr = findAttribute(name);
        if (attr == null) {
            return null;
        }
        if (calculated.contains(name)) {
            throw new ColumnErrorException(new DBDValueError(
                new DBException("The expression refers to itself: " + String.join(" > ", calculated) + " > " + name)));
        }
        Object value = attr instanceof DBDAttributeBindingCustom custom
            ? DBVUtils.executeExpression(custom.getEntityAttribute(), attributes, row, calculated)
            : DBUtils.getAttributeValue(attr, attributes, row);
        if (value instanceof DBDValueError error) {
            throw new ColumnErrorException(error);
        }
        if (DBUtils.isNullValue(value)) {
            return null;
        }
        if (value instanceof DBDContent content && ContentUtils.isTextContent(content)) {
            try {
                return ContentUtils.getContentStringValue(new VoidProgressMonitor(), content);
            } catch (DBException e) {
                throw new ColumnErrorException(new DBDValueError(e));
            }
        }
        return value;
    }

    /**
     * Ends an expression that reads a column whose value is an error.
     */
    static final class ColumnErrorException extends RuntimeException {
        private final transient DBDValueError error;

        ColumnErrorException(@NotNull DBDValueError error) {
            super(error.getErrorTitle(), null, false, false);
            this.error = error;
        }

        @NotNull
        DBDValueError getError() {
            return error;
        }
    }

    public class TableInfo extends DBVAbstractContext {
        @Override
        public Object get(String s) {
            return switch (s) {
                case "name" -> dataContainer.getName();
                case "schema", "container" -> dataContainer.getParentObject();
                default -> null;
            };
        }
    }

    public class RowInfo extends DBVAbstractContext {
        @Override
        public Object get(String s) {
            return getColumnValue(s);
        }
    }
}
