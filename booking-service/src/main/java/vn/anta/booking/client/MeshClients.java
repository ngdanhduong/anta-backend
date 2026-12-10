package vn.anta.booking.client;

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

    private final ObjectProvider<LoadBalancerClient> lbProvider;
    private final String internalKey;
    private final String staticAuthUrl;
    private final String staticYardUrl;
    private final RestClient restClient = RestClient.create();

    public MeshClients(
            ObjectProvider<LoadBalancerClient> lbProvider,
            @Value("${anta.internal.key:anta-internal-mesh-key-2026}") String internalKey,
            @Value("${anta.services.auth-url:}") String staticAuthUrl,
            @Value("${anta.services.yard-url:}") String staticYardUrl
    ) {
        this.lbProvider = lbProvider;
        this.internalKey = internalKey != null ? internalKey.trim() : "";
        this.staticAuthUrl = cleanUrl(staticAuthUrl);
        this.staticYardUrl = cleanUrl(staticYardUrl);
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

    public Map<String, Object> fetchYardInfo(String yardId) {
        String base = resolveUrl("YARD-SERVICE", staticYardUrl);
        if (base == null) return null;
        try {
            return restClient.get()
                    .uri(URI.create(base + "/internal/yards/" + yardId))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
        } catch (Exception ex) {
            return null;
        }
    }

    public boolean isBlockedByYardService(String yardId, long startsAtMs, long endsAtMs) {
        String base = resolveUrl("YARD-SERVICE", staticYardUrl);
        if (base == null) return false;
        try {
            Map<String, Object> body = restClient.get()
                    .uri(URI.create(base + "/internal/blocks/conflict?yardId=" + yardId + "&startsAtMs=" + startsAtMs + "&endsAtMs=" + endsAtMs))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return body != null && Boolean.TRUE.equals(body.get("blocked"));
        } catch (Exception ex) {
            return false;
        }
    }

    private static String cleanUrl(String url) {
        return url != null ? url.trim().replaceAll("/+$", "") : "";
    }
}
