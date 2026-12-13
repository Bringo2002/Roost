package com.roost.controller;

import com.roost.dto.ConversationSummaryDto;
import com.roost.dto.ChatUserDto;
import com.roost.dto.EditMessageRequestDto;
import com.roost.dto.MessageResponseDto;
import com.roost.dto.ReactionRequestDto;
import com.roost.dto.SendMessageRequestDto;
import com.roost.model.User;
import com.roost.service.ChatService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    /** Sends an end-to-end-encrypted message. */
    @PostMapping
    public ResponseEntity<MessageResponseDto> sendMessage(@AuthenticationPrincipal User sender,
                                                @Valid @RequestBody SendMessageRequestDto dto) {
        if (sender == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(MessageResponseDto.from(chatService.sendMessage(sender, dto)));
    }

    @GetMapping("/history/{userId}")
    public ResponseEntity<List<MessageResponseDto>> getChatHistory(@AuthenticationPrincipal User user,
                                                          @PathVariable Long userId,
                                                          @RequestParam(required = false) Long beforeId,
                                                          @RequestParam(required = false) Long afterId,
                                                          @RequestParam(required = false) Integer limit,
                                                          @RequestParam(defaultValue = "true") boolean inlineAttachments) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(MessageResponseDto.from(
                chatService.getChatHistory(user, userId, beforeId, afterId, limit, inlineAttachments)));
    }

    /**
     * Returns one attachment's encrypted bytes. Pairs with
     * {@code inlineAttachments=false} on the history endpoint: history lists
     * the messages, and the client fetches each attachment it needs here.
     */
    @GetMapping("/{messageId}/attachment")
    public ResponseEntity<byte[]> getAttachment(@AuthenticationPrincipal User user,
                                                @PathVariable Long messageId) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(chatService.getAttachment(user, messageId));
    }

    @GetMapping("/active")
    public ResponseEntity<List<ChatUserDto>> getActiveChats(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(chatService.getActiveChats(user).stream().map(ChatUserDto::from).toList());
    }

    @GetMapping("/unread-count")
    public ResponseEntity<Map<String, Long>> getUnreadCount(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(Map.of("count", chatService.getUnreadCount(user)));
    }

    @PostMapping("/mark-read/{userId}")
    public ResponseEntity<Map<String, Integer>> markAsRead(@AuthenticationPrincipal User user,
                                                             @PathVariable Long userId) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(Map.of("marked", chatService.markAsRead(user, userId)));
    }

    /** Edits the ciphertext and nonce of a previously sent message. */
    @PutMapping("/{messageId}")
    public ResponseEntity<MessageResponseDto> editMessage(@AuthenticationPrincipal User user,
                                                @PathVariable Long messageId,
                                                @Valid @RequestBody EditMessageRequestDto dto) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(MessageResponseDto.from(chatService.editMessage(
                user, messageId, dto.getContent(), dto.getNonce())));
    }

    @DeleteMapping("/{messageId}")
    public ResponseEntity<Map<String, Boolean>> deleteMessage(@AuthenticationPrincipal User user,
                                                                @PathVariable Long messageId) {
        if (user == null) return ResponseEntity.status(401).build();
        chatService.deleteMessage(user, messageId);
        return ResponseEntity.ok(Map.of("deleted", true));
    }

    @GetMapping("/conversations")
    public ResponseEntity<List<ConversationSummaryDto>> getConversations(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(chatService.getConversations(user));
    }

    /** Toggles an emoji reaction on a message. */
    @PostMapping("/react/{messageId}")
    public ResponseEntity<Map<String, String>> toggleReaction(@AuthenticationPrincipal User user,
                                                                @PathVariable Long messageId,
                                                                @Valid @RequestBody ReactionRequestDto dto) {
        if (user == null) return ResponseEntity.status(401).build();
        String action = chatService.toggleReaction(user, messageId, dto.getEmoji());
        return ResponseEntity.ok(Map.of("action", action));
    }

    @PostMapping("/typing/{recipientId}")
    public ResponseEntity<Void> sendTypingIndicator(@AuthenticationPrincipal User user,
                                                      @PathVariable Long recipientId) {
        if (user == null) return ResponseEntity.status(401).build();
        chatService.recordTyping(user.getId(), recipientId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{partnerId}/clear")
    public ResponseEntity<Map<String, Boolean>> clearChat(@AuthenticationPrincipal User user,
                                                            @PathVariable Long partnerId) {
        if (user == null) return ResponseEntity.status(401).build();
        chatService.clearChat(user, partnerId);
        return ResponseEntity.ok(Map.of("cleared", true));
    }

    @PostMapping("/{partnerId}/delete-chat")
    public ResponseEntity<Map<String, Boolean>> deleteChat(@AuthenticationPrincipal User user,
                                                             @PathVariable Long partnerId) {
        if (user == null) return ResponseEntity.status(401).build();
        chatService.deleteChat(user, partnerId);
        return ResponseEntity.ok(Map.of("deleted", true));
    }

    @GetMapping("/typing-status/{partnerId}")
    public ResponseEntity<Map<String, Boolean>> getTypingStatus(@AuthenticationPrincipal User user,
                                                                  @PathVariable Long partnerId) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(Map.of("typing", chatService.isTyping(partnerId, user.getId())));
    }
}
