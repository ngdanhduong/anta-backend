package vn.anta.booking.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.booking.client.MeshClients;
import vn.anta.booking.store.BookingStore;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Owner & Admin booking management endpoints owned by BOOKING-SERVICE. */
@RestController
@RequestMapping("/api/v1")
public class BookingPortalController {

    private final BookingStore store;
    private final MeshClients mesh;

    public BookingPortalController(BookingStore store, MeshClients mesh) {
        this.store = store;
        this.mesh = mesh;
    }

    @GetMapping("/admin/bookings")
    public ResponseEntity<Map<String, Object>> adminBookings(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam(required = false) String status
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return BookingStore.unauthorized();
        if (!admin.admin()) return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");

        List<BookingStore.BookingRecord> list = store.listAllBookings().stream()
                .filter(b -> status == null || status.isBlank() || status.equalsIgnoreCase(b.status()))
                .toList();
        Map<String, Map<String, Object>> users = mesh.batchUsers(list.stream().map(BookingStore.BookingRecord::userId).distinct().toList());

        List<Map<String, Object>> rows = list.stream().map(b -> {
            Map<String, Object> u = users.get(b.userId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", b.id());
            row.put("identifier", u != null ? Objects.toString(u.get("identifier"), b.userId()) : b.userId());
            row.put("branch", b.branchName());
            row.put("yard", b.yardName());
            row.put("starts_at", b.startsAt().toString());
            row.put("ends_at", b.endsAt().toString());
            row.put("amount", b.amount());
            row.put("status", b.status());
            row.put("created_at", b.createdAt().toString());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("data", rows));
    }

    @GetMapping("/owner/bookings/stats")
    public ResponseEntity<Map<String, Object>> ownerBookingStats(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam String branchId
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        if (!user.canManageBranch(branchId)) return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền quản lý cơ sở này");

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        Instant now = Instant.now();
        Instant weekAgo = now.minus(7, ChronoUnit.DAYS);
        List<BookingStore.BookingRecord> list = store.listBookingsByBranch(branchId);
        long pendingConfirm = list.stream().filter(b -> "PENDING_OWNER_CONFIRMATION".equals(b.status())).count();
        long todayCount = list.stream().filter(b -> b.startsAt().atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate().equals(today)).count();
        long upcoming = list.stream().filter(b -> b.startsAt().isAfter(now) && !"CANCELLED".equals(b.status())).count();
        long cancelledWeek = list.stream().filter(b -> "CANCELLED".equals(b.status()) && b.createdAt().isAfter(weekAgo)).count();

        return ResponseEntity.ok(Map.of("data", Map.of(
                "pendingConfirmation", pendingConfirm,
                "today", todayCount,
                "upcoming", upcoming,
                "cancelledThisWeek", cancelledWeek
        )));
    }

    @GetMapping("/owner/bookings")
    public ResponseEntity<Map<String, Object>> ownerBookings(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam String branchId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String source
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        if (!user.canManageBranch(branchId)) return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Không có quyền");
        String normQ = (q != null && !q.isBlank()) ? BookingStore.normalizeSearch(q) : null;

        List<BookingStore.BookingRecord> branchBookings = store.listBookingsByBranch(branchId);
        Map<String, Map<String, Object>> users = mesh.batchUsers(branchBookings.stream().map(BookingStore.BookingRecord::userId).distinct().toList());

        List<Map<String, Object>> all = branchBookings.stream()
                .filter(b -> status == null || status.isBlank() || status.equalsIgnoreCase(b.status()))
                .filter(b -> source == null || source.isBlank() || source.equalsIgnoreCase(b.source()))
                .filter(b -> {
                    if (normQ == null) return true;
                    Map<String, Object> c = users.get(b.userId());
                    String cName = c != null ? Objects.toString(c.get("displayName"), "") : "";
                    String cId = c != null ? Objects.toString(c.get("identifier"), "") : "";
                    return b.id().toLowerCase(Locale.ROOT).contains(normQ)
                            || BookingStore.normalizeSearch(cName).contains(normQ)
                            || BookingStore.normalizeSearch(cId).contains(normQ);
                })
                .map(b -> {
                    Map<String, Object> c = users.get(b.userId());
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", b.id());
                    m.put("customer_name", c != null ? Objects.toString(c.get("displayName"), "Khách Anta") : "Khách Anta");
                    m.put("customer_contact", c != null ? Objects.toString(c.get("identifier"), b.userId()) : b.userId());
                    m.put("yard_name", b.yardName());
                    m.put("starts_at", b.startsAt().toString());
                    m.put("ends_at", b.endsAt().toString());
                    m.put("amount", b.amount());
                    m.put("source", b.source());
                    m.put("status", b.status());
                    return m;
                }).toList();

        int safePage = Math.max(1, page);
        int from = Math.min(all.size(), (safePage - 1) * pageSize);
        int to = Math.min(all.size(), from + pageSize);
        return ResponseEntity.ok(Map.of("data", Map.of(
                "items", all.subList(from, to),
                "total", all.size(),
                "page", safePage,
                "pageSize", pageSize
        )));
    }

    @GetMapping("/owner/bookings/{id}")
    public ResponseEntity<Map<String, Object>> ownerBookingDetail(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        BookingStore.BookingRecord b = store.findBooking(id);
        if (b == null) return BookingStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn");
        if (!user.canManageBranch(b.branchId())) return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Không có quyền");

        Map<String, Map<String, Object>> users = mesh.batchUsers(List.of(b.userId()));
        Map<String, Object> c = users.get(b.userId());
        long hours = Math.max(1, Duration.between(b.startsAt(), b.endsAt()).toHours());
        boolean paid = "CONFIRMED".equals(b.status()) || "PENDING_OWNER_CONFIRMATION".equals(b.status());

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", b.id());
        detail.put("created_at", b.createdAt().toString());
        detail.put("source", b.source());
        detail.put("status", b.status());
        detail.put("starts_at", b.startsAt().toString());
        detail.put("ends_at", b.endsAt().toString());
        detail.put("hours", hours);
        detail.put("hourly_price", b.hourlyPrice());
        detail.put("yard_name", b.yardName());
        detail.put("sport_name", b.sportName());
        detail.put("customer_name", c != null ? Objects.toString(c.get("displayName"), "Khách Anta") : "Khách Anta");
        detail.put("customer_contact", c != null ? Objects.toString(c.get("identifier"), b.userId()) : b.userId());
        detail.put("courtAmount", b.amount());
        detail.put("services", List.of());
        detail.put("amount", b.amount());
        detail.put("paidAmount", paid ? b.amount() : 0L);
        detail.put("outstanding", paid ? 0L : b.amount());
        detail.put("canConfirm", "PENDING_OWNER_CONFIRMATION".equals(b.status()));
        detail.put("confirm_deadline_at", b.confirmDeadlineAt() != null ? b.confirmDeadlineAt().toString() : Instant.now().plus(2, ChronoUnit.HOURS).toString());
        detail.put("statusHistory", b.statusHistory().stream().map(BookingStore.BookingStatusEvent::toMap).toList());
        detail.put("refund", null);
        return ResponseEntity.ok(Map.of("data", detail));
    }

    @PostMapping("/owner/bookings/{id}/confirm")
    public ResponseEntity<Map<String, Object>> ownerConfirmBooking(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        BookingStore.BookingRecord b = store.findBooking(id);
        if (b == null) return BookingStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn");
        if (!user.canManageBranch(b.branchId())) return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Không có quyền");
        store.updateBookingStatus(id, "CONFIRMED", "Chủ sân xác nhận");
        mesh.recordAudit(user.id(), "booking.confirm", "booking", id, Map.of());
        return ResponseEntity.ok(Map.of("data", Map.of("status", "CONFIRMED")));
    }

    @PostMapping("/owner/bookings/{id}/reject")
    public ResponseEntity<Map<String, Object>> ownerRejectBooking(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return BookingStore.unauthorized();
        BookingStore.BookingRecord b = store.findBooking(id);
        if (b == null) return BookingStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy đơn");
        if (!user.canManageBranch(b.branchId())) return BookingStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Không có quyền");
        String reason = req != null ? Objects.toString(req.get("reason"), "Chủ sân từ chối") : "Chủ sân từ chối";
        store.updateBookingStatus(id, "CANCELLED", reason);
        mesh.recordAudit(user.id(), "booking.reject", "booking", id, Map.of("reason", reason));
        return ResponseEntity.ok(Map.of("data", Map.of("status", "CANCELLED")));
    }
}
