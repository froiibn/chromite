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

import org.fife.ui.rsyntaxtextarea.RSyntaxUtilities;
import org.fife.ui.rtextarea.DocumentRange;
import org.fife.ui.rtextarea.RTextArea;
import org.fife.ui.rtextarea.SearchContext;
import org.fife.ui.rtextarea.SearchEngine;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;

/**
 * 편집기 글에서 찾는 글과 일치하는 모든 곳: 개수와 표시.
 *
 * 설계: RSyntaxTextArea의 "모두 표시"({@link SearchEngine#markAll})는 일치하는 곳마다 남은 글을 새로 복사하고, 표시마다 그 자리를 다시 계산해
 * 그린다. 그 일을 다음 찾기를 누를 때마다 다시 한다. 30,000곳이면 한 번에 1.6~1.9초, 한 줄에 3,000곳이면 4.8초가 걸렸다. 그래서
 * <ul>
 *     <li>글을 한 번만 훑어 센다({@link #search}). 일치하는 곳은 {@link SearchEngine}이 찾는 곳과 같다.</li>
 *     <li>{@link #MAX_MARKS}, {@link #MAX_MARKS_IN_LINE}를 넘으면 표시하지 않는다. 개수는 모두 센 값이다.</li>
 *     <li>글과 찾는 조건이 같은 동안 결과를 편집기에 붙여 두고 다시 쓴다. 글이 바뀌면 문서가 알려 준다. 편집기에 붙이므로 편집기가 닫히면 함께 없어진다.
 *     표시는 찾을 때마다 다시 한다({@link #mark}): 라이브러리가 찾을 때마다 지운다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1272, docs/chromite/swing-sql-editor-plus.md "많은 곳 찾기")
 */
final class SearchMatches implements DocumentListener {

    /**
     * Each mark costs a look for its place on the screen. A find took 7 ms with 1,000 marks, 37 ms with 3,000, 280 ms with
     * 10,000 and 1.6 s with 30,000.
     */
    static final int MAX_MARKS = 1_000;
    /**
     * In one line the place of a mark is measured from the start of the line, by every mark and every paint. 500 marks took
     * 0.14 s for a find and 42 ms for a paint, 1,000 took 0.45 s and 0.15 s, 3,000 took 4.8 s and 1.6 s.
     */
    static final int MAX_MARKS_IN_LINE = 200;

    private static final Object PROPERTY = SearchMatches.class;

    /**
     * Receives each match in the order of the text.
     */
    @FunctionalInterface
    interface MatchConsumer {
        void accept(int start, int end);
    }

    private final RTextArea textArea;
    private final Document document;
    private final SearchContext search;
    // The places to mark, in the order of the text; all of them are found again when the text changes
    private final List<DocumentRange> marks = new ArrayList<>();
    private int count;
    private boolean tooMany;

    private SearchMatches(@NotNull RTextArea textArea, @NotNull SearchContext search) {
        this.textArea = textArea;
        this.document = textArea.getDocument();
        this.search = search;
    }

    /**
     * The matches of a search in the editor's present text.
     *
     * @throws java.util.regex.PatternSyntaxException if the search is not a valid regular expression
     */
    @NotNull
    static SearchMatches of(@NotNull RTextArea textArea, @NotNull SearchContext search) {
        if (textArea.getClientProperty(PROPERTY) instanceof SearchMatches known && known.isFor(search)) {
            return known;
        }
        clear(textArea);
        SearchMatches matches = new SearchMatches(textArea, search.clone());
        matches.find(textArea.getText());
        matches.document.addDocumentListener(matches);
        textArea.putClientProperty(PROPERTY, matches);
        return matches;
    }

    /**
     * Removes the marks and forgets the matches.
     */
    static void clear(@NotNull RTextArea textArea) {
        if (textArea.getClientProperty(PROPERTY) instanceof SearchMatches known) {
            known.forget();
        }
        textArea.clearMarkAllHighlights();
    }

