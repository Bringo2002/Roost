package com.roost.service;

import com.roost.model.AdminAuditLog;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.AdminAuditLogRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Plain unit tests: no Spring context, no database. */
class AdminAuditServiceTest {

    private AdminAuditLogRepository repository;
    private AdminAuditService service;
    private User admin;

    @BeforeEach
    void setUp() {
        repository = mock(AdminAuditLogRepository.class);
        when(repository.save(any(AdminAuditLog.class))).thenAnswer(call -> call.getArgument(0));
        service = new AdminAuditService(repository);

        admin = new User();
        admin.setId(99L);
        admin.setEmail("admin@example.com");
        admin.setRole(Role.ADMIN);
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private AdminAuditLog saved() {
        ArgumentCaptor<AdminAuditLog> captor = ArgumentCaptor.forClass(AdminAuditLog.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    private static void currentRequest(String remoteAddr, String userAgent) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddr);
        if (userAgent != null) {
            request.addHeader("User-Agent", userAgent);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    @DisplayName("an entry carries the admin, the action, its target type, the target and the reason")
    void recordsWhoDidWhatToWhat() {
        AdminAuditLog result = service.record(admin, AdminAction.USER_DISABLED, 42L, "spam", null, null);

        AdminAuditLog entry = saved();
        assertSame(entry, result);
        assertEquals(99L, entry.getActorId());
        assertEquals("admin@example.com", entry.getActorEmail());
        assertEquals("USER_DISABLED", entry.getAction());
        assertEquals("USER", entry.getTargetType());
        assertEquals(42L, entry.getTargetId());
        assertEquals("spam", entry.getReason());
    }

    @Test
    @DisplayName("before and after states are stored as JSON, and absent states stay null")
    void storesStatesAsJson() {
        service.record(admin, AdminAction.USER_DISABLED, 42L, null,
                Map.of("enabled", true), Map.of("enabled", false));

        AdminAuditLog entry = saved();
        assertEquals("{\"enabled\":true}", entry.getBeforeState());
        assertEquals("{\"enabled\":false}", entry.getAfterState());
    }

    @Test
    @DisplayName("an entry with no states has none")
    void absentStatesStayNull() {
        service.record(admin, AdminAction.LISTING_REPORTS_DISMISSED, 7L, null, null, null);

        AdminAuditLog entry = saved();
        assertNull(entry.getBeforeState());
        assertNull(entry.getAfterState());
    }

    @Test
    @DisplayName("a blank reason is stored as no reason")
    void blankReasonBecomesNull() {
        service.record(admin, AdminAction.USER_LOCKED, 42L, "   ", null, null);

        assertNull(saved().getReason());
    }

    @Test
    @DisplayName("the address and user agent come from the current request")
    void takesTheRequestDetails() {
        currentRequest("203.0.113.9", "Mozilla/5.0");

        service.record(admin, AdminAction.USER_DISABLED, 42L, null, null, null);

        AdminAuditLog entry = saved();
        assertEquals("203.0.113.9", entry.getIpAddress());
        assertEquals("Mozilla/5.0", entry.getUserAgent());
    }

    @Test
    @DisplayName("outside a request there is simply no address or user agent")
    void worksWithoutARequest() {
        service.record(admin, AdminAction.USER_DISABLED, 42L, null, null, null);

        AdminAuditLog entry = saved();
        assertNull(entry.getIpAddress());
        assertNull(entry.getUserAgent());
    }

    @Test
    @DisplayName("an address too long to store is dropped instead of failing the admin action")
    void dropsAnOverlongAddress() {
        currentRequest("1".repeat(AdminAuditLog.IP_ADDRESS_MAX_LENGTH + 1), "Mozilla/5.0");

        service.record(admin, AdminAction.USER_DISABLED, 42L, null, null, null);

        AdminAuditLog entry = saved();
        assertNull(entry.getIpAddress());
        assertEquals("Mozilla/5.0", entry.getUserAgent());
    }

    @Test
    @DisplayName("only an admin can be recorded as the actor")
    void refusesANonAdminActor() {
        User tenant = new User();
        tenant.setId(10L);
        tenant.setEmail("tenant@example.com");
        tenant.setRole(Role.TENANT);

        assertThrows(IllegalArgumentException.class,
                () -> service.record(tenant, AdminAction.USER_DISABLED, 42L, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.record(null, AdminAction.USER_DISABLED, 42L, null, null, null));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("an action is required")
    void requiresAnAction() {
        assertThrows(NullPointerException.class,
                () -> service.record(admin, null, 42L, null, null, null));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("a state that cannot be turned into JSON fails the action and writes nothing")
    void failsClosedWhenAStateCannotBeSerialised() {
        // An object with no properties: Jackson refuses to serialise it.
        Map<String, Object> unserialisable = Map.of("value", new Object());

        assertThrows(IllegalStateException.class,
                () -> service.record(admin, AdminAction.USER_DISABLED, 42L, null, unserialisable, null));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("a failed write is not swallowed, so the admin action rolls back with it")
    void failsClosedWhenTheWriteFails() {
        when(repository.save(any(AdminAuditLog.class))).thenThrow(new IllegalStateException("database down"));

        assertThrows(IllegalStateException.class,
                () -> service.record(admin, AdminAction.USER_DISABLED, 42L, null, null, null));
    }

    @Test
    @DisplayName("a reason longer than the log holds is refused rather than cut")
    void refusesAnOverlongReason() {
        String reason = "x".repeat(AdminAuditLog.REASON_MAX_LENGTH + 1);

        assertThrows(IllegalArgumentException.class,
                () -> service.record(admin, AdminAction.USER_DISABLED, 42L, reason, null, null));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("recording requires a transaction already in progress, so it commits or rolls back with the change")
    void mustRunInsideTheChangesTransaction() throws NoSuchMethodException {
        Method record = AdminAuditService.class.getMethod("record",
                User.class, AdminAction.class, Long.class, String.class, Map.class, Map.class);

        Transactional transactional = record.getAnnotation(Transactional.class);

        assertNotNull(transactional);
        assertEquals(Propagation.MANDATORY, transactional.propagation());
    }

    @Test
    @DisplayName("every action in the vocabulary is one the audit log accepts")
    void everyActionIsAValidLogEntry() {
        for (AdminAction action : AdminAction.values()) {
            assertDoesNotThrow(
                    () -> AdminAuditLog.builder(1L, "admin@example.com", action.name(), action.targetType()).build(),
                    action.name());
        }
    }
}
