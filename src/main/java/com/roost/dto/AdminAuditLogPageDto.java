package com.roost.dto;

import com.roost.model.AdminAuditLog;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * One page of the admin audit log, newest first.
 *
 * @param entries the entries on this page
 * @param page the page number, from 0
 * @param size the page size that was applied, which may differ from the one asked for
 * @param totalElements how many entries match in all
 * @param totalPages how many pages that makes at this size
 */
public record AdminAuditLogPageDto(List<AdminAuditLogEntryDto> entries, int page, int size,
                                   long totalElements, int totalPages) {

    /**
     * @param result a page of stored entries
     * @return the same page as the console shows it
     */
    public static AdminAuditLogPageDto from(Page<AdminAuditLog> result) {
        return new AdminAuditLogPageDto(
                result.getContent().stream().map(AdminAuditLogEntryDto::from).toList(),
                result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }
}
