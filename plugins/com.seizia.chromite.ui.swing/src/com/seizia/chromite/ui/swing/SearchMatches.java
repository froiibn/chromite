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

import com.seizia.chromite.ui.swing.internal.CoreMessages;
import org.fife.ui.rsyntaxtextarea.RSyntaxUtilities;
import org.fife.ui.rtextarea.DocumentRange;
import org.fife.ui.rtextarea.RTextArea;
import org.fife.ui.rtextarea.SearchContext;
import org.fife.ui.rtextarea.SearchEngine;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.DefaultCaret;
import javax.swing.text.Document;

/**
 * 편집기 글에서 찾는 글과 일치하는 모든 곳: 개수, 표시, 다음 찾기, 바꾸기.
 *
 * 설계: RSyntaxTextArea의 "모두 표시"({@link SearchEngine#markAll})는 일치하는 곳마다 남은 글을 새로 복사하고, 표시마다 그 자리를 다시 계산해
 * 그린다. 그 일을 다음 찾기를 누를 때마다 다시 한다. 30,000곳이면 한 번에 1.6~1.9초, 한 줄에 3,000곳이면 4.8초가 걸렸다. 그래서
 * <ul>
 *     <li>글을 한 번만 훑어 모두 찾는다({@link #search}). 세기, 표시, 다음 찾기({@link #select}), 바꾸기({@link #replace}), 모두 바꾸기가 이것을 쓰므로 서로
 *     어긋나지 않는다.</li>
 *     <li>{@link #MAX_MARKS}, {@link #MAX_MARKS_IN_LINE}를 넘으면 표시하지 않는다. 개수는 모두 센 값이다.</li>
 *     <li>글과 찾는 조건이 같은 동안 결과를 편집기에 붙여 두고 다시 쓴다. 글이 바뀌면 문서가 알려 준다. 편집기에 붙이므로 편집기가 닫히면 함께 없어진다.</li>
 * </ul>
 *
 * 글은 언제나 전체로 찾는다. {@link SearchEngine}의 찾기와 바꾸기는 커서 뒤의 글을 새 글로 보고 찾아, {@code ^}가 줄 중간에도 맞고
 * {@code (?<=a)b}가 앞 글자를 보지 못하며, 빈 일치에서는 커서가 움직이지 않는다.
 *
 * 모두 바꾸기({@link #replaceAll})는 일치하는 곳을 먼저 모두 찾아 새 글을 만든 뒤 한꺼번에 넣는다. 바뀐 줄마다 한 번 고친다: 글 전체를 한 번에 바꾸면
 * 바뀌지 않은 줄의 책갈피, 접힘, 오류 표시와 {@link SqlDocument}가 기억한 줄바꿈을 잃고, 한 곳마다 고치면 긴 한 줄을 그때마다 다시 잰다.
 *
 * 변경 이력:
 * - 2027-01-02 최초 작성 (작업 1272, docs/chromite/swing-sql-editor-plus.md "많은 곳 찾기")
 * - 2027-01-02 {@link #replaceAll} (작업 1383, 같은 문서 "모두 바꾸기")
 * - 2027-01-02 다음 찾기, 이전 찾기, 바꾸기도 여기서 함. 정규식에 따라 모두 바꾸기와 다른 곳을 찾았다 (작업 1392, 같은 문서 "많은 곳 찾기")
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
        /**
         * @param matcher the match of a regular expression, null for a text
         */
        void accept(int start, int end, @Nullable Matcher matcher);
    }

    /**
     * What {@link #select(boolean)} found.
     */
    enum Selected {
        NONE,
        FOUND,
        // Past the end of the text, from the start again (or the other way round)
        WRAPPED
    }

    /**
     * The new text of a piece of the document: everything from the first to the last match in a line.
     */
    private static final class Edit {
        private final int start;
        private final StringBuilder text = new StringBuilder();
        private int end;
        private int lineEnd;
        // The column behind the text, counted only if tabs become spaces
        private int column;

        private Edit(int start, int lineEnd) {
            this.start = start;
            this.end = start;
            this.lineEnd = lineEnd;
        }
    }

    private final RTextArea textArea;
    private final Document document;
    private final SearchContext search;
    // The places to mark, in the order of the text; all of them are found again when the text changes
    private final List<DocumentRange> marks = new ArrayList<>();
    // Where the matches start and end, in the order of the text
    private int[] starts = new int[16];
    private int[] ends = new int[16];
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
        if (!matches.tooMany) {
            textArea.markAll(matches.marks);
        }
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
     * Selects the next or previous match from the selection, at the end of the text the first one again.
     */
    @NotNull
    Selected select(boolean forward) {
        int start = textArea.getSelectionStart();
        int end = textArea.getSelectionEnd();
        return select(forward, forward ? end : start, start == end);
    }

    /**
     * @param leaveEmpty true to go on from an empty match at the place
     */
    @NotNull
    private Selected select(boolean forward, int from, boolean leaveEmpty) {
        if (count == 0) {
            return Selected.NONE;
        }
        int match = forward ? getNext(from) : getNext(from + 1) - 1;
        if (leaveEmpty && match >= 0 && match < count && starts[match] == from && ends[match] == from) {
            match += forward ? 1 : -1;
        }
        if (!forward && match >= 0 && ends[match] > from) {
            match--;
        }
        boolean wrapped = match < 0 || match == count;
        if (wrapped) {
            match = forward ? 0 : count - 1;
        }
        // The dialog has the focus, and without it the editor wouldn't show the selection
        textArea.getCaret().setSelectionVisible(true);
        RSyntaxUtilities.selectAndPossiblyCenter(textArea, new DocumentRange(starts[match], ends[match]), true);
        return wrapped ? Selected.WRAPPED : Selected.FOUND;
    }

    /**
     * The first match that doesn't start before the place, or the count if there is none.
     */
    private int getNext(int from) {
        int found = Arrays.binarySearch(starts, 0, count, from);
        return found < 0 ? -found - 1 : found;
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
        search(text, search, (start, end, matcher) -> {
            if (count == starts.length) {
                starts = Arrays.copyOf(starts, count * 2);
                ends = Arrays.copyOf(ends, count * 2);
            }
            starts[count] = start;
            ends[count] = end;
            count++;
            if (tooMany || start == end) {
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
     * Replaces the selected match, or the next one if none is selected, and selects the one after it.
     *
     * @return false if there is no match
     * @throws java.util.regex.PatternSyntaxException if the search is not a valid regular expression
     * @throws IllegalArgumentException if the replacement is wrong for the regular expression; the text is as it was
     */
    static boolean replace(@NotNull RTextArea textArea, @NotNull SearchContext search) {
        SearchMatches matches = of(textArea, search);
        if (matches.count == 0) {
            return false;
        }
        int match = matches.getNext(textArea.getSelectionStart());
        int start = matches.starts[match == matches.count ? 0 : match];
        int end = matches.ends[match == matches.count ? 0 : match];
        String text = textArea.getText();
        String[] replacement = {search.getReplaceWith()};
        if (search.isRegularExpression()) {
            search(text, search, (from, to, matcher) -> {
                if (from == start) {
                    replacement[0] = getReplacement(matcher, search.getReplaceWith());
                }
            });
        }
        if (textArea.getTabsEmulated()) {
            int tabSize = textArea.getTabSize();
            int column = getColumn(0, text.substring(text.lastIndexOf('\n', start - 1) + 1, start), tabSize);
            replacement[0] = replaceTabs(replacement[0], column, tabSize);
        }
        textArea.beginAtomicEdit();
        try {
            textArea.replaceRange(replacement[0], start, end);
        } finally {
            textArea.endAtomicEdit();
        }
        int next = start + replacement[0].length();
        textArea.setCaretPosition(next);
        of(textArea, search).select(true, next, start == end);
        return true;
    }

    /**
     * Replaces every match in the text as it was, as one change for Undo. Nothing is replaced if the replacement is wrong
     * for the regular expression (a group it doesn't have).
     *
     * @return the number of matches
     * @throws java.util.regex.PatternSyntaxException if the search is not a valid regular expression
     * @throws IllegalArgumentException if the replacement is wrong for the regular expression
     */
    static int replaceAll(@NotNull RTextArea textArea, @NotNull SearchContext search) {
        clear(textArea);
        String text = textArea.getText();
        // As the editor does with a typed tab
        int tabSize = textArea.getTabsEmulated() ? textArea.getTabSize() : 0;
        List<Edit> edits = new ArrayList<>();
        int[] found = {0};
        search(text, search, (start, end, matcher) -> {
            found[0]++;
            Edit edit = edits.isEmpty() ? null : edits.getLast();
            if (edit != null && edit.lineEnd < edit.end) {
                edit.lineEnd = lineEnd(text, edit.end);
            }
            if (edit == null || edit.lineEnd < start) {
                edit = new Edit(start, lineEnd(text, start));
                edits.add(edit);
                append(edit, text.substring(text.lastIndexOf('\n', start - 1) + 1, start), tabSize);
                edit.text.setLength(0);
            } else {
                append(edit, text.substring(edit.end, start), tabSize);
            }
            String replacement = search.getReplaceWith();
            if (matcher != null) {
                replacement = getReplacement(matcher, replacement);
            }
            append(edit, tabSize > 0 ? replaceTabs(replacement, edit.column, tabSize) : replacement, tabSize);
            edit.end = end;
        });
        if (edits.isEmpty()) {
            return 0;
        }
        int shift = 0;
        // The caret scrolls to itself after every change, each time with a layout of all lines if they wrap. It waits in front
        // of the changes instead, a place that stays in the text.
        textArea.setCaretPosition(edits.getFirst().start);
        DefaultCaret caret = (DefaultCaret) textArea.getCaret();
        int updatePolicy = caret.getUpdatePolicy();
        caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        textArea.beginAtomicEdit();
        try {
            for (Edit edit : edits) {
                textArea.replaceRange(edit.text.toString(), edit.start + shift, edit.end + shift);
                shift += edit.text.length() - (edit.end - edit.start);
            }
        } finally {
            textArea.endAtomicEdit();
            caret.setUpdatePolicy(updatePolicy);
        }
        int end = edits.getLast().end + shift;
        RSyntaxUtilities.selectAndPossiblyCenter(textArea, new DocumentRange(end, end), true);
        return found[0];
    }

    /**
     * @throws IllegalArgumentException with the text for the user
     */
    @NotNull
    private static String getReplacement(@NotNull Matcher matcher, @NotNull String replacement) {
        try {
            return SearchEngine.getReplacementText(matcher, replacement);
        } catch (StringIndexOutOfBoundsException e) {
            throw new IllegalArgumentException(CoreMessages.find_replacement_unfinished, e);
        } catch (IndexOutOfBoundsException e) {
            throw new IllegalArgumentException(CoreMessages.find_replacement_no_group, e);
        }
    }

    private static int lineEnd(@NotNull String text, int from) {
        int end = text.indexOf('\n', from);
        return end < 0 ? text.length() : end;
    }

    private static void append(@NotNull Edit edit, @NotNull String text, int tabSize) {
        edit.text.append(text);
        if (tabSize > 0) {
            edit.column = getColumn(edit.column, text, tabSize);
        }
    }

    private static int getColumn(int column, @NotNull String text, int tabSize) {
        int at = column;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            at = c == '\n' ? 0 : c == '\t' ? at + tabSize - at % tabSize : at + 1;
        }
        return at;
    }

    @NotNull
    private static String replaceTabs(@NotNull String text, int column, int tabSize) {
        if (text.indexOf('\t') < 0) {
            return text;
        }
        StringBuilder result = new StringBuilder();
        int at = column;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\t') {
                int spaces = tabSize - at % tabSize;
                result.repeat(' ', spaces);
                at += spaces;
            } else {
                result.append(c);
                at = c == '\n' ? 0 : at + 1;
            }
        }
        return result.toString();
    }

    /**
     * Passes every match in the text as a whole to the consumer, from the start of the text. An empty match is one too.
     */
    private static void search(@NotNull String text, @NotNull SearchContext search, @NotNull MatchConsumer consumer) {
        if (search.isRegularExpression()) {
            String regex = search.getWholeWord() ? "\\b" + search.getSearchFor() + "\\b" : search.getSearchFor();
            Matcher matcher = Pattern.compile(regex, RSyntaxUtilities.getPatternFlags(search.getMatchCase(), Pattern.MULTILINE)).matcher(text);
            while (matcher.find()) {
                consumer.accept(matcher.start(), matcher.end(), matcher);
            }
            return;
        }
        String where = search.getMatchCase() ? text : toLowerCase(text);
        String what = search.getMatchCase() ? search.getSearchFor() : toLowerCase(search.getSearchFor());
        int next = 0;
        for (int start = where.indexOf(what); start >= 0; start = where.indexOf(what, next)) {
            next = start + 1;
            int end = start + what.length();
            if (!search.getWholeWord() || (start == 0 || !Character.isLetterOrDigit(where.charAt(start - 1)))
                && (end == where.length() || !Character.isLetterOrDigit(where.charAt(end)))) {
                consumer.accept(start, end, null);
                next = end;
            }
        }
    }

    /**
     * Letter by letter: {@link String#toLowerCase()} can change the length, so a place found in it isn't the place in the
     * text, and makes another letter of a sigma at the end of a word.
     */
    @NotNull
    private static String toLowerCase(@NotNull String text) {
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
