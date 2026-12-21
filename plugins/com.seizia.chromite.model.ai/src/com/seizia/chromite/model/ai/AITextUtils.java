/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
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
package com.seizia.chromite.model.ai;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPDataSource;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.ai.engine.AIDatabaseContext;
import com.seizia.chromite.model.ai.impl.LinkPosition;
import com.seizia.chromite.model.ai.impl.MessageChunk;
import com.seizia.chromite.model.ai.registry.AIAssistantRegistry;
import com.seizia.chromite.model.app.DBPProject;
import com.seizia.chromite.model.impl.sql.BasicSQLDialect;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.sql.SQLConstants;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSObject;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.ArrayUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// All these ideally should be a part of a given AI engine
/**
 * Text helpers of the AI features: code blocks and links of a model's answer, and cuts of texts.
 *
 * 설계: AI 번들에서 글을 글자 수로 자르는 곳(도구 결과의 칸 한도, 목록의 글, 실행기의 자르기, 대화 기록 줄이기, 감사 기록의 인수, XLSX 칸,
 * 오류 글)은 모두 {@link #characterEnd}로 자르는 곳을 정한다. 두 반쪽 문자(UTF-16 서로게이트 쌍) 사이에서 자르면 반쪽이 남는데, 그것은
 * 유니코드가 아니라서 UTF-8로 쓸 때 {@code ?}로 바뀌거나(요청 본문, XLSX 파일) 쓰기가 실패하고(감사 기록 줄) 제공자가 요청을 거절할 수 있다.
 * 규칙을 한 곳에 두어 자르는 곳마다 따로 고치지 않게 한다.
 *
 * 변경 이력:
 * - 2026-12-21 {@link #characterEnd}: 모델에 가는 글을 자르는 곳이 두 반쪽 문자를 가르지 않게 하는 한 규칙(결함 653,
 *   docs/chromite/ai-agent.md "두 반쪽 문자를 가르지 않는 자르기")
 * - 2026-12-21 모델에 가지 않는 글(감사 기록의 인수, XLSX 칸, 오류 글, 날짜 값의 앞 10자)도 이 규칙으로 자름 (결함 654, 같은 절)
 * - 2026-12-21 {@link #characterEnd}의 규칙을 model 번들의 {@code GeneralUtils.characterEnd}로 옮기고 그것을 부름: 다른 번들의 화면도 같은
 *   규칙으로 자른다(결함 656, docs/chromite/swing-frontend.md "화면 글을 자르는 곳의 두 반쪽 문자")
 */
public class AITextUtils {
    private static final Log log = Log.getLog(AITextUtils.class);
    public static final String SQL_LANGUAGE_ID = "sql";

    private static final Pattern MARKDOWN_LINK_PARSER = Pattern.compile("\\[([^]]+)]\\(([^)]+)\\)");
    private static final Pattern URL_PARSER = Pattern.compile("\\b(https?://|ftp://)[^\\s<>\"{}|\\\\^`\\[\\]]+");
    public static final String CODE_BLOCK_MARK = "```";

    private AITextUtils() {
        // prevents instantiation
    }

    // Matches ```<optional language>\n ... \n```
    private static final Pattern CODE_BLOCK_PATTERN =
        Pattern.compile("```[\\w+]*\\R([\\s\\S]*?)\\R```");

    /**
     * Extracts the contents of the first Markdown code block in the input.
     * If the code ends with a semicolon, it's removed.
     *
     * @param markdown the full Markdown string
     * @return the inner code without trailing semicolon, or an empty string if none found
     */
    public static String extractCode(String markdown) {
        Matcher matcher = CODE_BLOCK_PATTERN.matcher(markdown);
        if (matcher.find()) {
            String code = matcher.group(1).trim();
            // Remove trailing semicolon if present
            if (code.endsWith(";")) {
                code = code.substring(0, code.length() - 1);
            }
            return code;
        }

        return markdown;
    }


