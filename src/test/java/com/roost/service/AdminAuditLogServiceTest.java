package com.roost.service;

import com.roost.dto.AdminAuditLogPageDto;
import com.roost.exception.ApiException;
import com.roost.model.AdminAuditLog;
import com.roost.repository.AdminAuditLogRepository;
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

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Plain unit tests for reading the admin audit log: no Spring context, no database. */
class AdminAuditLogServiceTest {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private AdminAuditLogRepository repository;
    private AdminAuditLogService service;

    @BeforeEach
    void setUp() {
        repository = mock(AdminAuditLogRepository.class);
        service = new AdminAuditLogService(repository);
    }

    private static AdminAuditLog entry() {
        return AdminAuditLog.builder(99L, "admin@example.com", "USER_DISABLED", "USER")
                .targetId(42L)
                .reason("spam")
                .beforeState("{\"enabled\":true}")
                .afterState("{\"enabled\":false}")
                .ipAddress("203.0.113.9")
                .userAgent("Mozilla/5.0")
                .build();
    }

    private static Page<AdminAuditLog> pageOf(AdminAuditLog... entries) {
        return new PageImpl<>(List.of(entries), PageRequest.of(0, 25), entries.length);
    }

    private Pageable capturedPageable() {
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findAll(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("with no filter it returns the whole log, newest first, with the page details")
    void listsTheWholeLogNewestFirst() {
        when(repository.findAll(any(Pageable.class))).thenReturn(pageOf(entry()));

        AdminAuditLogPageDto result = service.list(null, null, null, null, null, null);

        Pageable pageable = capturedPageable();
        assertEquals(0, pageable.getPageNumber());
        assertEquals(25, pageable.getPageSize());
        assertEquals(NEWEST_FIRST, pageable.getSort());
        assertEquals(1, result.entries().size());
        assertEquals(1, result.totalElements());
        assertEquals(1, result.totalPages());
        assertEquals(0, result.page());
        assertEquals(25, result.size());
    }

    @Test
    @DisplayName("an entry carries who, what, to what, why, from where, and its states as objects")
    void mapsAnEntry() {
        when(repository.findAll(any(Pageable.class))).thenReturn(pageOf(entry()));

        var dto = service.list(null, null, null, null, null, null).entries().get(0);

        assertEquals(99L, dto.actorId());
        assertEquals("admin@example.com", dto.actorEmail());
        assertEquals("USER_DISABLED", dto.action());
        assertEquals("USER", dto.targetType());
        assertEquals(42L, dto.targetId());
        assertEquals("spam", dto.reason());
        assertEquals(Map.of("enabled", true), dto.before());
        assertEquals(Map.of("enabled", false), dto.after());
        assertEquals("203.0.113.9", dto.ipAddress());
        assertEquals("Mozilla/5.0", dto.userAgent());
    }

    @Test
    @DisplayName("absent states stay null, and a state that is not a JSON object is passed through as unparsed")
    void handlesAbsentAndUnreadableStates() {
        AdminAuditLog bare = AdminAuditLog.builder(99L, "admin@example.com", "LISTING_HIDDEN", "PROPERTY").build();
        AdminAuditLog garbled = AdminAuditLog.builder(99L, "admin@example.com", "LISTING_HIDDEN", "PROPERTY")
                .beforeState("not json").afterState("[1,2]").build();
        when(repository.findAll(any(Pageable.class))).thenReturn(pageOf(bare, garbled));

        var entries = service.list(null, null, null, null, null, null).entries();

        assertNull(entries.get(0).before());
        assertNull(entries.get(0).after());
        assertEquals(Map.of("unparsed", "not json"), entries.get(1).before());
        assertEquals(Map.of("unparsed", "[1,2]"), entries.get(1).after());
    }

    @Test
    @DisplayName("an admin filter lists only that admin's entries")
    void filtersByAdmin() {
        when(repository.findByActorId(eq(99L), any(Pageable.class))).thenReturn(pageOf(entry()));

        service.list(99L, null, null, null, null, null);

        verify(repository).findByActorId(eq(99L), any(Pageable.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("a record filter lists everything done to one record, with the type in upper case")
    void filtersByRecord() {
        when(repository.findByTargetTypeAndTargetId(eq("USER"), eq(42L), any(Pageable.class))).thenReturn(pageOf(entry()));

        service.list(null, " user ", 42L, null, null, null);

        verify(repository).findByTargetTypeAndTargetId(eq("USER"), eq(42L), any(Pageable.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("an action filter ignores case and padding")
    void filtersByAction() {
        when(repository.findByAction(eq("USER_DISABLED"), any(Pageable.class))).thenReturn(pageOf(entry()));

        service.list(null, null, null, " user_disabled ", null, null);

        verify(repository).findByAction(eq("USER_DISABLED"), any(Pageable.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("blank filters count as no filter")
    void blankFiltersAreIgnored() {
        when(repository.findAll(any(Pageable.class))).thenReturn(pageOf());

        service.list(null, "  ", null, "", null, null);

        verify(repository).findAll(any(Pageable.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("combining filters is a 400, because the log can be narrowed one way at a time")
    void refusesCombinedFilters() {
        assertBadRequest(() -> service.list(99L, null, null, "USER_DISABLED", null, null));
        assertBadRequest(() -> service.list(99L, "USER", 42L, null, null, null));
        assertBadRequest(() -> service.list(null, "USER", 42L, "USER_DISABLED", null, null));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("a record filter needs both the type and the id")
    void refusesAnIncompleteRecordFilter() {
        assertBadRequest(() -> service.list(null, "USER", null, null, null, null));
        assertBadRequest(() -> service.list(null, null, 42L, null, null, null));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("page and size are held to sensible bounds")
    void boundsThePaging() {
        when(repository.findAll(any(Pageable.class))).thenReturn(pageOf());
        int[][] cases = {
                // requested page, requested size, expected page, expected size
                {0, 25, 0, 25}, {-3, 1000, 0, 100}, {2, 0, 2, 1}, {5, 10, 5, 10}, {1, -4, 1, 1}};
        for (int[] c : cases) {
            service.list(null, null, null, null, c[0], c[1]);
        }
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(repository, org.mockito.Mockito.times(cases.length)).findAll(captor.capture());
        for (int i = 0; i < cases.length; i++) {
            assertEquals(cases[i][2], captor.getAllValues().get(i).getPageNumber(), "page for case " + i);
            assertEquals(cases[i][3], captor.getAllValues().get(i).getPageSize(), "size for case " + i);
        }
    }

    private static void assertBadRequest(Runnable action) {
        ApiException error = assertThrows(ApiException.class, action::run);
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }
}
