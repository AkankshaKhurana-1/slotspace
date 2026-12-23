package dev.slotspace.repository;

import dev.slotspace.domain.Payment;
import dev.slotspace.domain.enums.PaymentStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByProviderOrderId(String providerOrderId);

    Optional<Payment> findByProviderPaymentId(String providerPaymentId);

    List<Payment> findByBookingIdOrderByCreatedAtDesc(Long bookingId);

    Page<Payment> findByBookingCustomerIdOrderByCreatedAtDesc(Long customerId, Pageable pageable);

    Optional<Payment> findFirstByBookingIdAndStatusOrderByCreatedAtDesc(Long bookingId, PaymentStatus status);
}
