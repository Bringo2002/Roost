package com.roost.repository;

import com.roost.model.Message;
import com.roost.model.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface MessageRepository extends JpaRepository<Message, Long> {

    /** Nonce-based dedup: returns a previous message with the same sender+nonce, if any. */
    Optional<Message> findBySenderAndNonce(User sender, String nonce);



    /** Most recent page of the conversation, newest first -- caller reverses for display.
     *  clearedBeforeId excludes messages at or before a user's "clear chat" cutoff (null = no cutoff). */
    @Query("SELECT m FROM Message m WHERE ((m.sender = :user1 AND m.recipient = :user2) OR (m.sender = :user2 AND m.recipient = :user1)) " +
           "AND (:clearedBeforeId IS NULL OR m.id > :clearedBeforeId) ORDER BY m.timestamp DESC")
    List<Message> findChatHistoryLatestDesc(@Param("user1") User user1, @Param("user2") User user2,
                                             @Param("clearedBeforeId") Long clearedBeforeId, Pageable pageable);

    /** A page of messages older than [beforeId], newest first -- caller reverses for display. */
    @Query("SELECT m FROM Message m WHERE ((m.sender = :user1 AND m.recipient = :user2) OR (m.sender = :user2 AND m.recipient = :user1)) AND m.id < :beforeId " +
           "AND (:clearedBeforeId IS NULL OR m.id > :clearedBeforeId) ORDER BY m.timestamp DESC")
    List<Message> findChatHistoryBeforeDesc(@Param("user1") User user1, @Param("user2") User user2, @Param("beforeId") Long beforeId,
                                             @Param("clearedBeforeId") Long clearedBeforeId, Pageable pageable);

    /** All messages newer than [afterId], oldest first -- used by the client's polling loop so it only fetches what's new instead of the whole conversation. */
    @Query("SELECT m FROM Message m WHERE ((m.sender = :user1 AND m.recipient = :user2) OR (m.sender = :user2 AND m.recipient = :user1)) AND m.id > :afterId " +
           "AND (:clearedBeforeId IS NULL OR m.id > :clearedBeforeId) ORDER BY m.timestamp ASC")
    List<Message> findChatHistoryAfter(@Param("user1") User user1, @Param("user2") User user2, @Param("afterId") Long afterId,
                                        @Param("clearedBeforeId") Long clearedBeforeId);

    /** Ids of the people this user has exchanged messages with in both directions. */
    @Query("SELECT DISTINCT m.sender.id FROM Message m WHERE m.recipient = :user "
            + "AND m.sender IN (SELECT m2.recipient FROM Message m2 WHERE m2.sender = :user)")
    Set<Long> findTwoWayPartnerIds(@Param("user") User user);

    /** Every message the user sent or received, in any conversation. Account
     *  erasure uses it to delete them along with their attachments. */
    @Query("SELECT m FROM Message m WHERE m.sender = :user OR m.recipient = :user")
    List<Message> findAllInvolving(@Param("user") User user);

    /** Whether any message still has this stored file as its attachment. */
    boolean existsByAttachmentStorageKey(String attachmentStorageKey);

    @Query("SELECT DISTINCT u FROM User u WHERE u IN (SELECT m.sender FROM Message m WHERE m.recipient = :user) OR u IN (SELECT m.recipient FROM Message m WHERE m.sender = :user)")
    List<User> findActiveChatPartners(@Param("user") User user);

    @Query("SELECT COUNT(m) FROM Message m WHERE m.recipient = :user AND m.read = false")
    Long countUnreadMessages(@Param("user") User user);

    /** Unread messages for the user, leaving out anyone the user has blocked. */
    @Query("SELECT COUNT(m) FROM Message m WHERE m.recipient = :user AND m.read = false "
            + "AND m.sender.id NOT IN (SELECT b.blocked.id FROM UserBlock b WHERE b.blocker = :user)")
    Long countUnreadNotBlocked(@Param("user") User user);

    @Query("SELECT m FROM Message m WHERE m.sender = :sender AND m.recipient = :recipient AND m.read = false")
    List<Message> findUnreadFromUser(@Param("sender") User sender, @Param("recipient") User recipient);

    @Query("SELECT m FROM Message m LEFT JOIN FETCH m.sender LEFT JOIN FETCH m.recipient WHERE m.id = (SELECT MAX(m2.id) FROM Message m2 WHERE (m2.sender = :user AND m2.recipient = :partner) OR (m2.sender = :partner AND m2.recipient = :user))")
    Message findLastMessage(@Param("user") User user, @Param("partner") User partner);

    @Query("SELECT COUNT(m) FROM Message m WHERE m.sender = :sender AND m.recipient = :recipient AND m.read = false")
    Long countUnreadFromUser(@Param("sender") User sender, @Param("recipient") User recipient);

    /** Bulk mark-as-read: single UPDATE instead of load-mutate-saveAll. */
    @Modifying
    @Query("UPDATE Message m SET m.read = true WHERE m.sender = :sender AND m.recipient = :recipient AND m.read = false")
    int markAllAsRead(@Param("sender") User sender, @Param("recipient") User recipient);

    /** Batch: last message for each partner in a single query. Returns [partnerId, Message]. */
    @Query("SELECT m.sender.id, m FROM Message m LEFT JOIN FETCH m.sender LEFT JOIN FETCH m.recipient " +
           "WHERE m.id IN (SELECT MAX(m2.id) FROM Message m2 " +
           "WHERE (m2.sender = :user AND m2.recipient.id IN :partnerIds) OR (m2.sender.id IN :partnerIds AND m2.recipient = :user) " +
           "GROUP BY CASE WHEN m2.sender = :user THEN m2.recipient.id ELSE m2.sender.id END)")
    List<Object[]> findLastMessagesForPartners(@Param("user") User user, @Param("partnerIds") List<Long> partnerIds);

    /** Batch: unread counts from each partner in a single query. Returns [senderId, count]. */
    @Query("SELECT m.sender.id, COUNT(m) FROM Message m WHERE m.recipient = :recipient AND m.read = false " +
           "AND m.sender.id IN :senderIds GROUP BY m.sender.id")
    List<Object[]> countUnreadFromUsers(@Param("senderIds") List<Long> senderIds, @Param("recipient") User recipient);
}
