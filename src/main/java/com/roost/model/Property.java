package com.roost.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import org.hibernate.annotations.BatchSize;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Ignore any JSON keys the client sends that don't map to a field here --
 *  this prevents deserialization from crashing whenever the Flutter app
 *  is deployed ahead of the backend (or vice versa). */
@JsonIgnoreProperties(ignoreUnknown = true)
@Entity
@Table(name = "properties")
public class Property {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String title;

    /** Optional -- the apartment/building/compound's own name (e.g.
     *  "Sunrise Apartments"), distinct from the listing title. Many
     *  properties genuinely don't have one (standalone houses, unnamed
     *  compounds), so this is never required. */
    private String buildingName;

    private String location;
    private double price;
    private int bedrooms;
    private String type; // rental, sale, airbnb
    private Boolean available = true;
    private String landlordPhone;
    private String landlordName;
    private String landlordId;

    @Column(columnDefinition = "TEXT")
    private String description;

    private String imageUrl;

    /**
     * The "Verified" badge shown throughout the app. Computed, not set
     * directly by clients -- see PropertyService.recomputeVerification.
     * True only when all three v1 verification signals are met: owner's
     * phone verified, GPS location genuinely confirmed on-site
     * (gpsVerified, not just lat/lng being present), and photos
     * admin-approved.
     */
    private Boolean verified = false;

    /** Admin sign-off that photos are real (not stock/screenshots).
     *  One of the three signals composing [verified]. */
    private Boolean photoApproved = false;

    /** True once an admin has rejected this listing's photos. Kept
     *  separate from photoApproved so a rejected listing (photoApproved
     *  still false) doesn't keep resurfacing in the pending-review
     *  queue -- see PropertyService.getPendingPhotoReview. Cleared back
     *  to false whenever the owner re-uploads photos. */
    private Boolean photoRejected = false;

    /** Admin's stated reason the last time photos were rejected, shown
     *  to the owner so they know what to fix before re-submitting. */
    @Column(columnDefinition = "TEXT")
    private String photoRejectionReason;

    private LocalDateTime photoRejectedAt;

    /**
     * Set whenever an admin takes a moderation action on this listing's
     * reports (dismiss, hide, or restore). Reports created after this
     * timestamp -- or all reports, if this is null -- are what the
     * flagged-listings queue surfaces; this lets a single fresh report
     * reappear in the queue even after an earlier batch was reviewed,
     * without ever losing report history.
     */
    private java.time.LocalDateTime reportsReviewedAt;

    /**
     * True only after the owner physically stood at the property and
     * had their live device GPS position checked against the listing's
     * pinned coordinates (see PropertyService.verifyGpsLocation) --
     * replaces the old placeholder check that just tested whether
     * latitude/longitude were non-null, which anyone could satisfy by
     * dropping a map pin from anywhere.
     */
    private Boolean gpsVerified = false;

    private LocalDateTime gpsVerifiedAt;

    /**
     * True once enough distinct tenants who genuinely engaged with this
     * listing (applied to it) have confirmed it matched what was
     * advertised. A separate trust signal from [verified] -- this one
     * reflects renter experience, not landlord-provided proof.
     */
    private Boolean communityVerified = false;

    /**
     * Rules-based caution signals computed for tenants -- e.g.
     * "REPORTED", "PRICE_BELOW_MARKET", "COMMUNITY_INACCURATE" --
     * recomputed whenever something that feeds them changes (a report,
     * a community check, a listing edit). Deliberately NOT the same
     * mechanism as the report-threshold auto-hide above: that removes a
     * listing from public view entirely at REPORT_THRESHOLD reports,
     * while this exists specifically for the window below that
     * threshold, where a listing is still visible but a tenant deserves
     * a heads-up. Empty list means nothing currently flagged -- see
     * PropertyRiskService for how these get computed. Every flag here
     * is a plain aggregation query, no AI involved -- keeping it that
     * way means it's free to recompute and fully auditable.
     *
     * Batched (rather than one SELECT per property) so that list-scale
     * queries -- feed, search, filter, nearby -- don't turn into an N+1:
     * Hibernate loads this collection for up to 20 properties from the
     * parent result set per query instead of one query per property. See
     * PropertyRepository for the corresponding owner fetch-join fix;
     * this collection can't use a fetch join directly because combining
     * it with pagination would force Hibernate to page the whole result
     * set in memory.
     */
    @ElementCollection
    @CollectionTable(name = "property_risk_flags", joinColumns = @JoinColumn(name = "property_id"))
    @Column(name = "flag")
    @BatchSize(size = 20)
    private List<String> riskFlags = new ArrayList<>();

