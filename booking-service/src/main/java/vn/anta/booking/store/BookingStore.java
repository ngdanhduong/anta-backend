package vn.anta.booking.store;

import jakarta.annotation.PostConstruct;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

@Component
public class BookingStore {

    public record HoldRecord(String holdId, String userId, String yardId, String branchId, Instant startsAt, Instant endsAt, long total, Instant expiresAt) {}

    public enum HoldConsumeStatus { OK, NOT_FOUND, FORBIDDEN, CONFLICT }
    public record HoldConsumeResult(HoldConsumeStatus status, BookingRecord booking) {}

    public record BookingStatusEvent(Instant createdAt, String fromStatus, String toStatus, String reason) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("created_at", createdAt.toString());
            m.put("from_status", fromStatus);
            m.put("to_status", toStatus);
            m.put("reason", reason);
            return m;
        }
    }

    public record BookingRecord(
            String id, String userId, String branchId, String yardId,
            String branchName, String branchAddress, String branchImage,
            String yardName, String sportName, String branchTimezone,
            Instant startsAt, Instant endsAt, long hourlyPrice, long amount,
            String status, String source, Instant createdAt,
            Instant paymentExpiresAt, Instant confirmDeadlineAt,
            List<BookingStatusEvent> statusHistory
    ) {
        public Map<String, Object> toApiMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("branch_id", branchId);
            m.put("branch_name", branchName);
            m.put("branch_address", branchAddress);
            m.put("branch_image", branchImage);
            m.put("yard_name", yardName);
            m.put("branch_timezone", branchTimezone);
            m.put("starts_at", startsAt.toString());
            m.put("ends_at", endsAt.toString());
            m.put("amount", amount);
            m.put("status", status);
            m.put("payment_expires_at", paymentExpiresAt != null ? paymentExpiresAt.toString() : null);
            m.put("confirm_deadline_at", confirmDeadlineAt != null ? confirmDeadlineAt.toString() : null);
            return m;
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate txTemplate;
    private final ConcurrentHashMap<String, ReentrantLock> yardLocks = new ConcurrentHashMap<>();
    private volatile boolean postgresDatabase;

    public BookingStore(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    @PostConstruct
    public void init() {
        this.postgresDatabase = detectPostgres();
    }

    private boolean detectPostgres() {
        DataSource ds = jdbc.getDataSource();
        if (ds == null) return false;
        try (Connection conn = ds.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("postgresql");
        } catch (Exception e) {
            return false;
        }
    }

    private <T> T withYardLock(String yardId, Function<TransactionStatus, T> action) {
        ReentrantLock jvmLock = yardLocks.computeIfAbsent(yardId, k -> new ReentrantLock());
        jvmLock.lock();
        try {
            return txTemplate.execute(status -> {
                if (postgresDatabase) {
                    jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext(?))", Object.class, yardId);
                }
                return action.apply(status);
            });
        } finally {
            jvmLock.unlock();
        }
    }

    public boolean isSlotOccupiedLocally(String yardId, Instant start, Instant end, Instant now) {
        long s = start.toEpochMilli();
        long e = end.toEpochMilli();
        Integer bookingHits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE yard_id = ? AND status NOT IN ('CANCELLED', 'EXPIRED') AND starts_at_ms < ? AND ends_at_ms > ?",
                Integer.class, yardId, e, s
        );
        if (bookingHits != null && bookingHits > 0) return true;

        Integer holdHits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking_holds WHERE yard_id = ? AND expires_at_ms > ? AND starts_at_ms < ? AND ends_at_ms > ?",
                Integer.class, yardId, now.toEpochMilli(), e, s
        );
        return holdHits != null && holdHits > 0;
    }

    public boolean trySaveHold(HoldRecord hold, Instant now, Supplier<Boolean> externalBlockedCheck) {
        Boolean saved = withYardLock(hold.yardId(), status -> {
            if (isSlotOccupiedLocally(hold.yardId(), hold.startsAt(), hold.endsAt(), now)) {
                return Boolean.FALSE;
            }
            if (externalBlockedCheck != null && Boolean.TRUE.equals(externalBlockedCheck.get())) {
                return Boolean.FALSE;
            }
            jdbc.update(
                    "INSERT INTO booking_holds(hold_id, user_id, yard_id, branch_id, starts_at_ms, ends_at_ms, total, expires_at_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    hold.holdId(), hold.userId(), hold.yardId(), hold.branchId(),
                    hold.startsAt().toEpochMilli(), hold.endsAt().toEpochMilli(), hold.total(), hold.expiresAt().toEpochMilli()
            );
            return Boolean.TRUE;
        });
        return Boolean.TRUE.equals(saved);
    }

    public HoldRecord findActiveHold(String holdId, Instant now) {
        List<HoldRecord> rows = jdbc.query(
                "SELECT * FROM booking_holds WHERE hold_id = ? AND expires_at_ms > ?",
                (rs, i) -> new HoldRecord(
                        rs.getString("hold_id"), rs.getString("user_id"), rs.getString("yard_id"), rs.getString("branch_id"),
                        Instant.ofEpochMilli(rs.getLong("starts_at_ms")), Instant.ofEpochMilli(rs.getLong("ends_at_ms")),
                        rs.getLong("total"), Instant.ofEpochMilli(rs.getLong("expires_at_ms"))
                ),
                holdId, now.toEpochMilli()
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    public HoldConsumeResult createBookingFromHold(
            String holdId, String userId,
            Function<HoldRecord, BookingRecord> bookingFactory,
            Function<HoldRecord, Boolean> externalBlockedCheck
    ) {
        Instant now = Instant.now();
        HoldRecord peek = findActiveHold(holdId, now);
        if (peek == null) return new HoldConsumeResult(HoldConsumeStatus.NOT_FOUND, null);
        if (!peek.userId().equals(userId)) return new HoldConsumeResult(HoldConsumeStatus.FORBIDDEN, null);

        return withYardLock(peek.yardId(), status -> {
            Instant lockNow = Instant.now();
            HoldRecord current = findActiveHold(holdId, lockNow);
            if (current == null) return new HoldConsumeResult(HoldConsumeStatus.NOT_FOUND, null);
            if (!current.userId().equals(userId)) return new HoldConsumeResult(HoldConsumeStatus.FORBIDDEN, null);

            int deleted = jdbc.update(
                    "DELETE FROM booking_holds WHERE hold_id = ? AND user_id = ? AND expires_at_ms > ?",
                    holdId, userId, lockNow.toEpochMilli()
            );
            if (deleted == 0) return new HoldConsumeResult(HoldConsumeStatus.NOT_FOUND, null);

            if (isSlotOccupiedLocally(current.yardId(), current.startsAt(), current.endsAt(), lockNow)
                    || (externalBlockedCheck != null && Boolean.TRUE.equals(externalBlockedCheck.apply(current)))) {
                status.setRollbackOnly();
                return new HoldConsumeResult(HoldConsumeStatus.CONFLICT, null);
            }
            BookingRecord record = bookingFactory.apply(current);
            insertBookingInternal(record);
            return new HoldConsumeResult(HoldConsumeStatus.OK, record);
        });
    }

    private void insertBookingInternal(BookingRecord b) {
        jdbc.update(
                """
                INSERT INTO bookings(id, user_id, branch_id, yard_id, branch_name, branch_address, branch_image,
                  yard_name, sport_name, branch_timezone, starts_at_ms, ends_at_ms, hourly_price, amount,
                  status, source, created_at_ms, payment_expires_at_ms, confirm_deadline_at_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                b.id(), b.userId(), b.branchId(), b.yardId(), b.branchName(), b.branchAddress(), b.branchImage(),
                b.yardName(), b.sportName(), b.branchTimezone(), b.startsAt().toEpochMilli(), b.endsAt().toEpochMilli(),
                b.hourlyPrice(), b.amount(), b.status(), b.source(), b.createdAt().toEpochMilli(),
                b.paymentExpiresAt() != null ? b.paymentExpiresAt().toEpochMilli() : null,
                b.confirmDeadlineAt() != null ? b.confirmDeadlineAt().toEpochMilli() : null
        );
        for (BookingStatusEvent ev : b.statusHistory()) {
            jdbc.update(
                    "INSERT INTO booking_status_events(booking_id, created_at_ms, from_status, to_status, reason) VALUES (?, ?, ?, ?, ?)",
                    b.id(), ev.createdAt().toEpochMilli(), ev.fromStatus(), ev.toStatus(), ev.reason()
            );
        }
    }

    @Transactional
    public BookingRecord updateBookingStatus(String bookingId, String nextStatus, String reason) {
        BookingRecord existing = findBooking(bookingId);
        if (existing == null) return null;
        jdbc.update("UPDATE bookings SET status = ? WHERE id = ?", nextStatus, bookingId);
        jdbc.update(
                "INSERT INTO booking_status_events(booking_id, created_at_ms, from_status, to_status, reason) VALUES (?, ?, ?, ?, ?)",
                bookingId, Instant.now().toEpochMilli(), existing.status(), nextStatus, reason
        );
        return findBooking(bookingId);
    }

    public BookingRecord findBooking(String id) {
        List<BookingRecord> rows = jdbc.query("SELECT * FROM bookings WHERE id = ?", bookingRowMapper(true), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<BookingRecord> listBookingsByUser(String userId) {
        return jdbc.query("SELECT * FROM bookings WHERE user_id = ? ORDER BY starts_at_ms DESC", bookingRowMapper(false), userId);
    }

    public List<BookingRecord> listBookingsByBranch(String branchId) {
        return jdbc.query("SELECT * FROM bookings WHERE branch_id = ? ORDER BY created_at_ms DESC", bookingRowMapper(false), branchId);
    }

    public List<BookingRecord> listAllBookings() {
        return jdbc.query("SELECT * FROM bookings ORDER BY created_at_ms DESC", bookingRowMapper(false));
    }

    public List<Map<String, Object>> listOccupiedIntervals(List<String> yardIds, long fromMs, long toMs) {
        if (yardIds == null || yardIds.isEmpty()) return List.of();
        String placeholders = String.join(",", Collections.nCopies(yardIds.size(), "?"));
        List<Map<String, Object>> out = new ArrayList<>();

        List<Object> bArgs = new ArrayList<>(yardIds);
        bArgs.add(toMs);
        bArgs.add(fromMs);
        out.addAll(jdbc.query(
                "SELECT yard_id, starts_at_ms, ends_at_ms FROM bookings WHERE yard_id IN (" + placeholders + ") AND status NOT IN ('CANCELLED', 'EXPIRED') AND starts_at_ms < ? AND ends_at_ms > ?",
                (rs, i) -> Map.<String, Object>of(
                        "yardId", rs.getString("yard_id"),
                        "startsAtMs", rs.getLong("starts_at_ms"),
                        "endsAtMs", rs.getLong("ends_at_ms")
                ),
                bArgs.toArray()
        ));

        List<Object> hArgs = new ArrayList<>(yardIds);
        hArgs.add(Instant.now().toEpochMilli());
        hArgs.add(toMs);
        hArgs.add(fromMs);
        out.addAll(jdbc.query(
                "SELECT yard_id, starts_at_ms, ends_at_ms FROM booking_holds WHERE yard_id IN (" + placeholders + ") AND expires_at_ms > ? AND starts_at_ms < ? AND ends_at_ms > ?",
                (rs, i) -> Map.<String, Object>of(
                        "yardId", rs.getString("yard_id"),
                        "startsAtMs", rs.getLong("starts_at_ms"),
                        "endsAtMs", rs.getLong("ends_at_ms")
                ),
                hArgs.toArray()
        ));
        return out;
    }

    private RowMapper<BookingRecord> bookingRowMapper(boolean includeHistory) {
        return (rs, i) -> {
            String id = rs.getString("id");
            Long payExp = rs.getObject("payment_expires_at_ms", Long.class);
            Long confExp = rs.getObject("confirm_deadline_at_ms", Long.class);
            List<BookingStatusEvent> history = includeHistory
                    ? jdbc.query(
                            "SELECT * FROM booking_status_events WHERE booking_id = ? ORDER BY id ASC",
                            (hrs, hi) -> new BookingStatusEvent(
                                    Instant.ofEpochMilli(hrs.getLong("created_at_ms")),
                                    hrs.getString("from_status"), hrs.getString("to_status"), hrs.getString("reason")
                            ),
                            id
                    )
                    : List.of();
            return new BookingRecord(
                    id, rs.getString("user_id"), rs.getString("branch_id"), rs.getString("yard_id"),
                    rs.getString("branch_name"), rs.getString("branch_address"), rs.getString("branch_image"),
                    rs.getString("yard_name"), rs.getString("sport_name"), rs.getString("branch_timezone"),
                    Instant.ofEpochMilli(rs.getLong("starts_at_ms")), Instant.ofEpochMilli(rs.getLong("ends_at_ms")),
                    rs.getLong("hourly_price"), rs.getLong("amount"), rs.getString("status"), rs.getString("source"),
                    Instant.ofEpochMilli(rs.getLong("created_at_ms")),
                    payExp != null ? Instant.ofEpochMilli(payExp) : null,
                    confExp != null ? Instant.ofEpochMilli(confExp) : null,
                    history
            );
        };
    }

    public static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("data", null);
        body.put("error", Map.of("code", code, "message", message));
        return ResponseEntity.status(status).body(body);
    }

    public static ResponseEntity<Map<String, Object>> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Phiên đăng nhập không hợp lệ hoặc đã hết hạn");
    }

    public static String normalizeSearch(String input) {
        if (input == null) return "";
        String nfd = Normalizer.normalize(input.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{M}+", "").replace('đ', 'd').trim();
    }

    public static long longVal(Object val, long fallback) {
        return (val instanceof Number n) ? n.longValue() : fallback;
    }
}
