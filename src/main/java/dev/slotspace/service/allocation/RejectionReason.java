package dev.slotspace.service.allocation;

/**
 * Why a physical zone cannot take a consignment. Each reason is shown to the
 * customer in plain words, so a "no" is always explainable.
 */
public enum RejectionReason {

    ZONE_INACTIVE("This zone is not currently offered"),
    AREA_TOO_SMALL("The zone's usable area is smaller than the space you need"),
    FOOTPRINT_TOO_SMALL("The zone's floor dimensions cannot hold that footprint"),
    HEIGHT_TOO_LOW("The zone's clear height is below what your goods need"),
    PALLET_CAPACITY_EXCEEDED("The zone holds fewer pallets than you need"),
    GOODS_NOT_SUPPORTED("This zone does not accept that category of goods"),
    TEMPERATURE_CONTROL_MISSING("Your goods need temperature control, which is not available for this space"),
    HUMIDITY_CONTROL_MISSING("Your goods need humidity control, which is not available for this space"),
    HAZARDOUS_NOT_PERMITTED("This warehouse is not set up for hazardous goods"),
    ACCESS_UNSUITABLE("The zone cannot be reached by forklift, which your load needs"),
    FACILITY_MISSING("A facility you require is not available here"),
    BELOW_MIN_DURATION("Your dates are shorter than the owner's minimum booking period"),
    OWNER_BLACKOUT("The owner has marked the zone unavailable for part of your dates"),
    ALREADY_BOOKED("Another booking already holds this zone for part of your dates"),
    WAREHOUSE_NOT_LISTED("This warehouse is not currently listed");

    private final String message;

    RejectionReason(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
