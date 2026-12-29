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
import com.seizia.chromite.Log;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Objects;

/**
 * Query Library 쿼리 파일 형식: SQL 파일 맨 앞의 주석 머리말에 정보를 담는다.
 *
 * <pre>
 * -- @chromite-query: 1
 * -- @id: 0d7b2c1e-...
 * -- @name: 세션 수
 * -- @description: 상태별 세션 수
 * -- @target: connection
 * -- @target-id: postgres-jdbc-19a...
 * -- @target-name: Local PostgreSQL
 * -- @param min_minutes
 * --   type: number
 * --   default: 5
 *
 * SELECT ...
 * </pre>
 *
 * 설계:
 * <ul>
 *     <li>평범한 {@code .sql} 파일이므로 어느 SQL 도구에서나 열고 실행할 수 있다(머리말은 주석). 한 줄에 항목 하나라 Git 비교가 읽기 쉽고,
 *     같은 내용은 늘 같은 순서로 쓰므로(정해진 항목 순서, 값이 없는 항목은 생략) 저장할 때마다 줄이 바뀌지 않는다.</li>
 *     <li>저장할 때마다 바뀌는 항목은 두지 않는다. 예전의 {@code @updated}(고친 시각)는 저장마다 바뀌어, 두 사람이 같은 쿼리의 다른 줄을 고쳐도
 *     Git에서 그 줄이 늘 충돌했다. 이제 읽고 버리며 다음 저장 때 파일에서 빠진다(두 사람이 함께 지워도 Git은 같은 변경으로 합친다).
 *     고친 시각이 필요한 곳(저장 충돌 질문)은 파일의 수정 시각을 쓴다.</li>
 *     <li>머리말은 파일 맨 앞에서 {@code -- @}로 시작하는 줄과 그 아래 {@code --   }(세 칸 들여쓰기)로 시작하는 하위 항목 줄이다.
 *     다른 줄이 나오면 끝나고, 바로 뒤의 빈 줄 하나는 구분 줄이라 SQL에 넣지 않는다. 값의 줄바꿈, 역슬래시, 앞뒤 빈칸은
 *     {@code \n}, {@code \\}, {@code \s}로 쓴다.</li>
 *     <li>모르는 항목은 원래 줄 그대로 보관했다가 머리말 끝에 다시 쓴다(새 버전의 항목, 예: 예약 실행·공유 정보를 지우지 않음).</li>
 *     <li>문자 집합·BOM·줄바꿈은 {@link SqlFileContent}로 읽고 저장할 때 되살린다(다른 도구가 만든 파일 보존). SQL의 줄바꿈은 바꾸지 않는다. 새 파일은 UTF-8(BOM 없음)이고 SQL에 줄바꿈이 없으면 LF다:
 *     여러 사람이 Git이나 공유 폴더로 나눠 쓸 때 운영체제에 따라 바뀌지 않게 하기 위해서다.</li>
 *     <li>머리말이 없는 파일은 SQL 전체가 쿼리이고 이름은 파일 이름(확장자 제외)이다. 이 파일을 Chromite에서 저장하면 머리말이 붙는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-11-06 Query Library: 최초 작성 (docs/chromite/swing-query-library.md "저장 형식")
 * - 2026-11-06 Query Library ③: {@code @schedule} 블록 (docs/chromite/swing-query-library.md "예약 실행")
 * - 2026-11-08 {@code @updated}를 쓰지 않음(읽고 버림): 동시에 고친 쿼리가 Git에서 그 줄로 늘 충돌하던 문제
 *   (docs/chromite/swing-query-library.md "저장 형식")
 * - 2026-11-12 예약 시각 키 이름을 {@link ScheduleTiming#getWhenKey}에서 얻음(작업 예약과 같은 키, docs/chromite/task-scheduling.md)
 * - 2026-12-21 쿼리·폴더 파일 이름(120자)을 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르지 않음. 전에는 반쪽이 파일 이름에 남았다(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 * - 2026-12-26 읽을 수 없는 일정 값을 그대로 다시 씀({@link ScheduleTiming#getUnreadable}, 결함 725)
 * - 2026-12-26 값의 앞뒤 빈칸을 {@code \s}로 적음: 예약에 고른 CHAR 열의 값이 빈칸을 잃어 Oracle에서 맞는 행이 없었다
 *   (앱 변경 728, docs/chromite/swing-query-library.md "저장 형식")
 * - 2026-12-30 SQL의 줄바꿈을 바꾸지 않고 읽고 씀: 쿼리 창과 예약 실행이 파일의 글을 그대로 실행한다 (작업 1325,
 *   docs/chromite/swing-query-library.md "저장 형식")
 */
