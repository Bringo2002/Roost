package com.roost.controller;

import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminUserSearchService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The admin console's user list and search. Like the other admin endpoints it
 * checks {@code Role.ADMIN} itself, on top of what SecurityConfig enforces for
 * {@code /api/admin/**}. Changing an account is done elsewhere, and audited.
 */
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserListController {

    private final AdminUserSearchService searchService;

    public AdminUserListController(AdminUserSearchService searchService) {
        this.searchService = searchService;
    }

    /**
     * One page of accounts, newest first, optionally narrowed by a piece of the
     * name or email ({@code q}) and by {@code role}.
     */
    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal User user,
                                  @RequestParam(required = false) String q,
                                  @RequestParam(required = false) String role,
                                  @RequestParam(required = false) Integer page,
                                  @RequestParam(required = false) Integer size) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(searchService.search(q, role, page, size));
    }
}
