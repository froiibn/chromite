/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
package com.seizia.chromite.model.impl.sql;

import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Top;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.exec.DBCException;
import com.seizia.chromite.model.exec.DBCQueryTransformer;
import com.seizia.chromite.model.exec.DBCQueryTransformerExt;
import com.seizia.chromite.model.exec.DBCStatement;
import com.seizia.chromite.model.sql.SQLQuery;
import org.jkiss.utils.CommonUtils;

/**
 * Query transformer for TOP
 *
 * 설계: TOP은 앞에서부터 몇 행까지인지만 정하고 몇 행을 건너뛸지는 정하지 못한다. 그래서 {@code TOP (offset + length)}로 끝을 정하고,
 * 앞의 offset 행은 문장이 결과에서 한 번 건너뛴다({@link DBCStatement#setLimit}). 이때 행 수 제한은 넘기지 않는다. 끝은 TOP이 이미 정했고,
 * 드라이버의 행 수 제한은 SQL Server에서 {@code SET ROWCOUNT}가 되어 여러 문장 테이블 반환 함수 안의 DML까지 줄인다
 * ({@code SQLServerDataSource.isForceTransform}).
 *
 * 변경 이력:
 * - 2027-01-02 Chromite: 문장에 TOP을 넣었을 때 offset 행을 건너뜀. 전에는 아무도 건너뛰지 않아, 이어 읽기와 나눠 내보내기가 첫 행부터 다시
 *   읽었다 (작업 1450, docs/chromite/model-fixes.md "TOP과 이어 읽기")
 */
public class QueryTransformerTop implements DBCQueryTransformer, DBCQueryTransformerExt {

    private static final Log log = Log.getLog(QueryTransformerTop.class);

    private Number offset;
    private Number length;
    private boolean limitSet;

    @Override
    public void setParameters(Object... parameters) {
        this.offset = (Number) parameters[0];
        this.length = (Number) parameters[1];
    }

    @Override
    public String transformQueryString(SQLQuery query) throws DBCException {
        limitSet = false;
        if (query.isPlainSelect()) {
            try {
                Statement statement = query.getStatement();
                if (statement instanceof PlainSelect selectBody) {
                    if (selectBody.getTop() == null && CommonUtils.isEmpty(selectBody.getIntoTables())) {
                        Top top = new Top();
                        top.setPercentage(false);
                        top.setExpression(new LongValue(offset.longValue() + length.longValue()));
                        selectBody.setTop(top);

                        limitSet = true;
                        return statement.toString();
                    }
                }
            } catch (Throwable e) {
                // ignore
                log.debug(e);
            }
        }
        return query.getText();
    }

    @Override
    public void transformStatement(DBCStatement statement, int parameterIndex) throws DBCException {
        if (!limitSet) {
            statement.setLimit(offset.longValue(), length.longValue());
        } else if (offset.longValue() > 0) {
            // Only skip: TOP already ends the rows at offset + length (see the class comment)
            statement.setLimit(offset.longValue(), 0);
        }
    }

    @Override
    public boolean isApplicableTo(SQLQuery query) {
        // TOP cannot be used with OFFSET. See #13594
        // and for queries without FROM (See #16526)
        final Statement statement = query.getStatement();
        if (statement instanceof PlainSelect select) {
            return query.isPlainSelect() && select.getOffset() == null && select.getFromItem() != null;
        }
        return false;
    }
}
