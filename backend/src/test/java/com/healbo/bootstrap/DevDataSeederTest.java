package com.healbo.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.healbo.booking.AuditService;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.DoctorRepository;
import com.healbo.identity.PatientProfileRepository;
import com.healbo.identity.UserDocument;
import com.healbo.identity.UserRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("seed-test")
@Testcontainers
class DevDataSeederTest {
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Container
    static MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.data.mongodb.uri", () -> mongo.getConnectionString() + "/test");
    }

    @Autowired
    UserRepository users;

    @Autowired
    PatientProfileRepository patientProfiles;

    @Autowired
    DepartmentRepository departments;

    @Autowired
    DoctorRepository doctors;

    @Autowired
    @Qualifier("seedData")
    org.springframework.boot.CommandLineRunner seedData;

    @Autowired
    MongoTemplate mongoTemplate;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    AuditService audit;

    @Test
    void upgradesLegacyTestAccountAndInitializesOnlyFirstAdmin() {
        var collection = mongoTemplate.getCollection("users");
        var legacy = new org.bson.Document("username", "old-patient")
            .append("passwordHash", "existing").append("roles", List.of("PATIENT")).append("enabled", true);
        collection.insertOne(legacy);
        try {
            new AccountBootstrap(mongoTemplate, users, encoder, audit, "First@example.com", "FirstPwd.1").run(null);
            new AccountBootstrap(mongoTemplate, users, encoder, audit, "Other@example.com", "OtherPwd.1").run(null);
            UserDocument patient = users.findByUsername("old-patient@legacy.invalid").orElseThrow();
            assertThat(patient.getId()).isEqualTo(legacy.getObjectId("_id").toHexString());
            assertThat(patient.getPasswordHash()).isEqualTo("existing");
            patient.disable();
            assertThat(users.save(patient).isEnabled()).isFalse();
            assertThat(users.findByUsername("First@example.com")).isPresent();
            assertThat(users.findByUsername("Other@example.com")).isEmpty();
        } finally {
            users.deleteAll();
        }
    }

    @Test
    void seedsRequiredDataOnlyOnceWithoutOverwritingExistingUsers() throws Exception {
        assertThat(users.count()).isZero();
        assertThat(patientProfiles.count()).isZero();

        List<Department> seededDepartments = departments.findAll();
        assertThat(seededDepartments).extracting(Department::getName)
            .containsExactlyInAnyOrder("内科", "外科", "儿科", "风湿免疫科");
        assertThat(seededDepartments).allMatch(Department::isActive);
        assertThat(doctors.count()).isEqualTo(4);
        assertThat(seededDepartments).allSatisfy(department ->
            assertThat(doctors.findByDepartmentIdAndActiveTrue(department.getId()))
                .hasSize(1)
                .allMatch(doctor -> doctor.isActive() && doctor.getSpecialty().equals(department.getName()))
        );

        seedData.run();
        assertThat(users.count()).isZero();
        assertThat(departments.count()).isEqualTo(4);
        assertThat(doctors.count()).isEqualTo(4);
    }
}
