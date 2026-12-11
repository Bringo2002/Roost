package com.roost.dto;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.roost.model.AdminAuditLog;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * One line of the admin audit log, as the admin console shows it. The before
 * and after states are plain maps, so they read as JSON objects whichever
 * Jackson version writes the response.
 *
 * @param id the entry's id
 * @param actorId the admin who acted
 * @param actorEmail the admin's email at the time
 * @param action what was done, for example {@code USER_DISABLED}
 * @param targetType the kind of record it was done to, for example {@code USER}
 * @param targetId the record's id, or null when there is no single record
 * @param reason why, or null
 * @param before the record's state before the action, or null
 * @param after the record's state after the action, or null
 * @param ipAddress where the request came from, or null
 * @param userAgent the client that made it, or null
 * @param createdAt when it happened
 */
public record AdminAuditLogEntryDto(Long id, Long actorId, String actorEmail, String action, String targetType,
                                    Long targetId, String reason, Map<String, Object> before,
                                    Map<String, Object> after, String ipAddress, String userAgent,
                                    LocalDateTime createdAt) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};

    /**
     * Builds the console's view of an entry.
     *
     * @param entry the stored entry
     * @return the entry as the console shows it
     */
    public static AdminAuditLogEntryDto from(AdminAuditLog entry) {
        return new AdminAuditLogEntryDto(entry.getId(), entry.getActorId(), entry.getActorEmail(),
                entry.getAction(), entry.getTargetType(), entry.getTargetId(), entry.getReason(),
                state(entry.getBeforeState()), state(entry.getAfterState()),
                entry.getIpAddress(), entry.getUserAgent(), entry.getCreatedAt());
    }

    /** A stored state as an object. Text that is not a JSON object is passed through, never dropped or fatal. */
    private static Map<String, Object> state(String json) {
        if (json == null) {
            return null;
        }
        try {
            return JSON.readValue(json, OBJECT);
        } catch (JsonProcessingException e) {
            return Map.of("unparsed", json);
        }
    }
}
