package com.healbo.conversation;

import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ConversationRepository extends MongoRepository<ConversationDocument, String> {
    List<ConversationDocument> findByPatientIdOrderByCreatedAtAscIdAsc(String patientId);
    List<ConversationDocument> findByPatientIdOrderByUpdatedAtDescIdAsc(String patientId);
}
