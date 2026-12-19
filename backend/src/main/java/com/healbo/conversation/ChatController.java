package com.healbo.conversation;

import com.healbo.identity.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
@RequestMapping("/api/chat/sessions")
public class ChatController {
    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    public record CreateConversationRequest(String title) {}
    public record SendMessageRequest(@NotBlank String content) {}
    public record ChatSessionResponse(ConversationDocument conversation, List<MessageDocument> messages) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationDocument create(
            @Valid @RequestBody CreateConversationRequest request,
            Authentication authentication
    ) {
        return chatService.createConversation(patientId(authentication), request.title());
    }

    @GetMapping
    public List<ConversationDocument> list(Authentication authentication) {
        return chatService.listForPatient(patientId(authentication));
    }

    @GetMapping(params = "recent")
    public List<ConversationDocument> recent(Authentication auth, @RequestParam(required = false) String before) {
        return chatService.recentConversations(patientId(auth), before);
    }

    @GetMapping(value = "/{id}", params = "recent")
    public ChatService.HistoryPage history(@PathVariable String id, Authentication auth,
                                          @RequestParam(required = false) String before) {
        return chatService.history(id, patientId(auth), before);
    }

    @PatchMapping("/{id}")
    public ConversationDocument rename(@PathVariable String id,
            @RequestBody CreateConversationRequest request, Authentication auth) {
        return chatService.rename(id, patientId(auth), request.title());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String id, Authentication auth) {
        chatService.setRemoved(id, patientId(auth), true);
    }

    @PostMapping("/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@PathVariable String id, Authentication auth) {
        chatService.setRemoved(id, patientId(auth), false);
    }

    @PostMapping("/{id}/messages")
    public ChatResponse sendMessage(
            @PathVariable String id,
            @Valid @RequestBody SendMessageRequest request,
            Authentication authentication
    ) {
        return chatService.sendMessage(id, patientId(authentication), request.content());
    }

    @GetMapping("/{id}")
    public ChatSessionResponse get(@PathVariable String id, Authentication authentication) {
        ConversationDocument conversation = chatService.loadForPatient(id, patientId(authentication));
        return new ChatSessionResponse(conversation, chatService.messagesFor(id));
    }

    private static String patientId(Authentication authentication) {
        CurrentUser user = authentication != null && authentication.getPrincipal() instanceof CurrentUser
            ? (CurrentUser) authentication.getPrincipal() : null;
        if (user == null || user.id() == null || user.id().isBlank()) {
            throw new org.springframework.security.access.AccessDeniedException("Authentication required");
        }
        return user.id();
    }
}