    /**
     * The marks stay and move with the text until the next search, as the library's do.
     */
    private void forget() {
        document.removeDocumentListener(this);
        textArea.putClientProperty(PROPERTY, null);
    }

    /**
     * Marks the matches unless they are too many. Each {@link SearchEngine#find} removes the marks: this comes after it.
     */
    void mark() {
        textArea.clearMarkAllHighlights();
        if (!tooMany) {
            textArea.markAll(marks);
        }
    }

    int getCount() {
        return count;
    }

    boolean isTooMany() {
        return tooMany;
    }

    private boolean isFor(@NotNull SearchContext other) {
        return document == textArea.getDocument()
            && search.getSearchFor().equals(other.getSearchFor())
            && search.getMatchCase() == other.getMatchCase()
            && search.getWholeWord() == other.getWholeWord()
            && search.isRegularExpression() == other.isRegularExpression();
    }

    private void find(@NotNull String text) {
        int[] line = {-1, 0};
        search(text, search, (start, end) -> {
            count++;
            if (tooMany) {
                return;
            }
            if (start > line[0]) {
                int lineEnd = text.indexOf('\n', start);
                line[0] = lineEnd < 0 ? text.length() : lineEnd;
                line[1] = 0;
            }
            if (marks.size() == MAX_MARKS || ++line[1] > MAX_MARKS_IN_LINE) {
                tooMany = true;
                marks.clear();
            } else {
                marks.add(new DocumentRange(start, end));
            }
        });
    }

    /**
     * Passes every match to the consumer. A match is what {@link SearchEngine#find} selects when it goes on from the end of
     * the match before: it takes the rest of the text as a text of its own. So the rest begins with a word boundary and a
     * line start for a regular expression, and an empty match is skipped.
     */
    static void search(@NotNull String text, @NotNull SearchContext search, @NotNull MatchConsumer consumer) {
        if (search.isRegularExpression()) {
            String regex = search.getWholeWord() ? "\\b" + search.getSearchFor() + "\\b" : search.getSearchFor();
            Matcher matcher = Pattern.compile(regex, RSyntaxUtilities.getPatternFlags(search.getMatchCase(), Pattern.MULTILINE)).matcher(text);
            int from = 0;
            while (from <= text.length() && matcher.region(from, text.length()).find()) {
                if (matcher.end() > matcher.start()) {
                    consumer.accept(matcher.start(), matcher.end());
                    from = matcher.end();
                } else {
                    from = matcher.end() + 1;
                }
            }
            return;
        }
        String where = search.getMatchCase() ? text : toLowerCase(text);
        String what = search.getMatchCase() ? search.getSearchFor() : toLowerCase(search.getSearchFor());
        int from = 0;
        int next = 0;
        for (int start = where.indexOf(what); start >= 0; start = where.indexOf(what, next)) {
            next = start + 1;
            int end = start + what.length();
            if (!search.getWholeWord() || (start == from || !Character.isLetterOrDigit(where.charAt(start - 1)))
                && (end == where.length() || !Character.isLetterOrDigit(where.charAt(end)))) {
                consumer.accept(start, end);
                from = end;
                next = end;
            }
        }
    }

    /**
     * {@link String#toLowerCase()} without a change of the length: a place found in it is the place in the text.
     */
    @NotNull
    private static String toLowerCase(@NotNull String text) {
        String lower = text.toLowerCase(Locale.getDefault());
        if (lower.length() == text.length()) {
            return lower;
        }
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            chars[i] = Character.toLowerCase(chars[i]);
        }
        return new String(chars);
    }

    @Override
    public void insertUpdate(DocumentEvent e) {
        forget();
    }

    @Override
    public void removeUpdate(DocumentEvent e) {
        forget();
    }

    @Override
    public void changedUpdate(DocumentEvent e) {
        // Colors, not the text
    }
}
