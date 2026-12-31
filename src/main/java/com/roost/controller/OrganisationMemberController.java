package com.roost.controller;

import com.roost.dto.InvitationPageDto;
import com.roost.dto.InviteMemberRequestDto;
import com.roost.dto.MemberDto;
import com.roost.dto.MemberPageDto;
import com.roost.model.User;
import com.roost.service.OrganisationMemberService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Members and invitations. Exists only when organisations are switched on. */
@RestController
@RequestMapping("/api")
@ConditionalOnProperty(name = "roost.organisations.enabled", havingValue = "true")
public class OrganisationMemberController {

    private final OrganisationMemberService members;

    public OrganisationMemberController(OrganisationMemberService members) {
        this.members = members;
    }

    /** Invites a phone number. Answers 201. */
    @PostMapping("/organisations/{id}/invitations")
    public ResponseEntity<MemberDto> invite(@AuthenticationPrincipal User user, @PathVariable Long id,
                                            @Valid @RequestBody InviteMemberRequestDto request) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.status(HttpStatus.CREATED).body(members.invite(user, id, request));
    }

    /** An organisation's members and open invitations. */
    @GetMapping("/organisations/{id}/members")
    public ResponseEntity<MemberPageDto> list(@AuthenticationPrincipal User user, @PathVariable Long id,
                                              @RequestParam(required = false) Integer page,
                                              @RequestParam(required = false) Integer size) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(members.members(user, id, paged(page, size)));
    }

    /** Removes a member or withdraws an invitation. Answers 204. */
    @DeleteMapping("/organisations/{id}/members/{membershipId}")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal User user, @PathVariable Long id,
                                       @PathVariable Long membershipId) {
        if (user == null) return ResponseEntity.status(401).build();
        members.remove(user, id, membershipId);
        return ResponseEntity.noContent().build();
    }

    /** Open invitations to the caller's verified number. */
    @GetMapping("/invitations/mine")
    public ResponseEntity<InvitationPageDto> mine(@AuthenticationPrincipal User user,
                                                  @RequestParam(required = false) Integer page,
                                                  @RequestParam(required = false) Integer size) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(members.myInvitations(user, paged(page, size)));
    }

    /** Accepts an invitation. */
    @PostMapping("/invitations/{id}/accept")
    public ResponseEntity<MemberDto> accept(@AuthenticationPrincipal User user, @PathVariable Long id) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(members.accept(user, id));
    }

    private static Pageable paged(Integer page, Integer size) {
        int number = page == null ? 0 : Math.max(page, 0);
        int length = Math.min(Math.max(size == null ? 20 : size, 1), 50);
        return PageRequest.of(number, length, Sort.by(Sort.Direction.DESC, "id"));
    }
}
