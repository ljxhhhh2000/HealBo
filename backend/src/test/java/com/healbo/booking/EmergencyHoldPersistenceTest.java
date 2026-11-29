package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest
@Import(EmergencyHoldService.class)
@Testcontainers
class EmergencyHoldPersistenceTest {
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired
    private EmergencyHoldRepository repository;

    @Autowired
    private EmergencyHoldService service;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanHolds() {
        repository.deleteAll();
    }

    @AfterEach
    void cleanHoldsAfterTest() {
        repository.deleteAll();
    }

    @Test
    void emergencyHoldSurvivesServiceRestartAndSafeTriageRecordsClearance() {
        service.recordEmergency("synthetic-patient-1", "DETERMINISTIC_RULE");

        EmergencyHoldService restarted = new EmergencyHoldService(repository);
        assertThat(restarted.isBlocked("synthetic-patient-1")).isTrue();

        restarted.clearAfterSafeTriage("synthetic-patient-1", Instant.now().plusSeconds(1));

        EmergencyHoldService afterClearance = new EmergencyHoldService(repository);
        assertThat(afterClearance.isBlocked("synthetic-patient-1")).isFalse();
        assertThat(repository.findByPatientId("synthetic-patient-1")).hasValueSatisfying(hold -> {
            assertThat(hold.getState()).isEqualTo(EmergencyHoldState.CLEARED);
            assertThat(hold.getHeldAt()).isNotNull();
            assertThat(hold.getClearedAt()).isAfterOrEqualTo(hold.getHeldAt());
            assertThat(hold.getClearanceReason()).isEqualTo("SAFE_TRIAGE_CONFIRMED");
        });
    }

    @Test
    void newEmergencyReactivatesClearedDurableHoldWithoutStaleVersionFailure() {
        service.recordEmergency("synthetic-patient-1", "DETERMINISTIC_RULE");
        service.clearAfterSafeTriage("synthetic-patient-1", Instant.now().plusSeconds(1));
        Instant beforeSecondEmergency = Instant.now().truncatedTo(ChronoUnit.MICROS);

        service.recordEmergency("synthetic-patient-1", "MODEL_FLAG");

        EmergencyHoldService restarted = new EmergencyHoldService(repository);
        assertThat(restarted.isBlocked("synthetic-patient-1")).isTrue();
        assertThat(repository.findByPatientId("synthetic-patient-1")).hasValueSatisfying(hold -> {
            assertThat(hold.getState()).isEqualTo(EmergencyHoldState.ACTIVE);
            assertThat(hold.getReason()).isEqualTo("MODEL_FLAG");
            assertThat(hold.getHeldAt()).isAfterOrEqualTo(beforeSecondEmergency);
            assertThat(hold.getClearedAt()).isNull();
            assertThat(hold.getClearanceReason()).isNull();
        });
    }

    @Test
    void clearedStateRequiresClearanceTimestampAndReason() {
        repository.saveAndFlush(EmergencyHold.active(
            "synthetic-patient-1", "MODEL_FLAG", Instant.now()));

        assertThatThrownBy(() -> jdbc.update(
            "UPDATE emergency_hold SET state = 'CLEARED' WHERE patient_id = ?",
            "synthetic-patient-1"))
            .isInstanceOf(DataAccessException.class)
            .hasMessageContaining("chk_emergency_hold_clearance");
    }
}
