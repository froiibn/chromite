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

import org.fife.ui.rsyntaxtextarea.OccurrenceMarker;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.TokenImpl;
import org.fife.ui.rsyntaxtextarea.TokenMaker;
import org.fife.ui.rsyntaxtextarea.TokenMakerFactory;
import org.fife.ui.rsyntaxtextarea.TokenTypes;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.Action;
import javax.swing.text.BadLocationException;
import javax.swing.text.Segment;

/**
 * Keeps a text area usable with a very long line.
 *
 * 설계: RSyntaxTextArea는 한 줄의 토큰을 한꺼번에 만들어 그리고 잰다. 두 가지가 길이의 제곱으로 는다. 줄바꿈 모드에서 토큰 하나를 나누는 일(공백 없는 20만 자에 40초 넘게)과,
 * 토큰 목록을 조금씩 늘리며 복사하는 일(줄바꿈과 상관없이 50만 자의 {@code INSERT} 한 줄에 40초 넘게)이다. 그래서 긴 줄은 {@link #PIECE_LENGTH}자 토큰으로 나눠 준다.
 * 글, 줄바꿈, 편집, 저장은 그대로이고 {@link #MAX_LINE_LENGTH}자가 넘는 줄만 구문 색을 잃는다.
 * <p>
 * 나눈 토큰에는 문자열과 주석의 구별이 없다. 토큰으로 SQL을 읽는 기능(접기, 개요, 서식 없는 복사, 따옴표 넣기, Ctrl+클릭)은 {@link #getTokens}와 {@link #getTokenAt}으로
 * 진짜 토큰을 얻는다. 진짜 토큰은 줄을 {@link #WINDOW_LENGTH}자씩 읽어 만들므로 걸리는 시간이 줄 길이에 비례한다. 줄 끝에서 열린 문자열과 주석도 같은 방법으로 찾아 다음 줄에 넘긴다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1232, docs/chromite/swing-sql-editor-ergonomics.md "아주 긴 줄")
 */
final class LongLineTokenMaker implements TokenMaker {

    /**
     * Longer lines are not tokenized for display. A line of 200,000 characters of JSON or SQL takes 0.6 s to show the first
     * time, one of 300,000 takes 10 s.
     */
    static final int MAX_LINE_LENGTH = 200_000;
    /**
     * A longer token is shown in pieces, in its color. Wrapping one of 100,000 characters takes 2.5 s. A click measures a token
     * from its start to every character: with emoji in it this took over 10 s in one of 6,000 characters.
     */
    static final int MAX_TOKEN_LENGTH = 1_000;
    /**
     * Characters of a piece. Lines of 1,000,000 characters are shown equally fast with 64 and 256, a click at their end takes
     * 0.07 s with 64 and 0.2 s with 256.
     */
    static final int PIECE_LENGTH = 64;
    // Read at once to find the real tokens of a long line
    private static final int WINDOW_LENGTH = 20_000;

    private final TokenMaker maker;

    LongLineTokenMaker(@NotNull TokenMaker maker) {
        this.maker = maker;
    }

    /**
     * Makes a text area with the library's own token makers show long lines in pieces.
     */
    static void install(@NotNull RSyntaxTextArea textArea) {
        RSyntaxDocument document = (RSyntaxDocument) textArea.getDocument();
        document.setTokenMakerFactory(new Factory(TokenMakerFactory.getDefaultInstance()));
        document.setSyntaxStyle(textArea.getSyntaxEditingStyle());
    }

    /**
     * The tokens of a line as SQL is read, also of a line that is shown in pieces.
     */
    @NotNull
    static List<Token> getTokens(@NotNull RSyntaxTextArea textArea, int line) {
        List<Token> tokens = new ArrayList<>();
        Token first = textArea.getTokenListForLine(line);
        if (first instanceof Piece piece) {
            piece.line.read(tokens::add);
            return tokens;
        }
        for (Token token = first; token != null && token.isPaintable(); token = token.getNextToken()) {
            tokens.add(token);
        }
        return tokens;
    }

    /**
     * The token of {@link #getTokens} with the character at an offset, null at a line end.
     */
    @Nullable
    static Token getTokenAt(@NotNull RSyntaxTextArea textArea, int offset) {
        int line;
        try {
            line = textArea.getLineOfOffset(offset);
        } catch (BadLocationException e) {
            return null;
        }
        if (!(textArea.getTokenListForLine(line) instanceof Piece piece)) {
            return textArea.modelToToken(offset);
        }
        Token[] result = new Token[1];
        piece.line.read(token -> {
            if (token.containsPosition(offset)) {
                result[0] = token;
            }
        });
        return result[0];
    }

    /**
     * Whether a token is a part of a longer one, or of a line that is not tokenized: its text and type are not those of a word.
     */
    static boolean isPart(@Nullable Token token) {
        return token instanceof Piece piece && !piece.whole;
    }

