package com.healbo.conversation;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class MongoChatMemoryStore implements ChatMemoryStore {
    private final MessageRepository messages;

    public MongoChatMemoryStore(MessageRepository messages) {
        this.messages = messages;
    }

    @Override
    public synchronized List<ChatMessage> getMessages(Object memoryId) {
        return messages.findByConversationIdOrderByCreatedAtAscIdAsc(conversationId(memoryId)).stream()
            .map(this::toChatMessage)
            .toList();
    }

    @Override
    public synchronized void updateMessages(Object memoryId, List<ChatMessage> messages) {
        String conversationId = conversationId(memoryId);
        List<MessageDocument> existing = this.messages.findByConversationIdOrderByCreatedAtAscIdAsc(conversationId);
        List<MessageDocument> updated = new ArrayList<>();
        Instant lastCreatedAt = existing.isEmpty() ? Instant.MIN : existing.getLast().getCreatedAt();
        int searchFrom = 0;
        for (ChatMessage message : messages) {
            MessageDocument document = toDocument(conversationId, message);
            // LangChain4j tool execution messages have no normal text role. The final
            // textual user/assistant turn is still persisted, as required for chat history.
            if (document == null) {
                continue;
            }
            // Match forwards so repeated identical answers retain their chronological
            // occurrence, identity, and own citation metadata when the window slides.
            int start = document.getRole() == MessageDocument.Role.SYSTEM ? 0 : searchFrom;
            boolean matched = false;
            for (int i = start; i < existing.size(); i++) {
                MessageDocument previous = existing.get(i);
                if (previous.getRole() == document.getRole()
                        && previous.getContent().equals(document.getContent())) {
                    copyPersistenceIdentity(previous, document);
                    searchFrom = Math.max(searchFrom, i + 1);
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                // Mongo date precision can tie within one millisecond. Give each new
                // document a logical millisecond step so persisted ordering is stable.
                lastCreatedAt = document.getCreatedAt().isAfter(lastCreatedAt)
                    ? document.getCreatedAt() : lastCreatedAt.plusMillis(1);
                document.setCreatedAt(lastCreatedAt);
            }
            updated.add(document);
        }
        this.messages.deleteAllByConversationId(conversationId);
        this.messages.saveAll(updated);
    }

    @Override
    public synchronized void deleteMessages(Object memoryId) {
        messages.deleteAllByConversationId(conversationId(memoryId));
    }

    private ChatMessage toChatMessage(MessageDocument document) {
        return switch (document.getRole()) {
            case USER -> UserMessage.from(document.getContent());
            case ASSISTANT -> AiMessage.from(document.getContent());
            case SYSTEM -> SystemMessage.from(document.getContent());
        };
    }

    private MessageDocument toDocument(String conversationId, ChatMessage message) {
        if (message instanceof UserMessage user) {
            return MessageDocument.user(conversationId, user.singleText());
        }
        if (message instanceof SystemMessage system) {
            return MessageDocument.system(conversationId, system.text());
        }
        if (message instanceof AiMessage assistant && !assistant.hasToolExecutionRequests()) {
            return MessageDocument.assistant(conversationId, assistant.text());
        }
        return null;
    }

    private static void copyPersistenceIdentity(MessageDocument source, MessageDocument target) {
        target.preservePersistenceIdentity(source.getId(), source.getCreatedAt(), source.getMetadata());
    }

    private static String conversationId(Object memoryId) {
        if (memoryId == null || memoryId.toString().isBlank()) {
            throw new IllegalArgumentException("Conversation memory ID is required");
        }
        return memoryId.toString();
    }
}
