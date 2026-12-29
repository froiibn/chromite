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
package com.seizia.chromite.model.runtime;

import com.seizia.chromite.model.connection.DataSourceVariableResolver;
import com.seizia.chromite.runtime.IVariableResolver;
import com.seizia.chromite.utils.GeneralUtils;
import com.seizia.chromite.utils.RuntimeUtils;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A shell command of the settings with the values of its variables: what is approved and what runs.
 *
 * 설계: 변수는 한 번만 푼다. 승인한 것과 실행하는 것이 같은 인수여야 하기 때문이다. 명령줄을 먼저 나누고 값을 넣으므로 값은 인수를 늘리거나
 * 다른 인수가 되지 않는다. 같은 값에서 세 가지를 만든다.
 * <ul>
 *     <li>{@link #getArguments}: 실행할 인수</li>
 *     <li>{@link #getApprovedArguments}: 승인이 묶이는 인수. 앱이 스스로 넣은 값(시각, 터널이 고른 포트)은 이름으로 남는다</li>
 *     <li>{@link #getShownArguments}: 화면에 보일 인수. 비밀은 가린다</li>
 * </ul>
 * 프로그램 이름은 가리면 안 된다. 무엇을 실행하는지 모르고 승인하게 되기 때문이다. 그래서 비밀이 프로그램 이름에 들어가는 명령은
 * {@link #isProgramHidden}으로 알려 묻기 전에 거절하게 한다. 명령에 직접 적은 글은 비밀과 같아도 가리지 않으므로 해당하지 않는다.
 *
 * 변경 이력:
 * - 2026-12-29 최초 작성 (작업 1176, docs/chromite/shell-command-approval.md "변수")
 */
public final class DBRShellCommandLine {

    /**
     * What stands in the place of a secret.
     */
    public static final String MASK = "***"; //$NON-NLS-1$
    // Stands for a secret until all of the command is put together; no argument of a program can have it
    private static final char SECRET_MARK = '\0';
    // Stands for a quote of a value; no argument of a program can have it
    private static final char QUOTE_MARK = '\0';
    private static final Pattern MARKED_QUOTE = Pattern.compile("(\\\\*)" + QUOTE_MARK); //$NON-NLS-1$

    private final DBRShellCommand command;
    private final boolean variables;
    private final List<String> arguments;
    private final List<String> processArguments;
    private final List<String> approvedArguments;
    private final List<String> shownArguments;
    private final boolean programHidden;

    /**
     * A command without variables: what it has of {@code ${...}} is text.
     */
    public DBRShellCommandLine(@NotNull DBRShellCommand command) {
        this(command, null);
    }

    public DBRShellCommandLine(@NotNull DBRShellCommand command, @Nullable IVariableResolver resolver) {
        this.command = command;
        String text = CommonUtils.notEmpty(command.getCommand());
        this.variables = resolver != null && command.getCommandParams() == null && hasVariable(text);
        if (!variables) {
            this.arguments = command.getCommandParams() != null
                ? command.getCommandParams() : RuntimeUtils.splitCommandLine(text, !RuntimeUtils.isWindows());
            this.processArguments = arguments;
            this.approvedArguments = arguments;
            this.shownArguments = arguments;
            this.programHidden = false;
            return;
        }
        Map<String, String> values = new HashMap<>();
        IVariableResolver valuesOnce = name -> {
            if (!values.containsKey(name)) {
                values.put(name, resolver.get(name));
            }
            return values.get(name);
        };
        this.arguments = split(text, valuesOnce, false);
        this.processArguments = RuntimeUtils.isWindows() ? escapeQuotes(split(text, valuesOnce, true)) : arguments;

        Set<String> names = new HashSet<>();
        List<String> approved = split(text, name -> {
            names.add(name);
            String value = values.get(name);
            return value == null ? null : resolver.getApprovedValue(name, value);
        }, false);
        // A value may be a part of the name of another variable: then the names lead elsewhere, and only the values tell what runs
        this.approvedArguments = names.equals(values.keySet()) ? approved : arguments;

        List<String> secrets = getSecrets(resolver.getSecretValues(), resolver);
        List<String> marked = split(text, name -> markSecrets(name, values.get(name), secrets), false);
        this.shownArguments = marked.stream().map(argument -> argument.replace(String.valueOf(SECRET_MARK), MASK)).toList();
        this.programHidden = !marked.isEmpty() && marked.getFirst().indexOf(SECRET_MARK) >= 0;
    }

    @NotNull
    public DBRShellCommand getCommand() {
        return command;
    }

    /**
     * Whether the command as it is stored has variables.
     */
    public boolean hasVariables() {
        return variables;
    }

    /**
     * Whether the values of variables make the command another one than the stored text.
     */
    public boolean isResolved() {
        return variables && !arguments.equals(
            RuntimeUtils.splitCommandLine(CommonUtils.notEmpty(command.getCommand()), !RuntimeUtils.isWindows()));
    }

    /**
     * The program and its arguments.
     */
    @NotNull
    public List<String> getArguments() {
        return arguments;
    }

    /**
     * The arguments as {@link ProcessBuilder} needs them: on Windows it makes one line of them and leaves the quotes in them
     * as they are, so that a quote of a value would end the argument.
     */
    @NotNull
    List<String> getProcessArguments() {
        return processArguments;
    }

    /**
     * Whether the program can be the name of a file.
     */
    boolean isProgramValid() {
        return processArguments.isEmpty() || processArguments.getFirst().indexOf(QUOTE_MARK) < 0;
    }

    /**
     * The arguments an approval is bound to.
     */
    @NotNull
    public List<String> getApprovedArguments() {
        return approvedArguments;
    }

    /**
     * The arguments with the secrets of the settings masked.
     */
    @NotNull
    public List<String> getShownArguments() {
        return shownArguments;
    }

    /**
     * Whether a secret of the settings is a part of the program: it would run without being seen. Only the values of
     * variables count, not what the command itself has.
     */
    public boolean isProgramHidden() {
        return programHidden;
    }

    private static boolean hasVariable(@NotNull String text) {
        for (int i = text.indexOf("${"); i >= 0; i = text.indexOf("${", i + 1)) { //$NON-NLS-1$ //$NON-NLS-2$
            if (GeneralUtils.getVariableEnd(text, i) > 0) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private static List<String> split(@NotNull String text, @NotNull IVariableResolver resolver, boolean markQuotes) {
        return RuntimeUtils.splitCommandLine(text, !RuntimeUtils.isWindows(), variable -> {
            String value = GeneralUtils.replaceVariables(variable, resolver);
            return value.equals(variable) ? null : markQuotes ? value.replace('"', QUOTE_MARK) : value;
        });
    }

    @NotNull
    private List<String> escapeQuotes(@NotNull List<String> marked) {
        if (arguments.stream().anyMatch(argument -> argument.indexOf(QUOTE_MARK) >= 0)) {
            // Can't be run: ProcessBuilder refuses it
            return arguments;
        }
        String[] escaped = marked.toArray(String[]::new);
        for (int i = 1; i < escaped.length; i++) {
            escaped[i] = MARKED_QUOTE.matcher(escaped[i]).replaceAll(quote ->
                Matcher.quoteReplacement(quote.group(1) + quote.group(1) + "\\\"")); //$NON-NLS-1$
        }
        if (escaped.length > 0 && escaped[0].length() > 1 && escaped[0].charAt(0) == QUOTE_MARK
            && escaped[0].indexOf(QUOTE_MARK, 1) == escaped[0].length() - 1) {
            // A program with quotes around its path. No file name has a quote: with another one the mark stays (isProgramValid)
            escaped[0] = escaped[0].substring(1, escaped[0].length() - 1);
        }
        return List.of(escaped);
    }

    /**
     * What to mask: the values as they are and with their variables replaced, the longest first, so that a value that is a part
     * of another one leaves nothing of it.
     */
    @NotNull
    public static List<String> getSecrets(@NotNull Collection<String> values, @NotNull IVariableResolver resolver) {
        return values.stream()
            .flatMap(secret -> List.of(secret, GeneralUtils.replaceVariables(secret, resolver)).stream())
            .filter(secret -> !secret.isEmpty())
            .distinct()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .toList();
    }

    @Nullable
    private static String markSecrets(@NotNull String name, @Nullable String value, @NotNull List<String> secrets) {
        if (CommonUtils.isEmpty(value)) {
            return value;
        }
        if (DataSourceVariableResolver.isSecretVariable(name)) {
            return String.valueOf(SECRET_MARK);
        }
        String marked = value;
        for (String secret : secrets) {
            marked = marked.replace(secret, String.valueOf(SECRET_MARK));
        }
        return marked;
    }
}
