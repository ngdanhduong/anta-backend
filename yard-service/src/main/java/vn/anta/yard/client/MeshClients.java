package vn.anta.yard.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Component
public class MeshClients {

    public static final String HEADER_INTERNAL_KEY = "X-Internal-Key";

    public record AuthPrincipal(String id, String identifier, String displayName, boolean admin, boolean globalOwner, List<String> managedBranchIds) {
        public boolean canManageBranch(String branchId) {
            return admin || globalOwner || (branchId != null && managedBranchIds.contains(branchId));
        }
    }

    public record OccupiedInterval(String yardId, long startsAtMs, long endsAtMs) {}

    private final ObjectProvider<LoadBalancerClient> lbProvider;
    private final String internalKey;
    private final String staticAuthUrl;
    private final String staticBookingUrl;
    private final RestClient restClient = RestClient.create();

    public MeshClients(
            ObjectProvider<LoadBalancerClient> lbProvider,
            @Value("${anta.internal.key:anta-internal-mesh-key-2026}") String internalKey,
            @Value("${anta.services.auth-url:}") String staticAuthUrl,
            @Value("${anta.services.booking-url:}") String staticBookingUrl
    ) {
        this.lbProvider = lbProvider;
        this.internalKey = internalKey != null ? internalKey.trim() : "";
        this.staticAuthUrl = cleanUrl(staticAuthUrl);
        this.staticBookingUrl = cleanUrl(staticBookingUrl);
    }

    public boolean isInternalAuthorized(String providedKey) {
        if (internalKey.isEmpty() || providedKey == null || providedKey.isBlank()) return false;
        return MessageDigest.isEqual(internalKey.getBytes(StandardCharsets.UTF_8), providedKey.trim().getBytes(StandardCharsets.UTF_8));
    }

    private String resolveUrl(String serviceId, String overrideUrl) {
        if (!overrideUrl.isEmpty()) return overrideUrl;
        LoadBalancerClient lb = lbProvider.getIfAvailable();
        if (lb == null) return null;
        ServiceInstance inst = lb.choose(serviceId);
        return inst != null ? inst.getUri().toString() : null;
    }

    @SuppressWarnings("unchecked")
    public AuthPrincipal resolveUser(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) return null;
        String base = resolveUrl("AUTH-SERVICE", staticAuthUrl);
        if (base == null) return null;
        try {
            Map<String, Object> body = restClient.post()
                    .uri(URI.create(base + "/internal/auth/resolve"))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("authorization", authorizationHeader))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            if (body == null || !Boolean.TRUE.equals(body.get("authenticated"))) return null;
            List<String> branches = (body.get("managedBranchIds") instanceof List<?> list)
                    ? list.stream().map(Object::toString).toList()
                    : List.of();
            return new AuthPrincipal(
                    Objects.toString(body.get("id"), ""),
                    Objects.toString(body.get("identifier"), ""),
                    Objects.toString(body.get("displayName"), ""),
                    Boolean.TRUE.equals(body.get("admin")),
                    Boolean.TRUE.equals(body.get("globalOwner")),
                    branches
            );
        } catch (Exception ex) {
            return null;
        }
    }

    public Map<String, Map<String, Object>> batchUsers(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        String base = resolveUrl("AUTH-SERVICE", staticAuthUrl);
        if (base == null) return Map.of();
        try {
            Map<String, Map<String, Object>> result = restClient.post()
                    .uri(URI.create(base + "/internal/users/batch"))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("ids", userIds))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return result != null ? result : Map.of();
        } catch (Exception ex) {
            return Map.of();
        }
    }

    public void grantRole(String userId, String role, String branchId) {
        String base = resolveUrl("AUTH-SERVICE", staticAuthUrl);
        if (base == null) return;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("role", role);
        payload.put("branchId", branchId);
        try {
            restClient.post()
                    .uri(URI.create(base + "/internal/roles/grant"))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ignored) {
        }
    }

    public void recordAudit(String actorId, String action, String targetType, String targetId, Map<String, Object> details) {
        String base = resolveUrl("AUTH-SERVICE", staticAuthUrl);
        if (base == null) return;
        try {
            restClient.post()
                    .uri(URI.create(base + "/internal/audit"))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("actorId", actorId, "action", action, "targetType", targetType, "targetId", targetId, "details", details != null ? details : Map.of()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ignored) {
        }
    }

    public List<OccupiedInterval> fetchOccupiedSlots(List<String> yardIds, long fromMs, long toMs) {
        if (yardIds == null || yardIds.isEmpty()) return List.of();
        String base = resolveUrl("BOOKING-SERVICE", staticBookingUrl);
        if (base == null) return List.of();
        try {
            List<Map<String, Object>> rows = restClient.post()
                    .uri(URI.create(base + "/internal/slots/occupied"))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("yardIds", yardIds, "fromMs", fromMs, "toMs", toMs))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            if (rows == null) return List.of();
            return rows.stream().map(r -> new OccupiedInterval(
                    Objects.toString(r.get("yardId"), ""),
                    ((Number) r.get("startsAtMs")).longValue(),
                    ((Number) r.get("endsAtMs")).longValue()
            )).toList();
        } catch (Exception ex) {
            return List.of();
        }
    }

    public List<Map<String, Object>> fetchBranchBookingsForDate(String branchId, String date, String tz) {
        String base = resolveUrl("BOOKING-SERVICE", staticBookingUrl);
        if (base == null) return List.of();
        try {
            List<Map<String, Object>> rows = restClient.get()
                    .uri(URI.create(base + "/internal/branches/" + branchId + "/bookings?date=" + date + "&tz=" + tz))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return rows != null ? rows : List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static String cleanUrl(String url) {
        return url != null ? url.trim().replaceAll("/+$", "") : "";
    }
}
