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
package com.seizia.chromite.model.sql.parser;

import org.jkiss.code.NotNull;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

/**
 * Reads the list of a WITH, token by token, and tells where the statements of its items and the statement after it start.
 *
 * 설계: WITH 글이 데이터를 바꾸는지는 목록 안의 문장과 목록 뒤의 문장이 정하므로, 읽기 전용 거절·쓰기 허용 시간(model.sql {@code SQLReadOnlyCheck}),
 * 스마트 커밋과 트랜잭션 기록({@link SQLChangeFinder}), WHERE 없는 문장의 질문({@link SQLMissingWhereFinder})이 모두 그 자리를 찾아야 한다.
 * 저마다 "닫는 괄호 다음 낱말"로 찾으면 PostgreSQL의 SEARCH·CYCLE 절을 문장으로 읽거나, 그 절이 이름으로 끝나므로 뒤의 문장을 놓친다.
 * 그래서 목록의 문법을 여기 한 곳에서만 읽는다.
 * <ul>
 *     <li>낱말이 아니라 자리로 정한다. PostgreSQL에서 UPDATE, DELETE, INSERT, MERGE, SET은 열과 표시 열의 이름이 될 수 있다
 *     ({@code CYCLE id SET update USING delete SELECT …}).</li>
 *     <li>토큰을 자르는 일은 부르는 쪽이 한다: 두 번들이 글을 읽는 법이 다르다. 따옴표가 붙은 이름과 문자열은 따옴표째 토큰 하나로 받는다.</li>
 *     <li>다른 서버의 형태도 같은 절로 읽는다: Oracle의 열마다의 정렬과 USING 없는 CYCLE, MariaDB의 {@code CYCLE … RESTRICT}.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-27 최초 작성 (작업 784, docs/chromite/swing-sql-exec-safety.md "WITH 목록의 SEARCH·CYCLE 절")
 */
public final class SQLWithListReader {

    private enum Place {
        /** The first token in parentheses. */
        FIRST,
        /** Nothing left to read at this level. */
        OTHER,
        /** The name, columns and AS of an item. */
        ITEM,
        /** After the parentheses of an item, or after a clause of it. */
        ITEM_END,
        /** SEARCH up to its BY. */
        SEARCH,
        /** A column of SEARCH … BY or CYCLE comes. */
        COLUMN,
        COLUMN_END,
        /** The name after SET comes. */
        MARK,
        /** After the mark of CYCLE: [TO value DEFAULT value] USING. */
        MARK_VALUES,
        /** The value after DEFAULT comes. */
        DEFAULT_VALUE,
        DEFAULT_VALUE_END,
        /** The name after USING comes. */
        PATH
    }

    private static final class Level {
        // The parentheses hold the statement of an item
        private final boolean statement;
        private Place place;
        private boolean asRead;
        private boolean cycle;

        private Level(@NotNull Place place, boolean statement) {
            this.place = place;
            this.statement = statement;
        }
    }

    // One for the WITH itself and one for each open parenthesis
    private final Deque<Level> levels = new ArrayDeque<>();
    private boolean listEnded;

    /**
     * For the tokens after the word WITH.
     */
    public SQLWithListReader() {
        levels.push(new Level(Place.ITEM, false));
    }

    /**
     * Reads the next token: a word, a quoted name or a literal with its quotes, or another character.
     *
     * @return whether a statement starts with it: the one after the list, or the one in the parentheses of an item. Also those
     *     of a WITH list inside parentheses
     */
    public boolean startsStatement(@NotNull String token) {
        if (")".equals(token)) {
            if (levels.size() > 1) {
                levels.pop();
                Level level = levels.element();
                if (level.place == Place.ITEM) {
                    // Also the column list, which AS follows, and T-SQL WITH XMLNAMESPACES (…), which a statement may follow
                    level.place = Place.ITEM_END;
                }
            }
            return false;
        }
        Level level = levels.element();
        boolean starts = read(level, token.toUpperCase(Locale.ENGLISH));
        if (starts && levels.size() == 1) {
            listEnded = true;
        }
        if ("(".equals(token)) {
            levels.push(new Level(Place.FIRST, level.place == Place.ITEM && level.asRead));
        }
        return starts;
    }

    /**
     * Whether the statement after the list was reached. When the text ends without it, the list was not understood.
     */
    public boolean isListEnded() {
        return listEnded;
    }

    private static boolean read(@NotNull Level level, @NotNull String token) {
        switch (level.place) {
            case FIRST -> {
                level.place = "WITH".equals(token) ? Place.ITEM : Place.OTHER;
                return level.statement;
            }
            case ITEM -> level.asRead |= "AS".equals(token);
            case ITEM_END -> {
                return readItemEnd(level, token);
            }
            case SEARCH -> {
                if ("BY".equals(token)) {
                    level.place = Place.COLUMN;
                }
            }
            case COLUMN -> level.place = Place.COLUMN_END;
            case COLUMN_END -> {
                // Oracle also has ASC, DESC and NULLS FIRST here
                switch (token) {
                    case "," -> level.place = Place.COLUMN;
                    case "SET" -> level.place = Place.MARK;
                    case "RESTRICT" -> level.place = Place.ITEM_END;
                    default -> {
                    }
                }
            }
            case MARK -> level.place = level.cycle ? Place.MARK_VALUES : Place.ITEM_END;
            case MARK_VALUES -> {
                if ("USING".equals(token)) {
                    level.place = Place.PATH;
                } else if ("DEFAULT".equals(token)) {
                    level.place = Place.DEFAULT_VALUE;
                }
            }
            case DEFAULT_VALUE -> level.place = Place.DEFAULT_VALUE_END;
            case DEFAULT_VALUE_END -> {
                // The value may have more tokens: interval '1' day, numeric(3) '10'
                if ("USING".equals(token)) {
                    level.place = Place.PATH;
                } else if (",".equals(token) || "SELECT".equals(token)) {
                    // Oracle has no USING
                    return readItemEnd(level, token);
                }
            }
            case PATH -> level.place = Place.ITEM_END;
            default -> {
            }
        }
        return false;
    }

    private static boolean readItemEnd(@NotNull Level level, @NotNull String token) {
        switch (token) {
            case "," -> {
                level.place = Place.ITEM;
                level.asRead = false;
            }
            case "AS" -> {
                level.place = Place.ITEM;
                level.asRead = true;
            }
            case "SEARCH" -> {
                level.place = Place.SEARCH;
                level.cycle = false;
            }
            case "CYCLE" -> {
                level.place = Place.COLUMN;
                level.cycle = true;
            }
            default -> {
                level.place = Place.OTHER;
                return true;
            }
        }
        return false;
    }
}
