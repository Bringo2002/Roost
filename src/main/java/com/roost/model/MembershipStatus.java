package com.roost.model;

/** The lifecycle of one membership. Only {@code ACTIVE} grants anything. */
public enum MembershipStatus {
    INVITED, ACTIVE, SUSPENDED, REMOVED
}
