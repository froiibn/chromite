/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026-2027 Chromite contributors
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
package com.seizia.chromite.tools.transfer.transformers;

import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlExpression;
import org.apache.commons.jexl3.JexlScript;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.DBDContent;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.DBDValueError;
import com.seizia.chromite.model.impl.data.RefusedValue;
import com.seizia.chromite.model.virtual.DBVUtils;
import com.seizia.chromite.tools.transfer.IDataTransferAttributeTransformer;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.utils.ContentUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Expression attribute transformer
 * <p>
 * 설계: 틀린 설정(빈 식, 읽지 못하는 식)은 {@link DBCException}, 행의 값 때문에 난 오류는 {@link RuntimeException}으로 낸다. 데이터 옮기기가 앞의
 * 것에는 멈추고 뒤의 것에는 행을 건너뛸지 묻는다. 거절한 값({@link RefusedValue})은 글로 읽혀 저장되지 않게 식에 주지 않는다. 이름은 매핑 화면이 보이는
 * 열 이름이고, 없는 이름과 둘 이상인 이름은 첫 행에서 틀린 설정으로 거절한다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 위의 구분과 거절한 값의 오류 (작업 1264, docs/chromite/swing-data-transfer.md "행을 읽을 때 거절하는 값")
 * - 2027-01-02 Chromite: 복사하지 않는 열도 읽고({@link #isRowRead}), 화면의 이름으로 찾고, 이름을 미리 확인하고, 글인 LOB은 그 글을 줌 (작업 1456,
 *   같은 문서 "식이 읽는 원본 행")
 */
public class DataTransferTransformerExpression implements IDataTransferAttributeTransformer {

    private JexlExpression jexlExpression;

    @Override
    public boolean isRowRead() {
        return true;
    }

    @Override
    public Object transformAttribute(@NotNull DBCSession session, @NotNull DBDAttributeBinding[] dataAttributes, @NotNull Object[] dataRow, @NotNull DBDAttributeBinding attribute, Object attrValue, @NotNull Map<String, Object> options) throws DBException {
        if (jexlExpression == null) {
            checkNames(getJexlExpression(options), dataAttributes);
        }

        JexlContext context = new VariablesContext(session, dataAttributes, dataRow);

        return jexlExpression.evaluate(context);
    }

    public JexlExpression getJexlExpression(Map<String, Object> options) throws DBCException {
        if (jexlExpression == null) {
            String expr = JSONUtils.getString(options, "expression");
            if (expr == null) {
                throw new DBCException("Expression property not specified");
            }
            try {
                jexlExpression = DBVUtils.parseExpression(expr);
            } catch (JexlException e) {
                throw new DBCException("Can't parse the expression " + expr, e);
            }
        }

        return jexlExpression;
    }

    /**
     * JEXL itself takes an unknown name for no value in some places, as in {@code nme ?: 0} and {@code empty(nme)}.
     */
    private static void checkNames(@NotNull JexlExpression expression, @NotNull DBDAttributeBinding[] attributes) throws DBCException {
        if (!(expression instanceof JexlScript script)) {
            return;
        }
        for (List<String> variable : script.getVariables()) {
            // a.b is the column a.b or a property of the column a
            List<DBDAttributeBinding> columns = List.of();
            for (int length = variable.size(); length > 0 && columns.isEmpty(); length--) {
                columns = findAttributes(attributes, String.join(".", variable.subList(0, length)));
            }
            if (columns.size() != 1) {
                throw new DBCException(NLS.bind(
                    columns.isEmpty()
                        ? DTMessages.data_transfer_expression_unknown_column : DTMessages.data_transfer_expression_ambiguous_column,
                    String.join(".", variable),
                    Arrays.stream(attributes).map(DBDAttributeBinding::getLabel).collect(Collectors.joining(", "))));
            }
        }
    }

    /**
     * The columns with the name that the mapping shows, as the expressions of virtual columns have them. The name of the table
     * column behind an alias only if nothing else has it.
     */
    @NotNull
    private static List<DBDAttributeBinding> findAttributes(@NotNull DBDAttributeBinding[] attributes, @NotNull String name) {
        List<DBDAttributeBinding> found = Arrays.stream(attributes).filter(attribute -> name.equals(attribute.getLabel())).toList();
        return found.isEmpty() ? Arrays.stream(attributes).filter(attribute -> name.equals(attribute.getName())).toList() : found;
    }

    private static class VariablesContext implements JexlContext {

        private final DBCSession session;
        private final DBDAttributeBinding[] dataAttributes;
        private final Object[] dataRow;

        public VariablesContext(DBCSession session, DBDAttributeBinding[] dataAttributes, Object[] dataRow) {
            this.session = session;
            this.dataAttributes = dataAttributes;
            this.dataRow = dataRow;
        }

        @Override
        public Object get(String s) {
            List<DBDAttributeBinding> attributes = findAttributes(dataAttributes, s);
            if (attributes.isEmpty()) {
                return null;
            }
            Object value = DBUtils.getAttributeValue(attributes.getFirst(), dataAttributes, dataRow);
            if (value instanceof RefusedValue refused) {
                throw new DBRuntimeException(refused.error().getMessage(), refused.error());
            }
            if (value instanceof DBDValueError error) {
                throw new DBRuntimeException(error.getErrorTitle());
            }
            if (DBUtils.isNullValue(value)) {
                return null;
            }
            if (value instanceof DBDContent content && ContentUtils.isTextContent(content)) {
                try {
                    return ContentUtils.getContentStringValue(session.getProgressMonitor(), content);
                } catch (DBException e) {
                    throw new DBRuntimeException(e.getMessage(), e);
                }
            }
            return value;
        }

        @Override
        public void set(String s, Object o) {

        }

        @Override
        public boolean has(String s) {
            return !findAttributes(dataAttributes, s).isEmpty();
        }
    }

}
