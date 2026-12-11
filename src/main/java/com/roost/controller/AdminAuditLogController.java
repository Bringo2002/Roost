package com.roost.controller;

import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminAuditLogService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Read access to the admin audit log for the admin console. Like the other
 * admin endpoints it checks {@code Role.ADMIN} itself, on top of what
 * SecurityConfig enforces for {@code /api/admin/**}.
 */
@RestController
@RequestMapping("/api/admin/audit-log")
public class AdminAuditLogController {

    private final AdminAuditLogService auditLogService;

    public AdminAuditLogController(AdminAuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    /**
     * One page of the audit log, newest first. At most one of {@code actorId},
     * {@code targetType} with {@code targetId}, or {@code action} may be given.
     */
    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal User user,
                                  @RequestParam(required = false) Long actorId,
                                  @RequestParam(required = false) String targetType,
                                  @RequestParam(required = false) Long targetId,
                                  @RequestParam(required = false) String action,
                                  @RequestParam(required = false) Integer page,
                                  @RequestParam(required = false) Integer size) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(auditLogService.list(actorId, targetType, targetId, action, page, size));
    }
}
