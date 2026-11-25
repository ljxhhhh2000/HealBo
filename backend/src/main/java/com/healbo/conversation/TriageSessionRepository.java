package com.healbo.conversation;

import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface TriageSessionRepository extends MongoRepository<TriageSessionDocument, String> {
    List<TriageSessionDocument> findByPatientIdOrderByCreatedAtDesc(String patientId);
}
