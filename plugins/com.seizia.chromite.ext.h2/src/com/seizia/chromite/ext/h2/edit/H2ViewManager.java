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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * H2 view manager.
 *
 * 설계: H2 뷰의 정의는 {@code CREATE [FORCE] VIEW …} 문 전체다(1.x는 서버의 글, 2.x는 H2의 {@code SCRIPT} 꼴로 만든 글).
 * Generic 관리자는 Modify에서 정의 글을 그대로 실행해, 있는 뷰에서 H2가 "View … already exists"(90038)로 거절했다.
 * 그래서 Modify 글(Modify·ALTER 대상의 쿼리 창 글)은 머리의 {@code CREATE}에 H2의 {@code OR REPLACE}를 붙인다.
 * {@code DROP} 뒤 {@code CREATE}(SQLite 관리자)와 달리 권한과 이 뷰를 읽는 뷰가 그대로 남고, 정의 글의 나머지(열 목록, 설명,
 * {@code FORCE}, 질의)는 사용자가 고친 그대로다. 글이 이미 {@code CREATE OR REPLACE}이거나 {@code CREATE}로 시작하지 않으면
 * 고치지 않는다(H2가 그 글의 오류를 알린다). 새 뷰(Create)와 설명만 바꾸기({@code COMMENT ON VIEW})는 Generic 관리자 그대로다.
 *
 * 변경 이력:
 * - 2026-12-20 최초 작성: Modify 글을 {@code CREATE OR REPLACE}로 (결함 542, docs/chromite/table-ddl-read-errors.md "H2 뷰")
 */
public class H2ViewManager extends GenericViewManager {

    /**
     * {@code CREATE} at the start of the text, after blanks and comments, and not followed by {@code OR REPLACE}. Group 1
     * ends after {@code CREATE}. The blanks after it are possessive: backing off one of two blanks must not let
     * {@code CREATE  OR REPLACE} pass the look-ahead.
     */
    private static final Pattern CREATE_HEAD = Pattern.compile(
        "^((?:\\s|--[^\\n]*(?:\\n|$)|/\\*.*?\\*/)*CREATE)\\s++(?!OR\\s+REPLACE\\b)",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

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
        Matcher matcher = CREATE_HEAD.matcher(ddl);
        if (!matcher.find()) {
            return ddl;
        }
        return ddl.substring(0, matcher.end(1)) + " OR REPLACE" + ddl.substring(matcher.end(1));
    }
}
