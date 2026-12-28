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
package com.seizia.chromite.ext.postgresql.model.data;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.data.DBDCollection;
import com.seizia.chromite.model.data.DBDValueCloneable;
import com.seizia.chromite.model.data.DBDValueHandler;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 첫 번호가 1이 아닌 배열. 서버는 그 번호를 요소 앞에 쓴다: {@code [0:1]={a,b}}.
 * <p>
 * 설계: 요소만 가지면 저장할 때 번호가 1부터로 바뀌어 {@code v[0]}을 읽는 쿼리의 결과가 달라진다. 그래서 차원마다 첫 번호를 가진다. 끝 번호는
 * 가지지 않고 요소의 수로 쓴다: 대화상자에서 요소를 더하거나 지운 배열도 서버가 받는다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1063, docs/chromite/swing-data-transfer.md "PostgreSQL 값의 글")
 */
class PostgreBoundedCollection extends JDBCCollection {

    private static final Pattern BOUNDS = Pattern.compile("((?:\\[-?\\d+:-?\\d+])+)=(?=\\{)");
    private static final Pattern LOWER_BOUND = Pattern.compile("\\[(-?\\d+):");

    private final List<Integer> lowerBounds;

    PostgreBoundedCollection(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSDataType type,
        @NotNull DBDValueHandler valueHandler,
        @NotNull Object[] contents,
        @NotNull List<Integer> lowerBounds
    ) {
        super(monitor, type, valueHandler, contents);
        this.lowerBounds = lowerBounds;
    }

    /**
     * @return the length of the bounds that the text of an array starts with; 0 if it has none
     */
    static int getBoundsLength(@NotNull String text) {
        Matcher matcher = BOUNDS.matcher(text);
        return matcher.lookingAt() ? matcher.end() : 0;
    }

    @NotNull
    static List<Integer> parseLowerBounds(@NotNull String bounds) {
        List<Integer> lowerBounds = new ArrayList<>();
        for (Matcher matcher = LOWER_BOUND.matcher(bounds); matcher.find(); ) {
            lowerBounds.add(Integer.valueOf(matcher.group(1)));
        }
        return lowerBounds;
    }

    /**
     * The bounds of the elements it has now, as the server writes and reads them. The server takes none for an empty array.
     */
    @NotNull
    String getBounds() {
        StringBuilder bounds = new StringBuilder();
        Object dimension = this;
        for (int lowerBound : lowerBounds) {
            if (!(dimension instanceof DBDCollection collection) || collection.getItemCount() == 0) {
                return "";
            }
            bounds.append('[').append(lowerBound).append(':').append(lowerBound + collection.getItemCount() - 1).append(']');
            dimension = collection.getItem(0);
        }
        return bounds.append('=').toString();
    }

    @NotNull
    @Override
    public DBDValueCloneable cloneValue(@NotNull DBRProgressMonitor monitor) {
        return new PostgreBoundedCollection(
            monitor, getComponentType(), getComponentValueHandler(), (Object[]) getRawValue(), lowerBounds);
    }
}
