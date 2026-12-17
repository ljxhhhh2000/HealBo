package com.healbo.identity;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface UserRepository extends MongoRepository<UserDocument, String> {
    Optional<UserDocument> findByUsername(String username);
    Optional<UserDocument> findByPhone(String phone);
    boolean existsByRolesContaining(String role);
    boolean existsByUsername(String username);
}
