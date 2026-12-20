package vn.anta.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.payment.client.MeshClients;
import vn.anta.payment.security.DevToolsGuard;
import vn.anta.payment.store.PaymentStore;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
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

    @Value("${anta.public-gateway-url:https://anta-api.wittysand-bcfaec03.eastasia.azurecontainerapps.io}")
    private String publicGatewayUrl;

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
        String checkoutUrl = null;
        if (demoPaymentEnabled && publicGatewayUrl != null && !publicGatewayUrl.isBlank()) {
            String base = publicGatewayUrl.trim().replaceAll("/+$", "");
            String sig = signCheckout(intentId, bookingId, amount);
            checkoutUrl = base + "/api/v1/payment-intents/" + intentId + "/demo-checkout?sig=" + sig;
        }
        data.put("checkoutUrl", checkoutUrl);
        data.put("sandbox", devTools.isEnabled() || demoPaymentEnabled);
        return ResponseEntity.ok(Map.of("data", data));
    }

    @GetMapping(value = "/payment-intents/{intentId}/demo-checkout", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> renderDemoCheckoutPage(
            @PathVariable String intentId,
            @RequestParam(value = "sig", required = false) String sig
    ) {
        if (!demoPaymentEnabled) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                    .body(errorHtml("Thanh toán demo đã tắt", "Chức năng thanh toán demo hiện không khả dụng trên máy chủ này."));
        }
        PaymentStore.PaymentIntentRecord intent = store.findPaymentIntent(intentId);
        if (intent == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                    .body(errorHtml("Không tìm thấy giao dịch", "Giao dịch thanh toán không tồn tại hoặc đã hết hạn."));
        }
        if (!verifyCheckoutSig(intent, sig)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                    .body(errorHtml("Liên kết không hợp lệ", "Chữ ký xác thực của liên kết thanh toán không đúng."));
        }

        Map<String, Object> booking = mesh.fetchBooking(intent.bookingId());
        String bookingStatus = booking != null ? Objects.toString(booking.get("status"), "") : "";
        boolean alreadyPaid = "SUCCEEDED".equals(intent.status()) || "CONFIRMED".equals(bookingStatus);
        boolean payable = !alreadyPaid && "PENDING_PAYMENT".equals(bookingStatus);

        String amountText = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(intent.amount()) + " ₫";
        String shortOrder = escapeHtml(intent.bookingId());
        String safeIntentId = escapeHtml(intent.id());
        String safeSig = escapeHtml(sig != null ? sig.trim() : "");

        String stateBlock;
        if (alreadyPaid) {
            stateBlock = """
                    <div class="banner ok">✅ Giao dịch này đã thanh toán demo thành công! Bạn có thể quay lại ứng dụng Anta Sports.</div>
                    """;
        } else if (!payable) {
            stateBlock = """
                    <div class="banner warn">⚠️ Đơn đặt sân không còn ở trạng thái chờ thanh toán (trạng thái hiện tại: %s).</div>
                    """.formatted(escapeHtml(bookingStatus.isEmpty() ? "KHÔNG XÁC ĐỊNH" : bookingStatus));
        } else {
            stateBlock = """
                    <div id="statusBox" class="banner info">Chế độ thanh toán Demo: không trừ tiền thật. Bấm nút bên dưới để xác nhận đơn đặt sân ngay.</div>
                    <button id="payBtn" class="btn-primary" onclick="confirmDemoPay()">Xác nhận thanh toán demo (%s)</button>
                    """.formatted(escapeHtml(amountText));
        }

        String html = """
                <!doctype html>
                <html lang="vi">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>Thanh toán Demo — Anta Sports</title>
                  <style>
                    * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; }
                    body { margin: 0; background: #f1f5f9; color: #0f172a; min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 18px; }
                    .card { width: 100%%; max-width: 420px; background: #ffffff; border-radius: 20px; box-shadow: 0 12px 32px rgba(15,23,42,0.10); overflow: hidden; }
                    .head { background: linear-gradient(135deg, #0d9488, #059669); color: #fff; padding: 22px 20px; }
                    .badge { display: inline-block; background: rgba(255,255,255,0.2); padding: 4px 10px; border-radius: 999px; font-size: 12px; font-weight: 700; letter-spacing: 0.4px; }
                    .head h1 { margin: 10px 0 4px; font-size: 21px; }
                    .head p { margin: 0; font-size: 13px; opacity: 0.92; }
                    .body { padding: 20px; }
                    .row { display: flex; justify-content: space-between; align-items: center; padding: 10px 0; border-bottom: 1px solid #e2e8f0; font-size: 14px; }
                    .row:last-of-type { border-bottom: none; }
                    .lbl { color: #64748b; }
                    .val { font-weight: 700; color: #0f172a; text-align: right; }
                    .amount { font-size: 22px; color: #059669; }
                    .banner { margin: 16px 0; padding: 12px 14px; border-radius: 12px; font-size: 13.5px; line-height: 1.45; }
                    .banner.info { background: #ecfdf5; color: #065f46; border: 1px solid #a7f3d0; }
                    .banner.ok { background: #dcfce7; color: #166534; border: 1px solid #86efac; font-weight: 600; }
                    .banner.warn { background: #fef3c7; color: #92400e; border: 1px solid #fde68a; }
                    .banner.err { background: #fee2e2; color: #991b1b; border: 1px solid #fecaca; }
                    .btn-primary { width: 100%%; border: none; border-radius: 14px; padding: 15px 16px; background: #059669; color: #fff; font-size: 16px; font-weight: 700; cursor: pointer; }
                    .btn-primary:disabled { opacity: 0.6; cursor: not-allowed; }
                    .hint { margin-top: 14px; text-align: center; font-size: 12.5px; color: #64748b; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <div class="head">
                      <span class="badge">ANTA PAY · DEMO MODE</span>
                      <h1>Cổng thanh toán demo</h1>
                      <p>Xác nhận giao dịch đặt sân thể thao trực tuyến</p>
                    </div>
                    <div class="body">
                      <div class="row"><span class="lbl">Mã đơn đặt sân</span><span class="val">%s</span></div>
                      <div class="row"><span class="lbl">Mã giao dịch</span><span class="val">%s</span></div>
                      <div class="row"><span class="lbl">Phương thức</span><span class="val">Thanh toán Demo</span></div>
                      <div class="row"><span class="lbl">Tổng thanh toán</span><span class="val amount">%s</span></div>
                      %s
                      <div class="hint">Sau khi xác nhận thành công, hãy quay lại ứng dụng Anta Sports — trạng thái đơn sẽ tự động cập nhật.</div>
                    </div>
                  </div>
                  <script>
                    async function confirmDemoPay() {
                      const btn = document.getElementById('payBtn');
                      const box = document.getElementById('statusBox');
                      if (!btn) return;
                      btn.disabled = true;
                      btn.textContent = 'Đang xử lý thanh toán demo...';
                      try {
                        const res = await fetch('/api/v1/payment-intents/%s/demo-checkout/confirm?sig=%s', { method: 'POST' });
                        const json = await res.json().catch(() => ({}));
                        if (res.ok && json.data && json.data.outcome === 'SUCCEEDED') {
                          box.className = 'banner ok';
                          box.textContent = '✅ Thanh toán demo thành công! Đơn ' + '%s' + ' đã được xác nhận. Hãy quay lại ứng dụng Anta Sports.';
                          btn.textContent = 'Đã thanh toán thành công';
                        } else {
                          const msg = (json.error && json.error.message) ? json.error.message : ('HTTP ' + res.status);
                          box.className = 'banner err';
                          box.textContent = '❌ Không thể xác nhận: ' + msg;
                          btn.disabled = false;
                          btn.textContent = 'Thử thanh toán lại';
                        }
                      } catch (e) {
                        box.className = 'banner err';
                        box.textContent = '❌ Lỗi kết nối máy chủ: ' + e.message;
                        btn.disabled = false;
                        btn.textContent = 'Thử thanh toán lại';
                      }
                    }
                  </script>
                </body>
                </html>
                """.formatted(shortOrder, safeIntentId, escapeHtml(amountText), stateBlock, safeIntentId, safeSig, shortOrder);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .body(html);
    }

    @PostMapping("/payment-intents/{intentId}/demo-checkout/confirm")
    public ResponseEntity<Map<String, Object>> confirmDemoCheckout(
            @PathVariable String intentId,
            @RequestParam(value = "sig", required = false) String sig
    ) {
        if (!demoPaymentEnabled) {
            return PaymentStore.error(HttpStatus.NOT_FOUND, "DEMO_PAYMENT_DISABLED", "Thanh toán demo đã bị tắt trên môi trường này");
        }
        PaymentStore.PaymentIntentRecord intent = store.findPaymentIntent(intentId);
        if (intent == null) return PaymentStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy giao dịch thanh toán");
        if (!verifyCheckoutSig(intent, sig)) {
            return PaymentStore.error(HttpStatus.FORBIDDEN, "INVALID_SIGNATURE", "Chữ ký xác thực không hợp lệ");
        }
        if ("SUCCEEDED".equals(intent.status())) {
            return ResponseEntity.ok(Map.of("data", Map.of(
                    "outcome", "SUCCEEDED",
                    "bookingId", intent.bookingId(),
                    "amount", intent.amount()
            )));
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

    private String signCheckout(String intentId, String bookingId, long amount) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            String key = devTools.internalKey().isEmpty() ? "anta-demo-checkout-fallback" : devTools.internalKey();
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String payload = intentId + "|" + bookingId + "|" + amount;
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot sign demo checkout URL", ex);
        }
    }

    private boolean verifyCheckoutSig(PaymentStore.PaymentIntentRecord intent, String providedSig) {
        if (providedSig == null || providedSig.isBlank()) return false;
        String expected = signCheckout(intent.id(), intent.bookingId(), intent.amount());
        return DevToolsGuard.constantTimeEquals(expected, providedSig.trim());
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String errorHtml(String title, String message) {
        return "<!doctype html><html lang=\"vi\"><head><meta charset=\"UTF-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>"
                + escapeHtml(title) + "</title></head><body style=\"font-family:sans-serif;padding:24px;background:#f8fafc;color:#0f172a\"><h2>"
                + escapeHtml(title) + "</h2><p>" + escapeHtml(message) + "</p></body></html>";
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
