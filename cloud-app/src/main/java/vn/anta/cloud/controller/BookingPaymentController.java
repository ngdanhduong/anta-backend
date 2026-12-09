package vn.anta.cloud.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.cloud.security.DevToolsGuard;
import vn.anta.cloud.store.AntaStore;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class BookingPaymentController {

    private final AntaStore store;
    private final DevToolsGuard devTools;

    public BookingPaymentController(AntaStore store, DevToolsGuard devTools) {
        this.store = store;
        this.devTools = devTools;
    }

    @PostMapping("/booking-holds")
    public ResponseEntity<Map<String, Object>> createHold(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        AntaStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AntaStore.unauthorized();
        if (req == null) {
            return AntaStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu thông tin giữ chỗ");
        }
        String yardId = Objects.toString(req.get("yardId"), "").trim();
        if (yardId.isEmpty()) {
            return AntaStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu mã sân (yardId)");
        }
        Map<String, Object> yard = store.findYard(yardId);
        if (yard == null) {
            return AntaStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy sân");
        }
        Instant startsAt;
        Instant endsAt;
        try {
            startsAt = Instant.parse(Objects.toString(req.get("startsAt"), ""));
            endsAt = Instant.parse(Objects.toString(req.get("endsAt"), ""));
        } catch (DateTimeParseException ex) {
            return AntaStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Định dạng thời gian không hợp lệ");
        }
        Instant now = Instant.now();
        if (!endsAt.isAfter(startsAt) || !endsAt.isAfter(now) || Duration.between(startsAt, endsAt).toHours() > 24) {
            return AntaStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Khung giờ đặt sân không hợp lệ");
        }

        String branchId = Optional.ofNullable(store.findBranchByYard(yardId))
                .map(b -> Objects.toString(b.get("id"), "branch-default"))
                .orElse("branch-default");
        long hourlyPrice = AntaStore.longVal(yard.get("hourly_price"), 150000L);
        long minutes = Duration.between(startsAt, endsAt).toMinutes();
        long hours = Math.max(1, (minutes + 59) / 60);
        long total = hourlyPrice * hours;

        String holdId = "hold-" + UUID.randomUUID();
        Instant expiresAt = now.plus(10, ChronoUnit.MINUTES);
        boolean saved = store.trySaveHold(
                new AntaStore.HoldRecord(holdId, user.id(), yardId, branchId, startsAt, endsAt, total, expiresAt),
                now
        );
        if (!saved) {
            return AntaStore.error(HttpStatus.CONFLICT, "SLOT_TAKEN", "Khung giờ này đã có người đặt hoặc giữ chỗ");
        }

        return ResponseEntity.ok(Map.of("data", Map.of(
                "holdId", holdId,
                "expiresAt", expiresAt.toString(),
                "quote", Map.of("total", total)
        )));
    }

    @PostMapping("/bookings")
    public ResponseEntity<Map<String, Object>> createBooking(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        AntaStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AntaStore.unauthorized();
        String holdId = req != null ? Objects.toString(req.get("holdId"), "").trim() : "";
        if (holdId.isEmpty()) {
            return AntaStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu mã giữ sân (holdId)");
        }

        AntaStore.HoldConsumeResult result = store.createBookingFromHold(holdId, user.id(), hold -> {
            Map<String, Object> branch = store.findBranch(hold.branchId());
            Map<String, Object> yard = store.findYard(hold.yardId());
            String branchName = branch != null ? Objects.toString(branch.get("name"), "Sân thể thao Anta") : "Sân thể thao Anta";
            String branchAddress = branch != null ? Objects.toString(branch.get("address"), "") : "";
            String branchTimezone = branch != null ? Objects.toString(branch.get("timezone"), "Asia/Ho_Chi_Minh") : "Asia/Ho_Chi_Minh";
            String branchImage = null;
            if (branch != null && branch.get("images") instanceof List<?> imgs && !imgs.isEmpty()) {
                branchImage = Objects.toString(imgs.get(0), null);
            }
            String yardName = yard != null ? Objects.toString(yard.get("name"), "Sân 1") : "Sân 1";
            String sportName = yard != null ? store.sportName(Objects.toString(yard.get("sport_id"), "")) : "Thể thao";
            long hourlyPrice = yard != null ? AntaStore.longVal(yard.get("hourly_price"), 150000L) : 150000L;

            String bookingId = "ANTA-BK-" + UUID.randomUUID().toString().substring(0, 8);
            Instant now = Instant.now();
            Instant payExpires = now.plus(15, ChronoUnit.MINUTES);
            return new AntaStore.BookingRecord(
                    bookingId, user.id(), hold.branchId(), hold.yardId(),
                    branchName, branchAddress, branchImage, yardName, sportName, branchTimezone,
                    hold.startsAt(), hold.endsAt(), hourlyPrice, hold.total(),
                    "PENDING_PAYMENT", "APP", now, payExpires, null,
                    List.of(new AntaStore.BookingStatusEvent(now, null, "PENDING_PAYMENT", "Tạo đơn từ app Anta"))
            );
        });

        return switch (result.status()) {
            case NOT_FOUND -> AntaStore.error(HttpStatus.NOT_FOUND, "HOLD_NOT_FOUND", "Phiên giữ sân không tồn tại hoặc đã hết hạn");
            case FORBIDDEN -> AntaStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền sử dụng phiên giữ sân này");
            case CONFLICT -> AntaStore.error(HttpStatus.CONFLICT, "SLOT_TAKEN", "Khung giờ này đã có người đặt hoặc bị khóa");
            case OK -> ResponseEntity.ok(Map.of("data", result.booking().toApiMap()));
        };
    }

    @GetMapping({"/users/me/bookings", "/user/me/bookings"})
    public ResponseEntity<Map<String, Object>> myBookings(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        AntaStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AntaStore.unauthorized();
        List<Map<String, Object>> items = store.listBookingsByUser(user.id()).stream()
                .map(AntaStore.BookingRecord::toApiMap)
                .toList();
        return ResponseEntity.ok(Map.of("data", Map.of("items", items)));
    }

    @GetMapping("/bookings/{id}")
    public ResponseEntity<Map<String, Object>> getBooking(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        AntaStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AntaStore.unauthorized();
        AntaStore.BookingRecord b = store.findBooking(id);
        if (b == null) return AntaStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn đặt sân");
        if (!canAccessBooking(user, b)) {
            return AntaStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền xem đơn đặt sân này");
        }
        return ResponseEntity.ok(Map.of("data", b.toApiMap()));
    }

    @PostMapping("/bookings/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancelBooking(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        AntaStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AntaStore.unauthorized();
        AntaStore.BookingRecord existing = store.findBooking(id);
        if (existing == null) return AntaStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn đặt sân");
        if (!canAccessBooking(user, existing)) {
            return AntaStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền hủy đơn đặt sân này");
        }
        if ("CANCELLED".equals(existing.status()) || "EXPIRED".equals(existing.status())) {
            return AntaStore.error(HttpStatus.CONFLICT, "INVALID_STATUS", "Đơn đặt sân đã bị hủy hoặc hết hạn");
        }
        String reason = existing.userId().equals(user.id()) ? "Khách hủy đơn" : "Quản lý hủy đơn";
        AntaStore.BookingRecord cancelled = store.updateBookingStatus(id, "CANCELLED", reason);
        return ResponseEntity.ok(Map.of("data", cancelled.toApiMap()));
    }

    @PostMapping("/payment-intents")
    public ResponseEntity<Map<String, Object>> createPaymentIntent(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        AntaStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AntaStore.unauthorized();
        String bookingId = req != null ? Objects.toString(req.get("bookingId"), "").trim() : "";
        AntaStore.BookingRecord booking = store.findBooking(bookingId);
        if (booking == null) return AntaStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn đặt sân");
        if (!booking.userId().equals(user.id())) {
            return AntaStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền thanh toán cho đơn đặt sân này");
        }
        if (!"PENDING_PAYMENT".equals(booking.status())) {
            return AntaStore.error(HttpStatus.CONFLICT, "INVALID_STATUS", "Đơn đặt sân không ở trạng thái chờ thanh toán");
        }

        String intentId = "pi-" + UUID.randomUUID();
        store.savePaymentIntent(new AntaStore.PaymentIntentRecord(intentId, bookingId, user.id(), booking.amount(), "CREATED", null, Instant.now()));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", intentId);
        data.put("status", "CREATED");
        data.put("amount", booking.amount());
        data.put("checkoutUrl", null);
        data.put("sandbox", devTools.isEnabled());
        return ResponseEntity.ok(Map.of("data", data));
    }

    @PostMapping("/dev/payment-intents/{intentId}/pay")
    public ResponseEntity<Map<String, Object>> settleSandboxPayment(
            @RequestHeader(value = DevToolsGuard.HEADER_DEV_KEY, required = false) String devKey,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String intentId
    ) {
        ResponseEntity<Map<String, Object>> denied = devTools.checkAccess(devKey);
        if (denied != null) return denied;
        AntaStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AntaStore.unauthorized();
        AntaStore.PaymentIntentRecord intent = store.findPaymentIntent(intentId);
        if (intent == null) return AntaStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy giao dịch thanh toán");
        if (!intent.userId().equals(user.id()) && !store.hasRole(user.id(), "admin")) {
            return AntaStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền xác nhận giao dịch này");
        }
        if ("SUCCEEDED".equals(intent.status())) {
            return AntaStore.error(HttpStatus.CONFLICT, "ALREADY_PAID", "Giao dịch này đã được thanh toán");
        }
        AntaStore.BookingRecord booking = store.findBooking(intent.bookingId());
        if (booking == null || !"PENDING_PAYMENT".equals(booking.status())) {
            return AntaStore.error(HttpStatus.CONFLICT, "INVALID_STATUS", "Đơn đặt sân không còn ở trạng thái chờ thanh toán");
        }

        store.savePaymentIntent(new AntaStore.PaymentIntentRecord(
                intent.id(), intent.bookingId(), intent.userId(), intent.amount(), "SUCCEEDED", intent.refundStatus(), Instant.now()
        ));
        store.updateBookingStatus(intent.bookingId(), "CONFIRMED", "Thanh toán sandbox thành công");
        return ResponseEntity.ok(Map.of("data", Map.of("outcome", "SUCCEEDED")));
    }

    @PostMapping("/payments/intents")
    public ResponseEntity<Map<String, Object>> labCreatePaymentIntent(
            @RequestHeader(value = DevToolsGuard.HEADER_DEV_KEY, required = false) String devKey,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        ResponseEntity<Map<String, Object>> denied = devTools.checkAccess(devKey);
        if (denied != null) return denied;
        if (store.resolveUser(auth) == null) return AntaStore.unauthorized();
        String bookingId = (req != null && req.containsKey("bookingId")) ? Objects.toString(req.get("bookingId")) : "BK-SAMPLE";
        long amount = (req != null && req.get("amount") instanceof Number n) ? n.longValue() : 120000L;
        return ResponseEntity.ok(Map.of(
                "paymentIntentId", "PI-" + UUID.randomUUID(),
                "bookingId", bookingId, "amount", amount, "currency", "VND",
                "status", "SUCCEEDED", "provider", "Sandbox-AntaPay"
        ));
    }

    private boolean canAccessBooking(AntaStore.UserRecord user, AntaStore.BookingRecord booking) {
        return booking.userId().equals(user.id()) || store.canManageBranch(user, booking.branchId());
    }
}
