package com.roost.service;

import com.roost.dto.ConversationSummaryDto;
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

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * How "delete chat" shapes the conversation list: a deleted chat stays out of
 * the list until a newer message arrives, and the list asks for all deleted
 * chats in one query rather than one query per partner.
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceHiddenChatsTest {

    @Mock private MessageRepository messageRepository;
    @Mock private UserRepository userRepository;
    @Mock private MessageReactionRepository reactionRepository;
    @Mock private ChatVisibilityRepository chatVisibilityRepository;
    @Mock private UserBlockRepository userBlockRepository;
    @Mock private R2StorageService r2StorageService;
    @Mock private FirebasePushService firebasePushService;

    @InjectMocks
    private ChatService chatService;

    private User me;
    private User bob;
    private User carol;
    private User dave;

    @BeforeEach
    void setUp() {
        me = user(1L, "Me");
        bob = user(2L, "Bob");
        carol = user(3L, "Carol");
        dave = user(4L, "Dave");
    }

    private static User user(Long id, String name) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setRole(Role.TENANT);
        u.setEnabled(true);
        u.setPublicKey("public-key");
        return u;
    }

    private Object[] lastMessage(long messageId, User from, User to) {
        Message m = new Message();
        m.setId(messageId);
        m.setSender(from);
        m.setRecipient(to);
        m.setContent("hi");
        m.setTimestamp(LocalDateTime.now());
        return new Object[]{messageId, m};
    }

    /** Builds the List<Object[]> that the batch repository queries return. */
    private static List<Object[]> rows(Object[]... rows) {
        return Arrays.asList(rows);
    }

    @Test
    @DisplayName("a deleted chat with no newer message is left out of the conversation list")
    void deletedChatIsHidden() {
        when(messageRepository.findActiveChatPartners(me)).thenReturn(List.of(bob, carol));
        when(userBlockRepository.findBlockedIdsByBlocker(me)).thenReturn(List.of());
        when(messageRepository.findLastMessagesForPartners(me, List.of(2L, 3L)))
                .thenReturn(rows(lastMessage(10L, bob, me), lastMessage(11L, carol, me)));
        when(messageRepository.countUnreadFromUsers(List.of(2L, 3L), me)).thenReturn(List.of());
        when(chatVisibilityRepository.findHiddenChats(me)).thenReturn(rows(new Object[]{2L, 10L}));

        List<ConversationSummaryDto> conversations = chatService.getConversations(me);

        assertEquals(1, conversations.size());
        assertEquals(3L, conversations.get(0).getPartner().getId());
    }

    @Test
    @DisplayName("a deleted chat comes back once the partner sends a newer message")
    void deletedChatReappearsOnNewMessage() {
        when(messageRepository.findActiveChatPartners(me)).thenReturn(List.of(bob));
        when(userBlockRepository.findBlockedIdsByBlocker(me)).thenReturn(List.of());
        when(messageRepository.findLastMessagesForPartners(me, List.of(2L)))
                .thenReturn(rows(lastMessage(12L, bob, me)));
        when(messageRepository.countUnreadFromUsers(List.of(2L), me)).thenReturn(List.of());
        when(chatVisibilityRepository.findHiddenChats(me)).thenReturn(rows(new Object[]{2L, 10L}));

        assertEquals(1, chatService.getConversations(me).size());
    }

    @Test
    @DisplayName("active chats also leave out a deleted chat with no newer message")
    void activeChatsSkipDeletedChats() {
        when(messageRepository.findActiveChatPartners(me)).thenReturn(List.of(bob, carol));
        when(userBlockRepository.findBlockedIdsByBlocker(me)).thenReturn(List.of());
        when(messageRepository.findLastMessagesForPartners(me, List.of(2L, 3L)))
                .thenReturn(rows(lastMessage(10L, bob, me), lastMessage(11L, carol, me)));
        when(chatVisibilityRepository.findHiddenChats(me)).thenReturn(rows(new Object[]{3L, 11L}));

        assertEquals(List.of(bob), chatService.getActiveChats(me));
    }

    @Test
    @DisplayName("a deleted chat with no messages at all stays hidden")
    void deletedChatWithoutMessagesStaysHidden() {
        when(messageRepository.findActiveChatPartners(me)).thenReturn(List.of(bob));
        when(userBlockRepository.findBlockedIdsByBlocker(me)).thenReturn(List.of());
        when(messageRepository.findLastMessagesForPartners(me, List.of(2L))).thenReturn(List.of());
        when(chatVisibilityRepository.findHiddenChats(me)).thenReturn(rows(new Object[]{2L, 0L}));

        assertTrue(chatService.getActiveChats(me).isEmpty());
    }

    @Test
    @DisplayName("the conversation list asks for deleted chats once, not once per partner")
    void hiddenChatsAreLookedUpInOneQuery() {
        when(messageRepository.findActiveChatPartners(me)).thenReturn(List.of(bob, carol, dave));
        when(userBlockRepository.findBlockedIdsByBlocker(me)).thenReturn(List.of());
        when(messageRepository.findLastMessagesForPartners(me, List.of(2L, 3L, 4L)))
                .thenReturn(rows(lastMessage(10L, bob, me), lastMessage(11L, carol, me),
                        lastMessage(12L, dave, me)));
        when(messageRepository.countUnreadFromUsers(List.of(2L, 3L, 4L), me)).thenReturn(List.of());
        when(chatVisibilityRepository.findHiddenChats(me)).thenReturn(List.of());

        assertEquals(3, chatService.getConversations(me).size());

        verify(chatVisibilityRepository, times(1)).findHiddenChats(me);
        verify(chatVisibilityRepository, never()).findByUserAndPartner(any(), any());
    }

    @Test
    @DisplayName("the conversation list shares a partner's phone only when both have messaged")
    void conversationList_sharesPhoneOnlyWhenTwoWay() {
        bob.setPhone("+254700000002");
        carol.setPhone("+254700000003");
        when(messageRepository.findActiveChatPartners(me)).thenReturn(List.of(bob, carol));
        when(messageRepository.findLastMessagesForPartners(any(), any()))
                .thenReturn(rows(lastMessage(10L, bob, me), lastMessage(11L, carol, me)));
        when(messageRepository.findTwoWayPartnerIds(me)).thenReturn(Set.of(2L));

        List<ConversationSummaryDto> summaries = chatService.getConversations(me);

        assertEquals(2, summaries.size());
        for (ConversationSummaryDto summary : summaries) {
            String expected = summary.getPartner().getId() == 2L ? "+254700000002" : null;
            assertEquals(expected, summary.getPartner().getPhone());
        }
    }
}
