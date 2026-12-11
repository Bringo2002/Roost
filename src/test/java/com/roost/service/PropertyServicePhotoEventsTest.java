package com.roost.service;

import com.roost.event.PropertyPhotosAddedEvent;
import com.roost.model.Property;
import com.roost.model.User;
import com.roost.repository.PropertyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Saving a listing announces the photos it did not have before, so that
 * {@link PropertyPhotoThumbnailListener} can make their thumbnails.
 */
@ExtendWith(MockitoExtension.class)
class PropertyServicePhotoEventsTest {

    @Mock private PropertyRepository propertyRepository;
    @Mock private com.roost.repository.UserRepository userRepository;
    @Mock private com.roost.repository.ReviewRepository reviewRepository;
    @Mock private com.roost.repository.PropertyReportRepository propertyReportRepository;
    @Mock private com.roost.repository.CommunityCheckRepository communityCheckRepository;
    @Mock private com.roost.repository.ApplicationRepository applicationRepository;
    @Mock private FirebasePushService firebasePushService;
    @Mock private NearbyFacilitiesService nearbyFacilitiesService;
    @Mock private PropertyRiskService propertyRiskService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private GpsReadingPolicy gpsReadingPolicy;
    @Mock private AddressAreaCheck addressAreaCheck;

    @InjectMocks
    private PropertyService propertyService;

    private User owner;

    @BeforeEach
    void setUp() {
        owner = new User();
        owner.setId(1L);
        owner.setName("Test Owner");
        owner.setPhoneVerified(true);
    }

    /** A listing that satisfies the publication policy, with the given gallery. */
    private Property listing(List<String> photos) {
        Property p = new Property();
        p.setOwner(owner);
        p.setTitle("Sunny 1BR in Kilimani");
        p.setPrice(25000);
        p.setLocation("Kilimani");
        p.setLatitude(-1.2921);
        p.setLongitude(36.7872);
        p.setHouseType("1BR");
        p.setImageUrls(photos);
        p.setLandlordPhone("+254700000000");
        return p;
    }

    private Property storedListing(List<String> photos) {
        Property existing = listing(photos);
        existing.setId(10L);
        existing.setStatus("PUBLISHED");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existing));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));
        return existing;
    }

    private List<String> publishedPhotos() {
        ArgumentCaptor<PropertyPhotosAddedEvent> event = ArgumentCaptor.forClass(PropertyPhotosAddedEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        return event.getValue().photoUrls();
    }

    @Test
    @DisplayName("a new listing announces each of its photos once, cover image included")
    void newListingAnnouncesAllPhotos() {
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));
        Property created = listing(List.of("a.jpg", "b.jpg", "c.jpg"));
        created.setImageUrl("a.jpg");

        propertyService.addProperty(created);

        assertEquals(List.of("a.jpg", "b.jpg", "c.jpg"), publishedPhotos());
    }

    @Test
    @DisplayName("an edit announces only the photos that were not on the listing before")
    void editAnnouncesOnlyNewPhotos() {
        storedListing(List.of("a.jpg", "b.jpg", "c.jpg"));

        propertyService.updateProperty(10L, listing(List.of("b.jpg", "c.jpg", "d.jpg", "e.jpg")));

        assertEquals(List.of("d.jpg", "e.jpg"), publishedPhotos());
    }

    @Test
    @DisplayName("an edit that leaves the photos alone announces nothing")
    void unchangedPhotosAnnounceNothing() {
        storedListing(List.of("a.jpg", "b.jpg", "c.jpg"));

        propertyService.updateProperty(10L, listing(List.of("c.jpg", "b.jpg", "a.jpg")));

        verify(eventPublisher, never()).publishEvent(any(PropertyPhotosAddedEvent.class));
    }
}
