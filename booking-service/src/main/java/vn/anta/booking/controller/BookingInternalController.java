package vn.anta.booking.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.booking.client.MeshClients;
import vn.anta.booking.store.BookingStore;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Internal service-to-service endpoints consumed by yard-service, payment-service, and api-gateway. */
@RestController
@RequestMapping("/internal")
public class BookingInternalController {

    private final BookingStore store;
    private final MeshClients mesh;

    public BookingInternalController(BookingStore store, MeshClients mesh) {
        this.store = store;
        this.mesh = mesh;
    }

    @GetMapping("/bookings/{id}")
    public ResponseEntity<?> getBookingInternal(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @PathVariable String id
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        BookingStore.BookingRecord b = store.findBooking(id);
        if (b == null) return ResponseEntity.notFound().build();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", b.id());
        body.put("userId", b.userId());
        body.put("branchId", b.branchId());
        body.put("yardId", b.yardId());
        body.put("amount", b.amount());
        body.put("status", b.status());
        return ResponseEntity.ok(body);
    }

    @PostMapping("/bookings/{id}/status")
    public ResponseEntity<?> updateBookingStatusInternal(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @PathVariable String id,
            @RequestBody Map<String, Object> req
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        String nextStatus = Objects.toString(req.get("status"), "");
        String reason = Objects.toString(req.get("reason"), "Cập nhật nội bộ");
        if (nextStatus.isBlank()) return ResponseEntity.badRequest().build();
        BookingStore.BookingRecord updated = store.updateBookingStatus(id, nextStatus, reason);
        if (updated == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("id", updated.id(), "status", updated.status()));
    }

    @PostMapping("/slots/occupied")
    public ResponseEntity<?> occupiedSlots(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @RequestBody Map<String, Object> req
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        List<String> yardIds = (req.get("yardIds") instanceof List<?> list)
                ? list.stream().map(Object::toString).toList()
                : List.of();
        long fromMs = BookingStore.longVal(req.get("fromMs"), 0L);
        long toMs = BookingStore.longVal(req.get("toMs"), Long.MAX_VALUE);
        return ResponseEntity.ok(store.listOccupiedIntervals(yardIds, fromMs, toMs));
    }

    @GetMapping("/branches/{branchId}/bookings")
    public ResponseEntity<?> branchBookingsForDate(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @PathVariable String branchId,
            @RequestParam String date,
            @RequestParam(defaultValue = "Asia/Ho_Chi_Minh") String tz
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        LocalDate targetDate = LocalDate.parse(date);
        ZoneId zone = ZoneId.of(tz);
        List<BookingStore.BookingRecord> matched = store.listBookingsByBranch(branchId).stream()
                .filter(b -> !"CANCELLED".equals(b.status()) && !"EXPIRED".equals(b.status()))
                .filter(b -> b.startsAt().atZone(zone).toLocalDate().equals(targetDate))
                .toList();
        Map<String, Map<String, Object>> users = mesh.batchUsers(matched.stream().map(BookingStore.BookingRecord::userId).distinct().toList());
        List<Map<String, Object>> rows = matched.stream().map(b -> {
            Map<String, Object> c = users.get(b.userId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.id());
            m.put("yard_id", b.yardId());
            m.put("starts_at", b.startsAt().toString());
            m.put("ends_at", b.endsAt().toString());
            m.put("status", b.status());
            m.put("customer_name", c != null ? Objects.toString(c.get("displayName"), "Khách Anta") : "Khách Anta");
            m.put("customer_contact", c != null ? Objects.toString(c.get("identifier"), b.userId()) : b.userId());
            return m;
        }).toList();
        return ResponseEntity.ok(rows);
    }

    @GetMapping("/stats")
    public ResponseEntity<?> stats(@RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        List<BookingStore.BookingRecord> all = store.listAllBookings();
        long confirmed = all.stream().filter(b -> "CONFIRMED".equals(b.status())).count();
        long pending = all.stream().filter(b -> "PENDING_PAYMENT".equals(b.status()) || "PENDING_OWNER_CONFIRMATION".equals(b.status())).count();
        long cancelled = all.stream().filter(b -> "CANCELLED".equals(b.status())).count();
        return ResponseEntity.ok(Map.of("bookings", Map.of("confirmed", confirmed, "pending", pending, "cancelled", cancelled)));
    }
}
