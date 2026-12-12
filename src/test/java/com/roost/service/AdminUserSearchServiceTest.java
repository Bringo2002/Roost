package com.roost.service;

import com.roost.dto.AdminUserPageDto;
import com.roost.dto.AdminUserRowDto;
import com.roost.exception.ApiException;
import com.roost.model.IdentityStatus;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

import java.lang.reflect.RecordComponent;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Plain unit tests for the admin console's user list: no Spring context, no database. */
class AdminUserSearchServiceTest {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "id");

    private UserRepository userRepository;
    private AdminUserSearchService service;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        service = new AdminUserSearchService(userRepository);
        when(userRepository.search(any(), any(), any(Pageable.class)))
                .thenAnswer(call -> new PageImpl<>(List.<User>of(), call.getArgument(2), 0));
    }

    private static User account(long id, Role role) {
        User u = new User();
        u.setId(id);
        u.setName("Wanjiku Mwangi");
        u.setEmail("wanjiku@example.com");
        u.setRole(role);
        u.setEnabled(true);
        u.setAccountNonLocked(true);
        u.setIdentityStatus(IdentityStatus.VERIFIED);
        u.setEmailVerified(true);
        return u;
    }

    private Pageable searchedPageable() {
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository).search(any(), any(), captor.capture());
        return captor.getValue();
    }

    private String searchedPattern() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(userRepository).search(captor.capture(), any(), any(Pageable.class));
        return captor.getValue();
    }

    @Test
    @DisplayName("with no search text it matches everyone, newest first, 25 to a page")
    void listsEveryoneByDefault() {
        service.search(null, null, null, null);

        verify(userRepository).search(eq("%"), isNull(), any(Pageable.class));
        Pageable pageable = searchedPageable();
        assertEquals(0, pageable.getPageNumber());
        assertEquals(25, pageable.getPageSize());
        assertEquals(NEWEST_FIRST, pageable.getSort());
    }

    @Test
    @DisplayName("the search text becomes a lower-cased, trimmed contains-pattern")
    void buildsAContainsPattern() {
        service.search("  Wanjiku ", null, null, null);

        assertEquals("%wanjiku%", searchedPattern());
    }

    @Test
    @DisplayName("blank search text means everyone")
    void blankTextMatchesEveryone() {
        service.search("   ", null, null, null);

        assertEquals("%", searchedPattern());
    }

    @Test
    @DisplayName("a % or _ or ! the admin types is escaped, so it is matched literally")
    void escapesWildcards() {
        service.search("100%_off!", null, null, null);

        assertEquals("%100!%!_off!!%", searchedPattern());
    }

    @Test
    @DisplayName("search text beyond 100 characters is a 400")
    void refusesOverlongText() {
        ApiException error = assertThrows(ApiException.class,
                () -> service.search("x".repeat(101), null, null, null));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        verifyNoInteractions(userRepository);
        service.search("x".repeat(100), null, null, null);
    }

    @Test
    @DisplayName("a role is read ignoring case, and passed to the search")
    void readsTheRole() {
        service.search(null, " landlord ", null, null);

        verify(userRepository).search(eq("%"), eq(Role.LANDLORD), any(Pageable.class));
    }

    @Test
    @DisplayName("an unknown role is a 400 that names the valid ones, and nothing is searched")
    void refusesAnUnknownRole() {
        ApiException error = assertThrows(ApiException.class, () -> service.search(null, "superuser", null, null));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertTrue(error.getMessage().contains("TENANT") && error.getMessage().contains("ADMIN"), error.getMessage());
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("a blank role means every role")
    void blankRoleMeansAnyRole() {
        service.search(null, "  ", null, null);

        verify(userRepository).search(eq("%"), isNull(), any(Pageable.class));
    }

    @Test
    @DisplayName("page and size are held to sensible bounds")
    void boundsThePaging() {
        int[][] cases = {
                // requested page, requested size, expected page, expected size
                {0, 25, 0, 25}, {-3, 1000, 0, 100}, {2, 0, 2, 1}, {5, 10, 5, 10}, {1, -4, 1, 1}};
        for (int[] c : cases) {
            service.search(null, null, c[0], c[1]);
        }
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository, times(cases.length)).search(any(), any(), captor.capture());
        for (int i = 0; i < cases.length; i++) {
            assertEquals(cases[i][2], captor.getAllValues().get(i).getPageNumber(), "page for case " + i);
            assertEquals(cases[i][3], captor.getAllValues().get(i).getPageSize(), "size for case " + i);
        }
    }

    @Test
    @DisplayName("the page reports its rows and totals")
    void reportsThePage() {
        Page<User> page = new PageImpl<>(List.of(account(7L, Role.TENANT)), PageRequest.of(0, 25), 1);
        when(userRepository.search(any(), any(), any(Pageable.class))).thenReturn(page);

        AdminUserPageDto result = service.search(null, null, null, null);

        assertEquals(1, result.users().size());
        assertEquals(1, result.totalElements());
        assertEquals(1, result.totalPages());
        assertEquals(0, result.page());
        assertEquals(25, result.size());
        AdminUserRowDto row = result.users().get(0);
        assertEquals(7L, row.id());
        assertEquals("Wanjiku Mwangi", row.name());
        assertEquals("wanjiku@example.com", row.email());
        assertEquals("TENANT", row.role());
        assertEquals("VERIFIED", row.identityStatus());
        assertTrue(row.emailVerified());
    }

    @Test
    @DisplayName("an account's status reads ACTIVE, DISABLED, LOCKED, or DELETION_SCHEDULED, in that order of seriousness")
    void derivesTheStatus() {
        User active = account(1L, Role.TENANT);
        User disabled = account(2L, Role.TENANT);
        disabled.setEnabled(false);
        User locked = account(3L, Role.TENANT);
        locked.setAccountNonLocked(false);
        User disabledAndLocked = account(4L, Role.TENANT);
        disabledAndLocked.setEnabled(false);
        disabledAndLocked.setAccountNonLocked(false);
        User leaving = account(5L, Role.TENANT);
        leaving.setEnabled(false);
        leaving.setDeletionScheduledAt(LocalDateTime.of(2026, 12, 25, 9, 0));

        assertEquals("ACTIVE", AdminUserRowDto.from(active).status());
        assertEquals("DISABLED", AdminUserRowDto.from(disabled).status());
        assertEquals("LOCKED", AdminUserRowDto.from(locked).status());
        assertEquals("DISABLED", AdminUserRowDto.from(disabledAndLocked).status());
        assertEquals("DELETION_SCHEDULED", AdminUserRowDto.from(leaving).status());
    }

    @Test
    @DisplayName("both flags are still reported, so the console can show a disabled and locked account fully")
    void reportsBothFlags() {
        User both = account(4L, Role.ADMIN);
        both.setEnabled(false);
        both.setAccountNonLocked(false);

        AdminUserRowDto row = AdminUserRowDto.from(both);

        assertFalse(row.enabled());
        assertTrue(row.locked());
        assertNull(row.deletionScheduledAt());
    }

    @Test
    @DisplayName("a row exposes only these fields: never a password, token, or anything else")
    void rowExposesOnlyAnAllowList() {
        List<String> fields = Arrays.stream(AdminUserRowDto.class.getRecordComponents())
                .map(RecordComponent::getName).toList();

        assertEquals(List.of("id", "name", "email", "role", "status", "enabled", "locked",
                "identityStatus", "emailVerified", "deletionScheduledAt"), fields);
    }
}
