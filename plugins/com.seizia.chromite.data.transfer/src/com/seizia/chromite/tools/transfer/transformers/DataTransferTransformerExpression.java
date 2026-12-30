/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package com.seizia.chromite.tools.transfer.transformers;

import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlExpression;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.DBRuntimeException;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.DBDAttributeBinding;
import com.seizia.chromite.model.data.json.JSONUtils;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.RefusedValue;
import com.seizia.chromite.model.virtual.DBVUtils;
import com.seizia.chromite.tools.transfer.IDataTransferAttributeTransformer;

import java.util.Map;

/**
 * Expression attribute transformer
 * <p>
 * 설계: 틀린 설정(빈 식, 읽지 못하는 식)은 {@link DBCException}, 행의 값 때문에 난 오류는 {@link RuntimeException}으로 낸다. 데이터 옮기기가 앞의
 * 것에는 멈추고 뒤의 것에는 행을 건너뛸지 묻는다. 거절한 값({@link RefusedValue})은 글로 읽혀 저장되지 않게 식에 주지 않는다.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 위의 구분과 거절한 값의 오류 (작업 1264, docs/chromite/swing-data-transfer.md "행을 읽을 때 거절하는 값")
 */
public class DataTransferTransformerExpression implements IDataTransferAttributeTransformer {

    private JexlExpression jexlExpression;

    @Override
    public Object transformAttribute(@NotNull DBCSession session, @NotNull DBDAttributeBinding[] dataAttributes, @NotNull Object[] dataRow, @NotNull DBDAttributeBinding attribute, Object attrValue, @NotNull Map<String, Object> options) throws DBException {
        JexlExpression jexlExpression = getJexlExpression(options);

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
            for (DBDAttributeBinding attribute : dataAttributes) {
                if (attribute.getName().equals(s)) {
                    Object value = DBUtils.getAttributeValue(attribute, dataAttributes, dataRow);
                    if (value instanceof RefusedValue refused) {
                        throw new DBRuntimeException(refused.error().getMessage(), refused.error());
                    }
                    return value;
                }
            }

            return null;
        }

        @Override
        public void set(String s, Object o) {

        }

        @Override
        public boolean has(String s) {
            for (DBDAttributeBinding attribute : dataAttributes) {
                if (attribute.getName().equals(s)) {
                    return true;
                }
            }

            return false;
        }
    }

}
