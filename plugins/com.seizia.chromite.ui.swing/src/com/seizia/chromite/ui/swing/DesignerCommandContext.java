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

import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.prop.DBECommandComposite;
import com.seizia.chromite.model.exec.DBCExecutionContext;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.exec.SQLScriptBatches;
import com.seizia.chromite.model.sql.parser.SQLParserContext;
import com.seizia.chromite.model.sql.parser.tokens.SQLTokenType;
import com.seizia.chromite.model.text.parser.TPRuleBasedScanner;
import com.seizia.chromite.model.text.parser.TPToken;
import com.seizia.chromite.model.text.parser.TPTokenDefault;
import org.jkiss.code.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The pending changes of a table designer. It knows which columns the expressions name that the user typed in the designer.
 *
 * 설계: 디자이너에서 적은 식(CHECK, 생성 열, 기본값)은 그대로 문장에 들어가고, 사용자는 화면에 보이는 새 이름을 쓴다. 새 이름은 이름 바꾸기 뒤에야 서버에
 * 있으므로 저장의 순서가 식 안의 이름을 알아야 한다. 식을 고치지는 않는다. 이름은 방언의 토큰으로 찾고(문자열과 주석은 빼고), 열이 아닐 수 있는 낱말
 * (예약어, 함수, 한정자가 붙은 이름)로는 저장을 거절하지 않는다: 그때는 서버가 정한다.
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성 (작업 1127, docs/chromite/swing-table-designer.md "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 */
final class DesignerCommandContext extends AbstractCommandContext {

    /**
     * The properties of columns and CHECK constraints that hold SQL text, over all drivers.
     */
    private static final Set<String> EXPRESSION_PROPERTIES = Set.of(
        "genExpression", "computedDefinition", //$NON-NLS-1$ //$NON-NLS-2$
        "checkClause", "source", "checkConstraintDefinition", "searchCondition"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    /**
     * @param column false for a word that may be something else than a column
     */
    private record Name(@NotNull String text, boolean quoted, boolean column) {
    }

    private final Map<DBPObject, String> checkExpressions = new IdentityHashMap<>();
    private final Map<String, List<Name>> namesByText = new HashMap<>();

    DesignerCommandContext(@NotNull DBCExecutionContext executionContext) {
        super(executionContext, false);
    }

    /**
     * The expression of a new CHECK constraint, which is not set through a property.
     */
    void setCheckExpression(@NotNull DBPObject constraint, @NotNull String expression) {
        checkExpressions.put(constraint, expression);
    }

    @Override
    protected boolean isNameTyped(@NotNull DBECommand<?> command, @NotNull String name, boolean certain) {
        if (!(command instanceof DBECommandComposite<?, ?> composite)) {
            return false;
        }
        boolean checkEdited = false;
        for (Map.Entry<Object, Object> property : composite.getProperties().entrySet()) {
            if (!(property.getValue() instanceof String text)) {
                continue;
            }
            if (EXPRESSION_PROPERTIES.contains(String.valueOf(property.getKey()))) {
                checkEdited = true;
                if (contains(getNames(text), name, certain)) {
                    return true;
                }
            } else if (DBConstants.PROP_ID_DEFAULT_VALUE.equals(property.getKey())) {
                List<Name> names = getNames(text);
                // A single word is a value: some drivers put it in quotes
                if (!(names.size() == 1 && names.getFirst().text().length() == text.trim().length()) && contains(names, name, certain)) {
                    return true;
                }
            }
        }
        String expression = checkEdited ? null : checkExpressions.get(command.getObject());
        return expression != null && contains(getNames(expression), name, certain);
    }

    private boolean contains(@NotNull List<Name> names, @NotNull String columnName, boolean certain) {
        SQLDialect dialect = getDataSource().getSQLDialect();
        DBPIdentifierCase unquotedCase = dialect.storesUnquotedCase();
        boolean ignoreCase = dialect.useCaseInsensitiveNameLookup() || unquotedCase == DBPIdentifierCase.MIXED;
        for (Name name : names) {
            if (certain && !name.column()) {
                continue;
            }
            if (ignoreCase ? name.text().equalsIgnoreCase(columnName)
                : (name.quoted() ? name.text() : unquotedCase.transform(name.text())).equals(columnName)) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private DBPDataSource getDataSource() {
        DBCExecutionContext context = getExecutionContext();
        if (context == null) {
            throw new IllegalStateException("No execution context");
        }
        return context.getDataSource();
    }

    @NotNull
    private synchronized List<Name> getNames(@NotNull String text) {
        return namesByText.computeIfAbsent(text, this::readNames);
    }

    @NotNull
    private List<Name> readNames(@NotNull String text) {
        SQLDialect dialect = getDataSource().getSQLDialect();
        SQLParserContext context = SQLScriptBatches.createParserContext(getDataSource(), text);
        TPRuleBasedScanner scanner = context.getScanner();
        scanner.setRange(context.getDocument(), 0, text.length());
        List<Name> names = new ArrayList<>();
        int end = 0;
        for (TPToken token = scanner.nextToken(); !token.isEOF(); token = scanner.nextToken()) {
            int start = Math.max(end, scanner.getTokenOffset());
            int tokenEnd = scanner.getTokenOffset() + scanner.getTokenLength();
            Object type = token instanceof TPTokenDefault typed ? typed.getData() : null;
            if (type == SQLTokenType.T_QUOTED) {
                names.add(new Name(dialect.getUnquotedIdentifier(text.substring(start, tokenEnd)), true, isAlone(text, start, tokenEnd)));
                end = tokenEnd;
            } else if (type != SQLTokenType.T_STRING && type != SQLTokenType.T_COMMENT) {
                // The scanner may give a word in parts
                for (int i = start; i < tokenEnd; i++) {
                    if (!Character.isJavaIdentifierStart(text.charAt(i))) {
                        continue;
                    }
                    int wordEnd = i;
                    while (wordEnd < text.length() && isWordPart(dialect, text.charAt(wordEnd))) {
                        wordEnd++;
                    }
                    names.add(new Name(text.substring(i, wordEnd), false, type != SQLTokenType.T_KEYWORD && type != SQLTokenType.T_TYPE
                        && type != SQLTokenType.T_FUNCTION && isAlone(text, i, wordEnd)));
                    i = wordEnd;
                    end = wordEnd;
                }
            }
        }
        return names;
    }

    private static boolean isWordPart(@NotNull SQLDialect dialect, char c) {
        return Character.isJavaIdentifierPart(c) || dialect.validIdentifierPart(c, false);
    }

    /**
     * Whether nothing beside a name makes it something else than a column: a function, a qualified name, a variable or a type.
     */
    private static boolean isAlone(@NotNull String text, int start, int end) {
        int before = start - 1;
        while (before >= 0 && Character.isWhitespace(text.charAt(before))) {
            before--;
        }
        int after = end;
        while (after < text.length() && Character.isWhitespace(text.charAt(after))) {
            after++;
        }
        return (before < 0 || ".@:".indexOf(text.charAt(before)) < 0) && (after == text.length() || ".(".indexOf(text.charAt(after)) < 0); //$NON-NLS-1$ //$NON-NLS-2$
    }
}
