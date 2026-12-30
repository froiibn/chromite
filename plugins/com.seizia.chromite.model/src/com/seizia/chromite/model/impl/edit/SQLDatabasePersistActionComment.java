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
package com.seizia.chromite.model.impl.edit;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.sql.SQLUtils;
import org.jkiss.utils.CommonUtils;

/**
 * Comment action
 *
 * 설계: a comment action is never executed (the command context skips it), so a generated DDL can carry notes such as the
 * part that could not be read ({@link #makeReadErrorComment}) without changing what saving an object runs. The text can hold
 * names, definitions and messages of the server, so the comment sign stands before each of its lines: a line without it
 * would be a statement of the script the user runs.
 *
 * 변경 이력:
 * - 2026-12-19 Chromite: {@link #makeReadErrorComment}, shared by the generic table DDL and the PostgreSQL table and function
 *   DDL (defects 508 and 511, docs/chromite/table-ddl-read-errors.md).
 * - 2026-12-30 Chromite: the comment sign before every line; it was only before the first one (task 1324,
 *   docs/chromite/script-comments.md).
 */
public class SQLDatabasePersistActionComment extends SQLDatabasePersistAction {

    public SQLDatabasePersistActionComment(DBPDataSource dataSource, String comment) {
        super("Comment", SQLUtils.toCommentLines(dataSource, comment), ActionType.COMMENT, false);
    }

    /**
     * The one-line comment written in place of a part of an object's DDL that could not be read (a group of constraints or
     * indexes, a trigger, permissions). The DDL shows what is missing and why, and the parts after it are still written: an
     * error that was only logged left a DDL that looked complete.
     *
     * @param part the part's name, or null when the error message names the object itself
     */
    @NotNull
    public static SQLDatabasePersistActionComment makeReadErrorComment(
        @NotNull DBPDataSource dataSource,
        @Nullable String part,
        @NotNull DBException error
    ) {
        // A comment is one line: a multi-line message would leave its other lines as SQL
        String reason = CommonUtils.notEmpty(error.getMessage()).replaceAll("\\s*\\R\\s*", " ");
        return new SQLDatabasePersistActionComment(dataSource, part == null ? reason : part + ": " + reason);
    }
}
