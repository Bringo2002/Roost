package com.roost.dto;

import com.roost.model.User;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * One page of the admin console's user list.
 *
 * @param users the accounts on this page
 * @param page the page number, from 0
 * @param size the page size that was applied, which may differ from the one asked for
 * @param totalElements how many accounts match in all
 * @param totalPages how many pages that makes at this size
 */
public record AdminUserPageDto(List<AdminUserRowDto> users, int page, int size,
                               long totalElements, int totalPages) {

    /**
     * @param result a page of accounts
     * @return the same page as the console lists it
     */
    public static AdminUserPageDto from(Page<User> result) {
        return new AdminUserPageDto(
                result.getContent().stream().map(AdminUserRowDto::from).toList(),
                result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }
}
