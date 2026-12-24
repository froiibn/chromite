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
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.model.ai.engine.AIModel;
import com.seizia.chromite.model.ai.engine.AIModelFeature;
import com.seizia.chromite.model.ai.engine.openai.dto.OAIMessageFactory;
import com.seizia.chromite.model.ai.engine.openai.dto.legacy.ChatMessage;
import com.seizia.chromite.model.ai.engine.openai.dto.legacy.ChatMessageContent;
import com.seizia.chromite.model.ai.impl.ChatTruncator;
import com.seizia.chromite.model.ai.impl.DummyTokenCounter;
import com.seizia.chromite.model.ai.prompt.AIPromptGenerateSql;
import com.seizia.chromite.model.ai.qm.QMAIChatHistoryMapper;
import com.seizia.chromite.model.ai.qm.QMAIChatMessage;
import com.seizia.chromite.model.data.json.JSONUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class AIImageAttachmentTest {
    private static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aN1cAAAAASUVORK5CYII=";

    @Test
    public void detectsImageFormatFromBytes() {
        AIImageAttachment image = image();
        Assertions.assertEquals("image/png", image.mediaType());
        Assertions.assertArrayEquals(Base64.getDecoder().decode(PNG), image.getBytes());
        Assertions.assertEquals("data:image/png;base64," + PNG, image.toDataUrl());
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> AIImageAttachment.fromBytes("fake.png", "not an image".getBytes(StandardCharsets.UTF_8)));
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> AIImageAttachment.fromBytes("empty.png", new byte[0]));
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> AIImageAttachment.fromBytes("large.png", new byte[AIImageAttachment.MAX_IMAGE_BYTES + 1]));
    }

    @Test
    public void enforcesImageCountInTheModel() {
        Assertions.assertEquals(AIImageAttachment.MAX_IMAGES, AIMessage.userMessage("")
            .withImages(java.util.Collections.nCopies(AIImageAttachment.MAX_IMAGES, image())).getImages().size());
        Assertions.assertThrows(IllegalArgumentException.class, () -> AIMessage.userMessage("")
            .withImages(java.util.Collections.nCopies(AIImageAttachment.MAX_IMAGES + 1, image())));
    }

    @Test
    public void enforcesDecodedSizeIncludingBase64Padding() {
        String data = "A".repeat((AIImageAttachment.MAX_IMAGE_BYTES + 2) / 3 * 4);
        AIImageAttachment boundary = new AIImageAttachment("boundary.png", "image/png", data.substring(0, data.length() - 1) + "=");
        Assertions.assertEquals(AIImageAttachment.MAX_IMAGE_BYTES, boundary.getByteSize());
        Assertions.assertEquals(List.of(boundary), AIMessage.userMessage("").withImages(List.of(boundary)).getImages());
        Assertions.assertThrows(IllegalArgumentException.class, () -> new AIImageAttachment("large.png", "image/png", data));
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> AIMessage.userMessage("").withImages(List.of(boundary, image())));
    }

    @Test
    public void rejectsMalformedBase64BeforeStoringAttachments() {
        for (String data : List.of("=", "A", "A===", "AA=A", "AA==\n", "AA-_", "AA'", "AA\"", "AA<script>")) {
            IllegalArgumentException exception = Assertions.assertThrows(IllegalArgumentException.class,
                () -> new AIImageAttachment("invalid.png", "image/png", data));
            Assertions.assertEquals("Invalid Base64 image data.", exception.getMessage());
        }
    }

    @Test
    public void acceptsPaddedAndUnpaddedBase64WithExactByteSizes() {
        for (String data : List.of("AA==", "AA", "AAA=", "AAA", "AAAA")) {
            byte[] bytes = Base64.getDecoder().decode(data);
            AIImageAttachment attachment = new AIImageAttachment("valid.png", "image/png", data);
            Assertions.assertEquals(bytes.length, attachment.getByteSize());
            Assertions.assertArrayEquals(bytes, attachment.getBytes());
        }
    }

    @Test
    public void rejectsMalformedBase64WhenRestoringJsonAttachments() {
        String stored = JSONUtils.GSON.toJson(Map.of("name", "invalid.png", "mediaType", "image/png", "data", "="));
        Assertions.assertThrows(RuntimeException.class, () -> JSONUtils.GSON.fromJson(stored, AIImageAttachment.class));
    }

    @Test
    public void retainsImagesWhenTruncatingText() {
        List<AIImageAttachment> attachments = new ArrayList<>(List.of(image()));
        AIMessage message = AIMessage.userMessage("Describe this image").withImages(attachments);
        attachments.clear();
        Assertions.assertEquals(1, message.getImages().size());
        Assertions.assertEquals(message.getImages(), message.withContent("Describe").getImages());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> message.getImages().clear());
    }

    @Test
    public void retainsImageOnlyPromptsInTruncatedHistory() throws DBException {
        AIMessage message = AIMessage.userMessage("").withImages(List.of(image()));
        ChatTruncator truncator = ChatTruncator.builder().maxTokens(100).reserveForSystem(20)
            .reserveForReply(20).reserveForOverhead(10).tokenCounter(new DummyTokenCounter()).imageTokenCounter(image -> 30).build();
        List<AIMessage> truncated = truncator.tryTruncate(List.of(
            AIMessage.systemMessage("System context ".repeat(100)), message));
        Assertions.assertNotNull(truncated);
        Assertions.assertTrue(truncated.stream().anyMatch(item -> item.getImages().equals(message.getImages())));
    }

    @Test
    public void namesImageOnlyConversationsAfterTheFirstAttachment() {
        for (String content : List.of("", " \t\n")) {
            AIChatConversation conversation = new AIChatConversation(
                UUID.randomUUID(), "New conversation", new AIPromptGenerateSql(), List.of(), null, 0, null);
            AIImageAttachment firstImage = image();
            AIImageAttachment secondImage = AIImageAttachment.fromBytes("second.png", firstImage.getBytes());
            AIMessage message = AIMessage.userMessage(content).withImages(List.of(firstImage, secondImage));
            conversation.addMessage(message);
            Assertions.assertEquals(firstImage.name(), conversation.getCaption());
            Assertions.assertEquals(content, message.getContent());
            conversation.addMessage(AIMessage.userMessage("Follow-up question"));
            Assertions.assertEquals(firstImage.name(), conversation.getCaption());
        }
    }

    @Test
    public void prefersPromptTextOverImageNameForConversationCaption() {
        AIChatConversation conversation = new AIChatConversation(
            UUID.randomUUID(), "New conversation", new AIPromptGenerateSql(), List.of(), null, 0, null);
        conversation.addMessage(AIMessage.userMessage("Describe this image").withImages(List.of(image())));
        Assertions.assertEquals("Describe this image", conversation.getCaption());
    }

    @Test
    public void serializesBothOpenAiApiFormats() {
        AIMessage message = AIMessage.userMessage("Describe").withImages(List.of(image()));
        var responses = OAIMessageFactory.fromAIMessage(message);
        var content = JSONUtils.GSON.toJsonTree(responses).getAsJsonObject().getAsJsonArray("content");
        Assertions.assertEquals("input_text", content.get(0).getAsJsonObject().get("type").getAsString());
        Assertions.assertEquals("input_image", content.get(1).getAsJsonObject().get("type").getAsString());
        Assertions.assertEquals(image().toDataUrl(), content.get(1).getAsJsonObject().get("image_url").getAsString());
        Assertions.assertEquals("Describe", responses.getFullText());
        var chat = new ChatMessage("user", ChatMessageContent.from(responses), null);
        var chatContent = JSONUtils.GSON.toJsonTree(chat).getAsJsonObject().getAsJsonArray("content");
        Assertions.assertEquals("image_url", chatContent.get(1).getAsJsonObject().get("type").getAsString());
        Assertions.assertEquals(image().toDataUrl(), chatContent.get(1).getAsJsonObject()
            .getAsJsonObject("image_url").get("url").getAsString());
        Assertions.assertEquals("text only", ChatMessageContent.from(AIMessage.userMessage("text only")));
    }

    @Test
    public void restoresImagesFromQueryManagerHistory() {
        AIMessage message = AIMessage.userMessage("Describe").withImages(List.of(image()));
        QMAIChatMessage stored = QMAIChatHistoryMapper.toQMAIChatMessages(List.of(new AIChatMessage(1, message))).getFirst();
        QMAIChatMessage restored = JSONUtils.GSON.fromJson(JSONUtils.GSON.toJson(stored), QMAIChatMessage.class);
        AIMessage restoredMessage = QMAIChatHistoryMapper.toAIMessages(unusedAssistant(), List.of(restored))
            .getFirst().message();
        Assertions.assertEquals(message.getImages(), restoredMessage.getImages());
        Assertions.assertEquals(message.getContent(), restoredMessage.getContent());
        QMAIChatMessage legacy = new QMAIChatMessage(stored.id(), stored.content(), stored.displayMessage(), stored.role(),
            null, null, stored.timestamp(), false, null);
        Assertions.assertTrue(QMAIChatHistoryMapper.toAIMessages(unusedAssistant(), List.of(legacy))
            .getFirst().message().getImages().isEmpty());
    }

    @Test
    public void enablesImageInputByDefaultAndAllowsExplicitOptOut() {
        Assertions.assertTrue(new AIModel("model", 100, Set.of(AIModelFeature.CHAT)).imageInputSupported());
        Assertions.assertFalse(new AIModel("text-model", 100, Set.of(AIModelFeature.CHAT), 0, false).imageInputSupported());
    }

    @NotNull
    private static AIAssistant unusedAssistant() {
        return (AIAssistant) java.lang.reflect.Proxy.newProxyInstance(AIAssistant.class.getClassLoader(),
            new Class<?>[]{AIAssistant.class}, (proxy, method, arguments) -> {
                throw new AssertionError("Unexpected assistant call: " + method.getName());
            });
    }

    @NotNull
    private static AIImageAttachment image() {
        return AIImageAttachment.fromBytes("test.png", Base64.getDecoder().decode(PNG));
    }
}
