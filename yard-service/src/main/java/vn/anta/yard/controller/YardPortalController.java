package vn.anta.yard.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.yard.client.MeshClients;
import vn.anta.yard.store.YardStore;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Owner & Admin portal endpoints owned by YARD-SERVICE (branches, courts, schedule, blocks, submissions). */
@RestController
@RequestMapping("/api/v1")
public class YardPortalController {

    private final YardStore store;
    private final MeshClients mesh;

    public YardPortalController(YardStore store, MeshClients mesh) {
        this.store = store;
        this.mesh = mesh;
    }

    // ---- Admin Branch & Submission Management ----

    @GetMapping("/admin/branches")
    public ResponseEntity<Map<String, Object>> adminBranches(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return YardStore.unauthorized();
        if (!admin.admin()) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");
        List<Map<String, Object>> list = store.getBranches().stream()
                .map(b -> Map.<String, Object>of("id", Objects.toString(b.get("id"), ""), "name", Objects.toString(b.get("name"), "")))
                .toList();
        return ResponseEntity.ok(Map.of("data", list));
    }

    @GetMapping("/admin/submissions")
    public ResponseEntity<Map<String, Object>> adminSubmissions(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam(required = false) String status
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return YardStore.unauthorized();
        if (!admin.admin()) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");
        List<YardStore.BranchSubmissionRecord> list = store.listSubmissions(status);
        Map<String, Map<String, Object>> owners = mesh.batchUsers(list.stream().map(YardStore.BranchSubmissionRecord::ownerUserId).distinct().toList());
        return ResponseEntity.ok(Map.of("data", list.stream().map(s -> toSubmissionMap(s, owners)).toList()));
    }

    @PostMapping("/admin/submissions/{id}/approve")
    public ResponseEntity<Map<String, Object>> adminApproveSubmission(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return YardStore.unauthorized();
        if (!admin.admin()) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");
        String note = req != null && req.get("note") != null ? Objects.toString(req.get("note"), "").trim() : "Đã duyệt đưa lên hệ thống";
        try {
            YardStore.ApprovedSubmissionResult res = store.approveBranchSubmission(id, admin.id(), note.isEmpty() ? "Đã duyệt đưa lên hệ thống" : note);
            if ("NEW_BRANCH".equals(res.submissionType())) {
                mesh.grantRole(res.ownerUserId(), "branch_owner", res.branchId());
            }
            mesh.recordAudit(admin.id(), "branch_submission.approve", "branch_submission", id,
                    Map.of("type", res.submissionType(), "branchId", res.branchId(), "ownerUserId", res.ownerUserId()));
            return ResponseEntity.ok(Map.of("data", Map.of("id", res.submissionId(), "status", "APPROVED", "branchId", res.branchId())));
        } catch (IllegalArgumentException ex) {
            return YardStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy hồ sơ đăng ký sân");
        } catch (IllegalStateException ex) {
            return YardStore.error(HttpStatus.CONFLICT, "CONFLICT", ex.getMessage());
        }
    }

    @PostMapping("/admin/submissions/{id}/reject")
    public ResponseEntity<Map<String, Object>> adminRejectSubmission(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal admin = mesh.resolveUser(auth);
        if (admin == null) return YardStore.unauthorized();
        if (!admin.admin()) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");
        String reason = req != null ? Objects.toString(req.get("reason"), "").trim() : "";
        if (reason.isEmpty()) return YardStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Vui lòng nhập lý do từ chối");
        try {
            store.rejectBranchSubmission(id, admin.id(), reason);
            mesh.recordAudit(admin.id(), "branch_submission.reject", "branch_submission", id, Map.of("reason", reason));
            return ResponseEntity.ok(Map.of("data", Map.of("id", id, "status", "REJECTED")));
        } catch (IllegalArgumentException ex) {
            return YardStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy hồ sơ đăng ký sân");
        } catch (IllegalStateException ex) {
            return YardStore.error(HttpStatus.CONFLICT, "CONFLICT", ex.getMessage());
        }
    }

    // ---- Owner Branch, Court, Block & Submission Management ----

    @GetMapping("/owner/branches")
    public ResponseEntity<Map<String, Object>> ownerBranches(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return YardStore.unauthorized();
        List<Map<String, Object>> branches = (user.admin() || user.globalOwner())
                ? store.getBranches()
                : store.getBranches().stream().filter(b -> user.managedBranchIds().contains(Objects.toString(b.get("id"), ""))).toList();
        List<Map<String, Object>> result = branches.stream()
                .map(b -> Map.<String, Object>of("id", Objects.toString(b.get("id"), ""), "name", Objects.toString(b.get("name"), "")))
                .toList();
        return ResponseEntity.ok(Map.of("data", result));
    }

