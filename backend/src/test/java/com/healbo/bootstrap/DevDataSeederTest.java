package com.healbo.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.DoctorRepository;
import com.healbo.identity.PatientProfileDocument;
import com.healbo.identity.PatientProfileRepository;
import com.healbo.identity.UserDocument;
import com.healbo.identity.UserRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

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

    @Test
    void seedsRequiredDataOnlyOnceWithoutOverwritingExistingUsers() throws Exception {
        BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
        UserDocument patient = users.findByUsername("patient01").orElseThrow();
        UserDocument admin = users.findByUsername("admin01").orElseThrow();

        assertThat(users.count()).isEqualTo(2);
        assertThat(patient.isEnabled()).isTrue();
        assertThat(patient.getRoles()).containsExactly("PATIENT");
        assertThat(passwordEncoder.matches("Patient@123", patient.getPasswordHash())).isTrue();
        assertThat(admin.isEnabled()).isTrue();
        assertThat(admin.getRoles()).containsExactly("ADMIN");
        assertThat(passwordEncoder.matches("Admin@123", admin.getPasswordHash())).isTrue();
        assertThat(admin.getPasswordHash()).startsWith("$2");

        PatientProfileDocument profile = patientProfiles.findByUserId(patient.getId()).orElseThrow();
        assertThat(patientProfiles.count()).isEqualTo(1);
        assertThat(profile.getDisplayName()).isEqualTo("测试患者");
        assertThat(profile.getPhoneMasked()).isNull();
        assertThat(profile.getBirthDate()).isNull();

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

        String patientId = patient.getId();
        String adminId = admin.getId();
        String patientHash = patient.getPasswordHash();
        String adminHash = admin.getPasswordHash();
        patient.disable();
        users.save(patient);

        seedData.run();

        assertThat(users.count()).isEqualTo(2);
        assertThat(users.findById(patientId).orElseThrow().isEnabled()).isFalse();
        assertThat(users.findById(patientId).orElseThrow().getPasswordHash()).isEqualTo(patientHash);
        assertThat(users.findById(adminId).orElseThrow().getPasswordHash()).isEqualTo(adminHash);
        assertThat(patientProfiles.count()).isEqualTo(1);
        assertThat(departments.count()).isEqualTo(4);
        assertThat(doctors.count()).isEqualTo(4);
    }
}
