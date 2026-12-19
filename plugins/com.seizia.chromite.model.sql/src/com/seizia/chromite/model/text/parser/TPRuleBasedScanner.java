/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.model.text.parser;


import org.eclipse.core.runtime.Assert;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.sql.parser.rules.SQLDelimiterRule;

import java.util.Arrays;


/**
 * Rule based text scanner
 *
 * 설계: 규칙이 연 따옴표 본문({@link #enterQuotedBody}, PostgreSQL 달러 따옴표를 "코드 블록"으로 읽을 때)의 끝은 스캔 범위의 끝처럼 다룬다.
 * 본문 안의 토큰은 다른 규칙이 읽지만(본문을 코드로 보이기 위해), 본문 안에서는 아무것도 닫는 꼬리표를 넘지 못한다: 서버에서는 본문 안의
 * {@code --} 주석·문자열·낱말이 꼬리표를 감추지 못하고, 꼬리표가 어디에 있든 본문을 닫는다. 본문은 겹칠 수 있다(본문 안의 다른 꼬리표).
 *
 * 변경 이력:
 * - 2026-12-20 Chromite: 따옴표 본문 끝을 범위 끝처럼 다룸. {@code $$ SELECT 1; -- note $$}에서 줄 주석이 닫는 {@code $$}까지 읽어 뒤 문장이
 *   모두 한 문장으로 합쳐졌다(결함 522, docs/chromite/swing-query-commands.md "PostgreSQL 스크립트 나누기")
 */
public class TPRuleBasedScanner implements TPCharacterScanner, TPTokenScanner, TPEvalScanner {

    private static final Log log = Log.getLog(TPRuleBasedScanner.class);

    /**
     * Internal setting for the un-initialized column cache.
     */
    private static final int UNDEFINED = -1;
    /**
     * The list of rules of this scanner
     */
    private TPRule[] fRules;
    /**
     * The token to be returned by default if no rule fires
     */
    private TPToken fDefaultReturnToken;
    /**
     * The document to be scanned
     */
    private IDocument fDocument;
    /**
     * The cached legal line delimiters of the document
     */
    private char[][] fDelimiters;
    /**
     * The offset of the next character to be read
     */
    private int fOffset;
    /**
     * The end offset of the range to be scanned
     */
    private int fRangeEnd;
    /**
     * The offset of the last read token
     */
    private int fTokenOffset;
    /**
     * The cached column of the current scanner position
     */
    private int fColumn;
    private boolean evalMode;
    /**
     * End offsets of the quoted bodies the scan is in, innermost last: no token reads past the innermost one
     */
    private int[] quotedBodyEnds = new int[4];
    private int quotedBodyDepth;
    /**
     * The end of the quoted body the current token starts at (its closing tag), or -1
     */
    private int quotedBodyEndAt = -1;

    /**
     * Creates a new rule based scanner which does not have any rule.
     */
    public TPRuleBasedScanner() {
    }

    /**
     * Configures the scanner with the given sequence of rules.
     *
     * @param rules the sequence of rules controlling this scanner
     */
    public void setRules(TPRule[] rules) {
        if (rules != null) {
            fRules = new TPRule[rules.length];
            System.arraycopy(rules, 0, fRules, 0, rules.length);
        } else
            fRules = null;
    }

    /**
     * Configures the scanner's default return token. This is the token
     * which is returned when none of the rules fired and EOF has not been
     * reached.
     *
     * @param defaultReturnToken the default return token
     * @since 2.0
     */
    public void setDefaultReturnToken(TPToken defaultReturnToken) {
        Assert.isNotNull(defaultReturnToken.getData());
        fDefaultReturnToken = defaultReturnToken;
    }

    @Override
    public void setRange(final IDocument document, int offset, int length) {
        Assert.isLegal(document != null);
        final int documentLength = document.getLength();

        // Sometimes we have length longer than document length
        while (offset + length > documentLength) {
            length--;
        }
        checkRange(offset, length, documentLength);

        fDocument = document;
        fOffset = offset;
        fColumn = UNDEFINED;
        fRangeEnd = offset + length;
        quotedBodyDepth = 0;
        quotedBodyEndAt = -1;

        String[] delimiters = fDocument.getLegalLineDelimiters();
        fDelimiters = new char[delimiters.length][];
        for (int i = 0; i < delimiters.length; i++)
            fDelimiters[i] = delimiters[i].toCharArray();

        if (fDefaultReturnToken == null)
            fDefaultReturnToken = TPTokenAbstract.UNDEFINED;
    }

