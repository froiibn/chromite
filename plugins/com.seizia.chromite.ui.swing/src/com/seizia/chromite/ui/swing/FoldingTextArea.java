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

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.folding.Fold;
import org.fife.ui.rsyntaxtextarea.folding.FoldManager;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.BitSet;
import java.util.List;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;
import javax.swing.text.Document;

/**
 * A text area with folds and Undo that stays usable with a long text.
 * <p>
 * 설계: with line wrapping on, RSyntaxTextArea asks for every line whether it is hidden each time it lays the text out, and
 * its own fold manager looks for the line in all folds: lines times folds, minutes for a long JSON. {@link LineFoldManager}
 * collects the hidden lines once and keeps them until the text or a fold changes. The library's manager still makes the folds
 * and answers everything else. The views, the gutter and the caret ask {@link #getFoldManager}, so that one override is enough.
 * <p>
 * What a change is: the text ({@link DocumentListener}), a closed or opened fold ({@link #foldToggled}, called by the fold
 * itself), new folds ({@link FoldManager#PROPERTY_FOLDS_UPDATED}, also folding switched on or off) and another document or
 * syntax style, which drops the folds without that event. A view may ask while a change is still being reported: the length of
 * the text tells that, because every insertion and removal changes it.
 * <p>
 * Undo and Redo repeat every change of a step. The caret goes to each of them, and each time the text is laid out to find its
 * place: all lines if they wrap. Only the place of the last change is seen in the end, so the caret waits for it
 * ({@link #followLastChange}).
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1276, docs/chromite/swing-sql-editor-ergonomics.md "긴 글의 접기")
 * - 2027-01-02 실행 취소와 다시 실행에서 캐럿을 한 번만 옮김: 여러 줄을 한 번에 바꾼 뒤 취소하면 바꾼 곳마다 화면을 다시 재서 창이 몇 초씩 멈췄다
 *   (작업 1397, 같은 문서 "많은 줄의 실행 취소")
 */
class FoldingTextArea extends RSyntaxTextArea {

    // Made while the constructor of RSyntaxTextArea runs: an initializer here would drop it
    @Nullable
    private LineFoldManager foldManager;

    @Override
    public FoldManager getFoldManager() {
        if (foldManager == null && super.getFoldManager() != null) {
            foldManager = new LineFoldManager(this, super.getFoldManager());
        }
        return foldManager;
    }

    @Override
    public void foldToggled(Fold fold) {
        if (foldManager != null) {
            foldManager.foldsChanged();
        }
        super.foldToggled(fold);
    }

    @Override
    public void undoLastAction() {
        followLastChange(super::undoLastAction);
    }

    @Override
    public void redoLastAction() {
        followLastChange(super::redoLastAction);
    }

    /**
     * Runs Undo or Redo and moves the caret to where the caret itself goes for the last of its changes. It follows the first
     * change as always, so a step of one change is as it would be without this.
     */
    private void followLastChange(@NotNull Runnable action) {
        DefaultCaret caret = (DefaultCaret) getCaret();
        int updatePolicy = caret.getUpdatePolicy();
        int[] changes = {0};
        int[] place = {0};
        DocumentListener listener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed(e.getOffset() + e.getLength());
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed(e.getOffset());
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                // Attributes only
            }

