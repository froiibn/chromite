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
package com.seizia.chromite.tools.transfer.stream;

import org.jkiss.code.NotNull;

/**
 * A value of rows read before that only the database has: a LOB that was not read, or only its beginning.
 *
 * 설계: 결과 표의 행을 내보낼 때 표가 가진 것은 {@code [XML]} 같은 화면의 글뿐이다. 그 글을 보통 문자열로 넘기면 SQL 형식이 값으로 쓰고, 서버는 그것을
 * 말없이 저장한다. 그래서 다른 형식으로 넘기고, SQL 형식은 값 대신 주석을 써서 그 문장이 실패하게 한다. 내보내기가 내용을 읽지 않는 것은 복사와
 * 같다: 읽기는 사용자의 세션을 쓰고, 읽은 내용은 표를 닫을 때까지 메모리나 임시 파일에 남는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1190, docs/chromite/swing-data-transfer.md "읽지 않은 값")
 *
 * @param text what the grid shows in place of the value
 */
public record UnreadValue(@NotNull String text) {

    /**
     * What an SQL statement has in place of the value: a comment, so the statement fails there. The text is that of the data:
     * it can't end the comment, and has no lines of its own, because SQL tools read some lines ("GO", "/") before the comments.
     */
    @NotNull
    public static String toSQLComment(@NotNull String typeName, @NotNull String text) {
        String comment = typeName + " value not read: " + text; //$NON-NLS-1$
        return "/* " + comment.replaceAll("\\R", " ").replace("/*", "/ *").replace("*/", "* /") + " */"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$
    }
}
