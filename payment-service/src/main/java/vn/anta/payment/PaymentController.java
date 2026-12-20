package vn.anta.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.payment.client.MeshClients;
import vn.anta.payment.security.DevToolsGuard;
import vn.anta.payment.store.PaymentStore;

import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class PaymentController {

    @Value("${server.port:8084}")
    private int port;

    @Value("${spring.application.name:PAYMENT-SERVICE}")
    private String serviceName;

    @Value("${anta.demo-payment.enabled:true}")
    private boolean demoPaymentEnabled;

    private final PaymentStore store;
    private final MeshClients mesh;
    private final DevToolsGuard devTools;

    public PaymentController(PaymentStore store, MeshClients mesh, DevToolsGuard devTools) {
        this.store = store;
        this.mesh = mesh;
        this.devTools = devTools;
    }

    @GetMapping("/payments/instance-info")
    public Map<String, Object> getInstanceInfo() {
        return Map.of(
                "serviceName", serviceName,
                "port", port,
                "instanceId", serviceName + ":" + port,
                "status", "UP"
        );
    }

    @PostMapping("/payment-intents")
    public ResponseEntity<Map<String, Object>> createPaymentIntent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return PaymentStore.unauthorized();
        String bookingId = req != null ? Objects.toString(req.get("bookingId"), "").trim() : "";
        if (bookingId.isEmpty()) {
            return PaymentStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu mã đơn đặt sân (bookingId)");
        }

        Map<String, Object> booking = mesh.fetchBooking(bookingId);
        if (booking == null) return PaymentStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn đặt sân");
        if (!user.id().equals(Objects.toString(booking.get("userId"), ""))) {
            return PaymentStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền thanh toán cho đơn đặt sân này");
        }
        if (!"PENDING_PAYMENT".equals(Objects.toString(booking.get("status"), ""))) {
            return PaymentStore.error(HttpStatus.CONFLICT, "INVALID_STATUS", "Đơn đặt sân không ở trạng thái chờ thanh toán");
        }

        long amount = PaymentStore.longVal(booking.get("amount"), 0L);
        String intentId = "pi-" + UUID.randomUUID();
        store.savePaymentIntent(new PaymentStore.PaymentIntentRecord(intentId, bookingId, user.id(), amount, "CREATED", null, Instant.now()));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", intentId);
        data.put("status", "CREATED");
        data.put("amount", amount);
        data.put("checkoutUrl", null);
        data.put("sandbox", devTools.isEnabled() || demoPaymentEnabled);
        return ResponseEntity.ok(Map.of("data", data));
    }

    @PostMapping("/payment-intents/{intentId}/demo-pay")
    public ResponseEntity<Map<String, Object>> settleDemoPayment(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String intentId
    ) {
        if (!demoPaymentEnabled) {
            return PaymentStore.error(HttpStatus.NOT_FOUND, "DEMO_PAYMENT_DISABLED", "Thanh toán demo đã bị tắt trên môi trường này");
        }
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return PaymentStore.unauthorized();

        PaymentStore.PaymentIntentRecord intent = store.findPaymentIntent(intentId);
        if (intent == null) return PaymentStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy giao dịch thanh toán");
        if (!intent.userId().equals(user.id()) && !user.admin()) {
            return PaymentStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền xác nhận giao dịch này");
        }
        if ("SUCCEEDED".equals(intent.status())) {
            return PaymentStore.error(HttpStatus.CONFLICT, "ALREADY_PAID", "Giao dịch này đã được thanh toán");
        }

        Map<String, Object> booking = mesh.fetchBooking(intent.bookingId());
        if (booking == null || !"PENDING_PAYMENT".equals(Objects.toString(booking.get("status"), ""))) {
            return PaymentStore.error(HttpStatus.CONFLICT, "INVALID_STATUS", "Đơn đặt sân không còn ở trạng thái chờ thanh toán");
        }

        store.savePaymentIntent(new PaymentStore.PaymentIntentRecord(
                intent.id(), intent.bookingId(), intent.userId(), intent.amount(), "SUCCEEDED", intent.refundStatus(), Instant.now()
        ));
        mesh.updateBookingStatus(intent.bookingId(), "CONFIRMED", "Thanh toán demo thành công");
        return ResponseEntity.ok(Map.of("data", Map.of(
                "outcome", "SUCCEEDED",
                "bookingId", intent.bookingId(),
                "amount", intent.amount()
        )));
    }

    @PostMapping("/dev/payment-intents/{intentId}/pay")
    public ResponseEntity<Map<String, Object>> settleSandboxPayment(
            @RequestHeader(value = DevToolsGuard.HEADER_DEV_KEY, required = false) String devKey,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String intentId
    ) {
        ResponseEntity<Map<String, Object>> denied = devTools.checkDevAccess(devKey);
        if (denied != null) return denied;
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return PaymentStore.unauthorized();

        PaymentStore.PaymentIntentRecord intent = store.findPaymentIntent(intentId);
        if (intent == null) return PaymentStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy giao dịch thanh toán");
        if (!intent.userId().equals(user.id()) && !user.admin()) {
            return PaymentStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền xác nhận giao dịch này");
        }
        if ("SUCCEEDED".equals(intent.status())) {
            return PaymentStore.error(HttpStatus.CONFLICT, "ALREADY_PAID", "Giao dịch này đã được thanh toán");
        }

        Map<String, Object> booking = mesh.fetchBooking(intent.bookingId());
        if (booking == null || !"PENDING_PAYMENT".equals(Objects.toString(booking.get("status"), ""))) {
            return PaymentStore.error(HttpStatus.CONFLICT, "INVALID_STATUS", "Đơn đặt sân không còn ở trạng thái chờ thanh toán");
        }

        store.savePaymentIntent(new PaymentStore.PaymentIntentRecord(
                intent.id(), intent.bookingId(), intent.userId(), intent.amount(), "SUCCEEDED", intent.refundStatus(), Instant.now()
        ));
        mesh.updateBookingStatus(intent.bookingId(), "CONFIRMED", "Thanh toán sandbox thành công");
        return ResponseEntity.ok(Map.of("data", Map.of("outcome", "SUCCEEDED")));
    }

    @PostMapping("/payments/intents")
    public ResponseEntity<Map<String, Object>> labCreatePaymentIntent(
            @RequestHeader(value = DevToolsGuard.HEADER_DEV_KEY, required = false) String devKey,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        ResponseEntity<Map<String, Object>> denied = devTools.checkDevAccess(devKey);
        if (denied != null) return denied;
        if (mesh.resolveUser(auth) == null) return PaymentStore.unauthorized();
        String bookingId = (req != null && req.containsKey("bookingId")) ? Objects.toString(req.get("bookingId")) : "BK-SAMPLE";
        long amount = (req != null && req.get("amount") instanceof Number n) ? n.longValue() : 120000L;
        return ResponseEntity.ok(Map.of(
                "paymentIntentId", "PI-" + UUID.randomUUID(),
                "bookingId", bookingId, "amount", amount, "currency", "VND",
                "status", "SUCCEEDED", "provider", "Sandbox-AntaPay", "processedByPort", port
        ));
    }

    // ---- Admin Payment & Refund Management ----

    @GetMapping("/admin/payment-intents")
    public ResponseEntity<Map<String, Object>> adminPayments(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam(required = false) String status
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return PaymentStore.unauthorized();
        if (!admin.admin()) return PaymentStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");

        List<PaymentStore.PaymentIntentRecord> list = store.listPaymentIntents().stream()
                .filter(p -> status == null || status.isBlank() || status.equalsIgnoreCase(p.status()))
                .toList();
        Map<String, Map<String, Object>> users = mesh.batchUsers(list.stream().map(PaymentStore.PaymentIntentRecord::userId).distinct().toList());

        List<Map<String, Object>> rows = list.stream().map(p -> {
            Map<String, Object> u = users.get(p.userId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", p.id());
            row.put("order_code", p.bookingId());
            row.put("identifier", u != null ? Objects.toString(u.get("identifier"), p.userId()) : p.userId());
            row.put("provider", "sandbox");
            row.put("target", "BOOKING");
            row.put("amount", p.amount());
            row.put("status", p.status());
            row.put("refund_status", p.refundStatus());
            row.put("updated_at", p.updatedAt().toString());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("data", rows));
    }

    @PostMapping("/admin/payment-intents/{id}/refund")
    public ResponseEntity<Map<String, Object>> adminRefundIntent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return PaymentStore.unauthorized();
        if (!admin.admin()) return PaymentStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");

        PaymentStore.PaymentIntentRecord pi = store.findPaymentIntent(id);
        if (pi == null) return PaymentStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy giao dịch");
        String refundId = "rf-" + UUID.randomUUID().toString().substring(0, 8);
        store.savePaymentIntent(new PaymentStore.PaymentIntentRecord(pi.id(), pi.bookingId(), pi.userId(), pi.amount(), pi.status(), "MANUAL_REVIEW", Instant.now()));
        store.saveRefund(new PaymentStore.RefundRecord(refundId, pi.bookingId(), "sandbox", pi.amount(), 100, "Admin khởi tạo hoàn tiền", "MANUAL_REVIEW", null, Instant.now()));
        mesh.recordAudit(admin.id(), "payment.refund", "payment_intent", id, Map.of("refundId", refundId));
        return ResponseEntity.ok(Map.of("data", Map.of("refundId", refundId)));
    }

    @GetMapping("/admin/refunds")
    public ResponseEntity<Map<String, Object>> adminRefunds(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam(required = false) String status
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return PaymentStore.unauthorized();
        if (!admin.admin()) return PaymentStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");

        List<Map<String, Object>> rows = store.listRefunds().stream()
                .filter(r -> status == null || status.isBlank() || status.equalsIgnoreCase(r.status()))
                .map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", r.id());
                    m.put("order_code", r.orderCode());
                    m.put("provider", r.provider());
                    m.put("amount", r.amount());
                    m.put("percent", r.percent());
                    m.put("reason", r.reason());
                    m.put("status", r.status());
                    m.put("provider_ref", r.providerRef());
                    m.put("created_at", r.createdAt().toString());
                    return m;
                }).toList();
        return ResponseEntity.ok(Map.of("data", rows));
    }

    @PostMapping("/admin/refunds/{id}/resolve")
    public ResponseEntity<Map<String, Object>> resolveRefund(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id,
            @RequestBody Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return PaymentStore.unauthorized();
        if (!admin.admin()) return PaymentStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");

        PaymentStore.RefundRecord rf = store.findRefund(id);
        if (rf == null) return PaymentStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy yêu cầu hoàn tiền");
        String outcome = Objects.toString(req.get("outcome"), "SUCCEEDED");
        String providerRef = req.get("providerRef") != null ? Objects.toString(req.get("providerRef")) : rf.providerRef();
        store.saveRefund(new PaymentStore.RefundRecord(rf.id(), rf.orderCode(), rf.provider(), rf.amount(), rf.percent(), rf.reason(), outcome, providerRef, rf.createdAt()));
        mesh.recordAudit(admin.id(), "refund.resolve", "refund", id, Map.of("outcome", outcome));
        return ResponseEntity.ok(Map.of("data", Map.of("status", outcome)));
    }
}
