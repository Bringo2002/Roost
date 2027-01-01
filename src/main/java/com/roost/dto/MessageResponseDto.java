package com.roost.dto;

import com.roost.model.Message;
import com.roost.model.User;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * Response shape for sendMessage/getChatHistory/editMessage. Mirrors
 * Message field-for-field (matching the frontend's Message.fromJson
 * exactly -- see lib/models/message.dart) except sender/recipient go
 * through ChatUserDto and reactions go through
 * MessageReactionResponseDto, instead of serializing the raw User
 * entities each of those otherwise pulls in. attachmentStorageKey is
 * deliberately omitted -- it's an internal R2 key, not something the
 * client reads (it works from attachmentData, populated separately by
 * ChatService before this DTO is built).
 */
public class MessageResponseDto {

    private final Long id;
    private final ChatUserDto sender;
    private final ChatUserDto recipient;
    private final String content;
    private final String nonce;
    private final LocalDateTime timestamp;
    private final boolean read;
    private final Long replyToMessageId;
    private final boolean edited;
    private final LocalDateTime editedAt;
    private final List<MessageReactionResponseDto> reactions;
    private final boolean hasAttachment;
    private final String attachmentData;
    private final String attachmentNonce;
    private final String attachmentMeta;
    private final String attachmentMetaNonce;

    private MessageResponseDto(Message m, Long viewerId, Set<Long> twoWayPartnerIds) {
        this.id = m.getId();
        this.sender = participant(m.getSender(), viewerId, twoWayPartnerIds);
        this.recipient = participant(m.getRecipient(), viewerId, twoWayPartnerIds);
        this.content = m.getContent();
        this.nonce = m.getNonce();
        this.timestamp = m.getTimestamp();
        this.read = m.isRead();
        this.replyToMessageId = m.getReplyToMessageId();
        this.edited = m.isEdited();
        this.editedAt = m.getEditedAt();
        this.reactions = m.getReactions().stream().map(MessageReactionResponseDto::new).toList();
        this.hasAttachment = m.hasAttachment();
        this.attachmentData = m.getAttachmentData();
        this.attachmentNonce = m.getAttachmentNonce();
        this.attachmentMeta = m.getAttachmentMeta();
        this.attachmentMetaNonce = m.getAttachmentMetaNonce();
    }

    /**
     * The message as {@code viewerId} may see it.
     *
     * @param m the message, or null
     * @param viewerId the signed-in participant
     * @param twoWayPartnerIds the people the viewer has exchanged messages
     *        with in both directions
     */
    public static MessageResponseDto from(Message m, Long viewerId, Set<Long> twoWayPartnerIds) {
        return m == null ? null : new MessageResponseDto(m, viewerId, twoWayPartnerIds);
    }

    /** {@link #from(Message, Long, Set)} for a page of history. */
    public static List<MessageResponseDto> from(List<Message> messages, Long viewerId, Set<Long> twoWayPartnerIds) {
        return messages.stream().map(m -> new MessageResponseDto(m, viewerId, twoWayPartnerIds)).toList();
    }

    private static ChatUserDto participant(User user, Long viewerId, Set<Long> twoWayPartnerIds) {
        return user.getId().equals(viewerId)
                ? ChatUserDto.own(user)
                : ChatUserDto.partner(user, twoWayPartnerIds.contains(user.getId()));
    }

    public Long getId() { return id; }
    public ChatUserDto getSender() { return sender; }
    public ChatUserDto getRecipient() { return recipient; }
    public String getContent() { return content; }
    public String getNonce() { return nonce; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public boolean isRead() { return read; }
    public Long getReplyToMessageId() { return replyToMessageId; }
    public boolean isEdited() { return edited; }
    public LocalDateTime getEditedAt() { return editedAt; }
    public List<MessageReactionResponseDto> getReactions() { return reactions; }
    /**
     * Whether the message carries an attachment, whether or not its bytes are
     * inlined in {@link #getAttachmentData()}. Lets a client that asked for
     * history without inlined attachments know which messages to fetch.
     */
    public boolean isHasAttachment() { return hasAttachment; }
    public String getAttachmentData() { return attachmentData; }
    public String getAttachmentNonce() { return attachmentNonce; }
    public String getAttachmentMeta() { return attachmentMeta; }
    public String getAttachmentMetaNonce() { return attachmentMetaNonce; }
}
