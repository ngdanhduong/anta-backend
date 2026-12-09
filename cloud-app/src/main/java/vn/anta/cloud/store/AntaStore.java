package vn.anta.cloud.store;

import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Persistent store backed by PostgreSQL (or H2 in PostgreSQL mode for local dev) via JdbcTemplate,
 * with BCrypt password hashing and in-memory read-only catalog loaded from catalog.json.
 */
@Component
public class AntaStore {

    public static final String DEMO_USER_ID = "user-customer-01";

    public record UserRecord(String id, String identifier, String displayName, String passwordHash, boolean passwordLogin, String status, Instant createdAt) {}
    public record RoleEntry(String role, String branchId) {}
    public record OtpRecord(String challengeId, String identifier, String code, Instant expiresAt, int attempts) {}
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

    public record PaymentIntentRecord(String id, String bookingId, String userId, long amount, String status, String refundStatus, Instant updatedAt) {}

    public record BlockRecord(String id, String branchId, String yardId, Instant startsAt, Instant endsAt, String reason) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("branch_id", branchId);
            m.put("yard_id", yardId);
            m.put("starts_at", startsAt.toString());
            m.put("ends_at", endsAt.toString());
            m.put("reason", reason);
            return m;
        }
    }

    public record RefundRecord(String id, String orderCode, String provider, long amount, int percent, String reason, String status, String providerRef, Instant createdAt) {}
    public record AuditEventRecord(long id, Instant createdAt, String actorId, String action, String targetType, String targetId, Map<String, Object> details) {}
    public record SubmissionYardInput(String name, String sportId, long hourlyPrice) {
        public Map<String, Object> toMap(Map<String, String> sportNames) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("sport_id", sportId);
            m.put("sport_name", sportNames.getOrDefault(sportId, sportId));
            m.put("hourly_price", hourlyPrice);
            return m;
        }
    }
    public record BranchSubmissionRecord(
            String id, String submissionType, String targetBranchId, String ownerUserId,
            String name, String address, double lat, double lng,
            int openingHour, int closingHour, String description,
            List<String> rules, List<String> images, List<SubmissionYardInput> yards,
            String status, String reviewNote, String reviewedBy, Instant createdAt, Instant reviewedAt
    ) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate txTemplate;
    private final ConcurrentHashMap<String, ReentrantLock> yardLocks = new ConcurrentHashMap<>();
    private volatile boolean postgresDatabase;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final ObjectMapper mapper = new ObjectMapper();
    private final String tokenSecret = Optional.ofNullable(System.getenv("TOKEN_SECRET"))
            .filter(s -> !s.isBlank())
            .orElse("anta-cloud-demo-signing-secret-2026");

    private List<Map<String, Object>> sports = List.of();
    private final List<Map<String, Object>> branches = new CopyOnWriteArrayList<>();
    private final Map<String, String> sportNameById = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> branchIndex = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> yardToBranch = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> yardIndex = new ConcurrentHashMap<>();

    private final RowMapper<UserRecord> userRowMapper = (rs, i) -> new UserRecord(
            rs.getString("id"), rs.getString("identifier"), rs.getString("display_name"),
            rs.getString("password_hash"), rs.getBoolean("password_login"),
            rs.getString("status"), Instant.ofEpochMilli(rs.getLong("created_at_ms"))
    );

    public AntaStore(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    @PostConstruct
    @SuppressWarnings("unchecked")
    public void init() {
        this.postgresDatabase = detectPostgres();
        loadCatalog();
        Long userCount = jdbc.queryForObject("SELECT COUNT(*) FROM app_users", Long.class);
        if (userCount == null || userCount == 0L) {
            createUser(DEMO_USER_ID, "customer@anta.vn", "Nguyễn Văn Khách", "anta123456", true);
            createUser("user-owner-01", "owner@anta.vn", "Trần Minh Tâm (Chủ Sân)", "anta123456", true);
            createUser("user-admin-01", "admin@anta.vn", "Quản Trị Viên Sàn", "anta123456", true);
            grantRole("user-admin-01", "admin", null);
            for (int i = 0; i < Math.min(5, branches.size()); i++) {
                grantRole("user-owner-01", "branch_owner", Objects.toString(branches.get(i).get("id"), null));
            }
            seedSampleBooking();
        }
    }

    @SuppressWarnings("unchecked")
    private void loadCatalog() {
        try {
            List<Map<String, Object>> loaded = new ArrayList<>();
            ClassPathResource res = new ClassPathResource("data/catalog.json");
            if (res.exists()) {
                try (InputStream is = res.getInputStream()) {
                    Map<String, Object> root = mapper.readValue(is, new TypeReference<>() {});
                    if (root.get("sports") instanceof List<?> s) sports = (List<Map<String, Object>>) s;
                    if (root.get("branches") instanceof List<?> b) {
                        for (Object item : b) {
                            if (item instanceof Map<?, ?> raw) {
                                loaded.add(new LinkedHashMap<>((Map<String, Object>) raw));
                            }
                        }
                    }
                }
            }
            for (Map<String, Object> s : sports) {
                String sid = Objects.toString(s.get("id"), "");
                if (!sid.isBlank()) sportNameById.put(sid, Objects.toString(s.get("name"), sid));
            }

            List<String> customJsons = jdbc.query(
                    "SELECT payload_json FROM custom_branches ORDER BY created_at_ms ASC",
                    (rs, i) -> rs.getString("payload_json")
            );
            for (String json : customJsons) {
                Map<String, Object> customBranch = mapper.readValue(json, new TypeReference<>() {});
                loaded.add(new LinkedHashMap<>(customBranch));
            }

            branches.clear();
            branches.addAll(loaded);
            for (Map<String, Object> branch : branches) {
                indexBranch(branch);
            }

            List<Map<String, Object>> extraYardRows = jdbc.query(
                    "SELECT id, branch_id, name, sport_id, hourly_price FROM custom_yards ORDER BY created_at_ms ASC",
                    (rs, i) -> Map.<String, Object>of(
                            "id", rs.getString("id"),
                            "branch_id", rs.getString("branch_id"),
                            "name", rs.getString("name"),
                            "sport_id", rs.getString("sport_id"),
                            "hourly_price", rs.getLong("hourly_price")
                    )
            );
            for (Map<String, Object> row : extraYardRows) {
                String branchId = Objects.toString(row.get("branch_id"), "");
                Map<String, Object> target = branchIndex.get(branchId);
                if (target != null) {
                    Map<String, Object> yard = new LinkedHashMap<>();
                    yard.put("id", row.get("id"));
                    yard.put("name", row.get("name"));
                    yard.put("sport_id", row.get("sport_id"));
                    yard.put("hourly_price", row.get("hourly_price"));
                    appendYardsToBranch(target, List.of(yard));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load catalog.json", e);
        }
    }

    @SuppressWarnings("unchecked")
    private void indexBranch(Map<String, Object> branch) {
        putKey(branchIndex, branch.get("id"), branch);
        putKey(branchIndex, branch.get("slug"), branch);
        if (branch.get("yards") instanceof List<?> yards) {
            for (Object yObj : yards) {
                if (yObj instanceof Map<?, ?> rawYard) {
                    Map<String, Object> yard = (Map<String, Object>) rawYard;
                    String yId = Objects.toString(yard.get("id"), null);
                    if (yId != null) {
                        yardIndex.put(yId, yard);
                        yardToBranch.put(yId, branch);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private synchronized void appendYardsToBranch(Map<String, Object> branch, List<Map<String, Object>> newYards) {
        List<Map<String, Object>> yards = new ArrayList<>();
        if (branch.get("yards") instanceof List<?> existing) {
            for (Object o : existing) {
                if (o instanceof Map<?, ?> m) yards.add(new LinkedHashMap<>((Map<String, Object>) m));
            }
        }
        for (Map<String, Object> y : newYards) {
            String yId = Objects.toString(y.get("id"), "");
            if (yards.stream().noneMatch(e -> yId.equals(Objects.toString(e.get("id"), "")))) {
                yards.add(y);
            }
            if (!yId.isBlank()) {
                yardIndex.put(yId, y);
                yardToBranch.put(yId, branch);
            }
        }
        branch.put("yards", yards);
        recomputeBranchSummary(branch, yards);
    }

    @SuppressWarnings("unchecked")
    private void recomputeBranchSummary(Map<String, Object> branch, List<Map<String, Object>> yards) {
        long minPrice = yards.stream()
                .mapToLong(y -> longVal(y.get("hourly_price"), 0L))
                .filter(p -> p > 0)
                .min()
                .orElse(longVal(branch.get("min_price"), 150000L));
        branch.put("min_price", minPrice);

        Set<String> sportIds = new LinkedHashSet<>();
        for (Map<String, Object> y : yards) {
            String sid = Objects.toString(y.get("sport_id"), "");
            if (!sid.isBlank()) sportIds.add(sid);
        }
        List<Map<String, Object>> branchSports = new ArrayList<>();
        for (String sid : sportIds) {
            Map<String, Object> match = sports.stream()
                    .filter(s -> sid.equals(Objects.toString(s.get("id"), "")))
                    .findFirst()
                    .orElse(null);
            if (match != null) {
                branchSports.add(Map.of(
                        "id", sid,
                        "slug", Objects.toString(match.get("slug"), sid.replace("sp-", "")),
                        "name", Objects.toString(match.get("name"), sid)
                ));
            }
        }
        if (!branchSports.isEmpty()) branch.put("sports", branchSports);
    }

    private void seedSampleBooking() {
        if (branches.isEmpty()) return;
        Map<String, Object> branch = branches.get(0);
        String branchId = Objects.toString(branch.get("id"), "branch-01");
        String branchName = Objects.toString(branch.get("name"), "Sân Anta");
        String branchAddress = Objects.toString(branch.get("address"), "");
        String branchTimezone = Objects.toString(branch.get("timezone"), "Asia/Ho_Chi_Minh");
        String branchImage = (branch.get("images") instanceof List<?> imgs && !imgs.isEmpty()) ? Objects.toString(imgs.get(0), null) : null;
        String yardId = "yard-demo-1";
        String yardName = "Sân 1";
        String sportName = "Pickleball";
        long price = 150000L;
        if (branch.get("yards") instanceof List<?> yards && !yards.isEmpty() && yards.get(0) instanceof Map<?, ?> y) {
            yardId = Objects.toString(y.get("id"), yardId);
            yardName = Objects.toString(y.get("name"), yardName);
            sportName = sportNameById.getOrDefault(Objects.toString(y.get("sport_id"), ""), "Thể thao");
            price = longVal(y.get("hourly_price"), 150000L);
        }
        Instant baseStart = LocalDate.now(ZoneId.of(branchTimezone)).atTime(18, 0).atZone(ZoneId.of(branchTimezone)).toInstant();
        Instant created = Instant.now().minusSeconds(1800);
        saveNewBooking(new BookingRecord(
                "ANTA-BK-DEMO01", DEMO_USER_ID, branchId, yardId, branchName, branchAddress, branchImage,
                yardName, sportName, branchTimezone, baseStart, baseStart.plusSeconds(3600),
                price, price, "PENDING_OWNER_CONFIRMATION", "APP", created,
                null, Instant.now().plusSeconds(3600 * 6),
                List.of(new BookingStatusEvent(created, "PENDING_PAYMENT", "PENDING_OWNER_CONFIRMATION", "Khách đã thanh toán"))
        ));
        savePaymentIntent(new PaymentIntentRecord("pi-demo-01", "ANTA-BK-DEMO01", DEMO_USER_ID, price, "SUCCEEDED", null, created));
        recordAudit("user-admin-01", "system.bootstrap", "branch", branchId, Map.of("note", "Khởi tạo dữ liệu PostgreSQL"));
    }

    // ---- Catalog helpers ----

    public List<Map<String, Object>> getSports() { return sports; }
    public List<Map<String, Object>> getBranches() { return branches; }
    public Map<String, Object> findBranch(String idOrSlug) { return branchIndex.get(idOrSlug); }
    public Map<String, Object> findYard(String yardId) { return yardIndex.get(yardId); }
    public Map<String, Object> findBranchByYard(String yardId) { return yardToBranch.get(yardId); }
    public String sportName(String sportId) { return sportNameById.getOrDefault(sportId, "Thể thao"); }

    // ---- Media Assets ----

    public record MediaAssetRecord(String id, String branchId, String blobPath, String mimeType, String status, String url, Instant createdAt) {
        public Map<String, Object> toApiMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("branch_id", branchId);
            m.put("mime_type", mimeType);
            m.put("status", status);
            m.put("url", url);
            return m;
        }
    }

    public void saveMediaAsset(String id, String branchId, String blobPath, String mimeType, String status, String url) {
        long now = Instant.now().toEpochMilli();
        int updated = jdbc.update(
                "UPDATE media_assets SET branch_id = ?, blob_path = ?, mime_type = ?, status = ?, url = ? WHERE id = ?",
                branchId, blobPath, mimeType, status, url, id
        );
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO media_assets(id, branch_id, blob_path, mime_type, status, url, created_at_ms) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    id, branchId, blobPath, mimeType, status, url, now
            );
        }
    }

    public MediaAssetRecord findMediaAsset(String id) {
        List<MediaAssetRecord> list = jdbc.query(
                "SELECT id, branch_id, blob_path, mime_type, status, url, created_at_ms FROM media_assets WHERE id = ?",
                (rs, i) -> new MediaAssetRecord(
                        rs.getString("id"), rs.getString("branch_id"), rs.getString("blob_path"),
                        rs.getString("mime_type"), rs.getString("status"), rs.getString("url"),
                        Instant.ofEpochMilli(rs.getLong("created_at_ms"))
                ),
                id
        );
        return list.isEmpty() ? null : list.get(0);
    }

    public void markMediaClean(String id) {
        jdbc.update("UPDATE media_assets SET status = 'CLEAN' WHERE id = ?", id);
    }

    public void deleteMediaAsset(String id) {
        jdbc.update("DELETE FROM media_assets WHERE id = ?", id);
    }

    public List<String> listBranchCleanMediaUrls(String branchId) {
        return jdbc.query(
                "SELECT url FROM media_assets WHERE branch_id = ? AND status = 'CLEAN' ORDER BY created_at_ms DESC",
                (rs, i) -> rs.getString("url"),
                branchId
        );
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> enrichBranchImages(Map<String, Object> branch) {
        if (branch == null) return null;
        String branchId = Objects.toString(branch.get("id"), "");
        List<String> extra = branchId.isEmpty() ? List.of() : listBranchCleanMediaUrls(branchId);
        if (extra.isEmpty()) return branch;

        Map<String, Object> copy = new LinkedHashMap<>(branch);
        List<String> merged = new ArrayList<>(extra);
        if (branch.get("images") instanceof List<?> existing) {
            for (Object item : existing) {
                String u = Objects.toString(item, "");
                if (!u.isBlank() && !merged.contains(u)) merged.add(u);
            }
        }
        copy.put("images", merged);
        return copy;
    }

    // ---- Users & Password Hashing ----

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
        List<UserRecord> rows = jdbc.query("SELECT * FROM app_users WHERE id = ?", userRowMapper, id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public UserRecord findUserByIdentifier(String identifier) {
        if (identifier == null) return null;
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

    public boolean canManageBranch(UserRecord user, String branchId) {
        if (user == null) return false;
        if (hasRole(user.id(), "admin")) return true;
        return rolesFor(user.id()).stream().anyMatch(r ->
                ("branch_owner".equalsIgnoreCase(r.role()) || "branch_staff".equalsIgnoreCase(r.role()))
                        && (r.branchId() == null || (branchId != null && branchId.equals(r.branchId())))
        );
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

    /** Increments failed attempts and invalidates the OTP challenge once maxAttempts is reached. Returns true if locked out. */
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

    // ---- Holds, Bookings, Blocks & Payment Intents ----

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

    public boolean isSlotTaken(String yardId, Instant start, Instant end, Instant now) {
        long s = start.toEpochMilli();
        long e = end.toEpochMilli();
        Integer bookingHits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE yard_id = ? AND status NOT IN ('CANCELLED', 'EXPIRED') AND starts_at_ms < ? AND ends_at_ms > ?",
                Integer.class, yardId, e, s
        );
        if (bookingHits != null && bookingHits > 0) return true;

        Integer blockHits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM court_blocks WHERE yard_id = ? AND starts_at_ms < ? AND ends_at_ms > ?",
                Integer.class, yardId, e, s
        );
        if (blockHits != null && blockHits > 0) return true;

        Integer holdHits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking_holds WHERE yard_id = ? AND expires_at_ms > ? AND starts_at_ms < ? AND ends_at_ms > ?",
                Integer.class, yardId, now.toEpochMilli(), e, s
        );
        return holdHits != null && holdHits > 0;
    }

    /** Atomically checks slot availability and inserts a hold under a per-yard transactional lock. */
    public boolean trySaveHold(HoldRecord hold, Instant now) {
        Boolean saved = withYardLock(hold.yardId(), status -> {
            if (isSlotTaken(hold.yardId(), hold.startsAt(), hold.endsAt(), now)) {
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

    /**
     * Atomically verifies hold ownership, consumes the hold exactly once, re-checks slot conflicts
     * under the per-yard transactional lock, and inserts the booking.
     */
    public HoldConsumeResult createBookingFromHold(String holdId, String userId, Function<HoldRecord, BookingRecord> bookingFactory) {
        Instant now = Instant.now();
        HoldRecord peek = findActiveHold(holdId, now);
        if (peek == null) {
            return new HoldConsumeResult(HoldConsumeStatus.NOT_FOUND, null);
        }
        if (!peek.userId().equals(userId)) {
            return new HoldConsumeResult(HoldConsumeStatus.FORBIDDEN, null);
        }
        return withYardLock(peek.yardId(), status -> {
            Instant lockNow = Instant.now();
            HoldRecord current = findActiveHold(holdId, lockNow);
            if (current == null) {
                return new HoldConsumeResult(HoldConsumeStatus.NOT_FOUND, null);
            }
            if (!current.userId().equals(userId)) {
                return new HoldConsumeResult(HoldConsumeStatus.FORBIDDEN, null);
            }
            int deleted = jdbc.update(
                    "DELETE FROM booking_holds WHERE hold_id = ? AND user_id = ? AND expires_at_ms > ?",
                    holdId, userId, lockNow.toEpochMilli()
            );
            if (deleted == 0) {
                return new HoldConsumeResult(HoldConsumeStatus.NOT_FOUND, null);
            }
            if (isSlotTaken(current.yardId(), current.startsAt(), current.endsAt(), lockNow)) {
                status.setRollbackOnly();
                return new HoldConsumeResult(HoldConsumeStatus.CONFLICT, null);
            }
            BookingRecord record = bookingFactory.apply(current);
            insertBookingInternal(record);
            return new HoldConsumeResult(HoldConsumeStatus.OK, record);
        });
    }

    @Transactional
    public void saveNewBooking(BookingRecord b) {
        insertBookingInternal(b);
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

    public void saveBlock(BlockRecord blk) {
        jdbc.update(
                "INSERT INTO court_blocks(id, branch_id, yard_id, starts_at_ms, ends_at_ms, reason) VALUES (?, ?, ?, ?, ?, ?)",
                blk.id(), blk.branchId(), blk.yardId(), blk.startsAt().toEpochMilli(), blk.endsAt().toEpochMilli(), blk.reason()
        );
    }

    public BlockRecord findBlock(String id) {
        List<BlockRecord> rows = jdbc.query(
                "SELECT * FROM court_blocks WHERE id = ?",
                (rs, i) -> new BlockRecord(
                        rs.getString("id"), rs.getString("branch_id"), rs.getString("yard_id"),
                        Instant.ofEpochMilli(rs.getLong("starts_at_ms")), Instant.ofEpochMilli(rs.getLong("ends_at_ms")),
                        rs.getString("reason")
                ),
                id
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<BlockRecord> listBlocksByBranch(String branchId) {
        return jdbc.query(
                "SELECT * FROM court_blocks WHERE branch_id = ?",
                (rs, i) -> new BlockRecord(
                        rs.getString("id"), rs.getString("branch_id"), rs.getString("yard_id"),
                        Instant.ofEpochMilli(rs.getLong("starts_at_ms")), Instant.ofEpochMilli(rs.getLong("ends_at_ms")),
                        rs.getString("reason")
                ),
                branchId
        );
    }

    public void deleteBlock(String id) {
        jdbc.update("DELETE FROM court_blocks WHERE id = ?", id);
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

    // ---- Branch & Yard Submissions (Admin Approval Required) ----

    public BranchSubmissionRecord saveBranchSubmission(BranchSubmissionRecord sub) {
        jdbc.update(
                """
                INSERT INTO branch_submissions(
                    id, submission_type, target_branch_id, owner_user_id, name, address, lat, lng,
                    opening_hour, closing_hour, description, rules_json, images_json, yards_json,
                    status, review_note, reviewed_by, created_at_ms, reviewed_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                sub.id(), sub.submissionType(), sub.targetBranchId(), sub.ownerUserId(),
                sub.name(), sub.address(), sub.lat(), sub.lng(), sub.openingHour(), sub.closingHour(),
                sub.description(), writeJson(sub.rules()), writeJson(sub.images()),
                writeJson(sub.yards().stream().map(y -> Map.of("name", y.name(), "sport_id", y.sportId(), "hourly_price", y.hourlyPrice())).toList()),
                sub.status(), sub.reviewNote(), sub.reviewedBy(),
                sub.createdAt().toEpochMilli(), sub.reviewedAt() != null ? sub.reviewedAt().toEpochMilli() : null
        );
        return sub;
    }

    public BranchSubmissionRecord findSubmission(String id) {
        List<BranchSubmissionRecord> list = jdbc.query(
                "SELECT * FROM branch_submissions WHERE id = ?",
                (rs, i) -> mapSubmissionRow(rs),
                id
        );
        return list.isEmpty() ? null : list.get(0);
    }

    public List<BranchSubmissionRecord> listSubmissionsByOwner(String ownerUserId) {
        return jdbc.query(
                "SELECT * FROM branch_submissions WHERE owner_user_id = ? ORDER BY created_at_ms DESC",
                (rs, i) -> mapSubmissionRow(rs),
                ownerUserId
        );
    }

    public List<BranchSubmissionRecord> listSubmissions(String statusFilter) {
        if (statusFilter != null && !statusFilter.isBlank()) {
            return jdbc.query(
                    "SELECT * FROM branch_submissions WHERE status = ? ORDER BY created_at_ms DESC",
                    (rs, i) -> mapSubmissionRow(rs),
                    statusFilter.trim().toUpperCase(Locale.ROOT)
            );
        }
        return jdbc.query(
                "SELECT * FROM branch_submissions ORDER BY created_at_ms DESC",
                (rs, i) -> mapSubmissionRow(rs)
        );
    }

    public long countPendingSubmissions() {
        Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM branch_submissions WHERE status = 'PENDING'", Long.class);
        return cnt != null ? cnt : 0L;
    }

    @Transactional
    public Map<String, Object> approveBranchSubmission(String submissionId, String adminUserId, String note) {
        BranchSubmissionRecord sub = findSubmission(submissionId);
        if (sub == null) throw new IllegalArgumentException("NOT_FOUND:Không tìm thấy hồ sơ đăng ký sân");
        if (!"PENDING".equals(sub.status())) throw new IllegalStateException("CONFLICT:Hồ sơ này đã được xử lý trước đó");

        long nowMs = Instant.now().toEpochMilli();
        String resultBranchId;

        if ("ADD_YARDS".equals(sub.submissionType())) {
            resultBranchId = sub.targetBranchId();
            Map<String, Object> target = findBranch(resultBranchId);
            if (target == null) throw new IllegalStateException("NOT_FOUND:Cơ sở đích không tồn tại");
            List<Map<String, Object>> createdYards = new ArrayList<>();
            for (SubmissionYardInput input : sub.yards()) {
                String yardId = UUID.randomUUID().toString();
                jdbc.update(
                        "INSERT INTO custom_yards(id, branch_id, name, sport_id, hourly_price, created_at_ms) VALUES (?, ?, ?, ?, ?, ?)",
                        yardId, resultBranchId, input.name(), input.sportId(), input.hourlyPrice(), nowMs
                );
                Map<String, Object> yMap = new LinkedHashMap<>();
                yMap.put("id", yardId);
                yMap.put("name", input.name());
                yMap.put("sport_id", input.sportId());
                yMap.put("hourly_price", input.hourlyPrice());
                createdYards.add(yMap);
            }
            appendYardsToBranch(target, createdYards);
        } else {
            resultBranchId = UUID.randomUUID().toString();
            String slugBase = normalizeSearch(sub.name()).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
            if (slugBase.isBlank()) slugBase = "venue";
            String slug = "sport_" + slugBase + "_" + resultBranchId.substring(0, 6);

            List<Map<String, Object>> yardList = new ArrayList<>();
            for (SubmissionYardInput input : sub.yards()) {
                Map<String, Object> yMap = new LinkedHashMap<>();
                yMap.put("id", UUID.randomUUID().toString());
                yMap.put("name", input.name());
                yMap.put("sport_id", input.sportId());
                yMap.put("hourly_price", input.hourlyPrice());
                yardList.add(yMap);
            }

            Map<String, Object> branch = new LinkedHashMap<>();
            branch.put("id", resultBranchId);
            branch.put("slug", slug);
            branch.put("name", sub.name());
            branch.put("address", sub.address());
            branch.put("lat", sub.lat());
            branch.put("lng", sub.lng());
            branch.put("opening_hour", sub.openingHour());
            branch.put("closing_hour", sub.closingHour());
            branch.put("timezone", "Asia/Ho_Chi_Minh");
            branch.put("images", sub.images());
            branch.put("rating", 5.0);
            branch.put("review_count", 0);
            branch.put("rules", sub.rules());
            branch.put("description", sub.description());
            branch.put("yards", yardList);
            recomputeBranchSummary(branch, yardList);

            jdbc.update(
                    "INSERT INTO custom_branches(id, owner_user_id, payload_json, created_at_ms) VALUES (?, ?, ?, ?)",
                    resultBranchId, sub.ownerUserId(), writeJson(branch), nowMs
            );
            branches.add(branch);
            indexBranch(branch);
            grantRole(sub.ownerUserId(), "branch_owner", resultBranchId);
        }

        jdbc.update(
                "UPDATE branch_submissions SET status = 'APPROVED', review_note = ?, reviewed_by = ?, reviewed_at_ms = ? WHERE id = ?",
                note, adminUserId, nowMs, submissionId
        );
        recordAudit(adminUserId, "branch_submission.approve", "branch_submission", submissionId,
                Map.of("type", sub.submissionType(), "branchId", resultBranchId, "ownerUserId", sub.ownerUserId()));
        return Map.of("id", submissionId, "status", "APPROVED", "branchId", resultBranchId);
    }

    @Transactional
    public void rejectBranchSubmission(String submissionId, String adminUserId, String reason) {
        BranchSubmissionRecord sub = findSubmission(submissionId);
        if (sub == null) throw new IllegalArgumentException("NOT_FOUND:Không tìm thấy hồ sơ đăng ký sân");
        if (!"PENDING".equals(sub.status())) throw new IllegalStateException("CONFLICT:Hồ sơ này đã được xử lý trước đó");
        long nowMs = Instant.now().toEpochMilli();
        jdbc.update(
                "UPDATE branch_submissions SET status = 'REJECTED', review_note = ?, reviewed_by = ?, reviewed_at_ms = ? WHERE id = ?",
                reason, adminUserId, nowMs, submissionId
        );
        recordAudit(adminUserId, "branch_submission.reject", "branch_submission", submissionId, Map.of("reason", reason));
    }

    private BranchSubmissionRecord mapSubmissionRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        List<String> rules = readJsonList(rs.getString("rules_json"), new TypeReference<>() {});
        List<String> images = readJsonList(rs.getString("images_json"), new TypeReference<>() {});
        List<Map<String, Object>> rawYards = readJsonList(rs.getString("yards_json"), new TypeReference<>() {});
        List<SubmissionYardInput> yards = rawYards.stream()
                .map(m -> new SubmissionYardInput(
                        Objects.toString(m.get("name"), "Sân 1"),
                        Objects.toString(m.get("sport_id"), "sp-pickleball"),
                        longVal(m.get("hourly_price"), 150000L)
                )).toList();
        long revMs = rs.getLong("reviewed_at_ms");
        Instant revAt = rs.wasNull() ? null : Instant.ofEpochMilli(revMs);
        return new BranchSubmissionRecord(
                rs.getString("id"), rs.getString("submission_type"), rs.getString("target_branch_id"),
                rs.getString("owner_user_id"), rs.getString("name"), rs.getString("address"),
                rs.getDouble("lat"), rs.getDouble("lng"), rs.getInt("opening_hour"), rs.getInt("closing_hour"),
                rs.getString("description"), rules, images, yards, rs.getString("status"),
                rs.getString("review_note"), rs.getString("reviewed_by"),
                Instant.ofEpochMilli(rs.getLong("created_at_ms")), revAt
        );
    }

    private String writeJson(Object obj) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "[]";
        }
    }

    private <T> List<T> readJsonList(String json, TypeReference<List<T>> ref) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return mapper.readValue(json, ref);
        } catch (Exception e) {
            return List.of();
        }
    }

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

    private static void putKey(Map<String, Map<String, Object>> map, Object key, Map<String, Object> val) {
        if (key != null && !key.toString().isBlank()) map.put(key.toString(), val);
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

    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        final double r = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public Map<String, Object> branchWithDistance(Map<String, Object> branch, double userLat, double userLng) {
        Map<String, Object> copy = new LinkedHashMap<>(enrichBranchImages(branch));
        double bLat = number(branch.get("lat"), userLat);
        double bLng = number(branch.get("lng"), userLng);
        double dist = haversineMeters(userLat, userLng, bLat, bLng);
        copy.put("distance_meters", Math.round(dist * 10.0) / 10.0);
        return copy;
    }

    public static double number(Object val, double fallback) {
        return (val instanceof Number n) ? n.doubleValue() : fallback;
    }

    public static long longVal(Object val, long fallback) {
        return (val instanceof Number n) ? n.longValue() : fallback;
    }
}
