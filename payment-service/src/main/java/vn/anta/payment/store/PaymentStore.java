package vn.anta.payment.store;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Component
public class PaymentStore {

    public record PaymentIntentRecord(String id, String bookingId, String userId, long amount, String status, String refundStatus, Instant updatedAt) {}
    public record RefundRecord(String id, String orderCode, String provider, long amount, int percent, String reason, String status, String providerRef, Instant createdAt) {}

    private final JdbcTemplate jdbc;

    public PaymentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void savePaymentIntent(PaymentIntentRecord pi) {
        jdbc.update("DELETE FROM payment_intents WHERE id = ?", pi.id());
        jdbc.update(
                "INSERT INTO payment_intents(id, booking_id, user_id, amount, status, refund_status, updated_at_ms) VALUES (?, ?, ?, ?, ?, ?, ?)",
                pi.id(), pi.bookingId(), pi.userId(), pi.amount(), pi.status(), pi.refundStatus(), pi.updatedAt().toEpochMilli()
        );
    }

    public PaymentIntentRecord findPaymentIntent(String id) {
        List<PaymentIntentRecord> rows = jdbc.query(
                "SELECT * FROM payment_intents WHERE id = ?",
                (rs, i) -> new PaymentIntentRecord(
                        rs.getString("id"), rs.getString("booking_id"), rs.getString("user_id"),
                        rs.getLong("amount"), rs.getString("status"), rs.getString("refund_status"),
                        Instant.ofEpochMilli(rs.getLong("updated_at_ms"))
                ),
                id
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<PaymentIntentRecord> listPaymentIntents() {
        return jdbc.query(
                "SELECT * FROM payment_intents ORDER BY updated_at_ms DESC",
                (rs, i) -> new PaymentIntentRecord(
                        rs.getString("id"), rs.getString("booking_id"), rs.getString("user_id"),
                        rs.getLong("amount"), rs.getString("status"), rs.getString("refund_status"),
                        Instant.ofEpochMilli(rs.getLong("updated_at_ms"))
                )
        );
    }

    @Transactional
    public void saveRefund(RefundRecord rf) {
        jdbc.update("DELETE FROM refunds WHERE id = ?", rf.id());
        jdbc.update(
                "INSERT INTO refunds(id, order_code, provider, amount, percent, reason, status, provider_ref, created_at_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                rf.id(), rf.orderCode(), rf.provider(), rf.amount(), rf.percent(), rf.reason(), rf.status(), rf.providerRef(), rf.createdAt().toEpochMilli()
        );
    }

    public RefundRecord findRefund(String id) {
        List<RefundRecord> rows = jdbc.query(
                "SELECT * FROM refunds WHERE id = ?",
                (rs, i) -> new RefundRecord(
                        rs.getString("id"), rs.getString("order_code"), rs.getString("provider"),
                        rs.getLong("amount"), rs.getInt("percent"), rs.getString("reason"),
                        rs.getString("status"), rs.getString("provider_ref"), Instant.ofEpochMilli(rs.getLong("created_at_ms"))
                ),
                id
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<RefundRecord> listRefunds() {
        return jdbc.query(
                "SELECT * FROM refunds ORDER BY created_at_ms DESC",
                (rs, i) -> new RefundRecord(
                        rs.getString("id"), rs.getString("order_code"), rs.getString("provider"),
                        rs.getLong("amount"), rs.getInt("percent"), rs.getString("reason"),
                        rs.getString("status"), rs.getString("provider_ref"), Instant.ofEpochMilli(rs.getLong("created_at_ms"))
                )
        );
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

    public static long longVal(Object val, long fallback) {
        return (val instanceof Number n) ? n.longValue() : fallback;
    }
}
