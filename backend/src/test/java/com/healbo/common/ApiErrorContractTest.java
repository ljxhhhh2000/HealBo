package com.healbo.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.booking.AuditLogRepository;
import com.healbo.booking.AuditService;
import com.healbo.booking.DoctorScheduleRepository;
import com.healbo.booking.EmergencyHoldService;
import com.healbo.conversation.ConversationRepository;
import com.healbo.conversation.MessageRepository;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.hospital.DoctorRepository;
import com.healbo.identity.UserRepository;
import com.healbo.knowledge.KnowledgeChunkRepository;
import com.healbo.knowledge.KnowledgeDocumentRepository;
import com.healbo.knowledge.KnowledgeIndexService;
import com.healbo.support.HandoffTicketRepository;
import jakarta.servlet.RequestDispatcher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(properties = {
    "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
        + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration,"
        + "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration,"
        + "org.springframework.boot.autoconfigure.data.mongo.MongoDataAutoConfiguration,"
        + "org.springframework.boot.autoconfigure.data.mongo.MongoRepositoriesAutoConfiguration"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({ApiErrorContractTest.ContractTestConfiguration.class, com.healbo.identity.LoginTestConfiguration.class})
class ApiErrorContractTest {
    private static final String TRACE_HEADER = "X-Trace-Id";
    private static final String TRACE_VALUE = "review-trace-404";
    private static final String MESSAGE_HEADER = "message";

    @MockitoBean
    private com.healbo.bootstrap.AccountBootstrap accountBootstrap;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserRepository users;

    @MockitoBean
    private DepartmentRepository departments;

    @MockitoBean
    private DoctorRepository doctors;

    @MockitoBean
    private DoctorScheduleRepository doctorSchedules;

    @MockitoBean
    private AuditLogRepository auditLogs;

    @MockitoBean
    private AuditService auditService;

    @MockitoBean
    private EmergencyHoldService emergencyHolds;

    @MockitoBean
    private com.healbo.booking.AppointmentService appointmentService;

    @MockitoBean
    private com.healbo.booking.CancellationService cancellationService;

    @MockitoBean
    private KnowledgeChunkRepository knowledgeChunks;

    @MockitoBean
    private KnowledgeDocumentRepository knowledgeDocuments;

    @MockitoBean
    private KnowledgeIndexService knowledgeIndexService;

    @MockitoBean
    private ConversationRepository conversations;

    @MockitoBean
    private MessageRepository messages;

    @MockitoBean
    private TriageSessionRepository triageSessions;

    @MockitoBean
    private HandoffTicketRepository handoffTickets;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void authenticatedUnknownRouteReturnsFourFieldNotFoundContractAndPreservesTrace() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(get("/missing-route")
                .header(TRACE_HEADER, TRACE_VALUE)
                .with(user("tester")))
            .andExpect(status().isNotFound())
            .andReturn();

        JsonNode error = assertErrorContract(
            result, 404, "NOT_FOUND", before, Instant.now(), TRACE_VALUE);
        assertThat(error.path(MESSAGE_HEADER).asText()).isNotBlank();
    }

    @Test
    void unauthenticatedRequestReturnsFourFieldContractAndGeneratesTrace() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(get("/missing-route")
                .header(TRACE_HEADER, " "))
            .andExpect(status().isUnauthorized())
            .andReturn();

        JsonNode error = assertErrorContract(result, 401, "UNAUTHORIZED", before, Instant.now(), null);
        assertThat(UUID.fromString(error.path("traceId").asText())).isNotNull();
        assertThat(error.path(MESSAGE_HEADER).asText()).isNotBlank();
    }

    @Test
    void unsupportedMethodReturnsCommonMvcErrorContract() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(post("/test/method")
                .with(csrf())
                .with(user("tester")))
            .andExpect(status().isMethodNotAllowed())
            .andReturn();

        assertErrorContract(result, 405, "METHOD_NOT_ALLOWED", before, Instant.now(), null);
    }

    @Test
    void invalidRequestReturnsValidationFieldDetails() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(post("/test/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\",\"quantity\":0}")
                .with(csrf())
                .with(user("tester")))
            .andExpect(status().isBadRequest())
            .andReturn();

        JsonNode error = assertErrorContract(
            result, 400, "VALIDATION_ERROR", before, Instant.now(), null, true);
        JsonNode fieldErrors = error.path("fieldErrors");
        assertThat(fieldErrors.has("name")).isTrue();
        assertThat(fieldErrors.has("quantity")).isTrue();
        assertThat(error.size()).isEqualTo(5);
    }

    @Test
    void unexpectedExceptionReturnsSafeInternalErrorContract() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(get("/test/unexpected")
                .header(TRACE_HEADER, TRACE_VALUE)
                .with(user("tester")))
            .andExpect(status().isInternalServerError())
            .andReturn();

        JsonNode error = assertErrorContract(result, 500, "INTERNAL_ERROR", before, Instant.now(), TRACE_VALUE);
        assertThat(error.path(MESSAGE_HEADER).asText()).doesNotContain("sensitive-details");
    }

    @Test
    void accessDeniedReturnsForbiddenContract() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(get("/test/forbidden")
                .with(user("tester")))
            .andExpect(status().isForbidden())
            .andReturn();

        assertErrorContract(result, 403, "FORBIDDEN", before, Instant.now(), null);
    }

    @Test
    void responseStatusExceptionPreservesStatusWithCommonContract() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(get("/test/conflict")
                .with(user("tester")))
            .andExpect(status().isConflict())
            .andReturn();

        assertErrorContract(result, 409, "CONFLICT", before, Instant.now(), null);
    }

    @Test
    void residualErrorDispatchReturnsCommonContractWithoutLeakingException() throws Exception {
        Instant before = Instant.now();

        MvcResult result = mockMvc.perform(get("/error")
                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("internal-details"))
                .with(user("tester")))
            .andExpect(status().isInternalServerError())
            .andReturn();

        JsonNode error = assertErrorContract(result, 500, "INTERNAL_ERROR", before, Instant.now(), null);
        assertThat(error.path(MESSAGE_HEADER).asText()).doesNotContain("internal-details");
    }

    private JsonNode assertErrorContract(
            MvcResult result,
            int expectedStatus,
            String expectedCode,
            Instant earliest,
            Instant latest,
            String expectedTraceId
    ) throws Exception {
        return assertErrorContract(
            result, expectedStatus, expectedCode, earliest, latest, expectedTraceId, false);
    }

    private JsonNode assertErrorContract(
            MvcResult result,
            int expectedStatus,
            String expectedCode,
            Instant earliest,
            Instant latest,
            String expectedTraceId,
            boolean expectFieldErrors
    ) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);

        JsonNode error = objectMapper.readTree(response.getContentAsString());
        if (expectFieldErrors) {
            assertThat(error.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("code", MESSAGE_HEADER, "traceId", "timestamp", "fieldErrors");
        } else {
            assertThat(error.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("code", MESSAGE_HEADER, "traceId", "timestamp");
        }
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(error.path(MESSAGE_HEADER).asText()).isNotBlank();
        assertThat(error.path("traceId").asText()).isNotBlank();
        assertThat(Instant.parse(error.path("timestamp").asText())).isBetween(earliest, latest);

        String traceId = error.path("traceId").asText();
        assertThat(response.getHeader(TRACE_HEADER)).isEqualTo(traceId);
        if (expectedTraceId != null) {
            assertThat(traceId).isEqualTo(expectedTraceId);
        }
        return error;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ContractTestConfiguration {
        @Bean
        TestController testController() {
            return new TestController();
        }
    }

    @RestController
    @RequestMapping("/test")
    static class TestController {
        @PostMapping("/validation")
        ValidationResponse validate(@Valid @RequestBody ValidationRequest request) {
            return new ValidationResponse(request.name(), request.quantity());
        }

        @GetMapping("/method")
        String method() {
            return "ok";
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException("sensitive-details");
        }

        @GetMapping("/forbidden")
        void forbidden() {
            throw new AccessDeniedException("restricted-resource");
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "Resource is in conflict");
        }
    }

    record ValidationRequest(@NotBlank String name, @Min(1) int quantity) {
    }

    record ValidationResponse(String name, int quantity) {
    }
}
