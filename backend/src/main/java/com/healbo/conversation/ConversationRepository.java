package com.healbo.conversation;

import java.util.List;
import java.time.Instant;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ConversationRepository extends MongoRepository<ConversationDocument, String> {
    List<ConversationDocument> findByPatientIdOrderByCreatedAtAscIdAsc(String patientId);
    String ACTIVE = "{ '_id': ?0, 'patientId': ?1, 'removed': { '$ne': true } }";

    @Query(value = "{ 'patientId': ?0, 'removed': { '$ne': true } }", sort = "{ 'updatedAt': -1, '_id': 1 }")
    List<ConversationDocument> recent(String patientId, Pageable page);

    @Query(value = "{ 'patientId': ?0, 'removed': { '$ne': true }, '$or': ["
        + "{'updatedAt': {'$lt': ?1}}, {'updatedAt': ?1, '_id': {'$gt': ?2}} ] }",
        sort = "{ 'updatedAt': -1, '_id': 1 }")
    List<ConversationDocument> older(String patientId, Instant updatedAt, String id, Pageable page);

    @Query(ACTIVE)
    @Update("{ '$set': { 'title': ?2, 'updatedAt': ?3 } }")
    long rename(String id, String patientId, String title, Instant time);

    @Query(ACTIVE)
    @Update("{ '$set': { 'removed': true } }")
    long removeOwned(String id, String patientId);

    @Query("{ '_id': ?0, 'patientId': ?1, 'removed': true }")
    @Update("{ '$unset': { 'removed': '' } }")
    long restoreOwned(String id, String patientId);

    @Query(ACTIVE)
    @Update("{ '$max': { 'updatedAt': ?2 } }")
    long touchOwned(String id, String patientId, Instant time);

    @Query(value = "{ 'patientId': ?0, 'removed': { '$ne': true } }", sort = "{ 'updatedAt': -1, '_id': 1 }")
    List<ConversationDocument> findByPatientIdOrderByUpdatedAtDescIdAsc(String patientId);
}
