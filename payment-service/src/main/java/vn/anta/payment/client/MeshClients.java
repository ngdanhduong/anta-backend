package vn.anta.payment.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import vn.anta.payment.security.DevToolsGuard;

import java.net.URI;
import java.util.*;

@Component
public class MeshClients {

    public record AuthPrincipal(String id, String identifier, String displayName, boolean admin) {}

    private final ObjectProvider<LoadBalancerClient> lbProvider;
    private final DevToolsGuard guard;
    private final String staticAuthUrl;
    private final String staticBookingUrl;
    private final RestClient restClient = RestClient.create();

    public MeshClients(
            ObjectProvider<LoadBalancerClient> lbProvider,
            DevToolsGuard guard,
            @Value("${anta.services.auth-url:}") String staticAuthUrl,
            @Value("${anta.services.booking-url:}") String staticBookingUrl
    ) {
        this.lbProvider = lbProvider;
        this.guard = guard;
        this.staticAuthUrl = cleanUrl(staticAuthUrl);
        this.staticBookingUrl = cleanUrl(staticBookingUrl);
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
                    .header(DevToolsGuard.HEADER_INTERNAL_KEY, guard.internalKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("authorization", authorizationHeader))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            if (body == null || !Boolean.TRUE.equals(body.get("authenticated"))) return null;
            return new AuthPrincipal(
                    Objects.toString(body.get("id"), ""),
                    Objects.toString(body.get("identifier"), ""),
                    Objects.toString(body.get("displayName"), ""),
                    Boolean.TRUE.equals(body.get("admin"))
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
            Map<String, Map<String, Object>> res = restClient.post()
                    .uri(URI.create(base + "/internal/users/batch"))
                    .header(DevToolsGuard.HEADER_INTERNAL_KEY, guard.internalKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("ids", userIds))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return res != null ? res : Map.of();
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
                    .header(DevToolsGuard.HEADER_INTERNAL_KEY, guard.internalKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("actorId", actorId, "action", action, "targetType", targetType, "targetId", targetId, "details", details != null ? details : Map.of()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ignored) {
        }
    }

    public Map<String, Object> fetchBooking(String bookingId) {
        String base = resolveUrl("BOOKING-SERVICE", staticBookingUrl);
        if (base == null) return null;
        try {
            return restClient.get()
                    .uri(URI.create(base + "/internal/bookings/" + bookingId))
                    .header(DevToolsGuard.HEADER_INTERNAL_KEY, guard.internalKey())
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
        } catch (Exception ex) {
            return null;
        }
    }

    public boolean updateBookingStatus(String bookingId, String status, String reason) {
        String base = resolveUrl("BOOKING-SERVICE", staticBookingUrl);
        if (base == null) return false;
        try {
            restClient.post()
                    .uri(URI.create(base + "/internal/bookings/" + bookingId + "/status"))
                    .header(DevToolsGuard.HEADER_INTERNAL_KEY, guard.internalKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("status", status, "reason", reason))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private static String cleanUrl(String url) {
        return url != null ? url.trim().replaceAll("/+$", "") : "";
    }
}
