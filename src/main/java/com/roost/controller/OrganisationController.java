package com.roost.controller;

import com.roost.dto.CreateOrganisationRequestDto;
import com.roost.dto.OrganisationDto;
import com.roost.dto.OrganisationPageDto;
import com.roost.model.User;
import com.roost.service.OrganisationService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Register, list and view organisations. Exists only when
 * {@code roost.organisations.enabled} is true.
 */
@RestController
@RequestMapping("/api/organisations")
@ConditionalOnProperty(name = "roost.organisations.enabled", havingValue = "true")
public class OrganisationController {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 50;

    private final OrganisationService organisationService;

    public OrganisationController(OrganisationService organisationService) {
        this.organisationService = organisationService;
    }

    /** Registers an organisation with the caller as its admin. Answers 201. */
    @PostMapping
    public ResponseEntity<OrganisationDto> create(@AuthenticationPrincipal User user,
                                                  @Valid @RequestBody CreateOrganisationRequestDto request) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.status(HttpStatus.CREATED).body(organisationService.create(user, request));
    }

    /** The caller's organisations, newest membership first. */
    @GetMapping("/mine")
    public ResponseEntity<OrganisationPageDto> mine(@AuthenticationPrincipal User user,
                                                    @RequestParam(required = false) Integer page,
                                                    @RequestParam(required = false) Integer size) {
        if (user == null) return ResponseEntity.status(401).build();
        int number = page == null ? 0 : Math.max(page, 0);
        int length = Math.min(Math.max(size == null ? DEFAULT_PAGE_SIZE : size, 1), MAX_PAGE_SIZE);
        return ResponseEntity.ok(organisationService.listMine(
                user, PageRequest.of(number, length, Sort.by(Sort.Direction.DESC, "id"))));
    }

    /** One organisation. Answers 404 to anyone who is not an active member. */
    @GetMapping("/{id}")
    public ResponseEntity<OrganisationDto> get(@AuthenticationPrincipal User user, @PathVariable Long id) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(organisationService.get(user, id));
    }
}
