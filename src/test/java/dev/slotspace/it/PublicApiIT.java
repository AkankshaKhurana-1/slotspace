package dev.slotspace.it;

import dev.slotspace.domain.WarehouseZone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Search, as the site and the public API share it. */
class PublicApiIT extends WithDatabase {

    /** Two live listings and one that is not. */
    private void three() {
        WarehouseZone pune = zone(owner, "Pune Store", "Pune");
        WarehouseZone delhi = zone(owner, "Delhi Store", "Delhi");
        zone(owner, "Hidden", "Pune");
        db.update("UPDATE warehouses SET status = 'SUSPENDED' WHERE name = 'Hidden'");
        db.update("UPDATE warehouse_zones SET price_per_sqft_month = 35, usable_area_sqft = 900, min_booking_days = 30, "
                + "temperature_controlled = true WHERE id = ?", delhi.getId());
        Long held = ask(customer, pune, 10, 20);
        bookings.approve(held, owner.getId(), null);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''|Pune Store,Delhi Store", "city=Pune|Pune Store", "q=delhi|Delhi Store", "minArea=500|Delhi Store",
            "maxPricePerSqft=30|Pune Store", "minPricePerSqft=30|Delhi Store", "temperatureControlled=true|Delhi Store",
            "durationDays=10|Pune Store", "q=hidden|", "minHeightFt=20|", "minRating=4|", "q=%25|"})
    void everyFilterNarrows(String query, String expected) throws Exception {
        three();
        String[] names = expected == null ? new String[0] : expected.split(",");
        http.perform(get("/api/public/warehouses?" + query)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(names.length))
                .andExpect(jsonPath("$.results[*].name", containsInAnyOrder(names)));
    }

    @ParameterizedTest
    @CsvSource({"12,14,1", "1,9,2", "20,25,1", "21,60,2"})
    void datesAlreadyHeldAreLeftOut(int from, int to, int found) throws Exception {
        three();
        db.update("UPDATE warehouse_zones SET min_booking_days = 1");
        http.perform(get("/api/public/warehouses").param("availableFrom", TODAY.plusDays(from).toString())
                .param("availableTo", TODAY.plusDays(to).toString())).andExpect(jsonPath("$.total").value(found));
    }

    @Test
    void aZoneIsJudgedForTheStay() throws Exception {
        WarehouseZone z = zone(owner, "Judge", "Pune");
        String at = "/api/public/warehouses/" + db.queryForObject("SELECT slug FROM warehouses", String.class);
        http.perform(get(at).param("area", "300").param("from", TODAY.plusDays(1).toString()).param("to", TODAY.plusDays(30).toString()))
                .andExpect(jsonPath("$.zones[0].state").value("AVAILABLE")).andExpect(jsonPath("$.zones[0].estimatedPrice").value(6000));
        http.perform(get(at).param("area", "401").param("from", TODAY.plusDays(1).toString()).param("to", TODAY.plusDays(30).toString()))
                .andExpect(jsonPath("$.zones[0].state").value("UNAVAILABLE")).andExpect(jsonPath("$.zones[0].reasons", hasSize(1)));
        http.perform(get(at).param("area", "300")).andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @CsvSource({"/api/public/warehouses?minArea=lots,400", "/api/public/warehouses?page=2147483647,200",
            "/api/public/warehouses?page=-5,200", "/api/public/warehouses/nothing-here,404", "/explore?minArea=lots,400",
            "/api/public/nothing,404", "/api/bookings,401"})
    void nonsenseIsAnsweredPlainly(String path, int expected) throws Exception {
        http.perform(get(path)).andExpect(status().is(expected));
    }

    @Test
    void aSuspendedListingIsNotThere() throws Exception {
        three();
        String slug = db.queryForObject("SELECT slug FROM warehouses WHERE name = 'Hidden'", String.class);
        http.perform(get("/api/public/warehouses/{s}", slug)).andExpect(status().isNotFound());
        http.perform(get("/warehouses/{s}", slug)).andExpect(status().isNotFound());
    }

    @Test
    void theDocumentationListsOnlyThisApi() throws Exception {
        http.perform(get("/v3/api-docs")).andExpect(status().isOk()).andExpect(jsonPath("$.paths.keys()", hasSize(4)))
                .andExpect(jsonPath("$.paths.keys()", everyItem(startsWith("/api/public/"))))
                .andExpect(jsonPath("$.info.title").value(not("OpenAPI definition")));
    }
}
