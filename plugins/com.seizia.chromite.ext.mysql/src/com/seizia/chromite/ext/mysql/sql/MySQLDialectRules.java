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
package com.seizia.chromite.ext.mysql.sql;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPDataSourceContainer;
import com.seizia.chromite.model.sql.parser.rules.SQLFullLineRule;
import com.seizia.chromite.model.sql.parser.tokens.SQLControlToken;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.TPRule;
import com.seizia.chromite.model.text.parser.TPRuleProvider;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import com.seizia.chromite.model.text.parser.rules.MultiLineRule;

/**
 * MySQL dialect rules
 *
 * 설계: 공통 규칙은 따옴표로 싼 이름에도 문자열의 이스케이프 문자를 쓴다. BigQuery와 ClickHouse의 이름은 실제로 그렇지만 MySQL의 역따옴표 이름에서
 * 역슬래시는 보통 글자다. 그래서 역따옴표 규칙을 공통 규칙보다 앞에 둔다. 큰따옴표는 기본 모드에서 문자열이라 공통 규칙에 맡긴다.
 *
 * 변경 이력:
 * - 2026-12-27 역따옴표 이름의 역슬래시를 이스케이프로 읽지 않음 (작업 866, docs/chromite/model-fixes.md
 *   "MySQL·MariaDB의 역슬래시로 끝나는 이름 읽기")
 */
class MySQLDialectRules implements TPRuleProvider {

    @NotNull
    @Override
    public TPRule[] extendRules(@Nullable DBPDataSourceContainer dataSource, @NotNull RulePosition position) {
        if (position == RulePosition.INITIAL) {
            return new TPRule[] {
                new MultiLineRule("`", "`", new TPTokenDefault(SQLTokenType.T_QUOTED), (char) 0, true) //$NON-NLS-1$ //$NON-NLS-2$
            };
        }
        if (position == RulePosition.CONTROL) {
            final SQLControlToken sourceToken = new SQLControlToken("mysql.source");

            SQLFullLineRule sourceRule2 = new SQLFullLineRule("SOURCE", sourceToken); //$NON-NLS-1$
            return new TPRule[] { sourceRule2 };
        }
        return new TPRule[0];
    }

}
