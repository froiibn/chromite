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
package com.seizia.chromite.model.struct;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.List;

/**
 * A table that knows which of its columns, keys and indexes the server listed and the model has not, or not completely; a routine
 * that knows the same of its parameters.
 *
 * 설계: 한 행을 읽지 못해도 나머지는 보여야 하므로 목록 읽기는 실패하지 않는다. 대신 빠진 것을 테이블에 적어, 없는 것과 읽지 못한 것을 가려야
 * 하는 곳(Schema Compare, DDL, 테이블 디자이너)이 묻는다. 목록마다 따로 묻지 않도록 테이블이 모두 답한다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 루틴의 매개변수도 답함 (작업 1187, docs/chromite/postgresql-unlisted-types.md)
 */
public interface DBSPartiallyRead {

    enum Part {
        COLUMN("Column"), //$NON-NLS-1$
        /** A primary or unique key, or another constraint that is no foreign key */
        CONSTRAINT("Constraint"), //$NON-NLS-1$
        FOREIGN_KEY("Foreign key"), //$NON-NLS-1$
        INDEX("Index"), //$NON-NLS-1$
        /** A parameter of a routine, whose type is unknown: the routine's signature is not that of the server */
        PARAMETER("Parameter"); //$NON-NLS-1$

        private final String label;

        Part(@NotNull String label) {
            this.label = label;
        }

        /**
         * The name in the comments of a table's DDL.
         */
        @NotNull
        public String getLabel() {
            return label;
        }
    }

    /**
     * @param reason why, for the log and the DDL
     */
    record UnreadPart(@NotNull Part part, @NotNull String name, @NotNull String reason) {
    }

    /**
     * What is missing of the lists read so far: a list that was not read yet has nothing here.
     */
    @NotNull
    List<UnreadPart> getUnreadParts();

    /**
     * The unread parts of an object, none if it doesn't know.
     */
    @NotNull
    static List<UnreadPart> of(@Nullable DBSObject object) {
        return object instanceof DBSPartiallyRead table ? table.getUnreadParts() : List.of();
    }

    /**
     * Whether the table's list has the key or index without all its columns, so that a statement for it would make another one.
     */
    static boolean isUnread(@Nullable DBSObject table, @NotNull Part part, @NotNull DBSObject object) {
        return of(table).stream().anyMatch(unread -> unread.part() == part && unread.name().equals(object.getName()));
    }
}
