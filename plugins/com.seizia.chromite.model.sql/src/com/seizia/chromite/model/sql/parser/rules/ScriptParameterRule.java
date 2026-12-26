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
package com.seizia.chromite.model.sql.parser.rules;

import org.jkiss.code.NotNull;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.parser.tokens.SQLParameterToken;
import com.seizia.chromite.model.text.parser.TPCharacterScanner;
import com.seizia.chromite.model.text.parser.TPRule;
import com.seizia.chromite.model.text.parser.TPToken;
import com.seizia.chromite.model.text.parser.TPTokenAbstract;

/**
 * SQL parameter rule
 *
 * 설계: {@code [} 바로 뒤의 {@code :name}은 매개변수가 아니다. 배열 자르기({@code arr[:n]})와 Cypher의 관계 형식({@code -[:KNOWS]->})이 같은
 * 글자이기 때문이다. 배열을 만드는 괄호({@code ARRAY[:a, :b]}, 그 안의 {@code [:a, :b]})의 첫 원소는 둘 다일 수 없어 매개변수다.
 *
 * 변경 이력:
 * - 2026-12-26 {@code ARRAY[:a, :b]}의 첫 원소를 매개변수로 찾음. 전에는 {@code :b}만 찾아 {@code :a}가 글자 그대로 서버로 갔다
 *   (앱 변경 728, docs/chromite/swing-query-library.md "찾기")
 */
public class ScriptParameterRule implements TPRule {

    private static final String ARRAY_CONSTRUCTOR = "ARRAY"; //$NON-NLS-1$

    private final SQLSyntaxManager syntaxManager;
    private final SQLParameterToken parameterToken;
    private final StringBuilder buffer;
    private final char anonymousParameterMark;
    private final String namedParameterPrefix;
    private final String[][] quoteStrings;
    

    public ScriptParameterRule(SQLSyntaxManager syntaxManager, SQLParameterToken parameterToken, String prefix) {
        this.syntaxManager = syntaxManager;
        this.parameterToken = parameterToken;
        this.buffer = new StringBuilder();
        this.anonymousParameterMark = syntaxManager.getAnonymousParameterMark();
        this.namedParameterPrefix = prefix;
        this.quoteStrings = syntaxManager.getIdentifierQuoteStrings();
    }

    @Override
    public TPToken evaluate(TPCharacterScanner scanner)
    {
        scanner.unread();
        int prevChar = scanner.read();
        char namedPrefix = namedParameterPrefix.charAt(0);
        if (isValidParameterChar((char) prevChar) ||
            prevChar == namedPrefix || prevChar == anonymousParameterMark || prevChar == '\\' || prevChar == '/' ||
            (prevChar == '[' && namedPrefix == ':' && !isArrayConstructor(scanner)))
        {
            return TPTokenAbstract.UNDEFINED;
        }
        int c = scanner.read();
        if (c != TPCharacterScanner.EOF && (c == anonymousParameterMark || c == namedPrefix)) {
            buffer.setLength(0);
            buffer.append((char) c);
            c = scanner.read();
            
            if (isIdentifierQuote((char) c, true, false, quoteStrings)) {
                do {
                    buffer.append((char) c);
                    c = scanner.read();
                    if (isIdentifierQuote((char) c, false, true, quoteStrings)) {
                        buffer.append((char) c);
                        c = scanner.read();
                        break;
                    }
                } while (c != TPCharacterScanner.EOF);
            } else {
                while (c != TPCharacterScanner.EOF && isValidParameterChar((char) c)) {
                    buffer.append((char) c);
                    c = scanner.read();
                }
            }
            scanner.unread();

            // Check for parameters
            if (syntaxManager.isAnonymousParametersEnabled()) {
                if (buffer.length() == 1 && buffer.charAt(0) == anonymousParameterMark) {
                    return parameterToken;
                }
            }
            if (syntaxManager.isParametersEnabled()) {
                if (buffer.charAt(0) == namedPrefix && buffer.length() > 1) {
                    if (isIdentifierQuote(buffer.charAt(1), true, false, quoteStrings)
                        && isIdentifierQuote(buffer.charAt(buffer.length() - 1), false, true, quoteStrings)
                        && buffer.length() > 3
                    ) {
                        return parameterToken;
                    }
                    boolean validChars = true;
                    for (int i = 1; i < buffer.length(); i++) {
                        if (!isValidParameterChar(buffer.charAt(i))) {
                            validChars = false;
                            break;
                        }
                    }
                    if (validChars) {
                        return parameterToken;
                    }
                }
            }

            for (int i = buffer.length() - 1; i >= 0; i--) {
                scanner.unread();
            }
        } else {
            scanner.unread();
        }
        return TPTokenAbstract.UNDEFINED;
    }

