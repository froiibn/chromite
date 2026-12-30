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
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.List;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyledDocument;

/**
 * Appends text to the end of a text pane, many short texts in few document changes (EDT).
 *
 * 설계: 문서에 글을 한 번 넣을 때마다 그때까지의 모든 줄을 다시 배치한다. 문장마다 메시지를 하나씩 넣으면 문장이 많은 스크립트에서 넣는 일이
 * 문장보다 오래 걸려 화면이 멈춘다. 그래서 넣을 글을 모으고, EDT에 이미 줄 서 있던 일이 끝난 다음 한꺼번에 넣는다. 화면이 따라가는 동안에는
 * 글마다 바로 보이고, 밀리면 밀린 만큼 한 번에 넣는다.
 * <ul>
 *     <li>타이머를 쓰지 않는다. 기다리는 일이 EDT의 줄에만 있어서, 묻는 대화상자가 떠 있어도(대화상자도 그 줄을 처리한다) 앞 문장의 메시지가 보이고
 *     창을 닫은 뒤 남는 것이 없다.</li>
 *     <li>속성이 같은 이웃한 글은 하나로 잇는다. 속성(색, 오류 위치, 링크 단추)이 다르면 따로 넣는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성: 짧은 문장이 많은 스크립트에서 Messages와 Terminal이 화면을 멈추던 것 (작업 1052,
 *   docs/chromite/swing-frontend.md "Results / Messages")
 * - 2026-12-30 글의 줄바꿈을 {@code \n}으로 바꿔 넣음: 서버의 오류가 문장의 줄바꿈을 그대로 되풀이한다 (작업 1325,
 *   docs/chromite/swing-sql-editor-plus.md "줄바꿈")
 */
final class TextPaneAppender {

    private record Piece(@NotNull StringBuilder text, @NotNull AttributeSet attributes) {
    }

    private final JTextPane textPane;
    @Nullable
    private final Runnable afterWrite;
    // Not in the document yet; a write is queued while there are any
    private final List<Piece> pending = new ArrayList<>();
    private boolean writeQueued;

    /**
     * @param afterWrite runs after each document change this class made (EDT), or null
     */
    TextPaneAppender(@NotNull JTextPane textPane, @Nullable Runnable afterWrite) {
        this.textPane = textPane;
        this.afterWrite = afterWrite;
    }

    void append(@NotNull String message, @Nullable AttributeSet attributes) {
        // A server's error repeats a part of the statement with its line breaks; a CR stays in the document as a character
        String text = SqlFileContent.toEditorText(message);
        AttributeSet pieceAttributes = attributes == null ? SimpleAttributeSet.EMPTY : attributes;
        Piece last = pending.isEmpty() ? null : pending.getLast();
        if (last != null && last.attributes().isEqual(pieceAttributes)) {
            last.text().append(text);
        } else {
            pending.add(new Piece(new StringBuilder(text), pieceAttributes));
        }
        if (!writeQueued) {
            writeQueued = true;
            SwingUtilities.invokeLater(this::write);
        }
    }

    /**
     * Removes the pane's text and what was not written yet.
     */
    void clear() {
        pending.clear();
        textPane.setText("");
    }

    private void write() {
        writeQueued = false;
        if (pending.isEmpty()) {
            return;
        }
        StyledDocument document = textPane.getStyledDocument();
        try {
            for (Piece piece : pending) {
                document.insertString(document.getLength(), piece.text().toString(), piece.attributes());
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        } finally {
            pending.clear();
        }
        if (afterWrite != null) {
            afterWrite.run();
        }
    }
}
