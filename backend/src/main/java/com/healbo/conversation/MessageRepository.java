package com.healbo.conversation;

import java.time.Instant;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.Query;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface MessageRepository extends MongoRepository<MessageDocument, String> {
    List<MessageDocument> findByConversationIdOrderByCreatedAtAscIdAsc(String conversationId);
    List<MessageDocument> findTop18ByConversationIdOrderByCreatedAtDescIdDesc(String conversationId);
    Optional<MessageDocument> findTopByConversationIdAndRoleOrderByCreatedAtDescIdDesc(
        String conversationId, MessageDocument.Role role);
    String NEWEST_FIRST = "{ 'createdAt': -1, '_id': -1 }";

    @Query(value = "{ 'conversationId': ?0 }", sort = NEWEST_FIRST)
    List<MessageDocument> recent(String conversationId, Pageable page);

    // $expr also orders string receipt IDs against ObjectIds at the same millisecond.
    @Query(value = "{ 'conversationId': ?0, '$or': [ { 'createdAt': { '$lt': ?1 } }, "
        + "{ 'createdAt': ?1, '$expr': { '$lt': ['$_id', ?2] } } ] }", sort = NEWEST_FIRST)
    List<MessageDocument> older(String conversationId, Instant time, Object id, Pageable page);

    @Query(value = "{ 'conversationId': ?0, 'metadata.triage': { '$ne': null } }", sort = NEWEST_FIRST)
    List<MessageDocument> triageHistory(String conversationId, Pageable page);

    void deleteAllByConversationId(String conversationId);
}
