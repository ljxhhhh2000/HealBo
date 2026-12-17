package com.healbo.conversation;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface MessageRepository extends MongoRepository<MessageDocument, String> {
    List<MessageDocument> findByConversationIdOrderByCreatedAtAscIdAsc(String conversationId);
    List<MessageDocument> findTop18ByConversationIdOrderByCreatedAtDescIdDesc(String conversationId);
    Optional<MessageDocument> findTopByConversationIdAndRoleOrderByCreatedAtDescIdDesc(
        String conversationId, MessageDocument.Role role);
    void deleteAllByConversationId(String conversationId);
}