    /** DRAFT or PUBLISHED. Drafts are never returned by public feed/
     *  search/nearby/filter queries and are only visible to their owner
     *  via GET /{id} -- see PropertyRepository and PropertyController.
     *  Defaults to PUBLISHED so every pre-existing row (created before
     *  this field existed) behaves exactly as it did before. */
    private String status = "PUBLISHED";

    private Double latitude;

    private Double longitude;

    private String videoUrl;

    private String houseType; // BEDSITTER, STUDIO, 1BR, 2BR, 3BR
    private int bathrooms;
    private Boolean furnished = false;
    private Boolean parking = false;
    private Boolean water = false;
    private Boolean wifi = false;
    private Boolean security = false;
    private Boolean petFriendly = false;
    private Boolean balcony = false;

    // ── Extended amenity fields ──────────────────────────────────────────
    private Boolean ac = false;
    private Boolean heating = false;
    private Boolean laundry = false;
    private Boolean dstv = false;
    private Boolean fence = false;
    private Boolean intercom = false;
    private Boolean elevator = false;
    private Boolean caretaker = false;
    private Boolean rooftop = false;
    private Boolean garden = false;
    private Boolean storage = false;
    private Boolean pool = false;
    private Boolean gym = false;
    private Boolean playArea = false;
    private Boolean cleaning = false;
    private Boolean garbage = false;
    private Boolean wheelchair = false;
    private Boolean solar = false;
    private Boolean generator = false;

    /** Free-text amenities the lister typed in that didn't appear in the
     *  preset list. Stored as a separate element-collection table so
     *  full-text search can be applied to them independently. */
    @ElementCollection
    @CollectionTable(name = "property_custom_amenities", joinColumns = @JoinColumn(name = "property_id"))
    @Column(name = "amenity")
    @BatchSize(size = 20)
    private List<String> customAmenities = new ArrayList<>();

    private String deposit;
    private String moveInDate;
    private String country = "KE";

    private LocalDateTime listedAt = LocalDateTime.now();
    private LocalDateTime lastConfirmedAt = LocalDateTime.now();

    /** Set when the 7-day "is this still available?" reminder push is
     *  sent; cleared whenever the landlord confirms or otherwise touches
     *  availability. Null means no reminder is currently pending. */
    private LocalDateTime remindedAt;

    private int viewCount = 0;
    private int saveCount = 0;

