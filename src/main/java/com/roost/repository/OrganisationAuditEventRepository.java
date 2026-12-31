package com.roost.repository;

import com.roost.model.OrganisationAuditEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.repository.Repository;

/**
 * Appends and reads organisation audit entries. It extends the bare
 * {@link Repository} so there is no update or delete method to call.
 */
public interface OrganisationAuditEventRepository extends Repository<OrganisationAuditEvent, Long> {

    /**
     * @param event the entry to append
     * @return the stored entry
     */
    OrganisationAuditEvent save(OrganisationAuditEvent event);

    /**
     * @param organisationId the organisation
     * @param pageable       page and order
     * @return one page of its entries
     */
    Slice<OrganisationAuditEvent> findByOrganisationId(Long organisationId, Pageable pageable);
}
