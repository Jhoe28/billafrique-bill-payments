package com.billafrique.billpayments.payment;

import com.billafrique.billpayments.biller.BillerClient;
import com.billafrique.billpayments.biller.BillerResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Orchestrates a bill payment. Deliberately NOT @Transactional: it calls the biller over HTTP
 * between two short DB transactions (see {@link PaymentStateManager}).
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository payments;
    private final PaymentStateManager stateManager;
    private final BillerClient billerClient;

    public PaymentService(PaymentRepository payments, PaymentStateManager stateManager, BillerClient billerClient) {
        this.payments = payments;
        this.stateManager = stateManager;
        this.billerClient = billerClient;
    }

    public record PayResult(Payment payment, boolean replayed) {}

    public PayResult pay(String idempotencyKey, PayBillRequest request) {
        // 1. Same Idempotency-Key seen before? Return the original payment instead of charging again.
        Optional<Payment> existing = payments.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), idempotencyKey, request);
        }

        // 2. Debit the wallet and record the payment (one DB transaction).
        Payment payment;
        try {
            payment = stateManager.createAndDebit(idempotencyKey, request);
        } catch (DataIntegrityViolationException e) {
            // Two identical requests raced each other: the unique constraint let only one through.
            Payment winner = payments.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> e);
            return replay(winner, idempotencyKey, request);
        }

        // 3. Call the biller (no DB transaction open while we wait).
        BillerResponse response = billerClient.pay(payment.getRequestRef(), payment.getBillerCode(),
                payment.getCustomerId(), payment.getAmount());

        // 4. Record the outcome (second DB transaction).
        try {
            payment = stateManager.applyBillerResponse(payment.getId(), response, false);
        } catch (ObjectOptimisticLockingFailureException e) {
            // The reconciler updated it at the same moment; its version wins. Just return the latest state.
            log.info("Payment {} was updated concurrently; returning latest state", payment.getId());
            payment = getPayment(payment.getId());
        }
        return new PayResult(payment, false);
    }

    public Payment getPayment(String paymentId) {
        return payments.findById(paymentId).orElseThrow(() -> new PaymentNotFoundException(paymentId));
    }

    private PayResult replay(Payment existing, String idempotencyKey, PayBillRequest request) {
        boolean sameRequest = existing.getWalletId().equals(request.walletId())
                && existing.getBillerCode().equals(request.billerCode())
                && existing.getCustomerId().equals(request.customerId())
                && existing.getAmount().compareTo(request.amount()) == 0;
        if (!sameRequest) {
            throw new IdempotencyKeyReuseException(idempotencyKey);
        }
        log.info("Idempotent replay for key {} -> payment {}", idempotencyKey, existing.getId());
        return new PayResult(existing, true);
    }
}
