package com.roost.model;

/** Where an organisation stands. Only {@code VERIFIED} may publish. */
public enum OrganisationStatus {
    DRAFT, PENDING_REVIEW, VERIFIED, REJECTED, SUSPENDED, REVOKED
}
