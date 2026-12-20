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
package com.seizia.chromite.ext.h2.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.ext.generic.edit.GenericViewManager;
import com.seizia.chromite.ext.generic.model.GenericView;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.edit.DBEPersistAction;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.SQLDatabasePersistAction;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;

import java.util.List;
import java.util.Map;

/**
 * H2 view manager.
 *
 * 설계: H2 뷰의 정의는 {@code CREATE [FORCE] VIEW …} 문 전체다(1.x는 서버의 글, 2.x는 H2의 {@code SCRIPT} 꼴로 만든 글).
 * Generic 관리자는 Modify에서 정의 글을 그대로 실행해, 있는 뷰에서 H2가 "View … already exists"(90038)로 거절했다.
 * 그래서 Modify 글(Modify·ALTER 대상의 쿼리 창 글)은 머리의 {@code CREATE}에 H2의 {@code OR REPLACE}를 붙인다.
 * {@code DROP} 뒤 {@code CREATE}(SQLite 관리자)와 달리 권한과 이 뷰를 읽는 뷰가 그대로 남고, 정의 글의 나머지(열 목록, 설명,
 * {@code FORCE}, 질의)는 사용자가 고친 그대로다. 글이 이미 {@code CREATE OR REPLACE}이거나 {@code CREATE}로 시작하지 않으면
 * 고치지 않는다(H2가 그 글의 오류를 알린다). 새 뷰(Create)와 설명만 바꾸기({@code COMMENT ON VIEW})는 Generic 관리자 그대로다.
글 머리는 정규식이 아니라 한 번 훑는 코드로 읽는다: 공백·주석을 건너뛰는 반복 안의 주석 정규식은 같은 글을 여러 갈래로 맞춰
{@code /*}로 시작하는 긴 글에서 시간이 지수로 늘 수 있었다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성: Modify 글을 {@code CREATE OR REPLACE}로 (결함 542, docs/chromite/table-ddl-read-errors.md "H2 뷰")
 * - 2026-12-20 글 머리를 정규식 대신 한 번 훑어 읽음: 주석 정규식의 지수 되추적(CodeQL, 결함 542)
 */
public class H2ViewManager extends GenericViewManager {

    private static final String CREATE = "CREATE"; //$NON-NLS-1$
    private static final String OR = "OR"; //$NON-NLS-1$
    private static final String REPLACE = "REPLACE"; //$NON-NLS-1$

    @Override
    protected void addObjectModifyActions(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBCExecutionContext executionContext,
        @NotNull List<DBEPersistAction> actionList,
        @NotNull ObjectChangeCommand command,
        @NotNull Map<String, Object> options
    ) {
        // As GenericViewManager: a change of the description alone is the COMMENT ON VIEW of addObjectExtraActions
        if (!command.hasProperty(DBConstants.PROP_ID_DESCRIPTION) || command.getProperties().size() > 1) {
            GenericView view = (GenericView) command.getObject();
            actionList.add(new SQLDatabasePersistAction("Create view", makeCreateOrReplace(view.getDDL())));
        }
    }

    /**
     * The view's CREATE statement as {@code CREATE OR REPLACE}, so that it runs over the existing view.
     */
    @Nullable
    static String makeCreateOrReplace(@Nullable String ddl) {
        if (ddl == null) {
            return null;
        }
        int createEnd = getLeadingCreateEnd(ddl);
        if (createEnd < 0) {
            return ddl;
        }
        return ddl.substring(0, createEnd) + " OR REPLACE" + ddl.substring(createEnd);
    }

    /**
     * The offset after {@code CREATE} when the text starts with it (after blanks, {@code --} line comments and block
     * comments) followed by a blank and not by {@code OR REPLACE}; otherwise -1. One pass over the text: an unterminated
     * block comment means no statement head.
     */
    private static int getLeadingCreateEnd(@NotNull String text) {
        int length = text.length();
        int pos = 0;
        while (pos < length) {
            char c = text.charAt(pos);
            if (isBlank(c)) {
                pos++;
            } else if (text.startsWith("--", pos)) { //$NON-NLS-1$
                int lineEnd = text.indexOf('\n', pos + 2);
                pos = lineEnd < 0 ? length : lineEnd + 1;
            } else if (text.startsWith("/*", pos)) { //$NON-NLS-1$
                int commentEnd = text.indexOf("*/", pos + 2); //$NON-NLS-1$
                if (commentEnd < 0) {
                    return -1;
                }
                pos = commentEnd + 2;
            } else {
                break;
            }
        }
        if (!text.regionMatches(true, pos, CREATE, 0, CREATE.length())) {
            return -1;
        }
        int createEnd = pos + CREATE.length();
        int next = skipBlanks(text, createEnd);
        if (next == createEnd) {
            // CREATED, CREATE( ... or the end of the text
            return -1;
        }
        if (text.regionMatches(true, next, OR, 0, OR.length())) {
            int afterOr = next + OR.length();
            int replaceStart = skipBlanks(text, afterOr);
            if (replaceStart > afterOr && text.regionMatches(true, replaceStart, REPLACE, 0, REPLACE.length())) {
                int replaceEnd = replaceStart + REPLACE.length();
                if (replaceEnd == length || !isWordChar(text.charAt(replaceEnd))) {
                    return -1;
                }
            }
        }
        return createEnd;
    }

    private static int skipBlanks(@NotNull String text, int pos) {
        while (pos < text.length() && isBlank(text.charAt(pos))) {
            pos++;
        }
        return pos;
    }

    /** The blanks of a regular expression's {@code \s}: space, tab, line feed, vertical tab, form feed, carriage return. */
    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\013' || c == '\f' || c == '\r';
    }

    private static boolean isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }
}
