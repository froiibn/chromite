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
package com.seizia.chromite.ext.postgresql.model.sql.generator;

import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPEvaluationContext;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.generator.SQLGeneratorTable;
import com.seizia.chromite.model.struct.DBSAttributeBase;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;

/**
 * UPDATE … FROM of a table from a placeholder source (Generate SQL > UPDATE FROM on a table).
 *
 * 설계: SET에는 데이터베이스가 늘 값을 만드는 열({@code DBExecUtils.isGeneratedAlways}: 생성 열, GENERATED ALWAYS identity)을 쓰지 않는다.
 * 그런 열은 DEFAULT로만 바꿀 수 있어(428C9) 문장 전체가 실패한다. 바꿀 열이 없으면(모든 열이 키이거나 데이터베이스가 만드는 열) 키 열을
 * 원본의 키로 SET한다(탐색기 UPDATE와 같은 방식). 할당이 없는 {@code SET}은 SQL이 아니다.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: SET에서 데이터베이스가 만드는 열을 뺌 (결함 463, docs/chromite/swing-result-generate-sql.md "데이터베이스가 만드는 열")
 * - 2026-12-19 Chromite: 바꿀 열이 없으면 키 열을 SET함. 빈 SET으로 실행되지 않았다
 *   (결함 469, docs/chromite/swing-explorer-object-actions.md "SQL 생성 틀이 실행되도록")
 */
public class SQLGeneratorUpdateFrom extends SQLGeneratorTable {

    @Override
    public void generateSQL(DBRProgressMonitor monitor, StringBuilder sql, DBSEntity object) throws DBException {
        Collection<? extends DBSEntityAttribute> keyAttributes = getKeyAttributes(monitor, object);
        String entityName = getEntityName(object);
        String separator = getLineSeparator();        
        sql.append("UPDATE ").append(entityName).append(" AS tgt");
        sql.append(separator).append("SET ");
        boolean hasAttr = false;
        for (DBSAttributeBase attr : getValueAttributes(monitor, object, keyAttributes)) {
            if (DBUtils.isPseudoAttribute(attr) || DBUtils.isHiddenObject(attr) || DBExecUtils.isGeneratedAlways(attr)) {
                continue;
            }
            if (hasAttr) {
                sql.append(", ");
            }
            sql.append(DBUtils.getObjectFullName(attr, DBPEvaluationContext.DML)).append("=");
            sql.append("src." + DBUtils.getObjectFullName(attr, DBPEvaluationContext.DML));
            hasAttr = true;
        }
        if (!hasAttr && !CommonUtils.isEmpty(keyAttributes)) {
            for (DBSEntityAttribute attr : keyAttributes) {
                if (DBExecUtils.isGeneratedAlways(attr)) {
                    continue;
                }
                if (hasAttr) {
                    sql.append(", ");
                }
                sql.append(DBUtils.getObjectFullName(attr, DBPEvaluationContext.DML)).append("=");
                sql.append("src." + DBUtils.getObjectFullName(attr, DBPEvaluationContext.DML));
                hasAttr = true;
            }
        }
        sql.append(getLineSeparator()).append("FROM SOURCE_TABLE AS src");
        if (!CommonUtils.isEmpty(keyAttributes)) {
            sql.append(getLineSeparator()).append("WHERE ");
            hasAttr = false;
            for (DBSEntityAttribute attr : keyAttributes) {
                if (hasAttr) {
                    sql.append(" AND ");
                }
                sql.append("tgt." + DBUtils.getObjectFullName(attr, DBPEvaluationContext.DML)).append("=");
                sql.append("src." + DBUtils.getObjectFullName(attr, DBPEvaluationContext.DML));
                hasAttr = true;
            }
        } else {
            sql.append("ON ('/* insert attributes equality here, e.g. tgt.ID = src.ID AND ... */')").append(getLineSeparator());
        }
        sql.append(";").append(getLineSeparator());
    }
}