    @Override
    public Token getTokenList(Segment text, int initialTokenType, int startOffset) {
        Line line = new Line(maker, text.array, text.offset, text.count, initialTokenType, startOffset);
        PieceList pieces = new PieceList(line);
        if (text.count > MAX_LINE_LENGTH) {
            pieces.addPieces(text.offset, text.offset + text.count, startOffset, TokenTypes.IDENTIFIER, 0, false);
            return pieces.close(TokenTypes.NULL);
        }
        Token first = maker.getTokenList(text, initialTokenType, startOffset);
        if (text.count <= MAX_TOKEN_LENGTH || !hasLongToken(first)) {
            return first;
        }
        Token token = first;
        for (; token != null && token.isPaintable(); token = token.getNextToken()) {
            int start = token.getTextOffset();
            if (token.length() > MAX_TOKEN_LENGTH) {
                pieces.addPieces(start, start + token.length(), token.getOffset(), token.getType(), token.getLanguageIndex(),
                    token.isHyperlink());
            } else {
                pieces.add(new Piece(line, start, start + token.length(), token.getOffset(), token.getType(), token.getLanguageIndex(),
                    token.isHyperlink(), true));
            }
        }
        return pieces.close(token == null ? null : token.getType());
    }

    private static boolean hasLongToken(@Nullable Token first) {
        for (Token token = first; token != null && token.isPaintable(); token = token.getNextToken()) {
            if (token.length() > MAX_TOKEN_LENGTH) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int getLastTokenTypeOnLine(Segment text, int initialTokenType) {
        if (text.count <= MAX_LINE_LENGTH) {
            return maker.getLastTokenTypeOnLine(text, initialTokenType);
        }
        return new Line(maker, text.array, text.offset, text.count, initialTokenType, 0).read(token -> {
        });
    }

    @Override
    public void addNullToken() {
        maker.addNullToken();
    }

    @Override
    public void addToken(char[] array, int start, int end, int tokenType, int startOffset) {
        maker.addToken(array, start, end, tokenType, startOffset);
    }

    @Override
    public int getClosestStandardTokenTypeForInternalType(int type) {
        return maker.getClosestStandardTokenTypeForInternalType(type);
    }

    @Override
    public boolean getCurlyBracesDenoteCodeBlocks(int languageIndex) {
        return maker.getCurlyBracesDenoteCodeBlocks(languageIndex);
    }

    @Override
    public String[] getLineCommentStartAndEnd(int languageIndex) {
        return maker.getLineCommentStartAndEnd(languageIndex);
    }

    @Override
    public Action getInsertBreakAction() {
        return maker.getInsertBreakAction();
    }

    @Override
    public boolean getMarkOccurrencesOfTokenType(int type) {
        return maker.getMarkOccurrencesOfTokenType(type);
    }

    @Override
    public OccurrenceMarker getOccurrenceMarker() {
        return maker.getOccurrenceMarker();
    }

    @Override
    public boolean getShouldIndentNextLineAfter(Token token) {
        return maker.getShouldIndentNextLineAfter(token);
    }

    @Override
    public boolean isIdentifierChar(int languageIndex, char c) {
        return maker.isIdentifierChar(languageIndex, c);
    }

    @Override
    public String getBracketPairs() {
        return maker.getBracketPairs();
    }

    @Override
    public boolean isMarkupLanguage() {
        return maker.isMarkupLanguage();
    }

    /**
     * Wraps the token makers of another factory.
     */
    static final class Factory extends TokenMakerFactory {
        private final TokenMakerFactory factory;

        Factory(@NotNull TokenMakerFactory factory) {
            this.factory = factory;
        }

        @Override
        protected TokenMaker getTokenMakerImpl(String key) {
            // Never null: the library's plain text for an unknown key
            return new LongLineTokenMaker(factory.getTokenMaker(key));
        }

        @Override
        public Set<String> keySet() {
            return factory.keySet();
        }
    }

    /**
     * A token of a line shown in pieces: a whole one, or a part of a long one or of a line that is not tokenized.
     */
    private static final class Piece extends TokenImpl {
        private final Line line;
        private final boolean whole;

        Piece(@NotNull Line line, int start, int end, int offset, int type, int languageIndex, boolean hyperlink, boolean whole) {
            super(line.array, start, end - 1, offset, type, languageIndex);
            this.line = line;
            this.whole = whole;
            setHyperlink(hyperlink);
        }
    }

    private static final class PieceList {
        private final Line line;
        @Nullable
        private Token first;
        @Nullable
        private TokenImpl last;

        PieceList(@NotNull Line line) {
            this.line = line;
        }

        void addPieces(int start, int end, int offset, int type, int languageIndex, boolean hyperlink) {
            for (int from = start; from < end; ) {
                int to = findPieceEnd(line.array, from, end);
                add(new Piece(line, from, to, offset + from - start, type, languageIndex, hyperlink, false));
                from = to;
            }
        }

        void add(@NotNull TokenImpl token) {
            if (last == null) {
                first = token;
            } else {
                last.setNextToken(token);
            }
            last = token;
        }

        /**
         * @param endType the type of the token after the text, which tells the state of the next line; null for none
         */
        @Nullable
        Token close(@Nullable Integer endType) {
            if (endType != null) {
                TokenImpl end = new TokenImpl();
                end.setType(endType);
                add(end);
            }
            return first;
        }
    }

    /**
     * The end of a piece: after white space if there is some in its second half, because letters that join (Arabic) are drawn
     * joined only within a token, else between two characters as the user sees them.
     */
    private static int findPieceEnd(@NotNull char[] array, int start, int end) {
        int limit = start + PIECE_LENGTH;
        if (limit >= end) {
            return end;
        }
        for (int i = limit; i > start + PIECE_LENGTH / 2; i--) {
            if (array[i - 1] == ' ') {
                return i;
            }
        }
        // Below the combining marks every character stands alone
        if (array[limit - 1] < '\u0300' && array[limit] < '\u0300') {
            return limit;
        }
        BreakIterator characters = BreakIterator.getCharacterInstance();
        characters.setText(new String(array, start, Math.min(end, limit + PIECE_LENGTH) - start));
        int boundary = characters.isBoundary(PIECE_LENGTH) ? PIECE_LENGTH : characters.preceding(PIECE_LENGTH);
        return boundary > 0 ? start + boundary : limit;
    }

    /**
     * A line and the state at its start.
     */
    private record Line(@NotNull TokenMaker maker, @NotNull char[] array, int start, int length, int initialTokenType, int startOffset) {

        /**
         * Reads the tokens in windows. A window ends after white space or a comma, so its last token is that one and the next
         * window starts with code. If not, the end is inside of another token: it is read again with the next window, or, where the
         * token maker can go on in it (an open string or block comment), the two parts are joined.
         *
         * @return the type of the last token, which is the state of the next line
         */
        int read(@NotNull Consumer<Token> consumer) {
            int end = start + length;
            int state = initialTokenType;
            int from = start;
            int windowLength = WINDOW_LENGTH;
            TokenImpl open = null;
            while (true) {
                int to = findWindowEnd(from, windowLength, end);
                List<TokenImpl> tokens = new ArrayList<>();
                int lastType = TokenTypes.NULL;
                for (Token token = maker.getTokenList(new Segment(array, from, to - from), state, startOffset + from - start);
                     token != null; token = token.getNextToken()) {
                    lastType = token.getType();
                    if (token.isPaintable()) {
                        tokens.add(new TokenImpl(token));
                    }
                }
                boolean joined = false;
                if (open != null) {
                    TokenImpl first = tokens.isEmpty() ? null : tokens.getFirst();
                    if (first != null && first.getType() == open.getType() && !first.isHyperlink() && !open.isHyperlink()) {
                        tokens.set(0, join(open, first.getTextOffset() + first.length()));
                        joined = true;
                    } else {
                        consumer.accept(open);
                    }
                    open = null;
                }
                TokenImpl last = tokens.isEmpty() ? null : tokens.getLast();
                if (to < end && last != null) {
                    if (last.getType() == TokenTypes.COMMENT_EOL) {
                        // It goes on to the end of the line
                        tokens.set(tokens.size() - 1, join(last, end));
                        to = end;
                        lastType = TokenTypes.NULL;
                    } else if (lastType != TokenTypes.NULL) {
                        open = tokens.removeLast();
                    } else if (!last.isWhitespace() && !last.isSingleChar(',') && !(joined && tokens.size() == 1)) {
                        if (last.getTextOffset() == from) {
                            windowLength *= 2;
                            continue;
                        }
                        tokens.removeLast();
                        to = last.getTextOffset();
                    }
                }
                tokens.forEach(consumer);
                if (to == end) {
                    return lastType;
                }
                state = lastType;
                from = to;
                windowLength = WINDOW_LENGTH;
            }
        }

        @NotNull
        private TokenImpl join(@NotNull Token token, int end) {
            return new TokenImpl(array, token.getTextOffset(), end - 1, token.getOffset(), token.getType(), token.getLanguageIndex());
        }

        private int findWindowEnd(int from, int windowLength, int end) {
            int limit = from + windowLength;
            if (limit >= end) {
                return end;
            }
            for (int i = limit; i > from + windowLength / 2; i--) {
                char c = array[i - 1];
                // White space is one token
                if ((c == ',' || Character.isWhitespace(c)) && !Character.isWhitespace(array[i])) {
                    return i;
                }
            }
            // Not inside of a character, a doubled quote or the end of a comment
            while (limit < end && (Character.isLowSurrogate(array[limit]) || Character.isWhitespace(array[limit])
                || "'\"`*/-\\".indexOf(array[limit - 1]) >= 0)) {
                limit++;
            }
            return limit;
        }
    }
}