final class QueryLibraryFile {

    private static final Log log = Log.getLog(QueryLibraryFile.class);

    static final String EXTENSION = ".sql"; //$NON-NLS-1$
    static final String FORMAT_VERSION = "1"; //$NON-NLS-1$

    private static final String KEY_PREFIX = "-- @"; //$NON-NLS-1$
    private static final String SUB_PREFIX = "--   "; //$NON-NLS-1$
    private static final String MAGIC = "chromite-query"; //$NON-NLS-1$
    private static final String ID = "id"; //$NON-NLS-1$
    private static final String NAME = "name"; //$NON-NLS-1$
    private static final String DESCRIPTION = "description"; //$NON-NLS-1$
    private static final String TARGET = "target"; //$NON-NLS-1$
    private static final String TARGET_ID = "target-id"; //$NON-NLS-1$
    private static final String TARGET_NAME = "target-name"; //$NON-NLS-1$
    private static final String DATABASE = "database"; //$NON-NLS-1$
    private static final String SCHEMA = "schema"; //$NON-NLS-1$
    private static final String CREATED = "created"; //$NON-NLS-1$
    // No longer written: read and dropped so that the next save removes it (see the class comment)
    private static final String OBSOLETE_UPDATED = "updated"; //$NON-NLS-1$
    private static final String PARAM = "param"; //$NON-NLS-1$
    private static final String PARAM_LABEL = "label"; //$NON-NLS-1$
    private static final String PARAM_TYPE = "type"; //$NON-NLS-1$
    private static final String PARAM_DEFAULT = "default"; //$NON-NLS-1$
    private static final String PARAM_REQUIRED = "required"; //$NON-NLS-1$
    private static final String PARAM_CHOICE = "choice"; //$NON-NLS-1$
    private static final String PARAM_LOOKUP = "lookup"; //$NON-NLS-1$
    private static final String SCHEDULE = "schedule"; //$NON-NLS-1$

    private QueryLibraryFile() {
    }

    @NotNull
    static QueryLibraryItem read(@NotNull Path file) throws IOException {
        return parse(SqlFileContent.read(file).text(), file);
    }

    /**
     * Parses file text; the SQL keeps its line breaks.
     */
    @NotNull
    static QueryLibraryItem parse(@NotNull String text, @NotNull Path file) {
        String fileName = file.getFileName().toString();
        String stem = fileName.toLowerCase(Locale.ROOT).endsWith(EXTENSION) ? fileName.substring(0, fileName.length() - EXTENSION.length()) : fileName;
        QueryLibraryItem item = new QueryLibraryItem(stem);
        item.setFile(file);

        String[] lines = SqlFileContent.toEditorText(text).split("\n", -1); //$NON-NLS-1$
        int index = 0;
        QueryLibraryParameter parameter = null;
        QueryLibrarySchedule schedule = null;
        // Sub-lines of a block this version does not know are kept with it
        boolean inUnknownBlock = false;
        boolean header = false;
        while (index < lines.length) {
            String line = lines[index];
            if (line.startsWith(KEY_PREFIX)) {
                parameter = null;
                schedule = null;
                inUnknownBlock = false;
                String entry = line.substring(KEY_PREFIX.length());
                int colon = entry.indexOf(':');
                String key = (colon >= 0 ? entry.substring(0, colon) : entry).trim();
                String value = colon >= 0 ? unescape(entry.substring(colon + 1).trim()) : ""; //$NON-NLS-1$
                if (key.startsWith(PARAM + " ") && colon < 0) { //$NON-NLS-1$
                    parameter = new QueryLibraryParameter(key.substring(PARAM.length()).trim());
                    item.getParameters().add(parameter);
                } else if (key.equals(SCHEDULE) && colon < 0) {
                    schedule = new QueryLibrarySchedule();
                    schedule.startReading();
                    item.setSchedule(schedule);
                } else if (!readKey(item, key, value)) {
                    item.getExtraHeader().add(line);
                    inUnknownBlock = colon < 0;
                }
                header = true;
            } else if (header && line.startsWith(SUB_PREFIX)) {
                if (schedule != null) {
                    String entry = line.substring(SUB_PREFIX.length());
                    int colon = entry.indexOf(':');
                    if (colon < 0 || !schedule.readKey(entry.substring(0, colon).trim(), unescape(entry.substring(colon + 1).trim()))) {
                        item.getExtraHeader().add(line);
                    }
                } else if (parameter != null) {
                    String entry = line.substring(SUB_PREFIX.length());
                    int colon = entry.indexOf(':');
                    String key = colon >= 0 ? entry.substring(0, colon).trim() : entry.trim();
                    String value = colon >= 0 ? unescape(entry.substring(colon + 1).trim()) : ""; //$NON-NLS-1$
                    if (!readParameterKey(parameter, key, value)) {
                        item.getExtraHeader().add(line);
                    }
                } else if (inUnknownBlock) {
                    item.getExtraHeader().add(line);
                }
            } else {
                break;
            }
            index++;
        }
        item.setHasHeader(header);
        if (header && index < lines.length && lines[index].isEmpty()) {
            // The blank line that separates the header from the SQL
            index++;
        }
        item.setSql(skipLines(text, index));
        return item;
    }

