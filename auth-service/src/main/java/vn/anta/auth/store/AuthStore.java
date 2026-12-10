package vn.anta.auth.store;

import jakarta.annotation.PostConstruct;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;

@Component
public class AuthStore {

    public static final String DEMO_USER_ID = "user-customer-01";
    private static final List<String> DEFAULT_OWNER_BRANCH_IDS = List.of(
            "0847316e-29d1-44a3-8bf3-fc57cb4d470a",
            "18a41f39-d183-440b-85c6-c029f1773e11",
            "10aee54e-fb2d-4d63-84c6-aab8ad8a162b",
            "ec99faab-6aa8-4c22-8a5c-9bb119012ffd",
            "15f34a79-f381-4281-84b7-ba11e31c7925"
    );

    public record UserRecord(String id, String identifier, String displayName, String passwordHash, boolean passwordLogin, String status, Instant createdAt) {}
    public record RoleEntry(String role, String branchId) {}
    public record OtpRecord(String challengeId, String identifier, String code, Instant expiresAt, int attempts) {}
    public record AuditEventRecord(long id, Instant createdAt, String actorId, String action, String targetType, String targetId, Map<String, Object> details) {}

    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tokenSecret = Optional.ofNullable(System.getenv("TOKEN_SECRET"))
            .filter(s -> !s.isBlank())
            .orElse("anta-cloud-demo-signing-secret-2026");

    private final RowMapper<UserRecord> userRowMapper = (rs, i) -> new UserRecord(
            rs.getString("id"), rs.getString("identifier"), rs.getString("display_name"),
            rs.getString("password_hash"), rs.getBoolean("password_login"),
            rs.getString("status"), Instant.ofEpochMilli(rs.getLong("created_at_ms"))
    );

    public AuthStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void init() {
        Long userCount = jdbc.queryForObject("SELECT COUNT(*) FROM app_users", Long.class);
        if (userCount == null || userCount == 0L) {
            createUser(DEMO_USER_ID, "customer@anta.vn", "Nguyễn Văn Khách", "anta123456", true);
            createUser("user-owner-01", "owner@anta.vn", "Trần Minh Tâm (Chủ Sân)", "anta123456", true);
            createUser("user-admin-01", "admin@anta.vn", "Quản Trị Viên Sàn", "anta123456", true);
            grantRole("user-admin-01", "admin", null);
            for (String branchId : DEFAULT_OWNER_BRANCH_IDS) {
                grantRole("user-owner-01", "branch_owner", branchId);
            }
            recordAudit("user-admin-01", "system.bootstrap", "service", "auth-service", Map.of("note", "Khởi tạo cơ sở dữ liệu auth-service"));
        }
    }

    // ---- Users & Passwords ----

    public boolean verifyPassword(String rawPassword, UserRecord user) {
        if (!user.passwordLogin()) return false;
        if (user.passwordHash() == null || user.passwordHash().isEmpty()) return false;
        return passwordEncoder.matches(rawPassword, user.passwordHash());
    }

    public UserRecord createUser(String id, String identifier, String displayName, String rawPassword, boolean passwordLogin) {
        String trimmed = identifier.trim();
        String norm = trimmed.toLowerCase(Locale.ROOT);
        String hash = (rawPassword != null && !rawPassword.isEmpty()) ? passwordEncoder.encode(rawPassword) : "";
        long now = Instant.now().toEpochMilli();
        jdbc.update(
                "INSERT INTO app_users(id, identifier, identifier_norm, display_name, password_hash, password_login, status, created_at_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, trimmed, norm, displayName.trim(), hash, passwordLogin, "ACTIVE", now
        );
        return new UserRecord(id, trimmed, displayName.trim(), hash, passwordLogin, "ACTIVE", Instant.ofEpochMilli(now));
    }

    public UserRecord updateUserDisplayName(String userId, String displayName) {
        jdbc.update("UPDATE app_users SET display_name = ? WHERE id = ?", displayName.trim(), userId);
        return findUserById(userId);
    }

    public void updateUserPassword(String userId, String rawPassword) {
        String hash = passwordEncoder.encode(rawPassword);
        jdbc.update("UPDATE app_users SET password_hash = ?, password_login = true WHERE id = ?", hash, userId);
    }

    @Transactional
    public void deleteUser(String userId) {
        jdbc.update("DELETE FROM user_roles WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM user_favorites WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM app_users WHERE id = ?", userId);
    }

