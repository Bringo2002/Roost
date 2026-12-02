package com.roost.repository;

import com.roost.model.AdminAuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import java.util.Optional;

/**
 * Reads and appends admin audit entries. It extends the bare {@link Repository}
 * rather than {@code JpaRepository} on purpose: the log is append-only (the
 * database refuses changes), so there is no delete or update method to call by
 * accident.
 *
 * <p>Every query is paged. The caller supplies the sort; newest first is
 * {@code createdAt} descending with {@code id} descending as the tie-break.
 * The filters below are each backed by an index from V15.
 */
public interface AdminAuditLogRepository extends Repository<AdminAuditLog, Long> {

    /**
     * Appends an entry.
     *
     * @param entry the entry to store
     * @param <S> the entry type
     * @return the stored entry, with its id set
     */
    <S extends AdminAuditLog> S save(S entry);

    /**
     * Finds one entry.
     *
     * @param id the entry id
     * @return the entry, or empty if there is none
     */
    Optional<AdminAuditLog> findById(Long id);

    /**
     * Lists the whole log.
     *
     * @param pageable the page and sort to return
     * @return one page of entries
     */
    Page<AdminAuditLog> findAll(Pageable pageable);

    /**
     * Lists what one admin has done.
     *
     * @param actorId the admin's user id
     * @param pageable the page and sort to return
     * @return one page of that admin's entries
     */
    Page<AdminAuditLog> findByActorId(Long actorId, Pageable pageable);

    /**
     * Lists everything that was done to one record.
     *
     * @param targetType the kind of record, for example {@code USER}
     * @param targetId the record's id
     * @param pageable the page and sort to return
     * @return one page of entries about that record
     */
    Page<AdminAuditLog> findByTargetTypeAndTargetId(String targetType, Long targetId, Pageable pageable);

    /**
     * Lists every time one kind of action was taken.
     *
     * @param action the action, for example {@code USER_DISABLED}
     * @param pageable the page and sort to return
     * @return one page of entries for that action
     */
    Page<AdminAuditLog> findByAction(String action, Pageable pageable);
}