    /**
     * The text after its first lines, empty when it has no more.
     */
    @NotNull
    private static String skipLines(@NotNull String text, int lines) {
        int offset = 0;
        for (int i = 0; i < lines; i++) {
            while (offset < text.length() && !SqlSentText.isLineEnd(text, offset)) {
                offset++;
            }
            if (offset == text.length()) {
                return ""; //$NON-NLS-1$
            }
            offset++;
        }
        return text.substring(offset);
    }

    private static boolean readKey(@NotNull QueryLibraryItem item, @NotNull String key, @NotNull String value) {
        switch (key) {
            case MAGIC -> {
                // Format version: nothing depends on it yet
            }
            case ID -> item.setId(CommonUtils.nullIfEmpty(value));
            case NAME -> {
                if (!value.isBlank()) {
                    item.setName(value);
                }
            }
            case DESCRIPTION -> item.setDescription(value);
            case TARGET -> item.setTargetMode(QueryLibraryItem.TargetMode.fromId(value));
            case TARGET_ID -> item.setTarget(value, item.getTargetName());
            case TARGET_NAME -> item.setTarget(item.getTargetId(), value);
            case DATABASE -> item.setDatabase(value);
            case SCHEMA -> item.setSchema(value);
            case CREATED -> item.setCreated(parseTime(value));
            case OBSOLETE_UPDATED -> {
                // Dropped (not kept as an unknown line)
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private static boolean readParameterKey(@NotNull QueryLibraryParameter parameter, @NotNull String key, @NotNull String value) {
        switch (key) {
            case PARAM_LABEL -> parameter.setLabel(value);
            case PARAM_TYPE -> parameter.setType(QueryLibraryParameter.Type.fromId(value));
            case PARAM_DEFAULT -> parameter.setDefaultValue(value);
            case PARAM_REQUIRED -> parameter.setRequired(CommonUtils.toBoolean(value) || value.isEmpty());
            case PARAM_CHOICE -> parameter.getChoices().add(value);
            case PARAM_LOOKUP -> parameter.setLookupSql(value);
            default -> {
                return false;
            }
        }
        return true;
    }

    @Nullable
    private static OffsetDateTime parseTime(@NotNull String value) {
        try {
            return value.isEmpty() ? null : OffsetDateTime.parse(value);
        } catch (DateTimeParseException e) {
            log.debug("Bad time in query file: " + value);
            return null;
        }
    }

    /**
     * The file text of a query (header, a blank line, the SQL), {@code \n} line breaks.
     */
    @NotNull
    static String format(@NotNull QueryLibraryItem item) {
        StringBuilder text = new StringBuilder();
        appendKey(text, MAGIC, FORMAT_VERSION);
        appendKey(text, ID, item.getId());
        appendKey(text, NAME, item.getName());
        appendKey(text, DESCRIPTION, item.getDescription());
        appendKey(text, TARGET, item.getTargetMode().getId());
        appendKey(text, TARGET_ID, item.getTargetId());
        appendKey(text, TARGET_NAME, item.getTargetName());
        appendKey(text, DATABASE, item.getDatabase());
        appendKey(text, SCHEMA, item.getSchema());
        appendKey(text, CREATED, item.getCreated() != null ? item.getCreated().toString() : null);
        for (QueryLibraryParameter parameter : item.getParameters()) {
            if (parameter.isPlain()) {
                continue;
            }
            text.append(KEY_PREFIX).append(PARAM).append(' ').append(parameter.getName()).append('\n');
            appendSubKey(text, PARAM_LABEL, parameter.getLabel());
            if (parameter.getType() != QueryLibraryParameter.Type.TEXT) {
                appendSubKey(text, PARAM_TYPE, parameter.getType().getId());
            }
            appendSubKey(text, PARAM_DEFAULT, parameter.getDefaultValue());
            if (parameter.isRequired()) {
                appendSubKey(text, PARAM_REQUIRED, "true"); //$NON-NLS-1$
            }
            for (String choice : parameter.getChoices()) {
                appendSubKey(text, PARAM_CHOICE, choice);
            }
            appendSubKey(text, PARAM_LOOKUP, parameter.getLookupSql());
        }
        QueryLibrarySchedule schedule = item.getSchedule();
        if (schedule != null) {
            text.append(KEY_PREFIX).append(SCHEDULE).append('\n');
            if (schedule.hasTime()) {
                appendSubKey(text, schedule.getWhenKey(), schedule.formatWhen());
            }
            // The user repairs them in Schedule… or in the file; saving the query for another reason must not
            schedule.getUnreadable().forEach((key, value) -> appendSubKey(text, key, value));
            for (QueryLibrarySchedule.Target target : schedule.getTargets()) {
                appendSubKey(text, "target", CommonUtils.notEmpty(target.id()) + "|" + target.name()); //$NON-NLS-1$ //$NON-NLS-2$
            }
            schedule.getParameterValues().forEach((name, value) -> appendSubKey(text, "param." + name, value)); //$NON-NLS-1$
            if (schedule.getCondition() != null) {
                appendSubKey(text, QueryLibrarySchedule.KEY_CONDITION, schedule.getCondition().toString());
            }
            appendSubKey(text, "enabled", String.valueOf(schedule.isEnabled())); //$NON-NLS-1$
        }
        for (String line : item.getExtraHeader()) {
            text.append(line).append('\n');
        }
        text.append('\n').append(item.getSql());
        return text.toString();
    }

    /**
     * The SQL in the format (charset, BOM, line separator) of its library file. A new file is UTF-8 without BOM with the
     * line breaks of the SQL, {@code \n} when it has none.
     */
    @NotNull
    static SqlFileContent getContent(@NotNull String sql, @Nullable Path file) throws IOException {
        SqlFileContent format = file != null && Files.isRegularFile(file) ? SqlFileContent.read(file) : SqlFileContent.newFile(sql);
        return new SqlFileContent(sql, format.charset(), format.bom(), Objects.requireNonNullElse(format.lineSeparator(), "\n")); //$NON-NLS-1$
    }

    /**
     * Writes the query to its file, keeping the format (charset, BOM, line separator) of an existing file. The line
     * separator is the header's: the SQL has its own line breaks.
     */
    static void write(@NotNull QueryLibraryItem item, @NotNull Path file) throws IOException {
        SqlFileContent format = getContent(item.getSql(), file);
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String text = format(item);
        String header = text.substring(0, text.length() - item.getSql().length());
        format.withText(header.replace("\n", Objects.requireNonNull(format.lineSeparator())) + item.getSql()).write(file); //$NON-NLS-1$
        item.setFile(file);
        item.setHasHeader(true);
    }

    private static void appendKey(@NotNull StringBuilder text, @NotNull String key, @Nullable String value) {
        if (!CommonUtils.isEmpty(value)) {
            text.append(KEY_PREFIX).append(key).append(": ").append(escape(value)).append('\n'); //$NON-NLS-1$
        }
    }

    private static void appendSubKey(@NotNull StringBuilder text, @NotNull String key, @Nullable String value) {
        if (!CommonUtils.isEmpty(value)) {
            text.append(SUB_PREFIX).append(key).append(": ").append(escape(value)).append('\n'); //$NON-NLS-1$
        }
    }

    @NotNull
    static String escape(@NotNull String value) {
        String text = value.replace("\\", "\\\\").replace("\r\n", "\n").replace("\n", "\\n"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
        // The blanks around a value are trimmed when it is read; a CHAR column's value has them
        int start = 0;
        while (start < text.length() && text.charAt(start) == ' ') {
            start++;
        }
        int end = text.length();
        while (end > start && text.charAt(end - 1) == ' ') {
            end--;
        }
        return "\\s".repeat(start) + text.substring(start, end) + "\\s".repeat(text.length() - end); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @NotNull
    static String unescape(@NotNull String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(++i);
                result.append(next == 'n' ? '\n' : next == 's' ? ' ' : next);
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    /**
     * A file name for a query or folder name: characters that file systems refuse become {@code _}, trailing dots and
     * spaces (refused by Windows) are dropped, and the name is kept short enough for deep folder trees.
     */
    @NotNull
    static String toFileName(@NotNull String name) {
        String result = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip(); //$NON-NLS-1$ //$NON-NLS-2$
        if (result.length() > 120) {
            result = result.substring(0, GeneralUtils.characterEnd(result, 120)).strip();
        }
        while (result.endsWith(".") || result.endsWith(" ")) { //$NON-NLS-1$ //$NON-NLS-2$
            result = result.substring(0, result.length() - 1);
        }
        return result.isEmpty() ? "query" : result; //$NON-NLS-1$
    }
}
