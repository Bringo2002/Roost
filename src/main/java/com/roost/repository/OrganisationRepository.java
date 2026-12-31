package com.roost.repository;

import com.roost.model.Organisation;
import com.roost.model.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Stored organisations. */
@Repository
public interface OrganisationRepository extends JpaRepository<Organisation, Long> {

    /**
     * @param createdBy the person who registered them
     * @return how many organisations that person has registered
     */
    long countByCreatedBy(User createdBy);

    /**
     * Locks the row until the transaction ends, so that changes to one
     * organisation's members happen one at a time.
     *
     * @param id the organisation
     * @return the organisation
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Organisation o where o.id = :id")
    Optional<Organisation> findForUpdate(@Param("id") Long id);
}
