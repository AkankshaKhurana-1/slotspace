package dev.slotspace.config;

import dev.slotspace.domain.*;
import dev.slotspace.domain.enums.*;
import dev.slotspace.repository.*;
import dev.slotspace.support.Slugs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Demonstration data, loaded once into an empty database.
 *
 * <p>Everything here is clearly marked as sample content. Coordinates are
 * real city centres stored as APPROXIMATE, never presented as surveyed
 * addresses. Disable with SLOTSPACE_SEED_ENABLED=false.
 */
@Component
@Profile("!test")
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    /** Demo password for every seeded account. Documented in the README. */
    private static final String DEMO_PASSWORD = "SlotSpace#2026";

    private final SlotSpaceProperties properties;
    private final UserRepository users;
    private final OwnerProfileRepository ownerProfiles;
    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final GoodsCategoryRepository goodsCategories;
    private final FacilityRepository facilities;
    private final PasswordEncoder encoder;

    public DataSeeder(SlotSpaceProperties properties, UserRepository users,
                      OwnerProfileRepository ownerProfiles, WarehouseRepository warehouses,
                      WarehouseZoneRepository zones, GoodsCategoryRepository goodsCategories,
                      FacilityRepository facilities, PasswordEncoder encoder) {
        this.properties = properties;
        this.users = users;
        this.ownerProfiles = ownerProfiles;
        this.warehouses = warehouses;
        this.zones = zones;
        this.goodsCategories = goodsCategories;
        this.facilities = facilities;
        this.encoder = encoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!properties.getSeed().isEnabled()) {
            log.info("Seeding is off (slotspace.seed.enabled=false)");
            return;
        }
        if (users.count() > 0) {
            log.info("Database already holds {} users: skipping seed", users.count());
            return;
        }

        log.info("Seeding demonstration data");

        User admin = user("admin@slotspace.dev", "Priya Raman", Role.ADMIN, "+91 98100 00001");
        User ownerA = user("owner.ludhiana@slotspace.dev", "Harpreet Singh", Role.OWNER, "+91 98140 00002");
        User ownerB = user("owner.pune@slotspace.dev", "Meera Joshi", Role.OWNER, "+91 98200 00003");
        User ownerC = user("owner.chennai@slotspace.dev", "Arun Natarajan", Role.OWNER, "+91 98400 00004");
        User customerA = user("customer@slotspace.dev", "Nikhil Agarwal", Role.CUSTOMER, "+91 98110 00005");
        User customerB = user("buyer@slotspace.dev", "Sana Qureshi", Role.CUSTOMER, "+91 99300 00006");

        ownerProfile(ownerA, "Singh Logistics Park", "03AABCS1429B1ZQ");
        ownerProfile(ownerB, "Deccan Storage Services", "27AAFCD5678K1Z2");
        ownerProfile(ownerC, "Coromandel Warehousing", "33AAGCC9012M1Z8");

        // ---- Ludhiana: garments and textiles --------------------------
        Warehouse w1 = warehouse(ownerA, admin,
                "Focal Point Industrial Store", WarehouseType.GENERAL,
                "Phase VII, Focal Point", "Focal Point", "Ludhiana", "Punjab", "141010",
                "30.8670", "75.9400",
                "A dry, high-clearance shed on the Focal Point industrial belt, "
                + "set up for boxed garments and textile bales. Truck access from the "
                + "main approach road and a covered loading apron.",
                "14000", "11800",
                facilitySet("CCTV", "SECURITY_PERSONNEL", "GATED_PREMISES", "LOADING_DOCK",
                        "FORKLIFT", "PALLET_RACKING", "ELECTRICITY", "POWER_BACKUP",
                        "PARKING", "TRUCK_ACCESS", "FIRE_SAFETY", "PEST_CONTROL"),
                goodsSet("PACKAGED_GARMENTS", "TEXTILES_RAW", "PAPER_PRINTING",
                        "ECOMMERCE_MIXED", "PLASTICS"));
        zone(w1, "A1", "Bay A1 · dock side", "60", "40", "28", "2200", 440,
                AccessPath.DOCK_ADJACENT, "16.00", 30, "0", "0");
        zone(w1, "A2", "Bay A2 · racked", "60", "34", "28", "1850", 520,
                AccessPath.AISLE, "18.50", 30, "0", "42");
        zone(w1, "B1", "Bay B1 · open floor", "45", "30", "26", "1280", 240,
                AccessPath.AISLE, "14.00", 15, "64", "0");
        zone(w1, "B2", "Bay B2 · narrow run", "70", "14", "26", "920", 160,
                AccessPath.FORKLIFT_ONLY, "12.50", 30, "64", "34");
        zone(w1, "C1", "Mezzanine C1", "40", "26", "11", "980", 0,
                AccessPath.MANUAL_ONLY, "9.50", 30, "118", "0");

        // ---- Pune: temperature controlled -----------------------------
        Warehouse w2 = warehouse(ownerB, admin,
                "Chakan Cold & Ambient Hub", WarehouseType.COLD_STORAGE,
                "Plot 44, Chakan MIDC Phase II", "Chakan MIDC", "Pune", "Maharashtra", "410501",
                "18.7600", "73.8600",
                "Dual-temperature facility on the Chakan belt: an ambient hall and two "
                + "temperature-controlled chambers with continuous monitoring. Suited to "
                + "packaged food, pharmaceuticals and cold-chain consignments.",
                "22000", "18400",
                facilitySet("CCTV", "SECURITY_PERSONNEL", "GATED_PREMISES", "FIRE_SAFETY",
                        "LOADING_DOCK", "FORKLIFT", "PALLET_RACKING", "WEIGHBRIDGE",
                        "ELECTRICITY", "POWER_BACKUP", "WATER", "TEMPERATURE_CONTROL",
                        "HUMIDITY_CONTROL", "PEST_CONTROL", "OFFICE_SPACE", "INTERNET"),
                goodsSet("PACKAGED_FOOD", "PERISHABLE_FOOD", "FROZEN_GOODS",
                        "PHARMACEUTICALS", "COLD_PHARMA", "ELECTRONICS"));
        WarehouseZone ch1 = zone(w2, "CH1", "Chamber 1 · chilled", "50", "40", "22", "1860", 380,
                AccessPath.DOCK_ADJACENT, "42.00", 30, "0", "0");
        climate(ch1, "PACKAGED_FOOD", "PERISHABLE_FOOD", "PHARMACEUTICALS", "COLD_PHARMA");
        WarehouseZone ch2 = zone(w2, "CH2", "Chamber 2 · frozen", "40", "36", "22", "1340", 290,
                AccessPath.DOCK_ADJACENT, "56.00", 30, "0", "44");
        climate(ch2, "FROZEN_GOODS");
        WarehouseZone am1 = zone(w2, "AM1", "Ambient hall A", "80", "50", "30", "3700", 820,
                AccessPath.AISLE, "19.00", 30, "56", "0");
        am1.setHumidityControlled(true);   // dehumidified, not cooled
        accepts(am1, "PACKAGED_FOOD", "ELECTRONICS");
        WarehouseZone am2 = zone(w2, "AM2", "Ambient hall B", "60", "44", "30", "2450", 540,
                AccessPath.AISLE, "17.50", 30, "56", "54");
        am2.setHumidityControlled(true);   // dehumidified, not cooled
        accepts(am2, "PACKAGED_FOOD", "ELECTRONICS");

        // ---- Coimbatore: engineering and machinery --------------------
        Warehouse w3 = warehouse(ownerC, admin,
                "Peelamedu Engineering Store", WarehouseType.INDUSTRIAL,
                "Avinashi Road, Peelamedu", "Peelamedu", "Coimbatore", "Tamil Nadu", "641004",
                "11.0300", "77.0300",
                "Heavy-floor shed built for machinery, castings and automotive parts, "
                + "with a gantry bay and weighbridge on site.",
                "17500", "15200",
                facilitySet("CCTV", "GATED_PREMISES", "FIRE_SAFETY", "LOADING_DOCK",
                        "FORKLIFT", "WEIGHBRIDGE", "TRUCK_ACCESS", "ELECTRICITY",
                        "POWER_BACKUP", "PARKING", "OFFICE_SPACE"),
                goodsSet("MACHINERY", "AUTO_PARTS", "BUILDING_MATERIALS",
                        "CHEMICALS_NON_HAZ", "PLASTICS", "FURNITURE"));
        zone(w3, "G1", "Gantry bay", "70", "45", "34", "2900", 0,
                AccessPath.DOCK_ADJACENT, "21.00", 30, "0", "0");
        zone(w3, "H1", "Heavy floor H1", "55", "40", "30", "2050", 400,
                AccessPath.FORKLIFT_ONLY, "17.00", 30, "76", "0");
        zone(w3, "H2", "Heavy floor H2", "55", "30", "30", "1540", 300,
                AccessPath.AISLE, "15.50", 30, "76", "46");

        // ---- A listing still waiting on verification ------------------
        Warehouse w4 = warehouse(ownerA, null,
                "Dhandari Transit Shed", WarehouseType.DISTRIBUTION_CENTRE,
                "Near Dhandari Kalan goods yard", "Dhandari", "Ludhiana", "Punjab", "141014",
                "30.8900", "75.9700",
                "Transit shed beside the goods yard, offered for short-stay consignments. "
                + "Submitted for verification.",
                "9000", "7600",
                facilitySet("CCTV", "LOADING_DOCK", "TRUCK_ACCESS", "ELECTRICITY", "PARKING"),
                goodsSet("ECOMMERCE_MIXED", "PACKAGED_GARMENTS", "PAPER_PRINTING"));
        w4.setStatus(WarehouseStatus.PENDING_VERIFICATION);
        w4.setVerifiedAt(null);
        warehouses.save(w4);
        zone(w4, "T1", "Transit bay 1", "50", "30", "24", "1350", 260,
                AccessPath.DOCK_ADJACENT, "11.00", 7, "0", "0");
        zone(w4, "T2", "Transit bay 2", "50", "26", "24", "1180", 220,
                AccessPath.AISLE, "10.50", 7, "0", "34");

        log.info("Seeded {} users and {} warehouses. Demo sign-in: {} / {}",
                users.count(), warehouses.count(), "customer@slotspace.dev", DEMO_PASSWORD);
    }

    // ------------------------------------------------------------------

    private User user(String email, String name, Role role, String phone) {
        User u = new User();
        u.setEmail(email);
        u.setFullName(name);
        u.setRole(role);
        u.setPhone(phone);
        u.setPasswordHash(encoder.encode(DEMO_PASSWORD));
        u.setStatus(UserStatus.ACTIVE);
        u.setEmailVerified(true);
        return users.save(u);
    }

    private void ownerProfile(User owner, String company, String gst) {
        OwnerProfile p = new OwnerProfile();
        p.setUser(owner);
        p.setCompanyName(company);
        p.setGstNumber(gst);
        p.setVerified(true);
        ownerProfiles.save(p);
    }

    private Warehouse warehouse(User owner, User verifier, String name, WarehouseType type,
                                String address, String locality, String city, String state,
                                String pincode, String lat, String lng, String description,
                                String totalArea, String usableArea,
                                Set<String> facilityCodes, Set<String> goodsCodes) {
        Warehouse w = new Warehouse();
        w.setOwner(owner);
        w.setName(name);
        w.setSlug(Slugs.unique(name, warehouses::existsBySlug));
        w.setWarehouseType(type);
        w.setAddressLine1(address);
        w.setLocality(locality);
        w.setCity(city);
        w.setState(state);
        w.setPincode(pincode);
        w.setLatitude(new BigDecimal(lat));
        w.setLongitude(new BigDecimal(lng));
        w.setLocationPrecision(LocationPrecision.APPROXIMATE);
        w.setDescription(description);
        w.setTotalAreaSqft(new BigDecimal(totalArea));
        w.setUsableAreaSqft(new BigDecimal(usableArea));

        Set<Facility> fs = new LinkedHashSet<>();
        facilityCodes.forEach(code ->
                facilities.findByCodeIgnoreCase(code).ifPresent(fs::add));
        w.setFacilities(fs);

        Set<GoodsCategory> gs = new LinkedHashSet<>();
        goodsCodes.forEach(code ->
                goodsCategories.findByCodeIgnoreCase(code).ifPresent(gs::add));
        w.setSupportedGoods(gs);

        if (verifier != null) {
            w.setStatus(WarehouseStatus.VERIFIED);
            w.setVerifiedBy(verifier);
            w.setVerifiedAt(Instant.now());
            w.setVerificationNotes("Documents and site photographs reviewed. Sample listing.");
        }
        return warehouses.save(w);
    }

    private WarehouseZone zone(Warehouse w, String code, String name, String length, String width,
                      String height, String usable, int pallets, AccessPath access,
                      String pricePerSqft, int minDays, String x, String y) {
        WarehouseZone z = new WarehouseZone();
        z.setWarehouse(w);
        z.setCode(code);
        z.setName(name);
        z.setLengthFt(new BigDecimal(length));
        z.setWidthFt(new BigDecimal(width));
        z.setHeightFt(new BigDecimal(height));
        z.setUsableAreaSqft(new BigDecimal(usable));
        z.setPalletCapacity(pallets > 0 ? pallets : null);
        z.setAccessPath(access);
        z.setPricePerSqftMonth(new BigDecimal(pricePerSqft));
        z.setMinBookingDays(minDays);
        z.setLayoutX(new BigDecimal(x));
        z.setLayoutY(new BigDecimal(y));
        z.setAllowedGoods(new LinkedHashSet<>(w.getSupportedGoods()));
        return zones.save(z);
    }

    private void climate(WarehouseZone z, String... goodsCodes) {
        z.setTemperatureControlled(true);
        z.setHumidityControlled(true);
        accepts(z, goodsCodes);
    }

    private void accepts(WarehouseZone z, String... goodsCodes) {
        Set<GoodsCategory> gs = new LinkedHashSet<>();
        for (String code : goodsCodes) {
            goodsCategories.findByCodeIgnoreCase(code).ifPresent(gs::add);
        }
        z.setAllowedGoods(gs);
        zones.save(z);
    }

    private Set<String> facilitySet(String... codes) {
        return new LinkedHashSet<>(List.of(codes));
    }

    private Set<String> goodsSet(String... codes) {
        return new LinkedHashSet<>(List.of(codes));
    }
}
