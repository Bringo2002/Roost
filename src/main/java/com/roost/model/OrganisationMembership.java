package com.roost.model;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One user's place in one organisation. A user has at most one membership per
 * organisation that is not {@code REMOVED}; the database enforces that.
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

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MembershipRole role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MembershipStatus status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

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

    /** @return the database id */
    public Long getId() {
        return id;
    }

    /** @return the organisation */
    public Organisation getOrganisation() {
        return organisation;
    }

    /** @return the member */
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
