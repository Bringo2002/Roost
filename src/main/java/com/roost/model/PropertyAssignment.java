package com.roost.model;

import jakarta.persistence.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;

/**
 * One person's purpose on one listing. It gives nothing beyond that listing.
 * A deleted listing takes its assignments with it; what was done is kept in
 * the organisation audit log.
 */
@Entity
@Table(name = "property_assignment")
public class PropertyAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "property_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Property property;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organisation_id")
    private Organisation organisation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "invited_phone", length = 20)
    private String invitedPhone;

    @Enumerated(EnumType.STRING)
    @Column(name = "assignment_type", nullable = false, length = 20)
    private AssignmentType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AssignmentStatus status;

    @Column(name = "valid_from")
    private LocalDateTime validFrom;

    @Column(name = "valid_until")
    private LocalDateTime validUntil;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "granted_by", nullable = false)
    private User grantedBy;

    @Column(name = "granted_at", nullable = false)
    private LocalDateTime grantedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "changed_by")
    private User changedBy;

    @Column(name = "changed_at")
    private LocalDateTime changedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "revoked_by")
    private User revokedBy;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "revoke_reason", length = 500)
    private String revokeReason;

    protected PropertyAssignment() {
    }

    /**
     * Creates an active assignment for someone who already has an account.
     *
     * @param property     the listing
     * @param organisation the organisation it is for, or null for an individual landlord
     * @param user         the assigned person
     * @param type         what they do
     * @param grantedBy    who assigned them
     * @param now          when
     * @return the assignment
     */
    public static PropertyAssignment grant(Property property, Organisation organisation, User user,
                                           AssignmentType type, User grantedBy, LocalDateTime now) {
        PropertyAssignment a = new PropertyAssignment();
        a.property = property;
        a.organisation = organisation;
        a.user = user;
        a.type = type;
        a.status = AssignmentStatus.ACTIVE;
        a.validFrom = now;
        a.grantedBy = grantedBy;
        a.grantedAt = now;
        return a;
    }

    /**
     * Ends the assignment, keeping who ended it and why.
     *
     * @param by     who ended it
     * @param reason why, or null
     * @param now    when
     */
    public void revoke(User by, String reason, LocalDateTime now) {
        this.status = AssignmentStatus.REVOKED;
        this.revokedBy = by;
        this.revokedAt = now;
        this.revokeReason = reason;
    }

    /** @return the database id */
    public Long getId() {
        return id;
    }

    /** @return the listing */
    public Property getProperty() {
        return property;
    }

    /** @return the organisation, or null */
    public Organisation getOrganisation() {
        return organisation;
    }

    /** @return the assigned person, or null while invited */
    public User getUser() {
        return user;
    }

    /** @return the invited number, or null */
    public String getInvitedPhone() {
        return invitedPhone;
    }

    /** @return what they do */
    public AssignmentType getType() {
        return type;
    }

    /** @return where it stands */
    public AssignmentStatus getStatus() {
        return status;
    }

    /** @return when it took effect, or null */
    public LocalDateTime getValidFrom() {
        return validFrom;
    }

    /** @return when it lapses, or null for no end */
    public LocalDateTime getValidUntil() {
        return validUntil;
    }

    /** @return who assigned them */
    public User getGrantedBy() {
        return grantedBy;
    }

    /** @return when they were assigned */
    public LocalDateTime getGrantedAt() {
        return grantedAt;
    }

    /** @return who last changed it, or null */
    public User getChangedBy() {
        return changedBy;
    }

    /** @return when it was last changed, or null */
    public LocalDateTime getChangedAt() {
        return changedAt;
    }

    /** @return who revoked it, or null */
    public User getRevokedBy() {
        return revokedBy;
    }

    /** @return when it was revoked, or null */
    public LocalDateTime getRevokedAt() {
        return revokedAt;
    }

    /** @return why it was revoked, or null */
    public String getRevokeReason() {
        return revokeReason;
    }
}
