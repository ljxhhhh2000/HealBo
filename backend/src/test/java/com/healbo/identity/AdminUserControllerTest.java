package com.healbo.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.booking.AuditDetails;
import com.healbo.booking.AuditService;
import com.healbo.common.ApiErrorWriter;
import com.healbo.config.SecurityConfig;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest(AdminUserController.class)
@Import({SecurityConfig.class, ApiErrorWriter.class, CustomUserDetailsService.class})
class AdminUserControllerTest {
    private static final String TRACE_HEADER = ApiErrorWriter.TRACE_HEADER;
    private static final String TRACE_VALUE = "admin-account-trace";
    private static final String PASSWORD = "Password!123";
    private static final String ENCODED_PASSWORD = "$2a$10$encoded-test-password";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthenticationManager authenticationManager;

    @Autowired
    private UserDetailsService userDetailsService;

    @MockitoBean
    private UserRepository users;

    @MockitoBean
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private AuditService audit;

    @Test
    void anonymousAccountListIsUnauthorized() throws Exception {
        mvc.perform(get("/api/admin/accounts"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotListAccounts() throws Exception {
        mvc.perform(get("/api/admin/accounts"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminListsAccountsWithoutPasswordHashes() throws Exception {
        when(users.findAll()).thenReturn(List.of(
            user("u1", "patient01", ENCODED_PASSWORD, Set.of("PATIENT"), true),
            user("u2", "admin01", "$2a$10$another-test-hash", Set.of("ADMIN"), false)
        ));

        MvcResult result = mvc.perform(get("/api/admin/accounts"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].id").value("u1"))
            .andExpect(jsonPath("$[0].username").value("patient01"))
            .andExpect(jsonPath("$[0].roles[0]").value("PATIENT"))
            .andExpect(jsonPath("$[0].enabled").value(true))
            .andExpect(jsonPath("$[1].enabled").value(false))
            .andReturn();

        JsonNode accounts = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(accounts.get(0).fieldNames()).toIterable()
            .containsExactlyInAnyOrder("id", "username", "roles", "enabled");
        assertThat(result.getResponse().getContentAsString())
            .doesNotContain("password", ENCODED_PASSWORD, "another-test-hash");
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotCreateAccount() throws Exception {
        mvc.perform(post("/api/admin/accounts")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(accountJson("patient02@example.com", PASSWORD, "PATIENT")))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(users, passwordEncoder);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATIENT", "ADMIN"})
    @WithMockUser(roles = "ADMIN")
    void adminCreatesAccountWithAllowedRoleAndEncodedPassword(String role) throws Exception {
        when(passwordEncoder.encode(PASSWORD)).thenReturn(ENCODED_PASSWORD);
        when(users.save(any(UserDocument.class))).thenAnswer(invocation -> {
            UserDocument user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", "created-user");
            return user;
        });

        MvcResult result = mvc.perform(post("/api/admin/accounts")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(accountJson("testuser@example.com", PASSWORD, role)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value("created-user"))
            .andExpect(jsonPath("$.username").value("testuser@example.com"))
            .andExpect(jsonPath("$.roles[0]").value(role))
            .andExpect(jsonPath("$.enabled").value(true))
            .andReturn();

        ArgumentCaptor<UserDocument> saved = ArgumentCaptor.forClass(UserDocument.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().getUsername()).isEqualTo("testuser@example.com");
        assertThat(saved.getValue().getPasswordHash()).isEqualTo(ENCODED_PASSWORD);
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo(PASSWORD);
        assertThat(saved.getValue().getRoles()).containsExactly(role);
        assertThat(saved.getValue().isEnabled()).isTrue();
        assertThat(result.getResponse().getContentAsString())
            .doesNotContain("password", ENCODED_PASSWORD);
    }

    @ParameterizedTest
    @MethodSource("validAccountBoundaries")
    @WithMockUser(roles = "ADMIN")
    void adminCanCreateAccountAtValidationBoundaries(
            String username,
            String password,
            String role
    ) throws Exception {
        when(passwordEncoder.encode(password)).thenReturn(ENCODED_PASSWORD);
        when(users.save(any(UserDocument.class))).thenAnswer(invocation -> {
            UserDocument user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", "boundary-user");
            return user;
        });

        mvc.perform(post("/api/admin/accounts")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(accountJson(username, password, role)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.username").value(username));
    }

    @ParameterizedTest
    @MethodSource("validPaddedUsernames")
    @WithMockUser(roles = "ADMIN")
    void adminCreatesAccountAfterTrimmingPaddedUsername(
            String submittedUsername,
            String normalizedUsername
    ) throws Exception {
        when(passwordEncoder.encode(PASSWORD)).thenReturn(ENCODED_PASSWORD);
        when(users.save(any(UserDocument.class))).thenAnswer(invocation -> {
            UserDocument user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", "padded-username-user");
            return user;
        });

        mvc.perform(post("/api/admin/accounts")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(accountJson(submittedUsername, PASSWORD, "PATIENT")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.username").value(normalizedUsername));

        ArgumentCaptor<UserDocument> saved = ArgumentCaptor.forClass(UserDocument.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().getUsername()).isEqualTo(normalizedUsername);
        verify(users).existsByUsername(normalizedUsername);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void duplicateUsernameReturnsStableConflictWithoutEncodingOrSaving() throws Exception {
        when(users.existsByUsername("patient02@example.com")).thenReturn(true);

        MvcResult result = mvc.perform(post("/api/admin/accounts")
                .with(csrf())
                .header(TRACE_HEADER, TRACE_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(accountJson("patient02@example.com", PASSWORD, "PATIENT")))
            .andExpect(status().isConflict())
            .andReturn();

        JsonNode error = assertApiError(result, 409, "DUPLICATE_RESOURCE");
        assertThat(error.path("message").asText()).isEqualTo("Username already exists");
        assertThat(error.path("traceId").asText()).isEqualTo(TRACE_VALUE);
        verify(users, never()).save(any());
        verifyNoInteractions(passwordEncoder);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void duplicateUsernameRaceReturnsStableConflict() throws Exception {
        when(users.existsByUsername("patient02@example.com")).thenReturn(false);
        when(users.save(any(UserDocument.class))).thenThrow(new DataIntegrityViolationException(
            "E11000 duplicate key error collection: users index: username_1"));

        MvcResult result = mvc.perform(post("/api/admin/accounts")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(accountJson("patient02@example.com", PASSWORD, "PATIENT")))
            .andExpect(status().isConflict())
            .andReturn();

        assertApiError(result, 409, "DUPLICATE_RESOURCE");
    }

    @ParameterizedTest
    @MethodSource("invalidAccountRequests")
    @WithMockUser(roles = "ADMIN")
    void invalidAccountRequestReturnsFieldValidationError(String body, String field) throws Exception {
        mvc.perform(post("/api/admin/accounts")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.fieldErrors." + field).isNotEmpty());

        verifyNoInteractions(users, passwordEncoder);
    }

    @Test
    @WithMockUser(roles = "PATIENT")
    void patientCannotDisableAccount() throws Exception {
        mvc.perform(post("/api/admin/accounts/u1/disable").with(csrf()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        verifyNoInteractions(users);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminDisablesAccountAndReturnsSafeView() throws Exception {
        UserDocument user = user("u1", "patient01", ENCODED_PASSWORD, Set.of("PATIENT"), true);
        when(users.findById("u1")).thenReturn(Optional.of(user));
        when(users.save(user)).thenReturn(user);

        MvcResult result = mvc.perform(post("/api/admin/accounts/u1/disable").with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value("u1"))
            .andExpect(jsonPath("$.username").value("patient01"))
            .andExpect(jsonPath("$.enabled").value(false))
            .andReturn();

        assertThat(user.isEnabled()).isFalse();
        verify(users).save(user);
        verify(audit).currentSuccess(org.mockito.ArgumentMatchers.eq("ACCOUNT_DISABLE"),
            org.mockito.ArgumentMatchers.eq("ACCOUNT"), org.mockito.ArgumentMatchers.eq("u1"),
            any(AuditDetails.class));
        assertThat(result.getResponse().getContentAsString())
            .doesNotContain("password", ENCODED_PASSWORD);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void disablingMissingAccountReturnsNotFound() throws Exception {
        when(users.findById("missing")).thenReturn(Optional.empty());

        MvcResult result = mvc.perform(post("/api/admin/accounts/missing/disable").with(csrf()))
            .andExpect(status().isNotFound())
            .andReturn();

        JsonNode error = assertApiError(result, 404, "NOT_FOUND");
        assertThat(error.path("message").asText()).isEqualTo("User not found");
        verify(users, never()).save(any());
    }

    @Test
    void disabledUserCannotAuthenticate() {
        UserDocument disabled = user(
            "disabled-user", "disabled01", ENCODED_PASSWORD, Set.of("PATIENT"), false);
        when(users.findByUsername("disabled01")).thenReturn(Optional.of(disabled));

        assertThatThrownBy(() -> authenticationManager.authenticate(
            UsernamePasswordAuthenticationToken.unauthenticated("disabled01", PASSWORD)))
            .hasRootCauseInstanceOf(DisabledException.class);
        assertThatThrownBy(() -> userDetailsService.loadUserByUsername("disabled01"))
            .isInstanceOf(DisabledException.class);
    }

    private static Stream<Arguments> validAccountBoundaries() {
        return Stream.of(
            Arguments.of("abc@test.com", "A123456!", "PATIENT"),
            Arguments.of("u".repeat(50) + "@test.com", "Abc123456789.", "ADMIN")
        );
    }

    private static Stream<Arguments> validPaddedUsernames() {
        return Stream.of(
            Arguments.of(" Abc@test.com ", "Abc@test.com"),
            Arguments.of(" a" + "u".repeat(49) + "@test.com ", "a" + "u".repeat(49) + "@test.com")
        );
    }

    private static Stream<Arguments> invalidAccountRequests() throws JsonProcessingException {
        return Stream.of(
            Arguments.of(accountJson("ab", PASSWORD, "PATIENT"), "username"),
            Arguments.of(accountJson("u".repeat(51), PASSWORD, "PATIENT"), "username"),
            Arguments.of(accountJson(" a ", PASSWORD, "PATIENT"), "username"),
            Arguments.of(accountJson(" ab ", PASSWORD, "PATIENT"), "username"),
            Arguments.of(accountJson(" a" + "u".repeat(50) + " ", PASSWORD, "PATIENT"), "username"),
            Arguments.of(accountJson("   ", PASSWORD, "PATIENT"), "username"),
            Arguments.of("{\"password\":\"Password!123\",\"role\":\"PATIENT\"}", "username"),
            Arguments.of(accountJson("testuser@example.com", "1234567", "PATIENT"), "password"),
            Arguments.of(accountJson("testuser@example.com", "        ", "PATIENT"), "password"),
            Arguments.of("{\"username\":\"testuser@example.com\",\"password\":\"Password!123\"}", "role"),
            Arguments.of(accountJson("testuser@example.com", PASSWORD, "SUPER_ADMIN"), "role"),
            Arguments.of(accountJson("testuser@example.com", PASSWORD, "patient"), "role")
        );
    }

    private static UserDocument user(
            String id,
            String username,
            String passwordHash,
            Set<String> roles,
            boolean enabled
    ) {
        UserDocument user = new UserDocument(username, passwordHash, roles);
        ReflectionTestUtils.setField(user, "id", id);
        if (!enabled) {
            user.disable();
        }
        return user;
    }

    private static String accountJson(String username, String password, String role)
            throws JsonProcessingException {
        return objectMapper().writeValueAsString(new CreateAccountRequest(username, password, role));
    }

    private static ObjectMapper objectMapper() {
        return new ObjectMapper();
    }

    private record CreateAccountRequest(String username, String password, String role) {}

    private JsonNode assertApiError(MvcResult result, int expectedStatus, String expectedCode)
            throws Exception {
        var response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        JsonNode error = objectMapper.readTree(response.getContentAsString());
        assertThat(error.fieldNames()).toIterable()
            .containsExactlyInAnyOrder("code", "message", "traceId", "timestamp");
        assertThat(error.path("code").asText()).isEqualTo(expectedCode);
        assertThat(error.path("message").asText()).isNotBlank();
        assertThat(Instant.parse(error.path("timestamp").asText())).isNotNull();
        assertThat(response.getHeader(TRACE_HEADER)).isEqualTo(error.path("traceId").asText());
        return error;
    }
}
