package com.roost.model;

/** The lifecycle of one assignment. Only {@code ACTIVE} grants anything. */
public enum AssignmentStatus {
    INVITED, ACTIVE, REVOKED, EXPIRED
}
