package com.healbo.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class MongoChatMemoryStoreTest {
    private final MessageRepository repository = mock(MessageRepository.class);
    private final List<MessageDocument> persisted = new ArrayList<>();
    private final MongoChatMemoryStore store = new MongoChatMemoryStore(repository);

    MongoChatMemoryStoreTest() {
        when(repository.findByConversationIdOrderByCreatedAtAscIdAsc(anyString()))
            .thenAnswer(invocation -> persisted.stream()
                .filter(message -> message.getConversationId().equals(invocation.getArgument(0)))
                .sorted(java.util.Comparator.comparing(MessageDocument::getCreatedAt)
                    .thenComparing(MessageDocument::getId))
                .toList());
        doAnswer(invocation -> {
            String id = invocation.getArgument(0);
            persisted.removeIf(message -> message.getConversationId().equals(id));
            return null;
        }).when(repository).deleteAllByConversationId(anyString());
        when(repository.saveAll(any())).thenAnswer(invocation -> {
            List<MessageDocument> messages = invocation.getArgument(0);
            for (MessageDocument message : messages) {
                if (message.getId() == null) {
                    ReflectionTestUtils.setField(message, "id", "m" + java.util.UUID.randomUUID());
                }
                persisted.removeIf(existing -> existing.getId().equals(message.getId()));
                persisted.add(message);
            }
            return messages;
        });
    }

    @Test
    void roundTripsTextMessagesAndPreservesMetadataOnWindowUpdates() {
        store.updateMessages("c1", List.of(
            SystemMessage.from("system"),
            UserMessage.from("question"),
            AiMessage.from("answer")
        ));
        MessageDocument assistant = persisted.stream()
            .filter(message -> message.getRole() == MessageDocument.Role.ASSISTANT)
            .findFirst().orElseThrow();
        assistant.setMetadata(Map.of("traceId", "trace-1"));

        store.updateMessages("c1", List.of(
            SystemMessage.from("system"),
            UserMessage.from("question"),
            AiMessage.from("answer"),
            UserMessage.from("next question")
        ));

        List<ChatMessage> loaded = store.getMessages("c1");
        assertThat(loaded).containsExactly(
            SystemMessage.from("system"),
            UserMessage.from("question"), AiMessage.from("answer"),
            UserMessage.from("next question")
        );
        assertThat(persisted).filteredOn(message -> message.getRole() == MessageDocument.Role.ASSISTANT)
            .singleElement().satisfies(message -> {
                assertThat(message.getId()).isEqualTo(assistant.getId());
                assertThat(message.getMetadata()).containsEntry("traceId", "trace-1");
            });
    }

    @Test
    void repeatedAssistantTextKeepsChronologicalOrderAndLatestMetadataAfterEviction() {
        store.updateMessages("c1", List.of(
            UserMessage.from("question-1"), AiMessage.from("same answer"),
            UserMessage.from("question-2"), AiMessage.from("same answer")
        ));
        MessageDocument latest = persisted.stream()
            .filter(message -> message.getRole() == MessageDocument.Role.ASSISTANT)
            .max(java.util.Comparator.comparing(MessageDocument::getCreatedAt)).orElseThrow();
        latest.setMetadata(Map.of("traceId", "latest-trace"));

        store.updateMessages("c1", List.of(
            UserMessage.from("question-2"), AiMessage.from("same answer"),
            UserMessage.from("question-3"), AiMessage.from("same answer")
        ));

        assertThat(store.getMessages("c1")).containsExactly(
            UserMessage.from("question-2"), AiMessage.from("same answer"),
            UserMessage.from("question-3"), AiMessage.from("same answer")
        );
        assertThat(persisted.stream()
            .filter(message -> message.getRole() == MessageDocument.Role.ASSISTANT)
            .min(java.util.Comparator.comparing(MessageDocument::getCreatedAt)).orElseThrow().getMetadata())
            .containsEntry("traceId", "latest-trace");
    }

    @Test
    void deletesOnlyTheRequestedConversation() {
        store.updateMessages("c1", List.of(UserMessage.from("one")));
        store.updateMessages("c2", List.of(UserMessage.from("two")));

        store.deleteMessages("c1");

        assertThat(store.getMessages("c1")).isEmpty();
        assertThat(store.getMessages("c2")).containsExactly(UserMessage.from("two"));
    }

    @Test
    void providerUsesMongoStoreAndLimitsHistoryToTwentyMessages() throws Exception {
        ChatMemoryProvider provider = new ChatMemoryConfig().chatMemoryProvider(store);
        MessageWindowChatMemory memory = (MessageWindowChatMemory) provider.get("c1");
        for (int i = 0; i < 22; i++) {
            memory.add(UserMessage.from("message-" + i));
        }

        assertThat(memory.id()).isEqualTo("c1");
        assertThat(memory.messages()).hasSize(20);
        assertThat(memory.messages().getFirst()).isEqualTo(UserMessage.from("message-2"));
        assertThat(persisted).hasSize(20);
    }
}
