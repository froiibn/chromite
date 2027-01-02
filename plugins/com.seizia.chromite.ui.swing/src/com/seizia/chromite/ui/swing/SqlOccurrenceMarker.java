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

import com.seizia.chromite.Log;
import org.fife.ui.rsyntaxtextarea.OccurrenceMarker;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextAreaHighlighter;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rtextarea.DocumentRange;
import org.fife.ui.rtextarea.SmartHighlightPainter;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Marks the other occurrences of the name at the caret in any letter case.
 *
 * 설계: SWT 편집기는 같은 낱말을 대소문자 없이 찾았다({@code FindReplaceDocumentAdapter.find(..., caseSensitive=false, ...)}). SQL 이름과
 * 키워드는 대소문자를 가리지 않기 때문이다. RSyntaxTextArea의 기본 표시기({@code DefaultOccurrenceMarker})는 같은 종류·같은 글자의
 * 토큰만 표시하므로, 어느 토큰을 볼지와 어떤 종류를 표시할지는 기본 표시기에 맡기고 비교만 대소문자 없이 한다. 표시를 더하는
 * {@code RSyntaxTextAreaHighlighter.addMarkedOccurrenceHighlight}는 라이브러리 패키지 안에서만 부를 수 있어 리플렉션으로 부른다.
 * 그 메서드를 찾지 못하면(라이브러리 버전이 바뀐 경우) 기본 표시기로 돌아간다.
 *
 * 표시마다 화면의 자리를 줄의 처음부터 재므로 한 줄에 많으면 그 수의 제곱으로 느려진다. 그래서 한 줄에 찾기와 같은 수
 * ({@link SearchMatches#MAX_MARKS_IN_LINE})를 넘게 있으면 하나도 표시하지 않는다: 일부만 표시하면 나머지가 없는 것으로 보인다. 줄 수는 제한하지
 * 않는다. 30,000줄에 하나씩이면 0.1초다.
 *
 * 변경 이력:
 * - 2026-12-15 최초 작성 (작업 412, SWT 대조 B-S35, docs/chromite/swing-sql-editor-ergonomics.md "같은 낱말 강조")
 * - 2026-12-29 20만 자가 넘는 줄과 긴 낱말의 조각은 이름이 아니므로 강조하지 않음 ({@link LongLineTokenMaker}, 작업 1232, docs/chromite/swing-sql-editor-ergonomics.md "아주 긴 줄")
 * - 2027-01-02 한 줄에 200개를 넘게 있는 이름은 표시하지 않음. 한 줄에 3,000개면 커서를 놓을 때마다 창이 5.8초 멈췄다 (작업 1394, 같은 문서 "같은 이름 강조")
 */
final class SqlOccurrenceMarker implements OccurrenceMarker {

    private static final Log log = Log.getLog(SqlOccurrenceMarker.class);

    @Nullable
    private static final Method ADD_HIGHLIGHT = findAddHighlight();

    private final OccurrenceMarker base;

    SqlOccurrenceMarker(@NotNull OccurrenceMarker base) {
        this.base = base;
    }

    @Nullable
    private static Method findAddHighlight() {
        try {
            Method method = RSyntaxTextAreaHighlighter.class.getDeclaredMethod("addMarkedOccurrenceHighlight", //$NON-NLS-1$
                int.class, int.class, SmartHighlightPainter.class);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.debug("Occurrences are marked in the same letter case only", e);
            return null;
        }
    }

    @Override
    public Token getTokenToMark(RSyntaxTextArea textArea) {
        return base.getTokenToMark(textArea);
    }

    @Override
    public boolean isValidType(RSyntaxTextArea textArea, Token token) {
        return !LongLineTokenMaker.isPart(token) && base.isValidType(textArea, token);
    }

    @Override
    public void markOccurrences(RSyntaxDocument document, Token token, RSyntaxTextAreaHighlighter highlighter, SmartHighlightPainter painter) {
        Method addHighlight = ADD_HIGHLIGHT;
        if (addHighlight == null) {
            base.markOccurrences(document, token, highlighter, painter);
            return;
        }
        String lexeme = token.getLexeme();
        int type = token.getType();
        int lineCount = document.getDefaultRootElement().getElementCount();
        List<DocumentRange> ranges = new ArrayList<>();
        for (int line = 0; line < lineCount; line++) {
            int before = ranges.size();
            for (Token t = document.getTokenListForLine(line); t != null && t.isPaintable(); t = t.getNextToken()) {
                if (t.getType() == type && t.length() == lexeme.length() && !LongLineTokenMaker.isPart(t)
                    && t.getLexeme().equalsIgnoreCase(lexeme)) {
                    ranges.add(new DocumentRange(t.getOffset(), t.getEndOffset()));
                }
            }
            if (ranges.size() - before > SearchMatches.MAX_MARKS_IN_LINE) {
                return;
            }
        }
        try {
            for (DocumentRange range : ranges) {
                addHighlight.invoke(highlighter, range.getStartOffset(), range.getEndOffset(), painter);
            }
        } catch (ReflectiveOperationException e) {
            log.debug("Can't mark occurrences", e);
        }
    }
}
