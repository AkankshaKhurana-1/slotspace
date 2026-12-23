package dev.slotspace.repository;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.WarehouseStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WarehouseRepository
        extends JpaRepository<Warehouse, Long>, JpaSpecificationExecutor<Warehouse> {

    Optional<Warehouse> findBySlug(String slug);

    /** Live listings with photos customers cannot see yet. */
    @Query("""
           select w from Warehouse w where w.status = 'VERIFIED'
             and exists (select 1 from WarehouseMedia m where m.warehouse = w and m.approved = false)
           """)
    Page<Warehouse> findLiveWithNewPhotos(Pageable pageable);

    /** Held for the rest of the transaction, so an edit and a decision cannot interleave. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.id = :id")
    Optional<Warehouse> lockById(@Param("id") Long id);

    @Query("select w.owner.id from Warehouse w where w.id = :id")
    Optional<Long> findOwnerId(@Param("id") Long id);

    @Query("select w.id from Warehouse w where w.owner.id = :ownerId and w.status = :status order by w.id")
    List<Long> findIdsByOwnerAndStatus(@Param("ownerId") Long ownerId, @Param("status") WarehouseStatus status);

    /**
     * Names of other listings at the same address, or within roughly 30 metres.
     * A match is a question for a person, not a verdict: two honest listings can
     * share an industrial estate's gate.
     */
    @Query(value = """
           select w.name from warehouses w
           where w.id <> :id
             and ((lower(trim(w.address_line1)) = lower(trim(:address)) and w.pincode = :pincode)
               or (abs(w.latitude - cast(:lat as numeric)) < 0.0003
                   and abs(w.longitude - cast(:lng as numeric)) < 0.0003))
           order by w.name limit 5
           """, nativeQuery = true)
    List<String> findPossibleDuplicates(@Param("id") Long id, @Param("address") String address,
                                        @Param("pincode") String pincode,
                                        @Param("lat") BigDecimal lat, @Param("lng") BigDecimal lng);

    boolean existsBySlug(String slug);

    boolean existsByOwnerIdAndStatus(Long ownerId, WarehouseStatus status);

    List<Warehouse> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);

    Page<Warehouse> findByStatus(WarehouseStatus status, Pageable pageable);

    /**
     * Live listings, most promising first, so that a limit drops the hopeless
     * ones: a big enough zone free on those dates, then the city, then rating.
     */
    @Query("""
           select w from Warehouse w where w.status = 'VERIFIED'
            order by case when exists (select z.id from WarehouseZone z where z.warehouse = w and z.status = 'ACTIVE'
                                          and z.usableAreaSqft >= :area
                                          and not exists (select b.id from Booking b where b.zone = z and b.status in :holding
                                                             and b.startDate <= :to and b.endDate >= :from)) then 0 else 1 end,
                     case when lower(w.city) = lower(:city) then 0 else 1 end, w.ratingAverage desc, w.id
           """)
    List<Warehouse> findCandidates(@Param("area") BigDecimal area, @Param("from") LocalDate from, @Param("to") LocalDate to,
                                   @Param("city") String city, @Param("holding") Collection<BookingStatus> holding,
                                   Pageable limit);

    /** Every status, by the listing, where it is or who owns it. */
    @Query("""
           select w from Warehouse w join w.owner o left join OwnerProfile p on p.user = o
           where lower(w.name) like :like escape '\\' or lower(w.city) like :like escape '\\' or lower(w.locality) like :like escape '\\'
              or lower(o.fullName) like :like escape '\\' or lower(o.email) like :like escape '\\' or lower(p.companyName) like :like escape '\\'
           """)
    Page<Warehouse> searchAll(@Param("like") String like, Pageable pageable);

    long countByStatus(WarehouseStatus status);

    long countByOwnerId(Long ownerId);

    @Query("""
           select w from Warehouse w
             left join fetch w.media
           where w.id = :id
           """)
    Optional<Warehouse> findWithMedia(@Param("id") Long id);

    @Query("select distinct w.city from Warehouse w where w.status = 'VERIFIED' order by w.city")
    List<String> findListedCities();

    @Query("""
           select w.city as city, count(w) as total
           from Warehouse w
           where w.status = 'VERIFIED'
           group by w.city
           order by count(w) desc
           """)
    List<Object[]> countVerifiedByCity();
}
