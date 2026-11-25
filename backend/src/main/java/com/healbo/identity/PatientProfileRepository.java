package com.healbo.identity;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface PatientProfileRepository extends MongoRepository<PatientProfileDocument, String> {
    Optional<PatientProfileDocument> findByUserId(String userId);
}
