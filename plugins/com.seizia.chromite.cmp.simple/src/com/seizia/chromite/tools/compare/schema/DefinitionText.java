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
package com.seizia.chromite.tools.compare.schema;

import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.sql.SQLSyntaxManager;
import com.seizia.chromite.model.sql.parser.SQLRuleManager;
import com.seizia.chromite.model.sql.parser.tokens.SQLMultilineCommentToken;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.TPCharacterScanner;
import com.seizia.chromite.model.text.parser.TPRule;
import com.seizia.chromite.model.text.parser.TPRuleBasedScanner;
import com.seizia.chromite.model.text.parser.TPRuleProvider;
import com.seizia.chromite.model.text.parser.TPToken;
import com.seizia.chromite.model.text.parser.TPTokenAbstract;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import com.seizia.chromite.model.text.parser.rules.WhitespaceRule;
import com.seizia.chromite.utils.GeneralUtils;
import org.eclipse.jface.text.Document;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether two definitions of the same database type (views, routines, triggers) are the same but for white space that
 * means nothing.
 * <p>
 * 설계: 공백은 코드에서만 뜻이 없다. 문자열과 따옴표로 싼 이름 안의 공백은 값의 일부이고, 줄 주석은 줄 끝에서 끝나므로 그 줄바꿈이 있고 없고에 따라
 * 다음 문장이 코드이기도 주석이기도 하다. 무엇이 문자열이고 주석인지는 방언마다 달라({@code E'..'}, {@code q'[..]'}, 달러 따옴표, {@code \'}) 여기서 다시
 * 정하지 않고 스크립트 파서의 규칙({@link SQLRuleManager}, {@link TPRuleProvider})에 묻는다. 달러 따옴표로 싼 글은 문자열이지만, SQL이나 PL/pgSQL 루틴의
 * 본문이면 다른 서버의 본문처럼 코드로 읽는다: 그러지 않으면 들여쓰기만 바꾼 루틴이 모두 다르다고 나온다. 다른 언어(Python의 들여쓰기)의 본문과 언어를 알 수
 * 없는 본문은 그대로 견준다. 문자열 안의 CRLF와 LF는 같게 본다: 어느 것인지는 정의를 저장한 도구와 운영 체제가 정한다.
 * 규칙으로 읽는 것은 공백만 다른 두 글뿐이다. 나머지는 전처럼 정규식 한 번으로 갈린다.
 *
 * 변경 이력:
 * - 2026-12-30 최초 작성. 전에는 문자열 안의 공백과 줄 주석의 끝도 무시해, 하는 일이 다른 정의가 같다고 나왔다 (작업 1345,
 *   docs/chromite/schema-compare.md "정의의 공백")
 * - 2026-12-30 문자열과 이름 밖의 CRLF를 LF로 쓴 글({@link #withLineFeeds}) (작업 1357, 같은 문서 "줄바꿈")
 */
final class DefinitionText {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+"); //$NON-NLS-1$
    private static final Pattern LINE_END = Pattern.compile("\r\n?"); //$NON-NLS-1$
    private static final Pattern LANGUAGE = Pattern.compile("\\bLANGUAGE\\s+['\"]?(\\w+)", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final Pattern LANGUAGE_QUOTES = Pattern.compile("['\"]"); //$NON-NLS-1$
    private static final TPToken WORD = new TPTokenDefault(SQLTokenType.T_OTHER);

    private final TPRule[] rules;

    private DefinitionText(@NotNull DBPDataSource dataSource) {
        SQLSyntaxManager syntaxManager = new SQLSyntaxManager();
        syntaxManager.init(dataSource.getSQLDialect(), dataSource.getContainer().getPreferenceStore());
        SQLRuleManager ruleManager = new SQLRuleManager(syntaxManager);
        ruleManager.loadRules(dataSource, true);
        List<TPRule> list = new ArrayList<>();
        TPRuleProvider provider = GeneralUtils.adapt(dataSource.getSQLDialect(), TPRuleProvider.class);
        if (provider != null) {
            // The rules of this position read a dollar-quoted text as one string whatever the connection's settings are
            Collections.addAll(list, provider.extendRules(dataSource.getContainer(), TPRuleProvider.RulePosition.PARTITION));
        }
        Collections.addAll(list, ruleManager.getRulesByType(SQLTokenType.T_QUOTED));
        Collections.addAll(list, ruleManager.getRulesByType(SQLTokenType.T_STRING));
        Collections.addAll(list, ruleManager.getRulesByType(SQLTokenType.T_COMMENT));
        list.add(new WhitespaceRule(TPTokenAbstract.WHITESPACE));
        list.add(DefinitionText::readWord);
        rules = list.toArray(TPRule[]::new);
    }

    static boolean isSame(@NotNull DBPDataSource dataSource, @NotNull String source, @NotNull String target) {
        // Many routines differ in their line ends only, all of them when one side was saved with CRLF: no need to read them
        if (source.replace("\r\n", "\n").equals(target.replace("\r\n", "\n"))) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            return true;
        }
        if (!collapse(source).equals(collapse(target))) {
            return false;
        }
        DefinitionText reader = new DefinitionText(dataSource);
        return reader.normalize(source, true).equals(reader.normalize(target, true));
    }

    /**
     * The text with LF for each CRLF that is not in a string or a quoted name.
     */
    @NotNull
    static String withLineFeeds(@NotNull DBPDataSource dataSource, @NotNull String text) {
        String input = text + '\n';
        TPRuleBasedScanner scanner = new DefinitionText(dataSource).createScanner(input);
        StringBuilder result = new StringBuilder(input.length());
        for (TPToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            String part = input.substring(scanner.getTokenOffset(), scanner.getTokenEndOffset());
            Object type = token.getData();
            result.append(type == SQLTokenType.T_STRING || type == SQLTokenType.T_QUOTED ? part : part.replace("\r\n", "\n")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return result.substring(0, result.length() - 1);
    }

    /**
     * The text with each white space as one space, wherever it is, and without the delimiter at its end.
     */
    @NotNull
    private static String collapse(@NotNull String text) {
        return withoutDelimiter(WHITESPACE.matcher(text).replaceAll(" ")); //$NON-NLS-1$
    }

    @NotNull
    private static String withoutDelimiter(@NotNull String text) {
        String result = text.strip();
        while (result.endsWith(";")) { //$NON-NLS-1$
            result = result.substring(0, result.length() - 1).strip();
        }
        return result;
    }

    /**
     * The text with each white space of its code and comments as one space, and a line break after each line comment.
     *
     * @param definition false for the body of a routine: a dollar-quoted text in it is a string
     */
    @NotNull
    private String normalize(@NotNull String text, boolean definition) {
        // A line feed at the end: the rule of E'..' wants to see the character after the closing quote
        String input = text + '\n';
        TPRuleBasedScanner scanner = createScanner(input);
        StringBuilder result = new StringBuilder(input.length());
        String previousWord = ""; //$NON-NLS-1$
        String language = null;
        for (TPToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            int start = scanner.getTokenOffset();
            int end = scanner.getTokenEndOffset();
            if (token.isWhitespace()) {
                if (!result.isEmpty() && result.charAt(result.length() - 1) != '\n') {
                    result.append(' ');
                }
                continue;
            }
            String part = input.substring(start, end);
            Object type = token.getData();
            if (type == SQLTokenType.T_COMMENT) {
                String comment = WHITESPACE.matcher(part).replaceAll(" ").strip(); //$NON-NLS-1$
                result.append(comment);
                if (!(token instanceof SQLMultilineCommentToken)) {
                    result.append('\n');
                }
                continue;
            }
            if (previousWord.equalsIgnoreCase("LANGUAGE")) { //$NON-NLS-1$
                language = LANGUAGE_QUOTES.matcher(part).replaceAll(""); //$NON-NLS-1$
            }
            if (type == SQLTokenType.T_STRING || type == SQLTokenType.T_QUOTED) {
                int tagLength = part.charAt(0) == '$' ? part.indexOf('$', 1) + 1 : 0;
                if (definition && tagLength > 0 && previousWord.equalsIgnoreCase("AS") //$NON-NLS-1$
                    && isSQL(language != null ? language : findLanguage(input, end))) {
                    result.append(part, 0, tagLength)
                        .append(normalize(part.substring(tagLength, part.length() - tagLength), false))
                        .append(part, 0, tagLength);
                } else {
                    result.append(LINE_END.matcher(part).replaceAll("\n")); //$NON-NLS-1$
                }
            } else {
                result.append(part);
            }
            previousWord = part;
        }
        return withoutDelimiter(result.toString());
    }

    @NotNull
    private TPRuleBasedScanner createScanner(@NotNull String input) {
        TPRuleBasedScanner scanner = new TPRuleBasedScanner();
        scanner.setRules(rules);
        scanner.setRange(new Document(input), 0, input.length());
        return scanner;
    }

    /**
     * The language of a routine whose definition writes it after the body.
     */
    @Nullable
    private static String findLanguage(@NotNull String text, int start) {
        Matcher matcher = LANGUAGE.matcher(text).region(start, text.length());
        return matcher.find() ? matcher.group(1) : null;
    }

    private static boolean isSQL(@Nullable String language) {
        return "sql".equalsIgnoreCase(language) || "plpgsql".equalsIgnoreCase(language); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A name or keyword as a whole: a {@code $} in it doesn't start a dollar quote.
     */
    @NotNull
    private static TPToken readWord(@NotNull TPCharacterScanner scanner) {
        int length = 0;
        int c = scanner.read();
        while (c != TPCharacterScanner.EOF && (Character.isLetterOrDigit(c) || c == '_' || c == '$')) {
            length++;
            c = scanner.read();
        }
        scanner.unread();
        return length > 0 ? WORD : TPTokenAbstract.UNDEFINED;
    }
}
