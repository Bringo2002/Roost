package com.roost.controller;

import com.roost.dto.AssignStaffRequestDto;
import com.roost.dto.AssignmentDto;
import com.roost.dto.AssignmentPageDto;
import com.roost.dto.SetContactRequestDto;
import com.roost.model.User;
import com.roost.service.ListingAssignmentService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Listing assignments and contact. Exists only when organisations are switched on. */
@RestController
@RequestMapping("/api")
@ConditionalOnProperty(name = "roost.organisations.enabled", havingValue = "true")
public class ListingAssignmentController {

    private final ListingAssignmentService assignments;

    public ListingAssignmentController(ListingAssignmentService assignments) {
        this.assignments = assignments;
    }

    /** Assigns a member to one or more of the organisation's listings. */
    @PostMapping("/organisations/{id}/assignments")
    public ResponseEntity<List<AssignmentDto>> assign(@AuthenticationPrincipal User user, @PathVariable Long id,
                                                      @Valid @RequestBody AssignStaffRequestDto request) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(assignments.assign(user, id, request));
    }

    /** A listing's active assignments. */
    @GetMapping("/properties/{id}/assignments")
    public ResponseEntity<AssignmentPageDto> list(@AuthenticationPrincipal User user, @PathVariable Long id,
                                                  @RequestParam(required = false) Integer page,
                                                  @RequestParam(required = false) Integer size) {
        if (user == null) return ResponseEntity.status(401).build();
        int number = page == null ? 0 : Math.max(page, 0);
        int length = Math.min(Math.max(size == null ? 20 : size, 1), 50);
        return ResponseEntity.ok(assignments.list(
                user, id, PageRequest.of(number, length, Sort.by(Sort.Direction.DESC, "id"))));
    }

    /** Ends an assignment. Answers 204. */
    @DeleteMapping("/properties/{id}/assignments/{assignmentId}")
    public ResponseEntity<Void> revoke(@AuthenticationPrincipal User user, @PathVariable Long id,
                                       @PathVariable Long assignmentId) {
        if (user == null) return ResponseEntity.status(401).build();
        assignments.revoke(user, id, assignmentId);
        return ResponseEntity.noContent().build();
    }

    /** Names the listing's contact. Answers 204. */
    @PutMapping("/properties/{id}/contact")
    public ResponseEntity<Void> setContact(@AuthenticationPrincipal User user, @PathVariable Long id,
                                           @Valid @RequestBody SetContactRequestDto request) {
        if (user == null) return ResponseEntity.status(401).build();
        assignments.setContact(user, id, request.userId());
        return ResponseEntity.noContent().build();
    }
}
