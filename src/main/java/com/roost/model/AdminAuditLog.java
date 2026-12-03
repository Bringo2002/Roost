package com.roost.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.regex.Pattern;

/**
 * One line of the admin audit log: an admin changed something. Rows are never
 * changed or removed; the database refuses it (V15), so this class has no
 * setters and entries are made through {@link #builder}.
 *
 * <p>The target is a soft reference ({@code targetType} + {@code targetId}),
 * because an admin may delete the very record an entry describes. The state
 * columns hold JSON snapshots taken at the time of the action.
 */
@Entity
@Table(name = "admin_audit_log")
public class AdminAuditLog {

    /** Longest reason the column holds. */
    public static final int REASON_MAX_LENGTH = 1000;
    /** Longest text form of an IP address (a full IPv6 address with an IPv4 tail). */
    public static final int IP_ADDRESS_MAX_LENGTH = 45;
    /** Longest user agent kept; anything longer is cut. */
    public static final int USER_AGENT_MAX_LENGTH = 500;

    // Same rules as ck_admin_audit_log_action and ck_admin_audit_log_target_type in V15.
    private static final Pattern ACTION_FORMAT = Pattern.compile("^[A-Z][A-Z0-9_]{2,49}$");
    private static final Pattern TARGET_TYPE_FORMAT = Pattern.compile("^[A-Z][A-Z0-9_]{1,29}$");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private Long actorId;

    @Column(name = "actor_email", nullable = false, updatable = false, length = 255)
    private String actorEmail;

    @Column(nullable = false, updatable = false, length = 50)
    private String action;

    @Column(name = "target_type", nullable = false, updatable = false, length = 30)
    private String targetType;

    @Column(name = "target_id", updatable = false)
    private Long targetId;

    @Column(updatable = false, length = REASON_MAX_LENGTH)
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before_state", updatable = false)
    private String beforeState;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after_state", updatable = false)
    private String afterState;

    @Column(name = "ip_address", updatable = false, length = IP_ADDRESS_MAX_LENGTH)
    private String ipAddress;

    @Column(name = "user_agent", updatable = false, length = USER_AGENT_MAX_LENGTH)
    private String userAgent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected AdminAuditLog() {}

    /**
     * Starts an entry. The four arguments are the ones every entry needs; the
     * rest is added on the builder.
     *
     * @param actorId the admin who acted
     * @param actorEmail the admin's email at the time, kept because erasure rewrites the user row
     * @param action what was done, in upper snake case, for example {@code USER_DISABLED}
     * @param targetType the kind of record it was done to, in upper snake case, for example {@code USER}
     * @return a builder for the entry
     */
    public static Builder builder(Long actorId, String actorEmail, String action, String targetType) {
        return new Builder(actorId, actorEmail, action, targetType);
    }

    /** Builds an {@link AdminAuditLog}, checking the same rules the database enforces. */
    public static final class Builder {
        private final Long actorId;
        private final String actorEmail;
        private final String action;
        private final String targetType;
        private Long targetId;
        private String reason;
        private String beforeState;
        private String afterState;
        private String ipAddress;
        private String userAgent;

        private Builder(Long actorId, String actorEmail, String action, String targetType) {
            this.actorId = actorId;
            this.actorEmail = actorEmail;
            this.action = action;
            this.targetType = targetType;
        }

        /**
         * @param targetId the id of the record acted on, or null when the action has no single record
         * @return this builder
         */
        public Builder targetId(Long targetId) {
            this.targetId = targetId;
            return this;
        }

        /**
         * @param reason why the admin did it, at most {@link AdminAuditLog#REASON_MAX_LENGTH} characters
         * @return this builder
         */
        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        /**
         * @param beforeState a JSON snapshot of the record before the action, or null
         * @return this builder
         */
        public Builder beforeState(String beforeState) {
            this.beforeState = beforeState;
            return this;
        }

        /**
         * @param afterState a JSON snapshot of the record after the action, or null
         * @return this builder
         */
        public Builder afterState(String afterState) {
            this.afterState = afterState;
            return this;
        }

        /**
         * @param ipAddress the single address the request came from, at most
         *                  {@link AdminAuditLog#IP_ADDRESS_MAX_LENGTH} characters
         * @return this builder
         */
        public Builder ipAddress(String ipAddress) {
            this.ipAddress = ipAddress;
            return this;
        }

        /**
         * @param userAgent the client's user agent; cut to {@link AdminAuditLog#USER_AGENT_MAX_LENGTH} if longer
         * @return this builder
         */
        public Builder userAgent(String userAgent) {
            this.userAgent = userAgent;
            return this;
        }

        /**
         * Builds the entry, stamped with the current time.
         *
         * @return the entry, ready to save
         * @throws IllegalArgumentException if a required value is missing, the action or target
         *         type is malformed, or the reason or IP address is too long for its column
         */
        public AdminAuditLog build() {
            if (actorId == null) {
                throw new IllegalArgumentException("actorId is required");
            }
            if (actorEmail == null || actorEmail.isBlank()) {
                throw new IllegalArgumentException("actorEmail is required");
            }
            if (action == null || !ACTION_FORMAT.matcher(action).matches()) {
                throw new IllegalArgumentException("action must be UPPER_SNAKE_CASE, 3-50 characters: " + action);
            }
            if (targetType == null || !TARGET_TYPE_FORMAT.matcher(targetType).matches()) {
                throw new IllegalArgumentException(
                        "targetType must be UPPER_SNAKE_CASE, 2-30 characters: " + targetType);
            }
            if (reason != null && reason.length() > REASON_MAX_LENGTH) {
                throw new IllegalArgumentException("reason is longer than " + REASON_MAX_LENGTH + " characters");
            }
            if (ipAddress != null && ipAddress.length() > IP_ADDRESS_MAX_LENGTH) {
                throw new IllegalArgumentException("ipAddress is longer than " + IP_ADDRESS_MAX_LENGTH + " characters");
            }
            AdminAuditLog entry = new AdminAuditLog();
            entry.actorId = actorId;
            entry.actorEmail = actorEmail;
            entry.action = action;
            entry.targetType = targetType;
            entry.targetId = targetId;
            entry.reason = reason;
            entry.beforeState = beforeState;
            entry.afterState = afterState;
            entry.ipAddress = ipAddress;
            entry.userAgent = userAgent != null && userAgent.length() > USER_AGENT_MAX_LENGTH
                    ? userAgent.substring(0, USER_AGENT_MAX_LENGTH)
                    : userAgent;
            entry.createdAt = LocalDateTime.now();
            return entry;
        }
    }

    public Long getId() { return id; }
    public Long getActorId() { return actorId; }
    public String getActorEmail() { return actorEmail; }
    public String getAction() { return action; }
    public String getTargetType() { return targetType; }
    public Long getTargetId() { return targetId; }
    public String getReason() { return reason; }
    public String getBeforeState() { return beforeState; }
    public String getAfterState() { return afterState; }
    public String getIpAddress() { return ipAddress; }
    public String getUserAgent() { return userAgent; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
