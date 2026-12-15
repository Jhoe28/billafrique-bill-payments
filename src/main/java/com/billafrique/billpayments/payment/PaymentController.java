package com.billafrique.billpayments.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    /**
     * Endpoint 1: pay a bill.
     * 201 Created  = the payment reached a final state (SUCCESSFUL or FAILED);
     * 202 Accepted = still being resolved (PENDING / UNKNOWN), so poll the status endpoint.
     */
    @PostMapping
    public ResponseEntity<PaymentResponse> pay(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String idempotencyKey,
            @Valid @RequestBody PayBillRequest request) {
        PaymentService.PayResult result = paymentService.pay(idempotencyKey, request);
        Payment p = result.payment();
        HttpStatus httpStatus = p.getStatus().isFinal() ? HttpStatus.CREATED : HttpStatus.ACCEPTED;
        return ResponseEntity.status(httpStatus)
                .location(URI.create("/api/v1/payments/" + p.getId()))
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(PaymentResponse.from(p));
    }

    /** Endpoint 2: check the status of a payment. */
    @GetMapping("/{paymentId}")
    public PaymentResponse getPayment(@PathVariable String paymentId) {
        return PaymentResponse.from(paymentService.getPayment(paymentId));
    }
}
