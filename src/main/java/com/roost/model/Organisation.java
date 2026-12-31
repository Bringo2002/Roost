package com.roost.model;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * A property management company. It is not an account: people act for it
 * through an {@link OrganisationMembership}.
 */
@Entity
@Table(name = "organisation")
public class Organisation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "legal_name", nullable = false, length = 200)
    private String legalName;

    @Column(name = "display_name", length = 120)
    private String displayName;

    @Column(name = "registration_number", length = 100)
    private String registrationNumber;

    @Column(name = "registered_country", length = 2)
    private String registeredCountry;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrganisationStatus status = OrganisationStatus.DRAFT;

    @Column(name = "status_reason", length = 500)
    private String statusReason;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    protected Organisation() {
    }

    /**
     * Creates a draft organisation.
     *
     * @param legalName          registered company name
     * @param displayName        name shown to people, may be null
     * @param registrationNumber company registration number, may be null
     * @param registeredCountry  two-letter country code, may be null
     * @param createdBy          the person registering it
     */
    public Organisation(String legalName, String displayName, String registrationNumber,
                        String registeredCountry, User createdBy) {
        this.legalName = legalName;
        this.displayName = displayName;
        this.registrationNumber = registrationNumber;
        this.registeredCountry = registeredCountry;
        this.createdBy = createdBy;
    }

    /** @return the database id */
    public Long getId() {
        return id;
    }

    /** @return the registered company name */
    public String getLegalName() {
        return legalName;
    }

    /** @return the name shown to people, or null */
    public String getDisplayName() {
        return displayName;
    }

    /** @return the registration number, or null */
    public String getRegistrationNumber() {
        return registrationNumber;
    }

    /** @return the two-letter country code, or null */
    public String getRegisteredCountry() {
        return registeredCountry;
    }

    /** @return the current status */
    public OrganisationStatus getStatus() {
        return status;
    }

    /** @return why the status was last decided, or null */
    public String getStatusReason() {
        return statusReason;
    }

    /** @return the person who registered it */
    public User getCreatedBy() {
        return createdBy;
    }

    /** @return when it was registered */
    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
