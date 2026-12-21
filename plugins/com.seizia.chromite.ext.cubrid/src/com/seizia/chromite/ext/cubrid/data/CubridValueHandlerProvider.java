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
package com.seizia.chromite.ext.cubrid.data;

import org.jkiss.code.NotNull;
import com.seizia.chromite.ext.cubrid.CubridConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.data.DBDFormatSettings;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.data.DBDValueHandlerProvider;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.impl.data.DefaultValueHandler;
import com.seizia.chromite.model.impl.jdbc.exec.JDBCColumnMetaData;
import com.seizia.chromite.model.struct.DBSTypedObject;
import com.seizia.chromite.runtime.DBWorkbench;
import org.jkiss.utils.BeanUtils;

/**
 * Value handlers of CUBRID result columns: with the OID navigator option on, the column that holds a row's object (the
 * class type column named after its table) shows the OID text of the driver's OID object.
 *
 * 설계: OID 글을 읽지 못하면 값 처리기의 보통 오류 길({@link DBCException})로 올려, 결과 칸에 그 오류가 보이게 한다. NULL로 돌려주면
 * 읽지 못한 값이 NULL 값과 같아 보인다. 값이 정말 NULL이면 드라이버 객체가 없으므로 읽지 않고 NULL이다.
 *
 * 변경 이력:
 * - 2026-12-22 Chromite: OID 글 읽기 실패를 {@code printStackTrace} 뒤 NULL로 돌려주던 것을 {@link DBCException}으로 올림. NULL 값은
 *   읽지 않고 NULL (결함 689, docs/chromite/model-fixes.md "CUBRID 읽기 실패의 나머지 넷")
 */
public class CubridValueHandlerProvider implements DBDValueHandlerProvider {

    @Override
    public DBDValueHandler getValueHandler(
        @NotNull DBPDataSource dataSource,
        @NotNull DBDFormatSettings preferences,
        @NotNull DBSTypedObject typedObject
    ) {
        boolean isEnableOID = DBWorkbench.getPlatform().getPreferenceStore().getBoolean(CubridConstants.OID_NAVIGATOR);
        if (typedObject instanceof JDBCColumnMetaData columnMeta) {
            String columnName = columnMeta.getName();
            String tableName = columnMeta.getEntityName();
            String typeName = typedObject.getTypeName();
            if (isEnableOID && CubridConstants.CLASS.equals(typeName) && columnName.equals(tableName)) {
                return new CubridOIDValueHandler();
            }
        }
        return null;
    }

    class CubridOIDValueHandler extends DefaultValueHandler {
        @Override
        public Object fetchValueObject(@NotNull DBCSession session, @NotNull DBCResultSet resultSet, @NotNull DBSTypedObject type, int index) throws DBCException {
            Object originalValue = resultSet.getAttributeValue(index);
            if (originalValue == null) {
                return null;
            }
            try {
                return (String) BeanUtils.invokeObjectMethod(originalValue, "getOidString");
            } catch (Throwable e) {
                throw new DBCException("Cannot read the OID value", e, session.getExecutionContext());
            }
        }
    }
}
