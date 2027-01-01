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
package com.seizia.chromite.model.sql.semantics;

import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.misc.Interval;
import org.jkiss.code.NotNull;

/**
 * A part of a statement, read with the positions it has in the statement.
 * <p>
 * 설계: 반복문의 쿼리처럼 문장에서 떼어 따로 분석한 글의 이름도 이름 이동이 찾아가는 정의가 된다. 앞을 공백으로 채우면 위치는 맞지만,
 * 긴 본문에서는 반복문마다 본문 길이의 글을 읽고 들고 있게 된다.
 * <p>
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1387, docs/chromite/swing-sql-completion.md "선언한 레코드와 반복문의 행")
 */
final class SQLQueryPartStream implements CharStream {
    @NotNull
    private final CharStream part;
    private final int offset;

    SQLQueryPartStream(@NotNull String part, int offset) {
        this.part = CharStreams.fromString(part);
        this.offset = offset;
    }

    @NotNull
    @Override
    public String getText(@NotNull Interval interval) {
        return this.part.getText(Interval.of(interval.a - this.offset, interval.b - this.offset));
    }

    @Override
    public void consume() {
        this.part.consume();
    }

    @Override
    public int LA(int i) {
        return this.part.LA(i);
    }

    @Override
    public int mark() {
        return this.part.mark();
    }

    @Override
    public void release(int marker) {
        this.part.release(marker);
    }

    @Override
    public int index() {
        return this.part.index() + this.offset;
    }

    @Override
    public void seek(int index) {
        this.part.seek(index - this.offset);
    }

    @Override
    public int size() {
        return this.part.size() + this.offset;
    }

    @NotNull
    @Override
    public String getSourceName() {
        return this.part.getSourceName();
    }
}
