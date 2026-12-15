package com.billafrique.billpayments.payment;

import com.billafrique.billpayments.biller.BillerClient;
import com.billafrique.billpayments.biller.BillerOutcome;
import com.billafrique.billpayments.biller.BillerResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;

/**
 * Finds payments whose outcome isn't final yet (PENDING, UNKNOWN, or PROCESSING for too long)
 * and asks the biller what actually happened.
 */
@Component
public class PaymentReconciler {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciler.class);
    private static final EnumSet<PaymentStatus> ACTIVE =
            EnumSet.of(PaymentStatus.PROCESSING, PaymentStatus.PENDING, PaymentStatus.UNKNOWN);

    private final PaymentRepository payments;
    private final PaymentStateManager stateManager;
    private final BillerClient billerClient;
    private final ReconcilerProperties props;

    public PaymentReconciler(PaymentRepository payments, PaymentStateManager stateManager,
                             BillerClient billerClient, ReconcilerProperties props) {
        this.payments = payments;
        this.stateManager = stateManager;
        this.billerClient = billerClient;
        this.props = props;
    }

    /** @return how many payments were checked */
    public int reconcileDuePayments() {
        List<Payment> due = payments.findByStatusInAndNextCheckAtLessThanEqualOrderByNextCheckAtAsc(
                ACTIVE, Instant.now(), PageRequest.of(0, props.batchSize()));
        for (Payment p : due) {
            try {
                reconcile(p);
            } catch (Exception e) {
                // One bad payment must not stop the rest; it stays due and is retried next run.
                log.warn("Reconcile failed for payment {}: {}", p.getId(), e.toString());
            }
        }
        return due.size();
    }

    void reconcile(Payment p) {
        BillerResponse response = billerClient.getStatus(p.getRequestRef());

        if (response.outcome() == BillerOutcome.NOT_FOUND) {
            // The biller has no record, so our original call never landed. Re-send it with the SAME
            // requestRef: if it did land in the meantime, the biller answers 409 instead of charging twice.
            log.info("Payment {} unknown to biller; re-submitting with requestRef {}", p.getId(), p.getRequestRef());
            response = billerClient.pay(p.getRequestRef(), p.getBillerCode(), p.getCustomerId(), p.getAmount());
        }

        stateManager.applyBillerResponse(p.getId(), response, true);
    }
}