    public UserRecord findUserById(String id) {
        if (id == null || id.isBlank()) return null;
        List<UserRecord> rows = jdbc.query("SELECT * FROM app_users WHERE id = ?", userRowMapper, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public UserRecord findUserByIdentifier(String identifier) {
        if (identifier == null || identifier.isBlank()) return null;
        List<UserRecord> rows = jdbc.query("SELECT * FROM app_users WHERE identifier_norm = ?", userRowMapper, identifier.trim().toLowerCase(Locale.ROOT));
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<UserRecord> listAllUsers() {
        return jdbc.query("SELECT * FROM app_users ORDER BY created_at_ms DESC", userRowMapper);
    }

    // ---- Roles ----

    public List<RoleEntry> rolesFor(String userId) {
        return jdbc.query(
                "SELECT role, branch_id FROM user_roles WHERE user_id = ?",
                (rs, i) -> {
                    String bid = rs.getString("branch_id");
                    return new RoleEntry(rs.getString("role"), (bid == null || bid.isEmpty()) ? null : bid);
                },
                userId
        );
    }

    public boolean hasRole(String userId, String role) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_roles WHERE user_id = ? AND LOWER(role) = LOWER(?)",
                Integer.class, userId, role
        );
        return count != null && count > 0;
    }

    @Transactional
    public void grantRole(String userId, String role, String branchId) {
        String bid = (branchId != null && !branchId.isBlank()) ? branchId : "";
        jdbc.update("DELETE FROM user_roles WHERE user_id = ? AND role = ? AND branch_id = ?", userId, role, bid);
        jdbc.update("INSERT INTO user_roles(user_id, role, branch_id) VALUES (?, ?, ?)", userId, role, bid);
    }

    public void revokeRole(String userId, String role, String branchId) {
        String bid = (branchId != null && !branchId.isBlank()) ? branchId : "";
        jdbc.update("DELETE FROM user_roles WHERE user_id = ? AND LOWER(role) = LOWER(?) AND branch_id = ?", userId, role, bid);
    }

    public long countAdmins() {
        Long count = jdbc.queryForObject("SELECT COUNT(DISTINCT user_id) FROM user_roles WHERE LOWER(role) = 'admin'", Long.class);
        return count != null ? count : 0L;
    }

    // ---- Favorites ----

    public List<String> favoriteIds(String userId) {
        return jdbc.queryForList("SELECT branch_id FROM user_favorites WHERE user_id = ? ORDER BY sort_order DESC", String.class, userId);
    }

    @Transactional
    public void addFavorite(String userId, String branchId) {
        jdbc.update("DELETE FROM user_favorites WHERE user_id = ? AND branch_id = ?", userId, branchId);
        jdbc.update("INSERT INTO user_favorites(user_id, branch_id, sort_order) VALUES (?, ?, ?)", userId, branchId, Instant.now().toEpochMilli());
    }

    public void removeFavorite(String userId, String branchId) {
        jdbc.update("DELETE FROM user_favorites WHERE user_id = ? AND branch_id = ?", userId, branchId);
    }

    // ---- OTP & Verification Tokens ----

    @Transactional
    public void saveOtpChallenge(String challengeId, String identifier, String code, Instant expiresAt) {
        jdbc.update("DELETE FROM otp_challenges WHERE challenge_id = ?", challengeId);
        jdbc.update("INSERT INTO otp_challenges(challenge_id, identifier, code, expires_at_ms, attempts) VALUES (?, ?, ?, ?, 0)",
                challengeId, identifier, code, expiresAt.toEpochMilli());
    }

    public OtpRecord findOtpChallenge(String challengeId) {
        List<OtpRecord> rows = jdbc.query(
                "SELECT challenge_id, identifier, code, expires_at_ms, attempts FROM otp_challenges WHERE challenge_id = ? AND expires_at_ms > ?",
                (rs, i) -> new OtpRecord(rs.getString("challenge_id"), rs.getString("identifier"),
                        rs.getString("code"), Instant.ofEpochMilli(rs.getLong("expires_at_ms")), rs.getInt("attempts")),
                challengeId, Instant.now().toEpochMilli()
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional
    public boolean consumeOtpChallenge(String challengeId) {
        int deleted = jdbc.update("DELETE FROM otp_challenges WHERE challenge_id = ?", challengeId);
        return deleted > 0;
    }

    @Transactional
    public boolean recordFailedOtpAttempt(String challengeId, int maxAttempts) {
        jdbc.update("UPDATE otp_challenges SET attempts = attempts + 1 WHERE challenge_id = ?", challengeId);
        List<Integer> counts = jdbc.query(
                "SELECT attempts FROM otp_challenges WHERE challenge_id = ?",
                (rs, i) -> rs.getInt("attempts"),
                challengeId
        );
        if (counts.isEmpty()) return true;
        if (counts.get(0) >= maxAttempts) {
            jdbc.update("DELETE FROM otp_challenges WHERE challenge_id = ?", challengeId);
            return true;
        }
        return false;
    }

    @Transactional
    public void saveVerificationToken(String token, String identifier) {
        long exp = Instant.now().plusSeconds(1800).toEpochMilli();
        jdbc.update("INSERT INTO verification_tokens(token, identifier, expires_at_ms) VALUES (?, ?, ?)", token, identifier, exp);
    }

    @Transactional
    public boolean consumeVerificationToken(String token, String identifier) {
        if (token == null || token.isBlank() || identifier == null || identifier.isBlank()) return false;
        int deleted = jdbc.update(
                "DELETE FROM verification_tokens WHERE token = ? AND LOWER(identifier) = LOWER(?) AND expires_at_ms > ?",
                token, identifier.trim(), Instant.now().toEpochMilli()
        );
        return deleted > 0;
    }

    // ---- Audit ----

    public void recordAudit(String actorId, String action, String targetType, String targetId, Map<String, Object> details) {
        String json;
        try {
            json = mapper.writeValueAsString(details != null ? details : Map.of());
        } catch (Exception e) {
            json = "{}";
        }
        jdbc.update(
                "INSERT INTO audit_events(created_at_ms, actor_id, action, target_type, target_id, details_json) VALUES (?, ?, ?, ?, ?, ?)",
                Instant.now().toEpochMilli(), actorId, action, targetType, targetId, json
        );
    }

    public List<AuditEventRecord> listAuditEvents() {
        return jdbc.query(
                "SELECT * FROM audit_events ORDER BY id DESC LIMIT 200",
                (rs, i) -> {
                    Map<String, Object> details;
                    try {
                        details = mapper.readValue(rs.getString("details_json"), new TypeReference<>() {});
                    } catch (Exception e) {
                        details = Map.of();
                    }
                    return new AuditEventRecord(
                            rs.getLong("id"), Instant.ofEpochMilli(rs.getLong("created_at_ms")),
                            rs.getString("actor_id"), rs.getString("action"),
                            rs.getString("target_type"), rs.getString("target_id"), details
                    );
                }
        );
    }

    // ---- Tokens & Revocation ----

    public void revokeToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return;
        String hash = sha256Hex(rawToken);
        jdbc.update("DELETE FROM revoked_tokens WHERE token_hash = ?", hash);
        jdbc.update("INSERT INTO revoked_tokens(token_hash, revoked_at_ms) VALUES (?, ?)", hash, Instant.now().toEpochMilli());
    }

    public boolean isTokenRevoked(String rawToken) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM revoked_tokens WHERE token_hash = ?", Integer.class, sha256Hex(rawToken));
        return count != null && count > 0;
    }

    public UserRecord resolveUser(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) return null;
        return parseSignedToken(authorizationHeader.substring(7).trim(), "access");
    }

