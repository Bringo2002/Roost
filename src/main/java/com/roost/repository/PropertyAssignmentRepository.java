package com.roost.repository;

import com.roost.model.AssignmentStatus;
import com.roost.model.AssignmentType;
import com.roost.model.PropertyAssignment;
import com.roost.model.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** Who is assigned to which listing. */
@Repository
public interface PropertyAssignmentRepository extends JpaRepository<PropertyAssignment, Long> {

    /**
     * @param propertyId the listing
     * @param status     the status wanted
     * @param pageable   page and order
     * @return one page of its assignments, people loaded
     */
    @EntityGraph(attributePaths = "user")
    Slice<PropertyAssignment> findByProperty_IdAndStatus(Long propertyId, AssignmentStatus status, Pageable pageable);

    /**
     * @param propertyId the listing
     * @param user       the person
     * @param type       the purpose
     * @param status     the status wanted
     * @return that assignment
     */
    Optional<PropertyAssignment> findByProperty_IdAndUserAndTypeAndStatus(
            Long propertyId, User user, AssignmentType type, AssignmentStatus status);

    /**
     * @param organisationId the organisation
     * @param user           the person
     * @param status         the status wanted
     * @return all of that person's assignments for that organisation
     */
    List<PropertyAssignment> findByOrganisation_IdAndUserAndStatus(
            Long organisationId, User user, AssignmentStatus status);
}