    /**
     * Whether the bracket before the scanner's position begins the elements of an array: behind {@code ARRAY}, or in a
     * list of arrays. The position is kept.
     */
    private static boolean isArrayConstructor(@NotNull TPCharacterScanner scanner) {
        int distance = 2;
        int c = readBefore(scanner, distance);
        while (Character.isWhitespace(c)) {
            c = readBefore(scanner, ++distance);
        }
        if (c == '[' || c == ',') {
            return true;
        }
        for (int i = ARRAY_CONSTRUCTOR.length() - 1; i >= 0; i--) {
            if (Character.toUpperCase(c) != ARRAY_CONSTRUCTOR.charAt(i)) {
                return false;
            }
            c = readBefore(scanner, ++distance);
        }
        return c != '.' && !isValidParameterChar((char) c);
    }

    /**
     * The character {@code distance} characters before the scanner's position, or EOF. The position is kept.
     */
    private static int readBefore(@NotNull TPCharacterScanner scanner, int distance) {
        for (int i = 0; i < distance; i++) {
            scanner.unread();
        }
        int c = scanner.read();
        for (int i = 1; i < distance; i++) {
            scanner.read();
        }
        return c;
    }

    private static boolean isValidParameterChar(char c) {
        return Character.isJavaIdentifierPart(c); // if we allow '.', it broke some use cases, see #22335
    }

    /**
     * Parse variable name from buffer
     * Return the position of the last variable name character or -1 if the name is not valid
     */
    public static int tryConsumeParameterName(@NotNull SQLDialect sqlDialect, @NotNull CharSequence buffer, int position) {
        int endPos = tryConsumeParameterNameImpl(sqlDialect, buffer, position);
        return endPos > position ? endPos : -1;
    }
    
    private static int tryConsumeParameterNameImpl(@NotNull SQLDialect sqlDialect, @NotNull CharSequence buffer, int position) {
        String[][] quoteStrings = sqlDialect.getIdentifierQuoteStrings();
 
        // keep in sync with the above
        int c = position < buffer.length() ? buffer.charAt(position) : TPCharacterScanner.EOF;
        position++;
        if (isIdentifierQuote((char) c, true, false, quoteStrings)) {
            do {
                c = position < buffer.length() ? buffer.charAt(position) : TPCharacterScanner.EOF;
                position++;
                if (isIdentifierQuote((char) c, false, true, quoteStrings)) {
                    c = position < buffer.length() ? buffer.charAt(position) : TPCharacterScanner.EOF;
                    position++;
                    break;
                }
            } while (c != TPCharacterScanner.EOF);
        } else {
            while (c != TPCharacterScanner.EOF && isValidParameterChar((char) c)) {
                c = position < buffer.length() ? buffer.charAt(position) : TPCharacterScanner.EOF;
                position++;
            }
        }
        return position - 1;
    }
    
    private static boolean isIdentifierQuote(char c, boolean testStart, boolean testEnd, String[][] quoteStrings) {
        String testStr = Character.toString(c);
        if (testStr.equals(SQLConstants.STR_QUOTE_DOUBLE)) {
            return true;
        }
        if (quoteStrings != null) {
            for (String[] quotePair : quoteStrings) {
                if ((testStart && testStr.equals(quotePair[0])) || (testEnd && testStr.equals(quotePair[1]))) {
                    return true;
                }
            }
        }
        return false;
    }

}
