package com.roost.model;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * One thing a member did within an organisation. Rows are never changed or
 * removed; the database refuses it (V25), so this class has no setters. The
 * state columns hold JSON and must not carry phone numbers or other personal
 * details, because an entry cannot be erased.
 */
@Entity
@Table(name = "organisation_audit_event")
public class OrganisationAuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organisation_id", nullable = false, updatable = false)
    private Long organisationId;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private Long actorId;

    @Column(nullable = false, updatable = false, length = 50)
    private String action;

    @Column(name = "target_type", nullable = false, updatable = false, length = 30)
    private String targetType;

    @Column(name = "target_id", updatable = false)
    private Long targetId;

    @Column(updatable = false, length = 1000)
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before_state", updatable = false)
    private String beforeState;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after_state", updatable = false)
    private String afterState;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected OrganisationAuditEvent() {
    }

    /**
     * Creates an entry stamped with the current time.
     *
     * @param organisationId the organisation it happened in
     * @param actorId        who did it
     * @param action         what was done, in upper snake case
     * @param targetType     the kind of record acted on, in upper snake case
     * @param targetId       that record's id, or null
     * @param reason         why, or null
     * @param beforeState    JSON before the action, or null
     * @param afterState     JSON after the action, or null
     */
    public OrganisationAuditEvent(Long organisationId, Long actorId, String action, String targetType,
                                  Long targetId, String reason, String beforeState, String afterState) {
        this.organisationId = organisationId;
        this.actorId = actorId;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.reason = reason;
        this.beforeState = beforeState;
        this.afterState = afterState;
        this.createdAt = LocalDateTime.now();
    }

    /** @return the database id */
    public Long getId() {
        return id;
    }

    /** @return the organisation it happened in */
    public Long getOrganisationId() {
        return organisationId;
    }

    /** @return who did it */
    public Long getActorId() {
        return actorId;
    }

    /** @return what was done */
    public String getAction() {
        return action;
    }

    /** @return the kind of record acted on */
    public String getTargetType() {
        return targetType;
    }

    /** @return the record acted on, or null */
    public Long getTargetId() {
        return targetId;
    }

    /** @return why, or null */
    public String getReason() {
        return reason;
    }

    /** @return JSON before the action, or null */
    public String getBeforeState() {
        return beforeState;
    }

    /** @return JSON after the action, or null */
    public String getAfterState() {
        return afterState;
    }

    /** @return when it happened */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
