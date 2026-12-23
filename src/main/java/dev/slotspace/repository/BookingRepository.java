package dev.slotspace.repository;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.enums.BookingStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    Optional<Booking> findByReference(String reference);

    /** Every status change starts here, so a cancellation and a payment cannot cross. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> lockById(@Param("id") Long id);

    @Query("select b.id from Booking b where b.reference = :reference")
    Optional<Long> findIdByReference(@Param("reference") String reference);

    /** Approved, unpaid and out of time. */
    @Query("""
           select b.id from Booking b
           where b.status in ('OWNER_APPROVED', 'PAYMENT_PENDING') and b.payBy < :now
           """)
    List<Long> findLapsed(@Param("now") Instant now);

    /** Not yet paid for, with this account as the customer or the owner. */
    @Query("""
           select b.id from Booking b
           where b.status in ('REQUESTED', 'OWNER_APPROVED', 'PAYMENT_PENDING')
             and (b.customer.id = :userId or b.warehouse.owner.id = :userId)
           order by b.id
           """)
    List<Long> findUnpaidInvolving(@Param("userId") Long userId);

    /** Approved before payments were possible, so never told when to pay. */
    @Query("select b.id from Booking b where b.status in ('OWNER_APPROVED', 'PAYMENT_PENDING') and b.payBy is null")
    List<Long> findWithoutDeadline();

    @Query("select b from Booking b where b.status = 'REFUND_PENDING' order by b.cancelledAt, b.id")
    List<Booking> findAwaitingRefund();

    Page<Booking> findByCustomerIdOrderByCreatedAtDesc(Long customerId, Pageable pageable);

    Page<Booking> findByWarehouseOwnerIdOrderByCreatedAtDesc(Long ownerId, Pageable pageable);

    List<Booking> findByWarehouseOwnerIdAndStatus(Long ownerId, BookingStatus status);

    long countByWarehouseOwnerIdAndStatus(Long ownerId, BookingStatus status);

    long countByStatus(BookingStatus status);

    long countByStatusIn(Collection<BookingStatus> statuses);

    /**
     * Bookings that hold the given zone and overlap the requested dates.
     * Pessimistic write lock: two concurrent requests for the same zone
     * serialise here, and the database exclusion constraint is the backstop.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
           select b from Booking b
           where b.zone.id = :zoneId
             and b.status in :holding
             and b.startDate <= :end
             and b.endDate >= :start
           """)
    List<Booking> lockConflicting(@Param("zoneId") Long zoneId,
                                  @Param("start") LocalDate start,
                                  @Param("end") LocalDate end,
                                  @Param("holding") Collection<BookingStatus> holding);

    /** Read-only overlap check used by search and availability calendars. */
    @Query("""
           select b from Booking b
           where b.zone.id in :zoneIds
             and b.status in :holding
             and b.startDate <= :end
             and b.endDate >= :start
           """)
    List<Booking> findConflictingForZones(@Param("zoneIds") Collection<Long> zoneIds,
                                          @Param("start") LocalDate start,
                                          @Param("end") LocalDate end,
                                          @Param("holding") Collection<BookingStatus> holding);

    @Query("""
           select coalesce(sum(b.priceTotal), 0) from Booking b
           where b.warehouse.owner.id = :ownerId and b.status in :statuses
           """)
    BigDecimal revenueForOwner(@Param("ownerId") Long ownerId,
                               @Param("statuses") Collection<BookingStatus> statuses);

    @Query("select coalesce(sum(b.priceTotal), 0) from Booking b where b.status in :statuses")
    BigDecimal platformRevenue(@Param("statuses") Collection<BookingStatus> statuses);

    @Query("""
           select coalesce(sum(b.areaSqft), 0) from Booking b
           where b.warehouse.id = :warehouseId
             and b.status in :holding
             and b.startDate <= :today and b.endDate >= :today
           """)
    BigDecimal occupiedAreaOn(@Param("warehouseId") Long warehouseId,
                              @Param("today") LocalDate today,
                              @Param("holding") Collection<BookingStatus> holding);

    boolean existsByCustomerIdAndWarehouseIdAndStatus(Long customerId, Long warehouseId, BookingStatus status);

    @Query("select b.id from Booking b where b.status = 'CONFIRMED' and b.endDate < :today")
    List<Long> findDueForCompletion(@Param("today") LocalDate today);

    @Query("""
           select function('to_char', b.createdAt, 'YYYY-MM') as bucket, count(b), coalesce(sum(b.priceTotal),0)
           from Booking b
           where b.warehouse.owner.id = :ownerId
           group by function('to_char', b.createdAt, 'YYYY-MM')
           order by 1
           """)
    List<Object[]> monthlyTrendForOwner(@Param("ownerId") Long ownerId);

    @Query("""
           select function('to_char', b.createdAt, 'YYYY-MM') as bucket, count(b), coalesce(sum(b.priceTotal),0)
           from Booking b
           group by function('to_char', b.createdAt, 'YYYY-MM')
           order by 1
           """)
    List<Object[]> monthlyTrendPlatform();

    Page<Booking> findByStatus(BookingStatus status, Pageable pageable);

    @Query("""
           select coalesce(sum(b.priceTotal), 0) from Booking b
           where b.warehouse.owner.id = :ownerId and b.status in :statuses
           """)
    BigDecimal sumPriceForOwner(@Param("ownerId") Long ownerId,
                                @Param("statuses") Collection<BookingStatus> statuses);

    /** The largest area any live booking holds in a zone, for shrink checks. */
    @Query("""
           select max(b.areaSqft) from Booking b
           where b.zone.id = :zoneId and b.status in :statuses and b.endDate >= current_date
           """)
    BigDecimal largestHeldArea(@Param("zoneId") Long zoneId,
                               @Param("statuses") Collection<BookingStatus> statuses);

    /** How many live bookings still hold a zone, for delete checks. */
    @Query("""
           select count(b) from Booking b
           where b.zone.id = :zoneId and b.status in :statuses and b.endDate >= current_date
           """)
    long countHoldingForZone(@Param("zoneId") Long zoneId,
                             @Param("statuses") Collection<BookingStatus> statuses);

    /** Bookings that still hold any zone of a warehouse, today or later. */
    @Query("""
           select count(b) from Booking b
           where b.warehouse.id = :warehouseId and b.status in :statuses and b.endDate >= current_date
           """)
    long countLiveForWarehouse(@Param("warehouseId") Long warehouseId,
                               @Param("statuses") Collection<BookingStatus> statuses);
}
