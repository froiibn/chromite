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

import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.Arrays;
import javax.swing.text.AttributeSet;
import javax.swing.undo.AbstractUndoableEdit;

/**
 * SQL 편집기의 문서. 글에는 줄바꿈을 {@code \n}으로만 두고, 들어온 글의 줄바꿈이 무엇이었는지는 따로 기억한다.
 *
 * 설계:
 * <ul>
 *     <li>문서에 CR을 두지 않는 것은 Swing과 RSyntaxTextArea가 {@code \n}만 줄바꿈으로 보기 때문이다(CR은 글자로 남아 캐럿, 열 번호, 찾기가 달라진다).
 *     실행하고 저장할 글은 {@link #getSentText}가 기억한 줄바꿈으로 만든다.</li>
 *     <li>창의 줄바꿈({@link #lineSeparator}) 하나와, 그것과 다른 줄바꿈의 자리만 둔다. 줄바꿈이 한 가지인 파일은 자리가 하나도 없어 크기와 관계없이
 *     더 드는 것이 없다. 입력하거나 붙여넣은 줄바꿈은 자리가 없으므로 창의 줄바꿈이 된다.</li>
 *     <li>자리는 글을 넣고 지울 때 함께 옮긴다. {@link javax.swing.text.Position}을 쓰지 않은 것은, 지운 줄바꿈의 Position이 지운 자리로 모여 그 뒤의
 *     다른 줄바꿈을 가리키기 때문이다. 지운 줄바꿈은 자리를 버리고, 그 편집에 되돌리기를 붙여({@link LineEndsEdit}) 되돌리면 글과 함께 돌아온다.
 *     버린 자리를 짐작해 다시 붙이지 않으므로 다른 줄에 붙는 일이 없다.</li>
 * </ul>
 * EDT에서만 쓴다.
 *
 * 변경 이력:
 * - 2026-12-30 최초 작성 (작업 1325, docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
final class SqlDocument extends RSyntaxDocument {

    private static final String[] KINDS = {"\n", "\r\n", "\r"}; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    private String lineSeparator = "\n"; //$NON-NLS-1$
    // The line breaks that are not lineSeparator: their offsets in ascending order, and indexes in KINDS
    private int[] offsets = {};
    private byte[] kinds = {};
    private int count;

    SqlDocument() {
        super(SyntaxConstants.SYNTAX_STYLE_NONE);
    }

    /**
     * Remembers the line breaks of the text this document was just set to.
     *
     * @param text          the same text with its own line breaks
     * @param lineSeparator the line break of text typed from now on
     */
    void setLineEnds(@NotNull String text, @NotNull String lineSeparator) {
        this.lineSeparator = lineSeparator;
        offsets = new int[16];
        kinds = new byte[16];
        count = 0;
        // CRLF is one character less in the document
        int shift = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\n' && c != '\r') {
                continue;
            }
            int offset = i - shift;
            int kind = 0;
            if (c == '\r') {
                kind = i + 1 < text.length() && text.charAt(i + 1) == '\n' ? 1 : 2;
                if (kind == 1) {
                    i++;
                    shift++;
                }
            }
            if (!KINDS[kind].equals(lineSeparator)) {
                if (count == offsets.length) {
                    offsets = Arrays.copyOf(offsets, count * 2);
                    kinds = Arrays.copyOf(kinds, count * 2);
                }
                offsets[count] = offset;
                kinds[count++] = (byte) kind;
            }
        }
    }

    /**
     * The line break of the lines typed in this window, before and from now on: a new query was saved.
     */
    void setLineSeparator(@NotNull String lineSeparator) {
        this.lineSeparator = lineSeparator;
    }

    /**
     * The text with the line breaks it has in its file, as it is executed and saved.
     *
     * @param text the document's text, or a text with the same line breaks at the same offsets (a column selection)
     */
    @NotNull
    SqlSentText getSentText(@NotNull String text) {
        if (count == 0 && lineSeparator.equals(KINDS[0])) {
            return new SqlSentText(text, new int[0], false);
        }
        StringBuilder sent = new StringBuilder(text.length() + text.length() / 16);
        int[] pairs = new int[256];
        int pairCount = 0;
        boolean single = false;
        // How many CR alone end the text so far
        int singles = 0;
        int from = 0;
        int next = 0;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            while (next < count && offsets[next] < i) {
                next++;
            }
            String lineEnd = next < count && offsets[next] == i ? KINDS[kinds[next]] : lineSeparator;
            if (from < i) {
                singles = 0;
            }
            sent.append(text, from, i);
            if (lineEnd.equals(KINDS[0])) {
                // The text between them was deleted: CR and LF would become one line break
                for (; singles > 0; singles--) {
                    sent.setCharAt(sent.length() - singles, '\n');
                }
            } else if (lineEnd.equals(KINDS[2])) {
                singles++;
                single = true;
            } else {
                singles = 0;
                if (pairCount == pairs.length) {
                    pairs = Arrays.copyOf(pairs, pairCount * 2);
                }
                pairs[pairCount++] = sent.length();
            }
            sent.append(lineEnd);
            from = i + 1;
        }
        sent.append(text, from, text.length());
        return new SqlSentText(sent.toString(), Arrays.copyOf(pairs, pairCount), single);
    }

    @Override
    protected void insertUpdate(DefaultDocumentEvent change, AttributeSet attributes) {
        super.insertUpdate(change, attributes);
        if (move(change.getOffset(), change.getLength())) {
            change.addEdit(new LineEndsEdit(change.getOffset(), change.getLength(), null, null));
        }
    }

    @Override
    protected void removeUpdate(DefaultDocumentEvent change) {
        super.removeUpdate(change);
        int start = find(change.getOffset());
        int end = find(change.getOffset() + change.getLength());
        if (start < count) {
            change.addEdit(new LineEndsEdit(change.getOffset(), change.getLength(),
                Arrays.copyOfRange(offsets, start, end), Arrays.copyOfRange(kinds, start, end)));
            remove(change.getOffset(), change.getLength(), start, end);
        }
    }

    /**
     * The index of the first remembered line break at the offset or after it.
     */
    private int find(int offset) {
        int index = Arrays.binarySearch(offsets, 0, count, offset);
        return index < 0 ? -index - 1 : index;
    }

    /**
     * @return whether there was a line break to move
     */
    private boolean move(int offset, int length) {
        int start = find(offset);
        for (int i = start; i < count; i++) {
            offsets[i] += length;
        }
        return start < count;
    }

    private void remove(int offset, int length, int start, int end) {
        System.arraycopy(offsets, end, offsets, start, count - end);
        System.arraycopy(kinds, end, kinds, start, count - end);
        count -= end - start;
        move(offset + length, -length);
    }

    private void restore(int offset, int length, @NotNull int[] removedOffsets, @NotNull byte[] removedKinds) {
        move(offset, length);
        int start = find(offset);
        int added = removedOffsets.length;
        int[] newOffsets = Arrays.copyOf(offsets, Math.max(offsets.length, count + added));
        byte[] newKinds = Arrays.copyOf(kinds, newOffsets.length);
        System.arraycopy(offsets, start, newOffsets, start + added, count - start);
        System.arraycopy(kinds, start, newKinds, start + added, count - start);
        System.arraycopy(removedOffsets, 0, newOffsets, start, added);
        System.arraycopy(removedKinds, 0, newKinds, start, added);
        offsets = newOffsets;
        kinds = newKinds;
        count += added;
    }

    /**
     * The remembered line breaks' part of an insertion (nothing removed) or a removal, undone and redone with it.
     */
    private final class LineEndsEdit extends AbstractUndoableEdit {
        private final int offset;
        private final int length;
        @Nullable
        private final int[] removedOffsets;
        @Nullable
        private final byte[] removedKinds;

        LineEndsEdit(int offset, int length, @Nullable int[] removedOffsets, @Nullable byte[] removedKinds) {
            this.offset = offset;
            this.length = length;
            this.removedOffsets = removedOffsets;
            this.removedKinds = removedKinds;
        }

        @Override
        public void undo() {
            super.undo();
            if (removedOffsets != null && removedKinds != null) {
                restore(offset, length, removedOffsets, removedKinds);
            } else {
                SqlDocument.this.remove(offset, length, find(offset), find(offset + length));
            }
        }

        @Override
        public void redo() {
            super.redo();
            if (removedOffsets != null) {
                SqlDocument.this.remove(offset, length, find(offset), find(offset + length));
            } else {
                move(offset, length);
            }
        }
    }
}
