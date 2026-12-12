package com.roost.service;

/**
 * Everything an admin can do that is recorded in the audit log. The constant's
 * name is the {@code action} stored on the entry, and {@link #targetType()} is
 * the kind of record it was done to, so the two always travel together.
 *
 * <p>The audit table only checks the <em>format</em> of these names, so adding
 * an action here needs no migration. Names are written to the log, so renaming
 * one splits that action's history in two: add a new constant instead.
 */
public enum AdminAction {

    USER_ENABLED("USER"),
    USER_DISABLED("USER"),
    USER_LOCKED("USER"),
    USER_UNLOCKED("USER"),
    USER_ROLE_CHANGED("USER"),
    IDENTITY_ACCEPTED("USER"),
    IDENTITY_REJECTED("USER"),

    LISTING_HIDDEN("PROPERTY"),
    LISTING_RESTORED("PROPERTY"),
    LISTING_KEPT_HIDDEN("PROPERTY"),
    LISTING_RETURNED_TO_DRAFT("PROPERTY"),
    LISTING_REPORTS_DISMISSED("PROPERTY"),
    LISTING_DELETED("PROPERTY"),
    PHOTOS_APPROVED("PROPERTY"),
    PHOTOS_REJECTED("PROPERTY"),
    DOCUMENTS_ACCEPTED("PROPERTY");

    private final String targetType;

    AdminAction(String targetType) {
        this.targetType = targetType;
    }

    /**
     * The kind of record this action is done to.
     *
     * @return the target type stored on the audit entry, for example {@code USER}
     */
    public String targetType() {
        return targetType;
    }
}