    @NotNull
    public static String convertToSQL(
        @NotNull AIMessage prompt,
        @NotNull MessageChunk[] response,
        @Nullable DBPDataSource dataSource
    ) {
        final StringBuilder builder = new StringBuilder();

        if (DBWorkbench.getPlatform().getPreferenceStore().getBoolean(AIConstants.AI_INCLUDE_SOURCE_TEXT_IN_QUERY_COMMENT)) {
            builder.append(SQLUtils.generateCommentLine(dataSource, prompt.getContent()));
        }

        for (MessageChunk chunk : response) {
            if (chunk instanceof MessageChunk.Code code) {
                builder.append(code.text()).append(System.lineSeparator());
            } else if (chunk instanceof MessageChunk.Text text) {
                builder.append(SQLUtils.generateCommentLine(dataSource, text.text()));
            }
        }

        return builder.toString().trim();
    }

    @NotNull
    public static MessageChunk[] splitIntoChunks(@NotNull String text, boolean parseLinks) {
        return splitIntoChunks(BasicSQLDialect.INSTANCE, text, parseLinks);
    }

    @NotNull
    public static MessageChunk[] splitIntoChunks(@NotNull SQLDialect dialect, @NotNull String text, boolean parseLinks) {
        final List<MessageChunk> chunks = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        String codeBlockTag = null;

        for (String line : text.lines().toArray(String[]::new)) {
            int markIndex = line.indexOf(CODE_BLOCK_MARK);
            if (markIndex >= 0) {
                if (markIndex > 0) {
                    String tail = line.substring(0, markIndex);
                    buffer.append(tail.trim());
                }
                // Add pending chunk
                if (!buffer.isEmpty()) {
                    if (codeBlockTag != null) {
                        chunks.add(new MessageChunk.Code(buffer.toString(), codeBlockTag));
                    } else if (parseLinks){
                        addTextWithLinks(chunks, buffer.toString());
                    } else {
                        chunks.add(new MessageChunk.Text(buffer.toString(), List.of()));
                    }

                    buffer.setLength(0);
                }

                if (codeBlockTag != null) {
                    codeBlockTag = null;
                } else {
                    codeBlockTag = line.substring(markIndex + 3);
                }

                continue;
            } else if (codeBlockTag == null && !SQLUtils.isCommentLine(dialect, line)) {
                String firstKeyword = SQLUtils.getFirstKeyword(dialect, line);
                if (firstKeyword != null && ArrayUtils.contains(SQLConstants.QUERY_KEYWORDS, firstKeyword)) {
                    codeBlockTag = SQL_LANGUAGE_ID;
                }
            }

            if (!buffer.isEmpty()) {
                buffer.append('\n');
            }

            buffer.append(line);
        }

        // Add last chunk
        if (!buffer.isEmpty()) {
            if (codeBlockTag != null) {
                chunks.add(new MessageChunk.Code(buffer.toString(), codeBlockTag));
            } else if (parseLinks) {
                addTextWithLinks(chunks, buffer.toString());
            } else {
                chunks.add(new MessageChunk.Text(buffer.toString(), List.of()));
            }
        }

        return chunks.toArray(MessageChunk[]::new);
    }

