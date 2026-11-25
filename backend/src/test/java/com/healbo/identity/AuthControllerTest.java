package com.healbo.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.support.HandoffTicket;
import com.healbo.support.HandoffTicketRepository;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpSession;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("test")
@Import(AuthControllerTest.AdminProbeController.class)
class AuthControllerTest {
    private static final String TRACE_HEADER = "X-Trace-Id";
    private static final String PATIENT_USERNAME = "patient01";
    private static final String PATIENT_PASSWORD = "Patient@123";
    private static final String ADMIN_USERNAME = "admin01";
    private static final String ADMIN_PASSWORD = "Admin@123";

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
    MockMvc mvc;

    @Autowired
    UserRepository users;

    @Autowired
    HandoffTicketRepository handoffTickets;

    @Autowired
    ObjectMapper objectMapper;

    @LocalServerPort
    int port;

    @BeforeEach
    void clearUsers() {
        users.deleteAll();
        handoffTickets.deleteAll();
    }

    @Test
    void anonymousMeIsUnauthorized() throws Exception {
        MvcResult result = mvc.perform(get("/api/me")
                .header(TRACE_HEADER, "anonymous-me-trace"))
            .andExpect(status().isUnauthorized())
            .andReturn();

        JsonNode error = assertApiError(result, 401, "UNAUTHORIZED");
        assertThat(error.path("traceId").asText()).isEqualTo("anonymous-me-trace");
        assertThat(error.path("message").asText()).isEqualTo("Authentication required");
    }