    /**
     * Checks that the given range is valid.
     * See https://bugs.eclipse.org/bugs/show_bug.cgi?id=69292
     *
     * @param offset         the offset of the document range to scan
     * @param length         the length of the document range to scan
     * @param documentLength the document's length
     * @since 3.3
     */
    private void checkRange(int offset, int length, int documentLength) {
        Assert.isLegal(offset > -1);
        Assert.isLegal(length > -1);
        Assert.isLegal(offset + length <= documentLength);
    }

    @Override
    public int getTokenOffset() {
        return fTokenOffset;
    }

    @Override
    public int getTokenLength() {
        int end = getScanEnd();
        if (fOffset < end)
            return fOffset - getTokenOffset();
        return end - getTokenOffset();
    }

    /**
     * Returns offset of the next token or the end offset of the range to be scanned
     */
    public int getTokenEndOffset() {
        return Math.min(fOffset, getScanEnd());
    }

    /**
     * The end of what a token may read: the end of the innermost quoted body the scan is in, else of the range
     */
    private int getScanEnd() {
        return quotedBodyDepth > 0 ? quotedBodyEnds[quotedBodyDepth - 1] : fRangeEnd;
    }

    /**
     * Called by a rule that has just read the opening tag of a quoted body whose closing tag starts {@code length}
     * characters on: until the scan gets there, no token reads past it.
     */
    public void enterQuotedBody(int length) {
        if (quotedBodyDepth == quotedBodyEnds.length) {
            quotedBodyEnds = Arrays.copyOf(quotedBodyEnds, quotedBodyDepth * 2);
        }
        quotedBodyEnds[quotedBodyDepth++] = fOffset + length;
    }

    /**
     * Whether the scan is in a quoted body: the end of what a rule may read is the end of that body.
     */
    public boolean isInQuotedBody() {
        return quotedBodyDepth > 0;
    }

    /**
     * Whether the current token starts at the end of a quoted body: the rule that opened it reads its closing tag here.
     */
    public boolean isQuotedBodyEnd() {
        return fTokenOffset == quotedBodyEndAt;
    }

    @Override
    public int getColumn() {
        if (fColumn == UNDEFINED) {
            try {
                int line = fDocument.getLineOfOffset(fOffset);
                int start = fDocument.getLineOffset(line);

                fColumn = fOffset - start;
            } catch (BadLocationException ex) {
            }
        }
        return fColumn;
    }

    @Override
    public int getOffset() {
        return fOffset;
    }

    public boolean isRangeEndAtLineEnd() {
        if (fRangeEnd >= fDocument.getLength()) {
            return true;
        }
        try {
            char ch = fDocument.getChar(fRangeEnd);
            return ch == '\r' || ch == '\n';
        } catch (BadLocationException e) {
            return false;
        }
    }

    @Override
    public char[][] getLegalLineDelimiters() {
        return fDelimiters;
    }

    @Override
    public TPToken nextToken() {

        quotedBodyEndAt = -1;
        if (quotedBodyDepth > 0 && fOffset >= quotedBodyEnds[quotedBodyDepth - 1]) {
            // The scan reached the closing tag of the innermost quoted body (a rule that stopped at its end may have read
            // one character past it, as at the end of the range): the next token is that tag
            fOffset = quotedBodyEnds[--quotedBodyDepth];
            quotedBodyEndAt = fOffset;
        }
        fTokenOffset = fOffset;
        fColumn = UNDEFINED;

        if (fRules != null) {
            for (TPRule fRule : fRules) {
                int offset = fOffset;
                TPToken token = (fRule.evaluate(this));
                if (!token.isUndefined()) {
                    return token;
                } else if (fOffset != offset) {
                    log.debug("Text parser rule inconsistency: "
                            + "rule failed and the scanned should have been fallbacked, "
                            + "but the current offset is different after attempt to evaluate " + fRule);
                    fOffset = offset;
                }
            }
        }

        if (read() == EOF)
            return TPTokenAbstract.EOF;
        return fDefaultReturnToken;
    }

    @Override
    public int read() {

        try {

            if (fOffset < getScanEnd()) {
                try {
                    return fDocument.getChar(fOffset);
                } catch (BadLocationException e) {
                }
            }

            return EOF;

        } finally {
            ++fOffset;
            fColumn = UNDEFINED;
        }
    }

    @Override
    public void unread() {
        --fOffset;
        fColumn = UNDEFINED;
    }

    //////////////////////////////////////////////////////
    // Eval

    @Override
    public boolean isEvalMode() {
        return evalMode;
    }

    public void startEval() {
        this.evalMode = true;
    }

    public void endEval() {
        this.evalMode = false;
        if (fRules != null) {
            for (TPRule rule : fRules) {
                if (rule instanceof SQLDelimiterRule) {
                    ((SQLDelimiterRule) rule).changeDelimiter(null);
                }
            }
        }
    }

}