    private static void addTextWithLinks(
        @NotNull List<MessageChunk> chunks,
        @NotNull String text
    ) {
        List<LinkPosition> links = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        int lastEnd = 0;

        List<MatchInfo> allMatches = new ArrayList<>();

        Matcher markdownMatcher = MARKDOWN_LINK_PARSER.matcher(text);
        while (markdownMatcher.find()) {
            allMatches.add(new MatchInfo(
                markdownMatcher.start(),
                markdownMatcher.end(),
                markdownMatcher.group(1),
                markdownMatcher.group(2),
                true
            ));
        }

        Matcher urlMatcher = URL_PARSER.matcher(text);
        while (urlMatcher.find()) {
            allMatches.add(new MatchInfo(
                urlMatcher.start(),
                urlMatcher.end(),
                urlMatcher.group(),
                urlMatcher.group(),
                false
            ));
        }

        allMatches.sort(Comparator.comparingInt(a -> a.start));

        for (MatchInfo match : allMatches) {
            if (match.start < lastEnd) {
                continue;
            }

            if (match.start > lastEnd) {
                buffer.append(text, lastEnd, match.start);
            }

            links.add(new LinkPosition(buffer.length(), match.displayText.length(), match.url));
            buffer.append(match.displayText);

            lastEnd = match.end;
        }

        if (lastEnd < text.length()) {
            buffer.append(text, lastEnd, text.length());
        }

        if (links.isEmpty()) {
            chunks.add(new MessageChunk.Text(text, List.of()));
        } else {
            chunks.add(new MessageChunk.Text(buffer.toString(), links));
        }
    }

    private static class MatchInfo {
        final int start;
        final int end;
        final String displayText;
        final String url;
        final boolean isMarkdown;

        MatchInfo(int start, int end, String displayText, String url, boolean isMarkdown) {
            this.start = start;
            this.end = end;
            this.displayText = displayText;
            this.url = url;
            this.isMarkdown = isMarkdown;
        }
    }


    @NotNull
    public static List<DBSObject> loadCustomEntities(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPDataSource dataSource,
        @NotNull Set<String> ids
    ) {
        monitor.beginTask("Load custom entities", ids.size());
        try {
            return loadCheckedEntitiesById(monitor, dataSource.getContainer().getProject(), ids);
        } catch (Exception e) {
            log.debug(e);
            return List.of();
        } finally {
            monitor.done();
        }
    }

    @NotNull
    private static List<DBSObject> loadCheckedEntitiesById(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBPProject project,
        @NotNull Set<String> ids
    ) throws DBException {
        final List<DBSObject> output = new ArrayList<>();

        for (String id : ids) {
            try {
                DBSObject object = DBUtils.findObjectById(monitor, project, id);
                if (object != null) {
                    output.add(object);
                }
            } catch (DBException e) {
                log.debug("Error loading object '" + id + "': " + e.getMessage());
            }
            monitor.worked(1);
        }

        return output;
    }

    public static MessageChunk[] processAndSplitCompletion(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIDatabaseContext context,
        @NotNull AISqlFormatter sqlFormatter,
        @NotNull String text
    ) {
        String processedCompletion = sqlFormatter.formatGeneratedQuery(
            monitor,
            context.getExecutionContext().getDataSource(),
            text
        );

        return splitIntoChunks(
            SQLUtils.getDialectFromDataSource(context.getExecutionContext().getDataSource()),
            processedCompletion,
            true
        );
    }

    @NotNull
    public static String extractGeneratedSqlQuery(
        @NotNull DBRProgressMonitor monitor,
        @NotNull AIDatabaseContext dbContext,
        @NotNull AIMessage userMessage,
        @NotNull String result
    ) throws DBException {
        AISqlFormatter sqlFormatter = AIAssistantRegistry.getInstance().getDescriptor().createSqlFormatter();
        MessageChunk[] messageChunks = processAndSplitCompletion(
            monitor,
            dbContext,
            sqlFormatter,
            result
        );

        return convertToSQL(
            userMessage,
            messageChunks,
            dbContext.getExecutionContext().getDataSource()
        );
    }

    /**
     * Where a cut of a text after its first {@code end} characters ends without splitting a character of two halves (a
     * UTF-16 surrogate pair): {@code end}, or {@code end - 1} when the characters at {@code end - 1} and {@code end} are
     * such a pair. A cut there keeps one character less.
     * <p>
     * The rule itself is {@link GeneralUtils#characterEnd}: the AI bundles and the screens of the other bundles cut by
     * the same rule, kept in one place.
     */
    public static int characterEnd(@NotNull CharSequence text, int end) {
        return GeneralUtils.characterEnd(text, end);
    }
}
