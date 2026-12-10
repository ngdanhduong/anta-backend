package vn.anta.payment.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.payment.security.DevToolsGuard;
import vn.anta.payment.store.PaymentStore;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/internal")
public class PaymentInternalController {

    private final PaymentStore store;
    private final DevToolsGuard guard;

    public PaymentInternalController(PaymentStore store, DevToolsGuard guard) {
        this.store = store;
        this.guard = guard;
    }

    @GetMapping("/stats")
    public ResponseEntity<?> stats(@RequestHeader(value = DevToolsGuard.HEADER_INTERNAL_KEY, required = false) String key) {
        if (!guard.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        List<PaymentStore.PaymentIntentRecord> allPayments = store.listPaymentIntents();
        List<PaymentStore.RefundRecord> allRefunds = store.listRefunds();

        long payCount = allPayments.stream().filter(p -> "SUCCEEDED".equals(p.status())).count();
        long paidTotal = allPayments.stream().filter(p -> "SUCCEEDED".equals(p.status())).mapToLong(PaymentStore.PaymentIntentRecord::amount).sum();
        long refundedTotal = allRefunds.stream().filter(r -> "SUCCEEDED".equals(r.status())).mapToLong(PaymentStore.RefundRecord::amount).sum();
        long openRefunds = allRefunds.stream().filter(r -> !"SUCCEEDED".equals(r.status())).count();
        long latePayments = allPayments.stream().filter(p -> "NEEDS_REVIEW".equals(p.status())).count();

        return ResponseEntity.ok(Map.of(
                "payments", Map.of("count", payCount, "paid", paidTotal, "refunded", refundedTotal),
                "openRefunds", openRefunds,
                "latePaymentsToReview", latePayments
        ));
    }
}
