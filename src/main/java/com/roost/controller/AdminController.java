package com.roost.controller;

import com.roost.dto.PropertyReportResponseDto;
import com.roost.dto.PropertyResponseDto;
import com.roost.model.NotificationType;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminListingService;
import com.roost.service.AdminUserService;
import com.roost.service.FirebasePushService;
import com.roost.service.PropertyService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Admin-only endpoints for reviewing listings that need a human look:
 * photo verification, and listings flagged by enough community reports
 * to be automatically hidden pending review. Every method checks
 * Role.ADMIN explicitly in addition to whatever SecurityConfig enforces
 * at the routing layer -- defense in depth for a role that controls
 * what gets shown as "Verified" and what stays visible at all.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final PropertyService propertyService;
    private final AdminUserService adminUserService;
    private final AdminListingService adminListingService;
    private final FirebasePushService firebasePushService;

    public AdminController(PropertyService propertyService, AdminUserService adminUserService,
                           AdminListingService adminListingService,
                           FirebasePushService firebasePushService) {
        this.propertyService = propertyService;
        this.adminUserService = adminUserService;
        this.adminListingService = adminListingService;
        this.firebasePushService = firebasePushService;
    }

    @GetMapping("/pending-verifications")
    public ResponseEntity<?> getPendingVerifications(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(PropertyResponseDto.forAdmin(propertyService.getPendingPhotoReview()));
    }

    @GetMapping("/pending-documents")
    public ResponseEntity<?> getPendingDocuments(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(PropertyResponseDto.forAdmin(propertyService.getPendingDocumentReview()));
    }

    @PostMapping("/properties/{id}/accept-documents")
    public ResponseEntity<?> acceptDocuments(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        Property updated = adminListingService.acceptDocuments(user, id);
        return ResponseEntity.ok(PropertyResponseDto.forAdmin(updated));
    }

    @PostMapping("/properties/{id}/approve-photos")
    public ResponseEntity<?> approvePhotos(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        Property updated = adminListingService.approvePhotos(user, id);
        return ResponseEntity.ok(PropertyResponseDto.forAdmin(updated));
    }

    @PostMapping("/properties/{id}/reject-photos")
    public ResponseEntity<?> rejectPhotos(@PathVariable Long id,
                                           @RequestBody Map<String, String> body,
                                           @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        String reason = body != null ? body.get("reason") : null;
        Property updated = adminListingService.rejectPhotos(user, id, reason);
        return ResponseEntity.ok(PropertyResponseDto.forAdmin(updated));
    }

    @GetMapping("/flagged-listings")
    public ResponseEntity<?> getFlaggedListings(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(PropertyResponseDto.from(propertyService.getFlaggedForReview()));
    }

    @GetMapping("/properties/{id}/reports")
    public ResponseEntity<?> getReportsForProperty(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(PropertyReportResponseDto.from(propertyService.getReportsForProperty(id)));
    }

    /** Admin manually hides a listing over reports that haven't hit the
     *  auto-hide threshold -- see PropertyService.hideListing. */
    @PostMapping("/properties/{id}/hide")
    public ResponseEntity<?> hideListing(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(PropertyResponseDto.from(adminListingService.hideListing(user, id)));
    }

    /** Admin reviewed the reports and decided no action is needed --
     *  clears the listing from the flagged queue without changing its
     *  status. See PropertyService.dismissReports. */
    @PostMapping("/properties/{id}/dismiss-reports")
    public ResponseEntity<?> dismissReports(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        return ResponseEntity.ok(PropertyResponseDto.from(adminListingService.dismissReports(user, id)));
    }

    /** Admin decision on a flagged listing: restore=true republishes it
     *  (reports were unfounded), restore=false leaves it hidden pending
     *  further action -- a genuinely bad listing still gets removed
     *  through the ordinary delete endpoint, not this one. */
    @PostMapping("/properties/{id}/resolve-report")
    public ResponseEntity<?> resolveReportedListing(@PathVariable Long id,
                                                      @RequestBody Map<String, Boolean> body,
                                                      @AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (user.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        boolean restore = Boolean.TRUE.equals(body.get("restore"));
        Property updated = adminListingService.resolveReportedListing(user, id, restore);
        return ResponseEntity.ok(PropertyResponseDto.from(updated));
    }

    /** Disable or re-enable a user account.
     *  {@code PATCH /api/admin/users/{id}/enabled} with body {@code {"enabled": false}}.
     *  A disabled account's JWT is rejected at the Spring Security filter layer
     *  on every subsequent request — no token invalidation needed. */
    @PatchMapping("/users/{id}/enabled")
    public ResponseEntity<?> setUserEnabled(@PathVariable Long id,
                                            @RequestBody Map<String, Boolean> body,
                                            @AuthenticationPrincipal User admin) {
        if (admin == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (admin.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        Boolean enabled = body.get("enabled");
        if (enabled == null) return ResponseEntity.badRequest().body(Map.of("error", "'enabled' field is required"));
        User target = adminUserService.setEnabled(admin, id, enabled);
        if (!enabled) {
            firebasePushService.sendToUser(
                    target,
                    "About your account",
                    "We've had to temporarily deactivate your Roost account. If this doesn't seem right, just get in touch with our support team and we'll sort it out.",
                    Map.of("type", NotificationType.ACCOUNT_DISABLED.key())
            );
        }
        return ResponseEntity.ok(Map.of("id", id, "enabled", enabled));
    }

    /** Change a user's role.
     *  {@code PATCH /api/admin/users/{id}/role} with body {@code {"role": "LANDLORD", "reason": "..."}}.
     *  The new role applies from the user's next request. The reason is optional, except when granting or
     *  removing ADMIN. You cannot change your own role, nor demote the only active admin. */
    @PatchMapping("/users/{id}/role")
    public ResponseEntity<?> setUserRole(@PathVariable Long id,
                                         @RequestBody Map<String, String> body,
                                         @AuthenticationPrincipal User admin) {
        if (admin == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (admin.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        User updated = adminUserService.setRole(admin, id, body.get("role"), body.get("reason"));
        return ResponseEntity.ok(Map.of("id", id, "role", updated.getRole().name()));
    }

    /** Lock or unlock a user account.
     *  {@code PATCH /api/admin/users/{id}/locked} with body {@code {"locked": true}}.
     *  A locked account fails authentication immediately — same Spring Security
     *  path as a disabled account but semantically "temporarily suspended". */
    @PatchMapping("/users/{id}/locked")
    public ResponseEntity<?> setUserLocked(@PathVariable Long id,
                                           @RequestBody Map<String, Boolean> body,
                                           @AuthenticationPrincipal User admin) {
        if (admin == null) return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        if (admin.getRole() != Role.ADMIN) return ResponseEntity.status(403).body(Map.of("error", "Admin access required"));
        Boolean locked = body.get("locked");
        if (locked == null) return ResponseEntity.badRequest().body(Map.of("error", "'locked' field is required"));
        User target = adminUserService.setLocked(admin, id, locked);
        if (locked) {
            firebasePushService.sendToUser(
                    target,
                    "About your account",
                    "We've temporarily paused your Roost account while we look into some recent activity. If you have any questions, our support team is happy to help.",
                    Map.of("type", NotificationType.ACCOUNT_LOCKED.key())
            );
        }
        return ResponseEntity.ok(Map.of("id", id, "locked", locked));
    }
}
