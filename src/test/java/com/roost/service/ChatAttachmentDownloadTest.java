package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.ChatVisibility;
import com.roost.model.Message;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.ChatVisibilityRepository;
import com.roost.repository.MessageReactionRepository;
import com.roost.repository.MessageRepository;
import com.roost.repository.UserBlockRepository;
import com.roost.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Attachments are no longer forced into every history response: a client can
 * ask for history without them and fetch each one on its own. These tests
 * cover both halves, including who is allowed to fetch one.
 */
@ExtendWith(MockitoExtension.class)
class ChatAttachmentDownloadTest {

    private static final byte[] CIPHERTEXT = {9, 8, 7, 6};

    @Mock private MessageRepository messageRepository;
    @Mock private UserRepository userRepository;
    @Mock private MessageReactionRepository reactionRepository;
    @Mock private ChatVisibilityRepository chatVisibilityRepository;
    @Mock private UserBlockRepository userBlockRepository;
    @Mock private R2StorageService r2StorageService;
    @Mock private FirebasePushService firebasePushService;

    @InjectMocks
    private ChatService chatService;

    private User alice;
    private User bob;
    private User carol;

    @BeforeEach
    void setUp() {
        alice = user(1L, "Alice");
        bob = user(2L, "Bob");
        carol = user(3L, "Carol");
    }

    private static User user(Long id, String name) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setRole(Role.TENANT);
        u.setEnabled(true);
        return u;
    }

    /** A message from Alice to Bob; with a stored attachment when {@code storageKey} is set. */
    private Message message(Long id, String storageKey) {
        Message m = new Message();
        m.setId(id);
        m.setSender(alice);
        m.setRecipient(bob);
        m.setContent("");
        m.setAttachmentStorageKey(storageKey);
        return m;
    }

    private void stubNotBlockedNotCleared(User viewer, User other) {
        when(userBlockRepository.existsByBlockerAndBlocked(viewer, other)).thenReturn(false);
        when(chatVisibilityRepository.findByUserAndPartner(viewer, other)).thenReturn(Optional.empty());
    }

    private static ApiException notFound(Throwable t) {
        ApiException e = (ApiException) t;
        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
        return e;
    }

    // -- history ---------------------------------------------------------

    private void stubHistory(Message... messages) {
        when(userRepository.findById(2L)).thenReturn(Optional.of(bob));
        when(userBlockRepository.existsByBlockerAndBlocked(alice, bob)).thenReturn(false);
        when(chatVisibilityRepository.findByUserAndPartner(alice, bob)).thenReturn(Optional.empty());
        when(messageRepository.findChatHistoryLatestDesc(any(), any(), any(), any()))
                .thenReturn(new ArrayList<>(List.of(messages)));
    }

    @Test
    @DisplayName("history without inlined attachments never downloads them")
    void historyWithoutInliningSkipsStorage() {
        stubHistory(message(10L, "attachments/a"));

        List<Message> history = chatService.getChatHistory(alice, 2L, null, null, null, false);

        assertEquals(1, history.size());
        assertNull(history.get(0).getAttachmentData());
        verifyNoInteractions(r2StorageService);
    }

    @Test
    @DisplayName("history with inlined attachments, the default, still downloads them")
    void historyWithInliningDownloads() {
        stubHistory(message(10L, "attachments/a"));
        when(r2StorageService.download("attachments/a")).thenReturn(CIPHERTEXT);

        List<Message> history = chatService.getChatHistory(alice, 2L, null, null, null);

        assertEquals(Base64.getEncoder().encodeToString(CIPHERTEXT), history.get(0).getAttachmentData());
    }

    // -- one attachment --------------------------------------------------

    @Test
    @DisplayName("the sender can fetch the attachment")
    void senderCanFetch() {
        when(messageRepository.findById(10L)).thenReturn(Optional.of(message(10L, "attachments/a")));
        stubNotBlockedNotCleared(alice, bob);
        when(r2StorageService.download("attachments/a")).thenReturn(CIPHERTEXT);

        assertArrayEquals(CIPHERTEXT, chatService.getAttachment(alice, 10L));
    }

    @Test
    @DisplayName("the recipient can fetch the attachment")
    void recipientCanFetch() {
        when(messageRepository.findById(10L)).thenReturn(Optional.of(message(10L, "attachments/a")));
        stubNotBlockedNotCleared(bob, alice);
        when(r2StorageService.download("attachments/a")).thenReturn(CIPHERTEXT);

        assertArrayEquals(CIPHERTEXT, chatService.getAttachment(bob, 10L));
    }

    @Test
    @DisplayName("someone outside the conversation gets not found and nothing is downloaded")
    void outsiderIsRefused() {
        when(messageRepository.findById(10L)).thenReturn(Optional.of(message(10L, "attachments/a")));

        notFound(assertThrows(ApiException.class, () -> chatService.getAttachment(carol, 10L)));
        verifyNoInteractions(r2StorageService);
    }

    @Test
    @DisplayName("an unknown message is not found")
    void unknownMessage() {
        when(messageRepository.findById(99L)).thenReturn(Optional.empty());

        notFound(assertThrows(ApiException.class, () -> chatService.getAttachment(alice, 99L)));
    }

    @Test
    @DisplayName("a message without an attachment is not found")
    void messageWithoutAttachment() {
        when(messageRepository.findById(10L)).thenReturn(Optional.of(message(10L, null)));

        notFound(assertThrows(ApiException.class, () -> chatService.getAttachment(alice, 10L)));
        verifyNoInteractions(r2StorageService);
    }

    @Test
    @DisplayName("an attachment from someone you blocked is not found")
    void blockedPartner() {
        when(messageRepository.findById(10L)).thenReturn(Optional.of(message(10L, "attachments/a")));
        when(userBlockRepository.existsByBlockerAndBlocked(bob, alice)).thenReturn(true);

        notFound(assertThrows(ApiException.class, () -> chatService.getAttachment(bob, 10L)));
        verifyNoInteractions(r2StorageService);
    }

    @Test
    @DisplayName("an attachment at or before your clear-chat cutoff is not found")
    void clearedChat() {
        when(messageRepository.findById(10L)).thenReturn(Optional.of(message(10L, "attachments/a")));
        when(userBlockRepository.existsByBlockerAndBlocked(bob, alice)).thenReturn(false);
        ChatVisibility visibility = new ChatVisibility();
        visibility.setClearedBeforeMessageId(10L);
        when(chatVisibilityRepository.findByUserAndPartner(bob, alice)).thenReturn(Optional.of(visibility));

        notFound(assertThrows(ApiException.class, () -> chatService.getAttachment(bob, 10L)));
        verifyNoInteractions(r2StorageService);
    }

    @Test
    @DisplayName("a storage failure is reported as unavailable, not as a missing attachment")
    void storageFailure() {
        when(messageRepository.findById(10L)).thenReturn(Optional.of(message(10L, "attachments/a")));
        stubNotBlockedNotCleared(alice, bob);
        when(r2StorageService.download("attachments/a")).thenThrow(new IllegalStateException("r2 down"));

        ApiException e = assertThrows(ApiException.class, () -> chatService.getAttachment(alice, 10L));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatus());
    }
}
