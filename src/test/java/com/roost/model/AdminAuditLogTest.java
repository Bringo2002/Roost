package com.roost.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Building an {@link AdminAuditLog} entry: no database needed. */
class AdminAuditLogTest {

    private static AdminAuditLog.Builder valid() {
        return AdminAuditLog.builder(7L, "admin@example.com", "USER_DISABLED", "USER");
    }

    @Test
    @DisplayName("a built entry carries what it was given and is stamped with the current time")
    void carriesEverythingItWasGiven() {
        AdminAuditLog entry = valid()
                .targetId(42L)
                .reason("spam")
                .beforeState("{\"enabled\":true}")
                .afterState("{\"enabled\":false}")
                .ipAddress("203.0.113.9")
                .userAgent("Mozilla/5.0")
                .build();

        assertEquals(7L, entry.getActorId());
        assertEquals("admin@example.com", entry.getActorEmail());
        assertEquals("USER_DISABLED", entry.getAction());
        assertEquals("USER", entry.getTargetType());
        assertEquals(42L, entry.getTargetId());
        assertEquals("spam", entry.getReason());
        assertEquals("{\"enabled\":true}", entry.getBeforeState());
        assertEquals("{\"enabled\":false}", entry.getAfterState());
        assertEquals("203.0.113.9", entry.getIpAddress());
        assertEquals("Mozilla/5.0", entry.getUserAgent());
        assertNotNull(entry.getCreatedAt());
        assertNull(entry.getId());
    }

    @Test
    @DisplayName("everything beyond the four required fields is optional")
    void optionalFieldsDefaultToNull() {
        AdminAuditLog entry = valid().build();

        assertNull(entry.getTargetId());
        assertNull(entry.getReason());
        assertNull(entry.getBeforeState());
        assertNull(entry.getAfterState());
        assertNull(entry.getIpAddress());
        assertNull(entry.getUserAgent());
    }

    @Test
    @DisplayName("an entry without an actor, or with a blank actor email, is refused")
    void requiresAnActor() {
        assertThrows(IllegalArgumentException.class,
                () -> AdminAuditLog.builder(null, "admin@example.com", "USER_DISABLED", "USER").build());
        assertThrows(IllegalArgumentException.class,
                () -> AdminAuditLog.builder(7L, "  ", "USER_DISABLED", "USER").build());
        assertThrows(IllegalArgumentException.class,
                () -> AdminAuditLog.builder(7L, null, "USER_DISABLED", "USER").build());
    }

    @Test
    @DisplayName("an action or target type the database would refuse is refused up front")
    void rejectsMalformedVocabulary() {
        for (String action : new String[] {null, "", "user_disabled", "US", "1_BAD", "HAS SPACE", "A".repeat(51)}) {
            assertThrows(IllegalArgumentException.class,
                    () -> AdminAuditLog.builder(7L, "a@b.c", action, "USER").build(), "action: " + action);
        }
        for (String type : new String[] {null, "", "user", "U", "1_BAD", "A".repeat(31)}) {
            assertThrows(IllegalArgumentException.class,
                    () -> AdminAuditLog.builder(7L, "a@b.c", "USER_DISABLED", type).build(), "type: " + type);
        }
    }

    @Test
    @DisplayName("the longest allowed action and target type are accepted")
    void acceptsTheLongestAllowedVocabulary() {
        AdminAuditLog entry = AdminAuditLog.builder(7L, "a@b.c", "A".repeat(50), "B".repeat(30)).build();

        assertEquals(50, entry.getAction().length());
        assertEquals(30, entry.getTargetType().length());
    }

    @Test
    @DisplayName("a reason longer than the column is refused rather than silently cut")
    void rejectsAnOverlongReason() {
        assertThrows(IllegalArgumentException.class,
                () -> valid().reason("x".repeat(AdminAuditLog.REASON_MAX_LENGTH + 1)).build());

        assertEquals(AdminAuditLog.REASON_MAX_LENGTH,
                valid().reason("x".repeat(AdminAuditLog.REASON_MAX_LENGTH)).build().getReason().length());
    }

    @Test
    @DisplayName("an overlong user agent is cut to fit, so it can never fail an admin action")
    void truncatesAnOverlongUserAgent() {
        AdminAuditLog entry = valid().userAgent("u".repeat(AdminAuditLog.USER_AGENT_MAX_LENGTH + 200)).build();

        assertEquals(AdminAuditLog.USER_AGENT_MAX_LENGTH, entry.getUserAgent().length());
    }

    @Test
    @DisplayName("an IP address longer than any real address is refused")
    void rejectsAnOverlongIpAddress() {
        assertThrows(IllegalArgumentException.class,
                () -> valid().ipAddress("1".repeat(AdminAuditLog.IP_ADDRESS_MAX_LENGTH + 1)).build());
    }
}
