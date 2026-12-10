package vn.anta.yard.store;

import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class YardStore {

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

    public record SubmissionYardInput(String name, String sportId, long hourlyPrice) {}

    public record BranchSubmissionRecord(
            String id, String submissionType, String targetBranchId, String ownerUserId,
            String name, String address, double lat, double lng,
            int openingHour, int closingHour, String description,
            List<String> rules, List<String> images, List<SubmissionYardInput> yards,
            String status, String reviewNote, String reviewedBy, Instant createdAt, Instant reviewedAt
    ) {}

    public record ApprovedSubmissionResult(String submissionId, String branchId, String ownerUserId, String submissionType) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private List<Map<String, Object>> sports = List.of();
    private List<Map<String, Object>> baseBranches = List.of();
    private final Map<String, String> sportNameById = new ConcurrentHashMap<>();

    public YardStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    @SuppressWarnings("unchecked")
    public void init() {
        try {
            ClassPathResource res = new ClassPathResource("data/catalog.json");
            List<Map<String, Object>> loaded = new ArrayList<>();
            if (res.exists()) {
                try (InputStream is = res.getInputStream()) {
                    Map<String, Object> root = mapper.readValue(is, new TypeReference<>() {});
                    if (root.get("sports") instanceof List<?> s) sports = (List<Map<String, Object>>) s;
                    if (root.get("branches") instanceof List<?> b) {
                        for (Object item : b) {
                            if (item instanceof Map<?, ?> raw) {
                                loaded.add(Collections.unmodifiableMap(new LinkedHashMap<>((Map<String, Object>) raw)));
                            }
                        }
                    }
                }
            }
            baseBranches = Collections.unmodifiableList(loaded);
            for (Map<String, Object> s : sports) {
                String sid = Objects.toString(s.get("id"), "");
                if (!sid.isBlank()) sportNameById.put(sid, Objects.toString(s.get("name"), sid));
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load catalog.json", e);
        }
    }

    public List<Map<String, Object>> getSports() { return sports; }
    public String sportName(String sportId) { return sportNameById.getOrDefault(sportId, "Thể thao"); }

    /** Builds a fresh multi-instance consistent view merging immutable catalog.json with DB custom branches & yards. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getBranches() {
        List<Map<String, Object>> merged = new ArrayList<>();
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();

        for (Map<String, Object> base : baseBranches) {
            Map<String, Object> copy = deepCopyBranch(base);
            merged.add(copy);
            String id = Objects.toString(copy.get("id"), "");
            if (!id.isBlank()) byId.put(id, copy);
        }

        List<String> customJsons = jdbc.query(
                "SELECT payload_json FROM custom_branches ORDER BY created_at_ms ASC",
                (rs, i) -> rs.getString("payload_json")
        );
        for (String json : customJsons) {
            try {
                Map<String, Object> cb = mapper.readValue(json, new TypeReference<>() {});
                Map<String, Object> copy = deepCopyBranch(cb);
                merged.add(copy);
                String id = Objects.toString(copy.get("id"), "");
                if (!id.isBlank()) byId.put(id, copy);
            } catch (Exception ignored) {
            }
        }

        List<Map<String, Object>> extraYards = jdbc.query(
                "SELECT id, branch_id, name, sport_id, hourly_price FROM custom_yards ORDER BY created_at_ms ASC",
                (rs, i) -> Map.<String, Object>of(
                        "id", rs.getString("id"),
                        "branch_id", rs.getString("branch_id"),
                        "name", rs.getString("name"),
                        "sport_id", rs.getString("sport_id"),
                        "hourly_price", rs.getLong("hourly_price")
                )
        );
        for (Map<String, Object> row : extraYards) {
            Map<String, Object> target = byId.get(Objects.toString(row.get("branch_id"), ""));
            if (target != null) {
                Map<String, Object> y = new LinkedHashMap<>();
                y.put("id", row.get("id"));
                y.put("name", row.get("name"));
                y.put("sport_id", row.get("sport_id"));
                y.put("hourly_price", row.get("hourly_price"));
                appendYardsInPlace(target, List.of(y));
            }
        }
        return merged;
    }

    public Map<String, Object> findBranch(String idOrSlug) {
        if (idOrSlug == null || idOrSlug.isBlank()) return null;
        for (Map<String, Object> b : getBranches()) {
            if (idOrSlug.equals(Objects.toString(b.get("id"), "")) || idOrSlug.equals(Objects.toString(b.get("slug"), ""))) {
                return b;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> findYardWithBranch(String yardId) {
        if (yardId == null || yardId.isBlank()) return null;
        for (Map<String, Object> branch : getBranches()) {
            if (branch.get("yards") instanceof List<?> yards) {
                for (Object yObj : yards) {
                    if (yObj instanceof Map<?, ?> raw && yardId.equals(Objects.toString(raw.get("id"), ""))) {
                        Map<String, Object> enrichedBranch = enrichBranchImages(branch);
                        Map<String, Object> yard = (Map<String, Object>) raw;
                        String sportId = Objects.toString(yard.get("sport_id"), "");
                        String image = null;
                        if (enrichedBranch.get("images") instanceof List<?> imgs && !imgs.isEmpty()) {
                            image = Objects.toString(imgs.get(0), null);
                        }
                        Map<String, Object> info = new LinkedHashMap<>();
                        info.put("yardId", yardId);
                        info.put("yardName", Objects.toString(yard.get("name"), "Sân 1"));
                        info.put("sportId", sportId);
                        info.put("sportName", sportName(sportId));
                        info.put("hourlyPrice", longVal(yard.get("hourly_price"), 150000L));
                        info.put("branchId", Objects.toString(enrichedBranch.get("id"), ""));
                        info.put("branchName", Objects.toString(enrichedBranch.get("name"), "Sân Anta"));
                        info.put("branchAddress", Objects.toString(enrichedBranch.get("address"), ""));
                        info.put("branchTimezone", Objects.toString(enrichedBranch.get("timezone"), "Asia/Ho_Chi_Minh"));
                        info.put("branchImage", image);
                        return info;
                    }
                }
            }
        }
        return null;
    }

    public Map<String, Object> findBranchByYard(String yardId) {
        if (yardId == null || yardId.isBlank()) return null;
        for (Map<String, Object> branch : getBranches()) {
            if (branch.get("yards") instanceof List<?> yards) {
                for (Object yObj : yards) {
                    if (yObj instanceof Map<?, ?> raw && yardId.equals(Objects.toString(raw.get("id"), ""))) {
                        return branch;
                    }
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> deepCopyBranch(Map<String, Object> src) {
        Map<String, Object> copy = new LinkedHashMap<>(src);
        if (src.get("yards") instanceof List<?> rawYards) {
            List<Map<String, Object>> yards = new ArrayList<>();
            for (Object o : rawYards) {
                if (o instanceof Map<?, ?> m) yards.add(new LinkedHashMap<>((Map<String, Object>) m));
            }
            copy.put("yards", yards);
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private void appendYardsInPlace(Map<String, Object> branch, List<Map<String, Object>> newYards) {
        List<Map<String, Object>> yards = new ArrayList<>();
        if (branch.get("yards") instanceof List<?> existing) {
            for (Object o : existing) {
                if (o instanceof Map<?, ?> m) yards.add((Map<String, Object>) m);
            }
        }
        for (Map<String, Object> y : newYards) {
            String yId = Objects.toString(y.get("id"), "");
            if (yards.stream().noneMatch(e -> yId.equals(Objects.toString(e.get("id"), "")))) {
                yards.add(y);
            }
        }
        branch.put("yards", yards);
        recomputeBranchSummary(branch, yards);
    }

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
                    .findFirst().orElse(null);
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

    // ---- Media Assets ----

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

    public void markMediaClean(String id) { jdbc.update("UPDATE media_assets SET status = 'CLEAN' WHERE id = ?", id); }
    public void deleteMediaAsset(String id) { jdbc.update("DELETE FROM media_assets WHERE id = ?", id); }

    public List<String> listBranchCleanMediaUrls(String branchId) {
        return jdbc.query(
                "SELECT url FROM media_assets WHERE branch_id = ? AND status = 'CLEAN' ORDER BY created_at_ms DESC",
                (rs, i) -> rs.getString("url"),
                branchId
        );
    }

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

    // ---- Court Blocks ----

    public boolean hasBlockConflict(String yardId, long startMs, long endMs) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM court_blocks WHERE yard_id = ? AND starts_at_ms < ? AND ends_at_ms > ?",
                Integer.class, yardId, endMs, startMs
        );
        return count != null && count > 0;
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

    public void deleteBlock(String id) { jdbc.update("DELETE FROM court_blocks WHERE id = ?", id); }

    // ---- Branch & Yard Submissions ----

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
        return jdbc.query("SELECT * FROM branch_submissions ORDER BY created_at_ms DESC", (rs, i) -> mapSubmissionRow(rs));
    }

    public long countPendingSubmissions() {
        Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM branch_submissions WHERE status = 'PENDING'", Long.class);
        return cnt != null ? cnt : 0L;
    }

    @Transactional
    public ApprovedSubmissionResult approveBranchSubmission(String submissionId, String adminUserId, String note) {
        BranchSubmissionRecord sub = findSubmission(submissionId);
        if (sub == null) throw new IllegalArgumentException("NOT_FOUND:Không tìm thấy hồ sơ đăng ký sân");
        if (!"PENDING".equals(sub.status())) throw new IllegalStateException("CONFLICT:Hồ sơ này đã được xử lý trước đó");

        long nowMs = Instant.now().toEpochMilli();
        String resultBranchId;

        if ("ADD_YARDS".equals(sub.submissionType())) {
            resultBranchId = sub.targetBranchId();
            if (findBranch(resultBranchId) == null) throw new IllegalStateException("NOT_FOUND:Cơ sở đích không tồn tại");
            for (SubmissionYardInput input : sub.yards()) {
                String yardId = UUID.randomUUID().toString();
                jdbc.update(
                        "INSERT INTO custom_yards(id, branch_id, name, sport_id, hourly_price, created_at_ms) VALUES (?, ?, ?, ?, ?, ?)",
                        yardId, resultBranchId, input.name(), input.sportId(), input.hourlyPrice(), nowMs
                );
            }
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
        }

        jdbc.update(
                "UPDATE branch_submissions SET status = 'APPROVED', review_note = ?, reviewed_by = ?, reviewed_at_ms = ? WHERE id = ?",
                note, adminUserId, nowMs, submissionId
        );
        return new ApprovedSubmissionResult(submissionId, resultBranchId, sub.ownerUserId(), sub.submissionType());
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
        try { return mapper.writeValueAsString(obj); } catch (Exception e) { return "[]"; }
    }

    private <T> List<T> readJsonList(String json, TypeReference<List<T>> ref) {
        if (json == null || json.isBlank()) return List.of();
        try { return mapper.readValue(json, ref); } catch (Exception e) { return List.of(); }
    }

    public Map<String, Object> branchWithDistance(Map<String, Object> branch, double userLat, double userLng) {
        Map<String, Object> copy = new LinkedHashMap<>(enrichBranchImages(branch));
        double bLat = number(branch.get("lat"), userLat);
        double bLng = number(branch.get("lng"), userLng);
        double dist = haversineMeters(userLat, userLng, bLat, bLng);
        copy.put("distance_meters", Math.round(dist * 10.0) / 10.0);
        return copy;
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

    public static double number(Object val, double fallback) {
        return (val instanceof Number n) ? n.doubleValue() : fallback;
    }

    public static long longVal(Object val, long fallback) {
        return (val instanceof Number n) ? n.longValue() : fallback;
    }
}
