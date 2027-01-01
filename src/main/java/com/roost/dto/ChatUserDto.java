package com.roost.dto;

import com.roost.model.User;
import java.time.LocalDateTime;

/**
 * A chat participant, as returned to the signed-in user. Their own entry
 * carries their email, which the app compares with the signed-in email to
 * tell their messages from the other person's. The other person's email is
 * never included, and their phone number only once each has messaged the
 * other, so that messaging a stranger does not reveal how to reach them.
 * Includes lastActiveAt, which drives the online/last-seen indicator.
 */
public class ChatUserDto {

    private final Long id;
    private final String name;
    private final String email;
    private final String phone;
    private final LocalDateTime lastActiveAt;

    public ChatUserDto(Long id, String name, String email, String phone, LocalDateTime lastActiveAt) {
        this.id = id;
        this.name = name;
        this.email = email;
        this.phone = phone;
        this.lastActiveAt = lastActiveAt;
    }

    /** The signed-in user's own entry. */
    public static ChatUserDto own(User user) {
        return new ChatUserDto(user.getId(), user.getName(), user.getEmail(), user.getPhone(), user.getLastActiveAt());
    }

    /**
     * The other person's entry.
     *
     * @param user the other person
     * @param sharePhone whether each of the two has messaged the other
     */
    public static ChatUserDto partner(User user, boolean sharePhone) {
        return new ChatUserDto(user.getId(), user.getName(), null,
                sharePhone ? user.getPhone() : null, user.getLastActiveAt());
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public String getPhone() {
        return phone;
    }

    public LocalDateTime getLastActiveAt() {
        return lastActiveAt;
    }
}
