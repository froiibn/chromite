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
package com.seizia.chromite.model.sql.exec;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPErrorAssistant;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.sql.SQLQuery;
import org.jkiss.code.NotNull;

/**
 * Where in a script's text a statement failed.
 *
 * 설계: 쿼리 창의 오류 머리글({@code SqlEditorPanel.describeError})과 SQL 스크립트 작업의 실패 글({@link SQLScriptProcessor})이 같은 오류를 같은
 * 줄로 알리도록 한곳에서 구한다. 데이터 원본이 오류의 자리를 알면({@link DBPErrorAssistant#getErrorPosition}) 그 자리이고, 모르면 문장이 시작하는
 * 줄이다.
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성: {@code SqlEditorPanel.describeError}에서 옮김 (작업 928, docs/chromite/swing-query-commands.md "@include")
 *
 * @param offset the error's offset in the text, or -1 when only the line is known
 * @param line   one-based line in the text
 * @param column one-based column in that line, or -1 when unknown
 */
public record SQLErrorPosition(int offset, int line, int column) {

    private static final Log log = Log.getLog(SQLErrorPosition.class);

    /**
     * @param text  the text the query's offset refers to: the script, or the included file the query is in
     * @param query the failed statement
     */
    @NotNull
    public static SQLErrorPosition find(
        @NotNull DBCSession session,
        @NotNull String text,
        @NotNull SQLQuery query,
        @NotNull Throwable error
    ) {
        try {
            DBPErrorAssistant errorAssistant = DBUtils.getAdapter(DBPErrorAssistant.class, session.getDataSource());
            DBPErrorAssistant.ErrorPosition[] positions = errorAssistant == null ? null :
                errorAssistant.getErrorPosition(session.getProgressMonitor(), session.getExecutionContext(), query.getText(), error);
            if (positions != null && positions.length > 0) {
                DBPErrorAssistant.ErrorPosition position = positions[0];
                if (position.line >= 0) {
                    // Line within the query, position within that line (both zero-based)
                    int column = position.position >= 0 ? position.position + 1 : -1;
                    return new SQLErrorPosition(-1, getLine(text, query.getOffset()) + position.line, column);
                }
                int offset = query.getOffset() + position.position;
                if (position.position >= 0 && offset <= text.length()) {
                    return new SQLErrorPosition(offset, getLine(text, offset), offset - text.lastIndexOf('\n', offset - 1));
                }
            }
        } catch (Throwable e) {
            log.debug("Can't get error position", e);
        }
        return new SQLErrorPosition(-1, getLine(text, query.getOffset()), -1);
    }

    /**
     * One-based line number of an offset.
     */
    public static int getLine(@NotNull String text, int offset) {
        int line = 1;
        int end = Math.min(offset, text.length());
        for (int i = 0; i < end; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }
}