    @Test
    void patientCanLoginAndReadMe() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));

        AuthenticatedSession authenticated = login(PATIENT_USERNAME, PATIENT_PASSWORD, null);

        mvc.perform(get("/api/me").session(authenticated.session()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").isNotEmpty())
            .andExpect(jsonPath("$.username").value(PATIENT_USERNAME))
            .andExpect(jsonPath("$.roles[0]").value("PATIENT"));
    }

    @Test
    void wrongPasswordIsUnauthorized() throws Exception {
        users.save(new UserDocument(
            PATIENT_USERNAME,
            new BCryptPasswordEncoder().encode(PATIENT_PASSWORD),
            Set.of("PATIENT")
        ));
        CsrfTokens csrf = fetchCsrf();

        MvcResult result = mvc.perform(post("/api/auth/login")
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"patient01\",\"password\":\"wrong\"}"))
            .andExpect(status().isUnauthorized())
            .andReturn();

        assertApiError(result, 401, "UNAUTHORIZED");
        assertThat(users.findByUsername(PATIENT_USERNAME)).isPresent();
    }

    @Test
    void csrfEndpointReturnsTokenAndReadableCookie() throws Exception {
        CsrfTokens csrf = fetchCsrf();

        assertThat(csrf.token()).isNotBlank();
        assertThat(csrf.cookie().getValue()).isNotBlank();
        assertThat(csrf.cookie().getPath()).isEqualTo("/");
        assertThat(csrf.cookie().isHttpOnly()).isFalse();
    }

    @Test
    void loginRequiresCsrfToken() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));

        MvcResult result = mvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"patient01\",\"password\":\"Patient@123\"}"))
            .andExpect(status().isForbidden())
            .andReturn();

        assertApiError(result, 403, "FORBIDDEN");
    }

    @Test
    void loginRejectsInvalidCsrfToken() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));
        CsrfTokens csrf = fetchCsrf();

        MvcResult result = mvc.perform(post("/api/auth/login")
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", "invalid-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"patient01\",\"password\":\"Patient@123\"}"))
            .andExpect(status().isForbidden())
            .andReturn();

        assertApiError(result, 403, "FORBIDDEN");
    }

    @Test
    void loginRotatesExistingSessionId() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));
        MockHttpSession preLoginSession = new MockHttpSession();
        preLoginSession.setAttribute("preserved", "value");
        String preLoginSessionId = preLoginSession.getId();

        AuthenticatedSession authenticated = login(PATIENT_USERNAME, PATIENT_PASSWORD, preLoginSession);

        assertThat(authenticated.session().getId()).isNotEqualTo(preLoginSessionId);
        assertThat(authenticated.session().getAttribute("preserved")).isEqualTo("value");
        assertThat(authenticated.session().getServletContext()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void realServerSetsHttpOnlySameSiteSessionCookie() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));
        CookieManager cookies = new CookieManager();
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        String baseUrl = "http://localhost:" + port;

        HttpResponse<String> csrfResponse = client.send(
            HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/csrf")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(csrfResponse.statusCode()).isEqualTo(200);
        assertThat(cookies.getCookieStore().getCookies())
            .anyMatch(cookie -> cookie.getName().equals("XSRF-TOKEN"));
        String csrfToken = objectMapper.readTree(csrfResponse.body()).path("token").asText();

        HttpResponse<String> loginResponse = client.send(
            HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString(
                    "{\"username\":\"patient01\",\"password\":\"Patient@123\"}"))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(loginResponse.statusCode()).isEqualTo(200);
        String sessionCookie = loginResponse.headers().allValues("Set-Cookie").stream()
            .filter(value -> value.startsWith("JSESSIONID="))
            .findFirst().orElseThrow();
        assertThat(sessionCookie).containsIgnoringCase("HttpOnly");
        assertThat(sessionCookie).containsIgnoringCase("SameSite=Strict");

        HttpResponse<String> meResponse = client.send(
            HttpRequest.newBuilder(URI.create(baseUrl + "/api/me")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(meResponse.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(meResponse.body()).path("username").asText())
            .isEqualTo(PATIENT_USERNAME);
    }

    @Test
    void logoutInvalidatesSessionAndClearsAuthentication() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));
        AuthenticatedSession authenticated = login(PATIENT_USERNAME, PATIENT_PASSWORD, null);

        mvc.perform(post("/api/auth/logout")
                .session(authenticated.session())
                .cookie(authenticated.csrf().cookie())
                .header("X-XSRF-TOKEN", authenticated.csrf().token()))
            .andExpect(status().isNoContent());

        assertThat(authenticated.session().isInvalid()).isTrue();
        mvc.perform(get("/api/me"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void patientCannotAccessAdminEndpoint() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));
        AuthenticatedSession authenticated = login(PATIENT_USERNAME, PATIENT_PASSWORD, null);

        MvcResult result = mvc.perform(get("/api/admin/probe").session(authenticated.session()))
            .andExpect(status().isForbidden())
            .andReturn();

        assertApiError(result, 403, "FORBIDDEN");
    }

    @Test
    void adminCanAccessAdminEndpoint() throws Exception {
        saveUser(ADMIN_USERNAME, ADMIN_PASSWORD, Set.of("ADMIN"));
        AuthenticatedSession authenticated = login(ADMIN_USERNAME, ADMIN_PASSWORD, null);

        mvc.perform(get("/api/admin/probe").session(authenticated.session()))
            .andExpect(status().isOk())
            .andExpect(content().string("ok"));
        mvc.perform(get("/api/me").session(authenticated.session()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.username").value(ADMIN_USERNAME))
            .andExpect(jsonPath("$.roles[0]").value("ADMIN"));
    }

    @Test
    void patientCannotListOrResolveHandoffTickets() throws Exception {
        HandoffTicket ticket = handoffTickets.save(
            new HandoffTicket("synthetic-patient", "synthetic-conversation", "EXPLICIT_STAFF_REQUEST"));
        saveUser("patient", "Patient@123", Set.of("PATIENT"));
        AuthenticatedSession authenticated = login("patient", "Patient@123", null);

        mvc.perform(get("/api/admin/handoff-tickets").session(authenticated.session())
                .cookie(authenticated.csrf().cookie()).header("X-XSRF-TOKEN", authenticated.csrf().token()))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/handoff-tickets/" + ticket.getId() + "/resolve")
                .session(authenticated.session()).cookie(authenticated.csrf().cookie())
                .header("X-XSRF-TOKEN", authenticated.csrf().token()))
            .andExpect(status().isForbidden());
        assertThat(handoffTickets.findById(ticket.getId()).orElseThrow().getStatus())
            .isEqualTo(HandoffTicket.Status.OPEN);
    }

    @Test
    void adminCanListAndResolveHandoffTicket() throws Exception {
        HandoffTicket ticket = handoffTickets.save(
            new HandoffTicket("synthetic-patient", "synthetic-conversation", "EXPLICIT_STAFF_REQUEST"));
        saveUser("admin", "Admin@123", Set.of("ADMIN"));
        AuthenticatedSession authenticated = login("admin", "Admin@123", null);

        mvc.perform(get("/api/admin/handoff-tickets").session(authenticated.session())
                .cookie(authenticated.csrf().cookie()).header("X-XSRF-TOKEN", authenticated.csrf().token()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(ticket.getId()))
            .andExpect(jsonPath("$[0].status").value("OPEN"));
        mvc.perform(post("/api/admin/handoff-tickets/" + ticket.getId() + "/resolve")
                .session(authenticated.session()).cookie(authenticated.csrf().cookie())
                .header("X-XSRF-TOKEN", authenticated.csrf().token()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("RESOLVED"))
            .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
    }

    @Test
    void disabledUserCannotLogin() throws Exception {
        UserDocument user = new UserDocument(
            PATIENT_USERNAME,
            new BCryptPasswordEncoder().encode(PATIENT_PASSWORD),
            Set.of("PATIENT")
        );
        user.disable();
        users.save(user);
        CsrfTokens csrf = fetchCsrf();

        MvcResult result = mvc.perform(post("/api/auth/login")
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"patient01\",\"password\":\"Patient@123\"}"))
            .andExpect(status().isUnauthorized())
            .andReturn();

        assertApiError(result, 401, "UNAUTHORIZED");
    }

    @Test
    void unknownUserCannotLogin() throws Exception {
        CsrfTokens csrf = fetchCsrf();

        MvcResult result = mvc.perform(post("/api/auth/login")
                .cookie(csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"missing\",\"password\":\"Patient@123\"}"))
            .andExpect(status().isUnauthorized())
            .andReturn();

        assertApiError(result, 401, "UNAUTHORIZED");
    }

    @Test
    void formLoginAndHttpBasicAreNotAccepted() throws Exception {
        mvc.perform(get("/login"))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", "Basic cGF0aWVudDAxOlBhdGllbnRAMTIz"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void registrationEndpointDoesNotExist() throws Exception {
        saveUser(PATIENT_USERNAME, PATIENT_PASSWORD, Set.of("PATIENT"));
        AuthenticatedSession authenticated = login(PATIENT_USERNAME, PATIENT_PASSWORD, null);

        MvcResult result = mvc.perform(post("/api/auth/register")
                .session(authenticated.session())
                .cookie(authenticated.csrf().cookie())
                .header("X-XSRF-TOKEN", authenticated.csrf().token())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"new-user\",\"password\":\"Patient@123\"}"))
            .andExpect(status().isNotFound())
            .andReturn();

        assertApiError(result, 404, "NOT_FOUND");
        assertThat(users.existsByUsername("new-user")).isFalse();
    }

    private UserDocument saveUser(String username, String password, Set<String> roles) {
        return users.save(new UserDocument(username, new BCryptPasswordEncoder().encode(password), roles));
    }

    private AuthenticatedSession login(String username, String password, MockHttpSession session) throws Exception {
        CsrfTokens csrf = fetchCsrf();
        var request = post("/api/auth/login")
            .cookie(csrf.cookie())
            .header("X-XSRF-TOKEN", csrf.token())
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password)));
        if (session != null) {
            request.session(session);
        }
        MvcResult result = mvc.perform(request)
            .andExpect(status().isOk())
            .andReturn();
        HttpSession authenticatedSession = result.getRequest().getSession(false);
        assertThat(authenticatedSession).isInstanceOf(MockHttpSession.class);
        return new AuthenticatedSession((MockHttpSession) authenticatedSession, csrf);
    }

    private CsrfTokens fetchCsrf() throws Exception {
        MvcResult result = mvc.perform(get("/api/auth/csrf"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(result.getResponse().getCookies()).hasSize(1);
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertThat(cookie).isNotNull();
        String token = body.path("token").asText();
        assertThat(token).isNotBlank();
        return new CsrfTokens(token, cookie);
    }

    private JsonNode assertApiError(MvcResult result, int expectedStatus, String expectedCode) throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.getContentAsString());
        assertThat(error.fieldNames()).toIterable()
            .containsExactlyInAnyOrder("code", "message", "traceId", "timestamp");
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(error.path("message").asText()).isNotBlank();
        assertThat(error.path("traceId").asText()).isNotBlank();
        assertThat(Instant.parse(error.path("timestamp").asText())).isNotNull();
        assertThat(response.getHeader(TRACE_HEADER)).isEqualTo(error.path("traceId").asText());
        return error;
    }

    private record CsrfTokens(String token, Cookie cookie) {}

    private record AuthenticatedSession(MockHttpSession session, CsrfTokens csrf) {}

    @RestController
    static class AdminProbeController {
        @GetMapping("/api/admin/probe")
        String probe() {
            return "ok";
        }
    }
}