    @ElementCollection
    @CollectionTable(name = "property_image_urls", joinColumns = @JoinColumn(name = "property_id"))
    @Column(name = "image_url")
    @BatchSize(size = 20)
    private List<String> imageUrls = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "property_document_urls", joinColumns = @JoinColumn(name = "property_id"))
    @Column(name = "document_url")
    @BatchSize(size = 20)
    private List<String> documentUrls = new ArrayList<>();

    private Boolean documentVerified = false;

    // Direct Landlord & Endorsement fields
    private Boolean isDirectLandlord = false;
    private Boolean landlordEndorsed = false;
    private String endorsementToken;

    /**
     * A random key the app sends with the first save of a new listing, so a
     * retry after a timeout finds the listing that request already created
     * instead of making a second one. Unique per owner; never shown to anyone.
     */
    @Column(name = "client_request_id", length = 64)
    private String clientRequestId;
    private String ownerVerifyName;
    private String ownerVerifyPhone;

    // Management Role & Caretaker fields
    private String managerRole = "LANDLORD"; // LANDLORD, CARETAKER, AGENT
    private String caretakerName;
    private String caretakerPhone;
    private Boolean caretakerLivesOnSite = false;

    // Utility & Move-in breakdown fields
    private int depositMonths = 1;
    private double waterFee = 0.0;
    private double garbageFee = 0.0;
    private double serviceCharge = 0.0;
    private String electricityType = "TOKEN"; // TOKEN, MONTHLY_BILL, INCLUDED

    /** EAGER by default (plain @ManyToOne) -- at list scale this is
     *  fetched via an explicit LEFT JOIN FETCH in PropertyRepository's
     *  list-returning queries so a whole page of properties costs one
     *  owner-inclusive query, not a base query plus one owner SELECT per
     *  row. A to-one association can safely be fetch-joined alongside
     *  Pageable (unlike the @ElementCollection fields above, which use
     *  @BatchSize instead) because it doesn't multiply result rows. */
    @ManyToOne
    @JoinColumn(name = "owner_id")
    private User owner;

    /*
     * Set only by server code. The create and update endpoints read this
     * entity from the request body, and responses do not carry these yet.
     */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "publisher_organisation_id")
    private Organisation publisherOrganisation;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "contact_user_id")
    private User contactUser;

    /** @return the organisation that publishes this listing, or null for an individual's */
    public Organisation getPublisherOrganisation() {
        return publisherOrganisation;
    }

    /** @return the named contact of an organisation's listing, or null */
    public User getContactUser() {
        return contactUser;
    }

    /**
     * Sets publisher and contact together; a listing has both or neither.
     *
     * @param organisation the publisher, or null
     * @param contact      the named contact, or null
     */
    public void setPublisher(Organisation organisation, User contact) {
        if ((organisation == null) != (contact == null)) {
            throw new IllegalArgumentException("A publisher needs a contact, and a contact a publisher");
        }
        this.publisherOrganisation = organisation;
        this.contactUser = contact;
    }

    @Transient
    private Double averageRating;

    @Transient
    private Long reviewCount;

    /** Not persisted -- populated only when returning a property to the
     *  admin flagged-listings queue (see PropertyService.getFlaggedForReview).
     *  Total report count, regardless of review state. */
    @Transient
    private Long reportCount;

    public Property() {}

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getBuildingName() {
        return buildingName;
    }

    public void setBuildingName(String buildingName) {
        this.buildingName = buildingName;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public double getPrice() {
        return price;
    }

    public void setPrice(double price) {
        this.price = price;
    }

    public int getBedrooms() {
        return bedrooms;
    }

    public void setBedrooms(int bedrooms) {
        this.bedrooms = bedrooms;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public boolean isAvailable() {
        return available != null && available;
    }

    public void setAvailable(Boolean available) {
        this.available = available;
    }

    public String getLandlordPhone() {
        return landlordPhone;
    }

    public void setLandlordPhone(String landlordPhone) {
        this.landlordPhone = landlordPhone;
    }

    public String getLandlordName() {
        return landlordName;
    }

    public void setLandlordName(String landlordName) {
        this.landlordName = landlordName;
    }

    public String getLandlordId() {
        return landlordId;
    }

    public void setLandlordId(String landlordId) {
        this.landlordId = landlordId;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    public boolean isVerified() {
        return verified != null && verified;
    }

    public void setVerified(Boolean verified) {
        this.verified = verified;
    }

    public boolean isPhotoApproved() {
        return photoApproved != null && photoApproved;
    }

    public void setPhotoApproved(Boolean photoApproved) {
        this.photoApproved = photoApproved;
    }

    public boolean isPhotoRejected() {
        return photoRejected != null && photoRejected;
    }

    public void setPhotoRejected(Boolean photoRejected) {
        this.photoRejected = photoRejected;
    }

    public String getPhotoRejectionReason() {
        return photoRejectionReason;
    }

    public void setPhotoRejectionReason(String photoRejectionReason) {
        this.photoRejectionReason = photoRejectionReason;
    }

    public LocalDateTime getPhotoRejectedAt() {
        return photoRejectedAt;
    }

    public void setPhotoRejectedAt(LocalDateTime photoRejectedAt) {
        this.photoRejectedAt = photoRejectedAt;
    }

    public java.time.LocalDateTime getReportsReviewedAt() {
        return reportsReviewedAt;
    }

    public void setReportsReviewedAt(java.time.LocalDateTime reportsReviewedAt) {
        this.reportsReviewedAt = reportsReviewedAt;
    }

    public boolean isGpsVerified() {
        return gpsVerified != null && gpsVerified;
    }

    public void setGpsVerified(Boolean gpsVerified) {
        this.gpsVerified = gpsVerified;
    }

    public LocalDateTime getGpsVerifiedAt() {
        return gpsVerifiedAt;
    }

    public void setGpsVerifiedAt(LocalDateTime gpsVerifiedAt) {
        this.gpsVerifiedAt = gpsVerifiedAt;
    }

    public boolean isCommunityVerified() {
        return communityVerified != null && communityVerified;
    }

    public void setCommunityVerified(Boolean communityVerified) {
        this.communityVerified = communityVerified;
    }

    public List<String> getRiskFlags() { return riskFlags; }
    public void setRiskFlags(List<String> riskFlags) {
        this.riskFlags = riskFlags != null ? riskFlags : new ArrayList<>();
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Double getLatitude() {
        return latitude;
    }

    public void setLatitude(Double latitude) {
        this.latitude = latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public void setLongitude(Double longitude) {
        this.longitude = longitude;
    }

    public String getVideoUrl() {
        return videoUrl;
    }

    public String getClientRequestId() {
        return clientRequestId;
    }

    public void setClientRequestId(String clientRequestId) {
        this.clientRequestId = clientRequestId;
    }

    public void setVideoUrl(String videoUrl) {
        this.videoUrl = videoUrl;
    }

    public String getHouseType() {
        return houseType;
    }

    public void setHouseType(String houseType) {
        this.houseType = houseType;
    }

    public int getBathrooms() {
        return bathrooms;
    }

    public void setBathrooms(int bathrooms) {
        this.bathrooms = bathrooms;
    }

    public boolean isFurnished() {
        return furnished != null && furnished;
    }

    public void setFurnished(Boolean furnished) {
        this.furnished = furnished;
    }

    public boolean isParking() {
        return parking != null && parking;
    }

    public void setParking(Boolean parking) {
        this.parking = parking;
    }

    public boolean isWater() {
        return water != null && water;
    }

    public void setWater(Boolean water) {
        this.water = water;
    }

    public boolean isWifi() {
        return wifi != null && wifi;
    }

    public void setWifi(Boolean wifi) {
        this.wifi = wifi;
    }

    public boolean isSecurity() {
        return security != null && security;
    }

    public void setSecurity(Boolean security) {
        this.security = security;
    }

    public boolean isPetFriendly() {
        return petFriendly != null && petFriendly;
    }

    public void setPetFriendly(Boolean petFriendly) {
        this.petFriendly = petFriendly;
    }

    public boolean isBalcony() {
        return balcony != null && balcony;
    }

    public void setBalcony(Boolean balcony) {
        this.balcony = balcony;
    }

    public boolean isAc() { return ac != null && ac; }
    public void setAc(Boolean ac) { this.ac = ac; }

    public boolean isHeating() { return heating != null && heating; }
    public void setHeating(Boolean heating) { this.heating = heating; }

    public boolean isLaundry() { return laundry != null && laundry; }
    public void setLaundry(Boolean laundry) { this.laundry = laundry; }

    public boolean isDstv() { return dstv != null && dstv; }
    public void setDstv(Boolean dstv) { this.dstv = dstv; }

    public boolean isFence() { return fence != null && fence; }
    public void setFence(Boolean fence) { this.fence = fence; }

    public boolean isIntercom() { return intercom != null && intercom; }
    public void setIntercom(Boolean intercom) { this.intercom = intercom; }

    public boolean isElevator() { return elevator != null && elevator; }
    public void setElevator(Boolean elevator) { this.elevator = elevator; }

    public boolean isCaretaker() { return caretaker != null && caretaker; }
    public void setCaretaker(Boolean caretaker) { this.caretaker = caretaker; }

    public boolean isRooftop() { return rooftop != null && rooftop; }
    public void setRooftop(Boolean rooftop) { this.rooftop = rooftop; }

    public boolean isGarden() { return garden != null && garden; }
    public void setGarden(Boolean garden) { this.garden = garden; }

    public boolean isStorage() { return storage != null && storage; }
    public void setStorage(Boolean storage) { this.storage = storage; }

    public boolean isPool() { return pool != null && pool; }
    public void setPool(Boolean pool) { this.pool = pool; }

    public boolean isGym() { return gym != null && gym; }
    public void setGym(Boolean gym) { this.gym = gym; }

    public boolean isPlayArea() { return playArea != null && playArea; }
    public void setPlayArea(Boolean playArea) { this.playArea = playArea; }

    public boolean isCleaning() { return cleaning != null && cleaning; }
    public void setCleaning(Boolean cleaning) { this.cleaning = cleaning; }

    public boolean isGarbage() { return garbage != null && garbage; }
    public void setGarbage(Boolean garbage) { this.garbage = garbage; }

    public boolean isWheelchair() { return wheelchair != null && wheelchair; }
    public void setWheelchair(Boolean wheelchair) { this.wheelchair = wheelchair; }

    public boolean isSolar() { return solar != null && solar; }
    public void setSolar(Boolean solar) { this.solar = solar; }

    public boolean isGenerator() { return generator != null && generator; }
    public void setGenerator(Boolean generator) { this.generator = generator; }

    public List<String> getCustomAmenities() { return customAmenities; }
    public void setCustomAmenities(List<String> customAmenities) {
        this.customAmenities = customAmenities != null ? customAmenities : new ArrayList<>();
    }

    public String getDeposit() {
        return deposit;
    }

    public void setDeposit(String deposit) {
        this.deposit = deposit;
    }

    public String getMoveInDate() {
        return moveInDate;
    }

    public void setMoveInDate(String moveInDate) {
        this.moveInDate = moveInDate;
    }

    public String getCountry() {
        return country;
    }

    public void setCountry(String country) {
        this.country = country;
    }

    public LocalDateTime getListedAt() {
        return listedAt;
    }

    public void setListedAt(LocalDateTime listedAt) {
        this.listedAt = listedAt;
    }

    public LocalDateTime getLastConfirmedAt() {
        return lastConfirmedAt;
    }

    public void setLastConfirmedAt(LocalDateTime lastConfirmedAt) {
        this.lastConfirmedAt = lastConfirmedAt;
    }

    public LocalDateTime getRemindedAt() {
        return remindedAt;
    }

    public void setRemindedAt(LocalDateTime remindedAt) {
        this.remindedAt = remindedAt;
    }

    public int getViewCount() {
        return viewCount;
    }

    public void setViewCount(int viewCount) {
        this.viewCount = viewCount;
    }

    public int getSaveCount() {
        return saveCount;
    }

    public void setSaveCount(int saveCount) {
        this.saveCount = saveCount;
    }

    public List<String> getImageUrls() {
        return imageUrls;
    }

    public void setImageUrls(List<String> imageUrls) {
        this.imageUrls = imageUrls;
    }

    public User getOwner() {
        return owner;
    }

    public void setOwner(User owner) {
        this.owner = owner;
    }

    public Double getAverageRating() {
        return averageRating;
    }

    public void setAverageRating(Double averageRating) {
        this.averageRating = averageRating;
    }

    public String getLandlordPhoneOrPlaceholder() {
        return landlordPhone != null ? landlordPhone : "";
    }

    public Long getReviewCount() {
        return reviewCount;
    }

    public void setReviewCount(Long reviewCount) {
        this.reviewCount = reviewCount;
    }

    public Long getReportCount() {
        return reportCount;
    }

    public void setReportCount(Long reportCount) {
        this.reportCount = reportCount;
    }

    /**
     * Cached JSON array of nearby points of interest -- closest mall,
     * hospital, and major road -- with their distance from this listing,
     * e.g. [{"name":"TRM Mall","category":"mall","distanceMeters":600}].
     * Computed once via a FacilitySource whenever GPS verification
     * succeeds (see PropertyService.verifyGpsLocation), not re-queried
     * live per pageview -- coordinates don't move, so there's no reason
     * to re-fetch from OpenStreetMap every time a renter opens the listing.
     * Stored as raw JSON text rather than a structured column; the
     * frontend decodes it directly rather than this being a nested
     * object in the API response.
     */
    @Column(columnDefinition = "TEXT")
    private String nearbyFacilities;

    public String getNearbyFacilities() {
        return nearbyFacilities;
    }

    public void setNearbyFacilities(String nearbyFacilities) {
        this.nearbyFacilities = nearbyFacilities;
    }

    public List<String> getDocumentUrls() {
        return documentUrls;
    }

    public void setDocumentUrls(List<String> documentUrls) {
        this.documentUrls = documentUrls;
    }

    public Boolean getDocumentVerified() {
        return documentVerified;
    }

    public void setDocumentVerified(Boolean documentVerified) {
        this.documentVerified = documentVerified;
    }

    public boolean isDirectLandlord() { return isDirectLandlord != null && isDirectLandlord; }
    public void setDirectLandlord(Boolean directLandlord) { this.isDirectLandlord = directLandlord; }

    public boolean isLandlordEndorsed() { return landlordEndorsed != null && landlordEndorsed; }
    public void setLandlordEndorsed(Boolean landlordEndorsed) { this.landlordEndorsed = landlordEndorsed; }

    public String getEndorsementToken() { return endorsementToken; }
    public void setEndorsementToken(String endorsementToken) { this.endorsementToken = endorsementToken; }

    public String getOwnerVerifyName() { return ownerVerifyName; }
    public void setOwnerVerifyName(String ownerVerifyName) { this.ownerVerifyName = ownerVerifyName; }

    public String getOwnerVerifyPhone() { return ownerVerifyPhone; }
    public void setOwnerVerifyPhone(String ownerVerifyPhone) { this.ownerVerifyPhone = ownerVerifyPhone; }

    public String getManagerRole() { return managerRole; }
    public void setManagerRole(String managerRole) { this.managerRole = managerRole; }

    public String getCaretakerName() { return caretakerName; }
    public void setCaretakerName(String caretakerName) { this.caretakerName = caretakerName; }

    public String getCaretakerPhone() { return caretakerPhone; }
    public void setCaretakerPhone(String caretakerPhone) { this.caretakerPhone = caretakerPhone; }

    public boolean isCaretakerLivesOnSite() { return caretakerLivesOnSite != null && caretakerLivesOnSite; }
    public void setCaretakerLivesOnSite(Boolean caretakerLivesOnSite) { this.caretakerLivesOnSite = caretakerLivesOnSite; }

    public int getDepositMonths() { return depositMonths; }
    public void setDepositMonths(int depositMonths) { this.depositMonths = depositMonths; }

    public double getWaterFee() { return waterFee; }
    public void setWaterFee(double waterFee) { this.waterFee = waterFee; }

    public double getGarbageFee() { return garbageFee; }
    public void setGarbageFee(double garbageFee) { this.garbageFee = garbageFee; }

    public double getServiceCharge() { return serviceCharge; }
    public void setServiceCharge(double serviceCharge) { this.serviceCharge = serviceCharge; }

    public String getElectricityType() { return electricityType; }
    public void setElectricityType(String electricityType) { this.electricityType = electricityType; }
}