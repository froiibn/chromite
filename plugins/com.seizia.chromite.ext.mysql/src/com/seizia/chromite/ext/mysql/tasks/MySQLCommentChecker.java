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
package com.seizia.chromite.ext.mysql.tasks;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tells whether the client has to send the comments of a script to the server, and whether it can.
 * <p>
 * 설계: 주석을 보내는 클라이언트는 문장 앞의 블록 주석을 다음 문장의 일부로 갖고 있고, 그때는 줄 앞의 자기 명령(DELIMITER, 세미콜론 없는 USE)을 알아보지
 * 못해 서버에 보낸다(MariaDB 11.8에서 확인). 머리 주석 다음에 DELIMITER가 오는 스크립트가 많으므로 파일을 먼저 읽어 본다. 확실하지 않으면 못 보낸다고 답한다.
 * 주석을 보내면 덤프의 {@code --} 줄마다 요청이 하나씩 생기므로, 서버가 저장할 글({@code CREATE}, {@code ALTER})에 주석이 있을 때만 보낼 까닭이 있다.
 * <p>
 * 변경 이력:
 * - 2026-12-29 처음 만듦 (작업 1280, docs/chromite/swing-backup-restore.md "루틴 본문의 주석")
 */
final class MySQLCommentChecker extends MySQLScriptReader {

    // The second byte of a character may be a backslash or a quote, so the end of a string is not certain
    private static final String OTHER_CHARACTER_SETS = "(?:big5|gbk|gb18030|sjis|cp932)"; //$NON-NLS-1$
    private static final Pattern OTHER_CHARACTER_SET = Pattern.compile(
        "(?:" + VERSION_COMMENT + ")?SET\\s+(?:NAMES|CHARACTER\\s+SET|CHARSET)\\s+['\"]?" + //$NON-NLS-1$ //$NON-NLS-2$
            OTHER_CHARACTER_SETS + "\\b", //$NON-NLS-1$
        Pattern.CASE_INSENSITIVE);
    private static final Pattern OTHER_CHARACTER_SET_ARGUMENT = Pattern.compile(
        "--default-character-set[= ]" + OTHER_CHARACTER_SETS + "\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$ //$NON-NLS-2$
    private static final String CHARACTER_SET_PROBLEM = "the end of a text is not certain in its character set"; //$NON-NLS-1$
    private static final Pattern STORED_STATEMENT = Pattern.compile(
        "(?:" + VERSION_COMMENT + ")?(?:CREATE|ALTER)\\b", Pattern.CASE_INSENSITIVE); //$NON-NLS-1$ //$NON-NLS-2$
    // Of both clients
    private static final Set<String> CLIENT_COMMANDS = Set.of(
        "?", "charset", "clear", "connect", "costs", "delimiter", "edit", "ego", "exit", "go", "help", "nopager", "notee", "nowarning",
        "pager", "print", "prompt", "query_attributes", "quit", "rehash", "resetconnection", "sandbox", "source",
        "ssl_session_data_print", "status", "system", "tee", "use", "warnings");

    // The client keeps a block comment before a statement as its beginning
    private boolean commentKept;
    private boolean storedStatement;
    private boolean commentStored;
    private String problem;

    /**
     * @param arguments what the user adds to the command line
     */
    MySQLCommentChecker(@NotNull InputStream input, @NotNull String arguments) {
        super(input);
        if (OTHER_CHARACTER_SET_ARGUMENT.matcher(arguments).find()) {
            addProblem(CHARACTER_SET_PROBLEM);
        }
    }

    /**
     * Whether a statement whose text the server may keep, as that of a routine, has a comment inside.
     */
    boolean isCommentStored() {
        return commentStored;
    }

    /**
     * @return why the comments can't be sent, null if they can
     */
    @Nullable
    String getProblem() {
        return problem;
    }

    @Override
    protected void readHead() throws IOException {
        if (commentKept) {
            commentKept = false;
            String line = getHead().lines().findFirst().orElse("");
            String word = line.split("[\\s;]", 2)[0].toLowerCase(Locale.ENGLISH); //$NON-NLS-1$
            // A line with the delimiter is a statement for the client too
            if (line.startsWith("\\") || CLIENT_COMMANDS.contains(word) && !line.contains(getDelimiter())) {
                addCommandProblem(word);
            }
        }
        storedStatement = matchHead('C', STORED_STATEMENT) != null || matchHead('A', STORED_STATEMENT) != null;
        if (matchHead('S', OTHER_CHARACTER_SET) != null) {
            addProblem(CHARACTER_SET_PROBLEM);
        }
    }

    @Override
    protected void readDelimiter() {
        if (commentKept) {
            commentKept = false;
            addCommandProblem("delimiter"); //$NON-NLS-1$
        }
    }

    @Override
    protected void readLineComment(boolean inStatement) {
        commentStored |= inStatement && storedStatement;
    }

    @Override
    protected void readBlockComment(boolean inStatement, boolean closed) {
        commentKept = !inStatement;
        commentStored |= inStatement && storedStatement;
        if (!closed) {
            addProblem("a comment has no end"); //$NON-NLS-1$
        }
    }

    private void addCommandProblem(@NotNull String command) {
        addProblem("a /* */ comment stands before the client's command " + command.toUpperCase(Locale.ENGLISH)); //$NON-NLS-1$
    }

    private void addProblem(@NotNull String text) {
        if (problem == null) {
            problem = text;
        }
    }
}
