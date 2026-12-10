package vn.anta.auth.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import vn.anta.auth.client.YardLookupClient;
import vn.anta.auth.security.DevToolsGuard;
import vn.anta.auth.service.EmailService;
import vn.anta.auth.store.AuthStore;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class AuthController {

    private static final int MAX_OTP_ATTEMPTS = 5;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Value("${server.port:8085}")
    private int port;

    @Value("${spring.application.name:AUTH-SERVICE}")
    private String serviceName;

    private final AuthStore store;
    private final EmailService emailService;
    private final DevToolsGuard devTools;
    private final YardLookupClient yardClient;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AuthController(AuthStore store, EmailService emailService, DevToolsGuard devTools, YardLookupClient yardClient) {
        this.store = store;
        this.emailService = emailService;
        this.devTools = devTools;
        this.yardClient = yardClient;
    }

    @GetMapping("/auth/instance-info")
    public Map<String, Object> getInstanceInfo() {
        return Map.of(
                "serviceName", serviceName,
                "port", port,
                "instanceId", serviceName + ":" + port,
                "status", "UP"
        );
    }

    @GetMapping({"/public/config", "/config"})
    public Map<String, Object> getConfig() {
        String googleClientId = Optional.ofNullable(System.getenv("GOOGLE_CLIENT_ID"))
                .filter(s -> !s.isBlank())
                .map(String::trim)
                .orElse(null);
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("googleClientId", googleClientId);
        cfg.put("feedbackEmail", "hotro@anta.vn");
        cfg.put("features", Map.of("sandboxPayment", devTools.isEnabled()));
        return Map.of("data", cfg);
    }

    @GetMapping("/public/content/{slug}")
    public Map<String, Object> getContent(@PathVariable String slug) {
        String title = "terms".equalsIgnoreCase(slug) ? "Điều khoản dịch vụ Anta Sports" : "Thông tin Anta Sports";
        String body = """
                Chào mừng bạn đến với Anta - Nền tảng đặt sân thể thao trực tuyến.
                1. Vui lòng có mặt trước giờ chơi 10 phút để làm thủ tục nhận sân.
                2. Hủy lịch trước giờ chơi tối thiểu 2 giờ qua ứng dụng.
                3. Hỗ trợ kỹ thuật: hotro@anta.vn
                """;
        return Map.of("data", Map.of("title", title, "body", body));
    }

    @PostMapping({"/public/auth/otp/send", "/public/auth/code", "/auth/code"})
    public Map<String, Object> sendOtp(@RequestBody(required = false) Map<String, Object> req) {
        String identifier = req != null ? Objects.toString(req.get("identifier"), "").trim() : "";
        String purpose = req != null ? Objects.toString(req.get("purpose"), "register") : "register";
        String challengeId = "challenge-" + UUID.randomUUID();
        String code = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        Instant expiresAt = Instant.now().plus(15, ChronoUnit.MINUTES);
        store.saveOtpChallenge(challengeId, identifier, code, expiresAt);

        boolean emailed = identifier.contains("@") && emailService.sendOtpEmail(identifier, code, purpose);
        String delivery = emailed ? "provider" : "development-only";

        return Map.of("data", Map.of(
                "challengeId", challengeId,
                "expiresAt", expiresAt.toString(),
                "delivery", delivery
        ));
    }

    @GetMapping("/dev/otp/{challengeId}")
    public ResponseEntity<Map<String, Object>> getDevOtp(
            @RequestHeader(value = DevToolsGuard.HEADER_DEV_KEY, required = false) String devKey,
            @PathVariable String challengeId
    ) {
        ResponseEntity<Map<String, Object>> denied = devTools.checkDevAccess(devKey);
        if (denied != null) return denied;
        AuthStore.OtpRecord otp = store.findOtpChallenge(challengeId);
        if (otp == null) {
            return AuthStore.error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Mã thử nghiệm không tồn tại hoặc đã hết hạn");
        }
        return ResponseEntity.ok(Map.of("data", Map.of("code", otp.code())));
    }

    @PostMapping({"/public/auth/otp/verify", "/public/auth/verify", "/auth/verify"})
    public ResponseEntity<Map<String, Object>> verifyOtp(@RequestBody(required = false) Map<String, Object> req) {
        String challengeId = req != null ? Objects.toString(req.get("challengeId"), "") : "";
        String code = req != null ? Objects.toString(req.get("code"), "").trim() : "";
        AuthStore.OtpRecord otp = store.findOtpChallenge(challengeId);
        if (otp == null) {
            return AuthStore.error(HttpStatus.BAD_REQUEST, "OTP_EXPIRED", "Phiên xác thực đã hết hạn");
        }
        if (!DevToolsGuard.constantTimeEquals(otp.code(), code)) {
            boolean lockedOut = store.recordFailedOtpAttempt(challengeId, MAX_OTP_ATTEMPTS);
            if (lockedOut) {
                return AuthStore.error(HttpStatus.TOO_MANY_REQUESTS, "OTP_TOO_MANY_ATTEMPTS", "Nhập sai quá nhiều lần, vui lòng yêu cầu mã mới");
            }
            return AuthStore.error(HttpStatus.BAD_REQUEST, "OTP_INVALID", "Mã xác thực không chính xác");
        }
        if (!store.consumeOtpChallenge(challengeId)) {
            return AuthStore.error(HttpStatus.BAD_REQUEST, "OTP_EXPIRED", "Phiên xác thực đã được sử dụng hoặc hết hạn");
        }
        String token = "verify-token-" + UUID.randomUUID();
        store.saveVerificationToken(token, otp.identifier());
        return ResponseEntity.ok(Map.of("data", Map.of("verificationToken", token)));
    }

    @PostMapping({"/public/auth/register", "/auth/register"})
    public ResponseEntity<Map<String, Object>> register(@RequestBody(required = false) Map<String, Object> req) {
        return AuthStore.error(HttpStatus.FORBIDDEN, "REGISTRATION_DISABLED", "Ứng dụng hiện chỉ hỗ trợ đăng nhập bằng Google");
    }

    @PostMapping({"/public/auth/login", "/auth/login"})
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) Map<String, Object> req) {
        String identifier = req != null ? Objects.toString(req.get("identifier"), "").trim() : "";
        String password = req != null ? Objects.toString(req.get("password"), "") : "";
        if (identifier.isEmpty()) {
            return AuthStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Vui lòng nhập email hoặc số điện thoại");
        }
        AuthStore.UserRecord user = store.findUserByIdentifier(identifier);
        if (user == null || !store.verifyPassword(password, user)) {
            return AuthStore.error(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Sai tài khoản hoặc mật khẩu");
        }
        return ResponseEntity.ok(Map.of("data", store.issueTokenBundle(user)));
    }

    @PostMapping({"/public/auth/refresh", "/auth/refresh"})
    public ResponseEntity<Map<String, Object>> refresh(@RequestBody(required = false) Map<String, Object> req) {
        String refreshToken = req != null ? Objects.toString(req.get("refreshToken"), "") : "";
        AuthStore.UserRecord user = store.resolveRefreshToken(refreshToken);
        if (user == null) return AuthStore.unauthorized();
        store.revokeToken(refreshToken);
        return ResponseEntity.ok(Map.of("data", store.issueTokenBundle(user)));
    }

    @PostMapping({"/public/auth/social", "/auth/social"})
    public ResponseEntity<Map<String, Object>> socialLogin(@RequestBody(required = false) Map<String, Object> req) {
        String idToken = req != null ? Objects.toString(req.get("idToken"), "").trim() : "";
        String expectedAud = System.getenv("GOOGLE_CLIENT_ID");
        String email = "google_user@anta.vn";
        String name = "VĐV Anta Sports";

        if (idToken.isEmpty()) {
            if (expectedAud != null && !expectedAud.isBlank()) {
                return AuthStore.error(HttpStatus.UNAUTHORIZED, "INVALID_SOCIAL_TOKEN", "Thiếu mã xác thực Google");
            }
        } else {
            try {
                String url = "https://oauth2.googleapis.com/tokeninfo?id_token=" + URLEncoder.encode(idToken, StandardCharsets.UTF_8);
                HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    return AuthStore.error(HttpStatus.UNAUTHORIZED, "INVALID_SOCIAL_TOKEN", "Google chưa xác nhận được tài khoản");
                }
                Map<String, Object> claims = mapper.readValue(response.body(), new TypeReference<>() {});
                if (expectedAud != null && !expectedAud.isBlank()) {
                    String aud = Objects.toString(claims.get("aud"), "").trim();
                    boolean audMatched = Arrays.stream(expectedAud.split(","))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .anyMatch(s -> s.equals(aud));
                    if (!audMatched) {
                        return AuthStore.error(HttpStatus.UNAUTHORIZED, "INVALID_SOCIAL_TOKEN", "Token Google không khớp ứng dụng");
                    }
                }
                if ("false".equalsIgnoreCase(Objects.toString(claims.get("email_verified"), "true"))) {
                    return AuthStore.error(HttpStatus.UNAUTHORIZED, "UNSUPPORTED_SOCIAL_IDENTITY", "Tài khoản Google này chưa xác minh email");
                }
                email = Objects.toString(claims.get("email"), email).trim();
                name = Objects.toString(claims.get("name"), email).trim();
            } catch (Exception ex) {
                return AuthStore.error(HttpStatus.UNAUTHORIZED, "INVALID_SOCIAL_TOKEN", "Không xác minh được tài khoản Google");
            }
        }

        AuthStore.UserRecord user = store.findUserByIdentifier(email);
        if (user == null) {
            user = store.createUser("user-gg-" + UUID.randomUUID().toString().substring(0, 8), email, name, "", false);
        }
        return ResponseEntity.ok(Map.of("data", store.issueTokenBundle(user)));
    }

    @PostMapping("/public/auth/reset-password")
    public ResponseEntity<Map<String, Object>> resetPassword(@RequestBody(required = false) Map<String, Object> req) {
        String identifier = req != null ? Objects.toString(req.get("identifier"), "").trim() : "";
        String password = req != null ? Objects.toString(req.get("password"), "") : "";
        String vToken = req != null ? Objects.toString(req.get("verificationToken"), "") : "";
        if (!store.consumeVerificationToken(vToken, identifier)) {
            return AuthStore.error(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION_TOKEN", "Mã xác thực không hợp lệ");
        }
        AuthStore.UserRecord old = store.findUserByIdentifier(identifier);
        if (old == null) {
            return AuthStore.error(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "Không tìm thấy tài khoản");
        }
        store.updateUserPassword(old.id(), password);
        return ResponseEntity.ok(Map.of("data", Map.of("ok", true)));
    }

    @PostMapping("/auth/logout")
    public Map<String, Object> logout(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        if (auth != null && auth.startsWith("Bearer ")) {
            store.revokeToken(auth.substring(7).trim());
        }
        return Map.of("data", Map.of("ok", true));
    }

    @GetMapping({"/users/me", "/user/me"})
    public ResponseEntity<Map<String, Object>> me(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        AuthStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AuthStore.unauthorized();
        return ResponseEntity.ok(Map.of("data", AuthStore.userMap(user)));
    }

    @PatchMapping({"/users/me", "/user/me"})
    public ResponseEntity<Map<String, Object>> rename(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        AuthStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AuthStore.unauthorized();
        String displayName = req != null ? Objects.toString(req.get("displayName"), user.displayName()).trim() : user.displayName();
        AuthStore.UserRecord updated = store.updateUserDisplayName(user.id(), displayName);
        return ResponseEntity.ok(Map.of("data", AuthStore.userMap(updated)));
    }

    @DeleteMapping({"/users/me", "/user/me"})
    public ResponseEntity<Map<String, Object>> deleteAccount(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        AuthStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AuthStore.unauthorized();
        store.deleteUser(user.id());
        if (auth != null && auth.startsWith("Bearer ")) {
            store.revokeToken(auth.substring(7).trim());
        }
        return ResponseEntity.ok(Map.of("data", Map.of("deleted", true)));
    }

    @GetMapping({"/users/me/favorites", "/user/me/favorites"})
    public ResponseEntity<Map<String, Object>> favorites(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        AuthStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AuthStore.unauthorized();
        List<String> ids = store.favoriteIds(user.id());
        return ResponseEntity.ok(Map.of("data", yardClient.fetchBranchesBatch(ids)));
    }

    @PostMapping("/users/me/favorites/{venueId}")
    public ResponseEntity<Map<String, Object>> addFavorite(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String venueId
    ) {
        AuthStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AuthStore.unauthorized();
        store.addFavorite(user.id(), venueId);
        return ResponseEntity.ok(Map.of("data", Map.of("favorite", true)));
    }

    @DeleteMapping("/users/me/favorites/{venueId}")
    public ResponseEntity<Map<String, Object>> removeFavorite(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable String venueId
    ) {
        AuthStore.UserRecord user = store.resolveUser(auth);
        if (user == null) return AuthStore.unauthorized();
        store.removeFavorite(user.id(), venueId);
        return ResponseEntity.ok(Map.of("data", Map.of("favorite", false)));
    }

    // ---- Admin User, Role & Audit Endpoints ----

    @GetMapping("/admin/users")
    public ResponseEntity<Map<String, Object>> adminUsers(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestParam(required = false) String q
    ) {
        if (requireAdmin(auth) == null) return adminDenied(auth);
        String normQ = (q != null && !q.isBlank()) ? AuthStore.normalizeSearch(q) : null;
        List<Map<String, Object>> rows = store.listAllUsers().stream()
                .filter(u -> normQ == null
                        || AuthStore.normalizeSearch(u.identifier()).contains(normQ)
                        || AuthStore.normalizeSearch(u.displayName()).contains(normQ)
                        || u.id().toLowerCase(Locale.ROOT).contains(normQ))
                .map(u -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", u.id());
                    row.put("identifier", u.identifier());
                    row.put("display_name", u.displayName());
                    row.put("status", u.status());
                    row.put("roles", store.rolesFor(u.id()).stream().map(r -> {
                        Map<String, Object> rm = new LinkedHashMap<>();
                        rm.put("role", r.role());
                        rm.put("branchId", r.branchId());
                        return rm;
                    }).toList());
                    row.put("created_at", u.createdAt().toString());
                    return row;
                }).toList();
        return ResponseEntity.ok(Map.of("data", rows));
    }

    @PostMapping("/admin/roles")
    public ResponseEntity<Map<String, Object>> grantRole(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody Map<String, Object> req
    ) {
        AuthStore.UserRecord actor = requireAdmin(auth);
        if (actor == null) return adminDenied(auth);
        String userId = Objects.toString(req.get("userId"), "");
        String role = Objects.toString(req.get("role"), "");
        String branchId = req.get("branchId") != null ? Objects.toString(req.get("branchId")) : null;
        if (store.findUserById(userId) == null || role.isBlank()) {
            return AuthStore.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Thiếu userId hoặc role");
        }
        store.grantRole(userId, role, branchId);
        store.recordAudit(actor.id(), "role.grant", "user", userId, Map.of("role", role, "branchId", Objects.toString(branchId, "")));
        return ResponseEntity.ok(Map.of("data", Map.of("ok", true)));
    }

    @DeleteMapping("/admin/roles")
    public ResponseEntity<Map<String, Object>> revokeRole(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody Map<String, Object> req
    ) {
        AuthStore.UserRecord actor = requireAdmin(auth);
        if (actor == null) return adminDenied(auth);
        String userId = Objects.toString(req.get("userId"), "");
        String role = Objects.toString(req.get("role"), "");
        String branchId = req.get("branchId") != null ? Objects.toString(req.get("branchId")) : null;
        if ("admin".equalsIgnoreCase(role) && userId.equals(actor.id()) && store.countAdmins() <= 1) {
            return AuthStore.error(HttpStatus.CONFLICT, "LAST_ADMIN", "Không thể thu hồi quyền của quản trị viên cuối cùng");
        }
        store.revokeRole(userId, role, branchId);
        store.recordAudit(actor.id(), "role.revoke", "user", userId, Map.of("role", role, "branchId", Objects.toString(branchId, "")));
        return ResponseEntity.ok(Map.of("data", Map.of("ok", true)));
    }

    @GetMapping("/admin/deletion-requests")
    public ResponseEntity<Map<String, Object>> adminDeletions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        if (requireAdmin(auth) == null) return adminDenied(auth);
        return ResponseEntity.ok(Map.of("data", List.of()));
    }

    @GetMapping("/admin/audit-events")
    public ResponseEntity<Map<String, Object>> adminAudit(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        if (requireAdmin(auth) == null) return adminDenied(auth);
        List<Map<String, Object>> rows = store.listAuditEvents().stream()
                .map(e -> Map.<String, Object>of(
                        "id", e.id(),
                        "created_at", e.createdAt().toString(),
                        "actor_id", e.actorId(),
                        "action", e.action(),
                        "target_type", e.targetType(),
                        "target_id", e.targetId(),
                        "details", e.details()
                )).toList();
        return ResponseEntity.ok(Map.of("data", rows));
    }

    private AuthStore.UserRecord requireAdmin(String auth) {
        AuthStore.UserRecord user = store.resolveUser(auth);
        return (user != null && store.hasRole(user.id(), "admin")) ? user : null;
    }

    private ResponseEntity<Map<String, Object>> adminDenied(String auth) {
        return store.resolveUser(auth) == null
                ? AuthStore.unauthorized()
                : AuthStore.error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");
    }
}
