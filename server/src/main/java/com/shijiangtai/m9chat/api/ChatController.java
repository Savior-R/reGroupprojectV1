package com.shijiangtai.m9chat.api;

import com.shijiangtai.m9chat.api.dto.OpenConversationRequest;
import com.shijiangtai.m9chat.api.dto.SendMessageRequest;
import com.shijiangtai.m9chat.application.ChatApplicationService;
import com.shijiangtai.m9chat.application.view.ChatContactListView;
import com.shijiangtai.m9chat.application.view.ChatConversationListView;
import com.shijiangtai.m9chat.application.view.ChatMessageView;
import com.shijiangtai.m9chat.application.view.ChatOpenView;
import com.shijiangtai.m9chat.application.view.ChatThreadView;
import com.shijiangtai.m9chat.application.view.ChatWsTicketView;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.CurrentUserProvider;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** M9 1:1 chat REST API (docs/design/02 §4.8). */
@RestController
@RequestMapping("/api/v1/chat")
public class ChatController {

    private final ChatApplicationService service;
    private final CurrentUserProvider currentUserProvider;

    public ChatController(
            ChatApplicationService service, CurrentUserProvider currentUserProvider) {
        this.service = service;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping("/contacts")
    public ChatContactListView contacts(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "100") int limit) {
        CurrentUser me = currentUserProvider.require();
        return service.listContacts(me, q, limit);
    }

    @GetMapping("/conversations")
    public ChatConversationListView conversations() {
        return service.listConversations(currentUserProvider.require());
    }

    @PostMapping("/conversations")
    public ChatOpenView open(@RequestBody @Valid OpenConversationRequest request) {
        return service.openConversation(
                currentUserProvider.require(), request.peerAccountId());
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public ChatThreadView messages(
            @PathVariable UUID conversationId,
            @RequestParam(required = false) String before,
            @RequestParam(defaultValue = "50") int limit) {
        Instant beforeInstant = parseBefore(before);
        return service.listMessages(
                currentUserProvider.require(), conversationId, beforeInstant, limit);
    }

    @PostMapping("/conversations/{conversationId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatMessageView send(
            @PathVariable UUID conversationId, @RequestBody @Valid SendMessageRequest request) {
        return service.sendMessage(
                currentUserProvider.require(),
                conversationId,
                request.body(),
                request.clientMessageId());
    }

    @PostMapping("/conversations/{conversationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable UUID conversationId) {
        service.markRead(currentUserProvider.require(), conversationId);
    }

    @PostMapping("/ws-ticket")
    public ChatWsTicketView wsTicket() {
        return service.issueWsTicket(currentUserProvider.require());
    }

    private static Instant parseBefore(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new DomainException(
                    ErrorCode.VALIDATION_ERROR, "before 必须是 ISO-8601 时间");
        }
    }
}
