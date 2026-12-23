package dev.slotspace.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.domain.User;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseDocument;
import dev.slotspace.domain.WarehouseMedia;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.DocumentReviewStatus;
import dev.slotspace.domain.enums.LocationPrecision;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.AuditLogRepository;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.OwnerProfileRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.WarehouseDocumentRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.review.ListingFacts;
import dev.slotspace.service.review.ListingReviewService;
import dev.slotspace.service.review.ReviewDecision;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A listing goes live only because a named person decided it, on what they actually read. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ListingReviewServiceTest {

    private static final long ADMIN = 99L;
    private static final String NOTE = "Saw the lease deed and a site video on a call.";

    @Mock WarehouseRepository warehouses;
    @Mock WarehouseZoneRepository zones;
    @Mock WarehouseDocumentRepository documents;
    @Mock WarehouseMediaRepository media;
    @Mock BookingRepository bookings;
    @Mock OwnerProfileRepository profiles;
    @Mock UserRepository users;
    @Mock AuditLogRepository auditLogs;
    @Mock AuditService audit;
    @Mock NotificationService notifications;
    @Mock dev.slotspace.service.media.WarehouseFileService files;
    @Mock org.springframework.transaction.PlatformTransactionManager transactions;

    private ListingReviewService service;
    private Warehouse w;
    private List<WarehouseZone> zs;
    private final List<WarehouseMedia> photos = new ArrayList<>();
    private final List<WarehouseDocument> papers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new ListingReviewService(warehouses, zones, documents, media, bookings, profiles,
                users, auditLogs, audit, notifications, new ObjectMapper(), files, transactions);
        w = new Warehouse();
        w.setId(1L);
        w.setName("Transit Shed");
        w.setAddressLine1("Plot 1");
        w.setCity("Ludhiana");
        w.setState("Punjab");
        w.setPincode("141010");
        w.setLatitude(new BigDecimal("30.9"));
        w.setLongitude(new BigDecimal("75.9"));
        w.setTotalAreaSqft(new BigDecimal("5000"));
        w.setUsableAreaSqft(new BigDecimal("4000"));
        w.setStatus(WarehouseStatus.PENDING_VERIFICATION);
        User owner = new User();
        owner.setId(2L);
        w.setOwner(owner);
        zs = new ArrayList<>(List.of(zone("A1", 0)));
        when(warehouses.lockById(1L)).thenReturn(Optional.of(w));
        when(zones.findByWarehouseIdOrderByCodeAsc(1L)).thenReturn(zs);
        when(warehouses.findPossibleDuplicates(anyLong(), any(), any(), any(), any())).thenReturn(List.of());
        photos.add(photo(1L));
        WarehouseDocument lease = new WarehouseDocument();
        lease.setId(1L);
        lease.setContentHash("lease");
        lease.setReviewStatus(DocumentReviewStatus.ACCEPTED);
        papers.add(lease);
        when(media.findAllFor(1L)).thenReturn(photos);
        when(documents.findByWarehouseIdOrderByIdAsc(1L)).thenReturn(papers);
        User admin = new User();
        admin.setId(ADMIN);
        when(users.getReferenceById(ADMIN)).thenReturn(admin);
    }

    /** What the page would have sent back. */
    private String read() {
        return ListingFacts.withFiles(ListingFacts.of(w, zs),
                photos.stream().map(WarehouseMedia::getId).toList(),
                papers.stream().map(WarehouseDocument::getId).toList());
    }

    private void decide(ReviewDecision d, String note, boolean location) {
        service.decide(1L, d, note, location, read(), ADMIN);
    }

    @Test
    @DisplayName("approval makes it live, names the administrator, and records what they relied on")
    void approves() {
        decide(ReviewDecision.APPROVE, NOTE, false);

        assertThat(w.getStatus()).isEqualTo(WarehouseStatus.VERIFIED);
        assertThat(w.getVerifiedBy().getId()).isEqualTo(ADMIN);
        assertThat(w.getVerifiedAt()).isNotNull();
        verify(audit).recordWithin(eq(ADMIN), eq("WAREHOUSE_APPROVE"), eq("Warehouse"), eq(1L),
                argThat(m -> NOTE.equals(m.get("note"))));
        // the internal basis for an approval is not sent to the owner
        verify(notifications, never()).notify(any(), any(), anyString(), contains("lease"), anyString());
    }

    @Test
    @DisplayName("approving a listing does not by itself vouch for the map position")
    void locationIsASeparateClaim() {
        decide(ReviewDecision.APPROVE, NOTE, false);
        assertThat(w.getLocationPrecision()).isEqualTo(LocationPrecision.APPROXIMATE);

        w.setStatus(WarehouseStatus.PENDING_VERIFICATION);
        decide(ReviewDecision.APPROVE, NOTE, true);
        assertThat(w.getLocationPrecision()).isEqualTo(LocationPrecision.VERIFIED);
    }

    @Test
    @DisplayName("a listing edited after it was opened cannot be decided on")
    void refusesAStaleDecision() {
        String read = read();
        zs.get(0).setTemperatureControlled(true);

        assertThatThrownBy(() -> service.decide(1L, ReviewDecision.APPROVE, NOTE, false, read, ADMIN))
                .isInstanceOf(ValidationException.class).hasMessageContaining("changed this listing");
        assertThat(w.getStatus()).isEqualTo(WarehouseStatus.PENDING_VERIFICATION);
        verifyNoInteractions(audit, notifications);
    }

    @Test
    @DisplayName("approving publishes the photos that were read, and a late one makes the decision stale")
    void photosAreDecidedOnTogether() {
        WarehouseMedia first = photo(7L);
        photos.add(first);
        String read = read();
        photos.add(photo(8L));

        assertThatThrownBy(() -> service.decide(1L, ReviewDecision.APPROVE, NOTE, false, read, ADMIN))
                .hasMessageContaining("changed this listing");
        assertThat(first.isApproved()).isFalse();

        decide(ReviewDecision.APPROVE, NOTE, false);
        assertThat(photos).allMatch(WarehouseMedia::isApproved);
    }

    private WarehouseMedia photo(Long id) {
        WarehouseMedia m = new WarehouseMedia();
        m.setId(id);
        m.setContentHash("hash" + id);
        return m;
    }

    @Test
    @DisplayName("nothing to book, or nowhere to find it, blocks approval but not refusal")
    void blockers() {
        zs.get(0).setStatus(ZoneStatus.INACTIVE);
        assertThatThrownBy(() -> decide(ReviewDecision.APPROVE, NOTE, false))
                .hasMessageContaining("No zone is on offer");
        zs.get(0).setStatus(ZoneStatus.ACTIVE);
        w.setLatitude(null);
        assertThatThrownBy(() -> decide(ReviewDecision.APPROVE, NOTE, false))
                .hasMessageContaining("No map position");

        w.setLatitude(new BigDecimal("30.9"));

        papers.get(0).setReviewStatus(DocumentReviewStatus.PENDING);
        assertThatThrownBy(() -> decide(ReviewDecision.APPROVE, NOTE, false))
                .hasMessageContaining("No document has been accepted");
        papers.get(0).setReviewStatus(DocumentReviewStatus.ACCEPTED);
        WarehouseDocument doubtful = new WarehouseDocument();
        doubtful.setId(2L);
        doubtful.setContentHash("x");
        doubtful.setReviewStatus(DocumentReviewStatus.FLAGGED);
        papers.add(doubtful);
        assertThatThrownBy(() -> decide(ReviewDecision.APPROVE, NOTE, false)).hasMessageContaining("flagged");
        papers.remove(doubtful);
        photos.clear();
        assertThatThrownBy(() -> decide(ReviewDecision.APPROVE, NOTE, false))
                .hasMessageContaining("No photo");

        decide(ReviewDecision.REQUEST_CHANGES, "Please set the map position.", false);
        assertThat(w.getStatus()).isEqualTo(WarehouseStatus.CHANGES_REQUESTED);
    }

    @ParameterizedTest
    @EnumSource(ReviewDecision.class)
    @DisplayName("every decision needs a reason on record")
    void needsANote(ReviewDecision d) {
        assertThatThrownBy(() -> decide(d, "  ok  ", false)).isInstanceOf(ValidationException.class);
        verify(warehouses, never()).lockById(anyLong());
    }

    @Test
    @DisplayName("only an approval of a waiting listing can make it live")
    void onlyOneWayToGoLive() {
        for (WarehouseStatus from : WarehouseStatus.values()) {
            for (ReviewDecision d : ReviewDecision.values()) {
                if (d.allowedFrom(from) && d.to() == WarehouseStatus.VERIFIED) {
                    assertThat(d).isEqualTo(ReviewDecision.APPROVE);
                    assertThat(from).isEqualTo(WarehouseStatus.PENDING_VERIFICATION);
                }
            }
        }
        w.setStatus(WarehouseStatus.SUSPENDED);
        assertThatThrownBy(() -> decide(ReviewDecision.APPROVE, NOTE, false))
                .hasMessageContaining("Suspended");
    }

    @Test
    @DisplayName("if the record cannot be written the decision fails with it")
    void noRecordNoDecision() {
        doThrow(new IllegalStateException("disk full")).when(audit)
                .recordWithin(anyLong(), anyString(), anyString(), anyLong(), anyMap());
        assertThatThrownBy(() -> decide(ReviewDecision.APPROVE, NOTE, false))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(notifications);
    }

    @Test
    @DisplayName("the fingerprint covers what is verified and ignores what the owner may change")
    void fingerprint() {
        String before = ListingFacts.of(w, zs);
        WarehouseZone z = zs.get(0);

        z.setPricePerSqftMonth(new BigDecimal("99"));
        z.setMinBookingDays(7);
        z.setLayoutX(new BigDecimal("12"));
        z.setStatus(ZoneStatus.INACTIVE);
        z.setLengthFt(new BigDecimal("40.00"));   // same length, different scale
        assertThat(ListingFacts.of(w, zs)).isEqualTo(before);

        z.setUsableAreaSqft(new BigDecimal("1100"));
        assertThat(ListingFacts.of(w, zs)).isNotEqualTo(before);
    }

    private WarehouseZone zone(String code, int x) {
        WarehouseZone z = new WarehouseZone();
        z.setCode(code);
        z.setName("Bay " + code);
        z.setLengthFt(new BigDecimal("40"));
        z.setWidthFt(new BigDecimal("30"));
        z.setHeightFt(new BigDecimal("20"));
        z.setUsableAreaSqft(new BigDecimal("1000"));
        z.setPricePerSqftMonth(new BigDecimal("12"));
        z.setLayoutX(BigDecimal.valueOf(x));
        z.setStatus(ZoneStatus.ACTIVE);
        return z;
    }
}
