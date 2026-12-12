package com.roost.service;

import com.roost.dto.AdminUserPageDto;
import com.roost.exception.ApiException;
import com.roost.model.Role;
import com.roost.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Locale;

/**
 * Lists and searches accounts for the admin console. Read-only: changing an
 * account is {@link AdminUserService}'s job, and is audited there.
 */
@Service
@Transactional(readOnly = true)
public class AdminUserSearchService {

    static final int DEFAULT_PAGE_SIZE = 25;
    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_SEARCH_LENGTH = 100;

    /** Newest accounts first. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "id");

    private final UserRepository userRepository;

    public AdminUserSearchService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /**
     * Lists one page of accounts, newest first.
     *
     * @param text a piece of the name or email, or null for everyone; case and padding are ignored,
     *             and what is typed is matched literally (a {@code %} is just a percent sign)
     * @param role only accounts with this role, or null or blank for every role; case is ignored
     * @param page the page number from 0, or null for the first; a negative number counts as 0
     * @param size the page size, or null for {@value #DEFAULT_PAGE_SIZE}; held between 1 and {@value #MAX_PAGE_SIZE}
     * @return the page
     * @throws ApiException 400 if the role is unknown or the text is longer than {@value #MAX_SEARCH_LENGTH}
     */
    public AdminUserPageDto search(String text, String role, Integer page, Integer size) {
        String pattern = likePattern(text);
        Role wanted = parseRole(role);
        Pageable pageable = PageRequest.of(
                page != null ? Math.max(page, 0) : 0,
                Math.min(Math.max(size != null ? size : DEFAULT_PAGE_SIZE, 1), MAX_PAGE_SIZE),
                NEWEST_FIRST);
        return AdminUserPageDto.from(userRepository.search(pattern, wanted, pageable));
    }

    /**
     * The text as a lower-cased "contains" pattern for the repository, whose
     * escape character is {@code !}. Escaping {@code !} first keeps the escapes
     * it adds for {@code %} and {@code _} from being escaped again.
     */
    private static String likePattern(String text) {
        String trimmed = text == null ? "" : text.strip();
        if (trimmed.isEmpty()) {
            return "%";
        }
        if (trimmed.length() > MAX_SEARCH_LENGTH) {
            throw ApiException.badRequest("Search text must be at most " + MAX_SEARCH_LENGTH + " characters.");
        }
        String escaped = trimmed.toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    /** Also used by {@link AdminUserService}, so both read a role the same way and give the same error. */
    static Role parseRole(String role) {
        if (role == null || role.isBlank()) {
            return null;
        }
        try {
            return Role.valueOf(role.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Unknown role. Use one of: "
                    + String.join(", ", Arrays.stream(Role.values()).map(Enum::name).toList()) + ".");
        }
    }
}
