package com.roost.model;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One person's place in one organisation, from invitation to removal. A user
 * has at most one membership per organisation that is not {@code REMOVED}, and
 * a phone number at most one open invitation; the database enforces both.
 */
@Entity
@Table(name = "organisation_membership")
public class OrganisationMembership {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organisation_id", nullable = false)
    private Organisation organisation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MembershipRole role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MembershipStatus status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "invited_phone", length = 20)
    private String invitedPhone;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invited_by")
    private User invitedBy;

    @Column(name = "invited_at")
    private LocalDateTime invitedAt;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "accepted_at")
    private LocalDateTime acceptedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ended_by")
    private User endedBy;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "end_reason", length = 500)
    private String endReason;

    protected OrganisationMembership() {
    }

    /**
     * Creates a membership.
     *
     * @param organisation the organisation joined
     * @param user         the member
     * @param role         what they are within it
     * @param status       where the membership stands
     */
    public OrganisationMembership(Organisation organisation, User user,
                                  MembershipRole role, MembershipStatus status) {
        this.organisation = organisation;
        this.user = user;
        this.role = role;
        this.status = status;
    }

    /**
     * Creates an invitation. It has no user until accepted.
     *
     * @param organisation the organisation inviting
     * @param phone        the invited number in E.164 form
     * @param role         what the person will be
     * @param invitedBy    who is inviting
     * @param now          the time of the invitation
     * @param expiresAt    when it stops being acceptable
     * @return the invitation
     */
    public static OrganisationMembership invitation(Organisation organisation, String phone, MembershipRole role,
                                                    User invitedBy, LocalDateTime now, LocalDateTime expiresAt) {
        OrganisationMembership m = new OrganisationMembership(organisation, null, role, MembershipStatus.INVITED);
        m.invitedPhone = phone;
        m.invitedBy = invitedBy;
        m.invitedAt = now;
        m.expiresAt = expiresAt;
        return m;
    }

    /**
     * Makes an open invitation an active membership. The caller must first have
     * checked that this person verified the invited number.
     *
     * @param member who is accepting
     * @param now    the time of acceptance
     * @throws IllegalStateException if this is not an open, unexpired invitation
     */
    public void accept(User member, LocalDateTime now) {
        if (status != MembershipStatus.INVITED || !expiresAt.isAfter(now)) {
            throw new IllegalStateException("Not an open invitation");
        }
        this.user = member;
        this.status = MembershipStatus.ACTIVE;
        this.acceptedAt = now;
    }

    /**
     * Removes the member, or withdraws the invitation.
     *
     * @param by     who ended it
     * @param reason why, or null
     * @param now    the time it ended
     */
    public void end(User by, String reason, LocalDateTime now) {
        this.status = MembershipStatus.REMOVED;
        this.endedBy = by;
        this.endReason = reason;
        this.endedAt = now;
    }

    /** @return the invited number, or null if never invited */
    public String getInvitedPhone() {
        return invitedPhone;
    }

    /** @return who invited them, or null */
    public User getInvitedBy() {
        return invitedBy;
    }

    /** @return when they were invited, or null */
    public LocalDateTime getInvitedAt() {
        return invitedAt;
    }

    /** @return when the invitation expires, or null */
    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    /** @return when they accepted, or null */
    public LocalDateTime getAcceptedAt() {
        return acceptedAt;
    }

    /** @return who ended it, or null */
    public User getEndedBy() {
        return endedBy;
    }

    /** @return when it ended, or null */
    public LocalDateTime getEndedAt() {
        return endedAt;
    }

    /** @return why it ended, or null */
    public String getEndReason() {
        return endReason;
    }

    /** @return the database id */
    public Long getId() {
        return id;
    }

    /** @return the organisation */
    public Organisation getOrganisation() {
        return organisation;
    }

    /** @return the member, or null while the invitation is open */
    public User getUser() {
        return user;
    }

    /** @return the role within the organisation */
    public MembershipRole getRole() {
        return role;
    }

    /** @return where the membership stands */
    public MembershipStatus getStatus() {
        return status;
    }

    /** @param status the new lifecycle state */
    public void setStatus(MembershipStatus status) {
        this.status = status;
    }

    /** @return when the membership was created */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
