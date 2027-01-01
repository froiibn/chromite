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
package com.seizia.chromite.model.sql.analyzer;

import com.seizia.chromite.model.stm.STMKnownRuleNames;

import java.util.Set;

/**
 * Represents internal rules
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: INSERT의 괄호로 묶은 쿼리 (작업 1364, docs/chromite/swing-sql-completion.md)
 * - 2026-12-30 Chromite: INSERT의 열 목록 없는 쿼리와 WITH가 앞에 온 쿼리 (작업 1348, docs/chromite/swing-sql-completion.md)
 * - 2026-12-30 Chromite: MERGE의 대상과 원본. 대상은 별칭이 테이블 참조 밖에 올 수 있어({@code t WITH (HOLDLOCK) AS c}) 통째로 꺼냄 (작업 1277)
 * - 2026-12-29 Chromite: INTO 없는 INSERT의 테이블({@code insertTable}) (작업 1250, docs/chromite/swing-sql-completion.md)
 */
public class TableReferencesRules {

    public static final Set<String> expandRulesToTableRef = Set.of(
        STMKnownRuleNames.sqlQuery,
        STMKnownRuleNames.sqlQueryBody,
        STMKnownRuleNames.directSqlDataStatement,
        STMKnownRuleNames.insertStatement,
        STMKnownRuleNames.insertTable,
        STMKnownRuleNames.selectStatement,
        STMKnownRuleNames.updateStatement,
        STMKnownRuleNames.mergeStatement,
        STMKnownRuleNames.mergeSource,
        STMKnownRuleNames.insertColumnsAndSource,
        STMKnownRuleNames.insertQuery,
        STMKnownRuleNames.insertWithQuery,
        STMKnownRuleNames.insertBracketQuery,
        STMKnownRuleNames.queryExpression,
        STMKnownRuleNames.nonJoinQueryTerm,
        STMKnownRuleNames.queryPrimary,
        STMKnownRuleNames.nonJoinQueryPrimary,
        STMKnownRuleNames.simpleTable,
        STMKnownRuleNames.joinedTable,
        STMKnownRuleNames.querySpecification,
        STMKnownRuleNames.naturalJoinTerm,
        STMKnownRuleNames.crossJoinTerm,
        STMKnownRuleNames.tableExpression,
        STMKnownRuleNames.fromClause,
        STMKnownRuleNames.fromClauseTerm,
        STMKnownRuleNames.tableReference);

    public static final Set<String> extractRulesToTableRef = Set.of(
        STMKnownRuleNames.mergeTarget,
        STMKnownRuleNames.nonjoinedTableReference,
        STMKnownRuleNames.tableName
    );

    public static final Set<String> expandRulesToTableName = Set.of(
        STMKnownRuleNames.mergeTarget,
        STMKnownRuleNames.nonjoinedTableReference,
        STMKnownRuleNames.correlationSpecification);

    public static final Set<String> extractRulesToTableName = Set.of(
        STMKnownRuleNames.tableName,
        STMKnownRuleNames.correlationName);

    private TableReferencesRules() {
        // private
    }
}
