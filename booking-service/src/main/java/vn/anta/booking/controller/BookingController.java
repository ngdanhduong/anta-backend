package vn.anta.booking.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.booking.client.MeshClients;
import vn.anta.booking.client.YardClient;
import vn.anta.booking.store.BookingStore;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class BookingController {

    @Value("${server.port:8083}")
    private int port;

    private final BookingStore store;
    private final MeshClients mesh;
    private final YardClient yardClient;

    public BookingController(BookingStore store, MeshClients mesh, YardClient yardClient) {
        this.store = store;
        this.mesh = mesh;
        this.yardClient = yardClient;
    }

    @GetMapping("/bookings/test-load-balancing")
    public Map<String, Object> testLoadBalancing() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("consumer", "BOOKING-SERVICE:" + port);
        res.put("providerInfo", yardClient.getInstanceInfo());
        res.put("timestamp", System.currentTimeMillis());
        return res;
    }

    @GetMapping("/bookings/yards")
    public Map<String, Object> getAvailableYards() {
        return yardClient.getYards();
    }

    @PostMapping("/booking-holds")
    public ResponseEntity<Map<String, Object>> createHold(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        if (req == null) return BookingStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu thông tin giữ chỗ");

        String yardId = Objects.toString(req.get("yardId"), "").trim();
        if (yardId.isEmpty()) return BookingStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu mã sân (yardId)");

        Map<String, Object> yardInfo = mesh.fetchYardInfo(yardId);
        if (yardInfo == null) return BookingStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy sân");

        Instant startsAt;
        Instant endsAt;
        try {
            startsAt = Instant.parse(Objects.toString(req.get("startsAt"), ""));
            endsAt = Instant.parse(Objects.toString(req.get("endsAt"), ""));
        } catch (DateTimeParseException ex) {
            return BookingStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Định dạng thời gian không hợp lệ");
        }
        Instant now = Instant.now();
        if (!endsAt.isAfter(startsAt) || !endsAt.isAfter(now) || Duration.between(startsAt, endsAt).toHours() > 24) {
            return BookingStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Khung giờ đặt sân không hợp lệ");
        }

        String branchId = Objects.toString(yardInfo.get("branchId"), "branch-default");
        long hourlyPrice = BookingStore.longVal(yardInfo.get("hourlyPrice"), 150000L);
        long minutes = Duration.between(startsAt, endsAt).toMinutes();
        long hours = Math.max(1, (minutes + 59) / 60);
        long total = hourlyPrice * hours;

        String holdId = "hold-" + UUID.randomUUID();
        Instant expiresAt = now.plus(10, ChronoUnit.MINUTES);
        boolean saved = store.trySaveHold(
                new BookingStore.HoldRecord(holdId, user.id(), yardId, branchId, startsAt, endsAt, total, expiresAt),
                now,
                () -> mesh.isBlockedByYardService(yardId, startsAt.toEpochMilli(), endsAt.toEpochMilli())
        );
        if (!saved) {
            return BookingStore.error(HttpStatus.CONFLICT, "SLOT_TAKEN", "Khung giờ này đã có người đặt hoặc giữ chỗ");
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
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        String holdId = req != null ? Objects.toString(req.get("holdId"), "").trim() : "";
        if (holdId.isEmpty()) {
            return BookingStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu mã giữ sân (holdId)");
        }

        BookingStore.HoldConsumeResult result = store.createBookingFromHold(
                holdId,
                user.id(),
                hold -> {
                    Map<String, Object> info = mesh.fetchYardInfo(hold.yardId());
                    String branchName = info != null ? Objects.toString(info.get("branchName"), "Sân thể thao Anta") : "Sân thể thao Anta";
                    String branchAddress = info != null ? Objects.toString(info.get("branchAddress"), "") : "";
                    String branchTimezone = info != null ? Objects.toString(info.get("branchTimezone"), "Asia/Ho_Chi_Minh") : "Asia/Ho_Chi_Minh";
                    String branchImage = info != null && info.get("branchImage") != null ? Objects.toString(info.get("branchImage")) : null;
                    String yardName = info != null ? Objects.toString(info.get("yardName"), "Sân 1") : "Sân 1";
                    String sportName = info != null ? Objects.toString(info.get("sportName"), "Thể thao") : "Thể thao";
                    long hourlyPrice = info != null ? BookingStore.longVal(info.get("hourlyPrice"), 150000L) : 150000L;

                    String bookingId = "ANTA-BK-" + UUID.randomUUID().toString().substring(0, 8);
                    Instant now = Instant.now();
                    Instant payExpires = now.plus(15, ChronoUnit.MINUTES);
                    return new BookingStore.BookingRecord(
                            bookingId, user.id(), hold.branchId(), hold.yardId(),
                            branchName, branchAddress, branchImage, yardName, sportName, branchTimezone,
                            hold.startsAt(), hold.endsAt(), hourlyPrice, hold.total(),
                            "PENDING_PAYMENT", "APP", now, payExpires, null,
                            List.of(new BookingStore.BookingStatusEvent(now, null, "PENDING_PAYMENT", "Tạo đơn từ app Anta"))
                    );
                },
                hold -> mesh.isBlockedByYardService(hold.yardId(), hold.startsAt().toEpochMilli(), hold.endsAt().toEpochMilli())
        );

        return switch (result.status()) {
            case NOT_FOUND -> BookingStore.error(HttpStatus.NOT_FOUND, "HOLD_NOT_FOUND", "Phiên giữ sân không tồn tại hoặc đã hết hạn");
            case FORBIDDEN -> BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền sử dụng phiên giữ sân này");
            case CONFLICT -> BookingStore.error(HttpStatus.CONFLICT, "SLOT_TAKEN", "Khung giờ này đã có người đặt hoặc bị khóa");
            case OK -> ResponseEntity.ok(Map.of("data", result.booking().toApiMap()));
        };
    }

    @GetMapping({"/users/me/bookings", "/user/me/bookings"})
    public ResponseEntity<Map<String, Object>> myBookings(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        List<Map<String, Object>> items = store.listBookingsByUser(user.id()).stream()
                .map(BookingStore.BookingRecord::toApiMap)
                .toList();
        return ResponseEntity.ok(Map.of("data", Map.of("items", items)));
    }

    @GetMapping("/bookings/{id}")
    public ResponseEntity<Map<String, Object>> getBooking(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        BookingStore.BookingRecord b = store.findBooking(id);
        if (b == null) return BookingStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn đặt sân");
        if (!canAccessBooking(user, b)) {
            return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền xem đơn đặt sân này");
        }
        return ResponseEntity.ok(Map.of("data", b.toApiMap()));
    }

    @PostMapping("/bookings/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancelBooking(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        BookingStore.BookingRecord existing = store.findBooking(id);
        if (existing == null) return BookingStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn đặt sân");
        if (!canAccessBooking(user, existing)) {
            return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền hủy đơn đặt sân này");
        }
        if ("CANCELLED".equals(existing.status()) || "EXPIRED".equals(existing.status())) {
            return BookingStore.error(HttpStatus.CONFLICT, "INVALID_STATUS", "Đơn đặt sân đã bị hủy hoặc hết hạn");
        }
        String reason = existing.userId().equals(user.id()) ? "Khách hủy đơn" : "Quản lý hủy đơn";
        BookingStore.BookingRecord cancelled = store.updateBookingStatus(id, "CANCELLED", reason);
        return ResponseEntity.ok(Map.of("data", cancelled.toApiMap()));
    }

    private boolean canAccessBooking(MeshClients.AuthPrincipal user, BookingStore.BookingRecord booking) {
        return booking.userId().equals(user.id()) || user.canManageBranch(booking.branchId());
    }
}
