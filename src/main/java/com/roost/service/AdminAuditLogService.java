package com.roost.service;

import com.roost.dto.AdminAuditLogPageDto;
import com.roost.exception.ApiException;
import com.roost.model.AdminAuditLog;
import com.roost.repository.AdminAuditLogRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

/**
 * Reads the admin audit log for the admin console. The log can be narrowed one
 * way at a time, because each way is backed by its own index: by admin, by the
 * record acted on, or by kind of action. Reading is never itself recorded.
 */
@Service
@Transactional(readOnly = true)
public class AdminAuditLogService {

    static final int DEFAULT_PAGE_SIZE = 25;
    static final int MAX_PAGE_SIZE = 100;

    /** Newest first, with the id as a tie-break so the order is stable. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private final AdminAuditLogRepository repository;

    public AdminAuditLogService(AdminAuditLogRepository repository) {
        this.repository = repository;
    }

    /**
     * Lists one page of the log, newest first.
     *
     * @param actorId only this admin's entries, or null
     * @param targetType only entries about this kind of record, or null; needs {@code targetId}
     * @param targetId only entries about this record, or null; needs {@code targetType}
     * @param action only this kind of action, or null; case and padding are ignored
     * @param page the page number from 0, or null for the first; a negative number counts as 0
     * @param size the page size, or null for {@value #DEFAULT_PAGE_SIZE}; held between 1 and {@value #MAX_PAGE_SIZE}
     * @return the page
     * @throws ApiException 400 if more than one kind of filter is given, or the record filter is incomplete
     */
    public AdminAuditLogPageDto list(Long actorId, String targetType, Long targetId, String action,
                                     Integer page, Integer size) {
        String type = blankToNull(targetType);
        String kind = blankToNull(action);
        boolean byActor = actorId != null;
        boolean byRecord = type != null || targetId != null;
        boolean byAction = kind != null;

        if ((byActor ? 1 : 0) + (byRecord ? 1 : 0) + (byAction ? 1 : 0) > 1) {
            throw ApiException.badRequest(
                    "Use one filter at a time: actorId, targetType with targetId, or action.");
        }
        if (byRecord && (type == null || targetId == null)) {
            throw ApiException.badRequest("targetType and targetId go together.");
        }

        Pageable pageable = PageRequest.of(
                page != null ? Math.max(page, 0) : 0,
                Math.min(Math.max(size != null ? size : DEFAULT_PAGE_SIZE, 1), MAX_PAGE_SIZE),
                NEWEST_FIRST);

        Page<AdminAuditLog> result;
        if (byActor) {
            result = repository.findByActorId(actorId, pageable);
        } else if (byRecord) {
            result = repository.findByTargetTypeAndTargetId(type.toUpperCase(Locale.ROOT), targetId, pageable);
        } else if (byAction) {
            result = repository.findByAction(kind.toUpperCase(Locale.ROOT), pageable);
        } else {
            result = repository.findAll(pageable);
        }
        return AdminAuditLogPageDto.from(result);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
