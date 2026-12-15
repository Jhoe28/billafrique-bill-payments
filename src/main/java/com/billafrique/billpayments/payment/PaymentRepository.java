package com.billafrique.billpayments.payment;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, String> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    /** Payments the reconciler should look at now, oldest-due first. */
    List<Payment> findByStatusInAndNextCheckAtLessThanEqualOrderByNextCheckAtAsc(
            Collection<PaymentStatus> statuses, Instant now, Pageable page);
}
