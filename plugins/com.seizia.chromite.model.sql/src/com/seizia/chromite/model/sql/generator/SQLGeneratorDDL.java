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
package com.seizia.chromite.model.sql.generator;

import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPScriptObject;
import com.seizia.chromite.model.DBPScriptObjectExt;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.sql.format.SQLFormatUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.model.struct.DBStructUtils;
import com.seizia.chromite.model.struct.rdb.DBSTable;
import org.jkiss.utils.CommonUtils;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Generate SQL ▸ DDL, and the text of the DDL tab, View DDL, Script as CREATE and Copy Special ▸ DDL.
 *
 * 설계: 테이블·뷰만 고르면 {@link DBStructUtils#generateTableListDDL}(외래 키 순서), 그 밖에는 개체마다 정의 글과 그 뒤의 구분자. 구분자는
 * {@link SQLUtils#getStatementEnd}가 정한다: 정의가 주석으로 끝나면(SQL Server가 모듈과 함께 둔 주석, 테이블 DDL의 읽지 못한 부분) 그 주석 안에
 * 쓰지 않고 마지막 문장의 끝에 둔다. 배치 구분자가 있는 방언(SQL Server {@code GO})은 개체마다 배치 하나다
 * ({@link DBStructUtils#addBatchDelimiter}): 스키마·뷰·루틴·트리거는 배치의 첫 문이어야 하고, 모듈 본문은 배치 끝까지라 그 뒤의 구분자를 서버가
 * 본문으로 저장하므로 문장 구분자를 붙이지 않는다.
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 정의 뒤의 구분자를 {@link SQLUtils#getStatementEnd}로. 전에는 주석 뒤에 붙어({@code -- 이유;}) 주석 안에 들어갔다
 *   (결함 517, docs/chromite/table-ddl-read-errors.md "끝의 구분자")
 * - 2026-12-20 Chromite: 배치 구분자가 있는 방언에서 개체 사이에 배치 구분자 줄, 정의 뒤에 문장 구분자 없음. 스키마 여럿이나 루틴·트리거가 섞인
 *   선택의 글이 한 배치라 SQL Server에서 156·111로 실패했고, 정의 뒤에 붙인 {@code ;}가 모듈 본문에 저장되었다
 *   (작업 590, docs/chromite/table-list-ddl.md "배치 구분자")
 */
public class SQLGeneratorDDL extends SQLGenerator<DBPScriptObject> {

    @Override
    public boolean isDDLOption() {
        return true;
    }

    @Override
    public void run(DBRProgressMonitor monitor) throws InvocationTargetException, InterruptedException {
        boolean allTables = true;
        List<DBSTable> tableList = new ArrayList<>();
        for (DBPScriptObject object : objects) {
            if (!(object instanceof DBSTable)) {
                allTables = false;
                break;
            } else {
                tableList.add((DBSTable) object);
            }
        }
        if (!allTables) {
            super.run(monitor);
            return;
        }

        StringBuilder sql = new StringBuilder(100);
        Map<String, Object> options = new HashMap<>();
        addOptions(options);
        try {
            DBStructUtils.generateTableListDDL(monitor, sql, tableList, options, false);
        } catch (DBException e) {
            throw new InvocationTargetException(e);
        }
        result = this.isFormatSql() ? SQLFormatUtils.formatSQL(tableList.getFirst().getDataSource(), sql.toString()) : sql.toString().trim();
    }

    @Override
    public void generateSQL(DBRProgressMonitor monitor, StringBuilder sql, DBPScriptObject object) throws DBException {
        if (sql.length() > 0) {
            sql.append("\n");
        }
        Map<String, Object> options = new HashMap<>();
        options.put(DBPScriptObject.OPTION_REFRESH, true);
        addOptions(options);

        String definitionText = CommonUtils.notEmpty(object.getObjectDefinitionText(monitor, options)).trim();
        SQLDialect sqlDialect = SQLUtils.getDialectFromObject(object);
        // Each object in a batch of its own where the dialect has batch delimiters, which then end the statements
        boolean batches = sqlDialect.getBatchDelimiters().length > 0;
        DBStructUtils.addBatchDelimiter(sql, 0, sqlDialect, "\n");
        sql.append(definitionText);
        String delimiter = SQLConstants.DEFAULT_STATEMENT_DELIMITER;
        if (object instanceof DBSObject) {
            delimiter =  SQLUtils.getDefaultScriptDelimiter(sqlDialect);
        }
        // A definition that ends with comments (a server keeps them with the source, a part of a table's DDL could not be
        // read) ends with the delimiter of its last statement, not with one inside the comment
        if (!batches && !definitionText.endsWith(delimiter)) {
            sql.append(SQLUtils.getStatementEnd(sqlDialect, definitionText, SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"));
        }
        sql.append("\n");
        if (object instanceof DBPScriptObjectExt) {
            String extendedDefinitionText = ((DBPScriptObjectExt) object).getExtendedDefinitionText(monitor);
            if (CommonUtils.isNotEmpty(extendedDefinitionText)) {
                String definition2 = extendedDefinitionText.trim();
                DBStructUtils.addBatchDelimiter(sql, 0, sqlDialect, "\n");
                sql.append("\n");
                sql.append(definition2);
                if (!batches) {
                    sql.append(SQLUtils.getStatementEnd(sqlDialect, definition2, SQLConstants.DEFAULT_STATEMENT_DELIMITER, "\n"));
                }
                sql.append("\n");
            }
        }
    }

    @Override
    protected void addOptions(Map<String, Object> options) {
        super.addOptions(options);
        options.put(DBPScriptObject.OPTION_REFRESH, true);
        options.put(DBPScriptObject.OPTION_INCLUDE_OBJECT_DROP, true);
    }
}
