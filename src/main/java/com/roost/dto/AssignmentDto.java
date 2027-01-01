package com.roost.dto;

import com.roost.model.AssignmentStatus;
import com.roost.model.AssignmentType;
import com.roost.model.PropertyAssignment;

import java.time.LocalDateTime;

/** One person's assignment to one listing, as the organisation sees it. */
public record AssignmentDto(Long id, Long propertyId, Long userId, String name, AssignmentType type,
                            AssignmentStatus status, LocalDateTime grantedAt) {

    /**
     * @param a the assignment, user loaded
     * @return the row the organisation sees
     */
    public static AssignmentDto from(PropertyAssignment a) {
        return new AssignmentDto(a.getId(), a.getProperty().getId(),
                a.getUser() == null ? null : a.getUser().getId(),
                a.getUser() == null ? null : a.getUser().getName(),
                a.getType(), a.getStatus(), a.getGrantedAt());
    }
}
