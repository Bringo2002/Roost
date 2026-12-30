package com.roost.service;

import com.roost.model.Role;
import com.roost.model.User;
import com.roost.model.VerificationDocument;
import com.roost.repository.VerificationDocumentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which entries of a listing's document list a lister may attach. */
class PropertyServiceDocumentRefsTest {

    private VerificationDocumentRepository documents;
    private PropertyService service;
    private User lister;

    @BeforeEach
    void setUp() {
        documents = mock(VerificationDocumentRepository.class);
        service = new PropertyService(null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, documents,
                org.mockito.Mockito.mock(FirebasePhoneAuthService.class));
        lister = new User();
        lister.setId(7L);
        lister.setRole(Role.LANDLORD);
    }

    private VerificationDocument document(long id, User owner, VerificationDocument.DocType type) {
        VerificationDocument d = new VerificationDocument();
        ReflectionTestUtils.setField(d, "id", id);
        d.setOwner(owner);
        d.setDocType(type);
        return d;
    }

    @Test
    @DisplayName("the lister's own property document is usable")
    void ownDocumentIsUsable() {
        when(documents.findAllById(anyIterable()))
                .thenReturn(List.of(document(41L, lister, VerificationDocument.DocType.TITLE_DEED)));

        assertTrue(service.unusableDocuments(lister, List.of("private-doc:41"), List.of()).isEmpty());
    }

    @Test
    @DisplayName("another lister's document is refused")
    void someoneElsesDocumentIsRefused() {
        User other = new User();
        other.setId(8L);
        when(documents.findAllById(anyIterable()))
                .thenReturn(List.of(document(41L, other, VerificationDocument.DocType.TITLE_DEED)));

        assertEquals(List.of("private-doc:41"),
                service.unusableDocuments(lister, List.of("private-doc:41"), List.of()));
    }

    @Test
    @DisplayName("a reference to a document that does not exist is refused")
    void missingDocumentIsRefused() {
        when(documents.findAllById(anyIterable())).thenReturn(List.of());

        assertEquals(List.of("private-doc:99"),
                service.unusableDocuments(lister, List.of("private-doc:99"), List.of()));
    }

    @Test
    @DisplayName("a deleted document is refused")
    void deletedDocumentIsRefused() {
        VerificationDocument gone = document(41L, lister, VerificationDocument.DocType.TITLE_DEED);
        gone.setDeletedAt(LocalDateTime.now());
        when(documents.findAllById(anyIterable())).thenReturn(List.of(gone));

        assertEquals(List.of("private-doc:41"),
                service.unusableDocuments(lister, List.of("private-doc:41"), List.of()));
    }

    @Test
    @DisplayName("an identity document is never attached to a listing")
    void identityDocumentIsRefused() {
        when(documents.findAllById(anyIterable()))
                .thenReturn(List.of(document(41L, lister, VerificationDocument.DocType.PASSPORT)));

        assertEquals(List.of("private-doc:41"),
                service.unusableDocuments(lister, List.of("private-doc:41"), List.of()));
    }

    @Test
    @DisplayName("a web address or a file name is refused, and the database is not asked about it")
    void addressesAreRefused() {
        List<String> sent = List.of("https://res.cloudinary.com/x/a.jpg", "Title_Deed_scan.jpg");

        assertEquals(sent, service.unusableDocuments(lister, sent, List.of()));
        verify(documents, never()).findAllById(anyIterable());
    }

    @Test
    @DisplayName("an entry the stored listing already held stays acceptable, so old listings can be saved")
    void alreadyHeldEntriesStay() {
        List<String> old = List.of("https://res.cloudinary.com/x/a.jpg");

        assertTrue(service.unusableDocuments(lister, old, old).isEmpty());
    }

    @Test
    @DisplayName("blank entries and a missing list are ignored")
    void blanksAreIgnored() {
        assertTrue(service.unusableDocuments(lister, null, List.of()).isEmpty());
        assertTrue(service.unusableDocuments(lister, java.util.Arrays.asList("", "  ", null), List.of()).isEmpty());
    }

    @Test
    @DisplayName("only the entries that fail are returned, in the order sent")
    void mixedList() {
        when(documents.findAllById(anyIterable()))
                .thenReturn(List.of(document(41L, lister, VerificationDocument.DocType.TITLE_DEED)));

        assertEquals(List.of("https://evil.example/x.jpg", "private-doc:42"),
                service.unusableDocuments(lister,
                        List.of("private-doc:41", "https://evil.example/x.jpg", "private-doc:42"), List.of()));
    }
}
