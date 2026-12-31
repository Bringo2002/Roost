package com.roost.repository;

import com.roost.model.Organisation;
import com.roost.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Stored organisations. */
@Repository
public interface OrganisationRepository extends JpaRepository<Organisation, Long> {

    /**
     * @param createdBy the person who registered them
     * @return how many organisations that person has registered
     */
    long countByCreatedBy(User createdBy);
}
