package vn.anta.auth.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.auth.security.DevToolsGuard;
import vn.anta.auth.store.AuthStore;

import java.util.*;

/** Internal service-to-service endpoints consumed by yard-service, booking-service, payment-service, and api-gateway. */
@RestController
@RequestMapping("/internal")
public class AuthInternalController {

    private final AuthStore store;
    private final DevToolsGuard guard;

    public AuthInternalController(AuthStore store, DevToolsGuard guard) {
        this.store = store;
        this.guard = guard;
    }

    @PostMapping("/auth/resolve")
    public ResponseEntity<?> resolveToken(
            @RequestHeader(value = DevToolsGuard.HEADER_INTERNAL_KEY, required = false) String key,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        if (!guard.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        String authorization = req != null ? Objects.toString(req.get("authorization"), "") : "";
        AuthStore.UserRecord user = store.resolveUser(authorization);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("authenticated", false));
        }
        List<AuthStore.RoleEntry> roles = store.rolesFor(user.id());
        boolean isAdmin = roles.stream().anyMatch(r -> "admin".equalsIgnoreCase(r.role()));
        boolean globalOwner = roles.stream().anyMatch(r ->
                ("branch_owner".equalsIgnoreCase(r.role()) || "branch_staff".equalsIgnoreCase(r.role())) && r.branchId() == null);
        List<String> managedBranchIds = roles.stream()
                .filter(r -> ("branch_owner".equalsIgnoreCase(r.role()) || "branch_staff".equalsIgnoreCase(r.role())) && r.branchId() != null)
                .map(AuthStore.RoleEntry::branchId)
                .distinct()
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authenticated", true);
        body.put("id", user.id());
        body.put("identifier", user.identifier());
        body.put("displayName", user.displayName());
        body.put("admin", isAdmin);
        body.put("globalOwner", globalOwner);
        body.put("managedBranchIds", managedBranchIds);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/users/{id}")
    public ResponseEntity<?> getUser(
            @RequestHeader(value = DevToolsGuard.HEADER_INTERNAL_KEY, required = false) String key,
            @PathVariable String id
    ) {
        if (!guard.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        AuthStore.UserRecord user = store.findUserById(id);
        if (user == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(AuthStore.userMap(user));
    }

    @PostMapping("/users/batch")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> batchUsers(
            @RequestHeader(value = DevToolsGuard.HEADER_INTERNAL_KEY, required = false) String key,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        if (!guard.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        List<String> ids = (req != null && req.get("ids") instanceof List<?> list)
                ? list.stream().map(Object::toString).distinct().toList()
                : List.of();
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (String id : ids) {
            AuthStore.UserRecord u = store.findUserById(id);
            if (u != null) result.put(id, AuthStore.userMap(u));
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/roles/grant")
    public ResponseEntity<?> grantRoleInternal(
            @RequestHeader(value = DevToolsGuard.HEADER_INTERNAL_KEY, required = false) String key,
            @RequestBody Map<String, Object> req
    ) {
        if (!guard.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        String userId = Objects.toString(req.get("userId"), "");
        String role = Objects.toString(req.get("role"), "");
        String branchId = req.get("branchId") != null ? Objects.toString(req.get("branchId")) : null;
        if (!userId.isBlank() && !role.isBlank()) {
            store.grantRole(userId, role, branchId);
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/audit")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> recordAuditInternal(
            @RequestHeader(value = DevToolsGuard.HEADER_INTERNAL_KEY, required = false) String key,
            @RequestBody Map<String, Object> req
    ) {
        if (!guard.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        String actorId = Objects.toString(req.get("actorId"), "system");
        String action = Objects.toString(req.get("action"), "");
        String targetType = Objects.toString(req.get("targetType"), "");
        String targetId = Objects.toString(req.get("targetId"), "");
        Map<String, Object> details = (req.get("details") instanceof Map<?, ?> m) ? (Map<String, Object>) m : Map.of();
        store.recordAudit(actorId, action, targetType, targetId, details);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping("/stats")
    public ResponseEntity<?> stats(@RequestHeader(value = DevToolsGuard.HEADER_INTERNAL_KEY, required = false) String key) {
        if (!guard.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        List<AuthStore.UserRecord> all = store.listAllUsers();
        long active = all.stream().filter(u -> "ACTIVE".equals(u.status())).count();
        return ResponseEntity.ok(Map.of(
                "users", Map.of("active", active, "total", all.size()),
                "pendingDeletions", 0
        ));
    }
}