            private void changed(int offset) {
                changes[0]++;
                if (changes[0] == 2) {
                    place[0] = caret.getDot();
                    // A place that stays in the text. The move to the last change then always tells the listeners
                    caret.setDot(0);
                    caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
                }
                if (changes[0] > 1) {
                    place[0] = getVisiblePlace(place[0], offset);
                }
            }
        };
        Document document = getDocument();
        document.addDocumentListener(listener);
        try {
            action.run();
        } finally {
            document.removeDocumentListener(listener);
            caret.setUpdatePolicy(updatePolicy);
            if (changes[0] > 1) {
                caret.setDot(place[0]);
            }
        }
    }

    /**
     * Where the library's caret goes instead of a place in a closed fold: to the line behind the fold on the way down, to the
     * line before it on the way up.
     */
    private int getVisiblePlace(int from, int to) {
        try {
            FoldManager folds = getFoldManager();
            int line = getLineOfOffset(to);
            if (from == to || !folds.isLineHidden(line)) {
                return to;
            }
            int step = to > from ? 1 : -1;
            do {
                line += step;
            } while (line >= 0 && line < getLineCount() && folds.isLineHidden(line));
            if (line == getLineCount()) {
                return from;
            }
            return line < 0 ? to : to > from ? getLineStartOffset(line) : getLineEndOffset(line) - 1;
        } catch (BadLocationException e) {
            return to;
        }
    }

    /**
     * EDT only.
     */
    private static final class LineFoldManager implements FoldManager {
        private final RSyntaxTextArea textArea;
        private final FoldManager library;
        /**
         * Null when they must be collected again. Empty while no fold is closed.
         */
        @Nullable
        private BitSet hiddenLines;
        private Document document;
        private int documentLength;

        LineFoldManager(@NotNull RSyntaxTextArea textArea, @NotNull FoldManager library) {
            this.textArea = textArea;
            this.library = library;
            library.addPropertyChangeListener(e -> foldsChanged());
            DocumentListener textListener = new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    foldsChanged();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    foldsChanged();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    // Attributes only
                }
            };
            textArea.getDocument().addDocumentListener(textListener);
            textArea.addPropertyChangeListener((PropertyChangeEvent e) -> {
                if ("document".equals(e.getPropertyName())) { //$NON-NLS-1$
                    if (e.getOldValue() instanceof Document old) {
                        old.removeDocumentListener(textListener);
                    }
                    if (e.getNewValue() instanceof Document current) {
                        current.addDocumentListener(textListener);
                    }
                    foldsChanged();
                } else if (RSyntaxTextArea.SYNTAX_STYLE_PROPERTY.equals(e.getPropertyName())) {
                    foldsChanged();
                }
            });
        }

        /**
         * The hidden lines may be others.
         */
        void foldsChanged() {
            hiddenLines = null;
        }

        @NotNull
        private BitSet getHiddenLines() {
            Document current = textArea.getDocument();
            BitSet lines = hiddenLines;
            if (lines == null || document != current || documentLength != current.getLength()) {
                lines = new BitSet();
                for (int i = 0; i < library.getFoldCount(); i++) {
                    addHiddenLines(library.getFold(i), lines);
                }
                hiddenLines = lines;
                document = current;
                documentLength = current.getLength();
            }
            return lines;
        }

        private static void addHiddenLines(@NotNull Fold fold, @NotNull BitSet lines) {
            if (fold.isCollapsed()) {
                // The first line stays. A fold just made may have no end yet
                int first = fold.getStartLine() + 1;
                int last = fold.getEndLine();
                if (last >= first) {
                    lines.set(first, last + 1);
                }
                return;
            }
            for (int i = 0; i < fold.getChildCount(); i++) {
                addHiddenLines(fold.getChild(i), lines);
            }
        }

        @Override
        public boolean isLineHidden(int line) {
            return getHiddenLines().get(line);
        }

        @Override
        public int getHiddenLineCount() {
            return getHiddenLines().isEmpty() ? 0 : library.getHiddenLineCount();
        }

        @Override
        public int getHiddenLineCountAbove(int line) {
            return getHiddenLineCountAbove(line, false);
        }

        @Override
        public int getHiddenLineCountAbove(int line, boolean physical) {
            return getHiddenLines().isEmpty() ? 0 : library.getHiddenLineCountAbove(line, physical);
        }

        @Override
        public int getVisibleLineAbove(int line) {
            return line <= 0 || line >= textArea.getLineCount() ? -1 : getHiddenLines().previousClearBit(line - 1);
        }

        @Override
        public int getVisibleLineBelow(int line) {
            int lineCount = textArea.getLineCount();
            if (line < 0 || line >= lineCount - 1) {
                return -1;
            }
            int below = getHiddenLines().nextClearBit(line + 1);
            return below >= lineCount ? -1 : below;
        }

        @Override
        public void clear() {
            library.clear();
            foldsChanged();
        }

        // The library's answers

        @Override
        public void addPropertyChangeListener(PropertyChangeListener listener) {
            library.addPropertyChangeListener(listener);
        }

        @Override
        public void removePropertyChangeListener(PropertyChangeListener listener) {
            library.removePropertyChangeListener(listener);
        }

        @Override
        public boolean ensureOffsetNotInClosedFold(int offset) {
            return library.ensureOffsetNotInClosedFold(offset);
        }

        @Override
        public Fold getDeepestFoldContaining(int offset) {
            return library.getDeepestFoldContaining(offset);
        }

        @Override
        public Fold getDeepestOpenFoldContaining(int offset) {
            return library.getDeepestOpenFoldContaining(offset);
        }

        @Override
        public Fold getFold(int index) {
            return library.getFold(index);
        }

        @Override
        public int getFoldCount() {
            return library.getFoldCount();
        }

        @Override
        public Fold getFoldForLine(int line) {
            return library.getFoldForLine(line);
        }

        @Override
        public int getLastVisibleLine() {
            return library.getLastVisibleLine();
        }

        @Override
        public boolean isCodeFoldingEnabled() {
            return library.isCodeFoldingEnabled();
        }

        @Override
        public boolean isCodeFoldingSupportedAndEnabled() {
            return library.isCodeFoldingSupportedAndEnabled();
        }

        @Override
        public boolean isFoldStartLine(int line) {
            return library.isFoldStartLine(line);
        }

        @Override
        public void reparse() {
            library.reparse();
        }

        @Override
        public void setCodeFoldingEnabled(boolean enabled) {
            library.setCodeFoldingEnabled(enabled);
        }

        @Override
        public void setFolds(List<Fold> folds) {
            library.setFolds(folds);
            foldsChanged();
        }
    }
}