    public UserRecord resolveRefreshToken(String token) {
        return parseSignedToken(token, "refresh");
    }

    public Map<String, Object> issueTokenBundle(UserRecord user) {
        String access = createSignedToken(user, "access", 86400L);
        String refresh = createSignedToken(user, "refresh", 2592000L);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accessToken", access);
        data.put("refreshToken", refresh);
        data.put("expiresIn", 86400L);
        data.put("user", userMap(user));
        return data;
    }

    private String createSignedToken(UserRecord user, String kind, long ttlSeconds) {
        try {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("kind", kind);
            claims.put("id", user.id());
            claims.put("identifier", user.identifier());
            claims.put("displayName", user.displayName());
            claims.put("passwordLogin", user.passwordLogin());
            claims.put("exp", Instant.now().plusSeconds(ttlSeconds).getEpochSecond());
            claims.put("jti", UUID.randomUUID().toString());
            String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(claims));
            return payload + "." + hmacSha256(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Token signing failed", e);
        }
    }

    private UserRecord parseSignedToken(String token, String expectedKind) {
        if (token == null || token.isBlank() || isTokenRevoked(token)) return null;
        int dot = token.indexOf('.');
        if (dot <= 0) return null;
        String payload = token.substring(0, dot);
        String sig = token.substring(dot + 1);
        if (!MessageDigest.isEqual(hmacSha256(payload).getBytes(StandardCharsets.UTF_8), sig.getBytes(StandardCharsets.UTF_8))) return null;
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(payload);
            Map<String, Object> claims = mapper.readValue(decoded, new TypeReference<>() {});
            if (!expectedKind.equals(claims.get("kind"))) return null;
            if (Instant.now().getEpochSecond() > longVal(claims.get("exp"), 0)) return null;
            return findUserById(Objects.toString(claims.get("id"), ""));
        } catch (Exception e) {
            return null;
        }
    }

    private String hmacSha256(String data) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(tokenSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC calculation failed", e);
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 failed", e);
        }
    }

    public static Map<String, Object> userMap(UserRecord user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", user.id());
        m.put("identifier", user.identifier());
        m.put("displayName", user.displayName());
        m.put("passwordLogin", user.passwordLogin());
        return m;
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
