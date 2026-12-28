/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.ai.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jkiss.code.NotNull;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;

/**
 * Follows, statement by statement, whether a script of the agent runs in an open transaction, to tell an error at which
 * that transaction ended (a deadlock, SQL Server XACT_ABORT) from one that left it open or met none.
 *
 * 설계(docs/chromite/ai-agent.md "배치의 부분 실패"): 트랜잭션이 열렸는지는 DB에 묻는데({@link AgentSql#isTransactionOpen}), 그 질문도 세션에서
 * 도는 문장이라 {@code ROW_COUNT()}·{@code @@ROWCOUNT}를 바꾼다. 그래서 문장마다 묻지 않고 스크립트의 시작, 트랜잭션을 시작하거나 끝내는 문장 뒤,
 * 열려 있던 트랜잭션에서 난 오류 뒤에만 묻는다. 그 사이는 문장이 바꾼 행 수로 안다. 프로시저나 동적 SQL이 끝낸 것은 글에 보이지 않아 다음 오류에서야
 * 드러나고, 서버의 롤백과 구별되지 않는다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 830)
 * - 2026-12-28 서버가 달리 읽을 수 있는 글에 숨은 문장도 봄 (작업 1129, docs/chromite/ai-agent.md "숨은 문장")
 * - 2026-12-29 {@link #mayCommit}: 실패한 한 문장이 트랜잭션을 스스로 커밋했을 수 있는지도 같은 규칙으로 답함 (작업 1116,
 *   docs/chromite/ai-agent.md "열린 트랜잭션 안의 읽기")
 */
final class ScriptTransaction {

    private static final Log log = Log.getLog(ScriptTransaction.class);

    private static final Set<String> DDL_WORDS = Set.of("CREATE", "ALTER", "DROP", "TRUNCATE");
    private static final Set<String> BEGIN_OPTIONS = Set.of("TRAN", "TRANSACTION", "WORK", "DISTRIBUTED");

    private final DBPDataSource dataSource;
    private final DbFamily family;
    private final Connection connection;
    private final boolean autoCommit;
    private boolean open;

    ScriptTransaction(@NotNull DBPDataSource dataSource, @NotNull DbFamily family, @NotNull Connection connection) throws SQLException {
        this.dataSource = dataSource;
        this.family = family;
        this.connection = connection;
        this.autoCommit = connection.getAutoCommit();
        this.open = AgentSql.isTransactionOpen(dataSource, connection);
    }

    boolean isAutoCommit() {
        return autoCommit;
    }

    /**
     * A statement ran without an error.
     *
     * @param result what it returned ({@code updateCounts})
     */
    void ran(@NotNull String statement, @NotNull JsonObject result) {
        List<String> words = AgentSqlClassifier.words(dataSource, statement);
        if (begins(words) || ends(words) || commitsImplicitly(dataSource, family, statement)
            || !autoCommit && !open && words.stream().anyMatch(DDL_WORDS::contains)
            || AgentSqlClassifier.hiddenStatement(dataSource, statement) != null
        ) {
            open = isOpenNow();
        } else if (!autoCommit && changedRows(result)) {
            open = true;
        }
    }

    /**
     * A statement failed.
     *
     * @param result what it returned around the error
     * @return true when a transaction was open before the error and none is after it, unless the statement's own text
     * committed it: the statements that follow were meant for that transaction
     */
    boolean endedAtError(@NotNull String statement, @NotNull JsonObject result) {
        List<String> words = AgentSqlClassifier.words(dataSource, statement);
        boolean openBefore = open ? !mayCommit(dataSource, family, statement)
            : !commits(dataSource, family, statement, words) && (begins(words) || !autoCommit && changedRows(result));
        if (openBefore && !isOpenNow()) {
            open = false;
            return true;
        }
        ran(statement, result);
        return false;
    }

    /**
     * Whether a statement that failed may have committed the open transaction by its own text.
     */
    static boolean mayCommit(@NotNull DBPDataSource dataSource, @NotNull DbFamily family, @NotNull String statement) {
        List<String> words = AgentSqlClassifier.words(dataSource, statement);
        // With a ROLLBACK beside the COMMIT it is the usual CATCH block, which rolls back at the error
        return commits(dataSource, family, statement, words) && !words.contains("ROLLBACK");
    }

    private static boolean commits(
        @NotNull DBPDataSource dataSource,
        @NotNull DbFamily family,
        @NotNull String statement,
        @NotNull List<String> words
    ) {
        return words.contains("COMMIT") || commitsImplicitly(dataSource, family, statement)
            || AgentSqlClassifier.hiddenStatement(dataSource, statement) != null;
    }

    // Unknown counts as open, as in isTransactionOpen. Not thrown: the results of what ran would be lost with it
    private boolean isOpenNow() {
        try {
            return AgentSql.isTransactionOpen(dataSource, connection);
        } catch (SQLException e) {
            log.debug("Can't ask whether the script's transaction is open", e);
            return true;
        }
    }

    // A BEGIN with other words after it opens a block (T-SQL, PL/SQL)
    private static boolean begins(@NotNull List<String> words) {
        if (words.equals(List.of("BEGIN")) || !words.isEmpty() && words.getFirst().equals("START")) {
            return true;
        }
        for (int i = 0; i < words.size() - 1; i++) {
            if (words.get(i).equals("BEGIN") && BEGIN_OPTIONS.contains(words.get(i + 1))) {
                return true;
            }
        }
        return false;
    }

    // END and ABORT are PostgreSQL's and SQLite's; END inside a statement closes a block or a CASE
    private static boolean ends(@NotNull List<String> words) {
        return words.contains("COMMIT") || words.contains("ROLLBACK")
            || !words.isEmpty() && (words.getFirst().equals("END") || words.getFirst().equals("ABORT"));
    }

    private static boolean commitsImplicitly(@NotNull DBPDataSource dataSource, @NotNull DbFamily family, @NotNull String statement) {
        return (family == DbFamily.MYSQL || family == DbFamily.MARIADB || family == DbFamily.ORACLE)
            && AgentSqlClassifier.implicitCommit(dataSource, family, statement) != AgentSqlClassifier.ImplicitCommit.NONE;
    }

    private static boolean changedRows(@NotNull JsonObject result) {
        if (result.get("updateCounts") instanceof JsonArray counts) {
            for (JsonElement count : counts) {
                if (count.getAsLong() > 0) {
                    return true;
                }
            }
        }
        return false;
    }
}
