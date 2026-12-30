package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.Property;
import com.roost.model.User;
import com.roost.repository.PropertyRepository;
import com.roost.repository.ReviewRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PropertyEndorsementTest {

    @Mock private PropertyRepository propertyRepository;
    @Mock private ReviewRepository reviewRepository;
    @Mock private FirebasePhoneAuthService firebasePhoneAuthService;

    @InjectMocks private PropertyService propertyService;

    private final User lister = new User();
    private final Property property = new Property();

    @BeforeEach
    void setUp() {
        lister.setId(1L);
        lister.setPhone("+254700000001");
        lister.setPhoneVerified(true);
        property.setId(10L);
        property.setOwner(lister);
        property.setOwnerVerifyPhone("0712 345 678");
        lenient().when(propertyRepository.findByEndorsementToken("t")).thenReturn(Optional.of(property));
        lenient().when(propertyRepository.save(any(Property.class))).thenAnswer(i -> i.getArgument(0));
    }

    private void assertRefused() {
        assertThrows(ApiException.class, () -> propertyService.endorseListing("t", "Owner", "sms"));
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    void endorsesWhenTheSmsProvesTheRecordedNumber() {
        when(firebasePhoneAuthService.verifyPhoneToken("sms")).thenReturn("+254712345678");

        Property result = propertyService.endorseListing("t", "Owner", "sms");

        assertTrue(result.isLandlordEndorsed());
        assertEquals("+254712345678", result.getOwnerVerifyPhone());
    }

    @Test
    void refusesAnotherNumber() {
        when(firebasePhoneAuthService.verifyPhoneToken("sms")).thenReturn("+254799999999");

        assertRefused();
        assertFalse(property.isLandlordEndorsed());
    }

    @Test
    void refusesAnUnverifiableToken() {
        when(firebasePhoneAuthService.verifyPhoneToken("sms")).thenReturn(null);

        assertRefused();
    }

    @Test
    void refusesTheListersOwnNumber() {
        property.setOwnerVerifyPhone("0700000001");

        assertRefused();
    }

    @Test
    void refusesASecondEndorsement() {
        property.setLandlordEndorsed(true);

        assertRefused();
    }

    @Test
    void readsKenyanSpellingsAsOneNumber() {
        assertEquals("+254712345678", PhoneNumbers.e164("254712345678"));
        assertEquals("+254712345678", PhoneNumbers.e164("712-345-678"));
        assertNull(PhoneNumbers.e164("12345"));
    }
}
