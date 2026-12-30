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
package com.seizia.chromite.ui.swing;

import org.jkiss.code.NotNull;

import java.util.Arrays;

/**
 * 쿼리 창이 실행하고 저장하는 글({@link SqlDocument#getSentText}): 문서의 글과 줄바꿈만 다르다.
 *
 * 설계: 문장 나누기, 매개변수, 읽기 전용·위험한 문장 판단, 서버의 오류 자리는 모두 보내는 글 하나와 그 오프셋으로 한다. 그래야 문장의 글과 자리가
 * 어긋나지 않는다. 문서의 자리와는 두 곳에서만 바꾼다: 실행을 시작할 때 선택과 커서를 보내는 글로({@link #toSent}), 표시와 오류를 편집기에 보일 때
 * 문서로({@link #toEditor}). 둘이 어긋나는 것은 두 글자가 된 줄바꿈(CRLF)뿐이라 그 자리만 두고 이분 검색으로 센다.
 *
 * 변경 이력:
 * - 2026-12-30 최초 작성 (작업 1325, docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 *
 * @param text  the text with its line breaks
 * @param pairs the offsets of the CRLF line breaks in the text, ascending
 * @param single whether a line of the text ends with a CR alone, which only the editor counts as a line break
 */
record SqlSentText(@NotNull String text, @NotNull int[] pairs, boolean single) {

    /**
     * The place of an offset of the editor's document in this text.
     */
    int toSent(int offset) {
        // The document offset of the n-th CRLF is pairs[n] - n
        int low = 0;
        int high = pairs.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (pairs[middle] - middle < offset) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return offset + low;
    }

    /**
     * The place of an offset of this text in the editor's document.
     */
    int toEditor(int offset) {
        int index = Arrays.binarySearch(pairs, offset);
        return offset - (index < 0 ? -index - 1 : index);
    }

    /**
     * One-based line number of an offset, as the editor counts the lines.
     */
    int getLine(int offset) {
        int line = 1;
        for (int i = 0; i < Math.min(offset, text.length()); i++) {
            if (isLineEnd(text, i)) {
                line++;
            }
        }
        return line;
    }

    /**
     * One-based column of an offset in its line.
     */
    int getColumn(int offset) {
        int start = Math.min(offset, text.length());
        while (start > 0 && !isLineEnd(text, start - 1)) {
            start--;
        }
        return offset - start + 1;
    }

    /**
     * Whether a line of the editor ends with the character at the offset.
     */
    static boolean isLineEnd(@NotNull String text, int offset) {
        char c = text.charAt(offset);
        return c == '\n' || c == '\r' && (offset + 1 == text.length() || text.charAt(offset + 1) != '\n');
    }
}
