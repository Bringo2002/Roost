package com.roost.service;

import com.roost.exception.PublicationViolation;
import com.roost.model.Property;

import java.util.ArrayList;
import java.util.List;

/**
 * Upper bounds on what a listing may contain, checked on every create and
 * edit, drafts included.
 *
 * <p>{@link PublicationPolicy} says what a listing needs to go live; this says
 * how much of anything it may hold. Without it the API accepts an unbounded
 * photo list, text longer than its {@code VARCHAR(255)} column (a 500 from
 * the database rather than a message the lister can act on) and prices that
 * no rental has. Pure and stateless, so it is tested without Spring.
 *
 * <p>The photo cap mirrors the wizard's own ({@code _maxPhotos}); the
 * description cap is deliberately well above the wizard's 500 so no existing
 * listing or other client is affected.
 */
public final class ListingLimits {

    public static final int MAX_PHOTOS = 30;
    public static final int MAX_DOCUMENTS = 10;
    public static final int MAX_CUSTOM_AMENITIES = 30;

    /** The width of every {@code VARCHAR} column on a listing. */
    public static final int MAX_TEXT_LENGTH = 255;
    public static final int MAX_DESCRIPTION_LENGTH = 5_000;

    /** The width of the {@code client_request_id} column. */
    public static final int MAX_REQUEST_ID_LENGTH = 64;

    /** Monthly rent and fees, in the listing's own currency. */
    public static final double MAX_AMOUNT = 100_000_000;
    public static final int MAX_ROOMS = 50;
    public static final int MAX_DEPOSIT_MONTHS = 24;

    private ListingLimits() {
    }

    /**
     * Reports every limit {@code property} exceeds, all at once.
     *
     * @return the violations in a stable order; empty when it is within limits
     */
    public static List<PublicationViolation> validate(Property p) {
        List<PublicationViolation> out = new ArrayList<>();

        text(out, "title", "Title", p.getTitle());
        text(out, "buildingName", "Building name", p.getBuildingName());
        text(out, "location", "Location", p.getLocation());
        text(out, "type", "Listing type", p.getType());
        text(out, "houseType", "Property type", p.getHouseType());
        text(out, "landlordPhone", "Contact phone", p.getLandlordPhone());
        text(out, "landlordName", "Contact name", p.getLandlordName());
        text(out, "landlordId", "Landlord ID", p.getLandlordId());
        text(out, "deposit", "Deposit", p.getDeposit());
        text(out, "moveInDate", "Move-in date", p.getMoveInDate());
        text(out, "country", "Country", p.getCountry());
        text(out, "managerRole", "Manager role", p.getManagerRole());
        text(out, "caretakerName", "On-site contact name", p.getCaretakerName());
        text(out, "caretakerPhone", "On-site contact phone", p.getCaretakerPhone());
        text(out, "ownerVerifyName", "Owner name", p.getOwnerVerifyName());
        text(out, "ownerVerifyPhone", "Owner phone", p.getOwnerVerifyPhone());
        text(out, "electricityType", "Electricity type", p.getElectricityType());
        text(out, "imageUrl", "Cover photo link", p.getImageUrl());
        text(out, "videoUrl", "Video link", p.getVideoUrl());

        String requestId = p.getClientRequestId();
        if (requestId != null && requestId.length() > MAX_REQUEST_ID_LENGTH) {
            add(out, "clientRequestId", "TEXT_TOO_LONG",
                    "Request key can't be longer than " + MAX_REQUEST_ID_LENGTH + " characters.");
        }

        String description = p.getDescription();
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            add(out, "description", "TEXT_TOO_LONG",
                    "Description can't be longer than " + MAX_DESCRIPTION_LENGTH + " characters.");
        }

        list(out, "imageUrls", "photos", p.getImageUrls(), MAX_PHOTOS);
        list(out, "documentUrls", "documents", p.getDocumentUrls(), MAX_DOCUMENTS);
        list(out, "customAmenities", "extra amenities", p.getCustomAmenities(), MAX_CUSTOM_AMENITIES);

        amount(out, "price", "Rent", p.getPrice());
        amount(out, "waterFee", "Water fee", p.getWaterFee());
        amount(out, "garbageFee", "Garbage fee", p.getGarbageFee());
        amount(out, "serviceCharge", "Service charge", p.getServiceCharge());

        count(out, "bedrooms", "Bedrooms", p.getBedrooms(), MAX_ROOMS);
        count(out, "bathrooms", "Bathrooms", p.getBathrooms(), MAX_ROOMS);
        count(out, "depositMonths", "Deposit months", p.getDepositMonths(), MAX_DEPOSIT_MONTHS);
        return out;
    }

    private static void text(List<PublicationViolation> out, String field, String label, String value) {
        if (value != null && value.length() > MAX_TEXT_LENGTH) {
            add(out, field, "TEXT_TOO_LONG",
                    label + " can't be longer than " + MAX_TEXT_LENGTH + " characters.");
        }
    }

    /** Checks the number of entries, and that each is short enough to store. */
    private static void list(List<PublicationViolation> out, String field, String noun,
                             List<String> values, int max) {
        if (values == null) {
            return;
        }
        if (values.size() > max) {
            add(out, field, "TOO_MANY",
                    "A listing can have at most " + max + " " + noun + ".");
            return;
        }
        if (values.stream().anyMatch(v -> v != null && v.length() > MAX_TEXT_LENGTH)) {
            add(out, field, "TEXT_TOO_LONG",
                    "Each of the " + noun + " must be " + MAX_TEXT_LENGTH + " characters or fewer.");
        }
    }

    private static void amount(List<PublicationViolation> out, String field, String label, double value) {
        if (Double.isNaN(value) || value < 0 || value > MAX_AMOUNT) {
            add(out, field, "AMOUNT_OUT_OF_RANGE",
                    label + " must be between 0 and " + (long) MAX_AMOUNT + ".");
        }
    }

    private static void count(List<PublicationViolation> out, String field, String label, int value, int max) {
        if (value < 0 || value > max) {
            add(out, field, "COUNT_OUT_OF_RANGE", label + " must be between 0 and " + max + ".");
        }
    }

    private static void add(List<PublicationViolation> out, String field, String code, String message) {
        out.add(new PublicationViolation(field, code, message));
    }
}
