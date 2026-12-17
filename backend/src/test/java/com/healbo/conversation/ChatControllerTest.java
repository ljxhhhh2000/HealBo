package com.healbo.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healbo.common.ApiErrorWriter;
import com.healbo.common.GlobalExceptionHandler;
import com.healbo.booking.AppointmentTools;
import com.healbo.identity.CurrentUser;
import com.healbo.support.HandoffTicketService;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ChatControllerTest {
    @Test
    void rejectsConversationOwnedByAnotherPatient() {
        ConversationRepository conversations = mock(ConversationRepository.class);
        ChatService service = new ChatService(
            conversations, mock(MessageRepository.class), null, null, null, null, null,
            mock(HandoffTicketService.class), mock(AppointmentTools.class), null, null, null
        );
        ConversationDocument conversation = new ConversationDocument();
        ReflectionTestUtils.setField(conversation, "id", "c1");
        conversation.setPatientId("patient-other");
        when(conversations.findById("c1")).thenReturn(Optional.of(conversation));

        assertThrows(
            AccessDeniedException.class,
            () -> service.loadForPatient("c1", "patient-current")
        );
        assertThat(conversation.getPatientId()).isEqualTo("patient-other");
    }

    @Test
    void controllerCreatesSessionForPrincipalAndValidatesMessageBodies() throws Exception {
        ChatService service = mock(ChatService.class);
        Authentication authentication = authentication("patient-current");
        MockMvc mvc = mvc(service);
        ConversationDocument conversation = new ConversationDocument("patient-current", "Chat");
        ReflectionTestUtils.setField(conversation, "id", "c1");
        when(service.createConversation("patient-current", "Chat")).thenReturn(conversation);

        mvc.perform(post("/api/chat/sessions").principal(authentication)
                .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Chat\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value("c1"));
        verify(service).createConversation("patient-current", "Chat");

        mvc.perform(post("/api/chat/sessions/c1/messages").principal(authentication)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"   \"}"))
            .andExpect(status().isBadRequest());
        verify(service, never()).sendMessage(any(), any(), any());
    }

    @Test
    void controllerListsOnlyConversationsForPrincipal() throws Exception {
        ChatService service = mock(ChatService.class);
        Authentication authentication = authentication("patient-current");
        MockMvc mvc = mvc(service);
        ConversationDocument conversation = new ConversationDocument("patient-current", "Chat");
        ReflectionTestUtils.setField(conversation, "id", "c1");
        when(service.listForPatient("patient-current")).thenReturn(List.of(conversation));

        mvc.perform(get("/api/chat/sessions").principal(authentication))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value("c1"))
            .andExpect(jsonPath("$[0].title").value("Chat"));

        verify(service).listForPatient("patient-current");
    }

    @Test
    void controllerDoesNotReadMessagesWhenOwnershipValidationFails() throws Exception {
        ChatService service = mock(ChatService.class);
        MessageRepository messages = mock(MessageRepository.class);
        Authentication authentication = authentication("patient-current");
        MockMvc mvc = mvc(service);
        doThrow(new AccessDeniedException("denied")).when(service).loadForPatient("c1", "patient-current");

        mvc.perform(get("/api/chat/sessions/c1").principal(authentication))
            .andExpect(status().isForbidden());
        verify(service, never()).messagesFor("c1");
        verify(messages, never()).findByConversationIdOrderByCreatedAtAscIdAsc(any());
    }

    private static Authentication authentication(String patientId) {
        CurrentUser user = new CurrentUser(patientId, "patient", "unused", Set.of("PATIENT"));
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    private static MockMvc mvc(ChatService service) {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        return MockMvcBuilders.standaloneSetup(new ChatController(service))
            .setControllerAdvice(new GlobalExceptionHandler(new ApiErrorWriter(objectMapper)))
            .build();
    }
}
