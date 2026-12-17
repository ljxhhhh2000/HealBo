package com.healbo.identity;

import org.springframework.data.mongodb.repository.MongoRepository;

interface LoginFailureRepository extends MongoRepository<LoginAttempts.Failures, String> {}
