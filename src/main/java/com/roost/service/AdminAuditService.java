package com.roost.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.roost.model.AdminAuditLog;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.AdminAuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Writes the admin audit log. Whatever changes something on an admin's behalf
 * calls {@link #record} <em>inside the same transaction as the change</em>, so
 * the two commit together or not at all: there is no admin action without an
 * entry, and no entry for an action that did not happen.
 *
 * <p>The service fails closed. If the entry cannot be built, serialised or
 * written, the exception propagates and rolls the change back with it.
 */
@Service
public class AdminAuditService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AdminAuditLogRepository repository;

    public AdminAuditService(AdminAuditLogRepository repository) {
        this.repository = repository;
    }

    /**
     * Records one admin action. The caller must already be in a transaction;
     * without one this throws instead of writing an entry that could outlive a
     * rolled-back change.
     *
     * <p>The client address is {@code getRemoteAddr()}, which is the real
     * address because the server trusts the proxy's forwarded headers
     * ({@code server.forward-headers-strategy=NATIVE}). It is left out, rather
     * than failing the action, if it is too long to store.
     *
     * @param admin the admin who acted
     * @param action what was done
     * @param targetId the id of the record acted on, or null if there is no single record
     * @param reason why, or null; blank counts as none
     * @param before the record's relevant state before the change, or null
     * @param after the record's relevant state after the change, or null
     * @return the stored entry
     * @throws IllegalArgumentException if {@code admin} is missing or not an admin, or the entry is invalid
     * @throws IllegalStateException if a state cannot be serialised to JSON
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AdminAuditLog record(User admin, AdminAction action, Long targetId, String reason,
                                Map<String, ?> before, Map<String, ?> after) {
        if (admin == null || admin.getRole() != Role.ADMIN) {
            throw new IllegalArgumentException("Only an admin can be recorded as the actor");
        }
        Objects.requireNonNull(action, "action is required");

        AdminAuditLog.Builder entry = AdminAuditLog
                .builder(admin.getId(), admin.getEmail(), action.name(), action.targetType())
                .targetId(targetId)
                .reason(reason == null || reason.isBlank() ? null : reason.strip())
                .beforeState(toJson(before))
                .afterState(toJson(after));
        currentRequest().ifPresent(request -> entry
                .ipAddress(storableAddress(request.getRemoteAddr()))
                .userAgent(request.getHeader("User-Agent")));
        return repository.save(entry.build());
    }

    private static String toJson(Map<String, ?> state) {
        if (state == null) {
            return null;
        }
        try {
            return JSON.writeValueAsString(state);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise the audit state", e);
        }
    }

    private static String storableAddress(String address) {
        return address != null && address.length() <= AdminAuditLog.IP_ADDRESS_MAX_LENGTH ? address : null;
    }

    private static Optional<HttpServletRequest> currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? Optional.of(attributes.getRequest())
                : Optional.empty();
    }
}