    @GetMapping("/owner/submissions")
    public ResponseEntity<Map<String, Object>> ownerSubmissions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return YardStore.unauthorized();
        Map<String, Map<String, Object>> selfMap = Map.of(user.id(), Map.of("displayName", user.displayName(), "identifier", user.identifier()));
        List<Map<String, Object>> rows = store.listSubmissionsByOwner(user.id()).stream()
                .map(s -> toSubmissionMap(s, selfMap))
                .toList();
        return ResponseEntity.ok(Map.of("data", rows));
    }

    @PostMapping("/owner/submissions")
    public ResponseEntity<Map<String, Object>> createOwnerSubmission(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return YardStore.unauthorized();
        if (req == null) return YardStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu thông tin đăng ký sân");

        String type = Objects.toString(req.get("submissionType"), "NEW_BRANCH").trim().toUpperCase(Locale.ROOT);
        if (!"NEW_BRANCH".equals(type) && !"ADD_YARDS".equals(type)) {
            return YardStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Loại đăng ký không hợp lệ");
        }

        String targetBranchId = req.get("targetBranchId") != null ? Objects.toString(req.get("targetBranchId"), "").trim() : null;
        if ("ADD_YARDS".equals(type)) {
            if (targetBranchId == null || targetBranchId.isEmpty()) {
                return YardStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Vui lòng chọn cơ sở muốn thêm sân");
            }
            if (!user.canManageBranch(targetBranchId)) {
                return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền quản lý cơ sở này");
            }
            if (store.findBranch(targetBranchId) == null) {
                return YardStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy cơ sở");
            }
        }

        String name = Objects.toString(req.get("name"), "").trim();
        String address = Objects.toString(req.get("address"), "").trim();
        if ("ADD_YARDS".equals(type)) {
            Map<String, Object> target = store.findBranch(targetBranchId);
            if (name.isEmpty()) name = Objects.toString(target.get("name"), "Cơ sở Anta");
            if (address.isEmpty()) address = Objects.toString(target.get("address"), "");
        }
        if (name.isEmpty() || address.isEmpty()) {
            return YardStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Vui lòng nhập đầy đủ tên cơ sở và địa chỉ");
        }

        double lat = YardStore.number(req.get("lat"), 10.7721);
        double lng = YardStore.number(req.get("lng"), 106.6951);
        int openHour = (int) YardStore.longVal(req.get("openingHour"), 6);
        int closeHour = (int) YardStore.longVal(req.get("closingHour"), 22);
        if (openHour < 0 || openHour > 23 || closeHour <= openHour || closeHour > 24) {
            return YardStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Giờ mở cửa và đóng cửa không hợp lệ");
        }

        String description = Objects.toString(req.get("description"), "").trim();
        List<String> rules = new ArrayList<>();
        if (req.get("rules") instanceof List<?> rawRules) {
            for (Object r : rawRules) {
                String txt = Objects.toString(r, "").trim();
                if (!txt.isEmpty()) rules.add(txt);
            }
        }
        if (rules.isEmpty() && "NEW_BRANCH".equals(type)) {
            rules.add("Vui lòng có mặt trước giờ chơi 10 phút để nhận sân");
            rules.add("Mang giày thể thao phù hợp mặt sân");
        }

        List<String> images = new ArrayList<>();
        if (req.get("images") instanceof List<?> rawImages) {
            for (Object img : rawImages) {
                String u = Objects.toString(img, "").trim();
                if (u.startsWith("https://") || u.startsWith("http://")) images.add(u);
            }
        }

        List<YardStore.SubmissionYardInput> yards = new ArrayList<>();
        if (req.get("yards") instanceof List<?> rawYards) {
            for (Object yObj : rawYards) {
                if (yObj instanceof Map<?, ?> ym) {
                    String yName = Objects.toString(ym.get("name"), "").trim();
                    String sportId = Objects.toString(ym.get("sportId"), "sp-pickleball").trim();
                    long price = YardStore.longVal(ym.get("hourlyPrice"), 0L);
                    if (!yName.isEmpty() && price >= 10000L) {
                        yards.add(new YardStore.SubmissionYardInput(yName, sportId, price));
                    }
                }
            }
        }
        if (yards.isEmpty()) {
            return YardStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Cần ít nhất 1 sân con với tên sân và giá theo giờ tối thiểu 10.000 đ");
        }

        String subId = "sub-" + UUID.randomUUID().toString().substring(0, 8);
        YardStore.BranchSubmissionRecord created = store.saveBranchSubmission(new YardStore.BranchSubmissionRecord(
                subId, type, targetBranchId, user.id(), name, address, lat, lng,
                openHour, closeHour, description, rules, images, yards,
                "PENDING", null, null, Instant.now(), null
        ));
        mesh.recordAudit(user.id(), "branch_submission.create", "branch_submission", subId,
                Map.of("type", type, "name", name, "yardCount", yards.size()));
        Map<String, Map<String, Object>> selfMap = Map.of(user.id(), Map.of("displayName", user.displayName(), "identifier", user.identifier()));
        return ResponseEntity.ok(Map.of("data", toSubmissionMap(created, selfMap)));
    }

    @GetMapping("/owner/branches/{branchId}/courts")
    public ResponseEntity<Map<String, Object>> ownerBranchCourts(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String branchId
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return YardStore.unauthorized();
        if (!user.canManageBranch(branchId)) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền quản lý cơ sở này");
        Map<String, Object> branch = store.findBranch(branchId);
        if (branch == null) return YardStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy cơ sở");

        List<Map<String, Object>> courts = new ArrayList<>();
        if (branch.get("yards") instanceof List<?> rawYards) {
            for (Object yObj : rawYards) {
                if (yObj instanceof Map<?, ?> y) {
                    String sid = Objects.toString(y.get("sport_id"), "");
                    courts.add(Map.of(
                            "id", Objects.toString(y.get("id"), ""),
                            "name", Objects.toString(y.get("name"), "Sân"),
                            "sport_id", sid,
                            "sport_name", store.sportName(sid),
                            "hourly_price", YardStore.longVal(y.get("hourly_price"), 150000L)
                    ));
                }
            }
        }
        Map<String, Map<String, Object>> selfMap = Map.of(user.id(), Map.of("displayName", user.displayName(), "identifier", user.identifier()));
        List<Map<String, Object>> pendingAdditions = store.listSubmissionsByOwner(user.id()).stream()
                .filter(s -> "ADD_YARDS".equals(s.submissionType()) && branchId.equals(s.targetBranchId()))
                .map(s -> toSubmissionMap(s, selfMap))
                .toList();
        return ResponseEntity.ok(Map.of("data", Map.of(
                "branch", Map.of("id", Objects.toString(branch.get("id"), branchId), "name", Objects.toString(branch.get("name"), ""), "address", Objects.toString(branch.get("address"), "")),
                "courts", courts,
                "submissions", pendingAdditions
        )));
    }

    @GetMapping("/owner/courts/schedule")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> ownerSchedule(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam String branchId,
            @RequestParam String date,
            @RequestParam(required = false) String sportId,
            @RequestParam(required = false) String courtId
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return YardStore.unauthorized();
        if (!user.canManageBranch(branchId)) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền quản lý cơ sở này");
        Map<String, Object> branch = store.findBranch(branchId);
        if (branch == null) return YardStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy cơ sở");

        String tz = Objects.toString(branch.get("timezone"), "Asia/Ho_Chi_Minh");
        int openHour = (int) YardStore.longVal(branch.get("opening_hour"), 6);
        int closeHour = (int) YardStore.longVal(branch.get("closing_hour"), 22);
        if (closeHour <= openHour) closeHour = 24;

        List<Map<String, Object>> rawYards = (branch.get("yards") instanceof List<?> list) ? (List<Map<String, Object>>) list : List.of();
        List<Map<String, Object>> courts = rawYards.stream()
                .filter(y -> sportId == null || sportId.isBlank() || sportId.equals(Objects.toString(y.get("sport_id"), "")))
                .filter(y -> courtId == null || courtId.isBlank() || courtId.equals(Objects.toString(y.get("id"), "")))
                .map(y -> Map.<String, Object>of(
                        "court_id", Objects.toString(y.get("id"), ""),
                        "name", Objects.toString(y.get("name"), "Sân 1"),
                        "sport_id", Objects.toString(y.get("sport_id"), "sp-multi"),
                        "sport_name", store.sportName(Objects.toString(y.get("sport_id"), ""))
                )).toList();

        LocalDate targetDate = LocalDate.parse(date);
        List<Map<String, Object>> bookings = mesh.fetchBranchBookingsForDate(branchId, date, tz);
        List<Map<String, Object>> blocks = store.listBlocksByBranch(branchId).stream()
                .filter(blk -> blk.startsAt().atZone(ZoneId.of(tz)).toLocalDate().equals(targetDate))
                .map(YardStore.BlockRecord::toMap)
                .toList();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("branch", Map.of(
                "id", branchId,
                "name", Objects.toString(branch.get("name"), ""),
                "openingHour", openHour,
                "closingHour", closeHour,
                "timezone", tz
        ));
        data.put("courts", courts);
        data.put("bookings", bookings);
        data.put("blocks", blocks);
        return ResponseEntity.ok(Map.of("data", data));
    }

    @PostMapping("/owner/courts/{courtId}/blocks")
    public ResponseEntity<Map<String, Object>> createBlock(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String courtId,
            @RequestBody Map<String, Object> req
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return YardStore.unauthorized();
        Map<String, Object> branch = store.findBranchByYard(courtId);
        if (branch == null) return YardStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy sân");
        String branchId = Objects.toString(branch.get("id"), "");
        if (!user.canManageBranch(branchId)) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Bạn không có quyền quản lý cơ sở này");

        Instant startsAt = Instant.parse(Objects.toString(req.get("startsAt")));
        Instant endsAt = Instant.parse(Objects.toString(req.get("endsAt")));
        String reason = Objects.toString(req.get("reason"), "Bảo trì sân");
        String id = "blk-" + UUID.randomUUID().toString().substring(0, 8);
        YardStore.BlockRecord block = new YardStore.BlockRecord(id, branchId, courtId, startsAt, endsAt, reason);
        store.saveBlock(block);
        return ResponseEntity.ok(Map.of("data", block.toMap()));
    }

    @DeleteMapping("/owner/blocks/{id}")
    public ResponseEntity<Map<String, Object>> deleteBlock(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String id
    ) {
        MeshClients.AuthPrincipal user = mesh.resolveUser(auth);
        if (user == null) return YardStore.unauthorized();
        YardStore.BlockRecord blk = store.findBlock(id);
        if (blk == null) return YardStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Không tìm thấy khung giờ khóa");
        if (!user.canManageBranch(blk.branchId())) return YardStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Không có quyền");
        store.deleteBlock(id);
        return ResponseEntity.ok(Map.of("data", Map.of("released", true)));
    }

    private Map<String, Object> toSubmissionMap(YardStore.BranchSubmissionRecord s, Map<String, Map<String, Object>> owners) {
        Map<String, Object> owner = owners.get(s.ownerUserId());
        Map<String, Object> targetBranch = s.targetBranchId() != null ? store.findBranch(s.targetBranchId()) : null;
        List<Map<String, Object>> yardItems = s.yards().stream().map(y -> Map.<String, Object>of(
                "name", y.name(),
                "sport_id", y.sportId(),
                "sport_name", store.sportName(y.sportId()),
                "hourly_price", y.hourlyPrice()
        )).toList();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id());
        m.put("submission_type", s.submissionType());
        m.put("target_branch_id", s.targetBranchId());
        m.put("target_branch_name", targetBranch != null ? Objects.toString(targetBranch.get("name"), s.name()) : null);
        m.put("owner_user_id", s.ownerUserId());
        m.put("owner_name", owner != null ? Objects.toString(owner.get("displayName"), "Chủ sân") : "Chủ sân");
        m.put("owner_identifier", owner != null ? Objects.toString(owner.get("identifier"), s.ownerUserId()) : s.ownerUserId());
        m.put("name", s.name());
        m.put("address", s.address());
        m.put("lat", s.lat());
        m.put("lng", s.lng());
        m.put("opening_hour", s.openingHour());
        m.put("closing_hour", s.closingHour());
        m.put("description", s.description());
        m.put("rules", s.rules());
        m.put("images", s.images());
        m.put("yards", yardItems);
        m.put("status", s.status());
        m.put("review_note", s.reviewNote());
        m.put("reviewed_by", s.reviewedBy());
        m.put("created_at", s.createdAt().toString());
        m.put("reviewed_at", s.reviewedAt() != null ? s.reviewedAt().toString() : null);
        return m;
    }
}
